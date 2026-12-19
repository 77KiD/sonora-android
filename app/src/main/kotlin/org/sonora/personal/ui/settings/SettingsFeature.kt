package org.sonora.personal.ui.settings

import androidx.annotation.Keep
import androidx.compose.runtime.Composable
import org.sonora.personal.state.Destination
import org.sonora.personal.ui.Feature

/** The Settings page: its tab strip and the General, Appearance and Lyrics tabs. The Playback tab's rows and the
 *  theme strip are slots other packages fill. */
@Keep
object SettingsFeature : Feature {
    override val pages = setOf(Destination.Settings::class)

    @Composable
    override fun PageContent(destination: Destination) {
        SettingsPage()
    }
}
