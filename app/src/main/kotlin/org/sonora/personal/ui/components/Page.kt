package org.sonora.personal.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import org.sonora.personal.R
import org.sonora.personal.ui.LocalActions
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.SonoraTheme

/** The room the old page kept around its rows. */
private val PagePadding = PaddingValues(start = 16.dp, top = 4.dp, end = 16.dp, bottom = 24.dp)

/** A page: one lazy column with the page's paddings and pull to refresh. A pull calls
 *  LocalActions.refresh(sync, onRefresh ?: {}): the table at the end of 5.10 says what each page passes.
 *  refresh = false: no pull at all (Settings, Accounts, Scrobbling). header stays above the list (the search
 *  box): it gets the page's side paddings and the page's top padding, and the list under it then starts with
 *  none, so a header and the list read as one page. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PageScaffold(
    modifier: Modifier = Modifier,
    refresh: Boolean = true,
    sync: Boolean = false,
    onRefresh: (suspend () -> Unit)? = null,
    listState: LazyListState = rememberLazyListState(),
    header: (@Composable () -> Unit)? = null,
    content: LazyListScope.() -> Unit,
) {
    val padding = if (header == null) PagePadding else HeadedPadding
    Column(modifier.fillMaxSize()) {
        if (header != null) {
            Box(Modifier.fillMaxWidth().padding(start = 16.dp, top = 4.dp, end = 16.dp)) { header() }
        }
        if (!refresh) {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), listState, padding, content = content)
            return@Column
        }
        val palette = SonoraTheme.palette
        val actions = LocalActions.current
        val refreshing by actions.refreshing.collectAsStateWithLifecycle()
        val pull = rememberPullToRefreshState()
        val scope = rememberCoroutineScope()
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                actions.refresh(sync, onRefresh ?: NoWork)
                // The spinner waits where it was let go until `refreshing` turns. Should a pull start nothing,
                // it is sent back instead of standing there for good.
                if (!actions.refreshing.value) scope.launch { pull.animateToHidden() }
            },
            modifier = Modifier.weight(1f).fillMaxWidth(),
            state = pull,
            indicator = {
                PullToRefreshDefaults.Indicator(
                    state = pull,
                    isRefreshing = refreshing,
                    modifier = Modifier.align(Alignment.TopCenter),
                    containerColor = palette.card,
                    color = palette.primary,
                )
            },
        ) {
            // The list fills the page also when it is short, so that a pull anywhere on the page counts.
            LazyColumn(Modifier.fillMaxSize(), listState, padding, content = content)
        }
    }
}

/** The page's paddings under a header, which has taken the top one. */
private val HeadedPadding = PaddingValues(start = 16.dp, top = 0.dp, end = 16.dp, bottom = 24.dp)

/** What a pull does on a page that reads nothing again of its own. */
private val NoWork: suspend () -> Unit = {}

/** pageTitle(title): the heading a page opens with. */
@Composable
fun PageTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier.fillMaxWidth().padding(start = 2.dp, top = 14.dp, bottom = 6.dp),
        color = SonoraTheme.palette.text,
        style = AppType.pageTitle,
    )
}

/** sectionTitle(title, more): the heading of a part of a page, with an arrow to the whole of it when there is
 *  more to see. */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, onMore: (() -> Unit)? = null) {
    Row(
        modifier.fillMaxWidth().padding(start = 2.dp, top = 22.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, Modifier.weight(1f), color = SonoraTheme.palette.text, style = AppType.sectionTitle)
        if (onMore != null) Glyph("forward", R.string.browse_sources, size = 36.dp, onClick = onMore)
    }
}

/** empty(message): what a page of the library shows when it has nothing: the note and a line under it. */
@Composable
fun EmptyBox(@StringRes message: Int, modifier: Modifier = Modifier) {
    val palette = SonoraTheme.palette
    Column(
        modifier.fillMaxWidth().padding(start = 22.dp, top = 40.dp, end = 22.dp, bottom = 35.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        TintedIcon(R.drawable.up_music, palette.muted, 44.dp)
        Text(
            stringResource(message),
            Modifier.padding(vertical = 18.dp),
            color = palette.muted,
            style = AppType.body,
            textAlign = TextAlign.Center,
        )
    }
}

/** A fifth more room between the lines than the font takes. */
private val NoteStyle = AppType.text(13).copy(lineHeight = 1.45.em)

/** pageNote(message): a muted line of a page: loading, a network error, nothing found. */
@Composable
fun PageNote(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 18.dp),
        color = SonoraTheme.palette.muted,
        style = NoteStyle,
    )
}
