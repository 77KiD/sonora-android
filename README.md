<div align="center">

<img src="docs/icon.svg" width="88" alt="">

<h1>Sonora Android</h1>

<p><b>All your music services in one player.</b><br>
An unofficial Android port of the desktop app <a href="https://github.com/sonorahq/sonora">Sonora</a>, made to be sideloaded.</p>

<p><a href="https://github.com/77KiD/sonora-android-languages/releases/latest"><img alt="Release" src="https://img.shields.io/github/v/release/77KiD/sonora-android-languages?label=release&color=e8384f"></a> <img alt="Android 8.0+" src="https://img.shields.io/badge/Android-8.0%2B-3ddc84?logo=android&logoColor=white"> <a href="COPYING"><img alt="GPL-3.0-or-later" src="https://img.shields.io/badge/license-GPL--3.0--or--later-blue"></a></p>

<p><a href="README.zh-TW.md">繁體中文</a> · <b>English</b></p>

<p><a href="https://github.com/77KiD/sonora-android-languages/releases/latest"><b>Download the APK</b></a> · <a href="#install">Install</a> · <a href="#desktop-extras">Desktop extras</a> · <a href="#build">Build</a> · <a href="languages/">Languages</a></p>

</div>

<p align="center">
  <img src="docs/screenshots/en/home.webp" width="230" alt="Home: each service's own recommendations">
  <img src="docs/screenshots/en/now-playing.webp" width="230" alt="Now playing">
  <img src="docs/screenshots/en/lyrics.webp" width="230" alt="Synced lyrics with their romanization">
</p>

YouTube Music, Spotify, TIDAL, Apple Music, Deezer, your own Jellyfin / Plex / Subsonic server, the files on your phone and internet radio, all in one app, with one library, queue, lyrics view and equalizer for every one of them.

> **No ads, no tracking.** The app has no built-in analytics or tracking libraries, and sign-in data stays on the phone.

## Highlights

- **Many sources, one library**: songs, albums, artists and playlists from eight kinds of source sit together, or you can look at a single service.
- **Each service's own home page**: YouTube Music, Spotify, Apple Music and Deezer each have their own recommendations page, and Deezer also has Flow and its daily picks.
- **Playback that doesn't stop**: the next song is ready in advance and follows without a gap (Spotify songs are joined by the Spotify app itself); a broken stream picks up where it stopped; when the music runs out, similar songs follow.
- **Better sound**: a 10-band equalizer, loudness normalization, crossfade, and quality up to lossless and Hi-Res (depending on the service and plan).
- **Goes with you**: background playback, notification and lock screen controls, a home screen widget, Android Auto, Google Cast, and a link to desktop Sonora to carry on playing there.
- **Looks like yours**: dark and light themes plus the desktop app's theme files, installable from the community themes; the interface comes in 21 languages.

## Screenshots

<details>
<summary>More screenshots</summary>

<p align="center">
  <img src="docs/screenshots/en/library.webp" width="230" alt="Library">
  <img src="docs/screenshots/en/search.webp" width="230" alt="Search results">
  <img src="docs/screenshots/en/browse.webp" width="230" alt="Browse and genres on the search page">
</p>
<p align="center">
  <img src="docs/screenshots/en/accounts.webp" width="230" alt="Streaming services and accounts">
  <img src="docs/screenshots/en/drawer.webp" width="230" alt="Side menu">
  <img src="docs/screenshots/en/settings.webp" width="230" alt="Settings">
</p>
<p align="center">
  <img src="docs/screenshots/en/lyrics-settings.webp" width="230" alt="Lyrics settings: romanization and writing systems">
</p>
<p align="center">
  <img src="docs/screenshots/widget.jpg" width="460" alt="Home screen widget">
</p>

</details>

These screenshots show the English interface; the [Traditional Chinese README](README.zh-TW.md) shows the Traditional Chinese one. The app comes in 21 languages.

