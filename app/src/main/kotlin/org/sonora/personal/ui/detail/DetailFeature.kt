package org.sonora.personal.ui.detail

import androidx.annotation.Keep
import androidx.compose.runtime.Composable
import kotlin.reflect.KClass
import org.sonora.personal.state.Destination
import org.sonora.personal.ui.Feature

/** The detail page: a playlist, an album, an artist, or songs handed over by another page (main-1 §1.7,
 *  main-2 §1.4, §1.5, main-4 §1.15). */
@Keep
object DetailFeature : Feature {
    override val pages: Set<KClass<out Destination>> = setOf(Destination.Detail::class)

    @Composable
    override fun PageContent(destination: Destination) {
        if (destination is Destination.Detail) DetailPage(destination.request)
    }
}
