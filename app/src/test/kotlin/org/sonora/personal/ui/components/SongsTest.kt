package org.sonora.personal.ui.components

import android.widget.ImageView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertTopPositionInRootIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.dp
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.sonora.personal.Track
import org.sonora.personal.data.AccountsRepository
import org.sonora.personal.data.ArtworkLoader
import org.sonora.personal.data.CatalogRepository
import org.sonora.personal.data.Container
import org.sonora.personal.data.DownloadsRepository
import org.sonora.personal.data.DownloadsState
import org.sonora.personal.data.LibraryRepository
import org.sonora.personal.data.LibraryState
import org.sonora.personal.data.PlaybackRepository
import org.sonora.personal.data.PlaybackState
import org.sonora.personal.data.Pref
import org.sonora.personal.data.Prefs
import org.sonora.personal.data.QueueState
import org.sonora.personal.data.ServiceState
import org.sonora.personal.data.SettingsRepository
import org.sonora.personal.state.AppActions
import org.sonora.personal.ui.LocalActions
import org.sonora.personal.ui.LocalContainer
import org.sonora.personal.ui.LocalWindowLayout
import org.sonora.personal.ui.WindowLayout
import org.sonora.personal.ui.theme.SonoraTheme
import org.sonora.personal.ui.theme.paletteOf

