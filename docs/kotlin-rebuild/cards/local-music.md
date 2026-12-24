# Work package `local-music`: Local music: scan, import, folders, M3U, duplicates, tags, delete, first-run question

Kind: screen package.
Working copy: `/home/user/kt-work/s-b` (branch `kt/s-b`).

Built before you and present in the working copy: the whole foundation (contracts, data layer, shared components, shell). Other screen packages may or may not be there; you never refer to their code (rule R9).

## Files you own

Paths under `app/src/main/kotlin/`. The directories these files are in (`ui/<dir>/`, `state/<dir>/`, `data/<dir>/`) are wholly yours: you may add more files inside them. The files listed must exist.

- `org/sonora/personal/ui/local/LocalMusicFeature.kt`
- `org/sonora/personal/ui/local/LocalDialogs.kt`
- `org/sonora/personal/ui/local/EditTagsDialog.kt`
- `org/sonora/personal/state/local/LocalMusicViewModel.kt`
- `org/sonora/personal/data/local/LocalMusicRepository.kt`

## Covers

- main-5 §1.10, §1.11, §4.5 rows 10, 13-17, §4.6 rows 10, 13-17, §4.7 (the storage answer)
- main-3 §1.12
- main-2 §1.7 (the Remove dialog)
- main-3 index: localActions, removeLocal, askLocalMusic
- main-5 index: importMusic, importFolder, keepAccess, AUDIO_ENDINGS, gatherFolder, deleting, retagging, retagChanges, exporting, exportM3u, importM3u, duplicates, editTags, writeTags, applyTags (toast and call), deleteFile, deleted, scan (the permission question and its refusal dialog), afterImport (data half), onRequestPermissionsResult (PERMISSION branch)

## Brief

`@Keep object LocalMusicFeature` offers Overlay.LocalActions, RemoveLocalSong(track), EditTags(track), ExportM3u(playlist) and a Background that asks the first-run question exactly once ever (askLocalMusic): the first time the app comes to the front (UiLifecycle.foreground) with Prefs.LocalAsked false, set it true at once; if the library has no songs, wait 700 ms and, if still in front, show the dialog local_ask (Later / Scan). It is never asked a second time, answered or not. LocalActions: ChoiceDialog titled R.string.local: scan, import files, import folder and, only when the library is not empty, import M3U, find duplicates, remove all local music. scan: with the audio permission held (READ_MEDIA_AUDIO from API 33, READ_EXTERNAL_STORAGE below) call LocalActions.scanPhone() (app-actions does the scan, the toasts and afterImport); else PlatformBridge.permission(...): granted -> scanPhone(); refused and PlatformBridge.rationale(...) false -> the dialog permission_needed with the app-settings intent (toast permission_denied if it cannot open); refused otherwise -> toast permission_denied (main-5 §1.11). importMusic / importFolder / importM3u / exportM3u: intents exactly as main-5 §4.5 through PlatformBridge.forResult, keepAccess, gatherFolder (max 5000 files, depth 8, AUDIO_ENDINGS), then LocalActions.afterImport and the toasts. duplicates: Destination.Detail(DetailRequest.Songs(...)) or the toast. Remove all local music (removeLocal): confirmation; playback.stop() when the phone's song is a local one; the stored local songs cleared; the filter back to 'all' if it was 'local'; toast local_removed. RemoveLocalSong: the three-button dialog of main-2 §1.7 (Remove only = LibraryRepository.removeLocal; Delete file directly on API 30+ media URIs, else the second confirmation). deleteFile: playback.stop() when the phone plays that very song, then the MediaStore delete with PlatformBridge.consent (and the API 29 recoverable case) or DocumentsContract.deleteDocument; deleted = the entry out of the library, toast file_deleted; any failure toasts delete_file_failed. EditTags: refused with the toast tags_playing while playback.holding(track); the title / artist / album form, consent for the write request, writeTags (holding checked again; the 'copy' failure path), then LibraryRepository.retag(track, title, artist, album, filed) and the toast tags_saved / tags_saved_app. LocalMusicRepository (own data file) holds LocalMusic, Tags, Library and ContentResolver calls and ends each change with library.invalidate(). It never names PlaybackService.
