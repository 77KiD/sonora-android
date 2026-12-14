package org.sonora.personal.ui.theme

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.ui.graphics.Color
import org.sonora.personal.R

/** youtube 0xffff0033, spotify 0xff1ed760, applemusic 0xfffa243c, deezer 0xffa238ff, jellyfin 0xffaa5cc3,
 *  plex 0xffe5a00d, subsonic 0xffff9a07, anything else [fallback] (the old code used TEXT). */
fun brandColor(source: String, fallback: Color): Color = when (source) {
    "youtube" -> Color(0xffff0033)
    "spotify" -> Color(0xff1ed760)
    "applemusic" -> Color(0xfffa243c)
    "deezer" -> Color(0xffa238ff)
    "jellyfin" -> Color(0xffaa5cc3)
    "plex" -> Color(0xffe5a00d)
    "subsonic" -> Color(0xffff9a07)
    else -> fallback
}

/** brandMark(kind), main-3 §1.2: a service's mark; the paired computer is a monitor, anything else the note. */
@DrawableRes
fun brandMark(source: String): Int = when (source) {
    "youtube" -> R.drawable.up_youtubemusic
    "spotify" -> R.drawable.up_spotify
    "applemusic" -> R.drawable.up_applemusic
    "tidal" -> R.drawable.up_tidal
    "deezer" -> R.drawable.up_deezer
    "jellyfin" -> R.drawable.up_jellyfin
    "plex" -> R.drawable.up_plex
    "subsonic" -> R.drawable.up_subsonic
    "desktop" -> R.drawable.up_monitor
    else -> R.drawable.up_music
}

/** sourceLabel(id), main-2 §1.21: a source's name; anything unknown, "all" included, reads "All sources". */
@StringRes
fun sourceLabel(source: String): Int = when (source) {
    "spotify" -> R.string.spotify
    "youtube" -> R.string.youtube
    "local" -> R.string.local
    "applemusic" -> R.string.applemusic
    "deezer" -> R.string.deezer
    "tidal" -> R.string.tidal
    "jellyfin" -> R.string.jellyfin
    "plex" -> R.string.plex
    "subsonic" -> R.string.subsonic
    "radio" -> R.string.radio
    else -> R.string.all_sources
}
