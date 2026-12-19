package org.sonora.personal.state.local

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.sonora.personal.R
import org.sonora.personal.Track
import org.sonora.personal.data.Container
import org.sonora.personal.data.DetailRequest
import org.sonora.personal.data.PermissionAnswer
import org.sonora.personal.data.Playlist
import org.sonora.personal.data.Prefs
import org.sonora.personal.data.Sources
import org.sonora.personal.data.local.FileDeletion
import org.sonora.personal.data.local.M3uImport
import org.sonora.personal.data.local.Picked
import org.sonora.personal.data.local.TagChanges
import org.sonora.personal.data.local.TagWrite
import org.sonora.personal.data.local.localMusic
import org.sonora.personal.data.text
import org.sonora.personal.state.AppActions
import org.sonora.personal.state.AppNavigator
import org.sonora.personal.state.Destination

/** A dialog that comes up after the work of a closed dialog or by itself, drawn by the feature's background. */
@Immutable
sealed interface LocalDialog {
    /** askLocalMusic: the first-run question whether to look for the phone's music. */
    data object Ask : LocalDialog
    /** The audio permission was refused for good: only the phone's settings can allow it now (main-5 §1.11). */
    data object PermissionNeeded : LocalDialog
    /** LocalMusic.retag failed with "copy": the file may be damaged, the complete new one is in [folder]. */
    data class TagsBroken(val folder: String) : LocalDialog
}

/** One dialog on screen; [id] tells two of the same kind apart. */
@Immutable
data class ShownDialog(val id: Long, val dialog: LocalDialog)

/**
 * The local-music actions of main-5 §1.10, §1.11 and main-3 §1.12: scanning with its permission question,
 * importing files, folders and M3U files, exporting a playlist, duplicates, clearing the list, the Remove dialog's
 * two ends, the tag editor's writing and the first-run question.
 *
 * It lives in the activity's store (appViewModel), as the old activity fields `deleting`, `retagging` and
 * `exporting` did: the work goes on after the dialog that started it has closed, while a system screen answers,
 * and what it says at the end (a toast, a dialog) is said as long as the window lives.
 */
class LocalMusicViewModel(private val c: Container) : ViewModel() {
    private val music get() = c.localMusic

    private val shown = MutableStateFlow<List<ShownDialog>>(emptyList())
    /** The dialogs the feature's background shows, the oldest first. */
    val dialogs: StateFlow<List<ShownDialog>> = shown.asStateFlow()
    /** The last dialog's number. Read and written on the main thread only. */
    private var lastId = 0L
    private var asking = false

    private fun show(dialog: LocalDialog) {
        val next = ShownDialog(++lastId, dialog)
        shown.update { it + next }
    }

    fun close(dialog: ShownDialog) {
        shown.update { list -> list.filterNot { it.id == dialog.id } }
    }

    /** askLocalMusic: asked at most once ever. The first time the window is in front it is marked as asked at
     *  once; with no songs of the phone's own the question comes 700 ms later, if the window is still in front. */
    fun askOnce() {
        if (asking) return
        asking = true
        viewModelScope.launch {
            c.lifecycle.foreground.first { it }
            if (c.settings.get(Prefs.LocalAsked)) return@launch
            c.settings.set(Prefs.LocalAsked, true)
            if (music.localSongs().isNotEmpty()) return@launch
            delay(ASK_DELAY_MS)
            if (!c.lifecycle.foreground.value) return@launch
            show(LocalDialog.Ask)
        }
    }

    /** Whether there are songs of the phone's own: the chooser offers more with some. */
    suspend fun hasLocalSongs(): Boolean = music.localSongs().isNotEmpty()

