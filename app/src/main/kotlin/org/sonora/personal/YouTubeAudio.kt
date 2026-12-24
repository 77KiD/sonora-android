package org.sonora.personal

import android.content.Context
import android.media.MediaDataSource
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.function.BooleanSupplier
import kotlin.math.pow

/**
 * A YouTube song as the desktop Sonora plays it: the audio stream itself, with no video and no player page.
 * The native library (ytmusic) names the stream; this class downloads it the way the desktop's ranged download
 * does. The stream host answers a range of a mebibyte at full speed, so the file is asked for a mebibyte at a
 * time; a range that stalls is asked for again from the byte it stopped at, and a url the host refuses is
 * renewed once. A song that has arrived whole is kept (the desktop's vault), so playing it again asks YouTube
 * for nothing.
 */
class YouTubeAudio private constructor(
    private val id: String,
    url: String,
    private val agent: String,
    private val length: Int,
    private val kept: File,
    private val facts: File,
    private val factsText: String,
) : MediaDataSource() {
    @Volatile
    private var url: String = url
    private val chunks = (length + CHUNK - 1) / CHUNK
    private val data = ByteArray(length)

    /** How many bytes of each mebibyte have arrived. */
    private val filled = IntArray(chunks)

    // java.lang.Object, for its wait and notifyAll.
    @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN")
    private val lock = Object()

    /** The mebibyte the download goes on from: the start, or the one a read past the download waited for. */
    private var cursor = 0

    /** The byte the player last read up to. */
    @Volatile
    private var readHead = 0L

    @Volatile
    private var closed = false

    @Volatile
    private var failure: IOException? = null
    private var renewed = false

    /** A download: the whole song is fetched at once, not a little ahead of a player. */
    @Volatile
    private var eager = false

    /** The song has been written where it is kept, or could not be. */
    @Volatile
    private var done = false

    init {
        val download = Thread({ download() }, "youtube-audio")
        download.isDaemon = true
        download.start()
    }

    private fun size(chunk: Int): Int = minOf(CHUNK, length - chunk * CHUNK)

    /** The mebibyte to ask for next: the first that has not arrived from where the song is read, then the ones before it. */
    private fun next(): Int {
        synchronized(lock) {
            for (i in 0 until chunks) {
                val c = (cursor + i) % chunks
                if (filled[c] < size(c)) return c
            }
            return -1
        }
    }

    private fun download() {
        var failures = 0
        while (!closed) {
            val chunk = next()
            if (chunk < 0) {
                keep()
                return
            }
            // Far enough ahead of the player, unless a read is waiting on this very range: the download rests.
            val rest = synchronized(lock) { !eager && chunk != cursor && chunk.toLong() * CHUNK > readHead + LEAD }
            if (rest) {
                try {
                    Thread.sleep(400)
                } catch (interrupted: InterruptedException) {
                    return
                }
                continue
            }
            val have = synchronized(lock) { filled[chunk] }
            val start = chunk.toLong() * CHUNK + have
            val end = chunk.toLong() * CHUNK + size(chunk) - 1
            var connection: HttpURLConnection? = null
            try {
                @Suppress("DEPRECATION")
                val opened = URL(url).openConnection() as HttpURLConnection
                connection = opened
                opened.connectTimeout = STALL
                opened.readTimeout = STALL
                opened.setRequestProperty("User-Agent", agent)
                opened.setRequestProperty("Accept-Encoding", "identity")
                opened.setRequestProperty("Origin", "https://www.youtube.com")
                opened.setRequestProperty("Referer", "https://www.youtube.com/")
                opened.setRequestProperty("Range", "bytes=$start-$end")
                val status = opened.responseCode
                if (status == 403 || status == 404 || status == 410) {
                    // The host stopped serving this url: a fresh one of the same file is asked for, once.
                    if (renewed) throw Refused(status)
                    renewed = true
                    val told = JSONObject(factsText)
                    val fresh = resolve(id, told.optInt("ceiling"), told.optBoolean("opus"), told.optBoolean("premium"))
                    if (fresh.optLong("length") != length.toLong()) throw Refused(status)
                    url = fresh.getString("url")
                    Log.i("Sonora", "youtube audio url renewed for $id")
                    continue
                }
                if (status != 206 && status != 200) throw IOException("status $status")
                opened.inputStream.use { input ->
                    var at = start.toInt()
                    val stop = end.toInt() + 1
                    while (at < stop && !closed) {
                        val n = input.read(data, at, stop - at)
                        if (n <= 0) break
                        at += n
                        synchronized(lock) {
                            filled[chunk] = at - chunk * CHUNK
                            lock.notifyAll()
                        }
                        failures = 0
                    }
                }
            } catch (refused: Refused) {
                fail(IOException("youtube_stream_refused"))
                return
            } catch (e: Exception) {
                // The range is asked for again from the byte it stopped at.
                if (++failures >= RETRIES) {
                    fail(IOException("youtube_stream_stalled"))
                    return
                }
                try {
                    Thread.sleep(700)
                } catch (interrupted: InterruptedException) {
                    return
                }
            } finally {
                connection?.disconnect()
            }
        }
    }

    private class Refused(status: Int) : Exception("refused $status")

    private fun fail(e: IOException) {
        Log.w("Sonora", "youtube audio failed: " + e.message)
        failure = e
        synchronized(lock) { lock.notifyAll() }
    }

    /** The whole song has arrived: it is kept, so playing it again asks YouTube for nothing. */
    private fun keep() {
        if (closed) return
        try {
            val part = File(kept.path + ".part")
            FileOutputStream(part).use { it.write(data) }
            FileOutputStream(facts).use { it.write(factsText.toByteArray(Charsets.UTF_8)) }
            if (part.renameTo(kept)) trim(kept.parentFile!!)
        } catch (e: Exception) {
            Log.w("Sonora", "youtube audio not kept: $e")
        } finally {
            done = true
        }
    }

    @Throws(IOException::class)
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position >= length) return -1
        val at = position.toInt()
        val chunk = at / CHUNK
        val inside = at - chunk * CHUNK
        val deadline = System.currentTimeMillis() + PATIENCE
        synchronized(lock) {
            while (filled[chunk] <= inside) {
                if (closed) throw IOException("closed")
                failure?.let { throw it }
                // A seek past the download: the download goes on from here once the range in hand is in.
                cursor = chunk
                val left = deadline - System.currentTimeMillis()
                if (left <= 0) throw IOException("youtube_stream_timeout")
                try {
                    lock.wait(minOf(left, 500L))
                } catch (e: InterruptedException) {
                    throw IOException("interrupted")
                }
            }
            val n = minOf(size, filled[chunk] - inside)
            System.arraycopy(data, at, buffer, offset, n)
            readHead = (at + n).toLong()
            return n
        }
    }

    override fun getSize(): Long = length.toLong()

    override fun close() {
        closed = true
        synchronized(lock) { lock.notifyAll() }
    }

    /** What plays: a kept file, or a stream arriving. */
    class Song(
        @JvmField val file: File?,
        @JvmField val stream: MediaDataSource?,
        @JvmField val gain: Float,
        @JvmField val bitrate: Int,
    ) {
        fun close() {
            if (stream != null) {
                try {
                    stream.close()
                } catch (ignored: IOException) {
                }
            }
        }
    }

    companion object {
        /** How much one request asks for. */
        private const val CHUNK = 1024 * 1024

        /** How long a request or a read may go without a byte before the range is asked for again. */
        private const val STALL = 8000

        /** How many times in a row the same byte may be asked for before the stream gives up. */
        private const val RETRIES = 3

        /** How long a read waits for bytes that are on their way. */
        private const val PATIENCE = 15000L

        /** A song longer than this is not held in memory; it plays in the player page instead. */
        private const val LONGEST = 64L * 1024 * 1024

        /**
         * How far past what the player has read the download runs: with the mebibyte in hand, a minute of sound or more. A song skipped early
         * then costs its start, not all of it.
         */
        private const val LEAD = CHUNK / 2

        /** How much the kept songs may take up before the oldest are dropped. */
        @Volatile
        private var vaultLimit = 300L * 1024 * 1024

        /** The sizes the listener may give the kept songs, in mebibytes. */
        @JvmField
        val LIMITS = intArrayOf(100, 300, 1024, 3072)

        /** What a file's name is made of; anything else in a song's id is cut. */
        private val UNSAFE = Regex("[^A-Za-z0-9_-]")

        @JvmStatic
        fun limit(context: Context): Int {
            val chosen = context.getSharedPreferences("view", 0).getInt("cache_limit", 300)
            return if (chosen in LIMITS) chosen else 300
        }

        /** How much the kept songs take up now. Downloads are not among them. */
        @JvmStatic
        fun cached(context: Context): Long {
            var total = 0L
            val files = vault(context).listFiles()
            if (files != null) {
                for (f in files) total += f.length()
            }
            return total
        }

        /** Drops every kept song. A song playing from one goes on to its end, as the file lives until it is closed. */
        @JvmStatic
        fun clear(context: Context) {
            vault(context).listFiles()?.forEach { it.delete() }
        }

        /** Where downloaded songs are: the app's own files, which neither the limit above nor the phone's cache clearing touches. */
        private fun shelf(context: Context): File {
            val dir = File(File(context.filesDir, "offline"), "youtube")
            dir.mkdirs()
            return dir
        }

        @JvmStatic
        fun shelved(context: Context, id: String): Boolean {
            val f = File(shelf(context), safe(id) + ".m4a")
            return f.isFile && f.length() > 0
        }

        @JvmStatic
        fun shelfSize(context: Context, id: String): Long = File(shelf(context), safe(id) + ".m4a").length()

        @JvmStatic
        fun unshelve(context: Context, id: String) {
            File(shelf(context), safe(id) + ".m4a").delete()
            File(shelf(context), safe(id) + ".json").delete()
        }

        /**
         * Puts a song on the shelf: the kept one when there is one, else the whole stream, fetched without waiting on a player.
         * Not for the main thread. `cancelled` is asked as the song arrives.
         */
        @JvmStatic
        @Throws(Exception::class)
        fun download(context: Context, id: String, cancelled: BooleanSupplier) {
            val dir = shelf(context)
            val whole = File(dir, safe(id) + ".m4a")
            val part = File(dir, safe(id) + ".part")
            if (whole.isFile && whole.length() > 0) return
            val song = open(context, id)
            try {
                var from = song.file
                val stream = song.stream
                if (stream is YouTubeAudio) {
                    stream.eager = true
                    while (!stream.done) {
                        stream.failure?.let { throw it }
                        if (cancelled.asBoolean) throw IOException("cancelled")
                        Thread.sleep(300)
                    }
                    from = stream.kept
                }
                if (from == null || !from.isFile || from.length() == 0L) throw IOException("not_kept")
                Files.copy(from.toPath(), part.toPath(), StandardCopyOption.REPLACE_EXISTING)
                val facts = File(from.parentFile, safe(id) + ".json")
                if (facts.isFile) Files.copy(facts.toPath(), File(dir, safe(id) + ".json").toPath(), StandardCopyOption.REPLACE_EXISTING)
                if (!part.renameTo(whole)) throw IOException("rename")
            } finally {
                song.close()
                part.delete()
            }
        }

        private fun vault(context: Context): File {
            val dir = File(context.cacheDir, "youtube-audio")
            dir.mkdirs()
            return dir
        }

        private fun safe(id: String): String = id.replace(UNSAFE, "")

        /** A louder song is brought down to the reference level; a quieter one is never raised, as nothing says how far it can go. */
        private fun gain(loudnessDb: Double): Float = if (loudnessDb > 0) 10.0.pow(-loudnessDb / 20).toFloat() else 1f

        /**
         * How good a stream is asked for: "lossless" for a song as it was stored where a service has it so, "high" for the best
         * that is not, "normal" or "low" to spend less data. It starts with the next song.
         */
        @JvmStatic
        fun quality(context: Context): String {
            // Asked for with a default, the setting is never missing.
            val q = context.getSharedPreferences("view", 0).getString("stream_quality", "lossless")!!
            return if (q == "high" || q == "normal" || q == "low") q else "lossless"
        }

        /**
         * The most bits a second a YouTube stream may carry at that quality, or 0 for no limit. YouTube has nothing lossless: its
         * best is what "lossless" and "high" both play, and that is its Opus stream, which carries more than its AAC one: the
         * 256 kbps one for a signed-in Premium account, the 160 kbps one for everyone else. "normal" stays with the AAC stream,
         * and "low" takes the smallest Opus one.
         */
        private fun ceiling(quality: String): Int = if (quality == "low") 70_000 else if (quality == "normal") 160_000 else 0

        private fun opus(quality: String): Boolean = quality != "normal"

        /** How much a quality asks for, to tell whether a kept song is good enough for it. */
        private fun rank(quality: String): Int = if (quality == "low") 0 else if (quality == "normal") 1 else 2

        /** Opens a song: from the vault when it is kept there, else from the stream host. Not for the main thread. */
        @JvmStatic
        @Throws(Exception::class)
        fun open(context: Context, id: String): Song {
            val dir = vault(context)
            val kept = File(dir, safe(id) + ".m4a")
            val facts = File(dir, safe(id) + ".json")
            val quality = quality(context)
            val ceiling = ceiling(quality)
            var loudness = 0.0
            var bitrate = 0
            var rank = 1
            vaultLimit = limit(context) * 1024L * 1024L
            // A downloaded song plays as it was fetched, whatever quality is asked for now, and asks the network for nothing.
            val shelved = File(shelf(context), safe(id) + ".m4a")
            if (shelved.isFile && shelved.length() > 0) {
                try {
                    val f = JSONObject(String(Files.readAllBytes(File(shelf(context), safe(id) + ".json").toPath()), Charsets.UTF_8))
                    loudness = f.optDouble("loudness", 0.0)
                    bitrate = f.optInt("bitrate")
                } catch (ignored: Exception) {
                }
                Log.i("Sonora", "youtube audio from the downloads $id")
                return Song(shelved, null, gain(loudness), bitrate)
            }
            try {
                val f = JSONObject(String(Files.readAllBytes(facts.toPath()), Charsets.UTF_8))
                loudness = f.optDouble("loudness", 0.0)
                bitrate = f.optInt("bitrate")
                rank = f.optInt("rank", 1)
            } catch (ignored: Exception) {
            }
            // A song kept while less was asked for is fetched again once more is; one kept at its best serves any quality.
            // A song kept before there was a choice is the AAC stream, which is what "normal" asks for.
            if (kept.isFile && kept.length() > 0 && rank >= rank(quality)) {
                kept.setLastModified(System.currentTimeMillis())
                Log.i("Sonora", "youtube audio from the vault $id")
                return Song(kept, null, gain(loudness), bitrate)
            }
            val format = try {
                resolve(id, ceiling, opus(quality), true)
            } catch (refused: Exception) {
                // No stream url from any client: the song may be served only over SABR, which is fetched whole into the vault.
                return sabr(id, quality, ceiling, kept, facts) ?: throw refused
            }
            val length = format.optLong("length")
            if (length <= 0 || length > LONGEST) throw IOException("youtube_stream_length")
            loudness = if (format.isNull("loudness")) 0.0 else format.optDouble("loudness", 0.0)
            val stream = YouTubeAudio(
                id, format.getString("url"), format.optString("user_agent"), length.toInt(), kept, facts,
                JSONObject().put("loudness", loudness).put("bitrate", format.optInt("bitrate")).put("itag", format.optInt("itag"))
                    .put("ceiling", ceiling).put("opus", opus(quality)).put("rank", rank(quality))
                    .put("premium", format.optBoolean("premium")).toString(),
            )
            Log.i(
                "Sonora",
                "youtube audio " + id + " itag " + format.optInt("itag") + " " + format.optString("codec") + " " +
                    format.optInt("bitrate") + "bps " + length + " bytes",
            )
            return Song(null, stream, gain(loudness), format.optInt("bitrate"))
        }

        /**
         * A song YouTube serves only over its server adaptive bitrate protocol: the native library fetches it whole and writes it
         * where the vault keeps songs, so it plays as a kept one. Null when that fails too.
         */
        private fun sabr(id: String, quality: String, ceiling: Int, kept: File, facts: File): Song? {
            val data: JSONObject
            try {
                data = JSONObject().put("id", id).put("opus", opus(quality)).put("path", kept.path)
                if (ceiling > 0) data.put("ceiling", ceiling)
            } catch (e: Exception) {
                return null
            }
            val format = try {
                NativeBridge.INSTANCE.call("yt_sabr", data)
            } catch (guest: Exception) {
                val session = YouTubeAccount.live
                if (session == 0L) {
                    Log.w("Sonora", "youtube sabr failed for " + id + ": " + guest.message)
                    return null
                }
                try {
                    NativeBridge.INSTANCE.call("yt_sabr", data.put("session", session))
                } catch (signed: Exception) {
                    Log.w("Sonora", "youtube sabr failed for " + id + ": " + signed.message)
                    return null
                }
            }
            if (!kept.isFile || kept.length() == 0L) return null
            val loudness = if (format.isNull("loudness")) 0.0 else format.optDouble("loudness", 0.0)
            try {
                FileOutputStream(facts).use { out ->
                    out.write(
                        JSONObject().put("loudness", loudness).put("bitrate", format.optInt("bitrate")).put("itag", format.optInt("itag"))
                            .put("ceiling", ceiling).put("opus", opus(quality)).put("rank", rank(quality)).put("sabr", true)
                            .toString().toByteArray(Charsets.UTF_8),
                    )
                }
            } catch (e: Exception) {
                Log.w("Sonora", "youtube sabr facts not kept: $e")
            }
            trim(kept.parentFile!!)
            Log.i(
                "Sonora",
                "youtube audio over sabr " + id + " itag " + format.optInt("itag") + " " + format.optString("codec") + " " +
                    format.optInt("bitrate") + "bps " + kept.length() + " bytes",
            )
            return Song(kept, null, gain(loudness), format.optInt("bitrate"))
        }

        /** The account whose Premium streams were last asked for, how many songs in a row had none, and whether any had one. */
        @Volatile
        private var premiumSession = 0L

        @Volatile
        private var premiumMisses = 0

        @Volatile
        private var premiumFound = false

        /**
         * The 256 kbps stream YouTube offers only a Premium account, or null: for a guest, for a song that has none, and for
         * an account that looks to have no Premium, which is one whose first three songs had none. Such an account is not
         * asked again until the app starts anew, so it pays for the question three times and no more.
         */
        private fun premium(id: String, opus: Boolean): JSONObject? {
            val session = YouTubeAccount.live
            if (session == 0L) return null
            if (session != premiumSession) {
                premiumSession = session
                premiumMisses = 0
                premiumFound = false
            }
            if (!premiumFound && premiumMisses >= 3) return null
            try {
                val found = NativeBridge.INSTANCE.call(
                    "yt_stream",
                    JSONObject().put("id", id).put("opus", opus).put("session", session).put("premium", true),
                )
                if (found.optBoolean("none")) {
                    premiumMisses++
                    return null
                }
                premiumFound = true
                return found.put("premium", true)
            } catch (e: Exception) {
                Log.i("Sonora", "youtube premium stream not opened for " + id + ": " + e.message)
                return null
            }
        }

        /**
         * `premium` asks for a signed-in account's Premium stream first, where no limit is asked for: it carries the most
         * YouTube has. A stream asked for again partway through says whether it was that one, as a different file cannot carry on.
         */
        @Throws(Exception::class)
        private fun resolve(id: String, ceiling: Int, opus: Boolean, premium: Boolean): JSONObject {
            if (premium && ceiling == 0) {
                val best = premium(id, opus)
                if (best != null) return best
            }
            val data = JSONObject().put("id", id).put("opus", opus)
            if (ceiling > 0) data.put("ceiling", ceiling)
            // Signed in, the account's own stream is there for songs a guest is refused; a guest asks first, as it needs no token.
            try {
                return NativeBridge.INSTANCE.call("yt_stream", data)
            } catch (refused: Exception) {
                val session = YouTubeAccount.live
                if (session == 0L) throw refused
                return NativeBridge.INSTANCE.call("yt_stream", data.put("session", session))
            }
        }

        /** Drops the oldest kept songs once the vault is over its size. */
        private fun trim(dir: File) {
            val files = dir.listFiles { _, name -> name.endsWith(".m4a") } ?: return
            var total = 0L
            for (f in files) total += f.length()
            if (total <= vaultLimit) return
            files.sortWith { a, b -> a.lastModified().compareTo(b.lastModified()) }
            for (f in files) {
                if (total <= vaultLimit) break
                total -= f.length()
                f.delete()
                File(dir, f.name.replace(".m4a", ".json")).delete()
            }
        }
    }
}
