package org.sonora.personal

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.AssetFileDescriptor
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import java.io.FileNotFoundException
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min

/** Imports document references with persisted access; audio is not copied or deleted. */
class Library(context: Context) {
    private val context: Context = context.applicationContext

    init {
        watch(this.context)
    }

    @Synchronized
    fun read(): MutableList<Track> {
        val kept = keptLocal
        if (kept != null) return ArrayList(kept)
        val tracks = ArrayList<Track>()
        try {
            val a = JSONArray(context.getSharedPreferences("library", 0).getString("tracks", "[]"))
            for (i in 0 until a.length()) tracks.add(Track.from(a.getJSONObject(i)))
        } catch (ignored: Exception) {
        }
        keptLocal = tracks
        return ArrayList(tracks)
    }

    @Synchronized
    fun save(tracks: List<Track>) {
        // A song taken out of the library leaves the recently played list, the favorites and the queue with it.
        val gone = HashSet<String>()
        for (t in read()) gone.add(t.id)
        for (t in tracks) gone.remove(t.id)
        val a = JSONArray()
        for (t in tracks) a.put(t.json())
        forgetLocal()
        context.getSharedPreferences("library", 0).edit().putString("tracks", a.toString()).apply()
        dropGone(gone)
    }

    /**
     * Takes the phone's own songs named by `gone` out of the recently played list, the favorites and the queue, so
     * they are not played again, and says whether the lists held any.
     */
    @Synchronized
    private fun dropGone(gone: MutableSet<String>): Boolean {
        if (gone.isEmpty()) return false
        var changed = false
        val tracks = history("all")
        if (tracks.removeIf { it.source == "local" && gone.contains(it.id) }) {
            val a = JSONArray()
            for (t in tracks) a.put(t.json())
            forgetHistory()
            context.getSharedPreferences("history", 0).edit().putString("all", a.toString()).apply()
            changed = true
        }
        val favorites = context.getSharedPreferences("favorites", 0)
        val edit = favorites.edit()
        var kept = false
        for (id in gone) {
            if (favorites.contains("local:$id")) {
                edit.remove("local:$id")
                kept = true
            }
        }
        if (kept) {
            forgetFavorites()
            edit.apply()
            changed = true
        }
        if (changed) SonoraWidget.refresh(context)
        PlaybackService.forget(gone)
        return changed
    }

    /**
     * Takes out of the recently played list, the favorites and the queue the phone's own songs whose files are no
     * longer there, deleted outside Sonora, and says whether any were. It opens each file, so it is for a background thread.
     */
    fun clearMissing(): Boolean {
        val gone = HashSet<String>()
        val asked = HashSet<String>()
        val held = history("all")
        held.addAll(favorites("local"))
        try {
            held.addAll(PlaybackService.queue())
        } catch (ignored: RuntimeException) {
            // The queue changed while it was read: next time.
        }
        for (t in held) if (t.source == "local" && asked.add(t.id) && missing(t.id)) gone.add(t.id)
        return dropGone(gone)
    }

