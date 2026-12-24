package org.sonora.personal.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.R
import org.sonora.personal.Track
import org.sonora.personal.data.QueueState
import org.sonora.personal.ui.LocalContainer
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.SonoraTheme
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** How many songs of the history, and how many of what comes next, the list shows. */
private const val HistoryLimit = 50
private const val NextLimit = 80

/** A row of the history is drawn faint. */
private const val HistoryAlpha = 0.55f

/** The filled background of the row whose song plays. */
private val RowShape = RoundedCornerShape(6.dp)

private val LabelStyle = AppType.text(11, semibold = true)
private val TitleStyle = AppType.text(14)
private val PlayingTitleStyle = AppType.text(14, semibold = true)

private val NoPadding = PaddingValues(0.dp)

/** What the lazy column may reuse for what. */
private const val LabelType = "queue label"
private const val SongType = "queue song"

/** One row of the list. The key names what the row stands for, so a row that stays is not drawn again. */
private sealed interface QueueEntry {
    val key: String
}

private class QueueLabel(@StringRes val label: Int) : QueueEntry {
    override val key = "label:$label"
}

/** index = the song's place in the queue the row was drawn from. */
private class QueueSong(
    override val key: String,
    val track: Track,
    val index: Int,
    val past: Boolean,
    val current: Boolean,
) : QueueEntry

/** pin = the row of the song played just before the one playing, or -1 when the history has no row.
 *  drawn = what the old list compared to know that the same queue need not be drawn twice. */
private class QueueRows(val entries: List<QueueEntry>, val pin: Int, val drawn: String)

/** The desktop's queue: the history, the song playing, then what comes next. */
private fun queueRows(queue: QueueState, now: Track?, shuffled: Boolean): QueueRows {
    val tracks = queue.tracks
    val nowKey = now?.key()
    val at = if (nowKey == null) -1 else tracks.indexOfFirst { it.key() == nowKey }
    // Before anything was played the songs ahead of the one picked stand as the history, as on the desktop.
    val past = (if (queue.played.isEmpty()) (max(0, at - HistoryLimit) until at).toList() else queue.played)
        .takeLast(HistoryLimit)
    val drawn = tracks.size.toString() + "|" + at + "|" + (nowKey ?: "") + "|" + shuffled + "|" + past.size
    if (tracks.isEmpty()) return QueueRows(emptyList(), -1, drawn)
    val entries = ArrayList<QueueEntry>()
    var pin = -1
    if (past.isNotEmpty()) {
        entries.add(QueueLabel(R.string.queue_history))
        // A song played twice stands twice in the history: the count tells its rows apart.
        val twice = HashMap<String, Int>()
        for (p in past) {
            if (p < 0 || p >= tracks.size) continue
            val key = "past:" + p + ":" + tracks[p].key()
            val n = (twice[key] ?: 0) + 1
            twice[key] = n
            pin = entries.size
            entries.add(QueueSong("$key#$n", tracks[p], p, past = true, current = false))
        }
    }
    if (at >= 0) {
        entries.add(QueueLabel(R.string.now_playing))
        entries.add(QueueSong("now:" + at + ":" + tracks[at].key(), tracks[at], at, past = false, current = true))
    }
    // This label stands also when no song follows.
    entries.add(QueueLabel(if (shuffled) R.string.queue_shuffled else R.string.up_next))
    for (i in at + 1 until min(tracks.size, at + 1 + NextLimit)) {
        entries.add(QueueSong("next:" + i + ":" + tracks[i].key(), tracks[i], i, past = false, current = false))
    }
    return QueueRows(entries, pin, drawn)
}

/** Where the list rests, and how far the listener has moved it since. The list scrolls by itself only through
 *  scrollToItem, which does not pass here, so `moved` is the listener's doing alone: drags and their flings. */
private class Resting : NestedScrollConnection {
    /** False until the list was put where it rests, and again after a song was picked from it. */
    var rested = false
    var moved = 0f
    /** The rows drawn last: a list that shares none with the new one is a fresh list. */
    var keys: Set<String> = emptySet()

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        moved += consumed.y
        return Offset.Zero
    }
}

/** highlight = the colour of the playing row's title (semibold): Unspecified = palette.text (side panel, drawer);
 *  the full screen player passes its accent. History rows are drawn at alpha 0.55. The playing row has the
 *  filled palette.rowActive background except inside the player (palette.night), where it has none. An empty
 *  queue is the line R.string.queue_empty. A tap is PlaybackRepository.playQueued(track, index). */
@Composable
fun QueueList(modifier: Modifier = Modifier, highlight: Color = Color.Unspecified) {
    QueueList(NoPadding, modifier, highlight)
}

/** The same list with room around its rows that scrolls with them, as the three old lists each had their own:
 *  the last row can be brought clear of whatever lies over the list's end. */
