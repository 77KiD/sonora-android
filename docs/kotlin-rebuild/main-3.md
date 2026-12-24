# Sonora MainActivity.java, lines 1789-2696: behaviour spec for the Kotlin/Compose rebuild

Source: `/home/user/sonora-kt/app/src/main/java/org/sonora/personal/MainActivity.java`.
Covered: every member that starts on lines 1789 to 2696. First member: `avatarPicked` (doc comment line 1789, declaration line 1790). Last member: `deezerProfiles` (line 2668, ends line 2696). `chooseLibraries` (doc comment line 2697, declaration line 2698) starts after the stretch and belongs to the next reader; `avatarActions` (line 1769) belongs to the previous reader. Both are mentioned only where a member of this stretch hands over to them.

The stretch holds: the avatar import, the account menu, the menu-row building blocks, the Scrobbling page and its link dialogs, the Streaming services ("accounts") page and its cards, the language picker and language packs, the app updater, the per-service action lists (Spotify, YouTube Music, local music, media servers, Deezer profiles), the Spotify Client ID dialog, and the whole "computer link" (pairing with desktop Sonora, playback sync / follow mode, the playback device menu, moving a song between phone, computer and Soloist).

## 0. Conventions used by the code in this stretch (defined elsewhere, needed to read this spec)

- `io`: `Executors.newFixedThreadPool(3)`. `main`: a `Handler` on the main looper. "On io" below means `io.execute{...}`; "back on main" means `main.post{...}` from inside it.
- `alive`: false once `onDestroy` ran. `foreground`: true between `onResume` and `onPause`.
- `page`: name of the page shown; this stretch draws `accounts` and `scrobbling`. `source`: the service filter (`all`, `youtube`, `spotify`, `local`, or one of `MediaServer.KINDS` = `applemusic`, `tidal`, `deezer`, `jellyfin`, `plex`, `subsonic`).
- `rows`: the vertical container of the page inside the page `ScrollView` (padding 16dp left, 4dp top, 16dp right, 24dp bottom). `showRows()` empties it and draws the current page again from scratch. `open(name)` switches page (increments the `request` generation counter, clears the notice, redraws, scrolls to top). `drawTabs()` redraws the source chip in the title bar and shows the title-bar back key only on `detail`, `accounts`, `scrobbling`.
- `selectSource(id)`: `source=id; drawTabs(); showRows(); updatePlayer();`.
- `notice(text)`: the status line under the title bar (12sp, MUTED, on CARD colour, 18dp side / 8dp vertical padding); hidden when the text is empty.
- `text(value, sp, colour)`: a `TextView` in Inter (`R.font.inter_regular`), no font padding, vertically centred. `interBold` = `R.font.inter_semibold`.
- `vertical()` / `horizontal()`: a `LinearLayout` of that orientation. `dp(x)`: x density-independent pixels, rounded.
- `round(colour, radiusDp)`: a filled rounded rectangle. `selectable()`: the theme's `selectableItemBackground` ripple. `tinted(drawable, colour, sizeDp)`: the vector tinted with the colour, intrinsic size sizeDp square.
- `dialog()`: an `AlertDialog.Builder` in `Theme_DeviceDefault_Light_Dialog_Alert` (light palette) or `Theme_DeviceDefault_Dialog_Alert` (dark), whose buttons are re-laid out after `show()` to share the width evenly: negative on the left, neutral in the middle, positive on the right, each centred, up to 2 lines.
- `choose(...)`: defined in this stretch, see 1.7.
- `toast(stringId)`: `Toast.LENGTH_LONG`. Where the code builds a toast itself this spec says so and gives the length.
- `later(stringId)`: defined in this stretch: posts to main and, if `alive`, shows `toast(stringId)`. It is how a background thread toasts.
- `field(hintStringId, inputType)`: single-line `EditText`, 15sp, TEXT colour, MUTED hint and underline tint.
- `settingRow(title, detail, control, tap)`: a settings row: horizontal, vertically centred, padding 2/10/2/10dp, min height 52dp; left column (weight 1) with the title (14sp TEXT) and, when `detail` is non-empty, a detail line (12sp MUTED, line spacing x1.2, 4dp above, 10dp right padding); `control` on the right when not null; when `tap` is not null the whole row is clickable with the ripple and runs `tap`. A hairline rule (`ROW_BORDER`, max(1px, 0.7dp)) follows every row.
- `settingGroup(stringId)`: a group heading, 11sp MUTED semibold, padding 2/14/0/2dp.
- `pageTitle(stringId)`: 26sp TEXT semibold, padding 2/14/0/6dp.
- `valueChevron(text)`: the value shown at the right of a settings row: 13sp MUTED, right-aligned, at most 45% of the screen's narrow side wide, at most 2 lines, ellipsis at the end, followed by `R.drawable.up_forward` (14dp, MUTED) with 6dp gap.
- `toggleSwitch(on, change)`: a `Switch`; thumb PRIMARY when on / MUTED when off; track PRIMARY at 40% alpha when on / MUTED_BG when off; `change` runs with the new value on every change.
- `button(parent, labelStringId, action, primary)`: a pill button (radius 999, 12sp semibold text, centred, 16dp side padding, 40dp high, wrap-content wide, 8dp top margin); `primary=false` is CARD fill with a 1dp BORDER stroke and TEXT text.
- `openUrl(url)`: `startActivity(Intent(ACTION_VIEW, uri))`; on failure `toast(R.string.open_link_failed)`.
- `confirmSignOut(labelStringId, action)`: a `dialog()` titled with the label, message `R.string.sign_out_detail` ("After signing out, the songs and playlists this service synced to Sonora are removed from the phone."), negative `R.string.cancel`, positive = the same label, which runs `action`.
- `signedIn(id)`: `spotify` -> `account.ready`; `youtube` -> `youtube.ready`; a `MediaServer` kind -> `MediaServer.ready(this,id)`; anything else -> true.
- `sourceLabel(provider)`: `spotify`->`R.string.spotify`, `youtube`->`R.string.youtube`, `local`->`R.string.local`, `applemusic`->`R.string.applemusic`, `deezer`->`R.string.deezer`, `tidal`->`R.string.tidal`, `jellyfin`->`R.string.jellyfin`, `plex`->`R.string.plex`, `subsonic`->`R.string.subsonic`, `radio`->`R.string.radio`, else `R.string.all_sources`.
- `menuWindow(list)`: wraps a vertical list in the app's popup card: the list gets 5dp padding and a CARD background with 12dp corners and a 1dp BORDER stroke, sits in a `ScrollView` without scrollbar, inside a focusable `PopupWindow` 228dp wide, wrap-content high, transparent window background, 10dp elevation, dismissed by an outside touch. `dropMenu(window, anchor)`: shows it under the anchor (6dp gap, end-aligned) when it fits there or there is more room below, else above; never taller than the room on that side (min 120dp when below); it is measured and placed again whenever its rows change height (the device menu's rows grow when the computer answers).
- `grid(cards, columns, 0)`: lays the cards out in rows of `columns` equal-weight cells, 12dp between cells, 4dp above and below each row, wrap-content height; a short last row is padded with empty cells. `columns(2,220)`: 2 when upright; sideways `max(2, floor((screenWidthDp - (sidebar open ? 190 : 0) - (queue panel open ? 250 : 0) - 32) / 220))`.
- `placeholder("user")`: an `ImageView`, `CENTER_INSIDE`, showing `R.drawable.up_user` tinted MUTED at 28dp on a MUTED_BG rounded background, clipped to its outline.
- `updatePlayer()`: redraws the mini player / bottom bar / full-screen player from the `now*()` accessors of this stretch (see 1.16).
- `forgetHome(provider)`: drops the cached home feed of that provider (memory and file). `loadPlaylists()`: rebuilds the in-memory playlist list from the `playlists` key of every `<provider>_library` preferences file.
- `account`: the `SpotifyAccount` singleton (`ready`, `busy`, `status` = a string id). `youtube`: the `YouTubeAccount` (`ready`, `name()`). `library`: the `Library`.
- `why(e)`: a log-only description of a failure (`SyncDiagnostics.code(e)` plus an HTTP status), never shown to the user.
- Palette names (`TEXT`, `MUTED`, `MUTED_BG`, `CARD`, `BG`, `BORDER`, `PRIMARY`, `ROW_ACTIVE`, `ROW_BORDER`) are theme colours set elsewhere.
- A `Track` has `id`, `title`, `artist`, `album`, `source`, `artwork`, `duration` (ms), `json()`, and `key()` = `source + ":" + id`.

---

## 1. SCREENS, PANELS, DIALOGS AND MENUS

### 1.1 Account menu (`accountMenu`, line 1819; rows by `menuRow` 1836 and `menuRule` 1849)

