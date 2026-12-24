package org.sonora.personal.ui.app

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.toArgb
import androidx.core.view.WindowCompat
import org.sonora.personal.ui.theme.SonoraTheme

/** applyPalette()'s painting half and systemBars(show). The window is the theme's background and the status
 *  and navigation bars show it: the frame of the window runs under them in that colour, a drawer runs under
 *  them in its own, and the full screen player in its picture, so the bars themselves are clear. Their icons
 *  are dark on a light theme and light on a dark one and over the player. Sideways the bars are hidden, player
 *  or not, and a swipe shows them for a moment; upright they are always shown. Below Android 11 nothing is
 *  hidden. */
@Composable
fun SystemBars(landscape: Boolean, playerOpen: Boolean) {
    val window = LocalActivity.current?.window ?: return
    val palette = SonoraTheme.palette
    DisposableEffect(window) {
        // The window lays itself out under the bars and the keyboard; the frame keeps clear of them by their
        // insets, as the old root's padding did.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        @Suppress("DEPRECATION")
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        onDispose {}
    }
    LaunchedEffect(window, palette.background, palette.light, playerOpen) {
        paint(window, palette.background.toArgb(), palette.light && !playerOpen)
    }
    LaunchedEffect(window, landscape) {
        show(window, !landscape)
    }
}

private fun paint(window: Window, background: Int, light: Boolean) {
    window.setBackgroundDrawable(ColorDrawable(background))
    @Suppress("DEPRECATION")
    window.statusBarColor = Color.TRANSPARENT
    @Suppress("DEPRECATION")
    window.navigationBarColor = Color.TRANSPARENT
    // No veil over clear bars: what runs under them is already in the theme's colours.
    if (Build.VERSION.SDK_INT >= 29) {
        window.isStatusBarContrastEnforced = false
        window.isNavigationBarContrastEnforced = false
    }
    val bars = WindowCompat.getInsetsController(window, window.decorView)
    bars.isAppearanceLightStatusBars = light
    bars.isAppearanceLightNavigationBars = light
}

/** systemBars(show): sideways the picture reaches under the camera too, as it does with the phone upright. */
private fun show(window: Window, visible: Boolean) {
    if (Build.VERSION.SDK_INT < 30) return
    val attributes = window.attributes
    attributes.layoutInDisplayCutoutMode = if (visible) {
        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
    } else {
        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
    }
    window.attributes = attributes
    val bars = window.insetsController ?: return
    if (visible) {
        bars.show(WindowInsets.Type.systemBars())
    } else {
        bars.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(WindowInsets.Type.systemBars())
    }
}
