package org.sonora.personal.ui.playbacksettings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.roundToInt
import org.sonora.personal.R
import org.sonora.personal.data.text
import org.sonora.personal.state.playbacksettings.EQ_PRESETS
import org.sonora.personal.state.playbacksettings.PlaybackSettingsViewModel
import org.sonora.personal.state.playbacksettings.bandName
import org.sonora.personal.state.playbacksettings.decibels
import org.sonora.personal.ui.components.AppDialog
import org.sonora.personal.ui.components.ChoiceDialog
import org.sonora.personal.ui.components.DialogButton
import org.sonora.personal.ui.components.ToggleSwitch
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.SonoraTheme

/** chooseEqualizer(): the desktop's presets and its ten bands, heard as they are moved. Every change is stored
 *  at once, so Close is the only key and there is nothing to undo; the row of the settings page follows the
 *  stored value. */
@Composable
internal fun EqualizerDialog(model: PlaybackSettingsViewModel) {
    val shown by model.equalizer.collectAsStateWithLifecycle()
    val now = shown ?: return
    val palette = SonoraTheme.palette
    var presets by rememberSaveable { mutableStateOf(false) }
    val steps = (model.range * 4).roundToInt()

    AppDialog(
        onDismiss = model::closeEqualizer,
        title = stringResource(R.string.equalizer),
        positive = DialogButton(text(R.string.close)),
    ) {
        Column(
            Modifier
                .weight(1f, fill = false)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 22.dp, top = 8.dp, end = 22.dp),
        ) {
            // The platform's switch with its words before it: a tap anywhere on the line turns it.
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .toggleable(now.on, role = Role.Switch, onValueChange = model::setEqualizerOn),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.equalizer_on),
                    Modifier.weight(1f),
                    color = palette.text,
                    style = AppType.text(16),
                )
                ToggleSwitch(now.on, model::setEqualizerOn)
            }
            val presetName = stringResource(if (now.preset < 0) R.string.equalizer_custom else EQ_PRESETS[now.preset])
            PresetButton(stringResource(R.string.equalizer_preset, presetName)) { presets = true }
            model.bands.forEachIndexed { band, hz ->
                val gain = now.gains[band]
                val name = bandName(hz)
                Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(name, Modifier.width(34.dp), color = palette.text, style = AppType.body)
                    BandSlider(
                        step = ((gain + model.range) * 2).roundToInt(),
                        max = steps,
                        description = "$name Hz",
                        onStep = { model.setBand(band, it) },
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                    Text(
                        decibels(gain),
                        Modifier.width(62.dp),
                        color = palette.text,
                        style = AppType.body,
                        textAlign = TextAlign.End,
                    )
                }
            }
            Text(
                stringResource(R.string.equalizer_note),
                Modifier.alpha(0.7f).padding(top = 8.dp, bottom = 4.dp),
                color = palette.text,
                style = AppType.small,
            )
        }
    }

    if (presets) {
        ChoiceDialog(text(R.string.equalizer), EQ_PRESETS.map { text(it) }, { presets = false }, model::pickPreset)
    }
}

/** The preset key: a plain full-width button with its words as written, not in capitals. */
@Composable
private fun PresetButton(label: String, onClick: () -> Unit) {
    val palette = SonoraTheme.palette
    Box(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(palette.mutedBackground)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 36.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = palette.text, style = AppType.body, textAlign = TextAlign.Center)
    }
}

/** The side room the platform's seek bar kept clear on either end of its track, and its thumb. */
private val TrackInset = 16.dp
private val ThumbRadius = 9.dp

/** One band's slider: [max] + 1 steps, half a decibel each. Only a move made by the listener calls [onStep];
 *  a preset sets [step] and nothing is called back, as the old listener's fromUser check had it. A tap puts
 *  the thumb where it fell; a sideways drag moves it; an upward or downward one scrolls the dialog. */
@Composable
private fun BandSlider(step: Int, max: Int, description: String, onStep: (Int) -> Unit, modifier: Modifier) {
    val palette = SonoraTheme.palette
    val latest by rememberUpdatedState(onStep)
    val current by rememberUpdatedState(step)
    val mirrored = LocalLayoutDirection.current == LayoutDirection.Rtl
    // The step under a finger at x, on a track of the given width.
    val stepAt = remember(max, mirrored) {
        { x: Float, width: Float, inset: Float ->
            val track = (width - 2 * inset).coerceAtLeast(1f)
            val along = ((x - inset) / track).coerceIn(0f, 1f)
            ((if (mirrored) 1f - along else along) * max).roundToInt()
        }
    }
    Canvas(
        modifier
            .semantics {
                contentDescription = description
                progressBarRangeInfo = ProgressBarRangeInfo(step.toFloat(), 0f..max.toFloat(), max - 1)
                setProgress { value ->
                    val wanted = value.roundToInt().coerceIn(0, max)
                    if (wanted != current) latest(wanted)
                    true
                }
            }
            .pointerInput(max, mirrored) {
                val inset = TrackInset.toPx()
                detectTapGestures { at ->
                    val wanted = stepAt(at.x, size.width.toFloat(), inset)
                    if (wanted != current) latest(wanted)
                }
            }
            .pointerInput(max, mirrored) {
                val inset = TrackInset.toPx()
                detectHorizontalDragGestures(
                    onDragStart = { at ->
                        val wanted = stepAt(at.x, size.width.toFloat(), inset)
                        if (wanted != current) latest(wanted)
                    },
                ) { change, _ ->
                    change.consume()
                    val wanted = stepAt(change.position.x, size.width.toFloat(), inset)
                    if (wanted != current) latest(wanted)
                }
            },
    ) {
        val inset = TrackInset.toPx()
        val y = size.height / 2f
        val start = inset
        val end = size.width - inset
        val part = if (max > 0) step.toFloat() / max else 0f
        val thumbX = if (mirrored) end - (end - start) * part else start + (end - start) * part
        val line = 2.dp.toPx()
        drawLine(palette.primary.copy(alpha = 0.3f), Offset(start, y), Offset(end, y), line, StrokeCap.Round)
        drawLine(palette.primary, Offset(if (mirrored) end else start, y), Offset(thumbX, y), line, StrokeCap.Round)
        drawCircle(palette.primary, ThumbRadius.toPx(), Offset(thumbX, y))
    }
}