## Technology

The whole app is written in Kotlin, with its interface in Jetpack Compose. YouTube Music's account, library and search use the original project's Rust library `ytmusic-rs`, built as a native library and called through JNI. Spotify goes through its public Web API, and songs play in the official Spotify app.

The app also links the official core, [sonora-core](https://github.com/sonorahq/sonora-core), the way the official phone apps do: the build fetches the Android library sonora-core publishes for the commit in `core.pin`, checks its SHA-256, and compiles none of it (`./gradlew pinCore -Pcommit=<commit>` moves the pin). For now the app still does its own work with its own code, and the core starts only when **Settings → Official core** is tapped, which lists the services it can sign in to. It needs Android 9 and an arm64 phone, and adds about 17 MB to the APK.

The version number comes from `app/build.gradle`: it starts at `versionBase`, and the last digit goes up by one every 10 commits.

## Audio sources

| Source | Sign-in | Playback | Likes written back | Playlist editing | Download |
|---|---|---|---|---|---|
| YouTube Music | Google's website inside the app | Audio only (songs with no stream URL are fetched whole over SABR), or video (WebView) | Yes (thumbs up) | Yes | Yes |
| Spotify | Your own Client ID, see [SPOTIFY-SETUP.en.md](SPOTIFY-SETUP.en.md) | The Spotify app on the phone (App Remote) | Yes | Yes | No |
| TIDAL | Device code | A single FLAC / AAC file, or DASH segments for Hi-Res | Yes | Yes | No |
| Apple Music | Apple's website inside the app | Whole songs through the phone's own Widevine; a 30-second preview when that is not available | Yes | Yes | No |
| Deezer | Deezer's website inside the app | Whole songs (as on desktop, Hi-Res / FLAC / MP3 depending on the plan); a 30-second preview when the plan does not include them | Yes | Yes | No |
| Jellyfin / Plex / Subsonic | An account on your own server (Plex can also use a PIN) | Original file or transcoded | Yes | Yes | Yes |
| Local music | None | Files | n/a | Yes (with M3U import and export) | n/a |
| Internet radio | None | Stream | n/a | n/a | No |

Some deliberate limits:

- **Deezer audio** is fetched and decrypted by Sonora itself, as the desktop app does. It is held only in the app's private cache while it plays, never kept, and cannot be downloaded. This is not a way Deezer offers to third-party apps: it may breach Deezer's terms of use and may stop working at any time. Judge for yourself.
- **Spotify audio** is protected. This app does not decrypt or keep it; it always hands playback to the official Spotify app on the phone. See [SPOTIFY-SETUP.en.md](SPOTIFY-SETUP.en.md). Signing in and playing the desktop app's way was tried, but Spotify refused to hand out audio keys, so the app went back to this approach. The setup guide explains why.
- **YouTube SABR**: for some songs YouTube no longer gives a stream URL, and they can only be fetched in pieces over its SABR protocol. Sonora then follows yt-dlp and takes the audio track only, trying first the TV and embedded player clients, which need no PO token, and the signed-in account last. The whole song is downloaded into the app's private storage before it plays.
- **YouTube audio quality**: at High and Lossless, a signed-in YouTube Premium account gets the 256 kbps Opus stream that only Premium is offered (or 256 kbps AAC where there is no Opus); everyone else gets the 160 kbps Opus stream. Sonora only chooses among the streams that carry the recording as it was made: where YouTube also lists a dubbed or described sound, a stable volume copy (its dynamics pressed together, made for speech) or a surround mix, those are left out as long as the plain one is there. If an account's first three songs have no Premium stream, it is not asked again until the app starts anew.
- When a preview clip is playing, the player bar says "Preview".
- Downloads are limited to YouTube and your own servers.
- Playlist editing means creating, renaming and deleting playlists and adding or removing songs. Only playlists you made can be changed; services refuse changes to other people's.
- Google Cast only casts songs from your own servers and internet radio.
- The equalizer needs Android 9 or later; the app itself needs Android 8.0 or later.
- Crossfade and loudness normalization only work for some sources.

## Other features

Background playback, lock screen and notification controls, a home screen widget, Android Auto, a sleep timer, a queue, shuffle and repeat, play history, lyrics (from LRCLIB, lrc.red, Kugou, NetEase and YouTube Music, each of which **Settings → Lyrics → Lyrics from other services** turns off, and asked once a song, since lyrics that were found are kept on the phone; with the romanization of Japanese, Chinese and Korean songs under each line, as on the desktop, and Simplified Chinese lyrics shown in Traditional characters if you like), song credits, a 10-band equalizer, preloading the next song, and a [link with desktop Sonora](#computer-link).

The look follows the system or is set to dark or light, and the desktop app's theme files work too: a few come with the app, and others can be added from the install links on [sonorahq.org/themes](https://sonorahq.org/themes).

The interface comes in the same 21 languages as the desktop app, worded after the desktop app's language packs. Switch it under **Settings → Language**; by default it follows the phone. Only 6 are built in (Traditional Chinese, Simplified Chinese, English, Japanese, Korean and Spanish). The other 15 are language packs, whose sources are in [languages/](languages/) and which are published in [sonora-android-languages](https://github.com/77KiD/sonora-android-languages). Download the one you need under **Settings → Language → More languages…**, so the app itself stays small.

The app checks for new versions: automatically when it opens (at most once a day, which can be turned off under **Settings → General → Updates**), or by hand in the same place. When there is a new version it asks first, then downloads the APK, checks its SHA-256 and hands it to the system installer, which asks once more before installing. New versions are published in [sonora-android-languages](https://github.com/77KiD/sonora-android-languages), which is where the app looks for updates (this repository used to be private, which is why releases are not kept here): the APK is in that repository's GitHub Releases, where the latest one can be [downloaded](https://github.com/77KiD/sonora-android-languages/releases/latest), and `app/latest.json` records the latest version, where its APK is and its hash. The offer lists what is new, and the download shows its progress and can be cancelled. With **Preview versions** turned on in the same place, versions handed out for testing before a release are offered too (`app/preview.json`). How a version is published is under Building on GitHub below.

The **Artists** page lists every artist of the current source. When the source includes YouTube Music or Deezer, it also lists the artists your account subscribes to or follows there, and opening one shows their page on that service. Albums saved in your Deezer account come after its playlists. Pull down on any page to reload it: library pages sync the current source again, and the home page reloads each service's recommendations.

If a stream breaks off midway, the app asks again and carries on from where it stopped, and only shows an error if that fails too. Likes and "finished listening" reports that could not reach a service because of the network are kept and sent later.

## Computer link

Sonora on the phone and Sonora on a computer on the same network work together: playback carries over between the two, the song the computer plays shows on the phone and its keys steer it, and the phone can read the computer's likes and recent plays. The computer needs to run Sonora with the [desktop extras](#desktop-extras).

<p align="center">
  <img src="docs/screenshots/en/desktop-lyrics.webp" width="700" alt="Sonora on the computer: lyrics with their romanization">
</p>
<p align="center">
  <img src="docs/screenshots/en/devices.webp" width="230" alt="The phone following the computer, with the playback device menu open">
  <img src="docs/screenshots/en/desktop-devices.webp" width="340" alt="The desktop app's device menu: Play on the phone">
</p>

**Pairing**

1. In the desktop app, open **Settings → Playback → Phone** and press **Start pairing**. The code is shown until Sonora is closed and is not kept on the computer; to pair again later, press **Make a new code**, which unpairs phones that hold the old one. If Windows Firewall asks, let Sonora use **private networks**.

   <img src="docs/screenshots/en/desktop-link-settings.webp" width="420" alt="The phone link in the desktop settings: the pairing code and address (hidden here)">

2. Put the phone and the computer on the same network (the same Wi-Fi, or the computer on the phone's hotspot). Sonora on the phone finds the computer when it opens and asks whether to link with it; the **Computer link** card on the streaming services page starts it too.
3. Enter the code. If the phone does not find the computer, type its address: the same desktop settings page shows it, and `sonora link` in a terminal prints the address (and the code, the one time it makes it). Five wrong codes lock pairing for a minute. The code is never sent over the network, and everything the two say after that is encrypted (see item 6 of [Security](SECURITY.md)); the app and the desktop extras have to be updated together, and with only one of them updated the phone says the version on the computer does not fit.

**Playback device**, the key by the heart in the player (in the row of keys at the bottom of the full-screen player), lists the phone and the paired computer together, each with what it is playing, and ticks the one that sounds. Picking the other one moves the song there and carries on from the same moment (the desktop app's device menu has **Play on the phone** too); a Spotify song playing on the phone moves to the computer the same way. When the phone plays a Spotify song and is signed in with your own Client ID, the menu also has **Soloist on the computer**: Soloist is the Spotify player desktop Sonora runs under the name "Sonora Soloist", and picking it starts the phone's song, from the same moment, and up to 49 Spotify songs queued after it there through the Web API, then pauses the phone. The sound then comes from the computer; the **Spotify Connect devices** list (Spotify's account actions) lists Soloist first, does the same, and has its volume. This needs Spotify Premium and Sonora open on the computer with Soloist on; whether Spotify lets the phone start a Soloist that sits idle is not yet confirmed, and when it refuses the phone says so and goes on playing. Google Cast and the **Computer link** menu sit below the devices.

**Playback sync** keeps the two together while Sonora is open on the phone: when the computer plays and the phone is silent, the phone's player shows the computer's song, its time and its lyrics (with their romanization), and play, previous, next, the seek bar, like, shuffle and repeat act on the computer. When one of them starts playing the other pauses, so only one sounds. Once the computer pauses, the phone still shows its song, and play carries on with it there.

**Favorites stay in step by themselves** once the two are paired: like or unlike a song on either one and the other follows, with nothing to start by hand.

- Liking or unliking a Spotify or YouTube Music song on the phone tells the computer at once; while the computer cannot be reached the change is kept and sent the next time it can.
- When a song is liked or unliked on the service the computer is using, the phone follows within seconds while Sonora is open on it.
- The phone only takes out a song the computer still had the last time and no longer has, and at most 10 at a time. A list that is not read in yet, comes back empty or is suddenly far shorter removes nothing on the phone.
- Local files and songs of other services are not sent to the computer, which could not play them.

The desktop app's sidebar has a **Favorites** page of its own that lists the favorites of every service together, including songs the phone sent for a service the computer is not on; picking a song of another service switches to that service first. On the phone, **Favorites** sits under **Recents** in the side menu.

The **Computer link** menu (at the bottom of the playback device menu, or the card on the streaming services page) turns playback sync on and off, merges the likes and play history both already have in one go (adding only, never removing), and unpairs.

## Desktop extras

The official desktop Sonora cannot link with this phone app. [`desktop-extras/`](desktop-extras/) holds the changes to add to the official desktop app, and a script that installs them:

- linking with the phone app over the local network (a pairing code, "Play on the phone", bringing what another device plays back to the computer)
- letting the phone read the computer's likes and recent plays, and like a song by its link
- a Favorites page across services, and favorites kept in step with the phone
- telling the phone when what plays changes, so the phone need not ask every second
- moving the Spotify song playing on the phone to the computer
- completing the desktop app's Traditional Chinese

Sonora has no plugin system, so the script downloads the official source, applies these changes and builds it on your computer. In the `desktop-extras` folder, run:

```powershell
powershell -ExecutionPolicy Bypass -File .\install.ps1 -Run
```

It needs Git, Rust and the C++ tools of Visual Studio Build Tools, and the first build takes 10 to 20 minutes. See [desktop-extras/README.md](desktop-extras/README.md) for the whole guide.

## Install

Read [Security](SECURITY.md) before you install: it gives the signing fingerprint to check, and what signing in to an account inside the app exposes.

Download the latest APK from [Releases](https://github.com/77KiD/sonora-android-languages/releases/latest).

Copy `Sonora-Personal-<version>-release.apk` to the phone and install it over the existing app. Do not uninstall first, so your data is kept. Later versions must be signed with the same signing key to install over it.

## Storage

Each service's sign-in credentials are encrypted with a device-bound Android Keystore key (AES-GCM). YouTube's rotating cookies are kept by `ytmusic-rs` in a file in the app's `noBackupFilesDir`; the file is encrypted (AES-256-GCM) under a key of its own, which is kept with the sign-in that the Keystore encrypts.

## Build

You need Java 17, Android SDK 36, the NDK, Rust stable with the ARM64 Android target (plus x86_64 for the emulator), and libclang (used by QuickJS's Android bindgen; set `LIBCLANG_PATH` to the folder holding `libclang.dll`).

```powershell
.\build.ps1 -Release
```

When only Kotlin code or resources changed, the native library already built can be reused:

```powershell
.\build.ps1 -SkipNative -Release
```

- Without `-Release` you get a quicker debug build, `Sonora-Personal-<version>.apk`.
- `-Release` shrinks and optimizes, producing `Sonora-Personal-<version>-release.apk`. It needs the signing key in `%USERPROFILE%\.sonora-signing`; run `scripts\new-signing-key.ps1` the first time. The key is not part of this repository.
- By default only ARM64 is included; for the emulator use `-Architectures arm64-v8a,x86_64`.

On Linux and macOS `build.sh` does the same: `./build.sh` for the debug build, `./build.sh --release` for the release (the key is looked for in `~/.sonora-signing` or `SONORA_SIGNING`, its password in `SONORA_SIGN_PASS`), `--skip-native` to reuse the native library, and `./build.sh --preview` for **Sonora Preview**, a copy under its own package (`org.sonora.personal.preview`) that installs beside the real app without touching it.

### Tests

What needs no phone is tested on the computer that builds:

- `./gradlew :app:testDebugUnitTest` (`.\gradlew.bat` on Windows) runs the app's tests in `app/src/test`: for one, which published files are taken for an update and when a version counts as newer.
- `cargo test --locked --lib` in `native` runs the native library's own.
- `python3 scripts/language-packs.py check` sets every language pack against the English strings.

Nothing here runs the app: what a change does on a phone is still tried on one.

### Building on GitHub

One workflow in `.github/workflows` builds the app on GitHub, so testing a change needs no computer with the tools:

- **Build pull request** builds Sonora Preview for every pull request, and for any branch when run by hand from the Actions tab. It runs the tests above first, and a build whose tests fail gives no APK. The APK is under the run's **Artifacts**. Each build is signed with a debug key made for that run, so a newer test build does not install over an older one: remove the older one first.

GitHub does not build the release and holds no signing key: the key stays on the maintainer's computer, and nothing built on GitHub installs over Sonora. A release takes two steps there, from a tree with nothing uncommitted:

1. `powershell -ExecutionPolicy Bypass -File build.ps1 -Release` builds and signs `Sonora-Personal-<version>-release.apk`.
2. `python scripts/publish-release.py <folder of sonora-android-languages> --push` publishes it. With `--preview` it is published as a version for testing, offered only to phones with **Preview versions** turned on.

## License

Sonora and ytmusic-rs are licensed under GPL-3.0-or-later; see `COPYING`. Font and third-party licenses are in `app/src/main/assets/`. `verification/` holds verification records of early versions (0.3, 0.4) and does not describe the current version.
