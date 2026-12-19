package org.sonora.personal.data.lyrics

import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.sonora.personal.LocalMusic
import org.sonora.personal.LyricCache
import org.sonora.personal.MediaServer
import org.sonora.personal.NativeBridge
import org.sonora.personal.Track
import org.sonora.personal.data.Container
import org.sonora.personal.data.LYRIC_SERVICES
import org.sonora.personal.data.Prefs
import org.sonora.personal.data.traditionalLyrics
import java.util.Locale

/** How long a gap before a line has to be to count as an instrumental break, as on the desktop (LyricRow.BREAK). */
const val LYRIC_BREAK_MS = 5000L

/** A line's word times as wordTimes(line) made them: for each word its start, its end, and where in the line's
 *  text it ends. Kept as one array because the line being sung reads it on every frame. */
@Immutable
class WordTimes(private val times: LongArray) {
    /** How many words there are. */
    val count: Int get() = times.size / 3

    fun start(word: Int): Long = times[word * 3]

    fun end(word: Int): Long = times[word * 3 + 1]

    /** Where in the line's text the word ends (the letters of every word up to it). */
    fun endsAt(word: Int): Int = times[word * 3 + 2].toInt()

    /** The letters all the words spell, which is the length of the line's text. */
    val length: Int get() = endsAt(count - 1)
}

/** One line of lyrics. [start] is in ms; [romanized] is "" when there is none; [words] is null when the line's
 *  words are not timed or do not spell its text; [breakFrom] is where the instrumental break before this line
 *  starts, -1 when none leads up to it (only timed lyrics have breaks). */
@Immutable
class LyricLine(
    val text: String,
    val start: Long,
    val romanized: String,
    val words: WordTimes?,
    val breakFrom: Long,
)

/** The name under the last line of a sheet from lrc.red, and its link back ("" when there is none). */
@Immutable
data class LyricCredit(val name: String, val url: String)

/** What a lookup found, already romanized as the settings said when it was read. Empty [lines] = none found. */
@Immutable
class LyricsResult(val lines: List<LyricLine>, val synced: Boolean, val credit: LyricCredit?)

/** Where a song's lyrics come from (loadLyrics, main-5 §1.7), with their post-processing (romanized, main-4
 *  §1.18), and the lyrics already read (lyricHeld) and on their way (lyricAsked). */
interface LyricsRepository {
    /** Bumped by [lyricsChanged]: lyrics on screen were romanized as the settings then said and are read again. */
    val revision: StateFlow<Int>

    /** The lyrics already read for the song, or null. [locale] is the window's, which decides whether Simplified
     *  lines show in Traditional while nothing is stored for it. Call on the main thread. */
    fun held(track: Track, locale: Locale): LyricsResult?

    /** Reads a song's lyrics: the listener's own server, the file, what the lyric services answered before, the
     *  services themselves. Null = every lookup failed. A lookup already on its way is not started twice: the
     *  caller waits for that one. The lookup runs on to its end when the caller is cancelled, and what it found is
     *  held either way. The song's source must not be "radio". Call on the main thread. */
    suspend fun load(track: Track, locale: Locale): LyricsResult?

    /** lyricsChanged(): drops the lyrics held. Called by itself whenever a setting that shapes them changes
     *  (karaoke, the lyric services, romanization, its scripts, Traditional characters). */
    fun lyricsChanged()

    /** lyricServices(): the services left on. */
    fun services(): Set<String>

    /** chooseLyricServices' Save: stores the services left on (may be none) and drops the lyrics held. */
    fun setServices(ids: Set<String>)

    /** Whether the phone's animations are turned off (Settings.Global.ANIMATOR_DURATION_SCALE is 0): then the
     *  dots of a break stand still. */
    fun animationsOff(): Boolean
}

val Container.lyrics: LyricsRepository
    get() = single(LyricsRepository::class) { EngineLyricsRepository(it) }

/** How many songs' lyrics are held in memory (lyricHeld). */
private const val HELD = 8

internal class EngineLyricsRepository(private val c: Container) : LyricsRepository {
    /** A song's lyrics, and whether Simplified lines were put in Traditional for them: the old code held lyrics
     *  only as long as its window, so a window in another language read them again. */
    private class Held(val result: LyricsResult, val traditional: Boolean)

