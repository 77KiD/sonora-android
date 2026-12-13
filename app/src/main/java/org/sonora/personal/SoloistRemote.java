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
 * The commands are the ones "soloist ctl" sends, and what Soloist tells is read as a phone's Soloist was seen to
 * word it; both go into Soloist's log. Any app on the phone can reach a loopback port: the API only controls
 * playback, and Soloist offers no lock.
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
                synchronized(LOCK){socket=opened;out=o;active=false;}
                synchronized(logged){logged.clear();}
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
            if(!name.equals("get_state"))Soloist.note("api sent: "+text);
            return frame(null,1,text.getBytes(StandardCharsets.UTF_8));
        }catch(Exception e){return false;}
    }

    /** The first few messages of each kind go into the log, whole: they are how the API's wording is learnt. */
    private static void sample(String kind,String text){
        int count;
        synchronized(logged){count=logged.getOrDefault(kind,0);logged.put(kind,count+1);}
        // Short messages tell what happens and are all kept; long ones are kept whole once, then a few times in brief.
        if(text.length()<=200){if(count<200)Soloist.note("api "+kind+": "+text);return;}
        if(count==0)Soloist.note("api "+kind+": "+(text.length()>1500?text.substring(0,1500)+"…":text));
        else if(count<12)Soloist.note("api "+kind+": "+text.substring(0,200)+"…");
    }

    // ---- Commands, as SpotifyRemote offers them ------------------------------------------------------

    /** Whether Soloist is the device the account plays on. Its commands do nothing while another one, or none, is. */
    private static boolean active;
    /** Counts the plays asked for: a newer one takes the place of one still waiting. */
    private static int turn;
    /** Run when Soloist shows it took the play that waits, or refuses it. */
    private static Runnable taken,refused;

    /**
     * Plays a song, from a place in it when one is given; done hears whether Soloist took it. Soloist is first made
     * the account's active device, without which it was seen to let a play pass in silence, and the play counts as
     * taken once Soloist tells of a song or of sound. A Soloist that stays silent is asked once more through
     * Spotify's Web API, the way a Spotify app's device list starts it.
     */
    static void play(String song,long at,Consumer<Boolean> done){
        int mine;boolean is;
        synchronized(LOCK){mine=++turn;is=active;taken=null;refused=null;}
        if(is){send(song,at,done,mine);return;}
        Soloist.note("api: Soloist is not the active device, asked to become it");
        command(new JSONObject(),"activate");
        await(song,at,done,mine,android.os.SystemClock.elapsedRealtime()+2500);
    }
    private static void await(String song,long at,Consumer<Boolean> done,int mine,long until){
        boolean is,current;
        synchronized(LOCK){is=active;current=turn==mine;}
        if(!current){main.post(()->done.accept(false));return;}
        if(is){send(song,at,done,mine);return;}
        if(android.os.SystemClock.elapsedRealtime()>until){
            // A Soloist that is not the active device was seen to leave a play unanswered, so Spotify is asked to
            // start the song on it, which also makes it the active device. Without Spotify's Web API it is asked all the same.
            android.content.Context app=Soloist.context();
            Soloist.note("api: Soloist did not become the active device");
            if(app!=null&&SpotifyWeb.ready(app))cloud(song,at,done,mine);else send(song,at,done,mine);
            return;
        }
        main.postDelayed(()->await(song,at,done,mine,until),150);
    }
    /** Waits for Soloist to show the play was taken: yes then, no when it refuses or stays silent for the time given. */
    private static boolean expect(int mine,long patience,String silence,Runnable yes,Runnable no){
        boolean[] answered={false};
        Runnable once=()->main.post(()->{if(answered[0])return;answered[0]=true;yes.run();});
        Runnable never=()->main.post(()->{
            if(answered[0])return;answered[0]=true;
            synchronized(LOCK){if(turn==mine){taken=null;refused=null;}}
            no.run();
        });
        synchronized(LOCK){
            if(turn!=mine)return false;
            taken=once;refused=never;
        }
        main.postDelayed(()->{if(!answered[0]){Soloist.note(silence);never.run();}},patience);
        return true;
    }
    private static void send(String song,long at,Consumer<Boolean> done,int mine){
        boolean waiting=expect(mine,4000,"api: Soloist did not start the song",
            ()->{if(at>1000)main.postDelayed(()->seek(at),300);done.accept(true);},
            ()->cloud(song,at,done,mine));
        if(!waiting){main.post(()->done.accept(false));return;}
        boolean sent;
        try{sent=command(new JSONObject().put("uri",song),"play");}catch(Exception e){sent=false;}
        if(!sent){Runnable no;synchronized(LOCK){no=refused;}if(no!=null)no.run();}
    }
    private static void cloud(String song,long at,Consumer<Boolean> done,int mine){
        android.content.Context app=Soloist.context();
        boolean current;synchronized(LOCK){current=turn==mine;}
        if(!current||app==null||!SpotifyWeb.ready(app)){done.accept(false);return;}
        Thread worker=new Thread(()->{
            try{
                String id="";
                JSONArray devices=SpotifyWeb.devices(app);
                for(int i=0;i<devices.length();i++){JSONObject device=devices.optJSONObject(i);if(Soloist.device(device))id=device.optString("id");}
                if(id.isEmpty()){Soloist.note("api: Spotify does not list this phone's Soloist among the account's devices");main.post(()->done.accept(false));return;}
                boolean waiting=expect(mine,6000,"api: Soloist did not start the song Spotify sent it",()->done.accept(true),()->done.accept(false));
                if(!waiting){main.post(()->done.accept(false));return;}
                Soloist.note("api: Spotify is asked to start the song on Soloist");
                SpotifyWeb.play(app,id,java.util.Collections.singletonList(song),0,at);
            }catch(Exception e){
                int code=SpotifyWeb.status(e);
                Soloist.note("api: Spotify would not start the song on Soloist: "+(code>0?"HTTP "+code:e.getClass().getSimpleName()));
                Runnable no;synchronized(LOCK){no=turn==mine?refused:null;}
                if(no!=null)no.run();else main.post(()->done.accept(false));
            }
        },"soloist-api-cloud");
        worker.setDaemon(true);worker.start();
    }
    /** Commands for what plays are only for a Soloist that is the one playing: on another device they would act there. */
    private static boolean mine(){synchronized(LOCK){return active;}}
    static boolean pause(){return !mine()||command(new JSONObject(),"pause");}
    static boolean resume(){return mine()&&command(new JSONObject(),"play");}
    static boolean seek(long at){if(!mine())return false;try{return command(new JSONObject().put("position_ms",at),"seek");}catch(Exception e){return false;}}
    static void queue(String song,Consumer<Boolean> done){
        boolean sent;
        try{sent=mine()&&command(new JSONObject().put("uri",song),"add_to_queue");}catch(Exception e){sent=false;}
        boolean result=sent;main.post(()->done.accept(result));
    }

    // ---- What Soloist tells -----------------------------------------------------------------------------
    //
    // As seen from Soloist 2.0 on a phone:
    //   auth_state       {logged_in, is_active, device_name}
    //   device_changed   {is_active, device_name}
    //   track_changed    {item}
    //   playback_changed {status}                       "playing", "paused" or "idle"
    //   position_sync    {position}
    //   playback_state   {status, item, position, is_active, volume, options, ...}, also the answer to get_state
    // with item = {uri, decorations.identity.name, decorations.creators[].entity.decorations.identity.name, playback.duration_ms}
    // and position = {position_ms, timestamp_ms, speed}: the place at that moment of the clock, and how fast it moves.
    // Fields are still looked for by name wherever they sit, so another build's wording has a chance.

    /** When the place last told was true, by the clock, and how fast it moves from there. */
    private static long stamp;
    private static double speed;

    private static void heard(String text){
        JSONObject message;
        try{message=new JSONObject(text);}catch(Exception e){sample("heard, not JSON",text);return;}
        String type=message.optString("type");
        sample("heard "+type,text);
        boolean was;
        synchronized(LOCK){
            was=active;
            if(message.has("is_active"))active=message.optBoolean("is_active");
        }
        if(type.equals("auth_state")){if(message.has("logged_in"))Soloist.signedIn(message.optBoolean("logged_in"));return;}
        if(type.equals("error")){
            Runnable no;synchronized(LOCK){no=refused;refused=null;taken=null;}
            if(no!=null)no.run();
            return;
        }
        SpotifyRemote.State state;
        Runnable yes=null;
        synchronized(LOCK){
            boolean any=false;
            long fresh=System.currentTimeMillis();
            JSONObject track=object(message,"item","track","current_track");
            String u=track!=null?string(track,"uri","track_uri"):null;
            if(u==null&&track==null)u=string(message,"track_uri");
            // Only a song's own address: a playlist's or an album's would look like another song playing.
            if(u!=null&&(u.startsWith("spotify:track:")||u.startsWith("spotify:episode:")||u.startsWith("spotify:local:"))){
                // Another song starts from its beginning until Soloist tells its place.
                if(!u.equals(uri)){title="";artist="";duration=0;position=0;stamp=fresh;speed=0;}
                uri=u;any=true;
            }
            if(track!=null){
                String t=string(track,"name","title","track_name");if(t!=null)title=t;
                String a=artist(track);if(a!=null)artist=a;
                Long d=number(track,"duration_ms","duration");if(d!=null&&d>0)duration=d;
            }
            long now=System.currentTimeMillis();
            Boolean stopped=stopped(message);
            String status=message.opt("status") instanceof String?message.optString("status"):"";
            Long p=number(message,"position_ms");
            if(p!=null){
                Long at=number(message,"timestamp_ms");Object rate=find(message,"speed");
                position=p;stamp=at!=null&&at>0?at:now;speed=rate instanceof Number?((Number)rate).doubleValue():paused?0:1;any=true;
            }
            // A song that stops with nothing after it goes idle near its end: that is the song ending.
            if(status.equals("idle")&&!paused&&duration>0&&place(now)>=duration-3000){position=duration;stamp=now;speed=0;}
            if(stopped!=null){
                if(stopped&&!paused){position=place(now);stamp=now;speed=0;}
                paused=stopped;any=true;
            }
            // Another device took the account's playback: this one no longer sounds.
            if(was&&!active&&!paused){position=place(now);stamp=now;speed=0;paused=true;any=true;}
            if(taken!=null&&(type.equals("track_changed")||(stopped!=null&&!stopped))){yes=taken;taken=null;refused=null;}
            state=any&&!uri.isEmpty()?new SpotifyRemote.State(uri,title,artist,place(now),duration,paused):null;
        }
        if(yes!=null)yes.run();
        if(state!=null)main.post(()->SpotifyRemote.heard(state));
    }

    /** The place in the song at a moment of the clock, from the last one told. */
    private static long place(long now){
        long at=position+(speed>0&&now>stamp?(long)((now-stamp)*speed):0);
        return Math.max(0,duration>0?Math.min(duration,at):at);
    }

    private static Boolean stopped(JSONObject message){
        Object v=message.opt("status");
        if(!(v instanceof String))for(String key:new String[]{"playback_state","player_state","state"}){v=find(message,key);if(v instanceof String)break;}
        if(v instanceof String){
            String word=((String)v).toLowerCase(java.util.Locale.ROOT);
            if(word.equals("playing"))return false;
            if(word.equals("paused")||word.equals("stopped")||word.equals("idle"))return true;
        }
        v=find(message,"is_paused");if(v instanceof Boolean)return (Boolean)v;
        v=find(message,"is_playing");if(v instanceof Boolean)return !(Boolean)v;
        return null;
    }

    private static String artist(JSONObject track){
        // Soloist's own wording: the first of the song's creators, which sit among its decorations.
        Object made=find(track,"creators");
        JSONObject first=made instanceof JSONArray?((JSONArray)made).optJSONObject(0):null;
        if(first!=null){String name=string(first,"name");if(name!=null)return name;}
        String one=string(track,"artist","artist_name");
        if(one!=null)return one;
        Object many=find(track,"artists");
        if(many instanceof JSONArray&&((JSONArray)many).length()>0){
            Object head=((JSONArray)many).opt(0);
            if(head instanceof String)return (String)head;
            if(head instanceof JSONObject)return string((JSONObject)head,"name");
        }
        return null;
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
