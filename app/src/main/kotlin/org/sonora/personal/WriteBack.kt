package org.sonora.personal

import android.content.Context
import android.os.SystemClock
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ProtocolException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import javax.net.ssl.SSLException
import kotlin.math.max

/**
 * What the listener does in Sonora, told to the service the song is from: a favorite, a song begun, a song heard
 * to its end. A favorite is told to Spotify, Tidal, YouTube Music, Deezer, Apple Music and the listener's own servers; a song begun or
 * heard only to the servers, which count plays. Each is sent in the order it happened, off the main thread. What Sonora itself keeps is never undone
 * because a service did not answer: a favorite or a song heard that could not be told for want of a network is
 * kept and told again later, and one the service refuses is logged and dropped.
 */
object WriteBack {
    private val io: ExecutorService = Executors.newSingleThreadExecutor()

    /** How many waiting tellings are kept, and for how long: a favorite from weeks ago is no longer worth sending. */
    private const val MOST = 200
    private const val KEPT = 14L * 24 * 60 * 60 * 1000

    /** Whether anything may be waiting. True until the kept list has been read once and found empty. */
    @Volatile
    private var waiting = true
    private var triedAt = 0L

    private fun told(source: String): Boolean =
        source == "spotify" || source == "tidal" || source == "youtube" || WebAccount.`is`(source) || MediaServer.own(source)

    private fun ready(app: Context, source: String): Boolean = when (source) {
        "spotify" -> SpotifyWeb.ready(app)
        "youtube" -> YouTubeAccount.signedIn(app)
        else -> MediaServer.ready(app, source)
    }

    /** Sends one telling. A service that is signed out is told nothing, and that is not a failure. */
    @Throws(Exception::class)
    private fun send(app: Context, what: String, track: Track, on: Boolean, length: Long) {
        if (!ready(app, track.source)) return
        if (what == "favorite") {
            if (track.source == "spotify") {
                SpotifyWeb.saved(app, track.id, on)
            } else if (track.source == "youtube") {
                YouTubeAccount.rate(track.id, on)
            } else if (WebAccount.`is`(track.source)) {
                WebMusic.favorite(app, track, on)
            } else {
                MediaServer.favorite(app, track, on)
            }
        } else {
            MediaServer.played(app, track, what == "finished", length)
        }
    }

    /** Whether a failure is the network's, or the service's of the moment, so that the same telling may go through later. */
    private fun passing(e: Exception): Boolean {
        if (e is UnknownHostException || e is SocketException || e is SocketTimeoutException ||
            e is ProtocolException || e is SSLException || e is InterruptedIOException || e is EOFException
        ) {
            return true
        }
        // The native side names its failures: these are the ones that are the moment's and not the account's.
        if (e is NativeBridge.RequestException) {
            return e.code == "sync_timeout" || e.code == "sync_network" || e.code == "sync_rate_limited" ||
                e.code == "sync_server_error"
        }
        if (e !is IOException) return false
        val said = e.message
        if (said == null || said == "unreachable") return true
        // An answer with a status is the service's own: only too busy, too slow or broken is worth another try.
        if (said.matches(Regex("HTTP \\d{3}\\b.*"))) return said.matches(Regex("HTTP (408|429|5\\d\\d)\\b.*"))
        // The app's own short words (rejected, expired, signed_out) are a service saying no; anything longer is the
        // network's wording for a connection that did not hold.
        return !said.matches(Regex("[a-z_ ]{1,24}"))
    }

    private fun kept(app: Context): JSONArray =
        try {
            JSONArray(app.getSharedPreferences("write_back", 0).getString("pending", "[]"))
        } catch (e: Exception) {
            JSONArray()
        }

    private fun keep(app: Context, pending: JSONArray) {
        waiting = pending.length() > 0
        app.getSharedPreferences("write_back", 0).edit().putString("pending", pending.toString()).apply()
    }

