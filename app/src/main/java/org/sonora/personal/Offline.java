package org.sonora.personal;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Songs kept on the phone to play with no network. A song on the listener's own Jellyfin, Plex or Subsonic server
 * is fetched as the server sends it; a YouTube song is the audio the player already fetches, put where no limit
 * drops it. Spotify, Apple Music, Tidal and Deezer protect their songs, and none of those is kept.
 *
 * Songs are fetched one at a time while the app runs; what was waiting when the app stopped is asked for again.
 */
final class Offline {
    /** Told, on the main thread, whenever a song arrived, failed or was removed. */
    static volatile Runnable changed;
    /** How many songs could not be fetched since the app started. */
    static volatile int failures;
    private static final LinkedHashMap<String,Track> waiting=new LinkedHashMap<>();
    private static Thread worker;private static volatile String working;
    private static final Handler main=new Handler(Looper.getMainLooper());

    private static SharedPreferences kept(Context context){return context.getSharedPreferences("offline",0);}
    private static File folder(Context context,String source){File dir=new File(new File(context.getFilesDir(),"offline"),source);dir.mkdirs();return dir;}
    private static String name(String id)throws Exception{
        StringBuilder out=new StringBuilder();byte[] digest=java.security.MessageDigest.getInstance("SHA-1").digest(id.getBytes("UTF-8"));
        for(int i=0;i<10;i++)out.append(String.format("%02x",digest[i]));
        return out.toString();
    }
    /** Says that something changed, once for all that changed in a row: taking a hundred songs off draws the page
     *  of downloads again once, not a hundred times. */
    private static void tell(){main.removeCallbacks(TELL);main.post(TELL);}
    private static final Runnable TELL=()->{Runnable told=changed;if(told!=null)told.run();};

