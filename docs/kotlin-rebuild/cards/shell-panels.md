# Work package `shell-panels`: Shell panels: sidebar, portrait mini player, landscape player bar, queue panel and drawer, video panel

Kind: foundation.
Working copy: `/home/user/kt-work/f-ui` (branch `kt/f-ui`).

Built before you and present in the working copy: contracts, components, components-dialogs, components-songs.

## Files you own

Paths under `app/src/main/kotlin/`. You may add more files inside directories that are wholly yours (a screen package owns its `ui/<dir>/`, `state/<dir>/`, `data/<dir>/`).

- `org/sonora/personal/ui/app/Sidebar.kt`
- `org/sonora/personal/ui/app/MiniPlayer.kt`
- `org/sonora/personal/ui/app/PlayerBar.kt`
- `org/sonora/personal/ui/app/QueuePanel.kt`
- `org/sonora/personal/ui/app/VideoPanel.kt`

## Covers

- architecture.md §5.12 (the shell's panels)
- main-1 §1.2 (queue button), §1.3; index: videoPanel, videoTitle, playerPanel, nowTitle, nowArtist, timeLeft, timeRight, nowCover, nowHeart, progress, toggle, shuffle, repeat, createBar, sideScroll, sideQueueScroll, sideMenu, sideQueue, queuePanel, barQueue
- main-2 §1.20; index: createPlayer
- main-3 §1.14 (the device key); index: barDevice, showDeviceKeys
- main-4 §1.16; index: navigation(), fillMenu, navLabel, navRow
- main-5 §1.1, §1.2, §1.9; index: navItem, showQueue, sheetQueue, sheetQueueScroll, showVideo, seenVideo, releaseVideo

## Brief

Composables with the signatures of architecture §5.12, placed later by app-shell. SidebarContent: logo (upright only), page rows with the open page marked, library rows, pinned rows (tap = LocalActions.openPin, long press = Overlay.PinMenu with the row's bounds) or the hint; the Search row opens Destination.Search(focus = true) (the old openSearch: focus and keyboard), every other row its destination. PortraitSidebar = SlideDrawer + SidebarContent. MiniPlayer (main-2 §1.20) and PlayerBar (main-1 §1.3): cover, title (R.string.nothing_playing without a song; the preview mark while PlaybackState.preview), artist line (R.string.desktop_playing_there with PlaybackState.computer while following), time labels and SeekBar from PlaybackProgress, keys through PlaybackRepository, where the play key first calls LocalActions.requestNotificationPermission() and then toggle(); heart, device key only while desktop.link.paired (Overlay.DeviceMenu with its bounds), lyrics key = navigator.openPlayer(PlayerMode.Lyrics), queue key (Prefs.QueueOpen sideways, Overlay.Queue upright), full screen key = navigator.openPlayer(). QueuePanel: the sideways column: the heading R.string.queue, then VideoPanel, then QueueList. QueueDrawer: SlideDrawer from the right with QueueList. VideoPanel (main-5 §1.9): draws nothing unless PlaybackState.video, the song is a YouTube song and Prefs.ShowVideo; the title line with the close key (R.string.stop -> playback.stop()); AndroidView hosting playback.videoView() re-parented safely, 16:9 of its width, at most 150dp high sideways with the queue folded; videoSeen reporting, release on dispose. Everything reads PlaybackRepository flows; nothing is pushed in.
