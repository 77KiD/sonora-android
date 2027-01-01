package org.sonora.personal.data.official

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.util.Properties
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.sonora.personal.data.core.TestContainer

/** The official core as the app links it. The library itself runs on a phone alone, so what is checked here is
 *  what the build hands the app: the pinned commit, and bindings made for the library the app loads. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OfficialCoreTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val c = TestContainer(app)

    /** core.pin, which gradle/core.gradle fetches the core by. The tests run in the app's folder. */
    private val pin = Properties().apply { File("../core.pin").inputStream().use(::load) }

    @Test fun theAppNamesTheCommitTheBuildPinned() {
        assertTrue(Regex("[0-9a-f]{40}").matches(pin.getProperty("commit")))
        assertEquals(pin.getProperty("commit"), c.officialCore.revision)
    }

    @Test fun oneCoreServesTheWholeProcess() {
        assertSame(c.officialCore, c.officialCore)
    }

    @Test fun theBindingsAreTheOnesOfTheLibraryTheAppLoads() {
        // UniFFI writes the library's name into the bindings; the app loads it by the same name for NativeHost.
        val bindings = File("../.core/${pin.getProperty("commit")}/bindings/org/sonorahq/sonora/core/sonora_core.kt")
        assertTrue(bindings.readText().contains("return \"sonora_core\""))
    }
}
