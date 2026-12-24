package org.sonora.personal.state.themes

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import org.sonora.personal.R
import org.sonora.personal.data.Container
import org.sonora.personal.data.UiText
import org.sonora.personal.data.plain
import org.sonora.personal.data.text
import org.sonora.personal.data.themes.ThemeCatalog
import org.sonora.personal.data.themes.ThemeFamily
import org.sonora.personal.data.themes.ThemeIds
import org.sonora.personal.data.themes.ThemeVariant
import org.sonora.personal.data.themes.themes

/** One variant in a family's menu. */
@Immutable
data class ThemeChoice(val id: String, val title: String)

/** One card of the theme strip (themeCard): a miniature of [palettes] and the name [label] under it.
 *  A tap chooses [apply], except on a selected card with [variants], where it opens the variant menu; the name
 *  of a card with [variants] always opens the menu; a [removable] card is deleted by a long press. */
@Immutable
data class ThemeCard(
    val key: String,
    val label: UiText,
    val palettes: List<Map<String, Int>>,
    val selected: Boolean,
    val apply: String,
    val familyId: String? = null,
    val familyName: String = "",
    /** The family's variants when it has more than one, else empty. */
    val variants: List<ThemeChoice> = emptyList(),
    val removable: Boolean = false,
)

/** The theme strip: System, Dark and Light, every family, then the "+" card (drawn by the composable). */
@Immutable
data class ThemeStripState(
    val loaded: Boolean = false,
    val cards: List<ThemeCard> = emptyList(),
    /** themeId(): the variant menu ticks the variant with this id. */
    val current: String = ThemeIds.SYSTEM,
) {
    /** The selected card, which the strip scrolls to; -1 when no card is (a theme file that is gone). */
    val selected: Int get() = cards.indexOfFirst { it.selected }
}

/** themeStrip(), preferred(family) and deleteTheme's work (main-4 §1.9.3-§1.9.5). The families are read
 *  again after every install or removal and whenever the phone's light or dark look is said to have changed;
 *  the cards follow the chosen theme at once. */
class ThemeStripViewModel(private val c: Container) : ViewModel() {
    private val themes = c.themes
    private val look = MutableStateFlow<Boolean?>(null)
    private val catalog = MutableStateFlow<ThemeCatalog?>(null)
    private val shown = MutableStateFlow(ThemeStripState())
    val state: StateFlow<ThemeStripState> = shown.asStateFlow()

    init {
        viewModelScope.launch {
            // Nothing is read before the window has said how it looks, so that the first reading is the right one.
            combine(themes.revision, look.filterNotNull()) { revision, night -> revision to night }
                .collectLatest { catalog.value = themes.catalog() }
        }
        viewModelScope.launch {
            combine(catalog.filterNotNull(), c.theme.theme) { read, theme -> cards(read, theme.id) }
                .collect { shown.value = it }
        }
    }

    /** The window's light or dark look (its configuration's night bit). The phone's look decides the System
     *  card's order and the variant a family shows. */
    fun look(night: Boolean) {
        look.value = night
    }

    /** chooseTheme(id). */
    fun choose(id: String) {
        c.theme.choose(id)
    }

    /** deleteTheme's yes. */
    fun remove(familyId: String) {
        themes.remove(familyId)
    }

    private fun cards(read: ThemeCatalog, current: String): ThemeStripState {
        val out = ArrayList<ThemeCard>()
        val system = if (read.systemDark) listOf(read.dark, read.light) else listOf(read.light, read.dark)
        out.add(ThemeCard("system", text(R.string.theme_system), system, current == ThemeIds.SYSTEM, ThemeIds.SYSTEM))
        out.add(ThemeCard("dark", text(R.string.theme_dark), listOf(read.dark), current == ThemeIds.DARK, ThemeIds.DARK))
        out.add(ThemeCard("light", text(R.string.theme_light), listOf(read.light), current == ThemeIds.LIGHT, ThemeIds.LIGHT))
        for (family in read.families) {
            val many = family.variants.size > 1
            val shownVariant = preferred(family, current, read.systemDark)
            out.add(
                ThemeCard(
                    key = "family:" + family.id,
                    label = plain(shownVariant.title + if (many) "  ⌄" else ""),
                    palettes = family.variants.take(4).map { it.palette },
                    selected = family.variant(current) != null,
                    apply = shownVariant.id,
                    familyId = family.id,
                    familyName = family.name,
                    variants = if (many) family.variants.map { ThemeChoice(it.id, it.title) } else emptyList(),
                    removable = !family.bundled,
                ),
            )
        }
        return ThemeStripState(loaded = true, cards = out, current = current)
    }

    /** preferred(family): the variant in use, else the first that matches the phone's light or dark look, else
     *  the first. */
    private fun preferred(family: ThemeFamily, current: String, systemDark: Boolean): ThemeVariant =
        family.variant(current) ?: family.variants.firstOrNull { it.light != systemDark } ?: family.variants[0]
}
