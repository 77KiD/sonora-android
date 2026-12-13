# Security

[繁體中文](SECURITY.zh-TW.md)

This is an unofficial port kept by one person, and nobody outside has audited it. This page says what installing and using it exposes, what the app does about it, which risks no code can remove, and what you can do.

The three that matter most:

1. **The source alone cannot tell you what a downloaded APK holds.** Check its signing certificate, or build it yourself.
2. **The app can read the sign-in of any account you sign in to inside it.** Use separate test accounts if that worries you.
3. **An update is only accepted when it is signed with the same key.** That key is not in the repository.

## Reporting a problem

Open an [issue](https://github.com/77KiD/sonora-android/issues). For something that should not be public, such as a flaw that can be used as it stands, open an issue that only says there is a security problem to report, without details, and the maintainer will give you a private way to send it.

## High

### 1. A prebuilt APK cannot be verified from the source

**As it stands**: 0.13.1 and the releases before it were built and signed on the maintainer's computer, and nobody can show that those APKs match a commit.

**Later releases** (once PR #33 is merged): GitHub builds the APK from the public source **without signing it** and attests it, which is a statement GitHub signs of the commit and workflow that built that file. The maintainer only signs that APK on their own computer and does not build it again. The signed and the unsigned APK are published together, and anyone can check that the two hold the same files, as shown below.

**What you can do**:

- **Check the signature.** Every release is signed with one key, whose certificate has this SHA-256 fingerprint:

  ```
  8ce89b2832faed2a1e3c4c9ab52c1836624afc3bbe088dc877e4faff9fe2f785
  ```

  With `apksigner` from the Android SDK:

  ```
  apksigner verify --print-certs Sonora-Personal-<version>-release.apk
  ```

  `Signer #1 certificate SHA-256 digest` has to be the same. This shows the APK comes from that key, not that it matches the public source.

- **Check the checksum.** [`app/latest.json`](https://github.com/77KiD/sonora-android-languages/blob/main/app/latest.json) gives the newest APK's SHA-256, to compare with `sha256sum`.

- **Compare it with what GitHub built** (releases made that way). Download both APKs from one release and run:

  ```
  gh attestation verify Sonora-Personal-<version>-unsigned.apk --repo 77KiD/sonora-android
  python scripts/verify-release.py Sonora-Personal-<version>-release.apk Sonora-Personal-<version>-unsigned.apk
  ```

  The first shows the unsigned APK was built by this repository's workflow from the public source, the second that every file of the release is the same as in it. The maintainer's computer then need not be trusted, only GitHub's build machines.

- **Build it yourself.** This trusts nobody; see [Build](README.md#build). An APK you build is signed with your own key, so it cannot be installed over a release, and the system refuses the app's own updates for it.

**Not done yet**: fully reproducible builds. Built twice on one machine, the Java and resource parts come out the same every time; whether the native library (Rust) comes out the same on another machine has not been checked. So the assurance comes from GitHub's attestation, not from anyone being able to rebuild the same file.

### 2. Signing in to a main account inside the app

**As it stands**: YouTube Music (a Google account), Apple Music (an Apple ID) and Deezer are signed in to on web pages inside the app. An Android WebView belongs to the app that shows it, so the app can read those sites' cookies, which is also how it plays and syncs for you. Every app of this kind has this limit and no code removes it: you have to trust the APK you installed.

**What the app does**:

- A sign-in page may only go to the service's own hosts; other addresses are not loaded.
- Sign-in windows cannot be captured in screenshots or recordings.
- No JavaScript interface is added to a sign-in page.
- What a sign-in yields is kept encrypted with a key in the Android Keystore (YouTube's exception is item 9).
- It is sent only to that service's own servers. The source shows this; for a prebuilt APK it comes back to the trust of item 1.

**What you can do**:

- **Use separate accounts.** Make a Google account and an Apple ID for this app, not the ones that hold your mail, photos and payment details. Nothing else helps as much.
- Turn on two-step verification for your main accounts, and look through their lists of devices and sessions now and then.
- When you stop using the app, sign out in it, then revoke the sessions on each service's account page.

### 3. Updates controlled by one account

**As it stands**: once a day by default the app reads `app/latest.json`, asks when a newer version is there, and downloads the APK when you agree. `latest.json` and the APK sit under one GitHub account, so someone who took that account could change the link and the checksum together. The checksum guards against a damaged or altered download, not against that.

**The signature is the real guard**:

- Android lets an APK replace an installed app only when it is signed with **the same key**, and never with an older build. The GitHub account alone cannot produce an update that installs.
- The signing key is on the maintainer's computer (`%USERPROFILE%\.sonora-signing`), in no repository.
- Before the system's installer is given anything, the app checks the downloaded APK itself: the same package, a build no older than this one, and the same signing certificate as the installed app. Otherwise the file is deleted and nothing is shown to install.
- An APK is only taken from that repository's own releases; a `latest.json` that points elsewhere is refused.
- Installing always goes through the system's own question. The app cannot install silently.

**What is left**: the signing key itself leaking, or the maintainer's computer being broken into. GitHub's build makes an unsigned APK on purpose and the key is never stored there, so losing the account does not mean losing the key.

**What you can do**: turn the check off under Settings → General → Updates, download releases yourself and check them as in item 1.

## Medium to high

### 4. The PowerShell install script on the computer

`desktop-extras/install.ps1` runs with your own user's rights and does four things: fetches the official source from `github.com/sonorahq/sonora`, checks out a fixed commit, applies the patches in `desktop-extras/patches/`, and builds with `cargo`. It is 81 lines, downloads no programs and asks for no administrator rights.

What to keep in mind: the build has `cargo` download the packages official Sonora depends on and run their build scripts, as building official Sonora yourself does.

**What you can do**: read the script and each `.patch` file first; leave out `-Latest`, so the tested commit is used. `-ExecutionPolicy Bypass` holds for that one run and changes no system setting.

### 5. Breaking the services' terms

The app fetches and decrypts Deezer's audio itself, and gets the audio of some YouTube songs in unofficial ways. That may break the services' terms, and a service may limit or close an account for it. No code avoids this.

**What you can do**: use the separate accounts of item 2, and accept that they may be closed. Spotify plays in the official Spotify app, so it is not part of this.

## Medium

### 6. The link to the computer is not encrypted

Phone and computer talk over **plain** TCP (port 47855), and every connection opens with the pairing code in clear text. Someone who can capture traffic on the same network can read the code, and with it control playback in the computer's Sonora and read favourites and history. Five wrong codes shutting the door for a minute stops guessing, not listening.

**What you can do**: use it only on a home network you control. Do not turn it on in a dormitory, an office or on public Wi-Fi, and allow the Windows firewall rule for private networks only.

**Not done yet**: proving the code without sending it, and encrypting the connection. Both the phone and the computer have to change for that.

### 7. Lyric lookups tell others what you hear

Lyrics for songs that are not Spotify's are asked of LRCLIB, Kugou, NetEase and YouTube Music in turn. Those servers see your IP address and the titles and artists asked for, which is what you are listening to.

**What you can do**: use a VPN if this matters to you. There is no setting to turn lyric sources off yet.

### 8. Native code and files from outside

The app uses `ytmusic-rs`, written in Rust, and QuickJS, written in C, through JNI, and reads content from the network: streams, M3U playlists, language packs and theme files. Language packs and themes are data only (JSON and colours) and carry no code. QuickJS is used by `ytmusic-rs` and runs scripts fetched from the network, so a flaw in it reaches the app directly.

**What you can do**: import playlists and themes only from places you trust.

## Low to medium

### 9. YouTube's rotating cookie is not encrypted with the Keystore

Other services' credentials are encrypted with the Android Keystore. YouTube's rotating cookie is kept by `ytmusic-rs` in the app's private folder, guarded by Android's private folders and the phone's storage encryption alone. Other apps cannot read it on a phone that is not rooted; on a rooted phone they can.

**What you can do**: do not sign in to a main Google account on a rooted phone.

### 10. Your own Spotify Client ID

A Client ID is not a secret, and the app uses the PKCE flow, which needs no client secret. In Spotify's developer dashboard enter only the redirect address the app shows, and no others.

### 11. A project kept by one person

Fixes may come late, and the project may stop. A security problem upstream, in Android or in a dependency is not promised a prompt answer here.

**What you can do**: look at when it was last updated, and treat it as unmaintained software once that is long ago.

## Using it with the least exposure

1. Read the source and build it yourself, or at least check the signing fingerprint.
2. Use a separate test account for every service.
3. Turn the automatic update check off.
4. Leave the computer link off, or use it on your own home network only.
