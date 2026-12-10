package org.sonora.personal;

import android.content.Context;
import android.net.Uri;
import android.util.Log;
import androidx.mediarouter.media.MediaRouteSelector;
import androidx.mediarouter.media.MediaRouter;
import com.google.android.gms.cast.CastMediaControlIntent;
import com.google.android.gms.cast.MediaInfo;
import com.google.android.gms.cast.MediaMetadata;
import com.google.android.gms.cast.MediaQueueItem;
import com.google.android.gms.cast.MediaStatus;
import com.google.android.gms.cast.framework.CastContext;
import com.google.android.gms.cast.framework.CastSession;
import com.google.android.gms.cast.framework.SessionManagerListener;
import com.google.android.gms.cast.framework.media.RemoteMediaClient;
import com.google.android.gms.common.images.WebImage;
import java.util.ArrayList;
import java.util.List;

/**
 * Playing on a Cast device: a Chromecast, a TV or a speaker with Cast built in. The device fetches each song from
 * its address by itself, so only what has an address the device can reach is cast: a song on the listener's own
 * Jellyfin, Plex or Subsonic server, and an internet radio station. A song that plays through the phone's own
 * decoding, or that its service protects, is not.
 *
 * Everything here is for the main thread. Google Play services does the work; a phone without it casts nothing.
 */
final class Casting {
    /** A song as the device is told of it. */
    static final class Item {
        final String address,title,artist,album,artwork;final long duration;final boolean live;
        Item(String address,Track track,boolean live){this.address=address;title=track.title;artist=track.artist;album=track.album;artwork=track.artwork;duration=track.duration;this.live=live;}
    }
    private static CastContext cast;private static MediaRouter router;private static MediaRouteSelector selector;
    private static final MediaRouter.Callback looking=new MediaRouter.Callback(){};

