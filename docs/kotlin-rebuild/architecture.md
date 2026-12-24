# Sonora for Android: architecture of the Kotlin + Compose interface

This document is the only coordination between the people who rebuild the interface. It replaces
`MainActivity.java` (4451 lines) with a Kotlin + Jetpack Compose interface. The product does not change: same
screens, same navigation, same wording, same behaviour. The five specs `main-1.md` ... `main-5.md` say WHAT each
screen does; this document says WHERE it goes, WHO builds it and through WHICH contracts the parts meet.

Read sections 1 to 4 whatever your package is. Section 5 is the code the foundation packages copy. Section 8
tells which package rebuilds each member of the old file. Section 9 lists what is deliberately not rebuilt.

Paths are relative to `app/src/main/kotlin/org/sonora/personal/` unless they start with `app/`.

---------------------------------------------------------------------------------------------------------------

## 1. Facts this design rests on (checked in the code)

| # | fact | consequence |
|---|---|---|
| F1 | The engine classes are Java, package-private, in `org.sonora.personal`. The converted Kotlin classes (`Track.kt`, `Library.kt`, `PlaybackService.kt` in the conversion worktrees) are public classes with `@JvmField` / `@JvmStatic` members. | `org.sonora.personal.data` can import an engine class only once it is converted. The data packages are built on the converted engine. Nobody adds a shim class to the root package. |
| F2 | Only `PlaybackService` (notification) and `SonoraWidget` name `MainActivity`, both as `MainActivity.class`. No engine class calls a member of it. | The new `MainActivity` needs no member for the engine's sake except the ones section 6.6 lists. |
| F3 | Manifest: `MainActivity` is `singleTop`, `configChanges="orientation|screenSize|keyboardHidden"`, `enableOnBackInvokedCallback="false"`. | Turning the phone does not recreate the activity: the Compose tree recomposes with the new size. Other changes (language, dark mode) do recreate it; ViewModels survive. Back goes through `OnBackPressedDispatcher`. |
| F4 | Libraries on the classpath: Compose `ui`, `foundation` 1.8.2, `material3` 1.3.2, `activity-compose` 1.10.1, `lifecycle-viewmodel-ktx` 2.9.1, `lifecycle-runtime-compose` 2.9.1, `kotlinx-coroutines-android` 1.10.2, `androidx.annotation`. **`lifecycle-viewmodel-compose` is NOT there**: `viewModel()` and `LocalViewModelStoreOwner` do not exist. | ViewModels are obtained with `pageViewModel { }` / `appViewModel { }` from section 5.9, never with `androidx.lifecycle.viewmodel.compose.*`. No navigation library, no DI library, no image library, no accompanist. |
| F5 | `PlaybackService` says what plays through static fields (`current`, `playing`, `loading`, `shuffle`, `repeat`, `position`, `duration`, `preview`, `sleepAt`), static calls (`queue()`, `index()`, `played()`) and the package-restricted broadcast `PlaybackService.UPDATE` (int extra `"error"`), sent on every change and about every 500 ms while `PlaybackService.watched` is true. `MainActivity` lays the paired computer's song over it ("follow mode", main-3 §1.16). | One repository, `PlaybackRepository`, owns all of it (section 5.3, 6.5). |
| F6 | Language packs reach `getString` because `MainActivity.getResources()` returns `Languages.Holder.get(this, super.getResources())`, a `Languages.PackResources` that answers `getText` / `getString` from the pack and everything else from the real resources. Below API 33 `attachBaseContext` applies pref `view/language`; from 33 `LocaleManager` holds the choice. `PackResources` does not override plurals or string arrays. | Section 6.3. |
| F7 | `Artwork.load(Context, ImageView, Track, Executor)` and `Artwork.url(Context, ImageView, String, Executor)` bind a picture to an `ImageView` (tag `R.id.artwork_key` discards a late answer, memory cache, down-sampling). `Artwork.bitmap(Context, Track)` blocks and returns a `Bitmap`. There is no public "address to bitmap" call. | Section 6.4. |
| F8 | `Themes.palette(Context, String id)` returns `Map<String, Integer>` by key; `Themes.light(Integer)` says whether a background is light. | Section 6.1. |
| F9 | `SpotifyAccount.login(Activity)` and `SpotifyRemote.authorize(Activity)` call `startActivityForResult` themselves with the fixed codes 991 and 0x5370. | `MainActivity.onActivityResult` stays for exactly these two codes. Everything else uses the Activity Result API through `PlatformBridge`. |
| F10 | Release builds are minified (`proguard-android-optimize.txt`); `@androidx.annotation.Keep` is honoured. | Feature objects carry `@Keep` (section 5.8). |

---------------------------------------------------------------------------------------------------------------

## 2. Layers

```
 ui      org.sonora.personal.ui.*      composables only: theme, shared components, the shell, one sub-package per feature
  |  reads state, sends events
 state   org.sonora.personal.state.*   immutable UI state classes, ViewModels, navigation, the shared actions
  |  calls suspend functions, collects flows
 data    org.sonora.personal.data.*    repositories: coroutine and Flow facades over the engine; they own every thread
  |  static calls, callbacks, blocking calls, broadcasts, SharedPreferences
 engine  org.sonora.personal (root)    Library, PlaybackService, Themes, Languages, Artwork, MediaServer, ... unchanged
```

Arrows point down only. `ui` never imports an engine class except the value type `Track` (see R2). `state` never
imports `android.view`, `android.widget` or an engine class other than `Track`. `data` never imports
`androidx.compose.ui`, `foundation` or `material3` (it may use `androidx.compose.runtime.Immutable` / `Stable`
and `androidx.compose.ui.graphics.Color` in model classes).

`MainActivity` (root package, because the manifest, the notification and the widget name it) is a
`ComponentActivity`. It hosts the Compose tree and the Android plumbing of section 6.6, nothing else.

---------------------------------------------------------------------------------------------------------------

## 3. Packages and files

Every file has exactly one owner (a work package, section 10). A screen package owns three directories with the
same name: `ui/<name>/`, `state/<name>/`, `data/<name>/` and may create any file inside them. The files named
below must exist with these names because other packages or this document refer to them.

```
MainActivity.kt                         app-shell     (deletes app/src/main/java/org/sonora/personal/MainActivity.java)

data/Models.kt                          contracts     Sources, Playlist, Pin, feed models, DetailRequest, UiText, Outcome, pure helpers
data/PlaybackState.kt                   contracts     PlaybackState, PlaybackProgress, QueueState, PlayerMode
data/Prefs.kt                           contracts     Pref<T>, Prefs (every key of the "view" file)
data/Repositories.kt                    contracts     every shared repository interface, Messages, UiLifecycle, Container
data/PlatformBridge.kt                  contracts     PlatformBridge
data/core/Engine.kt                     data-core     EngineHandles, Container.engine, why()
data/core/PrefsSettingsRepository.kt    data-core
data/core/EngineThemeRepository.kt      data-core
data/core/EngineStringsRepository.kt    data-core     + PackedResources (the Languages.Holder wrapper MainActivity holds)
data/core/EngineArtworkLoader.kt        data-core
data/core/MessageBus.kt                 data-core
data/core/FileAvatarRepository.kt       data-core
data/core/PrefsPinsRepository.kt        data-core
data/core/ActivityBridge.kt             data-core     PlatformBridge over the Activity Result API
data/playback/EnginePlaybackRepository.kt  data-playback
data/playback/ServiceWatch.kt           data-playback  statics + UPDATE receiver + watched flag + Spotify app retry
data/playback/DesktopFollow.kt          data-playback  follow mode (tick, ask, take in the answer, waiting connection)
data/playback/EngineDesktopRepository.kt   data-desktop   pairing, sync of favorites and history, the three transfers, the device menu's questions
data/library/EngineLibraryRepository.kt data-library
data/library/SongSorting.kt             data-library
data/library/EnginePlaylistsRepository.kt  data-library
data/library/EngineDownloadsRepository.kt  data-library
data/services/EngineAccountsRepository.kt  data-services
data/services/EngineSyncRepository.kt   data-services
data/services/EngineCatalogRepository.kt   data-services
data/services/EngineHomeRepository.kt   data-services
data/services/EngineUiLifecycle.kt      data-services
data/AppContainer.kt                    data-services  the hand-written container (last data file to be written)

state/Navigation.kt                     contracts     Destination, Overlay, Slot, NavEntry, NavState, AppNavigator
state/AppActions.kt                     contracts     AppActions (interface)
state/app/NavViewModel.kt               app-shell     AppNavigator implementation
state/app/DefaultAppActions.kt          app-actions   class DefaultAppActions(c: Container, navigator: AppNavigator) : AppActions
state/app/ShellViewModel.kt             app-shell

ui/Feature.kt                           contracts     Feature, FEATURE_CLASSES
ui/Locals.kt                            contracts     CompositionLocals, pageViewModel / appViewModel, WindowLayout
ui/theme/Palette.kt                     contracts     AppPalette, paletteOf, nightPalette, LocalPalette
ui/theme/Brand.kt                       contracts     brandColor, brandMark, sourceLabel
ui/theme/Type.kt                        contracts     Inter, AppType, typography
ui/theme/Dimens.kt                      contracts     Dimens
ui/theme/Theme.kt                       contracts     SonoraTheme, colorSchemeOf, NightTheme
ui/components/Glyph.kt                  components    Glyph, glyphResource, AvatarGlyph
ui/components/Buttons.kt                components    Pill, PillButton, Rule
ui/components/Dialogs.kt                components-dialogs  AppDialog, ChoiceDialog, SingleChoiceDialog, MultiChoiceDialog, ConfirmDialog, NameDialog, FormField
ui/components/Menus.kt                  components-dialogs  DropMenu, MenuRow, MenuRule, PopupList, Anchor
ui/components/Artwork.kt                components    TrackArtwork, UrlArtwork, ArtPlaceholder
ui/components/Cards.kt                  components-pages  CoverCard, CardStrip, gridItems, columnsFor, PlaylistCard, FeedShelf, FeedCard, ServiceMarks
ui/components/Page.kt                   components-pages  PageScaffold, PageTitle, SectionTitle, EmptyBox, PageNote
ui/components/SettingRows.kt            components-dialogs  SettingSection, SettingGroup, SettingRow, Value*, ToggleSwitch, Segmented, Stepper
ui/components/SlideDrawer.kt            components    SlideDrawer
ui/components/SeekBar.kt                components    SeekBar
ui/components/SongTable.kt              components-songs  songTable, SongRow
ui/components/SortButton.kt             components-songs  SortButton
ui/components/CollectionHeader.kt       components-songs  CollectionHeader, metaLine
ui/components/QueueList.kt              components-songs  QueueList
ui/app/Sidebar.kt                       shell-panels  SidebarContent, PortraitSidebar
ui/app/MiniPlayer.kt                    shell-panels  MiniPlayer (portrait bar)
ui/app/PlayerBar.kt                     shell-panels  PlayerBar (landscape bar)
ui/app/QueuePanel.kt                    shell-panels  QueuePanel (landscape column, with the video when it belongs there), QueueDrawer (portrait)
ui/app/VideoPanel.kt                    shell-panels  VideoPanel
ui/app/SonoraApp.kt                     app-shell     the root composable and the two window layouts
ui/app/TitleBar.kt                      app-shell     TitleBar, StatusLine
ui/app/Hosts.kt                         app-shell     PageHost, OverlayHost, PlayerHost, entry scopes
ui/app/FeatureCatalog.kt                app-shell
ui/app/SystemBars.kt                    app-shell

ui/<name>/..., state/<name>/..., data/<name>/...   one screen package each, <name> from the table in section 5.8
```

`KotlinSmoke.kt` (a placeholder) is deleted by `contracts`.

Unit tests are optional and belong to the package whose code they test, under
`app/src/test/kotlin/org/sonora/personal/<same sub-package>/`.

---------------------------------------------------------------------------------------------------------------

## 4. Rules every file follows

**R1 Who may call what.** An engine class (anything in the root package: `Library`, `PlaybackService`,
`Playlists`, `Offline`, `MediaServer`, `WebMusic`, `SpotifyWeb`, `YouTubeAccount`, `DesktopLink`, `Themes`,
`Languages`, `Artwork`, `Updates`, `Scrobbler`, `Casting`, `Tuning`, `LyricCache`, `NativeBridge`, ...) is named
only in files under `data/`. So is `SharedPreferences`, `java.util.concurrent`, `Handler`, `Thread`,
`BroadcastReceiver`, `File` and `org.json`. A screen package that needs an engine call no shared repository
offers writes its own repository in `data/<name>/` and gets it from the container with `single` (section 5.6);
it does not add functions to a shared interface and does not reach for the engine from a ViewModel.

**R2 `Track` is the one engine type that crosses the layers.** It is used as an immutable value: `ui` and
`state` read `id`, `title`, `artist`, `album`, `source`, `artwork`, `duration`, `added` and call `key()`, and
nothing else. Nobody outside `data` constructs a `Track`, sets `added`, or calls `json()` / `Track.from`. All
other engine data (playlist cards, feed JSON, pins, devices, themes, releases) is mapped by `data` to immutable
Kotlin classes before it leaves. No `JSONObject` in `state` or `ui`.

**R3 State.** A screen's state is one immutable `data class` (or a few) exposed as `StateFlow` by a ViewModel
and read with `collectAsStateWithLifecycle()`. Composables hold only transient view state (`remember`,
`rememberSaveable`): text being typed, an open/closed flag of a dialog that belongs to the same file, scroll
position. Lists in state are read-only `List` built once; never mutate a list after it was emitted.

**R4 Long work.** Every call that waits (network, disk, engine calls the specs run on `io`) is a `suspend`
function of a repository; the repository moves it to `Dispatchers.IO` itself (`withContext(scopes.io)`), so a
caller may call it from the main thread. ViewModels launch it in `viewModelScope`; it is cancelled when the page
leaves the back stack. Work that must outlive the screen (a download, a sync, a transfer between devices, a
playlist change) is launched inside the repository on `scopes.app`, and the repository function returns at once
or suspends only for the answer. No `GlobalScope`, no executor, no `Handler`, no `Thread`, no `runBlocking`
outside `data`. Timers are `delay` loops in a coroutine that lives as long as the thing they serve
(`LaunchedEffect`, `repeatOnLifecycle`, `viewModelScope`).

