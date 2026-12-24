package org.sonora.personal.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.R
import org.sonora.personal.Track
import org.sonora.personal.data.Genre
import org.sonora.personal.data.Sources
import org.sonora.personal.data.search.ExploreTile
import org.sonora.personal.state.Destination
import org.sonora.personal.state.Overlay
import org.sonora.personal.state.search.ExploreState
import org.sonora.personal.state.search.SearchViewModel
import org.sonora.personal.state.search.SearchVisit
import org.sonora.personal.ui.LocalActions
import org.sonora.personal.ui.LocalNavigator
import org.sonora.personal.ui.LocalWindowLayout
import org.sonora.personal.ui.appViewModel
import org.sonora.personal.ui.components.ArtPlaceholder
import org.sonora.personal.ui.components.PageNote
import org.sonora.personal.ui.components.PageScaffold
import org.sonora.personal.ui.components.PageTitle
import org.sonora.personal.ui.components.Pill
import org.sonora.personal.ui.components.SectionTitle
import org.sonora.personal.ui.components.columnsFor
import org.sonora.personal.ui.components.gridItems
import org.sonora.personal.ui.components.playingKey
import org.sonora.personal.ui.components.songTable
import org.sonora.personal.ui.pageViewModel
import org.sonora.personal.ui.resolve
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.SonoraTheme
import org.sonora.personal.ui.theme.sourceLabel

/** The sources the page offers before a search, always these four and in this order, signed in or not. */
private val Browsed = listOf(Sources.ALL, Sources.SPOTIFY, Sources.YOUTUBE, Sources.LOCAL)

private val TileShape = RoundedCornerShape(8.dp)
private val TileName = AppType.text(13, semibold = true)
private val FieldStyle = AppType.text(14)
private val CaptionStyle = AppType.text(12)

/** The search page (main-1 §1.6, §1.14; main-2 §1.18): the title and the box above the list, then the songs
 *  found, or with none the four source tiles and YouTube Music's moods and genres. */
@Composable
internal fun SearchPage(destination: Destination.Search) {
    val vm = appViewModel { SearchViewModel(it) }
    val visit = pageViewModel { SearchVisit(vm, destination.query) }
    val state by vm.state.collectAsStateWithLifecycle()
    val actions = LocalActions.current
    val navigator = LocalNavigator.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val focus = remember { FocusRequester() }

    // openSearch(): the box takes the focus and the keyboard opens, once per opening of the page.
    var focusGiven by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (destination.focus && !focusGiven) {
            focusGiven = true
            focus.requestFocus()
            keyboard?.show()
        }
    }

    val putAway = remember(keyboard, focusManager) {
        {
            keyboard?.hide()
            focusManager.clearFocus()
        }
    }
    // This entry is still the page shown: the navigator holds the very destination it was opened with.
    val onPage = remember(navigator, destination) { { navigator.state.value.current.destination === destination } }
    val submit = remember(vm, putAway, onPage) { { if (vm.search(onPage)) putAway() } }
    val onRefresh: suspend () -> Unit = remember(vm, putAway, onPage) { { vm.refresh(putAway, onPage) } }

    val tiles = state.results.isEmpty()
    if (tiles) LaunchedEffect(visit) { visit.tilesShown() }

    val shown = state.shown
    val playing = playingKey()
    // A result plays on its own with its station after it; the other results follow if no station comes.
    val onPlay = remember(shown, actions) { { index: Int -> shown.getOrNull(index)?.let { actions.radio(it, shown) }; Unit } }
    val onMenu = remember(shown, navigator) { { track: Track -> navigator.show(Overlay.TrackMenu(track, list = shown)) } }
    // The tiles change the filter and open the Songs page.
    val openSource = remember(actions, navigator) {
        { source: String ->
            actions.selectSource(source)
            navigator.open(Destination.Songs)
        }
    }
    val openGenre = remember(navigator) { { genre: Genre -> navigator.open(Destination.GenrePage(genre)) } }
    val columns = columnsFor(LocalWindowLayout.current, 2, 170.dp)

    PageScaffold(
        onRefresh = onRefresh,
        header = {
            Column(Modifier.fillMaxWidth()) {
                PageTitle(stringResource(R.string.search))
                SearchBox(vm.text, vm::edit, submit, focus)
            }
        },
    ) {
        if (tiles) {
            browse(columns, openSource)
            explore(state.explore, columns, openGenre)
        } else {
            songTable(shown, playing, keyPrefix = "result", countLine = true, onPlay = onPlay, onMenu = onMenu)
        }
    }
}

