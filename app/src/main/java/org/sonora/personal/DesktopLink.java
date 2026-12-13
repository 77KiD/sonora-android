package org.sonora.personal;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The Sonora on the listener's computer, reached over the local network. It is spoken to in the one-line commands
 * its own command line sends, each on a connection of its own. The code `sonora link` printed there is never sent:
 * each connection opens with the two proving to one another that they hold it, and is sealed from then on, see
 * {@link LinkChannel}.
 */
final class DesktopLink {
    static final int PORT=47855;
    /** The protocol of the desktop's command line; a Sonora that speaks another refuses the line. */
    private static final int VERSION=2;
    private static final String ASK="sonora-link?",ANSWER="sonora-link ";
    private static volatile String code;
    private static volatile boolean read;

    private DesktopLink(){}

    static String host(Context context){return context.getSharedPreferences("desktop",0).getString("host","");}
    static String name(Context context){return context.getSharedPreferences("desktop",0).getString("name","");}
    static boolean paired(Context context){return !host(context).isEmpty()&&code(context)!=null;}
    private static synchronized String code(Context context){
        if(!read){read=true;moved(context);code=codeOf(context,host(context));}
        return code;
    }
    // Several computers can be paired with. One of them is the one in use: `host` and `name` are its, and all that
    // is asked without naming a computer is asked of it. The others keep their address, name and code, each code
    // in a store of its own, for the playback device menu to show them and to change over to them.
    /** Where the code of the computer at `host` is kept. */
    private static String store(String host){
        StringBuilder name=new StringBuilder("desktop_link_");
        for(byte each:host.getBytes(StandardCharsets.UTF_8))name.append(Character.forDigit((each>>4)&15,16)).append(Character.forDigit(each&15,16));
        return name.toString();
    }
    private static String codeOf(Context context,String host){
        if(host.isEmpty())return null;
        try{String held=new SecureStore(context,store(host)).read();if(held!=null)return held;}catch(Exception ignored){}
        // The one store of before, while its code could not be moved to a store of its own.
        if(context.getSharedPreferences("desktop",0).contains("all"))return null;
        try{return new SecureStore(context,"desktop_link").read();}catch(Exception e){return null;}
    }
    /** A pairing from before there could be several had its code in one store: it becomes the first of the list. */
    private static void moved(Context context){
        android.content.SharedPreferences kept=context.getSharedPreferences("desktop",0);
        String host=kept.getString("host","");
        if(host.isEmpty()||kept.contains("all"))return;
        try{
            SecureStore old=new SecureStore(context,"desktop_link");String code=old.read();
            if(code==null)return;
            new SecureStore(context,store(host)).save(code);
            write(context,java.util.Collections.singletonList(new String[]{host,kept.getString("name","")}));
            old.clear();
        }catch(Exception ignored){}
    }
    private static void write(Context context,java.util.List<String[]> list){
        JSONArray all=new JSONArray();
        try{for(String[] each:list)all.put(new JSONObject().put("host",each[0]).put("name",each[1]));}catch(org.json.JSONException ignored){}
        context.getSharedPreferences("desktop",0).edit().putString("all",all.toString()).apply();
    }
    /** Every computer paired with, as address and name, in the order they were paired. */
    static synchronized java.util.List<String[]> all(Context context){
        moved(context);
        java.util.List<String[]> list=new java.util.ArrayList<>();
        try{
            JSONArray all=new JSONArray(context.getSharedPreferences("desktop",0).getString("all","[]"));
            for(int i=0;i<all.length();i++){JSONObject each=all.getJSONObject(i);list.add(new String[]{each.getString("host"),each.optString("name")});}
        }catch(org.json.JSONException ignored){}
        return list;
    }
    /** Pairs with a computer, or with one already paired anew, and makes it the one in use. */
    static synchronized void keep(Context context,String host,String name,String code)throws Exception{
        java.util.List<String[]> list=all(context);
        new SecureStore(context,store(host)).save(code);
        list.removeIf(each->each[0].equals(host));list.add(new String[]{host,name});write(context,list);
        DesktopLink.code=code;read=true;tells=false;
        context.getSharedPreferences("desktop",0).edit().putString("host",host).putString("name",name).apply();
    }
    /** Makes another paired computer the one in use. False when it is not paired with. */
    static synchronized boolean choose(Context context,String host){
        for(String[] each:all(context))if(each[0].equals(host)){
            String held=codeOf(context,host);if(held==null)return false;
            code=held;read=true;tells=false;
            context.getSharedPreferences("desktop",0).edit().putString("host",host).putString("name",each[1]).apply();
            return true;
        }
        return false;
    }
    /** Ends the pairing with the computer in use. One of those left, if any, is in use from then on. */
    static synchronized void forget(Context context){
        String host=host(context);java.util.List<String[]> list=all(context);
        new SecureStore(context,store(host)).clear();new SecureStore(context,"desktop_link").clear();
        list.removeIf(each->each[0].equals(host));code=null;read=true;tells=false;
        if(list.isEmpty()){context.getSharedPreferences("desktop",0).edit().clear().apply();return;}
        write(context,list);String[] next=list.get(0);code=codeOf(context,next[0]);
        context.getSharedPreferences("desktop",0).edit().putString("host",next[0]).putString("name",next[1]).apply();
    }
    /** What the paired computer at `host` plays, or null when it plays nothing; it need not be the one in use. */
    static JSONObject currentAt(Context context,String host)throws IOException{
        String held;synchronized(DesktopLink.class){moved(context);held=codeOf(context,host);}
        if(held==null)throw new Refused("unpaired");
        JSONObject value=ask(host,held,of("playback","current-track"));
        return value==null?null:value.optJSONObject("current");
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
        try(Socket socket=new Socket();LinkChannel channel=LinkChannel.open(socket,host,code,20000)){
            channel.send(new JSONObject().put("v",VERSION).put("body",body).toString());
            String line=channel.receive();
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
    static JSONObject ask(Context context,Object body)throws IOException{
        String code=code(context),host=host(context);
        if(code==null||host.isEmpty())throw new Refused("unpaired");
        return ask(host,code,body);
    }
    private static JSONObject of(String key,Object value)throws IOException{try{return new JSONObject().put(key,value);}catch(org.json.JSONException e){throw new IOException(e);}}

    /** Whether the computer is a Sonora that only knows the plain word to wait with. */
    private static volatile boolean plainWait;
    /** Whether the computer is a Sonora from before phones said who they are as they wait. */
    private static volatile boolean unnamed;
    // The other phones paired with the same computer. Each says who it is as it waits there, and the computer
    // carries a song from one to another: it tells which phones wait, and passes on what one hands another.
    /** This phone among those that wait at a computer: an id of its own, made once. */
    static String phoneId(Context context){
        android.content.SharedPreferences kept=context.getSharedPreferences("link_phone",0);String id=kept.getString("id","");
        if(id.isEmpty()){id=java.util.UUID.randomUUID().toString();kept.edit().putString("id",id).apply();}
        return id;
    }
    /** The name the other phones show this one under: the one its owner gave it, or its model. */
    static String phoneName(Context context){
        String name=null;try{name=android.provider.Settings.Global.getString(context.getContentResolver(),"device_name");}catch(Exception ignored){}
        if(name==null||name.trim().isEmpty())name=android.os.Build.MODEL;
        name=name.trim();return name.length()>30?name.substring(0,30):name;
    }
    private static String letters(String text){return android.util.Base64.encodeToString(text.getBytes(StandardCharsets.UTF_8),android.util.Base64.URL_SAFE|android.util.Base64.NO_WRAP|android.util.Base64.NO_PADDING);}
    /** Says one line that is no command of the command line's, and gives the line answered. */
    private static String say(Context context,String line)throws IOException{
        String code=code(context),host=host(context);
        if(code==null||host.isEmpty())throw new Refused("unpaired");
        try(Socket socket=new Socket();LinkChannel channel=LinkChannel.open(socket,host,code,20000)){
            channel.send(line);String answer=channel.receive();
            if(answer==null)throw new Refused("unreachable");
            return answer.trim();
        }catch(Refused e){throw e;
        }catch(IOException e){throw new Refused("unreachable");}
    }
    /** The other phones that have Sonora open and wait at the computer in use, id to name. None when the computer
     *  is a Sonora from before it carried songs between phones. */
    static Map<String,String> phones(Context context)throws IOException{
        Map<String,String> found=new LinkedHashMap<>();String answer=say(context,"phones");
        if(!answer.equals("phones")&&!answer.startsWith("phones "))return found;
        String own=phoneId(context);
        for(String word:answer.substring(6).trim().split(" ")){
            int cut=word.indexOf(':');if(cut<=0||word.substring(0,cut).equals(own))continue;
            try{found.put(word.substring(0,cut),new String(android.util.Base64.decode(word.substring(cut+1),android.util.Base64.URL_SAFE),StandardCharsets.UTF_8));}catch(IllegalArgumentException ignored){}
        }
        return found;
    }
    /** Hands the phone `id` what `said` holds, a song and its queue as the phones read them. False when that phone
     *  no longer waits at the computer. */
    static boolean hand(Context context,String id,String said)throws IOException{
        return say(context,"hand "+id+" "+android.util.Base64.encodeToString(said.getBytes(StandardCharsets.UTF_8),android.util.Base64.NO_WRAP)).equals("handed");
    }
    /** Whether the computer is connected and says so itself when what it plays changes, so it need not be asked
     *  over and over. */
    private static volatile boolean tells;
    static boolean tells(){return tells;}
    /** Stays connected and runs `pushed` each time the computer asks this phone to go on with its song, until
     *  `open` is closed from another thread. `reached` runs once each time the computer is reached, and `liked`
     *  each time its liked songs change, `played` each time what it plays does. A lost connection is made again after a while. */
    static void await(Context context,Socket[] open,Runnable pushed,Runnable reached,Runnable liked,Runnable played,java.util.function.Consumer<String> taken){
        // Asked anew each time the window comes to the front: the computer may have been brought up to date since.
        plainWait=false;unnamed=false;
        while(open[0]!=null){
            boolean told=false,again=false;
            String code=code(context),host=host(context);if(code==null||host.isEmpty())return;
            try(Socket socket=new Socket()){
                synchronized(open){if(open[0]==null)return;open[0]=socket;}
                LinkChannel channel=LinkChannel.open(socket,host,code,30000);
                channel.send(plainWait?"wait":unnamed?"wait favorites playing":"wait favorites playing as="+phoneId(context)+":"+letters(phoneName(context)));
                for(String line;(line=channel.receive())!=null;){
                    if(line.equals("push"))pushed.run();else if(line.equals("favorites"))liked.run();else if(line.equals("playing"))played.run();
                    else if(line.startsWith("take "))taken.accept(line.substring(5).trim());
                    // A Sonora from before it knew a word answers the line as a command it cannot read: one from
                    // before phones named themselves is asked without the name, one from before it told of
                    // favorites with the plain word.
                    else if(!line.equals("ping")){if(plainWait||told||!line.startsWith("{"))return;if(unnamed)plainWait=true;else unnamed=true;again=true;break;}
                    if(!told){told=true;tells=!plainWait;reached.run();}
                }
            // A computer that holds another code, takes none for now or is a Sonora from before the sealed
            // connection is not asked over and over: each try would count there as a wrong code.
            }catch(Refused no){if(!no.why.equals("unreachable")){tells=false;return;}
            }catch(IOException lost){}
            tells=false;
            if(again)continue;
            if(open[0]==null)return;
            try{Thread.sleep(5000);}catch(InterruptedException stopped){return;}
        }
    }
    /** What the computer plays, or null when it plays nothing. */
    static JSONObject current(Context context)throws IOException{
        JSONObject value=ask(context,of("playback","current-track"));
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
    static java.util.List<Track> listed(Context context,String which,String[] source)throws IOException{
        java.util.List<Track> tracks=new java.util.ArrayList<>();source[0]=null;
        JSONObject value=ask(context,of("phone",which));JSONObject listed=value==null?null:value.optJSONObject("tracks");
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
    static void likeThere(Context context,String link)throws IOException{ask(context,of("phone",of("like",link)));}
    /** Tells the computer a song became a favorite here or stopped being one. The computer likes it on its service
     *  when that is the song's own, and otherwise only keeps it in its list of favorites. A Sonora from before that
     *  list is asked the one thing it knows, to like the song. */
    static void favoriteThere(Context context,Track track,String link,boolean on)throws IOException{
        try{
            JSONObject said=new JSONObject().put("provider",track.source).put("link",link);
            if(on){
                JSONArray artists=new JSONArray();for(String name:track.artist.split(", "))if(!name.isEmpty())artists.put(name);
                String id=track.id.startsWith("spotify:track:")?track.id.substring(14):track.id;
                said.put("track",new JSONObject().put("id",id).put("title",track.title).put("artists",artists).put("album",track.album).put("cover",track.artwork.isEmpty()?JSONObject.NULL:track.artwork).put("duration",track.duration/1000));
            }
            try{ask(context,of("phone",of(on?"favorite":"unfavorite",said)));}
            catch(Refused e){if(!e.why.equals("malformed"))throw e;if(on)likeThere(context,link);}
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
