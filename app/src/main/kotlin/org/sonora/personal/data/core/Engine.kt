package org.sonora.personal.data.core

import android.app.Application
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.sonora.personal.Catalog
import org.sonora.personal.Library
import org.sonora.personal.SpotifyAccount
import org.sonora.personal.SyncDiagnostics
import org.sonora.personal.Track
import org.sonora.personal.YouTubeAccount
import org.sonora.personal.data.Container
import org.sonora.personal.data.FeedItem
import org.sonora.personal.data.FeedSection
import org.sonora.personal.data.HomeFeed
import org.sonora.personal.data.Playlist

/** The Library, the Spotify account and the one YouTubeAccount whose `ready` flag everybody reads. */
class EngineHandles(app: Application) {
    val library: Library by lazy { Library(app) }
    val spotify: SpotifyAccount by lazy { SpotifyAccount.get(app) }
    val youtube: YouTubeAccount by lazy { YouTubeAccount(app) }
}

/** One per process: every data file uses these and never makes its own. */
val Container.engine: EngineHandles get() = single(EngineHandles::class) { EngineHandles(it.app) }

// The one place engine JSON becomes a model and back. Every data file uses these; none writes its own.

/** A playlist or album card as a service or the store gives it. The card itself is kept as text, so the engine
 *  gets back exactly what it handed out. */
fun playlistOf(card: JSONObject): Playlist = Playlist(
    source = card.optString("source"),
    id = card.optString("id"),
    title = card.optString("title"),
    owner = card.optString("owner"),
    artwork = card.optString("artwork"),
    album = Catalog.album(card),
    json = card.toString(),
)

/** The card the engine is handed. A playlist that carries no readable card is written out from its fields, in
 *  the shape Catalog.card gives an album. */
fun Playlist.card(): JSONObject = try {
    JSONObject(json)
} catch (unreadable: JSONException) {
    val card = JSONObject().put("id", id).put("title", title).put("source", source).put("owner", owner).put("artwork", artwork)
    if (album) card.put("album", true)
    card
}

/** Track.from per entry; an entry that does not parse is skipped. */
fun tracksOf(array: JSONArray?): List<Track> {
    if (array == null) return emptyList()
    val out = ArrayList<Track>(array.length())
    for (at in 0 until array.length()) {
        val entry = array.optJSONObject(at) ?: continue
        try {
            out.add(Track.from(entry))
        } catch (ignored: Exception) {
        }
    }
    return out
}

/** One shelf of a home or genre page (main-1 §1.11): a song is `{"kind":"track","track":{...}}`, anything else
 *  is a card that opens as a playlist does. Null when no item can be shown. */
fun sectionOf(section: JSONObject): FeedSection? {
    val items = section.optJSONArray("items") ?: return null
    val out = ArrayList<FeedItem>(items.length())
    for (at in 0 until items.length()) {
        val item = items.optJSONObject(at) ?: continue
        val kind = item.optString("kind")
        if (kind == "track") {
            // A song that cannot be read gets no card and takes no place.
            try {
                out.add(FeedItem.Song(Track.from(item.getJSONObject("track"))))
            } catch (ignored: Exception) {
            }
            continue
        }
        // A shelf names its albums by `kind`, and YouTube Music and Deezer name them in no other way; an album
        // the service marks only on the card or in its id is one as well.
        val card = playlistOf(item)
        out.add(FeedItem.Collection(if (kind == "album" && !card.album) card.copy(album = true) else card))
    }
    return if (out.isEmpty()) null else FeedSection(section.optString("title"), out)
}

/** A service's home page: its quick picks and its shelves, in the order sent. */
fun feedOf(feed: JSONObject): HomeFeed {
    val sections = feed.optJSONArray("sections")
    val shelves = ArrayList<FeedSection>()
    if (sections != null) {
        for (at in 0 until sections.length()) {
            val section = sections.optJSONObject(at) ?: continue
            sectionOf(section)?.let(shelves::add)
        }
    }
    return HomeFeed(tracksOf(feed.optJSONArray("quick_picks")), shelves)
}

/** What went wrong, for the log: the kind of failure and, where a service answered, its status. Never an address. */
fun why(e: Exception): String {
    val message = e.message
    return SyncDiagnostics.code(e) + if (message != null && (message.startsWith("HTTP ") || message == "rejected")) " $message" else ""
}