@Composable
fun QueueList(contentPadding: PaddingValues, modifier: Modifier = Modifier, highlight: Color = Color.Unspecified) {
    val palette = SonoraTheme.palette
    val playback = LocalContainer.current.playback
    val state by playback.state.collectAsStateWithLifecycle()
    // The queue is the phone's own, also while a computer is followed, so the song it is read around is the
    // phone's.
    val nowKey = state.phoneTrack?.key()
    // The label says how the phone's queue plays (drawQueue read PlaybackService.shuffle), not the followed
    // computer's shuffle.
    val rows = remember(state.queue, nowKey, state.phoneShuffle) { queueRows(state.queue, state.phoneTrack, state.phoneShuffle) }
    val density = LocalDensity.current
    val top = with(density) { contentPadding.calculateTopPadding().roundToPx() }
    val near = with(density) { 6.dp.toPx() }
    val resting = remember { Resting() }
    // It opens where it rests, so the first picture is already the right one.
    val list = remember { LazyListState(max(0, rows.pin), if (rows.pin >= 0) top else 0) }

    // The queue rests with the song before the one playing at its top. It is put there when it opens, and again
    // after a song ends if it was still resting there; once scrolled elsewhere it stays where it was left.
    LaunchedEffect(rows.drawn, highlight) {
        val keys = rows.entries.mapTo(HashSet()) { it.key }
        val fresh = resting.keys.none { it in keys }
        resting.keys = keys
        if (keys.isEmpty()) return@LaunchedEffect
        if (fresh || !resting.rested || abs(resting.moved) < near) {
            // The row's top goes to the very top of the list, over the room kept above the first row.
            if (rows.pin >= 0) list.scrollToItem(rows.pin, top) else list.scrollToItem(0)
            resting.rested = true
            resting.moved = 0f
        }
    }

    if (rows.entries.isEmpty()) {
        Box(modifier.padding(contentPadding)) {
            Text(
                stringResource(R.string.queue_empty),
                Modifier.padding(start = 12.dp, top = 30.dp),
                color = palette.muted,
                style = AppType.body,
            )
        }
        return
    }
    val strong = if (highlight.isSpecified) highlight else palette.text
    // A song picked from the queue is one to be shown: the queue goes to it, wherever it had been scrolled to.
    val pick = remember(playback, resting) {
        { track: Track, index: Int -> if (playback.playQueued(track, index)) resting.rested = false }
    }
    LazyColumn(modifier.nestedScroll(resting), list, contentPadding) {
        items(
            count = rows.entries.size,
            key = { at -> rows.entries[at].key },
            contentType = { at -> if (rows.entries[at] is QueueLabel) LabelType else SongType },
        ) { at ->
            when (val entry = rows.entries[at]) {
                is QueueLabel -> SectionLabel(entry.label)
                is QueueSong -> QueueRow(entry, strong, pick)
            }
        }
    }
}

/** queueLabel: the name of a part of the queue. */
@Composable
private fun SectionLabel(@StringRes label: Int) {
    Text(
        stringResource(label),
        Modifier.fillMaxWidth().padding(start = 8.dp, top = 14.dp, bottom = 6.dp),
        color = SonoraTheme.palette.muted,
        style = LabelStyle,
    )
}

/** queueRow: cover, title and artist. The row says the two as one name. */
@Composable
private fun QueueRow(song: QueueSong, highlight: Color, onPick: (Track, Int) -> Unit) {
    val palette = SonoraTheme.palette
    val track = song.track
    val described = track.title + "，" + track.artist
    // Inside the full screen player the playing row is told by its title alone.
    val filled = song.current && !palette.night
    Row(
        Modifier
            .fillMaxWidth()
            // Nothing in a row lies over anything else, and saying so lets the faintness go on each part as it
            // is drawn, instead of the row being drawn aside and blended in every frame.
            .then(
                if (song.past) {
                    Modifier.graphicsLayer {
                        alpha = HistoryAlpha
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                    }
                } else {
                    Modifier
                },
            )
            .then(if (filled) Modifier.background(palette.rowActive, RowShape) else Modifier)
            // The filled background stood where the ripple was, so that row shows no press.
            .clickable(interactionSource = null, indication = if (filled) null else LocalIndication.current) {
                onPick(track, song.index)
            }
            .semantics { contentDescription = described }
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The row has a name of its own, so its parts are not read out after it.
        TrackArtwork(track, Modifier.clearAndSetSemantics { }.size(38.dp))
        Column(Modifier.weight(1f).padding(start = 12.dp).clearAndSetSemantics { }) {
            Text(
                track.title,
                color = if (song.current) highlight else palette.text,
                style = if (song.current) PlayingTitleStyle else TitleStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                track.artist,
                Modifier.padding(top = 3.dp),
                color = palette.muted,
                style = AppType.small,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
