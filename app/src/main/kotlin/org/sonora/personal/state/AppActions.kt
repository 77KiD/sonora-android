package org.sonora.personal.state

import androidx.annotation.StringRes
import kotlinx.coroutines.flow.StateFlow
import org.sonora.personal.Track
import org.sonora.personal.data.Outcome
import org.sonora.personal.data.Pin
import org.sonora.personal.data.Playlist
import org.sonora.personal.data.PlaylistsRepository

/** Behaviour every screen shares, with the toasts, checks and permission requests the specs attach to it. */
interface AppActions {
    /** play(int) on an ordinary page (main-2 §1.6): nothing for an index outside the list; toast R.string.login
     *  and nothing else when the song's service is signed out; else requestNotificationPermission() and
     *  PlaybackRepository.play(list, index). (The search page calls radio(), the home Songs deck calls
     *  PlaybackRepository.play directly: the old code did neither check there.) */
    fun play(tracks: List<Track>, index: Int)
    /** playAll(list, shuffled), main-1 §1.9. */
    fun playAll(tracks: List<Track>, shuffled: Boolean)
    /** radio(track, fallback): toast R.string.login when the song's service is signed out; else
     *  requestNotificationPermission() and PlaybackRepository.radio(track, rest) where rest = fallback without the
     *  song itself and without songs of signed-out services (search results, home cards, shortcuts). */
    fun radio(track: Track, fallback: List<Track>)
    /** Song menu item 2: requestNotificationPermission(), enqueue, toast R.string.added_queue. */
    fun enqueue(track: Track)
    fun toggleFavorite(track: Track)
    /** download(list): the Wi-Fi-only check and the toasts of main-2 §1.13. */
    fun download(tracks: List<Track>)
    /** downloadAll(list): shows Overlay.DownloadAll. */
    fun downloadAll(tracks: List<Track>)
    /** loadPlaylist(card): opens the accounts page when that service is signed out, else the detail page. */
    fun openPlaylist(playlist: Playlist)
    /** goAlbum(track): status line "loading", then the album's detail page, or libraryAlbum(track). */
    fun goAlbum(track: Track)
    /** libraryAlbum(track): the library's part of the album, or toast R.string.catalog_none. */
    fun libraryAlbum(track: Track)
    /** goArtist(track), main-2 §1.4 c. */
    fun goArtist(track: Track)
    /** openPin(pin), main-4 §1.17.3. */
    fun openPin(pin: Pin)
    /** togglePin(pin): stores and toasts (short) R.string.pinned_toast / R.string.unpinned_toast, each with the
     *  pin's title as its argument. */
    fun togglePin(pin: Pin)
    /** playlistJob(job, done, after): runs the change, toasts `done` or the failure, then runs `after` on success. */
    fun playlistJob(@StringRes done: Int, after: (() -> Unit)? = null,
                    job: suspend PlaylistsRepository.() -> Outcome<Unit>)
    /** selectSource(id): sets the filter (and nothing else: pages follow LibraryRepository.filter). */
    fun selectSource(source: String)
    /** afterImport(): filter back to "all", open the Songs page. */
    fun afterImport()
    /** scan() once the audio permission is held (the permission question and its refusal dialog stay with
     *  local-music): status line R.string.loading, LibraryRepository.scanPhone(), then afterImport() and a SHORT
     *  toast R.string.imported with the count, or the toast R.string.permission_denied. Called by local-music
     *  after its permission step and by refresh(sync = true). */
    fun scanPhone()
    /** Pull to refresh (refreshPage, main-1 §1.5). What a pull reads again depends on the page, so the page says:
     *  sync = true (Songs, Albums, Artists, Playlists, Favorites, History only) runs SyncRepository.syncShown() and,
     *  when the filter is "local" and PlatformBridge.granted(audio permission), scanPhone(); `pageWork` is the
     *  page's own reading and returns when that has ended. `refreshing` is true while either runs or
     *  SyncRepository.busy is not empty, for at least 700 ms and at most 20 s. */
    val refreshing: StateFlow<Boolean>
    fun refresh(sync: Boolean = false, pageWork: suspend () -> Unit = {})
    /** openUrl(url): ACTION_VIEW, toast R.string.open_link_failed when nothing opens it. */
    fun openUrl(url: String)
    /** loginSpotify(): the sign-in, or Overlay.SpotifyClient first when there is no Client ID yet. */
    fun loginSpotify()
    /** requestNotificationPermission(): from API 33, whenever POST_NOTIFICATIONS is not granted, ask for it
     *  (launched, not awaited; the answer is ignored; the system itself stops asking after two refusals).
     *  play / radio / enqueue above call it; so must every play key: the mini player, the player bar and the
     *  full screen player call it before PlaybackRepository.toggle(). */
    fun requestNotificationPermission()
}
