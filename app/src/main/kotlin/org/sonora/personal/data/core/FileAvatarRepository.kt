package org.sonora.personal.data.core

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.sonora.personal.R
import org.sonora.personal.data.AvatarRepository
import org.sonora.personal.data.Container

/** The listener's own picture, shown in place of the account icon (the old `avatar()`, `avatarChanged()` and
 *  `avatarPicked()`): the middle of the picture chosen, as a square of 256 pixels in the app's own files.
 *  Nothing else of it is kept. */
internal class FileAvatarRepository(private val c: Container) : AvatarRepository {
    private val file: File get() = File(c.app.filesDir, "avatar.jpg")

    // It is small and read once, when somebody first asks for it.
    private val shown by lazy { MutableStateFlow(if (file.isFile) BitmapFactory.decodeFile(file.path) else null) }

    override val picture: StateFlow<Bitmap?> get() = shown

    override suspend fun set(from: Uri): Boolean = withContext(c.scopes.io) {
        val square = keep(from) ?: return@withContext false
        // Shown as soon as it is kept, whether or not the one who asked still waits for the answer.
        shown.value = square
        true
    }

    override fun remove() {
        val kept = file
        if (!kept.delete() && kept.exists()) {
            c.messages.toast(R.string.avatar_failed)
            return
        }
        shown.value = null
    }

    /** Reads the picture, cuts its middle to a square of [SIDE] pixels and writes it. Null when any step failed. */
    private fun keep(from: Uri): Bitmap? = try {
        val read = (if (Build.VERSION.SDK_INT >= 28) decoded(from) else sampled(from)) ?: throw IOException("unreadable")
        val side = min(read.width, read.height)
        val middle = Bitmap.createBitmap(read, (read.width - side) / 2, (read.height - side) / 2, side, side)
        val square = if (side == SIDE) middle else Bitmap.createScaledBitmap(middle, SIDE, SIDE, true)
        // Written beside the picture and put in its place when whole, so a write that fails leaves the old one.
        val part = File(c.app.filesDir, "avatar.part")
        FileOutputStream(part).use { out ->
            if (!square.compress(Bitmap.CompressFormat.JPEG, 90, out)) throw IOException("unwritten")
        }
        if (!part.renameTo(file)) {
            part.delete()
            throw IOException("unkept")
        }
        square
    } catch (failed: Throwable) {
        Log.w("Sonora", "avatar " + failed.javaClass.simpleName)
        null
    }

    /** From Android 9: the decoder turns the picture the way it was taken and shrinks it as it reads, so a large
     *  photo costs little memory. */
    private fun decoded(from: Uri): Bitmap? {
        if (Build.VERSION.SDK_INT < 28) return null
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.app.contentResolver, from)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val w = info.size.width
            val h = info.size.height
            val scale = min(1f, SIDE / max(1, min(w, h)).toFloat())
            decoder.setTargetSize(max(1, (w * scale).roundToInt()), max(1, (h * scale).roundToInt()))
        }
    }

    /** Before Android 9: the size is read first, then the picture at the largest halving that still leaves its
     *  shorter side [SIDE] pixels. A picture taken sideways stays sideways here. */
    private fun sampled(from: Uri): Bitmap? {
        val resolver = c.app.contentResolver
        val bounds = BitmapFactory.Options()
        bounds.inJustDecodeBounds = true
        resolver.openInputStream(from).use { BitmapFactory.decodeStream(it, null, bounds) }
        val options = BitmapFactory.Options()
        options.inSampleSize = 1
        while (min(bounds.outWidth, bounds.outHeight) / (options.inSampleSize * 2) >= SIDE) options.inSampleSize *= 2
        return resolver.openInputStream(from).use { BitmapFactory.decodeStream(it, null, options) }
    }

    private companion object {
        const val SIDE = 256
    }
}