**R5 Stale answers.** The old code compared a `request` counter. Here an answer is stale when its coroutine was
cancelled: load through `flow.collectLatest { }`, `flatMapLatest`, or keep the `Job` and cancel it before
starting the next one. A ViewModel that loads for a key (a playlist, an artist, a query, a genre) restarts on a
new key and never writes a result for an old one. After a suspension point, state is written with
`_state.update { }`, never from a captured copy of the old state.

**R6 Messages.** A toast is `messages.toast(UiText, long)`; only the shell shows it (`Toast` on the activity,
long unless the spec says short). The status line under the title bar (the old `notice` / `searchNotice`) is
`messages.notice(UiText?)`; the navigator clears it on every page change, as `open()` did. Repositories return
failures as `Outcome.Failed(UiText)` or post the toast themselves where the spec says the toast appears whether
the screen is there or not; they never throw to a ViewModel for an expected failure. Failures are logged with
`Log.w("Sonora", ...)` with the same text as the spec gives, in `data`.

**R7 Texts.** Composables use `stringResource(R.string.x, args)` and nothing else: no `pluralStringResource`, no
`stringArrayResource`, no `LocalContext.current.applicationContext.getString`, no `Resources.getSystem()`.
ViewModels and repositories carry texts as `UiText` and never resolve them, except `data` code that must build
one string out of several (it uses `StringsRepository.string`). Every existing `R.string` / `R.drawable` name
the specs give is used as is. A new string needs a reason and an entry in the `new_strings` list of the plan;
the default is none.

