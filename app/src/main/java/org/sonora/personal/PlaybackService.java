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
    /** The YouTube player page; the service owns it, so YouTube songs play with no Sonora window open. */
    private YouTubePlayer player;
    /** The player page for Sonora's window to show while a YouTube song plays, or null. */
    static android.view.View playerView(){PlaybackService service=active;return service==null||service.player==null||!service.player.showing()?null:service.player.view();}
    /** Sonora's window tells the page whether it is on screen. */
    static void playerAway(boolean away){PlaybackService service=active;if(service!=null&&service.player!=null)service.player.away(away);}
    /** Sonora's window tells the page whether its picture is on screen. */
    static void playerSeen(boolean seen){PlaybackService service=active;if(service!=null&&service.player!=null)service.player.seen(seen);}
    static void videoState(int generation,int state,long position,long duration){
        PlaybackService service=active;if(service==null||generation!=service.generation||current==null||!service.pagePlays)return;
        if(service.parked>=0)return; // A stopped video reports its start, not the place Sonora keeps.
        if(state==0){android.util.Log.i("Sonora","ended youtube "+current.id);service.ended();return;}
        // A video YouTube will not play here is passed over, as long as songs after it still play.
        if(state==-2){android.util.Log.w("Sonora","unplayable "+service.unplayable);if(service.unplayable++<3&&service.queue.size()>1){service.index=service.upcoming();service.playCurrent();}else service.fail("youtube_embed");return;}
        if(state<0)return; // YouTube's -1 is a normal unstarted state, not a playback error.
        if(state==1){service.unplayable=0;if(service.seekOnStart>0){position=service.seekOnStart;service.seekOnStart=0;PlaybackService.position=position;service.video("seek");}}
        PlaybackService.position=Math.max(0,position);PlaybackService.duration=Math.max(0,duration);
        playing=state==1;loading=state==3;service.updateMetadata();service.publish(0);
    }
    /** The YouTube page's process was killed, by the system for memory or with Sonora's task swiped away; it is often
     *  noticed only when Sonora next asks the page to play. A song meant to play starts again on a new page from
     *  where it was, and a paused one waits there to be resumed. */
    private long goneAt;
    static void videoGone(int generation,boolean wanted){
        PlaybackService service=active;if(service==null||generation!=service.generation||current==null||!service.pagePlays)return;
        if(service.parked>=0)return; // A parked song already starts on a fresh page when resumed.
        long at=Math.max(0,service.seekOnStart>0?service.seekOnStart:position),now=SystemClock.elapsedRealtime();
        // A page that dies again at once is not made a third time in a row.
        boolean again=now-service.goneAt<10000;service.goneAt=now;
        if((wanted||playing||loading)&&!again){service.startAt=at;service.playCurrent();}
        else{playing=false;loading=false;service.parked=at;service.publish(0);}
    }
    /** Another app's sound paused the YouTube song: Sonora waits for it to end, then goes on. */
    static void videoInterrupted(int generation){
        PlaybackService service=active;if(service==null||generation!=service.generation||current==null||!service.pagePlays)return;
        playing=false;loading=false;service.savePlace();service.park();service.interrupted();service.publish(0);
    }
    static void enqueue(Context context,Track track){
        if(active==null){play(context,java.util.Collections.singletonList(track),0);return;}
        active.queue.add(track);active.publish(0);
    }
    private void video(String action){if(player!=null)player.video(action,current,generation,position);}
    private void video(String action,long fade){if(player!=null)player.video(action,current,generation,fade);}
    /** Songs overlap this long when one side of the change is YouTube, as the Spotify account's own crossfade does. */
    private static final long FADE=6000;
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
    private boolean resumeOnFocus=false,foreground=false,statusPending=false,queuePending=false;
    private int upcoming=-1,queuedNext=-1,unplayable=0;
    /** Songs played before this one, latest first, so previous goes back the way playback came, shuffled or not. */
    private final java.util.ArrayDeque<Integer> back=new java.util.ArrayDeque<>();
    /** Where the next song played starts: a song taken up again where it was left. */
    private long startAt;private long savedAt;private long seekOnStart;
    private void remember(){back.push(index);while(back.size()>200)back.removeLast();}
    /** The song played before this one; with none, the one before it in the list, or this one again when shuffled. */
    private int previous(){
        while(!back.isEmpty()){int i=back.pop();if(i>=0&&i<queue.size()&&i!=index)return i;}
        return shuffle?index:(index-1+queue.size())%queue.size();
    }
    /** The song playing and how far it got, so play after Sonora was closed carries on from there. */
    private void savePlace(){
        if(current==null)return;savedAt=SystemClock.elapsedRealtime();
        getSharedPreferences("playback",0).edit().putString("key",current.key()).putLong("position",position).apply();
    }
    private long readyChecked;private boolean readyPending;
    private final BroadcastReceiver unplugged=new BroadcastReceiver(){@Override public void onReceive(Context c,Intent i){pause();}};

    static void play(Context context,List<Track> tracks,int index){
        // Large libraries exceed the Binder transaction limit as an Intent extra; hand the queue over in memory.
        synchronized(PlaybackService.class){pending=new ArrayList<>(tracks);}
        Intent i=new Intent(context,PlaybackService.class).setAction("queue").putExtra("index",index);
        context.startForegroundService(i);
    }
    /** As the desktop plays a song picked on its own: the song, then its provider's station after it, without end. */
    static void radio(Context context,Track seed,List<Track> fallback){
        synchronized(PlaybackService.class){pending=new ArrayList<>(java.util.Collections.singletonList(seed));radioFallback=new ArrayList<>(fallback);}
        context.startForegroundService(new Intent(context,PlaybackService.class).setAction("queue").putExtra("index",0).putExtra("radio",true));
    }
    static void command(Context context,String action){
        if(active!=null)context.startService(new Intent(context,PlaybackService.class).setAction(action));
        // Play with nothing loaded starts the songs played last, as the widget does.
        else if("toggle".equals(action))context.startForegroundService(new Intent(context,PlaybackService.class).setAction("toggle"));
    }
    /** When the sleep timer pauses the song, in elapsed real time, or 0 with no timer set. */
    static long sleepAt;
    private final Runnable sleeper=()->{sleepAt=0;if(playing||loading)pause();publish(0);};
    /** Pauses the song after this many minutes; 0 clears the timer. */
    static void sleep(int minutes){
        PlaybackService service=active;if(service==null)return;
        service.main.post(()->{service.main.removeCallbacks(service.sleeper);sleepAt=minutes>0?SystemClock.elapsedRealtime()+minutes*60000L:0;if(minutes>0)service.main.postDelayed(service.sleeper,minutes*60000L);});
    }
    static List<Track> queue(){return active==null?new ArrayList<>():new ArrayList<>(active.queue);}
    static void seek(long value){if(active!=null)active.main.post(()->active.seekTo(value));}
    @Override public void onCreate(){
        super.onCreate();active=this;SpotifyRemote.listen(this::remoteState);
        audio=(AudioManager)getSystemService(AUDIO_SERVICE);
        AudioAttributes attributes=new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
        focus=new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attributes).setOnAudioFocusChangeListener(change->{
            if(change==AudioManager.AUDIOFOCUS_LOSS){boolean was=playing||loading;resumeOnFocus=false;pause();if(was)interrupted();}
            else if(change==AudioManager.AUDIOFOCUS_LOSS_TRANSIENT){boolean resume=playing||loading;pause();resumeOnFocus=resume;}
            else if(change==AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK){if(media!=null)media.setVolume(0.2f*gain,0.2f*gain);NativeBridge.INSTANCE.duck(true);}
            else if(change==AudioManager.AUDIOFOCUS_GAIN){if(media!=null)media.setVolume(gain,gain);NativeBridge.INSTANCE.duck(false);if(resumeOnFocus){resumeOnFocus=false;resume();}}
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
        // Made at once, so its page has loaded by the time a YouTube song comes.
        player=new YouTubePlayer(this);player.ensure();
        main.post(tick);
    }
    @Override public int onStartCommand(Intent intent,int flags,int id){
        if(intent==null){stopSelf();return START_NOT_STICKY;}
        String action=intent.getAction();
        if("queue".equals(action)){
            try{
                List<Track> handed;synchronized(PlaybackService.class){handed=pending;pending=null;}
                if(handed==null){stopSelf();return START_NOT_STICKY;}queue.clear();queue.addAll(handed);back.clear();
                if(queue.isEmpty()){stopSelf();return START_NOT_STICKY;}
                index=Math.max(0,Math.min(intent.getIntExtra("index",0),queue.size()-1));
                List<Track> fallback;synchronized(PlaybackService.class){fallback=radioFallback;radioFallback=null;}
                endRadio();radioSeed=queue.get(0);
                current=queue.get(index);ensureForeground();playCurrent();
                if(atEnd())extendRadio(fallback,null);
            }catch(Exception e){fail("queue_invalid");stopSelf();}
        }else if("toggle".equals(action)){if(current==null||queue.isEmpty())widget(intent);else if(playing||loading)pause();else resume();}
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
        // Shuffle and repeat only change how the queue goes on; they start nothing.
        if("widget_shuffle".equals(action)||"widget_repeat".equals(action)){
            if("widget_shuffle".equals(action)){shuffle=!shuffle;upcoming=-1;}else repeat=(repeat+1)%3;
            publish(0);SonoraWidget.refresh(this);
            if(!playing&&!loading){stopForeground(STOP_FOREGROUND_DETACH);foreground=false;if(current==null)stopSelf();}
            return;
        }
        // A pause shortcut never starts anything.
        if("widget_pause".equals(action)){
            if(playing||loading)pause();
            if(!playing&&!loading){stopForeground(STOP_FOREGROUND_DETACH);foreground=false;if(current==null)stopSelf();}
            return;
        }
        List<Track> start=null;int at=0;
        if("widget_recent".equals(action)){
            start=new ArrayList<>();at=intent.getIntExtra("index",0);
            try{JSONArray a=new JSONArray(intent.getStringExtra("tracks"));for(int i=0;i<a.length();i++)start.add(Track.from(a.getJSONObject(i)));}catch(Exception ignored){}
        }else if(current==null||queue.isEmpty()){start=new Library(this).history("all");if(start.isEmpty())start=new Library(this).all();}
        if(start!=null){
            if(start.isEmpty()){stopSelf();return;}
            endRadio();queue.clear();queue.addAll(start);back.clear();index=Math.max(0,Math.min(at,queue.size()-1));current=queue.get(index);
            // Play with nothing loaded takes up the last song where it was left.
            if(!"widget_recent".equals(action)){var place=getSharedPreferences("playback",0);long at2=place.getLong("position",0);
                if(current.key().equals(place.getString("key",""))&&at2>5000&&(current.duration<=0||at2<current.duration-5000))startAt=at2;}
            playCurrent();return;
        }
        if("widget_toggle".equals(action)){if(playing||loading)pause();else resume();}
        else if("widget_play".equals(action)){if(!playing&&!loading)resume();}
        else if("widget_next".equals(action))skip(1);
        else if("widget_previous".equals(action))skip(-1);
        if(!playing&&!loading&&foreground){stopForeground(STOP_FOREGROUND_DETACH);foreground=false;}
    }
    private void ensureForeground(){startForeground(NOTIFICATION,notification());foreground=true;}
    private void releaseMedia(){if(media!=null){media.release();media=null;}if(song!=null){song.close();song=null;}gain=1;}
    // ---- A YouTube song as sound only ---------------------------------------------------------------
    /** Whether the YouTube song now playing plays in the player page, for its picture; else its audio stream plays
     *  by itself, as the desktop plays it. */
    private boolean pagePlays;
    /** A song whose audio stream could not be played, which the player page plays instead. */
    private String pageFor;
    private YouTubeAudio.Song song;
    /** How far the song is turned down to the level every song plays at. */
    private float gain=1;
    private boolean videoWanted(){return getSharedPreferences("view",0).getBoolean("show_video",true);}
    /** The picture was turned on or off: the YouTube song goes on where it is, in the page or as sound only. */
    static void videoMode(){
        PlaybackService service=active;if(service==null||current==null||!current.source.equals("youtube")||service.skipping)return;
        service.pageFor=null;
        if(service.pagePlays==service.videoWanted())return;
        if(playing||loading){service.startAt=Math.max(0,service.seekOnStart>0?service.seekOnStart:position);service.playCurrent();}
        else if(service.pagePlays)service.park(); // Resumed, it starts in the other way from where it stopped.
        else service.releaseMedia();
    }
    /** Plays the audio stream of the YouTube song from the given place. */
    private void playAudio(int token,long from){
        String id=current.id;long began=SystemClock.elapsedRealtime();
        Thread opener=new Thread(()->{
            YouTubeAudio.Song opened;
            try{opened=YouTubeAudio.open(this,id);}
            catch(Exception e){String code=SyncDiagnostics.code(e);main.post(()->{if(token==generation)audioFailed("open:"+code+" "+e.getMessage(),from);});return;}
            main.post(()->{
                if(token!=generation){opened.close();return;}
                android.util.Log.i("Sonora","youtube audio named after "+(SystemClock.elapsedRealtime()-began)+"ms");
                try{
                    MediaPlayer created=new MediaPlayer();media=created;song=opened;gain=opened.gain;
                    created.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
                    created.setWakeMode(this,PowerManager.PARTIAL_WAKE_LOCK);
                    if(opened.file!=null)created.setDataSource(opened.file.getPath());else created.setDataSource(opened.stream);
                    created.setVolume(gain,gain);
                    created.setOnPreparedListener(p->{
                        if(token!=generation)return;
                        duration=p.getDuration();if(from>0&&from<duration-1000)p.seekTo(from,MediaPlayer.SEEK_CLOSEST);
                        loading=false;p.start();playing=true;unplayable=0;
                        android.util.Log.i("Sonora","youtube audio sounding after "+(SystemClock.elapsedRealtime()-began)+"ms, gain "+gain);
                        updateMetadata();publish(0);
                    });
                    created.setOnCompletionListener(p->{if(token==generation){android.util.Log.i("Sonora","ended youtube audio "+id);ended();}});
                    created.setOnErrorListener((p,what,extra)->{if(token==generation)audioFailed("player:"+what+"/"+extra,Math.max(0,position));return true;});
                    created.prepareAsync();
                }catch(Exception e){audioFailed("media_open "+e,from);}
            });
        },"youtube-open");
        opener.setDaemon(true);opener.start();
    }
    /** The audio stream did not play: the song plays in the player page from the same place, as it did before. */
    private void audioFailed(String reason,long from){
        android.util.Log.w("Sonora","youtube audio failed ("+reason+"), the page plays it");
        SyncDiagnostics.record(this,"playback","youtube","audio_stream",-1,"play");
        pageFor=current.key();startAt=from;playCurrent();
    }
    private void playCurrent(){
        main.removeCallbacks(settle);main.removeCallbacks(parkLater);parked=-1;skipping=false;
        if(queue.isEmpty())return;
        int token=++generation;
        android.util.Log.i("Sonora","play "+index+"/"+queue.size()+" "+queue.get(index).key()+" "+queue.get(index).title);
        releaseMedia();
        current=queue.get(index);position=0;duration=current.duration;playing=false;loading=true;upcoming=-1;queuedNext=-1;viaRemote=false;remoteAsking=false;readyChecked=SystemClock.elapsedRealtime()-READY_EVERY+5000;
        long from=startAt;startAt=0;seekOnStart=from;
        boolean youtube=current.source.equals("youtube");
        pagePlays=youtube&&(videoWanted()||current.key().equals(pageFor));
        // A YouTube song after another plays in the same player.
        if(!pagePlays)video("close");
        stopNative();
        ensureForeground();
        new Library(this).record(current);
        if(pagePlays){
            releaseWake();audio.abandonAudioFocusRequest(focus);updateMetadata();loading=false;video("load");publish(0);return;
        }
        if(current.source.equals("spotify")){
            // The Spotify app takes audio focus itself; holding it here would pause the app.
            audio.abandonAudioFocusRequest(focus);acquireWake();updateMetadata();publish(0);
            seekOnStart=0;position=from;asked=SystemClock.elapsedRealtime();playSpotify(current.id,current.title,token,from);
        }else{
            if(audio.requestAudioFocus(focus)!=AudioManager.AUDIOFOCUS_REQUEST_GRANTED){fail("audio_focus");return;}
            acquireWake();updateMetadata();publish(0);
            if(youtube){seekOnStart=0;position=from;playAudio(token,from);}
            else try{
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
    // ---- Spotify's App Remote ----------------------------------------------------------------------
    /** Whether the Spotify song plays through the App Remote, which then reports its state; else through Connect. */
    private boolean viaRemote,remoteSeen,remoteAsking;private String remoteUri="";private long remotePosition,remoteAt;
    /** Plays through Spotify's own App Remote when the app lets Sonora connect, and over Spotify Connect otherwise. */
    private void playSpotify(String id,String title,int token,long at){
        viaRemote=false;remoteSeen=false;remoteAsking=true;
        SpotifyRemote.connect(this,false,ok->main.post(()->{
            if(token!=generation)return;
            if(!ok){remoteAsking=false;connectPlay(id,title,token,0,at);return;}
            SpotifyRemote.play(id,at,took->{
                if(token!=generation)return;
                remoteAsking=false;
                if(!took){connectPlay(id,title,token,0,at);return;}
                viaRemote=true;sent=token;remoteUri=id;
                android.util.Log.i("Sonora","spotify remote accepted after "+(SystemClock.elapsedRealtime()-asked)+"ms");
            });
        }));
    }
    /** What the Spotify app says it plays, as it changes. */
    private void remoteState(SpotifyRemote.State s){
        if(!viaRemote||current==null||!current.source.equals("spotify")||skipping)return;
        // A song Spotify relinked to another id is still ours: it is known by its title until it first plays.
        boolean mine=s.uri.equals(remoteUri)||(!remoteSeen&&!s.title.isEmpty()&&s.title.equalsIgnoreCase(current.title));
        if(!mine){
            if(!remoteSeen)return; // The app still shows the song before ours.
            if(queuedNext>=0&&queuedNext<queue.size()&&s.uri.equals(queue.get(queuedNext).id)){advanced();remoteUri=s.uri;remoteSeen=true;remotePosition=s.position;remoteAt=SystemClock.elapsedRealtime();return;}
            android.util.Log.i("Sonora","ended spotify, the app moved on");ended();return;
        }
        remoteUri=s.uri;remoteSeen=true;
        boolean now=!s.paused;
        if(now&&loading)android.util.Log.i("Sonora","spotify sounding after "+(SystemClock.elapsedRealtime()-asked)+"ms");
        position=s.position;remotePosition=s.position;remoteAt=SystemClock.elapsedRealtime();
        if(s.duration>0&&s.duration!=duration){duration=s.duration;updateMetadata();}
        // A song the app stops at its very end, with nothing after it, has ended.
        if(!now&&playing&&duration>0&&s.position>=duration-1500){android.util.Log.i("Sonora","ended spotify at its end");ended();return;}
        // The Spotify app stops for another app's sound by itself; Sonora takes the song up again after it.
        if(playing&&!now&&!loading&&audio.isMusicActive()){playing=false;savePlace();interrupted();}
        boolean changed=playing!=now;playing=now;if(now)loading=false;if(changed)publish(0);
    }
    /** Asks the Spotify app to play; an app gone to sleep is woken in the background and asked again while it starts up. */
    private void connectPlay(String id,String title,int token,int attempt,long at){
        asking=true;
        nativeWorker.execute(()->{
            try{NativeBridge.INSTANCE.call("connect_play",spotify().put("id",id).put("title",title).put("position",at));main.post(()->{asking=false;sent=token;android.util.Log.i("Sonora","spotify accepted after "+(SystemClock.elapsedRealtime()-asked)+"ms, attempt "+attempt);});}
            catch(Exception e){String code=SyncDiagnostics.code(e);main.post(()->{
                asking=false;
                if(token!=generation)return;
                boolean offline=code.endsWith("spotify_app_offline");
                // A stopped app is started with a play key (a pause key alone starts its process, not its player), and a
                // pause right after keeps its own song from sounding; this is done once, before Sonora asks it to play,
                // so the app's own song is never taken for ours. Later the silent pause key is enough to nudge it.
                if(attempt%5==4&&offline)wakeSpotify(android.view.KeyEvent.KEYCODE_MEDIA_PAUSE);
                // Asked again often, so the song starts as soon as the woken app is back on Spotify Connect;
                // an app the phone closed can take half a minute to start again.
                boolean retry=attempt==0?offline&&startSpotify(token):attempt<20;
                if(retry){main.postDelayed(()->{if(token==generation)connectPlay(id,title,token,attempt+1,at);},attempt==0?2000:1500);return;}
                fail("spotify_play:"+code);
            });}
        });
    }
    /**
     * Starts a stopped Spotify app's player: a play key, then pause keys while its own song may be getting going.
     * No pause is sent once Sonora's own play is on its way or done, so it never stops our song.
     */
    private boolean startSpotify(int token){
        if(!wakeSpotify(android.view.KeyEvent.KEYCODE_MEDIA_PLAY))return false;
        for(long delay:WAKE_PAUSES)main.postDelayed(()->{if(token==generation&&!asking&&sent!=token)wakeSpotify(android.view.KeyEvent.KEYCODE_MEDIA_PAUSE);},delay);
        return true;
    }
    private static final long[] WAKE_PAUSES={500,1500,3000};
    /** A play request is with Spotify now; the generation whose play Spotify accepted. */
    private boolean asking;private int sent=-1;private long asked;
    private boolean wakeSpotify(int key){
        try{getPackageManager().getPackageInfo("com.spotify.music",0);}catch(Exception e){return false;}
        for(int act:new int[]{android.view.KeyEvent.ACTION_DOWN,android.view.KeyEvent.ACTION_UP})
            sendBroadcast(new Intent(Intent.ACTION_MEDIA_BUTTON).setPackage("com.spotify.music").addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES).putExtra(Intent.EXTRA_KEY_EVENT,new android.view.KeyEvent(act,key)));
        return true;
    }
    private void acquireWake(){if(!wake.isHeld())wake.acquire(10*60*1000L);}
    private void releaseWake(){if(wake.isHeld())wake.release();}
    private void ended(){
        if(repeat==2){playCurrent();return;}
        if(!atEnd()){remember();index=upcoming();playCurrent();return;}
        // The queue is played through: only now do similar songs join it, and the music goes on with them.
        if(takeStaged()){remember();index=upcoming();playCurrent();return;}
        if(radioSeed!=null&&radioFails<3){extendRadio(null,()->{if(takeStaged()){remember();index=upcoming();playCurrent();}else finish();});return;}
        finish();
    }
    private void finish(){
        playing=false;loading=false;position=duration;releaseWake();audio.abandonAudioFocusRequest(focus);publish(0);
        stopForeground(STOP_FOREGROUND_DETACH);foreground=false;
    }
    /**
     * A press of next or previous shows the new song at once and silences the old one, but starts the song only
     * when the presses stop, so a run of presses sends no play for the songs passed over.
     */
    private static final long SKIP_SETTLE=600;
    private boolean skipping;
    private final Runnable settle=this::playCurrent;
    private void skip(int direction){android.util.Log.i("Sonora","skip "+direction);
        if(queue.isEmpty())return;
        if(direction<0&&position>3000&&!skipping){seekTo(0);return;}
        if(!skipping)silence();
        skipping=true;generation++;
        // Next on the queue's last song goes on to the similar songs found for it, as the song's end does.
        if(direction>0&&atEnd())takeStaged();
        if(direction>0){remember();index=upcoming();}else index=previous();
        current=queue.get(index);position=0;duration=current.duration;playing=false;loading=true;
        updateMetadata();publish(0);
        main.removeCallbacks(settle);main.postDelayed(settle,SKIP_SETTLE);
    }
    /** Stops what plays now, at once: a Spotify song is paused in the app directly, not over the network. */
    private void silence(){
        if(current==null)return;
        if(current.source.equals("spotify")&&(playing||loading)){wakeSpotify(android.view.KeyEvent.KEYCODE_MEDIA_PAUSE);stopNative();}
        else if(pagePlays)video("pause");
        else if(media!=null)try{media.pause();}catch(IllegalStateException ignored){}
    }
    /** The song after this one, chosen once, so a shuffle names the same song wherever it asks. */
    private int upcoming(){
        if(upcoming<0||upcoming>=queue.size()||upcoming==index)upcoming=step(1);
        return upcoming;
    }
    // ---- Station ---------------------------------------------------------------------------------
    private static List<Track> radioFallback;
    private final ExecutorService radioWorker=Executors.newSingleThreadExecutor();
    /** The first song of the queue the user picked. Only the queue's songs play; similar songs are looked up while its
     *  last song plays and kept aside, and join the queue once that song ends or is skipped. */
    private Track radioSeed,radioFrom;
    private final List<Track> radioStaged=new ArrayList<>();
    /** Whether the song playing is the last the queue will play by itself. */
    private boolean atEnd(){return index+1>=queue.size()&&repeat!=1&&(!shuffle||queue.size()<2);}
    /** Moves the similar songs kept aside into the queue; false when there are none. */
    private boolean takeStaged(){
        if(radioStaged.isEmpty())return false;
        queue.addAll(radioStaged);radioStaged.clear();upcoming=-1;publish(0);return true;
    }
    private String radioNext;
    private boolean radioPending;
    private int radioToken,radioFails;
    private Runnable radioAfter;
    private void endRadio(){radioToken++;radioSeed=null;radioFrom=null;radioNext=null;radioPending=false;radioFails=0;radioAfter=null;radioStaged.clear();}
    /**
     * Adds the station's next stretch to the queue: YouTube's own continuation while it has one, otherwise the
     * station of the last song queued, as Spotify's station is served in one piece. Without a station at all the
     * songs the seed was picked among follow it, as before.
     */
    private void extendRadio(List<Track> fallback,Runnable after){
        if(radioPending){if(after!=null)radioAfter=after;return;}
        if(radioSeed==null){if(after!=null)after.run();return;}
        radioPending=true;int token=radioToken;
        Track from=radioNext!=null&&radioFrom!=null?radioFrom:lastStationSong();String continuation=radioNext;
        String spotifyDirectory=new java.io.File(getNoBackupFilesDir(),"spotify").getAbsolutePath(),device=deviceHex();
        radioWorker.execute(()->{
            List<Track> found=new ArrayList<>();String next=null;
            try{
                if(from.source.equals("spotify")){
                    JSONObject r=NativeBridge.INSTANCE.call("spotify_radio",new JSONObject().put("id",from.id).put("directory",spotifyDirectory).put("device_id",device));
                    found=YouTubeAccount.tracks(r.getJSONArray("tracks"));
                }else if(from.source.equals("youtube")){
                    JSONObject data=new JSONObject().put("id",from.id);if(continuation!=null)data.put("continuation",continuation);
                    long session=YouTubeAccount.live;if(session!=0)data.put("session",session);
                    JSONObject r;try{r=NativeBridge.INSTANCE.call("yt_radio",data);}catch(Exception e){if(session==0)throw e;data.remove("session");r=NativeBridge.INSTANCE.call("yt_radio",data);}
                    found=YouTubeAccount.tracks(r.getJSONArray("tracks"));next=r.isNull("continuation")?null:r.optString("continuation",null);
                }
            }catch(Exception e){android.util.Log.w("Sonora","radio "+SyncDiagnostics.code(e));}
            List<Track> got=found;String more=next;
            main.post(()->{
                if(token!=radioToken)return;
                radioPending=false;
                java.util.Set<String> have=new java.util.HashSet<>();for(Track t:queue)have.add(t.key());for(Track t:radioStaged)have.add(t.key());
                int added=0;for(Track t:got)if(have.add(t.key())){radioStaged.add(t);added++;}
                if(added==0&&fallback!=null)for(Track t:fallback)if(have.add(t.key())){radioStaged.add(t);added++;}
                radioFrom=more!=null?from:null;radioNext=more;
                if(added>0)radioFails=0;else radioFails++;
                Runnable waiting=radioAfter;radioAfter=null;
                if(after!=null)after.run();if(waiting!=null)waiting.run();
            });
        });
    }
    /** The last queued song a station can start from. */
    private Track lastStationSong(){
        for(int i=queue.size()-1;i>=0;i--){Track t=queue.get(i);if(t.source.equals("spotify")||t.source.equals("youtube"))return t;}
        return radioSeed;
    }
    /** The Spotify app's device id, as the 40 hex digits Spotify's context resolver expects. */
    private String deviceHex(){
        String id=getSharedPreferences("device",0).getString("id","").replace("-","").toLowerCase(java.util.Locale.ROOT);
        StringBuilder hex=new StringBuilder(id.replaceAll("[^0-9a-f]",""));while(hex.length()<40)hex.append('0');return hex.substring(0,40);
    }
    private int step(int direction){
        if(shuffle&&queue.size()>1){int next=new Random().nextInt(queue.size()-1);return next>=index?next+1:next;}
        return (index+direction+queue.size())%queue.size();
    }
    /**
     * In a Spotify song's last half minute, sets the next Spotify song in the Spotify app's own queue, so
     * the app moves on by itself and crossfades as the account's settings say.
     */
    private void maybeQueue(){
        if(!playing||loading||current==null||!current.source.equals("spotify")||queuedNext>=0||queuePending)return;
        if(repeat==2||queue.size()<2||duration<=0||duration-position>30000||duration-position<FADE+2000)return;
        if(index+1>=queue.size()&&!shuffle&&repeat!=1)return;
        int next=upcoming();Track to=queue.get(next);
        if(!to.source.equals("spotify"))return;
        queuePending=true;int token=generation;
        if(viaRemote){SpotifyRemote.queue(to.id,queued->{queuePending=false;if(token==generation&&queued&&upcoming==next)queuedNext=next;else if(token==generation&&!queued)queuedNext=-2;});return;}
        nativeWorker.execute(()->{
            boolean done;
            try{NativeBridge.INSTANCE.call("connect_next",new JSONObject().put("id",to.id).put("title",to.title));done=true;}
            catch(Exception e){done=false;SyncDiagnostics.record(this,"playback","spotify","connect_next:"+SyncDiagnostics.code(e),-1,"queue");}
            boolean queued=done;
            main.post(()->{queuePending=false;if(token==generation&&queued&&upcoming==next)queuedNext=next;else if(token==generation&&!queued)queuedNext=-2;});
        });
    }
    private static final long READY_EVERY=20000;
    /**
     * While a song from elsewhere plays and the next one is Spotify's, checks now and then that the Spotify app is
     * on Spotify Connect, and wakes it silently if the phone closed it, so the next song starts without a wait.
     */
    private void maybeWake(){
        if(!playing||loading||current==null||current.source.equals("spotify")||readyPending||queue.size()<2)return;
        long now=SystemClock.elapsedRealtime();if(now-readyChecked<READY_EVERY)return;
        if(!queue.get(upcoming()).source.equals("spotify"))return;
        readyChecked=now;readyPending=true;
        nativeWorker.execute(()->{
            boolean online=true;
            try{online=NativeBridge.INSTANCE.call("connect_ready",spotify()).optBoolean("online",true);}catch(Exception ignored){}
            boolean asleep=!online;
            main.post(()->{readyPending=false;if(asleep){wakeSpotify(android.view.KeyEvent.KEYCODE_MEDIA_PAUSE);readyChecked=SystemClock.elapsedRealtime()-READY_EVERY+8000;}});
        });
    }
    /** The Spotify app moved on to the song Sonora set next: follow it without sending a play. */
    private void advanced(){
        remember();index=queuedNext;queuedNext=-1;upcoming=-1;generation++;
        current=queue.get(index);position=0;duration=current.duration;playing=true;loading=false;
        new Library(this).record(current);
        updateMetadata();publish(0);
        // The status pull that started before this change belongs to the old generation; ask again.
        statusPending=false;
    }
    /**
     * In a YouTube song's last seconds, starts the next one so the two overlap: a YouTube song crossfades in
     * Sonora's player, and a Spotify song starts under the YouTube song as it fades out. A Spotify song is not
     * faded into a YouTube one: the YouTube player takes audio focus as it starts, which stops the Spotify app.
     */
    private void maybeFade(){
        if(!playing||loading||current==null||repeat==2||queue.size()<2||player==null)return;
        if(!pagePlays||!videoWanted())return;
        if(duration<FADE*2||duration-position>FADE||duration-position<800)return;
        if(index+1>=queue.size()&&!shuffle&&repeat!=1)return;
        int next=upcoming();Track to=queue.get(next);
        // Only YouTube fades into YouTube. A Spotify song waits for the YouTube song to end: starting the Spotify
        // app takes a few seconds, and fading out over them cut the YouTube song short.
        if(!to.source.equals("youtube"))return;
        remember();
        int token=++generation;index=next;current=to;position=0;duration=to.duration;upcoming=-1;readyChecked=SystemClock.elapsedRealtime()-READY_EVERY+5000;
        new Library(this).record(current);
        playing=true;loading=false;audio.abandonAudioFocusRequest(focus);
        video("crossfade",FADE);
        updateMetadata();publish(0);
    }
    private void pause(){
        resumeOnFocus=false;interruptedAt=0;savePlace();
        if(skipping){main.removeCallbacks(settle);skipping=false;playing=false;loading=false;releaseWake();publish(0);return;}
        if(current!=null&&pagePlays){video("pause");main.removeCallbacks(parkLater);main.postDelayed(parkLater,PARK_AFTER);playing=false;loading=false;releaseWake();publish(0);return;}
        if(loading){generation++;releaseMedia();}
        if(media!=null)try{media.pause();}catch(IllegalStateException ignored){}
        // The pause key reaches the app on this phone even when Spotify refuses the Connect command (a 403 was seen).
        if(current!=null&&current.source.equals("spotify")&&!(viaRemote&&SpotifyRemote.pause()))wakeSpotify(android.view.KeyEvent.KEYCODE_MEDIA_PAUSE);
        if(current!=null&&current.source.equals("spotify"))nativeWorker.execute(()->{try{NativeBridge.INSTANCE.call("connect_pause");}catch(Exception ignored){}});
        playing=false;loading=false;releaseWake();audio.abandonAudioFocusRequest(focus);publish(0);
        if(foreground){stopForeground(STOP_FOREGROUND_DETACH);foreground=false;}
    }
    private void resume(){
        interruptedAt=0;main.removeCallbacks(parkLater);
        if(current==null)return;
        if(skipping){playCurrent();return;}
        if(pagePlays){
            // A stopped video starts again at the place it was stopped.
            if(parked>=0){startAt=parked;parked=-1;playCurrent();}else video("resume");
            return;
        }
        ensureForeground();
        if(current.source.equals("spotify")){
            acquireWake();
            // A song the app no longer holds starts again where it was.
            if(position<=0)playCurrent();
            else if(SpotifyRemote.ready()){
                // The song is played again from its place: the app may have moved on to something else meanwhile.
                int token=generation;loading=true;long at=position;remoteAsking=true;
                SpotifyRemote.play(current.id,at,took->{if(token!=generation)return;remoteAsking=false;if(took){viaRemote=true;remoteSeen=false;remoteUri=current.id;}else{startAt=at;playCurrent();}});
            }
            else{
                // An app that has let our song go (it was closed, or played something else) gets it again from the start.
                int token=generation;loading=true;
                long at=position;
                nativeWorker.execute(()->{try{NativeBridge.INSTANCE.call("connect_resume",spotify());}catch(Exception e){main.post(()->{if(token==generation){startAt=at;playCurrent();}});}});
            }
            publish(0);return;
        }
        if(audio.requestAudioFocus(focus)!=AudioManager.AUDIOFOCUS_REQUEST_GRANTED){fail("audio_focus");return;}
        acquireWake();
        // A YouTube song's sound that was let go starts again where it was.
        boolean again=current.source.equals("youtube")&&position>0&&(duration<=0||position<duration-1000);
        if(media!=null){try{if(position>=duration)media.seekTo(0);media.start();playing=true;}catch(IllegalStateException e){if(again)startAt=position;playCurrent();}}
        else{if(again)startAt=position;playCurrent();}
        publish(0);
    }
    private void seekTo(long value){
        if(current==null||loading)return;
        long p=Math.max(0,value);
        if(duration>0)p=Math.min(duration,p);position=p;
        if(pagePlays){if(parked>=0)parked=p;else video("seek");publish(0);return;}
        if(current.source.equals("spotify")){if(viaRemote&&SpotifyRemote.seek(p)){remotePosition=p;remoteAt=SystemClock.elapsedRealtime();}else spotify("connect_seek",p);}
        else if(media!=null)try{media.seekTo(p,MediaPlayer.SEEK_CLOSEST);}catch(IllegalStateException ignored){}
        publish(0);
    }
    private void fail(String reason){android.util.Log.w("Sonora","fail "+reason);
        SyncDiagnostics.record(this,"playback",current==null?"none":current.source,reason,-1,"play");
        generation++;playing=false;loading=false;releaseMedia();releaseWake();audio.abandonAudioFocusRequest(focus);
        video("close");
        stopNative();
        publish(reason.endsWith("spotify_app_offline")?R.string.spotify_open_app:R.string.playback_error);
        if(foreground){stopForeground(STOP_FOREGROUND_DETACH);foreground=false;}
    }
    private final Runnable tick=new Runnable(){@Override public void run(){
        if((playing||loading)&&current!=null)acquireWake();
        // Similar songs are looked up while the queue's last song plays, so they are ready when it ends.
        if(radioSeed!=null&&!radioPending&&radioFails<3&&radioStaged.isEmpty()&&atEnd()&&(playing||loading))extendRadio(null,null);
        if(media!=null&&playing)try{position=media.getCurrentPosition();}catch(IllegalStateException ignored){}
        long tickNow=SystemClock.elapsedRealtime();
        if((playing||loading)&&tickNow-savedAt>10000)savePlace();
        // Spotify's state is asked every 1.5 s, and every tick only while a song starts or ends.
        boolean statusDue=loading||duration-position<15000||tickNow-statusAsked>=1500;
        if(viaRemote&&playing&&current!=null&&current.source.equals("spotify"))position=Math.min(duration>0?duration:Long.MAX_VALUE,remotePosition+tickNow-remoteAt);
        if(!viaRemote&&!remoteAsking&&current!=null&&current.source.equals("spotify")&&(playing||loading)&&!statusPending&&!skipping&&statusDue){statusAsked=tickNow;
            statusPending=true;int token=generation;
            nativeWorker.execute(()->{
                try{JSONObject state=NativeBridge.INSTANCE.call("connect_status");main.post(()->{
                    statusPending=false;if(token!=generation)return;
                    if(state.optBoolean("failed")){fail("spotify_connect_lost");return;}
                    if(state.optBoolean("advanced")&&queuedNext>=0&&queuedNext<queue.size()){advanced();}
                    else if(state.optBoolean("ended")){android.util.Log.i("Sonora","ended spotify "+state);ended();return;}
                    boolean now=state.optBoolean("playing");if(now&&loading)android.util.Log.i("Sonora","spotify sounding after "+(SystemClock.elapsedRealtime()-asked)+"ms");position=state.optLong("position");
                    long length=state.optLong("duration");if(length>0&&length!=duration){duration=length;updateMetadata();}
                    String title=state.optString("title");if(!title.isEmpty()&&!title.equals(current.title)){
                        current=new Track(current.id,title,state.optString("artist"),current.album,"spotify",duration,state.optString("artwork"));
                        queue.set(index,current);updateMetadata();
                    }
                    // The Spotify app stops for another app's sound by itself; Sonora takes the song up again after it.
                    if(playing&&!now&&!loading&&audio.isMusicActive()){playing=false;savePlace();interrupted();}
                    boolean changed=playing!=now;playing=now;if(now)loading=false;if(changed)publish(0);
                });}catch(Exception e){String code=SyncDiagnostics.code(e);main.post(()->{statusPending=false;if(token==generation)fail("spotify_status:"+code);});}
            });
        }
        maybeQueue();
        maybeWake();
        maybeFade();
        // While nothing plays, every change goes out through publish(), so the tick tells no one anything and slows
        // down. While a song plays, the system's media controls run the clock themselves and hear of it now and then.
        if(playing||loading||skipping){
            if(tickNow-sessionAt>=5000){sessionAt=tickNow;updateSession();}
            sendBroadcast(new Intent(UPDATE).setPackage(getPackageName()));SonoraWidget.update(PlaybackService.this);
        }
        main.postDelayed(this,playing||loading||skipping?500:3000);
    }};
    private long statusAsked,sessionAt;
    // ---- A paused YouTube song lets the sound go -------------------------------------------------
    /** Where a stopped YouTube song was, or -1. A paused video keeps the phone's audio output running (and the
     *  battery with it), and other apps' sound cannot be told apart from it, so a while into a pause it stops. */
    private long parked=-1;
    private static final long PARK_AFTER=20000;
    private void park(){
        if(current==null||!pagePlays||playing||parked>=0)return;
        parked=Math.max(0,position);video("park");android.util.Log.i("Sonora","parked at "+parked);
    }
    private final Runnable parkLater=this::park;
    // ---- Another app's sound ----------------------------------------------------------------------
    /** When another app's sound stopped Sonora's song; 0 when Sonora was not stopped that way. */
    private long interruptedAt,quietSince;
    private static final long INTERRUPT_WINDOW=30*60*1000L,QUIET=2500;
    /** Another app took the sound: once it has been quiet a moment, the song goes on where it stopped. */
    private void interrupted(){
        android.util.Log.i("Sonora","interrupted by another app");
        interruptedAt=SystemClock.elapsedRealtime();quietSince=0;main.removeCallbacks(watchQuiet);main.postDelayed(watchQuiet,2000);
    }
    private final Runnable watchQuiet=new Runnable(){@Override public void run(){
        if(interruptedAt==0||current==null||playing||loading)return;
        long now=SystemClock.elapsedRealtime();
        if(now-interruptedAt>INTERRUPT_WINDOW){interruptedAt=0;return;}
        if(audio.isMusicActive()||audio.getMode()!=AudioManager.MODE_NORMAL)quietSince=0;
        else if(quietSince==0)quietSince=now;
        else if(now-quietSince>=QUIET){android.util.Log.i("Sonora","other app quiet, resuming");resume();return;}
        main.postDelayed(this,1000);
    }};
    private void updateMetadata(){
        if(current==null)return;
        session.setMetadata(new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE,current.title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST,current.artist).putString(MediaMetadata.METADATA_KEY_ALBUM,current.album)
            .putLong(MediaMetadata.METADATA_KEY_DURATION,duration).build());
    }
    /** What the media session and the notification last showed. The system moves a playing song's time on by
     *  itself, so the progress Sonora reports every second only reaches them when something else changes. */
    private int sessionState=-1;private long sessionShownAt,sessionPosition;private String notified="";
    private void updateSession(){
        int state=loading?PlaybackState.STATE_BUFFERING:playing?PlaybackState.STATE_PLAYING:PlaybackState.STATE_PAUSED;
        long now=SystemClock.elapsedRealtime(),expected=sessionPosition+(sessionState==PlaybackState.STATE_PLAYING?now-sessionShownAt:0);
        if(state==sessionState&&Math.abs(position-expected)<1500)return;
        sessionState=state;sessionShownAt=now;sessionPosition=position;
        long actions=PlaybackState.ACTION_PLAY|PlaybackState.ACTION_PAUSE|PlaybackState.ACTION_PLAY_PAUSE|PlaybackState.ACTION_SKIP_TO_NEXT|PlaybackState.ACTION_SKIP_TO_PREVIOUS|PlaybackState.ACTION_SEEK_TO|PlaybackState.ACTION_STOP;
        session.setPlaybackState(new PlaybackState.Builder().setActions(actions).setState(state,position,playing?1:0,now).build());
    }
    private void publish(int error){
        updateSession();
        String shown=(current==null?"":current.key()+"|"+current.title+"|"+current.artist)+"|"+(playing||loading);
        if(!shown.equals(notified)){notified=shown;getSystemService(NotificationManager.class).notify(NOTIFICATION,notification());}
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
        sleepAt=0;main.removeCallbacks(sleeper);
        savePlace();video("destroy");generation++;main.removeCallbacksAndMessages(null);releaseMedia();
        nativeWorker.execute(()->{try{NativeBridge.INSTANCE.call("stop");}catch(Exception ignored){}try{NativeBridge.INSTANCE.call("connect_stop");}catch(Exception ignored){}NativeBridge.INSTANCE.releaseAudio();});nativeWorker.shutdown();
        releaseWake();audio.abandonAudioFocusRequest(focus);unregisterReceiver(unplugged);SpotifyRemote.listen(null);SpotifyRemote.disconnect();session.setActive(false);session.release();
        playing=false;loading=false;active=null;current=null;position=0;duration=0;stopForeground(STOP_FOREGROUND_REMOVE);
        sendBroadcast(new Intent(UPDATE).setPackage(getPackageName()));SonoraWidget.refresh(this);super.onDestroy();
    }
    @Override public IBinder onBind(Intent intent){return null;}
}
