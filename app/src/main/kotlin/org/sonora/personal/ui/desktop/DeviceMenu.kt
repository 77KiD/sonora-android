package org.sonora.personal.ui.desktop

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.R
import org.sonora.personal.state.Overlay
import org.sonora.personal.state.desktop.DeviceDetail
import org.sonora.personal.state.desktop.DeviceMenuViewModel
import org.sonora.personal.ui.LocalNavigator
import org.sonora.personal.ui.components.DropMenu
import org.sonora.personal.ui.components.MenuRow
import org.sonora.personal.ui.components.MenuRule
import org.sonora.personal.ui.components.TintedIcon
import org.sonora.personal.ui.pageViewModel
import org.sonora.personal.ui.resolve
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.Dimens
import org.sonora.personal.ui.theme.SonoraTheme

/** The corners of a device row and of its shading while it sounds. */
private val RowShape = RoundedCornerShape(8.dp)

/** deviceMenu: where the music plays, as the computer's device button offers it. This phone and the paired
 *  computer (and Soloist for a Spotify song), each with what it plays and ticked while it sounds; picking the
 *  other one moves the song there. Casting and the link's own actions follow. With no computer paired: this
 *  phone, casting and a row that pairs one. */
@Composable
internal fun DeviceMenu(anchor: IntRect, dismiss: () -> Unit) {
    val menu = pageViewModel { DeviceMenuViewModel(it) }
    val state by menu.state.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    val palette = SonoraTheme.palette
    DropMenu(anchor, dismiss, width = Dimens.DeviceMenuWidth) {
        Text(
            stringResource(R.string.playback_device),
            Modifier.fillMaxWidth().padding(start = 10.dp, top = 6.dp, end = 10.dp, bottom = 4.dp),
            color = palette.muted,
            style = AppType.text(12),
        )
        DeviceRow(R.drawable.up_smartphone, stringResource(R.string.desktop_take), detail(state.phoneDetail), state.phoneSounds) {
            dismiss()
            menu.phoneTapped()
        }
        if (state.paired) {
            DeviceRow(R.drawable.up_monitor, stringResource(R.string.desktop_send), detail(state.computerDetail), state.computerSounds) {
                dismiss()
                menu.computerTapped()
            }
            // A Spotify song can also start on Soloist, the Spotify player desktop Sonora runs, through the Web API.
            if (state.soloist) {
                DeviceRow(R.drawable.up_spotify, stringResource(R.string.soloist_play), detail(state.soloistDetail), state.soloistChosen) {
                    dismiss()
                    menu.soloistTapped()
                }
            }
        }
        MenuRule()
        val song = state.phoneTrack
        if (state.castable && song != null) {
            MenuRow(R.drawable.up_external, palette.muted, stringResource(R.string.cast_to)) {
                dismiss()
                navigator.show(Overlay.CastTo(song, menu.castList()))
            }
        }
        // Not paired, the pairing dialog is what the link's actions show.
        if (state.paired) {
            MenuRow(R.drawable.up_settings, palette.muted, stringResource(R.string.desktop_link)) {
                dismiss()
                navigator.show(Overlay.DesktopActions)
            }
        } else {
            val label = stringResource(R.string.desktop_link) + " · " + stringResource(R.string.desktop_pair)
            MenuRow(R.drawable.up_monitor, palette.muted, label) {
                dismiss()
                navigator.show(Overlay.DesktopActions)
            }
        }
    }
}

/** The line under a device's name as it reads in the window's language. */
@Composable
private fun detail(said: DeviceDetail): String = when (said) {
    is DeviceDetail.Said -> said.text.resolve()
    is DeviceDetail.Plays ->
        if (said.paused) said.name + " · " + stringResource(R.string.remote_paused) else said.name
}

/** deviceRow and chosen: a device's mark, its name and under it what it plays. While it sounds the name is bold,
 *  the row shaded and ticked, as the menus mark the one chosen. */
@Composable
private fun DeviceRow(@DrawableRes mark: Int, label: String, detail: String, chosen: Boolean, onClick: () -> Unit) {
    val palette = SonoraTheme.palette
    val name = remember(chosen) { AppType.text(14, semibold = chosen) }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(RowShape)
            .then(if (chosen) Modifier.background(palette.rowActive) else Modifier)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TintedIcon(mark, palette.text, 19.dp)
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 8.dp)) {
            Text(label, color = palette.text, style = name, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                detail,
                Modifier.padding(top = 2.dp),
                color = palette.muted,
                style = AppType.small,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (chosen) TintedIcon(R.drawable.up_check, palette.text, 15.dp)
    }
}
