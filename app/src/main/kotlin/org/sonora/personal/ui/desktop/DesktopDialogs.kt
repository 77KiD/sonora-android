package org.sonora.personal.ui.desktop

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.R
import org.sonora.personal.data.text
import org.sonora.personal.state.desktop.DesktopLinkViewModel
import org.sonora.personal.state.desktop.DesktopOfferViewModel
import org.sonora.personal.state.desktop.DesktopPairViewModel
import org.sonora.personal.ui.LocalContainer
import org.sonora.personal.ui.components.AppDialog
import org.sonora.personal.ui.components.ChoiceDialog
import org.sonora.personal.ui.components.DialogButton
import org.sonora.personal.ui.components.DialogMessage
import org.sonora.personal.ui.components.FormField
import org.sonora.personal.ui.pageViewModel
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.SonoraTheme

/** The note under the pairing fields: 12sp, a quarter more room between the lines (Inter's own line is 1.21em). */
private val NoteStyle = AppType.text(12).copy(lineHeight = 1.51.em)

/** The address: plain text that the keyboard neither suggests nor corrects. */
private val HostKeyboard = KeyboardOptions(keyboardType = KeyboardType.Text, autoCorrectEnabled = false)

/** The pairing code: capitals, no suggestions. */
private val CodeKeyboard = KeyboardOptions(
    capitalization = KeyboardCapitalization.Characters,
    keyboardType = KeyboardType.Text,
    autoCorrectEnabled = false,
)

/** offerDesktop, run each time the window's interface is made: the offer of a computer found on this network,
 *  and the pairing dialog its Link key opens. */
@Composable
internal fun DesktopOffer() {
    val offer = pageViewModel { DesktopOfferViewModel(it) }
    LaunchedEffect(offer) { offer.look() }
    val name by offer.offer.collectAsStateWithLifecycle()
    var pairing by rememberSaveable { mutableStateOf(false) }
    name?.let { found ->
        OfferDialog(
            name = found,
            onClose = offer::close,
            onNever = offer::never,
            onLink = { pairing = true },
        )
    }
    if (pairing) {
        val pair = pageViewModel { DesktopPairViewModel(it) }
        PairDialog(pair) {
            pairing = false
            // This store outlives the dialog: the next opening starts afresh.
            pair.closed()
        }
    }
}

/** The offer: Link opens the pairing dialog, Not now asks again next time, Don't ask again never asks again. */
@Composable
private fun OfferDialog(name: String, onClose: () -> Unit, onNever: () -> Unit, onLink: () -> Unit) {
    AppDialog(
        onDismiss = onClose,
        title = stringResource(R.string.desktop_link),
        negative = DialogButton(text(R.string.desktop_offer_later)),
        neutral = DialogButton(text(R.string.desktop_offer_never), onClick = onNever),
        positive = DialogButton(text(R.string.desktop_offer_yes), onClick = onLink),
    ) {
        DialogMessage(stringResource(R.string.desktop_offer, name))
    }
}

/** pairDesktop: the address and the code. Pair does not close the dialog: it is off while the computer is asked,
 *  the dialog closes once the code is taken and stays when it is not. */
@Composable
internal fun PairDialog(pair: DesktopPairViewModel, onDismiss: () -> Unit) {
    LaunchedEffect(pair) { pair.start() }
    val form by pair.state.collectAsStateWithLifecycle()
    LaunchedEffect(form.done) { if (form.done) onDismiss() }
    val palette = SonoraTheme.palette
    val note = stringResource(R.string.desktop_pair_note)
    AppDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.desktop_pair),
        negative = DialogButton(text(R.string.cancel)),
        positive = DialogButton(text(R.string.desktop_pair_now), enabled = !form.busy, closes = false) { pair.pair() },
    ) {
        Column(
            Modifier
                .weight(1f, fill = false)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 22.dp, top = 6.dp, end = 22.dp),
        ) {
            FormField(form.host, pair::host, R.string.desktop_address_hint, keyboard = HostKeyboard)
            FormField(form.code, pair::code, R.string.desktop_code_hint, keyboard = CodeKeyboard)
            Text(
                if (form.found.isEmpty()) note else stringResource(R.string.desktop_found, form.found) + "\n\n" + note,
                Modifier.fillMaxWidth().padding(start = 4.dp, top = 10.dp, end = 4.dp),
                color = palette.muted,
                style = NoteStyle,
            )
        }
    }
}

/** desktopActions: the pairing dialog while no computer is paired, else the link's three actions. Which one is
 *  decided as it opens. */
@Composable
internal fun DesktopActionsDialog(dismiss: () -> Unit) {
    val container = LocalContainer.current
    val paired = remember { container.desktop.link.value.paired }
    if (!paired) {
        PairDialog(pageViewModel { DesktopPairViewModel(it) }, dismiss)
        return
    }
    val link = pageViewModel { DesktopLinkViewModel(it) }
    val following = remember { link.followOn() }
    val labels = remember(following) {
        listOf(
            text(if (following) R.string.desktop_follow_stop else R.string.desktop_follow_start),
            text(R.string.desktop_sync),
            text(R.string.desktop_unpair),
        )
    }
    ChoiceDialog(text(R.string.desktop_link), labels, dismiss) { picked ->
        when (picked) {
            0 -> link.switchFollowing()
            1 -> link.sync()
            else -> link.unpair()
        }
    }
}