**R8 Colours, type, sizes.** Colours come from `SonoraTheme.palette` (the names the specs use: BG -> `background`,
CARD -> `card`, ...; table in section 6.1), brand colours from `brandColor(source)`, sizes from the spec in `dp` /
`sp` literally. Text uses `AppType.text(size, semibold)` or a named style of `AppType`. No hard-coded colour
except the ones the spec gives as literals (the full screen player's whites, brand colours, scrims).

**R9 Navigation.** Pages change only through `AppNavigator` (`LocalNavigator.current`); a dialog or menu another
package owns is opened with `navigator.show(Overlay.X(...))`; a dialog of your own file is plain local state.
Never call another screen package's composable, ViewModel or repository directly: the only meeting points are
`Destination`, `Overlay`, `Slot`, the shared repositories and `AppActions`.

**R10 Shared behaviour.** Playing, queueing, favouriting, downloading, opening a playlist / album / artist / pin,
pull-to-refresh, looking for the phone's songs again, playlist changes and opening links go through `AppActions` (`LocalActions.current`), which
carries the toasts, permission requests and checks the specs attach to them. Do not rebuild them per screen.

**R11 Redrawing.** There is no `showRows()`, `updatePlayer()`, `drawSide()`, `rebuild()`. A screen shows what
its flows say. Lists are `LazyColumn` (through `PageScaffold`) with stable keys; a grid inside a page is
`gridItems` (rows of a lazy column), never a nested vertically scrolling container.

**R12 Platform.** Pickers, consent screens, permissions and other activities are reached through
`PlatformBridge` (suspend functions). No `startActivityForResult`, no request codes, no
`rememberLauncherForActivityResult` in screens.

**R13 Accessibility and look.** Every icon button has the content description the spec names (`Glyph` takes the
string id). Touch targets, paddings, text sizes, line limits and ellipsis are the spec's numbers.

**R14 Compose stability.** Strong skipping is on (Kotlin 2.2). Pass `List<Track>` instances that change identity
only when their content changes (build them in the ViewModel, not in the composable). Lambdas passed to lazy
items come from `remember` or are method references on a stable object.

**R15 Nothing else changes.** No file outside `app/src/main/kotlin` (and tests) is created or edited, except
that `app-shell` deletes `MainActivity.java` and `contracts` deletes `KotlinSmoke.kt`. No resource, manifest,
Gradle or engine change. Storage formats stay byte for byte (section 7).

---------------------------------------------------------------------------------------------------------------

## 5. Contracts

The foundation packages copy this code as written (names, parameters, types, defaults). A foundation builder
may add private helpers and KDoc, but changes no public name or signature: the screen packages are written
against this text, at the same time, without being able to ask.

### 5.1 Theme tokens (`ui/theme/`, package `org.sonora.personal.ui.theme`)

```kotlin
// Palette.kt
@Immutable
data class AppPalette(
    val background: Color,       // BG          key "background"
    val card: Color,             // CARD        key "secondary"
    val text: Color,             // TEXT        key "foreground"
    val muted: Color,            // MUTED       key "muted_foreground"
    val primary: Color,          // PRIMARY     key "primary"
    val onPrimary: Color,        // ON_PRIMARY  key "primary_foreground"
    val border: Color,           // BORDER      key "title_bar_border"
    val active: Color,           // ACTIVE      key "sidebar_accent"
    val sidebar: Color,          // SIDEBAR     key "sidebar"
    val rowActive: Color,        // ROW_ACTIVE  key "table_active"
    val rowBorder: Color,        // ROW_BORDER  key "table_row_border"
    val mutedBackground: Color,  // MUTED_BG    key "muted"
    val progress: Color,         // PROGRESS    key "progress_bar"
    val light: Boolean,          // lightTheme: Themes.light(background), worked out by the data layer
    val night: Boolean = false,  // true only inside the full screen player (the old Glyph.night)
)

/** A missing key is android.graphics.Color.GRAY, as themeColor() answered. */
fun paletteOf(colors: Map<String, Int>, light: Boolean): AppPalette

/** The full screen player ignores the theme: text = Color.White, muted = NightMuted, night = true, the rest of [base]. */
fun nightPalette(base: AppPalette): AppPalette

val NightMuted = Color(0xB3FFFFFF)        // NIGHT_MUTED
val NightDim = Color(0x55FFFFFF)          // lyricDim() inside the player
val LocalPalette = staticCompositionLocalOf<AppPalette> { error("SonoraTheme is missing") }

// Brand.kt
/** youtube 0xffff0033, spotify 0xff1ed760, applemusic 0xfffa243c, deezer 0xffa238ff, jellyfin 0xffaa5cc3,
 *  plex 0xffe5a00d, subsonic 0xffff9a07, anything else [fallback] (the old code used TEXT). */
fun brandColor(source: String, fallback: Color): Color
@DrawableRes fun brandMark(source: String): Int      // brandMark(kind), main-3 §1.2
@StringRes fun sourceLabel(source: String): Int      // sourceLabel(id), main-2 §1.21

// Type.kt
val Inter = FontFamily(Font(R.font.inter_regular, FontWeight.Normal), Font(R.font.inter_semibold, FontWeight.SemiBold))

object AppType {
    /** The old text(String, sp, colour) and its interBold twin: Inter, includeFontPadding off, colour left to the caller. */
    fun text(size: Int, semibold: Boolean = false): TextStyle
    val pageTitle: TextStyle       // 26sp semibold   (pageTitle)
    val sectionTitle: TextStyle    // 19sp semibold   (sectionTitle)
    val body: TextStyle            // 14sp
    val small: TextStyle           // 12sp
    val pill: TextStyle            // 13sp semibold
}
/** Material's Typography with every style's fontFamily = Inter and includeFontPadding off. */
val SonoraTypography: Typography

// Dimens.kt
object Dimens {
    val SideWidth = 190.dp         // SIDE_WIDTH
    val QueueWidth = 250.dp        // QUEUE_WIDTH
    val TitleBarUpright = 52.dp
    val TitleBarSideways = 44.dp
    val PlayerBarSideways = 70.dp
    val MenuWidth = 228.dp         // menuWindow
    val DeviceMenuWidth = 272.dp
    val CardWidth = 140.dp         // cards in a strip
    val CardGap = 12.dp
}

// Theme.kt
object SonoraTheme { val palette: AppPalette @Composable @ReadOnlyComposable get() = LocalPalette.current }

/** Provides LocalPalette, MaterialTheme(colorSchemeOf(palette), SonoraTypography), LocalContentColor = palette.text
 *  and LocalTextStyle = AppType.body. */
@Composable fun SonoraTheme(palette: AppPalette, content: @Composable () -> Unit)

/** The same with nightPalette(current): wrap the full screen player in it. */
@Composable fun NightTheme(content: @Composable () -> Unit)

fun colorSchemeOf(palette: AppPalette): ColorScheme   // table in section 6.1
```

### 5.2 Models (`data/Models.kt`, package `org.sonora.personal.data`)

```kotlin
object Sources {
    const val ALL = "all"; const val SPOTIFY = "spotify"; const val YOUTUBE = "youtube"; const val LOCAL = "local"
    const val APPLEMUSIC = "applemusic"; const val TIDAL = "tidal"; const val DEEZER = "deezer"
    const val JELLYFIN = "jellyfin"; const val PLEX = "plex"; const val SUBSONIC = "subsonic"
    const val RADIO = "radio"; const val DESKTOP = "desktop"
    /** Values of the source filter. */
    val FILTERS = listOf(ALL, SPOTIFY, YOUTUBE, LOCAL, APPLEMUSIC, TIDAL, DEEZER, JELLYFIN, PLEX, SUBSONIC)
    /** The order stored playlists are read in (loadPlaylists). */
    val PROVIDERS = listOf(SPOTIFY, YOUTUBE, APPLEMUSIC, TIDAL, DEEZER, JELLYFIN, PLEX, SUBSONIC, LOCAL)
}

/** A text that is resolved where it is shown. An argument may itself be a UiText. */
@Immutable
sealed interface UiText {
    data class Res(@StringRes val id: Int, val args: List<Any> = emptyList()) : UiText
    data class Plain(val value: String) : UiText
}
fun text(@StringRes id: Int, vararg args: Any): UiText = UiText.Res(id, args.toList())
fun plain(value: String): UiText = UiText.Plain(value)
fun UiText.resolve(resources: Resources): String      // getString(id, args) with nested UiText resolved first

/** The answer of a call that can fail in a way the listener is told about. */
sealed interface Outcome<out T> {
    data class Done<T>(val value: T) : Outcome<T>
    data class Failed(val message: UiText) : Outcome<Nothing>
}

/** A playlist or album card: what the old code passed around as a JSONObject (main-4 §1.15). */
@Immutable
data class Playlist(
    val source: String,
    val id: String,
    val title: String,
    val owner: String,
    val artwork: String,
    val album: Boolean,      // Catalog.album(card)
    val json: String,        // the card exactly as stored or received; data turns it back into a JSONObject for the engine
) { val key: String get() = "$source:$id" }

/** main-4 §1.17. kind is "playlist", "album" or "artist" ("favorites" pins of an old build are skipped on read). */
@Immutable
data class Pin(val kind: String, val key: String, val title: String, val playlist: Playlist? = null) {
    companion object {
        fun playlist(p: Playlist) = Pin("playlist", p.key, p.title, p)
        fun album(track: Track) = Pin("album", albumKey(track), track.album)
        fun artist(name: String) = Pin("artist", name, name)
    }
}

/** A service's home page or a genre page (main-1 §1.11). */
@Immutable
sealed interface FeedItem {
    data class Song(val track: Track) : FeedItem
    data class Collection(val playlist: Playlist) : FeedItem        // playlist.album says which of the two
}
@Immutable
data class FeedSection(val title: String, val items: List<FeedItem>) {
    val songs: List<Track> get() = items.mapNotNull { (it as? FeedItem.Song)?.track }
}
@Immutable data class HomeFeed(val quickPicks: List<Track>, val sections: List<FeedSection>)
@Immutable data class HomeFeedState(val feed: HomeFeed? = null, val loading: Boolean = false, val failed: Boolean = false)

/** An artist's page as a service gives it (openArtist, openCatalogArtist, goArtist). */
@Immutable
data class ArtistPage(val name: String, val artwork: String, val songs: List<Track>, val albums: List<Playlist>)

/** A change to one song that an OPEN detail page must follow in place (the old code patched `results`):
 *  "Remove only" of the song menu takes the song out of the page, the tag editor replaces it. */
@Immutable
sealed interface LibraryEdit {
    data class Removed(val track: Track) : LibraryEdit      // drop every row with track.key()
    data class Retagged(val track: Track) : LibraryEdit     // replace the row with the same key() by this one
}

/** What a detail page is opened for. The detail package turns it into a page (main-2 §1.4, main-4 §1.15). */
@Immutable
sealed interface DetailRequest {
    /** Songs already in hand: a library album or artist, the duplicates list. */
    data class Songs(val kind: UiText, val title: String, val meta: String, val cover: Track?,
                     val artwork: String = "", val tracks: List<Track>) : DetailRequest
    data class OfPlaylist(val playlist: Playlist) : DetailRequest                                  // loadPlaylist
    data class YouTubeArtist(val id: String, val name: String, val artwork: String) : DetailRequest // openArtist
    data class CatalogArtist(val source: String, val id: String, val name: String) : DetailRequest  // openCatalogArtist
    data class ArtistOf(val track: Track, val own: List<Track>) : DetailRequest                    // goArtist, service has a catalogue
}

/** A mood or genre tile of the search page; json is the tile as YouTube Music sent it. */
@Immutable data class Genre(val title: String, val json: String)

enum class SongSort(val stored: String, @StringRes val label: Int) {
    Default("default", R.string.sort_default), AddedNew("added_new", R.string.sort_added_new),
    AddedOld("added_old", R.string.sort_added_old), Title("title", R.string.sort_title),
    TitleDesc("title_desc", R.string.sort_title_desc), Artist("artist", R.string.sort_artist),
    Album("album", R.string.sort_album), Duration("duration", R.string.sort_duration);
    companion object { fun of(stored: String): SongSort }      // unknown -> Default
}

val LYRIC_SERVICES: List<String>           // LYRIC_SERVICES, main-5 §1.8, same order
val LYRIC_SERVICE_NAMES: List<String>      // LYRIC_SERVICE_NAMES, same index

// Names two packages show (the scrobbling page and the scrobbling row of General settings; the language
// picker and the language row of General settings). Never translated.
val SCROBBLE_SERVICES: List<String>        // "lastfm", "librefm", "listenbrainz", "maloja", "tealfm": Scrobbler.SERVICES, same order
val SCROBBLE_NAMES: List<String>           // "Last.fm", "Libre.fm", "ListenBrainz", "Maloja", "teal.fm"
fun scrobbleName(service: String): String  // SCROBBLE_NAMES[max(0, SCROBBLE_SERVICES.indexOf(service))], main-3 §1.4
val LANGUAGE_TAGS: List<String>            // "", "zh-TW", "zh-CN", "en", "ja", "ko", "es" (main-3 §1.17)
val LANGUAGE_NAMES: List<String?>          // null, "繁體中文", "简体中文", "English", "日本語", "한국어", "Español"

// Pure helpers the old file had as small methods; used by several packages.
fun firstArtist(track: Track): String              // artist text before the first ", "
fun albumKey(track: Track): String                 // album.trim() + "\u0000" + firstArtist(track)
fun clock(ms: Long): String                        // m:ss, Locale.ROOT, negatives as 0
fun spotifyTrackId(text: String): String?          // spotifyId(), main-1 §1.6
fun megabytes(bytes: Long): String                 // main-3 §1.18
```

### 5.3 Playback state (`data/PlaybackState.kt`)

```kotlin
enum class PlayerMode(val stored: String) { Cover("cover"), Lyrics("lyrics"), Queue("queue");
    companion object { fun of(stored: String): PlayerMode } }      // anything else -> Queue (wideMode())

@Immutable
data class QueueState(
    val tracks: List<Track> = emptyList(),    // PlaybackService.queue()
    val index: Int = -1,                      // PlaybackService.index()
    val played: List<Int> = emptyList(),      // PlaybackService.played()
)

/** Everything the interface shows about what plays, except the running time. One instance is shared by the whole UI. */
@Immutable
data class PlaybackState(
    val track: Track? = null,          // nowTrack(): the paired computer's song while following, else PlaybackService.current
    val playing: Boolean = false,      // nowPlays()
    val loading: Boolean = false,      // nowLoading(): never true while following
    val shuffle: Boolean = false,      // nowShuffle()
    val repeat: Int = 0,               // nowRepeat(): 0 off, 1 all, 2 one
    val preview: Boolean = false,      // PlaybackService.preview && WebAccount.is(track.source): the 30 s preview mark of the bars
    val favorite: Boolean = false,     // of track: the library's answer, or the computer's while following
    val following: Boolean = false,    // following(): the song shown is the computer's and the phone is silent
    val computer: String = "",         // the paired computer's name while following (for R.string.desktop_playing_there)
    val phoneTrack: Track? = null,     // PlaybackService.current whatever is shown
    val sounding: Boolean = false,     // sounding(): the phone has a song that plays or loads
    val sleepAt: Long = 0L,            // PlaybackService.sleepAt
    val queue: QueueState = QueueState(),   // the phone's queue; shown as it is while following too
    val video: Boolean = false,        // PlaybackService.playerView() != null: there is a YouTube picture to show
)

/** The running time, on its own flow so that a tick recomposes only what shows time. */
@Immutable
data class PlaybackProgress(
    val positionMs: Long = 0L,         // nowPosition() when it was read
    val durationMs: Long = 0L,         // nowDuration()
    val at: Long = 0L,                 // SystemClock.elapsedRealtime() of that reading (the old lastPositionAt)
    val running: Boolean = false,      // the time moves: playing and not loading
) {
    /** The position now: runs on between readings, capped at the duration when that is known. */
    fun now(clock: Long = SystemClock.elapsedRealtime()): Long =
        if (!running) positionMs
        else (positionMs + (clock - at)).let { if (durationMs > 0) it.coerceAtMost(durationMs) else it }
}
```

### 5.4 Preferences (`data/Prefs.kt`)

```kotlin
/** One key of the SharedPreferences file "view". T is String, Boolean, Int, Long or Set<String>. */
class Pref<T : Any>(val key: String, val default: T)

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

/** traditionalLyrics(), main-4 §1.12: the stored value, or by locale when the key is absent. */
fun SettingsRepository.traditionalLyrics(locale: Locale = Locale.getDefault()): Boolean
/** lyricScale(): clamped to 70..150. */
fun SettingsRepository.lyricScale(): Int
```

The `contracts` builder checks every key, type and default above against the storage tables of the five specs
(main-1 §2.2, main-2 §2.2, main-3 §2.2, main-4 §2.2, main-5 §2.2) and adds any `view` key those tables have and
this list lacks, named in PascalCase after the key. A key of another file (`updates`, `scrobbling`,
`<provider>_library`, `radio`, `offline`, `playback`, ...) is read and written only by the repository that owns
that file (section 7).

### 5.5 Shared repositories (`data/Repositories.kt`)

Every function may be called from the main thread. `suspend` functions switch to `Dispatchers.IO` themselves.
Flows are hot `StateFlow`s kept by the repository (one instance per process), safe to collect from any screen.

```kotlin
class AppScopes(
    val app: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    val io: CoroutineDispatcher = Dispatchers.IO,
    val default: CoroutineDispatcher = Dispatchers.Default,
)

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

// Also in data/core/EngineStringsRepository.kt, for MainActivity alone (section 6.3):
/** Languages.Holder behind a name the activity may use: the activity's resources with the pack over them. */
class PackedResources { fun get(context: Context, base: Resources): Resources }
/** attachBaseContext below API 33: `base` with the language of view/language applied; `base` itself from 33. */
fun languageContext(base: Context): Context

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
    val edited: SharedFlow<Playlist>             // a playlist whose songs were changed through this repository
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
    fun size(bytes: Long): String                // Offline.size
}

// ---- services ---------------------------------------------------------------------------------------------
@Immutable
data class ServiceState(val source: String, val signedIn: Boolean, val busy: Boolean = false,
                        val status: UiText? = null)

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
}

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
```

### 5.6 Container (`data/Repositories.kt` declares it, `data/AppContainer.kt` implements it)

```kotlin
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

// data/AppContainer.kt (data-services): every property `by lazy`, constructor injection, no reflection.
class AppContainer private constructor(override val app: Application) : Container {
    companion object { fun of(context: Context): AppContainer }   // one per process
}
```

A screen package's own repository:

```kotlin
// data/casting/CastRepository.kt
interface CastRepository { ... }
internal class EngineCastRepository(private val c: Container) : CastRepository { ... }
val Container.cast: CastRepository get() = single(CastRepository::class) { EngineCastRepository(it) }
```

Engine objects that must be one per process are shared the same way; `data-core` declares them in
`data/core/Engine.kt` and every data file uses these and never makes its own:

```kotlin
/** The Library, the Spotify account and the one YouTubeAccount whose `ready` flag everybody reads. */
class EngineHandles(app: Application) {
    val library: Library by lazy { Library(app) }
    val spotify: SpotifyAccount by lazy { SpotifyAccount.get(app) }
    val youtube: YouTubeAccount by lazy { YouTubeAccount(app) }
}
val Container.engine: EngineHandles get() = single(EngineHandles::class) { EngineHandles(it.app) }

// The one place engine JSON becomes a model and back. Every data file uses these; none writes its own.
fun playlistOf(card: JSONObject): Playlist            // source, id, title, owner, artwork, album = Catalog.album(card), json = card.toString()
fun Playlist.card(): JSONObject                       // JSONObject(json)
fun tracksOf(array: JSONArray?): List<Track>          // Track.from per entry; an entry that does not parse is skipped
fun sectionOf(section: JSONObject): FeedSection?      // main-1 §1.11 item rules; null when it has no usable item
fun feedOf(feed: JSONObject): HomeFeed                // quick_picks + sections
/** why(e): the log text of a failure, diagnostic code plus HTTP status or "rejected" (main-2 index). */
fun why(e: Exception): String
```

Data code that changes the library through `engine.library` calls `library.invalidate()` afterwards; code that
signs a service in or out calls `accounts.refresh()` and, where the spec calls `forgetHome`, `home.forget(source)`;
where the old code bumped `spotifyRevision` / `youtubeRevision` it calls `sync.cancel(source)`; where it sent
`PlaybackService.command(this, "stop")` it calls `playback.stop()` under the same condition, read from
`playback.state.value.phoneTrack`.

### 5.7 Navigation (`state/Navigation.kt`, package `org.sonora.personal.state`)

```kotlin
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
        /** A stored page name; "explore" is Search, "subscriptions" is Artists; null for anything else. */
        fun of(id: String): Destination?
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

@Immutable data class NavEntry(val id: Long, val destination: Destination)
@Immutable data class OverlayEntry(val id: Long, val overlay: Overlay)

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
    /** openNowPlaying(): nothing with no song. A mode is first stored in view/wide_mode (the bar's lyrics key). */
    fun openPlayer(mode: PlayerMode? = null)
    fun closePlayer()
}
```

A new `NavEntry` gets a new `id` every time, also when the same destination is opened again. A page's ViewModels
and its saved UI state (scroll position) live exactly as long as its entry is `current` or in `below`: going back
to a detail page shows it as it was left, as the old `detailStack` did.

### 5.8 Features (`ui/Feature.kt`, package `org.sonora.personal.ui`)

```kotlin
/** What a screen package gives the shell. One `@Keep object XxxFeature : Feature` per package. */
interface Feature {
    val pages: Set<KClass<out Destination>> get() = emptySet()
    val overlays: Set<KClass<out Overlay>> get() = emptySet()
    val slots: Set<Slot> get() = emptySet()
    /** The whole area under the title bar and status line. Called only for a class in [pages]. */
    @Composable fun PageContent(destination: Destination) {}
    /** Called only for a class in [overlays]. Draws its own Dialog / DropMenu / drawer; calls dismiss when done. */
    @Composable fun OverlayContent(overlay: Overlay, dismiss: () -> Unit) {}
    @Composable fun SlotContent(slot: Slot, modifier: Modifier) {}
    /** Composed once under the root for as long as the interface is composed: work a feature starts by itself
     *  (the update check, the offer to link a computer, the first-run question). Draws its own dialogs. */
    @Composable fun Background() {}
}

/** Every feature object of the app, by class name. */
val FEATURE_CLASSES: List<String> = listOf(
    "org.sonora.personal.ui.home.HomeFeature",
    "org.sonora.personal.ui.songs.SongsFeature",
    "org.sonora.personal.ui.collections.CollectionsFeature",
    "org.sonora.personal.ui.detail.DetailFeature",
    "org.sonora.personal.ui.search.SearchFeature",
    "org.sonora.personal.ui.songmenu.SongMenuFeature",
    "org.sonora.personal.ui.casting.CastingFeature",
    "org.sonora.personal.ui.downloads.DownloadsFeature",
    "org.sonora.personal.ui.accounts.AccountsFeature",
    "org.sonora.personal.ui.servers.ServersFeature",
    "org.sonora.personal.ui.scrobbling.ScrobblingFeature",
    "org.sonora.personal.ui.desktop.DesktopFeature",
    "org.sonora.personal.ui.settings.SettingsFeature",
    "org.sonora.personal.ui.playbacksettings.PlaybackSettingsFeature",
    "org.sonora.personal.ui.themes.ThemesFeature",
    "org.sonora.personal.ui.language.LanguageFeature",
    "org.sonora.personal.ui.nowplaying.NowPlayingFeature",
    "org.sonora.personal.ui.lyrics.LyricsFeature",
    "org.sonora.personal.ui.local.LocalMusicFeature",
)
```

| package key | directory name | feature object | pages | overlays | slots | Background |
|---|---|---|---|---|---|---|
| `home` | `home` | `HomeFeature` | Home | | | |
| `library-songs` | `songs` | `SongsFeature` | History, Songs, Favorites | | | |
| `library-collections` | `collections` | `CollectionsFeature` | Albums, Artists, Playlists | PinMenu | | |
| `detail` | `detail` | `DetailFeature` | Detail | | | |
| `search` | `search` | `SearchFeature` | Search, GenrePage | | | |
| `song-menu` | `songmenu` | `SongMenuFeature` | | TrackMenu | | |
| `casting` | `casting` | `CastingFeature` | | PickPlayer, CastTo, CastControls, SpotifyDevices | | |
| `downloads-radio` | `downloads` | `DownloadsFeature` | Downloads, Radio | DownloadAll, RemoveStation | | |
| `accounts` | `accounts` | `AccountsFeature` | Accounts | AccountMenu, SpotifyClient | | |
| `server-login` | `servers` | `ServersFeature` | | ServerSignIn, ChooseLibraries | | |
| `scrobbling` | `scrobbling` | `ScrobblingFeature` | Scrobbling | | | |
| `desktop-link` | `desktop` | `DesktopFeature` | | DeviceMenu, DesktopActions | | offerDesktop |
| `settings` | `settings` | `SettingsFeature` | Settings | | | |
| `settings-playback` | `playbacksettings` | `PlaybackSettingsFeature` | | | PlaybackSettings | |
| `themes` | `themes` | `ThemesFeature` | | ThemeOffer | ThemeStrip | |
| `language-updates` | `language` | `LanguageFeature` | | LanguagePicker, UpdateCheck | | checkUpdate(false) |
| `now-playing` | `nowplaying` | `NowPlayingFeature` | | | NowPlaying | |
| `lyrics` | `lyrics` | `LyricsFeature` | | LyricServices | Lyrics | |
| `local-music` | `local` | `LocalMusicFeature` | | RemoveLocalSong, EditTags, LocalActions, ExportM3u | | askLocalMusic |

`ui/app/FeatureCatalog.kt` (app-shell) loads each name of `FEATURE_CLASSES` once
(`Class.forName(name).getField("INSTANCE").get(null) as Feature`; a class that is not there is skipped) and
answers `page(destination)`, `overlay(overlay)`, `slot(slot)`, `all`. A destination, overlay or slot nobody
offers is drawn as a plain text line `"<Name> is not built yet"` (an English literal in code, never seen in a
complete build, not a string resource). This is why the foundation compiles and runs before any screen exists,
why a screen package compiles with only the foundation, and why merging the screen packages needs no further
file. The catalog file carries, as a comment, the literal list (`listOf(HomeFeature, SongsFeature, ...)`) that
may replace the lookup once every package is merged.

Every feature object is declared exactly like this:

```kotlin
package org.sonora.personal.ui.home

@Keep
object HomeFeature : Feature {
    override val pages = setOf(Destination.Home::class)
    @Composable override fun PageContent(destination: Destination) { HomePage() }
}
```

### 5.9 Composition locals and ViewModels (`ui/Locals.kt`, package `org.sonora.personal.ui`)

```kotlin
val LocalContainer = staticCompositionLocalOf<Container> { error("no container") }
val LocalNavigator = staticCompositionLocalOf<AppNavigator> { error("no navigator") }
val LocalActions = staticCompositionLocalOf<AppActions> { error("no actions") }

/** How the window is laid out now. landscape = the old `landscape` field; pageWidth = pageWidth(): the page
 *  column's width (the display minus the open side panels). */
@Immutable data class WindowLayout(val landscape: Boolean, val pageWidth: Dp)
val LocalWindowLayout = compositionLocalOf { WindowLayout(false, 360.dp) }

/** The owner of the open page's (or overlay's) ViewModels: cleared when its NavEntry leaves the back stack. */
val LocalPageOwner = staticCompositionLocalOf<ViewModelStoreOwner> { error("no page owner") }
/** The activity: ViewModels that outlive a visit to a page (and a recreation). */
val LocalAppOwner = staticCompositionLocalOf<ViewModelStoreOwner> { error("no app owner") }

/** A ViewModel of the open page. `create` is called once per entry. */
@Composable
inline fun <reified VM : ViewModel> pageViewModel(key: String? = null, noinline create: (Container) -> VM): VM
/** A ViewModel that lives as long as the activity's ViewModelStore. */
@Composable
inline fun <reified VM : ViewModel> appViewModel(key: String? = null, noinline create: (Container) -> VM): VM

@Composable @ReadOnlyComposable fun UiText.resolve(): String          // through LocalContext.current.resources
@Composable fun <T : Any> Pref<T>.collect(): State<T>                 // LocalContainer.current.settings.flow(this), lifecycle-aware
```

Both helpers are `ViewModelProvider(owner.viewModelStore, factory)[key ?: VM::class.java.name, VM::class.java]`
inside `remember(owner, key)`; the factory calls `create(LocalContainer.current)`. Inside an overlay or a slot
`LocalPageOwner` is the owner of that overlay entry or of the page that places the slot.

Use `pageViewModel` by default. Use `appViewModel` only for what the old file kept in activity fields across
pages: the search box text and results, `settingsTab`, the deck positions `quickAt` / `songsAt`, the genres list,
the lyrics held in memory.

### 5.10 Shared actions (`state/AppActions.kt`)

```kotlin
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
```

`state/app/DefaultAppActions.kt` (package `app-actions`) is the one implementation; `app-shell` makes it once
(`remember(container, navigator) { DefaultAppActions(container, navigator) }`) and provides it as `LocalActions`:

```kotlin
/** Launches on c.scopes.app; holds no view and no activity (permissions and intents go through c.platform). */
class DefaultAppActions(private val c: Container, private val navigator: AppNavigator) : AppActions
```

What a pull reads again, page by page (the `switch` of `refreshPage`):

| page | `PageScaffold` | reads again |
|---|---|---|
| Home | `onRefresh = { ... }` | `home.again` for youtube, spotify, applemusic, deezer; `home.touch` for the ones shown; returns when none of them loads. No sync. |
| Songs, Albums, Favorites, History, Playlists | `sync = true` | the sync of the shown services, and the phone's songs when the filter is "local" |
| Artists | `sync = true, onRefresh = { ... }` | the same, and the followed artists of YouTube Music and Deezer are asked again |
| Detail | `onRefresh = { ... }` | a playlist's or album's songs, in place (`detailReplace`); nothing for any other kind of detail page |
| Search | `onRefresh = { ... }` | the query again when there are results; with none, the moods and genres are asked for again if they are not there |
| GenrePage, Downloads | (defaults) | nothing: the spinner turns for 700 ms (the old code only redrew the page) |
| Radio | `onRefresh = { ... }` | the server's stations |
| Settings, Accounts, Scrobbling | `refresh = false` | no pull at all |

### 5.11 Platform (`data/PlatformBridge.kt`)

```kotlin
/** The activity's side of pickers, consent screens and permissions. One per process, implemented in data-core
 *  over the Activity Result API. A pending request survives a recreation of the activity; it is lost if the
 *  process dies meanwhile (as the old fields `deleting`, `retagging`, `exporting` were). */
interface PlatformBridge {
    /** startActivityForResult. Null result = no activity could take the intent. One at a time; a second waits. */
    suspend fun forResult(intent: Intent): ActivityResult?
    /** startIntentSenderForResult (MediaStore delete / write requests). True = RESULT_OK. */
    suspend fun consent(sender: IntentSender): Boolean
    /** requestPermissions for one permission. */
    suspend fun permission(name: String): Boolean
    fun granted(name: String): Boolean
    /** shouldShowRequestPermissionRationale(name). False right after a refusal = refused for good: the system
     *  will not ask again, so the caller shows the dialog that leads to the phone's settings (main-5 §1.11). */
    fun rationale(name: String): Boolean
    /** startActivity. False = ActivityNotFoundException or no activity. */
    fun start(intent: Intent): Boolean
    fun recreate()
    /** For data code that must hand the engine an Activity (SpotifyAccount.login, SpotifyRemote.authorize). */
    fun <T> withActivity(use: (Activity) -> T): T?
    // Called by MainActivity only, in onCreate (before super.onStart) and onDestroy.
    fun attach(activity: ComponentActivity)
    fun detach(activity: ComponentActivity)
}
```

Callers build the intents exactly as the tables of main-5 §4.5 and main-3 §4 give them (action, type, categories,
extras, flags). The request codes of those tables are not used any more, except 991 and 0x5370 (F9).

### 5.12 Shared composables (`ui/components/`, package `org.sonora.personal.ui.components`)

Signatures are exact; looks and behaviour are the spec sections named. All read colours from
`SonoraTheme.palette`, so inside `NightTheme` they are the full screen player's.

```kotlin
// Glyph.kt: main-5 §1.13, "glyphResource" table and "Glyph.onDraw"
@DrawableRes fun glyphResource(kind: String): Int
/** The icon button. label = content description. size = the touch target (the icon is 20dp, 22dp when filled).
 *  Strong / weak colour by `active` and kind, the dot under an active shuffle / repeat, `single` = repeat one. */
@Composable fun Glyph(kind: String, @StringRes label: Int, modifier: Modifier = Modifier, size: Dp = 44.dp,
                      active: Boolean = false, filled: Boolean = false, single: Boolean = false,
                      tint: Color = Color.Unspecified, enabled: Boolean = true,
                      onLongClick: (() -> Unit)? = null, onClick: (() -> Unit)?)
/** The account key: the listener's picture as a 28dp circle, or the "user" glyph. */
@Composable fun AvatarGlyph(picture: Bitmap?, @StringRes label: Int, modifier: Modifier = Modifier,
                            size: Dp = 44.dp, onClick: () -> Unit)
/** tinted(drawable, colour, dp): a drawable in one colour at a fixed size. */
@Composable fun TintedIcon(@DrawableRes id: Int, tint: Color, size: Dp, modifier: Modifier = Modifier,
                           description: String? = null)

// Buttons.kt: pill(), button(), rule()
@Composable fun Pill(text: String, primary: Boolean, modifier: Modifier = Modifier, textSize: Int = 13,
                     enabled: Boolean = true, onClick: () -> Unit)
/** button(parent, label, action, primary): a 12sp Pill, 40dp high, 8dp top margin. */
@Composable fun PillButton(@StringRes label: Int, primary: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit)
@Composable fun Rule(modifier: Modifier = Modifier, color: Color = SonoraTheme.palette.border)

// Dialogs.kt: main-4 §1.1 (dialog(), evenButtons, field), main-3 §1.6 (choose), main-2 §1.8 (askName)
@Immutable data class DialogButton(val label: UiText, val enabled: Boolean = true, val closes: Boolean = true,
                                   val onClick: () -> Unit = {})
/** The themed dialog: title, body, and one row of equal-width buttons in the order negative, neutral, positive.
 *  A button with closes = false leaves the dialog open (the old "does not close by itself"). */
@Composable fun AppDialog(onDismiss: () -> Unit, title: String? = null, negative: DialogButton? = null,
                          neutral: DialogButton? = null, positive: DialogButton? = null,
                          content: @Composable ColumnScope.() -> Unit = {})
/** choose(title, labels, actions): a list, one action per label, and Cancel. Picking closes it. */
@Composable fun ChoiceDialog(title: UiText, labels: List<UiText>, onDismiss: () -> Unit, onPick: (Int) -> Unit)
@Composable fun SingleChoiceDialog(title: UiText, labels: List<UiText>, selected: Int, onDismiss: () -> Unit,
                                   onPick: (Int) -> Unit)
@Composable fun MultiChoiceDialog(title: UiText, labels: List<UiText>, checked: Set<Int>, onDismiss: () -> Unit,
                                  onDone: (Set<Int>) -> Unit)
@Composable fun ConfirmDialog(title: UiText, message: UiText?, confirm: UiText, onDismiss: () -> Unit,
                              onConfirm: () -> Unit)
/** askName(title, was, then): onName gets the trimmed text, only when it is not empty. */
@Composable fun NameDialog(title: UiText, initial: String, onDismiss: () -> Unit, onName: (String) -> Unit)
/** field(hint, inputType). */
@Composable fun FormField(value: String, onValueChange: (String) -> Unit, @StringRes hint: Int,
                          modifier: Modifier = Modifier, keyboard: KeyboardOptions = KeyboardOptions.Default,
                          password: Boolean = false)

// Menus.kt: main-2 §1.21 (dropMenu, placeMenu, menuWindow), main-3 §1.1 (menuRow, menuRule)
/** Remembers where a composable is in the window, to anchor a menu to it. */
@Stable class Anchor { var bounds: IntRect }
@Composable fun rememberAnchor(): Anchor
fun Modifier.anchor(anchor: Anchor): Modifier
/** The rounded, scrollable menu card, below its anchor or above it when there is no room, inside the visible frame. */
@Composable fun DropMenu(anchor: IntRect, onDismiss: () -> Unit, width: Dp = Dimens.MenuWidth,
                         content: @Composable ColumnScope.() -> Unit)
@Composable fun MenuRow(@DrawableRes mark: Int, tint: Color, label: String, chosen: Boolean = false, onClick: () -> Unit)
@Composable fun MenuRule()
@Immutable data class PopupItem(val label: UiText, val onClick: () -> Unit)
/** What was a platform PopupMenu (sort, pin menu, artist menu, theme variants). */
@Composable fun PopupList(anchor: IntRect, items: List<PopupItem>, onDismiss: () -> Unit)

// Artwork.kt: section 6.4
@Composable fun TrackArtwork(track: Track?, modifier: Modifier = Modifier, placeholder: String = "music", corner: Dp = 6.dp)
@Composable fun UrlArtwork(address: String, modifier: Modifier = Modifier, placeholder: String = "queue", corner: Dp = 6.dp)
/** placeholder(glyph): a muted icon on a rounded background. */
@Composable fun ArtPlaceholder(glyph: String, modifier: Modifier = Modifier, corner: Dp = 6.dp)

// Cards.kt: main-2 §1.3, main-1 §1.11
@Immutable sealed interface Art {
    data class OfTrack(val track: Track, val placeholder: String = "music") : Art
    data class OfUrl(val address: String, val placeholder: String = "queue") : Art     // empty address = placeholder only
    data class None(val placeholder: String) : Art
}
/** card(art, title, sub, round, action): square or round picture, title, muted line. onLongClick gets the card's bounds. */
@Composable fun CoverCard(art: Art, title: String, sub: String, modifier: Modifier = Modifier, round: Boolean = false,
                          onLongClick: ((IntRect) -> Unit)? = null, onClick: () -> Unit)
/** strip(): a horizontally scrolling row; its cards are Dimens.CardWidth wide, Dimens.CardGap apart. */
@Composable fun CardStrip(modifier: Modifier = Modifier, content: LazyListScope.() -> Unit)
/** columns(upright, cardWidth): fixed upright, as many as fit sideways. */
fun columnsFor(layout: WindowLayout, upright: Int, cardWidth: Dp): Int
/** grid(...): rows of `columns` equal-width cells as items of the page's lazy column. */
fun LazyListScope.gridItems(count: Int, columns: Int, key: (Int) -> Any, rowHeight: Dp? = null,
                            item: @Composable (Int) -> Unit)
/** playlistCard(card), main-2 §1.2: UrlArtwork (placeholder "queue"), the title, "owner · source label" (the
 *  label alone without an owner); a tap is LocalActions.openPlaylist, a long press Overlay.PinMenu(Pin.playlist(card),
 *  the card's bounds). Used by the Playlists page (grid) and by the home page's "Your playlists" strip. */
@Composable fun PlaylistCard(playlist: Playlist, modifier: Modifier = Modifier)
/** shelf(section, provider), with shortcuts(items) for an untitled section when provider == null. */
@Composable fun FeedShelf(section: FeedSection, provider: String? = null)
/** homeCard(item, songs). */
@Composable fun FeedCard(item: FeedItem, songs: List<Track>, modifier: Modifier = Modifier)
/** serviceMarks(): the nine marks and the chevron of the settings row. */
@Composable fun ServiceMarks(modifier: Modifier = Modifier)

// Page.kt: main-1 §1.1, §1.5, §1.7; main-2 §1.3
/** A page: one lazy column with the page's paddings and pull to refresh. A pull calls
 *  LocalActions.refresh(sync, onRefresh ?: {}): the table at the end of 5.10 says what each page passes.
 *  refresh = false: no pull at all (Settings, Accounts, Scrobbling). header stays above the list (the search box). */
@Composable fun PageScaffold(modifier: Modifier = Modifier, refresh: Boolean = true, sync: Boolean = false,
                             onRefresh: (suspend () -> Unit)? = null,
                             listState: LazyListState = rememberLazyListState(),
                             header: (@Composable () -> Unit)? = null, content: LazyListScope.() -> Unit)
@Composable fun PageTitle(text: String, modifier: Modifier = Modifier)
@Composable fun SectionTitle(text: String, modifier: Modifier = Modifier, onMore: (() -> Unit)? = null)
@Composable fun EmptyBox(@StringRes message: Int, modifier: Modifier = Modifier)     // empty(int)
@Composable fun PageNote(text: String, modifier: Modifier = Modifier)                // pageNote

// SettingRows.kt: main-4 §1.7.2
@Composable fun SettingSection(@StringRes title: Int)
@Composable fun SettingGroup(@StringRes label: Int)
@Composable fun SettingRow(title: String, detail: String? = null, onClick: (() -> Unit)? = null,
                           control: (@Composable () -> Unit)? = null)
@Composable fun ValueText(value: String)
@Composable fun ValueChevron(value: String)
@Composable fun ValueIcon(@DrawableRes icon: Int)
@Composable fun ValueLink(value: String)
@Composable fun ToggleSwitch(on: Boolean, onChange: (Boolean) -> Unit)
@Composable fun Segmented(labels: List<Int>, selected: Int, onPick: (Int) -> Unit)
@Composable fun Stepper(value: String, onLess: () -> Unit, onMore: () -> Unit)

// SlideDrawer.kt: main-4 §1.16.1 (the class SlideDrawer): scrim, slide in, drag to close, fling, tap outside
@Composable fun SlideDrawer(onClosed: () -> Unit, width: Dp, right: Boolean = false,
                            content: @Composable (close: () -> Unit) -> Unit)

// SeekBar.kt: main-1 §1.3 (seekBar): while dragged it shows the finger's place and seeks on release
@Composable fun SeekBar(progress: PlaybackProgress, onSeek: (Long) -> Unit, modifier: Modifier = Modifier,
                        color: Color = SonoraTheme.palette.progress, onDrag: (Long?) -> Unit = {})

// SongTable.kt: main-1 §1.10
/** The key of the song that plays, for songTable. */
@Composable fun playingKey(): String?
/** The song table as items of the page's lazy column. Rows are keyed keyPrefix + index + track.key(). A tap is
 *  onPlay(index); a long press is onMenu(track) (the caller shows Overlay.TrackMenu(track, playlist, tracks)).
 *  Drawn here, per main-1 §1.10: the count line, the number, cover, title, the second line with its marks
 *  ("↓ " downloaded, "⋯ " waiting: DownloadsRepository; "AI · ": CatalogRepository.aiMarks; a station shows its
 *  host), the duration, the playing look, and the heart of each row, which calls LocalActions.toggleFavorite
 *  and follows LibraryRepository (favoriteKeys). */
fun LazyListScope.songTable(tracks: List<Track>, playingKey: String?, keyPrefix: String = "song",
                            countLine: Boolean = false, onPlay: (Int) -> Unit, onMenu: (Track) -> Unit)
@Composable fun SongRow(track: Track, number: Int, playing: Boolean, modifier: Modifier = Modifier,
                        onClick: () -> Unit, onLongClick: () -> Unit)

// SortButton.kt: main-1 §1.8. Reads and writes the pref itself; the caller re-sorts by collecting the pref.
@Composable fun SortButton(list: Pref<String>, modifier: Modifier = Modifier)

// CollectionHeader.kt: main-1 §1.9
@Composable fun metaLine(tracks: List<Track>, prefix: String): String                // meta(list, prefix)
/** Cover, kind, title, meta, Play, Shuffle, "Download all" (through LocalActions), and an extra control.
 *  placeholder = the glyph shown when there is neither a cover song nor an address: "music", "heart" (Favorites)
 *  or "download" (Downloads). downloadAll = false leaves the "Download all" key out (the Downloads page; elsewhere
 *  the key shows when at least one of the songs can be downloaded). */
@Composable fun CollectionHeader(kind: String, title: String, meta: String, cover: Track?, artwork: String,
                                 tracks: List<Track>, modifier: Modifier = Modifier,
                                 placeholder: String = "music", downloadAll: Boolean = true,
                                 extra: (@Composable () -> Unit)? = null)

// QueueList.kt: main-5 §1.6 (drawQueue, queueLabel, queueRow): history, now playing, up next, resting scroll
/** highlight = the colour of the playing row's title (semibold): Unspecified = palette.text (side panel, drawer);
 *  the full screen player passes its accent. History rows are drawn at alpha 0.55. The playing row has the
 *  filled palette.rowActive background except inside the player (palette.night), where it has none. An empty
 *  queue is the line R.string.queue_empty. A tap is PlaybackRepository.playQueued(track, index). */
@Composable fun QueueList(modifier: Modifier = Modifier, highlight: Color = Color.Unspecified)
```

The shell's panels (`ui/app/`, package `org.sonora.personal.ui.app`, built by `shell-panels`, placed by
`app-shell` only):