    /** Whether the file is known to be gone. One that cannot be asked about, for want of a permission, counts as there. */
    private fun missing(id: String): Boolean {
        if (id.startsWith("content://media/") &&
            context.checkSelfPermission(
                if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return try {
            val file: AssetFileDescriptor? = context.contentResolver.openAssetFileDescriptor(Uri.parse(id), "r")
            file.use { false }
        } catch (e: FileNotFoundException) {
            true
        } catch (e: Exception) {
            false
        }
    }

    @Synchronized
    fun add(added: List<Track>) {
        val all = LinkedHashMap<String, Track>()
        for (t in read()) all[t.id] = t
        // A song whose title the listener set, in a file that could not be written, keeps it when the phone is read again.
        val own = context.getSharedPreferences("local_tags", 0)
        for (t in added) {
            var put = t
            val set = own.getString(t.id, null)
            if (set != null) {
                try {
                    val o = Track.from(JSONObject(set))
                    put = Track(t.id, o.title, o.artist, o.album, t.source, t.duration, t.artwork)
                    put.added = t.added
                } catch (ignored: Exception) {
                }
            }
            all[put.id] = put
        }
        save(ArrayList(all.values))
    }

    /**
     * Gives a song of the phone's own a new title, artist and album. `filed` says its file now says the same; when
     * it does not, the words are kept here and put back whenever the phone's music is read again.
     */
    @Synchronized
    fun retag(old: Track, title: String?, artist: String?, album: String?, filed: Boolean): Track {
        val next = Track(old.id, title, artist, album, old.source, old.duration, old.artwork)
        next.added = old.added
        val own = context.getSharedPreferences("local_tags", 0).edit()
        if (filed) own.remove(old.id) else own.putString(old.id, next.json().toString())
        own.apply()
        val all = read()
        for (i in all.indices) if (all[i].id == old.id) all[i] = next
        save(all)
        val favorites = context.getSharedPreferences("favorites", 0)
        val key = old.source + ":" + old.id
        if (favorites.contains(key)) {
            forgetFavorites()
            favorites.edit().putString(key, next.json().toString()).apply()
        }
        return next
    }

    /** Local documents, synced provider songs and kept songs in one library. */
    @Synchronized
    fun all(): MutableList<Track> {
        val kept = keptAll
        if (kept != null) return ArrayList(kept)
        val tracks = LinkedHashMap<String, Track>()
        for (t in read()) tracks[t.key()] = t
        for (provider in arrayOf("spotify", "youtube", "applemusic", "tidal", "deezer", "jellyfin", "plex", "subsonic")) {
            for (t in synced(provider)) tracks[t.key()] = t
        }
        for (t in favorites("all")) tracks.putIfAbsent(t.key(), t)
        val made: List<Track> = ArrayList(tracks.values)
        keptAll = made
        return ArrayList(made)
    }

    /**
     * When each song joined the library. Spotify says so itself. Other songs take the time Sonora
     * first saw them; songs that were already there before Sonora kept these times have no date
     * and count as oldest, in their list's order (newest first for synced libraries, oldest first
     * for imported files).
     */
    @Synchronized
    fun addedTimes(tracks: List<Track>): MutableMap<String, Long> {
        val prefs = context.getSharedPreferences("first_seen", 0)
        val baseline = prefs.all.isEmpty()
        if (baseline) context.deleteSharedPreferences("added_times") // An earlier build's times, which dated every old song as new.
        val times = HashMap<String, Long>()
        val fresh = HashMap<String, Long>()
        val now = System.currentTimeMillis()
        val n = tracks.size
        for (i in 0 until n) {
            val t = tracks[i]
            val key = t.key()
            var seen = prefs.getLong(key, 0)
            if (seen == 0L) {
                seen = if (baseline) (if (t.source == "local") i + 1 else n - i).toLong() else now - i
                fresh[key] = seen
            }
            times[key] = if (t.added > 0) t.added else seen
        }
        if (!fresh.isEmpty()) {
            val edit = prefs.edit()
            for (e in fresh.entries) edit.putLong(e.key, e.value)
            edit.apply()
        }
        return times
    }

    /** Whether the sync saved last brought anything new. */
    @JvmField
    @Volatile
    var syncChanged = false

    @Synchronized
    fun synced(provider: String, tracks: List<Track>): Boolean {
        val a = JSONArray()
        for (t in tracks) if (t.source == provider) a.put(t.json())
        // A sync that brought the same songs changes nothing: the library kept in memory stays, and nothing is written.
        val now = a.toString()
        syncChanged = now != context.getSharedPreferences("synced_library", 0).getString(provider, "[]")
        if (!syncChanged) return true
        forgetSynced()
        return context.getSharedPreferences("synced_library", 0).edit().putString(provider, now).commit()
    }

    private fun synced(provider: String): List<Track> {
        val kept = keptSynced[provider]
        if (kept != null) return kept
        val tracks = ArrayList<Track>()
        try {
            val a = JSONArray(context.getSharedPreferences("synced_library", 0).getString(provider, "[]"))
            for (i in 0 until a.length()) tracks.add(Track.from(a.getJSONObject(i)))
        } catch (ignored: Exception) {
        }
        keptSynced[provider] = tracks
        return tracks
    }

    /**
     * Runs `block` on a retriever and closes it as a try-with-resources does, but by the retriever's own close()
     * and not as an AutoCloseable, which `use` would: the retriever became one only in Android 10 and this app
     * runs from Android 8, so the call is left exactly the one the build tools were given before.
     */
    private inline fun <R> retrieving(block: (MediaMetadataRetriever) -> R): R {
        val m = MediaMetadataRetriever()
        var failed: Throwable? = null
        try {
            return block(m)
        } catch (e: Throwable) {
            failed = e
            throw e
        } finally {
            if (failed == null) {
                m.close()
            } else {
                try {
                    m.close()
                } catch (closing: Throwable) {
                    failed.addSuppressed(closing)
                }
            }
        }
    }

    @Throws(Exception::class)
    fun document(uri: Uri): Track {
        var name: String? = Languages.string(context, R.string.unknown_title)
        var artist: String? = Languages.string(context, R.string.unknown_artist)
        var album: String? = ""
        var duration = 0L
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null).use { c ->
            if (c != null && c.moveToFirst()) name = c.getString(0)
        }
        retrieving { m ->
            m.setDataSource(context, uri)
            val title = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
            if (title != null && !title.trim { it <= ' ' }.isEmpty()) name = title
            val a = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
            if (a != null) artist = a
            val b = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
            if (b != null) album = b
            val d = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            if (d != null) duration = d.toLong()
        }
        return Track(uri.toString(), name, artist, album, "local", duration)
    }

    fun scan(): MutableList<Track> {
        val tracks = ArrayList<Track>()
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val columns = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.DURATION,
        )
        context.contentResolver.query(
            collection,
            columns,
            MediaStore.Audio.Media.IS_MUSIC + " != 0",
            null,
            MediaStore.Audio.Media.TITLE + " COLLATE NOCASE ASC",
        ).use { c ->
            while (c != null && c.moveToNext()) {
                tracks.add(
                    Track(
                        ContentUris.withAppendedId(collection, c.getLong(0)).toString(),
                        c.getString(1), c.getString(2), c.getString(3), "local", c.getLong(4),
                    ),
                )
            }
        }
        return tracks
    }

