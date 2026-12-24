# Work package `lyrics`: Lyrics: loading, view, follow, karaoke, rolling, lyric services dialog

Kind: screen package.
Working copy: `/home/user/kt-work/s-a` (branch `kt/s-a`).

Built before you and present in the working copy: the whole foundation (contracts, data layer, shared components, shell). Other screen packages may or may not be there; you never refer to their code (rule R9).

## Files you own

Paths under `app/src/main/kotlin/`. The directories these files are in (`ui/<dir>/`, `state/<dir>/`, `data/<dir>/`) are wholly yours: you may add more files inside them. The files listed must exist.

- `org/sonora/personal/ui/lyrics/LyricsFeature.kt`
- `org/sonora/personal/ui/lyrics/LyricsView.kt`
- `org/sonora/personal/ui/lyrics/Karaoke.kt`
- `org/sonora/personal/ui/lyrics/LyricServicesDialog.kt`
- `org/sonora/personal/state/lyrics/LyricsViewModel.kt`
- `org/sonora/personal/data/lyrics/LyricsRepository.kt`

## Covers

- main-5 §1.7, §1.8
- main-4 §1.18
- main-1 index: lyricScroll, lyricBox, lyricKey, lyricStarts, lyricSynced, lyricAt, lyricTick
- main-4 index: lyricsChanged, romanized, the look of Faded (N10)
- main-5 index: lyricHeld, lyricAsked, lyricSettle, lyricLeftKey, lyricLeft, loadLyrics, lyricMessage, showLyricLines, centreLyric, lyricDim, followLyrics, lyricTouched, ROLL_HOLD, rollLyrics, chooseLyricServices, lyricWords, lyricFilled, lyricSwept, sungSpan, romanSpan, wordTimes, sweep, unsweep

## Brief

`@Keep object LyricsFeature` offers Slot.Lyrics (placed by the full screen player) and Overlay.LyricServices. LyricsRepository (own data file): loadLyrics' chain (memory LRU of 8, server, file, LyricCache with key formats and the services string byte for byte, native lookup through NativeBridge), in-flight keys, romanized() post-processing (romanization and Traditional conversion by the prefs), immutable LyricsResult(lines with start times, word timings from wordTimes, romanization, credit link, synced flag); lyricsChanged = drop what is held. LyricsViewModel (appViewModel, so lyrics survive closing the player) loads for PlaybackState.track's key and drops stale answers by cancelling. View: messages (loading, none, error), lines sized by lyricScale, dim colour NightDim in the player and palette.muted elsewhere, the sung line found from PlaybackProgress.now() in a withFrameNanos loop only while visible, centring (instant during the settle window, smooth otherwise) when Prefs.LyricFollow, tap-to-seek (Prefs.LyricTap -> PlaybackRepository.seekTo), karaoke fill of the current line as AnnotatedString spans (Prefs.KaraokeLyrics), romanization part at 70 % alpha, untimed lyrics rolling with the song with the 4000 ms hold after a touch and the saved place per song, credit link through LocalActions.openUrl. LyricServices: MultiChoiceDialog over LYRIC_SERVICES / LYRIC_SERVICE_NAMES writing Prefs.LyricServices and dropping held lyrics.

## Added by main 0.15.0

The instrumental breaks of timed lyrics (three springy dots above the line a break leads up to) are yours: `main-6.md` part C, `/home/user/kt-spec/main-0.15.diff` and all of `/home/user/kt-spec/LyricRow.java`.
