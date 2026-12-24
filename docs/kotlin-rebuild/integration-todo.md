# Integration to-do (after merging kt/s-a and kt/s-b into claude/kotlin-rebuild)

From the contract fixes in 79e0942 (screen lanes were built on an older base and cannot use these yet):
- downloads-radio: the clear-downloads confirmation must call `DownloadsRepository.clear(tracks)` with the list it
  counted when the dialog opened (Java clearDownloads, MainActivity-0.15.java 1504-1507), not `clear()`.
- accounts and settings: also collect `SyncRepository.statusRevision` and read `status(source)` again when it changes,
  so the first part of a sync shows at once (Java redrew after each part, ~3466).
- Check that nothing in the screens reads `PlaybackState.shuffle` where the phone's own shuffle is meant
  (`phoneShuffle`), and that FeedCard callers do not rely on `playlist.album` for the card line (`albumLabel`).
- The app-shell's MainActivityTest asserts "Home is not built yet"; the home package must have updated it.
