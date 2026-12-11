package org.sonora.personal;

import android.content.Context;
import org.json.JSONObject;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A Spotify song's sound, fetched by the native core as the desktop app fetches it and played by Sonora's own
 * player: no Spotify app is asked to play. A song is held in the app's private cache only while it plays or waits
 * to: it is not kept for later, cannot be downloaded, and is removed when the next one is fetched or on signing out.
 */
final class SpotifyAudio {
    private static final ConcurrentHashMap<String,Object> FETCHING=new ConcurrentHashMap<>();
    private static File vault(Context context){File dir=new File(context.getCacheDir(),"spotify-audio");dir.mkdirs();return dir;}
    static long cached(Context context){long total=0;File[] files=vault(context).listFiles();if(files!=null)for(File f:files)total+=f.length();return total;}
    static void clear(Context context){File[] files=vault(context).listFiles();if(files!=null)for(File f:files)f.delete();}
    /** What the native core is asked for: Spotify has three sizes of a song, and the two best share the top choices. */
    private static String asked(Context context){String quality=YouTubeAudio.quality(context);return quality.equals("low")||quality.equals("normal")?quality:"high";}
    /** Spotify measures how much louder or quieter than its reference a song is; it is only ever turned down. */
    private static float gain(double db,double peak){
        if(Double.isNaN(db)||db>=0)return 1f;
        double factor=Math.pow(10,db/20);if(peak>0)factor=Math.min(factor,1/peak);
        return (float)Math.max(0.1,Math.min(1,factor));
    }
    /** The song as a file Sonora's player opens. Blocks while it is fetched, so it is called off the main thread. */
    static YouTubeAudio.Song open(Context context,String id)throws Exception{
        String quality=asked(context);
        String name=id.substring(id.lastIndexOf(':')+1).replaceAll("[^A-Za-z0-9]","")+"-"+quality;
        if(name.length()<=quality.length()+1)throw new NativeBridge.RequestException("spotify_track_unplayable");
        File dir=vault(context),kept=new File(dir,name+".ogg"),facts=new File(dir,name+".json");
        // The song being played and the one fetched ahead may be the same: it is fetched once.
        synchronized(FETCHING.computeIfAbsent(name,k->new Object())){
            JSONObject known=null;
            if(kept.isFile()&&kept.length()>0&&facts.isFile())try{known=new JSONObject(new String(Files.readAllBytes(facts.toPath()),StandardCharsets.UTF_8));}catch(Exception unreadable){known=null;}
            if(known==null){
                known=NativeBridge.INSTANCE.call("sp_audio",new JSONObject().put("dir",SpotifyWeb.directory(context)).put("id",id).put("path",kept.getPath()).put("quality",quality));
                Files.write(facts.toPath(),known.toString().getBytes(StandardCharsets.UTF_8));
                sweep(dir,kept);
            }
            return new YouTubeAudio.Song(kept,null,gain(known.optDouble("gain",Double.NaN),known.optDouble("peak",0)),known.optInt("bitrate",0));
        }
    }
    /** Spotify's songs are not kept: once one is fetched, every other that no player has open is removed. */
    private static void sweep(File dir,File fresh){
        File[] files=dir.listFiles((d,n)->n.endsWith(".ogg"));if(files==null)return;
        for(File f:files){if(f.equals(fresh)||PlaybackService.holdingFile(f))continue;f.delete();new File(dir,f.getName().replace(".ogg",".json")).delete();}
    }
}
