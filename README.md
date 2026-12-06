# Sonora 個人版 Android 0.4.0

繁體中文、自用側載版，沒有推送至 GitHub。此版把 YouTube Music 帳號／音樂庫及 Spotify OAuth 改為直接呼叫原專案的 Rust 核心，Android 只負責網站視窗、裝置儲存、畫面與播放介接。

## 安裝與操作

1. 將 `Sonora-Personal-0.4.0.apk` 傳到手機並覆蓋安裝，保留舊版資料；不要先解除安裝。
2. YouTube Music 原本已連結的使用者：到「帳號與同步」按「同步音樂庫」。這版使用原始 `ytmusic-rs` 的 `library_playlists()` 與 `liked_songs()`，兩項各自讀取、保存並顯示結果，歌曲讀取失敗不再阻擋播放清單。
3. 若回傳 0 個播放清單，確認顯示的帳號名稱；點「選擇 YouTube Music 帳號／頻道」，選擇實際存放清單的頻道，再同步。切換頻道成功後會清掉上一頻道的同步快照，以免混入不同頻道的資料；App 收藏與本機檔案保留。
4. 尚未登入 YouTube Music：點登入，於真正的 YouTube／Google 網站自行操作。回到 `music.youtube.com` 後確認登入。會讀取網站目前的 session index 與品牌頻道身分，交由原核心驗證；若 Google 拒絕此網頁環境，該裝置的登入仍未達成。
5. Spotify：點「登入 Spotify」，在 App 內的 Spotify 官方網站登入並同意授權，完成後自動返回。不需安裝官方 Spotify App、不需自行註冊 Client ID。仍需要 Premium 才能使用既有獨立播放核心。詳細見 [SPOTIFY-SETUP.md](SPOTIFY-SETUP.md)。
6. 同一搜尋框搜尋各來源。頂部選單只篩選結果；共用歌曲庫、收藏、最近播放及混合佇列沿用 0.3。長按歌曲可收藏／追加到佇列，點歌曲會以目前清單建立新佇列。

## 直接重用的原始程式

| 功能 | 原始核心 |
|---|---|
| YouTube Music 搜尋、驗證、帳號／頻道、喜歡的歌曲、播放清單與分頁 | [sonorahq/ytmusic-rs](https://github.com/sonorahq/ytmusic-rs)，固定 `f6257099c282ee1f83a2bc8197fd2ceb97126e8e`，與本機 Sonora 使用的版本相同 |
| Spotify 登入、PKCE、state 驗證、授權碼交換、取消、refresh grant | 本機 `../sonora-zh-tw/crates/spotifyapis/src/auth.rs`；同原專案的公開 client／loopback 設定 |
| Android JNI 介接 | `native/src/upstream.rs`，把上述實際函式接到 Android，不自行解析 YouTube 音樂庫回應 |

為 Android 新增的上游相容變更僅包含：`spotifyapis::Session::access_token` 供播放橋接使用，以及 Android HTTP client 使用正常驗證的 Mozilla 根憑證。Windows 原有 HTTP 行為保留；相應 lockfile 已透過 Cargo 更新。

Spotify 網頁授權的 loopback 僅在手機本機使用；Android 把精確的 callback 傳給原核心監聽器，再由原核心驗證 state／PKCE。沒有將 callback、token 或 cookie 寫入診斷輸出。

## 已驗證及限制

- Android 16 x86_64 上實際執行原 `ytmusic-rs` 搜尋，`Beethoven` 回傳 40 首，有原核心解析的藝人、專輯與長度。
- Spotify 在 Sonora 內顯示 `accounts.spotify.com` 的 Welcome back／Email／Continue 表單；取消並再次開啟成功，沒有跳至官方 App。
- ARM64 與 x86_64 release 庫皆已編譯；APK 建置、Lint、簽章及覆蓋安裝已檢查。
- 個人帳號播放清單、品牌頻道選擇、Spotify 完整授權及授權後播放仍需要真實帳號驗證。此環境沒有使用者帳號，不會把顯示登入表單當成登入成功。
- **播放引擎尚未完整移植**：Spotify 音訊仍是既有 librespot／AudioTrack，YouTube 音訊仍是可見內嵌播放器，背景會暫停。本次直接移植的範圍是帳號、搜尋、音樂庫及 OAuth。
- 同步為讀取快照；App 收藏不會寫回平台，也沒有跨平台播放清單編輯。
- 詳細結果見 [verification/integration-0.4.md](verification/integration-0.4.md)。

## 儲存與來源

舊版 Android 憑證及起始 cookie 使用 Android Keystore AES-GCM 保存。原核心的 Spotify refresh grant 與 YouTube 旋轉 cookie store 保存在 App 的 `noBackupFilesDir`；這些檔案由上游程式直接管理，依賴 Android 私有目錄與裝置儲存保護，並非全部另外做 App 層 AES 加密。APK 不含使用者登入資料。

介面沿用原 Sonora 字型、圖示、配色及手機排版；GPUI 元件仍未直接在 Android 執行。Sonora／ytmusic-rs：GPL-3.0-or-later，見 `COPYING`。librespot：MIT，固定版本見 `native/Cargo.toml`。字型與第三方授權位於 `app/src/main/assets/`。

## 重建

需要 Java 17、Android SDK 36、NDK、Rust stable、ARM64／x86_64 Android targets，以及 libclang（QuickJS 的 Android bindgen）。本機使用工作區內可攜式 libclang 18.1.1；也可設定 `LIBCLANG_PATH` 指向自己的 libclang.dll 目錄。

```powershell
.\build.ps1
```

須保留旁邊的 `../sonora-zh-tw` 原專案，因為 `spotifyapis` 直接以 path dependency 引用它。只改 Java／畫面時可沿用已編譯的原生庫：

```powershell
.\build.ps1 -SkipNative
```

輸出 `Sonora-Personal-0.4.0.apk`，最低 Android 8.0，ARM64／x86_64。覆蓋安裝請保留原簽章金鑰。
