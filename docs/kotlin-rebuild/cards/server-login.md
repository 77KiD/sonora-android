# Work package `server-login`: Server and Tidal sign-in dialogs, choose libraries

Kind: screen package.
Working copy: `/home/user/kt-work/s-b` (branch `kt/s-b`).

Built before you and present in the working copy: the whole foundation (contracts, data layer, shared components, shell). Other screen packages may or may not be there; you never refer to their code (rule R9).

## Files you own

Paths under `app/src/main/kotlin/`. The directories these files are in (`ui/<dir>/`, `state/<dir>/`, `data/<dir>/`) are wholly yours: you may add more files inside them. The files listed must exist.

- `org/sonora/personal/ui/servers/ServersFeature.kt`
- `org/sonora/personal/ui/servers/ServerLoginDialog.kt`
- `org/sonora/personal/ui/servers/PlexLoginDialog.kt`
- `org/sonora/personal/ui/servers/TidalLoginDialog.kt`
- `org/sonora/personal/ui/servers/ChooseLibrariesDialog.kt`
- `org/sonora/personal/state/servers/ServerLoginViewModels.kt`
- `org/sonora/personal/data/servers/ServerLoginRepository.kt`

## Covers

- main-4 §1.2, §1.3, §1.4, §1.5
- main-4 index: chooseLibraries, plexLogin, plexUse, serverLogin, tidalLogin

## Brief

`@Keep object ServersFeature` offers Overlay.ServerSignIn(kind) and Overlay.ChooseLibraries(kind). ServerSignIn picks the dialog by kind as serverActions did: the address / user / password form (FormField, button that does not close by itself, busy state, error toasts) for jellyfin, subsonic and manual plex; the Plex browser sign-in (pin, 'Open Plex', polling, pick a server, plexUse); the Tidal device-code dialog (code shown, 'Open Tidal', polling). Polling loops are coroutines of the dialog's ViewModel and stop when it is dismissed (this replaces the threads sonora-plex-sign-in and sonora-tidal-sign-in). ChooseLibraries: loads the server's libraries, MultiChoiceDialog, saves and resyncs. ServerLoginRepository (own data file) wraps the MediaServer calls; on success it calls accounts.refresh() and sync.sync(kind).
