package org.sonora.personal;

import android.content.Context;
import android.net.Uri;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.dash.DashMediaSource;
import androidx.media3.exoplayer.dash.manifest.DashManifest;
import androidx.media3.exoplayer.dash.manifest.DashManifestParser;
import androidx.media3.exoplayer.drm.DefaultDrmSessionManager;
import androidx.media3.exoplayer.drm.ExoMediaDrm;
import androidx.media3.exoplayer.drm.FrameworkMediaDrm;
import androidx.media3.exoplayer.drm.HttpMediaDrmCallback;
import androidx.media3.exoplayer.drm.MediaDrmCallback;
import androidx.media3.exoplayer.drm.MediaDrmCallbackException;
import androidx.media3.exoplayer.hls.HlsMediaSource;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.source.MediaSource;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Map;
import java.util.UUID;

/**
 * The songs that come as a playlist of segments, which the phone's plain player cannot read, played by
 * Android's own Media3 player.
 *
 * A whole Apple Music song plays the way the desktop plays it: the phone's own Widevine, through Android's DRM
 * framework, asks Apple for a license and decrypts the song as it plays. The key stays inside the phone's DRM
 * and is never read out. A song the listener uploaded is not protected and plays as it is.
 *
 * A Tidal song at its best quality is DASH: unprotected FLAC in segments, which only need joining.
 *
 * Nothing of either is kept.
 */
@androidx.annotation.OptIn(markerClass=androidx.media3.common.util.UnstableApi.class)
final class StreamPlayer {
    interface Events{void ready(long duration);void ended();void failed(String reason);}
    private final ExoPlayer player;
    private boolean began;

    /** A whole Apple Music song. Built on the main thread, which is the one every call here is made from. */
    static StreamPlayer apple(Context context,WebMusic.Whole whole,long from,Events events){
        Context app=context.getApplicationContext();
        // The song's bytes are asked for with the account's token, as the desktop asks; WebMusic has checked they are Apple's.
        DataSource.Factory sources=new DefaultDataSource.Factory(app,new DefaultHttpDataSource.Factory().setUserAgent(WebMusic.SAFARI).setDefaultRequestProperties(Map.of("x-apple-music-user-token",whole.member)));
        if(whole.hls==null)return new StreamPlayer(app,new DefaultMediaSourceFactory(sources).createMediaSource(MediaItem.fromUri(whole.plain)),from,events);
        MediaDrmCallback licenses=new MediaDrmCallback(){
            // A phone that was never set up for Widevine asks Google for its certificate first, as any player does.
            private final HttpMediaDrmCallback setup=new HttpMediaDrmCallback(null,new DefaultHttpDataSource.Factory());
            @Override public byte[] executeProvisionRequest(UUID uuid,ExoMediaDrm.ProvisionRequest request)throws MediaDrmCallbackException{return setup.executeProvisionRequest(uuid,request);}
            @Override public byte[] executeKeyRequest(UUID uuid,ExoMediaDrm.KeyRequest request)throws MediaDrmCallbackException{
                try{return WebMusic.appleLicense(app,request.getData(),whole);}
                catch(Exception e){Uri at=Uri.parse(WebMusic.LICENSE);throw new MediaDrmCallbackException(new DataSpec(at),at,Collections.emptyMap(),0,e);}
            }
        };
        DefaultDrmSessionManager drm=new DefaultDrmSessionManager.Builder().setUuidAndExoMediaDrmProvider(C.WIDEVINE_UUID,FrameworkMediaDrm.DEFAULT_PROVIDER).build(licenses);
        String playlist=android.util.Base64.encodeToString(whole.hls.getBytes(StandardCharsets.UTF_8),android.util.Base64.NO_WRAP);
        MediaItem item=new MediaItem.Builder().setUri(Uri.parse("data:application/x-mpegURL;base64,"+playlist)).setMimeType(MimeTypes.APPLICATION_M3U8).build();
        return new StreamPlayer(app,new HlsMediaSource.Factory(sources).setDrmSessionManagerProvider(unused->drm).createMediaSource(item),from,events);
    }
    /**
     * A song whose DASH manifest is in hand, as Tidal's best quality comes: the manifest names every segment by
     * its whole address, so nothing is asked of the place it came from, and no account token goes with a segment.
     */
    static StreamPlayer dash(Context context,String manifest,long from,Events events)throws java.io.IOException{
        Context app=context.getApplicationContext();
        DashManifest read=new DashManifestParser().parse(Uri.parse("https://tidal.com/"),new java.io.ByteArrayInputStream(manifest.getBytes(StandardCharsets.UTF_8)));
        if(read.dynamic)throw new java.io.IOException("live_manifest");
        return new StreamPlayer(app,new DashMediaSource.Factory(new DefaultHttpDataSource.Factory()).createMediaSource(read),from,events);
    }
    private StreamPlayer(Context app,MediaSource source,long from,Events events){
        // A song is read ahead as it plays: it starts on its first seconds, and up to two minutes are kept in
        // hand so a tunnel or a weak signal does not stop it. Nothing is written to the phone.
        androidx.media3.exoplayer.DefaultLoadControl reading=new androidx.media3.exoplayer.DefaultLoadControl.Builder().setBufferDurationsMs(30_000,120_000,1_500,3_000).setPrioritizeTimeOverSizeThresholds(true).build();
        player=new ExoPlayer.Builder(app).setLoadControl(reading).build();
        // Every player of Sonora's plays in one audio session, which is the one the equalizer shapes.
        player.setAudioSessionId(Tuning.session(app));
        // The service asks for the audio focus itself, as it does for every other source.
        player.setAudioAttributes(new AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),false);
        player.setWakeMode(C.WAKE_MODE_NETWORK);
        player.addListener(new Player.Listener(){
            @Override public void onPlaybackStateChanged(int state){
                if(state==Player.STATE_READY&&!began){began=true;long length=player.getDuration();events.ready(length==C.TIME_UNSET?0:length);}
                else if(state==Player.STATE_ENDED)events.ended();
            }
            @Override public void onPlayerError(PlaybackException error){events.failed(reason(error));}
        });
        player.setMediaSource(source);
        if(from>0)player.seekTo(from);
        player.setPlayWhenReady(true);player.prepare();
    }
    /** Why playback stopped, in a word fit for the log: the license's own refusal when that is the cause. */
    private static String reason(PlaybackException error){
        for(Throwable cause=error;cause!=null;cause=cause.getCause()){
            String said=cause instanceof java.io.IOException?cause.getMessage():null;
            if(said!=null&&said.matches("[0-9A-Za-z_ ]{1,40}"))return said;
        }
        return error.getErrorCodeName();
    }
    void play(){player.play();}
    void pause(){player.pause();}
    void seek(long to){player.seekTo(Math.max(0,to));}
    long position(){return Math.max(0,player.getCurrentPosition());}
    void volume(float level){player.setVolume(level);}
    void release(){player.release();}
}
