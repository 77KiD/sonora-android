package org.sonora.personal.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.sonora.personal.R
import org.sonora.personal.data.Pref
import org.sonora.personal.data.Prefs
import org.sonora.personal.data.SongSort
import org.sonora.personal.data.text
import org.sonora.personal.ui.LocalContainer
import org.sonora.personal.ui.collect
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.SonoraTheme

/** Half the height the collection header gives the control, so both its ends are half circles there. */
private val SortShape = RoundedCornerShape(19.dp)

private val SortStyle = AppType.text(13)

/** The orders a list offers. An album, a playlist or an artist's songs are not sorted by when they were added:
 *  those orders are neither offered nor applied on a detail page. */
private fun ordersOf(list: Pref<String>): List<SongSort> =
    if (list.key != Prefs.DetailSort.key) SongSort.entries
    else SongSort.entries.filter { !it.stored.startsWith("added") }

/** sortButton(list), main-1 §1.8: the control that names the order of a list and, tapped, offers the others.
 *  It reads and writes the pref itself; the caller sorts again by collecting the pref, and puts its list back
 *  at the top when the order changes. The order already stored, picked again, changes no value, so nothing the
 *  caller collects moves: [onSame] is called then, for the caller to put its list back at the top as the old
 *  choice did on every pick. One line, cut short with an ellipsis where the room is narrow; the collection
 *  header gives it its height. */
@Composable
fun SortButton(list: Pref<String>, modifier: Modifier = Modifier, onSame: () -> Unit = {}) {
    val palette = SonoraTheme.palette
    val settings = LocalContainer.current.settings
    val stored by list.collect()
    val orders = remember(list) { ordersOf(list) }
    // songSort(list): a value nobody knows, or one this list does not offer, reads as the default order.
    val sort = SongSort.of(stored).takeIf { it in orders } ?: SongSort.Default
    val anchor = rememberAnchor()
    var open by remember { mutableStateOf(false) }
    val same by rememberUpdatedState(onSame)
    Box(
        modifier
            .anchor(anchor)
            .background(palette.background, SortShape)
            .border(1.dp, palette.border, SortShape)
            // The old control was a plain shape: a press showed nothing.
            .clickable(interactionSource = null, indication = null, role = Role.Button) { open = true }
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            stringResource(R.string.sort_by, stringResource(sort.label)) + "  ▾",
            color = palette.text,
            style = SortStyle,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    if (open) {
        val items = remember(orders, list, settings) {
            orders.map { order ->
                PopupItem(text(order.label)) {
                    val before = settings.get(list)
                    settings.set(list, order.stored)
                    if (before == order.stored) same()
                }
            }
        }
        PopupList(anchor.bounds, items, checked = orders.indexOf(sort), onDismiss = { open = false })
    }
}
