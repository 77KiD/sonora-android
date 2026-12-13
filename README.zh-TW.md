<div align="center">

<img src="docs/icon.svg" width="88" alt="">

<h1>Sonora Android</h1>

<p><b>把所有音樂服務放進同一個播放器。</b><br>
桌面版 <a href="https://github.com/sonorahq/sonora">Sonora</a> 的非官方 Android 移植版，以側載安裝。</p>

<p><a href="https://github.com/77KiD/sonora-android-languages/releases/latest"><img alt="Release" src="https://img.shields.io/github/v/release/77KiD/sonora-android-languages?label=release&color=e8384f"></a> <img alt="Android 8.0+" src="https://img.shields.io/badge/Android-8.0%2B-3ddc84?logo=android&logoColor=white"> <a href="COPYING"><img alt="GPL-3.0-or-later" src="https://img.shields.io/badge/license-GPL--3.0--or--later-blue"></a></p>

<p><b>繁體中文</b> · <a href="README.md">English</a></p>

<p><a href="https://github.com/77KiD/sonora-android-languages/releases/latest"><b>下載 APK</b></a> · <a href="#安裝">安裝</a> · <a href="#電腦版額外功能">電腦版額外功能</a> · <a href="#建置">建置</a> · <a href="languages/README.zh-TW.md">語言包</a></p>

</div>

<p align="center">
  <img src="docs/screenshots/zh-TW/home.webp" width="230" alt="首頁：各服務自己的推薦">
  <img src="docs/screenshots/zh-TW/now-playing.webp" width="230" alt="正在播放">
  <img src="docs/screenshots/zh-TW/lyrics.webp" width="230" alt="同步歌詞與羅馬拼音">
</p>

YouTube Music、Spotify、TIDAL、Apple Music、Deezer、自己的 Jellyfin／Plex／Subsonic 伺服器、手機裡的檔案與網路電台，全都在同一個 App 裡，共用同一個媒體庫、佇列、歌詞與等化器。

> **沒有廣告，也不追蹤。** App 沒有內建任何分析或追蹤套件，登入資料只留在手機上。

## 特色

- **多來源、一個媒體庫**：八類來源的歌曲、專輯、藝人與播放清單放在一起，也可以只看其中一個服務。
- **服務自己的首頁**：YouTube Music、Spotify、Apple Music 與 Deezer 各有自己的推薦頁，Deezer 另有 Flow 與每日精選。
- **不中斷的播放**：下一首預先備好、無縫接續（Spotify 由官方 App 自己接歌）；串流中斷會從斷點接回；歌曲播完自動接上相似的歌。
- **聽得更好**：10 段等化器、音量正規化、交叉淡化，音質可選到無損與 Hi-Res（依服務與方案）。
- **跟著你走**：背景播放、通知與鎖定畫面控制、桌面小工具、Android Auto、Google Cast，並能和電腦版 Sonora 連結、接續播放。
- **看起來是你的**：深色、淺色與電腦版的主題檔，可從社群主題安裝；介面有 21 種語言。

## 畫面

<details>
<summary>更多畫面</summary>

<p align="center">
  <img src="docs/screenshots/zh-TW/library.webp" width="230" alt="媒體庫">
  <img src="docs/screenshots/zh-TW/search.webp" width="230" alt="搜尋結果">
  <img src="docs/screenshots/zh-TW/browse.webp" width="230" alt="搜尋頁的瀏覽與分類">
</p>
<p align="center">
  <img src="docs/screenshots/zh-TW/accounts.webp" width="230" alt="串流服務與帳號">
  <img src="docs/screenshots/zh-TW/drawer.webp" width="230" alt="側邊選單">
  <img src="docs/screenshots/zh-TW/settings.webp" width="230" alt="設定">
</p>
<p align="center">
  <img src="docs/screenshots/zh-TW/lyrics-settings.webp" width="230" alt="歌詞設定：羅馬拼音與書寫系統">
</p>
<p align="center">
  <img src="docs/screenshots/widget.jpg" width="460" alt="桌面小工具">
</p>

</details>

## 技術

畫面與播放以 Java 撰寫。YouTube Music 的帳號、音樂庫與搜尋沿用原專案的 Rust 程式庫 `ytmusic-rs`，編成原生庫經 JNI 呼叫。Spotify 走公開的 Web API，歌曲由官方 Spotify App 播放。原生庫也帶著桌面版自己的 `music` 與 `logic` crate（在 `native/Cargo.toml` 釘在桌面版的某個 commit），好讓移植版逐步改用桌面版的播放佇列、歌詞與比對程式碼。

