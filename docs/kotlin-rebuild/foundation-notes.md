# What the builders of the foundation found

Read this after the architecture. Each line was reported by the builder of the package named; it says where the
code in the working copy differs from, or adds to, section 5, and what a caller has to do about it. The code is
the truth; this list is so that you do not find these things out the hard way.

Changed after these reports: `PlaybackRepository.setShuffle(on)` now exists (it writes the phone's own shuffle
flag), and `AppActions.playAll` uses it. The app-actions lines about shuffle below are therefore settled.

## data-core

- FeedItem.Collection / Playlist has one album flag, but the Java decides 'album' two ways (home card: kind == "album"; opened page: Catalog.album(card)). Solved inside sectionOf as described under spec_differences; no contract file was changed.
- AvatarRepository.remove() cannot report a failed delete to its caller; the repository toasts instead. The accounts package must not toast for it a second time.
- StringsRepository.string's KDoc in Repositories.kt says Languages.string(app, id, args); the implementation prefers the attached activity's resources (see spec_differences).

## data-library

- EngineLibraryRepository and EnginePlaylistsRepository also implement UiAware.uiCreated() (the library starts its first read; the playlists open the nine <provider>_library stores on IO, the rest of warmLibrary). The card names UiAware only for downloads. Nothing depends on these calls: first use of `all` / `shown` does the same.
- EngineDownloadsRepository needs UiLifecycle to call uiResumed() and uiDestroyed() on it, and reads c.lifecycle.foreground. If data-services does not call uiResumed() on c.downloads, Offline.changed is never set: state then follows only this repository's own want / remove / clear, and failures are never said.
- LibraryRepository.shown.favoriteKeys is not specified. Built: the whole key set, not only the keys of the shown favorites.
- DownloadsState has no `loaded` flag, so the first access of `state` reads Offline.list / bytes / pending on the calling thread (as the old page did); later reads run on IO. LibraryState starts with loaded = false and is filled from IO.
- isFavorite() answers from the key set once the library is loaded; before that it asks Library.favorite (a preferences lookup) on the calling thread.
- PlaylistsRepository.reload() and the first read of `all` are synchronous on the calling thread (the old loadPlaylists ran on main). The contract does not say which.
- Container.single is called from Dispatchers.IO (c.engine inside the first library read). AppContainer.single must be thread-safe; the test container's is not.

## data-playback

- desktopTrouble(e) (failure -> toast string id) is assigned to data-desktop, which is built after this package and has no shared declaration. DesktopFollow needs it for the toasts of act, seekNow and toggleFavoriteNow, so it carries its own private copy (trouble(e)) with the same six mappings. data-desktop will have a second copy.
- PlaybackRepository.videoSeen(seen) is documented as PlaybackService.playerSeen only; the Java's seenVideo() also told playerAway(!foreground) each time. Solved inside the implementation (see spec_differences).
- UiAware has no way to say which window a call is for. ServiceWatch counts uiCreated/uiDestroyed and uiStarted/uiStopped so that a new window made before the old one is destroyed does not lose the receiver or the watched flag; this relies on the UiLifecycle implementation (data-services) calling the pairs balanced.

## data-desktop

- DesktopRepository.syncLibrary(): Outcome<UiText> has no way to say 'nothing' for a call made while a sync runs (the Java returned silently, before its toast). Built: the second call returns Outcome.Failed(R.string.desktop_syncing) and changes nothing. desktop-link should check link.syncing before it toasts R.string.desktop_syncing and calls.
- No contract says whether a window exists (the old `alive`), which the Java checked before the phone-side steps of takeFromDesktop (pause the computer, start the phone) and before resuming the phone after a failed sendToDesktop. Built inside the file as c.platform.withActivity { true } == true (a window is attached to the PlatformBridge). ServiceWatch.alive of data-playback was not used, as the card forbids shared code.
- pair(host, code, foundName) does not say who trims the address and trims/upper-cases the code or who refuses empty fields. Built: the repository does both itself as well (trim { it <= ' ' }, uppercase(Locale.ROOT); empty -> Outcome.Failed(R.string.desktop_pair_missing)); both are idempotent if the dialog already did them.
- syncLibrary and pair run on c.scopes.app (async + await) so they finish and link is updated even if the caller is cancelled; the result toast is the caller's (desktop-link), so a caller whose scope dies with its dialog shows no result toast, where the Java showed it as long as the activity lived.

## data-services

