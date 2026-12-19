package org.sonora.personal

import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import android.os.Looper
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.sonora.personal.data.AppContainer
import org.sonora.personal.data.Sources
import org.sonora.personal.state.Destination
import org.sonora.personal.state.app.NavViewModel

/** What the window keeps when the phone is turned or the window is made anew, and what a new window starts
 *  with. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h640dp-port-mdpi")
class WindowLifeTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val container get() = AppContainer.of(RuntimeEnvironment.getApplication())

    @After fun reset() {
        container.library.setFilter(Sources.ALL)
    }

    @Test fun turningThePhoneKeepsThePageWhereItWasScrolled() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val navigator = NavViewModel.of(controller.get(), container)
        navigator.open(Destination.Settings)
        settle()
        val title = controller.get().getString(R.string.settings)
        val page = compose.onNode(hasScrollToIndexAction() and hasAnyDescendant(hasText(title)))
        page.performTouchInput { swipeUp() }
        settle()
        assertTrue("the page did not scroll", compose.onAllNodes(scrolled).fetchSemanticsNodes().isNotEmpty())
        RuntimeEnvironment.setQualifiers("+land")
        controller.get().requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        controller.configurationChange(Configuration(RuntimeEnvironment.getApplication().resources.configuration))
        settle()
        assertEquals(Configuration.ORIENTATION_LANDSCAPE, controller.get().resources.configuration.orientation)
        assertTrue("the page went back to the top", compose.onAllNodes(scrolled).fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun aWindowMadeAnewDoesNotDoItsIntentAgain() {
        val link = "https://open.spotify.com/track/0123456789abcdefghijkl"
        val app = RuntimeEnvironment.getApplication()
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(link), app, MainActivity::class.java)
        val controller = Robolectric.buildActivity(MainActivity::class.java, intent).setup()
        settle()
        assertEquals(
            Destination.Search(query = link),
            NavViewModel.of(controller.get(), container).state.value.current.destination,
        )
        NavViewModel.of(controller.get(), container).open(Destination.Songs)
        container.library.setFilter("spotify")
        // Dark mode comes on: the window is made anew with the intent it was opened with.
        controller.recreate()
        settle()
        assertEquals(Destination.Songs, NavViewModel.of(controller.get(), container).state.value.current.destination)
        assertEquals("spotify", container.library.filter.value)
    }

    @Test fun aNewWindowStartsOnEverySource() {
        val first = Robolectric.buildActivity(MainActivity::class.java).setup()
        container.library.setFilter("spotify")
        first.pause().stop().destroy()
        Robolectric.buildActivity(MainActivity::class.java).setup()
        settle()
        assertEquals(Sources.ALL, container.library.filter.value)
    }

    /** A lazy list that is not at its top. */
    private val scrolled = SemanticsMatcher("scrolled down") { node ->
        val range = node.config.getOrElseNullable(SemanticsProperties.VerticalScrollAxisRange) { null }
        hasScrollToIndexAction().matches(node) && range != null && range.value() > 0f
    }

    private fun settle() {
        repeat(3) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400))
            compose.mainClock.advanceTimeBy(400)
        }
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
    }
}
