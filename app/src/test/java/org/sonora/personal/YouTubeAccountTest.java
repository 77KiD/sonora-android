package org.sonora.personal;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import java.util.Base64;
import org.junit.Test;

/** The key the YouTube cookie file is encrypted under: what the native side takes, and never the same twice. */
public class YouTubeAccountTest {
    @Test public void aCookieKeyIsThirtyTwoRandomBytesInBase64(){
        String key=YouTubeAccount.newKey(),other=YouTubeAccount.newKey();
        assertEquals(32,Base64.getDecoder().decode(key).length);
        assertEquals(44,key.length());
        assertFalse(key.equals(other));
    }
}
