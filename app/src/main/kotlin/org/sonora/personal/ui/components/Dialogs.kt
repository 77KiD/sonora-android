package org.sonora.personal.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.R
import org.sonora.personal.data.UiText
import org.sonora.personal.data.text
import org.sonora.personal.ui.LocalContainer
import org.sonora.personal.ui.resolve
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.SonoraTheme

/** One key of a dialog's button row. [closes] = false leaves the dialog open after [onClick] (a form that
 *  checks what was typed, a key that only opens a web page). */
@Immutable
data class DialogButton(
    val label: UiText,
    val enabled: Boolean = true,
    val closes: Boolean = true,
    val onClick: () -> Unit = {},
)

/** The corners of the dialog card, as the phone's own alert windows have them. */
private val DialogShape = RoundedCornerShape(28.dp)

/** The side padding of a dialog's title, message and list rows (the platform's dialogPreferredPadding). */
private val DialogSide = 24.dp

/** A dialog or a menu is a window of its own over the page. It is drawn in the theme's colours even when it is
 *  opened from the full screen player, whose white text would not show on a light theme's card. */
@Composable
internal fun DayTheme(content: @Composable () -> Unit) {
    if (!SonoraTheme.palette.night) {
        content()
        return
    }
    val theme by LocalContainer.current.theme.theme.collectAsStateWithLifecycle()
    SonoraTheme(theme.palette, content)
}

/** The themed dialog: title, body, and one row of equal-width buttons in the order negative, neutral, positive.
 *  A button with closes = false leaves the dialog open (the old "does not close by itself").
 *
 *  [content] stands where the old `setView` put its view: it gets no padding of its own and does not scroll,
 *  so a form brings the paddings its spec gives and a long body its own scrolling. A plain message is
 *  [DialogMessage].
 *
 *  The back key, a touch outside and every button that closes call [onDismiss]; the caller takes the dialog out
 *  of the composition there. A button calls [onDismiss] BEFORE its own action, so an action may open the next
 *  dialog through the same state the dismissal cleared. A dialog that must not be put away (a download that
 *  runs) passes an [onDismiss] that does nothing and closes itself from its button's action. */
@Composable
fun AppDialog(
    onDismiss: () -> Unit,
    title: String? = null,
    negative: DialogButton? = null,
    neutral: DialogButton? = null,
    positive: DialogButton? = null,
    content: @Composable ColumnScope.() -> Unit = {},
) {
    // The window is sized here and not by the platform: an alert window took 95 % of an upright screen and
    // 65 % of one held sideways, less the 16dp its background kept clear on either side.
    val screen = LocalConfiguration.current
    val share = if (screen.screenWidthDp < screen.screenHeightDp) 0.95f else 0.65f
    val width = (screen.screenWidthDp * share).dp - 32.dp
    // A long dialog stops short of the screen's ends, as the platform's did, and its body scrolls or is cut.
    val tallest = (screen.screenHeightDp - 48).coerceAtLeast(0).dp
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        DayTheme {
            val palette = SonoraTheme.palette
            Column(Modifier.width(width).heightIn(max = tallest).clip(DialogShape).background(palette.card)) {
                if (!title.isNullOrEmpty()) {
                    Text(
                        title,
                        Modifier.fillMaxWidth().padding(start = DialogSide, top = 18.dp, end = DialogSide),
                        color = palette.text,
                        style = AppType.text(20, semibold = true),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                // The body gives way to the title and the buttons: they stay in sight however long it is.
                Column(Modifier.weight(1f, fill = false).fillMaxWidth(), content = content)
                // The way out on the left and the main key on the right; a key without a word is left out.
                val buttons = listOfNotNull(negative, neutral, positive)
                    .map { it to it.label.resolve() }
                    .filter { it.second.isNotEmpty() }
                if (buttons.isNotEmpty()) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        for ((button, label) in buttons) DialogKey(button, label, onDismiss)
                    }
                }
            }
        }
    }
}