    /** scan(): with the audio permission the scan itself (AppActions.scanPhone); else the question, and after a
     *  refusal the dialog that leads to the phone's settings or the toast. */
    fun scan(actions: AppActions) {
        val permission = audioPermission()
        if (c.platform.granted(permission)) {
            actions.scanPhone()
            return
        }
        viewModelScope.launch {
            when (c.platform.request(permission)) {
                PermissionAnswer.Granted -> actions.scanPhone()
                // Refused for good, Android no longer shows its question: only the phone's settings can allow it now.
                PermissionAnswer.Refused ->
                    if (!c.platform.rationale(permission)) show(LocalDialog.PermissionNeeded)
                    else c.messages.toast(text(R.string.permission_denied))
                // The question was broken off: the answer named no permission.
                PermissionAnswer.Cancelled -> c.messages.toast(text(R.string.permission_denied))
                // No answer ever came back, and nothing was said.
                PermissionAnswer.Unanswered -> Unit
            }
        }
    }

    /** The positive key of the permission dialog: the app's page in the phone's settings. */
    fun openAppSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", c.app.packageName, null))
        if (!c.platform.start(intent)) c.messages.toast(text(R.string.permission_denied))
    }

    /** importMusic and its answer: every picked file whose access can be kept is read into the library. */
    fun importFiles(actions: AppActions) {
        viewModelScope.launch {
            val picked = music.pickFiles()
            if (picked == Picked.NotOpened) c.messages.toast(text(R.string.import_failed))
            if (picked !is Picked.Chosen) return@launch
            val permitted = ArrayList<Uri>()
            for (uri in picked.uris) {
                if (music.keepAccess(uri, picked.flags)) permitted.add(uri) else c.messages.toast(text(R.string.import_failed))
            }
            val added = music.importDocuments(permitted)
            // Every import ends on the Songs page with the filter back to all, also when nothing came in.
            actions.afterImport()
            c.messages.toast(if (added == 0) text(R.string.import_failed) else text(R.string.imported, added), long = false)
        }
    }

    /** importFolder and its answer: every song in the folder and the folders inside it. */
    fun importFolder(actions: AppActions) {
        viewModelScope.launch {
            val picked = music.pickFolder()
            if (picked == Picked.NotOpened) c.messages.toast(text(R.string.import_failed))
            if (picked !is Picked.Chosen) return@launch
            val tree = picked.uris.first()
            if (!music.keepAccess(tree, picked.flags)) {
                c.messages.toast(text(R.string.import_failed))
                return@launch
            }
            c.messages.notice(text(R.string.loading))
            val added = music.importFolder(tree)
            actions.afterImport()
            c.messages.toast(
                if (added == 0) text(R.string.import_folder_empty) else text(R.string.imported, added),
                long = false,
            )
        }
    }

    /** importM3u and its answer: a local playlist of the songs the file names, then the Playlists page. */
    fun importM3u(navigator: AppNavigator) {
        viewModelScope.launch {
            val picked = music.pickM3u()
            if (picked == Picked.NotOpened) c.messages.toast(text(R.string.m3u_failed))
            if (picked !is Picked.Chosen) return@launch
            when (val made = music.importM3u(picked.uris.first())) {
                M3uImport.Failed -> c.messages.toast(text(R.string.m3u_failed))
                M3uImport.NoneFound -> c.messages.toast(text(R.string.m3u_none))
                is M3uImport.Made -> {
                    c.messages.toast(text(R.string.m3u_imported, made.taken, made.named))
                    navigator.open(Destination.Playlists)
                }
            }
        }
    }

    /** exportM3u and its answer: the playlist's songs written to the file the listener named. */
    fun exportM3u(playlist: Playlist) {
        viewModelScope.launch {
            val picked = music.pickM3uTarget(playlist)
            if (picked == Picked.NotOpened) c.messages.toast(text(R.string.m3u_failed))
            if (picked !is Picked.Chosen) return@launch
            val written = music.exportM3u(playlist, picked.uris.first())
            c.messages.toast(
                if (written == null) text(R.string.m3u_failed) else text(R.string.m3u_exported, written),
                long = false,
            )
        }
    }

    /** duplicates: the phone's songs that are in the library more than once, each set together, on a detail page
     *  titled [title] whose kind and meta line say [localName]. */
    fun duplicates(navigator: AppNavigator, localName: String, title: String) {
        viewModelScope.launch {
            val twice = music.duplicates()
            if (twice.isEmpty()) {
                c.messages.toast(text(R.string.duplicates_none))
                return@launch
            }
            navigator.open(Destination.Detail(DetailRequest.Songs(text(R.string.local), title, localName, null, "", twice)))
        }
    }

    /** removeLocal, confirmed: the phone's songs leave the library, the files stay. */
    fun clearLocal() {
        val now = c.playback.state.value.phoneTrack
        if (now != null && now.source == Sources.LOCAL) c.playback.stop()
        viewModelScope.launch {
            music.clearLocal()
            if (c.library.filter.value == Sources.LOCAL) c.library.setFilter(Sources.ALL)
            c.messages.toast(text(R.string.local_removed))
        }
    }

    /** The Remove dialog's "Remove": the song leaves the library and an open detail page; the file stays. */
    fun removeOnly(track: Track) {
        viewModelScope.launch { c.library.removeLocal(track) }
    }

    /** Whether Android itself asks before the song's file is deleted, so that the dialog asks no second time. */
    fun systemAsks(track: Track): Boolean = music.systemAsks(track)

    /** deleteFile: the song stops first if the phone plays it, then its file and its entry go. */
    fun deleteFile(track: Track) {
        val now = c.playback.state.value.phoneTrack
        if (now != null && now.key() == track.key()) c.playback.stop()
        viewModelScope.launch {
            when (music.deleteFile(track)) {
                FileDeletion.Deleted -> c.messages.toast(text(R.string.file_deleted))
                FileDeletion.Failed -> c.messages.toast(text(R.string.delete_file_failed))
                // The listener said no to the system's question: nothing changes and nothing is said.
                FileDeletion.Kept -> Unit
            }
        }
    }

    /** The tag editor's first check: a song that plays or is lined up next is not edited. */
    fun holding(track: Track): Boolean = c.playback.holding(track)

    /** The toast of a refused tag editor. */
    fun tagsRefused() {
        c.messages.toast(text(R.string.tags_playing))
    }

    /** The tag editor's Save with the texts as typed: what changed is written into the file where it can be. */
    fun saveTags(track: Track, title: String, artist: String, album: String) {
        val t = title.trim { it <= ' ' }
        val a = artist.trim { it <= ' ' }
        val b = album.trim { it <= ' ' }
        // The title cannot be emptied; artist and album can.
        val changes = TagChanges(
            title = if (t.isNotEmpty() && t != track.title) t else null,
            artist = if (a != track.artist) a else null,
            album = if (b != track.album) b else null,
        )
        if (changes.empty) return
        viewModelScope.launch {
            // A scanned file is the system's to guard: from Android 11 it asks the listener before Sonora may write it.
            if (!music.systemAsks(track)) {
                writeTags(track, changes)
                return@launch
            }
            if (music.fileKind(track).isEmpty()) {
                applyTags(track, changes, false)
                return@launch
            }
            when (music.askToWrite(track)) {
                null -> applyTags(track, changes, false)
                true -> writeTags(track, changes)
                // Refused: nothing is changed at all.
                false -> Unit
            }
        }
    }

    private suspend fun writeTags(track: Track, changes: TagChanges) {
        if (c.playback.holding(track)) {
            c.messages.toast(text(R.string.tags_playing))
            return
        }
        when (val written = music.writeTags(track, changes)) {
            // The library is not changed: the listener is told where the complete new file is.
            is TagWrite.Broken -> show(LocalDialog.TagsBroken(written.folder))
            is TagWrite.Written -> applyTags(track, changes, written.filed)
        }
    }

    /** applyTags: the library takes the new tags (an open detail page follows through LibraryEdit.Retagged). */
    private suspend fun applyTags(track: Track, changes: TagChanges, filed: Boolean) {
        c.library.retag(
            track,
            changes.title ?: track.title,
            changes.artist ?: track.artist,
            changes.album ?: track.album,
            filed,
        )
        c.messages.toast(text(if (filed) R.string.tags_saved else R.string.tags_saved_app))
    }

    private fun audioPermission(): String =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
        else Manifest.permission.READ_EXTERNAL_STORAGE

    private companion object {
        /** The first-run question waits this long after the window came to the front. */
        const val ASK_DELAY_MS = 700L
    }
}
