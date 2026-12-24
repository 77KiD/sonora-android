package org.sonora.personal.data.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.sonora.personal.data.Container
import org.sonora.personal.data.Pin
import org.sonora.personal.data.PinsRepository
import org.sonora.personal.data.Prefs

/** What the listener pinned to the sidebar, in the order pinned (the old `pins()`, `pinned()`, `pinFor()` and the
 *  store half of `togglePin()`). Kept as a JSON array of `{kind, key, title, playlist?}` under view/pins. */
internal class PrefsPinsRepository(private val c: Container) : PinsRepository {
    private val shown by lazy { MutableStateFlow(stored().map(::pinOf)) }

    override val pins: StateFlow<List<Pin>> get() = shown

    override fun pinned(kind: String, key: String): Boolean = pins.value.any { it.kind == kind && it.key == key }

    override fun toggle(pin: Pin): Boolean = synchronized(this) {
        // The list is written back from the objects as they were stored, so a pin keeps every field it came
        // with. A pin of the favorites from an earlier build is not among them and goes with this write.
        val before = stored()
        val kept = before.filterNot { it.optString("kind") == pin.kind && it.optString("key") == pin.key }
        val removed = kept.size != before.size
        val after = if (removed) kept else kept + written(pin)
        val list = JSONArray()
        for (entry in after) list.put(entry)
        c.settings.set(Prefs.Pins, list.toString())
        shown.value = after.map(::pinOf)
        !removed
    }

    /** The stored pins. Favorites have a row of their own in the sidebar, so a pin of them from an earlier build
     *  is passed over; a list that cannot be read is no pins. */
    private fun stored(): List<JSONObject> {
        val text = c.settings.get(Prefs.Pins)
        if (text.isEmpty()) return emptyList()
        val out = ArrayList<JSONObject>()
        try {
            val list = JSONArray(text)
            for (at in 0 until list.length()) {
                val entry = list.optJSONObject(at)
                if (entry != null && entry.optString("kind") != "favorites") out.add(entry)
            }
        } catch (ignored: JSONException) {
        }
        return out
    }

    private fun pinOf(entry: JSONObject): Pin = Pin(
        kind = entry.optString("kind"),
        key = entry.optString("key"),
        title = entry.optString("title"),
        playlist = entry.optJSONObject("playlist")?.let(::playlistOf),
    )

    /** A pin as it is stored. A playlist carries its whole card, which opens it when the playlist is no longer
     *  among the ones kept on the phone. */
    private fun written(pin: Pin): JSONObject {
        val entry = JSONObject()
        try {
            entry.put("kind", pin.kind).put("key", pin.key).put("title", pin.title)
            pin.playlist?.let { entry.put("playlist", it.card()) }
        } catch (ignored: JSONException) {
        }
        return entry
    }
}
