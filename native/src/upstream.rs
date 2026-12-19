//! Android bindings for the actual upstream YouTube library.
use anyhow::{Context, Result, bail};
use serde_json::{Value, json};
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

static YOUTUBE: OnceLock<Mutex<HashMap<u64, Arc<YtMusic>>>> = OnceLock::new();
static NEXT: AtomicU64 = AtomicU64::new(1);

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

/// What YouTube's auto-generated song descriptions put before the day a release came out, in English whatever
/// language the page is asked in.
const RELEASED_ON: &str = "Released on:";

/// One artist's releases from `since` on, newest first, each with the day it came out where its first song names
/// one in the release's own year, and otherwise its year alone.
async fn releases_since(api: &YtMusic, artist: &str, since: &str) -> Result<Vec<Value>> {
    use ytmusic::nav::Nav as _;
    use ytmusic::{AlbumKind, Client, parse};
    let first_year: i32 = since[..4].parse().context("since year")?;
    let mut found = Vec::new();
    for release in api.discography(artist).await? {
        let year = release.year.unwrap_or_default();
        if year == 0 {
            continue;
        }
        if year < first_year {
            break;
        }
        let mut day = String::new();
        if let Some(playlist) = &release.playlist_id {
            let watch = api.execute_with("next", Client::Web, json!({"playlistId": playlist}), false).await?;
            if let Some(named) = parse::find_renderer(&watch, "videoSecondaryInfoRenderer")
                .and_then(|info| info.str_at(&["attributedDescription", "content"]))
                .and_then(release_day)
                .filter(|named| named.starts_with(&year.to_string()))
            {
                day = named;
            }
        }
        if !day.is_empty() && day.as_str() < since {
            break;
        }
        let kind = match release.kind {
            AlbumKind::Album => "album",
            AlbumKind::Single => "single",
            AlbumKind::Ep => "ep",
            AlbumKind::Compilation => "compilation",
        };
        let artists = release.artists.iter().map(|a| a.name.as_str()).filter(|name| !name.is_empty()).collect::<Vec<_>>().join(", ");
        found.push(json!({"id":release.browse_id,"title":release.title,"artist":artists,"artistId":artist,"artwork":thumb(&release.thumbnails),
            "year":year,"day":day,"kind":kind,"source":"youtube","album":true}));
    }
    Ok(found)
}

/// The whole day, YYYY-MM-DD, an auto-generated song description says its release came out on.
fn release_day(description: &str) -> Option<String> {
    let named = description.lines().find_map(|line| line.trim().strip_prefix(RELEASED_ON))?.trim();
    let bytes = named.as_bytes();
    let whole = bytes.len() >= 10
        && bytes[..10].iter().enumerate().all(|(at, b)| if at == 4 || at == 7 { *b == b'-' } else { b.is_ascii_digit() });
    whole.then(|| named[..10].to_owned())
}

    fn thumb(thumbnails: &[ytmusic::Thumbnail]) -> String {
        thumbnails
            .iter()
            .find(|thumb| thumb.width >= 226)
            .or_else(|| thumbnails.last())
            .map(|thumb| thumb.url.clone())
            .unwrap_or_default()
    }
    /// One card of a shelf: a playlist, an album or a song.
