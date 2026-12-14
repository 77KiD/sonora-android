package org.sonora.personal

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import java.util.Locale
import java.util.function.BooleanSupplier

/**
 * Songs kept on the phone to play with no network. A song on the listener's own Jellyfin, Plex or Subsonic server
 * is fetched as the server sends it; a YouTube song is the audio the player already fetches, put where no limit
 * drops it. Spotify, Apple Music, Tidal and Deezer protect their songs, and none of those is kept.
 *
 * Songs are fetched one at a time while the app runs; what was waiting when the app stopped is asked for again.
 */
object Offline {
    /** Told, on the main thread, whenever a song arrived, failed or was removed. */
    @JvmField
    @Volatile
    var changed: Runnable? = null

    /** How many songs could not be fetched since the app started. */
    @JvmField
    @Volatile
    var failures = 0

    private val waiting = LinkedHashMap<String, Track>()
    private var worker: Thread? = null

    @Volatile
    private var working: String? = null
    private val main = Handler(Looper.getMainLooper())

    private fun kept(context: Context): SharedPreferences = context.getSharedPreferences("offline", 0)

    private fun folder(context: Context, source: String): File {
        val dir = File(File(context.filesDir, "offline"), source)
        dir.mkdirs()
        return dir
    }

    @Throws(Exception::class)
    private fun name(id: String): String {
        val out = StringBuilder()
        val digest = MessageDigest.getInstance("SHA-1").digest(id.toByteArray(charset("UTF-8")))
        for (i in 0 until 10) out.append(String.format("%02x", digest[i]))
        return out.toString()
    }

    /**
     * Says that something changed, once for all that changed in a row: taking a hundred songs off draws the page
     * of downloads again once, not a hundred times.
     */
    private fun tell() {
        main.removeCallbacks(TELL)
        main.post(TELL)
    }

    private val TELL = Runnable {
        val told = changed
        told?.run()
    }

    @JvmStatic
    fun can(context: Context, track: Track): Boolean =
        track.source == "youtube" || (MediaServer.own(track.source) && MediaServer.ready(context, track.source))

    /** The file a server's song was fetched into, or null when it is not kept. */
    @JvmStatic
    fun file(context: Context, track: Track): File? {
        if (!MediaServer.own(track.source)) return null
        return try {
            val o = JSONObject(kept(context).getString(track.key(), "").orEmpty())
            val f = File(folder(context, track.source), o.optString("file"))
            if (f.isFile && f.length() > 0) f else null
        } catch (e: Exception) {
            null
        }
    }

    @JvmStatic
    fun has(context: Context, track: Track): Boolean {
        if (!kept(context).contains(track.key())) return false
        return if (track.source == "youtube") YouTubeAudio.shelved(context, track.id) else file(context, track) != null
    }

    @JvmStatic
    fun waiting(track: Track): Boolean = synchronized(waiting) { waiting.containsKey(track.key()) }

    @JvmStatic
    fun pending(): Int = synchronized(waiting) { waiting.size }

    /** The songs kept, the last fetched first. */
    @JvmStatic
    fun list(context: Context): MutableList<Track> {
        val rows = ArrayList<Pair<Track, Long>>()
        for (entry in kept(context).all.entries) {
            try {
                val o = JSONObject(entry.value.toString())
                val t = Track.from(o.getJSONObject("track"))
                if (has(context, t)) rows.add(Pair(t, o.optLong("at")))
            } catch (ignored: Exception) {
            }
        }
        rows.sortWith { a, b -> b.second.compareTo(a.second) }
        val out = ArrayList<Track>()
        for (row in rows) out.add(row.first)
        return out
    }

    @JvmStatic
    fun bytes(context: Context): Long {
        var total = 0L
        for (value in kept(context).all.values) {
            try {
                total += JSONObject(value.toString()).optLong("bytes")
            } catch (ignored: Exception) {
            }
        }
        return total
    }

    /** A size as it is said: "12.3 MB", "1.2 GB". */
    @JvmStatic
    fun size(bytes: Long): String {
        if (bytes >= 1L shl 30) return String.format(Locale.ROOT, "%.1f GB", bytes / 1073741824f)
        return if (bytes >= 10L shl 20) "${bytes shr 20} MB" else String.format(Locale.ROOT, "%.1f MB", bytes / 1048576f)
    }

    /** Asks for songs to be kept. Those already kept or already asked for are passed over. */
    @JvmStatic
    fun want(context: Context, tracks: List<Track>) {
        val app = context.applicationContext
        synchronized(waiting) {
            for (t in tracks) if (can(app, t) && !has(app, t)) waiting.putIfAbsent(t.key(), t)
            val running = worker
            if (!waiting.isEmpty() && (running == null || !running.isAlive)) {
                val started = Thread({ work(app) }, "sonora-offline")
                worker = started
                started.isDaemon = true
                started.start()
            }
        }
        tell()
    }

