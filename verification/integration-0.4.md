# 0.4.0 原專案核心串接驗證

日期：2026-12-06（Asia/Taipei）。裝置：唯一連線的 `emulator-5554`，Android 16 x86_64，1080×2400。

## 原核心範圍

- `native/Cargo.toml` 直接連結原專案使用的 `ytmusic-rs`，固定 `f6257099c282ee1f83a2bc8197fd2ceb97126e8e`。
- YouTube 搜尋、profile、喜歡的歌曲、播放清單、分頁、頻道身分均呼叫該 crate 的實際函式；已移除 Java 的音樂庫 JSON 回應解析。
- Spotify 網頁登入直接呼叫 `../sonora-zh-tw/crates/spotifyapis/src/auth.rs` 的 `OAuth::login`／restore／取消，沿用原專案公開 client 與 loopback 設定。
- 原專案相容變更為 Android HTTP 憑證根及供 native audio bridge 使用的 token 存取方法。保留 TLS 憑證與 hostname 驗證；桌面非 Android 行為保留。
- 播放引擎仍沿用前版：Spotify librespot／AudioTrack，YouTube 可見 iframe。不能稱為整個桌面播放器已完整移植。

## 已執行檢查

| 檢查 | 結果 |
|---|---|
| Android ARM64 release 原核心 | 通過 |
| Android x86_64 release 原核心 | 通過 |
| APK `assembleDebug lintDebug` | 通過；0 errors、67 warnings，未宣稱警告全數清除 |
| Windows 原專案 `cargo +stable check --locked -p spotifyapis` | 通過 |
| 原專案既有 `cargo +stable test --locked -p spotifyapis --lib auth::tests` | 1 passed，驗證取消時保留旋轉 grant 與共用新 token；3 個其他測試未執行 |
| 覆蓋安裝最終 APK、冷啟動 | 通過 |
| 原 0.3 本機與 YouTube 收藏資料 | 重新啟動後保留，歌曲庫仍顯示 2 首 |
| 原 `ytmusic-rs` 實際搜尋 | `Beethoven` 回傳 40 首，包含原核心解析的藝人、專輯與長度 |
| Spotify 官方網站表單 | 在 Sonora 的 SpotifyLoginActivity 顯示 `accounts.spotify.com`，UIAutomator 確認 Welcome back、Email、Continue 等元素 |
| Spotify 登入取消／重試 | 取消後返回主畫面，帳號狀態顯示取消；再次啟動可重新看到官方表單，未卡在舊登入作業 |
| Java 崩潰檢查 | 測試期間未見 Sonora 的 AndroidRuntime error |
| APK 簽章 | apksigner 驗證成功，與舊版相同的 SHA-1 |

畫面探索使用 ARTEMIS hierarchy，必要時輔以 ADB UIAutomator，操作以當下已確認的元素範圍進行。沒有輸入真實帳密，也沒有建立假登入資料來宣稱驗證通過。

## 同步修正與未驗證項目

YouTube 播放清單與喜歡的歌曲現為兩個獨立原核心讀取。各自成功才更新自己的快照；其中一項失敗不會阻擋另一項。帳號頁會顯示原核心提供的名稱、兩項同步結果，並可用原核心的 identities 選擇頻道。

**尚無法在此環境驗證使用者的私人播放清單是否成功同步**。使用者手機 0.3 回報「已連結，但沒有播放清單」；本環境沒有該登入狀態，因此不能把回傳 40 首公開搜尋或顯示 Spotify 登入表單視為私人帳號功能已通過。

Spotify 真實登入、授權碼回傳、token 交換後的播放與同步，YouTube 真實帳號頻道切換／私人清單／旋轉 cookie 恢復，皆仍需在使用者手機確認。ARM64 沒有實體手機結果。

## 交付識別

- APK：`Sonora-Personal-0.4.0.apk`
- SHA-256：`651848e89bf429014259acf6a9340bade5284ba4cdfbdae7a2ee46da9e2cb02b`
- SHA-1 簽章：`FD:51:85:C2:83:69:E2:4A:A7:71:86:12:C0:7A:15:02:53:34:40:38`
- 未推送 GitHub。
