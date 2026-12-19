package org.sonora.personal.ui.songs

import androidx.annotation.Keep
import androidx.compose.runtime.Composable
import kotlin.reflect.KClass
import org.sonora.personal.state.Destination
import org.sonora.personal.ui.Feature

/** The library's song lists: the history, every song, and the favorites (main-1 §1.7). */
@Keep
object SongsFeature : Feature {
    override val pages: Set<KClass<out Destination>> =
        setOf(Destination.History::class, Destination.Songs::class, Destination.Favorites::class)

    @Composable
    override fun PageContent(destination: Destination) {
        when (destination) {
            Destination.History -> HistoryPage()
            Destination.Songs -> SongsPage()
            Destination.Favorites -> FavoritesPage()
            else -> Unit
        }
    }
}
