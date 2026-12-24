package org.sonora.personal

import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** The key the YouTube cookie file is encrypted under: what the native side takes, and never the same twice. */
class YouTubeAccountTest {
    @Test fun aCookieKeyIsThirtyTwoRandomBytesInBase64() {
        val key = YouTubeAccount.newKey()
        val other = YouTubeAccount.newKey()
        assertEquals(32, Base64.getDecoder().decode(key).size)
        assertEquals(44, key.length)
        assertFalse(key == other)
    }
}
