# Work package `search`: Search page, source tiles, moods and genres, genre page

Kind: screen package.
Working copy: `/home/user/kt-work/s-a` (branch `kt/s-a`).

Built before you and present in the working copy: the whole foundation (contracts, data layer, shared components, shell). Other screen packages may or may not be there; you never refer to their code (rule R9).

## Files you own

Paths under `app/src/main/kotlin/`. The directories these files are in (`ui/<dir>/`, `state/<dir>/`, `data/<dir>/`) are wholly yours: you may add more files inside them. The files listed must exist.

- `org/sonora/personal/ui/search/SearchFeature.kt`
- `org/sonora/personal/ui/search/SearchPage.kt`
- `org/sonora/personal/ui/search/GenrePage.kt`
- `org/sonora/personal/state/search/SearchViewModel.kt`
- `org/sonora/personal/state/search/GenreViewModel.kt`
- `org/sonora/personal/data/search/SearchRepository.kt`
- `org/sonora/personal/data/search/ExploreRepository.kt`

## Covers

- main-1 §1.6, §1.14
- main-2 §1.18
- main-1 index: searchBox, search (field), createSearchBox, search(), join, browse, results (search results)
- main-2 index: genres, genresAsked, genresFailed, genreTitle, genreShelves, genreFailed, exploreHolder, exploreShelves, fillExplore, exploreTiles, openGenre, genrePage

## Brief

`@Keep object SearchFeature` offers Destination.Search and Destination.GenrePage. The search box is the PageScaffold header: field, Search pill, IME Search action; its text and the results live in an appViewModel (they survive leaving the page; a page opened with an empty box shows no left-over songs). Destination.Search(query, focus): a non-null query is put in the box and NOTHING is searched (the old handleIntent only set the text; the listener presses Search and the search then takes its Spotify-link shortcut); focus = true gives the box the focus and opens the keyboard (the sideways title bar's search key, the sidebar's Search row), otherwise the page opens unfocused. Emptying the box while results are shown clears the results and the status line and brings the tiles back, keeping focus and keyboard if the box had them. SearchRepository (own data file) runs the query over every signed-in source in the order and with the notices of main-1 §1.6 (search_signed_out, search_spotify_skipped, search_youtube_skipped, searching, search_source_failed joined with join) and the spotify link shortcut; a new query cancels the old one. Result rows: songTable, tap = LocalActions.radio(track, results) (station mode), long press = Overlay.TrackMenu(track, list = results). Pull to refresh (onRefresh): the query again when there are results, else the moods and genres again if they are missing. With an empty box: the four source tiles (browse) and the moods and genres tiles from ExploreRepository (one fetch per opening, error note on failure, no retry loop: architecture N18). A tile opens Destination.GenrePage(Genre); the genre page has the crumb back to search (Destination.Search(), unfocused), title, loading / error / empty note or FeedShelf per section, loaded by a pageViewModel; a pull there reads nothing.
