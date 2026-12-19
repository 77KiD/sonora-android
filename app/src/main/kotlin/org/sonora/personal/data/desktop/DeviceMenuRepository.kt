package org.sonora.personal.data.desktop

import org.sonora.personal.Casting
import org.sonora.personal.SpotifyWeb
import org.sonora.personal.Track
import org.sonora.personal.data.Container

/** The two questions the playback device menu asks as it opens that no shared repository answers: whether the
 *  phone's song can be cast, and whether Spotify's Web API may be used (which the Soloist row needs). Both are
 *  answered at once from what the phone holds, as the old menu asked them on the main thread. */
interface DeviceMenuRepository {
    /** Casting.can: a radio station, or a song of a media server the phone is signed in to. */
    fun canCast(track: Track): Boolean
    /** SpotifyWeb.ready: the Web API is switched on and its grant is kept. */
    fun spotifyWebReady(): Boolean
}

internal class EngineDeviceMenuRepository(private val c: Container) : DeviceMenuRepository {
    override fun canCast(track: Track): Boolean = Casting.can(c.app, track)

    override fun spotifyWebReady(): Boolean = SpotifyWeb.ready(c.app)
}

val Container.deviceMenu: DeviceMenuRepository
    get() = single(DeviceMenuRepository::class) { EngineDeviceMenuRepository(it) }