fn card(node: &Value) -> Option<Value> {
    use ytmusic::nav::Nav as _;
    use ytmusic::parse;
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

/// The account when one is given, else a guest.
fn account_or_guest(data: &Value) -> Result<Arc<YtMusic>> {
    if data["session"].as_u64().is_some() {
        youtube(data)
    } else {
        Ok(Arc::new(YtMusic::anonymous()))
    }
}
/// Where a list goes on, in either of the two ways a page says so.
fn next_page(response: &Value) -> Option<String> {
    use ytmusic::parse;
    ["gridRenderer", "gridContinuation", "musicShelfRenderer", "musicShelfContinuation"]
        .into_iter()
        .flat_map(|key| parse::find_renderers(response, key))
        .find_map(parse::shelf_continuation)
        .or_else(|| {
            parse::find_renderers(response, "continuationItemRenderer").into_iter().find_map(|item| {
                item.pointer("/continuationEndpoint/continuationCommand/token").and_then(Value::as_str).map(str::to_owned)
            })
        })
}

/// What the commands added for the phone answer: the artists an account follows, an artist's page, the moods and
/// genres YouTube Music lists and the playlists under one, and what people wrote under a video. Nothing is written
/// anywhere: every one of them only reads.
async fn browse_more(command: &str, data: &Value) -> Result<Option<Value>> {
    use ytmusic::nav::Nav as _;
    use ytmusic::{Client, parse};
    if command == "yt_subscriptions" {
        const MAX_PAGES: usize = 40;
        let api = youtube(data)?;
        let mut response = tokio::time::timeout(
            Duration::from_secs(30),
            api.execute("browse", Client::Music, json!({"browseId":"FEmusic_library_corpus_artists"})),
        )
        .await
        .context("yt_subscriptions_timeout")??;
        let mut artists: Vec<Value> = Vec::new();
        let mut seen = std::collections::HashSet::new();
        let (mut rows, mut cards, mut pages) = (0usize, 0usize, 0usize);
        loop {
            pages += 1;
            for item in parse::find_renderers(&response, "musicResponsiveListItemRenderer") {
                rows += 1;
                let Some(id) = item.str_at(&["navigationEndpoint", "browseEndpoint", "browseId"]) else { continue };
                let columns = item.items(&["flexColumns"]);
                let text = |at: usize| columns.get(at).and_then(|column| column.run_text(&["musicResponsiveListItemFlexColumnRenderer", "text"])).unwrap_or_default();
                let name = text(0);
                if name.is_empty() || !seen.insert(id.to_owned()) {
                    continue;
                }
                artists.push(json!({"id":id,"name":name,"detail":text(1),"artwork":thumb(&parse::thumbnails(item))}));
            }
            for item in parse::find_renderers(&response, "musicTwoRowItemRenderer") {
                cards += 1;
                let Some(id) = item.str_at(&["navigationEndpoint", "browseEndpoint", "browseId"]) else { continue };
                let Some(name) = item.run_text(&["title"]) else { continue };
                if !seen.insert(id.to_owned()) {
                    continue;
                }
                artists.push(json!({"id":id,"name":name,"detail":item.run_text(&["subtitle"]).unwrap_or_default(),"artwork":thumb(&parse::thumbnails(item))}));
            }
            let Some(token) = next_page(&response).filter(|_| pages < MAX_PAGES) else { break };
            response = match tokio::time::timeout(Duration::from_secs(30), api.execute("browse", Client::Music, json!({"continuation": token}))).await {
                Ok(Ok(next)) => next,
                _ => break,
            };
        }
        return Ok(Some(json!({"artists":artists,"shape":format!("rows={rows},cards={cards},pages={pages}")})));
    }
    if command == "yt_artist" {
        let api = account_or_guest(data)?;
        let id = data["id"].as_str().context("artist missing")?;
        let artist = tokio::time::timeout(Duration::from_secs(45), api.artist(id)).await.context("yt_artist_timeout")??;
        let albums: Vec<Value> = artist
            .albums
            .iter()
            .chain(artist.singles.iter())
            .map(|album| json!({"id":album.browse_id,"title":album.title,"owner":album.year.map(|year| year.to_string()).unwrap_or_default(),"source":"youtube","artwork":thumb(&album.thumbnails),"album":true}))
            .collect();
        let cover = ytmusic::best_thumbnail(&artist.thumbnails).map(|t| t.url.clone()).unwrap_or_default();
        return Ok(Some(json!({"name":artist.name,"artwork":cover,"subscribers":artist.subscribers.unwrap_or_default(),
            "tracks":artist.top_tracks.into_iter().filter_map(track).collect::<Vec<_>>(),"albums":albums})));
    }
    if command == "yt_releases" {
        // The releases of followed artists that came out on `since` (YYYY-MM-DD) or later, as the desktop's
        // new releases list them. YouTube Music gives a release only its year, so each from that year on is dated by
        // its first song's description, read signed out so nothing reaches the account's history, newest first until
        // one is older. Two artists are read at a time: Google answers a burst by blocking the network.
        let api = account_or_guest(data)?;
        let since = data["since"].as_str().filter(|day| day.len() == 10).context("since missing")?.to_owned();
        let ids: Vec<String> = data["ids"].as_array().context("ids missing")?.iter().filter_map(|id| id.as_str().map(str::to_owned)).collect();
        let mut releases = Vec::new();
        let mut failed: Vec<&str> = Vec::new();
        let read = |id: &str| {
            let (api, since, id) = (api.clone(), since.clone(), id.to_owned());
            async move { tokio::time::timeout(Duration::from_secs(45), releases_since(&api, &id, &since)).await.unwrap_or_else(|_| Err(anyhow::anyhow!("yt_releases_timeout"))) }
        };
        for pair in ids.chunks(2) {
            let answers = match pair {
                [one, two] => {
                    let (first, second) = tokio::join!(read(one), read(two));
                    vec![first, second]
                }
                _ => vec![read(&pair[0]).await],
            };
            for (id, read) in pair.iter().zip(answers) {
                match read {
                    Ok(found) => releases.extend(found),
                    Err(error) => {
                        failed.push(id.as_str());
                        log::warn!("new releases of {id}: {error:#}");
                    }
                }
            }
        }
        // The artists that could not be read are named, so the phone keeps what it had of them.
        return Ok(Some(json!({"releases":releases,"failed":failed})));
    }
    if command == "yt_genres" {
        let api = account_or_guest(data)?;
        let answer = tokio::time::timeout(
            Duration::from_secs(30),
            api.execute("browse", Client::Music, json!({"browseId":"FEmusic_moods_and_genres"})),
        )
        .await
        .context("yt_genres_timeout")??;
        let mut sections: Vec<Value> = Vec::new();
        for grid in parse::find_renderers(&answer, "gridRenderer") {
            let title = grid.run_text(&["header", "gridHeaderRenderer", "title"]).unwrap_or_default();
            let items: Vec<Value> = parse::find_renderers(grid, "musicNavigationButtonRenderer")
                .into_iter()
                .filter_map(|button| {
                    Some(json!({"title":button.run_text(&["buttonText"])?,
                        "id":button.str_at(&["clickCommand", "browseEndpoint", "browseId"])?,
                        "params":button.str_at(&["clickCommand", "browseEndpoint", "params"])?,
                        "color":button.at(&["solid", "leftStripeColor"]).and_then(Value::as_u64).unwrap_or_default()}))
                })
                .collect();
            if !items.is_empty() {
                sections.push(json!({"title":title,"items":items}));
            }
        }
        return Ok(Some(json!({"sections":sections})));
    }
    if command == "yt_genre" {
        let api = account_or_guest(data)?;
        let id = data["id"].as_str().context("genre missing")?;
        let params = data["params"].as_str().context("genre missing")?;
        let answer = tokio::time::timeout(
            Duration::from_secs(30),
            api.execute("browse", Client::Music, json!({"browseId":id,"params":params})),
        )
        .await
        .context("yt_genre_timeout")??;
        let mut sections: Vec<Value> = Vec::new();
        for shelf in parse::find_renderers(&answer, "musicCarouselShelfRenderer") {
            let title = shelf.run_text(&["header", "musicCarouselShelfBasicHeaderRenderer", "title"]).unwrap_or_default();
            let items: Vec<Value> = shelf.items(&["contents"]).iter().filter_map(card).collect();
            if !items.is_empty() {
                sections.push(json!({"title":title,"items":items}));
            }
        }
        for grid in parse::find_renderers(&answer, "gridRenderer") {
            let title = grid.run_text(&["header", "gridHeaderRenderer", "title"]).unwrap_or_default();
            let items: Vec<Value> = grid.items(&["items"]).iter().filter_map(card).collect();
            if !items.is_empty() {
                sections.push(json!({"title":title,"items":items}));
            }
        }
        return Ok(Some(json!({"sections":sections})));
    }
    if command == "yt_comments" {
        // Read as a guest: what is written under a video is the same for everyone, and nothing of the account is sent.
        let api = Arc::new(YtMusic::anonymous());
        let token = match data["continuation"].as_str().filter(|token| !token.is_empty()) {
            Some(token) => token.to_owned(),
            None => {
                let id = data["id"].as_str().context("video missing")?;
                let page = tokio::time::timeout(Duration::from_secs(30), api.execute("next", Client::Web, json!({"videoId":id})))
                    .await
                    .context("yt_comments_timeout")??;
                let found = parse::find_renderers(&page, "itemSectionRenderer")
                    .into_iter()
                    .filter(|section| section.str_at(&["sectionIdentifier"]) == Some("comment-item-section"))
                    .filter_map(|section| {
                        parse::find_renderers(section, "continuationItemRenderer")
                            .into_iter()
                            .find_map(|item| item.str_at(&["continuationEndpoint", "continuationCommand", "token"]).map(str::to_owned))
                    })
                    .last();
                match found {
                    Some(token) => token,
                    // A video whose comments are turned off has no such section.
                    None => return Ok(Some(json!({"comments":[],"continuation":Value::Null,"closed":true}))),
                }
            }
        };
        let answer = tokio::time::timeout(Duration::from_secs(30), api.execute("next", Client::Web, json!({"continuation":token})))
            .await
            .context("yt_comments_timeout")??;
        let mut found = Vec::new();
        ytmusic::nav::find_all(&answer, "commentEntityPayload", &mut found);
        let comments: Vec<Value> = found
            .into_iter()
            .filter_map(|comment| {
                let text = comment.str_at(&["properties", "content", "content"])?;
                Some(json!({"author":comment.str_at(&["author", "displayName"]).unwrap_or_default(),"text":text,
                    "when":comment.str_at(&["properties", "publishedTime"]).unwrap_or_default(),
                    "likes":comment.str_at(&["toolbar", "likeCountNotliked"]).unwrap_or_default().trim(),
                    "replies":comment.str_at(&["toolbar", "replyCount"]).unwrap_or_default().trim()}))
            })
            .collect();
        // The page goes on where the list itself ends with a continuation; the ones inside a comment open its replies.
        let mut next = Value::Null;
        for endpoint in answer["onResponseReceivedEndpoints"].as_array().into_iter().flatten() {
            for key in ["reloadContinuationItemsCommand", "appendContinuationItemsAction"] {
                for item in endpoint[key]["continuationItems"].as_array().into_iter().flatten() {
                    if let Some(token) = item.pointer("/continuationItemRenderer/continuationEndpoint/continuationCommand/token").and_then(Value::as_str) {
                        next = json!(token);
                    }
                }
            }
        }
        return Ok(Some(json!({"comments":comments,"continuation":next})));
    }
    Ok(None)
}

/// The key the app sends for the cookie file, from its base64. What was sent is in no error.
fn cookie_key(text: &str) -> Result<[u8; ytmusic::client::SEAL_KEY]> {
    use base64::Engine as _;
    base64::engine::general_purpose::STANDARD
        .decode(text)
        .ok()
        .and_then(|bytes| bytes.try_into().ok())
        .context("yt_cookie_key")
}

pub async fn read(command: &str, data: &Value) -> Result<Value> {
    if let Some(answer) = browse_more(command, data).await? {
        return Ok(answer);
    }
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
        // The cookies Google rotates to are kept encrypted under a key the app guards with the phone's
        // Keystore, as it guards the sign-in itself. A file an earlier version left in clear is replaced.
        let api = match data["cookie_key"].as_str() {
            Some(key) => api.persist_cookies_sealed(path, cookie_key(key)?),
            None => api.persist_cookies(path),
        };
        let api = Arc::new(api);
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
    if command == "yt_rate" {
        // A like on YouTube Music, or its removal, as the desktop sends it.
        let api = youtube(data)?;
        tokio::time::timeout(
            Duration::from_secs(20),
            api.rate_track(
                data["id"].as_str().context("video missing")?,
                data["liked"].as_bool().unwrap_or(true),
            ),
        )
        .await??;
        return Ok(json!({}));
    }
    if command == "yt_playlist_edit" {
        // A change to one of the account's own playlists, as the desktop sends it.
        let api = youtube(data)?;
        let text = |key: &str| data[key].as_str().with_context(|| format!("{key} missing"));
        let wait = Duration::from_secs(30);
        return match text("what")? {
            "create" => {
                let id = tokio::time::timeout(wait, api.create_playlist(text("title")?)).await??;
                Ok(json!({ "id": id }))
            }
            "rename" => {
                tokio::time::timeout(wait, api.rename_playlist(text("id")?, text("title")?))
                    .await??;
                Ok(json!({}))
            }
            "delete" => {
                tokio::time::timeout(wait, api.delete_playlist(text("id")?)).await??;
                Ok(json!({}))
            }
            "add" => {
                tokio::time::timeout(wait, api.add_playlist_track(text("id")?, text("video")?))
                    .await??;
                Ok(json!({}))
            }
            "remove" => {
                // YouTube takes a song out by the place it holds in the playlist, which only the
                // playlist itself names: it is read as it stands now to find that place.
                let (id, video) = (text("id")?, text("video")?);
                let detail =
                    tokio::time::timeout(Duration::from_secs(90), api.playlist(id)).await??;
                let place = detail
                    .tracks
                    .iter()
                    .find(|song| song.video_id.as_deref() == Some(video))
                    .and_then(|song| song.set_video_id.clone())
                    .context("not_in_playlist")?;
                tokio::time::timeout(wait, api.remove_playlist_track(id, video, &place)).await??;
                Ok(json!({}))
            }
            _ => bail!("unknown playlist change"),
        };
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
        // A ceiling asks for the best stream at or below that many bits a second, to spend less data. The
        // library hands such a stream over already arriving; the phone downloads it itself, so only what
        // the stream is gets kept and the download is let go.
        ytmusic::player::PREFER_OPUS.store(
            data["opus"].as_bool().unwrap_or(false),
            std::sync::atomic::Ordering::Relaxed,
        );
        // Signed in, the phone first asks for the 256 kbps stream only a Premium account is offered. A track
        // that has none is answered so, not failed, and the phone then asks again as it always has.
        if data["premium"].as_bool().unwrap_or(false) {
            let found = tokio::time::timeout(Duration::from_secs(45), api.premium_audio(id))
                .await
                .context("yt_stream_timeout")?;
            let format = match found {
                Ok(format) => format,
                Err(error) if error.downcast_ref::<ytmusic::NoPremiumStream>().is_some() => {
                    return Ok(json!({"none": true}));
                }
                Err(error) => return Err(error),
            };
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
        let format = match data["ceiling"].as_u64().filter(|ceiling| *ceiling > 0) {
            Some(ceiling) => {
                tokio::time::timeout(
                    Duration::from_secs(45),
                    api.open_audio_within(id, Some(ceiling as u32)),
                )
                .await
                .context("yt_stream_timeout")??
                .0
            }
            None => tokio::time::timeout(Duration::from_secs(45), api.best_audio(id))
                .await
                .context("yt_stream_timeout")??,
        };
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
    if command == "yt_sabr" {
        // The last way to a YouTube song: a track whose player answer names no stream url, only the server adaptive
        // bitrate one, is fetched whole over SABR and written to `path`. The phone then plays the file.
        let api = if data["session"].as_u64().is_some() {
            youtube(data)?
        } else {
            Arc::new(YtMusic::anonymous())
        };
        let id = data["id"].as_str().context("video missing")?;
        let path = data["path"].as_str().context("path missing")?;
        ytmusic::player::PREFER_OPUS.store(
            data["opus"].as_bool().unwrap_or(false),
            std::sync::atomic::Ordering::Relaxed,
        );
        let ceiling = data["ceiling"].as_u64().filter(|ceiling| *ceiling > 0).map(|ceiling| ceiling as u32);
        let (format, audio) = tokio::time::timeout(Duration::from_secs(180), api.sabr_audio(id, ceiling))
            .await
            .context("yt_sabr_timeout")??;
        let part = format!("{path}.part");
        std::fs::write(&part, &audio).context("yt_sabr_write")?;
        std::fs::rename(&part, path).context("yt_sabr_write")?;
        return Ok(json!({
            "itag": format.itag,
            "mime": format.mime,
            "codec": format.codec,
            "bitrate": format.bitrate,
            "length": audio.len(),
            "loudness": format.loudness_db,
            "duration": format.duration.map(|d| d.as_millis() as u64),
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
    bail!("unknown upstream command")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reads_the_release_day_from_an_auto_generated_description() {
        let description = "Provided to YouTube by Universal Music Group\n\nPatient Zero · Taylor Swift\n\n℗ 2026 Taylor Swift\n\nReleased on: 2026-10-16\n\nAuto-generated by YouTube.";
        assert_eq!(release_day(description).as_deref(), Some("2026-10-16"));
        assert_eq!(release_day("Official music video\n\nOut now"), None);
        assert_eq!(release_day("Released on: 2026"), None);
    }

    /// Reads a real artist's releases of this year signed out. Run by hand: `cargo test --lib -- --ignored releases`.
    #[test]
    #[ignore]
    fn reads_new_releases_of_an_artist() {
        let runtime = tokio::runtime::Runtime::new().unwrap();
        let api = YtMusic::anonymous();
        let found = runtime.block_on(releases_since(&api, "UCPC0L1d253x-KuMNwa05TpA", "2026-01-01")).unwrap();
        for release in &found {
            eprintln!("{} {} {} {}", release["day"], release["year"], release["kind"], release["title"]);
        }
    }

    #[test]
    fn the_cookie_key_is_thirty_two_bytes_of_base64_and_nothing_else() {
        use base64::Engine as _;
        let encode = |bytes: &[u8]| base64::engine::general_purpose::STANDARD.encode(bytes);
        assert_eq!(cookie_key(&encode(&[9u8; 32])).unwrap(), [9u8; 32]);
        assert!(cookie_key(&encode(&[9u8; 31])).is_err());
        assert!(cookie_key(&encode(&[9u8; 33])).is_err());
        assert!(cookie_key("").is_err());
        // What was sent is in no error, so it reaches no log.
        let refused = format!("{:#}", cookie_key("not a key at all").unwrap_err());
        assert!(!refused.contains("not a key"));
    }
}
