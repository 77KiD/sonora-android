package org.sonora.personal.data.songmenu

import android.content.Intent
import android.util.Log
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.sonora.personal.Casting
import org.sonora.personal.Catalog
import org.sonora.personal.Credits
import org.sonora.personal.LocalMusic
import org.sonora.personal.MediaServer
import org.sonora.personal.R
import org.sonora.personal.Radio
import org.sonora.personal.SyncDiagnostics
import org.sonora.personal.Track
import org.sonora.personal.WebAccount
import org.sonora.personal.WebMusic
import org.sonora.personal.YouTubeAccount
import org.sonora.personal.data.Container
import org.sonora.personal.data.Sources
import org.sonora.personal.data.core.why

/** One comment under a YouTube song. [time] is the service's own words for when it was written ("when"). */
@Immutable
data class Comment(val author: String, val time: String, val likes: String, val replies: String, val text: String)

/** One page of comments as YouTube sent it. [none] = the answer listed no comment at all; [continuation] is the
 *  token of the next page, null when the answer had none. */
@Immutable
data class CommentsPage(val comments: List<Comment>, val none: Boolean, val continuation: String?, val closed: Boolean)

/** The engine calls of the song menu (main-2 §1.7, §1.9, §1.10, §1.16) that no shared repository makes. */
interface SongMenuRepository {
    /** Catalog.has: the song's service can name the album and the artist of a song. */
    fun catalogHas(source: String): Boolean
    /** Casting.can: a station, or a song of a signed-in jellyfin, plex or subsonic server. */
    fun castable(track: Track): Boolean
    /** Casting.connected: a Cast device is connected now. */
    fun castConnected(): Boolean
    /** Radio.mine: a station the listener added, not one of the server's. */
    fun ownStation(track: Track): Boolean
    /** MediaServer.ready. */
    fun serverReady(kind: String): Boolean
    /** shareable(track): whether the song has a link that opens it for someone else. */
    fun shareable(track: Track): Boolean
    /** share(track): the link by source, or the one a Subsonic server makes, sent through the system's share
     *  chooser. Returns at once; asking the server goes on after the menu has closed and ends with the chooser or
     *  the toast R.string.share_failed. */
    fun share(track: Track)
    /** YouTubeAccount.comments: one page from [from] on (null = the first). Null = the reading failed. */
    suspend fun comments(videoId: String, from: String?): CommentsPage?
    /** The song info sheet: file format, Deezer's facts, the AI marks and the credits, blocks parted by a blank
     *  line, in the words of the window's language. */
    suspend fun songInfo(track: Track): String
}

internal class EngineSongMenuRepository(private val c: Container) : SongMenuRepository {
    override fun catalogHas(source: String): Boolean = Catalog.has(c.app, source)

    override fun castable(track: Track): Boolean = Casting.can(c.app, track)

    override fun castConnected(): Boolean = Casting.connected()

    override fun ownStation(track: Track): Boolean = Radio.mine(c.app, track)

    override fun serverReady(kind: String): Boolean = MediaServer.ready(c.app, kind)

    override fun shareable(track: Track): Boolean = when (track.source) {
        Sources.SPOTIFY, Sources.YOUTUBE, Sources.TIDAL, Sources.DEEZER, Sources.RADIO -> true
        Sources.SUBSONIC -> MediaServer.ready(c.app, Sources.SUBSONIC)
        Sources.APPLEMUSIC -> track.id.matches(DIGITS)
        else -> false
    }

    override fun share(track: Track) {
        val id = track.id
        val link = when (track.source) {
            Sources.SPOTIFY -> "https://open.spotify.com/track/" + if (id.startsWith("spotify:track:")) id.substring(14) else id
            Sources.YOUTUBE -> "https://music.youtube.com/watch?v=$id"
            Sources.TIDAL -> "https://tidal.com/browse/track/$id"
            Sources.DEEZER -> "https://www.deezer.com/track/$id"
            Sources.APPLEMUSIC -> "https://music.apple.com/song/$id"
            Sources.RADIO -> id
            else -> null
        }
        if (link != null) {
            shareText(track, link)
            return
        }
        // A Subsonic server makes a public link; the answer is shared although the menu has long closed.
        c.scopes.app.launch {
            val made = withContext(c.scopes.io) {
                try {
                    MediaServer.share(c.app, track)
                } catch (e: Exception) {
                    Log.w("Sonora", "share " + why(e))
                    null
                }
            }
            if (made == null) c.messages.toast(R.string.share_failed) else shareText(track, made)
        }
    }

