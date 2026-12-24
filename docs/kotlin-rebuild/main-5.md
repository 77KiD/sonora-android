# Sonora MainActivity spec, part 5 of 5: members starting on lines 3560-4451

Source: `/home/user/sonora-kt/app/src/main/java/org/sonora/personal/MainActivity.java`
(`public final class MainActivity extends Activity implements SpotifyAccount.Listener`, line 25; the file ends at
line 4451 with the closing brace of the class).

This part covers every member whose declaration starts on lines 3560-4451:

- `navItem` (one row of the sidebar menu),
- the portrait queue drawer (`showQueue`),
- the full screen "now playing" player in both shapes (`openNowPlaying`, `showWide`, `hideWide`, `buildPlayer`,
  `drawWideMode`, `setWideIdle`, `updateWide`, `paintWide`, `clearPlayer`, `startPlayer`, `systemBars`),
- lyrics (loading, caching, drawing, line following, karaoke word fill, rolling of untimed lyrics, the lyric
  services dialog),
- the queue list drawn in three places (`drawQueue`, `queueRow`, `queueLabel`),
- local music: import of files and folders, device scan, M3U import/export, duplicates, tag editing, file deletion,
- `onActivityResult`, `onRequestPermissionsResult`, `onConfigurationChanged`, `onNewIntent`/`handleIntent`,
  `onStart`/`onResume`/`onPause`/`onStop`/`onDestroy`, `onBackPressed`, `onTrimMemory`,
- the YouTube video panel (`showVideo`, `seenVideo`, `releaseVideo`),
- the `SpotifyAccount.Listener` callbacks (`changed`, `error`), `loginSpotify`, `askSpotifyRemote`,
- the live-wave microphone setting helpers,
- the small view helpers every other part uses (`toast`, `dp`, `text`, `vertical`, `horizontal`, `rule`, `round`,
  `selectable`, `pill`, `button`, `icon`, `clock`, `glyphResource`) and the two view classes `Square` and `Glyph`.

Conventions used below

- "portrait" = the code's `landscape == false` (the code says "upright"); "landscape" = `landscape == true`
  ("sideways"). `landscape` is a field of part 1; it is set in `buildLayout` from the configuration's orientation.
  There is no separate tablet layout: the only wide-screen adaptations in this stretch are the pixel formulas
  given for the cover size, the queue drawer width and the video size.
- "the full screen player" = the view tree held in the field `wide`. It exists in two shapes built by the same
  method `buildPlayer(boolean upright)`: the portrait shape shown inside a `Dialog` (`nowPlaying`), and the
  landscape shape added on top of the activity's `frame`.
- Theme colours are the palette fields of part 1: `BG, CARD, TEXT, MUTED, PRIMARY, ON_PRIMARY, BORDER, ACTIVE,
  SIDEBAR, ROW_ACTIVE, ROW_BORDER, MUTED_BG, PROGRESS`. The full screen player ignores the theme: everything on it
  is white (`Color.WHITE`) or `NIGHT_MUTED` (`0xB3FFFFFF`, white at 70 %).
- "io" = the field `io` (`Executors.newFixedThreadPool(3)`); "main" = the field `main` (Handler on the main looper).
- `view()` = `getSharedPreferences("view",0)`.
- All text sizes are sp (`TextView.setTextSize(float)`), all other sizes dp unless "px" is written.
- `-1` in layout params = MATCH_PARENT, `-2` = WRAP_CONTENT.
- English texts quoted after a string name are the values in `res/values/strings.xml`; translations exist in
  `values-es, -ja, -ko, -zh-rCN, -zh-rTW`.
- Members defined OUTSIDE this stretch that it relies on (other parts document them fully):
  `page`, `source`, `searchNotice`, `results`, `request`, `alive`, `foreground`, `seeking`, `landscape`, `frame`,
  `root`, `search`, `videoPanel`, `videoTitle`, `toggle`, `sideQueue`, `nowPlaying`, `lyricScroll`, `lyricBox`,
  `lyricKey`, `lyricStarts`, `lyricSynced`, `lyricAt`, `lastPosition`, `lastPositionAt`, `lyricTick`, `updates`,
  `spotifyRetry`, `spotifyRetryIndex`, `spotifyRevision`, `spotifyWasReady`, `followLiked`, `library`, `account`;
  methods `open`, `openSearch`, `goBack`, `showRows`, `drawActions`, `notice`, `updatePlayer`, `rebuild`,
  `artwork`, `put`, `control`, `seekNow`, `nowTrack`, `nowPlays`, `nowLoading`, `nowShuffle`, `nowRepeat`,
  `nowDuration`, `nowPosition`, `following`, `askComputer`, `later`, `desktopTrouble`, `deviceMenu`, `dialog`,
  `field`, `openDetail`, `openUrl`, `romanized`, `lyricsChanged`, `lyricScale`, `idleHide`, `waveOn`, `keepAwake`,
  `backdropOn`, `queueOpen`, `pageWidth`, `navRow`, `SlideDrawer`, `Faded`, `spotifyClient`, `syncedLately`,
  `syncSpotify`, `syncServer`, `restoreYouTube`, `forgetHome`, `loadPlaylists`, `scrobbleApproved`,
  `avatarPicked`, `offerTheme`, `spotifyId`, `downloadsChanged`, `awaitDesktop`, `leaveDesktop`, `askLocalMusic`,
  `clearMissingSoon`.

---------------------------------------------------------------------------------------------------------------

## 1. SCREENS, PANELS, DIALOGS AND MENUS

### 1.1 Sidebar menu row (`navItem`, line 3560)

`navItem(LinearLayout menu, String kind, int label, String target, Runnable close)` adds one navigation row to the
sidebar menu. It is called eight times by `fillMenu` (part 4, lines 3479-3487) with:
`("home",R.string.home,"home")`, `("search",R.string.search,"search")`, `("history",R.string.history,"history")`,
`("heart",R.string.favorites,"favorites")`, `("music",R.string.songs,"songs")`, `("album",R.string.albums,"albums")`,
`("artist",R.string.artists,"artists")`, `("queue",R.string.playlists,"playlists")`.

- The row itself is built by `navRow(menu, getString(label), kind)` (part 4): 40 dp high, 17 dp glyph
  `glyphResource(kind)` tinted `TEXT`, then the 14 sp label, ripple background.
- If `page.equals(target)` the row's background is replaced by `round(ACTIVE,7)` (filled rounded rectangle,
  radius 7 dp, colour `ACTIVE`): this marks the page that is open. The ripple is lost on that row.
- Tap: first `close.run()` (in portrait this slides the drawer shut; in landscape it is whatever the caller
  passed), then `openSearch()` when `target` is `"search"` (opens the search page, focuses the search box and
  shows the keyboard), otherwise `open(target)`.

### 1.2 Portrait queue drawer (`showQueue`, line 3566)

What it is: the play queue as a panel that slides in from the right edge over the page. How the user gets there:
the header's queue button (`icon("queue",R.string.queue,...)`, part 1 line 146) when `landscape` is false. (In
landscape the same button toggles the fixed queue column instead.)

Guard: if `sheetQueue != null` (a drawer is already up) the call does nothing.

Window: a `Dialog` with theme `android.R.style.Theme_Material_Light_NoActionBar_TranslucentDecor`. Before `show()`
the window format is set to `PixelFormat.TRANSLUCENT`. After `show()`: background
`android.R.color.transparent`, layout `-1 x -1`, window animations `0` (none), `FLAG_DIM_BEHIND` cleared,
`setDecorFitsSystemWindows(false)` on API 30+, status bar and navigation bar colours `Color.TRANSPARENT`; on API
30+ the system-bar appearance is set to `APPEARANCE_LIGHT_STATUS_BARS|APPEARANCE_LIGHT_NAVIGATION_BARS` when
`lightTheme` is true and to `0` otherwise (mask = both flags).

Content, outermost first:

1. `SlideDrawer root = new SlideDrawer(panel, width, true, sheet::dismiss)` (class in part 4). `right=true`: the
   panel is anchored at the END edge, starts translated off screen by its width, has 12 dp elevation, and sits on
   a scrim `0x80000000` whose alpha follows how far the panel is in. `root.open()` (called last) animates it in.
   A tap on the scrim outside the panel closes it. A horizontal drag to the right (more than touch slop and more
   horizontal than 1.2 x vertical) drags the panel; on release it closes if it was dragged more than a third of
   its width or the fling speed is over 600 dp/s to the right, otherwise it settles back open. Closing animates
   out (duration `max(90, 240 * distance / width)` ms, decelerate 1.6) and then runs `sheet::dismiss`.
2. `width = min(dp(380), round(displayWidthPx * 0.88))`.
3. `panel`: vertical, background `BG`, `clickable=true` (so taps on it do not reach the scrim). Window insets
   listener (API 30+ only): padding `left 0, top = bars.top, right = bars.right, bottom = bars.bottom` where
   `bars = insets.getInsets(systemBars() | displayCutout())`.
   - `top` row: horizontal, vertically centred, padding `16, 8, 6, 4` dp.
     - heading: `R.string.queue` ("Queue"), 17 sp, `TEXT`, `interBold`, weight 1.
     - close button: `icon("close", R.string.close_video, root::close)`: 44 x 44 dp `Glyph` with drawable
       `R.drawable.up_close`; its accessibility label is literally `R.string.close_video` ("Close video"). Tap:
       `root.close()`.
   - `holder`: `ScrollView` (vertical scroll bar disabled), weight 1 (`-1 x 0, weight 1`), containing
     `box`: vertical, padding `8, 0, 8, 16` dp. `box` is the queue list (section 1.6).
4. `sheetQueue = box; sheetQueueScroll = holder; sheetQueueDrawn = ""`, then
   `sheetQueueDrawn = drawQueue(box, holder, "", TEXT)`: the list is drawn immediately with highlight colour `TEXT`.

Keys: the dialog's `OnKeyListener` swallows `KEYCODE_BACK` (returns true for both down and up) and on
`ACTION_UP` calls `root.close()` (animated close, then dismiss). Other keys are not handled (returns false).

Dismiss (`OnDismissListener`): `sheetQueue = null; sheetQueueScroll = null; sheetQueueDrawn = ""`.

While it is up, `updatePlayer()` (part 2, line 1699) redraws it on every player update:
`if(sheetQueue!=null) sheetQueueDrawn = drawQueue(sheetQueue, sheetQueueScroll, sheetQueueDrawn, TEXT)`.

Rows, empty state and tap behaviour: section 1.6.

### 1.3 Full screen player: how it opens and closes

Entry point `openNowPlaying()` (line 3591). Callers (outside this stretch): tap on the mini player's cover
(`nowCover`) or on its title/artist block, in both orientations (part 1 lines 202-203, part 2 lines 1657-1658);
the landscape bar's lyrics button (`icon("lyrics",R.string.lyrics,...)`, line 226), which first writes
`view` pref `wide_mode = "lyrics"` and then calls `openNowPlaying()`; and `onConfigurationChanged` (section 4).

`openNowPlaying()`:

1. `Track track = nowTrack()`. If it is null (nothing playing here or followed on the computer) or `wide != null`
   (a player is already up): return, nothing happens.
