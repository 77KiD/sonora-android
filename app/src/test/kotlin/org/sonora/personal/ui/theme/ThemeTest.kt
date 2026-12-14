package org.sonora.personal.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.sonora.personal.R

class ThemeTest {
    private val colours = mapOf(
        "background" to 0xff101010.toInt(), "secondary" to 0xff202020.toInt(), "foreground" to 0xfff0f0f0.toInt(),
        "muted_foreground" to 0xff909090.toInt(), "primary" to 0xff3366ff.toInt(), "primary_foreground" to 0xffffffff.toInt(),
        "title_bar_border" to 0xff303030.toInt(), "sidebar_accent" to 0xff404040.toInt(), "sidebar" to 0xff181818.toInt(),
        "table_active" to 0xff252525.toInt(), "table_row_border" to 0xff2a2a2a.toInt(), "muted" to 0xff282828.toInt(),
    )

    @Test fun aPaletteIsReadByTheKeysOfATheme() {
        val palette = paletteOf(colours, light = false)
        assertEquals(Color(0xff101010), palette.background)
        assertEquals(Color(0xff202020), palette.card)
        assertEquals(Color(0xfff0f0f0), palette.text)
        assertEquals(Color(0xff909090), palette.muted)
        assertEquals(Color(0xff3366ff), palette.primary)
        assertEquals(Color(0xffffffff), palette.onPrimary)
        assertEquals(Color(0xff303030), palette.border)
        assertEquals(Color(0xff404040), palette.active)
        assertEquals(Color(0xff181818), palette.sidebar)
        assertEquals(Color(0xff252525), palette.rowActive)
        assertEquals(Color(0xff2a2a2a), palette.rowBorder)
        assertEquals(Color(0xff282828), palette.mutedBackground)
        assertFalse(palette.light)
        assertFalse(palette.night)
    }

    @Test fun aMissingColourIsGrey() {
        assertEquals(Color(0xff888888), paletteOf(colours, light = false).progress)
    }

    @Test fun thePlayerKeepsThePaletteButDrawsLight() {
        val base = paletteOf(colours, light = true)
        val night = nightPalette(base)
        assertEquals(Color.White, night.text)
        assertEquals(Color(0xB3FFFFFF), night.muted)
        assertTrue(night.night)
        assertEquals(base.copy(text = night.text, muted = night.muted, night = true), night)
    }

    @Test fun materialWidgetsTakeThePalette() {
        val palette = paletteOf(colours, light = false)
        val scheme = colorSchemeOf(palette)
        assertEquals(palette.primary, scheme.primary)
        assertEquals(palette.primary, scheme.secondary)
        assertEquals(palette.onPrimary, scheme.onSecondary)
        assertEquals(palette.active, scheme.tertiaryContainer)
        assertEquals(palette.progress, scheme.tertiary)
        assertEquals(palette.background, scheme.surface)
        assertEquals(palette.text, scheme.onSurface)
        assertEquals(palette.card, scheme.surfaceContainerHigh)
        assertEquals(palette.mutedBackground, scheme.surfaceVariant)
        assertEquals(palette.muted, scheme.onSurfaceVariant)
        assertEquals(palette.border, scheme.outline)
        assertEquals(palette.rowBorder, scheme.outlineVariant)
        assertEquals(Color.Transparent, scheme.surfaceTint)
        assertEquals(Color.Black, scheme.scrim)
    }

    @Test fun aBrandHasItsColourAndItsMark() {
        assertEquals(Color(0xff1ed760), brandColor("spotify", Color.White))
        assertEquals(Color.White, brandColor("tidal", Color.White))
        assertEquals(Color.White, brandColor("local", Color.White))
        assertEquals(R.drawable.up_tidal, brandMark("tidal"))
        assertEquals(R.drawable.up_monitor, brandMark("desktop"))
        assertEquals(R.drawable.up_music, brandMark("local"))
        assertEquals(R.string.radio, sourceLabel("radio"))
        assertEquals(R.string.all_sources, sourceLabel("all"))
        assertEquals(R.string.all_sources, sourceLabel("desktop"))
    }

    @Test fun everyStyleIsInter() {
        assertEquals(Inter, AppType.text(11).fontFamily)
        assertEquals(Inter, SonoraTypography.bodyLarge.fontFamily)
        assertEquals(Inter, SonoraTypography.labelSmall.fontFamily)
        assertEquals(false, AppType.body.platformStyle?.paragraphStyle?.includeFontPadding)
        assertEquals(false, SonoraTypography.titleMedium.platformStyle?.paragraphStyle?.includeFontPadding)
    }
}
