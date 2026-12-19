package org.sonora.personal.ui.playbacksettings

import android.os.SystemClock
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.R
import org.sonora.personal.state.Destination
import org.sonora.personal.state.playbacksettings.PlaybackSettingsViewModel
import org.sonora.personal.state.playbacksettings.QUALITY_LABELS
import org.sonora.personal.state.playbacksettings.sleepMinutesLeft
import org.sonora.personal.ui.LocalNavigator
import org.sonora.personal.ui.components.SettingGroup
import org.sonora.personal.ui.components.SettingRow
import org.sonora.personal.ui.components.SettingSection
import org.sonora.personal.ui.components.ToggleSwitch
import org.sonora.personal.ui.components.ValueChevron
import org.sonora.personal.ui.pageViewModel
import org.sonora.personal.ui.resolve

/** playbackSettings(): the rows of the Playback tab, from its heading to the last row of the storage group. The
 *  settings page places this in its list under the tab strip. */
@Composable
fun PlaybackSettings(modifier: Modifier = Modifier) {
    val model = pageViewModel { PlaybackSettingsViewModel(it) }
    val state by model.state.collectAsStateWithLifecycle()
    val equalizer by model.equalizer.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    // The chooser that is open, by name, so that it is still open after the window was made again.
    var open by rememberSaveable { mutableStateOf<String?>(null) }

    // The old tab read the cache's size, and which servers are signed in, every time it drew its rows.
    LaunchedEffect(model) { model.shown() }

    Column(modifier) {
        SettingSection(R.string.settings_playback)
        SettingGroup(R.string.settings_playback)

        // Worked out when the row is drawn, as the old row was: the repository reads sleepAt again a moment after
        // a choice, and that redraws the row. Every other redraw of the old tab (state.redraws) works it out anew.
        val left = state.redraws.let { sleepMinutesLeft(state.sleepAt, SystemClock.elapsedRealtime()) }
        SettingRow(
            stringResource(R.string.sleep_timer),
            stringResource(R.string.sleep_timer_detail),
            onClick = { open = Chooser.Sleep.name },
        ) {
            ValueChevron(if (left == 0L) stringResource(R.string.off) else stringResource(R.string.sleep_left, left.toInt()))
        }
        SettingRow(stringResource(R.string.keep_awake), stringResource(R.string.keep_awake_detail)) {
            ToggleSwitch(state.keepAwake, model::setKeepAwake)
        }
        SettingRow(
            stringResource(R.string.stream_quality),
            stringResource(R.string.stream_quality_detail),
            onClick = { open = Chooser.Quality.name },
        ) {
            ValueChevron(stringResource(QUALITY_LABELS[state.quality.coerceIn(0, QUALITY_LABELS.size - 1)]))
        }
        if (state.formatShown) {
            val names = formatNames()
            SettingRow(
                stringResource(R.string.server_format),
                stringResource(R.string.server_format_detail),
                onClick = { open = Chooser.Format.name },
            ) {
                ValueChevron(names[state.format.coerceIn(0, names.size - 1)].resolve())
            }
        }
        if (state.equalizerShown) {
            SettingRow(
                stringResource(R.string.equalizer),
                stringResource(R.string.equalizer_detail),
                onClick = model::openEqualizer,
            ) {
                ValueChevron(stringResource(state.equalizer))
            }
        }
        SettingRow(stringResource(R.string.show_video), stringResource(R.string.show_video_detail)) {
            ToggleSwitch(state.showVideo, model::setShowVideo)
        }
        SettingRow(stringResource(R.string.sponsorblock), stringResource(R.string.sponsorblock_detail)) {
            ToggleSwitch(state.sponsorBlock, model::setSponsorBlock)
        }

        SettingGroup(R.string.settings_storage)
        SettingRow(
            stringResource(R.string.downloads),
            stringResource(R.string.downloads_detail),
            onClick = { navigator.open(Destination.Downloads) },
        ) {
            ValueChevron(state.downloaded)
        }
        // The only place the Wi-Fi switch exists; downloads read it before they start.
        SettingRow(stringResource(R.string.download_wifi), stringResource(R.string.download_wifi_detail)) {
            ToggleSwitch(state.downloadWifi, model::setDownloadWifi)
        }
        SettingRow(
            stringResource(R.string.cache_limit),
            stringResource(R.string.cache_limit_detail),
            onClick = { open = Chooser.CacheLimit.name },
        ) {
            ValueChevron(state.cacheLimit)
        }
        SettingRow(
            stringResource(R.string.cache_clear),
            stringResource(R.string.cache_clear_detail),
            onClick = { open = Chooser.ClearCache.name },
        ) {
            ValueChevron(state.cached)
        }
    }

    val chooser = open?.let { name -> Chooser.entries.firstOrNull { it.name == name } }
    if (chooser != null) PlaybackChooser(chooser, state, model) { open = null }
    if (equalizer != null) EqualizerDialog(model)
}
