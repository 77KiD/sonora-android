//! The desktop's two other lyrics-only sources, NetEase and Kugou (crates/lyric-sources), asked when LRCLIB has no
//! timed sheet for a song. Both are read by their line-timed LRC sheets: the phone shows lyrics a line at a time.
use std::time::Duration;

use anyhow::{Context, Result};
use base64::Engine as _;
use serde_json::Value;

use crate::lyrics::{AGENT, DRIFT, Sheet, asks, http, same, timed};

/// A timed sheet and how far its song's length sits from the one asked for, in seconds.
pub struct Found {
    pub gap: f64,
    pub sheet: Sheet,
}

/// The lines a sheet may open with that are not sung: who wrote, arranged or produced the song.
const LABELS: &[&str] = &[
    "artist:", "title:", "album:", "song:", "by:", "lyrics:", "written by", "composed by", "arranged by", "produced by",
    "lyrics by", "music by", "mixed by", "mastered by", "recorded by", "engineered by", "vocals by", "composer", "lyricist",
    "arranger", "producer", "作词", "作曲", "编曲", "作詞", "編曲", "制作", "製作", "監製", "监制", "混音", "母带", "母帶", "和声", "和聲", "合声", "合聲", "原唱", "演唱", "出品", "录音", "錄音", "吉他", "词:",
    "词：", "曲:", "曲：", "詞:", "詞：",
];
/// What a sheet says in place of words when the song has none.
const QUIET: &[&str] = &["instrumental", "纯音乐", "純音樂", "此歌曲为没有填词的纯音乐"];
/// How many opening lines may be credits.
const HEADERS: usize = 16;
const WAIT: Duration = Duration::from_secs(10);

/// A name in Traditional characters, so a song named in them finds itself in a catalogue that writes Simplified.
fn hant(text: &str) -> String {
    zhconv::zhconv(text, zhconv::Variant::ZhHant)
}

fn alike(left: &str, right: &str) -> bool {
    same(&hant(left), &hant(right))
}

/// Whether one of the artists a catalogue lists for a song is the one asked for.
fn by(listed: &str, artist: &str) -> bool {
    alike(listed, artist) || listed.split(['、', ',', '&', '/', ';']).any(|name| alike(name.trim(), artist))
}

fn loosely(haystack: &str, needle: &str) -> bool {
    let plain = |text: &str| hant(text).chars().filter(|letter| letter.is_alphanumeric()).flat_map(char::to_lowercase).collect::<String>();
    let needle = plain(needle);
    !needle.is_empty() && plain(haystack).contains(&needle)
}

/// The sung lines of a sheet: without the credits it opens with, and none at all when it only says the song has
/// no words.
fn sung(mut lines: Vec<(u64, String)>, title: &str, artist: &str) -> Vec<(u64, String)> {
    for removed in 0..HEADERS {
        let Some((_, first)) = lines.first() else { break };
        let lower = first.trim().to_lowercase();
        let named = loosely(first, title) && (loosely(first, artist) || first.contains(" - "));
        // once the credits have begun, any short "role: name" line is one more of them
        let role = removed > 0 && first.split_once([':', '：']).is_some_and(|(role, name)| (1..=10).contains(&role.trim().chars().count()) && !name.trim().is_empty());
        if !LABELS.iter().any(|label| lower.starts_with(label)) && !named && !role {
            break;
        }
        lines.remove(0);
    }
    let quiet = lines.iter().all(|(_, text)| QUIET.iter().any(|mark| text.to_lowercase().contains(mark)));
    if quiet { Vec::new() } else { lines }
}

fn sheet(lines: Vec<(u64, String)>, source: &'static str) -> Sheet {
    let lines = lines.into_iter().map(|(start, text)| serde_json::json!({"start":start,"end":0,"text":text})).collect();
    Sheet { synced: true, lines, source }
}

/// How far a catalogue's song is from the one asked for, or none when it is not that song: another name, another
/// artist, or a length too far off for its timing to fit.
fn gap(name: &str, listed: &str, length: Option<f64>, title: &str, artist: &str, seconds: Option<f64>) -> Option<f64> {
    if !alike(name, title) || !by(listed, artist) {
        return None;
    }
    match (seconds, length) {
        (Some(song), Some(sheet)) => Some((song - sheet).abs()).filter(|gap| *gap <= DRIFT),
        _ => Some(DRIFT),
    }
}

async fn json(request: reqwest12::RequestBuilder, what: &str) -> Result<Value> {
    let response = request.header("User-Agent", AGENT).timeout(WAIT).send().await.with_context(|| format!("cannot reach {what}"))?;
    if !response.status().is_success() {
        anyhow::bail!("{what} answered with status {}", response.status());
    }
    response.json().await.with_context(|| format!("cannot read the {what} response"))
}

