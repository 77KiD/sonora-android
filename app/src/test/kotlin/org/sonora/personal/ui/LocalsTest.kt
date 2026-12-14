package org.sonora.personal.ui

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.sonora.personal.R
import org.sonora.personal.data.Container
import org.sonora.personal.data.Pref
import org.sonora.personal.data.Prefs
import org.sonora.personal.data.SettingsRepository
import org.sonora.personal.data.text
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.Inter
import org.sonora.personal.ui.theme.NightMuted
import org.sonora.personal.ui.theme.NightTheme
import org.sonora.personal.ui.theme.SonoraTheme
import org.sonora.personal.ui.theme.paletteOf

/** The helpers every screen starts from, composed as a screen composes them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LocalsTest {
    @get:Rule val compose = createComposeRule()

    private class First(val container: Container) : ViewModel()
    private class Second : ViewModel()
    private class Owner : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() }

    private class Stored : SettingsRepository {
        val flows = HashMap<String, MutableStateFlow<Any>>()
        @Suppress("UNCHECKED_CAST")
        override fun <T : Any> flow(pref: Pref<T>): StateFlow<T> =
            flows.getOrPut(pref.key) { MutableStateFlow(pref.default) } as StateFlow<T>
        override fun <T : Any> get(pref: Pref<T>): T = flow(pref).value
        override fun <T : Any> set(pref: Pref<T>, value: T) { flow(pref); flows.getValue(pref.key).value = value }
        override fun has(pref: Pref<*>): Boolean = pref.key in flows
    }

    private val settings = Stored()
    /** A container that has settings and nothing else: the helpers here ask for no more. */
    private val container = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(Container::class.java)) { self, method, given ->
        when (method.name) {
            "getSettings" -> settings
            // Compose compares the values it is given, so the stand-in must at least know itself.
            "equals" -> self === given[0]
            "hashCode" -> System.identityHashCode(self)
            "toString" -> "Container of LocalsTest"
            else -> error("not in this test: " + method.name)
        }
    } as Container

    @Test fun aViewModelIsMadeOncePerOwnerAndKey() {
        val page = Owner()
        val app = Owner()
        var made = 0
        var again by mutableIntStateOf(0)
        val seen = ArrayList<ViewModel>()
        compose.setContent {
            CompositionLocalProvider(LocalContainer provides container, LocalPageOwner provides page, LocalAppOwner provides app) {
                again
                seen += pageViewModel { made++; First(it) }
                seen += pageViewModel(key = "other") { made++; First(it) }
                seen += pageViewModel { Second() }
                seen += appViewModel { made++; First(it) }
            }
        }
        compose.runOnIdle { again++ }
        compose.runOnIdle {
            assertEquals(8, seen.size)
            assertEquals(3, made)
            for (at in 0 until 4) assertSame(seen[at], seen[at + 4])
            assertNotSame(seen[0], seen[1])
            assertNotSame(seen[0], seen[3])
            assertTrue(seen[2] is Second)
            assertSame(container, (seen[0] as First).container)
        }
    }

    @Test fun aViewModelLeavesWithItsOwner() {
        val first = Owner()
        val second = Owner()
        var owner by mutableStateOf<ViewModelStoreOwner>(first)
        val seen = ArrayList<ViewModel>()
        compose.setContent {
            CompositionLocalProvider(LocalContainer provides container, LocalPageOwner provides owner) {
                seen += pageViewModel { First(it) }
            }
        }
        compose.runOnIdle { owner = second }
        compose.runOnIdle {
            assertEquals(2, seen.size)
            assertNotSame(seen[0], seen[1])
        }
    }

    @Test fun aStoredValueIsFollowedAndATextIsResolved() {
        var shown = ""
        var wide = ""
        compose.setContent {
            CompositionLocalProvider(LocalContainer provides container) {
                val mode by Prefs.WideMode.collect()
                wide = mode
                shown = text(R.string.scrobble_title, text(R.string.spotify)).resolve()
            }
        }
        compose.runOnIdle {
            assertEquals("queue", wide)
            assertEquals("Connect Spotify", shown)
            settings.set(Prefs.WideMode, "lyrics")
        }
        compose.runOnIdle { assertEquals("lyrics", wide) }
    }

    @Test fun theThemeGivesPaletteSchemeAndType() {
        val palette = paletteOf(mapOf("foreground" to 0xff112233.toInt(), "primary" to 0xff445566.toInt()), light = true)
        val text = ArrayList<Color>()
        val muted = ArrayList<Color>()
        var primary = Color.Unspecified
        var night = false
        var family: Any? = null
        var size = 0f
        compose.setContent {
            SonoraTheme(palette) {
                text += LocalContentColor.current
                muted += SonoraTheme.palette.muted
                primary = MaterialTheme.colorScheme.primary
                family = LocalTextStyle.current.fontFamily
                size = LocalTextStyle.current.fontSize.value
                NightTheme {
                    text += LocalContentColor.current
                    muted += SonoraTheme.palette.muted
                    night = SonoraTheme.palette.night
                }
            }
        }
        compose.runOnIdle {
            assertEquals(listOf(Color(0xff112233), Color.White), text)
            assertEquals(listOf(Color(0xff888888), NightMuted), muted)
            assertEquals(Color(0xff445566), primary)
            assertEquals(Inter, family)
            assertEquals(AppType.body.fontSize.value, size)
            assertTrue(night)
        }
    }
}
