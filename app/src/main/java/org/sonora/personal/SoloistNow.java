package org.sonora.personal;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * What this phone's Soloist says plays, whoever started it: Sonora, a Spotify app that picked the phone, or another
 * device of the account. SoloistRemote keeps of Soloist's messages only what Sonora's own player needs; this keeps the
 * whole picture (the song with its album and cover, its place, the options, what comes next) for the window that
 * shows it, SoloistNowScreen.
 *
 * The messages are read as a phone's Soloist 2.0 was seen to word them:
 *   auth_state       {logged_in, is_active, device_name}
 *   device_changed   {is_active, device_name}
 *   playback_state   {status, item, position, is_active, options}, also the answer to get_state
 *   track_changed    {item}
 *   playback_changed {status}                        "playing", "paused", "buffering" or "idle"
 *   position_sync    {position}                      {position_ms, timestamp_ms, speed}
 *   options_changed  {options}                       {shuffle, repeat: "off", "context" or "track"}
 *   queue_changed    {upcoming: [{source, item}]}, also the answer to get_queue
 * with item = {uri, decorations: {identity.name, creators[].entity.decorations.identity.name,
 * parent.entity.decorations.identity.name, visual_identity.cover[]{url, size}, playback.duration_ms}}.
 */
final class SoloistNow{
    private SoloistNow(){}

    /** A song as Soloist tells of it. */
    static final class Song{
        final String uri,title,artist,album,cover,thumb;final long duration;
        Song(String uri,String title,String artist,String album,String cover,String thumb,long duration){
            this.uri=uri;this.title=title;this.artist=artist;this.album=album;this.cover=cover;this.thumb=thumb;this.duration=duration;
        }
    }

    /** Everything Soloist told, as of its last message. Never changed: each message makes another. */
    static final class Seen{
        final boolean signedIn,active,shuffle;final String device,status,repeat;
        /** The song, or null while Soloist holds none. */
        final Song song;
        /** The place in the song at `stamp` on the clock, and how fast it moves from there. */
        final long position,stamp;final double speed;
        final List<Song> next;
        Seen(boolean signedIn,boolean active,String device,String status,Song song,long position,long stamp,double speed,boolean shuffle,String repeat,List<Song> next){
            this.signedIn=signedIn;this.active=active;this.device=device;this.status=status;this.song=song;
            this.position=position;this.stamp=stamp;this.speed=speed;this.shuffle=shuffle;this.repeat=repeat;this.next=next;
        }
        boolean playing(){return song!=null&&(status.equals("playing")||status.equals("buffering"));}
        /** The place in the song at a moment of the clock: Soloist tells it now and then, not every second. */
        long place(long now){
            long at=position+(playing()&&speed>0&&now>stamp?(long)((now-stamp)*speed):0);
            long length=song==null?0:song.duration;
            return Math.max(0,length>0?Math.min(length,at):at);
        }
    }
    static final Seen NONE=new Seen(false,false,"","idle",null,0,0,0,false,"off",Collections.emptyList());

    /** How many of the songs that come next are kept. */
    static final int NEXT=20;

    // ---- Reading a message -------------------------------------------------------------------------------

    private static JSONObject in(JSONObject o,String... path){for(String key:path){if(o==null)return null;o=o.optJSONObject(key);}return o;}
    private static String text(JSONObject o,String key){return o==null||o.isNull(key)?"":o.optString(key,"");}
    private static String name(JSONObject entity){return text(in(entity,"decorations","identity"),"name");}

    /** The song of an "item", or null for none: Soloist words an empty place as an item without an address. */
    static Song song(JSONObject item){
        String uri=text(item,"uri");
        if(uri.isEmpty())return null;
        JSONObject worn=item.optJSONObject("decorations");
        StringBuilder by=new StringBuilder();
        JSONArray made=worn==null?null:worn.optJSONArray("creators");
        for(int i=0;made!=null&&i<made.length();i++){
            String one=name(in(made.optJSONObject(i),"entity"));
            if(!one.isEmpty())by.append(by.length()>0?", ":"").append(one);
        }
        // Covers come small, default, large and xlarge: the large one for the song that plays, the small one for a row.
        String large="",small="",first="";
        JSONArray covers=in(worn,"visual_identity")==null?null:in(worn,"visual_identity").optJSONArray("cover");
        for(int i=0;covers!=null&&i<covers.length();i++){
            JSONObject one=covers.optJSONObject(i);String url=text(one,"url"),size=text(one,"size");
            if(!url.startsWith("https://"))continue;
            if(first.isEmpty())first=url;
            if(size.equals("large")||(size.equals("xlarge")&&large.isEmpty()))large=url;
            if(size.equals("small")||(size.equals("default")&&small.isEmpty()))small=url;
        }
        JSONObject played=in(worn,"playback");
        return new Song(uri,name(item),by.toString(),name(in(worn,"parent","entity")),large.isEmpty()?first:large,small.isEmpty()?first:small,
            played==null?0:Math.max(0,played.optLong("duration_ms",0)));
    }

