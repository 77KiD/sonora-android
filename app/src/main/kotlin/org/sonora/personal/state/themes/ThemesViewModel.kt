package org.sonora.personal.state.themes

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.sonora.personal.R
import org.sonora.personal.data.Container
import org.sonora.personal.data.Outcome
import org.sonora.personal.data.text
import org.sonora.personal.data.themes.ThemeOffer
import org.sonora.personal.data.themes.themes

/** Where a navigation of the community themes page goes (route(uri)). */
@Immutable
sealed interface ThemeRoute {
    /** A theme link: the install dialog opens and the page does not move. */
    data class Offer(val link: String) : ThemeRoute
    /** A page of sonorahq.org: the browser panel loads it. */
    data object Stay : ThemeRoute
    /** Anything else opens in the phone's browser. */
    data class Outside(val address: String) : ThemeRoute
}

/** The community themes browser and the install of a theme link. It lives as long as the activity's ViewModels,
 *  as the old activity's `themeBrowser` field did: the "+" card opens the browser, the install dialog (an
 *  overlay, also opened from a link the app was started with) closes it after a theme went in, and the install
 *  itself goes on after its dialog is gone. */
class ThemesViewModel(private val c: Container) : ViewModel() {
    private val themes = c.themes
    private val open = MutableStateFlow(false)

    /** themeBrowser != null. */
    val browserOpen: StateFlow<Boolean> = open.asStateFlow()

    /** exploreThemes(): only one browser can be open; asking again while it is does nothing. */
    fun explore() {
        open.value = true
    }

    /** The browser was put away (its close key, Back, or an install). */
    fun browserClosed() {
        open.value = false
    }

    /** route(address): theme links install here; the site's own pages stay in the panel; anything else opens in
     *  the browser. [text] is the whole address, [scheme] and [host] its parts as Uri gives them. */
    fun route(text: String, scheme: String?, host: String?): ThemeRoute {
        if (c.theme.isLink(text)) return ThemeRoute.Offer(text)
        val name = host?.lowercase(Locale.ROOT) ?: ""
        if (scheme == "https" && (name == "sonorahq.org" || name.endsWith(".sonorahq.org"))) return ThemeRoute.Stay
        return ThemeRoute.Outside(text)
    }

    /** The install dialog's "Install and apply": the files are written, the browser is put away, the theme is
     *  chosen and a short toast says so; a failure is the long toast R.string.theme_install_failed. */
    fun install(offer: ThemeOffer, name: String) {
        viewModelScope.launch {
            when (val done = themes.install(offer)) {
                is Outcome.Done -> {
                    open.value = false
                    c.theme.choose(done.value)
                    c.messages.toast(text(R.string.theme_installed, name), long = false)
                }
                is Outcome.Failed -> c.messages.toast(done.message)
            }
        }
    }
}
