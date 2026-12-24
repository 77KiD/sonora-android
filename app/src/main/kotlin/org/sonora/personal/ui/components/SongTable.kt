package org.sonora.personal.ui.components

import android.net.Uri
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.sonora.personal.R
import org.sonora.personal.Track
import org.sonora.personal.data.Sources
import org.sonora.personal.data.clock
import org.sonora.personal.ui.LocalActions
import org.sonora.personal.ui.LocalContainer
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.SonoraTheme
import org.sonora.personal.ui.theme.sourceLabel

/** The filled background of the row whose song plays. */
private val RowShape = RoundedCornerShape(6.dp)

private val CountStyle = AppType.text(11)
private val TitleStyle = AppType.text(14)
private val PlayingTitleStyle = AppType.text(14, semibold = true)

/** What the lazy column may reuse for what. */
private const val HeadType = "song table head"
private const val RowType = "song table row"

/** The key of the song that plays, for songTable. It changes only when another song takes over, so a page that
 *  reads it is not drawn again for a pause or a new queue. */
@Composable
fun playingKey(): String? {
    val playback = LocalContainer.current.playback
    val keys = remember(playback) { playback.state.map { it.track?.key() }.distinctUntilChanged() }
    val first = remember(playback) { playback.state.value.track?.key() }
    val key by keys.collectAsStateWithLifecycle(first)
    return key
}

/** The song table as items of the page's lazy column. Rows are keyed keyPrefix + index + track.key(). A tap is
 *  onPlay(index); a long press is onMenu(track) (the caller shows Overlay.TrackMenu(track, playlist, tracks)).
 *  Drawn here, per main-1 §1.10: the count line, the number, cover, title, the second line with its marks
 *  ("↓ " downloaded, "⋯ " waiting: DownloadsRepository; "AI · ": CatalogRepository.aiMarks; a station shows its
 *  host), the duration, the playing look, and the heart of each row, which calls LocalActions.toggleFavorite
 *  and follows LibraryRepository (favoriteKeys).
 *
 *  countLine = true draws what stood over every old table: how many songs there are, and a line under it. The
 *  table is one item for that head, which is there (and empty) also without the count line, and then one item
 *  for each song. Two tables on one page need different prefixes. */
fun LazyListScope.songTable(
    tracks: List<Track>,
    playingKey: String?,
    keyPrefix: String = "song",
    countLine: Boolean = false,
    onPlay: (Int) -> Unit,
    onMenu: (Track) -> Unit,
) {
    // The head is an item also when it draws nothing: it is where the table asks for Deezer's marks.
    item(key = "$keyPrefix:head", contentType = HeadType) { TableHead(tracks, countLine) }
    items(
        count = tracks.size,
        key = { index -> keyPrefix + ":" + index + ":" + tracks[index].key() },
        contentType = { RowType },
    ) { index ->
        val track = tracks[index]
        SongRow(
            track = track,
            number = index + 1,
            playing = playingKey != null && track.key() == playingKey,
            onClick = { onPlay(index) },
            onLongClick = { onMenu(track) },
        )
    }
}

/** The count line and the line under it, and markAi(tracks): Deezer's own mark for music made by AI is asked
 *  once for the Deezer songs of a list. */
@Composable
private fun TableHead(tracks: List<Track>, countLine: Boolean) {
    val catalog = LocalContainer.current.catalog
    val deezer = remember(tracks) { tracks.any { it.source == Sources.DEEZER } }
    if (deezer) {
        // The catalogue takes a few hundred songs at a time. An answer that marked something is followed by
        // the next question, as the redraw after an answer was; an answer that marked nothing ends the asking.
        val marks by catalog.aiMarks.collectAsStateWithLifecycle()
        LaunchedEffect(catalog, tracks, marks) { catalog.askAiMarks(tracks) }
    }
    if (!countLine) return
    val palette = SonoraTheme.palette
    Column(Modifier.fillMaxWidth()) {
        Text(
            stringResource(R.string.song_count, tracks.size),
            Modifier.padding(start = 4.dp, top = 6.dp, bottom = 6.dp),
            color = palette.muted,
            style = CountStyle,
        )
        Rule(color = palette.rowBorder)
    }
}