/** The song table, the sort control, the collection header and the queue list, composed as a page composes them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h640dp-mdpi")
class SongsTest {
    @get:Rule val compose = createComposeRule()

    /** What the composables under test asked of the actions and the repositories, in order. */
    private val asked = ArrayList<List<Any?>>()

    /** An object that answers the calls of [T] with [answer] and knows itself, as Compose compares what it is given. */
    private inline fun <reified T : Any> standIn(name: String, crossinline answer: (String, List<Any?>) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { self, method, given ->
            when (method.name) {
                "equals" -> self === given[0]
                "hashCode" -> System.identityHashCode(self)
                "toString" -> name
                else -> answer(method.name, given?.toList() ?: emptyList())
            }
        } as T

    /** Pictures are the engine's work: here a view is bound to nothing. */
    private val pictures = object : ArtworkLoader {
        override fun bind(view: ImageView, track: Track) {}
        override fun bind(view: ImageView, address: String) {}
        override fun clear(view: ImageView) {}
        override suspend fun bitmap(track: Track) = null
        override fun trim() {}
    }

    private val playing = MutableStateFlow(PlaybackState())
    private val playback = standIn<PlaybackRepository>("playback") { call, given ->
        when (call) {
            "getState" -> playing
            "playQueued" -> { asked += listOf(call) + given; true }
            else -> error("not in this test: $call")
        }
    }

    private val library = MutableStateFlow(LibraryState())
    private val songs = standIn<LibraryRepository>("library") { call, given ->
        when (call) {
            "getAll" -> library
            // As the repository answers once the library was read: from its key set.
            "isFavorite" -> (given[0] as Track).key() in library.value.favoriteKeys
            else -> error("not in this test: $call")
        }
    }

    private val keptKeys = HashSet<String>()
    private val waitingKeys = HashSet<String>()
    private val downloadState = MutableStateFlow(DownloadsState())
    private val downloads = object : DownloadsRepository {
        override val state: StateFlow<DownloadsState> = downloadState
        override fun can(track: Track) = track.source == "youtube"
        override fun has(track: Track) = track.key() in keptKeys
        override fun waiting(track: Track) = track.key() in waitingKeys
        override fun metered() = false
        override fun want(tracks: List<Track>) {}
        override fun remove(track: Track) {}
        override suspend fun clear() {}
        override fun size(bytes: Long) = ""
    }

    private val aiMarks = MutableStateFlow(emptySet<String>())
    private val catalog = standIn<CatalogRepository>("catalog") { call, given ->
        when (call) {
            "getAiMarks" -> aiMarks
            "askAiMarks" -> { asked += listOf(call) + given; null }
            else -> error("not in this test: $call")
        }
    }

    private val stored = HashMap<String, MutableStateFlow<Any>>()
    private val settings = object : SettingsRepository {
        @Suppress("UNCHECKED_CAST")
        private fun <T : Any> held(pref: Pref<T>) =
            stored.getOrPut(pref.key) { MutableStateFlow(pref.default) } as MutableStateFlow<T>
        override fun <T : Any> get(pref: Pref<T>): T = held(pref).value
        override fun <T : Any> set(pref: Pref<T>, value: T) { held(pref).value = value }
        override fun <T : Any> flow(pref: Pref<T>): StateFlow<T> = held(pref)
        override fun has(pref: Pref<*>) = pref.key in stored
    }

    private val services = MutableStateFlow(emptyMap<String, ServiceState>())
    private val accounts = standIn<AccountsRepository>("accounts") { call, _ ->
        if (call == "getServices") services else error("not in this test: $call")
    }

    private val container = standIn<Container>("container") { call, _ ->
        when (call) {
            "getArtwork" -> pictures
            "getPlayback" -> playback
            "getLibrary" -> songs
            "getDownloads" -> downloads
            "getCatalog" -> catalog
            "getSettings" -> settings
            "getAccounts" -> accounts
            else -> error("not in this test: $call")
        }
    }
    private val actions = standIn<AppActions>("actions") { call, given -> asked += listOf(call) + given; null }

    private fun song(n: Int, source: String = "youtube", artist: String = "Artist $n", duration: Long = 0L) =
        Track("s$n", "Song $n", artist, "", source, duration)

    private fun show(landscape: Boolean = false, content: @Composable () -> Unit) {
        compose.setContent {
            CompositionLocalProvider(
                LocalContainer provides container,
                LocalActions provides actions,
                LocalWindowLayout provides WindowLayout(landscape, 360.dp),
            ) {
                SonoraTheme(paletteOf(emptyMap(), light = true), content)
            }
        }
    }

    @Test fun aRowShowsItsMarksItsMakerAndWhereItComesFrom() {
        val kept = song(1)
        val waiting = song(2)
        val nameless = song(3, source = "local", artist = "  ")
        val station = Track("https://radio.example.org/live", "A station", "", "", "radio", 0L)
        val machine = Track("d1", "Made up", "A model", "", "deezer", 0L)
        keptKeys += kept.key()
        waitingKeys += waiting.key()
        aiMarks.value = setOf("d1")
        val tracks = listOf(kept, waiting, nameless, station, machine)
        show {
            LazyColumn {
                songTable(tracks, playingKey = null, countLine = true, onPlay = {}, onMenu = {})
            }
        }
        compose.onNodeWithText("5 songs").assertExists()
        // The parts of a row are not read out one by one, so they are looked for among the unmerged nodes.
        compose.onNodeWithText("↓ Artist 1 · YouTube Music", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("⋯ Artist 2 · YouTube Music", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Unknown artist · Local music", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("radio.example.org · Internet radio", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("AI · A model · Deezer", useUnmergedTree = true).assertExists()
        compose.runOnIdle { assertEquals(listOf<Any?>("askAiMarks", tracks), asked[0]) }
    }

    @Test fun aRowPlaysOpensItsMenuAndItsHeartFollowsTheLibrary() {
        val tracks = listOf(song(1), song(2))
        val played = ArrayList<Int>()
        val menus = ArrayList<Track>()
        library.value = LibraryState(favoriteKeys = setOf(tracks[1].key()))
        show {
            LazyColumn {
                songTable(tracks, playingKey = tracks[0].key(), onPlay = { played += it }, onMenu = { menus += it })
            }
        }
        val row = compose.onNodeWithContentDescription("Song 2，Artist 2")
        row.performClick()
        row.performTouchInput { longClick() }
        compose.onNodeWithContentDescription("Remove from favorites").assertWidthIsEqualTo(38.dp)
            .assertHeightIsEqualTo(38.dp)
        compose.onNodeWithContentDescription("Add to favorites").performClick()
        compose.runOnIdle {
            assertEquals(listOf(1), played)
            assertEquals(listOf(tracks[1]), menus)
            assertEquals(listOf<Any?>("toggleFavorite", tracks[0]), asked.last())
        }
        // The library says the first song is kept now: both hearts are full without the table being given again.
        library.value = LibraryState(favoriteKeys = setOf(tracks[0].key(), tracks[1].key()))
        compose.onNodeWithContentDescription("Add to favorites").assertDoesNotExist()
    }

    @Test fun theSortControlNamesTheOrderAndStoresTheOneChosen() {
        show { SortButton(Prefs.SongSort) }
        compose.onNodeWithText("Sort: Default (as the source has it)  ▾").performClick()
        compose.onNodeWithText("Date added (newest first)").assertExists()
        compose.onNodeWithText("Length").performClick()
        compose.runOnIdle { assertEquals("duration", settings.get(Prefs.SongSort)) }
        compose.onNodeWithText("Sort: Length  ▾").assertExists()
        compose.onNodeWithText("Artist").assertDoesNotExist()
    }

    @Test fun theOrderAlreadyStoredPickedAgainIsToldToTheCaller() {
        // The stored value does not change, so nothing the page collects moves: the old choice still scrolled
        // the page to the top, and the caller is told so it can do the same.
        settings.set(Prefs.SongSort, "duration")
        var same = 0
        show { SortButton(Prefs.SongSort, onSame = { same++ }) }
        compose.onNodeWithText("Sort: Length  ▾").performClick()
        compose.onNodeWithText("Length").performClick()
        compose.runOnIdle {
            assertEquals(1, same)
            assertEquals("duration", settings.get(Prefs.SongSort))
        }
        // Another order is a new value, which the page follows by itself.
        compose.onNodeWithText("Sort: Length  ▾").performClick()
        compose.onNodeWithText("Title A → Z").performClick()
        compose.runOnIdle {
            assertEquals(1, same)
            assertEquals("title", settings.get(Prefs.SongSort))
        }
    }

    @Test fun aDetailPageIsNotSortedByWhenItsSongsWereAdded() {
        settings.set(Prefs.DetailSort, "added_new")
        show { SortButton(Prefs.DetailSort) }
        compose.onNodeWithText("Sort: Default (as the source has it)  ▾").performClick()
        compose.onNodeWithText("Title A → Z").assertExists()
        compose.onNodeWithText("Date added (newest first)").assertDoesNotExist()
        compose.onNodeWithText("Date added (oldest first)").assertDoesNotExist()
    }

    @Test fun theMetaLineCountsSongsAndWholeMinutes() {
        val short = listOf(song(1, duration = 61_000L), song(2, duration = -5L), song(3, duration = 119_000L))
        val long = listOf(song(1, duration = 3_600_000L), song(2, duration = 125_000L))
        show {
            Box(Modifier.testTag(metaLine(short, "")))
            Box(Modifier.testTag(metaLine(long, "Somebody")))
        }
        compose.onNodeWithTag("3 songs • 3 min").assertExists()
        compose.onNodeWithTag("Somebody • 2 songs • 1 h 2 min").assertExists()
    }

    @Test fun theHeaderPlaysShufflesAndAsksForEverySongThatCanBeKept() {
        val tracks = listOf(song(1, source = "local"), song(2))
        show {
            CollectionHeader("Library", "Songs", "2 songs", null, "", tracks) {
                Box(Modifier.testTag("extra").width(40.dp))
            }
        }
        compose.onNodeWithText("Songs").assertExists()
        compose.onNodeWithText("Play").performClick()
        compose.onNodeWithContentDescription("Shuffle").assertWidthIsEqualTo(38.dp).performClick()
        compose.onNodeWithContentDescription("Download all").assertWidthIsEqualTo(38.dp).performClick()
        compose.onNodeWithTag("extra").assertHeightIsEqualTo(38.dp).assertWidthIsEqualTo(40.dp)
        compose.runOnIdle {
            assertEquals(listOf<Any?>("playAll", tracks, false), asked[0])
            assertEquals(listOf<Any?>("playAll", tracks, true), asked[1])
            assertEquals(listOf<Any?>("downloadAll", tracks), asked[2])
        }
    }

    @Test fun theHeaderOfNothingIsFaintAndOffersNoDownload() {
        show(landscape = true) {
            CollectionHeader("", "Downloads", "", null, "", emptyList(), placeholder = "download")
        }
        compose.onNodeWithText("Play").performClick()
        compose.onNodeWithContentDescription("Shuffle").performClick()
        compose.onNodeWithContentDescription("Download all").assertDoesNotExist()
        compose.runOnIdle { assertTrue(asked.isEmpty()) }
    }

    @Test fun theDownloadsPageHasNoDownloadKey() {
        show { CollectionHeader("Library", "Downloads", "", null, "", listOf(song(1)), downloadAll = false) }
        compose.onNodeWithContentDescription("Download all").assertDoesNotExist()
    }

    @Test fun anEmptyQueueSaysSo() {
        show { QueueList() }
        compose.onNodeWithText("The queue is empty").assertExists()
    }

    @Test fun theQueueRestsWithTheSongBeforeAtItsTopUntilItIsMovedOrASongIsPicked() {
        val tracks = (0 until 100).map { song(it) }
        fun at(index: Int, played: List<Int>) =
            PlaybackState(track = tracks[index], phoneTrack = tracks[index], queue = QueueState(tracks, index, played))
        playing.value = at(40, emptyList())
        show {
            Box(Modifier.height(600.dp).width(250.dp)) {
                QueueList(PaddingValues(top = 6.dp, bottom = 12.dp), Modifier.testTag("queue"))
            }
        }
        // Nothing was played yet: the songs ahead of the one picked stand as the history, the last of them on top.
        compose.onNodeWithContentDescription("Song 39，Artist 39").assertTopPositionInRootIsEqualTo(0.dp)
        compose.onNodeWithText("Now playing").assertExists()
        compose.onNodeWithText("Up next").assertExists()

        // A song ends: the list was resting, so it rests again, now with the song that just ended on top.
        playing.value = at(41, listOf(40))
        compose.onNodeWithContentDescription("Song 40，Artist 40").assertTopPositionInRootIsEqualTo(0.dp)
        compose.onNodeWithText("History").assertDoesNotExist()

        // Moved by hand, it stays where it was left when the next song ends.
        compose.onNodeWithTag("queue").performTouchInput { swipeDown() }
        compose.onNodeWithText("History").assertExists()
        playing.value = at(42, listOf(40, 41))
        compose.onNodeWithText("History").assertExists()

        // A song picked from the queue is one to be shown: the list goes back to where it rests.
        compose.onNodeWithContentDescription("Song 43，Artist 43").performClick()
        compose.runOnIdle { assertEquals(listOf<Any?>("playQueued", tracks[43], 43), asked.last()) }
        playing.value = at(43, listOf(40, 41, 42))
        compose.onNodeWithContentDescription("Song 42，Artist 42").assertTopPositionInRootIsEqualTo(0.dp)
    }

    @Test fun theQueueShowsAtMostFiftyPlayedAndEightySongsToCome() {
        val tracks = (0 until 200).map { song(it) }
        playing.value = PlaybackState(
            track = tracks[100], phoneTrack = tracks[100], shuffle = true, phoneShuffle = true,
            queue = QueueState(tracks, 100, (0 until 100).toList()),
        )
        show {
            Box(Modifier.height(400.dp).width(250.dp)) { QueueList(Modifier.testTag("queue")) }
        }
        compose.onNodeWithText("Up next (shuffled)").assertExists()
        // The first row under the History label is the oldest of the fifty kept.
        compose.onNodeWithTag("queue").performScrollToIndex(0)
        compose.onNodeWithContentDescription("Song 50，Artist 50").assertExists()
        compose.onNodeWithContentDescription("Song 49，Artist 49").assertDoesNotExist()
        // Fifty played, three labels and the song playing stand before the eighty to come.
        compose.onNodeWithTag("queue").performScrollToIndex(50 + 3 + 1 + 80 - 1)
        compose.onNodeWithContentDescription("Song 180，Artist 180").assertExists()
        compose.onNodeWithContentDescription("Song 181，Artist 181").assertDoesNotExist()
    }

    @Test fun theQueuesLabelSaysHowThePhonePlaysWhileAComputerIsFollowed() {
        val tracks = (0 until 3).map { song(it) }
        // The computer shuffles; the phone, whose queue this is, does not.
        playing.value = PlaybackState(
            track = song(9), phoneTrack = tracks[0], following = true, shuffle = true, phoneShuffle = false,
            queue = QueueState(tracks, 0, emptyList()),
        )
        show {
            Box(Modifier.height(400.dp).width(250.dp)) { QueueList(Modifier.testTag("queue")) }
        }
        compose.onNodeWithText("Up next").assertExists()
        compose.onNodeWithText("Up next (shuffled)").assertDoesNotExist()

        playing.value = playing.value.copy(shuffle = false, phoneShuffle = true)
        compose.onNodeWithText("Up next (shuffled)").assertExists()
    }
}
