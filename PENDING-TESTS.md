# 待測試清單

這份清單收集了所有還沒在手機或電腦上實際驗證的項目，留待之後一次統一測試。Soloist 項目的詳細說明見 [SOLOIST-TESTING.md](SOLOIST-TESTING.md)。

使用方式：
- 測過一項就把 `[ ]` 改成 `[x]`，並在「結果」欄填 **通過**、**失敗** 或 **略過**，加上測試版本。
- 失敗的項目在「備註」寫下看到什麼；在 Soloist 設定按**複製記錄**，把記錄一起附上。
- 前一步失敗時，依賴它的後續項目先不用測。

測試版本：**soloist26**（從 `claude/integration` 建置）包含全部修改，含 MainActivity 拆分（#38）、省電調整、背景自動關閉、Android Auto 修正，Spotify 不再和其他服務同時播放，不經 Spotify App 登入 Soloist，以及「Soloist 正在播放」視窗。

相關 PR：#33 App 內更新與 CI、#35 Soloist（測試通過前不合併進 main）、#36 安全性、#38 MainActivity 拆分（已合進 `claude/integration`）。

## 一、整合測試版的新功能（優先測，依序）

| | # | 項目 | 來源 | 怎麼測／預期結果 | 結果 | 備註 |
|---|---|---|---|---|---|---|
| [ ] | 1 | 安裝後登入保留 | #36 | 覆蓋安裝後開 Sonora，Spotify、YouTube Music 等帳號仍是登入狀態。YouTube 的 cookie 這版改為加密存放，第一次開啟時會轉換 | | |
| [ ] | 2 | 實驗性功能警告與設定畫面 | #35 | 第一次點「在此裝置上執行 Soloist（實驗性功能）」先出現警告。設定畫面有「通知設定」按鈕和「沒有聲音 15 分鐘後自動停止」勾選框 | | |
| [ ] | 3 | 播歌時只有一則通知 | #35 | 啟動 Soloist 後播 Spotify 歌曲，通知列只有一則播放控制；暫停、繼續、下一首照常 | | |
| [ ] | 4 | 通知換回 | #35 | 暫停後滑掉播放通知，Soloist 自己的通知回來，標題和內文不重複 | | |
| [ ] | 5 | 閒置自動停止與再啟動 | #35 | 靜置超過 15 分鐘後自動停止、通知消失。之後點 Spotify 歌曲，幾秒後由 Soloist 出聲，而不是改由 Spotify App 播放 | | |
| [ ] | 6 | 關螢幕長時間播放 | #35 | 關螢幕連續播 30 分鐘以上不中斷（Wi-Fi 鎖改為只在出聲時持有） | | |
| [ ] | 7 | 歌詞與快取 | — | 設定裡選歌詞服務；同一首歌第二次開啟歌詞立即出現 | | |
| [ ] | 8 | 到期提醒與「重新下載」（可選） | #35 | 手機日期調到到期前 5 天內再開 Sonora，跳出提醒通知；按「重新下載」開啟 Soloist 設定並開始下載。測完把日期調回 | | |
| [ ] | 9 | 新版 Soloist 提示 | #35 | 開 Sonora 時每天最多查一次；Spotify 有新版時設定畫面顯示提示 | | |
| [ ] | 10 | 通知設定捷徑 | #35 | 「通知設定」開啟系統裡 Soloist 通知類別的設定，可在那裡隱藏通知 | | |
| [ ] | 11 | 記錄精簡 | #35 | 複製出來的記錄仍足以判斷問題 | | |
| [ ] | 12 | 電腦連動 | #36 | 先在電腦上從 `claude/security-hardening` 執行 `desktop-extras\install.ps1` 重建電腦版。已配對的手機不必重新配對，仍能看到電腦正在播什麼、互相推送。配對碼只在產生時顯示；按「Make a new code」會解除原本手機的配對 | | |
| [ ] | 13 | App 內更新 | #33 | 有新版時 App 提示更新，下載安裝正常 | | |
| [ ] | 14 | MainActivity 拆分後各設定畫面 | #38 | Soloist 設定、主題、手機本機音樂、伺服器登入、Scrobble 設定、電腦配對與接手播放都能正常開啟和操作 | | |
| [ ] | 14a | 省電：暫停時的反應 | #35 | 暫停後 Sonora 不再每 50 毫秒回報、改為每 20 秒才詢問 Soloist 狀態。播放、暫停、切歌的反應要和以前一樣快；暫停時從別的裝置操作，Sonora 畫面最多約 20 秒後更新 | | |
| [ ] | 14b | 省電：關螢幕後 Wi-Fi 鎖放開 | #35 | 暫停後立刻關螢幕，等 1 分鐘再開。記錄裡要有 `Wi-Fi is no longer held awake` | | |
| [ ] | 14c | 省電：休眠中的閒置停止 | #35 | 暫停後關螢幕 20 分鐘再開，Soloist 應已停止；再點 Spotify 歌曲，Soloist 會重新啟動並出聲 | | |
| [ ] | 14d | 省電：登入後不接收群播 | #35 | 記錄裡登入後要有 `multicast is no longer let in`；Spotify App 的裝置清單裡仍看得到「Sonora Phone Soloist」 | | |
| [ ] | 14e | 整體耗電比較 | — | 同樣播 1 小時（含暫停 20 分鐘），比較 soloist17 與 soloist18 在「設定 → 電池」裡 Sonora 的用量 | | |
| [ ] | 14f | 背景閒置自動關閉 | — | 暫停後回主畫面（或關螢幕）超過 30 分鐘：播放通知消失、Sonora 可被系統結束。再從 App、小工具或車用畫面按播放，從原本的歌和位置繼續 | | |
| [ ] | 14g | 不該關閉的情況 | — | 下列情況超過 30 分鐘都不應關閉：Sonora 畫面開著、播放中、連著車機（Android Auto）、投放到 Chromecast、來電打斷後等待恢復 | | |
| [ ] | 14h | 從最近使用的 App 滑掉 | — | 暫停中滑掉 Sonora：通知立刻消失。播放中滑掉：繼續播放 | | |
| [ ] | 14i | 記憶體不足時釋放 | — | 暫停後開很多大型 App 或遊戲，再回 Sonora：可正常繼續播放（封面重新載入、YouTube 從原位置重新載入） | | |
| [ ] | 14j | Android Auto：Spotify App 不再搶走播放 | #35 | 連上 Android Auto，在 Sonora 播 Spotify 歌曲：由 Soloist 出聲，車機畫面維持 Sonora，不會切到 Spotify。Soloist 已停止時再點歌，等十幾秒後仍由 Soloist 播放 | | |
| [ ] | 14k | Android Auto：停車暫停 15 分鐘以上 | #35 | 在車上暫停超過 15 分鐘再播，Soloist 應未被停止，馬上出聲。記錄裡找 `kept running in the car` | | |
| [ ] | 14l | Spotify 不和其他服務同時播放 | #35 | 播一首 Spotify 歌，再點 YouTube Music 的歌：Spotify 停止，只聽到 YouTube。佇列裡 Spotify 歌後面接 YouTube 歌、自動換歌時也一樣。Soloist 與 Spotify App 兩種情況都要測 | | |
| [ ] | 14m | 不經 Spotify App 登入 Soloist | #35 | 先在 Sonora 登出 Spotify 再登入一次。清除 Soloist 的登入（或重新下載）後啟動 Soloist：幾秒內應自動登入，不必開 Spotify App。失敗時貼上記錄裡 `sign-in:` 開頭的行 | | |
| [ ] | 14n | 沒有 Spotify App 也能用 | #35 | 移除（或停用）Spotify App 後，在 Sonora 播 Spotify 歌曲，由 Soloist 出聲 | | |
| [ ] | 14o | 「Soloist 正在播放」：Sonora 播的歌 | #35 | Soloist 設定 →「Soloist 正在播放」。在 Sonora 播 Spotify 歌：視窗顯示同一首歌的封面、歌名、歌手，進度和 Sonora 播放器一致；播放／暫停、上下首、拖動進度都有作用，Sonora 的播放器跟著變。隨機與循環兩顆按鈕是淡的、不能按 | | |
| [ ] | 14p | 「Soloist 正在播放」：Spotify App 選這支手機播的歌 | #35 | 在 Spotify App（或另一台裝置）選「Sonora Phone Soloist」播歌：視窗即時顯示那首歌和「接下來播放」；在 Spotify App 換歌、暫停，視窗 1～3 秒內跟上。視窗裡的播放／暫停、上一首、下一首、隨機、循環、拖動進度都能控制它。上一首沒反應時附上記錄 | | |
| [ ] | 14q | 「Soloist 正在播放」：不是由這支手機播放時 | #35 | 用電腦或另一支手機的 Spotify 播歌：視窗顯示「目前 Spotify 不是由 Soloist 播放，以下是 Soloist 上次載入的歌。」和「改由 Soloist 播放」按鈕（soloist23 寫成「這支手機」），按下後改由 Soloist 出聲。Soloist 沒啟動時，視窗只顯示「Soloist 尚未啟動，或尚未登入。」 | | |
| [ ] | 14r | Soloist 由 Spotify App／車機播放時，其他 App 出聲 | #35 | 在 Spotify App 或車機選「Sonora Phone Soloist」播歌，再用別的 App（例如 YouTube）播放：Soloist 應停止出聲（不重疊）。回 Spotify App 按暫停再播放，Soloist 應恢復出聲、另一個 App 停下。來電時 Soloist 也應靜音 |
| [ ] | 14s | Soloist 與 Sonora 的其他服務歌曲不重疊 | #35 | Sonora 正在播 YouTube Music 的歌時，從 Spotify App 或車機對 Soloist 按播放：應改由 Soloist 出聲、Sonora 的歌停下；反過來 Soloist 播放中在 Sonora 點 YouTube Music 的歌：Soloist 應靜音。任何時候都不該兩邊同時出聲。若仍重疊，請立刻到 Soloist 設定複製記錄（找 `focus:` 開頭的行） |
| [ ] | 14t | 「Soloist 正在播放」：未登入 Spotify 的提示與登入後的控制 | #35 | Sonora 沒登入 Spotify 時開啟視窗：上方應出現說明與「登入 Spotify」按鈕。按下後完成登入，再開視窗：提示消失，播放／暫停、上下首、隨機、循環、拖曳進度、「改由 Soloist 播放」都應有作用 |

