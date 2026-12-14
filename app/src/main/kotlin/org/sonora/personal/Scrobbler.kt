package org.sonora.personal

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Scrobbling to Last.fm, Libre.fm, ListenBrainz, Maloja and teal.fm, under the desktop's rules. What each
 * service is sent, and how, is the desktop's own code in the native library; this class follows playback,
 * times what was really heard, and keeps the listens a service could not take until it can.
 *
 * A play counts once half of the song, or four minutes of it, has been heard, with seeks left out; a song under
 * thirty seconds never counts; a station never does. A pause and resume keeps the play and its start time.
 * While a song plays the services that show it are told, and told again when it stops.
 */
object Scrobbler {
    @JvmField
    val SERVICES = arrayOf("lastfm", "librefm", "listenbrainz", "maloja", "tealfm")
    private const val PREFS = "scrobbling"

    /** The most listens kept for one service: past it the oldest go first. */
    private const val LIMIT = 2000

    /** How long a service is left alone after a failed attempt; each failure in a row doubles it, up to the longest. */
    private const val FIRST_WAIT = 60_000L
    private const val LONGEST_WAIT = 30 * 60_000L
    private val main = Handler(Looper.getMainLooper())

    /** One line of requests a service, so each hears what happened in the order it happened. */
    private val lines = ConcurrentHashMap<String, ExecutorService>()

    private fun line(service: String): ExecutorService = lines.computeIfAbsent(service) { Executors.newSingleThreadExecutor() }

    private var app: Context? = null

    // ---- Accounts --------------------------------------------------------------------------------
    /** The linked accounts as read once from the encrypted store; an empty object stands for none. */
    private val accounts = ConcurrentHashMap<String, JSONObject>()
    private val NONE = JSONObject()

    @JvmStatic
    fun account(context: Context, service: String): JSONObject? {
        var known = accounts[service]
        if (known == null) {
            known = NONE
            try {
                val saved = SecureStore(context, "scrobble_$service").read()
                if (saved != null) {
                    val read = JSONObject(saved)
                    if (!read.optString("session").isEmpty()) known = read
                }
            } catch (e: Exception) {
                Log.w("Sonora", "scrobble $service account unreadable (${e.javaClass.simpleName})")
            }
            accounts[service] = known
        }
        return if (known === NONE) null else known
    }

    @JvmStatic
    fun linked(context: Context, service: String): Boolean = account(context, service) != null

    /** What the account is called: its user name, or the server it lives on. */
    @JvmStatic
    fun name(context: Context, service: String): String = account(context, service)?.optString("name") ?: ""

    private fun prefs(context: Context): SharedPreferences = context.getSharedPreferences(PREFS, 0)

    @JvmStatic
    fun enabled(context: Context, service: String): Boolean = prefs(context).getBoolean("on_$service", true)

    @JvmStatic
    fun setEnabled(context: Context, service: String, on: Boolean) {
        prefs(context).edit().putBoolean("on_$service", on).apply()
        val c = context.applicationContext
        // A service switched off stops showing the song; one switched on is sent what waited for it.
        if (on) {
            line(service).execute { flush(c, service) }
        } else if (shown.remove(service)) {
            stopped(c, service)
        }
    }

    /** Whether a source's plays go to the linked services. Off for one that already scrobbles by itself, so no listen counts twice. */
    @JvmStatic
    fun scrobbles(context: Context, source: String?): Boolean = prefs(context).getBoolean("source_$source", true)

    @JvmStatic
    fun setScrobbles(context: Context, source: String?, on: Boolean) {
        prefs(context).edit().putBoolean("source_$source", on).apply()
    }

    /** Whether the service refused the account's API key the last time it was used. */
    @JvmStatic
    fun keyRefused(context: Context, service: String): Boolean = prefs(context).getBoolean("refused_$service", false)

    private fun live(context: Context, service: String): Boolean = linked(context, service) && enabled(context, service)

    @JvmStatic
    fun any(context: Context): Boolean = SERVICES.any { live(context, it) }

    @Throws(Exception::class)
    private fun keep(context: Context, service: String, account: JSONObject) {
        SecureStore(context, "scrobble_$service").save(account.toString())
        accounts[service] = account
        prefs(context).edit().putBoolean("on_$service", true).remove("refused_$service").apply()
        val c = context.applicationContext
        line(service).execute { flush(c, service) }
    }

