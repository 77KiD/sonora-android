package org.sonora.personal

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Looper
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.sonora.personal.data.AppContainer
import org.sonora.personal.data.PlayerMode
import org.sonora.personal.state.Destination
import org.sonora.personal.state.Overlay
import org.sonora.personal.state.app.NavViewModel
import org.sonora.personal.state.settings.SETTING_TABS
import org.sonora.personal.state.settings.SETTING_TAB_LABELS
import org.sonora.personal.ui.app.EveryPlace

/** The whole window with the real container: every page, every overlay and every slot is opened once, the way
 *  the app opens it, and must draw without throwing. Then the player is turned sideways. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h640dp-port-mdpi")
class AppSmokeTest {
    @get:Rule val compose = createEmptyComposeRule()

    private lateinit var controller: ActivityController<MainActivity>
    private lateinit var navigator: NavViewModel

    @Before fun start() {
        // A song in hand, so the bar is there and the full screen player opens.
        PlaybackService.current = EveryPlace.track
        controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        navigator = NavViewModel.of(controller.get(), AppContainer.of(controller.get()))
        settle()
    }

    @After fun stop() {
        PlaybackService.current = null
    }

    @Test fun everyPageOpens() {
        for (destination in EveryPlace.destinations) {
            at(destination) {
                navigator.open(destination)
                settle()
                assertEquals(destination, navigator.state.value.current.destination)
                assertDrawn()
            }
        }
    }

    @Test fun everyOverlayOpens() {
        for (overlay in EveryPlace.featureOverlays + EveryPlace.shellOverlays) {
            at(overlay) {
                navigator.show(overlay)
                settle()
                assertDrawn()
                for (entry in navigator.state.value.overlays) navigator.dismiss(entry.id)
                settle()
            }
        }
    }

    @Test fun everySlotIsPlaced() {
        // The Playback rows and the theme strip stand on their tabs of the settings page.
        navigator.open(Destination.Settings)
        settle()
        for (tab in listOf("appearance", "playback", "lyrics", "general")) {
            at("settings tab $tab") {
                val label = controller.get().getString(SETTING_TAB_LABELS[SETTING_TABS.indexOf(tab)])
                compose.onNode(hasText(label) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
                    .performClick()
                settle()
                assertDrawn()
            }
        }
        // The full screen player, and the lyrics view inside it.
        for (mode in PlayerMode.entries) {
            at("player $mode") {
                val before = nodes()
                navigator.openPlayer(mode)
                settle()
                assertTrue(navigator.state.value.playerOpen)
                assertDrawn()
                // The page stays composed under the player, so the player adds to what is there.
                assertTrue("the player drew nothing", nodes() > before)
                navigator.closePlayer()
                settle()
            }
        }
    }

    @Test fun thePlayerTurnsSideways() {
        navigator.openPlayer(PlayerMode.Lyrics)
        settle()
        assertTrue(navigator.state.value.playerOpen)
        at("sideways") {
            RuntimeEnvironment.setQualifiers("+land")
            controller.get().requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            controller.configurationChange(Configuration(RuntimeEnvironment.getApplication().resources.configuration))
            settle()
            assertEquals(Configuration.ORIENTATION_LANDSCAPE, controller.get().resources.configuration.orientation)
            assertTrue(navigator.state.value.playerOpen)
            assertDrawn()
        }
        for (mode in PlayerMode.entries) {
            at("sideways player $mode") {
                navigator.openPlayer(mode)
                settle()
                assertDrawn()
            }
        }
        at("sideways, made anew") {
            controller.recreate()
            navigator = NavViewModel.of(controller.get(), AppContainer.of(controller.get()))
            settle()
            assertTrue(navigator.state.value.playerOpen)
            assertDrawn()
        }
    }

    /** Lets the window catch up: the main thread's queue, a little time for what waits on it, and the frames. */
    private fun settle() {
        repeat(3) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400))
            compose.mainClock.advanceTimeBy(400)
        }
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
    }

    /** Something is on screen: at least one window with at least one node under its root. */
    private fun assertDrawn() {
        val roots = compose.onAllNodes(isRoot()).fetchSemanticsNodes()
        assertTrue("no window", roots.isNotEmpty())
        assertTrue("an empty window", roots.any { it.children.isNotEmpty() })
    }

    private fun nodes(): Int =
        compose.onAllNodes(SemanticsMatcher("any node") { true }, useUnmergedTree = true).fetchSemanticsNodes().size

    /** Runs [check], naming [place] when it fails. */
    private fun at(place: Any, check: () -> Unit) {
        try {
            check()
        } catch (failure: Throwable) {
            throw AssertionError("at $place: $failure", failure)
        }
    }
}
