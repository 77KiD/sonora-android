package org.sonora.personal.data

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import android.view.View
import android.widget.ImageView
import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import kotlin.reflect.KClass
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import org.sonora.personal.Track
import org.sonora.personal.ui.theme.AppPalette

// Every function of the repositories below may be called from the main thread. `suspend` functions switch to
// Dispatchers.IO themselves. Flows are hot StateFlows kept by the repository (one instance per process), safe to
// collect from any screen.

/** Where the data layer's work runs: `app` for what must outlive a screen, the two dispatchers for the rest. */
class AppScopes(
    val app: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + swallowing),
    val io: CoroutineDispatcher = Dispatchers.IO,
    val default: CoroutineDispatcher = Dispatchers.Default,
) {
    companion object {
        /** The old io tasks each ended on their own when one threw: a job of `app` that fails is written to the
         *  log and the app goes on, instead of the failure ending the process. Only the kind of failure and the
         *  place it was thrown are written: a failure's message can carry an address with a key or token in it. */
        val swallowing: CoroutineExceptionHandler = CoroutineExceptionHandler { _, failure ->
            Log.w("Sonora", "background work failed: " + failure.javaClass.name + " at " + failure.stackTrace.firstOrNull())
        }
    }
}

// ---- messages -------------------------------------------------------------------------------------------
@Immutable data class ToastMessage(val text: UiText, val long: Boolean)

interface Messages {
    /** Collected by the shell only, while the activity is started. A toast raised while nobody collects is
     *  dropped: that is the old "if (alive)". replay = 0, extraBufferCapacity = 16, DROP_OLDEST. */
    val toasts: SharedFlow<ToastMessage>
    /** The status line under the title bar (notice / searchNotice). null or blank = hidden. */
    val notice: StateFlow<UiText?>
    fun toast(text: UiText, long: Boolean = true)
    fun toast(@StringRes id: Int, vararg args: Any)          // long
    fun notice(text: UiText?)
}

// ---- settings: the SharedPreferences file "view" ------------------------------------------------------------
interface SettingsRepository {
    fun <T : Any> get(pref: Pref<T>): T
    fun <T : Any> set(pref: Pref<T>, value: T)               // apply()
    /** One shared flow per key. Follows every write to the file, the engine's included. */
    fun <T : Any> flow(pref: Pref<T>): StateFlow<T>
    fun has(pref: Pref<*>): Boolean
}

// ---- texts ------------------------------------------------------------------------------------------------
interface StringsRepository {
    /** Bumped by packsChanged(). The root composable is keyed on it, so every text is read again. */
    val revision: StateFlow<Int>
    /** Languages.string(app, id, args): for data code that must build one string out of several. */
    fun string(@StringRes id: Int, vararg args: Any): String
    fun resolve(text: UiText): String
    /** language(): the chosen tag, "" = follow the phone (LocaleManager from API 33, pref view/language below). */
    fun language(): String
    /** setLanguage(): stores and applies. True = the caller must call PlatformBridge.recreate() (below API 33;
     *  from 33 the system recreates the activity itself). */
    fun setLanguage(tag: String): Boolean
    /** Called by the language package after Languages.install / Languages.remove. */
    fun packsChanged()
    /** languageName(tag), main-3 §1.17: a built-in name, else the pack's (Languages.name, Languages.tagFor for
     *  another spelling of the tag), else the built-in language of the same tongue (the two kinds of Chinese
     *  parted by script or country), else R.string.language_system. Shown by the language picker and by the
     *  language row of General settings. */
    fun languageName(tag: String): String
}

// ---- theme ------------------------------------------------------------------------------------------------
@Immutable data class ThemeState(val id: String, val palette: AppPalette)

interface ThemeRepository {
    val theme: StateFlow<ThemeState>          // themeId() + applyPalette()
    fun choose(id: String)                    // writes view/theme and re-reads
    fun refresh()                             // re-read: dark mode changed, a theme was installed or removed
    fun isLink(text: String): Boolean         // Themes.isLink: for MainActivity.handleIntent, which may not name Themes (R1)
}

