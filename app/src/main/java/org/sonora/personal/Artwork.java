package org.sonora.personal;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.widget.ImageView;
import android.util.LruCache;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.Set;
import java.util.concurrent.Executor;

/** Bounded, asynchronous album artwork, using original Sonora icon geometry as the fallback. */
final class Artwork {
    private static final LruCache<String,Bitmap> CACHE=new LruCache<>(16384){@Override protected int sizeOf(String key,Bitmap b){return b.getByteCount()/1024;}};
    /** Image CDNs the synced Spotify and YouTube Music libraries point at; nothing else is fetched. */
    private static final Set<String> HOSTS=Set.of("avatars.githubusercontent.com","i.scdn.co","mosaic.scdn.co","image-cdn-fa.spotifycdn.com","image-cdn-ak.spotifycdn.com",
        "i.ytimg.com","lh3.googleusercontent.com","yt3.googleusercontent.com","yt3.ggpht.com");
    static void load(Context context,ImageView image,Track track,Executor worker){
        String key=track.source+":"+track.id;image.setTag(R.id.artwork_key,track.id+"|"+track.artwork);
        if(track.source.equals("local")){fetch(context,image,key,worker,()->{try(MediaMetadataRetriever m=new MediaMetadataRetriever()){m.setDataSource(context,android.net.Uri.parse(track.id));return m.getEmbeddedPicture();}});return;}
        fetch(context,image,key,worker,()->download(context,address(track)));
    }
    /** A YouTube Music song's own cover when it has one, otherwise the video's thumbnail. */
    private static String address(Track track){
        if(MediaServer.is(track.source))return track.artwork==null||track.artwork.isEmpty()?null:"server:"+track.source+":"+track.artwork;
        if(!track.source.equals("youtube"))return track.artwork;
        String cover=track.artwork==null?"":track.artwork;
        if(cover.startsWith("https://lh3.googleusercontent.com/")||cover.startsWith("https://yt3.googleusercontent.com/"))return cover;
        return "https://i.ytimg.com/vi/"+track.id+"/hqdefault.jpg";
    }
    /** Playlist covers and other artwork that is only known by its address. */
    static void url(Context context,ImageView image,String address,Executor worker){
        image.setTag(R.id.artwork_key,address);fetch(context,image,"url:"+address,worker,()->download(context,address));
    }
    /** Lets go of the pictures kept for a quick redraw; the ones on screen stay with their views. */
    static void trim(){CACHE.evictAll();}
    private interface Source{byte[] read()throws Exception;}
    private static void fetch(Context context,ImageView image,String key,Executor worker,Source source){
        image.setTag(key);
        image.setImageResource(R.drawable.up_music);image.setImageTintList(android.content.res.ColorStateList.valueOf(context.getColor(R.color.up_muted_foreground)));
        image.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        // A picture is decoded no larger than the view that shows it. A view not yet placed has no size to go by,
        // so its picture waits until it joins the window, which is before it is first drawn.
        if(image.getLayoutParams()==null&&!image.isAttachedToWindow()){image.post(()->{if(key.equals(image.getTag()))sized(image,key,worker,source);});return;}
        sized(image,key,worker,source);
    }
    private static void sized(ImageView image,String key,Executor worker,Source source){
        android.view.ViewGroup.LayoutParams at=image.getLayoutParams();int side=at==null?-1:Math.max(at.width,at.height);
        // A picture that fills its frame is as large as the frame turns out to be, known once it is laid out.
        if(side<=0&&at!=null){
            side=Math.max(image.getWidth(),image.getHeight());
            if(side<=0){
                image.addOnLayoutChangeListener(new android.view.View.OnLayoutChangeListener(){
                    @Override public void onLayoutChange(android.view.View v,int l,int t,int r,int b,int ol,int ot,int or,int ob){
                        if(r-l<=0&&b-t<=0)return;image.removeOnLayoutChangeListener(this);
                        if(key.equals(image.getTag()))image.post(()->{if(key.equals(image.getTag()))sized(image,key,worker,source);});
                    }});
                return;
            }
        }
        int limit=side<=0?LARGE:side<=200?200:side<=420?420:side<=560?560:LARGE;String sizedKey=key+"@"+limit;
        Bitmap existing=CACHE.get(sizedKey);if(existing==null&&limit<LARGE)existing=CACHE.get(key+"@"+LARGE);
        if(existing!=null){bind(image,existing);return;}
        FETCHERS.execute(()->{
            // The row may have been given another song, or scrolled away, while this waited its turn.
            if(!key.equals(image.getTag()))return;
            Bitmap bitmap=null;
            try{bitmap=decode(source.read(),limit);}catch(Exception ignored){}
            if(bitmap==null)return;CACHE.put(sizedKey,bitmap);Bitmap finalBitmap=bitmap;
            image.post(()->{if(key.equals(image.getTag()))bind(image,finalBitmap);});
        });
    }
    /**
     * Pictures are fetched on threads of their own, newest asked first. A list flung through asks for hundreds of
     * covers, and on the window's shared workers a search or a sync then waited behind all of them; the ones still
     * on screen when the fling stops are the ones asked last.
     */
    private static final java.util.concurrent.ThreadPoolExecutor FETCHERS=fetchers();
    private static java.util.concurrent.ThreadPoolExecutor fetchers(){
        var newestFirst=new java.util.concurrent.LinkedBlockingDeque<Runnable>(){@Override public boolean offer(Runnable task){return offerFirst(task);}};
        var pool=new java.util.concurrent.ThreadPoolExecutor(3,3,30,java.util.concurrent.TimeUnit.SECONDS,newestFirst,task->{Thread thread=new Thread(task,"artwork");thread.setDaemon(true);return thread;});
        pool.allowCoreThreadTimeOut(true);return pool;
    }
    /** The longest side of a picture shown large: the full screen cover, the widget. */
    private static final int LARGE=640;
    /** The same artwork, read on the caller's thread: the home screen widget draws it into bitmaps. */
    static Bitmap bitmap(Context context,Track track){
        String key=track.source+":"+track.id+"@"+LARGE;
        Bitmap existing=CACHE.get(key);if(existing!=null)return existing;
        Bitmap bitmap=null;
        try{
            if(track.source.equals("local"))try(MediaMetadataRetriever m=new MediaMetadataRetriever()){m.setDataSource(context,android.net.Uri.parse(track.id));bitmap=decode(m.getEmbeddedPicture(),LARGE);}
            else if(android.os.Looper.myLooper()==android.os.Looper.getMainLooper()){
                // The widget asks on the main thread, which must never wait for the network: a picture already on
                // the phone is read, and one that is not is fetched behind, for the next time the widget is drawn.
                String address=address(track);
                if(address!=null&&!address.isEmpty()){
                    java.io.File file=kept(context,address);
                    if(file.isFile()&&file.length()>0)bitmap=decode(java.nio.file.Files.readAllBytes(file.toPath()),LARGE);
                    else{Context app=context.getApplicationContext();Thread behind=new Thread(()->{try{download(app,address);}catch(Exception ignored){}},"artwork-behind");behind.setDaemon(true);behind.start();}
                }
            }
            else bitmap=decode(download(context,address(track)),LARGE);
        }catch(Exception ignored){}
        if(bitmap!=null)CACHE.put(key,bitmap);
        return bitmap;
    }
    private static Bitmap decode(byte[] bytes,int limit){
        if(bytes==null||bytes.length>4*1024*1024)return null;
        BitmapFactory.Options options=new BitmapFactory.Options();options.inJustDecodeBounds=true;BitmapFactory.decodeByteArray(bytes,0,bytes.length,options);
        if(options.outWidth<=0||options.outWidth>16384||options.outHeight>16384)return null;
        options.inJustDecodeBounds=false;options.inSampleSize=1;while(Math.max(options.outWidth,options.outHeight)/options.inSampleSize>=limit*2)options.inSampleSize*=2;
        Bitmap bitmap=BitmapFactory.decodeByteArray(bytes,0,bytes.length,options);
        // YouTube's 4:3 thumbnails carry black bands above and below a 16:9 frame.
        if(bitmap!=null&&bitmap.getWidth()*3==bitmap.getHeight()*4){int band=bitmap.getHeight()/8;bitmap=Bitmap.createBitmap(bitmap,0,band,bitmap.getWidth(),bitmap.getHeight()-band*2);}
        // Brought down to the size it shows at: a card's cover then holds a third of the memory.
        if(bitmap!=null){int side=Math.max(bitmap.getWidth(),bitmap.getHeight());if(side>limit)bitmap=Bitmap.createScaledBitmap(bitmap,Math.max(1,bitmap.getWidth()*limit/side),Math.max(1,bitmap.getHeight()*limit/side),true);}
        // A small picture is only ever drawn, so it lives in graphics memory alone instead of there and in the heap.
        if(bitmap!=null&&limit<LARGE){try{Bitmap drawn=bitmap.copy(Bitmap.Config.HARDWARE,false);if(drawn!=null){bitmap.recycle();bitmap=drawn;}}catch(Exception ignored){}}
        return bitmap;
    }
    /** How much the pictures kept on the phone may take up before the oldest are dropped. */
    private static final long KEPT_LIMIT=64L*1024*1024;
    private static int keptSince;
    private static java.io.File kept(Context context,String address)throws Exception{
        java.io.File dir=new java.io.File(context.getCacheDir(),"artwork");dir.mkdirs();
        byte[] hash=java.security.MessageDigest.getInstance("SHA-256").digest(address.getBytes("UTF-8"));
        StringBuilder name=new StringBuilder();for(int i=0;i<16;i++)name.append(String.format("%02x",hash[i]));
        return new java.io.File(dir,name.toString());
    }
    /** Drops the oldest kept pictures once they are over their size; looked at once in a while. */
    private static synchronized void trim(java.io.File dir){
        if(++keptSince<40)return;keptSince=0;
        java.io.File[] files=dir.listFiles();if(files==null)return;
        long total=0;for(java.io.File f:files)total+=f.length();
        if(total<=KEPT_LIMIT)return;
        java.util.Arrays.sort(files,(a,b)->Long.compare(a.lastModified(),b.lastModified()));
        for(java.io.File f:files){if(total<=KEPT_LIMIT*3/4)break;total-=f.length();f.delete();}
    }
    /** A picture's bytes: from the phone when it was fetched before, so a cover is downloaded once. */
    private static byte[] download(Context context,String address)throws Exception{
        if(address==null||address.isEmpty())return null;
        // A picture on the user's own server is named by its reference, so no token is kept with it.
        boolean served=address.startsWith("server:");
        String real=served?MediaServer.picture(context,address,640):address;if(real==null)return null;
        URI uri=URI.create(real);
        if(served?!("https".equals(uri.getScheme())||"http".equals(uri.getScheme())):(!"https".equals(uri.getScheme())||!HOSTS.contains(uri.getHost())))return null;
        java.io.File file=kept(context,address);
        if(file.isFile()&&file.length()>0){
            try{byte[] bytes=java.nio.file.Files.readAllBytes(file.toPath());file.setLastModified(System.currentTimeMillis());return bytes;}catch(Exception ignored){}
        }
        byte[] bytes=fetch(uri);
        if(bytes!=null&&bytes.length>0){
            try{java.io.File part=new java.io.File(file.getPath()+".part");try(var out=new java.io.FileOutputStream(part)){out.write(bytes);}part.renameTo(file);trim(file.getParentFile());}catch(Exception ignored){}
        }
        return bytes;
    }
    private static byte[] fetch(URI uri)throws Exception{
        HttpURLConnection connection=(HttpURLConnection)uri.toURL().openConnection();connection.setConnectTimeout(10000);connection.setReadTimeout(10000);
        try(var stream=connection.getInputStream();var out=new java.io.ByteArrayOutputStream()){
            byte[] buffer=new byte[8192];int n;while((n=stream.read(buffer))!=-1){if(out.size()+n>4*1024*1024)return null;out.write(buffer,0,n);}return out.toByteArray();
        }finally{connection.disconnect();}
    }
    private static void bind(ImageView image,Bitmap bitmap){image.setImageTintList(null);image.setScaleType(ImageView.ScaleType.CENTER_CROP);image.setImageBitmap(bitmap);}
}
