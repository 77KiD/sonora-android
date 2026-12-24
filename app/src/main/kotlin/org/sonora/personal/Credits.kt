package org.sonora.personal

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import kotlin.math.abs

/**
 * Who played on, wrote and produced a song, from MusicBrainz, the open music encyclopedia. A song is looked up
 * by its title and its first artist, since few services say more of it than that, so the sheet names the
 * recording it was matched to: a common title can match another artist's song of the same name.
 * MusicBrainz asks for no more than one call a second and to be told who is calling.
 */
object Credits {
    private const val API = "https://musicbrainz.org/ws/2"
    private const val AGENT = "SonoraPersonal/0.8 (Android music player)"
    private var last = 0L

    @JvmStatic
    @Synchronized
    @Throws(Exception::class)
    private fun get(path: String): JSONObject {
        // A busy MusicBrainz says so and asks to be tried again later, which it is, twice, each after a longer wait.
        var attempt = 0
        while (true) {
            val wait = last + 1100 + attempt * 2000L - System.currentTimeMillis()
            if (wait > 0) Thread.sleep(wait)
            try {
                val answer = JSONObject(
                    Http.request(API + path, null, null, mapOf("User-Agent" to AGENT, "Accept" to "application/json")),
                )
                if (!answer.has("error")) return answer
                if (attempt >= 2) throw IOException("refused")
            } catch (busy: IOException) {
                if (attempt >= 2) throw busy
            } catch (busy: JSONException) {
                if (attempt >= 2) throw busy
            } finally {
                last = System.currentTimeMillis()
            }
            attempt++
        }
    }

    /** A title without what a service adds to it: "(Remastered 2011)", "[Live]", " - Single Version". */
    private fun plain(title: String): String {
        var t = title.replace(Regex("\\s*[\\(\\[（【][^\\)\\]）】]*[\\)\\]）】]\\s*"), " ").trim { it <= ' ' }
        val dash = t.indexOf(" - ")
        if (dash > 0) t = t.substring(0, dash).trim { it <= ' ' }
        return if (t.isEmpty()) title.trim { it <= ' ' } else t
    }

    private fun quote(text: String): String = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    @Throws(Exception::class)
    private fun add(out: JSONArray, seen: MutableSet<String>, type: String, attributes: JSONArray?, name: String) {
        if (name.isEmpty() || type.isEmpty()) return
        val section = when (type) {
            "instrument", "vocal", "performer", "conductor", "performing orchestra", "chorus master", "concertmaster" ->
                "performance"
            "composer", "lyricist", "writer", "librettist", "arranger", "orchestrator", "instrument arranger",
            "vocal arranger", "translator" -> "writing"
            "producer", "engineer", "mix", "recording", "mastering", "programming", "audio", "sound", "editor", "balance",
            "mix-DJ", "remixer" -> "production"
            else -> "other"
        }
        val detail = StringBuilder()
        if (attributes != null) {
            for (i in 0 until attributes.length()) {
                val one = attributes.optString(i)
                if (one.isEmpty()) continue
                if (detail.isNotEmpty()) detail.append(", ")
                detail.append(one)
            }
        }
        val role = when {
            detail.isEmpty() -> type
            type == "instrument" || type == "vocal" -> detail.toString()
            else -> "$type ($detail)"
        }
        if (seen.add("$section|$name|$role")) {
            out.put(JSONObject().put("section", section).put("name", name).put("role", role))
        }
    }

    @Throws(Exception::class)
    private fun rows(recording: JSONObject): JSONArray {
        val out = JSONArray()
        val relations = recording.optJSONArray("relations")
        val seen: MutableSet<String> = LinkedHashSet()
        if (relations != null) {
            for (i in 0 until relations.length()) {
                val r = relations.optJSONObject(i) ?: continue
                val artist = r.optJSONObject("artist")
                val work = r.optJSONObject("work")
                if (artist != null) add(out, seen, r.optString("type"), r.optJSONArray("attributes"), artist.optString("name"))
                // Who wrote a song is kept with the work the recording is a performance of.
                val inner = work?.optJSONArray("relations")
                if (inner != null) {
                    for (k in 0 until inner.length()) {
                        val w = inner.optJSONObject(k)
                        val by = w?.optJSONObject("artist")
                        if (w != null && by != null) {
                            add(out, seen, w.optString("type"), w.optJSONArray("attributes"), by.optString("name"))
                        }
                    }
                }
            }
        }
        return out
    }

    private fun label(recording: JSONObject): String {
        val names = StringBuilder()
        val credit = recording.optJSONArray("artist-credit")
        if (credit != null) {
            for (i in 0 until credit.length()) {
                val one = credit.optJSONObject(i)
                if (one != null) names.append(one.optString("name")).append(one.optString("joinphrase"))
            }
        }
        return recording.optString("title") + if (names.isEmpty()) "" else " — $names"
    }

    /** `matched` names the recording found, or is empty when none was; `rows` are its credits, each a section, a name and a role. */
    @JvmStatic
    @Throws(Exception::class)
    fun find(track: Track): JSONObject {
        var artist = track.artist.trim { it <= ' ' }
        val comma = artist.indexOf(", ")
        if (comma > 0) artist = artist.substring(0, comma)
        if (artist.endsWith(" - Topic")) artist = artist.substring(0, artist.length - 8)
        val query = "recording:" + quote(plain(track.title)) + if (artist.isEmpty()) "" else " AND artist:" + quote(artist)
        val found = get("/recording?fmt=json&limit=8&query=" + URLEncoder.encode(query, "UTF-8")).optJSONArray("recordings")
        val candidates = ArrayList<JSONObject>()
        if (found != null) {
            for (i in 0 until found.length()) {
                val one = found.optJSONObject(i)
                if (one != null && one.optInt("score") >= 85 && one.optString("id").matches(Regex("[0-9a-f-]{36}"))) {
                    candidates.add(one)
                }
            }
        }
        // Of several recordings of one song, the one as long as the song at hand is the likeliest to be it.
        if (track.duration > 0) {
            candidates.sortWith(
                Comparator.comparingLong { one ->
                    if (one.optLong("length") > 0) abs(one.optLong("length") - track.duration) / 3000 else Long.MAX_VALUE / 2
                },
            )
        }
        val out = JSONObject().put("matched", "").put("rows", JSONArray())
        var i = 0
        while (i < candidates.size && i < 3) {
            val full = get(
                "/recording/" + candidates[i].optString("id") +
                    "?fmt=json&inc=artist-credits+artist-rels+work-rels+work-level-rels",
            )
            val rows = rows(full)
            if (i == 0 || rows.length() > 0) out.put("matched", label(full)).put("rows", rows)
            if (rows.length() > 0) break
            i++
        }
        return out
    }
}
