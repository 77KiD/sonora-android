# Spotify setup

[繁體中文](SPOTIFY-SETUP.md) · **English**

Sonora Android signs in to Spotify as **an app you register with Spotify yourself**. Your library, search, likes and playlists go through Spotify's public Web API, and songs are played by the official Spotify app on the phone (App Remote). Sonora itself never handles, decrypts or keeps Spotify audio.

## What you need

- The official Spotify app installed on the phone and signed in.
- A Premium account to create the app.

## Steps

1. In Sonora, open the Spotify entry under **Manage accounts**. The page lists three values to enter in Spotify's dashboard: the Redirect URI, the Android package and the SHA1 fingerprint.
2. Tap **Developer dashboard**, create an app in Spotify for Developers, enter those three values exactly as shown, and tick **Web API** and **Android**.
3. Paste the Client ID the dashboard shows (32 characters) back into Sonora. **You do not need, and should not enter, the Client Secret.**
4. Tap sign in, sign in yourself on Spotify's own page and agree to the authorization. The app returns by itself when done.

For anyone else to sign in with the same app, add their account under the app's **User Management** in the dashboard first.

## What this way does not have

Spotify's home recommendations, Spotify lyrics and radio. Songs of playlists you only follow, rather than made, cannot be read. Spotify songs cannot be downloaded and do not go through Sonora's equalizer.

## Why not the desktop app's way

Desktop Sonora signs in as Spotify's own desktop client, so no app needs to be registered. The phone version tried that once, ran into two problems on the phone, and went back to the current approach:

- **Songs would not play**: signing in to Spotify's access point worked, but Spotify refused the audio key needed to decrypt every song (error code 1). When the desktop app is refused the same way, it plays through Soloist, Spotify's official player, which only runs on computers. What the phone can do instead is have the Soloist that desktop Sonora runs on the computer (listed as "Sonora Soloist") play its Spotify queue, through the Web API with your own Client ID: **Soloist on the computer** in the player's playback device menu, or Soloist at the top of **Spotify Connect devices**. The sound then comes from the computer. It needs Premium and Sonora open on the computer with Soloist on, and is not yet confirmed to wake a Soloist that sits idle: when Spotify refuses, the phone says why and goes on playing.
- **Sync was often throttled**: calling the Web API as the desktop client got HTTP 429 almost every time. Syncing through spclient, as the desktop app does, worked, but did not solve playback.

Your own Client ID has its own Web API quota, and playback is handled by the official app, so neither problem applies.

## Soloist on this phone (experimental)

Soloist is Spotify's player for Linux and does not run on Android by itself. This experimental feature brings what it needs into Sonora: glibc's loader and libraries, a small library in place of PulseAudio that hands the sound to Android, and name lookups and network interfaces asked of Sonora (see `native/soloist`). Soloist itself is not in the app: it is downloaded from Spotify when you ask for it.

1. Get an API key on [the Soloist page of Spotify's developer dashboard](https://developer.spotify.com/dashboard/soloist) (Premium needed).
2. Settings → Spotify → **Soloist on this phone**: paste the key, tap **Download Soloist**, then **Start**.
3. The first time it has to be signed in: with the phone on Wi-Fi, pick "Sonora Phone Soloist" in the Spotify app's device list.
4. From then on, while Soloist runs and is signed in, Sonora plays its Spotify songs straight through it, without the Spotify app: Sonora reads what plays and gives its commands over the control API Soloist offers on the phone itself (127.0.0.1). On a phone, Soloist lets a play pass in silence while it is not the account's active device, and has left commands such as pause unanswered, so Sonora asks Spotify's Web API to start the song on it, and hands a command that gets no answer to the Web API as well (this needs a network). While Soloist is not running, songs go to the Spotify app as before.

Spotify lets each Soloist build run for 90 days, so download it again on the same page before then. On a real phone (Android API 37, arm64) this has been seen to sign in, to start a song from Sonora with sound, to pause and resume, to seek, and to go on to the next song when one ends. The lines of the log that carry `api`, `player:` and `sound:` keep the commands Sonora sent, what it decided for each song and how the sound stream stood. Soloist's sound does not take part in Android's audio focus yet, so it does not pause by itself when another app makes sound. When something goes wrong, tap **Copy log** and attach the log to your report.

Signing in depends on a Spotify app finding Soloist on the Wi-Fi. Soloist announces itself with its own mDNS, and Sonora announces it a second time through Android's service discovery and writes what it checked into the log when Soloist starts (the lines that begin with `discovery:`). If the device list does not show it, pick it from the Spotify app of another device on the same Wi-Fi, such as a computer; once signed in, Soloist remembers.


## Common issues

- **Spotify refuses the sign-in**: check the Client ID, the Redirect URI, and that your account is under User Management.
- **No sound after pressing play**: Sonora opens the Spotify app; playback starts by itself when you return to Sonora.
- **Changing the Client ID**: use **Change the Client ID and sign out** on the same page.
- **Spotify shows as signed out and there are no Spotify songs in the library**: a phone that had the version with the desktop sign-in lost its Client ID and sign-in; follow the steps above again.

The Client ID is stored only on the phone, never in the source code or the APK. Never give your password, cookies or tokens to anyone.