    static boolean can(Context context,Track track){return track.source.equals("youtube")||(MediaServer.own(track.source)&&MediaServer.ready(context,track.source));}
    /** The file a server's song was fetched into, or null when it is not kept. */
    static File file(Context context,Track track){
        if(!MediaServer.own(track.source))return null;
        try{JSONObject o=new JSONObject(kept(context).getString(track.key(),""));File f=new File(folder(context,track.source),o.optString("file"));return f.isFile()&&f.length()>0?f:null;}
        catch(Exception e){return null;}
    }
    static boolean has(Context context,Track track){
        if(!kept(context).contains(track.key()))return false;
        return track.source.equals("youtube")?YouTubeAudio.shelved(context,track.id):file(context,track)!=null;
    }
    static boolean waiting(Track track){synchronized(waiting){return waiting.containsKey(track.key());}}
    static int pending(){synchronized(waiting){return waiting.size();}}
    /** The songs kept, the last fetched first. */
    static List<Track> list(Context context){
        List<Object[]> rows=new ArrayList<>();
        for(Map.Entry<String,?> entry:kept(context).getAll().entrySet())try{
            JSONObject o=new JSONObject(String.valueOf(entry.getValue()));Track t=Track.from(o.getJSONObject("track"));
            if(has(context,t))rows.add(new Object[]{t,o.optLong("at")});
        }catch(Exception ignored){}
        rows.sort((a,b)->Long.compare((Long)b[1],(Long)a[1]));
        List<Track> out=new ArrayList<>();for(Object[] row:rows)out.add((Track)row[0]);
        return out;
    }
    static long bytes(Context context){
        long total=0;
        for(Object value:kept(context).getAll().values())try{total+=new JSONObject(String.valueOf(value)).optLong("bytes");}catch(Exception ignored){}
        return total;
    }
    /** A size as it is said: "12.3 MB", "1.2 GB". */
    static String size(long bytes){
        if(bytes>=1L<<30)return String.format(Locale.ROOT,"%.1f GB",bytes/1073741824f);
        return bytes>=10L<<20?(bytes>>20)+" MB":String.format(Locale.ROOT,"%.1f MB",bytes/1048576f);
    }
    /** Asks for songs to be kept. Those already kept or already asked for are passed over. */
    static void want(Context context,List<Track> tracks){
        Context app=context.getApplicationContext();
        synchronized(waiting){
            for(Track t:tracks)if(can(app,t)&&!has(app,t))waiting.putIfAbsent(t.key(),t);
            if(!waiting.isEmpty()&&(worker==null||!worker.isAlive())){worker=new Thread(()->work(app),"sonora-offline");worker.setDaemon(true);worker.start();}
        }
        tell();
    }
    /** Takes a song off the phone, or out of the line when it is still waiting. */
    static void remove(Context context,Track track){
        synchronized(waiting){waiting.remove(track.key());}
        if(track.source.equals("youtube"))YouTubeAudio.unshelve(context,track.id);
        else{File f=file(context,track);if(f!=null)f.delete();}
        kept(context).edit().remove(track.key()).apply();tell();
    }
    /** Takes every song of one service off the phone, as when its account is signed out. */
    static void drop(Context context,String source){
        SharedPreferences.Editor edit=kept(context).edit();
        for(String key:kept(context).getAll().keySet())if(key.startsWith(source+":"))edit.remove(key);
        edit.apply();
        File[] files=folder(context,source).listFiles();if(files!=null)for(File f:files)f.delete();
        synchronized(waiting){waiting.values().removeIf(t->t.source.equals(source));}
        tell();
    }
    private static void work(Context context){
        while(true){
            Track track;
            synchronized(waiting){if(waiting.isEmpty()){working=null;return;}track=waiting.values().iterator().next();working=track.key();}
            String key=track.key();
            try{
                long bytes;String file="";
                if(track.source.equals("youtube")){
                    YouTubeAudio.download(context,track.id,()->{synchronized(waiting){return !waiting.containsKey(key);}});
                    bytes=YouTubeAudio.shelfSize(context,track.id);
                }else{File made=fetch(context,track,key);file=made.getName();bytes=made.length();}
                boolean wanted;synchronized(waiting){wanted=waiting.containsKey(key);}
                if(wanted)kept(context).edit().putString(key,new JSONObject().put("track",track.json()).put("file",file).put("bytes",bytes).put("at",System.currentTimeMillis()).toString()).apply();
                else if(track.source.equals("youtube"))YouTubeAudio.unshelve(context,track.id);
                else new File(folder(context,track.source),file).delete();
            }catch(Exception e){
                boolean wanted;synchronized(waiting){wanted=waiting.containsKey(key);}
                if(wanted){failures++;android.util.Log.w("Sonora","offline "+track.source+" "+e.getClass().getSimpleName()+" "+(e instanceof IOException&&String.valueOf(e.getMessage()).matches("[A-Za-z0-9_ ]{1,40}")?e.getMessage():""));}
            }
            synchronized(waiting){waiting.remove(key);}
            tell();
        }
    }
    /** Fetches a server's song whole into its folder: first beside its name, so a song cut short is never taken for a whole one. */
    private static File fetch(Context context,Track track,String key)throws Exception{
        String address=MediaServer.stream(context,track);
        HttpURLConnection connection=(HttpURLConnection)URI.create(address).toURL().openConnection();
        connection.setConnectTimeout(15000);connection.setReadTimeout(30000);connection.setRequestProperty("User-Agent","Sonora (Android)");
        File dir=folder(context,track.source),part=new File(dir,name(track.id)+".part");
        try{
            int code=connection.getResponseCode();if(code>=400)throw new IOException("HTTP "+code);
            String type=String.valueOf(connection.getContentType()).toLowerCase(Locale.ROOT);
            String ending=type.contains("flac")?"flac":type.contains("ogg")||type.contains("opus")?"ogg":type.contains("mp4")||type.contains("m4a")?"m4a":type.contains("aac")?"aac":type.contains("wav")?"wav":"mp3";
            long total=0;
            try(InputStream in=connection.getInputStream();FileOutputStream out=new FileOutputStream(part)){
                byte[] buffer=new byte[1<<16];int n;
                while((n=in.read(buffer))!=-1){
                    out.write(buffer,0,n);total+=n;
                    synchronized(waiting){if(!waiting.containsKey(key))throw new IOException("cancelled");}
                }
            }
            long said=connection.getContentLengthLong();
            if(total==0||(said>0&&total!=said))throw new IOException("short");
            File whole=new File(dir,name(track.id)+"."+ending);whole.delete();
            if(!part.renameTo(whole))throw new IOException("rename");
            return whole;
        }finally{connection.disconnect();part.delete();}
    }
    private Offline(){}
}
