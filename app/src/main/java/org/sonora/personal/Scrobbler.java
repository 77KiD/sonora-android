package org.sonora.personal;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Scrobbling to Last.fm, Libre.fm, ListenBrainz, Maloja and teal.fm, under the desktop's rules. What each
 * service is sent, and how, is the desktop's own code in the native library; this class follows playback,
 * times what was really heard, and keeps the listens a service could not take until it can.
 *
 * A play counts once half of the song, or four minutes of it, has been heard, with seeks left out; a song under
 * thirty seconds never counts; a station never does. A pause and resume keeps the play and its start time.
 * While a song plays the services that show it are told, and told again when it stops.
 */
final class Scrobbler {
    static final String[] SERVICES={"lastfm","librefm","listenbrainz","maloja","tealfm"};
    private static final String PREFS="scrobbling";
    /** The most listens kept for one service: past it the oldest go first. */
    private static final int LIMIT=2000;
    /** How long a service is left alone after a failed attempt; each failure in a row doubles it, up to the longest. */
    private static final long FIRST_WAIT=60_000,LONGEST_WAIT=30*60_000L;
    private static final Handler main=new Handler(Looper.getMainLooper());
    /** One line of requests a service, so each hears what happened in the order it happened. */
    private static final Map<String,ExecutorService> lines=new ConcurrentHashMap<>();
    private static ExecutorService line(String service){return lines.computeIfAbsent(service,s->Executors.newSingleThreadExecutor());}
    private static Context app;

    // ---- Accounts --------------------------------------------------------------------------------
    /** The linked accounts as read once from the encrypted store; an empty object stands for none. */
    private static final Map<String,JSONObject> accounts=new ConcurrentHashMap<>();
    private static final JSONObject NONE=new JSONObject();
    static JSONObject account(Context context,String service){
        JSONObject known=accounts.get(service);
        if(known==null){
            known=NONE;
            try{String saved=new SecureStore(context,"scrobble_"+service).read();if(saved!=null){JSONObject read=new JSONObject(saved);if(!read.optString("session").isEmpty())known=read;}}
            catch(Exception e){android.util.Log.w("Sonora","scrobble "+service+" account unreadable ("+e.getClass().getSimpleName()+")");}
            accounts.put(service,known);
        }
        return known==NONE?null:known;
    }
    static boolean linked(Context context,String service){return account(context,service)!=null;}
    /** What the account is called: its user name, or the server it lives on. */
    static String name(Context context,String service){JSONObject a=account(context,service);return a==null?"":a.optString("name");}
    private static android.content.SharedPreferences prefs(Context context){return context.getSharedPreferences(PREFS,0);}
    static boolean enabled(Context context,String service){return prefs(context).getBoolean("on_"+service,true);}
    static void setEnabled(Context context,String service,boolean on){
        prefs(context).edit().putBoolean("on_"+service,on).apply();
        Context c=context.getApplicationContext();
        // A service switched off stops showing the song; one switched on is sent what waited for it.
        if(on)line(service).execute(()->flush(c,service));else if(shown.remove(service))stopped(c,service);
    }
    /** Whether a source's plays go to the linked services. Off for one that already scrobbles by itself, so no listen counts twice. */
    static boolean scrobbles(Context context,String source){return prefs(context).getBoolean("source_"+source,true);}
    static void setScrobbles(Context context,String source,boolean on){prefs(context).edit().putBoolean("source_"+source,on).apply();}
    /** Whether the service refused the account's API key the last time it was used. */
    static boolean keyRefused(Context context,String service){return prefs(context).getBoolean("refused_"+service,false);}
    private static boolean live(Context context,String service){return linked(context,service)&&enabled(context,service);}
    static boolean any(Context context){for(String service:SERVICES)if(live(context,service))return true;return false;}

