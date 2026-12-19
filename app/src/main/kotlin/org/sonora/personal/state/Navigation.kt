package org.sonora.personal.state

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.IntRect
import kotlinx.coroutines.flow.StateFlow
import org.sonora.personal.Track
import org.sonora.personal.data.DetailRequest
import org.sonora.personal.data.Genre
import org.sonora.personal.data.Pin
import org.sonora.personal.data.PlayerMode
import org.sonora.personal.data.Playlist

/** A page. id is the old page name, stored in view/last_page. */
@Immutable
sealed interface Destination {
    val id: String
    data object Home : Destination { override val id = "home" }
    /** query != null: put it in the search box and open the page (a Spotify track link from an intent). Nothing
     *  is searched until the listener presses Search: the old code only set the text. focus = true: the box
     *  takes the focus and the keyboard opens (openSearch(): the search key of the sideways title bar and the
     *  Search row of the sidebar, upright and sideways); every other way to the page (the genre page's crumb,
     *  back from a genre, the intent) opens it unfocused. */
    data class Search(val query: String? = null, val focus: Boolean = false) : Destination { override val id = "search" }
    data object History : Destination { override val id = "history" }
    data object Songs : Destination { override val id = "songs" }
    data object Favorites : Destination { override val id = "favorites" }
    data object Albums : Destination { override val id = "albums" }
    data object Artists : Destination { override val id = "artists" }
    data object Playlists : Destination { override val id = "playlists" }
    data class Detail(val request: DetailRequest) : Destination { override val id = "detail" }
    data object Settings : Destination { override val id = "settings" }
    data object Radio : Destination { override val id = "radio" }
    data object Downloads : Destination { override val id = "downloads" }
    data class GenrePage(val genre: Genre) : Destination { override val id = "genre" }
    data object Accounts : Destination { override val id = "accounts" }
    data object Scrobbling : Destination { override val id = "scrobbling" }

    companion object {
        /** REMEMBERED: the pages stored as last_page. */
        val REMEMBERED: Set<String> = setOf("home", "history", "songs", "favorites", "albums", "artists", "playlists")
        /** A stored page name; "explore" is Search, "subscriptions" is Artists; null for anything else. A detail
         *  or genre page has no stored form: it cannot be opened without what it shows. */
        fun of(id: String): Destination? = when (id) {
            "home" -> Home
            "search", "explore" -> Search()
            "history" -> History
            "songs" -> Songs
            "favorites" -> Favorites
            "albums" -> Albums
            "artists", "subscriptions" -> Artists
            "playlists" -> Playlists
            "settings" -> Settings
            "radio" -> Radio
            "downloads" -> Downloads
            "accounts" -> Accounts
            "scrobbling" -> Scrobbling
            else -> null
        }
    }
}

/** A dialog, menu or drawer that a package other than its owner can open. Owner in the comment.
 *  An overlay may be a pure action (it starts its work, shows what the spec shows, and dismisses itself). */
