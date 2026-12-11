//! Spotify, signed in as the desktop Sonora signs in: as Spotify's own desktop client, with PKCE in a browser, and
//! the answer taken at a loopback address in this very process. The phone's login page loads that address, so no
//! app of the listener's own and no Client ID are needed. The grant is kept in the app's private files and renewed
//! by the vendored spotifyapis, the desktop's own crate.

use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::Duration;

use anyhow::{Context, Result, bail};
use serde_json::{Value, json};
use aes::cipher::{KeyIvInit as _, StreamCipher as _};
use spotifyapis::access_point::{AudioKeyError, AudioKeys};
use spotifyapis::auth::OAuth;
use spotifyapis::proto::extended_metadata::{ExtensionKind, Track};
use tokio::task::JoinHandle;

/// The client the desktop Sonora signs in as.
pub const CLIENT_ID: &str = "65b708073fc0480ea92a077233ca87bd";
/// Where Spotify sends the browser back to, which the sign-in listens at.
pub const REDIRECT_URI: &str = "http://127.0.0.1:8989/login";
/// What the login page shows once Spotify has answered, for the moment before the app closes it.
const SIGNED_IN: &str = "Sonora is signed in to Spotify. You can go back to the app.";
/// How long a sign-in may wait for the listener to finish in the browser.
const LOGIN_PATIENCE: Duration = Duration::from_secs(15 * 60);

#[derive(Default)]
struct State {
    session: Option<(PathBuf, Arc<spotifyapis::Session>)>,
    /// The connection audio keys are asked over, kept open from one song to the next.
    keys: Option<(Arc<spotifyapis::Session>, Arc<AudioKeys>)>,
    login: Option<JoinHandle<Result<Arc<OAuth>>>>,
}

static STATE: Mutex<State> = Mutex::new(State {
    session: None,
    keys: None,
    login: None,
});

fn grant_file(dir: &Path) -> PathBuf {
    dir.join("spotify-oauth.json")
}

/// The signed-in account, restored from its saved grant the first time it is asked for.
fn session(dir: &Path) -> Result<Option<Arc<spotifyapis::Session>>> {
    let mut state = STATE.lock().unwrap();
    if let Some((kept, session)) = &state.session
        && kept == dir
        && session.has_current_grant()
    {
        return Ok(Some(session.clone()));
    }
    state.session = None;
    let Some(oauth) = OAuth::restore(grant_file(dir), CLIENT_ID)? else {
        return Ok(None);
    };
    let session = Arc::new(spotifyapis::Session::new(oauth));
    state.session = Some((dir.to_path_buf(), session.clone()));
    Ok(Some(session))
}

/// Stops a sign-in still waiting for the browser, and wakes its listener so the address is free again.
async fn cancel(dir: &Path) {
    let pending = STATE.lock().unwrap().login.take();
    if let Some(pending) = pending {
        OAuth::cancel_login(&grant_file(dir));
        spotifyapis::auth::release(REDIRECT_URI);
        pending.abort();
        // the address is free only once the listener is gone, and the next sign-in binds it at once
        let _ = pending.await;
    }
}

