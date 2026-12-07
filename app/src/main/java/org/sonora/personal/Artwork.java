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
        fetch(context,image,key,worker,()->download(address(track)));
    }
    /** A YouTube Music song's own cover when it has one, otherwise the video's thumbnail. */
    private static String address(Track track){
        if(!track.source.equals("youtube"))return track.artwork;
        String cover=track.artwork==null?"":track.artwork;
        if(cover.startsWith("https://lh3.googleusercontent.com/")||cover.startsWith("https://yt3.googleusercontent.com/"))return cover;
        return "https://i.ytimg.com/vi/"+track.id+"/hqdefault.jpg";
    }
    /** Playlist covers and other artwork that is only known by its address. */
    static void url(Context context,ImageView image,String address,Executor worker){
        image.setTag(R.id.artwork_key,address);fetch(context,image,"url:"+address,worker,()->download(address));
    }
    private interface Source{byte[] read()throws Exception;}
    private static void fetch(Context context,ImageView image,String key,Executor worker,Source source){
        image.setTag(key);
        image.setImageResource(R.drawable.up_music);image.setImageTintList(android.content.res.ColorStateList.valueOf(context.getColor(R.color.up_muted_foreground)));
        image.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        Bitmap existing=CACHE.get(key);if(existing!=null){bind(image,existing);return;}
        worker.execute(()->{
            Bitmap bitmap=null;
            try{bitmap=decode(source.read());}catch(Exception ignored){}
            if(bitmap==null)return;CACHE.put(key,bitmap);Bitmap finalBitmap=bitmap;
            image.post(()->{if(key.equals(image.getTag()))bind(image,finalBitmap);});
        });
    }
    /** The same artwork, read on the caller's thread: the home screen widget draws it into bitmaps. */
    static Bitmap bitmap(Context context,Track track){
        String key=track.source+":"+track.id;
        Bitmap existing=CACHE.get(key);if(existing!=null)return existing;
        Bitmap bitmap=null;
        try{
            if(track.source.equals("local"))try(MediaMetadataRetriever m=new MediaMetadataRetriever()){m.setDataSource(context,android.net.Uri.parse(track.id));bitmap=decode(m.getEmbeddedPicture());}
            else bitmap=decode(download(address(track)));
        }catch(Exception ignored){}
        if(bitmap!=null)CACHE.put(key,bitmap);
        return bitmap;
    }
    private static Bitmap decode(byte[] bytes){
        if(bytes==null||bytes.length>4*1024*1024)return null;
        BitmapFactory.Options options=new BitmapFactory.Options();options.inJustDecodeBounds=true;BitmapFactory.decodeByteArray(bytes,0,bytes.length,options);
        if(options.outWidth<=0||options.outWidth>16384||options.outHeight>16384)return null;
        options.inJustDecodeBounds=false;options.inSampleSize=1;while(Math.max(options.outWidth,options.outHeight)/options.inSampleSize>640)options.inSampleSize*=2;
        Bitmap bitmap=BitmapFactory.decodeByteArray(bytes,0,bytes.length,options);
        // YouTube's 4:3 thumbnails carry black bands above and below a 16:9 frame.
        if(bitmap!=null&&bitmap.getWidth()*3==bitmap.getHeight()*4){int band=bitmap.getHeight()/8;bitmap=Bitmap.createBitmap(bitmap,0,band,bitmap.getWidth(),bitmap.getHeight()-band*2);}
        return bitmap;
    }
    private static byte[] download(String address)throws Exception{
        if(address==null||address.isEmpty())return null;
        URI uri=URI.create(address);
        if(!"https".equals(uri.getScheme())||!HOSTS.contains(uri.getHost()))return null;
        HttpURLConnection connection=(HttpURLConnection)uri.toURL().openConnection();connection.setConnectTimeout(10000);connection.setReadTimeout(10000);
        try(var stream=connection.getInputStream();var out=new java.io.ByteArrayOutputStream()){
            byte[] buffer=new byte[8192];int n;while((n=stream.read(buffer))!=-1){if(out.size()+n>4*1024*1024)return null;out.write(buffer,0,n);}return out.toByteArray();
        }finally{connection.disconnect();}
    }
    private static void bind(ImageView image,Bitmap bitmap){image.setImageTintList(null);image.setScaleType(ImageView.ScaleType.CENTER_CROP);image.setImageBitmap(bitmap);}
}
