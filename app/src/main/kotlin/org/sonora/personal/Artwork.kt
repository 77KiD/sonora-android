package org.sonora.personal

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Looper
import android.util.LruCache
import android.view.View
import android.widget.ImageView
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.max

/** Bounded, asynchronous album artwork, using original Sonora icon geometry as the fallback. */
object Artwork {
    private val CACHE = object : LruCache<String, Bitmap>(16384) {
        override fun sizeOf(key: String, b: Bitmap): Int = b.byteCount / 1024
    }

    /**
     * Image CDNs the synced Spotify and YouTube Music libraries point at; nothing else is fetched. Java's own
     * immutable set is kept: asked for an address with no host it throws, where `setOf` would answer no.
     */
    private val HOSTS: Set<String> = java.util.Set.of(
        "avatars.githubusercontent.com", "i.scdn.co", "mosaic.scdn.co", "image-cdn-fa.spotifycdn.com", "image-cdn-ak.spotifycdn.com",
        "i.ytimg.com", "lh3.googleusercontent.com", "yt3.googleusercontent.com", "yt3.ggpht.com"
    )

    // Track is still a Java class only its package sees, which a public function may not name; once Track is
    // Kotlin the suppression has nothing left to do and goes.
    @Suppress("EXPOSED_PARAMETER_TYPE")
    @JvmStatic
    fun load(context: Context, image: ImageView, track: Track, worker: Executor?) {
        val key = "${track.source}:${track.id}"
        image.setTag(R.id.artwork_key, "${track.id}|${track.artwork}")
        if (track.source == "local") {
            fetch(context, image, key, worker) {
                MediaMetadataRetriever().closing { m ->
                    m.setDataSource(context, Uri.parse(track.id))
                    m.embeddedPicture
                }
            }
            return
        }
        fetch(context, image, key, worker) { download(context, address(track)) }
    }

    /**
     * `use` for the retriever, which is no AutoCloseable before Android 10: it is closed by name, as the Java's
     * try-with-resources closed it.
     */
    private inline fun <R> MediaMetadataRetriever.closing(block: (MediaMetadataRetriever) -> R): R {
        var failure: Throwable? = null
        try {
            return block(this)
        } catch (e: Throwable) {
            failure = e
            throw e
        } finally {
            val thrown = failure
            if (thrown == null) {
                close()
            } else {
                try {
                    close()
                } catch (suppressed: Throwable) {
                    thrown.addSuppressed(suppressed)
                }
            }
        }
    }

    /** A YouTube Music song's own cover when it has one, otherwise the video's thumbnail. */
    private fun address(track: Track): String? {
        if (MediaServer.`is`(track.source)) {
            return if (track.artwork.isNullOrEmpty()) null else "server:${track.source}:${track.artwork}"
        }
        if (track.source != "youtube") return track.artwork
        val cover = track.artwork.orEmpty()
        if (cover.startsWith("https://lh3.googleusercontent.com/") || cover.startsWith("https://yt3.googleusercontent.com/")) return cover
        return "https://i.ytimg.com/vi/${track.id}/hqdefault.jpg"
    }

    /** Playlist covers and other artwork that is only known by its address. */
    @JvmStatic
    fun url(context: Context, image: ImageView, address: String?, worker: Executor?) {
        image.setTag(R.id.artwork_key, address)
        fetch(context, image, "url:$address", worker) { download(context, address) }
    }

    /** Lets go of the pictures kept for a quick redraw; the ones on screen stay with their views. */
    @JvmStatic
    fun trim() {
        CACHE.evictAll()
    }

    private fun interface Source {
        @Throws(Exception::class)
        fun read(): ByteArray?
    }

    private fun fetch(context: Context, image: ImageView, key: String, worker: Executor?, source: Source) {
        image.tag = key
        image.setImageResource(R.drawable.up_music)
        image.imageTintList = ColorStateList.valueOf(context.getColor(R.color.up_muted_foreground))
        image.scaleType = ImageView.ScaleType.CENTER_INSIDE
        // A picture is decoded no larger than the view that shows it. A view not yet placed has no size to go by,
        // so its picture waits until it joins the window, which is before it is first drawn.
        if (image.layoutParams == null && !image.isAttachedToWindow) {
            image.post { if (key == image.tag) sized(image, key, worker, source) }
            return
        }
        sized(image, key, worker, source)
    }

