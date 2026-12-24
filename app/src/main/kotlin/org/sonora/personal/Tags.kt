package org.sonora.personal

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.min

/**
 * What a music file says of itself: its title, artist, album and the lyrics kept inside it. MP3 (ID3v2 and
 * ID3v1), FLAC (Vorbis comments) and M4A (iTunes atoms) are read; MP3 and FLAC can be written.
 *
 * A file is never changed in place. `write` makes a whole new file beside the old one's sound, which is copied
 * byte for byte, so the caller can look the new file over before it takes the old one's place. A tag this does
 * not wholly understand is not written at all, since writing it would lose what was not understood.
 */
object Tags {
    class Info {
        /** "mp3", "flac", "m4a", or "" for a file of another kind. */
        @JvmField
        var kind = ""

        /** `title`, `artist`, `album` and `lyrics`, each present only when the file holds it. */
        @JvmField
        val fields: MutableMap<String, String> = LinkedHashMap()
    }

    private const val MOST = 24 shl 20
    private const val PADDING = 1024

    @Throws(IOException::class)
    private fun at(ch: FileChannel, from: Long, length: Long): ByteArray {
        if (length < 0 || length > MOST || from < 0 || from + length > ch.size()) throw IOException("bounds")
        val b = ByteBuffer.allocate(length.toInt())
        while (b.hasRemaining()) {
            val n = ch.read(b, from + b.position())
            if (n < 0) throw IOException("short")
        }
        return b.array()
    }

    private fun be(b: ByteArray, at: Int): Int =
        ((b[at].toInt() and 255) shl 24) or ((b[at + 1].toInt() and 255) shl 16) or
            ((b[at + 2].toInt() and 255) shl 8) or (b[at + 3].toInt() and 255)

    private fun le(b: ByteArray, at: Int): Int =
        ((b[at + 3].toInt() and 255) shl 24) or ((b[at + 2].toInt() and 255) shl 16) or
            ((b[at + 1].toInt() and 255) shl 8) or (b[at].toInt() and 255)

    private fun safe(b: ByteArray, at: Int): Int =
        ((b[at].toInt() and 127) shl 21) or ((b[at + 1].toInt() and 127) shl 14) or
            ((b[at + 2].toInt() and 127) shl 7) or (b[at + 3].toInt() and 127)

    private fun ascii(b: ByteArray, at: Int, n: Int): String = String(b, at, n, StandardCharsets.ISO_8859_1)

    private fun frame(head: ByteArray): Boolean =
        (head[0].toInt() and 255) == 0xFF && (head[1].toInt() and 0xE0) == 0xE0

    private fun clean(text: String): String {
        val out = StringBuilder()
        for (part in text.split("\u0000")) {
            val one = part.replace("\uFEFF", "").trim { it <= ' ' }
            if (one.isEmpty()) continue
            if (out.isNotEmpty()) out.append(", ")
            out.append(one)
        }
        return out.toString()
    }

    private fun put(info: Info, key: String, value: String?) {
        if (value != null && !value.trim { it <= ' ' }.isEmpty() && !info.fields.containsKey(key)) info.fields[key] = value
    }

    /** Lyrics keep their lines; of several sets in one file the longest is the song's. */
    private fun lyrics(info: Info, value: String?) {
        val text = if (value == null) {
            ""
        } else {
            value.replace("\uFEFF", "").replace("\u0000", "").replace("\r\n", "\n").replace('\r', '\n').trim { it <= ' ' }
        }
        val had = info.fields["lyrics"]
        if (!text.isEmpty() && (had == null || text.length > had.length)) info.fields["lyrics"] = text
    }

