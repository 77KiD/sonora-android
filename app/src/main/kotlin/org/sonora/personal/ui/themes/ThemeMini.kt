package org.sonora.personal.ui.themes

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.dp
import org.sonora.personal.ui.theme.AppPalette
import org.sonora.personal.ui.theme.SonoraTheme
import org.sonora.personal.ui.theme.paletteOf

/** ThemeMini: a miniature of the app in a theme's colours: sidebar, title, covers and the player bar. A family
 *  shows one slice per variant. The palettes are raw theme palettes; a missing key is grey. The border is the
 *  app's own TEXT (2dp) when [selected], else its BORDER (1dp). The miniature says nothing to accessibility:
 *  its card does. The caller gives the size (132x84dp on a card, the dialog's width x 120dp in the install
 *  dialog). */
@Composable
fun ThemeMini(palettes: List<Map<String, Int>>, selected: Boolean, modifier: Modifier = Modifier) {
    // Only the six keys the mock-up uses are read, each with the grey fallback of themeColor().
    val mocks = remember(palettes) { palettes.map { paletteOf(it, light = false) } }
    val app = SonoraTheme.palette
    val edge = if (selected) app.text else app.border
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val radius = 10.dp.toPx()
        val clip = Path().apply { addRoundRect(RoundRect(0f, 0f, w, h, CornerRadius(radius))) }
        val n = mocks.size
        clipPath(clip) {
            for (i in 0 until n) {
                clipRect(w * i / n, 0f, w * (i + 1) / n, h) { mock(mocks[i], w, h) }
            }
        }
        val stroke = (if (selected) 2.dp else 1.dp).toPx()
        drawRoundRect(
            edge,
            topLeft = Offset(stroke / 2, stroke / 2),
            size = Size(w - stroke, h - stroke),
            cornerRadius = CornerRadius(radius),
            style = Stroke(stroke),
        )
    }
}

/** bar(): a fully rounded bar. */
private fun DrawScope.bar(x: Float, y: Float, width: Float, height: Float, color: Color) {
    drawRoundRect(color, Offset(x, y), Size(width, height), CornerRadius(height / 2))
}

/** mock(): one mock-up of the app in one palette, over the whole w x h. */
private fun DrawScope.mock(m: AppPalette, w: Float, h: Float) {
    drawRect(m.background)
    drawRect(m.sidebar, Offset.Zero, Size(w * 0.26f, h))
    // The sidebar's lines are the muted text at alpha 0x99, whatever alpha the theme gave it.
    val lines = m.muted.copy(alpha = 0x99 / 255f)
    val line = 3.dp.toPx()
    bar(w * 0.05f, h * 0.14f, w * 0.14f, line, lines)
    bar(w * 0.05f, h * 0.25f, w * 0.1f, line, lines)
    bar(w * 0.05f, h * 0.36f, w * 0.1f, line, lines)
    val x = w * 0.32f
    bar(x, h * 0.14f, w * 0.22f, line, m.muted)
    val tile = h * 0.3f
    val gap = 5.dp.toPx()
    val corner = CornerRadius(3.dp.toPx())
    val tiles = listOf(m.primary, m.mutedBackground, m.mutedBackground)
    for (i in 0 until 3) {
        drawRoundRect(tiles[i], Offset(x + i * (tile + gap), h * 0.3f), Size(tile, tile), corner)
    }
    val pill = h * 0.14f
    bar(x, h * 0.72f, w - x - w * 0.05f, pill, m.card)
    drawCircle(m.primary, radius = pill * 0.22f, center = Offset(x + pill / 2 + 3.dp.toPx(), h * 0.72f + pill / 2))
}
