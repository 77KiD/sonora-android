package org.sonora.personal.ui.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import org.sonora.personal.state.Destination
import org.sonora.personal.state.Overlay
import org.sonora.personal.state.Slot
import org.sonora.personal.ui.Feature
import org.sonora.personal.ui.accounts.AccountsFeature
import org.sonora.personal.ui.casting.CastingFeature
import org.sonora.personal.ui.collections.CollectionsFeature
import org.sonora.personal.ui.desktop.DesktopFeature
import org.sonora.personal.ui.detail.DetailFeature
import org.sonora.personal.ui.downloads.DownloadsFeature
import org.sonora.personal.ui.home.HomeFeature
import org.sonora.personal.ui.language.LanguageFeature
import org.sonora.personal.ui.local.LocalMusicFeature
import org.sonora.personal.ui.lyrics.LyricsFeature
import org.sonora.personal.ui.nowplaying.NowPlayingFeature
import org.sonora.personal.ui.playbacksettings.PlaybackSettingsFeature
import org.sonora.personal.ui.scrobbling.ScrobblingFeature
import org.sonora.personal.ui.search.SearchFeature
import org.sonora.personal.ui.servers.ServersFeature
import org.sonora.personal.ui.settings.SettingsFeature
import org.sonora.personal.ui.songmenu.SongMenuFeature
import org.sonora.personal.ui.songs.SongsFeature
import org.sonora.personal.ui.themes.ThemesFeature

/** Every screen package's feature object. They are named here rather than looked up by class name, so the
 *  release build's shrinker sees them used and keeps them. */
object FeatureCatalog {
    /** The feature objects, in the order their Background work starts. */
    val all: List<Feature> = listOf(
        HomeFeature, SongsFeature, CollectionsFeature, DetailFeature, SearchFeature, SongMenuFeature,
        CastingFeature, DownloadsFeature, AccountsFeature, ServersFeature, ScrobblingFeature, DesktopFeature,
        SettingsFeature, PlaybackSettingsFeature, ThemesFeature, LanguageFeature, NowPlayingFeature,
        LyricsFeature, LocalMusicFeature,
    )

    /** The feature that draws [destination]; a unit test checks there is one for every page. */
    fun page(destination: Destination): Feature? = all.firstOrNull { destination::class in it.pages }

    /** The feature that draws [overlay]; a unit test checks there is one for every overlay but the shell's own. */
    fun overlay(overlay: Overlay): Feature? = all.firstOrNull { overlay::class in it.overlays }

    /** The feature that draws [slot]; a unit test checks there is one for every slot. */
    fun slot(slot: Slot): Feature? = all.firstOrNull { slot in it.slots }
}

/** The page under the title bar and status line, as its package draws it. */
@Composable
fun FeaturePage(destination: Destination) {
    FeatureCatalog.page(destination)?.PageContent(destination)
}

/** A dialog, menu or drawer, as its package draws it. Every overlay has a package (a unit test checks it); were
 *  one ever without, it is put away at once so it cannot hold Back. */
@Composable
fun FeatureOverlay(overlay: Overlay, dismiss: () -> Unit) {
    val feature = FeatureCatalog.overlay(overlay)
    if (feature != null) feature.OverlayContent(overlay, dismiss) else LaunchedEffect(overlay) { dismiss() }
}

/** A piece of interface one package owns and another one places (the full screen player, the lyrics view, the
 *  theme strip, the rows of the Playback tab). This is how the placing package draws it. */
@Composable
fun FeatureSlot(slot: Slot, modifier: Modifier = Modifier) {
    FeatureCatalog.slot(slot)?.SlotContent(slot, modifier)
}