/** One button of the row: an equal share of the width, its label centred on two lines at most. */
@Composable
private fun RowScope.DialogKey(button: DialogButton, label: String, onDismiss: () -> Unit) {
    val palette = SonoraTheme.palette
    Box(
        Modifier
            .weight(1f)
            .heightIn(min = 48.dp)
            .padding(vertical = 6.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable(enabled = button.enabled, role = Role.Button) {
                if (button.closes) onDismiss()
                button.onClick()
            }
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (button.enabled) palette.primary else palette.muted.copy(alpha = palette.muted.alpha * 0.5f),
            style = AppType.text(14, semibold = true),
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A dialog's message (the old `setMessage`): under the title, in the dialog's side padding; a long one
 *  scrolls. Put it first in the content of [AppDialog]. */
@Composable
fun ColumnScope.DialogMessage(text: String) {
    Text(
        text,
        Modifier
            .weight(1f, fill = false)
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = DialogSide, top = 8.dp, end = DialogSide, bottom = 10.dp),
        color = SonoraTheme.palette.text,
        style = AppType.text(16),
    )
}

/** The label of a list row of a dialog: 16sp, as the platform's list dialogs wrote it. */
@Composable
private fun RowScope.DialogRowLabel(label: UiText) {
    Text(label.resolve(), Modifier.weight(1f), color = SonoraTheme.palette.text, style = AppType.text(16))
}

/** choose(title, labels, actions): a list, one action per label, and Cancel. Picking closes it: [onDismiss]
 *  is called first, then [onPick] with the row's index. */
@Composable
fun ChoiceDialog(title: UiText, labels: List<UiText>, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    AppDialog(onDismiss, title.resolve(), negative = DialogButton(text(R.string.cancel))) {
        LazyColumn(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            items(labels.size) { index ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button) {
                            onDismiss()
                            onPick(index)
                        }
                        .heightIn(min = 48.dp)
                        .padding(horizontal = DialogSide, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DialogRowLabel(labels[index])
                }
            }
        }
    }
}

/** A list of which one row is the chosen one ([selected]; out of range = none), and Cancel. Picking a row
 *  closes the dialog as every such list of the old code did: [onDismiss] first, then [onPick], also for the
 *  row that was already chosen. */
@Composable
fun SingleChoiceDialog(
    title: UiText,
    labels: List<UiText>,
    selected: Int,
    onDismiss: () -> Unit,
    onPick: (Int) -> Unit,
) {
    AppDialog(onDismiss, title.resolve(), negative = DialogButton(text(R.string.cancel))) {
        LazyColumn(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            items(labels.size) { index ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .selectable(selected = index == selected, role = Role.RadioButton) {
                            onDismiss()
                            onPick(index)
                        }
                        .heightIn(min = 48.dp)
                        .padding(start = 20.dp, top = 6.dp, end = DialogSide, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioMark(index == selected)
                    Spacer(Modifier.width(20.dp))
                    DialogRowLabel(labels[index])
                }
            }
        }
    }
}

/** A list of rows that are ticked on and off, starting from [checked], with Cancel and Save. Save closes the
 *  dialog ([onDismiss] first) and hands the ticked rows to [onDone]; Cancel changes nothing. */
@Composable
fun MultiChoiceDialog(
    title: UiText,
    labels: List<UiText>,
    checked: Set<Int>,
    onDismiss: () -> Unit,
    onDone: (Set<Int>) -> Unit,
) {
    // The ticks are the dialog's own until Save, as the old boolean array was.
    var ticked by remember { mutableStateOf(checked) }
    AppDialog(
        onDismiss,
        title.resolve(),
        negative = DialogButton(text(R.string.cancel)),
        positive = DialogButton(text(R.string.save)) { onDone(ticked) },
    ) {
        LazyColumn(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            items(labels.size) { index ->
                val on = index in ticked
                Row(
                    Modifier
                        .fillMaxWidth()
                        .toggleable(value = on, role = Role.Checkbox) { now ->
                            ticked = if (now) ticked + index else ticked - index
                        }
                        .heightIn(min = 48.dp)
                        .padding(start = 20.dp, top = 6.dp, end = DialogSide, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CheckBoxMark(on)
                    Spacer(Modifier.width(20.dp))
                    DialogRowLabel(labels[index])
                }
            }
        }
    }
}

/** A question with Cancel and one key that goes ahead ([confirm]). [onDismiss] is called before [onConfirm]. */
@Composable
fun ConfirmDialog(
    title: UiText,
    message: UiText?,
    confirm: UiText,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AppDialog(
        onDismiss,
        title.resolve(),
        negative = DialogButton(text(R.string.cancel)),
        positive = DialogButton(confirm, onClick = onConfirm),
    ) {
        if (message != null) DialogMessage(message.resolve())
    }
}

/** askName(title, was, then): onName gets the trimmed text, only when it is not empty. OK closes the dialog
 *  either way ([onDismiss] first); an empty name does nothing more. */
@Composable
fun NameDialog(title: UiText, initial: String, onDismiss: () -> Unit, onName: (String) -> Unit) {
    // The name stands in the box with the cursor after its last letter.
    var name by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(initial, TextRange(initial.length)))
    }
    AppDialog(
        onDismiss,
        title.resolve(),
        negative = DialogButton(text(R.string.cancel)),
        positive = DialogButton(text(android.R.string.ok)) {
            // Trimmed as the old code trimmed it, so a name it stored is found again.
            val typed = name.text.trim { it <= ' ' }
            if (typed.isNotEmpty()) onName(typed)
        },
    ) {
        Column(Modifier.fillMaxWidth().padding(start = 22.dp, top = 8.dp, end = 22.dp)) {
            val source = remember { MutableInteractionSource() }
            val palette = SonoraTheme.palette
            BasicTextField(
                value = name,
                onValueChange = { name = it },
                modifier = Modifier.fillMaxWidth(),
                textStyle = AppType.text(15).copy(color = palette.text),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                singleLine = true,
                interactionSource = source,
                cursorBrush = SolidColor(palette.primary),
                decorationBox = { box -> FieldFrame(name.text.isEmpty(), R.string.playlist_name, source, box) },
            )
        }
    }
}

