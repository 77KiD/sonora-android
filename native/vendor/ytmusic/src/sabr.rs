//! YouTube's server adaptive bitrate protocol (SABR), for a track whose player response names
//! no stream url and only a `serverAbrStreamingUrl`.
//!
//! The stream host is asked with a POST whose body is a protobuf `VideoPlaybackAbrRequest`: what
//! the player has buffered, where it is playing, and which format it wants. It answers with a
//! UMP container: a run of parts, each a type, a length and a payload, among them the headers
//! and bytes of the next few media segments. The player moves its clock to the end of what it
//! holds and asks again, until the format's last segment is in. Only the audio track is asked
//! for, and the init segment and the segments, laid down at the byte each header names, are the
//! same file a plain stream url would have served.
//!
//! The protocol follows yt-dlp's SABR downloader (yt-dlp/yt-dlp#13515), which is public domain.
//! Protobuf and UMP are written out by hand here, so the crate takes on no new dependency.

use std::collections::{HashMap, HashSet};
use std::time::Duration;

use anyhow::{Context as _, Result, bail};
use base64::Engine as _;
use serde_json::Value;

use crate::client::YtMusic;
use crate::context::Client;
use crate::models::AudioFormat;

/// The clients asked for a SABR stream, in order. The TV app and the embedded player are served
/// without a proof-of-origin token; the signed-in client comes last with whatever token there is.
const CLIENTS: [Client; 3] = [Client::TvSamsung, Client::Embedded, Client::Music];
/// `enabled_track_types_bitfield` for audio alone.
const AUDIO_ONLY: u64 = 1;
/// The largest integer JavaScript holds exactly, which yt-dlp marks a discarded track buffered to.
const JS_MAX_SAFE_INTEGER: u64 = 9_007_199_254_740_991;
/// How many requests in a row may bring no new segment before the stream gives up.
const MAX_EMPTY: u32 = 3;
/// How many times in a row a request may fail at the transport or with a 5xx.
const MAX_RETRIES: u32 = 4;
/// The most requests one track may take, so a server that never says it is done cannot loop.
const MAX_REQUESTS: u32 = 2000;
/// The longest the host may tell the player to wait between two requests.
const LONGEST_BACKOFF: Duration = Duration::from_secs(30);
/// A track over this size is refused, as the phone holds it in memory.
const LARGEST: u64 = 256 * 1024 * 1024;

/// The UMP part types this player reads.
mod part {
    pub const MEDIA_HEADER: u64 = 20;
    pub const MEDIA: u64 = 21;
    pub const MEDIA_END: u64 = 22;
    pub const NEXT_REQUEST_POLICY: u64 = 35;
    pub const FORMAT_INITIALIZATION_METADATA: u64 = 42;
    pub const SABR_REDIRECT: u64 = 43;
    pub const SABR_ERROR: u64 = 44;
    pub const RELOAD_PLAYER_RESPONSE: u64 = 46;
    pub const SABR_CONTEXT_UPDATE: u64 = 57;
    pub const STREAM_PROTECTION_STATUS: u64 = 58;
    pub const SABR_CONTEXT_SENDING_POLICY: u64 = 59;
    pub const CUEPOINT_LIST: u64 = 69;
}

// ---------------------------------------------------------------------------------------------
// Protobuf
// ---------------------------------------------------------------------------------------------

/// A protobuf message being written, field by field.
#[derive(Default)]
pub(crate) struct Writer(Vec<u8>);

impl Writer {
    fn varint(&mut self, mut value: u64) {
        loop {
            let byte = (value & 0x7f) as u8;
            value >>= 7;
            if value == 0 {
                self.0.push(byte);
                return;
            }
            self.0.push(byte | 0x80);
        }
    }

    fn tag(&mut self, field: u32, wire: u8) {
        self.varint(((field as u64) << 3) | wire as u64);
    }

    pub(crate) fn uint(&mut self, field: u32, value: u64) -> &mut Self {
        self.tag(field, 0);
        self.varint(value);
        self
    }

    pub(crate) fn bool(&mut self, field: u32, value: bool) -> &mut Self {
        self.uint(field, value as u64)
    }

    pub(crate) fn bytes(&mut self, field: u32, value: &[u8]) -> &mut Self {
        self.tag(field, 2);
        self.varint(value.len() as u64);
        self.0.extend_from_slice(value);
        self
    }

    pub(crate) fn string(&mut self, field: u32, value: &str) -> &mut Self {
        self.bytes(field, value.as_bytes())
    }

    pub(crate) fn message(&mut self, field: u32, value: &Writer) -> &mut Self {
        self.bytes(field, &value.0)
    }

    pub(crate) fn into_bytes(self) -> Vec<u8> {
        self.0
    }
}

/// One field of a protobuf message as read.
#[derive(Clone, Copy, Debug, PartialEq)]
pub(crate) enum Field<'a> {
    Varint(u64),
    Fixed64(u64),
    Bytes(&'a [u8]),
    Fixed32(u32),
}

impl<'a> Field<'a> {
    fn uint(self) -> Option<u64> {
        match self {
            Field::Varint(value) | Field::Fixed64(value) => Some(value),
            Field::Fixed32(value) => Some(value as u64),
            Field::Bytes(_) => None,
        }
    }