版本號由 `app/build.gradle` 決定：以 `versionBase` 為起點，每 10 次提交末位加一。

## 音訊來源

| 來源 | 登入方式 | 播放方式 | 收藏寫回 | 播放清單編輯 | 下載 |
|---|---|---|---|---|---|
| YouTube Music | App 內的 Google 網站 | 純音訊（拿不到串流網址的歌改走 SABR 整首取得），或影片（WebView） | 可（按讚） | 可 | 可 |
| Spotify | 自己的 Client ID，見 [SPOTIFY-SETUP.md](SPOTIFY-SETUP.md) | 手機上的 Spotify App（App Remote） | 可 | 可 | 否 |
| TIDAL | 裝置代碼登入 | 單一 FLAC／AAC 檔，或 Hi-Res 的 DASH 分段 | 可 | 可 | 否 |
| Apple Music | App 內的 Apple 網站 | 完整歌曲經手機本身的 Widevine；不可用時播 30 秒試聽 | 可 | 可 | 否 |
| Deezer | App 內的 Deezer 網站 | 完整歌曲（與電腦版相同，依方案提供 Hi-Res／FLAC／MP3）；方案不提供時改播 30 秒試聽 | 可 | 可 | 否 |
| Jellyfin／Plex／Subsonic | 自己伺服器的帳號（Plex 另可用 PIN） | 原始檔或轉碼 | 可 | 可 | 可 |
| 本機音樂 | 無 | 檔案 | 不適用 | 可（含 M3U 匯入匯出） | 不適用 |
| 網路電台 | 無 | 串流 | 不適用 | 不適用 | 否 |

幾項刻意的限制：

- **Deezer 的音訊**和電腦版一樣由 Sonora 自己取得、解開後播放，只在播放期間暫存於 App 的私有快取，不保存、不能下載。這不是 Deezer 開放給第三方 App 的方式，可能違反其使用條款，也可能隨時失效，請自行評估。
- **Spotify 音訊**受保護，本 App 不解密也不保存，一律交給手機上的官方 Spotify App 播放，設定見 [SPOTIFY-SETUP.md](SPOTIFY-SETUP.md)。曾試過照電腦版的方式自己登入並播放，但 Spotify 拒絕發放音訊金鑰，已退回這個做法，原因見該文件。
- **YouTube 的 SABR**：有些歌 YouTube 不再給串流網址，只能用它的 SABR 協定分段取得。這時 Sonora 照 yt-dlp 的做法只取音軌，先試不需要 PO token 的 TV 與嵌入式播放器用戶端，最後才用登入的帳號；整首下載到 App 的私有空間後再播。
- **YouTube 的音質**：選「高」或「無損」時，登入 YouTube Premium 的帳號會拿到只有 Premium 才有的 256 kbps Opus 串流（沒有 Opus 時是 256 kbps AAC），其他人拿到 160 kbps Opus。Sonora 只在保留原始錄音的串流之間挑選：YouTube 同時列出配音或口述影像音軌、「穩定音量」版本（動態被壓縮，是為說話內容設計的）或環繞聲混音時，只要有原本的立體聲版本就不會選它們。若帳號前三首歌都沒有 Premium 串流，在 App 重新啟動前不會再詢問。
- 播放的若是試聽片段，播放列會標示「試聽片段」。
- 下載只限 YouTube 與自己的伺服器。
- 播放清單編輯是建立、改名、刪除，以及加入或移除歌曲；只有自己建立的清單能改，別人的清單會被服務拒絕。
- Google Cast 只投放自己伺服器的歌曲與網路電台。
- 等化器需要 Android 9 以上；App 本身最低 Android 8.0。
- 交叉淡化與音量正規化只在部分來源有作用。

## 其他功能