## 二、Soloist 播放

| | # | 項目 | 怎麼測／預期結果 | 結果 | 備註 |
|---|---|---|---|---|---|
| [ ] | 15 | 上一首 | 播放中按上一首 | | |
| [ ] | 16 | 暫停中拖動進度 | 暫停後拖動進度條，再繼續播放 | | |
| [ ] | 17 | 音量 | Sonora 的音量調整作用在 Soloist 的聲音上 | | |
| [ ] | 18 | 播客單集與本機檔案 | 播 `spotify:episode:` 和 `spotify:local:` | | |
| [ ] | 19 | 清單播完後的推薦歌曲 | 清單播完時，Spotify 自動推薦的歌不會短暫出聲 | | |
| [ ] | 20 | 連續跳歌保險 | 連續四首一開始就被換掉時，停止並顯示錯誤 | | |
| [ ] | 21 | 省電模式（Doze） | 長時間背景、關螢幕播放 | | |
| [ ] | 22 | 斷網或切換網路 | 播放中關 Wi-Fi 或切到行動網路 | | |
| [ ] | 23 | 來電與其他 App 出聲 | 來電或其他播放器出聲時暫停；導航語音等短提示時降低音量 | | |
| [ ] | 24 | 佇列裡殘留的歌 | 有殘留時不再往後加歌；殘留的歌輪到時靜音，並換成正確的歌 | | |
| [ ] | 25 | 執行中通知的剩餘天數 | 剩 7 天以內時，通知顯示剩餘天數 | | |

