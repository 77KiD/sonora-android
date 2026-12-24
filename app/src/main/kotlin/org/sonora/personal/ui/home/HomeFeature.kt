package org.sonora.personal.ui.home

import androidx.compose.runtime.Composable
import org.sonora.personal.state.Destination
import org.sonora.personal.ui.Feature

/** The Home page: the library's own home page, or a service's when that service alone is chosen. */
object HomeFeature : Feature {
    override val pages = setOf(Destination.Home::class)

    @Composable
    override fun PageContent(destination: Destination) {
        HomePage()
    }
}
