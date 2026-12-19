package org.sonora.personal

import android.os.Looper
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The window starts: the title bar is there, and the Home page is drawn by its own package instead of the line
 *  that stands where a screen package is still missing. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h640dp-port-mdpi")
class MainActivityTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun theWindowComposesAndHomeReplacesThePlaceholder() {
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.open_sidebar)).assertExists()
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.queue)).assertExists()
        compose.onNodeWithText("Home is not built yet").assertDoesNotExist()
    }
}
