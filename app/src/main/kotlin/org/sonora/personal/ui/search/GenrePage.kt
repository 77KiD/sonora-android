package org.sonora.personal.ui.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.R
import org.sonora.personal.state.Destination
import org.sonora.personal.state.search.GenreViewModel
import org.sonora.personal.ui.LocalNavigator
import org.sonora.personal.ui.components.FeedShelf
import org.sonora.personal.ui.components.PageNote
import org.sonora.personal.ui.components.PageScaffold
import org.sonora.personal.ui.pageViewModel
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.SonoraTheme

private val CrumbStyle = AppType.text(12)

/** genrePage(): the crumb back to the search page, the genre's name, then its shelves of playlists, or a note
 *  while they load, when they failed or when there are none. A pull reads nothing again. */
@Composable
internal fun GenrePage(destination: Destination.GenrePage) {
    val genre = destination.genre
    val vm = pageViewModel { GenreViewModel(it, genre) }
    val state by vm.state.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    val palette = SonoraTheme.palette
    val back = remember(navigator) { { navigator.open(Destination.Search()) } }

    PageScaffold {
        item(key = "crumb", contentType = "crumb") {
            // The old crumb was a plain line of text: a press showed nothing.
            Text(
                "\u2039  " + stringResource(R.string.search),
                Modifier
                    .fillMaxWidth()
                    .clickable(interactionSource = null, indication = null, onClick = back)
                    .padding(start = 2.dp, top = 14.dp),
                color = palette.muted,
                style = CrumbStyle,
            )
        }
        item(key = "title", contentType = "title") {
            Text(
                genre.title,
                Modifier.fillMaxWidth().padding(start = 2.dp, top = 4.dp, bottom = 6.dp),
                color = palette.text,
                style = AppType.pageTitle,
            )
        }
        val shelves = state.shelves
        when {
            shelves == null -> item(key = "note", contentType = "note") {
                PageNote(stringResource(if (state.failed) R.string.network_error else R.string.loading))
            }
            shelves.empty -> item(key = "note", contentType = "note") { PageNote(stringResource(R.string.no_results)) }
            else -> items(shelves.sections.size, key = { "shelf:$it" }, contentType = { "shelf" }) { at ->
                FeedShelf(shelves.sections[at], null)
            }
        }
    }
}
