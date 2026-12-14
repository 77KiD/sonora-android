# Sonora MainActivity spec, part 1 of 5: members starting on lines 1-890

Source: `/home/user/sonora-kt/app/src/main/java/org/sonora/personal/MainActivity.java`
(`public final class MainActivity extends Activity implements SpotifyAccount.Listener`, line 25).

This part covers every member whose declaration starts on lines 1-890: the activity's core state, `onCreate`,
the window skeleton for both orientations (`buildLayout`), the landscape player bar (`createBar`), search,
pull-to-refresh, the page dispatcher (`drawRows`), sorting, the collection header, the virtualised song table,
the services' home feeds, the home page, the Quick picks / Songs "deck", the Browse tiles, the Albums page and
the Artists page.

Conventions used below

- "portrait" = the code's `landscape == false` ("upright"); "landscape" = `landscape == true` ("sideways").
  There is no separate tablet/wide layout: the only switch is the configuration's orientation. Landscape does
  adapt its column counts to the available width (see `columns`, section 1.13).
- Colours are the theme palette fields: `BG, CARD, TEXT, MUTED, PRIMARY, ON_PRIMARY, BORDER, ACTIVE, SIDEBAR,
  ROW_ACTIVE, ROW_BORDER, MUTED_BG, PROGRESS` (see section 2).
- "io" = the field `io` (fixed pool of 3 threads). "main" = the field `main` (Handler on the main looper).
- Helpers defined OUTSIDE this stretch but used by it (described here only as far as needed to read this part;
  the reader who owns them documents them fully):
  - `dp(float)` px = round(value x density).
  - `text(String,int sp,int color)` a TextView in the Inter regular typeface, `includeFontPadding=false`,
    gravity centre-vertical.
  - `vertical()` / `horizontal()` LinearLayouts.
  - `rule(color)` a full-width line `max(1px, 0.7dp)` high.
  - `round(color, radiusDp)` a filled rounded rectangle; `selectable()` the platform
    `selectableItemBackground` ripple.
  - `pill(labelRes, primary, action)` a 13sp semibold centred label, 16dp side padding, fully rounded (radius
    999dp): primary = `PRIMARY` fill with `ON_PRIMARY` text; otherwise `CARD` fill, 1dp `BORDER` stroke, `TEXT`
    text.
  - `icon(kind, labelRes, action)` a `Glyph` (custom View announced as a Button) with content description
    `getString(labelRes)`, ripple background, default size 44x44dp, click runs `action`. `kind` maps to a
    drawable through `glyphResource`: `sidebar`=`R.drawable.up_sidebar`, `back`=`up_back`, `forward`=`up_forward`,
    `search`=`up_search`, `user`=`up_user`, `queue`=`up_queue`, `heart`=`up_heart`, `heart_filled`=`up_heart_filled`,
    `shuffle`=`up_shuffle`, `previous`=`up_previous`, `play`=`up_play`, `pause`=`up_pause`, `next`=`up_next`,
    `repeat`=`up_repeat`, `repeat_one`=`up_repeat_one`, `monitor`=`up_monitor`, `lyrics`=`up_lyrics`,
    `maximize`=`up_maximize`, `download`=`up_download`; anything unknown = `up_settings`. The glyph is drawn
    20dp (22dp when `filled`). Tint: `TEXT` when `active` or when the kind is `play`, `pause`, `sidebar`, `back`
    or `heart_filled`; otherwise `MUTED`. `filled=true` draws a `PRIMARY` circle filling the view with the glyph
    in `ON_PRIMARY`. An `active` `shuffle`/`repeat` glyph also gets a 2dp-radius dot 4dp under the icon. If
    `picture` (a Bitmap) is set, a 14dp-radius circular crop of it is drawn instead of the icon.
  - `artwork(Track)` an ImageView (scale CENTER_INSIDE, background `round(MUTED_BG,6)`, clipped to outline) that
    starts as `R.drawable.up_music` tinted `MUTED` and then loads the song's cover via
    `Artwork.load(this,image,track,io)`; content description = the track's album, or `R.string.now_playing`
    when the track is null (no load then).
  - `placeholder(glyph)` an ImageView with background `round(MUTED_BG,8)` holding a 28dp `MUTED` glyph:
    `"heart"`=`up_heart_filled`, `"queue"`=`up_queue`, `"user"`=`up_user`, `"home"`=`up_home`, anything else
    (including `"music"`, `"artist"`, `"download"`) = `up_music`.
  - `tinted(res,color,sizeDp)` a tinted drawable of a fixed dp size.
  - `card(art,title,sub,round,action)` a cover card: a square frame (`round(MUTED_BG, 8)`, or a circle when
    `round`), then the title (13sp semibold `TEXT`, one line, ellipsis, 7dp above) and the sub line (11sp `MUTED`,
    one line, ellipsis, 2dp above); both centred when `round`; 10dp bottom padding; ripple; content description
    = title; click runs `action`.
  - `strip()` adds a horizontally scrolling row (no scrollbar) to `rows` and returns its inner LinearLayout;
    `cardParams(w)` = width `w`, wrap height, 12dp right margin.
  - `columns(upright, cardWidthDp)`: portrait returns `upright`; landscape returns
    `max(upright, floor((screenWidthDp - (sideOpen?190:0) - (queueOpen?250:0) - 32) / cardWidthDp))`.
  - `grid(count, make, columns)` a lazily built grid (rows of `columns` equal-weight cells, 12dp gaps, 4dp
    top/bottom padding per row; first `columns*6*2` cells built at once, more as the scroll nears the end through
    the `more` runnable). `grid(List<View> cards, columns, heightPx)` an eager grid, same geometry, row height
    `heightPx` (0 = wrap).
  - `empty(messageRes)` a centred block: 44dp `up_music` icon tinted `MUTED`, then the message (14sp `MUTED`,
    centred, 18dp above and below); block padding 22/40/22/35dp.
  - `pageNote(messageRes)` a 13sp `MUTED` paragraph, padding 2/18/2/18dp, line spacing x1.2.
  - `sourceLabel(id)`: `spotify`=`R.string.spotify`, `youtube`=`R.string.youtube`, `local`=`R.string.local`,
    `applemusic`=`R.string.applemusic`, `deezer`=`R.string.deezer`, `tidal`=`R.string.tidal`,
    `jellyfin`=`R.string.jellyfin`, `plex`=`R.string.plex`, `subsonic`=`R.string.subsonic`, `radio`=`R.string.radio`,
    anything else (including `all`) = `R.string.all_sources`.
  - `toast(res)` = `Toast.makeText(this,res,Toast.LENGTH_LONG).show()`.
  - `clock(ms)` = `m:ss` (`%d:%02d`, Locale.ROOT, negative clamped to 0).
  - `themed()` a ContextThemeWrapper: `Theme_DeviceDefault_Light` when `lightTheme`, else `Theme_DeviceDefault`
    (used for PopupMenus).
  - `open(next)` the page switch (increments `request`, sets `page`, clears `searchNotice`, saves `last_page`,
    redraws, scrolls to top); `goBack()`; `openDetail(kind,title,metaPrefix,cover,address,tracks)` opens the
    detail page; `play(int index)` plays `visible[index]` (on the search page it calls `radio(track, visible)`
    instead; toasts `R.string.login` when the song's source is not signed in; otherwise asks for the
    notification permission and calls `PlaybackService.play(this,new ArrayList<>(visible),index)`);
    `radio(track, fallback)` (toasts `R.string.login` when not signed in; otherwise asks for the notification
    permission and calls `PlaybackService.radio(this,track,rest)` where `rest` = the fallback songs other than the
    seed whose source is signed in); `trackMenu(track)` the song's long-press menu; `loadPlaylist(json)` opens a
    playlist/album detail page; `pinFor`, `pinMenu`, `artistMenu`, `openArtist`, `openCatalogArtist`,
    `askSubscribed`, `askDeezerFollowed`, `playlistObjects`, `playlistCard`, `albumStrip`, `exploreShelves`,
    `navigation`, `showQueue`, `accountMenu`, `providers`, `deviceMenu`, `openNowPlaying`, `control`,
    `toggleFavoriteNow`, `requestNotificationPermission`, `updatePlayer`, `showVideo`, `releaseVideo`,
    `createPlayer`, `drawSide`, `syncYouTube`, `syncSpotify`, `syncServer`, `scan`, `downloadAll`,
    `applyPalette`, `handleIntent`, `restoreYouTube`, `checkUpdate`, `systemBars`, `offerDesktop`.

---------------------------------------------------------------------------------------------------------------

## 1. SCREENS, PANELS, DIALOGS AND MENUS

### 1.1 The window skeleton (`buildLayout`, line 123)

