package org.sonora.personal.ui.lyrics

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import org.sonora.personal.R
import org.sonora.personal.data.LYRIC_SERVICE_NAMES
import org.sonora.personal.data.plain
import org.sonora.personal.data.text
import org.sonora.personal.state.lyrics.LyricsViewModel
import org.sonora.personal.ui.appViewModel
import org.sonora.personal.ui.components.MultiChoiceDialog

/** chooseLyricServices(), main-5 §1.8: the five lyric services, ticked as they are left on. Save stores the ones
 *  ticked (none at all is allowed) and drops the lyrics held, which were read from the services as they were;
 *  Cancel stores nothing. The Settings row follows the stored choice by itself. */
@Composable
internal fun LyricServicesDialog(dismiss: () -> Unit) {
    val vm = appViewModel { LyricsViewModel(it) }
    val checked = remember { vm.servicesOn() }
    // The services' own names, never translated.
    val labels = remember { LYRIC_SERVICE_NAMES.map { plain(it) } }
    MultiChoiceDialog(
        title = text(R.string.lyric_catalogues),
        labels = labels,
        checked = checked,
        onDismiss = dismiss,
        onDone = { picked -> vm.saveServices(picked) },
    )
}