    private fun sized(image: ImageView, key: String, worker: Executor?, source: Source) {
        val at = image.layoutParams
        var side = if (at == null) -1 else max(at.width, at.height)
        // A picture that fills its frame is as large as the frame turns out to be, known once it is laid out.
        if (side <= 0 && at != null) {
            side = max(image.width, image.height)
            if (side <= 0) {
                image.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
                    override fun onLayoutChange(v: View?, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
                        if (r - l <= 0 && b - t <= 0) return
                        image.removeOnLayoutChangeListener(this)
                        if (key == image.tag) image.post { if (key == image.tag) sized(image, key, worker, source) }
                    }
                })
                return
            }
        }
        val limit = when {
            side <= 0 -> LARGE
            side <= 200 -> 200
            side <= 420 -> 420
            side <= 560 -> 560
            else -> LARGE
        }
        val sizedKey = "$key@$limit"
        var existing = CACHE.get(sizedKey)
        if (existing == null && limit < LARGE) existing = CACHE.get("$key@$LARGE")
        if (existing != null) {
            bind(image, existing)
            return
        }
        FETCHERS.execute {
            // The row may have been given another song, or scrolled away, while this waited its turn.
            if (key != image.tag) return@execute
            val bitmap = try {
                decode(source.read(), limit)
            } catch (ignored: Exception) {
                null
            } ?: return@execute
            CACHE.put(sizedKey, bitmap)
            image.post { if (key == image.tag) bind(image, bitmap) }
        }
    }

    /**
     * Pictures are fetched on threads of their own, newest asked first. A list flung through asks for hundreds of
     * covers, and on the window's shared workers a search or a sync then waited behind all of them; the ones still
     * on screen when the fling stops are the ones asked last.
     */
    private val FETCHERS: ThreadPoolExecutor = fetchers()

    private fun fetchers(): ThreadPoolExecutor {
        val newestFirst = object : LinkedBlockingDeque<Runnable>() {
            override fun offer(task: Runnable): Boolean = offerFirst(task)
        }
        val pool = ThreadPoolExecutor(3, 3, 30, TimeUnit.SECONDS, newestFirst, ThreadFactory { task ->
            val thread = Thread(task, "artwork")
            thread.isDaemon = true
            thread
        })
        pool.allowCoreThreadTimeOut(true)
        return pool
    }

    /** The longest side of a picture shown large: the full screen cover, the widget. */
    private const val LARGE = 640

    /** The same artwork, read on the caller's thread: the home screen widget draws it into bitmaps. */
    @Suppress("EXPOSED_PARAMETER_TYPE")
    @JvmStatic
    fun bitmap(context: Context, track: Track): Bitmap? {
        val key = "${track.source}:${track.id}@$LARGE"
        val existing = CACHE.get(key)
        if (existing != null) return existing
        var bitmap: Bitmap? = null
        try {
            if (track.source == "local") {
                MediaMetadataRetriever().closing { m ->
                    m.setDataSource(context, Uri.parse(track.id))
                    bitmap = decode(m.embeddedPicture, LARGE)
                }
            } else if (Looper.myLooper() === Looper.getMainLooper()) {
                // The widget asks on the main thread, which must never wait for the network: a picture already on
                // the phone is read, and one that is not is fetched behind, for the next time the widget is drawn.
                val address = address(track)
                if (!address.isNullOrEmpty()) {
                    val file = kept(context, address)
                    if (file.isFile && file.length() > 0) {
                        bitmap = decode(Files.readAllBytes(file.toPath()), LARGE)
                    } else {
                        val app = context.applicationContext
                        val behind = Thread({
                            try {
                                download(app, address)
                            } catch (ignored: Exception) {
                            }
                        }, "artwork-behind")
                        behind.isDaemon = true
                        behind.start()
                    }
                }
            } else {
                bitmap = decode(download(context, address(track)), LARGE)
            }
        } catch (ignored: Exception) {
        }
        if (bitmap != null) CACHE.put(key, bitmap)
        return bitmap
    }

    private fun decode(bytes: ByteArray?, limit: Int): Bitmap? {
        if (bytes == null || bytes.size > 4 * 1024 * 1024) return null
        val options = BitmapFactory.Options()
        options.inJustDecodeBounds = true
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        if (options.outWidth <= 0 || options.outWidth > 16384 || options.outHeight > 16384) return null
        options.inJustDecodeBounds = false
        options.inSampleSize = 1
        while (max(options.outWidth, options.outHeight) / options.inSampleSize >= limit * 2) options.inSampleSize *= 2
        var bitmap: Bitmap? = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        // YouTube's 4:3 thumbnails carry black bands above and below a 16:9 frame.
        if (bitmap != null && bitmap.width * 3 == bitmap.height * 4) {
            val band = bitmap.height / 8
            bitmap = Bitmap.createBitmap(bitmap, 0, band, bitmap.width, bitmap.height - band * 2)
        }
        // Brought down to the size it shows at: a card's cover then holds a third of the memory.
        if (bitmap != null) {
            val side = max(bitmap.width, bitmap.height)
            if (side > limit) {
                bitmap = Bitmap.createScaledBitmap(bitmap, max(1, bitmap.width * limit / side), max(1, bitmap.height * limit / side), true)
            }
        }
        // A small picture is only ever drawn, so it lives in graphics memory alone instead of there and in the heap.
        if (bitmap != null && limit < LARGE) {
            try {
                val drawn = bitmap.copy(Bitmap.Config.HARDWARE, false)
                if (drawn != null) {
                    bitmap.recycle()
                    bitmap = drawn
                }
            } catch (ignored: Exception) {
            }
        }
        return bitmap
    }

    /** How much the pictures kept on the phone may take up before the oldest are dropped. */
    private const val KEPT_LIMIT = 64L * 1024 * 1024
    private var keptSince = 0

    private fun kept(context: Context, address: String): File {
        val dir = File(context.cacheDir, "artwork")
        dir.mkdirs()
        val hash = MessageDigest.getInstance("SHA-256").digest(address.toByteArray(Charsets.UTF_8))
        val name = StringBuilder()
        for (i in 0 until 16) name.append(String.format("%02x", hash[i]))
        return File(dir, name.toString())
    }

    /** Drops the oldest kept pictures once they are over their size; looked at once in a while. */
    @JvmStatic
    @Synchronized
    private fun trim(dir: File?) {
        if (++keptSince < 40) return
        keptSince = 0
        val files = dir?.listFiles() ?: return
        var total = 0L
        for (f in files) total += f.length()
        if (total <= KEPT_LIMIT) return
        files.sortWith { a, b -> a.lastModified().compareTo(b.lastModified()) }
        for (f in files) {
            if (total <= KEPT_LIMIT * 3 / 4) break
            total -= f.length()
            f.delete()
        }
    }

    /** A picture's bytes: from the phone when it was fetched before, so a cover is downloaded once. */
    private fun download(context: Context, address: String?): ByteArray? {
        if (address.isNullOrEmpty()) return null
        // A picture on the user's own server is named by its reference, so no token is kept with it.
        val served = address.startsWith("server:")
        val real = (if (served) MediaServer.picture(context, address, 640) else address) ?: return null
        val uri = URI.create(real)
        val allowed = if (served) "https" == uri.scheme || "http" == uri.scheme else "https" == uri.scheme && uri.host in HOSTS
        if (!allowed) return null
        val file = kept(context, address)
        if (file.isFile && file.length() > 0) {
            try {
                val bytes = Files.readAllBytes(file.toPath())
                file.setLastModified(System.currentTimeMillis())
                return bytes
            } catch (ignored: Exception) {
            }
        }
        val bytes = fetch(uri)
        if (bytes != null && bytes.isNotEmpty()) {
            try {
                val part = File(file.path + ".part")
                FileOutputStream(part).use { out -> out.write(bytes) }
                part.renameTo(file)
                trim(file.parentFile)
            } catch (ignored: Exception) {
            }
        }
        return bytes
    }

    private fun fetch(uri: URI): ByteArray? {
        val connection = uri.toURL().openConnection() as HttpURLConnection
        connection.connectTimeout = 10000
        connection.readTimeout = 10000
        try {
            return connection.inputStream.use { stream ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val n = stream.read(buffer)
                    if (n == -1) break
                    if (out.size() + n > 4 * 1024 * 1024) return null
                    out.write(buffer, 0, n)
                }
                out.toByteArray()
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun bind(image: ImageView, bitmap: Bitmap) {
        image.imageTintList = null
        image.scaleType = ImageView.ScaleType.CENTER_CROP
        image.setImageBitmap(bitmap)
    }
}
