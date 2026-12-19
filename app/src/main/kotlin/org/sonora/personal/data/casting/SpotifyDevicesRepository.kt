package org.sonora.personal.data.casting

import android.util.Log
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.sonora.personal.R
import org.sonora.personal.SpotifyWeb
import org.sonora.personal.data.Container
import org.sonora.personal.data.core.why

/** A Spotify Connect device as the devices dialog shows it. [volume] = null when no slider is offered under it
 *  (it does not take a volume, or Spotify gave none). [soloist] = it is desktop Sonora's Soloist player AND the
 *  phone has a Spotify song to start there. */
@Immutable
data class SpotifyDevice(
    val id: String,
    val name: String,
    val type: String,
    val active: Boolean,
    val restricted: Boolean,
    val volume: Int?,
    val soloist: Boolean,
)

/** What Spotify answered. [devices] holds the ones with an id, Soloist first. [none] = Spotify listed nothing at all.
 *  [soloistMissing] = the phone has a Spotify song but no Soloist player (with an id) is listed. */
@Immutable
data class SpotifyDevices(val devices: List<SpotifyDevice>, val none: Boolean, val soloistMissing: Boolean)

/** The Spotify Connect side of main-2 §1.17. */
interface SpotifyDevicesRepository {
    /** SpotifyWeb.devices; null = it failed (logged). */
    suspend fun devices(): SpotifyDevices?
    /** SpotifyWeb.transfer on the application scope: toasts R.string.spotify_device_moved or
     *  R.string.spotify_devices_failed. */
    fun transfer(deviceId: String)
    /** SpotifyWeb.volume on the application scope; a failure is only logged. */
    fun volume(deviceId: String, percent: Int)
}

internal class EngineSpotifyDevicesRepository(private val c: Container) : SpotifyDevicesRepository {
    override suspend fun devices(): SpotifyDevices? {
        val found = withContext(c.scopes.io) {
            try {
                SpotifyWeb.devices(c.app)
            } catch (e: Exception) {
                Log.w("Sonora", "spotify devices " + why(e))
                null
            }
        } ?: return null
        if (found.length() == 0) return SpotifyDevices(emptyList(), none = true, soloistMissing = false)
        // The phone's own song, read when the answer is taken in, as the old dialog read it.
        val queued = SpotifyWeb.uri(c.playback.state.value.phoneTrack) != null
        // Soloist, desktop Sonora's player, comes first, and starts the phone's Spotify queue when the phone has one.
        val ordered = ArrayList<JSONObject>()
        for (i in 0 until found.length()) {
            val device = found.optJSONObject(i) ?: continue
            ordered.add(if (SpotifyWeb.soloist(device)) 0 else ordered.size, device)
        }
        val devices = ordered.mapNotNull { device ->
            val id = device.optString("id")
            if (id.isEmpty()) return@mapNotNull null
            val active = device.optBoolean("is_active")
            val volume = if (active && device.optBoolean("supports_volume", true) && !device.isNull("volume_percent")) {
                device.optInt("volume_percent")
            } else {
                null
            }
            SpotifyDevice(
                id = id,
                name = device.optString("name"),
                type = device.optString("type"),
                active = active,
                restricted = device.optBoolean("is_restricted"),
                volume = volume,
                soloist = queued && SpotifyWeb.soloist(device),
            )
        }
        return SpotifyDevices(devices, none = false, soloistMissing = queued && SpotifyWeb.soloist(found) == null)
    }

    override fun transfer(deviceId: String) {
        c.scopes.app.launch {
            val moved = withContext(c.scopes.io) {
                try {
                    SpotifyWeb.transfer(c.app, deviceId)
                    true
                } catch (e: Exception) {
                    Log.w("Sonora", "spotify transfer " + why(e))
                    false
                }
            }
            c.messages.toast(if (moved) R.string.spotify_device_moved else R.string.spotify_devices_failed)
        }
    }

    override fun volume(deviceId: String, percent: Int) {
        c.scopes.app.launch(c.scopes.io) {
            try {
                SpotifyWeb.volume(c.app, deviceId, percent)
            } catch (e: Exception) {
                Log.w("Sonora", "spotify volume " + why(e))
            }
        }
    }
}

val Container.spotifyDevices: SpotifyDevicesRepository
    get() = single(SpotifyDevicesRepository::class) { EngineSpotifyDevicesRepository(it) }
