package org.sonora.personal.ui.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import org.sonora.personal.R
import org.sonora.personal.data.Prefs
import org.sonora.personal.state.Slot
import org.sonora.personal.state.settings.SettingsViewModel
import org.sonora.personal.state.settings.WIDE_MODES
import org.sonora.personal.ui.LocalActions
import org.sonora.personal.ui.app.FeatureSlot
import org.sonora.personal.ui.collect
import org.sonora.personal.ui.components.Segmented
import org.sonora.personal.ui.components.SettingGroup
import org.sonora.personal.ui.components.SettingRow
import org.sonora.personal.ui.components.SettingSection
import org.sonora.personal.ui.components.ToggleSwitch
import org.sonora.personal.ui.components.ValueIcon

/** appearanceSettings(), main-4 §1.9.2: the theme strip, the sideways layout, the full screen player's
 *  background, visualizer, controls and default view. */
fun LazyListScope.appearanceSettings(vm: SettingsViewModel) {
    item(key = "a:appearance") { SettingSection(R.string.settings_appearance) }
    item(key = "a:theme") { SettingGroup(R.string.theme) }
    item(key = "a:strip") { FeatureSlot(Slot.ThemeStrip, Modifier.fillMaxWidth()) }
    item(key = "a:explore") {
        val actions = LocalActions.current
        // No overlay reaches the themes package's community browser from here; the same site opens in the
        // browser, whose install buttons are theme links that come back to Sonora's install dialog.
        SettingRow(
            stringResource(R.string.explore_themes),
            stringResource(R.string.explore_themes_detail),
            onClick = { actions.openUrl(THEMES_URL) },
        ) { ValueIcon(R.drawable.up_external) }
    }
    item(key = "a:landscape") { SettingGroup(R.string.landscape_layout) }
    item(key = "a:sidebar") {
        val open by Prefs.SideOpen.collect()
        // Only the flag: the sideways sidebar follows it, and the page is not drawn again.
        SettingRow(stringResource(R.string.show_sidebar), stringResource(R.string.landscape_only)) {
            ToggleSwitch(open) { vm.set(Prefs.SideOpen, it) }
        }
    }
    item(key = "a:queue") {
        val open by Prefs.QueueOpen.collect()
        SettingRow(stringResource(R.string.show_queue_panel), stringResource(R.string.landscape_only)) {
            // toggleQueue() only when the state really differs; the shell shows or hides the panel by the flag.
            ToggleSwitch(open) { on -> if (on != open) vm.set(Prefs.QueueOpen, on) }
        }
    }
    item(key = "a:now-playing") { SettingSection(R.string.now_playing) }
    item(key = "a:backdrop-group") { SettingGroup(R.string.backdrop) }
    item(key = "a:backdrop") {
        val on by Prefs.Backdrop.collect()
        SettingRow(stringResource(R.string.backdrop_ambient), stringResource(R.string.backdrop_detail)) {
            ToggleSwitch(on) { vm.set(Prefs.Backdrop, it) }
        }
    }
    item(key = "a:visualizer") {
        val wave by Prefs.Wave.collect()
        SettingRow(stringResource(R.string.visualizer)) {
            Segmented(listOf(R.string.wave, R.string.off), if (wave) 0 else 1) { pick -> vm.set(Prefs.Wave, pick == 0) }
        }
    }
    item(key = "a:controls") { SettingGroup(R.string.controls) }
    item(key = "a:idle") {
        val hide by Prefs.IdleHide.collect()
        SettingRow(stringResource(R.string.hide_controls), stringResource(R.string.hide_controls_detail)) {
            Segmented(listOf(R.string.hide_auto, R.string.hide_never), if (hide) 0 else 1) { pick ->
                vm.set(Prefs.IdleHide, pick == 0)
            }
        }
    }
    item(key = "a:default-view") {
        val mode by Prefs.WideMode.collect()
        // wideMode() reads anything it does not know as "queue".
        val at = WIDE_MODES.indexOf(mode).let { if (it < 0) WIDE_MODES.indexOf("queue") else it }
        SettingRow(stringResource(R.string.default_view)) {
            Segmented(listOf(R.string.cover_view, R.string.lyrics, R.string.queue), at) { pick ->
                vm.set(Prefs.WideMode, WIDE_MODES[pick])
            }
        }
    }
}
