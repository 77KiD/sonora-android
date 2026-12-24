## build local-music contract
PlatformBridge.consent(sender) returns false both for a refusal and when the consent screen cannot be started, so the two cannot be told apart. Retag: when startIntentSenderForResult threw, the Java fell back to applyTags(track, changes, false). Built: a consent that cannot start counts as a refusal and nothing is saved. The fallback still applies when MediaStore.createWriteRequest itself throws. Delete: the Java toasted delete_file_failed when starting the consent threw. Built: nothing happens.

## build local-music contract
PlatformBridge.permission() returns false when no window is attached. rationale() then also returns false, so the permission_needed dialog would show. The Java could not get into that state.

## build now-playing contract
PlaybackRepository has no playerAway, so the player's seenVideo() is only videoSeen(false) when it opens. VideoPanel (shell-panels) already reports false while NavState.playerOpen and reports again when the player closes. The playerAway(!foreground) half of seenVideo cannot be sent from here; shell-panels reported the same gap.

## build now-playing contract
TrackArtwork has no ground-colour or tint parameter. The player's cover colours are given by providing a copied LocalPalette around it (muted = the theme's muted, mutedBackground = 0x22FFFFFF). To have the theme's muted, NowPlayingFeature reads SonoraTheme.palette before entering NightTheme and passes it down.

## build now-playing contract
Glyph always draws the default ripple. The old wideDevice and the active view-switch key had their ripple replaced by their background. Here the ripple is kept and clipped to the 12dp and 9dp shapes.

## build now-playing contract
state may not import android.view, so the WaveView (a View) is made and steered by the UI file Wave.kt through PlayerLookRepository (data/nowplaying), not through the ViewModel.

## review local-music outside
data/PlatformBridge.kt:15 and data/core/ActivityBridge.kt:56-57: consent(sender): Boolean merges 'could not launch / no window' (ask returns null) with 'refused' (RESULT_CANCELED). Suggested fix: return Boolean? (null = not launched) or add consentOrNull. local-music would then apply the tags app-only (RETAG) or toast delete_file_failed (DELETE_FILE) on null, as the Java's catch blocks did.

## review local-music outside
data/core/ActivityBridge.kt:60 and :64: permission() returns false and rationale() returns false when no window answered. A caller that follows main-5 §1.11 then shows the 'refused for good' dialog for an unanswered or cancelled request. Suggested fix: permission() should return Boolean? with null when the request was not answered.

## build song-menu contract
None blocking. Overlay.TrackMenu.playlist stands for 'page is detail && shownList != null'. The menu offers 'Remove from this playlist' when playlist != null and its source equals the song's source, so a caller must pass a playlist only from an open detail page of a playlist, as the KDoc says.

## build song-menu contract
SongMenuRepository.catalogHas calls Catalog.has directly, as the card asks. CatalogRepository.has does the same call, so there are now two ways to the same engine call.

## review song-menu outside
app/src/main/kotlin/org/sonora/personal/data/library/EnginePlaylistsRepository.kt:83 (data-library): add(playlist, track) calls change(playlist), so a successful 'Add to playlist' emits PlaylistsRepository.edited, and a detail page showing that same playlist reloads in place. The Java's only caller (addToPlaylist, MainActivity-0.15.java:1581) ran playlistJob with after = null and never reloaded the detail page; it redrew only the playlists or home page. Seen only when a song of playlist P is added to P from P's own detail page. Fix I would make: `change(null) { Playlists.add(c.app, playlist.card(), track) }`. The alternative is to keep it and note it as a deliberate change.

## review song-menu outside
app/src/main/kotlin/org/sonora/personal/data/library/EnginePlaylistsRepository.kt:110-111 with state/app/DefaultAppActions.kt:224-231: for 'Remove from this playlist' the repository emits edited, and the detail page starts reloading before playlistJob raises the playlist_removed toast. The Java showed the toast first and then ran `after` (detailReplace + loadPlaylist). You cannot see the difference in practice, so I would not change it.

## build accounts contract
deezerProfiles' success path cleared deezerFollowed / deezerFollowedAsked, the followed-artists cache of the Artists page, which library-collections owns. No shared repository or contract offers a way to reset it, and rule R9 forbids reaching that package's code, so it is not reset. Library-collections would need to follow something like a Deezer revision or AccountsRepository.services to drop its cache after a profile switch.

