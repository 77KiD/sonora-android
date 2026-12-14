# Work package `downloads-radio`: Downloads page, download-all dialog, internet radio page

Kind: screen package.
Working copy: `/home/user/kt-work/s-b` (branch `kt/s-b`).

Built before you and present in the working copy: the whole foundation (contracts, data layer, shared components, shell). Other screen packages may or may not be there; you never refer to their code (rule R9).

## Files you own

Paths under `app/src/main/kotlin/`. The directories these files are in (`ui/<dir>/`, `state/<dir>/`, `data/<dir>/`) are wholly yours: you may add more files inside them. The files listed must exist.

- `org/sonora/personal/ui/downloads/DownloadsFeature.kt`
- `org/sonora/personal/ui/downloads/DownloadsPage.kt`
- `org/sonora/personal/ui/downloads/RadioPage.kt`
- `org/sonora/personal/state/downloads/DownloadsViewModel.kt`
- `org/sonora/personal/state/downloads/RadioViewModel.kt`
- `org/sonora/personal/data/downloads/RadioRepository.kt`

## Covers

- main-2 §1.13, §1.15
- main-2 §1.7 (removing a station: Overlay.RemoveStation)
- main-2 index: downloadsPage, downloadAll, clearDownloads, radioServer, radioAsked, radioPage, addStation

## Brief

`@Keep object DownloadsFeature` offers Destination.Downloads, Destination.Radio, Overlay.DownloadAll and Overlay.RemoveStation. Downloads page: CollectionHeader(kind R.string.library, title R.string.downloads, meta = song count • size • waiting count from DownloadsRepository.state, placeholder = 'download', downloadAll = false, extra = the pill R.string.downloads_clear when there are songs, which opens the clearDownloads confirmation), then the note R.string.downloads_empty or the song table of downloaded songs (tap = LocalActions.play, long press = Overlay.TrackMenu(track, list = the table's list)). There is no Wi-Fi switch on this page: Prefs.DownloadWifi is a row of the Playback settings. A pull reads nothing here. DownloadAll(tracks): the confirmation of downloadAll, then LocalActions.download of everything downloadable. Radio page: own stations (Radio.own) and the Subsonic server's stations, asked once per opening and again on a pull (onRefresh); station rows play through LocalActions.play, long press = Overlay.TrackMenu; the 'Add a station' dialog (name, address; Radio.address / add; its toasts). RemoveStation(track) is a pure action for the song menu: RadioRepository.remove(track), then dismiss; the page follows the repository's stations flow. RadioRepository (own data file, one per process through Container.single, stations as a StateFlow) wraps Radio and the server's station list.
