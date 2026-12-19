package org.sonora.personal.state.themes

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.sonora.personal.R
import org.sonora.personal.data.Container
import org.sonora.personal.data.Outcome
import org.sonora.personal.data.UiText
import org.sonora.personal.data.text
import org.sonora.personal.data.themes.ThemeOffer
import org.sonora.personal.data.themes.themes

/** offerTheme(link)'s dialog, as it stands. */
@Immutable
sealed interface ThemeOfferState {
    /** The link is being read. */
    data object Reading : ThemeOfferState
    /** The link was refused (its toast was shown): the overlay goes. */
    data object Refused : ThemeOfferState
    /** What the dialog shows: the miniature of the first four variants, the author, the variants' names when
     *  there are several, and the title's [name]: the family's name, or the one variant's title. */
    data class Ready(
        val offer: ThemeOffer,
        val name: String,
        val palettes: List<Map<String, Int>>,
        val by: UiText,
        val kinds: UiText?,
    ) : ThemeOfferState
}

/** Reads a theme link for its install dialog (main-4 §1.11 steps 1-3). The install itself is
 *  ThemesViewModel.install, which outlives the dialog. */
class ThemeOfferViewModel(private val c: Container, link: String) : ViewModel() {
    private val shown = MutableStateFlow<ThemeOfferState>(ThemeOfferState.Reading)
    val state: StateFlow<ThemeOfferState> = shown.asStateFlow()

    init {
        viewModelScope.launch {
            shown.value = when (val read = c.themes.readLink(link)) {
                is Outcome.Failed -> {
                    c.messages.toast(read.message)
                    ThemeOfferState.Refused
                }
                is Outcome.Done -> ready(read.value)
            }
        }
    }

    private fun ready(offer: ThemeOffer): ThemeOfferState.Ready {
        val variants = offer.family.variants
        val many = variants.size > 1
        return ThemeOfferState.Ready(
            offer = offer,
            name = if (many) offer.family.name else variants[0].title,
            palettes = variants.take(4).map { it.palette },
            by = text(R.string.theme_by, variants[0].author),
            kinds = if (many) text(R.string.theme_variants, variants.size, variants.joinToString("、") { it.name }) else null,
        )
    }
}
