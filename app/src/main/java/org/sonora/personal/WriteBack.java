package org.sonora.personal;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * What the listener does in Sonora, told to the service the song is from: a favorite, a song begun, a song heard
 * to its end. A favorite is told to Spotify, Tidal, YouTube Music, Deezer, Apple Music and the listener's own servers; a song begun or
 * heard only to the servers, which count plays. Each is sent in the order it happened, off the main thread. What Sonora itself keeps is never undone
 * because a service did not answer: a favorite or a song heard that could not be told for want of a network is
 * kept and told again later, and one the service refuses is logged and dropped.
 */
final class WriteBack {
    private static final ExecutorService io=Executors.newSingleThreadExecutor();
    /** How many waiting tellings are kept, and for how long: a favorite from weeks ago is no longer worth sending. */
    private static final int MOST=200;
    private static final long KEPT=14L*24*60*60*1000;
    /** Whether anything may be waiting. True until the kept list has been read once and found empty. */
    private static volatile boolean waiting=true;
    private static long triedAt;

    private static boolean told(String source){return source.equals("spotify")||source.equals("tidal")||source.equals("youtube")||WebAccount.is(source)||MediaServer.own(source);}
    private static boolean ready(Context app,String source){return source.equals("spotify")?SpotifyWeb.ready(app):source.equals("youtube")?YouTubeAccount.signedIn(app):MediaServer.ready(app,source);}
    /** Sends one telling. A service that is signed out is told nothing, and that is not a failure. */
    private static void send(Context app,String what,Track track,boolean on,long length)throws Exception{
        if(!ready(app,track.source))return;
        if(what.equals("favorite")){if(track.source.equals("spotify"))SpotifyWeb.saved(app,track.id,on);else if(track.source.equals("youtube"))YouTubeAccount.rate(track.id,on);else if(WebAccount.is(track.source))WebMusic.favorite(app,track,on);else MediaServer.favorite(app,track,on);}
        else MediaServer.played(app,track,what.equals("finished"),length);
    }
    /** Whether a failure is the network's, or the service's of the moment, so that the same telling may go through later. */
    private static boolean passing(Exception e){
        if(e instanceof java.net.UnknownHostException||e instanceof java.net.SocketException||e instanceof java.net.SocketTimeoutException
            ||e instanceof java.net.ProtocolException||e instanceof javax.net.ssl.SSLException||e instanceof java.io.InterruptedIOException||e instanceof java.io.EOFException)return true;
        // The native side names its failures: these are the ones that are the moment's and not the account's.
        if(e instanceof NativeBridge.RequestException request)return request.code.equals("sync_timeout")||request.code.equals("sync_network")||request.code.equals("sync_rate_limited")||request.code.equals("sync_server_error");
        if(!(e instanceof java.io.IOException))return false;
        String said=e.getMessage();if(said==null||said.equals("unreachable"))return true;
        // An answer with a status is the service's own: only too busy, too slow or broken is worth another try.
        if(said.matches("HTTP \\d{3}\\b.*"))return said.matches("HTTP (408|429|5\\d\\d)\\b.*");
        // The app's own short words (rejected, expired, signed_out) are a service saying no; anything longer is the
        // network's wording for a connection that did not hold.
        return !said.matches("[a-z_ ]{1,24}");
    }
    private static JSONArray kept(Context app){
        try{return new JSONArray(app.getSharedPreferences("write_back",0).getString("pending","[]"));}catch(Exception e){return new JSONArray();}
    }
    private static void keep(Context app,JSONArray pending){
        waiting=pending.length()>0;
        app.getSharedPreferences("write_back",0).edit().putString("pending",pending.toString()).apply();
    }
    /** Puts a telling by for later. A favorite replaces an earlier one waiting for the same song: only the last choice counts. */
    private static void later(Context app,String what,Track track,boolean on,long length){
        try{
            JSONArray pending=kept(app),next=new JSONArray();
            for(int i=Math.max(0,pending.length()-MOST+1);i<pending.length();i++){
                JSONObject one=pending.optJSONObject(i);if(one==null)continue;
                if(what.equals("favorite")&&one.optString("what").equals("favorite")&&one.optString("key").equals(track.key()))continue;
                next.put(one);
            }
            next.put(new JSONObject().put("what",what).put("key",track.key()).put("track",track.json()).put("on",on).put("length",length).put("at",System.currentTimeMillis()));
            keep(app,next);
            android.util.Log.i("Sonora","write back "+what+" "+track.source+" kept for later, "+next.length()+" waiting");
        }catch(Exception e){android.util.Log.w("Sonora","write back keep "+e.getClass().getSimpleName());}
    }
    /** A favorite that is told now makes one waiting for the same song pointless. */
    private static void supersede(Context app,Track track){
        if(!waiting)return;
        JSONArray pending=kept(app),next=new JSONArray();
        for(int i=0;i<pending.length();i++){JSONObject one=pending.optJSONObject(i);if(one!=null&&!(one.optString("what").equals("favorite")&&one.optString("key").equals(track.key())))next.put(one);}
        if(next.length()!=pending.length())keep(app,next);
    }
    /** Tells what is waiting, oldest first, and stops at the first that still cannot be told. Runs on the io thread. */
    private static void flush(Context app){
        if(!waiting)return;
        JSONArray pending=kept(app);if(pending.length()==0){waiting=false;return;}
        int done=0;long now=System.currentTimeMillis();
        for(;done<pending.length();done++){
            JSONObject one=pending.optJSONObject(done);if(one==null)continue;
            try{
                Track track=Track.from(one.getJSONObject("track"));String what=one.optString("what");
                if(now-one.optLong("at")>KEPT||!told(track.source)||!ready(app,track.source))continue;
                send(app,what,track,one.optBoolean("on"),one.optLong("length"));
                android.util.Log.i("Sonora","write back "+what+" "+track.source+" told after waiting");
            }catch(Exception e){
                if(passing(e))break;
                android.util.Log.w("Sonora","write back waiting one dropped "+SyncDiagnostics.code(e));
            }
        }
        if(done==0)return;
        JSONArray left=new JSONArray();for(int i=done;i<pending.length();i++)left.put(pending.opt(i));
        keep(app,left);
    }
    private static void run(Context app,String what,Track track,boolean on,long length,boolean keeps){
        io.execute(()->{
            if(what.equals("favorite"))supersede(app,track);
            try{send(app,what,track,on,length);if(what.equals("favorite")&&ready(app,track.source))android.util.Log.i("Sonora","write back favorite "+track.source+(on?" told":" taken back"));flush(app);}
            catch(Exception e){
                android.util.Log.w("Sonora","write back "+what+" "+track.source+" "+SyncDiagnostics.code(e)+" ("+e.getClass().getSimpleName()+")");
                if(keeps&&passing(e))later(app,what,track,on,length);
            }
        });
    }

    static void favorite(Context context,Track track,boolean on){
        if(!told(track.source))return;
        run(context.getApplicationContext(),"favorite",track,on,0,true);
    }
    /** A song begun is only worth telling while it plays, so it is never kept for later. */
    static void started(Context context,Track track){
        if(track==null||!MediaServer.own(track.source))return;
        run(context.getApplicationContext(),"started",track,false,0,false);
    }
    static void finished(Context context,Track track,long length){
        if(track==null||!MediaServer.own(track.source))return;
        run(context.getApplicationContext(),"finished",track,false,length>0?length:track.duration,true);
    }
    /** Tries what is waiting once more: when the app comes to the front, at most once a minute. */
    static void retry(Context context){
        if(!waiting)return;
        long now=android.os.SystemClock.elapsedRealtime();
        synchronized(WriteBack.class){if(triedAt!=0&&now-triedAt<60000)return;triedAt=now;}
        Context app=context.getApplicationContext();io.execute(()->flush(app));
    }
    private WriteBack(){}
}