    /** lyricHeld: the last songs' lyrics, the one read longest ago going first. */
    private val held = object : LinkedHashMap<String, Held>(HELD, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Held>?): Boolean = size > HELD
    }

    /** lyricAsked: the lookups on their way, by song key. Touched on the main thread only. */
    private val asked = HashMap<String, Deferred<LyricsResult?>>()

    private val _revision = MutableStateFlow(0)

    /** Follows the settings that shape lyrics. Started on first use, so that nothing of the container is touched
     *  while this repository is made. */
    private val watch: Job by lazy {
        c.scopes.app.launch {
            merge(
                c.settings.flow(Prefs.KaraokeLyrics).drop(1).map { },
                c.settings.flow(Prefs.LyricServices).drop(1).map { },
                c.settings.flow(Prefs.RomanizedLyrics).drop(1).map { },
                c.settings.flow(Prefs.RomanizedScripts).drop(1).map { },
                c.settings.flow(Prefs.TraditionalLyrics).drop(1).map { },
            ).collect { lyricsChanged() }
        }
    }

    override val revision: StateFlow<Int>
        get() {
            watch.start()
            return _revision.asStateFlow()
        }

    override fun held(track: Track, locale: Locale): LyricsResult? {
        watch.start()
        val traditional = c.settings.traditionalLyrics(locale)
        synchronized(held) {
            val kept = held[track.key()] ?: return null
            if (kept.traditional != traditional) {
                held.remove(track.key())
                return null
            }
            return kept.result
        }
    }

    override suspend fun load(track: Track, locale: Locale): LyricsResult? {
        watch.start()
        val key = track.key()
        val running = asked[key] ?: start(track, key, locale).also {
            asked[key] = it
            it.start()
        }
        return running.await()
    }

    private fun start(track: Track, key: String, locale: Locale): Deferred<LyricsResult?> {
        // Read on the main thread, as the old code read them before it went to work.
        val karaoke = c.settings.get(Prefs.KaraokeLyrics)
        val on = c.settings.get(Prefs.LyricServices)
        val scripts = if (c.settings.get(Prefs.RomanizedLyrics)) c.settings.get(Prefs.RomanizedScripts) else emptySet()
        val traditional = c.settings.traditionalLyrics(locale)
        // A song from a feed may not say how long it is; the player knows once it plays.
        val now = c.playback.state.value.track
        val length = if (track.duration > 0) track.duration else if (now === track) c.playback.progress.value.durationMs else 0L
        return c.scopes.app.async(start = CoroutineStart.LAZY) {
            val began = SystemClock.elapsedRealtime()
            val result = try {
                withContext(c.scopes.io) {
                    val found = try {
                        read(track, key, length, karaoke, on, scripts, traditional)
                    } catch (e: Exception) {
                        // Whatever went wrong, the song is shown as one whose lyrics cannot be loaded.
                        Log.w("Sonora", "lyrics failed: " + e.message)
                        null
                    }
                    Log.i("Sonora", "lyrics read in " + (SystemClock.elapsedRealtime() - began) + "ms")
                    found
                }
            } finally {
                asked.remove(key)
            }
            if (result != null) synchronized(held) { held[key] = Held(result, traditional) }
            result
        }
    }

    /** loadLyrics' work on io: the lookups in their order, then romanized(). */
    private fun read(
        track: Track,
        key: String,
        length: Long,
        karaoke: Boolean,
        on: Set<String>,
        scripts: Set<String>,
        traditional: Boolean,
    ): LyricsResult? {
        val app = c.app
        var found: JSONObject? = null
        // A song from the listener's own server shows the lyrics the server keeps for it, when it keeps any.
        if (MediaServer.own(track.source) && MediaServer.ready(app, track.source)) found = MediaServer.lyrics(app, track)
        // A file on the phone shows the lyrics written inside it before any are looked for elsewhere.
        if (track.source == "local") found = LocalMusic.lyrics(app, track)
        // A lyric service that is asked learns the song is played: what it answered is kept, and it is asked once
        // and not each time the song plays. Only the services the listener left on are asked.
        if (found == null) {
            val sources = JSONArray()
            val named = StringBuilder()
            for (service in LYRIC_SERVICES) {
                if (service in on) {
                    sources.put(service)
                    named.append(service).append(' ')
                }
            }
            val song = key + if (karaoke) "|words" else "|lines"
            val services = named.toString()
            found = LyricCache.read(app, song, services)
            if (found != null) {
                Log.i("Sonora", "lyrics kept on the phone, nobody asked")
            } else {
                try {
                    found = NativeBridge.INSTANCE.call(
                        "lyrics",
                        JSONObject()
                            .put("source", track.source)
                            .put("id", track.id)
                            .put("title", track.title)
                            .put("artist", track.artist)
                            .put("duration", length)
                            .put("words", karaoke)
                            .put("sources", sources),
                    )
                    LyricCache.write(app, song, services, found)
                } catch (e: Exception) {
                    Log.w("Sonora", "lyrics failed: " + e.message)
                }
            }
        }
        val done = found ?: return null
        return resultOf(romanized(done, scripts, traditional))
    }

    override fun lyricsChanged() {
        synchronized(held) { held.clear() }
        _revision.update { it + 1 }
    }

    override fun services(): Set<String> = c.settings.get(Prefs.LyricServices)

    override fun setServices(ids: Set<String>) {
        c.settings.set(Prefs.LyricServices, ids.toSet())
        lyricsChanged()
    }

    override fun animationsOff(): Boolean =
        Settings.Global.getFloat(c.app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
}

