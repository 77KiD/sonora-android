package org.sonora.personal.data.servers

import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.sonora.personal.MediaServer
import org.sonora.personal.R
import org.sonora.personal.data.Container
import org.sonora.personal.data.Outcome
import org.sonora.personal.data.core.why
import org.sonora.personal.data.text

/** A server a Plex account can reach, as plex.tv named it: the token it takes and the addresses it may be
 *  reached at, those through Plex's relay last. */
@Immutable
data class PlexServer(val name: String, val token: String, val uris: List<String>, val client: String) {
    // The token is a password in all but name: it stays out of every printed form of this object.
    override fun toString(): String = "PlexServer($name)"
}

/** One music library of a server, and whether it is read now. */
@Immutable
data class ServerLibrary(val id: String, val name: String, val chosen: Boolean)

/** The code Tidal shows the listener and the page it is approved at. */
@Immutable
data class TidalCode(val code: String, val link: String)

/** Signing in to the listener's own servers and to Tidal, and choosing which libraries of a server are read
 *  (main-4 §1.2 to §1.5). Whatever signs in tells the accounts that something changed and reads the server's
 *  library, as the old showRows() and syncServer(kind) did. */
interface ServerLoginRepository {
    /** MediaServer.label: the server's name. */
    @StringRes fun label(kind: String): Int

    /** MediaServer.connect with the address, the account and the password, which goes to the server once and
     *  is not kept. The work runs on the application scope, so a sign-in that went through is kept and read
     *  even when the form was put away meanwhile; a failure is toasted here for the same reason. */
    suspend fun connect(kind: String, address: String, user: String, password: String): Outcome<Unit>

    /** The Plex sign-in at plex.tv: asks for a pin, hands its approval page to [onLink], then waits until it is
     *  approved and names the account's servers. Cancelling the caller stops the wait. */
    suspend fun plexSignIn(onLink: (String) -> Unit): Outcome<List<PlexServer>>

    /** plexUse(server): keeps the first address that answers, then reads Plex. Runs on the application scope
     *  with its own status line and toasts, as the old one ran once the dialog was gone. */
    fun plexUse(server: PlexServer)

    /** The Tidal device code: asks for a code, hands it to [onCode], then waits until it is approved and keeps
     *  the session; on success Tidal is read. Cancelling the caller stops the wait. */
    suspend fun tidalSignIn(onCode: (TidalCode) -> Unit): Outcome<Unit>

    /** The server's music libraries with the chosen ones marked (every one when none was chosen), or null when
     *  the server could not be asked. */
    suspend fun libraries(kind: String): List<ServerLibrary>?

    /** MediaServer.choose (an empty list = every library), then the server is read again. A failure is toasted
     *  here. Runs on the application scope. */
    fun choose(kind: String, ids: List<String>)
}

internal class EngineServerLoginRepository(private val c: Container) : ServerLoginRepository {

    override fun label(kind: String): Int = MediaServer.label(kind)

    override suspend fun connect(kind: String, address: String, user: String, password: String): Outcome<Unit> =
        c.scopes.app.async {
            val failure = try {
                withContext(c.scopes.io) { MediaServer.connect(c.app, kind, address, user, password) }
                null
            } catch (e: Exception) {
                // Only the kind of failure is logged: the message could carry the address.
                Log.w("Sonora", "server sign in failed: " + e.javaClass.simpleName)
                e.message.toString()
            }
            if (failure != null) {
                val message = text(if (failure == "rejected") R.string.server_rejected else R.string.server_failed)
                c.messages.toast(message)
                Outcome.Failed(message)
            } else {
                signedIn(kind)
                Outcome.Done(Unit)
            }
        }.await()

    override suspend fun plexSignIn(onLink: (String) -> Unit): Outcome<List<PlexServer>> {
        val cancelled = AtomicBoolean()
        return try {
            val pin = withContext(c.scopes.io) { MediaServer.plexBegin() }
            val link = MediaServer.plexLink(pin)
            onLink(link)
            val found = waitFor(cancelled) { MediaServer.plexFinish(pin, cancelled) }
            Outcome.Done(servers(found))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val failure = e.message.toString()
            Log.w("Sonora", "plex sign in failed: " + e.javaClass.simpleName + " " + shown(failure))
            calledOff(failure)
            Outcome.Failed(text(if (failure == "expired") R.string.plex_expired else R.string.plex_failed))
        }
    }

    override fun plexUse(server: PlexServer) {
        val connecting = text(R.string.server_connecting)
        c.messages.notice(connecting)
        c.scopes.app.launch {
            val reached = try {
                withContext(c.scopes.io) { MediaServer.plexUse(c.app, config(server)) }
                true
            } catch (e: Exception) {
                Log.w("Sonora", "plex server " + e.javaClass.simpleName)
                false
            }
            c.messages.notice(null)
            if (!reached) {
                c.messages.toast(R.string.plex_unreachable)
                return@launch
            }
            signedIn("plex")
        }
    }

