package org.sonora.personal.ui.components

import android.content.Context
import android.widget.ImageView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertLeftPositionInRootIsEqualTo
import androidx.compose.ui.test.assertTopPositionInRootIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.sonora.personal.R
import org.sonora.personal.Track
import org.sonora.personal.data.AccountsRepository
import org.sonora.personal.data.ArtworkLoader
import org.sonora.personal.data.Container
import org.sonora.personal.data.FeedItem
import org.sonora.personal.data.FeedSection
import org.sonora.personal.data.Pin
import org.sonora.personal.data.Playlist
import org.sonora.personal.data.ServiceState
import org.sonora.personal.state.AppActions
import org.sonora.personal.state.AppNavigator
import org.sonora.personal.state.Overlay
import org.sonora.personal.ui.LocalActions
import org.sonora.personal.ui.LocalContainer
import org.sonora.personal.ui.LocalNavigator
import org.sonora.personal.ui.WindowLayout
import org.sonora.personal.ui.theme.SonoraTheme
import org.sonora.personal.ui.theme.paletteOf

/** The cards, strips, grids, shelves and the page scaffold, composed as a page composes them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h640dp-mdpi")
class PagesTest {
    @get:Rule val compose = createComposeRule()

    /** What the composables under test asked of the shared actions and of the navigator, in order. */
    private val asked = ArrayList<List<Any?>>()
    private val refreshing = MutableStateFlow(false)
    private val services = MutableStateFlow(mapOf("spotify" to ServiceState("spotify", signedIn = true)))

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
    private val accounts = standIn<AccountsRepository>("accounts") { call, _ ->
        if (call == "getServices") services else error("not in this test: $call")
    }
    private val container = standIn<Container>("container") { call, _ ->
        when (call) {
            "getArtwork" -> pictures
            "getAccounts" -> accounts
            else -> error("not in this test: $call")
        }
    }
    private val actions = standIn<AppActions>("actions") { call, given ->
        if (call == "getRefreshing") refreshing else { asked += listOf(call) + given; null }
    }
    private val navigator = standIn<AppNavigator>("navigator") { call, given -> asked += listOf(call) + given; null }

    private val song = Track("s1", "A song", "Somebody", "An album", "youtube", 0L)
    private val other = Track("s2", "Another song", "Somebody else", "", "youtube", 0L)
    private val list = Playlist("spotify", "p1", "A list", "Its owner", "", album = false, json = "{}")

    private fun show(content: @Composable () -> Unit) {
        compose.setContent {
            CompositionLocalProvider(
                LocalContainer provides container, LocalActions provides actions, LocalNavigator provides navigator,
            ) {
                SonoraTheme(paletteOf(emptyMap(), light = true), content)
            }
        }
    }

    @Test fun uprightTheColumnsAreFixedAndSidewaysAsManyAsFit() {
        assertEquals(2, columnsFor(WindowLayout(false, 900.dp), 2, 150.dp))
        // 900 - 32 = 868, which holds five cards of 150 and not six.
        assertEquals(5, columnsFor(WindowLayout(true, 900.dp), 2, 150.dp))
        assertEquals(2, columnsFor(WindowLayout(true, 200.dp), 2, 150.dp))
        assertEquals(2, columnsFor(WindowLayout(true, 632.dp), 1, 300.dp))
        assertEquals(1, columnsFor(WindowLayout(true, 631.dp), 1, 300.dp))
    }

    @Test fun aGridIsRowsOfEqualCellsInsideThePagePaddings() {
        show {
            PageScaffold(refresh = false) {
                gridItems(5, 2, key = { "cell$it" }) { Box(Modifier.testTag("cell$it").height(30.dp)) }
                gridItems(2, 2, key = { "tile$it" }, rowHeight = 56.dp) { Box(Modifier.testTag("tile$it")) }
            }
        }
        // 360 - 16 - 16 = 328 for a row; two cells and the 12 between them.
        compose.onNodeWithTag("cell0").assertLeftPositionInRootIsEqualTo(16.dp).assertTopPositionInRootIsEqualTo(8.dp)
            .assertWidthIsEqualTo(158.dp)
        compose.onNodeWithTag("cell1").assertLeftPositionInRootIsEqualTo(186.dp).assertTopPositionInRootIsEqualTo(8.dp)
            .assertWidthIsEqualTo(158.dp)
        compose.onNodeWithTag("cell2").assertLeftPositionInRootIsEqualTo(16.dp).assertTopPositionInRootIsEqualTo(46.dp)
        compose.onNodeWithTag("cell4").assertLeftPositionInRootIsEqualTo(16.dp).assertTopPositionInRootIsEqualTo(84.dp)
        compose.onNodeWithTag("tile1").assertHeightIsEqualTo(56.dp).assertWidthIsEqualTo(158.dp)
            .assertTopPositionInRootIsEqualTo(122.dp)
    }

    @Test fun aStripGivesItsCardsTheirWidthAndTheGap() {
        show {
            CardStrip { items(6) { Box(Modifier.testTag("card$it").height(30.dp)) } }
        }
        compose.onNodeWithTag("card0").assertLeftPositionInRootIsEqualTo(0.dp).assertWidthIsEqualTo(140.dp)
        compose.onNodeWithTag("card1").assertLeftPositionInRootIsEqualTo(152.dp).assertWidthIsEqualTo(140.dp)
    }

    @Test fun aCardSaysItsTitleAndHandsOverItsBoundsOnALongPress() {
        var taps = 0
        var held: IntRect? = null
        show {
            Box(Modifier.width(100.dp)) {
                CoverCard(Art.None("heart"), "A title", "A line", onLongClick = { held = it }) { taps++ }
            }
        }
        val card = compose.onNodeWithContentDescription("A title")
        card.assertWidthIsEqualTo(100.dp)
        card.performClick()
        card.performTouchInput { longClick() }
        compose.runOnIdle {
            assertEquals(1, taps)
            val bounds = held!!
            assertEquals(100, bounds.width)
            // The square picture, two lines of text and the room under them.
            assertTrue(bounds.height > 100 + 7 + 2 + 10)
        }
    }

    @Test fun aPlaylistCardOpensItsListAndOffersThePinMenu() {
        show { Box(Modifier.width(140.dp)) { PlaylistCard(list) } }
        val card = compose.onNodeWithContentDescription("A list")
        card.performClick()
        card.performTouchInput { longClick() }
        compose.runOnIdle {
            assertEquals(listOf<Any?>("openPlaylist", list), asked[0])
            assertEquals("show", asked[1][0])
            val menu = asked[1][1] as Overlay.PinMenu
            assertEquals(Pin.playlist(list), menu.pin)
            assertEquals(140, menu.anchor.width)
        }
    }

    @Test fun aShelfHasItsHeadingAndACardForEachItem() {
        val items = listOf(FeedItem.Song(song), FeedItem.Collection(list), FeedItem.Song(other))
        val section = FeedSection("Made for you", items)
        show { FeedShelf(section) }
        compose.onNodeWithText("Made for you").assertExists()
        compose.onNodeWithContentDescription("A song").assertWidthIsEqualTo(140.dp).performClick()
        compose.onNodeWithContentDescription("A list").assertLeftPositionInRootIsEqualTo(152.dp).performClick()
        compose.runOnIdle {
            assertEquals(listOf<Any?>("radio", song, listOf(song, other)), asked[0])
            assertEquals(listOf<Any?>("openPlaylist", list), asked[1])
        }
    }

    @Test fun aCardsSubLineCallsItAnAlbumOnlyWhenItsShelfDoes() {
        val marked = list.copy(album = true)
        // Catalog.album says album, the shelf's kind says playlist: the card says what the shelf says.
        assertEquals("Its owner", feedCardLine(FeedItem.Collection(marked, albumLabel = false), "Album", "Playlist"))
        assertEquals("Album · Its owner", feedCardLine(FeedItem.Collection(list, albumLabel = true), "Album", "Playlist"))
        assertEquals("Album", feedCardLine(FeedItem.Collection(list.copy(owner = ""), albumLabel = true), "Album", "Playlist"))
        assertEquals("Playlist", feedCardLine(FeedItem.Collection(marked.copy(owner = ""), albumLabel = false), "Album", "Playlist"))
        // A card made from a playlist alone goes by the playlist.
        assertEquals("Album · Its owner", feedCardLine(FeedItem.Collection(marked), "Album", "Playlist"))
    }

    @Test fun onTheMixedPageAShelfStandsUnderItsServicesMark() {
        show { FeedShelf(FeedSection("Made for you", listOf(FeedItem.Song(song))), provider = "spotify") }
        compose.onNodeWithContentDescription("Spotify").assertWidthIsEqualTo(17.dp).assertHeightIsEqualTo(17.dp)
        compose.onNodeWithText("Made for you").assertExists()
    }

    @Test fun anUntitledSectionIsAtMostEightTilesAndNothingOnTheMixedPage() {
        val items = (1..9).map { FeedItem.Song(Track("t$it", "Tile $it", "", "", "spotify", 0L)) }
        show {
            Box(Modifier.width(328.dp)) { FeedShelf(FeedSection("", items)) }
        }
        compose.onNodeWithContentDescription("Tile 1").assertHeightIsEqualTo(52.dp).assertWidthIsEqualTo(160.dp)
            .assertTopPositionInRootIsEqualTo(14.dp)
        compose.onNodeWithContentDescription("Tile 2").assertLeftPositionInRootIsEqualTo(168.dp)
        compose.onNodeWithContentDescription("Tile 3").assertTopPositionInRootIsEqualTo(74.dp)
        compose.onNodeWithContentDescription("Tile 8").assertExists().performClick()
        compose.onNodeWithContentDescription("Tile 9").assertDoesNotExist()
        compose.runOnIdle {
            val tile = items[7].track
            assertEquals(listOf<Any?>("radio", tile, listOf(tile)), asked[0])
        }
    }

    @Test fun anUntitledSectionOfTheMixedPageDrawsNothing() {
        show { FeedShelf(FeedSection("", listOf(FeedItem.Song(song))), provider = "youtube") }
        compose.onNodeWithContentDescription("A song").assertDoesNotExist()
    }

    @Test fun theServiceMarksAreNineMarksAndAnArrow() {
        show { ServiceMarks(Modifier.testTag("marks")) }
        // Nine marks of 17 with 7 before each, then the arrow of 14 with 8 before it.
        compose.onNodeWithTag("marks").assertWidthIsEqualTo(238.dp).assertHeightIsEqualTo(17.dp)
    }

    @Test fun aPullAsksForTheRefreshThePageNamed() {
        show {
            PageScaffold(Modifier.testTag("page"), sync = true) {
                item { PageTitle("A page") }
                items(3) { Box(Modifier.fillMaxWidth().height(40.dp)) }
            }
        }
        compose.onNodeWithText("A page").assertLeftPositionInRootIsEqualTo(18.dp).assertTopPositionInRootIsEqualTo(18.dp)
        compose.onNodeWithTag("page").performTouchInput { swipeDown() }
        compose.runOnIdle {
            assertEquals(1, asked.size)
            assertEquals("refresh", asked[0][0])
            assertEquals(true, asked[0][1])
        }
    }

    @Test fun aPageWithoutThePullAsksForNothingAndKeepsItsHeaderAbove() {
        show {
            PageScaffold(
                Modifier.testTag("page"),
                refresh = false,
                header = { Box(Modifier.testTag("header").height(50.dp).fillMaxWidth()) },
            ) {
                item { Box(Modifier.testTag("first").fillMaxWidth().height(40.dp)) }
            }
        }
        compose.onNodeWithTag("header").assertLeftPositionInRootIsEqualTo(16.dp).assertTopPositionInRootIsEqualTo(4.dp)
            .assertWidthIsEqualTo(328.dp)
        compose.onNodeWithTag("first").assertLeftPositionInRootIsEqualTo(16.dp).assertTopPositionInRootIsEqualTo(54.dp)
        compose.onNodeWithTag("page").performTouchInput { swipeDown() }
        compose.runOnIdle { assertTrue(asked.isEmpty()) }
    }

    @Test fun aSectionTitleOffersTheRestWhenThereIsMore() {
        var more = 0
        show {
            Box(Modifier.width(328.dp)) { SectionTitle("Your playlists", onMore = { more++ }) }
        }
        compose.onNodeWithText("Your playlists").assertLeftPositionInRootIsEqualTo(2.dp)
        compose.onNodeWithContentDescription("Browse").assertWidthIsEqualTo(36.dp).assertHeightIsEqualTo(36.dp)
            .assertTopPositionInRootIsEqualTo(22.dp).performClick()
        compose.runOnIdle { assertEquals(1, more) }
    }

    @Test fun anEmptyPageSaysSoUnderItsNote() {
        show {
            Box(Modifier.width(328.dp)) { EmptyBox(R.string.no_results) }
        }
        val words = ApplicationProvider.getApplicationContext<Context>().getString(R.string.no_results)
        // The 44dp note starts 40 down; the words begin 18 under it.
        compose.onNodeWithText(words).assertTopPositionInRootIsEqualTo(102.dp)
    }
}
