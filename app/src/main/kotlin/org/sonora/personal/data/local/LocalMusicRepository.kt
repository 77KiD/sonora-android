package org.sonora.personal.data.local

import android.app.Activity
import android.app.RecoverableSecurityException
import android.content.Intent
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import androidx.activity.result.ActivityResult
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import org.sonora.personal.Library
import org.sonora.personal.LocalMusic
import org.sonora.personal.Playlists
import org.sonora.personal.R
import org.sonora.personal.Track
import org.sonora.personal.data.Container
import org.sonora.personal.data.Playlist
import org.sonora.personal.data.core.card
import org.sonora.personal.data.core.engine

/** What a system chooser gave back. */
sealed interface Picked {
    /** No activity could take the chooser's intent. */
    data object NotOpened : Picked
    /** The listener came back without a choice, or the answer named nothing. */
    data object Cancelled : Picked
    /** What was picked, and the grant flags the chooser's answer carried. */
    data class Chosen(val uris: List<Uri>, val flags: Int) : Picked
}

/** The changes asked for in the tag editor: null = left as it was. Only the title cannot be emptied. */
data class TagChanges(val title: String?, val artist: String?, val album: String?) {
    val empty: Boolean get() = title == null && artist == null && album == null

    /** The map LocalMusic.retag reads, in the order the old editor filled it. */
    fun toMap(): Map<String, String> {
        val changes = LinkedHashMap<String, String>()
        if (title != null) changes["title"] = title
        if (artist != null) changes["artist"] = artist
        if (album != null) changes["album"] = album
        return changes
    }
}

/** How writing the tags into the file ended. */
sealed interface TagWrite {
    /** filed = the file says the new tags now; false = they are kept in the app only. */
    data class Written(val filed: Boolean) : TagWrite
    /** The file could not be replaced and may be damaged; the complete new file was kept in [folder]. */
    data class Broken(val folder: String) : TagWrite
}

/** How an M3U import ended. */
sealed interface M3uImport {
    data object Failed : M3uImport
    /** The file named no song of the local library. */
    data object NoneFound : M3uImport
    /** A local playlist of [taken] songs was made; the file named [named]. */
    data class Made(val taken: Int, val named: Int) : M3uImport
}

/** How deleting a song's file ended. */
enum class FileDeletion { Deleted, Kept, Failed }

/** The phone's own music files: importing them, the folder walk, M3U files, duplicates, their tags and deleting
 *  them (main-5 §1.10). Every change of the library ends with LibraryRepository.invalidate(). */
interface LocalMusicRepository {
    /** library.read(): the phone's own songs, as stored. */
    suspend fun localSongs(): List<Track>
    /** importMusic: the system's document chooser for audio files, several at a time. */
    suspend fun pickFiles(): Picked
    /** importFolder: the system's folder chooser. */
    suspend fun pickFolder(): Picked
    /** importM3u: the document chooser for any file. */
    suspend fun pickM3u(): Picked
    /** exportM3u: the chooser for the file to write, named after the playlist. */
    suspend fun pickM3uTarget(playlist: Playlist): Picked
    /** keepAccess: keeps the access the chooser gave, to write as well where it was given. */
    fun keepAccess(uri: Uri, given: Int): Boolean
    /** library.document per file (a file that cannot be read is skipped), then library.add. How many were added. */
    suspend fun importDocuments(uris: List<Uri>): Int
    /** gatherFolder under the tree, then importDocuments. How many were added. */
    suspend fun importFolder(tree: Uri): Int
    /** The playlist's songs that are still in the library, written to [to] as an M3U. Null = failed. */
    suspend fun exportM3u(playlist: Playlist, to: Uri): Int?
    /** Reads an M3U file and makes a local playlist of the library's songs it names. */
    suspend fun importM3u(from: Uri): M3uImport
    /** LocalMusic.duplicates of the local songs, each set together. */
    suspend fun duplicates(): List<Track>
    /** removeLocal: every song of the phone's own leaves the library; the files stay. */
    suspend fun clearLocal()
    /** Whether Android itself guards the song's file and asks the listener before it is written or deleted:
     *  a scanned file (MediaStore) from Android 11. */
    fun systemAsks(track: Track): Boolean
    /** LocalMusic.kind: "mp3", "flac", or "" when the file's tags cannot be written. */
    suspend fun fileKind(track: Track): String
    /** The system's write consent for a scanned file. Null = the request could not be made or its screen could not
     *  be shown; else whether the listener allowed it. */
    suspend fun askToWrite(track: Track): Boolean?
    /** LocalMusic.retag: writes the changed tags into the file. */
    suspend fun writeTags(track: Track, changes: TagChanges): TagWrite
    /** deleteFile's file work: the system's consent where it asks, then the file goes and so does its song. */
    suspend fun deleteFile(track: Track): FileDeletion
}

