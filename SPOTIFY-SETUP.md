# Spotify 設定

Sonora Android 以**你自己在 Spotify 註冊的應用程式**登入：音樂庫、搜尋、收藏與播放清單走 Spotify 公開的 Web API，歌曲則由手機上的官方 Spotify App 播放（App Remote）。Sonora 本身不處理、不解密也不保存 Spotify 的音訊。

## 需要準備

- 手機已安裝官方 Spotify App 並登入。
- 建立應用程式的帳號需要 Premium。

## 步驟

1. 在 Sonora 開啟「管理帳號」的 Spotify 項目。畫面會列出要填進 Spotify 後台的三個值：Redirect URI、Android package、SHA1 fingerprint。
2. 點「開發者後台」，在 Spotify for Developers 建立一個應用程式，把上面三個值照樣填入，並勾選 Web API 與 Android。
3. 把後台顯示的 Client ID（32 個字元）貼回 Sonora。**不需要、也不要填 Client Secret。**
4. 點登入，在 Spotify 的官方頁面自行登入並同意授權，完成後自動返回。

其他人要用同一個應用程式登入，必須先在後台的 User Management 加入對方的帳號。

## 這種方式下沒有的功能

Spotify 首頁推薦、Spotify 歌詞與電台；只追蹤而非自己建立的播放清單讀不到歌曲；Spotify 歌曲不能下載，也不經過 Sonora 的等化器。

## 常見狀況

- **Spotify 拒絕登入**：確認 Client ID、Redirect URI，以及帳號已加入 User Management。
- **按了播放沒聲音**：Sonora 會開啟 Spotify App；回到 Sonora 後自動開始播放。
- **更換 Client ID**：同一頁的「更換 Client ID 並登出」。

Client ID 只保存在手機上，不在原始碼或 APK 內。不要把帳號密碼、cookie 或 token 提供給任何人。
