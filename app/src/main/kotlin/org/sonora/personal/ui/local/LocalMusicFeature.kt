package org.sonora.personal.ui.local

import androidx.annotation.Keep
import androidx.compose.runtime.Composable
import kotlin.reflect.KClass
import org.sonora.personal.state.Overlay
import org.sonora.personal.ui.Feature

/** The phone's own music: the "Local music" chooser, the Remove dialog of a song, the tag editor, the M3U export
 *  and the first-run question (main-5 §1.10, §1.11; main-3 §1.12; main-2 §1.7). */
@Keep
object LocalMusicFeature : Feature {
    override val overlays: Set<KClass<out Overlay>> = setOf(
        Overlay.RemoveLocalSong::class,
        Overlay.EditTags::class,
        Overlay.LocalActions::class,
        Overlay.ExportM3u::class,
    )

    @Composable
    override fun OverlayContent(overlay: Overlay, dismiss: () -> Unit) {
        when (overlay) {
            is Overlay.RemoveLocalSong -> RemoveLocalSongDialog(overlay.track, dismiss)
            is Overlay.EditTags -> EditTagsDialog(overlay.track, dismiss)
            Overlay.LocalActions -> LocalActionsDialog(dismiss)
            is Overlay.ExportM3u -> ExportM3uAction(overlay.playlist, dismiss)
            else -> Unit
        }
    }

    @Composable
    override fun Background() {
        LocalMusicBackground()
    }
}
