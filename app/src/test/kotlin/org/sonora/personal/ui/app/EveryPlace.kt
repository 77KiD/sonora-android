package org.sonora.personal.ui.app

import androidx.compose.ui.unit.IntRect
import org.sonora.personal.Track
import org.sonora.personal.data.DetailRequest
import org.sonora.personal.data.Genre
import org.sonora.personal.data.Pin
import org.sonora.personal.data.Playlist
import org.sonora.personal.data.UiText
import org.sonora.personal.state.Destination
import org.sonora.personal.state.Overlay
import org.sonora.personal.state.Slot

/** One of every page and every overlay there is, for the tests that open them all. The `when`s below have no
 *  else branch, so a page or overlay added to Navigation.kt does not compile here until it is listed. */
object EveryPlace {
    val track = Track("t1", "A song", "An artist", "An album", "local", 180_000, "")
    val playlist = Playlist("youtube", "PL1", "A playlist", "Someone", "", false, "{}")

    val destinations: List<Destination> = listOf(
        Destination.Home,
        Destination.Search(),
        Destination.History,
        Destination.Songs,
        Destination.Favorites,
        Destination.Albums,
        Destination.Artists,
        Destination.Playlists,
        Destination.Detail(DetailRequest.Songs(UiText.Plain("Album"), "An album", "1 song", track, tracks = listOf(track))),
        Destination.Settings,
        Destination.Radio,
        Destination.Downloads,
        Destination.GenrePage(Genre("Chill", "{}")),
        Destination.Accounts,
        Destination.Scrobbling,
    )

    private val anchor = IntRect(10, 10, 60, 60)

    /** Every overlay but the two drawers, which the shell draws itself. */
    val featureOverlays: List<Overlay> = listOf(
        Overlay.TrackMenu(track, list = listOf(track)),
        Overlay.RemoveLocalSong(track),
        Overlay.EditTags(track),
        Overlay.LocalActions,
        Overlay.ExportM3u(playlist),
        Overlay.PickPlayer(track, listOf(track)),
        Overlay.CastTo(track, listOf(track)),
        Overlay.CastControls,
        Overlay.SpotifyDevices,
        Overlay.DownloadAll(listOf(track)),
        Overlay.RemoveStation(Track("st1", "A station", "", "", "radio", 0, "")),
        Overlay.PinMenu(Pin.playlist(playlist), anchor),
        Overlay.AccountMenu(anchor),
        Overlay.SpotifyClient,
        Overlay.ServerSignIn("jellyfin"),
        Overlay.ChooseLibraries("jellyfin"),
        Overlay.DeviceMenu(anchor),
        Overlay.DesktopActions,
        Overlay.ThemeOffer("https://example.org/theme.json"),
        Overlay.ThemeBrowser,
        Overlay.LanguagePicker,
        Overlay.UpdateCheck,
        Overlay.LyricServices,
    )

    val shellOverlays: List<Overlay> = listOf(Overlay.Sidebar, Overlay.Queue)

    val slots: List<Slot> = Slot.entries

    init {
        // Fails to compile when a page or overlay is added and not listed above; fails at once when one is
        // listed twice or left out.
        check(destinations.map { name(it) }.toSet().size == DESTINATION_COUNT)
        check((featureOverlays + shellOverlays).map { name(it) }.toSet().size == OVERLAY_COUNT)
    }

    private fun name(d: Destination): String = when (d) {
        Destination.Home -> "home"
        is Destination.Search -> "search"
        Destination.History -> "history"
        Destination.Songs -> "songs"
        Destination.Favorites -> "favorites"
        Destination.Albums -> "albums"
        Destination.Artists -> "artists"
        Destination.Playlists -> "playlists"
        is Destination.Detail -> "detail"
        Destination.Settings -> "settings"
        Destination.Radio -> "radio"
        Destination.Downloads -> "downloads"
        is Destination.GenrePage -> "genre"
        Destination.Accounts -> "accounts"
        Destination.Scrobbling -> "scrobbling"
    }
    private const val DESTINATION_COUNT = 15

    private fun name(o: Overlay): String = when (o) {
        Overlay.Sidebar -> "Sidebar"
        Overlay.Queue -> "Queue"
        is Overlay.TrackMenu -> "TrackMenu"
        is Overlay.RemoveLocalSong -> "RemoveLocalSong"
        is Overlay.EditTags -> "EditTags"
        Overlay.LocalActions -> "LocalActions"
        is Overlay.ExportM3u -> "ExportM3u"
        is Overlay.PickPlayer -> "PickPlayer"
        is Overlay.CastTo -> "CastTo"
        Overlay.CastControls -> "CastControls"
        Overlay.SpotifyDevices -> "SpotifyDevices"
        is Overlay.DownloadAll -> "DownloadAll"
        is Overlay.RemoveStation -> "RemoveStation"
        is Overlay.PinMenu -> "PinMenu"
        is Overlay.AccountMenu -> "AccountMenu"
        Overlay.SpotifyClient -> "SpotifyClient"
        is Overlay.ServerSignIn -> "ServerSignIn"
        is Overlay.ChooseLibraries -> "ChooseLibraries"
        is Overlay.DeviceMenu -> "DeviceMenu"
        Overlay.DesktopActions -> "DesktopActions"
        is Overlay.ThemeOffer -> "ThemeOffer"
        Overlay.ThemeBrowser -> "ThemeBrowser"
        Overlay.LanguagePicker -> "LanguagePicker"
        Overlay.UpdateCheck -> "UpdateCheck"
        Overlay.LyricServices -> "LyricServices"
    }
    private const val OVERLAY_COUNT = 25
}
