//! The desktop's romanized lyrics (crates/lyrics/src/romanize.rs): a line in Japanese, Chinese, Korean or another
//! script the listener picked gets its pronunciation in Latin letters, made on the phone, shown under the line.
//! `japanese.rs` is the desktop's own file, unchanged. A Chinese song in Simplified characters can be shown in
//! Traditional ones first, for a listener who reads those.
use std::collections::HashMap;

use deunicode::deunicode_char;
use pinyin::ToPinyin as _;
use serde_json::Value;

mod japanese;

use japanese::Readings;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum WritingSystem {
    Japanese,
    Chinese,
    Korean,
    Cyrillic,
    Greek,
    Arabic,
    Other,
}

impl WritingSystem {
    pub const ALL: [Self; 7] = [Self::Japanese, Self::Chinese, Self::Korean, Self::Cyrillic, Self::Greek, Self::Arabic, Self::Other];

    /// The name the app's settings give it.
    fn named(name: &str) -> Option<Self> {
        Some(match name {
            "japanese" => Self::Japanese,
            "chinese" => Self::Chinese,
            "korean" => Self::Korean,
            "cyrillic" => Self::Cyrillic,
            "greek" => Self::Greek,
            "arabic" => Self::Arabic,
            "other" => Self::Other,
            _ => return None,
        })
    }
}

/// Adds `romanized` to every line of `lines` (each a `{"text": …}` object) whose song is written in one of the
/// `scripts`. The script is told from the whole sheet, so kanji-only lines in a Japanese song read as Japanese,
/// and only a Chinese song is put in Traditional characters when `traditional` asks for it: Japanese kanji are
/// left as they are written. Answers whether any line changed.
pub fn sheet(lines: &mut [Value], scripts: &[WritingSystem], traditional: bool) -> bool {
    let mut texts: Vec<String> = lines.iter().map(|line| line["text"].as_str().unwrap_or_default().to_owned()).collect();
    let found = detect(texts.iter().map(String::as_str));
    let mut changed = false;
    if traditional && found == Some(WritingSystem::Chinese) {
        for (line, text) in lines.iter_mut().zip(texts.iter_mut()) {
            let shown = zhconv::zhconv(text, zhconv::Variant::ZhHant);
            if shown != *text {
                if let Some(object) = line.as_object_mut() {
                    object.insert("text".to_owned(), Value::String(shown.clone()));
                    *text = shown;
                    changed = true;
                }
            }
        }
    }
    let Some(system) = found.filter(|system| scripts.contains(system)) else {
        return changed;
    };
    let mut readings = Readings::default();
    let mut held: HashMap<&str, Option<String>> = HashMap::new();
    let mut gained = changed;
    for (line, text) in lines.iter_mut().zip(&texts) {
        let romanized = held.entry(text.as_str()).or_insert_with(|| convert(text, system, &mut readings)).clone();
        if let (Some(romanized), Some(object)) = (romanized, line.as_object_mut()) {
            object.insert("romanized".to_owned(), Value::String(romanized));
            gained = true;
        }
    }
    gained
}

/// The scripts named in `names`, as the app's settings list them.
pub fn scripts(names: &Value) -> Vec<WritingSystem> {
    names.as_array().into_iter().flatten().filter_map(Value::as_str).filter_map(WritingSystem::named).collect()
}

/// The writing system of a song: Japanese once any kana turns up, else the script most of its
/// non-Latin letters are in.
fn detect<'a>(texts: impl Iterator<Item = &'a str>) -> Option<WritingSystem> {
    let mut counts = [0usize; WritingSystem::ALL.len()];
    for letter in texts.flat_map(str::chars) {
        if japanese::kana(letter) {
            return Some(WritingSystem::Japanese);
        }
        if non_latin_letter(letter) {
            counts[system_index(system_of(letter))] += 1;
        }
    }
    counts
        .into_iter()
        .enumerate()
        .filter(|(_, count)| *count > 0)
        .max_by_key(|(_, count)| *count)
        .map(|(index, _)| WritingSystem::ALL[index])
}

