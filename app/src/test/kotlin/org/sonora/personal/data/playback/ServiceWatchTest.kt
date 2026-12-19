package org.sonora.personal.data.playback

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.sonora.personal.Track
import org.sonora.personal.data.core.TestContainer

/** The window's comings and goings as the old onResume and onPause ordered them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ServiceWatchTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val watch = ServiceWatch(TestContainer(app)) {}

    private fun retry(): Any? = ServiceWatch::class.java.getDeclaredField("retry").apply { isAccessible = true }.get(watch)

    @Test fun theComputerIsAskedForInFrontAndBeforeTheSpotifyRetry() {
        ServiceWatch::class.java.getDeclaredField("retry").apply { isAccessible = true }
            .set(watch, listOf(Track("s1", "One", "", "", "spotify", 1000)))
        val seen = ArrayList<String>()
        watch.resumed {
            seen += "front=" + watch.front
            seen += "retry waits=" + (retry() != null)
        }
        assertEquals(listOf("front=true", "retry waits=true"), seen)
        // The retry was taken up after the computer was asked for.
        assertNull(retry())
    }

    @Test fun theComputerIsLetGoOnceTheWindowIsNoLongerInFront() {
        watch.resumed()
        var front: Boolean? = null
        watch.paused { front = watch.front }
        assertEquals(false, front)
        assertFalse(watch.front)
    }
}
