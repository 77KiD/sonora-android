# Spotify 登入：0.4.0 起使用原專案方案

此版已移除 0.3 的官方 App 配對與 Client ID 設定入口，直接使用 Sonora 原始的 `spotifyapis::auth::OAuth`。

1. 覆蓋安裝 `Sonora-Personal-0.4.0.apk`，開啟「帳號與同步」。
2. 點「登入 Spotify」。
3. 在 App 內顯示的 `accounts.spotify.com` 官方頁面自行登入，並同意授權。
4. 完成後原核心驗證 callback、交換授權碼，再連線播放服務。成功後自動返回 Sonora；音樂庫會嘗試自動同步，也可手動同步。

不需自行建立 Developer 應用程式、不需填 Client ID／Client Secret，也不需安裝官方 Spotify App。原專案的公開 client ID 與本機 loopback redirect 沿用 `../sonora-zh-tw/crates/spotify/src/auth.rs` 的預設值。loopback 只在手機內運作，不需讓電腦開機，也不需在路由器設定連接埠。

仍需要 Spotify Premium 才能使用現有的獨立播放核心。若網頁授權成功而播放服務連線失敗，返回 Sonora 後可按「重試連線」；也可重新開啟網頁登入。不要提供帳密、cookie 或 token 給開發者。

目前已驗證官方登入表單及取消／重試；未使用真實帳號完成授權或播放。若原專案的公開 OAuth 設定被 Spotify 拒絕，不能宣稱登入已修好，需要再依實際回應處理。
