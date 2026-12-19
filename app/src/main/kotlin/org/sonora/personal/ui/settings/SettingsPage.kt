package org.sonora.personal.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import org.sonora.personal.R
import org.sonora.personal.state.Slot
import org.sonora.personal.state.settings.SETTING_TABS
import org.sonora.personal.state.settings.SETTING_TAB_GLYPHS
import org.sonora.personal.state.settings.SETTING_TAB_LABELS
import org.sonora.personal.state.settings.SettingsTabViewModel
import org.sonora.personal.state.settings.SettingsViewModel
import org.sonora.personal.ui.app.FeatureSlot
import org.sonora.personal.ui.appViewModel
import org.sonora.personal.ui.components.PageScaffold
import org.sonora.personal.ui.components.PageTitle
import org.sonora.personal.ui.components.TintedIcon
import org.sonora.personal.ui.components.glyphResource
import org.sonora.personal.ui.pageViewModel
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.SonoraTheme

/** The desktop's settings (settingsPage, main-4 §1.7): a tab for each part, with groups of rows, a name on the
 *  left and a control on the right. It cannot be pulled: its sliders are dragged up and down. */
@Composable
fun SettingsPage() {
    val tabs = appViewModel { SettingsTabViewModel() }
    val vm = pageViewModel { SettingsViewModel(it) }
    val tab by tabs.tab.collectAsStateWithLifecycle()
    val general by vm.general.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    // The old page read these again each time it was drawn; here, each time it comes on screen.
    LifecycleResumeEffect(vm) {
        vm.refresh()
        onPauseOrDispose { }
    }

    PageScaffold(refresh = false, listState = listState) {
        item(key = "title") { PageTitle(stringResource(R.string.settings)) }
        item(key = "tabs") {
            TabStrip(tab) { chosen ->
                tabs.choose(chosen)
                scope.launch { listState.scrollToItem(0) }
            }
        }
        when (tab) {
            "appearance" -> appearanceSettings(vm)
            "lyrics" -> lyricSettings(vm)
            "playback" -> item(key = "playback") { FeatureSlot(Slot.PlaybackSettings, Modifier.fillMaxWidth()) }
            else -> generalSettings(vm, general)
        }
    }
}

/** The tab strip: one tab per entry of SETTING_TABS in a ring, the chosen one lit. It scrolls sideways when the
 *  tabs do not fit. */
@Composable
private fun TabStrip(chosen: String, onChoose: (String) -> Unit) {
    val palette = SonoraTheme.palette
    val ring = RoundedCornerShape(10.dp)
    val lit = RoundedCornerShape(8.dp)
    Row(Modifier.padding(top = 4.dp, bottom = 6.dp).horizontalScroll(rememberScrollState())) {
        Row(Modifier.background(palette.background, ring).border(1.dp, palette.border, ring).padding(3.dp)) {
            SETTING_TABS.forEachIndexed { index, id ->
                val on = id == chosen
                val colour = if (on) palette.text else palette.muted
                Row(
                    Modifier
                        .height(34.dp)
                        // The chosen tab is lit and shows no press; the others have the ripple.
                        .then(
                            if (on) {
                                Modifier.background(palette.active, lit)
                                    .clickable(interactionSource = null, indication = null, role = Role.Tab) { onChoose(id) }
                            } else {
                                Modifier.clickable(role = Role.Tab) { onChoose(id) }
                            },
                        )
                        .padding(start = 10.dp, end = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TintedIcon(glyphResource(SETTING_TAB_GLYPHS[index]), colour, 14.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(SETTING_TAB_LABELS[index]), color = colour, style = AppType.text(13), maxLines = 1)
                }
            }
        }
    }
}
