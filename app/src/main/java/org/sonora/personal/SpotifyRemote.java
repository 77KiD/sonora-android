package org.sonora.personal;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.spotify.android.appremote.api.ConnectionParams;
import com.spotify.android.appremote.api.Connector;
import com.spotify.android.appremote.api.SpotifyAppRemote;
import com.spotify.protocol.types.PlayerState;

import java.util.function.Consumer;

/**
 * Spotify's own App Remote SDK: Sonora talks to the official Spotify app on this phone directly, rather than through
 * Spotify's servers over Spotify Connect. The app plays the music as before; Sonora only controls it and hears its
 * state as it changes. Connect stays as the fallback while the remote is not connected.
 *
 * While Spotify's Soloist runs on this phone and is signed in, it plays instead of the Spotify app: every call here is
 * handed to SoloistRemote, which speaks Soloist's own control API.
 */
final class SpotifyRemote {
    private static final String REDIRECT="sonora://spotify-callback";
    /** The app Sonora speaks to Spotify as: the one the user registered. Empty until they give its Client ID. */
    private static String client(Context context){return SpotifyWeb.clientId(context);}
    /** What Spotify allowed one app is not allowed another: after the Client ID changes the user is asked again. */
    static void forget(Context context){disconnect();context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).edit().clear().apply();}
    private static final String PREFS="spotify_remote",AUTHORIZED="authorized";
    private static final Handler main=new Handler(Looper.getMainLooper());
    private static SpotifyAppRemote remote;
    private static boolean connecting;

    /** What the Spotify app last said it plays. */
    static final class State {
        final String uri,title,artist;final long position,duration;final boolean paused;
        State(PlayerState s){
            uri=s.track==null?"":s.track.uri;title=s.track==null?"":s.track.name;
            artist=s.track==null||s.track.artist==null?"":s.track.artist.name;
            duration=s.track==null?0:s.track.duration;position=s.playbackPosition;paused=s.isPaused;
        }
        State(String uri,String title,String artist,long position,long duration,boolean paused){
            this.uri=uri;this.title=title;this.artist=artist;this.position=position;this.duration=duration;this.paused=paused;
        }
    }
    private static Consumer<State> listener;
    static void listen(Consumer<State> l){listener=l;}
    /** What this phone's Soloist says it plays, on the main thread: it stands in for the Spotify app while it is chosen. */
    static void heard(State s){Consumer<State> l=listener;if(l!=null&&SoloistRemote.chosen())l.accept(s);}

    static boolean ready(){return SoloistRemote.chosen()?SoloistRemote.ready():remote!=null&&remote.isConnected();}
    static boolean authorized(Context context){return context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).getBoolean(AUTHORIZED,false);}

    /**
     * Connects to the Spotify app, starting it if it sleeps. Only from Sonora's window may Spotify ask the user to
     * allow Sonora the first time; from the background a remote not yet allowed just fails, and Connect is used.
     */
    static void connect(Context context,boolean mayAsk,Consumer<Boolean> done){
        if(SoloistRemote.chosen()){SoloistRemote.connect(done);return;}
        if(ready()){if(done!=null)done.accept(true);return;}
        if(connecting||client(context).isEmpty()||(!mayAsk&&!authorized(context))){if(done!=null)done.accept(false);return;}
        connecting=true;Context app=context.getApplicationContext();
        ConnectionParams params=new ConnectionParams.Builder(client(app)).setRedirectUri(REDIRECT).showAuthView(mayAsk).build();
        SpotifyAppRemote.connect(mayAsk?context:app,params,new Connector.ConnectionListener(){
            @Override public void onConnected(SpotifyAppRemote connected){
                connecting=false;remote=connected;
                app.getSharedPreferences(PREFS,Context.MODE_PRIVATE).edit().putBoolean(AUTHORIZED,true).apply();
                Log.i("Sonora","spotify remote connected");
                connected.getPlayerApi().subscribeToPlayerState().setEventCallback(s->{Consumer<State> l=listener;if(l!=null)main.post(()->{if(!SoloistRemote.chosen())l.accept(new State(s));});});
                if(done!=null)done.accept(true);
            }
            @Override public void onFailure(Throwable error){
                connecting=false;remote=null;
                Log.w("Sonora","spotify remote failed: "+error.getClass().getSimpleName());
                if(done!=null)done.accept(false);
            }
        });
    }
    static final int AUTHORIZE=0x5370;
    /**
     * Asks the user, once, to let Sonora control the Spotify app. Spotify's login library shows this from Sonora's
     * window: App Remote's own prompt is opened by the Spotify app in the background, which Android now blocks.
     */
    static void authorize(android.app.Activity activity){
        if(client(activity).isEmpty())return;
        com.spotify.sdk.android.auth.AuthorizationRequest request=new com.spotify.sdk.android.auth.AuthorizationRequest.Builder(client(activity),
            com.spotify.sdk.android.auth.AuthorizationResponse.Type.TOKEN,REDIRECT).setScopes(new String[]{"app-remote-control"}).build();
        com.spotify.sdk.android.auth.AuthorizationClient.openLoginActivity(activity,AUTHORIZE,request);
    }
    /** The answer to authorize(); an allowed remote connects straight away. */
    static void authorized(android.app.Activity activity,int result,android.content.Intent data){
        com.spotify.sdk.android.auth.AuthorizationResponse response=com.spotify.sdk.android.auth.AuthorizationClient.getResponse(result,data);
        Log.i("Sonora","spotify remote authorization "+response.getType());
        if(response.getType()!=com.spotify.sdk.android.auth.AuthorizationResponse.Type.TOKEN)return;
        activity.getSharedPreferences(PREFS,Context.MODE_PRIVATE).edit().putBoolean(AUTHORIZED,true).apply();
        connect(activity,false,null);
    }
    static void disconnect(){SoloistRemote.disconnect();if(remote!=null){SpotifyAppRemote.disconnect(remote);remote=null;}}

    /** Plays a song, from a place in it when one is given; done hears whether the app took it. */
    static void play(String uri,long at,Consumer<Boolean> done){
        if(SoloistRemote.chosen()){SoloistRemote.play(uri,at,done);return;}
        SpotifyAppRemote r=remote;if(r==null||!r.isConnected()){done.accept(false);return;}
        // A connection to a Spotify app the phone has since closed still looks alive and never answers: after a
        // few seconds it is dropped and the song counts as not taken, so the caller connects anew and asks again.
        boolean[] answered={false};
        Runnable silent=()->{if(answered[0])return;answered[0]=true;Log.w("Sonora","spotify remote did not answer, connection dropped");if(remote==r)disconnect();done.accept(false);};
        main.postDelayed(silent,4000);
        // The Spotify app sends a play to whichever of the account's devices plays, a computer included, so the
        // phone takes playback first. Whatever that answers, the song is asked for.
        Runnable ask=()->r.getPlayerApi().play(uri).setResultCallback(x->{
            if(at>1000)r.getPlayerApi().seekTo(at);
            main.post(()->{if(answered[0])return;answered[0]=true;main.removeCallbacks(silent);done.accept(true);});
        }).setErrorCallback(e->{Log.w("Sonora","spotify remote play refused: "+e.getClass().getSimpleName());main.post(()->{if(answered[0])return;answered[0]=true;main.removeCallbacks(silent);done.accept(false);});});
        boolean[] asked={false};Runnable once=()->{if(asked[0])return;asked[0]=true;ask.run();};
        try{r.getConnectApi().connectSwitchToLocalDevice().setResultCallback(x->once.run()).setErrorCallback(e->{Log.w("Sonora","spotify switch to this phone refused: "+e.getClass().getSimpleName());once.run();});}
        catch(RuntimeException e){once.run();}
        main.postDelayed(once,1500);
    }
    static boolean pause(){if(SoloistRemote.chosen())return SoloistRemote.pause();SpotifyAppRemote r=remote;if(r==null||!r.isConnected())return false;r.getPlayerApi().pause();return true;}
    static boolean resume(){
        if(SoloistRemote.chosen())return SoloistRemote.resume();
        SpotifyAppRemote r=remote;if(r==null||!r.isConnected())return false;
        boolean[] asked={false};Runnable once=()->{if(asked[0])return;asked[0]=true;if(r.isConnected())r.getPlayerApi().resume();};
        try{r.getConnectApi().connectSwitchToLocalDevice().setResultCallback(x->once.run()).setErrorCallback(e->once.run());}catch(RuntimeException e){once.run();}
        main.postDelayed(once,1500);return true;
    }
    static boolean seek(long at){if(SoloistRemote.chosen())return SoloistRemote.seek(at);SpotifyAppRemote r=remote;if(r==null||!r.isConnected())return false;r.getPlayerApi().seekTo(at);return true;}
    /** Sets the next song in the Spotify app's own queue, so it moves on by itself. */
    static void queue(String uri,Consumer<Boolean> done){
        if(SoloistRemote.chosen()){SoloistRemote.queue(uri,done);return;}
        SpotifyAppRemote r=remote;if(r==null||!r.isConnected()){done.accept(false);return;}
        r.getPlayerApi().queue(uri).setResultCallback(x->main.post(()->done.accept(true))).setErrorCallback(e->main.post(()->done.accept(false)));
    }
}
