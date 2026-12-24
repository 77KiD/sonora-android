# Sonora MainActivity spec, part 4 of 5: members starting on lines 2697-3559

Source: `/home/user/sonora-kt/app/src/main/java/org/sonora/personal/MainActivity.java`
(`public final class MainActivity extends Activity implements SpotifyAccount.Listener`).

This part covers every member whose declaration (or its Javadoc) starts on lines 2697-3559:

- the rest of "the user's own servers" block: choosing a server's music libraries, the Plex browser sign-in, the
  address/user/password sign-in form (Jellyfin, Plex, Subsonic), the Tidal device-code sign-in, the server sync,
  the generic sign-out confirmation;
- the whole Settings page: its four tabs (General, Appearance, Lyrics, Playback), every row, every chooser
  dialog opened from it (equalizer, sleep timer, stream quality, server format, romanization scripts), and the
  small view builders the rows are made of;
- themes: reading the palette into the colour fields, painting the window and system bars, the themed dialog
  builder and its even button row, the theme strip with its cards and miniature previews, the variant menu,
  deleting a theme, the community themes browser (a WebView dialog), theme links and the install dialog;
- romanized / Traditional-Chinese lyrics post-processing (`romanized`, `Faded`);
- account sync for YouTube Music and Spotify (`restoreYouTube`, `syncProvider` and friends), the YouTube
  account/channel chooser, the merged playlist list (`loadPlaylists`), opening a playlist (`loadPlaylist`);
- the sidebar: the portrait slide-in drawer (`navigation`, `SlideDrawer`), the landscape fixed sidebar
  (`drawSide`), its contents (`fillMenu`, `navLabel`, `navRow`), and pins (`pins`, `togglePin`, `pinMenu`,
  `openPin`, ...).

Conventions

- "portrait" = the code's `landscape == false`; "landscape" = `landscape == true`. There is no separate
  tablet/wide layout in this stretch; the only switch is the orientation flag.
- Colours are the palette fields `BG, CARD, TEXT, MUTED, PRIMARY, ON_PRIMARY, BORDER, ACTIVE, SIDEBAR,
  ROW_ACTIVE, ROW_BORDER, MUTED_BG, PROGRESS` (filled by `applyPalette`, section 1.9.1).
- "io" = the field `io` (fixed pool of 3 threads). "main" = the field `main` (Handler on the main looper).
  `alive` = activity not destroyed.
- `view()` = `getSharedPreferences("view", 0)`.
- Strings are given as `R.string.name` ("English text in values/strings.xml").
- Helpers defined OUTSIDE this stretch and used here (only as far as needed to read this part):
  - `dp(float)` = round(value x density). `text(String, sp, color)` = TextView in Inter regular,
    `includeFontPadding=false`, gravity centre-vertical. `vertical()` / `horizontal()` = LinearLayouts.
    `rule(color)` = full-width line `max(1px, 0.7dp)` high. `round(color, radiusDp)` = filled rounded
    rectangle drawable. `selectable()` = platform `selectableItemBackground` ripple.
    `tinted(res, color, sizeDp)` = tinted drawable of fixed dp size. `interBold` = Inter semibold typeface.
  - `glyphResource(key)`: `settings`->`R.drawable.up_settings` (also the default for unknown keys),
    `album`->`up_album`, `lyrics`->`up_lyrics`, `play`->`up_play`, `close`->`up_close`,
    `external`->`up_external`, `home`->`up_home`, `search`->`up_search`, `history`->`up_history`,
    `heart`->`up_heart`, `music`->`up_music`, `artist`->`up_artist`, `queue`->`up_queue`,
    `download`->`up_download`, `forward`->`up_forward`.
  - `icon(kind, labelRes, action)` = a 44x44dp `Glyph` button (content description `getString(labelRes)`,
    ripple, click runs `action`), drawing `glyphResource(kind)` at 20dp.
  - `notice(text)` sets the status line (`subtitle`) under the title bar; empty text hides it.
    `drawActions()` = `notice(searchNotice)`.
  - `toast(resId)` = `Toast.makeText(this, resId, Toast.LENGTH_LONG).show()`.
  - `why(e)` = `SyncDiagnostics.code(e)` plus the message when it starts with `"HTTP "` or equals `"rejected"`.
  - `showRows()` redraws the current page into `rows` (it calls `drawSide()` first, section 1.16.2).
    `drawTabs()` refreshes the source label and the back button. `updatePlayer()` refreshes the mini player.
    `toTop()` scrolls the page to the top (now and once more after layout).
  - `open(page)` navigates to a page (`request++`, `searchNotice=""`, redraw, scroll to top).
    `openSearch()` = `open("search")` + focus the search box + show the keyboard.
    `accounts()` = `open("accounts")`.
  - `openDetail(kind, title, metaPrefix, coverTrack, artworkUrl, tracks)` opens the detail page (album /
    playlist / artist): it does `request++`, sets `page="detail"`, **sets `shownList=null`**, sets
    `results=new ArrayList<>(tracks)`, clears `searchNotice`, redraws and scrolls to top.
  - `choose(titleRes, labels, actions)` = a list dialog with a Cancel button.
  - `askName(titleRes, was, then)` = a dialog with one text field (hint `R.string.playlist_name` "Playlist
    name", prefilled with `was`), Cancel / `android.R.string.ok`; a non-empty trimmed name is passed to `then`.
  - `playlistJob(job, doneRes, after)` runs `job` on io; then on main (if `alive`): `loadPlaylists()`, toast
    `doneRes` on success / `R.string.playlist_refused` when the message is `"rejected"` /
    `R.string.playlist_failed` otherwise; on success runs `after`, on failure `showRows()` if the page is
    `playlists` or `home`.
  - `signedIn(source)`: spotify -> `account.ready`; youtube -> `youtube.ready`; a `MediaServer` kind ->
    `MediaServer.ready`; anything else (local, radio) -> true.
  - `firstArtist(track)` = the artist string trimmed and cut before the first `", "`.
  - `sourceLabel(provider)` = the provider's name string (`R.string.spotify`, `R.string.youtube`,
    `R.string.local`, ...).

---

## 1. SCREENS, PANELS, DIALOGS AND MENUS

### 1.1 Shared dialog chrome

#### 1.1.1 `dialog()` - the themed AlertDialog builder (line 2924)

Every alert dialog in the app is built through `dialog()`. It returns an
`AlertDialog.Builder(this, theme)` where theme is
`android.R.style.Theme_DeviceDefault_Light_Dialog_Alert` when `lightTheme` is true, else
`android.R.style.Theme_DeviceDefault_Dialog_Alert`. The builder's `show()` is overridden: after `super.show()`
it calls `evenButtons(shown)` and returns the dialog. (A dialog made with `create()` instead of `show()` would
not get the even buttons; in this stretch every dialog uses `show()`.)

#### 1.1.2 `evenButtons(AlertDialog)` - the button row (line 2928)

Purpose (Javadoc): "A window's buttons, laid out evenly: they share the width side by side, the way out on the
left and the main one on the right. The system puts one on the left and two on the right."

Behaviour:

1. Take the positive, neutral and negative buttons, in that order; keep those that are non-null, `VISIBLE`
   and have non-empty text.
2. Stop (leave the system layout) if none is kept, if the first one's parent is not a `LinearLayout`, if any
   kept button has a different parent, or if that bar's parent is not a `ViewGroup`.
3. Reverse the list, so the left-to-right order is: **negative, neutral, positive**.
4. Build a new horizontal LinearLayout (gravity centre, same four paddings as the system bar), remove all
   children from the system bar, remove the system bar from its holder, and put the new row at the same index
   with the system bar's layout params.
5. Each button: gravity centre, multi-line allowed, max 2 lines, ellipsize at end, layout
   `width 0, wrap height, weight 1` (equal shares of the width).
6. Any exception is caught and logged (`"dialog buttons left as the system laid them out: <class>"`); the
   dialog stays usable.

In-code comment: "The system's own bar lays its buttons out its own way whatever it is told, so a plain row
takes its place."

#### 1.1.3 `themed()` (line 2948)

A `ContextThemeWrapper(this, lightTheme ? Theme_DeviceDefault_Light : Theme_DeviceDefault)`. Used as the
context of every `PopupMenu` (variant menu, pin menu, and popups outside this stretch) so popups follow the
light/dark look of the chosen theme.

#### 1.1.4 `field(hintRes, inputType)` - a form text box (line 2753)

`EditText`: single line, 15sp, hint `hintRes`, the given input type, text colour `TEXT`, hint colour `MUTED`,
background tint (underline) `MUTED`. Used by the server sign-in form here and by forms in other stretches.

#### 1.1.5 `confirmSignOut(labelRes, action)` - sign-out confirmation (line 2828)