## build accounts contract
No contract exposes the sync repository's sticky status-line text (the old searchNotice). That text is needed to do drawActions() exactly after the YouTube account list is read. Solved inside AccountsViewModel as described under spec_differences.

## build accounts contract
MediaServer.name, youtube.name(), account.web() and SpotifyWeb.ready are on no shared repository. They are read in the package's own SignInRepository.details() (on IO) and re-read whenever AccountsRepository.services or SyncRepository.busy changes. A server sign-in done by another package shows its new name only after that package calls accounts.refresh().

## build detail contract
PlaylistsRepository.edited does not say which change happened. The data layer emits it for add() as well as remove(). In the Java only 'Remove from this playlist' reloaded the page; 'Add to playlist' did not. Here, adding a song from the menu to the playlist on screen also reloads that playlist in place.

## build detail contract
DetailUiState is not a contract type. I added fields the brief does not list (metaSource, table, order, reloads). They exist because the source label is a resource that the page resolves (R7), and because the sorted and filtered table is built in the ViewModel (R14).

## build detail contract
LibraryRepository.sortOf reads the stored order synchronously, and sorted() is a suspend function. As a result, the page's state is null (nothing is drawn) until the first sort when the stored detail order is not the default.

## review accounts outside
app/src/main/kotlin/org/sonora/personal/data/services/EngineSyncRepository.kt line 243 (writing sync_status) and data/Repositories.kt SyncRepository: no flow says that a status text changed. Fix: add a counter to SyncRepository, for example `val statusChanged: StateFlow<Long>`, and bump it right after each putString("sync_status"). AccountsViewModel (state/accounts/AccountsViewModel.kt line 89) would then add it to the combine that drives `extra`. Another fix: let EngineAccountsRepository.refresh() (line 56) always emit, for example with a revision field.

## review accounts outside
Deezer followed-artists cache (owner library-collections): main-3 §1.11 and MainActivity-0.15.java line 2790 reset deezerFollowed and deezerFollowedAsked after a profile switch. No contract lets accounts ask for that. Fix in library-collections: when its Deezer followed artists are next shown after a Deezer sync ends (SyncRepository.busy loses "deezer") or after HomeRepository.forget("deezer"), clear and ask again. Another fix: add a shared signal such as `AccountsRepository.profileSwitched: SharedFlow<String>` that SignInRepository.switchDeezer emits.

## review detail outside
app/src/main/kotlin/org/sonora/personal/data/library/EnginePlaylistsRepository.kt line 84 (`add`): it passes `playlist` as `songsOf`, so `edited` fires after 'Add to playlist' and the open detail page reloads; the Java did not (MainActivity-0.15.java 1581). Suggested fix: `change(null) { Playlists.add(...) }`, so only `remove` (line 87) emits, and the KDoc of PlaylistsRepository.edited in data/Repositories.kt should say 'a playlist a song was removed from'. Another fix would be for song-menu to send the reload itself, but no contract allows that. The detail card's sentence 'reloads whenever PlaylistsRepository.edited emits the shown playlist' should be brought into line with whichever fix is chosen.

## review library-songs outside
app/src/main/kotlin/org/sonora/personal/ui/components/SortButton.kt, line 76 (the PopupItem action `settings.set(list, order.stored)`). Picking the order that is already ticked does not scroll the page to the top as the Java did (MainActivity-0.15.java line 456). Suggested fix: add an optional `onPicked: () -> Unit = {}` parameter that the item calls after settings.set, whether or not the value changed. Songs, Favorites and Detail would then pass `{ scope.launch { listState.scrollToItem(0) } }`, and the scroll would wait for the re-sorted list when the value changed.

## build home contract
HomeFeed/FeedSection come from data-core's sectionOf, which drops a section with no showable items. Java's mixable() still counted such a section (non-empty title, empty items) toward the 6 of MIXED. Here it does not, so a feed whose early shelves are empty can show a later shelf the old page left out. This cannot be fixed outside data-core.

## build home contract
AppActions / HomeRepository give no 'is any home feed loading' flag. The page combines the four feed(provider) flows (youtube, spotify, applemusic, deezer). The old homeLoading only ever held these four.

