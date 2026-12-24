# Work package `casting`: Other players: Jellyfin remote, Google Cast, Spotify Connect devices

Kind: screen package.
Working copy: `/home/user/kt-work/s-a` (branch `kt/s-a`).

Built before you and present in the working copy: the whole foundation (contracts, data layer, shared components, shell). Other screen packages may or may not be there; you never refer to their code (rule R9).

## Files you own

Paths under `app/src/main/kotlin/`. The directories these files are in (`ui/<dir>/`, `state/<dir>/`, `data/<dir>/`) are wholly yours: you may add more files inside them. The files listed must exist.

- `org/sonora/personal/ui/casting/CastingFeature.kt`
- `org/sonora/personal/ui/casting/CastDialogs.kt`
- `org/sonora/personal/ui/casting/JellyfinRemote.kt`
- `org/sonora/personal/ui/casting/SpotifyDevicesDialog.kt`
- `org/sonora/personal/state/casting/CastingViewModels.kt`
- `org/sonora/personal/data/casting/CastRepository.kt`
- `org/sonora/personal/data/casting/RemotePlayersRepository.kt`
- `org/sonora/personal/data/casting/SpotifyDevicesRepository.kt`

## Covers

- main-2 §1.11, §1.12, §1.17
- main-2 index: pickPlayer, remotePanel, cast, castSend, castPanel, spotifyDevices

## Brief

`@Keep object CastingFeature` offers Overlay.PickPlayer(track?, list), CastTo(track, list), CastControls, SpotifyDevices. PickPlayer: status line R.string.loading, then the Jellyfin server's other players (toasts server_failed / remote_none). With track == null ('Control another device' of the Jellyfin account actions) the dialog is titled R.string.remote_players and picking a player only opens its remote. Otherwise it is titled R.string.remote_play_on, and the song with the jellyfin songs after it in `list`, at most 100 (the song alone when it is not in the list), is sent with MediaServer.remotePlay; toast remote_sent, then the remote opens. The remote-control dialog refreshes every 5000 ms and 900 ms after a key, as delay loops in the dialog's ViewModel. CastTo: device picker (Casting.begin / devices / connect, discovery polling 1500 / 2000 ms), or send at once when connected. castSend takes the song and, from its place in `list`, at most 50 songs that Casting.can and that are not stations (a station, or a song that is not in the list, goes alone), resolves the stream addresses, loads the queue on the device, calls playback.pausePhone(), toasts cast_sent (short) and opens the controls. CastControls: the remote dialog with its 700 ms refresh. SpotifyDevices: the Connect devices list, transfer, volume, and the Soloist entry that calls DesktopRepository.playOnSoloist(id). All engine calls (Casting, MediaServer remote sessions, SpotifyWeb devices) live in the three own repositories under data/casting; timers end when the dialog's ViewModel is cleared; toasts through Messages with the spec's strings.
