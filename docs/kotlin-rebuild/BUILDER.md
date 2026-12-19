# Instructions for every builder of the Compose interface

You are one of several engineers rebuilding the interface of Sonora for Android (`org.sonora.personal`) in
Kotlin and Jetpack Compose. The old interface is one Java file of 4451 lines, `MainActivity.java`, that builds
every view in code. It is being replaced. The product must not change: the same screens, navigation, wording,
sizes, colours and behaviour. The engine (playback, library, services) is already Kotlin and is not changed.

You build exactly one work package. Your card (`/home/user/kt-spec/cards/<key>.md`) names the files you own,
what they rebuild and where you work.

## Read, in this order

1. `/home/user/kt-spec/architecture.md` lines 1-223 (sections 1 to 4): facts, layers, files, rules. Binding.
2. Your card.
3. In `architecture.md`: the parts of section 5 (contracts, lines 225-1475) your card names and any other you
   use; section 6 (lines 1476-1630) where it touches your package; section 7 (storage) if you read or write
   anything stored; the rows of section 8 (lines 1659-1815) that name your key (`grep -n "<key>"`); section 9
   (what is NOT rebuilt); section 10.3 ("Done means").
3b. `/home/user/kt-spec/foundation-notes.md`: what the builders of the foundation reported about the shared code
   (parameters a caller must pass to keep the old look, overloads that were added, things a caller must not do
   twice). Read all of it; it is short and saves you from known traps.
4. The spec sections your card lists under "covers": `/home/user/kt-spec/main-1.md` ... `main-5.md`. Read the
   "EASY TO MISS" part of a spec for every member you rebuild.
4b. `/home/user/kt-spec/main-6.md`: three things main gained after the specs were written (0.15.0). It names the
   packages each belongs to. If yours is one of them, also read `/home/user/kt-spec/main-0.15.diff` in full.
5. The old code, `/home/user/kt-spec/MainActivity.java`, wherever a spec leaves something open. Where a spec and
   the Java differ, the Java is right; build what the Java does and report the difference.
   `MainActivity.java` is the file the specs' line numbers refer to; `MainActivity-0.15.java` is the same file
   as it is now on main, with the three additions of `main-6.md`. For behaviour the 0.15 file is the final word.
6. The code already in your working copy. It is the truth for every signature:
   - the contract files (`data/Models.kt`, `data/Repositories.kt`, `state/Navigation.kt`, `ui/...`): where they
     differ from section 5, the files are right (`/home/user/kt-spec/contract-changes.md` lists the differences,
     if that file exists);
   - the engine classes in `app/src/main/kotlin/org/sonora/personal/*.kt`: read the real declaration of every
     engine member before you call it (nullability, `@JvmStatic`, `@Throws`); do not call from memory;
   - resources in `app/src/main/res` (`values/strings.xml`, `drawable/`): use only names that exist.

## Rules of the work

- Work only in the working copy on your card, on the branch that is checked out there. Do not switch branches,
  do not push, do not touch any other directory under `/home/user`.
- Start with `git status --short` in your working copy. It should be empty. If it shows files of your own
  package, an earlier builder of this same package was interrupted: read them, keep what is right and finish the
  work. If it shows anything else, stop and say so in your report.
- Create and edit only the files your card gives you (and, optionally, unit tests for them under
  `app/src/test/kotlin/org/sonora/personal/<same sub-package>/`). Nothing else: no contract file, no engine
  class, no resource, no Gradle file, no file of another package. If a contract is wrong or lacks something,
  solve it inside your own files (rule R1 tells how) and name it under `contract_problems` in your report.
- Build everything your card and the specs describe. No `TODO`, no stub, no placeholder of your own, no
  behaviour left "for later". What you truly cannot build goes under `not_done` with the reason.
- No new string, drawable or other resource.
- Comments are plain English sentences that say why, as in the existing code. No banner comments.
- Do the work yourself: do not start subagents or workflows.
- Compile with:
  `cd <working copy> && source /home/user/kt-env/env.sh && sh ./gradlew :app:compilePreviewKotlin -q --offline 2>&1 | grep -E "^e: |FAILED|What went wrong" -A3 | head -80; git checkout gradlew`
  Another builder may be compiling in another working copy at the same moment, so a build can take minutes.
  Never stop Gradle or Kotlin daemons (`--stop`, `pkill`, `kill`): they are shared. Never run a build without
  `--offline`. Compile until there is no error; warnings you introduced that point at a real mistake are fixed.
- Before you finish, run the checks of section 10.3 item 3 over your files and fix what they find.
- Commit your files, and only those, on the checked-out branch:
  `git add <your files> && git commit -q -F <message file>` with a message of this shape (subject under 70
  characters, body in plain sentences, then the two trailer lines exactly):

  ```
  feat(ui): <what this package adds>

  <two to five sentences: what the files do and any decision worth knowing>

  Co-Authored-By: Claude Fable 5.2 <noreply@anthropic.com>
  Claude-Session: https://claude.ai/code/session_01XVtVXdvTaQgRpjsFi5ToTh
  ```
  `git status --short` must be empty afterwards.

## Report

Your last message is the report, as data: the files written, whether the compile passed (with the last error
lines if it did not), the commit id, `spec_differences` (where the Java and a spec differ, and what you built),
`contract_problems`, `not_done`, and `doubts` (what you could not check or are unsure of). Be exact and short;
say plainly what you did not verify. Nothing was run on a phone, so do not claim that anything works on one.
