//! Spotify library through the actual Sonora collection, ListReadService and metadata APIs.
use anyhow::{Context, Result, bail};
use serde_json::{Value, json};
use spotifyapis::{
    Session,
    proto::{
        collection::PageRequest,
        extended_metadata::{ExtensionKind, Track},
        list_read_service::{AttributeKind, ListProjection, ListQuery},
    },
};
use std::time::Duration;

pub async fn read(session: &Session, command: &str, data: &Value) -> Result<Value> {
    if command == "spotify_lyrics" {
        return lyrics(session, data).await;
    }
    if command == "spotify_radio" {
        // The desktop's track radio: Spotify's own station for the seed, in Spotify's order.
        let id = data["id"].as_str().context("track missing")?;
        let id = id.rsplit(':').next().unwrap_or(id);
        let device = data["device_id"].as_str().filter(|d| !d.is_empty()).unwrap_or("0000000000000000000000000000000000000000");
        let station = format!("spotify:station:track:{id}");
        let seed = format!("spotify:track:{id}");
        let sequence = tokio::time::timeout(Duration::from_secs(30), session.resolve_sequence(&station, device))
            .await.context("radio timeout")?.context("cannot resolve Spotify radio")?;
        let mut seen = std::collections::HashSet::new();
        let ids: Vec<String> = sequence
            .tracks
            .into_iter()
            .filter_map(|track| track.uri)
            .filter(|uri| uri.starts_with("spotify:track:") && *uri != seed && seen.insert(uri.clone()))
            .take(50)
            .collect();
        let (tracks, _) = hydrate(session, ids).await?;
        return Ok(json!({"tracks":tracks}));
    }
    if command == "collection_page" {
        let page = tokio::time::timeout(
            Duration::from_secs(30),
            session.collection_page(&PageRequest {
                username: session.username().to_owned(),
                set: "collection".into(),
                token: data["token"].as_str().unwrap_or_default().into(),
                limit: 100,
            }),
        )
        .await.context("sync_stage_collection")?.context("sync_stage_collection")?;
        let mut added = std::collections::HashMap::new();
        let ids = page
            .items
            .into_iter()
            .filter(|item| !item.is_removed && item.uri.starts_with("spotify:track:"))
            .map(|item| {
                if let Some(at) = item.added_at.filter(|at| *at > 0) {
                    added.insert(item.uri.clone(), i64::from(at) * 1000);
                }
                item.uri
            })
            .collect();
        let (mut tracks, omitted) = hydrate(session, ids).await?;
        // When each song was liked, for sorting by date added.
        for track in tracks.iter_mut() {
            if let Some(at) = track["id"].as_str().and_then(|id| added.get(id)) {
                track["added"] = json!(at);
            }
        }
        return Ok(json!({"tracks":tracks,"next":page.next,"omitted":omitted}));
    }
    let from = data["from"].as_u64().unwrap_or_default().min(100_000) as i32;
    let uri = if command == "playlists_page" {
        format!("spotify:user:{}:rootlist", session.username())
    } else {
        let uri = data["id"].as_str().context("playlist missing")?;
        if !uri.starts_with("spotify:playlist:") {
            bail!("invalid playlist")
        };
        uri.to_owned()
    };
    let projection = ListProjection {
        list: &[AttributeKind::ApproximateLength],
        items: &[AttributeKind::Uri],
        referenced: if command == "playlists_page" {
            &[
                AttributeKind::Name,
                AttributeKind::OwnerUsername,
                AttributeKind::PictureFileId,
                AttributeKind::PictureSizes,
            ]
        } else {
            &[]
        },
    };
    let (mut page, _revision) = tokio::time::timeout(
        Duration::from_secs(30),
        session.get_list(
            &ListQuery {
                uri,
                page: Some(100),
                offset: from,
            },
            projection,
        ),
    )
    .await.context("sync_stage_playlists")?.context("sync_stage_playlists")?;
    let length = page.items.len() as i32;
    let next = if length < 100 { -1 } else { from + length };
    if command == "playlists_page" {
        let mut lists = Vec::new();
        for row in page.items.into_iter().filter_map(|item| item.attributes) {
            if !row.uri.starts_with("spotify:playlist:") {
                continue;
            }
            let attrs = page.meta_items.remove(&row.uri).and_then(|item| item.attributes);
            let artwork = attrs.as_ref().and_then(cover).unwrap_or_default();
            let owner = attrs
                .as_ref()
                .map(|a| a.owner_username.clone())
                .filter(|s| !s.is_empty())
                .map(|s| if s == "spotify" { "Spotify".to_owned() } else { s })
                .unwrap_or_default();
            let title = attrs
                .map(|a| a.name)
                .filter(|s| !s.is_empty())
                .unwrap_or_else(|| "Spotify".into());
            lists.push(json!({"id":row.uri,"title":title,"source":"spotify","artwork":artwork,"owner":owner}));
        }
        Ok(json!({"playlists":lists,"next":next}))
    } else {
        let ids = page
            .items
            .into_iter()
            .filter_map(|item| item.attributes)
            .filter(|a| a.uri.starts_with("spotify:track:"))
            .map(|a| a.uri)
            .collect();
        let (tracks, omitted) = hydrate(session, ids).await?;
        Ok(json!({"tracks":tracks,"next":next,"omitted":omitted}))
    }
}
async fn hydrate(session: &Session, ids: Vec<String>) -> Result<(Vec<Value>, usize)> {
    if ids.is_empty() {
        return Ok((Vec::new(), 0));
    }
    let data = tokio::time::timeout(
        Duration::from_secs(30),
        session.extended_metadata(ids.iter().map(|uri| (uri.as_str(), ExtensionKind::TrackV4))),
    )
    .await.context("sync_stage_metadata")?.context("sync_stage_metadata")?;
    let mut tracks = Vec::new();
    let mut omitted = 0;
    for uri in ids {
        let Some(payload) = data.get(&(ExtensionKind::TrackV4, uri.clone())) else {
            omitted += 1;
            continue;
        };
        let track = payload.decode::<Track>()?;
        let album = track.album.as_ref();
        let image = album
            .and_then(|a| a.cover_group.as_ref())
            .and_then(|g| g.image.first())
            .and_then(|i| i.file_id.as_ref());
        let artwork = image
            .map(|bytes| {
                format!(
                    "https://i.scdn.co/image/{}",
                    bytes.iter().map(|b| format!("{b:02x}")).collect::<String>()
                )
            })
            .unwrap_or_default();
        tracks.push(json!({"id":uri,"title":track.name.unwrap_or_else(||"Spotify".into()),"artist":track.artist.iter().filter_map(|a|a.name.as_deref()).collect::<Vec<_>>().join(", "),"album":album.and_then(|a|a.name.as_deref()).unwrap_or_default(),"duration":track.duration_ms.unwrap_or_default().max(0),"source":"spotify","artwork":artwork}));
    }
    Ok((tracks, omitted))
}

