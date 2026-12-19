package org.sonora.personal.ui.casting

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.R
import org.sonora.personal.data.text
import org.sonora.personal.state.Overlay
import org.sonora.personal.state.casting.CastControlsStep
import org.sonora.personal.state.casting.CastControlsViewModel
import org.sonora.personal.state.casting.CastPicker
import org.sonora.personal.state.casting.CastToStep
import org.sonora.personal.state.casting.CastToViewModel
import org.sonora.personal.data.casting.CastDevice
import org.sonora.personal.ui.LocalNavigator
import org.sonora.personal.ui.components.AppDialog
import org.sonora.personal.ui.components.DialogButton
import org.sonora.personal.ui.pageViewModel
import org.sonora.personal.ui.resolve
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.SonoraTheme

/** The old status text had its lines 1.2 times as far apart as the font sets them. Inter's own line is about
 *  1.21 times its size, so the lines stand about 1.45 times the size apart. */
private val PickerLineHeight = 1.45.em

/** cast(track) and castSend(track), main-2 §1.12: on the device already connected at once, else on one picked
 *  from those found nearby; once the device took the songs, its controls open. */
@Composable
internal fun CastToOverlay(overlay: Overlay.CastTo, dismiss: () -> Unit) {
    val vm = pageViewModel { CastToViewModel(it, overlay.track, overlay.list) }
    val navigator = LocalNavigator.current
    val step by vm.step.collectAsStateWithLifecycle()
    when (val now = step) {
        is CastToStep.Picking -> CastPickerDialog(now.picker, onDismiss = vm::closePicker, onPick = vm::connect)
        CastToStep.Waiting -> Quiet(overlay)
        CastToStep.Sent -> LaunchedEffect(Unit) {
            dismiss()
            navigator.show(Overlay.CastControls)
        }
        CastToStep.Closed -> LaunchedEffect(Unit) { dismiss() }
    }
}

/** While [overlay] draws nothing it tells the navigator so: Back then goes to the page under it, as it went past
 *  the old window's waiting steps, which were no dialogs, and what the overlay waits for still comes. */
@Composable
internal fun Quiet(overlay: Overlay) {
    val navigator = LocalNavigator.current
    DisposableEffect(navigator, overlay) {
        // show() keeps an overlay once, so the entry is found by its overlay.
        val id = navigator.state.value.overlays.lastOrNull { it.overlay == overlay }?.id
        if (id != null) navigator.quiet(id, true)
        onDispose { if (id != null) navigator.quiet(id, false) }
    }
}

/** The device picker: what it is doing, then the devices found, one row each. */
@Composable
private fun CastPickerDialog(picker: CastPicker, onDismiss: () -> Unit, onPick: (CastDevice) -> Unit) {
    val palette = SonoraTheme.palette
    AppDialog(onDismiss, title = stringResource(R.string.cast_to), negative = DialogButton(text(R.string.cancel))) {
        Column(Modifier.fillMaxWidth().padding(start = 22.dp, top = 8.dp, end = 22.dp, bottom = 4.dp)) {
            Text(
                picker.status.resolve(),
                Modifier.padding(top = 8.dp, bottom = 10.dp),
                color = palette.muted,
                style = AppType.text(13).copy(lineHeight = PickerLineHeight),
            )
            for (device in picker.devices) {
                key(device.id) {
                    Text(
                        device.name,
                        Modifier
                            .fillMaxWidth()
                            .clickable { onPick(device) }
                            .padding(start = 4.dp, top = 13.dp, end = 4.dp, bottom = 13.dp),
                        color = palette.text,
                        style = AppType.text(15),
                    )
                }
            }
        }
    }
}

/** castPanel(), main-2 §1.12: the remote of the Cast device, read again every 2 s and 700 ms after a key; it
 *  goes away by itself when the device is no longer connected. */
@Composable
internal fun CastControlsOverlay(dismiss: () -> Unit) {
    val vm = pageViewModel { CastControlsViewModel(it) }
    val step by vm.step.collectAsStateWithLifecycle()
    when (val now = step) {
        is CastControlsStep.Showing -> RemotePanel(
            title = now.device,
            now = now.now,
            stopLabel = R.string.cast_stop,
            onDismiss = vm::close,
            onPrevious = vm::previous,
            onPlayPause = vm::toggle,
            onNext = vm::next,
            onStop = vm::stop,
            onQuieter = vm::quieter,
            onLouder = vm::louder,
        )
        CastControlsStep.Closed -> LaunchedEffect(Unit) { dismiss() }
    }
}
