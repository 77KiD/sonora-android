//! Android Spotify playback through librespot. PCM is delivered only to AudioTrack, never files.
mod library;
mod connect;
mod upstream;
mod lyrics;
use std::sync::{Arc, Mutex, OnceLock};
use std::time::Duration;

use anyhow::{Context, Result, bail};
use jni::{
    JNIEnv, JavaVM,
    objects::{GlobalRef, JObject, JString, JValue},
    sys::jstring,
};
use librespot_core::{
    Session, SpotifyUri, authentication::Credentials, cache::Cache, config::SessionConfig,
};
use librespot_playback::{
    audio_backend::{Sink, SinkError, SinkResult},
    config::{Bitrate, PlayerConfig},
    convert::Converter,
    decoder::AudioPacket,
    mixer::NoOpVolume,
    player::{Player, PlayerEvent, PlayerEventChannel},
};
use prost::Message;
use serde_json::{Value, json};
use tokio::runtime::Runtime;

static VM: OnceLock<JavaVM> = OnceLock::new();
static CALLBACK: OnceLock<GlobalRef> = OnceLock::new();
static RT: OnceLock<Runtime> = OnceLock::new();
static ENGINE: Mutex<Option<Engine>> = Mutex::new(None);
/// Where the app keeps its Spotify OAuth grant, the bearer librespot's spclient requests use.
static OAUTH_DIRECTORY: Mutex<Option<String>> = Mutex::new(None);

/// Hands librespot the app's OAuth bearer. On Android, librespot's own login5 exchange for
/// a session opened from that token is refused with BAD_REQUEST, which made every track fail
/// to load; spclient (metadata, storage-resolve, search) accepts the OAuth bearer itself.
/// Never logs the token.
async fn lend_token(session: &Session) -> bool {
    let Some(directory) = OAUTH_DIRECTORY.lock().ok().and_then(|d| d.clone()) else {
        return false;
    };
    let token = async {
        let api = upstream::spotify_session(&json!({"directory": directory})).await?;
        tokio::time::timeout(Duration::from_secs(20), api.access_token()).await?
    }
    .await;
    match token {
        Ok(access_token) => {
            session.login5().set_auth_token(librespot_core::token::Token {
                access_token,
                // spotifyapis renews its grant itself; asking again every few minutes keeps
                // librespot from ever falling back to login5 with an expired bearer.
                expires_in: Duration::from_secs(15 * 60),
                token_type: "Bearer".into(),
                scopes: Vec::new(),
                timestamp: std::time::SystemTime::now(),
            });
            true
        }
        Err(_) => {
            log::warn!("Spotify OAuth bearer unavailable; librespot falls back to login5");
            false
        }
    }
}

/// Sonora's own audio-key connection (the desktop player's), reused while the grant stays.
static KEYS: tokio::sync::Mutex<Option<(String, Arc<spotifyapis::access_point::AudioKeys>)>> =
    tokio::sync::Mutex::const_new(None);
static DEVICE_ID: Mutex<String> = Mutex::new(String::new());

/// Gets a track's key the way Sonora's desktop player does; `None` lets librespot try its own.
async fn sonora_key(track: [u8; 16], file: [u8; 20]) -> Option<[u8; 16]> {
    let directory = OAUTH_DIRECTORY.lock().ok()?.clone()?;
    let keys = {
        let mut kept = KEYS.lock().await;
        match kept.as_ref() {
            Some((current, keys)) if *current == directory => keys.clone(),
            _ => {
                let api = upstream::spotify_session(&json!({"directory": directory}))
                    .await
                    .ok()?;
                let device = DEVICE_ID.lock().ok()?.clone();
                let keys = Arc::new(spotifyapis::access_point::AudioKeys::new(api, device));
                *kept = Some((directory, keys.clone()));
                keys
            }
        }
    };
    match tokio::time::timeout(Duration::from_secs(15), keys.get(track, file)).await {
        Ok(Ok(key)) => Some(key),
        Ok(Err(error)) => {
            log::warn!("Sonora audio key refused: {error:#}");
            None
        }
        Err(_) => {
            log::warn!("Sonora audio key timed out");
            None
        }
    }
}

fn current_session() -> Option<Session> {
    ENGINE.lock().ok()?.as_ref().map(|engine| engine.session.clone())
}

