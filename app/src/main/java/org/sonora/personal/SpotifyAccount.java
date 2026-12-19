package org.sonora.personal;

import android.app.Activity;
import android.content.*;
import android.os.*;
import org.json.JSONObject;
import java.util.UUID;
import java.util.concurrent.*;

/** The Spotify account, signed in as the app the user registered themselves and read through the Web API. */
final class SpotifyAccount {
    interface Listener { void changed(); void error(int message); }
    interface WebResult { void finished(boolean success,int message); }
    static final int AUTH_REQUEST=991;
    private static SpotifyAccount instance;
    static synchronized SpotifyAccount get(Context context){if(instance==null)instance=new SpotifyAccount(context);return instance;}
    private final Context context;
    private final SecureStore store,pendingStore;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private volatile Listener listener;
    volatile boolean ready,busy;
    volatile int status=R.string.spotify_intro;
    private SpotifyAccount(Context context){this.context=context.getApplicationContext();store=new SecureStore(context);pendingStore=new SecureStore(context,"spotify_connecting");}
    void attach(Listener value){listener=value;changed();}
    void detach(Listener value){if(listener==value)listener=null;}
    private void changed(){main.post(()->{Listener value=listener;if(value!=null)value.changed();});}
    private void stage(int message){status=message;changed();}
    private void error(int message){status=message;main.post(()->{Listener value=listener;if(value!=null)value.error(message);});}
    private String directory(){return new java.io.File(context.getNoBackupFilesDir(),"spotify").getAbsolutePath();}
    void login(Activity activity){if(!busy&&web())activity.startActivityForResult(new Intent(activity,SpotifyLoginActivity.class),AUTH_REQUEST);}
    /** Whether the user gave the Client ID of an app of their own: without one there is no signing in. */
    boolean web(){return SpotifyWeb.enabled(context);}
    /** The redirect of a sign in made as the user's own app: its code is traded for the tokens. */
    void finishWeb(android.net.Uri redirect,WebResult callback){
        synchronized(this){if(busy)return;busy=true;}
        stage(R.string.spotify_connecting);
        worker.execute(()->{int problem=0;
            try{SpotifyWeb.finish(context,redirect);ready=true;status=R.string.spotify_web_ready;Soloist.signInAgain(context);}
            catch(Exception e){ready=false;problem="cancelled".equals(e.getMessage())?R.string.spotify_sso_cancelled:"rejected".equals(e.getMessage())?R.string.spotify_client_rejected:R.string.spotify_web_failed;error(problem);}
            finally{busy=false;changed();int result=problem;main.post(()->callback.finished(result==0,result));}});
    }
    /** Sets the Client ID of the user's own app, or clears it. Whatever was signed in before is signed out. */
    void useClient(String id){
        ready=false;SpotifyRemote.forget(context);forgetOld();
        SpotifyWeb.use(context,id);stage(id.isEmpty()?R.string.spotify_intro:R.string.spotify_client_intro);
    }
    /** An earlier version signed in another way; what it kept on this phone is of no use now and is removed. */
    private void forgetOld(){
        worker.execute(()->{try{
            if(store.read()==null&&pendingStore.read()==null&&!new java.io.File(directory()).isDirectory())return;
            java.io.File old=new java.io.File(directory());java.io.File[] kept=old.listFiles();if(kept!=null)for(java.io.File f:kept)f.delete();old.delete();
            store.clear();pendingStore.clear();
        }catch(Exception ignored){}});
    }
    void restore(){
        forgetOld();
        if(!web()){ready=false;stage(R.string.spotify_intro);return;}
        ready=SpotifyWeb.ready(context);stage(ready?R.string.spotify_web_ready:R.string.spotify_client_intro);
    }
    void logout(){ready=false;SpotifyWeb.forget(context);SpotifyRemote.forget(context);stage(web()?R.string.spotify_client_intro:R.string.spotify_intro);}
}
