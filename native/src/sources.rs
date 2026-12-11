//! The desktop's three other lyrics-only sources, NetEase, Kugou and lrc.red (crates/lyric-sources), asked when
//! LRCLIB has no timed sheet for a song, or before it when lyrics are to light up word by word. Each is read by its
//! word-timed sheet when it has one (Kugou's KRC, NetEase's YRC, lrc.red's TTML), as the desktop reads it, and by
//! its line-timed sheet otherwise.
use std::io::Read as _;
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

impl Found {
    /// Whether the sheet times its words, and not only its lines.
    pub fn worded(&self) -> bool {
        self.sheet.lines.iter().any(|line| line.get("words").is_some())
    }
}

/// One word of a line, with when it starts and ends being sung, in milliseconds from the song's start.
#[derive(Clone, Debug, PartialEq)]
pub(crate) struct Word {
    pub start: u64,
    pub end: u64,
    pub text: String,
}

/// One line of a timed sheet. `words` is empty when the sheet times its lines only; otherwise the words spell
/// the text exactly, spaces included, so each is found in the line by counting letters.
#[derive(Clone, Debug, PartialEq)]
pub(crate) struct Line {
    pub start: u64,
    pub end: u64,
    pub text: String,
    pub words: Vec<Word>,
}

/// The lines of an LRC sheet, which times lines only.
fn lined(lines: Vec<(u64, String)>) -> Vec<Line> {
    lines.into_iter().map(|(start, text)| Line { start, end: 0, text, words: Vec::new() }).collect()
}

/// What masks a KRC sheet, byte after byte, before it is deflated.
const CIPHER: [u8; 16] = [0x40, 0x47, 0x61, 0x77, 0x5e, 0x32, 0x74, 0x47, 0x51, 0x36, 0x31, 0x2d, 0xce, 0xd2, 0x6e, 0x69];

/// The text of a KRC sheet as Kugou hands it over: base64 of a four-byte mark and the masked, deflated text.
fn unmasked(content: &str) -> Result<String> {
    let packed = base64::engine::general_purpose::STANDARD.decode(content.trim()).context("cannot decode the kugou sheet")?;
    let body = packed.get(4..).context("the kugou sheet is missing its header")?;
    let plain: Vec<u8> = body.iter().enumerate().map(|(index, byte)| byte ^ CIPHER[index % CIPHER.len()]).collect();
    let mut text = String::new();
    // a sheet is a few kilobytes; one that inflates past this is not a sheet
    flate2::read::ZlibDecoder::new(plain.as_slice()).take(4 << 20).read_to_string(&mut text).context("cannot inflate the kugou sheet")?;
    Ok(text)
}

/// The two figures a word-timed sheet puts before a line or a word: a start and a length, in milliseconds.
fn pair(stamp: &str) -> Option<(u64, u64)> {
    let mut parts = stamp.split(',');
    Some((parts.next()?.trim().parse().ok()?, parts.next()?.trim().parse().ok()?))
}

/// Closes a line read word by word: its text without the space around it, and its words spelling that text, or
/// none of them when they would not.
fn closed(start: u64, span: u64, text: String, mut words: Vec<Word>) -> Option<Line> {
    if let Some(first) = words.first_mut() {
        first.text = first.text.trim_start().to_owned();
    }
    if let Some(last) = words.last_mut() {
        last.text = last.text.trim_end().to_owned();
    }
    let text = text.trim().to_owned();
    if text.is_empty() || text == "♪" {
        return None;
    }
    words.retain(|word| !word.text.is_empty());
    if words.iter().map(|word| word.text.as_str()).collect::<String>() != text {
        words.clear();
    }
    Some(Line { start, end: start + span, text, words })
}

/// A KRC sheet: `[start,length]<offset,length,0>word<offset,length,0>word`, each word timed from its line's start.
fn krc(sheet: &str) -> Vec<Line> {
    let mut lines: Vec<Line> = sheet
        .lines()
        .filter_map(|row| {
            let (header, mut rest) = row.trim().strip_prefix('[')?.split_once(']')?;
            let (start, span) = pair(header)?;
            let (mut words, mut text) = (Vec::new(), String::new());
            while let Some(open) = rest.find('<') {
                let tail = &rest[open + 1..];
                let Some(shut) = tail.find('>') else { break };
                // what stands before a word's stamp belongs to the word before it
                grow(&mut words, &mut text, &rest[..open]);
                let stamp = pair(&tail[..shut]);
                rest = &tail[shut + 1..];
                let spoken = rest.find('<').map_or(rest, |next| &rest[..next]);
                match stamp {
                    Some((at, length)) => words.push(Word { start: start + at, end: start + at + length, text: spoken.to_owned() }),
                    None => grow(&mut words, &mut String::new(), spoken),
                }
                text.push_str(spoken);
                rest = &rest[spoken.len()..];
            }
            grow(&mut words, &mut text, rest);
            closed(start, span, text, words)
        })
        .collect();
    lines.sort_by_key(|line| line.start);
    lines
}

