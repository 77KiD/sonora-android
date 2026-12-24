# Work package `library-collections`: Albums, Artists and Playlists pages, followed artists, pin menu

Kind: screen package.
Working copy: `/home/user/kt-work/s-a` (branch `kt/s-a`).

Built before you and present in the working copy: the whole foundation (contracts, data layer, shared components, shell). Other screen packages may or may not be there; you never refer to their code (rule R9).

## Files you own

Paths under `app/src/main/kotlin/`. The directories these files are in (`ui/<dir>/`, `state/<dir>/`, `data/<dir>/`) are wholly yours: you may add more files inside them. The files listed must exist.

- `org/sonora/personal/ui/collections/CollectionsFeature.kt`
- `org/sonora/personal/ui/collections/AlbumsPage.kt`
- `org/sonora/personal/ui/collections/ArtistsPage.kt`
- `org/sonora/personal/ui/collections/PlaylistsPage.kt`
- `org/sonora/personal/ui/collections/PinMenu.kt`
- `org/sonora/personal/state/collections/CollectionsViewModel.kt`
- `org/sonora/personal/data/collections/FollowedArtistsRepository.kt`

## Covers

- main-1 §1.15, §1.16
- main-2 §1.1, §1.2 (the page; the card is components-pages), §1.19
- main-4 §1.17.1
- main-1 index: albumsPage, artistsPage
- main-2 index: artistMenu, playlistsPage, favoritesCard, playlistObjects, subscribed, subscribedAsked, subscribedFailed, subscribing, deezerFollowed, deezerFollowedAsked, deezerFollowedFailed, askDeezerFollowed, askSubscribed
- main-4 index: pinMenu

## Brief

`@Keep object CollectionsFeature` offers Destination.Albums, Artists, Playlists and Overlay.PinMenu. All three pages are PageScaffold(sync = true). Albums: grid of library albums grouped by albumKey, tap opens Destination.Detail(DetailRequest.Songs(album_label, ...)), long press = Overlay.PinMenu(Pin.album). Artists: library artists plus followed artists of YouTube Music and Deezer, fetched once per opening and again on a pull (onRefresh, which returns when the fetch ended) by FollowedArtistsRepository (own data file over c.engine.youtube and WebMusic), with the loading / failed notes; a followed card opens DetailRequest.YouTubeArtist or CatalogArtist; artistMenu (PopupList: pin / unpin, songs in your library). Playlists: the cards are PlaylistsRepository.all filtered by the source filter alone (playlistObjects). With none: a note (R.string.playlists_empty when YouTube is signed out, else SyncRepository.status('youtube'), or R.string.youtube_empty_playlists when that is blank) and the Accounts pill. Else the Favorites card (heart placeholder, song count of the shown favourites, opens Destination.Favorites) followed by one PlaylistCard (components-pages: tap opens the playlist, long press the pin menu) per card, in a grid of columnsFor(layout, 2, 150.dp). PinMenu: PopupList per main-4 §1.17.1: pin / unpin (LocalActions.togglePin), rename (NameDialog + LocalActions.playlistJob { rename }), delete (ConfirmDialog + playlistJob { delete }), export as M3U (Overlay.ExportM3u) with the same conditions.

## Added by main 0.15.0

The row of new releases above the Artists grid is yours: `main-6.md` part B and `/home/user/kt-spec/main-0.15.diff` (`newReleases`, `fillReleases`, `readReleases`). Its reading and its store (`youtube_releases`) go in a repository of your own under `data/collections/`.
