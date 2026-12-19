package org.sonora.personal.data

import android.content.res.Resources
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import java.util.Locale
import org.sonora.personal.R
import org.sonora.personal.Track

object Sources {
    const val ALL = "all"; const val SPOTIFY = "spotify"; const val YOUTUBE = "youtube"; const val LOCAL = "local"
    const val APPLEMUSIC = "applemusic"; const val TIDAL = "tidal"; const val DEEZER = "deezer"
    const val JELLYFIN = "jellyfin"; const val PLEX = "plex"; const val SUBSONIC = "subsonic"
    const val RADIO = "radio"; const val DESKTOP = "desktop"
    /** Values of the source filter. */
    val FILTERS = listOf(ALL, SPOTIFY, YOUTUBE, LOCAL, APPLEMUSIC, TIDAL, DEEZER, JELLYFIN, PLEX, SUBSONIC)
    /** The order stored playlists are read in (loadPlaylists). */
    val PROVIDERS = listOf(SPOTIFY, YOUTUBE, APPLEMUSIC, TIDAL, DEEZER, JELLYFIN, PLEX, SUBSONIC, LOCAL)
}

/** A text that is resolved where it is shown. An argument may itself be a UiText. */
@Immutable
sealed interface UiText {
    data class Res(@StringRes val id: Int, val args: List<Any> = emptyList()) : UiText
    data class Plain(val value: String) : UiText
}
fun text(@StringRes id: Int, vararg args: Any): UiText = UiText.Res(id, args.toList())
fun plain(value: String): UiText = UiText.Plain(value)

/** getString(id, args) with nested UiText resolved first. */
fun UiText.resolve(resources: Resources): String = when (this) {
    is UiText.Plain -> value
    // Without arguments the text is taken as it stands, as getString(id) did: nothing reads it as a format.
    is UiText.Res -> if (args.isEmpty()) resources.getString(id) else resources.getString(
        id, *Array(args.size) { at -> args[at].let { if (it is UiText) it.resolve(resources) else it } },
    )
}

/** The answer of a call that can fail in a way the listener is told about. */
sealed interface Outcome<out T> {
    data class Done<T>(val value: T) : Outcome<T>
    data class Failed(val message: UiText) : Outcome<Nothing>
}

/** A playlist or album card: what the old code passed around as a JSONObject (main-4 §1.15). */
@Immutable
data class Playlist(
    val source: String,
    val id: String,
    val title: String,
    val owner: String,
    val artwork: String,
    val album: Boolean,      // Catalog.album(card)
    val json: String,        // the card exactly as stored or received; data turns it back into a JSONObject for the engine
) { val key: String get() = "$source:$id" }

/** main-4 §1.17. kind is "playlist", "album" or "artist" ("favorites" pins of an old build are skipped on read). */
@Immutable
data class Pin(val kind: String, val key: String, val title: String, val playlist: Playlist? = null) {
    companion object {
        fun playlist(p: Playlist) = Pin("playlist", p.key, p.title, p)
        fun album(track: Track) = Pin("album", albumKey(track), track.album)
        fun artist(name: String) = Pin("artist", name, name)
    }
}

/** A service's home page or a genre page (main-1 §1.11). */
@Immutable
sealed interface FeedItem {
    data class Song(val track: Track) : FeedItem
    /** playlist.album (Catalog.album) is what the opened page goes by. [albumLabel] is what the card's sub line
     *  says: a shelf's card is an album only when its `kind` says so (homeCard), whatever its id or flag says. */
    data class Collection(val playlist: Playlist, val albumLabel: Boolean = playlist.album) : FeedItem
}
@Immutable
data class FeedSection(val title: String, val items: List<FeedItem>) {
    val songs: List<Track> get() = items.mapNotNull { (it as? FeedItem.Song)?.track }
}
@Immutable data class HomeFeed(val quickPicks: List<Track>, val sections: List<FeedSection>)
@Immutable data class HomeFeedState(val feed: HomeFeed? = null, val loading: Boolean = false, val failed: Boolean = false)

/** An artist's page as a service gives it (openArtist, openCatalogArtist, goArtist). */
@Immutable
data class ArtistPage(val name: String, val artwork: String, val songs: List<Track>, val albums: List<Playlist>)

/** A change to one song that an OPEN detail page must follow in place (the old code patched `results`):
 *  "Remove only" of the song menu takes the song out of the page, the tag editor replaces it. */
@Immutable
sealed interface LibraryEdit {
    data class Removed(val track: Track) : LibraryEdit      // drop every row with track.key()
    data class Retagged(val track: Track) : LibraryEdit     // replace the row with the same key() by this one
}