    fn bytes(self) -> Option<&'a [u8]> {
        match self {
            Field::Bytes(value) => Some(value),
            _ => None,
        }
    }

    fn string(self) -> Option<String> {
        self.bytes()
            .map(|bytes| String::from_utf8_lossy(bytes).into_owned())
    }
}

fn read_varint(data: &[u8], at: &mut usize) -> Option<u64> {
    let mut value = 0u64;
    for shift in (0..64).step_by(7) {
        let byte = *data.get(*at)?;
        *at += 1;
        value |= ((byte & 0x7f) as u64) << shift;
        if byte & 0x80 == 0 {
            return Some(value);
        }
    }
    None
}

/// The fields of a protobuf message in the order written. A message cut short ends the list
/// where it breaks.
pub(crate) fn fields(data: &[u8]) -> Vec<(u32, Field<'_>)> {
    let mut found = Vec::new();
    let mut at = 0;
    while at < data.len() {
        let Some(key) = read_varint(data, &mut at) else {
            break;
        };
        let number = (key >> 3) as u32;
        let field = match key & 7 {
            0 => match read_varint(data, &mut at) {
                Some(value) => Field::Varint(value),
                None => break,
            },
            1 => match data.get(at..at + 8) {
                Some(bytes) => {
                    at += 8;
                    Field::Fixed64(u64::from_le_bytes(bytes.try_into().unwrap()))
                }
                None => break,
            },
            2 => {
                let Some(length) = read_varint(data, &mut at) else {
                    break;
                };
                let Some(bytes) = usize::try_from(length)
                    .ok()
                    .and_then(|length| data.get(at..at.checked_add(length)?))
                else {
                    break;
                };
                at += bytes.len();
                Field::Bytes(bytes)
            }
            5 => match data.get(at..at + 4) {
                Some(bytes) => {
                    at += 4;
                    Field::Fixed32(u32::from_le_bytes(bytes.try_into().unwrap()))
                }
                None => break,
            },
            _ => break,
        };
        found.push((number, field));
    }
    found
}

/// The last value of field `number`, as protobuf reads a repeated scalar.
fn get<'a>(message: &[(u32, Field<'a>)], number: u32) -> Option<Field<'a>> {
    message
        .iter()
        .rev()
        .find(|(field, _)| *field == number)
        .map(|(_, value)| *value)
}

