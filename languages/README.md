# Sonora language packs

[繁體中文](README.zh-TW.md) · **English**

The phone app carries only six languages (繁體中文, 简体中文, English, 日本語, 한국어 and Español). Every other language is a pack in this folder. The app lists them under **Settings → Language → More languages…** and downloads one from GitHub only when it is picked, so the app itself does not grow with every language added.

These are the sources of the packs. What the app downloads is the copy published to a separate public repository (see "Publishing" below).

## Files

- `index.json`, the list the app reads (each pack's name, its name in English, file name, size, SHA-256 and how much of it is translated), is not kept here. It only repeats what the packs and the English strings say, so `scripts/language-packs.py publish` writes it straight into the public repository, and `python scripts/language-packs.py index` prints what it would write. The app checks a pack's SHA-256 after downloading.
- `<tag>-<language>.json`, such as `de-german.json` or `pt-BR-portuguese-brazil.json`: one language, named after its tag and its name in English (the `ENGLISH` list in `scripts/language-packs.py`), as `{"tag", "name", "strings": {key: text}}`. The keys are the names in `app/src/main/res/values/strings.xml`, and the text is exactly what the screen shows (without Android's escaping). A missing key shows the phone's own language, or English.

## Languages

| Tag | File | Language | In English |
|---|---|---|---|
| `ca` | `ca-catalan.json` | Català | Catalan |
| `cs` | `cs-czech.json` | Čeština | Czech |
| `de` | `de-german.json` | Deutsch | German |
| `fa` | `fa-persian.json` | فارسی | Persian |
| `fr` | `fr-french.json` | Français | French |
| `id` | `id-indonesian.json` | Bahasa Indonesia | Indonesian |
| `it` | `it-italian.json` | Italiano | Italian |
| `pl` | `pl-polish.json` | Polski | Polish |
| `pt-BR` | `pt-BR-portuguese-brazil.json` | Português (Brasil) | Portuguese (Brazil) |
| `pt-PT` | `pt-PT-portuguese-portugal.json` | Português (Portugal) | Portuguese (Portugal) |
| `ru` | `ru-russian.json` | Русский | Russian |
| `sq` | `sq-albanian.json` | Shqip | Albanian |
| `tr` | `tr-turkish.json` | Türkçe | Turkish |
| `uk` | `uk-ukrainian.json` | Українська | Ukrainian |
| `vi` | `vi-vietnamese.json` | Tiếng Việt | Vietnamese |

## Adding or changing a language

1. Add the tag and its English name to `ENGLISH` in `scripts/language-packs.py`, copy an existing pack to the new file name (for example `nl-dutch.json`), change its `tag` and `name`, and translate the values of `strings`, keeping placeholders such as `%1$s`.
2. Run `python scripts/language-packs.py check`: it checks every key and placeholder, and lists what each language still shows in English.
3. Commit the pack. There is nothing else to bring up to date: no index and no count is kept in this repository.
4. Publish: the app reads the packs from the public [sonora-android-languages](https://github.com/77KiD/sonora-android-languages) repository, which was set up while this one was still private. Run `python scripts/language-packs.py publish <folder of that repository>` to copy the packs there byte for byte and write their `index.json` beside them, then commit and push in that folder. Once it is pushed, the app can see it.

When the app gains new strings, packs missing those keys show them in the phone's language or English until they are translated. `python scripts/language-packs.py check` lists what each language is missing.
