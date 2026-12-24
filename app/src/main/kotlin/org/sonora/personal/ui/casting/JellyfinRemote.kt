package org.sonora.personal.ui.casting

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.R
import org.sonora.personal.data.casting.RemoteCommand
import org.sonora.personal.data.casting.RemoteNow
import org.sonora.personal.data.plain
import org.sonora.personal.data.text
import org.sonora.personal.state.Overlay
import org.sonora.personal.state.casting.PickPlayerStep
import org.sonora.personal.state.casting.PickPlayerViewModel
import org.sonora.personal.ui.components.AppDialog
import org.sonora.personal.ui.components.ChoiceDialog
import org.sonora.personal.ui.components.DialogButton
import org.sonora.personal.ui.components.Pill
import org.sonora.personal.ui.pageViewModel
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.SonoraTheme

/** pickPlayer(play) and remotePanel(player), main-2 §1.11: the Jellyfin server's other players, then the remote
 *  of the one picked. While the players are read, and while a song is sent, no dialog shows: the status line and
 *  the toasts say what happens. */
@Composable
internal fun PickPlayerOverlay(overlay: Overlay.PickPlayer, dismiss: () -> Unit) {
    val vm = pageViewModel { PickPlayerViewModel(it, overlay.track, overlay.list) }
    val step by vm.step.collectAsStateWithLifecycle()
    when (val now = step) {
        PickPlayerStep.Loading, PickPlayerStep.Sending -> Quiet(overlay)
        is PickPlayerStep.Choosing -> {
            // A player's name and program, and on a second line what it plays when it plays something.
            val labels = remember(now) {
                now.players.map { player ->
                    val playing = player.now.title
                    plain(player.name + " · " + player.client + if (playing.isEmpty()) "" else "\n" + playing)
                }
            }
            ChoiceDialog(title = text(vm.title), labels = labels, onDismiss = vm::closeList) { index ->
                vm.pick(now.players[index])
            }
        }
        is PickPlayerStep.Remote -> RemotePanel(
            title = now.name,
            now = now.now,
            stopLabel = R.string.remote_stop,
            onDismiss = vm::closeRemote,
            onPrevious = { vm.command(RemoteCommand.PREVIOUS) },
            onPlayPause = { vm.command(RemoteCommand.PLAY_PAUSE) },
            onNext = { vm.command(RemoteCommand.NEXT) },
            onStop = { vm.command(RemoteCommand.STOP) },
            onQuieter = { vm.command(RemoteCommand.QUIETER) },
            onLouder = { vm.command(RemoteCommand.LOUDER) },
        )
        PickPlayerStep.Closed -> LaunchedEffect(Unit) { dismiss() }
    }
}

/** The remote-control dialog another player gets (a Jellyfin player, the Cast device): what it plays, a line
 *  about it, and two rows of three keys. Close is the only button of the dialog. */
@Composable
internal fun RemotePanel(
    title: String,
    now: RemoteNow,
    @StringRes stopLabel: Int,
    onDismiss: () -> Unit,
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onStop: () -> Unit,
    onQuieter: () -> Unit,
    onLouder: () -> Unit,
) {
    val palette = SonoraTheme.palette
    AppDialog(onDismiss, title = title, negative = DialogButton(text(R.string.close))) {
        Column(Modifier.fillMaxWidth().padding(start = 22.dp, top = 10.dp, end = 22.dp, bottom = 4.dp)) {
            Text(
                now.title.ifEmpty { stringResource(R.string.remote_idle) },
                color = palette.text,
                style = AppType.text(15, semibold = true),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                detailLine(now),
                Modifier.padding(top = 3.dp, bottom = 14.dp),
                color = palette.muted,
                style = AppType.text(12),
            )
            Row(Modifier.fillMaxWidth()) {
                RemoteKey(R.string.previous, primary = false, onClick = onPrevious)
                RemoteKey(R.string.remote_play_pause, primary = true, onClick = onPlayPause)
                RemoteKey(R.string.next, primary = false, onClick = onNext)
            }
            Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp)) {
                RemoteKey(stopLabel, primary = false, onClick = onStop)
                RemoteKey(R.string.remote_quieter, primary = false, onClick = onQuieter)
                RemoteKey(R.string.remote_louder, primary = false, onClick = onLouder)
            }
        }
    }
}

/** The artist, "Paused" when something plays and is paused, and the volume when it is known, joined by " · ". */
@Composable
private fun detailLine(now: RemoteNow): String {
    val parts = ArrayList<String>(3)
    if (now.artist.isNotEmpty()) parts.add(now.artist)
    if (now.title.isNotEmpty() && now.paused) parts.add(stringResource(R.string.remote_paused))
    if (now.volume >= 0) parts.add(stringResource(R.string.remote_volume, now.volume))
    return parts.joinToString(" · ")
}

/** One key of the remote: an equal share of the row, 38dp high, 8dp clear on its right. */
@Composable
private fun RowScope.RemoteKey(@StringRes label: Int, primary: Boolean, onClick: () -> Unit) {
    Pill(
        stringResource(label),
        primary,
        Modifier.weight(1f).padding(end = 8.dp).height(38.dp),
        onClick = onClick,
    )
}
