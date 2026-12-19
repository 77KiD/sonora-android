package org.sonora.personal.ui.nowplaying

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale

/** The shade over the picture: 0x99000000 to 0xC0000000, top to bottom upright, left to right sideways. */
private val ShadeColours = listOf(Color(0x99000000), Color(0xC0000000))
private val UprightShade = Brush.verticalGradient(ShadeColours)
private val SidewaysShade = Brush.horizontalGradient(ShadeColours)

/** wideBackdrop and the shade: the cover, blurred and darkened, fills the background as on the desktop. With no
 *  [picture] (none yet, none for this song, or the setting off) only the shade lies on the black. */
@Composable
internal fun Backdrop(picture: Bitmap?, landscape: Boolean, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize()) {
        if (picture != null) {
            val image = remember(picture) { picture.asImageBitmap() }
            Image(image, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        Box(Modifier.fillMaxSize().background(if (landscape) SidewaysShade else UprightShade))
    }
}
