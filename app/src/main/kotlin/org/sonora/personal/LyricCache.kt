package org.sonora.personal

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.security.MessageDigest

/**
 * Lyrics the lyric services answered with, kept in the app's cache folder. A service that is asked for a song's
 * lyrics learns that the song is played, so a song is asked about once and read from here after that, not each
 * time it plays. Clearing the app's cache in Android's settings empties it.
 */
object LyricCache {
    /** How long lyrics that were found are read from here, and how long a song is taken to have none. */
    private const val FOUND = 90L * 24 * 60 * 60 * 1000
    private const val NONE = 3L * 24 * 60 * 60 * 1000

    /** How many songs are kept; past it the ones written longest ago go. */
    private const val LIMIT = 400
    private const val TRIM = 50

    @Throws(Exception::class)
    private fun file(context: Context, song: String): File {
        val name = StringBuilder()
        for (b in MessageDigest.getInstance("SHA-256").digest(song.toByteArray(StandardCharsets.UTF_8))) {
            name.append(String.format("%02x", b))
        }
        return File(File(context.cacheDir, "lyrics"), "$name.json")
    }

    /**
     * What was kept for `song`, or null when the services are to be asked. That a song has no lyrics only holds
     * for the services that were asked then: asked of others, it is asked again.
     */
    @JvmStatic
    fun read(context: Context, song: String, services: String): JSONObject? {
        try {
            val file = file(context, song)
            if (!file.isFile) return null
            val kept = JSONObject(String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
            val found = kept.getJSONObject("found")
            val lines = found.optJSONArray("lines")
            val none = lines == null || lines.length() == 0
            val age = System.currentTimeMillis() - file.lastModified()
            if (age < 0 || age > (if (none) NONE else FOUND) || none && services != kept.optString("services")) {
                file.delete()
                return null
            }
            return found
        } catch (e: Exception) {
            return null
        }
    }

    /** Keeps what the services answered. An empty answer a service's silence may be behind is not kept. */
    @JvmStatic
    fun write(context: Context, song: String, services: String, found: JSONObject?) {
        if (found == null || found.optBoolean("unsure")) return
        try {
            val file = file(context, song)
            val folder = file.parentFile!!
            val part = File(file.path + ".part")
            if (!folder.isDirectory && !folder.mkdirs()) return
            FileOutputStream(part).use { out ->
                out.write(JSONObject().put("services", services).put("found", found).toString().toByteArray(StandardCharsets.UTF_8))
            }
            if (!part.renameTo(file)) {
                part.delete()
                return
            }
            val all = folder.listFiles { _, name -> name.endsWith(".json") }
            if (all == null || all.size <= LIMIT) return
            all.sortWith { a, b -> a.lastModified().compareTo(b.lastModified()) }
            for (i in 0 until TRIM) all[i].delete()
        } catch (e: Exception) {
            Log.w("Sonora", "lyrics not kept: " + e.javaClass.simpleName)
        }
    }
}
