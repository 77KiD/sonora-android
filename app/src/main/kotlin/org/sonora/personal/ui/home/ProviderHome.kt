package org.sonora.personal.ui.home

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.sonora.personal.R
import org.sonora.personal.Track
import org.sonora.personal.state.home.DeckViewModel
import org.sonora.personal.state.home.HomeState
import org.sonora.personal.ui.LocalActions
import org.sonora.personal.ui.components.FeedShelf
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.SonoraTheme

private val WaitStyle = AppType.text(13)

/** providerHome(provider), main-1 §1.11: the service's own home page. It opens with Quick picks, then says that
 *  it loads while the page is read for the first time, then shows the service's shelves in the order sent. */
internal fun LazyListScope.providerHome(state: HomeState.Service, decks: DeckViewModel) {
    if (state.picks.isNotEmpty()) {
        // The old song menu was handed the page's list, which this page left empty: the song goes alone.
        item(key = "quick") { QuickPicks(state.picks, state.pickFrom, decks, menuList = emptyList()) }
    }
    val feed = state.feed
    if (feed == null) {
        item(key = "loading") { LoadingLine(bottom = 26.dp) }
        return
    }
    itemsIndexed(feed.sections, key = { at, _ -> "shelf:$at" }) { _, section -> FeedShelf(section) }
}

/** quickPicks(picks, library): the desktop's Quick picks card; a pick plays its station, with [library] as what
 *  plays if no station comes. */
@Composable
internal fun QuickPicks(picks: List<Track>, library: List<Track>, decks: DeckViewModel, menuList: List<Track>) {
    val actions = LocalActions.current
    Deck(
        heading = stringResource(R.string.quick_picks),
        picks = picks,
        at = decks.quick,
        onMove = decks::setQuick,
        menuList = menuList,
        onMore = null,
    ) { track -> actions.radio(track, library) }
}

/** The muted line that stands where a service's page will be while it is read. */
@Composable
internal fun LoadingLine(bottom: Dp) {
    Text(
        stringResource(R.string.loading),
        Modifier.fillMaxWidth().padding(start = 2.dp, top = 26.dp, bottom = bottom),
        color = SonoraTheme.palette.muted,
        style = WaitStyle,
    )
}
