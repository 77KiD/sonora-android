# Work package `library-songs`: History, Songs and Favorites pages

Kind: screen package.
Working copy: `/home/user/kt-work/s-b` (branch `kt/s-b`).

Built before you and present in the working copy: the whole foundation (contracts, data layer, shared components, shell). Other screen packages may or may not be there; you never refer to their code (rule R9).

## Files you own

Paths under `app/src/main/kotlin/`. The directories these files are in (`ui/<dir>/`, `state/<dir>/`, `data/<dir>/`) are wholly yours: you may add more files inside them. The files listed must exist.

- `org/sonora/personal/ui/songs/SongsFeature.kt`
- `org/sonora/personal/ui/songs/SongsPages.kt`
- `org/sonora/personal/state/songs/SongsViewModel.kt`

## Covers

- main-1 §1.7 pages history, songs, favorites (drawRows cases), with §1.8-§1.10 through components
- main-1 index: the history / songs / favorites branches of drawRows

## Brief

`@Keep object SongsFeature` offers Destination.History, Songs, Favorites. Owns ui/songs, state/songs, data/songs. Each page is a PageScaffold(sync = true) (a pull syncs the shown services and looks for the phone's songs again when the filter is 'local') with the header the spec gives that page: Songs = CollectionHeader(kind library, title songs, placeholder 'music', extra = SortButton(Prefs.SongSort) when there are songs); Favorites = the same with placeholder 'heart' and SortButton(Prefs.FavoriteSort); History as main-1 §1.7 says. EmptyBox with the page's message when there is nothing, else songTable over LibraryRepository.shown sorted with LibraryRepository.sorted (re-sorted when the pref flow changes, off the main thread). Tap = LocalActions.play(list, index); long press = Overlay.TrackMenu(track, list = the table's list). A song un-hearted on the Favorites page leaves the list at once, because the list follows the library (accepted difference, open question). Uses only shared repositories.
