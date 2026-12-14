package org.sonora.personal;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.text.*;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.*;
import android.widget.*;
import org.json.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * The settings of Spotify's Soloist run on this phone (Soloist.java): its warning, its API key, its download, and
 * starting it. Experimental.
 */
final class SoloistSettings {
    final MainActivity a;
    SoloistSettings(MainActivity a){this.a=a;}
    /** Spotify's Soloist player run on this phone (Soloist.java): its API key, its download, and starting it. Experimental. */
    void soloistPhone(){soloistPhone(false);}
    /** With `download`, the build is downloaded again at once: the reminder of its last days asked for that. */
    void soloistPhone(boolean download){
        if(!Soloist.supported(a)){a.toast(R.string.soloist_phone_unsupported);return;}
        // What may go wrong is read and agreed to once, before anything of Soloist is set up; it stays a tap away after.
        if(!a.getSharedPreferences("soloist",0).getBoolean("warned",false)){soloistWarning(()->{a.getSharedPreferences("soloist",0).edit().putBoolean("warned",true).apply();soloistPhone(download);});return;}
        LinearLayout form=a.vertical();form.setPadding(a.dp(22),a.dp(6),a.dp(22),0);
        TextView status=a.text("",14,a.TEXT);status.setLineSpacing(0,1.25f);status.setPadding(a.dp(4),a.dp(4),a.dp(4),a.dp(10));form.addView(status);
        TextView warning=a.text(a.getString(R.string.soloist_phone_warning_short),12,a.TEXT);warning.setTypeface(warning.getTypeface(),android.graphics.Typeface.BOLD);warning.setLineSpacing(0,1.25f);warning.setPadding(a.dp(4),0,a.dp(4),a.dp(8));
        warning.setOnClickListener(v->soloistWarning(null));form.addView(warning);
        TextView about=a.text(a.getString(R.string.soloist_phone_detail),12,a.MUTED);about.setLineSpacing(0,1.25f);about.setPadding(a.dp(4),0,a.dp(4),a.dp(8));form.addView(about);
        EditText key=a.field(R.string.soloist_phone_key_hint,android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD|android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        key.setText(Soloist.key(a));form.addView(key);
        LinearLayout links=new LinearLayout(a);links.setOrientation(LinearLayout.HORIZONTAL);
        Button getKey=new Button(a);getKey.setAllCaps(false);getKey.setText(R.string.soloist_phone_get_key);getKey.setOnClickListener(v->a.openUrl(Soloist.DASHBOARD));links.addView(getKey);
        Button copy=new Button(a);copy.setAllCaps(false);copy.setText(R.string.soloist_phone_copy_log);
        copy.setOnClickListener(v->{((android.content.ClipboardManager)a.getSystemService(a.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Soloist",Soloist.log()));a.toast(R.string.soloist_phone_log_copied);});
        links.addView(copy);form.addView(links);
        // Android wants a notification of Soloist while it runs; the listener may hide it there, and only there.
        Button notices=new Button(a);notices.setAllCaps(false);notices.setText(R.string.soloist_phone_notifications);
        notices.setOnClickListener(v->{
            try{a.startActivity(new Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,a.getPackageName()).putExtra(android.provider.Settings.EXTRA_CHANNEL_ID,SoloistService.CHANNEL));}
            catch(Exception e){try{a.startActivity(new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,a.getPackageName()));}catch(Exception ignored){}}
        });
        // What Soloist plays, whoever started it: a song picked for this phone in a Spotify app shows nowhere else in Sonora.
        Button playing=new Button(a);playing.setAllCaps(false);playing.setText(R.string.soloist_now);
        playing.setOnClickListener(v->SoloistNowScreen.open(a,a.dialog(),a.TEXT,a.MUTED,a.PRIMARY,a.io,a::loginSpotify));
        LinearLayout more=new LinearLayout(a);more.setOrientation(LinearLayout.HORIZONTAL);more.addView(notices);more.addView(playing);form.addView(more);
        android.widget.CheckBox idle=new android.widget.CheckBox(a);idle.setText(R.string.soloist_phone_idle_stop);idle.setTextColor(a.TEXT);idle.setTextSize(13);
        idle.setChecked(SoloistService.idleStop(a));idle.setOnCheckedChangeListener((b,on)->SoloistService.idleStop(a,on));form.addView(idle);
        TextView terms=a.text(a.getString(R.string.soloist_phone_terms),11,a.MUTED);terms.setPadding(a.dp(4),a.dp(6),a.dp(4),0);terms.setOnClickListener(v->a.openUrl(Soloist.TERMS));form.addView(terms);
        ScrollView scroll=new ScrollView(a);scroll.addView(form);
        android.app.AlertDialog shown=a.dialog().setTitle(R.string.soloist_phone).setView(scroll).setNegativeButton(R.string.close,null)
            .setNeutralButton(R.string.soloist_phone_download,null).setPositiveButton(R.string.soloist_phone_start,null).show();
        Button go=shown.getButton(android.app.AlertDialog.BUTTON_POSITIVE),fetch=shown.getButton(android.app.AlertDialog.BUTTON_NEUTRAL);
        java.util.concurrent.atomic.AtomicBoolean downloading=new java.util.concurrent.atomic.AtomicBoolean(),cancelled=new java.util.concurrent.atomic.AtomicBoolean();String[] version={null};
        Runnable show=()->{
            if(!a.alive||!shown.isShowing())return;
            boolean installed=Soloist.installed(a),running=Soloist.running();
            Soloist.State state=Soloist.state();
            String text;
            if(downloading.get())text=status.getText().toString();
            else if(!installed)text=a.getString(R.string.soloist_phone_state_missing);
            else if(running&&state==Soloist.State.WAITING_LOGIN)text=a.getString(Soloist.loginText(a));
            else if(running&&state==Soloist.State.RUNNING)text=a.getString(R.string.soloist_phone_state_running);
            else if(running)text=a.getString(R.string.soloist_phone_state_starting);
            else if(Soloist.expired())text=a.getString(R.string.soloist_phone_state_expired);
            else if(Soloist.keyRefused())text=a.getString(R.string.soloist_phone_key_refused);
            else if(Soloist.exitCode()!=Integer.MIN_VALUE)text=a.getString(R.string.soloist_phone_state_stopped,Soloist.exitCode());
            else if(version[0]!=null)text=a.getString(R.string.soloist_phone_state_ready,Soloist.shortVersion(version[0]),Soloist.daysLeft(version[0]));
            else text=a.getString(R.string.soloist_phone_state_checking);
            if(running&&Soloist.keyRefused())text=text+"\n"+a.getString(R.string.soloist_phone_key_refused);
            if(installed&&!downloading.get()&&Soloist.newer(a))text=text+"\n"+a.getString(R.string.soloist_phone_newer);
            status.setText(text);
            go.setText(running?R.string.soloist_phone_stop:R.string.soloist_phone_start);go.setEnabled(installed&&!downloading.get());
            fetch.setText(installed?R.string.soloist_phone_update:R.string.soloist_phone_download);fetch.setEnabled(!downloading.get()&&!running);
        };
        Soloist.Listener listener=()->a.main.post(show);Soloist.listen(listener);
        shown.setOnDismissListener(d->{Soloist.unlisten(listener);cancelled.set(true);});
        show.run();
        if(Soloist.installed(a))a.io.execute(()->{version[0]=Soloist.version(a);a.main.post(show);});
        Runnable again=()->{
            // The reminders of the build's last days are notifications.
            a.requestNotificationPermission();
            // A Soloist that runs is stopped by the download, and started again with the new build.
            boolean ran=Soloist.running();
            downloading.set(true);cancelled.set(false);status.setText(a.getString(R.string.soloist_phone_downloading,""));show.run();
            a.io.execute(()->{
                String failed=null;
                try{Soloist.download(a,(done,total)->a.main.post(()->{if(a.alive&&shown.isShowing())status.setText(a.getString(R.string.soloist_phone_downloading,total>0?(done*100/total)+"%":String.format(Locale.ROOT,"%.1f MB",done/1048576.0)));}),cancelled);}
                catch(Exception e){failed=String.valueOf(e.getMessage());Soloist.note("download failed: "+e);}
                String found=failed==null?Soloist.version(a):null;String problem=failed;
                a.main.post(()->{
                    downloading.set(false);version[0]=found;if(problem!=null&&a.alive)Toast.makeText(a,a.getString(R.string.soloist_phone_failed,problem),Toast.LENGTH_LONG).show();
                    if(ran&&!Soloist.running()&&!Soloist.key(a).isEmpty())try{SoloistService.again(a);}catch(RuntimeException e){Soloist.note("not started again: "+e);}
                    show.run();
                });
            });
        };
        fetch.setOnClickListener(v->again.run());
        if(download&&!downloading.get())again.run();
        go.setOnClickListener(v->{
            if(Soloist.running()){SoloistService.stop(a);return;}
            String typed=key.getText().toString().trim();
            if(typed.isEmpty()){a.toast(R.string.soloist_phone_need_key);return;}
            try{Soloist.saveKey(a,typed);}catch(Exception e){Toast.makeText(a,a.getString(R.string.soloist_phone_failed,String.valueOf(e.getMessage())),Toast.LENGTH_LONG).show();return;}
            a.requestNotificationPermission();
            SoloistService.start(a);status.setText(R.string.soloist_phone_state_starting);
        });
    }
    /** What running Soloist on a phone may cost and where it may fail. With `agreed`, it is asked before going on;
     *  without, it is only read again. */
    private void soloistWarning(Runnable agreed){
        android.app.AlertDialog.Builder asked=a.dialog().setTitle(R.string.soloist_phone_warning_title).setMessage(R.string.soloist_phone_warning);
        if(agreed==null)asked.setPositiveButton(R.string.close,null);
        else asked.setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.soloist_phone_warning_accept,(d,w)->agreed.run());
        asked.show();
    }
}
