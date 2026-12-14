package org.sonora.personal

import android.net.Uri

/** Requests of YouTube's ad system that the embedded player does not load. */
object YouTubeAds {
    private val HOSTS = setOf(
        "doubleclick.net", "googleadservices.com", "googlesyndication.com",
        "imasdk.googleapis.com", "pagead2.googlesyndication.com", "static.doubleclick.net", "ad.doubleclick.net",
    )
    private val PATHS = arrayOf(
        "/pagead/", "/api/stats/ads", "/ptracking", "/get_midroll_info", "/youtubei/v1/log_event?alt=json&key=", "/generate_204?ad",
    )

    @JvmStatic
    fun blocked(uri: Uri): Boolean {
        val host = uri.host ?: return false
        for (blocked in HOSTS) {
            if (host == blocked || host.endsWith(".$blocked")) return true
        }
        if (!host.endsWith("youtube.com") && !host.endsWith("youtube-nocookie.com")) return false
        val path = uri.encodedPath ?: ""
        val rest = if (uri.encodedQuery == null) path else path + "?" + uri.encodedQuery
        for (blocked in PATHS) {
            if (rest.startsWith(blocked) || path.startsWith(blocked)) return true
        }
        return false
    }
}
