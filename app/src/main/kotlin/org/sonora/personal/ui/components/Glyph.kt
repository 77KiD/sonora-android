package org.sonora.personal.ui.components

import android.graphics.Bitmap
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.sonora.personal.R
import org.sonora.personal.ui.theme.SonoraTheme

/** The drawable of an icon kind; a kind nobody knows is the settings cog, as it always was. */
@DrawableRes
fun glyphResource(kind: String): Int = when (kind) {
    "monitor" -> R.drawable.up_monitor
    "play" -> R.drawable.up_play
    "pause" -> R.drawable.up_pause
    "previous" -> R.drawable.up_previous
    "next" -> R.drawable.up_next
    "shuffle" -> R.drawable.up_shuffle
    "repeat" -> R.drawable.up_repeat
    "repeat_one" -> R.drawable.up_repeat_one
    "search" -> R.drawable.up_search
    "close" -> R.drawable.up_close
    "menu" -> R.drawable.up_menu
    "queue" -> R.drawable.up_queue
    "user" -> R.drawable.up_user
    "heart" -> R.drawable.up_heart
    "heart_filled" -> R.drawable.up_heart_filled
    "home" -> R.drawable.up_home
    "history" -> R.drawable.up_history
    "music" -> R.drawable.up_music
    "album" -> R.drawable.up_album
    "artist" -> R.drawable.up_artist
    "sidebar" -> R.drawable.up_sidebar
    "back" -> R.drawable.up_back
    "forward" -> R.drawable.up_forward
    "more" -> R.drawable.up_more
    "lyrics" -> R.drawable.up_lyrics
    "external" -> R.drawable.up_external
    "maximize" -> R.drawable.up_maximize
    "minimize" -> R.drawable.up_minimize
    "download" -> R.drawable.up_download
    else -> R.drawable.up_settings
}

/** The icon button. label = content description. size = the touch target (the icon is 20dp, 22dp when filled).
 *  Strong / weak colour by `active` and kind, the dot under an active shuffle / repeat, `single` = repeat one. */
@Composable
fun Glyph(
    kind: String,
    @StringRes label: Int,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    active: Boolean = false,
    filled: Boolean = false,
    single: Boolean = false,
    tint: Color = Color.Unspecified,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onClick: (() -> Unit)?,
) {
    val palette = SonoraTheme.palette
    val name = stringResource(label)
    val painter = painterResource(glyphResource(if (single && kind == "repeat") "repeat_one" else kind))
    // Inside the full screen player the palette's text is white and its muted the player's own, so the same
    // two colours serve there.
    val strong = active || kind == "play" || kind == "pause" || kind == "sidebar" || kind == "back" ||
        kind == "heart_filled"
    val colour = when {
        filled -> palette.onPrimary
        tint.isSpecified -> tint
        strong -> palette.text
        else -> palette.muted
    }
    val disc = palette.primary
    val dotted = active && !filled && (kind == "shuffle" || kind == "repeat")
    val dot = if (tint.isSpecified) tint else palette.text
    val press = when {
        onLongClick != null ->
            Modifier.combinedClickable(enabled = enabled, role = Role.Button, onLongClick = onLongClick,
                onClick = onClick ?: {})
        onClick != null -> Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        else -> Modifier
    }
    Box(
        modifier
            .size(size)
            // The old view's ripple was its background, so the circle, the icon and the dot are drawn over the
            // press feedback, not under it.
            .drawWithContent {
                drawContent()
                val box = this.size
                val side = (if (filled) 22.dp else 20.dp).roundToPx()
                val left = (box.width.toInt() - side) / 2
                val top = (box.height.toInt() - side) / 2
                if (filled) drawCircle(disc, radius = box.minDimension / 2f)
                translate(left.toFloat(), top.toFloat()) {
                    with(painter) { draw(Size(side.toFloat(), side.toFloat()), colorFilter = ColorFilter.tint(colour)) }
                }
                if (dotted) {
                    val centre = Offset(box.width / 2f, (top + side + 4.dp.roundToPx()).toFloat())
                    drawCircle(dot, radius = 2.dp.roundToPx().toFloat(), center = centre)
                }
            }
            .then(press)
            // The old view said it was a button whether or not anything listened.
            .semantics { contentDescription = name; role = Role.Button },
    )
}

/** The account key: the listener's picture as a 28dp circle, or the "user" glyph. */
@Composable
fun AvatarGlyph(
    picture: Bitmap?,
    @StringRes label: Int,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    onClick: () -> Unit,
) {
    if (picture == null) {
        Glyph("user", label, modifier, size, onClick = onClick)
        return
    }
    val name = stringResource(label)
    val image = remember(picture) { picture.asImageBitmap() }
    Box(
        modifier
            .size(size)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        // A circle a little larger than the icon it stands for, cut from the middle of the picture.
        Image(image, null, Modifier.size(28.dp).clip(CircleShape), contentScale = ContentScale.Crop)
    }
}

/** tinted(drawable, colour, dp): a drawable in one colour at a fixed size. */
@Composable
fun TintedIcon(
    @DrawableRes id: Int,
    tint: Color,
    size: Dp,
    modifier: Modifier = Modifier,
    description: String? = null,
) {
    Image(painterResource(id), description, modifier.size(size), colorFilter = ColorFilter.tint(tint))
}
