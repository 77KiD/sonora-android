//! The desktop app's own crates, `music` and `logic`, as this port starts to use them.
//!
//! `music` checks certificates against Android's trust store through rustls-platform-verifier, which has to be handed
//! the app once before the first connection: [`attach`] does that when Java calls `NativeBridge.attach`. Until then a
//! connection made through `music::tls` fails its handshake rather than trusting nothing.
//!
//! `official_probe` is a check that the crates are really in this build and work on the phone: it names the desktop
//! commit, tells whether the trust store was attached, runs a short play order through `logic::queue::Order`, and,
//! given a `url`, makes one request through `music::tls`.
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::Duration;

use anyhow::{Result, bail};
use logic::queue::Order;
use music::{Track, TrackId};
use serde_json::{Value, json};

/// The sonorahq/sonora commit Cargo.toml pins `music` and `logic` to.
pub const REV: &str = "17f89243016a5de3fe2b9241c39ca1f4f11e2103";

static ATTACHED: AtomicBool = AtomicBool::new(false);

/// `NativeBridge.attach(Context)`: hands the app to rustls-platform-verifier. Later calls do nothing.
#[cfg(target_os = "android")]
#[unsafe(no_mangle)]
pub extern "system" fn Java_org_sonora_personal_NativeBridge_nativeAttach(
    raw: *mut jni22::sys::JNIEnv,
    _: jni22::sys::jobject,
    context: jni22::sys::jobject,
) {
    use jni22::{EnvUnowned, Outcome, objects::JObject};

    if ATTACHED.load(Ordering::Acquire) || raw.is_null() || context.is_null() {
        return;
    }
    // Safety: the JVM hands a native method a valid environment for the calling thread, and `context` is a live local
    // reference for the length of this call.
    let mut env = unsafe { EnvUnowned::from_raw(raw) };
    let outcome = env
        .with_env(|env| -> Result<(), jni22::errors::Error> {
            let context = unsafe { JObject::from_raw(env, context) };
            rustls_platform_verifier::android::init_with_env(env, context)
        })
        .into_outcome();
    match outcome {
        Outcome::Ok(()) => ATTACHED.store(true, Ordering::Release),
        Outcome::Err(error) => log::warn!("trust store not attached: {error}"),
        Outcome::Panic(_) => log::warn!("trust store not attached: panic"),
    }
}

pub async fn read(command: &str, data: &Value) -> Result<Value> {
    match command {
        "official_probe" => probe(data).await,
        _ => bail!("unknown command"),
    }
}

async fn probe(data: &Value) -> Result<Value> {
    let mut answer = json!({
        "rev": REV,
        "trust_store": ATTACHED.load(Ordering::Acquire),
        "queue": queue(),
    });
    if let Some(url) = data["url"].as_str() {
        answer["request"] = match music::tls::client()
            .get(url)
            .timeout(Duration::from_secs(15))
            .send()
            .await
        {
            Ok(response) => json!({ "status": response.status().as_u16() }),
            // Only the kind of failure: a body or address could carry account details.
            Err(error) => json!({
                "error": if error.is_connect() { "connect" } else if error.is_timeout() { "timeout" } else { "request" },
            }),
        };
    }
    Ok(answer)
}

/// Starts five songs at the third, steps on twice and back once, and reports where the order stands.
fn queue() -> Value {
    let tracks = ["a", "b", "c", "d", "e"]
        .into_iter()
        .map(|id| Track {
            id: Some(TrackId::from(id)),
            name: id.to_owned(),
            playable: true,
            duration: Duration::from_secs(180),
            ..Default::default()
        })
        .collect::<Vec<_>>();
    let mut order = Order::<()>::new(false);
    order.start(tracks, 2, None);
    order.advance();
    order.advance();
    order.previous();
    json!({
        "current": order.current().map(|track| track.name.clone()),
        "upcoming": order.upcoming().map(|track| track.name.clone()).collect::<Vec<_>>(),
        "past": order.past().len(),
    })
}

#[cfg(test)]
mod tests {
    #[test]
    fn queue_steps_through_the_desktop_order() {
        let queue = super::queue();
        assert_eq!(queue["current"], "d");
        assert_eq!(queue["upcoming"], serde_json::json!(["e"]));
        assert_eq!(queue["past"], 3);
    }
}
