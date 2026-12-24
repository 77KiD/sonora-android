# Work package `song-menu`: Song menu, add to playlist, share, comments, song info

Kind: screen package.
Working copy: `/home/user/kt-work/s-b` (branch `kt/s-b`).

Built before you and present in the working copy: the whole foundation (contracts, data layer, shared components, shell). Other screen packages may or may not be there; you never refer to their code (rule R9).

## Files you own

Paths under `app/src/main/kotlin/`. The directories these files are in (`ui/<dir>/`, `state/<dir>/`, `data/<dir>/`) are wholly yours: you may add more files inside them. The files listed must exist.

- `org/sonora/personal/ui/songmenu/SongMenuFeature.kt`
- `org/sonora/personal/ui/songmenu/TrackMenu.kt`
- `org/sonora/personal/ui/songmenu/SongInfoDialog.kt`
- `org/sonora/personal/ui/songmenu/CommentsDialog.kt`
- `org/sonora/personal/state/songmenu/SongMenuViewModel.kt`
- `org/sonora/personal/data/songmenu/SongMenuRepository.kt`

## Covers

- main-2 §1.7 (all items; the Remove dialog itself is local-music), §1.8 (addToPlaylist), §1.9, §1.10, §1.16
- main-2 index: trackMenu, shareable, share, shareText, comments, addToPlaylist, songInfo

## Brief

`@Keep object SongMenuFeature` offers Overlay.TrackMenu(track, playlist, list). The menu is an AppDialog titled with the song, items in the order and under the conditions of the table in main-2 §1.7: favorite (LocalActions.toggleFavorite), add to queue (LocalActions.enqueue), add to playlist (own dialog: 'New playlist…' + PlaylistsRepository.of(source), NameDialog, LocalActions.playlistJob), remove from this playlist (playlistJob { remove(playlist, track) }; the detail page reloads by itself), Remove (Overlay.RemoveLocalSong), go to album / artist (LocalActions), edit tags (Overlay.EditTags), download (LocalActions.download) / cancel or remove the download (DownloadsRepository.remove), play on (Overlay.PickPlayer(track, list)), comments (own dialog, paged with More comments), cast (Overlay.CastTo(track, list)), cast controls (Overlay.CastControls), share (links by source, Subsonic asks the server; system chooser through PlatformBridge.start; toasts share_failed / open_link_failed), remove station (Overlay.RemoveStation(track), offered only for a station Radio.mine says is the listener's own; a station has no song info item), song info (own dialog: file format, Deezer facts, AI marks, credits). `list` is the overlay's own list, handed on unchanged, so that 'play on' and 'cast' continue with the songs after this one. SongMenuRepository (own data file) holds the engine calls: Catalog.has, Casting.can / connected, Radio.mine, MediaServer.ready / share, YouTube comments, the song info lookups.