// ---- pictures ---------------------------------------------------------------------------------------------
interface ArtworkLoader {
    fun bind(view: ImageView, track: Track)   // Artwork.load
    fun bind(view: ImageView, address: String) // Artwork.url
    fun clear(view: ImageView)                // empties the view and its R.id.artwork_key tag
    suspend fun bitmap(track: Track): Bitmap? // Artwork.bitmap, for the backdrop and the accent colour
    fun trim()                                // Artwork.trim
}

interface AvatarRepository {
    val picture: StateFlow<Bitmap?>           // avatar(): filesDir/avatar.jpg decoded once
    suspend fun set(from: Uri): Boolean       // avatarPicked: centre crop to 256x256, save; false = failed
    fun remove()                              // avatarChanged(null)
}

// ---- pins -------------------------------------------------------------------------------------------------
interface PinsRepository {
    val pins: StateFlow<List<Pin>>            // pins(), in stored order
    fun pinned(kind: String, key: String): Boolean
    fun toggle(pin: Pin): Boolean             // togglePin's store half; true = it is pinned now
}

// ---- playback ---------------------------------------------------------------------------------------------
interface PlaybackRepository {
    val state: StateFlow<PlaybackState>
    val progress: StateFlow<PlaybackProgress>

    // None of these checks a sign-in or asks for a permission: AppActions does that for the pages (5.10).
    fun play(tracks: List<Track>, index: Int)             // PlaybackService.play
    fun radio(seed: Track, fallback: List<Track>)         // PlaybackService.radio
    fun enqueue(track: Track)                             // PlaybackService.enqueue
    /** A tap on a queue row (queueRow, main-5 §1.6). `track` and `index` are what the row was drawn from; the
     *  song is looked up in the queue as it stands now (at `index` if the key still matches, else the first row
     *  with that key) and the live queue is played from there. A Spotify row while Spotify is signed out only
     *  toasts R.string.login. True = something was started (QueueList then forgets its resting scroll). */
    fun playQueued(track: Track, index: Int): Boolean
    // The player keys: control(action). Each asks or steers the computer when following.
    fun toggle()
    fun next()
    fun previous()
    fun toggleShuffle()
    /** Writes the phone's own shuffle flag (PlaybackService.shuffle), whether or not a computer is followed.
     *  The player lays a new queue out by this flag, so "Shuffle all" writes it before it hands the queue over. */
    fun setShuffle(on: Boolean)
    fun cycleRepeat()
    fun seekTo(positionMs: Long)                          // seekNow
    fun toggleFavorite()                                  // toggleFavoriteNow
    // Straight to the phone's player, whatever is followed (the old PlaybackService.command(...) call sites):
    fun stop()                                            // command "stop": the video panel's close key, sign-out of the service that
                                                          // plays, a new Spotify Client ID, "remove all local music", deleting the file that plays
    fun pausePhone()                                      // command "pause", only when the phone plays or loads: after a queue was cast
    fun togglePhone()                                     // command "toggle": the phone row of the device menu
    fun holding(track: Track): Boolean                    // PlaybackService.holding: the tag editor refuses with R.string.tags_playing
    /** PlaybackService.sleep; 0 = off. `state.sleepAt` is read again about 200 ms later, because the service
     *  sets it after the call returns and sends no broadcast for it (the old delayed redraw of the settings row). */
    fun sleep(minutes: Int)
    fun playSearch(query: String)                         // AutoService.playSearch: the voice "play ..." intent

    // The YouTube picture, a view the service owns (main-5 §1.9).
    fun videoView(): View?                                // PlaybackService.playerView()
    fun videoSeen(seen: Boolean)                          // PlaybackService.playerSeen
    fun videoMode()                                       // PlaybackService.videoMode
}

// ---- the paired computer ------------------------------------------------------------------------------------
@Immutable data class DesktopLinkState(val paired: Boolean = false, val name: String = "",
                                       val follow: Boolean = true, val syncing: Boolean = false)