```kotlin
/** fillMenu(menu, close): logo (upright), page rows, library rows, pinned rows or the hint. */
@Composable fun SidebarContent(modifier: Modifier = Modifier, logo: Boolean, onNavigate: () -> Unit = {})
@Composable fun PortraitSidebar(onClosed: () -> Unit)                 // navigation(): SlideDrawer + SidebarContent
@Composable fun MiniPlayer(modifier: Modifier = Modifier)             // createPlayer + what updatePlayer kept fresh
@Composable fun PlayerBar(modifier: Modifier = Modifier)              // createBar + seekBar; toggles Prefs.QueueOpen itself
/** The sideways queue column: the heading R.string.queue, then VideoPanel (placed by this composable), then
 *  QueueList. app-shell composes it only while Prefs.QueueOpen is true. */
@Composable fun QueuePanel(modifier: Modifier = Modifier)
@Composable fun QueueDrawer(onClosed: () -> Unit)                     // showQueue()
/** showVideo(): draws nothing unless PlaybackState.video, the song is a YouTube song and Prefs.ShowVideo. The
 *  title line with the close key (glyph "close", R.string.stop -> PlaybackRepository.stop()), then the picture,
 *  16:9 of the panel's width, at most 150dp high when sideways with the queue folded. Paddings 16/8/16/8dp
 *  upright, 12/0/12/4dp sideways. */
@Composable fun VideoPanel(modifier: Modifier = Modifier)
```

