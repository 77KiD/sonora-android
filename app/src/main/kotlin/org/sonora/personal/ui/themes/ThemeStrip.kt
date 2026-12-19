package org.sonora.personal.ui.themes

import android.content.res.Configuration
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.R
import org.sonora.personal.data.text
import org.sonora.personal.state.themes.ThemeCard
import org.sonora.personal.state.themes.ThemeStripViewModel
import org.sonora.personal.state.themes.ThemesViewModel
import org.sonora.personal.ui.appViewModel
import org.sonora.personal.ui.components.ConfirmDialog
import org.sonora.personal.ui.components.PopupItem
import org.sonora.personal.ui.components.PopupList
import org.sonora.personal.ui.components.anchor
import org.sonora.personal.ui.components.rememberAnchor
import org.sonora.personal.data.plain
import org.sonora.personal.ui.pageViewModel
import org.sonora.personal.ui.resolve
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.SonoraTheme

/** The size of a miniature on a card, and of the "+" card. */
private val MiniWidth = 132.dp
private val MiniHeight = 84.dp

/** The gap after each theme card. */
private val CardGap = 12.dp

/** themeStrip(): the desktop's theme cards: System, Dark and Light, the bundled themes, the installed ones, then
 *  a way to more. It scrolls sideways, and keeps the selected card 40dp from its start edge. */
@Composable
fun ThemeStrip(modifier: Modifier = Modifier) {
    val vm = pageViewModel { ThemeStripViewModel(it) }
    val browser = appViewModel { ThemesViewModel(it) }
    val state by vm.state.collectAsStateWithLifecycle()
    val night = (LocalConfiguration.current.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    LaunchedEffect(vm, night) { vm.look(night) }

    // The family whose variant menu is open, and the family offered for deletion.
    var menuFor by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<ThemeCard?>(null) }

    val scroll = rememberScrollState()
    val density = LocalDensity.current
    val selected = state.selected
    // As the old strip did after each drawing, and it was drawn again on every chooseTheme (a variant of the
    // same family included): the selected card's left edge 40dp from the strip's.
    LaunchedEffect(state.loaded, selected, state.cards.size, state.current) {
        if (!state.loaded || selected < 0) return@LaunchedEffect
        val left = with(density) { selected * (MiniWidth.roundToPx() + CardGap.roundToPx()) - 40.dp.roundToPx() }
        scroll.scrollTo(maxOf(0, left))
    }

    Row(
        modifier
            .fillMaxWidth()
            .horizontalScroll(scroll)
            .padding(start = 0.dp, top = 8.dp, end = 8.dp, bottom = 4.dp),
    ) {
        for (card in state.cards) {
            ThemeCardView(
                card,
                menuOpen = menuFor == card.familyId && card.familyId != null,
                checked = card.variants.indexOfFirst { it.id == state.current },
                onPick = {
                    if (card.selected && card.variants.size > 1) menuFor = card.familyId else vm.choose(card.apply)
                },
                onMenu = { menuFor = card.familyId },
                onMenuClosed = { menuFor = null },
                onChoose = vm::choose,
                onRemove = { deleting = card },
            )
            Spacer(Modifier.width(CardGap))
        }
        if (state.loaded) MoreCard(onClick = browser::explore)
    }

    deleting?.let { card ->
        val family = card.familyId ?: return@let
        ConfirmDialog(
            title = text(R.string.theme_delete),
            message = text(R.string.theme_delete_detail, card.familyName),
            confirm = text(R.string.theme_delete),
            onDismiss = { deleting = null },
            onConfirm = { vm.remove(family) },
        )
    }
}

/** themeCard(...): the miniature and the name under it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ThemeCardView(
    card: ThemeCard,
    menuOpen: Boolean,
    checked: Int,
    onPick: () -> Unit,
    onMenu: () -> Unit,
    onMenuClosed: () -> Unit,
    onChoose: (String) -> Unit,
    onRemove: () -> Unit,
) {
    val palette = SonoraTheme.palette
    val label = card.label.resolve()
    val anchor = rememberAnchor()
    Column(
        Modifier
            .anchor(anchor)
            .semantics(mergeDescendants = true) { contentDescription = label }
            // The old card had no pressed look: it was a plain clickable layout.
            .combinedClickable(
                interactionSource = null,
                indication = null,
                onLongClick = if (card.removable) onRemove else null,
                onClick = onPick,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ThemeMini(card.palettes, card.selected, Modifier.size(MiniWidth, MiniHeight))
        val many = card.variants.size > 1
        Text(
            label,
            Modifier
                .width(MiniWidth)
                .then(if (many) Modifier.clickable(interactionSource = null, indication = null, onClick = onMenu) else Modifier)
                .padding(top = 8.dp),
            color = if (card.selected) palette.text else palette.muted,
            style = AppType.text(12, semibold = card.selected),
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    if (menuOpen) {
        // chooseVariant(family, anchor): one row per variant, the one in use ticked.
        val items = remember(card.variants, onChoose) {
            card.variants.map { v -> PopupItem(plain(v.title)) { onChoose(v.id) } }
        }
        PopupList(anchor.bounds, items, checked, onMenuClosed)
    }
}

/** The last card opens the community themes, where the desktop's opens its themes folder. */
@Composable
private fun MoreCard(onClick: () -> Unit) {
    val palette = SonoraTheme.palette
    Column(
        Modifier.clickable(interactionSource = null, indication = null, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(MiniWidth, MiniHeight)
                .drawBehind {
                    val radius = CornerRadius(10.dp.toPx())
                    val stroke = 1.dp.toPx()
                    drawRoundRect(palette.card, cornerRadius = radius)
                    drawRoundRect(
                        palette.border,
                        topLeft = Offset(stroke / 2, stroke / 2),
                        size = Size(size.width - stroke, size.height - stroke),
                        cornerRadius = radius,
                        style = Stroke(
                            stroke,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())),
                        ),
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            Text("+", color = palette.muted, style = AppType.text(26))
        }
        Text(
            stringResource(R.string.explore_themes),
            Modifier.width(MiniWidth).padding(top = 8.dp),
            color = palette.muted,
            style = AppType.text(12),
            textAlign = TextAlign.Center,
        )
    }
}
