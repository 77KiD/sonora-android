package org.sonora.personal;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * A connection to the computer on which the code is never sent, and which nobody else on the network can read or
 * change.
 *
 * Both sides know the code. They prove it to one another with SRP-6a (RFC 5054, its 2048-bit group, SHA-256): the
 * phone sends `A`, the computer answers `B`, and each works out the same secret only when its code is the other's.
 * Someone who listens learns nothing of the code, and someone who takes the computer's place gets to try one code
 * a connection. From the secret come two AES-256-GCM keys, one a direction; every line after the greeting is sealed
 * with its direction's key and a counter and sent as base64. The computer's side is `link/sealed.rs` there.
 */
final class LinkChannel implements Closeable {
    /** What the phone says first, followed by its `A`. A Sonora that still wants the code itself reads this as a
     *  wrong code and answers `refused`. */
    private static final String HELLO="sonora-link 2 ";
    /** The 2048-bit group of RFC 5054, appendix A. Its generator is 2. */
    private static final BigInteger GROUP=new BigInteger(
        "AC6BDB41324A9A9BF166DE5E1389582FAF72B6651987EE07FC3192943DB56050"
        +"A37329CBB4A099ED8193E0757767A13DD52312AB4B03310DCD7F48A9DA04FD50"
        +"E8083969EDB767B0CF6095179A163AB3661A05FBD5FAAAE82918A9962F0B93B8"
        +"55F97993EC975EEAA80D740ADBF4FF747359D041D5C33EA71D281E446B14773B"
        +"CA97B43A23FB801676BD207A436C6481F1D2B9078717461A5B9D32E688F87748"
        +"544523B524B0D57D5EA77A2775D2ECFA032CFBDBF52FB3786160279004E57AE6"
        +"AF874E7303CE53299CCC041C7BC308D82A5698F3A8D0C38271AE35F8E9DBFBB6"
        +"94B5C803D89F7AE435DE236D525F54759B65E372FCD68EF20FA7111F9E4AFF73",16),TWO=BigInteger.valueOf(2);
    /** How many bytes a number of the group is written in. */
    private static final int WIDTH=256;
    private static final SecureRandom RANDOM=new SecureRandom();

    private final Socket socket;
    private final BufferedReader lines;
    private final OutputStream out;
    private final SecretKeySpec seals,opens;
    private long sealed,opened;

    private LinkChannel(Socket socket,BufferedReader lines,OutputStream out,byte[] secret)throws GeneralSecurityException{
        this.socket=socket;this.lines=lines;this.out=out;
        seals=key(secret,"sonora-link 2 phone");opens=key(secret,"sonora-link 2 computer");
    }

