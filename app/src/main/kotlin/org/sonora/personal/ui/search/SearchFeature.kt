package org.sonora.personal.ui.search

import androidx.annotation.Keep
import androidx.compose.runtime.Composable
import kotlin.reflect.KClass
import org.sonora.personal.state.Destination
import org.sonora.personal.ui.Feature

/** The search page, with its source tiles and YouTube Music's moods and genres, and the page of one genre. */
@Keep
object SearchFeature : Feature {
    override val pages: Set<KClass<out Destination>> = setOf(Destination.Search::class, Destination.GenrePage::class)

    @Composable
    override fun PageContent(destination: Destination) {
        when (destination) {
            is Destination.Search -> SearchPage(destination)
            is Destination.GenrePage -> GenrePage(destination)
            else -> Unit
        }
    }
}
