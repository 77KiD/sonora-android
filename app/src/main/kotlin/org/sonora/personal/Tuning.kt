package org.sonora.personal

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioManager
import android.media.audiofx.DynamicsProcessing
import android.os.Build
import android.util.Log
import java.util.regex.Pattern
import kotlin.math.abs

/**
 * The equalizer: the desktop's ten bands, one an octave, and its presets, played by Android's own effect on the
 * audio session every player of Sonora's shares. It shapes what Sonora itself plays: files, servers, YouTube's
 * sound, Tidal, Apple Music and Deezer. A YouTube video drawn by the page, and Spotify, which its own app plays,
 * are not Sonora's sound to shape.
 *
 * A curve that raises a band is played under a preamp that lowers the whole by as much, as the desktop does, so
 * a raised band never clips.
 */
object Tuning {
    @JvmField
    val BANDS = floatArrayOf(31.25f, 62.5f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f)

    const val RANGE = 12f

    @JvmField
    val PRESETS = arrayOf(
        "flat", "bass-boost", "bass-reducer", "treble-boost", "vocal", "rock", "pop", "jazz", "classical", "electronic",
        "acoustic", "loudness",
    )

    private val CURVES = arrayOf(
        floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
        floatArrayOf(6f, 5f, 4f, 2.5f, 1f, 0f, 0f, 0f, 0f, 0f),
        floatArrayOf(-6f, -5f, -4f, -2.5f, -1f, 0f, 0f, 0f, 0f, 0f),
        floatArrayOf(0f, 0f, 0f, 0f, 0f, 1f, 2.5f, 4f, 5f, 6f),
        floatArrayOf(-2f, -3f, -3f, 1f, 4f, 4f, 3f, 1.5f, 0f, -1.5f),
        floatArrayOf(5f, 4f, 3f, 1f, -0.5f, -1f, 0.5f, 2.5f, 3.5f, 4.5f),
        floatArrayOf(-1.5f, -1f, 0f, 2f, 4f, 4f, 2f, 0f, -1f, -1.5f),
        floatArrayOf(4f, 3f, 1.5f, 2f, -1.5f, -1.5f, 0f, 1.5f, 3f, 4f),
        floatArrayOf(4.5f, 3.5f, 3f, 2.5f, -1.5f, -1.5f, 0f, 2.5f, 3.5f, 4f),
        floatArrayOf(4.5f, 4f, 1f, 0f, -2f, 2f, 1f, 1.5f, 4f, 5f),
        floatArrayOf(5f, 4.5f, 3.5f, 1f, 2f, 1.5f, 3.5f, 4f, 3.5f, 2f),
        floatArrayOf(6f, 4f, 0f, 0f, -2f, 0f, -1f, -5f, 5f, 1f),
    )

    private var session = 0
    private var effect: DynamicsProcessing? = null

    /** Whether this phone has the effect the equalizer is made of. */
    @JvmStatic
    fun available(): Boolean = Build.VERSION.SDK_INT >= 28

    /** The audio session every player of Sonora's plays in, which is what the effect is attached to. */
    @JvmStatic
    @Synchronized
    fun session(context: Context): Int {
        if (session == 0) {
            session = (context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager).generateAudioSessionId()
        }
        return session
    }

    private fun prefs(context: Context): SharedPreferences = context.applicationContext.getSharedPreferences("view", 0)

    @JvmStatic
    fun on(context: Context): Boolean = prefs(context).getBoolean("eq_on", false)

    @JvmStatic
    fun gains(context: Context): FloatArray {
        val out = FloatArray(BANDS.size)
        // Split as Java's String.split does: what is empty at the end is not counted.
        val kept = Pattern.compile(",").split(prefs(context).getString("eq_gains", "")!!)
        if (kept.size == out.size) {
            try {
                for (i in out.indices) out[i] = maxOf(-RANGE, minOf(RANGE, kept[i].toFloat()))
            } catch (e: NumberFormatException) {
                return FloatArray(BANDS.size)
            }
        }
        return out
    }

    @JvmStatic
    fun preset(which: Int): FloatArray = CURVES[which].clone()

    /** The preset a curve spells, or -1 for one shaped by hand. */
    @JvmStatic
    fun presetOf(gains: FloatArray): Int {
        for (p in CURVES.indices) {
            if (gains.indices.all { abs(CURVES[p][it] - gains[it]) < 0.1f }) return p
        }
        return -1
    }

    @JvmStatic
    fun set(context: Context, on: Boolean, gains: FloatArray) {
        prefs(context).edit().putBoolean("eq_on", on).putString("eq_gains", gains.joinToString(",")).apply()
        apply(context)
    }

    /** Makes what plays follow the setting: the effect is made when the equalizer is on and let go when it is off. */
    @JvmStatic
    @Synchronized
    fun apply(context: Context) {
        if (!available()) return
        try {
            if (!on(context)) {
                release()
                return
            }
            val gains = gains(context)
            val shaping = effect ?: run {
                val shape = DynamicsProcessing.Config.Builder(
                    DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2, true, BANDS.size, false, 0, false, 0, false,
                ).build()
                DynamicsProcessing(0, session(context), shape).also { effect = it }
            }
            val curve = DynamicsProcessing.Eq(true, true, BANDS.size)
            var most = 0f
            for (i in BANDS.indices) {
                // A band is named by where it ends: half an octave above its centre, and the last one at the top of hearing.
                val band = curve.getBand(i)
                band.isEnabled = true
                band.cutoffFrequency = if (i == BANDS.size - 1) 20000f else (BANDS[i] * Math.sqrt(2.0)).toFloat()
                band.gain = gains[i]
                most = maxOf(most, gains[i])
            }
            shaping.setPreEqAllChannelsTo(curve)
            shaping.setInputGainAllChannelsTo(-most)
            shaping.setEnabled(true)
        } catch (e: Throwable) {
            Log.w("Sonora", "equalizer: " + e.javaClass.simpleName)
            release()
        }
    }

    @JvmStatic
    @Synchronized
    fun release() {
        effect?.let { held ->
            try {
                held.setEnabled(false)
                held.release()
            } catch (ignored: Throwable) {
            }
            effect = null
        }
    }
}
