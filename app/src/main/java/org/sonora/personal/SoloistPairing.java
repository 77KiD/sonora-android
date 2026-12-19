package org.sonora.personal;

import android.content.Context;
import android.util.Base64;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Signs this phone's Soloist in as the Spotify account Sonora itself is signed into, with no Spotify app: the way
 * Sonora on a computer does it. A Soloist that waits to be signed in says, on the endpoint a Spotify app would call
 * after someone picked it from the devices list, what code it wants; Spotify issues that code for the account's
 * sign-in, bound to this Soloist's own keys so that only it can use it; and the code is handed over.
 */
final class SoloistPairing{
    private SoloistPairing(){}
    /** The protocol version Spotify's apps send. */
    private static final String VERSION="2.10.0";
    /** The status the endpoint answers with once Soloist has taken the sign-in. */
    private static final int OK=101;

    /** Why Soloist could not be signed in this way, for the settings and the log; empty while nothing went wrong. */
    private static volatile String trouble="";
    private static volatile boolean busy;
    static boolean busy(){return busy;}
    static String trouble(){return trouble;}
    /** Whether Sonora's Spotify sign-in is from before it asked for what signing Soloist in needs. */
    static boolean needsSignIn(Context context){return SpotifyWeb.ready(context)&&!SpotifyWeb.streams(context);}

    /** What Soloist asks a code for: its request's id, its own client, the thumbprint of its key and its challenge. */
    static final class Asked{String id="",client="",jkt="",challenge="";}

    /** Called once Soloist says where its sign-in endpoint listens. A Soloist that brings a stored sign-in back needs
     *  nothing, so it is given a moment to say so first. */
    static void begin(Context context,int port,String path){
        if(busy)return;
        Context app=context.getApplicationContext();
        busy=true;trouble="";
        Thread worker=new Thread(()->{
            try{
                for(int i=0;i<12&&Soloist.state()!=Soloist.State.RUNNING&&Soloist.state()!=Soloist.State.WAITING_LOGIN;i++)Thread.sleep(500);
                if(Soloist.state()!=Soloist.State.WAITING_LOGIN)return;
                if(!SpotifyWeb.ready(app)){trouble="signed_out";Soloist.note("sign-in: Sonora is not signed in to Spotify, so Soloist waits for a Spotify app");return;}
                if(!SpotifyWeb.streams(app)){trouble="scope";Soloist.note("sign-in: Sonora's Spotify sign-in is from before it could sign Soloist in; sign in to Spotify in Sonora once more");return;}
                offer(app,port,path);
                Soloist.note("sign-in: Soloist took the sign-in of the account Sonora uses");
            }catch(InterruptedException stopped){
            }catch(Exception e){
                String why=e.getMessage()==null?e.getClass().getSimpleName():e.getMessage();
                trouble=why;Soloist.note("sign-in: Soloist could not be signed in by Sonora itself, it waits for a Spotify app: "+why);
            }finally{busy=false;Soloist.changed();}
        },"soloist-sign-in");
        worker.setDaemon(true);worker.start();
        Soloist.changed();
    }

    private static void offer(Context app,int port,String path)throws Exception{
        String url="http://127.0.0.1:"+port+(path.startsWith("/")?path:"/"+path);
        JSONObject info=new JSONObject(http(url+"?action=getInfo&version="+VERSION,null));
        String wanted=info.optString("authInfo");
        if(wanted.isEmpty())throw new IOException("Soloist asks for no code");
        Asked asked=asked(Base64.decode(wanted,Base64.DEFAULT));
        if(asked.jkt.isEmpty()||asked.challenge.isEmpty())throw new IOException("Soloist asks for a kind of code Sonora cannot issue");
        String account=SpotifyWeb.userId(app);
        String code=SpotifyWeb.pairingCode(app,asked.client,asked.challenge,asked.jkt);
        String blob=Base64.encodeToString(answer(asked.id,code),Base64.NO_WRAP);
        String form="action=addUser&userName="+enc(account)+"&blob="+enc(blob)+"&tokenType=auth_token&version="+VERSION;
        JSONObject added=new JSONObject(http(url,form));
        if(added.optInt("status")!=OK)throw new IOException("Soloist turned the sign-in down: "+added.optInt("status")+" "+added.optString("statusString"));
    }

