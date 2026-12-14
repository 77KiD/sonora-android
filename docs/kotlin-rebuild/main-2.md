# Sonora MainActivity.java, lines 891-1788: behaviour spec for the Kotlin/Compose rebuild

Source: `/home/user/sonora-kt/app/src/main/java/org/sonora/personal/MainActivity.java`.
Covered: every member that starts on lines 891 to 1788 (first member `artistMenu`, line 892; last member `avatarActions`, line 1769, which ends on line 1788). `avatarPicked` (line 1790) and `accountMenu` (line 1819) start after the stretch and belong to the next reader; they are mentioned only where a member of this stretch hands over to them.

## 0. Conventions used by the code in this stretch (defined elsewhere, needed to read this spec)

- `io`: `Executors.newFixedThreadPool(3)`; every network or slow call in this stretch runs on it. `main`: a `Handler` on the main looper; every answer is posted back with `main.post`.
- `alive`: `false` once `onDestroy` ran. Almost every posted answer starts with `if(!alive)return;`.
- `request`: an `int` generation counter. `open()`, `openDetail()` and `goBack()` increment it; loaders capture `int token=request` and drop their answer when `token!=request`.
- `page`: the name of the page shown (`home`, `search`, `history`, `songs`, `favorites`, `albums`, `artists`, `playlists`, `settings`, `radio`, `downloads`, `genre`, `accounts`, `scrobbling`, `detail`; `explore` is an alias drawn as `search`, `subscriptions` an alias drawn as `artists`). `returnPage`: the page a detail page goes back to. `source`: the service filter (`all`, `spotify`, `youtube`, `local`, or one of `MediaServer.KINDS` = `applemusic`, `tidal`, `deezer`, `jellyfin`, `plex`, `subsonic`).
- `rows`: the vertical `LinearLayout` inside the page's `ScrollView` (`scroll`); padding 16dp left, 4dp top, 16dp right, 24dp bottom. `showRows()` empties it and draws the current page again from scratch. `visible`: the list of songs currently drawn by the song table on the page, in order (the table fills it; `showRows()` clears it first).
- `results`: the songs of the search page or of the detail page. `shownList`: the playlist JSON the detail page shows, or null. `detailKind`, `detailTitle`, `detailMeta`, `detailCover`, `detailArtwork`, `detailAlbums`: the header and album strip of the detail page.
- `searchNotice` / `notice(text)` / `drawActions()`: the status line under the title bar (12sp, muted, on the card colour, hidden when the text is empty). `drawActions()` is `notice(searchNotice)`.
- `text(value, sp, colour)`: a `TextView` in the Inter font (`R.font.inter_regular`; bold is `R.font.inter_semibold`), no font padding, vertically centred.
- `pill(labelString, primary, action)`: a rounded (radius 999) text button, 13sp semibold, 16dp side padding; primary = filled `PRIMARY` with `ON_PRIMARY` text, otherwise `CARD` fill with a 1dp `BORDER` stroke and `TEXT` text. Callers set its height (38dp everywhere in this stretch).
- `icon(kind, labelString, action)`: a `Glyph` view, 44x44dp by default, drawing a vector by kind (`monitor`=`R.drawable.up_monitor`, `heart`=`up_heart`, `heart_filled`=`up_heart_filled`, `shuffle`=`up_shuffle`, `previous`=`up_previous`, `play`=`up_play`, `pause`=`up_pause`, `next`=`up_next`, `repeat`=`up_repeat`, `repeat_one`=`up_repeat_one`); the label string is its content description. `Glyph.active` tints it `TEXT` instead of `MUTED` (and draws a 2dp dot under shuffle/repeat); `Glyph.filled` draws a `PRIMARY` circle behind an `ON_PRIMARY` icon; `Glyph.single` turns `repeat` into `repeat_one`; `Glyph.picture` (a Bitmap) replaces the icon with a circular picture of radius 14dp.
- `dialog()`: an `AlertDialog.Builder` in the DeviceDefault (light or dark) alert theme whose buttons are re-laid out to share the width evenly (negative on the left, positive on the right).
- `toast(stringId)`: `Toast.LENGTH_LONG`. Where the code builds the toast itself it is `LENGTH_SHORT`; this spec says "short toast" then.
- `field(hintString, inputType)`: a single-line `EditText`, 15sp.
- `choose(titleString, labels, actions)`: a `dialog()` with a list of items and a `R.string.cancel` negative button.
- `signedIn(id)`: `spotify` -> `account.ready`; `youtube` -> `youtube.ready`; a `MediaServer` kind -> `MediaServer.ready(this,id)`; anything else (`all`, `local`, `radio`) -> true.
- `filtered(tracks)`: the tracks whose source matches `source` (or `source=="all"`) and is signed in.
- Palette names (`TEXT`, `MUTED`, `MUTED_BG`, `CARD`, `BG`, `BORDER`, `PRIMARY`, `ON_PRIMARY`, `PROGRESS`, `ROW_ACTIVE`) are theme colours set elsewhere.
- `landscape`: true while the window is laid out sideways. Sideways there is a sidebar of `SIDE_WIDTH`=190dp and a queue panel of `QUEUE_WIDTH`=250dp, each of which can be folded away (`sideOpen()`, `queueOpen()`).
- A `Track` has `id`, `title`, `artist`, `album`, `source`, `artwork`, `duration` (ms), `added`, and `key()` = `source + ":" + id`.

---

## 1. SCREENS, PANELS, DIALOGS AND MENUS

### 1.1 Followed-artist long-press menu (`artistMenu`, line 892)

- What/where: a `PopupMenu` (DeviceDefault theme via `themed()`) anchored to an artist card on the Artists page. It is shown on long-press only for an artist who is BOTH followed on a service (YouTube Music or Deezer) AND has songs in the library; a plain tap on such a card opens the artist's own service page, so this menu is the only way to the library songs. (An artist that is only in the library gets the ordinary `pinMenu` instead; an artist that is only followed has no long-press.)
- Items, in order:
  1. `R.string.unpin` ("Unpin") if `pinned(pin.kind, pin.key)` else `R.string.pin` ("Pin") -> `togglePin(pin)` (adds/removes the pin in prefs `view`/`pins`, shows the pinned/unpinned short toast, redraws the sidebar).
  2. `R.string.artist_library_songs` ("Songs in your library") -> runs `songs`, which is `openDetail(R.string.artist_label, name, "", tracks.get(0), "", tracks)`.
- The pin is `{kind:"artist", key:<artist name>, title:<artist name>}`.

### 1.2 Playlists page (`playlistsPage`, line 898; page name `playlists`)

- Reached by `open("playlists")`: the sidebar/drawer item `R.string.playlists` (glyph `queue`), the arrow on the home page's "Your playlists" section, after an M3U import, or restoring the last page.
- Top to bottom, all inside the scrolling page:
  1. Page title `R.string.playlists` (26sp semibold, padding 2dp left, 14dp top, 6dp bottom).
  2. The list is `playlistObjects()`: every entry of the `playlists` JSON array whose `source` equals the current `source` filter, or all of them when the filter is `all`.
  3. Empty state (no playlist passes the filter): one muted 13sp text (padding 2/20/2/12dp) and under it a primary pill `R.string.accounts` ("Accounts and sync"), wrap width, 38dp high, which calls `accounts()` (= `open("accounts")`). The text is:
     - when `youtube.ready`: the string stored in SharedPreferences `youtube_library`, key `sync_status`, default `getString(R.string.youtube_empty_playlists)`;
     - otherwise `R.string.playlists_empty`.
     The Favorites card is NOT shown in the empty state.
  4. Otherwise a grid of cover cards: the Favorites card first, then one card per playlist, `columns(2,150)` columns (2 upright; sideways as many 150dp cards as fit, at least 2), each row wrap height, built all at once (not lazily).
- Favorites card (`favoritesCard`): square placeholder with `R.drawable.up_heart_filled` (28dp, muted, on `MUTED_BG` rounded 8dp); title `R.string.favorites`; second line `R.string.song_count` formatted with `filtered(library.favorites("all")).size()`; tap -> `open("favorites")`. No long-press.
- Playlist card (`playlistCard(p,width)`; the `width` argument is not used): square placeholder `R.drawable.up_queue`, replaced by the picture at `p.artwork` when that is not empty (`Artwork.url(this,art,address,io)`); title `p.title`; second line `owner + " · " + source label` (only the source label when `owner` is empty; source label from `sourceLabel(p.source)`); tap -> `loadPlaylist(p)`; long-press -> `pinMenu(v,pin)` with pin `{kind:"playlist", key: p.source + ":" + p.id, title: p.title, playlist: p}` (that menu, defined elsewhere, offers pin/unpin, and rename/delete/export where allowed; rename and delete go through `askName` and `playlistJob` of this stretch).
- The same `playlistCard` is used on the home page strip (width 140dp there).

### 1.3 Cover card, grids, strips, placeholders, empty box, page note (building blocks, lines 960-1023, 1086)

- `card(art, title, sub, round, action)`: vertical box, 10dp bottom padding. A square frame (height = width) with background `MUTED_BG`, corner radius 8dp, or radius 999 (a circle) when `round` (artists); clipped to its outline; the `art` image fills it and loses its own background. Under it the title: 13sp, `TEXT`, semibold, one line, ellipsis at the end, 7dp top padding. Under that `sub`: 11sp, `MUTED`, one line, ellipsis, 2dp top padding. Both lines are centred when `round`. The whole box is clickable and focusable with the theme's selectable ripple, content description = title, tap runs `action`.
- `strip()`: a `HorizontalScrollView` without scrollbar holding a horizontal row; it is added to `rows` and the inner row is returned. Cards are added with `cardParams(width)` = fixed width, wrap height, 12dp right margin.
- `grid(cards, columns, height)` (eager): rows of `columns` cells; each row has 4dp top and bottom padding; each cell has weight 1 (equal widths), height `height` px or wrap when 0, and a 12dp left margin for every cell but the first; missing cells of the last row are filled with blank views.
- `grid(count, make, columns)` (lazy): same row layout, but the rows are built through `lazily("grid"+columns, count, columns, columns*6, ...)` (see 5.1): 12 rows at first, then one more row per scroll event while the end of the content is less than two screen heights below the visible bottom.
- `columns(upright, cardWidth)`: upright returns `upright`. Sideways returns `max(upright, floor((screenWidthDp - (sidebar open ? 190 : 0) - (queue open ? 250 : 0) - 32) / cardWidth))`.
- `pageWidth()`: the page column's width in pixels sideways = display width px - (sidebar open ? 190dp : 0) - (queue open ? 250dp : 0). Its only caller is the YouTube video panel (`showVideo`, outside this stretch).
- `placeholder(glyph)`: an `ImageView`, scale type CENTER_INSIDE, background `MUTED_BG` rounded 8dp, clipped, showing a 28dp muted icon: `"heart"` -> `R.drawable.up_heart_filled`, `"queue"` -> `R.drawable.up_queue`, `"user"` -> `R.drawable.up_user`, `"home"` -> `R.drawable.up_home`, anything else (callers pass `"music"`, `"artist"`, `"download"`) -> `R.drawable.up_music`.
- `tinted(resource, colour, sizeDp)`: the drawable, mutated, tinted, wrapped so that its intrinsic size is `sizeDp` x `sizeDp`.
- `empty(messageId)`: a centred box (padding 22/40/22/35dp) with a 44dp muted `R.drawable.up_music` and under it the message, 14sp muted, centred, 18dp top and bottom padding. Used for empty library/history/favorites/albums/artists pages.
- `pageNote(messageId)`: a 13sp muted text, line spacing x1.2, padding 2/18/2/18dp, added to `rows`. Used for "Loading…", network error and "no results" notes on the artists, search (tiles) and genre pages.

### 1.4 Detail page plumbing (`openDetail`, line 923) and artist/album detail pages opened from this stretch

The detail page itself (header, sort button, song table) is drawn by `drawRows` outside this stretch from the fields `openDetail` sets. This stretch decides what goes in them.

