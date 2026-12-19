package org.sonora.personal.ui.playbacksettings

import androidx.compose.runtime.Composable
import org.sonora.personal.R
import org.sonora.personal.data.UiText
import org.sonora.personal.data.plain
import org.sonora.personal.data.text
import org.sonora.personal.state.playbacksettings.FORMATS
import org.sonora.personal.state.playbacksettings.PlaybackSettingsState
import org.sonora.personal.state.playbacksettings.PlaybackSettingsViewModel
import org.sonora.personal.state.playbacksettings.QUALITY_LABELS
import org.sonora.personal.state.playbacksettings.SLEEP_MINUTES
import org.sonora.personal.ui.components.ChoiceDialog
import org.sonora.personal.ui.components.ConfirmDialog
import org.sonora.personal.ui.components.SingleChoiceDialog

/** The small dialogs a row of the Playback tab opens. The equalizer has a file of its own. */
internal enum class Chooser { Sleep, Quality, Format, CacheLimit, ClearCache }

/** formatNames(): the name of each entry of FORMATS; the last three are the formats' own names in every language. */
internal fun formatNames(): List<UiText> =
    listOf(text(R.string.format_auto), text(R.string.format_original), plain("MP3"), plain("AAC"), plain("Opus"))

/** The open chooser. Each closes itself on a pick ([onDismiss] first, then the change), as the old ones did; the
 *  rows then follow the stored value, which is the old "showRows() when the page is settings". */
@Composable
internal fun PlaybackChooser(
    chooser: Chooser,
    state: PlaybackSettingsState,
    model: PlaybackSettingsViewModel,
    onDismiss: () -> Unit,
) {
    when (chooser) {
        Chooser.Sleep -> ChooseSleep(model, onDismiss)
        Chooser.Quality -> SingleChoiceDialog(
            text(R.string.stream_quality),
            QUALITY_LABELS.map { text(it) },
            state.quality,
            onDismiss,
            model::setQuality,
        )
        Chooser.Format -> SingleChoiceDialog(
            text(R.string.server_format),
            formatNames(),
            state.format.coerceIn(0, FORMATS.size - 1),
            onDismiss,
            model::setFormat,
        )
        Chooser.CacheLimit -> SingleChoiceDialog(
            text(R.string.cache_limit),
            state.cacheLimits.map { plain(it) },
            state.cacheLimitIndex,
            onDismiss,
            model::setCacheLimit,
        )
        Chooser.ClearCache -> ConfirmDialog(
            text(R.string.cache_clear),
            text(R.string.cache_clear_detail),
            text(R.string.cache_clear),
            onDismiss,
            model::clearCache,
        )
    }
}

/** chooseSleep(): Off and five lengths of time, and Cancel. */
@Composable
private fun ChooseSleep(model: PlaybackSettingsViewModel, onDismiss: () -> Unit) {
    val labels = SLEEP_MINUTES.map { if (it == 0) text(R.string.off) else text(R.string.minutes_n, it) }
    ChoiceDialog(text(R.string.sleep_timer), labels, onDismiss) { which -> model.sleep(SLEEP_MINUTES[which]) }
}
