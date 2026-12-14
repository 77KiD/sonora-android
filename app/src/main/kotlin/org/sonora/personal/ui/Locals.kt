package org.sonora.personal.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.data.Container
import org.sonora.personal.data.Pref
import org.sonora.personal.data.UiText
import org.sonora.personal.data.resolve
import org.sonora.personal.state.AppActions
import org.sonora.personal.state.AppNavigator

val LocalContainer = staticCompositionLocalOf<Container> { error("no container") }
val LocalNavigator = staticCompositionLocalOf<AppNavigator> { error("no navigator") }
val LocalActions = staticCompositionLocalOf<AppActions> { error("no actions") }

/** How the window is laid out now. landscape = the old `landscape` field; pageWidth = pageWidth(): the page
 *  column's width (the display minus the open side panels). */
@Immutable data class WindowLayout(val landscape: Boolean, val pageWidth: Dp)
val LocalWindowLayout = compositionLocalOf { WindowLayout(false, 360.dp) }

/** The owner of the open page's (or overlay's) ViewModels: cleared when its NavEntry leaves the back stack. */
val LocalPageOwner = staticCompositionLocalOf<ViewModelStoreOwner> { error("no page owner") }
/** The activity: ViewModels that outlive a visit to a page (and a recreation). */
val LocalAppOwner = staticCompositionLocalOf<ViewModelStoreOwner> { error("no app owner") }

/** A ViewModel of the open page. `create` is called once per entry. */
@Composable
inline fun <reified VM : ViewModel> pageViewModel(key: String? = null, noinline create: (Container) -> VM): VM {
    val owner = LocalPageOwner.current
    val container = LocalContainer.current
    return remember(owner, key) { viewModelIn(owner, container, key, VM::class.java, create) }
}

/** A ViewModel that lives as long as the activity's ViewModelStore. */
@Composable
inline fun <reified VM : ViewModel> appViewModel(key: String? = null, noinline create: (Container) -> VM): VM {
    val owner = LocalAppOwner.current
    val container = LocalContainer.current
    return remember(owner, key) { viewModelIn(owner, container, key, VM::class.java, create) }
}

/** The ViewModel kept in the owner's store under the key, or under the class name; made by [make] when the
 *  store has none. This stands in for viewModel() of lifecycle-viewmodel-compose, which the app does not carry. */
@PublishedApi
internal fun <VM : ViewModel> viewModelIn(
    owner: ViewModelStoreOwner, container: Container, key: String?, type: Class<VM>, make: (Container) -> VM,
): VM {
    val factory = object : ViewModelProvider.Factory {
        // The store asks for the very class `make` makes, so the cast cannot fail.
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = make(container) as T
    }
    return ViewModelProvider(owner.viewModelStore, factory)[key ?: type.name, type]
}

/** The text as the window's resources give it, a language pack's words included. */
@Composable
@ReadOnlyComposable
fun UiText.resolve(): String {
    // Read as stringResource reads it, so that a change of configuration resolves the text again.
    LocalConfiguration.current
    return resolve(LocalContext.current.resources)
}

/** The stored value, followed for as long as the screen is started. */
@Composable
fun <T : Any> Pref<T>.collect(): State<T> = LocalContainer.current.settings.flow(this).collectAsStateWithLifecycle()
