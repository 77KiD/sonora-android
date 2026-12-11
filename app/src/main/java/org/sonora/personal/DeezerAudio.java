package org.sonora.personal;

import android.content.Context;
import android.media.MediaDataSource;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * A whole Deezer song, read the way the desktop app reads it (crates/deezer/src/decrypt.rs and playback.rs): the
 * file comes in 2048-byte blocks of which every third is enciphered, and each is undone as it arrives. What has
 * arrived is held in the app's private cache only while the song plays or waits to: it is removed when the player
 * lets go of it, is never kept for later and cannot be downloaded.
 */
final class DeezerAudio extends MediaDataSource {
    static final int BLOCK=2048;
    private static final int STRIPE=3;
    private static final byte[] IV={0,1,2,3,4,5,6,7};
    private static final Set<DeezerAudio> OPEN=ConcurrentHashMap.newKeySet();
    private static File vault(Context context){File dir=new File(context.getCacheDir(),"deezer-audio");dir.mkdirs();return dir;}
    /** Removes what a song left behind that no player has open, as after the app was stopped mid-song. */
    static void sweep(Context context){
        File[] files=vault(context).listFiles();if(files==null)return;
        for(File f:files){boolean held=false;for(DeezerAudio open:OPEN)held|=open.file.equals(f);if(!held)f.delete();}
    }
    /** Deezer measures a song's loudness; one louder than the level it aims for is turned down, none is turned up. */
    private static float gain(double measured){
        if(Double.isNaN(measured)||measured>=0||measured<-70)return 1f;
        return (float)Math.max(0.1,Math.min(1,Math.pow(10,(-15-measured)/20)));
    }
    /** Undoes one block in place when it is one of the enciphered ones. A short block, the song's last, never is. */
    static void decipher(Cipher cipher,SecretKeySpec key,byte[] block,int offset,int length,long index)throws Exception{
        if(index%STRIPE!=0||length<BLOCK)return;
        cipher.init(Cipher.DECRYPT_MODE,key,new IvParameterSpec(IV));
        cipher.doFinal(block,offset,BLOCK,block,offset);
    }
    /** Opens the song for Sonora's player. Blocks while Deezer is asked where it is, so it is called off the main thread. */
    static YouTubeAudio.Song open(Context context,String id)throws Exception{
        WebMusic.DeezerStream found=WebMusic.deezerStream(context,id,MediaServer.hiRes(context)?"hires":YouTubeAudio.quality(context));
        sweep(context);
        HttpURLConnection connection=(HttpURLConnection)URI.create(found.url).toURL().openConnection();
        connection.setConnectTimeout(12000);connection.setReadTimeout(30000);connection.setRequestProperty("User-Agent",WebMusic.FIREFOX);
        boolean kept=false;
        try{
            int code=connection.getResponseCode();if(code!=200)throw new IOException("HTTP "+code);
            long length=connection.getContentLengthLong();
            DeezerAudio audio=new DeezerAudio(File.createTempFile("song",".bin",vault(context)),connection,length,found.key,found.url);
            kept=true;
            int bitrate=found.format.equals("MP3_128")?128_000:found.format.equals("MP3_320")?320_000:0;
            android.util.Log.i("Sonora","deezer streams as "+found.format);
            return new YouTubeAudio.Song(null,audio,gain(found.gain),bitrate);
        }finally{if(!kept)connection.disconnect();}
    }

