//! Android bindings for the actual upstream YouTube library and Spotify OAuth implementation.
use anyhow::{Context, Result, bail};
use serde_json::{Value, json};
use spotifyapis::{Session as SpotifySession, auth::OAuth};
use std::{
    collections::HashMap,
    path::PathBuf,
    sync::{
        Arc, Mutex, OnceLock,
        atomic::{AtomicU64, Ordering},
    },
    time::Duration,
};
use ytmusic::YtMusic;

pub const SPOTIFY_CLIENT: &str = "65b708073fc0480ea92a077233ca87bd";
pub const SPOTIFY_REDIRECT: &str = "http://127.0.0.1:8989/login";
static YOUTUBE: OnceLock<Mutex<HashMap<u64, Arc<YtMusic>>>> = OnceLock::new();
static NEXT: AtomicU64 = AtomicU64::new(1);
static OAUTH_PATH: Mutex<Option<PathBuf>> = Mutex::new(None);
static OAUTH_URL: Mutex<String> = Mutex::new(String::new());
static SPOTIFY_API: tokio::sync::Mutex<Option<(PathBuf, Arc<SpotifySession>)>> =
    tokio::sync::Mutex::const_new(None);

/// Shares the original OAuth session across concurrent library reads, including refresh rotation.
pub async fn spotify_session(data: &Value) -> Result<Arc<SpotifySession>> {
    let path = PathBuf::from(
        data["directory"]
            .as_str()
            .context("private directory missing")?,
    )
    .join("spotify-oauth.json");
    let mut kept = SPOTIFY_API.lock().await;
    if let Some((current, session)) = kept.as_ref() {
        if current == &path && session.has_current_grant() {
            return Ok(session.clone());
        }
    }
    let grant = OAuth::restore(path.clone(), SPOTIFY_CLIENT)?.context("spotify_library_relogin")?;
    let session = Arc::new(SpotifySession::new(grant));
    tokio::time::timeout(Duration::from_secs(30), session.access_token()).await??;
    *kept = Some((path, session.clone()));
    Ok(session)
}

fn sessions() -> &'static Mutex<HashMap<u64, Arc<YtMusic>>> {
    YOUTUBE.get_or_init(Default::default)
}
fn youtube(data: &Value) -> Result<Arc<YtMusic>> {
    let id = data["session"]
        .as_u64()
        .context("youtube session missing")?;
    sessions()
        .lock()
        .map_err(|_| anyhow::anyhow!("session lock"))?
        .get(&id)
        .cloned()
        .context("yt_auth_rejected")
}
fn track(track: ytmusic::Track) -> Option<Value> {
    let id = track.video_id?;
    Some(
        json!({"id":id,"title":track.title,"artist":track.artists.iter().map(|a|a.name.as_str()).collect::<Vec<_>>().join(", "),
        "album":track.album.as_ref().map(|a|a.name.as_str()).unwrap_or_default(),"source":"youtube",
        "duration":track.duration.map(|d|d.as_millis() as u64).unwrap_or_default(),
        "artwork":ytmusic::best_thumbnail(&track.thumbnails).map(|t|t.url.as_str()).unwrap_or_default()}),
    )
}

/// Library playlists in either grid or list layout, following both continuation styles.
/// Returns the playlists and a content-free shape summary (renderer counts only) for diagnostics.
async fn library_playlists_any_layout(api: &YtMusic) -> Result<(Vec<Value>, String)> {
    use ytmusic::{Client, parse};
    const MAX_PAGES: usize = 50;
    let mut response = api
        .execute(
            "browse",
            Client::Music,
            json!({"browseId":"FEmusic_liked_playlists"}),
        )
        .await?;
    let mut lists = Vec::new();
    let mut seen = std::collections::HashSet::new();
    let (mut two_row, mut rows, mut pages) = (0usize, 0usize, 0usize);
    loop {
        pages += 1;
        let cards = parse::find_renderers(&response, "musicTwoRowItemRenderer");
        let items = parse::find_renderers(&response, "musicResponsiveListItemRenderer");
        two_row += cards.len();
        rows += items.len();
        let found = cards
            .into_iter()
            .filter_map(parse::two_row_playlist)
            .chain(items.into_iter().filter_map(parse::list_item_playlist));
        for list in found {
            if list.id == "LM" || !seen.insert(list.id.clone()) {
                continue;
            }
            lists.push(json!({"id":list.id,"title":list.title,"source":"youtube","owner":list.author.clone().unwrap_or_default(),"artwork":ytmusic::best_thumbnail(&list.thumbnails).map(|t|t.url.as_str()).unwrap_or_default()}));
        }
        let token = [
            "gridRenderer",
            "gridContinuation",
            "musicShelfRenderer",
            "musicShelfContinuation",
        ]
        .into_iter()
        .flat_map(|key| parse::find_renderers(&response, key))
        .find_map(parse::shelf_continuation)
        .or_else(|| {
            parse::find_renderers(&response, "continuationItemRenderer")
                .into_iter()
                .find_map(|item| {
                    item.pointer("/continuationEndpoint/continuationCommand/token")
                        .and_then(Value::as_str)
                        .map(str::to_owned)
                })
        });
        let Some(token) = token.filter(|_| pages < MAX_PAGES) else {
            break;
        };
        response = api
            .execute("browse", Client::Music, json!({"continuation": token}))
            .await?;
    }
    let shape = format!("two_row={two_row},list_rows={rows},pages={pages}");
    Ok((lists, shape))
}