    fun favorite(track: Track): Boolean =
        context.getSharedPreferences("favorites", 0).contains(track.source + ":" + track.id)

    fun toggleFavorite(track: Track) {
        val prefs = context.getSharedPreferences("favorites", 0)
        val key = track.source + ":" + track.id
        val was = prefs.contains(key)
        forgetFavorites()
        if (was) prefs.edit().remove(key).apply() else prefs.edit().putString(key, track.json().toString()).apply()
        WriteBack.favorite(context, track, !was)
        FavoriteLink.told(context, track, !was)
        SonoraWidget.refresh(context)
    }

    /** Makes every one of `tracks` a favorite that is not one yet, and says how many were new. */
    @Synchronized
    fun addFavorites(tracks: List<Track>): Int {
        val prefs = context.getSharedPreferences("favorites", 0)
        val edit = prefs.edit()
        var added = 0
        for (track in tracks) {
            val key = track.source + ":" + track.id
            if (prefs.contains(key)) continue
            edit.putString(key, track.json().toString())
            added++
        }
        if (added > 0) {
            forgetFavorites()
            edit.apply()
            SonoraWidget.refresh(context)
        }
        return added
    }

    /** Takes the favorites with these keys out without telling their service, and says how many there were. */
    @Synchronized
    fun dropFavorites(keys: Collection<String>): Int {
        val prefs = context.getSharedPreferences("favorites", 0)
        val edit = prefs.edit()
        var dropped = 0
        for (key in keys) {
            if (prefs.contains(key)) {
                edit.remove(key)
                dropped++
            }
        }
        if (dropped > 0) {
            forgetFavorites()
            edit.apply()
            SonoraWidget.refresh(context)
        }
        return dropped
    }

    /** Puts plays from elsewhere after this phone's own, which stay on top, and says how many were new. */
    @Synchronized
    fun addHistory(elsewhere: List<Track>): Int {
        val tracks = history("all")
        val held = HashSet<String>()
        for (t in tracks) held.add(t.key())
        var added = 0
        for (t in elsewhere) {
            if (tracks.size >= 100) break
            if (held.add(t.key())) {
                tracks.add(t)
                added++
            }
        }
        if (added > 0) {
            val a = JSONArray()
            for (t in tracks) a.put(t.json())
            forgetHistory()
            context.getSharedPreferences("history", 0).edit().putString("all", a.toString()).apply()
        }
        return added
    }

