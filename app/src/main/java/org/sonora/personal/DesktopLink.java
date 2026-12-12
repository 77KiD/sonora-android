package org.sonora.personal;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The Sonoras on the listener's computers, reached over the local network. Each is spoken to in the one-line commands
 * its own command line sends, each on a connection of its own that opens with the code `sonora link` printed there.
 *
 * Any number of computers can be paired. One of them is the computer the phone is linked with: the player follows
 * it, its remote and "Play on computer" act on it, and the commands that name no computer go to it. The others stay
 * paired and can be chosen instead at any time.
 */
final class DesktopLink {
    static final int PORT=47855;
    /** The protocol of the desktop's command line; a Sonora that speaks another refuses the line. */
    private static final int VERSION=2;
    private static final String ASK="sonora-link?",ANSWER="sonora-link ";
    /** Each computer's code once read, by the computer's id: an empty string is one that could not be read. */
    private static final Map<String,String> codes=new java.util.HashMap<>();

    private DesktopLink(){}

    /** A paired computer: an id of the phone's own, the address it was last reached at, its name, and the name of
     *  the store its code is kept in, encrypted. */
    static final class Computer{
        final String id,host,name,store;
        Computer(String id,String host,String name,String store){this.id=id;this.host=host;this.name=name;this.store=store;}
        JSONObject json()throws org.json.JSONException{return new JSONObject().put("id",id).put("host",host).put("name",name).put("store",store);}
        static Computer from(JSONObject o){return new Computer(o.optString("id"),o.optString("host"),o.optString("name"),o.optString("store"));}
        @Override public boolean equals(Object other){return other instanceof Computer c&&c.id.equals(id);}
        @Override public int hashCode(){return id.hashCode();}
    }
    private static android.content.SharedPreferences prefs(Context context){return context.getSharedPreferences("desktop",0);}
    /** Every paired computer, in the order they were paired. */
    static synchronized java.util.List<Computer> computers(Context context){
        migrate(context);
        java.util.List<Computer> all=new java.util.ArrayList<>();
        try{JSONArray kept=new JSONArray(prefs(context).getString("computers","[]"));for(int i=0;i<kept.length();i++){Computer c=Computer.from(kept.getJSONObject(i));if(!c.id.isEmpty()&&!c.host.isEmpty())all.add(c);}}
        catch(org.json.JSONException ignored){}
        return all;
    }
    private static void save(Context context,java.util.List<Computer> all,String chosen){
        JSONArray kept=new JSONArray();
        try{for(Computer c:all)kept.put(c.json());}catch(org.json.JSONException ignored){}
        android.content.SharedPreferences.Editor edit=prefs(context).edit().putString("computers",kept.toString());
        if(chosen==null)edit.remove("chosen");else edit.putString("chosen",chosen);
        edit.apply();
    }
    /** A phone paired with one computer before several could be keeps it, its code and what waits for it. */
    private static void migrate(Context context){
        android.content.SharedPreferences prefs=prefs(context);
        if(prefs.contains("computers")||prefs.getString("host","").isEmpty())return;
        Computer first=new Computer("c1",prefs.getString("host",""),prefs.getString("name",""),"desktop_link");
        JSONArray kept=new JSONArray();try{kept.put(first.json());}catch(org.json.JSONException ignored){}
        prefs.edit().remove("host").remove("name").putString("computers",kept.toString()).putString("chosen",first.id).apply();
        FavoriteLink.adopt(context,first.id);
    }
    /** The computer the phone is linked with: the one last chosen, or the first one paired. Null with none. */
    static synchronized Computer chosen(Context context){
        java.util.List<Computer> all=computers(context);if(all.isEmpty())return null;
        String id=prefs(context).getString("chosen","");
        for(Computer c:all)if(c.id.equals(id))return c;
        return all.get(0);
    }
    /** Links the phone with another of its paired computers. */
    static synchronized void choose(Context context,Computer computer){prefs(context).edit().putString("chosen",computer.id).apply();}
    /** The paired computer at an address or by a name the network answered with, or null when it is not paired. */
    static synchronized Computer known(Context context,String host,String name){
        for(Computer c:computers(context))if(c.host.equals(host)||(!name.isEmpty()&&!name.equals(host)&&c.name.equals(name)))return c;
        return null;
    }
    static String host(Context context){Computer c=chosen(context);return c==null?"":c.host;}
    static String name(Context context){Computer c=chosen(context);return c==null?"":c.name;}
    static boolean paired(Context context){Computer c=chosen(context);return c!=null&&code(context,c)!=null;}
    private static synchronized String code(Context context,Computer computer){
        String code=codes.get(computer.id);
        if(code==null){try{code=new SecureStore(context,computer.store).read();}catch(Exception e){code=null;}codes.put(computer.id,code==null?"":code);}
        return code==null||code.isEmpty()?null:code;
    }
    /** Pairs a computer and links the phone with it. A computer paired before, at the same address or by the
     *  same name, is paired again with the new code rather than twice. */
    static synchronized Computer keep(Context context,String host,String name,String code)throws Exception{
        java.util.List<Computer> all=computers(context);Computer before=known(context,host,name);
        String id=before!=null?before.id:null;
        // A new computer's id is one no other paired computer has, also when two are paired within a millisecond.
        for(long n=System.currentTimeMillis();id==null;n++){String next="c"+Long.toString(n,36);boolean taken=false;for(Computer c:all)taken|=c.id.equals(next);if(!taken)id=next;}
        Computer kept=new Computer(id,host,name,before!=null?before.store:"desktop_link_"+id);
        new SecureStore(context,kept.store).save(code);codes.put(id,code);
        int at=all.indexOf(kept);if(at>=0)all.set(at,kept);else all.add(kept);
        save(context,all,id);
        return kept;
    }
    /** Unpairs one computer. When it was the one linked, the phone is linked with the first one left, if any. */
    static synchronized void forget(Context context,Computer computer){
        new SecureStore(context,computer.store).clear();codes.remove(computer.id);
        java.util.List<Computer> all=computers(context);all.remove(computer);
        Computer chosen=chosen(context);String next=chosen==null||chosen.equals(computer)?(all.isEmpty()?null:all.get(0).id):chosen.id;
        save(context,all,next);
    }

