package org.sonora.personal.ui.casting

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.roundToInt
import org.sonora.personal.R
import org.sonora.personal.data.casting.SpotifyDevice
import org.sonora.personal.data.text
import org.sonora.personal.state.casting.SpotifyDevicesStep
import org.sonora.personal.state.casting.SpotifyDevicesViewModel
import org.sonora.personal.ui.components.AppDialog
import org.sonora.personal.ui.components.DialogButton
import org.sonora.personal.ui.components.DialogMessage
import org.sonora.personal.ui.pageViewModel
import org.sonora.personal.ui.resolve
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.SonoraTheme

/** The platform button's corners, as its default background drew them. */
private val DeviceButtonShape = RoundedCornerShape(2.dp)

/** spotifyDevices(), main-2 §1.17: first a dialog that waits (and says so when nothing was found), then the
 *  devices: Soloist first, the one in use marked and given its volume, and another one takes the music over when
 *  it is picked. */
@Composable
internal fun SpotifyDevicesOverlay(dismiss: () -> Unit) {
    val vm = pageViewModel { SpotifyDevicesViewModel(it) }
    val step by vm.step.collectAsStateWithLifecycle()
    val title = stringResource(R.string.spotify_devices)
    when (val now = step) {
        is SpotifyDevicesStep.Waiting -> AppDialog(dismiss, title = title, negative = DialogButton(text(R.string.close))) {
            DialogMessage(now.message.resolve())
        }
        is SpotifyDevicesStep.Listed -> AppDialog(dismiss, title = title, negative = DialogButton(text(R.string.close))) {
            val palette = SonoraTheme.palette
            Column(
                Modifier
                    .weight(1f, fill = false)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 18.dp, top = 8.dp, end = 18.dp),
            ) {
                if (now.found.soloistMissing) {
                    Text(
                        stringResource(R.string.soloist_missing),
                        Modifier.padding(start = 6.dp, top = 4.dp, bottom = 6.dp),
                        color = palette.muted,
                        style = AppType.text(14),
                    )
                }
                for (device in now.found.devices) {
                    key(device.id) {
                        val inUse = if (device.active) " · " + stringResource(R.string.in_use) else ""
                        DeviceButton(device.name + " · " + device.type + inUse, enabled = !device.restricted) {
                            dismiss()
                            vm.pick(device)
                        }
                        device.volume?.let { percent -> DeviceVolume(percent) { level -> vm.volume(device, level) } }
                    }
                }
            }
        }
    }
}

/** What was a platform Button: full width, its words as they are written, switched off for a restricted device. */
@Composable
private fun DeviceButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    val palette = SonoraTheme.palette
    val words = if (enabled) palette.text else palette.muted.copy(alpha = palette.muted.alpha * 0.5f)
    // The platform button kept 4dp clear at its sides and 6dp above and below inside its 48dp.
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 6.dp)
            .heightIn(min = 36.dp)
            .clip(DeviceButtonShape)
            .background(palette.mutedBackground)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = words, style = AppType.text(14, semibold = true), textAlign = TextAlign.Center)
    }
}

/** The volume of the device in use: a label that follows the finger and a bar that sends the level only when it
 *  is let go. */
@Composable
private fun DeviceVolume(percent: Int, onLevel: (Int) -> Unit) {
    var level by remember { mutableIntStateOf(percent) }
    Text(
        stringResource(R.string.spotify_device_volume, level),
        Modifier.padding(start = 6.dp, top = 6.dp),
        color = SonoraTheme.palette.muted,
        style = AppType.text(14),
    )
    Slider(
        value = level.toFloat(),
        onValueChange = { level = it.roundToInt().coerceIn(0, 100) },
        onValueChangeFinished = { onLevel(level) },
        valueRange = 0f..100f,
        modifier = Modifier.fillMaxWidth().height(40.dp),
    )
}
