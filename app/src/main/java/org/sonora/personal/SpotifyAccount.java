package org.sonora.personal;

import android.app.Activity;
import android.content.*;
import android.os.*;
import org.json.JSONObject;
import java.util.UUID;
import java.util.concurrent.*;

/** Lifecycle adapter to Sonora's original Rust OAuth and the native audio bridge. */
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
    volatile boolean ready,busy,awaitingAuth,canRetry;
    volatile int status=R.string.spotify_intro;
    private SpotifyAccount(Context context){this.context=context.getApplicationContext();store=new SecureStore(context);pendingStore=new SecureStore(context,"spotify_connecting");}
    void attach(Listener value){listener=value;changed();}
    void detach(Listener value){if(listener==value)listener=null;}
    private void changed(){main.post(()->{Listener value=listener;if(value!=null)value.changed();});}
    private void stage(int message){status=message;changed();}
    private void error(int message){status=message;main.post(()->{Listener value=listener;if(value!=null)value.error(message);});}
    private String directory(){return new java.io.File(context.getNoBackupFilesDir(),"spotify").getAbsolutePath();}
    private String deviceId(){var prefs=context.getSharedPreferences("device",0);String id=prefs.getString("id",null);if(id==null){id=UUID.randomUUID().toString();prefs.edit().putString("id",id).commit();}return id;}
    void login(Activity activity){if(!busy&&!awaitingAuth)activity.startActivityForResult(new Intent(activity,SpotifyLoginActivity.class),AUTH_REQUEST);}
    /** Whether Spotify is used as the app the user registered, through the Web API alone. */
    boolean web(){return SpotifyWeb.enabled(context);}
    /** The redirect of a sign in made as the user's own app: its code is traded for the tokens. */
    void finishWeb(android.net.Uri redirect,WebResult callback){
        synchronized(this){if(busy)return;busy=true;}
        stage(R.string.spotify_connecting);
        worker.execute(()->{int problem=0;
            try{SpotifyWeb.finish(context,redirect);ready=true;status=R.string.spotify_web_ready;}
            catch(Exception e){ready=false;problem="cancelled".equals(e.getMessage())?R.string.spotify_sso_cancelled:"rejected".equals(e.getMessage())?R.string.spotify_client_rejected:R.string.spotify_web_failed;error(problem);}
            finally{busy=false;changed();int result=problem;main.post(()->callback.finished(result==0,result));}});
    }
    /** Sets the Client ID of the user's own app, or clears it. Whatever was signed in before is signed out. */
    void useClient(String id){
        boolean was=ready&&!web();ready=false;canRetry=false;
        SpotifyRemote.forget(context);
        if(was)worker.execute(()->{try{NativeBridge.INSTANCE.call("logout");NativeBridge.INSTANCE.call("spotify_oauth_forget",new JSONObject().put("directory",directory()));}catch(Exception ignored){}store.clear();pendingStore.clear();});
        SpotifyWeb.use(context,id);stage(id.isEmpty()?R.string.spotify_intro:R.string.spotify_client_intro);
    }
    void beginWeb(WebResult callback){
        synchronized(this){if(busy||awaitingAuth)return;busy=true;awaitingAuth=true;}
        stage(R.string.spotify_web_waiting);
        worker.execute(()->{int problem=0;try{
            JSONObject grant=NativeBridge.INSTANCE.call("spotify_oauth_login",new JSONObject().put("directory",directory()));
            awaitingAuth=false;
            String token=grant.getString("token"),id=grant.getString("client_id");
            pendingStore.save(new JSONObject().put("token",token).put("client_id",id).put("expires_at",System.currentTimeMillis()+grant.optLong("expires_in",300)*1000).toString());canRetry=true;
            connect(new JSONObject().put("token",token).put("client_id",id));
        }catch(Exception e){problem=message(e);error(problem);}
        finally{awaitingAuth=false;busy=false;changed();int result=problem;main.post(()->callback.finished(result==0&&ready,result));}});
    }
    void cancelAuthorization(Activity ignored){if(web())return;try{NativeBridge.INSTANCE.call("spotify_oauth_cancel");}catch(Exception e){} }
    /** Restores existing 0.3 credentials; successful upstream OAuth also produces reusable native credentials. */
    void restore(){
        if(web()){ready=SpotifyWeb.ready(context);stage(ready?R.string.spotify_web_ready:R.string.spotify_client_intro);return;}
        if(!NativeBridge.INSTANCE.available)return;
        if(NativeBridge.INSTANCE.connected){ready=true;stage(R.string.spotify_ready);return;}
        synchronized(this){if(busy)return;busy=true;}
        context.getSharedPreferences("spotify_sso",0).edit().clear().apply();
        worker.execute(()->{try{
            String pending=pendingStore.read();if(pending!=null){JSONObject data=new JSONObject(pending);if(data.optLong("expires_at")>System.currentTimeMillis()){canRetry=true;connect(data);return;}pendingStore.clear();canRetry=false;}
            // Open the player with a fresh OAuth bearer, as the desktop does: the access point
            // denies audio keys (code 1) to sessions restored from librespot's stored credentials.
            String saved=store.read();
            if(saved!=null)try{JSONObject grant=NativeBridge.INSTANCE.call("spotify_oauth_restore",new JSONObject().put("directory",directory()));if(!grant.optString("token").isEmpty()){connect(grant);return;}}catch(Exception e){SyncDiagnostics.record(context,"spotify","restore_token",SyncDiagnostics.code(e),-1);}
            if(saved==null){JSONObject grant=NativeBridge.INSTANCE.call("spotify_oauth_restore",new JSONObject().put("directory",directory()));if(!grant.optString("token").isEmpty())connect(grant);return;}JSONObject data=new JSONObject(saved);
            if(!data.has("client_id")||!data.has("credentials")){stage(R.string.spotify_sso_relogin);return;}connect(data);
        }catch(Exception e){SyncDiagnostics.record(context,"spotify","restore",SyncDiagnostics.code(e),-1);error(message(e));}finally{busy=false;changed();}});
    }
    private void connect(JSONObject data)throws Exception{
        stage(R.string.spotify_connecting);data.put("directory",context.getCacheDir().getAbsolutePath()).put("oauth_directory",directory()).put("device_id",deviceId());
        JSONObject response=NativeBridge.INSTANCE.call("connect",data);JSONObject credentials=response.optJSONObject("credentials");if(credentials==null)throw new java.io.IOException("No reusable credential");
        store.save(new JSONObject().put("credentials",credentials).put("client_id",data.getString("client_id")).toString());pendingStore.clear();canRetry=false;ready=true;status=R.string.spotify_ready;
    }
    void logout(){
        if(web()){ready=false;SpotifyWeb.forget(context);SpotifyRemote.forget(context);stage(R.string.spotify_client_intro);return;}
        if(busy)return;busy=true;ready=false;canRetry=false;stage(R.string.spotify_signing_out);
        worker.execute(()->{try{NativeBridge.INSTANCE.call("logout");NativeBridge.INSTANCE.call("spotify_oauth_forget",new JSONObject().put("directory",directory()));}catch(Exception ignored){}finally{store.clear();pendingStore.clear();busy=false;stage(R.string.spotify_intro);}});
    }
    private int message(Exception e){
        if(e instanceof NativeBridge.RequestException failure)return switch(failure.code){case "connect_timeout"->R.string.spotify_connect_timeout;case "connect_rejected"->R.string.spotify_connect_rejected;case "premium_required"->R.string.premium_required;case "spotify_auth_cancelled"->R.string.spotify_sso_cancelled;case "spotify_auth_failed"->R.string.spotify_web_failed;default->R.string.spotify_connect_failed;};
        return R.string.spotify_connect_failed;
    }
}