    /** Takes a song off the phone, or out of the line when it is still waiting. */
    @JvmStatic
    fun remove(context: Context, track: Track) {
        synchronized(waiting) { waiting.remove(track.key()) }
        if (track.source == "youtube") {
            YouTubeAudio.unshelve(context, track.id)
        } else {
            file(context, track)?.delete()
        }
        kept(context).edit().remove(track.key()).apply()
        tell()
    }

    /** Takes every song of one service off the phone, as when its account is signed out. */
    @JvmStatic
    fun drop(context: Context, source: String) {
        val edit = kept(context).edit()
        for (key in kept(context).all.keys) if (key.startsWith("$source:")) edit.remove(key)
        edit.apply()
        val files = folder(context, source).listFiles()
        if (files != null) for (f in files) f.delete()
        synchronized(waiting) { waiting.values.removeIf { it.source == source } }
        tell()
    }

    private fun work(context: Context) {
        while (true) {
            val track: Track
            synchronized(waiting) {
                if (waiting.isEmpty()) {
                    working = null
                    return
                }
                track = waiting.values.iterator().next()
                working = track.key()
            }
            val key = track.key()
            try {
                val bytes: Long
                var file = ""
                if (track.source == "youtube") {
                    YouTubeAudio.download(context, track.id, BooleanSupplier { synchronized(waiting) { !waiting.containsKey(key) } })
                    bytes = YouTubeAudio.shelfSize(context, track.id)
                } else {
                    val made = fetch(context, track, key)
                    file = made.name
                    bytes = made.length()
                }
                val wanted = synchronized(waiting) { waiting.containsKey(key) }
                if (wanted) {
                    kept(context).edit().putString(
                        key,
                        JSONObject().put("track", track.json()).put("file", file).put("bytes", bytes)
                            .put("at", System.currentTimeMillis()).toString(),
                    ).apply()
                } else if (track.source == "youtube") {
                    YouTubeAudio.unshelve(context, track.id)
                } else {
                    File(folder(context, track.source), file).delete()
                }
            } catch (e: Exception) {
                val wanted = synchronized(waiting) { waiting.containsKey(key) }
                if (wanted) {
                    failures++
                    val said = if (e is IOException && e.message.toString().matches(Regex("[A-Za-z0-9_ ]{1,40}"))) e.message else ""
                    Log.w("Sonora", "offline " + track.source + " " + e.javaClass.simpleName + " " + said)
                }
            }
            synchronized(waiting) { waiting.remove(key) }
            tell()
        }
    }

    /** Fetches a server's song whole into its folder: first beside its name, so a song cut short is never taken for a whole one. */
    @Throws(Exception::class)
    private fun fetch(context: Context, track: Track, key: String): File {
        val address = MediaServer.stream(context, track)
        val connection = URI.create(address).toURL().openConnection() as HttpURLConnection
        connection.connectTimeout = 15000
        connection.readTimeout = 30000
        connection.setRequestProperty("User-Agent", "Sonora (Android)")
        val dir = folder(context, track.source)
        val part = File(dir, name(track.id) + ".part")
        try {
            val code = connection.responseCode
            if (code >= 400) throw IOException("HTTP $code")
            // A server that names no type is read as the word "null", which is none of the kinds below.
            val said: String? = connection.contentType
            val type = said.toString().lowercase(Locale.ROOT)
            val ending = when {
                type.contains("flac") -> "flac"
                type.contains("ogg") || type.contains("opus") -> "ogg"
                type.contains("mp4") || type.contains("m4a") -> "m4a"
                type.contains("aac") -> "aac"
                type.contains("wav") -> "wav"
                else -> "mp3"
            }
            var total = 0L
            connection.inputStream.use { input ->
                FileOutputStream(part).use { out ->
                    val buffer = ByteArray(1 shl 16)
                    while (true) {
                        val n = input.read(buffer)
                        if (n == -1) break
                        out.write(buffer, 0, n)
                        total += n
                        synchronized(waiting) { if (!waiting.containsKey(key)) throw IOException("cancelled") }
                    }
                }
            }
            val length = connection.contentLengthLong
            if (total == 0L || (length > 0 && total != length)) throw IOException("short")
            val whole = File(dir, name(track.id) + "." + ending)
            whole.delete()
            if (!part.renameTo(whole)) throw IOException("rename")
            return whole
        } finally {
            connection.disconnect()
            part.delete()
        }
    }
}