/// Leaves lines without non-Latin letters untouched, regardless of the song's writing system.
fn convert(text: &str, system: WritingSystem, readings: &mut Readings) -> Option<String> {
    if !text.chars().any(non_latin_letter) {
        return None;
    }
    let romanized = match system {
        WritingSystem::Japanese => japanese::romanize(text, readings),
        WritingSystem::Chinese => chinese(text),
        _ => universal(text),
    };
    let romanized = tidy(&romanized);
    (!romanized.is_empty() && romanized != tidy(text)).then_some(romanized)
}

fn system_of(letter: char) -> WritingSystem {
    match letter as u32 {
        0x3400..=0x4dbf | 0x4e00..=0x9fff | 0xf900..=0xfaff | 0x20000..=0x323af => WritingSystem::Chinese,
        0x1100..=0x11ff | 0x3130..=0x318f | 0xa960..=0xa97f | 0xac00..=0xd7af | 0xd7b0..=0xd7ff => WritingSystem::Korean,
        0x0400..=0x052f | 0x1c80..=0x1c8f | 0x2de0..=0x2dff | 0xa640..=0xa69f => WritingSystem::Cyrillic,
        0x0370..=0x03ff | 0x1f00..=0x1fff => WritingSystem::Greek,
        0x0600..=0x06ff | 0x0750..=0x077f | 0x08a0..=0x08ff | 0xfb50..=0xfdff | 0xfe70..=0xfeff => WritingSystem::Arabic,
        _ => WritingSystem::Other,
    }
}

const fn system_index(system: WritingSystem) -> usize {
    match system {
        WritingSystem::Japanese => 0,
        WritingSystem::Chinese => 1,
        WritingSystem::Korean => 2,
        WritingSystem::Cyrillic => 3,
        WritingSystem::Greek => 4,
        WritingSystem::Arabic => 5,
        WritingSystem::Other => 6,
    }
}

fn universal(text: &str) -> String {
    let mut romanized = String::new();
    for letter in text.chars() {
        match non_latin_letter(letter) {
            true => romanized.push_str(deunicode_char(letter).unwrap_or("")),
            false => romanized.push(letter),
        }
    }
    romanized
}

/// Marks that open a group, so the word after them follows without a space. Straight quotes are
/// included since they open as often as they close.
const HUGS_NEXT: &str = "([{<\"'“‘";

/// Marks that open a group and so take a space before them after a word.
const OPENS: &str = "([{<“‘";

/// Writes Han characters as lowercase pinyin with tone marks, one spaced syllable each, and
/// full-width punctuation as its ASCII form so it hugs the syllable before it.
fn chinese(text: &str) -> String {
    let mut romanized = String::new();
    let mut after_break = false;
    for letter in text.chars() {
        if let Some(syllable) = letter.to_pinyin() {
            if romanized.chars().next_back().is_some_and(|last| !last.is_whitespace() && !HUGS_NEXT.contains(last)) {
                romanized.push(' ');
            }
            romanized.push_str(syllable.with_tone());
            after_break = true;
            continue;
        }
        let punctuation = is_full_width_punctuation(letter) && !letter.is_whitespace();
        let mut buffer = [0; 4];
        let written = match (punctuation, non_latin_letter(letter)) {
            (true, _) => deunicode_char(letter).unwrap_or("").trim(),
            (false, true) => deunicode_char(letter).unwrap_or(""),
            (false, false) => letter.encode_utf8(&mut buffer),
        };
        if after_break && written.chars().next().is_some_and(|first| first.is_alphanumeric() || OPENS.contains(first)) {
            romanized.push(' ');
        }
        after_break = (punctuation || letter == '”' || (after_break && letter == '’'))
            && written.chars().next_back().is_some_and(|last| !HUGS_NEXT.contains(last));
        romanized.push_str(written);
    }
    romanized
}

