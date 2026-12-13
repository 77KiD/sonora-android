//! Android bindings for Sonora's YouTube Music library, lyrics, scrobbling and the desktop app's own `music` and `logic`
//! crates (src/official.rs). No audio passes through here: the app plays
//! through Android's own players, and Spotify is reached from Java alone.
mod lyrics;
mod official;
mod romanize;
mod scrobble;
mod scrobbling;
mod sources;
mod upstream;
use std::sync::OnceLock;

use anyhow::{Context, Result, bail};
use jni::{
    JNIEnv,
    objects::{JObject, JString},
    sys::jstring,
};
use serde_json::{Value, json};
use tokio::runtime::Runtime;

static RT: OnceLock<Runtime> = OnceLock::new();

fn runtime() -> &'static Runtime {
    RT.get_or_init(|| {
        tokio::runtime::Builder::new_multi_thread()
            .worker_threads(2)
            .enable_all()
            .build()
            .expect("runtime")
    })
}

fn dispatch(command: &str, data: Value) -> Result<Value> {
    if command == "lyrics" {
        return runtime().block_on(lyrics::read(&data));
    }
    if command == "romanize" {
        let mut lines = data["lines"].as_array().cloned().unwrap_or_default();
        romanize::sheet(&mut lines, &romanize::scripts(&data["scripts"]), data["traditional"].as_bool().unwrap_or(false));
        return Ok(json!({ "lines": lines }));
    }
    if command.starts_with("yt_") {
        return runtime().block_on(upstream::read(command, &data)).with_context(||match command{"yt_playlists"=>"sync_stage_playlists","yt_liked"=>"sync_stage_collection","yt_open"=>"sync_stage_session","yt_playlist"=>"sync_stage_playlist_items",_=>"sync_stage_request"});
    }
    if command.starts_with("official_") {
        return runtime().block_on(official::read(command, &data));
    }
    if command.starts_with("scrobble_") {
        return runtime().block_on(scrobbling::read(command, &data));
    }
    bail!("unknown command")
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_org_sonora_personal_NativeBridge_nativeInit(
    mut env: JNIEnv,
    _: JObject,
) {
    android_logger::init_once(
        android_logger::Config::default()
            .with_max_level(log::LevelFilter::Warn)
            .with_tag("SonoraNative"),
    );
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
            json!({"ok":false,"error":safe_failure(&error),"stage":safe_stage(&error)})
        }
        _ => json!({"ok":false,"error":"sync_source_error"}),
    };
    env.new_string(response.to_string())
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

/// Exposes only fixed failure categories; upstream error strings may contain private data.
fn safe_failure(error: &anyhow::Error) -> &'static str {
    for cause in error.chain(){match cause.to_string().as_str(){"yt_auth_rejected"=>return "yt_auth_rejected",_=>{}}}
    // A scrobbling service's two lasting refusals, which the app treats apart from a passing failure.
    if scrobble::KeyRefused::in_error(error) {
        return "scrobble_key_refused";
    }
    if scrobble::Rejected::in_error(error) {
        return "scrobble_rejected";
    }
    if error.is::<tokio::time::error::Elapsed>() {
        return "sync_timeout";
    }
    if error.is::<ytmusic::NetworkBlocked>() {
        return "sync_network_blocked";
    }
    if let Some(status) = error
        .downcast_ref::<reqwest12::Error>()
        .and_then(|e| e.status())
        .map(|s| s.as_u16())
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
    {
        return "sync_timeout";
    }
    if error
        .downcast_ref::<reqwest12::Error>()
        .is_some_and(|e| e.is_connect())
    {
        return "sync_network";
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
