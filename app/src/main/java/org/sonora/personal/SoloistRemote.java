package org.sonora.personal;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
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
                note("api: connected on port "+port);
            }catch(Exception e){
                try{opened.close();}catch(IOException ignored){}
                note("api: cannot connect on port "+port+": "+e);
            }
            synchronized(LOCK){connecting=false;}
            boolean result=ok;
            if(done!=null)main.post(()->done.accept(result));
        },"soloist-api-connect");
        worker.setDaemon(true);worker.start();
    }

    static void disconnect(){
        Socket s;
        // Another Soloist may answer where this one did not, and Spotify may list it under another id.
        synchronized(LOCK){s=socket;socket=null;out=null;active=false;deaf=false;probed=false;device="";waiting.clear();taken=null;refused=null;lined.clear();}
        if(s!=null)try{s.close();}catch(IOException ignored){}
        SoloistNow.gone();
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

    /** When Sonora last sent Soloist a command other than asking for its state, on the elapsed clock. */
    private static volatile long commandedAt;
    /** How often the state is asked for: often while Soloist sounds or was just told something, seldom while it
     *  waits silent, when each question only wakes the phone to hear that nothing changed. */
    static final long ASK_OFTEN=3000,ASK_SELDOM=20000,ASK_AFTER_COMMAND=30000;
    static long askEvery(boolean sounding,long sinceCommand){return sounding||sinceCommand<ASK_AFTER_COMMAND?ASK_OFTEN:ASK_SELDOM;}
    private static final Object ASKER=new Object();
    /** Soloist began or stopped sounding, or was told something: the state is asked for at the pace that now fits. */
    static void nudge(){synchronized(ASKER){ASKER.notifyAll();}}
    /** Asks for the state now and then, in case Soloist does not tell every change by itself. */
    private static void ask(Socket mine){
        long asked=0;
        while(true){
            synchronized(LOCK){if(socket!=mine)return;}
            long now=SystemClock.elapsedRealtime();
            long due=asked+askEvery(SoloistBridge.sounding(),now-commandedAt);
            if(now>=due){asked=now;command(new JSONObject(),"get_state");continue;}
            synchronized(ASKER){try{ASKER.wait(due-now);}catch(InterruptedException e){return;}}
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
            if(current)note("api: connection lost: "+e);
        }
        boolean lost;
        synchronized(LOCK){lost=socket==mine;if(lost){socket=null;out=null;}}
        try{mine.close();}catch(IOException ignored){}
        if(lost)SoloistNow.gone();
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

    private static void note(String text){Soloist.timed(text);}

    private static boolean command(JSONObject more,String name){
        try{
            JSONObject message=new JSONObject().put("type","command").put("command",name);
            java.util.Iterator<String> keys=more.keys();
            while(keys.hasNext()){String key=keys.next();message.put(key,more.get(key));}
            String text=message.toString();
            if(!name.equals("get_state")&&!name.equals("get_queue")){note("api sent: "+text);commandedAt=SystemClock.elapsedRealtime();nudge();}
            return frame(null,1,text.getBytes(StandardCharsets.UTF_8));
        }catch(Exception e){return false;}
    }

    /** The first few messages of each kind go into the log, whole: they are how the API's wording is learnt. */
    private static void sample(String kind,String text){
        int count;
        synchronized(logged){count=logged.getOrDefault(kind,0);logged.put(kind,count+1);}
        // Short messages tell what happens and are all kept; long ones are kept whole once, then a few times in brief.
        if(text.length()<=200){if(count<200)note("api "+kind+": "+text);return;}
        if(count==0)note("api "+kind+": "+(text.length()>1500?text.substring(0,1500)+"…":text));
        else if(count<12)note("api "+kind+": "+text.substring(0,200)+"…");
    }

    // ---- Commands, as SpotifyRemote offers them ------------------------------------------------------
    //
    // Soloist answers a command for what plays with command_result or error. On a phone it was seen to leave them
    // all unanswered and undone, while get_state was answered and a command from Spotify itself was obeyed. So a
    // command that stays unanswered is given to Spotify's Web API, which sends it to Soloist as the Spotify app
    // would, and after one such silence the rest go that way at once.

    /** Whether Soloist is the device the account plays on. Its commands do nothing while another one, or none, is. */
    private static boolean active;
    /** Counts what was asked for: a newer play or pause takes the place of one still waiting. */
    private static int turn;
    /** Run when Soloist shows it took the play that waits, or refuses it. */
    private static Runnable taken,refused;
    /** Whether Soloist left a command unanswered, and whether it was tried with one that changes nothing. */
    private static boolean deaf,probed;
    /** The commands Soloist has not answered yet, oldest first: what to run when it does, and when it refuses. */
    private static final java.util.ArrayDeque<Runnable[]> waiting=new java.util.ArrayDeque<>();
    /** Soloist's id among the account's devices, as Spotify's Web API names it. */
    private static String device="";
    /** How loud Soloist says it plays. */
    private static long volume=100;
    /** Until when a pause still holds against a play that was on its way, and when it was last given again. */
    private static long hushUntil,hushed;
    /** The songs set in Spotify's own queue for this Soloist, soonest first: they play before anything else does. */
    private static final java.util.ArrayList<String> lined=new java.util.ArrayList<>();
    /** The song Spotify's queue holds next for this Soloist, or nothing. One Sonora set and then left is still there. */
    static String lined(){synchronized(LOCK){return lined.isEmpty()?"":lined.get(0);}}
    /** How long Soloist has to answer a command. */
    private static final long ANSWER=2000;

    /** A change asked of Spotify for the Soloist it lists under `id`. */
    private interface Through{void go(android.content.Context app,String id)throws Exception;}

    private static boolean web(){android.content.Context app=Soloist.context();return app!=null&&SpotifyWeb.ready(app);}

    /**
     * Asks Soloist for a change to what plays, and Spotify when Soloist does not answer or refuses. `mine` is the
     * turn the change belongs to, or -1: one a newer play or pause overtook is not handed to Spotify late.
     */
    private static void ask(String name,JSONObject more,Through through,int mine,Consumer<Boolean> done){
        boolean skip;synchronized(LOCK){skip=deaf;}
        boolean web=through!=null&&web();
        if(skip&&web){spotify(name,through,done);return;}
        boolean[] over={false};
        Runnable yes=()->main.post(()->{if(over[0])return;over[0]=true;done.accept(true);});
        Runnable no=()->main.post(()->{
            if(over[0])return;over[0]=true;
            boolean current;synchronized(LOCK){current=mine<0||turn==mine;}
            if(web&&current)spotify(name,through,done);else done.accept(false);
        });
        Runnable[] entry={yes,no};
        synchronized(LOCK){waiting.add(entry);}
        if(!command(more,name)){synchronized(LOCK){waiting.remove(entry);}no.run();return;}
        main.postDelayed(()->{
            if(over[0])return;
            boolean first;synchronized(LOCK){waiting.remove(entry);first=!deaf;deaf=true;}
            if(first)note("api: Soloist left "+name+" unanswered, commands go through Spotify from here on");
            no.run();
        },ANSWER);
    }
    /** Gives a change to Spotify's Web API, which sends it on to this phone's Soloist. */
    private static void spotify(String name,Through through,Consumer<Boolean> done){
        android.content.Context app=Soloist.context();
        if(app==null){main.post(()->done.accept(false));return;}
        Thread worker=new Thread(()->{
            boolean ok=false;
            try{
                String id=listed(app);
                if(id.isEmpty())note("api: Spotify does not list this phone's Soloist among the account's devices");
                else{through.go(app,id);ok=true;note("api: "+name+" went through Spotify");}
            }catch(Exception e){
                int code=SpotifyWeb.status(e);
                if(code==404)synchronized(LOCK){device="";}
                note("api: Spotify would not pass on "+name+": "+(code>0?"HTTP "+code:e.getClass().getSimpleName()));
            }
            boolean result=ok;main.post(()->done.accept(result));
        },"soloist-api-spotify");
        worker.setDaemon(true);worker.start();
    }
    /** Soloist's id among the devices Spotify lists for the account, or nothing when it is not among them. */
    private static String listed(android.content.Context app)throws Exception{
        String id;synchronized(LOCK){id=device;}
        if(!id.isEmpty())return id;
        JSONArray devices=SpotifyWeb.devices(app);
        for(int i=0;i<devices.length();i++){JSONObject one=devices.optJSONObject(i);if(Soloist.device(one))id=one.optString("id");}
        synchronized(LOCK){device=id;}
        return id;
    }
    /** Tries Soloist with a command that changes nothing, so the first pause does not wait to learn it goes unanswered. */
    private static void probe(){
        long loud;synchronized(LOCK){if(probed||deaf)return;probed=true;loud=volume;}
        try{ask("set_volume",new JSONObject().put("volume",loud),null,-1,ok->{});}catch(Exception ignored){}
    }

    /**
     * Plays a song, from a place in it when one is given; done hears whether Soloist took it, which it shows by
     * telling of a song or of sound. A Soloist that is not the account's active device lets a play pass in silence,
     * so Spotify starts the song on it, which also makes it the active device. A song Soloist holds paused at that
     * place goes on instead of starting again.
     */
    static void play(String song,long at,Consumer<Boolean> done){
        int mine;boolean is,held,skip;
        synchronized(LOCK){
            mine=++turn;is=active;skip=deaf;taken=null;refused=null;hushUntil=0;
            held=is&&paused&&song.equals(uri)&&duration>0&&at>0&&Math.abs(place(System.currentTimeMillis())-at)<2000;
        }
        if(held){
            ask("play",new JSONObject(),(app,id)->SpotifyWeb.resume(app,id),mine,ok->{if(ok)done.accept(true);else start(song,at,done,mine,is,skip);});
            return;
        }
        start(song,at,done,mine,is,skip);
    }
    private static void start(String song,long at,Consumer<Boolean> done,int mine,boolean is,boolean skip){
        if(web()&&(!is||skip))cloud(song,at,done,mine);else send(song,at,done,mine);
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
        main.postDelayed(()->{if(!answered[0]){note(silence);never.run();}},patience);
        return true;
    }
    private static void send(String song,long at,Consumer<Boolean> done,int mine){
        boolean waiting=expect(mine,3000,"api: Soloist did not start the song",
            ()->{if(at>1000)main.postDelayed(()->seek(at),300);done.accept(true);},
            ()->{
                boolean first;synchronized(LOCK){first=!deaf;deaf=true;}
                if(first)note("api: Soloist left play unanswered, commands go through Spotify from here on");
                if(web())cloud(song,at,done,mine);else done.accept(false);
            });
        if(!waiting){main.post(()->done.accept(false));return;}
        boolean sent;
        try{sent=command(new JSONObject().put("uri",song),"play");}catch(Exception e){sent=false;}
        if(!sent){Runnable no;synchronized(LOCK){no=refused;}if(no!=null)no.run();}
    }
    private static void cloud(String song,long at,Consumer<Boolean> done,int mine){
        android.content.Context app=Soloist.context();
        boolean current;synchronized(LOCK){current=turn==mine;}
        if(!current||app==null||!SpotifyWeb.ready(app)){main.post(()->done.accept(false));return;}
        Thread worker=new Thread(()->{
            try{
                String id=listed(app);
                if(id.isEmpty()){note("api: Spotify does not list this phone's Soloist among the account's devices");main.post(()->done.accept(false));return;}
                boolean waiting=expect(mine,8000,"api: Soloist did not start the song Spotify sent it",()->done.accept(true),()->done.accept(false));
                if(!waiting){main.post(()->done.accept(false));return;}
                note("api: Spotify is asked to start the song on Soloist");
                SpotifyWeb.play(app,id,java.util.Collections.singletonList(song),0,at);
            }catch(Exception e){
                int code=SpotifyWeb.status(e);
                if(code==404)synchronized(LOCK){device="";}
                note("api: Spotify would not start the song on Soloist: "+(code>0?"HTTP "+code:e.getClass().getSimpleName()));
                Runnable no;synchronized(LOCK){no=turn==mine?refused:null;}
                if(no!=null)no.run();else main.post(()->done.accept(false));
            }
        },"soloist-api-cloud");
        worker.setDaemon(true);worker.start();
    }
    /** Commands for what plays are only for a Soloist that is the one playing: on another device they would act there. */
    private static boolean mine(){synchronized(LOCK){return active;}}
    // These say the change was asked for. Whether it took shows in what Soloist tells next.
    static boolean pause(){
        // A play still on its way is no longer waited for, and is paused when it lands.
        int mine;synchronized(LOCK){mine=++turn;taken=null;refused=null;hushUntil=System.currentTimeMillis()+15000;hushed=System.currentTimeMillis();}
        if(!mine())return true;
        ask("pause",new JSONObject(),(app,id)->SpotifyWeb.pause(app,id),mine,ok->{});
        return true;
    }
    /** Whether Sonora paused Soloist a moment ago: a play that lands now is a late one of its own. */
    static boolean pausedLately(){synchronized(LOCK){return System.currentTimeMillis()<hushUntil;}}
    /** Only the pause: nothing waits on it, and a play that follows soon after is left alone. For a Soloist that
     *  sounds when it may not, whoever started its song. */
    static void pauseOnce(){
        if(!mine())return;
        ask("pause",new JSONObject(),(app,id)->SpotifyWeb.pause(app,id),-1,ok->{});
    }
    static boolean resume(){
        if(!mine())return false;
        int mine;synchronized(LOCK){mine=++turn;taken=null;refused=null;hushUntil=0;}
        ask("play",new JSONObject(),(app,id)->SpotifyWeb.resume(app,id),mine,ok->{});
        return true;
    }
    static boolean seek(long at){
        if(!mine())return false;
        try{ask("seek",new JSONObject().put("position_ms",at),(app,id)->SpotifyWeb.seek(app,id,at),-1,ok->{});return true;}catch(Exception e){return false;}
    }
    static void queue(String song,Consumer<Boolean> done){
        if(!mine()){main.post(()->done.accept(false));return;}
        // What the queue then holds is asked for, in case Soloist does not tell of the change by itself.
        try{ask("add_to_queue",new JSONObject().put("uri",song),(app,id)->SpotifyWeb.queue(app,id,song),-1,ok->{if(ok)main.postDelayed(()->command(new JSONObject(),"get_queue"),700);done.accept(ok);});}
        catch(Exception e){main.post(()->done.accept(false));}
    }

    // ---- What the window of what Soloist plays asks for (SoloistNowScreen) ---------------------------------
    //
    // skip_next and skip_prev are named as Soloist lists them among a song's available_actions; the options are the
    // commands desktop Sonora sends. Each goes through Spotify when Soloist leaves it unanswered, like the rest.

    /** Asks for the whole state and for what comes next, which Soloist does not tell again by itself. */
    static void look(){
        if(!ready())return;
        command(new JSONObject(),"get_state");
        try{command(new JSONObject().put("limit",SoloistNow.NEXT),"get_queue");}catch(Exception ignored){}
    }
    static boolean next(){
        if(!mine())return false;
        ask("skip_next",new JSONObject(),(app,id)->SpotifyWeb.next(app,id),-1,ok->{if(ok)main.postDelayed(SoloistRemote::look,700);});
        return true;
    }
    static boolean previous(){
        if(!mine())return false;
        ask("skip_prev",new JSONObject(),(app,id)->SpotifyWeb.previous(app,id),-1,ok->{if(ok)main.postDelayed(SoloistRemote::look,700);});
        return true;
    }
    static boolean shuffle(boolean on){
        if(!mine())return false;
        try{ask("set_shuffle",new JSONObject().put("enabled",on),(app,id)->SpotifyWeb.shuffle(app,id,on),-1,ok->{if(ok)main.postDelayed(SoloistRemote::look,700);});return true;}
        catch(Exception e){return false;}
    }
    /** "off", "context" for the whole list, or "track" for the one song. */
    static boolean repeat(String mode){
        if(!mine())return false;
        boolean skip;synchronized(LOCK){skip=deaf;}
        try{
            // Soloist takes the two repeats apart, Spotify takes them as one setting.
            if(!skip)command(new JSONObject().put("enabled",mode.equals("context")),"set_repeat_context");
            ask("set_repeat_track",new JSONObject().put("enabled",mode.equals("track")),(app,id)->SpotifyWeb.repeat(app,id,mode),-1,ok->{if(ok)main.postDelayed(SoloistRemote::look,700);});
            return true;
        }catch(Exception e){return false;}
    }
    /** Makes this phone's Soloist the device the account plays on, going on with what played elsewhere. */
    static void takeOver(Consumer<Boolean> done){
        if(!ready()){main.post(()->done.accept(false));return;}
        ask("activate",new JSONObject(),(app,id)->SpotifyWeb.transfer(app,id),-1,ok->{if(ok)main.postDelayed(SoloistRemote::look,1200);done.accept(ok);});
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
        SoloistNow.heard(message);SoloistFocus.heard();
        boolean was;
        synchronized(LOCK){
            was=active;
            if(message.has("is_active"))active=message.optBoolean("is_active");
        }
        if(type.equals("auth_state")){if(message.has("logged_in"))Soloist.signedIn(message.optBoolean("logged_in"));return;}
        if(type.equals("command_result")){
            Runnable[] answered;synchronized(LOCK){answered=waiting.poll();}
            if(answered!=null)answered[0].run();
            return;
        }
        if(type.equals("error")){
            // A command that waits for its answer is the one refused; without one it is the play under way.
            Runnable[] answered;Runnable no=null;
            synchronized(LOCK){answered=waiting.poll();if(answered==null){no=refused;refused=null;taken=null;}}
            if(answered!=null)answered[1].run();else if(no!=null)no.run();
            return;
        }
        if(!was&&mine())main.post(SoloistRemote::probe);
        if(type.equals("queue_changed")){
            // The songs set by hand, or by Sonora for a song's end, play before the rest; the others follow what plays.
            java.util.ArrayList<String> now=new java.util.ArrayList<>();
            JSONArray next=message.optJSONArray("upcoming");
            for(int i=0;next!=null&&i<next.length();i++){
                JSONObject entry=next.optJSONObject(i),item=entry==null?null:entry.optJSONObject("item");
                if(item!=null&&entry.optString("source").equals("queue")&&!item.optString("uri").isEmpty())now.add(item.optString("uri"));
            }
            boolean changed;
            synchronized(LOCK){changed=!now.equals(lined);lined.clear();lined.addAll(now);}
            if(changed)note("api: Spotify's queue holds "+(now.isEmpty()?"nothing set ahead":now.size()+" set ahead, first "+now.get(0)));
            return;
        }
        SpotifyRemote.State state;
        Runnable yes=null;boolean again;
        synchronized(LOCK){
            boolean any=false;
            long fresh=System.currentTimeMillis();
            // Only these two tell of the song that plays. Others carry songs too, under the same names: queue_changed
            // lists what comes next and what Spotify would play after it, each as an "item" of its own.
            JSONObject track=type.equals("track_changed")||type.equals("playback_state")?message.optJSONObject("item"):null;
            String u=track==null?"":track.optString("uri");
            // Only a song's own address: a playlist's or an album's would look like another song playing.
            if(u.startsWith("spotify:track:")||u.startsWith("spotify:episode:")||u.startsWith("spotify:local:")){
                // Another song starts from its beginning until Soloist tells its place.
                if(!u.equals(uri)){title="";artist="";duration=0;position=0;stamp=fresh;speed=0;}
                uri=u;any=true;
                JSONObject worn=track.optJSONObject("decorations"),named=worn==null?null:worn.optJSONObject("identity");
                String t=named==null?"":named.optString("name");if(t.isEmpty()){String found=string(track,"name","title");if(found!=null)t=found;}
                if(!t.isEmpty())title=t;
                String a=artist(track);if(a!=null)artist=a;
                Long d=number(track,"duration_ms");if(d!=null&&d>0)duration=d;
            }
            long now=System.currentTimeMillis();
            if(type.equals("playback_state")||type.equals("volume_changed")){Object loud=message.opt("volume");if(loud instanceof Number)volume=((Number)loud).longValue();}
            String status=type.equals("playback_changed")||type.equals("playback_state")?message.optString("status"):"";
            // Buffering is neither: the song is on its way to what it was doing.
            Boolean stopped=status.equals("playing")?Boolean.FALSE:status.equals("paused")||status.equals("idle")||status.equals("stopped")?Boolean.TRUE:null;
            JSONObject where=type.equals("position_sync")||type.equals("playback_state")?message.optJSONObject("position"):null;
            if(where!=null&&where.has("position_ms")){
                long at=where.optLong("timestamp_ms",0);
                position=where.optLong("position_ms",0);stamp=at>0?at:now;speed=where.has("speed")?where.optDouble("speed",0):paused?0:1;any=true;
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
            // A Soloist that is not the active device tells what the account plays elsewhere, which is not this phone playing.
            state=any&&!uri.isEmpty()&&(active||was)?new SpotifyRemote.State(uri,title,artist,place(now),duration,paused):null;
            // A pause asked for while a play was still on its way is given again when that play lands.
            again=active&&stopped!=null&&!stopped&&now<hushUntil&&now-hushed>1500;
            if(again)hushed=now;
        }
        if(again){note("api: Soloist plays after a pause was asked for, it is paused again");ask("pause",new JSONObject(),(app,id)->SpotifyWeb.pause(app,id),-1,ok->{});}
        if(yes!=null)yes.run();
        if(state!=null)main.post(()->SpotifyRemote.heard(state));
    }

    /** The place in the song at a moment of the clock, from the last one told. */
    private static long place(long now){
        long at=position+(speed>0&&now>stamp?(long)((now-stamp)*speed):0);
        return Math.max(0,duration>0?Math.min(duration,at):at);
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
