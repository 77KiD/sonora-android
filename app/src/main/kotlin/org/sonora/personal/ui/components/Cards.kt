package org.sonora.personal.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.R
import org.sonora.personal.Track
import org.sonora.personal.data.FeedItem
import org.sonora.personal.data.FeedSection
import org.sonora.personal.data.Pin
import org.sonora.personal.data.Playlist
import org.sonora.personal.data.Sources
import org.sonora.personal.state.Overlay
import org.sonora.personal.ui.LocalActions
import org.sonora.personal.ui.LocalContainer
import org.sonora.personal.ui.LocalNavigator
import org.sonora.personal.ui.WindowLayout
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.Dimens
import org.sonora.personal.ui.theme.SonoraTheme
import org.sonora.personal.ui.theme.brandColor
import org.sonora.personal.ui.theme.brandMark
import org.sonora.personal.ui.theme.sourceLabel
import kotlin.math.max
import kotlin.math.roundToInt

/** The picture of a cover card. */
@Immutable
sealed interface Art {
    data class OfTrack(val track: Track, val placeholder: String = "music") : Art
    data class OfUrl(val address: String, val placeholder: String = "queue") : Art     // empty address = placeholder only
    data class None(val placeholder: String) : Art
}

/** The corners of a card's picture; an artist's is a circle. */
private val CoverShape = RoundedCornerShape(8.dp)

private val CardTitle = AppType.text(13, semibold = true)
private val CardLine = AppType.text(11)

/** Where a card is, read at the moment of a long press: a card that only scrolls by writes no state. */
private class Place {
    var at: LayoutCoordinates? = null

    /** The card's box in the window's coordinates, which are the ones a menu's anchor is given in. */
    fun bounds(): IntRect? {
        val card = at?.takeIf { it.isAttached } ?: return null
        val corner = card.positionInWindow()
        return IntRect(IntOffset(corner.x.roundToInt(), corner.y.roundToInt()), card.size)
    }
}

/** card(art, title, sub, round, action): square or round picture, title, muted line. onLongClick gets the card's
 *  bounds. The card is as wide as it is given room: a strip and a grid cell both give it its width. */
