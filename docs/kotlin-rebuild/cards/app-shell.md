# Work package `app-shell`: App shell: MainActivity, window layouts, title bar, navigation, hosts, system bars

Kind: foundation.
Working copy: `/home/user/sonora-kt` (branch `claude/kotlin-rebuild`).

Built before you and present in the working copy: contracts, data-core, data-library, data-playback, data-desktop, data-services, components, components-dialogs, components-pages, components-songs, shell-panels, app-actions.

## Files you own

Paths under `app/src/main/kotlin/`. You may add more files inside directories that are wholly yours (a screen package owns its `ui/<dir>/`, `state/<dir>/`, `data/<dir>/`).

- `org/sonora/personal/MainActivity.kt`
- `org/sonora/personal/ui/app/SonoraApp.kt`
- `org/sonora/personal/ui/app/TitleBar.kt`
- `org/sonora/personal/ui/app/Hosts.kt`
- `org/sonora/personal/ui/app/FeatureCatalog.kt`
- `org/sonora/personal/ui/app/SystemBars.kt`
- `org/sonora/personal/state/app/NavViewModel.kt`
- `org/sonora/personal/state/app/ShellViewModel.kt`

## Covers

- architecture.md §5.7-§5.9 implementations, §6.1 items 2-3, §6.3, §6.6
- main-1 §1.1, §1.2, §1.4 (title bar, status line), §1.7 (dispatch); index: class MainActivity, onCreate, landscape, buildLayout, toggleSide, toggleQueue, placeVideo, openSearch, back, subtitle, frame, root, rows, scroll, pageColumn, page, returnPage, nowPlaying
- main-2 §1.4 (openDetail rules), §1.6; index: openDetail, accountsReturn, open, toTop, goBack, detailStack, accounts(), userIcon
- main-3 index: getResources(), attachBaseContext
- main-4 §1.9.1 (window and bars)
- main-5 §1.3 (opening and closing), §4.1-§4.4, §4.6 (two codes), §4.8; index: openNowPlaying, systemBars, onNewIntent, handleIntent, onResume, onStart, onStop, onTrimMemory, onPause, onDestroy, onActivityResult, onBackPressed, toast (showing)

## Brief

Delete app/src/main/java/org/sonora/personal/MainActivity.java and write MainActivity.kt as a ComponentActivity with only the members of architecture §6.6. handleIntent in this order: voice search -> playback.playSearch; a theme link (ThemeRepository.isLink) -> Overlay.ThemeOffer; a Spotify track link -> filter 'all' and Destination.Search(query = link), which only fills the box and searches nothing. NavViewModel : AppNavigator with the exact rules of main-2 §1.4 / §1.6 and main-5 §4.3 (start page from view/start_page and last_page, REMEMBERED written on open, detail stack max 12, returnTo, accountsReturn, back order, notice cleared on every change, openPlayer storing the mode and doing nothing without a song). Hosts.kt: PageHost draws the current entry through FeatureCatalog inside SaveableStateProvider(entry.id) with a per-entry ViewModelStore provided as LocalPageOwner (stores cleared when an entry leaves current and below); OverlayHost draws each overlay entry the same way and draws Overlay.Sidebar (PortraitSidebar) and Overlay.Queue (QueueDrawer) itself; PlayerHost draws Slot.NowPlaying over everything while playerOpen. FeatureCatalog per §5.8 (lookup by class name, placeholder text for what is missing, the literal list as a comment). SonoraApp: key(strings.revision), SonoraTheme from ThemeRepository, LocalContainer / LocalNavigator / LocalActions (one remembered DefaultAppActions(container, navigator) from app-actions) / LocalWindowLayout (landscape, pageWidth), the upright and sideways skeletons of main-1 §1.1 / §1.2 padded by the system-bar, cut-out and keyboard insets. TitleBar (52dp upright, 44dp sideways, a Rule under it): sidebar key (sideways toggles Prefs.SideOpen, upright shows Overlay.Sidebar), back glyph only while state.canGoBack (detail, accounts, scrobbling), a stretch, the search key sideways only (Destination.Search(focus = true)), AvatarGlyph -> Overlay.AccountMenu(bounds), queue key (sideways toggles Prefs.QueueOpen, upright shows Overlay.Queue). There is no title text and no source chip (N8). StatusLine (Messages.notice). VideoPanel: upright between the status line and the page; sideways in the same place only while Prefs.QueueOpen is false; with the queue open QueuePanel holds it, so never two at once. Toasts collected and shown with the activity's resources, BackHandler -> navigator.back(), every feature's Background(). SystemBars: window and bar colours from the palette; from API 30 the system bars are hidden whenever the window is sideways (shown for a moment by a swipe, cut-out mode SHORT_EDGES) and shown upright, whether the player is open or not. After this package the app runs with placeholders for pages.

## Special to this package

- You work on the integration branch itself, where the whole foundation is merged. `git rm` the old
  `app/src/main/java/org/sonora/personal/MainActivity.java` in your commit; the reference copy stays at
  `/home/user/kt-spec/MainActivity.java`.
- Read `/home/user/kt-spec/foundation-notes.md` closely: several builders left things for the shell to decide
  (who composes `SlideDrawer` under the system bars, `playerAway`, `PackedResources.get` before the activity's
  fields exist, `EngineUiLifecycle` and the order of its calls, `AppContainer` and how the activity reaches it).
- `PullRefresh.kt` in the root package is no longer used by anything once the old activity is gone; leave it.
- Main is now at 0.15.0 (`/home/user/kt-spec/main-6.md`). `git rm` `app/src/main/java/org/sonora/personal/LyricRow.java`
  together with `MainActivity.java`: it is a view only the old activity used, and the lyrics package draws it in
  Compose from the reference copy `/home/user/kt-spec/LyricRow.java`. No Java source is left after your commit.
  Nothing else of 0.15.0 is yours (the bars' device button is already always shown).
- After the Kotlin compiles, also run, each offline and each followed by `git checkout gradlew`:
  `sh ./gradlew :app:testDebugUnitTest -q --offline` (every test must still pass; say how many ran) and
  `sh ./gradlew :app:assemblePreview -q --offline` (the app must still package with the new activity; R8 and the
  manifest are checked by it). Report both results. Fix what they find in your own files; if the fault is in
  another package's file, report it under `contract_problems` with the file and line and do not edit that file.
- A Robolectric test that starts `MainActivity`, lets the main looper idle and checks that the window composes
  without throwing (title bar present, a placeholder where the page would be) is worth writing if it can be made
  to run with the SDK 35 image that is available offline; say plainly if it could not.
