//! Plays Spotify songs through the official Spotify app on this phone, steered over Spotify
//! Connect. Spotify denies audio keys to Sonora's own player, so this does on Android what the
//! desktop does with Soloist: Spotify's own player plays, and Sonora keeps the queue and controls.

use std::collections::hash_map::DefaultHasher;
use std::hash::{Hash, Hasher};
use std::sync::{Arc, Mutex as Plain};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

use anyhow::{Context, Result, bail};
use serde_json::{Value, json};
use spotifyapis::Session as Api;
use spotifyapis::dealer::{self, Dealer, Event};
use spotifyapis::player_command::Play;
use spotifyapis::proto::connect_state::{
    CLUSTER_TOPIC, Capabilities, Cluster, ClusterUpdate, Device, DeviceInfo, DeviceType,
    PlayerState, PutStateReason, PutStateRequest,
};
use tokio::sync::Mutex;

use crate::upstream;

/// The member type Spotify's own clients register their device state with.
const CONNECT_STATE_MEMBER: i32 = 2;
/// Spotify's Android app signs in with this client.
const ANDROID_APP_CLIENT: &str = "9a8d2f0ce77a4e248bb71fefcb557637";
const DEALER_WAIT: Duration = Duration::from_secs(20);

/// What Sonora needs from the account's Connect cluster, copied out of each push.
#[derive(Clone, Default)]
struct Snapshot {
    active: String,
    /// (device id, name, type, model, client id) of every device online.
    devices: Vec<(String, String, i32, String, String)>,
    track: String,
    title: String,
    artist: String,
    artwork: String,
    playing: bool,
    paused: bool,
    position: i64,
    stamp: i64,
    duration: i64,
}

struct Link {
    directory: String,
    api: Arc<Api>,
    device: String,
    connection: Arc<Plain<String>>,
    latest: Arc<Plain<Snapshot>>,
    task: tokio::task::JoinHandle<()>,
}

/// What Sonora last asked the Spotify app to play.
#[derive(Default)]
struct Playing {
    target: String,
    uri: String,
    /// Set once the app reported this song, so a later change means it ended.
    seen: bool,
    /// The song's title: Spotify may play it under another id (track relinking).
    title: String,
    position: u64,
    sent: i64,
    resent: u8,
    /// The next song, set in the app's own queue so the app crossfades into it as its settings say.
    queued: Option<(String, String)>,
}

/// Asks the Spotify app to play one song, as its own context, as Sonora's desktop starts one.
async fn send_play(link: &Link, connection: &str, target: &str, uri: &str, position: u64) -> Result<()> {
    let url = format!("context://{uri}");
    link.api
        .connect_device(&link.device, target, connection)
        .play(Play {
            context_uri: uri,
            context_url: &url,
            target: Some((uri, "")),
            position: Duration::from_millis(position),
            paused: false,
            shuffle: Some(false),
            repeat_context: Some(false),
            repeat_track: Some(false),
            origin: ("sonora", env!("CARGO_PKG_VERSION")),
            tracks: &[],
        })
        .await
        .context("connect_play")?;
    Ok(())
}

static LINK: Mutex<Option<Link>> = Mutex::const_new(None);
static PLAYING: Plain<Option<Playing>> = Plain::new(None);
/// The song a followed device plays, looked up once: a device steered by the desktop's Sonora names its song
/// by id alone.
static LOOKED: Plain<Option<(String, Value)>> = Plain::new(None);
/// When `connect_status` last asked for the cluster itself.
static PULLED: std::sync::atomic::AtomicI64 = std::sync::atomic::AtomicI64::new(0);

fn now_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|time| time.as_millis() as i64)
        .unwrap_or_default()
}

/// A stable Connect device id for Sonora's hidden observer, distinct from librespot's.
fn observer_id(directory: &str) -> String {
    let mut parts = String::new();
    for salt in 0..3u8 {
        let mut hasher = DefaultHasher::new();
        (directory, "sonora-connect", salt).hash(&mut hasher);
        parts.push_str(&format!("{:016x}", hasher.finish()));
    }
    parts.truncate(40);
    parts
}

