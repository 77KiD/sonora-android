package org.sonora.personal.data.collections

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.Immutable
import java.util.Calendar
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.sonora.personal.data.Container
import org.sonora.personal.data.Playlist
import org.sonora.personal.data.core.engine
import org.sonora.personal.data.core.playlistOf
import org.sonora.personal.data.core.why

/** RELEASE_MONTHS: how far back the releases go. */
private const val RELEASE_MONTHS = 6
/** RELEASES_SHOWN: how many cards the row holds at most. */
const val RELEASES_SHOWN = 20
/** RELEASES_KEPT: how long a reading is kept before it is read again. */
private const val RELEASES_KEPT = 12 * 60 * 60 * 1000L
/** A reading that left artists unread is kept for half an hour only. */
private const val PARTLY_KEPT = 30 * 60 * 1000L
/** After a reading that left artists unread, none starts again for ten minutes. */
private const val MISSED_WAIT = 10 * 60 * 1000L
/** How many artists one call asks about. */
private const val BATCH = 8

/** A new release as a card: it opens as a playlist card does. */
@Immutable
data class Release(val playlist: Playlist, val title: String, val artist: String, val day: String, val artwork: String)

/** What the row of new releases shows. [count] is how many of the releases held the row may show (at most
 *  RELEASES_SHOWN); [releases] are those of them that could be read, newest first. */
@Immutable
data class ReleasesState(val count: Int = 0, val releases: List<Release> = emptyList(), val reading: Boolean = false)

/** newReleases, fillReleases and readReleases of main 0.15.0: the newest releases of the artists followed on
 *  YouTube Music, as the desktop lists them. The reading is kept for half a day in the preferences file
 *  "youtube_releases" (artists, releases, read_at, byte for byte as before); past that, or for another set of
 *  artists, it is read again, eight artists at a time. Everything here runs on the main thread except the calls
 *  to YouTube Music, as the old fields were only touched there. */
class ReleasesRepository(private val c: Container) {
    private val kept: SharedPreferences by lazy { c.app.getSharedPreferences("youtube_releases", Context.MODE_PRIVATE) }

    /** The releases shown, newest first, and for which followed artists; whether a reading is under way; and when
     *  a reading last left artists unread. */
    private var releases: JSONArray? = null
    private var releasesWho = ""
    private var releasesReading = false
    private var releasesMissed = 0L
    /** The artists of the set shown, for a reading of them once one of another set ends. */
    private var releasesIds: List<String>? = null

    private val current = MutableStateFlow(ReleasesState())
    val state: StateFlow<ReleasesState> = current.asStateFlow()

    /** newReleases(): called each time the Artists page shows the artists followed on YouTube Music, with the
     *  ids of every one of them. Only channels ("UC...") count. A set that differs from the one shown drops what
     *  was shown and takes the reading kept of it, if there is one; a reading that is stale starts again. */
    fun show(followedIds: List<String>) {
        val ids = followedIds.filter { it.startsWith("UC") }
        if (ids.isEmpty()) return
        // The same artists in another order are the same set.
        val who = Integer.toHexString(ids.sorted().joinToString(",").hashCode())
        // Other artists followed, or another account: what was shown is of them no more.
        if (who != releasesWho) {
            releasesWho = who
            releasesIds = ids
            releases = null
            releasesMissed = 0
            if (who == kept.getString("artists", "")) {
                try {
                    releases = JSONArray(kept.getString("releases", "[]") ?: "[]")
                } catch (ignored: JSONException) {
                }
            }
            publish()
        }
        val stale = who != kept.getString("artists", "") ||
            System.currentTimeMillis() - kept.getLong("read_at", 0) > RELEASES_KEPT
        if (stale && !releasesReading &&
            (releasesMissed == 0L || SystemClock.elapsedRealtime() - releasesMissed > MISSED_WAIT)
        ) {
            readReleases(ids, who)
        }
    }

