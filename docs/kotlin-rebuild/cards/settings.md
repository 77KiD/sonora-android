# Work package `settings`: Settings page: frame, General, Appearance and Lyrics tabs

Kind: screen package.
Working copy: `/home/user/kt-work/s-a` (branch `kt/s-a`).

Built before you and present in the working copy: the whole foundation (contracts, data layer, shared components, shell). Other screen packages may or may not be there; you never refer to their code (rule R9).

## Files you own

Paths under `app/src/main/kotlin/`. The directories these files are in (`ui/<dir>/`, `state/<dir>/`, `data/<dir>/`) are wholly yours: you may add more files inside them. The files listed must exist.

- `org/sonora/personal/ui/settings/SettingsFeature.kt`
- `org/sonora/personal/ui/settings/SettingsPage.kt`
- `org/sonora/personal/ui/settings/GeneralSettings.kt`
- `org/sonora/personal/ui/settings/AppearanceSettings.kt`
- `org/sonora/personal/ui/settings/LyricSettings.kt`
- `org/sonora/personal/state/settings/SettingsViewModel.kt`
- `org/sonora/personal/data/settings/AboutRepository.kt`
- `org/sonora/personal/data/settings/GeneralFactsRepository.kt`

## Covers

- main-4 §1.7, §1.8, §1.9.2, §1.12, §1.13.5, §1.13.6
- main-4 index: SETTING_TABS, SETTING_TAB_LABELS, SETTING_TAB_GLYPHS, settingsTab, settingsPage, generalSettings, LICENSE_URL, SOURCE_URL, PORT_URL, CONTRIBUTORS_URL, AI_URL, THEMES_URL, TEAM, appearanceSettings, lyricSettings, SCRIPTS, SCRIPT_NAMES, scriptSummary, chooseScripts, setLyricScale, setWaveLive
- main-5 index: lyricServiceSummary
- main-5 §4.7 (the microphone answer: MICROPHONE branch of onRequestPermissionsResult)

## Brief

`@Keep object SettingsFeature` offers Destination.Settings (PageScaffold(refresh = false)). Frame: title, tab strip (ids, labels, glyphs of SETTING_TABS; the chosen tab in an appViewModel), the tab's rows built with the SettingRow family. General, in the order of main-4 §1.8: the services row with ServiceMarks (opens Accounts); music folder (value = the count of the library's local songs; Overlay.LocalActions); scrobbling (value = the names of the linked services from scrobbleName joined with ' · ', or R.string.scrobble_not_connected; Destination.Scrobbling); language (value = StringsRepository.languageName(language()); Overlay.LanguagePicker); open on startup (Segmented, Prefs.StartPage); the audio capture switch (shown on only when Prefs.WaveLive is set AND the RECORD_AUDIO permission is granted; turning it on without the permission asks PlatformBridge.permission(RECORD_AUDIO), stores the answer in Prefs.WaveLive and toasts R.string.wave_live_denied on a refusal); the about block, the version row = Overlay.UpdateCheck, the update switches (Prefs.UpdateAuto, UpdatePreview), the project links (LocalActions.openUrl), the copy-sync-diagnostics row (the same row exists on the accounts page), the team line with its avatars through UrlArtwork. Appearance: FeatureSlot ThemeStrip, the sideways layout switches (Prefs.SideOpen, QueueOpen), backdrop, visualizer, idle controls, default view (Prefs.WideMode). Lyrics: follow, tap, karaoke, services row (lyricServiceSummary; Overlay.LyricServices), size Stepper (70..150 in steps of 10), romanization switch and chooseScripts (MultiChoiceDialog), Traditional switch (traditionalLyrics default), source note. The Playback tab is the slot Slot.PlaybackSettings. Switches read prefs with Pref.collect and write through SettingsRepository. Own data files: AboutRepository gives the installed version text; GeneralFactsRepository answers Scrobbler.linked per service and copies the diagnostics (SyncDiagnostics.copy).