    /** How far past what has arrived a read may be before a second download is started near it. */
    private static final long LEAP=384*1024;
    private final File file;private final RandomAccessFile store;private final HttpURLConnection connection;
    private final long length;private final Object lock=new Object();private final byte[] secret;private final String url;
    private volatile long arrived;private volatile boolean done,closed;private volatile IOException failure;
    /** A second stretch of the song, fetched from where the listener went to: where it starts and how far it has come. */
    private long leapFrom=-1,leapTo=-1;private int leap;private HttpURLConnection leaping;private volatile boolean leapRefused;
    private DeezerAudio(File file,HttpURLConnection connection,long length,byte[] key,String url)throws IOException{
        this.file=file;this.connection=connection;this.length=length;this.secret=key;this.url=url;store=new RandomAccessFile(file,"rw");OPEN.add(this);
        Thread reader=new Thread(()->{
            try(InputStream in=connection.getInputStream()){
                pour(in,0,-1);
                if(!closed&&length>0&&arrived<length)throw new IOException("cut short");
            }catch(Exception e){if(!closed)failure=e instanceof IOException io?io:new IOException("deezer_read");}
            finally{done=true;connection.disconnect();synchronized(lock){lock.notifyAll();}}
        },"deezer-stream");reader.setDaemon(true);reader.start();
    }
    /**
     * Reads a stretch of the song that starts at `start`, a block's edge, undoing each whole block before it is
     * written where the player reads. `turn` is -1 for the song read from its first byte, else the second
     * stretch's number, which stops being written once the listener has gone elsewhere again.
     */
    private void pour(InputStream in,long start,int turn)throws Exception{
        Cipher cipher=Cipher.getInstance("Blowfish/CBC/NoPadding");SecretKeySpec key=new SecretKeySpec(secret,"Blowfish");
        byte[] buffer=new byte[BLOCK*32];int held=0;long blocks=start/BLOCK,at=start;
        while(!closed){
            int n=in.read(buffer,held,buffer.length-held);
            if(n<0)break;
            held+=n;int whole=held-held%BLOCK;
            for(int i=0;i<whole;i+=BLOCK)decipher(cipher,key,buffer,i,BLOCK,blocks++);
            if(whole>0){if(!write(buffer,whole,at,turn))return;at+=whole;System.arraycopy(buffer,whole,buffer,0,held-whole);held-=whole;}
        }
        // What is left is a part of a block, the song's last, and that is never enciphered.
        if(!closed&&held>0)write(buffer,held,at,turn);
    }
    private boolean write(byte[] buffer,int count,long at,int turn)throws IOException{
        synchronized(lock){
            if(closed||(turn>=0&&turn!=leap))return false;
            store.seek(at);store.write(buffer,0,count);
            if(turn<0)arrived=at+count;else leapTo=at+count;
            lock.notifyAll();return true;
        }
    }
    /** Starts the second stretch at the block `position` is in, in place of the one fetched before, if any. */
    private void leapTo(long position){
        long start=position-position%BLOCK;int turn=++leap;leapFrom=start;leapTo=start;
        HttpURLConnection old=leaping;leaping=null;if(old!=null)old.disconnect();
        Thread reader=new Thread(()->{
            HttpURLConnection second=null;
            try{
                second=(HttpURLConnection)URI.create(url).toURL().openConnection();
                second.setConnectTimeout(12000);second.setReadTimeout(30000);second.setRequestProperty("User-Agent",WebMusic.FIREFOX);second.setRequestProperty("Range","bytes="+start+"-");
                synchronized(lock){if(closed||turn!=leap)return;leaping=second;}
                // A server that answers the whole song instead is left alone: the first download gets there.
                if(second.getResponseCode()!=206){leapRefused=true;return;}
                try(InputStream in=second.getInputStream()){pour(in,start,turn);}
            }catch(Exception e){if(!closed&&turn==leap){leapRefused=true;android.util.Log.w("Sonora","deezer second stretch stopped");}}
            finally{if(second!=null)second.disconnect();synchronized(lock){if(turn==leap&&leapTo<=leapFrom){leapFrom=-1;leapTo=-1;}lock.notifyAll();}}
        },"deezer-leap");reader.setDaemon(true);reader.start();
    }
    @Override public int readAt(long position,byte[] buffer,int offset,int size)throws IOException{
        if(size==0)return 0;
        if(length>0&&position>=length)return -1;
        synchronized(lock){
            while(true){
                if(closed)throw new IOException("closed");
                long end=position<arrived?arrived:leapFrom>=0&&position>=leapFrom&&position<leapTo?leapTo:-1;
                if(end>position){int count=(int)Math.min(size,end-position);store.seek(position);store.readFully(buffer,offset,count);return count;}
                if(done){if(failure!=null)throw failure;if(position>=arrived)return -1;}
                // A place far ahead of what has arrived is not waited for: the song is asked for again from there.
                boolean inLeap=leapFrom>=0&&position>=leapFrom&&position<leapTo+LEAP;
                if(!done&&!leapRefused&&length>0&&position>arrived+LEAP&&!inLeap)leapTo(position);
                try{lock.wait(1000);}catch(InterruptedException e){throw new IOException("interrupted");}
            }
        }
    }
    @Override public long getSize(){return length>0?length:-1;}
    @Override public void close(){
        synchronized(lock){if(closed)return;closed=true;lock.notifyAll();try{store.close();}catch(IOException ignored){}}
        connection.disconnect();HttpURLConnection second=leaping;if(second!=null)second.disconnect();OPEN.remove(this);file.delete();
    }
}
