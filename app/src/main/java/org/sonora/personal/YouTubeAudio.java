package org.sonora.personal;

import android.content.Context;
import android.media.MediaDataSource;
import android.util.Log;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * A YouTube song as the desktop Sonora plays it: the audio stream itself, with no video and no player page.
 * The native library (ytmusic) names the stream; this class downloads it the way the desktop's ranged download
 * does. The stream host answers a range of a mebibyte at full speed, so the file is asked for a mebibyte at a
 * time; a range that stalls is asked for again from the byte it stopped at, and a url the host refuses is
 * renewed once. A song that has arrived whole is kept (the desktop's vault), so playing it again asks YouTube
 * for nothing.
 */
final class YouTubeAudio extends MediaDataSource {
    /** How much one request asks for. */
    private static final int CHUNK=1024*1024;
    /** How long a request or a read may go without a byte before the range is asked for again. */
    private static final int STALL=8000;
    /** How many times in a row the same byte may be asked for before the stream gives up. */
    private static final int RETRIES=3;
    /** How long a read waits for bytes that are on their way. */
    private static final long PATIENCE=15000;
    /** A song longer than this is not held in memory; it plays in the player page instead. */
    private static final long LONGEST=64L*1024*1024;
    /** How far past what the player has read the download runs: with the mebibyte in hand, a minute of sound or more. A song skipped early
     *  then costs its start, not all of it. */
    private static final int LEAD=CHUNK/2;
    /** How much the kept songs may take up before the oldest are dropped. */
    private static volatile long vaultLimit=300L*1024*1024;
    /** The sizes the listener may give the kept songs, in mebibytes. */
    static final int[] LIMITS={100,300,1024,3072};
    static int limit(Context context){int chosen=context.getSharedPreferences("view",0).getInt("cache_limit",300);for(int size:LIMITS)if(size==chosen)return size;return 300;}
    /** How much the kept songs take up now. Downloads are not among them. */
    static long cached(Context context){long total=0;File[] files=vault(context).listFiles();if(files!=null)for(File f:files)total+=f.length();return total;}
    /** Drops every kept song. A song playing from one goes on to its end, as the file lives until it is closed. */
    static void clear(Context context){File[] files=vault(context).listFiles();if(files!=null)for(File f:files)f.delete();}

    /** Where downloaded songs are: the app's own files, which neither the limit above nor the phone's cache clearing touches. */
    private static File shelf(Context context){File dir=new File(new File(context.getFilesDir(),"offline"),"youtube");dir.mkdirs();return dir;}
    static boolean shelved(Context context,String id){File f=new File(shelf(context),safe(id)+".m4a");return f.isFile()&&f.length()>0;}
    static long shelfSize(Context context,String id){return new File(shelf(context),safe(id)+".m4a").length();}
    static void unshelve(Context context,String id){new File(shelf(context),safe(id)+".m4a").delete();new File(shelf(context),safe(id)+".json").delete();}
    /** Puts a song on the shelf: the kept one when there is one, else the whole stream, fetched without waiting on a player.
     *  Not for the main thread. `cancelled` is asked as the song arrives. */
    static void download(Context context,String id,java.util.function.BooleanSupplier cancelled)throws Exception{
        File dir=shelf(context),whole=new File(dir,safe(id)+".m4a"),part=new File(dir,safe(id)+".part");
        if(whole.isFile()&&whole.length()>0)return;
        Song song=open(context,id);
        try{
            File from=song.file;
            if(song.stream instanceof YouTubeAudio stream){
                stream.eager=true;
                while(!stream.done){
                    if(stream.failure!=null)throw stream.failure;
                    if(cancelled.getAsBoolean())throw new IOException("cancelled");
                    Thread.sleep(300);
                }
                from=stream.kept;
            }
            if(from==null||!from.isFile()||from.length()==0)throw new IOException("not_kept");
            java.nio.file.Files.copy(from.toPath(),part.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            File facts=new File(from.getParentFile(),safe(id)+".json");
            if(facts.isFile())java.nio.file.Files.copy(facts.toPath(),new File(dir,safe(id)+".json").toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            if(!part.renameTo(whole))throw new IOException("rename");
        }finally{song.close();part.delete();}
    }

    /** What plays: a kept file, or a stream arriving. */
    static final class Song {
        final File file;final MediaDataSource stream;final float gain;final int bitrate;
        Song(File file,MediaDataSource stream,float gain,int bitrate){this.file=file;this.stream=stream;this.gain=gain;this.bitrate=bitrate;}
        void close(){if(stream!=null)try{stream.close();}catch(IOException ignored){}}
    }

    private static File vault(Context context){File dir=new File(context.getCacheDir(),"youtube-audio");dir.mkdirs();return dir;}
    private static String safe(String id){return id.replaceAll("[^A-Za-z0-9_-]","");}
    /** A louder song is brought down to the reference level; a quieter one is never raised, as nothing says how far it can go. */
    private static float gain(double loudnessDb){return loudnessDb>0?(float)Math.pow(10,-loudnessDb/20):1f;}

    /** How good a stream is asked for: "lossless" for a song as it was stored where a service has it so, "high" for the best
     *  that is not, "normal" or "low" to spend less data. It starts with the next song. */
    static String quality(Context context){String q=context.getSharedPreferences("view",0).getString("stream_quality","lossless");return q.equals("high")||q.equals("normal")||q.equals("low")?q:"lossless";}
    /** The most bits a second a YouTube stream may carry at that quality, or 0 for no limit. YouTube has nothing lossless: its
     *  best is what "lossless" and "high" both play, and that is its Opus stream, which carries more than its AAC one: the
     *  256 kbps one for a signed-in Premium account, the 160 kbps one for everyone else. "normal" stays with the AAC stream,
     *  and "low" takes the smallest Opus one. */
    private static int ceiling(String quality){return quality.equals("low")?70_000:quality.equals("normal")?160_000:0;}
    private static boolean opus(String quality){return !quality.equals("normal");}
    /** How much a quality asks for, to tell whether a kept song is good enough for it. */
    private static int rank(String quality){return quality.equals("low")?0:quality.equals("normal")?1:2;}

    /** Opens a song: from the vault when it is kept there, else from the stream host. Not for the main thread. */
    static Song open(Context context,String id)throws Exception{
        File dir=vault(context),kept=new File(dir,safe(id)+".m4a"),facts=new File(dir,safe(id)+".json");
        String quality=quality(context);int ceiling=ceiling(quality);double loudness=0;int bitrate=0,rank=1;
        vaultLimit=limit(context)*1024L*1024L;
        // A downloaded song plays as it was fetched, whatever quality is asked for now, and asks the network for nothing.
        File shelved=new File(shelf(context),safe(id)+".m4a");
        if(shelved.isFile()&&shelved.length()>0){
            try{JSONObject f=new JSONObject(new String(java.nio.file.Files.readAllBytes(new File(shelf(context),safe(id)+".json").toPath()),"UTF-8"));loudness=f.optDouble("loudness",0);bitrate=f.optInt("bitrate");}catch(Exception ignored){}
            Log.i("Sonora","youtube audio from the downloads "+id);
            return new Song(shelved,null,gain(loudness),bitrate);
        }
        try{JSONObject f=new JSONObject(new String(java.nio.file.Files.readAllBytes(facts.toPath()),"UTF-8"));loudness=f.optDouble("loudness",0);bitrate=f.optInt("bitrate");rank=f.optInt("rank",1);}catch(Exception ignored){}
        // A song kept while less was asked for is fetched again once more is; one kept at its best serves any quality.
        // A song kept before there was a choice is the AAC stream, which is what "normal" asks for.
        if(kept.isFile()&&kept.length()>0&&rank>=rank(quality)){
            kept.setLastModified(System.currentTimeMillis());
            Log.i("Sonora","youtube audio from the vault "+id);
            return new Song(kept,null,gain(loudness),bitrate);
        }
        JSONObject format;
        try{format=resolve(id,ceiling,opus(quality),true);}
        catch(Exception refused){
            // No stream url from any client: the song may be served only over SABR, which is fetched whole into the vault.
            Song song=sabr(id,quality,ceiling,kept,facts);
            if(song==null)throw refused;
            return song;
        }
        long length=format.optLong("length");
        if(length<=0||length>LONGEST)throw new IOException("youtube_stream_length");
        loudness=format.isNull("loudness")?0:format.optDouble("loudness",0);
        YouTubeAudio stream=new YouTubeAudio(id,format.getString("url"),format.optString("user_agent"),(int)length,kept,facts,
            new JSONObject().put("loudness",loudness).put("bitrate",format.optInt("bitrate")).put("itag",format.optInt("itag")).put("ceiling",ceiling).put("opus",opus(quality)).put("rank",rank(quality)).put("premium",format.optBoolean("premium")).toString());
        Log.i("Sonora","youtube audio "+id+" itag "+format.optInt("itag")+" "+format.optString("codec")+" "+format.optInt("bitrate")+"bps "+length+" bytes");
        return new Song(null,stream,gain(loudness),format.optInt("bitrate"));
    }
    /** A song YouTube serves only over its server adaptive bitrate protocol: the native library fetches it whole and writes it
     *  where the vault keeps songs, so it plays as a kept one. Null when that fails too. */
    private static Song sabr(String id,String quality,int ceiling,File kept,File facts){
        JSONObject data;
        try{data=new JSONObject().put("id",id).put("opus",opus(quality)).put("path",kept.getPath());if(ceiling>0)data.put("ceiling",ceiling);}
        catch(Exception e){return null;}
        JSONObject format;
        try{format=NativeBridge.INSTANCE.call("yt_sabr",data);}
        catch(Exception guest){
            long session=YouTubeAccount.live;
            if(session==0){Log.w("Sonora","youtube sabr failed for "+id+": "+guest.getMessage());return null;}
            try{format=NativeBridge.INSTANCE.call("yt_sabr",data.put("session",session));}
            catch(Exception signed){Log.w("Sonora","youtube sabr failed for "+id+": "+signed.getMessage());return null;}
        }
        if(!kept.isFile()||kept.length()==0)return null;
        double loudness=format.isNull("loudness")?0:format.optDouble("loudness",0);
        try(FileOutputStream out=new FileOutputStream(facts)){
            out.write(new JSONObject().put("loudness",loudness).put("bitrate",format.optInt("bitrate")).put("itag",format.optInt("itag"))
                .put("ceiling",ceiling).put("opus",opus(quality)).put("rank",rank(quality)).put("sabr",true).toString().getBytes("UTF-8"));
        }catch(Exception e){Log.w("Sonora","youtube sabr facts not kept: "+e);}
        trim(kept.getParentFile());
        Log.i("Sonora","youtube audio over sabr "+id+" itag "+format.optInt("itag")+" "+format.optString("codec")+" "+format.optInt("bitrate")+"bps "+kept.length()+" bytes");
        return new Song(kept,null,gain(loudness),format.optInt("bitrate"));
    }
    /** The account whose Premium streams were last asked for, how many songs in a row had none, and whether any had one. */
    private static volatile long premiumSession;private static volatile int premiumMisses;private static volatile boolean premiumFound;
    /** The 256 kbps stream YouTube offers only a Premium account, or null: for a guest, for a song that has none, and for
     *  an account that looks to have no Premium, which is one whose first three songs had none. Such an account is not
     *  asked again until the app starts anew, so it pays for the question three times and no more. */
    private static JSONObject premium(String id,boolean opus){
        long session=YouTubeAccount.live;if(session==0)return null;
        if(session!=premiumSession){premiumSession=session;premiumMisses=0;premiumFound=false;}
        if(!premiumFound&&premiumMisses>=3)return null;
        try{
            JSONObject found=NativeBridge.INSTANCE.call("yt_stream",new JSONObject().put("id",id).put("opus",opus).put("session",session).put("premium",true));
            if(found.optBoolean("none")){premiumMisses++;return null;}
            premiumFound=true;return found.put("premium",true);
        }catch(Exception e){Log.i("Sonora","youtube premium stream not opened for "+id+": "+e.getMessage());return null;}
    }
    /** `premium` asks for a signed-in account's Premium stream first, where no limit is asked for: it carries the most
     *  YouTube has. A stream asked for again partway through says whether it was that one, as a different file cannot carry on. */
    private static JSONObject resolve(String id,int ceiling,boolean opus,boolean premium)throws Exception{
        if(premium&&ceiling==0){JSONObject best=premium(id,opus);if(best!=null)return best;}
        JSONObject data=new JSONObject().put("id",id).put("opus",opus);if(ceiling>0)data.put("ceiling",ceiling);
        // Signed in, the account's own stream is there for songs a guest is refused; a guest asks first, as it needs no token.
        try{return NativeBridge.INSTANCE.call("yt_stream",data);}
        catch(Exception refused){
            long session=YouTubeAccount.live;if(session==0)throw refused;
            return NativeBridge.INSTANCE.call("yt_stream",data.put("session",session));
        }
    }
    /** Drops the oldest kept songs once the vault is over its size. */
    private static void trim(File dir){
        File[] files=dir.listFiles((d,name)->name.endsWith(".m4a"));if(files==null)return;
        long total=0;for(File f:files)total+=f.length();
        if(total<=vaultLimit)return;
        java.util.Arrays.sort(files,(a,b)->Long.compare(a.lastModified(),b.lastModified()));
        for(File f:files){if(total<=vaultLimit)break;total-=f.length();f.delete();new File(dir,f.getName().replace(".m4a",".json")).delete();}
    }

    private final String id,agent,factsText;private volatile String url;
    private final int length,chunks;private final File kept,facts;
    private final byte[] data;
    /** How many bytes of each mebibyte have arrived. */
    private final int[] filled;
    private final Object lock=new Object();
    /** The mebibyte the download goes on from: the start, or the one a read past the download waited for. */
    private int cursor;
    /** The byte the player last read up to. */
    private volatile long readHead;
    private volatile boolean closed;private volatile IOException failure;
    private boolean renewed;
    /** A download: the whole song is fetched at once, not a little ahead of a player. */
    private volatile boolean eager;
    /** The song has been written where it is kept, or could not be. */
    private volatile boolean done;

    private YouTubeAudio(String id,String url,String agent,int length,File kept,File facts,String factsText){
        this.id=id;this.url=url;this.agent=agent;this.length=length;this.kept=kept;this.facts=facts;this.factsText=factsText;
        chunks=(length+CHUNK-1)/CHUNK;data=new byte[length];filled=new int[chunks];
        Thread download=new Thread(this::download,"youtube-audio");download.setDaemon(true);download.start();
    }
    private int size(int chunk){return Math.min(CHUNK,length-chunk*CHUNK);}

    /** The mebibyte to ask for next: the first that has not arrived from where the song is read, then the ones before it. */
    private int next(){
        synchronized(lock){
            for(int i=0;i<chunks;i++){int c=(cursor+i)%chunks;if(filled[c]<size(c))return c;}
            return -1;
        }
    }
    private void download(){
        int failures=0;
        while(!closed){
            int chunk=next();
            if(chunk<0){keep();return;}
            // Far enough ahead of the player, unless a read is waiting on this very range: the download rests.
            boolean rest;synchronized(lock){rest=!eager&&chunk!=cursor&&(long)chunk*CHUNK>readHead+LEAD;}
            if(rest){try{Thread.sleep(400);}catch(InterruptedException interrupted){return;}continue;}
            int have;synchronized(lock){have=filled[chunk];}
            long start=(long)chunk*CHUNK+have,end=(long)chunk*CHUNK+size(chunk)-1;
            HttpURLConnection connection=null;
            try{
                connection=(HttpURLConnection)new URL(url).openConnection();
                connection.setConnectTimeout(STALL);connection.setReadTimeout(STALL);
                connection.setRequestProperty("User-Agent",agent);connection.setRequestProperty("Accept-Encoding","identity");
                connection.setRequestProperty("Origin","https://www.youtube.com");connection.setRequestProperty("Referer","https://www.youtube.com/");
                connection.setRequestProperty("Range","bytes="+start+"-"+end);
                int status=connection.getResponseCode();
                if(status==403||status==404||status==410){
                    // The host stopped serving this url: a fresh one of the same file is asked for, once.
                    if(renewed)throw new Refused(status);
                    renewed=true;JSONObject told=new JSONObject(factsText);JSONObject fresh=resolve(id,told.optInt("ceiling"),told.optBoolean("opus"),told.optBoolean("premium"));
                    if(fresh.optLong("length")!=length)throw new Refused(status);
                    url=fresh.getString("url");Log.i("Sonora","youtube audio url renewed for "+id);continue;
                }
                if(status!=206&&status!=200)throw new IOException("status "+status);
                try(InputStream in=connection.getInputStream()){
                    int at=(int)start,stop=(int)end+1,n;
                    while(at<stop&&!closed&&(n=in.read(data,at,stop-at))>0){
                        at+=n;
                        synchronized(lock){filled[chunk]=at-chunk*CHUNK;lock.notifyAll();}
                        failures=0;
                    }
                }
            }catch(Refused refused){fail(new IOException("youtube_stream_refused"));return;}
            catch(Exception e){
                // The range is asked for again from the byte it stopped at.
                if(++failures>=RETRIES){fail(new IOException("youtube_stream_stalled"));return;}
                try{Thread.sleep(700);}catch(InterruptedException interrupted){return;}
            }finally{if(connection!=null)connection.disconnect();}
        }
    }
    private static final class Refused extends Exception{Refused(int status){super("refused "+status);}}
    private void fail(IOException e){Log.w("Sonora","youtube audio failed: "+e.getMessage());failure=e;synchronized(lock){lock.notifyAll();}}
    /** The whole song has arrived: it is kept, so playing it again asks YouTube for nothing. */
    private void keep(){
        if(closed)return;
        try{
            File part=new File(kept.getPath()+".part");
            try(FileOutputStream out=new FileOutputStream(part)){out.write(data);}
            try(FileOutputStream out=new FileOutputStream(facts)){out.write(factsText.getBytes("UTF-8"));}
            if(part.renameTo(kept))trim(kept.getParentFile());
        }catch(Exception e){Log.w("Sonora","youtube audio not kept: "+e);}
        finally{done=true;}
    }

    @Override public int readAt(long position,byte[] buffer,int offset,int size)throws IOException{
        if(position>=length)return -1;
        int at=(int)position,chunk=at/CHUNK,inside=at-chunk*CHUNK;
        long deadline=System.currentTimeMillis()+PATIENCE;
        synchronized(lock){
            while(filled[chunk]<=inside){
                if(closed)throw new IOException("closed");
                if(failure!=null)throw failure;
                // A seek past the download: the download goes on from here once the range in hand is in.
                cursor=chunk;
                long left=deadline-System.currentTimeMillis();
                if(left<=0)throw new IOException("youtube_stream_timeout");
                try{lock.wait(Math.min(left,500));}catch(InterruptedException e){throw new IOException("interrupted");}
            }
            int n=Math.min(size,filled[chunk]-inside);
            System.arraycopy(data,at,buffer,offset,n);readHead=at+n;
            return n;
        }
    }
    @Override public long getSize(){return length;}
    @Override public void close(){closed=true;synchronized(lock){lock.notifyAll();}}
}