背景播放、鎖定畫面與通知控制、桌面小工具、Android Auto、睡眠定時、佇列、隨機與循環、播放歷史、歌詞（Spotify 以外的歌曲取自 LRCLIB、酷狗、網易雲與 YouTube Music；日文、中文、韓文歌曲每行下方附羅馬拼音，和電腦版相同；簡體歌詞可轉成繁體字顯示）、歌曲製作人員、10 段等化器、下一首預載、與電腦版 Sonora [連動](#電腦連動)。

外觀可選跟隨系統、深色或淺色，也能使用電腦版的主題檔：App 內建幾款，其餘可從 [sonorahq.org/themes](https://sonorahq.org/themes) 的安裝連結加入。

介面語言與電腦版相同，共 21 種，字詞依電腦版的語言包；在「設定 → 語言」切換，預設跟隨手機。App 只內建繁中、簡中、英、日、韓、西 6 種，其餘 15 種是語言包，原稿放在 [languages/](languages/)，發佈在公開的 [sonora-android-languages](https://github.com/77KiD/sonora-android-languages)；在「設定 → 語言 → 更多語言…」從那裡下載需要的那一種，App 本身不會變大。

App 會檢查有沒有新版本：開啟時自動檢查（一天最多一次，可在「設定 → 一般 → 更新」關掉），也可以在那裡手動檢查。有新版時會詢問，同意後下載 APK、核對 SHA-256，再交給系統的安裝程式，由系統再問一次才安裝。新版本發佈在 [sonora-android-languages](https://github.com/77KiD/sonora-android-languages)（App 讀取更新的位置；這個 repo 早期是私人的，因此沒有放在這裡）：APK 放在那裡的 GitHub Releases，最新版可從 [Releases](https://github.com/77KiD/sonora-android-languages/releases/latest) 下載，`app/latest.json` 記錄最新版本、APK 位置與雜湊。詢問時會列出這一版的更新內容，下載時會顯示進度，也可以取消。在同一處開啟「預覽版」後，正式發佈前的測試版本也會提供（`app/preview.json`）。發佈方式：提交後用 `build.ps1 -Release` 建置，再執行 `python scripts/publish-release.py <sonora-android-languages 的資料夾> --push`（測試版加上 `--preview`），或交給 [Release 工作流程](#在-github-上建置)全部做完。

「藝人」頁列出目前播放來源的所有藝人；來源包含 YouTube Music 或 Deezer 時，也列出帳號在該服務訂閱或追蹤的藝人，點開是藝人在該服務的頁面。Deezer 帳號收藏的專輯排在它的播放清單之後。各頁面往下拉可以重新讀取：媒體庫的頁面會再同步目前來源，首頁會重新讀取各服務的推薦。

串流中途斷線時會自動再要一次並從中斷處接續，仍失敗才顯示錯誤。收藏與「已聽完」因網路問題沒能告知服務時會先保留，之後再補送。

## 電腦連動

手機和電腦上的 Sonora 在同一個網路時可以連動：在兩台之間接續播放，電腦在播的歌會顯示在手機上、用手機的按鍵控制，手機也能讀取電腦的收藏與最近播放。電腦端要執行加了[電腦版額外功能](#電腦版額外功能)的 Sonora。

<p align="center">
  <img src="docs/screenshots/zh-TW/desktop-lyrics.webp" width="700" alt="電腦版 Sonora：歌詞與羅馬拼音">
</p>
<p align="center">
  <img src="docs/screenshots/zh-TW/devices.webp" width="230" alt="手機跟著電腦播放，並打開播放裝置選單">
  <img src="docs/screenshots/zh-TW/desktop-devices.webp" width="340" alt="電腦版的裝置選單：推到手機播放">
</p>

**配對**

1. 在電腦版開啟「設定 → 播放 → 手機連動」，記下配對碼（還沒有時先按「開始配對」）。Windows 防火牆詢問時，允許 Sonora 使用「私人網路」。

   <img src="docs/screenshots/zh-TW/desktop-link-settings.webp" width="420" alt="電腦版設定的手機連動：配對碼與位址（圖中已遮住）">

2. 手機和電腦連上同一個網路（同一個 Wi-Fi，或電腦連手機的熱點）。手機版 Sonora 開啟時會自動找到電腦並詢問要不要連動；也可以從「串流服務」頁的「電腦連動」卡片開始。
3. 輸入配對碼。手機找不到電腦時，位址可以手動填；電腦版的同一個設定頁會顯示位址，在終端機執行 `sonora link` 也會印出位址和配對碼。配對碼輸錯 5 次會鎖 1 分鐘。

**播放裝置**按鈕在播放器的愛心旁（全螢幕播放器在下方按鈕列的右側），把手機和已配對的電腦列在一起，各自顯示正在播什麼，正在出聲的那台會打勾。選另一台，歌就移過去，從同一個時間點接著播（電腦版的裝置選單也有「推到手機播放」）；手機上正在播的 Spotify 歌曲也能這樣轉到電腦。手機正在播 Spotify 歌曲、且已用自己的 Client ID 登入時，選單還會多一項「電腦上的 Soloist」：Soloist 是電腦版 Sonora 以「Sonora Soloist」為名執行的 Spotify 播放程式，選它會透過 Web API 讓 Soloist 從同一個時間點播放手機這首歌，以及佇列中接在後面的最多 49 首 Spotify 歌曲，再暫停手機，聲音改由電腦發出。Spotify 帳號動作裡的「Spotify Connect 裝置」清單會把 Soloist 排在最前面，點它也是同樣做法，並可調整音量。這需要 Spotify Premium，且電腦上的 Sonora 已開啟並啟用 Soloist；Spotify 是否允許手機喚起閒置中的 Soloist 尚未確認，被拒絕時手機會提示並繼續播放。Google Cast 與「電腦連動」選單排在裝置下方。

**播放同步**讓兩邊保持一致（手機上的 Sonora 開著時）：電腦在播、手機沒出聲時，手機的播放器會顯示電腦那首歌、進度和歌詞（含羅馬拼音），播放、上下首、進度條、收藏、隨機與循環也都改成控制電腦。一邊開始播放，另一邊就會暫停，所以只有一台出聲。電腦暫停後，手機仍顯示它的歌，按播放就由電腦接著播。

**收藏自動同步**：配對後，在任一邊按愛心或取消，另一邊會跟著加入或移除，不用再手動同步。

- 在手機上收藏或取消一首 Spotify 或 YouTube Music 的歌，會立刻告訴電腦；電腦當下連不上時先記著，下次連上再補送。
- 電腦目前使用的服務有歌被收藏或取消時，手機（Sonora 開著時）幾秒內跟著變。
- 手機只會移除「電腦上次還有、現在沒有了」的歌，而且一次最多 10 首。電腦的清單還沒讀完、回傳空白或突然少很多時，手機不會跟著刪。
- 本機音樂和其他服務的歌不會傳到電腦，因為電腦沒辦法播它們。

電腦版的側邊欄有獨立的**收藏**頁，把每個服務的收藏列在一起，也包含手機傳過來、電腦目前沒登入那個服務的歌；點一首別的服務的歌會先切到那個服務再播。手機的「收藏」在側邊選單的「最近播放」下面。

**電腦連動**選單（播放裝置選單最下方，或「串流服務」的卡片）以目前連動的電腦名稱為標題，第一項是**切換電腦**：列出所有已配對的電腦和各自的位址，目前連動的那台打勾，點另一台就改和它連動，下方也能配對另一台。其餘可以開關播放同步、把兩邊既有的收藏與播放紀錄一次合併（只加不刪）、配對另一台電腦，以及取消這台的配對。

**多台電腦**：手機可以和多台電腦配對，每台各用自己的配對碼，其中一台是「目前連動」的電腦，播放同步、遙控和合併收藏都對它。

- 播放裝置選單會列出手機和每一台電腦，各自顯示在播什麼。選一台電腦就改成和它連動；手機有歌時，歌也會移過去。
- 其他已配對的電腦也保持連線：從某台電腦按「推到手機播放」，手機就改和那台連動並接著播；目前連動的電腦沒在播、手機也沒出聲時，另一台開始播放，手機會自動跟過去。
- 收藏變動會告訴每一台已配對的電腦，連不上的那台各自先記著，之後再補送；每台電腦的收藏變動也會傳回手機。
- 同一台電腦換了 IP 位址後再配對一次即可，會依名稱認出是同一台，不會多出一台。取消配對只移除目前連動的那台，其他電腦保留。

## 電腦版額外功能

官方的電腦版 Sonora 沒有和這個手機版連線的功能。[`desktop-extras/`](desktop-extras/) 裡是要加到官方電腦版上的修改，以及安裝它們的腳本：

- 和手機版在區域網路連線（配對碼、「推到手機播放」、把其他裝置上的播放拉回電腦）
- 讓手機讀取電腦的收藏與最近播放、用連結收藏歌曲
- 跨服務的「收藏」頁，以及和手機的收藏自動同步
- 播放有變化時主動通知手機，手機不必每秒詢問一次
- 把手機上正在播的 Spotify 轉到電腦
- 補完電腦版的繁體中文翻譯

Sonora 沒有外掛機制，所以腳本會下載官方原始碼、套上這些修改，再在電腦上建置。在 `desktop-extras` 資料夾執行：

```powershell
powershell -ExecutionPolicy Bypass -File .\install.ps1 -Run
```

需要 Git、Rust 與 Visual Studio Build Tools 的 C++ 工具，第一次建置約 10 到 20 分鐘。完整說明見 [desktop-extras/README.zh-TW.md](desktop-extras/README.zh-TW.md)。

## 安裝

把 `Sonora-Personal-<版本>-release.apk` 傳到手機後覆蓋安裝，不要先解除安裝，舊資料才會保留。之後的版本必須以同一把簽章金鑰簽署才能覆蓋。

快速安裝[Releases](https://github.com/77KiD/sonora-android-languages/releases/latest) 下載

## 儲存

各服務的登入憑證以裝置綁定的 Android Keystore 金鑰（AES-GCM）加密保存。YouTube 的輪替 cookie 由 `ytmusic-rs` 直接管理，放在 App 的 `noBackupFilesDir`，依賴 Android 私有目錄與裝置儲存保護。

## 建置

需要 Java 17、Android SDK 36、NDK、Rust 1.100 與 ARM64 Android target（模擬器另需 x86_64；`native/rust-toolchain.toml` 會讓 rustup 自動安裝），libclang（QuickJS 的 Android bindgen 要用；可設定 `LIBCLANG_PATH` 指向 `libclang.dll` 所在目錄），以及放在 `PATH` 上的 CMake 與 Ninja（桌面版的 sound crate 用它們編譯 libopus）。

```powershell
.\build.ps1 -Release
```

只改 Java 或畫面時可沿用已編譯的原生庫：

```powershell
.\build.ps1 -SkipNative -Release
```

- 不加 `-Release` 是較快的除錯版，輸出 `Sonora-Personal-<版本>.apk`。
- `-Release` 會縮減並最佳化，輸出 `Sonora-Personal-<版本>-release.apk`，需要 `%USERPROFILE%\.sonora-signing` 裡的簽章金鑰；第一次先執行 `scripts\new-signing-key.ps1`。金鑰不屬於這個版本庫。
- 預設只含 ARM64；模擬器用 `-Architectures arm64-v8a,x86_64`。

Linux 與 macOS 用 `build.sh`，做的事相同：`./build.sh` 是除錯版，`./build.sh --release` 是發行版（金鑰在 `~/.sonora-signing` 或 `SONORA_SIGNING` 指定的資料夾，密碼放在 `SONORA_SIGN_PASS`），`--skip-native` 沿用已建好的原生函式庫，`./build.sh --preview` 則建出 **Sonora Preview**：使用自己的套件名稱（`org.sonora.personal.preview`），可以和正式版並存安裝，不會動到正式版。

### 在 GitHub 上建置

`.github/workflows` 裡有兩個工作流程，在 GitHub 上建置 App，不需要在電腦上裝工具：

- **Build pull request**：每個 PR 自動建出 Sonora Preview；也可以在 Actions 分頁手動執行，建置任何分支。APK 在該次執行的 **Artifacts**。
- **Release**：在 Actions 分頁手動執行，建置發行版 APK、簽章，並發佈到 App 檢查更新的位置。選 **stable** 是每支手機都會收到的正式版，選 **preview** 是測試版。

Release 工作流程需要把簽章金鑰放進版本庫的 secrets：在存有金鑰的電腦上執行一次 `scripts\ci-secrets.ps1`（會用到 GitHub CLI）。要發佈的話還需要名為 `PUBLISH_TOKEN` 的 secret：一個對 `sonora-android-languages` 有 **Contents: read and write** 權限的 fine-grained personal access token。沒有它時，簽好的 APK 只會留在 Artifacts。設定好簽章 secrets 後，PR 的測試版也會用同一把金鑰簽章，新的可以直接蓋過舊的安裝。

## 授權

Sonora 與 ytmusic-rs 採 GPL-3.0-or-later，見 `COPYING`。字型與第三方授權位於 `app/src/main/assets/`。`verification/` 內是早期版本（0.3、0.4）的驗證紀錄，不代表目前版本。
