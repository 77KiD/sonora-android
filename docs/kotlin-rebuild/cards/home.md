# Work package `home`: Home page: library home, a service's home, quick picks deck

Kind: screen package.
Working copy: `/home/user/kt-work/s-a` (branch `kt/s-a`).

Built before you and present in the working copy: the whole foundation (contracts, data layer, shared components, shell). Other screen packages may or may not be there; you never refer to their code (rule R9).

## Files you own

Paths under `app/src/main/kotlin/`. The directories these files are in (`ui/<dir>/`, `state/<dir>/`, `data/<dir>/`) are wholly yours: you may add more files inside them. The files listed must exist.

- `org/sonora/personal/ui/home/HomeFeature.kt`
- `org/sonora/personal/ui/home/HomePage.kt`
- `org/sonora/personal/ui/home/ProviderHome.kt`
- `org/sonora/personal/ui/home/Deck.kt`
- `org/sonora/personal/state/home/HomeViewModel.kt`

## Covers

- main-1 §1.11 (providerHome), §1.12, §1.13
- main-1 index: providerHome, homePage, MIXED, mixable, QUICK_PICKS, QUICK_ROWS, quickAt, songsAt, quickPicks, deck, pageButton, quickRow

## Brief

`@Keep object HomeFeature` offers Destination.Home. Owns ui/home, state/home, data/home. The page follows LibraryRepository.filter: exactly one of youtube / spotify / applemusic / deezer shows that service's home when providerHome's conditions hold (quick picks from the feed or the hour-seeded shuffle of the shown library, loading line, then FeedShelf per section), else the library home of main-1 §1.12: quick picks (only when some service is signed in), the 'Your playlists' strip (SectionTitle R.string.your_playlists with more = Destination.Playlists, then a CardStrip of PlaylistCard for the first 12 of PlaylistsRepository.all filtered by the source filter alone), the History strip (first 12; a tap is LocalActions.radio(song, shown library)), the mixed shelves (MIXED = 6 per service, mixable) and the Songs deck. Calls HomeRepository.touch(provider) each time it shows a provider. Pull to refresh: PageScaffold(onRefresh = { again() for youtube, spotify, applemusic and deezer; touch() for the ones shown; wait until none of them is loading }); no sync on this page. The deck (quick picks and songs cards): paged columns of QUICK_ROWS rows, pager arrows, swipe physics of main-1 §1.13; deck positions live in an appViewModel. Taps: a quick-pick row is LocalActions.radio(track, shown library); a row of the Songs deck is LocalContainer.current.playback.play(sorted, index) directly, with no sign-in check and no permission request, as the old page did. Long press on a deck row = Overlay.TrackMenu(track, list = the Songs deck's sorted list). Uses HomeRepository, LibraryRepository, PlaylistsRepository, AccountsRepository, FeedShelf, PlaylistCard, PageScaffold.
