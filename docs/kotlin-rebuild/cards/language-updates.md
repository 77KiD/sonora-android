# Work package `language-updates`: Language picker and packs, update check and install

Kind: screen package.
Working copy: `/home/user/kt-work/s-b` (branch `kt/s-b`).

Built before you and present in the working copy: the whole foundation (contracts, data layer, shared components, shell). Other screen packages may or may not be there; you never refer to their code (rule R9).

## Files you own

Paths under `app/src/main/kotlin/`. The directories these files are in (`ui/<dir>/`, `state/<dir>/`, `data/<dir>/`) are wholly yours: you may add more files inside them. The files listed must exist.

- `org/sonora/personal/ui/language/LanguageFeature.kt`
- `org/sonora/personal/ui/language/LanguageDialogs.kt`
- `org/sonora/personal/ui/language/UpdateDialogs.kt`
- `org/sonora/personal/state/language/LanguageViewModel.kt`
- `org/sonora/personal/state/language/UpdateViewModel.kt`
- `org/sonora/personal/data/language/LanguagesRepository.kt`
- `org/sonora/personal/data/language/UpdatesRepository.kt`

## Covers

- main-3 §1.17 (dialogs and pack work), §1.18
- main-3 index: languageActions, deleteLanguages, confirmDelete, languagesAsked, moreLanguages, packActions, installLanguage, removeLanguage, updateAsking, checkUpdate, installUpdate (LANGUAGE_TAGS / LANGUAGE_NAMES come from contracts, languageName from StringsRepository)

## Brief

`@Keep object LanguageFeature` offers Overlay.LanguagePicker and Overlay.UpdateCheck, and a Background that runs checkUpdate(false) once per activity creation (Prefs.UpdateAuto, at most daily by updates/checked, respects updates/later). LanguagePicker: the list of built-in languages (LANGUAGE_TAGS / LANGUAGE_NAMES from contracts, each name shown in itself; the first entry is R.string.language_system) plus installed packs, 'more languages' (packs published on GitHub marked installed / outdated, fetched once at a time), pack actions (install, use, remove), delete list and confirmation; names of tags that are not built in come from StringsRepository.languageName; choosing = StringsRepository.setLanguage and PlatformBridge.recreate() when it says so; after Languages.install / remove call strings.packsChanged() and recreate when the pack is the one in use (fall back to the system language when the used pack is removed). UpdateCheck: checkUpdate(true) with its toasts, the offer dialog (later / install), installUpdate's progress dialog with megabytes, cancel, then the installer. LanguagesRepository and UpdatesRepository (own data files) wrap Languages (installed, available, install, remove, name) and Updates (newer, download with progress and cancel, install, prefs file updates).
