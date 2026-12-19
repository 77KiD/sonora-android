package org.sonora.personal

import android.content.ContentUris
import android.content.Context
import android.media.AudioFormat
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/**
 * What can be told of, and done with, the phone's own music files: the lyrics and tags inside them, how they
 * are encoded, which of them are the same song twice, and playlist files that name them.
 */
object LocalMusic {
    /** A file's bytes, to be read from any place in it. The caller closes it. */
    @JvmStatic
    @Throws(Exception::class)
    fun open(context: Context, track: Track): FileChannel {
        val fd = context.contentResolver.openFileDescriptor(Uri.parse(track.id), "r") ?: throw IOException("unreadable")
        return ParcelFileDescriptor.AutoCloseInputStream(fd).channel
    }

    /** The lyrics kept inside a song's file, timed when they are written as an LRC; null when it keeps none. */
    @JvmStatic
    fun lyrics(context: Context, track: Track): JSONObject? {
        try {
            open(context, track).use { ch ->
                val text = Tags.read(ch).fields["lyrics"] ?: return null
                val found = MediaServer.lrc(text)
                val lines = found.optJSONArray("lines")
                return if (lines == null || lines.length() == 0) null else found
            }
        } catch (e: Exception) {
            Log.w("Sonora", "embedded lyrics " + e.javaClass.simpleName)
            return null
        }
    }

    /** Whether the file is of a kind whose tags are written: "mp3" or "flac", else "". */
    @JvmStatic
    fun kind(context: Context, track: Track): String =
        try {
            open(context, track).use { ch ->
                val kind = Tags.read(ch).kind
                if (Tags.writable(kind)) kind else ""
            }
        } catch (e: Exception) {
            ""
        }

    // ---- How a file is encoded ---------------------------------------------------------------------
    private fun codec(mime: String): String = when (mime) {
        "audio/mpeg" -> "MP3"
        "audio/flac" -> "FLAC"
        "audio/mp4a-latm" -> "AAC"
        "audio/alac" -> "ALAC"
        "audio/vorbis" -> "Vorbis"
        "audio/opus" -> "Opus"
        "audio/raw" -> "PCM"
        "audio/ac3" -> "AC-3"
        "audio/eac3" -> "E-AC-3"
        else -> if (mime.startsWith("audio/")) mime.substring(6).uppercase(Locale.ROOT) else mime
    }

