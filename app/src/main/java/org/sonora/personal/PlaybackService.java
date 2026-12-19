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
    /** A downloaded language's words over the app's own; see Languages. */
    private final Languages.Holder words=new Languages.Holder();
    @Override public android.content.res.Resources getResources(){
        android.content.res.Resources base=super.getResources();
        return words==null?base:words.get(this,base);
    }

    static final String UPDATE="org.sonora.personal.UPDATE";
    static final int NOTIFICATION=20;
    /** The notification as it stands while the player shows one. This phone's Soloist, a service in the foreground of
     *  its own, stands under the same one then, so a song it plays shows one notification and not two. */
    private static volatile Notification shownNow;
    static Notification shown(){return shownNow;}
    private static void shows(Notification now){boolean first=shownNow==null;shownNow=now;if(first)SoloistService.playback();}
    private static void showsNone(){if(shownNow!=null){shownNow=null;SoloistService.playback();}}
    static volatile PlaybackService active;
    static volatile Track current;
    static volatile boolean playing=false,loading=false,shuffle=false;
    /** Whether what plays of a Deezer or Apple Music song is the 30-second preview rather than the song. */
    static volatile boolean preview=false;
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
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ArrayList<Track> queue=new ArrayList<>();
    private MediaPlayer media;
    /** A whole Apple Music song and a Tidal song at its best play through this, in place of `media`. */
    private StreamPlayer streamed;
    /** The play a broken segment stream was last started anew for, so it is done once a song. */
    private int retried=-1;
    private MediaSession session;
    private AudioManager audio;
    private AudioFocusRequest focus;
    /** Whether the player holds the audio focus now. SoloistFocus takes it for Soloist only while this does not. */
    static volatile boolean focused;
    private boolean takeFocus(){
        focused=audio.requestAudioFocus(focus)==AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        // A song started outside Sonora may have had the focus taken for it, or Soloist been held silent: this one is the player's own.
        if(focused&&current!=null&&current.source.equals("spotify"))SoloistFocus.release();
        return focused;
    }
    private void unfocus(){focused=false;audio.abandonAudioFocusRequest(focus);}
    private PowerManager.WakeLock wake;
    private int index=0,generation=0;
    private boolean resumeOnFocus=false,foreground=false,statusPending=false,queuePending=false;
    private int upcoming=-1,queuedNext=-1,unplayable=0;
    /** Songs played before this one, latest first, so previous goes back the way playback came, shuffled or not. */
    private final java.util.ArrayDeque<Integer> back=new java.util.ArrayDeque<>();
    /** Where the next song played starts: a song taken up again where it was left. */
    private long startAt;private long savedAt;private long seekOnStart;
    /** Songs already played since the queue was picked, and those of them played in this pass of a shuffle. */
    private final java.util.Set<String> heard=new java.util.HashSet<>(),shuffled=new java.util.HashSet<>();
    private void remember(){
        back.push(index);while(back.size()>200)back.removeLast();
        if(index>=0&&index<queue.size()){String key=queue.get(index).key();heard.add(key);shuffled.add(key);}
    }
    /**
     * Songs of the phone's own that were removed, named by `gone`, leave the queue: one of them that is playing
     * gives way to the song after it, and stops when it was the only one.
     */
    static void forget(java.util.Set<String> gone){
        PlaybackService service=active;if(service==null||gone.isEmpty())return;
        service.main.post(()->service.drop(gone));
    }
    private void drop(java.util.Set<String> gone){
        boolean mine=current!=null&&current.source.equals("local")&&gone.contains(current.id);
        radioStaged.removeIf(t->t.source.equals("local")&&gone.contains(t.id));source.removeIf(t->t.source.equals("local")&&gone.contains(t.id));
        List<Integer> removed=new ArrayList<>();
        for(int i=queue.size()-1;i>=0;i--){Track t=queue.get(i);if(t.source.equals("local")&&gone.contains(t.id)&&!(mine&&i==index)){queue.remove(i);removed.add(i);}}
        if(!removed.isEmpty())moved(removed);
        if(mine){
            if(queue.size()<=1){stopSelf();return;}
            boolean sounding=playing||loading;int at=index;
            queue.remove(at);moved(java.util.Collections.singletonList(at));index=at>=queue.size()?0:at;
            if(sounding)playCurrent();else{generation++;dropAhead();releaseMedia();current=queue.get(index);position=0;duration=current.duration;updateMetadata();}
        }
        if(mine||!removed.isEmpty())publish(0);
    }
    /** Songs at these places left the queue: the places Sonora keeps move up with what is left. */
    private void moved(List<Integer> removed){
        int before=0;for(int r:removed)if(r<index)before++;index=Math.max(0,index-before);
        java.util.ArrayDeque<Integer> kept=new java.util.ArrayDeque<>();
        for(int b:back){if(removed.contains(b))continue;int less=0;for(int r:removed)if(r<b)less++;kept.addLast(b-less);}
        back.clear();back.addAll(kept);upcoming=-1;if(queuedNext>=0)queuedNext=-2;dropAhead();
    }
    /** The songs the user picked, in the order they were picked in: what a shuffle mixes and what turning it off
     *  goes back to, as on the computer. The similar songs Sonora adds are not among them. */
    private final List<Track> source=new ArrayList<>();
    /**
     * Lays the queue out anew for the shuffle as it now stands, as the computer does. What was played stays above
     * the song playing. Shuffled, every other song picked follows in a new order; unshuffled, the songs after this
     * one in the order they were picked in. The similar songs not played yet stay last. A queue just picked
     * (`fresh`) has no history: shuffled, it opens with the song picked and mixes all the others.
     */
    private void reorder(boolean fresh){
        if(source.isEmpty()||queue.isEmpty()||index<0||index>=queue.size())return;
        Track now=queue.get(index);
        List<Track> past=new ArrayList<>();
        if(!fresh){
            if(back.isEmpty())past.addAll(queue.subList(0,index));
            else for(int at:back)if(at>=0&&at<queue.size()&&at!=index)past.add(0,queue.get(at));
        }
        List<Track> suggested=new ArrayList<>();
        for(int i=index+1;i<queue.size();i++){Track t=queue.get(i);if(radioAdded.contains(t.key())&&!heard.contains(t.key()))suggested.add(t);}
        List<Track> next=new ArrayList<>();
        if(shuffle){for(Track t:source)if(!t.key().equals(now.key()))next.add(t);java.util.Collections.shuffle(next);}
        else{int at=-1;for(int i=0;i<source.size();i++)if(source.get(i).key().equals(now.key())){at=i;break;}next.addAll(source.subList(at+1,source.size()));}
        queue.clear();queue.addAll(past);queue.add(now);queue.addAll(next);queue.addAll(suggested);
        index=past.size();back.clear();for(int i=0;i<index;i++)back.push(i);
        upcoming=-1;if(queuedNext>=0)queuedNext=-2;dropAhead();
    }
    /** The song played before this one; with none, the one before it in the list. */
    private int previous(){
        while(!back.isEmpty()){int i=back.pop();if(i>=0&&i<queue.size()&&i!=index)return i;}
        return (index-1+queue.size())%queue.size();
    }
    /** The song playing, how far it got and the queue it is in, so play after Sonora was closed carries on from
     *  there and the widget goes on showing it. The queue can be hundreds of songs: it is kept apart and written
     *  only when it is another one. */
    private String placeStamp="";private int placeFrom,placeTo;
    private void savePlace(){
        if(current==null)return;savedAt=SystemClock.elapsedRealtime();
        var edit=getSharedPreferences("playback",0).edit().putString("key",current.key()).putLong("position",position).putLong("duration",duration).putString("track",current.json().toString());
        int n=queue.size();
        if(index>=0&&index<n){
            int hash=1;for(Track t:queue)hash=31*hash+t.key().hashCode();String stamp=n+":"+hash;
            if(!stamp.equals(placeStamp)||index<placeFrom||index>=placeTo){
                placeStamp=stamp;placeFrom=n<=600?0:Math.max(0,index-100);placeTo=Math.min(n,placeFrom+600);
                JSONArray a=new JSONArray();for(int i=placeFrom;i<placeTo;i++)a.put(queue.get(i).json());
                getSharedPreferences("playback_queue",0).edit().putString("queue",a.toString()).apply();
            }
            edit.putInt("index",index-placeFrom);
        }else edit.remove("index");
        edit.apply();
    }
    /** The song last left: what the widget shows with nothing loaded, and what its play button goes on with. */
    static Track lastTrack(Context context){
        try{String kept=context.getSharedPreferences("playback",0).getString("track",null);return kept==null?null:Track.from(new JSONObject(kept));}
        catch(Exception e){return null;}
    }
    static long lastPosition(Context context){return context.getSharedPreferences("playback",0).getLong("position",0);}
    static long lastDuration(Context context){return context.getSharedPreferences("playback",0).getLong("duration",0);}
    /** The queue last left, with where its song stands in it put in `at`; null when no song was left or its service
     *  is signed out. A song whose queue is not to be had comes first, and the library follows it. */
    private List<Track> lastQueue(int[] at){
        Track last=lastTrack(this);if(last==null||!SonoraWidget.signedIn(this,last.source))return null;
        List<Track> kept=new ArrayList<>();
        try{JSONArray a=new JSONArray(getSharedPreferences("playback_queue",0).getString("queue","[]"));for(int i=0;i<a.length();i++)kept.add(Track.from(a.getJSONObject(i)));}
        catch(Exception e){kept.clear();}
        int i=getSharedPreferences("playback",0).getInt("index",-1);
        if(i>=0&&i<kept.size()&&kept.get(i).key().equals(last.key())){at[0]=i;return kept;}
        List<Track> rest=Library.anySongs(this);rest.removeIf(t->t.key().equals(last.key()));rest.add(0,last);at[0]=0;return rest;
    }
    private long readyChecked;private boolean readyPending;
    /** Whether Sonora's window is on screen, and whether the screen is on: with nobody looking, the half-second tick
     *  keeps its time but tells neither the window nor the home screen widget. */
    static volatile boolean watched;private volatile boolean lit=true;
    // ---- Closing in the background -----------------------------------------------------------------
    /** As other players do, a song left paused with Sonora out of sight this long closes the player: the
     *  notification goes, the player and its memory are let go, and Android may end the app. Where the song stood is
     *  kept, so play in the window, the widget or the car goes on from there. */
    static final long CLOSE_AFTER=30*60*1000L;
    /** Since when nothing has played with the window out of sight, on the elapsed clock (which runs on while the
     *  phone sleeps), or 0. */
    private long stillSince;
    /** Whether a car's media service is bound here: the car may want the player while it shows nothing. */
    private boolean carBound;
    static boolean closes(boolean still,long since,long now){return still&&since>0&&now-since>=CLOSE_AFTER;}
    /** Whether the player is idle in a way that may close it: paused, out of sight, with no car, cast or other app's
     *  interruption still waiting on it. */
    private boolean idleOutOfSight(){
        return !playing&&!loading&&!skipping&&!watched&&!carBound&&interruptedAt==0&&!resumeOnFocus&&!Casting.connected();
    }
    /** Closes the player as the notification's own dismissal does. */
    private void close(String why){
        android.util.Log.i("Sonora","player closed: "+why);
        stopSelf();
    }
    private final BroadcastReceiver screen=new BroadcastReceiver(){@Override public void onReceive(Context c,Intent i){
        lit=Intent.ACTION_SCREEN_ON.equals(i.getAction());if(lit)SonoraWidget.update(PlaybackService.this);}};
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
    /** Where the song playing stands in the queue, or -1 with nothing loaded. */
    static int index(){return active==null||current==null?-1:active.index;}
    /** Where in the queue the songs played before this one are, earliest first: the queue's history. */
    static List<Integer> played(){
        PlaybackService service=active;List<Integer> out=new ArrayList<>();if(service==null)return out;
        for(int at:service.back)if(at>=0&&at<service.queue.size())out.add(0,at);
        return out;
    }
    /** Whether `songs` is the queue as it stands, so picking one of them is a move within it. */
    private boolean sameQueue(List<Track> songs){
        if(songs.size()<2||songs.size()!=queue.size())return false;
        for(int i=0;i<songs.size();i++)if(!songs.get(i).key().equals(queue.get(i).key()))return false;
        return true;
    }
    static void seek(long value){if(active!=null)active.main.post(()->active.seekTo(value));}
    @Override public void onCreate(){
        super.onCreate();active=this;Tuning.apply(this);SpotifyRemote.listen(this::remoteState);
        audio=(AudioManager)getSystemService(AUDIO_SERVICE);
        AudioAttributes attributes=new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
        focus=new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attributes).setOnAudioFocusChangeListener(change->{
            // Soloist is also held silent while the focus is away: its pause goes through Spotify and may not arrive.
            if((change==AudioManager.AUDIOFOCUS_LOSS||change==AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)&&current!=null&&current.source.equals("spotify")&&SoloistRemote.chosen())SoloistBridge.hush(true);
            if(change==AudioManager.AUDIOFOCUS_GAIN&&current!=null&&current.source.equals("spotify"))SoloistBridge.hush(false);
            if(change==AudioManager.AUDIOFOCUS_LOSS){focused=false;boolean was=playing||loading||resumeOnFocus;main.removeCallbacks(resumeSoon);resumeOnFocus=false;pause();if(was)interrupted();}
            // A short announcement, as a navigation app's: the focus is kept, so Sonora hears when it is over.
            else if(change==AudioManager.AUDIOFOCUS_LOSS_TRANSIENT){boolean resume=playing||loading||resumeOnFocus;main.removeCallbacks(resumeSoon);pause(true);resumeOnFocus=resume;}
            else if(change==AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK){if(media!=null)media.setVolume(0.2f*gain,0.2f*gain);if(streamed!=null)streamed.volume(0.2f);if(aheadMedia!=null)aheadMedia.setVolume(0.2f*aheadSong.gain,0.2f*aheadSong.gain);SoloistBridge.level(0.2f);}
            else if(change==AudioManager.AUDIOFOCUS_GAIN){SoloistBridge.level(1f);if(media!=null)media.setVolume(gain,gain);if(streamed!=null)streamed.volume(1f);if(aheadMedia!=null)aheadMedia.setVolume(aheadSong.gain,aheadSong.gain);if(resumeOnFocus){main.removeCallbacks(resumeSoon);main.postDelayed(resumeSoon,RESUME_AFTER);}}
        },main).build();
        wake=((PowerManager)getSystemService(POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"sonora:playback");wake.setReferenceCounted(false);
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel("playback",getString(R.string.notification_channel),NotificationManager.IMPORTANCE_LOW));
        session=new MediaSession(this,"Sonora");
        session.setCallback(new MediaSession.Callback(){
            // A car that connects asks to go on: with nothing loaded, that is the songs played last.
            @Override public void onPlay(){if(current==null||queue.isEmpty())AutoService.playSearch(getApplicationContext(),"");else resume();}
            @Override public void onPlayFromMediaId(String id,Bundle extras){AutoService.play(getApplicationContext(),id);}
            @Override public void onPlayFromSearch(String query,Bundle extras){AutoService.playSearch(getApplicationContext(),query);}
            @Override public void onSkipToQueueItem(long id){int to=(int)id;if(to>=0&&to<queue.size()&&to!=index)skip(to-index);}
            // The keys a car shows beside its own: shuffle, the heart and repeat.
            @Override public void onCustomAction(String action,Bundle extras){
                if("shuffle".equals(action)){shuffle=!shuffle;reorder(false);}
                else if("repeat".equals(action))repeat=(repeat+1)%3;
                else if("like".equals(action)&&current!=null)likes().toggleFavorite(current);
                else return;
                publish(0);SonoraWidget.refresh(PlaybackService.this);
            }
            @Override public void onPause(){pause();}
            @Override public void onSkipToNext(){skip(1);}
            @Override public void onSkipToPrevious(){skip(-1);}
            @Override public void onSeekTo(long p){seekTo(p);}
            @Override public void onStop(){stopSelf();}
        },main);session.setActive(true);
        lit=((PowerManager)getSystemService(POWER_SERVICE)).isInteractive();
        IntentFilter onOff=new IntentFilter(Intent.ACTION_SCREEN_ON);onOff.addAction(Intent.ACTION_SCREEN_OFF);
        if(Build.VERSION.SDK_INT>=33)registerReceiver(screen,onOff,Context.RECEIVER_NOT_EXPORTED);else registerReceiver(screen,onOff);
        if(Build.VERSION.SDK_INT>=33)registerReceiver(unplugged,new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(unplugged,new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
        // The page is made when a song first needs it: most YouTube songs play as sound alone and never do.
        player=new YouTubePlayer(this);
        main.post(tick);
    }
    @Override public int onStartCommand(Intent intent,int flags,int id){
        if(intent==null){stopSelf();return START_NOT_STICKY;}
        String action=intent.getAction();
        if("queue".equals(action)){
            try{
                List<Track> handed;synchronized(PlaybackService.class){handed=pending;pending=null;}
                if(handed==null){stopSelf();return START_NOT_STICKY;}
                int to=Math.max(0,Math.min(intent.getIntExtra("index",0),handed.size()-1));
                List<Track> fallback;synchronized(PlaybackService.class){fallback=radioFallback;radioFallback=null;}
                // A song picked from the queue itself moves on to it: the history and the similar songs stay.
                if(current!=null&&to!=index&&sameQueue(handed)){
                    remember();index=to;upcoming=-1;current=queue.get(index);ensureForeground();playCurrent();return START_NOT_STICKY;
                }
                queue.clear();queue.addAll(handed);back.clear();
                if(queue.isEmpty()){stopSelf();return START_NOT_STICKY;}
                index=to;
                endRadio();radioSeed=queue.get(0);pickSeeds();source.clear();source.addAll(queue);if(shuffle)reorder(true);
                current=queue.get(index);ensureForeground();playCurrent();
                if(runsLow())extendRadio(fallback,null);
            }catch(Exception e){fail("queue_invalid");stopSelf();}
        }else if("toggle".equals(action)){if(current==null||queue.isEmpty())widget(intent);else if(playing||loading)pause();else resume();}
        else if("pause".equals(action))pause();
        else if("next".equals(action))skip(1);
        else if("previous".equals(action))skip(-1);
        else if("shuffle".equals(action)){shuffle=!shuffle;reorder(false);publish(0);}
        else if("repeat".equals(action)){repeat=(repeat+1)%3;publish(0);}
        // The notification was swiped away: Soloist, if it runs, goes back to its own.
        else if("stop".equals(action)){showsNone();stopSelf();}
        else if(action!=null&&action.startsWith("widget_"))widget(intent);
        return START_NOT_STICKY;
    }
    /** Buttons on the home screen widget; with nothing loaded they start the songs played last. */
    private void widget(Intent intent){
        ensureForeground();
        String action=intent.getAction();
        // Shuffle and repeat only change how the queue goes on; they start nothing.
        if("widget_shuffle".equals(action)||"widget_repeat".equals(action)){
            if("widget_shuffle".equals(action)){shuffle=!shuffle;reorder(false);}else repeat=(repeat+1)%3;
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
        List<Track> start=null;int at=0;boolean left=false;
        if("widget_recent".equals(action)){
            start=new ArrayList<>();at=intent.getIntExtra("index",0);
            try{JSONArray a=new JSONArray(intent.getStringExtra("tracks"));for(int i=0;i<a.length();i++)start.add(Track.from(a.getJSONObject(i)));}catch(Exception ignored){}
        }else if(current==null||queue.isEmpty()){
            // With nothing loaded, play goes on with the song last left, in the queue it was in.
            int[] stood={0};start=lastQueue(stood);
            if(start!=null){at=stood[0];left=true;android.util.Log.i("Sonora","nothing loaded: goes on with the song last left, "+(at+1)+" of "+start.size()+" in its queue");}else start=Library.anySongs(this);
        }
        if(start!=null){
            if(start.isEmpty()){stopSelf();return;}
            endRadio();queue.clear();queue.addAll(start);back.clear();index=Math.max(0,Math.min(at,queue.size()-1));current=queue.get(index);radioSeed=queue.get(0);pickSeeds();source.clear();source.addAll(queue);if(shuffle&&!left)reorder(true);
            // The song last left goes on from where it was.
            if(!"widget_recent".equals(action)){var place=getSharedPreferences("playback",0);long at2=place.getLong("position",0);
                if(current.key().equals(place.getString("key",""))&&at2>5000&&(current.duration<=0||at2<current.duration-5000))startAt=at2;}
            // A song taken over from the computer goes on from where it was there.
            else if(intent.getLongExtra("at",0)>0)startAt=intent.getLongExtra("at",0);
            playCurrent();return;
        }
        if("widget_toggle".equals(action)){if(playing||loading)pause();else resume();}
        else if("widget_play".equals(action)){if(!playing&&!loading)resume();}
        else if("widget_next".equals(action))skip(1);
        else if("widget_previous".equals(action))skip(-1);
        if(!playing&&!loading&&foreground){stopForeground(STOP_FOREGROUND_DETACH);foreground=false;}
    }
    private void ensureForeground(){Notification made=notification();startForeground(NOTIFICATION,made);foreground=true;shows(made);}
    private void releaseMedia(){if(streamed!=null){streamed.release();streamed=null;}if(media!=null){media.release();media=null;}if(song!=null){song.close();song=null;}gain=1;}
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
        else{service.dropAhead();service.releaseMedia();}
    }
    /** Plays the audio stream of the YouTube song from the given place. */
    /** A song on the user's own Jellyfin, Plex or Subsonic server plays straight from it. */
    private void playServer(int token,long from){playServer(token,from,true);}
    /** `whole` asks first for what the segment player plays: Apple Music's full song, and Tidal's best quality when
     *  the listener chose it. Without it, or when that cannot be had, the preview or the single file plays. */
    private void playServer(int token,long from,boolean whole){
        // Tidal is asked where the song is first, which is the network's to answer, so not on this thread.
        // A whole Deezer song is read as the desktop reads it and plays in the player the fetched songs play in;
        // the preview Deezer publishes plays when the account is given no whole song.
        if(whole&&current.source.equals("deezer")){preview=false;playAudio(token,from);return;}
        // Apple Music plays whole through the phone's own Widevine when the account may stream the song.
        // Tidal's best quality comes as DASH segments, which the same player joins.
        if(current.source.equals("tidal")||WebAccount.is(current.source)){
            Track asked=current;preview=false;
            new Thread(()->{
                String found=null,problem="server_open";WebMusic.Whole opened=null;
                String segments=whole&&asked.source.equals("tidal")?MediaServer.tidalDash(this,asked):null;
                if(whole&&asked.source.equals("applemusic"))try{String quality=YouTubeAudio.quality(this);opened=WebMusic.whole(this,asked.id,quality.equals("low")||quality.equals("normal"));}
                    catch(Exception e){String why=e instanceof java.io.IOException?String.valueOf(e.getMessage()):e.getClass().getSimpleName();android.util.Log.w("Sonora","apple whole song unavailable: "+(why.matches("[0-9A-Za-z_ ]{1,40}")?why:"error"));}
                if(opened==null&&segments==null)try{found=MediaServer.stream(this,asked);}catch(Exception e){if("preview".equals(e.getMessage()))problem="tidal_preview";else if("no_stream".equals(e.getMessage()))problem="tidal_no_stream";}
                String url=found,reason=problem;WebMusic.Whole song=opened;
                main.post(()->{if(token!=generation)return;preview=song==null&&segments==null&&url!=null&&WebAccount.is(asked.source);if(song!=null||segments!=null)playStreamed(song,segments,token,from);else if(url==null)fail(reason);else playServerFrom(url,token,from);});
            },"sonora-tidal").start();
            return;
        }
        // A downloaded song plays from its file and asks the server for nothing.
        java.io.File kept=Offline.file(this,current);
        if(kept!=null){android.util.Log.i("Sonora","downloaded file plays "+current.source);playServerFrom(kept.getPath(),token,from);return;}
        try{playServerFrom(MediaServer.stream(this,current),token,from);}catch(Exception e){fail("server_open");}
    }
    /** A whole Apple Music song, which the phone's own Widevine licenses and decrypts as it plays, or a Tidal song
     *  from its DASH manifest. Nothing of either is kept. */
    private void playStreamed(WebMusic.Whole song,String segments,int token,long from){
        boolean[] began={false};String named=segments!=null?"tidal":"apple";Track asked=current;
        try{
            StreamPlayer.Events events=new StreamPlayer.Events(){
                @Override public void ready(long length){if(token!=generation)return;began[0]=true;if(length>0)duration=length;loading=false;playing=true;unplayable=0;updateMetadata();publish(0);}
                @Override public void ended(){if(token==generation)PlaybackService.this.ended();}
                @Override public void failed(String reason){
                    if(token!=generation)return;android.util.Log.w("Sonora",named+" segment stream failed: "+reason);
                    // A song that never started falls back to its preview or its single file; one that broke off midway says so.
                    // A song that broke off midway is asked for once more and taken up where it stopped.
                    if(song!=null)WebMusic.forgetWhole(asked.id);
                    if(began[0]&&retried!=token){retried=token;long at=position;releaseMedia();loading=true;publish(0);playServer(token,at,true);}
                    else if(began[0])fail(named+"_"+reason);else{releaseMedia();playServer(token,from,false);}
                }
            };
            streamed=segments!=null?StreamPlayer.dash(this,segments,from,events):StreamPlayer.apple(this,song,from,events);
        }catch(Exception e){android.util.Log.w("Sonora",named+" player: "+e.getClass().getSimpleName());releaseMedia();playServer(token,from,false);}
    }
    /** A radio station plays from its stream, which is looked for first when the station gives a playlist file naming it. */
    private void playRadio(int token){
        Track asked=current;
        new Thread(()->{String url=Radio.resolve(asked.id);main.post(()->{if(token==generation)playServerFrom(url,token,0);});},"sonora-radio").start();
    }
    private void playServerFrom(String url,int token,long from){
        boolean[] began={false};
        try{
            MediaPlayer created=new MediaPlayer();created.setAudioSessionId(Tuning.session(getApplicationContext()));media=created;
            created.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
            created.setWakeMode(this,PowerManager.PARTIAL_WAKE_LOCK);
            created.setDataSource(url);
            created.setOnPreparedListener(p->{
                if(token!=generation)return;
                if(p.getDuration()>0)duration=p.getDuration();if(from>0&&from<duration-1000)p.seekTo(from,MediaPlayer.SEEK_CLOSEST);
                loading=false;p.start();playing=true;began[0]=true;unplayable=0;updateMetadata();publish(0);
            });
            created.setOnCompletionListener(p->{if(token==generation)ended();});
            created.setOnErrorListener((p,what,extra)->{
                if(token!=generation)return true;
                // A stream that breaks off, as on a network that drops for a moment, is asked for once more and
                // taken up where it stopped; a station has no place to return to and starts where it is now.
                if(url!=null&&url.startsWith("http")&&retried!=token&&current!=null){
                    retried=token;boolean station=current.source.equals("radio");long at=station?0:began[0]?Math.max(0,position):from;
                    android.util.Log.w("Sonora","stream broke off ("+what+"/"+extra+"), asked for again at "+at+"ms");
                    releaseMedia();loading=true;publish(0);
                    main.postDelayed(()->{if(token!=generation||current==null)return;if(station)playRadio(token);else playServer(token,at,false);},1500);
                    return true;
                }
                fail("server_error:"+what+"/"+extra);return true;
            });
            created.prepareAsync();
        }catch(Exception e){fail("server_open");}
    }
    /** The sound of a song Sonora fetches itself, from the service it is of. */
    private YouTubeAudio.Song open(String source,String id)throws Exception{
        return source.equals("deezer")?DeezerAudio.open(this,id):YouTubeAudio.open(this,id);
    }
    private void playAudio(int token,long from){
        String id=current.id;long began=SystemClock.elapsedRealtime();String source=current.source;
        Thread opener=new Thread(()->{
            YouTubeAudio.Song opened;
            try{opened=open(source,id);}
            catch(Exception e){String code=SyncDiagnostics.code(e);main.post(()->{if(token==generation)audioFailed("open:"+code+(source.equals("youtube")?" "+e.getMessage():""),from);});return;}
            main.post(()->{
                if(token!=generation){opened.close();return;}
                android.util.Log.i("Sonora",source+" audio named after "+(SystemClock.elapsedRealtime()-began)+"ms");
                try{
                    MediaPlayer created=new MediaPlayer();created.setAudioSessionId(Tuning.session(getApplicationContext()));media=created;song=opened;gain=opened.gain;
                    created.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
                    created.setWakeMode(this,PowerManager.PARTIAL_WAKE_LOCK);
                    if(opened.file!=null)created.setDataSource(opened.file.getPath());else created.setDataSource(opened.stream);
                    created.setVolume(gain,gain);
                    created.setOnPreparedListener(p->{
                        if(token!=generation)return;
                        duration=p.getDuration();if(from>0&&from<duration-1000)p.seekTo(from,MediaPlayer.SEEK_CLOSEST);
                        loading=false;p.start();playing=true;unplayable=0;
                        android.util.Log.i("Sonora",source+" audio sounding after "+(SystemClock.elapsedRealtime()-began)+"ms, gain "+gain);
                        updateMetadata();publish(0);
                    });
                    listen(created,token);
                    created.prepareAsync();
                }catch(Exception e){audioFailed("media_open "+e,from);}
            });
        },"youtube-open");
        opener.setDaemon(true);opener.start();
    }
    private void listen(MediaPlayer player,int token){
        player.setOnCompletionListener(p->{if(token==generation&&!join()){android.util.Log.i("Sonora","ended youtube audio "+current.id);ended();}});
        player.setOnErrorListener((p,what,extra)->{if(token==generation)audioFailed("player:"+what+"/"+extra,Math.max(0,position));return true;});
    }
    // ---- The next song, fetched ahead and joined without a gap -------------------------------------
    /** How long before a song's end the next one is fetched and lined up behind it, as the desktop's engine does. */
    private static final long AHEAD=25000;
    private String aheadKey;private YouTubeAudio.Song aheadSong;private MediaPlayer aheadMedia;private boolean aheadReady;
    /** The song that plays after this one by itself, or null when nothing does or it is not known yet. */
    private Track following(){
        if(repeat==2||queue.isEmpty()||skipping)return null;
        if(atEnd())return radioStaged.isEmpty()?null:radioStaged.get(0);
        return queue.get(upcoming());
    }
    /** Takes back the song lined up behind the current one, as when a change of repeat or of the queue names another. */
    private void dropAhead(){
        if(aheadMedia!=null){if(media!=null&&aheadReady)try{media.setNextMediaPlayer(null);}catch(Exception ignored){}aheadMedia.release();aheadMedia=null;}
        if(aheadSong!=null){aheadSong.close();aheadSong=null;}
        aheadKey=null;aheadReady=false;
    }
    /** Near a song's end, fetches the next one's audio and lines it up, so it starts on the last sample of this one. */
    private void maybeAhead(){
        boolean local=current!=null&&current.source.equals("local");
        if(current==null||!(local||current.source.equals("youtube")||current.source.equals("deezer"))||(!local&&pagePlays)||media==null||loading){if(aheadKey!=null&&!loading)dropAhead();return;}
        Track to=following();
        if(aheadKey!=null){if(to==null||!to.key().equals(aheadKey))dropAhead();return;}
        if(!playing||to==null||duration<=0||duration-position>AHEAD)return;
        // A file on the phone is opened at once; one of the phone's songs is joined only to another of them.
        if(local){if(to.source.equals("local")&&!to.key().equals(current.key()))aheadLocal(to);return;}
        // A YouTube song is left to its page when that plays it. A whole Deezer song is lined up only behind one that plays whole itself.
        boolean deezer=to.source.equals("deezer")&&!preview&&song!=null;
        if(to.key().equals(current.key())||!(deezer||(to.source.equals("youtube")&&!videoWanted()&&!to.key().equals(pageFor))))return;
        String key=to.key(),id=to.id;aheadKey=key;
        android.util.Log.i("Sonora","youtube audio ahead "+id);
        Thread opener=new Thread(()->{
            YouTubeAudio.Song opened;
            // A song that cannot be fetched ahead is left to its own turn, where the page can play it.
            try{opened=open(to.source,id);}catch(Exception e){android.util.Log.w("Sonora","audio ahead failed "+SyncDiagnostics.code(e));return;}
            main.post(()->{
                if(!key.equals(aheadKey)||aheadSong!=null||media==null){opened.close();return;}
                try{
                    MediaPlayer created=new MediaPlayer();created.setAudioSessionId(Tuning.session(getApplicationContext()));aheadMedia=created;aheadSong=opened;
                    created.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
                    created.setWakeMode(this,PowerManager.PARTIAL_WAKE_LOCK);
                    if(opened.file!=null)created.setDataSource(opened.file.getPath());else created.setDataSource(opened.stream);
                    created.setVolume(opened.gain,opened.gain);
                    created.setOnPreparedListener(p->{
                        if(aheadMedia!=p||media==null)return;
                        try{media.setNextMediaPlayer(p);aheadReady=true;android.util.Log.i("Sonora","youtube audio lined up "+id);}catch(Exception e){dropAhead();}
                    });
                    // What broke before the join is not joined; the song is fetched again when its turn comes.
                    created.setOnErrorListener((p,what,extra)->{if(aheadMedia==p){android.util.Log.w("Sonora","youtube audio ahead broke "+what+"/"+extra);aheadMedia.release();aheadMedia=null;aheadSong.close();aheadSong=null;aheadReady=false;}return true;});
                    created.prepareAsync();
                }catch(Exception e){dropAhead();aheadKey=key;}
            });
        },"youtube-ahead");
        opener.setDaemon(true);opener.start();
    }
    private void aheadLocal(Track to){
        String key=to.key();aheadKey=key;
        try{
            MediaPlayer created=new MediaPlayer();created.setAudioSessionId(Tuning.session(getApplicationContext()));aheadMedia=created;
            created.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
            created.setWakeMode(this,PowerManager.PARTIAL_WAKE_LOCK);
            created.setDataSource(this,Uri.parse(to.id));
            created.setOnPreparedListener(p->{
                if(aheadMedia!=p||media==null)return;
                try{media.setNextMediaPlayer(p);aheadReady=true;android.util.Log.i("Sonora","local song lined up");}catch(Exception e){dropAhead();aheadKey=key;}
            });
            // A file that will not open ahead is left to its own turn, which says what is wrong with it.
            created.setOnErrorListener((p,what,extra)->{if(aheadMedia==p){aheadMedia.release();aheadMedia=null;aheadReady=false;}return true;});
            created.prepareAsync();
        }catch(Exception e){dropAhead();aheadKey=key;}
    }
    /** Whether a song's file is open in a player just now: the one loaded, or the one lined up behind it. */
    static boolean holding(Track track){
        PlaybackService service=active;if(service==null)return false;String key=track.key();
        return (service.media!=null&&current!=null&&current.key().equals(key))||key.equals(service.aheadKey);
    }
    /** The current song ended with the next one lined up behind it: that one is already sounding, and becomes current. */
    private boolean join(){
        if(aheadMedia==null||!aheadReady||repeat==2||skipping){dropAhead();return false;}
        if(atEnd()){if(radioStaged.isEmpty()||!radioStaged.get(0).key().equals(aheadKey)){dropAhead();return false;}takeStaged();}
        int next=upcoming();
        if(next==index||!queue.get(next).key().equals(aheadKey)){dropAhead();return false;}
        remember();
        MediaPlayer old=media;YouTubeAudio.Song oldSong=song;
        media=aheadMedia;song=aheadSong;gain=song==null?1:song.gain;aheadMedia=null;aheadSong=null;aheadKey=null;aheadReady=false;
        if(old!=null)old.release();if(oldSong!=null)oldSong.close();
        int token=++generation;index=next;current=queue.get(index);position=0;upcoming=-1;queuedNext=-1;pagePlays=false;unplayable=0;
        try{duration=media.getDuration();if(!media.isPlaying())media.start();}catch(IllegalStateException e){playCurrent();return true;}
        if(song==null){
            media.setOnCompletionListener(p->{if(token==generation&&!join())ended();});
            media.setOnErrorListener((p,what,extra)->{if(token==generation)fail("media_error:"+what+"/"+extra);return true;});
        }else listen(media,token);
        playing=true;loading=false;new Library(this).record(current);WriteBack.started(this,current);Scrobbler.began(this,current,0);
        android.util.Log.i("Sonora",song==null?"joined local song":"joined youtube audio "+current.id+", gain "+gain);
        updateMetadata();publish(0);return true;
    }
    /** The audio stream did not play: the song plays in the player page from the same place, as it did before. */
    private void audioFailed(String reason,long from){
        if(current!=null&&current.source.equals("deezer")){
            int token=generation;android.util.Log.w("Sonora","deezer whole song failed ("+(reason.startsWith("open:")?reason.substring(5):"player")+")");
            // One that broke off midway is asked for once more where it stopped; one that never started plays its preview.
            boolean began=!reason.startsWith("open:")&&from>1000;
            releaseMedia();loading=true;publish(0);
            if(began&&retried!=token){retried=token;playAudio(token,from);}else playServer(token,began?0:from,false);
            return;
        }
        android.util.Log.w("Sonora","youtube audio failed ("+reason+"), the page plays it");
        SyncDiagnostics.record(this,"playback","youtube","audio_stream",-1,"play");
        pageFor=current.key();startAt=from;playCurrent();
    }
    private void playCurrent(){
        yielded=false;
        main.removeCallbacks(settle);main.removeCallbacks(parkLater);parked=-1;skipping=false;
        if(queue.isEmpty())return;
        // A song of YouTube Music's does not play once its account is signed out.
        if(queue.get(index).source.equals("youtube")&&!YouTubeAccount.signedIn(this)){current=queue.get(index);fail("youtube_signed_out");return;}
        int token=++generation;
        android.util.Log.i("Sonora","play "+index+"/"+queue.size()+" "+queue.get(index).key()+" "+queue.get(index).title);
        dropAhead();releaseMedia();
        Track was=current;boolean wasRemote=viaRemote||remoteAsking;
        current=queue.get(index);position=0;duration=current.duration;playing=false;loading=true;upcoming=-1;queuedNext=-1;viaRemote=false;remoteAsking=false;readyChecked=SystemClock.elapsedRealtime()-READY_EVERY+5000;
        long from=startAt;startAt=0;seekOnStart=from;
        // A Spotify song left for another service's is stopped where it plays, Soloist or the Spotify app: neither
        // hears of the change otherwise, and would go on under the new song.
        if(was!=null&&was.source.equals("spotify")&&!current.source.equals("spotify")&&(wasRemote||SoloistRemote.chosen())){
            Soloist.timed("player: leaves Spotify for a "+current.source+" song, Spotify is paused");
            android.util.Log.i("Sonora","spotify paused for a "+current.source+" song");
            SpotifyRemote.pause();
        }
        boolean youtube=current.source.equals("youtube");
        pagePlays=youtube&&(videoWanted()||current.key().equals(pageFor));
        // A YouTube song after another plays in the same player.
        if(!pagePlays){video("close");if(player!=null)player.retire();}
        ensureForeground();
        new Library(this).record(current);WriteBack.started(this,current);Scrobbler.began(this,current,from);
        if(pagePlays){
            releaseWake();unfocus();updateMetadata();loading=false;video("load");publish(0);return;
        }
        if(current.source.equals("spotify")){
            // The Spotify app takes audio focus itself; holding it here would pause the app.
            unfocus();acquireWake();updateMetadata();publish(0);
            seekOnStart=0;position=from;asked=SystemClock.elapsedRealtime();playSpotify(current.id,current.title,token,from);
        }else{
            if(!takeFocus()){fail("audio_focus");return;}
            acquireWake();updateMetadata();publish(0);
            if(youtube){seekOnStart=0;position=from;playAudio(token,from);}
            else if(current.source.equals(Radio.SOURCE)){seekOnStart=0;position=0;playRadio(token);}
            else if(MediaServer.is(current.source)){seekOnStart=0;position=from;playServer(token,from);}
            else try{
                MediaPlayer created=new MediaPlayer();created.setAudioSessionId(Tuning.session(getApplicationContext()));media=created;
                created.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
                created.setWakeMode(this,PowerManager.PARTIAL_WAKE_LOCK);
                created.setDataSource(this,Uri.parse(current.id));
                created.setOnPreparedListener(p->{if(token!=generation)return;duration=p.getDuration();loading=false;p.start();playing=true;updateMetadata();publish(0);});
                created.setOnCompletionListener(p->{if(token==generation&&!join())ended();});
                created.setOnErrorListener((p,what,extra)->{if(token==generation)fail("media_error:"+what+"/"+extra);return true;});
                created.prepareAsync();
            }catch(Exception e){fail("media_open");}
        }
        main.postDelayed(()->{if(token==generation&&loading)fail("load_timeout");},45000);
    }
    // ---- Spotify's App Remote ----------------------------------------------------------------------
    /** Whether the Spotify app took the song through its App Remote, which then reports its state. */
    private boolean viaRemote,remoteSeen,remoteAsking;private String remoteUri="";private long remotePosition,remoteAt;
    /** What Sonora decides about a Spotify song while this phone's Soloist plays, for the log its dialog copies. */
    private static void told(String text){if(Soloist.running())Soloist.timed("player: "+text);}
    /**
     * This phone's Soloist sounds through Sonora itself, so Sonora holds the audio focus for it as for its own
     * songs: a call or another player then pauses it, and a short announcement turns it down. The Spotify app
     * takes the focus by itself, and is left to.
     */
    private void soloFocus(){
        if(!SoloistRemote.chosen())return;
        SoloistBridge.level(1f);
        if(!takeFocus())told("the audio focus was not given");
    }
    private static String brief(String uri){return uri==null?"none":uri.startsWith("spotify:track:")?uri.substring(14):uri;}
    /** Songs Soloist left for another one soon after they started, and when the last one was. */
    private int strays;private long strayAt;
    private String heldSaid="";
    /** Plays in the Spotify app on this phone, through its own App Remote. */
    private void playSpotify(String id,String title,int token,long at){
        viaRemote=false;remoteSeen=false;remoteAsking=true;
        told("asks for "+brief(id)+" \""+title+"\" from "+at+" ms, song "+(index+1)+" of "+queue.size());
        // This phone's own Soloist plays in the Spotify app's place while it is signed in. One the user started and
        // that has since stopped, as it does with every update of Sonora, is started again for the song and given
        // the seconds it needs to bring its sign-in back.
        boolean starting=Soloist.running()&&Soloist.state()!=Soloist.State.RUNNING&&Soloist.age()<10000;
        if(!SoloistRemote.chosen()&&SoloistService.wanted(this)&&(starting||Soloist.startable(this))){
            if(!Soloist.running())try{android.util.Log.i("Sonora","soloist started for a song");SoloistService.again(this);launchedAt=SystemClock.elapsedRealtime();}catch(RuntimeException e){android.util.Log.w("Sonora","soloist not started: "+e);}
            awaitSoloist(id,title,token,at,SystemClock.elapsedRealtime());return;
        }
        askSpotify(id,title,token,at);
    }
    /** When Sonora last asked for Soloist to be started for a song, on the elapsed clock. */
    private long launchedAt;
    /**
     * How long a song waits for this phone's Soloist before the Spotify app is asked instead. A Soloist started
     * for the song first reads its own version, which after Android ended the app takes some seconds, before it
     * runs at all; it is given that time. In the car the Spotify app is not asked at all: it would take Android
     * Auto's screen and sound over from Sonora. The song fails there instead, and the next one tries again.
     */
    static boolean soloistOver(long waited,boolean running,boolean launched,boolean signingInLong,boolean inCar){
        long limit=inCar?45000:20000;
        return waited>limit||(!running&&waited>(launched?15000:3000))||(!inCar&&running&&signingInLong);
    }
    private void awaitSoloist(String id,String title,int token,long at,long since){
        if(token!=generation)return;
        long waited=SystemClock.elapsedRealtime()-since;
        boolean inCar=AutoService.inCar(this);
        boolean over=soloistOver(waited,Soloist.running(),launchedAt>=since,Soloist.running()&&Soloist.state()==Soloist.State.WAITING_LOGIN&&Soloist.age()>10000,inCar);
        if(!SoloistRemote.chosen()&&over&&inCar){
            Soloist.timed("player: Soloist was not ready after "+waited+" ms; in the car the Spotify app is not asked, as it would take the car over");
            android.util.Log.i("Sonora","soloist not ready in the car, the song fails");
            fail("spotify_remote_unavailable");return;
        }
        if(SoloistRemote.chosen()||over){
            android.util.Log.i("Sonora",SoloistRemote.chosen()?"soloist ready after "+waited+"ms":"soloist not ready, the Spotify app is asked");
            if(!SoloistRemote.chosen())Soloist.timed("player: Soloist was not ready after "+waited+" ms, the Spotify app is asked");
            asked=SystemClock.elapsedRealtime();askSpotify(id,title,token,at);return;
        }
        main.postDelayed(()->awaitSoloist(id,title,token,at,since),300);
    }
    private void askSpotify(String id,String title,int token,long at){
        SpotifyRemote.connect(this,false,ok->main.post(()->{
            if(token!=generation)return;
            if(!ok){remoteAgain(id,title,token,at,0);return;}
            SpotifyRemote.play(id,at,took->{
                if(token!=generation)return;
                if(!took){told("the play was not taken, asked again");remoteAgain(id,title,token,at,0);return;}
                remoteAsking=false;
                viaRemote=true;sent=token;remoteUri=id;soloFocus();
                told("the play was taken after "+(SystemClock.elapsedRealtime()-asked)+" ms");
                android.util.Log.i("Sonora","spotify remote accepted after "+(SystemClock.elapsedRealtime()-asked)+"ms");
            });
        }));
    }
    /** As the user's own app there is only the Spotify app on this phone to ask: it is woken and asked again for a
     *  while, since a closed app takes some seconds to answer, and after that the song counts as not playable. */
    private void remoteAgain(String id,String title,int token,long at,int attempt){
        if(attempt>=8){remoteAsking=false;fail("spotify_remote_unavailable");return;}
        if(attempt==0)wakeSpotify(android.view.KeyEvent.KEYCODE_MEDIA_PAUSE);
        main.postDelayed(()->{
            if(token!=generation)return;
            SpotifyRemote.connect(this,false,ok->main.post(()->{
                if(token!=generation)return;
                if(!ok){remoteAgain(id,title,token,at,attempt+1);return;}
                SpotifyRemote.play(id,at,took->{
                    if(token!=generation)return;
                    if(!took){told("the play was not taken, attempt "+(attempt+2));remoteAgain(id,title,token,at,attempt+1);return;}
                    remoteAsking=false;viaRemote=true;sent=token;remoteUri=id;soloFocus();
                    told("the play was taken at attempt "+(attempt+2));
                });
            }));
        },1500);
    }
    /** Set once a Spotify song was handed to the computer, until this phone is asked to play again. The Spotify app
     *  follows the account wherever it plays, so without this the phone would show the computer's playback as its
     *  own, and its pause and resume would act on the computer. */
    static volatile boolean yielded;
    /** What the Spotify app says it plays, as it changes. */
    private void remoteState(SpotifyRemote.State s){
        // The Spotify app goes on reporting the song once the computer plays it: that is not this phone playing.
        if(yielded)return;
        if(!viaRemote||current==null||!current.source.equals("spotify")||skipping)return;
        // A song Spotify relinked to another id is still ours: it is known by its title until it first plays.
        boolean mine=s.uri.equals(remoteUri)||(!remoteSeen&&!s.title.isEmpty()&&s.title.equalsIgnoreCase(current.title));
        if(!mine){
            if(!remoteSeen)return; // The app still shows the song before ours.
            if(queuedNext>=0&&queuedNext<queue.size()&&s.uri.equals(queue.get(queuedNext).id)){told("Soloist went on to the song set next, "+brief(s.uri)+" \""+s.title+"\"");advanced();remoteUri=s.uri;remoteSeen=true;remotePosition=s.position;remoteAt=SystemClock.elapsedRealtime();return;}
            android.util.Log.i("Sonora","ended spotify, the app moved on");
            told("Soloist plays "+brief(s.uri)+" \""+s.title+"\" in place of "+brief(remoteUri)+", "+position+" of "+duration+" ms in; the song set next was "+(queuedNext>=0&&queuedNext<queue.size()?brief(queue.get(queuedNext).id):"none"));
            if(SoloistRemote.chosen()){
                // A Soloist that leaves song after song as soon as it starts would run through the whole queue.
                long at=SystemClock.elapsedRealtime();
                if(at-strayAt>30000)strays=0;
                strayAt=at;
                if(position<10000&&++strays>3){told("Soloist left four songs in a row, stopped");strays=0;SoloistRemote.pause();fail("soloist_strays");return;}
            }
            // The song Soloist went to is not heard while Sonora puts the right one in its place, and is stopped
            // when what comes next is not Soloist's to play.
            boolean solo=SoloistRemote.chosen();
            if(solo)SoloistBridge.silence(6000);
            ended();
            if(solo&&(current==null||!current.source.equals("spotify")||(!playing&&!loading))){told("what comes next is not Soloist's, it is paused");SoloistRemote.pause();}
            return;
        }
        if(!remoteSeen){told("Soloist has the song, as "+brief(s.uri)+(s.paused?", not sounding yet":", sounding"));SoloistBridge.sound();}
        remoteUri=s.uri;remoteSeen=true;
        boolean now=!s.paused;
        if(now&&loading)android.util.Log.i("Sonora","spotify sounding after "+(SystemClock.elapsedRealtime()-asked)+"ms");
        position=s.position;remotePosition=s.position;remoteAt=SystemClock.elapsedRealtime();
        if(s.duration>0&&s.duration!=duration){duration=s.duration;updateMetadata();}
        // A song the app stops at its very end, with nothing after it, has ended.
        if(!now&&playing&&duration>0&&s.position>=duration-1500){android.util.Log.i("Sonora","ended spotify at its end");told("the song ended, at "+s.position+" of "+duration+" ms");ended();return;}
        // The Spotify app stops for another app's sound by itself; Sonora takes the song up again after it. A pause
        // asked for elsewhere, on the computer or in the Spotify app, looks the same at first, while Spotify's own
        // sound still fades: only sound that goes on after that is another app's.
        if(playing&&!now&&!loading){
            int token=generation;
            main.postDelayed(()->{
                if(token!=generation||current==null||playing||loading||interruptedAt!=0)return;
                if(audio.isMusicActive()||audio.getMode()!=AudioManager.MODE_NORMAL){savePlace();interrupted();}
            },1500);
        }
        boolean changed=playing!=now;playing=now;if(now)loading=false;if(changed){told(now?"sounding, at "+s.position+" ms":"stopped, at "+s.position+" ms");publish(0);}
    }
    /** The generation whose play Spotify accepted, and when it was asked. */
    private int sent=-1;private long asked;
    private boolean wakeSpotify(int key){
        // The Spotify app would pass the key on to whatever plays for the account, this phone's Soloist included.
        if(SoloistRemote.chosen())return false;
        try{getPackageManager().getPackageInfo("com.spotify.music",0);}catch(Exception e){return false;}
        for(int act:new int[]{android.view.KeyEvent.ACTION_DOWN,android.view.KeyEvent.ACTION_UP})
            sendBroadcast(new Intent(Intent.ACTION_MEDIA_BUTTON).setPackage("com.spotify.music").addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES).putExtra(Intent.EXTRA_KEY_EVENT,new android.view.KeyEvent(act,key)));
        return true;
    }
    private void acquireWake(){if(!wake.isHeld())wake.acquire(10*60*1000L);}
    private void releaseWake(){if(wake.isHeld())wake.release();}
    private void ended(){
        WriteBack.finished(this,current,duration);Scrobbler.ended(this);
        if(repeat==2){playCurrent();return;}
        if(!atEnd()){remember();index=upcoming();playCurrent();return;}
        // The queue is played through before its similar songs were found: they are waited for.
        if(takeStaged()){remember();index=upcoming();playCurrent();return;}
        if(radioSeed!=null&&radioFails<3){extendRadio(null,()->{if(takeStaged()||!atEnd()){remember();index=upcoming();playCurrent();}else finish();});return;}
        finish();
    }
    private void finish(){
        playing=false;loading=false;position=duration;releaseWake();unfocus();publish(0);
        stopForeground(STOP_FOREGROUND_DETACH);foreground=false;
    }
    /**
     * A press of next or previous shows the new song at once and silences the old one, but starts the song only
     * when the presses stop, so a run of presses sends no play for the songs passed over.
     */
    private static final long SKIP_SETTLE=600;
    private boolean skipping;
    private boolean skippedOn;
    /** The presses have stopped: the song starts, and after a press of next the similar songs are found anew for it. */
    private final Runnable settle=()->{playCurrent();if(skippedOn){skippedOn=false;refreshRadio();}};
    private void skip(int direction){android.util.Log.i("Sonora","skip "+direction);
        if(queue.isEmpty())return;
        if(direction<0&&position>leadIn()+3000&&!skipping){seekTo(0);return;}
        if(!skipping)silence();
        skipping=true;generation++;
        // Next on the queue's last song goes on to the similar songs found for it, as the song's end does.
        if(direction>0&&atEnd())takeStaged();
        if(direction>0){remember();index=upcoming();skippedOn=true;}else index=previous();
        current=queue.get(index);position=0;duration=current.duration;playing=false;loading=true;
        updateMetadata();publish(0);
        main.removeCallbacks(settle);main.postDelayed(settle,SKIP_SETTLE);
    }
    /** Stops what plays now, at once: a Spotify song is paused in the app directly, not over the network. */
    private void silence(){
        if(current==null)return;
        if(current.source.equals("spotify")&&(playing||loading)){wakeSpotify(android.view.KeyEvent.KEYCODE_MEDIA_PAUSE);}
        else if(pagePlays)video("pause");
        else if(streamed!=null)streamed.pause();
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
    /** The first song of the queue the user picked. Similar songs join the queue once few of its songs are left to
     *  play, as on the computer: a song's own station for a queue of one song, where a press of next looks them up
     *  anew, and for a list a blend of the stations of a few of its songs. */
    private Track radioSeed,radioFrom;
    /** The YouTube Music song the station runs on: the seed itself, or its like there when it is from elsewhere. */
    private String radioId;
    /** The similar songs Sonora added by itself, by key, so a new look-up can take back those not played yet. */
    private final java.util.Set<String> radioAdded=new java.util.HashSet<>();
    private int endChecks;
    /** How few songs may be left to play before more similar songs are asked for, as on the computer. */
    private static final int LOOKAHEAD=10;
    /** How many of a list's songs seed one stretch of its blended station, and how many seed it in all. */
    private static final int BLEND_WIDTH=3,BLEND_SEEDS=24;
    /** The songs a list's station is blended from, picked at random, and the one its next stretch starts at; null
     *  for a queue of one song. */
    private List<Track> blendSeeds;private int blendAt;
    private void pickSeeds(){
        blendSeeds=null;blendAt=0;if(queue.size()<2)return;
        List<Track> all=new ArrayList<>(queue);java.util.Collections.shuffle(all);
        blendSeeds=new ArrayList<>(all.subList(0,Math.min(BLEND_SEEDS,all.size())));
    }
    /** How many songs are left to play after this one. */
    private int ahead(){
        return queue.size()-1-index;
    }
    private boolean runsLow(){return repeat!=1&&ahead()<LOOKAHEAD;}
    /** The YouTube Music song a station of `from` runs on: the song itself, or its like there when it is from
     *  elsewhere, as Spotify gives an app of the user's own no station and a file has none. A file with no artist
     *  named is not looked for. Off the main thread. */
    private static String tubeId(Track from) throws Exception{
        if(from.source.equals("youtube"))return from.id;
        String who=from.artist.trim();
        if(from.title.trim().isEmpty()||who.isEmpty()||who.startsWith("<"))return null;
        for(Track t:YouTubeSearch.search(from.title.trim()+" "+who))if(t.source.equals("youtube"))return t.id;
        return null;
    }
    /** One stretch of the station of the YouTube Music song `id`; `more` takes its continuation. */
    private static List<Track> station(String id,String continuation,String[] more) throws Exception{
        JSONObject data=new JSONObject().put("id",id);if(continuation!=null)data.put("continuation",continuation);
        long session=YouTubeAccount.live;if(session!=0)data.put("session",session);
        JSONObject r;try{r=NativeBridge.INSTANCE.call("yt_radio",data);}catch(Exception e){if(session==0)throw e;data.remove("session");r=NativeBridge.INSTANCE.call("yt_radio",data);}
        if(more!=null)more[0]=r.isNull("continuation")?null:r.optString("continuation",null);
        return YouTubeAccount.tracks(r.getJSONArray("tracks"));
    }
    /** Deals the songs of `lanes` out in turn, first of each, then second of each, each song once. */
    private static List<Track> deal(List<List<Track>> lanes){
        List<Track> dealt=new ArrayList<>();java.util.Set<String> seen=new java.util.HashSet<>();
        for(int i=0;;i++){boolean any=false;for(List<Track> lane:lanes)if(i<lane.size()){any=true;Track t=lane.get(i);if(seen.add(t.key()))dealt.add(t);}if(!any)return dealt;}
    }
    private final List<Track> radioStaged=new ArrayList<>();
    /** Whether the song playing is the last the queue will play by itself. */
    private boolean atEnd(){
        if(repeat==1)return false;
        return index+1>=queue.size();
    }
    /** Moves the similar songs kept aside into the queue; false when there are none. */
    private boolean takeStaged(){
        if(radioStaged.isEmpty())return false;
        queue.addAll(radioStaged);radioStaged.clear();upcoming=-1;publish(0);return true;
    }
    private String radioNext;
    private boolean radioPending;
    private int radioToken,radioFails;
    private Runnable radioAfter;
    private void endRadio(){radioToken++;radioSeed=null;radioFrom=null;radioId=null;radioNext=null;radioPending=false;radioFails=0;radioAfter=null;radioStaged.clear();radioAdded.clear();heard.clear();shuffled.clear();blendSeeds=null;blendAt=0;}
    /** After a press of next in a queue of one song: the similar songs not played yet give way to those of the
     *  song now playing. A list keeps its blend. */
    private void refreshRadio(){
        if(blendSeeds!=null||radioSeed==null||repeat==1||current==null||!YouTubeAccount.signedIn(this))return;
        radioToken++;radioPending=false;radioAfter=null;radioFrom=null;radioId=null;radioNext=null;radioFails=0;
        extendRadio(null,null,true);
    }
    /**
     * Adds the station's next stretch to the queue: YouTube's own continuation while it has one, otherwise the
     * station of the last song queued, as Spotify's station is served in one piece. Without a station at all the
     * songs the seed was picked among follow it, as before.
     */
    private void extendRadio(List<Track> fallback,Runnable after){extendRadio(fallback,after,false);}
    private void extendRadio(List<Track> fallback,Runnable after,boolean fresh){
        if(radioPending){if(after!=null)radioAfter=after;return;}
        if(radioSeed==null){if(after!=null)after.run();return;}
        // A radio station plays on by itself; no songs like it are looked for.
        if(current!=null&&current.source.equals(Radio.SOURCE)){if(after!=null)after.run();return;}
        boolean blend=blendSeeds!=null&&!fresh;
        // A list's station ends once every seed picked for it has had its stretch.
        if(blend&&blendAt>=blendSeeds.size()){if(after!=null)after.run();return;}
        List<Track> round=blend?new ArrayList<>(blendSeeds.subList(blendAt,Math.min(blendAt+BLEND_WIDTH,blendSeeds.size()))):null;
        radioPending=true;int token=radioToken;boolean tube=YouTubeAccount.signedIn(this);
        Track from=radioNext!=null&&radioFrom!=null?radioFrom:current!=null?current:lastStationSong();String continuation=blend?null:radioNext,station=!blend&&radioNext!=null?radioId:null;
        radioWorker.execute(()->{
            List<Track> found=new ArrayList<>();String next=null,on=station;
            try{
                // Signed out of YouTube Music no station is asked of it: what was handed over follows instead.
                if(tube&&round!=null){
                    List<List<Track>> lanes=new ArrayList<>();
                    for(Track seed:round)try{
                        String id=tubeId(seed);if(id==null)continue;
                        List<Track> lane=station(id,null,null);lane.removeIf(t->t.id.equals(id)||t.title.equalsIgnoreCase(seed.title));lanes.add(lane);
                    }catch(Exception e){android.util.Log.w("Sonora","radio seed "+SyncDiagnostics.code(e));}
                    found=deal(lanes);
                }else if(tube){
                    if(on==null)on=tubeId(from);
                    if(on!=null){String[] more=new String[1];found=station(on,continuation,more);next=more[0];}
                }
            }catch(Exception e){android.util.Log.w("Sonora","radio "+SyncDiagnostics.code(e));}
            // An Apple Music song with no YouTube station to follow it is followed by Apple's own station for it.
            if(found.isEmpty()&&round==null&&from!=null&&from.source.equals("applemusic")&&WebAccount.signedIn(this,"applemusic"))
                try{found=WebMusic.station(this,from.id,"radio"+token);}catch(Exception e){android.util.Log.w("Sonora","apple station "+SyncDiagnostics.code(e));}
            // A Deezer song is followed by Deezer's own mix for it, as on the desktop.
            if(found.isEmpty()&&round==null&&from!=null&&from.source.equals("deezer")&&WebAccount.signedIn(this,"deezer"))
                try{found=WebMusic.deezerRadio(this,from.id);}catch(Exception e){android.util.Log.w("Sonora","deezer mix "+SyncDiagnostics.code(e));}
            // A song from the listener's Jellyfin is followed by the server's own Instant Mix for it.
            if(found.isEmpty()&&round==null&&from!=null&&from.source.equals("jellyfin")&&MediaServer.ready(this,"jellyfin"))
                try{found=MediaServer.mix(this,from);}catch(Exception e){android.util.Log.w("Sonora","jellyfin mix "+SyncDiagnostics.code(e));}
            List<Track> got=found;String more=next,ran=on;
            main.post(()->{
                if(token!=radioToken)return;
                radioPending=false;
                // A new look-up takes the place of the similar songs not played yet, once it has found some.
                if(fresh&&!got.isEmpty()&&queuedNext<0){
                    List<Integer> removed=new ArrayList<>();
                    for(int i=queue.size()-1;i>index;i--){String key=queue.get(i).key();if(radioAdded.contains(key)&&!heard.contains(key)){queue.remove(i);removed.add(i);}}
                    radioStaged.clear();if(!removed.isEmpty())moved(removed);
                }
                java.util.Set<String> have=new java.util.HashSet<>();for(Track t:queue)have.add(t.key());for(Track t:radioStaged)have.add(t.key());
                have.addAll(heard);
                // The stand-in for a song from elsewhere is that song again, and is left out.
                boolean other=round==null&&!from.source.equals("youtube");
                int added=0;for(Track t:got){if(other&&(t.id.equals(ran)||t.title.equalsIgnoreCase(from.title)))continue;if(have.add(t.key())){radioStaged.add(t);radioAdded.add(t.key());added++;}}
                if(added==0&&fallback!=null)for(Track t:fallback)if(have.add(t.key())){radioStaged.add(t);radioAdded.add(t.key());added++;}
                if(round!=null)blendAt+=round.size();
                else{radioFrom=more!=null?from:null;radioNext=more;radioId=more!=null?ran:null;}
                // What was found shows in the queue at once, after the songs already there.
                if(added>0)takeStaged();
                android.util.Log.i("Sonora","radio "+(round!=null?"blend":fresh?"fresh":"station")+" +"+added+", "+ahead()+" ahead");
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
    private int step(int direction){
        // A shuffle lays the queue out in the order it plays in, so the next song is the next one down.
        return (index+direction+queue.size())%queue.size();
    }
    /**
     * In a Spotify song's last half minute, sets the next Spotify song in the Spotify app's own queue, so
     * the app moves on by itself and crossfades as the account's settings say.
     */
    private void maybeQueue(){
        if(!playing||loading||current==null||!current.source.equals("spotify")||queuedNext>=0||queuePending)return;
        if(repeat==2||queue.size()<2||duration<=0||duration-position>30000||duration-position<FADE+2000)return;
        if(index+1>=queue.size()&&repeat!=1)return;
        int next=upcoming();Track to=queue.get(next);
        if(!to.source.equals("spotify"))return;
        queuePending=true;int token=generation;
        if(!viaRemote){queuePending=false;queuedNext=-2;return;}
        if(SoloistRemote.chosen()){
            // Spotify's queue keeps a song set for an end that never came, as when another song was picked first. It
            // plays before anything set now, so nothing is added behind it: it is followed when it is the song wanted,
            // and replaced when it comes up otherwise.
            String held=SoloistRemote.lined();
            if(!held.isEmpty()){
                queuePending=false;
                if(held.equals(to.id)){told(brief(to.id)+" is next in Spotify's queue already");queuedNext=next;}
                else{
                    // Said once for a song, though it is looked at again with every tick of its last half minute.
                    String said=held+" "+to.id;
                    if(!said.equals(heldSaid)){heldSaid=said;told("Spotify's queue still holds "+brief(held)+" next, "+brief(to.id)+" is not added behind it");}
                    queuedNext=-2;
                }
                return;
            }
        }
        told("sets "+brief(to.id)+" \""+to.title+"\" next");
        SpotifyRemote.queue(to.id,queued->{told(queued?"the next song was set":"the next song was not set");queuePending=false;if(token==generation&&queued&&upcoming==next)queuedNext=next;else if(token==generation&&!queued)queuedNext=-2;});
    }
    private static final long READY_EVERY=20000;
    /** The Spotify app moved on to the song Sonora set next: follow it without sending a play. */
    private void advanced(){
        remember();index=queuedNext;queuedNext=-1;upcoming=-1;generation++;
        current=queue.get(index);position=0;duration=current.duration;playing=true;loading=false;
        new Library(this).record(current);WriteBack.started(this,current);Scrobbler.began(this,current,0);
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
        if(index+1>=queue.size()&&repeat!=1)return;
        int next=upcoming();Track to=queue.get(next);
        // Only YouTube fades into YouTube. A Spotify song waits for the YouTube song to end: starting the Spotify
        // app takes a few seconds, and fading out over them cut the YouTube song short.
        if(!to.source.equals("youtube"))return;
        remember();
        int token=++generation;index=next;current=to;position=0;duration=to.duration;upcoming=-1;readyChecked=SystemClock.elapsedRealtime()-READY_EVERY+5000;
        new Library(this).record(current);WriteBack.started(this,current);Scrobbler.began(this,current,0);
        playing=true;loading=false;unfocus();
        video("crossfade",FADE);
        updateMetadata();publish(0);
    }
    /** An announcement often comes in two parts a moment apart: the song waits this long before it goes on, so it
     *  does not start between them only to stop again. */
    private static final long RESUME_AFTER=900;
    private final Runnable resumeSoon=()->{if(resumeOnFocus){resumeOnFocus=false;resume();}};
    private void pause(){pause(false);}
    /** `held` keeps the audio focus and the notification, for a pause that another app's short sound asked for. */
    private void pause(boolean held){
        resumeOnFocus=false;interruptedAt=0;savePlace();
        if(skipping){main.removeCallbacks(settle);skipping=false;playing=false;loading=false;releaseWake();publish(0);return;}
        if(current!=null&&pagePlays){video("pause");main.removeCallbacks(parkLater);main.postDelayed(parkLater,PARK_AFTER);playing=false;loading=false;releaseWake();publish(0);return;}
        if(loading){generation++;dropAhead();releaseMedia();}
        if(streamed!=null)streamed.pause();
        if(media!=null)try{media.pause();}catch(IllegalStateException ignored){}
        // The pause key reaches the app on this phone when its App Remote is not there to ask.
        // This phone's Soloist is paused whether or not it had taken the song yet: a play still on its way would sound otherwise.
        if(current!=null&&current.source.equals("spotify")){told("pause");if(!((viaRemote||SoloistRemote.chosen())&&SpotifyRemote.pause()))wakeSpotify(android.view.KeyEvent.KEYCODE_MEDIA_PAUSE);}
        playing=false;loading=false;releaseWake();if(!held)unfocus();publish(0);
        if(foreground&&!held){stopForeground(STOP_FOREGROUND_DETACH);foreground=false;}
    }
    private void resume(){
        yielded=false;interruptedAt=0;main.removeCallbacks(parkLater);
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
            // A Soloist stopped for having been silent is started again for the song, as for one that starts, and not
            // passed over for the Spotify app.
            else if(SpotifyRemote.ready()&&!(!SoloistRemote.chosen()&&SoloistService.wanted(this)&&Soloist.startable(this))){
                // The song is played again from its place: the app may have moved on to something else meanwhile.
                int token=generation;loading=true;long at=position;remoteAsking=true;
                SpotifyRemote.play(current.id,at,took->{if(token!=generation)return;remoteAsking=false;if(took){viaRemote=true;remoteSeen=false;remoteUri=current.id;soloFocus();}else{startAt=at;playCurrent();}});
            }
            // An app that has let our song go (it was closed, or played something else) gets it again from its place.
            else{startAt=position;playCurrent();}
            publish(0);return;
        }
        if(!takeFocus()){fail("audio_focus");return;}
        acquireWake();
        // A fetched song's sound that was let go starts again where it was.
        boolean again=(current.source.equals("youtube")||current.source.equals("deezer"))&&position>0&&(duration<=0||position<duration-1000);
        if(streamed!=null){if(duration>0&&position>=duration)streamed.seek(0);streamed.play();playing=true;}
        else if(media!=null){try{if(position>=duration)media.seekTo(0);media.start();playing=true;}catch(IllegalStateException e){if(again)startAt=position;playCurrent();}}
        else{if(again)startAt=position;playCurrent();}
        publish(0);
    }
    private void seekTo(long value){
        if(current==null||loading)return;
        long p=Math.max(0,value);
        if(duration>0)p=Math.min(duration,p);position=p;Scrobbler.moved(this,p);
        if(pagePlays){if(parked>=0)parked=p;else video("seek");publish(0);return;}
        if(current.source.equals("spotify")){if(viaRemote&&SpotifyRemote.seek(p)){remotePosition=p;remoteAt=SystemClock.elapsedRealtime();}}
        else if(streamed!=null)streamed.seek(p);
        else if(media!=null)try{media.seekTo(p,MediaPlayer.SEEK_CLOSEST);}catch(IllegalStateException ignored){}
        publish(0);
    }
    private void fail(String reason){android.util.Log.w("Sonora","fail "+reason);
        // A song Sonora gives up on must not go on sounding from this phone's Soloist with nothing here to stop it.
        if(current!=null&&current.source.equals("spotify")&&SoloistRemote.chosen()){told("gives up on the song: "+reason);SoloistRemote.pause();}
        // A Spotify song's failure says where this phone's Soloist stood, since that decides who was asked to play it.
        String detail=current!=null&&current.source.equals("spotify")&&Soloist.installed(this)
            ?reason+";soloist="+Soloist.state()+",running="+Soloist.running()+",api="+(Soloist.apiPort()>0)+",connected="+SoloistRemote.ready()+",wanted="+SoloistService.wanted(this):reason;
        SyncDiagnostics.record(this,"playback",current==null?"none":current.source,detail,-1,"play");
        generation++;playing=false;loading=false;dropAhead();releaseMedia();releaseWake();unfocus();
        video("close");
        // A Soloist the user runs here but has not signed in is why its song did not play.
        boolean unsigned=reason.equals("spotify_remote_unavailable")&&Soloist.running()&&Soloist.state()==Soloist.State.WAITING_LOGIN;
        publish(reason.endsWith("spotify_app_offline")?R.string.spotify_open_app:unsigned?Soloist.loginText(this):R.string.playback_error);
        if(foreground){stopForeground(STOP_FOREGROUND_DETACH);foreground=false;}
    }
    private final Runnable tick=new Runnable(){@Override public void run(){
        if((playing||loading)&&current!=null)acquireWake();
        // Similar songs are looked up while the queue's last song plays, so they are ready when it ends.
        if(radioSeed!=null&&!radioPending&&radioFails<3&&radioStaged.isEmpty()&&(playing||loading)&&++endChecks%4==0&&(blendSeeds==null||blendAt<blendSeeds.size())&&runsLow())extendRadio(null,null);
        if(media!=null&&playing)try{position=media.getCurrentPosition();}catch(IllegalStateException ignored){}
        if(streamed!=null&&playing)position=streamed.position();
        long tickNow=SystemClock.elapsedRealtime();
        if((playing||loading)&&tickNow-savedAt>10000)savePlace();
        if(viaRemote&&playing&&current!=null&&current.source.equals("spotify"))position=Math.min(duration>0?duration:Long.MAX_VALUE,remotePosition+tickNow-remoteAt);
        Scrobbler.tick(PlaybackService.this,current,playing&&!loading&&!skipping,position,duration);
        skipSections();
        maybeQueue();
        maybeFade();
        maybeAhead();
        // While nothing plays, every change goes out through publish(), so the tick tells no one anything and slows
        // down. While a song plays, the system's media controls run the clock themselves and hear of it now and then.
        if(playing||loading||skipping){
            if(tickNow-sessionAt>=5000){sessionAt=tickNow;updateSession();}
            if(watched)sendBroadcast(new Intent(UPDATE).setPackage(getPackageName()));
            if(lit)SonoraWidget.update(PlaybackService.this);
        }
        if(!idleOutOfSight())stillSince=0;else if(stillSince==0)stillSince=tickNow;
        if(closes(stillSince>0,stillSince,tickNow)){
            // The clock goes on ticking: a service something still holds is not ended by this, and onDestroy
            // takes the tick away when it is.
            stillSince=0;close("paused and out of sight for "+CLOSE_AFTER/60000+" minutes");
        }
        main.postDelayed(this,playing||loading||skipping?500:3000);
    }};
    private long statusAsked,sessionAt;
    // ---- SponsorBlock ----------------------------------------------------------------------------
    /** The YouTube song whose marked sections are known or asked for, and those sections once they are known. */
    private String skipFor;private List<SponsorBlock.Section> skipSections;
    /** The section last skipped and when: a skip is tried once, until playback has left the section. */
    private int skipped=-1;private long skippedAt;
    /** Seeks over the sections SponsorBlock marks in a YouTube song. The lookup never holds playback up. */
    private void skipSections(){
        if(current==null||!current.source.equals("youtube")||!SponsorBlock.on(this)){skipFor=null;skipSections=null;skipped=-1;return;}
        if(!current.id.equals(skipFor)){
            String video=current.id;skipFor=video;skipSections=null;skipped=-1;
            SponsorBlock.find(video,(id,found)->main.post(()->{if(id.equals(skipFor)){skipSections=found;if(!found.isEmpty())android.util.Log.i("Sonora","sponsorblock marks "+found.size()+" in "+id);}}));
        }
        if(skipSections==null||!playing||loading||skipping||duration<=0)return;
        int at=-1;
        for(int i=0;i<skipSections.size();i++){SponsorBlock.Section s=skipSections.get(i);if(s.fits(duration)&&position>=s.start&&position<s.end){at=i;break;}}
        if(at<0){skipped=-1;return;}
        long now=SystemClock.elapsedRealtime();
        if(at==skipped&&now-skippedAt<5000)return;
        // Sections that touch are passed in one go, but only those marked on this recording.
        long end=skipSections.get(at).end;
        for(int i=at+1;i<skipSections.size();i++){SponsorBlock.Section s=skipSections.get(i);if(s.start>end)break;if(s.fits(duration))end=Math.max(end,s.end);}
        end=Math.min(end,duration);
        if(end<=position)return;
        skipped=at;skippedAt=now;
        android.util.Log.i("Sonora","sponsorblock skips "+position+" to "+end+" of "+duration);
        // A section that runs to the end of the song ends it, as the song's own end does.
        if(end>=duration-1000){if(!join())ended();}else seekTo(end);
    }
    /** Where the music starts when a skipped section opens the song, so that previous goes back a song right after
     *  that skip and does not start the song over for ever. */
    private long leadIn(){
        if(skipSections==null||current==null||!current.id.equals(skipFor)||duration<=0)return 0;
        long end=-1;
        for(SponsorBlock.Section s:skipSections){if(!s.fits(duration))continue;if(s.start>(end<0?SponsorBlock.OPENING:end))break;end=Math.max(end,s.end);}
        return end<0?0:Math.min(end,duration);
    }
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
    private Library likes;
    private Library likes(){if(likes==null)likes=new Library(this);return likes;}
    /** The cover of the song playing, for a car and the lock screen, and the song it belongs to. */
    private android.graphics.Bitmap cover;private String coverOf="";
    private void updateMetadata(){
        if(current==null)return;
        Track song=current;String key=song.key();
        if(!key.equals(coverOf)){
            // The cover is read behind, and the song is told again once it is there.
            coverOf=key;cover=null;
            Thread reader=new Thread(()->{
                android.graphics.Bitmap found=Artwork.bitmap(this,song);if(found==null)return;
                int side=Math.max(found.getWidth(),found.getHeight());
                android.graphics.Bitmap sized=side>512?android.graphics.Bitmap.createScaledBitmap(found,found.getWidth()*512/side,found.getHeight()*512/side,true):found;
                main.post(()->{if(key.equals(coverOf)&&current!=null){cover=sized;updateMetadata();}});
            },"cover");reader.setDaemon(true);reader.start();
        }
        MediaMetadata.Builder data=new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE,song.title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST,song.artist).putString(MediaMetadata.METADATA_KEY_ALBUM,song.album)
            .putLong(MediaMetadata.METADATA_KEY_DURATION,duration);
        if(cover!=null)data.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART,cover);
        if(song.artwork!=null&&song.artwork.startsWith("http")){data.putString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI,song.artwork);data.putString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI,song.artwork);}
        session.setMetadata(data.build());
    }
    /** What the media session and the notification last showed. The system moves a playing song's time on by
     *  itself, so the progress Sonora reports every second only reaches them when something else changes. */
    private int sessionState=-1;private long sessionShownAt,sessionPosition;private String notified="",sessionKeys="";
    private void updateSession(){
        int state=loading?PlaybackState.STATE_BUFFERING:playing?PlaybackState.STATE_PLAYING:PlaybackState.STATE_PAUSED;
        long now=SystemClock.elapsedRealtime(),expected=sessionPosition+(sessionState==PlaybackState.STATE_PLAYING?now-sessionShownAt:0);
        boolean liked=current!=null&&likes().favorite(current);String keys=shuffle+"|"+repeat+"|"+liked;
        if(state==sessionState&&Math.abs(position-expected)<1500&&keys.equals(sessionKeys))return;
        sessionState=state;sessionShownAt=now;sessionPosition=position;sessionKeys=keys;
        long actions=PlaybackState.ACTION_PLAY|PlaybackState.ACTION_PAUSE|PlaybackState.ACTION_PLAY_PAUSE|PlaybackState.ACTION_SKIP_TO_NEXT|PlaybackState.ACTION_SKIP_TO_PREVIOUS|PlaybackState.ACTION_SEEK_TO|PlaybackState.ACTION_STOP
            |PlaybackState.ACTION_PLAY_FROM_MEDIA_ID|PlaybackState.ACTION_PLAY_FROM_SEARCH|PlaybackState.ACTION_SKIP_TO_QUEUE_ITEM;
        session.setPlaybackState(new PlaybackState.Builder().setActions(actions).setState(state,position,playing?1:0,now).setActiveQueueItemId(index)
            .addCustomAction(new PlaybackState.CustomAction.Builder("shuffle",getString(R.string.shuffle),shuffle?R.drawable.auto_shuffle_on:R.drawable.up_shuffle).build())
            .addCustomAction(new PlaybackState.CustomAction.Builder("like",getString(liked?R.string.unfavorite:R.string.favorite),liked?R.drawable.up_heart_filled:R.drawable.up_heart).build())
            .addCustomAction(new PlaybackState.CustomAction.Builder("repeat",getString(R.string.repeat),repeat==2?R.drawable.up_repeat_one:repeat==1?R.drawable.auto_repeat_on:R.drawable.up_repeat).build())
            .build());
    }
    /** The queue a car lists, told again only when its songs or the place in it changed. */
    private String queueShown="";
    private void updateQueue(){
        StringBuilder mark=new StringBuilder().append(queue.size()).append('@').append(index);
        if(!queue.isEmpty())mark.append(queue.get(0).key()).append(queue.get(queue.size()-1).key());
        if(mark.toString().equals(queueShown))return;
        boolean moved=!queueShown.isEmpty();queueShown=mark.toString();
        // The place alone changing only needs the state told again, which the caller does.
        int from=Math.max(0,index-20),to=Math.min(queue.size(),index+80);
        List<MediaSession.QueueItem> items=new ArrayList<>();
        for(int i=from;i<to;i++){Track t=queue.get(i);
            android.media.MediaDescription.Builder d=new android.media.MediaDescription.Builder().setMediaId(t.key()).setTitle(t.title).setSubtitle(t.artist);
            if(t.artwork!=null&&t.artwork.startsWith("http"))d.setIconUri(Uri.parse(t.artwork));
            items.add(new MediaSession.QueueItem(d.build(),i));}
        session.setQueue(items);session.setQueueTitle(getString(R.string.queue));
        if(moved)sessionState=-1;
    }
    private void publish(int error){
        SoloistBridge.block(current!=null&&!current.source.equals("spotify")&&(playing||loading));
        updateQueue();updateSession();
        String shown=(current==null?"":current.key()+"|"+current.title+"|"+current.artist)+"|"+(playing||loading);
        if(!shown.equals(notified)){notified=shown;Notification made=notification();getSystemService(NotificationManager.class).notify(NOTIFICATION,made);shows(made);}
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
        Scrobbler.ended(this);
        if(forgotten)forget();else savePlace();
        video("destroy");generation++;main.removeCallbacksAndMessages(null);dropAhead();releaseMedia();DeezerAudio.sweep(this);Tuning.release();
        releaseWake();unfocus();unregisterReceiver(unplugged);unregisterReceiver(screen);SpotifyRemote.listen(null);SpotifyRemote.disconnect();session.setActive(false);session.release();
        playing=false;loading=false;active=null;current=null;position=0;duration=0;stopForeground(STOP_FOREGROUND_REMOVE);showsNone();
        SoloistBridge.block(false);
        sendBroadcast(new Intent(UPDATE).setPackage(getPackageName()));SonoraWidget.refresh(this);super.onDestroy();
    }
    /** The session a car steers. The car's own service binds here, which keeps this one alive while it is. */
    MediaSession.Token token(){return session.getSessionToken();}
    private final IBinder held=new Binder();
    @Override public IBinder onBind(Intent intent){carBound=true;return held;}
    // Android calls onBind once for the car's service and hands the same binder out after that, so a car that
    // comes back is only heard of through onRebind, which it calls when onUnbind answered true.
    @Override public boolean onUnbind(Intent intent){carBound=false;return true;}
    @Override public void onRebind(Intent intent){carBound=true;}
    /** Swiping Sonora away from the recent apps stops what plays and closes the player, and nothing of it is kept:
     *  Sonora opens the next time with no song waiting. */
    @Override public void onTaskRemoved(Intent root){
        super.onTaskRemoved(root);
        // The car shows and steers the player by itself, with no window of Sonora's: it keeps it.
        if(carBound)return;
        main.removeCallbacks(resumeSoon);resumeOnFocus=false;interruptedAt=0;
        if(playing||loading||skipping)pause();
        // At once, and written through: Android often ends the app right after this, before onDestroy.
        forgotten=true;forget();close("swiped away");
    }
    /** Set when Sonora was swiped away: the player then ends without keeping the song, its place and the queue. */
    private boolean forgotten;
    private void forget(){getSharedPreferences("playback",0).edit().clear().commit();getSharedPreferences("playback_queue",0).edit().clear().commit();placeStamp="";}
    /** Android asks for memory back: what a paused player can do without is let go. */
    @Override public void onTrimMemory(int level){
        super.onTrimMemory(level);
        // The window going out of sight is not a want of memory; the window lets its own pictures go then.
        if(level<TRIM_MEMORY_RUNNING_LOW||level==TRIM_MEMORY_UI_HIDDEN)return;
        Artwork.trim();
        if(!playing&&!loading&&!skipping){dropAhead();park();android.util.Log.i("Sonora","memory let go at trim level "+level);}
    }
}
