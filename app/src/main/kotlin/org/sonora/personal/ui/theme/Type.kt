package org.sonora.personal.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import org.sonora.personal.R

val Inter = FontFamily(Font(R.font.inter_regular, FontWeight.Normal), Font(R.font.inter_semibold, FontWeight.SemiBold))

/** The old text() switched the font padding off on every TextView; every style here does the same. */
private val NoFontPadding = PlatformTextStyle(includeFontPadding = false)

object AppType {
    /** The old text(String, sp, colour) and its interBold twin: Inter, includeFontPadding off, colour left to the caller. */
    fun text(size: Int, semibold: Boolean = false): TextStyle = TextStyle(
        fontFamily = Inter,
        fontWeight = if (semibold) FontWeight.SemiBold else FontWeight.Normal,
        fontSize = size.sp,
        platformStyle = NoFontPadding,
    )

    val pageTitle: TextStyle = text(26, semibold = true)       // 26sp semibold   (pageTitle)
    val sectionTitle: TextStyle = text(19, semibold = true)    // 19sp semibold   (sectionTitle)
    val body: TextStyle = text(14)                             // 14sp
    val small: TextStyle = text(12)                            // 12sp
    val pill: TextStyle = text(13, semibold = true)            // 13sp semibold
}

private fun TextStyle.inter(): TextStyle = copy(fontFamily = Inter, platformStyle = NoFontPadding)

/** Material's Typography with every style's fontFamily = Inter and includeFontPadding off. */
val SonoraTypography: Typography = Typography().let { material ->
    Typography(
        displayLarge = material.displayLarge.inter(),
        displayMedium = material.displayMedium.inter(),
        displaySmall = material.displaySmall.inter(),
        headlineLarge = material.headlineLarge.inter(),
        headlineMedium = material.headlineMedium.inter(),
        headlineSmall = material.headlineSmall.inter(),
        titleLarge = material.titleLarge.inter(),
        titleMedium = material.titleMedium.inter(),
        titleSmall = material.titleSmall.inter(),
        bodyLarge = material.bodyLarge.inter(),
        bodyMedium = material.bodyMedium.inter(),
        bodySmall = material.bodySmall.inter(),
        labelLarge = material.labelLarge.inter(),
        labelMedium = material.labelMedium.inter(),
        labelSmall = material.labelSmall.inter(),
    )
}