fn snapshot(cluster: &Cluster) -> Snapshot {
    let mut shot = Snapshot {
        active: cluster.active_device_id.clone(),
        devices: cluster
            .device
            .iter()
            .map(|(id, info)| {
                (
                    id.clone(),
                    info.name.clone(),
                    info.device_type,
                    info.model.clone(),
                    info.client_id.clone(),
                )
            })
            .collect(),
        ..Default::default()
    };
    if let Some(state) = &cluster.player_state {
        if let Some(track) = &state.track {
            shot.track = track.uri.clone();
            let meta = |key: &str| track.metadata.get(key).cloned().unwrap_or_default();
            shot.title = meta("title");
            shot.artist = meta("artist_name");
            shot.artwork = meta("image_url")
                .strip_prefix("spotify:image:")
                .map(|id| format!("https://i.scdn.co/image/{id}"))
                .unwrap_or_default();
        }
        shot.playing = state.is_playing && !state.is_paused;
        shot.paused = state.is_paused;
        shot.position = state.position_at_timestamp_ms;
        shot.stamp = state.timestamp_ms;
        shot.duration = state.duration_ms;
    }
    shot
}

/// Registers Sonora as a hidden observer so Spotify pushes the account's cluster to it.
async fn register(api: &Api, device: &str, connection: &str) -> Result<Cluster> {
    let info = DeviceInfo {
        name: "Sonora".into(),
        device_id: device.to_owned(),
        client_id: api.client_id().to_owned(),
        device_type: DeviceType::Observer as i32,
        capabilities: Some(Capabilities {
            needs_full_player_state: true,
            is_observable: true,
            supports_gzip_pushes: true,
            supports_playlist_v2: true,
            supported_types: vec!["audio/track".into()],
            hidden: true,
            ..Default::default()
        }),
        ..Default::default()
    };
    let request = PutStateRequest {
        member_type: CONNECT_STATE_MEMBER,
        put_state_reason: PutStateReason::NewDevice as i32,
        client_side_timestamp_ms: now_ms() as u64,
        device: Some(Device {
            device_info: Some(info),
            player_state: Some(PlayerState {
                session_id: observer_id(connection),
                playback_speed: 1.,
                ..Default::default()
            }),
        }),
        ..Default::default()
    };
    api.put_device_state(device, connection, &request).await
}

/// Opens (or reuses) the Connect link for the account whose OAuth grant is in `directory`.
async fn link(directory: &str) -> Result<()> {
    let mut held = LINK.lock().await;
    if let Some(link) = held.as_ref() {
        if link.directory == directory && !link.task.is_finished() {
            return Ok(());
        }
    }
    if let Some(old) = held.take() {
        old.task.abort();
    }
    let api = upstream::spotify_session(&json!({ "directory": directory }))
        .await
        .context("connect_session")?;
    let device = observer_id(directory);
    let mut pushes = Dealer::start(api.clone());
    let first = tokio::time::timeout(DEALER_WAIT, async {
        loop {
            match pushes.next().await {
                Some(Event::Connected(id)) => break Some(id),
                Some(_) => continue,
                None => break None,
            }
        }
    })
    .await
    .ok()
    .flatten()
    .context("connect_dealer")?;
    let cluster = register(&api, &device, &first).await.context("connect_register")?;
    let connection = Arc::new(Plain::new(first));
    let latest = Arc::new(Plain::new(snapshot(&cluster)));
    let task = {
        let (api, device, connection, latest) =
            (api.clone(), device.clone(), connection.clone(), latest.clone());
        tokio::spawn(async move {
            while let Some(event) = pushes.next().await {
                match event {
                    Event::Connected(id) => {
                        if let Ok(mut held) = connection.lock() {
                            *held = id.clone();
                        }
                        match register(&api, &device, &id).await {
                            Ok(cluster) => {
                                if let Ok(mut shot) = latest.lock() {
                                    *shot = snapshot(&cluster);
                                }
                            }
                            Err(error) => log::warn!("connect: cannot register again: {error:#}"),
                        }
                    }
                    Event::Message(message) if dealer::topic(&message.uri, CLUSTER_TOPIC) => {
                        if let Ok(ClusterUpdate {
                            cluster: Some(cluster),
                        }) = message.decode_protobuf::<ClusterUpdate>()
                        {
                            if let Ok(mut shot) = latest.lock() {
                                *shot = snapshot(&cluster);
                            }
                        }
                    }
                    Event::Command(_, reply) => reply.send(false),
                    _ => {}
                }
            }
        })
    };
    *held = Some(Link {
        directory: directory.to_owned(),
        api,
        device,
        connection,
        latest,
        task,
    });
    Ok(())
}