/** What a detail page is opened for. The detail package turns it into a page (main-2 §1.4, main-4 §1.15). */
@Immutable
sealed interface DetailRequest {
    /** Songs already in hand: a library album or artist, the duplicates list. */
    data class Songs(val kind: UiText, val title: String, val meta: String, val cover: Track?,
                     val artwork: String = "", val tracks: List<Track>) : DetailRequest
    data class OfPlaylist(val playlist: Playlist) : DetailRequest                                  // loadPlaylist
    data class YouTubeArtist(val id: String, val name: String, val artwork: String) : DetailRequest // openArtist
    data class CatalogArtist(val source: String, val id: String, val name: String) : DetailRequest  // openCatalogArtist
    data class ArtistOf(val track: Track, val own: List<Track>) : DetailRequest                    // goArtist, service has a catalogue
}

/** A mood or genre tile of the search page; json is the tile as YouTube Music sent it. */
@Immutable data class Genre(val title: String, val json: String)

/** SORTS and SORT_LABELS, in the order the sort menu lists them. */
enum class SongSort(val stored: String, @StringRes val label: Int) {
    Default("default", R.string.sort_default), AddedNew("added_new", R.string.sort_added_new),
    AddedOld("added_old", R.string.sort_added_old), Title("title", R.string.sort_title),
    TitleDesc("title_desc", R.string.sort_title_desc), Artist("artist", R.string.sort_artist),
    Album("album", R.string.sort_album), Duration("duration", R.string.sort_duration);
    companion object {
        /** The order a stored value names; anything unknown is Default. */
        fun of(stored: String): SongSort = entries.firstOrNull { it.stored == stored } ?: Default
    }
}

/** LYRIC_SERVICES, main-5 §1.8: the ids as the native side names them, which are also the values stored. */
val LYRIC_SERVICES: List<String> = listOf("lrclib", "lrcred", "kugou", "netease", "youtube")
/** LYRIC_SERVICE_NAMES, same index. Never translated. */
val LYRIC_SERVICE_NAMES: List<String> = listOf("LRCLIB", "lrc.red", "Kugou 酷狗", "NetEase 網易雲", "YouTube Music")

// Names two packages show (the scrobbling page and the scrobbling row of General settings; the language
// picker and the language row of General settings). Never translated.
/** Scrobbler.SERVICES, same order. */
val SCROBBLE_SERVICES: List<String> = listOf("lastfm", "librefm", "listenbrainz", "maloja", "tealfm")
val SCROBBLE_NAMES: List<String> = listOf("Last.fm", "Libre.fm", "ListenBrainz", "Maloja", "teal.fm")
/** main-3 §1.4: a service's name; an id nobody knows reads as the first one, as it always did. */
fun scrobbleName(service: String): String = SCROBBLE_NAMES[maxOf(0, SCROBBLE_SERVICES.indexOf(service))]
/** main-3 §1.17: the languages the app carries; the first, "", follows the phone. */
val LANGUAGE_TAGS: List<String> = listOf("", "zh-TW", "zh-CN", "en", "ja", "ko", "es")
/** Each language in itself, same index; the first has no name of its own (R.string.language_system is shown). */
val LANGUAGE_NAMES: List<String?> = listOf(null, "繁體中文", "简体中文", "English", "日本語", "한국어", "Español")

// Pure helpers the old file had as small methods; used by several packages.

/** The artist text before the first ", ". A text that starts with ", " is left whole, as it always was. */
fun firstArtist(track: Track): String {
    val artist = track.artist.javaTrim()
    val comma = artist.indexOf(", ")
    return if (comma > 0) artist.substring(0, comma) else artist
}

/** album.trim() + "\u0000" + firstArtist(track): what the Albums page groups by and an album pin stores. */
fun albumKey(track: Track): String = track.album.javaTrim() + "\u0000" + firstArtist(track)

/** m:ss, Locale.ROOT, negatives as 0. Minutes never turn into hours: 75 minutes is 75:00. */
fun clock(ms: Long): String {
    val seconds = maxOf(0L, ms / 1000)
    return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
}

private val SpotifyTrackUri = Regex("spotify:track:[A-Za-z0-9]{22}")
private val SpotifyTrackCode = Regex("[A-Za-z0-9]{22}")

/** spotifyId(), main-1 §1.6: the `spotify:track:` URI a URI or an open.spotify.com link names, or null. Path
 *  segments before `track`, such as a locale, are allowed. */
fun spotifyTrackId(text: String): String? {
    if (SpotifyTrackUri.matches(text)) return text
    try {
        val link = Uri.parse(text)
        if (link.host == "open.spotify.com") {
            val parts = link.pathSegments
            for (at in 0 until parts.size - 1) {
                if (parts[at] == "track" && SpotifyTrackCode.matches(parts[at + 1])) return "spotify:track:" + parts[at + 1]
            }
        }
    } catch (ignored: Exception) {
    }
    return null
}

/** main-3 §1.18: bytes as megabytes with one decimal and a dot in every language. */
fun megabytes(bytes: Long): String = String.format(Locale.ROOT, "%.1f", bytes / 1048576.0)

/** Java's String.trim(), which the keys stored in pins were made with: it cuts what is not above a space, where
 *  Kotlin's trim() cuts every kind of Unicode white space. */
private fun String.javaTrim(): String = trim { it <= ' ' }