`openDetail(kind, title, metaPrefix, cover, address, tracks)`:
- If the current page is not `detail`: `returnPage = page` and the detail back-stack is cleared.
- Else if `detailReplace` is set: nothing is pushed (the page is being read again in place).
- Else the current detail page is pushed on `detailStack` as `{detailKind, detailTitle, detailMeta, detailCover, detailArtwork, results, shownList, detailAlbums, scroll.getScrollY()}`; the stack holds at most 12 entries, the oldest is dropped first.
- Then: `detailReplace=false; request++; gridOf=""; page="detail"; shownList=null; detailAlbums=new JSONArray();` the six detail fields are set from the arguments, `results` = a copy of `tracks`, `searchNotice=""`, then `drawTabs(); drawActions(); showRows(); scroll.scrollTo(0,0)`.
- Note for callers: `shownList` is nulled here; `loadPlaylist` sets it again right after calling.

Pages opened from this stretch:

a) YouTube Music artist page (`openArtist(id, name, artwork)`, line 1135). From a followed-artist card on the Artists page (source not `deezer`).
   - Immediately: detail page with kind `R.string.artist_label` ("Artist"), title `name`, meta `R.string.youtube`, no cover track, header picture `artwork`, no songs; status line shows `R.string.loading`.
   - On `io`: `youtube.artist(id)` (JSON). Failure is logged as `"youtube artist "+why(e)`.
   - Answer (dropped when `!alive`, `token!=request` or the page is no longer `detail`): null -> `searchNotice = R.string.network_error` shown in the status line, page left empty. Otherwise songs = `YouTubeAccount.tracks(got.tracks)` (a parse failure leaves the list empty), `detailArtwork` replaced by `got.artwork` when not empty, `detailAlbums` = `got.albums` (or empty), `results` = songs, status line cleared, page redrawn. The albums then show as the album strip (1.5) above the songs.

b) Catalogue artist page by id (`openCatalogArtist(kind, id, name)`, line 1104). From a followed-artist card whose `source` is `deezer` (called with kind `"deezer"`).
   - Immediately: detail page, kind "Artist", title `name`, meta `sourceLabel(kind)`, no cover, no picture, no songs; status line `R.string.loading`.
   - On `io`: `Catalog.artist(this, kind, ref)` with `ref.artist=id`, `ref.artistName=name`. Failure logged `"artist page "+why(e)`.
   - Answer (same three guards): null or no songs and no albums -> status line `R.string.catalog_none`; page stays empty. Otherwise title replaced by `got.name` when not empty, `detailArtwork=got.artwork`, `detailAlbums=got.albums`, `results`=copy of `got.songs`, status cleared, redraw.

c) "Go to artist" (`goArtist(track)`, line 1605), from the song menu.
   - `name = firstArtist(track)` (artist text up to the first `", "`), `own = ownArtist(name)` = library songs (`library.all()`) of signed-in sources whose first artist equals `name` ignoring case.
   - If `!Catalog.has(this, track.source)` (true only for `spotify` with the Web API ready, and for `tidal`, `jellyfin`, `subsonic`, `plex`, `deezer`, `applemusic` when signed in): no library songs -> toast `R.string.catalog_none`; else detail page kind "Artist", title `name`, empty meta, cover `own.get(0)`, songs `own`.
   - Otherwise: detail page kind "Artist", title `name`, meta `sourceLabel(track.source)`, cover = the track, no songs, status `R.string.loading`. On `io`: `Catalog.about(this,track)`, and when `ref.artist` is not empty `Catalog.artist(this, track.source, ref)`; failure logged `"artist of "+why(e)`. Answer (guards `alive`, `token==request`, page still `detail`): nothing found (null, or no songs and no albums) -> if there are no library songs either, status `R.string.catalog_none`; else `results=own`, status cleared, redraw. Found -> as in (b).

d) "Go to album" (`goAlbum(track)`, line 1591), from the song menu.
   - If `!Catalog.has(this, track.source)`: `libraryAlbum(track)`.
   - Otherwise status `R.string.loading`; on `io` `Catalog.about(this,track)` (failure logged `"album of "+why(e)`); answer (guard `alive` only, no generation check): status cleared; if no ref or `ref.album` empty -> `libraryAlbum(track)`; else `loadPlaylist(Catalog.card(track.source, ref.album, ref.albumTitle or track.album when empty, firstArtist(track), ref.albumArt))`; if building the card throws -> `libraryAlbum(track)`.
   - `libraryAlbum(track)`: `ownAlbum(track)` = library songs of signed-in sources whose `album.trim() + "\u0000" + firstArtist` equals the track's (empty list when the track has no album). Empty -> toast `R.string.catalog_none`. Else detail page kind `R.string.album_label` ("Album"), title `track.album`, meta `firstArtist(track)`, cover = first song, songs = the list.

e) Library artist (from the Artists page and `artistMenu`): `openDetail(R.string.artist_label, name, "", tracks.get(0), "", tracks)`.

### 1.5 Album strip on an artist's detail page (`albumStrip`, line 1628)

- Drawn by the detail page when `detailAlbums.length()>0`, between the header and the song table.
- A section title `R.string.albums` (19sp semibold, no arrow), then a horizontal strip of cards 140dp wide: placeholder `up_queue`, picture from `p.artwork` when not empty, title `p.title`, second line `p.owner`, tap -> `loadPlaylist(p)` (which opens the album as a new detail page; back returns to the artist because the artist page is pushed on `detailStack`).

### 1.6 Navigation: `open(next)`, `goBack()`, `toTop()` (lines 933-952)

`open(next)` does, in this order:
1. `next=="radio"` -> `radioAsked=false` (the Subsonic station list is asked again).
2. `next=="artists"` or `"subscriptions"` -> `subscribedAsked=false; deezerFollowedAsked=false` (followed artists are asked again).
3. `next=="accounts"` and the current page is not `accounts` -> `accountsReturn` = `returnPage` when coming from a detail page, else the current page.
4. If `next` is one of `REMEMBERED` = `home, history, songs, favorites, albums, artists, playlists` -> write SharedPreferences `view`, key `last_page` = `next` (`apply()`).
5. If `next` is not `detail`, clear `detailStack`. Always `detailReplace=false`.
6. If `next=="search"`, the current page is not `search`, the search box exists and its trimmed text is empty -> `results` = empty list ("The search page opened with nothing in its box shows no songs left over from another page").
7. `request++; page=next; searchNotice=""; gridOf=""; drawTabs(); drawActions(); showRows(); toTop()`.

`toTop()`: `scroll.scrollTo(0,0)` now and once more in `scroll.post` (after the new page is laid out).

