package org.sonora.personal.data.settings

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.sonora.personal.R
import org.sonora.personal.data.Container
import org.sonora.personal.data.Prefs
import org.sonora.personal.data.ToastMessage
import org.sonora.personal.data.UiText
import org.sonora.personal.data.core.TestContainer

/** The microphone question of the live wave: what is stored and said for each way it can end. */
@Suppress("DEPRECATION")
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WaveLiveTest {
    /** A window that joins and leaves the bridge as MainActivity does. */
    class Window : ComponentActivity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            container.platform.attach(this)
            super.onCreate(savedInstanceState)
        }

        override fun onDestroy() {
            super.onDestroy()
            container.platform.detach(this)
        }
    }

    companion object {
        internal lateinit var container: Container
    }

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val c = TestContainer(app).also { container = it }
    private val toasts = ArrayList<ToastMessage>()

    init {
        c.scopes.app.launch { c.messages.toasts.collect { toasts.add(it) } }
        settle()
    }

    private fun settle() = shadowOf(Looper.getMainLooper()).idle()

    private val denied = ToastMessage(UiText.Res(R.string.wave_live_denied, emptyList()), true)

    @Test fun withNoAnswerNothingIsStoredOrSaid() {
        c.settings.set(Prefs.WaveLive, true)
        c.generalFacts.setWaveLive(true)
        settle()
        assertTrue(c.settings.get(Prefs.WaveLive))
        assertTrue(toasts.isEmpty())
        assertFalse(c.generalFacts.askingMicrophone.value)
    }

    @Test fun aBrokenOffQuestionIsStoredAsARefusal() {
        val window = Robolectric.buildActivity(Window::class.java).setup().get()
        c.settings.set(Prefs.WaveLive, true)
        c.generalFacts.setWaveLive(true)
        settle()
        assertTrue(c.generalFacts.askingMicrophone.value)
        val request = shadowOf(window).lastRequestedPermission
        window.onRequestPermissionsResult(request.requestCode, emptyArray(), IntArray(0))
        settle()
        assertFalse(c.settings.get(Prefs.WaveLive))
        assertEquals(listOf(denied), toasts)
        assertFalse(c.generalFacts.askingMicrophone.value)
    }

    @Test fun anAllowedQuestionIsStoredWithoutAWord() {
        val window = Robolectric.buildActivity(Window::class.java).setup().get()
        c.generalFacts.setWaveLive(true)
        settle()
        val request = shadowOf(window).lastRequestedPermission
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        window.onRequestPermissionsResult(
            request.requestCode,
            arrayOf(Manifest.permission.RECORD_AUDIO),
            intArrayOf(PackageManager.PERMISSION_GRANTED),
        )
        settle()
        assertTrue(c.settings.get(Prefs.WaveLive))
        assertTrue(toasts.isEmpty())
        assertTrue(c.generalFacts.microphone.value)
    }
}