    /** The Sonoras that answer on this network, address to computer name. Only the name is sent back, never a code. */
    static Map<String,String> find(){
        Map<String,String> found=new LinkedHashMap<>();
        try(DatagramSocket socket=new DatagramSocket()){
            socket.setBroadcast(true);socket.setSoTimeout(400);
            byte[] ask=ASK.getBytes(StandardCharsets.UTF_8);
            // Every network the phone is on is asked, its own hotspot too: the plain broadcast address only
            // goes out the default route, which is mobile data when the computer is on the phone's hotspot.
            java.util.Set<InetAddress> all=new java.util.LinkedHashSet<>();all.add(InetAddress.getByName("255.255.255.255"));
            try{for(java.net.NetworkInterface each:java.util.Collections.list(java.net.NetworkInterface.getNetworkInterfaces())){
                if(!each.isUp()||each.isLoopback())continue;
                for(java.net.InterfaceAddress address:each.getInterfaceAddresses())if(address.getBroadcast()!=null)all.add(address.getBroadcast());
            }}catch(Exception ignored){}
            for(InetAddress to:all)try{socket.send(new DatagramPacket(ask,ask.length,to,PORT));}catch(Exception ignored){}
            long until=System.currentTimeMillis()+1600;byte[] box=new byte[256];
            while(System.currentTimeMillis()<until){
                DatagramPacket answer=new DatagramPacket(box,box.length);
                try{socket.receive(answer);}catch(SocketTimeoutException quiet){continue;}
                String text=new String(answer.getData(),0,answer.getLength(),StandardCharsets.UTF_8);
                if(text.startsWith(ANSWER))found.put(answer.getAddress().getHostAddress(),text.substring(ANSWER.length()).trim());
            }
        }catch(Exception ignored){}
        return found;
    }