/// NetEase's sheet for the song: its closest recordings by length, the first with sung lines.
pub async fn netease(title: &str, artist: &str, seconds: Option<f64>) -> Result<Option<Found>> {
    let mut asked = std::collections::HashSet::new();
    for (title, artist) in asks(title, artist) {
        if !asked.insert(format!("{title}\n{artist}")) {
            continue;
        }
        let wanted = format!("{title} {artist}");
        let answer = json(
            http().get("https://music.163.com/api/search/get").query(&[("s", wanted.as_str()), ("type", "1"), ("limit", "8")]).header("Referer", "https://music.163.com"),
            "netease",
        )
        .await?;
        let mut songs: Vec<(f64, u64)> = answer["result"]["songs"]
            .as_array()
            .into_iter()
            .flatten()
            .filter_map(|song| {
                let listed = song["artists"].as_array().into_iter().flatten().filter_map(|artist| artist["name"].as_str()).collect::<Vec<_>>().join("、");
                let length = song["duration"].as_f64().filter(|length| *length > 0.0).map(|length| length / 1000.0);
                Some((gap(song["name"].as_str()?, &listed, length, &title, &artist, seconds)?, song["id"].as_u64()?))
            })
            .collect();
        songs.sort_by(|left, right| left.0.total_cmp(&right.0));
        for (gap, id) in songs.into_iter().take(3) {
            let id = id.to_string();
            let answer = json(
                http()
                    .get("https://music.163.com/api/song/lyric/v1")
                    .query(&[("id", id.as_str()), ("cp", "false"), ("lv", "0"), ("tv", "0"), ("rv", "0"), ("kv", "0"), ("yv", "0"), ("ytv", "0"), ("yrv", "0")])
                    .header("Referer", "https://music.163.com"),
                "netease",
            )
            .await?;
            if answer["pureMusic"].as_bool() == Some(true) {
                continue;
            }
            let lines = sung(timed(answer["lrc"]["lyric"].as_str().unwrap_or_default()), &title, &artist);
            if !lines.is_empty() {
                return Ok(Some(Found { gap, sheet: sheet(lines, "NetEase") }));
            }
        }
    }
    Ok(None)
}

/// Text for a place in an address, every byte but letters and figures percent-escaped.
fn escaped(text: &str) -> String {
    text.bytes().map(|byte| if byte.is_ascii_alphanumeric() { char::from(byte).to_string() } else { format!("%{byte:02X}") }).collect()
}

/// A name as Kugou's search gives it, without the marks it puts around the words searched for.
fn unmarked(name: &str) -> String {
    name.replace("<em>", "").replace("</em>", "")
}

/// Kugou's sheet for the song, in its plain LRC form: its closest recordings by length, the first with sung lines.
pub async fn kugou(title: &str, artist: &str, seconds: Option<f64>) -> Result<Option<Found>> {
    let mut asked = std::collections::HashSet::new();
    for (title, artist) in asks(title, artist) {
        if !asked.insert(format!("{title}\n{artist}")) {
            continue;
        }
        // the words go in the address percent-escaped: Kugou reads a plus sign as one, not as a space
        let wanted = escaped(&format!("{artist} {title}"));
        let answer = json(http().get(format!("https://mobiles.kugou.com/api/v3/search/song?format=json&keyword={wanted}&page=1&pagesize=20&showtype=1")), "kugou").await?;
        let mut songs: Vec<(f64, String, u64)> = answer["data"]["info"]
            .as_array()
            .into_iter()
            .flatten()
            .filter_map(|song| {
                let length = song["duration"].as_u64().filter(|length| *length > 0);
                let gap = gap(&unmarked(song["songname"].as_str()?), &unmarked(song["singername"].as_str().unwrap_or_default()), length.map(|length| length as f64), &title, &artist, seconds)?;
                Some((gap, song["hash"].as_str()?.to_owned(), length.unwrap_or(0)))
            })
            .collect();
        songs.sort_by(|left, right| left.0.total_cmp(&right.0));
        for (gap, hash, length) in songs.into_iter().take(3) {
            let length = (length * 1000).to_string();
            let listed = json(
                http().get("https://lyrics.kugou.com/search").query(&[("ver", "1"), ("man", "yes"), ("client", "mobi"), ("hash", hash.as_str()), ("duration", length.as_str())]),
                "the kugou lyric index",
            )
            .await?;
            for candidate in listed["candidates"].as_array().into_iter().flatten().take(2) {
                // the id comes as a string or a number, depending on the sheet
                let id = candidate["id"].as_str().map(str::to_owned).or_else(|| candidate["id"].as_u64().map(|id| id.to_string()));
                let (Some(id), Some(key)) = (id, candidate["accesskey"].as_str()) else { continue };
                let answer = json(
                    http().get("https://lyrics.kugou.com/download").query(&[("ver", "1"), ("client", "pc"), ("id", id.as_str()), ("accesskey", key), ("fmt", "lrc"), ("charset", "utf8")]),
                    "the kugou lyric download",
                )
                .await?;
                let Some(text) = answer["content"].as_str().and_then(plain) else { continue };
                let lines = sung(timed(&text), &title, &artist);
                if !lines.is_empty() {
                    return Ok(Some(Found { gap, sheet: sheet(lines, "Kugou") }));
                }
            }
        }
    }
    Ok(None)
}

