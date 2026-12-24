# What main added after the specs were written (0.15.0)

The five specs `main-1.md` ... `main-5.md` and every line number in them describe `MainActivity.java` as it was
at 4451 lines; that file is `/home/user/kt-spec/MainActivity.java`. Main then gained three things. The old
activity as it is NOW, with them, is `/home/user/kt-spec/MainActivity-0.15.java` (4583 lines); the exact change
is `/home/user/kt-spec/main-0.15.diff` (264 lines: read all of it if your package is named below); the new view
class is `/home/user/kt-spec/LyricRow.java`. Where a spec and the 0.15 file differ, the 0.15 file is right.

Rebuilding these three is part of the packages named. Section 9 of the architecture ("not carried over") does
not list any of them.

## A. The playback device button always shows  (shell-panels: done; now-playing; desktop-link)

Before: `barDevice` (mini player, landscape bar) and `wideDevice` (full screen player) existed only while a
computer was paired, and `deviceMenu` opened the pairing dialog when none was.

Now:
- `barDevice` and `wideDevice` are always there (`showDeviceKeys()` only ever sets VISIBLE). The two bars in
  `ui/app/` already do this. **now-playing** draws `wideDevice` always (white tint, `round(0x40000000, 12)` with a
  1dp `0x30FFFFFF` stroke, as before).
- `deviceMenu(anchor)` with NO computer paired (**desktop-link**, `ui/desktop/DeviceMenu.kt`) is a menu 272dp
  wide with: the heading `R.string.playback_device` (12sp, MUTED, padding 10/6/10/4dp); a device row
  `R.drawable.up_smartphone`, title `R.string.desktop_take`, sub line `R.string.device_idle` when the phone has
  no song, else `title` and, when the artist is not empty, `" · " + artist`; ticked while the phone sounds
  (`current != null && (playing || loading)`); a tap only closes the menu. Then a menu rule. Then, only when
  the phone has a song and `Casting.can(song)`: a menu row `R.drawable.up_external`, MUTED,
  `R.string.cast_to` -> close, `cast(song)`. Then always a menu row `R.drawable.up_monitor`, MUTED, text
  `getString(R.string.desktop_link) + " · " + getString(R.string.desktop_pair)` -> close, `pairDesktop()`.
  With a computer paired the menu is exactly as main-3 describes it.

## B. New releases of the artists followed on YouTube Music  (library-collections)

On the Artists page (`artistsPage`, main-2 §1.1), after the "loading / empty" test and before the grid:
`if (follows && subscribed != null) newReleases()`. Everything else is in the diff (`newReleases`,
`fillReleases`, `readReleases`, the constants `RELEASE_MONTHS = 6`, `RELEASES_SHOWN = 20`,
`RELEASES_KEPT = 12 h`). In short, and the diff is the final word:
- Only followed artists whose id starts with `UC` count. The set is named by
  `Integer.toHexString(String.join(",", sortedIds).hashCode())`.
- Storage, preferences file `youtube_releases`: `artists` (that name), `releases` (a JSON array as text),
  `read_at` (long, ms). The format stays byte for byte. A reading is stale when the name differs or
  `now - read_at > 12 h`; a reading that left some artists unread is stored with `read_at` moved back so that it
  goes stale after 30 minutes; one that read nobody is not stored. After a reading that left artists unread no
  new reading starts for 10 minutes (elapsed realtime).
- Reading: `YouTubeAccount.releases(JSONArray ids, String since)` (already in the Kotlin engine), eight artists a
  call, `since` = today minus six months as `%04d-%02d-%02d` with `Locale.ROOT`. From an answer: `failed` (ids
  not read), `releases` (objects with `id`, `title`, `artist`, `artistId`, `artwork`, `day`, and whatever a
  playlist card needs). A release without `day` is left out; a release id is taken once. After the last batch,
  releases read EARLIER of artists that could not be read now are kept. Sorted by `day`, newest first.
  With nothing shown yet the row fills after each batch; otherwise what is shown stays until the reading ends.
  If the followed set changed while it read, the result is dropped and the new set is read. Log lines:
  `Log.w("Sonora", "youtube releases " + why(e))` and
  `Log.i("Sonora", "new releases: N from M artists, K unread")`.
- The row: nothing at all when there is no release and no reading runs. Otherwise the section title
  `R.string.new_releases` (no "more" link); `R.string.loading` as a page note while a reading runs and nothing is
  shown; else a card strip of at most 20 cards 140dp wide: picture = placeholder `queue`, then the release's
  `artwork` when it has one; title = `title`; sub line = `artist`, and `" · " + day` when `day` is not empty; not
  round; a tap opens the release as a playlist card (`loadPlaylist(release)`).
- It needs a repository of its own in `data/collections/` (rule R1): the reading outlives the page
  (`scopes.app`), its state is a flow, and the page only shows it.

## C. Instrumental breaks in timed lyrics  (lyrics)

- Every lyric line is now a `LyricRow` (see `LyricRow.java`: read all 127 lines; every number in it is the
  spec): `new LyricRow(context, dp(9), still)` where `still` is true when the system's
  `Settings.Global.ANIMATOR_DURATION_SCALE` is 0; text size, colour and bold as before, plus
  `Gravity.CENTER_VERTICAL` and `includeFontPadding = false`.
- `lyricBreakFrom[i]`: for a synced lyric, when `start(i) - sungTo >= LyricRow.BREAK` (5000 ms) the break before
  line i starts at `sungTo`, else -1; `sungTo` is `sungEnd` of the line before (0 before the first line).
  `sungEnd(line, start)`: the last word whose text is not blank gives `max(start, word.start, word.end)`; else
  the line's own `end` when it is after `start`; else `start` when the line's text is blank, and "never"
  (`Long.MAX_VALUE`) when it is not.
- A line is lit `LIT_EARLY` = 150 ms before its start (the number was there before; it now has a name).
- `breakDots(line + 1, at)` runs on every lyric tick after the sweep: the break before line `next` plays while
  `breakFrom[next] >= 0 && at >= breakFrom[next] && at + 150 < starts[next]`; the row gets
  `breakAt(at - breakFrom, starts - 150 - breakFrom, dim colour, white in the full screen player else TEXT)`; the
  row whose break stopped playing gets `breakAt(-1, 0, 0, 0)`; when a break starts and "follow the lyrics" is on
  in the full screen player, that row is centred.
- The lyric tick's delay: 16 ms while a break plays and the song plays; else 33 ms while a line fills or the
  lyrics roll; else 250 ms; and when the delay is above 16 ms, the song plays and the NEXT line has a break that
  starts within the delay, the delay is shortened to `max(16, until)` so that the dots spring in from the first
  frame.
- `loadLyrics` and `lyricMessage` also clear the breaks (`lyricBreakFrom = empty`, `lyricBreak = -1`).
- In Compose there is no `LyricRow` view to reuse: draw the room and the three dots yourself with the same
  numbers and curves (`OvershootInterpolator(1.8f)` is `t -> (t-1)^2 * ((1.8+1)*(t-1) + 1.8) + 1`).
