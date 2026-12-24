package org.sonora.personal.ui.app

import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.min
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.R
import org.sonora.personal.data.Pin
import org.sonora.personal.state.Destination
import org.sonora.personal.state.Overlay
import org.sonora.personal.ui.LocalActions
import org.sonora.personal.ui.LocalContainer
import org.sonora.personal.ui.LocalNavigator
import org.sonora.personal.ui.components.Anchor
import org.sonora.personal.ui.components.SlideDrawer
import org.sonora.personal.ui.components.TintedIcon
import org.sonora.personal.ui.components.anchor
import org.sonora.personal.ui.components.glyphResource
import org.sonora.personal.ui.components.rememberAnchor
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.Dimens
import org.sonora.personal.ui.theme.SonoraTheme

/** The filled background of the row whose page is open. */
private val ActiveShape = RoundedCornerShape(7.dp)

/** The room around the rows: in the upright drawer, and in the narrower column beside the sideways page. */
private val DrawerPadding = PaddingValues(start = 12.dp, top = 18.dp, end = 12.dp, bottom = 18.dp)
private val ColumnPadding = PaddingValues(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 12.dp)

private val LogoStyle = AppType.text(17, semibold = true)
private val RowStyle = AppType.text(14)
private val LabelStyle = AppType.text(11)

/** The hint's lines stand 1.2 times their own height apart. Inter's line is 1.21 times the text size, and the
 *  room is kept between the lines only, not above the first or under the last. */
private val HintStyle = AppType.small.copy(
    lineHeight = 1.452.em,
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Proportional, LineHeightStyle.Trim.Both),
)

/** One row that opens a page. */
private class PageRow(val glyph: String, @StringRes val label: Int, val destination: Destination)

/** The Search row is the old openSearch(): the box takes the focus and the keyboard opens. */
private val Pages = listOf(
    PageRow("home", R.string.home, Destination.Home),
    PageRow("search", R.string.search, Destination.Search(focus = true)),
    PageRow("history", R.string.history, Destination.History),
    PageRow("heart", R.string.favorites, Destination.Favorites),
)

private val LibraryPages = listOf(
    PageRow("music", R.string.songs, Destination.Songs),
    PageRow("album", R.string.albums, Destination.Albums),
    PageRow("artist", R.string.artists, Destination.Artists),
    PageRow("queue", R.string.playlists, Destination.Playlists),
    PageRow("play", R.string.radio, Destination.Radio),
    PageRow("download", R.string.downloads, Destination.Downloads),
)

/** fillMenu(menu, close): the desktop's sidebar: the pages, the library, then what the listener pinned. Accounts
 *  and settings live in the account menu. It paints its own background, scrolls when it is taller than its room
 *  and keeps its own padding. [logo] = the upright drawer's form, with the logo line on top and the drawer's
 *  wider padding; without it this is the column beside the sideways page, Dimens.SideWidth wide and as tall as
 *  it is given unless [modifier] says otherwise. [onNavigate] runs before a row opens its page: the drawer
 *  passes its own closing. */
@Composable
fun SidebarContent(modifier: Modifier = Modifier, logo: Boolean, onNavigate: () -> Unit = {}) {
    val palette = SonoraTheme.palette
    val navigator = LocalNavigator.current
    val actions = LocalActions.current
    val nav by navigator.state.collectAsStateWithLifecycle()
    val pins by LocalContainer.current.pins.pins.collectAsStateWithLifecycle()
    val page = nav.current.destination.id
    val frame = if (logo) modifier else modifier.width(Dimens.SideWidth).fillMaxHeight()
    Column(
        frame
            .background(palette.sidebar)
            .verticalScroll(rememberScrollState())
            .padding(if (logo) DrawerPadding else ColumnPadding),
    ) {
        if (logo) {
            Row(Modifier.padding(start = 8.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(R.drawable.ic_sonora), null, Modifier.size(26.dp))
                Text("Sonora", Modifier.padding(start = 10.dp), color = palette.text, style = LogoStyle)
            }
        }
        for (row in Pages) PageItem(row, page, navigator::open, onNavigate)
        NavLabel(R.string.library)
        for (row in LibraryPages) PageItem(row, page, navigator::open, onNavigate)
        NavLabel(R.string.pinned)
        if (pins.isEmpty()) {
            Text(
                stringResource(R.string.pin_hint),
                Modifier.padding(start = 10.dp, top = 2.dp, end = 10.dp, bottom = 6.dp),
                color = palette.muted,
                style = HintStyle,
            )
        }
        for (pin in pins) {
            key(pin.kind, pin.key) {
                val anchor = rememberAnchor()
                NavRow(
                    pin.title,
                    pinGlyph(pin),
                    // The pinned favorites are marked while the favorites page is open, as its own row is.
                    active = pin.kind == "favorites" && page == Destination.Favorites.id,
                    anchor = anchor,
                    onLongClick = { navigator.show(Overlay.PinMenu(pin, anchor.bounds)) },
                ) {
                    onNavigate()
                    actions.openPin(pin)
                }
            }
        }
    }
}

