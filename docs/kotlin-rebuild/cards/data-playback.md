# Work package `data-playback`: Data layer: the one playback repository, follow mode, the Spotify app retry

Kind: foundation.
Working copy: `/home/user/kt-work/f-data` (branch `kt/f-data`).

Built before you and present in the working copy: contracts, data-core, data-library.

## Files you own

Paths under `app/src/main/kotlin/`. You may add more files inside directories that are wholly yours (a screen package owns its `ui/<dir>/`, `state/<dir>/`, `data/<dir>/`).

- `org/sonora/personal/data/playback/EnginePlaybackRepository.kt`
- `org/sonora/personal/data/playback/ServiceWatch.kt`
- `org/sonora/personal/data/playback/DesktopFollow.kt`

## Covers

- architecture.md §5.3, §5.5 PlaybackRepository, §6.5
- main-1 §1.17; index: lastPosition, lastPositionAt, updates, registerUpdates, spotifyRetry, spotifyRetryIndex, spotifyOpened, openSpotify
- main-3 §1.16; index: desktopWait, follow, followPlaying, followShuffle, followLiked, followBusy, followKnown, computerPlayed, phoneSounded, followRepeat, followLost, followTicks, followPosition, followAt, followDuration, sounding, following, nowTrack, nowPlays, nowLoading, nowShuffle, nowRepeat, nowDuration, nowPosition, control, act, seekNow, followTick, startFollowing, stopFollowing, followAgain, askComputer, followed, awaitDesktop, favoritesMoved, leaveDesktop
- main-5 §1.6 (what a tap on a queue row does: queueRow), §3 PlaybackService, §4.1 (watched, playerAway), §4.9; index: toggleFavoriteNow
- the direct PlaybackService calls of the old file: command stop / pause / toggle, holding, sleep and the read of sleepAt, preview && WebAccount.is

## Brief

Build PlaybackRepository exactly as architecture §6.5 describes. ServiceWatch: the UPDATE receiver on the application context (RECEIVER_NOT_EXPORTED from API 33, else permission packageName + ".INTERNAL"), snapshot of PlaybackService statics and queue() / index() / played() per broadcast, error extra (R.string.spotify_open_app -> openSpotify with its retry queue, 60 s guard, toasts and the 2500 ms retry on the next uiResumed, main-1 §1.17; other ids -> Messages.toast), watched true/false on uiStarted / uiStopped, playerAway(false/true) on uiResumed / uiPaused. DesktopFollow: every field and rule of main-3 §1.16 (500 ms delay loop only while in front, sync on and paired; divisors; askComputer one at a time; followed() steps 1-8). It meets the desktop repository only through interfaces: it collects c.desktop.link and settings.flow(Prefs.DesktopFollow). In front and paired = awaitDesktop() (counters reset, the waiting connection opened; a push from the computer calls c.desktop.takeFromDesktop(), a favourites message runs FavoriteLink.sync and then c.library.invalidate()); leaving the front or the end of the pairing = leaveDesktop(); sync switched off = the loop stops and the computer's song is dropped. EnginePlaybackRepository merges both into PlaybackState by the now* rules (preview = PlaybackService.preview && WebAccount.is(track.source)), emits `state` only on a real change (queue compared by keys and index) and `progress` on every reading; toggle / next / previous / toggleShuffle / cycleRepeat are control(action), seekTo is seekNow, toggleFavorite is toggleFavoriteNow; play, radio and enqueue are the plain service calls (no sign-in check, no permission request: those are AppActions'); playQueued(track, index) is the click of queueRow: a Spotify row while c.accounts.signedIn("spotify") is false toasts R.string.login and returns false, else the song is looked up in the live queue (at index if the key still matches, else the first row with that key), PlaybackService.play(live, to), true; stop / pausePhone (only when the phone plays or loads) / togglePhone = PlaybackService.command; holding = PlaybackService.holding; sleep(minutes) = PlaybackService.sleep and a second read of sleepAt about 200 ms later; playSearch (AutoService.playSearch); videoView / videoSeen / videoMode. This package and data-desktop are the only ones that may name PlaybackService.
