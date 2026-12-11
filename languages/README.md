# Sonora language packs

[繁體中文](README.zh-TW.md) · **English**

The phone app carries only six languages (繁體中文, 简体中文, English, 日本語, 한국어 and Español). Every other language is a pack in this folder. The app lists them under **Settings → Language → More languages…** and downloads one from GitHub only when it is picked, so the app itself does not grow with every language added.

These are the sources of the packs. What the app downloads is the copy published to a separate public repository (see "Publishing" below).

## Files

- `index.json`: the list the app reads, with each pack's name, file name, size and SHA-256. The app checks the SHA-256 after downloading.
- `<tag>.json`: one language, as `{"tag", "name", "strings": {key: text}}`. The keys are the names in `app/src/main/res/values/strings.xml`, and the text is exactly what the screen shows (without Android's escaping). A missing key shows the phone's own language, or English.

## Adding or changing a language

1. Copy an existing pack to the new tag (for example `nl.json`) and translate the values of `strings`, keeping placeholders such as `%1$s`.
2. Run `python scripts/language-packs.py index`: it checks every key and placeholder and rewrites `index.json`.
3. Commit the pack together with `index.json`.
4. Publish: the app reads the packs from the public [sonora-android-languages](https://github.com/77KiD/sonora-android-languages) repository, which was set up while this one was still private. Run `python scripts/language-packs.py publish <folder of that repository>` to copy the packs and `index.json` there byte for byte, then commit and push in that folder. Once it is pushed, the app can see it.

When the app gains new strings, packs missing those keys show them in the phone's language or English until they are translated. `python scripts/language-packs.py check` lists what each language is missing.
