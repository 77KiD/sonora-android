package org.sonora.personal

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.res.Resources
import android.media.MediaDescription
import android.media.browse.MediaBrowser.MediaItem
import android.net.Uri
import android.os.Bundle
import android.os.IBinder
import android.os.Process
import android.os.SystemClock
import android.service.media.MediaBrowserService
import android.util.Log
import org.json.JSONArray
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Collections
import java.util.Locale
import java.util.TreeMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Sonora in a car. Android Auto draws a media app itself, so what carries over from the sideways layout is its
 * order: the sidebar's pages become the tabs, the player bar and the queue panel are the car's own player and queue.
 * The songs are played by [PlaybackService], which this service keeps alive for as long as the car is bound.
 */
class AutoService : MediaBrowserService() {
    /**
     * A downloaded language's words over the app's own; see Languages. Declared as one that may be missing, since
     * [getResources] can be asked before this is set, while the service is still being made.
     */
    private val words: Languages.Holder? = Languages.Holder()

    override fun getResources(): Resources {
        val base = super.getResources()
        return if (words == null) base else words.get(this, base)
    }

    private val player = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val service = PlaybackService.active
            if (service != null && sessionToken == null) sessionToken = service.token()
        }

        override fun onServiceDisconnected(name: ComponentName?) {}
    }
    private var bound = false

    init {
        live = this
    }

    override fun onCreate() {
        super.onCreate()
        bound = bindService(Intent(this, PlaybackService::class.java), player, BIND_AUTO_CREATE)
        // The library is read while the car is still connecting, so its first page does not wait for that.
        io.execute {
            try {
                val library = Library(this)
                library.all()
                library.history("all")
            } catch (ignored: Exception) {
            }
        }
    }

    override fun onDestroy() {
        if (bound) unbindService(player)
        bound = false
        if (live === this) live = null
        super.onDestroy()
    }

    override fun onGetRoot(caller: String, uid: Int, hints: Bundle?): BrowserRoot? {
        if (uid != Process.myUid() && uid != Process.SYSTEM_UID && !CALLERS.contains(caller)) return null
        val extras = Bundle()
        // Searching is by voice: the platform's own browser service has no typed search to answer.
        extras.putBoolean("android.media.browse.CONTENT_STYLE_SUPPORTED", true)
        extras.putInt("android.media.browse.CONTENT_STYLE_BROWSABLE_HINT", 1)
        extras.putInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT", 1)
        return BrowserRoot(ROOT, extras)
    }

    override fun onLoadChildren(parent: String, result: Result<List<MediaItem>>) {
        // The tabs and the library's own page are the same every time: they are answered here and now.
        if (parent == ROOT || parent == LIBRARY) {
            val fixed = try {
                children(parent)
            } catch (e: Exception) {
                ArrayList()
            }
            result.sendResult(fixed)
            return
        }
        result.detach()
        val remote = parent.startsWith("playlist:")
        val began = SystemClock.elapsedRealtime()
        // A playlist kept from before is read from the phone, like any other list; one never read is the network's.
        (if (remote && !has(parent)) net else io).execute {
            val named = when {
                remote -> parent.substring(0, max(9, parent.indexOf(':', 9)))
                parent.startsWith("album:") -> "album"
                parent.startsWith("artist:") -> "artist"
                else -> parent
            }
            val items = try {
                children(parent)
            } catch (e: Exception) {
                Log.w("Sonora", "car list " + named + " " + e.javaClass.simpleName)
                ArrayList()
            }
            result.sendResult(items)
            Log.i("Sonora", "car list $named: ${items.size} in ${SystemClock.elapsedRealtime() - began}ms")
            if (remote) renew(parent)
        }
    }

    private fun keptFile(parent: String): File {
        val name = try {
            val hex = StringBuilder()
            for (b in MessageDigest.getInstance("SHA-1").digest(parent.toByteArray(StandardCharsets.UTF_8))) {
                hex.append(String.format("%02x", b))
            }
            hex.toString()
        } catch (e: Exception) {
            Integer.toHexString(parent.hashCode())
        }
        return File(File(cacheDir, "car"), "$name.json")
    }

    private fun has(parent: String): Boolean = shown.containsKey(parent) || keptFile(parent).isFile

    /** A playlist's songs as they were last read, from memory or from the copy on the phone; null when it was never read. */
    private fun kept(parent: String): List<Track>? {
        val list = shown[parent]
        if (list != null) return list
        try {
            val file = keptFile(parent)
            if (!file.isFile) return null
            val all = JSONArray(String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
            val out = ArrayList<Track>()
            for (i in 0 until all.length()) out.add(Track.from(all.getJSONObject(i)))
            return out
        } catch (e: Exception) {
            return null
        }
    }

    /** Keeps what a playlist's service answered: as much of it as a car shows, among the app's other cached files. */
    private fun keep(parent: String, tracks: List<Track>) {
        val cut: List<Track> = ArrayList(tracks.subList(0, min(LIMIT, tracks.size)))
        shown[parent] = cut
        readAt[parent] = System.currentTimeMillis()
        try {
            val file = keptFile(parent)
            val folder = file.parentFile!!
            folder.mkdirs()
            val all = JSONArray()
            for (t in cut) all.put(t.json())
            val draft = File(folder, file.name + ".part")
            Files.write(draft.toPath(), all.toString().toByteArray(StandardCharsets.UTF_8))
            if (!draft.renameTo(file)) {
                file.delete()
                draft.renameTo(file)
            }
            // The playlists opened longest ago make room.
            val every = folder.listFiles()
            if (every != null && every.size > KEPT_LISTS) {
                every.sortWith { a, b -> a.lastModified().compareTo(b.lastModified()) }
                for (i in 0 until every.size - KEPT_LISTS) every[i].delete()
            }
        } catch (e: Exception) {
            Log.w("Sonora", "car keep " + e.javaClass.simpleName)
        }
    }

    /** Reads a playlist shown from its kept copy again when that copy is old, and has the car draw it again if it changed. */
    private fun renew(parent: String) {
        if (!has(parent)) return
        val at = readAt[parent]
        val read = at ?: keptFile(parent).lastModified()
        if (abs(System.currentTimeMillis() - read) < FRESH || !reading.add(parent)) return
        net.execute {
            try {
                val had = kept(parent)
                val fresh = playlist(parent)
                val same = had != null && order(had) == order(fresh)
                if (same) {
                    readAt[parent] = System.currentTimeMillis()
                } else {
                    keep(parent, fresh)
                    notifyChildrenChanged(parent)
                }
            } catch (e: Exception) {
                Log.w("Sonora", "car renew " + e.javaClass.simpleName)
            } finally {
                reading.remove(parent)
            }
        }
    }

    @Throws(Exception::class)
    private fun children(parent: String): List<MediaItem> {
        val library = Library(this)
        when (parent) {
            // The tabs carry the sidebar's icons; the home page and the songs played lately are laid out as covers.
            ROOT -> return listOf(
                folder(HOME, getString(R.string.home), null, drawn(R.drawable.up_home), true),
                folder(HISTORY, getString(R.string.history), null, drawn(R.drawable.up_history), true),
                folder(LIBRARY, getString(R.string.library), null, drawn(R.drawable.up_music), false),
                folder(PLAYLISTS, getString(R.string.playlists), null, drawn(R.drawable.up_queue), true),
            )
            HOME -> {
                // The home page: the quick picks, then the listener's playlists.
                var recent = library.history("all")
                if (recent.isEmpty()) recent = library.favorites("all")
                recent = ArrayList(recent.subList(0, min(HOME_SONGS, recent.size)))
                val out = ArrayList(songs(HOME, recent, getString(R.string.quick_picks)))
                for (list in playlists(getString(R.string.your_playlists))) out.add(list)
                return out
            }
            HISTORY -> return songs(HISTORY, library.history("all"))
            LIBRARY -> return listOf(
                folder(FAVORITES, getString(R.string.favorites), null, drawn(R.drawable.up_heart), false),
                folder(SONGS, getString(R.string.songs), null, drawn(R.drawable.up_music), false),
                folder(ALBUMS, getString(R.string.albums), null, drawn(R.drawable.up_album), true),
                folder(ARTISTS, getString(R.string.artists), null, drawn(R.drawable.up_artist), false),
            )
            FAVORITES -> return songs(FAVORITES, library.favorites("all"))
            SONGS -> {
                val all = library.all()
                all.sortWith { a, b -> a.title.compareTo(b.title, ignoreCase = true) }
                return songs(SONGS, all)
            }
            ALBUMS -> return groups(library.all(), true)
            ARTISTS -> return groups(library.all(), false)
            PLAYLISTS -> return playlists(null)
        }
        if (parent.startsWith("album:") || parent.startsWith("artist:")) {
            val album = parent.startsWith("album:")
            val name = Uri.decode(parent.substring(parent.indexOf(':') + 1))
            val of = ArrayList<Track>()
            for (t in library.all()) {
                if ((if (album) t.album else t.artist).equals(name, ignoreCase = true)) of.add(t)
            }
            return songs(parent, of)
        }
        if (parent.startsWith("playlist:")) {
            var had = kept(parent)
            if (had == null) {
                keep(parent, playlist(parent))
                had = shown[parent]
                if (had == null) had = ArrayList()
            }
            return songs(parent, had)
        }
        return ArrayList()
    }

    /** The songs of the playlist `id` names, read from its service. */
    @Throws(Exception::class)
    private fun playlist(id: String): List<Track> {
        val part = id.split(":", limit = 3)
        if (part.size < 3) return ArrayList()
        val kind = part[1]
        val list = part[2]
        if (MediaServer.`is`(kind)) return MediaServer.playlist(this, kind, list)
        if (kind == "spotify") return SpotifyLibrary.playlist(this, list)
        val youtube = YouTubeAccount(this)
        youtube.restore()
        return if (youtube.ready) youtube.playlist(list) else ArrayList()
    }

    private fun playlists(group: String?): List<MediaItem> {
        val out = ArrayList<MediaItem>()
        for (provider in arrayOf("spotify", "youtube", "applemusic", "tidal", "deezer", "jellyfin", "plex", "subsonic")) {
            try {
                val lists = JSONArray(getSharedPreferences(provider + "_library", 0).getString("playlists", "[]"))
                var i = 0
                while (i < lists.length() && out.size < LIMIT) {
                    val p = lists.getJSONObject(i)
                    val source = p.optString("source", provider)
                    val owner = p.optString("owner")
                    out.add(
                        folder(
                            "playlist:" + source + ":" + p.optString("id"),
                            p.optString("title"),
                            if (owner.isEmpty()) label(source) else owner + " · " + label(source),
                            p.optString("artwork"),
                            false,
                            group,
                        ),
                    )
                    i++
                }
            } catch (ignored: Exception) {
            }
        }
        return out
    }

    private fun label(source: String): String = when (source) {
        "spotify" -> getString(R.string.spotify)
        "youtube" -> getString(R.string.youtube)
        "tidal" -> getString(R.string.tidal)
        "applemusic" -> getString(R.string.applemusic)
        "deezer" -> getString(R.string.deezer)
        "jellyfin" -> getString(R.string.jellyfin)
        "plex" -> getString(R.string.plex)
        "subsonic" -> getString(R.string.subsonic)
        else -> getString(R.string.local)
    }

    /** The albums or the artists of `tracks`, by name, each with one of its covers. */
    private fun groups(tracks: List<Track>, album: Boolean): List<MediaItem> {
        val first = TreeMap<String, Track>(String.CASE_INSENSITIVE_ORDER)
        val count = HashMap<String, Int>()
        for (t in tracks) {
            val name = if (album) t.album else t.artist
            if (name.isEmpty()) continue
            first.putIfAbsent(name, t)
            count.merge(name.lowercase(Locale.ROOT), 1, Int::plus)
        }
        val out = ArrayList<MediaItem>()
        for (e in first.entries) {
            if (out.size >= LIMIT) break
            val name = e.key
            val songs = count.getOrDefault(name.lowercase(Locale.ROOT), 1)
            val detail = if (album) e.value.artist else getString(R.string.song_count, songs)
            out.add(folder((if (album) "album:" else "artist:") + Uri.encode(name), name, detail, e.value.artwork, false))
        }
        return out
    }

    private fun folder(
        id: String,
        title: String?,
        detail: String?,
        artwork: String?,
        grid: Boolean,
        group: String? = null,
    ): MediaItem {
        val d = MediaDescription.Builder().setMediaId(id).setTitle(title)
        if (detail != null && !detail.isEmpty()) d.setSubtitle(detail)
        val icon = picture(artwork)
        if (icon != null) d.setIconUri(icon)
        val extras = Bundle()
        if (grid) {
            extras.putInt("android.media.browse.CONTENT_STYLE_BROWSABLE_HINT", 2)
            extras.putInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT", 2)
        }
        if (group != null) extras.putString("android.media.browse.CONTENT_STYLE_GROUP_TITLE_HINT", group)
        if (!extras.isEmpty) d.setExtras(extras)
        return MediaItem(d.build(), MediaItem.FLAG_BROWSABLE)
    }

    private fun songs(list: String, tracks: List<Track>, group: String? = null): List<MediaItem> {
        val kept: List<Track> = ArrayList(tracks.subList(0, min(LIMIT, tracks.size)))
        shown[list] = kept
        val out = ArrayList<MediaItem>()
        for (i in kept.indices) {
            val t = kept[i]
            val d = MediaDescription.Builder().setMediaId("song|$i|$list")
                .setTitle(if (t.title.isEmpty()) getString(R.string.unknown_title) else t.title)
                .setSubtitle(if (t.artist.isEmpty()) getString(R.string.unknown_artist) else t.artist)
            val icon = picture(t.artwork)
            d.setIconUri(icon ?: Uri.parse(drawn(R.drawable.up_music)))
            if (group != null) {
                val extras = Bundle()
                extras.putString("android.media.browse.CONTENT_STYLE_GROUP_TITLE_HINT", group)
                d.setExtras(extras)
            }
            out.add(MediaItem(d.build(), MediaItem.FLAG_PLAYABLE))
        }
        return out
    }

    /** One of Sonora's own icons, as an address a car can read. */
    private fun drawn(icon: Int): String = "android.resource://$packageName/$icon"

    companion object {
        private const val ROOT = "root"
        private const val HOME = "home"
        private const val HISTORY = "history"
        private const val LIBRARY = "library"
        private const val PLAYLISTS = "playlists"
        private const val FAVORITES = "favorites"
        private const val SONGS = "songs"
        private const val ALBUMS = "albums"
        private const val ARTISTS = "artists"

        /** A car shows a list a driver can take in at a glance; longer ones are cut here. */
        private const val LIMIT = 300
        private const val HOME_SONGS = 12

        /** The apps that may read the library: the car and the assistant that speaks for it. */
        private val CALLERS: Set<String> = hashSetOf(
            "com.google.android.projection.gearhead",
            "com.google.android.carassistant",
            "com.google.android.googlequicksearchbox",
            "com.google.android.apps.automotive.templates.host",
            "com.android.systemui",
        )
        private val io: ExecutorService = Executors.newSingleThreadExecutor()

        /**
         * A playlist's songs are its service's to answer, over a car's connection, which can take many seconds. They
         * are asked for on threads of their own, so the lists read from the phone and the song a driver picks never
         * wait behind one, and what was answered is kept: a playlist opened again shows at once and is read anew
         * behind the list, which is drawn again only when the playlist has changed.
         */
        private val net: ExecutorService = Executors.newFixedThreadPool(2)
        private const val FRESH = 10 * 60 * 1000L
        private const val KEPT_LISTS = 60
        private val readAt: MutableMap<String, Long> = ConcurrentHashMap()
        private val reading: MutableSet<String> = ConcurrentHashMap.newKeySet()

        /** The songs of the lists last shown, by the list's id, so a song picked in one plays that list from it. */
        private val shown: MutableMap<String, List<Track>> = Collections.synchronizedMap(
            object : LinkedHashMap<String, List<Track>>(8, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Track>>?): Boolean = size > 12
            },
        )

        private fun order(tracks: List<Track>): String {
            val out = StringBuilder()
            for (i in 0 until min(tracks.size, LIMIT)) out.append(tracks[i].key()).append('\n')
            return out.toString()
        }

        /** A cover the car can fetch by itself; covers kept inside Sonora or behind a server's sign-in are left out. */
        private fun picture(artwork: String?): Uri? =
            if (artwork != null &&
                (artwork.startsWith("https://") || artwork.startsWith("http://") || artwork.startsWith("android.resource://"))
            ) {
                Uri.parse(artwork)
            } else {
                null
            }

        /** Plays the song a car picked: the list it was shown in, from that song on. Runs off the main thread. */
        @JvmStatic
        fun play(context: Context, id: String?) {
            if (id == null || !id.startsWith("song|")) return
            val part = id.split("|", limit = 3)
            if (part.size < 3) return
            io.execute {
                try {
                    val index = Integer.parseInt(part[1])
                    var list = shown[part[2]]
                    if (list == null) {
                        // The list was shown before Sonora was last closed: it is read again.
                        val reader = live ?: return@execute
                        reader.children(part[2])
                        list = shown[part[2]]
                    }
                    if (list == null || list.isEmpty()) return@execute
                    PlaybackService.play(context, list, max(0, min(index, list.size - 1)))
                } catch (e: Exception) {
                    Log.w("Sonora", "car play " + e.javaClass.simpleName)
                }
            }
        }

        /** Plays what was asked for by voice: the songs that match, or the songs played last when nothing was named. */
        @JvmStatic
        fun playSearch(context: Context, query: String?) {
            io.execute {
                try {
                    var found = search(context, query)
                    if (found.isEmpty()) found = Library.anySongs(context)
                    if (!found.isEmpty()) PlaybackService.play(context, found, 0)
                } catch (e: Exception) {
                    Log.w("Sonora", "car search " + e.javaClass.simpleName)
                }
            }
        }

        /** The library's songs whose title, artist or album holds every word of `query`, titles first. */
        private fun search(context: Context, query: String?): List<Track> {
            val out = ArrayList<Track>()
            // Trimmed as Java's String.trim does: everything up to the space, and nothing else.
            if (query == null || query.trim { it <= ' ' }.isEmpty()) return out
            // Split as Java's String.split does: without the empty words a split leaves at the end.
            val words = query.trim { it <= ' ' }.lowercase(Locale.ROOT).split(Regex("\\s+")).dropLastWhile { it.isEmpty() }
            val titled = ArrayList<Track>()
            val other = ArrayList<Track>()
            val seen = HashSet<String>()
            val library = Library(context)
            val every = ArrayList(library.all())
            every.addAll(library.favorites("all"))
            every.addAll(library.history("all"))
            for (t in every) {
                if (!seen.add(t.key())) continue
                val title = t.title.lowercase(Locale.ROOT)
                val rest = (t.artist + " " + t.album).lowercase(Locale.ROOT)
                var all = true
                var inTitle = true
                for (w in words) {
                    if (!title.contains(w)) {
                        inTitle = false
                        if (!rest.contains(w)) {
                            all = false
                            break
                        }
                    }
                }
                if (inTitle) titled.add(t) else if (all) other.add(t)
            }
            out.addAll(titled)
            out.addAll(other)
            return ArrayList(out.subList(0, min(LIMIT, out.size)))
        }

        @Volatile
        private var live: AutoService? = null
    }
}
