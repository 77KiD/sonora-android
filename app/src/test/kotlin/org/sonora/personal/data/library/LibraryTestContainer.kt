package org.sonora.personal.data.library

import android.app.Application
import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.sonora.personal.Library
import org.sonora.personal.Offline
import org.sonora.personal.data.AccountsRepository
import org.sonora.personal.data.Container
import org.sonora.personal.data.DownloadsRepository
import org.sonora.personal.data.LibraryRepository
import org.sonora.personal.data.PlaylistsRepository
import org.sonora.personal.data.ServiceState
import org.sonora.personal.data.UiLifecycle
import org.sonora.personal.data.core.TestContainer

/** The core as the tests of the core wire it, with the three repositories of this package on top and stand-ins
 *  for the two things they ask of the services: who is signed in, and whether the window is in front. */
internal class LibraryTestContainer private constructor(core: TestContainer) : Container by core {
    constructor(app: Application) : this(TestContainer(app))

    val signedOut = HashSet<String>()
    val services = MutableStateFlow<Map<String, ServiceState>>(emptyMap())
    val front = MutableStateFlow(true)

    override val library: LibraryRepository by lazy { EngineLibraryRepository(this) }
    override val playlists: PlaylistsRepository by lazy { EnginePlaylistsRepository(this) }
    override val downloads: DownloadsRepository by lazy { EngineDownloadsRepository(this) }

    override val accounts: AccountsRepository = object : AccountsRepository {
        override val services: StateFlow<Map<String, ServiceState>> get() = this@LibraryTestContainer.services
        override fun signedIn(source: String): Boolean = source !in signedOut
        override fun refresh() {
            this@LibraryTestContainer.services.value = listOf("spotify", "youtube", "local").associateWith { ServiceState(it, it !in signedOut) }
        }
        override fun loginSpotify(): Boolean = false
        override fun youtubeSignedIn() {}
        override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean = false
    }

    override val lifecycle: UiLifecycle = object : UiLifecycle {
        override val foreground: StateFlow<Boolean> get() = front
        override fun onCreate() {}
        override fun onStart() {}
        override fun onResume() {}
        override fun onPause() {}
        override fun onStop() {}
        override fun onDestroy() {}
        override fun onTrimMemory(level: Int) {}
    }

    companion object {
        /** The engine keeps what it read of the stores for the life of the process, and each test starts with
         *  empty stores of its own: what was kept of an earlier test's is dropped, and the stores are watched anew. */
        fun forgetEngine() {
            for (name in arrayOf("keptLocal", "keptAll", "keptHistory", "keptFavorites", "watchers")) {
                Library::class.java.getDeclaredField(name).apply { isAccessible = true }.set(null, null)
            }
            val synced = Library::class.java.getDeclaredField("keptSynced").apply { isAccessible = true }.get(null)
            (synced as MutableMap<*, *>).clear()
            Offline.changed = null
            Offline.failures = 0
        }
    }
}
