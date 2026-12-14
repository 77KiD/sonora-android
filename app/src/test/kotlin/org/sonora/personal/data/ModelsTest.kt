package org.sonora.personal.data

import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.sonora.personal.Track

/** The pure helpers answer as the old methods of the same name did. */
class ModelsTest {
    private fun song(artist: String, album: String = "") = Track("1", "Title", artist, album, "local", 0)

    @Test fun clockNeverShowsHoursOrNegatives() {
        assertEquals("0:00", clock(0))
        assertEquals("0:00", clock(-5000))
        assertEquals("0:00", clock(999))
        assertEquals("1:01", clock(61_000))
        assertEquals("75:00", clock(75 * 60_000L))
    }

    @Test fun megabytesHaveOneDecimalAndADot() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            assertEquals("1.0", megabytes(1048576))
            assertEquals("1.5", megabytes(1572864))
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test fun firstArtistCutsAtTheFirstCommaAndSpace() {
        assertEquals("A", firstArtist(song("A, B, C")))
        assertEquals("A", firstArtist(song("  A, B ")))
        assertEquals("A,B", firstArtist(song("A,B")))
        assertEquals(", B", firstArtist(song(", B")))
        assertEquals("", firstArtist(song("  ")))
    }

    @Test fun albumKeyIsTheTrimmedAlbumAndTheFirstArtist() {
        assertEquals("Album\u0000A", albumKey(song("A, B", " Album ")))
        assertEquals("\u0000", albumKey(song("", "")))
    }

    /** A pin made by the old build holds a key trimmed as Java trims: a no-break space stays. */
    @Test fun keysAreTrimmedAsJavaTrims() {
        assertEquals(" Album\u0000 A", albumKey(song(" A", " Album")))
    }

    @Test fun scrobbleNamesFollowTheServices() {
        assertEquals(SCROBBLE_SERVICES.size, SCROBBLE_NAMES.size)
        assertEquals("Maloja", scrobbleName("maloja"))
        assertEquals("teal.fm", scrobbleName("tealfm"))
        assertEquals("Last.fm", scrobbleName("nobody"))
    }

    @Test fun listsThatShareAnIndexAreOfOneLength() {
        assertEquals(LYRIC_SERVICES.size, LYRIC_SERVICE_NAMES.size)
        assertEquals(LANGUAGE_TAGS.size, LANGUAGE_NAMES.size)
        assertEquals(null, LANGUAGE_NAMES[0])
    }

    @Test fun sortOrdersAreStoredAsBefore() {
        assertEquals(
            listOf("default", "added_new", "added_old", "title", "title_desc", "artist", "album", "duration"),
            SongSort.entries.map { it.stored },
        )
        assertEquals(SongSort.TitleDesc, SongSort.of("title_desc"))
        assertEquals(SongSort.Default, SongSort.of("newest"))
    }

    @Test fun anUnknownPlayerModeIsTheQueue() {
        assertEquals(listOf("cover", "lyrics", "queue"), PlayerMode.entries.map { it.stored })
        assertEquals(PlayerMode.Cover, PlayerMode.of("cover"))
        assertEquals(PlayerMode.Queue, PlayerMode.of(""))
    }

    @Test fun theTimeRunsOnOnlyWhilePlayingAndStopsAtTheEnd() {
        assertEquals(100L, PlaybackProgress(100, 1000, at = 1000, running = false).now(clock = 1500))
        assertEquals(600L, PlaybackProgress(100, 1000, at = 1000, running = true).now(clock = 1500))
        assertEquals(1000L, PlaybackProgress(100, 1000, at = 1000, running = true).now(clock = 9000))
        assertEquals(8100L, PlaybackProgress(100, 0, at = 1000, running = true).now(clock = 9000))
    }

    @Test fun everyKeyIsNamedOnce() {
        val prefs = Prefs::class.java.declaredFields.filter { it.type == Pref::class.java }
            .map { it.isAccessible = true; it.get(Prefs) as Pref<*> }
        assertEquals(38, prefs.size)
        assertEquals(prefs.size, prefs.map { it.key }.toSet().size)
    }

    private class Stored(private val values: Map<String, Any>) : SettingsRepository {
        @Suppress("UNCHECKED_CAST")
        override fun <T : Any> get(pref: Pref<T>): T = values[pref.key] as T? ?: pref.default
        override fun <T : Any> set(pref: Pref<T>, value: T) = Unit
        override fun <T : Any> flow(pref: Pref<T>): StateFlow<T> = MutableStateFlow(get(pref))
        override fun has(pref: Pref<*>): Boolean = pref.key in values
    }

    @Test fun traditionalLyricsFollowTheLocaleUntilChosen() {
        val nothing = Stored(emptyMap())
        assertTrue(nothing.traditionalLyrics(Locale.forLanguageTag("zh-TW")))
        assertTrue(nothing.traditionalLyrics(Locale.forLanguageTag("zh-Hant")))
        assertTrue(nothing.traditionalLyrics(Locale.forLanguageTag("zh-HK")))
        assertFalse(nothing.traditionalLyrics(Locale.forLanguageTag("zh-CN")))
        assertFalse(nothing.traditionalLyrics(Locale.forLanguageTag("en-TW")))
        assertFalse(Stored(mapOf("traditional_lyrics" to false)).traditionalLyrics(Locale.forLanguageTag("zh-TW")))
        assertTrue(Stored(mapOf("traditional_lyrics" to true)).traditionalLyrics(Locale.ENGLISH))
    }

    @Test fun lyricScaleStaysWithinItsBounds() {
        assertEquals(100, Stored(emptyMap()).lyricScale())
        assertEquals(150, Stored(mapOf("lyric_scale" to 400)).lyricScale())
        assertEquals(70, Stored(mapOf("lyric_scale" to 10)).lyricScale())
    }
}
