package org.sonora.personal;

import android.app.*;
import android.content.*;
import android.media.*;
import android.media.session.*;
import android.net.Uri;
import android.os.*;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** One queue and media session; visible YouTube playback is delegated to the foreground screen. */
public final class PlaybackService extends Service {
    static final String UPDATE="org.sonora.personal.UPDATE";
    private static final int NOTIFICATION=20;
    static volatile PlaybackService active;
    static volatile Track current;
    static volatile boolean playing=false,loading=false,shuffle=false;
    static volatile int repeat=0;
    private static List<Track> pending;
    static volatile long position=0,duration=0;
    interface VideoHost { void video(String action,Track track,int generation,long position); }
    private static VideoHost videoHost;
    static void attachVideo(VideoHost host){videoHost=host;if(active!=null&&current!=null&&current.source.equals("youtube"))active.video("restore");}
    static void detachVideo(VideoHost host){if(videoHost==host){if(active!=null&&current!=null&&current.source.equals("youtube"))active.pause();videoHost=null;}}
    static void videoState(int generation,int state,long position,long duration){
        PlaybackService service=active;if(service==null||generation!=service.generation||current==null||!current.source.equals("youtube"))return;
        if(state==0){service.ended();return;}
        if(state==-2){service.fail("youtube_embed");return;}
        if(state<0)return; // YouTube's -1 is a normal unstarted state, not a playback error.
        PlaybackService.position=Math.max(0,position);PlaybackService.duration=Math.max(0,duration);
        playing=state==1;loading=state==3;service.updateMetadata();service.publish(0);
    }
    static void enqueue(Context context,Track track){
        if(active==null){play(context,java.util.Collections.singletonList(track),0);return;}
        active.queue.add(track);active.publish(0);
    }
    private void video(String action){if(videoHost!=null)videoHost.video(action,current,generation,position);}
    /** Spotify songs play in the official Spotify app over Spotify Connect, as the desktop plays them in Soloist. */
    private JSONObject spotify()throws Exception{
        String name=android.provider.Settings.Global.getString(getContentResolver(),"device_name");
        return new JSONObject().put("directory",new java.io.File(getNoBackupFilesDir(),"spotify").getAbsolutePath()).put("model",Build.MODEL).put("name",name==null?"":name);
    }
    private void spotify(String command,long at){
        nativeWorker.execute(()->{try{NativeBridge.INSTANCE.call(command,spotify().put("position",at));}catch(Exception e){String code=SyncDiagnostics.code(e);main.post(()->fail(command+":"+code));}});
    }
    /** Stops whatever plays natively and pauses the Spotify app when Sonora had it playing. */
    private void stopNative(){
        nativeWorker.execute(()->{try{NativeBridge.INSTANCE.call("stop");}catch(Exception ignored){}try{NativeBridge.INSTANCE.call("connect_stop");}catch(Exception ignored){}});
    }
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService nativeWorker=Executors.newSingleThreadExecutor();
    private final ArrayList<Track> queue=new ArrayList<>();
    private MediaPlayer media;
    private MediaSession session;
    private AudioManager audio;
    private AudioFocusRequest focus;
    private PowerManager.WakeLock wake;
    private int index=0,generation=0;
    private boolean resumeOnFocus=false,foreground=false,statusPending=false;
    private final BroadcastReceiver unplugged=new BroadcastReceiver(){@Override public void onReceive(Context c,Intent i){pause();}};

