package org.sonora.personal;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.view.KeyEvent;

/**
 * Media keys sent to Sonora while it has no live session, such as Samsung Modes and Routines'
 * "play music" (which lists the apps that have this receiver) or a headset after Sonora was closed.
 */
public class MediaButtonReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context,Intent intent){
        if(!Intent.ACTION_MEDIA_BUTTON.equals(intent.getAction()))return;
        KeyEvent key=intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
        if(key==null||key.getAction()!=KeyEvent.ACTION_DOWN)return;
        String action;
        switch(key.getKeyCode()){
            case KeyEvent.KEYCODE_MEDIA_PLAY: action="widget_play";break;
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE: case KeyEvent.KEYCODE_HEADSETHOOK: action="widget_toggle";break;
            case KeyEvent.KEYCODE_MEDIA_PAUSE: case KeyEvent.KEYCODE_MEDIA_STOP: action="widget_pause";break;
            case KeyEvent.KEYCODE_MEDIA_NEXT: action="widget_next";break;
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS: action="widget_previous";break;
            default: return;
        }
        android.util.Log.i("Sonora","media key "+key.getKeyCode()+" -> "+action);
        try{context.startForegroundService(new Intent(context,PlaybackService.class).setAction(action));}
        catch(Exception e){android.util.Log.w("Sonora","media key refused: "+e);}
    }
}