pub async fn call(command: &str, data: &Value) -> Result<Value> {
    let dir = PathBuf::from(data["dir"].as_str().context("dir missing")?);
    std::fs::create_dir_all(&dir).context("cannot make the spotify folder")?;
    match command {
        // Starts a sign-in and hands back the page to open. The sign-in goes on in the background until
        // sp_login_wait collects it.
        "sp_login" => {
            cancel(&dir).await;
            let (shown, url) = tokio::sync::oneshot::channel::<String>();
            let path = grant_file(&dir);
            let login = tokio::spawn(async move {
                OAuth::login(path, CLIENT_ID, REDIRECT_URI, SIGNED_IN, move |url| {
                    let _ = shown.send(url.to_owned());
                })
                .await
            });
            match tokio::time::timeout(Duration::from_secs(15), url).await {
                Ok(Ok(url)) => {
                    STATE.lock().unwrap().login = Some(login);
                    Ok(json!({ "url": url }))
                }
                // The sign-in ended before it had a page to show, as when the address is taken.
                Ok(Err(_)) => match login.await {
                    Ok(Err(error)) => Err(error),
                    _ => bail!("spotify_login_failed"),
                },
                Err(elapsed) => {
                    login.abort();
                    Err(elapsed.into())
                }
            }
        }
        "sp_login_wait" => {
            let pending = STATE.lock().unwrap().login.take();
            let Some(pending) = pending else {
                bail!("spotify_login_missing");
            };
            let oauth = match tokio::time::timeout(LOGIN_PATIENCE, pending).await {
                Ok(Ok(result)) => result?,
                Ok(Err(_)) => bail!(spotifyapis::auth::AuthError::Cancelled),
                Err(elapsed) => {
                    OAuth::cancel_login(&grant_file(&dir));
                    spotifyapis::auth::release(REDIRECT_URI);
                    return Err(elapsed.into());
                }
            };
            let session = Arc::new(spotifyapis::Session::new(oauth));
            let name = session.username().to_owned();
            let mut state = STATE.lock().unwrap();
            state.session = Some((dir, session));
            state.keys = None;
            Ok(json!({ "name": name }))
        }
        "sp_login_cancel" => {
            cancel(&dir).await;
            Ok(json!({}))
        }
        "sp_status" => Ok(match session(&dir)? {
            Some(session) => json!({ "signed_in": true, "name": session.username() }),
            None => json!({ "signed_in": false }),
        }),
        // A bearer for the phone's calls to Spotify's Web API, renewed here when it is near its end.
        "sp_token" => {
            let session = session(&dir)?.context(spotifyapis::auth::AuthError::Credentials)?;
            let token = tokio::time::timeout(Duration::from_secs(30), session.web_token()).await??;
            Ok(json!({ "token": token }))
        }
        // A song that does not come in this long is given up, so the player is not left waiting on it.
        "sp_audio" => tokio::time::timeout(Duration::from_secs(120), audio(&dir, data)).await?,
        "sp_logout" => {
            cancel(&dir).await;
            let mut state = STATE.lock().unwrap();
            state.session = None;
            state.keys = None;
            drop(state);
            OAuth::forget(&grant_file(&dir));
            Ok(json!({}))
        }
        _ => bail!("unknown command"),
    }
}

// ---- Audio -----------------------------------------------------------------------------------------

/// What Spotify puts ahead of the Ogg stream in a Vorbis file; the loudness figures are in it.
const VORBIS_HEADER_LEN: usize = 0xa7;
const VORBIS_GAIN_OFFSET: usize = 144;
/// The counter every Spotify audio file is enciphered from.
const MEDIA_COUNTER: [u8; 16] = [
    0x72, 0xe0, 0x67, 0xfb, 0xdd, 0xcb, 0xcf, 0x77, 0xeb, 0xe8, 0xbc, 0x64, 0x3f, 0x63, 0x0d, 0x93,
];
/// How much one request to the CDN asks for.
const RANGE: u64 = 2 * 1024 * 1024;
const LARGEST: u64 = 256 * 1024 * 1024;
type Cipher = ctr::Ctr128BE<aes::Aes128>;

/// The device this phone asks for audio keys as, made once and kept.
fn device_id(dir: &Path) -> String {
    let file = dir.join("device-id");
    if let Ok(kept) = std::fs::read_to_string(&file)
        && !kept.trim().is_empty()
    {
        return kept.trim().to_owned();
    }
    let mut bytes = fastrand::u128(..).to_be_bytes();
    bytes[6] = (bytes[6] & 0x0f) | 0x40;
    bytes[8] = (bytes[8] & 0x3f) | 0x80;
    let id = format!("{:032x}", u128::from_be_bytes(bytes));
    let id = format!("{}-{}-{}-{}-{}", &id[..8], &id[8..12], &id[12..16], &id[16..20], &id[20..]);
    let _ = std::fs::write(&file, &id);
    id
}

fn audio_keys(dir: &Path, session: &Arc<spotifyapis::Session>) -> Arc<AudioKeys> {
    let mut state = STATE.lock().unwrap();
    if let Some((owner, keys)) = &state.keys
        && Arc::ptr_eq(owner, session)
    {
        return keys.clone();
    }
    let keys = Arc::new(AudioKeys::new(session.clone(), device_id(dir)));
    state.keys = Some((session.clone(), keys.clone()));
    keys
}

/// The Vorbis file of `track` to play at `quality`, as Spotify numbers its formats: 0 is 96 kbps, 1 is 160 and
/// 2 is 320. The one asked for comes first and the others stand in.
fn vorbis(track: &Track, quality: &str) -> Option<(i32, [u8; 20])> {
    let choices = match quality {
        "normal" => [1, 0, 2],
        "low" => [0, 1, 2],
        _ => [2, 1, 0],
    };
    choices.into_iter().find_map(|format| {
        track
            .file
            .iter()
            .filter(|file| file.format == Some(format))
            .find_map(|file| Some((format, file.file_id().try_into().ok()?)))
    })
}

