package org.sonora.personal.data

import java.util.Locale

/** One key of the SharedPreferences file "view". T is String, Boolean, Int, Long or Set<String>. */
class Pref<T : Any>(val key: String, val default: T)

/** Every key of the file "view", with the default it is read with. */
object Prefs {
    val Theme = Pref("theme", "system")
    val StartPage = Pref("start_page", "home")              // "home" or "last"
    val LastPage = Pref("last_page", "home")
    val UpdateAuto = Pref("update_auto", true)
    val UpdatePreview = Pref("update_preview", false)
    val WaveLive = Pref("wave_live", false)
    val SideOpen = Pref("side_open", true)
    val QueueOpen = Pref("queue_open", true)
    val Backdrop = Pref("backdrop", true)
    val Wave = Pref("wave", true)
    val IdleHide = Pref("idle_hide", true)
    val WideMode = Pref("wide_mode", "queue")
    val LyricFollow = Pref("lyric_follow", true)
    val LyricTap = Pref("lyric_tap", true)
    val KaraokeLyrics = Pref("karaoke_lyrics", true)
    val LyricScale = Pref("lyric_scale", 100)                // read clamped to 70..150
    val RomanizedLyrics = Pref("romanized_lyrics", true)
    val RomanizedScripts = Pref("romanized_scripts", setOf("japanese", "chinese", "korean"))
    val TraditionalLyrics = Pref("traditional_lyrics", false) // absent = by locale: use traditionalLyrics() below
    val LyricServices = Pref("lyric_services", LYRIC_SERVICES.toSet())
    val KeepAwake = Pref("keep_awake", false)
    val StreamQuality = Pref("stream_quality", "lossless")
    val ServerFormat = Pref("server_format", "auto")
    val EqOn = Pref("eq_on", false)                          // written by Tuning.set
    val EqGains = Pref("eq_gains", "")                       // written by Tuning.set
    val ShowVideo = Pref("show_video", true)
    val Sponsorblock = Pref("sponsorblock", false)
    val DownloadWifi = Pref("download_wifi", false)
    val CacheLimit = Pref("cache_limit", 300)
    val Pins = Pref("pins", "")                              // JSON array, written only by PinsRepository
    val Language = Pref("language", "")                      // written only by StringsRepository
    val SongSort = Pref("song_sort", "default")
    val FavoriteSort = Pref("favorite_sort", "default")
    val DetailSort = Pref("detail_sort", "default")
    val DesktopNever = Pref("desktop_never", false)
    val DesktopFollow = Pref("desktop_follow", true)
    val DesktopFollowLast = Pref("desktop_follow_last", false)
    val LocalAsked = Pref("local_asked", false)
}

/** traditionalLyrics(), main-4 §1.12: the stored value, or by locale when the key is absent. Nothing stored,
 *  Simplified lyrics show in Traditional only to a listener who reads Traditional Chinese: language zh with the
 *  script Hant or the country TW, HK or MO. The old code asked the locale the window is shown in, which below
 *  Android 13 is the language chosen in the app and not the phone's: a caller with a window passes that one. */
fun SettingsRepository.traditionalLyrics(locale: Locale = Locale.getDefault()): Boolean {
    if (has(Prefs.TraditionalLyrics)) return get(Prefs.TraditionalLyrics)
    val hant = locale.script == "Hant" || locale.country in TraditionalCountries
    return locale.language == "zh" && hant
}

private val TraditionalCountries = setOf("TW", "HK", "MO")

/** lyricScale(): clamped to 70..150. */
fun SettingsRepository.lyricScale(): Int = get(Prefs.LyricScale).coerceIn(70, 150)