    static void play(Context context,List<Track> tracks,int index){
        // Large libraries exceed the Binder transaction limit as an Intent extra; hand the queue over in memory.
        synchronized(PlaybackService.class){pending=new ArrayList<>(tracks);}
        Intent i=new Intent(context,PlaybackService.class).setAction("queue").putExtra("index",index);
        context.startForegroundService(i);
    }
    static void command(Context context,String action){
        if(active!=null)context.startService(new Intent(context,PlaybackService.class).setAction(action));
    }
    static List<Track> queue(){return active==null?new ArrayList<>():new ArrayList<>(active.queue);}
    static void seek(long value){if(active!=null)active.main.post(()->active.seekTo(value));}
    @Override public void onCreate(){
        super.onCreate();active=this;
        audio=(AudioManager)getSystemService(AUDIO_SERVICE);
        AudioAttributes attributes=new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
        focus=new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attributes).setOnAudioFocusChangeListener(change->{
            if(change==AudioManager.AUDIOFOCUS_LOSS){resumeOnFocus=false;pause();}
            else if(change==AudioManager.AUDIOFOCUS_LOSS_TRANSIENT){boolean resume=playing||loading;pause();resumeOnFocus=resume;}
            else if(change==AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK){if(media!=null)media.setVolume(0.2f,0.2f);NativeBridge.INSTANCE.duck(true);}
            else if(change==AudioManager.AUDIOFOCUS_GAIN){if(media!=null)media.setVolume(1,1);NativeBridge.INSTANCE.duck(false);if(resumeOnFocus){resumeOnFocus=false;resume();}}
        },main).build();
        wake=((PowerManager)getSystemService(POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"sonora:playback");wake.setReferenceCounted(false);
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel("playback",getString(R.string.notification_channel),NotificationManager.IMPORTANCE_LOW));
        session=new MediaSession(this,"Sonora");
        session.setCallback(new MediaSession.Callback(){
            @Override public void onPlay(){resume();}
            @Override public void onPause(){pause();}
            @Override public void onSkipToNext(){skip(1);}
            @Override public void onSkipToPrevious(){skip(-1);}
            @Override public void onSeekTo(long p){seekTo(p);}
            @Override public void onStop(){stopSelf();}
        },main);session.setActive(true);
        if(Build.VERSION.SDK_INT>=33)registerReceiver(unplugged,new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(unplugged,new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
        main.post(tick);
    }
    @Override public int onStartCommand(Intent intent,int flags,int id){
        if(intent==null){stopSelf();return START_NOT_STICKY;}
        String action=intent.getAction();
        if("queue".equals(action)){
            try{
                List<Track> handed;synchronized(PlaybackService.class){handed=pending;pending=null;}
                if(handed==null){stopSelf();return START_NOT_STICKY;}queue.clear();queue.addAll(handed);
                if(queue.isEmpty()){stopSelf();return START_NOT_STICKY;}
                index=Math.max(0,Math.min(intent.getIntExtra("index",0),queue.size()-1));
                current=queue.get(index);ensureForeground();playCurrent();
            }catch(Exception e){fail("queue_invalid");stopSelf();}
        }else if("toggle".equals(action)){if(playing||loading)pause();else resume();}
        else if("pause".equals(action))pause();
        else if("next".equals(action))skip(1);
        else if("previous".equals(action))skip(-1);
        else if("shuffle".equals(action)){shuffle=!shuffle;publish(0);}
        else if("repeat".equals(action)){repeat=(repeat+1)%3;publish(0);}
        else if("stop".equals(action))stopSelf();
        else if(action!=null&&action.startsWith("widget_"))widget(intent);
        return START_NOT_STICKY;
    }
    /** Buttons on the home screen widget; with nothing loaded they start the songs played last. */
    private void widget(Intent intent){
        ensureForeground();
        String action=intent.getAction();
        List<Track> start=null;int at=0;
        if("widget_recent".equals(action)){
            start=new ArrayList<>();at=intent.getIntExtra("index",0);
            try{JSONArray a=new JSONArray(intent.getStringExtra("tracks"));for(int i=0;i<a.length();i++)start.add(Track.from(a.getJSONObject(i)));}catch(Exception ignored){}
        }else if(current==null)start=new Library(this).history("all");
        if(start!=null){
            if(start.isEmpty()){stopSelf();return;}
            queue.clear();queue.addAll(start);index=Math.max(0,Math.min(at,queue.size()-1));current=queue.get(index);playCurrent();return;
        }
        if("widget_toggle".equals(action)){if(playing||loading)pause();else resume();}
        else if("widget_next".equals(action))skip(1);
        else if("widget_previous".equals(action))skip(-1);
        if(!playing&&!loading&&foreground){stopForeground(STOP_FOREGROUND_DETACH);foreground=false;}
    }
    private void ensureForeground(){startForeground(NOTIFICATION,notification());foreground=true;}
    private void releaseMedia(){if(media!=null){media.release();media=null;}}
    private void playCurrent(){
        if(queue.isEmpty())return;
        int token=++generation;
        releaseMedia();
        current=queue.get(index);position=0;duration=current.duration;playing=false;loading=true;
        video("close");
        stopNative();
        ensureForeground();
        new Library(this).record(current);
        if(current.source.equals("youtube")){
            releaseWake();audio.abandonAudioFocusRequest(focus);updateMetadata();loading=false;video("load");publish(0);return;
        }
        if(current.source.equals("spotify")){
            // The Spotify app takes audio focus itself; holding it here would pause the app.
            audio.abandonAudioFocusRequest(focus);acquireWake();updateMetadata();publish(0);
            connectPlay(current.id,current.title,token,0);
        }else{
            if(audio.requestAudioFocus(focus)!=AudioManager.AUDIOFOCUS_REQUEST_GRANTED){fail("audio_focus");return;}
            acquireWake();updateMetadata();publish(0);
            try{
                MediaPlayer created=new MediaPlayer();media=created;
                created.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
                created.setWakeMode(this,PowerManager.PARTIAL_WAKE_LOCK);
                created.setDataSource(this,Uri.parse(current.id));
                created.setOnPreparedListener(p->{if(token!=generation)return;duration=p.getDuration();loading=false;p.start();playing=true;updateMetadata();publish(0);});
                created.setOnCompletionListener(p->{if(token==generation)ended();});
                created.setOnErrorListener((p,what,extra)->{if(token==generation)fail("media_error:"+what+"/"+extra);return true;});
                created.prepareAsync();
            }catch(Exception e){fail("media_open");}
        }
        main.postDelayed(()->{if(token==generation&&loading)fail("load_timeout");},45000);
    }
    /** Asks the Spotify app to play; an app gone to sleep is woken in the background and asked again while it starts up. */
    private void connectPlay(String id,String title,int token,int attempt){
        nativeWorker.execute(()->{
            try{NativeBridge.INSTANCE.call("connect_play",spotify().put("id",id).put("title",title));}
            catch(Exception e){String code=SyncDiagnostics.code(e);main.post(()->{
                if(token!=generation)return;
                boolean retry=attempt==0?code.endsWith("spotify_app_offline")&&wakeSpotify():attempt<5;
                if(retry){main.postDelayed(()->{if(token==generation)connectPlay(id,title,token,attempt+1);},attempt==0?5000:3000);return;}
                fail("spotify_play:"+code);
            });}
        });
    }
    /** A pause key starts the Spotify app's player service without sound, which brings it back onto Spotify Connect. */
    private boolean wakeSpotify(){
        try{getPackageManager().getPackageInfo("com.spotify.music",0);}catch(Exception e){return false;}
        for(int act:new int[]{android.view.KeyEvent.ACTION_DOWN,android.view.KeyEvent.ACTION_UP})
            sendBroadcast(new Intent(Intent.ACTION_MEDIA_BUTTON).setPackage("com.spotify.music").addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES).putExtra(Intent.EXTRA_KEY_EVENT,new android.view.KeyEvent(act,android.view.KeyEvent.KEYCODE_MEDIA_PAUSE)));
        return true;
    }
    private void acquireWake(){if(!wake.isHeld())wake.acquire(10*60*1000L);}
    private void releaseWake(){if(wake.isHeld())wake.release();}
    private void ended(){
        if(repeat==2){playCurrent();return;}
        if(index+1<queue.size()||shuffle||repeat==1){skip(1);return;}
        playing=false;loading=false;position=duration;releaseWake();audio.abandonAudioFocusRequest(focus);publish(0);
        stopForeground(STOP_FOREGROUND_DETACH);foreground=false;
    }
    private void skip(int direction){
        if(queue.isEmpty())return;
        if(direction<0&&position>3000){seekTo(0);return;}
        if(shuffle&&queue.size()>1){int next=new Random().nextInt(queue.size()-1);index=next>=index?next+1:next;}
        else index=(index+direction+queue.size())%queue.size();
        playCurrent();
    }
    private void pause(){
        resumeOnFocus=false;
        if(current!=null&&current.source.equals("youtube")){video("pause");playing=false;loading=false;releaseWake();publish(0);return;}
        if(loading){generation++;releaseMedia();}
        if(media!=null)try{media.pause();}catch(IllegalStateException ignored){}
        if(current!=null&&current.source.equals("spotify"))nativeWorker.execute(()->{try{NativeBridge.INSTANCE.call("connect_pause");}catch(Exception ignored){}});
        playing=false;loading=false;releaseWake();audio.abandonAudioFocusRequest(focus);publish(0);
        if(foreground){stopForeground(STOP_FOREGROUND_DETACH);foreground=false;}
    }
    private void resume(){
        if(current==null)return;
        if(current.source.equals("youtube")){video("resume");return;}
        ensureForeground();
        if(current.source.equals("spotify")){
            acquireWake();
            // A song the app no longer holds starts again where it was.
            if(position<=0)playCurrent();else{spotify("connect_resume",0);loading=true;}
            publish(0);return;
        }
        if(audio.requestAudioFocus(focus)!=AudioManager.AUDIOFOCUS_REQUEST_GRANTED){fail("audio_focus");return;}
        acquireWake();
        if(media!=null){try{if(position>=duration)media.seekTo(0);media.start();playing=true;}catch(IllegalStateException e){playCurrent();}}
        else playCurrent();
        publish(0);
    }
    private void seekTo(long value){
        if(current==null||loading)return;
        long p=Math.max(0,value);
        if(duration>0)p=Math.min(duration,p);position=p;
        if(current.source.equals("youtube")){video("seek");publish(0);return;}
        if(current.source.equals("spotify"))spotify("connect_seek",p);
        else if(media!=null)try{media.seekTo(p,MediaPlayer.SEEK_CLOSEST);}catch(IllegalStateException ignored){}
        publish(0);
    }
    private void fail(String reason){
        SyncDiagnostics.record(this,"playback",current==null?"none":current.source,reason,-1,"play");
        generation++;playing=false;loading=false;releaseMedia();releaseWake();audio.abandonAudioFocusRequest(focus);
        video("close");
        stopNative();
        publish(reason.endsWith("spotify_app_offline")?R.string.spotify_open_app:R.string.playback_error);
        if(foreground){stopForeground(STOP_FOREGROUND_DETACH);foreground=false;}
    }
    private final Runnable tick=new Runnable(){@Override public void run(){
        if((playing||loading)&&current!=null&&!current.source.equals("youtube"))acquireWake();
        if(media!=null&&playing)try{position=media.getCurrentPosition();}catch(IllegalStateException ignored){}
        if(current!=null&&current.source.equals("spotify")&&(playing||loading)&&!statusPending){
            statusPending=true;int token=generation;
            nativeWorker.execute(()->{
                try{JSONObject state=NativeBridge.INSTANCE.call("connect_status");main.post(()->{
                    statusPending=false;if(token!=generation)return;
                    if(state.optBoolean("failed")){fail("spotify_connect_lost");return;}
                    if(state.optBoolean("ended")){ended();return;}
                    boolean now=state.optBoolean("playing");position=state.optLong("position");
                    long length=state.optLong("duration");if(length>0&&length!=duration){duration=length;updateMetadata();}
                    String title=state.optString("title");if(!title.isEmpty()&&!title.equals(current.title)){
                        current=new Track(current.id,title,state.optString("artist"),current.album,"spotify",duration,state.optString("artwork"));
                        queue.set(index,current);updateMetadata();
                    }
                    boolean changed=playing!=now;playing=now;if(now)loading=false;if(changed)publish(0);
                });}catch(Exception e){String code=SyncDiagnostics.code(e);main.post(()->{statusPending=false;if(token==generation)fail("spotify_status:"+code);});}
            });
        }
        updateSession();sendBroadcast(new Intent(UPDATE).setPackage(getPackageName()));SonoraWidget.update(PlaybackService.this);main.postDelayed(this,500);
    }};
    private void updateMetadata(){
        if(current==null)return;
        session.setMetadata(new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE,current.title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST,current.artist).putString(MediaMetadata.METADATA_KEY_ALBUM,current.album)
            .putLong(MediaMetadata.METADATA_KEY_DURATION,duration).build());
    }
    private void updateSession(){
        long actions=PlaybackState.ACTION_PLAY|PlaybackState.ACTION_PAUSE|PlaybackState.ACTION_PLAY_PAUSE|PlaybackState.ACTION_SKIP_TO_NEXT|PlaybackState.ACTION_SKIP_TO_PREVIOUS|PlaybackState.ACTION_SEEK_TO|PlaybackState.ACTION_STOP;
        session.setPlaybackState(new PlaybackState.Builder().setActions(actions).setState(loading?PlaybackState.STATE_BUFFERING:playing?PlaybackState.STATE_PLAYING:PlaybackState.STATE_PAUSED,position,playing?1:0).build());
    }
    private void publish(int error){
        updateSession();getSystemService(NotificationManager.class).notify(NOTIFICATION,notification());
        sendBroadcast(new Intent(UPDATE).setPackage(getPackageName()).putExtra("error",error));SonoraWidget.update(this);
    }
    private PendingIntent action(String name,int code){return PendingIntent.getService(this,code,new Intent(this,PlaybackService.class).setAction(name),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);}
    private Notification notification(){
        PendingIntent content=PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this,"playback").setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(current==null?getString(R.string.app_name):current.title).setContentText(current==null?"":current.artist)
            .setContentIntent(content).setOnlyAlertOnce(true).setVisibility(Notification.VISIBILITY_PUBLIC).setOngoing(playing||loading)
            .setDeleteIntent(action("stop",5))
            .addAction(new Notification.Action.Builder(android.R.drawable.ic_media_previous,getString(R.string.previous),action("previous",1)).build())
            .addAction(new Notification.Action.Builder(playing||loading?android.R.drawable.ic_media_pause:android.R.drawable.ic_media_play,getString(playing||loading?R.string.pause:R.string.play),action("toggle",2)).build())
            .addAction(new Notification.Action.Builder(android.R.drawable.ic_media_next,getString(R.string.next),action("next",3)).build())
            .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()).setShowActionsInCompactView(0,1,2)).build();
    }
    @Override public void onDestroy(){
        video("close");generation++;main.removeCallbacksAndMessages(null);releaseMedia();
        nativeWorker.execute(()->{try{NativeBridge.INSTANCE.call("stop");}catch(Exception ignored){}try{NativeBridge.INSTANCE.call("connect_stop");}catch(Exception ignored){}NativeBridge.INSTANCE.releaseAudio();});nativeWorker.shutdown();
        releaseWake();audio.abandonAudioFocusRequest(focus);unregisterReceiver(unplugged);session.setActive(false);session.release();
        playing=false;loading=false;active=null;current=null;position=0;duration=0;stopForeground(STOP_FOREGROUND_REMOVE);
        sendBroadcast(new Intent(UPDATE).setPackage(getPackageName()));SonoraWidget.refresh(this);super.onDestroy();
    }
    @Override public IBinder onBind(Intent intent){return null;}
}