- ServiceState.busy and ServiceState.status are not defined by the contract text. Built: for spotify busy = SpotifyAccount.busy and status = text(SpotifyAccount.status) (what the Spotify card and its actions need); for every other source busy = false and status = null. Whether a library is being read is only in SyncRepository.busy.
- Messages has a single notice, so the old pair notice()/searchNotice cannot be expressed through it; solved inside EngineSyncRepository (internal settle(), called by EngineAccountsRepository through a cast of c.sync).
- UiLifecycle has no member for restoreYouTube and it must run after the playback repository registered its receiver; EngineUiLifecycle calls the internal EngineAccountsRepository.restoreYouTube() through a cast of c.accounts. With another AccountsRepository implementation it is skipped.
- AccountsRepository has no way to reset spotifyWasReady for the Client ID change (main-3 §1.8 step 4). Not needed in practice: account.useClient() makes the account not ready and its changed() resets the flag.
- The contract does not say whether a screen package's own repository (made with Container.single) that implements UiAware is told of the window's life. Built: AppContainer.single hands each UiAware it makes to EngineUiLifecycle.adopt(), which tells it what it missed (uiCreated/uiStarted/uiResumed as the window stands) and every later event, after the shared repositories.

## components

- SeekBar(progress, onSeek, modifier, color, onDrag) has no `enabled`; the old bars were disabled by has && duration > 0 && !loading. Solved inside SeekBar by collecting LocalContainer.current.playback.state, so SeekBar needs LocalContainer and cannot be used for anything but the app's playback.
- SeekBar has no parameters for the track and thumb colours; the player's 0x55FFFFFF / white are chosen from palette.night inside the component.
- TrackArtwork / ArtPlaceholder have no background colour parameter. The full screen player's cover used round(0x22FFFFFF, 14) instead of MUTED_BG; now-playing can only get that by providing a LocalPalette copy with another mutedBackground around TrackArtwork (corner = 14.dp is a parameter).
- ArtPlaceholder and the artwork composables default to corner = 6.dp while placeholder(glyph) used 8dp; every caller that rebuilds a placeholder() or card must pass 8.dp (or 999.dp for round).
- Rule() is always full width and hairline high; the vertical edge line of the queue column (max(1px, 0.7dp) wide) cannot be made with it and has to be drawn by its owner.
- Section 6.4 asks for the bound key in 'a tag slot of its own'; View.setTag(int, Object) needs a resource id and no new resource is allowed, so the key is a field of a private ImageView subclass (ArtView).

## components-dialogs

- PopupItem(label, onClick) cannot say that an item is ticked, but two of the four platform popups it replaces had checkable items with the current one checked (sort menu, main-1 §1.8; theme variants, main-4 §1.9.4). I added an overload beside the exact one: PopupList(anchor: IntRect, items: List<PopupItem>, checked: Int, onDismiss: () -> Unit), which shows a box on every row and ticks the row at `checked`. components-songs (SortButton) and themes need to call it to keep the tick.
- The contract has no way to show a plain message (the old setMessage) except ConfirmDialog, yet about ten old dialogs show a message with other button sets (Close only, three buttons, a message that changes while loading). I added the public helper `@Composable fun ColumnScope.DialogMessage(text: String)` in Dialogs.kt (24dp sides, 16sp, scrolls when long) for use inside AppDialog's content.
- AppDialog's content slot gets no padding and does not scroll (it stands for setView); callers bring the paddings their spec gives. This is stated in the KDoc because §5.12 does not say it.
- Order of callbacks, which §5.12 leaves open: every closing button, ChoiceDialog, SingleChoiceDialog, MultiChoiceDialog's Save, ConfirmDialog, NameDialog and PopupList call onDismiss FIRST and the action second, so an action can open the next dialog through the same state slot the dismissal cleared. A caller whose onDismiss clears something its action reads at call time would break.
- SingleChoiceDialog closes on a pick (onDismiss, then onPick), as all four old single-choice lists did; §5.12 does not say so. MultiChoiceDialog's positive button is R.string.save, as all three old ones were.
- AppDialog has no parameter for a dialog that cannot be dismissed (the update download used setCancelable(false)). The caller passes an onDismiss that does nothing and closes the dialog from its button's action; stated in the KDoc.
- §5.12 says all shared composables read SonoraTheme.palette 'so inside NightTheme they are the full screen player's'. For dialogs and menus that would put white text on a light theme's card. AppDialog, DropMenu and PopupList therefore fall back to the theme's own palette when palette.night is true, read from LocalContainer.current.theme (internal helper DayTheme in Dialogs.kt). Outside NightTheme the container is not touched.
- Anchor.bounds and every `anchor: IntRect` are taken as window coordinates (positionInWindow plus size, not clipped by scrolling parents). §5.12 only says 'in the window'; CoverCard's onLongClick bounds and Overlay.PinMenu/AccountMenu/DeviceMenu anchors must use the same.
- Two internal names were added to package ui.components and are visible to later packages of the module: RadioMark(on) and CheckBoxMark(on) (Dialogs.kt), plus DayTheme.

