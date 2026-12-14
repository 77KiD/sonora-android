# Soloist 驗證清單

記錄 Soloist 相關功能哪些已在真機驗證、哪些還沒有。驗證完一項就把它移到「已驗證」，並寫下日期、測試版本與是否有記錄。

回報時請在 Soloist 對話框按**複製記錄**，操作完馬上複製，前面的內容才不會被擠掉。

## soloist17 建議測試順序

soloist17 是整合測試版：除了 Soloist 分支，還含 App 內更新（PR #33）、YouTube 音質（PR #34）與安全性修改（PR #36）。依下面的順序測，前面的出問題時後面的先不用測。每一步做完都到 Soloist 設定按**複製記錄**。

1. **安裝與登入保留**：覆蓋安裝後開啟 Sonora，Spotify、YouTube Music 等帳號應仍是登入狀態（YouTube 的 cookie 這一版改為加密存放，第一次開啟時轉換）。
2. **警告與設定畫面**：Spotify 選單點「在此裝置上執行 Soloist（實驗性功能）」，第一次應先看到警告；進入後應看到「通知設定」按鈕與「沒有聲音 15 分鐘後自動停止」的勾選框。
3. **播放與通知**：啟動 Soloist，在 Sonora 播一首 Spotify 歌曲。通知列應只有一則播放控制；暫停、繼續、下一首照常。
4. **通知換回**：暫停後把播放通知滑掉，Soloist 自己的通知應回來，而且標題與內文不再重複。
5. **閒置停止與再啟動**：讓 Soloist 靜置超過 15 分鐘，它應自動停止、通知消失；之後在 Sonora 點一首 Spotify 歌曲，應在幾秒後由 Soloist 出聲，而不是改由 Spotify App 播放。
6. **關螢幕長時間播放**：關螢幕連續播 30 分鐘以上，看有沒有中斷（Wi-Fi 鎖改為只在出聲時持有）。
7. **歌詞**：設定裡選擇歌詞服務；同一首歌第二次開啟歌詞應立即出現（快取）。
8. **到期提醒**（可選）：把手機日期調到 Soloist 到期前 5 天內再開啟 Sonora，應跳出提醒通知，上面有「重新下載」按鈕。測完把日期調回來。
9. **電腦連動**（需先重建電腦版）：在電腦上從 `claude/security-hardening` 執行 `desktop-extras\install.ps1`。已配對的手機不必重新配對；確認手機仍能看到電腦正在播什麼、互相推送。電腦版的配對碼現在只在產生時顯示，要再配對另一支手機得按「Make a new code」，原本的手機會被解除配對。

## 使用 Spotify 需要的三個登入

Soloist 只是播放器，取代的是「由 Spotify App 出聲」這一段；它的控制介面只有播放、暫停、跳轉、音量與佇列，讀不到播放清單、喜歡的歌曲，也不能搜尋。所以下面三項缺一不可：

| # | 項目 | 在哪裡做 | 會不會自動 |
|---|---|---|---|
| 1 | Sonora 自己的 Spotify 登入（需要使用者的 Client ID） | 帳號頁「串流服務」點 Spotify 的「登入」，在 Spotify 網頁同意授權 | 不會。登出後要手動再登入；媒體庫、搜尋和播放指令都靠它 |
| 2 | Soloist 的 API 金鑰 | Soloist 設定畫面，金鑰向 Spotify 開發者網站的 Soloist 頁面申請 | 存一次即可 |
| 3 | Soloist 登入帳號 | soloist22 起由 Sonora 用第 1 項的帳號自動完成；失敗時從 Spotify App 的裝置清單選「Sonora Phone Soloist」 | 會。登入資料保存在手機，更新 App 後仍在（已驗證） |

