//! Lyrics for songs that are not Spotify's: the desktop's LRCLIB source, its NetEase and Kugou sources when LRCLIB
//! has no timed sheet (`sources.rs`), then YouTube Music's own lyrics page.
use anyhow::{Context, Result};
use serde_json::{Value, json};
use std::{
    sync::{
        OnceLock,
        atomic::{AtomicBool, Ordering},
    },
    time::Duration,
};
use ytmusic::{Client, YtMusic, nav::Nav as _, parse::find_renderers};

const ENDPOINT: &str = "https://lrclib.net/api/search";
pub(crate) const AGENT: &str = "sonora/0.53.0 (https://github.com/sonorahq/sonora)";
/// How far a sheet's length may sit from the song's before its timing is not trusted.
pub(crate) const DRIFT: f64 = 3.0;

pub(crate) fn http() -> &'static reqwest12::Client {
    static HTTP: OnceLock<reqwest12::Client> = OnceLock::new();
    HTTP.get_or_init(reqwest12::Client::new)
}

/// A name folded for comparison: its letters and digits, lowercased.
fn folded(text: &str) -> String {
    text.chars().filter(|letter| letter.is_alphanumeric()).flat_map(char::to_lowercase).collect()
}

/// A title without what a video adds to it: anything in brackets, and a trailing "ft. …".
fn cleaned(title: &str) -> String {
    let mut out = String::new();
    let mut depth = 0usize;
    for letter in title.chars() {
        match letter {
            '(' | '[' | '【' | '（' | '「' | '『' => depth += 1,
            ')' | ']' | '】' | '）' | '」' | '』' => depth = depth.saturating_sub(1),
            _ if depth == 0 => out.push(letter),
            _ => {}
        }
    }
    let lower = out.to_lowercase();
    for mark in [" ft.", " feat.", " ft ", " feat "] {
        if let Some(at) = lower.find(mark) {
            out.truncate(at);
            break;
        }
    }
    let out = out.trim().trim_matches(|c| c == '-' || c == '|').trim().to_owned();
    if out.is_empty() { title.trim().to_owned() } else { out }
}

/// The names to ask for: the song as it is named, and, for a video titled "Artist - Title", both halves.
pub(crate) fn asks(title: &str, artist: &str) -> Vec<(String, String)> {
    let title = cleaned(title);
    let artist = artist.split(|c| c == ',' || c == '、').next().unwrap_or(artist).trim().trim_end_matches(" - Topic").to_owned();
    let mut asks = Vec::new();
    for mark in [" - ", " – ", " — ", " / "] {
        if let Some((left, right)) = title.split_once(mark) {
            asks.push((right.trim().to_owned(), left.trim().to_owned()));
            asks.push((left.trim().to_owned(), right.trim().to_owned()));
            break;
        }
    }
    asks.push((title, artist));
    asks
}

pub(crate) fn same(left: &str, right: &str) -> bool {
    let (left, right) = (folded(left), folded(right));
    !left.is_empty() && !right.is_empty() && (left == right || (left.chars().count() >= 3 && right.contains(&left)) || (right.chars().count() >= 3 && left.contains(&right)))
}

/// The lines of an LRC sheet with their starts in milliseconds, in order.
pub(crate) fn timed(sheet: &str) -> Vec<(u64, String)> {
    let mut lines = Vec::new();
    for row in sheet.lines() {
        let mut rest = row.trim();
        let mut starts = Vec::new();
        while let Some(inner) = rest.strip_prefix('[') {
            let Some((stamp, after)) = inner.split_once(']') else { break };
            let Some((minutes, seconds)) = stamp.split_once(':') else { break };
            let (Ok(minutes), Ok(seconds)) = (minutes.trim().parse::<u64>(), seconds.trim().parse::<f64>()) else { break };
            starts.push(minutes * 60_000 + (seconds * 1000.0).round() as u64);
            rest = after.trim_start();
        }
        let text = rest.trim();
        if text.is_empty() || text == "♪" {
            continue;
        }
        for start in starts {
            lines.push((start, text.to_owned()));
        }
    }
    lines.sort_by_key(|line| line.0);
    lines
}

fn plain(text: &str) -> Vec<Value> {
    text.lines().map(str::trim).filter(|line| !line.is_empty()).map(|line| json!({"start":0,"end":0,"text":line})).collect()
}

pub(crate) struct Sheet {
    pub(crate) synced: bool,
    pub(crate) lines: Vec<Value>,
    pub(crate) source: &'static str,
}