/** navigation(): the upright sidebar. It slides in from the left over the dimmed page; a tap on the page, a
 *  swipe to the left, the back key or any of its rows puts it away, and [onClosed] is called once it is out.
 *  It fills the space it is given and keeps its rows clear of the system bars and the cut-out on the left, at
 *  the top and at the bottom, while its colour runs under them. */
@Composable
fun PortraitSidebar(onClosed: () -> Unit) {
    val palette = SonoraTheme.palette
    val width = min(300.dp, LocalConfiguration.current.screenWidthDp.dp * 0.82f)
    val clear = WindowInsets.systemBars.union(WindowInsets.displayCutout)
        .only(WindowInsetsSides.Left + WindowInsetsSides.Top + WindowInsetsSides.Bottom)
    SlideDrawer(onClosed, width) { close ->
        Box(Modifier.fillMaxSize().background(palette.sidebar).windowInsetsPadding(clear)) {
            // Every row first starts the closing slide and then opens its page.
            SidebarContent(Modifier.fillMaxSize(), logo = true, onNavigate = close)
        }
    }
}

/** navItem: a row for a page, marked while that page is the one open. */
@Composable
private fun PageItem(row: PageRow, page: String, open: (Destination) -> Unit, onNavigate: () -> Unit) {
    NavRow(stringResource(row.label), row.glyph, active = page == row.destination.id) {
        onNavigate()
        open(row.destination)
    }
}

/** navLabel: the name of a group of rows. */
@Composable
private fun NavLabel(@StringRes label: Int) {
    Text(
        stringResource(label),
        Modifier.padding(start = 10.dp, top = 18.dp, bottom = 6.dp),
        color = SonoraTheme.palette.muted,
        style = LabelStyle,
    )
}

/** navRow: an icon and one line, 40dp high with 2dp under it. The row whose page is open has a filled
 *  background where the others have their ripple, so it shows no press. [anchor] learns where the row itself
 *  is, without the room under it, for a menu that opens from it. */
@Composable
private fun NavRow(
    label: String,
    glyph: String,
    active: Boolean = false,
    anchor: Anchor? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val palette = SonoraTheme.palette
    Row(
        Modifier
            .padding(bottom = 2.dp)
            .fillMaxWidth()
            .height(40.dp)
            .then(if (anchor != null) Modifier.anchor(anchor) else Modifier)
            .then(if (active) Modifier.background(palette.active, ActiveShape) else Modifier)
            .combinedClickable(
                interactionSource = null,
                indication = if (active) null else LocalIndication.current,
                onLongClick = onLongClick,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TintedIcon(glyphResource(glyph), palette.text, 17.dp)
        Text(
            label,
            Modifier.weight(1f).padding(start = 12.dp),
            color = palette.text,
            style = RowStyle,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A pinned album and a pinned artist have their own icons; a playlist, and anything else, the queue's. */
private fun pinGlyph(pin: Pin): String = when (pin.kind) {
    "favorites" -> "heart"
    "album" -> "album"
    "artist" -> "artist"
    else -> "queue"
}
