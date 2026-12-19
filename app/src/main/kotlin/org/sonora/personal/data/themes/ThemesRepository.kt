package org.sonora.personal.data.themes

import android.content.Context
import android.util.Log
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.sonora.personal.R
import org.sonora.personal.Themes
import org.sonora.personal.data.Container
import org.sonora.personal.data.Outcome
import org.sonora.personal.data.text

/** The ids of the three themes that are not files (Themes.SYSTEM, DARK, LIGHT). */
object ThemeIds {
    const val SYSTEM = Themes.SYSTEM
    const val DARK = Themes.DARK
    const val LIGHT = Themes.LIGHT
}

/** One theme file (Themes.Variant). [palette] is its whole palette, the file's colours over the dark base
 *  (Themes.palette(context, variant)); [light] is whether its background is light (Variant.light). */
@Immutable
data class ThemeVariant(
    val id: String,
    val title: String,
    val name: String,
    val author: String,
    val light: Boolean,
    val palette: Map<String, Int>,
)

/** A family of theme files as the Appearance page offers it (Themes.Family). */
@Immutable
data class ThemeFamily(
    val id: String,
    val name: String,
    val bundled: Boolean,
    val variants: List<ThemeVariant>,
) {
    /** Family.variant(id): the variant with this id, or null. */
    fun variant(id: String?): ThemeVariant? = variants.firstOrNull { it.id == id }
}

/** What the theme strip is drawn from: the built-in dark and light palettes (Themes.base), whether the phone is
 *  dark (Themes.systemDark), and every family, bundled first in the desktop's order, then the user's by name
 *  (Themes.catalog(Themes.all)). */
@Immutable
data class ThemeCatalog(
    val systemDark: Boolean,
    val dark: Map<String, Int>,
    val light: Map<String, Int>,
    val families: List<ThemeFamily>,
)

/** What a theme link carries, checked (Themes.Offer). [link] is kept so that the install reads it again. */
@Immutable
data class ThemeOffer(val link: String, val family: ThemeFamily)

/** The theme files: the bundled ones, the user's own in Themes.folder, theme links, installing and removing.
 *  The chosen theme itself is the shared ThemeRepository's. */
interface ThemesRepository {
    /** Goes up after every install and removal, so that whoever shows the families reads them again. */
    val revision: StateFlow<Int>
    /** Reads every theme file and its palette (on IO). */
    suspend fun catalog(): ThemeCatalog
    /** Themes.readLink. A refused link is logged ("theme link refused: ...") and Failed carries
     *  R.string.theme_link_invalid. */
    suspend fun readLink(link: String): Outcome<ThemeOffer>
    /** Themes.install with the variant that matches the phone's look preferred (!Themes.systemDark). Done carries
     *  the id of the variant to choose; a failure is logged ("theme install failed: ...") and Failed carries
     *  R.string.theme_install_failed. The theme is not chosen here. */
    suspend fun install(offer: ThemeOffer): Outcome<String>
    /** deleteTheme's yes: Themes.remove of the user's family with this id, then the system theme when the family
     *  was in use, else the theme read again. Runs to its end whatever happens to the caller. */
    fun remove(familyId: String)
}

internal class EngineThemesRepository(private val c: Container) : ThemesRepository {
    private val changes = MutableStateFlow(0)
    override val revision: StateFlow<Int> = changes.asStateFlow()

    /** The window, when there is one, says whether the phone is dark, as the activity's own context did. */
    private fun context(): Context = c.platform.withActivity { it } ?: c.app

    override suspend fun catalog(): ThemeCatalog = withContext(c.scopes.io) {
        val context = context()
        ThemeCatalog(
            systemDark = Themes.systemDark(context),
            dark = Themes.base(context, true).toMap(),
            light = Themes.base(context, false).toMap(),
            families = Themes.catalog(Themes.all(context)).map { family(context, it) },
        )
    }

    override suspend fun readLink(link: String): Outcome<ThemeOffer> = withContext(c.scopes.io) {
        try {
            val offer = Themes.readLink(link)
            Outcome.Done(ThemeOffer(link, family(context(), offer.family)))
        } catch (e: Exception) {
            Log.w("Sonora", "theme link refused: " + e.message)
            Outcome.Failed(text(R.string.theme_link_invalid))
        }
    }

    override suspend fun install(offer: ThemeOffer): Outcome<String> {
        val done = withContext(c.scopes.io) {
            try {
                val context = context()
                // The link is read again: what it carries is the same, and the engine's offer holds the files.
                Outcome.Done(Themes.install(context, Themes.readLink(offer.link), !Themes.systemDark(context)))
            } catch (e: Exception) {
                Log.w("Sonora", "theme install failed: " + e.message)
                Outcome.Failed(text(R.string.theme_install_failed))
            }
        }
        changes.update { it + 1 }
        return done
    }

    override fun remove(familyId: String) {
        c.scopes.app.launch {
            val inUse = withContext(c.scopes.io) {
                val context = context()
                val family = Themes.catalog(Themes.all(context)).firstOrNull { it.id == familyId }
                    ?: return@withContext false
                val used = family.variant(c.theme.theme.value.id) != null
                Themes.remove(context, family)
                used
            }
            changes.update { it + 1 }
            if (inUse) c.theme.choose(ThemeIds.SYSTEM) else c.theme.refresh()
        }
    }

    private fun family(context: Context, family: Themes.Family): ThemeFamily = ThemeFamily(
        id = family.id,
        name = family.name,
        bundled = family.bundled,
        variants = family.variants.map { v ->
            val palette = Themes.palette(context, v).toMap()
            ThemeVariant(
                id = v.id,
                title = v.title,
                name = v.name,
                author = v.author,
                // Variant.light(context), without reading the palette a second time.
                light = Themes.light(palette["background"]),
                palette = palette,
            )
        },
    )
}

/** The one ThemesRepository of the process. */
val Container.themes: ThemesRepository
    get() = single(ThemesRepository::class) { EngineThemesRepository(it) }
