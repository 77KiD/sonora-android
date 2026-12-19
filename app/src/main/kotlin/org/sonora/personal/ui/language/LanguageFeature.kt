package org.sonora.personal.ui.language

import androidx.annotation.Keep
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import kotlin.reflect.KClass
import org.sonora.personal.state.Overlay
import org.sonora.personal.ui.Feature

/** The language picker with the packs downloaded from GitHub, and the app's own updates (main-3 §1.17, §1.18).
 *  Both overlays are pure actions: they start the picker or the check and go; the dialogs that follow are drawn
 *  by the background from the activity's ViewModels, so a list or an offer that arrives later still shows. */
@Keep
object LanguageFeature : Feature {
    override val overlays: Set<KClass<out Overlay>> = setOf(Overlay.LanguagePicker::class, Overlay.UpdateCheck::class)

    @Composable
    override fun OverlayContent(overlay: Overlay, dismiss: () -> Unit) {
        when (overlay) {
            Overlay.LanguagePicker -> {
                val languages = languageViewModel()
                LaunchedEffect(languages) {
                    languages.open()
                    dismiss()
                }
            }
            Overlay.UpdateCheck -> {
                val update = updateViewModel()
                LaunchedEffect(update) {
                    update.check(asked = true)
                    dismiss()
                }
            }
            else -> Unit
        }
    }

    @Composable
    override fun Background() {
        val update = updateViewModel()
        // The activity: the automatic check runs once each time a window is made, as checkUpdate(false) did in
        // onCreate, and not again when the interface is only composed afresh after a language pack changed.
        val window = System.identityHashCode(LocalContext.current)
        LaunchedEffect(update, window) { update.opened(window) }
        LanguageDialogs()
        UpdateDialogs()
    }
}
