package org.sonora.personal

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * The album a song is on and the artist who made it, as the song's own service lists them: the whole album
 * rather than the part of it in the library, and an artist's best known songs and albums. Each service answers
 * in its own words; here they are brought to one shape.
 */
object Catalog {
    /** Where a song belongs. `album` is the id a playlist of that service opens by; an empty one is not known. */
    class Ref {
        @JvmField var album = ""
        @JvmField var albumTitle = ""
        @JvmField var albumArt = ""
        @JvmField var artist = ""
        @JvmField var artistName = ""
    }

    /** An artist's page: songs to play and albums to open, each album a card like a playlist's. */
    class Page {
        @JvmField var name = ""
        @JvmField var artwork = ""
        @JvmField val songs: MutableList<Track> = ArrayList()
        @JvmField val albums = JSONArray()
    }

    @JvmStatic
    fun has(context: Context, source: String): Boolean = when (source) {
        "spotify" -> SpotifyWeb.ready(context)
        "tidal", "jellyfin", "subsonic", "plex", "deezer", "applemusic" -> MediaServer.ready(context, source)
        else -> false
    }

    @JvmStatic
    @Throws(Exception::class)
    fun about(context: Context, track: Track): Ref = when {
        track.source == "spotify" -> SpotifyWeb.about(context, track)
        WebAccount.`is`(track.source) -> WebMusic.about(context, track)
        else -> MediaServer.about(context, track)
    }

    @JvmStatic
    @Throws(Exception::class)
    fun artist(context: Context, source: String, ref: Ref): Page = when {
        source == "spotify" -> SpotifyWeb.artist(context, ref.artist, ref.artistName)
        WebAccount.`is`(source) -> WebMusic.artist(context, source, ref.artist, ref.artistName)
        else -> MediaServer.artist(context, source, ref.artist, ref.artistName)
    }

    /** An album as a card that opens the way a playlist does. */
    @JvmStatic
    @Throws(Exception::class)
    fun card(source: String?, id: String?, title: String?, owner: String?, artwork: String?): JSONObject =
        JSONObject().put("id", id).put("title", title).put("source", source).put("owner", owner)
            .put("artwork", artwork).put("album", true)

    @JvmStatic
    fun album(card: JSONObject): Boolean {
        val id = card.optString("id")
        return card.optBoolean("album") || id.startsWith("album:") || id.startsWith("spotify:album:")
    }

    @JvmStatic
    fun year(date: String?): String =
        if (date != null && date.length >= 4 && date.substring(0, 4).matches(Regex("\\d{4}"))) date.substring(0, 4) else ""
}
