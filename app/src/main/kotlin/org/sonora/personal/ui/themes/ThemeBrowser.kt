package org.sonora.personal.ui.themes

import android.annotation.SuppressLint
import android.os.Build
import android.view.ContextThemeWrapper
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsetsController
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.R
import org.sonora.personal.state.Overlay
import org.sonora.personal.state.themes.ThemeRoute
import org.sonora.personal.state.themes.ThemesViewModel
import org.sonora.personal.ui.LocalActions
import org.sonora.personal.ui.LocalNavigator
import org.sonora.personal.ui.components.Glyph
import org.sonora.personal.ui.components.Rule
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.SonoraTheme

/** The community themes page (THEMES_URL, as the settings package also names it). */
internal const val THEMES_URL = "https://sonorahq.org/themes"

/** exploreThemes(): the community themes page inside Sonora, full screen; its install buttons are theme links,
 *  which Sonora takes itself (route). Shown while [ThemesViewModel.browserOpen] is true. The close key and Back
 *  put it away; there is no going back through the page's own history, and no error page. */
@Composable
fun ThemeBrowser(vm: ThemesViewModel) {
    val open by vm.browserOpen.collectAsStateWithLifecycle()
    if (!open) return
    // The old dialog belonged to the activity's window: when the window was made again (dark mode, language) it
    // was gone and themeBrowser was null in the new activity. The browser is put away with the window here too.
    DisposableEffect(vm) { onDispose { vm.browserClosed() } }
    Dialog(
        onDismissRequest = vm::browserClosed,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        BrowserWindow(vm)
    }
}

@Composable
private fun BrowserWindow(vm: ThemesViewModel) {
    val palette = SonoraTheme.palette
    val navigator by rememberUpdatedState(LocalNavigator.current)
    val actions by rememberUpdatedState(LocalActions.current)
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
    LaunchedEffect(window, palette.background, palette.light) {
        if (window != null) paint(window, palette.background.toArgb(), palette.light)
    }
    // The loading bar goes when the first page has been drawn and does not come back.
    var loading by remember { mutableStateOf(true) }
    Column(
        Modifier
            .fillMaxSize()
            .background(palette.background)
            .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout)),
    ) {
        Row(
            Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Glyph("close", R.string.close_video, onClick = vm::browserClosed)
            Text(
                stringResource(R.string.community_themes),
                Modifier.weight(1f).padding(start = 6.dp),
                color = palette.text,
                style = AppType.text(15, semibold = true),
            )
            Glyph("external", R.string.open_in_browser) { actions.openUrl(THEMES_URL) }
        }
        Rule(color = palette.border)
        if (loading) {
            LinearProgressIndicator(
                Modifier.fillMaxWidth().height(3.dp),
                color = palette.primary,
                // The platform's bar showed its track in the same colour at the disabled alpha.
                trackColor = palette.primary.copy(alpha = 0.3f),
                strokeCap = StrokeCap.Butt,
                gapSize = 0.dp,
            )
        }
        val background = palette.background.toArgb()
        val light = palette.light
        AndroidView(
            factory = { context ->
                // The old dialog had the platform's light theme on a light theme and its dark one otherwise; the
                // WebView takes the page's light or dark look (prefers-color-scheme) from the theme it is made in.
                val themed = ContextThemeWrapper(
                    context,
                    if (light) android.R.style.Theme_DeviceDefault_Light_NoActionBar else android.R.style.Theme_DeviceDefault_NoActionBar,
                )
                @SuppressLint("SetJavaScriptEnabled")
                val web = WebView(themed)
                web.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                web.settings.javaScriptEnabled = true
                web.settings.domStorageEnabled = true
                web.setBackgroundColor(background)
                web.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val address = request.url
                        return when (val route = vm.route(address.toString(), address.scheme, address.host)) {
                            is ThemeRoute.Offer -> {
                                navigator.show(Overlay.ThemeOffer(route.link))
                                true
                            }
                            ThemeRoute.Stay -> false
                            is ThemeRoute.Outside -> {
                                actions.openUrl(route.address)
                                true
                            }
                        }
                    }

                    override fun onPageFinished(view: WebView, url: String?) {
                        loading = false
                    }
                }
                web.loadUrl(THEMES_URL)
                web
            },
            modifier = Modifier.fillMaxWidth().weight(1f),
            update = { it.setBackgroundColor(palette.background.toArgb()) },
            onRelease = { web ->
                web.stopLoading()
                web.destroy()
            },
        )
    }
}

/** The browser's window: the whole screen, its bars in the theme's background with light icons on a light
 *  theme (from Android 11), as the old dialog's window was painted. */
private fun paint(window: Window, background: Int, light: Boolean) {
    window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    @Suppress("DEPRECATION")
    window.statusBarColor = background
    @Suppress("DEPRECATION")
    window.navigationBarColor = background
    if (Build.VERSION.SDK_INT >= 30) {
        val bars = window.insetsController ?: return
        val flags = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        bars.setSystemBarsAppearance(if (light) flags else 0, flags)
    }
}
