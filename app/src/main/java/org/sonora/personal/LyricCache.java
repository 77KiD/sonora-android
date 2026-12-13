package org.sonora.personal;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;

/**
 * Lyrics the lyric services answered with, kept in the app's cache folder. A service that is asked for a song's
 * lyrics learns that the song is played, so a song is asked about once and read from here after that, not each
 * time it plays. Clearing the app's cache in Android's settings empties it.
 */
final class LyricCache {
    /** How long lyrics that were found are read from here, and how long a song is taken to have none. */
    private static final long FOUND=90L*24*60*60*1000,NONE=3L*24*60*60*1000;
    /** How many songs are kept; past it the ones written longest ago go. */
    private static final int LIMIT=400,TRIM=50;

    private LyricCache(){}

    private static File file(Context context,String song)throws Exception{
        StringBuilder name=new StringBuilder();
        for(byte b:MessageDigest.getInstance("SHA-256").digest(song.getBytes(StandardCharsets.UTF_8)))name.append(String.format("%02x",b));
        return new File(new File(context.getCacheDir(),"lyrics"),name+".json");
    }

    /** What was kept for `song`, or null when the services are to be asked. That a song has no lyrics only holds
     *  for the services that were asked then: asked of others, it is asked again. */
    static JSONObject read(Context context,String song,String services){
        try{
            File file=file(context,song);if(!file.isFile())return null;
            JSONObject kept=new JSONObject(new String(Files.readAllBytes(file.toPath()),StandardCharsets.UTF_8));
            JSONObject found=kept.getJSONObject("found");JSONArray lines=found.optJSONArray("lines");
            boolean none=lines==null||lines.length()==0;long age=System.currentTimeMillis()-file.lastModified();
            if(age<0||age>(none?NONE:FOUND)||none&&!services.equals(kept.optString("services"))){file.delete();return null;}
            return found;
        }catch(Exception e){return null;}
    }

    /** Keeps what the services answered. An empty answer a service's silence may be behind is not kept. */
    static void write(Context context,String song,String services,JSONObject found){
        if(found==null||found.optBoolean("unsure"))return;
        try{
            File file=file(context,song),folder=file.getParentFile(),part=new File(file.getPath()+".part");
            if(!folder.isDirectory()&&!folder.mkdirs())return;
            try(FileOutputStream out=new FileOutputStream(part)){out.write(new JSONObject().put("services",services).put("found",found).toString().getBytes(StandardCharsets.UTF_8));}
            if(!part.renameTo(file)){part.delete();return;}
            File[] all=folder.listFiles((in,name)->name.endsWith(".json"));
            if(all==null||all.length<=LIMIT)return;
            java.util.Arrays.sort(all,(a,b)->Long.compare(a.lastModified(),b.lastModified()));
            for(int i=0;i<TRIM;i++)all[i].delete();
        }catch(Exception e){android.util.Log.w("Sonora","lyrics not kept: "+e.getClass().getSimpleName());}
    }
}