/// The playlist card cover, chosen in the same order as the desktop's `playlist_card`.
fn cover(attributes: &spotifyapis::proto::list_read_service::Attributes) -> Option<String> {
    fn image(address: &str) -> Option<String> {
        let hex = |id: &str| id.len() == 40 && id.bytes().all(|b| b.is_ascii_hexdigit());
        if let Some(ids) = address.strip_prefix("spotify:mosaic:") {
            let parts: Vec<&str> = ids.split(':').collect();
            return (parts.len() == 4 && parts.iter().all(|id| hex(id)))
                .then(|| format!("https://mosaic.scdn.co/640/{}", parts.concat()));
        }
        if let Some(id) = address.strip_prefix("spotify:image:") {
            return hex(id).then(|| format!("https://i.scdn.co/image/{id}"));
        }
        address.starts_with("https://").then(|| address.to_owned())
    }
    attributes
        .picture_sizes
        .as_ref()
        .and_then(|sizes| {
            let sizes = &sizes.picture_size;
            ["default", "large", "xlarge", "small"]
                .into_iter()
                .find_map(|target| {
                    sizes
                        .iter()
                        .filter(|size| size.target_name == target)
                        .find_map(|size| image(&size.url))
                })
                .or_else(|| sizes.iter().rev().find_map(|size| image(&size.url)))
        })
        .or_else(|| match std::str::from_utf8(&attributes.picture_file_id) {
            Ok(link) if link.starts_with("spotify:image:") => image(link),
            _ if attributes.picture_file_id.len() == 20 => Some(format!(
                "https://i.scdn.co/image/{}",
                attributes
                    .picture_file_id
                    .iter()
                    .map(|b| format!("{b:02x}"))
                    .collect::<String>()
            )),
            _ => None,
        })
}

/// The desktop's Spotify lyrics: color-lyrics v3, line by line, with timing when Spotify has it.
async fn lyrics(session: &Session, data: &Value) -> Result<Value> {
    use spotifyapis::proto::color_lyrics::SyncType;
    let id = data["id"].as_str().context("track missing")?;
    let id = id.rsplit(':').next().unwrap_or(id);
    let answer = tokio::time::timeout(Duration::from_secs(20), session.lyrics(id))
        .await
        .context("lyrics timeout")?
        .context("cannot fetch Spotify lyrics")?;
    let Some(sheet) = answer.and_then(|answer| answer.lyrics) else {
        return Ok(json!({"lines":[],"synced":false}));
    };
    let synced = sheet.sync_type() != SyncType::Unsynced;
    let lines: Vec<Value> = sheet
        .lines
        .iter()
        .filter(|line| {
            let text = line.words.trim();
            !text.is_empty() && (!synced || text != "♪")
        })
        .map(|line| json!({"start":line.start_time_ms,"end":line.end_time_ms,"text":line.words.trim()}))
        .collect();
    Ok(json!({"lines":lines,"synced":synced && !lines.is_empty()}))
}