    /** Unlinks a service: its account and the listens waiting for it are dropped. */
    @JvmStatic
    fun forget(context: Context, service: String) {
        val c = context.applicationContext
        if (shown.remove(service)) stopped(c, service)
        line(service).execute {
            SecureStore(c, "scrobble_$service").clear()
            accounts[service] = NONE
            prefs(c).edit().remove("on_$service").remove("refused_$service").apply()
            backlog(c, service).delete()
        }
        accounts[service] = NONE
    }

    // ---- Linking: these ask the service, so they are not for the main thread ------------------------
    @Throws(Exception::class)
    private fun ask(command: String, data: JSONObject): JSONObject = NativeBridge.INSTANCE.call(command, data)

    /** Last.fm and Libre.fm: the page to approve the link on, and the address that page goes to when it is approved. */
    @JvmStatic
    @Throws(Exception::class)
    fun begin(service: String, typed: JSONObject): JSONObject = ask("scrobble_begin", JSONObject(typed.toString()).put("service", service))

    /** Last.fm and Libre.fm: trades the token the approval page came back with for the account, and keeps it. */
    @JvmStatic
    @Throws(Exception::class)
    fun finish(context: Context, service: String, typed: JSONObject, token: String?) {
        keep(
            context, service,
            ask("scrobble_session", JSONObject(typed.toString()).put("service", service).put("token", token)).getJSONObject("account"),
        )
    }

    /** The other services: checks what was typed with the service and keeps the account it makes. */
    @JvmStatic
    @Throws(Exception::class)
    fun connect(context: Context, service: String, typed: JSONObject) {
        keep(context, service, ask("scrobble_connect", JSONObject(typed.toString()).put("service", service)).getJSONObject("account"))
    }

    /** How many listens one request to a service carries. */
    private fun batch(service: String): Int = if (service == "lastfm" || service == "listenbrainz") 50 else 1

    // ---- The play: all of this runs on the main thread ----------------------------------------------
    private var key: String? = null
    private var play: JSONObject? = null
    private var source: String? = null

    /** How long the play has sounded before the stretch now running, and when that stretch began (0 while silent). */
    private var listened = 0L
    private var since = 0L
    private var position = 0L
    private var checked = 0L
    private val sent = HashSet<String>()

    /** The services showing the song as playing now. */
    private val shown: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** What a song is to a service. A song with no artist or no title cannot be sent anywhere. */
    private fun listen(track: Track, at: Long): JSONObject? {
        try {
            // Trimmed as Java's String.trim does: of what is at or under a space.
            val artist = track.artist.trim { it <= ' ' }
            val title = track.title.trim { it <= ' ' }
            if (artist.isEmpty() || title.isEmpty()) return null
            val o = JSONObject().put("artist", artist).put("title", title).put("album", track.album.trim { it <= ' ' })
                .put("duration", maxOf(0L, track.duration)).put("at", at)
            // Where it played, when that is a public streaming service and not a file or the listener's own server.
            val id = track.id
            when (track.source) {
                "youtube" -> o.put(
                    "source",
                    JSONObject().put("domain", "music.youtube.com").put("name", "YouTube Music")
                        .put("url", "https://music.youtube.com/watch?v=$id").put("youtube", id),
                )
                "spotify" -> {
                    val bare = if (id.startsWith("spotify:track:")) id.substring(14) else id
                    if (bare.matches(Regex("[A-Za-z0-9]+"))) {
                        o.put(
                            "source",
                            JSONObject().put("domain", "spotify.com").put("name", "Spotify")
                                .put("url", "https://open.spotify.com/track/$bare").put("spotify", true),
                        )
                    }
                }
                "tidal" -> if (id.matches(Regex("\\d+"))) {
                    o.put("source", JSONObject().put("domain", "tidal.com").put("name", "TIDAL").put("url", "https://tidal.com/browse/track/$id"))
                }
                "deezer" -> if (id.matches(Regex("\\d+"))) {
                    o.put("source", JSONObject().put("domain", "deezer.com").put("name", "Deezer").put("url", "https://www.deezer.com/track/$id"))
                }
            }
            return o
        } catch (e: Exception) {
            return null
        }
    }

