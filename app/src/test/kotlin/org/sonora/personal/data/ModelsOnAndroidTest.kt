package org.sonora.personal.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.sonora.personal.R

/** The helpers that need Android's own classes: a Uri to read a link, resources to resolve a text. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ModelsOnAndroidTest {
    private val id = "4uLU6hMCjMI75M1A2tKUQC"

    @Test fun aSpotifyTrackIsFoundInAUriOrALink() {
        assertEquals("spotify:track:$id", spotifyTrackId("spotify:track:$id"))
        assertEquals("spotify:track:$id", spotifyTrackId("https://open.spotify.com/track/$id?si=abc"))
        assertEquals("spotify:track:$id", spotifyTrackId("https://open.spotify.com/intl-ja/track/$id"))
    }

    @Test fun anythingElseIsNotASpotifyTrack() {
        assertNull(spotifyTrackId("spotify:track:short"))
        assertNull(spotifyTrackId("spotify:album:$id"))
        assertNull(spotifyTrackId("https://open.spotify.com/album/$id"))
        assertNull(spotifyTrackId("https://example.com/track/$id"))
        assertNull(spotifyTrackId("https://open.spotify.com/track/$id-"))
        assertNull(spotifyTrackId("hello"))
        assertNull(spotifyTrackId(""))
    }

    @Test fun aTextIsResolvedWithItsArguments() {
        val resources = ApplicationProvider.getApplicationContext<Context>().resources
        assertEquals("Spotify", text(R.string.spotify).resolve(resources))
        assertEquals("as typed", plain("as typed").resolve(resources))
        assertEquals("3 songs added", text(R.string.imported, 3).resolve(resources))
        assertEquals("Connect Spotify", text(R.string.scrobble_title, text(R.string.spotify)).resolve(resources))
        assertEquals("Pinned Mix", text(R.string.pinned_toast, plain("Mix")).resolve(resources))
    }
}