## build home contract
There is no shared 'anyone signed in' value. The ViewModel ORs AccountsRepository.services[...].signedIn for spotify, youtube and the six MediaServer.KINDS, which are listed in state/home because MediaServer may not be named outside data.

## build downloads-radio contract
DownloadsRepository has only clear(), not clear(tracks). integration-todo.md asks for clear(tracks) with the list counted when the dialog opened. Solved inside my own files with data/downloads/KeptSongs.kt (Container.removeKept), which calls DownloadsRepository.remove per song. Once clear(tracks) exists, DownloadsViewModel.clear can call it instead.

## build downloads-radio contract
There is no shared way to keep a Compose form out of autofill. Compose 1.8.2 has no ContentType that opts out, and BasicTextField is autofillable through its onAutofillText action. Built: inside the Add a station dialog's content, LocalView (the dialog window's own compose view) gets IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS while the dialog is shown.

## review home outside
app/src/test/kotlin/org/sonora/personal/MainActivityTest.kt:21 (app-shell): the test is still named theWindowComposesWithoutAnyScreenPackage, but since this package its assertion (line 26) checks that the Home placeholder is gone. Fix I would make: rename it to theWindowComposesAndHomeReplacesThePlaceholder. The assertion itself is right, and the test passes under Robolectric (run again in this review).

## build library-collections contract
The Deezer profile switch (accounts package, SignInRepository.switchDeezer) cannot tell FollowedArtistsRepository to drop its Deezer list. The old code did `deezerFollowed=null; deezerFollowedAsked=false; showRows()`. R9 forbids the accounts package from calling this package. Effect: if the Artists page is open while the profile is switched, it keeps the old profile's followed Deezer artists until the page is opened again or pulled down. Every new opening asks again, as before.

## build library-collections contract
No contract has the old `subscribing` flag in the shared spinner's busy set (AppActions.refresh). Solved inside the package: the Artists page's onRefresh suspends until the YouTube Music follow list has been read.

## build library-collections NOT DONE
No unit tests were written (they are optional).

## build scrobbling contract
No shared contract can start ScrobbleLoginActivity, because R1 lets only data/ name an engine class. ScrobblingRepository.approve(service, step) therefore builds the intent itself and calls c.platform.forResult. The ViewModel holds the service and the typed values (the old scrobbleFor and scrobbleTyped) while it waits for that call.

## review library-collections outside
app/src/main/kotlin/org/sonora/personal/data/accounts/SignInRepository.kt about line 283 (switchDeezer, after forgetLibrary / c.home.forget): the Java profile switch (MainActivity-0.15.java 2790) also set deezerFollowed = null and deezerFollowedAsked = false. Here nothing drops the Deezer follow list held by library-collections' FollowedArtistsRepository. After a profile switch, the Artists page shows the old profile's followed Deezer artists until the next answer arrives. Suggested fix: add a shared way to forget a service's followed artists, for example a `forgetFollowed(source)` on a shared repository or an event that FollowedArtistsRepository listens to, and call it there. library-collections would then clear `deezer` to null in its state. This cannot be done inside this package without reading the accounts package's prefs (`deezer`/`profile`).

## build desktop-link contract
DesktopRepository.syncLibrary() cannot answer 'nothing' for a call made while a sync runs. The Java returned silently in that case. Solved by checking link.value.syncing before the desktop_syncing toast, and by not toasting a Failed whose message equals text(R.string.desktop_syncing).

## build desktop-link contract
No Overlay exists for the pairing dialog alone. The device menu's pair row and the offer's Link must open it. The pair row uses Overlay.DesktopActions, which decides paired / not paired once when it opens. The offer holds its own pairing dialog in the Background, so a pairing made elsewhere in between does not turn it into the link actions.

## build desktop-link contract
The Background's ViewModel store lives as long as the window, so the pairing ViewModel opened from the offer outlives the dialog. Solved inside DesktopPairViewModel with start() (once per opening) and closed() (resets the fields, cancels the look, and bumps an opening counter so a late answer of an earlier opening is not written into the next one; its toast still shows).

## build desktop-link contract
R4 says work that outlives a screen is launched inside a repository on scopes.app. The two result toasts are launched on c.scopes.app from state/desktop instead: the card allows DeviceMenuRepository only Casting.can and SpotifyWeb.ready, and DesktopRepository leaves the result toast to the caller.