    /** "title - artist", a new line and the link, through the system's share chooser. */
    private fun shareText(track: Track, link: String) {
        val words = track.title + (if (track.artist.trim { it <= ' ' }.isEmpty()) "" else " - " + track.artist) + "\n" + link
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, words)
        if (!c.platform.start(Intent.createChooser(send, c.strings.string(R.string.share)))) {
            c.messages.toast(R.string.open_link_failed)
        }
    }

    override suspend fun comments(videoId: String, from: String?): CommentsPage? = withContext(c.scopes.io) {
        val got = try {
            YouTubeAccount.comments(videoId, from)
        } catch (e: Exception) {
            Log.w("Sonora", "youtube comments " + why(e))
            return@withContext null
        }
        val all = got.optJSONArray("comments")
        val comments = ArrayList<Comment>()
        if (all != null) {
            for (at in 0 until all.length()) {
                val one = all.optJSONObject(at) ?: continue
                comments.add(
                    Comment(
                        author = one.optString("author"),
                        time = one.optString("when"),
                        likes = one.optString("likes"),
                        replies = one.optString("replies"),
                        text = one.optString("text"),
                    ),
                )
            }
        }
        CommentsPage(
            comments = comments,
            none = all == null || all.length() == 0,
            continuation = if (got.isNull("continuation")) null else got.optString("continuation"),
            closed = got.optBoolean("closed"),
        )
    }

    override suspend fun songInfo(track: Track): String {
        // The Apple check is made before the work starts, as the old dialog made it before it went off the main thread.
        val apple = track.source == Sources.APPLEMUSIC && WebAccount.signedIn(c.app, Sources.APPLEMUSIC)
        return withContext(c.scopes.io) { sheet(track, apple) }
    }

    /** songInfo's work: a song's credits sheet, as Apple's own player shows it, and whether its artist is listed as
     *  making music with AI. */
    private fun sheet(track: Track, apple: Boolean): String {
        val sheet = StringBuilder(track.artist)
        if (track.album.isNotEmpty()) sheet.append("\n").append(track.album)
        // A file on the phone says how it is encoded.
        if (track.source == Sources.LOCAL) {
            val file = LocalMusic.technical(c.app, track, c.strings.string(R.string.audio_mono), c.strings.string(R.string.audio_stereo))
            if (file.isNotEmpty()) sheet.append("\n\n").append(file)
        }
        var about: JSONObject? = null
        if (track.source == Sources.DEEZER && MediaServer.ready(c.app, Sources.DEEZER)) {
            try {
                val read = WebMusic.deezerAbout(c.app, track.id)
                about = read
                val facts = StringBuilder()
                val released = read.optString("released")
                val number = read.optString("track")
                val disc = read.optString("disc")
                val isrc = read.optString("isrc")
                val loudness = read.optString("loudness")
                if (released.isNotEmpty()) facts.append(c.strings.string(R.string.song_info_released, released))
                if (number.isNotEmpty()) {
                    val position = if (disc.isEmpty() || disc == "1") number else "$disc-$number"
                    facts.append(if (facts.isNotEmpty()) "\n" else "").append(c.strings.string(R.string.song_info_position, position))
                }
                if (isrc.isNotEmpty()) facts.append(if (facts.isNotEmpty()) "\n" else "").append("ISRC ").append(isrc)
                if (loudness.isNotEmpty()) {
                    facts.append(if (facts.isNotEmpty()) "\n" else "").append(c.strings.string(R.string.song_info_loudness, loudness))
                }
                if (read.optBoolean("explicit")) {
                    facts.append(if (facts.isNotEmpty()) "\n" else "").append(c.strings.string(R.string.song_info_explicit))
                }
                if (facts.isNotEmpty()) sheet.append("\n\n").append(facts)
                if (WebMusic.deezerMadeByAi(c.app, listOf(track.id)).contains(track.id)) {
                    sheet.append("\n\n").append(c.strings.string(R.string.song_info_ai_deezer))
                }
            } catch (e: Exception) {
                Log.w("Sonora", "deezer song " + why(e))
            }
        }
        val own: JSONArray? = about?.optJSONArray("credits")
        if (apple) {
            try {
                if (WebMusic.madeByAi(c.app, track.id)) sheet.append("\n\n").append(c.strings.string(R.string.song_info_ai))
            } catch (e: Exception) {
                Log.w("Sonora", "ai mark " + SyncDiagnostics.code(e))
            }
        }
        try {
            // Apple names its own credits; every other song is looked up in MusicBrainz by title and artist.
            val credits: JSONArray
            var matched = ""
            if (apple) {
                credits = WebMusic.credits(c.app, track.id)
            } else if (own != null && own.length() > 0) {
                credits = own // Deezer names its own.
            } else {
                val found = Credits.find(track)
                credits = found.getJSONArray("rows")
                matched = found.optString("matched")
            }
            if (credits.length() == 0) {
                sheet.append("\n\n").append(c.strings.string(if (apple) R.string.credits_none else R.string.credits_none_any))
            }
            for ((section, heading) in SECTIONS) {
                var titled = false
                for (at in 0 until credits.length()) {
                    val credit = credits.optJSONObject(at)
                    if (credit == null || credit.optString("section") != section) continue
                    if (!titled) {
                        titled = true
                        sheet.append("\n\n").append(c.strings.string(heading))
                    }
                    sheet.append("\n").append(credit.optString("name"))
                    val role = credit.optString("role")
                    if (role.isNotEmpty()) sheet.append(" · ").append(role)
                }
            }
            if (matched.isNotEmpty()) sheet.append("\n\n").append(c.strings.string(R.string.credits_source, matched))
        } catch (e: Exception) {
            Log.w("Sonora", "credits " + why(e))
            sheet.append("\n\n").append(c.strings.string(R.string.credits_failed))
        }
        return sheet.toString()
    }

    private companion object {
        val DIGITS = Regex("\\d+")
        /** The credit sections in the order the sheet lists them, each with its heading. */
        val SECTIONS = listOf(
            "performance" to R.string.credits_performance,
            "writing" to R.string.credits_writing,
            "production" to R.string.credits_production,
            "other" to R.string.credits_other,
        )
    }
}

/** The song menu's repository, one per process. */
val Container.songMenu: SongMenuRepository
    get() = single(SongMenuRepository::class) { EngineSongMenuRepository(it) }
