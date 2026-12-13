package org.sonora.personal;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.junit.After;
import org.junit.Test;

/**
 * The phone's side of the link, {@link LinkChannel}, against a computer written here from the protocol's description
 * and not from the phone's code: it holds only the code's verifier, as the desktop does, and keeps every byte that
 * passed between the two.
 */
public class LinkChannelTest {
    private static final String CODE="ABCD2345";
    private static final BigInteger GROUP=new BigInteger(
        "AC6BDB41324A9A9BF166DE5E1389582FAF72B6651987EE07FC3192943DB56050"
        +"A37329CBB4A099ED8193E0757767A13DD52312AB4B03310DCD7F48A9DA04FD50"
        +"E8083969EDB767B0CF6095179A163AB3661A05FBD5FAAAE82918A9962F0B93B8"
        +"55F97993EC975EEAA80D740ADBF4FF747359D041D5C33EA71D281E446B14773B"
        +"CA97B43A23FB801676BD207A436C6481F1D2B9078717461A5B9D32E688F87748"
        +"544523B524B0D57D5EA77A2775D2ECFA032CFBDBF52FB3786160279004E57AE6"
        +"AF874E7303CE53299CCC041C7BC308D82A5698F3A8D0C38271AE35F8E9DBFBB6"
        +"94B5C803D89F7AE435DE236D525F54759B65E372FCD68EF20FA7111F9E4AFF73",16),TWO=BigInteger.valueOf(2);
    private static final int WIDTH=256;

    private static byte[] utf(String text){return text.getBytes(StandardCharsets.UTF_8);}
    private static byte[] padded(BigInteger number){
        byte[] bytes=number.toByteArray(),padded=new byte[WIDTH];
        int from=Math.max(0,bytes.length-WIDTH),length=bytes.length-from;
        System.arraycopy(bytes,from,padded,WIDTH-length,length);
        return padded;
    }
    private static byte[] hashed(byte[]... parts)throws Exception{
        MessageDigest digest=MessageDigest.getInstance("SHA-256");for(byte[] part:parts)digest.update(part);return digest.digest();
    }
    /** What the computer keeps of a code. */
    private static byte[] verifier(String code)throws Exception{
        BigInteger secret=new BigInteger(1,hashed(utf("sonora-link"),hashed(utf("sonora:"+code))));
        return padded(TWO.modPow(secret,GROUP));
    }
    private static String hex(byte[] bytes){StringBuilder text=new StringBuilder();for(byte b:bytes)text.append(String.format("%02x",b));return text.toString();}

    /** What a computer does with a phone once the two have greeted: `said` is null when the greeting was not answered as a Sonora answers. */
    private interface Talk{void with(Computer computer,Sealed said)throws Exception;}

