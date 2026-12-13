package org.sonora.personal;

import android.os.Handler;
import android.os.Looper;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Soloist's own control API, for the Soloist that runs on this phone: a WebSocket on the loopback address that takes
 * commands as JSON and tells what plays. While that Soloist is signed in, Sonora plays its Spotify songs through it,
 * and SpotifyRemote hands its calls on to here.
 *
 * The commands are the ones "soloist ctl" sends. What Soloist tells about playback has not been seen on a real phone
 * yet, so it is read by the names such fields usually carry, and the first messages of each kind go into Soloist's
 * log. Any app on the phone can reach a loopback port: the API only controls playback, and Soloist offers no lock.
 */
final class SoloistRemote{
    private static final Handler main=new Handler(Looper.getMainLooper());
    private static final Object LOCK=new Object();
    private static final SecureRandom random=new SecureRandom();
    private static Socket socket;
    private static OutputStream out;
    private static boolean connecting;
    private static final Map<String,Integer> logged=new HashMap<>();
    // What Soloist last told, field by field: its messages need not carry all of them.
    private static String uri="",title="",artist="";
    private static long position,duration;
    private static boolean paused=true;
    /** Set while a play waits to hear whether Soloist refuses it. */
    private static Runnable refused;

    private SoloistRemote(){}

    /** Whether Spotify songs go to this phone's Soloist instead of the Spotify app. */
    static boolean chosen(){return Soloist.state()==Soloist.State.RUNNING&&Soloist.running()&&Soloist.apiPort()>0;}
    static boolean ready(){synchronized(LOCK){return socket!=null&&!socket.isClosed();}}