/// A YRC sheet: `[start,length](start,length,0)word(start,length,0)word`, each word timed from the song's start.
/// Brackets that hold no stamp are part of the words.
fn yrc(sheet: &str) -> Vec<Line> {
    let mut lines: Vec<Line> = sheet
        .lines()
        .filter_map(|row| {
            let (header, mut rest) = row.trim().strip_prefix('[')?.split_once(']')?;
            let (start, span) = pair(header)?;
            let (mut words, mut text) = (Vec::new(), String::new());
            while let Some(open) = rest.find('(') {
                let tail = &rest[open + 1..];
                let Some(shut) = tail.find(')') else { break };
                match pair(&tail[..shut]) {
                    Some((at, length)) => {
                        grow(&mut words, &mut text, &rest[..open]);
                        rest = &tail[shut + 1..];
                        let spoken = rest.find('(').map_or(rest, |next| &rest[..next]);
                        words.push(Word { start: at, end: at + length, text: spoken.to_owned() });
                        text.push_str(spoken);
                        rest = &rest[spoken.len()..];
                    }
                    None => {
                        grow(&mut words, &mut text, &rest[..open + shut + 2]);
                        rest = &tail[shut + 1..];
                    }
                }
            }
            grow(&mut words, &mut text, rest);
            closed(start, span, text, words)
        })
        .collect();
    lines.sort_by_key(|line| line.start);
    lines
}

/// Adds text that carries no stamp of its own to the line, and to the word before it.
fn grow(words: &mut [Word], text: &mut String, tail: &str) {
    if tail.is_empty() {
        return;
    }
    text.push_str(tail);
    if let Some(last) = words.last_mut() {
        last.text.push_str(tail);
    }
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
fn sung(mut lines: Vec<Line>, title: &str, artist: &str) -> Vec<Line> {
    for removed in 0..HEADERS {
        let Some(first) = lines.first().map(|line| line.text.as_str()) else { break };
        let lower = first.trim().to_lowercase();
        let named = loosely(first, title) && (loosely(first, artist) || first.contains(" - "));
        // once the credits have begun, any short "role: name" line is one more of them
        let role = removed > 0 && first.split_once([':', '：']).is_some_and(|(role, name)| (1..=10).contains(&role.trim().chars().count()) && !name.trim().is_empty());
        if !LABELS.iter().any(|label| lower.starts_with(label)) && !named && !role {
            break;
        }
        lines.remove(0);
    }
    let quiet = lines.iter().all(|line| QUIET.iter().any(|mark| line.text.to_lowercase().contains(mark)));
    if quiet { Vec::new() } else { lines }
}

fn sheet(lines: Vec<Line>, source: &'static str) -> Sheet {
    let lines = lines
        .into_iter()
        .map(|line| {
            let mut shown = serde_json::json!({"start":line.start,"end":line.end,"text":line.text});
            if !line.words.is_empty() {
                shown["words"] = line.words.into_iter().map(|word| serde_json::json!({"start":word.start,"end":word.end,"text":word.text})).collect();
            }
            shown
        })
        .collect();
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
            // its word-timed sheet when it has one, as the desktop reads it, else the line-timed one
            let worded = sung(yrc(answer["yrc"]["lyric"].as_str().unwrap_or_default()), &title, &artist);
            let lines = if worded.is_empty() { sung(lined(timed(answer["lrc"]["lyric"].as_str().unwrap_or_default())), &title, &artist) } else { worded };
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

/// Kugou's sheet for the song: its closest recordings by length, the first with sung lines. A sheet is asked for
/// word-timed first, and in its plain LRC form when that cannot be read.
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
                let download = |format: &'static str| {
                    json(
                        http().get("https://lyrics.kugou.com/download").query(&[("ver", "1"), ("client", "pc"), ("id", id.as_str()), ("accesskey", key), ("fmt", format), ("charset", "utf8")]),
                        "the kugou lyric download",
                    )
                };
                let worded = match download("krc").await {
                    Ok(answer) => match answer["content"].as_str().filter(|content| !content.is_empty()).map(unmasked) {
                        Some(Ok(text)) => sung(krc(&text), &title, &artist),
                        Some(Err(error)) => {
                            log::warn!("lyrics: kugou's word-timed sheet: {error:#}");
                            Vec::new()
                        }
                        None => Vec::new(),
                    },
                    Err(error) => {
                        log::warn!("lyrics: kugou's word-timed sheet: {error:#}");
                        Vec::new()
                    }
                };
                let lines = if worded.is_empty() {
                    let answer = download("lrc").await?;
                    let Some(text) = answer["content"].as_str().and_then(plain) else { continue };
                    sung(lined(timed(&text)), &title, &artist)
                } else {
                    worded
                };
                if !lines.is_empty() {
                    return Ok(Some(Found { gap, sheet: sheet(lines, "Kugou") }));
                }
            }
        }
    }
    Ok(None)
}

