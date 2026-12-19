package org.sonora.personal.ui.language

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.R
import org.sonora.personal.data.plain
import org.sonora.personal.data.text
import org.sonora.personal.state.language.LanguageDialog
import org.sonora.personal.state.language.LanguageViewModel
import org.sonora.personal.ui.appViewModel
import org.sonora.personal.ui.components.ChoiceDialog
import org.sonora.personal.ui.components.ConfirmDialog

/** The key the language picker's ViewModel is kept under in the activity's store, shared by the overlay that
 *  opens the picker and the background that draws it. */
internal const val LanguageKey = "language-updates:language"

@Composable
internal fun languageViewModel(): LanguageViewModel = appViewModel(LanguageKey) { LanguageViewModel(it) }

/** The dialogs of the language picker and the packs, one at a time, as [LanguageViewModel.dialog] says. Each
 *  list closes as a row is picked (close first, then the pick, which may open the next dialog). */
@Composable
internal fun LanguageDialogs() {
    val languages = languageViewModel()
    val dialog by languages.dialog.collectAsStateWithLifecycle()
    when (val now = dialog) {
        null -> Unit
        is LanguageDialog.Choose -> ChoiceDialog(
            title = text(R.string.language),
            labels = now.labels,
            onDismiss = languages::close,
        ) { at -> languages.pick(now, at) }
        is LanguageDialog.Remove -> ChoiceDialog(
            title = text(R.string.language_delete),
            labels = now.labels,
            onDismiss = languages::close,
        ) { at -> languages.pickRemove(now, at) }
        is LanguageDialog.Confirm -> ConfirmDialog(
            title = plain(now.name),
            message = text(R.string.language_delete_ask, now.name),
            confirm = text(R.string.language_remove),
            onDismiss = languages::close,
        ) { languages.confirmRemove(now) }
        is LanguageDialog.More -> ChoiceDialog(
            title = text(R.string.language_more),
            labels = now.labels,
            onDismiss = languages::close,
        ) { at -> languages.pickMore(now, at) }
        is LanguageDialog.PackChoice -> ChoiceDialog(
            title = plain(now.pack.name),
            labels = now.labels,
            onDismiss = languages::close,
        ) { at -> languages.pickPack(now, at) }
    }
}