impl Sheet {
    /// The sheet as the app reads it. One from lrc.red names it with a link back, as its terms ask of an app
    /// that shows its sheets.
    pub(crate) fn answer(self) -> Value {
        let mut answer = json!({"lines":self.lines,"synced":self.synced,"source":self.source});
        if self.source == crate::sources::APPLE {
            answer["credit"] = json!({"name":"lrc.red","url":"https://lrc.red"});
        }
        answer
    }
}

/// A title with its brackets opened, for a search by words.
fn flat(title: &str) -> String {
    title.chars().map(|c| if "()[]【】（）「」『』|".contains(c) { ' ' } else { c }).collect::<String>().split_whitespace().collect::<Vec<_>>().join(" ")
}

/// LRCLIB's sheet for the song: timed when its length agrees with the song's, as plain words otherwise. The
/// song is asked for as it is named, then without what a video adds to its title, then by its words alone, so a
/// remix or an acoustic take finds its own sheet before the original's.
async fn lrclib(title: &str, artist: &str, seconds: Option<f64>) -> Result<Option<Sheet>> {
    let names = asks(title, artist);
    let lead = names.last().map(|(_, artist)| artist.clone()).unwrap_or_default();
    // (the request, the names an entry must carry; none for a search by words)
    let mut requests: Vec<(Vec<(&str, String)>, Option<(String, String)>)> = Vec::new();
    requests.push((vec![("track_name", title.trim().to_owned()), ("artist_name", lead.clone())], Some((title.trim().to_owned(), lead.clone()))));
    for (title, artist) in &names {
        requests.push((vec![("track_name", title.clone()), ("artist_name", artist.clone())], Some((title.clone(), artist.clone()))));
    }
    requests.push((vec![("q", format!("{} {lead}", flat(title)))], None));
    requests.push((vec![("q", flat(title))], None));
    let mut spare: Option<Sheet> = None;
    let mut asked = std::collections::HashSet::new();
    for (request, named) in requests {
        if !asked.insert(format!("{request:?}")) {
            continue;
        }
        let response = http().get(ENDPOINT).query(&request).header("User-Agent", AGENT).timeout(Duration::from_secs(10)).send().await.context("cannot reach lrclib")?;
        if !response.status().is_success() {
            anyhow::bail!("lrclib answered with status {}", response.status());
        }
        let found: Vec<Value> = response.json().await.context("cannot read the lrclib response")?;
        let mut best: Option<(f64, &Value)> = None;
        for entry in &found {
            let (track, by) = (entry["trackName"].as_str().unwrap_or_default(), entry["artistName"].as_str().unwrap_or_default());
            let gap = match (seconds, entry["duration"].as_f64()) {
                (Some(song), Some(sheet)) => Some((song - sheet).abs()),
                _ => None,
            };
            let fits = match &named {
                Some((title, artist)) => same(track, title) && same(by, artist),
                // a search by words answers with anything near them: the entry must name the song, and be as
                // long as it or, with no length to go by, be by its artist
                None => names.iter().any(|(title, _)| same(track, title)) && match gap {
                    Some(gap) => gap <= DRIFT,
                    None => names.iter().any(|(_, artist)| same(by, artist) || same(track, artist)),
                },
            };
            if !fits {
                continue;
            }
            let has = entry["syncedLyrics"].as_str().is_some_and(|text| !text.trim().is_empty());
            // a timed sheet of the right length first, then the closest length
            let rank = gap.unwrap_or(DRIFT) + if has { 0.0 } else { 1000.0 };
            if best.is_none_or(|(other, _)| rank < other) {
                best = Some((rank, entry));
            }
        }
        let Some((rank, entry)) = best else { continue };
        if rank <= DRIFT {
            let lines = timed(entry["syncedLyrics"].as_str().unwrap_or_default());
            if !lines.is_empty() {
                let lines = lines.into_iter().map(|(start, text)| json!({"start":start,"end":0,"text":text})).collect();
                return Ok(Some(Sheet { synced: true, lines, source: "LRCLIB" }));
            }
        }
        if spare.is_none() {
            let words = entry["plainLyrics"].as_str().filter(|text| !text.trim().is_empty()).map(plain).or_else(|| {
                let lines = timed(entry["syncedLyrics"].as_str().unwrap_or_default());
                (!lines.is_empty()).then(|| lines.into_iter().map(|(_, text)| json!({"start":0,"end":0,"text":text})).collect())
            });
            if let Some(lines) = words.filter(|lines: &Vec<Value>| !lines.is_empty()) {
                spare = Some(Sheet { synced: false, lines, source: "LRCLIB" });
            }
        }
    }
    Ok(spare)
}