    /** Why the computer did not do as asked: `refused` (wrong code), `locked` (too many wrong codes), `unreachable`,
     *  or the desktop's own word for it. */
    static final class Refused extends IOException{final String why;Refused(String why){super(why);this.why=why;}}

    /** Sends one command and gives what it answered: null when it only did it, else the value it reported. */
    static JSONObject ask(String host,String code,Object body)throws IOException{
        try(Socket socket=new Socket()){
            socket.connect(new InetSocketAddress(host,PORT),3000);socket.setSoTimeout(20000);socket.setTcpNoDelay(true);
            String lines="sonora-link 1 "+code+"\n"+new JSONObject().put("v",VERSION).put("body",body)+"\n";
            socket.getOutputStream().write(lines.getBytes(StandardCharsets.UTF_8));socket.getOutputStream().flush();
            String line=new BufferedReader(new InputStreamReader(socket.getInputStream(),StandardCharsets.UTF_8)).readLine();
            if(line==null)throw new Refused("unreachable");
            if(!line.startsWith("{"))throw new Refused(line.trim());
            Object answer=new JSONObject(line).get("body");
            if(answer instanceof JSONObject reply){
                if(reply.has("failed")){Object why=reply.get("failed");throw new Refused(why instanceof JSONObject o?o.keys().next():String.valueOf(why));}
                return reply.optJSONObject("value");
            }
            return null;
        }catch(Refused e){throw e;
        }catch(org.json.JSONException e){throw new Refused("malformed");
        }catch(IOException e){throw new Refused("unreachable");}
    }
    static JSONObject ask(Context context,Object body)throws IOException{return ask(context,chosen(context),body);}
    /** Sends one command to a computer of the phone's, linked or not. */
    static JSONObject ask(Context context,Computer computer,Object body)throws IOException{
        String code=computer==null?null:code(context,computer);
        if(code==null)throw new Refused("unpaired");
        return ask(computer.host,code,body);
    }
    private static JSONObject of(String key,Object value)throws IOException{try{return new JSONObject().put(key,value);}catch(org.json.JSONException e){throw new IOException(e);}}