async fn tracks(session: &spotifyapis::Session, uris: &[String]) -> Result<Vec<Track>> {
    let mut known = session
        .extended_metadata(uris.iter().map(|uri| (uri.as_str(), ExtensionKind::TrackV4)))
        .await?;
    Ok(uris
        .iter()
        .filter_map(|uri| known.remove(&(ExtensionKind::TrackV4, uri.clone()))?.decode().ok())
        .collect())
}

/// Fetches a Spotify song as the desktop does and writes it to `path` as a plain Ogg Vorbis file: the track's
/// file is found in its metadata, its key is asked of an access point, and the file is read from the CDN and
/// deciphered. The phone then plays the file with its own player.
async fn audio(dir: &Path, data: &Value) -> Result<Value> {
    let session = session(dir)?.context(spotifyapis::auth::AuthError::Credentials)?;
    let id = data["id"].as_str().context("track missing")?;
    let id = spotifyapis::id::track_id(id).unwrap_or(id);
    let path = data["path"].as_str().context("path missing")?;
    let quality = data["quality"].as_str().unwrap_or("high");

    let track = tracks(&session, &[spotifyapis::id::track_uri(id)])
        .await?
        .into_iter()
        .next()
        .context("spotify_track_missing")?;
    // A track not licensed here names the ones that are.
    let (track, (format, file)) = match vorbis(&track, quality) {
        Some(file) => (track, file),
        None => {
            let others: Vec<String> = track
                .alternative
                .iter()
                .filter_map(|other| spotifyapis::id::base62(other.gid()))
                .map(|id| spotifyapis::id::track_uri(&id))
                .collect();
            tracks(&session, &others)
                .await?
                .into_iter()
                .find_map(|other| {
                    let file = vorbis(&other, quality)?;
                    Some((other, file))
                })
                .context("spotify_track_unplayable")?
        }
    };
    let gid = <[u8; 16]>::try_from(track.gid()).ok().context("spotify_track_unplayable")?;
    let file_id: String = file.iter().map(|byte| format!("{byte:02x}")).collect();

    let keys = audio_keys(dir, &session);
    let (key, urls) = tokio::try_join!(
        async { tokio::time::timeout(Duration::from_secs(30), keys.get(gid, file)).await? },
        session.audio_urls(&file_id),
    )?;
    let mut body = None;
    for url in urls {
        match download(&url).await {
            Ok(found) => {
                body = Some(found);
                break;
            }
            Err(error) => log::warn!("spotify: a cdn address failed: {error:#}"),
        }
    }
    let mut body = body.context("spotify_cdn_failed")?;
    Cipher::new(&key.into(), &MEDIA_COUNTER.into()).apply_keystream(&mut body);
    anyhow::ensure!(body.len() > VORBIS_HEADER_LEN, "spotify_track_unplayable");
    let read = |at: usize| f32::from_le_bytes(body[at..at + 4].try_into().unwrap());
    let (gain, peak) = (read(VORBIS_GAIN_OFFSET), read(VORBIS_GAIN_OFFSET + 4));

    let part = format!("{path}.part");
    std::fs::write(&part, &body[VORBIS_HEADER_LEN..]).context("spotify_write")?;
    std::fs::rename(&part, path).context("spotify_write")?;
    Ok(json!({
        "format": format,
        "bitrate": match format { 0 => 96_000, 1 => 160_000, _ => 320_000 },
        "length": body.len() - VORBIS_HEADER_LEN,
        "gain": gain.is_finite().then_some(gain),
        "peak": peak.is_finite().then_some(peak),
        "duration": track.duration_ms,
    }))
}

/// Reads a whole file from Spotify's CDN, a bounded range at a time.
async fn download(url: &str) -> Result<Vec<u8>> {
    let http = spotifyapis::media_client()?;
    let mut body = Vec::new();
    let mut total = None;
    loop {
        let start = body.len() as u64;
        let response = http
            .get(url)
            .header("Range", format!("bytes={start}-{}", start + RANGE - 1))
            .send()
            .await?
            .error_for_status()?;
        if total.is_none() {
            total = response
                .headers()
                .get("Content-Range")
                .and_then(|value| value.to_str().ok())
                .and_then(|value| value.rsplit('/').next()?.parse::<u64>().ok());
            anyhow::ensure!(total.is_none_or(|total| total <= LARGEST), "spotify_track_too_large");
        }
        let chunk = response.bytes().await?;
        body.extend_from_slice(&chunk);
        let done = match total {
            Some(total) => body.len() as u64 >= total,
            None => (chunk.len() as u64) < RANGE,
        };
        if done || chunk.is_empty() {
            anyhow::ensure!(total.is_none_or(|total| body.len() as u64 == total), "spotify_cdn_short");
            return Ok(body);
        }
        anyhow::ensure!(body.len() as u64 <= LARGEST, "spotify_track_too_large");
    }
}

