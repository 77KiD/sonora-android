package org.sonora.personal

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import kotlinx.coroutines.flow.MutableStateFlow

/** Only here until the first real Kotlin file is: proves that Kotlin, Compose and coroutines build beside the Java. */
internal object KotlinSmoke {
    val flow = MutableStateFlow(0)
    @Composable fun Hello() { Text(Track::class.java.simpleName) }
}