Dialog: title `labelRes` (the caller's label, e.g. `R.string.server_logout`, `R.string.logout`,
`R.string.youtube_logout`, `R.string.spotify_client_change`), message `R.string.sign_out_detail` ("After
signing out, the songs and playlists this service synced to Sonora are removed from the phone."), negative
`R.string.cancel` (does nothing), positive = the same `labelRes` -> `action.run()`.

### 1.2 "Choose music libraries" dialog - `chooseLibraries(kind)` (line 2698)

For: picking which of a Jellyfin / Plex / Subsonic server's music libraries are read. Reached from the
server's action list (`serverActions`, outside this stretch) via `R.string.server_libraries` ("Choose music
libraries"), which is only offered when `MediaServer.own(kind)` (jellyfin, plex, subsonic).

Flow:

1. Status line shows `R.string.loading` ("Loading...").
2. On io: `MediaServer.libraries(this, kind)` (failure is logged as `"server libraries " + why(e)` and gives
   null) and `MediaServer.chosen(this, kind)`.
3. On main: return if `!alive`; clear the status line. If the list is null or empty -> toast
   `R.string.server_failed` ("Cannot reach the server, please check the address and the network") and stop.
4. Multi-choice dialog, title `R.string.server_libraries`. One checkbox per library, label = its `name`.
   A box starts checked when nothing was chosen before (`chosen` empty = every library) or its `id` is in
   `chosen`. Buttons: `R.string.cancel`; `R.string.save` ("Save").
5. Save: collect the ids of the checked boxes.
   - none checked -> toast `R.string.server_libraries_none` ("Choose at least one library"); nothing is saved
     (the dialog still closes, as the standard positive button does).
   - otherwise `MediaServer.choose(this, kind, ids)` is called on the main thread, **with an empty list when
     every box is checked** (empty = all). An exception -> toast `R.string.server_failed` and stop.
   - then `syncServer(kind)` (section 1.6): "The server is read again once the choice changes."

### 1.3 Server sign-in form - `serverLogin(kind)` (line 2757)

For: signing in to Jellyfin, Plex or Subsonic with an address and an account. Reached from `serverActions(kind)`
when the server is not signed in, is not a `WebAccount` kind (deezer, applemusic) and is not tidal.

Javadoc: "The server's address and the account on it. The password goes to the server once, for its token, and
is not kept."

Dialog, title `MediaServer.label(kind)` (`R.string.jellyfin` / `R.string.plex` / `R.string.subsonic`).
Content (vertical form, padding 22dp left/right, 6dp top), top to bottom:

1. Address box: hint `R.string.server_address_hint` ("Server address, such as http://192.168.1.10:8096"),
   input type text + URI variation.
2. User box: hint `R.string.server_user` ("User name"); for Plex `R.string.server_plex_user` ("Plex account
   (email; leave empty when signing in with a token)"). Input type text + no suggestions.
3. Password box: hint `R.string.server_password` ("Password"); for Plex `R.string.server_plex_password`
   ("Password, or the server's X-Plex-Token"). Input type text + password variation.
4. Note, 12sp `MUTED`, line spacing x1.2, padding 4/10/4/0 dp: `R.string.server_note` ("The password is only
   used to get a sign-in token from the server and is not stored. Subsonic also covers compatible servers such
   as Navidrome, Airsonic and Gonic."); for Plex `R.string.server_plex_note` ("An account and password sign in
   through plex.tv; with two-step verification on, add the code after the password or enter a token instead.
   The password is not stored.").

Buttons:

- Negative `R.string.cancel`.
- Neutral, **Plex only**: `R.string.plex_account` ("Plex account") -> closes this dialog and opens the Plex
  browser sign-in (`plexLogin()`, section 1.4). Comment: "Plex can also be signed in to on its own site, which
  finds the account's servers without an address."
- Positive `R.string.server_connect` ("Connect"). Its click listener is replaced after `show()` so the dialog
  stays open:
  - `where` = address trimmed, `who` = user as typed (not trimmed here), `secret` = password as typed.
  - If `where` is empty, or `secret` is empty and the kind is not `jellyfin` (Jellyfin accepts an empty
    password) -> toast `R.string.server_missing` ("Enter the server address and password"); nothing else.
  - Otherwise disable the button and set its text to `R.string.server_connecting` ("Connecting..."), then on
    io call `MediaServer.connect(this, kind, where, who, secret)`.
  - On main (return if `!alive`): on failure re-enable the button, restore `R.string.server_connect`, toast
    `R.string.server_rejected` ("Wrong account or password") when the exception message is `"rejected"`, else
    `R.string.server_failed`. On success dismiss the dialog, `showRows()`, `syncServer(kind)`.

### 1.4 Plex browser sign-in - `plexLogin()` (line 2718) and `plexUse(server)` (line 2745)

Javadoc: "Plex signs in at plex.tv in the browser, as Tidal does on its own site; the account's servers are
then found." Reached only from the neutral button of the Plex sign-in form (1.3).

Dialog, title `R.string.plex` ("Plex"). Content (padding 22/10/22/0 dp):

1. State line, 14sp `MUTED`, padding 4/8/4/8: starts as `R.string.plex_wait` ("Asking Plex for a sign-in
   code..."), becomes `R.string.plex_ready` ("Waiting for you to approve in the browser...") once the code
   is known.
2. Note, 12sp `MUTED`, line spacing x1.2, padding 4/6/4/0: `R.string.plex_note` ("\"Open Plex\" opens
   app.plex.tv in the browser. Sign in and approve there, then come back: Sonora finds the account's servers
   by itself. Your password is typed only on Plex's own page.").

Buttons: negative `R.string.cancel`; positive `R.string.plex_open` ("Open Plex"), **disabled** until the link
is known; then a click calls `openUrl(link)` and does not close the dialog. Dismissing the dialog in any way
sets an `AtomicBoolean cancelled` to true.

Work, on a **new Thread named `"sonora-plex-sign-in"`** (not the io pool, since it polls for minutes):

1. `pin = MediaServer.plexBegin()`; `link = MediaServer.plexLink(pin)`
   (`https://app.plex.tv/auth#?clientID=...&code=...&context[device][product]=Sonora`).
2. main: if `alive` and not cancelled -> state text `R.string.plex_ready`, enable the button, set its click.
3. `servers = MediaServer.plexFinish(pin, cancelled)`: polls plex.tv every 2 s until approved; throws
   `"cancelled"` when the flag is set, `"expired"` after `min(1800, max(60, pin.expires))` seconds or on
   HTTP 404.
4. An exception's message is kept as `failure` (logged as `"plex sign in failed: <class> <message only when it
   starts with HTTP , or is expired or rejected>"`).
5. main: return if `!alive` or the failure is `"cancelled"`. Dismiss the dialog. Then:
   - failure or null list -> toast `R.string.plex_expired` ("The sign-in timed out; try again") when the
     failure is `"expired"`, else `R.string.plex_failed` ("Couldn't sign in to Plex").
   - 0 servers -> toast `R.string.plex_no_server` ("This Plex account has no servers").
   - 1 server -> `plexUse(thatServer)`.
   - more -> list dialog, title `R.string.plex_pick` ("Choose a server"), one item per server `name`,
     `R.string.cancel`; picking one -> `plexUse(server)`.

`plexUse(server)`: status line `R.string.server_connecting`; on io `MediaServer.plexUse(this, server)` (keeps
the first of the server's addresses that answers; throws `"unreachable"`); on main (return if `!alive`): clear
the status line; failure -> toast `R.string.plex_unreachable` ("A server was found but could not be reached");
success -> `showRows()`, `syncServer("plex")`.

### 1.5 Tidal device-code sign-in - `tidalLogin()` (line 2787)

Javadoc: "Tidal signs in with a short code approved on its own site, as the desktop does; no password is typed
here." Reached from `serverActions("tidal")` when Tidal is not signed in.

Dialog, title `R.string.tidal` ("Tidal"). Content (padding 22/10/22/0 dp, centred horizontally):

1. Code line, full width, centred, padding 8dp top and bottom. Starts as `R.string.tidal_code_wait` ("Getting
   a sign-in code...") in 15sp `MUTED`. When the code arrives it shows `device.userCode` in **30sp, colour
   `TEXT`, Inter semibold, letter spacing 0.12**.
2. Note, 12sp `MUTED`, line spacing x1.2, padding 4/6/4/0: `R.string.tidal_note` ("\"Open Tidal\" opens
   link.tidal.com in the browser. Sign in to your Tidal account and approve this code; it finishes by itself
   once you return to Sonora. The password is only entered on Tidal's website and Sonora never sees it.").

Buttons: negative `R.string.cancel`; positive `R.string.tidal_open` ("Open Tidal"), disabled until the code is
known, then a click calls `openUrl(link)` without closing the dialog. Any dismissal sets `cancelled`.

Work, on a **new Thread named `"sonora-tidal-sign-in"`**:

1. `device = MediaServer.tidalBegin()`; `link = MediaServer.tidalLink(device)` (`verificationUriComplete`, or
   `link.tidal.com/<userCode>`, prefixed with `https://` when it has no scheme).
2. main: if `alive` and not cancelled -> show the code as above, enable the button, set its click.
3. `MediaServer.tidalFinish(this, device, cancelled)`: polls every `max(1, interval)` s (default 5), checking
   the cancel flag every 250 ms, until `expiresIn` (default 300 s); throws `"cancelled"`, `"expired"` or
   `"rejected"`; on success it stores the session itself.
4. main: return if `!alive` or failure is `"cancelled"`. Dismiss the dialog. Failure -> toast
   `R.string.tidal_expired` ("The sign-in code expired, please try again") for `"expired"`,
   `R.string.tidal_refused` ("Tidal refused this sign-in") for `"rejected"`, else `R.string.tidal_failed`
   ("Cannot reach Tidal, please check the network and try again"). Success -> `showRows()`,
   `syncServer("tidal")`.

### 1.6 Server sync - `syncServer(kind)` (line 2812)

Javadoc: "Reads every song and playlist on the server into the library, as the other services' sync does."
`kind` is one of `MediaServer.KINDS` = `applemusic, tidal, deezer, jellyfin, plex, subsonic`.

Started by: a successful sign-in (1.3, 1.4, 1.5, and activity result 993 for Deezer / Apple Music), the
server's action list item `R.string.server_sync`, pull-to-refresh, a library-choice change (1.2), a Deezer
profile switch.

1. Do nothing if `!MediaServer.ready(this, kind)` or the kind is already syncing (`serverBusy.add(kind)`
   returns false).
2. Status line: `R.string.syncing_library` ("Syncing liked songs and playlists...").
3. io: `songs = MediaServer.songs(this, kind)` then `lists = MediaServer.playlists(this, kind)`. On an
   exception: `refused = "rejected".equals(message)`; logged as `"server sync failed: <class> <message when it
   starts with HTTP >"`.
4. main: `serverBusy.remove(kind)` (always, even when not alive); return if `!alive`; clear the status line.
   - songs or lists null -> toast `R.string.web_login_expired` ("The sign-in has expired. Please sign in
     again.") when `refused` and `WebAccount.is(kind)` (deezer, applemusic); else `R.string.server_failed`.
   - success: `library.synced(kind, songs)` (main thread); `getSharedPreferences(kind + "_library", 0)`
     `.putString("playlists", lists.toString()).apply()`; `loadPlaylists()`; a long Toast
     `R.string.server_synced` ("%1$s: %2$d songs and %3$d playlists synced") with the server's label, the song
     count and the playlist count; `drawTabs()`; `showRows()`.

### 1.7 Settings page - frame, tab strip, row building blocks

#### 1.7.1 `settingsPage()` (line 2837)

Page id `"settings"`. Reached from the account menu's `R.string.settings` item (outside this stretch) and from
the "‹ Settings" crumbs of the scrobbling pages. It is drawn into the page's scrolling `rows` column like any
other page; pull-to-refresh is disabled on it (done by `drawRows`, outside).

Top to bottom:

1. Page title `R.string.settings` ("Settings") via `pageTitle` (26sp semibold `TEXT`, padding 2/14/0/6 dp).
2. Tab strip: a `HorizontalScrollView` (no scrollbar, wrap width, top margin 4dp, bottom margin 6dp) holding a
   horizontal row with 3dp padding and a `round(BG, 10)` background with a 1dp `BORDER` stroke. One tab per
   entry of `SETTING_TABS`, each 34dp high, wrap width, 13sp, centred, padding 10dp left / 12dp right, with a
   14dp glyph at the start (6dp drawable padding):

   | id (`SETTING_TABS`) | label (`SETTING_TAB_LABELS`) | glyph (`SETTING_TAB_GLYPHS`) |
   |---|---|---|
   | `general` | `R.string.settings_general` ("General") | `settings` = `R.drawable.up_settings` |
   | `appearance` | `R.string.settings_appearance` ("Appearance") | `album` = `R.drawable.up_album` |
   | `lyrics` | `R.string.lyrics` ("Lyrics") | `lyrics` = `R.drawable.up_lyrics` |
   | `playback` | `R.string.settings_playback` ("Playback") | `play` = `R.drawable.up_play` |

   Selected tab (`settingsTab`): text and glyph `TEXT`, background `round(ACTIVE, 8)`. Others: text and glyph
   `MUTED`, ripple background. Tap: `settingsTab = tab; showRows(); toTop();`.
3. The tab's content: `appearance` -> `appearanceSettings()`, `lyrics` -> `lyricSettings()`, `playback` ->
   `playbackSettings()`, anything else -> `generalSettings()`.

#### 1.7.2 Row building blocks

- `settingSection(titleRes)` (line 3267): section heading, 20sp semibold `TEXT`, padding 2/22/0/4 dp.
- `settingGroup(labelRes)` (line 3268): group label, 11sp semibold `MUTED`, padding 2/14/0/2 dp.
- `settingRow(title, detail, control, tap)` (line 3270). Javadoc: "A row: the name, and a line about it, on the
  left; the control on the right. A tap runs `tap`, if any."
  Horizontal row, centre-vertical, padding 2/10/2/10 dp, minimum height 52dp, full width. Left: a vertical
  column with weight 1 holding the title (14sp `TEXT`) and, when `detail` is non-null and non-empty, the detail
  (12sp `MUTED`, line spacing x1.2, padding top 4dp, right 10dp). Right: `control` when non-null (wrap size).
  When `tap` is non-null the whole row is clickable and focusable with a ripple and runs `tap`. After every row
  a `rule(ROW_BORDER)` line is added.
- `valueText(value)` (line 3283): a row's value, 13sp `MUTED`, 8dp left padding, gravity end + centre-vertical,
  **max width = 45 % of the shorter screen side in pixels**, max 2 lines, ellipsize at end. Javadoc: "It is
  kept to under half the narrow side of the screen and two lines: a long one took the whole row, the name
  beside it wrapped a letter to the line, and the row grew a screen tall."
- `valueChevron(value)` (line 3289): `valueText` plus `R.drawable.up_forward` (14dp, `MUTED`) at the end, 6dp
  drawable padding.
- `valueIcon(iconRes)` (line 2908): empty `valueText` with the icon (16dp, `MUTED`) at the end.
- `valueLink(value)` (line 2909): `valueText(value)` with `R.drawable.up_external` (16dp, `MUTED`) at the end,
  8dp drawable padding.
- `toggleSwitch(on, change)` (line 3290): a platform `Switch`, initial state `on`. Thumb tint: checked
  `PRIMARY`, unchecked `MUTED`. Track tint: checked `PRIMARY` at alpha 0x66, unchecked `MUTED_BG`. Every
  change calls `change.accept(newValue)`.
- `segmented(labels[], selected, pick)` (line 3298). Javadoc: "The desktop's segmented choice: a few words side
  by side, the chosen one lit." A horizontal box, 2dp padding, background `round(BG, 8)` with a 1dp `BORDER`
  stroke. Each part: 12sp, 28dp high, wrap width, padding 9dp left/right, centred. Selected: `TEXT` on
  `round(ACTIVE, 6)`; others: `MUTED`, no background. Tapping a part recolours all parts in place (no page
  redraw) and calls `pick.accept(index)` - also when the already-selected part is tapped.
- `stepper(value, less, more)` (line 3307): `[−] value [+]`, centre-vertical. The two buttons are 28x28dp
  circles (`round(BG, 999)` with a 1dp `BORDER` stroke) showing "−" (U+2212) and "+" in 14sp `TEXT`; the value
  between them is 13sp `TEXT`, centred, 52dp wide. Buttons run `less` / `more`.

### 1.8 Settings > General - `generalSettings()` (line 2854)

Top to bottom (S = section heading, G = group label, R = row):

- S `R.string.service_providers` ("Service providers")
- G `R.string.library` ("Library")
- R `R.string.streaming_services` ("Streaming services"), no detail. Control: `serviceMarks()` (outside this
  stretch: nine 17dp brand marks - youtube, spotify, applemusic, tidal, deezer, jellyfin, plex, subsonic,
  local - in brand colour when signed in, `MUTED` at 45 % alpha when not, then a 14dp `up_forward`). Tap:
  `open("accounts")`.
  (The method also builds a list `signed` of the signed-in services' names - YouTube when `youtube.ready`,
  Spotify when `account.ready`, each ready `MediaServer` kind - but never shows or uses it.)
- R `R.string.music_folder` ("Music folder"), detail `R.string.music_folder_detail` ("Scan the phone's music,
  or pick files to import"). Control: `valueChevron(getString(R.string.song_count, n))` ("%1$d songs") where n
  = number of tracks in `library.all()` whose `source` is `"local"`. Tap: `localActions()` (outside).
- R `R.string.scrobbling` ("Scrobbling"), no detail. Control: `valueChevron` of the linked services' names
  (`scrobbleName(service)` for each `Scrobbler.SERVICES` entry with `Scrobbler.linked(this, service)`) joined
  with `" · "`, or `R.string.scrobble_not_connected` ("Not connected") when none. Tap: `open("scrobbling")`.
- S `R.string.settings_general` ("General")
- G `R.string.language` ("Language")
- R `R.string.language`, no detail. Control: `valueChevron(languageName(language()))`. Tap:
  `languageActions()` (outside).
- G `R.string.startup` ("Startup")
- R `R.string.open_on_start` ("Open on startup"), no detail, not tappable. Control: `segmented` with
  `R.string.home` ("Home") and `R.string.start_last` ("Last page"); selected = 1 when
  `view().getString("start_page","home")` is `"last"`, else 0. Pick: `view().edit().putString("start_page",
  pick==1 ? "last" : "home").apply()`.
- G `R.string.now_playing` ("Now playing")
- R `R.string.wave_live` ("Audio capture"), detail `R.string.wave_live_detail` ("Dynamic audio moves with the
  music"). Control: `toggleSwitch(waveLive(), this::setWaveLive)`. `waveLive()` (outside) = pref `wave_live`
  is true AND the `RECORD_AUDIO` permission is granted. `setWaveLive` is in section 1.13.6.
- S `R.string.about_title` ("About")
- Brand line (horizontal, centre-vertical, padding 0/6/0/10 dp): `R.drawable.ic_sonora` at 60x60dp, then the
  literal text "Sonora" in 22sp semibold `TEXT` with 16dp left padding.
- G `R.string.updates` ("Updates")
- R title = `"Sonora " + versionName` (from `getPackageManager().getPackageInfo(getPackageName(),0)`, empty on
  failure), detail `R.string.update_check` ("Check for updates"), control `valueChevron("")`. Tap:
  `checkUpdate(true)` (outside).
- R `R.string.update_auto` ("Check for updates automatically"), no detail. Control:
  `toggleSwitch(updatesAuto(), on -> view().edit().putBoolean("update_auto", on).apply())`.
- R `R.string.update_preview` ("Preview versions"), detail `R.string.update_preview_detail` ("Also offer
  versions handed out for testing before they are released. They may have more faults."). Control:
  `toggleSwitch(updatePreviews(), on -> view().edit().putBoolean("update_preview", on).apply())`.
- G `R.string.project` ("Project")
- R `R.string.license` ("License"), control `valueLink(getString(R.string.license_value))` ("GPL-3.0 or
  later"). Tap: `openUrl(LICENSE_URL)`.
- Comment: "Sonora itself, then this Android port of it, each under its address."
- R `R.string.source_code` ("Source code"), detail literal `"github.com/sonorahq/sonora"`, control
  `valueIcon(R.drawable.up_external)`. Tap: `openUrl(SOURCE_URL)`.
- R `R.string.source_code_port` ("Android port source code"), detail literal
  `"github.com/77KiD/sonora-android-port"`, control `valueIcon(R.drawable.up_external)`. Tap:
  `openUrl(PORT_URL)`.
- R `R.string.copy_sync_diagnostics` ("Copy sync diagnostics"), control `valueChevron("")`. Tap:
  `SyncDiagnostics.copy(this)` (copies a JSON report to the clipboard and shows the long toast
  `R.string.sync_diagnostics_copied`).
- G `R.string.team` ("Team")
- Team line (horizontal, padding 0/10/0/6 dp): one equal-width (weight 1) cell per login in `TEAM` =
  `nolight132, zxsleebu, fx-got, Makakashan, imizgun`. Each cell, centred: a 44x44dp circular picture
  (`CENTER_CROP`, background `round(MUTED_BG, 999)`, clipped to the outline) loaded with
  `Artwork.url(this, face, "https://avatars.githubusercontent.com/" + login + "?s=128", io)`; under it the
  login in 11sp `TEXT`, single line, ellipsize at end, centred, 6dp top padding. The cell has a ripple,
  content description = the login, tap: `openUrl("https://github.com/" + login)`.
- `R.string.other_contributors` ("and 104 other contributors"), 12sp `MUTED`, centred, full width, padding
  0/10/0/4. Tap: `openUrl(CONTRIBUTORS_URL)`.
- `R.string.ai_notice` ("See how we use AI in development"), 12sp `MUTED`, centred in a full-width line,
  padding 0/8/0/12, with `R.drawable.up_external` (13dp, `MUTED`) at the end, 6dp drawable padding. Tap:
  `openUrl(AI_URL)`.
- `rule(ROW_BORDER)`.
- `R.string.copyright` ("Copyright (c) 2026 Sonora contributors. Sonora comes with no warranty. This is free
  software, and you may redistribute it under the terms of the GNU General Public License, version 3 or later.
  Sonora is an unofficial client."), 11sp `MUTED`, line spacing x1.3, padding 2/12/2/12.

`openUrl(url)` (line 2907): `startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)))`; any exception ->
toast `R.string.open_link_failed` ("Cannot open the link").

### 1.9 Settings > Appearance and themes

#### 1.9.1 `applyPalette()` (line 2914), `themeId()` (2912), `themeColor(key)` (2923)

Javadoc: "Reads the chosen theme's colours into the fields every view is drawn with, and paints the window and
its bars." Called first thing in `onCreate` and from `chooseTheme`.

- `themeId()` = `view().getString("theme", Themes.SYSTEM)` (`"system"`).
- `palette = Themes.palette(this, themeId())` (a `Map<String,Integer>`; for `"dark"` / `"light"` the app's own
  `up_<key>` colour resources in night / day; for `"system"` or an unknown id the one matching the phone; for
  a theme file its colours laid over the dark base).
- `themeColor(key)` = the palette entry, or `Color.GRAY` when missing.
- Field mapping:

  | field | palette key |
  |---|---|
  | `BG` | `background` |
  | `CARD` | `secondary` |
  | `TEXT` | `foreground` |
  | `MUTED` | `muted_foreground` |
  | `PRIMARY` | `primary` |
  | `ON_PRIMARY` | `primary_foreground` |
  | `BORDER` | `title_bar_border` |
  | `ACTIVE` | `sidebar_accent` |
  | `SIDEBAR` | `sidebar` |
  | `ROW_ACTIVE` | `table_active` |
  | `ROW_BORDER` | `table_row_border` |
  | `MUTED_BG` | `muted` |
  | `PROGRESS` | `progress_bar` |

- `lightTheme = Themes.light(BG)` (lightness `(max(r,g,b)+min(r,g,b))/510 >= 0.5`).
- Window: `getDecorView()` is forced to exist, window background = `ColorDrawable(BG)`, status bar colour =
  `BG`, navigation bar colour = `BG`.
- Bar icon contrast: API >= 30: `getInsetsController().setSystemBarsAppearance(lightTheme ? flags : 0, flags)`
  with `flags = APPEARANCE_LIGHT_STATUS_BARS | APPEARANCE_LIGHT_NAVIGATION_BARS` (skipped when the controller
  is null). Below API 30: set or clear `SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR`
  on the decor view's system UI visibility.

#### 1.9.2 `appearanceSettings()` (line 3098)

- S `R.string.settings_appearance` ("Appearance")
- G `R.string.theme` ("Theme")
- The theme strip (1.9.3).
- R `R.string.explore_themes` ("Explore community themes"), detail `R.string.explore_themes_detail` ("Install
  themes others shared on sonorahq.org; long-press an installed theme to delete it"), control
  `valueIcon(R.drawable.up_external)`. Tap: `exploreThemes()` (1.10).
- G `R.string.landscape_layout` ("Landscape layout")
- R `R.string.show_sidebar` ("Show sidebar"), detail `R.string.landscape_only` ("The library screen when the
  phone is held sideways"). Control: `toggleSwitch(sideOpen(), on -> { view().edit().putBoolean("side_open",
  on).apply(); if (sideScroll != null) sideScroll.setVisibility(on ? VISIBLE : GONE); })`. (`sideOpen()` =
  pref `side_open`, default true. `sideScroll` is the landscape sidebar's ScrollView, null in portrait. Unlike
  the title-bar sidebar button this does not redraw the page.)
- R `R.string.show_queue_panel` ("Show queue"), detail `R.string.landscape_only`. Control:
  `toggleSwitch(queueOpen(), on -> { if (on != queueOpen()) main.post(this::toggleQueue); })`.
  (`queueOpen()` = pref `queue_open`, default true. `toggleQueue()` (outside) flips the pref and, in
  landscape, shows/hides the queue panel, moves the video, redraws the page and the player.)
- S `R.string.now_playing` ("Now playing")
- G `R.string.backdrop` ("Background")
- R `R.string.backdrop_ambient` ("Ambient background"), detail `R.string.backdrop_detail` ("Use the blurred
  cover as the full-screen player's background"). Control: `toggleSwitch(backdropOn(), on ->
  view().edit().putBoolean("backdrop", on).apply())`.
- R `R.string.visualizer` ("Visualizer"), no detail. Control: `segmented` [`R.string.wave` ("Waveform"),
  `R.string.off` ("Off")], selected 0 when `waveOn()` else 1. Pick: `view().edit().putBoolean("wave",
  pick==0).apply(); main.post(this::showRows);`.
- G `R.string.controls` ("Controls")
- R `R.string.hide_controls` ("Hide controls"), detail `R.string.hide_controls_detail` ("While playing in cover
  view, controls tuck away after 5 seconds without a touch"). Control: `segmented` [`R.string.hide_auto`
  ("Automatic"), `R.string.hide_never` ("Never")], selected 0 when `idleHide()` else 1. Pick:
  `putBoolean("idle_hide", pick==0)`.
- R `R.string.default_view` ("Default view"), no detail. Control: `segmented` [`R.string.cover_view`
  ("Cover"), `R.string.lyrics` ("Lyrics"), `R.string.queue` ("Queue")], selected = index of `wideMode()` in
  `WIDE_MODES` = `{"cover","lyrics","queue"}` (`wideMode()` = pref `wide_mode`, default and fallback
  `"queue"`). Pick: `putString("wide_mode", WIDE_MODES[pick])`.

#### 1.9.3 Theme strip - `themeStrip()` (line 2969), `themeCard(...)` (2996), `preferred(family)` (2962)

Javadoc: "The desktop's theme cards: System, Dark and Light, the bundled themes, the installed ones, then a way
to more."

A full-width `HorizontalScrollView` (no scrollbar, `clipToPadding=false`) holding a horizontal line with
padding 0/8/8/4 dp. Cards left to right, each with a 12dp right margin:

1. **System**: label `R.string.theme_system` ("System"); miniature with two palettes - `[dark, light]` when the
   phone is in dark mode, else `[light, dark]` (`Themes.base(this, true/false)`); selected when `themeId()` is
   `Themes.SYSTEM`; tap `chooseTheme(Themes.SYSTEM)`.
2. **Dark**: `R.string.theme_dark` ("Dark"); palette `[dark]`; selected when `Themes.DARK`; tap
   `chooseTheme(Themes.DARK)`.
3. **Light**: `R.string.theme_light` ("Light"); palette `[light]`; selected when `Themes.LIGHT`; tap
   `chooseTheme(Themes.LIGHT)`.
4. One card per family of `Themes.catalog(Themes.all(this))` (bundled families first in the fixed desktop
   order - catppuccin latte/frappe/macchiato/mocha, rose-pine main/moon/dawn, gruvbox dark/dark-hard/light/
   light-hard, solarized dark/light, nord, dracula - then the user's installed families sorted by lower-cased
   name):
   - miniature palettes = `Themes.palette(this, v)` of the family's first `min(4, n)` variants;
   - `shown = preferred(family)`; `selected = family.variant(themeId()) != null`;
   - label = `shown.title`, plus `"  ⌄"` (two spaces and U+2304) when the family has more than one variant;
   - tap on the card: if it is selected and has more than one variant -> the variant menu (1.9.4); otherwise
     `chooseTheme(shown.id)`;
   - tap on the **name** under the miniature (only when more than one variant): always the variant menu;
   - long-press on the card (only when the family is **not bundled**): `deleteTheme(family)` (1.9.5).
5. Last, the "more" card: a 132x84dp box showing "+" in 26sp `MUTED`, centred, background `round(CARD, 10)`
   with a **dashed** 1dp `BORDER` stroke (dash 4dp, gap 3dp); under it `R.string.explore_themes` in 12sp
   `MUTED`, centred, 132dp wide, 8dp top padding. Tap: `exploreThemes()`. Comment: "The last card opens the
   community themes, where the desktop's opens its themes folder."

After the strip is added, it scrolls itself (posted) so the selected card sits 40dp from the left edge:
`strip.scrollTo(max(0, selectedCard.getLeft() - dp(40)), 0)`.

`themeCard(line, label, palettes, selected, pick, variants, remove, chosen)`: a vertical, horizontally centred
card: a `ThemeMini(palettes, selected)` 132x84dp; a name 12sp, 132dp wide, centred, single line, ellipsize at
end, 8dp top padding, `TEXT` + semibold when selected, else `MUTED`. Card: clickable, focusable, content
description = label, click -> `pick`. If `variants != null` the name's click -> `variants`. If
`remove != null` a long-click -> `remove` (consumed). Returns the card when selected, else the `chosen`
passed in (this is how `themeStrip` remembers the selected card).

`preferred(family)` - Javadoc: "The variant of a family to choose: the one in use, else the one matching the
phone's light or dark look." Order: the variant whose id equals `themeId()`; else the first variant with
`v.light(this) != Themes.systemDark(this)`; else the first variant.

`ThemeMini` (line 3019) - Javadoc: "A miniature of the app in a theme's colours: sidebar, title, covers and the
player bar. A family shows one slice per variant." A custom-drawn View, not important for accessibility
(`IMPORTANT_FOR_ACCESSIBILITY_NO`). Drawing, for width w and height h:

- Clip to a rounded rectangle, radius 10dp. With n palettes, the i-th vertical slice
  `[w*i/n, w*(i+1)/n]` shows the same mock-up drawn in palette i.
- Mock-up (`mock`), colours by palette key (missing key = `Color.GRAY`):
  - fill `background`;
  - sidebar: rectangle x 0..0.26w, full height, `sidebar`;
  - three sidebar lines in `muted_foreground` at alpha 0x99, each 3dp high with fully rounded ends, at
    x = 0.05w: y = 0.14h width 0.14w; y = 0.25h width 0.10w; y = 0.36h width 0.10w;
  - title line: x = 0.32w, y = 0.14h, width 0.22w, 3dp high, opaque `muted_foreground`;
  - three cover tiles: side 0.30h, gap 5dp, top y = 0.30h, starting x = 0.32w, corner radius 3dp, colours
    `primary`, `muted`, `muted`;
  - player bar: x = 0.32w, y = 0.72h, width `w - 0.32w - 0.05w`, height 0.14h, fully rounded, `secondary`;
  - a `primary` dot of radius `0.22 * 0.14h` centred at (`0.32w + 0.07h + 3dp`, `0.72h + 0.07h`).
- Border on top: a rounded rectangle (radius 10dp) stroked 2dp in `TEXT` when selected, 1dp in `BORDER`
  otherwise (inset by half the stroke).

#### 1.9.4 Variant menu - `chooseVariant(family, anchor)` (line 3008)

Javadoc: "A family's variants in a menu under its card, as the desktop's arrow opens them." `anchor` is the
strip's card line. The method looks through the line's children for one whose content description starts with
`preferred(family).title` (the last such child wins) and anchors a `PopupMenu(themed(), card)` there (on the
whole line when none is found). Items: one per variant, text = the variant's `title`, checkable, checked when
its id equals `themeId()`. Choosing an item -> `chooseTheme(variant.id)`.

#### 1.9.5 Delete theme - `deleteTheme(family)` (line 3014)

Dialog: title `R.string.theme_delete` ("Delete theme"), message `R.string.theme_delete_detail` ("Delete
\"%1$s\"? It has to be installed from community themes again to use it later.") with `family.name`, negative
`R.string.cancel`, positive `R.string.theme_delete` -> `inUse = family.variant(themeId()) != null;
Themes.remove(this, family);` then `chooseTheme(Themes.SYSTEM)` when it was in use, else `showRows()`.

#### 1.9.6 `chooseTheme(id)` (line 2956) and `rebuild()` (line 2950)

`chooseTheme` - Javadoc: "Switches to a theme, the way choosing its card does, and paints everything again with
it."

1. If the portrait full-screen player dialog is open (`nowPlaying != null`): take it, set `nowPlaying = null`,
   `clearPlayer()`, dismiss it. Else if the landscape full-screen player is up (`wide != null`):
   `frame.removeView(wide); clearPlayer();`. (The player is not reopened afterwards.)
2. `view().edit().putString("theme", id).apply(); applyPalette(); rebuild();`

`rebuild()` - Javadoc: "Builds the window again, as for a turn of the phone, keeping the page and where it was
scrolled to." Steps: remember `scroll.getScrollY()` (0 when there is no scroll view yet); `highlighted = ""`;
`buildLayout()`; `systemBars(!landscape)`; `root.requestApplyInsets()`; `drawTabs()`; `drawActions()`;
`showRows()`; `updatePlayer()`; then post `scroll.scrollTo(0, y)`. Also called by `onConfigurationChanged`
(outside) when the orientation changes.

### 1.10 Community themes browser - `exploreThemes()` (line 3047), `route(uri)` (line 3074)

Javadoc: "The community themes page inside Sonora; its install buttons are theme links, which Sonora takes
itself." Reached from the "+" card of the theme strip and from the `R.string.explore_themes` row. Only one can
be open: if `themeBrowser != null` the call does nothing.

A full-screen `Dialog` with theme `Theme_DeviceDefault_Light_NoActionBar` (light theme) or
`Theme_DeviceDefault_NoActionBar`. Content: a vertical box with background `BG`, padded by the window insets
(API >= 30: left/top/right/bottom of `systemBars | displayCutout`; below: the system window insets). Top to
bottom:

1. Top bar, 52dp high, centre-vertical, padding 6dp left/right:
   - close button: `icon("close", R.string.close_video, browser::dismiss)` (`R.drawable.up_close`; the content
     description is "Close video");
   - title `R.string.community_themes` ("Community themes"), 15sp semibold `TEXT`, 6dp left padding, weight 1;
   - `icon("external", R.string.open_in_browser, ...)` (`R.drawable.up_external`, "Open in browser") ->
     `openUrl(THEMES_URL)`.
2. `rule(BORDER)`.
3. Loading bar: a horizontal indeterminate `ProgressBar`, 3dp high, full width, tinted `PRIMARY`. Hidden
   (`GONE`) on the first `onPageFinished`; it never comes back.
4. A `WebView` filling the rest: JavaScript enabled, DOM storage enabled, background `BG`. Its
   `WebViewClient.shouldOverrideUrlLoading(view, request)` returns `route(request.getUrl())`.

Window: laid out match-parent both ways; status and navigation bar colours `BG`; on API >= 30 the light-bar
appearance flags follow `lightTheme`. Then `web.loadUrl(THEMES_URL)` (`https://sonorahq.org/themes`).

On dismiss (close button, system Back, or after an install): `web.stopLoading(); web.destroy();` and
`themeBrowser = null` (only if it is still this dialog). There is no Back-key handling of the WebView's own
history: Back closes the dialog. There is no error page handling.

`route(address)` - Javadoc: "Theme links install here; the site's own pages stay in the panel; anything else
opens in the browser."

- `Themes.isLink(text)` (the text starts with `sonora://theme/`, case-insensitive) -> `offerTheme(text)`;
  return true (the WebView does not navigate).
- scheme is exactly `https` and the lower-cased host is `sonorahq.org` or ends with `.sonorahq.org` -> return
  false (the WebView loads it).
- anything else -> `openUrl(text)`; return true.

### 1.11 Theme install dialog - `offerTheme(link)` (line 3082)

Javadoc: "Shows what a theme link carries, with a preview, and installs and applies it on a yes, as the desktop
asks." Reached from `route` (a link tapped in the browser) and from `handleIntent` (outside) when the activity
is opened with a `sonora://theme/...` data URI (manifest intent filter: scheme `sonora`, host `theme`).

1. `offer = Themes.readLink(link)`. Any exception (too long - over 16 KiB, not base64url, bad JSON, unknown
   fields, wrong version, bad colours, more than 8 variants, ...) -> log `"theme link refused: ..."`, toast
   `R.string.theme_link_invalid` ("This theme link is invalid or damaged"), stop.
2. Dialog content (vertical, padding 22/12/22/4 dp):
   - a `ThemeMini` of the first `min(4, n)` variants' palettes, not selected, full width x 120dp;
   - `R.string.theme_by` ("By %1$s") with the first variant's `author`, 13sp `MUTED`, 12dp top padding;
   - only when there is more than one variant: `R.string.theme_variants` ("%1$d variants: %2$s") with the
     count and the variants' `name`s joined with `"、"` (U+3001), 13sp `MUTED`, 6dp top padding.
3. Title: `R.string.theme_install_title` ("Install the \"%1$s\" theme?") with `name` = the family name when
   there is more than one variant, else the single variant's `title`.
4. Buttons: `R.string.cancel`; `R.string.theme_install` ("Install and apply") ->
   `id = Themes.install(this, offer, !Themes.systemDark(this))` (writes the file(s), returns the id of the
   variant matching the phone's light/dark look, else the first); dismiss `themeBrowser` when it is open;
   `chooseTheme(id)`; short Toast `R.string.theme_installed` ("\"%1$s\" installed and applied") with `name`.
   An exception -> log, toast `R.string.theme_install_failed` ("Cannot install this theme").

All of this runs on the main thread.

### 1.12 Settings > Lyrics - `lyricSettings()` (line 3114)

- S `R.string.lyrics` ("Lyrics")
- G `R.string.display` ("Display")
- R `R.string.lyric_follow` ("Scroll lyrics automatically"): `toggleSwitch(view().getBoolean("lyric_follow",
  true), on -> putBoolean("lyric_follow", on))`.
- R `R.string.lyric_tap` ("Tap a lyric line to play from it"): `toggleSwitch(view().getBoolean("lyric_tap",
  true), on -> putBoolean("lyric_tap", on))`.
- R `R.string.karaoke_lyrics` ("Karaoke"), detail `R.string.karaoke_lyrics_detail` ("Highlight lyrics word by
  word when timing is available"): `toggleSwitch(karaokeOn(), on -> { putBoolean("karaoke_lyrics", on);
  lyricsChanged(); })` (`karaokeOn()` default true).
- R `R.string.lyric_catalogues` ("Lyrics from other services"), detail `R.string.lyric_catalogues_detail`
  ("Look songs up on LRCLIB, lrc.red, Kugou, NetEase and YouTube Music, which then see what you play. Turned
  off, lyrics only come from the file itself, your own server or YouTube."), control
  `valueChevron(lyricServiceSummary())`. Tap: `chooseLyricServices()` (outside this stretch).
- R `R.string.lyric_size` ("Now playing text size"): `stepper(scale + "%", () -> setLyricScale(scale - 10),
  () -> setLyricScale(scale + 10))` with `scale = lyricScale()`. `setLyricScale` clamps to 70..150, stores
  `lyric_scale` and calls `showRows()` (the row shows the new value; at a limit a press changes nothing).
- R `R.string.romanized_lyrics` ("Romanized lyrics"), detail `R.string.romanized_lyrics_detail` ("Show locally
  generated pronunciation for selected writing systems"): `toggleSwitch(romanizedOn(), on -> {
  putBoolean("romanized_lyrics", on); lyricsChanged(); main.post(this::showRows); })`.
- Only while `romanizedOn()`: R `R.string.romanization_scripts` ("Writing systems"), control
  `valueChevron(scriptSummary())`. Tap: `chooseScripts()`.
- R `R.string.traditional_lyrics` ("Show Simplified Chinese lyrics in Traditional characters"):
  `toggleSwitch(traditionalLyrics(), on -> { putBoolean("traditional_lyrics", on); lyricsChanged(); })`.
- G `R.string.source_label` ("Source")
- R `R.string.lyric_source` ("Lyrics source"), detail `R.string.lyric_source_detail` ("Spotify songs use
  Spotify's lyrics; other songs use LRCLIB, then lrc.red, Kugou and NetEase, then YouTube Music"); no control,
  not tappable (information only).

`scriptSummary()` (line 3142): the names (`SCRIPT_NAMES`) of the chosen scripts in `SCRIPTS` order joined
with `", "`, or `R.string.off` ("Off") when none.

`chooseScripts()` (line 3147): multi-choice dialog, title `R.string.romanization_scripts`; one checkbox per
`SCRIPTS` entry, labelled by `SCRIPT_NAMES`:

| id | label |
|---|---|
| `japanese` | `R.string.script_japanese` ("Japanese") |
| `chinese` | `R.string.script_chinese` ("Chinese") |
| `korean` | `R.string.script_korean` ("Korean") |
| `cyrillic` | `R.string.script_cyrillic` ("Cyrillic") |
| `greek` | `R.string.script_greek` ("Greek") |
| `arabic` | `R.string.script_arabic` ("Arabic") |
| `other` | `R.string.script_other` ("Other writing systems") |

Checked = in `romanizedScripts()`. Buttons `R.string.cancel`; `R.string.save` ->
`view().edit().putStringSet("romanized_scripts", picked).apply(); lyricsChanged();` and `showRows()` when the
page is still `settings`. An empty selection is allowed and saved.

### 1.13 Settings > Playback - `playbackSettings()` (line 3174) and its choosers

- S `R.string.settings_playback` ("Playback")
- G `R.string.settings_playback` (the same string again as the group label)
- R `R.string.sleep_timer` ("Sleep timer"), detail `R.string.sleep_timer_detail` ("Pause playback when time is
  up"). Control: `valueChevron` of `R.string.off` when `left == 0`, else `R.string.sleep_left` ("%1$d minutes
  left") where `left = PlaybackService.sleepAt == 0 ? 0 : max(1, (sleepAt - SystemClock.elapsedRealtime() +
  59_999) / 60_000)` (minutes rounded up, at least 1). Tap: `chooseSleep()`.
- R `R.string.keep_awake` ("Keep the screen on while playing"), detail `R.string.keep_awake_detail` ("The
  screen stays on while the full-screen player is open and playing"): `toggleSwitch(keepAwake(), on ->
  putBoolean("keep_awake", on))`.
- R `R.string.stream_quality` ("Streaming quality"), detail `R.string.stream_quality_detail` ("Adjusts the
  quality music plays at"). Control: `valueChevron` of the `QUALITY_LABELS` entry for
  `MediaServer.hiRes(this) ? "hires" : YouTubeAudio.quality(this)` (index in `QUALITIES`, floor 0). Tap:
  `chooseQuality()`.
- Only when `MediaServer.ready(this,"jellyfin") || MediaServer.ready(this,"subsonic")`:
  R `R.string.server_format` ("Server transcoding format"), detail `R.string.server_format_detail` ("The format
  Jellyfin and Subsonic send songs in; Plex always sends the original file"). Control: `valueChevron` of
  `formatNames()[index of MediaServer.format(this) in FORMATS, floor 0]`. Tap: `chooseFormat()`.
- Only when `Tuning.available()` (API >= 28): R `R.string.equalizer` ("Equalizer"), detail
  `R.string.equalizer_detail` ("Shapes the sound with ten bands or a preset"). Control: `valueChevron` of
  `R.string.off` when `!Tuning.on(this)`; else `R.string.equalizer_custom` ("Custom") when
  `Tuning.presetOf(Tuning.gains(this)) < 0`; else that preset's `EQ_PRESETS` label. Tap: `chooseEqualizer()`.
- R `R.string.show_video` ("Show the YouTube video"), detail `R.string.show_video_detail` ("When off, YouTube
  songs download and play sound only without loading the video, which saves data and battery, and songs you
  heard before need no new download"): `toggleSwitch(videoShown(), on -> { putBoolean("show_video", on);
  PlaybackService.videoMode(); showVideo(); })`.
- R `R.string.sponsorblock` ("SponsorBlock"), detail `R.string.sponsorblock_detail` ("Uses SponsorBlock to skip
  community-marked sponsors, self-promotion and non-music sections on YouTube Music"):
  `toggleSwitch(SponsorBlock.on(this), on -> putBoolean("sponsorblock", on))`.
- G `R.string.settings_storage` ("Downloads and cache")
- R `R.string.downloads` ("Downloaded"), detail `R.string.downloads_detail` ("Songs kept on this phone to play
  with no network."), control `valueChevron(Offline.size(Offline.bytes(this)))`. Tap: `open("downloads")`.
- R `R.string.download_wifi` ("Download on Wi-Fi only"), detail `R.string.download_wifi_detail` ("A download is
  not started while the phone is on mobile data."): `toggleSwitch(view().getBoolean("download_wifi", false),
  on -> putBoolean("download_wifi", on))`.
- R `R.string.cache_limit` ("Audio cache size"), detail `R.string.cache_limit_detail` ("YouTube songs you
  played are kept so they need not be fetched again; the oldest are dropped past this size. Downloads do not
  count."), control `valueChevron(Offline.size(YouTubeAudio.limit(this) * 1048576L))`. Tap:
  `chooseCacheLimit()` (outside).
- R `R.string.cache_clear` ("Clear audio cache"), detail `R.string.cache_clear_detail` ("Removes the kept audio
  of played songs. Downloaded songs stay."), control `valueChevron(Offline.size(YouTubeAudio.cached(this)))`.
  Tap: `clearCache()` (outside).

`Offline.size(bytes)` formats as `"%.1f GB"` from 1 GiB, `"<n> MB"` (whole) from 10 MiB, else `"%.1f MB"`.

#### 1.13.1 `chooseSleep()` (line 3249)

List dialog, title `R.string.sleep_timer`, items for minutes `{0, 15, 30, 45, 60, 90}`: 0 -> `R.string.off`,
others -> `R.string.minutes_n` ("%1$d minutes"). `R.string.cancel`. Picking an item:

- minutes > 0 and `PlaybackService.current == null` -> toast `R.string.sleep_nothing` ("No song is playing
  right now"); nothing set.
- else `PlaybackService.sleep(minutes)` (0 clears the timer), then **200 ms later** on main: `showRows()` if
  `alive` and the page is `settings` (the service sets `sleepAt` on its own handler, so the row is redrawn a
  moment later).

#### 1.13.2 `chooseQuality()` (line 3202)

Single-choice dialog, title `R.string.stream_quality`, `R.string.cancel`. Items in `QUALITIES` order:

| stored value | label |
|---|---|
| `hires` | `R.string.quality_hires` ("Hi-Res (Tidal only)") |
| `lossless` | `R.string.quality_lossless` ("Lossless") |
| `high` | `R.string.quality_high` ("High") |
| `normal` | `R.string.quality_normal` ("Normal") |
| `low` | `R.string.quality_low` ("Data saver") |

Checked item: same rule as the row (hires when `MediaServer.hiRes`, else `YouTubeAudio.quality`). Picking:
`view().edit().putString("stream_quality", QUALITIES[which]).apply()`, dismiss, `showRows()` when the page is
`settings`.

#### 1.13.3 `chooseFormat()` (line 3195), `formatNames()` (3194)

Single-choice dialog, title `R.string.server_format`, `R.string.cancel`. Items in `FORMATS` order:
`auto` = `R.string.format_auto` ("Automatic"), `original` = `R.string.format_original` ("Original file (no
transcoding)"), `mp3` = literal "MP3", `aac` = literal "AAC", `opus` = literal "Opus". Checked = index of
`MediaServer.format(this)` (floor 0). Picking: `putString("server_format", FORMATS[which])`, dismiss,
`showRows()` when the page is `settings`.

#### 1.13.4 `chooseEqualizer()` (line 3212), `decibels(gain)` (3210)

Javadoc: "The equalizer: the desktop's presets and its ten bands, heard as they are moved."

Dialog, title `R.string.equalizer`, one button `R.string.close` ("Close"). Its widgets are plain platform
widgets created with the dialog builder's own context (they take the dialog theme's colours, not the app
palette). Content: a `ScrollView` holding a vertical box (padding 22/8/22/0 dp):

1. `Switch`, text `R.string.equalizer_on` ("Use the equalizer"), 16sp, full width, 48dp high, checked =
   `Tuning.on(this)`. Change: `on[0] = value; Tuning.set(this, value, gains)`.
2. Preset `Button` (not all-caps, full width): text `R.string.equalizer_preset` ("Preset: %1$s") with the name
   of `Tuning.presetOf(gains)` (`EQ_PRESETS[which]`), or `R.string.equalizer_custom` when -1. Tap: a list
   dialog, title `R.string.equalizer`, `R.string.cancel`, the 12 presets in this order (index = preset
   number): `R.string.eq_flat` ("Flat"), `eq_bass_boost` ("Bass boost"), `eq_bass_reducer` ("Bass reducer"),
   `eq_treble_boost` ("Treble boost"), `eq_vocal` ("Vocal"), `eq_rock` ("Rock"), `eq_pop` ("Pop"), `eq_jazz`
   ("Jazz"), `eq_classical` ("Classical"), `eq_electronic` ("Electronic"), `eq_acoustic` ("Acoustic"),
   `eq_loudness` ("Loudness"). Picking one: `curve = Tuning.preset(which)`; every band's gain, slider and
   level label are set from it; the preset button is renamed; `Tuning.set(this, on[0], gains)`.
3. Ten band rows, each 40dp high, centre-vertical: a name label 34dp wide (`Tuning.BANDS` =
   31.25, 62.5, 125, 250, 500, 1000, 2000, 4000, 8000, 16000 Hz shown as `round(hz)` below 1000 - "31", "63",
   "125", "250", "500" - and `round(hz/1000) + "k"` from 1000 - "1k" ... "16k"); a `SeekBar` (weight 1) with
   `max = round(Tuning.RANGE * 4)` = 48 and `progress = round((gain + 12) * 2)` (0.5 dB steps over -12..+12
   dB), content description `"<name> Hz"`; a level label 62dp wide, right-aligned, `decibels(gain)` =
   `String.format(Locale.ROOT, "%+.1f dB", gain)` with exactly-zero forced to `0f` (so "+0.0 dB", never
   "-0.0 dB"). On a **user** drag (`fromUser` only): `gains[band] = progress / 2f - 12`, update the level
   label, rename the preset button, `Tuning.set(MainActivity.this, on[0], gains)` - the change is stored and
   heard immediately, on every step.
4. Note: `R.string.equalizer_note` ("Shapes what Sonora itself plays. Spotify, which its own app plays, and a
   YouTube song shown as a video are not changed."), 12sp, alpha 0.7, padding 0/8/0/4.

On dismiss: `showRows()` if `alive` and the page is `settings` (to refresh the row's value). There is no
cancel/undo: every change was already saved.

#### 1.13.5 Small preference readers

`backdropOn()` (3257) = `view().getBoolean("backdrop", true)`; `waveOn()` (3258) = `getBoolean("wave", true)`;
`idleHide()` (3259) = `getBoolean("idle_hide", true)`; `keepAwake()` (3260) = `getBoolean("keep_awake",
false)`; `lyricScale()` (3261) = `getInt("lyric_scale", 100)` clamped to 70..150; `romanizedOn()` (3133) =
`getBoolean("romanized_lyrics", true)`; `romanizedScripts()` (3141) = a copy of
`getStringSet("romanized_scripts", {"japanese","chinese","korean"})`; `traditionalLyrics()` (3136) =
`getBoolean("traditional_lyrics", default)` where the default is true only when the app's first locale has
language `zh` and (script `Hant` or country `TW`, `HK` or `MO`).

#### 1.13.6 `setWaveLive(on)` (line 3263)

- Turning on without the `RECORD_AUDIO` permission: `requestPermissions({RECORD_AUDIO}, MICROPHONE)`
  (`MICROPHONE` = 13) and return **without saving**. `onRequestPermissionsResult` (outside) then stores
  `wave_live = granted`, toasts `R.string.wave_live_denied` when refused, calls `applyWaveLive()` and redraws
  the settings page (which puts the switch back to off when refused).
- Otherwise: `view().edit().putBoolean("wave_live", on).apply(); waveFailedShown = false; applyWaveLive();`

### 1.14 Account sync status (YouTube Music, Spotify) and the YouTube account chooser

These have no screen of their own; what the user sees is the status line under the title bar and the page
redrawing.

#### 1.14.1 `restoreYouTube()` (line 3315)

Called from `onCreate` and from activity result 992 (YouTube login OK, after removing `synced_at` from
`youtube_library`). If `youtubeBusy` return; set it. `loadPlaylists()` immediately (stored playlists are
available before any network). On io: `youtube.restore()`; success = `youtube.ready`; an exception is recorded
with `SyncDiagnostics.record(this, "youtube", "restore", SyncDiagnostics.code(e), -1)`. On main:
`youtubeBusy = false`; if `alive`: `drawActions()`; if restored and `!syncedLately("youtube")` ->
`syncYouTube()`.

#### 1.14.2 `syncSpotify()` (3333), `syncYouTube()` (3334), `syncProvider(spotify)` (3335)

- `syncSpotify()`: return when `spotifyBusy`, `!account.ready` or `account.busy`; else `spotifyBusy = true;
  syncProvider(true)`.
- `syncYouTube()`: return when `youtubeBusy` or `!youtube.ready`; else `youtubeBusy = true;
  syncProvider(false)`.

`syncProvider`: `provider` = `"spotify"` or `"youtube"`. Status line: `R.string.syncing_library`. Capture
`revision` = the provider's current revision counter. Two independent io jobs are queued, each with a slot in
`outcome[]`, initialised to `R.string.youtube_loading_playlists` ("Playlists: loading...") and
`R.string.youtube_loading_liked` ("Liked songs: loading...") (the same strings for Spotify):

- part 0 "playlists": `SpotifyLibrary.playlists(this)` or `youtube.playlists()` (a `JSONArray`);
- part 1 "liked": `SpotifyLibrary.liked(this)` or `youtube.liked()` (a `List<Track>`).

In each io job:

1. An exception gives `failure = SyncDiagnostics.code(e)` and `stage` = the `NativeBridge.RequestException`'s
   `stage`, else `"android"`.
2. Saving happens **on the io thread** (comment: "What was read is written out, compared with what is kept and
   saved here, behind: a library is megabytes of text, and the window stood still while all of that was done
   in front."), only if there was no failure AND `alive` AND the revision is unchanged AND the account is still
   ready. `kept = {saved, fresh}`, both true by default:
   - playlists: `now = lists.toString()`; `fresh = !now.equals(prefs.getString("playlists",""))` in
     `<provider>_library`; `saved = !fresh || prefs.edit().putString("playlists", now).commit()`.
   - liked: `synchronized(library) { saved = library.synced(provider, songs); fresh = library.syncChanged; }`.
3. Posted to main:
   - `remaining--`; when it reaches 0 the provider's busy flag is cleared (always, even if the rest is
     skipped).
   - return if `!alive`, the revision changed, or the account is no longer ready.
   - If no failure: `count` = number of playlists / songs; for playlists, `loadPlaylists()` when saved and
     fresh; if not saved, `code = "storage_failed"`.
   - `SyncDiagnostics.record(this, provider, "playlists" | "liked", code == null ? "ok" : code, count,
     code == null ? "complete" : stage)` (count is -1 on a read failure).
   - `outcome[slot]` = success: `R.string.youtube_playlists_synced` ("Playlists: %1$d synced") /
     `R.string.youtube_liked_synced` ("Liked songs: %1$d synced"); failure: `R.string.sync_part_failed`
     ("%1$s: %2$s; earlier data was kept.") with `R.string.playlists` ("Playlists") / `R.string.liked_songs`
     ("Liked songs") and `getString(SyncDiagnostics.message(code))`. A failure sets `partFailed`.
   - `status = outcome[0] + "\n" + outcome[1]`; stored as `sync_status` in `<provider>_library`.
   - `searchNotice` = `""` when nothing failed so far, else `getString(sourceLabel(provider)) + "\n" + status`.
     Comment: "Successful syncs stay quiet, like the desktop; only failures stay on screen."
   - When both parts are done and none failed: `synced_at = System.currentTimeMillis()` in
     `<provider>_library`.
   - `drawActions()` when both parts are done or `searchNotice` is non-empty (this clears the "Syncing..."
     line, or shows the failure text, which stays until something else clears `searchNotice`).
   - Page redraw: `stale = fresh || code != null || drawnSpotify != account.ready || drawnYouTube !=
     youtube.ready || page is "accounts" || page is "settings" || playlists.length() == 0`. If stale and the
     page is neither `detail` nor `search`: remember the scroll Y, `showRows()`, post a scroll back to Y.
     Comment: "A sync that brought nothing new leaves the page as it is, unless it was drawn before the
     account was back."

`SyncDiagnostics.message(code)` maps: `spotify_library_relogin`, `sync_unauthorized`, `yt_auth_rejected` ->
`R.string.sync_reason_login`; `sync_forbidden` -> `sync_reason_forbidden`; `sync_rate_limited` ->
`sync_reason_rate`; `sync_network_blocked` -> `sync_reason_blocked`; `sync_timeout` -> `sync_reason_timeout`;
`sync_network` -> `sync_reason_network`; `sync_server_error` -> `sync_reason_server`; `sync_response_invalid`,
`android_response_invalid` -> `sync_reason_format`; `storage_failed` -> `sync_reason_storage`; anything else
-> `sync_reason_source`.

`syncedLately(provider)` (line 3327) - Javadoc: "Whether a service's library was read in full a short while
ago, so that opening the app again does not read it all once more." True when `synced_at` in
`<provider>_library` is > 0, not in the future, and less than **15 minutes** old (logs
`"<provider> library read N minutes ago, not read again"`).

#### 1.14.3 `selectYouTubeAccount()` (line 3374)

Reached from the YouTube Music action list (`youtubeActions`, outside) item `R.string.youtube_select_account`
("Choose a YouTube Music account or channel"), offered only while `!youtubeBusy`.

1. Return if `youtubeBusy`; set it; status line `R.string.loading`.
2. io: `identities = youtube.identities()`.
   - failure -> main: `youtubeBusy = false`; if `alive`: `drawActions()`, toast `R.string.youtube_read_failed`
     ("Cannot read from YouTube Music, please check the network and that you are signed in.").
3. main: `youtubeBusy = false`; return if `!alive`; `drawActions()`. List dialog, title
   `R.string.youtube_select_account`, one item per identity (`name`), `R.string.cancel`.
4. Picking one: `youtubeBusy = true; youtubeRevision++;` io: `youtube.selectPage(identity.page_id)`.
   - success -> main: `youtubeBusy = false`; return if `!alive`; `library.synced("youtube",
     Collections.emptyList())`; `getSharedPreferences("youtube_library",0).edit().clear().apply()`;
     `loadPlaylists()`; `syncYouTube()`.
   - failure -> `SyncDiagnostics.record(this, "youtube", "select_channel", code, -1, stage)`; main:
     `youtubeBusy = false`; if `alive` toast `R.string.youtube_login_failed` ("Not verified yet. Make sure you
     are signed in and back on YouTube Music, then try again; a network error can also make verification
     fail.").

### 1.15 Opening a playlist - `loadPlaylist(playlist)` (line 3385)

`playlist` is a JSON card with `source`, `id`, `title`, `owner`, `artwork` (and possibly `album`). Called from
playlist cards and tiles on several pages, from pins, from pull-to-refresh on a detail page (with
`detailReplace = true` set by the caller), and after a song is removed from a playlist.

- `source == "local"`: `openDetail(getString(R.string.playlist_label) ("Playlist"), title,
  getString(R.string.local) ("Local music"), null, "", localList(playlist))`; then `shownList = playlist`.
  No network.
- Not signed in for that source (a `MediaServer` kind -> `!MediaServer.ready`; spotify -> `!account.ready`;
  anything else is treated as YouTube -> `!youtube.ready`): `accounts()` (opens the accounts page) and stop.
- Otherwise: `openDetail(kindLabel, title, meta, null, playlist.artwork, emptyList)` where `kindLabel` =
  `R.string.album_label` ("Album") when `Catalog.album(playlist)` (card flag `album`, or id starting with
  `album:` or `spotify:album:`) else `R.string.playlist_label`; `meta` = `owner + " · "` (omitted when the
  owner is empty) + the source's label. Then `shownList = album ? null : playlist` (set **after**
  `openDetail`, which nulls it). `token = request` (the value after `openDetail` incremented it). Status line
  `R.string.loading`. The detail page shows its header with no songs while loading.
  - io: `MediaServer.playlist(this, kind, id)` / `SpotifyLibrary.playlist(this, id)` /
    `youtube.playlist(id)`.
  - main, success, only if `alive && token == request`: `results = tracks; drawActions(); showRows();`
  - main, failure (any exception, including a missing `id`), only if `alive && token == request`:
    `searchNotice = getString(R.string.network_error)` ("Connection failed, please check the network and try
    again."); `drawActions()`. The page keeps its empty song list.

`loadPlaylists()` (line 3322): rebuilds the field `playlists` as one `JSONArray`: for each provider in the
order `spotify, youtube, applemusic, tidal, deezer, jellyfin, plex, subsonic, local`, parse
`getSharedPreferences(provider + "_library", 0).getString("playlists", "[]")` and append every object. A parse
error skips the rest of that provider silently.

### 1.16 Sidebar

#### 1.16.1 Portrait drawer - `navigation()` (line 3401) and `SlideDrawer` (line 3417)

Opened by the title bar's sidebar button (`icon("sidebar", R.string.open_sidebar, ...)`, outside) when
`!landscape`.

A `Dialog` with theme `android.R.style.Theme_Material_Light_NoActionBar_TranslucentDecor`. Window: pixel
format translucent, transparent background, match-parent layout, no window animations, `FLAG_DIM_BEHIND`
cleared, status and navigation bar colours transparent, on API >= 30 `setDecorFitsSystemWindows(false)`.

Content: a `SlideDrawer` whose panel is a `ScrollView` (`fillViewport`, background `SIDEBAR`, clickable so
taps on it do not fall through to the scrim) of width `min(dp(300), round(screenWidthPx * 0.82))`, holding the
vertical menu (padding 12/18/12/18 dp, background `SIDEBAR`). On API >= 30 the ScrollView is padded by the
`systemBars | displayCutout` insets on the left, top and bottom (right 0). The menu is filled with
`fillMenu(menu, root::close)` (1.16.3), so every item first starts the closing slide and then navigates.

Back key: consumed; on `ACTION_UP` it calls `root.close()` (slides out, then dismisses).

`SlideDrawer(panel, width, right, gone)` - Javadoc: "The upright sidebar: it slides in from the left over a
dimmed page; a tap on the page or a swipe to the left puts it away." and for the 4-argument constructor: "From
the right edge it slides in leftwards and a swipe to the right puts it away." (The right-hand form is used by
the portrait queue sheet `showQueue`, outside this stretch, with width `min(dp(380), 88 % of the screen
width)`.)

- A `FrameLayout` with background `0x80000000` whose alpha starts at 0. `side` = -1 (left) or +1 (right). The
  panel is added with the given width, full height, gravity START (left) or END (right), elevation 12dp, and
  starts translated fully off-screen (`translationX = side * width`).
- `shift(x)`: clamp x to the range between 0 and `side * width`; set the panel's translation; scrim alpha =
  `round(255 * (1 - |x| / width))`.
- `settle(to, after)`: a `ValueAnimator` from the current translation to `to`, duration
  `max(90, round(240 * distance / width))` ms, `DecelerateInterpolator(1.6f)`, each frame calls `shift`; runs
  `after` at the end.
- `open()`: posted (after the first layout) `settle(0, null)`.
- `close()`: only once (`closing` flag); `settle(side * width, gone)`; `gone` dismisses the dialog.
- Clicking the scrim (the drawer's own click listener) -> `close()`.
- Touch handling:
  - `onInterceptTouchEvent`: on DOWN remember the raw position, the panel's translation and start a
    `VelocityTracker`; on MOVE, if the finger has moved more than the touch slop **in the closing direction**
    (`dx * side > slop`) and `|dx| > 1.2 * |dy|`, start dragging (reset the reference x) and intercept.
  - `onTouchEvent`: DOWN as above (returns true). MOVE: start dragging once past the slop in the closing
    direction; while dragging `shift(startShift + (dx in the closing direction ? dx : 0))` (the panel never
    moves past fully open). UP / CANCEL: if dragging - compute the x velocity in px/s; `close()` when the
    panel is more than `width / 3` away from open OR the velocity in the closing direction exceeds
    `dp(600)` per second, else `settle(0, null)`. If not dragging and the action is UP and the touch x is
    outside the panel's current horizontal span -> `performClick()` (which closes).

#### 1.16.2 Landscape sidebar - `drawSide()` (line 3467)

Javadoc: "Sideways the sidebar stays open beside the page; it is drawn again when the page or the playlists
change." In landscape `buildLayout` (outside) creates `sideMenu` (vertical, padding 8/8/8/12 dp) inside
`sideScroll` (190dp wide, background `SIDEBAR`, no scrollbar, visible only when `side_open`). In portrait
`sideMenu` is null and `drawSide` returns at once.

`drawSide()` is called at the start of every page draw (`drawRows`) and from `togglePin`. It computes the
signature `page + "|" + view().getString("pins","")`; if it equals `sideDrawn` nothing is redrawn; otherwise
`sideDrawn` is updated, `sideMenu` is emptied and refilled with `fillMenu(sideMenu, () -> {})` (no close
action).

#### 1.16.3 Sidebar contents - `fillMenu(menu, close)` (line 3474), `navLabel` (3552), `navRow` (3553)

Javadoc: "The desktop's sidebar: the pages, the library, then what the listener pinned. Accounts and settings
live in the account menu."

Top to bottom:

1. **Portrait only**: logo line (centre-vertical, padding 8dp left, 14dp bottom): `R.drawable.ic_sonora`
   26x26dp, then the literal "Sonora" in 17sp semibold `TEXT`, 10dp left padding.
2. Page rows (built by `navItem(menu, glyph, labelRes, target, close)`, line 3560, just outside this stretch:
   a `navRow`, background `round(ACTIVE, 7)` when `page.equals(target)`, tap = `close.run()` then
   `openSearch()` when the target is `search`, else `open(target)`):

   | glyph key (drawable) | label | target page |
   |---|---|---|
   | `home` (`up_home`) | `R.string.home` ("Home") | `home` |
   | `search` (`up_search`) | `R.string.search` ("Search") | `search` (via `openSearch()`) |
   | `history` (`up_history`) | `R.string.history` ("Recently played") | `history` |
   | `heart` (`up_heart`) | `R.string.favorites` ("Favorites") | `favorites` |

3. `navLabel(menu, R.string.library)` ("Library").

   | glyph key (drawable) | label | target page |
   |---|---|---|
   | `music` (`up_music`) | `R.string.songs` ("Songs") | `songs` |
   | `album` (`up_album`) | `R.string.albums` ("Albums") | `albums` |
   | `artist` (`up_artist`) | `R.string.artists` ("Artists") | `artists` |
   | `queue` (`up_queue`) | `R.string.playlists` ("Playlists") | `playlists` |
   | `play` (`up_play`) | `R.string.radio` ("Internet radio") | `radio` |
   | `download` (`up_download`) | `R.string.downloads` ("Downloaded") | `downloads` |

4. `navLabel(menu, R.string.pinned)` ("Pinned").
5. If `pins()` is empty: hint `R.string.pin_hint` ("Long-press a playlist, album or artist to pin it here"),
   12sp `MUTED`, line spacing x1.2, padding 10/2/10/6 dp.
6. One `navRow` per pin, in stored order: label `pinTitle(pin)`; glyph by `kind`: `favorites` -> `heart`,
   `album` -> `album`, `artist` -> `artist`, anything else (playlist) -> `queue`. (A `favorites` pin whose
   page is open would get the `round(ACTIVE, 7)` background, but `pins()` never returns favorites pins.)
   Tap: `close.run(); openPin(pin)`. Long-press: `pinMenu(row, pin)`.

`navLabel(menu, labelRes)`: 11sp `MUTED`, padding 10/18/0/6 dp.

`navRow(menu, label, glyphKey)`: horizontal row, full width, **40dp high**, 2dp bottom margin, centre-vertical,
padding 10dp left/right: a 17x17dp glyph (`glyphResource(glyphKey)` tinted `TEXT`), then the label 14sp `TEXT`,
12dp left padding, single line, ellipsize at end, weight 1. Clickable, focusable, ripple background, content
description = label. Returns the row so the caller can set its listeners / active background.

### 1.17 Pins

A pin is a JSON object `{ "kind": ..., "key": ..., "title": ..., "playlist": {...}? }` made by
`pinFor(kind, key, title, playlist)` (line 3518; Javadoc: "A pin for a card: a playlist by its provider id, an
album by its title and artist, an artist by name."):

| kind | key | extra |
|---|---|---|
| `playlist` | `source + ":" + id` | `playlist` = the whole playlist card JSON |
| `album` | `album.trim() + "\u0000" + firstArtist(track)` (the Albums page's grouping key) | - |
| `artist` | the artist's name | - |
| `favorites` | (legacy, from an earlier build) | ignored on read |

#### 1.17.1 Pin menu - `pinMenu(anchor, pin)` (line 3523)

A `PopupMenu(themed(), anchor)`, opened by long-pressing a pinned sidebar row, an album card, an artist card
or a playlist card (the cards are outside this stretch). Items:

1. id 1: `R.string.unpin` ("Unpin") when `pinned(kind, key)`, else `R.string.pin` ("Pin") -> `togglePin(pin)`.
2. Only for a `playlist` pin that carries its `playlist` object and whose source is editable
   (`Playlists.editable(this, source)`: local always; spotify when `SpotifyWeb.ready`; youtube when signed in;
   a `MediaServer` kind when ready). Comment: "A playlist its service lets be changed can be renamed or deleted
   from here."
   - id 2: `R.string.playlist_rename` ("Rename playlist") -> `askName(R.string.playlist_rename, list.title,
     name -> playlistJob(() -> Playlists.rename(this, list, name), R.string.playlist_renamed ("Playlist
     renamed"), this::showRows))`.
   - id 3: `R.string.playlist_delete` ("Delete playlist") -> confirm dialog: title `R.string.playlist_delete`,
     message `R.string.playlist_delete_detail` ("Delete "%1$s"? This cannot be undone.") with the title,
     `R.string.cancel`, positive `R.string.playlist_delete` -> `playlistJob(() -> Playlists.delete(this, list),
     R.string.playlist_deleted ("Playlist deleted"), this::showRows)`.
3. Only for a playlist whose source is `local`: id 4: `R.string.m3u_export` ("Export as M3U") ->
   `exportM3u(list)` (outside: opens the system "create document" picker).

(Renaming or deleting does not touch the stored pin itself.)

#### 1.17.2 `togglePin(pin)` (line 3510)

Remove every stored pin with the same `kind` and `key`; if none was removed, append `pin`. Store the array
back as a JSON string under `pins`. Short Toast: `R.string.unpinned_toast` ("Unpinned %1$s") or
`R.string.pinned_toast` ("Pinned %1$s") with `pinTitle(pin)`. Then `sideDrawn = null; drawSide();` (forces the
landscape sidebar to redraw; an open portrait drawer is not redrawn).

`pinTitle(pin)` (3516): `R.string.favorites` for kind `favorites`, else the pin's `title`.
`pinned(kind, key)` (3509): whether `pins()` contains a pin with that kind and key.

#### 1.17.3 `openPin(pin)` (line 3538)

- `favorites` -> `open("favorites")`.
- `playlist` -> look in the current `playlists` field for an entry with `source + ":" + id` equal to the key
  (so a renamed / re-synced playlist is opened as it is now); fall back to the pin's stored `playlist`
  object; if either exists -> `loadPlaylist(found)` (1.15). Nothing happens when neither exists.
- `album` -> all tracks of `library.all()` with `signedIn(t.source)` and
  `t.album.trim() + "\u0000" + firstArtist(t)` equal to the key. None -> toast `R.string.pin_missing` ("This
  item is no longer in the library"). Else `openDetail(getString(R.string.album_label), first.album,
  firstArtist(first), first, "", tracks)`.
- `artist` -> all tracks with `signedIn(t.source)` and `firstArtist(t).equalsIgnoreCase(key)`. None -> toast
  `R.string.pin_missing`. Else `openDetail(getString(R.string.artist_label) ("Artist"), key, "",
  tracks.get(0), "", tracks)`.
- any other kind -> nothing.

### 1.18 Lyrics post-processing (no UI of its own)

`romanized(found)` (line 3160) - Javadoc: "Puts a Chinese song's Simplified lines in Traditional characters
when the listener reads those, and adds each line's romanization when the song is in a script the listener
reads so; the lines stay as they were when this cannot be done."

- Input: the lyrics result object with a `lines` array (each `{ "text": ..., "start": ..., ... }`).
- `scripts` = `romanizedScripts()` when `romanizedOn()`, else empty; `traditional = traditionalLyrics()`.
- Returns `found` untouched when there are no lines, or when `scripts` is empty and `traditional` is false.
- Otherwise `NativeBridge.INSTANCE.call("romanize", { "lines": lines, "scripts": [..], "traditional": bool })`
  and reads `lines` from the answer; **only if the answer has the same number of lines** is
  `found.lines` replaced. The native side adds a `romanized` string to lines of a song written in one of the
  chosen scripts and rewrites `text` in Traditional characters for a Chinese song. Any exception is logged
  (`"romanize failed: ..."`) and the lines stay as they were.
- It is called from the lyric loader (`loadLyrics`, outside this stretch) on the io thread, after the lyrics
  were read from the server / file / cache / native lookup and before they are cached in memory and shown.

`Faded` (line 3171) - Javadoc: "The romanization under a lyric line: smaller, and lighter than whatever colour
the line is lit in." A `CharacterStyle` whose `updateDrawState` multiplies the paint's alpha by 0.7. The lyric
renderer (outside) appends `"\n" + romanized` to a line and spans that part with `RelativeSizeSpan(0.7f)` and
`Faded`.

`lyricsChanged()` (line 3156) - Javadoc: "Lyrics already read were romanized as the settings then said: they
are read again the next time they show." `lyricHeld.clear(); lyricKey = "";`

---

## 2. STATE

### 2.1 Fields declared in this stretch

| field | type | meaning | changed by |
|---|---|---|---|
| `SETTING_TABS` | `static final String[]` | `{"general","appearance","lyrics","playback"}` - settings tab ids | constant |
| `SETTING_TAB_LABELS` | `static final int[]` | `{R.string.settings_general, R.string.settings_appearance, R.string.lyrics, R.string.settings_playback}` | constant |
| `SETTING_TAB_GLYPHS` | `static final String[]` | `{"settings","album","lyrics","play"}` glyph keys | constant |
| `settingsTab` | `String`, initial `"general"` | the settings tab shown; in memory only (survives rotation because the activity is not recreated, resets on process restart) | the tab strip's click |
| `LICENSE_URL` | `static final String` | `https://www.gnu.org/licenses/gpl-3.0.html` | constant |
| `SOURCE_URL` | `static final String` | `https://github.com/sonorahq/sonora` | constant |
| `PORT_URL` | `static final String` | `https://github.com/77KiD/sonora-android-port` | constant |
| `CONTRIBUTORS_URL` | `static final String` | `https://github.com/sonorahq/sonora/graphs/contributors` | constant |
| `AI_URL` | `static final String` | `https://sonorahq.org/docs/ai` | constant |
| `THEMES_URL` | `static final String` | `https://sonorahq.org/themes` | constant |
| `TEAM` | `static final String[]` | `{"nolight132","zxsleebu","fx-got","Makakashan","imizgun"}` GitHub logins | constant |
| `themeBrowser` | `Dialog` | the open community-themes browser, or null | `exploreThemes` (set), its dismiss listener (cleared) |
| `SCRIPTS` | `static final String[]` | `{"japanese","chinese","korean","cyrillic","greek","arabic","other"}` | constant |
| `SCRIPT_NAMES` | `static final int[]` | the matching `R.string.script_*` labels | constant |
| `FORMATS` | `static final String[]` | `{"auto","original","mp3","aac","opus"}` | constant |
| `QUALITIES` | `static final String[]` | `{"hires","lossless","high","normal","low"}` | constant |
| `QUALITY_LABELS` | `static final int[]` | `{R.string.quality_hires, quality_lossless, quality_high, quality_normal, quality_low}` | constant |
| `EQ_PRESETS` | `static final int[]` | 12 preset labels, index = `Tuning` preset number: `eq_flat, eq_bass_boost, eq_bass_reducer, eq_treble_boost, eq_vocal, eq_rock, eq_pop, eq_jazz, eq_classical, eq_electronic, eq_acoustic, eq_loudness` | constant |
| `ThemeMini.palettes` | `final List<Map<String,Integer>>` | the palettes to draw, one slice each | constructor |
| `ThemeMini.selected` | `final boolean` | draws the thick `TEXT` border | constructor |
| `ThemeMini.paint`, `.clip`, `.box` | `Paint`, `Path`, `RectF` | drawing scratch objects | `onDraw` |
| `SlideDrawer.panel` | `final View` | the sliding panel | constructor |
| `SlideDrawer.width` | `final int` | panel width in px | constructor |
| `SlideDrawer.side` | `final int` | -1 = from the left, +1 = from the right | constructor |
| `SlideDrawer.gone` | `final Runnable` | run after the closing slide (dismisses the dialog) | constructor |
| `SlideDrawer.slop` | `final int` | scaled touch slop | constructor |
| `SlideDrawer.downX`, `.downY`, `.startShift` | `float` | drag reference point and the panel's translation at touch-down | touch handlers |
| `SlideDrawer.dragging` | `boolean` | a closing drag is in progress | touch handlers |
| `SlideDrawer.closing` | `boolean` | `close()` already ran | `close()` |
| `SlideDrawer.velocity` | `VelocityTracker` | fling speed | touch handlers |

Fields declared elsewhere but written in this stretch: `palette`, the 13 colour fields and `lightTheme`
(`applyPalette`); `highlighted` (`rebuild`); `nowPlaying` (`chooseTheme`); `playlists` (`loadPlaylists`);
`youtubeBusy`, `spotifyBusy`, `youtubeRevision` (sync members); `searchNotice` (`syncProvider`,
`loadPlaylist`); `results`, `shownList` (`loadPlaylist`); `sideDrawn` (`drawSide`, `togglePin`);
`waveFailedShown` (`setWaveLive`); `lyricHeld`, `lyricKey` (`lyricsChanged`); `serverBusy` (`syncServer`).

### 2.2 SharedPreferences

File `"view"` (mode 0) - keys read or written in this stretch:

| key | type | default | meaning | written by |
|---|---|---|---|---|
| `theme` | String | `"system"` | chosen theme: `"system"`, `"dark"`, `"light"`, or a theme file id such as `catppuccin/mocha` or an installed slug (`my-theme`, `family/variant`) | `chooseTheme` |
| `start_page` | String | `"home"` | `"home"` or `"last"`: the page opened on start (read in `onCreate`) | General > Open on startup |
| `update_auto` | boolean | true | check for updates automatically | General |
| `update_preview` | boolean | false | also offer preview versions | General |
| `wave_live` | boolean | false | the waveform follows the real sound (needs `RECORD_AUDIO`) | `setWaveLive`, the permission result |
| `side_open` | boolean | true | landscape sidebar shown | Appearance (and the title-bar button, outside) |
| `queue_open` | boolean | true | landscape queue panel shown | via `toggleQueue` (outside) |
| `backdrop` | boolean | true | blurred cover behind the full-screen player | Appearance |
| `wave` | boolean | true | waveform visualizer on | Appearance |
| `idle_hide` | boolean | true | full-screen player controls hide when idle | Appearance |
| `wide_mode` | String | `"queue"` | full-screen player's default view: `"cover"`, `"lyrics"`, `"queue"` | Appearance (and the player, outside) |
| `lyric_follow` | boolean | true | lyrics scroll automatically | Lyrics |
| `lyric_tap` | boolean | true | tapping a lyric line seeks | Lyrics |
| `karaoke_lyrics` | boolean | true | word-by-word highlight | Lyrics |
| `lyric_scale` | int | 100 | lyric text size in percent, clamped 70..150, steps of 10 | `setLyricScale` |
| `romanized_lyrics` | boolean | true | add romanization | Lyrics |
| `romanized_scripts` | Set<String> | `{japanese, chinese, korean}` | scripts to romanize (values from `SCRIPTS`) | `chooseScripts` |
| `traditional_lyrics` | boolean | true only for a zh locale with script Hant or country TW/HK/MO | show Simplified lyrics in Traditional | Lyrics |
| `lyric_services` | Set<String> | (all) | read through `lyricServiceSummary()` (outside) | outside |
| `keep_awake` | boolean | false | keep the screen on in the playing full-screen player | Playback |
| `stream_quality` | String | `"lossless"` | one of `QUALITIES` | `chooseQuality` |
| `server_format` | String | `"auto"` | one of `FORMATS` | `chooseFormat` |
| `eq_on` | boolean | false | equalizer on (written by `Tuning.set`) | `chooseEqualizer` |
| `eq_gains` | String | `""` | ten floats joined with `,` (dB, -12..12) (written by `Tuning.set`) | `chooseEqualizer` |
| `show_video` | boolean | true | show the YouTube video | Playback |
| `sponsorblock` | boolean | false | SponsorBlock on | Playback |
| `download_wifi` | boolean | false | download on Wi-Fi only | Playback |
| `cache_limit` | int | 300 | audio cache size in MiB (read for the row; chooser outside) | outside |
| `pins` | String | absent | JSON array of pin objects (section 1.17), in pin order | `togglePin` |
| `language` | String | `""` | read through `language()` below API 33 (outside) | outside |

Files `"<provider>_library"` (mode 0), provider in `spotify, youtube, applemusic, tidal, deezer, jellyfin,
plex, subsonic, local`:

| key | type | default | meaning | written by |
|---|---|---|---|---|
| `playlists` | String | `"[]"` (read as `""` when comparing in `syncProvider`) | JSON array of playlist cards | `syncServer` (`apply`), `syncProvider` (`commit`, only when changed) |
| `synced_at` | long | 0 | `System.currentTimeMillis()` of the last complete, failure-free Spotify / YouTube sync | `syncProvider` (not written by `syncServer`) |
| `sync_status` | String | - | the two outcome lines joined with `\n` | `syncProvider` |

`youtube_library` is cleared entirely when another YouTube channel is selected.

File `"synced_library"`: key = provider, value = JSON array of the provider's tracks; written by
`library.synced(provider, tracks)` (only when changed).

File `"sync_diagnostics"`: key `records` (JSON array, last 30 entries `{time_ms, platform, operation, code,
count, stage}`) written by `SyncDiagnostics.record`.

### 2.3 Files and other stores

- Installed themes: `getFilesDir()/themes/<id>.json` (a single theme) or
  `getFilesDir()/themes/<family>/<variant>.json` (a family); written by `Themes.install`, deleted by
  `Themes.remove`. Bundled themes are read from `assets/themes`.
- Server sign-ins: `SecureStore(context, "server_" + kind)`, written inside `MediaServer.connect`, `plexUse`,
  `tidalFinish`, `choose` (the `libraries` array of the chosen library ids; empty = all).

### 2.4 Kept across rotation / restart

- The activity handles `orientation|screenSize|keyboardHidden` itself, so nothing here is recreated on
  rotation: `rebuild()` rebuilds the views and keeps the page and scroll offset; `settingsTab`, an open
  community-themes dialog and open alert dialogs stay.
- Across a restart only what is in the preferences and files above survives. `settingsTab` goes back to
  `"general"`.

---

## 3. CALLS OUT

| Class.member | Called from | With | Thread | Result / failure |
|---|---|---|---|---|
| `MediaServer.libraries(ctx, kind)` | `chooseLibraries` | kind | io | `JSONArray` of `{id, name}`; exception -> logged, null -> toast `server_failed` |
| `MediaServer.chosen(ctx, kind)` | `chooseLibraries` | kind | io | `List<String>` of chosen ids (empty = all) |
| `MediaServer.choose(ctx, kind, ids)` | `chooseLibraries` Save | picked ids, or empty list when all | main | exception -> toast `server_failed`, no sync |
| `MediaServer.plexBegin()` | `plexLogin` | - | new Thread `sonora-plex-sign-in` | pin object; exception -> failure path |
| `MediaServer.plexLink(pin)` | `plexLogin` | pin | same thread | URL for the "Open Plex" button |
| `MediaServer.plexFinish(pin, cancelled)` | `plexLogin` | pin, AtomicBoolean | same thread | `JSONArray` of servers `{name, token, uris, client}`; throws `cancelled` / `expired` |
| `MediaServer.plexUse(ctx, server)` | `plexUse` | server | io | success -> `showRows`, `syncServer("plex")`; exception -> toast `plex_unreachable` |
| `MediaServer.connect(ctx, kind, address, user, password)` | `serverLogin` | typed values | io | success -> dismiss, `showRows`, `syncServer(kind)`; `"rejected"` -> toast `server_rejected`; other -> `server_failed` |
| `MediaServer.tidalBegin()` | `tidalLogin` | - | new Thread `sonora-tidal-sign-in` | device object with `userCode` |
| `MediaServer.tidalLink(device)` | `tidalLogin` | device | same thread | URL for "Open Tidal" |
| `MediaServer.tidalFinish(ctx, device, cancelled)` | `tidalLogin` | device, AtomicBoolean | same thread | stores the session; throws `cancelled` / `expired` / `rejected` |
| `MediaServer.ready(ctx, kind)` | `syncServer`, `generalSettings`, `playbackSettings`, `loadPlaylist` | kind | main | boolean |
| `MediaServer.songs(ctx, kind)`, `MediaServer.playlists(ctx, kind)` | `syncServer` | kind | io | `List<Track>`, `JSONArray`; exception (`"rejected"` remembered) -> toast |
| `MediaServer.label(kind)` | `serverLogin` title, `syncServer` toast, `generalSettings` | kind | main | string resource id |
| `MediaServer.KINDS` | `generalSettings` | - | main | `{applemusic, tidal, deezer, jellyfin, plex, subsonic}` |
| `MediaServer.hiRes(ctx)` | `playbackSettings`, `chooseQuality` | - | main | `stream_quality == "hires"` |
| `MediaServer.format(ctx)` | `playbackSettings`, `chooseFormat` | - | main | `server_format`, `"auto"` when unknown |
| `MediaServer.is(kind)` | `loadPlaylist` | source | main | whether the source is a server kind |
| `MediaServer.playlist(ctx, kind, id)` | `loadPlaylist` | - | io | `List<Track>`; exception -> `network_error` notice |
| `WebAccount.is(kind)` | `syncServer` | kind | main | deezer / applemusic -> `web_login_expired` toast on `rejected` |
| `library.synced(provider, tracks)` | `syncServer` (main), `syncProvider` (io, inside `synchronized(library)`), `selectYouTubeAccount` (main, empty list) | - | see left | returns whether saved; sets `library.syncChanged` |
| `library.syncChanged` | `syncProvider` | - | io | whether the last `synced` changed anything |
| `library.all()` | `generalSettings` (count local songs), `openPin` | - | main | `List<Track>` |
| `Scrobbler.SERVICES`, `Scrobbler.linked(ctx, service)` | `generalSettings` | - | main | names of linked services for the row value |
| `Artwork.url(ctx, image, url, io)` | `generalSettings` team avatars | GitHub avatar URL | main (loads on io) | image set when loaded; placeholder otherwise |
| `SyncDiagnostics.copy(ctx)` | `generalSettings` row | - | main | clipboard + toast `sync_diagnostics_copied` |
| `SyncDiagnostics.record(ctx, platform, operation, code, count[, stage])` | `restoreYouTube` (io), `syncProvider` (main), `selectYouTubeAccount` (io) | see 1.14 | see left | appends to `sync_diagnostics` |
| `SyncDiagnostics.code(e)`, `SyncDiagnostics.message(code)` | `syncProvider`, `restoreYouTube`, `selectYouTubeAccount` | - | io / main | error code; string resource for it |
| `Themes.palette(ctx, id)` | `applyPalette` | `themeId()` | main | palette map |
| `Themes.light(color)` | `applyPalette` | `BG` | main | `lightTheme` |
| `Themes.base(ctx, dark)`, `Themes.systemDark(ctx)` | `themeStrip`, `preferred`, `offerTheme` | - | main | built-in palettes; phone's dark mode |
| `Themes.all(ctx)`, `Themes.catalog(list)` | `themeStrip` | - | main (reads assets and files) | families |
| `Themes.palette(ctx, variant)` | `themeStrip`, `offerTheme` | - | main | palette of a variant |
| `Themes.Family.variant(id)`, `.variants`, `.bundled`, `.name`; `Themes.Variant.id`, `.title`, `.name`, `.author`, `.light(ctx)` | theme members | - | main | - |
| `Themes.remove(ctx, family)` | `deleteTheme` | - | main | deletes the files |
| `Themes.isLink(text)` | `route` | URL | main | whether it is a `sonora://theme/` link |
| `Themes.readLink(link)` | `offerTheme` | link | main | `Themes.Offer`; exception -> toast `theme_link_invalid` |
| `Themes.install(ctx, offer, preferLight)` | `offerTheme` | `preferLight = !systemDark` | main | id to select; exception -> toast `theme_install_failed` |
| `Themes.SYSTEM`, `.DARK`, `.LIGHT` | theme members | - | - | `"system"`, `"dark"`, `"light"` |
| `NativeBridge.INSTANCE.call("romanize", payload)` | `romanized` | `{lines, scripts, traditional}` | io (caller's thread) | `{lines}`; exception -> logged, lines unchanged |
| `NativeBridge.RequestException.stage` | `syncProvider`, `selectYouTubeAccount` | - | io | failure stage for diagnostics |
| `PlaybackService.sleepAt` | `playbackSettings` | - | main | elapsed-realtime deadline, 0 = off |
| `PlaybackService.sleep(minutes)` | `chooseSleep` | 0, 15, 30, 45, 60, 90 | main (the service posts to its own handler) | page redrawn 200 ms later |
| `PlaybackService.current` | `chooseSleep` | - | main | null -> toast `sleep_nothing` |
| `PlaybackService.videoMode()` | Playback > Show the YouTube video | - | main | switches the playing YouTube song between page and sound |
| `YouTubeAudio.quality(ctx)` | `playbackSettings`, `chooseQuality` | - | main | `high`/`normal`/`low`, else `lossless` |
| `YouTubeAudio.limit(ctx)`, `YouTubeAudio.cached(ctx)` | `playbackSettings` | - | main (lists files) | MiB limit; bytes cached |
| `Offline.bytes(ctx)`, `Offline.size(bytes)` | `playbackSettings` | - | main | downloads size; formatted size |
| `SponsorBlock.on(ctx)` | `playbackSettings` | - | main | boolean |
| `Tuning.available()`, `.on(ctx)`, `.gains(ctx)`, `.presetOf(gains)`, `.preset(i)`, `.set(ctx, on, gains)`, `.BANDS`, `.RANGE` | `playbackSettings`, `chooseEqualizer` | - | main | `set` stores `eq_on` / `eq_gains` and applies the effect at once |
| `youtube.restore()`, `youtube.ready` | `restoreYouTube` | - | io | success -> maybe `syncYouTube`; exception -> diagnostics record |
| `youtube.playlists()`, `youtube.liked()` | `syncProvider` | - | io | see 1.14.2 |
| `youtube.identities()` | `selectYouTubeAccount` | - | io | `JSONArray` of `{name, page_id}`; exception -> toast `youtube_read_failed` |
| `youtube.selectPage(pageId)` | `selectYouTubeAccount` | `page_id` | io | success -> wipe + resync; exception -> toast `youtube_login_failed` |
| `youtube.playlist(id)` | `loadPlaylist` | - | io | tracks |
| `SpotifyLibrary.playlists(ctx)`, `.liked(ctx)`, `.playlist(ctx, id)` (thin wrappers over `SpotifyWeb`) | `syncProvider`, `loadPlaylist` | - | io | see 1.14.2 / 1.15 |
| `account.ready`, `account.busy` (`SpotifyAccount`) | `syncSpotify`, `syncProvider`, `loadPlaylist`, `generalSettings` | - | main / io | guards |
| `Catalog.album(card)` | `loadPlaylist` | playlist JSON | main | album vs playlist label; `shownList` null for albums |
| `Playlists.editable(ctx, source)`, `.rename(ctx, list, name)`, `.delete(ctx, list)` | `pinMenu` | - | main; rename/delete on io through `playlistJob` | toasts from `playlistJob` |

Calls into other parts of MainActivity (owned by other readers): `serviceMarks`, `localActions`,
`scrobbleName`, `language`, `languageName`, `languageActions`, `waveLive`, `applyWaveLive`, `checkUpdate`,
`updatesAuto`, `updatePreviews`, `sideOpen`, `queueOpen`, `toggleQueue`, `wideMode`, `WIDE_MODES`, `karaokeOn`,
`lyricServiceSummary`, `chooseLyricServices`, `videoShown`, `showVideo`, `chooseCacheLimit`, `clearCache`,
`buildLayout`, `systemBars`, `clearPlayer`, `updatePlayer`, `drawTabs`, `drawActions`, `showRows`, `toTop`,
`open`, `openSearch`, `accounts`, `openDetail`, `localList`, `askName`, `playlistJob`, `exportM3u`, `navItem`,
`icon`, `pageTitle`.

---

## 4. ANDROID PLUMBING

- **Window and system bars** (`applyPalette`): window background, status bar and navigation bar colours are
  set to `BG`; light/dark bar icons follow `lightTheme` (API >= 30 `WindowInsetsController`
  `setSystemBarsAppearance`; older: `SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR`).
  `rebuild()` calls `systemBars(!landscape)` (bars shown in portrait, hidden in landscape) and
  `root.requestApplyInsets()`.
- **Configuration changes**: the activity declares `configChanges="orientation|screenSize|keyboardHidden"`;
  `onConfigurationChanged` (outside) calls `rebuild()` from this stretch. `traditionalLyrics()` reads the
  current configuration's first locale.
- **Dialogs with their own windows**: the community-themes browser (full screen, own inset padding, own bar
  colours) and the portrait drawer (translucent decor, transparent bars, no dim, no animation,
  `setDecorFitsSystemWindows(false)` on API >= 30, own inset padding on API >= 30 only).
- **Back handling**: the drawer dialog consumes `KEYCODE_BACK` and closes with the slide animation on key-up.
  The themes browser and all alert dialogs use the default (Back dismisses). Plex / Tidal sign-in dialogs
  treat any dismissal as cancel.
- **Intents sent**: `openUrl` -> `Intent.ACTION_VIEW` with the URL (license, source, port, contributors, AI
  page, GitHub profiles, themes site, Plex / Tidal approval links, any non-sonorahq link tapped in the themes
  browser). `pinMenu` -> `exportM3u` (outside) sends `ACTION_CREATE_DOCUMENT`.
- **Intents received that land here**: a view intent with data `sonora://theme/...` -> `handleIntent`
  (outside) -> `offerTheme(link)`.
- **Activity results that land here** (handled outside): request 992 (YouTube login OK) -> removes
  `synced_at` from `youtube_library` then `restoreYouTube()`; request 993 (web login for Deezer / Apple Music
  OK) -> `syncServer(kind)`.
- **Permissions**: `setWaveLive(true)` asks for `Manifest.permission.RECORD_AUDIO` with request code
  `MICROPHONE` (13) when not granted; the answer is handled in `onRequestPermissionsResult` (outside).
- **WebView**: created per browser dialog with JavaScript and DOM storage enabled
  (`@SuppressLint("SetJavaScriptEnabled")`); `stopLoading()` and `destroy()` on dismiss.
- **Package info**: `getPackageManager().getPackageInfo(getPackageName(), 0).versionName` for the version row.
- **Listener callbacks that call in** (outside): `SpotifyAccount.Listener.changed()` -> `syncedLately` /
  `syncSpotify`; pull-to-refresh -> `syncYouTube`, `syncSpotify`, `syncServer`.
- No broadcast receivers, services or lifecycle methods are declared in this stretch.

---

## 5. EASY TO MISS

1. **Stale-answer guards.**
   - `syncProvider` captures `spotifyRevision` / `youtubeRevision` at the start and drops both the save (io)
     and the UI update (main) when the counter changed, the activity died, or the account is no longer ready.
     The busy flag is still cleared when both parts have reported. `selectYouTubeAccount` bumps
     `youtubeRevision` before switching channel so a sync in flight for the old channel is ignored.
   - `loadPlaylist` captures `request` after `openDetail` and applies the answer (or the error notice) only if
     `request` is unchanged, i.e. the user has not navigated since.
   - Every background answer checks `alive`.
   - Plex / Tidal sign-in: an `AtomicBoolean cancelled` set by the dialog's dismiss listener stops the polling
     (`"cancelled"` is thrown and then silently ignored); the "code ready" UI update is also skipped when
     cancelled.
2. **No double work.** `serverBusy` (a set of kinds) stops a second `syncServer` for the same kind;
   `youtubeBusy` / `spotifyBusy` stop overlapping syncs, restores and account pickers; `themeBrowser != null`
   stops a second browser; `SlideDrawer.closing` stops a second close animation.
3. **15-minute rule.** `syncedLately` skips the automatic sync on start (YouTube after restore, Spotify when
   it becomes ready) if the last complete sync was under 15 minutes ago. `synced_at` is only written when
   both parts succeeded; a fresh YouTube login removes it first (outside) so the sync always runs.
4. **Two-part sync.** Playlists and liked songs are fetched as two separate io jobs that finish in any
   order; a shared `remaining` counter decides when the sync is over. Each part reports independently; a
   failed part keeps the earlier data ("earlier data was kept").
5. **Saving off the main thread.** Comment in `syncProvider`: reading, comparing and saving the library text
   happens on the io thread because "a library is megabytes of text, and the window stood still while all of
   that was done in front". The playlist text is written with `commit()` only when it differs from what is
   stored; `library.synced` + `library.syncChanged` are read together inside `synchronized(library)`.
6. **Quiet success.** "Successful syncs stay quiet, like the desktop; only failures stay on screen": on
   success `searchNotice` is emptied; on failure it becomes `<service name>\n<two outcome lines>` and stays.
7. **Redraw only when needed.** After a sync part the page is redrawn only when something changed, a part
   failed, the page was drawn with a different signed-in state (`drawnSpotify` / `drawnYouTube`), the page is
   `accounts` or `settings`, or there are no playlists; never while on `detail` or `search`; the scroll
   offset is restored afterwards.
8. **`syncServer` runs `library.synced` on the main thread** and does not write `synced_at` or
   `sync_status`; its success toast is long; `serverBusy.remove` runs even when the activity is gone.
9. **Server sign-in special cases.** Jellyfin may have an empty password; Plex has the extra "Plex account"
   button, its own hints and note; Tidal never shows the form (device code); Deezer and Apple Music never
   reach these dialogs (web login, outside). The "expired sign-in" toast after a refused sync is only for
   Deezer / Apple Music.
10. **Log hygiene.** Failure logs print the exception class and include the message only when it starts with
    `"HTTP "` or is `expired` / `rejected`; passwords and tokens are never logged. The password "goes to the
    server once, for its token, and is not kept."
11. **Long polls use their own threads**, named `sonora-plex-sign-in` and `sonora-tidal-sign-in`, not the
    3-thread io pool.
12. **"All libraries" is stored as an empty list.** Saving with every box checked passes an empty list to
    `MediaServer.choose`; an empty stored list shows every box checked.
13. **Dialog buttons.** Every `dialog().show()` rearranges the buttons into equal shares, order negative /
    neutral / positive, two lines max. If the system layout is not what is expected the method backs out
    silently ("dialog buttons left as the system laid them out").
14. **Dialogs that must stay open on the positive button** (server Connect, Open Plex, Open Tidal) pass a
    null listener to the builder and set the real click listener on the button after `show()`.
15. **Theme change closes the full-screen player** (portrait dialog or landscape overlay) before repainting
    and does not reopen it. Deleting the theme in use falls back to `system`.
16. **Theme card taps.** A selected multi-variant card opens the variant menu instead of re-applying; the
    name under a multi-variant card always opens the menu; only non-bundled families can be long-pressed to
    delete. The strip scrolls to keep the selected card visible (40dp from the left).
17. **Theme install picks the variant matching the phone's look**: `Themes.install(..., !systemDark)`.
    `preferred(family)` uses the same idea for the card of a family that is not in use.
18. **Theme link routing in the browser**: only `https` pages on `sonorahq.org` or its subdomains stay in the
    WebView; `sonora://theme/` links open the install dialog; everything else goes to the external browser.
19. **Posted redraws.** The visualizer segmented control and the romanized switch call
    `main.post(this::showRows)` (the page is rebuilt after the click callback returns, not inside it); the
    queue switch calls `main.post(this::toggleQueue)` and only when the state really differs.
20. **Sleep timer.** The row's minutes are rounded up (`+59_999 ms`) and never show 0 while a timer runs. A
    timer cannot be set while nothing is loaded (`PlaybackService.current == null`), but "Off" always works.
    The row is refreshed 200 ms after choosing because the service applies the timer on its own handler.
21. **Stream quality display.** `hires` is shown only when stored exactly; any other unknown value reads as
    `lossless`. The Hi-Res label says "Tidal only".
22. **Server format row** appears only when Jellyfin or Subsonic is signed in (Plex always sends the original
    file). **Equalizer row** appears only on API >= 28.
23. **Equalizer is live and has no undo**: every slider step and preset pick is stored and applied at once;
    programmatic slider moves (applying a preset) are ignored by the listener (`fromUser` check) and followed
    by one `Tuning.set`. Zero is printed as "+0.0 dB".
24. **Lyric settings invalidate held lyrics.** Karaoke, romanized, scripts, Traditional and (outside) the
    lyric services call `lyricsChanged()`, which empties the in-memory lyric cache and `lyricKey` so lyrics
    are read (and romanized) again the next time they show. Changing the text size does not; it only redraws
    the settings page.
25. **Romanization is all-or-nothing per song**: the native answer replaces the lines only when it has the
    same number of lines; on any failure the original lines are shown.
26. **Traditional-Chinese default** depends on the app locale (zh + Hant, or zh + TW/HK/MO) until the user
    flips the switch.
27. **Audio capture switch** does not save `true` until the microphone permission is granted; the comment on
    `waveLive()` (outside) says nothing is recorded or sent.
28. **`valueText` width cap**: 45 % of the shorter screen side and two lines, because "a long one took the
    whole row, the name beside it wrapped a letter to the line, and the row grew a screen tall".
29. **Pins.** Javadoc of `pins()`: "What the listener pinned to the sidebar, in the order pinned. Favorites
    have a row of their own under the recently played songs, so a pin of them from an earlier build is passed
    over." Because `togglePin` rewrites the list from `pins()`, such legacy pins are dropped on the next
    write. Unparseable JSON reads as no pins.
30. **Pin lookups.** A playlist pin is resolved against the current `playlists` by `source:id` first and only
    then falls back to the copy stored in the pin. Album pins match `album.trim() + "\u0000" + firstArtist`
    exactly; artist pins match `firstArtist` ignoring case; both only count songs of signed-in sources and
    toast `pin_missing` when nothing matches.
31. **Sidebar redraw key.** The landscape sidebar is redrawn only when `page` or the `pins` string changes;
    `togglePin` forces it by setting `sideDrawn = null`. The portrait drawer is built fresh each time it is
    opened and is not updated while open.
32. **Drawer physics.** Width `min(300dp, 82 % of the screen)`; slide duration `max(90, 240 * distance /
    width)` ms with a 1.6 decelerate; a drag only starts in the closing direction, past the touch slop and
    when mostly horizontal (`|dx| > 1.2 |dy|`); release closes when more than a third closed or faster than
    600dp/s, else it springs back; the scrim's alpha follows the panel.
33. **Drawer items close first, then navigate** (`close.run()` before `open(...)`), and the Search item uses
    `openSearch()` (focus + keyboard) instead of `open("search")`.
34. **`loadPlaylist` sets `shownList` after `openDetail`** (which resets it to null); for an album it stays
    null so playlist-only actions are not offered. Unknown sources are treated as YouTube.
35. **`restoreYouTube` loads the stored playlists first**, synchronously, so they are on screen before any
    account is restored.
36. **Settings tab is not persisted**; pull-to-refresh is disabled on the settings page (outside) because
    "their sliders are dragged up and down".
37. **`generalSettings` builds a `signed` list of signed-in service names that is never used.**
38. **The Appearance "Show sidebar" switch** only stores the flag and shows/hides the sidebar view; it does
    not redraw the page (the title-bar button does).

---

## 6. INDEX

Line = the declaration line (a Javadoc, where present, starts one to three lines above).

| member | line | what it does |
|---|---|---|
| `chooseLibraries(String kind)` | 2698 | Loads a server's music libraries and shows the multi-choice "Choose music libraries" dialog; saves and resyncs. |
| `plexLogin()` | 2718 | Plex browser sign-in dialog: gets a pin, offers "Open Plex", polls, then picks/uses a server. |
| `plexUse(JSONObject server)` | 2745 | Connects to a found Plex server on io; on success redraws and syncs Plex. |
| `field(int hint, int type)` | 2753 | Builds a themed single-line `EditText` for forms. |
| `serverLogin(String kind)` | 2757 | Address / user / password sign-in dialog for Jellyfin, Plex, Subsonic. |
| `tidalLogin()` | 2787 | Tidal device-code sign-in dialog: shows the code, offers "Open Tidal", polls. |
| `syncServer(String kind)` | 2812 | Reads a server's songs and playlists into the library, with status line and toasts. |
| `confirmSignOut(int label, Runnable action)` | 2828 | Sign-out confirmation dialog. |
| `SETTING_TABS` | 2831 | Settings tab ids. |
| `SETTING_TAB_LABELS` | 2832 | Settings tab label resources. |
| `SETTING_TAB_GLYPHS` | 2833 | Settings tab glyph keys. |
| `settingsTab` | 2834 | The settings tab currently shown. |
| `view()` | 2835 | `getSharedPreferences("view", 0)`. |
| `settingsPage()` | 2837 | Draws the Settings page: title, tab strip, the chosen tab's rows. |
| `generalSettings()` | 2854 | General tab: services, music folder, scrobbling, language, startup, audio capture, about, updates, project links, team. |
| `LICENSE_URL`, `SOURCE_URL`, `PORT_URL`, `CONTRIBUTORS_URL`, `AI_URL`, `THEMES_URL` | 2904 | Link constants. |
| `TEAM` | 2906 | GitHub logins shown in the Team line. |
| `openUrl(String url)` | 2907 | Opens a URL with `ACTION_VIEW`; toast on failure. |
| `valueIcon(int icon)` | 2908 | Row value that is only an icon. |
| `valueLink(String value)` | 2909 | Row value text with the external-link icon. |
| `themeId()` | 2912 | The stored theme id (`theme`, default `system`). |
| `applyPalette()` | 2914 | Loads the theme palette into the colour fields and paints window and system bars. |
| `themeColor(String key)` | 2923 | Palette lookup with grey fallback. |
| `dialog()` | 2924 | Themed `AlertDialog.Builder` whose `show()` evens out the buttons. |
| `evenButtons(AlertDialog shown)` | 2928 | Replaces the system button bar with an equal-width row (negative, neutral, positive). |
| `themed()` | 2948 | Light/dark `ContextThemeWrapper` for popup menus. |
| `rebuild()` | 2950 | Rebuilds the whole window keeping the page and scroll offset. |
| `chooseTheme(String id)` | 2956 | Closes the full-screen player, stores the theme, repaints everything. |
| `preferred(Themes.Family family)` | 2962 | The family's variant to show/apply: in use, else matching the phone's look, else first. |
| `themeStrip()` | 2969 | The horizontal strip of theme cards plus the "+" card. |
| `themeCard(...)` | 2996 | Adds one theme card (miniature + name) with tap / name-tap / long-press actions. |
| `chooseVariant(Themes.Family family, View anchor)` | 3008 | Popup menu of a family's variants. |
| `deleteTheme(Themes.Family family)` | 3014 | Confirms and deletes an installed theme family. |
| `ThemeMini` (class) | 3019 | Custom view drawing a miniature of the app in one or more palettes. |
| `ThemeMini.palettes`, `.selected`, `.paint`, `.clip`, `.box` | 3020 | Its data and drawing scratch objects. |
| `ThemeMini(List, boolean)` | 3021 | Constructor; marks the view unimportant for accessibility. |
| `ThemeMini.onDraw(Canvas)` | 3022 | Draws the sliced mock-ups and the border. |
| `ThemeMini.get(Map, String)` | 3030 | Palette lookup with grey fallback. |
| `ThemeMini.bar(...)` | 3031 | Draws a fully rounded bar. |
| `ThemeMini.mock(...)` | 3032 | Draws one mock-up (sidebar, lines, tiles, player bar, dot). |
| `themeBrowser` | 3045 | The open community-themes dialog, or null. |
| `exploreThemes()` | 3047 | Full-screen WebView dialog on sonorahq.org/themes. |
| `route(Uri address)` | 3074 | Decides for each navigation: install dialog, stay in WebView, or external browser. |
| `offerTheme(String link)` | 3082 | Reads a theme link and shows the install-and-apply dialog. |
| `appearanceSettings()` | 3098 | Appearance tab: theme strip, landscape layout switches, backdrop, visualizer, controls, default view. |
| `lyricSettings()` | 3114 | Lyrics tab: follow, tap, karaoke, services, size, romanization, Traditional, source note. |
| `SCRIPTS` | 3131 | Romanization script ids. |
| `SCRIPT_NAMES` | 3132 | Their label resources. |
| `romanizedOn()` | 3133 | Pref `romanized_lyrics` (default true). |
| `traditionalLyrics()` | 3136 | Pref `traditional_lyrics` with a locale-based default. |
| `romanizedScripts()` | 3141 | Pref `romanized_scripts` (default japanese, chinese, korean). |
| `scriptSummary()` | 3142 | Comma-joined names of the chosen scripts, or "Off". |
| `chooseScripts()` | 3147 | Multi-choice dialog of scripts to romanize. |
| `lyricsChanged()` | 3156 | Drops held lyrics so they are read again. |
| `romanized(JSONObject found)` | 3160 | Adds romanization / Traditional conversion to lyric lines through the native bridge. |
| `Faded` (class) | 3171 | Text span that draws at 70 % alpha (for the romanization line). |
| `Faded.updateDrawState(TextPaint)` | 3172 | Multiplies the paint alpha by 0.7. |
| `playbackSettings()` | 3174 | Playback tab: sleep timer, keep awake, quality, server format, equalizer, video, SponsorBlock, storage. |
| `FORMATS` | 3193 | Server transcoding format ids. |
| `formatNames()` | 3194 | Their display names. |
| `chooseFormat()` | 3195 | Single-choice dialog for `server_format`. |
| `QUALITIES` | 3200 | Stream quality ids. |
| `QUALITY_LABELS` | 3201 | Their label resources. |
| `chooseQuality()` | 3202 | Single-choice dialog for `stream_quality`. |
| `EQ_PRESETS` | 3208 | Equalizer preset label resources. |
| `decibels(float gain)` | 3210 | Formats a gain as `"%+.1f dB"`. |
| `chooseEqualizer()` | 3212 | Equalizer dialog: switch, preset button, ten live band sliders. |
| `chooseSleep()` | 3249 | Sleep timer list dialog (Off, 15, 30, 45, 60, 90 minutes). |
| `backdropOn()` | 3257 | Pref `backdrop` (default true). |
| `waveOn()` | 3258 | Pref `wave` (default true). |
| `idleHide()` | 3259 | Pref `idle_hide` (default true). |
| `keepAwake()` | 3260 | Pref `keep_awake` (default false). |
| `lyricScale()` | 3261 | Pref `lyric_scale` clamped to 70..150 (default 100). |
| `setLyricScale(int value)` | 3262 | Stores the clamped scale and redraws the page. |
| `setWaveLive(boolean on)` | 3263 | Stores `wave_live`, asking for the microphone permission first when needed. |
| `settingSection(int title)` | 3267 | Adds a settings section heading. |
| `settingGroup(int label)` | 3268 | Adds a settings group label. |
| `settingRow(String title, String detail, View control, Runnable tap)` | 3270 | Adds a settings row and its divider. |
| `valueText(String value)` | 3283 | Row value text, width-capped and two lines max. |
| `valueChevron(String value)` | 3289 | Row value text with a forward chevron. |
| `toggleSwitch(boolean on, Consumer<Boolean> change)` | 3290 | Palette-tinted `Switch`. |
| `segmented(int[] labels, int selected, IntConsumer pick)` | 3298 | Segmented choice control. |
| `stepper(String value, Runnable less, Runnable more)` | 3307 | Minus / value / plus control. |
| `restoreYouTube()` | 3315 | Restores the YouTube session on io, then syncs unless synced lately. |
| `loadPlaylists()` | 3322 | Rebuilds `playlists` from every provider's stored list. |
| `syncedLately(String provider)` | 3327 | Whether the provider was fully synced within 15 minutes. |
| `syncSpotify()` | 3333 | Guarded start of a Spotify sync. |
| `syncYouTube()` | 3334 | Guarded start of a YouTube sync. |
| `syncProvider(boolean spotify)` | 3335 | Two-part sync (playlists, liked songs) with revision guard, diagnostics, status and redraw rules. |
| `selectYouTubeAccount()` | 3374 | Lists the YouTube identities, switches to the picked one, wipes and resyncs. |
| `loadPlaylist(JSONObject playlist)` | 3385 | Opens the detail page for a playlist/album and loads its songs. |
| `navigation()` | 3401 | Opens the portrait sidebar drawer dialog. |
| `SlideDrawer` (class) | 3417 | Sliding side panel over a dimmed scrim, with drag-to-close. |
| `SlideDrawer` fields `panel, width, side, gone, slop, downX, downY, startShift, dragging, closing` | 3418 | Its state (see section 2.1). |
| `SlideDrawer.velocity` | 3419 | Velocity tracker for flings. |
| `SlideDrawer(View, int, Runnable)` | 3420 | Left-side constructor. |
| `SlideDrawer(View, int, boolean right, Runnable)` | 3422 | Constructor for either side; sets scrim, panel position and elevation. |
| `SlideDrawer.shift(float x)` | 3428 | Clamps and applies the panel translation and scrim alpha. |
| `SlideDrawer.settle(float to, Runnable after)` | 3429 | Animates the panel to a position. |
| `SlideDrawer.open()` | 3437 | Slides the panel in (posted). |
| `SlideDrawer.close()` | 3438 | Slides the panel out once, then runs `gone`. |
| `SlideDrawer.onInterceptTouchEvent(MotionEvent)` | 3439 | Steals a horizontal closing drag from the panel's children. |
| `SlideDrawer.onTouchEvent(MotionEvent)` | 3449 | Drags the panel, decides close / spring back, handles taps on the scrim. |
| `SlideDrawer.performClick()` | 3464 | Runs the click listener (close). |
| `drawSide()` | 3467 | Redraws the landscape sidebar when the page or pins changed. |
| `fillMenu(LinearLayout menu, Runnable close)` | 3474 | Fills a sidebar: logo (portrait), page rows, library rows, pinned rows or hint. |
| `pins()` | 3502 | Reads the stored pins, skipping legacy favorites pins. |
| `pinned(String kind, String key)` | 3509 | Whether such a pin exists. |
| `togglePin(JSONObject pin)` | 3510 | Adds or removes a pin, stores, toasts, redraws the sidebar. |
| `pinTitle(JSONObject pin)` | 3516 | A pin's display title. |
| `pinFor(String kind, String key, String title, JSONObject playlist)` | 3518 | Builds a pin object. |
| `pinMenu(View anchor, JSONObject pin)` | 3523 | Popup: pin/unpin, rename/delete playlist, export M3U. |
| `openPin(JSONObject pin)` | 3538 | Opens what a pin points to (favorites, playlist, album, artist). |
| `navLabel(LinearLayout menu, int label)` | 3552 | Adds a small sidebar section label. |
| `navRow(LinearLayout menu, String label, String kind)` | 3553 | Adds and returns one sidebar row (glyph + label). |

## Things that could not be fully worked out

- `generalSettings()` builds the list `signed` (names of signed-in services) and never uses it; whether a
  row was meant to show it is not visible in the code.
- `chooseVariant` finds its anchor card by a `startsWith` match of the card's content description against
  `preferred(family).title` and keeps the last match; when two cards' labels share that prefix the menu may
  anchor to the other card. The condition `family.variants.get(0).title.length() > 0` in that loop is always
  true for a parsed theme. Only the popup's position is affected.
- The exact pictures drawn by `serviceMarks()` and the behaviour of `localActions`, `languageActions`,
  `checkUpdate`, `chooseLyricServices`, `chooseCacheLimit`, `clearCache`, `toggleQueue`, `showVideo` and
  `navItem` belong to other stretches; they are described here only as far as this stretch calls them.
