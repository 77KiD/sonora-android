package org.sonora.personal;

import android.content.Context;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * What the listener does in Sonora, told to the service the song is from: a favorite, a song begun, a song heard
 * to its end. Each is sent in the order it happened, off the main thread, and one that fails is logged and
 * dropped: what Sonora itself keeps is never undone because a service did not answer.
 */
final class WriteBack {
    private static final ExecutorService io=Executors.newSingleThreadExecutor();
    private static boolean told(String source){return source.equals("spotify")||MediaServer.own(source);}
    private static void run(String what,String source,Job job){
        io.execute(()->{try{job.run();}catch(Exception e){android.util.Log.w("Sonora","write back "+what+" "+source+" "+SyncDiagnostics.code(e));}});
    }
    private interface Job{void run()throws Exception;}

    static void favorite(Context context,Track track,boolean on){
        if(!told(track.source))return;Context app=context.getApplicationContext();
        run("favorite",track.source,()->{if(track.source.equals("spotify")){if(SpotifyWeb.ready(app))SpotifyWeb.saved(app,track.id,on);}else if(MediaServer.ready(app,track.source))MediaServer.favorite(app,track,on);});
    }
    static void started(Context context,Track track){
        if(track==null||!MediaServer.own(track.source))return;Context app=context.getApplicationContext();
        run("started",track.source,()->{if(MediaServer.ready(app,track.source))MediaServer.played(app,track,false,0);});
    }
    static void finished(Context context,Track track,long length){
        if(track==null||!MediaServer.own(track.source))return;Context app=context.getApplicationContext();
        run("finished",track.source,()->{if(MediaServer.ready(app,track.source))MediaServer.played(app,track,true,length>0?length:track.duration);});
    }
    private WriteBack(){}
}