pub async fn read(command: &str, data: &Value) -> Result<Value> {
    if command == "yt_open" {
        let cookies = data["cookies"]
            .as_str()
            .context("youtube cookies missing")?;
        let index = data["authuser"].as_u64().unwrap_or_default() as usize;
        let page = data["page_id"].as_str().unwrap_or_default();
        let mut api = YtMusic::with_cookies(cookies).as_user(index);
        if !page.is_empty() {
            api = api.as_page(page);
        }
        let directory = PathBuf::from(
            data["directory"]
                .as_str()
                .context("private directory missing")?,
        );
        std::fs::create_dir_all(&directory)?;
        let suffix = page
            .chars()
            .filter(char::is_ascii_alphanumeric)
            .take(100)
            .collect::<String>();
        let cookie_file = |page: &str| {
            let suffix = page
                .chars()
                .filter(char::is_ascii_alphanumeric)
                .take(100)
                .collect::<String>();
            directory.join(format!("youtube-{index}-{suffix}.json"))
        };
        let path = directory.join(format!("youtube-{index}-{suffix}.json"));
        // Channel switches keep the same Google sign-in: start the new channel from the cookies the
        // current channel has rotated to, not the original (by now superseded) sign-in cookies.
        if let Some(from) = data["copy_from_page"].as_str() {
            let source = cookie_file(from);
            if source != path && source.exists() {
                std::fs::copy(&source, &path)?;
            }
        }
        let fresh = data["fresh"].as_bool() == Some(true);
        // New sign-ins validate before replacing a cached identity; restores load rotated cookies first.
        let fresh_profile = if fresh {
            Some(
                tokio::time::timeout(Duration::from_secs(25), api.profile())
                    .await?
                    .map_err(|_| anyhow::anyhow!("yt_auth_rejected"))?,
            )
        } else {
            None
        };
        if fresh {
            match std::fs::remove_file(&path) {
                Ok(()) => {}
                Err(e) if e.kind() == std::io::ErrorKind::NotFound => {}
                Err(e) => return Err(e.into()),
            }
        }
        let api = Arc::new(api.persist_cookies(path));
        if !fresh {
            let _ = tokio::time::timeout(Duration::from_secs(8), api.rotate_cookies()).await;
        }
        let profile = match fresh_profile {
            Some(profile) => profile,
            None => tokio::time::timeout(Duration::from_secs(25), api.profile())
                .await?
                .map_err(|_| anyhow::anyhow!("yt_auth_rejected"))?,
        };
        let id = NEXT.fetch_add(1, Ordering::Relaxed);
        let mut kept = sessions()
            .lock()
            .map_err(|_| anyhow::anyhow!("session lock"))?;
        if kept.len() >= 16 {
            if let Some(oldest) = kept.keys().copied().min() {
                kept.remove(&oldest);
            }
        }
        kept.insert(id, api);
        return Ok(json!({"session":id,"name":profile.name}));
    }
    if command == "yt_close" {
        if let Some(id) = data["session"].as_u64() {
            sessions()
                .lock()
                .map_err(|_| anyhow::anyhow!("session lock"))?
                .remove(&id);
        }
        return Ok(json!({}));
    }
    if command == "yt_search" {
        let api = if data["session"].as_u64().is_some() {
            youtube(data)?
        } else {
            Arc::new(YtMusic::anonymous())
        };
        let found = tokio::time::timeout(
            Duration::from_secs(30),
            api.search_songs(data["query"].as_str().context("query missing")?),
        )
        .await??;
        return Ok(json!({"tracks":found.into_iter().filter_map(track).collect::<Vec<_>>()}));
    }
    if command == "yt_stream" {
        // The desktop's way to play a YouTube song: the audio stream itself, with no video and no player page.
        let api = if data["session"].as_u64().is_some() {
            youtube(data)?
        } else {
            Arc::new(YtMusic::anonymous())
        };
        let id = data["id"].as_str().context("video missing")?;
        let format = tokio::time::timeout(Duration::from_secs(45), api.best_audio(id))
            .await
            .context("yt_stream_timeout")??;
        return Ok(json!({
            "url": format.url,
            "itag": format.itag,
            "mime": format.mime,
            "codec": format.codec,
            "bitrate": format.bitrate,
            "length": format.content_length,
            "loudness": format.loudness_db,
            "duration": format.duration.map(|d| d.as_millis() as u64),
            "user_agent": format.user_agent,
        }));
    }
    if command == "yt_home" {
        // The desktop's YouTube Music home: the shelves of YouTube's own home feed, followed through its
        // continuations, with Quick picks lifted out and the shelf of music videos left out.
        use ytmusic::nav::Nav as _;
        use ytmusic::{Client, parse};
        let api = if data["session"].as_u64().is_some() {
            youtube(data)?
        } else {
            Arc::new(YtMusic::anonymous())
        };
        fn thumb(thumbnails: &[ytmusic::Thumbnail]) -> String {
            thumbnails
                .iter()
                .find(|thumb| thumb.width >= 226)
                .or_else(|| thumbnails.last())
                .map(|thumb| thumb.url.clone())
                .unwrap_or_default()
        }
        fn card(node: &Value) -> Option<Value> {
            if let Some(list) = parse::two_row_playlist(node) {
                return Some(json!({"kind":"playlist","id":list.id,"title":list.title,"owner":list.author.unwrap_or_default(),"source":"youtube","artwork":thumb(&list.thumbnails)}));
            }
            if let Some(album) = parse::two_row_album(node) {
                let artists = album.artists.iter().map(|artist| artist.name.as_str()).collect::<Vec<_>>().join(", ");
                return Some(json!({"kind":"album","id":album.browse_id,"title":album.title,"owner":artists,"source":"youtube","artwork":thumb(&album.thumbnails)}));
            }
            let song = parse::list_item_track(node).or_else(|| {
                // A song shown as a card: its play button names the video.
                let renderer = node.at(&["musicTwoRowItemRenderer"])?;
                let page = renderer.str_at(&["navigationEndpoint", "browseEndpoint", "browseEndpointContextSupportedConfigs", "browseEndpointContextMusicConfig", "pageType"]);
                if page.is_some() {
                    return None;
                }
                let video = renderer.str_at(&["thumbnailOverlay", "musicItemThumbnailOverlayRenderer", "content", "musicPlayButtonRenderer", "playNavigationEndpoint", "watchEndpoint", "videoId"])?;
                Some(ytmusic::Track {
                    video_id: Some(video.to_owned()),
                    title: renderer.run_text(&["title"])?,
                    artists: parse::artist_runs(renderer.runs(&["subtitle"])),
                    album: None,
                    duration: None,
                    thumbnails: parse::thumbnails(renderer),
                    explicit: parse::explicit(renderer),
                    available: true,
                    kind: ytmusic::TrackKind::Song,
                    set_video_id: None,
                    liked: None,
                    views: None,
                })
            })?;
            Some(json!({"kind":"track","track":track(song)?}))
        }
        let mut quick: Vec<Value> = Vec::new();
        let mut sections: Vec<Value> = Vec::new();
        let mut answer = tokio::time::timeout(
            Duration::from_secs(30),
            api.execute("browse", Client::Music, json!({ "browseId": "FEmusic_home" })),
        )
        .await
        .context("yt_home_timeout")??;
        for page in 0..6 {
            for shelf in parse::find_renderers(&answer, "musicCarouselShelfRenderer") {
                let title = shelf.run_text(&["header", "musicCarouselShelfBasicHeaderRenderer", "title"]).unwrap_or_default();
                if title == "Music videos for you" {
                    continue;
                }
                let items: Vec<Value> = shelf.items(&["contents"]).iter().filter_map(card).collect();
                if items.is_empty() {
                    continue;
                }
                if title == "Quick picks" {
                    quick = items.into_iter().filter_map(|item| item.get("track").cloned()).collect();
                } else if !sections.iter().any(|there| there["title"] == title.as_str()) {
                    sections.push(json!({"title":title,"items":items}));
                }
            }
            let Some(token) = parse::find_renderers(&answer, "nextContinuationData")
                .into_iter()
                .find_map(|next| next.str_at(&["continuation"]))
                .map(str::to_owned)
            else {
                break;
            };
            answer = match tokio::time::timeout(
                Duration::from_secs(30),
                api.execute("browse", Client::Music, json!({ "continuation": token })),
            )
            .await
            {
                Ok(Ok(next)) => next,
                _ => {
                    log::warn!("youtube: cannot load home page {}", page + 2);
                    break;
                }
            };
        }
        // The shelves the desktop opens the page with come first.
        for (to, name) in ["From your library", "Recaps"].iter().enumerate() {
            if let Some(at) = sections.iter().position(|section| section["title"] == *name) {
                let section = sections.remove(at);
                sections.insert(to.min(sections.len()), section);
            }
        }
        return Ok(json!({"quick_picks":quick,"sections":sections}));
    }
    if command == "yt_radio" {
        // The desktop's track station: YouTube Music's automix after the seed, with the
        // continuation that keeps it going past the first panel.
        use ytmusic::{Client, parse};
        let api = if data["session"].as_u64().is_some() {
            youtube(data)?
        } else {
            Arc::new(YtMusic::anonymous())
        };
        let id = data["id"].as_str().context("video missing")?;
        let from = data["continuation"].as_str().filter(|c| !c.is_empty());
        let mut body = json!({"videoId":id,"playlistId":format!("RDAMVM{id}"),
            "enablePersistentPlaylistPanel":true,"tunerSettingValue":"AUTOMIX_SETTING_NORMAL"});
        if let Some(from) = from {
            body["continuation"] = json!(from);
        }
        let key = if from.is_some() { "playlistPanelContinuation" } else { "playlistPanelRenderer" };
        let response = tokio::time::timeout(
            Duration::from_secs(30),
            api.execute("next", Client::Music, body),
        )
        .await??;
        let Some(panel) = parse::find_renderers(&response, key).into_iter().next() else {
            return Ok(json!({"tracks":[],"continuation":Value::Null}));
        };
        let tracks: Vec<Value> = panel["contents"]
            .as_array()
            .map(|items| items.iter().filter_map(parse::panel_track).filter_map(track).collect())
            .unwrap_or_default();
        let next = panel["continuations"].as_array().and_then(|items| {
            items.iter().find_map(|item| {
                item.pointer("/nextRadioContinuationData/continuation")
                    .and_then(Value::as_str)
                    .map(str::to_owned)
            })
        });
        let tracks: Vec<Value> = tracks.into_iter().filter(|t| t["id"] != id).collect();
        return Ok(json!({"tracks":tracks,"continuation":next}));
    }
    if command == "yt_playlists" {
        let api = youtube(data)?;
        let lists =
            tokio::time::timeout(Duration::from_secs(90), api.library_playlists()).await??;
        if !lists.is_empty() {
            return Ok(
                json!({"playlists":lists.into_iter().map(|list|{let artwork=ytmusic::best_thumbnail(&list.thumbnails).map(|t|t.url.clone()).unwrap_or_default();json!({"id":list.id,"title":list.title,"source":"youtube","owner":list.author.unwrap_or_default(),"artwork":artwork})}).collect::<Vec<_>>(),"shape":"grid"}),
            );
        }
        // The upstream reader only accepts grid cards; accounts whose library is set to the list
        // layout get musicResponsiveListItemRenderer rows instead. Read both layouts here.
        let (lists, shape) =
            tokio::time::timeout(Duration::from_secs(90), library_playlists_any_layout(&api))
                .await??;
        return Ok(json!({"playlists":lists,"shape":shape}));
    }
    if command == "yt_identities" {
        let accounts = youtube(data)?.identities().await?;
        return Ok(
            json!({"accounts":accounts.into_iter().map(|account|json!({"name":account.profile.name,"page_id":account.page_id.unwrap_or_default()})).collect::<Vec<_>>()}),
        );
    }
    if command == "yt_liked" || command == "yt_playlist" {
        let api = youtube(data)?;
        let tracks = if command == "yt_liked" {
            tokio::time::timeout(Duration::from_secs(90), api.liked_songs()).await??
        } else {
            let id = data["id"]
                .as_str()
                .context("playlist missing")?
                .trim_start_matches("VL");
            if id.starts_with("MPRE") {
                // An album of the home page: its songs carry no picture of their own, so they take the album's.
                let detail = tokio::time::timeout(Duration::from_secs(90), api.album(id)).await??;
                let cover = detail.album.thumbnails.clone();
                let name = detail.album.title.clone();
                detail
                    .tracks
                    .into_iter()
                    .map(|mut song| {
                        if song.thumbnails.is_empty() {
                            song.thumbnails = cover.clone();
                        }
                        if song.album.is_none() {
                            song.album = Some(ytmusic::AlbumRef { name: name.clone(), id: Some(id.to_owned()) });
                        }
                        song
                    })
                    .collect()
            } else {
                tokio::time::timeout(Duration::from_secs(90), api.playlist(id))
                    .await??
                    .tracks
            }
        };
        return Ok(json!({"tracks":tracks.into_iter().filter_map(track).collect::<Vec<_>>()}));
    }
    if command == "spotify_oauth_url" {
        return Ok(
            json!({"url":OAUTH_URL.lock().map_err(|_|anyhow::anyhow!("OAuth lock"))?.clone()}),
        );
    }
    if command == "spotify_oauth_cancel" {
        if let Some(path) = OAUTH_PATH
            .lock()
            .map_err(|_| anyhow::anyhow!("OAuth lock"))?
            .as_ref()
        {
            OAuth::cancel_login(path);
        }
        spotifyapis::auth::release(SPOTIFY_REDIRECT);
        return Ok(json!({}));
    }
    if command == "spotify_oauth_forget" {
        let path = PathBuf::from(
            data["directory"]
                .as_str()
                .context("private directory missing")?,
        )
        .join("spotify-oauth.json");
        OAuth::forget(&path);
        return Ok(json!({}));
    }
    if command == "spotify_oauth_restore" {
        let path = PathBuf::from(
            data["directory"]
                .as_str()
                .context("private directory missing")?,
        )
        .join("spotify-oauth.json");
        let Some(grant) = OAuth::restore(path, SPOTIFY_CLIENT)? else {
            return Ok(json!({"token":""}));
        };
        let session = SpotifySession::new(grant);
        let token = tokio::time::timeout(Duration::from_secs(30), session.access_token()).await??;
        return Ok(json!({"token":token,"client_id":SPOTIFY_CLIENT}));
    }
    if command == "spotify_oauth_login" {
        let path = PathBuf::from(
            data["directory"]
                .as_str()
                .context("private directory missing")?,
        )
        .join("spotify-oauth.json");
        *OAUTH_PATH
            .lock()
            .map_err(|_| anyhow::anyhow!("OAuth lock"))? = Some(path.clone());
        OAUTH_URL
            .lock()
            .map_err(|_| anyhow::anyhow!("OAuth lock"))?
            .clear();
        // Exactly the OAuth implementation used by the desktop provider: PKCE, state and loopback.
        let result = tokio::time::timeout(
            Duration::from_secs(15 * 60),
            OAuth::login(
                path,
                SPOTIFY_CLIENT,
                SPOTIFY_REDIRECT,
                "Sonora 登入成功，請返回 App。",
                |url| {
                    if let Ok(mut current) = OAUTH_URL.lock() {
                        *current = url.to_owned();
                    }
                },
            ),
        )
        .await;
        let grant = match result {
            Ok(Ok(grant)) => grant,
            Ok(Err(error))
                if matches!(
                    error.downcast_ref(),
                    Some(spotifyapis::auth::AuthError::Cancelled)
                ) =>
            {
                bail!("spotify_auth_cancelled")
            }
            _ => bail!("spotify_auth_failed"),
        };
        let session = SpotifySession::new(grant);
        let token = session.access_token().await?;
        return Ok(json!({"token":token,"client_id":SPOTIFY_CLIENT,"expires_in":300}));
    }
    if command == "spotify_oauth_callback" {
        // Forward only this exact loopback callback to the upstream listener, which validates state.
        use tokio::io::{AsyncReadExt, AsyncWriteExt};
        let uri = http::Uri::try_from(data["url"].as_str().context("callback missing")?)?;
        if uri.scheme_str() != Some("http")
            || uri.host() != Some("127.0.0.1")
            || uri.port_u16() != Some(8989)
            || uri.path() != "/login"
        {
            bail!("invalid callback")
        }
        let target = uri.path_and_query().context("callback missing")?.as_str();
        if target.len() > 7000 {
            bail!("callback too large")
        }
        let mut socket = tokio::net::TcpStream::connect("127.0.0.1:8989").await?;
        socket
            .write_all(
                format!(
                    "GET {target} HTTP/1.1\r\nHost: 127.0.0.1:8989\r\nConnection: close\r\n\r\n"
                )
                .as_bytes(),
            )
            .await?;
        let mut reply = Vec::new();
        tokio::time::timeout(
            Duration::from_secs(45),
            socket.take(8192).read_to_end(&mut reply),
        )
        .await??;
        return Ok(json!({}));
    }
    bail!("unknown upstream command")
}
