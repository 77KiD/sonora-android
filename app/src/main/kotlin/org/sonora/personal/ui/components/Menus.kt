package org.sonora.personal.ui.components

import android.graphics.Rect
import android.view.View
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import org.sonora.personal.R
import org.sonora.personal.data.UiText
import org.sonora.personal.ui.resolve
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.Dimens
import org.sonora.personal.ui.theme.SonoraTheme
import kotlin.math.max
import kotlin.math.roundToInt

/** Remembers where a composable is in the window, to anchor a menu to it. The bounds are the composable's
 *  whole box in the window's coordinates, also where a scrolling parent cuts it off. */
@Stable
class Anchor {
    var bounds: IntRect by mutableStateOf(IntRect.Zero)
}

@Composable
fun rememberAnchor(): Anchor = remember { Anchor() }

/** Keeps [anchor] up to date with the place of the composable it is put on. */
fun Modifier.anchor(anchor: Anchor): Modifier = onGloballyPositioned { at ->
    val corner = at.positionInWindow()
    anchor.bounds = IntRect(IntOffset(corner.x.roundToInt(), corner.y.roundToInt()), at.size)
}

/** The corners of a menu card. */
private val CardShape = RoundedCornerShape(12.dp)

/** The corners of a menu row and of its shading when it is the chosen one. */
private val RowShape = RoundedCornerShape(8.dp)

/** The part of the window that nothing covers (the system bars, the keyboard), in the window's own
 *  coordinates, which are the ones an anchor's bounds and a popup's place are given in. */
private fun visibleFrame(host: View): IntRect {
    val frame = Rect()
    host.getWindowVisibleDisplayFrame(frame)
    // The frame is told in the screen's coordinates; the window may not start at the screen's corner.
    val onScreen = IntArray(2)
    val inWindow = IntArray(2)
    host.getLocationOnScreen(onScreen)
    host.getLocationInWindow(inWindow)
    frame.offset(inWindow[0] - onScreen[0], inWindow[1] - onScreen[1])
    return IntRect(frame.left, frame.top, frame.right, frame.bottom)
}

/** The left edge of a card as wide as [width] that must stay inside the frame. */
private fun fitAcross(x: Int, width: Int, frame: IntRect): Int = max(frame.left, minOf(x, frame.right - width))

/** The top edge of a card as tall as [height] that must stay inside the frame. */
private fun fitDown(y: Int, height: Int, frame: IntRect): Int = max(frame.top, minOf(y, frame.bottom - height))

/** placeMenu(): a menu goes below its key when it fits there or there is at least as much room below as above,
 *  else above it, and is never taller than the room on that side. [gap] is kept between key and menu, [edge]
 *  between the menu and the end of the visible frame; going down the menu is given [least] even where the room
 *  is smaller. Everything in pixels. */
private class MenuPlace(
    private val anchor: IntRect,
    private val host: View,
    private val gap: Int,
    private val edge: Int,
    private val least: Int,
) : PopupPositionProvider {
    private fun below(frame: IntRect): Int = frame.bottom - anchor.bottom - gap - edge
    private fun above(frame: IntRect): Int = anchor.top - frame.top - gap - edge

    /** The tallest the menu may be: measured against this, its height tells which way it goes. */
    fun limit(): Int {
        val frame = visibleFrame(host)
        val below = below(frame)
        val above = above(frame)
        return max(0, if (below >= above) max(below, least) else above)
    }

    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val frame = visibleFrame(host)
        val below = below(frame)
        // A menu that was cut to the room above is taller than the room below, so its height says it all.
        val down = below >= above(frame) || popupContentSize.height <= below
        val y = if (down) anchor.bottom + gap else anchor.top - gap - popupContentSize.height
        // The menu's end edge stands on the key's end edge.
        val x = if (layoutDirection == LayoutDirection.Ltr) anchor.right - popupContentSize.width else anchor.left
        return IntOffset(
            fitAcross(x, popupContentSize.width, frame),
            fitDown(y, popupContentSize.height, frame),
        )
    }
}

/** The rounded, scrollable menu card, below its anchor or above it when there is no room, inside the visible
 *  frame. [anchor] is in the window's coordinates ([Anchor.bounds]). The card is placed again when its rows
 *  change height or the anchor moves. A touch outside and the back key call [onDismiss]; a row that should
 *  close the menu calls it itself, before its action. */
@Composable
fun DropMenu(
    anchor: IntRect,
    onDismiss: () -> Unit,
    width: Dp = Dimens.MenuWidth,
    content: @Composable ColumnScope.() -> Unit,
) {
    val host = LocalView.current
    val density = LocalDensity.current
    val place = remember(anchor, host, density) {
        with(density) { MenuPlace(anchor, host, 6.dp.roundToPx(), 8.dp.roundToPx(), 120.dp.roundToPx()) }
    }
    Popup(popupPositionProvider = place, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        DayTheme {
            val palette = SonoraTheme.palette
            // A menu taller than the room it has scrolls, as one near the edge of a phone held sideways would be.
            Box(
                Modifier
                    .layout { measurable, constraints ->
                        val limit = place.limit().coerceAtMost(constraints.maxHeight)
                        val card = measurable.measure(constraints.copy(minHeight = 0, maxHeight = limit))
                        layout(card.width, card.height) { card.place(0, 0) }
                    }
                    .width(width)
                    .verticalScroll(rememberScrollState()),
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(palette.card, CardShape)
                        .border(1.dp, palette.border, CardShape)
                        .padding(5.dp),
                    content = content,
                )
            }
        }
    }
}

