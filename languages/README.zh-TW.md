# Sonora 語言包

**繁體中文** · [English](README.md)

手機版只內建 6 種語言（繁體中文、简体中文、English、日本語、한국어、Español）。其他語言是這個資料夾裡的語言包：使用者在 App 的「設定 → 語言 → 更多語言…」看到清單，選了才從 GitHub 下載，所以 App 本身不會因為語言變多而變大。

這裡是語言包的原稿；App 實際下載的是發佈到另一個公開 repo 的那一份（見下方「發佈」）。

## 檔案

- `index.json`：App 讀的清單，記錄每個語言包的名稱、英文名稱、檔名、大小與 SHA-256。App 下載後會核對 SHA-256。
- `<tag>-<語言>.json`，例如 `de-german.json`、`pt-BR-portuguese-brazil.json`：一個語言，以代碼加上英文語言名命名（對照表是 `scripts/language-packs.py` 的 `ENGLISH`），格式是 `{"tag", "name", "strings": {鍵: 文字}}`。鍵是 `app/src/main/res/values/strings.xml` 裡的名稱，文字就是畫面上顯示的樣子（不用 Android 的跳脫寫法）。缺的鍵會改顯示手機本身的語言或英文。

## 語言

| 代碼 | 檔名 | 語言 | 中文名稱 | 已翻譯 |
|---|---|---|---|---|
| `ca` | `ca-catalan.json` | Català | 加泰隆尼亞語 | 558 / 558 |
| `cs` | `cs-czech.json` | Čeština | 捷克語 | 558 / 558 |
| `de` | `de-german.json` | Deutsch | 德語 | 558 / 558 |
| `fa` | `fa-persian.json` | فارسی | 波斯語 | 558 / 558 |
| `fr` | `fr-french.json` | Français | 法語 | 558 / 558 |
| `id` | `id-indonesian.json` | Bahasa Indonesia | 印尼語 | 558 / 558 |
| `it` | `it-italian.json` | Italiano | 義大利語 | 558 / 558 |
| `pl` | `pl-polish.json` | Polski | 波蘭語 | 558 / 558 |
| `pt-BR` | `pt-BR-portuguese-brazil.json` | Português (Brasil) | 葡萄牙語（巴西） | 558 / 558 |
| `pt-PT` | `pt-PT-portuguese-portugal.json` | Português (Portugal) | 葡萄牙語（葡萄牙） | 558 / 558 |
| `ru` | `ru-russian.json` | Русский | 俄語 | 558 / 558 |
| `sq` | `sq-albanian.json` | Shqip | 阿爾巴尼亞語 | 558 / 558 |
| `tr` | `tr-turkish.json` | Türkçe | 土耳其語 | 558 / 558 |
| `uk` | `uk-ukrainian.json` | Українська | 烏克蘭語 | 558 / 558 |
| `vi` | `vi-vietnamese.json` | Tiếng Việt | 越南語 | 558 / 558 |

## 新增或修改語言

1. 在 `scripts/language-packs.py` 的 `ENGLISH` 加上新的代碼與英文名稱，複製一個現有的語言包並改成新檔名（例如 `nl-dutch.json`），改掉 `tag` 與 `name`，翻譯 `strings` 的值，`%1$s` 這類佔位符要保留。
2. 執行 `python scripts/language-packs.py index`：檢查每個鍵與佔位符，並重寫 `index.json`。
3. 把語言包和 `index.json` 一起提交。
4. 發佈：App 從公開的 [sonora-android-languages](https://github.com/77KiD/sonora-android-languages) 讀取語言包，那是這個 repo 還是私人時另外建立的。執行 `python scripts/language-packs.py publish <那個 repo 的資料夾>`，把語言包與 `index.json` 原樣複製過去，再到那個資料夾提交並推送。推送之後，App 就看得到。

App 新增字串時，語言包缺的那幾個鍵會先顯示手機的語言或英文，直到補上翻譯；`python scripts/language-packs.py check` 會列出每個語言缺哪些。
