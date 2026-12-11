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
        WebMusic.DeezerStream found=WebMusic.deezerStream(context,id,YouTubeAudio.quality(context));
        sweep(context);
        HttpURLConnection connection=(HttpURLConnection)URI.create(found.url).toURL().openConnection();
        connection.setConnectTimeout(12000);connection.setReadTimeout(30000);connection.setRequestProperty("User-Agent",WebMusic.FIREFOX);
        boolean kept=false;
        try{
            int code=connection.getResponseCode();if(code!=200)throw new IOException("HTTP "+code);
            long length=connection.getContentLengthLong();
            DeezerAudio audio=new DeezerAudio(File.createTempFile("song",".bin",vault(context)),connection,length,found.key);
            kept=true;
            int bitrate=found.format.equals("MP3_128")?128_000:found.format.equals("MP3_320")?320_000:0;
            android.util.Log.i("Sonora","deezer streams as "+found.format);
            return new YouTubeAudio.Song(null,audio,gain(found.gain),bitrate);
        }finally{if(!kept)connection.disconnect();}
    }

    private final File file;private final RandomAccessFile store;private final HttpURLConnection connection;
    private final long length;private final Object lock=new Object();
    private volatile long arrived;private volatile boolean done,closed;private volatile IOException failure;
    private DeezerAudio(File file,HttpURLConnection connection,long length,byte[] key)throws IOException{
        this.file=file;this.connection=connection;this.length=length;store=new RandomAccessFile(file,"rw");OPEN.add(this);
        Thread reader=new Thread(()->read(key),"deezer-stream");reader.setDaemon(true);reader.start();
    }
    /** Reads the song from first byte to last, undoing each whole block before it is written where the player reads. */
    private void read(byte[] secret){
        try(InputStream in=connection.getInputStream()){
            Cipher cipher=Cipher.getInstance("Blowfish/CBC/NoPadding");SecretKeySpec key=new SecretKeySpec(secret,"Blowfish");
            byte[] buffer=new byte[BLOCK*32];int held=0;long blocks=0;
            while(!closed){
                int n=in.read(buffer,held,buffer.length-held);
                if(n<0)break;
                held+=n;int whole=held-held%BLOCK;
                for(int at=0;at<whole;at+=BLOCK)decipher(cipher,key,buffer,at,BLOCK,blocks++);
                if(whole>0){write(buffer,whole);System.arraycopy(buffer,whole,buffer,0,held-whole);held-=whole;}
            }
            // What is left is a part of a block, and that is never enciphered.
            if(!closed&&held>0)write(buffer,held);
            if(!closed&&length>0&&arrived<length)throw new IOException("cut short");
        }catch(Exception e){if(!closed)failure=e instanceof IOException io?io:new IOException("deezer_read");}
        finally{done=true;connection.disconnect();synchronized(lock){lock.notifyAll();}}
    }
    private void write(byte[] buffer,int count)throws IOException{
        synchronized(lock){if(closed)return;store.seek(arrived);store.write(buffer,0,count);arrived+=count;lock.notifyAll();}
    }
    @Override public int readAt(long position,byte[] buffer,int offset,int size)throws IOException{
        if(size==0)return 0;
        synchronized(lock){
            // A place the song has not reached yet is waited for: it comes in order, from its start.
            while(!closed&&position>=arrived&&!done&&failure==null){try{lock.wait(1000);}catch(InterruptedException e){throw new IOException("interrupted");}}
            if(closed)throw new IOException("closed");
            if(position>=arrived){if(failure!=null)throw failure;return -1;}
            int count=(int)Math.min(size,arrived-position);store.seek(position);store.readFully(buffer,offset,count);return count;
        }
    }
    @Override public long getSize(){return length>0?length:-1;}
    @Override public void close(){
        synchronized(lock){if(closed)return;closed=true;lock.notifyAll();try{store.close();}catch(IOException ignored){}}
        connection.disconnect();OPEN.remove(this);file.delete();
    }
}
