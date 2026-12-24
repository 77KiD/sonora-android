# Sonora desktop extras

[繁體中文](README.zh-TW.md) · **English**

This folder holds the features the desktop app has here on top of the official Sonora, in a form that can be added to the official app. The phone app's computer remote, carrying playback over, and reading the computer's likes and recent plays all need the computer to run Sonora with these features.

Sonora has no plugin system, so these features cannot be installed into a copy of Sonora that came from the official installer. Instead, the script downloads the official source, applies these changes and builds a new `sonora.exe` on your computer.

## What is included

| File | Feature |
| --- | --- |
| `patches/0001-…` | **Traditional Chinese, completed**: fills in the Traditional Chinese strings the official app is missing (sonorahq/sonora#2267, under review upstream). |
| `patches/0002-…` | **Linking with the phone app**: the computer takes commands from the phone app on port 47855 of the local network, once paired with a code (five wrong codes lock it for a minute). **Settings → Playback → Phone** shows the code and the address, and so does `sonora link`. The devices menu gains "Play on the phone", and the `here` command brings what another device of the account plays back to the computer. |
| `patches/0003-…` | **The phone reads the computer's library**: the phone can read the current source's likes and recent plays, and like a song by its link. |
| `patches/0004-…` | **Spotify hand-over**: moves the Spotify song playing on the phone to the computer. |
| `patches/0005-…` | **Traditional Chinese for the phone link**: the 9 strings 0002 adds. |
| `patches/0006-…` | **A Favorites page across services**: a Favorites row in the sidebar lists the favorites of every service and the ones the phone sent (kept in `%LOCALAPPDATA%\sonora\favorites.json`); the phone can add and remove favorites, and is told when the computer's change. |
| `patches/0007-…` | **Word of what plays**: a waiting phone is told when the song, its state, like, shuffle or repeat change or the position jumps, so it need not ask every second. |
| `patches/0008-…` | **A sealed link**: the phone no longer sends the pairing code. Each connection opens with the two proving by SRP-6a that they hold it, and what follows is sealed with AES-256-GCM. It needs a phone app with the same change; an older app says the version does not fit. |
| `patches/0009-…` | **The code is not kept**: the computer keeps the pairing code's verifier (`%LOCALAPPDATA%\sonora\link.verifier`) in place of the code. The code is shown when it is made, until Sonora is closed, and `sonora link` prints it only that once; **Make a new code** in the settings replaces it. A code kept by an earlier build is turned into its verifier at start, so a paired phone stays paired, and the phone app needs no change. |
| `patches/0010-…` | **Phones hand songs to one another**: a phone that has Sonora open says who it is as it waits, the computer tells a phone which others wait, and carries a song and its queue from one to another. Needed for the other phones to show in the phone app's playback device menu. |
| `patches/0011-…` | **A row per connected phone**: the devices menu lists each phone that has Sonora open by its name and sends the song to the one picked, not to all of them, and the settings show the phones connected now. Needs `0010`. |

## What you need first

1. **Git**: `winget install Git.Git`
2. **Rust**: `winget install Rustlang.Rustup`. The build installs the Rust version the official source asks for by itself.
3. **The C++ tools of Visual Studio Build Tools**, which Rust needs on Windows. If you do not have them, run `winget install Microsoft.VisualStudio.2022.BuildTools` and tick "Desktop development with C++" in the installer.

Open PowerShell again afterwards. The build needs about 10 GB of disk space, mostly for intermediate files.

## Install

1. Download this repository: **Code → Download ZIP** on GitHub and unpack it, or `git clone` it.
2. Open PowerShell in the `desktop-extras` folder and run:

   ```powershell
   powershell -ExecutionPolicy Bypass -File .\install.ps1 -Run
   ```

3. The first build takes 10 to 20 minutes. When it is done, Sonora opens and the script prints where the program is, by default:

   ```
   %USERPROFILE%\sonora-extras\target\release\sonora.exe
   ```

   Open Sonora from that file from now on (right-click it to make a shortcut for the desktop or the Start menu).

If the official Sonora is already running, quit it first (**Ctrl+Q**, or **Quit** in the tray menu): only one Sonora runs at a time, and a second one only brings the first to the front.

### Options

| Option | What it does |
| --- | --- |
| `-Dir D:\some\folder` | Where the source and the build go. Defaults to `%USERPROFILE%\sonora-extras`. |
| `-Latest` | Applies the features to the latest official version instead of the tested one. When upstream has changed the same code they may not apply, and the script says so. |
| `-Run` | Opens Sonora when the build is done. |

## Pairing with the phone

1. In the desktop app, open **Settings → Playback → Phone** and press **Start pairing**. The code is shown until Sonora is closed and is not kept; **Make a new code** makes another later, and phones paired with the old one then need the new one.
2. On the first start, Windows Firewall may ask whether Sonora may use the network. Allow it on **private networks**, or the phone cannot reach it.
3. Put the phone and the computer on the same network. Sonora on the phone finds the computer when it opens and asks whether to link with it: enter the code there, or start from the **Computer link** card on the streaming services page. What the link does is in the [Computer link](../README.md#computer-link) section of the phone app's README.

## Updating

When upstream releases a new version, run `install.ps1` again in the same folder (add `-Latest` to follow the latest official version). It updates the official source, applies the features again and rebuilds. Builds after the first are much faster.

This build **does not update itself**: Sonora only updates itself when it was installed with the official installer, so the official app never replaces it and takes the features away. For the same reason, do not copy this `sonora.exe` into the official install folder.

## Removing

Delete `%USERPROFILE%\sonora-extras` (or the folder you gave with `-Dir`).

Your accounts, settings and library are kept in Sonora's own data folder, shared with the official app, so deleting the program leaves them alone and they are all still there if you go back to the official app.

## When something goes wrong

| Message | What to do |
| --- | --- |
| `Could not resolve host: github.com` | GitHub could not be reached for a moment. Run the script again once the network works; what was already downloaded is kept. |
| `額外功能和官方最新版衝突` (the features clash with the latest official version) | Upstream changed the same code. Run again without `-Latest` to use the tested version. |
| `有未提交的改動` (there are uncommitted changes) | The source in the `-Dir` folder was edited. Use another `-Dir`, or delete that folder and install again. |
| The build fails with `link.exe` or `MSVC` | The C++ tools of Visual Studio Build Tools are missing; see "What you need first". |

The script's own messages are in Traditional Chinese.

## Notes

- This is not an official version. Before reporting a problem upstream, check whether the official app has it too.
- The tested official version is `4a7c5e9e` (2026-12-11): the features apply to it, and it was fully built and run on Windows.
