package org.sonora.personal

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import android.view.KeyEvent

/**
 * Media keys sent to Sonora while it has no live session, such as Samsung Modes and Routines'
 * "play music" (which lists the apps that have this receiver) or a headset after Sonora was closed.
 */
class MediaButtonReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (Intent.ACTION_MEDIA_BUTTON != intent.action) return
        @Suppress("DEPRECATION")
        val key = intent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT)
        if (key == null || key.action != KeyEvent.ACTION_DOWN) return
        val action = when (key.keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY -> "widget_play"
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> "widget_toggle"
            KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP -> "widget_pause"
            KeyEvent.KEYCODE_MEDIA_NEXT -> "widget_next"
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> "widget_previous"
            else -> return
        }
        Log.i("Sonora", "media key ${key.keyCode} -> $action")
        try {
            context.startForegroundService(Intent(context, PlaybackService::class.java).setAction(action))
        } catch (e: Exception) {
            Log.w("Sonora", "media key refused: $e")
        }
    }
}