/** field(hint, inputType): a one-line text box, 15sp, with the hint while it is empty and a line under it.
 *  It takes the whole width it is given. [password] hides what is typed and, unless [keyboard] names a
 *  keyboard of its own, asks for the password keyboard. */
@Composable
fun FormField(
    value: String,
    onValueChange: (String) -> Unit,
    @StringRes hint: Int,
    modifier: Modifier = Modifier,
    keyboard: KeyboardOptions = KeyboardOptions.Default,
    password: Boolean = false,
) {
    val palette = SonoraTheme.palette
    val source = remember { MutableInteractionSource() }
    val options = if (password && keyboard.keyboardType == KeyboardType.Unspecified) {
        keyboard.copy(keyboardType = KeyboardType.Password, autoCorrectEnabled = false)
    } else {
        keyboard
    }
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        textStyle = AppType.text(15).copy(color = palette.text),
        keyboardOptions = options,
        singleLine = true,
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        interactionSource = source,
        cursorBrush = SolidColor(palette.primary),
        decorationBox = { box -> FieldFrame(value.isEmpty(), hint, source, box) },
    )
}

/** What the platform's text box drew around the text: the hint, and the line under it in the muted colour,
 *  thicker while the box has the focus. */
@Composable
private fun FieldFrame(
    empty: Boolean,
    @StringRes hint: Int,
    source: MutableInteractionSource,
    box: @Composable () -> Unit,
) {
    val palette = SonoraTheme.palette
    val focused by source.collectIsFocusedAsState()
    val line = palette.muted
    Box(
        Modifier
            .fillMaxWidth()
            .drawBehind {
                val thickness = (if (focused) 2.dp else 1.dp).toPx()
                val inset = 4.dp.toPx()
                val y = size.height - 7.dp.toPx() - thickness / 2f
                drawLine(line, Offset(inset, y), Offset(size.width - inset, y), thickness)
            }
            .padding(start = 4.dp, top = 11.dp, end = 4.dp, bottom = 15.dp),
    ) {
        if (empty) {
            Text(
                stringResource(hint),
                color = palette.muted,
                style = AppType.text(15),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        box()
    }
}

/** The round mark of a row of which one is chosen. */
@Composable
internal fun RadioMark(on: Boolean) {
    val palette = SonoraTheme.palette
    val colour = if (on) palette.primary else palette.muted
    Canvas(Modifier.size(20.dp)) {
        val ring = 2.dp.toPx()
        drawCircle(colour, radius = (size.minDimension - ring) / 2f, style = Stroke(ring))
        if (on) drawCircle(colour, radius = 5.dp.toPx())
    }
}

/** The square mark of a row that is ticked on and off. */
@Composable
internal fun CheckBoxMark(on: Boolean) {
    val palette = SonoraTheme.palette
    val shape = RoundedCornerShape(2.dp)
    Box(
        Modifier
            .size(20.dp)
            .padding(1.dp)
            .then(
                if (on) Modifier.background(palette.primary, shape)
                else Modifier.border(2.dp, palette.muted, shape),
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (on) TintedIcon(R.drawable.up_check, palette.onPrimary, 14.dp)
    }
}