`goBack()` (the title bar's back glyph, and `onBackPressed` for the pages `detail`, `accounts`, `scrobbling`):
- On `detail` with a non-empty `detailStack`: pop the entry, `request++`, `gridOf=""`, restore the eight fields, `searchNotice=""`, `drawTabs(); drawActions(); showRows()`, then in `scroll.post` scroll back to the saved Y. Return.
- Else `detail` -> `open(returnPage)`; `accounts` -> `open(accountsReturn)`; `scrobbling` -> `open("settings")`; any other page: nothing.

### 1.7 Song menu (`trackMenu(track)`, line 1025)

- Reached by long-pressing a song row in any song table, or a row of the home page's quick picks (`quickRow`).
- A `dialog()` titled with `track.title`, a plain list of items, no buttons. Items appear in this order, each only when its condition holds:

| # | Label | Shown when | Action |
|---|---|---|---|
| 1 | `R.string.unfavorite` if `library.favorite(track)` else `R.string.favorite` | always | `library.toggleFavorite(track); showRows(); updatePlayer()` |
| 2 | `R.string.add_queue` | always | `requestNotificationPermission(); PlaybackService.enqueue(this,track); toast(R.string.added_queue)` |
| 3 | `R.string.playlist_add` | `Playlists.editable(this, track.source)` (local: always; spotify: `SpotifyWeb.ready`; youtube: `YouTubeAccount.signedIn`; a server kind: signed in) | `addToPlaylist(track)` (1.8) |
| 4 | `R.string.playlist_remove_song` | item 3's condition, and the page is `detail`, `shownList!=null` and `shownList.source` equals `track.source` | `playlistJob(() -> Playlists.remove(this, open, track), R.string.playlist_removed, after)`, where `after`: if the page is still `detail` and `shownList` is still that same object, `detailReplace=true; loadPlaylist(open)` (reads the playlist again in place without pushing a back-stack entry) |
| 5 | `R.string.remove` | `track.source=="local"` | the Remove dialog below |
| 6 | `R.string.go_album` | `track.album` not blank, or `Catalog.has(this, track.source)` | `goAlbum(track)` |
| 7 | `R.string.go_artist` | `firstArtist(track)` not empty | `goArtist(track)` |
| 8 | `R.string.tags_edit` | `track.source=="local"` | `editTags(track)` (elsewhere) |
| 9 | `R.string.download_remove` / `R.string.download_cancel` / `R.string.download` | exactly one, tested in this order: `Offline.has(this,track)`; else `Offline.waiting(track)`; else `Offline.can(this,track)` (YouTube songs, and songs of a signed-in `jellyfin`/`plex`/`subsonic` server) | remove and cancel: `Offline.remove(this,track); showRows()` (on the main thread); download: `download(singletonList(track))` |
| 10 | `R.string.remote_play_on` | `track.source=="jellyfin"` and `MediaServer.ready(this,"jellyfin")` | `pickPlayer(track)` (1.11) |
| 11 | `R.string.comments` | `track.source=="youtube"` | `comments(track)` (1.10) |
| 12 | `R.string.cast_to` | `Casting.can(this,track)` (a radio station, or a song of a signed-in jellyfin/plex/subsonic server) | `cast(track)` (1.12) |
| 13 | `R.string.cast_controls` | item 12's condition and `Casting.connected()` | `castPanel()` |
| 14 | `R.string.share` | `shareable(track)` | `share(track)` (1.9) |
| 15a | `R.string.radio_remove` | `track.source=="radio"` and `Radio.mine(this,track)` (a station the listener added, not one of the server's) | `Radio.remove(this,track); showRows()` |
| 15b | `R.string.song_info` | `track.source!="radio"` | `songInfo(track)` (1.16) |

- Remove dialog (item 5): title `R.string.remove`, message `R.string.remove_detail`, three buttons:
  - negative `R.string.cancel`;
  - positive `R.string.remove_only` ("Remove"): `all=library.read()`, drop every entry whose `id` equals the track's, `library.save(all)`; if the page is `detail` also drop it from `results` by `key()`; `showRows()`. The file stays on the phone.
  - neutral `R.string.delete_file`: if the track id parsed as a Uri has authority `"media"` and the SDK is 30 or newer -> `deleteFile(track)` directly (Android itself asks). Otherwise a second dialog: title `R.string.delete_file`, message `R.string.delete_file_detail` formatted with the title, negative `R.string.cancel`, positive `R.string.delete_file_confirm` -> `deleteFile(track)`.

### 1.8 Add to playlist / playlist name dialogs (`addToPlaylist`, `askName`, `playlistJob`, lines 1466-1492)

- `addToPlaylist(track)`: `Playlists.of(this, track.source)` (read from prefs on the main thread). A `dialog()` titled `R.string.playlist_add` with the list `R.string.playlist_new` ("New playlist…") followed by each playlist's `title`, and a `R.string.cancel` button.
  - First item -> `askName(R.string.playlist_new, "", name -> playlistJob(() -> Playlists.create(this, track.source, name, track), R.string.playlist_added, null))`.
  - Any other -> `playlistJob(() -> Playlists.add(this, list, track), R.string.playlist_added, null)`.
- `askName(title, was, then)`: a `dialog()` with that title holding one text field (hint `R.string.playlist_name`, input type text with sentence capitalisation, prefilled with `was`, cursor at the end, in a form padded 22/8/22/0dp); negative `R.string.cancel`, positive `android.R.string.ok`. On OK the trimmed text is passed to `then` only when it is not empty; an empty name silently does nothing. Also used by the rename action of `pinMenu`.
- `playlistJob(job, doneString, after)`: runs `job` on `io`. On the main thread afterwards (dropped when `!alive`): `loadPlaylists()` (reads every service's stored playlists again), then a toast: `doneString` on success; `R.string.playlist_refused` when the exception's message is exactly `"rejected"`; `R.string.playlist_failed` for any other failure (logged `"playlist change "+why(e)`). Then: on success with an `after`, run it; in every other case (failure, or success without `after`) redraw the page when it is `playlists` or `home`.

### 1.9 Share (`shareable`, `share`, `shareText`, lines 1060-1081)

- Shareable: sources `spotify`, `youtube`, `tidal`, `deezer`, `radio` always; `subsonic` when `MediaServer.ready(this,"subsonic")`; `applemusic` when the id is all digits (`\d+`); everything else no.
- Link by source:
  - spotify: `https://open.spotify.com/track/` + the id without a leading `spotify:track:` (14 characters);
  - youtube: `https://music.youtube.com/watch?v=` + id;
  - tidal: `https://tidal.com/browse/track/` + id;
  - deezer: `https://www.deezer.com/track/` + id;
  - applemusic: `https://music.apple.com/song/` + id;
  - radio: the id itself (the stream address);
  - any other shareable source (subsonic): on `io`, `MediaServer.share(this,track)` (the server makes a public link); failure logged `"share "+why(e)`; on the main thread (dropped when `!alive`) null -> toast `R.string.share_failed`, else share it.
- `shareText`: text = `title` + (`" - " + artist` when the artist is not blank) + `"\n"` + link. `startActivity(Intent.createChooser(new Intent(ACTION_SEND).setType("text/plain").putExtra(EXTRA_TEXT, text), getString(R.string.share)))`; any exception -> toast `R.string.open_link_failed`.

### 1.10 YouTube comments dialog (`comments(track)`, line 1213)

- From the song menu of a YouTube song. Read-only ("Sonora writes nothing there").
- `dialog()` titled `R.string.comments_of` formatted with the song title; negative button `R.string.close`; content is a `ScrollView` holding a vertical list padded 22/4/22/4dp:
  1. the comments, appended in the order received;
  2. a status line (13sp muted, 12dp top and bottom padding), initially `R.string.loading`;
  3. a foot row (padding 0/6/0/10dp) with a non-primary pill `R.string.comments_more` ("More comments"), 38dp high, initially hidden.
- Each comment is: a line `author` + (`" · " + when` when `when` is not empty), 11sp muted, padding 12dp top, 3dp bottom; the comment `text`, 14sp, line spacing x1.2, selectable; and, when there is anything to say, a counts line 11sp muted with 4dp top padding: `"♥ " + likes` (when `likes` not empty), then three spaces if both are present, then `R.string.comments_replies` formatted with `replies` (when `replies` not empty).
- Loading a page (`load`): ignored while `busy`. Sets `busy`, shows the status line with `R.string.loading`, hides the pill. On `io`: `YouTubeAccount.comments(track.id, from)` where `from` is the continuation token of the previous page (null for the first). Failure logged `"youtube comments "+why(e)`.
- Answer on the main thread: `busy=false`; dropped when `!alive` or the dialog is no longer showing.
  - null: status line = `R.string.network_error`, the pill is shown (pressing it retries the same page).
  - first page with no comments: status line = `R.string.comments_closed` when `got.closed` is true, else `R.string.comments_none`; pill stays hidden.
  - otherwise: status line hidden, comments inserted before it, `next` = `got.continuation` (null when JSON null); the pill is shown only when `next` is a non-empty string.
- The first page is loaded as soon as the dialog opens.

### 1.11 Jellyfin: other players (`pickPlayer`, `remotePanel`, lines 1251-1312)

- Reached from the song menu of a Jellyfin song (`pickPlayer(track)`: "Play on another device") and from the Jellyfin account card's actions (`pickPlayer(null)`: `R.string.remote_players`, "Control another device").
- `pickPlayer(play)`: status line `R.string.loading`; on `io` `MediaServer.players(this)` (failure logged `"jellyfin players "+why(e)`). Answer (dropped when `!alive`): status line cleared; null -> toast `R.string.server_failed`; empty -> toast `R.string.remote_none`; else a `dialog()` titled `R.string.remote_players` (when `play==null`) or `R.string.remote_play_on`, with a `R.string.cancel` button and one item per player: `name + " · " + client`, plus `"\n" + title` on a second line when the player is playing something.
  - With `play==null`, picking a player opens `remotePanel(player)`.
  - With a song: the queue sent is the song and "the server's songs after it on the page, so the other player goes on as this one would": find the song in `visible` by `key()`; not found -> just the song; found -> from that position on, every song whose source is `jellyfin`, up to 100 songs. On `io` `MediaServer.remotePlay(this, player.id, queue)`. Failure (logged `"jellyfin play on "+why(e)`) -> toast `R.string.server_failed`; success -> toast `R.string.remote_sent` and `remotePanel(player)`. (Answer dropped when `!alive`.)
- `remotePanel(player)`: a `dialog()` titled with the player's `name`, negative button `R.string.close`, content padded 22/10/22/4dp:
  1. title line, 15sp semibold, at most 2 lines with ellipsis: what the player plays, or `R.string.remote_idle` ("Nothing playing") when its `title` is empty;
  2. detail line, 12sp muted, padding 3dp top, 14dp bottom: the parts joined with `" · "`: the `artist` when not empty; `R.string.remote_paused` when something plays and `paused` is true; `R.string.remote_volume` formatted with `volume` when it is 0 or more;
  3. a row of three pills of equal width (weight 1, 38dp high, 8dp right margin each): `R.string.previous` -> command `Playing/PreviousTrack`; `R.string.remote_play_pause` (primary) -> `Playing/PlayPause`; `R.string.next` -> `Playing/NextTrack`;
  4. a second row (padding 10dp top, 6dp bottom): `R.string.remote_stop` -> `Playing/Stop`; `R.string.remote_quieter` ("Volume −") -> `Command/VolumeDown`; `R.string.remote_louder` ("Volume +") -> `Command/VolumeUp`.
  - A command: on `io` `MediaServer.remote(this, id, command)`. Failure (logged `"jellyfin remote "+why(e)`) -> toast `R.string.server_failed` when alive, and no refresh. Success -> a refresh 900 ms later.
  - Refresh: only while alive and the dialog shows; on `io` `MediaServer.players(this)` (a failure is ignored silently); the player with the same id updates lines 1 and 2.
  - The panel is first filled from the JSON it was opened with, then refreshed every 5000 ms for as long as the dialog shows (the loop ends itself when the dialog is closed or the activity is destroyed).

### 1.12 Google Cast (`cast`, `castSend`, `castPanel`, lines 1316-1388)

- Reached from the song menu ("Cast to a device", "Cast controls") and from the playback-device menu of the player bar (`cast(here)` for the current song).
- `cast(track)`:
  - `Casting.begin(this)` false (no Google Play services / cast framework) -> toast `R.string.cast_unavailable`; stop.
  - Already connected -> `Casting.end()` (stop discovery) and `castSend(track)`.
  - Otherwise the device picker: `dialog()` titled `R.string.cast_to`, negative `R.string.cancel`; content padded 22/8/22/4dp: a status text (13sp muted, line spacing x1.2, 8dp top / 10dp bottom padding) reading `R.string.cast_looking`, then the list of devices. Dismissing the dialog in any way calls `Casting.end()`.
  - The list is redrawn by a loop that runs immediately and then every 1500 ms while alive and the dialog shows: it takes `Casting.devices()`, and redraws only when not connecting (`busy`) and the set of route ids differs from what is drawn. Each device is a row: its name, 15sp, padding 4/13/4/13dp, ripple.
  - Tapping a device (ignored while `busy`): `busy=true`, status = `R.string.cast_connecting` formatted with the device name, `Casting.connect(route, ready, failed)`. Ready (when alive): dismiss the dialog and `castSend(track)`. Failed: `busy=false`, and when alive and showing, status = `R.string.cast_failed`.
- `castSend(track)`: "Hands the connected device the song and the castable songs after it on the page, and stops the phone playing."
  - The line: a radio station is sent alone. Otherwise the song is looked up in `visible` by `key()`; not found -> the song alone; found -> from there on every song that is not a radio station and passes `Casting.can`, up to 50.
  - Status line `R.string.loading`. On `io`, for each song a `Casting.Item(address, track, station)` is made with address `Radio.resolve(id)` for a station or `MediaServer.stream(this,t)` otherwise; a song whose address fails is logged (`"cast address "+why(e)`) and left out.
  - On the main thread (dropped when `!alive`): status cleared; no items or `Casting.load(items)` false -> toast `R.string.cast_failed`. Else, if `PlaybackService.playing || PlaybackService.loading`, `PlaybackService.command(this,"pause")`; a short toast `R.string.cast_sent` formatted with `Casting.device()`; then `castPanel()`.
- `castPanel()`: not connected -> toast `R.string.cast_failed`. Else a `dialog()` titled `Casting.device()`, negative `R.string.close`, same layout as the Jellyfin panel:
  1. title line: `Casting.title()` or `R.string.remote_idle`;
  2. detail line: `Casting.artist()` when not empty; `R.string.remote_paused` when something plays and `Casting.paused()`; `R.string.remote_volume` with `Casting.volume()` when it is 0 or more; joined with `" · "`;
  3. row: `R.string.previous` -> `Casting.previous()`; `R.string.remote_play_pause` (primary) -> `Casting.toggle()`; `R.string.next` -> `Casting.next()`;
  4. row: `R.string.cast_stop` ("Stop casting") -> `Casting.stop()` and dismiss the dialog; `R.string.remote_quieter` -> `Casting.volume(-5)`; `R.string.remote_louder` -> `Casting.volume(5)`.
  - After every key except Stop the two lines are read again 700 ms later (when alive and showing). They are also read again every 2000 ms while the dialog shows; if the device is no longer connected at a tick the dialog is dismissed.

### 1.13 Downloads page and download dialogs (lines 1391-1433; page name `downloads`)

- Reached by `open("downloads")`: the sidebar/drawer item `R.string.downloads` (glyph `download`) and the settings Storage row `R.string.downloads`.
- Layout:
  1. A collection header (`collectionHeader`, defined elsewhere): placeholder cover (`up_music`), small label `R.string.library`, title `R.string.downloads` ("Downloaded"), meta line = `R.string.song_count` with the number kept + `" • "` + `Offline.size(Offline.bytes(this))` + (when `Offline.pending()>0`) `" • "` + `R.string.downloads_waiting` with that number. The header's Play and Shuffle buttons act on the kept songs (disabled when none). The header's "download all" button is not shown on this page. When there is at least one kept song the header's extra button is a non-primary pill `R.string.downloads_clear` ("Remove all") -> `clearDownloads()`.
  2. No songs: a text `R.string.downloads_empty`, 13sp muted, line spacing x1.2, padding 2/12/2/12dp. Otherwise the song table of `Offline.list(this)` (last fetched first).
- `download(tracks)` (song menu "Download", and the positive button of the download-all dialog): keep only songs with `Offline.can && !Offline.has && !Offline.waiting`. None -> toast `R.string.download_all_have`. If prefs `view`/`download_wifi` (boolean, default false) is on and `metered()` (the active network is metered) -> toast `R.string.download_metered`; stop. Else `Offline.failures=0; Offline.want(this, wanted)`; short toast `R.string.download_started` with the count; `showRows()`.
- `downloadAll(tracks)` (the download glyph of a collection header): count the songs that can be kept and, of those, the ones neither kept nor waiting. None can -> toast `R.string.download_none`. None missing -> toast `R.string.download_all_have`. Else `dialog()` titled `R.string.download_all`, message `R.string.download_all_ask` with the missing count, negative `R.string.cancel`, positive `R.string.download` -> `download(tracks)`.
- `clearDownloads()`: `dialog()` titled `R.string.downloads_clear`, message `R.string.downloads_clear_ask` with the number kept, negative `R.string.cancel`, positive `R.string.downloads_clear` -> on `io`, `Offline.remove(this,t)` for each; then on the main thread `showRows()` when alive.
- `downloadsChanged()`: installed as `Offline.changed` in `onResume` (set to null in `onDestroy`); `Offline` calls it on the main thread whenever a song arrived, failed or was removed (coalesced). When alive: if `Offline.pending()==0 && Offline.failures>0` -> a long toast `R.string.download_failed` with the number, then `Offline.failures=0`; if the page is `downloads` -> `showRows()`.

### 1.14 Audio cache dialogs (settings, Storage group; lines 1423-1433)

- `chooseCacheLimit()` (settings row `R.string.cache_limit`): `dialog()` titled `R.string.cache_limit`, single-choice list of `YouTubeAudio.LIMITS` = `{100, 300, 1024, 3072}` megabytes, each shown as `Offline.size(limit*1048576)` ("100 MB", "300 MB", "1.0 GB", "3.0 GB"), the one equal to `YouTubeAudio.limit(this)` checked (default 300), negative `R.string.cancel`. Picking one writes prefs `view`, key `cache_limit` (int, the megabytes), dismisses, and redraws the page when it is `settings`.
- `clearCache()` (settings row `R.string.cache_clear`): `dialog()` titled `R.string.cache_clear`, message `R.string.cache_clear_detail`, negative `R.string.cancel`, positive `R.string.cache_clear` -> on `io` `YouTubeAudio.clear(this)`; then (when alive) toast `R.string.cache_cleared` and redraw the page when it is `settings`.

### 1.15 Internet radio page and "Add a station" dialog (lines 1436-1465; page name `radio`)

- Reached by `open("radio")`: the sidebar/drawer item `R.string.radio` (glyph `play`).
- Layout: page title `R.string.radio`; a row (padding 0/4/0/10dp) with a primary pill `R.string.radio_add` ("Add a station"), wrap width, 38dp high -> `addStation()`; then the stations: `Radio.own(this)` (the listener's, in the order added) followed by every station of `radioServer` whose `id` (address) is not already in the list. Empty -> text `R.string.radio_empty`, 13sp muted, line spacing x1.2, padding 2/12/2/12dp. Otherwise the ordinary song table of those stations (a station is a `Track` with source `radio`, id = stream address, title = name; its row shows the address host in place of the artist; tapping plays it; long-press opens the song menu, which for a station offers cast, share and, for the listener's own, "Remove the station").
- Subsonic stations: when `!radioAsked` and `MediaServer.ready(this,"subsonic")`, set `radioAsked=true` and on `io` call `MediaServer.stations(this)`. A failure is only logged (`"radio stations "+why(e)`); nothing is shown and it is not asked again until the page is opened or pulled down again. On the main thread, when alive and the list is not empty: `radioServer=found`, and redraw when the page is still `radio`.
- `addStation()`: `dialog()` titled `R.string.radio_add`, negative `R.string.cancel`, positive `R.string.save`; form padded 22/8/22/0dp with:
  1. field, hint `R.string.radio_name`, text with sentence capitalisation;
  2. field, hint `R.string.radio_address`, text URI variation;
  3. note `R.string.radio_note`, 12sp muted, line spacing x1.2, padding 4/10/4/0dp.
  Autofill is turned off for both fields and for the form with its descendants ("A name and an address look like a sign-in to the phone's password keeper, which then offers to save them").
  Save: `url = Radio.address(typed)` (trims; null when empty, contains a space or has no host; prefixes `http://` when no scheme). Null -> toast `R.string.radio_bad_address`. Else `Radio.add(this, name or, when the name is blank, the address host, url)`; an exception -> toast `R.string.radio_bad_address`; success -> `showRows()`. (The dialog closes in every case.) `Radio.add` renames an existing station with the same address instead of adding a second one.

### 1.16 Song info dialog (`songInfo(track)`, line 1538)

- From the song menu of any song that is not a radio station.
- `dialog()` titled `track.title`, message `R.string.loading`, one positive button `R.string.close`. The message is replaced once (when alive and still showing) by a sheet built on `io`, blocks separated by a blank line:
  1. `track.artist`, and on the next line `track.album` when not empty.
  2. Local file only: `LocalMusic.technical(this, track, R.string.audio_mono, R.string.audio_stereo)` when not empty (codec, sample rate, bit depth, channels, bit rate, then file name and size).
  3. Deezer song with Deezer signed in (`MediaServer.ready(this,"deezer")`): `WebMusic.deezerAbout(this, track.id)`; the facts, one per line, each only when present: `R.string.song_info_released` with `released`; `R.string.song_info_position` with `track`, or `disc + "-" + track` when `disc` is not empty and not `"1"`; `"ISRC " + isrc`; `R.string.song_info_loudness` with `loudness`; `R.string.song_info_explicit` when `explicit` is true. Then, when `WebMusic.deezerMadeByAi(this, [id])` contains the id, a block `R.string.song_info_ai_deezer`. Any exception in this block is logged (`"deezer song "+why(e)`) and the sheet goes on.
  4. Apple Music song with Apple Music signed in (`WebAccount.signedIn(this,"applemusic")`, evaluated on the main thread before the work starts): when `WebMusic.madeByAi(this, track.id)` a block `R.string.song_info_ai`; an exception is logged (`"ai mark "+SyncDiagnostics.code(e)`).
  5. Credits. Source: Apple signed-in Apple song -> `WebMusic.credits(this, track.id)`; else Deezer's own credits (`about.credits`) when there are any; else `Credits.find(track)` (MusicBrainz, by title and first artist) giving `rows` and `matched`. No credits -> a block `R.string.credits_none` (Apple) or `R.string.credits_none_any`. Then for each section in the fixed order `performance`, `writing`, `production`, `other` that has rows: a block starting with the heading (`R.string.credits_performance`, `R.string.credits_writing`, `R.string.credits_production`, `R.string.credits_other`), then one line per credit: `name`, plus `" · " + role` when the role is not empty. When `matched` is not empty, a final block `R.string.credits_source` formatted with it. Any exception -> logged (`"credits "+why(e)`) and a block `R.string.credits_failed` is appended.

### 1.17 Spotify Connect devices dialog (`spotifyDevices()`, line 1494)

- Reached from the Spotify account card's action list (`R.string.spotify_devices`), offered only when `account.ready` and `SpotifyWeb.ready(this)`.
- First a waiting `dialog()`: title `R.string.spotify_devices`, message `R.string.loading`, negative `R.string.close`. On `io` `SpotifyWeb.devices(this)` (failure logged `"spotify devices "+why(e)`).
- Answer (dropped when `!alive` or the waiting dialog was closed): null -> the waiting dialog's message becomes `R.string.spotify_devices_failed`; empty -> `R.string.spotify_devices_none`; in both cases it stays open.
- Otherwise the waiting dialog is dismissed and a second `dialog()` opens: title `R.string.spotify_devices`, negative `R.string.close`, a `ScrollView` with a vertical box padded 18/8/18/0dp built with the dialog's own themed context:
  - Order: devices as Spotify lists them, except that a Soloist device ("Sonora Soloist", desktop Sonora's player: name starts with that, ignoring case and surrounding spaces) is moved to the front.
  - `queued` = the phone's current song is a Spotify song with a valid 22-character id (`SpotifyWeb.uri(PlaybackService.current)!=null`). When `queued` and no Soloist device (with an id) is listed, the first thing in the box is a text `R.string.soloist_missing` (padding 6/4/0/6dp).
  - For each device with a non-empty `id`: a `Button` (not all caps, full width) labelled `name + " · " + type` + (`" · " + R.string.in_use` when `is_active`); disabled when `is_restricted`. Tapping it dismisses the dialog, then: if `queued` and the device is Soloist -> `playOnSoloist(id)` (elsewhere: starts the phone's Spotify queue there); else if the device is already active -> nothing; else on `io` `SpotifyWeb.transfer(this,id)` and a toast `R.string.spotify_device_moved` on success or `R.string.spotify_devices_failed` on failure (logged `"spotify transfer "+why(e)`; toast only when alive).
  - Under the active device, when `supports_volume` (default true) and `volume_percent` is not null: a label `R.string.spotify_device_volume` with the percent (padding 6/6/0/0dp) and a `SeekBar` 0..100, full width, 40dp high, at the current percent. Dragging updates the label; releasing sends `SpotifyWeb.volume(this, id, level)` on `io` (a failure is only logged, `"spotify volume "+why(e)`).

### 1.18 Search page "Moods and genres" tiles and the genre page (lines 1155-1211)

- Where: on the search page, under the search box and the "browse sources" tiles, only while `results` is empty (`exploreShelves()` is called by `drawRows` after `browse()`).
- `exploreShelves()` adds an empty vertical holder (`exploreHolder`) to `rows` and fills it (`fillExplore()`). The holder exists so that when the tiles arrive later only the holder is filled, "so the search box above keeps its place, its focus and the keyboard". `fillExplore()` empties the holder and temporarily makes it the target of the row-building helpers (`rows=holder`, restored in `finally`).
- `exploreTiles()`:
  - `genres==null`: show the note `R.string.loading` unless the last request failed (`genresFailed`); if not already asked, `genresAsked=true` and on `io` `youtube.genres()` (failure logged `"youtube genres "+why(e)`). Answer (dropped when `!alive`): `genres=got; genresFailed=(got==null);` on failure `genresAsked=false`; then, when the page is `search` and the holder is still attached to `rows`, `fillExplore()` again. Comment: "Offline, the search page simply has no tiles; it is asked again the next time the page is drawn." (See 5.6 for what this does literally.)
  - `genres!=null`: for each entry of `genres.sections` with a non-empty `items` array: a section title (19sp semibold, no arrow): `R.string.explore_moods` when the section title is exactly `"Moods & moments"`, `R.string.explore_genres` when it is exactly `"Genres"`, else the title as given. Then a grid, `columns(2,170)` columns, each cell 52dp high, of tiles: a horizontal box with background `CARD` rounded 8dp and clipped; a 6dp wide stripe on the left filling the height, coloured `item.color | 0xff000000` (default `0xff888888`); the item `title`, 13sp semibold, one line with ellipsis, padding 12dp left, 8dp right; content description = title; tap -> `openGenre(item)`.
  - Nothing here depends on the `source` filter or on `youtube.ready` being checked in this stretch.
- `openGenre(item)`: `genreTitle=item.title; genreShelves=null; genreFailed=false; asked=++genreAsked; open("genre")`. On `io`: `youtube.genre(item.id, item.params).optJSONArray("sections")`, and every section's `items` is cut down to its first 24 ("A shelf can hold fifty playlists; the first two dozen are drawn"); any exception -> null (logged `"youtube genre "+why(e)`). Answer: dropped when `!alive` or `asked!=genreAsked` (a newer genre was opened); `genreShelves=got; genreFailed=(got==null)`; redraw when the page is `genre`.
- `genrePage()` (page name `genre`):
  1. a crumb `"‹  " + R.string.search` (U+2039, two spaces), 12sp muted, padding 2dp left, 14dp top; tap -> `open("search")`;
  2. the title `genreTitle`, 26sp semibold, padding 2/4/0/6dp;
  3. `genreShelves==null` -> note `R.string.network_error` when `genreFailed`, else `R.string.loading`; an empty array -> note `R.string.no_results`; otherwise `shelf(section, null)` for each section (defined elsewhere: a section title and a horizontal strip of 140dp cards; playlists/albums open, songs play with their station).
  - Back (`onBackPressed`) from `genre` goes to `open("search")`. The title bar's back glyph is not shown on this page.

### 1.19 Followed artists (data for the Artists page; `askSubscribed`, `askDeezerFollowed`, lines 1087-1133)

The Artists page (drawn by `artistsPage`, just before this stretch) merges library artists with followed ones. This stretch supplies:
- `askSubscribed()`: called on every draw of the Artists page while YouTube Music is signed in and shown. Does nothing when `subscribedAsked`. Else `subscribedAsked=true; subscribing=true`; on `io` `youtube.subscriptions()` (failure logged `"youtube subscriptions "+why(e)`). On the main thread: `subscribing=false` first (even when not alive), then dropped when `!alive`; a non-null answer replaces `subscribed`; `subscribedFailed=(got==null)`; when the page is `artists` and the answer is not textually identical to what was held (`toString()` comparison; "The same answer changes nothing on screen, so the page is not drawn again"), the page is redrawn and the scroll position put back (`scroll.post(scrollTo(0,y))`).
- `askDeezerFollowed()`: the same for Deezer with `WebMusic.deezerFollowed(this)`, fields `deezerFollowed`, `deezerFollowedAsked`, `deezerFollowedFailed` (no `subscribing` flag; failure logged `"deezer artists "+why(e)`).
- States the page derives from these fields: while a list is null and not failed and there is nothing else to show -> the note `R.string.loading`; failed with nothing to show -> the empty box `R.string.artists_empty`.
- Each followed entry is JSON with `name`, `id`, `artwork`, `detail`, and for Deezer `source:"deezer"`.

### 1.20 Portrait player bar (`createPlayer`, line 1653) and its upkeep (`updatePlayer`, line 1680)

`createPlayer()` builds the bar at the bottom of the upright window (sideways a different bar, `createBar`, is built elsewhere; `updatePlayer` serves both). Called from `buildLayout` after the page and the search box.

Top to bottom:
0. A hairline rule in `BORDER` (height max(1px, 0.7dp)).
1. `playerPanel`: vertical, full width, wrap height, padding 14/10/14/6dp, background `BG`.
2. Info row (centred vertically):
   - `nowCover`: 44x44dp image from `artwork(null)` (placeholder `R.drawable.up_music` tinted `MUTED`, scale CENTER_INSIDE, background `MUTED_BG` rounded 6dp, clipped; content description `R.string.now_playing`). Tap -> `openNowPlaying()`.
   - names column, weight 1, padding 12dp left, 6dp right; tap -> `openNowPlaying()`: `nowTitle` 14sp `TEXT`, one line, ellipsis, initially `R.string.nothing_playing`; `nowArtist` 12sp `MUTED`, 3dp top padding, one line, ellipsis, initially empty.
   - `barDevice`: glyph `monitor` (`R.drawable.up_monitor`), label `R.string.playback_device`, 44x44dp; visible only when `DesktopLink.paired(this)`, otherwise GONE; tap -> `deviceMenu(barDevice)`. Comment: "With a computer paired, the song moves between the phone and the computer from this key."
   - `nowHeart`: glyph `heart`, label `R.string.favorite`, 44x44dp with a right margin of -11dp; tap -> `toggleFavoriteNow()`.
3. Seek row (centred vertically, 4dp top padding): `timeLeft` "0:00" 11sp muted, 40dp wide; `progress`: a `SeekBar` with max 1000, weight 1, 28dp high, progress tint `PROGRESS`, track tint `MUTED`, thumb tint `PRIMARY`, content description `R.string.seek`; `timeRight` "0:00" 11sp muted, 40dp wide, right-aligned.
   - Dragging: on touch start `seeking=true`; while the user drags, `timeLeft` shows `clock(nowDuration()*p/1000)`; on release `seekNow(nowDuration()*progress/1000)` then `seeking=false`.
4. Controls row (centred): `shuffle` glyph (label `R.string.shuffle`) -> `control("shuffle")`; glyph `previous` (`R.string.previous`) -> `control("previous")`; `toggle`: glyph `play` (`R.string.play`), `filled=true`, 52x52dp with 10dp left and right margins -> `requestNotificationPermission(); control("toggle")`; glyph `next` (`R.string.next`) -> `control("next")`; `repeat` glyph (`R.string.repeat`) -> `control("repeat")`. The four small glyphs are 44x44dp.

`updatePlayer()` (called on every `PlaybackService.UPDATE` broadcast, about twice a second while a song plays, and after anything that changes what the bar shows). Returns at once when `nowTitle==null`. Then:
1. `showVideo()` (elsewhere).
2. `track = nowTrack()` (the computer's song while following a paired computer, else `PlaybackService.current`); `has = track!=null`.
3. Playing-row mark: when the key (`track.key()` or `""`) differs from `highlighted`, store it and call `markPlaying(was, key)` (moves the highlight between two table rows only).
4. `nowTitle` = the title, or `R.string.nothing_playing`.
5. `nowArtist` (empty when no track) = [`R.string.preview_playing` + `" · "` when `PlaybackService.preview` and the source is a `WebAccount` kind (`deezer`, `applemusic`)] + [`artist + " · "` when the artist is not blank] + [`R.string.desktop_playing_there` formatted with `DesktopLink.name(this)` when following the computer, else the source label].
   Both texts are set through `put`, which only calls `setText` when the text differs ("the tick comes twice a second, the words seldom change").
6. Cover: when there is a track and `track.id + "|" + track.artwork` differs from the view's tag `R.id.artwork_key`, `Artwork.load(this, nowCover, track, io)`. With no track the cover is left as it was.
7. Heart: `liked = has && (following ? followLiked : library.favorite(track))`; on change: `active`, kind `heart_filled`/`heart`, content description `R.string.unfavorite`/`R.string.favorite`, invalidate.
8. Play key: kind `pause` when `nowPlays() || nowLoading()`, else `play`; content description `R.string.pause`/`R.string.play`. It is always enabled at alpha 1 ("Play with nothing chosen starts the songs played last, as the widget does, so the button stays live").
9. `shuffle.active = nowShuffle()`; `repeat.active = nowRepeat()>0`, `repeat.single = nowRepeat()==2` (repeat: 0 off, 1 all, 2 one).
10. `progress.setEnabled(has && nowDuration()>0 && !nowLoading())`.
11. Unless `seeking`: `progress` = `position*1000/duration` (0 when the duration is 0), `timeLeft` = `clock(position)`, `timeRight` = `clock(duration)`; `clock` is `m:ss`.
12. Sideways extras when present: `barQueue.active = queueOpen()`; the side queue is redrawn when the queue panel is open (`drawQueue(sideQueue, sideQueueScroll, sideQueueDrawn, TEXT)`); the upright queue sheet when open (`drawQueue(sheetQueue, ...)`); the full-screen player when open (`updateWide()`).

`artwork(track)` (line 1702) is also the small cover used by song rows and cards: placeholder as described for `nowCover`, content description = `track.album` (or `R.string.now_playing` when the track is null), and `Artwork.load(this,image,track,io)` when there is a track.

### 1.21 Source filter menu (`providers(anchor)`, line 1709) and the drop-down menu mechanics

- Reached by tapping the source chip in the title bar (`providerLabel`, text `sourceLabel(source) + "  ▾"`).
- A drop-down card (see below) listing, in order:
  1. `all` - `R.string.all_sources`, mark `R.drawable.up_queue`, tint `TEXT`; followed by a rule (hairline `BORDER`, margins 4/5/4/5dp);
  2. `spotify` - `R.string.spotify`, `R.drawable.up_spotify`, tint `0xff1ed760` - only when signed in;
  3. `youtube` - `R.string.youtube`, `R.drawable.up_youtubemusic`, tint `0xffff0033` - only when signed in;
  4. `local` - `R.string.local`, `R.drawable.up_music`, tint `TEXT`;
  5. each of `MediaServer.KINDS` (`applemusic`, `tidal`, `deezer`, `jellyfin`, `plex`, `subsonic`, in that order) that is `MediaServer.ready`: label `MediaServer.label(kind)`, mark `brandMark(kind)`, tint `brandColor(kind)`.
  "A service that is signed out has no music to show."
- The row whose id equals `source` is the chosen one: semibold label, a tick (`R.drawable.up_check`, 15dp) at its end and an `ROW_ACTIVE` rounded background. A row is 42dp high at least, with a 17dp mark, a 14sp label and 10dp side padding (`menuRow`, elsewhere).
- Tapping a row dismisses the menu and calls `selectSource(id)` (sets `source`, redraws the chip, the page and the player).
- `menuWindow(list)`: the list gets 5dp padding and a background `CARD` rounded 12dp with a 1dp `BORDER` stroke; it is put in a `ScrollView` without scrollbar; the `PopupWindow` is 228dp wide, wrap height, focusable, transparent window background, elevation 10dp, dismissed by a touch outside. (The playback-device menu widens it to 272dp.)
- `dropMenu(window, anchor)`: places and shows the menu (`placeMenu(..., false)`), then watches the list: whenever its height changes, the menu is measured and placed again on the next main-loop turn (when alive and still showing). Comment: "A row that grows once shown, as the computer's does when it says what it plays, would push the menu past the room it was given".
- `placeMenu(window, anchor, shown)`: measures the content at the window's width (or 228dp), height unconstrained. Room below = visible frame bottom - anchor bottom - 6dp gap - 8dp edge; room above = anchor top - visible frame top - 6dp - 8dp. The menu goes down when it fits below or when there is at least as much room below as above; otherwise up. Height going down = min(wanted, max(room below, 120dp)); going up = min(wanted, room above); a taller menu scrolls. Vertical offset: +6dp when down, -(anchor height + menu height + 6dp) when up. First showing: `showAsDropDown(anchor, 0, y, Gravity.END)`; later: `window.update(anchor, 0, y, width, height)`.
- `dropMenu` and `menuWindow` are also used by the account menu and the playback-device menu (outside this stretch).

### 1.22 Custom picture dialog (`avatarActions()`, line 1769)

- Reached from the account menu row `R.string.avatar_custom` (icon `R.drawable.up_image`) and by tapping the round face on the accounts page.
- `choose(R.string.avatar_custom, ...)`: a list dialog with a Cancel button and these items:
  1. `R.string.avatar_pick` ("Choose from the gallery"): on Android 13+ (SDK 33) `Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*")`; before that `Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)`; `startActivityForResult(..., AVATAR)` with `AVATAR`=18. If that throws: `Intent(ACTION_GET_CONTENT).addCategory(CATEGORY_OPENABLE).setType("image/*")` with the same request code; if that throws too: toast `R.string.avatar_failed`. Comment: "The phone's own picture chooser, which shows the gallery and asks for no permission; before Android 13 the gallery app is asked instead. The file chooser stays for a picture that is kept somewhere else."
  2. `R.string.avatar_file` ("Choose a file"): `Intent(ACTION_OPEN_DOCUMENT).addCategory(CATEGORY_OPENABLE).setType("image/*")`, request code `AVATAR`; an exception -> toast `R.string.avatar_failed`.
  3. `R.string.avatar_remove` ("Remove the picture"), only when a picture is set (`avatar()!=null`): delete `avatar.jpg`; if the delete failed and the file still exists -> toast `R.string.avatar_failed`; otherwise `avatarChanged(null)`.
- The result of the chooser arrives in `onActivityResult` (code 18, `RESULT_OK` with a data Uri) and is handled by `avatarPicked(uri)` (next reader's stretch), which crops the middle to a 256x256 JPEG at `filesDir/avatar.jpg` and calls `avatarChanged(picture)` of this stretch.
- `avatarChanged(picture)`: `avatarPicture=picture; avatarRead=true`; the title bar's account glyph (`userIcon`) gets the picture (or null: the plain `up_user` icon returns) and is redrawn; when the page is `accounts` it is redrawn.
- `avatar()`: reads `filesDir/avatar.jpg` once (`BitmapFactory.decodeFile`) on first use, on the main thread, and caches it; null when there is no file.

### 1.23 Playing from a page (`play(index)`, `radio(track, fallback)`, lines 1636-1650)

- `play(index)`: tap on row `index` of the song table (and the header's Play/Shuffle through `playAll`). Out of range -> nothing. On the `search` page: `radio(track, visible)` ("A search result plays on its own with its station after it, as on the desktop"). Else, when `!signedIn(track.source)` -> toast `R.string.login`; else `requestNotificationPermission(); PlaybackService.play(this, copy of visible, index)`.
- `radio(track, fallback)`: also used by home-page song cards. `!signedIn(track.source)` -> toast `R.string.login`. Else `requestNotificationPermission()`; `rest` = the fallback songs other than this one (by `key()`) whose source is signed in; `PlaybackService.radio(this, track, rest)` ("The song, then its station; if no station comes, `fallback` follows it instead").

---

## 2. STATE

### 2.1 Fields declared in this stretch

| Field | Type | Meaning | Who changes it |
|---|---|---|---|
| `REMEMBERED` | `static final List<String>` = `home, history, songs, favorites, albums, artists, playlists` | Pages that may be stored as the last page | constant |
| `accountsReturn` | `String`, initial `"home"` | The page `goBack()` returns to from the accounts page | `open("accounts")` |
| `detailStack` | `final ArrayDeque<Object[]>` | Back-stack of detail pages; entry = `{detailKind, detailTitle, detailMeta, detailCover(Track), detailArtwork, results(List<Track>), shownList(JSONObject), detailAlbums(JSONArray), scrollY(Integer)}`; at most 12 | pushed in `openDetail`, popped in `goBack`, cleared in `open` (non-detail) and in `openDetail` when coming from a non-detail page |
| `detailReplace` | `boolean` | "Set when the detail page is about to be read again in place, which is not a page to go back to" | set true before `loadPlaylist` by pull-to-refresh on a detail page and after removing a song from the open playlist; reset to false by `openDetail` and `open` |
| `more` | `Runnable` | Adds the next rows of the lazily built grid; run by the page's scroll listener when less than two screen heights remain below | set by `lazily`; nulled at the start of every page draw |
| `gridOf` | `String`, initial `""` | Key of the lazy grid last built: `page + "|" + source + "|" + shape + "|" + count` | `lazily`; reset to `""` by `open`, `openDetail`, `goBack` |
| `gridBuilt` | `int` | How many items of that grid have been built | `lazily` |
| `subscribed` | `JSONArray` or null | Artists followed on YouTube Music (`name`, `id`, `artwork`, `detail`) | `askSubscribed` |
| `subscribedAsked` | `boolean` | Asked since the artists page was last opened | `askSubscribed` sets; `open("artists"/"subscriptions")` and pull-to-refresh on `artists` clear |
| `subscribedFailed` | `boolean` | The last request failed | `askSubscribed` |
| `subscribing` | `boolean` | A request is in flight (keeps the pull-to-refresh mark turning) | `askSubscribed` |
| `genres` | `JSONObject` or null | YouTube Music moods and genres: `sections[]` of `{title, items[] of {title, color, id, params}}` | `exploreTiles` |
| `genresAsked` | `boolean` | A request was started (reset on failure) | `exploreTiles` |
| `genresFailed` | `boolean` | The last request failed | `exploreTiles` |
| `genreTitle` | `String`, initial `""` | Title of the genre page | `openGenre` |
| `genreShelves` | `JSONArray` or null | The genre page's sections (each at most 24 items); null while loading or failed | `openGenre` |
| `genreFailed` | `boolean` | The genre request failed | `openGenre` |
| `genreAsked` | `int` | Generation counter of genre requests | `openGenre` (`++`) |
| `deezerFollowed` | `JSONArray` or null | Artists followed on Deezer (`id`, `name`, `source:"deezer"`, `detail:""`, `artwork`) | `askDeezerFollowed`; set to null when the Deezer profile is switched (elsewhere) |
| `deezerFollowedAsked` | `boolean` | as `subscribedAsked` | `askDeezerFollowed`, `open`, pull-to-refresh, profile switch |
| `deezerFollowedFailed` | `boolean` | The last request failed | `askDeezerFollowed` |
| `exploreHolder` | `LinearLayout` or null | The holder of the search page's tiles | `exploreShelves`; nulled at the start of every page draw |
| `radioServer` | `List<Track>`, initial empty | The Subsonic server's stations | `radioPage` (answer) |
| `radioAsked` | `boolean` | The server's stations were asked for since the page was opened | `radioPage` sets; `open("radio")` and pull-to-refresh on `radio` clear |
| `userIcon` | `Glyph` | The account glyph of the title bar | `buildLayout` (elsewhere) assigns; `avatarChanged` updates its picture |
| `avatarPicture` | `Bitmap` or null | The listener's picture | `avatar()` (first read), `avatarChanged` |
| `avatarRead` | `boolean` | The file has been looked for | `avatar()`, `avatarChanged` |
| `PlaylistJob` | private interface, `void run() throws Exception` | A playlist change run off the main thread | - |

None of these fields is saved in a Bundle. The activity handles `orientation|screenSize|keyboardHidden` itself (manifest), so a rotation keeps the instance and all fields and only rebuilds the views; a process restart loses everything but what is in storage below.

### 2.2 Storage read or written by this stretch

SharedPreferences (all `MODE_PRIVATE`):

| File | Key | Type | Default | Meaning | Access here |
|---|---|---|---|---|---|
| `view` | `last_page` | String | `"home"` | The last page shown, one of `REMEMBERED`; reopened at start when `start_page` is `"last"` | written in `open()` |
| `view` | `side_open` | boolean | `true` | Sidebar unfolded (sideways) | read by `columns`, `pageWidth` |
| `view` | `queue_open` | boolean | `true` | Queue panel unfolded (sideways) | read by `columns`, `pageWidth`, `updatePlayer` |
| `view` | `download_wifi` | boolean | `false` | Downloads on unmetered networks only | read by `download()` |
| `view` | `cache_limit` | int | 300 (any value not in `{100,300,1024,3072}` reads as 300) | YouTube audio cache limit in megabytes | written by `chooseCacheLimit()` |
| `view` | `pins` | String (JSON array of `{kind,key,title,playlist?}`) | none | Sidebar pins | read (`pinned`) and written (`togglePin`) through `artistMenu` and `pinMenu`; pins made here: `{kind:"artist",key:name,title:name}` on the artists page, `{kind:"playlist",key:source+":"+id,title,playlist:<card JSON>}` |
| `youtube_library` | `sync_status` | String | text of `R.string.youtube_empty_playlists` | Outcome of the last YouTube sync, shown on the empty playlists page | read by `playlistsPage()` |
| `<source>_library` (`spotify`, `youtube`, `applemusic`, `tidal`, `deezer`, `jellyfin`, `plex`, `subsonic`, `local`) | `playlists` | String (JSON array of `{id,title,source,owner,artwork,...}`) | `"[]"` | The service's playlists as last read | read by `Playlists.of` (`addToPlaylist`) and `loadPlaylists()` (`playlistJob`); changed by `Playlists.create/add/remove/rename/delete` |
| `local_library` | `list:<id>` | String (JSON array of track JSON) | `"[]"` | Songs of a phone-only playlist | through `Playlists` |
| `favorites` | `<source>:<id>` | present/absent | - | A favourite song | `library.favorite`, `library.toggleFavorite` |
| `radio` | `stations` | String (JSON array of `{name,url}`) | `"[]"` | The listener's stations | `Radio.own`, `Radio.mine`, `Radio.add`, `Radio.remove` |
| `offline` | `<track.key()>` | String (JSON `{track, at, bytes, file}`) | - | A downloaded song | `Offline.has/list/bytes/remove/want` |
| `desktop` | `name` | String | `""` | The paired computer's name | `DesktopLink.name` in `updatePlayer` |

Files:
- `getFilesDir()/avatar.jpg`: the listener's picture (written by `avatarPicked` as a 256x256 JPEG, quality 90, through `avatar.part`); read once by `avatar()`, deleted by "Remove the picture".
- `getFilesDir()/offline/<source>/...` and the YouTube audio shelf/cache: through `Offline` and `YouTubeAudio`.
- The library file(s) behind `library.read()` / `library.save()` (local song removal).

---

## 3. CALLS OUT

Thread legend: M = main thread, IO = the `io` executor.

| Class.member | Called from | With | Thread | What is done with the answer / failure |
|---|---|---|---|---|
| `Artwork.url(ctx, ImageView, address, io)` | `playlistCard`, `albumStrip` | playlist/album `artwork` | M (it fetches on `io` itself) | fills the image; placeholder stays on failure |
| `Artwork.load(ctx, ImageView, track, io)` | `artwork(track)`, `updatePlayer` | the track | M | fills the image; sets tag `R.id.artwork_key` = `id + "|" + artwork` |
| `Library.favorites("all")` | `favoritesCard` | - | M | count for the card |
| `Library.favorite(track)` / `toggleFavorite(track)` | `trackMenu`, `updatePlayer` | track | M | label / heart state |
| `Library.read()` / `save(list)` | `trackMenu` Remove | list without the track's id | M | then `showRows()` |
| `Library.all()` | `ownAlbum`, `ownArtist` | - | M | filtered to signed-in sources |
| `PlaybackService.enqueue(ctx, track)` | `trackMenu` | track | M | toast `added_queue` (starts playing when no service is active) |
| `PlaybackService.play(ctx, tracks, index)` | `play` | copy of `visible`, index | M | starts the foreground service with action `queue`, extra `index`; the queue is handed over in memory |
| `PlaybackService.radio(ctx, seed, fallback)` | `radio` | track, rest | M | service action `queue`, extras `index=0`, `radio=true` |
| `PlaybackService.command(ctx, "pause")` | `castSend` | when playing or loading | M | - |
| `PlaybackService.current/playing/loading/preview` (and `shuffle`, `repeat`, `duration`, `position` through the `now*` helpers) | `updatePlayer`, `castSend`, `spotifyDevices` | static volatile fields | M | read only |
| `Playlists.editable(ctx, source)` | `trackMenu` | track source | M | decides menu items |
| `Playlists.of(ctx, source)` | `addToPlaylist` | track source | M | list of playlists |
| `Playlists.create(ctx, source, name, track)` / `add(ctx, list, track)` / `remove(ctx, list, track)` | `addToPlaylist`, `trackMenu` via `playlistJob` | - | IO | toast done / `playlist_refused` (message `"rejected"`) / `playlist_failed`; `loadPlaylists()`; see 1.8 |
| `Catalog.has(ctx, source)` | `trackMenu`, `goAlbum`, `goArtist` | track source | M | decides the path |
| `Catalog.about(ctx, track)` | `goAlbum`, `goArtist` | track | IO | `Catalog.Ref{album, albumTitle, albumArt, artist, artistName}`; exception -> treated as not found |
| `Catalog.artist(ctx, source, ref)` | `openCatalogArtist`, `goArtist` | ref | IO | `Catalog.Page{name, artwork, songs, albums}`; exception -> not found |
| `Catalog.card(source, id, title, owner, artwork)` | `goAlbum` | album ref | M | JSON card passed to `loadPlaylist`; exception -> `libraryAlbum` |
| `Offline.has/waiting/can` | `trackMenu`, `download`, `downloadAll` | track | M | menu item / filter |
| `Offline.remove(ctx, track)` | `trackMenu` (M), `clearDownloads` (IO) | track | M / IO | then `showRows()` |
| `Offline.want(ctx, tracks)` | `download` | wanted songs | M | starts the download worker |
| `Offline.list/bytes/pending/size` | `downloadsPage`, `clearDownloads`, `chooseCacheLimit` | - | M | page content and labels |
| `Offline.failures` (static volatile int) | `download` (set 0), `downloadsChanged` (read, set 0) | - | M | failure toast |
| `MediaServer.ready(ctx, kind)` | `trackMenu`, `shareable`, `songInfo` (IO), `radioPage`, `providers` | kind | M (IO in `songInfo`) | condition |
| `MediaServer.KINDS`, `MediaServer.label(kind)` | `providers` | - | M | menu rows |
| `MediaServer.share(ctx, track)` | `share` | subsonic track | IO | link; exception -> toast `share_failed` |
| `MediaServer.players(ctx)` | `pickPlayer`, `remotePanel` refresh | - | IO | JSON array of `{id,name,client,title,artist,paused,volume}`; `pickPlayer`: failure -> toast `server_failed`, empty -> toast `remote_none`; refresh: failure ignored |
| `MediaServer.remotePlay(ctx, playerId, queue)` | `pickPlayer` | up to 100 jellyfin songs | IO | toast `remote_sent` + panel, or toast `server_failed` |
| `MediaServer.remote(ctx, playerId, command)` | `remotePanel` | one of `Playing/PreviousTrack`, `Playing/PlayPause`, `Playing/NextTrack`, `Playing/Stop`, `Command/VolumeDown`, `Command/VolumeUp` | IO | success -> refresh after 900 ms; failure -> toast `server_failed` |
| `MediaServer.stream(ctx, track)` | `castSend` | each song | IO | stream address; exception -> the song is left out |
| `MediaServer.stations(ctx)` | `radioPage` | - | IO | list of station tracks; failure only logged |
| `Radio.own/mine/remove/address/add` | `radioPage`, `trackMenu`, `addStation` | - | M | see 1.15 |
| `Radio.resolve(address)` | `castSend` | station id | IO | the stream address inside an .m3u/.pls (network) |
| `Radio.SOURCE` (`"radio"`) | `castSend` | - | - | - |
| `Casting.can/begin/end/connected/devices/connect/load/device/title/artist/paused/volume()/volume(int)/toggle/next/previous/stop`, `new Casting.Item(address, track, live)` | `trackMenu`, `cast`, `castSend`, `castPanel` | see 1.12 | M (items are built on IO) | see 1.12 |
| `youtube.subscriptions()` (`YouTubeAccount`) | `askSubscribed` | - | IO | JSON array; failure -> `subscribedFailed` |
| `youtube.artist(id)` | `openArtist` | channel id | IO | JSON `{tracks, artwork, albums}`; failure -> status `network_error` |
| `youtube.genres()` | `exploreTiles` | - | IO | JSON `{sections}`; failure -> no tiles |
| `youtube.genre(id, params)` | `openGenre` | from the tile | IO | JSON `{sections}`; failure -> note `network_error` |
| `youtube.ready` | `playlistsPage` (and `signedIn`) | field | M | condition |
| `YouTubeAccount.comments(videoId, continuation)` (static) | `comments` | track id, token or null | IO | JSON `{comments[] of {author,when,likes,replies,text}, continuation, closed}`; failure -> status `network_error` |
| `YouTubeAccount.tracks(JSONArray)` (static) | `openArtist` | `got.tracks` | M | songs; exception -> empty list |
| `WebMusic.deezerFollowed(ctx)` | `askDeezerFollowed` | - | IO | JSON array; failure -> `deezerFollowedFailed` |
| `WebMusic.deezerAbout(ctx, id)`, `WebMusic.deezerMadeByAi(ctx, [id])` | `songInfo` | Deezer track id | IO | facts, credits, AI mark; exception logged, sheet continues |
| `WebMusic.madeByAi(ctx, id)`, `WebMusic.credits(ctx, id)` | `songInfo` | Apple track id | IO | AI mark; credits rows `{section,name,role}`; credits exception -> `credits_failed` |
| `WebAccount.signedIn(ctx, "applemusic")` | `songInfo` | - | M | chooses Apple's credits |
| `WebAccount.is(source)` | `updatePlayer` | track source | M | preview label for `deezer`/`applemusic` |
| `Credits.find(track)` | `songInfo` | track | IO | `{matched, rows}` from MusicBrainz; exception -> `credits_failed` |
| `LocalMusic.technical(ctx, track, mono, stereo)` | `songInfo` | local track | IO | text block |
| `SpotifyWeb.devices(ctx)` | `spotifyDevices` | - | IO | JSON array of Spotify device objects (`id,name,type,is_active,is_restricted,supports_volume,volume_percent`); failure -> message `spotify_devices_failed` |
| `SpotifyWeb.soloist(device)` / `soloist(devices)` / `uri(track)` | `spotifyDevices` | - | M | ordering, `queued`, missing-Soloist note |
| `SpotifyWeb.transfer(ctx, deviceId)` | `spotifyDevices` | device id | IO | toast `spotify_device_moved` / `spotify_devices_failed` |
| `SpotifyWeb.volume(ctx, deviceId, percent)` | `spotifyDevices` | 0..100 | IO | failure only logged |
| `YouTubeAudio.LIMITS`, `limit(ctx)` | `chooseCacheLimit` | - | M | choices |
| `YouTubeAudio.clear(ctx)` | `clearCache` | - | IO | toast `cache_cleared` |
| `DesktopLink.paired(ctx)` | `createPlayer` | - | M | shows `barDevice` |
| `DesktopLink.name(ctx)` | `updatePlayer` | - | M | "Playing on %1$s" |
| `SyncDiagnostics.code(e)` | `why`, `songInfo` | exception | any | log text only |

Logging: every failure above is written with `android.util.Log.w("Sonora", <label> + " " + why(e))`. `why(e)` = `SyncDiagnostics.code(e)` plus, only when the exception message starts with `"HTTP "` or equals `"rejected"`, a space and that message. "Never an address."

---

## 4. ANDROID PLUMBING

- Lifecycle: no lifecycle method starts in this stretch. Hooks that concern it: `onResume` sets `Offline.changed = this::downloadsChanged` and calls `updatePlayer()`; `onStart` calls `updatePlayer()`; `onDestroy` sets `Offline.changed=null`, `alive=false`, `request++`, removes all `main` callbacks (which ends the 5000 ms, 2000 ms and 1500 ms loops) and shuts `io` down.
- Broadcasts: `updatePlayer()` is the handler of the `PlaybackService.UPDATE` (`org.sonora.personal.UPDATE`) broadcast receiver registered elsewhere.
- Services started: `PlaybackService` through `PlaybackService.play` / `radio` (`startForegroundService`, action `queue`, extras `index` and optionally `radio=true`), `enqueue`, `command("pause")`.
- Intents sent:
  - Share: `Intent.createChooser(Intent(ACTION_SEND).setType("text/plain").putExtra(EXTRA_TEXT, text), R.string.share)`.
  - Picture: `MediaStore.ACTION_PICK_IMAGES` with type `image/*` (SDK 33+), or `ACTION_PICK` on `MediaStore.Images.Media.EXTERNAL_CONTENT_URI`; fallback `ACTION_GET_CONTENT` + `CATEGORY_OPENABLE` + `image/*`; "Choose a file": `ACTION_OPEN_DOCUMENT` + `CATEGORY_OPENABLE` + `image/*`. All with `startActivityForResult(..., AVATAR=18)`.
- Activity results: request code 18 -> `avatarPicked(data.getData())` when `RESULT_OK` and a Uri is present (handled in `onActivityResult`, outside this stretch).
- Permissions: `requestNotificationPermission()` (asks `POST_NOTIFICATIONS` on SDK 33+ with request code 12 when not granted) is called before adding to the queue, before `PlaybackService.play`, before `PlaybackService.radio` and before the play key's `control("toggle")`. `metered()` uses `ConnectivityManager.isActiveNetworkMetered()` (needs `ACCESS_NETWORK_STATE`). The picture choosers need no permission. Deleting a media-store file on SDK 30+ goes through the system's own confirmation (`deleteFile`, elsewhere).
- Back handling: `goBack()` is the action of the title bar's back glyph and of `onBackPressed` on `detail`, `accounts` and `scrobbling`; `onBackPressed` on `genre` calls `open("search")`, on any other page but `home` calls `open("home")`.
- Configuration changes: the activity is not recreated on rotation; the layout is rebuilt and `createPlayer()` runs again for the upright shape. `columns()` and `pageWidth()` depend on `landscape` and on the two fold-away panels, so grids must be recomputed on rotation and when either panel is toggled.
- Window insets: none handled in this stretch. `placeMenu` uses `anchor.getWindowVisibleDisplayFrame` to keep menus inside the visible frame (so above the keyboard and inside the system bars).
- Autofill: the Add-a-station form opts out (`IMPORTANT_FOR_AUTOFILL_NO` on both fields, `..._NO_EXCLUDE_DESCENDANTS` on the form).
- Cast: `androidx.mediarouter` routes and the Google Cast session are reached only through `Casting`.

---

## 5. EASY TO MISS

1. Lazy grid (`lazily(shape, count, step, batch, add)`): key = `page|source|shape|count`. First build = two batches (`batch*2` items; for a grid `batch = columns*6`, so 12 rows), or, when the same key is drawn again in place, as far as it had been built before (`max(batch*2, gridBuilt)`) "so the page stays where it was". After that, each scroll event that finds the end of the content less than two scroll-view heights below the visible bottom adds `few = max(step, (batch/5/step)*step)` items (integer division; for a grid this is one row). Comment: "While the page moves, a few rows at a time: a whole batch built within one frame is a stutter." `gridOf` is cleared by `open`, `openDetail` and `goBack`, so a newly opened page always starts with two batches.
2. Stale-answer guards:
   - `request` token + page still `detail`: `openCatalogArtist`, `openArtist`, `goArtist`.
   - `genreAsked` counter: `openGenre`.
   - `alive` only (no generation check): `goAlbum` (so its answer can open an album page even after the user moved elsewhere), `pickPlayer`, `castSend`, `share`, `askSubscribed`, `askDeezerFollowed`, `radioPage`, `playlistJob`, `clearDownloads`, `clearCache`.
   - `alive` + dialog still showing: `comments`, `remotePanel`, `cast` picker, `castPanel`, `spotifyDevices` (waiting dialog), `songInfo`.
3. Asked once per opening: followed artists (YouTube and Deezer) are asked again each time the artists page is opened through `open()` or pulled down, "so someone followed since shows up"; the page is redrawn only when the answer differs textually from the one held, and the scroll position is restored after that redraw. The Subsonic station list likewise, once per opening of the radio page.
4. `askSubscribed` clears `subscribing` before the `alive` check; the pull-to-refresh watcher reads that flag.
5. Detail back-stack: a detail page opened from another detail page pushes the first one (with its scroll position) so that "an artist's album returns to the artist"; at most 12 levels, oldest dropped. Reading the same playlist again in place (`detailReplace`) must not push. `openDetail` nulls `shownList`; `loadPlaylist` sets it afterwards.
6. Search tiles: the tiles live in their own holder so that filling them later does not rebuild the search box (it "keeps its place, its focus and the keyboard"). Literal behaviour on failure: the answer handler sets `genresFailed=true`, `genresAsked=false` and, while the search page with that holder is still shown, calls `fillExplore()`, which calls `exploreTiles()`, which, finding `genres==null` and `genresAsked==false`, starts the request again at once (without the "Loading…" note). So while the search page stays open with no network the request repeats back to back until it succeeds or the page is left. The code comment only says "it is asked again the next time the page is drawn". The rebuild should decide deliberately whether to keep the immediate retry.
7. Genre shelves are cut to 24 items each before they reach the UI.
8. Song menu specifics by service: playlist items only where `Playlists.editable`; "Remove from this playlist" only on the detail page of a playlist of the song's own service; Remove/Delete file and Edit tags only for `local`; download items only for YouTube and own servers (jellyfin/plex/subsonic); "Play on another device" only for Jellyfin; Comments only for YouTube; Cast only for radio stations and own-server songs; Share per `shareable`; a radio station has no "Song info" and gets "Remove the station" only when it is one the listener added.
9. Delete file: "Android asks before it deletes a scanned file; for a picked file the question is asked here" - on SDK 30+ a `content://media/...` file goes straight to `deleteFile` (system prompt); everything else gets the app's own confirmation dialog first.
10. Share links strip `spotify:track:` from Spotify ids; Apple Music is shareable only for numeric ids; a radio station shares its stream address; Subsonic asks the server for a link.
11. Queue sent to another player: from the tapped song onward on the visible page, own-service songs only - Jellyfin: up to 100 Jellyfin songs; Cast: up to 50 castable non-radio songs; a radio station is always cast alone. If the song is not on the visible page, only that song is sent.
12. Cast: the phone is paused (`command "pause"`) only after the device accepted the queue and only if it was playing or loading. A song whose stream address cannot be made is dropped from the line rather than failing the whole cast. `Casting.end()` (stop discovery) is called when the picker closes and before sending to an already connected device; "a device already connected stays so".
13. Timers: Jellyfin panel refresh every 5000 ms and 900 ms after a successful command; Cast panel refresh every 2000 ms and 700 ms after a key, auto-dismiss when disconnected; Cast picker poll every 1500 ms ("Devices turn up a few at a time, so the list is drawn again whenever it has changed"), not redrawn while connecting. All loops stop when the dialog is no longer showing or the activity is destroyed.
14. Downloads: `Offline.failures` is zeroed when a new download is started and reported once ("failures are said once the line is empty") when nothing is waiting any more. The Wi-Fi-only setting blocks starting a download on a metered network with a toast; nothing is queued. `Offline.remove` for "Remove all" runs on `io`, one song at a time, and `Offline` coalesces its change notifications.
15. Add a station: an empty name becomes the address host; an address without scheme gets `http://`; adding an address that exists renames it.
16. `playlistJob`: the exact exception message `"rejected"` selects the "Refused by the service. Sign in again, then retry." toast. `loadPlaylists()` runs after every job, success or not.
17. `askName` silently ignores an empty name.
18. Spotify devices: "Soloist, desktop Sonora's player, comes first, and starts the phone's Spotify queue when the phone has one"; tapping the active device does nothing; a restricted device's button is disabled; the volume slider exists only under the active device and sends only on release.
19. Song info: "Apple names its own credits; every other song is looked up in MusicBrainz by title and artist" - except Deezer, which "names its own" when it has any. "A file on the phone says how it is encoded." The Apple check is made before the background work starts.
20. Player bar: `put()` avoids resetting unchanged text; the cover is reloaded only when `id|artwork` changes; the play key never disables; the seek bar is disabled without a track, without a duration or while loading; while the user drags, position updates are not applied (`seeking`). The preview label applies only to Deezer and Apple Music songs. While following a paired computer the bar shows the computer's song and "Playing on <name>" instead of the source.
21. `play()` on the search page does not queue the visible results: it plays the song followed by its station, with the visible results as fallback. The sign-in toast is `R.string.login` ("Sign in to Spotify") whatever the song's service.
22. `open("search")` empties `results` when the search box is empty, so the search page shows the tiles and not songs left from elsewhere.
23. `accountsReturn`: opening accounts from a detail page returns to the page under the detail page, not to the detail page.
24. Menus: re-measured and re-placed whenever a row changes height after showing; opened downward when it fits or when below has at least as much room as above; never shorter than 120dp when going down; scroll inside when taller than the room.
25. `playlistsPage`: the empty state hides the Favorites card and, with YouTube signed in, shows the stored sync status text rather than a fixed string.
26. `firstArtist(track)`: the artist text trimmed, cut at the first `", "` (comma + space) when that is not at position 0. Album identity everywhere is `album.trim() + "\u0000" + firstArtist`.
27. `avatar()` decodes the file on the main thread once; `avatarChanged` must update both the title-bar glyph and the accounts page.
28. Two orphaned doc comments sit in the stretch without a member of their own: "The card a menu opens in, as the desktop draws its pickers." (line 1720, directly above `dropMenu`'s own comment) and "The desktop's account menu: ..." (lines 1758-1759, describes `accountMenu` at line 1819).

---

## 6. INDEX

| Member | Line | What it does |
|---|---|---|
| `artistMenu(View, JSONObject, Runnable)` | 892 | Popup for a followed artist with library songs: pin/unpin, "Songs in your library". |
| `playlistsPage()` | 898 | Draws the Playlists page: title, empty state with Accounts button, or grid of Favorites + playlist cards. |
| `favoritesCard()` | 906 | The Favorites card (heart placeholder, song count) that opens the favorites page. |
| `playlistObjects()` | 910 | The stored playlists that match the current source filter. |
| `playlistCard(JSONObject, int)` | 915 | A playlist's cover card: tap opens it, long-press opens the pin menu. |
| `firstArtist(Track)` | 922 | The first artist name of a track (text before the first ", "). |
| `openDetail(kind, title, meta, cover, address, tracks)` | 923 | Opens a detail page, pushing the current detail page on the back-stack when there is one. |
| `REMEMBERED` | 931 | Pages that are stored as `last_page`. |
| `accountsReturn` | 932 | Where Back goes from the accounts page. |
| `open(String)` | 933 | Switches page: resets per-page flags, stores `last_page`, bumps `request`, redraws, scrolls to top. |
| `toTop()` | 943 | Scrolls the page to the top now and after layout. |
| `goBack()` | 945 | Back: pops the detail back-stack, or returns from detail/accounts/scrobbling. |
| `detailStack` | 953 | The detail back-stack (max 12). |
| `detailReplace` | 955 | Flag: the next `openDetail` re-reads in place and pushes nothing. |
| `why(Exception)` | 957 | Log text for a failure: diagnostic code plus HTTP status or "rejected". |
| `strip()` | 960 | Adds a horizontal scrolling row to the page and returns its inner row. |
| `cardParams(int)` | 961 | Layout for a card in a strip: fixed width, 12dp right margin. |
| `card(art, title, sub, round, action)` | 963 | A cover card: square or round picture, title, muted line, tap action. |
| `columns(int, int)` | 972 | Grid column count: fixed upright, as many as fit sideways. |
| `pageWidth()` | 978 | Page column width in px sideways (display minus open panels). |
| `more` | 980 | Runnable that builds the next rows of the lazy grid. |
| `gridOf` | 980 | Key of the lazy grid last built. |
| `gridBuilt` | 980 | Items built so far of that grid. |
| `lazily(shape, count, step, batch, add)` | 984 | Builds a long list in batches as it is scrolled to, remembering how far it got. |
| `grid(int, IntFunction<View>, int)` | 993 | Lazy grid of equal-width cards made on demand. |
| `grid(List<View>, int, int)` | 1003 | Eager grid of ready-made cards with an optional fixed row height. |
| `placeholder(String)` | 1013 | A muted icon on a rounded background, used until a picture loads. |
| `tinted(int, int, int)` | 1018 | A tinted copy of a drawable with a fixed dp size. |
| `empty(int)` | 1019 | The centred "nothing here" box: music icon and message. |
| `trackMenu(Track)` | 1025 | The song's long-press menu and its Remove/Delete dialogs. |
| `shareable(Track)` | 1060 | Whether a song has a link that can be shared. |
| `share(Track)` | 1063 | Builds the song's link (asking a Subsonic server when needed) and shares it. |
| `shareText(Track, String)` | 1078 | Sends "title - artist\nlink" through the system share chooser. |
| `subscribed` | 1083 | YouTube Music followed artists. |
| `subscribedAsked` | 1083 | Followed artists were asked since the page opened. |
| `subscribedFailed` | 1083 | That request failed. |
| `subscribing` | 1083 | That request is in flight. |
| `genres` | 1084 | YouTube Music moods and genres. |
| `genresAsked` | 1084 | Genres request started. |
| `genresFailed` | 1084 | Genres request failed. |
| `genreTitle` | 1085 | Title of the genre page. |
| `genreShelves` | 1085 | Sections of the genre page. |
| `genreFailed` | 1085 | Genre page request failed. |
| `genreAsked` | 1085 | Generation counter of genre page requests. |
| `pageNote(int)` | 1086 | A muted note line on the page (loading, error, no results). |
| `deezerFollowed` | 1087 | Deezer followed artists. |
| `deezerFollowedAsked` | 1087 | Asked since the page opened. |
| `deezerFollowedFailed` | 1087 | That request failed. |
| `askDeezerFollowed()` | 1089 | Fetches Deezer's followed artists once per opening and redraws the artists page if they changed. |
| `openCatalogArtist(kind, id, name)` | 1104 | Opens an artist's service page by id (used for Deezer follows). |
| `askSubscribed()` | 1119 | Fetches YouTube Music's followed artists once per opening and redraws if they changed. |
| `openArtist(id, name, artwork)` | 1135 | Opens an artist's YouTube Music page: top songs and albums. |
| `exploreHolder` | 1155 | Holder view of the search page's mood/genre tiles. |
| `exploreShelves()` | 1156 | Adds the holder to the search page and fills it. |
| `fillExplore()` | 1157 | Re-fills only the holder with the tiles. |
| `exploreTiles()` | 1162 | Fetches (if needed) and draws the mood and genre tiles. |
| `openGenre(JSONObject)` | 1192 | Opens the genre page and fetches its shelves. |
| `genrePage()` | 1205 | Draws the genre page: crumb back to search, title, loading/error/empty note or shelves. |
| `comments(Track)` | 1213 | The YouTube comments dialog, paged with "More comments". |
| `pickPlayer(Track)` | 1251 | Lists the Jellyfin server's other players to control one or play a song on it. |
| `remotePanel(JSONObject)` | 1277 | Remote-control dialog for a Jellyfin player with periodic refresh. |
| `cast(Track)` | 1316 | Starts casting: device picker, or sends at once when already connected. |
| `castSend(Track)` | 1346 | Resolves stream addresses, loads the queue on the Cast device, pauses the phone. |
| `castPanel()` | 1364 | Remote-control dialog for the Cast device with periodic refresh. |
| `downloadsPage()` | 1391 | Draws the Downloads page. |
| `metered()` | 1398 | Whether the active network is metered. |
| `download(List<Track>)` | 1399 | Queues songs for download (Wi-Fi-only check, toasts). |
| `downloadAll(List<Track>)` | 1406 | Confirms and downloads everything downloadable in a list. |
| `clearDownloads()` | 1412 | Confirms and removes every downloaded song. |
| `downloadsChanged()` | 1418 | `Offline` callback: reports failures once, redraws the Downloads page. |
| `chooseCacheLimit()` | 1423 | Single-choice dialog for the audio cache size. |
| `clearCache()` | 1430 | Confirms and clears the audio cache. |
| `radioServer` | 1436 | Stations listed by the Subsonic server. |
| `radioAsked` | 1436 | The server's stations were asked for since the page opened. |
| `radioPage()` | 1437 | Draws the Internet radio page and fetches the server's stations once. |
| `addStation()` | 1453 | "Add a station" dialog. |
| `PlaylistJob` | 1466 | Functional interface for a playlist change that may throw. |
| `playlistJob(job, done, after)` | 1468 | Runs a playlist change on `io`, toasts the outcome, reloads playlists, redraws. |
| `askName(title, was, then)` | 1480 | Playlist-name dialog. |
| `addToPlaylist(Track)` | 1485 | "Add to playlist" picker with "New playlist…". |
| `spotifyDevices()` | 1494 | Spotify Connect devices dialog: transfer, Soloist, volume. |
| `songInfo(Track)` | 1538 | Song info dialog: file format, Deezer facts, AI marks, credits. |
| `ownAlbum(Track)` | 1576 | Library songs on the same album (by album + first artist). |
| `ownArtist(String)` | 1581 | Library songs by an artist (first artist, case-insensitive). |
| `libraryAlbum(Track)` | 1586 | Opens the library's part of a song's album, or toasts that nothing was found. |
| `goAlbum(Track)` | 1591 | Opens a song's whole album from its service, falling back to the library. |
| `goArtist(Track)` | 1605 | Opens a song's artist page from its service, falling back to the library. |
| `albumStrip()` | 1628 | The "Albums" strip on an artist's detail page. |
| `play(int)` | 1636 | Plays row `index` of the visible table (station mode on the search page). |
| `radio(Track, List<Track>)` | 1645 | Plays a song followed by its station, with a fallback queue. |
| `createPlayer()` | 1653 | Builds the upright player bar. |
| `put(TextView, CharSequence)` | 1679 | Sets text only when it changed. |
| `updatePlayer()` | 1680 | Refreshes the player bar, the playing-row mark, the queues and the full-screen player. |
| `artwork(Track)` | 1702 | A small cover image view with placeholder, loading the track's artwork. |
| `providers(View)` | 1709 | The source filter drop-down menu. |
| `dropMenu(PopupWindow, View)` | 1723 | Shows a menu by its anchor and re-places it when its rows change height. |
| `placeMenu(PopupWindow, View, boolean)` | 1732 | Measures a menu and puts it below or above its anchor within the visible frame. |
| `menuWindow(LinearLayout)` | 1746 | Makes the rounded, scrollable 228dp popup window for a menu list. |
| `sourceLabel(String)` | 1754 | String resource for a source id: `spotify`->`R.string.spotify`, `youtube`->`R.string.youtube`, `local`->`R.string.local`, `applemusic`->`R.string.applemusic`, `deezer`->`R.string.deezer`, `tidal`->`R.string.tidal`, `jellyfin`->`R.string.jellyfin`, `plex`->`R.string.plex`, `subsonic`->`R.string.subsonic`, `radio`->`R.string.radio`, anything else->`R.string.all_sources`. |
| `accounts()` | 1757 | `open("accounts")`. |
| `userIcon` | 1761 | The title bar's account glyph. |
| `avatarPicture` | 1761 | The listener's picture, cached. |
| `avatarRead` | 1761 | Whether the picture file has been looked for. |
| `avatarFile()` | 1762 | `new File(getFilesDir(), "avatar.jpg")`. |
| `avatar()` | 1764 | The picture, decoded from the file once, or null. |
| `avatarChanged(Bitmap)` | 1768 | Stores the new picture (or null), updates the account glyph and the accounts page. |
| `avatarActions()` | 1769 | "Custom picture" dialog: gallery, file, remove. |

## 7. NOT WORKED OUT

- The exact JSON shapes returned by the native bridge (`yt_subscriptions`, `yt_artist`, `yt_genres`, `yt_genre`, `yt_comments`) were not read; this spec lists only the keys the UI reads.
- `playlistCard`'s `width` parameter is unused; no intent for it could be found.
- Whether the immediate re-request of the genre tiles after a failure (5.6) is intended.
- The colour values behind the palette names, and the appearance of the header, song table, `shelf`, `menuRow`, `pinMenu`, `deviceMenu`, `openNowPlaying`, `deleteFile`, `editTags`, `playOnSoloist`, `avatarPicked` and `accountMenu`, belong to other stretches and are only named here.
