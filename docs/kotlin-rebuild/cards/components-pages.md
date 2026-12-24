# Work package `components-pages`: Shared components: cards, strips, grids, feed shelves, page scaffold

Kind: foundation.
Working copy: `/home/user/kt-work/f-ui` (branch `kt/f-ui`).

Built before you and present in the working copy: contracts, components.

## Files you own

Paths under `app/src/main/kotlin/`. You may add more files inside directories that are wholly yours (a screen package owns its `ui/<dir>/`, `state/<dir>/`, `data/<dir>/`).

- `org/sonora/personal/ui/components/Cards.kt`
- `org/sonora/personal/ui/components/Page.kt`

## Covers

- architecture.md §5.12 Cards.kt (with PlaylistCard), Page.kt (PageScaffold with sync)
- main-1 §1.5 (the pull container), §1.7 pageTitle / sectionTitle, §1.11 shelf / homeCard / shortcuts; index: refresh, pageTitle, sectionTitle, shelf, homeCard, shortcuts
- main-2 §1.2 (playlistCard), §1.3; index: strip, cardParams, card, columns, pageWidth, grid x2, empty, pageNote, playlistCard
- main-3 §1.3; index: serviceMarks

## Brief

Cards.kt and Page.kt of architecture §5.12, exact signatures. CoverCard (card: square or round picture, title, muted line; a long press hands over the card's bounds), CardStrip (LazyRow, cards Dimens.CardWidth wide, Dimens.CardGap apart), gridItems (rows of the page's lazy column, never a nested scroller), columnsFor. PlaylistCard (playlistCard of main-2 §1.2): UrlArtwork with the 'queue' placeholder, the title, 'owner · source label' (the label alone without an owner); tap = LocalActions.openPlaylist, long press = Overlay.PinMenu(Pin.playlist(card), bounds); it is shared because the Playlists page and the home page's 'Your playlists' strip both draw it. FeedShelf (mixed-page heading with the service mark, shortcuts grid for an untitled section when provider is null) and FeedCard (taps call LocalActions.radio / openPlaylist); ServiceMarks (main-3 §1.3). Page.kt: PageScaffold = one LazyColumn with the page paddings of main-1 §1.1 inside Material 3 PullToRefreshBox bound to LocalActions.refreshing; a pull calls LocalActions.refresh(sync, onRefresh ?: {}); refresh = false leaves the pull out; the optional header stays above the list. PageTitle, SectionTitle (with the more action), EmptyBox, PageNote. Uses contracts and components.
