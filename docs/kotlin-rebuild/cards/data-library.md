# Work package `data-library`: Data layer: library, source filter, sorting, playlists, downloads

Kind: foundation.
Working copy: `/home/user/kt-work/f-data` (branch `kt/f-data`).

Built before you and present in the working copy: contracts, data-core.

## Files you own

Paths under `app/src/main/kotlin/`. You may add more files inside directories that are wholly yours (a screen package owns its `ui/<dir>/`, `state/<dir>/`, `data/<dir>/`).

- `org/sonora/personal/data/library/EngineLibraryRepository.kt`
- `org/sonora/personal/data/library/SongSorting.kt`
- `org/sonora/personal/data/library/EnginePlaylistsRepository.kt`
- `org/sonora/personal/data/library/EngineDownloadsRepository.kt`

## Covers

- architecture.md §5.5 LibraryRepository (with edits, retag, scanPhone), PlaylistsRepository, DownloadsRepository
- main-1 §1.4 (filtered, selectSource state), §1.8 (sorting without the button); index: source, selectSource, filtered, library, warmLibrary, missingAt, clearMissingSoon, playlists, songSort x2, sortSongs x2, sortedBy, sortedOf, sortedAs, LEADING, sortKey
- main-2 §1.7 Remove only (library half), §1.8 playlistJob outcome rules, §1.13 (Offline facade, failures reset before want); index: ownAlbum, ownArtist, downloadsChanged, metered (data half)
- main-4 §1.15 (loadPlaylists and the three playlist loaders); index: loadPlaylists
- main-5 §1.10 library halves: scan (library.scan + library.add), applyTags (library.retag); index: localList

## Brief

EngineLibraryRepository over `c.engine.library`: reads songs, favorites and history on Dispatchers.IO on first use (this replaces warmLibrary's thread) and again on invalidate(); `all` as stored, `shown` = filtered by the filter and by `c.accounts.signedIn` (rule of main-1 §1.4, recombined when the filter or the accounts change); isFavorite from a key set, toggleFavorite; sortOf / sorted per main-1 §1.8 in SongSorting.kt (the eight orders, Collator of Locale.TRADITIONAL_CHINESE at SECONDARY strength, LEADING / sortKey, the memo); ownAlbum / ownArtist per main-2 §1.4; removeLocal = the 'Remove only' button of main-2 §1.7 (read the library, drop the id, save; nothing is stopped), then emit LibraryEdit.Removed; retag = library.retag(track, title, artist, album, filed), re-read, emit LibraryEdit.Retagged(next), return next; `edits` is a SharedFlow with replay 0 (deleting a file does not emit); scanPhone = library.scan() then library.add(found), re-read, Outcome.Done(found.size), any exception = Outcome.Failed(R.string.permission_denied), with no permission question of its own; clearMissingSoon (10 minutes). EnginePlaylistsRepository: `all` in Sources.PROVIDERS order from <provider>_library/playlists, of(), editable(), tracks() (local list as localList; MediaServer.playlist / SpotifyLibrary.playlist / youtube.playlist; failure = Outcome.Failed(R.string.network_error)), create / add / remove / rename / delete through Playlists with the failure mapping of playlistJob (message "rejected" -> R.string.playlist_refused, else R.string.playlist_failed, logged with why()), reload after each, `edited` emitted after add / remove. EngineDownloadsRepository over Offline: state re-read on Offline.changed (set while the UI is in front, UiAware), the once-only failures toast of downloadsChanged through Messages, can / has / waiting / remove / clear / size / metered, and want = Offline.failures set to 0, then Offline.want. Offers nothing beyond the three interfaces.
