# Work package `detail`: Detail page: playlist, album and artist pages

Kind: screen package.
Working copy: `/home/user/kt-work/s-b` (branch `kt/s-b`).

Built before you and present in the working copy: the whole foundation (contracts, data layer, shared components, shell). Other screen packages may or may not be there; you never refer to their code (rule R9).

## Files you own

Paths under `app/src/main/kotlin/`. The directories these files are in (`ui/<dir>/`, `state/<dir>/`, `data/<dir>/`) are wholly yours: you may add more files inside them. The files listed must exist.

- `org/sonora/personal/ui/detail/DetailFeature.kt`
- `org/sonora/personal/ui/detail/DetailPage.kt`
- `org/sonora/personal/state/detail/DetailViewModel.kt`

## Covers

- main-1 §1.7 page detail
- main-2 §1.4 (what each kind of page shows and loads), §1.5
- main-4 §1.15 (the page and its loading)
- main-1 index: detailKind, detailTitle, detailMeta, detailArtwork, shownList, detailAlbums, detailCover, results (detail songs)
- main-2 index: detailReplace, albumStrip, openArtist / openCatalogArtist / goArtist (page halves)

## Brief

`@Keep object DetailFeature` offers Destination.Detail. DetailViewModel (pageViewModel, one per back-stack entry) turns the DetailRequest into DetailUiState(kind, title, meta, cover, artwork, songs, albums, playlist, loading): Songs = as given; OfPlaylist = header at once (kind album_label or playlist_label, meta owner + ' · ' + source label), songs from PlaylistsRepository.tracks, R.string.loading then R.string.network_error on the status line; YouTubeArtist / CatalogArtist / ArtistOf = the rules a), b), c) of main-2 §1.4 over CatalogRepository (own songs as fallback, R.string.catalog_none). Reload in place (the old detailReplace) whenever PlaylistsRepository.edited emits the shown playlist and on pull to refresh: PageScaffold(onRefresh = reload) reloads an OfPlaylist page; on any other kind of detail page a pull reads nothing. The page follows LibraryRepository.edits as the old page patched `results`: Removed drops the rows with that key ('Remove only' of the song menu), Retagged replaces the row with the same key (the tag editor). Page: CollectionHeader with SortButton(Prefs.DetailSort) as extra when there are at least two songs, the album strip (SectionTitle R.string.albums, CardStrip of CoverCards that call LocalActions.openPlaylist), songTable of LibraryRepository.filtered(songs) sorted by the detail order; tap = LocalActions.play(list, index), long press = Overlay.TrackMenu(track, the shown playlist when it is not an album, list = the table's list). Stale answers are impossible by construction (one ViewModel per entry, load job cancelled on reload).
