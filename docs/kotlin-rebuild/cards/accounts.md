# Work package `accounts`: Streaming services page, account menu, service action lists, picture

Kind: screen package.
Working copy: `/home/user/kt-work/s-a` (branch `kt/s-a`).

Built before you and present in the working copy: the whole foundation (contracts, data layer, shared components, shell). Other screen packages may or may not be there; you never refer to their code (rule R9).

## Files you own

Paths under `app/src/main/kotlin/`. The directories these files are in (`ui/<dir>/`, `state/<dir>/`, `data/<dir>/`) are wholly yours: you may add more files inside them. The files listed must exist.

- `org/sonora/personal/ui/accounts/AccountsFeature.kt`
- `org/sonora/personal/ui/accounts/AccountsPage.kt`
- `org/sonora/personal/ui/accounts/AccountMenu.kt`
- `org/sonora/personal/ui/accounts/ServiceActions.kt`
- `org/sonora/personal/state/accounts/AccountsViewModel.kt`
- `org/sonora/personal/data/accounts/SignInRepository.kt`

## Covers

- main-2 §1.22
- main-3 §1.1, §1.2, §1.7-§1.11, §1.19 (the pickers)
- main-4 §1.1.5, §1.14.3
- main-5 §4.6 rows 992, 993, 18
- main-2 index: avatarActions
- main-3 index: accountMenu, accountsPage, serviceCard, spotifyActions, spotifyClient, youtubeActions, serverActions, deezerProfiles, avatarPicked (start of it)
- main-4 index: confirmSignOut, selectYouTubeAccount

## Brief

`@Keep object AccountsFeature` offers Destination.Accounts, Overlay.AccountMenu(anchor) and Overlay.SpotifyClient. AccountMenu: DropMenu under the account key with the signed-in sources (MenuRow, chosen = the filter; tap = LocalActions.selectSource), Manage accounts, Custom picture, Settings. Accounts page (PageScaffold(refresh = false)): profile header, one service card per service (solid when signed in, dashed with 'Sign in' otherwise; sync status from SyncRepository.status), Computer link card (Overlay.DesktopActions), local music card (Overlay.LocalActions), scrobbling entry, notes, the copy-sync-diagnostics button. Action lists as ChoiceDialog under the conditions of main-3 §1.7-§1.10. spotifyActions: devices = Overlay.SpotifyDevices; sync and sign in again only while neither a sync nor the account is busy; sign out; Client ID; with no entry at all the account's status is toasted. youtubeActions: signed out = YouTubeLoginActivity through PlatformBridge.forResult and, on RESULT_OK, AccountsRepository.youtubeSignedIn(); signed in = sync, choose account, sign out. serverActions(kind): signed out = WebLoginActivity through forResult for Apple Music and Deezer (afterwards, whatever the answer, home.forget('applemusic') and home.forget('deezer'); for a web kind that came back signed in, accounts.refresh() and sync.sync(kind)), Overlay.ServerSignIn(kind) for jellyfin / plex / subsonic / tidal; signed in = Use (LocalActions.selectSource(kind) and Destination.Home), sync, choose libraries (Overlay.ChooseLibraries, the listener's own servers only), Control another device (Overlay.PickPlayer() with no song, jellyfin only), Deezer profiles, sign out. confirmSignOut. Every sign-out, a new Client ID and choosing another YouTube channel first call sync.cancel(source); a sign-out and a new Client ID also call playback.stop() when playback.state.value.phoneTrack is from that service, and set the filter back to 'all' when it was that service. selectYouTubeAccount lists and switches inside sync.busyWhile('youtube'), then clears youtube_library, reloads the playlists and syncs. Custom picture dialog: gallery / file through forResult, then AvatarRepository.set, remove. SignInRepository (own data file) holds the engine calls of these actions (Client ID, logout, YouTube identities and cookies, Deezer profiles, MediaServer.forget, clearing the <provider>_library and deezer files, library.synced(source, empty), Offline.drop, SyncDiagnostics.copy) and after each calls library.invalidate(), playlists.reload(), accounts.refresh(), home.forget(source) where the spec calls forgetHome, sync.sync(source) where it syncs.