@Composable
fun CoverCard(
    art: Art,
    title: String,
    sub: String,
    modifier: Modifier = Modifier,
    round: Boolean = false,
    onLongClick: ((IntRect) -> Unit)? = null,
    onClick: () -> Unit,
) {
    val palette = SonoraTheme.palette
    val place = remember { Place() }
    val press = if (onLongClick != null) {
        Modifier
            .onGloballyPositioned { place.at = it }
            .combinedClickable(onLongClick = { place.bounds()?.let(onLongClick) }, onClick = onClick)
    } else {
        Modifier.clickable(onClick = onClick)
    }
    val side = if (round) TextAlign.Center else TextAlign.Start
    Column(
        modifier
            .then(press)
            // The old card said its title and nothing else: the picture and the two lines were not read out.
            .clearAndSetSemantics { contentDescription = title }
            .padding(bottom = 10.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(if (round) CircleShape else CoverShape)
                .background(palette.mutedBackground),
        ) {
            // The picture has no corners of its own here: the frame cuts it.
            when (art) {
                is Art.OfTrack -> TrackArtwork(art.track, Modifier.fillMaxSize(), art.placeholder, corner = 0.dp)
                is Art.OfUrl -> UrlArtwork(art.address, Modifier.fillMaxSize(), art.placeholder, corner = 0.dp)
                is Art.None -> ArtPlaceholder(art.placeholder, Modifier.fillMaxSize(), corner = 0.dp)
            }
        }
        Text(
            title,
            Modifier.fillMaxWidth().padding(top = 7.dp),
            color = palette.text,
            style = CardTitle,
            textAlign = side,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            sub,
            Modifier.fillMaxWidth().padding(top = 2.dp),
            color = palette.muted,
            style = CardLine,
            textAlign = side,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Gives every item of a strip the width of a card, so that a card needs no width of its own. */
private class StripScope(private val row: LazyListScope) : LazyListScope {
    override fun item(key: Any?, contentType: Any?, content: @Composable LazyItemScope.() -> Unit) {
        row.item(key, contentType) {
            Box(Modifier.width(Dimens.CardWidth), propagateMinConstraints = true) { content() }
        }
    }

    override fun items(
        count: Int,
        key: ((index: Int) -> Any)?,
        contentType: (index: Int) -> Any?,
        itemContent: @Composable LazyItemScope.(index: Int) -> Unit,
    ) {
        row.items(count, key, contentType) { at ->
            Box(Modifier.width(Dimens.CardWidth), propagateMinConstraints = true) { itemContent(at) }
        }
    }

    override fun stickyHeader(key: Any?, contentType: Any?, content: @Composable LazyItemScope.(Int) -> Unit) {
        row.stickyHeader(key, contentType, content)
    }
}

/** strip(): a horizontally scrolling row; its cards are Dimens.CardWidth wide, Dimens.CardGap apart. The strip
 *  itself gives each item that width. The room after the last card is the old card's own right margin. */
@Composable
fun CardStrip(modifier: Modifier = Modifier, content: LazyListScope.() -> Unit) {
    LazyRow(
        modifier.fillMaxWidth(),
        contentPadding = PaddingValues(end = Dimens.CardGap),
        horizontalArrangement = Arrangement.spacedBy(Dimens.CardGap),
    ) {
        StripScope(this).content()
    }
}

/** columns(upright, cardWidth): fixed upright, as many as fit sideways. The page keeps 16dp clear on each side. */
fun columnsFor(layout: WindowLayout, upright: Int, cardWidth: Dp): Int =
    if (!layout.landscape) upright else max(upright, ((layout.pageWidth - 32.dp) / cardWidth).toInt())

/** grid(...): rows of `columns` equal-width cells as items of the page's lazy column. A row is keyed by the key
 *  of its first cell. A cell is exactly as wide as its share of the row and, with [rowHeight], that high; the
 *  cells a last row lacks stay empty. */
fun LazyListScope.gridItems(
    count: Int,
    columns: Int,
    key: (Int) -> Any,
    rowHeight: Dp? = null,
    item: @Composable (Int) -> Unit,
) {
    if (count <= 0) return
    val across = max(1, columns)
    val height = if (rowHeight != null) Modifier.height(rowHeight) else Modifier
    items(
        count = (count + across - 1) / across,
        key = { row -> key(row * across) },
        contentType = { GridRow },
    ) { row ->
        Row(
            Modifier.fillMaxWidth().padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            for (cell in 0 until across) {
                val index = row * across + cell
                Box(Modifier.weight(1f).then(height), propagateMinConstraints = true) {
                    if (index < count) item(index)
                }
            }
        }
    }
}

/** What the rows of every grid have in common, so that the list reuses one for another. */
private const val GridRow = "grid row"

/** playlistCard(card), main-2 §1.2: UrlArtwork (placeholder "queue"), the title, "owner · source label" (the
 *  label alone without an owner); a tap is LocalActions.openPlaylist, a long press Overlay.PinMenu(Pin.playlist(card),
 *  the card's bounds). Used by the Playlists page (grid) and by the home page's "Your playlists" strip. */
@Composable
fun PlaylistCard(playlist: Playlist, modifier: Modifier = Modifier) {
    val actions = LocalActions.current
    val navigator = LocalNavigator.current
    val label = stringResource(sourceLabel(playlist.source))
    CoverCard(
        Art.OfUrl(playlist.artwork),
        playlist.title,
        if (playlist.owner.isEmpty()) label else playlist.owner + " · " + label,
        modifier,
        onLongClick = { bounds -> navigator.show(Overlay.PinMenu(Pin.playlist(playlist), bounds)) },
        onClick = { actions.openPlaylist(playlist) },
    )
}

/** shelf(section, provider), with shortcuts(items) for an untitled section when provider == null. provider ==
 *  null is a single service's page or a genre page; "spotify" or "youtube" is the mixed home page, whose
 *  headings carry the service's mark. A section without items draws nothing. */
@Composable
fun FeedShelf(section: FeedSection, provider: String? = null) {
    if (section.items.isEmpty()) return
    // Spotify opens its page with the things played lately, as a grid of small tiles with no heading.
    if (section.title.isEmpty()) {
        if (provider == null) Shortcuts(section.items)
        return
    }
    val songs = remember(section) { section.songs }
    Column(Modifier.fillMaxWidth()) {
        if (provider == null) SectionTitle(section.title) else MarkedTitle(section.title, provider)
        CardStrip {
            items(section.items.size) { at -> FeedCard(section.items[at], songs) }
        }
    }
}

/** The heading of a shelf on the mixed home page: the mark of the service it comes from, then its title. */
@Composable
private fun MarkedTitle(title: String, provider: String) {
    val palette = SonoraTheme.palette
    // Only these two services have shelves on the mixed page; anything that is not Spotify reads as YouTube.
    val source = if (provider == Sources.SPOTIFY) Sources.SPOTIFY else Sources.YOUTUBE
    Row(
        Modifier.fillMaxWidth().padding(start = 2.dp, top = 22.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TintedIcon(brandMark(source), brandColor(source, palette.text), 17.dp,
            description = stringResource(sourceLabel(source)))
        Text(
            title,
            Modifier.weight(1f).padding(start = 9.dp),
            color = palette.text,
            style = AppType.sectionTitle,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** homeCard(item, songs): a playlist or an album opens, a song plays with its station after it; the shelf's
 *  other songs are what plays if no station comes. */
@Composable
fun FeedCard(item: FeedItem, songs: List<Track>, modifier: Modifier = Modifier) {
    val actions = LocalActions.current
    when (item) {
        is FeedItem.Song -> {
            val track = item.track
            CoverCard(Art.OfTrack(track), track.title, track.artist, modifier) { actions.radio(track, songs) }
        }
        is FeedItem.Collection -> {
            val playlist = item.playlist
            val sub = feedCardLine(item, stringResource(R.string.album_label), stringResource(R.string.playlist_label))
            CoverCard(Art.OfUrl(playlist.artwork), playlist.title, sub, modifier) { actions.openPlaylist(playlist) }
        }
    }
}

/** homeCard's sub line: the owner, after "Album · " for a card its shelf calls an album; with no owner, only
 *  what the card is. */
internal fun feedCardLine(item: FeedItem.Collection, album: String, playlist: String): String {
    val owner = item.playlist.owner
    return when {
        owner.isEmpty() -> if (item.albumLabel) album else playlist
        item.albumLabel -> "$album · $owner"
        else -> owner
    }
}

private val TileShape = RoundedCornerShape(6.dp)
private val TileName = AppType.text(12, semibold = true)

/** shortcuts(items): two tiles to a row, each a small picture beside a name; eight tiles at most. */
@Composable
private fun Shortcuts(items: List<FeedItem>) {
    val tiles = remember(items) { items.take(8) }
    Column(Modifier.fillMaxWidth().padding(top = 14.dp)) {
        for (first in tiles.indices step 2) {
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ShortcutTile(tiles[first], Modifier.weight(1f))
                // A last tile alone keeps to its half of the row.
                if (first + 1 < tiles.size) ShortcutTile(tiles[first + 1], Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun ShortcutTile(item: FeedItem, modifier: Modifier = Modifier) {
    val palette = SonoraTheme.palette
    val actions = LocalActions.current
    val name = when (item) {
        is FeedItem.Song -> item.track.title
        is FeedItem.Collection -> item.playlist.title
    }
    Row(
        modifier
            .height(52.dp)
            .clip(TileShape)
            .background(palette.card)
            .clickable {
                when (item) {
                    is FeedItem.Song -> actions.radio(item.track, listOf(item.track))
                    is FeedItem.Collection -> actions.openPlaylist(item.playlist)
                }
            }
            .clearAndSetSemantics { contentDescription = name },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when (item) {
            is FeedItem.Song -> TrackArtwork(item.track, Modifier.size(52.dp))
            is FeedItem.Collection -> UrlArtwork(item.playlist.artwork, Modifier.size(52.dp), corner = 8.dp)
        }
        Text(
            name,
            Modifier.weight(1f).padding(start = 9.dp, end = 8.dp),
            color = palette.text,
            style = TileName,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The services of the settings row, in the order their marks stand in. */
private val MarkedServices = listOf(
    Sources.YOUTUBE, Sources.SPOTIFY, Sources.APPLEMUSIC, Sources.TIDAL, Sources.DEEZER, Sources.JELLYFIN,
    Sources.PLEX, Sources.SUBSONIC, Sources.LOCAL,
)

/** serviceMarks(): the nine marks and the chevron of the settings row. A service that is signed in shows its
 *  own colour, any other is faded; the phone's own music is always on. Nothing here can be pressed. */
@Composable
fun ServiceMarks(modifier: Modifier = Modifier) {
    val palette = SonoraTheme.palette
    val services by LocalContainer.current.accounts.services.collectAsStateWithLifecycle()
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        for (kind in MarkedServices) {
            val on = kind == Sources.LOCAL || services[kind]?.signedIn == true
            // The old mark was a 16dp drawing in a 17dp image view, which stretched it to its own size.
            TintedIcon(
                brandMark(kind),
                if (on) brandColor(kind, palette.text) else palette.muted,
                17.dp,
                Modifier.padding(start = 7.dp).alpha(if (on) 1f else 0.45f),
            )
        }
        TintedIcon(R.drawable.up_forward, palette.muted, 14.dp, Modifier.padding(start = 8.dp))
    }
}