    /** What is seen after one more message, or `was` itself when the message changes nothing shown. */
    static Seen after(Seen was,JSONObject message,long now){
        String type=message.optString("type");
        boolean signedIn=was.signedIn,active=was.active,shuffle=was.shuffle;
        String device=was.device,status=was.status,repeat=was.repeat;
        Song song=was.song;long position=was.position,stamp=was.stamp;double speed=was.speed;
        List<Song> next=was.next;
        switch(type){
            case "auth_state":
                signedIn=message.optBoolean("logged_in",false);
                // A Soloist that is signed out plays nothing, whatever it showed before.
                if(!signedIn){song=null;status="idle";position=0;stamp=now;speed=0;next=Collections.emptyList();}
                break;
            case "device_changed":break;
            case "playback_state":
                signedIn=true;
                song=song(message.optJSONObject("item"));
                break;
            case "track_changed":
                song=song(message.optJSONObject("item"));
                // Another song starts from its beginning until Soloist tells its place.
                if(song==null||was.song==null||!song.uri.equals(was.song.uri)){position=0;stamp=now;speed=was.playing()?1:0;}
                break;
            case "playback_changed":case "position_sync":case "options_changed":break;
            case "queue_changed":{
                List<Song> found=new ArrayList<>();
                JSONArray upcoming=message.optJSONArray("upcoming");
                for(int i=0;upcoming!=null&&i<upcoming.length()&&found.size()<NEXT;i++){
                    Song one=song(in(upcoming.optJSONObject(i),"item"));
                    if(one!=null)found.add(one);
                }
                next=Collections.unmodifiableList(found);
                break;
            }
            default:return was;
        }
        if(message.has("is_active"))active=message.optBoolean("is_active",active);
        if(!text(message,"device_name").isEmpty())device=text(message,"device_name");
        if(type.equals("playback_state")||type.equals("playback_changed")){
            String told=text(message,"status");
            if(!told.isEmpty()){
                Seen before=new Seen(signedIn,active,device,status,song,position,stamp,speed,shuffle,repeat,next);
                boolean moved=before.playing();
                status=told;
                boolean moves=song!=null&&(told.equals("playing")||told.equals("buffering"));
                // A song that stops stays where it was; one that starts moves on from there until its place is told.
                if(moved&&!moves){position=before.place(now);stamp=now;speed=0;}
                else if(!moved&&moves){stamp=now;if(speed<=0)speed=1;}
            }
        }
        if(type.equals("playback_state")||type.equals("position_sync")){
            JSONObject where=message.optJSONObject("position");
            if(where!=null&&where.has("position_ms")){
                position=Math.max(0,where.optLong("position_ms",0));
                long at=where.optLong("timestamp_ms",0);stamp=at>0?at:now;
                speed=where.has("speed")?where.optDouble("speed",0):speed;
            }
        }
        if(type.equals("playback_state")||type.equals("options_changed")){
            JSONObject options=message.optJSONObject("options");
            if(options!=null){
                shuffle=options.optBoolean("shuffle",shuffle);
                String told=text(options,"repeat");if(told.equals("off")||told.equals("context")||told.equals("track"))repeat=told;
            }
        }
        return new Seen(signedIn,active,device,status,song,position,stamp,speed,shuffle,repeat,next);
    }

    /** The repeat a tap on its button asks for: none, then the whole list, then the one song. */
    static String repeatAfter(String repeat){return repeat.equals("off")?"context":repeat.equals("context")?"track":"off";}

    /**
     * Whether what Soloist plays is the song Sonora's own player holds: then the buttons go to Sonora's player, which
     * keeps its queue, the sound's focus and the notification in step, and Soloist follows. Anything else Soloist
     * plays was started from a Spotify app, and the buttons go to Soloist itself.
     */
    static boolean sonoras(String source,String held,boolean busy,String soloist){
        if(!"spotify".equals(source))return false;
        return busy||(held!=null&&!held.isEmpty()&&held.equals(soloist));
    }

    /** 2:05, or 1:02:05 for a long episode. */
    static String clock(long ms){
        long s=Math.max(0,ms)/1000;
        return s>=3600?String.format(java.util.Locale.ROOT,"%d:%02d:%02d",s/3600,s/60%60,s%60):String.format(java.util.Locale.ROOT,"%d:%02d",s/60,s%60);
    }

    // ---- What is seen now --------------------------------------------------------------------------------

    private static Seen seen=NONE;
    private static final List<Runnable> listeners=new CopyOnWriteArrayList<>();
    static synchronized Seen seen(){return seen;}
    /** A message of Soloist, from the thread that reads them. */
    static void heard(JSONObject message){
        synchronized(SoloistNow.class){
            Seen is=after(seen,message,System.currentTimeMillis());
            if(is==seen)return;
            seen=is;
        }
        for(Runnable listener:listeners)listener.run();
    }
    /** The connection to Soloist is gone: what it last told is no longer known to be true. */
    static void gone(){
        synchronized(SoloistNow.class){if(seen==NONE)return;seen=NONE;}
        for(Runnable listener:listeners)listener.run();
    }
    /** Run on whichever thread a change is heard on. */
    static void listen(Runnable listener){listeners.add(listener);}
    static void unlisten(Runnable listener){listeners.remove(listener);}
}
