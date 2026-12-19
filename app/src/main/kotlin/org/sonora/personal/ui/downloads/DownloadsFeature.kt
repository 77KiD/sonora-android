package org.sonora.personal.ui.downloads

import androidx.annotation.Keep
import androidx.compose.runtime.Composable
import kotlin.reflect.KClass
import org.sonora.personal.state.Destination
import org.sonora.personal.state.Overlay
import org.sonora.personal.ui.Feature

/** The songs kept on the phone and the Internet radio: the two pages, the "Download all" question and the song
 *  menu's "Remove the station" (main-2 §1.13, §1.15, §1.7). */
@Keep
object DownloadsFeature : Feature {
    override val pages: Set<KClass<out Destination>> =
        setOf(Destination.Downloads::class, Destination.Radio::class)

    override val overlays: Set<KClass<out Overlay>> =
        setOf(Overlay.DownloadAll::class, Overlay.RemoveStation::class)

    @Composable
    override fun PageContent(destination: Destination) {
        when (destination) {
            Destination.Downloads -> DownloadsPage()
            Destination.Radio -> RadioPage()
            else -> Unit
        }
    }

    @Composable
    override fun OverlayContent(overlay: Overlay, dismiss: () -> Unit) {
        when (overlay) {
            is Overlay.DownloadAll -> DownloadAllDialog(overlay.tracks, dismiss)
            is Overlay.RemoveStation -> RemoveStationAction(overlay.track, dismiss)
            else -> Unit
        }
    }
}
