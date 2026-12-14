package org.sonora.personal.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import kotlin.reflect.KClass
import org.sonora.personal.state.Destination
import org.sonora.personal.state.Overlay
import org.sonora.personal.state.Slot

/** What a screen package gives the shell. One `@Keep object XxxFeature : Feature` per package. */
interface Feature {
    val pages: Set<KClass<out Destination>> get() = emptySet()
    val overlays: Set<KClass<out Overlay>> get() = emptySet()
    val slots: Set<Slot> get() = emptySet()
    /** The whole area under the title bar and status line. Called only for a class in [pages]. */
    @Composable fun PageContent(destination: Destination) {}
    /** Called only for a class in [overlays]. Draws its own Dialog / DropMenu / drawer; calls dismiss when done. */
    @Composable fun OverlayContent(overlay: Overlay, dismiss: () -> Unit) {}
    @Composable fun SlotContent(slot: Slot, modifier: Modifier) {}
    /** Composed once under the root for as long as the interface is composed: work a feature starts by itself
     *  (the update check, the offer to link a computer, the first-run question). Draws its own dialogs. */
    @Composable fun Background() {}
}

/** Every feature object of the app, by class name. The shell looks each one up and skips a class that is not
 *  there, which is why the foundation runs before any screen exists. */
val FEATURE_CLASSES: List<String> = listOf(
    "org.sonora.personal.ui.home.HomeFeature",
    "org.sonora.personal.ui.songs.SongsFeature",
    "org.sonora.personal.ui.collections.CollectionsFeature",
    "org.sonora.personal.ui.detail.DetailFeature",
    "org.sonora.personal.ui.search.SearchFeature",
    "org.sonora.personal.ui.songmenu.SongMenuFeature",
    "org.sonora.personal.ui.casting.CastingFeature",
    "org.sonora.personal.ui.downloads.DownloadsFeature",
    "org.sonora.personal.ui.accounts.AccountsFeature",
    "org.sonora.personal.ui.servers.ServersFeature",
    "org.sonora.personal.ui.scrobbling.ScrobblingFeature",
    "org.sonora.personal.ui.desktop.DesktopFeature",
    "org.sonora.personal.ui.settings.SettingsFeature",
    "org.sonora.personal.ui.playbacksettings.PlaybackSettingsFeature",
    "org.sonora.personal.ui.themes.ThemesFeature",
    "org.sonora.personal.ui.language.LanguageFeature",
    "org.sonora.personal.ui.nowplaying.NowPlayingFeature",
    "org.sonora.personal.ui.lyrics.LyricsFeature",
    "org.sonora.personal.ui.local.LocalMusicFeature",
)