    /** Whether the computer linked with is connected and says so itself when what it plays changes, so it need
     *  not be asked over and over. */
    private static volatile boolean tells;
    static boolean tells(){return tells;}
    /** Stays connected to `computer` and runs `pushed` each time it asks this phone to go on with its song, until
     *  `open` is closed from another thread. `reached` runs once each time the computer is reached, and `liked`
     *  each time its liked songs change, `played` each time what it plays does. A lost connection is made again
     *  after a while. `linked` says whether it is the computer the phone is linked with, the one whose telling is
     *  told by `tells`. */
    static void await(Context context,Computer computer,boolean linked,Socket[] open,Runnable pushed,Runnable reached,Runnable liked,Runnable played){
        // Whether the computer is a Sonora that only knows the plain word to wait with. Asked anew each time the
        // window comes to the front: the computer may have been brought up to date since.
        boolean plainWait=false;
        while(open[0]!=null){
            boolean told=false,again=false;
            // A computer unpaired meanwhile is let go.
            if(!computers(context).contains(computer))return;
            String code=code(context,computer),host=computer.host;if(code==null)return;
            try(Socket socket=new Socket()){
                synchronized(open){if(open[0]==null)return;open[0]=socket;}
                socket.connect(new InetSocketAddress(host,PORT),3000);socket.setSoTimeout(30000);
                socket.getOutputStream().write(("sonora-link 1 "+code+(plainWait?"\nwait\n":"\nwait favorites playing\n")).getBytes(StandardCharsets.UTF_8));socket.getOutputStream().flush();
                BufferedReader lines=new BufferedReader(new InputStreamReader(socket.getInputStream(),StandardCharsets.UTF_8));
                for(String line;(line=lines.readLine())!=null;){
                    if(line.equals("push"))pushed.run();else if(line.equals("favorites"))liked.run();else if(line.equals("playing"))played.run();
                    // A Sonora from before it told of favorites answers the longer word as a command it cannot read.
                    else if(!line.equals("ping")){if(plainWait||told||!line.startsWith("{"))return;plainWait=true;again=true;break;}
                    if(!told){told=true;if(linked)tells=!plainWait;reached.run();}
                }
            }catch(IOException lost){}
            if(linked)tells=false;
            if(again)continue;
            if(open[0]==null)return;
            try{Thread.sleep(5000);}catch(InterruptedException stopped){return;}
        }
    }
    /** What the computer plays, or null when it plays nothing. */
    static JSONObject current(Context context)throws IOException{return current(context,chosen(context));}
    /** What a computer of the phone's plays, linked or not, or null when it plays nothing. */
    static JSONObject current(Context context,Computer computer)throws IOException{
        JSONObject value=ask(context,computer,of("playback","current-track"));
        return value==null?null:value.optJSONObject("current");
    }
    /** `toggle`, `next`, `previous`, `play` or `pause`. */
    static void playback(Context context,String command)throws IOException{ask(context,of("playback",command));}
    /** Switches shuffle on the computer. */
    static void shuffle(Context context)throws IOException{ask(context,of("playback",of("shuffle","toggle")));}
    /** Sets repeat on the computer: `off`, `all` or `one`. */
    static void repeat(Context context,String mode)throws IOException{ask(context,of("playback",of("repeat",mode)));}
    static void seek(Context context,long seconds)throws IOException{ask(context,of("playback",of("seek-time",of("to",seconds))));}
    static void like(Context context)throws IOException{ask(context,of("like","toggle"));}
    /** The service the computer is on, as the phone names its sources; empty when it has none. */
    static String provider(Context context)throws IOException{
        JSONObject value=ask(context,of("provider",of("current",JSONObject.NULL)));return value==null?"":value.optString("provider");
    }
    /** Puts the computer on `service` when it is on another, and waits until it is: a song is only played by the
     *  service it is from. Refused when the computer has no account there. */
    static void onService(Context context,String service)throws IOException{
        if(service.equals(provider(context)))return;
        ask(context,of("provider",of("current",service)));
        try{
            for(int i=0;i<20&&!service.equals(provider(context));i++)Thread.sleep(500);
            // its player and what it knows of the account's other devices come up a moment after the switch
            Thread.sleep(3000);
        }catch(InterruptedException e){throw new IOException(e);}
    }
    /** Has the computer play a song from a link, from `seconds` into it. True when it took the song over as one
     *  playing elsewhere on the account, which brings that player's queue with it. */
    static boolean play(Context context,String link,long seconds)throws IOException{
        // A Spotify song this phone just played is one the computer follows as playing elsewhere: it takes that
        // over itself, place and queue included. Asked for by link instead, it would steer the phone.
        boolean taken=false;
        try{ask(context,of("playback","here"));taken=true;}catch(Refused notElsewhere){if(notElsewhere.why.equals("unreachable")||notElsewhere.why.equals("refused")||notElsewhere.why.equals("locked"))throw notElsewhere;}
        // It starts the song itself, also one this phone had already stopped.
        if(taken)return true;
        ask(context,of("queue",of("play",new JSONArray().put(of("link",link)))));
        if(seconds>3)seek(context,seconds);
        // A song the computer already holds paused is not started by being asked for again.
        playback(context,"play");
        return false;
    }
    /** How many songs of a queue go across with a song; the computer shows no more of its own either. */
    static final int QUEUE_LIMIT=100;
    /** What the computer has lined up around its song, as songs of the phone's own from `provider`: those played
     *  before it are put in `before`, those to come are returned. A song the phone could not play is left out. */
    static java.util.List<Track> queued(Context context,String provider,java.util.List<Track> before)throws IOException{
        java.util.List<Track> after=new java.util.ArrayList<>();
        JSONObject value=ask(context,of("queue","snapshot"));JSONObject queue=value==null?null:value.optJSONObject("queue");
        if(queue==null)return after;
        songs(queue.optJSONArray("previous"),provider,before);songs(queue.optJSONArray("upcoming"),provider,after);
        return after;
    }
    private static void songs(JSONArray entries,String provider,java.util.List<Track> into){
        for(int i=0;entries!=null&&i<entries.length();i++){
            JSONObject entry=entries.optJSONObject(i);Track song=entry==null?null:song(entry.optJSONObject("track"),provider);
            if(song!=null)into.add(song);
        }
    }
    /** The songs the computer has only suggested after its queue, in its order, as songs of the phone's own from
     *  `provider`: each one's key and the `uid` of its row there. The computer keeps these when its queue is cleared
     *  and plays them after whatever it is sent, so sent to it as queued songs as well they would play there twice. */
    static java.util.List<String[]> suggestions(Context context,String provider)throws IOException{
        java.util.List<String[]> rows=new java.util.ArrayList<>();
        JSONObject value=ask(context,of("queue","snapshot"));JSONObject queue=value==null?null:value.optJSONObject("queue");
        JSONArray entries=queue==null?null:queue.optJSONArray("upcoming");
        for(int i=0;entries!=null&&i<entries.length();i++){
            JSONObject entry=entries.optJSONObject(i);if(entry==null||!entry.optString("kind").equals("suggested"))continue;
            Track song=song(entry.optJSONObject("track"),provider);String uid=entry.optString("uid");
            if(song!=null&&!uid.isEmpty())rows.add(new String[]{song.key(),uid});
        }
        return rows;
    }
    /** Takes the row `uid` out of what the computer has lined up. A row it no longer holds is no trouble. */
    static void unline(Context context,String uid)throws IOException{
        try{ask(context,of("queue",of("remove",of("uid",uid))));}
        catch(Refused e){if(e.why.equals("unreachable")||e.why.equals("refused")||e.why.equals("locked"))throw e;}
    }
    /** Has the computer line these songs up after the one it plays, in place of what it had there. The computer
     *  takes a group of links whole or not at all, so they go a few at a time: one it cannot read costs its group
     *  and not the queue. With no songs its queue is only cleared: the songs it suggests itself stay. Returns how
     *  many it took. */
    static int line(Context context,java.util.List<String> links)throws IOException{
        ask(context,of("queue","clear-upcoming"));
        int taken=0;
        for(int from=0;from<links.size();from+=20){
            JSONArray items=new JSONArray();int to=Math.min(links.size(),from+20);
            for(int i=from;i<to;i++)items.put(of("link",links.get(i)));
            try{ask(context,of("queue",of("add",items)));taken+=to-from;}
            catch(Refused e){if(e.why.equals("unreachable")||e.why.equals("refused")||e.why.equals("locked"))throw e;android.util.Log.w("Sonora","desktop queue: "+(to-from)+" songs not taken ("+e.why+")");}
        }
        return taken;
    }

