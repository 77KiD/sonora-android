package org.sonora.personal.ui.app

import android.graphics.drawable.GradientDrawable
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.R
import org.sonora.personal.data.PlaybackRepository
import org.sonora.personal.data.Prefs
import org.sonora.personal.data.Sources
import org.sonora.personal.ui.LocalContainer
import org.sonora.personal.ui.LocalNavigator
import org.sonora.personal.ui.LocalWindowLayout
import org.sonora.personal.ui.collect
import org.sonora.personal.ui.components.Glyph
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.Dimens
import org.sonora.personal.ui.theme.SonoraTheme
import kotlin.math.min
import kotlin.math.roundToInt

private val TitleStyle = AppType.text(13)

/** The corners the picture is cut to. */
private val PictureCorner = 8.dp

/** The page fills the frame it is put in. */
private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT

/** The tallest the picture is beside a sideways page: there it must leave the page its room. */
private val PictureLimit = 150.dp

/** showVideo(): the service's YouTube player page, shown while a YouTube song plays; the page itself lives in
 *  the service. It draws nothing, and takes no room, unless PlaybackState.video, the phone's song is a YouTube
 *  song and Prefs.ShowVideo (off, YouTube songs play as sound alone). Else the title line with the close key,
 *  which stops playback, then the picture, 16:9 of the panel's width and at most 150dp high beside a sideways
 *  page. It is as wide as it is given.
 *
 *  The service owns ONE page, so only one VideoPanel may be composed at a time. This one is for the place
 *  between the status line and the page, upright and sideways; the one atop the sideways queue is composed by
 *  QueuePanel itself. */
@Composable
fun VideoPanel(modifier: Modifier = Modifier) {
    VideoPanel(modifier, atopQueue = false)
}

/** [atopQueue] = the panel stands in the sideways queue column, between its heading and its list. */
@Composable
internal fun VideoPanel(modifier: Modifier, atopQueue: Boolean) {
    val palette = SonoraTheme.palette
    val container = LocalContainer.current
    val playback = container.playback
    val landscape = LocalWindowLayout.current.landscape
    val state by playback.state.collectAsStateWithLifecycle()
    val wanted by Prefs.ShowVideo.collect()
    val front by container.lifecycle.foreground.collectAsStateWithLifecycle()
    val nav by LocalNavigator.current.state.collectAsStateWithLifecycle()
    // The page plays the phone's own song, whatever song of a paired computer the player bars show.
    val track = state.phoneTrack
    val shown = state.video && track != null && track.source == Sources.YOUTUBE && wanted
    // Nobody sees the picture behind the full screen player or while Sonora is not in front.
    val visible = front && !nav.playerOpen
    val frame = remember(playback) { VideoFrame(playback) }

    // The old player looked for the page, and told it whether it is seen, each time the service reported. The
    // service may make its page, or another one, at any time, so that is still when it is asked for.
    LaunchedEffect(frame, shown, visible) {
        playback.progress.collect { frame.show(shown, visible) }
    }
    // releaseVideo(): the page goes back to the service when the panel goes, so it plays on without it.
    DisposableEffect(frame) {
        onDispose { frame.release() }
    }

    if (!shown) return
    Column(
        modifier
            .fillMaxWidth()
            .then(
                if (landscape) {
                    Modifier.padding(start = 12.dp, end = 12.dp, bottom = 4.dp)
                } else {
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                },
            ),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                track.title,
                Modifier.weight(1f).height(40.dp).wrapContentHeight(Alignment.CenterVertically),
                color = palette.text,
                style = TitleStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Glyph("close", R.string.stop, onClick = playback::stop)
        }
        AndroidView(
            factory = { context -> FrameLayout(context).also { frame.host = it } },
            modifier = Modifier.fillMaxWidth().picture(landscape, atopQueue),
            onRelease = { host ->
                host.removeAllViews()
                if (frame.host === host) frame.host = null
            },
        )
    }
}

/** The picture's size. Upright it is 16:9 of the width it has. Atop the queue it is 16:9 of the queue column
 *  less its padding. Beside a folded queue the old window worked it out from the page's width less 32dp, though
 *  only 24dp of that are padding there, and held it to the limit. */
private fun Modifier.picture(landscape: Boolean, atopQueue: Boolean): Modifier = layout { measurable, constraints ->
    val width = if (constraints.hasBoundedWidth) constraints.maxWidth else constraints.minWidth
    val basis = when {
        !landscape -> width
        atopQueue -> (Dimens.QueueWidth - 24.dp).roundToPx()
        else -> width - 8.dp.roundToPx()
    }
    var height = (basis * 9f / 16f).roundToInt().coerceAtLeast(0)
    if (landscape && !atopQueue) height = min(height, PictureLimit.roundToPx())
    val placeable = measurable.measure(Constraints.fixed(width, height))
    layout(width, height) { placeable.place(0, 0) }
}

/** Where the service's page stands in this panel. The page is the service's own view: it is moved in and out of
 *  [host], never made or destroyed here. */
private class VideoFrame(private val playback: PlaybackRepository) {
    /** The view the picture is put in, while the panel draws one. */
    var host: FrameLayout? = null

    /** Puts the page where it belongs, then tells the player whether its picture is on screen now, so that it
     *  streams a small video while nobody sees it. */
    fun show(shown: Boolean, visible: Boolean) {
        val frame = host
        val page = if (shown && frame != null) playback.videoView() else null
        if (frame != null) {
            if (page == null) {
                frame.removeAllViews()
            } else if (page.parent !== frame) {
                // The page may still stand in the frame of a panel that is on its way out.
                (page.parent as? ViewGroup)?.removeView(page)
                frame.removeAllViews()
                page.background = GradientDrawable().apply {
                    setColor(android.graphics.Color.BLACK)
                    cornerRadius = (PictureCorner.value * frame.resources.displayMetrics.density).roundToInt().toFloat()
                }
                page.clipToOutline = true
                frame.addView(page, FrameLayout.LayoutParams(MATCH, MATCH))
            }
        }
        playback.videoSeen(visible && page != null && frame != null && page.parent === frame)
    }

    fun release() {
        host?.removeAllViews()
        host = null
        playback.videoSeen(false)
    }
}
