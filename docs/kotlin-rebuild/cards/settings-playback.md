# Work package `settings-playback`: Settings: Playback tab and its choosers, equalizer, audio cache

Kind: screen package.
Working copy: `/home/user/kt-work/s-b` (branch `kt/s-b`).

Built before you and present in the working copy: the whole foundation (contracts, data layer, shared components, shell). Other screen packages may or may not be there; you never refer to their code (rule R9).

## Files you own

Paths under `app/src/main/kotlin/`. The directories these files are in (`ui/<dir>/`, `state/<dir>/`, `data/<dir>/`) are wholly yours: you may add more files inside them. The files listed must exist.

- `org/sonora/personal/ui/playbacksettings/PlaybackSettingsFeature.kt`
- `org/sonora/personal/ui/playbacksettings/PlaybackSettings.kt`
- `org/sonora/personal/ui/playbacksettings/EqualizerDialog.kt`
- `org/sonora/personal/ui/playbacksettings/PlaybackChoosers.kt`
- `org/sonora/personal/state/playbacksettings/PlaybackSettingsViewModel.kt`
- `org/sonora/personal/data/playbacksettings/TuningRepository.kt`

## Covers

- main-4 §1.13, §1.13.1, §1.13.2, §1.13.3, §1.13.4
- main-2 §1.14
- main-4 index: playbackSettings, FORMATS, formatNames, chooseFormat, QUALITIES, QUALITY_LABELS, chooseQuality, EQ_PRESETS, decibels, chooseEqualizer, chooseSleep
- main-2 index: chooseCacheLimit, clearCache

## Brief

`@Keep object PlaybackSettingsFeature` offers Slot.PlaybackSettings: the rows of the Playback tab as a Column of SettingRows (the settings package places it inside its list): sleep timer (ChoiceDialog Off / 15 / 30 / 45 / 60 / 90 -> PlaybackRepository.sleep; the row shows the minutes left from PlaybackState.sleepAt, which the repository reads again shortly after the choice, so the row needs no delayed redraw of its own), keep awake, stream quality (SingleChoiceDialog, Prefs.StreamQuality), server format (Prefs.ServerFormat), equalizer (dialog with switch, preset button, ten band sliders that apply live through Tuning.set; decibels as '%+.1f dB'), video switch (Prefs.ShowVideo), SponsorBlock, storage group: Wi-Fi-only downloads (Prefs.DownloadWifi; this is the only place that switch exists), audio cache size (chooseCacheLimit, Prefs.CacheLimit) and clear cache (confirmation). TuningRepository (own data file) wraps Tuning (available, gains, presets, set) and the audio cache calls.
