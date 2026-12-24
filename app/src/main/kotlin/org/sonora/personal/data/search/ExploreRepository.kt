package org.sonora.personal.data.search

import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.sonora.personal.R
import org.sonora.personal.data.Container
import org.sonora.personal.data.FeedSection
import org.sonora.personal.data.Genre
import org.sonora.personal.data.UiText
import org.sonora.personal.data.core.engine
import org.sonora.personal.data.core.sectionOf
import org.sonora.personal.data.core.why
import org.sonora.personal.data.plain
import org.sonora.personal.data.text

/** One mood or genre tile: what it opens, and the colour YouTube Music gives it (its stripe). */
@Immutable
data class ExploreTile(val genre: Genre, val color: Color)

/** A heading of the search page's tiles ("Moods & moments", "Genres", or another as sent) and its tiles. */
@Immutable
data class ExploreSection(val title: UiText, val tiles: List<ExploreTile>)

/** A genre page's shelves, each cut to its first 24 items. empty = the answer held no section at all (the page
 *  then says there are no results); a section with nothing to show takes no place and leaves no note. */
@Immutable
data class GenreShelves(val sections: List<FeedSection>, val empty: Boolean)

/** YouTube Music's moods and genres (exploreTiles) and the shelves under one of them (openGenre), main-2 §1.18. */
interface ExploreRepository {
    /** The tiles of the search page; null when they could not be read. */
    suspend fun genres(): List<ExploreSection>?
    /** The shelves of the genre page; null when they could not be read. */
    suspend fun genre(genre: Genre): GenreShelves?
}

val Container.explore: ExploreRepository get() = single(ExploreRepository::class) { EngineExploreRepository(it) }

/** A shelf can hold fifty playlists; the first two dozen are drawn. */
private const val SHELF_ITEMS = 24

/** The stripe of a tile YouTube gives no colour. */
private const val NO_COLOUR = 0xff888888L

internal class EngineExploreRepository(private val c: Container) : ExploreRepository {

    override suspend fun genres(): List<ExploreSection>? = withContext(c.scopes.io) {
        val found = try {
            c.engine.youtube.genres()
        } catch (e: Exception) {
            Log.w("Sonora", "youtube genres " + why(e))
            null
        }
        if (found == null) null else sectionsOf(found.optJSONArray("sections"))
    }

    private fun sectionsOf(sections: JSONArray?): List<ExploreSection> {
        val out = ArrayList<ExploreSection>()
        if (sections == null) return out
        for (s in 0 until sections.length()) {
            val section = sections.optJSONObject(s) ?: continue
            val items = section.optJSONArray("items")
            if (items == null || items.length() == 0) continue
            val title = section.optString("title")
            val tiles = ArrayList<ExploreTile>(items.length())
            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i) ?: continue
                // The colour is opaque whatever alpha YouTube sends.
                val argb = item.optLong("color", NO_COLOUR).toInt() or 0xff000000.toInt()
                tiles.add(ExploreTile(Genre(item.optString("title"), item.toString()), Color(argb)))
            }
            out.add(ExploreSection(headingOf(title), tiles))
        }
        return out
    }

    /** The two headings YouTube Music sends in English are shown in the app's language. */
    private fun headingOf(title: String): UiText = when (title) {
        "Moods & moments" -> text(R.string.explore_moods)
        "Genres" -> text(R.string.explore_genres)
        else -> plain(title)
    }

    override suspend fun genre(genre: Genre): GenreShelves? = withContext(c.scopes.io) {
        try {
            val item = JSONObject(genre.json)
            val found = c.engine.youtube.genre(item.optString("id"), item.optString("params")).optJSONArray("sections")
            if (found == null) {
                null
            } else {
                val shelves = ArrayList<FeedSection>(found.length())
                for (s in 0 until found.length()) {
                    val section = found.getJSONObject(s)
                    val items = section.optJSONArray("items")
                    while (items != null && items.length() > SHELF_ITEMS) items.remove(items.length() - 1)
                    sectionOf(section)?.let(shelves::add)
                }
                GenreShelves(shelves, found.length() == 0)
            }
        } catch (e: Exception) {
            Log.w("Sonora", "youtube genre " + why(e))
            null
        }
    }
}