## components-pages

- CardStrip(modifier, content: LazyListScope.() -> Unit) does not say who gives a card its width. Solved inside Cards.kt: the strip wraps the scope it hands to `content`, so every item()/items() entry is laid out in a box Dimens.CardWidth wide with that width as its minimum; a caller needs no Modifier.width (passing width(Dimens.CardWidth) as well does no harm). A stickyHeader in a strip is not wrapped.
- PageScaffold does not say what paddings the header gets. Decided in Page.kt and written in its KDoc: start 16dp, top 4dp, end 16dp from the scaffold; the header is outside the pull-to-refresh box; the search package must not add the page's side paddings again.
- AppActions.refresh does not say whether `refreshing` turns true before refresh() returns. Material 3 1.3.2 (read in the bytecode of PullToRefreshModifierNode.onRelease) leaves the indicator at the threshold after onRefresh until isRefreshing changes. PageScaffold therefore sends the indicator back (animateToHidden) when `refreshing.value` is still false right after refresh() returned; if DefaultAppActions turns the flag on later, the indicator goes back and then comes down again.

## components-songs

- songTable(countLine: Boolean = false): every old table drew the count line and the rule (search, History, Songs, Favorites, Detail, Downloads, Radio). Callers must pass countLine = true to keep the old look; the default leaves both out.
- songTable has no `total` parameter (table(tracks, total)); the count line shows tracks.size. No call in the old Java passed a different total.
- songTable always adds one item before its rows (key keyPrefix + ':head'), also when countLine is false: it is where the AI marks are asked. Row keys are keyPrefix:index:track.key(). A page that computes list indexes must count that item; two tables in one list need different prefixes.
- SortButton(list, modifier) cannot do the second half of the old choice ('showRows(); scroll.scrollTo(0,0)'): it has no access to the page's LazyListState. The page that collects the pref must scroll its list to the top when the order changes (main-1 §5 item 14).
- SortButton sets no height of its own (the Java button got 38dp from the header's layout params). CollectionHeader's extra slot forces 38dp on whatever it is given; used anywhere else SortButton is as tall as its text.
- CollectionHeader's extra slot: the Java made a TextView extra single-line with an end ellipsis. SortButton does that itself; the shared Pill (the Downloads page's clear button) has no line limit, so a long label there wraps inside the 38dp instead of being cut.
- QueueList(modifier, highlight) has no way to give the padding that scrolls with the rows, which the three old lists had (side panel 4/0/4/16dp, drawer 8/0/8/16dp, full screen player 0/6/0/12dp upright and 0/6/0/56dp sideways). I added an overload beside the exact one: QueueList(contentPadding: PaddingValues, modifier: Modifier = Modifier, highlight: Color = Color.Unspecified). shell-panels and now-playing should call it; padding put on `modifier` stays outside the scrolling area.
- PlaybackState has no field for the phone's own shuffle flag. The queue label 'Up next (shuffled)' used PlaybackService.shuffle; QueueList reads PlaybackState.shuffle, which is the computer's flag while following.
- LibraryState.favoriteKeys has no stated key format. The row's heart assumes it holds Track.key() values (source:id, the key the engine's favorites store uses).
- CatalogRepository.aiMarks has no stated content. The row assumes it holds Deezer track ids (the old aiSongs) and shows 'AI · ' when source is deezer and track.id is in the set.
- DownloadsRepository.has / waiting are plain calls with no per-song flow: each visible row calls them again whenever DownloadsState changes (remember keyed on the state object), so it relies on `state` emitting a new value on every Offline.changed, a song starting to wait included.
- CollectionHeader's 'Download all' key asks DownloadsRepository.can for the songs until one says yes, keyed on the track list and on AccountsRepository.services, so it relies on `services` changing when a service signs in or out.

## shell-panels