    private fun muted(context: Context): Boolean {
        val source = source
        return source != null && source != "local" && !scrobbles(context, source)
    }

    /**
     * A song starts. One taken up again where it was (`from` past its start) is the same play, timed from when it
     * really began; anything else is a new one, and the play before it stops showing.
     */
    @JvmStatic
    @Suppress("EXPOSED_PARAMETER_TYPE") // Track is still a Java class only its package sees.
    fun began(context: Context, track: Track?, from: Long) {
        val c = context.applicationContext
        app = c
        if (track == null) return
        if (track.key() == key && from > 0) return
        end(c)
        // A station's song is only what its note says, so no service hears of it.
        val played: String = track.source
        if (played == Radio.SOURCE || !NativeBridge.INSTANCE.available) return
        key = track.key()
        source = played
        play = listen(track, System.currentTimeMillis())
        listened = 0
        since = 0
        position = maxOf(0L, from)
        checked = 0
        sent.clear()
    }

    /** The song stopped for good, or another takes its place. */
    @JvmStatic
    fun ended(context: Context) {
        end(context.applicationContext)
    }

    private fun end(context: Context) {
        hide(context)
        key = null
        play = null
        source = null
        listened = 0
        since = 0
        sent.clear()
    }

    /** A seek landed: the services that show the song hear where it is now. */
    @JvmStatic
    fun moved(context: Context, at: Long) {
        position = at
        if (play != null && since != 0L) show(context.applicationContext)
    }

    /** Called as playback ticks: times what is heard, and sends the play to each service once it has earned it. */
    @JvmStatic
    @Suppress("EXPOSED_PARAMETER_TYPE") // Track is still a Java class only its package sees.
    fun tick(context: Context, current: Track?, playing: Boolean, at: Long, duration: Long) {
        val play = play
        if (play == null || key == null) return
        val c = context.applicationContext
        val ours = current != null && current.key() == key
        val sounding = ours && playing
        val now = SystemClock.elapsedRealtime()
        if (ours) position = at
        if (sounding && since == 0L) {
            since = now
            show(c)
        } else if (!sounding && since != 0L) {
            listened += now - since
            since = 0
            hide(c)
        }
        if (!sounding) return
        // The length the player found is the song's own; the library's may be rounded or missing.
        try {
            if (duration > 0 && play.optLong("duration") != duration && sent.isEmpty()) play.put("duration", duration)
        } catch (ignored: Exception) {
        }
        val played = listened + now - since
        val length = play.optLong("duration")
        // Nothing has earned it before half the song, less the slack at its end, or four minutes; past that each service's own rule is asked.
        if (length < 30_000 || (played < 240_000 && played * 2 < length - 6_000) || now - checked < 2000) return
        checked = now
        if (muted(c)) return
        if (SERVICES.none { it !in sent && live(c, it) }) return
        try {
            val earned = ask("scrobble_earned", JSONObject().put("play", play).put("played", played)).getJSONArray("earned")
            for (i in 0 until earned.length()) {
                val service = earned.getString(i)
                if (sent.contains(service) || !live(c, service)) continue
                sent.add(service)
                val heard = JSONObject(play.toString())
                line(service).execute {
                    push(c, service, heard)
                    flush(c, service)
                }
            }
        } catch (e: Exception) {
            Log.w("Sonora", "scrobble earned " + SyncDiagnostics.code(e))
        }
    }

    private fun show(context: Context) {
        val play = play
        if (play == null || muted(context)) return
        for (service in SERVICES) {
            if (!live(context, service)) continue
            val account = account(context, service) ?: continue
            shown.add(service)
            try {
                val data = JSONObject().put("service", service).put("account", account).put("play", JSONObject(play.toString()))
                    .put("position", maxOf(0L, position))
                line(service).execute {
                    try {
                        ask("scrobble_playing", data)
                    } catch (e: Exception) {
                        Log.w("Sonora", "scrobble $service now playing ${SyncDiagnostics.code(e)}")
                    }
                }
            } catch (ignored: Exception) {
            }
        }
    }

    private fun hide(context: Context) {
        for (service in ArrayList(shown)) {
            shown.remove(service)
            stopped(context, service)
        }
    }

