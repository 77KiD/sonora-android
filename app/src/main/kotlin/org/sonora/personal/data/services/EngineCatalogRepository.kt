package org.sonora.personal.data.services

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.sonora.personal.Catalog
import org.sonora.personal.MediaServer
import org.sonora.personal.Track
import org.sonora.personal.WebMusic
import org.sonora.personal.YouTubeAccount
import org.sonora.personal.data.ArtistPage
import org.sonora.personal.data.CatalogRepository
import org.sonora.personal.data.Container
import org.sonora.personal.data.Playlist
import org.sonora.personal.data.Sources
import org.sonora.personal.data.core.engine
import org.sonora.personal.data.core.playlistOf
import org.sonora.personal.data.core.why
import org.sonora.personal.data.firstArtist

/** The album a song is on and the artist who made it, as the song's own service lists them (the reading half
 *  of the old `openArtist`, `openCatalogArtist`, `goArtist` and `goAlbum`), and Deezer's own mark for music made
 *  by AI (`markAi`, `aiSongs`, `aiAsked`). What a page does with an answer, or with none, is the page's. */
internal class EngineCatalogRepository(private val c: Container) : CatalogRepository {
    private val marked = MutableStateFlow<Set<String>>(emptySet())
    /** The Deezer songs already asked about, so each is asked once. */
    private val asked = HashSet<String>()

    override val aiMarks: StateFlow<Set<String>> = marked.asStateFlow()

    override fun has(source: String): Boolean = Catalog.has(c.app, source)

    /** An artist's own page on YouTube Music: the best known songs, and the albums in a row above them. The
     *  page keeps the name it was opened with, so none is given here. */
    override suspend fun youtubeArtist(id: String): ArtistPage? = withContext(c.scopes.io) {
        val got = try {
            c.engine.youtube.artist(id)
        } catch (e: Exception) {
            Log.w("Sonora", "youtube artist " + why(e))
            return@withContext null
        }
        // Songs that cannot be read leave the list empty; the albums still show.
        val songs: List<Track> = try {
            YouTubeAccount.tracks(got.optJSONArray("tracks"))
        } catch (ignored: Exception) {
            emptyList()
        }
        ArtistPage("", got.optString("artwork"), songs, cards(got.optJSONArray("albums")))
    }

    /** An artist's own page on a service that lists one, opened by the artist's id there. */
    override suspend fun artist(source: String, id: String, name: String): ArtistPage? = withContext(c.scopes.io) {
        try {
            val ref = Catalog.Ref()
            ref.artist = id
            ref.artistName = name
            page(Catalog.artist(c.app, source, ref))
        } catch (e: Exception) {
            Log.w("Sonora", "artist page " + why(e))
            null
        }
    }

    /** The page of the artist who made [track], as the song's service lists it. Null when the service names no
     *  artist for the song, or could not be asked. */
    override suspend fun artistOf(track: Track): ArtistPage? = withContext(c.scopes.io) {
        try {
            val ref = Catalog.about(c.app, track)
            if (ref.artist.isEmpty()) null else page(Catalog.artist(c.app, track.source, ref))
        } catch (e: Exception) {
            Log.w("Sonora", "artist of " + why(e))
            null
        }
    }

    /** The whole album [track] is on, as a card that opens the way a playlist does. Null when the service names
     *  no album for the song, or could not be asked: the library's part of the album is shown then. */
    override suspend fun albumOf(track: Track): Playlist? = withContext(c.scopes.io) {
        val ref = try {
            Catalog.about(c.app, track)
        } catch (e: Exception) {
            Log.w("Sonora", "album of " + why(e))
            return@withContext null
        }
        if (ref.album.isEmpty()) return@withContext null
        try {
            playlistOf(
                Catalog.card(
                    track.source, ref.album, if (ref.albumTitle.isEmpty()) track.album else ref.albumTitle,
                    firstArtist(track), ref.albumArt,
                ),
            )
        } catch (unbuilt: Exception) {
            null
        }
    }

    /** Deezer's own mark for music made by AI: asked once for the Deezer songs of a list, then shown on their
     *  rows. At most [MOST] songs are asked about at a time; the rest when the list is next shown. */
    override fun askAiMarks(tracks: List<Track>) {
        val ask = ArrayList<String>()
        synchronized(asked) {
            for (track in tracks) {
                if (track.source == Sources.DEEZER && asked.add(track.id)) {
                    ask.add(track.id)
                    if (ask.size >= MOST) break
                }
            }
        }
        if (ask.isEmpty()) return
        if (!MediaServer.ready(c.app, Sources.DEEZER)) {
            forget(ask)
            return
        }
        c.scopes.app.launch {
            try {
                val found: Set<String> = withContext(c.scopes.io) { WebMusic.deezerMadeByAi(c.app, ask) }
                if (found.isNotEmpty()) marked.update { it + found }
            } catch (stopped: CancellationException) {
                throw stopped
            } catch (e: Exception) {
                Log.w("Sonora", "deezer ai marks " + why(e))
                // Asked again the next time a list with them is shown.
                forget(ask)
            }
        }
    }

    private fun forget(ids: List<String>) {
        synchronized(asked) { asked.removeAll(ids.toSet()) }
    }

    private fun page(got: Catalog.Page): ArtistPage =
        ArtistPage(got.name, got.artwork, ArrayList(got.songs), cards(got.albums))

    /** An artist's albums, each a card like a playlist's. An entry that is no card is passed over. */
    private fun cards(albums: JSONArray?): List<Playlist> {
        if (albums == null) return emptyList()
        val out = ArrayList<Playlist>(albums.length())
        for (at in 0 until albums.length()) albums.optJSONObject(at)?.let { out.add(playlistOf(it)) }
        return out
    }

    private companion object {
        const val MOST = 400
    }
}
