package org.sonora.personal.state.songmenu

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.sonora.personal.R
import org.sonora.personal.Track
import org.sonora.personal.data.Container
import org.sonora.personal.data.Playlist
import org.sonora.personal.data.Sources
import org.sonora.personal.data.firstArtist
import org.sonora.personal.data.songmenu.Comment
import org.sonora.personal.data.songmenu.songMenu
import org.sonora.personal.state.AppActions
import org.sonora.personal.state.AppNavigator
import org.sonora.personal.state.Overlay

/** An item of the song menu, with its label (main-2 §1.7, the table's rows in their order). */
enum class MenuItem(@StringRes val label: Int) {
    Favorite(R.string.favorite),
    Unfavorite(R.string.unfavorite),
    Queue(R.string.add_queue),
    AddToPlaylist(R.string.playlist_add),
    RemoveFromPlaylist(R.string.playlist_remove_song),
    Remove(R.string.remove),
    GoAlbum(R.string.go_album),
    GoArtist(R.string.go_artist),
    EditTags(R.string.tags_edit),
    DownloadRemove(R.string.download_remove),
    DownloadCancel(R.string.download_cancel),
    Download(R.string.download),
    PlayOn(R.string.remote_play_on),
    Comments(R.string.comments),
    Cast(R.string.cast_to),
    CastControls(R.string.cast_controls),
    Share(R.string.share),
    RemoveStation(R.string.radio_remove),
    SongInfo(R.string.song_info),
}

/** What the comments dialog shows: the comments read so far, the status line under them (null = hidden) and
 *  whether the "More comments" key shows. */
@Immutable
data class CommentsState(
    val comments: List<Comment> = emptyList(),
    @StringRes val status: Int? = R.string.loading,
    val more: Boolean = false,
)

/**
 * The song menu of one song and the dialogs it opens itself: add to a playlist, the YouTube comments and the song
 * info sheet. It lives as long as the menu's overlay entry, so an answer that comes after the dialog has closed is
 * dropped with it.
 *
 * [list] is the list the menu was opened from; it is handed on unchanged to "Play on" and "Cast to", which send the
 * song with the ones after it.
 */
