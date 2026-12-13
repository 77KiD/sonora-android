package org.sonora.personal;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

/**
 * Keeps this phone's Soloist running in the foreground. Soloist finds the Spotify app and is found by it over the
 * local network, so the service lets multicast in while it runs. Wi-Fi is held awake only while Soloist sounds, and a
 * Soloist that has not sounded for a quarter of an hour is stopped, where the listener lets it be: a Spotify song
 * played in Sonora starts it again.
 *
 * Android wants a notification of every service in the foreground. While the player shows its own, Soloist's is that
 * one too, as services of one app may share one, so a song played by Soloist shows one notification and not two.
 */
public final class SoloistService extends Service implements Soloist.Listener {
    static final String STOP="org.sonora.personal.SOLOIST_STOP";
    static final String CHANNEL="soloist";
    private static final int OWN=7;
    /** With no sound for this long, a Soloist that is signed in is stopped. */
    static final long IDLE=15*60000L;
    /** Wi-Fi is let sleep this long after the sound stops: not between two songs. */
    private static final long LINGER=30000L;
    private static volatile SoloistService alive;
    private final Handler main=new Handler(Looper.getMainLooper());
    private WifiManager.MulticastLock multicast;
    private WifiManager.WifiLock wifi;
    /** Keeps the phone awake for the short wait before Wi-Fi is let sleep, so a screen turned off right after a
     *  pause does not leave Wi-Fi held awake until something else wakes the phone. */
    private PowerManager.WakeLock linger;
    /** Since when a signed-in Soloist has sounded nothing, on the elapsed clock, or 0. */
    private long silentSince;
    private static final String IDLE_CHECK="org.sonora.personal.SOLOIST_IDLE";
    /** What the notification says of a build in its last week, or null. */
    private volatile String expiring;
    /** Whether the notification is the player's, and whether the two timers below wait. Main thread only. */
    private boolean shared,sleepWaits,idleWaits;

