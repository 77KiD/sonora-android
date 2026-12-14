package org.sonora.personal

import android.content.Context
import android.media.MediaDataSource
import android.util.Log
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * A whole Deezer song, read the way the desktop app reads it (crates/deezer/src/decrypt.rs and playback.rs): the
 * file comes in 2048-byte blocks of which every third is enciphered, and each is undone as it arrives. What has
 * arrived is held in the app's private cache only while the song plays or waits to: it is removed when the player
 * lets go of it, is never kept for later and cannot be downloaded.
 */
class DeezerAudio @Throws(IOException::class) private constructor(
    private val file: File,
    private val connection: HttpURLConnection,
    private val length: Long,
    key: ByteArray?,
    private val url: String?,
) : MediaDataSource() {
    private val store = RandomAccessFile(file, "rw")

    // java.lang.Object, for its wait and notifyAll.
    @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN")
    private val lock = Object()
    private val secret: ByteArray? = key

    @Volatile
    private var arrived = 0L

    @Volatile
    private var done = false

    @Volatile
    private var closed = false

    @Volatile
    private var failure: IOException? = null

    /** A second stretch of the song, fetched from where the listener went to: where it starts and how far it has come. */
    private var leapFrom = -1L
    private var leapTo = -1L
    private var leap = 0
    private var leaping: HttpURLConnection? = null

    @Volatile
    private var leapRefused = false

    init {
        OPEN.add(this)
        val reader = Thread({
            try {
                connection.inputStream.use { input ->
                    pour(input, 0, -1)
                    if (!closed && length > 0 && arrived < length) throw IOException("cut short")
                }
            } catch (e: Exception) {
                if (!closed) failure = e as? IOException ?: IOException("deezer_read")
            } finally {
                done = true
                connection.disconnect()
                synchronized(lock) { lock.notifyAll() }
            }
        }, "deezer-stream")
        reader.isDaemon = true
        reader.start()
    }

    /**
     * Reads a stretch of the song that starts at `start`, a block's edge, undoing each whole block before it is
     * written where the player reads. `turn` is -1 for the song read from its first byte, else the second
     * stretch's number, which stops being written once the listener has gone elsewhere again.
     */
    @Throws(Exception::class)
    private fun pour(input: InputStream, start: Long, turn: Int) {
        val cipher = Cipher.getInstance("Blowfish/CBC/NoPadding")
        val key = SecretKeySpec(secret, "Blowfish")
        val buffer = ByteArray(BLOCK * 32)
        var held = 0
        var blocks = start / BLOCK
        var at = start
        while (!closed) {
            val n = input.read(buffer, held, buffer.size - held)
            if (n < 0) break
            held += n
            val whole = held - held % BLOCK
            for (i in 0 until whole step BLOCK) decipher(cipher, key, buffer, i, BLOCK, blocks++)
            if (whole > 0) {
                if (!write(buffer, whole, at, turn)) return
                at += whole
                System.arraycopy(buffer, whole, buffer, 0, held - whole)
                held -= whole
            }
        }
        // What is left is a part of a block, the song's last, and that is never enciphered.
        if (!closed && held > 0) write(buffer, held, at, turn)
    }

    @Throws(IOException::class)
    private fun write(buffer: ByteArray, count: Int, at: Long, turn: Int): Boolean {
        synchronized(lock) {
            if (closed || (turn >= 0 && turn != leap)) return false
            store.seek(at)
            store.write(buffer, 0, count)
            if (turn < 0) arrived = at + count else leapTo = at + count
            lock.notifyAll()
            return true
        }
    }

    /** Starts the second stretch at the block `position` is in, in place of the one fetched before, if any. */
    private fun leapTo(position: Long) {
        val start = position - position % BLOCK
        val turn = ++leap
        leapFrom = start
        leapTo = start
        val old = leaping
        leaping = null
        old?.disconnect()
        val reader = Thread(Runnable {
            var second: HttpURLConnection? = null
            try {
                val opened = URI.create(url).toURL().openConnection() as HttpURLConnection
                second = opened
                opened.connectTimeout = 12000
                opened.readTimeout = 30000
                opened.setRequestProperty("User-Agent", WebMusic.FIREFOX)
                opened.setRequestProperty("Range", "bytes=$start-")
                synchronized(lock) {
                    if (closed || turn != leap) return@Runnable
                    leaping = opened
                }
                // A server that answers the whole song instead is left alone: the first download gets there.
                if (opened.responseCode != 206) {
                    leapRefused = true
                    return@Runnable
                }
                opened.inputStream.use { input -> pour(input, start, turn) }
            } catch (e: Exception) {
                if (!closed && turn == leap) {
                    leapRefused = true
                    Log.w("Sonora", "deezer second stretch stopped")
                }
            } finally {
                second?.disconnect()
                synchronized(lock) {
                    if (turn == leap && leapTo <= leapFrom) {
                        leapFrom = -1
                        leapTo = -1
                    }
                    lock.notifyAll()
                }
            }
        }, "deezer-leap")
        reader.isDaemon = true
        reader.start()
    }

    @Throws(IOException::class)
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (size == 0) return 0
        if (length > 0 && position >= length) return -1
        synchronized(lock) {
            while (true) {
                if (closed) throw IOException("closed")
                val end = if (position < arrived) {
                    arrived
                } else if (leapFrom >= 0 && position >= leapFrom && position < leapTo) {
                    leapTo
                } else {
                    -1
                }
                if (end > position) {
                    val count = minOf(size.toLong(), end - position).toInt()
                    store.seek(position)
                    store.readFully(buffer, offset, count)
                    return count
                }
                if (done) {
                    failure?.let { throw it }
                    if (position >= arrived) return -1
                }
                // A place far ahead of what has arrived is not waited for: the song is asked for again from there.
                val inLeap = leapFrom >= 0 && position >= leapFrom && position < leapTo + LEAP
                if (!done && !leapRefused && length > 0 && position > arrived + LEAP && !inLeap) leapTo(position)
                try {
                    lock.wait(1000)
                } catch (e: InterruptedException) {
                    throw IOException("interrupted")
                }
            }
        }
    }

    override fun getSize(): Long = if (length > 0) length else -1

    override fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            lock.notifyAll()
            try {
                store.close()
            } catch (ignored: IOException) {
            }
        }
        connection.disconnect()
        leaping?.disconnect()
        OPEN.remove(this)
        file.delete()
    }

    companion object {
        const val BLOCK = 2048
        private const val STRIPE = 3
        private val IV = byteArrayOf(0, 1, 2, 3, 4, 5, 6, 7)
        private val OPEN: MutableSet<DeezerAudio> = ConcurrentHashMap.newKeySet()

        /** How far past what has arrived a read may be before a second download is started near it. */
        private const val LEAP = 384 * 1024L

        private fun vault(context: Context): File {
            val dir = File(context.cacheDir, "deezer-audio")
            dir.mkdirs()
            return dir
        }

        /** Removes what a song left behind that no player has open, as after the app was stopped mid-song. */
        @JvmStatic
        fun sweep(context: Context) {
            val files = vault(context).listFiles() ?: return
            for (f in files) {
                if (OPEN.none { it.file == f }) f.delete()
            }
        }

        /** Deezer measures a song's loudness; one louder than the level it aims for is turned down, none is turned up. */
        private fun gain(measured: Double): Float {
            if (measured.isNaN() || measured >= 0 || measured < -70) return 1f
            return max(0.1, min(1.0, 10.0.pow((-15 - measured) / 20))).toFloat()
        }

        /** Undoes one block in place when it is one of the enciphered ones. A short block, the song's last, never is. */
        @JvmStatic
        @Throws(Exception::class)
        fun decipher(cipher: Cipher, key: SecretKeySpec, block: ByteArray, offset: Int, length: Int, index: Long) {
            if (index % STRIPE != 0L || length < BLOCK) return
            cipher.init(Cipher.DECRYPT_MODE, key, IvParameterSpec(IV))
            cipher.doFinal(block, offset, BLOCK, block, offset)
        }

        /** Opens the song for Sonora's player. Blocks while Deezer is asked where it is, so it is called off the main thread. */
        @JvmStatic
        @Throws(Exception::class)
        fun open(context: Context, id: String): YouTubeAudio.Song {
            val found = WebMusic.deezerStream(context, id, if (MediaServer.hiRes(context)) "hires" else YouTubeAudio.quality(context))
            sweep(context)
            val connection = URI.create(found.url).toURL().openConnection() as HttpURLConnection
            connection.connectTimeout = 12000
            connection.readTimeout = 30000
            connection.setRequestProperty("User-Agent", WebMusic.FIREFOX)
            var kept = false
            try {
                val code = connection.responseCode
                if (code != 200) throw IOException("HTTP $code")
                val length = connection.contentLengthLong
                val audio = DeezerAudio(File.createTempFile("song", ".bin", vault(context)), connection, length, found.key, found.url)
                kept = true
                val bitrate = if (found.format == "MP3_128") 128_000 else if (found.format == "MP3_320") 320_000 else 0
                Log.i("Sonora", "deezer streams as " + found.format)
                return YouTubeAudio.Song(null, audio, gain(found.gain), bitrate)
            } finally {
                if (!kept) connection.disconnect()
            }
        }
    }
}