    static boolean can(Context context,Track track){return track.source.equals(Radio.SOURCE)||(MediaServer.own(track.source)&&MediaServer.ready(context,track.source));}
    /** Starts looking for devices. False when this phone cannot cast. */
    static boolean begin(Context context){
        try{
            Context app=context.getApplicationContext();
            if(cast==null)cast=CastContext.getSharedInstance(app);
            if(router==null){
                router=MediaRouter.getInstance(app);
                selector=new MediaRouteSelector.Builder().addControlCategory(CastMediaControlIntent.categoryForCast(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID)).build();
            }
            router.addCallback(selector,looking,MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY|MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN);
            return true;
        }catch(Throwable e){Log.w("Sonora","cast unavailable: "+e.getClass().getSimpleName());return false;}
    }
    /** Stops looking; a device already connected stays so. */
    static void end(){if(router!=null)router.removeCallback(looking);}
    static List<MediaRouter.RouteInfo> devices(){
        List<MediaRouter.RouteInfo> found=new ArrayList<>();if(router==null)return found;
        for(MediaRouter.RouteInfo route:router.getRoutes())if(!route.isDefault()&&route.isEnabled()&&route.matchesSelector(selector))found.add(route);
        return found;
    }
    private static CastSession session(){try{return cast==null?null:cast.getSessionManager().getCurrentCastSession();}catch(Throwable e){return null;}}
    static boolean connected(){CastSession s=session();return s!=null&&s.isConnected();}
    static String device(){CastSession s=session();return s==null||s.getCastDevice()==null?"":s.getCastDevice().getFriendlyName();}
    /** Connects to a device, then says which way it went, once. */
    static void connect(MediaRouter.RouteInfo route,Runnable ready,Runnable failed){
        SessionManagerListener<CastSession> listener=new SessionManagerListener<CastSession>(){
            private void done(Runnable then){cast.getSessionManager().removeSessionManagerListener(this,CastSession.class);then.run();}
            @Override public void onSessionStarted(CastSession s,String id){done(ready);}
            @Override public void onSessionResumed(CastSession s,boolean wasSuspended){done(ready);}
            @Override public void onSessionStartFailed(CastSession s,int error){Log.w("Sonora","cast start failed "+error);done(failed);}
            @Override public void onSessionResumeFailed(CastSession s,int error){done(failed);}
            @Override public void onSessionStarting(CastSession s){}
            @Override public void onSessionEnding(CastSession s){}
            @Override public void onSessionEnded(CastSession s,int error){}
            @Override public void onSessionResuming(CastSession s,String id){}
            @Override public void onSessionSuspended(CastSession s,int reason){}
        };
        cast.getSessionManager().addSessionManagerListener(listener,CastSession.class);
        router.selectRoute(route);
    }
    private static RemoteMediaClient client(){CastSession s=session();return s==null?null:s.getRemoteMediaClient();}
    /** Hands the device a line of songs to play from the first. False when no device is connected. */
    static boolean load(List<Item> items){
        RemoteMediaClient client=client();if(client==null||items.isEmpty())return false;
        MediaQueueItem[] queue=new MediaQueueItem[items.size()];
        for(int i=0;i<queue.length;i++){
            Item item=items.get(i);
            MediaMetadata about=new MediaMetadata(MediaMetadata.MEDIA_TYPE_MUSIC_TRACK);
            about.putString(MediaMetadata.KEY_TITLE,item.title);
            if(!item.artist.isEmpty())about.putString(MediaMetadata.KEY_ARTIST,item.artist);
            if(!item.album.isEmpty())about.putString(MediaMetadata.KEY_ALBUM_TITLE,item.album);
            if(item.artwork.startsWith("http"))about.addImage(new WebImage(Uri.parse(item.artwork)));
            MediaInfo.Builder media=new MediaInfo.Builder(item.address).setContentType("audio/mpeg").setMetadata(about)
                .setStreamType(item.live?MediaInfo.STREAM_TYPE_LIVE:MediaInfo.STREAM_TYPE_BUFFERED);
            if(!item.live&&item.duration>0)media.setStreamDuration(item.duration);
            queue[i]=new MediaQueueItem.Builder(media.build()).setAutoplay(true).build();
        }
        client.queueLoad(queue,0,MediaStatus.REPEAT_MODE_REPEAT_OFF,null);
        return true;
    }
    /** What the device plays now, or "" when nothing. */
    static String title(){
        RemoteMediaClient client=client();MediaInfo media=client==null?null:client.getMediaInfo();
        MediaMetadata about=media==null?null:media.getMetadata();String title=about==null?null:about.getString(MediaMetadata.KEY_TITLE);
        return title==null?"":title;
    }
    static String artist(){
        RemoteMediaClient client=client();MediaInfo media=client==null?null:client.getMediaInfo();
        MediaMetadata about=media==null?null:media.getMetadata();String artist=about==null?null:about.getString(MediaMetadata.KEY_ARTIST);
        return artist==null?"":artist;
    }
    static boolean paused(){RemoteMediaClient client=client();return client!=null&&client.isPaused();}
    static void toggle(){RemoteMediaClient client=client();if(client!=null)client.togglePlayback();}
    static void next(){RemoteMediaClient client=client();if(client!=null)client.queueNext(null);}
    static void previous(){RemoteMediaClient client=client();if(client!=null)client.queuePrev(null);}
    /** The device's volume, 0 to 100, or -1 when it is not known. */
    static int volume(){CastSession s=session();try{return s==null?-1:(int)Math.round(s.getVolume()*100);}catch(Throwable e){return -1;}}
    static void volume(int change){
        CastSession s=session();if(s==null)return;
        try{s.setVolume(Math.max(0,Math.min(1,s.getVolume()+change/100.0)));}catch(Throwable e){Log.w("Sonora","cast volume: "+e.getClass().getSimpleName());}
    }
    /** Stops the device playing and lets it go. */
    static void stop(){try{if(cast!=null)cast.getSessionManager().endCurrentSession(true);}catch(Throwable e){Log.w("Sonora","cast stop: "+e.getClass().getSimpleName());}}
    private Casting(){}
}
