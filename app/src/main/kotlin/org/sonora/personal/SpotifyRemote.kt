package org.sonora.personal

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.spotify.android.appremote.api.ConnectionParams
import com.spotify.android.appremote.api.Connector
import com.spotify.android.appremote.api.SpotifyAppRemote
import com.spotify.protocol.types.PlayerState
import com.spotify.sdk.android.auth.AuthorizationClient
import com.spotify.sdk.android.auth.AuthorizationRequest
import com.spotify.sdk.android.auth.AuthorizationResponse
import java.util.function.Consumer

/**
 * Spotify's own App Remote SDK: Sonora talks to the official Spotify app on this phone directly, rather than through
 * Spotify's servers over Spotify Connect. The app plays the music as before; Sonora only controls it and hears its
 * state as it changes. Connect stays as the fallback while the remote is not connected.
 */
object SpotifyRemote {
    private const val REDIRECT = "sonora://spotify-callback"

    /** The app Sonora speaks to Spotify as: the one the user registered. Empty until they give its Client ID. */
    private fun client(context: Context): String = SpotifyWeb.clientId(context)

    /** What Spotify allowed one app is not allowed another: after the Client ID changes the user is asked again. */
    @JvmStatic
    fun forget(context: Context) {
        disconnect()
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }

    private const val PREFS = "spotify_remote"
    private const val AUTHORIZED = "authorized"
    private val main = Handler(Looper.getMainLooper())
    private var remote: SpotifyAppRemote? = null
    private var connecting = false

    /** What the Spotify app last said it plays. */
    class State(s: PlayerState) {
        // The texts are whatever the Spotify app sent, which the SDK does not promise to be there.
        @JvmField val uri: String? = if (s.track == null) "" else s.track.uri
        @JvmField val title: String? = if (s.track == null) "" else s.track.name
        @JvmField val artist: String? = if (s.track == null || s.track.artist == null) "" else s.track.artist.name
        @JvmField val position: Long = s.playbackPosition
        @JvmField val duration: Long = if (s.track == null) 0 else s.track.duration
        @JvmField val paused: Boolean = s.isPaused
    }

    private var listener: Consumer<State>? = null

    @JvmStatic
    fun listen(l: Consumer<State>?) {
        listener = l
    }

    @JvmStatic
    fun ready(): Boolean = remote?.isConnected == true

