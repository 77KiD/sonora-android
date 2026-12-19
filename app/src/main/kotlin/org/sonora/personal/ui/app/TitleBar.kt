package org.sonora.personal.ui.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.R
import org.sonora.personal.state.Destination
import org.sonora.personal.state.NavState
import org.sonora.personal.state.Overlay
import org.sonora.personal.state.app.ShellViewModel
import org.sonora.personal.ui.LocalNavigator
import org.sonora.personal.ui.LocalWindowLayout
import org.sonora.personal.ui.components.AvatarGlyph
import org.sonora.personal.ui.components.Glyph
import org.sonora.personal.ui.components.Rule
import org.sonora.personal.ui.components.anchor
import org.sonora.personal.ui.components.rememberAnchor
import org.sonora.personal.ui.resolve
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.Dimens
import org.sonora.personal.ui.theme.SonoraTheme

private val StatusStyle = AppType.text(12)

/** The title bar and the line under it: the sidebar key and the back key on the left; the search key (sideways
 *  only), the account key and the queue key on the right. Sideways the sidebar and queue keys fold their panels
 *  away, as on the desktop; upright they open a drawer. It has no title and no source chip: the old chip was
 *  built but never put on screen. */
@Composable
fun TitleBar(nav: NavState, shell: ShellViewModel, modifier: Modifier = Modifier) {
    val navigator = LocalNavigator.current
    val landscape = LocalWindowLayout.current.landscape
    val picture by shell.avatar.collectAsStateWithLifecycle()
    val account = rememberAnchor()
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(if (landscape) Dimens.TitleBarSideways else Dimens.TitleBarUpright)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Glyph("sidebar", R.string.open_sidebar) {
                if (landscape) shell.toggleSide() else navigator.show(Overlay.Sidebar)
            }
            // Only the detail, accounts and scrobbling pages have a page to go back to.
            if (nav.canGoBack) Glyph("back", R.string.back, onClick = navigator::goBack)
            Spacer(Modifier.weight(1f))
            if (landscape) Glyph("search", R.string.search) { navigator.open(Destination.Search(focus = true)) }
            AvatarGlyph(picture, R.string.accounts, Modifier.anchor(account)) {
                navigator.show(Overlay.AccountMenu(account.bounds))
            }
            Glyph("queue", R.string.queue) {
                if (landscape) shell.toggleQueue() else navigator.show(Overlay.Queue)
            }
        }
        Rule()
    }
}

/** The status line under the title bar: sync progress and search notices, on the card colour; nothing at all
 *  while there is nothing to say. */
@Composable
fun StatusLine(shell: ShellViewModel, modifier: Modifier = Modifier) {
    val palette = SonoraTheme.palette
    val notice by shell.notice.collectAsStateWithLifecycle()
    val text = notice?.resolve().orEmpty()
    if (text.isEmpty()) return
    Text(
        text,
        modifier
            .fillMaxWidth()
            .background(palette.card)
            .padding(start = 18.dp, top = 8.dp, end = 18.dp, bottom = 8.dp),
        color = palette.muted,
        style = StatusStyle,
    )
}
