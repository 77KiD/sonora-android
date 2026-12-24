package org.sonora.personal.data.nowplaying

import android.Manifest
import android.content.Context
import android.graphics.Bitmap
import android.view.View
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.sonora.personal.R
import org.sonora.personal.Track
import org.sonora.personal.WaveView
import org.sonora.personal.data.Container
import org.sonora.personal.data.Prefs
import kotlin.math.max
import kotlin.math.min
import android.graphics.Color as PlatformColor

/** What the full screen player takes from a song's cover: the light colour of what is switched on, and the
 *  blurred cover behind everything. [key] is the song's key; [backdrop] null = no picture behind. */
@Immutable
data class CoverLook(val key: String, val accent: Color, val backdrop: Bitmap?) {
    companion object {
        /** The look before any cover has answered: white, as buildPlayer set the accent, and no picture. */
        val Plain = CoverLook("", Color.White, null)
    }
}

/** The full screen player's own work with the engine: the colours and the picture it takes from the cover
 *  (paintWide), and the desktop's wave (WaveView) it draws along its bottom. */
interface PlayerLookRepository {
    /** paintWide's maths for [track]: null when the song has no picture to take them from, so that the look
     *  shown before stays. The answer for the last song asked is kept, so the same song is not worked out
     *  twice in a row. */
    suspend fun look(track: Track): CoverLook?

    /** waveLive(): the live wave is on AND the microphone permission, which Android asks for to read what the
     *  phone plays, is held now. */
    fun waveLive(): Boolean

    /** A new wave view for the player, following the phone's sound when [live]. When the phone will not share
     *  its sound the listener is told once (waveFailed), until the live setting changes. */
    fun wave(context: Context, live: Boolean): View

    /** Steers a view made by [wave]: its colour and whether it moves. */
    fun steer(view: View, color: Int, playing: Boolean)

    /** applyWaveLive(): whether a view made by [wave] follows the sound. Called only when that changes: a view
     *  that failed has let go of the sound by itself and must not be asked again on every redraw. */
    fun listen(view: View, live: Boolean)
}

val Container.playerLook: PlayerLookRepository
    get() = single(PlayerLookRepository::class) { EnginePlayerLookRepository(it) }

internal class EnginePlayerLookRepository(private val c: Container) : PlayerLookRepository {
    /** The last song's look. */
    @Volatile private var kept: CoverLook? = null

    /** waveFailedShown: whether the "cannot read the sound" toast was shown. */
    private var failedShown = false

    /** Arms the toast again whenever the live setting changes, as setWaveLive did. Started on first use, so
     *  that nothing of the container is touched while this repository is made. */
    private val rearm: Job by lazy {
        c.scopes.app.launch {
            c.settings.flow(Prefs.WaveLive).drop(1).collect { failedShown = false }
        }
    }

    override suspend fun look(track: Track): CoverLook? {
        val key = track.key()
        kept?.let { if (it.key == key) return it }
        val cover = c.artwork.bitmap(track) ?: return null
        val made = withContext(c.scopes.io) { paint(key, cover) }
        kept = made
        return made
    }

    override fun waveLive(): Boolean =
        c.settings.get(Prefs.WaveLive) && c.platform.granted(Manifest.permission.RECORD_AUDIO)

    override fun wave(context: Context, live: Boolean): View {
        // The first wave made starts the watch on the setting; later calls find it running.
        rearm.start()
        val view = WaveView(context)
        view.setOnFailure { failed() }
        view.setLive(live)
        return view
    }

    override fun steer(view: View, color: Int, playing: Boolean) {
        val wave = view as? WaveView ?: return
        wave.setColor(color)
        wave.setPlaying(playing)
    }

    override fun listen(view: View, live: Boolean) {
        (view as? WaveView)?.setLive(live)
    }

    /** waveFailed(): the visualizer could not start; the wave keeps its own motion. Said once. */
    private fun failed() {
        if (failedShown) return
        failedShown = true
        c.messages.toast(R.string.wave_live_failed)
    }

    /** Takes the background and the accent from the cover, as the desktop does. */
    private fun paint(key: String, cover: Bitmap): CoverLook {
        val average = Bitmap.createScaledBitmap(cover, 1, 1, true).getPixel(0, 0)
        // Shrunk to a few pixels and stretched back, the cover blurs once per song instead of on every frame.
        val blurred = Bitmap.createScaledBitmap(
            Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(cover, 10, 10, true), 40, 40, true),
            320,
            320,
            true,
        )
        val hsv = FloatArray(3)
        PlatformColor.colorToHSV(average, hsv)
        // A grey cover gives a white accent; any other is held between pale and moderate, and always light.
        hsv[1] = if (hsv[1] < 0.08f) 0f else max(0.3f, min(0.55f, hsv[1]))
        hsv[2] = 0.92f
        return CoverLook(key, Color(PlatformColor.HSVToColor(hsv)), blurred)
    }
}
