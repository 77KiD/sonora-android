package org.sonora.personal

import android.content.Context
import android.os.SystemClock
import android.util.Log
import org.json.JSONArray
import java.io.IOException
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * The SponsorBlock lookup, as the desktop does it: the sections the community marked in a YouTube video as a
 * sponsor, self-promotion or not music, which playback skips. Only the first four hex digits of the video id's
 * SHA-256 leave the phone; the video itself is picked out of the answer here.
 */
object SponsorBlock {
    private const val ENDPOINT = "https://sponsor.ajay.app/api/skipSegments/"
    private val CATEGORIES = arrayOf("music_offtopic", "sponsor", "selfpromo")

    /** Allows for rounding in the song's length and in what the community sent in. */
    const val TOLERANCE = 2000L

    /** A skipped section starting this close to zero still opens the song. */
    const val OPENING = 1000L
    private const val KEPT = 32
    private const val KEPT_FOR = 15 * 60 * 1000L
    private val io: ExecutorService = Executors.newSingleThreadExecutor()

    /** One section: where it starts and ends, and how long the recording it was marked on is, in milliseconds. */
    class Section(@JvmField val start: Long, @JvmField val end: Long, @JvmField val recording: Long) {
        /** Whether the section was marked on a recording of this length. An unknown or different length never causes a skip. */
        fun fits(duration: Long): Boolean = duration > 0 && abs(recording - duration) <= TOLERANCE
    }

    fun interface Found {
        fun sections(video: String, sections: MutableList<Section>)
    }

    @JvmStatic
    fun on(context: Context): Boolean = context.getSharedPreferences("view", 0).getBoolean("sponsorblock", false)

    private class Kept(val sections: MutableList<Section>) {
        val at: Long = SystemClock.elapsedRealtime()
    }

    private val cache: MutableMap<String, Kept> = object : LinkedHashMap<String, Kept>(KEPT, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Kept>): Boolean = size > KEPT
    }

    private fun kept(video: String): MutableList<Section>? {
        synchronized(cache) {
            val k = cache[video] ?: return null
            if (SystemClock.elapsedRealtime() - k.at > KEPT_FOR) {
                cache.remove(video)
                return null
            }
            return k.sections
        }
    }

    /** The sections of a video, sorted by start, told on the worker thread. A lookup that fails tells none and is asked again next time. */
    @JvmStatic
    fun find(video: String, found: Found) {
        val known = kept(video)
        if (known != null) {
            found.sections(video, known)
            return
        }
        io.execute {
            var sections: MutableList<Section> = ArrayList()
            try {
                sections = read(video)
                synchronized(cache) { cache[video] = Kept(sections) }
            } catch (e: Exception) {
                Log.w("Sonora", "sponsorblock lookup failed (" + e.javaClass.simpleName + ")")
            }
            found.sections(video, sections)
        }
    }

    @Throws(Exception::class)
    private fun read(video: String): MutableList<Section> {
        val hash = MessageDigest.getInstance("SHA-256").digest(video.toByteArray(Charsets.UTF_8))
        val prefix = String.format("%02x%02x", hash[0], hash[1])
        val categories = JSONArray()
        for (c in CATEGORIES) categories.put(c)
        val answer = try {
            Http.request(
                ENDPOINT + prefix + "?categories=" + URLEncoder.encode(categories.toString(), "UTF-8") +
                    "&actionTypes=" + URLEncoder.encode("[\"skip\"]", "UTF-8"),
                null, null,
            )
        } catch (e: IOException) {
            // No video under this prefix has a section.
            if ("HTTP 404" == e.message) return ArrayList()
            throw e
        }
        val videos = JSONArray(answer)
        val out = ArrayList<Section>()
        for (i in 0 until videos.length()) {
            val one = videos.optJSONObject(i)
            if (one == null || video != one.optString("videoID")) continue
            val found = one.optJSONArray("segments")
            if (found != null) {
                for (j in 0 until found.length()) {
                    val s = found.optJSONObject(j)
                    val range = s?.optJSONArray("segment")
                    if (s == null || range == null || range.length() < 2 || "skip" != s.optString("actionType") ||
                        s.optString("category") !in CATEGORIES
                    ) continue
                    val from = range.optDouble(0, Double.NaN)
                    val to = range.optDouble(1, Double.NaN)
                    val length = s.optDouble("videoDuration", 0.0)
                    if (from.isNaN() || to.isNaN() || from < 0 || !(to > from) || !(length > 0)) continue
                    val start = Math.round(from * 1000)
                    val end = Math.round(to * 1000)
                    val recording = Math.round(length * 1000)
                    if (end <= recording + TOLERANCE) out.add(Section(start, end, recording))
                }
            }
            break
        }
        out.sortWith { a, b -> a.start.compareTo(b.start) }
        return out
    }
}