/// YouTube Music's lyrics page for a video, as the desktop reads it; signed out, so nothing joins the history.
async fn page(api: &YtMusic, id: &str) -> Result<Option<Sheet>> {
    let next = api
        .execute("next", Client::Music, json!({"videoId":id,"playlistId":format!("RDAMVM{id}"),"enablePersistentPlaylistPanel":true}))
        .await?;
    let browse = find_renderers(&next, "browseEndpoint").into_iter().find_map(|endpoint| {
        let kind = endpoint.str_at(&["browseEndpointContextSupportedConfigs", "browseEndpointContextMusicConfig", "pageType"]);
        let id = endpoint.str_at(&["browseId"])?;
        (kind == Some("MUSIC_PAGE_TYPE_TRACK_LYRICS") || id.starts_with("MPLYt")).then_some(id)
    });
    let Some(browse) = browse else { return Ok(None) };
    let response = api.execute("browse", Client::Music, json!({"browseId":browse})).await?;
    Ok(find_renderers(&response, "musicDescriptionShelfRenderer")
        .into_iter()
        .filter_map(|shelf| shelf.run_text(&["description"]))
        .find(|text| !text.trim().is_empty())
        .map(|text| plain(&text))
        .filter(|lines| !lines.is_empty())
        .map(|lines| Sheet { synced: false, lines, source: "YouTube Music" }))
}

/// YouTube's sheet for the song: the video's own, or that of the album recording a song search finds.
async fn youtube(id: Option<&str>, title: &str, artist: &str) -> Result<Option<Sheet>> {
    let api = YtMusic::anonymous();
    if let Some(id) = id {
        if let Some(sheet) = page(&api, id).await? {
            return Ok(Some(sheet));
        }
    }
    for (title, artist) in asks(title, artist).into_iter().take(2) {
        let found = api.search_songs_with(&format!("{title} {artist}"), false).await?;
        for track in found.into_iter().filter(|track| same(&track.title, &title)).take(2) {
            let Some(other) = track.video_id.as_deref().filter(|other| Some(*other) != id) else { continue };
            if let Some(sheet) = page(&api, other).await? {
                return Ok(Some(sheet));
            }
        }
    }
    Ok(None)
}

