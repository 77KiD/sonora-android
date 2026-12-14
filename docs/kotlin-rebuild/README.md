# Working papers of the Kotlin rebuild

These files steer the rebuild of the interface in Kotlin and Jetpack Compose on the branch
`claude/kotlin-rebuild`. They are working papers, kept here so that the work can be taken up again; they are
not part of the app and can be deleted once the rebuild is merged.

| file | what it is |
|---|---|
| `main-1.md` ... `main-5.md` | what the old `MainActivity.java` did, by line range |
| `architecture.md` | the layers, the files, the rules and the shared contracts |
| `packages.json` | the 13 foundation packages and 19 screen packages, each with its files and brief |
| `BUILDER.md`, `cards/` | the instructions every builder follows and one card per package |
| `contract-changes.md`, `foundation-notes.md` | what the builders found out about the shared code |
| `reports/` | each finished package's report, and the reviews of the Java-to-Kotlin conversion |
| `conversion-results.json` | the reports of the first seven conversion groups |

The papers name paths under `/home/user/kt-spec/` and working copies under `/home/user/kt-work/`: that is where
they lived while the work ran. To take the work up again, copy this directory to `/home/user/kt-spec/` and put
the old activity beside it as the reference the cards speak of:

    git show 6304af2:app/src/main/java/org/sonora/personal/MainActivity.java > /home/user/kt-spec/MainActivity.java

## Where the work stands

Done: every engine class is Kotlin; the foundation packages `contracts`, `data-core`, `data-library`,
`data-playback`, `data-desktop`, `data-services`, `components`, `components-dialogs`, `components-pages`,
`components-songs`, `shell-panels` and `app-actions` are built and merged.

Next: `app-shell` (it replaces `MainActivity.java`), then the 19 screen packages in two lanes (the lane of each
is on its card), then integration, and the review of the seven conversion groups not yet reviewed (library,
server, link, youtube, spotify, look, scrobble).
