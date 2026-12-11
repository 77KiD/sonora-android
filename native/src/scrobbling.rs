//! The app's way into the desktop's scrobbling (`scrobble/`): each command names a service and carries the
//! account the app keeps for it, so nothing of an account is held here between calls but teal.fm's session.
use std::sync::{Arc, OnceLock};
use std::time::{Duration, UNIX_EPOCH};

use anyhow::{Context, Result, bail};
use serde_json::{Value, json};

use crate::scrobble::{self, Account, Play, Secret, Service, Source, SourceIds, Threshold, audioscrobbler};

/// One of each service for the life of the app, since teal.fm keeps its session in its own.
fn services() -> &'static [Arc<dyn Service>] {
    static SERVICES: OnceLock<Vec<Arc<dyn Service>>> = OnceLock::new();
    SERVICES.get_or_init(scrobble::services)
}

fn service(data: &Value) -> Result<&'static Arc<dyn Service>> {
    let id = data["service"].as_str().context("service missing")?;
    services().iter().find(|service| service.id() == id).context("unknown service")
}

/// Last.fm or Libre.fm, which are linked in steps of their own.
fn browser(data: &Value) -> Result<&'static audioscrobbler::AudioScrobbler> {
    match data["service"].as_str() {
        Some("lastfm") => Ok(&audioscrobbler::LASTFM),
        Some("librefm") => Ok(&audioscrobbler::LIBREFM),
        _ => bail!("unknown service"),
    }
}

fn text(data: &Value, name: &str) -> String {
    data[name].as_str().unwrap_or_default().to_owned()
}

/// What the app's form collected, in the shape the service asks for.
fn secret(service: &str, data: &Value) -> Secret {
    match service {
        "lastfm" => Secret::Keys { key: text(data, "key"), secret: text(data, "secret") },
        "listenbrainz" => Secret::Token { token: text(data, "token"), server: text(data, "server") },
        "maloja" => Secret::Server { url: text(data, "server"), key: text(data, "key") },
        "tealfm" => Secret::Password { identifier: text(data, "identifier"), password: text(data, "password") },
        _ => Secret::None,
    }
}

fn account(data: &Value) -> Result<Account> {
    serde_json::from_value(data["account"].clone()).context("account missing")
}

fn play(data: &Value) -> Result<Play> {
    let artist = text(data, "artist");
    let title = text(data, "title");
    if artist.is_empty() || title.is_empty() {
        bail!("play without an artist or a title");
    }
    let source = data.get("source").filter(|source| source.is_object()).map(|source| Source {
        domain: text(source, "domain"),
        name: text(source, "name"),
        url: text(source, "url"),
        ids: match source["youtube"].as_str() {
            Some(video) => SourceIds::YouTube(video.to_owned()),
            None if source["spotify"].as_bool() == Some(true) => SourceIds::Spotify { album: None, artists: Vec::new() },
            None => SourceIds::None,
        },
    });
    Ok(Play {
        artist,
        title,
        album: Some(text(data, "album")).filter(|album| !album.is_empty()),
        duration: Duration::from_millis(data["duration"].as_u64().unwrap_or(0)),
        at: UNIX_EPOCH + Duration::from_millis(data["at"].as_u64().unwrap_or(0)),
        isrc: None,
        artists: data["artists"]
            .as_array()
            .map(|names| names.iter().filter_map(|name| name.as_str().map(str::to_owned)).collect())
            .unwrap_or_default(),
        track_number: None,
        disc_number: None,
        source,
    })
}

pub async fn read(command: &str, data: &Value) -> Result<Value> {
    match command {
        // The services in the order the settings list them, with what each one's form asks for.
        "scrobble_services" => Ok(json!({ "services": services().iter().map(|service| json!({
            "id": service.id(),
            "link": match service.link() {
                scrobble::Link::Browser => "browser",
                scrobble::Link::Keys => "keys",
                scrobble::Link::Token => "token",
                scrobble::Link::Server => "server",
                scrobble::Link::Password => "password",
            },
            "signup": service.signup(),
            "batch": service.batch().max(1),
        })).collect::<Vec<_>>() })),
        "scrobble_begin" => {
            let service = browser(data)?;
            let (url, callback) = service.begin(secret(&text(data, "service"), data)).await?;
            Ok(json!({ "url": url, "callback": callback }))
        }
        "scrobble_session" => {
            let service = browser(data)?;
            let account = service.session(secret(&text(data, "service"), data), text(data, "token")).await?;
            Ok(json!({ "account": account }))
        }
        "scrobble_connect" => {
            let account = service(data)?.connect(secret(&text(data, "service"), data)).await?;
            Ok(json!({ "account": account }))
        }
        // Which of the services named count the play as heard, each by its own rule.
        "scrobble_earned" => {
            let play = play(&data["play"])?;
            let played = Duration::from_millis(data["played"].as_u64().unwrap_or(0));
            let threshold = Threshold {
                percent: data["percent"].as_u64().map_or(50, |percent| percent.clamp(u64::from(*scrobble::PERCENT_RANGE.start()), u64::from(*scrobble::PERCENT_RANGE.end())) as u8),
                full_play: data["full_play"].as_bool().unwrap_or(true),
            };
            let earned: Vec<&str> = services()
                .iter()
                .filter(|service| service.earned(&play, played, threshold))
                .map(|service| service.id())
                .collect();
            Ok(json!({ "earned": earned }))
        }
        "scrobble_playing" => {
            let position = Duration::from_millis(data["position"].as_u64().unwrap_or(0));
            service(data)?.now_playing(&account(data)?, &play(&data["play"])?, position).await?;
            Ok(json!({}))
        }
        "scrobble_stopped" => {
            service(data)?.stopped(&account(data)?).await?;
            Ok(json!({}))
        }
        "scrobble_submit" => {
            let service = service(data)?;
            let plays = data["plays"].as_array().context("plays missing")?.iter().map(play).collect::<Result<Vec<_>>>()?;
            let account = account(data)?;
            // A request carries at most the service's batch, so one that fails has sent none of it.
            let size = service.batch().max(1);
            let sent = plays.len().min(size);
            service.scrobble(&account, &plays[..sent]).await?;
            Ok(json!({ "sent": sent }))
        }
        _ => bail!("unknown command"),
    }
}
