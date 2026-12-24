package org.sonora.personal

import org.json.JSONException
import org.json.JSONObject

/** A playable item with a provider-qualified identity shared by the library and queue. */
class Track(
    id: String?,
    title: String?,
    artist: String?,
    album: String?,
    @JvmField val source: String,
    @JvmField val duration: Long,
    artwork: String?,
) {
    @JvmField val id: String = id ?: ""
    @JvmField val title: String = title ?: ""
    @JvmField val artist: String = artist ?: ""
    @JvmField val album: String = album ?: ""
    @JvmField val artwork: String = artwork ?: ""

    /** When the song joined the provider's library, in milliseconds; 0 when the provider does not say. */
    @JvmField var added: Long = 0

    /** The song's identity across services, made once: lists are searched and compared by it over and over. */
    private val key: String = source + ":" + this.id

    constructor(id: String?, title: String?, artist: String?, album: String?, source: String, duration: Long) :
        this(id, title, artist, album, source, duration, "")

    fun key(): String = key

    fun json(): JSONObject {
        val o = JSONObject()
        try {
            o.put("id", id).put("title", title).put("artist", artist).put("album", album).put("source", source)
                .put("duration", duration).put("artwork", artwork)
            if (added > 0) o.put("added", added)
        } catch (ignored: JSONException) {
        }
        return o
    }

    companion object {
        @JvmStatic
        fun from(o: JSONObject): Track {
            val t = Track(
                o.optString("id"), o.optString("title"), o.optString("artist"), o.optString("album"),
                o.optString("source", "local"), o.optLong("duration"), o.optString("artwork"),
            )
            t.added = o.optLong("added")
            return t
        }
    }
}