    /** Reads the releases again. What is shown stays until the reading ends, and an artist it could not read
     *  keeps the releases read of them before; with nothing shown yet, the row fills as the reading goes. A
     *  reading that left some unread is kept for half an hour only, and one that read nobody is not kept at all. */
    private fun readReleases(ids: List<String>, who: String) {
        releasesReading = true
        publish()
        val before = releases
        val filling = before == null || before.length() == 0
        val from = Calendar.getInstance()
        from.add(Calendar.MONTH, -RELEASE_MONTHS)
        val since = String.format(
            Locale.ROOT, "%04d-%02d-%02d",
            from.get(Calendar.YEAR), from.get(Calendar.MONTH) + 1, from.get(Calendar.DAY_OF_MONTH),
        )
        c.scopes.app.launch {
            val found = ArrayList<JSONObject>()
            val placed = HashSet<String>()
            val unread = HashSet<String>()
            for (at in ids.indices step BATCH) {
                val batch = ids.subList(at, minOf(ids.size, at + BATCH))
                withContext(c.scopes.io) {
                    try {
                        val answer = c.engine.youtube.releases(JSONArray(batch), since)
                        val missed = answer.optJSONArray("failed")
                        if (missed != null) for (i in 0 until missed.length()) unread.add(missed.optString(i))
                        val got = answer.optJSONArray("releases")
                        // Only a release whose day is known is listed, as on the desktop: a year alone cannot be
                        // placed. A release by two artists followed is in both their lists, and shown once.
                        if (got != null) {
                            for (i in 0 until got.length()) {
                                val r = got.optJSONObject(i) ?: continue
                                if (r.optString("day").isNotEmpty() && placed.add(r.optString("id"))) found.add(r)
                            }
                        }
                    } catch (e: Exception) {
                        unread.addAll(batch)
                        Log.w("Sonora", "youtube releases " + why(e))
                    }
                }
                val last = at + BATCH >= ids.size
                if (!last && !filling) continue
                val sorted = ArrayList<JSONObject>(found)
                if (last && before != null) {
                    for (i in 0 until before.length()) {
                        val r = before.optJSONObject(i) ?: continue
                        if (unread.contains(r.optString("artistId")) && placed.add(r.optString("id"))) sorted.add(r)
                    }
                }
                sorted.sortWith { a, b -> b.optString("day").compareTo(a.optString("day")) }
                take(JSONArray(sorted), last, who, nobody = unread.size >= ids.size, some = unread.isNotEmpty(), filling)
            }
            Log.i("Sonora", "new releases: " + found.size + " from " + ids.size + " artists, " + unread.size + " unread")
        }
    }

    /** What the old answer did on the main thread after a batch: the row fills, and the last batch ends the reading. */
    private fun take(now: JSONArray, last: Boolean, who: String, nobody: Boolean, some: Boolean, filling: Boolean) {
        if (last) releasesReading = false
        try {
            // The artists followed changed while it read: what it found is of the others, which are read now.
            if (who != releasesWho) {
                val others = releasesIds
                if (last && others != null) readReleases(others, releasesWho)
                return
            }
            if (last && some) releasesMissed = SystemClock.elapsedRealtime()
            if (last && nobody && !filling) return
            releases = now
            if (last && !nobody) {
                kept.edit()
                    .putString("artists", who)
                    .putString("releases", now.toString())
                    .putLong("read_at", System.currentTimeMillis() - (if (some) RELEASES_KEPT - PARTLY_KEPT else 0L))
                    .apply()
            }
        } finally {
            publish()
        }
    }

    private fun publish() {
        val held = releases
        val count = if (held == null) 0 else minOf(RELEASES_SHOWN, held.length())
        val out = ArrayList<Release>(count)
        for (at in 0 until count) {
            val r = held?.optJSONObject(at) ?: continue
            out.add(Release(playlistOf(r), r.optString("title"), r.optString("artist"), r.optString("day"), r.optString("artwork")))
        }
        current.value = ReleasesState(count, out, releasesReading)
    }
}