    @JvmStatic
    @Throws(IOException::class)
    fun read(ch: FileChannel): Info {
        val info = Info()
        if (ch.size() < 12) return info
        val head = at(ch, 0, 12)
        if (ascii(head, 0, 3) == "ID3") {
            info.kind = "mp3"
            val tag = id3(ch)
            for (f in tag.frames) {
                val d = content(tag, f)
                if (d == null || d.size < 2) continue
                val enc = d[0].toInt() and 255
                when (f.id) {
                    "TIT2", "TT2" -> put(info, "title", clean(text(d, 1, d.size, enc)))
                    "TPE1", "TP1" -> put(info, "artist", clean(text(d, 1, d.size, enc)))
                    "TALB", "TAL" -> put(info, "album", clean(text(d, 1, d.size, enc)))
                    "USLT", "ULT" -> if (d.size >= 5) {
                        val stop = end(d, 4, enc)
                        val from = min(d.size, stop + (if (enc == 1 || enc == 2) 2 else 1))
                        lyrics(info, text(d, from, d.size, enc))
                    }
                    // Some taggers keep lyrics in a frame of their own naming, under a description that says so.
                    "TXXX", "TXX" -> {
                        val stop = end(d, 1, enc)
                        val named = text(d, 1, stop, enc).replace("\uFEFF", "").trim { it <= ' ' }.uppercase(Locale.ROOT)
                        if (named.startsWith("LYRICS") || named in LYRIC_KEYS) {
                            lyrics(info, text(d, min(d.size, stop + (if (enc == 1 || enc == 2) 2 else 1)), d.size, enc))
                        }
                    }
                }
            }
        } else if (ascii(head, 0, 4) == "fLaC") {
            info.kind = "flac"
            flacRead(ch, info)
        } else if (ascii(head, 4, 4) == "ftyp") {
            info.kind = "m4a"
            mp4(ch, info)
        } else if (frame(head)) {
            info.kind = "mp3"
        }
        if (info.kind == "mp3" && !info.fields.containsKey("title") && ch.size() >= 128) {
            val old = at(ch, ch.size() - 128, 128)
            if (ascii(old, 0, 3) == "TAG") {
                put(info, "title", clean(text(old, 3, 33, 0)))
                put(info, "artist", clean(text(old, 33, 63, 0)))
                put(info, "album", clean(text(old, 63, 93, 0)))
            }
        }
        return info
    }

    @JvmStatic
    fun writable(kind: String): Boolean = kind == "mp3" || kind == "flac"

    // ---- ID3v2 -------------------------------------------------------------------------------------

    /** One frame of a tag: see [Id3.frames]. */
    private class Frame(val id: String, val flags: ByteArray, val data: ByteArray)

    private class Id3 {
        var version = 3
        var audio = 0L
        var whole = true

        /** Each frame as its id, its two flag bytes (none before 2.3) and its data as the file holds it. */
        val frames: MutableList<Frame> = ArrayList()
    }

    /** Takes out the zero that follows each 0xFF in a tag written so that no player takes it for sound. */
    private fun plain(d: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(d.size)
        var i = 0
        while (i < d.size) {
            out.write(d[i].toInt())
            if ((d[i].toInt() and 255) == 0xFF && i + 1 < d.size && d[i + 1].toInt() == 0) i++
            i++
        }
        return out.toByteArray()
    }

    @Throws(IOException::class)
    private fun id3(ch: FileChannel): Id3 {
        val h = at(ch, 0, 10)
        val tag = Id3()
        tag.version = h[3].toInt() and 255
        val flags = h[5].toInt() and 255
        val size = safe(h, 6)
        if (tag.version < 2 || tag.version > 4) throw IOException("id3_version")
        tag.audio = 10L + size + (if ((flags and 0x10) != 0 && tag.version == 4) 10 else 0)
        if (tag.audio > ch.size()) throw IOException("id3_size")
        var body = at(ch, 10, size.toLong())
        if (tag.version == 2 && (flags and 0x40) != 0) {
            tag.whole = false
            return tag
        }
        if ((flags and 0x80) != 0 && tag.version < 4) body = plain(body)
        var p = 0
        if ((flags and 0x40) != 0) {
            if (body.size < 4) {
                tag.whole = false
                return tag
            }
            p = if (tag.version == 3) 4 + be(body, 0) else safe(body, 0)
            if (p < 0 || p > body.size) {
                tag.whole = false
                return tag
            }
        }
        val name = if (tag.version == 2) 3 else 4
        val head = if (tag.version == 2) 6 else 10
        while (p < body.size && body[p].toInt() != 0) {
            if (p + head > body.size) {
                tag.whole = false
                break
            }
            val id = ascii(body, p, name)
            if (!id.matches(Regex("[A-Z0-9]+"))) {
                tag.whole = false
                break
            }
            val n = when (tag.version) {
                2 -> ((body[p + 3].toInt() and 255) shl 16) or ((body[p + 4].toInt() and 255) shl 8) or (body[p + 5].toInt() and 255)
                3 -> be(body, p + 4)
                else -> safe(body, p + 4)
            }
            if (n < 0 || p + head + n > body.size) {
                tag.whole = false
                break
            }
            tag.frames.add(
                Frame(
                    id,
                    if (tag.version == 2) ByteArray(0) else byteArrayOf(body[p + 8], body[p + 9]),
                    body.copyOfRange(p + head, p + head + n),
                ),
            )
            p += head + n
        }
        // What follows the last frame is padding, all zeros; anything else is a frame that was not understood.
        var i = p
        while (tag.whole && i < body.size) {
            if (body[i].toInt() != 0) tag.whole = false
            i++
        }
        return tag
    }

