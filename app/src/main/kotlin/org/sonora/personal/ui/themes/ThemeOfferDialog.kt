package org.sonora.personal.ui.themes

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.R
import org.sonora.personal.data.text
import org.sonora.personal.state.themes.ThemeOfferState
import org.sonora.personal.state.themes.ThemeOfferViewModel
import org.sonora.personal.state.themes.ThemesViewModel
import org.sonora.personal.ui.appViewModel
import org.sonora.personal.ui.components.AppDialog
import org.sonora.personal.ui.components.DialogButton
import org.sonora.personal.ui.pageViewModel
import org.sonora.personal.ui.resolve
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.SonoraTheme

/** offerTheme(link): what a theme link carries, with a preview, installed and applied on a yes, as the desktop
 *  asks. A link that cannot be read is the toast R.string.theme_link_invalid and no dialog. */
@Composable
fun ThemeOfferDialog(link: String, dismiss: () -> Unit) {
    val vm = pageViewModel { ThemeOfferViewModel(it, link) }
    val themes = appViewModel { ThemesViewModel(it) }
    val state by vm.state.collectAsStateWithLifecycle()
    when (val shown = state) {
        ThemeOfferState.Reading -> Unit
        ThemeOfferState.Refused -> LaunchedEffect(Unit) { dismiss() }
        is ThemeOfferState.Ready -> {
            val palette = SonoraTheme.palette
            AppDialog(
                onDismiss = dismiss,
                title = stringResource(R.string.theme_install_title, shown.name),
                negative = DialogButton(text(R.string.cancel)),
                positive = DialogButton(text(R.string.theme_install), onClick = { themes.install(shown.offer, shown.name) }),
            ) {
                Column(Modifier.fillMaxWidth().padding(start = 22.dp, top = 12.dp, end = 22.dp, bottom = 4.dp)) {
                    ThemeMini(shown.palettes, selected = false, modifier = Modifier.fillMaxWidth().height(120.dp))
                    Text(
                        shown.by.resolve(),
                        Modifier.padding(top = 12.dp),
                        color = palette.muted,
                        style = AppType.text(13),
                    )
                    shown.kinds?.let { kinds ->
                        Text(
                            kinds.resolve(),
                            Modifier.padding(top = 6.dp),
                            color = palette.muted,
                            style = AppType.text(13),
                        )
                    }
                }
            }
        }
    }
}
