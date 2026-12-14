package org.sonora.personal.data.library

import java.text.CollationKey
import java.text.Collator
import java.util.Locale
import java.util.regex.Pattern
import org.sonora.personal.Track
import org.sonora.personal.data.Pref
import org.sonora.personal.data.Prefs
import org.sonora.personal.data.SongSort

// The order of a list of songs (the old `songSort`, `sortSongs`, `sortKey` and `LEADING`). The songs page, the
// favorites and an opened album or playlist each keep their own order; how the songs are put in it is the same
// for all three.

/** The order a list is kept in, from what is stored for it. A value nobody knows is the library's own order,
 *  and so is "date added" on an opened album or playlist, whose songs have no such date. */
internal fun storedSort(list: Pref<String>, stored: String): SongSort {
    val order = SongSort.of(stored)
    val dated = order == SongSort.AddedNew || order == SongSort.AddedOld
    return if (dated && list.key == Prefs.DetailSort.key) SongSort.Default else order
}

/** Whether the order needs to know when each song joined the library. */
internal fun SongSort.byDate(): Boolean = this == SongSort.AddedNew || this == SongSort.AddedOld

/** Brackets, marks and emoji in front of a name do not decide where it sorts. */
private val LEADING: Pattern = Pattern.compile("^[\\p{P}\\p{S}\\p{M}\\p{Z}\\s\\p{Cf}]+")

/** The part of a name that says where it sorts. */
internal fun sortKey(value: String): String = LEADING.matcher(value.trim { it <= ' ' }).replaceFirst("")

/** A copy of [tracks] in [order]. [added] says when each song joined the library, by `key()`; a song it does not
 *  name counts as the oldest. Songs that compare the same keep the order they came in. */
internal fun inOrder(tracks: List<Track>, order: SongSort, added: Map<String, Long>): List<Track> {
    // Names are put in the order a reader of Traditional Chinese expects, whatever language the app is shown
    // in. Letter case does not count, accents do.
    val words = Collator.getInstance(Locale.TRADITIONAL_CHINESE)
    words.strength = Collator.SECONDARY
    // A name's place is worked out once for the whole sort: comparing thousands of songs asked for it at every
    // comparison, which held the window up for seconds.
    val places = HashMap<String, CollationKey>()
    val place = { name: String -> places.getOrPut(name) { words.getCollationKey(sortKey(name)) } }
    val byTitle = Comparator<Track> { a, b -> place(a.title).compareTo(place(b.title)) }
    val byAdded = Comparator<Track> { a, b -> (added[a.key()] ?: 0L).compareTo(added[b.key()] ?: 0L) }
    val byArtist = Comparator<Track> { a, b -> place(a.artist).compareTo(place(b.artist)) }
    val byAlbum = Comparator<Track> { a, b -> place(a.album).compareTo(place(b.album)) }
    val byLength = Comparator<Track> { a, b -> a.duration.compareTo(b.duration) }
    val withoutAlbumLast = Comparator<Track> { a, b -> a.album.isBlankAlbum().compareTo(b.album.isBlankAlbum()) }
    val chosen: Comparator<Track> = when (order) {
        SongSort.AddedNew -> byAdded.reversed()
        SongSort.AddedOld -> byAdded
        SongSort.TitleDesc -> byTitle.reversed()
        SongSort.Artist -> byArtist.thenComparing(byTitle)
        // Songs without an album sort after those with one.
        SongSort.Album -> withoutAlbumLast.thenComparing(byAlbum).thenComparing(byTitle)
        SongSort.Duration -> byLength.thenComparing(byTitle)
        SongSort.Title, SongSort.Default -> byTitle
    }
    return tracks.sortedWith(chosen)
}

private fun String.isBlankAlbum(): Boolean = trim { it <= ' ' }.isEmpty()

/** The order worked out last. A page asks for the same songs in the same order again and again while it is
 *  shown; the answer is given again while neither changed. The songs are the library's own objects, so
 *  comparing two lists is a walk over references. */
internal class SortMemo {
    private class Kept(val order: SongSort, val of: List<Track>, val sorted: List<Track>)

    @Volatile
    private var kept: Kept? = null

    /** The sorted list kept for exactly these songs in this order, or null. */
    fun find(order: SongSort, tracks: List<Track>): List<Track>? {
        val last = kept ?: return null
        return if (last.order == order && last.of == tracks) last.sorted else null
    }

    /** Keeps [sorted] as the answer for [tracks] in [order]. The songs asked about are copied, so a caller that
     *  changes its list afterwards is not answered with what the list once held. */
    fun keep(order: SongSort, tracks: List<Track>, sorted: List<Track>) {
        kept = Kept(order, ArrayList(tracks), sorted)
    }
}
