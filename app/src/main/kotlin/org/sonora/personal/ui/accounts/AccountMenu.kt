package org.sonora.personal.ui.accounts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntRect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.R
import org.sonora.personal.data.Sources
import org.sonora.personal.state.Destination
import org.sonora.personal.state.accounts.AccountMenuViewModel
import org.sonora.personal.ui.LocalActions
import org.sonora.personal.ui.LocalNavigator
import org.sonora.personal.ui.components.DropMenu
import org.sonora.personal.ui.components.MenuRow
import org.sonora.personal.ui.components.MenuRule
import org.sonora.personal.ui.pageViewModel
import org.sonora.personal.ui.theme.AppPalette
import org.sonora.personal.ui.theme.SonoraTheme
import org.sonora.personal.ui.theme.brandColor
import org.sonora.personal.ui.theme.brandMark
import org.sonora.personal.ui.theme.sourceLabel

/** The account menu under the account key (accountMenu, main-3 §1.1): the sources that are signed in, the one
 *  whose music shows ticked; then the accounts and the picture; then the settings, each group set apart by a
 *  rule. "Custom picture" puts the menu away and shows the picture's choices in its place. */
@Composable
fun AccountMenu(anchor: IntRect, dismiss: () -> Unit) {
    val vm = pageViewModel { AccountMenuViewModel(it) }
    val state by vm.state.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    val actions = LocalActions.current
    var choosing by remember { mutableStateOf(false) }
    if (choosing) {
        AvatarDialog(onDismiss = dismiss)
        return
    }
    DropMenu(anchor, onDismiss = dismiss) {
        val palette = SonoraTheme.palette
        for (source in state.sources) {
            MenuRow(
                markOf(source),
                tintOf(source, palette),
                stringResource(labelOf(source)),
                chosen = state.filter == source,
            ) {
                dismiss()
                actions.selectSource(source)
            }
        }
        MenuRule()
        MenuRow(R.drawable.up_user, palette.muted, stringResource(R.string.manage_accounts)) {
            dismiss()
            navigator.open(Destination.Accounts)
        }
        MenuRow(R.drawable.up_image, palette.muted, stringResource(R.string.avatar_custom)) { choosing = true }
        MenuRule()
        MenuRow(R.drawable.up_settings, palette.muted, stringResource(R.string.settings)) {
            dismiss()
            navigator.open(Destination.Settings)
        }
    }
}

/** All music is the queue's mark and the phone's own the note, both in the text's colour; a service is its
 *  own mark in its own colour. */
private fun markOf(source: String): Int = when (source) {
    Sources.ALL -> R.drawable.up_queue
    else -> brandMark(source)
}

private fun tintOf(source: String, palette: AppPalette): Color = brandColor(source, palette.text)

private fun labelOf(source: String): Int = if (source == Sources.ALL) R.string.all_sources else sourceLabel(source)
