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
 * Keeps favorites in step with the paired computers as they change, without being asked to.
 *
 * Each paired computer is kept in step on its own: a change here is told to every one of them, each keeps its own
 * changes waiting while it cannot be reached, and each one's liked songs are remembered apart.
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

    /** A song became a favorite here, or stopped being one. Every paired computer is told. */
    static void told(Context context,Track track,boolean on){
        Context app=context.getApplicationContext();
        String link=DesktopLink.link(track);if(link==null)return;
        List<DesktopLink.Computer> all=DesktopLink.computers(app);if(all.isEmpty())return;
        synchronized(touched){touched.put(track.key(),SystemClock.elapsedRealtime());}
        io.execute(()->{for(DesktopLink.Computer computer:all){hold(app,computer,track,link,on);send(app,computer);}});
    }
    /** Takes over what changed on a computer, after telling it what still waits for it. `moved` runs when
     *  favorites here changed. */
    static void sync(Context context,DesktopLink.Computer computer,Library library,Runnable moved){
        Context app=context.getApplicationContext();if(computer==null)return;
        io.execute(()->{if(!DesktopLink.computers(app).contains(computer))return;send(app,computer);try{if(pull(app,computer,library))moved.run();}catch(Exception unreachable){}});
    }
    /** Forgets what waits for a computer and what it held, as its pairing ends. */
    static void forget(Context context,DesktopLink.Computer computer){
        Context app=context.getApplicationContext();
        io.execute(()->{
            SharedPreferences.Editor edit=kept(app).edit();
            for(String key:kept(app).getAll().keySet())if(key.equals("waiting_"+computer.id)||key.startsWith("held_"+computer.id+"_"))edit.remove(key);
            edit.apply();
        });
    }
    /** What waited for the one computer a phone was paired with before several could be becomes that computer's. */
    static void adopt(Context context,String id){
        SharedPreferences prefs=kept(context);SharedPreferences.Editor edit=prefs.edit();
        for(Map.Entry<String,?> entry:prefs.getAll().entrySet()){
            String key=entry.getKey();
            if(key.equals("waiting")&&entry.getValue() instanceof String waiting){edit.remove(key).putString("waiting_"+id,waiting);}
            else if(key.startsWith("held_")&&entry.getValue() instanceof Set<?> held){
                Set<String> keys=new HashSet<>();for(Object one:held)keys.add(String.valueOf(one));
                edit.remove(key).putStringSet("held_"+id+"_"+key.substring(5),keys);
            }
        }
        edit.apply();
    }

    private static void hold(Context app,DesktopLink.Computer computer,Track track,String link,boolean on){
        try{
            JSONArray waiting=new JSONArray(kept(app).getString("waiting_"+computer.id,"[]")),next=new JSONArray();
            // The last word on a song is the only one worth sending.
            for(int i=Math.max(0,waiting.length()-HELD+1);i<waiting.length();i++){JSONObject held=waiting.getJSONObject(i);if(!held.optString("link").equals(link))next.put(held);}
            next.put(new JSONObject().put("link",link).put("on",on).put("track",track.json()));
            kept(app).edit().putString("waiting_"+computer.id,next.toString()).apply();
        }catch(Exception ignored){}
    }
    /** Sends what waits for a computer, oldest first, and stops at the first one it cannot be reached for. */
    private static void send(Context app,DesktopLink.Computer computer){
        try{
            JSONArray waiting=new JSONArray(kept(app).getString("waiting_"+computer.id,"[]"));int sent=0;
            for(;sent<waiting.length();sent++){
                JSONObject held=waiting.getJSONObject(sent);
                try{DesktopLink.favoriteThere(app,computer,Track.from(held.getJSONObject("track")),held.getString("link"),held.getBoolean("on"));}
                catch(DesktopLink.Refused e){if(e.why.equals("unreachable")||e.why.equals("refused")||e.why.equals("locked")||e.why.equals("unpaired"))break;}
            }
            if(sent==0)return;
            JSONArray left=new JSONArray();for(int i=sent;i<waiting.length();i++)left.put(waiting.get(i));
            kept(app).edit().putString("waiting_"+computer.id,left.toString()).apply();
        }catch(Exception ignored){}
    }
    /** Brings favorites here in step with a computer's liked songs of its current service, and says whether any
     *  changed. */
    private static boolean pull(Context app,DesktopLink.Computer computer,Library library)throws java.io.IOException{
        String[] source={null};List<Track> liked=DesktopLink.listed(app,computer,"favorites",source);
        if(source[0]==null||liked.isEmpty())return false;
        String service=source[0];long now=SystemClock.elapsedRealtime();
        Set<String> settling=new HashSet<>();
        synchronized(touched){touched.values().removeIf(at->now-at>SETTLING);settling.addAll(touched.keySet());}
        try{JSONArray waiting=new JSONArray(kept(app).getString("waiting_"+computer.id,"[]"));for(int i=0;i<waiting.length();i++)settling.add(Track.from(waiting.getJSONObject(i).getJSONObject("track")).key());}catch(Exception ignored){}
        Set<String> there=new HashSet<>();List<Track> fresh=new ArrayList<>();
        for(Track track:liked){there.add(track.key());if(!settling.contains(track.key()))fresh.add(track);}
        boolean changed=library.addFavorites(fresh)>0;
        String held="held_"+computer.id+"_"+service;
        Set<String> before=kept(app).getStringSet(held,null),next=there;
        if(before!=null){
            List<String> gone=new ArrayList<>();for(String key:before)if(!there.contains(key)&&!settling.contains(key))gone.add(key);
            if(liked.size()>=LISTED){next=new HashSet<>(before);next.addAll(there);}
            else if(!gone.isEmpty()&&gone.size()<=MOST)changed|=library.dropFavorites(gone)>0;
        }
        kept(app).edit().putStringSet(held,next).apply();
        return changed;
    }
    private FavoriteLink(){}
}