    @JvmStatic
    fun authorized(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(AUTHORIZED, false)

    /**
     * Connects to the Spotify app, starting it if it sleeps. Only from Sonora's window may Spotify ask the user to
     * allow Sonora the first time; from the background a remote not yet allowed just fails, and Connect is used.
     */
    @JvmStatic
    fun connect(context: Context, mayAsk: Boolean, done: Consumer<Boolean>?) {
        if (ready()) {
            done?.accept(true)
            return
        }
        if (connecting || client(context).isEmpty() || (!mayAsk && !authorized(context))) {
            done?.accept(false)
            return
        }
        connecting = true
        val app = context.applicationContext
        val params = ConnectionParams.Builder(client(app)).setRedirectUri(REDIRECT).showAuthView(mayAsk).build()
        SpotifyAppRemote.connect(if (mayAsk) context else app, params, object : Connector.ConnectionListener {
            override fun onConnected(connected: SpotifyAppRemote?) {
                connecting = false
                remote = connected
                app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(AUTHORIZED, true).apply()
                Log.i("Sonora", "spotify remote connected")
                connected!!.playerApi.subscribeToPlayerState().setEventCallback { s ->
                    val l = listener
                    if (l != null) main.post { l.accept(State(s)) }
                }
                done?.accept(true)
            }

            override fun onFailure(error: Throwable?) {
                connecting = false
                remote = null
                Log.w("Sonora", "spotify remote failed: " + error!!.javaClass.simpleName)
                done?.accept(false)
            }
        })
    }

    const val AUTHORIZE = 0x5370

    /**
     * Asks the user, once, to let Sonora control the Spotify app. Spotify's login library shows this from Sonora's
     * window: App Remote's own prompt is opened by the Spotify app in the background, which Android now blocks.
     */
    @JvmStatic
    fun authorize(activity: Activity) {
        if (client(activity).isEmpty()) return
        val request = AuthorizationRequest.Builder(client(activity), AuthorizationResponse.Type.TOKEN, REDIRECT)
            .setScopes(arrayOf("app-remote-control"))
            .build()
        AuthorizationClient.openLoginActivity(activity, AUTHORIZE, request)
    }

    /** The answer to authorize(); an allowed remote connects straight away. */
    @JvmStatic
    fun authorized(activity: Activity, result: Int, data: Intent?) {
        val response = AuthorizationClient.getResponse(result, data)
        Log.i("Sonora", "spotify remote authorization " + response.type)
        if (response.type !== AuthorizationResponse.Type.TOKEN) return
        activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(AUTHORIZED, true).apply()
        connect(activity, false, null)
    }

    @JvmStatic
    fun disconnect() {
        if (remote != null) {
            SpotifyAppRemote.disconnect(remote)
            remote = null
        }
    }

    /** Plays a song, from a place in it when one is given; done hears whether the app took it. */
    @JvmStatic
    fun play(uri: String, at: Long, done: Consumer<Boolean>) {
        val r = remote
        if (r == null || !r.isConnected) {
            done.accept(false)
            return
        }
        // A connection to a Spotify app the phone has since closed still looks alive and never answers: after a
        // few seconds it is dropped and the song counts as not taken, so the caller connects anew and asks again.
        var answered = false
        val silent = Runnable {
            if (answered) return@Runnable
            answered = true
            Log.w("Sonora", "spotify remote did not answer, connection dropped")
            if (remote === r) disconnect()
            done.accept(false)
        }
        main.postDelayed(silent, 4000)
        // The Spotify app sends a play to whichever of the account's devices plays, a computer included, so the
        // phone takes playback first. Whatever that answers, the song is asked for.
        val ask = Runnable {
            r.playerApi.play(uri).setResultCallback {
                if (at > 1000) r.playerApi.seekTo(at)
                main.post {
                    if (answered) return@post
                    answered = true
                    main.removeCallbacks(silent)
                    done.accept(true)
                }
            }.setErrorCallback { e ->
                Log.w("Sonora", "spotify remote play refused: " + e.javaClass.simpleName)
                main.post {
                    if (answered) return@post
                    answered = true
                    main.removeCallbacks(silent)
                    done.accept(false)
                }
            }
        }
        var asked = false
        val once = Runnable {
            if (asked) return@Runnable
            asked = true
            ask.run()
        }
        try {
            r.connectApi.connectSwitchToLocalDevice().setResultCallback { once.run() }.setErrorCallback { e ->
                Log.w("Sonora", "spotify switch to this phone refused: " + e.javaClass.simpleName)
                once.run()
            }
        } catch (e: RuntimeException) {
            once.run()
        }
        main.postDelayed(once, 1500)
    }

    @JvmStatic
    fun pause(): Boolean {
        val r = remote
        if (r == null || !r.isConnected) return false
        r.playerApi.pause()
        return true
    }

    @JvmStatic
    fun resume(): Boolean {
        val r = remote
        if (r == null || !r.isConnected) return false
        var asked = false
        val once = Runnable {
            if (asked) return@Runnable
            asked = true
            if (r.isConnected) r.playerApi.resume()
        }
        try {
            r.connectApi.connectSwitchToLocalDevice().setResultCallback { once.run() }.setErrorCallback { once.run() }
        } catch (e: RuntimeException) {
            once.run()
        }
        main.postDelayed(once, 1500)
        return true
    }

    @JvmStatic
    fun seek(at: Long): Boolean {
        val r = remote
        if (r == null || !r.isConnected) return false
        r.playerApi.seekTo(at)
        return true
    }

    /** Sets the next song in the Spotify app's own queue, so it moves on by itself. */
    @JvmStatic
    fun queue(uri: String, done: Consumer<Boolean>) {
        val r = remote
        if (r == null || !r.isConnected) {
            done.accept(false)
            return
        }
        r.playerApi.queue(uri)
            .setResultCallback { main.post { done.accept(true) } }
            .setErrorCallback { main.post { done.accept(false) } }
    }
}