/// The Spotify app on this phone: a smartphone signed in with Spotify's Android client,
/// preferring the one whose model or name matches this phone.
fn phone_app(shot: &Snapshot, model: &str, name: &str) -> Option<String> {
    let phones: Vec<_> = shot
        .devices
        .iter()
        .filter(|(_, _, kind, _, client)| {
            *kind == DeviceType::Smartphone as i32 || client == ANDROID_APP_CLIENT
        })
        .collect();
    phones
        .iter()
        .find(|(_, device, _, device_model, _)| {
            (!model.is_empty() && device_model.eq_ignore_ascii_case(model))
                || (!name.is_empty() && device == name)
        })
        .or_else(|| phones.iter().find(|(_, _, _, _, client)| client == ANDROID_APP_CLIENT))
        .or_else(|| phones.first())
        .map(|(id, ..)| id.clone())
}

async fn remote<T>(
    f: impl AsyncFnOnce(&spotifyapis::player_command::ConnectDevice<'_>) -> Result<T>,
) -> Result<T> {
    let held = LINK.lock().await;
    let link = held.as_ref().context("connect_closed")?;
    let target = PLAYING
        .lock()
        .ok()
        .and_then(|playing| playing.as_ref().map(|playing| playing.target.clone()))
        .context("connect_idle")?;
    let connection = link.connection.lock().map(|c| c.clone()).unwrap_or_default();
    let device = link.api.connect_device(&link.device, &target, &connection);
    f(&device).await
}

/// Opens the link if needed and asks for the cluster again: the Spotify app may have come online since
/// the last push. A link whose dealer connection went stale (Doze cut Sonora's network) is made anew.
async fn refresh(directory: &str) -> Result<()> {
    link(directory).await?;
    let mut fresh = false;
    loop {
        let held = LINK.lock().await;
        let link = held.as_ref().context("connect_closed")?;
        let connection = link.connection.lock().map(|c| c.clone()).unwrap_or_default();
        match register(&link.api, &link.device, &connection).await {
            Ok(cluster) => {
                if let Ok(mut shot) = link.latest.lock() {
                    *shot = snapshot(&cluster);
                }
                return Ok(());
            }
            Err(error) if !fresh => {
                log::warn!("connect: link is stale, opening it again: {error:#}");
                drop(held);
                if let Some(old) = LINK.lock().await.take() {
                    old.task.abort();
                }
                self::link(directory).await?;
                fresh = true;
            }
            Err(error) => return Err(error).context("connect_register"),
        }
    }
}

/// Handles the `connect_*` commands of the Java player.
pub async fn command(command: &str, data: &Value) -> Result<Value> {
    match command {
        "connect_play" => {
            let directory = data["directory"].as_str().context("directory missing")?;
            let uri = data["id"].as_str().context("track missing")?.to_owned();
            if !uri.starts_with("spotify:track:") {
                bail!("track required");
            }
            refresh(directory).await?;
            let held = LINK.lock().await;
            let link = held.as_ref().context("connect_closed")?;
            let connection = link.connection.lock().map(|c| c.clone()).unwrap_or_default();
            let shot = link.latest.lock().map(|s| s.clone()).unwrap_or_default();
            let model = data["model"].as_str().unwrap_or_default();
            let name = data["name"].as_str().unwrap_or_default();
            let Some(target) = phone_app(&shot, model, name) else {
                bail!("spotify_app_offline");
            };
            let position = data["position"].as_u64().unwrap_or(0);
            send_play(link, &connection, &target, &uri, position).await?;
            if let Ok(mut playing) = PLAYING.lock() {
                *playing = Some(Playing {
                    target,
                    uri,
                    seen: false,
                    title: data["title"].as_str().unwrap_or_default().to_owned(),
                    position,
                    sent: now_ms(),
                    resent: 0,
                    queued: None,
                });
            }
            Ok(json!({}))
        }
        // Whether the phone's Spotify app is on Spotify Connect now, so Sonora can wake it before its song.
        "connect_ready" => {
            let directory = data["directory"].as_str().context("directory missing")?;
            refresh(directory).await?;
            let held = LINK.lock().await;
            let link = held.as_ref().context("connect_closed")?;
            let shot = link.latest.lock().map(|s| s.clone()).unwrap_or_default();
            let online = phone_app(&shot, data["model"].as_str().unwrap_or_default(), data["name"].as_str().unwrap_or_default()).is_some();
            Ok(json!({ "online": online }))
        }
        "connect_pause" => {
            let result = remote(async |device| device.pause().await).await;
            if let Err(error) = &result {
                // What Spotify's player was doing when it refused, to tell a restriction from a wrong target.
                if let Some(link) = LINK.lock().await.as_ref() {
                    let connection = link.connection.lock().map(|c| c.clone()).unwrap_or_default();
                    let shot = match register(&link.api, &link.device, &connection).await {
                        Ok(cluster) => snapshot(&cluster),
                        Err(_) => link.latest.lock().map(|s| s.clone()).unwrap_or_default(),
                    };
                    let target = PLAYING.lock().ok().and_then(|p| p.as_ref().map(|p| p.target.clone())).unwrap_or_default();
                    log::warn!(
                        "connect: pause refused ({error:#}); playing={} paused={} track={} active_is_target={}",
                        shot.playing, shot.paused, shot.track, shot.active == target
                    );
                }
            }
            result.map(|_| json!({}))
        }
        "connect_next" => {
            let uri = data["id"].as_str().context("track missing")?.to_owned();
            if !uri.starts_with("spotify:track:") {
                bail!("track required");
            }
            let title = data["title"].as_str().unwrap_or_default().to_owned();
            let next = [(uri.clone(), None, false)];
            remote(async move |device| device.set_queue(&[], &next).await).await?;
            if let Ok(mut playing) = PLAYING.lock() {
                if let Some(playing) = playing.as_mut() {
                    playing.queued = Some((uri, title));
                }
            }
            Ok(json!({}))
        }
        "connect_resume" => remote(async |device| device.resume().await).await.map(|_| json!({})),
        "connect_seek" => {
            let at = Duration::from_millis(data["position"].as_u64().unwrap_or(0));
            remote(async move |device| device.seek(at).await).await.map(|_| json!({}))
        }
        "connect_stop" => {
            let was = PLAYING.lock().ok().and_then(|mut playing| playing.take());
            if let Some(was) = was {
                if let Some(link) = LINK.lock().await.as_ref() {
                    let connection = link.connection.lock().map(|c| c.clone()).unwrap_or_default();
                    let _ = link
                        .api
                        .connect_device(&link.device, &was.target, &connection)
                        .pause()
                        .await;
                }
            }
            Ok(json!({}))
        }
        "connect_status" => {
            let shot = match LINK.lock().await.as_ref() {
                Some(link) => {
                    // An app just woken may not push its state to Sonora: until the song shows up,
                    // ask for the cluster every few seconds.
                    let unseen = PLAYING.lock().ok().is_some_and(|p| p.as_ref().is_some_and(|p| !p.seen));
                    let now = now_ms();
                    if unseen && now - PULLED.load(std::sync::atomic::Ordering::Relaxed) >= 3000 {
                        PULLED.store(now, std::sync::atomic::Ordering::Relaxed);
                        let connection = link.connection.lock().map(|c| c.clone()).unwrap_or_default();
                        match register(&link.api, &link.device, &connection).await {
                            Ok(cluster) => {
                                if let Ok(mut shot) = link.latest.lock() {
                                    *shot = snapshot(&cluster);
                                }
                            }
                            Err(error) => log::warn!("connect: cannot read the Spotify app's state: {error:#}"),
                        }
                    }
                    let shot = link.latest.lock().map(|s| s.clone()).unwrap_or_default();
                    // An app that has just woken restores its own last song over Sonora's: ask again.
                    let again = PLAYING.lock().ok().and_then(|mut guard| {
                        let p = guard.as_mut()?;
                        // The same song under a relinked id is still Sonora's song.
                        if !p.seen && shot.active == p.target && !shot.track.is_empty() && shot.track != p.uri
                            && !p.title.is_empty() && shot.title.eq_ignore_ascii_case(&p.title)
                        {
                            p.uri = shot.track.clone();
                        }
                        let stale = !p.seen && p.resent < 2 && shot.active == p.target
                            && !shot.track.is_empty() && shot.track != p.uri && now - p.sent >= 2500;
                        stale.then(|| {
                            p.resent += 1;
                            p.sent = now;
                            (p.target.clone(), p.uri.clone(), p.position)
                        })
                    });
                    if let Some((target, uri, position)) = again {
                        let connection = link.connection.lock().map(|c| c.clone()).unwrap_or_default();
                        if let Err(error) = send_play(link, &connection, &target, &uri, position).await {
                            log::warn!("connect: cannot play again: {error:#}");
                        }
                    }
                    shot
                }
                None => return Ok(json!({"failed": true})),
            };
            let mut guard = PLAYING.lock().map_err(|_| anyhow::anyhow!("connect lock"))?;
            let Some(playing) = guard.as_mut() else {
                return Ok(json!({"playing": false}));
            };
            // The app moved on to the song Sonora set next: it is Sonora's song now.
            let mut advanced = false;
            if playing.seen && shot.active == playing.target && shot.track != playing.uri {
                if let Some((uri, title)) = playing.queued.clone() {
                    if shot.track == uri || (!title.is_empty() && shot.title.eq_ignore_ascii_case(&title)) {
                        playing.uri = shot.track.clone();
                        playing.title = title;
                        playing.queued = None;
                        advanced = true;
                    }
                }
            }
            let ours = shot.track == playing.uri && shot.active == playing.target;
            if ours {
                playing.seen = true;
            }
            let mut position = shot.position;
            if shot.playing && shot.stamp > 0 {
                position += (now_ms() - shot.stamp).max(0);
            }
            if shot.duration > 0 {
                position = position.min(shot.duration);
            }
            // The song ended once the app moved on to another song (autoplay), went idle, or
            // stopped paused at its end.
            let ended = playing.seen
                && (!ours
                    || (shot.paused && shot.duration > 0 && position >= shot.duration - 1500));
            Ok(json!({
                "playing": ours && shot.playing,
                "advanced": advanced,
                "position": if ours { position.max(0) } else { 0 },
                "duration": if ours { shot.duration } else { 0 },
                "ended": ended,
                "title": if ours { shot.title } else { String::new() },
                "artist": if ours { shot.artist } else { String::new() },
                "artwork": if ours { shot.artwork } else { String::new() },
            }))
        }
        // ---- Another device of the account, followed and steered from this phone ----------------
        // The account's devices on Spotify Connect, and which of them plays.
        "connect_devices" => {
            let directory = data["directory"].as_str().context("directory missing")?;
            refresh(directory).await?;
            let held = LINK.lock().await;
            let link = held.as_ref().context("connect_closed")?;
            let shot = link.latest.lock().map(|s| s.clone()).unwrap_or_default();
            let phone = phone_app(&shot, data["model"].as_str().unwrap_or_default(), data["name"].as_str().unwrap_or_default());
            let devices: Vec<Value> = shot
                .devices
                .iter()
                .filter(|(id, _, kind, _, _)| *kind != DeviceType::Observer as i32 && *id != link.device)
                .map(|(id, name, kind, _, _)| {
                    json!({
                        "id": id,
                        "name": name,
                        "kind": kind,
                        "active": *id == shot.active,
                        "phone": phone.as_deref() == Some(id.as_str()),
                    })
                })
                .collect();
            Ok(json!({
                "devices": devices,
                "title": shot.title,
                "artist": shot.artist,
                "playing": shot.playing,
            }))
        }
        // Takes a device as the one the pause, resume, seek and skip commands go to, with the song it plays
        // as its own; nothing is asked of the device itself.
        "connect_follow" => {
            let directory = data["directory"].as_str().context("directory missing")?;
            let target = data["device"].as_str().context("device missing")?.to_owned();
            refresh(directory).await?;
            let held = LINK.lock().await;
            let link = held.as_ref().context("connect_closed")?;
            let shot = link.latest.lock().map(|s| s.clone()).unwrap_or_default();
            if !shot.devices.iter().any(|(id, ..)| *id == target) {
                bail!("spotify_device_offline");
            }
            if let Ok(mut playing) = PLAYING.lock() {
                *playing = Some(Playing {
                    target,
                    uri: shot.track.clone(),
                    seen: true,
                    title: shot.title.clone(),
                    position: 0,
                    sent: now_ms(),
                    resent: 0,
                    queued: None,
                });
            }
            Ok(json!({}))
        }
        // Lets the followed device go, without stopping it.
        "connect_unfollow" => {
            if let Ok(mut playing) = PLAYING.lock() {
                playing.take();
            }
            Ok(json!({}))
        }
        "connect_skip" => {
            if data["forward"].as_bool().unwrap_or(true) {
                remote(async |device| device.next().await).await.map(|_| json!({}))
            } else {
                remote(async |device| device.previous().await).await.map(|_| json!({}))
            }
        }
        // What the followed device plays now. The cluster is pushed as it changes; it is also asked for now
        // and then, as a push can be lost while the phone sleeps.
        "connect_watch" => {
            let directory = data["directory"].as_str().context("directory missing")?;
            let now = now_ms();
            if now - PULLED.load(std::sync::atomic::Ordering::Relaxed) >= 10_000 {
                PULLED.store(now, std::sync::atomic::Ordering::Relaxed);
                if let Err(error) = refresh(directory).await {
                    log::warn!("connect: cannot read the followed device's state: {error:#}");
                }
            }
            let held = LINK.lock().await;
            let link = held.as_ref().context("connect_closed")?;
            let shot = link.latest.lock().map(|s| s.clone()).unwrap_or_default();
            let target = PLAYING
                .lock()
                .ok()
                .and_then(|playing| playing.as_ref().map(|playing| playing.target.clone()))
                .context("connect_idle")?;
            let online = shot.devices.iter().any(|(id, ..)| *id == target);
            let active = shot.active == target;
            let mut position = shot.position;
            if shot.playing && shot.stamp > 0 {
                position += (now_ms() - shot.stamp).max(0);
            }
            if shot.duration > 0 {
                position = position.min(shot.duration);
            }
            let (mut title, mut artist, mut artwork) = (shot.title.clone(), shot.artist.clone(), shot.artwork.clone());
            if active && !shot.track.is_empty() && title.is_empty() {
                let known = LOOKED
                    .lock()
                    .ok()
                    .and_then(|looked| looked.as_ref().filter(|(uri, _)| *uri == shot.track).map(|(_, song)| song.clone()));
                let found = match known {
                    Some(song) => Some(song),
                    None => match crate::library::hydrate(&link.api, vec![shot.track.clone()]).await {
                        Ok((songs, _)) => songs.into_iter().next(),
                        Err(error) => {
                            log::warn!("connect: cannot name the followed device's song: {error:#}");
                            None
                        }
                    },
                };
                if let Some(song) = found {
                    title = song["title"].as_str().unwrap_or_default().to_owned();
                    artist = song["artist"].as_str().unwrap_or_default().to_owned();
                    if artwork.is_empty() {
                        artwork = song["artwork"].as_str().unwrap_or_default().to_owned();
                    }
                    if let Ok(mut looked) = LOOKED.lock() {
                        *looked = Some((shot.track.clone(), song));
                    }
                }
            }
            Ok(json!({
                "online": online,
                "active": active,
                "track": if active { shot.track } else { String::new() },
                "title": if active { title } else { String::new() },
                "artist": if active { artist } else { String::new() },
                "artwork": if active { artwork } else { String::new() },
                "playing": active && shot.playing,
                "position": if active { position.max(0) } else { 0 },
                "duration": if active { shot.duration } else { 0 },
            }))
        }
        _ => bail!("unknown command"),
    }
}
