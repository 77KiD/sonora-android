package org.sonora.personal.state

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.sonora.personal.data.Genre

class NavigationTest {
    @Test fun everyRememberedPageCanBeOpenedAgain() {
        for (id in Destination.REMEMBERED) assertEquals(id, Destination.of(id)?.id)
    }

    @Test fun theOldNamesOfTwoPagesStillOpenThem() {
        assertEquals(Destination.Search(), Destination.of("explore"))
        assertEquals(Destination.Artists, Destination.of("subscriptions"))
    }

    @Test fun aPageThatNeedsItsSubjectHasNoStoredForm() {
        assertNull(Destination.of("detail"))
        assertNull(Destination.of("genre"))
        assertNull(Destination.of("nowhere"))
    }

    @Test fun onlyThreeKindsOfPageGoBack() {
        fun at(destination: Destination) = NavState(NavEntry(1, destination))
        assertTrue(at(Destination.Accounts).canGoBack)
        assertTrue(at(Destination.Scrobbling).canGoBack)
        assertFalse(at(Destination.Home).canGoBack)
        assertFalse(at(Destination.GenrePage(Genre("Pop", "{}"))).canGoBack)
    }
}