2. If `landscape`: `showWide()` and return.
3. Portrait: `Dialog dialog = new Dialog(this, android.R.style.Theme_Material_NoActionBar)`;
   `nowPlaying = dialog`; `buildPlayer(true)`; `dialog.setContentView(wide)`. Window: layout `-1 x -1`,
   background `ColorDrawable(Color.BLACK)`, on API 30+ `setDecorFitsSystemWindows(false)`, status bar and
   navigation bar colours transparent (comment: "The picture runs under the status and navigation bars; the
   player keeps clear of them").
   Dismiss listener: `if(nowPlaying==d){ nowPlaying=null; clearPlayer(); }` (the identity check matters, see
   section 5). Then `dialog.show(); startPlayer();`.
   The dialog is closed by: the close button in its top row, the system Back key/gesture (default `Dialog`
   behaviour: cancel -> dismiss), a rotation, or a theme change (`chooseTheme`, part 4).

`showWide()` (line 3859), landscape:

1. If `nowPlaying != null`: `Dialog upright = nowPlaying; nowPlaying = null; clearPlayer(); upright.dismiss();`
   (comment: "The upright player closes first; its dismissal, which comes later, then leaves the new player
   alone").
2. `buildPlayer(false); frame.addView(wide, new FrameLayout.LayoutParams(-1,-1)); systemBars(false);
   startPlayer();`. The player is laid over the library layout in the activity's own `frame`; the library layout
   stays attached underneath (so the YouTube page in it keeps playing).

`hideWide()` (line 3864), landscape only (called by the "leave full screen" button and by Back):
`if(wide!=null) frame.removeView(wide); clearPlayer(); systemBars(!landscape); root.requestApplyInsets();
updatePlayer();`.

`startPlayer()` (line 3877): `drawWideMode(); updatePlayer(); main.removeCallbacks(lyricTick);
main.post(lyricTick); seenVideo();`.

`clearPlayer()` (line 3865): see section 2 (it saves the scroll place of untimed lyrics, stops the idle timer and
nulls `wide, head, wideShrink, lyricBox, lyricScroll`, sets `wideHidden=false`, `lyricKey=""`, calls `seenVideo()`).

`systemBars(boolean show)` (line 3978): on API < 30 does nothing. Otherwise sets the activity window's
`layoutInDisplayCutoutMode` to `LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT` (show) or
`LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES` (hide) (comment: "Sideways the picture reaches under the camera too,
as it does with the phone upright"), then on the window's `WindowInsetsController` (if non-null):
`show(systemBars())`, or `setSystemBarsBehavior(BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE)` + `hide(systemBars())`.
It is called with `false` in `onCreate` when starting in landscape, with `!landscape` by `rebuild()` and
`hideWide()`, and with `false` by `showWide()`: in landscape the system bars are always hidden (swipe shows them
transiently), in portrait they are shown.

### 1.4 Full screen player: layout (`buildPlayer(boolean upright)`, line 3880)

Resets first: `accent = Color.WHITE; wideKey = ""; wideQueueDrawn = ""; lyricKey = "";`.

Root `wide`: a `FrameLayout` subclass, background `Color.BLACK`, sound effects disabled.

- `onInterceptTouchEvent`: on `ACTION_DOWN`, if `!wideHidden`, calls `awaitIdle()` (restarts the 5 s hide timer);
  always returns false (never steals the touch). Comment: "Using the controls keeps them up".
- `OnClickListener` on `wide` itself (reached by taps that no clickable child consumed, i.e. on the cover picture,
  the background, the title text): `if(wideMode().equals("cover")) setWideIdle(!wideHidden, true);` - a tap in
  cover view puts the controls away or brings them back. In lyrics and queue views the tap does nothing.

Children of `wide`, back to front:

1. `wideBackdrop`: `ImageView`, `CENTER_CROP`, `-1 x -1`. Shows the blurred cover (set by `paintWide`), or nothing.
2. shade: a `View`, `-1 x -1`, background a two-colour linear gradient `0x99000000 -> 0xC0000000`, direction
   `TOP_BOTTOM` in portrait, `LEFT_RIGHT` in landscape.
3. `wideWave`: a `WaveView`, `-1 x 90 dp`, gravity BOTTOM. `setOnFailure(this::waveFailed)`,
   `setLive(waveLive())`. Comment: "The desktop's wave runs along the bottom, behind everything else".
4. `body`: `LinearLayout`, vertical in portrait, horizontal in landscape, `-1 x -1`, padding `20, 10, 20, 10` dp,
   `clipChildren=false`, `clipToPadding=false` (comment: "The cover grows past the body's margins when the controls
   step aside; it is not cut off at them"). Window insets listener (API 30+ only):
   `bars = insets.getInsets(displayCutout() | (upright ? systemBars() : 0))`, padding becomes
   `20dp+bars.left, 10dp+bars.top, 20dp+bars.right, 10dp+bars.bottom` (comment: "The background runs under the
   bars and the camera; what is on it stays clear of them").
5. Landscape only: `corner`, a horizontal row at `Gravity.BOTTOM|Gravity.END` with margins right 14 dp, bottom
   10 dp (see "Landscape assembly").

Cover size (px), from `getResources().getDisplayMetrics()`:

- portrait: `cover = min(widthPixels - dp(64), round(heightPixels * 0.42))`
- landscape: `cover = max(dp(110), min(widthPixels, heightPixels) - dp(165))`

Building blocks:

**`wideGroup`** (vertical, gravity CENTER) - "the cover with its title: the part that moves to the middle and
grows when the controls step aside":

- `wideCover`: `artwork(null)` (an `ImageView`, `CENTER_INSIDE`, placeholder `R.drawable.up_music` tinted `MUTED`,
  clip-to-outline, content description `R.string.now_playing`) with its background replaced by
  `round(0x22FFFFFF, 14)` (so the picture has 14 dp rounded corners); size `cover x cover`.
- `titleRow`: horizontal, gravity CENTER, padding `left 36, top 12` dp (the 36 dp on the left balances the 36 dp
  heart on the right so the title is centred under the cover):
  - `wideTitle`: 21 sp (portrait) / 19 sp (landscape), white, `interBold`, `marquee(...)` (single line, ellipsize
    MARQUEE, repeat forever, horizontal fading edge 14 dp, `setSelected(true)` so it scrolls), max width
    `cover - dp(48)` (portrait) / `cover` (landscape).
  - `wideHeart`: `icon("heart", R.string.favorite, this::toggleFavoriteNow)`, 36 x 36 dp.
- `wideArtist`: 13 sp, `NIGHT_MUTED`, single line, ellipsize END, gravity CENTER, max width `cover + dp(40)`.

**`wideControls`** (vertical, gravity CENTER_HORIZONTAL):

- `seekRow` (horizontal, gravity CENTER, padding top 6 dp; `-1 x -2`):
  - `wideFrom`: "0:00", 11 sp, `NIGHT_MUTED`, gravity END|CENTER_VERTICAL, width 38 dp. Elapsed time.
  - `wideSeek`: `SeekBar`, `max = 1000`, progress-background tint `0x55FFFFFF`, thumb tint white, progress tint set
    later to the accent colour by `paintWide`; content description `R.string.seek` ("Playback position").
    Size: portrait `0 x 28 dp, weight 1`; landscape `(cover + dp(40)) x 28 dp`.
    Listener: `onStartTrackingTouch` -> `seeking = true`; `onProgressChanged(user=true)` ->
    `wideFrom.setText(clock(nowDuration()*value/1000))` (the elapsed label follows the thumb while dragging);
    `onStopTrackingTouch` -> `seekNow(nowDuration()*progress/1000); seeking = false`.
  - `wideTo`: "0:00", 11 sp, `NIGHT_MUTED`, width 38 dp. Total duration.
- `buttons` (horizontal, gravity CENTER). Button height `size` = 48 dp portrait / 40 dp landscape:
  - `wideShuffle`: `icon("shuffle", R.string.shuffle, ()->control("shuffle"))`, 48 x size.
  - previous: `icon("previous", R.string.previous, ()->control("previous"))`, 48 x size.
  - `wideToggle`: `icon("play", R.string.play, ()->{ requestNotificationPermission(); control("toggle"); })`,
    56 x size. Its glyph and label are copied from the mini player's `toggle` on every update (section 1.5).
  - next: `icon("next", R.string.next, ()->control("next"))`, 48 x size.
  - `wideRepeat`: `icon("repeat", R.string.repeat, ()->control("repeat"))`, 48 x size.

**`wideDevice`** (only when `DesktopLink.paired(this)`; otherwise the field is null and nothing is shown):
`icon("monitor", R.string.playback_device, ()->{})` with `tint = Color.WHITE`, background `round(0x40000000,12)`
with a 1 dp stroke `0x30FFFFFF`, click listener replaced by `this::deviceMenu` (the popup of part 3 that moves the
song between phone and computer; it receives the button as anchor). Comments: "With a computer paired, the song
moves between the two from here. One button beside the view switch opens the two as a menu, as the computer's
device button does."

**`wideRight`** (`FrameLayout`), the lyrics/queue area, holding two full-size children:

- `wideQueueScroll`: `ScrollView`, scroll bar disabled, containing `wideQueue`: vertical, padding top 6 dp, bottom
  12 dp (portrait) / 56 dp (landscape, to clear the corner buttons).
- `lyricScroll`: a `ScrollView` subclass whose `dispatchTouchEvent` records
  `lyricTouched = SystemClock.elapsedRealtime()` on every touch event before passing it on; scroll bar disabled;
  containing `lyricBox` (vertical). A layout-change listener on `lyricScroll`: whenever its height `h` changes,
  `lyricBox.setPadding(dp(4), h/2 - dp(20), dp(12), h/2)` (comment: "The line being sung sits in the middle, so
  the lyrics pad half their own height above and below").

**`wideSwitch`** (the view switch): horizontal, padding 3 dp all round, background `round(0x40000000,12)` with 1 dp
stroke `0x30FFFFFF`. Three buttons, each `42 x 34 dp`, kept in `wideModes[0..2]`:

| index | mode value | glyph kind (drawable) | label |
|---|---|---|---|
| 0 | `"cover"` | `"album"` (`R.drawable.up_album`) | `R.string.cover_view` ("Cover") |
| 1 | `"lyrics"` | `"lyrics"` (`R.drawable.up_lyrics`) | `R.string.lyrics` ("Lyrics") |
| 2 | `"queue"` | `"queue"` (`R.drawable.up_queue`) | `R.string.queue` ("Queue") |

Tap: `getSharedPreferences("view",0).edit().putString("wide_mode", mode).apply(); drawWideMode();`.

**Portrait assembly** (`upright == true`; `body` is vertical), top to bottom:

1. `top` row (horizontal, vertically centred):
   - `icon("close", R.string.close_video, ()->{ if(nowPlaying!=null) nowPlaying.dismiss(); })`, 44 x 44 dp
     (accessibility label literally "Close video").
   - label `R.string.now_playing` ("Now playing"), 13 sp, `NIGHT_MUTED`, gravity CENTER, `0 x 44 dp, weight 1`.
   - an empty `View` 44 x 44 dp (balances the close button).
2. `head` (horizontal, vertically centred, padding `0, 8, 0, 8` dp) - "With the lyrics or the queue up, the song
   shows as a small heading instead of the big cover":
   - `headCover`: `artwork(null)`, 52 x 52 dp.
   - `names` (vertical, left padding 14 dp, `0 x -2, weight 1`): `headTitle` 16 sp white `interBold` marquee;
     `headArtist` 13 sp `NIGHT_MUTED`, single line, ellipsize END, top padding 4 dp.
3. `middle`: `FrameLayout`, `-1 x 0, weight 1`, holding `wideGroup` (`-1 x -1`) and `wideRight` (`-1 x -1`) on top
   of each other; only one is visible at a time (section 1.5).
4. `wideControls` (`-1 x -2`).
5. `foot` (horizontal, gravity CENTER, `-1 x -2`, top margin 10 dp): `wideSwitch`, then `wideDevice` (40 x 40 dp,
   left margin 10 dp) when present.

`wideShrink` stays null in portrait.

**Landscape assembly** (`upright == false`; `body` is horizontal), left to right:

1. `left`: vertical, gravity CENTER, `0 x -1, weight 1`, holding `wideGroup` then `wideControls`.
2. `wideRight`: `0 x -1, weight 1`, left margin 16 dp.
3. `corner` (child of `wide`, bottom-right, margins right 14 dp / bottom 10 dp; horizontal, vertically centred) -
   "The view switch, then the button back to the library, in the bottom right corner as on the desktop":
   `wideDevice` (40 x 40 dp, right margin 10 dp) when present; `wideSwitch`; `wideShrink` =
   `icon("minimize", R.string.exit_full_screen, this::hideWide)` with `tint = Color.WHITE`, 40 x 40 dp, left
   margin 10 dp (`R.drawable.up_minimize`, "Leave full screen").

`head`, `headCover`, `headTitle`, `headArtist` are not created in landscape (`head` stays null from
`clearPlayer`; the other three keep whatever they last pointed at and are only touched under `head!=null` /
`headCover!=null` guards - note `headCover` is NOT nulled by `clearPlayer`, so in landscape `updateWide` still
loads artwork into a stale detached `headCover` if a portrait player existed before).

### 1.5 Full screen player: the three views, idle hiding, live updates

**Which view** - `wideMode()` (line 3858): reads `view` pref `wide_mode` (String, default `"queue"`); any value
not in `WIDE_MODES = {"cover","lyrics","queue"}` is treated as `"queue"`.

**`drawWideMode()`** (line 3986), no-op if `wide == null`:

- For each of the three switch buttons: `active = (mode == its value)`; background `round(0x33FFFFFF, 9)` when
  active, the platform ripple (`selectable()`) otherwise; `invalidate()`. (An active glyph inside `wide` draws
  white, an inactive one `NIGHT_MUTED`.)
- `wideRight`: `GONE` in cover mode, `VISIBLE` otherwise.
- Portrait only (`head != null`): `head` `GONE` in cover mode, `VISIBLE` otherwise; `wideGroup` `VISIBLE` in cover
  mode, `GONE` otherwise. In landscape `wideGroup` is always visible; in cover mode `wideRight` is gone so the left
  column takes the full width and the cover is centred.
- `wideQueueScroll` visible only in queue mode; `lyricScroll` visible only in lyrics mode.
- In lyrics mode: `lyricAt = -1; lyricSettle = elapsedRealtime()+900; followLyrics();` (re-centres on the current
  line immediately, without a glide).
- `wideWave.setPlaying(nowPlays() && mode == "cover" && waveOn())`.
- `setWideIdle(false)` (controls shown; hide timer restarted when applicable).

**Idle hiding of the controls** (cover view only):

- `awaitIdle()` (line 3846): `main.removeCallbacks(wideIdle)`; if `wide != null` and mode is `"cover"` and
  `idleHide()` (pref `view/idle_hide`, default true) then `main.postDelayed(wideIdle, 5000)`. Doc: "The cover view
  puts its controls away five seconds after they were last used."
- `wideIdle` = `() -> setWideIdle(true)`.
- `setWideIdle(boolean idle)` = `setWideIdle(idle, false)`.
- `setWideIdle(boolean idle, boolean asked)` (line 3999), no-op if `wide == null`:
  - cancels the pending `wideIdle`;
  - `hide = idle && wideMode().equals("cover") && (asked || nowPlays())`; `wideHidden = hide`. So the timer hides
    the controls only while a song plays; a tap (`asked`) hides them even when paused.
  - Views that fade: `wideControls`, `wideSwitch`, `wideShrink` (landscape), `wideDevice` (if any). Any running
    animation on them is cancelled. Hide: alpha -> 0 over 400 ms, then `setVisibility(INVISIBLE)`. Show:
    `VISIBLE` at once, alpha -> 1 over 200 ms. (The portrait top row with the close button, the title, the heart
    and the artist do not fade.)
  - `wideGroup` (cover + title + artist): its running animation is cancelled. Hide: it moves so that its centre is
    at the vertical middle of `wide` and grows to `IDLE_GROW = 1.12` on both axes over 500 ms. The shift is
    computed as: `top = groupWindowY - wideWindowY - wideGroup.translationY + wideGroup.height*(1-scaleY)/2`
    (the group's untransformed top inside `wide`), `shift = wide.height/2 - (top + wideGroup.height/2)`;
    `translationY(shift)`. Show: `translationY 0, scale 1` over 250 ms.
  - if not hidden: `awaitIdle()`.
- Triggers: the timer; a tap on empty parts of the player in cover view (toggle); any touch-down anywhere on the
  player while the controls are visible restarts the 5 s; `drawWideMode()` always shows them.

**`updateWide()`** (line 4019) - called from `updatePlayer()` whenever `wide != null` (every service update, and
after `paintWide`):

- `track = nowTrack()`, `has = track != null`.
- `wideTitle`: `track.title`, or `R.string.nothing_playing` ("Pick a song to start listening") with no track.
- `wideArtist`: with no track `""`; when `following()` (the computer's song is shown):
  `(artist blank ? "" : artist + " · ") + getString(R.string.desktop_playing_there, DesktopLink.name(this))`
  ("Playing on %1$s"); otherwise `track.artist`.
- Song change (`track.key()` differs from `wideKey`; `""` with no track): `wideKey = key`; and if there is a track:
  `Artwork.load(this, wideCover, track, io)`; `if(headCover!=null) Artwork.load(this, headCover, track, io)`;
  `paintWide(track)`; `loadLyrics(track)`. (With no track nothing is cleared: the previous cover, backdrop and
  lyrics stay.)
- Portrait: `headTitle`/`headArtist` copy the texts of `wideTitle`/`wideArtist`.
- Heart: `liked = has && (following() ? followLiked : library.favorite(track))`; glyph kind `"heart_filled"`
  (`R.drawable.up_heart_filled`) when liked else `"heart"` (`R.drawable.up_heart`); `tint = accent` when liked,
  `0` (default colouring) otherwise; visibility `VISIBLE` with a track, `GONE` without; the title row's padding is
  set to `(has ? 36dp : 0, 10dp, 0, 0)`. Its content description is NOT changed (stays "Add to favorites").
- Play/pause: `wideToggle.kind = toggle.kind` and its content description is copied from `toggle` (the mini
  player's button: `"pause"`/`R.string.pause` while playing or loading, else `"play"`/`R.string.play`).
- Shuffle: `active = nowShuffle()`, `tint = accent` when on, else 0.
- Repeat: `active = nowRepeat() > 0`, `single = nowRepeat() == 2` (draws `R.drawable.up_repeat_one`),
  `tint = accent` when on, else 0. (An active shuffle/repeat glyph also draws a 2 dp dot under it in the tint.)
- Seek bar: enabled only when `has && nowDuration() > 0 && !nowLoading()`. If the user is not dragging
  (`!seeking`): progress `= duration>0 ? (int)(nowPosition()*1000/duration) : 0`, `wideFrom = clock(nowPosition())`,
  `wideTo = clock(duration)`.
- Wave: `wideWave.setColor(accent)`; `wideWave.setPlaying(nowPlays() && wideMode()=="cover" && waveOn())`
  (comment: "The wave shows with the cover alone, as on the desktop, and only while a song plays").
- Keep screen on: `awake = keepAwake() && nowPlays()`; `wide.setKeepScreenOn(awake)` when it differs (comment:
  "With the setting on, the screen stays lit while a song plays in the full screen player").
- `drawWideQueue()` -> `wideQueueDrawn = drawQueue(wideQueue, wideQueueScroll, wideQueueDrawn, accent)`.

**`paintWide(Track track)`** (line 4038) - "Takes the background and the accent from the cover, as the desktop
does". On `io`: `Bitmap cover = Artwork.bitmap(this, track)`; if null, nothing happens (the previous backdrop and
accent stay). `average` = the single pixel of the cover scaled to 1 x 1 (filtered). `blurred` = cover scaled to
10 x 10, then to 40 x 40, then to 320 x 320 (all filtered) (comment: "Shrunk to a few pixels and stretched back,
the cover blurs once per song instead of on every frame"). Accent: HSV of `average`; saturation `< 0.08 -> 0`,
otherwise clamped to `[0.30, 0.55]`; value forced to `0.92`. Back on `main`: dropped if `wide == null` or
`!track.key().equals(wideKey)`; else `accent = color`; `wideBackdrop.setImageBitmap(backdropOn() ? blurred : null)`
(pref `view/backdrop`, default true); `wideSeek.setProgressTintList(color)`; `wideQueueDrawn = ""` (forces the
queue to redraw with the new highlight); `updatePlayer()`.

**Favourite button** `toggleFavoriteNow()` (line 3973) - also the mini player's heart in both orientations:

- When `following()`: on `io`, `DesktopLink.like(this)`; on exception `later(desktopTrouble(e))` (a toast chosen
  by `desktopTrouble`); then always `main.post(this::askComputer)`. Comment: "The computer's song is liked there,
  on the service it plays it from".
- Otherwise: `Track t = PlaybackService.current`; if non-null: `library.toggleFavorite(t); showRows();
  updatePlayer();`.

### 1.6 The queue list (`drawQueue`, `queueLabel`, `queueRow`, `drawWideQueue`)

`String drawQueue(LinearLayout box, ScrollView holder, String before, int highlight)` (line 4053) draws the same
list into three containers:

| container | where | highlight colour passed | text colours |
|---|---|---|---|
| `sideQueue` / `sideQueueScroll` | landscape library layout's queue column (part 1; drawn from `updatePlayer`) | `TEXT` | title `TEXT`, artist/labels `MUTED` |
| `sheetQueue` / `sheetQueueScroll` | portrait queue drawer (1.2) | `TEXT` | title `TEXT`, artist/labels `MUTED` |
| `wideQueue` / `wideQueueScroll` | full screen player, queue view | `accent` | title white, artist/labels `NIGHT_MUTED` |

Doc: "The desktop's queue: the history, the song playing, then what comes next. It opens with the song before as
the only history row in view; the rest is a scroll up. Returns what it drew, so the same queue is not drawn twice."

Data:

- `queue = PlaybackService.queue()` (a copy), `now = PlaybackService.current`,
  `at` = first index whose `key()` equals `now.key()` (or -1).
- `past = PlaybackService.played()`: queue indexes of the songs played before this one, earliest first. If it is
  empty, the indexes `max(0, at-50) .. at-1` are used instead (comment: "Before anything was played the songs
  ahead of the one picked stand as the history, as on the desktop"). Only the last 50 are kept.
- Signature `drawn = queue.size()+"|"+at+"|"+(now==null?"":now.key())+"|"+PlaybackService.shuffle+"|"+highlight+"|"+past.size()`.
  If it equals `before`, nothing is touched and `before` is returned.

Empty state: when the queue is empty the box is cleared and one text is added: `R.string.queue_empty` ("The queue
is empty"), 14 sp, `NIGHT_MUTED` in the full screen player / `MUTED` elsewhere, padding left 12 dp, top 30 dp.

Rows, in order (each row carries a string tag used for reuse):

1. If `past` is not empty: label `R.string.queue_history` ("History"), tag `"label:"+R.string.queue_history`;
   then one song row per history index `p` (skipping `p >= queue.size()`), tag
   `"past:"+p+":"+key+"#"+n` (`n` = how many times that same `past:p:key` has occurred so far, starting at 1),
   drawn at alpha 0.55.
2. If `at >= 0`: label `R.string.now_playing` ("Now playing"), tag `"label:"+R.string.now_playing`; then the
   current song row, tag `"now:"+at+":"+key+":"+highlight`.
3. Always: label `R.string.queue_shuffled` ("Up next (shuffled)") when `PlaybackService.shuffle` is on, else
   `R.string.up_next` ("Up next"); tag `"label:"+thatResId`. (It is added even when no song follows.)
4. Song rows for queue indexes `at+1 .. min(queue.size(), at+81)-1` (at most 80 upcoming songs), tag
   `"next:"+i+":"+key`.

Reuse (comment: "A row that already stands is kept, so a song that ends moves two rows - the one it leaves and the
one it comes to - instead of every row being built again"): existing children whose tag is wanted are kept (one
per tag), all others removed; then for each position the existing row is moved there or a new one is built; extra
trailing children are removed. In Compose terms: a keyed list with those keys.

Resting scroll position (comments: "The queue rests with the song before the one playing at its top. It is put
there when it opens, and again after a song ends if it was still resting there; once scrolled elsewhere it stays
where it was left." / "The rows have no place until they are laid out: the queue is put where it rests once they
have."): `holder.getTag()` holds the scroll Y it last rested at. `follow = fresh (no row was reused) || tag is
not an Integer || |holder.scrollY - tag| < dp(6)`. When `follow`: after the next layout pass of `box` (one-shot
layout-change listener), `holder.post`: scroll to the top (`getTop()`) of the LAST history row (the song played
just before the current one), or to 0 when there is no history row; then `holder.setTag(holder.getScrollY())`.

`queueLabel(box, labelRes)` (line 4093): 11 sp, `interBold`, `NIGHT_MUTED` if `box == wideQueue` else `MUTED`,
padding `left 8, top 14, right 0, bottom 6` dp.

`queueRow(box, track, index, current, highlight)` (line 4094): a horizontal `LinearLayout` subclass whose
`hasOverlappingRendering()` returns false (comment: "A row of the history is drawn faint. Nothing in a row lies
over anything else, and saying so lets the faintness go on each part as it is drawn, instead of the row being
drawn aside and blended in every frame"), vertically centred, padding `8, 5, 8, 5` dp, `-1 x -2`:

- `artwork(track)` 38 x 38 dp (6 dp rounded cover, placeholder `R.drawable.up_music`).
- `names` (vertical, left padding 12 dp, weight 1):
  - title: `track.title`, 14 sp, single line, ellipsize END; colour `highlight` when `current`, else white in the
    full screen player / `TEXT` elsewhere; `interBold` when `current`.
  - artist: `track.artist`, 12 sp, `NIGHT_MUTED` / `MUTED`, single line, ellipsize END, top padding 3 dp.
- Background: `round(ROW_ACTIVE, 6)` when `current && (box == sideQueue || box == sheetQueue)`; otherwise the
  ripple. (The current row in the full screen player has no filled background, only the accent-coloured bold
  title.)
- Content description: `track.title + "，" + track.artist` (a full-width comma U+FF0C).
- Tap:
  1. If `track.source.equals("spotify") && !account.ready`: `toast(R.string.login)` ("Sign in to Spotify") and
     stop.
  2. `live = PlaybackService.queue()`; `to = index` if `live[index]` still has this key, else the first index in
     `live` with this key; if none, do nothing (comment: "A row outlives the queue it was drawn from, which may
     have grown since: the song is looked up in the queue as it stands").
  3. If `box`'s parent is a `ScrollView`, set its tag to null (comment: "A song picked from the queue is one to
     be shown: the queue goes to it, wherever it had been scrolled to").
  4. `PlaybackService.play(this, live, to)`.
- No long-press, no drag, no swipe.

### 1.7 Lyrics view (inside the full screen player)

Shown when the view switch is on "lyrics"; the content is `lyricBox` inside `lyricScroll` (1.4). `lyricBox` only
exists while a full screen player exists, so every `wide != null ? A : B` colour/size choice in the lyric code
takes branch A in the present code; the B values (theme `TEXT`/`MUTED`, 20 sp) are listed for completeness.

**States** (`lyricMessage(int)` line 3649 clears the box, sets `lyricStarts = new long[0]`, `lyricWords = null`
and shows one centred note, 16 sp, `NIGHT_MUTED` (B: `MUTED`), `-1 x -2`):

| state | text |
|---|---|
| loading | `R.string.lyrics_loading` ("Loading lyrics…") |
| none found, or the song's source is `"radio"` | `R.string.lyrics_not_found` ("No lyrics found") |
| every lookup failed (result null) | `R.string.lyrics_failed` ("Cannot load lyrics") |

**Loading** - `loadLyrics(Track track)` (line 3611), called from `updateWide` on a song change:

1. `key = track.key()`. Return if `key.equals(lyricKey)` or `lyricBox == null`. Otherwise `lyricKey = key;
   lyricStarts = new long[0]; lyricWords = null; lyricSynced = false; lyricAt = -1`.
2. In-memory cache: `lyricHeld.get(key)`; if present, `showLyricLines(held)` and return (logs
   "lyrics shown again, not read again"). Comment: "Lyrics already read show at once and are not asked for again:
   the player is built anew each time the phone is turned, and its lyrics would otherwise be fetched again every
   time."
3. `lyricMessage(R.string.lyrics_loading)`.
4. `length = track.duration > 0 ? track.duration : (nowTrack() == track ? nowDuration() : 0)` (comment: "A song
   from a feed may not say how long it is; the player knows once it plays").
5. A local `directory = new File(getNoBackupFilesDir(),"spotify").getAbsolutePath()` is computed and never used.
6. If `track.source.equals("radio")`: `lyricMessage(R.string.lyrics_not_found)`; return.
7. If `!lyricAsked.add(key)` (already being fetched): return, leaving "Loading lyrics…" up (comment: "Lyrics
   already on their way are not asked for twice; they show when they come").
8. On `io` (timed with `asked = elapsedRealtime()` for a log line "lyrics read in N ms"):
   - `found = null`.
   - If `MediaServer.own(track.source)` (source is `jellyfin`, `plex` or `subsonic`) and
     `MediaServer.ready(this, track.source)`: `found = MediaServer.lyrics(this, track)`.
   - If `track.source.equals("local")`: `found = LocalMusic.lyrics(this, track)` (lyrics embedded in the file).
   - If still null: `on = lyricServices()`; `sources` = JSONArray of the enabled ids in `LYRIC_SERVICES` order;
     `services` = those ids each followed by one space, concatenated (e.g. `"lrclib kugou "`);
     `song = key + (karaokeOn() ? "|words" : "|lines")`;
     `found = LyricCache.read(this, song, services)`; if that is null:
     `found = NativeBridge.INSTANCE.call("lyrics", {"source":track.source, "id":track.id, "title":track.title,
     "artist":track.artist, "duration":length, "words":karaokeOn(), "sources":sources})` then
     `LyricCache.write(this, song, services, found)`. An exception is logged ("lyrics failed: ...") and leaves
     `found` null. The native call is made even when `sources` is empty.
   - If `found != null`: `found = romanized(found)` (part 4: Traditional conversion and romanisation lines).
9. Back on `main`: `lyricAsked.remove(key)`; if the result is non-null `lyricHeld.put(key, result)`; then, only if
   `alive && key.equals(lyricKey) && lyricBox != null`: `showLyricLines(result)`.

**Drawing** - `showLyricLines(JSONObject result)` (line 3653). Result shape read here:
`{"lines":[{"text":String, "start":long ms, "romanized":String?, "words":[{"text":String,"start":long,"end":long}]?}],
"synced":boolean, "credit":{"name":String,"url":String}?}`.

- `result == null` -> "Cannot load lyrics". `lines` missing or empty -> "No lyrics found".
- Otherwise the box is cleared; `lyricSynced = result.optBoolean("synced")`; `lyricStarts[i] = line.start`;
  `lyricAt = -1`; `karaoke = lyricSynced && karaokeOn()`; `lyricWords = karaoke ? new long[n][] : null`;
  `lyricFilled = -1; sungSpan = null; romanSpan = null; lyricSettle = elapsedRealtime()+900`.
- One `TextView` per line (`-1 x -2`): text `line.text`; size `round(22 * lyricScale()/100)` sp (B: 20) where
  `lyricScale()` is pref `view/lyric_scale` clamped to 70..150, default 100; typeface `interBold`; line spacing
  multiplier 1.15; padding `0, 9, 0, 9` dp. Colour: timed lyrics start dim = `lyricDim()` = `0x55FFFFFF`
  (B: `MUTED`); untimed lyrics are all white (B: `TEXT`).
- Romanisation: if `line.romanized` is non-empty the text becomes `text + "\n" + romanized`, the second part with
  `RelativeSizeSpan(0.7f)` and the `Faded` span (paint alpha x 0.7).
- Karaoke: `lyricWords[i] = wordTimes(line)`; when non-null the row's text is re-set as `SPANNABLE` (comment: "A
  line whose words are timed is kept as text that can be lit a letter at a time").
- Tap on a line (only when `lyricSynced` and pref `view/lyric_tap`, default true): `seekNow(start);
  lastPosition = start; lastPositionAt = elapsedRealtime();` (comment: "A timed line plays from its start when
  tapped, as on the desktop"). Untimed lines are not clickable.
- Credit (comment: "A sheet from lrc.red names it under the last line, with a link back, as its terms ask and the
  desktop does"): if `result.credit.name` is non-empty, one more `TextView` after the last line: the name, 13 sp,
  `NIGHT_MUTED` (B: `MUTED`), underlined, padding top 18 dp / bottom 9 dp, `-2 x -2`. If `credit.url` starts with
  `"https://"`, tapping it calls `openUrl(url)` (ACTION_VIEW; on failure toast `R.string.open_link_failed`).
- Then `followLyrics()`.
- Untimed lyrics return to where they were read to: if `!lyricSynced && lyricKey.equals(lyricLeftKey) &&
  lyricLeft > 0`, a layout-change listener on the box, for as long as this `lyricScroll` is still the current one
  and `elapsedRealtime() < lyricSettle` (900 ms), posts `scroll.scrollTo(0, round(lyricLeft * box.getHeight()))`
  on every layout change; after that it removes itself. Finally `lyricLeftKey = ""`.
- A log line: "lyrics shown: N lines, timed, M word by word" or "... not timed, rolled with the song".

**Following timed lyrics** - `followLyrics()` (line 3716), run by `lyricTick` (part 1, line 71) and directly from
`showLyricLines` / `drawWideMode`:

- Returns unless `lyricBox != null && lyricSynced && lyricStarts.length > 0 &&
  lyricBox.getChildCount() >= lyricStarts.length`.
- Clock: `reported = nowPosition()`; when it differs from `lastPosition`: `lastPosition = reported;
  lastPositionAt = now`. `at = lastPosition + (nowPlays() && !nowLoading() ? min(now - lastPositionAt, 3000) : 0)`
  - between reports the time runs on locally, for at most 3 s.
- Current line = the last `i` with `lyricStarts[i] <= at + 150` (a line lights 150 ms early; -1 before the first).
- When the line changes: the old line gets `unsweep(...)` and colour `lyricDim()`; `lyricAt = line;
  lyricFilled = -1; lyricSwept = 0`. If `line < 0`: `lyricScroll.smoothScrollTo(0,0)` and return. Else the new
  line's colour is white (B: `TEXT`) and, if pref `view/lyric_follow` (default true), `centreLyric(row)`.
- If `line >= 0`: `sweep(line, at)` (karaoke fill).

`centreLyric(TextView row)` (line 3699): `settling = elapsedRealtime() < lyricSettle`. Posts to the scroll view:
`y = max(0, row.top + row.height/2 - scroll.height/2)`; `scrollTo` when settling, `smoothScrollTo` otherwise.
While settling it also adds a layout-change listener to the row that re-does the immediate `scrollTo` on every
layout change, and removes itself once the scroll view was replaced, the settle time has passed, or the row is no
longer `lyricBox.getChildAt(lyricAt)`. Doc: "Lines just drawn, as after the phone is turned, have no place until
they are laid out, and the box's padding then moves them once more: for that moment the scroll goes to the line
at once and follows it, where otherwise it glides."

**Karaoke fill** - `sweep(int line, long at)` (line 3792): for a line with word times (`lyricWords[line]`, triples
`start, end, charEndIndex`) whose text is `Spannable`:

- Small steps back are ignored: `if(at < lyricSwept && lyricSwept - at < 600) at = lyricSwept; lyricSwept = at;`
  (comment: "The time runs on between the player's reports and is put right by each: a small step back is not
  drawn").
- `filled` = number of characters lit: all characters of words whose `end <= at`, plus for the word being sung
  `round((to-from) * (at-start) / max(1, end-start))` of its characters (0 before its `start`).
- If the last lit char is a high surrogate and `0 < filled < length`, one more is lit (comment: "A letter written
  as a pair is lit whole").
- Nothing is done when `filled == lyricFilled` or the word lengths exceed the shown text.
- First draw of the line (`lyricFilled < 0`): the row's base colour becomes `0x80FFFFFF` (B: `MUTED`) - "the
  line's own colour becomes that of the letters still to come"; `sungSpan = ForegroundColorSpan(white)` (B:
  `TEXT`); and if the text continues after the line (`shown.length() > length + 1`, i.e. a romanisation after the
  `\n`), `romanSpan = ForegroundColorSpan(lit colour with alpha x 0.7)` over `[length+1, end)` - "its
  pronunciation stays lit, a shade lighter".
- Then `sungSpan` covers `[0, filled)` (removed when `filled == 0`).

`unsweep(TextView row)` (line 3815) removes `sungSpan` and `romanSpan` from the row and nulls both fields.

`wordTimes(JSONObject line)` (line 3781, static): from `line.words` builds `long[words*3]` =
`{start, end, cumulativeCharCount}` per word; returns null when there are no words, a word is not an object, or
the summed word text lengths differ from `line.text.length()` (doc: "a line put into Traditional characters keeps
its words only while each still stands where it stood").

So, visually: timed, no word times: current line white, the rest `0x55FFFFFF`. Timed with word times: current line
`0x80FFFFFF` with the sung part white, the rest `0x55FFFFFF`. Untimed: all lines white.

**Rolling untimed lyrics** - `rollLyrics()` (line 3736), run by `lyricTick`; returns whether the lyrics are in
"rolling" state (which makes the tick run every 33 ms instead of 250 ms). Doc: "Lyrics without times cannot
follow the singing line by line, so with the song playing they roll with it: the first line is in the middle when
the singing is taken to begin, a little into the song, and the last when it is taken to end, a little before the
song does."

- Returns false unless: `wide != null`, `lyricBox`/`lyricScroll` exist, `!lyricSynced`, there are lines,
  `nowPlays()`, `!nowLoading()`, pref `view/lyric_follow` is true.
- `length = nowDuration()`, `room = lyricBox.height - lyricScroll.height`; false if `length <= 0`, `room <= 0` or
  `now < lyricSettle`.
- Updates `lastPosition`/`lastPositionAt` like `followLyrics`.
- If a finger touched the lyrics less than `ROLL_HOLD = 4000` ms ago (`now - lyricTouched < 4000`): returns true
  without scrolling (the user's scroll is respected for 4 s).
- `at = lastPosition + min(now - lastPositionAt, 3000)`;
  `part = clamp((at - length*0.06) / (length*0.86), 0, 1)`; target `= round(room * part)`;
  `gap = target - scrollY`. If `|gap| > dp(6)`: move 12 % of the gap this tick (at least 1 px in its direction)
  - "Far from its place, as after the song is moved or a hand lets go, it glides there; near, it keeps step";
  otherwise move the whole gap. `scrollTo(0, from + gap)` when non-zero. Returns true.

### 1.8 "Lyrics from other services" dialog (`chooseLyricServices`, line 3766)

Reached from the Settings page row `R.string.lyric_catalogues` ("Lyrics from other services", detail
`R.string.lyric_catalogues_detail`; part 4 line 3120), whose value text is `lyricServiceSummary()`.

- `dialog()` (themed `AlertDialog.Builder`), title `R.string.lyric_catalogues`.
- Multi-choice list of the five `LYRIC_SERVICE_NAMES` in order: "LRCLIB", "lrc.red", "Kugou 酷狗",
  "NetEase 網易雲", "YouTube Music" (ids `lrclib, lrcred, kugou, netease, youtube`); initially checked according
  to `lyricServices()`.
- Negative button `R.string.cancel` ("Cancel"): nothing saved.
- Positive button `R.string.save` ("Save"): writes the set of checked ids to `view` pref `lyric_services`
  (`putStringSet`, may be the empty set), calls `lyricsChanged()` (clears `lyricHeld`, sets `lyricKey = ""` so
  the next player update reloads lyrics), and if `page.equals("settings")` calls `showRows()`.

`lyricServiceSummary()` (line 3761): the display names of the enabled services joined with `", "`, or
`R.string.off` ("Off") when none is enabled.

### 1.9 YouTube video panel (`showVideo`, line 4346)

What it is: the service's YouTube player page (a view owned by `PlaybackService`, a `PlayerWebView`) shown inside
the library layout's `videoPanel` (a vertical `LinearLayout` created `GONE` by `buildLayout`, padding
`16, 8, 16, 8` dp) while a YouTube song plays. `showVideo()` runs at the top of every `updatePlayer()`, after the
Settings switch `R.string.show_video` changes, and from `buildLayout`.

- No-op when `videoPanel == null`.
- `page = PlaybackService.playerView()`, `track = PlaybackService.current`.
- Hidden state: when `page == null || track == null || !track.source.equals("youtube") || !videoShown()`
  (`videoShown()` = pref `view/show_video`, default true; "off, YouTube songs play as sound alone"): the panel is
  set `GONE`, the page is removed from the panel if it is its child, `seenVideo()`, return.
- Shown state:
  - First time (when `videoTitle == null`), a heading row is inserted at index 0 of the panel: horizontal,
    vertically centred; `videoTitle` (13 sp, `TEXT`, max 1 line, ellipsize END, `0 x 40 dp, weight 1`) and
    `icon("close", R.string.stop, ()->PlaybackService.command(this,"stop"))` (44 x 44 dp, `R.drawable.up_close`,
    label "Stop playback"; tapping it stops playback).
  - `videoTitle` is set to `track.title` when it differs.
  - If the page is not yet in the panel: it is removed from any previous parent; size:
    `width` = portrait `displayWidthPx - dp(32)`; landscape with the queue column open (`queueOpen()`)
    `dp(QUEUE_WIDTH - 24)` = 226 dp; landscape with it closed `pageWidth() - dp(32)`.
    `height = round(width * 9/16)`, and in landscape with the queue column closed `min(height, dp(150))`.
    The page gets background `round(Color.BLACK, 8)` and `clipToOutline = true` and is added as `-1 x height`.
  - The panel is made `VISIBLE`; `seenVideo()`.

`seenVideo()` (line 4371): `PlaybackService.playerAway(!foreground)` (comment: "The player may have been made
after Sonora came back on screen, so it hears both facts again"), then
`PlaybackService.playerSeen(foreground && wide == null && nowPlaying == null && videoPanel != null && page != null
&& page.getParent() == videoPanel && videoPanel.getVisibility() == VISIBLE)`. Doc: "Tells the player whether its
picture is on screen now, so it streams a small video while nobody sees it." Called from `showVideo`,
`clearPlayer`, `startPlayer`, `onResume`.

`releaseVideo()` (line 4378): removes every child of `videoPanel` that is a `PlayerWebView`, then
`PlaybackService.playerSeen(false)`. Called by `buildLayout` (before the layout is rebuilt) and `onDestroy`.
Doc: "Gives the page back to the service when Sonora's window goes, so it plays on without it."

### 1.10 Local music actions

All of these are reached from menus built elsewhere: the "Local music" chooser `localActions()` (part 3, line
2626: `R.string.scan_music -> scan`, `R.string.import_music -> importMusic`, `R.string.import_folder ->
importFolder`, and when the local library is not empty `R.string.m3u_import -> importM3u`,
`R.string.duplicates_find -> duplicates`); a song's menu (`R.string.tags_edit -> editTags` for local songs, part 2
line 1046; `R.string.delete_file` -> `deleteFile`, lines 1038-1041); a pinned/local playlist's popup
(`R.string.m3u_export -> exportM3u`, part 4 line 3531); and the first-run question (`askLocalMusic` -> `scan`).

**Scan the phone** - `scan()` (line 4312):

- Permission = `READ_MEDIA_AUDIO` on API 33+, `READ_EXTERNAL_STORAGE` below. If not granted:
  `requestPermissions({permission}, PERMISSION /*11*/)` and return (the answer is in section 4).
- `notice(getString(R.string.loading))` ("Loading…" in the page's subtitle line).
- On `io`: `added = library.scan(); library.add(added);` then on `main` if `alive`: `afterImport()` and a SHORT
  toast `getString(R.string.imported, added.size())` ("%1$d songs added").
- On any exception: on `main` if `alive`: `drawActions()` (puts the subtitle back) and `toast(R.string.permission_denied)`.

`afterImport()` (line 4320): `searchNotice = ""; source = "all"; drawActions(); open("songs");` - every import
ends on the Songs page with the source filter reset to all.

**Import files** - `importMusic()` (line 4114): `startActivityForResult(new Intent(ACTION_OPEN_DOCUMENT)
.setType("audio/*").addCategory(CATEGORY_OPENABLE).putExtra(EXTRA_ALLOW_MULTIPLE,true).addFlags(
FLAG_GRANT_READ_URI_PERMISSION|FLAG_GRANT_WRITE_URI_PERMISSION|FLAG_GRANT_PERSISTABLE_URI_PERMISSION), IMPORT /*10*/)`.
No try/catch. Result handling (end of `onActivityResult`): the picked URIs are `data.getClipData()` items or
`data.getData()`; for each, `keepAccess(uri, data.getFlags())`; a URI that cannot be kept gives
`toast(R.string.import_failed)` and is dropped. On `io`: `library.document(uri)` for each kept URI (failures
skipped silently), `library.add(added)`; on `main` if `alive`: `afterImport()` and a SHORT toast: `added` empty
-> `R.string.import_failed` ("Cannot read the chosen files, please import again."), else
`getString(R.string.imported, added.size())`.

**Add a folder** - `importFolder()` (line 4119): `startActivityForResult(new Intent(ACTION_OPEN_DOCUMENT_TREE)
.addFlags(READ|WRITE|PERSISTABLE), IMPORT_FOLDER /*13*/)`; if that throws, `toast(R.string.import_failed)`.
Result: ignored unless `RESULT_OK` with a tree URI. `keepAccess(tree, data.getFlags())` false ->
`toast(R.string.import_failed)`. Otherwise `notice(getString(R.string.loading))`; on `io`:
`gatherFolder(tree, DocumentsContract.getTreeDocumentId(tree), 0, files)` (exceptions ignored), then
`library.document(uri)` per file (failures skipped), `library.add(added)`; on `main` if `alive`: `afterImport()`
and a SHORT toast: empty -> `R.string.import_folder_empty` ("No music was found in this folder"), else
`getString(R.string.imported, added.size())`.

`keepAccess(Uri uri, int given)` (line 4124): if the grant flags include WRITE, try
`takePersistableUriPermission(uri, READ|WRITE)` -> true; on `SecurityException` fall through; then try
`takePersistableUriPermission(uri, READ)` -> true; on `SecurityException` -> false. Doc: "Keeps the access the
chooser gave: to read, and to write where it was given, which deleting a file needs."

`gatherFolder(Uri tree, String folder, int depth, List<Uri> into)` (line 4131): stops when `depth > 8` or
`into.size() >= 5000`. Queries `DocumentsContract.buildChildDocumentsUriUsingTree(tree, folder)` for
`COLUMN_DOCUMENT_ID, COLUMN_MIME_TYPE, COLUMN_DISPLAY_NAME`; rows with a null id are skipped; directories
(`MIME_TYPE_DIR`) are remembered; a file is taken when its mime type starts with `"audio/"` OR its lower-cased
extension is in `AUDIO_ENDINGS` = `mp3, m4a, aac, flac, ogg, oga, opus, wav, wma, aiff, aif, mka, 3gp, amr, mid,
midi`; taken as `DocumentsContract.buildDocumentUriUsingTree(tree, id)`. Reading stops at 5000 files. A folder
that cannot be read is skipped silently. Then it recurses into each sub-folder with `depth + 1` (files of a
folder before its sub-folders; levels 0 to 8).

**Export a local playlist as M3U** - `exportM3u(JSONObject list)` (line 4152): `exporting = list`;
`startActivityForResult(new Intent(ACTION_CREATE_DOCUMENT).addCategory(CATEGORY_OPENABLE)
.setType("audio/x-mpegurl").putExtra(EXTRA_TITLE, list.optString("title")+".m3u8"), EXPORT_M3U /*16*/)`; if that
throws: `exporting = null; toast(R.string.m3u_failed)`.
Result: `list = exporting; exporting = null`; ignored unless `list != null`, `RESULT_OK` and a target URI. On
`io`: `tracks = localList(list)`; open `getContentResolver().openOutputStream(to, "wt")` (null -> IOException
"unwritable"); write `LocalMusic.m3u(this, tracks)` as UTF-8. On `main` if `alive`, SHORT toast:
`getString(R.string.m3u_exported, tracks.size())` ("Exported %1$d songs"), or on any failure `R.string.m3u_failed`
("Could not read or write the playlist file").

`localList(JSONObject playlist)` (line 4147): the songs of local playlist `playlist.optString("id")`
(`Playlists.local(this, id)`) that are still in `library.read()` (matched by `Track.id`), as the library's current
`Track` objects (so renamed tags show). Also used by part 4 (line 3388) to open a local playlist's detail page.

**Import an M3U** - `importM3u()` (line 4157): `startActivityForResult(new Intent(ACTION_OPEN_DOCUMENT)
.addCategory(CATEGORY_OPENABLE).setType("*/*"), IMPORT_M3U /*17*/)`; if that throws `toast(R.string.m3u_failed)`.
Result: ignored unless `RESULT_OK` with a URI. On `io`:

- playlist name = the document's `OpenableColumns.DISPLAY_NAME` with its extension cut at the last dot (only when
  the dot is not the first character); if blank, `getString(R.string.playlist_label)` ("Playlist").
- the file is read in 16 KiB chunks; more than `4<<20` bytes (4 MiB) throws ("too_long"); a null stream throws
  ("unreadable").
- `found = LocalMusic.fromM3u(this, LocalMusic.decode(bytes), library.read(), counted)` (`counted[0]` receives how
  many songs the file names).
- if `found` is not empty: `Playlists.createLocal(this, name.trim(), found)`.
- any exception -> `found = null`.

On `main` if `alive`: null -> `toast(R.string.m3u_failed)`; empty -> `toast(R.string.m3u_none)` ("None of the
songs in this file are in the local library"); else `loadPlaylists()`, a LONG toast
`getString(R.string.m3u_imported, taken.size(), counted[0])` ("Imported %1$d of %2$d songs"), and
`open("playlists")`.

**Find duplicates** - `duplicates()` (line 4162): `twice = LocalMusic.duplicates(library.read())` (on the main
thread). Empty -> `toast(R.string.duplicates_none)` ("No duplicate songs"). Else
`openDetail(getString(R.string.local), getString(R.string.duplicates), getString(R.string.local), null, "", twice)`
- a detail page with kind "Local music", title "Duplicate songs", meta prefix "Local music", no cover, no
address, listing each duplicate set together.

**Edit tags** - `editTags(Track track)` (line 4168):

- If `PlaybackService.holding(track)` (the song is playing or lined up next): `toast(R.string.tags_playing)`
  ("Stop this song before editing its tags") and stop.
- Dialog (`dialog()`): title `R.string.tags_edit` ("Edit tags"). Body: a vertical form, padding `22, 8, 22, 0`
  dp, with three single-line `EditText`s built by `field(hint, InputType.TYPE_CLASS_TEXT)` (15 sp, text `TEXT`,
  hint `MUTED`), each with 8 dp bottom margin: hint `R.string.tags_title` ("Title") prefilled with `track.title`;
  `R.string.tags_artist` ("Artist") prefilled with `track.artist`; `R.string.tags_album` ("Album") prefilled with
  `track.album`.
- Negative `R.string.cancel`. Positive `R.string.save`:
  - values are trimmed. `changes` (a `LinkedHashMap` in this order): `"title"` only if non-empty and different;
    `"artist"` if different (may be emptied); `"album"` if different (may be emptied). No changes -> nothing.
  - `uri = Uri.parse(track.id)`. If `"media".equals(uri.getAuthority())` and API >= 30 (comment: "A scanned file
    is the system's to guard: from Android 11 it asks the listener before Sonora may write it"): on `io`
    `kind = LocalMusic.kind(this, track)` ("mp3", "flac" or ""); on `main` (if `alive`): if `kind` is empty ->
    `applyTags(track, changes, false)` (kept in the app only); else `retagging = track; retagChanges = changes;
    startIntentSenderForResult(MediaStore.createWriteRequest(getContentResolver(), singletonList(uri))
    .getIntentSender(), RETAG /*15*/, null, 0, 0, 0)`; if that throws: both fields nulled and
    `applyTags(track, changes, false)`. The system's consent screen answers in `onActivityResult(RETAG)`:
    on `RESULT_OK` -> `writeTags(track, changes)`; otherwise nothing is changed at all.
  - Otherwise (a picked document, or Android 10 and below): `writeTags(track, changes)`.

`writeTags(Track, Map)` (line 4196): again refuses with `toast(R.string.tags_playing)` when
`PlaybackService.holding(track)`. On `io`: `filed = LocalMusic.retag(this, track, changes)`; an exception is
logged and its message kept. On `main` if `alive`: if the message is exactly `"copy"` (comment: "The file may be
cut short: the whole new one was kept, and the listener is told where") a dialog: title `R.string.tags_edit`,
message `getString(R.string.tags_broken, LocalMusic.recovered(this))` ("The file could not be replaced and may be
damaged. The complete new file was kept in:\n%1$s"), one button `R.string.close` ("Close"); nothing else changes.
Otherwise `applyTags(track, changes, filed)` (for any other exception `filed` is false).

`applyTags(Track, Map, boolean filed)` (line 4210): `next = library.retag(track, newTitleOrOld, newArtistOrOld,
newAlbumOrOld, filed)`; if `page.equals("detail")`, every entry of `results` with `next.key()` is replaced by
`next`; toast `R.string.tags_saved` ("Tags written to the file") when `filed`, else `R.string.tags_saved_app`
("Updated in Sonora only; this file's tags cannot be written"); `showRows()`.

**Delete a file** - `deleteFile(Track track)` (line 4217). Doc: "Takes a song of the phone's own out of the
library and deletes its file too. Android asks the user itself before a file found by scanning goes; a file that
cannot be deleted stays, and so does its song." (For non-MediaStore files and Android < 11 the caller in part 2
first shows its own confirm dialog `R.string.delete_file` / `R.string.delete_file_detail` /
`R.string.delete_file_confirm`.)

- If the track is `PlaybackService.current` (same key): `PlaybackService.command(this, "stop")`.
- `uri = Uri.parse(track.id)`.
  - Authority `"media"`:
    - API >= 30: `deleting = track; startIntentSenderForResult(MediaStore.createDeleteRequest(resolver,
      singletonList(uri)).getIntentSender(), DELETE_FILE /*14*/, null, 0, 0, 0)`; return.
    - below: `resolver.delete(uri, null, null) > 0` -> `deleted(track)`; return. On `SecurityException`: on API
      >= 29, if it is a `RecoverableSecurityException`: `deleting = track; startIntentSenderForResult(
      ex.getUserAction().getActionIntent().getIntentSender(), DELETE_FILE, ...)`; return.
  - Any other authority: `DocumentsContract.deleteDocument(resolver, uri)` true -> `deleted(track)`; return.
  - Any other exception is logged ("cannot delete a file: ...").
- Falling through: `toast(R.string.delete_file_failed)` ("Cannot delete this file; the song stays in the library").

Result `DELETE_FILE` in `onActivityResult`: `track = deleting; deleting = null`; ignored unless non-null and
`RESULT_OK`. API >= 30: `deleted(track)` (comment: "From Android 11 the system has deleted the file by now; on
Android 10 it only allowed it"). Below: `resolver.delete(Uri.parse(track.id), null, null) > 0` ->
`deleted(track)`, otherwise (or on exception) `toast(R.string.delete_file_failed)`.

`deleted(Track)` (line 4231): `all = library.read(); all.removeIf(t -> t.id.equals(track.id)); library.save(all);
showRows(); toast(R.string.file_deleted)` ("File deleted and removed from the library"). (It does not remove the
song from `results` of an open detail page.)

### 1.11 Permission dialog after a refused scan (`onRequestPermissionsResult`, line 4322)

For request code `PERMISSION` (11) when the permission was refused and
`!shouldShowRequestPermissionRationale(permissions[0])` (comment: "Refused for good, Android no longer shows its
question: only the phone's settings can allow it now"): `dialog()` with title `R.string.permission_needed`
("Music access is needed"), message `R.string.permission_needed_detail`, negative `R.string.cancel`, positive
`R.string.permission_open_settings` ("Open settings") -> `startActivity(new Intent(
Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null)))`; if that throws
`toast(R.string.permission_denied)`. When the rationale may still be shown (a plain refusal):
`toast(R.string.permission_denied)` ("Music access was not granted. You can still pick files with \"Import
music\"."). Granted -> `scan()` runs again.

### 1.12 Toasts raised in this stretch

`toast(int)` is always `Toast.LENGTH_LONG`. Direct `Toast.makeText` calls are marked SHORT/LONG.

| where | string | length |
|---|---|---|
| queue row tapped, Spotify song, not signed in | `R.string.login` | LONG |
| `importFolder` cannot start / tree access not kept / a picked file's access not kept | `R.string.import_failed` | LONG |
| files imported, none readable | `R.string.import_failed` | SHORT |
| files / folder / scan imported | `R.string.imported` (count) | SHORT |
| folder had no music | `R.string.import_folder_empty` | SHORT |
| scan threw | `R.string.permission_denied` | LONG |
| permission refused (plain), settings cannot open | `R.string.permission_denied` | LONG |
| `exportM3u`/`importM3u` cannot start, import failed | `R.string.m3u_failed` | LONG |
| export done / failed | `R.string.m3u_exported` (count) / `R.string.m3u_failed` | SHORT |
| import: nothing matched | `R.string.m3u_none` | LONG |
| import done | `R.string.m3u_imported` (taken, total) | LONG |
| no duplicates | `R.string.duplicates_none` | LONG |
| tags: song is playing | `R.string.tags_playing` | LONG |
| tags saved to file / app only | `R.string.tags_saved` / `R.string.tags_saved_app` | LONG |
| delete failed / done | `R.string.delete_file_failed` / `R.string.file_deleted` | LONG |
| microphone refused | `R.string.wave_live_denied` | LONG |
| visualizer failed (once) | `R.string.wave_live_failed` | LONG |
| `SpotifyAccount.Listener.error(message)` | the resource id passed in | LONG |
| favourite on the computer failed | the id from `desktopTrouble(e)` via `later` | LONG |

### 1.13 Shared building blocks defined in this stretch (used by every screen of the app)

These are not screens, but every screen in all five parts is made of them, so their look is part of the UI:

- `text(value, size, color)` (4407): the standard label - Inter regular (`R.font.inter_regular`, field `inter`),
  size in sp, no font padding, vertically centred. Bold labels set `interBold` (`R.font.inter_semibold`) after.
- `pill(label, primary, action)` (4414) and `button(parent, label, action, primary)` (4419): the app's text
  buttons - fully rounded; primary = `PRIMARY` fill / `ON_PRIMARY` text; secondary = `CARD` fill, 1 dp `BORDER`
  outline, `TEXT` text; 13 sp semibold (12 sp and 40 dp high with 8 dp top margin through `button`). No ripple
  (the background is the plain shape), no disabled look.
- `icon(kind, label, action)` (4420) and the `Glyph` view (4426): the app's icon buttons - 44 x 44 dp touch
  target by default (callers often override the size), a 20 dp vector icon centred in it, ripple background,
  the label as content description, announced as a button. Colours, the filled primary circle, the accent tint,
  the "repeat one" variant, the dot under an active shuffle/repeat and the round avatar are specified at the end
  of section 6 (`Glyph.onDraw`), the kind -> drawable table too (`glyphResource`).
- `rule(color)` (4410): hairline divider, `max(1 px, 0.7 dp)` high, full width.
- `round(color, radius)` (4411) and `selectable()` (4412): rounded filled background; platform ripple.
- `Square` (4424): a square container (height = width) for cover cards.
- `marquee(textView)` (3873): endlessly scrolling single-line text with a 14 dp fading edge, used for the full
  screen player's titles.
- `clock(ms)` (4421): time labels `m:ss`.
- `toast(resId)` (4405): long toast.
- `dp(value)` (4406), `vertical()` (4408), `horizontal()` (4409): unit conversion and plain linear layouts.

---------------------------------------------------------------------------------------------------------------

## 2. STATE

### 2.1 Fields declared in this stretch

| field (line) | type | meaning | who changes it |
|---|---|---|---|
| `sheetQueue` (3589) | `LinearLayout` | The row container of the portrait queue drawer; non-null exactly while the drawer is up. | Set in `showQueue`; nulled by the drawer's dismiss listener. Read by `updatePlayer` (part 2) and `queueRow`. |
| `sheetQueueScroll` (3589) | `ScrollView` | The drawer's scroll view (its tag holds the resting scroll Y, see 1.6). | Same as above. |
| `sheetQueueDrawn` (3589) | `String`, `""` | Signature of what was last drawn into the drawer (return value of `drawQueue`). | `showQueue`, `updatePlayer`, dismiss listener (`""`). |
| `lyricHeld` (3604) | `LinkedHashMap<String,JSONObject>` (access-ordered, initial capacity 8, load 0.75, `removeEldestEntry` when `size() > 8`) | In-memory LRU of the last 8 lyric results by `Track.key()`, already romanised. Survives rotation and player rebuilds; lost with the activity. | `loadLyrics` (get/put on main); cleared by `lyricsChanged()` (part 4) when a lyric setting changes. |
| `lyricAsked` (3606) | `Set<String>` (`HashSet`) | Keys whose lyrics are being fetched right now. | `loadLyrics`: add on main before the fetch, remove on main when it returns. |
| `lyricSettle` (3608) | `long` (elapsedRealtime ms) | "Until when lines just drawn are put in place at once, without a glide." | `showLyricLines` and `drawWideMode` (lyrics mode) set it to now + 900. Read by `centreLyric`, `rollLyrics`, the restore listener. |
| `lyricLeftKey` (3610) | `String`, `""` | Key of the song whose untimed lyrics' scroll place was saved. | `clearPlayer` (set or `""`); `showLyricLines` resets to `""` after use. |
| `lyricLeft` (3610) | `float` | That scroll place as `scrollY / lyricBox.height` ("as a part of their height"). | `clearPlayer`. |
| `NIGHT_MUTED` (3713) | `static final int` = `0xB3FFFFFF` | Secondary text colour on the full screen player ("lies over a darkened cover whatever the theme, so what is on it is drawn light"). | constant |
| `lyricTouched` (3731) | `long` | elapsedRealtime of the last touch event on `lyricScroll`. | `lyricScroll.dispatchTouchEvent`. Read by `rollLyrics`. |
| `ROLL_HOLD` (3732) | `static final long` = 4000 | ms the rolling lyrics wait after a touch. | constant |
| `LYRIC_SERVICES` (3753) | `static final String[]` = `{"lrclib","lrcred","kugou","netease","youtube"}` | Service ids as the native side names them (also the values stored in prefs). | constant |
| `LYRIC_SERVICE_NAMES` (3753) | `static final String[]` = `{"LRCLIB","lrc.red","Kugou 酷狗","NetEase 網易雲","YouTube Music"}` | Display names, same order. Not translated. | constant |
| `lyricWords` (3775) | `long[][]` | Per line: null, or triples `{wordStartMs, wordEndMs, charIndexWhereWordEnds}`. Null array when karaoke is off or lyrics untimed. | `showLyricLines`; nulled by `loadLyrics`, `lyricMessage`. |
| `lyricFilled` (3777) | `int`, -1 | Characters of the current line that are lit; -1 before its first draw. | `sweep`, `followLyrics` (reset on line change), `showLyricLines`. |
| `lyricSwept` (3777) | `long` | The time the line was last lit for. | `sweep`; reset to 0 on line change. |
| `sungSpan`, `romanSpan` (3778) | `ForegroundColorSpan` | The spans currently on the line being sung (sung part; romanisation). | `sweep` creates, `unsweep` removes and nulls, `showLyricLines` nulls. |
| `wide` (3822) | `FrameLayout` | Root of the full screen player, or null when none is up. THE flag for "a full screen player exists". | `buildPlayer` creates; `clearPlayer` nulls. |
| `wideBackdrop`, `wideCover` (3823) | `ImageView` | Blurred background; big cover. | `buildPlayer`. |
| `wideTitle`, `wideArtist`, `wideFrom`, `wideTo` (3824) | `TextView` | Title, artist, elapsed, total. | `buildPlayer`; texts by `updateWide` and the seek listener. |
| `wideSeek` (3825) | `SeekBar` | Position bar, max 1000. | `buildPlayer`, `updateWide`, `paintWide` (tint). |
| `wideHeart`, `wideToggle`, `wideShuffle`, `wideRepeat`, `wideShrink` (3826) | `Glyph` | Buttons. `wideShrink` exists only in landscape. | `buildPlayer`; `clearPlayer` nulls `wideShrink` only. |
| `wideControls`, `wideSwitch`, `wideQueue` (3827) | `LinearLayout` | Seek+buttons block; view switch; queue rows. | `buildPlayer`. |
| `wideDevice` (3829) | `Glyph` or null | "The button whose menu moves the song to the phone or the computer, or null with no computer paired." | `buildPlayer`. |
| `wideRight` (3830) | `FrameLayout` | Lyrics/queue area. | `buildPlayer`. |
| `wideQueueScroll` (3831) | `ScrollView` | Scroll view of `wideQueue` (tag = resting Y). | `buildPlayer`. |
| `wideWave` (3832) | `WaveView` | The wave at the bottom. | `buildPlayer`. NOT nulled by `clearPlayer` (so `applyWaveLive` may address a detached one). |
| `wideGroup`, `head` (3833) | `LinearLayout` | Cover+title group; portrait small heading (null in landscape). | `buildPlayer`; `clearPlayer` nulls `head`. |
| `headCover` (3834) | `ImageView` | Small cover in `head`. | `buildPlayer(true)` only; never nulled. |
| `headTitle`, `headArtist` (3835) | `TextView` | Texts in `head`. | `buildPlayer(true)`; `updateWide`. |
| `wideModes` (3836) | `final Glyph[3]` | The three view-switch buttons. | `buildPlayer`. |
| `wideKey` (3837) | `String`, `""` | Key of the song the player last loaded cover/colours/lyrics for. | `buildPlayer` (`""`), `updateWide`. |
| `wideQueueDrawn` (3837) | `String`, `""` | Signature of the queue drawn in the player. | `buildPlayer`, `paintWide` (`""`), `drawWideQueue`. |
| `accent` (3839) | `int` | "A light colour taken from the cover, for the progress, the heart and what is switched on." White until `paintWide` answers. | `buildPlayer` (white), `paintWide`. |
| `WIDE_MODES` (3840) | `static final String[]` = `{"cover","lyrics","queue"}` | Values of pref `wide_mode`. | constant |
| `wideIdle` (3841) | `final Runnable` = `() -> setWideIdle(true)` | The 5 s hide timer's action. | posted by `awaitIdle`, removed by `setWideIdle`, `awaitIdle`, `clearPlayer`. |
| `IDLE_GROW` (3842) | `static final float` = 1.12 | Scale of the cover group while the controls are away. | constant |
| `wideHidden` (3844) | `boolean` | "Whether the cover view has put its controls away." | `setWideIdle`; `clearPlayer` (false). |
| `AUDIO_ENDINGS` (4129) | `static final Set<String>` | File extensions accepted by the folder import (list in 1.10). | constant |
| `deleting` (4145) | `Track` | The song whose system delete-consent is pending. | `deleteFile`; taken and nulled in `onActivityResult(DELETE_FILE)`. |
| `retagging` (4145) | `Track` | The song whose system write-consent is pending. | `editTags`; taken and nulled in `onActivityResult(RETAG)`. |
| `retagChanges` (4145) | `Map<String,String>` | The tag changes waiting for that consent (keys `title`, `artist`, `album`). | same. |
| `exporting` (4145) | `JSONObject` | The local playlist waiting for its export target. | `exportM3u`; taken and nulled in `onActivityResult(EXPORT_M3U)`. |
| `MICROPHONE` (4338) | `static final int` = 13 | Permission request code for `RECORD_AUDIO`. (Same number as the activity request code `IMPORT_FOLDER`; they are different namespaces.) | constant |
| `waveFailedShown` (4339) | `boolean` | Whether the "cannot read the sound" toast was already shown. | `waveFailed` (true); `setWaveLive` in part 4 (false). |
| `remoteAsked` (4390) | `static boolean` | Whether the Spotify app-remote consent was already requested in this process. | `askSpotifyRemote`. |
| `Glyph` instance fields (4427) | see 2.4 | | |

Fields of other parts that this stretch writes: `nowPlaying`, `lyricScroll`, `lyricBox`, `lyricKey`,
`lyricStarts`, `lyricSynced`, `lyricAt`, `lastPosition`, `lastPositionAt`, `seeking`, `videoTitle`, `source`,
`searchNotice`, `results` (element replacement in `applyTags`), `foreground`, `alive`, `request` (incremented in
`onDestroy`), `spotifyRevision`, `spotifyWasReady`, `spotifyRetry`, the static `PlaybackService.watched`,
`Offline.changed`.

### 2.2 SharedPreferences read or written in this stretch

File `"view"` (mode 0):

| key | type | default | meaning | read / written here |
|---|---|---|---|---|
| `wide_mode` | String | `"queue"` | Which view the full screen player shows: `cover`, `lyrics`, `queue`; anything else counts as `queue`. | read `wideMode()`; written by the view switch (also by Settings and the landscape bar's lyrics button, outside). |
| `lyric_services` | StringSet | absent = all five ids | Lyric services the listener left on; ids from `LYRIC_SERVICES`. An empty set means none. | read `lyricServices()`; written `chooseLyricServices`. |
| `karaoke_lyrics` | boolean | true | Word-by-word fill; also selects the `|words` / `|lines` cache variant and the native `words` flag. | read `karaokeOn()`. |
| `lyric_tap` | boolean | true | Tapping a timed line seeks to it. | read `showLyricLines`. |
| `lyric_follow` | boolean | true | Centre the sung line / roll untimed lyrics. | read `followLyrics`, `rollLyrics`. |
| `lyric_scale` | int | 100 (clamped 70..150) | Lyric text size in percent. | read via `lyricScale()`. |
| `idle_hide` | boolean | true | Cover view hides its controls after 5 s. | read via `idleHide()` in `awaitIdle`. |
| `wave` | boolean | true | The wave is drawn. | read via `waveOn()`. |
| `wave_live` | boolean | false | The wave follows the phone's real output (needs `RECORD_AUDIO`). | read `waveLive()`; written in `onRequestPermissionsResult(MICROPHONE)`. |
| `backdrop` | boolean | true | Blurred cover as background. | read via `backdropOn()` in `paintWide`. |
| `keep_awake` | boolean | false | Keep the screen on while playing in the full screen player. | read via `keepAwake()` in `updateWide`. |
| `show_video` | boolean | true | Show the YouTube picture. | read `videoShown()`. |
| `queue_open`, `side_open` | boolean | true | Landscape columns (read through `queueOpen()` / `pageWidth()` in `showVideo`). | read only. |

Other files:

| file | key | type | what happens here |
|---|---|---|---|
| `"spotify_library"` | `synced_at` | long | removed by `loginSpotify()` (forces a library sync after the next sign-in); read by `syncedLately("spotify")` in `changed()`. |
| `"youtube_library"` | `synced_at` | long | removed in `onActivityResult(992)` on `RESULT_OK`. |
| `"favorites"` | `source+":"+id` -> track JSON | String | through `library.toggleFavorite` / `library.favorite`. |
| `"local_tags"` | track id -> track JSON | String | through `library.retag(..., filed=false)` (app-only tag edits); removed when `filed`. |
| `"desktop"` | `name` | String | read through `DesktopLink.name(this)`. |
| `"spotify_remote"` | `authorized` | boolean | read through `SpotifyRemote.authorized(this)`; written by `SpotifyRemote.authorized(this,result,data)`. |

### 2.3 Files and other persistent things

- Lyric cache (class `LyricCache`): `getCacheDir()/lyrics/<sha256-hex of song>.json`, where
  `song = track.key() + "|words"` or `"|lines"`; content `{"services": "<enabled ids, each followed by a space>",
  "found": <result>}`. Found lyrics are served for 90 days, "none" answers for 3 days and only for the same
  `services` string; results flagged `"unsure"` are not stored; at most 400 files. This stretch only calls
  `LyricCache.read` / `LyricCache.write` with those two strings - the `song` and `services` formats must stay
  byte-identical or existing caches are simply missed.
- Persisted URI permissions (`takePersistableUriPermission`) for imported documents and folder trees; the
  library stores the document URIs as `Track.id` for source `"local"`.
- The local library itself (through `library.add/save/retag`), local playlists (`Playlists.createLocal`),
  the exported `.m3u8` (UTF-8, written to the URI the user picked, mode `"wt"`).
- `LocalMusic.recovered(this)` = `<externalFilesDir or filesDir>/recovered`, shown in the "tags broken" dialog.
- `new File(getNoBackupFilesDir(),"spotify")`: its path is computed in `loadLyrics` and not used.

### 2.4 `Glyph` state (line 4427)

`String kind` (which icon), `boolean active`, `boolean single` (repeat-one), `boolean filled` (primary-colour
circle behind), `boolean night` (drawn light because it sits inside `wide`; computed in `onAttachedToWindow`),
`int tint` (0 = automatic), `String rendered` (drawable key currently loaded), `Bitmap picture` (an avatar to draw
instead of the icon), private `Bitmap shaded`, private `Matrix fit`, `Drawable drawable`, `final Paint paint`
(anti-aliased). Callers change `kind/active/single/tint/picture` and call `invalidate()`.

### 2.5 Across rotation and restart

- The manifest declares `android:configChanges="orientation|screenSize|keyboardHidden"` and
  `launchMode="singleTop"` for `MainActivity`, so a rotation does NOT recreate the activity: all fields survive
  and `onConfigurationChanged` rebuilds the views by hand (section 4). Nothing in this stretch uses
  `onSaveInstanceState`.
- Kept across a rotation by this stretch: whether a full screen player was open (it is reopened in the new
  shape), `lyricHeld` (no refetch), the scroll place of untimed lyrics (`lyricLeftKey`/`lyricLeft`), the view mode
  (pref).
- Not kept: the queue drawer (a `Dialog`; it is not dismissed or rebuilt by this code on rotation), the resting
  scroll tags, `accent` (recomputed), the idle-hidden state.
- Across process restart only the preferences and files above remain. `remoteAsked` is static: once per process.

---------------------------------------------------------------------------------------------------------------

## 3. CALLS OUT

Threads: "main" = UI thread; "io" = `io.execute`.

### PlaybackService

| member | called from (thread) | with | result / failure |
|---|---|---|---|
| `PlaybackService.queue()` | `drawQueue`, queue row tap (main) | - | a copy of the queue (empty with no service). |
| `PlaybackService.current` (static volatile) | `drawQueue`, `toggleFavoriteNow`, `deleteFile`, `showVideo` (main) | - | may be null. |
| `PlaybackService.played()` | `drawQueue` (main) | - | history indexes, earliest first. |
| `PlaybackService.shuffle` | `drawQueue` (main) | - | label choice + signature. |
| `PlaybackService.play(this, live, to)` | queue row tap (main); `onResume` Spotify retry after 2500 ms (main) | the live queue and index | starts the foreground service with action `"queue"`, extra `"index"`; no return value. |
| `PlaybackService.command(this, "stop")` | `deleteFile` when the song is current; video panel's close button (main) | action | `startService` with that action when a service is active. |
| `PlaybackService.holding(track)` | `editTags`, `writeTags` (main) | track | true -> refuse with toast `tags_playing`. |
| `PlaybackService.playerView()` | `showVideo`, `seenVideo` (main) | - | the YouTube page view or null. |
| `PlaybackService.playerAway(boolean)` | `seenVideo` (`!foreground`), `onResume` (false), `onPause` (true), `onDestroy` (true) | | |
| `PlaybackService.playerSeen(boolean)` | `seenVideo`, `releaseVideo` (false) | | |
| `PlaybackService.watched` (static) | `onStart` = true, `onStop` = false | | "Out of sight ... the service stops telling the window of every half second". |
| indirectly via part 3 helpers | `control("shuffle"|"previous"|"toggle"|"next"|"repeat")`, `seekNow(ms)`, `nowTrack/nowPlays/nowLoading/nowShuffle/nowRepeat/nowDuration/nowPosition` | | these act on the phone or on the paired computer. |

### Lyrics sources

| member | thread | with | result / failure |
|---|---|---|---|
| `MediaServer.own(track.source)` / `MediaServer.ready(this, source)` | io | | gate for the server lookup. |
| `MediaServer.lyrics(this, track)` | io | | JSON or null (null = look elsewhere). |
| `LocalMusic.lyrics(this, track)` | io | only for source `"local"` | JSON or null; it overwrites whatever the previous step gave. |
| `LyricCache.read(this, song, services)` | io | strings of 2.3 | JSON or null. |
| `NativeBridge.INSTANCE.call("lyrics", payload)` | io | payload of 1.7 step 8 | JSON; exception -> logged, result null -> "Cannot load lyrics". |
| `LyricCache.write(this, song, services, found)` | io | | - |
| `romanized(found)` (part 4; itself calls `NativeBridge` `"romanize"`) | io | | same object, possibly with replaced lines. |

### Artwork

| member | thread | use |
|---|---|---|
| `Artwork.load(this, imageView, track, io)` | main (it works on `io` itself) | `wideCover`, `headCover`; also inside `artwork(track)` for queue rows. |
| `Artwork.bitmap(this, track)` | io (`paintWide`) | blocking; null -> no backdrop/accent change. |
| `Artwork.trim()` | main (`onTrimMemory`, level >= `TRIM_MEMORY_UI_HIDDEN`) | empties the in-memory cover cache. |

### Library, LocalMusic, Playlists

| member | thread | use |
|---|---|---|
| `library.favorite(track)` | main (`updateWide`) | heart state. |
| `library.toggleFavorite(track)` | main (`toggleFavoriteNow`) | then `showRows(); updatePlayer()`. |
| `library.read()` | main (`localList`, `duplicates`, `deleted`); io (`IMPORT_M3U`, `EXPORT_M3U` via `localList`) | local songs. |
| `library.save(list)` | main (`deleted`) | |
| `library.scan()` + `library.add(added)` | io (`scan`) | exception -> toast `permission_denied`. |
| `library.document(uri)` + `library.add(added)` | io (IMPORT, IMPORT_FOLDER) | per-file exceptions skipped. |
| `library.retag(track,title,artist,album,filed)` | main (`applyTags`) | returns the new `Track`. |
| `LocalMusic.duplicates(list)` | main | |
| `LocalMusic.kind(this, track)` | io | `"mp3"`, `"flac"` or `""`. |
| `LocalMusic.retag(this, track, changes)` | io | boolean; exception message `"copy"` is special (1.10). |
| `LocalMusic.recovered(this)` | main | path string for the dialog. |
| `LocalMusic.m3u(this, tracks)` | io | the file text. |
| `LocalMusic.decode(bytes)`, `LocalMusic.fromM3u(this, text, library.read(), counted)` | io | matched tracks; `counted[0]` total. |
| `Playlists.local(this, id)` | caller's thread (`localList`) | |
| `Playlists.createLocal(this, name, tracks)` | io | exception -> import failed. |

### DesktopLink, Spotify, accounts, others

| member | thread | use |
|---|---|---|
| `DesktopLink.paired(this)` | main (`buildPlayer`) | whether the device button exists. |
| `DesktopLink.name(this)` | main (`updateWide`) | "Playing on %1$s". |
| `DesktopLink.like(this)` | io (`toggleFavoriteNow` while following) | exception -> `later(desktopTrouble(e))`; then `main.post(askComputer)`. |
| `account.ready` | main | queue row guard; `changed()`. |
| `account.web()`, `account.login(this)` | main (`loginSpotify`) | `login` starts `SpotifyLoginActivity` for result `SpotifyAccount.AUTH_REQUEST` (991). |
| `account.attach(this)` | main (`onResume`, when `account != null`) | re-registers this activity as `SpotifyAccount.Listener`; triggers `changed()`. |
| `account.detach(this)` | main (`onDestroy`) | |
| `SpotifyRemote.authorized(this)` / `SpotifyWeb.ready(this)` | main (`askSpotifyRemote`) | gates. |
| `SpotifyRemote.authorize(this)` | main, 1500 ms after `onResume` | opens the Spotify auth activity with request code `SpotifyRemote.AUTHORIZE` (0x5370). |
| `SpotifyRemote.authorized(this, result, data)` | main (`onActivityResult`) | stores the consent and connects. |
| `WebAccount.is(kind)` | main (`onActivityResult(993)`) | |
| `Themes.isLink(text)` | main (`handleIntent`) | text starts with `sonora://theme/` (case-insensitive). |
| `AutoService.playSearch(getApplicationContext(), query)` | main (it works on its own executor) | voice "play ..." request. |
| `Offline.changed = this::downloadsChanged` / `= null` | main (`onResume` / `onDestroy`) | |
| `WriteBack.retry(this)`, `Scrobbler.retry(this)` | main (`onResume`) | |
| `WaveView`: `setOnFailure`, `setLive`, `setPlaying`, `setColor` | main | |
| `ScrobbleLoginActivity.TOKEN` (`"token"`), `WebLoginActivity.KIND` (`"kind"`) | main | result extras. |
| `PlayerWebView` | main (`releaseVideo`) | `instanceof` test only. |

---------------------------------------------------------------------------------------------------------------

## 4. ANDROID PLUMBING

### 4.1 Lifecycle methods in this stretch

- `onStart()` (4398): `super`; `PlaybackService.watched = true`; `updatePlayer()`; if `wide != null`:
  `main.removeCallbacks(lyricTick); main.post(lyricTick)`.
- `onResume()` (4389), in this order: `super`; `foreground = true`; `Offline.changed = this::downloadsChanged`;
  `WriteBack.retry(this)`; `Scrobbler.retry(this)`; `awaitDesktop()`; `askLocalMusic()`; `clearMissingSoon()`;
  if `spotifyRetry` is non-null and non-empty: copy it and `spotifyRetryIndex`, set `spotifyRetry = null`, and
  `main.postDelayed(() -> { if(alive) PlaybackService.play(this, again, at); }, 2500)` (the queue that could not
  start because the Spotify app was not running is started again 2.5 s after returning);
  `PlaybackService.playerAway(false)`; `if(account != null) account.attach(this)`; `updatePlayer()`;
  `seenVideo()`; `askSpotifyRemote()`.
- `onPause()` (4401): `foreground = false; leaveDesktop(); PlaybackService.playerAway(true); super`.
- `onStop()` (4399): `PlaybackService.watched = false; main.removeCallbacks(lyricTick); super`.
- `onDestroy()` (4404), in this order: `Offline.changed = null; PlaybackService.playerAway(true);
  releaseVideo(); alive = false; request++; account.detach(this); unregisterReceiver(updates);
  main.removeCallbacksAndMessages(null); io.shutdown(); super`. The playback service is not stopped.
- `onTrimMemory(int level)` (4400): `super`; `if(level >= TRIM_MEMORY_UI_HIDDEN) Artwork.trim()`.
- Comment over `onStart`: "Out of sight, nothing is drawn: the service stops telling the window of every half
  second, the lyrics stop following, and the covers kept for a quick redraw are let go."

### 4.2 Configuration changes - `onConfigurationChanged(Configuration config)` (3847)

`super`; `sideways = config.orientation == ORIENTATION_LANDSCAPE`; if it equals `landscape`, return (screen-size
or keyboard changes without a change of orientation do nothing). Otherwise (comment: "The window is built again
for the new shape; a full screen player that was open opens again in it"):

1. `open = wide != null`.
2. If `nowPlaying != null`: `upright = nowPlaying; nowPlaying = null; clearPlayer(); upright.dismiss();`
   else if `wide != null`: `frame.removeView(wide); clearPlayer();`.
3. `rebuild()` (part 4: `buildLayout()` re-reads the orientation into `landscape`, `systemBars(!landscape)`,
   `root.requestApplyInsets()`, redraws tabs/actions/rows/player and restores the page scroll).
4. `if(open) openNowPlaying();` - in the new orientation: the portrait dialog or the landscape overlay.

### 4.3 Back - `onBackPressed()` (4403)

Comment: "Back only moves between pages or leaves the window; the song plays on, as the service owns the player."
In order:

1. `wide != null && nowPlaying == null` (the landscape full screen player is up) -> `hideWide()`.
2. `page` is `"detail"`, `"accounts"` or `"scrobbling"` -> `goBack()`.
3. `page` is `"genre"` -> `open("search")`.
4. `page` is not `"home"` -> `open("home")`.
5. Otherwise `super.onBackPressed()` (leaves the activity).

The portrait full screen player and the queue drawer are `Dialog`s and receive Back themselves (dismiss; animated
close then dismiss).

### 4.4 Intents received - `onNewIntent(Intent)` (4387) and `handleIntent(Intent)` (4388)

`onNewIntent`: `super; setIntent(intent); handleIntent(intent);`. `handleIntent` is also called from `onCreate`
with `getIntent()`. Checks, first match wins:

1. Action `"android.media.action.MEDIA_PLAY_FROM_SEARCH"`: `asked = intent.getStringExtra(SearchManager.QUERY)`
   (extra name `"query"`); `AutoService.playSearch(getApplicationContext(), asked == null ? "" : asked)`; return.
2. `intent.getData() != null && Themes.isLink(data.toString())` (a `sonora://theme/...` link):
   `offerTheme(data.toString())`; return.
3. `intent.getData() != null`: `id = spotifyId(data.toString())` (accepts `spotify:track:<22 alphanumerics>` or an
   `open.spotify.com` URL whose path has `track/<22 alphanumerics>`); when non-null: `source = "all";
   search.setText(data.toString()); open("search");`.

Anything else (the plain launcher intent) is ignored. Manifest filters for `MainActivity`: MAIN/LAUNCHER; VIEW of
`https://open.spotify.com/track/...`; `MEDIA_PLAY_FROM_SEARCH`; VIEW of `sonora://theme`.

### 4.5 Intents sent / activities started for result

| request code | constant | started by | intent |
|---|---|---|---|
| 10 | `IMPORT` | `importMusic` | `ACTION_OPEN_DOCUMENT`, type `audio/*`, `CATEGORY_OPENABLE`, `EXTRA_ALLOW_MULTIPLE=true`, flags READ+WRITE+PERSISTABLE grant |
| 13 | `IMPORT_FOLDER` | `importFolder` | `ACTION_OPEN_DOCUMENT_TREE`, same flags |
| 14 | `DELETE_FILE` | `deleteFile` | `IntentSender` of `MediaStore.createDeleteRequest` (API 30+) or of a `RecoverableSecurityException`'s user action (API 29) |
| 15 | `RETAG` | `editTags` | `IntentSender` of `MediaStore.createWriteRequest` (API 30+) |
| 16 | `EXPORT_M3U` | `exportM3u` | `ACTION_CREATE_DOCUMENT`, `CATEGORY_OPENABLE`, type `audio/x-mpegurl`, `EXTRA_TITLE = <title>.m3u8` |
| 17 | `IMPORT_M3U` | `importM3u` | `ACTION_OPEN_DOCUMENT`, `CATEGORY_OPENABLE`, type `*/*` |
| 991 | `SpotifyAccount.AUTH_REQUEST` | `loginSpotify` -> `account.login(this)` | `SpotifyLoginActivity` |
| 0x5370 | `SpotifyRemote.AUTHORIZE` | `askSpotifyRemote` -> `SpotifyRemote.authorize(this)` | Spotify auth library login activity, scope `app-remote-control` |

Without result: `Settings.ACTION_APPLICATION_DETAILS_SETTINGS` with `package:<this package>` (permission dialog);
`ACTION_VIEW` of the lyric credit URL through `openUrl`.

### 4.6 `onActivityResult(int code, int result, Intent data)` (4234)

`super` first, then the first matching branch (each returns):

| code | handling |
|---|---|
| `SpotifyRemote.AUTHORIZE` (0x5370) | `SpotifyRemote.authorized(this, result, data)`. |
| `SCROBBLE` (994, part 3) | `scrobbleApproved(result == RESULT_OK && data != null ? data.getStringExtra(ScrobbleLoginActivity.TOKEN) : null)`. |
| `AVATAR` (18) | if `RESULT_OK` and `data.getData() != null`: `avatarPicked(data.getData())`. |
| `SpotifyAccount.AUTH_REQUEST` (991) | if `RESULT_OK`: `spotifyRevision++; spotifyWasReady = false;` (the listener's `changed()` then syncs). |
| 992 (YouTube login, literal) | if `RESULT_OK`: remove `synced_at` from prefs `"youtube_library"`; `restoreYouTube()`. |
| 993 (web login for Deezer / Apple Music, literal) | always `forgetHome("applemusic"); forgetHome("deezer");` then `kind = RESULT_OK && data != null ? data.getStringExtra(WebLoginActivity.KIND) : null`; if `kind != null && WebAccount.is(kind)`: `showRows(); syncServer(kind);`. |
| `RETAG` (15) | take and null `retagging`/`retagChanges`; if both were set and `RESULT_OK`: `writeTags(track, changes)`. |
| `EXPORT_M3U` (16) | see 1.10. |
| `IMPORT_M3U` (17) | see 1.10. |
| `DELETE_FILE` (14) | see 1.10. |
| `IMPORT_FOLDER` (13) | see 1.10. |
| `IMPORT` (10) | final branch: ignored unless `RESULT_OK` and `data != null`; see 1.10. |

### 4.7 Permissions

- `scan()`: `READ_MEDIA_AUDIO` (API 33+) or `READ_EXTERNAL_STORAGE`, request code `PERMISSION` = 11.
- `requestNotificationPermission()` (4321): on API 33+, when `POST_NOTIFICATIONS` is not granted,
  `requestPermissions({POST_NOTIFICATIONS}, 12)`. Called before starting playback (the full screen play button
  here; the mini player's play button, row taps, "add to queue" elsewhere). Its answer (code 12) is not handled:
  playback goes on either way.
- `RECORD_AUDIO`, request code `MICROPHONE` = 13, is requested by `setWaveLive(true)` in part 4.
- `onRequestPermissionsResult(code, permissions, grants)` (4322): `super`;
  `granted = grants.length > 0 && grants[0] == PERMISSION_GRANTED`.
  - code 11: granted -> `scan()`; else the dialog or toast of 1.11.
  - code 13: `view` pref `wave_live = granted`; if not granted `toast(R.string.wave_live_denied)`;
    `applyWaveLive()`; `if(page.equals("settings")) showRows()`.
- `waveLive()` (4342): pref `wave_live` AND `RECORD_AUDIO` currently granted. Doc: "Whether the wave follows the
  sound itself; that needs the microphone permission, which Android asks for to read what the phone plays.
  Nothing is recorded or sent anywhere."
- `applyWaveLive()` (4343): `if(wideWave != null) wideWave.setLive(waveLive())`.
- `waveFailed()` (4344): the `WaveView` failure callback; shows `R.string.wave_live_failed` once
  (`waveFailedShown`).

### 4.8 Window insets and system bars

- Queue drawer panel: padding top/right/bottom from `systemBars | displayCutout` (API 30+).
- Full screen player body: base padding 20/10/20/10 dp plus `displayCutout` insets, and in portrait also
  `systemBars` insets (API 30+). Below API 30 neither listener changes padding.
- Portrait player dialog and queue drawer windows are edge-to-edge with transparent bars (see 1.2, 1.3).
- `systemBars(show)`: 1.3.

### 4.9 Receivers, services

- `unregisterReceiver(updates)` in `onDestroy` (registered by `registerUpdates()` in part 1 for
  `PlaybackService.UPDATE` = `"org.sonora.personal.UPDATE"`; that receiver calls `updatePlayer()`, which drives
  `showVideo`, the drawer queue and `updateWide`).
- `PlaybackService` is only ever started through its static helpers (`play`: `startForegroundService`, action
  `"queue"`, extra `"index"`; `command`: `startService` with the action name). It is never bound here.

### 4.10 `SpotifyAccount.Listener` (the activity implements it)

- `changed()` (4385): only if `alive`: `drawActions()`; if `account.ready && !spotifyWasReady`:
  `spotifyWasReady = true; if(!syncedLately("spotify")) syncSpotify();` (a sync on becoming signed in, unless the
  library was read less than 15 minutes ago); else if `!account.ready`: `spotifyWasReady = false`.
- `error(int message)` (4386): `if(alive) toast(message)`.
- `loginSpotify()` (4384): removes `synced_at` from prefs `"spotify_library"`; then `account.login(this)` when
  `account.web()` (a Client ID is configured), else `spotifyClient()` (the Client ID dialog of part 3). Doc:
  "Signing in needs the Client ID of an app the user registered; without one, that is asked for first."
- `askSpotifyRemote()` (4392): returns if `remoteAsked || SpotifyRemote.authorized(this) ||
  !SpotifyWeb.ready(this)`; otherwise `main.postDelayed(() -> { if(alive && foreground && !remoteAsked){
  remoteAsked = true; SpotifyRemote.authorize(this); } }, 1500)`. Doc: "Once a Spotify account is linked, the
  Spotify app asks the user once to let Sonora control it directly."

---------------------------------------------------------------------------------------------------------------

## 5. EASY TO MISS

Timers and periods

- Cover-view controls hide 5000 ms after the last touch-down on the player; only in cover mode, only when pref
  `idle_hide` is on, and by timer only while a song plays. A tap hides/shows them regardless of play state. Fade
  out 400 ms, fade in 200 ms; cover group moves/grows (x1.12) in 500 ms, returns in 250 ms.
- `lyricTick` (declared in part 1, line 71, but it drives this stretch): while `wide != null` it calls
  `followLyrics()` and `rollLyrics()`, then re-posts itself after 33 ms when a karaoke line is filling
  (`lyricWords[lyricAt] != null && nowPlays()`) or untimed lyrics are rolling, else after 250 ms. It stops itself
  when `wide == null`; `startPlayer` and `onStart` restart it; `onStop` removes it.
- Lyric clock: position reports are extrapolated locally for at most 3000 ms; a line becomes current 150 ms
  before its start time; karaoke ignores backward steps smaller than 600 ms.
- Settle window: 900 ms after lyrics are drawn or the lyrics view is opened, the current line is placed with an
  instant `scrollTo` and re-placed on every layout change (instead of a smooth scroll); untimed lyrics do not
  roll during it and their saved place is restored during it.
- Rolling untimed lyrics: mapped linearly so the first line is centred at 6 % of the song and the last at 92 %
  (`0.06 + 0.86`); per tick 12 % of the remaining distance when further than 6 dp; paused for 4000 ms after any
  touch on the lyrics.
- `onResume`: Spotify queue retry after 2500 ms; Spotify remote consent after 1500 ms (only if still alive and in
  front, once per process).
- Toast lengths differ (table 1.12).

Guards against stale answers

- `loadLyrics` result is shown only if `alive && key.equals(lyricKey) && lyricBox != null`; it is cached in
  `lyricHeld` regardless, so a late answer still serves the next visit. `lyricAsked` prevents a second fetch for
  the same key while one runs (e.g. after a rotation the new player shows "Loading lyrics…" and the first fetch's
  answer fills it, because `lyricKey` was reset to `""` by `clearPlayer`/`buildPlayer` and set again by the new
  `loadLyrics`).
- `paintWide` result is dropped if `wide == null` or the song changed (`!track.key().equals(wideKey)`).
- All `main.post` continuations of file work check `alive`.
- Layout listeners in `showLyricLines`/`centreLyric` capture the `ScrollView` they were made for and remove
  themselves when `lyricScroll` is a different object (a rebuilt player).
- The portrait dialog's dismiss listener only clears the player if `nowPlaying == d`. Code that replaces the
  player (`showWide`, `onConfigurationChanged`, `chooseTheme`) therefore nulls `nowPlaying` and calls
  `clearPlayer()` BEFORE `dismiss()`, because the dismissal callback arrives later and must not tear down the
  newly built player.
- Queue row taps re-resolve the song in the live queue (index first, then by key) because "a row outlives the
  queue it was drawn from".
- `drawQueue` returns a signature and skips all work when it is unchanged; `paintWide` blanks `wideQueueDrawn`
  to force a redraw with the new accent (the accent is part of the signature and of the current row's key).
- `onDestroy` increments `request` (the generation counter of part 1) so in-flight page loads are dropped.

Ordering that matters

- `buildPlayer` resets `lyricKey = ""` and `wideKey = ""` so that the first `updateWide` after it loads artwork,
  colours and lyrics again; `startPlayer` then calls `drawWideMode()` BEFORE `updatePlayer()`.
- `clearPlayer` must run while `lyricScroll`/`lyricBox` still exist: it first saves the untimed-lyrics scroll
  fraction (only when `!lyricSynced`, there are lines and the box has a height; otherwise it clears
  `lyricLeftKey`), then nulls `wide`, `head`, `wideShrink`, `lyricBox`, `lyricScroll`, sets `lyricKey = ""`,
  `wideHidden = false`, removes the idle timer, and calls `seenVideo()`.
- `hideWide`: remove view, `clearPlayer()`, `systemBars(!landscape)`, `root.requestApplyInsets()`,
  `updatePlayer()`.
- `onDestroy` order (4.1); `onResume` order (4.1).
- In `loadLyrics` the embedded lyrics of a local file replace a server result unconditionally (the assignment for
  `"local"` is not guarded by `found == null`; in practice a track is either a server track or local).
- In `onActivityResult(993)` both home feeds (`applemusic`, `deezer`) are forgotten even when the login was
  cancelled.
- `afterImport()` runs even when nothing was imported (the user lands on Songs with source "all").

Special cases

- Source `"radio"`: no lyrics lookup at all, "No lyrics found" immediately.
- Sources `jellyfin`/`plex`/`subsonic`: the server's own lyrics first. Source `local`: embedded lyrics first.
  Only then the cache and the native lookup.
- Lyric services: "Each one that is asked learns of the song; with none on, lyrics come only from the file itself,
  the listener's own server, or YouTube for a song of its own." / "A lyric service that is asked learns the song
  is played: what it answered is kept, and it is asked once and not each time the song plays. Only the services
  the listener left on are asked."
- Spotify rows in the queue cannot be played while `!account.ready`: toast `R.string.login`.
- Following the computer (`following()`): the artist line shows "Playing on <computer name>"; the heart reflects
  `followLiked` and toggles through `DesktopLink.like`; transport keys go through `control()`/`seekNow()` to the
  computer.
- YouTube video panel: only for `source == "youtube"`, only when `show_video` is on, and reported as "seen" only
  when no full screen player covers it and the app is in front. The page view is owned by the service and is
  re-parented, never recreated; it must be detached (`releaseVideo`) before the layout is rebuilt or the activity
  is destroyed.
- Tag editing on a MediaStore file from Android 11: file kind checked first; unwritable kinds are saved in the
  app only (`tags_saved_app`) without asking the system; writable kinds go through the system write-consent
  screen; if consent is refused nothing is saved at all.
- `LocalMusic.retag` failing with message `"copy"`: the original may be damaged; a dialog names the folder
  holding the complete new file, and the library is NOT updated.
- Delete on Android 10: the first `delete` throws `RecoverableSecurityException`, consent is asked, then the
  delete is tried again in `onActivityResult`; on Android 11+ the system deletes the file itself.
- M3U import: 4 MiB size limit; name from the file name without extension; fallback name "Playlist".
- Folder import: at most 5000 files, 9 folder levels (depth 0-8); unreadable folders skipped silently.
- The close buttons of the queue drawer and of the portrait player carry the accessibility label
  `R.string.close_video` ("Close video"); the video panel's close button carries `R.string.stop`.
- Queue row content description joins title and artist with a full-width comma `"，"`.
- `wideHeart`'s content description is not switched to `R.string.unfavorite` when liked (the mini player's heart
  is).
- The heart is hidden and the title row's left padding dropped when nothing plays.
- `wide.setSoundEffectsEnabled(false)`: taps on the player make no click sound.
- History rows are drawn at alpha 0.55 and declare no overlapping rendering.
- `clock(ms)` never shows hours: 75 minutes is `75:00`; negative values clamp to `0:00`; `Locale.ROOT`.
- `Glyph` reports the accessibility class `android.widget.Button`.
- Request code 13 is used twice in different namespaces: activity result `IMPORT_FOLDER` and permission
  `MICROPHONE`.
- In `showLyricLines`, `lyricSettle` is set before the rows are created, and `lyricLeftKey` is cleared at the end
  whether or not it was used (the saved place is offered once).
- Doc comment at lines 3711-3712: two comments stand before `NIGHT_MUTED`; the first ("Lines not being sung;
  sideways they fade further back, as on the desktop") describes `lyricDim()` on the next line.

Not determinable from this file (stated rather than guessed; the first point has since been settled)

- (Settled against part 1, `createSearchBox` line 253.) `search.setText(link)` followed by `open("search")`
  starts NO search. The box's only text watcher acts when the box becomes EMPTY on the search page with results
  shown (it clears them); a non-empty text returns at once. `search()` runs only from the IME Search action and
  the Search pill. So a Spotify track link opened from outside puts the link in the box, sets the filter to
  "all" and opens the search page (unfocused, no keyboard: `open`, not `openSearch`); the listener presses
  Search, and `search()` then takes its Spotify-link shortcut (main-1 §1.6). Results of an earlier search, if
  any, stay on the page under the new text until then.
- The exact JSON a native `"lyrics"` call returns beyond the fields read here (`lines[].text/start/romanized/
  words[].text/start/end`, `synced`, `credit.name/url`, and `unsure` read by `LyricCache`).
- Why `directory` (the `spotify` no-backup folder path) is computed in `loadLyrics`: it is unused.

---------------------------------------------------------------------------------------------------------------

## 6. INDEX

Every member starting on lines 3560-4451, in file order.

| member | line | what it does |
|---|---|---|
| `navItem(LinearLayout,String,int,String,Runnable)` | 3560 | Adds one sidebar row, marks it when it is the open page, opens the page (or search) on tap. |
| `showQueue()` | 3566 | Opens the portrait queue drawer sliding in from the right. |
| `sheetQueue`, `sheetQueueScroll`, `sheetQueueDrawn` | 3589 | The drawer's row box, scroll view and drawn signature. |
| `openNowPlaying()` | 3591 | Opens the full screen player: a dialog in portrait, `showWide()` in landscape; nothing with no song. |
| `lyricHeld` | 3604 | LRU (8) of lyric results by track key. |
| `lyricAsked` | 3606 | Keys of lyric fetches in flight. |
| `lyricSettle` | 3608 | Time until which lyric lines are placed without animation. |
| `lyricLeftKey`, `lyricLeft` | 3610 | Saved scroll place of untimed lyrics (song key, fraction of height). |
| `loadLyrics(Track)` | 3611 | Loads a song's lyrics (memory, server, file, disk cache, native lookup) and shows them. |
| `lyricMessage(int)` | 3649 | Replaces the lyrics with one centred message. |
| `showLyricLines(JSONObject)` | 3653 | Builds the lyric rows, romanisation, karaoke data, tap-to-seek, credit link; restores scroll. |
| `centreLyric(TextView)` | 3699 | Scrolls a line to the middle (instant during the settle window, smooth otherwise). |
| `NIGHT_MUTED` | 3713 | `0xB3FFFFFF`, muted colour on the full screen player. |
| `lyricDim()` | 3714 | Colour of lines not being sung: `0x55FFFFFF` in the player, else `MUTED`. |
| `followLyrics()` | 3716 | Finds the line being sung, recolours, centres it and runs the karaoke fill. |
| `lyricTouched` | 3731 | When the lyrics were last touched. |
| `ROLL_HOLD` | 3732 | 4000 ms hold after a touch before untimed lyrics roll again. |
| `rollLyrics()` | 3736 | Scrolls untimed lyrics in step with the song; returns whether rolling applies. |
| `karaokeOn()` | 3751 | Pref `view/karaoke_lyrics` (default true). |
| `LYRIC_SERVICES`, `LYRIC_SERVICE_NAMES` | 3753 | Ids and display names of the five lyric services. |
| `lyricServices()` | 3757 | The enabled service ids (pref `lyric_services`, default all). |
| `lyricServiceSummary()` | 3761 | Enabled service names joined by ", " or "Off", for the Settings row. |
| `chooseLyricServices()` | 3766 | Multi-choice dialog to pick lyric services; saves and resets lyric caches in memory. |
| `lyricWords` | 3775 | Per-line word timing triples. |
| `lyricFilled`, `lyricSwept` | 3777 | Lit character count of the current line; time it was lit for. |
| `sungSpan`, `romanSpan` | 3778 | Colour spans on the line being sung. |
| `wordTimes(JSONObject)` (static) | 3781 | Converts a line's `words` to timing triples, or null if they do not match the text. |
| `sweep(int,long)` | 3792 | Lights the current line up to the sung character. |
| `unsweep(TextView)` | 3815 | Removes the karaoke spans from a line. |
| `wide` | 3822 | Root of the full screen player (null when closed). |
| `wideBackdrop`, `wideCover` | 3823 | Blurred background image; big cover. |
| `wideTitle`, `wideArtist`, `wideFrom`, `wideTo` | 3824 | Title, artist, elapsed and total time labels. |
| `wideSeek` | 3825 | Seek bar (0-1000). |
| `wideHeart`, `wideToggle`, `wideShuffle`, `wideRepeat`, `wideShrink` | 3826 | Favourite, play/pause, shuffle, repeat, leave-full-screen buttons. |
| `wideControls`, `wideSwitch`, `wideQueue` | 3827 | Controls block, view switch, queue row box. |
| `wideDevice` | 3829 | Playback-device button (only with a paired computer). |
| `wideRight` | 3830 | Lyrics/queue area. |
| `wideQueueScroll` | 3831 | Scroll view of the player's queue. |
| `wideWave` | 3832 | The wave view. |
| `wideGroup`, `head` | 3833 | Cover+title group; portrait small heading. |
| `headCover` | 3834 | Small cover in the heading. |
| `headTitle`, `headArtist` | 3835 | Heading texts. |
| `wideModes` | 3836 | The three view-switch buttons. |
| `wideKey`, `wideQueueDrawn` | 3837 | Song key the player was loaded for; queue signature. |
| `accent` | 3839 | Accent colour derived from the cover. |
| `WIDE_MODES` | 3840 | `{"cover","lyrics","queue"}`. |
| `wideIdle` | 3841 | Runnable that hides the cover view's controls. |
| `IDLE_GROW` | 3842 | 1.12, cover scale while controls are hidden. |
| `wideHidden` | 3844 | Whether the controls are hidden. |
| `awaitIdle()` | 3846 | (Re)starts the 5 s hide timer when applicable. |
| `onConfigurationChanged(Configuration)` | 3847 | On an orientation change rebuilds the window and reopens the full screen player. |
| `wideMode()` | 3858 | Pref `view/wide_mode`, default and fallback `"queue"`. |
| `showWide()` | 3859 | Builds the landscape player over the activity and hides the system bars. |
| `hideWide()` | 3864 | Removes the landscape player and refreshes bars, insets and the mini player. |
| `clearPlayer()` | 3865 | Saves untimed-lyric scroll place and drops the player's references. |
| `marquee(TextView)` | 3873 | Makes a text scroll endlessly when too long. |
| `startPlayer()` | 3877 | Applies the view mode, updates, starts the lyric tick, reports video visibility. |
| `buildPlayer(boolean upright)` | 3880 | Builds the whole full screen player view tree for portrait or landscape. |
| `toggleFavoriteNow()` | 3973 | Toggles the favourite of the current song (on the computer when following). |
| `systemBars(boolean)` | 3978 | Shows or hides the system bars and sets the cutout mode (API 30+). |
| `drawWideMode()` | 3986 | Shows cover, lyrics or queue and marks the switch. |
| `setWideIdle(boolean)` | 3997 | `setWideIdle(idle,false)`. |
| `setWideIdle(boolean,boolean)` | 3999 | Fades the controls out/in and moves/grows the cover group. |
| `updateWide()` | 4019 | Refreshes every part of the full screen player from the playback state. |
| `paintWide(Track)` | 4038 | Computes blurred backdrop and accent from the cover on `io`, applies them. |
| `drawWideQueue()` | 4049 | Draws the queue into the player. |
| `drawQueue(LinearLayout,ScrollView,String,int)` | 4053 | Draws history / now playing / up next into a box with row reuse and resting scroll. |
| `queueLabel(LinearLayout,int)` | 4093 | A section label of the queue. |
| `queueRow(LinearLayout,Track,int,boolean,int)` | 4094 | One queue song row; tap plays that queue position. |
| `importMusic()` | 4114 | Opens the system file picker for audio files. |
| `importFolder()` | 4119 | Opens the system folder picker. |
| `keepAccess(Uri,int)` | 4124 | Takes persistable read (and write) permission for a picked URI. |
| `AUDIO_ENDINGS` | 4129 | Audio file extensions for the folder import. |
| `gatherFolder(Uri,String,int,List<Uri>)` | 4131 | Recursively collects audio documents under a tree (max 5000, depth 8). |
| `deleting`, `retagging`, `retagChanges`, `exporting` | 4145 | Pending subjects of system consent screens / export target. |
| `localList(JSONObject)` | 4147 | A local playlist's songs that are still in the library. |
| `exportM3u(JSONObject)` | 4152 | Asks where to save a local playlist as `.m3u8`. |
| `importM3u()` | 4157 | Asks for a playlist file to import. |
| `duplicates()` | 4162 | Opens a detail page of duplicate local songs, or toasts that there are none. |
| `editTags(Track)` | 4168 | Dialog to edit title/artist/album and the consent/write path. |
| `writeTags(Track,Map)` | 4196 | Writes tags into the file on `io`, handles the "copy" failure. |
| `applyTags(Track,Map,boolean)` | 4210 | Updates the library and the page after a tag edit, toasts the outcome. |
| `deleteFile(Track)` | 4217 | Deletes a local song's file (system consent where needed). |
| `deleted(Track)` | 4231 | Removes the song from the library after its file is gone. |
| `onActivityResult(int,int,Intent)` | 4234 | Dispatches all activity results (table 4.6). |
| `scan()` | 4312 | Scans the device's MediaStore for music after the permission check. |
| `afterImport()` | 4320 | Resets the source filter and opens the Songs page. |
| `requestNotificationPermission()` | 4321 | Asks for `POST_NOTIFICATIONS` on API 33+ (code 12). |
| `onRequestPermissionsResult(int,String[],int[])` | 4322 | Handles the storage (11) and microphone (13) answers. |
| `MICROPHONE` | 4338 | Permission request code 13. |
| `waveFailedShown` | 4339 | Whether the wave failure toast was shown. |
| `waveLive()` | 4342 | Whether the live wave is on and permitted. |
| `applyWaveLive()` | 4343 | Pushes that to the wave view. |
| `waveFailed()` | 4344 | One-time toast when the visualizer cannot start. |
| `showVideo()` | 4346 | Shows or hides the YouTube page in the video panel. |
| `videoShown()` | 4369 | Pref `view/show_video` (default true). |
| `seenVideo()` | 4371 | Tells the service whether the app is away and whether the picture is visible. |
| `releaseVideo()` | 4378 | Detaches the YouTube page from the panel. |
| `loginSpotify()` | 4384 | Starts the Spotify sign-in, or the Client ID dialog first. |
| `changed()` | 4385 | `SpotifyAccount.Listener`: redraw actions, sync on becoming ready. |
| `error(int)` | 4386 | `SpotifyAccount.Listener`: toast the message. |
| `onNewIntent(Intent)` | 4387 | Stores and handles a new intent. |
| `handleIntent(Intent)` | 4388 | Voice play-from-search, theme links, Spotify track links. |
| `onResume()` | 4389 | Foreground bookkeeping, retries, desktop link, Spotify retry, video state. |
| `remoteAsked` (static) | 4390 | Spotify remote consent asked once per process. |
| `askSpotifyRemote()` | 4392 | Requests Spotify app-remote consent 1.5 s after resume when applicable. |
| `onStart()` | 4398 | Marks the UI watched, refreshes, restarts the lyric tick. |
| `onStop()` | 4399 | Marks the UI unwatched, stops the lyric tick. |
| `onTrimMemory(int)` | 4400 | Drops cached covers when the UI is hidden. |
| `onPause()` | 4401 | Background bookkeeping, leaves the desktop link. |
| `onBackPressed()` | 4403 | Closes the landscape player, goes back/home, or leaves. |
| `onDestroy()` | 4404 | Tears everything down (order in 4.1). |
| `toast(int)` | 4405 | `Toast.makeText(this, message, LENGTH_LONG).show()`. |
| `dp(float)` | 4406 | `round(value * displayMetrics.density)` px. |
| `text(String,int,int)` | 4407 | A `TextView`: text, size in sp, colour, typeface `inter`, gravity CENTER_VERTICAL, `includeFontPadding=false`. |
| `vertical()` | 4408 | A vertical `LinearLayout`. |
| `horizontal()` | 4409 | A horizontal `LinearLayout`. |
| `rule(int)` | 4410 | A divider `View` of the colour, `-1 x max(1px, dp(0.7))`. |
| `round(int,int)` | 4411 | A `GradientDrawable` filled with the colour, corner radius in dp. |
| `selectable()` | 4412 | The theme's `android.R.attr.selectableItemBackground` drawable (ripple). |
| `pill(int,boolean,Runnable)` | 4414 | A button label: 13 sp `interBold`, centred, 16 dp side padding, radius 999 dp; primary = `PRIMARY` fill with `ON_PRIMARY` text; else `CARD` fill, 1 dp `BORDER` stroke, `TEXT` text; clickable, focusable, runs the action. |
| `button(LinearLayout,int,Runnable,boolean)` | 4419 | A `pill` at 12 sp added to the parent as `-2 x 40 dp` with 8 dp top margin; returns it. |
| `icon(String,int,Runnable)` | 4420 | A `Glyph` of that kind with content description `getString(label)`, clickable, focusable, ripple background, runs the action, default size 44 x 44 dp. |
| `clock(long)` (static) | 4421 | `m:ss` from milliseconds (`Locale.ROOT`, minutes unbounded, negatives as 0). |
| `glyphResource(String)` (static) | 4422 | Kind -> drawable (table below). |
| `Square` (static class) | 4424 | A `FrameLayout` measured as tall as it is wide (`super.onMeasure(w, w)`), for cover cards. |
| `Glyph` (inner class) | 4426 | The icon-button view (details below). |
| `Glyph` fields | 4427 | See 2.4. |
| `Glyph(String kind)` | 4428 | Constructor: context = the activity, stores the kind. |
| `Glyph.getAccessibilityClassName()` | 4429 | Returns `"android.widget.Button"`. |
| `Glyph.onAttachedToWindow()` | 4430 | Sets `night` = true when any ancestor is the current `wide`. |
| `Glyph.onDraw(Canvas)` | 4431 | Draws the avatar or the tinted icon, the filled circle, the active dot. |

### `glyphResource(String key)` mapping (line 4422)

| key | drawable | key | drawable |
|---|---|---|---|
| `monitor` | `R.drawable.up_monitor` | `home` | `R.drawable.up_home` |
| `play` | `R.drawable.up_play` | `history` | `R.drawable.up_history` |
| `pause` | `R.drawable.up_pause` | `music` | `R.drawable.up_music` |
| `previous` | `R.drawable.up_previous` | `album` | `R.drawable.up_album` |
| `next` | `R.drawable.up_next` | `artist` | `R.drawable.up_artist` |
| `shuffle` | `R.drawable.up_shuffle` | `sidebar` | `R.drawable.up_sidebar` |
| `repeat` | `R.drawable.up_repeat` | `back` | `R.drawable.up_back` |
| `repeat_one` | `R.drawable.up_repeat_one` | `forward` | `R.drawable.up_forward` |
| `search` | `R.drawable.up_search` | `more` | `R.drawable.up_more` |
| `close` | `R.drawable.up_close` | `lyrics` | `R.drawable.up_lyrics` |
| `menu` | `R.drawable.up_menu` | `external` | `R.drawable.up_external` |
| `queue` | `R.drawable.up_queue` | `maximize` | `R.drawable.up_maximize` |
| `user` | `R.drawable.up_user` | `minimize` | `R.drawable.up_minimize` |
| `heart` | `R.drawable.up_heart` | `download` | `R.drawable.up_download` |
| `heart_filled` | `R.drawable.up_heart_filled` | any other key | `R.drawable.up_settings` |

### `Glyph.onDraw` (line 4431) - "Consistent scalable vector controls, with touch targets and announced button names"

1. If `picture != null` (the listener's avatar, set by part 1/2 on the header's account button): a circle of
   radius 14 dp centred in the view, filled with the bitmap through a `BitmapShader` scaled so the bitmap's
   shorter side equals the diameter and centred (centre-crop); nothing else is drawn. (Comment: "The listener's
   own picture, as a circle a little larger than the icon it stands for".) When the picture is removed the shader
   is cleared.
2. Otherwise: drawable key = `"repeat_one"` when `single && kind.equals("repeat")`, else `kind`; the drawable is
   (re)loaded and `mutate()`d only when the key changed.
3. Icon size 20 dp (22 dp when `filled`), centred.
4. Colour:
   - `filled`: a circle of colour `PRIMARY`, radius `min(width,height)/2`, centred; icon tinted `ON_PRIMARY`.
     (Used by the mini player's play button, part 1/2.)
   - else `tint != 0`: icon tinted `tint`.
   - else: "strong" colour when `active` or the kind is `play`, `pause`, `sidebar`, `back` or `heart_filled`;
     strong = white inside the full screen player (`night`), `TEXT` elsewhere; weak = `NIGHT_MUTED` / `MUTED`.
5. If `active && !filled` and the kind is `shuffle` or `repeat`: a dot of radius 2 dp, centred horizontally,
   4 dp below the icon's bottom edge, coloured `tint` if set, else white (`night`) / `TEXT`.