    private fun named(context: Context, uri: Uri): Array<String> {
        val out = arrayOf("", "0")
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null).use { c ->
                if (c != null && c.moveToFirst()) {
                    out[0] = if (c.isNull(0)) "" else c.getString(0)
                    out[1] = (if (c.isNull(1)) 0L else c.getLong(1)).toString()
                }
            }
        } catch (ignored: Exception) {
        }
        return out
    }

    /**
     * Runs `block` on a retriever and closes it as a try-with-resources does, but by the retriever's own close()
     * and not as an AutoCloseable, which `use` would: the retriever became one only in Android 10 and this app
     * runs from Android 8, so the call is left exactly the one the build tools were given before.
     */
    private inline fun <R> retrieving(block: (MediaMetadataRetriever) -> R): R {
        val m = MediaMetadataRetriever()
        var failed: Throwable? = null
        try {
            return block(m)
        } catch (e: Throwable) {
            failed = e
            throw e
        } finally {
            if (failed == null) {
                m.close()
            } else {
                try {
                    m.close()
                } catch (closing: Throwable) {
                    failed.addSuppressed(closing)
                }
            }
        }
    }

    /**
     * A file's format in two lines: codec, sample rate, bit depth, channels and bit rate, then its name and size.
     * `mono` and `stereo` are the words for one and two channels. Empty when the file cannot be read.
     */
    @JvmStatic
    fun technical(context: Context, track: Track, mono: String?, stereo: String?): String {
        val uri = Uri.parse(track.id)
        val file = named(context, uri)
        val size = file[1].toLong()
        var codec = ""
        var rate = 0
        var channels = 0
        var bits = 0
        var bitrate = 0L
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME)
                if (mime == null || !mime.startsWith("audio/")) continue
                codec = codec(mime)
                if (f.containsKey(MediaFormat.KEY_SAMPLE_RATE)) rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                if (f.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                if (f.containsKey("bits-per-sample")) {
                    bits = f.getInteger("bits-per-sample")
                } else if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                    bits = when (f.getInteger(MediaFormat.KEY_PCM_ENCODING)) {
                        AudioFormat.ENCODING_PCM_8BIT -> 8
                        AudioFormat.ENCODING_PCM_FLOAT -> 32
                        AudioFormat.ENCODING_PCM_16BIT -> 16
                        else -> 0
                    }
                }
                if (f.containsKey(MediaFormat.KEY_BIT_RATE)) bitrate = f.getInteger(MediaFormat.KEY_BIT_RATE).toLong()
                break
            }
        } catch (e: Exception) {
            Log.w("Sonora", "technical " + e.javaClass.simpleName)
        } finally {
            extractor.release()
        }
        if (bitrate <= 0) {
            try {
                retrieving { m ->
                    m.setDataSource(context, uri)
                    val b = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)
                    if (b != null) bitrate = b.toLong()
                }
            } catch (ignored: Exception) {
            }
        }
        if (bitrate <= 0 && size > 0 && track.duration > 0) bitrate = size * 8000 / track.duration
        val parts = ArrayList<String?>()
        if (!codec.isEmpty()) parts.add(codec)
        if (rate > 0) {
            parts.add((if (rate % 1000 == 0) (rate / 1000).toString() else String.format(Locale.ROOT, "%.1f", rate / 1000f)) + " kHz")
        }
        // A lossy codec has no bit depth of its own; only what is kept sample for sample says one.
        if (bits > 0 && (codec == "FLAC" || codec == "ALAC" || codec == "PCM")) parts.add("$bits bit")
        if (channels > 0) parts.add(if (channels == 1) mono else if (channels == 2) stereo else "$channels ch")
        if (bitrate > 0) parts.add(Math.round(bitrate / 1000f).toString() + " kbps")
        val out = StringBuilder(parts.joinToString(" · "))
        val second = ArrayList<String>()
        if (!file[0].isEmpty()) second.add(file[0])
        if (size > 0) {
            second.add(
                if (size >= (1 shl 20)) String.format(Locale.ROOT, "%.1f MB", size / 1048576f) else max(1L, size shr 10).toString() + " KB",
            )
        }
        if (!second.isEmpty()) {
            if (out.isNotEmpty()) out.append("\n")
            out.append(second.joinToString(" · "))
        }
        return out.toString()
    }

    // ---- The same song twice -----------------------------------------------------------------------
    private fun plain(text: String): String = text.lowercase(Locale.ROOT).replace(Regex("[\\s\\p{Punct}]+"), "")

    /** The songs that are in the library more than once: the same title by the same artist, of about the same length. Each set is listed together. */
    @JvmStatic
    fun duplicates(tracks: List<Track>): MutableList<Track> {
        val sets = LinkedHashMap<String, MutableList<Track>>()
        for (t in tracks) {
            var artist = t.artist.trim { it <= ' ' }
            val comma = artist.indexOf(", ")
            if (comma > 0) artist = artist.substring(0, comma)
            val title = plain(t.title)
            if (title.isEmpty()) continue
            sets.computeIfAbsent(title + "\u0000" + plain(artist)) { ArrayList() }.add(t)
        }
        val out = ArrayList<Track>()
        for (set in sets.values) {
            if (set.size < 2) continue
            for (t in set) {
                var twin = false
                for (other in set) {
                    if (other !== t && (t.duration <= 0 || other.duration <= 0 || abs(t.duration - other.duration) <= 5000)) {
                        twin = true
                        break
                    }
                }
                if (twin) out.add(t)
            }
        }
        return out
    }

    // ---- Playlist files ----------------------------------------------------------------------------

    /** For each song the system knows, by its address: where its file is, and what the file is called. */
    private fun files(context: Context): Map<String, Array<String>> {
        val out = HashMap<String, Array<String>>()
        val all = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        try {
            context.contentResolver.query(
                all,
                arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DATA, MediaStore.Audio.Media.DISPLAY_NAME),
                null,
                null,
                null,
            ).use { c ->
                while (c != null && c.moveToNext()) {
                    out[ContentUris.withAppendedId(all, c.getLong(0)).toString()] =
                        arrayOf(if (c.isNull(1)) "" else c.getString(1), if (c.isNull(2)) "" else c.getString(2))
                }
            }
        } catch (e: Exception) {
            Log.w("Sonora", "file names " + e.javaClass.simpleName)
        }
        return out
    }

    private fun where(context: Context, files: Map<String, Array<String>>, t: Track): Array<String> =
        files[t.id] ?: arrayOf("", named(context, Uri.parse(t.id))[0])

    private fun last(path: String): String {
        val p = path.replace('\\', '/')
        val slash = p.lastIndexOf('/')
        return if (slash < 0) p else p.substring(slash + 1)
    }

    /** An extended M3U naming each song by where its file is, or by the file's name where the place is not known. */
    @JvmStatic
    fun m3u(context: Context, tracks: List<Track>): String {
        val files = files(context)
        val out = StringBuilder("#EXTM3U\n")
        for (t in tracks) {
            val file = where(context, files, t)
            val place = if (file[0].isEmpty()) file[1] else file[0]
            if (place.isEmpty()) continue
            out.append("#EXTINF:").append(t.duration / 1000).append(',')
                .append(if (t.artist.isEmpty()) "" else t.artist + " - ").append(t.title.replace('\n', ' ')).append('\n')
                .append(place).append('\n')
        }
        return out.toString()
    }

    /** A playlist file's text: UTF-8 as an .m3u8 is, or else the older encodings such files were saved in. */
    @JvmStatic
    fun decode(bytes: ByteArray): String {
        for (charset in arrayOf(StandardCharsets.UTF_8, Charset.forName("Big5"), Charset.forName("GBK"))) {
            try {
                return charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
            } catch (next: Exception) {
            }
        }
        return String(bytes, StandardCharsets.ISO_8859_1)
    }

    /**
     * The library's songs a playlist file names, in the file's order. A line is matched by the whole place of
     * its file, then by the file's name, then by the title its #EXTINF line gives. `counted[0]` takes how many
     * songs the file names in all, so the caller can say how many were not found.
     */
    @JvmStatic
    fun fromM3u(context: Context, text: String, library: List<Track>, counted: IntArray): MutableList<Track> {
        val files = files(context)
        val byPlace = HashMap<String, Track>()
        val byName = HashMap<String, Track>()
        val byTitle = HashMap<String, Track>()
        for (t in library) {
            val file = where(context, files, t)
            if (!file[0].isEmpty()) byPlace.putIfAbsent(file[0].replace('\\', '/').lowercase(Locale.ROOT), t)
            if (!file[1].isEmpty()) byName.putIfAbsent(file[1].lowercase(Locale.ROOT), t)
            byTitle.putIfAbsent(plain(t.title), t)
        }
        val out = ArrayList<Track>()
        var said = ""
        for (raw in text.replace("\uFEFF", "").replace("\r", "").split("\n")) {
            val line = raw.trim { it <= ' ' }
            if (line.isEmpty()) continue
            if (line.startsWith("#EXTINF:")) {
                val comma = line.indexOf(',')
                said = if (comma < 0) "" else line.substring(comma + 1).trim { it <= ' ' }
                continue
            }
            if (line.startsWith("#")) continue
            counted[0]++
            var place = if (line.startsWith("file://")) Uri.decode(line.substring(7)) else line
            place = place.replace('\\', '/')
            var found = byPlace[place.lowercase(Locale.ROOT)]
            if (found == null) found = byName[last(place).lowercase(Locale.ROOT)]
            if (found == null && !said.isEmpty()) {
                val dash = said.indexOf(" - ")
                found = byTitle[plain(if (dash < 0) said else said.substring(dash + 3))]
                if (found == null) found = byTitle[plain(said)]
            }
            if (found != null) out.add(found)
            said = ""
        }
        return out
    }

    // ---- Writing tags ------------------------------------------------------------------------------

    /**
     * Writes a new title, artist or album into a song's file. The new file is made whole in the app's own
     * storage and read back before it takes the place of the old one, so a tag that would not write, or wrote
     * wrong, leaves the song's file untouched. False for a file of a kind that is not written.
     */
    @JvmStatic
    @Throws(Exception::class)
    fun retag(context: Context, track: Track, changes: Map<String, String>): Boolean {
        val uri = Uri.parse(track.id)
        var keep = false
        // The new file is made where it outlasts the app being stopped, so a copy cut short leaves a whole song behind.
        val folder = File(context.getExternalFilesDir(null) ?: context.filesDir, "recovered")
        folder.mkdirs()
        val called = named(context, uri)[0].replace(Regex("[\\\\/:*?\"<>|]"), "_")
        val made = File(folder, if (called.isEmpty()) "song-" + System.currentTimeMillis() else called)
        try {
            val before: Long
            open(context, track).use { input ->
                RandomAccessFile(made, "rw").use { out ->
                    if (!Tags.writable(Tags.read(input).kind)) return false
                    before = input.size()
                    out.setLength(0)
                    try {
                        Tags.write(input, out.channel, changes)
                    } catch (e: IOException) {
                        if ("unsupported" == e.message) return false
                        throw e
                    }
                }
            }
            RandomAccessFile(made, "r").use { check ->
                val now = Tags.read(check.channel)
                for (change in changes.entries) {
                    val want = change.value.trim { it <= ' ' }
                    val got = now.fields[change.key]
                    if (if (want.isEmpty()) got != null else want != got) throw IOException("verify")
                }
                // The sound is most of any song's file: a new file much smaller than the old one lost some of it.
                if (check.length() < before / 2) throw IOException("verify")
            }
            var attempt = 0
            while (true) {
                try {
                    val out: OutputStream? = context.contentResolver.openOutputStream(uri, "wt")
                    out.use {
                        FileInputStream(made).use { input ->
                            if (out == null) throw IOException("unwritable")
                            val buffer = ByteArray(1 shl 16)
                            while (true) {
                                val n = input.read(buffer)
                                if (n == -1) break
                                out.write(buffer, 0, n)
                            }
                            out.flush()
                        }
                    }
                    break
                } catch (closed: SecurityException) {
                    // Not allowed to write: the old file has not been opened, so nothing is lost.
                    throw IOException("unwritable")
                } catch (closed: FileNotFoundException) {
                    // Not allowed to write: the old file has not been opened, so nothing is lost.
                    throw IOException("unwritable")
                } catch (broke: IOException) {
                    // The old file may be cut short by now. The new one is whole, so it is tried once more and, failing that, kept.
                    if (attempt >= 1) {
                        keep = true
                        throw IOException("copy")
                    }
                }
                attempt++
            }
            return true
        } finally {
            if (!keep) made.delete()
        }
    }

    /** Where a song's new file is kept when it could not be put in the old one's place. */
    @JvmStatic
    fun recovered(context: Context): String = File(context.getExternalFilesDir(null) ?: context.filesDir, "recovered").path
}
