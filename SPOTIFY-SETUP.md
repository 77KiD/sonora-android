# Spotify 設定

Sonora Android 以**和電腦版相同的方式**登入與播放 Spotify：在 Spotify 官方頁面登入，授權資料交給 App 內的原生核心（Rust，移植自電腦版的 `spotifyapis`）保存與更新；歌曲由 Sonora 自己取得並播放，不需要安裝官方 Spotify App，也不必到開發者後台註冊應用程式。

## 需要準備

- 一個 Spotify 帳號。**播放歌曲需要 Premium**；免費帳號可以登入並讀取音樂庫，但 Spotify 不會提供音訊。

## 步驟

1. 在 Sonora 開啟「管理帳號」的 Spotify 項目，點「登入 Spotify」。
2. 在開啟的 Spotify 官方頁面自行登入並同意授權。
3. 完成後畫面自動返回，Sonora 開始同步音樂庫。

登入時 Sonora 會在手機本機的 `127.0.0.1:8989` 接收 Spotify 回傳的授權結果，這個位址只有手機自己連得到。

## 運作方式

- **登入**：與電腦版一樣使用 Spotify 桌面用戶端的身分（PKCE，沒有 client secret）。授權檔存在 App 的 `noBackupFilesDir`，不會被備份。
- **音樂庫、搜尋、收藏、播放清單**：以同一份授權呼叫 Spotify 的 Web API。
- **播放**：原生核心向 Spotify 取得歌曲檔與金鑰，解開後交給 Sonora 的播放器，因此可以無縫接續下一首，也會套用 Sonora 的等化器與音量平衡。音質跟隨「串流音質」設定（96／160／320 kbps Ogg Vorbis）。
- **不保存歌曲**：解開的音訊只在播放期間暫存在 App 的私有快取，換下一首、登出或播放服務結束時即刪除；Spotify 歌曲不能下載。

## 注意

這不是 Spotify 公開提供給第三方 App 的方式，而是和電腦版 Sonora（以及 librespot 這類開源用戶端）相同的做法，可能違反 Spotify 的使用條款。Spotify 隨時可能調整而使登入或播放失效，也不排除對帳號採取措施，請自行評估後使用。

## 常見狀況

- **Spotify 拒絕登入**：重新登入一次；若持續發生，可能是 Spotify 端已調整。
- **提示需要 Premium**：帳號不是 Premium，或所在地區不提供該歌曲。
- **從舊版升級**：舊版以自己的 Client ID 登入的資料已無用，會自動清除，請重新登入一次。

不要把帳號密碼、cookie 或 token 提供給任何人。