Purpose: builds the whole activity window for the current orientation. Called from `onCreate` and from
`rebuild()` (outside this stretch; run on orientation change and on theme change). The activity's content view
is the FrameLayout `frame`; `buildLayout` removes the old `root` from it and inserts a new `root` at child index
0, match-parent, so anything laid over it (the landscape full-screen player, another reader's part) stays on
top. Source comment on `frame`: the window holds the library layout with the full-screen player laid over it
sideways; the layout stays attached underneath, so the YouTube page in it keeps playing.

Steps, in this order:

1. `landscape = (getResources().getConfiguration().orientation == ORIENTATION_LANDSCAPE)`.
2. The text typed in the search box is saved (`typed`), to be put back into the new box at the end (step 12).
3. `releaseVideo()`; then `videoTitle=null; sideDrawn=""; sideQueueDrawn=""; sideMenu=null; sideQueue=null;
   queuePanel=null; barQueue=null`.
4. `root` = vertical LinearLayout, background `BG`.
5. Window insets listener on `root`: on API 30+ the root's padding is set to the insets of
   `systemBars | displayCutout | ime` (left, top, right, bottom), so the keyboard pushes the content up; below
   API 30 the padding is the system-window insets. The listener returns the insets unchanged (not consumed).
6. Title bar (`header`): horizontal, centre-vertical, 6dp left/right padding; height 52dp portrait, 44dp
   landscape. Children left to right:
   1. Sidebar button: `icon("sidebar", R.string.open_sidebar)` (`up_sidebar`). Portrait: `navigation()` (opens
      the navigation drawer dialog). Landscape: `toggleSide()` (folds/unfolds the sidebar, 1.2).
   2. Back button, kept in the field `back`: `icon("back", R.string.back)` (`up_back`) -> `goBack()`. Visible only
      while `page` is `"detail"`, `"accounts"` or `"scrobbling"`; `GONE` otherwise (set by `drawTabs`).
   3. An empty stretch view, weight 1.
   4. NOT ON SCREEN: the source chip `providerLabel` is created here (13sp `MUTED` text, 10dp side padding,
      background `round(CARD,14)`, clickable/focusable, click -> `providers(view)`), and `drawTabs` keeps its text
      at `getString(sourceLabel(source)) + "  ▾"`, but it is never added to the header or to any other parent.
      The LayoutParams `chip` (wrap x 30dp, right margin 4dp) made for it are never used. The chip is therefore
      invisible and unreachable; the source is chosen from the account menu instead (another reader's part).
   5. Landscape only: `icon("search", R.string.search)` (`up_search`) -> `openSearch()`.
   6. Account button, kept in the field `userIcon`: `icon("user", R.string.accounts)` (`up_user`); its click
      listener is replaced so that a press calls `accountMenu(view)` with the button as the anchor. Its
      `picture` is set to `avatar()`: when the user has chosen a picture (file `avatar.jpg` in `getFilesDir()`),
      that picture is drawn as a circle in place of the icon.
   7. Queue button: `icon("queue", R.string.queue)` (`up_queue`). Portrait: `showQueue()` (the queue sheet).
      Landscape: `toggleQueue()` (folds/unfolds the queue panel, 1.2).
7. A `rule(BORDER)` under the title bar.
8. Status line `subtitle`: 12sp `MUTED`, padding 18/8/18/8dp, background `CARD`, initially `GONE`. Shown
   whenever `notice(value)` is given a non-empty value and hidden when given null/empty (see 1.4).
9. `videoPanel`: vertical, initially `GONE`, padding 16/8/16/8dp. It is the host of the YouTube player picture
   (`showVideo`, another reader's part).
10. The page: `scroll` (ScrollView, `fillViewport=true`, `clipToPadding=false`) holding `rows` (vertical,
    padding 16/4/16/24dp), wrapped in `refresh` (a `PullRefresh`, i.e. a SwipeRefreshLayout whose spinner colour
    is `PRIMARY` on a `CARD` circle; pulling down calls `refreshPage()`, 1.5). The page is the only thing that
    scrolls vertically.
    Scroll listener on `scroll`, on every scroll change: (a) if the field `more` is non-null and the content's
    remaining height below the viewport (`content.getHeight() - scrollY - scroll.getHeight()`) is less than two
    viewport heights, run `more` (it builds the next rows of a lazily built grid); (b) if `tableWindow` is
    non-null, run it (it re-windows the song table, 1.11).
11. Orientation-specific assembly:

    Portrait, top to bottom in `root`:
    title bar, rule, `subtitle`, `videoPanel`, `refresh` (weight 1, takes the remaining height), then
    `createSearchBox()` (only builds the box; it is attached by `drawRows` on the search page) and
    `createPlayer()` (another reader's part: a rule and the docked portrait player panel at the bottom).

    Landscape, top to bottom in `root`:
    title bar, rule, then `body` (horizontal, weight 1) holding three columns:
    - Sidebar: `sideScroll` (ScrollView, `fillViewport`, background `SIDEBAR`, no scrollbar), fixed width
      `SIDE_WIDTH` = 190dp, holding `sideMenu` (vertical, padding 8/8/8/12dp; filled by `drawSide()`, another
      reader's part). Visible when `sideOpen()`, else `GONE`.
    - Page column `pageColumn` (vertical, weight 1): `subtitle`, then `refresh` (weight 1).
    - Queue column `queueBox` (horizontal), fixed width `QUEUE_WIDTH` = 250dp: a vertical edge line
      `max(1px,0.7dp)` wide in `BORDER`, then `queuePanel` (vertical, background `BG`, weight 1). `queuePanel`
      holds: a heading `R.string.queue` (15sp semibold `TEXT`, padding 16/12/16/4dp); then `sideQueueScroll`
      (ScrollView, no scrollbar, weight 1) holding `sideQueue` (vertical, padding 4/0/4/16dp; filled by
      `updatePlayer` -> `drawQueue`, another reader's part). `queueBox` is visible when `queueOpen()`, else `GONE`.
    - In landscape `videoPanel`'s padding is changed to 12/0/12/4dp, and `placeVideo()` (1.2) puts it at child
      index 1 of `queuePanel` (between the "Queue" heading and the list) when the queue panel is open, or at
      child index 1 of `pageColumn` (between `subtitle` and the page) when it is folded away.
    - Then `createSearchBox()` and `createBar()` (1.3), which adds a rule and the 70dp player bar under `body`.
12. `search.setText(typed)`.

Not done by `buildLayout`: drawing the page. Its callers do that (`onCreate` via `selectSource(source)`;
`rebuild()` via `drawTabs(); drawActions(); showRows(); updatePlayer()` and restoring the scroll offset).

### 1.2 Landscape panel toggles (`sideOpen`, `queueOpen`, `toggleSide`, `toggleQueue`, `placeVideo`)

- `sideOpen()` reads SharedPreferences `"view"`, boolean `"side_open"`, default `true`.
  `queueOpen()` reads `"view"`, boolean `"queue_open"`, default `true`.
- `toggleSide()` (title bar sidebar button in landscape): writes the inverse of `side_open` (`apply()`), sets
  `sideScroll` to `VISIBLE`/`GONE` accordingly (when it exists), then `showRows()` so grids recompute their
  column counts for the new page width.
- `toggleQueue()` (title bar queue button in landscape, and the queue button `barQueue` in the landscape player
  bar): writes the inverse of `queue_open` (`apply()`); when `queuePanel` exists: sets its parent (`queueBox`)
  `VISIBLE`/`GONE`, calls `placeVideo()`, `showRows()`, `updatePlayer()` (which also redraws `barQueue`'s active
  state: `barQueue.active == queueOpen()`).
- `placeVideo()`: no-op when `queuePanel == null` (portrait). Target = `queuePanel` if `queueOpen()` else
  `pageColumn`. If `videoPanel` is already a child of the target, nothing happens. Otherwise it is removed from
  its current parent and added to the target at index 1. If `videoPanel` already has children (a video is
  showing), `releaseVideo(); showVideo();` are called so the player view is re-attached at the size that fits
  the new host.

### 1.3 Landscape player bar (`createBar`, line 197; `seekBar`, line 231)

Purpose: the desktop-style player bar docked at the bottom in landscape. (Portrait uses `createPlayer`, another
reader's part; both assign the same fields `playerPanel, nowCover, nowTitle, nowArtist, nowHeart, shuffle,
toggle, repeat, timeLeft, progress, timeRight, barDevice`, and `updatePlayer()` fills them.)

Layout: a `rule(BORDER)`, then `playerPanel`: horizontal, centre-vertical, padding 12/6/4/6dp, background `BG`,
height 70dp, three zones:

1. Left zone `info` (weight 1), horizontal, centre-vertical:
   - `nowCover` = `artwork(null)`, 48x48dp. Click -> `openNowPlaying()`.
   - `names` (vertical, padding 10/0/4/0dp, weight 1). Click -> `openNowPlaying()`.
     - `nowTitle`: initial text `R.string.nothing_playing`, 14sp `TEXT`, single line, ellipsis at end.
     - `nowArtist`: initial text empty, 12sp `MUTED`, 3dp top padding, single line, ellipsis at end.
   - `nowHeart` = `icon("heart", R.string.favorite)` 38x38dp -> `toggleFavoriteNow()`. (`updatePlayer` switches
     it to kind `heart_filled` / description `R.string.unfavorite` when the song is a favourite.)
2. Middle zone `middle`, fixed width 330dp, vertical, centred:
   - `controls` row, centred:
     - `shuffle` = `icon("shuffle", R.string.shuffle)` 40x32dp -> `control("shuffle")`.
     - `icon("previous", R.string.previous)` 40x32dp -> `control("previous")`.
     - `toggle` = `icon("play", R.string.play)`, `filled=true`, 34x34dp with 6dp left and right margins ->
       `requestNotificationPermission()` then `control("toggle")`.
     - `icon("next", R.string.next)` 40x32dp -> `control("next")`.
     - `repeat` = `icon("repeat", R.string.repeat)` 40x32dp -> `control("repeat")`.
   - `seekRow`, centre-vertical, full width:
     - `timeLeft`: "0:00", 11sp `MUTED`, right-aligned, 36dp wide.
     - `progress` = `seekBar(timeLeft)`, weight 1, 22dp high.
     - `timeRight`: "0:00", 11sp `MUTED`, 36dp wide.
3. Right zone `tools` (weight 1), horizontal, centre-vertical, right-aligned, each button 38x38dp:
   - `barDevice` = `icon("monitor", R.string.playback_device)` -> `deviceMenu(barDevice)`. Visible only when
     `DesktopLink.paired(this)`; `GONE` otherwise.
   - `icon("lyrics", R.string.lyrics)` -> writes `"view"`/`"wide_mode"` = `"lyrics"` (`apply()`), then
     `openNowPlaying()` (so the full-screen player opens on its lyrics view).
   - `barQueue` = `icon("queue", R.string.queue)` -> `toggleQueue()`.
   - `icon("maximize", R.string.full_screen)` -> `openNowPlaying()`.

`seekBar(elapsed)` builds the seek bar used by this bar: `max=1000`; progress tint `PROGRESS`; track
(background) tint `MUTED`; thumb tint `PRIMARY`; content description `R.string.seek`. Behaviour:
- touch down: `seeking=true` (while true, `updatePlayer` does not move the bar or overwrite the times);
- while the user drags: `elapsed.setText(clock(nowDuration() * progress / 1000))` (only for user-made changes);
- touch up: `seekNow(nowDuration() * bar.getProgress() / 1000)`, then `seeking=false`.

### 1.4 Title-bar state and the status line (`drawTabs`, `drawActions`, `notice`, `selectSource`, `signedIn`, `filtered`)

- `drawTabs()`: sets the (unattached) `providerLabel` text to `getString(sourceLabel(source)) + "  ▾"` and
  shows the back button only on pages `detail`, `accounts`, `scrobbling`.
- `notice(CharSequence value)`: sets `subtitle`'s text; `GONE` when null or empty, `VISIBLE` otherwise.
- `drawActions()`: `notice(searchNotice)`. Source comment: the status line under the title bar shows sync
  progress and search notices and is hidden when idle.
- `selectSource(next)`: `source=next; drawTabs(); showRows(); updatePlayer();`. Called from `onCreate` and from
  the source/account menus (other readers). `source` is not persisted; every start begins at `"all"`.
- `signedIn(id)`: `"spotify"` -> `account.ready`; `"youtube"` -> `youtube.ready`; any `MediaServer` kind
  (`applemusic, tidal, deezer, jellyfin, plex, subsonic`) -> `MediaServer.ready(this,id)`; everything else
  (`local`, `radio`, `all`, ...) -> `true`. Source comment: a service has anything to show only while it is
  signed in.
- `filtered(tracks)`: keeps the songs `t` for which `(source.equals("all") || source.equals(t.source)) &&
  signedIn(t.source)`, in order. Every library page goes through it, so a signed-out service's songs disappear
  from all lists.

### 1.5 Pull to refresh (`refreshPage`, line 315; `syncShown`, line 340)

The user pulls the page down (the `PullRefresh` spinner appears). `PullRefresh` (its own class) refuses a pull
whose first movement beyond the touch slop is more sideways than downward, so horizontal card rows and the deck
swipe do not trigger a refresh. `drawRows` disables the gesture entirely on pages `settings`, `accounts` and
`scrobbling` (source comment: they have nothing to read again, and their sliders are dragged up and down).

`refreshPage()` logs `"page <page> pulled down, read again"` (tag `Sonora`) and then, by `page`:

| page | what is read again |
|---|---|
| `home` | `homeAgain` gets `"youtube","spotify","applemusic","deezer"`; `homeFailed` and `homeFailedAt` are cleared; `showRows()`. Drawing the page calls `homeFeed` for the services the page shows (YouTube and Spotify on the mixed page, or the one selected service), and each call consumes that service's `homeAgain` entry and refetches once; entries of services not shown stay in `homeAgain` until their page is next drawn. |
| `songs`, `albums`, `artists`, `playlists`, `favorites`, `history` | on `artists` first `subscribedAsked=false; deezerFollowedAsked=false`; then `syncShown()`; then `showRows()`. |
| `detail` | only if `shownList != null` (a playlist is shown): `detailReplace=true; loadPlaylist(shownList)`. Otherwise nothing is reloaded. |
| `search` | if `results` is empty: `showRows()`; else `search()` (runs the query in the box again). |
| `radio` | `radioAsked=false; showRows()`. |
| anything else | `showRows()`. |

Spinner lifetime: a watcher runs on `main` every 250ms. It stops (without touching the spinner) if `!alive` or
`refresh == null`. `busy = youtubeBusy || spotifyBusy || !serverBusy.isEmpty() || !homeLoading.isEmpty() ||
subscribing`. While `elapsed < 700ms`, or while `busy && elapsed < 20000ms`, it re-posts itself in 250ms;
otherwise it calls `refresh.setRefreshing(false)` and logs `"read again in <ms>ms"` (plus `", still reading"`
when it gave up at 20s). So the spinner turns for at least 700ms and at most about 20s.

`syncShown()` (source comment: reads again the library of each service whose music is shown; the phone's own
songs are looked for again only when they alone are shown): with `all = source.equals("all")`:
`syncYouTube()` if `all` or source is `youtube`; `syncSpotify()` if `all` or source is `spotify`; `syncServer(kind)`
for each `MediaServer.KINDS` entry (`applemusic, tidal, deezer, jellyfin, plex, subsonic`) if `all` or source is
that kind; and `scan()` only if `source.equals("local")` AND the audio-read permission is already granted
(`READ_MEDIA_AUDIO` on API 33+, `READ_EXTERNAL_STORAGE` below). It never asks for the permission itself.

### 1.6 Search box and search (`createSearchBox`, line 253; `openSearch`, line 194; `search`, line 272; `join`; `spotifyId`)

How the user gets there: portrait - the navigation drawer's Search entry (another reader) calls `openSearch()`;
landscape - the title bar's search icon calls `openSearch()`, as does the sidebar's entry. `openSearch()` =
`open("search")`, then `search.requestFocus()` and show the soft keyboard (`SHOW_IMPLICIT`). A Spotify track
link opened from outside also lands here (`handleIntent`, another reader).

The search box (`searchBox`): horizontal, centre-vertical, padding 0/12/0/6dp. It is not part of the fixed
skeleton: `drawRows` adds it to the page as the second element of the search page (under the page title) and
detaches it on every redraw.

- `search` (EditText): single line; 14sp; text `TEXT`; hint `R.string.search_prompt` in `MUTED`; Inter regular;
  14dp left/right padding; background `round(BG,8)` with a 1dp `BORDER` stroke; input type `TYPE_CLASS_TEXT`;
  IME action `IME_ACTION_SEARCH`; content description `R.string.search_hint`; height 44dp, weight 1.
  - Keyboard Search action -> `search()` (consumed).
  - Emptied box (text length becomes 0) while `page` is `"search"` and `results` is not empty: `request++`
    (drops answers still on their way), `results` = new empty list, `searchNotice=""`, `drawActions()`,
    `showRows()`; and if the box had focus before, focus is requested again and the keyboard shown again
    (`SHOW_IMPLICIT`), because redrawing the page detaches and re-attaches the box. Source comment: an emptied
    box goes back to what the page shows before a search: the sources, and YouTube Music's moods and genres.
- A "Search" button to its right: `pill(R.string.search, false)`, wrap width x 44dp, 8dp left margin ->
  `search()`.

The search page itself is drawn by `drawRows` (1.7): page title `R.string.search`, the box, then either the
pre-search content (`browse()` 1.14 followed by `exploreShelves()`, another reader's part) when `results` is
empty, or `table(filtered(results))`.

`search()`:
1. `query` = box text trimmed; empty -> nothing happens.
2. `page="search"; drawTabs();` hide the soft keyboard; `search.clearFocus()`.
3. `token = ++request; results = new ArrayList; searchNotice = ""`.
4. Providers searched, in this order: `"local"` always; `"spotify"` if `account.ready`; `"youtube"` if
   `youtube.ready`; then each `MediaServer.KINDS` entry that is a `WebAccount` kind and ready, i.e.
   `"applemusic"` then `"deezer"`. Source comments: only the services that are signed in are searched, the
   phone's own songs always are; Deezer and Apple Music are searched in their catalogs.
5. Starting notice (`searchNotice`): neither Spotify nor YouTube signed in -> `R.string.search_signed_out`;
   only Spotify missing -> `R.string.search_spotify_skipped`; only YouTube missing ->
   `R.string.search_youtube_skipped`; both signed in -> empty.
6. `drawActions(); showRows();` then `notice(join(searchNotice, getString(R.string.searching)))` (the status line
   shows the notice, a newline, and "Searching...").
7. One io task per provider:
   - `local`: case-insensitive (`Locale.ROOT` lower-casing) substring match of the query in
     `title + " " + artist + " " + album`, over `library.all()`, restricted to songs whose source is `local` or a
     `MediaServer` kind that is not a `WebAccount` kind (i.e. `tidal`, `jellyfin`, `plex`, `subsonic`).
   - `applemusic` when `WebMusic.link(query) != null` (the query is an Apple Music link):
     `WebMusic.linked(this, WebMusic.link(query))`.
   - `applemusic` / `deezer` otherwise: `WebMusic.search(this, provider, query)`.
   - `youtube`: `YouTubeSearch.search(query)` when `YouTubeSearch.videoId(query) != null` (the query is an
     11-character video id or a YouTube link), else `youtube.search(query)`.
   - `spotify`: `spotifyId(query)`; when it is a track link/URI the single result is
     `new Track(id, getString(R.string.spotify), "", "", "spotify", 0)` (title is the word "Spotify", no artist,
     no album, duration 0); otherwise `SpotifyWeb.search(this, query)`.
   - Any exception marks that provider as failed (results for it are empty).
   - Answer, posted to main: dropped if `!alive || token != request`. Otherwise `results.addAll(batch)` (so
     results appear provider by provider in the order the answers arrive); on failure `searchNotice =
     join(searchNotice, getString(R.string.search_source_failed, getString(sourceLabel(provider))))`; the
     outstanding count is decremented; `showRows()`; `notice(...)` = `join(searchNotice, "Searching...")` while
     providers are outstanding, plain `searchNotice` at the end.
8. End states: no matches -> the page shows the Browse tiles and explore shelves again (because `results` is
   empty) with whatever notice remains; there is no dedicated "no results" text on the search page. Errors are
   only the status-line notices above.

`join(a,b)`: `b` if `a` is empty, `a` if `b` is empty, otherwise `a + "\n" + b`.

`spotifyId(value)`: returns `value` when it matches `spotify:track:[A-Za-z0-9]{22}`; else parses it as a Uri and,
when the host is exactly `open.spotify.com`, looks for a path segment `track` followed by a 22-character
`[A-Za-z0-9]` id and returns `"spotify:track:" + id` (segments before it, such as a locale prefix, are allowed);
otherwise null (exceptions swallowed).

Playing a search result: a tap on a row calls `play(index)`, which on the search page calls
`radio(track, visible)`: the song plays alone followed by its station, with the other visible results as the
fallback.

### 1.7 The page dispatcher (`showRows`, line 365; `drawRows`, line 370; `pageTitle`; `sectionTitle`)

`showRows()` calls `drawRows()` and logs `"page <page> drawn in <ms>ms"` at debug level when it took 50ms or
more. Source comment: a page is drawn whole each time.

`drawRows()` - every page redraw:
1. Return if `rows == null`.
2. `rows.removeAllViews(); visible.clear(); songRows.clear(); more=null; tableWindow=null; exploreHolder=null;`
   `drawnSpotify=account.ready; drawnYouTube=youtube.ready;` `drawSide()` (refreshes the landscape sidebar).
3. Detach `searchBox` from whatever parent it has.
4. `refresh.setEnabled(...)`: false on `settings`, `accounts`, `scrobbling`; true elsewhere.
5. Dispatch on `page`:

| `page` | drawn as |
|---|---|
| `home` | `homePage()` (1.12) |
| `search`, `explore` | `page="search"`; `pageTitle(R.string.search)`; `searchBox`; then `browse()` + `exploreShelves()` if `results.isEmpty()`, else `table(filtered(results))` |
| `history` | `pageTitle(R.string.history)`; `t = filtered(library.history("all"))`; `empty(R.string.no_results)` if empty, else `table(t)` |
| `songs` | `t = sortSongs(filtered(library.all()))`; `collectionHeader(null, "", getString(R.string.library), getString(R.string.songs), meta(t,""), t, "music", t.isEmpty()? null : sortButton())`; `empty(R.string.library_empty)` if empty, else `table(t)` |
| `favorites` | `t = sortSongs(filtered(library.favorites("all")), "favorite_sort")`; `collectionHeader(null, "", getString(R.string.library), getString(R.string.favorites), meta(t,""), t, "heart", t.isEmpty()? null : sortButton("favorite_sort"))`; `empty(R.string.favorites_empty)` if empty, else `table(t)` |
| `albums` | `albumsPage()` (1.15) |
| `artists` | `artistsPage()` (1.16) |
| `subscriptions` | `page="artists"`; `artistsPage()` |
| `playlists` | `playlistsPage()` (other reader) |
| `settings` | `settingsPage()` (other reader) |
| `radio` | `radioPage()` (other reader) |
| `downloads` | `downloadsPage()` (other reader) |
| `genre` | `genrePage()` (other reader) |
| `accounts` | `accountsPage()` (other reader) |
| `scrobbling` | `scrobblingPage()` (other reader) |
| `detail` | `t = sortSongs(filtered(results), "detail_sort")`; `collectionHeader(detailCover, detailArtwork, detailKind, detailTitle, <meta line>, t, "music", t.size()<2 ? null : sortButton("detail_sort"))` where the meta line is `detailMeta` alone when `results.isEmpty() && !detailMeta.isEmpty()` (nothing loaded yet) and `meta(t, detailMeta)` otherwise; then `albumStrip()` if `detailAlbums.length() > 0`; then `table(t)` if `t` is not empty. No empty-state text: an empty detail page is just its header (loading/errors appear in the status line, set by the loaders). |
| anything else | `page="home"`; `homePage()` |

Source comment on `detail`: an opened album or playlist has no date a song joined it, so it is not sorted by
one; asking the library for those dates would also date its songs by when the list was looked at.

`pageTitle(titleRes)`: a 26sp semibold `TEXT` heading, padding 2/14/0/6dp, added to `rows`.

`sectionTitle(title, more)`: a row (centre-vertical, padding 2/22/0/10dp) with the title (19sp semibold `TEXT`,
weight 1) and, when `more != null`, a 36x36dp `icon("forward", R.string.browse_sources)` (`up_forward`) that
runs `more`.

### 1.8 Sort order (`SORTS`, `SORT_LABELS`, `songSort`, `sortSongs`, `sortKey`, `LEADING`, `sortButton`)

Three lists keep their own order, each under its own key in SharedPreferences `"view"`: the Songs page
(`"song_sort"`), the Favorites page (`"favorite_sort"`), and any opened album/playlist/artist detail page
(`"detail_sort"`, one shared value for all detail pages).

Values and labels (same index):

| value | label |
|---|---|
| `default` | `R.string.sort_default` |
| `added_new` | `R.string.sort_added_new` |
| `added_old` | `R.string.sort_added_old` |
| `title` | `R.string.sort_title` |
| `title_desc` | `R.string.sort_title_desc` |
| `artist` | `R.string.sort_artist` |
| `album` | `R.string.sort_album` |
| `duration` | `R.string.sort_duration` |

`songSort(list)` (and `songSort()` = `songSort("song_sort")`): the stored string (default `"default"`); if it is
not one of `SORTS`, or if `list` is `"detail_sort"` and the value starts with `"added"`, the result is
`"default"`.

`sortSongs(tracks, list)` (and `sortSongs(tracks)` = `sortSongs(tracks, "song_sort")`):
- `default`: the list is returned as given (the library's own order, source by source).
- Otherwise a sorted copy is returned:
  - `title` (and the fallback): by title ascending.
  - `title_desc`: by title descending.
  - `artist`: by artist, then title.
  - `album`: songs with a blank album (after trim) go last; then by album, then title.
  - `duration`: by `duration` ascending, then title.
  - `added_new`: by added time, newest first; `added_old`: oldest first. Times come from
    `library.addedTimes(tracks)` (called on the calling thread, i.e. main; it returns `key -> millis` and, as a
    side effect inside `Library`, records first-seen times in SharedPreferences `"first_seen"`); a missing time
    counts as 0.
- Text comparison uses `java.text.Collator.getInstance(Locale.TRADITIONAL_CHINESE)` at strength `SECONDARY`
  (differences of letter case are ignored, accents are not), whatever the app language is, on `sortKey(name)`.
  `sortKey` trims the name and strips, from its start, every run of punctuation, symbols, combining marks,
  separators, whitespace and format characters (regex `^[\p{P}\p{S}\p{M}\p{Z}\s\p{Cf}]+`). Source comment:
  brackets, marks and emoji in front of a name do not decide where it sorts.
- Collation keys are computed once per distinct name per sort (source comment: comparing thousands of songs
  asked for it at every comparison, which held the window up for seconds).
- A one-entry memo (`sortedBy`, `sortedOf`, `sortedAs`): if the sort value equals `sortedBy` and
  `tracks.equals(sortedOf)`, a copy of `sortedAs` is returned without sorting. Source comment: the home page is
  drawn again each time something on it arrives, with the same songs in the same order asked for; the songs are
  the library's own objects, so comparing the lists is a walk over references. (The memo is keyed on the sort
  value and the input list only, not on `list`.)

`sortButton(list)` (and `sortButton()` = `sortButton("song_sort")`): the control shown at the right end of the
collection header's button row. Text `getString(R.string.sort_by, getString(<current label>)) + "  ▾"`, 13sp
`TEXT`, centred, 14dp side padding, background `round(BG,19)` with a 1dp `BORDER` stroke. Tap -> a `PopupMenu`
(context `themed()`, anchored to the button) listing every `SORTS` entry in order with its label, each
checkable, the current one checked; for `"detail_sort"` the two `added_*` entries are left out. Choosing one
writes `"view"`/`<list>` = that value (`apply()`), then `showRows()` and `scroll.scrollTo(0,0)`.
The button is not shown when the list is empty (songs, favorites) or has fewer than 2 songs (detail).

### 1.9 Collection header (`collectionHeader` x2, line 461/462; `meta`; `playAll`)

Used by the Songs, Favorites, Detail and Downloads pages. Source comment: the desktop's collection header:
cover, kind, title, counts, then Play and Shuffle. The 7-argument overload calls the 8-argument one with
`extra = null`.

Arguments: `cover` (a Track whose artwork to show, or null), `address` (an artwork URL, or ""), `kind` (small
caption above the title, or ""), `title`, `metaLine`, `tracks` (what Play/Shuffle/Download act on), `glyph`
(placeholder kind when there is neither cover nor address), `extra` (an optional view for the end of the button
row: the sort button, or the Downloads page's clear button).

Layout:
1. `head`: horizontal, children bottom-aligned, padding 0/16/0/14dp.
   - Cover, 112x112dp portrait / 96x96dp landscape: `artwork(cover)` if `cover != null`; else, if `address` is
     not empty, `placeholder("music")` then `Artwork.url(this, art, address, io)`; else `placeholder(glyph)`.
   - `info` (vertical, 16dp left padding, weight 1): the `kind` line (11sp `MUTED`) only when not empty; the title
     (24sp semibold `TEXT`, at most 2 lines, ellipsis, padding 0/2/0/4dp); the meta line (12sp `MUTED`).
2. `buttons`: horizontal, centre-vertical; 10dp top padding in landscape, 10dp bottom padding in portrait.
   - Play: `pill(R.string.play, true)` with a leading 16dp `R.drawable.up_play` tinted `ON_PRIMARY` (6dp gap),
     height 38dp -> `playAll(tracks, false)`.
   - Shuffle: `icon("shuffle", R.string.shuffle)` 38x38dp, 10dp left margin, background `round(BG,19)` with a 1dp
     `BORDER` stroke -> `playAll(tracks, true)`.
   - Both are disabled and drawn at alpha 0.4 when `tracks` is empty; enabled at alpha 1 otherwise.
   - Download all: shown only when `page` is not `"downloads"` and at least one song satisfies
     `Offline.can(this, t)`: `icon("download", R.string.download_all)` 38x38dp, 10dp left margin, same ring
     background -> `downloadAll(tracks)` (other reader; it toasts or asks for confirmation). Source comment:
     where some song here can be kept on the phone, one button asks for them all.
   - `extra`, when given: if it is a TextView it is made single-line with an end ellipsis; it sits in a
     FrameLayout (10dp left padding) that takes the rest of the row (weight 1), aligned to the row's end,
     centre-vertical, wrap width x 38dp. Source comment: a long label (the sort order's) is cut short with an
     ellipsis there instead of running off the screen.
3. Placement of `buttons`: portrait - a separate row under `head` (added to `rows`); landscape - inside `info`,
   under the meta line, beside the cover.

`meta(tracks, prefix)`: total = sum of `max(0, duration)` in ms; `minutes = total / 60000`; length text =
`getString(R.string.hours_minutes, minutes/60, minutes%60)` when `minutes >= 60`, else
`getString(R.string.minutes_only, minutes)`; value = `getString(R.string.track_meta, tracks.size(), length)`;
result = value, or `prefix + " • " + value` when `prefix` is not empty.

`playAll(tracks, shuffled)`: nothing when `tracks` is empty. Otherwise `visible` is replaced by a copy of
`tracks`, `PlaybackService.shuffle = shuffled` (the service's static flag is set directly), and
`play(shuffled ? new Random().nextInt(size) : 0)` is called. (Through `play`, on the search page this becomes a
station from that song; a song of a signed-out source toasts `R.string.login`.)

### 1.10 Song table (`table` x2, line 500/502; `tableRow`; `markRow`; `markPlaying`; `markAi`)

Used by: search results, History, Songs, Favorites, Detail, Downloads, Radio.
`table(tracks)` = `table(tracks, tracks.size())`; `total` is the number shown in the count line when the list
stands for more songs than it holds.

Layout added to `rows`:
1. `visible.addAll(tracks)` - the table's songs become (part of) the play queue source; row index = index in
   `visible` only when the table is the first thing to add to `visible` on that page.
2. Count line: `getString(R.string.song_count, total)`, 11sp `MUTED`, padding 4/6/0/6dp.
3. `rule(ROW_BORDER)`.
4. If the list is empty, nothing more.
5. `markAi(tracks)` (below).
6. A virtualised sheet: a FrameLayout exactly `rowHeight x count` high in which rows are placed absolutely at
   `topMargin = index x rowHeight`.
   - `rowHeight` = max(56dp, the measured height of the first `min(3,count)` rows, each measured at the display's
     full width in pixels with unspecified height). Source comment: every row is one line of title over one line
     of artist, so the first few give the height of them all.
   - The window function (`tableWindow`): with `y` = scroll offset relative to the sheet's top and `screen` = the
     ScrollView's height (the display height if it is still 0): rows from `(y - screen)/rowHeight` to
     `(y + 2 x screen)/rowHeight` are created if missing; rows outside `(y - 2 x screen)/rowHeight ..
     (y + 3 x screen)/rowHeight` are removed (and dropped from `songRows`). It does nothing once the sheet is
     detached. Source comment: rows are made as the page reaches them and let go once it has left them well
     behind, so a list of any length costs what a screenful of it costs.
   - It runs: once immediately; on every scroll (via the scroll listener, 1.1); on each layout change of the
     sheet whose top or bottom moved (posted, and only if `tableWindow` is still this table's window); and once
     posted after creation (source comment: where the sheet stands is known only once the page is laid out).
   - Only the last table drawn on a page is re-windowed on scroll (`tableWindow` holds one runnable).

One row (`tableRow(tracks, i)`), horizontal, centre-vertical, padding 2/7/4/7dp, left to right:
1. Number `i+1`: 12sp, centred, 30dp wide; `TEXT` on the playing row, `MUTED` otherwise.
2. Cover: `artwork(track)`, 42x42dp.
3. Titles (vertical, padding 12/0/8/0dp, weight 1):
   - title: `track.title`, 14sp `TEXT`, single line, ellipsis; semibold on the playing row, regular otherwise;
   - second line, 12sp `MUTED`, single line, ellipsis, 3dp top padding: `mark + who + " · " +
     getString(sourceLabel(track.source))`, where
     - `who` = for a `radio` track, the host of `Uri.parse(track.id)` (`String.valueOf`, so the literal `"null"`
       when the id has no host); else `R.string.unknown_artist` when the artist is blank; else the artist;
     - `mark` = `"↓ "` (U+2193 and a space) when `Offline.has(this, track)`; else `"⋯ "` (U+22EF and a space) when
       `Offline.waiting(track)`; else empty; and, appended after it, `"AI · "` when the track's source is `deezer`
       and `aiSongs` contains its id.
4. Heart: an ImageView 38x38dp (scale CENTER, ripple background) showing a 16dp `R.drawable.up_heart_filled`
   tinted `TEXT` with description `R.string.unfavorite` when `library.favorite(track)`, else `R.drawable.up_heart`
   tinted `MUTED` with description `R.string.favorite`. Tap -> `library.toggleFavorite(track)`, redraw this heart
   only, `updatePlayer()`. (The row list is not redrawn, so on the Favorites page an un-favourited song stays
   visible until the next redraw.) Source comment: every row has its heart in the same place: a tap keeps the
   song or lets it go.
5. Length: `clock(track.duration)` when `duration > 0`, else empty; 12sp `MUTED`, right-aligned, single line,
   46dp wide.

Row behaviour: clickable and focusable; content description `track.title + "，" + track.artist` (a full-width
comma, U+FF0C); tap -> `play(index)` (index within the list given to this table); long-press ->
`trackMenu(track)`. Whether the row is "current" is decided at creation by comparing `track.key()` with
`PlaybackService.current.key()`.

`markRow(row, number, title, current)`: number colour `TEXT`/`MUTED`; title typeface semibold/regular; row
background `round(ROW_ACTIVE,6)` when current, the ripple otherwise.

`markPlaying(was, now)`: for each entry of `songRows` (`{key, row, number, title}`) whose key equals `was` or
`now`, `markRow(..., key.equals(now))`. Called by `updatePlayer` when the playing song's key changes (it keeps
the last key in `highlighted`). Source comment: a song that starts moves the mark from the row that had it to
the row that takes it; no other row is touched.

`markAi(tracks)` (source comment: Deezer's own mark for music made by AI: asked once for the Deezer songs of a
list, then shown on their rows):
- Collects the ids of the list's `deezer` songs not yet in `aiAsked` (adding them to `aiAsked` as it goes),
  stopping at 400 ids per call. None -> return.
- If Deezer is not ready (`!MediaServer.ready(this,"deezer")`) the ids are taken back out of `aiAsked` and
  nothing is asked.
- io: `WebMusic.deezerMadeByAi(this, ask)`. An empty answer ends silently. A non-empty answer, on main and only
  if `alive`: `aiSongs.addAll(marked)`, remember the scroll offset, `showRows()`, then post a scroll back to that
  offset. On exception: log `"deezer ai marks " + why(e)` and, on main, take the ids back out of `aiAsked` so
  they are asked again on a later draw.

### 1.11 A service's own home page (`providerHome`, `homeFeed`, `shelf`, `homeCard`, `shortcuts`, `forgetHome`, `homeFile`)

How the user gets there: the Home page while the source filter is exactly one of `youtube`, `spotify`,
`applemusic`, `deezer`.

Feed JSON as consumed here (produced by `SpotifyLibrary.home`, `WebMusic.home`, `YouTubeAccount.home`):
`{"quick_picks":[<track json>...], "sections":[{"title":String, "items":[ item... ]}...]}` where an item is
either `{"kind":"track","track":<track json>}` or a collection `{"kind":"album"|<other, treated as playlist>,
"title", "artwork", "owner", plus whatever `loadPlaylist` needs (`source`, `id`)}`. Track json is read with
`Track.from` (`id,title,artist,album,source` default `"local"`, `duration`, `artwork`, `added`).

`providerHome(provider)` returns false (and draws nothing, so the library's own home page is drawn instead)
when: provider is `spotify` and `!account.ready`; or provider is a `WebAccount` kind and
`!WebAccount.signedIn(this, provider)`; or `homeFeed(provider)` returned null while the provider is in
`homeFailed` and not in `homeLoading`. Otherwise it draws and returns true:
1. Quick picks card (source comment: every home page opens with the same Quick picks card: the service's own
   picks when it sends them, else the songs of the library that are shown): `picks` = the feed's `quick_picks`
   parsed with `Track.from` (unparseable entries skipped); if that is empty, `filtered(library.all())` shuffled
   with `new Random(System.currentTimeMillis()/3_600_000)` (same order for a clock hour). If `picks` is not
   empty: `quickPicks(picks.subList(0, min(30, size)), picks)` (1.13).
2. If the feed is still null (first load in progress): a `R.string.loading` line, 13sp `MUTED`, padding
   2/26/0/26dp; done.
3. Otherwise each entry of `sections` in order: `shelf(section, null)`.

`shelf(section, provider)` (`provider == null` = a single service's page; `"youtube"`/`"spotify"` = the mixed
"all" home page; also used by the genre page of another reader with `null`):
- Nothing when the section is null or has no items.
- Empty `title`: when `provider == null` -> `shortcuts(items)`; on the mixed page nothing. Source comment:
  Spotify opens its page with the things played lately, as a grid of small tiles with no heading.
- Heading: `provider == null` -> `sectionTitle(title, null)`. Otherwise a row (centre-vertical, padding
  2/22/0/10dp) with the service's mark, 17x17dp - `R.drawable.up_spotify` tinted `0xff1ed760` with description
  `R.string.spotify` for `spotify`, `R.drawable.up_youtubemusic` tinted `0xffff0033` with description
  `R.string.youtube` for anything else - followed by the title (19sp semibold `TEXT`, single line, ellipsis, 9dp
  left padding, weight 1).
- Cards: a horizontal `strip()`; one `homeCard(item, songs)` per non-null item, each 140dp wide with a 12dp right
  margin, where `songs` = all the section's `track` items parsed.

`homeCard(item, songs)`:
- `kind == "track"`: `card(artwork(track), track.title, track.artist, false, ...)`; tap -> `radio(track, songs)`
  (the song, then its station; the shelf's other songs are the fallback). Unparseable track -> no card.
- otherwise: `placeholder("queue")` art, replaced by `Artwork.url(this, art, item.artwork, io)` when `artwork` is
  not empty; title `item.title`; sub line = when `owner` is empty: `R.string.album_label` for `kind == "album"`,
  `R.string.playlist_label` otherwise; when `owner` is not empty: `getString(R.string.album_label) + " · " +
  owner` for an album, just `owner` otherwise. Tap -> `loadPlaylist(item)`.
- No long-press on home cards.

`shortcuts(items)` (source comment: Spotify's shortcuts: two tiles to a row, each a small picture beside a
name): a vertical grid with 14dp top padding; at most 8 tiles, 2 per row; rows have an 8dp bottom margin; the
second tile of a row has an 8dp left margin; with an odd count the last row gets an invisible equal-weight
filler. A tile is 52dp high, weight 1, background `round(CARD,6)` clipped to its outline, ripple foreground,
content description = its name: a 52x52dp picture (`artwork(track)` for a song; else `placeholder("queue")` +
`Artwork.url` when `artwork` is not empty) and the name (song title or `item.title`; 12sp semibold `TEXT`, at
most 2 lines, ellipsis, padding 9/0/8/0dp, weight 1). Tap: a song -> `radio(track, singletonList(track))`;
anything else -> `loadPlaylist(item)`. Items whose track cannot be parsed are skipped without using a slot. The
grid is added only if at least one tile was placed.

`homeFeed(provider)` - cache, disk copy and refresh; returns the feed to draw now (possibly stale) or null:
1. `spotify` while `!account.ready` -> null.
2. First call per provider per activity instance (`homeKept.add(provider)` succeeds) and nothing in `homeFeeds`
   yet: take the JSON `warmLibrary` pre-read into `homeWarm` (removing it), or else read the file
   `homeFile(provider)`; if it has a `feed` object with a `sections` array: `homeFeeds[provider] = feed`,
   `homeRead[provider] = at`, and `homeGuest.add(provider)` when `guest` is true. Any exception is ignored.
   Source comment: Sonora opens on the page as it was last read, kept on the phone, and reads it again behind
   when it is old.
3. `old` = `homeAgain.remove(provider)` (a pull-to-refresh asked for it) OR no read time OR the read time is more
   than 30 minutes ago (`30*60*1000`). Additionally, for non-Spotify providers: if a feed exists, the account
   now counts as signed (`signed` = provider is `spotify`, or a `WebAccount` kind, or `youtube.ready`) and the
   provider is in `homeGuest`, then `old = true`. Source comment: a page read before the YouTube account was
   back is a guest's page: it is read again as the account's.
4. `wait` = the provider failed less than 60 000ms ago (`homeFailedAt`).
5. If `(feed == null || old) && !wait` and the provider was not already loading (`homeLoading.add`): an io task
   - fetches: `SpotifyLibrary.home(this)` for `spotify`; `WebMusic.home(this, provider)` for `applemusic`/`deezer`;
     `youtube.home()` otherwise (YouTube answers as a guest when not signed in). An exception is logged as
     `"home <provider> <SyncDiagnostics.code(e)>"` and counts as no answer.
   - when the answer has a non-empty `sections` array, writes the file `homeFile(provider)` (UTF-8):
     `{"at": <System.currentTimeMillis()>, "guest": <!signed>, "feed": <answer>}`; write errors ignored. Source
     comment: written out here, behind, to tell whether the page changed: a page is hundreds of kilobytes.
   - logs the quick-pick count and each section's title and item count.
   - then on main: `homeLoading.remove(provider)`. `same` = the answer's JSON text equals the text of the feed
     currently shown (`homeText[provider]`, or the shown feed serialised when no text is kept). If the answer has
     a non-empty `sections` array: store it in `homeFeeds`, its text in `homeText`, now in `homeRead`; add to or
     remove from `homeGuest` according to `signed`; remove from `homeFailed` and `homeFailedAt`. Otherwise (no
     answer, or no sections): `homeFailed.add(provider)`, `homeFailedAt[provider] = now` (an older feed, if any,
     stays in `homeFeeds` and keeps being shown). Finally, if `alive && !same && page.equals("home") &&
     (source.equals(provider) || source.equals("all"))`: remember the scroll offset, `showRows()`, post a scroll
     back to it. Source comment: the same page read again changes nothing on screen, so it is not drawn again.
6. Returns `homeFeeds.get(provider)` as it was before any refresh started.

`forgetHome(provider)`: removes the provider from `homeFeeds`, `homeText`, `homeRead` and deletes
`homeFile(provider)`. Called on sign-out / account change by other readers' code (Spotify logout, YouTube
logout, media-server removal, Deezer changes, after the web-login result for `applemusic` and `deezer`). Source
comment: a signed-out account's home page is not kept, on the phone or in the window. It does not touch
`homeKept`, `homeGuest`, `homeFailed`, `homeFailedAt` or `homeWarm`.

`homeFile(provider)`: `new File(getCacheDir(), "home-" + provider + ".json")`.

### 1.12 Home page (`homePage`, line 701; `mixable`; `MIXED`)

How the user gets there: the default page; the drawer/sidebar Home entry; Back from other top-level pages; the
dispatcher's fallback for an unknown `page`.

1. If `source` is `youtube`, `spotify` or a `WebAccount` kind (`applemusic`, `deezer`) and
   `providerHome(source)` returns true, that is the whole page (1.11). Source comment: a service picked by
   itself shows that service's own home page, as the desktop does.
2. Otherwise the library's own home page. Inputs: `recent = filtered(library.history("all"))`,
   `all = filtered(library.all())`, `picks` = a copy of `all` shuffled with
   `new Random(System.currentTimeMillis()/3_600_000)`; `together = source.equals("all")`; `anyone` =
   `account.ready || youtube.ready ||` any `MediaServer.ready(this, kind)`; `tube = homeFeed("youtube")` only
   when `together && anyone` (else null); `spot = homeFeed("spotify")` only when `together` (else null). Source
   comment: with no account signed in there is nobody to recommend anything to: no picks and no guest's page,
   only what the user put in the library themselves.
3. Empty state: when `picks`, `recent` and `playlists` are all empty, `tube` and `spot` are null, and
   (`homeLoading` is empty or `!anyone`): `pageTitle(R.string.home)` then `empty(R.string.library_empty_detail)`;
   nothing else. (This is the only case in which the home page has a page title.)
4. Otherwise, top to bottom:
   1. Quick picks deck, only if `anyone` and `picks` is not empty:
      `quickPicks(picks.subList(0, min(30, size)), picks)`; a pick plays `radio(pick, picks)`.
   2. "Your playlists": `lists = playlistObjects()` (the loaded playlists of the shown source); when not empty:
      `sectionTitle(getString(R.string.your_playlists), () -> open("playlists"))` and a horizontal strip of the
      first 12 as `playlistCard(p, dp(140))`, 140dp wide.
   3. "Recently played": when `recent` is not empty: `sectionTitle(getString(R.string.history), () ->
      open("history"))` and a horizontal strip of the first 12 as `card(artwork(song), song.title, song.artist,
      false, ...)`, 140dp wide; tap -> `radio(song, all)`. Source comment: a recent song plays with its station
      after it, so playing from here does not go round the same few songs. No long-press on these cards.
   4. Only when `together`: `first = mixable(tube)`, `second = mixable(spot)`; for `i` in `0..5`:
      `shelf(first[i], "youtube")` then `shelf(second[i], "spotify")` (interleaved, each where it exists). If
      `anyone` and both are empty and `homeLoading` is not empty: a `R.string.loading` line (13sp `MUTED`, padding
      2/26/0/10dp).
   5. "Songs" deck, when `all` is not empty: `sorted = sortSongs(all)` (the Songs page's order);
      `deck(getString(R.string.songs), sorted, songsAt, t -> PlaybackService.play(this, sorted,
      sorted.indexOf(t)), () -> open("songs"))`; then `visible.addAll(sorted)`. A tap here calls
      `PlaybackService.play` directly: no sign-in check, no `R.string.login` toast and no notification-permission
      request, unlike `play(int)`. Source comment: the library's songs, in the songs page's order, five to a
      page that a swipe turns; a pick plays on through the whole library from there.

`MIXED` = 6: how many shelves of each service the mixed page shows.

`mixable(feed)`: the first up to 6 non-null sections of the feed whose title is not empty and is none of:
`"From your library"`, `"Your playlists"`, `"Recently played"`, `getString(R.string.your_playlists)`,
`getString(R.string.spotify_home_recent)`. Null feed -> empty list. Source comment: the ones about the library
are left out, as the library's own playlists and history already stand above them.

### 1.13 The deck: Quick picks and Songs cards (`quickPicks`, `deck`, `pageButton`, `quickRow`, `QUICK_PICKS`, `QUICK_ROWS`, `quickAt`, `songsAt`)

`QUICK_PICKS` = 30 songs offered by Quick picks; `QUICK_ROWS` = 5 rows per column.
`quickPicks(picks, library)` = `deck(getString(R.string.quick_picks), picks, quickAt, t -> radio(t, library),
null)`.

`deck(heading, picks, at, pick, more)`:
- `columns = min(3, columns(1, 300))`: 1 in portrait; in landscape `floor((screenWidthDp - open sidebar 190 -
  open queue 250 - 32) / 300)`, at least 1, at most 3.
- `at` is a two-int state kept in a field across redraws: `at[0]` = current page, `at[1]` = the column count it
  was laid out for. If the column count changed, `at[1]` is updated and `at[0]` reset to 0. `slots = columns x
  5`; `pages = max(1, ceil(picks.size() / slots))`; `at[0]` is clamped to `pages - 1`.
- Heading row (centre-vertical, padding 2/22/0/10dp): the heading (19sp semibold `TEXT`, weight 1); then, only
  when `more != null`, `icon("forward", R.string.browse_sources)` 36x36dp running `more`; then the two pager
  buttons `previous` = `pageButton("back", R.string.previous_page)` (36x32dp) and `next` =
  `pageButton("forward", R.string.next_page)` (36x32dp, 6dp left margin). When `more != null` both pager buttons
  are `GONE` (the Songs deck shows only the forward arrow; Quick picks shows only the pager).
- The card: a FrameLayout with background `round(BG,10)` + 1dp `BORDER` stroke, clipped to its outline, holding
  `box` (horizontal, 6dp padding, wrap height). `box` holds `columns` equal-weight vertical columns; between
  columns a vertical line `max(1px,0.7dp)` wide in `BORDER` with margins 4/6/4/6dp. Column `c`, row `r` shows
  `picks[at[0] x slots + c x 5 + r]` as a `quickRow`; a column stops at the end of the list (the last page may
  have short or empty columns).
- Pager buttons: `previous` enabled (alpha 1) when `at[0] > 0`, else disabled at alpha 0.4; `next` enabled when
  `at[0] < pages - 1`, else disabled at alpha 0.4. Tap -> turn by -1 / +1.
- Turning (`turn(direction)`): cancel any running animation on `box`. If there is no page that way or the card
  has no width yet: animate `translationX` back to 0 over 150ms. Otherwise: slide `box` out to
  `-direction x cardWidth` over 130ms; then change `at[0]`, redraw the columns, place `box` at
  `+direction x cardWidth` and slide it to 0 over 190ms with a decelerate interpolator. The card frame itself
  stays put.
- Swipe on the card: a horizontal drag starts once the finger has moved more than the touch slop horizontally
  and `|dx| > 1.5 x |dy|`; from then the card claims the gesture (`requestDisallowInterceptTouchEvent(true)` on
  its parent, so neither the page scroll nor pull-to-refresh takes it) and `box` follows the finger - 1:1 when a
  page exists on that side, at one quarter of the distance when none does. On release: turn forward if the box
  has moved left by more than a quarter of the card's width or the fling velocity is below `-dp(500)` px/s; turn
  back if it has moved right by more than a quarter or the velocity is above `+dp(500)` px/s; otherwise (or on
  `ACTION_CANCEL`) spring back. Vertical drags are left to the page. The card's `onTouchEvent` always returns
  true.

`pageButton(kind, labelRes)`: a FrameLayout with background `round(BG,8)` + 1dp `BORDER` stroke, a centred 15dp
glyph (`glyphResource(kind)`: `back`=`up_back`, `forward`=`up_forward`) tinted `TEXT`, clickable, focusable,
ripple foreground, content description `getString(labelRes)`.

`quickRow(track, pick)`: horizontal, centre-vertical, 6dp padding, ripple background: `artwork(track)` 38x38dp;
then (10dp left padding, weight 1) the title (13sp `TEXT`, single line, ellipsis) over
`getString(R.string.songs) + " · " + track.artist` (11sp `MUTED`, single line, ellipsis). Tap ->
`pick.accept(track)`; long-press -> `trackMenu(track)`.

### 1.14 Browse tiles on the search page (`browse`, line 836)

Shown at the top of the search page (under the box) while there are no results.
- Caption `R.string.browse_sources`, 12sp `MUTED`, padding 2/14/0/8dp.
- Four tiles, always these and in this order: `all`, `spotify`, `youtube`, `local` (signed-in state is not
  checked; other services get no tile). A tile: horizontal, centre-vertical, 8dp padding, background
  `round(CARD,8)`; a 36x36dp `placeholder` (`local` -> `up_music`, `all` -> `up_home`, the others -> `up_queue`);
  the name `getString(sourceLabel(id))` (13sp semibold `TEXT`, 10dp left padding). No ripple and no content
  description are set.
- Tap -> `source = id; page = "songs"; drawTabs(); showRows();` - done directly, not through `open()`: `request`
  is not incremented, `last_page` is not saved, the scroll position is not reset, `searchNotice` is not cleared.
- Laid out with `grid(cards, columns(2,170), dp(56))`: 2 columns in portrait (more in landscape when 170dp tiles
  fit), each row 56dp high, 12dp between tiles.

### 1.15 Albums page (`albumsPage`, line 845)

- `pageTitle(R.string.albums)`.
- Albums are derived from `filtered(library.all())`: songs with a non-blank album are grouped by
  `album.trim() + "\u0000" + firstArtist(track)` (`firstArtist` = the artist text up to the first `", "`), in
  first-appearance order (no sorting).
- Empty -> `empty(R.string.albums_empty)`.
- Otherwise a lazily built grid, `columns(2,150)` columns (2 in portrait). Each card:
  `card(artwork(first), first.album, firstArtist(first), false, ...)` where `first` is the group's first song.
  - Tap -> `openDetail(getString(R.string.album_label), first.album, firstArtist(first), first, "", tracks)`.
  - Long-press -> `pinMenu(card, pinFor("album", <group key>, first.album, null))` (pin/unpin to the sidebar;
    other reader).

### 1.16 Artists page (`artistsPage`, line 861)

Source comment: every artist of the music shown: the ones its songs name and, where YouTube Music is among the
services shown, the ones its account follows. A followed artist opens on their own YouTube Music page, the
others on the songs kept of them.

- `pageTitle(R.string.artists)`.
- Library artists: `filtered(library.all())` grouped by `firstArtist(track)` (non-empty), case-insensitively
  (`TreeMap` with `String.CASE_INSENSITIVE_ORDER`; the first spelling seen is the name shown).
- Followed artists, merged into one case-insensitive map `followed` (name -> JSON; first entry for a name wins):
  - YouTube: when `follows = youtube.ready && (source is "all" or "youtube")` - the entries of the field
    `subscribed` (when loaded) with a non-blank `name` (trimmed); and `askSubscribed()` is called on every draw
    (it fetches once per page opening: guarded by `subscribedAsked`, reset by `open("artists")` and by
    pull-to-refresh).
  - Deezer: when `deezer = MediaServer.ready(this,"deezer") && (source is "all" or "deezer")` - the entries of
    the field `deezerFollowed` (when loaded), keyed by their `name` as given (not trimmed, blank not excluded);
    and `askDeezerFollowed()` is called on every draw (same once-per-opening guard). Source comment: the artists
    a Deezer account follows are shown the same way, and open on their own Deezer page.
  - Followed-artist JSON fields read here: `name`, `artwork`, `detail`, `id`, `source` (`"deezer"` marks a Deezer
    artist).
- Entries: one per library artist (`{name, tracks, the followed JSON of the same name or null}` - the followed
  entry is removed from `followed` when matched), then one per remaining followed artist (`{name, null, JSON}`);
  the whole list is sorted by name, case-insensitively.
- Empty list: `pageNote(R.string.loading)` if a follow list is still outstanding (`follows && subscribed == null
  && !subscribedFailed`, or `deezer && deezerFollowed == null && !deezerFollowedFailed`); otherwise
  `empty(R.string.artists_empty)`.
- Otherwise a lazily built grid, `columns(3,115)` columns (3 in portrait), round cards
  (`card(art, name, detail, true, action)`):
  - Picture: not followed -> `artwork(tracks.get(0))`; followed -> `placeholder("artist")` (the `up_music` glyph),
    replaced by `Artwork.url(this, art, follow.artwork, io)` when `artwork` is not empty.
  - Sub line: not followed -> `getString(R.string.song_count, tracks.size())`; followed and in the library ->
    that count + `" · "` + `getString(R.string.artist_followed)`; followed only -> `follow.detail`, or
    `getString(R.string.artist_followed)` when `detail` is empty.
  - Tap: not followed -> `openDetail(getString(R.string.artist_label), name, "", tracks.get(0), "", tracks)` (the
    songs kept of them); followed with `source == "deezer"` -> `openCatalogArtist("deezer", follow.id,
    follow.name)`; followed otherwise -> `openArtist(follow.id, follow.name, <artwork address>)` (their YouTube
    Music page).
  - Long-press, only when the artist has songs in the library (`tracks != null`), with
    `pin = pinFor("artist", name, name, null)`: followed -> `artistMenu(card, pin, songs)` (a PopupMenu with
    Pin/Unpin and `R.string.artist_library_songs`, the latter opening the library songs; member at line 892,
    next reader); not followed -> `pinMenu(card, pin)`. Source comment: only an artist with songs kept can be
    pinned, since a pin opens on those songs. A followed-only artist has no long-press.

### 1.17 Opening the Spotify app (`openSpotify`, line 84) and its toasts

Not a screen of Sonora's own, but a user-visible flow started by the playback service: see section 4
(broadcast receiver) and section 5. Toasts (all `LENGTH_LONG`): `R.string.spotify_app_missing`,
`R.string.spotify_app_offline`, `R.string.spotify_open_app`; and any other non-zero `error` string resource id
broadcast by the service is toasted as is.

---------------------------------------------------------------------------------------------------------------

## 2. STATE

### 2.1 Fields declared in this stretch

Theme and fonts

| field | type | meaning | changed by |
|---|---|---|---|
| `BG, CARD, TEXT, MUTED, PRIMARY, ON_PRIMARY, BORDER, ACTIVE, SIDEBAR, ROW_ACTIVE, ROW_BORDER, MUTED_BG, PROGRESS` | `int` (ARGB) | the theme's colours: palette keys `background, secondary, foreground, muted_foreground, primary, primary_foreground, title_bar_border, sidebar_accent, sidebar, table_active, table_row_border, muted, progress_bar` (a missing key = `Color.GRAY`) | `applyPalette()` (outside; run in `onCreate` and on theme change) |
| `lightTheme` | `boolean` | whether the theme's background is light; decides system-bar icon colours and dialog/popup themes | `applyPalette()` |
| `palette` | `Map<String,Integer>` (starts empty `HashMap`) | the theme's colours by key, from `Themes.palette(this, themeId())` | `applyPalette()` |
| `inter`, `interBold` | `Typeface` | `R.font.inter_regular`, `R.font.inter_semibold` | `onCreate` |

Constants

| field | value | meaning |
|---|---|---|
| `IMPORT` | 10 | activity-result code: import audio files |
| `PERMISSION` | 11 | permission-request code: audio read permission for scanning |
| `IMPORT_FOLDER` | 13 | activity-result code: import a folder |
| `DELETE_FILE` | 14 | intent-sender code: delete a local file |
| `RETAG` | 15 | intent-sender code: write tags to a local file |
| `EXPORT_M3U` | 16 | activity-result code: export a playlist as m3u8 |
| `IMPORT_M3U` | 17 | activity-result code: import an m3u playlist |
| `AVATAR` | 18 | activity-result code: pick the avatar picture |
| `SIDE_WIDTH` | 190 | landscape sidebar width, dp |
| `QUEUE_WIDTH` | 250 | landscape queue panel width, dp |
| `SORTS` | `{"default","added_new","added_old","title","title_desc","artist","album","duration"}` | stored sort values |
| `SORT_LABELS` | the matching `R.string.sort_*` ids (1.8) | menu labels, same index as `SORTS` |
| `LEADING` | `Pattern ^[\p{P}\p{S}\p{M}\p{Z}\s\p{Cf}]+` | leading characters ignored when sorting names |
| `MIXED` | 6 | shelves per service on the mixed home page |
| `QUICK_PICKS` | 30 | songs offered by Quick picks |
| `QUICK_ROWS` | 5 | rows per deck column |

(The request codes are only declared here; they are used by other readers' members. Code 12 is used, without a
constant, by `requestNotificationPermission`.)

Threads

| field | type | meaning |
|---|---|---|
| `io` | `ExecutorService`, `Executors.newFixedThreadPool(3)` | all background work of the activity; `shutdown()` in `onDestroy` |
| `main` | `Handler(Looper.getMainLooper())` | posting back to the UI thread, delayed timers; all callbacks removed in `onDestroy` |

Navigation and page data

| field | type | meaning | changed by |
|---|---|---|---|
| `visible` | `final List<Track>` | the songs the current page offers for playing, in order; `play(index)` indexes it and sends a copy to the service as the queue | cleared by `drawRows`; filled by `table`, `homePage` (the Songs deck's sorted list), `playAll` |
| `results` | `List<Track>` | the search results on the search page, or the songs of the opened detail page | `search`, the emptied-box watcher, `openDetail`, `open`, `goBack`, the detail loaders (others) |
| `source` | `String`, initial `"all"` | the source filter: `all`, `spotify`, `youtube`, `local`, or a media-server kind | `selectSource`, `browse` tiles, sign-out / removal code and `handleIntent`/`afterImport` (others). Not persisted. |
| `page` | `String`, initial `"home"` | the page shown: `home, search, history, songs, favorites, albums, artists, playlists, detail, settings, radio, downloads, genre, accounts, scrobbling` (`explore` and `subscriptions` are accepted and rewritten to `search` / `artists`; unknown -> `home`) | `onCreate` (start page), `search`, `browse`, `drawRows` (rewrites), `open`, `openDetail` (others) |
| `returnPage` | `String`, initial `"home"` | the page Back returns to from a detail page | `openDetail` (others) |
| `detailKind, detailTitle, detailMeta, detailArtwork` | `String`, initial `""` | the detail page's caption, title, meta prefix and cover URL | `openDetail`, `goBack`, detail loaders (others) |
| `shownList` | `JSONObject` or null | the playlist the detail page shows, so a song can be removed from it and the page can be pulled to refresh | `openDetail`, `loadPlaylist`, `goBack` (others) |
| `detailAlbums` | `JSONArray`, initial empty | the albums shown above the songs on an artist's detail page | `openDetail`, loaders, `goBack` (others) |
| `detailCover` | `Track` or null | the song whose artwork heads the detail page | `openDetail`, `goBack` (others) |
| `request` | `int`, initial 0 | generation counter for page-bound async answers (search, detail loaders): an answer whose captured token differs is dropped | `search` (`++request`), the emptied-box watcher, `open`, `openDetail`, `goBack`, `onDestroy` (others) |
| `searchNotice` | `String`, initial `""` | the status-line text that persists across redraws (search notices, sync failures) | `search`, the watcher, `open`/`openDetail`/`goBack`, sync code (others) |
| `playlists` | `JSONArray`, initial empty | every provider's saved playlists, loaded by `loadPlaylists()` (other) from the `<provider>_library` preferences | `loadPlaylists()` |
| `highlighted` | `String`, initial `""` | key of the song currently marked as playing in the rows | `updatePlayer`; reset to `""` by `rebuild()` (others) |
| `songRows` | `final List<Object[]>` | the song rows currently built, each `{String key, View row, TextView number, TextView title}` | `drawRows` (clear), `table` and its window (add/remove) |
| `drawnSpotify, drawnYouTube` | `boolean` | whether each account was signed in when the page was last drawn; the sync code redraws when that changed | `drawRows` |
| `tableWindow` | `Runnable` or null | re-windows the page's song table on scroll | `drawRows` (null), `table` |
| `sortedBy` / `sortedOf` / `sortedAs` | `String` / `List<Track>` / `List<Track>` | one-entry memo of the last sort: the sort value, the input list, the output list | `sortSongs` |
| `quickAt`, `songsAt` | `final int[2]`, initial `{0,0}` | per-deck paging state `{page, columns laid out for}` for Quick picks and for the home Songs deck; survive redraws, not restarts | `deck` |
| `aiSongs` | `final Set<String>` | Deezer track ids marked as AI-made | `markAi` |
| `aiAsked` | `final Set<String>` | Deezer track ids already asked about | `markAi` |
| `missingAt` | `long`, initial 0 | `SystemClock.elapsedRealtime()` of the last missing-file sweep | `clearMissingSoon` |

Accounts, sync and lifecycle flags

| field | type | meaning | changed by |
|---|---|---|---|
| `library` | `Library` | the song library facade | `onCreate` |
| `account` | `SpotifyAccount` | the process-wide Spotify account (`SpotifyAccount.get(this)`) | `onCreate` |
| `youtube` | `YouTubeAccount` | this activity's YouTube Music account object | `onCreate` |
| `youtubeBusy` | `boolean` | a YouTube restore/sync/identity call is running | `restoreYouTube`, `syncYouTube`, sync code (others) |
| `spotifyBusy` | `boolean` | a Spotify sync is running | `syncSpotify`, sync code (others) |
| `spotifyWasReady` | `boolean` | whether the Spotify account was ready at the last `changed()` callback, to start a sync once when it becomes ready | `changed()`, login result (others) |
| `spotifyRevision`, `youtubeRevision` | `int` | generation counters invalidating sync answers after login/logout/channel change | account code (others) |
| `foreground` | `boolean`, initial false | the activity is resumed | `onResume` (true), `onPause` (false) (others) |
| `alive` | `boolean`, initial true | the activity is not destroyed; every async callback checks it | `onDestroy` (false) (other) |
| `seeking` | `boolean`, initial false | the user is dragging a seek bar; `updatePlayer` leaves the bar and times alone meanwhile | seek bar listeners (`seekBar`, and the portrait one in `createPlayer`) |
| `spotifyRetry` | `List<Track>` or null | the queue to start again once the Spotify app runs | `openSpotify`; consumed and nulled in `onResume` (other) |
| `spotifyRetryIndex` | `int` | index in that queue to start at | `openSpotify` |
| `spotifyOpened` | `long` | `System.currentTimeMillis()` when Sonora last opened the Spotify app | `openSpotify` |
| `homeFeeds` | `Map<String,JSONObject>` | each service's home feed as last read | `homeFeed`, `forgetHome` |
| `homeRead` | `Map<String,Long>` | when each feed was read (wall-clock ms) | `homeFeed`, `forgetHome` |
| `homeText` | `Map<String,String>` | each shown feed's JSON text, to detect "nothing changed" | `homeFeed`, `forgetHome` |
| `homeLoading` | `Set<String>` | services whose feed is being fetched | `homeFeed` |
| `homeFailed` | `Set<String>` | services whose last fetch failed | `homeFeed`, `refreshPage` (clear) |
| `homeGuest` | `Set<String>` | services whose kept feed was read without an account | `homeFeed` |
| `homeFailedAt` | `Map<String,Long>` | when a feed last failed (60s back-off) | `homeFeed`, `refreshPage` (clear) |
| `homeAgain` | `Set<String>` | services to refetch because the page was pulled down | `refreshPage` (add), `homeFeed` (remove) |
| `homeKept` | `Set<String>` | services whose disk copy has already been looked for in this activity instance | `homeFeed` |
| `homeWarm` | `ConcurrentHashMap<String,JSONObject>` | the kept home files pre-read on the warm-up thread (`youtube`, `spotify`) | `warmLibrary` (put), `homeFeed` (remove) |

Views (all rebuilt by `buildLayout` unless noted)

| field | type | meaning |
|---|---|---|
| `frame` | `FrameLayout` | the activity's content view; `root` is its child 0 (`onCreate`) |
| `root` | `LinearLayout` | the library layout for the current orientation |
| `rows` | `LinearLayout` | the page's content column inside `scroll` (other code temporarily swaps it to build into a holder) |
| `videoPanel` | `LinearLayout` | host of the YouTube player picture |
| `playerPanel` | `LinearLayout` | the docked player (portrait panel from `createPlayer`, or the landscape bar from `createBar`) |
| `searchBox` | `LinearLayout` | the search field + button row (`createSearchBox`) |
| `scroll` | `ScrollView` | the page scroller |
| `search` | `EditText` | the search field |
| `subtitle` | `TextView` | the status line under the title bar |
| `nowTitle, nowArtist, timeLeft, timeRight` | `TextView` | the docked player's texts (`createBar` / `createPlayer`; filled by `updatePlayer`) |
| `videoTitle` | `TextView` or null | the title above the YouTube picture; created by `showVideo`, nulled by `buildLayout` |
| `providerLabel` | `TextView` | the source chip; built and kept up to date but never attached (1.1) |
| `nowCover` | `ImageView` | the docked player's cover |
| `back` | `Glyph` | the title bar's back button |
| `nowHeart` | `Glyph` | the docked player's favourite button |
| `progress` | `SeekBar` | the docked player's seek bar |
| `toggle, shuffle, repeat` | `Glyph` | the docked player's play/pause, shuffle and repeat buttons |
| `refresh` | `PullRefresh` | the pull-to-refresh wrapper around `scroll` |
| `landscape` | `boolean` | whether the window is laid out sideways (set at the top of `buildLayout`) |
| `sideScroll`, `sideMenu` | `ScrollView`, `LinearLayout` | landscape sidebar and its content (`sideMenu` null in portrait) |
| `sideQueueScroll`, `sideQueue` | `ScrollView`, `LinearLayout` | landscape queue list (`sideQueue` null in portrait) |
| `queuePanel` | `LinearLayout` | landscape queue panel (null in portrait) |
| `pageColumn` | `LinearLayout` | landscape middle column |
| `barQueue` | `Glyph` | the landscape bar's queue button (null in portrait); `active` mirrors `queueOpen()` |
| `sideDrawn` | `String` | signature of what the sidebar was last drawn for (the page id, a vertical bar, then the `pins` preference string); `""` forces a redraw |
| `sideQueueDrawn` | `String` | signature of the queue list last drawn in the side panel; `""` forces a redraw |

Note: `sideScroll`, `sideQueueScroll` and `pageColumn` are not reset to null when the window is rebuilt for
portrait (they keep pointing at the detached landscape views); the code in this stretch guards on `sideMenu`,
`sideQueue`, `queuePanel` and `barQueue`, which are reset. The Settings page's "show sidebar" switch (other
reader) also writes `side_open` and sets `sideScroll`'s visibility whenever `sideScroll` is non-null.

Full-screen player and lyrics state declared here (owned and driven by another reader's members)

| field | type | meaning | changed by |
|---|---|---|---|
| `nowPlaying` | `Dialog` or null | the full-screen player dialog opened over the portrait window | `openNowPlaying`, orientation/theme change, its dismissal (others) |
| `lyricScroll`, `lyricBox` | `ScrollView`, `LinearLayout` | the lyrics view inside the full-screen player (null when it is closed) | player build / `clearPlayer` (others) |
| `lyricKey` | `String`, initial `""` | key of the song whose lyrics are shown | lyrics loader (others) |
| `lyricStarts` | `long[]`, initial empty | start time of each lyric line, ms | lyrics code (others) |
| `lyricSynced` | `boolean` | whether the shown lyrics are time-synced | lyrics code (others) |
| `lyricAt` | `int`, initial -1 | index of the current lyric line | lyrics code (others) |
| `lastPosition` | `long`, initial -1 | the last playback position reported, ms | `followLyrics`, `rollLyrics`, lyric-line tap (others) |
| `lastPositionAt` | `long` | `elapsedRealtime` when `lastPosition` was taken | same |
| `lyricTick` | `final Runnable` | the lyrics-follow timer, see section 5 | started by `startPlayer`/`onStart`, removed by `onStop` (others) |

Other

| field | type | meaning |
|---|---|---|
| `updates` | `final BroadcastReceiver` | receives the playback service's update broadcasts (section 4) |

### 2.2 Storage read or written in this stretch

SharedPreferences `"view"` (`MODE_PRIVATE`, i.e. `getSharedPreferences("view",0)`); all writes use `apply()`:

| key | type | default | meaning | read / written here |
|---|---|---|---|---|
| `start_page` | String | `"home"` | `"home"` or `"last"`: what the app opens on | read in `onCreate` (written by Settings, other reader) |
| `last_page` | String | `"home"` | the last top-level page opened (one of `home, history, songs, favorites, albums, artists, playlists`) | read in `onCreate` when `start_page` is `"last"` (written by `open`, other reader). The browse tiles do not write it. |
| `side_open` | boolean | `true` | landscape sidebar unfolded | read by `sideOpen()`, written by `toggleSide()` (and by a Settings switch, other reader) |
| `queue_open` | boolean | `true` | landscape queue panel unfolded | read by `queueOpen()`, written by `toggleQueue()` |
| `wide_mode` | String | (read elsewhere with default `"queue"`; valid values `cover`, `lyrics`, `queue`) | what the full-screen player shows | written as `"lyrics"` by the landscape bar's lyrics button |
| `song_sort` | String | `"default"` | Songs page order (also the home Songs deck) | read by `songSort`, written by the sort menu |
| `favorite_sort` | String | `"default"` | Favorites page order | same |
| `detail_sort` | String | `"default"` | detail pages' order; `added_*` values are ignored and not offered | same |

SharedPreferences `"<provider>_library"` for provider in `spotify, youtube, applemusic, tidal, deezer, jellyfin,
plex, subsonic, local`: `warmLibrary` only calls `contains("playlists")` on each, to get the files loaded into
memory early. Nothing is written.

Through `Library` (its own storage formats, documented with that class): `library.all()`,
`library.history("all")` (preferences `"history"`), `library.favorites("all")` / `favorite` / `toggleFavorite`
(preferences `"favorites"`, key `source + ":" + id`, value the track's JSON), `library.addedTimes` (preferences
`"first_seen"`), `library.clearMissing()`.

Files:

| file | format | meaning | read / written here |
|---|---|---|---|
| `getCacheDir()/home-<provider>.json` for provider in `youtube, spotify, applemusic, deezer` | UTF-8 JSON `{"at": long ms since epoch, "guest": boolean, "feed": {...service feed...}}` | the service's home page as last read, shown at once on the next start | written by `homeFeed`'s io task; read by `warmLibrary` (only `youtube` and `spotify`) and by `homeFeed` on main (the others, or when the warm-up had not finished); deleted by `forgetHome` |
| `getFilesDir()/avatar.jpg` | image | the user's picture shown in the account button | read indirectly via `avatar()` in `buildLayout` (other reader) |

Kept across rotation: the activity is not recreated on rotation (manifest `configChanges=
"orientation|screenSize|keyboardHidden"`), so every field survives; `buildLayout` re-creates the views and
carries the typed search text over, and `rebuild()` restores the page and its scroll offset. Kept across
restart: only the preferences and files above. `onCreate`'s `Bundle state` is passed to `super` and otherwise
ignored; there is no `onSaveInstanceState`: `source`, `page` (unless `start_page` = `last`), search text,
results, deck pages and scroll positions are lost on process death.

---------------------------------------------------------------------------------------------------------------

## 3. CALLS OUT

| class.member | called from | arguments | thread | what happens with the answer / failure |
|---|---|---|---|---|
| `new Library(this)` | `onCreate` | activity | main | kept in `library` |
| `library.all()` | `warmLibrary` | - | new daemon thread `library-warm` | result discarded (warms the library's cache) |
| `library.history("all")` | `warmLibrary` | - | same thread | discarded (warm-up) |
| `library.all()` | `search` (local provider) | - | io | filtered by the query |
| `library.all()` | `drawRows` (songs), `providerHome`, `homePage`, `albumsPage`, `artistsPage` | - | main | passed through `filtered` |
| `library.history("all")` | `drawRows` (history), `homePage` | - | main | passed through `filtered` |
| `library.favorites("all")` | `drawRows` (favorites) | - | main | passed through `filtered`, then `sortSongs` |
| `library.favorite(track)` | `tableRow` heart | track | main | picks the heart icon |
| `library.toggleFavorite(track)` | `tableRow` heart tap | track | main | then the heart is redrawn and `updatePlayer()` called |
| `library.addedTimes(tracks)` | `sortSongs` for `added_*` | the list being sorted | main (caller's thread) | map key -> ms used as sort key; missing = 0 |
| `library.clearMissing()` | `clearMissingSoon` | - | io | `true` -> on main, if `alive`, `showRows()` |
| `SpotifyAccount.get(this)` | `onCreate` | activity | main | kept in `account` |
| `account.attach(this)` | `onCreate` | the activity as `SpotifyAccount.Listener` | main | the account posts `changed()` to the listener (handled by another reader's `changed()`/`error(int)`) |
| `account.restore()` | `onCreate` | - | main | sets `account.ready` from the stored grant |
| `account.ready` (field) | `signedIn`, `search`, `drawRows`, `providerHome`, `homeFeed`, `homePage` | - | main | read only |
| `new YouTubeAccount(this)` | `onCreate` | activity | main | kept in `youtube` |
| `youtube.ready` (volatile field) | `signedIn`, `search`, `drawRows`, `homeFeed`, `homePage`, `artistsPage` | - | main | read only |
| `youtube.search(query)` | `search` | the query | io | results appended; exception -> that source failed (notice) |
| `youtube.home()` | `homeFeed` | - | io | feed JSON; exception logged, counts as failed |
| `YouTubeSearch.videoId(query)` | `search` | the query | io | non-null = the query is a video id / link |
| `YouTubeSearch.search(query)` | `search` (link case) | the query | io | results appended; exception -> failed |
| `SpotifyWeb.search(this, query)` | `search` | activity, query | io | results appended; exception -> failed |
| `SpotifyLibrary.home(this)` | `homeFeed` | activity | io | feed JSON; exception logged, failed |
| `MediaServer.KINDS` | `search`, `syncShown`, `homePage` | - | main | iterated |
| `MediaServer.is(id)` | `signedIn`, `search` (local filter, io) | source id | main / io | boolean |
| `MediaServer.ready(this, kind)` | `signedIn`, `search`, `markAi` (`"deezer"`), `homePage`, `artistsPage` (`"deezer"`) | activity, kind | main | boolean |
| `WebAccount.is(kind)` | `search` (main and io), `providerHome`, `homeFeed`, `homePage` | kind | main / io | boolean (`deezer` or `applemusic`) |
| `WebAccount.signedIn(this, provider)` | `providerHome` | activity, provider | main | false -> no service home page |
| `WebMusic.link(query)` | `search` (applemusic) | the query | io | non-null = an Apple Music link |
| `WebMusic.linked(this, link)` | `search` (applemusic link) | activity, link parts | io | results appended; exception -> failed |
| `WebMusic.search(this, provider, query)` | `search` (applemusic, deezer) | activity, kind, query | io | results appended; exception -> failed |
| `WebMusic.home(this, provider)` | `homeFeed` (applemusic, deezer) | activity, kind | io | feed JSON; exception logged, failed |
| `WebMusic.deezerMadeByAi(this, ids)` | `markAi` | activity, up to 400 Deezer track ids | io | non-empty set -> on main add to `aiSongs` and redraw keeping scroll; exception -> log, ids un-asked |
| `SyncDiagnostics.code(e)` | `homeFeed` (and via `why(e)` in `markAi`) | the exception | io | log text only |
| `PlaybackService.UPDATE` | `registerUpdates` | - | main | the receiver's action `"org.sonora.personal.UPDATE"` |
| `PlaybackService.queue()` | `openSpotify` | - | main | copy of the service's queue, kept in `spotifyRetry` |
| `PlaybackService.current` (static volatile) | `openSpotify`, `tableRow` | - | main | the playing track, compared by `key()` |
| `PlaybackService.shuffle` (static volatile) | `playAll` | set to the `shuffled` argument | main | written directly |
| `PlaybackService.play(this, sorted, sorted.indexOf(t))` | home Songs deck tap | activity, the whole sorted library, index of the tapped song | main | starts the foreground service with that queue |
| (via `play(int)`) `PlaybackService.play(this, new ArrayList<>(visible), index)` / (via `radio`) `PlaybackService.radio(this, track, rest)` | table row tap, `playAll`, deck/shelf/shortcut/recent taps | see section 1 | main | starts the foreground service |
| `Track.from(json)` | `providerHome`, `shelf`, `homeCard`, `shortcuts` | feed track JSON | main | exception -> the entry is skipped |
| `new Track(id, getString(R.string.spotify), "", "", "spotify", 0)` | `search` (Spotify link) | - | io | the single result |
| `track.key()` | `openSpotify`, `tableRow` | - | main | identity `source + ":" + id` |
| `Artwork.url(this, image, address, io)` | `collectionHeader`, `homeCard`, `shortcuts`, `artistsPage` | activity, ImageView, URL, the io executor as worker | main (loads asynchronously inside `Artwork`) | the image replaces the placeholder when it arrives; failures leave the placeholder |
| (via `artwork(track)`) `Artwork.load(this, image, track, io)` | every cover built here | - | main | same |
| `Offline.can(this, t)` | `collectionHeader` | activity, track | main | any true -> show the Download all button |
| `Offline.has(this, track)` / `Offline.waiting(track)` | `tableRow` | - | main | the `↓` / `⋯` mark |
| `DesktopLink.paired(this)` | `createBar` | activity | main | shows/hides `barDevice` |
| `new PullRefresh(this)` | `buildLayout` | activity | main | the pull-to-refresh container |
| `getPackageManager().getLaunchIntentForPackage("com.spotify.music")` + `startActivity` | `openSpotify` | - | main | null -> toast `R.string.spotify_app_missing` |

Members of this same class outside the stretch that this stretch calls are listed under "Conventions" above.

---------------------------------------------------------------------------------------------------------------

## 4. ANDROID PLUMBING

Activity declaration (manifest, for context): `MainActivity`, exported, `launchMode="singleTop"`,
`configChanges="orientation|screenSize|keyboardHidden"`. Intent filters: MAIN/LAUNCHER; VIEW of
`https://open.spotify.com/track/...`; `android.media.action.MEDIA_PLAY_FROM_SEARCH`; VIEW of `sonora://theme`.
The class extends the plain framework `android.app.Activity` (no AppCompat, no fragments, no XML layouts: all
views are built in code) and implements `SpotifyAccount.Listener` (`changed()`, `error(int)`, defined by another
reader).

`onCreate(Bundle state)` (line 94), in this exact order:
1. `super.onCreate(state)`.
2. `applyPalette()` - loads the theme colours, sets window background, status/navigation bar colours and their
   light/dark icon appearance.
3. Fonts: `inter = getResources().getFont(R.font.inter_regular)`, `interBold = ...getFont(R.font.inter_semibold)`.
4. `library = new Library(this)`; `warmLibrary()`; `account = SpotifyAccount.get(this)`;
   `youtube = new YouTubeAccount(this)`.
5. `frame = new FrameLayout(this); setContentView(frame)`.
6. Start page: if preferences `"view"`/`"start_page"` (default `"home"`) equals `"last"`, `page` =
   `"view"`/`"last_page"` (default `"home"`). Otherwise `page` stays `"home"`.
7. `buildLayout()`.
8. `selectSource(source)` (source is `"all"`): `drawTabs()`, `showRows()` (first page draw), `updatePlayer()`.
9. `account.attach(this)`; `account.restore()`.
10. `registerUpdates()`.
11. `handleIntent(getIntent())` (other reader: MEDIA_PLAY_FROM_SEARCH, theme links, Spotify track links).
12. `restoreYouTube()` (other reader: loads the saved playlists, restores the YouTube session on io, then syncs
    if not synced lately).
13. `checkUpdate(false)` (other reader: the automatic update check, at most once per 24h).
14. `if (landscape) systemBars(false)` - in landscape the system bars are hidden (swipe shows them
    transiently) and the layout extends into the short-edge display cutout (API 30+ only).
15. `offerDesktop()` (other reader: looks for a desktop Sonora to pair with).

Broadcast receiver `updates` (line 80) and `registerUpdates()` (line 241):
- Registered in `onCreate`, unregistered in `onDestroy` (other reader), for action `PlaybackService.UPDATE` =
  `"org.sonora.personal.UPDATE"`.
- API 33+: `registerReceiver(updates, filter, Context.RECEIVER_NOT_EXPORTED)`. Below 33:
  `registerReceiver(updates, filter, getPackageName() + ".INTERNAL", main)` - the sender must hold the app's own
  signature-level permission `<applicationId>.INTERNAL` (declared and used in the manifest), and delivery is on
  the `main` handler. Source comment: old Android has no NOT_EXPORTED flag; a signature permission limits
  senders to this app. (`@SuppressLint("UnspecifiedRegisterReceiverFlag")`.)
- `onReceive`: `updatePlayer()`; then `error = intent.getIntExtra("error", 0)` (a string resource id): if it
  equals `R.string.spotify_open_app` -> `openSpotify()`; else if non-zero -> `toast(error)`.
- The service sends this broadcast (restricted to the app's package) on every state change, and roughly every
  half second while `PlaybackService.watched` is true.

Intents sent from this stretch:
- `openSpotify`: `startActivity(getPackageManager().getLaunchIntentForPackage("com.spotify.music"))`.
- Indirectly, `PlaybackService.play` / `radio` / `command`: `startForegroundService` / `startService` on
  `PlaybackService` with action `"queue"` and extras `index` (int) and, for a station, `radio=true`; the queue
  itself is handed over in a static field, not in the intent.

Permissions touched in this stretch:
- `syncShown` only checks (`checkSelfPermission`) `READ_MEDIA_AUDIO` (API 33+) or `READ_EXTERNAL_STORAGE`
  (below); it never requests it.
- The landscape bar's play button calls `requestNotificationPermission()` before toggling (API 33+: requests
  `POST_NOTIFICATIONS` with request code 12 when not granted); `play(int)` and `radio` do the same.

Window insets: see 1.1 step 5 (system bars + display cutout + IME as root padding on API 30+; system window
insets below). After a rebuild, `rebuild()` calls `root.requestApplyInsets()`.

Input method: `openSearch` and the emptied-box watcher show the keyboard (`InputMethodManager.showSoftInput(search,
SHOW_IMPLICIT)`); `search()` hides it (`hideSoftInputFromWindow(search.getWindowToken(), 0)`) and clears focus.

Configuration changes: handled by another reader's `onConfigurationChanged`, which calls `rebuild()` ->
`buildLayout()` only when the orientation actually flips. `buildLayout` is written to be re-run: it releases
the video view, drops the old root, resets the landscape-only fields and keeps the typed search text.

Back handling, activity results, new intents, `onResume`/`onPause`/`onStart`/`onStop`/`onDestroy`: not in this
stretch. Facts this stretch depends on: `onResume` sets `foreground=true`, calls `clearMissingSoon()` and
restarts the queue saved by `openSpotify` after 2500ms; `onPause` sets `foreground=false`; `onDestroy` sets
`alive=false`, increments `request`, unregisters `updates`, removes all `main` callbacks and shuts `io` down.

Services: none bound. `PlaybackService` is started through its static helpers (above).

---------------------------------------------------------------------------------------------------------------

## 5. EASY TO MISS

1. The source chip is never on screen. `providerLabel` is built, styled, given a click handler (`providers`) and
   its text is maintained by `drawTabs`, but it is never added to any layout, so the running app has no chip in
   the title bar. The way the user actually chooses the source is the account menu (`accountMenu`, other
   reader), which calls `selectSource`; `providers(View)` (other reader) is reachable only from this unattached
   chip.
2. Stale-answer guards.
   - `request`: `search()` captures `token = ++request`; each provider's answer is dropped when `!alive ||
     token != request`. Emptying the box, `open`, `openDetail`, `goBack` and `onDestroy` all increment it. Detail
     loaders (other readers) use the same counter.
   - `alive` is checked in every posted callback here (`search`, `refreshPage`'s watcher, `clearMissingSoon`,
     `markAi`, `homeFeed`'s redraw).
   - `tableWindow == window`: a table's posted/laid-out re-window runs only if it is still the page's table.
   - `homeLoading.add(provider)`: at most one fetch per service at a time.
   - `subscribedAsked` / `deezerFollowedAsked`: the follow lists are fetched once per opening of the Artists
     page (reset by `open("artists")`, `open("subscriptions")` and pull-to-refresh), although `artistsPage` calls
     the ask functions on every draw.
3. Timers and delays.
   - `lyricTick` (line 71): while the full-screen player exists (`wide != null`; it stops re-posting itself
     otherwise) it calls `followLyrics()` and `rollLyrics()` and re-posts itself on `main` after 33ms when the
     current line is being filled word by word (`lyricWords != null`, `lyricAt` in range, that line has word
     timings, and `nowPlays()`) or when the lyrics are rolling (`rollLyrics()` returned true); otherwise after
     250ms. Source comment: a line that fills as its words are sung is drawn often enough to run smoothly, and
     so are lyrics that roll with the song; any other only when the line changes. It is started by the player
     (`startPlayer`) and `onStart`, and removed in `onStop`.
   - Pull-to-refresh watcher: 250ms polling, minimum 700ms, maximum 20 000ms (1.5).
   - Home feed: considered old after 30 minutes; a failed fetch is not retried for 60 seconds; a pull-to-refresh
     clears the failure back-off and forces a refetch of `youtube, spotify, applemusic, deezer`.
   - Missing-file sweep (`clearMissingSoon`): at most once per 10 minutes of `elapsedRealtime` (`missingAt`),
     on io; redraws only if something was removed. Source comment: it opens every one of the phone's own songs
     in the queue, the history and the favorites: once in ten minutes is enough, not each time the window comes
     to the front.
   - Deck page turn: 130ms out, 190ms in (decelerate), 150ms spring-back; fling threshold `dp(500)` px/s; drag
     threshold a quarter of the card width; edge resistance x0.25.
   - Quick-pick shuffle seed: `System.currentTimeMillis() / 3_600_000`, so the "random" picks are stable within
     a clock hour and across redraws.
4. Opening the Spotify app (`openSpotify`). Triggered only by the service broadcasting
   `error == R.string.spotify_open_app`. Source comments: opens the Spotify app, whose Connect device plays
   Spotify songs, then retries on return; the fields hold the queue to start again once the Spotify app runs,
   and when Sonora last opened it.
   - No launch intent for package `com.spotify.music` -> toast `R.string.spotify_app_missing`, stop.
   - Not in the foreground, or Sonora already opened Spotify less than 60 000ms ago -> toast
     `R.string.spotify_app_offline`, stop (prevents a loop of bouncing to the Spotify app).
   - Otherwise: `spotifyRetry = PlaybackService.queue()`; `spotifyRetryIndex` = the index of the LAST queue entry
     whose key equals the current track's key (the loop does not break; 0 when none or nothing is current);
     `spotifyOpened = now`; toast `R.string.spotify_open_app`; `startActivity(launch)`.
   - On return (`onResume`, other reader): if `spotifyRetry` is non-empty it is cleared and, 2500ms later and if
     still `alive`, `PlaybackService.play(this, queue, index)` is called.
5. Search specifics.
   - A pasted Spotify track link/URI yields a single placeholder result titled with the word "Spotify" (no
     artist, no duration); a pasted YouTube link/video id goes to `YouTubeSearch.search`; a pasted Apple Music
     link goes to `WebMusic.linked`.
   - "Local" search also covers the synced songs of `tidal`, `jellyfin`, `plex` and `subsonic`; Deezer and Apple
     Music are searched in their online catalogs; Spotify and YouTube only when signed in.
   - Results are appended in arrival order; the table shows `filtered(results)`, so the source filter and
     sign-in state still apply to what is displayed.
   - On the search page a tapped result plays as a station (`radio(track, visible)`), not as a queue of the
     results.
   - Emptying the box restores the pre-search content and re-focuses the box, because the redraw re-attaches it.
   - `page` values `"search"` and `"explore"` both draw the search page and `page` is rewritten to `"search"`;
     `"subscriptions"` is rewritten to `"artists"`; an unknown value to `"home"`.
6. Order in `onCreate` matters: palette before any view; `warmLibrary()` right after the library exists and
   before the first draw (source comment: reads the library behind while the window is being built, so the
   first page finds it read instead of parsing every service's songs in front before anything shows; the kept
   home pages are read first because they are small and the first page drawn is usually home); `buildLayout()`
   before `selectSource` (which draws); `account.attach` before `account.restore`; `handleIntent` after the
   layout exists (it writes into `search`).
7. `warmLibrary` reads only the `youtube` and `spotify` home files; `homeFeed` reads the `applemusic` / `deezer`
   files on the main thread the first time they are needed. `homeWarm` is a concurrent map because it is written
   on the warm thread and consumed on main; if the warm thread has not finished, `homeFeed` reads the file
   itself.
8. A guest's YouTube feed. A YouTube feed fetched while signed out is stored with `"guest": true` and shown, but
   only on the single-service page or when some account is signed in; once `youtube.ready` it is refetched even
   if fresh. On the mixed page the YouTube feed is not even requested when no account at all is signed in
   (`anyone == false`), and Quick picks is hidden then too.
9. A failed refresh keeps the old feed: `homeFailed` is set, but `homeFeeds` still holds the previous page and
   `providerHome` keeps drawing it. `providerHome` falls back to the library home only when there is no feed at
   all, the service failed and nothing is loading.
10. Redraws that keep the scroll position: `markAi`'s answer and `homeFeed`'s answer both do
    `y = scroll.getScrollY(); showRows(); scroll.post(() -> scroll.scrollTo(0, y))`. A feed answer identical to
    what is shown causes no redraw at all.
11. Table virtualisation assumes a uniform row height taken from the first three rows, measured at the full
    display width (not the page column's width). Rows outside the window do not exist, so `markPlaying` only
    touches built rows; rows built later compute "current" themselves from `PlaybackService.current`.
12. `visible` is the queue source. `drawRows` clears it; `table` appends; the home page appends the sorted
    library after the Songs deck. `play(index)` indexes into `visible`, so on pages with a single table the row
    index and the `visible` index coincide.
13. The heart in a table row toggles the favourite without redrawing the page (only that heart and the player),
    so on the Favorites page the row stays until the next redraw.
14. Sorting: the `added_*` orders are never applied to, nor offered on, detail pages (source comment quoted in
    1.7); the collator is fixed to `Locale.TRADITIONAL_CHINESE` at `SECONDARY` strength regardless of the app
    language; albumless songs go last in album order; leading punctuation/symbols/emoji are ignored; changing
    the order scrolls the page to the top.
15. Deezer AI marks: at most 400 ids per draw are asked; ids are remembered in `aiAsked` so each is asked once,
    and are forgotten again if Deezer is not ready or the call fails. The mark is the text `"AI · "` in the
    row's second line, after any download mark.
16. Download marks in rows: `"↓ "` kept offline, `"⋯ "` waiting to download; the header's Download-all button is
    hidden on the Downloads page and when no song of the list can be kept.
17. Radio rows show the stream's host name instead of an artist.
18. Landscape/portrait differences in this stretch: title bar height (44 / 52dp) and its extra search icon;
    sidebar and queue buttons fold panels instead of opening a drawer / sheet; three-column body; player bar
    (`createBar`) instead of the portrait panel; video panel placement; collection header cover size (96 / 112dp)
    and button placement; column counts (`columns`); deck columns (1-3). System bars are hidden in landscape.
19. Toggling the sidebar or queue panel redraws the page (`showRows()`), because column counts depend on the
    free width; the deck resets to page 0 when its column count changes.
20. Pull-to-refresh is disabled on `settings`, `accounts`, `scrobbling`; on a detail page it reloads only
    playlists (`shownList != null`), with `detailReplace = true` so the reload does not push a back-stack entry.
21. `syncShown` rescans the phone's own music only when the source filter is exactly `local` and the permission
    is already granted.
22. The Browse tiles change `source` and `page` directly (no `open()`): no `last_page` save, no `request` bump,
    no scroll-to-top.
23. The home Songs deck plays through `PlaybackService.play` directly, bypassing the sign-in check and the
    notification-permission request that `play(int)` and `radio` perform.
24. Artist cards: a followed artist who also has library songs opens their service page on tap; the library
    songs are reachable only from the long-press menu (`R.string.artist_library_songs`). Followed-only artists
    cannot be pinned.
25. Log lines (tag `Sonora`) exist for page draw time (>= 50ms), pull-to-refresh, home feed contents and
    failures; they never include addresses (`why(e)` gives only a failure code and an HTTP status).

---------------------------------------------------------------------------------------------------------------

## 6. INDEX

| member | line | what it does |
|---|---|---|
| `class MainActivity extends Activity implements SpotifyAccount.Listener` | 25 | the single activity that builds the whole UI in code |
| `BG, CARD, TEXT, MUTED, PRIMARY, ON_PRIMARY, BORDER, ACTIVE, SIDEBAR, ROW_ACTIVE, ROW_BORDER, MUTED_BG, PROGRESS` | 26 | theme colours |
| `lightTheme` | 28 | whether the theme background is light |
| `palette` | 29 | theme colours by key |
| `inter`, `interBold` | 30 | Inter regular / semibold typefaces |
| `IMPORT, PERMISSION, IMPORT_FOLDER, DELETE_FILE, RETAG, EXPORT_M3U, IMPORT_M3U, AVATAR` | 31 | request codes 10, 11, 13, 14, 15, 16, 17, 18 |
| `io` | 32 | background executor, 3 threads |
| `main` | 33 | main-thread handler |
| `visible` | 34 | songs the page offers for playing (queue source) |
| `results` | 35 | search results / detail page songs |
| `source` | 36 | source filter, initial `"all"` |
| `page`, `returnPage` | 38 | current page id; page to return to from detail |
| `detailKind, detailTitle, detailMeta, detailArtwork` | 39 | detail page header data |
| `shownList` | 41 | playlist shown on the detail page |
| `detailAlbums` | 43 | albums row of an artist detail page |
| `detailCover` | 44 | track whose cover heads the detail page |
| `seeking`, `alive` | 45 | user dragging the seek bar; activity not destroyed |
| `highlighted` | 46 | key of the row marked as playing |
| `songRows` | 48 | built song rows `{key,row,number,title}` |
| `request` | 49 | generation counter for async page answers |
| `library` | 50 | the `Library` |
| `account` | 51 | the `SpotifyAccount` |
| `youtube` | 52 | the `YouTubeAccount` |
| `youtubeBusy`, `foreground` | 53 | YouTube work running; activity resumed |
| `spotifyBusy`, `spotifyWasReady` | 54 | Spotify sync running; Spotify was ready at last callback |
| `spotifyRevision`, `youtubeRevision` | 55 | sync generation counters |
| `searchNotice` | 56 | persistent status-line text |
| `playlists` | 57 | all saved playlists |
| `frame` | 58 | activity content view |
| `root, rows, videoPanel, playerPanel, searchBox` | 59 | window root; page column; video host; docked player; search row |
| `scroll` | 60 | page scroller |
| `search` | 61 | search field |
| `subtitle, nowTitle, nowArtist, timeLeft, timeRight, videoTitle, providerLabel` | 62 | status line; player texts; video title; unattached source chip |
| `nowCover` | 63 | docked player cover |
| `back`, `nowHeart` | 64 | title-bar back button; player favourite button |
| `nowPlaying` | 66 | portrait full-screen player dialog |
| `lyricScroll`, `lyricBox` | 68 | lyrics view of the full-screen player |
| `lyricKey, lyricStarts, lyricSynced, lyricAt` | 69 | lyrics state |
| `lastPosition`, `lastPositionAt` | 70 | last reported playback position and when |
| `lyricTick` | 71 | lyrics-follow timer, 33ms / 250ms |
| `progress` | 78 | docked player seek bar |
| `toggle, shuffle, repeat` | 79 | docked player buttons |
| `updates` | 80 | receiver for the service's update/error broadcasts |
| `spotifyRetry, spotifyRetryIndex, spotifyOpened` | 82 | queue to replay after opening the Spotify app; when it was opened |
| `openSpotify()` | 84 | opens the Spotify app and arranges the retry |
| `onCreate(Bundle)` | 94 | start-up sequence |
| `landscape` | 114 | window laid out sideways |
| `sideScroll`, `sideQueueScroll` | 115 | landscape sidebar / queue scrollers |
| `sideMenu, sideQueue, queuePanel, pageColumn` | 116 | landscape sidebar content, queue list, queue panel, page column |
| `barQueue` | 117 | landscape bar's queue button |
| `sideDrawn`, `sideQueueDrawn` | 118 | redraw signatures of sidebar and side queue |
| `SIDE_WIDTH`, `QUEUE_WIDTH` | 119 | 190dp, 250dp |
| `sideOpen()` | 120 | pref `view/side_open`, default true |
| `queueOpen()` | 121 | pref `view/queue_open`, default true |
| `buildLayout()` | 123 | builds the window for the current orientation |
| `toggleSide()` | 181 | folds/unfolds the landscape sidebar |
| `toggleQueue()` | 182 | folds/unfolds the landscape queue panel |
| `placeVideo()` | 187 | moves the video panel between queue panel and page column |
| `openSearch()` | 194 | opens the search page, focuses the box, shows the keyboard |
| `createBar()` | 197 | builds the landscape player bar |
| `seekBar(TextView)` | 231 | builds the landscape seek bar and its drag behaviour |
| `signedIn(String)` | 238 | whether a source is usable now |
| `selectSource(String)` | 239 | sets the source filter and redraws |
| `registerUpdates()` | 241 | registers the `updates` receiver |
| `drawTabs()` | 246 | chip text and back-button visibility |
| `drawActions()` | 251 | shows `searchNotice` in the status line |
| `notice(CharSequence)` | 252 | sets / hides the status line |
| `createSearchBox()` | 253 | builds the search field and button |
| `search()` | 272 | runs the query over every signed-in source |
| `join(String,String)` | 302 | joins two notices with a newline |
| `spotifyId(String)` | 303 | extracts a `spotify:track:` id from a URI or link |
| `filtered(List<Track>)` | 308 | applies the source filter and sign-in state |
| `drawnSpotify`, `drawnYouTube` | 312 | account states at the last page draw |
| `refresh` | 313 | pull-to-refresh container |
| `refreshPage()` | 315 | pull-to-refresh: re-reads the page's data, manages the spinner |
| `syncShown()` | 340 | syncs every service whose music is shown |
| `warmLibrary()` | 350 | pre-reads library, history, playlists prefs and home files on a daemon thread |
| `homeWarm` | 357 | pre-read home files |
| `missingAt` | 358 | time of the last missing-file sweep |
| `clearMissingSoon()` | 361 | sweeps for deleted local files, at most every 10 minutes |
| `showRows()` | 365 | draws the page and logs slow draws |
| `drawRows()` | 370 | clears the page and dispatches on `page` |
| `pageTitle(int)` | 397 | 26sp page heading |
| `sectionTitle(String,Runnable)` | 398 | 19sp section heading with optional forward arrow |
| `SORTS` | 404 | stored sort values |
| `SORT_LABELS` | 405 | their labels |
| `songSort()` | 406 | Songs page sort value |
| `songSort(String)` | 409 | validated sort value of one list |
| `sortSongs(List<Track>)` | 410 | sorts by the Songs page order |
| `sortSongs(List<Track>,String)` | 412 | sorts by one list's order, memoised |
| `sortedBy, sortedOf, sortedAs` | 440 | the sort memo |
| `LEADING` | 442 | leading characters ignored in names |
| `sortKey(String)` | 443 | name without leading punctuation/symbols |
| `sortButton()` | 444 | sort control for the Songs page |
| `sortButton(String)` | 445 | sort control and its popup menu for one list |
| `meta(List<Track>,String)` | 455 | "N songs • length" line |
| `collectionHeader(...)` (7 args) | 461 | header without an extra control |
| `collectionHeader(...)` (8 args) | 462 | cover, kind, title, meta, Play, Shuffle, Download all, extra |
| `playAll(List<Track>,boolean)` | 495 | plays a list from the start or shuffled |
| `table(List<Track>)` | 500 | song table |
| `table(List<Track>,int)` | 502 | song table with a count line, virtualised |
| `tableWindow` | 533 | the current table's re-window runnable |
| `aiSongs`, `aiAsked` | 534 | Deezer AI-marked ids; ids already asked |
| `markAi(List<Track>)` | 536 | asks Deezer which songs are AI-made |
| `tableRow(List<Track>,int)` | 549 | builds one song row |
| `markRow(View,TextView,TextView,boolean)` | 572 | styles a row as playing / not playing |
| `markPlaying(String,String)` | 576 | moves the playing mark between two rows |
| `homeFeeds, homeRead, homeText` | 581 | home feeds, read times, texts |
| `homeLoading, homeFailed, homeGuest` | 582 | feeds loading, failed, read as a guest |
| `homeFailedAt` | 584 | when a feed failed |
| `homeAgain` | 586 | feeds to refetch after a pull |
| `providerHome(String)` | 588 | draws one service's home page |
| `homeKept` | 606 | services whose disk copy was looked for |
| `forgetHome(String)` | 608 | drops a service's feed from memory and disk |
| `homeFile(String)` | 609 | `cacheDir/home-<provider>.json` |
| `homeFeed(String)` | 610 | returns the cached feed and refreshes it in the background |
| `shelf(JSONObject,String)` | 649 | one feed section: heading and card strip |
| `homeCard(JSONObject,List<Track>)` | 670 | one feed card |
| `shortcuts(JSONArray)` | 681 | Spotify's untitled two-column tile grid |
| `homePage()` | 701 | the Home page |
| `MIXED` | 735 | 6 shelves per service on the mixed page |
| `mixable(JSONObject)` | 738 | a feed's shelves fit for the mixed page |
| `QUICK_PICKS`, `QUICK_ROWS` | 747 | 30 picks; 5 rows per column |
| `quickAt`, `songsAt` | 748 | paging state of the two decks |
| `quickPicks(List<Track>,List<Track>)` | 751 | the Quick picks deck |
| `deck(String,List<Track>,int[],Consumer<Track>,Runnable)` | 754 | paged, swipeable card of song columns |
| `pageButton(String,int)` | 821 | bordered pager arrow |
| `quickRow(Track,Consumer<Track>)` | 826 | one song row of a deck |
| `browse()` | 836 | the four source tiles on the search page |
| `albumsPage()` | 845 | the Albums grid |
| `artistsPage()` | 861 | the Artists grid (library + followed) |