    /** The computer's liked songs (`favorites`) or what played there lately (`history`), as songs of this phone's
     *  own. Empty when its current service is one the phone does not share with it. `source[0]` is set to that
     *  service, or to null. */
    static java.util.List<Track> listed(Context context,String which,String[] source)throws IOException{return listed(context,chosen(context),which,source);}
    static java.util.List<Track> listed(Context context,Computer computer,String which,String[] source)throws IOException{
        java.util.List<Track> tracks=new java.util.ArrayList<>();source[0]=null;
        JSONObject value=ask(context,computer,of("phone",which));JSONObject listed=value==null?null:value.optJSONObject("tracks");
        if(listed==null)return tracks;
        String provider=listed.optString("provider");JSONArray songs=listed.optJSONArray("tracks");
        if(!provider.equals("spotify")&&!provider.equals("youtube"))return tracks;
        source[0]=provider;
        for(int i=0;songs!=null&&i<songs.length();i++){
            JSONObject song=songs.optJSONObject(i);if(song==null||song.isNull("id"))continue;String id=song.optString("id");if(id.isEmpty())continue;
            StringBuilder artists=new StringBuilder();JSONArray names=song.optJSONArray("artists");
            for(int n=0;names!=null&&n<names.length();n++){if(n>0)artists.append(", ");artists.append(names.optString(n));}
            tracks.add(new Track(provider.equals("spotify")?"spotify:track:"+id:id,song.optString("title"),artists.toString(),song.optString("album"),provider,song.optLong("duration")*1000,song.isNull("cover")?"":song.optString("cover")));
        }
        return tracks;
    }
    /** Has the computer like a song by its link, on the service it is signed in to. */
    static void likeThere(Context context,String link)throws IOException{likeThere(context,chosen(context),link);}
    static void likeThere(Context context,Computer computer,String link)throws IOException{ask(context,computer,of("phone",of("like",link)));}
    /** Tells the computer a song became a favorite here or stopped being one. The computer likes it on its service
     *  when that is the song's own, and otherwise only keeps it in its list of favorites. A Sonora from before that
     *  list is asked the one thing it knows, to like the song. */
    static void favoriteThere(Context context,Computer computer,Track track,String link,boolean on)throws IOException{
        try{
            JSONObject said=new JSONObject().put("provider",track.source).put("link",link);
            if(on){
                JSONArray artists=new JSONArray();for(String name:track.artist.split(", "))if(!name.isEmpty())artists.put(name);
                String id=track.id.startsWith("spotify:track:")?track.id.substring(14):track.id;
                said.put("track",new JSONObject().put("id",id).put("title",track.title).put("artists",artists).put("album",track.album).put("cover",track.artwork.isEmpty()?JSONObject.NULL:track.artwork).put("duration",track.duration/1000));
            }
            try{ask(context,computer,of("phone",of(on?"favorite":"unfavorite",said)));}
            catch(Refused e){if(!e.why.equals("malformed"))throw e;if(on)likeThere(context,computer,link);}
        }catch(org.json.JSONException e){throw new IOException(e);}
    }
    /** The link the desktop knows a song of the phone's by, or null when it cannot play it from one. */
    static String link(Track track){
        if(track.source.equals("spotify"))return track.id.startsWith("spotify:")?track.id:"spotify:track:"+track.id;
        if(track.source.equals("youtube"))return "https://music.youtube.com/watch?v="+track.id;
        return null;
    }
    /** The song the computer plays as one of the phone's own, or null when it comes from a service the phone
     *  does not share with it. */
    static Track track(JSONObject current){return song(current.optJSONObject("track"),current.optString("provider"));}
    /** One of the computer's songs as the phone's own, when its id is one the phone's service would know. */
    private static Track song(JSONObject song,String provider){
        if(song==null||song.isNull("id"))return null;
        String id=song.optString("id");StringBuilder artists=new StringBuilder();JSONArray names=song.optJSONArray("artists");
        for(int i=0;names!=null&&i<names.length();i++){if(i>0)artists.append(", ");artists.append(names.optString(i));}
        String source=provider.equals("spotify")?"spotify":provider.equals("youtube")?"youtube":null;
        if(source==null||!id.matches(source.equals("spotify")?"[A-Za-z0-9]{22}":"[A-Za-z0-9_-]{11}"))return null;
        return new Track(source.equals("spotify")?"spotify:track:"+id:id,song.optString("title"),artists.toString(),song.optString("album"),source,song.optLong("duration")*1000,song.isNull("cover")?"":song.optString("cover"));
    }
    /** The same song as something to show, whichever service it is from. */
    static Track shown(JSONObject current){
        JSONObject song=current.optJSONObject("track");if(song==null)return null;
        StringBuilder artists=new StringBuilder();JSONArray names=song.optJSONArray("artists");
        for(int i=0;names!=null&&i<names.length();i++){if(i>0)artists.append(", ");artists.append(names.optString(i));}
        return new Track("desktop:"+song.optString("id",song.optString("title")),song.optString("title"),artists.toString(),song.optString("album"),"desktop",song.optLong("duration")*1000,song.isNull("cover")?"":song.optString("cover"));
    }
}
