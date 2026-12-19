package org.sonora.personal.ui.app

import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.sonora.personal.state.Destination
import org.sonora.personal.state.Overlay
import org.sonora.personal.state.Slot
import org.sonora.personal.ui.FEATURE_CLASSES
import org.sonora.personal.ui.Feature
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.SonoraTheme

// Once every screen package is merged, the lookup by name below may give way to the literal list:
//
//     val all: List<Feature> = listOf(
//         HomeFeature, SongsFeature, CollectionsFeature, DetailFeature, SearchFeature, SongMenuFeature,
//         CastingFeature, DownloadsFeature, AccountsFeature, ServersFeature, ScrobblingFeature, DesktopFeature,
//         SettingsFeature, PlaybackSettingsFeature, ThemesFeature, LanguageFeature, NowPlayingFeature,
//         LyricsFeature, LocalMusicFeature,
//     )

/** Every screen package's feature object, found by the names of FEATURE_CLASSES. A name whose class is not in
 *  the app is skipped, which is why the window runs before every screen exists. */
object FeatureCatalog {
    /** The feature objects there are, in the order FEATURE_CLASSES names them; looked up once. */
    val all: List<Feature> by lazy { FEATURE_CLASSES.mapNotNull(::load) }

    /** The feature that draws [destination], or null when no package offers it yet. */
    fun page(destination: Destination): Feature? = all.firstOrNull { destination::class in it.pages }

    /** The feature that draws [overlay], or null when no package offers it yet. */
    fun overlay(overlay: Overlay): Feature? = all.firstOrNull { overlay::class in it.overlays }

    /** The feature that draws [slot], or null when no package offers it yet. */
    fun slot(slot: Slot): Feature? = all.firstOrNull { slot in it.slots }

    private fun load(name: String): Feature? = try {
        Class.forName(name).getField("INSTANCE").get(null) as? Feature
    } catch (missing: ClassNotFoundException) {
        null
    } catch (broken: ReflectiveOperationException) {
        Log.w("Sonora", "feature $name: ${broken.javaClass.simpleName}")
        null
    }
}

/** The page under the title bar and status line, as its package draws it. */
@Composable
fun FeaturePage(destination: Destination) {
    val feature = FeatureCatalog.page(destination)
    if (feature != null) feature.PageContent(destination) else NotBuilt(nameOf(destination), Modifier.fillMaxSize())
}

/** A dialog, menu or drawer, as its package draws it. One nobody offers yet is a line on a card that any tap,
 *  or Back, puts away. */
@Composable
fun FeatureOverlay(overlay: Overlay, dismiss: () -> Unit) {
    val feature = FeatureCatalog.overlay(overlay)
    if (feature != null) {
        feature.OverlayContent(overlay, dismiss)
        return
    }
    Box(
        Modifier
            .fillMaxSize()
            .clickable(interactionSource = null, indication = null, onClick = dismiss),
        contentAlignment = Alignment.Center,
    ) {
        NotBuilt(nameOf(overlay), Modifier.background(SonoraTheme.palette.card, RoundedCornerShape(12.dp)))
    }
}

/** A piece of interface one package owns and another one places (the full screen player, the lyrics view, the
 *  theme strip, the rows of the Playback tab). This is how the placing package draws it. */
@Composable
fun FeatureSlot(slot: Slot, modifier: Modifier = Modifier) {
    val feature = FeatureCatalog.slot(slot)
    if (feature != null) feature.SlotContent(slot, modifier) else NotBuilt(slot.name, modifier.fillMaxWidth())
}

/** What stands where a screen package is still missing. It is never seen in a complete build, so its words
 *  are not a string resource. */
@Composable
private fun NotBuilt(name: String, modifier: Modifier) {
    Box(modifier) {
        Text("$name is not built yet", Modifier.padding(16.dp), color = SonoraTheme.palette.text, style = AppType.body)
    }
}

private fun nameOf(of: Any): String = of::class.simpleName ?: of.toString()
