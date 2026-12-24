package org.sonora.personal.ui.components

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import kotlinx.coroutines.launch
import org.sonora.personal.R
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.SonoraTheme
import kotlin.math.min

/** settingSection(title): the heading of a part of a settings page. */
@Composable
fun SettingSection(@StringRes title: Int) {
    Text(
        stringResource(title),
        Modifier.fillMaxWidth().padding(start = 2.dp, top = 22.dp, bottom = 4.dp),
        color = SonoraTheme.palette.text,
        style = AppType.text(20, semibold = true),
    )
}

/** settingGroup(label): the small label over a group of rows. */
@Composable
fun SettingGroup(@StringRes label: Int) {
    Text(
        stringResource(label),
        Modifier.fillMaxWidth().padding(start = 2.dp, top = 14.dp, bottom = 2.dp),
        color = SonoraTheme.palette.muted,
        style = AppType.text(11, semibold = true),
    )
}

/** The line about a row, under its name: a fifth more room between its lines than the font takes. */
private val DetailStyle = AppType.text(12).copy(lineHeight = 1.45.em)

/** A row: the name, and a line about it, on the left; the control on the right. A tap runs [onClick], if any.
 *  The hairline that follows every row is drawn here. */
@Composable
fun SettingRow(
    title: String,
    detail: String? = null,
    onClick: (() -> Unit)? = null,
    control: (@Composable () -> Unit)? = null,
) {
    val palette = SonoraTheme.palette
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .heightIn(min = 52.dp)
                .padding(horizontal = 2.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, color = palette.text, style = AppType.body)
                if (!detail.isNullOrEmpty()) {
                    Text(detail, Modifier.padding(top = 4.dp, end = 10.dp), color = palette.muted, style = DetailStyle)
                }
            }
            if (control != null) control()
        }
        Rule(color = palette.rowBorder)
    }
}

/** A row's value is kept to under half the narrow side of the screen: a long one took the whole row, the name
 *  beside it wrapped a letter to the line, and the row grew a screen tall. */
@Composable
private fun valueWidth(): Dp {
    // Read so that the width is worked out again when the window changes.
    LocalConfiguration.current
    val screen = LocalContext.current.resources.displayMetrics
    return with(LocalDensity.current) { (min(screen.widthPixels, screen.heightPixels) * 45 / 100).toDp() }
}