    private static String enc(String text)throws Exception{return URLEncoder.encode(text,"UTF-8");}
    private static String http(String url,String form)throws IOException{
        // Straight to this phone: never through a proxy set for the network.
        HttpURLConnection connection=(HttpURLConnection)URI.create(url).toURL().openConnection(Proxy.NO_PROXY);
        connection.setConnectTimeout(5000);connection.setReadTimeout(20000);
        try{
            if(form!=null){
                connection.setRequestMethod("POST");connection.setDoOutput(true);connection.setRequestProperty("Content-Type","application/x-www-form-urlencoded");
                byte[] bytes=form.getBytes(StandardCharsets.UTF_8);connection.setFixedLengthStreamingMode(bytes.length);
                try(var out=connection.getOutputStream()){out.write(bytes);}
            }
            int code=connection.getResponseCode();
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            try(InputStream in=code>=400?connection.getErrorStream():connection.getInputStream()){
                if(in!=null){byte[] buffer=new byte[4096];int n;while((n=in.read(buffer))>0&&bytes.size()<65536)bytes.write(buffer,0,n);}
            }
            if(code>=400)throw new IOException("Soloist's sign-in endpoint answered HTTP "+code);
            return bytes.toString("UTF-8");
        }finally{connection.disconnect();}
    }

    // ---- The two small protobuf messages, read and written by hand ---------------------------------
    /** Reads what Soloist asks for: {1: id, 2: client, 3: {1: {1: key thumbprint, 2: challenge}}}. */
    static Asked asked(byte[] message)throws IOException{
        Asked asked=new Asked();
        for(Field f:fields(message)){
            if(f.number==1)asked.id=f.text();
            else if(f.number==2)asked.client=f.text();
            else if(f.number==3)for(Field kind:fields(f.bytes))if(kind.number==1)for(Field bound:fields(kind.bytes)){
                if(bound.number==1)asked.jkt=bound.text();else if(bound.number==2)asked.challenge=bound.text();
            }
        }
        return asked;
    }
    /** Writes the answer: {1: the request's id, 10: {1: the code}}. */
    static byte[] answer(String id,String code){
        ByteArrayOutputStream inner=new ByteArrayOutputStream();put(inner,1,code.getBytes(StandardCharsets.UTF_8));
        ByteArrayOutputStream out=new ByteArrayOutputStream();put(out,1,id.getBytes(StandardCharsets.UTF_8));put(out,10,inner.toByteArray());
        return out.toByteArray();
    }
    private static void put(ByteArrayOutputStream out,int number,byte[] bytes){
        varint(out,(number<<3)|2);varint(out,bytes.length);out.write(bytes,0,bytes.length);
    }
    private static void varint(ByteArrayOutputStream out,long value){
        while((value&~0x7fL)!=0){out.write((int)((value&0x7f)|0x80));value>>>=7;}
        out.write((int)value);
    }
    static final class Field{
        int number;byte[] bytes=new byte[0];
        String text(){return new String(bytes,StandardCharsets.UTF_8);}
    }
    /** The length-delimited fields of a message; numbers and fixed-size fields are passed over. */
    static java.util.List<Field> fields(byte[] m)throws IOException{
        java.util.List<Field> found=new java.util.ArrayList<>();
        int[] at={0};
        while(at[0]<m.length){
            long key=read(m,at);int number=(int)(key>>>3),kind=(int)(key&7);
            if(kind==0)read(m,at);
            else if(kind==1)at[0]+=8;
            else if(kind==5)at[0]+=4;
            else if(kind==2){
                long size=read(m,at);
                if(size<0||size>m.length-at[0])throw new IOException("a field runs past the message's end");
                Field f=new Field();f.number=number;f.bytes=java.util.Arrays.copyOfRange(m,at[0],at[0]+(int)size);at[0]+=(int)size;found.add(f);
            }else throw new IOException("a field of kind "+kind);
            if(at[0]>m.length)throw new IOException("a field runs past the message's end");
        }
        return found;
    }
    private static long read(byte[] m,int[] at)throws IOException{
        long value=0;
        for(int shift=0;shift<64;shift+=7){
            if(at[0]>=m.length)throw new IOException("the message ends in a number");
            int b=m[at[0]++]&0xff;value|=(long)(b&0x7f)<<shift;
            if((b&0x80)==0)return value;
        }
        throw new IOException("a number too long");
    }
}
