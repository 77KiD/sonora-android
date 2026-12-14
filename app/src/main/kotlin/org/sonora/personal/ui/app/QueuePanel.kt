package org.sonora.personal.ui.app

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import org.sonora.personal.R
import org.sonora.personal.ui.components.Glyph
import org.sonora.personal.ui.components.QueueList
import org.sonora.personal.ui.components.SlideDrawer
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.Dimens
import org.sonora.personal.ui.theme.SonoraTheme
import kotlin.math.max
import kotlin.math.roundToInt

private val PanelHeading = AppType.text(15, semibold = true)
private val DrawerHeading = AppType.text(17, semibold = true)

/** The room around the rows of each list; it scrolls with them. */
private val PanelRows = PaddingValues(start = 4.dp, end = 4.dp, bottom = 16.dp)
private val DrawerRows = PaddingValues(start = 8.dp, end = 8.dp, bottom = 16.dp)

/** The sideways queue column: what plays now and next, with the YouTube picture on top while a video plays.
 *  A hairline down its page side, then the heading, the video panel, which is composed here and nowhere else
 *  while this column shows, and the queue. It is Dimens.QueueWidth wide and as tall as it is given unless
 *  [modifier] says otherwise. The shell composes it only while Prefs.QueueOpen is true. */
@Composable
fun QueuePanel(modifier: Modifier = Modifier) {
    val palette = SonoraTheme.palette
    val edge = with(LocalDensity.current) { max(1, (0.7f * density).roundToInt()).toDp() }
    Row(modifier.width(Dimens.QueueWidth).fillMaxHeight()) {
        Box(Modifier.width(edge).fillMaxHeight().background(palette.border))
        Column(Modifier.weight(1f).fillMaxHeight().background(palette.background)) {
            Text(
                stringResource(R.string.queue),
                Modifier.padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 4.dp),
                color = palette.text,
                style = PanelHeading,
            )
            VideoPanel(Modifier, atopQueue = true)
            QueueList(PanelRows, Modifier.weight(1f).fillMaxWidth())
        }
    }
}

/** showQueue(): upright the queue is the same list as the sideways panel, sliding in from the right over the
 *  dimmed page. A tap on the page, a swipe to the right, the back key or its close key puts it away, and
 *  [onClosed] is called once it is out. It fills the space it is given and keeps clear of the system bars and
 *  the cut-out at the top, on the right and at the bottom, while its colour runs under them. */
@Composable
fun QueueDrawer(onClosed: () -> Unit) {
    val palette = SonoraTheme.palette
    val width = min(380.dp, LocalConfiguration.current.screenWidthDp.dp * 0.88f)
    val clear = WindowInsets.systemBars.union(WindowInsets.displayCutout)
        .only(WindowInsetsSides.Top + WindowInsetsSides.Right + WindowInsetsSides.Bottom)
    SlideDrawer(onClosed, width, right = true) { close ->
        Column(Modifier.fillMaxSize().background(palette.background).windowInsetsPadding(clear)) {
            Row(
                Modifier.padding(start = 16.dp, top = 8.dp, end = 6.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.queue), Modifier.weight(1f), color = palette.text, style = DrawerHeading)
                // The key has always been named "Close video".
                Glyph("close", R.string.close_video, onClick = close)
            }
            QueueList(DrawerRows, Modifier.weight(1f).fillMaxWidth())
        }
    }
}
