package org.sonora.personal.data.casting

import android.util.Log
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import org.sonora.personal.MediaServer
import org.sonora.personal.R
import org.sonora.personal.Track
import org.sonora.personal.data.Container
import org.sonora.personal.data.Sources
import org.sonora.personal.data.core.why

/** Another player signed in to the Jellyfin server that takes commands. */
@Immutable
data class RemotePlayer(val id: String, val name: String, val client: String, val now: RemoteNow)

/** The commands a Jellyfin player takes, as MediaServer.remote sends them. */
object RemoteCommand {
    const val PREVIOUS = "Playing/PreviousTrack"
    const val PLAY_PAUSE = "Playing/PlayPause"
    const val NEXT = "Playing/NextTrack"
    const val STOP = "Playing/Stop"
    const val QUIETER = "Command/VolumeDown"
    const val LOUDER = "Command/VolumeUp"
}

/** The Jellyfin side of main-2 §1.11: the server's other players, playing songs on one, and steering it. */
interface RemotePlayersRepository {
    /** MediaServer.players. null = it failed; a failure is logged unless [quiet] (the panel's refresh ignores it). */
    suspend fun players(quiet: Boolean = false): List<RemotePlayer>?
    /** Has [player] play the song and the Jellyfin songs after it in [list] (at most 100; the song alone when it is
     *  not in the list). Runs on the application scope and says how it went with a toast: R.string.remote_sent or
     *  R.string.server_failed. True = sent. */
    suspend fun playOn(player: RemotePlayer, track: Track, list: List<Track>): Boolean
    /** MediaServer.remote, one of [RemoteCommand]. Runs on the application scope; a failure is logged and toasts
     *  R.string.server_failed. True = the server took it. */
    suspend fun command(playerId: String, command: String): Boolean
}

/** The most songs sent to another Jellyfin player at once. */
private const val REMOTE_LINE = 100

internal class EngineRemotePlayersRepository(private val c: Container) : RemotePlayersRepository {
    override suspend fun players(quiet: Boolean): List<RemotePlayer>? = withContext(c.scopes.io) {
        val all = try {
            MediaServer.players(c.app)
        } catch (e: Exception) {
            if (!quiet) Log.w("Sonora", "jellyfin players " + why(e))
            return@withContext null
        }
        val out = ArrayList<RemotePlayer>()
        for (i in 0 until all.length()) {
            val o = all.optJSONObject(i) ?: continue
            out.add(
                RemotePlayer(
                    id = o.optString("id"),
                    name = o.optString("name"),
                    client = o.optString("client"),
                    now = RemoteNow(o.optString("title"), o.optString("artist"), o.optBoolean("paused"),
                        o.optInt("volume", -1)),
                ),
            )
        }
        out
    }

    override suspend fun playOn(player: RemotePlayer, track: Track, list: List<Track>): Boolean = c.scopes.app.async {
        val queue = queueOf(track, list)
        val sent = withContext(c.scopes.io) {
            try {
                MediaServer.remotePlay(c.app, player.id, queue)
                true
            } catch (e: Exception) {
                Log.w("Sonora", "jellyfin play on " + why(e))
                false
            }
        }
        c.messages.toast(if (sent) R.string.remote_sent else R.string.server_failed)
        sent
    }.await()

    /** The song and the server's songs after it on the page, so the other player goes on as this one would. */
    private fun queueOf(track: Track, list: List<Track>): List<Track> {
        val at = list.indexOfFirst { it.key() == track.key() }
        if (at < 0) return listOf(track)
        val queue = ArrayList<Track>()
        for (i in at until list.size) {
            if (queue.size >= REMOTE_LINE) break
            if (list[i].source == Sources.JELLYFIN) queue.add(list[i])
        }
        return queue
    }

    override suspend fun command(playerId: String, command: String): Boolean = c.scopes.app.async {
        val done = withContext(c.scopes.io) {
            try {
                MediaServer.remote(c.app, playerId, command)
                true
            } catch (e: Exception) {
                Log.w("Sonora", "jellyfin remote " + why(e))
                false
            }
        }
        if (!done) c.messages.toast(R.string.server_failed)
        done
    }.await()
}

val Container.remotePlayers: RemotePlayersRepository
    get() = single(RemotePlayersRepository::class) { EngineRemotePlayersRepository(it) }