class SongMenuViewModel(
    private val c: Container,
    val track: Track,
    val playlist: Playlist?,
    val list: List<Track>,
) : ViewModel() {
    private val menu = c.songMenu

    /** The items, decided once when the menu opens, as the old list was. */
    val items: List<MenuItem> = itemsOf()

    private val shownComments = MutableStateFlow(CommentsState())
    val comments: StateFlow<CommentsState> = shownComments.asStateFlow()
    /** The continuation token of the next page of comments; null before the first. */
    private var next: String? = null
    private var reading = false
    private var commentsStarted = false

    private val shownInfo = MutableStateFlow<String?>(null)
    /** The song info sheet; null while it is being made. */
    val info: StateFlow<String?> = shownInfo.asStateFlow()
    private var infoStarted = false

    private fun itemsOf(): List<MenuItem> {
        val items = ArrayList<MenuItem>()
        val source = track.source
        items.add(if (c.library.isFavorite(track)) MenuItem.Unfavorite else MenuItem.Favorite)
        items.add(MenuItem.Queue)
        // Where the song's own service lets a playlist be changed, the song can be put in one or taken out of the one open.
        if (c.playlists.editable(source)) {
            items.add(MenuItem.AddToPlaylist)
            if (playlist != null && playlist.source == source) items.add(MenuItem.RemoveFromPlaylist)
        }
        if (source == Sources.LOCAL) items.add(MenuItem.Remove)
        if (track.album.trim { it <= ' ' }.isNotEmpty() || menu.catalogHas(source)) items.add(MenuItem.GoAlbum)
        if (firstArtist(track).isNotEmpty()) items.add(MenuItem.GoArtist)
        if (source == Sources.LOCAL) items.add(MenuItem.EditTags)
        when {
            c.downloads.has(track) -> items.add(MenuItem.DownloadRemove)
            c.downloads.waiting(track) -> items.add(MenuItem.DownloadCancel)
            c.downloads.can(track) -> items.add(MenuItem.Download)
        }
        if (source == Sources.JELLYFIN && menu.serverReady(Sources.JELLYFIN)) items.add(MenuItem.PlayOn)
        if (source == Sources.YOUTUBE) items.add(MenuItem.Comments)
        if (menu.castable(track)) {
            items.add(MenuItem.Cast)
            if (menu.castConnected()) items.add(MenuItem.CastControls)
        }
        if (menu.shareable(track)) items.add(MenuItem.Share)
        // A station has no song info; it can be taken away only when the listener added it.
        if (source == Sources.RADIO) {
            if (menu.ownStation(track)) items.add(MenuItem.RemoveStation)
        } else {
            items.add(MenuItem.SongInfo)
        }
        return items
    }

    /** What an item does that needs no dialog of this menu. Add to playlist, Comments and Song info are the
     *  menu's own dialogs and do nothing here. */
    fun run(item: MenuItem, actions: AppActions, navigator: AppNavigator) {
        when (item) {
            MenuItem.Favorite, MenuItem.Unfavorite -> actions.toggleFavorite(track)
            MenuItem.Queue -> actions.enqueue(track)
            MenuItem.RemoveFromPlaylist -> {
                // The open detail page reads the playlist again by itself when the change is through.
                val open = playlist ?: return
                actions.playlistJob(R.string.playlist_removed) { remove(open, track) }
            }
            MenuItem.Remove -> navigator.show(Overlay.RemoveLocalSong(track))
            MenuItem.GoAlbum -> actions.goAlbum(track)
            MenuItem.GoArtist -> actions.goArtist(track)
            MenuItem.EditTags -> navigator.show(Overlay.EditTags(track))
            MenuItem.DownloadRemove, MenuItem.DownloadCancel -> c.downloads.remove(track)
            MenuItem.Download -> actions.download(listOf(track))
            MenuItem.PlayOn -> navigator.show(Overlay.PickPlayer(track, list))
            MenuItem.Cast -> navigator.show(Overlay.CastTo(track, list))
            MenuItem.CastControls -> navigator.show(Overlay.CastControls)
            MenuItem.Share -> menu.share(track)
            MenuItem.RemoveStation -> navigator.show(Overlay.RemoveStation(track))
            MenuItem.AddToPlaylist, MenuItem.Comments, MenuItem.SongInfo -> Unit
        }
    }

    /** Playlists.of(source): the song's service's playlists as stored, for "Add to playlist". */
    fun playlists(): List<Playlist> = c.playlists.of(track.source)

    /** "New playlist…": the song is the first one of a new playlist of its service. */
    fun create(name: String, actions: AppActions) {
        actions.playlistJob(R.string.playlist_added) { create(track.source, name, track) }
    }

    fun add(to: Playlist, actions: AppActions) {
        actions.playlistJob(R.string.playlist_added) { add(to, track) }
    }

    /** The first page of comments, read as soon as the dialog opens; once per menu. */
    fun startComments() {
        if (commentsStarted) return
        commentsStarted = true
        moreComments()
    }

    /** load(): the next page (the same one again after a failure). Nothing while a page is being read. */
    fun moreComments() {
        if (reading) return
        reading = true
        val from = next
        shownComments.update { it.copy(status = R.string.loading, more = false) }
        viewModelScope.launch {
            val got = menu.comments(track.id, from)
            reading = false
            if (got == null) {
                shownComments.update { it.copy(status = R.string.network_error, more = true) }
                return@launch
            }
            if (from == null && got.none) {
                shownComments.update { it.copy(status = if (got.closed) R.string.comments_closed else R.string.comments_none) }
                return@launch
            }
            val token = got.continuation
            next = token
            shownComments.update {
                it.copy(comments = it.comments + got.comments, status = null, more = !token.isNullOrEmpty())
            }
        }
    }

    /** The song info sheet, made once per menu as soon as its dialog opens. */
    fun startInfo() {
        if (infoStarted) return
        infoStarted = true
        viewModelScope.launch { shownInfo.value = menu.songInfo(track) }
    }
}