@Immutable data class FoundComputer(val name: String, val host: String)
@Immutable data class ComputerNow(val track: Track?, val sounds: Boolean)
enum class SoloistState { Unreachable, Missing, InUse, Idle }

interface DesktopRepository {
    val link: StateFlow<DesktopLinkState>
    suspend fun find(): List<FoundComputer>                                // DesktopLink.find()
    /** pairDesktop's work: proves the code, keeps the pairing, starts following. */
    suspend fun pair(host: String, code: String, foundName: String?): Outcome<Unit>
    fun unpair()                                                           // leaveDesktop + forget, both stores
    fun setFollow(on: Boolean)                                             // switchFollowing without its toast
    /** syncDesktop: Done carries the long toast text; Failed the reason. One at a time (link.syncing). */
    suspend fun syncLibrary(): Outcome<UiText>
    suspend fun computerNow(): Outcome<ComputerNow>                        // for the device menu
    suspend fun soloist(): SoloistState                                    // for the device menu
    // The three transfers run on the application scope and say how they ended with a toast (main-3 §1.15).
    fun takeFromDesktop()
    fun sendToDesktop()
    fun playOnSoloist(deviceId: String?)
}

// ---- library ----------------------------------------------------------------------------------------------
@Immutable
data class LibraryState(
    val loaded: Boolean = false,
    val songs: List<Track> = emptyList(),        // library.all()
    val favorites: List<Track> = emptyList(),
    val history: List<Track> = emptyList(),
    val favoriteKeys: Set<String> = emptySet(),
)

interface LibraryRepository {
    val filter: StateFlow<String>                // the old `source`; starts as Sources.ALL, not stored
    fun setFilter(source: String)
    val all: StateFlow<LibraryState>             // as stored
    val shown: StateFlow<LibraryState>           // filtered(): by the filter and by which services are signed in
    fun filtered(tracks: List<Track>): List<Track>
    fun isFavorite(track: Track): Boolean
    fun toggleFavorite(track: Track)
    fun sortOf(list: Pref<String>): SongSort     // songSort(list): the stored order, validated (no "added" on detail)
    suspend fun sorted(tracks: List<Track>, order: SongSort): List<Track>   // sortSongs, memoised as before
    suspend fun ownAlbum(track: Track): List<Track>
    suspend fun ownArtist(name: String): List<Track>
    /** The Remove dialog's "Remove only": the entry goes, the file stays, nothing is stopped. Emits
     *  LibraryEdit.Removed. */
    suspend fun removeLocal(track: Track)
    /** library.retag (applyTags, main-5 §1.11): returns the song as it is stored now and emits
     *  LibraryEdit.Retagged with it. `filed` = the tags were also written to the file. */
    suspend fun retag(track: Track, title: String, artist: String, album: String, filed: Boolean): Track
    /** For an open detail page only. replay = 0. (Deleting a file does NOT emit: the old page kept the row.) */
    val edits: SharedFlow<LibraryEdit>
    /** scan()'s work without its permission question: library.scan(), library.add(found). Done = how many songs
     *  were found; Failed(R.string.permission_denied) when the engine throws. The caller holds the audio
     *  permission already (READ_MEDIA_AUDIO from API 33, READ_EXTERNAL_STORAGE below). */
    suspend fun scanPhone(): Outcome<Int>
    fun invalidate()                             // re-read: engine code changed the library behind this repository
    fun clearMissingSoon()                       // at most every 10 minutes
}

interface PlaylistsRepository {
    val all: StateFlow<List<Playlist>>           // loadPlaylists(): every provider's stored cards
    val edited: SharedFlow<Playlist>             // a playlist a song was removed from through this repository
    fun reload()
    fun of(source: String): List<Playlist>       // Playlists.of
    fun editable(source: String): Boolean        // Playlists.editable
    /** The songs of a playlist or album: the local list, MediaServer / SpotifyLibrary / YouTube otherwise. */
    suspend fun tracks(playlist: Playlist): Outcome<List<Track>>
    // Each reloads `all` afterwards; Failed carries R.string.playlist_refused or R.string.playlist_failed.
    suspend fun create(source: String, name: String, first: Track): Outcome<Unit>
    suspend fun add(playlist: Playlist, track: Track): Outcome<Unit>
    suspend fun remove(playlist: Playlist, track: Track): Outcome<Unit>
    suspend fun rename(playlist: Playlist, name: String): Outcome<Unit>
    suspend fun delete(playlist: Playlist): Outcome<Unit>
}

