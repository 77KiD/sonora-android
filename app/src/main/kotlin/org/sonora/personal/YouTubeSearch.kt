// Track is still a package-private Java class in this tree, which a public Kotlin signature may not name.
// The suppression goes once Track is Kotlin.
@file:Suppress("EXPOSED_FUNCTION_RETURN_TYPE")

package org.sonora.personal

import android.net.Uri
import org.json.JSONObject
import java.util.Collections

/** Link recognition/oEmbed only; catalogue search is performed by the original Rust core. */
object YouTubeSearch {
    private val ID = Regex("[A-Za-z0-9_-]{11}")

    @JvmStatic
    fun videoId(text: String): String? {
        if (text.matches(ID)) return text
        try {
            val uri = Uri.parse(text)
            val host = uri.host ?: return null
            if (host == "youtu.be") {
                val id = uri.lastPathSegment
                return if (valid(id)) id else null
            }
            if (host == "youtube.com" || host.endsWith(".youtube.com")) {
                val id = uri.getQueryParameter("v")
                if (valid(id)) return id
                val parts = uri.pathSegments
                if (parts.size == 2 && (parts[0] == "shorts" || parts[0] == "embed") && valid(parts[1])) return parts[1]
            }
        } catch (ignored: Exception) {
        }
        return null
    }

    private fun valid(id: String?): Boolean = id != null && id.matches(ID)

    @JvmStatic
    @Throws(Exception::class)
    fun search(query: String): MutableList<Track> {
        val id = videoId(query)
            ?: return YouTubeAccount.tracks(NativeBridge.INSTANCE.call("yt_search", JSONObject().put("query", query)).getJSONArray("tracks"))
        val meta = JSONObject(Http.request("https://www.youtube.com/oembed?url=https://www.youtube.com/watch?v=$id&format=json", null, null))
        return Collections.singletonList(Track(id, meta.optString("title", id), meta.optString("author_name"), "", "youtube", 0))
    }
}
