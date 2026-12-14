package org.sonora.personal

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.util.Log

/** Runs a playback shortcut (from the launcher or Modes and Routines) without showing a screen. */
class ShortcutActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        when (intent.action) {
            "org.sonora.personal.PLAY" -> send("widget_play")
            "org.sonora.personal.PAUSE" -> send("widget_pause")
        }
        finish()
    }

    private fun send(action: String) {
        try {
            startForegroundService(Intent(this, PlaybackService::class.java).setAction(action))
        } catch (e: Exception) {
            Log.w("Sonora", "shortcut $action refused: $e")
        }
    }
}
