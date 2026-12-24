package org.sonora.personal.data.search

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.sonora.personal.MediaServer
import org.sonora.personal.R
import org.sonora.personal.SpotifyWeb
import org.sonora.personal.Track
import org.sonora.personal.WebAccount
import org.sonora.personal.WebMusic
import org.sonora.personal.YouTubeSearch
import org.sonora.personal.data.Container
import org.sonora.personal.data.Sources
import org.sonora.personal.data.core.engine
import org.sonora.personal.data.spotifyTrackId

/** How a search stands: the songs found so far, in the order the services answered, and the status line under
 *  the title bar (searchNotice, with "Searching…" under it while services are still to answer). */
@Immutable
data class SearchProgress(val results: List<Track>, val notice: String)

/** search(), main-1 §1.6: one query over the phone's own songs and every service that is signed in. */
interface SearchRepository {
    /** Collecting the flow runs the search; the first value comes at once with no songs and the starting notice,
     *  then one value per service as it answers, the last one with the notice alone. Cancelling the collection
     *  drops the answers still on their way, as the old `request` token did. */
    fun search(query: String): Flow<SearchProgress>
}

val Container.search: SearchRepository get() = single(SearchRepository::class) { EngineSearchRepository(it) }

/** One service's answer: its songs, or null when it failed. */
private class Answer(val provider: String, val found: List<Track>?)

internal class EngineSearchRepository(private val c: Container) : SearchRepository {

    override fun search(query: String): Flow<SearchProgress> = channelFlow {
        val spotify = c.accounts.signedIn(Sources.SPOTIFY)
        val youtube = c.accounts.signedIn(Sources.YOUTUBE)
        // Only the services that are signed in are searched; the phone's own songs always are.
        val searched = ArrayList<String>()
        searched.add(Sources.LOCAL)
        if (spotify) searched.add(Sources.SPOTIFY)
        if (youtube) searched.add(Sources.YOUTUBE)
        // Deezer and Apple Music are searched in their catalogs, as the desktop searches them.
        for (kind in MediaServer.KINDS) if (WebAccount.`is`(kind) && c.accounts.signedIn(kind)) searched.add(kind)

        var notice = when {
            !spotify && !youtube -> c.strings.string(R.string.search_signed_out)
            !spotify -> c.strings.string(R.string.search_spotify_skipped)
            !youtube -> c.strings.string(R.string.search_youtube_skipped)
            else -> ""
        }
        val searching = c.strings.string(R.string.searching)
        send(SearchProgress(emptyList(), join(notice, searching)))

        // Every service is asked at once; the answers are taken in one by one, in the order they come.
        val answers = Channel<Answer>(Channel.UNLIMITED)
        for (provider in searched) {
            launch {
                val found = try {
                    withContext(c.scopes.io) { find(provider, query) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    null
                }
                answers.send(Answer(provider, found))
            }
        }
        val results = ArrayList<Track>()
        var remaining = searched.size
        while (remaining > 0) {
            val answer = answers.receive()
            val found = answer.found
            if (found != null) {
                results.addAll(found)
            } else {
                notice = join(notice, c.strings.string(R.string.search_source_failed, c.strings.string(labelOf(answer.provider))))
            }
            remaining--
            send(SearchProgress(results.toList(), if (remaining > 0) join(notice, searching) else notice))
        }
    }

    /** What one service finds for [query]. Throws when the service fails. */
    private fun find(provider: String, query: String): List<Track> {
        if (provider == Sources.LOCAL) {
            // The phone's own songs and the synced songs of the servers; Deezer and Apple Music are searched online.
            val term = query.lowercase(Locale.ROOT)
            val found = ArrayList<Track>()
            for (track in c.engine.library.all()) {
                val own = track.source == Sources.LOCAL || (MediaServer.`is`(track.source) && !WebAccount.`is`(track.source))
                if (own && (track.title + " " + track.artist + " " + track.album).lowercase(Locale.ROOT).contains(term)) {
                    found.add(track)
                }
            }
            return found
        }
        if (provider == Sources.APPLEMUSIC) {
            val link = WebMusic.link(query)
            if (link != null) return WebMusic.linked(c.app, link)
        }
        if (WebAccount.`is`(provider)) return WebMusic.search(c.app, provider, query)
        if (provider == Sources.YOUTUBE) {
            // A video id or a YouTube link is looked up as it is; anything else is searched for by name.
            return if (YouTubeSearch.videoId(query) != null) YouTubeSearch.search(query) else c.engine.youtube.search(query)
        }
        // A pasted Spotify track link stands for that song alone, titled with the service's name until it plays.
        val id = spotifyTrackId(query)
        if (id != null) return listOf(Track(id, c.strings.string(R.string.spotify), "", "", Sources.SPOTIFY, 0))
        return SpotifyWeb.search(c.app, query)
    }

    /** sourceLabel(provider) for the services a search asks. */
    @StringRes
    private fun labelOf(provider: String): Int = when (provider) {
        Sources.SPOTIFY -> R.string.spotify
        Sources.YOUTUBE -> R.string.youtube
        Sources.LOCAL -> R.string.local
        Sources.APPLEMUSIC -> R.string.applemusic
        Sources.DEEZER -> R.string.deezer
        Sources.TIDAL -> R.string.tidal
        Sources.JELLYFIN -> R.string.jellyfin
        Sources.PLEX -> R.string.plex
        Sources.SUBSONIC -> R.string.subsonic
        Sources.RADIO -> R.string.radio
        else -> R.string.all_sources
    }
}

/** join(a, b): the two notices on two lines, or the one that is not empty. */
internal fun join(a: String, b: String): String = if (a.isEmpty()) b else if (b.isEmpty()) a else a + "\n" + b
