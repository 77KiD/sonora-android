package org.sonora.personal.ui.components

import android.content.Context
import android.view.View
import android.widget.ImageView
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import org.sonora.personal.R
import org.sonora.personal.Track
import org.sonora.personal.ui.LocalContainer
import org.sonora.personal.ui.theme.SonoraTheme
import kotlin.math.min

/** A song's cover, as artwork(Track) drew it: the picture over a rounded muted square. No track = the
 *  placeholder only. The album's name is what a screen reader says; with no song it says "Now playing". */
@Composable
fun TrackArtwork(track: Track?, modifier: Modifier = Modifier, placeholder: String = "music", corner: Dp = 6.dp) {
    val described = track?.album ?: stringResource(R.string.now_playing)
    if (track == null) {
        // The bare cover of the player showed the note at its own size; every other glyph came from
        // placeholder(glyph), which drew a larger one.
        Box(modifier.frame(corner, described).mark(placeholder, if (placeholder == "music") 24.dp else 28.dp))
    } else {
        Box(modifier.frame(corner, described)) { Picture(track, "") }
    }
}

/** A picture known only by its address (playlist, album and artist covers). An empty address = the placeholder only. */
@Composable
fun UrlArtwork(address: String, modifier: Modifier = Modifier, placeholder: String = "queue", corner: Dp = 6.dp) {
    if (address.isEmpty()) {
        ArtPlaceholder(placeholder, modifier, corner)
    } else {
        Box(modifier.frame(corner, null)) { Picture(null, address) }
    }
}

/** placeholder(glyph): a muted icon on a rounded background. */
@Composable
fun ArtPlaceholder(glyph: String, modifier: Modifier = Modifier, corner: Dp = 6.dp) {
    Box(modifier.frame(corner, null).mark(glyph, 28.dp))
}

/** The image view with the key it was last bound to. The engine keeps tags of its own on the view, so the key
 *  lives in a field. */
private class ArtView(context: Context) : ImageView(context) {
    var bound: String? = null
}

/** The picture itself. While it loads, and when there is none, the engine draws its own note on the view, as it
 *  did on every cover of the old screens; that is why no glyph is drawn underneath a view that is bound. */
@Composable
private fun BoxScope.Picture(track: Track?, address: String) {
    val loader = LocalContainer.current.artwork
    val key = if (track != null) track.id + "|" + track.artwork else address
    AndroidView(
        factory = { context ->
            ArtView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                // The frame around it carries the description.
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
        },
        modifier = Modifier.matchParentSize(),
        update = { view ->
            if (view.bound != key) {
                loader.clear(view)
                view.bound = key
                if (track != null) loader.bind(view, track) else loader.bind(view, address)
            }
        },
        // A lazy list hands the view to another row: it must not show, or be given, the old row's picture.
        onReset = { view ->
            loader.clear(view)
            view.bound = null
        },
        onRelease = { view ->
            loader.clear(view)
            view.bound = null
        },
    )
}

/** The rounded muted square every cover sits on, clipped as the old image views were to their outline. */
@Composable
private fun Modifier.frame(corner: Dp, description: String?): Modifier {
    val shape = remember(corner) { RoundedCornerShape(corner) }
    val framed = clip(shape).background(SonoraTheme.palette.mutedBackground)
    return if (description.isNullOrEmpty()) framed else framed.semantics { contentDescription = description }
}

/** The placeholder's icon in the muted colour, centred, and never larger than the frame (CENTER_INSIDE). */
@Composable
private fun Modifier.mark(glyph: String, side: Dp): Modifier {
    val painter = painterResource(placeholderResource(glyph))
    return drawMark(painter, SonoraTheme.palette.muted, side)
}

private fun Modifier.drawMark(painter: Painter, tint: Color, side: Dp): Modifier = drawBehind {
    val edge = min(side.roundToPx().toFloat(), size.minDimension)
    translate((size.width - edge) / 2f, (size.height - edge) / 2f) {
        with(painter) { draw(Size(edge, edge), colorFilter = ColorFilter.tint(tint)) }
    }
}

/** The five pictures placeholder(glyph) knew; "artist", "download" and anything else are the note. */
@DrawableRes
private fun placeholderResource(glyph: String): Int = when (glyph) {
    "heart" -> R.drawable.up_heart_filled
    "queue" -> R.drawable.up_queue
    "user" -> R.drawable.up_user
    "home" -> R.drawable.up_home
    else -> R.drawable.up_music
}