/// The name lrc.red's sheets go by, as on the desktop: the Apple Music lyrics it serves.
pub(crate) const APPLE: &str = "Apple Music";
const LRC_RED: &str = "https://lrc.red/api/v1";
const META: &str = "http://www.w3.org/ns/ttml#metadata";
/// What a TTML sheet sets beside the sung line: voices behind it, and the line in another language or script.
const BESIDE: [&str; 3] = ["x-bg", "x-translation", "x-roman"];

/// A time of a TTML sheet, `1:02.345`, `1:01:02.345` or `62.345s`, in milliseconds.
fn stamp(node: roxmltree::Node, name: &str) -> Option<u64> {
    let stamp = node.attribute(name)?.trim().trim_end_matches('s');
    let mut seconds = 0f64;
    for part in stamp.split(':') {
        seconds = seconds * 60.0 + part.parse::<f64>().ok()?;
    }
    seconds.is_finite().then(|| (seconds.max(0.0) * 1000.0).round() as u64)
}

fn beside(node: roxmltree::Node) -> bool {
    node.attribute((META, "role")).is_some_and(|role| BESIDE.contains(&role))
}

/// The timed words under a node, in order. Text between two words belongs to the one before it, so the words
/// still spell the line, spaces included.
fn spans(parent: roxmltree::Node, words: &mut Vec<Word>) {
    for child in parent.children() {
        if child.is_text() {
            let text = child.text().unwrap_or_default();
            if let Some(word) = words.last_mut() {
                word.text.push_str(if text.trim().is_empty() && !text.is_empty() { " " } else { text });
            }
        } else if !child.is_element() || beside(child) {
        } else if child.has_attribute("begin") {
            let Some(start) = stamp(child, "begin") else { continue };
            let end = stamp(child, "end").unwrap_or(start).max(start);
            let text: String = child.children().filter(|node| node.is_text()).filter_map(|node| node.text()).collect();
            match (text.trim().is_empty(), words.last_mut()) {
                (false, _) => words.push(Word { start, end, text }),
                (true, Some(before)) => before.text.push(' '),
                (true, None) => {}
            }
        } else {
            spans(child, words);
        }
    }
}

/// A TTML sheet as lrc.red serves it: each `p` a line, timed by itself and, in a word-timed sheet, by the `span`
/// around each word. A sheet with no times gives no lines.
fn ttml(sheet: &str) -> Result<Vec<Line>> {
    let document = roxmltree::Document::parse(sheet).context("cannot read the apple lyrics sheet")?;
    let mut lines: Vec<Line> = document
        .descendants()
        .filter(|node| node.is_element() && node.tag_name().name() == "p")
        .filter_map(|line| {
            let mut words = Vec::new();
            spans(line, &mut words);
            let start = stamp(line, "begin").or_else(|| words.first().map(|word| word.start))?;
            let end = stamp(line, "end").or_else(|| words.last().map(|word| word.end)).unwrap_or(start).max(start);
            let text = if words.is_empty() {
                let said: String = line.descendants().filter(|node| node.is_text() && !node.ancestors().any(beside)).filter_map(|node| node.text()).collect();
                said.split_whitespace().collect::<Vec<_>>().join(" ")
            } else {
                words.iter().map(|word| word.text.as_str()).collect()
            };
            closed(start, end - start, text, words)
        })
        .collect();
    lines.sort_by_key(|line| line.start);
    Ok(lines)
}

