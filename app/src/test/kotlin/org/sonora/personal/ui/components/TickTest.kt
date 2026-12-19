package org.sonora.personal.ui.components

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** The clocks of the seek rows stand still while the window is stopped, as the old window's ticks did. */
@OptIn(ExperimentalCoroutinesApi::class)
class TickTest {
    private class Window : LifecycleOwner {
        val registry = LifecycleRegistry.createUnsafe(this)
        override val lifecycle: Lifecycle get() = registry
    }

    @Test fun aClockWaitsWhileTheWindowIsStopped() = runTest {
        val window = Window()
        window.registry.currentState = Lifecycle.State.STARTED
        var ticks = 0
        val clock = launch {
            while (true) {
                window.lifecycle.tick(250)
                ticks++
            }
        }
        advanceTimeBy(1001)
        assertEquals(4, ticks)
        // Home is pressed: the window is stopped and the song plays on behind it.
        window.registry.currentState = Lifecycle.State.CREATED
        advanceTimeBy(60_000)
        assertEquals(4, ticks)
        window.registry.currentState = Lifecycle.State.STARTED
        runCurrent()
        assertEquals(5, ticks)
        advanceTimeBy(251)
        assertEquals(6, ticks)
        clock.cancel()
    }
}