struct Engine {
    session: Session,
    player: Arc<Player>,
    events: PlayerEventChannel,
    playing: bool,
    position: u32,
    duration: u32,
    title: String,
    artist: String,
    artwork: String,
    ended: bool,
    failed: bool,
}

/// Calls a single fixed method on the application's audio bridge, on an attached JVM thread.
fn callback(name: &str, signature: &str, samples: Option<&[i16]>) -> SinkResult<()> {
    let vm = VM
        .get()
        .ok_or_else(|| SinkError::NotConnected("JVM unavailable".into()))?;
    let object = CALLBACK
        .get()
        .ok_or_else(|| SinkError::NotConnected("bridge unavailable".into()))?;
    let mut env = vm
        .attach_current_thread()
        .map_err(|e| SinkError::OnWrite(e.to_string()))?;
    let result = (|| -> jni::errors::Result<()> {
        if let Some(samples) = samples {
            let array = env.new_short_array(samples.len() as i32)?;
            env.set_short_array_region(&array, 0, samples)?;
            env.call_method(object, name, signature, &[JValue::Object(array.as_ref())])?;
        } else {
            env.call_method(object, name, signature, &[])?;
        }
        Ok(())
    })();
    if env.exception_check().unwrap_or(false) {
        let _ = env.exception_clear();
        return Err(SinkError::OnWrite("AudioTrack failed".into()));
    }
    result.map_err(|e| SinkError::OnWrite(e.to_string()))
}

struct AndroidSink;
impl Sink for AndroidSink {
    fn start(&mut self) -> SinkResult<()> {
        callback("pcmStart", "()V", None)
    }
    fn stop(&mut self) -> SinkResult<()> {
        callback("pcmStop", "()V", None)
    }
    fn write(&mut self, packet: AudioPacket, converter: &mut Converter) -> SinkResult<()> {
        match packet {
            AudioPacket::Samples(samples) => {
                callback("pcmWrite", "([S)V", Some(&converter.f64_to_s16(&samples)))
            }
            AudioPacket::Raw(_) => Err(SinkError::InvalidParams("PCM required".into())),
        }
    }
}

fn runtime() -> &'static Runtime {
    RT.get_or_init(|| {
        tokio::runtime::Builder::new_multi_thread()
            .worker_threads(2)
            .enable_all()
            .build()
            .expect("runtime")
    })
}