/** searchBox: the field and the Search pill beside it; the keyboard's Search key searches too. */
@Composable
private fun SearchBox(text: String, onEdit: (String) -> Unit, onSearch: () -> Unit, focus: FocusRequester) {
    val palette = SonoraTheme.palette
    val description = stringResource(R.string.search_hint)
    Row(
        Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value = text,
            onValueChange = onEdit,
            modifier = Modifier
                .weight(1f)
                .height(44.dp)
                .focusRequester(focus)
                .semantics { contentDescription = description },
            singleLine = true,
            textStyle = FieldStyle.copy(color = palette.text),
            cursorBrush = SolidColor(palette.primary),
            // A plain text field, as TYPE_CLASS_TEXT was: no correction of what is typed.
            keyboardOptions = KeyboardOptions(
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Text,
                imeAction = ImeAction.Search,
            ),
            keyboardActions = KeyboardActions(onSearch = { onSearch() }),
            decorationBox = { field ->
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(palette.background, TileShape)
                        .border(1.dp, palette.border, TileShape)
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (text.isEmpty()) {
                        Text(
                            stringResource(R.string.search_prompt),
                            color = palette.muted,
                            style = FieldStyle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    field()
                }
            },
        )
        Pill(stringResource(R.string.search), primary = false, modifier = Modifier.padding(start = 8.dp).height(44.dp),
            onClick = onSearch)
    }
}

/** browse(): the caption and the four source tiles, two to a row upright, as many 170dp tiles as fit sideways. */
private fun LazyListScope.browse(columns: Int, onPick: (String) -> Unit) {
    item(key = "browse", contentType = "browse caption") {
        Text(
            stringResource(R.string.browse_sources),
            Modifier.fillMaxWidth().padding(start = 2.dp, top = 14.dp, bottom = 8.dp),
            color = SonoraTheme.palette.muted,
            style = CaptionStyle,
        )
    }
    gridItems(Browsed.size, columns, key = { "source:" + Browsed[it] }, rowHeight = 56.dp) { at ->
        SourceTile(Browsed[at], onPick)
    }
}

/** A source tile: a placeholder picture and the source's name. The old tile showed nothing when pressed. */
@Composable
private fun SourceTile(source: String, onPick: (String) -> Unit) {
    val palette = SonoraTheme.palette
    val glyph = when (source) {
        Sources.LOCAL -> "music"
        Sources.ALL -> "home"
        else -> "queue"
    }
    Row(
        Modifier
            .fillMaxSize()
            .background(palette.card, TileShape)
            .clickable(interactionSource = null, indication = null) { onPick(source) }
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ArtPlaceholder(glyph, Modifier.size(36.dp), corner = 8.dp)
        Text(stringResource(sourceLabel(source)), Modifier.padding(start = 10.dp), color = palette.text, style = TileName)
    }
}

/** exploreTiles(): "Loading…" until the moods and genres are read, the network note when that failed, then a
 *  heading and a grid of tiles for each section. */
private fun LazyListScope.explore(explore: ExploreState, columns: Int, onOpen: (Genre) -> Unit) {
    val sections = explore.sections
    if (sections == null) {
        item(key = "explore:note", contentType = "note") {
            PageNote(stringResource(if (explore.failed) R.string.network_error else R.string.loading))
        }
        return
    }
    sections.forEachIndexed { s, section ->
        item(key = "explore:$s", contentType = "section title") { SectionTitle(section.title.resolve()) }
        gridItems(section.tiles.size, columns, key = { "explore:$s:$it" }, rowHeight = 52.dp) { at ->
            GenreTile(section.tiles[at], onOpen)
        }
    }
}

/** A mood or genre tile: the colour YouTube Music gives it as a stripe on the left, then its name. */
@Composable
private fun GenreTile(tile: ExploreTile, onOpen: (Genre) -> Unit) {
    val palette = SonoraTheme.palette
    val title = tile.genre.title
    Row(
        Modifier
            .fillMaxSize()
            .clip(TileShape)
            .background(palette.card)
            .clickable(interactionSource = null, indication = null) { onOpen(tile.genre) }
            .clearAndSetSemantics { contentDescription = title },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(6.dp).fillMaxHeight().background(tile.color))
        Text(
            title,
            Modifier.padding(start = 12.dp, end = 8.dp),
            color = palette.text,
            style = TileName,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