    private static void keep(Context context,String service,JSONObject account)throws Exception{
        new SecureStore(context,"scrobble_"+service).save(account.toString());
        accounts.put(service,account);prefs(context).edit().putBoolean("on_"+service,true).remove("refused_"+service).apply();
        Context c=context.getApplicationContext();line(service).execute(()->flush(c,service));
    }
    /** Unlinks a service: its account and the listens waiting for it are dropped. */
    static void forget(Context context,String service){
        Context c=context.getApplicationContext();
        if(shown.remove(service))stopped(c,service);
        line(service).execute(()->{
            new SecureStore(c,"scrobble_"+service).clear();accounts.put(service,NONE);
            prefs(c).edit().remove("on_"+service).remove("refused_"+service).apply();backlog(c,service).delete();
        });
        accounts.put(service,NONE);
    }

    // ---- Linking: these ask the service, so they are not for the main thread ------------------------
    private static JSONObject ask(String command,JSONObject data)throws Exception{return NativeBridge.INSTANCE.call(command,data);}
    /** Last.fm and Libre.fm: the page to approve the link on, and the address that page goes to when it is approved. */
    static JSONObject begin(String service,JSONObject typed)throws Exception{return ask("scrobble_begin",new JSONObject(typed.toString()).put("service",service));}
    /** Last.fm and Libre.fm: trades the token the approval page came back with for the account, and keeps it. */
    static void finish(Context context,String service,JSONObject typed,String token)throws Exception{
        keep(context,service,ask("scrobble_session",new JSONObject(typed.toString()).put("service",service).put("token",token)).getJSONObject("account"));
    }
    /** The other services: checks what was typed with the service and keeps the account it makes. */
    static void connect(Context context,String service,JSONObject typed)throws Exception{
        keep(context,service,ask("scrobble_connect",new JSONObject(typed.toString()).put("service",service)).getJSONObject("account"));
    }
    /** How many listens one request to a service carries. */
    private static int batch(String service){return service.equals("lastfm")||service.equals("listenbrainz")?50:1;}

    // ---- The play: all of this runs on the main thread ----------------------------------------------
    private static String key;
    private static JSONObject play;
    private static String source;
    /** How long the play has sounded before the stretch now running, and when that stretch began (0 while silent). */
    private static long listened,since,position,checked;
    private static final Set<String> sent=new HashSet<>();
    /** The services showing the song as playing now. */
    private static final Set<String> shown=ConcurrentHashMap.newKeySet();

    /** What a song is to a service. A song with no artist or no title cannot be sent anywhere. */
    private static JSONObject listen(Track track,long at){
        try{
            String artist=track.artist.trim(),title=track.title.trim();
            if(artist.isEmpty()||title.isEmpty())return null;
            JSONObject o=new JSONObject().put("artist",artist).put("title",title).put("album",track.album.trim()).put("duration",Math.max(0,track.duration)).put("at",at);
            // Where it played, when that is a public streaming service and not a file or the listener's own server.
            String id=track.id;
            switch(track.source){
                case "youtube":o.put("source",new JSONObject().put("domain","music.youtube.com").put("name","YouTube Music").put("url","https://music.youtube.com/watch?v="+id).put("youtube",id));break;
                case "spotify":{String bare=id.startsWith("spotify:track:")?id.substring(14):id;if(bare.matches("[A-Za-z0-9]+"))o.put("source",new JSONObject().put("domain","spotify.com").put("name","Spotify").put("url","https://open.spotify.com/track/"+bare).put("spotify",true));break;}
                case "tidal":if(id.matches("\\d+"))o.put("source",new JSONObject().put("domain","tidal.com").put("name","TIDAL").put("url","https://tidal.com/browse/track/"+id));break;
                case "deezer":if(id.matches("\\d+"))o.put("source",new JSONObject().put("domain","deezer.com").put("name","Deezer").put("url","https://www.deezer.com/track/"+id));break;
            }
            return o;
        }catch(Exception e){return null;}
    }
    private static boolean muted(Context context){return source!=null&&!source.equals("local")&&!scrobbles(context,source);}

