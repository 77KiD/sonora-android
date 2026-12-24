package org.sonora.personal.ui.scrobbling

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.R
import org.sonora.personal.data.UiText
import org.sonora.personal.data.plain
import org.sonora.personal.data.scrobbleName
import org.sonora.personal.data.scrobbling.ScrobbleAccount
import org.sonora.personal.data.text
import org.sonora.personal.state.Destination
import org.sonora.personal.state.scrobbling.ScrobblingViewModel
import org.sonora.personal.state.scrobbling.scrobbleDetail
import org.sonora.personal.ui.LocalNavigator
import org.sonora.personal.ui.components.ConfirmDialog
import org.sonora.personal.ui.components.PageScaffold
import org.sonora.personal.ui.components.PageTitle
import org.sonora.personal.ui.components.SettingGroup
import org.sonora.personal.ui.components.SettingRow
import org.sonora.personal.ui.components.ToggleSwitch
import org.sonora.personal.ui.components.ValueChevron
import org.sonora.personal.ui.pageViewModel
import org.sonora.personal.ui.resolve
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.SonoraTheme
import org.sonora.personal.ui.theme.sourceLabel

/** scrobblingPage(): the way back to Settings, the title, one row per service in Scrobbler.SERVICES order and,
 *  when a streaming service is signed in, a switch per such service for whether its plays are reported. No pull
 *  to refresh. */
@Composable
fun ScrobblingPage() {
    val vm = pageViewModel(key = "scrobbling:page") { ScrobblingViewModel(it) }
    val state by vm.state.collectAsStateWithLifecycle()
    val form by vm.form.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    // The linked service whose Disconnect question is open.
    var disconnecting by rememberSaveable { mutableStateOf<String?>(null) }

    PageScaffold(refresh = false) {
        item(key = "scrobbling:crumb") {
            Text(
                "‹  " + stringResource(R.string.settings),
                Modifier
                    .fillMaxWidth()
                    // The old crumb was plain text with a listener: a press showed nothing.
                    .clickable(interactionSource = null, indication = null, role = Role.Button) {
                        navigator.open(Destination.Settings)
                    }
                    .padding(start = 2.dp, top = 14.dp),
                color = SonoraTheme.palette.muted,
                style = AppType.text(12),
            )
        }
        item(key = "scrobbling:title") { PageTitle(stringResource(R.string.scrobbling)) }
        if (!state.loaded) return@PageScaffold
        items(state.services, key = { "scrobbling:service:" + it.service }) { account ->
            val service = account.service
            if (!account.linked) {
                SettingRow(
                    title = scrobbleName(service),
                    detail = scrobbleDetail(service)?.let { stringResource(it) },
                    onClick = { vm.openForm(service) },
                    control = { ValueChevron(stringResource(R.string.scrobble_connect)) },
                )
            } else {
                // The switch pauses the service; a tap on the row offers to unlink it.
                SettingRow(
                    title = scrobbleName(service),
                    detail = linkedDetail(account).resolve(),
                    onClick = { disconnecting = service },
                    control = { ToggleSwitch(account.enabled) { on -> vm.setEnabled(service, on) } },
                )
            }
        }
        // A service that already reports its own plays is switched off here, so no listen counts twice.
        if (state.sources.isEmpty()) return@PageScaffold
        item(key = "scrobbling:sources") { SettingGroup(R.string.streaming_services) }
        items(state.sources, key = { "scrobbling:source:" + it.source }) { from ->
            val label = stringResource(sourceLabel(from.source))
            SettingRow(
                title = stringResource(R.string.scrobble_source, label),
                detail = stringResource(R.string.scrobble_source_detail, label),
                control = { ToggleSwitch(from.scrobbles) { on -> vm.setScrobbles(from.source, on) } },
            )
        }
    }

    val asked = disconnecting
    if (asked != null) {
        // The question is only for a service that is still linked.
        val account = state.services.firstOrNull { it.service == asked }
        if (account != null && account.linked) {
            ConfirmDialog(
                title = plain(scrobbleName(asked)),
                message = linkedDetail(account),
                confirm = text(R.string.scrobble_disconnect),
                onDismiss = { disconnecting = null },
                onConfirm = { vm.forget(asked) },
            )
        }
    }

    form?.let { open ->
        ScrobbleConnectDialog(
            service = open.service,
            busy = open.busy,
            onDismiss = vm::closeForm,
            onConnect = { values -> vm.connect(open.service, values) },
        )
    }
}

/** What a linked service's row says: the key was refused, or whose account it is when the service named one. */
private fun linkedDetail(account: ScrobbleAccount): UiText = when {
    account.keyRefused -> text(R.string.scrobble_key_refused)
    account.name.isEmpty() -> text(R.string.scrobble_on)
    else -> text(R.string.scrobble_as, account.name)
}
