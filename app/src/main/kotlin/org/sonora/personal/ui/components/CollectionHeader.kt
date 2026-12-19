package org.sonora.personal.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.R
import org.sonora.personal.Track
import org.sonora.personal.ui.LocalActions
import org.sonora.personal.ui.LocalContainer
import org.sonora.personal.ui.LocalWindowLayout
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.SonoraTheme

/** The Play pill's ends are half circles whatever its height. */
private val PillShape = RoundedCornerShape(999.dp)

/** The ring around the round keys beside Play. */
private val RingShape = RoundedCornerShape(19.dp)

/** The corners of a cover that is not a song's own picture. */
private val PlaceholderCorner = 8.dp

private val KeyHeight = 38.dp
private val KindStyle = AppType.text(11)
private val TitleStyle = AppType.text(24, semibold = true)

/** meta(list, prefix): how many songs and how long they play together, after the prefix when there is one.
 *  A song whose length is not known counts for nothing. */
@Composable
fun metaLine(tracks: List<Track>, prefix: String): String {
    val minutes = remember(tracks) { tracks.sumOf { maxOf(0L, it.duration) } / 60000 }
    val length = if (minutes >= 60) {
        stringResource(R.string.hours_minutes, (minutes / 60).toInt(), (minutes % 60).toInt())
    } else {
        stringResource(R.string.minutes_only, minutes.toInt())
    }
    val value = stringResource(R.string.track_meta, tracks.size, length)
    return if (prefix.isEmpty()) value else "$prefix • $value"
}

/** Cover, kind, title, meta, Play, Shuffle, "Download all" (through LocalActions), and an extra control.
 *  placeholder = the glyph shown when there is neither a cover song nor an address: "music", "heart" (Favorites)
 *  or "download" (Downloads). downloadAll = false leaves the "Download all" key out (the Downloads page; elsewhere
 *  the key shows when at least one of the songs can be downloaded).
 *
 *  Upright the keys are a row of their own under the cover; sideways they sit beside the cover, under the
 *  title, as on the desktop. [extra] gets what is left of that row, stands at its end and is made as tall as
 *  the keys. */
@Composable
fun CollectionHeader(
    kind: String,
    title: String,
    meta: String,
    cover: Track?,
    artwork: String,
    tracks: List<Track>,
    modifier: Modifier = Modifier,
    placeholder: String = "music",
    downloadAll: Boolean = true,
    extra: (@Composable () -> Unit)? = null,
) {
    val palette = SonoraTheme.palette
    val landscape = LocalWindowLayout.current.landscape
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 14.dp), verticalAlignment = Alignment.Bottom) {
            val side = Modifier.size(if (landscape) 96.dp else 112.dp)
            when {
                cover != null -> TrackArtwork(cover, side)
                artwork.isNotEmpty() -> UrlArtwork(artwork, side, placeholder = "music", corner = PlaceholderCorner)
                else -> ArtPlaceholder(placeholder, side, corner = PlaceholderCorner)
            }
            Column(Modifier.weight(1f).padding(start = 16.dp)) {
                if (kind.isNotEmpty()) Text(kind, color = palette.muted, style = KindStyle)
                Text(
                    title,
                    Modifier.padding(top = 2.dp, bottom = 4.dp),
                    color = palette.text,
                    style = TitleStyle,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(meta, color = palette.muted, style = AppType.small)
                if (landscape) HeaderKeys(tracks, downloadAll, extra, Modifier.padding(top = 10.dp))
            }
        }
        if (!landscape) HeaderKeys(tracks, downloadAll, extra, Modifier.padding(bottom = 10.dp))
    }
}

/** The row of keys: Play, Shuffle, Download all, and the extra control at the end. */
@Composable
private fun HeaderKeys(
    tracks: List<Track>,
    downloadAll: Boolean,
    extra: (@Composable () -> Unit)?,
    modifier: Modifier,
) {
    val palette = SonoraTheme.palette
    val actions = LocalActions.current
    val container = LocalContainer.current
    val downloads = container.downloads
    // Whether a song can be kept depends on its service being signed in, so the answer is taken again when a
    // service signs in or out.
    val services by container.accounts.services.collectAsStateWithLifecycle()
    // Where some song here can be kept on the phone, one button asks for them all.
    val keepable = remember(downloadAll, tracks, services) { downloadAll && tracks.any { downloads.can(it) } }
    // With nothing to play the two keys are there, faint, and do nothing.
    val live = tracks.isNotEmpty()
    val faint = if (live) 1f else 0.4f
    val ring = Modifier
        .clip(RingShape)
        .background(palette.background)
        .border(1.dp, palette.border, RingShape)
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier
                .alpha(faint)
                .height(KeyHeight)
                .background(palette.primary, PillShape)
                // A pill is a plain shape: a press shows nothing.
                .clickable(interactionSource = null, indication = null, enabled = live, role = Role.Button) {
                    actions.playAll(tracks, false)
                }
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TintedIcon(R.drawable.up_play, palette.onPrimary, 16.dp)
            Text(
                stringResource(R.string.play),
                Modifier.padding(start = 6.dp),
                color = palette.onPrimary,
                style = AppType.pill,
            )
        }
        // The ring took the place of the old key's ripple, so a press on these two shows nothing either.
        Glyph(
            "shuffle",
            R.string.shuffle,
            Modifier
                .padding(start = 10.dp)
                .alpha(faint)
                .then(ring)
                .clickable(interactionSource = null, indication = null, enabled = live, role = Role.Button) {
                    actions.playAll(tracks, true)
                },
            size = KeyHeight,
            onClick = null,
        )
        if (keepable) {
            Glyph(
                "download",
                R.string.download_all,
                Modifier
                    .padding(start = 10.dp)
                    .then(ring)
                    .clickable(interactionSource = null, indication = null, role = Role.Button) {
                        actions.downloadAll(tracks)
                    },
                size = KeyHeight,
                onClick = null,
            )
        }
        // What is left of the row is the extra control's, at its end: a long label (the sort order's) is cut
        // short with an ellipsis there instead of running off the screen.
        if (extra != null) {
            Box(Modifier.weight(1f).padding(start = 10.dp), contentAlignment = Alignment.CenterEnd) {
                Box(Modifier.height(KeyHeight), propagateMinConstraints = true) { extra() }
            }
        }
    }
}