/// lrc.red's sheet for the song, word-timed when it has one: the desktop's source of most lyrics that light up
/// word by word, and the one that knows a song by the Latin name a streaming service gives its artist. Its terms
/// ask a client to name itself, and an app to credit it where its sheets show.
pub async fn lrcred(title: &str, artist: &str, seconds: Option<f64>) -> Result<Option<Found>> {
    let mut wanted = asks(title, artist);
    // a title in two scripts, "ルナ - Runa", is in the catalogue under one of them, by the same artist
    if let Some((whole, artist)) = wanted.last().cloned() {
        for mark in [" - ", " – ", " — ", " / "] {
            if let Some((left, right)) = whole.split_once(mark) {
                wanted.push((left.trim().to_owned(), artist.clone()));
                wanted.push((right.trim().to_owned(), artist.clone()));
                break;
            }
        }
    }
    let mut asked = std::collections::HashSet::new();
    for (title, artist) in wanted {
        if title.is_empty() || artist.is_empty() || !asked.insert(format!("{title}\n{artist}")) {
            continue;
        }
        let mut query = vec![("track", title.clone()), ("artist", artist.clone())];
        if let Some(seconds) = seconds {
            query.push(("duration", (seconds.round() as u64).to_string()));
        }
        let response = http().get(LRC_RED).query(&query).header("User-Agent", AGENT).timeout(WAIT).send().await.context("cannot reach the apple lyrics catalogue")?;
        if response.status() == reqwest12::StatusCode::NOT_FOUND {
            continue;
        }
        if !response.status().is_success() {
            anyhow::bail!("the apple lyrics catalogue answered with status {}", response.status());
        }
        let answer: Value = response.json().await.context("cannot read the apple lyrics catalogue response")?;
        let mut songs: Vec<(bool, f64, String)> = answer["results"]
            .as_array()
            .into_iter()
            .flatten()
            .filter_map(|song| {
                let sheet = song["lyricsUrl"].as_str().filter(|sheet| sheet.starts_with("https://"))?;
                let timing = song["timing_type"].as_str().unwrap_or_default();
                let length = song["duration"].as_u64().filter(|length| *length > 0).map(|length| length as f64);
                let gap = gap(song["track_name"].as_str()?, song["artist_name"].as_str().unwrap_or_default(), length, &title, &artist, seconds)?;
                (timing != "none").then(|| (timing == "word" || timing == "syllable", gap, sheet.to_owned()))
            })
            .collect();
        songs.sort_by(|left, right| right.0.cmp(&left.0).then(left.1.total_cmp(&right.1)));
        for (_, gap, address) in songs.into_iter().take(2) {
            let response = http().get(&address).header("User-Agent", AGENT).timeout(WAIT).send().await.context("cannot reach the apple lyrics sheet")?;
            if !response.status().is_success() {
                log::warn!("lyrics: the apple lyrics sheet answered with status {}", response.status());
                continue;
            }
            match ttml(&response.text().await.context("cannot read the apple lyrics sheet")?) {
                Ok(lines) if !lines.is_empty() => return Ok(Some(Found { gap, sheet: sheet(lines, APPLE) })),
                Ok(_) => {}
                Err(error) => log::warn!("lyrics: {error:#}"),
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
        let lines = sung(lined(lines), "晴天", "周杰倫");
        assert_eq!(lines.len(), 2);
        assert_eq!((lines[0].start, lines[0].text.as_str()), (10_000, "故事的小黄花"));
    }

    #[test]
    fn a_first_line_with_a_colon_is_sung() {
        let lines = sung(lined(timed("[00:01.00]他说：你好\n[00:05.00]再见")), "Song", "Artist");
        assert_eq!(lines.len(), 2);
    }

    #[test]
    fn a_sheet_that_only_says_it_has_no_words_is_empty() {
        assert!(sung(lined(timed("[00:00.00]纯音乐，请欣赏")), "Song", "Artist").is_empty());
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
        assert!(krc("[00:01.50]First line").is_empty());
        assert_eq!(lines, vec![(1_500, "First line".to_owned())]);
        assert_eq!(unmarked("<em>晴天</em>"), "晴天");
        assert_eq!(escaped("Ed Sheeran 晴"), "Ed%20Sheeran%20%E6%99%B4");
    }

    #[test]
    fn a_krc_line_times_its_words_from_the_line() {
        let lines = krc("[ti:Song]\n[language:abc]\n[1000,3000]<0,500,0>故事<500,700,0>的<1200,1800,0>小黄花\n[5000,2000]<0,400,0>I've <400,600,0>been <1000,1000,0>here\n");
        assert_eq!(lines.len(), 2);
        assert_eq!(lines[0].text, "故事的小黄花");
        assert_eq!(lines[0].end, 4000);
        assert_eq!(lines[0].words[1], Word { start: 1500, end: 2200, text: "的".to_owned() });
        assert_eq!(lines[1].words.iter().map(|word| word.text.as_str()).collect::<String>(), lines[1].text);
        assert_eq!(lines[1].words[2], Word { start: 6000, end: 7000, text: "here".to_owned() });
    }

    #[test]
    fn a_yrc_line_times_its_words_from_the_song() {
        let lines = yrc("{\"t\":0,\"c\":[{\"tx\":\"作词: \"}]}\n[27000,1650](27000,600,0)I've (27600,400,0)been (28000,300,0)here (28300,350,0)before\n[1000,2000](1000,500,0)la （la） (1500,500,0)again\n");
        assert_eq!(lines.len(), 2);
        assert_eq!(lines[0].text, "la （la） again");
        assert_eq!(lines[0].words.len(), 2);
        assert_eq!(lines[1].words[1], Word { start: 27_600, end: 28_000, text: "been ".to_owned() });
        assert_eq!(lines[1].words[3].end, 28_650);
    }

    #[test]
    fn a_krc_sheet_is_unmasked_and_inflated() {
        use std::io::Write as _;
        let mut packer = flate2::write::ZlibEncoder::new(Vec::new(), flate2::Compression::default());
        packer.write_all("[0,1000]<0,1000,0>歌".as_bytes()).expect("deflate");
        let mut packed = b"krc1".to_vec();
        packed.extend(packer.finish().expect("deflate").iter().enumerate().map(|(index, byte)| byte ^ CIPHER[index % CIPHER.len()]));
        let text = unmasked(&base64::engine::general_purpose::STANDARD.encode(packed)).expect("unmasked");
        assert_eq!(krc(&text)[0].words[0].text, "歌");
    }

    #[test]
    fn a_ttml_sheet_times_its_words() {
        let sheet = r#"<tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata"><body><div>
            <p begin="0:10.000" end="0:13.500"><span begin="0:10.000" end="0:10.400">The</span> <span begin="0:10.400" end="0:11.000">club</span> <span begin="0:11.000" end="0:11.300">is</span><span ttm:role="x-bg"><span begin="0:12.000" end="0:12.500">(oh)</span></span><span ttm:role="x-translation">Le club</span></p>
            <p begin="1:02.250" end="1:05.000"><span begin="1:02.250" end="1:03.000">夢</span><span begin="1:03.000" end="1:04.000">なら</span></p>
            <p begin="5.5s" end="8s">Sung before either</p>
        </div></body></tt>"#;
        let lines = ttml(sheet).expect("sheet");
        assert_eq!(lines.iter().map(|line| line.text.as_str()).collect::<Vec<_>>(), ["Sung before either", "The club is", "夢なら"]);
        assert_eq!((lines[0].start, lines[0].end, lines[0].words.len()), (5500, 8000, 0));
        assert_eq!(lines[1].words.iter().map(|word| (word.start, word.end, word.text.as_str())).collect::<Vec<_>>(), [(10000, 10400, "The "), (10400, 11000, "club "), (11000, 11300, "is")]);
        assert_eq!((lines[2].start, lines[2].end), (62250, 65000));
        assert_eq!(lines[2].words.iter().map(|word| word.text.as_str()).collect::<String>(), lines[2].text);
    }

    #[test]
    fn a_ttml_sheet_without_times_has_no_lines() {
        let sheet = r#"<tt xmlns="http://www.w3.org/ns/ttml"><body><div><p>Only the words</p></div></body></tt>"#;
        assert!(ttml(sheet).expect("sheet").is_empty());
    }

    /// Asks the three catalogues themselves; run by hand with `cargo test live -- --ignored --nocapture`.
    #[test]
    #[ignore]
    fn live() {
        let runtime = tokio::runtime::Builder::new_current_thread().enable_all().build().expect("runtime");
        for (title, artist, seconds) in [("晴天", "周杰倫", 269.0), ("Lemon", "米津玄師", 256.0), ("Lemon", "Kenshi Yonezu", 256.0), ("Shape of You", "Ed Sheeran", 234.0), ("ルナ - Runa", "waka", 250.0)] {
            let netease = runtime.block_on(netease(title, artist, Some(seconds)));
            let kugou = runtime.block_on(kugou(title, artist, Some(seconds)));
            let apple = runtime.block_on(lrcred(title, artist, Some(seconds)));
            for (name, found) in [("netease", netease), ("kugou", kugou), ("lrc.red", apple)] {
                match found {
                    Ok(Some(found)) => eprintln!("LIVE {name} {title}: {} lines, worded {}, gap {:.1}s, first {}", found.sheet.lines.len(), found.worded(), found.gap, found.sheet.lines[0]),
                    Ok(None) => eprintln!("LIVE {name} {title}: nothing"),
                    Err(error) => eprintln!("LIVE {name} {title}: failed: {error:#}"),
                }
            }
        }
    }
}