internal class EngineLocalMusicRepository(private val c: Container) : LocalMusicRepository {
    private val library: Library by lazy { c.engine.library }

    override suspend fun localSongs(): List<Track> = withContext(c.scopes.io) { library.read() }

    override suspend fun pickFiles(): Picked {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).setType("audio/*").addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true).addFlags(GRANTS)
        val result = c.platform.forResult(intent) ?: return Picked.NotOpened
        val data = result.data
        if (result.resultCode != Activity.RESULT_OK || data == null) return Picked.Cancelled
        val uris = ArrayList<Uri>()
        val clip = data.clipData
        if (clip != null) {
            for (at in 0 until clip.itemCount) uris.add(clip.getItemAt(at).uri)
        } else {
            data.data?.let(uris::add)
        }
        return Picked.Chosen(uris, data.flags)
    }

    override suspend fun pickFolder(): Picked =
        single(c.platform.forResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(GRANTS)))

    override suspend fun pickM3u(): Picked =
        single(c.platform.forResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")))

    override suspend fun pickM3uTarget(playlist: Playlist): Picked {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("audio/x-mpegurl").putExtra(Intent.EXTRA_TITLE, playlist.card().optString("title") + ".m3u8")
        return single(c.platform.forResult(intent))
    }

    /** An answer that names one document: ignored unless it is RESULT_OK and carries one. */
    private fun single(result: ActivityResult?): Picked {
        if (result == null) return Picked.NotOpened
        val uri = result.data?.data
        if (result.resultCode != Activity.RESULT_OK || uri == null) return Picked.Cancelled
        return Picked.Chosen(listOf(uri), result.data?.flags ?: 0)
    }

    override fun keepAccess(uri: Uri, given: Int): Boolean {
        val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
        val write = Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val resolver = c.app.contentResolver
        // Writing is what deleting the file later needs; a chooser that gave only reading still gives that.
        if (given and write != 0) {
            try {
                resolver.takePersistableUriPermission(uri, read or write)
                return true
            } catch (readOnly: SecurityException) {
            }
        }
        return try {
            resolver.takePersistableUriPermission(uri, read)
            true
        } catch (refused: SecurityException) {
            false
        }
    }

    // The library is told inside the lasting work: once the engine has stored the change, the shared library
    // must read it again even when the window that asked is gone, or the next one shows the old list.
    override suspend fun importDocuments(uris: List<Uri>): Int = lasting {
        val added = withContext(c.scopes.io) { addDocuments(uris) }
        c.library.invalidate()
        added
    }

    override suspend fun importFolder(tree: Uri): Int = lasting {
        val added = withContext(c.scopes.io) {
            val files = ArrayList<Uri>()
            try {
                gatherFolder(tree, DocumentsContract.getTreeDocumentId(tree), 0, files)
            } catch (ignored: Exception) {
            }
            addDocuments(files)
        }
        c.library.invalidate()
        added
    }

    /** library.document per file, skipping the ones that cannot be read, then one library.add for all. */
    private fun addDocuments(uris: List<Uri>): Int {
        val added = ArrayList<Track>()
        for (uri in uris) {
            try {
                added.add(library.document(uri))
            } catch (ignored: Exception) {
            }
        }
        library.add(added)
        return added.size
    }

    /** The songs under a picked folder, at most a few thousand and a few folders deep: the files of a folder
     *  before its sub-folders, levels 0 to 8, 5000 files in all. A folder that cannot be read is skipped. */
    private fun gatherFolder(tree: Uri, folder: String, depth: Int, into: MutableList<Uri>) {
        if (depth > MAX_DEPTH || into.size >= MAX_FILES) return
        val inside = ArrayList<String>()
        try {
            c.app.contentResolver.query(
                DocumentsContract.buildChildDocumentsUriUsingTree(tree, folder),
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                ),
                null, null, null,
            )?.use { cursor ->
                while (cursor.moveToNext() && into.size < MAX_FILES) {
                    val id: String? = cursor.getString(0)
                    val mime: String? = cursor.getString(1)
                    val name: String? = cursor.getString(2)
                    if (id == null) continue
                    if (DocumentsContract.Document.MIME_TYPE_DIR == mime) {
                        inside.add(id)
                        continue
                    }
                    val dot = name?.lastIndexOf('.') ?: -1
                    val ending = if (dot < 0 || name == null) "" else name.substring(dot + 1).lowercase(Locale.ROOT)
                    if ((mime != null && mime.startsWith("audio/")) || ending in AUDIO_ENDINGS) {
                        into.add(DocumentsContract.buildDocumentUriUsingTree(tree, id))
                    }
                }
            }
        } catch (unreadable: Exception) {
        }
        for (id in inside) gatherFolder(tree, id, depth + 1, into)
    }

    override suspend fun exportM3u(playlist: Playlist, to: Uri): Int? = lasting {
        withContext(c.scopes.io) {
            try {
                val tracks = localList(playlist)
                val out = c.app.contentResolver.openOutputStream(to, "wt") ?: throw IOException("unwritable")
                out.use { it.write(LocalMusic.m3u(c.app, tracks).toByteArray(StandardCharsets.UTF_8)) }
                tracks.size
            } catch (e: Exception) {
                Log.w("Sonora", "m3u export " + e.javaClass.simpleName)
                null
            }
        }
    }

    /** localList: the songs of one of the phone's own playlists that are still in the library, as the library
     *  now names them. */
    private fun localList(playlist: Playlist): List<Track> {
        val now = HashMap<String, Track>()
        for (t in library.read()) now[t.id] = t
        return Playlists.local(c.app, playlist.card().optString("id")).mapNotNull { now[it.id] }
    }

    override suspend fun importM3u(from: Uri): M3uImport = lasting {
        val outcome = withContext(c.scopes.io) {
            val counted = IntArray(1)
            try {
                val resolver = c.app.contentResolver
                var name = ""
                resolver.query(from, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst() && !cursor.isNull(0)) name = cursor.getString(0)
                }
                val dot = name.lastIndexOf('.')
                if (dot > 0) name = name.substring(0, dot)
                if (name.trim { it <= ' ' }.isEmpty()) name = c.strings.string(R.string.playlist_label)
                val bytes = ByteArrayOutputStream()
                val input = resolver.openInputStream(from) ?: throw IOException("unreadable")
                input.use {
                    val buffer = ByteArray(1 shl 14)
                    while (true) {
                        val n = it.read(buffer)
                        if (n == -1) break
                        bytes.write(buffer, 0, n)
                        if (bytes.size() > M3U_LONGEST) throw IOException("too_long")
                    }
                }
                val found = LocalMusic.fromM3u(c.app, LocalMusic.decode(bytes.toByteArray()), library.read(), counted)
                if (found.isNotEmpty()) Playlists.createLocal(c.app, name.trim { it <= ' ' }, found)
                if (found.isEmpty()) M3uImport.NoneFound else M3uImport.Made(found.size, counted[0])
            } catch (e: Exception) {
                Log.w("Sonora", "m3u import " + e.javaClass.simpleName)
                M3uImport.Failed
            }
        }
        // The new playlist is read in with the others (loadPlaylists), also when the window has gone meanwhile.
        if (outcome is M3uImport.Made) c.playlists.reload()
        outcome
    }

    override suspend fun duplicates(): List<Track> =
        withContext(c.scopes.io) { LocalMusic.duplicates(library.read()) }

    override suspend fun clearLocal() = lasting {
        withContext(c.scopes.io) { library.save(ArrayList()) }
        c.library.invalidate()
    }

    override fun systemAsks(track: Track): Boolean =
        MEDIA == Uri.parse(track.id).authority && Build.VERSION.SDK_INT >= 30

    override suspend fun fileKind(track: Track): String = withContext(c.scopes.io) { LocalMusic.kind(c.app, track) }

    override suspend fun askToWrite(track: Track): Boolean? {
        if (Build.VERSION.SDK_INT < 30) return null
        val sender: IntentSender = try {
            MediaStore.createWriteRequest(c.app.contentResolver, listOf(Uri.parse(track.id))).intentSender
        } catch (refused: Exception) {
            return null
        }
        return c.platform.consentAnswer(sender)
    }

    override suspend fun writeTags(track: Track, changes: TagChanges): TagWrite = lasting {
        withContext(c.scopes.io) {
            try {
                TagWrite.Written(LocalMusic.retag(c.app, track, changes.toMap()))
            } catch (e: Exception) {
                val problem = e.message.toString()
                Log.w("Sonora", "tags " + e.javaClass.simpleName + " " + problem)
                // The file may be cut short: the whole new one was kept, and the listener is told where.
                if (problem == "copy") TagWrite.Broken(LocalMusic.recovered(c.app)) else TagWrite.Written(false)
            }
        }
    }

    override suspend fun deleteFile(track: Track): FileDeletion = lasting {
        val uri = Uri.parse(track.id)
        val resolver = c.app.contentResolver
        try {
            if (MEDIA == uri.authority) {
                if (Build.VERSION.SDK_INT >= 30) {
                    val sender = MediaStore.createDeleteRequest(resolver, listOf(uri)).intentSender
                    // From Android 11 the system has deleted the file by now, when the listener allowed it.
                    refusal(c.platform.consentAnswer(sender))?.let { return@lasting it }
                    deleted(track)
                    return@lasting FileDeletion.Deleted
                }
                var held: SecurityException? = null
                try {
                    if (withContext(c.scopes.io) { resolver.delete(uri, null, null) } > 0) {
                        deleted(track)
                        return@lasting FileDeletion.Deleted
                    }
                } catch (e: SecurityException) {
                    held = e
                }
                if (Build.VERSION.SDK_INT >= 29 && held is RecoverableSecurityException) {
                    val answer = c.platform.consentAnswer(held.userAction.actionIntent.intentSender)
                    refusal(answer)?.let { return@lasting it }
                    // On Android 10 the consent only allowed the delete: it is tried again now.
                    try {
                        if (withContext(c.scopes.io) { resolver.delete(uri, null, null) } > 0) {
                            deleted(track)
                            return@lasting FileDeletion.Deleted
                        }
                    } catch (ignored: Exception) {
                    }
                    return@lasting FileDeletion.Failed
                }
            } else if (withContext(c.scopes.io) { DocumentsContract.deleteDocument(resolver, uri) }) {
                deleted(track)
                return@lasting FileDeletion.Deleted
            }
        } catch (e: Exception) {
            Log.w("Sonora", "cannot delete a file: " + e.javaClass.simpleName)
        }
        FileDeletion.Failed
    }

    /** What a consent answer that does not allow the delete ends in: a screen that could not be shown fails, as
     *  the old catch around startIntentSenderForResult toasted; a refusal keeps the file and says nothing. Null =
     *  allowed. */
    private fun refusal(allowed: Boolean?): FileDeletion? = when (allowed) {
        null -> FileDeletion.Failed
        false -> FileDeletion.Kept
        true -> null
    }

    /** deleted: the song whose file went leaves the library. An open detail page keeps its row, as before. */
    private suspend fun deleted(track: Track) {
        withContext(c.scopes.io) {
            // Read and written in one go, so a song added meanwhile is not written away.
            synchronized(library) {
                val all = library.read()
                all.removeIf { it.id == track.id }
                library.save(all)
            }
        }
        c.library.invalidate()
    }

    /** Runs [work] on the application's scope: a file change, once begun, ends even when its caller is gone. */
    private suspend fun <T> lasting(work: suspend () -> T): T = c.scopes.app.async { work() }.await()

    private companion object {
        const val GRANTS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
        const val MEDIA = "media"
        const val MAX_DEPTH = 8
        const val MAX_FILES = 5000
        const val M3U_LONGEST = 4 shl 20
        /** The file endings the folder import takes besides any audio/ type. */
        val AUDIO_ENDINGS = setOf(
            "mp3", "m4a", "aac", "flac", "ogg", "oga", "opus", "wav", "wma", "aiff", "aif", "mka", "3gp", "amr",
            "mid", "midi",
        )
    }
}

/** The local-music package's own repository, one per process. */
val Container.localMusic: LocalMusicRepository
    get() = single(LocalMusicRepository::class) { EngineLocalMusicRepository(it) }
