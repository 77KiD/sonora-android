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
 * The Sonora on the listener's computer, reached over the local network. It is spoken to in the one-line commands
 * its own command line sends, each on a connection of its own that opens with the code `sonora link` printed there.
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
        if(!read){read=true;try{code=new SecureStore(context,"desktop_link").read();}catch(Exception e){code=null;}}
        return code;
    }
    static synchronized void keep(Context context,String host,String name,String code)throws Exception{
        new SecureStore(context,"desktop_link").save(code);DesktopLink.code=code;read=true;
        context.getSharedPreferences("desktop",0).edit().putString("host",host).putString("name",name).apply();
    }
    static synchronized void forget(Context context){
        new SecureStore(context,"desktop_link").clear();code=null;read=true;
        context.getSharedPreferences("desktop",0).edit().clear().apply();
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
    static JSONObject ask(Context context,Object body)throws IOException{
        String code=code(context),host=host(context);
        if(code==null||host.isEmpty())throw new Refused("unpaired");
        return ask(host,code,body);
    }
    private static JSONObject of(String key,Object value)throws IOException{try{return new JSONObject().put(key,value);}catch(org.json.JSONException e){throw new IOException(e);}}

    /** Stays connected and runs `pushed` each time the computer asks this phone to go on with its song, until
     *  `open` is closed from another thread. A lost connection is made again after a while. */
    static void await(Context context,Socket[] open,Runnable pushed){
        while(open[0]!=null){
            String code=code(context),host=host(context);if(code==null||host.isEmpty())return;
            try(Socket socket=new Socket()){
                synchronized(open){if(open[0]==null)return;open[0]=socket;}
                socket.connect(new InetSocketAddress(host,PORT),3000);socket.setSoTimeout(30000);
                socket.getOutputStream().write(("sonora-link 1 "+code+"\nwait\n").getBytes(StandardCharsets.UTF_8));socket.getOutputStream().flush();
                BufferedReader lines=new BufferedReader(new InputStreamReader(socket.getInputStream(),StandardCharsets.UTF_8));
                for(String line;(line=lines.readLine())!=null;){if(line.equals("push"))pushed.run();else if(!line.equals("ping"))return;}
            }catch(IOException lost){}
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
    /** Has the computer play a song from a link, from `seconds` into it. */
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
    static void play(Context context,String link,long seconds)throws IOException{
        // A Spotify song this phone just played is one the computer follows as playing elsewhere: it takes that
        // over itself, place and queue included. Asked for by link instead, it would steer the phone.
        boolean taken=false;
        try{ask(context,of("playback","here"));taken=true;}catch(Refused notElsewhere){if(notElsewhere.why.equals("unreachable")||notElsewhere.why.equals("refused")||notElsewhere.why.equals("locked"))throw notElsewhere;}
        // It starts the song itself, also one this phone had already stopped.
        if(taken)return;
        ask(context,of("queue",of("play",new JSONArray().put(of("link",link)))));
        if(seconds>3)seek(context,seconds);
        // A song the computer already holds paused is not started by being asked for again.
        playback(context,"play");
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
    /** The link the desktop knows a song of the phone's by, or null when it cannot play it from one. */
    static String link(Track track){
        if(track.source.equals("spotify"))return track.id.startsWith("spotify:")?track.id:"spotify:track:"+track.id;
        if(track.source.equals("youtube"))return "https://music.youtube.com/watch?v="+track.id;
        return null;
    }
    /** The song the computer plays as one of the phone's own, or null when it comes from a service the phone
     *  does not share with it. */
    static Track track(JSONObject current){
        JSONObject song=current.optJSONObject("track");String provider=current.optString("provider");
        if(song==null||song.isNull("id"))return null;
        String id=song.optString("id");StringBuilder artists=new StringBuilder();JSONArray names=song.optJSONArray("artists");
        for(int i=0;names!=null&&i<names.length();i++){if(i>0)artists.append(", ");artists.append(names.optString(i));}
        String source=provider.equals("spotify")?"spotify":provider.equals("youtube")?"youtube":null;
        if(source==null||id.isEmpty())return null;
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
