package org.sonora.personal.ui.accounts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.R
import org.sonora.personal.data.Sources
import org.sonora.personal.data.accounts.signIn
import org.sonora.personal.data.plain
import org.sonora.personal.data.text
import org.sonora.personal.state.Destination
import org.sonora.personal.state.Overlay
import org.sonora.personal.state.accounts.AccountsViewModel
import org.sonora.personal.state.accounts.ServiceAction
import org.sonora.personal.ui.LocalActions
import org.sonora.personal.ui.LocalContainer
import org.sonora.personal.ui.LocalNavigator
import org.sonora.personal.ui.components.ChoiceDialog
import org.sonora.personal.ui.components.ConfirmDialog
import org.sonora.personal.ui.components.SingleChoiceDialog
import org.sonora.personal.ui.theme.sourceLabel

/** A dialog of the Streaming services page, open while it is the page's [Sheet]. */
@Immutable
sealed interface Sheet {
    /** choose(title, labels, actions): an account's action list. */
    data class Actions(val title: Int, val kind: String, val actions: List<ServiceAction>) : Sheet
    /** confirmSignOut(label, action). */
    data class SignOut(val action: ServiceAction, val kind: String) : Sheet
    /** avatarActions(). */
    data object Avatar : Sheet
}

/** What a tap on a service card opens (youtubeActions, spotifyActions, serverActions): a list, a sign-in
 *  screen, or a dialog another package owns. The local music and computer cards open theirs directly. */
fun AccountsViewModel.tapped(kind: String, open: (Sheet) -> Unit, show: (Overlay) -> Unit) {
    val now = state.value
    when (kind) {
        Sources.YOUTUBE -> {
            if (!now.signedIn(kind)) signInYouTube() else open(Sheet.Actions(R.string.youtube, kind, youtubeActions()))
        }
        Sources.SPOTIFY -> {
            val actions = spotifyActions()
            // With nothing to offer while the account is busy, it says what it is doing instead of an empty list.
            if (actions.isEmpty()) spotifyStatus() else open(Sheet.Actions(R.string.spotify, kind, actions))
        }
        else -> when {
            now.signedIn(kind) -> open(Sheet.Actions(sourceLabel(kind), kind, serverActions(kind)))
            // Deezer and Apple Music sign in on the service's own website, as the desktop's sign-in window does.
            kind == Sources.DEEZER || kind == Sources.APPLEMUSIC -> signInWeb(kind)
            else -> show(Overlay.ServerSignIn(kind))
        }
    }
}

/** The page's dialogs: the action lists, the sign-out question, the picture's choices, and the two lists that
 *  are read first (the YouTube Music accounts, the Deezer profiles). */
@Composable
fun AccountsDialogs(vm: AccountsViewModel, sheet: Sheet?, setSheet: (Sheet?) -> Unit) {
    val navigator = LocalNavigator.current
    val actions = LocalActions.current
    when (sheet) {
        is Sheet.Actions -> ChoiceDialog(
            title = text(sheet.title),
            labels = remember(sheet) { sheet.actions.map { text(it.label) } },
            onDismiss = { setSheet(null) },
        ) { index ->
            when (val action = sheet.actions[index]) {
                ServiceAction.SpotifyDevices -> navigator.show(Overlay.SpotifyDevices)
                ServiceAction.SyncSpotify, ServiceAction.SyncYouTube, ServiceAction.SyncServer -> vm.sync(sheet.kind)
                ServiceAction.SpotifyRelogin, ServiceAction.SpotifySignIn -> actions.loginSpotify()
                ServiceAction.SpotifyClient -> navigator.show(Overlay.SpotifyClient)
                ServiceAction.ChooseYouTube -> vm.listYouTube()
                ServiceAction.Use -> {
                    actions.selectSource(sheet.kind)
                    navigator.open(Destination.Home)
                }
                ServiceAction.Libraries -> navigator.show(Overlay.ChooseLibraries(sheet.kind))
                ServiceAction.Players -> navigator.show(Overlay.PickPlayer())
                ServiceAction.DeezerProfiles -> vm.listDeezer()
                ServiceAction.SpotifySignOut, ServiceAction.YouTubeSignOut, ServiceAction.ServerSignOut ->
                    setSheet(Sheet.SignOut(action, sheet.kind))
            }
        }
        is Sheet.SignOut -> ConfirmSignOut(sheet.action.label, onDismiss = { setSheet(null) }) {
            vm.signOut(sheet.action, sheet.kind)
        }
        Sheet.Avatar -> AvatarDialog(onDismiss = { setSheet(null) })
        null -> {}
    }

    val identities by vm.identities.collectAsStateWithLifecycle()
    identities?.let { found ->
        ChoiceDialog(
            title = text(R.string.youtube_select_account),
            labels = remember(found) { found.map { plain(it.name) } },
            onDismiss = vm::closeIdentities,
        ) { index -> vm.chooseYouTube(found[index]) }
    }

    val profiles by vm.profiles.collectAsStateWithLifecycle()
    profiles?.let { found ->
        // A profile's name, then what Deezer says of it when it says anything.
        val labels = remember(found) {
            found.map { plain(it.name + if (it.detail.isEmpty()) "" else " · " + it.detail) }
        }
        SingleChoiceDialog(
            title = text(R.string.deezer_profiles),
            labels = labels,
            selected = found.indexOfFirst { it.current },
            onDismiss = vm::closeProfiles,
        ) { index -> vm.chooseDeezer(found[index]) }
    }
}

/** confirmSignOut(label, action), main-4 §1.1.5: titled and confirmed with the same words, with what signing
 *  out removes as its message. */
@Composable
fun ConfirmSignOut(label: Int, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    ConfirmDialog(
        title = text(label),
        message = text(R.string.sign_out_detail),
        confirm = text(label),
        onDismiss = onDismiss,
        onConfirm = onConfirm,
    )
}

/** avatarActions(), main-2 §1.22: the gallery, a file, and removing the picture when there is one. The
 *  choosers outlive the dialog: what is picked is kept whether or not the dialog's opener is still there. */
@Composable
fun AvatarDialog(onDismiss: () -> Unit) {
    val container = LocalContainer.current
    val signIn = remember(container) { container.signIn }
    val picture by container.avatar.picture.collectAsStateWithLifecycle()
    val labels = remember(picture != null) {
        val out = arrayListOf(text(R.string.avatar_pick), text(R.string.avatar_file))
        if (picture != null) out.add(text(R.string.avatar_remove))
        out
    }
    ChoiceDialog(title = text(R.string.avatar_custom), labels = labels, onDismiss = onDismiss) { index ->
        when (index) {
            0 -> signIn.pickAvatar(fromFile = false)
            1 -> signIn.pickAvatar(fromFile = true)
            // A delete that fails is said by the picture's own store.
            else -> container.avatar.remove()
        }
    }
}