The service owns ONE video view, so exactly one `VideoPanel` is composed at a time (`placeVideo`): upright,
`app-shell` puts it between the status line and the page; sideways with the queue open it is the one inside
`QueuePanel` and `app-shell` composes none; sideways with the queue folded `app-shell` puts it between the status
line and the page.

---------------------------------------------------------------------------------------------------------------

## 6. How the fixed questions are answered

### 6.1 Theme: from `Themes` to Compose

1. `EngineThemeRepository` reads `view/theme` (default `"system"`), calls `Themes.palette(app, id)` and
   `Themes.light(background)`, builds `paletteOf(map, light)` and publishes `ThemeState(id, palette)`.
   `choose(id)` writes the pref and re-reads. `refresh()` re-reads; `MainActivity.onCreate` calls it (dark mode
   change recreates the activity) and the themes package calls it after installing or removing a theme.
2. `SonoraApp` collects `theme` and wraps everything in `SonoraTheme(palette)`. Changing the theme recomposes;
   there is no `rebuild()`.
3. `ui/app/SystemBars.kt` paints the window as `applyPalette` did: window background, status bar and navigation
   bar = `palette.background`, light bar icons by `palette.light`; and `systemBars(boolean)` (main-5 §4.8):
   from API 30 the system bars are HIDDEN WHENEVER THE WINDOW IS SIDEWAYS, player open or not (swipe shows them
   for a moment: `BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE`; cut-out mode `SHORT_EDGES`), and shown upright (cut-out
   mode `DEFAULT`). The old code did this in `onCreate`, in `rebuild()` and when the player closed; here it is
   one `LaunchedEffect(landscape)`. Upright the full screen player hides nothing: it draws under transparent
   bars and keeps clear of them with its own insets. Below API 30 nothing is hidden.
