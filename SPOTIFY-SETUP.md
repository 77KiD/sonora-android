# Spotify 設定

**繁體中文** · [English](SPOTIFY-SETUP.en.md)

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

## 為什麼不照電腦版的方式

電腦版 Sonora 以 Spotify 自己的桌面用戶端身分登入，不需要註冊應用程式。手機版曾照做過一版，實際在手機上遇到兩個問題，因此退回現在的做法：

- **歌曲播不出來**：登入 Spotify 的 access point 成功，但每首歌要解密用的音訊金鑰都被 Spotify 拒絕（錯誤碼 1）。電腦版遇到同樣的拒絕時會改用 Soloist（Spotify 官方的播放程式）播放，而 Soloist 只能在電腦上執行。手機能做的，是透過自己 Client ID 的 Web API，讓電腦版 Sonora 在電腦上執行的 Soloist（清單裡叫「Sonora Soloist」）播放手機的 Spotify 佇列：播放器「播放裝置」選單裡的「電腦上的 Soloist」，或「Spotify Connect 裝置」清單最上方的 Soloist。聲音改由電腦發出。這需要 Premium，且電腦上的 Sonora 已開啟並啟用 Soloist；能否喚起閒置中的 Soloist 尚未確認，Spotify 拒絕時手機會說明原因並繼續播放。
- **同步常被限流**：用桌面用戶端的身分呼叫 Web API，幾乎每次都收到 HTTP 429。改照電腦版走 spclient 雖可同步，但解決不了播放。

用自己的 Client ID 呼叫 Web API 有自己的額度，播放交給官方 App，兩者都不受影響。

## 在手機上執行 Soloist（實驗功能）

Soloist 是 Spotify 給 Linux 的播放程式，原本不能在 Android 上執行。這個實驗功能把它需要的環境帶進 Sonora：glibc 的載入器與程式庫、代替 PulseAudio 把聲音交給 Android 播放的小程式庫，以及改問 Sonora 的名稱查詢與網路介面（見 `native/soloist`）。Soloist 本身不放在 App 裡，要用時才從 Spotify 下載。

1. 在 [Spotify 開發者後台的 Soloist 頁面](https://developer.spotify.com/dashboard/soloist) 取得 API 金鑰（需要 Premium）。
2. 設定 → Spotify → **在這支手機上執行 Soloist**：貼上金鑰，按**下載 Soloist**，再按**啟動**。
3. 第一次要登入：手機連上 Wi-Fi，在 Spotify App 的裝置清單選「Sonora Phone Soloist」。
4. 之後只要 Soloist 在執行且已登入，Sonora 裡的 Spotify 歌曲就直接由它播放，不經過官方 Spotify App：Sonora 透過 Soloist 在本機（127.0.0.1）提供的控制介面讀取播放狀態並下指令。手機上的 Soloist 在還不是帳號的使用中裝置時不會理會播放指令，也曾對暫停等指令不回應，所以 Sonora 會請 Spotify 的 Web API 在它上面開始播放，指令沒得到回應時也改由 Web API 轉達（需要網路）。Soloist 沒在執行時，仍照原本的方式交給 Spotify App。

Spotify 每個 Soloist 版本只能用 90 天，到期前要在同一頁重新下載。這項功能在真的手機（Android API 37、arm64）上驗證過：登入、由 Sonora 開始播放並出聲、暫停與繼續、拖動進度，以及播完接續下一首。記錄裡帶有 `api`、`player:` 與 `sound:` 的幾行會留下 Sonora 送出的指令、它對每首歌的決定與聲音串流的狀況。Soloist 的聲音目前不參與 Android 的音訊焦點，別的 App 出聲時不會自動暫停。出問題時按**複製記錄**，把記錄附在回報裡。

登入只能靠 Spotify App 在 Wi-Fi 上找到 Soloist。Soloist 會用自己的 mDNS 宣告，Sonora 也會透過 Android 的服務探索再宣告一次，並在啟動時把檢查結果寫進記錄（以 `discovery:` 開頭的幾行）。裝置清單裡找不到時，可以改用同一個 Wi-Fi 上另一台裝置（例如電腦）的 Spotify App 來選它；登入一次之後 Soloist 會記住。


## 常見狀況

- **Spotify 拒絕登入**：確認 Client ID、Redirect URI，以及帳號已加入 User Management。
- **按了播放沒聲音**：Sonora 會開啟 Spotify App；回到 Sonora 後自動開始播放。
- **更換 Client ID**：同一頁的「更換 Client ID 並登出」。
- **Spotify 顯示未登入、資料庫裡沒有 Spotify 的歌**：裝過電腦版登入那一版的手機，Client ID 與登入已被清掉，照上面的步驟重新填一次即可。

Client ID 只保存在手機上，不在原始碼或 APK 內。不要把帳號密碼、cookie 或 token 提供給任何人。
