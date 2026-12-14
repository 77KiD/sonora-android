package org.sonora.personal

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerCloseTest {
    private val t = PlaybackService.CLOSE_AFTER

    @Test fun staysOpenWhileNotStill() = assertFalse(PlaybackService.closes(false, 1, 1 + 2 * t))

    @Test fun staysOpenWithoutAStart() = assertFalse(PlaybackService.closes(true, 0, 2 * t))

    @Test fun staysOpenJustBeforeTheTime() = assertFalse(PlaybackService.closes(true, 1000, 1000 + t - 1))

    @Test fun closesOnTheTime() = assertTrue(PlaybackService.closes(true, 1000, 1000 + t))

    /** The elapsed clock runs while the phone sleeps: the first tick after a long sleep closes at once. */
    @Test fun closesAfterALongSleep() = assertTrue(PlaybackService.closes(true, 1000, 1000 + 10 * t))
}
