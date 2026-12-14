package org.sonora.personal.data.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.sonora.personal.Track
import org.sonora.personal.data.Prefs
import org.sonora.personal.data.SongSort

/** The order of a list of songs: what decides it and what does not. */
class SongSortingTest {
    private fun song(title: String, artist: String = "", album: String = "", duration: Long = 0, id: String = title) =
        Track(id, title, artist, album, "local", duration)

    private fun titles(tracks: List<Track>) = tracks.map { it.title }

    @Test fun whatStandsInFrontOfANameDoesNotDecideWhereItSorts() {
        assertEquals("Hello", sortKey("  (Hello"))
        assertEquals("Hello (live)", sortKey("「『Hello (live)"))
        assertEquals("abc", sortKey("🎵 abc"))
        assertEquals("", sortKey("  ...  "))
        assertEquals("1 (one)", sortKey("1 (one)"))
    }

    @Test fun titlesSortWithoutRegardToCaseOrLeadingMarks() {
        val songs = listOf(song("banana"), song("(Cherry)"), song("Apple"), song("apple", id = "second"))
        assertEquals(listOf("Apple", "apple", "banana", "(Cherry)"), titles(inOrder(songs, SongSort.Title, emptyMap())))
        // Songs that compare the same keep their order, also when the order is turned round.
        assertEquals(listOf("(Cherry)", "banana", "Apple", "apple"), titles(inOrder(songs, SongSort.TitleDesc, emptyMap())))
    }

    @Test fun artistAlbumAndLengthFallBackOnTheTitle() {
        val songs = listOf(
            song("d", artist = "Zed", album = "", duration = 5),
            song("c", artist = "abba", album = "Two", duration = 9),
            song("b", artist = "Abba", album = " ", duration = 9),
            song("a", artist = "Zed", album = "One", duration = 1),
        )
        assertEquals(listOf("b", "c", "a", "d"), titles(inOrder(songs, SongSort.Artist, emptyMap())))
        // Songs without an album sort after those with one.
        assertEquals(listOf("a", "c", "b", "d"), titles(inOrder(songs, SongSort.Album, emptyMap())))
        assertEquals(listOf("a", "d", "b", "c"), titles(inOrder(songs, SongSort.Duration, emptyMap())))
    }

    @Test fun aSongWithNoDateCountsAsTheOldest() {
        val songs = listOf(song("a"), song("b"), song("c"))
        val added = mapOf("local:a" to 20L, "local:c" to 30L)
        assertEquals(listOf("c", "a", "b"), titles(inOrder(songs, SongSort.AddedNew, added)))
        assertEquals(listOf("b", "a", "c"), titles(inOrder(songs, SongSort.AddedOld, added)))
    }

    @Test fun anOpenedAlbumIsNeverSortedByDateAndAnUnknownOrderIsTheLibrarysOwn() {
        assertEquals(SongSort.AddedNew, storedSort(Prefs.SongSort, "added_new"))
        assertEquals(SongSort.AddedOld, storedSort(Prefs.FavoriteSort, "added_old"))
        assertEquals(SongSort.Default, storedSort(Prefs.DetailSort, "added_new"))
        assertEquals(SongSort.Default, storedSort(Prefs.DetailSort, "added_old"))
        assertEquals(SongSort.Album, storedSort(Prefs.DetailSort, "album"))
        assertEquals(SongSort.Default, storedSort(Prefs.SongSort, "loudest"))
    }

    @Test fun theOrderWorkedOutLastIsGivenAgainForTheSameSongs() {
        val memo = SortMemo()
        val songs = listOf(song("b"), song("a"))
        assertNull(memo.find(SongSort.Title, songs))
        val sorted = inOrder(songs, SongSort.Title, emptyMap())
        memo.keep(SongSort.Title, songs, sorted)
        assertSame(sorted, memo.find(SongSort.Title, ArrayList(songs)))
        assertNull(memo.find(SongSort.TitleDesc, songs))
        assertNull(memo.find(SongSort.Title, songs.reversed()))
        // Another song of the same name is another song.
        assertNull(memo.find(SongSort.Title, listOf(song("b"), song("a"))))
    }
}