@Immutable
sealed interface Overlay {
    data object Sidebar : Overlay                                        // app-shell: navigation(), the portrait drawer
    data object Queue : Overlay                                          // app-shell: showQueue(), the portrait queue drawer
    /** song-menu. playlist = the open detail playlist (shownList). list = the songs the page offers for playing
     *  (the old `visible`): the opener passes the list its row stands in; the menu hands it on to PickPlayer and
     *  CastTo, which send the song AND the ones after it. */
    data class TrackMenu(val track: Track, val playlist: Playlist? = null, val list: List<Track> = emptyList()) : Overlay
    data class RemoveLocalSong(val track: Track) : Overlay               // local-music: the Remove dialog of the song menu
    data class EditTags(val track: Track) : Overlay                      // local-music
    data object LocalActions : Overlay                                   // local-music
    data class ExportM3u(val playlist: Playlist) : Overlay               // local-music (pure action)
    /** casting: pickPlayer(play). track == null = "Control another device" of the Jellyfin account actions
     *  (title R.string.remote_players, picking a player opens its remote). Otherwise "Play on": the song and the
     *  jellyfin songs after it in `list` (at most 100) are sent; a song that is not in `list` goes alone. */
    data class PickPlayer(val track: Track? = null, val list: List<Track> = emptyList()) : Overlay
    /** casting: cast(track) + castSend. From the song's place in `list` on, at most 50 songs that can be cast
     *  and are not stations; a station, or a song that is not in `list`, goes alone. */
    data class CastTo(val track: Track, val list: List<Track> = emptyList()) : Overlay
    data object CastControls : Overlay                                   // casting
    data object SpotifyDevices : Overlay                                 // casting
    data class DownloadAll(val tracks: List<Track>) : Overlay            // downloads-radio
    data class RemoveStation(val track: Track) : Overlay                 // downloads-radio (pure action): Radio.remove, the radio page follows
    data class PinMenu(val pin: Pin, val anchor: IntRect) : Overlay      // library-collections
    data class AccountMenu(val anchor: IntRect) : Overlay                // accounts
    data object SpotifyClient : Overlay                                  // accounts: the Spotify Client ID dialog
    data class ServerSignIn(val kind: String) : Overlay                  // server-login: jellyfin, plex, subsonic, tidal
    data class ChooseLibraries(val kind: String) : Overlay               // server-login
    data class DeviceMenu(val anchor: IntRect) : Overlay                 // desktop-link
    data object DesktopActions : Overlay                                 // desktop-link (the pairing dialog when not paired)
    data class ThemeOffer(val link: String) : Overlay                    // themes
    data object ThemeBrowser : Overlay                                   // themes: exploreThemes() (pure action)
    data object LanguagePicker : Overlay                                 // language-updates
    data object UpdateCheck : Overlay                                    // language-updates: checkUpdate(true)
    data object LyricServices : Overlay                                  // lyrics
}

/** A piece of interface one package owns and another one places. */
enum class Slot {
    NowPlaying,          // now-playing: the whole full screen player; placed by app-shell
    Lyrics,              // lyrics: the lyrics view; placed by now-playing
    ThemeStrip,          // themes: the strip of theme cards; placed by settings (Appearance)
    PlaybackSettings,    // settings-playback: the rows of the Playback tab; placed by settings
}

// A new NavEntry gets a new id every time, also when the same destination is opened again. A page's ViewModels
// and its saved UI state live exactly as long as its entry is `current` or in `below`.
@Immutable data class NavEntry(val id: Long, val destination: Destination)
// [quiet]: the overlay draws nothing while it waits (a connection, a list being read, songs being sent); Back
// passes it by.
@Immutable data class OverlayEntry(val id: Long, val overlay: Overlay, val quiet: Boolean = false)

@Immutable
data class NavState(
    val current: NavEntry,
    val below: List<NavEntry> = emptyList(),             // detailStack: detail pages under the current one, oldest first, at most 12
    val returnTo: Destination = Destination.Home,        // returnPage
    val accountsReturn: Destination = Destination.Home,  // accountsReturn
    val overlays: List<OverlayEntry> = emptyList(),      // oldest first; the last one is on top
    val playerOpen: Boolean = false,                     // the full screen player
) {
    val canGoBack: Boolean get() = current.destination.let {
        it is Destination.Detail || it is Destination.Accounts || it is Destination.Scrobbling }
}

interface AppNavigator {
    val state: StateFlow<NavState>
    /** open(next) and openDetail(...): the rules of main-2 §1.4 and §1.6. Clears the status line. A Detail opened
     *  from a Detail pushes the old one (max 12); from any other page it sets returnTo and clears the stack. */
    fun open(destination: Destination)
    /** goBack(): the title bar's back glyph. */
    fun goBack()
    /** onBackPressed (main-5 §4.3): topmost overlay, else full screen player, else detail / accounts / scrobbling
     *  go back, genre goes to search, any other page but home goes home. False = nothing to do: leave the app. */
    fun back(): Boolean
    fun show(overlay: Overlay)
    fun dismiss(id: Long)
    /** The overlay [id] draws nothing while it waits ([quiet] = true), or draws again. While it is quiet, Back
     *  goes to what is under it and the overlay waits on, as the old window's waiting steps were no dialogs and
     *  their answers came all the same. */
    fun quiet(id: Long, quiet: Boolean)
    /** openNowPlaying(): nothing with no song. A mode is first stored in view/wide_mode (the bar's lyrics key). */
    fun openPlayer(mode: PlayerMode? = null)
    fun closePlayer()
}
