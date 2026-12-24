package org.sonora.personal.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color

object SonoraTheme {
    val palette: AppPalette
        @Composable @ReadOnlyComposable get() = LocalPalette.current
}

/** Provides LocalPalette, MaterialTheme(colorSchemeOf(palette), SonoraTypography), LocalContentColor = palette.text
 *  and LocalTextStyle = AppType.body. */
@Composable
fun SonoraTheme(palette: AppPalette, content: @Composable () -> Unit) {
    val scheme = remember(palette) { colorSchemeOf(palette) }
    CompositionLocalProvider(LocalPalette provides palette) {
        MaterialTheme(colorScheme = scheme, typography = SonoraTypography) {
            // MaterialTheme sets a text style of its own, so the app's is given inside it.
            CompositionLocalProvider(
                LocalContentColor provides palette.text,
                LocalTextStyle provides AppType.body,
                content = content,
            )
        }
    }
}

/** The same with nightPalette(current): wrap the full screen player in it. */
@Composable
fun NightTheme(content: @Composable () -> Unit) {
    val base = SonoraTheme.palette
    SonoraTheme(remember(base) { nightPalette(base) }, content)
}

/** The Material scheme exists so that Material's own widgets (switches, sliders, text fields, ripples, dialog
 *  surfaces) fit the palette without colours at every call. */
fun colorSchemeOf(palette: AppPalette): ColorScheme {
    // The error colours are the only ones left as Material has them, for a light or a dark theme.
    val material = if (palette.light) lightColorScheme() else darkColorScheme()
    return material.copy(
        primary = palette.primary,
        secondary = palette.primary,
        inversePrimary = palette.primary,
        onPrimary = palette.onPrimary,
        onSecondary = palette.onPrimary,
        primaryContainer = palette.active,
        secondaryContainer = palette.active,
        tertiaryContainer = palette.active,
        onPrimaryContainer = palette.text,
        onSecondaryContainer = palette.text,
        onTertiaryContainer = palette.text,
        tertiary = palette.progress,
        onTertiary = palette.background,
        background = palette.background,
        surface = palette.background,
        surfaceDim = palette.background,
        surfaceContainerLowest = palette.background,
        onBackground = palette.text,
        onSurface = palette.text,
        inverseSurface = palette.text,
        surfaceContainerLow = palette.card,
        surfaceContainer = palette.card,
        surfaceContainerHigh = palette.card,
        surfaceBright = palette.card,
        surfaceVariant = palette.mutedBackground,
        surfaceContainerHighest = palette.mutedBackground,
        onSurfaceVariant = palette.muted,
        inverseOnSurface = palette.background,
        outline = palette.border,
        outlineVariant = palette.rowBorder,
        // No tonal tint on raised surfaces: a card is the palette's colour and nothing else.
        surfaceTint = Color.Transparent,
        scrim = Color.Black,
    )
}
