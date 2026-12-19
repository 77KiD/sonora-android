# Work package `desktop-link`: Computer link dialogs and the playback device menu

Kind: screen package.
Working copy: `/home/user/kt-work/s-b` (branch `kt/s-b`).

Built before you and present in the working copy: the whole foundation (contracts, data layer, shared components, shell). Other screen packages may or may not be there; you never refer to their code (rule R9).

## Files you own

Paths under `app/src/main/kotlin/`. The directories these files are in (`ui/<dir>/`, `state/<dir>/`, `data/<dir>/`) are wholly yours: you may add more files inside them. The files listed must exist.

- `org/sonora/personal/ui/desktop/DesktopFeature.kt`
- `org/sonora/personal/ui/desktop/DesktopDialogs.kt`
- `org/sonora/personal/ui/desktop/DeviceMenu.kt`
- `org/sonora/personal/state/desktop/DesktopViewModels.kt`
- `org/sonora/personal/data/desktop/DeviceMenuRepository.kt`

## Covers

- main-3 §1.13 (offer, pairing dialog, link actions, sync toast), §1.14
- main-3 index: offerDesktop, switchFollowing, syncDesktop (toasts), desktopActions, pairDesktop, deviceMenu, deviceRow, chosen

## Brief

`@Keep object DesktopFeature` offers Overlay.DeviceMenu(anchor) and Overlay.DesktopActions, and a Background that runs offerDesktop once per activity creation: skipped when paired or Prefs.DesktopNever, DesktopRepository.find(), then the offer dialog (Link -> pairing dialog; Not now / Never as the spec says). Pairing dialog: host and code fields, the note that changes when a computer is found (host filled only while empty), Pair button that stays open, disabled while DesktopRepository.pair runs, toasts from its Outcome. DesktopActions: pairing dialog when not paired, else ChoiceDialog: playback sync on / off (DesktopRepository.setFollow + the two toasts), sync favorites and history (toast desktop_syncing, then the Outcome's text, long), unpair (unpair + toast). DeviceMenu: the pairing dialog when not paired, else a DropMenu 272dp wide with the heading R.string.playback_device, phone row, computer row, Soloist row (only for a Spotify song with the Web API ready), rule, cast row (only when the phone's song can be cast: Overlay.CastTo(song, list = playback.state.value.queue.tracks)), link row (Overlay.DesktopActions); details filled from computerNow() and soloist() after it opens; a sounding row is marked chosen and never unmarked. Taps: phone row = nothing while the phone sounds, else takeFromDesktop() when the computer sounds or the phone has no song, else playback.togglePhone(); computer row = sendToDesktop() when the computer is silent and the phone has a song; Soloist row = playOnSoloist(null). The work is DesktopRepository (data-desktop); DeviceMenuRepository (own data file) only answers Casting.can(track) and SpotifyWeb.ready.

## Added by main 0.15.0

The device menu no longer opens the pairing dialog when no computer is paired: it shows this phone, casting and a row that pairs one. `main-6.md` part A and the `deviceMenu` hunk of `/home/user/kt-spec/main-0.15.diff`.