    private static final String PREFS="soloist",WANTED="wanted",IDLE_STOP="idle_stop";
    /** Started by the user, who then wants Soloist to play this phone's Spotify songs until they stop it. */
    static void start(Context context){
        context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).edit().putBoolean(WANTED,true).apply();
        again(context);
    }
    /** Whether Soloist may be started again for a song after it stopped by itself, or with an update: yes for one that
     *  is set up, until the user stops it. */
    static boolean wanted(Context context){return context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).getBoolean(WANTED,true);}
    static void again(Context context){context.startForegroundService(new Intent(context,SoloistService.class));}
    static void stop(Context context){context.startService(new Intent(context,SoloistService.class).setAction(STOP));}
    /** Whether a Soloist that sounds nothing is stopped after {@link #IDLE}. */
    static boolean idleStop(Context context){return context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).getBoolean(IDLE_STOP,true);}
    static void idleStop(Context context,boolean on){
        context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).edit().putBoolean(IDLE_STOP,on).apply();
        SoloistService s=alive;if(s!=null)s.main.post(s::settle);
    }
    /** The player put its notification up or took it down. */
    static void playback(){SoloistService s=alive;if(s!=null)s.main.post(s::attach);}

    @Override public void onCreate(){
        super.onCreate();
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CHANNEL,getString(R.string.soloist_phone),NotificationManager.IMPORTANCE_LOW));
        alive=this;Soloist.listen(this);
    }

    @Override public int onStartCommand(Intent intent,int flags,int startId){
        attach();
        // The alarm set for a long silence: it runs while the phone sleeps, which a timer in the app does not.
        if(intent!=null&&IDLE_CHECK.equals(intent.getAction())){
            if(!Soloist.running()&&Soloist.state()==Soloist.State.STOPPED)stopSelf();else idle.run();
            return START_NOT_STICKY;
        }
        if(intent!=null&&STOP.equals(intent.getAction())){getSharedPreferences(PREFS,MODE_PRIVATE).edit().putBoolean(WANTED,false).apply();new Thread(()->{Soloist.stop();stopSelf();},"soloist-stop").start();return START_NOT_STICKY;}
        WifiManager manager=getApplicationContext().getSystemService(WifiManager.class);
        if(multicast==null&&manager!=null){multicast=manager.createMulticastLock("sonora-soloist");multicast.setReferenceCounted(false);}
        if(wifi==null&&manager!=null){wifi=manager.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF,"sonora-soloist");wifi.setReferenceCounted(false);}
        if(linger==null){linger=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"sonora:soloist-linger");linger.setReferenceCounted(false);}
        new Thread(()->{
            try{
                // In its last week the notification says how long the build has left, so it is downloaded again in time.
                String version=Soloist.version(this);int left=Soloist.daysLeft(version);
                expiring=left>=0&&left<=7?getString(R.string.soloist_phone_state_ready,Soloist.shortVersion(version),left):null;
                Soloist.start(this);
            }
            catch(Exception e){Soloist.note("cannot start: "+e);stopSelf();}
        },"soloist-start").start();
        settle();
        return START_NOT_STICKY;
    }

    /** Puts the service in the foreground under the player's notification while there is one, and under its own
     *  otherwise. Asking for another notification than before takes the earlier one away, unless another service
     *  still holds it. Main thread. */
    private void attach(){
        Notification player=PlaybackService.shown();
        try{
            if(player!=null){if(!shared){foreground(PlaybackService.NOTIFICATION,player);shared=true;}}
            else{foreground(OWN,notification());shared=false;}
        }catch(RuntimeException e){
            Soloist.note("notification: "+e);
            // Its own is always allowed to stand.
            if(player!=null)try{foreground(OWN,notification());shared=false;}catch(RuntimeException again){Soloist.note("notification: "+again);}
        }
    }
    private void foreground(int id,Notification shown){
        if(android.os.Build.VERSION.SDK_INT>=29)startForeground(id,shown,ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        else startForeground(id,shown);
    }

    private Notification notification(){
        PendingIntent open=PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop=PendingIntent.getService(this,1,new Intent(this,SoloistService.class).setAction(STOP),PendingIntent.FLAG_IMMUTABLE);
        int text=Soloist.state()==Soloist.State.WAITING_LOGIN?R.string.soloist_phone_state_login:R.string.soloist_phone_notification;
        String soon=expiring,body=soon!=null&&Soloist.state()!=Soloist.State.WAITING_LOGIN?soon:getString(text);
        String title=getString(R.string.soloist_phone_notification);
        Notification.Builder made=new Notification.Builder(this,CHANNEL).setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title).setContentIntent(open).setOngoing(true)
            .addAction(new Notification.Action.Builder(null,getString(R.string.soloist_phone_stop),stop).build());
        // A second line only where it says more than the first: that Soloist waits to be signed in, or is in its last week.
        if(!body.equals(title))made.setContentText(body).setStyle(new Notification.BigTextStyle().bigText(body));
        return made.build();
    }

    private final Runnable sleep=()->{
        sleepWaits=false;
        if(!SoloistBridge.sounding()&&wifi!=null&&wifi.isHeld()){wifi.release();Soloist.note("Wi-Fi is no longer held awake: nothing sounds");}
        if(linger!=null&&linger.isHeld())linger.release();
    };
    private final Runnable idle=()->{
        if(SoloistBridge.sounding()||Soloist.state()!=Soloist.State.RUNNING||!idleStop(this)){idleWait(false);settle();return;}
        // In the car Soloist stays: started again for a song, it would make the driver wait for it to sign in.
        if(AutoService.inCar(this)){Soloist.note("silent a quarter of an hour, but kept running in the car");idleWait(false);settle();return;}
        // The silence is measured on the elapsed clock, which runs on while the phone sleeps: an alarm left from
        // earlier that comes too soon is set again for the time still left.
        long left=silentSince>0?silentSince+IDLE-SystemClock.elapsedRealtime():0;
        if(left>60000){AlarmManager alarms=getSystemService(AlarmManager.class);if(alarms!=null)alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,silentSince+IDLE,idleAlarm());return;}
        idleWait(false);
        Soloist.note("stopped after "+IDLE/60000+" minutes without a sound; a Spotify song played in Sonora starts it again");
        // The listener still wants it: only pressing Stop says otherwise.
        new Thread(Soloist::stop,"soloist-idle").start();
    };
    private PendingIntent idleAlarm(){return PendingIntent.getService(this,2,new Intent(this,SoloistService.class).setAction(IDLE_CHECK),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);}
    private void idleWait(boolean on){
        if(on==idleWaits)return;
        idleWaits=on;
        AlarmManager alarms=getSystemService(AlarmManager.class);
        if(on){
            silentSince=SystemClock.elapsedRealtime();
            // Not exact, and let through while the phone dozes: a few minutes late is fine for this.
            if(alarms!=null)alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,silentSince+IDLE,idleAlarm());
        }else{
            silentSince=0;
            if(alarms!=null)alarms.cancel(idleAlarm());
        }
    }
    /** Holds Wi-Fi awake while Soloist sounds, and sets what follows when it falls silent. Main thread. */
    private void settle(){
        // Other devices on the network find Soloist through multicast only to sign it in; once it is signed in, the
        // phone's Wi-Fi need not wake for every such message on the network.
        boolean find=Soloist.state()!=Soloist.State.RUNNING;
        if(multicast!=null&&find!=multicast.isHeld()){
            if(find)multicast.acquire();else multicast.release();
            Soloist.note(find?"multicast is let in, for Soloist to be found and signed in":"multicast is no longer let in: Soloist is signed in");
        }
        if(SoloistBridge.sounding()){
            main.removeCallbacks(sleep);sleepWaits=false;idleWait(false);
            if(linger!=null&&linger.isHeld())linger.release();
            if(wifi!=null&&!wifi.isHeld()){wifi.acquire();Soloist.note("Wi-Fi is held awake while Soloist sounds");}
            return;
        }
        if(wifi!=null&&wifi.isHeld()&&!sleepWaits){
            sleepWaits=true;main.postDelayed(sleep,LINGER);
            if(linger!=null)linger.acquire(LINGER+5000);
        }
        // The quarter of an hour counts from when Soloist is signed in and silent, and only where the listener lets it.
        idleWait(Soloist.state()==Soloist.State.RUNNING&&idleStop(this));
    }

    @Override public void changed(){main.post(this::update);}
    private void update(){
        if(alive!=this)return;
        if(Soloist.state()==Soloist.State.STOPPED&&!Soloist.running()){stopSelf();return;}
        settle();
        if(!shared)getSystemService(NotificationManager.class).notify(OWN,notification());
    }

    @Override public void onDestroy(){
        if(alive==this)alive=null;
        Soloist.unlisten(this);main.removeCallbacksAndMessages(null);
        // The player's notification is left to the player: a service that ends takes its own notification with it.
        if(shared)try{stopForeground(STOP_FOREGROUND_DETACH);}catch(RuntimeException ignored){}
        if(multicast!=null&&multicast.isHeld())multicast.release();
        if(wifi!=null&&wifi.isHeld())wifi.release();
        if(linger!=null&&linger.isHeld())linger.release();
        idleWait(false);
        if(Soloist.running())new Thread(Soloist::stop,"soloist-stop").start();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent){return null;}
}