    private fun stopped(context: Context, service: String) {
        val account = account(context, service) ?: return
        line(service).execute {
            try {
                ask("scrobble_stopped", JSONObject().put("service", service).put("account", account))
            } catch (e: Exception) {
                Log.w("Sonora", "scrobble $service stopped ${SyncDiagnostics.code(e)}")
            }
        }
    }

    // ---- The listens waiting to be sent: each service's are touched on its own line only --------------
    private fun backlog(context: Context, service: String): File = File(context.filesDir, "scrobble-$service.json")

    private fun waiting(context: Context, service: String): JSONArray = try {
        val file = backlog(context, service)
        if (file.isFile) JSONArray(String(Files.readAllBytes(file.toPath()), Charsets.UTF_8)) else JSONArray()
    } catch (e: Exception) {
        JSONArray()
    }

    private fun keepWaiting(context: Context, service: String, plays: JSONArray) {
        val file = backlog(context, service)
        if (plays.length() == 0) {
            file.delete()
            return
        }
        try {
            val part = File(file.path + ".part")
            Files.write(part.toPath(), plays.toString().toByteArray(Charsets.UTF_8))
            if (!part.renameTo(file)) {
                file.delete()
                part.renameTo(file)
            }
        } catch (e: Exception) {
            Log.w("Sonora", "scrobble $service backlog not kept (${e.javaClass.simpleName})")
        }
    }

    private fun push(context: Context, service: String, heard: JSONObject) {
        val plays = waiting(context, service)
        val next = JSONArray()
        for (i in maxOf(0, plays.length() - LIMIT + 1) until plays.length()) next.put(plays.opt(i))
        next.put(heard)
        keepWaiting(context, service, next)
    }

    private val failures = HashMap<String, Int>()
    private val heldUntil = HashMap<String, Long>()

    /** Sends what waits for a service, oldest first, a request's worth at a time. A failure that may pass keeps the rest for later. */
    private fun flush(context: Context, service: String) {
        while (live(context, service) && NativeBridge.INSTANCE.available) {
            val plays = waiting(context, service)
            if (plays.length() == 0) return
            val count = minOf(batch(service), plays.length())
            var dropped = false
            try {
                val some = JSONArray()
                for (i in 0 until count) some.put(plays.get(i))
                ask("scrobble_submit", JSONObject().put("service", service).put("account", account(context, service)).put("plays", some))
                Log.i("Sonora", "scrobble $service sent $count, ${plays.length() - count} waiting")
                if (keyRefused(context, service)) prefs(context).edit().remove("refused_$service").apply()
            } catch (e: Exception) {
                val code = SyncDiagnostics.code(e)
                // The service will never take these listens, so sending them again cannot help.
                if (code == "scrobble_rejected") {
                    dropped = true
                    Log.w("Sonora", "scrobble $service refused $count listens for good")
                } else {
                    if (code == "scrobble_key_refused") prefs(context).edit().putBoolean("refused_$service", true).apply()
                    val failed = synchronized(failures) { failures.merge(service, 1, Int::plus)!! }
                    val wait = minOf(LONGEST_WAIT, FIRST_WAIT shl minOf(10, failed - 1))
                    synchronized(heldUntil) { heldUntil[service] = SystemClock.elapsedRealtime() + wait }
                    Log.w("Sonora", "scrobble $service $code, ${plays.length()} waiting, again in ${wait / 1000}s")
                    main.postDelayed({ line(service).execute { flush(context, service) } }, wait)
                    return
                }
            }
            synchronized(failures) { failures.remove(service) }
            val left = JSONArray()
            for (i in count until plays.length()) left.put(plays.opt(i))
            keepWaiting(context, service, left)
            if (dropped && left.length() == 0) return
        }
    }

    /** Tries what is waiting once more, when the app comes to the front, unless a service is being left alone after a failure. */
    @JvmStatic
    fun retry(context: Context) {
        val c = context.applicationContext
        val now = SystemClock.elapsedRealtime()
        for (service in SERVICES) {
            if (!live(c, service) || !backlog(c, service).isFile) continue
            val until = synchronized(heldUntil) { heldUntil[service] }
            if (until != null && now < until) continue
            line(service).execute { flush(c, service) }
        }
    }
}
