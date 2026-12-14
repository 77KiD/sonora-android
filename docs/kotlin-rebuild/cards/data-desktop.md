# Work package `data-desktop`: Data layer: the paired computer (pairing, library sync, moving the song)

Kind: foundation.
Working copy: `/home/user/kt-work/f-data` (branch `kt/f-data`).

Built before you and present in the working copy: contracts, data-core, data-library, data-playback.

## Files you own

Paths under `app/src/main/kotlin/`. You may add more files inside directories that are wholly yours (a screen package owns its `ui/<dir>/`, `state/<dir>/`, `data/<dir>/`).

- `org/sonora/personal/data/playback/EngineDesktopRepository.kt`

## Covers

- architecture.md §5.5 DesktopRepository
- main-3 §1.13 (the work behind the offer, pairing, unpairing and syncDesktop), §1.14 (what the device menu asks: computerNow, soloist), §1.15
- main-3 index: desktopSyncing, desktopTrouble, desktopWhy, takeFromDesktop, sendToDesktop, playOnSoloist; the work of pairDesktop and syncDesktop

## Brief

EngineDesktopRepository : DesktopRepository, in data/playback/ beside the playback files, so it may read PlaybackService statics; it shares no code with DesktopFollow, only the interfaces. link: StateFlow(paired, name, follow, syncing) from DesktopLink.paired, the stored name and Prefs.DesktopFollow. find() = DesktopLink.find. pair(host, code, foundName) = the proving question and DesktopLink.keep of pairDesktop (main-3 §1.13); failure = Outcome.Failed with desktopTrouble's text; on success link.paired turns true and DesktopFollow starts by itself. unpair = DesktopLink's and FavoriteLink's stores forgotten, link.paired false. setFollow writes Prefs.DesktopFollow (no toast). syncLibrary = syncDesktop steps 1-7 behind the desktopSyncing guard, returning the toast text as Outcome.Done or the reason as Failed, then c.library.invalidate(). computerNow() and soloist() answer what the device menu shows (main-3 §1.14). takeFromDesktop / sendToDesktop / playOnSoloist(deviceId) per main-3 §1.15 on c.scopes.app with their toasts through Messages (desktopTrouble / desktopWhy mapping, sendToDesktop's resume of the phone after a failure). Uses c.library for favorites and c.engine.library where the engine wants a Library. Cut out of data-playback because the two together were more than one sitting.