    static void connect(Consumer<Boolean> done){
        int port=Soloist.apiPort();
        synchronized(LOCK){
            if(socket!=null&&!socket.isClosed()){if(done!=null)done.accept(true);return;}
            if(connecting||port<=0){if(done!=null)done.accept(false);return;}
            connecting=true;
        }
        Thread worker=new Thread(()->{
            boolean ok=false;
            Socket opened=new Socket();
            try{
                opened.connect(new InetSocketAddress("127.0.0.1",port),2000);
                opened.setTcpNoDelay(true);
                byte[] nonce=new byte[16];random.nextBytes(nonce);
                OutputStream o=opened.getOutputStream();
                o.write(("GET / HTTP/1.1\r\nHost: 127.0.0.1:"+port+"\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: "
                    +Base64.encodeToString(nonce,Base64.NO_WRAP)+"\r\nSec-WebSocket-Version: 13\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                o.flush();
                DataInputStream in=new DataInputStream(opened.getInputStream());
                opened.setSoTimeout(3000);
                String head=head(in);
                if(!head.startsWith("HTTP/1.1 101"))throw new IOException("no WebSocket: "+head.split("\r\n")[0]);
                opened.setSoTimeout(0);
                synchronized(LOCK){socket=opened;out=o;logged.clear();}
                Thread reader=new Thread(()->read(opened,in),"soloist-api");reader.setDaemon(true);reader.start();
                Thread asker=new Thread(()->ask(opened),"soloist-api-state");asker.setDaemon(true);asker.start();
                ok=true;
                Soloist.note("api: connected on port "+port);
            }catch(Exception e){
                try{opened.close();}catch(IOException ignored){}
                Soloist.note("api: cannot connect on port "+port+": "+e);
            }
            synchronized(LOCK){connecting=false;}
            boolean result=ok;
            if(done!=null)main.post(()->done.accept(result));
        },"soloist-api-connect");
        worker.setDaemon(true);worker.start();
    }

    static void disconnect(){
        Socket s;
        synchronized(LOCK){s=socket;socket=null;out=null;}
        if(s!=null)try{s.close();}catch(IOException ignored){}
    }

    private static String head(DataInputStream in)throws IOException{
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        int matched=0;
        while(matched<4&&bytes.size()<8192){
            int b=in.read();
            if(b<0)throw new IOException("closed");
            bytes.write(b);
            matched=(b=="\r\n\r\n".charAt(matched))?matched+1:(b=='\r'?1:0);
        }
        return bytes.toString("US-ASCII");
    }

    /** Asks for the state every few seconds, in case Soloist does not tell every change by itself. */
    private static void ask(Socket mine){
        while(true){
            synchronized(LOCK){if(socket!=mine)return;}
            command(new JSONObject(),"get_state");
            try{Thread.sleep(3000);}catch(InterruptedException e){return;}
        }
    }

    private static void read(Socket mine,DataInputStream in){
        ByteArrayOutputStream message=new ByteArrayOutputStream();
        try{
            while(true){
                int first=in.readUnsignedByte(),second=in.readUnsignedByte();
                long size=second&0x7f;
                if(size==126)size=in.readUnsignedShort();else if(size==127)size=in.readLong();
                if(size<0||size>4*1024*1024)throw new IOException("frame of "+size+" bytes");
                byte[] mask=(second&0x80)!=0?new byte[4]:null;
                if(mask!=null)in.readFully(mask);
                byte[] payload=new byte[(int)size];in.readFully(payload);
                if(mask!=null)for(int i=0;i<payload.length;i++)payload[i]^=mask[i%4];
                int kind=first&0x0f;
                if(kind==8)break;
                if(kind==9){frame(mine,10,payload);continue;}
                if(kind!=0&&kind!=1)continue;
                if(kind==1)message.reset();
                message.write(payload,0,payload.length);
                if(message.size()>4*1024*1024)throw new IOException("message too long");
                if((first&0x80)!=0){String text=message.toString("UTF-8");message.reset();heard(text);}
            }
        }catch(Exception e){
            boolean current;synchronized(LOCK){current=socket==mine;}
            if(current)Soloist.note("api: connection lost: "+e);
        }
        synchronized(LOCK){if(socket==mine){socket=null;out=null;}}
        try{mine.close();}catch(IOException ignored){}
    }

    private static boolean frame(Socket to,int kind,byte[] payload){
        byte[] mask=new byte[4];random.nextBytes(mask);
        ByteArrayOutputStream frame=new ByteArrayOutputStream();
        frame.write(0x80|kind);
        if(payload.length<126)frame.write(0x80|payload.length);
        else if(payload.length<65536){frame.write(0x80|126);frame.write(payload.length>>8);frame.write(payload.length);}
        else{frame.write(0x80|127);for(int shift=56;shift>=0;shift-=8)frame.write((int)((long)payload.length>>shift));}
        frame.write(mask,0,4);
        for(int i=0;i<payload.length;i++)frame.write(payload[i]^mask[i%4]);
        synchronized(LOCK){
            if(out==null||(to!=null&&socket!=to))return false;
            try{out.write(frame.toByteArray());out.flush();return true;}
            catch(IOException e){return false;}
        }
    }

    private static boolean command(JSONObject more,String name){
        try{
            JSONObject message=new JSONObject().put("type","command").put("command",name);
            java.util.Iterator<String> keys=more.keys();
            while(keys.hasNext()){String key=keys.next();message.put(key,more.get(key));}
            String text=message.toString();
            if(!name.equals("get_state"))sample("sent "+name,text);
            return frame(null,1,text.getBytes(StandardCharsets.UTF_8));
        }catch(Exception e){return false;}
    }

    /** The first few messages of each kind go into the log, whole: they are how the API's wording is learnt. */
    private static void sample(String kind,String text){
        synchronized(logged){
            int count=logged.getOrDefault(kind,0);
            if(count>=3)return;
            logged.put(kind,count+1);
        }
        Soloist.note("api "+kind+": "+(text.length()>1500?text.substring(0,1500)+"…":text));
    }

    // ---- Commands, as SpotifyRemote offers them ------------------------------------------------------

    /** Plays a song, from a place in it when one is given; done hears whether Soloist took it. */
    static void play(String song,long at,Consumer<Boolean> done){play(song,at,done,false);}
    private static void play(String song,long at,Consumer<Boolean> done,boolean again){
        boolean sent;
        try{sent=command(new JSONObject().put("uri",song),"play");}catch(Exception e){sent=false;}
        if(!sent){main.post(()->done.accept(false));return;}
        boolean[] answered={false};
        Runnable taken=()->{
            if(answered[0])return;answered[0]=true;
            synchronized(LOCK){refused=null;}
            if(at>1000)main.postDelayed(()->seek(at),400);
            done.accept(true);
        };
        Runnable no=()->main.post(()->{
            if(answered[0])return;answered[0]=true;
            main.removeCallbacks(taken);
            // A Soloist that is not the account's active device may want to be made that first.
            if(!again){try{command(new JSONObject(),"activate");}catch(Exception ignored){}main.postDelayed(()->play(song,at,done,true),800);}
            else done.accept(false);
        });
        synchronized(LOCK){refused=no;}
        // Soloist answers a command it refuses with an error at once; a play without one counts as taken.
        main.postDelayed(taken,1500);
    }
    static boolean pause(){return command(new JSONObject(),"pause");}
    static boolean resume(){return command(new JSONObject(),"play");}
    static boolean seek(long at){try{return command(new JSONObject().put("position_ms",at),"seek");}catch(Exception e){return false;}}
    static void queue(String song,Consumer<Boolean> done){
        boolean sent;
        try{sent=command(new JSONObject().put("uri",song),"add_to_queue");}catch(Exception e){sent=false;}
        boolean result=sent;main.post(()->done.accept(result));
    }

    // ---- What Soloist tells -----------------------------------------------------------------------------

    private static void heard(String text){
        JSONObject message;
        try{message=new JSONObject(text);}catch(Exception e){sample("heard, not JSON",text);return;}
        String type=message.optString("type");
        sample("heard "+type,text);
        if(type.equals("auth_state")){if(message.has("logged_in"))Soloist.signedIn(message.optBoolean("logged_in"));return;}
        if(type.equals("error")){
            Runnable no;synchronized(LOCK){no=refused;refused=null;}
            if(no!=null)no.run();
            return;
        }
        SpotifyRemote.State state;
        synchronized(LOCK){
            boolean any=false;
            JSONObject track=object(message,"track","current_track","item");
            String u=track!=null?string(track,"uri","track_uri"):null;
            if(u==null)u=string(message,"track_uri","uri");
            // Only a song's own address: a playlist's or an album's would look like another song playing.
            if(u!=null&&(u.startsWith("spotify:track:")||u.startsWith("spotify:episode:")||u.startsWith("spotify:local:"))){
                if(!u.equals(uri)){title="";artist="";duration=0;}
                uri=u;any=true;
            }
            JSONObject names=track!=null?track:message;
            String t=string(names,"name","title","track_name");if(t!=null)title=t;
            String a=artist(names);if(a!=null)artist=a;
            Long d=number(names,"duration_ms","duration");if(d==null&&track!=null)d=number(message,"duration_ms","duration");
            if(d!=null&&d>0)duration=d;
            Long p=number(message,"position_ms","position");if(p!=null){position=p;any=true;}
            Boolean stopped=stopped(message);if(stopped!=null){paused=stopped;any=true;}
            String lower=type.toLowerCase(java.util.Locale.ROOT);
            if(lower.contains("end_of_track")||lower.contains("track_ended")){position=duration;paused=true;any=true;}
            if(!any||uri.isEmpty())return;
            state=new SpotifyRemote.State(uri,title,artist,position,duration,paused);
        }
        main.post(()->SpotifyRemote.heard(state));
    }

    private static Boolean stopped(JSONObject message){
        Object v=find(message,"is_paused");if(v instanceof Boolean)return (Boolean)v;
        v=find(message,"is_playing");if(v instanceof Boolean)return !(Boolean)v;
        v=find(message,"paused");if(v instanceof Boolean)return (Boolean)v;
        v=find(message,"playing");if(v instanceof Boolean)return !(Boolean)v;
        for(String key:new String[]{"playback_state","player_state","state","status"}){
            v=find(message,key);
            if(!(v instanceof String))continue;
            String word=((String)v).toLowerCase(java.util.Locale.ROOT);
            if(word.equals("playing"))return false;
            if(word.equals("paused")||word.equals("stopped")||word.equals("idle"))return true;
        }
        return null;
    }

    private static String artist(JSONObject names){
        String one=string(names,"artist","artist_name");
        if(one!=null)return one;
        Object many=find(names,"artists");
        if(many instanceof JSONArray&&((JSONArray)many).length()>0){
            Object first=((JSONArray)many).opt(0);
            if(first instanceof String)return (String)first;
            if(first instanceof JSONObject)return string((JSONObject)first,"name");
        }
        Object single=find(names,"artist");
        return single instanceof JSONObject?string((JSONObject)single,"name"):null;
    }

    private static JSONObject object(JSONObject in,String... keys){
        for(String key:keys){Object v=find(in,key);if(v instanceof JSONObject)return (JSONObject)v;}
        return null;
    }
    private static String string(JSONObject in,String... keys){
        for(String key:keys){Object v=find(in,key);if(v instanceof String&&!((String)v).isEmpty())return (String)v;}
        return null;
    }
    private static Long number(JSONObject in,String... keys){
        for(String key:keys){Object v=find(in,key);if(v instanceof Number)return ((Number)v).longValue();}
        return null;
    }

    /** The value of the key nearest the top of the message, so a song's own fields win over those of songs listed under it. */
    private static Object find(JSONObject in,String key){
        ArrayDeque<Object> level=new ArrayDeque<>();
        level.add(in);
        int seen=0;
        while(!level.isEmpty()&&seen++<4000){
            Object node=level.removeFirst();
            if(node instanceof JSONObject){
                JSONObject o=(JSONObject)node;
                if(o.has(key)&&!o.isNull(key))return o.opt(key);
                java.util.Iterator<String> keys=o.keys();
                while(keys.hasNext()){Object child=o.opt(keys.next());if(child instanceof JSONObject||child instanceof JSONArray)level.addLast(child);}
            }else if(node instanceof JSONArray){
                JSONArray a=(JSONArray)node;
                for(int i=0;i<a.length();i++){Object child=a.opt(i);if(child instanceof JSONObject||child instanceof JSONArray)level.addLast(child);}
            }
        }
        return null;
    }
}
