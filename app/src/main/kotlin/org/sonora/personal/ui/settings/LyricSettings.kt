package org.sonora.personal.ui.settings

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import org.sonora.personal.R
import org.sonora.personal.data.LYRIC_SERVICES
import org.sonora.personal.data.LYRIC_SERVICE_NAMES
import org.sonora.personal.data.Prefs
import org.sonora.personal.data.text
import org.sonora.personal.data.traditionalLyrics
import org.sonora.personal.state.Overlay
import org.sonora.personal.state.settings.SCRIPTS
import org.sonora.personal.state.settings.SCRIPT_NAMES
import org.sonora.personal.state.settings.SettingsViewModel
import org.sonora.personal.ui.LocalContainer
import org.sonora.personal.ui.LocalNavigator
import org.sonora.personal.ui.collect
import org.sonora.personal.ui.components.MultiChoiceDialog
import org.sonora.personal.ui.components.SettingGroup
import org.sonora.personal.ui.components.SettingRow
import org.sonora.personal.ui.components.SettingSection
import org.sonora.personal.ui.components.Stepper
import org.sonora.personal.ui.components.ToggleSwitch
import org.sonora.personal.ui.components.ValueChevron

/** lyricSettings(), main-4 §1.12: following and tapping the lines, karaoke, the lyric services, the text size,
 *  romanization and its writing systems, Traditional characters, and where lyrics come from. */
fun LazyListScope.lyricSettings(vm: SettingsViewModel) {
    item(key = "l:lyrics") { SettingSection(R.string.lyrics) }
    item(key = "l:display") { SettingGroup(R.string.display) }
    item(key = "l:follow") {
        val on by Prefs.LyricFollow.collect()
        SettingRow(stringResource(R.string.lyric_follow)) { ToggleSwitch(on) { vm.set(Prefs.LyricFollow, it) } }
    }
    item(key = "l:tap") {
        val on by Prefs.LyricTap.collect()
        SettingRow(stringResource(R.string.lyric_tap)) { ToggleSwitch(on) { vm.set(Prefs.LyricTap, it) } }
    }
    item(key = "l:karaoke") {
        val on by Prefs.KaraokeLyrics.collect()
        SettingRow(stringResource(R.string.karaoke_lyrics), stringResource(R.string.karaoke_lyrics_detail)) {
            ToggleSwitch(on) { vm.set(Prefs.KaraokeLyrics, it) }
        }
    }
    item(key = "l:services") {
        val navigator = LocalNavigator.current
        SettingRow(
            stringResource(R.string.lyric_catalogues),
            stringResource(R.string.lyric_catalogues_detail),
            onClick = { navigator.show(Overlay.LyricServices) },
        ) { ValueChevron(lyricServiceSummary()) }
    }
    item(key = "l:size") {
        val stored by Prefs.LyricScale.collect()
        // lyricScale(): read clamped to 70..150.
        val scale = stored.coerceIn(70, 150)
        SettingRow(stringResource(R.string.lyric_size)) {
            Stepper("$scale%", { vm.setLyricScale(scale - 10) }, { vm.setLyricScale(scale + 10) })
        }
    }
    item(key = "l:romanized") {
        val on by Prefs.RomanizedLyrics.collect()
        SettingRow(stringResource(R.string.romanized_lyrics), stringResource(R.string.romanized_lyrics_detail)) {
            ToggleSwitch(on) { vm.set(Prefs.RomanizedLyrics, it) }
        }
    }
    item(key = "l:scripts") { ScriptsRow(vm) }
    item(key = "l:traditional") {
        val settings = LocalContainer.current.settings
        val stored by Prefs.TraditionalLyrics.collect()
        val locale = LocalConfiguration.current.locales[0]
        // A write that stores what the flow already holds (false over a key never written, for a listener who
        // reads Traditional) emits nothing, so every write of this switch also reads traditionalLyrics() again.
        var writes by remember { mutableIntStateOf(0) }
        // Nothing stored, the window's language decides (traditionalLyrics()); once flipped, the stored value.
        val on = remember(stored, locale, writes) { settings.traditionalLyrics(locale) }
        SettingRow(stringResource(R.string.traditional_lyrics)) {
            ToggleSwitch(on) {
                vm.set(Prefs.TraditionalLyrics, it)
                writes++
            }
        }
    }
    item(key = "l:source-group") { SettingGroup(R.string.source_label) }
    item(key = "l:source") {
        // Information only: no control and no tap.
        SettingRow(stringResource(R.string.lyric_source), stringResource(R.string.lyric_source_detail))
    }
}

/** The Writing systems row, only while romanization is on, and its chooseScripts() dialog. */
@Composable
private fun ScriptsRow(vm: SettingsViewModel) {
    val romanized by Prefs.RomanizedLyrics.collect()
    val chosen by Prefs.RomanizedScripts.collect()
    var choosing by rememberSaveable { mutableStateOf(false) }
    if (romanized) {
        SettingRow(stringResource(R.string.romanization_scripts), onClick = { choosing = true }) {
            ValueChevron(scriptSummary(chosen))
        }
    }
    if (choosing) {
        MultiChoiceDialog(
            title = text(R.string.romanization_scripts),
            labels = remember { SCRIPT_NAMES.map { text(it) } },
            checked = remember(chosen) { SCRIPTS.indices.filter { SCRIPTS[it] in chosen }.toSet() },
            onDismiss = { choosing = false },
            // An empty choice is allowed and stored.
            onDone = { picked -> vm.set(Prefs.RomanizedScripts, picked.map { SCRIPTS[it] }.toSet()) },
        )
    }
}

/** scriptSummary(): the names of the chosen writing systems in SCRIPTS order, or "Off" when none is. */
@Composable
private fun scriptSummary(chosen: Set<String>): String {
    val names = ArrayList<String>()
    for (at in SCRIPTS.indices) if (SCRIPTS[at] in chosen) names.add(stringResource(SCRIPT_NAMES[at]))
    return if (names.isEmpty()) stringResource(R.string.off) else names.joinToString(", ")
}

/** lyricServiceSummary(), main-5 §1.8: the names of the lyric services left on, or "Off" when none is. */
@Composable
private fun lyricServiceSummary(): String {
    val on by Prefs.LyricServices.collect()
    val names = LYRIC_SERVICES.indices.filter { LYRIC_SERVICES[it] in on }.map { LYRIC_SERVICE_NAMES[it] }
    return if (names.isEmpty()) stringResource(R.string.off) else names.joinToString(", ")
}
