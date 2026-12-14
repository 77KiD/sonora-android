package org.sonora.personal.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** The thirteen colours every screen is drawn with, named as the old fields were (BG, CARD, TEXT, ...). */
@Immutable
data class AppPalette(
    val background: Color,       // BG          key "background"
    val card: Color,             // CARD        key "secondary"
    val text: Color,             // TEXT        key "foreground"
    val muted: Color,            // MUTED       key "muted_foreground"
    val primary: Color,          // PRIMARY     key "primary"
    val onPrimary: Color,        // ON_PRIMARY  key "primary_foreground"
    val border: Color,           // BORDER      key "title_bar_border"
    val active: Color,           // ACTIVE      key "sidebar_accent"
    val sidebar: Color,          // SIDEBAR     key "sidebar"
    val rowActive: Color,        // ROW_ACTIVE  key "table_active"
    val rowBorder: Color,        // ROW_BORDER  key "table_row_border"
    val mutedBackground: Color,  // MUTED_BG    key "muted"
    val progress: Color,         // PROGRESS    key "progress_bar"
    val light: Boolean,          // lightTheme: Themes.light(background), worked out by the data layer
    val night: Boolean = false,  // true only inside the full screen player (the old Glyph.night)
)

/** A missing key is android.graphics.Color.GRAY, as themeColor() answered. */
fun paletteOf(colors: Map<String, Int>, light: Boolean): AppPalette {
    fun colour(key: String): Color = Color(colors[key] ?: android.graphics.Color.GRAY)
    return AppPalette(
        background = colour("background"),
        card = colour("secondary"),
        text = colour("foreground"),
        muted = colour("muted_foreground"),
        primary = colour("primary"),
        onPrimary = colour("primary_foreground"),
        border = colour("title_bar_border"),
        active = colour("sidebar_accent"),
        sidebar = colour("sidebar"),
        rowActive = colour("table_active"),
        rowBorder = colour("table_row_border"),
        mutedBackground = colour("muted"),
        progress = colour("progress_bar"),
        light = light,
    )
}

/** The full screen player ignores the theme: text = Color.White, muted = NightMuted, night = true, the rest of [base]. */
fun nightPalette(base: AppPalette): AppPalette = base.copy(text = Color.White, muted = NightMuted, night = true)

val NightMuted = Color(0xB3FFFFFF)        // NIGHT_MUTED
val NightDim = Color(0x55FFFFFF)          // lyricDim() inside the player
val LocalPalette = staticCompositionLocalOf<AppPalette> { error("SonoraTheme is missing") }
