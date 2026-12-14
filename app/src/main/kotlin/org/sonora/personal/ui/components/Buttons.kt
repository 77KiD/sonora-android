package org.sonora.personal.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.SonoraTheme
import kotlin.math.max
import kotlin.math.roundToInt

/** A corner radius larger than any pill is tall, so both ends are half circles. */
private val PillShape = RoundedCornerShape(999.dp)

/** The app's text button: a filled pill for the main action, an outlined one otherwise. */
@Composable
fun Pill(
    text: String,
    primary: Boolean,
    modifier: Modifier = Modifier,
    textSize: Int = 13,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val palette = SonoraTheme.palette
    val style = remember(textSize) { AppType.text(textSize, semibold = true) }
    val outline = if (primary) Modifier else Modifier.border(1.dp, palette.border, PillShape)
    Box(
        modifier
            .background(if (primary) palette.primary else palette.card, PillShape)
            .then(outline)
            // The old pill was a plain shape: a press showed nothing, and a pill switched off looked the same.
            .clickable(interactionSource = null, indication = null, enabled = enabled, role = Role.Button,
                onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (primary) palette.onPrimary else palette.text, style = style,
            textAlign = TextAlign.Center)
    }
}

/** button(parent, label, action, primary): a 12sp Pill, 40dp high, 8dp top margin. */
@Composable
fun PillButton(@StringRes label: Int, primary: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Pill(stringResource(label), primary, modifier.padding(top = 8.dp).height(40.dp), textSize = 12,
        onClick = onClick)
}

/** rule(colour): a hairline across the whole width, at least one pixel thick. */
@Composable
fun Rule(modifier: Modifier = Modifier, color: Color = SonoraTheme.palette.border) {
    val thickness = with(LocalDensity.current) { max(1, (0.7f * density).roundToInt()).toDp() }
    Box(modifier.fillMaxWidth().height(thickness).background(color))
}
