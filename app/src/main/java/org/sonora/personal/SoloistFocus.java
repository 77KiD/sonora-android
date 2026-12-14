package org.sonora.personal;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

/**
 * The audio focus for a song this phone's Soloist plays that Sonora's own player did not start: one picked for the
 * phone in a Spotify app, or by a car through it. Soloist sounds through Sonora, and Android only tells an app that
 * holds the focus when another app plays or a call comes in. Without it such a song went on under whatever else
 * sounded on the phone.
 *
 * Sonora's player holds the focus itself for the Spotify songs it starts (PlaybackService). This looks after the
 * rest: it takes the focus when Soloist is played, which stops whatever else sounded, Sonora's own song of another
 * service too, and when the focus is lost it pauses Soloist and holds it silent (SoloistBridge.hush), since a pause
 * only reaches Soloist through Spotify and may not arrive. A Soloist held silent is heard again once it is played
 * after a pause. One that was never paused stays silent whatever it does next: a seek, a skip and the next song all
 * stop and start its sound too, and none of them says that someone asked to hear it.
 */
final class SoloistFocus{
    private SoloistFocus(){}
    private static final Handler main=new Handler(Looper.getMainLooper());
    private static AudioFocusRequest request;
    /** Whether the focus is held here, and whether Soloist was paused from here for a sound that will soon be over. */
    private static boolean held,paused;
    /** Whether Soloist has been paused since its sound last started: what starts it then was asked for. */
    private static boolean rested=true;
    private static long pausedUnder;

    enum Step{NOTHING,PAUSE,TAKE}
    /**
     * What to do when Soloist's sound starts.
     * blocked: Sonora plays another service's song. lately: Sonora paused Soloist a moment ago, so a play that lands
     * now is a late one of its own. player: Sonora's player holds the focus. held: it is held here. hushed: Soloist
     * is held silent for another app. rested: Soloist was paused since it last sounded.
     */
    static Step step(boolean blocked,boolean lately,boolean player,boolean held,boolean hushed,boolean rested){
        if(!rested){
            // It went on by itself: under another sound it is paused again, and it is not given back its voice.
            if(blocked)return Step.PAUSE;
            return hushed||player||held?Step.NOTHING:Step.TAKE;
        }
        // It was played. The last one asked for is the one heard, as between any two players on the phone.
        if(blocked)return lately?Step.PAUSE:Step.TAKE;
        if(player)return Step.NOTHING;
        return held&&!hushed?Step.NOTHING:Step.TAKE;
    }
    /** Whether what Soloist says of itself is a pause. */
    static boolean pause(String status){return status.equals("paused")||status.equals("idle");}

    /** Soloist's sound started; from the thread that carries it. */
    static void sounds(){main.post(SoloistFocus::look);}
    /** Soloist's sound stopped; from the thread that carries it. A stop that lasts is a pause, a short one a skip or a seek. */
    static void quiet(){main.postDelayed(SoloistFocus::rest,700);}
    /** Soloist told something of itself. */
    static void heard(){main.post(SoloistFocus::rest);}
    private static void rest(){
        if(SoloistBridge.sounding())return;
        // Without the control connection only the silence tells.
        if(!SoloistRemote.ready()||pause(SoloistNow.seen().status))rested=true;
    }
    private static void look(){
        Context app=Soloist.context();
        if(app==null||!SoloistBridge.sounding())return;
        Track song=PlaybackService.current;
        boolean blocked=SoloistBridge.blocked(),player=PlaybackService.focused,hushed=SoloistBridge.hushed(),was=rested;
        rested=false;
        Step step=step(blocked,SoloistRemote.pausedLately(),player,held,hushed,was);
        Soloist.timed("focus: Soloist sounds"+(was?" after a pause":" without a pause before")+"; Sonora's player holds "+(song==null?"nothing":"a "+song.source+" song")
            +(PlaybackService.playing?", playing":PlaybackService.loading?", loading":", not playing")+(player?", with the focus":"")+(held?"; the focus is held for Soloist":"")+(hushed?"; Soloist is held silent":"")+" -> "+step);
        switch(step){
            case PAUSE:
                // The pause keeps it from running on unheard; once, and not at every stir.
                SoloistBridge.hush(true);
                long now=SystemClock.elapsedRealtime();
                if(now-pausedUnder<5000)return;
                pausedUnder=now;
                SoloistRemote.pauseOnce();
                return;
            case TAKE:
                AudioManager audio=(AudioManager)app.getSystemService(Context.AUDIO_SERVICE);
                if(request==null)request=new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setOnAudioFocusChangeListener(SoloistFocus::changed,main).build();
                if(audio.requestAudioFocus(request)==AudioManager.AUDIOFOCUS_REQUEST_GRANTED){
                    held=true;paused=false;SoloistBridge.level(1f);SoloistBridge.hush(false);
                    Soloist.timed("focus: taken for a song Sonora's player did not start");
                }else{
                    // A call, most likely: Soloist is not heard over it.
                    held=false;
                    Soloist.timed("focus: not given, Soloist is paused and held silent");
                    SoloistBridge.hush(true);SoloistRemote.pauseOnce();
                }
                return;
            default:
        }
    }

    private static void changed(int change){
        if(change==AudioManager.AUDIOFOCUS_LOSS){
            held=false;paused=false;
            if(!SoloistBridge.sounding())return;
            Soloist.timed("focus: lost to another player, Soloist is paused and held silent until it is played again");
            SoloistBridge.hush(true);SoloistRemote.pauseOnce();
        }else if(change==AudioManager.AUDIOFOCUS_LOSS_TRANSIENT){
            if(!SoloistBridge.sounding())return;
            Soloist.timed("focus: lost for a moment, Soloist is paused and held silent");
            SoloistBridge.hush(true);paused=true;SoloistRemote.pauseOnce();
        }else if(change==AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK){
            SoloistBridge.level(0.2f);
        }else if(change==AudioManager.AUDIOFOCUS_GAIN){
            SoloistBridge.level(1f);SoloistBridge.hush(false);
            if(paused){paused=false;Soloist.timed("focus: back, Soloist goes on");SoloistRemote.resume();}
        }
    }

    /** Sonora's player took the focus for a Spotify song of its own: it is let go here, and Soloist is heard. */
    static void release(){
        Context app=Soloist.context();
        if(held&&request!=null&&app!=null)((AudioManager)app.getSystemService(Context.AUDIO_SERVICE)).abandonAudioFocusRequest(request);
        held=false;paused=false;SoloistBridge.hush(false);
    }
    /** Soloist stopped. */
    static void drop(){main.post(()->{release();rested=true;});}
}