    fun favorites(source: String): MutableList<Track> {
        var every = keptFavorites
        if (every == null) {
            every = ArrayList()
            for (value in context.getSharedPreferences("favorites", 0).all.values) {
                try {
                    every.add(Track.from(JSONObject(value.toString())))
                } catch (ignored: Exception) {
                }
            }
            every.sortWith { a, b -> a.title.compareTo(b.title, ignoreCase = true) }
            keptFavorites = every
        }
        if (source == "all") return ArrayList(every)
        val tracks = ArrayList<Track>()
        for (t in every) if (t.source == source) tracks.add(t)
        return tracks
    }

    @Synchronized
    fun record(track: Track) {
        val tracks = history("all")
        tracks.removeIf { it.key() == track.key() }
        tracks.add(0, track)
        val a = JSONArray()
        for (t in tracks.subList(0, min(100, tracks.size))) a.put(t.json())
        forgetHistory()
        context.getSharedPreferences("history", 0).edit().putString("all", a.toString()).apply()
    }

    fun history(source: String): MutableList<Track> {
        val whole = source == "all"
        if (whole) {
            val kept = keptHistory
            if (kept != null) return ArrayList(kept)
        }
        val tracks = ArrayList<Track>()
        val prefs = context.getSharedPreferences("history", 0)
        try {
            if (prefs.contains("all")) {
                val a = JSONArray(prefs.getString("all", "[]"))
                for (i in 0 until a.length()) {
                    val t = Track.from(a.getJSONObject(i))
                    if (source == "all" || source == t.source) tracks.add(t)
                }
            } else {
                for (provider in arrayOf("local", "spotify", "youtube")) {
                    if (source == "all" || source == provider) {
                        val a = JSONArray(prefs.getString(provider, "[]"))
                        for (i in 0 until a.length()) tracks.add(Track.from(a.getJSONObject(i)))
                    }
                }
            }
        } catch (ignored: Exception) {
        }
        if (whole) {
            keptHistory = tracks
            return ArrayList(tracks)
        }
        return tracks
    }

    companion object {
        /**
         * What was last read of the stores, kept until one of them changes: the window asks for the whole library
         * many times while it draws a page, and reading it meant parsing every song again each time. A caller gets a
         * list of its own, so it may sort or cut it; the songs in it are shared and are not changed after they are read.
         */
        @Volatile
        private var keptLocal: List<Track>? = null

        @Volatile
        private var keptAll: List<Track>? = null

        @Volatile
        private var keptHistory: List<Track>? = null

        @Volatile
        private var keptFavorites: MutableList<Track>? = null

        /** The synced songs of each service as last read. */
        private val keptSynced: MutableMap<String, List<Track>> = ConcurrentHashMap()

        /** One listener a store, held here because the stores themselves only hold them weakly. */
        private var watchers: Array<SharedPreferences.OnSharedPreferenceChangeListener>? = null

        // Each store forgets only what was read of it, and the whole library, which is put together again from what
        // is still kept of the others. A song that starts changes the history alone, and must not cost a parse of
        // every service's library the next time a page is drawn.
        private fun forgetLocal() {
            keptLocal = null
            keptAll = null
        }

        private fun forgetSynced() {
            keptSynced.clear()
            keptAll = null
        }

        private fun forgetFavorites() {
            keptFavorites = null
            keptAll = null
        }

        private fun forgetHistory() {
            keptHistory = null
        }

        private fun watch(context: Context) {
            // The class itself is the lock, as it is for a static synchronized method: the listeners are set up once.
            synchronized(Library::class.java) {
                if (watchers != null) return
                val made = arrayOf(
                    SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> forgetLocal() },
                    SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> forgetSynced() },
                    SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> forgetFavorites() },
                    SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> forgetHistory() },
                )
                watchers = made
                val names = arrayOf("library", "synced_library", "favorites", "history")
                for (i in names.indices) {
                    context.getSharedPreferences(names[i], 0).registerOnSharedPreferenceChangeListener(made[i])
                }
            }
        }

        /**
         * What play starts with nothing loaded: the library's songs in an order drawn anew each time, or with an empty
         * library the songs played lately.
         */
        @JvmStatic
        fun anySongs(context: Context): MutableList<Track> {
            val library = Library(context)
            val songs = library.all()
            if (songs.isEmpty()) return library.history("all")
            songs.shuffle()
            return songs
        }
    }
}
