# Work package `components-songs`: Shared components: song table, sort button, collection header, queue list

Kind: foundation.
Working copy: `/home/user/kt-work/f-ui` (branch `kt/f-ui`).

Built before you and present in the working copy: contracts, components, components-dialogs, components-pages.

## Files you own

Paths under `app/src/main/kotlin/`. You may add more files inside directories that are wholly yours (a screen package owns its `ui/<dir>/`, `state/<dir>/`, `data/<dir>/`).

- `org/sonora/personal/ui/components/SongTable.kt`
- `org/sonora/personal/ui/components/SortButton.kt`
- `org/sonora/personal/ui/components/CollectionHeader.kt`
- `org/sonora/personal/ui/components/QueueList.kt`

## Covers

- architecture.md §5.12 SongTable.kt, SortButton.kt, CollectionHeader.kt (placeholder, downloadAll), QueueList.kt (highlight)
- main-1 §1.8 (sortButton), §1.9, §1.10; index: sortButton x2, meta, collectionHeader x2, table x2, tableRow; the playing look that markRow / markPlaying gave (N5)
- main-5 §1.6; index: drawWideQueue, drawQueue, queueLabel, queueRow

## Brief

songTable as LazyListScope items keyed by prefix + index + track.key(), per main-1 §1.10: count line, number, cover, title, the second line with its marks ('↓ ' downloaded and '⋯ ' waiting from DownloadsRepository, 'AI · ' from CatalogRepository.aiMarks with askAiMarks for the tracks shown, a radio station shows its host), duration, the heart of each row (LocalActions.toggleFavorite; it follows LibraryRepository's favourite keys without the table being rebuilt), the playing look when the key equals playingKey; tap = onPlay(index), long press = onMenu(track). playingKey() collects PlaybackState.track?.key(). SortButton(list): the control and its popup of main-1 §1.8 (no 'added' orders for Prefs.DetailSort), writes the pref itself. metaLine and CollectionHeader per main-1 §1.9: cover (track, address, or the placeholder glyph given: music / heart / download), kind, title, meta, Play and Shuffle through LocalActions.playAll, the Download all key through LocalActions.downloadAll when downloadAll is true and at least one song can be downloaded, the extra slot. QueueList(highlight) per main-5 §1.6: sections history (the played indexes, or up to 50 songs before the current one when nothing was played yet; at most 50; rows at alpha 0.55) / now playing / up next or shuffled (at most 80) from PlaybackState.queue, keyed rows, the playing row's title in `highlight` (palette.text when Unspecified) and semibold, its filled palette.rowActive background everywhere but inside the full screen player (palette.night), the line R.string.queue_empty for an empty queue, the resting-scroll rule; tap = playback.playQueued(track, index), and when that returns true the list goes back to its resting place. It draws with the palette it is given, so it serves the side panel, the drawer and the full screen player.
