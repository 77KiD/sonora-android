# Work package `app-actions`: Shared actions: play, queue, download, open, pin, refresh, scan

Kind: foundation.
Working copy: `/home/user/kt-work/f-ui` (branch `kt/f-ui`).

Built before you and present in the working copy: contracts.

## Files you own

Paths under `app/src/main/kotlin/`. You may add more files inside directories that are wholly yours (a screen package owns its `ui/<dir>/`, `state/<dir>/`, `data/<dir>/`).

- `org/sonora/personal/state/app/DefaultAppActions.kt`

## Covers

- architecture.md §5.10 (every function, and the per-page table of what a pull reads again)
- main-1 §1.5 refreshPage (timing, the sync flag) and the last line of syncShown (rescan of the phone), §1.9 playAll; index: refreshPage, playAll
- main-2 §1.4 (goAlbum, goArtist, libraryAlbum), §1.8 playlistJob, §1.13 download / metered, §1.23; index: libraryAlbum, goAlbum, goArtist, play(int), radio(Track, List), metered, download, PlaylistJob, playlistJob
- main-4 §1.15 loadPlaylist (the signed-out detour), §1.17.2, §1.17.3; index: openUrl, togglePin, openPin, loadPlaylist (action half)
- main-5 §1.10 scan (after the permission), afterImport (navigation half); index: requestNotificationPermission

## Brief

`class DefaultAppActions(c: Container, navigator: AppNavigator) : AppActions`, the one implementation of architecture §5.10. It launches on c.scopes.app, holds no view and no activity, and compiles against the contracts alone. play: an index outside the list does nothing; a song whose service is signed out toasts R.string.login; else requestNotificationPermission() and playback.play. radio: the same check and permission, then playback.radio(track, fallback without the song itself and without songs of signed-out services). playAll per main-1 §1.9. enqueue: permission, playback.enqueue, toast R.string.added_queue. toggleFavorite. download with the Wi-Fi-only rule and toasts of main-2 §1.13 (DownloadsRepository.metered, Prefs.DownloadWifi); downloadAll = Overlay.DownloadAll. openPlaylist: the accounts page when the card's service is signed out, else Destination.Detail(OfPlaylist). goAlbum / libraryAlbum / goArtist per main-2 §1.4 over CatalogRepository and LibraryRepository.ownAlbum / ownArtist (status line R.string.loading, toast R.string.catalog_none). openPin per main-4 §1.17.3; togglePin = PinsRepository.toggle and the SHORT toast pinned_toast / unpinned_toast with the pin's title as argument. playlistJob: runs the change, toasts `done` or the Outcome's failure, then `after` on success. selectSource; afterImport (filter 'all', open Songs). scanPhone: status line R.string.loading, LibraryRepository.scanPhone(), then afterImport() and the SHORT toast R.string.imported with the count, or the toast R.string.permission_denied; the status line is cleared either way. refresh(sync, pageWork): runs pageWork and, when sync is true, SyncRepository.syncShown() plus scanPhone() if the filter is 'local' and PlatformBridge.granted(READ_MEDIA_AUDIO from API 33, READ_EXTERNAL_STORAGE below); `refreshing` is true while any of it runs or SyncRepository.busy is not empty, at least 700 ms, at most 20 s. openUrl (ACTION_VIEW through PlatformBridge.start, toast R.string.open_link_failed). loginSpotify (AccountsRepository.loginSpotify, else Overlay.SpotifyClient). requestNotificationPermission: from API 33, whenever POST_NOTIFICATIONS is not granted, launch PlatformBridge.permission and ignore the answer; there is no once-only flag. Cut out of app-shell because the shell and the actions together were more than one sitting.