## review desktop-link outside
app/src/main/kotlin/org/sonora/personal/data/playback/EngineDesktopRepository.kt:37 (used at line 392) imports org.sonora.personal.ui.theme.sourceLabel, so a data file imports from ui. Architecture section 2 says the arrows point down only. Fix: in data-desktop's file, keep a private copy of the source-to-string-id mapping used to build the desktop_synced toast, or move sourceLabel into a data-level contract file (for example data/Models.kt) and have ui/theme/Brand.kt delegate to it.

## build search contract
PageScaffold's header does not scroll, so the page title R.string.search and the box both sit in the header and stay above the list. In the Java the title and the box scrolled with the rows.

## build search contract
Genre has only title and json, so the tile's stripe colour is carried in a model of my own in data/search (ExploreTile(genre, color), ExploreSection(title: UiText, tiles)). The genres list lives in the app-scoped SearchViewModel, as section 5.9 says.

## build search contract
sourceLabel() is in ui/theme, which data may not import. SearchRepository builds the 'search failed' notice with its own private copy of the source to string-id mapping (labelOf).

## review search outside
state/Navigation.kt AppNavigator (line 126): no way to change the page without open(). The browse tiles therefore save last_page and clear the notice, which the Java did not do (main-1 EASY TO MISS 22). Possible fix: an AppNavigator.switchTo(destination) that does not write Prefs.LastPage or clear the notice, implemented in state/app/NavViewModel.kt. This would change the contract, so it was not done.

## build settings-playback contract
No shared repository gives MediaServer.hiRes / YouTubeAudio.quality, MediaServer.format, MediaServer.ready for the format row, YouTubeAudio.LIMITS / limit / cached / clear, or Tuning. All of them are in my own TuningRepository (data/playbacksettings), obtained with Container.single. Whether the format row shows is read again when AccountsRepository.services emits and whenever the tab is composed.

## build casting contract
Overlay.CastTo / Overlay.PickPlayer cannot say 'open the panel for player X' as a separate overlay, so the Jellyfin remote panel lives inside the PickPlayer overlay entry, and after a successful Cast send the CastTo overlay dismisses itself and shows Overlay.CastControls.

## build casting contract
An overlay that is still working but shows no dialog (players loading, a song being sent, a Cast connection under way after the picker was cancelled) is still the topmost overlay: a back press then pops it (navigator.back) instead of acting on the page as in the old app, and the panel that would have opened afterwards does not. No contract lets an overlay pass the back key through; not solvable in my files.

## build language-updates contract
Overlay.LanguagePicker and Overlay.UpdateCheck lead to dialogs that come after an async step (the published pack list, the update check result). An overlay entry cannot easily outlive that step without catching the back key while it draws nothing. Solved inside the package: both overlays are pure actions. They call LanguageViewModel.open() or UpdateViewModel.check(true) on ViewModels obtained with appViewModel under fixed keys ('language-updates:language', 'language-updates:update'), then dismiss. LanguageFeature.Background() reaches the same instances and draws every dialog. This uses appViewModel, which section 5.9 limits to state the old file kept in activity fields; languagesAsked and updateAsking were such fields.

## build language-updates contract
Feature.Background() has no signal for 'activity created', and it is recomposed after a pack change under key(strings.revision). Built: the automatic check is guarded by System.identityHashCode(LocalContext.current), so it runs once per activity instance.

## build language-updates contract
Section 10.3 item 3 asks for a grep for getSharedPreferences. UpdatesRepository uses c.app.getSharedPreferences("updates", 0). It is under data/ and section 7 makes this package the owner of that file, so R1 allows it.

## review casting outside
ui/app/Hosts.kt and state/app/NavViewModel.kt (back(), about line 95): an overlay entry that draws nothing (an action still running) is dismissed by Back like a visible dialog. The fix I would make is a way for an overlay to say it is invisible: a flag on OverlayEntry, or an AppNavigator.hide(id)/unhide. back() would then skip such entries, so Back goes to the page and the work can still open its dialog later. This affects casting (PickPlayer, CastTo) and any other pure-action overlay that waits.