/// Applies bounded network work without holding the player mutex on the UI's status path.
fn dispatch(command: &str, data: Value) -> Result<Value> {
    if command.starts_with("connect_") {
        let _entered = runtime().enter();
        return runtime().block_on(async {
            tokio::time::timeout(Duration::from_secs(30), connect::command(command, &data))
                .await
                .context("connect_timeout")?
        })
        .inspect_err(|error| {
            let text = format!("{error:#}");
            // never log a bearer that a URL in the error might carry
            let text = match text.find("access_token=") {
                Some(at) => format!("{}access_token=…", &text[..at]),
                None => text,
            };
            log::warn!("connect: {command} failed: {text}");
        });
    }
    if command == "lyrics" {
        return runtime().block_on(lyrics::read(&data));
    }
    if command.starts_with("yt_") || command.starts_with("spotify_oauth_") {
        return runtime().block_on(upstream::read(command, &data)).with_context(||match command{"yt_playlists"=>"sync_stage_playlists","yt_liked"=>"sync_stage_collection","yt_open"=>"sync_stage_session","yt_playlist"=>"sync_stage_playlist_items",_=>"sync_stage_request"});
    }
    if matches!(
        command,
        "collection_page" | "playlists_page" | "playlist_page" | "spotify_radio" | "spotify_lyrics" | "spotify_home"
    ) {
        return runtime().block_on(async {
            let session = upstream::spotify_session(&data).await.context("sync_stage_session")?;
            library::read(&session, command, &data).await
        });
    }
    // Refresh the lent bearer before work that reaches spclient, outside the player lock.
    if matches!(command, "play" | "search") {
        if let Some(session) = current_session() {
            let _entered = runtime().enter();
            runtime().block_on(lend_token(&session));
        }
    }
    if command == "connect" {
        let directory = data["directory"].as_str().context("directory missing")?;
        let credentials = if let Some(token) = data["token"].as_str() {
            Credentials::with_access_token(token)
        } else {
            serde_json::from_value(data["credentials"].clone())?
        };
        let cache = Cache::new::<&str>(None, None, None, None)?.with_memory_credentials();
        let mut config = SessionConfig::default();
        // Preserve the client that issued the official Android SSO token, including on restore.
        let client_id = data["client_id"].as_str().context("client id missing")?;
        if client_id.len() != 32 || !client_id.bytes().all(|letter| letter.is_ascii_hexdigit()) {
            bail!("connect_rejected");
        }
        config.client_id = client_id.to_owned();
        // Mobile networks often block Spotify's preferred 4070 port; its 443 AP is supported.
        config.ap_port = Some(443);
        config.tmp_dir = directory.into();
        config.device_id = data["device_id"]
            .as_str()
            .context("device id missing")?
            .into();
        let _entered = runtime().enter();
        let session = Session::new(config, Some(cache.clone()));
        let connection = runtime().block_on(async {
            tokio::time::timeout(Duration::from_secs(45), session.connect(credentials, true)).await
        });
        match connection {
            Err(_) => {
                session.shutdown();
                bail!("connect_timeout");
            }
            Ok(Err(error)) => {
                session.shutdown();
                use librespot_core::error::ErrorKind;
                match error.kind {
                    ErrorKind::Unauthenticated | ErrorKind::PermissionDenied => {
                        bail!("connect_rejected")
                    }
                    ErrorKind::DeadlineExceeded => bail!("connect_timeout"),
                    _ => bail!("connect_failed"),
                }
            }
            Ok(Ok(())) => {}
        }
        if session.get_user_attribute("type").as_deref() == Some("free") {
            session.shutdown();
            bail!("premium_required");
        }
        if let Ok(mut directory) = OAUTH_DIRECTORY.lock() {
            *directory = data["oauth_directory"].as_str().map(str::to_owned);
        }
        if let Ok(mut device) = DEVICE_ID.lock() {
            *device = data["device_id"].as_str().unwrap_or_default().to_owned();
        }
        librespot_core::audio_key::set_key_source(Box::new(|track, file| {
            Box::pin(sonora_key(track, file))
        }));
        runtime().block_on(lend_token(&session));
        let renewing = session.clone();
        runtime().spawn(async move {
            loop {
                tokio::time::sleep(Duration::from_secs(5 * 60)).await;
                if renewing.is_invalid() {
                    break;
                }
                lend_token(&renewing).await;
            }
        });
        let player = Player::new(
            PlayerConfig {
                bitrate: Bitrate::Bitrate320,
                normalisation: true,
                position_update_interval: Some(Duration::from_millis(500)),
                ..Default::default()
            },
            session.clone(),
            Box::new(NoOpVolume),
            || Box::new(AndroidSink),
        );
        let events = player.get_player_event_channel();
        let result = json!({"username":session.username(), "credentials":cache.credentials()});
        let mut current = ENGINE.lock().map_err(|_| anyhow::anyhow!("player lock"))?;
        if let Some(old) = current.take() {
            old.player.stop();
            old.session.shutdown();
        }
        *current = Some(Engine {
            session,
            player,
            events,
            playing: false,
            position: 0,
            duration: 0,
            title: String::new(),
            artist: String::new(),
            artwork: String::new(),
            ended: false,
            failed: false,
        });
        return Ok(result);
    }
    if command == "search" {
        let session = ENGINE
            .lock()
            .map_err(|_| anyhow::anyhow!("player lock"))?
            .as_ref()
            .context("not signed in")?
            .session
            .clone();
        let term = data["query"].as_str().context("query missing")?;
        let query = percent_encoding::utf8_percent_encode(term, percent_encoding::NON_ALPHANUMERIC);
        let path = format!("/searchview/v3/search?query={query}&entity_types=track&limit=25");
        let mut headers = http::HeaderMap::new();
        headers.insert("accept", "application/x-protobuf".parse()?);
        headers.insert("app-platform", "Android".parse()?);
        let bytes = runtime().block_on(async {
            tokio::time::timeout(
                Duration::from_secs(25),
                session
                    .spclient()
                    .request(&http::Method::GET, &path, Some(headers), None),
            )
            .await
        })??;
        let response = SearchResponse::decode(bytes)?;
        let tracks: Vec<Value> = response.hits.into_iter().filter(|x| x.uri.starts_with("spotify:track:")).map(|hit| {
            let track = hit.track.unwrap_or_default();
            json!({"id":hit.uri,"title":hit.name,"artist":track.artists.iter().map(|a|a.name.as_str()).collect::<Vec<_>>().join(", "),
                "album":track.album.map(|a|a.name).unwrap_or_default(),"source":"spotify","duration":0,
                "artwork":hit.image_uri.strip_prefix("spotify:image:").map(|id|format!("https://i.scdn.co/image/{id}")).unwrap_or_default()})
        }).collect();
        return Ok(json!({"tracks":tracks}));
    }
    let mut guard = ENGINE.lock().map_err(|_| anyhow::anyhow!("player lock"))?;
    if command == "logout" {
        if let Some(engine) = guard.take() {
            engine.player.stop();
            engine.session.shutdown();
        }
        return Ok(json!({}));
    }
    let engine = guard.as_mut().context("not signed in")?;
    match command {
        "play" => {
            let uri = SpotifyUri::from_uri(data["id"].as_str().context("track missing")?)?;
            if !matches!(uri, SpotifyUri::Track { .. }) {
                bail!("track required");
            }
            engine.ended = false;
            engine.failed = false;
            engine.position = 0;
            engine.duration = 0;
            engine.title.clear();
            engine.artist.clear();
            engine.artwork.clear();
            engine.player.load(uri, true, 0);
        }
        "resume" => engine.player.play(),
        "pause" => engine.player.pause(),
        "stop" => {
            engine.player.stop();
            engine.playing = false;
            engine.position = 0;
        }
        "seek" => engine
            .player
            .seek(data["position"].as_u64().unwrap_or(0).min(u32::MAX as u64) as u32),
        "status" => {
            while let Ok(event) = engine.events.try_recv() {
                match event {
                    PlayerEvent::Playing { position_ms, .. } => {
                        engine.playing = true;
                        engine.position = position_ms;
                    }
                    PlayerEvent::PositionChanged { position_ms, .. }
                    | PlayerEvent::PositionCorrection { position_ms, .. } => {
                        engine.position = position_ms
                    }
                    PlayerEvent::Paused { position_ms, .. } => {
                        engine.playing = false;
                        engine.position = position_ms;
                    }
                    PlayerEvent::Stopped { .. } => engine.playing = false,
                    PlayerEvent::EndOfTrack { .. } => {
                        engine.playing = false;
                        engine.ended = true;
                    }
                    PlayerEvent::Unavailable { .. } => {
                        engine.playing = false;
                        engine.failed = true;
                    }
                    PlayerEvent::TrackChanged { audio_item } => {
                        engine.duration = audio_item.duration_ms;
                        engine.title = audio_item.name.clone();
                        engine.artist = audio_item.unique_fields.artists_display();
                        engine.artwork = audio_item
                            .covers
                            .first()
                            .map(|c| c.url.clone())
                            .unwrap_or_default();
                    }
                    _ => {}
                }
            }
            let result = json!({"playing":engine.playing,"position":engine.position,"duration":engine.duration,"title":engine.title,"artist":engine.artist,"artwork":engine.artwork,"ended":engine.ended,"failed":engine.failed});
            engine.ended = false;
            engine.failed = false;
            return Ok(result);
        }
        _ => bail!("unknown command"),
    }
    Ok(json!({}))
}

