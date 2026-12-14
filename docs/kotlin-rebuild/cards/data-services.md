# Work package `data-services`: Data layer: accounts, sync, catalogue, home feeds, lifecycle order, the container

Kind: foundation.
Working copy: `/home/user/kt-work/f-data` (branch `kt/f-data`).

Built before you and present in the working copy: contracts, data-core, data-library, data-playback, data-desktop.

## Files you own

Paths under `app/src/main/kotlin/`. You may add more files inside directories that are wholly yours (a screen package owns its `ui/<dir>/`, `state/<dir>/`, `data/<dir>/`).

- `org/sonora/personal/data/services/EngineAccountsRepository.kt`
- `org/sonora/personal/data/services/EngineSyncRepository.kt`
- `org/sonora/personal/data/services/EngineCatalogRepository.kt`
- `org/sonora/personal/data/services/EngineHomeRepository.kt`
- `org/sonora/personal/data/services/EngineUiLifecycle.kt`
- `org/sonora/personal/data/AppContainer.kt`

## Covers

- architecture.md §5.5 AccountsRepository (with youtubeSignedIn), SyncRepository (with cancel, busyWhile), CatalogRepository, HomeRepository, UiLifecycle; §5.6 AppContainer
- main-1 §1.4 signedIn, §1.5 syncShown (the services; the rescan of the phone is app-actions), §1.10 markAi, §1.11 homeFeed / forgetHome / homeFile; index: account, youtube, signedIn, youtubeBusy, spotifyBusy, spotifyWasReady, spotifyRevision, youtubeRevision, foreground, syncShown, aiSongs, aiAsked, markAi, homeFeeds, homeRead, homeText, homeLoading, homeFailed, homeGuest, homeFailedAt, homeAgain, homeKept, homeWarm, forgetHome, homeFile, homeFeed
- main-2 §1.4 (Catalog and YouTube artist calls); index: openCatalogArtist / openArtist / goAlbum / goArtist (data halves)
- main-3 index: serverBusy
- main-4 §1.6, §1.14.1, §1.14.2; index: syncServer, restoreYouTube, syncedLately, syncSpotify, syncYouTube, syncProvider
- main-5 §4.1 (order of onResume, onPause, onStart, onStop, onDestroy, onTrimMemory), §4.6 rows 991 and 0x5370 and the data half of row 992, §4.10; index: loginSpotify (engine half), changed(), error(int), remoteAsked, askSpotifyRemote

## Brief

EngineAccountsRepository: one ServiceState per source with the signedIn rule of main-1 §1.4; attaches as SpotifyAccount.Listener (changed -> refresh and sync on becoming ready, error -> Messages.toast, main-5 §4.10); restore on uiCreated; restoreYouTube per main-4 §1.14.1; youtubeSignedIn() = remove youtube_library/synced_at, then restoreYouTube (the old result code 992); loginSpotify and askSpotifyRemote (once per process, 1.5 s after resume) through PlatformBridge.withActivity; onActivityResult for 991 and 0x5370 exactly as main-5 §4.6 (991 with RESULT_OK also calls sync.cancel("spotify")). EngineSyncRepository: syncProvider (two parts, a newer sync cancels the older, diagnostics, sync_status, synced_at, when playlists are written) and syncServer (main-4 §1.6) with status lines through Messages.notice and toasts through Messages; busy set; cancel(source) = the old revision counters (the running job is cancelled, its answer dropped, the source leaves busy); busyWhile(source, work); syncedLately (15 min); syncShown() starts YouTube, Spotify and each MediaServer.KINDS source the filter shows and returns when they ended (it does not look for the phone's songs: that is AppActions.refresh); status(source) is the only reader of sync_status; calls c.library.invalidate() and c.playlists.reload() where the old code redrew. EngineCatalogRepository: has, youtubeArtist, artist, artistOf, albumOf (Catalog.about / artist / card, failures logged with the spec's texts), aiMarks / askAiMarks (main-1 §1.10, at most 400 ids). EngineHomeRepository: one StateFlow per provider, disk copy cacheDir/home-<provider>.json {at, guest, feed}, the rules of homeFeed steps 1-6 in touch(); again() only marks the provider and forgets its failure and 60 s hold, the fetch happens in the next touch(); forget(); a feed is published only when its JSON text differs from the one shown. EngineUiLifecycle: foreground flag and the exact call order of main-5 §4.1 over the UiAware repositories, plus WriteBack.retry, Scrobbler.retry and ArtworkLoader.trim. AppContainer: every Container property `by lazy`, constructor injection of `this`, `single()` memo, `AppContainer.of(context)` one per process.