/** menuRow(mark, tint, label, chosen, action): a mark in its own colour, a name, and a tick and a shading when
 *  it is the one chosen. */
@Composable
fun MenuRow(@DrawableRes mark: Int, tint: Color, label: String, chosen: Boolean = false, onClick: () -> Unit) {
    val palette = SonoraTheme.palette
    val style = remember(chosen) { AppType.text(14, semibold = chosen) }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 42.dp)
            .clip(RowShape)
            .then(if (chosen) Modifier.background(palette.rowActive) else Modifier)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TintedIcon(mark, tint, 17.dp)
        Text(
            label,
            Modifier.weight(1f).padding(start = 12.dp, end = 8.dp),
            color = palette.text,
            style = style,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (chosen) TintedIcon(R.drawable.up_check, palette.text, 15.dp)
    }
}

/** menuRule(): the thin line that sets two groups of a menu apart. */
@Composable
fun MenuRule() {
    Rule(Modifier.padding(horizontal = 4.dp, vertical = 5.dp))
}

@Immutable
data class PopupItem(val label: UiText, val onClick: () -> Unit)

/** Where the platform's popup menu stood: over its key, starting at the key's top and start edge, or ending
 *  at the key's bottom where there is no room below, and inside the visible frame either way. */
private class PopupPlace(private val anchor: IntRect, private val host: View) : PopupPositionProvider {
    /** A list longer than the visible frame scrolls inside it. */
    fun limit(): Int = max(0, visibleFrame(host).height)

    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val frame = visibleFrame(host)
        val x = if (layoutDirection == LayoutDirection.Ltr) anchor.left else anchor.right - popupContentSize.width
        val fitsBelow = anchor.top + popupContentSize.height <= frame.bottom
        val fitsAbove = anchor.bottom - popupContentSize.height >= frame.top
        val y = if (fitsBelow || !fitsAbove) anchor.top else anchor.bottom - popupContentSize.height
        return IntOffset(
            fitAcross(x, popupContentSize.width, frame),
            fitDown(y, popupContentSize.height, frame),
        )
    }
}

/** What was a platform PopupMenu (sort, pin menu, artist menu, theme variants): a short list of words by its
 *  key. Picking a row closes it: [onDismiss] is called first, then the row's own action. */
@Composable
fun PopupList(anchor: IntRect, items: List<PopupItem>, onDismiss: () -> Unit) {
    PopupCard(anchor, items, null, onDismiss)
}

/** A PopupList whose rows can be ticked, as the sort menu's and the theme variants' were: every row shows a
 *  box and the row at [checked] has the tick (a negative index ticks none). */
@Composable
fun PopupList(anchor: IntRect, items: List<PopupItem>, checked: Int, onDismiss: () -> Unit) {
    PopupCard(anchor, items, checked, onDismiss)
}

@Composable
private fun PopupCard(anchor: IntRect, items: List<PopupItem>, checked: Int?, onDismiss: () -> Unit) {
    val host = LocalView.current
    val place = remember(anchor, host) { PopupPlace(anchor, host) }
    // The platform let a menu grow to half the screen's width, or to 320dp where that is more.
    val widest = max(LocalConfiguration.current.screenWidthDp / 2, 320).dp
    Popup(popupPositionProvider = place, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        DayTheme {
            val palette = SonoraTheme.palette
            Box(
                Modifier
                    .layout { measurable, constraints ->
                        val limit = place.limit().coerceAtMost(constraints.maxHeight)
                        val card = measurable.measure(constraints.copy(minHeight = 0, maxHeight = limit))
                        layout(card.width, card.height) { card.place(0, 0) }
                    }
                    .verticalScroll(rememberScrollState()),
            ) {
                Column(
                    Modifier
                        .widthIn(min = 196.dp, max = widest)
                        .width(IntrinsicSize.Max)
                        .background(palette.card, CardShape)
                        .border(1.dp, palette.border, CardShape)
                        .clip(CardShape)
                        .padding(vertical = 8.dp),
                ) {
                    items.forEachIndexed { index, item ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable(role = Role.Button) {
                                    onDismiss()
                                    item.onClick()
                                }
                                .height(48.dp)
                                .padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                item.label.resolve(),
                                Modifier.weight(1f),
                                color = palette.text,
                                style = AppType.text(16),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (checked != null) {
                                Spacer(Modifier.width(16.dp))
                                CheckBoxMark(index == checked)
                            }
                        }
                    }
                }
            }
        }
    }
}
