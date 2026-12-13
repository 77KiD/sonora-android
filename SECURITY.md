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

**As it stands**: release APKs are built and signed on the maintainer's computer and published in [sonora-android-languages](https://github.com/77KiD/sonora-android-languages/releases). There is no public automatic build yet, and builds are not reproducible, so nobody can show that an APK matches a commit.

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

- **Build it yourself.** Nothing else settles what is inside; see [Build](README.md#build). An APK you build is signed with your own key, so it cannot be installed over a release, and the system refuses the app's own updates for it.

**Not done yet**: releases built somewhere public with a statement of where each build came from, and reproducible builds. The automatic build on GitHub only makes test builds for pull requests, not releases.

### 2. Signing in to a main account inside the app

**As it stands**: YouTube Music (a Google account), Apple Music (an Apple ID) and Deezer are signed in to on web pages inside the app. An Android WebView belongs to the app that shows it, so the app can read those sites' cookies, which is also how it plays and syncs for you. Every app of this kind has this limit and no code removes it: you have to trust the APK you installed.

**What the app does**:

- A sign-in page may only go to the service's own hosts; other addresses are not loaded.
- Sign-in windows cannot be captured in screenshots or recordings.
- No JavaScript interface is added to a sign-in page.
- What a sign-in yields is kept encrypted with a key in the Android Keystore (how YouTube's rotating cookie is, is item 9).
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

**What is left**: the signing key itself leaking, or the maintainer's computer being broken into. GitHub holds no signing key and does not build releases, so taking the GitHub account does not give the key.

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

### 6. The link to the computer

Phone and computer talk on port 47855, and the connection is **encrypted, with the pairing code never sent**:

- Each connection opens with the two proving to one another, by SRP-6a (RFC 5054, its 2048-bit group, SHA-256), that they hold the code. Someone who captures the traffic does not learn the code. Someone who takes one side's place gets to try one code a connection; a code is one of 32⁸ (about a million million), and five wrong ones shut the computer's door for a minute.
- Every line after that is sealed with AES-256-GCM, one key a direction and a counter, so a line that was changed, sent again or taken out does not open. Each connection has keys of its own.
- The broadcast the phone finds the computer with is still plain. It holds only the computer's name.

**Phone and computer have to be brought up to date together**: both the app and the desktop extras must hold this change. With only one of them updated the phone says the Sonora on the computer is an incompatible version; it does not fall back to a plain connection.

**What the computer keeps**: not the code. It keeps the code's verifier, in `%LOCALAPPDATA%\sonora\link.verifier`, which tells a phone that holds the code from one that does not. The code is shown when it is made, until Sonora is closed, and **Make a new code** in the settings replaces it. A code an earlier version kept in `link.code` is turned into its verifier when Sonora starts and that file is deleted (deleted, not wiped), so a phone that is paired stays paired.

**What is left**: whoever copies the verifier cannot pair a phone with it as it is. To get the code they would have to try codes against it, up to 32⁸ of them at a 2048-bit exponentiation each. That is work, not a wall: by a rough count about a year of one processor core, so weeks on one strong computer and less on many, and as the same code has the same verifier on every computer the work can be done once for all. Treat a copied verifier as a code that will be found, and make a new code. With the verifier they can also pose as your computer to your phone. Whoever can change files in your account on the computer controls its Sonora anyway. Others on the network can still see that the two devices talk, and can break the connection.

**What you can do**: if you used the link before this change on a network that was not yours, the code may have been captured. After updating both sides, open **Settings → Playback → Phone** on the computer and press **Make a new code**, then unpair on the phone and pair again with the new code while it is still shown. Allow the Windows firewall rule for private networks only.

### 7. Lyric lookups tell others what you hear

Lyrics are asked of LRCLIB, lrc.red, Kugou, NetEase and YouTube Music, for Spotify's songs too; only a song whose lyrics your own server holds, and a file with lyrics inside it, are not looked up.

**Each service that is asked is sent** the title and the artist, as words to search for, your IP address and a fixed program name, `sonora/0.53.0`; lrc.red and Kugou are also sent the song's length. **Not sent**: an account, a cookie or anything that names the device. YouTube Music is asked signed out.

**What the app does to keep this small**:

- **The services can be chosen**: Settings → Lyrics → **Lyrics from other services** lists the five, each to be turned off, and one that is off is never asked. With all of them off a YouTube song is looked up on YouTube alone, which knows you play it anyway, and no other song is looked up anywhere, so most have no lyrics.
- **A song is asked about once**: lyrics that were found are kept in the app's cache folder, and for 90 days the song is not looked up again; a song with none is not looked up again for 3 days. So what these services see is which songs you have heard, not every time you play one. Clearing the app's cache in Android's settings empties it.

**What cannot be taken away**: a service that is asked sees your IP address, and the app cannot hide it by itself. Only sending the connection through a VPN or Tor (Orbot in VPN mode, for one) hides it; that is set on the phone and covers the lyric lookups.

**What you can do**: leave on only the services you trust (LRCLIB alone, for one), and use a VPN if your IP address matters to you.

### 8. Native code and files from outside

The app uses `ytmusic-rs`, written in Rust, and QuickJS, written in C, through JNI, and reads content from the network: streams, M3U playlists, language packs and theme files. QuickJS is used by `ytmusic-rs` and runs scripts fetched from the network, so a flaw in it reaches the app directly. This project cannot take that away.

**The limits in place**:

- Language packs and themes are data only (JSON and colours) and carry no code.
- A language pack is checked against the SHA-256 its index names before it is used.
- An imported M3U playlist is read up to 4 MB, and a station's playlist file up to 64 KB.
- A theme link is at most 16 KB, a theme has at most 8 variants, and its names are limited in length.

**What you can do**: import playlists and themes only from places you trust.

## Low to medium

### 9. YouTube's rotating cookie

Google replaces a YouTube sign-in's cookies every few minutes, and `ytmusic-rs` keeps the newest ones in a file in the app's private folder. That file is **now encrypted** (AES-256-GCM) under a key of its own, and the key is kept with the sign-in itself, which the Android Keystore encrypts. So the file is worth nothing without the Keystore's key, as with every other service's credentials.

- A file an earlier version left in clear is read once and replaced by an encrypted one, so you stay signed in. If that write fails, the clear file stays and is replaced the next time.
- Signing out throws the key away, and what is left of the file cannot be read.
- A new sign-in gets a new key.

**What this does not remove**: while Sonora runs, the cookies and the key are in its memory, and on a rooted phone another program can read a running app's memory or ask the Keystore in the app's name. Going back to a version of Sonora from before this change signs YouTube out, as that version cannot read the file.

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
4. Leave the computer link off, or make sure both the phone and the computer hold the encrypted link.
5. Under Settings → Lyrics → **Lyrics from other services**, turn off the services you do not trust, or all of them.
