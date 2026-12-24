package org.sonora.personal.ui.scrobbling

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import org.sonora.personal.R
import org.sonora.personal.data.scrobbleName
import org.sonora.personal.data.text
import org.sonora.personal.state.scrobbling.FieldKind
import org.sonora.personal.state.scrobbling.scrobbleDetail
import org.sonora.personal.state.scrobbling.scrobbleForm
import org.sonora.personal.ui.LocalActions
import org.sonora.personal.ui.components.AppDialog
import org.sonora.personal.ui.components.DialogButton
import org.sonora.personal.ui.components.FormField
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.SonoraTheme

/** The note under the fields: 12sp, a fifth more room between the lines. */
private val NoteStyle = AppType.text(12).copy(lineHeight = 1.45.em)

/** Plain text that the keyboard neither suggests nor corrects (a key, a handle). */
private val PlainKeyboard = KeyboardOptions(keyboardType = KeyboardType.Text, autoCorrectEnabled = false)

/** An address. */
private val AddressKeyboard = KeyboardOptions(keyboardType = KeyboardType.Uri)

/** scrobbleConnect(service): the fields the service asks for and what it is about. Connect does not close the
 *  form: a field that must be filled and is empty takes the focus, otherwise [onConnect] gets every field,
 *  trimmed, by the name it is sent under. While [busy] the key is off and reads "Connecting…". The key that
 *  makes a key or a password opens its page beside the form, which stays to take what it gives. */
@Composable
fun ScrobbleConnectDialog(
    service: String,
    busy: Boolean,
    onDismiss: () -> Unit,
    onConnect: (Map<String, String>) -> Unit,
) {
    val spec = remember(service) { scrobbleForm(service) }
    val actions = LocalActions.current
    val values: SnapshotStateList<String> = rememberSaveable(
        service,
        saver = listSaver(save = { it.toList() }, restore = { it.toMutableStateList() }),
    ) { MutableList(spec.fields.size) { "" }.toMutableStateList() }
    val focus = remember(service) { List(spec.fields.size) { FocusRequester() } }

    val signup = spec.signup
    AppDialog(
        onDismiss,
        stringResource(R.string.scrobble_title, scrobbleName(service)),
        negative = DialogButton(text(R.string.cancel)),
        neutral = if (signup != null) DialogButton(text(spec.asks), closes = false) { actions.openUrl(signup) } else null,
        positive = DialogButton(
            text(if (busy) R.string.server_connecting else R.string.scrobble_connect),
            enabled = !busy,
            closes = false,
        ) {
            val typed = LinkedHashMap<String, String>()
            for ((at, field) in spec.fields.withIndex()) {
                // Trimmed as String.trim trimmed it, so what is sent is what the old form sent.
                val value = values[at].trim { it <= ' ' }
                if (value.isEmpty() && at < spec.needed) {
                    focus[at].requestFocus()
                    return@DialogButton
                }
                // An optional field left empty is sent as an empty text.
                typed[field.name] = value
            }
            onConnect(typed)
        },
    ) {
        Column(Modifier.fillMaxWidth().padding(start = 22.dp, top = 6.dp, end = 22.dp)) {
            for ((at, field) in spec.fields.withIndex()) {
                FormField(
                    values[at],
                    { values[at] = it },
                    field.hint,
                    Modifier.focusRequester(focus[at]),
                    keyboard = when (field.kind) {
                        FieldKind.Plain -> PlainKeyboard
                        FieldKind.Address -> AddressKeyboard
                        FieldKind.Password -> KeyboardOptions.Default
                    },
                    password = field.kind == FieldKind.Password,
                )
            }
            val detail = scrobbleDetail(service)
            if (detail != null) {
                Text(
                    stringResource(detail),
                    Modifier.fillMaxWidth().padding(start = 4.dp, top = 10.dp, end = 4.dp),
                    color = SonoraTheme.palette.muted,
                    style = NoteStyle,
                )
            }
        }
    }
}
