package org.sonora.personal;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.wifi.WifiManager;
import android.os.IBinder;

/**
 * Keeps this phone's Soloist running in the foreground. Soloist finds the Spotify app and is found by it over the
 * local network, so the service holds Wi-Fi awake and lets multicast in while it runs.
 */
public final class SoloistService extends Service implements Soloist.Listener {
    static final String STOP="org.sonora.personal.SOLOIST_STOP";
    private WifiManager.MulticastLock multicast;
    private WifiManager.WifiLock wifi;
    /** What the notification says of a build in its last week, or null. */
    private volatile String expiring;

    private static final String PREFS="soloist",WANTED="wanted";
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

    @Override public void onCreate(){
        super.onCreate();
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel("soloist",getString(R.string.soloist_phone),NotificationManager.IMPORTANCE_LOW));
        Soloist.listen(this);
    }

    @Override public int onStartCommand(Intent intent,int flags,int startId){
        if(android.os.Build.VERSION.SDK_INT>=29)startForeground(7,notification(),ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        else startForeground(7,notification());
        if(intent!=null&&STOP.equals(intent.getAction())){getSharedPreferences(PREFS,MODE_PRIVATE).edit().putBoolean(WANTED,false).apply();new Thread(()->{Soloist.stop();stopSelf();},"soloist-stop").start();return START_NOT_STICKY;}
        WifiManager manager=getApplicationContext().getSystemService(WifiManager.class);
        if(multicast==null&&manager!=null){multicast=manager.createMulticastLock("sonora-soloist");multicast.setReferenceCounted(false);multicast.acquire();}
        if(wifi==null&&manager!=null){wifi=manager.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF,"sonora-soloist");wifi.setReferenceCounted(false);wifi.acquire();}
        new Thread(()->{
            try{
                // In its last week the notification says how long the build has left, so it is downloaded again in time.
                String version=Soloist.version(this);int left=Soloist.daysLeft(version);
                expiring=left>=0&&left<=7?getString(R.string.soloist_phone_state_ready,Soloist.shortVersion(version),left):null;
                Soloist.start(this);
            }
            catch(Exception e){Soloist.note("cannot start: "+e);stopSelf();}
        },"soloist-start").start();
        return START_NOT_STICKY;
    }

    private Notification notification(){
        PendingIntent open=PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop=PendingIntent.getService(this,1,new Intent(this,SoloistService.class).setAction(STOP),PendingIntent.FLAG_IMMUTABLE);
        int text=Soloist.state()==Soloist.State.WAITING_LOGIN?R.string.soloist_phone_state_login:R.string.soloist_phone_notification;
        String soon=expiring,body=soon!=null&&Soloist.state()!=Soloist.State.WAITING_LOGIN?soon:getString(text);
        String title=getString(R.string.soloist_phone_notification);
        Notification.Builder made=new Notification.Builder(this,"soloist").setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title).setContentIntent(open).setOngoing(true)
            .addAction(new Notification.Action.Builder(null,getString(R.string.soloist_phone_stop),stop).build());
        // A second line only where it says more than the first: that Soloist waits to be signed in, or is in its last week.
        if(!body.equals(title))made.setContentText(body).setStyle(new Notification.BigTextStyle().bigText(body));
        return made.build();
    }

    @Override public void changed(){
        if(Soloist.state()==Soloist.State.STOPPED&&!Soloist.running()){stopSelf();return;}
        getSystemService(NotificationManager.class).notify(7,notification());
    }

    @Override public void onDestroy(){
        Soloist.unlisten(this);
        if(multicast!=null&&multicast.isHeld())multicast.release();
        if(wifi!=null&&wifi.isHeld())wifi.release();
        if(Soloist.running())new Thread(Soloist::stop,"soloist-stop").start();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent){return null;}
}
