package org.sonora.personal

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Internet radio: stations the listener added by their stream's address, and the ones a Subsonic server lists.
 * A station is a song whose id is its address and which has no length; it plays until it is stopped.
 */
object Radio {
    const val SOURCE = "radio"

    private fun kept(context: Context): JSONArray =
        try {
            JSONArray(context.getSharedPreferences("radio", 0).getString("stations", "[]"))
        } catch (e: Exception) {
            JSONArray()
        }

    @JvmStatic
    fun station(name: String?, address: String?): Track = Track(address, name, "", "", SOURCE, 0)

    /** The stations the listener added, in the order added. */
    @JvmStatic
    fun own(context: Context): MutableList<Track> {
        val out = ArrayList<Track>()
        val all = kept(context)
        for (i in 0 until all.length()) {
            val o = all.optJSONObject(i)
            if (o != null && !o.optString("url").isEmpty()) out.add(station(o.optString("name"), o.optString("url")))
        }
        return out
    }

    @JvmStatic
    fun mine(context: Context, track: Track): Boolean {
        for (t in own(context)) if (t.id == track.id) return true
        return false
    }

    /** The address as typed, made whole, or null when it is not one a station can play from. */
    @JvmStatic
    fun address(typed: String): String? {
        var url = typed.trim { it <= ' ' }
        if (url.isEmpty() || url.contains(" ")) return null
        if (!url.startsWith("http://") && !url.startsWith("https://")) url = "http://$url"
        return try {
            val uri = URI.create(url)
            if (uri.host == null || uri.host.isEmpty()) null else url
        } catch (e: Exception) {
            null
        }
    }

    @JvmStatic
    @Throws(Exception::class)
    fun add(context: Context, name: String?, address: String?) {
        val all = kept(context)
        for (i in 0 until all.length()) {
            val o = all.optJSONObject(i)
            if (o != null && o.optString("url") == address) {
                o.put("name", name)
                context.getSharedPreferences("radio", 0).edit().putString("stations", all.toString()).apply()
                return
            }
        }
        all.put(JSONObject().put("name", name).put("url", address))
        context.getSharedPreferences("radio", 0).edit().putString("stations", all.toString()).apply()
    }

    @JvmStatic
    fun remove(context: Context, track: Track) {
        val all = kept(context)
        val next = JSONArray()
        for (i in 0 until all.length()) {
            val o = all.optJSONObject(i)
            if (o != null && o.optString("url") != track.id) next.put(o)
        }
        context.getSharedPreferences("radio", 0).edit().putString("stations", next.toString()).apply()
    }

    /**
     * Where a station's sound comes from. Many stations publish a small playlist file that names the stream;
     * an .m3u or .pls is read for the first address in it. Any other address is the stream itself.
     */
    @JvmStatic
    fun resolve(address: String): String {
        val path = try {
            // An address with no path reads as the word "null", as it did when this was String.valueOf.
            val said: String? = URI.create(address).path
            said.toString().lowercase(Locale.ROOT)
        } catch (e: Exception) {
            return address
        }
        if (!path.endsWith(".m3u") && !path.endsWith(".pls")) return address
        var connection: HttpURLConnection? = null
        try {
            connection = URI.create(address).toURL().openConnection() as HttpURLConnection
            connection.connectTimeout = 10000
            connection.readTimeout = 10000
            connection.setRequestProperty("User-Agent", "Sonora (Android)")
            if (connection.responseCode >= 400) return address
            val bytes = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(4096)
                while (true) {
                    val n = input.read(buffer)
                    if (n == -1 || bytes.size() >= 65536) break
                    bytes.write(buffer, 0, n)
                }
            }
            for (raw in String(bytes.toByteArray(), StandardCharsets.UTF_8).replace("\r", "").split("\n")) {
                var line = raw.trim { it <= ' ' }
                // A .pls names its streams as File1=..., an .m3u gives one address a line.
                if (line.lowercase(Locale.ROOT).matches(Regex("file\\d+=.*"))) {
                    line = line.substring(line.indexOf('=') + 1).trim { it <= ' ' }
                }
                if (line.startsWith("http://") || line.startsWith("https://")) return line
            }
        } catch (e: Exception) {
            Log.w("Sonora", "radio playlist " + e.javaClass.simpleName)
        } finally {
            connection?.disconnect()
        }
        return address
    }
}