/// The failure a Spotify request ended in, as a code the app can show.
pub fn failure(error: &anyhow::Error) -> Option<&'static str> {
    use spotifyapis::auth::AuthError;
    error.chain().find_map(|cause| {
        if let Some(problem) = cause.downcast_ref::<AudioKeyError>() {
            return Some(match problem {
                AudioKeyError::Premium => "spotify_premium",
                AudioKeyError::Region => "spotify_region",
                AudioKeyError::Throttled => "sync_rate_limited",
                AudioKeyError::Credentials => "spotify_credentials",
                AudioKeyError::Network => "spotify_network",
                AudioKeyError::Denied | AudioKeyError::Refused => "spotify_refused",
            });
        }
        if let Some(problem) = cause.downcast_ref::<AuthError>() {
            return Some(match problem {
                AuthError::Cancelled => "spotify_cancelled",
                AuthError::Credentials => "spotify_credentials",
                AuthError::Network => "spotify_network",
                AuthError::Refused => "spotify_refused",
            });
        }
        match cause.to_string().as_str() {
            "spotify_track_missing" | "spotify_track_unplayable" => Some("spotify_track_unplayable"),
            "spotify_cdn_failed" | "spotify_cdn_short" => Some("spotify_network"),
            _ => None,
        }
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_sign_in_shows_spotifys_page_and_can_be_cancelled() {
        let runtime = tokio::runtime::Builder::new_multi_thread()
            .worker_threads(2)
            .enable_all()
            .build()
            .unwrap();
        let dir = std::env::temp_dir().join(format!("sonora-spotify-test-{}", std::process::id()));
        let data = json!({ "dir": dir.to_str().unwrap() });
        runtime.block_on(async {
            let status = call("sp_status", &data).await.unwrap();
            assert_eq!(status["signed_in"], false);
            let shown = call("sp_login", &data).await.unwrap();
            let url = shown["url"].as_str().unwrap();
            assert!(url.starts_with("https://accounts.spotify.com/authorize?"));
            assert!(url.contains(&format!("client_id={CLIENT_ID}")));
            assert!(url.contains("redirect_uri=http%3A%2F%2F127.0.0.1%3A8989%2Flogin"));
            assert!(url.contains("code_challenge_method=S256"));
            // a second sign-in takes the address over from the first
            let again = call("sp_login", &data).await.unwrap();
            assert_ne!(again["url"], shown["url"]);
            call("sp_login_cancel", &data).await.unwrap();
            assert!(call("sp_login_wait", &data).await.is_err());
            assert!(call("sp_token", &data).await.is_err());
            call("sp_logout", &data).await.unwrap();
        });
        let _ = std::fs::remove_dir_all(dir);
    }

    #[test]
    fn picks_the_asked_for_bitrate_then_the_others() {
        use spotifyapis::proto::extended_metadata::AudioFile;
        let file = |format: i32, byte: u8| AudioFile {
            file_id: Some(vec![byte; 20].into()),
            format: Some(format),
        };
        let track = Track {
            file: vec![file(0, 1), file(1, 2), file(4, 9)],
            ..Default::default()
        };
        assert_eq!(vorbis(&track, "high"), Some((1, [2; 20])));
        assert_eq!(vorbis(&track, "low"), Some((0, [1; 20])));
        assert_eq!(vorbis(&Track::default(), "high"), None);
    }

    #[test]
    fn the_device_id_is_made_once() {
        let dir = std::env::temp_dir().join(format!("sonora-device-test-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let first = device_id(&dir);
        assert_eq!(first.len(), 36);
        assert_eq!(device_id(&dir), first);
        let _ = std::fs::remove_dir_all(dir);
    }

    #[test]
    fn deciphering_is_its_own_inverse() {
        let key = [7u8; 16];
        let plain: Vec<u8> = (0..1000u32).map(|n| n as u8).collect();
        let mut body = plain.clone();
        Cipher::new(&key.into(), &MEDIA_COUNTER.into()).apply_keystream(&mut body);
        assert_ne!(body, plain);
        Cipher::new(&key.into(), &MEDIA_COUNTER.into()).apply_keystream(&mut body);
        assert_eq!(body, plain);
    }
}