    /** Greets the computer on a socket not yet connected. Throws {@link DesktopLink.Refused} with `locked` when it
     *  takes no codes for now, `version` when it is a Sonora from before this greeting, and `unreachable` when it
     *  does not answer as a Sonora would. A wrong code shows at the first line read. */
    static LinkChannel open(Socket socket,String host,String code,int patience)throws IOException{return open(socket,host,DesktopLink.PORT,code,patience);}
    /** As above, on a port of the caller's choosing: the tests stand a computer of their own on one that is free. */
    static LinkChannel open(Socket socket,String host,int port,String code,int patience)throws IOException{
        try{
            socket.connect(new InetSocketAddress(host,port),3000);socket.setSoTimeout(patience);socket.setTcpNoDelay(true);
            byte[] random=new byte[32];RANDOM.nextBytes(random);
            BigInteger own=new BigInteger(1,random),ours=TWO.modPow(own,GROUP);
            OutputStream out=socket.getOutputStream();
            out.write((HELLO+Base64.getEncoder().encodeToString(padded(ours))+"\n").getBytes(StandardCharsets.UTF_8));out.flush();
            BufferedReader lines=new BufferedReader(new InputStreamReader(socket.getInputStream(),StandardCharsets.UTF_8));
            String answer=lines.readLine();
            if(answer==null)throw new DesktopLink.Refused("unreachable");
            answer=answer.trim();
            if(answer.equals("locked"))throw new DesktopLink.Refused("locked");
            // A Sonora that still wants the code itself took the greeting for a wrong one.
            if(answer.equals("refused")||answer.equals("version"))throw new DesktopLink.Refused("version");
            byte[] sent;
            try{sent=Base64.getDecoder().decode(answer);}catch(IllegalArgumentException e){throw new DesktopLink.Refused("unreachable");}
            if(sent.length!=WIDTH)throw new DesktopLink.Refused("unreachable");
            BigInteger theirs=new BigInteger(1,sent);
            BigInteger scrambler=new BigInteger(1,hashed(padded(ours),padded(theirs)));
            // Either would let whoever answered know the secret whatever the code is.
            if(theirs.mod(GROUP).signum()==0||scrambler.signum()==0)throw new DesktopLink.Refused("unreachable");
            BigInteger multiplier=new BigInteger(1,hashed(padded(GROUP),padded(TWO)));
            BigInteger secret=new BigInteger(1,hashed("sonora-link".getBytes(StandardCharsets.UTF_8),hashed(("sonora:"+code).getBytes(StandardCharsets.UTF_8))));
            BigInteger shared=theirs.subtract(multiplier.multiply(TWO.modPow(secret,GROUP))).mod(GROUP).modPow(own.add(scrambler.multiply(secret)),GROUP);
            return new LinkChannel(socket,lines,out,hashed(padded(shared)));
        }catch(GeneralSecurityException e){throw new IOException(e);}
    }

    /** A number of the group as its `WIDTH` bytes, most significant first. */
    private static byte[] padded(BigInteger number){
        byte[] bytes=number.toByteArray(),padded=new byte[WIDTH];
        int from=Math.max(0,bytes.length-WIDTH),length=bytes.length-from;
        System.arraycopy(bytes,from,padded,WIDTH-length,length);
        return padded;
    }
    private static byte[] hashed(byte[]... parts)throws GeneralSecurityException{
        MessageDigest digest=MessageDigest.getInstance("SHA-256");
        for(byte[] part:parts)digest.update(part);
        return digest.digest();
    }
    /** One direction's key, from the secret both sides reached. */
    private static SecretKeySpec key(byte[] secret,String named)throws GeneralSecurityException{
        Mac mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(secret,"HmacSHA256"));
        return new SecretKeySpec(mac.doFinal(named.getBytes(StandardCharsets.UTF_8)),"AES");
    }
    private static GCMParameterSpec turn(long count){
        byte[] nonce=new byte[12];
        for(int i=0;i<8;i++)nonce[11-i]=(byte)(count>>>(8*i));
        return new GCMParameterSpec(128,nonce);
    }

    /** Sends one line, sealed. */
    void send(String line)throws IOException{
        try{
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,seals,turn(sealed));
            byte[] bytes=cipher.doFinal(line.getBytes(StandardCharsets.UTF_8));sealed++;
            out.write((Base64.getEncoder().encodeToString(bytes)+"\n").getBytes(StandardCharsets.UTF_8));out.flush();
        }catch(GeneralSecurityException e){throw new IOException(e);}
    }

    /** The next line the computer sealed, or null when it hung up. Throws {@link DesktopLink.Refused} with
     *  `refused` when the two do not hold the same code: the computer says so in the clear, since it could not
     *  read what it was sent, and whoever answers in its place without the code can seal nothing that opens. */
    String receive()throws IOException{
        String line=lines.readLine();
        if(line==null)return null;
        line=line.trim();
        if(line.equals("refused")||line.equals("locked")||line.equals("version"))throw new DesktopLink.Refused(line);
        try{
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,opens,turn(opened));
            byte[] bytes=cipher.doFinal(Base64.getDecoder().decode(line));opened++;
            return new String(bytes,StandardCharsets.UTF_8);
        }catch(GeneralSecurityException|IllegalArgumentException e){throw new DesktopLink.Refused("refused");}
    }

    @Override public void close()throws IOException{socket.close();}
}