    /** Puts a telling by for later. A favorite replaces an earlier one waiting for the same song: only the last choice counts. */
    private fun later(app: Context, what: String, track: Track, on: Boolean, length: Long) {
        try {
            val pending = kept(app)
            val next = JSONArray()
            for (i in max(0, pending.length() - MOST + 1) until pending.length()) {
                val one = pending.optJSONObject(i) ?: continue
                if (what == "favorite" && one.optString("what") == "favorite" && one.optString("key") == track.key()) continue
                next.put(one)
            }
            next.put(
                JSONObject().put("what", what).put("key", track.key()).put("track", track.json()).put("on", on)
                    .put("length", length).put("at", System.currentTimeMillis()),
            )
            keep(app, next)
            Log.i("Sonora", "write back " + what + " " + track.source + " kept for later, " + next.length() + " waiting")
        } catch (e: Exception) {
            Log.w("Sonora", "write back keep " + e.javaClass.simpleName)
        }
    }

    /** A favorite that is told now makes one waiting for the same song pointless. */
    private fun supersede(app: Context, track: Track) {
        if (!waiting) return
        val pending = kept(app)
        val next = JSONArray()
        for (i in 0 until pending.length()) {
            val one = pending.optJSONObject(i)
            if (one != null && !(one.optString("what") == "favorite" && one.optString("key") == track.key())) next.put(one)
        }
        if (next.length() != pending.length()) keep(app, next)
    }

    /** Tells what is waiting, oldest first, and stops at the first that still cannot be told. Runs on the io thread. */
    private fun flush(app: Context) {
        if (!waiting) return
        val pending = kept(app)
        if (pending.length() == 0) {
            waiting = false
            return
        }
        var done = 0
        val now = System.currentTimeMillis()
        while (done < pending.length()) {
            val one = pending.optJSONObject(done)
            if (one != null) {
                try {
                    val track = Track.from(one.getJSONObject("track"))
                    val what = one.optString("what")
                    // One too old, or of a service no longer told or signed in to, is passed over and so dropped.
                    if (!(now - one.optLong("at") > KEPT || !told(track.source) || !ready(app, track.source))) {
                        send(app, what, track, one.optBoolean("on"), one.optLong("length"))
                        Log.i("Sonora", "write back " + what + " " + track.source + " told after waiting")
                    }
                } catch (e: Exception) {
                    if (passing(e)) break
                    Log.w("Sonora", "write back waiting one dropped " + SyncDiagnostics.code(e))
                }
            }
            done++
        }
        if (done == 0) return
        val left = JSONArray()
        for (i in done until pending.length()) left.put(pending.opt(i))
        keep(app, left)
    }

    private fun run(app: Context, what: String, track: Track, on: Boolean, length: Long, keeps: Boolean) {
        io.execute {
            if (what == "favorite") supersede(app, track)
            try {
                send(app, what, track, on, length)
                if (what == "favorite" && ready(app, track.source)) {
                    Log.i("Sonora", "write back favorite " + track.source + if (on) " told" else " taken back")
                }
                flush(app)
            } catch (e: Exception) {
                Log.w("Sonora", "write back " + what + " " + track.source + " " + SyncDiagnostics.code(e) + " (" + e.javaClass.simpleName + ")")
                if (keeps && passing(e)) later(app, what, track, on, length)
            }
        }
    }

    @JvmStatic
    fun favorite(context: Context, track: Track, on: Boolean) {
        if (!told(track.source)) return
        run(context.applicationContext, "favorite", track, on, 0, true)
    }

    /** A song begun is only worth telling while it plays, so it is never kept for later. */
    @JvmStatic
    fun started(context: Context, track: Track?) {
        if (track == null || !MediaServer.own(track.source)) return
        run(context.applicationContext, "started", track, false, 0, false)
    }

    @JvmStatic
    fun finished(context: Context, track: Track?, length: Long) {
        if (track == null || !MediaServer.own(track.source)) return
        run(context.applicationContext, "finished", track, false, if (length > 0) length else track.duration, true)
    }

    /** Tries what is waiting once more: when the app comes to the front, at most once a minute. */
    @JvmStatic
    fun retry(context: Context) {
        if (!waiting) return
        val now = SystemClock.elapsedRealtime()
        synchronized(WriteBack::class.java) {
            if (triedAt != 0L && now - triedAt < 60000) return
            triedAt = now
        }
        val app = context.applicationContext
        io.execute { flush(app) }
    }
}
