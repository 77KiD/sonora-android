package org.sonora.personal;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Keeps favorites in step with the paired computer as they change, without being asked to.
 *
 * A song liked or unliked here is told to the computer at once, and kept for later while the computer cannot be
 * reached. What changed there is taken over here whenever the computer says its liked songs changed, and once each
 * time it is reached. A song is only ever taken out here when the computer held it the last time and no longer
 * does, and only a few at a time: a list that came back empty or far shorter is a library that is not read in yet,
 * not that many songs unliked.
 */
final class FavoriteLink{
    private static final ExecutorService io=Executors.newSingleThreadExecutor();
    /** How many changes wait for the computer at most. */
    private static final int HELD=200;
    /** How many songs one answer of the computer takes out here at most. */
    private static final int MOST=10;
    /** The computer lists no more liked songs than this, so a list this long says nothing of what is missing. */
    private static final int LISTED=2000;
    /** How long a song changed here is not changed back by what the computer still says of it. */
    private static final long SETTLING=120000;
    /** When each song was last changed here, by its key. */
    private static final Map<String,Long> touched=new HashMap<>();

    private static SharedPreferences kept(Context context){return context.getSharedPreferences("desktop_favorites",0);}

    /** A song became a favorite here, or stopped being one. */
    static void told(Context context,Track track,boolean on){
        Context app=context.getApplicationContext();
        String link=DesktopLink.link(track);if(link==null||!DesktopLink.paired(app))return;
        synchronized(touched){touched.put(track.key(),SystemClock.elapsedRealtime());}
        io.execute(()->{hold(app,track,link,on);send(app);});
    }
    /** Takes over what changed on the computer, after telling it what still waits. `moved` runs when favorites
     *  here changed. */
    static void sync(Context context,Library library,Runnable moved){
        Context app=context.getApplicationContext();if(!DesktopLink.paired(app))return;
        io.execute(()->{send(app);try{if(pull(app,library))moved.run();}catch(Exception unreachable){}});
    }
    /** Forgets what waits and what the computer held, as the pairing ends. */
    static void forget(Context context){Context app=context.getApplicationContext();io.execute(()->kept(app).edit().clear().apply());}

    /** Another computer is the one in use: what the one before held says nothing of what this one took out. What
     *  still waits to be told is told to this one. */
    static void changed(Context context){
        Context app=context.getApplicationContext();
        io.execute(()->{SharedPreferences kept=kept(app);SharedPreferences.Editor edit=kept.edit();for(String key:kept.getAll().keySet())if(key.startsWith("held_"))edit.remove(key);edit.apply();});
    }

    private static void hold(Context app,Track track,String link,boolean on){
        try{
            JSONArray waiting=new JSONArray(kept(app).getString("waiting","[]")),next=new JSONArray();
            // The last word on a song is the only one worth sending.
            for(int i=Math.max(0,waiting.length()-HELD+1);i<waiting.length();i++){JSONObject held=waiting.getJSONObject(i);if(!held.optString("link").equals(link))next.put(held);}
            next.put(new JSONObject().put("link",link).put("on",on).put("track",track.json()));
            kept(app).edit().putString("waiting",next.toString()).apply();
        }catch(Exception ignored){}
    }
    /** Sends what waits, oldest first, and stops at the first one the computer cannot be reached for. */
    private static void send(Context app){
        try{
            JSONArray waiting=new JSONArray(kept(app).getString("waiting","[]"));int sent=0;
            for(;sent<waiting.length();sent++){
                JSONObject held=waiting.getJSONObject(sent);
                try{DesktopLink.favoriteThere(app,Track.from(held.getJSONObject("track")),held.getString("link"),held.getBoolean("on"));}
                catch(DesktopLink.Refused e){if(e.why.equals("unreachable")||e.why.equals("refused")||e.why.equals("locked")||e.why.equals("unpaired"))break;}
            }
            if(sent==0)return;
            JSONArray left=new JSONArray();for(int i=sent;i<waiting.length();i++)left.put(waiting.get(i));
            kept(app).edit().putString("waiting",left.toString()).apply();
        }catch(Exception ignored){}
    }
    /** Brings favorites here in step with the computer's liked songs of its current service, and says whether any
     *  changed. */
    private static boolean pull(Context app,Library library)throws java.io.IOException{
        String[] source={null};List<Track> liked=DesktopLink.listed(app,"favorites",source);
        if(source[0]==null||liked.isEmpty())return false;
        String service=source[0];long now=SystemClock.elapsedRealtime();
        Set<String> settling=new HashSet<>();
        synchronized(touched){touched.values().removeIf(at->now-at>SETTLING);settling.addAll(touched.keySet());}
        try{JSONArray waiting=new JSONArray(kept(app).getString("waiting","[]"));for(int i=0;i<waiting.length();i++)settling.add(Track.from(waiting.getJSONObject(i).getJSONObject("track")).key());}catch(Exception ignored){}
        Set<String> there=new HashSet<>();List<Track> fresh=new ArrayList<>();
        for(Track track:liked){there.add(track.key());if(!settling.contains(track.key()))fresh.add(track);}
        boolean changed=library.addFavorites(fresh)>0;
        Set<String> before=kept(app).getStringSet("held_"+service,null),next=there;
        if(before!=null){
            List<String> gone=new ArrayList<>();for(String key:before)if(!there.contains(key)&&!settling.contains(key))gone.add(key);
            if(liked.size()>=LISTED){next=new HashSet<>(before);next.addAll(there);}
            else if(!gone.isEmpty()&&gone.size()<=MOST)changed|=library.dropFavorites(gone)>0;
        }
        kept(app).edit().putStringSet("held_"+service,next).apply();
        return changed;
    }
    private FavoriteLink(){}
}