    /**
     * A song starts. One taken up again where it was (`from` past its start) is the same play, timed from when it
     * really began; anything else is a new one, and the play before it stops showing.
     */
    static void began(Context context,Track track,long from){
        app=context.getApplicationContext();
        if(track==null)return;
        if(track.key().equals(key)&&from>0)return;
        end(app);
        // A station's song is only what its note says, so no service hears of it.
        if(track.source.equals(Radio.SOURCE)||!NativeBridge.INSTANCE.available)return;
        key=track.key();source=track.source;play=listen(track,System.currentTimeMillis());listened=0;since=0;position=Math.max(0,from);checked=0;sent.clear();
    }
    /** The song stopped for good, or another takes its place. */
    static void ended(Context context){end(context.getApplicationContext());}
    private static void end(Context context){
        hide(context);key=null;play=null;source=null;listened=0;since=0;sent.clear();
    }
    /** A seek landed: the services that show the song hear where it is now. */
    static void moved(Context context,long at){
        position=at;if(play!=null&&since!=0)show(context.getApplicationContext());
    }
    /** Called as playback ticks: times what is heard, and sends the play to each service once it has earned it. */
    static void tick(Context context,Track current,boolean playing,long at,long duration){
        if(play==null||key==null)return;
        Context c=context.getApplicationContext();
        boolean ours=current!=null&&current.key().equals(key);
        boolean sounding=ours&&playing;
        long now=SystemClock.elapsedRealtime();
        if(ours)position=at;
        if(sounding&&since==0){since=now;show(c);}
        else if(!sounding&&since!=0){listened+=now-since;since=0;hide(c);}
        if(!sounding)return;
        // The length the player found is the song's own; the library's may be rounded or missing.
        try{if(duration>0&&play.optLong("duration")!=duration&&sent.isEmpty())play.put("duration",duration);}catch(Exception ignored){}
        long played=listened+now-since,length=play.optLong("duration");
        // Nothing has earned it before half the song, less the slack at its end, or four minutes; past that each service's own rule is asked.
        if(length<30_000||(played<240_000&&played*2<length-6_000)||now-checked<2000)return;
        checked=now;
        if(muted(c))return;
        boolean waiting=false;for(String service:SERVICES)if(!sent.contains(service)&&live(c,service)){waiting=true;break;}
        if(!waiting)return;
        try{
            JSONArray earned=ask("scrobble_earned",new JSONObject().put("play",play).put("played",played)).getJSONArray("earned");
            for(int i=0;i<earned.length();i++){
                String service=earned.getString(i);
                if(sent.contains(service)||!live(c,service))continue;
                sent.add(service);JSONObject heard=new JSONObject(play.toString());
                line(service).execute(()->{push(c,service,heard);flush(c,service);});
            }
        }catch(Exception e){android.util.Log.w("Sonora","scrobble earned "+SyncDiagnostics.code(e));}
    }
    private static void show(Context context){
        if(play==null||muted(context))return;
        for(String service:SERVICES){
            if(!live(context,service))continue;
            JSONObject account=account(context,service);if(account==null)continue;
            shown.add(service);
            try{
                JSONObject data=new JSONObject().put("service",service).put("account",account).put("play",new JSONObject(play.toString())).put("position",Math.max(0,position));
                line(service).execute(()->{try{ask("scrobble_playing",data);}catch(Exception e){android.util.Log.w("Sonora","scrobble "+service+" now playing "+SyncDiagnostics.code(e));}});
            }catch(Exception ignored){}
        }
    }
    private static void hide(Context context){
        for(String service:new java.util.ArrayList<>(shown)){shown.remove(service);stopped(context,service);}
    }
    private static void stopped(Context context,String service){
        JSONObject account=account(context,service);if(account==null)return;
        line(service).execute(()->{try{ask("scrobble_stopped",new JSONObject().put("service",service).put("account",account));}catch(Exception e){android.util.Log.w("Sonora","scrobble "+service+" stopped "+SyncDiagnostics.code(e));}});
    }

