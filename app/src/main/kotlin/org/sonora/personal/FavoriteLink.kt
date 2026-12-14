// Track and Library are still package-private Java classes in this pass, and a public Kotlin function may not name
// one. The functions here stay public all the same, as Java callers need them; this goes once those are Kotlin.
@file:Suppress("EXPOSED_PARAMETER_TYPE")

package org.sonora.personal

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.max

/**
 * Keeps favorites in step with the paired computer as they change, without being asked to.
 *
 * A song liked or unliked here is told to the computer at once, and kept for later while the computer cannot be
 * reached. What changed there is taken over here whenever the computer says its liked songs changed, and once each
 * time it is reached. A song is only ever taken out here when the computer held it the last time and no longer
 * does, and only a few at a time: a list that came back empty or far shorter is a library that is not read in yet,
 * not that many songs unliked.
 */
object FavoriteLink {
    private val io: ExecutorService = Executors.newSingleThreadExecutor()

    /** How many changes wait for the computer at most. */
    private const val HELD = 200

    /** How many songs one answer of the computer takes out here at most. */
    private const val MOST = 10

    /** The computer lists no more liked songs than this, so a list this long says nothing of what is missing. */
    private const val LISTED = 2000

    /** How long a song changed here is not changed back by what the computer still says of it. */
    private const val SETTLING = 120000L

    /** When each song was last changed here, by its key. */
    private val touched = HashMap<String, Long>()

    private fun kept(context: Context): SharedPreferences = context.getSharedPreferences("desktop_favorites", 0)

    /** A song became a favorite here, or stopped being one. */
    @JvmStatic
    fun told(context: Context, track: Track, on: Boolean) {
        val app = context.applicationContext
        val link = DesktopLink.link(track)
        if (link == null || !DesktopLink.paired(app)) return
        synchronized(touched) { touched[track.key()] = SystemClock.elapsedRealtime() }
        io.execute {
            hold(app, track, link, on)
            send(app)
        }
    }

    /**
     * Takes over what changed on the computer, after telling it what still waits. `moved` runs when favorites
     * here changed.
     */
    @JvmStatic
    fun sync(context: Context, library: Library, moved: Runnable) {
        val app = context.applicationContext
        if (!DesktopLink.paired(app)) return
        io.execute {
            send(app)
            try {
                if (pull(app, library)) moved.run()
            } catch (unreachable: Exception) {
            }
        }
    }

    /** Forgets what waits and what the computer held, as the pairing ends. */
    @JvmStatic
    fun forget(context: Context) {
        val app = context.applicationContext
        io.execute { kept(app).edit().clear().apply() }
    }

    private fun hold(app: Context, track: Track, link: String, on: Boolean) {
        try {
            val waiting = JSONArray(kept(app).getString("waiting", "[]"))
            val next = JSONArray()
            // The last word on a song is the only one worth sending.
            for (i in max(0, waiting.length() - HELD + 1) until waiting.length()) {
                val held = waiting.getJSONObject(i)
                if (held.optString("link") != link) next.put(held)
            }
            next.put(JSONObject().put("link", link).put("on", on).put("track", track.json()))
            kept(app).edit().putString("waiting", next.toString()).apply()
        } catch (ignored: Exception) {
        }
    }

    /** Sends what waits, oldest first, and stops at the first one the computer cannot be reached for. */
    private fun send(app: Context) {
        try {
            val waiting = JSONArray(kept(app).getString("waiting", "[]"))
            var sent = 0
            while (sent < waiting.length()) {
                val held = waiting.getJSONObject(sent)
                try {
                    DesktopLink.favoriteThere(
                        app,
                        Track.from(held.getJSONObject("track")),
                        held.getString("link"),
                        held.getBoolean("on"),
                    )
                } catch (e: DesktopLink.Refused) {
                    if (e.why == "unreachable" || e.why == "refused" || e.why == "locked" || e.why == "unpaired") break
                }
                sent++
            }
            if (sent == 0) return
            val left = JSONArray()
            for (i in sent until waiting.length()) left.put(waiting.get(i))
            kept(app).edit().putString("waiting", left.toString()).apply()
        } catch (ignored: Exception) {
        }
    }

    /**
     * Brings favorites here in step with the computer's liked songs of its current service, and says whether any
     * changed.
     */
    @Throws(IOException::class)
    private fun pull(app: Context, library: Library): Boolean {
        val source = arrayOfNulls<String>(1)
        val liked = DesktopLink.listed(app, "favorites", source)
        val service = source[0]
        if (service == null || liked.isEmpty()) return false
        val now = SystemClock.elapsedRealtime()
        val settling = HashSet<String>()
        synchronized(touched) {
            touched.values.removeIf { at -> now - at > SETTLING }
            settling.addAll(touched.keys)
        }
        try {
            val waiting = JSONArray(kept(app).getString("waiting", "[]"))
            for (i in 0 until waiting.length()) {
                settling.add(Track.from(waiting.getJSONObject(i).getJSONObject("track")).key())
            }
        } catch (ignored: Exception) {
        }
        val there = HashSet<String>()
        val fresh = ArrayList<Track>()
        for (track in liked) {
            there.add(track.key())
            if (!settling.contains(track.key())) fresh.add(track)
        }
        var changed = library.addFavorites(fresh) > 0
        val before = kept(app).getStringSet("held_$service", null)
        var next: MutableSet<String> = there
        if (before != null) {
            val gone = ArrayList<String>()
            for (key in before) {
                if (!there.contains(key) && !settling.contains(key)) gone.add(key)
            }
            if (liked.size >= LISTED) {
                next = HashSet(before)
                next.addAll(there)
            } else if (!gone.isEmpty() && gone.size <= MOST) {
                // `or`, not `||`: the songs are dropped whether or not any were added.
                changed = changed or (library.dropFavorites(gone) > 0)
            }
        }
        kept(app).edit().putStringSet("held_$service", next).apply()
        return changed
    }
}