/// The text of a sheet Kugou hands over in base64.
fn plain(content: &str) -> Option<String> {
    let bytes = base64::engine::general_purpose::STANDARD.decode(content.trim()).ok()?;
    Some(String::from_utf8_lossy(&bytes).trim_start_matches('\u{feff}').to_owned())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn credits_at_the_top_are_not_sung() {
        let lines = timed("[00:00.00] 作词 : 某人\n[00:01.00] 作曲 : 某人\n[00:02.00]晴天 - 周杰伦\n[00:03.00]贝斯：某人\n[00:10.00]故事的小黄花\n[00:14.00]从出生那年就飘着");
        let lines = sung(lines, "晴天", "周杰倫");
        assert_eq!(lines.len(), 2);
        assert_eq!(lines[0], (10_000, "故事的小黄花".to_owned()));
    }

    #[test]
    fn a_first_line_with_a_colon_is_sung() {
        let lines = sung(timed("[00:01.00]他说：你好\n[00:05.00]再见"), "Song", "Artist");
        assert_eq!(lines.len(), 2);
    }

    #[test]
    fn a_sheet_that_only_says_it_has_no_words_is_empty() {
        assert!(sung(timed("[00:00.00]纯音乐，请欣赏"), "Song", "Artist").is_empty());
    }

    #[test]
    fn names_match_across_simplified_and_traditional() {
        assert_eq!(gap("晴天", "周杰伦", Some(269.0), "晴天", "周杰倫", Some(270.0)), Some(1.0));
        assert_eq!(gap("晴天", "周杰伦、某人", Some(269.0), "晴天", "周杰倫", None), Some(DRIFT));
        assert_eq!(gap("晴天", "周杰伦", Some(200.0), "晴天", "周杰倫", Some(270.0)), None);
        assert_eq!(gap("晴天", "别人", Some(269.0), "晴天", "周杰倫", Some(270.0)), None);
        assert_eq!(gap("雨天", "周杰伦", Some(269.0), "晴天", "周杰倫", Some(270.0)), None);
    }

    #[test]
    fn a_kugou_sheet_is_read_from_base64() {
        let packed = base64::engine::general_purpose::STANDARD.encode("\u{feff}[ti:Song]\n[00:01.50]First line\n");
        let lines = timed(&plain(&packed).expect("base64"));
        assert_eq!(lines, vec![(1_500, "First line".to_owned())]);
        assert_eq!(unmarked("<em>晴天</em>"), "晴天");
        assert_eq!(escaped("Ed Sheeran 晴"), "Ed%20Sheeran%20%E6%99%B4");
    }

    /// Asks the two catalogues themselves; run by hand with `cargo test live -- --ignored --nocapture`.
    #[test]
    #[ignore]
    fn live() {
        let runtime = tokio::runtime::Builder::new_current_thread().enable_all().build().expect("runtime");
        for (title, artist, seconds) in [("晴天", "周杰倫", 269.0), ("Lemon", "米津玄師", 256.0), ("Shape of You", "Ed Sheeran", 234.0)] {
            let netease = runtime.block_on(netease(title, artist, Some(seconds)));
            let kugou = runtime.block_on(kugou(title, artist, Some(seconds)));
            for (name, found) in [("netease", netease), ("kugou", kugou)] {
                match found {
                    Ok(Some(found)) => eprintln!("LIVE {name} {title}: {} lines, gap {:.1}s, first {:?}", found.sheet.lines.len(), found.gap, found.sheet.lines[0]["text"]),
                    Ok(None) => eprintln!("LIVE {name} {title}: nothing"),
                    Err(error) => eprintln!("LIVE {name} {title}: failed: {error:#}"),
                }
            }
        }
    }
}