fn is_full_width_punctuation(letter: char) -> bool {
    matches!(letter as u32, 0x3000..=0x303f | 0xff01..=0xff0f | 0xff1a..=0xff20 | 0xff3b..=0xff40 | 0xff5b..=0xff65)
}

fn non_latin_letter(letter: char) -> bool {
    letter.is_alphabetic() && !latin(letter)
}

fn latin(letter: char) -> bool {
    matches!(letter as u32, 0x0041..=0x024f | 0x1d00..=0x1eff | 0x2c60..=0x2c7f | 0xa720..=0xa7ff | 0xab30..=0xab6f)
}

fn tidy(text: &str) -> String {
    text.lines().map(|line| line.split_whitespace().collect::<Vec<_>>().join(" ")).collect::<Vec<_>>().join("\n")
}

#[cfg(test)]
mod tests {
    use serde_json::json;

    use super::*;

    fn romanized(texts: &[&str], scripts: &[WritingSystem]) -> Vec<Option<String>> {
        let mut lines: Vec<Value> = texts.iter().map(|text| json!({"start":0,"text":text})).collect();
        sheet(&mut lines, scripts, false);
        lines.iter().map(|line| line["romanized"].as_str().map(str::to_owned)).collect()
    }

    #[test]
    fn japanese_reads_kanji_lines_as_japanese() {
        let lines = romanized(&["こんにちは世界", "世界"], &WritingSystem::ALL);
        assert_eq!(lines[0].as_deref(), Some("konnichiwa sekai"));
        assert_eq!(lines[1].as_deref(), Some("sekai"));
    }

    #[test]
    fn chinese_gets_pinyin_with_tones() {
        assert_eq!(romanized(&["你好"], &[WritingSystem::Chinese])[0].as_deref(), Some("nǐ hǎo"));
    }

    #[test]
    fn korean_and_cyrillic_are_spelled_out() {
        assert_eq!(romanized(&["Привет, мир!"], &[WritingSystem::Cyrillic])[0].as_deref(), Some("Privet, mir!"));
        assert!(romanized(&["안녕하세요"], &[WritingSystem::Korean])[0].is_some());
    }

    #[test]
    fn scripts_left_out_and_latin_lines_stay_as_they_are() {
        assert_eq!(romanized(&["你好"], &[WritingSystem::Japanese]), vec![None]);
        assert_eq!(romanized(&["Déjà vu", "君の名は"], &WritingSystem::ALL)[0], None);
    }

    #[test]
    fn simplified_chinese_is_shown_traditional_with_its_pinyin() {
        let mut lines = vec![json!({"start":0,"text":"我爱你 头发"}), json!({"start":1,"text":"你好吗"})];
        assert!(sheet(&mut lines, &[WritingSystem::Chinese], true));
        assert_eq!(lines[0]["text"], "我愛你 頭髮");
        assert_eq!(lines[1]["text"], "你好嗎");
        assert_eq!(lines[1]["romanized"], "nǐ hǎo ma");
    }

    #[test]
    fn traditional_text_and_japanese_kanji_stay_as_written() {
        let mut chinese = vec![json!({"start":0,"text":"我愛你"})];
        sheet(&mut chinese, &[], true);
        assert_eq!(chinese[0]["text"], "我愛你");
        let mut japanese = vec![json!({"start":0,"text":"桜の国"})];
        sheet(&mut japanese, &[], true);
        assert_eq!(japanese[0]["text"], "桜の国");
        let mut left = vec![json!({"start":0,"text":"我爱你"})];
        sheet(&mut left, &[WritingSystem::Chinese], false);
        assert_eq!(left[0]["text"], "我爱你");
    }

    #[test]
    fn settings_name_the_scripts() {
        assert_eq!(scripts(&json!(["japanese", "korean", "klingon"])), vec![WritingSystem::Japanese, WritingSystem::Korean]);
    }
}

