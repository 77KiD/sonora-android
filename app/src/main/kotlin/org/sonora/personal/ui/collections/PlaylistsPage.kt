package org.sonora.personal.ui.collections

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.R
import org.sonora.personal.state.Destination
import org.sonora.personal.state.collections.PlaylistsViewModel
import org.sonora.personal.ui.LocalNavigator
import org.sonora.personal.ui.LocalWindowLayout
import org.sonora.personal.ui.components.Art
import org.sonora.personal.ui.components.CoverCard
import org.sonora.personal.ui.components.PageScaffold
import org.sonora.personal.ui.components.PageTitle
import org.sonora.personal.ui.components.Pill
import org.sonora.personal.ui.components.PlaylistCard
import org.sonora.personal.ui.components.columnsFor
import org.sonora.personal.ui.components.gridItems
import org.sonora.personal.ui.pageViewModel
import org.sonora.personal.ui.resolve
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.SonoraTheme

private val NoteStyle = AppType.text(13)

/** playlistsPage(), main-2 §1.2: the Favorites card, then every playlist of the source filter, two to a row
 *  upright and as many 150dp cards as fit sideways. With no playlist the page says why and offers the accounts
 *  page instead; the Favorites card is not shown then. */
@Composable
fun PlaylistsPage() {
    val vm = pageViewModel { PlaylistsViewModel(it) }
    val state by vm.state.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    val columns = columnsFor(LocalWindowLayout.current, 2, 150.dp)
    PageScaffold(sync = true) {
        item(key = "title") { PageTitle(stringResource(R.string.playlists)) }
        val cards = state.cards
        if (cards.isEmpty()) {
            item(key = "empty") {
                Text(
                    state.emptyNote.resolve(),
                    Modifier.fillMaxWidth().padding(start = 2.dp, top = 20.dp, end = 2.dp, bottom = 12.dp),
                    color = SonoraTheme.palette.muted,
                    style = NoteStyle,
                )
            }
            item(key = "accounts") {
                Row {
                    Pill(stringResource(R.string.accounts), primary = true, Modifier.height(38.dp)) {
                        navigator.open(Destination.Accounts)
                    }
                }
            }
            return@PageScaffold
        }
        // The Favorites card comes first, then one card per playlist.
        gridItems(cards.size + 1, columns, key = { if (it == 0) "favorites" else "playlist:$it:" + cards[it - 1].key }) { at ->
            if (at == 0) FavoritesCard(state.favorites) else PlaylistCard(cards[at - 1])
        }
    }
}

/** favoritesCard(): the heart, the word Favorites and how many favourites the music shown has. */
@Composable
private fun FavoritesCard(count: Int) {
    val navigator = LocalNavigator.current
    CoverCard(Art.None("heart"), stringResource(R.string.favorites), stringResource(R.string.song_count, count)) {
        navigator.open(Destination.Favorites)
    }
}