## 三、登入與維護

| | # | 項目 | 怎麼測／預期結果 | 結果 | 備註 |
|---|---|---|---|---|---|
| [ ] | 26 | 重開機後登入保留 | 手機重開機後 Soloist 仍是登入狀態 | | |
| [ ] | 27 | 移除 Spotify App 後播放 | 移除 Spotify App 後仍能由 Soloist 播放 | | |
| [ ] | 28 | 從另一台裝置登入 | 用另一台裝置的 Spotify App 登入手機上的 Soloist | | |
| [ ] | 29 | 90 天到期與重新下載 | 真正到期後重新下載，恢復播放 | | |
| [ ] | 30 | 停止 Soloist 後交回 Spotify App | 停止 Soloist 後播放改由 Spotify App 負責 | | |

## 四、手機和電腦互相推送

| | # | 項目 | 怎麼測／預期結果 | 結果 | 備註 |
|---|---|---|---|---|---|
| [ ] | 31 | 手機推送到電腦上的 Soloist | 電腦開 Sonora 並啟用 Soloist，手機選「電腦上的 Soloist」，電腦出聲。最不確定的是 Spotify 是否允許從手機喚醒閒置中的電腦 Soloist | | |
| [ ] | 32 | 電腦沒開或拒絕時的提示 | 電腦 Sonora 關閉時選「電腦上的 Soloist」，顯示原因（403、404 或失敗），手機繼續播放 | | |
| [ ] | 33 | 電腦的 Spotify 推送到手機 | 電腦 Spotify 選「Sonora Phone Soloist」播放，看手機是否出聲、Sonora 畫面顯示什麼 | | |

## 五、需要其他裝置或其他人

| | # | 項目 | 說明 | 結果 | 備註 |
|---|---|---|---|---|---|
| [ ] | 34 | 其他 Android 版本 | 支援到 Android 8（API 26），目前只測過 API 37 | | |
| [ ] | 35 | 其他廠牌手機 | 目前只測過一支 | | |
| [ ] | 36 | 其他語言的字串 | 中文和英文以外的 19 種語言只經過程式審閱，沒有母語者看過 | | |
| [ ] | 37 | 語言包實際發布 | 用 `scripts/language-packs.py publish` 發布到公開的語言庫 | | |
