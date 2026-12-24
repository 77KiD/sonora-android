package org.sonora.personal.data.library

import android.content.SharedPreferences
import android.util.Log
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.sonora.personal.MediaServer
import org.sonora.personal.Playlists
import org.sonora.personal.R
import org.sonora.personal.SpotifyLibrary
import org.sonora.personal.Track
import org.sonora.personal.data.Container
import org.sonora.personal.data.Outcome
import org.sonora.personal.data.Playlist
import org.sonora.personal.data.PlaylistsRepository
import org.sonora.personal.data.Sources
import org.sonora.personal.data.UiAware
import org.sonora.personal.data.core.card
import org.sonora.personal.data.core.engine
import org.sonora.personal.data.core.playlistOf
import org.sonora.personal.data.core.why
import org.sonora.personal.data.text

/** The playlists every service's library was last read with, their songs, and the changes a service lets its
 *  own apps make to them (the old `playlists`, `loadPlaylists`, `localList`, the loading half of `loadPlaylist`
 *  and the work of `playlistJob`). */
internal class EnginePlaylistsRepository(private val c: Container) : PlaylistsRepository, UiAware {
    // Read when somebody first asks, where it is asked: the page that asks draws them at once.
    private val kept by lazy { MutableStateFlow(read()) }
    private val changed = MutableSharedFlow<Playlist>(
        replay = 0, extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    override val all: StateFlow<List<Playlist>> get() = kept

    override val edited: SharedFlow<Playlist> = changed.asSharedFlow()

    /** The window is being made: the stores are opened behind it, so the first page finds them open. */
    override fun uiCreated() {
        c.scopes.app.launch(c.scopes.io) {
            for (provider in Sources.PROVIDERS) store(provider).contains("playlists")
        }
    }

    override fun reload() {
        kept.value = read()
    }

    override fun of(source: String): List<Playlist> = Playlists.of(c.app, source).map(::playlistOf)

    override fun editable(source: String): Boolean = Playlists.editable(c.app, source)

    override suspend fun tracks(playlist: Playlist): Outcome<List<Track>> = withContext(c.scopes.io) {
        try {
            val card = playlist.card()
            val source = card.optString("source")
            val songs: List<Track> = when {
                source == Sources.LOCAL -> localList(card)
                MediaServer.`is`(source) -> MediaServer.playlist(c.app, source, card.getString("id"))
                source == Sources.SPOTIFY -> SpotifyLibrary.playlist(c.app, card.getString("id"))
                // Anything else is read as a playlist of YouTube Music.
                else -> c.engine.youtube.playlist(card.getString("id"))
            }
            Outcome.Done(songs)
        } catch (failed: Exception) {
            // Whatever went wrong, a card without an id included, is said the same way.
            Outcome.Failed(text(R.string.network_error))
        }
    }

    override suspend fun create(source: String, name: String, first: Track): Outcome<Unit> =
        change(null) { Playlists.create(c.app, source, name, first) }

    override suspend fun add(playlist: Playlist, track: Track): Outcome<Unit> =
        change(null) { Playlists.add(c.app, playlist.card(), track) }

    override suspend fun remove(playlist: Playlist, track: Track): Outcome<Unit> =
        change(playlist) { Playlists.remove(c.app, playlist.card(), track) }

    override suspend fun rename(playlist: Playlist, name: String): Outcome<Unit> =
        change(null) { Playlists.rename(c.app, playlist.card(), name) }

    override suspend fun delete(playlist: Playlist): Outcome<Unit> =
        change(null) { Playlists.delete(c.app, playlist.card()) }

    /** Makes a change to a playlist off the main thread and reads the playlists again, whether it took or not.
     *  It runs to its end even when the screen that asked for it is gone. [songsOf] is the playlist a song is
     *  removed from, told to whoever shows its songs once the change took; an added song reloads no open page,
     *  as the old addToPlaylist's job had no after. */
    private suspend fun change(songsOf: Playlist?, job: () -> Unit): Outcome<Unit> = c.scopes.app.async {
        val failed: Exception? = withContext(c.scopes.io) {
            try {
                job()
                null
            } catch (e: Exception) {
                Log.w("Sonora", "playlist change " + why(e))
                e
            }
        }
        reload()
        when {
            failed == null -> {
                if (songsOf != null) changed.tryEmit(songsOf)
                Outcome.Done(Unit)
            }
            // A playlist someone else made is refused by its service, which is then what is said.
            failed.message == "rejected" -> Outcome.Failed(text(R.string.playlist_refused))
            else -> Outcome.Failed(text(R.string.playlist_failed))
        }
    }.await()

    /** Every service's playlists as last kept, service after service. A list that cannot be read ends that
     *  service's part where it broke. */
    private fun read(): List<Playlist> {
        val out = ArrayList<Playlist>()
        for (provider in Sources.PROVIDERS) {
            try {
                val lists = JSONArray(store(provider).getString("playlists", "[]") ?: "[]")
                for (at in 0 until lists.length()) out.add(playlistOf(lists.getJSONObject(at)))
            } catch (ignored: Exception) {
            }
        }
        return out
    }

    private fun store(provider: String): SharedPreferences = c.app.getSharedPreferences(provider + "_library", 0)

    /** The songs of one of the phone's own playlists that are still in the library, as the library now names them. */
    private fun localList(card: JSONObject): List<Track> {
        val now = HashMap<String, Track>()
        for (track in c.engine.library.read()) now[track.id] = track
        val tracks = ArrayList<Track>()
        for (track in Playlists.local(c.app, card.optString("id"))) now[track.id]?.let(tracks::add)
        return tracks
    }
}