    // ---- The listens waiting to be sent: each service's are touched on its own line only --------------
    private static File backlog(Context context,String service){return new File(context.getFilesDir(),"scrobble-"+service+".json");}
    private static JSONArray waiting(Context context,String service){
        try{File file=backlog(context,service);return file.isFile()?new JSONArray(new String(java.nio.file.Files.readAllBytes(file.toPath()),"UTF-8")):new JSONArray();}catch(Exception e){return new JSONArray();}
    }
    private static void keepWaiting(Context context,String service,JSONArray plays){
        File file=backlog(context,service);
        if(plays.length()==0){file.delete();return;}
        try{File part=new File(file.getPath()+".part");java.nio.file.Files.write(part.toPath(),plays.toString().getBytes("UTF-8"));if(!part.renameTo(file)){file.delete();part.renameTo(file);}}
        catch(Exception e){android.util.Log.w("Sonora","scrobble "+service+" backlog not kept ("+e.getClass().getSimpleName()+")");}
    }
    private static void push(Context context,String service,JSONObject heard){
        JSONArray plays=waiting(context,service),next=new JSONArray();
        for(int i=Math.max(0,plays.length()-LIMIT+1);i<plays.length();i++)next.put(plays.opt(i));
        next.put(heard);keepWaiting(context,service,next);
    }
    private static final Map<String,Integer> failures=new HashMap<>();
    private static final Map<String,Long> heldUntil=new HashMap<>();
    /** Sends what waits for a service, oldest first, a request's worth at a time. A failure that may pass keeps the rest for later. */
    private static void flush(Context context,String service){
        while(live(context,service)&&NativeBridge.INSTANCE.available){
            JSONArray plays=waiting(context,service);if(plays.length()==0)return;
            int count=Math.min(batch(service),plays.length());boolean dropped=false;
            try{
                JSONArray some=new JSONArray();for(int i=0;i<count;i++)some.put(plays.get(i));
                ask("scrobble_submit",new JSONObject().put("service",service).put("account",account(context,service)).put("plays",some));
                android.util.Log.i("Sonora","scrobble "+service+" sent "+count+", "+(plays.length()-count)+" waiting");
                if(keyRefused(context,service))prefs(context).edit().remove("refused_"+service).apply();
            }catch(Exception e){
                String code=SyncDiagnostics.code(e);
                // The service will never take these listens, so sending them again cannot help.
                if(code.equals("scrobble_rejected")){dropped=true;android.util.Log.w("Sonora","scrobble "+service+" refused "+count+" listens for good");}
                else{
                    if(code.equals("scrobble_key_refused"))prefs(context).edit().putBoolean("refused_"+service,true).apply();
                    int failed;synchronized(failures){failed=failures.merge(service,1,Integer::sum);}
                    long wait=Math.min(LONGEST_WAIT,FIRST_WAIT<<Math.min(10,failed-1));
                    synchronized(heldUntil){heldUntil.put(service,SystemClock.elapsedRealtime()+wait);}
                    android.util.Log.w("Sonora","scrobble "+service+" "+code+", "+plays.length()+" waiting, again in "+wait/1000+"s");
                    main.postDelayed(()->line(service).execute(()->flush(context,service)),wait);
                    return;
                }
            }
            synchronized(failures){failures.remove(service);}
            JSONArray left=new JSONArray();for(int i=count;i<plays.length();i++)left.put(plays.opt(i));
            keepWaiting(context,service,left);
            if(dropped&&left.length()==0)return;
        }
    }
    /** Tries what is waiting once more, when the app comes to the front, unless a service is being left alone after a failure. */
    static void retry(Context context){
        Context c=context.getApplicationContext();long now=SystemClock.elapsedRealtime();
        for(String service:SERVICES){
            if(!live(c,service)||!backlog(c,service).isFile())continue;
            synchronized(heldUntil){Long until=heldUntil.get(service);if(until!=null&&now<until)continue;}
            line(service).execute(()->flush(c,service));
        }
    }
    private Scrobbler(){}
}