    /** One direction's lines, sealed or opened. */
    private static final class Sealed{
        private final SecretKeySpec seals,opens;private long sealed,opened;
        Sealed(byte[] secret)throws Exception{seals=key(secret,"sonora-link 2 computer");opens=key(secret,"sonora-link 2 phone");}
        private static SecretKeySpec key(byte[] secret,String named)throws Exception{
            Mac mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(secret,"HmacSHA256"));return new SecretKeySpec(mac.doFinal(utf(named)),"AES");
        }
        private static GCMParameterSpec turn(long count){byte[] nonce=new byte[12];for(int i=0;i<8;i++)nonce[11-i]=(byte)(count>>>(8*i));return new GCMParameterSpec(128,nonce);}
        String seal(String line)throws Exception{
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,seals,turn(sealed++));
            return Base64.getEncoder().encodeToString(cipher.doFinal(utf(line)));
        }
        /** The line the phone sealed, or null when it does not open. */
        String open(String line){
            try{
                Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,opens,turn(opened));
                String read=new String(cipher.doFinal(Base64.getDecoder().decode(line.trim())),StandardCharsets.UTF_8);opened++;return read;
            }catch(Exception e){return null;}
        }
    }

    /** A computer for one phone. It answers the greeting from the verifier, then does what the test asks of it. */
    private static final class Computer implements Closeable{
        private final ServerSocket listener=new ServerSocket(0,1,InetAddress.getLoopbackAddress());
        private final ExecutorService worker=Executors.newSingleThreadExecutor();
        /** Every byte the phone sent and every byte it was sent. */
        final ByteArrayOutputStream wire=new ByteArrayOutputStream();
        private BufferedReader lines;private OutputStream out;
        final Future<?> done;

        Computer(String code,Talk talk)throws Exception{this(verifier(code),null,talk);}
        /** With `instead`, the greeting is answered with that line and nothing else. */
        Computer(byte[] verifier,String instead,Talk talk)throws Exception{
            done=worker.submit(()->{
                try(Socket phone=listener.accept()){
                    phone.setSoTimeout(10000);
                    lines=new BufferedReader(new InputStreamReader(phone.getInputStream(),StandardCharsets.UTF_8));out=phone.getOutputStream();
                    String hello=read();
                    if(instead!=null){write(instead);talk.with(this,null);return null;}
                    assertTrue("the greeting names the protocol",hello.startsWith("sonora-link 2 "));
                    byte[] sent=Base64.getDecoder().decode(hello.substring("sonora-link 2 ".length()));
                    assertEquals(WIDTH,sent.length);
                    BigInteger theirs=new BigInteger(1,sent),kept=new BigInteger(1,verifier);
                    byte[] random=new byte[32];new SecureRandom().nextBytes(random);
                    BigInteger own=new BigInteger(1,random),multiplier=new BigInteger(1,hashed(padded(GROUP),padded(TWO)));
                    BigInteger ours=multiplier.multiply(kept).add(TWO.modPow(own,GROUP)).mod(GROUP);
                    BigInteger scrambler=new BigInteger(1,hashed(padded(theirs),padded(ours)));
                    BigInteger secret=theirs.multiply(kept.modPow(scrambler,GROUP)).mod(GROUP).modPow(own,GROUP);
                    write(Base64.getEncoder().encodeToString(padded(ours)));
                    talk.with(this,new Sealed(hashed(padded(secret))));
                    return null;
                }
            });
        }
        int port(){return listener.getLocalPort();}
        String read()throws IOException{String line=lines.readLine();if(line!=null)synchronized(wire){wire.write(utf(line+"\n"));}return line;}
        void write(String line)throws IOException{byte[] bytes=utf(line+"\n");synchronized(wire){wire.write(bytes);}out.write(bytes);out.flush();}
        String wire(){synchronized(wire){return new String(wire.toByteArray(),StandardCharsets.UTF_8);}}
        /** Waits for the computer's part to end, and fails with what failed in it. */
        void finish()throws Exception{done.get(20,TimeUnit.SECONDS);}
        @Override public void close()throws IOException{worker.shutdownNow();listener.close();}
    }

    private Computer computer;
    @After public void shut()throws Exception{if(computer!=null)computer.close();}

    private LinkChannel phone(String code)throws IOException{return LinkChannel.open(new Socket(),"127.0.0.1",computer.port(),code,10000);}
    /** Why the phone was refused when it did `what`. */
    private interface Doing{void run()throws Exception;}
    private static String refused(Doing what)throws Exception{
        try{what.run();}catch(DesktopLink.Refused no){return no.why;}
        fail("the phone was not refused");return null;
    }

    @Test public void theVerifierIsTheOneTheDesktopKeeps()throws Exception{
        // The same number sealed.rs holds its own verifier to, and one worked out apart from both.
        assertEquals("7ca96ad4933f4e65e144d07dcc8272818755ada0fccc486545a5323e8ae1b39b",hex(hashed(verifier(CODE))));
    }

    @Test public void theSameCodeLetsThemReadOneAnother()throws Exception{
        String asked="{\"v\":2,\"body\":{\"playback\":\"current-track\"}}",answer="{\"v\":2,\"body\":{\"value\":{\"title\":\"歌 ♪ été\"}}}";
        computer=new Computer(CODE,(it,said)->{assertEquals(asked,said.open(it.read()));it.write(said.seal(answer));});
        try(LinkChannel channel=phone(CODE)){
            channel.send(asked);
            assertEquals(answer,channel.receive());
            assertNull("the computer hung up",channel.receive());
        }
        computer.finish();
    }

    @Test public void aLongAnswerIsReadWhole()throws Exception{
        StringBuilder pad=new StringBuilder();for(int i=0;i<300000;i++)pad.append((char)('a'+i%26));
        String answer="{\"pad\":\""+pad+"\"}";
        computer=new Computer(CODE,(it,said)->{it.read();it.write(said.seal(answer));});
        try(LinkChannel channel=phone(CODE)){channel.send("big");assertEquals(answer,channel.receive());}
        computer.finish();
    }

    @Test public void linesComeInTheirOrder()throws Exception{
        String[] words={"ping","push","favorites","playing",""};
        computer=new Computer(CODE,(it,said)->{assertEquals("wait favorites playing",said.open(it.read()));for(String word:words)it.write(said.seal(word));});
        try(LinkChannel channel=phone(CODE)){
            channel.send("wait favorites playing");
            for(String word:words)assertEquals(word,channel.receive());
        }
        computer.finish();
    }

    @Test public void anotherCodeIsRefused()throws Exception{
        computer=new Computer(CODE,(it,said)->{
            // What the phone sealed does not open, and the computer says so in clear, as it can seal nothing the phone reads.
            assertNull(said.open(it.read()));it.write("refused");
        });
        try(LinkChannel channel=phone("ABCD2346")){
            channel.send("{\"v\":2,\"body\":{\"playback\":\"toggle\"}}");
            assertEquals("refused",refused(channel::receive));
        }
        computer.finish();
    }

    @Test public void whoeverAnswersWithoutTheCodeIsNotBelieved()throws Exception{
        // A computer that holds another code's verifier, and seals an answer all the same.
        computer=new Computer("ZZZZ9999",(it,said)->{it.read();it.write(said.seal("{\"v\":2,\"body\":{\"value\":{}}}"));});
        try(LinkChannel channel=phone(CODE)){channel.send("anything");assertEquals("refused",refused(channel::receive));}
        computer.finish();
    }

    @Test public void aLineThatWasChangedRepeatedOrLeftOutDoesNotOpen()throws Exception{
        for(String how:new String[]{"changed","repeated","left out"}){
            computer=new Computer(CODE,(it,said)->{
                it.read();
                String first=said.seal("one"),second=said.seal("two");
                if(how.equals("changed")){byte[] bytes=Base64.getDecoder().decode(first);bytes[bytes.length/2]^=1;it.write(Base64.getEncoder().encodeToString(bytes));}
                else if(how.equals("repeated")){it.write(first);it.write(first);}
                else it.write(second);
            });
            try(LinkChannel channel=phone(CODE)){
                channel.send("go");
                if(how.equals("repeated"))assertEquals("one",channel.receive());
                assertEquals(how,"refused",refused(channel::receive));
            }
            computer.finish();computer.close();
        }
    }

    @Test public void nothingOfTheCodeOrOfWhatIsSaidIsInClear()throws Exception{
        String asked="{\"v\":2,\"body\":{\"playback\":\"current-track\"}}",answer="{\"v\":2,\"body\":{\"value\":{\"favorites\":[\"spotify:track:4uLU6hMCjMI75M1A2tKUQC\"]}}}";
        computer=new Computer(CODE,(it,said)->{it.read();it.write(said.seal(answer));it.write(said.seal("push"));});
        try(LinkChannel channel=phone(CODE)){channel.send(asked);assertEquals(answer,channel.receive());assertEquals("push",channel.receive());}
        computer.finish();
        String wire=computer.wire();
        assertTrue("the greeting is there",wire.startsWith("sonora-link 2 "));
        for(String secret:new String[]{CODE,"playback","current-track","favorites","spotify","4uLU6hMCjMI75M1A2tKUQC","push","{","\"v\""})
            assertFalse(secret+" is in clear",wire.contains(secret));
        // Nor the code's verifier, which would let whoever listens try codes at leisure.
        assertFalse(wire.contains(Base64.getEncoder().encodeToString(verifier(CODE))));
        // After the greeting every line is base64 and nothing else.
        String[] lines=wire.split("\n");assertEquals(5,lines.length);
        for(int i=1;i<lines.length;i++)assertTrue(lines[i],lines[i].matches("[A-Za-z0-9+/]+=*"));
    }

    @Test public void twoConnectionsShareNoKey()throws Exception{
        String[] sealed=new String[2];
        for(int i=0;i<2;i++){
            int at=i;
            computer=new Computer(CODE,(it,said)->{sealed[at]=it.read();it.write(said.seal("ok"));});
            try(LinkChannel channel=phone(CODE)){channel.send("the same words");assertEquals("ok",channel.receive());}
            computer.finish();computer.close();
        }
        assertFalse(sealed[0].equals(sealed[1]));
    }

    @Test public void aComputerThatDoesNotAnswerAsThisSonoraDoesIsToldApart()throws Exception{
        byte[] kept=verifier(CODE);
        String zero=Base64.getEncoder().encodeToString(new byte[WIDTH]),whole=Base64.getEncoder().encodeToString(padded(GROUP));
        String[][] cases={
            {"locked","locked"},
            // A Sonora from before the sealed link takes the greeting for a wrong code, or says its version.
            {"refused","version"},{"version","version"},
            // Either number would let whoever answered know the secret whatever the code is.
            {zero,"unreachable"},{whole,"unreachable"},
            {"not a number","unreachable"},{Base64.getEncoder().encodeToString(new byte[12]),"unreachable"}};
        for(String[] one:cases){
            computer=new Computer(kept,one[0],(it,said)->{});
            assertEquals(one[0],one[1],refused(()->phone(CODE).close()));
            computer.finish();computer.close();
        }
    }

    @Test public void aNumberIsWrittenInItsWidth()throws Exception{
        // A number whose first byte is zero keeps its place, and one with the sign's extra byte loses only that.
        byte[] small=padded(BigInteger.ONE);assertEquals(WIDTH,small.length);assertEquals(1,small[WIDTH-1]);
        byte[] high=new byte[WIDTH];java.util.Arrays.fill(high,(byte)0xff);
        assertArrayEquals(high,padded(new BigInteger(1,high)));
    }
}
