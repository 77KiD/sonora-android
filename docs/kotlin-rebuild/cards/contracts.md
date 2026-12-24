# Work package `contracts`: Theme tokens and every shared contract

Kind: foundation.
Working copy: `/home/user/kt-work/contracts` (branch `kt/contracts`).

Built before you and present in the working copy: nothing (the engine only).

## Files you own

Paths under `app/src/main/kotlin/`. You may add more files inside directories that are wholly yours (a screen package owns its `ui/<dir>/`, `state/<dir>/`, `data/<dir>/`).

- `org/sonora/personal/data/Models.kt`
- `org/sonora/personal/data/PlaybackState.kt`
- `org/sonora/personal/data/Prefs.kt`
- `org/sonora/personal/data/Repositories.kt`
- `org/sonora/personal/data/PlatformBridge.kt`
- `org/sonora/personal/state/Navigation.kt`
- `org/sonora/personal/state/AppActions.kt`
- `org/sonora/personal/ui/Feature.kt`
- `org/sonora/personal/ui/Locals.kt`
- `org/sonora/personal/ui/theme/Palette.kt`
- `org/sonora/personal/ui/theme/Brand.kt`
- `org/sonora/personal/ui/theme/Type.kt`
- `org/sonora/personal/ui/theme/Dimens.kt`
- `org/sonora/personal/ui/theme/Theme.kt`

## Covers

- architecture.md §5.1-§5.11 as code
- main-1 index: BG, CARD, TEXT, MUTED, PRIMARY, ON_PRIMARY, BORDER, ACTIVE, SIDEBAR, ROW_ACTIVE, ROW_BORDER, MUTED_BG, PROGRESS, lightTheme, inter, interBold, SIDE_WIDTH, QUEUE_WIDTH, SORTS, SORT_LABELS, spotifyId, sideOpen(), queueOpen() (as Prefs)
- main-2 index: firstArtist, sourceLabel, REMEMBERED
- main-3 index: brandMark, brandColor, megabytes, SCROBBLE_NAMES, scrobbleName, LANGUAGE_TAGS, LANGUAGE_NAMES, updatesAuto(), updatePreviews(), followOn(), followedLast() (as Prefs)
- main-4 index: romanizedOn(), traditionalLyrics(), romanizedScripts(), backdropOn(), waveOn(), idleHide(), keepAwake(), lyricScale() (as Prefs); themeColor (paletteOf)
- main-5 index: NIGHT_MUTED, karaokeOn(), LYRIC_SERVICES, LYRIC_SERVICE_NAMES, lyricServices(), WIDE_MODES, wideMode(), videoShown(), clock

## Brief

Copy the declarations of architecture.md §5.1-§5.11 exactly (names, parameters, types, defaults) into the files named there and make them compile alone; delete KotlinSmoke.kt. Interfaces only for the repositories, Messages, UiLifecycle, UiAware, Container, AppNavigator, AppActions, PlatformBridge, Feature. Write the bodies that are pure: paletteOf (missing key = Color.GRAY), nightPalette, colorSchemeOf (table in §6.1), SonoraTheme / NightTheme (LocalPalette, MaterialTheme, LocalContentColor, LocalTextStyle), Inter and AppType / SonoraTypography (§6.2, includeFontPadding off), Dimens, brandColor / brandMark / sourceLabel (main-3 §1.2, main-2 §1.21), UiText.resolve (both forms), SongSort.of, PlayerMode.of, Destination.of with the aliases explore and subscriptions, firstArtist, albumKey, clock, spotifyTrackId (main-1 §1.6), megabytes, LYRIC_SERVICES and LYRIC_SERVICE_NAMES (main-5 §1.8), SCROBBLE_SERVICES / SCROBBLE_NAMES / scrobbleName (main-3 §1.4), LANGUAGE_TAGS / LANGUAGE_NAMES (main-3 §1.17), FEATURE_CLASSES, pageViewModel / appViewModel over ViewModelProvider (lifecycle-viewmodel-compose is not on the classpath), Pref.collect, traditionalLyrics and lyricScale. The review changed these declarations; copy them as the file has them now: LibraryEdit; Destination.Search(query, focus); Overlay.TrackMenu(track, playlist, list), PickPlayer(track?, list), CastTo(track, list), RemoveStation(track); PlaybackRepository (playQueued(track, index): Boolean, stop, pausePhone, togglePhone, holding); LibraryRepository (edits, retag, scanPhone); SyncRepository (cancel, busyWhile); AccountsRepository.youtubeSignedIn; ThemeRepository.isLink; StringsRepository.languageName; PlatformBridge.rationale; AppActions (scanPhone, refresh(sync, pageWork)). Check every key, type and default of Prefs against the storage tables of all five specs (§2.2 of each) and add any key of the file "view" that is missing. The only engine type used is Track. No Android view code, no repository implementation.

## Special to this package

You are the first to compile section 5: until now it is Kotlin on paper. Copy it as written. Where the text
cannot compile as written (a missing import is not such a case; a type that does not exist, a clash of names, a
signature the compiler refuses are), make the smallest change that keeps the meaning, and list every such change
under `contract_problems` with the declaration before and after: the other builders read section 5 and must be
told. Also delete `app/src/main/kotlin/org/sonora/personal/KotlinSmoke.kt` (`git rm`); it is yours to remove.
Themes, Languages, Artwork and a few other engine classes are still Java in this working copy (package-private,
so not importable from your packages); you need none of them: the only engine type the contracts name is `Track`.
