package org.sonora.personal;

import android.app.Activity;
import android.content.*;
import android.os.*;
import java.util.concurrent.*;

/**
 * The Spotify account, signed in the way the desktop app does it: on Spotify's own page, as Spotify's own client,
 * with the grant kept by the native core. There is no Client ID to register and no Spotify app to hand songs to.
 */
final class SpotifyAccount {
    interface Listener { void changed(); void error(int message); }
    interface WebResult { void finished(boolean success,int message); }
    static final int AUTH_REQUEST=991;
    private static SpotifyAccount instance;
    static synchronized SpotifyAccount get(Context context){if(instance==null)instance=new SpotifyAccount(context);return instance;}
    private final Context context;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private volatile Listener listener;
    volatile boolean ready,busy;
    volatile int status=R.string.spotify_intro;
    private SpotifyAccount(Context context){this.context=context.getApplicationContext();}
    void attach(Listener value){listener=value;changed();}
    void detach(Listener value){if(listener==value)listener=null;}
    private void changed(){main.post(()->{Listener value=listener;if(value!=null)value.changed();});}
    private void stage(int message){status=message;changed();}
    private void error(int message){status=message;main.post(()->{Listener value=listener;if(value!=null)value.error(message);});}
    void login(Activity activity){if(!busy)activity.startActivityForResult(new Intent(activity,SpotifyLoginActivity.class),AUTH_REQUEST);}
    /**
     * Starts a sign in: `page` is given the address on Spotify's site to show, and `callback` hears how it ended
     * once that page sent its answer back to the native core.
     */
    void begin(java.util.function.Consumer<String> page,WebResult callback){
        synchronized(this){if(busy)return;busy=true;}
        worker.execute(()->{int problem=0;
            try{
                String url=SpotifyWeb.startLogin(context);main.post(()->page.accept(url));
                SpotifyWeb.awaitLogin(context);ready=true;status=R.string.spotify_web_ready;
            }catch(Exception e){
                String code=SyncDiagnostics.code(e);
                problem=code.equals("spotify_cancelled")?R.string.spotify_sso_cancelled:code.equals("spotify_refused")||code.equals("spotify_credentials")?R.string.spotify_client_rejected:R.string.spotify_web_failed;
                // A sign in that was given up leaves the account as it was before.
                ready=SpotifyWeb.check(context);status=ready?R.string.spotify_web_ready:R.string.spotify_intro;
                if(problem!=R.string.spotify_sso_cancelled)error(problem);
            }finally{busy=false;changed();int result=problem;main.post(()->callback.finished(result==0,result));}});
    }
    /** Gives up the sign in that waits for Spotify's page, as when its window is closed. */
    void cancel(){if(!busy)return;Thread stop=new Thread(()->SpotifyWeb.cancelLogin(context),"spotify-cancel");stop.setDaemon(true);stop.start();}
    /** An earlier version signed in as an app the user registered; what it kept on this phone is of no use now. */
    private void forgetOld(){
        try{
            for(String name:new String[]{null,"spotify_connecting","spotify_web"}){SecureStore old=name==null?new SecureStore(context):new SecureStore(context,name);if(old.read()!=null)old.clear();}
            context.getSharedPreferences("spotify_client",0).edit().clear().apply();
            java.io.File folder=new java.io.File(context.getNoBackupFilesDir(),"spotify");java.io.File[] kept=folder.listFiles();if(kept!=null)for(java.io.File f:kept)f.delete();folder.delete();
        }catch(Exception ignored){}
    }
    void restore(){
        if(busy)return;
        worker.execute(this::forgetOld);
        // The native core reads one small file for this, so it is asked where it is needed.
        ready=SpotifyWeb.check(context);stage(ready?R.string.spotify_web_ready:R.string.spotify_intro);
    }
    void logout(){ready=false;stage(R.string.spotify_intro);worker.execute(()->{SpotifyWeb.forget(context);SpotifyAudio.clear(context);});}
}