/** A value with a mark after it, as the old compound drawable stood: both inside the width a value may take. */
@Composable
private fun ValueWithMark(value: String, @DrawableRes mark: Int?, size: Dp, gap: Dp) {
    val palette = SonoraTheme.palette
    Row(Modifier.widthIn(max = valueWidth()).padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (value.isNotEmpty()) {
            Text(
                value,
                Modifier.weight(1f, fill = false),
                color = palette.muted,
                style = AppType.text(13),
                textAlign = TextAlign.End,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (mark != null) {
            Spacer(Modifier.width(gap))
            TintedIcon(mark, palette.muted, size)
        }
    }
}

/** valueText(value): a row's value, beside its name; two lines at most. */
@Composable
fun ValueText(value: String) {
    ValueWithMark(value, null, 0.dp, 0.dp)
}

/** valueChevron(value): a value that opens something. */
@Composable
fun ValueChevron(value: String) {
    ValueWithMark(value, R.drawable.up_forward, 14.dp, 6.dp)
}

/** valueIcon(icon): a mark alone where a value would stand. */
@Composable
fun ValueIcon(@DrawableRes icon: Int) {
    ValueWithMark("", icon, 16.dp, 0.dp)
}

/** valueLink(value): a value that leaves the app. */
@Composable
fun ValueLink(value: String) {
    ValueWithMark(value, R.drawable.up_external, 16.dp, 8.dp)
}

/** The sizes of the switch's track and thumb, as the platform's switch drew them. */
private val TrackWidth = 34.dp
private val TrackHeight = 14.dp
private val Thumb = 20.dp

/** toggleSwitch(on, change): the platform's switch in the theme's colours. A tap, or the thumb pushed to the
 *  other side, calls [onChange]; the thumb then follows [on], so a change that is refused shows as refused. */
@Composable
fun ToggleSwitch(on: Boolean, onChange: (Boolean) -> Unit) {
    val palette = SonoraTheme.palette
    val scope = rememberCoroutineScope()
    val travel = with(LocalDensity.current) { (TrackWidth - Thumb).toPx() }
    val mirrored = LocalLayoutDirection.current == LayoutDirection.Rtl
    val now by rememberUpdatedState(on)
    // 0 = off, 1 = on; in between while the thumb moves.
    val place = remember { Animatable(if (on) 1f else 0f) }
    LaunchedEffect(on) { place.animateTo(if (on) 1f else 0f, tween(250)) }
    val drag = rememberDraggableState { moved ->
        val step = (if (mirrored) -moved else moved) / travel
        scope.launch { place.snapTo((place.value + step).coerceIn(0f, 1f)) }
    }
    val thumbOn = palette.primary
    val thumbOff = palette.muted
    val trackOn = palette.primary.copy(alpha = 0x66 / 255f)
    val trackOff = palette.mutedBackground
    Canvas(
        Modifier
            .toggleable(value = on, interactionSource = null, indication = null, role = Role.Switch,
                onValueChange = onChange)
            .draggable(drag, Orientation.Horizontal, onDragStopped = {
                val wanted = place.value > 0.5f
                if (wanted != now) onChange(wanted)
                scope.launch {
                    // A change that went through has reached `on` a frame later; the thumb settles on what is true.
                    withFrameNanos { }
                    place.animateTo(if (now) 1f else 0f, tween(250))
                }
            })
            .padding(start = 8.dp, top = 6.dp, bottom = 6.dp)
            .size(width = TrackWidth, height = Thumb),
    ) {
        val part = place.value
        val track = Size(size.width, TrackHeight.toPx())
        val top = (size.height - track.height) / 2f
        val round = CornerRadius(track.height / 2f)
        // One track colour gives way to the other as the thumb crosses.
        drawRoundRect(trackOff, Offset(0f, top), track, round, alpha = 1f - part)
        drawRoundRect(trackOn, Offset(0f, top), track, round, alpha = part)
        val radius = size.height / 2f
        val along = if (mirrored) 1f - part else part
        val centre = Offset(radius + travel * along, size.height / 2f)
        // The faint shadow the platform's thumb carried in its picture.
        drawCircle(Color.Black, radius, centre + Offset(0f, 1.dp.toPx()), alpha = 0.18f)
        drawCircle(lerp(thumbOff, thumbOn, part), radius, centre)
    }
}

/** The desktop's segmented choice: a few words side by side, the chosen one lit. A tap lights the part at
 *  once and calls [onPick], also when it was the chosen one already. */
@Composable
fun Segmented(labels: List<Int>, selected: Int, onPick: (Int) -> Unit) {
    val palette = SonoraTheme.palette
    // The old parts were recoloured on the tap itself, whatever the page did next; a new [selected] wins.
    var lit by remember(selected) { mutableIntStateOf(selected) }
    val ring = RoundedCornerShape(8.dp)
    val part = RoundedCornerShape(6.dp)
    Row(Modifier.background(palette.background, ring).border(1.dp, palette.border, ring).padding(2.dp)) {
        labels.forEachIndexed { index, label ->
            val chosen = index == lit
            Box(
                Modifier
                    .height(28.dp)
                    .then(if (chosen) Modifier.background(palette.active, part) else Modifier)
                    // The old part was plain text: a press showed nothing but the new choice.
                    .selectable(chosen, interactionSource = null, indication = null, role = Role.RadioButton) {
                        lit = index
                        onPick(index)
                    }
                    .padding(horizontal = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(label),
                    color = if (chosen) palette.text else palette.muted,
                    style = AppType.small,
                    maxLines = 1,
                )
            }
        }
    }
}

/** stepper(value, less, more): a number between a key that lowers it and one that raises it. */
@Composable
fun Stepper(value: String, onLess: () -> Unit, onMore: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        StepKey("−", onLess)
        Text(
            value,
            Modifier.width(52.dp),
            color = SonoraTheme.palette.text,
            style = AppType.text(13),
            textAlign = TextAlign.Center,
        )
        StepKey("+", onMore)
    }
}

/** One of the stepper's two round keys. */
@Composable
private fun StepKey(sign: String, onClick: () -> Unit) {
    val palette = SonoraTheme.palette
    Box(
        Modifier
            .size(28.dp)
            .background(palette.background, CircleShape)
            .border(1.dp, palette.border, CircleShape)
            // The old key was a plain ring: a press showed nothing.
            .clickable(interactionSource = null, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(sign, color = palette.text, style = AppType.body, textAlign = TextAlign.Center)
    }
}
