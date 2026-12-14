# Work package `data-core`: Data layer core: settings, texts, theme, pictures, messages, avatar, pins, platform bridge

Kind: foundation.
Working copy: `/home/user/kt-work/f-data` (branch `kt/f-data`).

Built before you and present in the working copy: contracts.

## Files you own

Paths under `app/src/main/kotlin/`. You may add more files inside directories that are wholly yours (a screen package owns its `ui/<dir>/`, `state/<dir>/`, `data/<dir>/`).

- `org/sonora/personal/data/core/Engine.kt`
- `org/sonora/personal/data/core/PrefsSettingsRepository.kt`
- `org/sonora/personal/data/core/EngineThemeRepository.kt`
- `org/sonora/personal/data/core/EngineStringsRepository.kt`
- `org/sonora/personal/data/core/EngineArtworkLoader.kt`
- `org/sonora/personal/data/core/MessageBus.kt`
- `org/sonora/personal/data/core/FileAvatarRepository.kt`
- `org/sonora/personal/data/core/PrefsPinsRepository.kt`
- `org/sonora/personal/data/core/ActivityBridge.kt`

## Covers

- architecture.md §5.5 (Messages, SettingsRepository, StringsRepository with languageName, ThemeRepository with isLink, ArtworkLoader, AvatarRepository, PinsRepository), §5.6 (EngineHandles, mapping helpers), §5.11 (with rationale), §6.1 item 1, §6.3, §6.4
- main-1 index: palette, searchNotice, notice (state), io / main replaced (N2)
- main-2 index: why, avatarPicture, avatarRead, avatarFile, avatar, avatarChanged
- main-3 §1.17 data half, §1.19; index: avatarPicked, language(), languageName, setLanguage, words
- main-4 §1.9.1, §1.17 (store); index: view(), themeId, applyPalette (palette half), pins(), pinned, pinTitle, pinFor
- main-5 index: toast (Messages)

## Brief

Implement, each as `internal class X(private val c: Container)` reading other repositories lazily: PrefsSettingsRepository (file "view"; typed by the default's type; one StateFlow per key fed by OnSharedPreferenceChangeListener); EngineStringsRepository plus `class PackedResources` (wraps Languages.Holder) and `fun languageContext(base)` (createConfigurationContext below API 33) per main-3 §1.17 and architecture §6.3, with language() / setLanguage (LocaleManager from 33, pref view/language always written) and languageName(tag) exactly as the old languageName did: a built-in name from LANGUAGE_TAGS / LANGUAGE_NAMES (case ignored), else Languages.name, else Languages.tagFor for another spelling of the tag, else the built-in language of the same tongue with the two kinds of Chinese parted by script Hant or country TW / HK / MO, else R.string.language_system; EngineThemeRepository (Themes.palette + Themes.light -> paletteOf; choose, refresh; isLink = Themes.isLink); EngineArtworkLoader (Artwork.load / url with an own 3-thread executor, clear, bitmap, trim); MessageBus (toasts SharedFlow replay 0, buffer 16, DROP_OLDEST; notice StateFlow); FileAvatarRepository (filesDir/avatar.jpg, centre crop 256x256, main-3 §1.19); PrefsPinsRepository (view/pins JSON, legacy favorites pins skipped, toggle rule of main-4 §1.17.2 without the toast); ActivityBridge : PlatformBridge over ActivityResultRegistry with fixed keys, one pending request per kind kept in the process-wide bridge so it survives a recreation, withActivity, start, recreate, granted, and rationale = shouldShowRequestPermissionRationale on the attached activity (false when none is attached). Engine.kt holds EngineHandles and Container.engine, playlistOf / Playlist.card / tracksOf / sectionOf / feedOf and why() exactly as §5.6 declares. Formats of §7 stay byte for byte.
