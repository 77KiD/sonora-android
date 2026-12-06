# Android 整合測試版 0.3.0 驗證紀錄

日期：2026-12-06（Asia/Taipei）。裝置：唯一連線的 `emulator-5554`，Android 16 x86_64，1080×2400。未使用真實 Spotify／Google 帳號，未輸入帳密。

## 建置與交付

- Rust ARM64、x86_64 release 原生庫：建置成功，含 Spotify 收藏／播放清單分頁及 metadata 讀取。
- 最終 APK：`assembleDebug lintDebug` 成功，Lint 0 errors、51 warnings。警告包含偏好設定同步寫入、舊 target SDK、未使用資源、在地化及相依版本提示，並非全部清除。
- 覆蓋安裝成功、冷啟動成功；原 0.1.0 匯入的 `Sonora Test Tone.wav` 仍存在並可播放。
- `apksigner verify --print-certs` 成功，SHA-1 與舊版相同：`FD:51:85:C2:83:69:E2:4A:A7:71:86:12:C0:7A:15:02:53:34:40:38`。
- 最終 APK SHA-256：`be20c517e5043c872f4d45d7059f2790f222730f966a1c30a00dc79600b4fc79`。

## 實際裝置觀察

使用 ARTEMIS hierarchy 探索畫面，根據當下已讀到的元素範圍以 ADB 逐步操作，再以 ARTEMIS／UIAutomator、MediaSession 與 AudioPlaybackConfiguration 核對結果。未新增假設 UI 路徑的測試程式。

| 項目 | 實際結果 |
|---|---|
| 預設共用歌曲庫 | 顯示「所有音樂」，保留舊本機檔案 |
| 跨來源搜尋 | `Sonora` 同一搜尋框取得 31 首：1 首本機 + 30 首 YouTube Music |
| 未登入來源 | 顯示 Spotify 未登入的提示，其他來源搜尋仍成功 |
| 篩選保留結果 | 選本機時顯示 1 首；切回所有音樂恢復 31 首，不重設搜尋 |
| 共用收藏 | 本機測試音與 YouTube 的 `Una Rosa Para Ti` 同時出現在收藏的 2 首歌曲中 |
| 收藏持久化與共用歌曲庫 | 強制停止後冷啟動，兩首仍出現在同一歌曲庫 |
| 混合佇列 | 本機測試音與 YouTube 的 `Beethoven (Moonlight Sonata) Full` 同列，見 `queue-0.3.png` |
| 本機實際播放 | MediaSession PLAYING，進度實際增加、長度 45 秒 |
| 跨來源下一首 | 共用控制切到 YouTube，顯示可見播放器與共用底部控制，進度 0:06／15:01 |
| YouTube 實際音訊 | MediaSession PLAYING，對應 UID 的 AAudio configuration 為 `state:started` |
| 上一首返回本機 | 先重設目前歌曲，再按上一首；顯示本機測試音，進度增加 |
| 播完自動接續 | 本機 seek 近結尾後，自動切至佇列中的 YouTube；系統 metadata 為該 YouTube 歌曲且 PLAYING |
| YouTube 背景暫停 | 按 Home 後 MediaSession PAUSED，位置約 24084ms，沒有對應仍播放的音訊 configuration |
| YouTube 手機登入入口 | 網站顯示 Sign in；點選後進入 `accounts.google.com`，顯示「Sign in」「to continue to YouTube Music」，有 `identifierId` 輸入元素 |
| 登入取消 | 未輸入帳密，按取消返回 Sonora；未完成帳號授權 |

附圖：`library-0.3.png`、`queue-0.3.png`、`player-0.3.png`。未填帳號的網站元素紀錄為 `login-0.3.xml` 與 `google-login-0.3.xml`；登入視窗使用 FLAG_SECURE，沒有截取帳密畫面。

## 尚未驗證與限制

- **Google 登入尚未完成**：只驗證到登入表單。不能據此宣稱 Google 接受此內嵌瀏覽器；後續仍可能拒絕。真實帳號 cookie 驗證、收藏／播放清單分頁、品牌帳號及登入恢復均未實測。
- **Spotify 官方授權與音樂庫尚未完成驗證**：沒有使用者註冊的 Client ID 與登入帳號，模擬器亦無官方 Spotify App。實際 SSO、Premium 串流、個人收藏／播放清單及憑證恢復待手機測試。
- Spotify／YouTube 同步是讀取快照，不會將 App 收藏寫回服務。沒有播放清單編輯，也沒有完整帳號切換。
- YouTube 播放仍是可見內嵌播放器，非原 Sonora 的 Rust 串流核心；背景暫停，內嵌受限影片可能無法播放。
- ARM64 只有編譯／打包驗證，沒有實體手機結果。
- ARTEMIS Pro 曾建立報告範本，但模型服務遇到 quota／過載，未完成自動探索而停止。該空白範本不算測試通過；上表依後續逐步裝置驗證填寫。

這份 APK 是可側載測試的整合階段版，尚不能視為完整移植完成。
