package org.sonora.personal.data.collections

import android.app.Application
import android.content.Intent
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.sonora.personal.data.AccountsRepository
import org.sonora.personal.data.Container
import org.sonora.personal.data.ServiceState
import org.sonora.personal.data.Sources
import org.sonora.personal.data.core.TestContainer

/** The followed artists kept between visits of the Artists page, and a Deezer profile switch that drops them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FollowedArtistsRepositoryTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    /** Accounts that say only that an account became another one, as EngineAccountsRepository does. */
    private val switches = MutableSharedFlow<String>(extraBufferCapacity = 4)
    private val accounts = object : AccountsRepository {
        override val services: StateFlow<Map<String, ServiceState>> = MutableStateFlow(emptyMap())
        override fun signedIn(source: String): Boolean = true
        override fun refresh() {}
        override fun loginSpotify(): Boolean = false
        override fun youtubeSignedIn() {}
        override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean = false
        override val switched: SharedFlow<String> get() = switches
        override fun switched(source: String) {
            switches.tryEmit(source)
        }
    }

    private class Wired(core: TestContainer, override val accounts: AccountsRepository) : Container by core

    private fun settle() = shadowOf(Looper.getMainLooper()).idle()

    @Test fun aDeezerProfileSwitchDropsTheListAndStartsANewRound() {
        val followed = FollowedArtistsRepository(Wired(TestContainer(app), accounts))
        settle()
        assertEquals(0, followed.state.value.deezerRound)

        // Another service's account changing leaves the Deezer list alone.
        accounts.switched(Sources.TIDAL)
        settle()
        assertEquals(0, followed.state.value.deezerRound)

        accounts.switched(Sources.DEEZER)
        settle()
        assertEquals(1, followed.state.value.deezerRound)
        assertNull(followed.state.value.deezer)

        accounts.switched(Sources.DEEZER)
        settle()
        assertEquals(2, followed.state.value.deezerRound)
    }
}