fn get_uint(message: &[(u32, Field<'_>)], number: u32) -> Option<u64> {
    get(message, number).and_then(Field::uint)
}

// ---------------------------------------------------------------------------------------------
// UMP
// ---------------------------------------------------------------------------------------------

/// A UMP varint: its length is told by the high bits of its first byte, and a five byte one
/// carries a little-endian u32 after the first byte.
fn ump_varint(data: &[u8], at: &mut usize) -> Option<u64> {
    let first = *data.get(*at)?;
    let size = match first {
        0..=127 => 1,
        128..=191 => 2,
        192..=223 => 3,
        224..=239 => 4,
        _ => 5,
    };
    let bytes = data.get(*at..*at + size)?;
    *at += size;
    if size == 5 {
        return Some(u32::from_le_bytes(bytes[1..5].try_into().unwrap()) as u64);
    }
    let shift = 8 - size as u32;
    let mut value = (first as u64) & ((1u64 << shift) - 1);
    for (index, byte) in bytes[1..].iter().enumerate() {
        value |= (*byte as u64) << (shift + 8 * index as u32);
    }
    Some(value)
}

/// The parts of a UMP body as `(type, payload)`. A part cut short ends the list.
pub(crate) fn ump_parts(data: &[u8]) -> Vec<(u64, &[u8])> {
    let mut parts = Vec::new();
    let mut at = 0;
    while at < data.len() {
        let Some(kind) = ump_varint(data, &mut at) else {
            break;
        };
        let Some(size) = ump_varint(data, &mut at) else {
            break;
        };
        let Some(payload) = data.get(at..at + size as usize) else {
            log::debug!("sabr: part {kind} cut short at {at} of {}", data.len());
            break;
        };
        at += payload.len();
        parts.push((kind, payload));
    }
    parts
}

// ---------------------------------------------------------------------------------------------
// The stream
// ---------------------------------------------------------------------------------------------

/// Which file of a video a format is: its itag, the time it was last changed and its extra tags.
#[derive(Clone, Debug, PartialEq, Eq, Hash)]
pub(crate) struct FormatId {
    itag: u32,
    last_modified: u64,
    xtags: Option<String>,
}

impl FormatId {
    fn write(&self) -> Writer {
        let mut writer = Writer::default();
        writer.uint(1, self.itag as u64);
        if self.last_modified != 0 {
            writer.uint(2, self.last_modified);
        }
        if let Some(xtags) = &self.xtags {
            writer.string(3, xtags);
        }
        writer
    }

    fn read(data: &[u8]) -> Self {
        let message = fields(data);
        Self {
            itag: get_uint(&message, 1).unwrap_or(0) as u32,
            last_modified: get_uint(&message, 2).unwrap_or(0),
            xtags: get(&message, 3).and_then(Field::string),
        }
    }
}

/// What a SABR stream is opened with, out of a player response.
pub(crate) struct Opening {
    pub(crate) url: String,
    pub(crate) ustreamer: Vec<u8>,
    pub(crate) client_info: Vec<u8>,
    pub(crate) po_token: Option<Vec<u8>>,
    pub(crate) format: FormatId,
    pub(crate) user_agent: &'static str,
}

/// A segment being received: its place in the file and the bytes so far.
struct Pending {
    format: FormatId,
    init: bool,
    sequence: Option<u64>,
    offset: Option<u64>,
    start_ms: Option<u64>,
    duration_ms: Option<u64>,
    data: Vec<u8>,
}

/// Everything the player knows between two requests.
pub(crate) struct Session {
    format: FormatId,
    player_time_ms: u64,
    /// The file as laid down so far.
    file: Vec<u8>,
    init_received: bool,
    /// The sequence number of the last segment in hand, with 0 before the first.
    last_sequence: u64,
    /// The time the first and last segment in hand start and end at.
    consumed_start_ms: u64,
    consumed_end_ms: u64,
    total_segments: Option<u64>,
    end_time_ms: Option<u64>,
    initialized: bool,
    /// Other tracks the host initialized, marked buffered to the end so it sends none of them.
    discarded: Vec<FormatId>,
    pending: HashMap<u64, Pending>,
    playback_cookie: Option<Vec<u8>>,
    backoff_ms: u64,
    contexts: HashMap<u64, Vec<u8>>,
    contexts_to_send: HashSet<u64>,
    cuepoints: Vec<String>,
}

/// What one answer of the host asks of the player beyond the media in it.
#[derive(Debug, Default, PartialEq)]
pub(crate) struct Answer {
    pub(crate) new_segments: u32,
    pub(crate) redirect: Option<String>,
    pub(crate) error: Option<String>,
    pub(crate) reload: bool,
    pub(crate) attestation_required: bool,
}

impl Session {
    pub(crate) fn new(format: FormatId) -> Self {
        Self {
            format,
            player_time_ms: 0,
            file: Vec::new(),
            init_received: false,
            last_sequence: 0,
            consumed_start_ms: 0,
            consumed_end_ms: 0,
            total_segments: None,
            end_time_ms: None,
            initialized: false,
            discarded: Vec::new(),
            pending: HashMap::new(),
            playback_cookie: None,
            backoff_ms: 0,
            contexts: HashMap::new(),
            contexts_to_send: HashSet::new(),
            cuepoints: Vec::new(),
        }
    }

    /// The body of the next request.
    pub(crate) fn request(&self, opening: &Opening) -> Vec<u8> {
        let mut state = Writer::default();
        state
            .uint(28, self.player_time_ms)
            .uint(40, AUDIO_ONLY)
            .bool(46, true)
            .bool(76, true);
        let mut body = Writer::default();
        body.message(1, &state);
        if self.init_received || self.last_sequence > 0 {
            body.message(2, &self.format.write());
        }
        if self.last_sequence > 0 {
            body.message(
                3,
                &buffered(
                    &self.format,
                    self.consumed_start_ms,
                    self.consumed_end_ms - self.consumed_start_ms,
                    1,
                    self.last_sequence,
                ),
            );
        }
        for discarded in &self.discarded {
            body.message(
                3,
                &buffered(discarded, 0, JS_MAX_SAFE_INTEGER, 0, JS_MAX_SAFE_INTEGER),
            );
        }
        body.bytes(5, &opening.ustreamer);
        body.message(16, &self.format.write());
        let mut context = Writer::default();
        context.bytes(1, &opening.client_info);
        if let Some(token) = &opening.po_token {
            context.bytes(2, token);
        }
        if let Some(cookie) = &self.playback_cookie {
            context.bytes(3, cookie);
        }
        let mut sending: Vec<u64> = self.contexts_to_send.iter().copied().collect();
        sending.sort_unstable();
        for kind in &sending {
            if let Some(value) = self.contexts.get(kind) {
                let mut sabr_context = Writer::default();
                sabr_context.uint(1, *kind).bytes(2, value);
                context.message(5, &sabr_context);
            }
        }
        for kind in &sending {
            if !self.contexts.contains_key(kind) {
                context.uint(6, *kind);
            }
        }
        body.message(19, &context);
        for cuepoint in &self.cuepoints {
            let mut config = Writer::default();
            config.string(7, cuepoint).uint(8, 11);
            body.message(24, &config);
        }
        body.into_bytes()
    }

    /// Reads one UMP answer of the host into the session.
    pub(crate) fn absorb(&mut self, body: &[u8]) -> Result<Answer> {
        let mut answer = Answer::default();
        for (kind, payload) in ump_parts(body) {
            match kind {
                part::FORMAT_INITIALIZATION_METADATA => self.initialize(payload),
                part::MEDIA_HEADER => self.header(payload),
                part::MEDIA => {
                    let mut at = 0;
                    let Some(id) = ump_varint(payload, &mut at) else {
                        continue;
                    };
                    if let Some(pending) = self.pending.get_mut(&id) {
                        pending.data.extend_from_slice(&payload[at..]);
                    }
                }
                part::MEDIA_END => {
                    let mut at = 0;
                    let Some(id) = ump_varint(payload, &mut at) else {
                        continue;
                    };
                    if let Some(pending) = self.pending.remove(&id)
                        && self.commit(pending)?
                    {
                        answer.new_segments += 1;
                    }
                }
                part::NEXT_REQUEST_POLICY => {
                    let message = fields(payload);
                    self.backoff_ms = get_uint(&message, 4).unwrap_or(0);
                    if let Some(cookie) = get(&message, 7).and_then(Field::bytes) {
                        self.playback_cookie = Some(cookie.to_vec());
                    }
                }
                part::SABR_REDIRECT => {
                    answer.redirect = get(&fields(payload), 1).and_then(Field::string);
                }
                part::SABR_ERROR => {
                    let message = fields(payload);
                    let kind = get(&message, 1).and_then(Field::string).unwrap_or_default();
                    let code = get(&message, 3)
                        .and_then(Field::bytes)
                        .and_then(|error| get_uint(&fields(error), 1));
                    answer.error = Some(format!("{kind} {}", code.unwrap_or(0)));
                }
                part::RELOAD_PLAYER_RESPONSE => answer.reload = true,
                part::STREAM_PROTECTION_STATUS => {
                    if get_uint(&fields(payload), 1) == Some(3) {
                        answer.attestation_required = true;
                    }
                }
                part::SABR_CONTEXT_UPDATE => self.context_update(payload),
                part::SABR_CONTEXT_SENDING_POLICY => {
                    for (number, field) in fields(payload) {
                        let Some(kind) = field.uint() else {
                            continue;
                        };
                        match number {
                            1 => {
                                self.contexts_to_send.insert(kind);
                            }
                            2 => {
                                self.contexts_to_send.remove(&kind);
                            }
                            3 => {
                                self.contexts.remove(&kind);
                            }
                            _ => {}
                        }
                    }
                }
                part::CUEPOINT_LIST => self.cuepoint_list(payload),
                _ => {}
            }
        }
        // A segment the answer did not finish is asked for again.
        self.pending.clear();
        if self.last_sequence > 0 && self.player_time_ms < self.consumed_end_ms {
            self.player_time_ms = self.consumed_end_ms;
        }
        Ok(answer)
    }

    fn initialize(&mut self, payload: &[u8]) {
        let message = fields(payload);
        let Some(format) = get(&message, 2).and_then(Field::bytes).map(FormatId::read) else {
            return;
        };
        if format.itag != self.format.itag {
            if !self.discarded.contains(&format) {
                log::debug!("sabr: the host initialized itag {}, discarded", format.itag);
                self.discarded.push(format);
            }
            return;
        }
        self.initialized = true;
        if let Some(end) = get_uint(&message, 3) {
            self.end_time_ms = Some(end);
        }
        if let Some(total) = get_uint(&message, 4).filter(|total| *total > 0) {
            self.total_segments = Some(total);
        }
    }

    fn header(&mut self, payload: &[u8]) {
        let message = fields(payload);
        let Some(id) = get_uint(&message, 1) else {
            return;
        };
        let format = match get(&message, 13).and_then(Field::bytes) {
            Some(format) => FormatId::read(format),
            None => FormatId {
                itag: get_uint(&message, 3).unwrap_or(0) as u32,
                last_modified: get_uint(&message, 4).unwrap_or(0),
                xtags: get(&message, 5).and_then(Field::string),
            },
        };
        let range = get(&message, 15).and_then(Field::bytes).map(|range| {
            let range = fields(range);
            let scale = get_uint(&range, 3).filter(|scale| *scale > 0).unwrap_or(1000);
            let to_ms = |ticks: u64| ticks.saturating_mul(1000) / scale;
            (
                get_uint(&range, 1).map(to_ms),
                get_uint(&range, 2).map(to_ms),
            )
        });
        self.pending.insert(
            id,
            Pending {
                format,
                init: get_uint(&message, 8) == Some(1),
                sequence: get_uint(&message, 9),
                offset: get_uint(&message, 6),
                start_ms: get_uint(&message, 11).or(range.and_then(|range| range.0)),
                duration_ms: get_uint(&message, 12).or(range.and_then(|range| range.1)),
                data: Vec::new(),
            },
        );
    }

    /// Lays a finished segment into the file. True when it was new.
    fn commit(&mut self, segment: Pending) -> Result<bool> {
        if segment.format.itag != self.format.itag {
            return Ok(false);
        }
        if segment.init {
            if self.init_received {
                return Ok(false);
            }
            self.place(segment.offset.unwrap_or(0), &segment.data)?;
            self.init_received = true;
            return Ok(true);
        }
        let Some(sequence) = segment.sequence else {
            return Ok(false);
        };
        if sequence != self.last_sequence + 1 {
            // Already in hand, or ahead of a gap; the host sends it again once asked for.
            log::debug!(
                "sabr: segment {sequence} skipped, {} expected",
                self.last_sequence + 1
            );
            return Ok(false);
        }
        let offset = segment.offset.unwrap_or(self.file.len() as u64);
        self.place(offset, &segment.data)?;
        let start = segment.start_ms.unwrap_or(self.consumed_end_ms);
        if self.last_sequence == 0 {
            self.consumed_start_ms = start;
        }
        self.consumed_end_ms = start + segment.duration_ms.unwrap_or(0);
        self.last_sequence = sequence;
        Ok(true)
    }

    fn place(&mut self, offset: u64, data: &[u8]) -> Result<()> {
        let end = offset + data.len() as u64;
        if end > LARGEST {
            bail!("the sabr stream runs past {LARGEST} bytes");
        }
        let (offset, end) = (offset as usize, end as usize);
        if self.file.len() < end {
            self.file.resize(end, 0);
        }
        self.file[offset..end].copy_from_slice(data);
        Ok(())
    }

    fn context_update(&mut self, payload: &[u8]) {
        let message = fields(payload);
        let Some(kind) = get_uint(&message, 1) else {
            return;
        };
        let value = get(&message, 3).and_then(Field::bytes).unwrap_or_default();
        let keep_existing = get_uint(&message, 5) == Some(2);
        if !(keep_existing && self.contexts.contains_key(&kind)) {
            self.contexts.insert(kind, value.to_vec());
        }
        if get_uint(&message, 4) == Some(1) {
            self.contexts_to_send.insert(kind);
        }
    }

    fn cuepoint_list(&mut self, payload: &[u8]) {
        for (number, info) in fields(payload) {
            let Some(info) = info.bytes().filter(|_| number == 1) else {
                continue;
            };
            let Some(cuepoint) = get(&fields(info), 1).and_then(Field::bytes) else {
                continue;
            };
            let cuepoint = fields(cuepoint);
            let Some(identifier) = get(&cuepoint, 6).and_then(Field::string) else {
                continue;
            };
            match get_uint(&cuepoint, 2) == Some(3) {
                true => self.cuepoints.retain(|known| *known != identifier),
                false if !self.cuepoints.contains(&identifier) => self.cuepoints.push(identifier),
                false => {}
            }
        }
    }

    /// Whether the last segment is in hand.
    pub(crate) fn done(&self) -> bool {
        if !self.init_received || self.last_sequence == 0 {
            return false;
        }
        if let Some(total) = self.total_segments {
            return self.last_sequence >= total;
        }
        self.end_time_ms
            .is_some_and(|end| end > 0 && self.player_time_ms >= end)
    }

    pub(crate) fn into_file(self) -> Vec<u8> {
        self.file
    }
}

fn buffered(format: &FormatId, start_ms: u64, duration_ms: u64, first: u64, last: u64) -> Writer {
    let mut range = Writer::default();
    range
        .uint(1, start_ms)
        .uint(2, duration_ms)
        .uint(3, 1000);
    let mut writer = Writer::default();
    writer
        .message(1, &format.write())
        .uint(2, start_ms)
        .uint(3, duration_ms)
        .uint(4, first)
        .uint(5, last)
        .message(6, &range);
    writer
}

/// The `ClientInfo` message for `client`: its enum number, version and the device it claims.
fn client_info(client: Client, hl: &str, gl: &str) -> Vec<u8> {
    let context = client.context("", hl, gl);
    let described = &context["client"];
    let text = |key: &str| described.get(key).and_then(Value::as_str);
    let mut writer = Writer::default();
    writer.string(1, hl).string(2, gl);
    if let Some(make) = text("deviceMake") {
        writer.string(12, make);
    }
    if let Some(model) = text("deviceModel") {
        writer.string(13, model);
    }
    writer
        .uint(16, client.id() as u64)
        .string(17, client.version());
    if let Some(os) = text("osName") {
        writer.string(18, os);
    }
    if let Some(version) = text("osVersion") {
        writer.string(19, version);
    }
    writer.into_bytes()
}

/// Base64 in either alphabet, with or without padding, as YouTube writes its configs and tokens.
fn base64_any(text: &str) -> Result<Vec<u8>> {
    let engine = base64::engine::GeneralPurpose::new(
        &base64::alphabet::URL_SAFE,
        base64::engine::GeneralPurposeConfig::new()
            .with_decode_padding_mode(base64::engine::DecodePaddingMode::Indifferent),
    );
    let normalized: String = text
        .chars()
        .map(|c| match c {
            '+' => '-',
            '/' => '_',
            other => other,
        })
        .collect();
    engine
        .decode(normalized.trim())
        .context("the value is not base64")
}

impl YtMusic {
    /// The audio of `video_id` fetched whole over SABR, for a track the host serves no stream
    /// url for, with the format it is. The best stream at or below `ceiling` bits a second is
    /// taken, as [`choose`](crate::player::choose) picks it.
    ///
    /// The TV app and the embedded player are asked first, as neither needs a proof-of-origin
    /// token, and the signed-in client last.
    pub async fn sabr_audio(
        &self,
        video_id: &str,
        ceiling: Option<u32>,
    ) -> Result<(AudioFormat, Vec<u8>)> {
        let mut refusals = Vec::new();
        for client in CLIENTS {
            if client == Client::Music && !self.is_cookie_auth() {
                continue;
            }
            match self.sabr_via(video_id, client, ceiling).await {
                Ok(found) => return Ok(found),
                Err(error) => {
                    log::debug!(
                        "sabr: {} failed for {video_id} ({error:#})",
                        client.name()
                    );
                    refusals.push(format!("{}: {error:#}", client.name()));
                }
            }
        }
        bail!("no sabr stream for {video_id} ({})", refusals.join(", "))
    }

    async fn sabr_via(
        &self,
        video_id: &str,
        client: Client,
        ceiling: Option<u32>,
    ) -> Result<(AudioFormat, Vec<u8>)> {
        let solver = self.solver().await?;
        let response = self.ciphered_player(video_id, client, &solver).await?;
        let playability = crate::player::playability(&response);
        if !playability.ok() {
            bail!(
                "{video_id} is not playable: {} ({})",
                playability.status,
                playability.reason.as_deref().unwrap_or("no reason")
            );
        }
        let url = response
            .pointer("/streamingData/serverAbrStreamingUrl")
            .and_then(Value::as_str)
            .context("the player names no sabr url")?
            // The host can name its own c.youtube.com; SABR is served on googlevideo.com.
            .replace(".c.youtube.com/videoplayback", ".googlevideo.com/videoplayback");
        let mut url = reqwest::Url::parse(&url).context("the sabr url does not parse")?;
        if let Some(n) = crate::player::param(&url, "n") {
            let solved = solver.solve(None, Some(&n)).await?;
            let n = solved.n.context("the solver returned no n parameter")?;
            crate::player::set_params(&mut url, &[("n", &n)]);
        }
        let ustreamer = response
            .pointer(
                "/playerConfig/mediaCommonConfig/mediaUstreamerRequestConfig/videoPlaybackUstreamerConfig",
            )
            .and_then(Value::as_str)
            .context("the player names no ustreamer config")?;
        let formats = response
            .pointer("/streamingData/adaptiveFormats")
            .and_then(Value::as_array)
            .context("the player lists no formats")?;
        let audio: Vec<(AudioFormat, FormatId)> = crate::player::finest(formats)
            .into_iter()
            .filter_map(|format| listed(format, client))
            .collect();
        let (format, id) = crate::player::choose(audio, ceiling, |(format, _)| {
            (&format.mime, format.bitrate)
        })
        .context("the player lists no audio format")?;
        let po_token = match client {
            Client::Music => Some(self.po_token(video_id).await)
                .filter(|token| !token.is_empty())
                .map(|token| base64_any(&token))
                .transpose()?,
            _ => None,
        };
        let opening = Opening {
            url: url.to_string(),
            ustreamer: base64_any(ustreamer)?,
            client_info: client_info(client, &self.hl, &self.gl),
            po_token,
            format: id,
            user_agent: client.user_agent(),
        };
        log::debug!(
            "sabr: {} streams {video_id} as itag {} {} kbps",
            client.name(),
            format.itag,
            format.bitrate / 1000
        );
        let data = self.sabr_fetch(opening).await?;
        if let Some(expected) = format.content_length
            && expected != data.len() as u64
        {
            bail!(
                "the sabr stream came to {} bytes, the format is {expected}",
                data.len()
            );
        }
        let format = AudioFormat {
            content_length: Some(data.len() as u64),
            ..format
        };
        Ok((format, data))
    }

    /// Runs the request loop of one opened stream to its last segment.
    async fn sabr_fetch(&self, opening: Opening) -> Result<Vec<u8>> {
        let mut opening = opening;
        let mut session = Session::new(opening.format.clone());
        let mut empty = 0u32;
        let mut failures = 0u32;
        let mut attestations = 0u32;
        for number in 1..=MAX_REQUESTS {
            let mut url = reqwest::Url::parse(&opening.url).context("the sabr url does not parse")?;
            crate::player::set_params(&mut url, &[("rn", &number.to_string())]);
            let sent = self
                .http
                .post(url)
                .header("Content-Type", "application/x-protobuf")
                .header("Accept-Encoding", "identity")
                .header("Accept", "application/vnd.yt-ump")
                .header("User-Agent", opening.user_agent)
                .header("Origin", "https://www.youtube.com")
                .header("Referer", "https://www.youtube.com/")
                .body(session.request(&opening))
                .timeout(Duration::from_secs(20))
                .send()
                .await;
            let body = match sent {
                Ok(response) if response.status().is_success() => response.bytes().await,
                Ok(response) if response.status().is_server_error() => {
                    failures += 1;
                    if failures > MAX_RETRIES {
                        bail!("the sabr host answered {}", response.status());
                    }
                    tokio::time::sleep(Duration::from_secs(1)).await;
                    continue;
                }
                Ok(response) => bail!("the sabr host answered {}", response.status()),
                Err(error) => Err(error),
            };
            let body = match body {
                Ok(body) => body,
                Err(error) => {
                    failures += 1;
                    if failures > MAX_RETRIES {
                        return Err(error).context("cannot reach the sabr host");
                    }
                    tokio::time::sleep(Duration::from_secs(1)).await;
                    continue;
                }
            };
            failures = 0;
            let answer = session.absorb(&body)?;
            if let Some(error) = answer.error {
                bail!("the sabr host refused the stream: {error}");
            }
            if answer.reload {
                bail!("the sabr host asks for a fresh player response");
            }
            if answer.attestation_required {
                attestations += 1;
                if attestations > 1 {
                    bail!("the sabr host wants a proof-of-origin token");
                }
            }
            if let Some(redirect) = answer.redirect {
                log::debug!("sabr: redirected");
                opening.url = redirect;
            }
            if session.done() {
                return Ok(session.into_file());
            }
            if answer.new_segments > 0 {
                empty = 0;
                continue;
            }
            empty += 1;
            if empty >= MAX_EMPTY {
                bail!("the sabr stream stalled at {} ms", session.player_time_ms);
            }
            // The host holds the stream back, as for the ads before a video, by naming a wait.
            if session.backoff_ms > 0 {
                let wait = Duration::from_millis(session.backoff_ms).min(LONGEST_BACKOFF);
                log::debug!("sabr: the host asks for a wait of {wait:?}");
                tokio::time::sleep(wait).await;
            }
        }
        bail!("the sabr stream did not end within {MAX_REQUESTS} requests")
    }
}

/// An audio format of a player response's list, with no url as SABR lists them, and its id.
fn listed(format: &Value, client: Client) -> Option<(AudioFormat, FormatId)> {
    let mime = format.get("mimeType").and_then(Value::as_str)?;
    if !mime.starts_with("audio/") {
        return None;
    }
    let itag = format.get("itag").and_then(Value::as_u64)? as u32;
    let codec = mime
        .split_once("codecs=\"")
        .map(|(_, tail)| tail.trim_end_matches('"'))
        .unwrap_or_default();
    let text_number = |key: &str| {
        format
            .get(key)
            .and_then(Value::as_str)
            .and_then(|text| text.parse::<u64>().ok())
    };
    let id = FormatId {
        itag,
        last_modified: text_number("lastModified").unwrap_or(0),
        xtags: format
            .get("xtags")
            .and_then(Value::as_str)
            .map(str::to_string),
    };
    let audio = AudioFormat {
        itag,
        url: String::new(),
        mime: mime.to_string(),
        codec: codec.to_string(),
        bitrate: format.get("bitrate").and_then(Value::as_u64).unwrap_or(0) as u32,
        duration: text_number("approxDurationMs").map(Duration::from_millis),
        content_length: text_number("contentLength"),
        loudness_db: format
            .get("loudnessDb")
            .and_then(Value::as_f64)
            .map(|db| db as f32),
        user_agent: client.user_agent(),
    };
    Some((audio, id))
}

#[cfg(test)]
mod tests {
    use super::*;

    /// A UMP varint as the host writes it.
    fn ump_write(value: u64) -> Vec<u8> {
        match value {
            0..=0x7f => vec![value as u8],
            0x80..=0x3fff => vec![0x80 | (value & 0x3f) as u8, (value >> 6) as u8],
            0x4000..=0x1f_ffff => vec![
                0xc0 | (value & 0x1f) as u8,
                (value >> 5) as u8,
                (value >> 13) as u8,
            ],
            0x20_0000..=0x0fff_ffff => vec![
                0xe0 | (value & 0x0f) as u8,
                (value >> 4) as u8,
                (value >> 12) as u8,
                (value >> 20) as u8,
            ],
            _ => {
                let mut bytes = vec![0xf0];
                bytes.extend_from_slice(&(value as u32).to_le_bytes());
                bytes
            }
        }
    }

    fn ump_part(kind: u64, payload: &[u8]) -> Vec<u8> {
        let mut bytes = ump_write(kind);
        bytes.extend(ump_write(payload.len() as u64));
        bytes.extend_from_slice(payload);
        bytes
    }

    fn format() -> FormatId {
        FormatId {
            itag: 251,
            last_modified: 1_700_000_000_000_000,
            xtags: None,
        }
    }

    fn header(id: u64, init: bool, sequence: u64, offset: u64, start: u64, length: u64) -> Vec<u8> {
        let mut writer = Writer::default();
        writer
            .uint(1, id)
            .uint(3, 251)
            .uint(6, offset)
            .bool(8, init)
            .message(13, &format().write());
        if !init {
            writer.uint(9, sequence).uint(11, start).uint(12, length);
        }
        writer.into_bytes()
    }

    fn segment(id: u64, init: bool, sequence: u64, offset: u64, start: u64, data: &[u8]) -> Vec<u8> {
        let mut bytes = ump_part(
            part::MEDIA_HEADER,
            &header(id, init, sequence, offset, start, 5000),
        );
        let mut media = ump_write(id);
        media.extend_from_slice(data);
        bytes.extend(ump_part(part::MEDIA, &media));
        bytes.extend(ump_part(part::MEDIA_END, &ump_write(id)));
        bytes
    }

    #[test]
    fn ump_varints_round_trip() {
        for value in [0, 1, 127, 128, 300, 16383, 16384, 2_097_151, 2_097_152, 268_435_455, 268_435_456, 4_000_000_000] {
            let bytes = ump_write(value);
            let mut at = 0;
            assert_eq!(ump_varint(&bytes, &mut at), Some(value), "{value}");
            assert_eq!(at, bytes.len());
        }
    }

    #[test]
    fn protobuf_round_trips() {
        let mut inner = Writer::default();
        inner.uint(1, 251).string(3, "drc");
        let mut writer = Writer::default();
        writer
            .uint(1, 300)
            .bool(2, true)
            .message(3, &inner)
            .uint(28, 1 << 40);
        let bytes = writer.into_bytes();
        let message = fields(&bytes);
        assert_eq!(get_uint(&message, 1), Some(300));
        assert_eq!(get_uint(&message, 2), Some(1));
        assert_eq!(get_uint(&message, 28), Some(1 << 40));
        let inner = FormatId::read(get(&message, 3).and_then(Field::bytes).unwrap());
        assert_eq!(inner.itag, 251);
        assert_eq!(inner.xtags.as_deref(), Some("drc"));
    }

    #[test]
    fn known_varint_encoding() {
        let mut writer = Writer::default();
        writer.uint(1, 150);
        assert_eq!(writer.into_bytes(), vec![0x08, 0x96, 0x01]);
    }

    #[test]
    fn reassembles_the_file_and_ends() {
        let mut session = Session::new(format());
        let mut init = Writer::default();
        init.message(2, &format().write()).uint(3, 10_000).uint(4, 2);
        let mut body = ump_part(part::FORMAT_INITIALIZATION_METADATA, &init.into_bytes());
        body.extend(segment(0, true, 0, 0, 0, b"INIT"));
        body.extend(segment(1, false, 1, 4, 0, b"first"));
        let answer = session.absorb(&body).unwrap();
        assert_eq!(answer.new_segments, 2);
        assert!(!session.done());
        assert_eq!(session.player_time_ms, 5000);

        // The next request says the init segment and the first segment are in hand.
        let opening = Opening {
            url: String::new(),
            ustreamer: vec![1, 2, 3],
            client_info: client_info(Client::TvSamsung, "en", "US"),
            po_token: None,
            format: format(),
            user_agent: "",
        };
        let request = session.request(&opening);
        let request = fields(&request);
        let state = fields(get(&request, 1).and_then(Field::bytes).unwrap());
        assert_eq!(get_uint(&state, 28), Some(5000));
        assert_eq!(get_uint(&state, 40), Some(AUDIO_ONLY));
        assert!(get(&request, 2).is_some());
        let range = fields(get(&request, 3).and_then(Field::bytes).unwrap());
        assert_eq!(get_uint(&range, 5), Some(1));
        assert_eq!(get(&request, 5).and_then(Field::bytes), Some(&[1u8, 2, 3][..]));

        // A repeat of the first segment counts for nothing; the second ends the stream.
        let mut body = segment(2, false, 1, 4, 0, b"first");
        body.extend(segment(3, false, 2, 9, 5000, b"second"));
        let answer = session.absorb(&body).unwrap();
        assert_eq!(answer.new_segments, 1);
        assert!(session.done());
        assert_eq!(session.into_file(), b"INITfirstsecond".to_vec());
    }

    #[test]
    fn discards_the_video_track() {
        let mut session = Session::new(format());
        let video = FormatId {
            itag: 137,
            last_modified: 1,
            xtags: None,
        };
        let mut init = Writer::default();
        init.message(2, &video.write()).uint(4, 40);
        session
            .absorb(&ump_part(part::FORMAT_INITIALIZATION_METADATA, &init.into_bytes()))
            .unwrap();
        let opening = Opening {
            url: String::new(),
            ustreamer: Vec::new(),
            client_info: Vec::new(),
            po_token: None,
            format: format(),
            user_agent: "",
        };
        let request = session.request(&opening);
        let request = fields(&request);
        let range = fields(get(&request, 3).and_then(Field::bytes).unwrap());
        let id = FormatId::read(get(&range, 1).and_then(Field::bytes).unwrap());
        assert_eq!(id.itag, 137);
        assert_eq!(get_uint(&range, 5), Some(JS_MAX_SAFE_INTEGER));
    }

    #[test]
    fn reads_redirects_policy_and_contexts() {
        let mut session = Session::new(format());
        let mut redirect = Writer::default();
        redirect.string(1, "https://rr1.googlevideo.com/videoplayback?x=1");
        let mut policy = Writer::default();
        policy.uint(4, 2500).bytes(7, b"cookie");
        let mut update = Writer::default();
        update.uint(1, 5).uint(2, 1).bytes(3, b"ctx").bool(4, true);
        let mut cuepoint = Writer::default();
        cuepoint.uint(2, 1).string(6, "ad1");
        let mut info = Writer::default();
        info.message(1, &cuepoint);
        let mut list = Writer::default();
        list.message(1, &info);
        let mut body = ump_part(part::SABR_REDIRECT, &redirect.into_bytes());
        body.extend(ump_part(part::NEXT_REQUEST_POLICY, &policy.into_bytes()));
        body.extend(ump_part(part::SABR_CONTEXT_UPDATE, &update.into_bytes()));
        body.extend(ump_part(part::CUEPOINT_LIST, &list.into_bytes()));
        let answer = session.absorb(&body).unwrap();
        assert_eq!(
            answer.redirect.as_deref(),
            Some("https://rr1.googlevideo.com/videoplayback?x=1")
        );
        assert_eq!(session.backoff_ms, 2500);
        let opening = Opening {
            url: String::new(),
            ustreamer: Vec::new(),
            client_info: Vec::new(),
            po_token: Some(b"pot".to_vec()),
            format: format(),
            user_agent: "",
        };
        let request = session.request(&opening);
        let request = fields(&request);
        let context = fields(get(&request, 19).and_then(Field::bytes).unwrap());
        assert_eq!(get(&context, 2).and_then(Field::bytes), Some(&b"pot"[..]));
        assert_eq!(get(&context, 3).and_then(Field::bytes), Some(&b"cookie"[..]));
        let sabr_context = fields(get(&context, 5).and_then(Field::bytes).unwrap());
        assert_eq!(get_uint(&sabr_context, 1), Some(5));
        let config = fields(get(&request, 24).and_then(Field::bytes).unwrap());
        assert_eq!(get(&config, 7).and_then(Field::string).as_deref(), Some("ad1"));
        assert_eq!(get_uint(&config, 8), Some(11));
    }

    #[test]
    fn decodes_padded_and_unpadded_base64() {
        assert_eq!(base64_any("AQID").unwrap(), vec![1, 2, 3]);
        assert_eq!(base64_any("AQI").unwrap(), vec![1, 2]);
        assert_eq!(base64_any("AQI=").unwrap(), vec![1, 2]);
        assert_eq!(base64_any("-_8").unwrap(), vec![0xfb, 0xff]);
        assert_eq!(base64_any("+/8=").unwrap(), vec![0xfb, 0xff]);
    }
}
