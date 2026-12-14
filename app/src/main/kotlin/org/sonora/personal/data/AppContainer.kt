package org.sonora.personal.data

import android.app.Application
import android.content.Context
import kotlin.reflect.KClass
import org.sonora.personal.data.core.ActivityBridge
import org.sonora.personal.data.core.EngineArtworkLoader
import org.sonora.personal.data.core.EngineStringsRepository
import org.sonora.personal.data.core.EngineThemeRepository
import org.sonora.personal.data.core.FileAvatarRepository
import org.sonora.personal.data.core.MessageBus
import org.sonora.personal.data.core.PrefsPinsRepository
import org.sonora.personal.data.core.PrefsSettingsRepository
import org.sonora.personal.data.library.EngineDownloadsRepository
import org.sonora.personal.data.library.EngineLibraryRepository
import org.sonora.personal.data.library.EnginePlaylistsRepository
import org.sonora.personal.data.playback.EngineDesktopRepository
import org.sonora.personal.data.playback.EnginePlaybackRepository
import org.sonora.personal.data.services.EngineAccountsRepository
import org.sonora.personal.data.services.EngineCatalogRepository
import org.sonora.personal.data.services.EngineHomeRepository
import org.sonora.personal.data.services.EngineSyncRepository
import org.sonora.personal.data.services.EngineUiLifecycle

/** Everything shared, one of each for the life of the process, made by hand: each repository is made when it
 *  is first asked for and is handed this container, from which it takes the others when it first needs them.
 *  None reaches for another while it is being made, so they may refer to each other freely. */
class AppContainer private constructor(override val app: Application) : Container {
    override val scopes: AppScopes by lazy { AppScopes() }
    override val messages: Messages by lazy { MessageBus(this) }
    override val settings: SettingsRepository by lazy { PrefsSettingsRepository(this) }
    override val strings: StringsRepository by lazy { EngineStringsRepository(this) }
    override val theme: ThemeRepository by lazy { EngineThemeRepository(this) }
    override val artwork: ArtworkLoader by lazy { EngineArtworkLoader(this) }
    override val avatar: AvatarRepository by lazy { FileAvatarRepository(this) }
    override val pins: PinsRepository by lazy { PrefsPinsRepository(this) }
    override val platform: PlatformBridge by lazy { ActivityBridge(this) }
    override val playback: PlaybackRepository by lazy { EnginePlaybackRepository(this) }
    override val desktop: DesktopRepository by lazy { EngineDesktopRepository(this) }
    override val library: LibraryRepository by lazy { EngineLibraryRepository(this) }
    override val playlists: PlaylistsRepository by lazy { EnginePlaylistsRepository(this) }
    override val downloads: DownloadsRepository by lazy { EngineDownloadsRepository(this) }
    override val accounts: AccountsRepository by lazy { EngineAccountsRepository(this) }
    override val sync: SyncRepository by lazy { EngineSyncRepository(this) }
    override val catalog: CatalogRepository by lazy { EngineCatalogRepository(this) }
    override val home: HomeRepository by lazy { EngineHomeRepository(this) }
    override val lifecycle: UiLifecycle by lazy { EngineUiLifecycle(this) }

    /** What [single] made, by the type it was asked for. */
    private val singles = HashMap<KClass<*>, Any>()

    override fun <T : Any> single(type: KClass<T>, make: (Container) -> T): T {
        val made: T
        synchronized(singles) {
            val kept = singles[type]
            if (kept != null) {
                @Suppress("UNCHECKED_CAST")
                return kept as T
            }
            // Making one may ask for another: the lock is the caller's own to take again.
            made = make(this)
            singles[type] = made
        }
        // One that follows the window's life is told where the window stands now.
        if (made is UiAware) (lifecycle as? EngineUiLifecycle)?.adopt(made)
        return made
    }

    companion object {
        @Volatile
        private var instance: AppContainer? = null

        /** The one container of the process, made the first time it is asked for. */
        fun of(context: Context): AppContainer = instance ?: synchronized(this) {
            instance ?: AppContainer(context.applicationContext as Application).also { instance = it }
        }
    }
}
