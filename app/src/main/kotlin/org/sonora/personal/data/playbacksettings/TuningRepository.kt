package org.sonora.personal.data.playbacksettings

import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.sonora.personal.MediaServer
import org.sonora.personal.R
import org.sonora.personal.Tuning
import org.sonora.personal.YouTubeAudio
import org.sonora.personal.data.Container
import org.sonora.personal.data.Sources

/** What the Playback tab of the settings asks the engine that no shared repository offers (main-4 §1.13,
 *  main-2 §1.14): the equalizer (Tuning), the values the quality and format rows show as the engine reads
 *  them, and the YouTube audio cache. */
interface TuningRepository {
    /** Tuning.available(): the phone has the effect the equalizer is made of (API 28 and later). */
    val available: Boolean
    /** Tuning.BANDS: the centre of each of the ten bands, in hertz. */
    val bands: List<Float>
    /** Tuning.RANGE: a band goes from minus this to plus this many decibels. */
    val range: Float
    /** Tuning.on: the equalizer is on (pref view/eq_on). */
    fun on(): Boolean
    /** Tuning.gains: the stored gain of each band, flat when nothing usable is stored. */
    fun gains(): List<Float>
    /** Tuning.preset(which): the curve of a preset, one gain a band. */
    fun preset(which: Int): List<Float>
    /** Tuning.presetOf: the preset a curve spells, or -1 for one shaped by hand. */
    fun presetOf(gains: List<Float>): Int
    /** Tuning.set: stores the setting and makes what plays follow it at once. */
    fun set(on: Boolean, gains: List<Float>)

    /** The stream quality as the rows show it: "hires" when MediaServer.hiRes, else YouTubeAudio.quality. */
    fun quality(): String
    /** MediaServer.format: the format a Jellyfin or Subsonic server is asked for. */
    fun serverFormat(): String
    /** The format row is there only while Jellyfin or Subsonic is signed in (Plex always sends the file). */
    fun serverSignedIn(): Boolean

    /** YouTubeAudio.LIMITS: the sizes the cache may be given, in megabytes. */
    val cacheLimits: List<Int>
    /** YouTubeAudio.limit: the chosen size in megabytes; a stored value that is not one of the sizes reads 300. */
    fun cacheLimit(): Int
    /** YouTubeAudio.cached: what the kept audio takes up now, in bytes; null until it was first read. */
    val cached: StateFlow<Long?>
    /** Reads the size of the cache again, on IO. */
    fun readCached()
    /** clearCache's work: YouTubeAudio.clear on IO, then the toast R.string.cache_cleared and a new reading of
     *  the size. It runs on the application scope, so the toast comes also when the page was left meanwhile. */
    fun clearCache()
}

internal class EngineTuningRepository(private val c: Container) : TuningRepository {
    private val size = MutableStateFlow<Long?>(null)
    private var reading: Job? = null

    override val available: Boolean get() = Tuning.available()
    override val bands: List<Float> = Tuning.BANDS.toList()
    override val range: Float get() = Tuning.RANGE

    override fun on(): Boolean = Tuning.on(c.app)
    override fun gains(): List<Float> = Tuning.gains(c.app).toList()
    override fun preset(which: Int): List<Float> = Tuning.preset(which).toList()
    override fun presetOf(gains: List<Float>): Int = Tuning.presetOf(gains.toFloatArray())
    override fun set(on: Boolean, gains: List<Float>) = Tuning.set(c.app, on, gains.toFloatArray())

    override fun quality(): String = if (MediaServer.hiRes(c.app)) "hires" else YouTubeAudio.quality(c.app)
    override fun serverFormat(): String = MediaServer.format(c.app)
    override fun serverSignedIn(): Boolean =
        MediaServer.ready(c.app, Sources.JELLYFIN) || MediaServer.ready(c.app, Sources.SUBSONIC)

    override val cacheLimits: List<Int> = YouTubeAudio.LIMITS.toList()
    override fun cacheLimit(): Int = YouTubeAudio.limit(c.app)
    override val cached: StateFlow<Long?> = size.asStateFlow()

    override fun readCached() {
        // A newer reading makes an older one stale; only the last one says the size.
        reading?.cancel()
        reading = c.scopes.app.launch { size.value = withContext(c.scopes.io) { YouTubeAudio.cached(c.app) } }
    }

    override fun clearCache() {
        c.scopes.app.launch {
            withContext(c.scopes.io) { YouTubeAudio.clear(c.app) }
            c.messages.toast(R.string.cache_cleared)
            readCached()
        }
    }
}

/** The one TuningRepository of the process. */
val Container.tuning: TuningRepository
    get() = single(TuningRepository::class) { EngineTuningRepository(it) }
