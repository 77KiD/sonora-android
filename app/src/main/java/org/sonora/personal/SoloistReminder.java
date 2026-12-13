package org.sonora.personal;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import java.util.Calendar;
import java.util.TimeZone;

/**
 * Says that Spotify is about to stop the Soloist build on this phone: five, three and one day before it does,
 * whether or not Sonora is open then.
 *
 * Spotify stops a build ninety days after it was built, and a stopped build plays nothing until it is downloaded
 * again. {@link Soloist#version} reads the build's last day from the build itself and hands it here, where it is
 * kept, so a reminder needs neither Soloist run nor Sonora open. One alarm is set for the next reminder; the phone
 * forgets alarms when it restarts and when Sonora is updated, so both set it again, and so does opening Sonora.
 */
public final class SoloistReminder extends BroadcastReceiver {
    /** What the reminder opens Sonora with: the Soloist settings, where the build is downloaded again. Its button
     *  opens them with the download already started. */
    static final String OPEN="org.sonora.personal.SOLOIST_OPEN",DOWNLOAD="org.sonora.personal.SOLOIST_DOWNLOAD";
    private static final String DUE="org.sonora.personal.SOLOIST_DUE";
    private static final String PREFS="soloist",EXPIRES="expires",BUILD="expires_build",TOLD="expires_told";
    private static final String CHANNEL="soloist_expiry";
    /** How many days before the build stops each reminder comes, soonest last. */
    static final int[] DAYS={5,3,1};
    private static final long DAY=86400000L;
    /** The hour of the day a reminder comes at, by the phone's clock: not in the night. */
    private static final int HOUR=10;
    /** The alarm may come this much late, which lets the phone wake once for several: an hour of the days left. */
    private static final long WINDOW=3600000L;
    static final int NOTIFICATION=8;

    @Override public void onReceive(Context context,Intent intent){check(context,false);}

    private static SharedPreferences prefs(Context c){return c.getSharedPreferences(PREFS,Context.MODE_PRIVATE);}
    private static PendingIntent alarm(Context c){
        return PendingIntent.getBroadcast(c,0,new Intent(c,SoloistReminder.class).setAction(DUE),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** The build now on the phone is `build`, and Spotify stops it at `expires`. */
    static void learned(Context context,long expires,String build){
        Context c=context.getApplicationContext();
        if(expires<=0){forget(c);return;}
        SharedPreferences p=prefs(c);
        // Another build has its own last day, and nothing has been said of it yet.
        if(p.getLong(EXPIRES,0)!=expires)p.edit().putLong(EXPIRES,expires).putString(BUILD,build).remove(TOLD).apply();
        check(c,false);
    }

    /** The build is gone or replaced: nothing is known of its last day, and what was said of the old one is taken back. */
    static void forget(Context context){
        Context c=context.getApplicationContext();
        prefs(c).edit().remove(EXPIRES).remove(BUILD).remove(TOLD).apply();
        c.getSystemService(AlarmManager.class).cancel(alarm(c));
        c.getSystemService(NotificationManager.class).cancel(NOTIFICATION);
    }

    /** Sonora was opened: a reminder that is due is given, and the next one is set. For a build whose last day was
     *  never read, as one downloaded by an older Sonora, it is read first. Blocks; returns as {@link #check} does. */
    static String opened(Context context){
        Context c=context.getApplicationContext();
        if(!Soloist.supported(c)||!Soloist.installed(c)){if(prefs(c).contains(EXPIRES))forget(c);return null;}
        if(!prefs(c).contains(EXPIRES))Soloist.version(c);
        String due=check(c,true);
        // And whether Spotify hands out another build by now, which the Soloist settings then say.
        Soloist.lookForNewer(c);
        return due;
    }

    /**
     * Gives the reminder that is due and has not been given, and sets the alarm for the one after it. A reminder is a
     * notification; where the listener has turned Sonora's notifications off it is returned instead, for a screen of
     * Sonora that is open (`screen`) to show, and otherwise waits for one.
     */
    static String check(Context context,boolean screen){
        Context c=context.getApplicationContext();SharedPreferences p=prefs(c);
        long expires=p.getLong(EXPIRES,0),now=System.currentTimeMillis();
        AlarmManager alarms=c.getSystemService(AlarmManager.class);
        if(expires<=now||!Soloist.installed(c)){alarms.cancel(alarm(c));return null;}
        TimeZone zone=TimeZone.getDefault();
        int stage=stage(expires,now,zone);long next=next(expires,now,zone);
        if(next>0)alarms.setWindow(AlarmManager.RTC_WAKEUP,next,WINDOW,alarm(c));else alarms.cancel(alarm(c));
        int told=p.getInt(TOLD,0);
        if(stage==0||(told!=0&&told<=stage))return null;
        int days=shown(stage,expires-now);String build=p.getString(BUILD,"?");
        String title=Languages.string(c,R.string.soloist_phone_expiry_title,days),text=Languages.string(c,R.string.soloist_phone_expiry_text,build);
        NotificationManager manager=c.getSystemService(NotificationManager.class);
        if(manager.areNotificationsEnabled()){
            manager.createNotificationChannel(new NotificationChannel(CHANNEL,Languages.string(c,R.string.soloist_phone_expiry_channel),NotificationManager.IMPORTANCE_HIGH));
            PendingIntent open=PendingIntent.getActivity(c,2,new Intent(c,MainActivity.class).setAction(OPEN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
            // The download is the listener's to start, as the first one was: the button only saves the taps to it.
            PendingIntent again=PendingIntent.getActivity(c,3,new Intent(c,MainActivity.class).setAction(DOWNLOAD).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
            manager.notify(NOTIFICATION,new Notification.Builder(c,CHANNEL).setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title).setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text))
                .setCategory(Notification.CATEGORY_REMINDER).setContentIntent(open).setAutoCancel(true)
                .addAction(new Notification.Action.Builder(null,Languages.string(c,R.string.soloist_phone_update),again).build()).build());
            p.edit().putInt(TOLD,stage).apply();
            Soloist.note("reminder: Spotify stops this build in "+days+" days");
            return null;
        }
        if(!screen)return null;
        p.edit().putInt(TOLD,stage).apply();
        return title+"\n"+text;
    }

    /** When the reminder `days` before `expires` is due: at {@link #HOUR} by the phone's clock, on the last day that
     *  still leaves that many whole days. */
    static long due(long expires,int days,TimeZone zone){
        long latest=expires-days*DAY;
        Calendar at=Calendar.getInstance(zone);at.setTimeInMillis(latest);
        at.set(Calendar.HOUR_OF_DAY,HOUR);at.set(Calendar.MINUTE,0);at.set(Calendar.SECOND,0);at.set(Calendar.MILLISECOND,0);
        if(at.getTimeInMillis()>latest)at.add(Calendar.DAY_OF_MONTH,-1);
        return at.getTimeInMillis();
    }
    /** Which reminder `now` has reached, as its number of days: the soonest of those that are due, or 0 for none yet. */
    static int stage(long expires,long now,TimeZone zone){
        int reached=0;for(int days:DAYS)if(due(expires,days,zone)<=now)reached=days;
        return reached;
    }
    /** When the next reminder after `now` is due, or 0 with none left. */
    static long next(long expires,long now,TimeZone zone){
        for(int days:DAYS){long at=due(expires,days,zone);if(at>now)return at;}
        return 0;
    }
    /** The days a reminder names: its own number, or fewer where it comes late, as after days with the phone off. */
    static int shown(int stage,long left){
        return (int)Math.max(1,Math.min(stage,(left+DAY-1)/DAY));
    }
}
