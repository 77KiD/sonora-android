package org.sonora.personal.data.collections

import android.util.Log
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.sonora.personal.WebMusic
import org.sonora.personal.data.Container
import org.sonora.personal.data.Sources
import org.sonora.personal.data.core.engine
import org.sonora.personal.data.core.why

/** An artist an account follows, as YouTube Music or Deezer describes them. source is "deezer" for a Deezer
 *  artist and empty for a YouTube Music one; detail is the line YouTube Music gives about them. */
@Immutable
data class FollowedArtist(
    val name: String,
    val id: String,
    val artwork: String,
    val detail: String,
    val source: String,
)

/** The two follow lists as last read. A list is null until it was read once; a failed reading keeps the list
 *  it had and only sets its failed flag (subscribed, subscribedFailed, deezerFollowed, deezerFollowedFailed).
 *  [deezerRound] goes up each time the Deezer account became another profile and its list was dropped, so a
 *  page that asked already asks again. */
@Immutable
data class FollowedState(
    val youtube: List<FollowedArtist>? = null,
    val youtubeFailed: Boolean = false,
    val deezer: List<FollowedArtist>? = null,
    val deezerFailed: Boolean = false,
    val deezerRound: Int = 0,
)

/** askSubscribed and askDeezerFollowed, main-2 §1.19: whom the YouTube Music and Deezer accounts follow. The lists
 *  outlive a visit to the Artists page, as the old fields did, so a page opened again shows them at once while
 *  it asks again. Asking once per opening is the page's part. */
class FollowedArtistsRepository(private val c: Container) {
    private val current = MutableStateFlow(FollowedState())
    val state: StateFlow<FollowedState> = current.asStateFlow()

    init {
        // A Deezer profile switch: deezerFollowed = null; deezerFollowedAsked = false. The failed flag stays as
        // it was, as the old field did, until the next answer sets it.
        c.scopes.app.launch {
            c.accounts.switched.collect { source ->
                if (source == Sources.DEEZER) {
                    current.update { it.copy(deezer = null, deezerRound = it.deezerRound + 1) }
                }
            }
        }
    }

    /** Reads the artists followed on YouTube Music. The reading goes on when the page that asked is left, as the
     *  old answer was taken in whatever page was shown; the job ends when the answer is in. */
    fun askYouTube(): Job = c.scopes.app.launch {
        val got = withContext(c.scopes.io) {
            try {
                artistsOf(c.engine.youtube.subscriptions())
            } catch (e: Exception) {
                Log.w("Sonora", "youtube subscriptions " + why(e))
                null
            }
        }
        // An answer equal to the one held changes nothing, so the page is not drawn again.
        current.update { it.copy(youtube = got ?: it.youtube, youtubeFailed = got == null) }
    }

    /** Reads the artists followed on Deezer, the same way. */
    fun askDeezer(): Job = c.scopes.app.launch {
        val round = current.value.deezerRound
        val got = withContext(c.scopes.io) {
            try {
                artistsOf(WebMusic.deezerFollowed(c.app))
            } catch (e: Exception) {
                Log.w("Sonora", "deezer artists " + why(e))
                null
            }
        }
        // An answer about a profile the account has left since it was asked is dropped; the page asks again.
        current.update {
            if (it.deezerRound != round) it else it.copy(deezer = got ?: it.deezer, deezerFailed = got == null)
        }
    }

    private fun artistsOf(array: JSONArray): List<FollowedArtist> {
        val out = ArrayList<FollowedArtist>(array.length())
        for (at in 0 until array.length()) {
            val o = array.optJSONObject(at) ?: continue
            out.add(
                FollowedArtist(
                    name = o.optString("name"),
                    id = o.optString("id"),
                    artwork = o.optString("artwork"),
                    detail = o.optString("detail"),
                    source = o.optString("source"),
                ),
            )
        }
        return out
    }
}