另外需要 Spotify Premium。第 1 項是在 soloist22 加了 `streaming` 權限，所以舊的登入要登出再登入一次，Sonora 才能自己完成第 3 項。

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
| 更新測試版後 Soloist 的登入保留 | soloist22 | 記錄（`Session restored from store`、`logged in as`），不需要 Spotify App |
| 用行動網路（4G）時啟動並登入 | soloist22 | 記錄與截圖 |
| 登入後放開群播 | soloist22 | 記錄（`multicast is no longer let in: Soloist is signed in`） |
| 「Soloist 正在播放」視窗能開啟並顯示 | soloist23 | 截圖：封面、歌名、歌手、進度與按鈕都顯示正常；Soloist 不是播放裝置時按鈕變淡，並出現接手按鈕。播放中的同步與各按鈕尚未驗證 |
| 閒置的 Soloist 維持與 Spotify 的連線 | soloist23 | 記錄：啟動後連上 Spotify 的即時連線，Spotify App 在同一支手機播歌期間持續收到 `hm://connect-state/v1/cluster` |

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
| 執行中通知的剩餘天數 | soloist14 起，Soloist 剩 7 天以內時，執行中的通知會顯示剩餘天數。還沒遇過 |
| 到期前 5、3、1 天的提醒通知 | soloist16 起，不論 Sonora 有沒有開著，都會在到期前 5、3、1 天各跳出一次通知（手機時間上午 10 點，選畫面上顯示「5 天」「3 天」「1 天」的那一天；台灣是到期日往前數第 6、4、2 天的上午 10 點），點通知會開啟 Soloist 設定。重新開機與更新 Sonora 後會重新排定；手機關機錯過時，開機或開啟 Sonora 後補發最近的一次。Sonora 的通知被關閉時，改在開啟 Sonora 時以畫面提示顯示。時間規則在電腦上測過，真機上的鬧鐘與通知還沒驗證。測法：把手機日期手動調到到期前 5 天以內再開啟 Sonora，應跳出通知；記錄裡找 `reminder: Spotify stops this build in` |
| 實驗性功能警告 | soloist16 起，第一次點「在此裝置上執行 Soloist（實驗性功能）」會先顯示警告，按「我了解，繼續」後才進入設定；設定畫面上方留有一行警告，點它可再讀一次 |
| 播歌時只有一則通知 | soloist17 起，播放器有通知時，Soloist 的服務改掛在同一則通知下，不再另外顯示「Soloist 正在這支手機上執行」；播放器的通知消失（滑掉或停止）後才換回 Soloist 自己的。只通過編譯，真機上兩個前景服務共用通知的行為還沒驗證。要看：播 Spotify 歌曲時通知列是否只剩播放控制；暫停後滑掉通知，Soloist 的通知是否回來；記錄裡有沒有 `notification:` 開頭的錯誤 |
| Wi-Fi 鎖只在出聲時持有 | soloist17 起，只有 Soloist 出聲時才讓 Wi-Fi 保持喚醒，停止出聲 30 秒後放開。記錄裡找 `Wi-Fi is held awake` 與 `Wi-Fi is no longer held awake`。要看：關螢幕長時間播放是否仍不中斷；閒置很久後從 Sonora 點歌是否仍能開始 |
| 閒置自動停止 | soloist17 起，已登入的 Soloist 連續 15 分鐘沒有聲音就自動停止（設定畫面可關閉），之後在 Sonora 播 Spotify 歌曲時會自動啟動，約慢幾秒；暫停超過 15 分鐘後按繼續也走這條路。記錄裡找 `stopped after 15 minutes without a sound`。停止期間 Spotify App 的裝置清單不會有「Sonora Phone Soloist」 |
| 新版 Soloist 提示 | soloist17 起，開啟 Sonora 時每天最多一次向 Spotify 的下載站詢問檔案的版本標記（只讀標頭，不下載），和下載時記下的不同就在設定畫面顯示有另一個版本。升級前下載的版本沒有記錄，第一次詢問時視為相同 |
| 提醒通知上的「重新下載」 | soloist17 起，到期提醒的通知多一個「重新下載」按鈕，會開啟 Soloist 設定並直接開始下載；下載前 Soloist 在執行的話，下載完會自動再啟動 |
| 通知設定捷徑 | soloist17 起，設定畫面的「通知設定」會開啟系統裡 Soloist 這個通知類別的設定，可在那裡隱藏通知 |
| 記錄精簡 | soloist14 起濾掉 Soloist 每首歌大量重複的回報行，記錄保留 600 行。需要確認複製出來的記錄仍足以判斷問題 |
| 省電：暫停時不再頻繁喚醒 | soloist18 起，暫停後 Sonora 不再每 50 毫秒回報播放位置，也不再每 3 秒詢問 Soloist 狀態（沒出聲時改為每 20 秒，下指令後 30 秒內仍是 3 秒）。播放、暫停、切歌的反應應和以前一樣快；若暫停後從別的裝置操作，Sonora 畫面最多約 20 秒後才更新 |
| 省電：關螢幕後 Wi-Fi 鎖確實放開 | soloist18 起，停止出聲後的 30 秒等待期間會短暫保持手機清醒，確保 Wi-Fi 鎖準時放開；以前若暫停後立刻關螢幕，Wi-Fi 可能一直維持高效能模式到下次喚醒。記錄裡找 `Wi-Fi is no longer held awake` |
| 省電：閒置停止改用系統鬧鐘 | soloist18 起，15 分鐘閒置停止改用系統鬧鐘計時，手機休眠時也會準時停止（以前休眠期間不計時）。關螢幕暫停 15 分鐘以上後開螢幕，Soloist 應已停止 |
| 省電：登入後不再接收群播 | soloist18 起，只有在 Soloist 等待登入時才讓 Wi-Fi 接收群播（讓 Spotify App 在區域網路找到它）；登入後放開。記錄裡找 `multicast is`。若登入後 Spotify App 的裝置清單裡找不到「Sonora Phone Soloist」，請回報 |
| Android Auto 不再被 Spotify App 搶走 | soloist20 起：(1) 為一首歌重新啟動 Soloist 時，最多等 15 秒讓它啟動（以前 3 秒就改交給 Spotify App）；(2) 在車上（Android Auto 連線中）不再把歌交給 Spotify App，Soloist 45 秒內沒就緒就讓這首歌失敗；(3) 在車上不做 15 分鐘閒置停止。記錄裡找 `Android Auto is connected`、`Soloist was not ready`、`kept running in the car` |
| Spotify 不再和其他服務的歌同時播放 | soloist21 起：Spotify 歌曲之後接 YouTube Music 等其他服務的歌（手動點歌或自動下一首）時，Sonora 會暫停 Spotify（Soloist 或 Spotify App）；而且只要 Sonora 在播其他服務的歌，Soloist 的聲音一律靜音。記錄裡找 `leaves Spotify for a` 與 `held silent, Sonora plays another service's song` |
| 不經 Spotify App 直接登入 Soloist | soloist22 起，Soloist 等待登入時，Sonora 會用自己的 Spotify 帳號直接讓它登入（和電腦版相同的做法），不需要 Spotify App。Sonora 的 Spotify 登入若是舊的，設定畫面會提示先登出再登入一次（多一項 streaming 權限），登入後會自動再試。失敗時仍可從 Spotify App 的裝置清單登入。記錄裡找 `sign-in:` 開頭的行。**尚未實機驗證：Spotify 是否接受以使用者自己的 Client ID 發出這種登入碼** |
| 「Soloist 正在播放」視窗 | soloist23 起，Soloist 設定畫面多一個「Soloist 正在播放」按鈕，開啟後即時顯示這支手機的 Soloist 正在播的歌（封面、歌名、歌手與專輯、進度、隨機與循環狀態、接下來播放），不論是 Sonora 播的，還是在 Spotify App 選「Sonora Phone Soloist」播的。要測：(1) 在 Sonora 播 Spotify 歌，視窗內容與進度要和 Sonora 的播放器一致，按鈕（播放／暫停、上下首、拖動進度）作用在 Sonora 的播放器上，隨機與循環兩顆按鈕會變淡不能按；(2) 在 Spotify App 選這支手機播歌，Sonora 的播放器沒有顯示，這個視窗要顯示那首歌，按鈕直接控制 Soloist，換歌後「接下來播放」要更新；(3) Spotify 不是由這支手機播放時，會顯示「目前 Spotify 不是由 Soloist 播放，以下是 Soloist 上次載入的歌。」與「改由 Soloist 播放」按鈕，按下後應改由 Soloist 出聲（soloist23 的文字寫成「這支手機」，和 Spotify App 對自己的稱呼相同，容易誤會，之後的版本已改）；(4) 暫停時視窗不應再跑計時（省電）。上一首的指令名稱 `skip_prev` 沒有實際紀錄可對照，Soloist 不回應時會改走 Spotify Web API。模擬環境已用手機紀錄裡的真實訊息測過顯示與版面，真機未測 |
| 「Soloist 正在播放」視窗：未登入 Spotify 時的提示 | soloist26 起：Sonora 沒登入 Spotify 時，視窗上方顯示說明與「登入 Spotify」按鈕（手機上的 Soloist 不回應 Sonora 直接下的指令，要經 Spotify 轉送，沒登入時按鈕不會有作用）；按播放、上下首、隨機、循環時也會跳出同一段說明。登入後回到視窗，提示應消失，按鈕應有作用 |
| 從 Spotify App 或車機選 Soloist 播放時的音訊焦點 | soloist25 起：Sonora 的播放器沒有起頭的歌（在 Spotify App 或車機選「Sonora Phone Soloist」播放），Soloist 的聲音一開始 Sonora 就替它取得音訊焦點，所以其他 App 會停下；之後別的 App 出聲或來電時，Sonora 會暫停 Soloist 並同時把它靜音（暫停要經過 Spotify，可能送不到）。Sonora 自己在播其他服務的歌時，從 Spotify App 或車機按播放，改由 Soloist 出聲，Sonora 的歌停下。被靜音後要「暫停過再播放」才會恢復聲音；沒被暫停成功的 Soloist 即使換歌也維持靜音。**限制：**Sonora 沒登入 Spotify 時無法真的暫停 Soloist，只能靜音，這時要在 Spotify App 按暫停再播放才會再出聲。記錄裡找 `focus:` 開頭的行，每次 Soloist 出聲都會記下當時 Sonora 在播什麼、誰拿著音訊焦點、做了什麼決定 |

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

- 只用行動網路、沒有 Wi-Fi 時，Spotify App 的裝置清單不會列出閒置的「Sonora Phone Soloist」（soloist23 的截圖與記錄：`no network interface that carries multicast is up`）。Soloist 每次啟動登入後都會記下 `Disabled device`，之後要有人讓它成為播放裝置才會出現 `became active device`；Spotify App 是靠區域網路找到它的，Sonora 則是經 Spotify Web API 指定它。所以沒有 Wi-Fi 時，只有 Sonora 自己登入 Spotify 後才能讓 Soloist 開始播放。有沒有辦法讓它在行動網路下也出現在 Spotify App，還不知道。
- Soloist 不是播放裝置時，本機控制介面回報的是它自己上次載入的歌，不是帳號在別的裝置上播的歌（soloist23：Spotify App 播別首歌時，`playback_state` 一直是原本那首、暫停）。要知道帳號實際在播什麼，只能問 Spotify Web API。
- 手機上的 Soloist 不回應本機控制介面的播放類指令（播放、暫停、`activate` 等），電腦版不會這樣。目前改經 Spotify Web API 繞過，找到原因後也許可以不靠網路控制。
