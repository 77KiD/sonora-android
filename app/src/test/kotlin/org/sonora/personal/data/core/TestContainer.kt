package org.sonora.personal.data.core

import android.app.Application
import kotlin.reflect.KClass
import kotlinx.coroutines.Dispatchers
import org.sonora.personal.data.AccountsRepository
import org.sonora.personal.data.AppScopes
import org.sonora.personal.data.ArtworkLoader
import org.sonora.personal.data.AvatarRepository
import org.sonora.personal.data.CatalogRepository
import org.sonora.personal.data.Container
import org.sonora.personal.data.DesktopRepository
import org.sonora.personal.data.DownloadsRepository
import org.sonora.personal.data.HomeRepository
import org.sonora.personal.data.LibraryRepository
import org.sonora.personal.data.Messages
import org.sonora.personal.data.PinsRepository
import org.sonora.personal.data.PlatformBridge
import org.sonora.personal.data.PlaybackRepository
import org.sonora.personal.data.PlaylistsRepository
import org.sonora.personal.data.SettingsRepository
import org.sonora.personal.data.StringsRepository
import org.sonora.personal.data.SyncRepository
import org.sonora.personal.data.ThemeRepository
import org.sonora.personal.data.UiLifecycle

/** The core repositories wired as the real container wires them; the rest is not there. Work that would go to
 *  another thread runs where it is called, so a test sees its end. */
internal class TestContainer(override val app: Application) : Container {
    override val scopes = AppScopes(io = Dispatchers.Unconfined, default = Dispatchers.Unconfined)
    override val messages: Messages by lazy { MessageBus(this) }
    override val settings: SettingsRepository by lazy { PrefsSettingsRepository(this) }
    override val strings: StringsRepository by lazy { EngineStringsRepository(this) }
    override val theme: ThemeRepository by lazy { EngineThemeRepository(this) }
    override val artwork: ArtworkLoader by lazy { EngineArtworkLoader(this) }
    override val avatar: AvatarRepository by lazy { FileAvatarRepository(this) }
    override val pins: PinsRepository by lazy { PrefsPinsRepository(this) }
    override val platform: PlatformBridge by lazy { ActivityBridge(this) }
    override val playback: PlaybackRepository get() = absent()
    override val desktop: DesktopRepository get() = absent()
    override val library: LibraryRepository get() = absent()
    override val playlists: PlaylistsRepository get() = absent()
    override val downloads: DownloadsRepository get() = absent()
    override val accounts: AccountsRepository get() = absent()
    override val sync: SyncRepository get() = absent()
    override val catalog: CatalogRepository get() = absent()
    override val home: HomeRepository get() = absent()
    override val lifecycle: UiLifecycle get() = absent()

    private val singles = HashMap<KClass<*>, Any>()

    @Suppress("UNCHECKED_CAST")
    override fun <T : Any> single(type: KClass<T>, make: (Container) -> T): T = singles.getOrPut(type) { make(this) } as T

    private fun absent(): Nothing = error("not part of the core")
}
