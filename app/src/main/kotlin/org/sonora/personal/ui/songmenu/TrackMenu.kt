package org.sonora.personal.ui.songmenu

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import org.sonora.personal.R
import org.sonora.personal.data.UiText
import org.sonora.personal.data.plain
import org.sonora.personal.data.text
import org.sonora.personal.state.Overlay
import org.sonora.personal.state.songmenu.MenuItem
import org.sonora.personal.state.songmenu.SongMenuViewModel
import org.sonora.personal.ui.LocalActions
import org.sonora.personal.ui.LocalNavigator
import org.sonora.personal.ui.components.AppDialog
import org.sonora.personal.ui.components.ChoiceDialog
import org.sonora.personal.ui.components.NameDialog
import org.sonora.personal.ui.pageViewModel
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.SonoraTheme

/** Which of the menu's own dialogs is up. Closed takes the overlay away. */
private enum class Step { Menu, Playlists, NewPlaylist, Comments, Info, Closed }

/** trackMenu(track), main-2 §1.7: the song's long-press menu, then whichever of its own dialogs an item opens. */
@Composable
internal fun TrackMenu(menu: Overlay.TrackMenu, dismiss: () -> Unit) {
    val vm = pageViewModel { SongMenuViewModel(it, menu.track, menu.playlist, menu.list) }
    val actions = LocalActions.current
    val navigator = LocalNavigator.current
    var step by rememberSaveable { mutableStateOf(Step.Menu) }
    when (step) {
        Step.Menu -> MenuDialog(
            title = vm.track.title,
            items = vm.items,
            onDismiss = { step = Step.Closed },
            onPick = { item ->
                step = when (item) {
                    MenuItem.AddToPlaylist -> Step.Playlists
                    MenuItem.Comments -> Step.Comments
                    MenuItem.SongInfo -> Step.Info
                    else -> {
                        vm.run(item, actions, navigator)
                        Step.Closed
                    }
                }
            },
        )
        Step.Playlists -> AddToPlaylistDialog(
            vm = vm,
            // Called before a pick: "New playlist…" sets the step again right after.
            onDismiss = { step = Step.Closed },
            onNew = { step = Step.NewPlaylist },
        )
        Step.NewPlaylist -> NameDialog(
            title = text(R.string.playlist_new),
            initial = "",
            onDismiss = { step = Step.Closed },
            onName = { name -> vm.create(name, actions) },
        )
        Step.Comments -> CommentsDialog(vm, onDismiss = { step = Step.Closed })
        Step.Info -> SongInfoDialog(vm, onDismiss = { step = Step.Closed })
        Step.Closed -> LaunchedEffect(Unit) { dismiss() }
    }
}

/** The menu itself: a dialog titled with the song, a plain list of items and no buttons. Picking an item closes
 *  it ([onDismiss] first, then [onPick]). */
@Composable
private fun MenuDialog(title: String, items: List<MenuItem>, onDismiss: () -> Unit, onPick: (MenuItem) -> Unit) {
    AppDialog(onDismiss, title) {
        // Read inside the dialog: opened from the full screen player, the dialog has the theme's own colours.
        val palette = SonoraTheme.palette
        Column(
            Modifier
                .weight(1f, fill = false)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(top = 8.dp, bottom = 8.dp),
        ) {
            for (item in items) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button) {
                            onDismiss()
                            onPick(item)
                        }
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 24.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(item.label), Modifier.weight(1f), color = palette.text, style = AppType.text(16))
                }
            }
        }
    }
}

/** addToPlaylist(track), main-2 §1.8: "New playlist…" and then the service's playlists, with Cancel. */
@Composable
private fun AddToPlaylistDialog(vm: SongMenuViewModel, onDismiss: () -> Unit, onNew: () -> Unit) {
    val actions = LocalActions.current
    // Read once when the list opens, as the old dialog read the stored playlists.
    val lists = remember(vm) { vm.playlists() }
    val labels: List<UiText> = remember(lists) { listOf(text(R.string.playlist_new)) + lists.map { plain(it.title) } }
    ChoiceDialog(
        title = text(R.string.playlist_add),
        labels = labels,
        onDismiss = onDismiss,
        onPick = { index -> if (index == 0) onNew() else vm.add(lists[index - 1], actions) },
    )
}
