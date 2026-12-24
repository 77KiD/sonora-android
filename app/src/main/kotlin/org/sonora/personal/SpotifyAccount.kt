package org.sonora.personal

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** The Spotify account, signed in as the app the user registered themselves and read through the Web API. */
class SpotifyAccount private constructor(context: Context) {
    interface Listener {
        fun changed()
        fun error(message: Int)
    }

    fun interface WebResult {
        fun finished(success: Boolean, message: Int)
    }

    private val main = Handler(Looper.getMainLooper())
    private val worker: ExecutorService = Executors.newSingleThreadExecutor()

    @Volatile
    private var listener: Listener? = null

    @Volatile
    @JvmField
    var ready = false

    @Volatile
    @JvmField
    var busy = false

    @Volatile
    @JvmField
    var status = R.string.spotify_intro

    private val context: Context = context.applicationContext
    private val store = SecureStore(context)
    private val pendingStore = SecureStore(context, "spotify_connecting")

    fun attach(value: Listener) {
        listener = value
        changed()
    }

    fun detach(value: Listener) {
        if (listener === value) listener = null
    }

    private fun changed() {
        main.post { listener?.changed() }
    }

    private fun stage(message: Int) {
        status = message
        changed()
    }

    private fun error(message: Int) {
        status = message
        main.post { listener?.error(message) }
    }

    private fun directory(): String = File(context.noBackupFilesDir, "spotify").absolutePath

    fun login(activity: Activity) {
        if (!busy && web()) {
            activity.startActivityForResult(Intent(activity, SpotifyLoginActivity::class.java), AUTH_REQUEST)
        }
    }

    /** Whether the user gave the Client ID of an app of their own: without one there is no signing in. */
    fun web(): Boolean = SpotifyWeb.enabled(context)

    /** The redirect of a sign in made as the user's own app: its code is traded for the tokens. */
    fun finishWeb(redirect: Uri, callback: WebResult) {
        synchronized(this) {
            if (busy) return
            busy = true
        }
        stage(R.string.spotify_connecting)
        worker.execute {
            var problem = 0
            try {
                SpotifyWeb.finish(context, redirect)
                ready = true
                status = R.string.spotify_web_ready
            } catch (e: Exception) {
                ready = false
                problem = when (e.message) {
                    "cancelled" -> R.string.spotify_sso_cancelled
                    "rejected" -> R.string.spotify_client_rejected
                    else -> R.string.spotify_web_failed
                }
                error(problem)
            } finally {
                busy = false
                changed()
                val result = problem
                main.post { callback.finished(result == 0, result) }
            }
        }
    }

    /** Sets the Client ID of the user's own app, or clears it. Whatever was signed in before is signed out. */
    fun useClient(id: String) {
        ready = false
        SpotifyRemote.forget(context)
        forgetOld()
        SpotifyWeb.use(context, id)
        stage(if (id.isEmpty()) R.string.spotify_intro else R.string.spotify_client_intro)
    }

    /** An earlier version signed in another way; what it kept on this phone is of no use now and is removed. */
    private fun forgetOld() {
        worker.execute {
            try {
                if (store.read() == null && pendingStore.read() == null && !File(directory()).isDirectory) return@execute
                val old = File(directory())
                val kept = old.listFiles()
                if (kept != null) {
                    for (f in kept) f.delete()
                }
                old.delete()
                store.clear()
                pendingStore.clear()
            } catch (ignored: Exception) {
            }
        }
    }

    fun restore() {
        forgetOld()
        if (!web()) {
            ready = false
            stage(R.string.spotify_intro)
            return
        }
        ready = SpotifyWeb.ready(context)
        stage(if (ready) R.string.spotify_web_ready else R.string.spotify_client_intro)
    }

    fun logout() {
        ready = false
        SpotifyWeb.forget(context)
        SpotifyRemote.forget(context)
        stage(if (web()) R.string.spotify_client_intro else R.string.spotify_intro)
    }

    companion object {
        const val AUTH_REQUEST = 991
        private var instance: SpotifyAccount? = null

        @JvmStatic
        fun get(context: Context): SpotifyAccount = synchronized(SpotifyAccount::class.java) {
            instance ?: SpotifyAccount(context).also { instance = it }
        }
    }
}