    /** A frame's data as it reads, or null when it is packed or locked in a way this does not undo. */
    private fun content(tag: Id3, f: Frame): ByteArray? {
        val flags = f.flags
        var data = f.data
        if (tag.version == 4 && flags.size == 2) {
            val format = flags[1].toInt() and 255
            if ((format and 0x0C) != 0) return null
            if ((format and 0x01) != 0) {
                if (data.size < 4) return null
                data = data.copyOfRange(4, data.size)
            }
            if ((format and 0x02) != 0) data = plain(data)
        } else if (tag.version == 3 && flags.size == 2 && (flags[1].toInt() and 0xC0) != 0) {
            return null
        }
        return data
    }

    private fun end(d: ByteArray, from: Int, enc: Int): Int {
        if (enc == 1 || enc == 2) {
            var i = from
            while (i + 1 < d.size) {
                if (d[i].toInt() == 0 && d[i + 1].toInt() == 0) return i
                i += 2
            }
            return d.size
        }
        for (i in from until d.size) if (d[i].toInt() == 0) return i
        return d.size
    }

    private fun text(d: ByteArray, from: Int, to: Int, enc: Int): String {
        if (to <= from) return ""
        if (enc == 1) return String(d, from, to - from, StandardCharsets.UTF_16)
        if (enc == 2) return String(d, from, to - from, StandardCharsets.UTF_16BE)
        if (enc == 3) return String(d, from, to - from, StandardCharsets.UTF_8)
        // Text marked as Latin is often UTF-8 in files tagged carelessly, and reads right as that when it is.
        return try {
            StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(d, from, to - from)).toString()
        } catch (notUtf8: CharacterCodingException) {
            String(d, from, to - from, StandardCharsets.ISO_8859_1)
        }
    }

    @Throws(IOException::class)
    private fun id3Write(input: FileChannel, out: FileChannel, changes: Map<String, String>, tagged: Boolean) {
        val tag = if (tagged) id3(input) else Id3()
        if (tag.version == 2 || !tag.whole) throw IOException("unsupported")
        for ((field, frame) in listOf("album" to "TALB", "artist" to "TPE1", "title" to "TIT2")) {
            val value = changes[field] ?: continue
            tag.frames.removeIf { it.id == frame }
            if (value.trim { it <= ' ' }.isEmpty()) continue
            val data = ByteArrayOutputStream()
            // 2.4 reads UTF-8; 2.3 knows only UTF-16, which is marked with its byte order.
            if (tag.version == 4) {
                data.write(3)
                data.write(value.trim { it <= ' ' }.toByteArray(StandardCharsets.UTF_8))
            } else {
                data.write(1)
                data.write(0xFF)
                data.write(0xFE)
                data.write(value.trim { it <= ' ' }.toByteArray(StandardCharsets.UTF_16LE))
            }
            tag.frames.add(0, Frame(frame, ByteArray(2), data.toByteArray()))
        }
        val body = ByteArrayOutputStream()
        for (f in tag.frames) {
            val data = f.data
            val n = data.size
            body.write(f.id.toByteArray(StandardCharsets.ISO_8859_1))
            if (tag.version == 4) {
                if (n >= (1 shl 28)) throw IOException("unsupported")
                body.write((n shr 21) and 127)
                body.write((n shr 14) and 127)
                body.write((n shr 7) and 127)
                body.write(n and 127)
            } else {
                body.write(n ushr 24)
                body.write((n shr 16) and 255)
                body.write((n shr 8) and 255)
                body.write(n and 255)
            }
            body.write(f.flags)
            body.write(data)
        }
        body.write(ByteArray(PADDING))
        val size = body.size()
        if (size >= (1 shl 28)) throw IOException("unsupported")
        // The unsynchronised form and the extended header are not written back, so neither is marked.
        val head = byteArrayOf(
            'I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), tag.version.toByte(), 0, 0,
            ((size shr 21) and 127).toByte(), ((size shr 14) and 127).toByte(), ((size shr 7) and 127).toByte(),
            (size and 127).toByte(),
        )
        put(out, head)
        put(out, body.toByteArray())
        copy(input, tag.audio, out)
    }

    @Throws(IOException::class)
    private fun put(out: FileChannel, bytes: ByteArray) {
        val b = ByteBuffer.wrap(bytes)
        while (b.hasRemaining()) out.write(b)
    }

    /** The sound itself, from where the tags end to the end of the file, byte for byte. */
    @Throws(IOException::class)
    private fun copy(input: FileChannel, from: Long, out: FileChannel) {
        val b = ByteBuffer.allocate(1 shl 16)
        var p = from
        val size = input.size()
        while (p < size) {
            b.clear()
            val n = input.read(b, p)
            if (n <= 0) throw IOException("short")
            b.flip()
            while (b.hasRemaining()) out.write(b)
            p += n
        }
    }

    // ---- FLAC --------------------------------------------------------------------------------------
    private val LYRIC_KEYS = arrayOf("LYRICS", "UNSYNCEDLYRICS", "UNSYNCED LYRICS", "SYNCEDLYRICS")

    /** A metadata block as its type and its bytes as the file holds them. */
    private class Block(val type: Int, val bytes: ByteArray)

    /** The comments of a Vorbis comment block, each `KEY=value`; `vendor[0]` takes the name of what wrote them. */
    @Throws(IOException::class)
    private fun comments(d: ByteArray, vendor: Array<String>): List<String> {
        val out = ArrayList<String>()
        if (d.size < 8) throw IOException("flac_comment")
        val n = le(d, 0)
        if (n < 0 || 8 + n.toLong() > d.size) throw IOException("flac_comment")
        vendor[0] = String(d, 4, n, StandardCharsets.UTF_8)
        var p = 4 + n
        val count = le(d, p)
        p += 4
        for (i in 0 until count) {
            if (p + 4 > d.size) throw IOException("flac_comment")
            val length = le(d, p)
            p += 4
            if (length < 0 || p + length.toLong() > d.size) throw IOException("flac_comment")
            out.add(String(d, p, length, StandardCharsets.UTF_8))
            p += length
        }
        return out
    }

    @Throws(IOException::class)
    private fun flacRead(ch: FileChannel, info: Info) {
        var p = 4L
        while (p + 4 <= ch.size()) {
            val h = at(ch, p, 4)
            val type = h[0].toInt() and 127
            val n = (((h[1].toInt() and 255) shl 16) or ((h[2].toInt() and 255) shl 8) or (h[3].toInt() and 255)).toLong()
            if (type == 4) {
                for (one in comments(at(ch, p + 4, n), arrayOf(""))) {
                    val eq = one.indexOf('=')
                    if (eq <= 0) continue
                    val key = one.substring(0, eq).uppercase(Locale.ROOT)
                    val value = one.substring(eq + 1)
                    if (key == "TITLE") {
                        put(info, "title", value.trim { it <= ' ' })
                    } else if (key == "ARTIST") {
                        put(info, "artist", if (info.fields.containsKey("artist")) null else value.trim { it <= ' ' })
                    } else if (key == "ALBUM") {
                        put(info, "album", value.trim { it <= ' ' })
                    } else if (key in LYRIC_KEYS) {
                        lyrics(info, value)
                    }
                }
                return
            }
            p += 4 + n
            if ((h[0].toInt() and 128) != 0) return
        }
    }

    @Throws(IOException::class)
    private fun flacWrite(input: FileChannel, out: FileChannel, changes: Map<String, String>) {
        val blocks = ArrayList<Block>()
        var p = 4L
        var comment = -1
        while (true) {
            if (p + 4 > input.size()) throw IOException("unsupported")
            val h = at(input, p, 4)
            val type = h[0].toInt() and 127
            val n = (((h[1].toInt() and 255) shl 16) or ((h[2].toInt() and 255) shl 8) or (h[3].toInt() and 255)).toLong()
            // Padding is room left for tags and is made anew; every other block is kept as it is.
            if (type != 1) {
                if (type == 4) comment = blocks.size
                blocks.add(Block(type, at(input, p + 4, n)))
            }
            p += 4 + n
            if ((h[0].toInt() and 128) != 0) break
        }
        if (blocks.isEmpty() || blocks[0].type != 0) throw IOException("unsupported")
        val vendor = arrayOf("Sonora")
        val kept = ArrayList<String>()
        if (comment >= 0) {
            for (one in comments(blocks[comment].bytes, vendor)) {
                val eq = one.indexOf('=')
                val key = if (eq <= 0) "" else one.substring(0, eq).uppercase(Locale.ROOT)
                if ((key == "TITLE" && changes.containsKey("title")) || (key == "ARTIST" && changes.containsKey("artist")) ||
                    (key == "ALBUM" && changes.containsKey("album"))
                ) {
                    continue
                }
                kept.add(one)
            }
        }
        for ((field, key) in listOf("title" to "TITLE", "artist" to "ARTIST", "album" to "ALBUM")) {
            val value = changes[field]
            if (value != null && !value.trim { it <= ' ' }.isEmpty()) kept.add(key + "=" + value.trim { it <= ' ' })
        }
        val data = ByteArrayOutputStream()
        number(data, vendor[0].toByteArray(StandardCharsets.UTF_8).size)
        data.write(vendor[0].toByteArray(StandardCharsets.UTF_8))
        number(data, kept.size)
        for (one in kept) {
            val bytes = one.toByteArray(StandardCharsets.UTF_8)
            number(data, bytes.size)
            data.write(bytes)
        }
        if (data.size() >= (1 shl 24)) throw IOException("unsupported")
        val made = Block(4, data.toByteArray())
        if (comment >= 0) blocks[comment] = made else blocks.add(1, made)
        blocks.add(Block(1, ByteArray(PADDING)))
        put(out, byteArrayOf('f'.code.toByte(), 'L'.code.toByte(), 'a'.code.toByte(), 'C'.code.toByte()))
        for (i in blocks.indices) {
            val bytes = blocks[i].bytes
            val n = bytes.size
            val type = blocks[i].type
            put(
                out,
                byteArrayOf(
                    (type or (if (i == blocks.size - 1) 128 else 0)).toByte(),
                    ((n shr 16) and 255).toByte(),
                    ((n shr 8) and 255).toByte(),
                    (n and 255).toByte(),
                ),
            )
            put(out, bytes)
        }
        copy(input, p, out)
    }

    private fun number(out: ByteArrayOutputStream, n: Int) {
        out.write(n and 255)
        out.write((n shr 8) and 255)
        out.write((n shr 16) and 255)
        out.write(n ushr 24)
    }

    // ---- M4A ---------------------------------------------------------------------------------------

    /** Where the inside of the box called `name` begins and ends, looking among the boxes from `from` to `to`. */
    @Throws(IOException::class)
    private fun box(ch: FileChannel, from: Long, to: Long, name: String): LongArray? {
        var p = from
        while (p + 8 <= to) {
            val h = at(ch, p, 8)
            var size = be(h, 0).toLong() and 0xFFFFFFFFL
            var head = 8
            if (size == 1L) {
                if (p + 16 > to) return null
                val wide = at(ch, p + 8, 8)
                size = (be(wide, 0).toLong() shl 32) or (be(wide, 4).toLong() and 0xFFFFFFFFL)
                head = 16
            } else if (size == 0L) {
                size = to - p
            }
            if (size < head || p + size > to) return null
            if (ascii(h, 4, 4) == name) return longArrayOf(p + head, p + size)
            p += size
        }
        return null
    }

    @Throws(IOException::class)
    private fun atom(ch: FileChannel, list: LongArray, name: String): String? {
        val item = box(ch, list[0], list[1], name) ?: return null
        val data = box(ch, item[0], item[1], "data")
        if (data == null || data[1] - data[0] < 8) return null
        return String(at(ch, data[0] + 8, data[1] - data[0] - 8), StandardCharsets.UTF_8)
    }

    @Throws(IOException::class)
    private fun mp4(ch: FileChannel, info: Info) {
        val moov = box(ch, 0, ch.size(), "moov") ?: return
        val udta = box(ch, moov[0], moov[1], "udta") ?: return
        val meta = box(ch, udta[0], udta[1], "meta") ?: return
        val list = box(ch, meta[0] + 4, meta[1], "ilst") ?: return
        val mark = 0xA9.toChar().toString()
        put(info, "title", atom(ch, list, mark + "nam"))
        put(info, "artist", atom(ch, list, mark + "ART"))
        put(info, "album", atom(ch, list, mark + "alb"))
        lyrics(info, atom(ch, list, mark + "lyr"))
    }

    /**
     * Writes to `out` the file `input` with its title, artist or album changed: `changes` holds the new text under
     * `title`, `artist` and `album`, an empty text taking the field out and a missing one leaving it as it is.
     * Fails with "unsupported" for a file or a tag it cannot write without loss; `out` is then not to be used.
     */
    @JvmStatic
    @Throws(IOException::class)
    fun write(input: FileChannel, out: FileChannel, changes: Map<String, String>) {
        if (input.size() < 12) throw IOException("unsupported")
        val head = at(input, 0, 12)
        if (ascii(head, 0, 4) == "fLaC") {
            flacWrite(input, out, changes)
        } else if (ascii(head, 0, 3) == "ID3") {
            id3Write(input, out, changes, true)
        } else if (frame(head)) {
            id3Write(input, out, changes, false)
        } else {
            throw IOException("unsupported")
        }
    }
}