@Immutable
data class DownloadsState(val revision: Int = 0, val tracks: List<Track> = emptyList(),
                          val bytes: Long = 0L, val pending: Int = 0)

interface DownloadsRepository {
    val state: StateFlow<DownloadsState>         // re-read on every Offline.changed
    fun can(track: Track): Boolean               // Offline.can
    fun has(track: Track): Boolean               // Offline.has
    fun waiting(track: Track): Boolean           // Offline.waiting
    fun metered(): Boolean
    fun want(tracks: List<Track>)                // Offline.want, after Offline.failures = 0 (download(), main-2 §1.13)
    fun remove(track: Track)                     // Offline.remove
    suspend fun clear()                          // every downloaded song
    /** clearDownloads(): takes exactly these songs off the phone, the ones that were kept when the question was
     *  asked; a song kept after that stays. The engine-backed repository does it off the main thread. */
    suspend fun clear(tracks: List<Track>) {
        for (track in tracks) remove(track)
    }
    fun size(bytes: Long): String                // Offline.size
}

// ---- services ---------------------------------------------------------------------------------------------
@Immutable
data class ServiceState(val source: String, val signedIn: Boolean, val busy: Boolean = false,
                        val status: UiText? = null)

/** The switched signal of an accounts repository that never says an account became another one. */
private val NoSwitch: SharedFlow<String> = MutableSharedFlow<String>().asSharedFlow()

interface AccountsRepository {
    /** One entry per source of Sources.FILTERS except "all". */
    val services: StateFlow<Map<String, ServiceState>>
    fun signedIn(source: String): Boolean        // MainActivity.signedIn(id), main-1 §1.4
    fun refresh()                                // re-read every service: something signed in or out
    /** loginSpotify(): false = there is no Client ID yet, the caller opens the Client ID dialog instead. */
    fun loginSpotify(): Boolean
    /** The YouTube sign-in screen answered RESULT_OK (old request code 992): forgets youtube_library/synced_at,
     *  then restoreYouTube() (reads the account again; syncs when it is ready and was not synced lately). */
    fun youtubeSignedIn()
    /** For MainActivity.onActivityResult: handles 991 and 0x5370, true when the code was one of them. */
    fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean
    /** A service's account became another one (a Deezer profile switch), so what was read of the old one is
     *  dropped: the followed Deezer artists, as the old switch set deezerFollowed = null. replay = 0. */
    val switched: SharedFlow<String> get() = NoSwitch
    /** Says on [switched] that the account of [source] became another one. */
    fun switched(source: String) {}
}

/** The statusRevision of a sync repository that never says a status changed. */
private val NoStatusRevision: StateFlow<Int> = MutableStateFlow(0).asStateFlow()