/// Minimal SearchView wire projections, derived from Sonora's GPL searchview schema.
#[derive(Message)]
struct SearchResponse {
    #[prost(message, repeated, tag = "1")]
    hits: Vec<SearchHit>,
}
#[derive(Message)]
struct SearchHit {
    #[prost(string, tag = "1")]
    uri: String,
    #[prost(string, tag = "2")]
    name: String,
    #[prost(string, tag = "3")]
    image_uri: String,
    #[prost(message, optional, tag = "5")]
    track: Option<SearchTrack>,
}
#[derive(Message)]
struct SearchTrack {
    #[prost(message, optional, tag = "3")]
    album: Option<Related>,
    #[prost(message, repeated, tag = "4")]
    artists: Vec<Related>,
}
#[derive(Message)]
struct Related {
    #[prost(string, tag = "2")]
    name: String,
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_org_sonora_personal_NativeBridge_nativeInit(
    env: JNIEnv,
    object: JObject,
) {
    // librespot reports why a track cannot load only through `log`; route warnings to logcat.
    android_logger::init_once(
        android_logger::Config::default()
            .with_max_level(log::LevelFilter::Warn)
            .with_tag("SonoraNative"),
    );
    if let Ok(vm) = env.get_java_vm() {
        let _ = VM.set(vm);
    }
    if let Ok(reference) = env.new_global_ref(object) {
        let _ = CALLBACK.set(reference);
    }
    let _ = env.exception_clear();
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_org_sonora_personal_NativeBridge_nativeCall(
    mut env: JNIEnv,
    _: JObject,
    command: JString,
    payload: JString,
) -> jstring {
    let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| -> Result<Value> {
        let command: String = env.get_string(&command)?.into();
        let payload: String = env.get_string(&payload)?.into();
        dispatch(&command, serde_json::from_str(&payload)?)
    }));
    // Do not include library errors: authentication errors can contain account response bodies.
    let response = match result {
        Ok(Ok(value)) => json!({"ok":true,"data":value}),
        Ok(Err(error)) => {
            let code = match error.to_string().as_str() {
                "connect_timeout" => "connect_timeout",
                "connect_rejected" => "connect_rejected",
                "connect_failed" => "connect_failed",
                "premium_required" => "premium_required",
                "yt_auth_rejected" => "yt_auth_rejected",
                "spotify_auth_cancelled" => "spotify_auth_cancelled",
                "spotify_auth_failed" => "spotify_auth_failed",
                "spotify_library_relogin" => "spotify_library_relogin",
                "spotify_app_offline" => "spotify_app_offline",
                _ => safe_failure(&error),
            };
            json!({"ok":false,"error":code,"stage":safe_stage(&error)})
        }
        _ => json!({"ok":false,"error":"spotify_request_failed"}),
    };
    env.new_string(response.to_string())
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

/// Exposes only fixed failure categories; upstream error strings may contain private data.
fn safe_failure(error: &anyhow::Error) -> &'static str {
    for cause in error.chain(){match cause.to_string().as_str(){"spotify_library_relogin"=>return "spotify_library_relogin","yt_auth_rejected"=>return "yt_auth_rejected","spotify_auth_cancelled"=>return "spotify_auth_cancelled","spotify_auth_failed"=>return "spotify_auth_failed",_=>{}}}
    if error.is::<tokio::time::error::Elapsed>() {
        return "sync_timeout";
    }
    if error.is::<ytmusic::NetworkBlocked>() {
        return "sync_network_blocked";
    }
    if matches!(
        error.downcast_ref(),
        Some(spotifyapis::auth::AuthError::Credentials)
    ) {
        return "sync_unauthorized";
    }
    for status in [
        spotifyapis::http_status(error).map(|s| s.as_u16()),
        error
            .downcast_ref::<reqwest12::Error>()
            .and_then(|e| e.status())
            .map(|s| s.as_u16()),
    ]
    .into_iter()
    .flatten()
    {
        match status {
            401 => return "sync_unauthorized",
            403 => return "sync_forbidden",
            429 => return "sync_rate_limited",
            500..=599 => return "sync_server_error",
            _ => return "sync_request_rejected",
        }
    }
    if error
        .downcast_ref::<reqwest12::Error>()
        .is_some_and(|e| e.is_timeout())
        || error
            .downcast_ref::<reqwest13::Error>()
            .is_some_and(|e| e.is_timeout())
    {
        return "sync_timeout";
    }
    if error
        .downcast_ref::<reqwest12::Error>()
        .is_some_and(|e| e.is_connect())
        || error
            .downcast_ref::<reqwest13::Error>()
            .is_some_and(|e| e.is_connect())
    {
        return "sync_network";
    }
    if error.is::<prost::DecodeError>() {
        return "sync_response_invalid";
    }
    // ytmusic's original API turns HTTP failures into contextual anyhow errors. Match status only.
    for cause in error.chain() {
        let text = cause.to_string();
        for (status, code) in [
            (401, "sync_unauthorized"),
            (403, "sync_forbidden"),
            (429, "sync_rate_limited"),
            (500, "sync_server_error"),
            (502, "sync_server_error"),
            (503, "sync_server_error"),
        ] {
            if text.contains(&format!("({status} ")) || text.contains(&format!("status {status}")) {
                return code;
            }
        }
    }
    "sync_source_error"
}

fn safe_stage(error:&anyhow::Error)->&'static str{
    for cause in error.chain(){match cause.to_string().as_str(){"sync_stage_session"=>return "session","sync_stage_collection"=>return "collection","sync_stage_playlists"=>return "playlists","sync_stage_playlist_items"=>return "playlist_items","sync_stage_metadata"=>return "metadata",_=>{}}}
    "request"
}
