# Sonora 語言包 / Language packs

手機版只內建 6 種語言（繁體中文、简体中文、English、日本語、한국어、Español）。其他語言是這個資料夾裡的語言包，
使用者在 App 的「設定 → 語言 → 更多語言…」看到清單，選了才從 GitHub 下載，所以 App 本身不會因為語言變多而變大。
這裡是語言包的原稿；App 實際下載的是發佈到公開 repo 的那一份（見下方「發佈」）。

The app carries six languages. Every other one is a pack in this folder, listed in the app under
Settings → Language → More languages… and downloaded from GitHub only when picked.

## 檔案 / Files

- `index.json`：App 讀的清單，每個語言包的名稱、檔名、大小與 SHA-256。App 下載後會核對 SHA-256。
- `<tag>.json`：一個語言，`{"tag", "name", "strings": {鍵: 文字}}`。鍵是 `app/src/main/res/values/strings.xml`
  裡的名稱，文字就是畫面上顯示的樣子（不用 Android 的跳脫寫法）。缺的鍵會顯示英文。

## 新增或修改語言 / Adding or changing a language

1. 複製一個現有的語言包改成新的 tag（例如 `nl.json`），翻譯 `strings` 的值，`%1$s` 這類佔位符要保留。
2. 執行 `python scripts/language-packs.py index`：檢查每個鍵與佔位符，並重寫 `index.json`。
3. 把語言包和 `index.json` 一起提交。
4. 發佈：這個 repo 是私人的，App 讀不到這裡的檔案，所以語言包另外放在公開的
   [sonora-android-languages](https://github.com/77KiD/sonora-android-languages)。執行
   `python scripts/language-packs.py publish <那個 repo 的資料夾>` 把語言包與 `index.json` 原樣複製過去，
   再到那個資料夾提交並推送。推送之後，App 就看得到。

The app reads the packs from the public repository above, because this one is private. `publish` copies them there
byte for byte; commit and push in that checkout to release them.

App 新增字串時，語言包缺那幾個鍵會先顯示英文；`python scripts/language-packs.py check` 會列出每個語言缺哪些。