interface SyncRepository {
    val busy: StateFlow<Set<String>>             // sources being synced (spotifyBusy, youtubeBusy, serverBusy)
    /** syncSpotify / syncYouTube / syncServer(kind): no-op when busy or signed out. Status texts go to
     *  Messages.notice, outcomes to toasts, exactly as main-4 §1.6 and §1.14 say. */
    fun sync(source: String)
    fun syncedLately(source: String): Boolean    // within 15 minutes
    /** syncShown() without its last line: starts a sync of every service whose music the filter shows (YouTube,
     *  Spotify, each of MediaServer.KINDS); returns when all ended. Looking for the phone's own songs again when
     *  the filter is "local" is AppActions.refresh's part (5.10). */
    suspend fun syncShown()
    fun status(source: String): String           // <source>_library / sync_status; "" when there is none
    /** Goes up each time a sync wrote a new status() of some source: after each of the two parts of a Spotify
     *  or YouTube Music sync, so a page that shows the status (accounts, settings) draws it again at once, as the
     *  old syncProvider redrew those pages after each part. Read status() again when it changes. */
    val statusRevision: StateFlow<Int> get() = NoStatusRevision
    /** Drops a sync of that service that is under way: its answer is discarded and `busy` loses the source (the
     *  old spotifyRevision++ / youtubeRevision++ of sign-out, of a new Client ID and of choosing another channel). */
    fun cancel(source: String)
    /** Runs [work] with the source in `busy`, so no sync of it starts meanwhile (selectYouTubeAccount holds
     *  youtubeBusy while it lists the channels and switches). */
    suspend fun <T> busyWhile(source: String, work: suspend () -> T): T
}

interface CatalogRepository {
    fun has(source: String): Boolean                                         // Catalog.has
    suspend fun youtubeArtist(id: String): ArtistPage?                       // null = failed
    suspend fun artist(source: String, id: String, name: String): ArtistPage?
    suspend fun artistOf(track: Track): ArtistPage?                          // Catalog.about, then Catalog.artist
    suspend fun albumOf(track: Track): Playlist?                             // Catalog.about, then Catalog.card
    val aiMarks: StateFlow<Set<String>>                                      // aiSongs
    fun askAiMarks(tracks: List<Track>)                                      // markAi
}

interface HomeRepository {
    /** The feed to draw now, possibly stale, and whether it loads or failed (homeFeeds, homeLoading, homeFailed). */
    fun feed(provider: String): StateFlow<HomeFeedState>
    /** homeFeed()'s rules: read the disk copy on first use, refresh when old (30 min), a guest's, or asked again;
     *  hold back 60 s after a failure. Called by the home page each time it shows the provider. */
    fun touch(provider: String)
    /** homeAgain: marks the provider to be asked again and forgets its failure and its 60 s hold. Nothing is
     *  fetched until the next touch(provider). The home page's pull marks all four (youtube, spotify,
     *  applemusic, deezer) and then touches the ones it shows. */
    fun again(provider: String)
    fun forget(provider: String)                 // forgetHome
}

// ---- the interface's life ---------------------------------------------------------------------------------
/** What MainActivity tells the data layer. The implementation calls the repositories in the order main-5 §4.1 gives. */
interface UiLifecycle {
    val foreground: StateFlow<Boolean>           // between onResume and onPause
    fun onCreate()
    fun onStart()
    fun onResume()
    fun onPause()
    fun onStop()
    fun onDestroy()
    fun onTrimMemory(level: Int)
}

/** Implemented by the repositories that care; called only by the UiLifecycle implementation. */
interface UiAware {
    fun uiCreated() {}
    fun uiStarted() {}
    fun uiResumed() {}
    fun uiPaused() {}
    fun uiStopped() {}
    fun uiDestroyed() {}
}

// ---- the container ----------------------------------------------------------------------------------------
/** Everything shared, one of each for the life of the process. data/AppContainer.kt implements it. */
interface Container {
    val app: Application
    val scopes: AppScopes
    val messages: Messages
    val settings: SettingsRepository
    val strings: StringsRepository
    val theme: ThemeRepository
    val artwork: ArtworkLoader
    val avatar: AvatarRepository
    val pins: PinsRepository
    val platform: PlatformBridge
    val playback: PlaybackRepository
    val desktop: DesktopRepository
    val library: LibraryRepository
    val playlists: PlaylistsRepository
    val downloads: DownloadsRepository
    val accounts: AccountsRepository
    val sync: SyncRepository
    val catalog: CatalogRepository
    val home: HomeRepository
    val lifecycle: UiLifecycle
    /** One instance per type for the life of the process, made on first use. This is how a screen package's
     *  own repository, and the engine objects the data files share, are provided. */
    fun <T : Any> single(type: KClass<T>, make: (Container) -> T): T
}