4. The app's own palette is `AppPalette` (the thirteen colours the specs name). Screens use it for everything.
5. The Material scheme exists so that Material widgets (Switch, Slider, text fields, ripples, dialogs' surfaces)
   fit without per-call colours. `colorSchemeOf(p)` starts from `lightColorScheme()` when `p.light`, else
   `darkColorScheme()`, and sets:

| Material role | palette |
|---|---|
| `primary`, `secondary`, `inversePrimary` | `primary` |
| `onPrimary`, `onSecondary` | `onPrimary` |
| `primaryContainer`, `secondaryContainer`, `tertiaryContainer` | `active` |
| `onPrimaryContainer`, `onSecondaryContainer`, `onTertiaryContainer` | `text` |
| `tertiary` | `progress` |
| `onTertiary` | `background` |
| `background`, `surface`, `surfaceDim`, `surfaceContainerLowest` | `background` |
| `onBackground`, `onSurface`, `inverseSurface` | `text` |
| `surfaceContainerLow`, `surfaceContainer`, `surfaceContainerHigh`, `surfaceBright` | `card` |
| `surfaceVariant`, `surfaceContainerHighest` | `mutedBackground` |
| `onSurfaceVariant` | `muted` |
| `inverseOnSurface` | `background` |
| `outline` | `border` |
| `outlineVariant` | `rowBorder` |
| `surfaceTint` | `Color.Transparent` (no tonal tint on raised surfaces) |
| `scrim` | `Color.Black` |
| `error` and its three companions | Material's defaults for the light or dark scheme |

6. The full screen player ignores the theme (main-5 §1.4): it is wrapped in `NightTheme { }`, where `text` is
   white and `muted` is `NightMuted`; its accent comes from the cover (`paintWide`). `Glyph` needs no "am I in
   the player" test any more: it reads the palette it is given.
7. The miniature theme cards (`ThemeMini`) draw from raw `Map<String, Int>` palettes the themes package reads
   itself (`Themes.palette(app, variant)`); they use `paletteOf` for the lookup with the grey fallback.

### 6.2 Fonts

`Inter` is the one font family (`R.font.inter_regular` as Normal, `R.font.inter_semibold` as SemiBold; the old
`inter` and `interBold`). `SonoraTheme` sets `SonoraTypography` (every Material style in Inter) and
`LocalTextStyle = AppType.body`, so a bare `Text` is already Inter. Sizes are the spec's sp numbers through
`AppType.text(size, semibold)`. All styles set `PlatformTextStyle(includeFontPadding = false)`, as the old
`text()` did. There is no bold other than SemiBold and no italic.

### 6.3 Texts and language packs

- `MainActivity` keeps the two overrides the old one had, delegating to `data-core`:
  `override fun getResources() = packed.get(this, super.getResources())` where `packed` is a field
  `private val packed = PackedResources()` (a thin wrapper of `Languages.Holder`), and
  `override fun attachBaseContext(base)` = `super.attachBaseContext(languageContext(base))`, which below API 33
  applies pref `view/language` with `createConfigurationContext` (main-3 §1.17) and from 33 returns `base`.
- Compose's `stringResource` reads `LocalContext.current.resources`; `LocalContext` is the activity; so every
  `stringResource` call, in pages, dialogs and popups alike, gets the pack's text where the pack has one and the
  built-in text otherwise, exactly as `getString` did. Nothing else is needed for composables, provided R7 holds
  (plurals and arrays would bypass the pack; a composable that used the application context would too).
- Views made by `AndroidView` get the activity as their context, so they are covered as well.
- Toasts are resolved by the shell with the activity's resources (`UiText.resolve(activity.resources)`).
- Data code that needs a finished string uses `StringsRepository.string`, which is `Languages.string(app, ...)`,
  the engine's own path for code without a screen.
- Changing the language: `StringsRepository.setLanguage(tag)`; from API 33 `LocaleManager` recreates the
  activity, below it the caller calls `PlatformBridge.recreate()`. Installing or removing a pack: the language
  package calls `Languages.install` / `remove` in its own repository, then `strings.packsChanged()`, then
  recreates the activity when the pack is the one in use (main-3 §1.17). `SonoraApp` is additionally wrapped in
  `key(strings.revision)`, so even without a recreation every text is read again after a pack change.

### 6.4 Pictures

`TrackArtwork` and `UrlArtwork` are a `Box` clipped to the corner radius with `ArtPlaceholder` underneath and,
on top, `AndroidView(factory = { ImageView(it) }, update = { view -> ... }, onReset = { loader.clear(it) })`.
`update` compares the wanted key (`track.id + "|" + track.artwork`, or the address) with the one it bound last
(kept in the view's tag slot of its own, not `R.id.artwork_key`); when it differs it calls `loader.clear(view)`
and then `loader.bind(view, track)` / `loader.bind(view, address)`. `EngineArtworkLoader.bind` is
`Artwork.load(app, view, track, executor)` / `Artwork.url(app, view, address, executor)` with the data layer's
own three-thread executor (the old `io`). The engine keeps doing what it did: memory cache, down-sampling,
centre crop, and dropping an answer that arrives for a view since bound to something else. `onReset` makes the
view reusable in lazy lists. An empty address or a null track shows the placeholder only.

Where a `Bitmap` itself is needed (the blurred backdrop and accent colour of the full screen player), `ArtworkLoader.bitmap(track)` suspends over `Artwork.bitmap(app, track)`.
`MainActivity.onTrimMemory` reaches `ArtworkLoader.trim()` through `UiLifecycle`.

### 6.5 Playback: one repository, one state

Today `MainActivity` learns what plays in four ways: static fields of `PlaybackService`; the broadcast
`PlaybackService.UPDATE`; its own 33 / 250 ms lyric timer that runs the time on between broadcasts; and, when a
computer is paired, a 500 ms tick that asks `DesktopLink.current` and lays the computer's song over the phone's.

`EnginePlaybackRepository` (data-playback) is the only place that does any of this:

- `ServiceWatch` registers the receiver for `PlaybackService.UPDATE` on the application context
  (`RECEIVER_NOT_EXPORTED` from API 33, else with the permission `packageName + ".INTERNAL"`), from
  `uiCreated()` to `uiDestroyed()`. On every broadcast it reads the statics and `queue()` / `index()` /
  `played()` on the main thread and hands a snapshot to the repository. Extra `"error"`:
  `R.string.spotify_open_app` runs the "open the Spotify app" path (`openSpotify`, main-1 §1.17, with its retry
  queue and the 2500 ms retry on the next `uiResumed()`); any other non-zero id is `messages.toast(id)`.
- `uiStarted()` sets `PlaybackService.watched = true` and takes a snapshot at once; `uiStopped()` sets it false.
  `uiResumed()` calls `PlaybackService.playerAway(false)`, `uiPaused()` `playerAway(true)`.
- `DesktopFollow` holds the follow fields and rules of main-3 §1.16 (`followTick` as a `delay(500)` loop that
  runs only while in front, sync on and paired; `askComputer` one at a time; `followed`; the waiting connection
  of `awaitDesktop` / `leaveDesktop` on `uiResumed()` / `uiPaused()`).
  `DesktopFollow` (data-playback) and `EngineDesktopRepository` (data-desktop) meet only through the
  interfaces: `DesktopFollow` collects `desktop.link` and `settings.flow(Prefs.DesktopFollow)`. Whenever the UI
  is in front and `link.paired` it does `awaitDesktop()` (start following with the counters reset, open the
  waiting connection): on `uiResumed()`, and when a pairing succeeds while in front. When the UI leaves the
  front or the pairing ends it does `leaveDesktop()`. Turning the sync off stops the loop and drops the
  computer's song (`switchFollowing`); turning it on starts it again. A push from the computer on the waiting
  connection is `desktop.takeFromDesktop()`.
- The repository combines the two into `PlaybackState` with the `now*` rules: the computer's song is shown only
  while the phone is silent. `favorite` is `library.isFavorite(track)` (re-read when the library changes) or the
  computer's liked flag. `state` emits only when something other than the time changed (queue compared by keys
  and index, like the old drawn-signatures).
- `progress` emits on every broadcast and every follow answer: `positionMs`, `durationMs`, `at`, `running`.
  Nothing polls for the time. A composable that shows running time (seek bars, time labels, lyrics) reads
  `progress.now()` in a frame loop or a `delay` loop of its own while it is visible:
  `LaunchedEffect(progress) { while (isActive) { shown = progress.now(); delay(250) } }`; the lyrics use
  `withFrameNanos` while a timed line is on screen. This replaces `lyricTick`, `lastPosition`, `lastPositionAt`.
- Commands go the other way: `toggle()` etc. are the old `control(action)` (ask the computer first in the one
  special case, then `act`), `seekTo` is `seekNow`. `stop()`, `pausePhone()` and `togglePhone()` are the places
  where the old file sent a command to the phone's player without `control`; `holding(track)` is
  `PlaybackService.holding`. No other package names `PlaybackService` (N16).

Every part of the interface reads `LocalContainer.current.playback.state` / `.progress`. There is no
`updatePlayer()`: the mini player, the bar, the queue lists, the playing mark of song rows and the full screen
player each collect what they show.

### 6.6 `MainActivity`

`class MainActivity : ComponentActivity()` contains only:

| member | does |
|---|---|
| `attachBaseContext`, `getResources` | section 6.3 |
| `onCreate` | `AppContainer.of(this)`; `platform.attach(this)`; `theme.refresh()`; `lifecycle.onCreate()` (restores the accounts, registers the receiver, restores YouTube and syncs unless synced lately, warms the library); `setContent { SonoraApp(container) }`; `handleIntent(intent)` |
| `onNewIntent` | `setIntent`, `handleIntent` |
| `handleIntent` | main-5 §4.4, in this order: action `android.media.action.MEDIA_PLAY_FROM_SEARCH` -> `playback.playSearch(query ?: "")`; data for which `theme.isLink(text)` -> `navigator.show(Overlay.ThemeOffer(link))`; data for which `spotifyTrackId(text) != null` -> filter "all", `navigator.open(Destination.Search(query = link))`: the link stands in the search box and nothing is searched until the listener presses Search |
| `onStart`, `onResume`, `onPause`, `onStop`, `onDestroy`, `onTrimMemory` | `super`, then the same call on `container.lifecycle`; `onDestroy` also `platform.detach(this)` |
| `onActivityResult` | `super`, then `container.accounts.onActivityResult(code, result, data)` (codes 991 and 0x5370 only) |

There is no `onBackPressed` (a `BackHandler` in `SonoraApp` calls `navigator.back()` and is enabled while that
would do something), no `onConfigurationChanged`, no `onRequestPermissionsResult`. The starting page
(`view/start_page`, `view/last_page`) is chosen by `NavViewModel` when it is first created.

---------------------------------------------------------------------------------------------------------------

## 7. Storage: who reads and writes what

Formats do not change. Each store has one owner in `data`; nobody else touches it.

| store | keys | owner |
|---|---|---|
| prefs `view` | every key of `Prefs` | `SettingsRepository` (data-core). `pins` only through `PinsRepository`, `language` only through `StringsRepository`, `theme` only through `ThemeRepository`; `eq_on` / `eq_gains` are written by `Tuning.set` (settings-playback's repository) and only read through `Prefs` |
| prefs `<provider>_library` | `playlists`, `synced_at`, `sync_status` | `PlaylistsRepository` reads `playlists`; `SyncRepository` writes all three and is the only reader of `sync_status` (`status(source)`: the accounts cards and the empty Playlists page ask it); `AccountsRepository.youtubeSignedIn` removes `youtube_library/synced_at`; clearing the whole file on sign-out or on choosing another YouTube channel: the accounts package's repository, which then calls `playlists.reload()` |
| prefs `local_library` | `list:<id>` and the local playlists | `PlaylistsRepository` through `Playlists` |
| prefs `synced_library`, `favorites`, the library's own files | as the engine writes them | `LibraryRepository` through `Library` |
| prefs `sync_diagnostics` | `records` | written by `SyncDiagnostics.record` inside `SyncRepository` and `AccountsRepository`; copied to the clipboard (`SyncDiagnostics.copy`) by the accounts package's repository and by the settings package's repository (the row exists on both pages) |
| prefs `radio` | `stations` | downloads-radio's repository through `Radio` |
| prefs `offline` and the downloaded files | as `Offline` writes them | `DownloadsRepository` (`Offline.drop(source)` on sign-out: the accounts package's repository, as today) |
| prefs `playback` | `index`, `position`, `duration`, ... | the engine only |
| prefs `updates` | `checked`, `later` | language-updates' repository |
| prefs `scrobbling` | `on_<service>`, `source_<source>`, ... | scrobbling's repository through `Scrobbler`; the settings package's repository only asks `Scrobbler.linked(service)` for the value of its row |
| prefs `desktop` and `FavoriteLink`'s store | `name`, host, code | `DesktopRepository` through `DesktopLink` / `FavoriteLink` |
| prefs `deezer` | `profile` | the accounts package's repository |
| `filesDir/avatar.jpg` | JPEG 256x256 | `AvatarRepository` |
| `cacheDir/home-<provider>.json` | `{at, guest, feed}` | `HomeRepository` |
| `LyricCache` files | key formats `key|words` / `key|lines` and the services string, byte for byte (main-5 §1.7) | lyrics' repository |
| installed themes (`Themes.folder`) | theme files | themes' repository through `Themes` |
| language packs | pack files | language-updates' repository through `Languages` |
| `LocaleManager` application locales (API 33+) | the chosen language | `StringsRepository` |
| persisted URI permissions | picked files and folders (`keepAccess`) | local-music's repository |

---------------------------------------------------------------------------------------------------------------

## 8. Traceability: every member of the five indexes

"N" in the package column means "not carried over", with the row of section 9 that says why. Where two
packages are named, the first owns the behaviour and the second the part in brackets. A view-reference field
(a `TextView`, a `LinearLayout`, ...) has no counterpart in Compose: it is listed with the package that draws
what it pointed at.

### 8.1 main-1 (lines 1-890)

| members | package |
|---|---|
| `class MainActivity`, `onCreate`, `landscape`, `buildLayout`, `toggleSide`, `toggleQueue`, `placeVideo`, `openSearch`, `back`, `subtitle`, `frame`, `root`, `rows`, `scroll`, `pageColumn`, `page`, `returnPage` | app-shell |
| `BG`, `CARD`, `TEXT`, `MUTED`, `PRIMARY`, `ON_PRIMARY`, `BORDER`, `ACTIVE`, `SIDEBAR`, `ROW_ACTIVE`, `ROW_BORDER`, `MUTED_BG`, `PROGRESS`, `lightTheme`, `palette`, `inter`, `interBold`, `SIDE_WIDTH`, `QUEUE_WIDTH`, `SORTS`, `SORT_LABELS`, `spotifyId` | contracts (`palette` values are loaded by data-core) |
| `sideOpen()`, `queueOpen()` | contracts (`Prefs.SideOpen`, `Prefs.QueueOpen`), used by app-shell and shell-panels |
| `IMPORT`, `PERMISSION`, `IMPORT_FOLDER`, `DELETE_FILE`, `RETAG`, `EXPORT_M3U`, `IMPORT_M3U`, `AVATAR` | N1 |
| `io`, `main`, `alive` | N2 |
| `request`, `drawnSpotify`, `drawnYouTube` | N3 |
| `visible` | N4 |
| `highlighted`, `songRows`, `tableWindow`, `markRow`, `markPlaying` | N5 (the playing look of a row: components-songs) |
| `sideDrawn`, `sideQueueDrawn` | N6 |
| `showRows`, `drawRows`, `drawTabs`, `drawActions` | N7 (page dispatch: app-shell `PageHost`; back glyph and status line: app-shell) |
| `providerLabel` | N8 |
| `results` | search (results), detail (a detail page's songs) |
| `source`, `selectSource`, `filtered`, `library`, `warmLibrary`, `missingAt`, `clearMissingSoon`, `playlists`, `songSort` x2, `sortSongs` x2, `sortedBy`, `sortedOf`, `sortedAs`, `LEADING`, `sortKey` | data-library (`selectSource` is called through `AppActions`) |
| `account`, `youtube`, `signedIn`, `youtubeBusy`, `spotifyBusy`, `spotifyWasReady`, `spotifyRevision`, `youtubeRevision`, `foreground`, `syncShown` (its last line, the rescan of the phone's songs: app-actions `refresh(sync = true)` + `scanPhone`), `aiSongs`, `aiAsked`, `markAi`, `homeFeeds`, `homeRead`, `homeText`, `homeLoading`, `homeFailed`, `homeGuest`, `homeFailedAt`, `homeAgain`, `homeKept`, `homeWarm`, `forgetHome`, `homeFile`, `homeFeed` | data-services |
| `searchNotice`, `notice` | data-core (`Messages.notice`), drawn by app-shell |
| `detailKind`, `detailTitle`, `detailMeta`, `detailArtwork`, `shownList`, `detailAlbums`, `detailCover` | detail |
| `seeking`, `seekBar` | components (`SeekBar`), placed by shell-panels |
| `videoPanel`, `videoTitle`, `playerPanel`, `nowTitle`, `nowArtist`, `timeLeft`, `timeRight`, `nowCover`, `nowHeart`, `progress`, `toggle`, `shuffle`, `repeat`, `createBar`, `sideScroll`, `sideQueueScroll`, `sideMenu`, `sideQueue`, `queuePanel`, `barQueue` | shell-panels |
| `searchBox`, `search` (field), `createSearchBox`, `search()`, `join`, `browse` | search |
| `nowPlaying` | app-shell (`NavState.playerOpen`), drawn by now-playing |
| `lyricScroll`, `lyricBox`, `lyricKey`, `lyricStarts`, `lyricSynced`, `lyricAt`, `lyricTick` | lyrics |
| `lastPosition`, `lastPositionAt`, `updates`, `registerUpdates`, `spotifyRetry`, `spotifyRetryIndex`, `spotifyOpened`, `openSpotify` | data-playback |
| `refresh`, `pageTitle`, `sectionTitle`, `shelf`, `homeCard`, `shortcuts` | components-pages |
| `refreshPage`, `playAll` | app-actions (`AppActions.refresh`, `AppActions.playAll`); what each page reads again: the page's package (table in 5.10) |
| `sortButton` x2, `meta`, `collectionHeader` x2, `table` x2, `tableRow` | components-songs |
| `providerHome`, `homePage`, `MIXED`, `mixable`, `QUICK_PICKS`, `QUICK_ROWS`, `quickAt`, `songsAt`, `quickPicks`, `deck`, `pageButton`, `quickRow` | home |
| `albumsPage`, `artistsPage` | library-collections |

The pages `history`, `songs`, `favorites` drawn inside `drawRows` (main-1 §1.7) are library-songs; the `detail`
case of `drawRows` is detail.

### 8.2 main-2 (lines 891-1788)

| members | package |
|---|---|
| `playlistCard` | components-pages (`PlaylistCard`), used by library-collections and home |
| `artistMenu`, `playlistsPage`, `favoritesCard`, `playlistObjects` (also read by home: `playlists.all` filtered by the source filter), `subscribed`, `subscribedAsked`, `subscribedFailed`, `subscribing`, `deezerFollowed`, `deezerFollowedAsked`, `deezerFollowedFailed`, `askDeezerFollowed`, `askSubscribed` | library-collections |
| `firstArtist` | contracts |
| `openDetail`, `REMEMBERED`, `accountsReturn`, `open`, `toTop`, `goBack`, `detailStack`, `accounts()`, `userIcon` | app-shell (`REMEMBERED` is declared in contracts) |
| `detailReplace`, `albumStrip` | detail |
| `openCatalogArtist`, `openArtist` | detail (page), data-services (`CatalogRepository`) |
| `libraryAlbum`, `goAlbum`, `goArtist`, `play(int)`, `radio(Track, List)`, `metered`, `download`, `PlaylistJob`, `playlistJob` | app-actions (`AppActions`); data-services (`CatalogRepository`), data-library (`DownloadsRepository.metered`, playlist changes) |
| `ownAlbum`, `ownArtist`, `downloadsChanged` | data-library |
| `why` | data-core |
| `strip`, `cardParams`, `card`, `columns`, `pageWidth`, `grid` x2, `empty`, `pageNote` | components-pages (`pageWidth` is `LocalWindowLayout`, provided by app-shell) |
| `placeholder`, `artwork(Track)` | components |
| `dropMenu`, `placeMenu`, `menuWindow`, `askName` | components-dialogs |
| `more`, `gridOf`, `gridBuilt`, `lazily` | N9 |
| `tinted` | components (`TintedIcon`) |
| `trackMenu` (its Remove dialog: local-music; removing a station: downloads-radio `Overlay.RemoveStation`), `shareable`, `share`, `shareText`, `comments`, `addToPlaylist`, `songInfo` | song-menu |
| `genres`, `genresAsked`, `genresFailed`, `genreTitle`, `genreShelves`, `genreFailed`, `exploreHolder`, `exploreShelves`, `fillExplore`, `exploreTiles`, `openGenre`, `genrePage` | search |
| `genreAsked` | N3 |
| `pickPlayer`, `remotePanel`, `cast`, `castSend`, `castPanel`, `spotifyDevices` | casting |
| `downloadsPage`, `downloadAll`, `clearDownloads`, `radioServer`, `radioAsked`, `radioPage`, `addStation` | downloads-radio |
| `chooseCacheLimit`, `clearCache` | settings-playback |
| `createPlayer` | shell-panels |
| `put`, `updatePlayer` | N7 |
| `providers(View)` | N8 |
| `sourceLabel` | contracts |
| `avatarPicture`, `avatarRead`, `avatarFile`, `avatar`, `avatarChanged` | data-core (`AvatarRepository`) |
| `avatarActions` | accounts |

### 8.3 main-3 (lines 1789-2696)

| members | package |
|---|---|
| `avatarPicked` | data-core (`AvatarRepository.set`), started by accounts |
| `accountMenu`, `accountsPage`, `serviceCard`, `spotifyActions`, `spotifyClient`, `youtubeActions`, `serverActions`, `deezerProfiles` | accounts |
| `menuRow`, `menuRule`, `choose` | components-dialogs |
| `serviceMarks` | components-pages |
| `brandMark`, `brandColor`, `updatesAuto()`, `updatePreviews()`, `followOn()`, `followedLast()` | contracts (`Brand.kt`, `Prefs`) |
| `SCROBBLE` | N1 |
| `SCROBBLE_NAMES`, `scrobbleName` | contracts (used by scrobbling and by the scrobbling row of settings) |
| `scrobbleDetail`, `scrobblingPage`, `scrobbleTyped`, `scrobbleFor`, `scrobbleConnect`, `scrobbleApproved` | scrobbling |
| `LANGUAGE_TAGS`, `LANGUAGE_NAMES` | contracts |
| `languageName` | data-core (`StringsRepository.languageName`), used by language-updates and by the language row of settings |
| `languageActions`, `deleteLanguages`, `confirmDelete`, `languagesAsked`, `moreLanguages`, `packActions`, `installLanguage`, `removeLanguage`, `updateAsking`, `checkUpdate`, `installUpdate` | language-updates |
| `megabytes` | contracts |
| `language()`, `setLanguage`, `words` | data-core (`StringsRepository`, `PackedResources`) |
| `getResources()`, `attachBaseContext` | app-shell (`MainActivity`), over data-core |
| `offerDesktop`, `switchFollowing`, `syncDesktop`, `desktopActions`, `pairDesktop`, `deviceMenu`, `deviceRow`, `chosen` | desktop-link (dialogs, menu, toasts), over data-desktop (`DesktopRepository`: the work of `syncDesktop` and `pairDesktop`) |
| `desktopWait`, `follow`, `followPlaying`, `followShuffle`, `followLiked`, `followBusy`, `followKnown`, `computerPlayed`, `phoneSounded`, `followRepeat`, `followLost`, `followTicks`, `followPosition`, `followAt`, `followDuration`, `sounding`, `following`, `nowTrack`, `nowPlays`, `nowLoading`, `nowShuffle`, `nowRepeat`, `nowDuration`, `nowPosition`, `control`, `act`, `seekNow`, `followTick`, `startFollowing`, `stopFollowing`, `followAgain`, `askComputer`, `followed`, `awaitDesktop`, `favoritesMoved`, `leaveDesktop` | data-playback |
| `desktopSyncing`, `desktopTrouble`, `desktopWhy`, `takeFromDesktop`, `sendToDesktop`, `playOnSoloist` | data-desktop |
| `barDevice`, `showDeviceKeys` | shell-panels (the key shows while `desktop.link.paired`) |
| `later` | N2 |
| `localActions`, `removeLocal`, `askLocalMusic` | local-music |
| `serverBusy` | data-services |

### 8.4 main-4 (lines 2697-3559)

| members | package |
|---|---|
| `chooseLibraries`, `plexLogin`, `plexUse`, `serverLogin`, `tidalLogin` | server-login |
| `field`, `dialog`, `evenButtons`, `valueIcon`, `valueLink`, `settingSection`, `settingGroup`, `settingRow`, `valueText`, `valueChevron`, `toggleSwitch`, `segmented`, `stepper` | components-dialogs |
| `SlideDrawer` and all its members (`panel`, `width`, `side`, `gone`, `slop`, `downX`, `downY`, `startShift`, `dragging`, `closing`, `velocity`, both constructors, `shift`, `settle`, `open`, `close`, `onInterceptTouchEvent`, `onTouchEvent`, `performClick`) | components |
| `syncServer`, `restoreYouTube`, `syncedLately`, `syncSpotify`, `syncYouTube`, `syncProvider` | data-services |
| `loadPlaylists` | data-library |
| `confirmSignOut`, `selectYouTubeAccount` | accounts |
| `SETTING_TABS`, `SETTING_TAB_LABELS`, `SETTING_TAB_GLYPHS`, `settingsTab`, `settingsPage`, `generalSettings`, `LICENSE_URL`, `SOURCE_URL`, `PORT_URL`, `CONTRIBUTORS_URL`, `AI_URL`, `THEMES_URL`, `TEAM`, `appearanceSettings`, `lyricSettings`, `SCRIPTS`, `SCRIPT_NAMES`, `scriptSummary`, `chooseScripts`, `setLyricScale`, `setWaveLive` | settings (`THEMES_URL` is also used by themes, which repeats the constant) |
| `view()` | data-core (`SettingsRepository`) |
| `openUrl` | app-actions (`AppActions.openUrl`) |
| `themeId`, `applyPalette`, `themeColor` | data-core (`ThemeRepository`), contracts (`paletteOf`), app-shell (`SystemBars`) |
| `themed`, `rebuild` | N7 |
| `chooseTheme`, `preferred`, `themeStrip`, `themeCard`, `chooseVariant`, `deleteTheme`, `ThemeMini` and its members (`palettes`, `selected`, `paint`, `clip`, `box`, constructor, `onDraw`, `get`, `bar`, `mock`), `themeBrowser`, `exploreThemes`, `route`, `offerTheme` | themes |
| `romanizedOn()`, `traditionalLyrics()`, `romanizedScripts()`, `backdropOn()`, `waveOn()`, `idleHide()`, `keepAwake()`, `lyricScale()` | contracts (`Prefs`) |
| `lyricsChanged`, `romanized` | lyrics |
| `Faded`, `Faded.updateDrawState` | N10 (the 70 % look: lyrics) |
| `playbackSettings`, `FORMATS`, `formatNames`, `chooseFormat`, `QUALITIES`, `QUALITY_LABELS`, `chooseQuality`, `EQ_PRESETS`, `decibels`, `chooseEqualizer`, `chooseSleep` | settings-playback |
| `loadPlaylist` | app-actions (`AppActions.openPlaylist`), detail (the page and its loading), data-library (`PlaylistsRepository.tracks`) |
| `navigation()`, `fillMenu`, `navLabel`, `navRow` | shell-panels |
| `drawSide` | N6 |
| `pins()`, `pinned`, `pinTitle`, `pinFor` | data-core (`PinsRepository`), contracts (`Pin`) |
| `togglePin`, `openPin` | app-actions (`AppActions`) |
| `pinMenu` | library-collections |

### 8.5 main-5 (lines 3560-4451)

| members | package |
|---|---|
| `navItem`, `showQueue`, `sheetQueue`, `sheetQueueScroll`, `showVideo`, `seenVideo`, `releaseVideo` | shell-panels |
| `sheetQueueDrawn`, `wideQueueDrawn`, `wideKey` | N6 |
| `openNowPlaying`, `systemBars`, `onNewIntent`, `handleIntent`, `onResume`, `onStart`, `onStop`, `onTrimMemory`, `onPause`, `onDestroy`, `onActivityResult` (codes 991 and 0x5370; every other row of main-5 §4.6 is the package that started the request), `toast` (showing) | app-shell |
| `requestNotificationPermission` | app-actions; called by shell-panels and now-playing before every `toggle()` |
| `onBackPressed` | app-shell (`BackHandler` + `AppNavigator.back`) |
| `onConfigurationChanged` | N7 |
| `onRequestPermissionsResult`, `MICROPHONE` | N1 (the storage answer and its dialog: local-music; the microphone answer: settings) |
| `lyricHeld`, `lyricAsked`, `lyricSettle`, `lyricLeftKey`, `lyricLeft`, `loadLyrics`, `lyricMessage`, `showLyricLines`, `centreLyric`, `lyricDim`, `followLyrics`, `lyricTouched`, `ROLL_HOLD`, `rollLyrics`, `chooseLyricServices`, `lyricWords`, `lyricFilled`, `lyricSwept`, `sungSpan`, `romanSpan`, `wordTimes`, `sweep`, `unsweep` | lyrics |
| `NIGHT_MUTED`, `karaokeOn()`, `LYRIC_SERVICES`, `LYRIC_SERVICE_NAMES`, `lyricServices()`, `WIDE_MODES`, `wideMode()`, `videoShown()`, `clock` | contracts |
| `lyricServiceSummary` | settings |
| `wide`, `wideBackdrop`, `wideCover`, `wideTitle`, `wideArtist`, `wideFrom`, `wideTo`, `wideSeek`, `wideHeart`, `wideToggle`, `wideShuffle`, `wideRepeat`, `wideShrink`, `wideControls`, `wideSwitch`, `wideQueue`, `wideDevice`, `wideRight`, `wideQueueScroll`, `wideWave`, `wideGroup`, `head`, `headCover`, `headTitle`, `headArtist`, `wideModes`, `accent`, `wideIdle`, `IDLE_GROW`, `wideHidden`, `awaitIdle`, `showWide`, `hideWide`, `clearPlayer`, `startPlayer`, `buildPlayer`, `drawWideMode`, `setWideIdle` x2, `updateWide`, `paintWide`, `waveFailedShown`, `waveLive`, `applyWaveLive`, `waveFailed` | now-playing |
| `toggleFavoriteNow` | data-playback (`PlaybackRepository.toggleFavorite`) |
| `marquee` | N11 |
| `drawWideQueue`, `drawQueue`, `queueLabel`, `queueRow` | components-songs (`QueueList`) |
| `importMusic`, `importFolder`, `keepAccess`, `AUDIO_ENDINGS`, `gatherFolder`, `deleting`, `retagging`, `retagChanges`, `exporting`, `exportM3u`, `importM3u`, `duplicates`, `editTags`, `writeTags`, `applyTags`, `deleteFile`, `deleted`, `scan` (the permission question and the refusal dialog; the scan itself is `AppActions.scanPhone` in app-actions over `LibraryRepository.scanPhone` in data-library), `afterImport` (the navigation half is `AppActions.afterImport`) | local-music |
| `localList` | data-library (`PlaylistsRepository.tracks` of a local playlist) |
| `loginSpotify`, `changed()`, `error(int)`, `remoteAsked`, `askSpotifyRemote` | data-services (`AccountsRepository`; the Client ID dialog first: accounts) |
| `dp`, `text`, `vertical`, `horizontal`, `round`, `selectable`, `Square` | N12 |
| `rule`, `pill`, `button`, `icon`, `glyphResource`, `Glyph` and its members (fields, constructor, `getAccessibilityClassName`, `onAttachedToWindow`, `onDraw`) | components |

Old request codes 992 (YouTube sign-in) and 993 (web sign-in of Apple Music / Deezer) are the accounts
package's: it starts both screens with `PlatformBridge.forResult` and does what the two branches of
`onActivityResult` did (`AccountsRepository.youtubeSignedIn()`; `home.forget` of applemusic and deezer whatever
the answer, then `accounts.refresh()` and `sync.sync(kind)` for a web account that signed in).

---------------------------------------------------------------------------------------------------------------

## 9. Not carried over

These exist in the specs and must NOT be rebuilt. Rebuilding one of them is a defect.

| # | what | why it is not rebuilt |
|---|---|---|
| N1 | Request codes `IMPORT`, `PERMISSION`, `IMPORT_FOLDER`, `DELETE_FILE`, `RETAG`, `EXPORT_M3U`, `IMPORT_M3U`, `AVATAR`, `SCROBBLE`, `MICROPHONE`, 992, 993, the dispatch tables of `onActivityResult` and `onRequestPermissionsResult`, and the fields that held the subject while a system screen was open (`deleting`, `retagging`, `retagChanges`, `exporting`, `scrobbleTyped`, `scrobbleFor` as activity fields) | The Activity Result API (`PlatformBridge`) returns the answer to the coroutine that asked; the subject is a local variable of that coroutine. What each branch DID with the answer is still rebuilt, by the package that asks. Only 991 and 0x5370 stay, because the engine starts those itself. |
| N2 | `io` (3-thread pool), `main` (Handler), `alive`, `later(int)`, every `runOnUiThread` / `main.post` hop, the threads `"desktop-link"`, `"sonora-plex-sign-in"`, `"sonora-tidal-sign-in"` and `warmLibrary`'s daemon thread | Coroutines: repositories own the dispatchers, scopes end the work, and a toast for a UI that is gone is dropped by `Messages`. The work those threads did is rebuilt as suspend functions. |
| N3 | Generation counters and redraw guards: `request`, `genreAsked`, `drawnSpotify`, `drawnYouTube`, and `spotifyRevision` / `youtubeRevision` as UI guards | Cancellation discards a stale answer (R5). Inside `SyncRepository` a newer sync of a service still supersedes an older one, by cancelling its job. |
| N4 | `visible` (the list the page offers for playing) | Each song table passes its own list to `AppActions.play`, and to the song menu as `Overlay.TrackMenu.list`, because "Play on" and "Cast to" send the song with the ones after it. |
| N5 | `songRows`, `highlighted`, `markRow`, `markPlaying`, `tableWindow` | A row is drawn as playing when its key equals `PlaybackState.track?.key()`; `LazyColumn` builds only the rows on screen. |
| N6 | Drawn-signatures and row reuse: `sideDrawn`, `sideQueueDrawn`, `sheetQueueDrawn`, `wideQueueDrawn`, `wideKey`, `drawSide` | Recomposition redraws only what changed; lazy lists are keyed. The queue's resting scroll rule (main-5 §1.6) IS rebuilt, in `QueueList`. |
| N7 | Manual redraw: `showRows`, `drawRows`, `drawTabs`, `drawActions`, `updatePlayer`, `put`, `rebuild`, `themed`, `onConfigurationChanged`, the "remember the scroll offset, redraw, scroll back" dance, `favoritesMoved`'s redraw | State flows drive the interface; turning the phone recomposes the same tree with another `WindowLayout`; the full screen player stays open across a turn because `NavState.playerOpen` does. |
| N8 | The source chip `providerLabel` and its menu `providers(View)` | Dead in the old file: the chip is built and never attached, so the menu cannot be reached. The filter is chosen in the account menu, which is rebuilt. |
| N9 | Hand-made laziness: `lazily`, `more`, `gridOf`, `gridBuilt`, the virtualised window of `table` | `LazyColumn` / `gridItems`. The eager variants need no twin either. |
| N10 | The span class `Faded` | `SpanStyle(color = colour.copy(alpha = colour.alpha * 0.7f))` on the romanisation part of an `AnnotatedString`. |
| N11 | `marquee(TextView)` | `Modifier.basicMarquee(iterations = Int.MAX_VALUE)`. |
| N12 | View helpers `dp`, `text`, `vertical`, `horizontal`, `round`, `selectable`, `Square`, and every view-reference field | `Dp` values, `Text` with `AppType`, `Column` / `Row`, `Modifier.background(colour, RoundedCornerShape)`, `Modifier.clickable` (ripple), `Modifier.aspectRatio(1f)`. |
| N13 | `PullRefresh` (the engine's `SwipeRefreshLayout` subclass) and the nested-scroll workarounds around it | `PullToRefreshBox` of Material 3 inside `PageScaffold`. The timing rule (spinner at least 700 ms, at most 20 s) IS rebuilt, in `AppActions.refresh`. |
| N14 | Window inset listeners and manual padding for bars and cut-outs | `WindowInsets` in `SonoraApp` (padding of system bars, cut-out and keyboard on the skeleton, as `root`'s listener gave it). Hiding the system bars whenever the window is sideways IS rebuilt (`SystemBars`, section 6.1 item 3). |
| N15 | The portrait full screen player as a separate `Dialog` window, and closing it by hand before `chooseTheme` | It is a layer of the same Compose tree in both orientations; a theme change recomposes it. Back still closes it first. |
| N16 | `PlaybackService.UPDATE` receivers, `PlaybackService.watched`, `playerAway`, and any mention of `PlaybackService` outside `data/playback/` (the packages data-playback and data-desktop) | One repository (section 6.5). The direct commands the old file sent are `PlaybackRepository.stop()`, `pausePhone()`, `togglePhone()`, `holding()`, `sleep()`. |
| N17 | Unused things the specs point out: the width parameter of `playlistCard`, the `signed` list in `generalSettings`, `directory` in `loadLyrics`, the chip's layout params, the stale `headCover` | They do nothing today. |
| N18 | The immediate back-to-back retry loop of `exploreTiles` after a failure (main-2 §5) | It hammers the network while offline. One fetch per opening of the search page; a failure shows the error note and is retried on the next opening or pull to refresh. (Listed in the open questions.) |

---------------------------------------------------------------------------------------------------------------

## 10. Work packages

### 10.1 Foundation, built one after another in this order

Every repository implementation is `internal class EngineX(private val c: Container) : X` and reads other
repositories from `c` lazily (never in its constructor or `init`), so the data packages compile in any order and
may refer to each other's interfaces freely. `AppContainer` is written last.

| # | key | owns | rebuilds |
|---|---|---|---|
| 1 | `contracts` | `data/Models.kt`, `data/PlaybackState.kt`, `data/Prefs.kt`, `data/Repositories.kt`, `data/PlatformBridge.kt`, `state/Navigation.kt`, `state/AppActions.kt`, `ui/Feature.kt`, `ui/Locals.kt`, `ui/theme/*` | sections 5.1-5.11 as code; theme tokens, fonts, colour scheme; the pure helpers |
| 2 | `data-core` | `data/core/*` | settings, texts and language, theme palette, pictures, messages, avatar, pins, platform bridge, engine handles |
| 3 | `data-library` | `data/library/*` | library, filter, sorting, playlists, downloads |
| 4 | `data-playback` | `data/playback/` EnginePlaybackRepository, ServiceWatch, DesktopFollow | playback state, follow mode, the player commands, the Spotify app retry |
| 5 | `data-desktop` | `data/playback/EngineDesktopRepository.kt` | the paired computer: pairing, sync of favorites and history, the three transfers |
| 6 | `data-services` | `data/services/*`, `data/AppContainer.kt` | accounts, sync, catalogue, home feeds, lifecycle order, the container |
| 7 | `components` | `ui/components/` Glyph, Buttons, Artwork, SeekBar, SlideDrawer | glyphs, pills, pictures, the seek bar, the drawer |
| 8 | `components-dialogs` | `ui/components/` Dialogs, Menus, SettingRows | dialogs, menus, the rows of the settings pages |
| 9 | `components-pages` | `ui/components/` Cards, Page | cards, strips, grids, shelves, the page scaffold with pull to refresh |
| 10 | `components-songs` | `ui/components/` SongTable, SortButton, CollectionHeader, QueueList | song table, sort control, collection header, queue list |
| 11 | `shell-panels` | `ui/app/` Sidebar, MiniPlayer, PlayerBar, QueuePanel, VideoPanel | sidebar, both player bars, queue panel and drawer, video panel |
| 12 | `app-actions` | `state/app/DefaultAppActions.kt` | section 5.10: the shared actions with their checks, toasts and permission requests |
| 13 | `app-shell` | `MainActivity.kt`, `ui/app/` SonoraApp, TitleBar, Hosts, FeatureCatalog, SystemBars, `state/app/` NavViewModel, ShellViewModel | the window, navigation, back, intents, lifecycle, toasts |

The first design had nine foundation packages. Three were more than one sitting and were cut along lines that
were already there: `data-playback` gave up the paired computer's repository (`data-desktop`), `components` was
cut in three by file, and `app-shell` gave up `DefaultAppActions` (`app-actions`). No file changed its name.

After package 13 the app builds and runs with the new window: title bar, sidebar, player bars, queue, and
"... is not built yet" where a page, overlay or slot is missing.

### 10.2 Screen packages, built side by side on the foundation

Each owns `ui/<dir>/`, `state/<dir>/`, `data/<dir>/` (directory names in section 5.8) and nothing else. Each
compiles against the foundation alone. None refers to another screen package's code.

| key | rebuilds (spec sections) |
|---|---|
| `home` | main-1 §1.11 (page part), §1.12, §1.13 |
| `library-songs` | main-1 §1.7 pages `history`, `songs`, `favorites` (with §1.8-§1.10 through components) |
| `library-collections` | main-1 §1.15, §1.16; main-2 §1.1, §1.2, §1.19; main-4 §1.17.1 |
| `detail` | main-1 §1.7 page `detail`; main-2 §1.4, §1.5; main-4 §1.15 (page and loading) |
| `search` | main-1 §1.6, §1.14; main-2 §1.18 |
| `song-menu` | main-2 §1.7 (without the Remove dialog), §1.8 (`addToPlaylist`), §1.9, §1.10, §1.16 |
| `casting` | main-2 §1.11, §1.12, §1.17 |
| `downloads-radio` | main-2 §1.13, §1.15 |
| `accounts` | main-2 §1.22; main-3 §1.1, §1.2, §1.7-§1.11, §1.19; main-4 §1.1.5, §1.14.3 |
| `server-login` | main-4 §1.2-§1.5 |
| `scrobbling` | main-3 §1.4, §1.5 |
| `desktop-link` | main-3 §1.13, §1.14 (dialogs, menu, toasts; the work is `DesktopRepository`) |
| `settings` | main-4 §1.7, §1.8, §1.9.2, §1.12, §1.13.5, §1.13.6 |
| `settings-playback` | main-4 §1.13, §1.13.1-§1.13.4; main-2 §1.14 |
| `themes` | main-4 §1.9.3-§1.9.6, §1.10, §1.11 |
| `language-updates` | main-3 §1.17, §1.18 |
| `now-playing` | main-5 §1.3, §1.4, §1.5 (the wave included) |
| `lyrics` | main-5 §1.7, §1.8; main-4 §1.18 |
| `local-music` | main-5 §1.10, §1.11; main-3 §1.12; the Remove dialog of main-2 §1.7 |

The "EASY TO MISS" section of each spec applies to whoever rebuilds the member it speaks of (section 8).

### 10.3 Done means

1. The package's files exist with the names of section 3 and the signatures of section 5, and
   `./gradlew :app:compileDebugKotlin` passes with the foundation plus this package.
2. Every member the package is given in section 8 is rebuilt or is on the list of section 9; nothing of
   section 9 is rebuilt.
3. No rule of section 4 is broken: grep your files for `PlaybackService` (allowed only under `data/playback/`), `Library(`, `getSharedPreferences`,
   `Executor`, `Handler(`, `Thread(`, `JSONObject` outside `data/`, and for `viewmodel.compose` anywhere.
4. Every string and drawable is an existing resource; no new one.

---------------------------------------------------------------------------------------------------------------

## 11. Decisions taken here, and what stays open

Taken (not open):

- `Track` crosses the layers as a value; everything else is mapped in `data` (R2).
- ViewModels come from `pageViewModel` / `appViewModel`; a page's ViewModels die with its back-stack entry.
- The time runs on in the composable that shows it, from `PlaybackProgress`; nothing polls the service.
- Pages are single lazy columns; grids are rows of that column.
- Cross-package dialogs are `Overlay`s drawn by their owner; the shell draws only the two drawers.
- The full screen player is a layer of the one Compose tree in both orientations.
- Activity results go through `PlatformBridge`, except the two the engine starts itself.

Open, each with the default that is built unless somebody decides otherwise:

1. Engine classes still in Java when a data package is built are package-private and cannot be imported from
   `org.sonora.personal.data`. Default: the data packages are built on the branch that already has the converted
   (public Kotlin) engine classes; no shim in the root package.
2. `FeatureCatalog` finds the feature objects by class name. Default: keep it while the packages are built and
   merged; afterwards the integrator may swap in the literal list kept in the file's comment.
3. The dead source chip (`providerLabel`, `providers(View)`). Default: not rebuilt (N8).
4. The explore tiles' retry loop after a failure. Default: no loop (N18).
5. A picker or consent screen that is open when the process dies loses its answer. Default: accepted, as today.
6. `PullRefresh.java` and the `swiperefreshlayout` dependency are unused once `MainActivity.java` is gone.
   Default: removed in a clean-up after the merge, not by these packages.
7. Between the last foundation package and the merge of the screen packages the app shows placeholders for
   pages. Default: accepted; the old `MainActivity.java` is deleted by `app-shell` because two classes cannot
   share the name.
8. The portrait full screen player was a separate `Dialog` window (black window background, transparent bars).
   Here it is a layer of the one Compose tree in both orientations. The system bars are hidden whenever the
   window is sideways, as before, and never upright. Default: as described.
9. The old `chooseTheme` closed an open full screen player before it rebuilt the window. Here a theme change
   recomposes and the player stays open (N15). Default: stays open.
10. "Cast to" in the device menu cast the playing song with the songs after it ON THE PAGE that happened to be
    open (`visible`). The device menu does not know the page. Default: it passes the phone's queue
    (`PlaybackState.queue.tracks`) as `Overlay.CastTo.list`, which is the page's list whenever the song was
    started from that page.
11. The song menu's "Play on" and "Cast to" continue with the list of the row the menu was opened from. In the
    old file that was always the page's list, also for a quick-pick row of the home page (whose own list was
    not `visible`). Default: the home page passes the list of its Songs deck for quick-pick rows too.
12. Un-hearting a song on the Favorites page: the old row stayed until the page was drawn again; here the list
    follows the library at once and the row leaves. Default: accepted.
13. `PlaybackRepository.playQueued` asks `AccountsRepository.signedIn("spotify")` where the old row asked
    `account.ready`. They are the same flag today. Default: keep them the same.
