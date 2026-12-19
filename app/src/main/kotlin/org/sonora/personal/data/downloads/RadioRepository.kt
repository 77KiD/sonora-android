package org.sonora.personal.data.downloads

import android.net.Uri
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.sonora.personal.MediaServer
import org.sonora.personal.Radio
import org.sonora.personal.Track
import org.sonora.personal.data.Container
import org.sonora.personal.data.Sources
import org.sonora.personal.data.core.why

/** Internet radio (main-2 §1.15): the listener's own stations, kept in the preferences file "radio" by Radio,
 *  and the ones a Subsonic server lists. */
interface RadioRepository {
    /** Radio.own (in the order added), then every station of the server whose address is not already among
     *  them: what the radio page lists. */
    val stations: StateFlow<List<Track>>
    /** MediaServer.ready(subsonic): only a signed-in Subsonic server is asked for its stations. */
    fun serverReady(): Boolean
    /** MediaServer.stations, asked on IO. Returns at once; the answer outlives the page that asked, as the old
     *  activity field did. A failure is only logged; an empty answer leaves the stations held before. */
    fun askServer()
    /** Radio.address: the typed address made whole, or null when no station can play from it. */
    fun address(typed: String): String?
    /** Radio.add under the typed name, or under the address's host when the name is blank. A station with the
     *  same address is renamed instead of added twice. False = the station could not be stored. */
    fun add(typedName: String, url: String): Boolean
    /** Radio.remove: one of the listener's stations goes. */
    fun remove(track: Track)
}

internal class EngineRadioRepository(private val c: Container) : RadioRepository {
    private val own = MutableStateFlow<List<Track>>(Radio.own(c.app).toList())
    /** The old field radioServer: empty until a server answered with at least one station. */
    private val server = MutableStateFlow<List<Track>>(emptyList())
    private val shown = MutableStateFlow(merged(own.value, server.value))

    override val stations: StateFlow<List<Track>> = shown.asStateFlow()

    override fun serverReady(): Boolean = MediaServer.ready(c.app, Sources.SUBSONIC)

    override fun askServer() {
        c.scopes.app.launch {
            val found = try {
                withContext(c.scopes.io) { MediaServer.stations(c.app).toList() }
            } catch (e: Exception) {
                Log.w("Sonora", "radio stations " + why(e))
                return@launch
            }
            if (found.isEmpty()) return@launch
            server.value = found
            publish()
        }
    }

    override fun address(typed: String): String? = Radio.address(typed)

    override fun add(typedName: String, url: String): Boolean {
        // Trimmed as String.trim trimmed it, so a name stored by the old build compares the same.
        val called = typedName.trim { it <= ' ' }
        try {
            // String.valueOf of a missing host was the word "null"; Kotlin's toString of null is the same.
            Radio.add(c.app, if (called.isEmpty()) Uri.parse(url).host.toString() else called, url)
        } catch (e: Exception) {
            return false
        }
        reread()
        return true
    }

    override fun remove(track: Track) {
        Radio.remove(c.app, track)
        reread()
    }

    private fun reread() {
        own.value = Radio.own(c.app).toList()
        publish()
    }

    @Synchronized
    private fun publish() {
        shown.value = merged(own.value, server.value)
    }

    /** The listener's stations, then the server's that are not among them, compared by address. A server station
     *  is compared with every one already taken, the server's own included, so an address the server lists twice
     *  is shown once, as radioPage did. */
    private fun merged(mine: List<Track>, listed: List<Track>): List<Track> {
        if (listed.isEmpty()) return mine
        val all = ArrayList(mine)
        for (station in listed) if (all.none { it.id == station.id }) all.add(station)
        return all
    }
}

/** The radio's repository, one per process. */
val Container.radio: RadioRepository
    get() = single(RadioRepository::class) { EngineRadioRepository(it) }
