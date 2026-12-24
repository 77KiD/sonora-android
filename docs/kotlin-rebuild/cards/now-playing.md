# Work package `now-playing`: Full screen player: layouts, three views, idle hiding, backdrop, wave

Kind: screen package.
Working copy: `/home/user/kt-work/s-a` (branch `kt/s-a`).

Built before you and present in the working copy: the whole foundation (contracts, data layer, shared components, shell). Other screen packages may or may not be there; you never refer to their code (rule R9).

## Files you own

Paths under `app/src/main/kotlin/`. The directories these files are in (`ui/<dir>/`, `state/<dir>/`, `data/<dir>/`) are wholly yours: you may add more files inside them. The files listed must exist.

- `org/sonora/personal/ui/nowplaying/NowPlayingFeature.kt`
- `org/sonora/personal/ui/nowplaying/NowPlayingScreen.kt`
- `org/sonora/personal/ui/nowplaying/PlayerLayouts.kt`
- `org/sonora/personal/ui/nowplaying/PlayerControls.kt`
- `org/sonora/personal/ui/nowplaying/Backdrop.kt`
- `org/sonora/personal/ui/nowplaying/Wave.kt`
- `org/sonora/personal/state/nowplaying/NowPlayingViewModel.kt`
- `org/sonora/personal/data/nowplaying/PlayerLookRepository.kt`

## Covers

- main-5 §1.3 (what the player does when it opens and closes), §1.4, §1.5
- main-5 index: wide, wideBackdrop, wideCover, wideTitle, wideArtist, wideFrom, wideTo, wideSeek, wideHeart, wideToggle, wideShuffle, wideRepeat, wideShrink, wideControls, wideSwitch, wideQueue, wideDevice, wideRight, wideQueueScroll, wideWave, wideGroup, head, headCover, headTitle, headArtist, wideModes, accent, wideIdle, IDLE_GROW, wideHidden, awaitIdle, showWide, hideWide, clearPlayer, startPlayer, buildPlayer, drawWideMode, setWideIdle x2, updateWide, paintWide, waveFailedShown, waveLive, applyWaveLive, waveFailed

## Brief

`@Keep object NowPlayingFeature` offers Slot.NowPlaying: the whole full screen player, placed by the shell over everything while NavState.playerOpen; wrap it in NightTheme. Two assemblies by LocalWindowLayout.landscape exactly as buildPlayer(upright) lays them out (heading, cover group, title with basicMarquee, artist line, seek bar and time labels from PlaybackProgress, keys through PlaybackRepository, where the play key first calls LocalActions.requestNotificationPermission() and then toggle(); heart, device key while desktop.link.paired = Overlay.DeviceMenu, shrink key = navigator.closePlayer, view switch). Three views by Prefs.WideMode (cover, lyrics = FeatureSlot Lyrics, queue = QueueList(highlight = the accent)); the switch writes the pref. Idle hiding of the cover view's controls after 5 s (Prefs.IdleHide), fade and the 1.12 cover growth, any touch brings them back. Backdrop: blurred cover and accent colour computed off the main thread from ArtworkLoader.bitmap (Prefs.Backdrop), kept for the song's key; the accent tints the seek bar, the heart, the active shuffle / repeat glyphs, the wave and the queue's playing row. Wave: the engine's WaveView through AndroidView, made and steered by PlayerLookRepository (own data file: creates the view, setColor / setPlaying / setLive / setOnFailure, and the blur and accent maths); Prefs.Wave; live only while Prefs.WaveLive is set and PlatformBridge.granted(RECORD_AUDIO); the failure toast R.string.wave_live_failed once, armed again whenever Prefs.WaveLive changes. Keep-awake while playing (Prefs.KeepAwake), video visibility reporting as the spec says. Closes itself when there is no song. The system bars are the shell's business (hidden whenever the window is sideways, never upright): upright the player draws under the transparent bars and keeps clear of them with its own insets, sideways it keeps clear of the cut-out only (main-5 §1.4). This is the largest screen package; nothing else belongs in it.

## Added by main 0.15.0

The device button of the full screen player (`wideDevice`) is now always drawn, paired or not: `main-6.md` part A.