    override suspend fun tidalSignIn(onCode: (TidalCode) -> Unit): Outcome<Unit> {
        val cancelled = AtomicBoolean()
        return try {
            val device = withContext(c.scopes.io) { MediaServer.tidalBegin() }
            onCode(TidalCode(device.optString("userCode"), MediaServer.tidalLink(device)))
            try {
                waitFor(cancelled) { MediaServer.tidalFinish(c.app, device, cancelled) }
            } catch (e: CancellationException) {
                // Put away the moment the approval came in: the session is kept all the same, and the old code
                // went on to read Tidal then too. The poll has ended by now, so the store says which it was.
                if (MediaServer.ready(c.app, "tidal")) signedIn("tidal")
                throw e
            }
            signedIn("tidal")
            Outcome.Done(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val failure = e.message.toString()
            Log.w("Sonora", "tidal sign in failed: " + e.javaClass.simpleName + " " + shown(failure))
            calledOff(failure)
            Outcome.Failed(
                text(
                    when (failure) {
                        "expired" -> R.string.tidal_expired
                        "rejected" -> R.string.tidal_refused
                        else -> R.string.tidal_failed
                    },
                ),
            )
        }
    }

    override suspend fun libraries(kind: String): List<ServerLibrary>? = withContext(c.scopes.io) {
        val found = try {
            MediaServer.libraries(c.app, kind)
        } catch (e: Exception) {
            Log.w("Sonora", "server libraries " + why(e))
            null
        }
        val chosen = MediaServer.chosen(c.app, kind)
        if (found == null) return@withContext null
        (0 until found.length()).map { i ->
            val one = found.optJSONObject(i) ?: JSONObject()
            val id = one.optString("id")
            // Nothing chosen means every library is read.
            ServerLibrary(id, one.optString("name"), chosen.isEmpty() || chosen.contains(id))
        }
    }

    override fun choose(kind: String, ids: List<String>) {
        c.scopes.app.launch {
            val kept = try {
                withContext(c.scopes.io) { MediaServer.choose(c.app, kind, ids) }
                true
            } catch (e: Exception) {
                false
            }
            if (!kept) {
                c.messages.toast(R.string.server_failed)
                return@launch
            }
            // The server is read again once the choice changes.
            c.sync.sync(kind)
        }
    }

    /** What a sign-in that went through did next: the accounts are read again and so is the server. */
    private fun signedIn(kind: String) {
        c.accounts.refresh()
        c.sync.sync(kind)
    }

    /** Runs a poll of the engine on IO. The engine polls until [cancelled] is set; it is set the moment the
     *  caller is cancelled (the dialog was put away), which is what the old dismiss listener did. */
    private suspend fun <T> waitFor(cancelled: AtomicBoolean, poll: () -> T): T = coroutineScope {
        val work = async(c.scopes.io) { poll() }
        try {
            work.await()
        } catch (e: CancellationException) {
            cancelled.set(true)
            throw e
        }
    }

    /** The engine ends a wait that was called off with "cancelled", and that failure takes the place of the
     *  caller's cancellation when it leaves [waitFor]. The old code said nothing for it, so it goes on as a
     *  cancellation and no failure toast follows the dialog that was put away. */
    private fun calledOff(failure: String) {
        if (failure == "cancelled") throw CancellationException(failure)
    }

    /** The part of a failure's message the log may show: a status, or one of the three known words. */
    private fun shown(failure: String): String =
        if (failure.startsWith("HTTP ") || failure == "expired" || failure == "rejected") failure else ""

    private fun servers(found: JSONArray): List<PlexServer> = (0 until found.length()).mapNotNull { i ->
        val one = found.optJSONObject(i) ?: return@mapNotNull null
        val uris = one.optJSONArray("uris")
        PlexServer(
            name = one.optString("name"),
            token = one.optString("token"),
            uris = if (uris == null) emptyList() else (0 until uris.length()).map { uris.optString(it) },
            client = one.optString("client"),
        )
    }

    /** The server as plexFinish named it, for MediaServer.plexUse. */
    private fun config(server: PlexServer): JSONObject = JSONObject()
        .put("name", server.name)
        .put("token", server.token)
        .put("uris", JSONArray(server.uris))
        .put("client", server.client)
}

/** One per process. */
val Container.serverLogin: ServerLoginRepository
    get() = single(ServerLoginRepository::class) { EngineServerLoginRepository(it) }