/** romanized(found), main-4 §1.18: puts a Chinese song's Simplified lines in Traditional characters when the
 *  listener reads those, and adds each line's romanization when the song is in a script the listener reads so;
 *  the lines stay as they were when this cannot be done. */
private fun romanized(found: JSONObject, scripts: Set<String>, traditional: Boolean): JSONObject {
    val lines = found.optJSONArray("lines")
    if (lines == null || lines.length() == 0 || (scripts.isEmpty() && !traditional)) return found
    try {
        val done = NativeBridge.INSTANCE.call(
            "romanize",
            JSONObject().put("lines", lines).put("scripts", JSONArray(scripts)).put("traditional", traditional),
        ).optJSONArray("lines")
        if (done != null && done.length() == lines.length()) found.put("lines", done)
    } catch (e: Exception) {
        Log.w("Sonora", "romanize failed: " + e.message)
    }
    return found
}

/** The answer as showLyricLines read it: each line's text, start, romanization, word times and the break before
 *  it; whether the lines are timed; the credit. */
private fun resultOf(found: JSONObject): LyricsResult {
    val synced = found.optBoolean("synced")
    val lines = found.optJSONArray("lines")
    val made = ArrayList<LyricLine>(lines?.length() ?: 0)
    var sungTo = 0L
    if (lines != null) {
        for (i in 0 until lines.length()) {
            // A line that is not an object has nothing to show.
            val line = lines.optJSONObject(i) ?: continue
            val start = line.optLong("start")
            // An instrumental break: five seconds or more from where the line before was sung to, as the desktop
            // has it.
            val breakFrom = if (synced && start - sungTo >= LYRIC_BREAK_MS) sungTo else -1L
            sungTo = sungEnd(line, start)
            made.add(LyricLine(line.optString("text"), start, line.optString("romanized", ""), wordTimes(line), breakFrom))
        }
    }
    val credit = found.optJSONObject("credit")
    val named = credit?.optString("name").orEmpty()
    return LyricsResult(
        made,
        synced,
        if (named.isEmpty()) null else LyricCredit(named, credit?.optString("url").orEmpty()),
    )
}

/** wordTimes(line): a line's word times, or null when it has none or its words do not spell the text shown: a
 *  line put into Traditional characters keeps its words only while each still stands where it stood. */
private fun wordTimes(line: JSONObject): WordTimes? {
    val words = line.optJSONArray("words")
    if (words == null || words.length() == 0) return null
    val times = LongArray(words.length() * 3)
    var at = 0
    for (i in 0 until words.length()) {
        val word = words.optJSONObject(i) ?: return null
        at += word.optString("text").length
        times[i * 3] = word.optLong("start")
        times[i * 3 + 1] = word.optLong("end")
        times[i * 3 + 2] = at.toLong()
    }
    return if (at == line.optString("text").length) WordTimes(times) else null
}

/** sungEnd(line, start): where a line's singing ends: its last sung word's end, or the end it was given. A line
 *  timed only by its start says nothing of when it ends, and then counts as sung up to the next line, unless it is
 *  empty: an empty line marks where the singing stopped. */
private fun sungEnd(line: JSONObject, start: Long): Long {
    val words = line.optJSONArray("words")
    if (words != null) {
        for (i in words.length() - 1 downTo 0) {
            val word = words.optJSONObject(i)
            if (word != null && word.optString("text").trim { it <= ' ' }.isNotEmpty()) {
                return maxOf(start, maxOf(word.optLong("start"), word.optLong("end")))
            }
        }
    }
    val end = line.optLong("end")
    if (end > start) return end
    return if (line.optString("text").trim { it <= ' ' }.isEmpty()) start else Long.MAX_VALUE
}
