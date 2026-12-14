// WebMusic.Whole is still a package-private Java class in this tree, which a public Kotlin signature may not
// name. The suppression goes once it is Kotlin.
@file:Suppress("EXPOSED_PARAMETER_TYPE")

package org.sonora.personal

import android.content.Context
import android.net.Uri
import android.util.Base64
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.dash.manifest.DashManifestParser
import androidx.media3.exoplayer.drm.DefaultDrmSessionManager
import androidx.media3.exoplayer.drm.ExoMediaDrm
import androidx.media3.exoplayer.drm.FrameworkMediaDrm
import androidx.media3.exoplayer.drm.HttpMediaDrmCallback
import androidx.media3.exoplayer.drm.MediaDrmCallback
import androidx.media3.exoplayer.drm.MediaDrmCallbackException
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.UUID

/**
 * The songs that come as a playlist of segments, which the phone's plain player cannot read, played by
 * Android's own Media3 player.
 *
 * A whole Apple Music song plays the way the desktop plays it: the phone's own Widevine, through Android's DRM
 * framework, asks Apple for a license and decrypts the song as it plays. The key stays inside the phone's DRM
 * and is never read out. A song the listener uploaded is not protected and plays as it is.
 *
 * A Tidal song at its best quality is DASH: unprotected FLAC in segments, which only need joining.
 *
 * Nothing of either is kept.
 */
@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
class StreamPlayer private constructor(app: Context, source: MediaSource, from: Long, events: Events) {
    interface Events {
        fun ready(duration: Long)
        fun ended()
        fun failed(reason: String)
    }

    private val player: ExoPlayer
    private var began = false

    init {
        // A song is read ahead as it plays: it starts on its first seconds, and up to two minutes are kept in
        // hand so a tunnel or a weak signal does not stop it. Nothing is written to the phone.
        val reading = DefaultLoadControl.Builder()
            .setBufferDurationsMs(30_000, 120_000, 1_500, 3_000)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
        player = ExoPlayer.Builder(app).setLoadControl(reading).build()
        // Every player of Sonora's plays in one audio session, which is the one the equalizer shapes.
        player.audioSessionId = Tuning.session(app)
        // The service asks for the audio focus itself, as it does for every other source.
        player.setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
            false,
        )
        player.setWakeMode(C.WAKE_MODE_NETWORK)
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY && !began) {
                    began = true
                    val length = player.duration
                    events.ready(if (length == C.TIME_UNSET) 0 else length)
                } else if (state == Player.STATE_ENDED) {
                    events.ended()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                events.failed(reason(error))
            }
        })
        player.setMediaSource(source)
        if (from > 0) player.seekTo(from)
        player.playWhenReady = true
        player.prepare()
    }

    fun play() {
        player.play()
    }

    fun pause() {
        player.pause()
    }

    fun seek(to: Long) {
        player.seekTo(maxOf(0L, to))
    }

    fun position(): Long = maxOf(0L, player.currentPosition)

    fun volume(level: Float) {
        player.volume = level
    }

    fun release() {
        player.release()
    }

    companion object {
        /** A whole Apple Music song. Built on the main thread, which is the one every call here is made from. */
        @JvmStatic
        fun apple(context: Context, whole: WebMusic.Whole, from: Long, events: Events): StreamPlayer {
            val app = context.applicationContext
            // The song's bytes are asked for with the account's token, as the desktop asks; WebMusic has checked they are Apple's.
            // A song with no token fails here, as it did in the Java.
            val sources: DataSource.Factory = DefaultDataSource.Factory(
                app,
                DefaultHttpDataSource.Factory().setUserAgent(WebMusic.SAFARI)
                    .setDefaultRequestProperties(mapOf("x-apple-music-user-token" to whole.member!!)),
            )
            val hls = whole.hls
                ?: return StreamPlayer(app, DefaultMediaSourceFactory(sources).createMediaSource(MediaItem.fromUri(whole.plain!!)), from, events)
            val licenses = object : MediaDrmCallback {
                // A phone that was never set up for Widevine asks Google for its certificate first, as any player does.
                private val setup = HttpMediaDrmCallback(null, DefaultHttpDataSource.Factory())

                @Throws(MediaDrmCallbackException::class)
                override fun executeProvisionRequest(uuid: UUID, request: ExoMediaDrm.ProvisionRequest): ByteArray =
                    setup.executeProvisionRequest(uuid, request)

                @Throws(MediaDrmCallbackException::class)
                override fun executeKeyRequest(uuid: UUID, request: ExoMediaDrm.KeyRequest): ByteArray {
                    try {
                        return WebMusic.appleLicense(app, request.data, whole)
                    } catch (e: Exception) {
                        val at = Uri.parse(WebMusic.LICENSE)
                        throw MediaDrmCallbackException(DataSpec(at), at, emptyMap(), 0, e)
                    }
                }
            }
            val drm = DefaultDrmSessionManager.Builder()
                .setUuidAndExoMediaDrmProvider(C.WIDEVINE_UUID, FrameworkMediaDrm.DEFAULT_PROVIDER)
                .build(licenses)
            val playlist = Base64.encodeToString(hls.toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)
            val item = MediaItem.Builder()
                .setUri(Uri.parse("data:application/x-mpegURL;base64,$playlist"))
                .setMimeType(MimeTypes.APPLICATION_M3U8)
                .build()
            return StreamPlayer(app, HlsMediaSource.Factory(sources).setDrmSessionManagerProvider { drm }.createMediaSource(item), from, events)
        }

        /**
         * A song whose DASH manifest is in hand, as Tidal's best quality comes: the manifest names every segment by
         * its whole address, so nothing is asked of the place it came from, and no account token goes with a segment.
         */
        @JvmStatic
        @Throws(IOException::class)
        fun dash(context: Context, manifest: String, from: Long, events: Events): StreamPlayer {
            val app = context.applicationContext
            val read = DashManifestParser().parse(Uri.parse("https://tidal.com/"), ByteArrayInputStream(manifest.toByteArray(StandardCharsets.UTF_8)))
            if (read.dynamic) throw IOException("live_manifest")
            return StreamPlayer(app, DashMediaSource.Factory(DefaultHttpDataSource.Factory()).createMediaSource(read), from, events)
        }

        /** Why playback stopped, in a word fit for the log: the license's own refusal when that is the cause. */
        private fun reason(error: PlaybackException): String {
            var cause: Throwable? = error
            while (cause != null) {
                val said = if (cause is IOException) cause.message else null
                if (said != null && said.matches(WORD)) return said
                cause = cause.cause
            }
            return error.errorCodeName
        }

        private val WORD = Regex("[0-9A-Za-z_ ]{1,40}")
    }
}
