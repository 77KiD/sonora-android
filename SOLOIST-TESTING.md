# Soloist 驗證清單

記錄 Soloist 相關功能哪些已在真機驗證、哪些還沒有。驗證完一項就把它移到「已驗證」，並寫下日期、測試版本與是否有記錄。

回報時請在 Soloist 對話框按**複製記錄**，操作完馬上複製，前面的內容才不會被擠掉。

## 已驗證

測試手機：Android API 37、arm64，一支。

| 功能 | 測試版本 | 依據 |
|---|---|---|
| Soloist 在手機上啟動 | 早期測試版 | 記錄 |
| 從 Spotify App 的裝置清單登入 | 早期測試版 | 記錄 |
| 由 Sonora 開始播放並出聲 | soloist9 | 記錄 |
| 播完自動接續下一首 | soloist12 | 記錄 |
| 拖動進度 | soloist12 | 記錄（四次） |
| 暫停 | soloist12 | 記錄 |
| 暫停後繼續有聲音 | soloist13 | 使用者回報，無記錄 |
| 手動下一首 | soloist13 | 使用者回報，無記錄 |
| 拖動後不再頓一下 | soloist13 | 使用者回報，無記錄 |

## 未驗證：手機與電腦互相推送

| 功能 | 說明 | 怎麼測 |
|---|---|---|
| 手機推送到電腦的 Soloist | 播放裝置選單的「電腦上的 Soloist」。最不確定的是 Spotify 是否允許 Web API 喚醒閒置中的電腦 Soloist | 電腦開 Sonora 並啟用 Soloist，手機播一首 Spotify 歌，選「電腦上的 Soloist」，看電腦是否出聲 |
| 電腦上的 Soloist 不存在或被拒絕時的提示 | 應顯示 403、404 或失敗的原因，手機繼續播放 | 電腦 Sonora 關閉時，在手機選「電腦上的 Soloist」 |
| 電腦推送到手機 | 電腦版 Sonora 沒有這個功能。用電腦的 Spotify App 或網頁播放器選「Sonora Phone Soloist」理論上會在手機出聲，但 Sonora 手機版不知道歌曲從哪裡來，畫面可能不正確 | 在電腦的 Spotify App 選「Sonora Phone Soloist」並播放，看手機是否出聲、Sonora 畫面顯示什麼 |

## 未驗證：手機上的 Soloist 播放

| 功能 | 說明 |
|---|---|
| 上一首 | 只測過下一首 |
| 暫停中拖動進度 | 只測過播放中拖動 |
| 音量 | Sonora 的音量調整是否作用在 Soloist 的聲音上 |
| 播客單集（`spotify:episode:`）與本機檔案（`spotify:local:`） | 只播過一般歌曲 |
| 清單播完後 Spotify 自動推薦的歌 | 下一首沒排進去時，推薦的歌可能短暫出聲 |
| 連續跳歌的保險 | 連續四首一開始就被換掉時應停止並顯示錯誤，真機上從未觸發 |
| 長時間播放、關螢幕、背景執行 | 只測過幾首歌，沒測過 Android 的省電模式（Doze） |
| 斷網或切換網路 | 控制指令要經 Web API，斷網時的行為未知 |
| 來電與其他 App 出聲 | soloist14 起 Sonora 會替 Soloist 持有音訊焦點：來電或別的播放器出聲時應暫停，導航語音等短提示應壓低音量、結束後恢復。記錄裡找 `sound: let through at 20%` |
| 佇列裡殘留的歌 | soloist14 起 Sonora 會讀 Spotify 佇列的內容：有殘留時不再往後加歌，殘留的歌輪到時靜音並換成正確的歌。測法：歌曲最後 30 秒內手動點另一首，再讓那首播完。記錄裡找 `Spotify's queue still holds` 與 `sound: held silent` |
| 到期提醒 | soloist14 起，Soloist 剩 7 天以內時，通知會顯示剩餘天數。還沒遇過 |
| 記錄精簡 | soloist14 起濾掉 Soloist 每首歌大量重複的回報行，記錄保留 600 行。需要確認複製出來的記錄仍足以判斷問題 |

## 未驗證：登入與維護

| 功能 | 說明 |
|---|---|
| 登入在重新啟動後保留 | 測試期間似乎都保留，但沒有特別檢查 |
| 移除 Spotify App 後仍能播放 | 理論上登入後不需要 Spotify App |
| 從另一台裝置的 Spotify App 登入 | 這支手機的 Spotify App 找不到 Soloist 時的替代方式 |
| Soloist 90 天到期與重新下載 | 還沒到期過 |
| 停止 Soloist 後改回 Spotify App 播放 | 應照正式版的方式交給 Spotify App |

## 未驗證：其他手機

| 項目 | 說明 |
|---|---|
| 其他 Android 版本 | App 支援到 Android 8（API 26），只測過 API 37。舊版的 seccomp 規則不同，可能遇到別的被禁系統呼叫 |
| 其他廠牌 | 只測過一支手機 |
| 非 arm64 手機 | 執行環境只有 arm64 |
| 其他語言的字串 | 只有繁體中文與英文經過檢查 |

## 原因不明

- 手機上的 Soloist 不回應本機控制介面的播放類指令（播放、暫停、`activate` 等），電腦版不會這樣。目前改經 Spotify Web API 繞過，找到原因後也許可以不靠網路控制。
