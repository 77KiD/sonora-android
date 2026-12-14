// Track is still a package-private Java class in this pass, and a public Kotlin function may not name one. The
// functions here stay public all the same, as Java callers need them; this goes once Track is Kotlin.
@file:Suppress("EXPOSED_PARAMETER_TYPE")

package org.sonora.personal

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaQueueItem
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.images.WebImage
import kotlin.math.max
import kotlin.math.min

/**
 * Playing on a Cast device: a Chromecast, a TV or a speaker with Cast built in. The device fetches each song from
 * its address by itself, so only what has an address the device can reach is cast: a song on the listener's own
 * Jellyfin, Plex or Subsonic server, and an internet radio station. A song that plays through the phone's own
 * decoding, or that its service protects, is not.
 *
 * Everything here is for the main thread. Google Play services does the work; a phone without it casts nothing.
 */
object Casting {
    /** A song as the device is told of it. */
    class Item(@JvmField val address: String, track: Track, @JvmField val live: Boolean) {
        @JvmField
        val title: String = track.title

        @JvmField
        val artist: String = track.artist

        @JvmField
        val album: String = track.album

        @JvmField
        val artwork: String = track.artwork

        @JvmField
        val duration: Long = track.duration
    }

    private var cast: CastContext? = null
    private var router: MediaRouter? = null
    private var selector: MediaRouteSelector? = null
    private val looking = object : MediaRouter.Callback() {}

    @JvmStatic
    fun can(context: Context, track: Track): Boolean =
        track.source == Radio.SOURCE || (MediaServer.own(track.source) && MediaServer.ready(context, track.source))

    /** Starts looking for devices. False when this phone cannot cast. */
    @JvmStatic
    fun begin(context: Context): Boolean {
        try {
            val app = context.applicationContext
            if (cast == null) cast = CastContext.getSharedInstance(app)
            if (router == null) {
                router = MediaRouter.getInstance(app)
                selector = MediaRouteSelector.Builder()
                    .addControlCategory(
                        CastMediaControlIntent.categoryForCast(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID),
                    )
                    .build()
            }
            router!!.addCallback(
                selector!!,
                looking,
                MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY or MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN,
            )
            return true
        } catch (e: Throwable) {
            Log.w("Sonora", "cast unavailable: " + e.javaClass.simpleName)
            return false
        }
    }

    /** Stops looking; a device already connected stays so. */
    @JvmStatic
    fun end() {
        router?.removeCallback(looking)
    }

    @JvmStatic
    fun devices(): MutableList<MediaRouter.RouteInfo> {
        val found = ArrayList<MediaRouter.RouteInfo>()
        val router = router ?: return found
        for (route in router.routes) {
            if (!route.isDefault && route.isEnabled && route.matchesSelector(selector!!)) found.add(route)
        }
        return found
    }

    private fun session(): CastSession? =
        try {
            cast?.run { sessionManager.currentCastSession }
        } catch (e: Throwable) {
            null
        }

    @JvmStatic
    fun connected(): Boolean {
        val s = session()
        return s != null && s.isConnected
    }

    @JvmStatic
    fun device(): String {
        val device = session()?.castDevice
        return if (device == null) "" else device.friendlyName
    }

    /** Connects to a device, then says which way it went, once. */
    @JvmStatic
    fun connect(route: MediaRouter.RouteInfo, ready: Runnable, failed: Runnable) {
        val listener = object : SessionManagerListener<CastSession> {
            private fun done(then: Runnable) {
                cast!!.sessionManager.removeSessionManagerListener(this, CastSession::class.java)
                then.run()
            }

            override fun onSessionStarted(s: CastSession, id: String) {
                done(ready)
            }

            override fun onSessionResumed(s: CastSession, wasSuspended: Boolean) {
                done(ready)
            }

            override fun onSessionStartFailed(s: CastSession, error: Int) {
                Log.w("Sonora", "cast start failed $error")
                done(failed)
            }

            override fun onSessionResumeFailed(s: CastSession, error: Int) {
                done(failed)
            }

            override fun onSessionStarting(s: CastSession) {}

            override fun onSessionEnding(s: CastSession) {}

            override fun onSessionEnded(s: CastSession, error: Int) {}

            override fun onSessionResuming(s: CastSession, id: String) {}

            override fun onSessionSuspended(s: CastSession, reason: Int) {}
        }
        cast!!.sessionManager.addSessionManagerListener(listener, CastSession::class.java)
        router!!.selectRoute(route)
    }

    private fun client(): RemoteMediaClient? = session()?.remoteMediaClient

    /** Hands the device a line of songs to play from the first. False when no device is connected. */
    @JvmStatic
    fun load(items: List<Item>): Boolean {
        val client = client()
        if (client == null || items.isEmpty()) return false
        val queue = Array(items.size) { i ->
            val item = items[i]
            val about = MediaMetadata(MediaMetadata.MEDIA_TYPE_MUSIC_TRACK)
            about.putString(MediaMetadata.KEY_TITLE, item.title)
            if (!item.artist.isEmpty()) about.putString(MediaMetadata.KEY_ARTIST, item.artist)
            if (!item.album.isEmpty()) about.putString(MediaMetadata.KEY_ALBUM_TITLE, item.album)
            if (item.artwork.startsWith("http")) about.addImage(WebImage(Uri.parse(item.artwork)))
            val media = MediaInfo.Builder(item.address).setContentType("audio/mpeg").setMetadata(about)
                .setStreamType(if (item.live) MediaInfo.STREAM_TYPE_LIVE else MediaInfo.STREAM_TYPE_BUFFERED)
            if (!item.live && item.duration > 0) media.setStreamDuration(item.duration)
            MediaQueueItem.Builder(media.build()).setAutoplay(true).build()
        }
        client.queueLoad(queue, 0, MediaStatus.REPEAT_MODE_REPEAT_OFF, null)
        return true
    }

    /** What the device plays now, or "" when nothing. */
    @JvmStatic
    fun title(): String = client()?.mediaInfo?.metadata?.getString(MediaMetadata.KEY_TITLE) ?: ""

    @JvmStatic
    fun artist(): String = client()?.mediaInfo?.metadata?.getString(MediaMetadata.KEY_ARTIST) ?: ""

    @JvmStatic
    fun paused(): Boolean {
        val client = client()
        return client != null && client.isPaused
    }

    @JvmStatic
    fun toggle() {
        client()?.togglePlayback()
    }

    @JvmStatic
    fun next() {
        client()?.queueNext(null)
    }

    @JvmStatic
    fun previous() {
        client()?.queuePrev(null)
    }

    /** The device's volume, 0 to 100, or -1 when it is not known. */
    @JvmStatic
    fun volume(): Int {
        val s = session()
        return try {
            if (s == null) -1 else Math.round(s.volume * 100).toInt()
        } catch (e: Throwable) {
            -1
        }
    }

    @JvmStatic
    fun volume(change: Int) {
        val s = session() ?: return
        try {
            s.volume = max(0.0, min(1.0, s.volume + change / 100.0))
        } catch (e: Throwable) {
            Log.w("Sonora", "cast volume: " + e.javaClass.simpleName)
        }
    }

    /** Stops the device playing and lets it go. */
    @JvmStatic
    fun stop() {
        try {
            cast?.run { sessionManager.endCurrentSession(true) }
        } catch (e: Throwable) {
            Log.w("Sonora", "cast stop: " + e.javaClass.simpleName)
        }
    }
}
