package org.sonora.personal.ui.app

import android.content.res.Configuration
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import org.sonora.personal.data.Container
import org.sonora.personal.data.resolve
import org.sonora.personal.state.Destination
import org.sonora.personal.state.NavState
import org.sonora.personal.state.app.DefaultAppActions
import org.sonora.personal.state.app.NavViewModel
import org.sonora.personal.state.app.ShellViewModel
import org.sonora.personal.ui.LocalActions
import org.sonora.personal.ui.LocalAppOwner
import org.sonora.personal.ui.LocalContainer
import org.sonora.personal.ui.LocalNavigator
import org.sonora.personal.ui.LocalWindowLayout
import org.sonora.personal.ui.WindowLayout
import org.sonora.personal.ui.appViewModel
import org.sonora.personal.ui.theme.Dimens
import org.sonora.personal.ui.theme.SonoraTheme

/** The whole interface of the activity it is set in: the window's frame for the way the phone is held, the page,
 *  the dialogs and drawers that are up, the full screen player, the toasts, Back, and the work every feature
 *  starts by itself. Turning the phone recomposes it with another layout; nothing is built again by hand. */
@Composable
fun SonoraApp(container: Container) {
    val activity = LocalActivity.current as ComponentActivity
    val navigator = remember(activity, container) { NavViewModel.of(activity, container) }
    val actions = remember(container, navigator) { DefaultAppActions(container, navigator) }
    // A language pack installed or removed: every text is read again.
    val revision by container.strings.revision.collectAsStateWithLifecycle()
    CompositionLocalProvider(
        LocalContainer provides container,
        LocalAppOwner provides activity,
        LocalNavigator provides navigator,
        LocalActions provides actions,
    ) {
        val shell = appViewModel { ShellViewModel(it) }
        Toasts(container, activity)
        key(revision) {
            Frame(navigator, shell)
        }
    }
}

/** toast(): what the app has to say, shown with the window's own texts (a language pack's included), for as
 *  long as the window is started. */
@Composable
private fun Toasts(container: Container, activity: ComponentActivity) {
    LaunchedEffect(container, activity) {
        activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
            container.messages.toasts.collect { message ->
                val length = if (message.long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT
                Toast.makeText(activity, message.text.resolve(activity.resources), length).show()
            }
        }
    }
}

@Composable
private fun Frame(navigator: NavViewModel, shell: ShellViewModel) {
    val theme by shell.theme.collectAsStateWithLifecycle()
    val nav by navigator.state.collectAsStateWithLifecycle()
    val sideOpen by shell.sideOpen.collectAsStateWithLifecycle()
    val queueOpen by shell.queueOpen.collectAsStateWithLifecycle()
    val configuration = LocalConfiguration.current
    val landscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    // pageWidth(): the display less the sideways panels that are unfolded.
    val screen = configuration.screenWidthDp.dp
    val pageWidth = if (!landscape) screen else {
        screen - (if (sideOpen) Dimens.SideWidth else 0.dp) - (if (queueOpen) Dimens.QueueWidth else 0.dp)
    }
    val layout = remember(landscape, pageWidth) { WindowLayout(landscape, pageWidth) }
    val scopes = rememberEntryScopes(shell)
    val backgrounds = remember { backgroundKeys() }
    LaunchedEffect(nav, scopes) { scopes.keep(nav, backgrounds) }
    // The page stands in another place of each layout. It is moved there whole when the phone is turned, rather
    // than made again: a page made again would read its saved state (scroll place, typed text) before the one
    // it replaces had written it, and come back as it was some time before.
    val page = remember(scopes) {
        movableContentOf { now: NavState, modifier: Modifier -> PageHost(now, scopes, modifier) }
    }

    SonoraTheme(theme.palette) {
        CompositionLocalProvider(LocalWindowLayout provides layout) {
            SystemBars(landscape, nav.playerOpen)
            // onBackPressed: the dialog or drawer on top, the full screen player, then the pages; on the home
            // page with nothing over it Back leaves the window, and the song plays on. An overlay that draws
            // nothing while it waits does not count.
            val shown = nav.overlays.any { !it.quiet }
            BackHandler(shown || nav.playerOpen || nav.current.destination !is Destination.Home) {
                navigator.back()
            }
            Box(Modifier.fillMaxSize().background(SonoraTheme.palette.background)) {
                // The frame keeps clear of the bars, the cut-out and the keyboard, which pushes it up.
                val insets = WindowInsets.systemBars.union(WindowInsets.displayCutout).union(WindowInsets.ime)
                val clear = Modifier.fillMaxSize().windowInsetsPadding(insets)
                if (landscape) {
                    Sideways(nav, shell, page, sideOpen, queueOpen, clear)
                } else {
                    Upright(nav, shell, page, clear)
                }
                // A dialog or menu opened from the full screen player stands over it and is the first to go on
                // Back, as the topmost overlay is.
                PlayerHost(nav, scopes)
                OverlayHost(nav, scopes)
            }
            BackgroundHost(scopes)
        }
    }
}

/** buildLayout() upright: the title bar, the status line, the video, the page and the docked player. */
@Composable
private fun Upright(
    nav: NavState,
    shell: ShellViewModel,
    page: @Composable (NavState, Modifier) -> Unit,
    modifier: Modifier,
) {
    Column(modifier) {
        TitleBar(nav, shell)
        StatusLine(shell)
        VideoPanel()
        page(nav, Modifier.weight(1f).fillMaxWidth())
        MiniPlayer()
    }
}

/** buildLayout() sideways, as the desktop's library: the title bar; the sidebar, the page column and the queue
 *  side by side, each panel folded away by its key; the player bar under them. The YouTube picture sits atop
 *  the queue, or atop the page while the queue is folded, never in both. */
@Composable
private fun Sideways(
    nav: NavState,
    shell: ShellViewModel,
    page: @Composable (NavState, Modifier) -> Unit,
    sideOpen: Boolean,
    queueOpen: Boolean,
    modifier: Modifier,
) {
    Column(modifier) {
        TitleBar(nav, shell)
        Row(Modifier.weight(1f).fillMaxWidth()) {
            if (sideOpen) SidebarContent(logo = false)
            Column(Modifier.weight(1f).fillMaxHeight()) {
                StatusLine(shell)
                if (!queueOpen) VideoPanel()
                page(nav, Modifier.weight(1f).fillMaxWidth())
            }
            if (queueOpen) QueuePanel()
        }
        PlayerBar()
    }
}