## build settings contract
No Overlay for the themes package's community browser (exploreThemes), so the Appearance row 'Explore community themes' cannot open it. Worked around with LocalActions.openUrl(THEMES_URL). An Overlay.ExploreThemes offered by ThemesFeature would restore the old behaviour.

## build settings contract
No shared way to call lyricsChanged() (drop held lyrics) after a lyric pref changes (karaoke, romanized, romanized_scripts, traditional). The lyrics package must observe those prefs itself; nothing in the contracts says it does.

## review settings outside
app/src/main/kotlin/org/sonora/personal/state/Navigation.kt ~line 94 (Overlay list): add `data object ThemeBrowser : Overlay // themes: exploreThemes()`, drawn by ThemesFeature. Then AppearanceSettings.kt's 'a:explore' row should call navigator.show(Overlay.ThemeBrowser) instead of actions.openUrl(THEMES_URL).

## review settings outside
lyrics package (not in this working copy): collect Prefs.KaraokeLyrics, RomanizedLyrics, RomanizedScripts, TraditionalLyrics and LyricServices, and drop the lyrics it holds plus its lyricKey when any of them changes (the old lyricsChanged()). No contract carries this.

## review settings outside
now-playing package (PlayerLookRepository, not in this working copy): re-arm waveFailedShown and re-apply waveLive() on every setWaveLive call, not only when Prefs.WaveLive changes value. One way is a counter or event in a shared repository that settings can bump. No contract exists for it today.

## review settings outside
data/core/ActivityBridge.kt line 60: permission() turns a null from permissions.ask ('no window / nobody answered') into false, the same as a refusal. A tri-state answer (Boolean?) would let setWaveLive store nothing in that case, as the Java did.

## build themes contract
No Overlay or Slot lets the settings package open the community themes browser (exploreThemes). The settings package (s-a, AppearanceSettings.kt) draws its own 'Explore community themes' row, which calls actions.openUrl(THEMES_URL) and opens the phone's browser. In the Java this row opened the in-app browser, which is reachable now only from the strip's '+' card. Fix: add an overlay such as Overlay.ExploreThemes for themes to handle (ThemesViewModel.explore() is ready), or let Slot.ThemeStrip include the row and have settings drop its own. I did not draw the row, to avoid showing it twice.

## build themes contract
Slot.ThemeStrip and Overlay.ThemeOffer cannot reach the browser's state. It is shared through an appViewModel (ThemesViewModel) used by the slot, the overlay and Background(); the Feature table does not list Background for themes.

## review themes outside
s-a (settings package) app/src/main/kotlin/org/sonora/personal/ui/settings/AppearanceSettings.kt:36: the 'Explore community themes' row calls actions.openUrl(THEMES_URL), so it opens the external browser. In the Java (appearanceSettings, main-4 §1.9.2) that row calls exploreThemes(), the in-app themes browser. No contract lets settings open the browser. Suggested fix: add `data object ThemeBrowser : Overlay` to state/Navigation.kt; ThemesFeature lists it in overlays and on OverlayContent calls ThemesViewModel.explore() and dismisses the entry, or draws the browser itself; settings calls navigator.show(Overlay.ThemeBrowser).

## build lyrics contract
No contract lets the settings package tell lyrics that a lyric setting changed (the old lyricsChanged() call). Solved inside data/lyrics by watching the five prefs.

## build lyrics contract
traditionalLyrics() depends on the window's locale, which the data layer does not have. LyricsViewModel.watch(locale) receives LocalConfiguration.current.locales[0] from the composables and passes it to the repository.

## build lyrics contract
Slot.Lyrics is composed only in lyrics mode, and no contract tells lyrics whether the full screen player is open. Solved with Feature.Background() reading LocalNavigator.state.playerOpen.

## build server-login contract
No shared repository offers MediaServer sign-in, library choice or plexUse. Under rule R1 they are in this package's own ServerLoginRepository, reached through Container.single as Container.serverLogin.

## build server-login contract
The Plex servers that plexFinish returns are JSONObjects. To keep JSON out of state and ui (R2), they become the data class PlexServer(name, token, uris, client), and the JSON is rebuilt in data for MediaServer.plexUse. PlexServer.toString leaves the token out. The Plex pin and the Tidal device JSON never leave the repository, because begin and finish run in one suspend function that passes the link or code back through a callback.

