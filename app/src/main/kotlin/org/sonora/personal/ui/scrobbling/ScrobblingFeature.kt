package org.sonora.personal.ui.scrobbling

import androidx.annotation.Keep
import androidx.compose.runtime.Composable
import kotlin.reflect.KClass
import org.sonora.personal.state.Destination
import org.sonora.personal.ui.Feature

/** The Scrobbling page with the link form of each service (main-3 §1.4, §1.5). */
@Keep
object ScrobblingFeature : Feature {
    override val pages: Set<KClass<out Destination>> = setOf(Destination.Scrobbling::class)

    @Composable
    override fun PageContent(destination: Destination) {
        if (destination is Destination.Scrobbling) ScrobblingPage()
    }
}