- PlaybackRepository has no playerAway. The old seenVideo() called PlaybackService.playerAway(!foreground) before playerSeen on every player update ('the player may have been made after Sonora came back on screen'). YouTubePlayer starts with away = true and seen = false, and architecture 6.5 has data-playback call playerAway only on uiResumed / uiPaused. If the service (and its player) is made while Sonora is already in front, nobody tells it away = false until the next pause and resume, so the page stays in its small mode although VideoPanel reports videoSeen(true). Cannot be solved in my files; data-playback's videoSeen (or ServiceWatch on every broadcast) should also send playerAway(!foreground).
- Architecture 5.12 and the app-shell card do not say who draws three things; I drew them inside my composables because the old members given to this package (createPlayer, createBar, queuePanel, sideScroll) drew them: (1) MiniPlayer and PlayerBar each start with their own Rule(); (2) QueuePanel draws the vertical edge line (max(1px, 0.7dp), BORDER) on its start side and sets width(Dimens.QueueWidth).fillMaxHeight() after the caller's modifier; (3) SidebarContent paints palette.sidebar, scrolls and pads itself, and with logo = false sets width(Dimens.SideWidth).fillMaxHeight() after the caller's modifier. app-shell must not add a second rule, edge or background, and need not size the two columns.
- SidebarContent has only `logo` to tell the upright drawer from the sideways column, so the paddings (12/18/12/18 against 8/8/8/12dp) and the fixed width are tied to it: logo = true is the drawer form.
- VideoPanel(modifier) cannot know it stands atop the queue, where the size rule differs. Solved with an internal overload VideoPanel(modifier, atopQueue) in VideoPanel.kt that QueuePanel calls; the public one is the between-status-line-and-page place (upright, or sideways with the queue folded).
- MiniPlayer.kt holds internal helpers shared with PlayerBar.kt (NowCover, NowNames, NowHeart, NowDevice, NowPlayKey, NowSeekRow); ui/app is shared with app-shell, so they are visible to its files in the same package. They are not meant for other callers.

## app-actions

- PlaybackRepository cannot set the phone's shuffle flag: it has only toggleShuffle(), which steers the computer while following and is dropped when no player service runs. playAll needs `PlaybackService.shuffle = shuffled` before the queue. Suggested fix in data-playback: `fun play(tracks, index, shuffle: Boolean)` or `fun setShuffle(on: Boolean)`; playAll then becomes two lines and the emulation in DefaultAppActions.playAll (fields shuffleLater, SHUFFLE_WAIT_MS) can go. I could not follow R1 (own data file) because my card owns only a state file and PlaybackService may only be named under data/playback/.
- No contract gives 'alive' (activity not destroyed). Coroutines on scopes.app still navigate and run playlistJob's `after` when the activity is gone; toasts are dropped by Messages as designed.
- LibraryRepository has ownAlbum(track) and ownArtist(name) but nothing for an album pin's key, and ownArtist returns nothing for an empty name where the Java's openPin did not check. openPin therefore filters LibraryRepository.all itself with albumKey / firstArtist and AccountsRepository.signedIn.

## app-shell (built, reviewed; on claude/kotlin-rebuild at 0586d19 and later)

Read before building a screen package:

- **FeatureSlot**: `@Composable fun FeatureSlot(slot: Slot, modifier: Modifier = Modifier)` is declared in
  `ui/app/FeatureCatalog.kt` (package `org.sonora.personal.ui.app`), next to FeaturePage and FeatureOverlay. A page
  that places ThemeStrip, PlaybackSettings or Lyrics imports it from there. The cards' word "FeatureSlot" means this.
- **Feature.Background()** runs inside its own ViewModel store (key `background:<class>`) that lives as long as the
  window, so `pageViewModel` works inside it.
- **Slot.NowPlaying** is placed by the shell (PlayerHost). It has its own ViewModel store and saved state (key
  `player`), made when NavState.playerOpen turns true and cleared when it turns false.
- **Z-order**: frame, then PlayerHost, then OverlayHost. Overlays (dialogs, menus) opened from the player draw above it.
- **Navigator**: `NavViewModel.of(owner, container)` is the AppNavigator; SonoraApp finds the activity through
  `LocalActivity`. Search entries are stored as a plain `Destination.Search()`.
- **Window**: edge to edge; the bars are transparent with BG painted under them. Pages get insets from the shell's
  frame; do not add system-bar padding yourself unless the card says so.
- **Back**: the root BackHandler is registered first, so a BackHandler in a drawer, the player or a page takes
  precedence by composition order.
- A string-pack change restarts everything under `key(strings.revision)`, including rememberSaveable state.
- `MainActivityTest` (Robolectric) starts the real window and finds the text "Home is not built yet": a screen
  package that replaces that placeholder must update that assertion in the same commit.