- What/where: a dropdown card (`menuWindow`, 228dp wide) opened by tapping the account icon in the title bar (the `user` glyph, content description `R.string.accounts`, which shows the listener's avatar picture when one is set). It is the click listener of that icon in both the upright and the sideways layout.
- Rows, top to bottom:
  1. One row per source that is signed in, in this fixed order (note: YouTube Music before Spotify here; the source chip's own menu elsewhere has Spotify first):
     - `all`: icon `R.drawable.up_queue` tinted TEXT, label `R.string.all_sources` ("All music"). Always shown.
     - `youtube`: icon `R.drawable.up_youtubemusic` tinted `0xffff0033`, label `R.string.youtube`. Only when `youtube.ready`.
     - `spotify`: icon `R.drawable.up_spotify` tinted `0xff1ed760`, label `R.string.spotify`. Only when `account.ready`.
     - `local`: icon `R.drawable.up_music` tinted TEXT, label `R.string.local`. Always shown.
     - then, for each kind in `MediaServer.KINDS` order (`applemusic`, `tidal`, `deezer`, `jellyfin`, `plex`, `subsonic`) for which `MediaServer.ready(this,kind)`: icon `brandMark(kind)` tinted `brandColor(kind)`, label `getString(MediaServer.label(kind))`.
     - The row whose id equals `source` is drawn as chosen. Tap: dismiss the menu, `selectSource(id)`.
  2. A rule.
  3. `R.drawable.up_user` (MUTED), `R.string.manage_accounts` ("Manage accounts") -> dismiss, `open("accounts")`.
  4. `R.drawable.up_image` (MUTED), `R.string.avatar_custom` ("Custom picture") -> dismiss, `avatarActions()` (previous reader's stretch: the chooser for picking / removing the picture).
  5. A rule.
  6. `R.drawable.up_settings` (MUTED), `R.string.settings` -> dismiss, `open("settings")`.
- There is no rule after the "All music" row in this menu.

`menuRow(mark, tint, label, chosen, action)`: horizontal, vertically centred, 10dp side padding, min height 42dp. Icon 17x17dp tinted with `tint` (the brand colour is used whether or not the row is chosen). Label 14sp TEXT, single line, ellipsis at end, 12dp left / 8dp right padding, weight 1; semibold when chosen. When chosen a tick `R.drawable.up_check` (TEXT, 15x15dp) at the end and a `ROW_ACTIVE` rounded (8dp) fill under the ripple; otherwise only the ripple. The row is clipped to an 8dp rounded outline. Clickable, focusable, content description = the label.

`menuRule()`: a BORDER-coloured line, full width, max(1px, 0.7dp) high, margins 4dp left/right and 5dp top/bottom.

### 1.2 Streaming services page (`accountsPage`, line 1936; page name `accounts`; cards by `serviceCard` 1979, `brandMark` 1974, `brandColor` 1975)

- Reached by: account menu -> "Manage accounts"; Settings -> General -> the "Streaming services" row (whose right-hand control is the `serviceMarks()` strip, 1.3); and the helper `accounts()` elsewhere. The title-bar back key is visible on this page and goes back to the page that was shown before (`accountsReturn`, handled outside this stretch). Pull-to-refresh is disabled on this page.
- Layout, top to bottom, all inside the scrolling page:
  1. Breadcrumb: text `"‹  " + getString(R.string.settings)` (single guillemet, two spaces), 12sp MUTED, padding 2dp left, 14dp top. Tap -> `open("settings")` (always Settings, whatever page the user came from).
  2. Page title `R.string.streaming_services` ("Streaming services").
  3. "Who" header, shown only when `youtube.ready` and `youtube.name()` is non-null and non-empty: a horizontal row (vertically centred, 8dp top / 16dp bottom padding) with
     - a 52x52dp round picture: `placeholder("user")` on a fully round MUTED_BG background; when `avatar()` returns a bitmap the picture replaces the icon (`CENTER_CROP`, no padding, clipped round). Content description `R.string.avatar_custom`. Tap -> `avatarActions()`.
     - to its right (14dp gap) the YouTube Music profile name (18sp TEXT semibold) and under it (4dp gap) `R.string.youtube` (12sp MUTED).
  4. The service cards, in a grid of `columns(2,220)` columns (2 upright; more sideways as room allows), in this order:
     1. YouTube Music: name `R.string.youtube`, kind `youtube`, on = `youtube.ready`, active = `source=="youtube"`, state = when on: `R.string.in_use` ("In use") if active else `R.string.signed_in` ("Signed in"); side = when off: `R.string.sign_in` ("Sign in"). Tap -> `youtubeActions()` (1.10).
     2. Spotify: name `R.string.spotify`, kind `spotify`, on = `account.ready`, active = `source=="spotify"`, state as YouTube; side = when off: `getString(account.status)` while `account.busy`, else `R.string.sign_in`. Tap -> `spotifyActions()` (1.8).
     3. to 8. for kind in `applemusic`, `tidal`, `deezer`, `jellyfin`, `plex`, `subsonic` (the desktop's order): name `getString(MediaServer.label(kind))`, on = `MediaServer.ready(this,kind)`, active = `source==kind`, state = when on: `R.string.in_use` if active else `MediaServer.name(this,kind)` (empty for Deezer and Apple Music; the user name for Tidal; `user · host` for Jellyfin/Plex/Subsonic; an empty state draws no second line); side = when off: `R.string.sign_in`. Tap -> `serverActions(kind)` (1.11).
     9. Local music: name `R.string.local`, kind `local`, always on, active = `source=="local"`, state = `getString(R.string.song_count, n)` where n = number of tracks in `library.all()` with `source=="local"`; no side text. Tap -> `localActions()` (1.13).
     10. Computer link: name `R.string.desktop_link`, kind `desktop`, on = `DesktopLink.paired(this)`, never active, state = when paired `DesktopLink.name(this)` (the computer's name); side = when not paired `R.string.desktop_pair` ("Pair"). Tap -> `desktopActions()` (1.14).
  5. Sync status lines: for `spotify` then `youtube`, read `getSharedPreferences(provider+"_library",0).getString("sync_status","")`; when non-empty add a text `getString(sourceLabel(provider)) + "\n" + status` (12sp MUTED, line spacing x1.2, padding 2dp left, 14dp top).
  6. Only when `MediaServer.ready(this,"deezer") || MediaServer.ready(this,"applemusic")`: `R.string.preview_only_detail` (12sp MUTED, x1.2, padding 2dp left, 16dp top).
  7. Always: `R.string.youtube_login_limit` (12sp MUTED, x1.2, padding 2dp left, 16dp top, 4dp bottom).
  8. Always: a left-aligned pill button `R.string.copy_sync_diagnostics` ("Copy sync diagnostics", not primary) -> `SyncDiagnostics.copy(this)` (copies a report to the clipboard and itself shows the long toast `R.string.sync_diagnostics_copied`).
- No loading, empty or error state of its own: everything is read synchronously when the page is drawn. The page is redrawn by `showRows()` after every sign-in, sign-out, sync, pairing, avatar change.

`serviceCard(name, kind, on, active, state, side, action)`:
- Horizontal, vertically centred, padding 14/12/14/12dp, min height 68dp.
- Background: 12dp-rounded rectangle. On: CARD fill with a solid 1dp stroke, MUTED when active, BORDER otherwise. Off: BG fill with a dashed 1dp BORDER stroke (dash 5dp, gap 4dp).
- Mark: `brandMark(kind)` at 24dp in a 26x26dp box, tinted `brandColor(kind)` when active, TEXT when on but not active, MUTED when off; at 70% alpha when off.
- Names column (weight 1, 12dp left / 6dp right padding): title 15sp semibold, TEXT when on / MUTED when off, single line, ellipsis; under it, only when `state` is non-empty, the state 11sp MUTED single line with ellipsis, 2dp above.
- End: when `side` is non-empty, the side text 13sp MUTED single line. Otherwise, when active and there is an action, `R.drawable.up_external` (TEXT, 16dp drawable in an 18x18dp box).
- Content description: `name`, then `"，" + state` when state is not null, then `"，" + side` when side is not null (the separator is the full-width comma U+FF0C).
- With an action: clickable, focusable, ripple as foreground, tap runs it. With a null action: not clickable and the whole card at 75% alpha (the doc comment: "With no action it is a service this app cannot play yet"; every caller in the file passes an action).

`brandMark(kind)` (static): `youtube`->`R.drawable.up_youtubemusic`, `spotify`->`up_spotify`, `applemusic`->`up_applemusic`, `tidal`->`up_tidal`, `deezer`->`up_deezer`, `jellyfin`->`up_jellyfin`, `plex`->`up_plex`, `subsonic`->`up_subsonic`, `desktop`->`up_monitor`, anything else (including `local`)->`up_music`.

`brandColor(kind)`: `youtube`->`0xffff0033`, `spotify`->`0xff1ed760`, `applemusic`->`0xfffa243c`, `deezer`->`0xffa238ff`, `jellyfin`->`0xffaa5cc3`, `plex`->`0xffe5a00d`, `subsonic`->`0xffff9a07`, anything else (including `tidal`, `local`, `desktop`)->`TEXT`.

### 1.3 Service marks strip (`serviceMarks`, line 1994)

- What/where: the right-hand control of the Settings -> General -> "Streaming services" row (the row is built by `generalSettings`, outside this stretch; tapping the row opens the `accounts` page).
- A horizontal, vertically centred row of nine marks in this order: `youtube`, `spotify`, `applemusic`, `tidal`, `deezer`, `jellyfin`, `plex`, `subsonic`, `local`. Each is `brandMark(kind)` at 16dp in a 17x17dp box with 7dp left margin. A service that is on is tinted `brandColor(kind)` at full alpha; one that is off is tinted MUTED at 45% alpha. On = `youtube.ready` for youtube; `account.ready` for spotify; always for `local`; `MediaServer.ready(this,kind)` for the others.
- Ends with `R.drawable.up_forward` (MUTED, 14x14dp, 8dp left margin).
- Not interactive itself.

### 1.4 Scrobbling page (`scrobblingPage`, line 1860; page name `scrobbling`; `scrobbleName` 1856, `scrobbleDetail` 1857)

- Reached by Settings -> General -> the "Scrobbling" row (built outside this stretch; its value is the linked services' names joined with " · " or `R.string.scrobble_not_connected`). Title-bar back key visible; it and the breadcrumb both go to Settings. Pull-to-refresh disabled.
- Layout, top to bottom:
  1. Breadcrumb `"‹  " + getString(R.string.settings)` (12sp MUTED, padding 2dp left / 14dp top) -> `open("settings")`.
  2. Page title `R.string.scrobbling`.
  3. One `settingRow` per service in `Scrobbler.SERVICES` order: `lastfm`, `librefm`, `listenbrainz`, `maloja`, `tealfm`. The row title is `scrobbleName(service)`: the hard-coded, untranslated names `"Last.fm"`, `"Libre.fm"`, `"ListenBrainz"`, `"Maloja"`, `"teal.fm"` (same index as `Scrobbler.SERVICES`; an unknown id falls back to index 0).
     - Not linked (`!Scrobbler.linked(this,service)`): detail = `scrobbleDetail(service)` (`lastfm`->`R.string.scrobble_lastfm_detail`, `listenbrainz`->`R.string.scrobble_listenbrainz_detail`, `maloja`->`R.string.scrobble_maloja_detail`, `tealfm`->`R.string.scrobble_tealfm_detail`, `librefm` and anything else -> none); control = `valueChevron(getString(R.string.scrobble_connect))` ("Connect" + chevron); tap -> `scrobbleConnect(service)` (1.5).
     - Linked: detail = `R.string.scrobble_key_refused` ("Key refused, needs Last.fm Pro") when `Scrobbler.keyRefused(this,service)`; else `R.string.scrobble_on` ("Connected") when `Scrobbler.name(this,service)` is empty; else `getString(R.string.scrobble_as, name)` ("Scrobbling as %1$s"). Control = a switch showing `Scrobbler.enabled(this,service)`; changing it calls `Scrobbler.setEnabled(this,service,on)` (the switch pauses/resumes the service; no redraw). Tap on the row (not the switch) -> a `dialog()` titled `scrobbleName(service)` with the same detail text as message, negative `R.string.cancel`, positive `R.string.scrobble_disconnect` ("Disconnect") -> `Scrobbler.forget(this,service); showRows()`.
  4. Only when at least one streaming source is signed in (the list is: `youtube` if `youtube.ready`, `spotify` if `account.ready`, then each ready `MediaServer.KINDS` kind in order): group heading `R.string.streaming_services`, then one row per such source with title `getString(R.string.scrobble_source, label)` ("Scrobble %1$s plays"), detail `getString(R.string.scrobble_source_detail, label)`, where label = `getString(sourceLabel(from))`; control = a switch showing `Scrobbler.scrobbles(this,from)`; changing it calls `Scrobbler.setScrobbles(this,from,on)`. The row itself has no tap action. When no source is signed in the page ends after the service rows (no heading). Local music has no such row.

### 1.5 Scrobbler link dialog (`scrobbleConnect`, line 1881) and approval return (`scrobbleApproved`, line 1926)

- What/where: opened by tapping an unlinked service on the Scrobbling page.
- A `dialog()` titled `getString(R.string.scrobble_title, scrobbleName(service))` ("Connect %1$s") whose body is a vertical form (padding 22dp left/right, 6dp top) of text fields, then (when `scrobbleDetail(service)` is not null) the service's detail text as a note (12sp MUTED, line spacing x1.2, padding 4/10/4/0dp).
- Fields per service, in order. "JSON name" is the key the value is sent under; the first `needed` fields are required:
  | service | field 1 (JSON name, hint, input) | field 2 (JSON name, hint, input) | needed | neutral button label | neutral button URL |
  |---|---|---|---|---|---|
  | `lastfm` | `key`, `R.string.scrobble_api_key`, plain text no suggestions | `secret`, `R.string.scrobble_secret`, password | 2 | `R.string.scrobble_request` ("Get an API key") | `https://www.last.fm/api/account/create` |
  | `listenbrainz` | `token`, `R.string.scrobble_token`, password | `server`, `R.string.scrobble_server_optional`, URI | 1 | `R.string.scrobble_token_request` ("Get a token") | `https://listenbrainz.org/settings/` |
  | `maloja` | `server`, `R.string.scrobble_server_address`, URI | `key`, `R.string.scrobble_api_key`, password | 2 | none | none |
  | `tealfm` | `identifier`, `R.string.scrobble_handle`, plain text no suggestions | `password`, `R.string.scrobble_app_password`, password | 2 | `R.string.scrobble_password_request` ("Create an app password") | `https://bsky.app/settings/app-passwords` |
  | `librefm` (default branch) | no fields | | 0 | none | none |
  Input types: plain = `TYPE_CLASS_TEXT|TYPE_TEXT_FLAG_NO_SUGGESTIONS`; password = `TYPE_CLASS_TEXT|TYPE_TEXT_VARIATION_PASSWORD`; URI = `TYPE_CLASS_TEXT|TYPE_TEXT_VARIATION_URI`.
- Buttons: negative `R.string.cancel` (closes); neutral (only where the table has one) opens the URL with `openUrl` and does NOT close the dialog ("The page that makes a key opens beside the form, which stays to take the key"); positive `R.string.scrobble_connect` ("Connect"), which does not close the dialog by itself.
- Pressing Connect:
  1. Each field's text is trimmed and put into a `JSONObject` under its JSON name. If a required field is empty, that field takes focus and nothing else happens (no toast). An optional empty field is sent as an empty string.
  2. The button is disabled and its label becomes `R.string.server_connecting` ("Connecting…").
  3. On io: for `lastfm` and `librefm` call `Scrobbler.begin(service, typed)` (returns a JSON step with `url` and `callback`); for the others call `Scrobbler.connect(this, service, typed)` (links at once). A failure is turned into a code with `SyncDiagnostics.code(e)` and logged.
  4. Back on main (dropped if `!alive`):
     - Failure: the button is enabled again with label `R.string.scrobble_connect`; toast `R.string.scrobble_key_refused` when the code is exactly `"scrobble_key_refused"`, else `R.string.scrobble_failed` ("Could not connect"). The dialog stays open with what was typed.
     - Success with no step: dialog dismissed, `showRows()`.
     - Success with a step (Last.fm, Libre.fm): dialog dismissed; `scrobbleTyped=typed; scrobbleFor=service;` then `startActivityForResult(Intent(this, ScrobbleLoginActivity) + extras ScrobbleLoginActivity.URL ("url") = step.optString("url"), ScrobbleLoginActivity.CALLBACK ("callback") = step.optString("callback"), ScrobbleLoginActivity.TITLE ("title") = getString(R.string.scrobble_title, scrobbleName(service)), requestCode SCROBBLE = 994)`.
- `scrobbleApproved(token)` is called by `onActivityResult` (outside this stretch) for request code 994 with the extra `ScrobbleLoginActivity.TOKEN` ("token") when the result is `RESULT_OK`, else with null. It first takes and clears `scrobbleFor` / `scrobbleTyped`. If the token, the service or the typed JSON is null it does nothing more (the link was given up; no toast). Otherwise on io: `Scrobbler.finish(this, service, typed, token)`; back on main (dropped if `!alive`): on failure toast `R.string.scrobble_key_refused` (code `"scrobble_key_refused"`) or `R.string.scrobble_failed`; then, success or failure, `showRows()` if the page is `scrobbling` or `settings`.
- Nothing typed is stored by the activity; "What is typed goes to the service once, for the account it makes, and is not kept."

### 1.6 Generic chooser (`choose`, line 2186)

`choose(titleStringId, labels, actions)`: a `dialog()` titled with the string, showing the labels (string ids resolved with `getString`) as a plain list; tapping item i closes the dialog and runs `actions[i]`; negative button `R.string.cancel`. Used by every "actions" list below and by `avatarActions` (previous stretch).

### 1.7 Spotify actions (`spotifyActions`, line 2190)

- Opened by tapping the Spotify card on the Streaming services page.
- Items, in this order, each shown only under its condition; title `R.string.spotify`:
  1. `R.string.spotify_devices` ("Spotify Connect devices") -> `spotifyDevices()` (outside this stretch). Only when `account.ready && SpotifyWeb.ready(this)`.
  2. `R.string.sync_library` ("Sync library") -> `syncSpotify()` (outside). Only when `account.ready && !spotifyBusy && !account.busy`.
  3. `R.string.spotify_relogin` ("Sign in to Spotify again") -> `loginSpotify()` (outside). Same condition as 2.
  4. `R.string.logout` ("Sign out of Spotify") -> `confirmSignOut(R.string.logout, ...)`. Only when `account.ready`. On confirm, in this order: `spotifyRevision++` (invalidates a sync in flight); `forgetHome("spotify")`; if `PlaybackService.current` is a Spotify song `PlaybackService.command(this,"stop")`; `account.logout()`; if `source=="spotify"` then `source="all"`; `library.synced("spotify", emptyList)`; `getSharedPreferences("spotify_library",0).edit().clear().apply()`; `loadPlaylists(); drawTabs(); showRows();`.
  5. `R.string.spotify_web_login` ("Sign in to Spotify") -> `loginSpotify()`. Only when NOT `account.ready` and `!account.busy && account.web()` (a Client ID is set).
  6. `R.string.spotify_client` ("Spotify Client ID") -> `spotifyClient()` (1.8). Whenever `!account.busy`.
- When no item qualifies (the account is busy and not ready) no dialog opens; instead `toast(account.status)` shows the account's current status string.

### 1.8 Spotify Client ID dialog (`spotifyClient`, line 2202)

- Opened from the Spotify actions, and by `loginSpotify()` (outside) when no Client ID is set.
- A `dialog()` titled `R.string.spotify_client`. Body (scrollable, inside a `ScrollView`): a form with padding 22dp left/right, 6dp top:
  1. A text field, hint `R.string.spotify_client_hint` ("Client ID (32 characters; leave empty to not use one)"), input `TYPE_CLASS_TEXT|TYPE_TEXT_FLAG_NO_SUGGESTIONS`, prefilled with `SpotifyWeb.clientId(this)`.
  2. A selectable note (12sp MUTED, line spacing x1.25, padding 4/10/4/0dp): `getString(R.string.spotify_client_note, getPackageName(), SpotifyWeb.fingerprint(this), SpotifyWeb.REDIRECT)` — argument 1 = the Android package, 2 = the app's SHA1 signing fingerprint, 3 = the redirect URI `sonora://spotify-callback`.
- Buttons: negative `R.string.cancel`; neutral `R.string.spotify_client_page` ("Developer dashboard") -> `openUrl("https://developer.spotify.com/dashboard")`, dialog stays open; positive `R.string.save`, which does not close by itself:
  1. `typed` = the field, trimmed, lower-cased with `Locale.ROOT`.
  2. If `typed` is non-empty and `!SpotifyWeb.valid(typed)` (valid = exactly 32 characters of `0-9a-f`): `toast(R.string.spotify_client_invalid)`, stay open.
  3. If `typed` equals the stored Client ID: just dismiss.
  4. Otherwise the change is: `spotifyRevision++; spotifyWasReady=false;` stop playback if the current song is Spotify (`PlaybackService.command(this,"stop")`); `account.useClient(typed)`; `library.synced("spotify", emptyList)`; clear prefs file `spotify_library`; `loadPlaylists(); showRows();` dismiss the dialog; and when `typed` is non-empty `loginSpotify()` (starts the sign-in with the new id). An empty id removes the Client ID.
  5. "Changing the app signs the account out, so it is asked first when one is signed in": when `account.ready`, the change runs only after `confirmSignOut(R.string.spotify_client_change, change)` ("Change the Client ID and sign out"); otherwise it runs at once.

### 1.9 YouTube Music actions (`youtubeActions`, line 2223)

- Opened by tapping the YouTube Music card.
- Not signed in (`!youtube.ready`): no list; `startActivityForResult(Intent(this, YouTubeLoginActivity), 992)` directly.
- Signed in: `choose(R.string.youtube, ...)` with:
  1. `R.string.sync_library` -> `syncYouTube()` (outside). Only when `!youtubeBusy`.
  2. `R.string.youtube_select_account` ("Choose a YouTube Music account or channel") -> `selectYouTubeAccount()` (outside). Only when `!youtubeBusy`.
  3. `R.string.youtube_logout` ("Sign out of YouTube Music") -> `confirmSignOut(R.string.youtube_logout, ...)`; on confirm, in order: `youtubeRevision++`; `forgetHome("youtube")`; `youtube.logout()`; if `source=="youtube"` then `source="all"`; `library.synced("youtube", emptyList)`; clear prefs file `youtube_library`; `loadPlaylists()`; `CookieManager.getInstance().removeAllCookies(null)` (all WebView cookies of the app, not only YouTube's); `drawTabs(); showRows();`. Playback is not stopped by this action.

### 1.10 Media server / web service actions (`serverActions`, line 2652)

- Opened by tapping the card of `applemusic`, `tidal`, `deezer`, `jellyfin`, `plex` or `subsonic`.
- Not signed in (`!MediaServer.ready(this,kind)`):
  - `deezer`, `applemusic` (`WebAccount.is(kind)`): `startActivityForResult(Intent(this, WebLoginActivity).putExtra(WebLoginActivity.KIND ("kind"), kind), 993)` ("Deezer and Apple Music sign in on the service's own website, as the desktop's sign-in window does").
  - `tidal`: `tidalLogin()` (outside this stretch).
  - `jellyfin`, `plex`, `subsonic`: `serverLogin(kind)` (outside this stretch).
- Signed in: `choose(MediaServer.label(kind), ...)` (title = the service's name) with, in order:
  1. `R.string.server_use` ("Show this source's music") -> `selectSource(kind); open("home");`.
  2. `R.string.server_sync` ("Sync the library again") -> `syncServer(kind)` (outside).
  3. `R.string.server_libraries` ("Choose music libraries") -> `chooseLibraries(kind)` (next reader). Only for `MediaServer.own(kind)` = `jellyfin`, `plex`, `subsonic`.
  4. `R.string.remote_players` ("Control another device") -> `pickPlayer(null)` (outside). Only for `jellyfin`.
  5. `R.string.deezer_profiles` ("Switch family profile") -> `deezerProfiles()` (1.11). Only for `deezer`.
  6. `R.string.server_logout` ("Disconnect") -> `confirmSignOut(R.string.server_logout, ...)`; on confirm, in order: stop playback if the current song's source is this kind (`PlaybackService.command(this,"stop")`); `MediaServer.forget(this,kind)`; `Offline.drop(this,kind)` (its downloads); if `WebAccount.is(kind)` `forgetHome(kind)`; if `kind=="deezer"` clear prefs file `deezer`; `library.synced(kind, emptyList)`; clear prefs file `kind+"_library"`; `loadPlaylists()`; if `source==kind` then `source="all"`; `drawTabs(); showRows();`.

### 1.11 Deezer family profiles (`deezerProfiles`, line 2668)

- Opened from the Deezer actions ("Switch family profile").
- Loading: `notice(getString(R.string.loading))` on the status line while `WebMusic.deezerProfiles(this)` runs on io. Back on main (dropped if `!alive`) the notice is cleared, then:
  - the call failed -> `toast(R.string.server_failed)`;
  - fewer than 2 profiles -> `toast(R.string.deezer_profiles_none)` ("This Deezer account has no other family profile");
  - otherwise a `dialog()` titled `R.string.deezer_profiles` with single-choice (radio) items, one per profile: `name` plus `" · " + detail` when `detail` is non-empty; the profile whose `current` is true is pre-selected; negative `R.string.cancel`.
- Picking an item closes the dialog. Picking the current one does nothing. Picking another: `notice(R.string.loading)`; on io `WebMusic.deezerSwitch(this, id)` (id = the profile's `id`); back on main (dropped if `!alive`): notice cleared; failure -> `toast(R.string.deezer_profile_failed)`; success -> `library.synced("deezer", emptyList)`; clear prefs file `deezer_library`; `loadPlaylists()`; `forgetHome("deezer")`; `deezerFollowed=null; deezerFollowedAsked=false;` (the followed-artists cache of the Artists page, fields outside this stretch); `toast(R.string.deezer_profile_switched)` ("Switched. Reading the library again…"); `showRows()`; `syncServer("deezer")`.

### 1.12 Local music: actions, clear, first-run question (`localActions` 2626, `removeLocal` 2636, `askLocalMusic` 2643)

- `localActions()`: opened by the Local music card and by Settings -> General -> "Music folder" row. `choose(R.string.local, ...)` with:
  1. `R.string.scan_music` ("Scan the phone's music") -> `scan()`.
  2. `R.string.import_music` ("Import music") -> `importMusic()`.
  3. `R.string.import_folder` ("Add a folder") -> `importFolder()`.
  Only when `library.read()` (the local songs) is not empty, also:
  4. `R.string.m3u_import` ("Import a playlist file (M3U)") -> `importM3u()`.
  5. `R.string.duplicates_find` ("Find duplicate songs") -> `duplicates()`.
  6. `R.string.local_remove_all` ("Clear the local music list") -> `removeLocal()`.
  (`scan`, `importMusic`, `importFolder`, `importM3u`, `duplicates` are outside this stretch.)
- `removeLocal()`: a `dialog()` titled `R.string.local_remove_all`, message `R.string.local_remove_all_detail`, negative `R.string.cancel`, positive `R.string.local_clear` ("Clear list"). On confirm: stop playback if the current song is local; `library.save(emptyList)` (the files on the phone are not touched); if `source=="local"` then `source="all"`; `drawTabs(); showRows(); toast(R.string.local_removed)`.
- `askLocalMusic()`: called from `onResume`. Asked at most once per install: if prefs `view` / `local_asked` is true, return; otherwise set it to true immediately; if the local list is not empty, return; otherwise after 700 ms (and only if still `alive && foreground`) show a `dialog()` titled `R.string.local_ask` ("Sync local music"), message `R.string.local_ask_detail`, negative `R.string.local_ask_later` ("Maybe later"), positive `R.string.scan_music` -> `scan()`.

### 1.13 Computer link: offer, pairing, link actions, sync (`offerDesktop` 2232, `pairDesktop` 2426, `desktopActions` 2414, `syncDesktop` 2391, `switchFollowing` 2324, `desktopTrouble` 2418)

"The computer" is desktop Sonora on the local network (`DesktopLink`, UDP discovery and TCP port 47855).

- Offer on opening (`offerDesktop`, called at the end of `onCreate`): skipped when already paired or prefs `view` / `desktop_never` is true. On io `DesktopLink.find()` (broadcast, about 1.6 s); nothing found -> nothing shown. Otherwise back on main (skipped if `!alive`, finishing, or paired meanwhile) a `dialog()` titled `R.string.desktop_link`, message `getString(R.string.desktop_offer, name)` with the first found computer's name; positive `R.string.desktop_offer_yes` ("Link") -> `pairDesktop()`; negative `R.string.desktop_offer_later` ("Not now") -> nothing (asked again next launch); neutral `R.string.desktop_offer_never` ("Don't ask again") -> `view/desktop_never = true`.
- Pairing dialog (`pairDesktop`): opened from the offer, from the Computer link card when not paired, from `desktopActions()` and `deviceMenu()` when not paired. A `dialog()` titled `R.string.desktop_pair`; body scrollable, form padding 22dp sides / 6dp top:
  1. Field host: hint `R.string.desktop_address_hint`, input `TYPE_CLASS_TEXT|TYPE_TEXT_FLAG_NO_SUGGESTIONS`.
  2. Field code: hint `R.string.desktop_code_hint` ("Pairing code (8 characters)"), input `TYPE_CLASS_TEXT|TYPE_TEXT_FLAG_CAP_CHARACTERS|TYPE_TEXT_FLAG_NO_SUGGESTIONS`.
  3. Note `R.string.desktop_pair_note` (12sp MUTED, x1.25, padding 4/10/4/0dp).
  - As the dialog opens, `DesktopLink.find()` runs on io; when it finds at least one computer (and still `alive`), the first one's address is put into the host field only if that field is still empty, its name is remembered, and the note becomes `getString(R.string.desktop_found, name) + "\n\n" + getString(R.string.desktop_pair_note)`. The code is never filled in.
  - Buttons: negative `R.string.cancel`; positive `R.string.desktop_pair_now` ("Pair"), which does not close by itself: host trimmed; code trimmed and upper-cased (`Locale.ROOT`); either empty -> `toast(R.string.desktop_pair_missing)`. Else the button is disabled and on io: `DesktopLink.ask(host, code, {"playback":"current-track"})` (a harmless question that proves the code), then `DesktopLink.keep(this, host, name, code)` where name = the discovered computer's name, or the typed host when none was discovered. Success, back on main (dropped if `!alive`): dismiss, `toast(R.string.desktop_paired)`, `showDeviceKeys()`, `showRows()`, and if `foreground` `awaitDesktop()`. Failure, back on main (dropped if `!alive`): button enabled again, `toast(desktopTrouble(e))`; dialog stays.
- `desktopWhy(e)` (static, line 2422) is the log-only counterpart: `DesktopLink.Refused.why`, or the exception's simple class name; it is used in the two log lines "desktop queue not read" (`takeFromDesktop`) and "desktop queue not sent" (`sendToDesktop`) and never shown.
- `desktopTrouble(e)` (static) maps `DesktopLink.Refused.why` to a toast string: `"refused"`->`R.string.desktop_wrong_code`; `"locked"`->`R.string.desktop_locked`; `"unreachable"` or `"unpaired"`->`R.string.desktop_unreachable`; `"version"`->`R.string.desktop_version`; `"signed-out"`->`R.string.desktop_signed_out`; anything else, or any other exception type->`R.string.desktop_failed`.
- Link actions (`desktopActions`): opened by the Computer link card and by the last row of the device menu. Not paired -> `pairDesktop()`. Paired -> `choose(R.string.desktop_link, ...)`:
  1. `R.string.desktop_follow_stop` ("Turn playback sync off") when `followOn()`, else `R.string.desktop_follow_start` ("Turn playback sync on") -> `switchFollowing()`: flips prefs `view` / `desktop_follow`; toast `R.string.desktop_follow_started` or `R.string.desktop_follow_stopped`; turning on calls `startFollowing()`; turning off calls `stopFollowing()`, sets `follow=null`, `computerPlayed=false`, and `updatePlayer()` if a computer song was showing.
  2. `R.string.desktop_sync` ("Sync favorites and history") -> `syncDesktop()`.
  3. `R.string.desktop_unpair` ("Unpair") -> immediately, no confirmation: `leaveDesktop(); DesktopLink.forget(this); FavoriteLink.forget(this); toast(R.string.desktop_unpaired); showDeviceKeys(); showRows();`.
- Favorites/history sync (`syncDesktop`): one at a time (`desktopSyncing`). `toast(R.string.desktop_syncing)`, then on io:
  1. `liked = DesktopLink.listed(this,"favorites",source)`; if the computer's current service is not one the phone shares (`source[0]==null`): `later(R.string.desktop_sync_service)` and stop.
  2. `missing` = the phone's favorites of that service (`library.favorites(service)`) whose key is not among the computer's liked songs.
  3. `here = library.addFavorites(liked)` (count of new favorites on the phone).
  4. For each missing song with a link (`DesktopLink.link(t)` not null): `DesktopLink.likeThere(this, link)`; success counts `sent`; a `DesktopLink.Refused` whose `why` is `unreachable`, `refused` or `locked` aborts the whole sync (rethrown); any other `Refused` counts `refused` and the loop goes on.
  5. `plays = library.addHistory(DesktopLink.listed(this,"history",source))`.
  6. Back on main (dropped if `!alive`): `showRows()`, then a long toast built by the code: `getString(R.string.desktop_synced, getString(sourceLabel(service)), here, sent, plays)` plus, when `refused>0`, `getString(R.string.desktop_sync_refused, refused)` appended directly.
  7. Any exception -> `later(desktopTrouble(e))`. In every case `desktopSyncing=false` is posted to main at the end. "Nothing is ever taken away on either side."

### 1.14 Playback device menu (`deviceMenu` 2455, `deviceRow` 2501, `chosen` 2514, `showDeviceKeys` 2250)

- The key: a `monitor` glyph (`R.drawable.up_monitor`, content description `R.string.playback_device`) kept in the field `barDevice`. Upright (`createPlayer`, line 1653) it sits in the mini player between the title/artist and the heart (44x44dp); sideways (`createBar`, line 197) it is the first key of the bottom bar's right-hand tools, before lyrics, queue and full screen (38x38dp). Its tap is `deviceMenu(barDevice)`. It is created (outside this stretch) visible only when `DesktopLink.paired(this)`; `showDeviceKeys()` re-applies that visibility after pairing and unpairing. The full-screen player has its own device key (`wideDevice`, outside this stretch) that also calls `deviceMenu` and is only created when paired; `showDeviceKeys()` does not touch it.
- `deviceMenu(anchor)`: not paired -> `pairDesktop()`. Otherwise a dropdown card (`menuWindow`, width set to 272dp) with, top to bottom:
  1. Heading `R.string.playback_device` (12sp MUTED, padding 10/6/10/4dp).
  2. Phone row: icon `R.drawable.up_smartphone`, name `R.string.desktop_take` ("Play on phone"), detail = `R.string.device_idle` ("Not playing") when `PlaybackService.current` is null, else `title` plus `" · " + artist` when the artist is non-empty. Marked chosen when the phone sounds (`current!=null && (playing||loading)`), evaluated once when the menu opens. Tap: dismiss; if the phone was sounding, nothing; else if the computer sounds (as last learned by this menu) or the phone has no song -> `takeFromDesktop()`; else (phone has a paused song and the computer is silent) `PlaybackService.command(this,"toggle")`.
  3. Computer row: icon `R.drawable.up_monitor`, name `R.string.desktop_send` ("Play on computer"), detail initially `R.string.desktop_asking` ("Asking the computer…"), not chosen. Tap: dismiss; if the computer does not sound and the phone has a song -> `sendToDesktop()`; otherwise nothing.
  4. Soloist row, only when the phone's current song is a Spotify song and `SpotifyWeb.ready(this)`: icon `R.drawable.up_spotify`, name `R.string.soloist_play` ("Soloist on the computer"), detail initially `R.string.soloist_asking` ("Asking Spotify…"). Tap: dismiss, `playOnSoloist(null)`.
  5. A rule (`menuRule`).
  6. Only when the phone has a current song and `Casting.can(this, song)`: `menuRow(R.drawable.up_external, MUTED, R.string.cast_to ("Cast to a device"))` -> dismiss, `cast(song)` (outside).
  7. `menuRow(R.drawable.up_settings, MUTED, R.string.desktop_link)` -> dismiss, `desktopActions()`.
- After the menu is shown, on io `DesktopLink.current(this)`; back on main (dropped if `!alive` or the menu is no longer showing): failure -> the computer row's detail becomes `getString(desktopTrouble(e))`. Success: song = `DesktopLink.shown(current)` (null when it plays nothing); the computer sounds when its `state` is `"playing"` or `"loading"`; detail becomes `R.string.device_idle` with no song, else `title` + (`" · " + artist` if non-empty) + (`" · " + R.string.remote_paused` when it does not sound); when it sounds the row is marked chosen.
- When the Soloist row exists, also on io `SpotifyWeb.soloist(SpotifyWeb.devices(this))`; back on main (same guards): detail becomes `R.string.soloist_unreachable` on failure; `R.string.soloist_missing` when Spotify lists no Soloist; else `R.string.in_use` when the device's `is_active` is true, `R.string.device_idle` otherwise; an active Soloist row is marked chosen.
- `deviceRow(mark, label, detail, chosen, action)`: horizontal, vertically centred, padding 10/8/10/8dp, min height 52dp; icon 19x19dp tinted TEXT; a column (weight 1, 12dp left / 8dp right padding) with the name (14sp TEXT, single line, ellipsis) and under it (2dp gap) the detail (12sp MUTED, max 2 lines, ellipsis); the detail `TextView` is kept as the row's tag so it can be rewritten later. Clipped to an 8dp rounded outline, ripple background, clickable, focusable, content description = the label.
- `chosen(row)`: marks a device row as the one that sounds: name semibold, a tick `R.drawable.up_check` (TEXT, 15x15dp) appended at the end, background `ROW_ACTIVE` rounded 8dp under the ripple. Idempotent (a row that already has its tick, i.e. more than 2 children, is left alone). A row is never un-chosen while the menu is open.

### 1.15 Moving the song between phone, computer and Soloist (`takeFromDesktop` 2522, `sendToDesktop` 2553, `playOnSoloist` 2597)

- `takeFromDesktop()` ("Play on phone"; also run when the computer pushes a song to the phone over the waiting connection, see 4): on io
  1. `now = DesktopLink.current(this)`; null -> `later(R.string.desktop_idle)` ("The computer is not playing anything."), stop.
  2. `song = DesktopLink.track(now)` (null when the song is from a service the phone does not share; only Spotify and YouTube ids map); `at = now.optLong("position")*1000` ms.
  3. If the song is usable and `signedIn(song.source)`: `after = DesktopLink.queued(this, song.source, before)` (fills `before` with what played before it); a failure here is only logged ("Without it the song is still taken").
  4. A JSON array is built: every `before` track's `json()`, the song, every `after` track; `stands = before.size()` is the song's index.
  5. Back on main (dropped if `!alive`): if the song is null or its service is not signed in -> `toast(R.string.desktop_cannot_take)`, stop. Else on io `DesktopLink.playback(this,"pause")` (errors ignored), and only after that returned, `main.postDelayed` with 700 ms for a Spotify song, 0 ms otherwise (dropped if `!alive`): `startForegroundService(Intent(this, PlaybackService).setAction("widget_recent").putExtra("tracks", array.toString()).putExtra("index", stands).putExtra("at", at))` then `toast(R.string.desktop_taken)` ("Now playing on the phone.").
  6. Any exception in steps 1-4 -> `later(desktopTrouble(e))`.
- `sendToDesktop()` ("Play on computer"): on main first: no current song -> `toast(R.string.desktop_nothing)`; `DesktopLink.link(song)` null (not Spotify or YouTube) -> `toast(R.string.desktop_cannot_send)`. Captured on main: position in whole seconds (`PlaybackService.position/1000`), whether the phone sounds, a copy of the queue (`PlaybackService.queue()`), the song's index (`PlaybackService.index()`). Then on io:
  1. `DesktopLink.onService(this, song.source)` (switches the computer to that service; may take several seconds; refused when it has no account there).
  2. If the phone sounded: `startService(Intent(this, PlaybackService).setAction("widget_pause"))` and remember it was stopped.
  3. For a Spotify song: if the phone sounded, sleep 700 ms; then `PlaybackService.yielded=true`.
  4. `taken = DesktopLink.play(this, link, seconds)`. True means the computer took the song over as one playing elsewhere on the account, which brings that player's queue with it; then no queue is sent.
  5. When `!taken` and the phone's index is >= 0, the queue is sent (any failure in this block is only logged; "The song is already there: a queue that does not follow it is no reason to bring the song back"):
     - `theirs = DesktopLink.suggestions(this, song.source)`: rows of `[key, uid]`, the songs the computer has only suggested after its queue.
     - `end`: starting from the end of the phone's queue, step back while the track's key is among the suggestions' keys, at most `theirs.size()` steps. The tail `[end, size)` is "left to the computer and not sent as well, or it would play there twice".
     - For each index i from `end` to the current index inclusive (the part of that tail the phone has already played): the first remaining suggestion row with the same key is removed on the computer with `DesktopLink.unline(this, uid)` and dropped from the list.
     - `next`: for every index after the current one, tracks of the same source as the song that have a link are counted (`more`); those with index `< end` are added to `next` up to `DesktopLink.QUEUE_LIMIT` = 100 links.
     - When `more > 0`: `DesktopLink.line(this, next)` (replaces what the computer had lined up; with an empty list it only clears its queue, its own suggestions stay).
  6. `later(R.string.desktop_sent)` ("Sent to the computer.").
  7. Any exception in 1-4 (including the interrupted sleep): `PlaybackService.yielded=false`; back on main (dropped if `!alive`): if the phone had been paused in step 2, `PlaybackService.command(this,"toggle")` to start it again; `toast(desktopTrouble(e))`.
- `playOnSoloist(device)` (device = Soloist's Spotify device id, or null to look it up; called with null from the device menu and with an id from the Spotify Connect devices dialog outside this stretch): on main: `first = SpotifyWeb.uri(PlaybackService.current)`; null (no song, or not a Spotify song) -> `toast(R.string.desktop_nothing)`. Captured: position in ms, whether the phone sounds, queue copy, index. `uris` = the current song's uri followed by the uris of the songs after it in the queue (non-Spotify songs skipped; only when the index is >= 0), at most `SpotifyWeb.PLAY_LIMIT` = 50 in total. Then on io:
  1. If `device` is null: `SpotifyWeb.soloist(SpotifyWeb.devices(this))`; none -> `later(R.string.soloist_missing)`, stop (the phone was not paused yet); else its `id`.
  2. If the phone sounded: `startService(... "widget_pause")`, remember, sleep 700 ms.
  3. `PlaybackService.yielded=true`.
  4. `SpotifyWeb.play(this, id, uris, 0, positionMs)`; then `later(R.string.soloist_started)`.
  5. On any exception: `code = SpotifyWeb.status(e)` (HTTP status or 0); `PlaybackService.yielded=false`; back on main: if the phone had been paused, `PlaybackService.command(getApplicationContext(),"toggle")` — this runs even when the activity is gone ("The phone goes on with the song, Sonora's window open or not"); then, only if `alive`, toast `R.string.soloist_refused` for 401 or 403, `R.string.soloist_missing` for 404, else `R.string.soloist_failed`.

### 1.16 Playback sync / follow mode: the player shows and steers the computer (`follow` and the `now*` accessors 2255-2276, `control` 2278, `act` 2290, `seekNow` 2304, `followTick` 2311, `startFollowing` 2322, `stopFollowing` 2323, `askComputer` 2329, `followed` 2343, `awaitDesktop` 2373, `leaveDesktop` 2381, `favoritesMoved` 2380)

There is no separate screen: while the paired computer plays and the phone is silent, the ordinary player (mini player, bottom bar, full-screen player, lyrics) shows the computer's song, time, shuffle/repeat/liked state "as if it played here", and its keys act on the computer. "Play on phone" in the device menu moves the sound over.

- `follow` (a `Track` with source `"desktop"`, built by `DesktopLink.shown`) is non-null while a computer song is to be shown. `following()` = `follow!=null && !sounding()`; `sounding()` = `PlaybackService.current!=null && (playing||loading)`. So the phone's own playback always wins the display.
- Every part of the player reads through these accessors (they are called all over the file):
  - `nowTrack()`: `follow` when following, else `PlaybackService.current`.
  - `nowPlays()`: `followPlaying` / `PlaybackService.playing`.
  - `nowLoading()`: false when following, else `PlaybackService.loading`.
  - `nowShuffle()`: `followShuffle` / `PlaybackService.shuffle`.
  - `nowRepeat()`: `followRepeat` / `PlaybackService.repeat` (0 off, 1 all, 2 one).
  - `nowDuration()`: `followDuration` / `PlaybackService.duration` (ms).
  - `nowPosition()`: `PlaybackService.position` when not following; when following `followPosition + (followPlaying ? elapsedRealtime - followAt : 0)`, capped at `followDuration` when that is > 0 ("The computer says its time in whole seconds, once a second: between its answers the time runs on here").
  - The liked state shown while following is `followLiked`; the artist line then reads `R.string.desktop_playing_there` with the computer's name instead of the source label; the heart toggles the like on the computer (those three are drawn/handled outside this stretch).
- `control(action)`: what every player key calls with `"toggle"`, `"next"`, `"previous"`, `"shuffle"`, `"repeat"`. Normally it is `act(action)`. Special case: when not following, the computer has not answered since the window came to the front (`!followKnown`), the phone is silent, the computer's song was the one shown last (`followedLast()`), sync is on and a computer is paired — the computer is asked first on io (`DesktopLink.current`, failure ignored); back on main (dropped if `!alive`) a non-null answer is first taken in with `followed(current,false)`; then `act(action)` runs whether or not there was an answer, "so the key lands on its paused song when that is the one to go on with".
- `act(action)`: not following -> `PlaybackService.command(this, action)`. Following -> on io: `"shuffle"` -> `DesktopLink.shuffle(this)`; `"repeat"` -> `DesktopLink.repeat(this, mode)` with mode cycling from the repeat state captured on main: 0 -> `"all"`, 1 -> `"one"`, 2 -> `"off"`; anything else -> `DesktopLink.playback(this, action)`. Failure -> `later(desktopTrouble(e))`. In every case `askComputer()` is then posted to main.
- `seekNow(toMs)`: what the seek bars and a tap on a synced lyric line call. Not following -> `PlaybackService.seek(toMs)`. Following -> `followPosition=toMs; followAt=now` at once (so the bar does not jump back), then on io `DesktopLink.seek(this, toMs/1000)` (whole seconds); failure -> `later(desktopTrouble(e))`; then `askComputer()` on main.
- Polling (`followTick`): runs every 500 ms on main while `alive && foreground && followOn() && paired`; when any of those is false the tick simply does not re-post itself. Each run: `n = followTicks++`; divisor = if `follow!=null || computerPlayed`: 10 when `DesktopLink.tells()` else 2; else if `followLost>=3`: 20; else 30 when `tells()` else 6. If `n % divisor == 0` -> `askComputer()`; otherwise, if following and `followPlaying`, `updatePlayer()` (the time runs on). In seconds: asked every 1 s while its song matters (every 5 s when the computer announces changes itself), every 10 s when it has stopped answering, otherwise every 3 s (15 s when it announces changes).
- `startFollowing()`: removes the tick, `followTicks=0`, `followKnown=false`, and posts the tick if sync is on and a computer is paired. `stopFollowing()`: removes the tick.
- `askComputer()`: no-op unless `alive && foreground && followOn() && paired`. If an ask is in flight (`followBusy`) it sets `followAgain=true` and returns. Else `followBusy=true; followAgain=false`; on io `DesktopLink.current(this)`; back on main: `followBusy=false`; if `alive && followOn()` -> `followed(current, failed)`; then if `followAgain` and the ask did not fail -> `askComputer()` again.
- `followed(current, lost)`: takes in an answer (`current` = the computer's JSON or null for "plays nothing"; `lost` = the ask failed):
  1. A failed ask increments `followLost`; the first two in a row are ignored entirely (the song stays). The third and later go on with `current=null`. A successful ask resets `followLost=0`.
  2. `song = DesktopLink.shown(current)`; `plays` = song present and `state` is `"playing"` or `"loading"`; `here = sounding()`.
  3. One of the two sounds: when `plays && here && followKnown` and neither side is Spotify (the computer's `provider` is `"spotify"`, or the phone's current song is a Spotify song): if the computer was not playing at the previous answer and the phone was (`!computerPlayed && phoneSounded`) -> the computer just started -> `PlaybackService.command(this,"pause")` (phone pauses); else if the phone was not sounding at the previous answer (`!phoneSounded`) -> the phone just started -> on io `DesktopLink.playback(this,"pause")` (errors ignored). If both were already playing at the previous answer nothing is paused.
  4. `computerPlayed=plays; phoneSounded=here; followKnown=true`.
  5. `last = followedLast()`. If the phone sounds and `last` is true: write `view/desktop_follow_last=false` and treat `last` as false.
  6. If the phone is silent, the computer has a song, and (`plays` or a computer song was already showing or `last`): write `view/desktop_follow_last=true` if not already; if the song's key differs from the one showing, `follow=song` (fresh). Time: `said = current.optLong("position")*1000`; `guess` = the locally running time; `followPosition=said; followAt=now` only when the song is fresh, or the computer is not playing, or it was not playing before, or `|said-guess| > 1500` ms ("Its whole seconds are not let pull the time back and forth: the time here is put right only when it is off"). Then `followDuration=song.duration; followPlaying=plays; followShuffle=current.optBoolean("shuffle"); followLiked=current.optBoolean("liked");` repeat from `current.optString("repeat","off")` lower-cased: `"one"`->2, `"off"`->0, anything else->1.
  7. Otherwise `follow=null`.
  8. If a computer song was showing before or is showing now -> `updatePlayer()`.
- `awaitDesktop()` (called from `onResume`, and after a successful pairing while in front): `startFollowing()`; then, if no waiting connection exists and a computer is paired: a one-element `Socket[]` is stored in `desktopWait` and a new thread named `"desktop-link"` runs `DesktopLink.await(getApplicationContext(), open, pushed, reached, liked, played)` with:
  - `pushed` (the computer asks the phone to go on with its song): on main, if `alive && foreground && desktopWait==open` -> `takeFromDesktop()`.
  - `reached` (each time the computer is reached) and `liked` (each time its liked songs change): both `FavoriteLink.sync(getApplicationContext(), library, this::favoritesMoved)`, run on the `"desktop-link"` thread.
  - `played` (each time what it plays changes): on main, if `desktopWait==open` -> `askComputer()`.
- `favoritesMoved()`: posted to main; if `alive`: `showRows(); updatePlayer();`.
- `leaveDesktop()` (called from `onPause` and on unpair): `stopFollowing()`; takes `desktopWait` and nulls it; under `synchronized(open)` takes the socket out of the array and nulls the slot (which tells `DesktopLink.await` to stop); closes the socket on io, errors ignored. "The connection the computer pushes a song over … is held only while this app is in front."

### 1.17 Language picker and language packs (`LANGUAGE_TAGS` 2009, `LANGUAGE_NAMES` 2010, `language` 2012, `languageName` 2016, `languageActions` 2095, `deleteLanguages` 2108, `confirmDelete` 2113, `moreLanguages` 2118, `packActions` 2140, `installLanguage` 2146, `removeLanguage` 2160, `setLanguage` 2168)

- Entry: Settings -> General -> group "Language" -> row `R.string.language` whose value is `languageName(language())` with a chevron; tap -> `languageActions()`.
- Built-in languages (index-aligned constants): tags `""`, `"zh-TW"`, `"zh-CN"`, `"en"`, `"ja"`, `"ko"`, `"es"`; names `null`, `"繁體中文"`, `"简体中文"`, `"English"`, `"日本語"`, `"한국어"`, `"Español"` (each named in itself, never translated). Index 0 is "follow the phone".
- `language()`: the tag chosen for Sonora, empty while it follows the phone. Android 13+ (SDK >= 33): `LocaleManager.getApplicationLocales()`; empty list -> `""`, else the first locale's `toLanguageTag()`. Below 33: prefs `view` / `language` (default `""`).
- `languageName(tag)`: (1) a built-in tag (case-insensitive match against indices 1..6) -> its name; (2) `Languages.name(this, tag)` when a pack with that tag is installed; (3) for a non-empty tag in another spelling (such as `zh-Hant-TW` or `de-AT`): the installed pack `Languages.tagFor(this, LocaleList(locale))` picks, if any -> its name; else the first built-in whose language equals the locale's language, where for `zh` the script decides: traditional (script `Hant`, or no script and country `TW`, `HK` or `MO`) matches only `zh-TW`, anything else only `zh-CN`; (4) otherwise `R.string.language_system` ("System").
- `languageActions()`: a `dialog()` titled `R.string.language` with a plain list (the current choice is not marked) and negative `R.string.cancel`:
  1. `R.string.language_system` ("System") -> `setLanguage("")`.
  2. The six built-in names -> `setLanguage(tag)`.
  3. Every installed pack (`Languages.installed(this)`: `[tag, name]` pairs in name order), shown by name -> `setLanguage(tag)`.
  4. `R.string.language_more` ("More languages…") -> `moreLanguages()`.
  5. Only when at least one pack is installed: `R.string.language_delete` ("Remove a downloaded language…") -> `deleteLanguages()`.
- `deleteLanguages()`: nothing when no pack is installed; else a `dialog()` titled `R.string.language_delete` listing the installed packs by name, negative `R.string.cancel`; tap -> `confirmDelete(tag, name)`.
- `confirmDelete(tag, name)`: a `dialog()` titled with the pack's name, message `getString(R.string.language_delete_ask, name)`, positive `R.string.language_remove` ("Remove language") -> `removeLanguage(tag)`, negative `R.string.cancel`.
- `moreLanguages()`: guarded by `languagesAsked` (a second tap while the list loads does nothing). Loading: `notice(getString(R.string.loading))`. On io `Languages.available()` (the index published on GitHub). Failure: back on main `languagesAsked=false`; unless destroyed: notice cleared and `toast(R.string.language_list_failed)`. Success, back on main: `languagesAsked=false`; dropped if finishing or destroyed; notice cleared; a `dialog()` titled `R.string.language_more` listing each pack by `pack.name`, with `"  ✓"` appended (two spaces, U+2713) when it is installed and its `sha256` equals (ignoring case) `Languages.installedSha(this, tag)`, or `"  ↻"` (two spaces, U+21BB) when installed with a different checksum (a newer version is published); negative `R.string.cancel`; tap -> `packActions(pack)`.
- `packActions(pack)`: a pack that is not installed, or installed with a different checksum, is installed at once (`installLanguage(pack)`). An up-to-date installed pack opens a `dialog()` titled `pack.name` with the items `R.string.language_use` ("Use") -> `setLanguage(pack.tag)` and `R.string.language_remove` -> `confirmDelete(pack.tag, pack.name)`; negative `R.string.cancel`.
- `installLanguage(pack)`: a SHORT toast `getString(R.string.language_installing, pack.name)` ("Downloading %1$s…"); on io `Languages.install(this, pack)`. Failure: back on main, unless destroyed, `toast(R.string.language_install_failed)`. Success, back on main (dropped if destroyed): if the pack's tag is the chosen language (`language()`), or is the pack that the languages asked for resolve to (`Languages.tagFor(this, Languages.wanted(this, configuration))`) -> `recreate()` ("a newer copy of the language on screen shows at once"); otherwise `setLanguage(pack.tag)` ("a new language is switched to").
- `removeLanguage(tag)`: notes whether that pack is the one on screen (`tagFor(wanted(...))`), calls `Languages.remove(this, tag)`, then: if the tag is the chosen language -> `setLanguage("")` (back to the phone's own); else if it was the one on screen -> `recreate()`.
- `setLanguage(tag)`: no-op when the tag equals (ignoring case) `language()`. Otherwise writes prefs `view` / `language` = tag (on every Android version), then on SDK >= 33 `LocaleManager.setApplicationLocales(tag.isEmpty() ? LocaleList.getEmptyLocaleList() : LocaleList.forLanguageTags(tag))` (the system keeps the choice and applies it to the whole app, widget and notification included, and restarts the activity); below 33 `recreate()` (the choice is kept here and applies to this screen through `attachBaseContext`).

### 1.18 Updates (`updateAsking` 2035, `updatesAuto` 2036, `updatePreviews` 2038, `checkUpdate` 2041, `installUpdate` 2069, `megabytes` 2093)

- Entry points: `checkUpdate(false)` in `onCreate` (automatic); `checkUpdate(true)` from Settings -> General -> group `R.string.updates` -> row `"Sonora " + versionName` with detail `R.string.update_check` ("Check for updates"). The two switches in that group (built outside this stretch) write prefs `view` / `update_auto` and `view` / `update_preview`, read here by `updatesAuto()` (default true) and `updatePreviews()` (default false: also offer versions handed out for testing).
- `checkUpdate(asked)`:
  1. Return if a check is in flight (`updateAsking`).
  2. Automatic check (`!asked`) returns when `update_auto` is off or the last check was less than 24 hours ago (`|now - updates/checked| < 24*3600*1000`).
  3. `updateAsking=true`; on io `Updates.newer(this, updatePreviews())` -> an `Updates.Release` or null.
  4. Back on main: `updateAsking=false`; dropped if `!alive`.
     - Failure: `toast(R.string.update_failed)` only when asked; the check time is not written.
     - Success: write `updates/checked = now`.
     - No newer release: `toast(R.string.update_none)` ("You have the latest version") only when asked.
     - A newer release: when not asked and `updates/later` equals `release.key()` or `release.version` -> nothing (the listener put this one off). Otherwise a `dialog()` titled `R.string.updates`, message `getString(R.string.update_available, release.name(), Updates.installedName(this, release))` ("Sonora %1$s is available. You have %2$s.") followed, when `release.notes` is non-empty, by `"\n\n" + getString(R.string.update_whats_new) + "\n" + release.notes`; positive `R.string.update_install` ("Download and install") -> `installUpdate(release)`; negative `R.string.update_later` ("Later") -> `updates/later = release.key()`. Dismissing the dialog any other way writes nothing.
- `installUpdate(release)`: a `dialog()` titled `R.string.update_downloading`, not cancelable (back / outside do nothing), body (padding 24/12/24/0dp): a horizontal `ProgressBar` (max 1000, indeterminate at first, tinted PRIMARY) and under it (8dp) a count text (13sp MUTED, initially empty); one button, negative `R.string.cancel`, which sets an `AtomicBoolean cancelled` (and closes the dialog). On io: `Updates.download(this, release, progress, cancelled)`; each progress report `(done, total)` (about four a second) is posted to main and, if `alive` and the dialog still shows: when `total > 0` the bar becomes determinate at `min(1000, done*1000/total)`; the count reads `megabytes(done) + " / " + megabytes(total) + " MB"` when the total is known, else `megabytes(done) + " MB"`. When the download returns: the dialog is dismissed on main and `Updates.install(this, apk)` runs on the io thread (hands the APK to the system installer, which asks the user). On any exception: dialog dismissed on main, and `toast(R.string.update_download_failed)` only if `alive` and the user did not cancel.
- `megabytes(bytes)` (static): `String.format(Locale.ROOT, "%.1f", bytes/1048576.0)` — one decimal, dot separator in every language.

### 1.19 Avatar import (`avatarPicked`, line 1790)

- Called from `onActivityResult` for request code `AVATAR` (= 18, the image pickers launched by `avatarActions` in the previous stretch) when the result is `RESULT_OK` and carries a data `Uri`.
- On io: reads the picture, "keeps its middle as a square of 256 pixels in the app's own files, and shows it. Nothing else of it is kept."
  1. Decode. SDK >= 28: `ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri))` with `ALLOCATOR_SOFTWARE` and a target size scaled by `min(1, 256 / min(width,height))` (each side at least 1 px) — the decoder applies the EXIF rotation and shrinks while reading. Below 28: `BitmapFactory` in two passes (bounds first), `inSampleSize` doubled while `min(outWidth,outHeight)/(inSampleSize*2) >= 256`; no rotation handling on this path.
  2. A null bitmap is a failure.
  3. Crop the centred square of side `min(width,height)`; if the side is not exactly 256, scale it to 256x256 with filtering (a smaller picture is scaled up).
  4. Write JPEG quality 90 to `filesDir/avatar.part`, then rename it to `filesDir/avatar.jpg`; if the rename fails the part file is deleted and it is a failure.
  5. Any `Throwable` is logged (`"avatar " + class name`) and counts as failure.
- Back on main (dropped if `!alive`): failure -> `toast(R.string.avatar_failed)` ("That picture could not be used."); success -> `avatarChanged(bitmap)` (previous stretch: caches the bitmap, puts it on the title-bar account icon, redraws the `accounts` page if it is showing).

### 1.20 Toasts raised in this stretch (all `LENGTH_LONG` unless noted)

`R.string.avatar_failed`; `R.string.scrobble_key_refused`; `R.string.scrobble_failed`; `account.status` (whatever string id the Spotify account holds); `R.string.spotify_client_invalid`; `R.string.update_failed`; `R.string.update_none`; `R.string.update_download_failed`; `R.string.language_list_failed`; `R.string.language_installing` (SHORT, with the pack name); `R.string.language_install_failed`; `R.string.desktop_follow_started`; `R.string.desktop_follow_stopped`; `R.string.desktop_syncing`; `R.string.desktop_sync_service`; `R.string.desktop_synced` (+ `R.string.desktop_sync_refused`); `R.string.desktop_unpaired`; `R.string.desktop_pair_missing`; `R.string.desktop_paired`; `R.string.desktop_idle`; `R.string.desktop_cannot_take`; `R.string.desktop_taken`; `R.string.desktop_nothing`; `R.string.desktop_cannot_send`; `R.string.desktop_sent`; the six `desktopTrouble` strings (`desktop_wrong_code`, `desktop_locked`, `desktop_unreachable`, `desktop_version`, `desktop_signed_out`, `desktop_failed`); `R.string.soloist_missing`; `R.string.soloist_started`; `R.string.soloist_refused`; `R.string.soloist_failed`; `R.string.local_removed`; `R.string.server_failed`; `R.string.deezer_profiles_none`; `R.string.deezer_profile_failed`; `R.string.deezer_profile_switched`. Indirectly: `R.string.sync_diagnostics_copied` (by `SyncDiagnostics.copy`), `R.string.open_link_failed` (by `openUrl`).

---

## 2. STATE

### 2.1 Fields and constants declared in this stretch

| name | line | type | meaning | changed by |
|---|---|---|---|---|
| `SCROBBLE` | 1854 | `static final int` = 994 | request code of the Last.fm / Libre.fm approval page | constant |
| `SCROBBLE_NAMES` | 1855 | `static final String[]` = `{"Last.fm","Libre.fm","ListenBrainz","Maloja","teal.fm"}` | display names, index-aligned with `Scrobbler.SERVICES` = `{"lastfm","librefm","listenbrainz","maloja","tealfm"}` | constant |
| `scrobbleTyped` | 1879 | `JSONObject` | what was typed in the link form for the service being approved on its web page, "held until that page comes back" | set in `scrobbleConnect`; cleared in `scrobbleApproved` |
| `scrobbleFor` | 1879 | `String` | the service id being approved | same |
| `LANGUAGE_TAGS` | 2009 | `static final String[]` = `{"","zh-TW","zh-CN","en","ja","ko","es"}` | the languages the app carries; first = follow the phone | constant |
| `LANGUAGE_NAMES` | 2010 | `static final String[]` = `{null,"繁體中文","简体中文","English","日本語","한국어","Español"}` | their names | constant |
| `updateAsking` | 2035 | `boolean` | an update check is in flight | `checkUpdate` |
| `languagesAsked` | 2117 | `boolean` | the pack list is being fetched | `moreLanguages` |
| `words` | 2175 | `final Languages.Holder` | cache of this activity's resources with the language pack laid over them | internal to `Languages.Holder` |
| `desktopWait` | 2247 | `java.net.Socket[]` (one element) or null | the waiting connection to the computer; non-null only while the app is in front and paired | `awaitDesktop` sets; `leaveDesktop` clears |
| `barDevice` | 2248 | `View` | the playback-device key of the mini player / bottom bar | assigned in the layout builders outside this stretch (`createBar` line 225 sideways, `createPlayer` line 1662 upright); visibility by `showDeviceKeys` |
| `follow` | 2255 | `Track` or null | the computer's song shown in the player; null "while the computer plays nothing, while the phone sounds itself, or with playback sync turned off" | `followed`, `switchFollowing` |
| `followPlaying` | 2256 | `boolean` | the computer's song is playing or loading | `followed` |
| `followShuffle` | 2256 | `boolean` | the computer's shuffle state | `followed` |
| `followLiked` | 2256 | `boolean` | the computer's song is liked there | `followed` |
| `followBusy` | 2256 | `boolean` | an ask to the computer is in flight | `askComputer` |
| `followKnown` | 2256 | `boolean` | the computer has answered at least once since the window came to the front | reset by `startFollowing`; set by `followed` |
| `computerPlayed` | 2256 | `boolean` | the computer was playing at the previous answer | `followed`, `switchFollowing` |
| `phoneSounded` | 2256 | `boolean` | the phone was sounding at the previous answer | `followed` |
| `followRepeat` | 2257 | `int` | the computer's repeat: 0 off, 1 all, 2 one | `followed` |
| `followLost` | 2257 | `int` | consecutive failed asks | `followed` |
| `followTicks` | 2257 | `int` | counter of 500 ms ticks | `followTick`, `startFollowing` |
| `followPosition` | 2258 | `long` ms | the computer's position at time `followAt` | `followed`, `seekNow` |
| `followAt` | 2258 | `long` | `SystemClock.elapsedRealtime()` when `followPosition` was set | `followed`, `seekNow` |
| `followDuration` | 2258 | `long` ms | the computer's song duration | `followed` |
| `followTick` | 2311 | `final Runnable` | the 500 ms polling tick | posted by `startFollowing`, removed by `stopFollowing` |
| `followAgain` | 2328 | `boolean` | a change was announced while an ask was in flight; ask once more | `askComputer` |
| `desktopSyncing` | 2387 | `boolean` | a favorites/history sync is running | `syncDesktop` |
| `serverBusy` | 2651 | `final Set<String>` | the media-server kinds whose library is being read; used by `syncServer` (next stretch) and by the pull-to-refresh watcher | `syncServer` |

None of these is saved in an instance-state bundle. The activity handles `orientation|screenSize|keyboardHidden` itself (manifest), so a rotation keeps all fields; `recreate()` (language change) and process death lose them — only the preferences and files below survive.

### 2.2 SharedPreferences read or written directly in this stretch

| file | key | type | default | meaning | where |
|---|---|---|---|---|---|
| `view` | `language` | String | `""` | chosen language tag; empty = follow the phone. The source of truth below Android 13; still written on 13+ | read `language()` (<33), `attachBaseContext` (<33); written `setLanguage` |
| `view` | `update_auto` | boolean | true | check for updates automatically on opening | read `updatesAuto()` (written by the settings switch outside) |
| `view` | `update_preview` | boolean | false | also offer preview/test versions | read `updatePreviews()` (written by the settings switch outside) |
| `view` | `desktop_never` | boolean | false | never offer to link with a computer found on the network | read/written `offerDesktop` |
| `view` | `desktop_follow` | boolean | true | playback sync with the paired computer is on | read `followOn()`; written `switchFollowing` |
| `view` | `desktop_follow_last` | boolean | false | the computer's song was the one shown last (not a phone song): "kept across a restart, so that a computer left paused still shows here, and the play key goes on with its song and not the phone's" | read `followedLast()`; written `followed` |
| `view` | `local_asked` | boolean | false | the first-run "scan local music?" question has been asked | `askLocalMusic` |
| `updates` | `checked` | long (ms since epoch) | 0 | time of the last successful update check | `checkUpdate` |
| `updates` | `later` | String | `""` | `Release.key()` (`version+"+"+build`, plus `"p"` for a preview) of the release the listener put off; when reading, a stored value equal to the bare `release.version` is matched as well | `checkUpdate` |
| `spotify_library` | `sync_status` | String | `""` | last sync status text of Spotify, shown on the accounts page | read `accountsPage` |
| `youtube_library` | `sync_status` | String | `""` | same for YouTube Music | read `accountsPage` |
| `spotify_library` | (whole file) | | | cleared on Spotify sign-out and on a Client ID change | `spotifyActions`, `spotifyClient` |
| `youtube_library` | (whole file) | | | cleared on YouTube sign-out | `youtubeActions` |
| `<kind>_library` (`applemusic_library`, `tidal_library`, `deezer_library`, `jellyfin_library`, `plex_library`, `subsonic_library`) | (whole file) | | | cleared on that service's sign-out; `deezer_library` also on a profile switch | `serverActions`, `deezerProfiles` |
| `deezer` | (whole file) | | | cleared on Deezer sign-out (holds the chosen family `profile`) | `serverActions` |

Read or written through other classes from this stretch (formats owned by those classes, listed so they are not lost): prefs `scrobbling` keys `on_<service>` (boolean, default true), `source_<source>` (boolean, default true), `refused_<service>` (boolean, default false) via `Scrobbler`; secure store `scrobble_<service>` via `Scrobbler`; prefs `desktop` keys `host`, `name` (String) and secure store `desktop_link` (the pairing code) via `DesktopLink.keep/forget/paired/name`; prefs `languages` keys `sha_<tag>`, `name_<tag>` and files `filesDir/languages/<tag>.json` via `Languages`; prefs `deezer` key `profile` via `WebMusic.deezerSwitch`; the Spotify Client ID via `SpotifyWeb.clientId` / `SpotifyAccount.useClient`.

### 2.3 Files

- `filesDir/avatar.jpg`: the listener's picture, a 256x256 JPEG (quality 90). Written by `avatarPicked` through the temporary `filesDir/avatar.part` (write, then rename). Read and deleted by the previous stretch (`avatar()`, `avatarActions`).
- The downloaded update APK: location owned by `Updates.download`.

### 2.4 System-held state

- Android 13+: the per-app locale list held by `LocaleManager` is the language choice.
- All WebView cookies are removed on YouTube sign-out.

---

## 3. CALLS OUT

Thread legend: [main] = called on the main thread; [io] = on the `io` executor; [link] = on the `"desktop-link"` thread. "-> main" = result handled in a `main.post`.

### Scrobbler
- `Scrobbler.SERVICES` [main]: the row order of the Scrobbling page; index for `scrobbleName`.
- `Scrobbler.linked(ctx, service)`, `name(ctx, service)`, `keyRefused(ctx, service)`, `enabled(ctx, service)`, `scrobbles(ctx, source)` [main]: drawn on the Scrobbling page.
- `Scrobbler.setEnabled(ctx, service, on)` [main], from the service switch. `Scrobbler.setScrobbles(ctx, source, on)` [main], from the source switch.
- `Scrobbler.forget(ctx, service)` [main], from the Disconnect dialog; followed by `showRows()`.
- `Scrobbler.begin(service, typed)` [io] -> JSON with `url` and `callback` -> main: opens `ScrobbleLoginActivity`. Failure -> toast.
- `Scrobbler.connect(ctx, service, typed)` [io] -> main: dismiss, redraw. Failure -> toast, dialog stays.
- `Scrobbler.finish(ctx, service, typed, token)` [io] -> main: toast on failure, redraw.

### SyncDiagnostics
- `SyncDiagnostics.code(e)` [io]: failure code of a scrobbler link; compared with `"scrobble_key_refused"`.
- `SyncDiagnostics.copy(ctx)` [main]: the "Copy sync diagnostics" button.

### ScrobbleLoginActivity, YouTubeLoginActivity, WebLoginActivity
- Started for result with codes 994, 992, 993 (see 4).

### MediaServer
- `MediaServer.KINDS` [main]: account menu rows, scrobble source rows.
- `MediaServer.ready(ctx, kind)` [main]: account menu, accounts page cards, service marks, scrobble sources, `serverActions`, the preview note (for `deezer`, `applemusic`).
- `MediaServer.label(kind)` [main]: names. `MediaServer.name(ctx, kind)` [main]: card state line. `MediaServer.is(kind)` [main]: `serviceMarks`. `MediaServer.own(kind)` [main]: whether "Choose music libraries" is offered.
- `MediaServer.forget(ctx, kind)` [main]: sign-out.

### WebAccount, WebMusic, Offline
- `WebAccount.is(kind)` [main]: Deezer / Apple Music sign in through `WebLoginActivity`; on sign-out their home feed cache is dropped.
- `WebMusic.deezerProfiles(ctx)` [io] -> JSONArray of `{id, name, detail, current}` -> main: list dialog; null (failure) -> toast `server_failed`.
- `WebMusic.deezerSwitch(ctx, id)` [io] -> main: on success reset the Deezer library and resync; on failure toast `deezer_profile_failed`.
- `Offline.drop(ctx, kind)` [main]: sign-out of a media server removes its downloads.

### SpotifyAccount (`account`), SpotifyWeb
- `account.ready`, `account.busy`, `account.status` [main]: card texts, action list, toast.
- `account.web()` [main]: whether a Client ID is set. `account.logout()` [main]. `account.useClient(id)` [main].
- `SpotifyWeb.ready(ctx)` [main]: offers "Spotify Connect devices" and the Soloist row.
- `SpotifyWeb.clientId(ctx)`, `SpotifyWeb.fingerprint(ctx)`, `SpotifyWeb.REDIRECT`, `SpotifyWeb.valid(id)` [main]: Client ID dialog.
- `SpotifyWeb.devices(ctx)` [io] then `SpotifyWeb.soloist(JSONArray)` [io] -> the Soloist device JSON or null (`id`, `is_active`) -> main: device menu row text; or the id to play on.
- `SpotifyWeb.uri(track)` [main], `SpotifyWeb.PLAY_LIMIT` (50) [main], `SpotifyWeb.play(ctx, deviceId, uris, 0, positionMs)` [io], `SpotifyWeb.status(e)` [io]: `playOnSoloist`.

### YouTubeAccount (`youtube`)
- `youtube.ready`, `youtube.name()` [main]: accounts page. `youtube.logout()` [main]: sign-out.

### Library (`library`)
- `library.all()` [main]: counting local songs for the Local music card.
- `library.read()` [main]: the local songs (empty or not) in `localActions`, `askLocalMusic`.
- `library.save(emptyList)` [main]: clear the local list.
- `library.synced(provider, emptyList)` [main]: drop a service's synced songs (Spotify, YouTube, any media-server kind, Deezer on profile switch).
- `library.favorites(service)` [io], `library.addFavorites(list)` [io], `library.addHistory(list)` [io]: `syncDesktop`; the counts go into the toast.
- Passed to `FavoriteLink.sync` [link].

### PlaybackService
- Static state read on main: `current`, `playing`, `loading`, `shuffle`, `repeat`, `duration`, `position`.
- `PlaybackService.command(ctx, action)` [main]: `"stop"` (sign-outs, Client ID change, clearing local music), `"pause"` (the computer started while the phone played), `"toggle"` (device menu phone row; resuming after a failed hand-over), and every player key through `act` (`"toggle"`, `"next"`, `"previous"`, `"shuffle"`, `"repeat"`).
- `PlaybackService.seek(ms)` [main]: `seekNow`.
- `PlaybackService.queue()`, `PlaybackService.index()` [main]: captured before a hand-over.
- `PlaybackService.yielded` (static volatile boolean) [io]: set true once a Spotify song was handed to the computer or Soloist; set false when the hand-over fails. Meaning (from its own comment): the Spotify app follows the account wherever it plays, so without it the phone would show the computer's playback as its own and its pause/resume would act on the computer.
- Intents: `startService(action "widget_pause")` [io] to pause before a hand-over; `startForegroundService(action "widget_recent", extras "tracks" (JSON array string), "index" (int), "at" (long ms))` [main] to go on with the computer's song.

### DesktopLink
- `DesktopLink.paired(ctx)` [main]: everywhere a computer is required; `DesktopLink.name(ctx)` [main]: card state.
- `DesktopLink.find()` [io] -> map address -> computer name -> main: the offer dialog; prefill of the pairing dialog.
- `DesktopLink.ask(host, code, {"playback":"current-track"})` [io] then `DesktopLink.keep(ctx, host, name, code)` [io]: pairing; failure -> `desktopTrouble` toast.
- `DesktopLink.forget(ctx)` [main]: unpair.
- `DesktopLink.current(ctx)` [io] -> JSON or null (fields used: `state`, `provider`, `position` (seconds), `shuffle`, `liked`, `repeat`, `track`) -> main: `followed`, the device menu, `control`; on io in `takeFromDesktop`.
- `DesktopLink.shown(json)` [main]: the song to display (source `"desktop"`). `DesktopLink.track(json)` [io]: the song as one the phone can play, or null.
- `DesktopLink.playback(ctx, "toggle"|"next"|"previous"|"pause")` [io]; `DesktopLink.shuffle(ctx)` [io]; `DesktopLink.repeat(ctx, "off"|"all"|"one")` [io]; `DesktopLink.seek(ctx, seconds)` [io]: failures of the key actions toast via `later(desktopTrouble(e))`; the "pause the other side" calls ignore failures.
- `DesktopLink.tells()` [main]: whether the computer announces changes itself (slows the polling).
- `DesktopLink.await(appCtx, open, pushed, reached, liked, played)` [link]: the waiting connection.
- `DesktopLink.listed(ctx, "favorites"|"history", source)` [io], `DesktopLink.link(track)` [io/main], `DesktopLink.likeThere(ctx, link)` [io], `DesktopLink.Refused.why`: `syncDesktop`.
- `DesktopLink.queued(ctx, source, before)` [io]: the computer's queue when taking its song.
- `DesktopLink.onService(ctx, source)`, `DesktopLink.play(ctx, link, seconds)` -> boolean, `DesktopLink.suggestions(ctx, source)`, `DesktopLink.unline(ctx, uid)`, `DesktopLink.line(ctx, links)`, `DesktopLink.QUEUE_LIMIT` (100) [io]: `sendToDesktop`.

### FavoriteLink
- `FavoriteLink.sync(appCtx, library, this::favoritesMoved)` [link]: whenever the computer is reached or its liked songs change; `favoritesMoved` redraws on main.
- `FavoriteLink.forget(ctx)` [main]: unpair.

### Casting
- `Casting.can(ctx, track)` [main]: whether "Cast to a device" is offered in the device menu.

### Languages
- `Languages.name(ctx, tag)`, `Languages.tagFor(ctx, LocaleList)`, `Languages.wanted(ctx, configuration)`, `Languages.installed(ctx)`, `Languages.isInstalled(ctx, tag)`, `Languages.installedSha(ctx, tag)` [main].
- `Languages.available()` [io] -> `List<Languages.Pack>` (`tag`, `name`, `file`, `sha256`, `size`) -> main: list dialog; failure -> toast.
- `Languages.install(ctx, pack)` [io] -> main: recreate or switch; failure -> toast.
- `Languages.remove(ctx, tag)` [main].
- `Languages.Holder.get(this, base)`: in `getResources()` on whatever thread asks for resources.

### Updates
- `Updates.newer(ctx, previews)` [io] -> `Updates.Release` (`version`, `notes`, `name()`, `key()`) or null.
- `Updates.installed(ctx)` [main, log only], `Updates.installedName(ctx, release)` [main].
- `Updates.download(ctx, release, progress, cancelled)` [io] -> File; progress callbacks posted to main.
- `Updates.install(ctx, apk)` [io].

### Artwork, Themes
- Not used in this stretch.

### Other members of MainActivity called from this stretch (owned by other readers)
`avatar()`, `avatarFile()`, `avatarChanged()`, `avatarActions()`, `menuWindow()`, `dropMenu()`, `selectSource()`, `open()`, `showRows()`, `drawTabs()`, `notice()`, `pageTitle()`, `settingRow()`, `settingGroup()`, `valueChevron()`, `toggleSwitch()`, `grid()`, `columns()`, `placeholder()`, `button()`, `field()`, `dialog()`, `confirmSignOut()`, `openUrl()`, `forgetHome()`, `loadPlaylists()`, `updatePlayer()`, `spotifyDevices()`, `syncSpotify()`, `loginSpotify()`, `syncYouTube()`, `selectYouTubeAccount()`, `syncServer()`, `chooseLibraries()`, `pickPlayer()`, `tidalLogin()`, `serverLogin()`, `scan()`, `importMusic()`, `importFolder()`, `importM3u()`, `duplicates()`, `cast()`, `why()`, `toast()`.

---

## 4. ANDROID PLUMBING

- Lifecycle hooks into this stretch (the lifecycle methods themselves are outside it):
  - `onCreate`: `checkUpdate(false)` after the layout is built and the launch intent handled; `offerDesktop()` as its last statement.
  - `onResume`: `awaitDesktop()` (starts the follow tick and the waiting connection), then `askLocalMusic()`.
  - `onPause`: `leaveDesktop()` (stops the tick, closes the waiting connection).
  - `onDestroy` (outside) removes all `main` callbacks and shuts `io` down; every posted answer in this stretch checks `alive` (the language ones check `isDestroyed()` / `isFinishing()` instead).
- Overrides declared in this stretch:
  - `getResources()` (line 2176): returns `words.get(this, super.getResources())`, i.e. the activity's resources with the installed language pack laid over them; returns the plain resources while `words` is still null (the override can be called before the field is initialised).
  - `attachBaseContext(base)` (line 2180): on SDK >= 33 nothing special. Below 33, when prefs `view` / `language` is non-empty, the base context is replaced with `base.createConfigurationContext(config with setLocale(Locale.forLanguageTag(tag)))`.
- Activities started for result:
  - `ScrobbleLoginActivity`, request code 994 (`SCROBBLE`), extras `"url"`, `"callback"`, `"title"`; returns `RESULT_OK` with extra `"token"`. Handled by `onActivityResult` -> `scrobbleApproved(tokenOrNull)`.
  - `YouTubeLoginActivity`, request code 992, no extras. (`onActivityResult`, outside: on `RESULT_OK` removes `youtube_library/synced_at` and restores the YouTube session.)
  - `WebLoginActivity`, request code 993, extra `WebLoginActivity.KIND` (`"kind"`) = `deezer` or `applemusic`. (`onActivityResult`, outside: forgets both home caches, and on `RESULT_OK` with a kind redraws and calls `syncServer(kind)`.)
  - Incoming: request code 18 (`AVATAR`) with a data `Uri` -> `avatarPicked(uri)`.
- Intents sent: `ACTION_VIEW` to `https://www.last.fm/api/account/create`, `https://listenbrainz.org/settings/`, `https://bsky.app/settings/app-passwords`, `https://developer.spotify.com/dashboard`; `startService(PlaybackService, action "widget_pause")`; `startForegroundService(PlaybackService, action "widget_recent", extras "tracks", "index", "at")`; plus whatever `PlaybackService.command` sends.
- System services: `LocaleManager` (SDK >= 33) for the app language; `CookieManager.removeAllCookies(null)`; `ContentResolver` to read the picked image (through the Uri grant of the picker; no storage permission is asked here).
- Permissions: none requested in this stretch. The update install relies on the manifest's `REQUEST_INSTALL_PACKAGES` and the system installer's own confirmation; the result goes to `UpdateReceiver`.
- Network outside the HTTP helpers: `DesktopLink` uses UDP broadcast discovery and TCP port 47855 on the local network; one long-lived socket is held only while the activity is resumed.
- Threads: the dedicated thread `"desktop-link"` for the waiting connection; everything else on `io`.
- Configuration changes: `recreate()` after a language change below Android 13, after installing a newer copy of the pack on screen, and after removing the pack on screen. On Android 13+ `setApplicationLocales` makes the system restart the activity.
- Back handling: no dialogs of this stretch intercept back, except the update download dialog, which is not cancelable (only its Cancel button closes it). The pages `accounts` and `scrobbling` show the title-bar back key (`drawTabs`, outside); back from `scrobbling` goes to `settings`, back from `accounts` to the page it was opened from.
- Window insets, broadcast receivers: none in this stretch.

---

## 5. EASY TO MISS

1. Follow tick cadence: one `Runnable` every 500 ms; asks the computer every 2 ticks (1 s) while its song shows or it was playing, every 10 ticks (5 s) in that case when `DesktopLink.tells()`; every 20 ticks (10 s) once three asks in a row failed; else every 6 ticks (3 s), or 30 ticks (15 s) when it tells. The code's warning, in meaning: a computer that stopped answering is asked only every ten seconds because each try opens a connection and waits up to three seconds, "which kept the phone's radio awake for a computer that was switched off"; and a computer that announces its own changes is only asked now and then to be sure, because asking opens a connection each time. The tick stops itself (does not re-post) when the app is not in front, sync is off or nothing is paired; `onResume` restarts it.
2. Stale-answer guard in `askComputer`: only one ask in flight; a change announced meanwhile sets `followAgain`, and the ask is repeated after the answer arrives because "that answer may be from before it". Not repeated after a failed ask.
3. Lost computer: the first two consecutive failed asks leave the shown song untouched; the third lets it go (`follow=null`). A success resets the count.
4. "One of the two sounds": when the computer starts while the phone plays, the phone is paused; when the phone starts while the computer plays, the computer is paused. Only a start seen while the window is in front counts (`followKnown` is false until the first answer after `onResume`): "what both were doing before this window came to the front is left alone". Spotify is exempt on either side: "one account's players already stop each other there and a pause sent after would land on the wrong one".
5. A paused computer song shows on the phone only when it was the one shown last (`view/desktop_follow_last`); once the phone has sounded, that flag is cleared and the phone's own song stays.
6. Time smoothing while following: the computer reports whole seconds; the local clock runs on between answers and is corrected only when the song is new, either side of the play state says not playing, or the difference exceeds 1500 ms. A seek sets the local time first, then tells the computer.
7. `control()` asks the computer first when nothing has been learned yet and the last shown song was the computer's, so the play key continues the computer's paused song rather than starting the phone's last queue.
8. Repeat on the computer cycles off -> all -> one -> off, sent as the words `"all"`, `"one"`, `"off"`; received `"one"` = 2, `"off"` = 0, anything else = 1.
9. Taking the computer's song: the computer is paused first and the phone starts only after that call returned, plus a 700 ms delay for Spotify (0 otherwise), because "on Spotify both are one account's players, and a pause that lands late would stop this phone instead". The queue is optional: if it cannot be read the song is still taken.
10. Sending to the computer: the phone pauses first (and for Spotify waits 700 ms and sets `PlaybackService.yielded`); if the computer does not take the song the phone starts again (`"toggle"`) and `yielded` is reset. A failure to send the queue never brings the song back.
11. Queue hand-over de-duplication (see 1.15): the trailing songs of the phone's queue that are the computer's own suggestions are not sent again ("or it would play there twice"), and the ones the phone already played are removed on the computer (`unline`). At most 100 links are sent; only songs of the same service as the current one.
12. Soloist: at most 50 uris, non-Spotify songs skipped; when Soloist is not found the phone is not paused at all; on failure the phone resumes using the application context even if the activity is gone; HTTP 401/403 -> "needs Premium" text, 404 -> "not found".
13. The device menu captures `here`/`sounding` once when it opens; the computer's row and the Soloist row are filled in asynchronously and ignored if the menu has closed. Whether a tap on the phone row takes the computer's song depends on the computer's answer having arrived (`computerSounds[0]`); before it arrives a paused phone song is simply toggled.
14. `showDeviceKeys()` only updates `barDevice`. Unpairing does not clear `follow` or `view/desktop_follow_last`; it stops the tick and closes the connection, and `DesktopLink.forget` clears the `desktop` prefs and the stored code.
15. Unpair has no confirmation dialog; every service sign-out has one (`confirmSignOut`).
16. Sign-out order matters: the revision counter is bumped first (Spotify, YouTube) so a sync in flight is discarded; playback of that service is stopped before the account is forgotten (Spotify, media servers; not YouTube); `source` falls back to `"all"` when it was the service signed out; then the synced songs, the `<service>_library` prefs file and the in-memory playlists are dropped, then the title bar and page redrawn.
17. Spotify Client ID: lower-cased before validation; saving the same id just closes; an empty id is allowed and means "do not use one"; changing it signs the account out and is confirmed first when signed in; a non-empty new id starts sign-in immediately.
18. `spotifyActions` with nothing to offer shows a toast of the account's status instead of an empty list.
19. Update check: automatic at most once per 24 h and only when `update_auto` is on; the time is stored only after a successful check; a release put off with "Later" is not offered again automatically but is offered when the user asks; `later` is compared with both `release.key()` and `release.version`. The download dialog cannot be dismissed except by Cancel; a cancelled download shows no failure toast.
20. Language: the choice lives in `LocaleManager` on Android 13+ and in `view/language` below; `setLanguage` writes the preference on both. Installing a pack switches to it, unless it is the language already on screen, in which case the screen is recreated to show the newer copy. Removing the chosen pack returns to the phone's language. The built-in six cannot be removed. The "More languages" list marks installed-and-current packs with ✓ and installed-but-outdated ones with ↻; tapping an outdated or missing one downloads it without asking. A second tap on "More languages…" while the list is loading is ignored (`languagesAsked`); the code's note: "The list can take a few seconds to come: the page says it is on its way".
21. Chinese naming in `languageName`: a system tag such as `zh-Hant-TW`, `zh-HK`, `zh-MO` names Traditional; other `zh` tags name Simplified.
22. Scrobbler form: the neutral "get a key" button keeps the dialog open; a required empty field only takes focus; Libre.fm has no fields at all and goes straight to the approval page; ListenBrainz's server field is optional. A returning approval with no token silently gives up. Service display names are not translated.
23. Scrobbling source switches exist only for signed-in streaming services (never for local music); the comment: "A service that already reports its own plays is switched off here, so no listen counts twice."
24. Accounts page: the breadcrumb always opens Settings even when the page was opened from the account menu on another page; the profile header appears only for a signed-in YouTube Music account with a name; the Spotify card shows the account's status text instead of "Sign in" while it is busy; the content description joins with a full-width comma.
25. Account menu order is All, YouTube Music, Spotify, Local, then servers; signed-out services are not listed ("A service that is signed out has no music to show").
26. `askLocalMusic` marks itself as asked before checking anything, so it runs once ever, and shows its dialog 700 ms later only if the app is still in front.
27. Deezer profile switch clears the followed-artists cache (`deezerFollowed`, `deezerFollowedAsked`) and the Deezer home cache, then resyncs.
28. Avatar: only the centred 256x256 square is kept; written to `avatar.part` and renamed so a failed write never leaves a broken `avatar.jpg`; the ImageDecoder path honours EXIF rotation, the pre-Android-9 path does not.
29. YouTube sign-out removes every WebView cookie of the app.
30. `megabytes` and the Client ID lower-casing and pairing-code upper-casing use `Locale.ROOT`.

---

## 6. INDEX

| member | line | what it does |
|---|---|---|
| `avatarPicked(Uri)` | 1790 | Reads the picked image on io, crops the centre to 256x256, saves `avatar.jpg`, shows it or toasts failure. |
| `accountMenu(View)` | 1819 | Dropdown under the account icon: signed-in sources, Manage accounts, Custom picture, Settings. |
| `menuRow(int,int,String,boolean,Runnable)` | 1836 | One menu row: tinted mark, name, tick and shading when chosen. |
| `menuRule()` | 1849 | Thin separator line of a menu. |
| `SCROBBLE` | 1854 | Request code 994 for the scrobbler approval page. |
| `SCROBBLE_NAMES` | 1855 | Display names of the five scrobbling services. |
| `scrobbleName(String)` | 1856 | Service id -> display name. |
| `scrobbleDetail(String)` | 1857 | Service id -> explanatory string, or null. |
| `scrobblingPage()` | 1860 | Draws the Scrobbling page: service rows and per-source switches. |
| `scrobbleTyped`, `scrobbleFor` | 1879 | What was typed and for which service, held while the approval page is open. |
| `scrobbleConnect(String)` | 1881 | The link form dialog of a scrobbling service; links or opens the approval page. |
| `scrobbleApproved(String)` | 1926 | Trades the approval token for the account; toasts failure; redraws. |
| `accountsPage()` | 1936 | Draws the Streaming services page: profile header, service cards, notes, diagnostics button. |
| `brandMark(String)` | 1974 | Service kind -> its drawable. |
| `brandColor(String)` | 1975 | Service kind -> its brand colour. |
| `serviceCard(...)` | 1979 | One service card (solid when signed in, dashed with "Sign in" otherwise). |
| `serviceMarks()` | 1994 | Row of nine service marks plus chevron for the settings row. |
| `LANGUAGE_TAGS` | 2009 | Tags of the built-in languages (first = system). |
| `LANGUAGE_NAMES` | 2010 | Their names, each in itself. |
| `language()` | 2012 | The chosen language tag (LocaleManager on 13+, prefs below). |
| `languageName(String)` | 2016 | Display name of a language tag, with pack and Chinese-script fallbacks. |
| `updateAsking` | 2035 | An update check is in flight. |
| `updatesAuto()` | 2036 | Reads `view/update_auto` (default true). |
| `updatePreviews()` | 2038 | Reads `view/update_preview` (default false). |
| `checkUpdate(boolean)` | 2041 | Looks for a newer release (daily at most when automatic) and offers it. |
| `installUpdate(Updates.Release)` | 2069 | Download progress dialog, then hands the APK to the installer. |
| `megabytes(long)` | 2093 | Bytes -> megabytes with one decimal. |
| `languageActions()` | 2095 | The language list dialog. |
| `deleteLanguages()` | 2108 | List of downloaded languages to remove one. |
| `confirmDelete(String,String)` | 2113 | Confirmation before removing a language pack. |
| `languagesAsked` | 2117 | The pack list is being fetched. |
| `moreLanguages()` | 2118 | Fetches and lists the packs published on GitHub, marked ✓ / ↻. |
| `packActions(Languages.Pack)` | 2140 | Installs a missing/outdated pack, or offers Use / Remove for a current one. |
| `installLanguage(Languages.Pack)` | 2146 | Downloads a pack, then recreates or switches to it. |
| `removeLanguage(String)` | 2160 | Removes a pack; falls back to the system language or recreates. |
| `setLanguage(String)` | 2168 | Stores and applies the language choice. |
| `words` | 2175 | Holder of the pack-overlaid resources. |
| `getResources()` | 2176 | Returns resources with the language pack over them. |
| `attachBaseContext(Context)` | 2180 | Applies the stored language below Android 13. |
| `choose(int,List<Integer>,List<Runnable>)` | 2186 | Generic list dialog: one action per label, plus Cancel. |
| `spotifyActions()` | 2190 | Action list of the Spotify card (devices, sync, re-login, sign out, sign in, Client ID). |
| `spotifyClient()` | 2202 | The Spotify Client ID dialog. |
| `youtubeActions()` | 2223 | Opens the YouTube sign-in, or its action list (sync, choose account, sign out). |
| `offerDesktop()` | 2232 | On opening, offers once to link with a Sonora found on the network. |
| `desktopWait` | 2247 | The waiting connection to the computer while the app is in front. |
| `barDevice` | 2248 | The playback-device key of the player. |
| `showDeviceKeys()` | 2250 | Shows that key only while a computer is paired. |
| `follow` | 2255 | The computer's song shown in the player, or null. |
| `followPlaying`, `followShuffle`, `followLiked`, `followBusy`, `followKnown`, `computerPlayed`, `phoneSounded` | 2256 | Follow-mode flags (see 2.1). |
| `followRepeat`, `followLost`, `followTicks` | 2257 | Follow-mode counters (see 2.1). |
| `followPosition`, `followAt`, `followDuration` | 2258 | Follow-mode times (see 2.1). |
| `followOn()` | 2259 | Reads `view/desktop_follow` (default true). |
| `followedLast()` | 2262 | Reads `view/desktop_follow_last` (default false). |
| `sounding()` | 2263 | The phone has a song that is playing or loading. |
| `following()` | 2264 | A computer song is shown and the phone is silent. |
| `nowTrack()` | 2265 | The song the player shows (computer's or phone's). |
| `nowPlays()` | 2266 | Whether that song plays. |
| `nowLoading()` | 2267 | Whether the phone is loading (never when following). |
| `nowShuffle()` | 2268 | Shuffle state to show. |
| `nowRepeat()` | 2269 | Repeat state to show (0/1/2). |
| `nowDuration()` | 2270 | Duration to show (ms). |
| `nowPosition()` | 2272 | Position to show (ms); runs on locally while following. |
| `control(String)` | 2278 | A player key: asks the computer first when needed, then `act`. |
| `act(String)` | 2290 | Sends the key to the phone's service or to the computer. |
| `seekNow(long)` | 2304 | Seeks on the phone or on the computer. |
| `followTick` | 2311 | 500 ms tick that polls the computer and advances the shown time. |
| `startFollowing()` | 2322 | Restarts the tick. |
| `stopFollowing()` | 2323 | Stops the tick. |
| `switchFollowing()` | 2324 | Toggles playback sync on/off with a toast. |
| `followAgain` | 2328 | Ask once more after the answer in flight. |
| `askComputer()` | 2329 | Asks the computer what it plays (one ask at a time). |
| `followed(JSONObject,boolean)` | 2343 | Takes in the computer's answer; pauses the other side; updates the shown song. |
| `awaitDesktop()` | 2373 | Starts following and opens the waiting connection on its own thread. |
| `favoritesMoved()` | 2380 | Redraws after favorites were taken over from the computer. |
| `leaveDesktop()` | 2381 | Stops following and closes the waiting connection. |
| `desktopSyncing` | 2387 | A favorites/history sync is running. |
| `syncDesktop()` | 2391 | Brings favorites and history in step with the computer. |
| `desktopActions()` | 2414 | Pairs, or lists: playback sync on/off, sync favorites and history, unpair. |
| `desktopTrouble(Exception)` | 2418 | Failure -> toast string id. |
| `desktopWhy(Exception)` | 2422 | Failure -> short word for the log. |
| `later(int)` | 2423 | Toasts from a background thread if the activity is alive. |
| `pairDesktop()` | 2426 | The pairing dialog (address, code). |
| `deviceMenu(View)` | 2455 | The playback device dropdown (phone, computer, Soloist, cast, link). |
| `deviceRow(...)` | 2501 | One device row with a detail line. |
| `chosen(LinearLayout)` | 2514 | Marks a device row as the one that sounds. |
| `takeFromDesktop()` | 2522 | Continues the computer's song on the phone with its queue; pauses the computer. |
| `sendToDesktop()` | 2553 | Continues the phone's song on the computer with its queue; pauses the phone. |
| `playOnSoloist(String)` | 2597 | Starts the phone's Spotify queue on Soloist; pauses the phone. |
| `localActions()` | 2626 | Action list of local music (scan, import, folder, M3U, duplicates, clear). |
| `removeLocal()` | 2636 | Confirms and clears the local music list. |
| `askLocalMusic()` | 2643 | First-run question whether to scan the phone's music. |
| `serverBusy` | 2651 | Media-server kinds being synced. |
| `serverActions(String)` | 2652 | Signs in to a media server / web service, or lists its actions. |
| `deezerProfiles()` | 2668 | Lists Deezer family profiles and switches to the one picked. |

## Not worked out

- The exact JSON the desktop returns for `DesktopLink.current` is not defined in this file; the fields listed in section 3 are the ones this stretch reads.
- After "Unpair" nothing in this stretch sets `follow` back to null or clears `view/desktop_follow_last`; whether a computer song that was showing is meant to stay in the player until the next phone playback could not be told from the code.
- Two doc comments in the stretch stand apart from the member they describe: line 1852 ("The desktop's streaming services page: who is signed in, then a card for each service Sonora plays from") sits above the scrobbling constants although it describes `accountsPage` (line 1936); line 2005 ("Runs what was picked from a short list, each item with its action") sits above the language constants although it describes `choose` (line 2186). They are read here as belonging to those two members.
- `serviceCard` supports a null action (dimmed, not clickable) but no caller in the file passes one; whether the rebuild needs it is not decidable from this stretch.
