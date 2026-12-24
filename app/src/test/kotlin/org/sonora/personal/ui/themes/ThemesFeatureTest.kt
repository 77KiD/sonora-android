package org.sonora.personal.ui.themes

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import java.lang.reflect.Proxy
import kotlin.reflect.KClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.sonora.personal.data.Container
import org.sonora.personal.state.Overlay
import org.sonora.personal.state.themes.ThemesViewModel
import org.sonora.personal.ui.LocalAppOwner
import org.sonora.personal.ui.LocalContainer
import org.sonora.personal.ui.appViewModel

/** The overlay other packages open the community themes browser with. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ThemesFeatureTest {
    @get:Rule val compose = createComposeRule()

    private class Owner : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() }

    /** An object of the interface [type] that answers nothing but knows itself. */
    private fun standIn(type: Class<*>, name: String): Any =
        Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { self, method, given ->
            when (method.name) {
                "equals" -> self === given[0]
                "hashCode" -> System.identityHashCode(self)
                "toString" -> name
                "single" -> standIn((given[0] as KClass<*>).java, "single")
                else -> error("not in this test: " + method.name)
            }
        }

    private val container = standIn(Container::class.java, "container") as Container

    @Test fun theOverlayOpensTheBrowserTheBackgroundDrawsAndGoes() {
        val app = Owner()
        var dismissed = 0
        var browser: ThemesViewModel? = null
        compose.setContent {
            CompositionLocalProvider(LocalAppOwner provides app, LocalContainer provides container) {
                // The ViewModel the feature's background draws the browser from.
                browser = appViewModel { ThemesViewModel(it) }
                ThemesFeature.OverlayContent(Overlay.ThemeBrowser) { dismissed++ }
            }
        }
        compose.runOnIdle {
            assertTrue(browser!!.browserOpen.value)
            assertEquals(1, dismissed)
        }
    }

    @Test fun theOverlayBelongsToTheThemesPackage() {
        assertTrue(Overlay.ThemeBrowser::class in ThemesFeature.overlays)
    }
}