pub async fn read(data: &Value) -> Result<Value> {
    let title = data["title"].as_str().unwrap_or_default();
    let artist = data["artist"].as_str().unwrap_or_default();
    let seconds = data["duration"].as_f64().filter(|length| *length > 0.0).map(|length| length / 1000.0);
    let video = (data["source"].as_str() == Some("youtube")).then(|| data["id"].as_str()).flatten();
    // Only the services the listener left on are told of the song: `sources` names them, of `lrclib`, `lrcred`,
    // `kugou`, `netease` and `youtube`, and a request without it asks them all. A YouTube song is looked up on
    // YouTube whatever was chosen: YouTube serves the song, so it learns nothing new.
    let chosen = data["sources"].as_array();
    let allowed = |service: &str| chosen.is_none_or(|chosen| chosen.iter().any(|name| name.as_str() == Some(service)));
    // Whether a service that was asked did not answer: then finding nothing does not mean there is nothing, and
    // the app does not keep the empty answer.
    let troubled = AtomicBool::new(false);
    let troubled = &troubled;
    // Lyrics that light up word by word are looked for wherever they may be, as the desktop puts word-timed
    // sheets first: the three catalogues that time words are asked beside LRCLIB, which times lines.
    let karaoke = data["words"].as_bool().unwrap_or(false);
    let catalogues = |wait: Duration| async move {
        let (apple, kugou, netease) = tokio::join!(
            async {
                match allowed("lrcred") {
                    true => tokio::time::timeout(wait, crate::sources::lrcred(title, artist, seconds)).await,
                    false => Ok(Ok(None)),
                }
            },
            async {
                match allowed("kugou") {
                    true => tokio::time::timeout(wait, crate::sources::kugou(title, artist, seconds)).await,
                    false => Ok(Ok(None)),
                }
            },
            async {
                match allowed("netease") {
                    true => tokio::time::timeout(wait, crate::sources::netease(title, artist, seconds)).await,
                    false => Ok(Ok(None)),
                }
            }
        );
        let mut timed: Option<crate::sources::Found> = None;
        // in the desktop's order of trust: lrc.red, then Kugou, then NetEase
        for (name, found) in [("lrc.red", apple), ("kugou", kugou), ("netease", netease)] {
            match found {
                Ok(Ok(Some(found))) => {
                    // a sheet that times its words is taken before one that does not when words are to light up.
                    // Of two of one kind the source asked first keeps its place, as on the desktop: a sheet a
                    // little closer in length may be another cut of the song, timed for a different start
                    let better = timed.as_ref().is_none_or(|best| karaoke && found.worded() && !best.worded());
                    if better {
                        timed = Some(found);
                    }
                }
                Ok(Ok(None)) => {}
                Ok(Err(error)) => {
                    troubled.store(true, Ordering::Relaxed);
                    log::warn!("lyrics: {name} failed: {error:#}");
                }
                Err(_) => {
                    troubled.store(true, Ordering::Relaxed);
                    log::warn!("lyrics: {name} took too long");
                }
            }
        }
        timed
    };
    let library = async {
        if !allowed("lrclib") {
            return None;
        }
        match tokio::time::timeout(Duration::from_secs(30), lrclib(title, artist, seconds)).await {
            Ok(Ok(sheet)) => sheet,
            Ok(Err(error)) => {
                troubled.store(true, Ordering::Relaxed);
                log::warn!("lyrics: lrclib failed: {error:#}");
                None
            }
            Err(_) => {
                troubled.store(true, Ordering::Relaxed);
                None
            }
        }
    };
    // With words to light up the three are asked at once, and the catalogues are not waited on for long.
    let (library, early) = if karaoke { tokio::join!(library, async { Some(catalogues(Duration::from_secs(12)).await) }) } else { (library.await, None) };
    if early.as_ref().and_then(|found| found.as_ref()).is_some_and(|found| found.worded()) {
        let found = early.flatten().expect("a word-timed sheet");
        log::info!("lyrics: {title:?} by {artist:?} ({seconds:?}s): timed word by word by {}, {} lines", found.sheet.source, found.sheet.lines.len());
        return Ok(found.sheet.answer());
    }
    if let Some(sheet) = library.as_ref().filter(|sheet| sheet.synced) {
        log::info!("lyrics: {title:?} by {artist:?} ({seconds:?}s): timed, {} lines", sheet.lines.len());
        return Ok(json!({"lines":sheet.lines,"synced":true,"source":sheet.source}));
    }
    // No timed sheet there: the desktop's other sources are asked together, and the first of them in its order of
    // trust that has a sheet is shown.
    let timed = match early {
        Some(asked) => asked,
        None => catalogues(Duration::from_secs(25)).await,
    };
    if let Some(found) = timed {
        log::info!("lyrics: {title:?} by {artist:?} ({seconds:?}s): timed by {}, {} lines", found.sheet.source, found.sheet.lines.len());
        return Ok(found.sheet.answer());
    }
    let tube = match video.is_some() || allowed("youtube") {
        true => match tokio::time::timeout(Duration::from_secs(30), youtube(video, title, artist)).await {
            Ok(Ok(sheet)) => sheet,
            Ok(Err(error)) => {
                troubled.store(true, Ordering::Relaxed);
                log::warn!("lyrics: youtube failed: {error:#}");
                None
            }
            Err(_) => {
                troubled.store(true, Ordering::Relaxed);
                None
            }
        },
        false => None,
    };
    log::info!("lyrics: {title:?} by {artist:?} ({seconds:?}s): library {}, youtube {}", library.is_some(), tube.is_some());
    Ok(tube.or(library).map(Sheet::answer).unwrap_or_else(|| json!({"lines":[],"synced":false,"unsure":troubled.load(Ordering::Relaxed)})))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn asked(source: &str, sources: Value) -> (Value, Duration) {
        let runtime = tokio::runtime::Builder::new_current_thread().enable_time().build().expect("runtime");
        let asked = json!({"source":source,"id":"4uLU6hMCjMI75M1A2tKUQC","title":"Song","artist":"Artist","duration":200000,"words":true,"sources":sources});
        let began = std::time::Instant::now();
        (runtime.block_on(read(&asked)).expect("an answer"), began.elapsed())
    }

    /// With every service turned off a song that is not YouTube's is looked up nowhere: the answer comes without
    /// the network being reached, which a test may not wait for, and is sure of itself.
    #[test]
    fn a_song_is_looked_up_nowhere_with_every_service_off() {
        let (answer, took) = asked("spotify", json!([]));
        assert_eq!(answer, json!({"lines":[],"synced":false,"unsure":false}));
        assert!(took < Duration::from_millis(200), "it asked somebody");
        // a name it does not know turns nothing on
        let (answer, took) = asked("deezer", json!(["genius"]));
        assert_eq!(answer["unsure"], json!(false));
        assert!(took < Duration::from_millis(200), "it asked somebody");
    }
}
