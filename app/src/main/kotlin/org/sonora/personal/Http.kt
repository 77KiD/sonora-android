package org.sonora.personal

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.nio.charset.StandardCharsets

/** Small bounded HTTPS client. Response bodies and credentials are never logged. */
object Http {
    @JvmStatic
    @Throws(Exception::class)
    fun form(url: String, body: String?): JSONObject =
        JSONObject(request(url, body, "application/x-www-form-urlencoded"))

    @JvmStatic
    @Throws(Exception::class)
    fun json(url: String, body: JSONObject): JSONObject =
        JSONObject(request(url, body.toString(), "application/json"))

    @JvmStatic
    @Throws(Exception::class)
    fun request(url: String, body: String?, type: String?): String =
        request(url, body, type, emptyMap())

    @JvmStatic
    @Throws(Exception::class)
    fun request(url: String, body: String?, type: String?, headers: Map<String, String>): String {
        val uri = URI.create(url)
        require(uri.scheme == "https") { "HTTPS required" }
        val connection = uri.toURL().openConnection() as HttpURLConnection
        connection.connectTimeout = 15000
        connection.readTimeout = 20000
        connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 Chrome/142.0.0.0 Mobile Safari/537.36")
        connection.setRequestProperty("Accept-Language", "zh-TW,zh;q=0.9,en;q=0.8")
        connection.instanceFollowRedirects = false
        for (header in headers.entries) connection.setRequestProperty(header.key, header.value)
        try {
            if (body != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "$type; charset=utf-8")
                if (url.contains("music.youtube.com")) {
                    connection.setRequestProperty("Origin", "https://music.youtube.com")
                    connection.setRequestProperty("Referer", "https://music.youtube.com/")
                }
                val bytes = body.toByteArray(StandardCharsets.UTF_8)
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { out -> out.write(bytes) }
            }
            val code = connection.responseCode
            val stream: InputStream = (if (code >= 400) connection.errorStream else connection.inputStream)
                ?: throw IOException("HTTP $code")
            stream.use {
                ByteArrayOutputStream().use { bytes ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        val n = stream.read(buffer)
                        if (n == -1) break
                        if (bytes.size() + n > 8 * 1024 * 1024) throw IOException("response too large")
                        bytes.write(buffer, 0, n)
                    }
                    val response = bytes.toString("UTF-8")
                    // OAuth polling returns useful structured errors at HTTP 400.
                    if (code >= 400 && !url.startsWith("https://accounts.spotify.com/")) throw IOException("HTTP $code")
                    return response
                }
            }
        } finally {
            connection.disconnect()
        }
    }
}
