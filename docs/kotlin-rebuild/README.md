# Working papers of the Kotlin rebuild

These files steer the rebuild of the interface in Kotlin and Jetpack Compose on the branch
`claude/kotlin-rebuild`. They are working papers, kept here so that the work can be taken up again; they are
not part of the app and can be deleted once the rebuild is merged.

| file | what it is |
|---|---|
| `main-1.md` ... `main-5.md` | what the old `MainActivity.java` did, by line range |
| `main-6.md`, `main-0.15.diff` | what main 0.15.0 added to the old window, and the diff it came as |
| `architecture.md` | the layers, the files, the rules and the shared contracts |
| `packages.json` | the 13 foundation packages and 19 screen packages, each with its files and brief |
| `BUILDER.md`, `cards/` | the instructions every builder follows and one card per package |
| `contract-changes.md`, `foundation-notes.md` | what the builders found out about the shared code |
| `reports/` | each finished package's report, and the reviews of the Java-to-Kotlin conversion |
| `conversion-results.json` | the reports of the first seven conversion groups |
| `screens-issues.md`, `integration-todo.md` | what the screen packages left for integration, and the wiring it needed |
| `reports/integration.json` | the integration run: triage, the three fix groups and their checks, whole-app checks, the final audit and repair |

The papers name paths under `/home/user/kt-spec/` and working copies under `/home/user/kt-work/`: that is where
they lived while the work ran. To take the work up again, copy this directory to `/home/user/kt-spec/` and put
the old activity beside it as the reference the cards speak of:

    git show 6304af2:app/src/main/java/org/sonora/personal/MainActivity.java > /home/user/kt-spec/MainActivity.java
    git show f613b59:app/src/main/java/org/sonora/personal/MainActivity.java > /home/user/kt-spec/MainActivity-0.15.java
    git show f613b59:app/src/main/java/org/sonora/personal/LyricRow.java > /home/user/kt-spec/LyricRow.java

## Where the work stands

Done, in this order, each package built by one agent and reviewed against the old Java by another:

- Every engine class is Kotlin (55 classes); all nine conversion groups were reviewed, with one finding, fixed.
- The 12 foundation packages, reviewed and repaired (13 repairs), and six fixes to the shared contracts.
- `app-shell`: `MainActivity.kt` and the window replace `MainActivity.java` and `LyricRow.java`; there is no Java
  left in the app.
- The 19 screen packages in two lanes, merged without conflicts.
- Integration: 138 reported issues triaged (12 fixed in three verified groups, 10 already resolved, 116 accepted
  with reasons), the features named in a literal list for R8, lint errors cleared, `PullRefresh` removed, a
  Robolectric test that opens every page, overlay and slot of the real window, and a final two-lens audit
  (8 findings, 7 real and fixed).
- 167 unit tests pass; `assemblePreview` and the minified `assembleRelease` (unsigned) build.

Left: testing on a phone (nothing has run on a device yet), the fixes that testing turns up, and the merge into
main. Five bundled light themes do not load because their files carry status colour keys that `Themes.KEYS` does
not accept; that predates the rebuild. `swiperefreshlayout` stays a dependency because other libraries bring it in.
