package org.sonora.personal.data.casting

import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.mediarouter.media.MediaRouter
import kotlin.coroutines.resume
import kotlinx.coroutines.async
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.sonora.personal.Casting
import org.sonora.personal.MediaServer
import org.sonora.personal.R
import org.sonora.personal.Radio
import org.sonora.personal.Track
import org.sonora.personal.data.Container
import org.sonora.personal.data.core.why
import org.sonora.personal.data.text

/** What another player plays, as its remote-control dialog shows it. volume < 0 = not known. */
@Immutable
data class RemoteNow(val title: String = "", val artist: String = "", val paused: Boolean = false, val volume: Int = -1)

/** A Cast device found nearby. The route behind it stays in the repository. */
@Immutable
data class CastDevice(val id: String, val name: String)

/** The Google Cast side of main-2 §1.12: finding devices, connecting, handing a device a line of songs and steering
 *  it. Everything that is not `suspend` is for the main thread, as the engine's Casting is. */
interface CastRepository {
    /** Casting.can: a radio station, or a song of a signed-in Jellyfin, Plex or Subsonic server. */
    fun can(track: Track): Boolean
    /** Casting.begin: starts looking for devices. False = this phone cannot cast. */
    fun begin(): Boolean
    /** Casting.end: stops looking; a device already connected stays so. */
    fun end()
    fun connected(): Boolean
    /** The devices found so far, in the order the router lists them. */
    fun devices(): List<CastDevice>
    /** Casting.connect: true when the session started, false when it failed or the device is no longer listed. */
    suspend fun connect(device: CastDevice): Boolean
    /** castSend: the song and, from its place in [list], the castable songs after it (at most 50; a station or a
     *  song that is not in the list goes alone) are resolved and loaded on the connected device, the phone is paused,
     *  and the toasts are said. Runs on the application scope, so it ends even if the caller is gone. True = the
     *  device took the line (the caller then opens the controls). */
    suspend fun send(track: Track, list: List<Track>): Boolean
    /** Casting.device: the connected device's name, "" for none. */
    fun device(): String
    fun now(): RemoteNow
    fun toggle()
    fun next()
    fun previous()
    /** Stops the device playing and lets it go. */
    fun stop()
    fun volume(change: Int)
}

/** The most songs handed to a Cast device at once. */
private const val CAST_LINE = 50

internal class EngineCastRepository(private val c: Container) : CastRepository {
    /** The routes behind the devices last listed, by id, so that a tap can connect to the one it names. */
    private var routes: Map<String, MediaRouter.RouteInfo> = emptyMap()

    override fun can(track: Track): Boolean = Casting.can(c.app, track)

    override fun begin(): Boolean = Casting.begin(c.app)

    override fun end() = Casting.end()

    override fun connected(): Boolean = Casting.connected()

    override fun devices(): List<CastDevice> {
        val found = Casting.devices()
        routes = found.associateBy { it.id }
        return found.map { CastDevice(it.id, it.name.toString()) }
    }

    override suspend fun connect(device: CastDevice): Boolean {
        val route = routes[device.id] ?: return false
        return suspendCancellableCoroutine { waiting ->
            // The engine answers once; an answer for a caller that has gone is let fall.
            Casting.connect(
                route,
                { if (waiting.isActive) waiting.resume(true) },
                { if (waiting.isActive) waiting.resume(false) },
            )
        }
    }

    override suspend fun send(track: Track, list: List<Track>): Boolean = c.scopes.app.async {
        val line = lineOf(track, list)
        c.messages.notice(text(R.string.loading))
        val items = withContext(c.scopes.io) {
            val out = ArrayList<Casting.Item>()
            for (t in line) {
                try {
                    val station = t.source == Radio.SOURCE
                    out.add(Casting.Item(if (station) Radio.resolve(t.id) else MediaServer.stream(c.app, t), t, station))
                } catch (e: Exception) {
                    // A song whose address cannot be made is left out of the line rather than failing the whole cast.
                    Log.w("Sonora", "cast address " + why(e))
                }
            }
            out
        }
        c.messages.notice(null)
        if (items.isEmpty() || !Casting.load(items)) {
            c.messages.toast(R.string.cast_failed)
            return@async false
        }
        // The phone stops only once the device took the line, and only when it was playing or loading.
        c.playback.pausePhone()
        c.messages.toast(text(R.string.cast_sent, Casting.device()), long = false)
        true
    }.await()

    /** The song and the castable songs after it on the page; a station, or a song not on the page, goes alone. */
    private fun lineOf(track: Track, list: List<Track>): List<Track> {
        val at = if (track.source == Radio.SOURCE) -1 else list.indexOfFirst { it.key() == track.key() }
        if (at < 0) return listOf(track)
        val line = ArrayList<Track>()
        for (i in at until list.size) {
            if (line.size >= CAST_LINE) break
            val t = list[i]
            if (t.source != Radio.SOURCE && Casting.can(c.app, t)) line.add(t)
        }
        return line
    }

    override fun device(): String = Casting.device()

    override fun now(): RemoteNow =
        RemoteNow(Casting.title(), Casting.artist(), Casting.paused(), Casting.volume())

    override fun toggle() = Casting.toggle()

    override fun next() = Casting.next()

    override fun previous() = Casting.previous()

    override fun stop() = Casting.stop()

    override fun volume(change: Int) = Casting.volume(change)
}

val Container.cast: CastRepository get() = single(CastRepository::class) { EngineCastRepository(it) }