/** tableRow + markRow: one row of the table. The row says the song's title and artist as one name; its heart
 *  is a key of its own. The row whose song plays has a filled background, a strong number and a semibold
 *  title, and no ripple, as the old background left it none. */
@Composable
fun SongRow(
    track: Track,
    number: Int,
    playing: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val palette = SonoraTheme.palette
    val described = track.title + "，" + track.artist
    Row(
        modifier
            .fillMaxWidth()
            .then(if (playing) Modifier.background(palette.rowActive, RowShape) else Modifier)
            .combinedClickable(
                interactionSource = null,
                indication = if (playing) null else LocalIndication.current,
                onLongClick = onLongClick,
                onClick = onClick,
            )
            .semantics { contentDescription = described }
            .padding(start = 2.dp, top = 7.dp, end = 4.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The row has a name of its own, so its parts are not read out one by one after it.
        Text(
            number.toString(),
            Modifier.width(30.dp).clearAndSetSemantics { },
            color = if (playing) palette.text else palette.muted,
            style = AppType.small,
            textAlign = TextAlign.Center,
        )
        TrackArtwork(track, Modifier.clearAndSetSemantics { }.size(42.dp))
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 8.dp).clearAndSetSemantics { }) {
            Text(
                track.title,
                color = palette.text,
                style = if (playing) PlayingTitleStyle else TitleStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            SecondLine(track)
        }
        RowHeart(track)
        Text(
            if (track.duration > 0) clock(track.duration) else "",
            Modifier.width(46.dp).clearAndSetSemantics { },
            color = palette.muted,
            style = AppType.small,
            textAlign = TextAlign.End,
            maxLines = 1,
        )
    }
}

/** The line under the title: the marks, who made the song, and where it comes from. It reads the downloads
 *  and Deezer's marks itself, so that a download that ends redraws this line and nothing around it. */
@Composable
private fun SecondLine(track: Track) {
    val container = LocalContainer.current
    val downloads = container.downloads
    val kept by downloads.state.collectAsStateWithLifecycle()
    val mark = remember(track, kept) {
        when {
            downloads.has(track) -> "↓ "
            downloads.waiting(track) -> "⋯ "
            else -> ""
        }
    }
    val ai = if (track.source == Sources.DEEZER) {
        val marks by container.catalog.aiMarks.collectAsStateWithLifecycle()
        track.id in marks
    } else {
        false
    }
    val who = when {
        // A station has no artist: its row shows where the stream comes from. An address without a host
        // reads "null", as it always did.
        track.source == Sources.RADIO -> remember(track.id) { Uri.parse(track.id).host.toString() }
        track.artist.trim { it <= ' ' }.isEmpty() -> stringResource(R.string.unknown_artist)
        else -> track.artist
    }
    Text(
        mark + (if (ai) "AI · " else "") + who + " · " + stringResource(sourceLabel(track.source)),
        Modifier.padding(top = 3.dp),
        color = SonoraTheme.palette.muted,
        style = AppType.small,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** Every row has its heart in the same place: a tap keeps the song or lets it go. It follows the library, so
 *  it also turns when the song is kept or let go somewhere else. */
@Composable
private fun RowHeart(track: Track) {
    val palette = SonoraTheme.palette
    val actions = LocalActions.current
    val repository = LocalContainer.current.library
    val library by repository.all.collectAsStateWithLifecycle()
    // The heart is drawn again after its own tap, as the old drawHeart was, also before the library was read
    // and its key set can follow the change.
    var taps by remember(track) { mutableIntStateOf(0) }
    // Before the favorites are read the store itself answers, as library.favorite(track) did for the old row.
    val kept = remember(track, library, taps) { repository.isFavorite(track) }
    val label = stringResource(if (kept) R.string.unfavorite else R.string.favorite)
    Box(
        Modifier
            .size(38.dp)
            .clickable(role = Role.Button) {
                actions.toggleFavorite(track)
                taps++
            }
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        TintedIcon(
            if (kept) R.drawable.up_heart_filled else R.drawable.up_heart,
            if (kept) palette.text else palette.muted,
            16.dp,
        )
    }
}
