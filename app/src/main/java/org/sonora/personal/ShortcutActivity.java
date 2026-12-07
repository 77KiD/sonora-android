package org.sonora.personal;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/** Runs a playback shortcut (from the launcher or Modes and Routines) without showing a screen. */
public class ShortcutActivity extends Activity {
    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        String action=getIntent().getAction();
        if("org.sonora.personal.PLAY".equals(action))send("widget_play");
        else if("org.sonora.personal.PAUSE".equals(action))send("widget_pause");
        finish();
    }
    private void send(String action){
        try{startForegroundService(new Intent(this,PlaybackService.class).setAction(action));}
        catch(Exception e){android.util.Log.w("Sonora","shortcut "+action+" refused: "+e);}
    }
}
