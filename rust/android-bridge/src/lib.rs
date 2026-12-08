//! Bounded UTF-8 JSON protocol; no retained Java references or native handles.
use jni::{JNIEnv, objects::{JByteArray, JClass}, sys::jbyteArray};
use serde_json::{Value, json};
use std::{panic::{catch_unwind, AssertUnwindSafe}, ptr};

const MAX_BYTES: usize = 65_536;

fn error(code: &str) -> Value {
    json!({"ok": false, "error": code})
}

fn dispatch(request: &[u8]) -> Value {
    if request.len() > MAX_BYTES { return error("REQUEST_TOO_LARGE"); }
    let Ok(text) = std::str::from_utf8(request) else { return error("INVALID_UTF8"); };
    let Ok(v) = serde_json::from_str::<Value>(text) else { return error("INVALID_JSON"); };
    match v.get("op").and_then(Value::as_str) {
        Some("version") => json!({"ok":true,"value":env!("CARGO_PKG_VERSION")}),
        Some("duration") => match v.get("text").and_then(Value::as_str)
            .and_then(videoplayer_core::json::parse_duration) {
                Some(n) => json!({"ok":true,"value":n}),
                None => error("INVALID_DURATION"),
            },
        Some("text") => match v.get("value") {
            Some(value) => json!({"ok":true,"value":videoplayer_core::json::text(value)}),
            None => error("MISSING_VALUE"),
        },
        Some("search_page") => match v.get("value") {
            Some(value) => match videoplayer_core::search::parse_search_page(value) {
                Ok(page) => json!({"ok":true,"value":page}),
                Err(code) => error(code),
            },
            None => error("MISSING_VALUE"),
        },
        Some("video_metadata") => match (v.get("value"), v.get("id").and_then(Value::as_str)) {
            (Some(value), Some(id)) => match videoplayer_core::metadata::parse_video(value, id) {
                Ok(metadata) => json!({"ok":true,"value":metadata}),
                Err(code) => error(code),
            },
            _ => error("MISSING_VALUE"),
        },
        _ => error("UNKNOWN_OPERATION"),
    }
}

fn encode(value: Value) -> Vec<u8> {
    // Value consists solely of JSON-compatible types.
    let bytes = serde_json::to_vec(&value).unwrap_or_else(|_| b"{\"error\":\"INTERNAL\",\"ok\":false}".to_vec());
    if bytes.len() > MAX_BYTES {
        return b"{\"error\":\"RESPONSE_TOO_LARGE\",\"ok\":false}".to_vec();
    }
    bytes
}

// SAFETY: symbol/signature matches NativeCore.exchangeNative(byte[]) exactly.
// JNI array ownership is managed by the JVM, with local references only.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_jancoo2013_videoplayer_NativeCore_exchangeNative(
    env: JNIEnv<'_>, _class: JClass<'_>, request: JByteArray<'_>,
) -> jbyteArray {
    // Never unwind Rust through the JNI ABI.
    let result = catch_unwind(AssertUnwindSafe(|| {
        let value = if request.is_null() {
            error("NULL_REQUEST")
        } else {
            let len = env.get_array_length(&request)?;
            if len < 0 || len as usize > MAX_BYTES {
                error("REQUEST_TOO_LARGE")
            } else {
                dispatch(&env.convert_byte_array(&request)?)
            }
        };
        env.byte_array_from_slice(&encode(value)).map(|array| array.into_raw())
    }));
    match result {
        Ok(Ok(raw)) => raw,
        // Preserve any pending Java exception. Null signals transport failure.
        _ => ptr::null_mut(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn version_and_duration() {
        assert_eq!(dispatch(br#"{"op":"version"}"#)["value"], "0.1.0");
        assert_eq!(dispatch(br#"{"op":"duration","text":"1:02:03"}"#)["value"], 3723);
        assert_eq!(dispatch(br#"{"op":"duration","text":"18446744073709551615:1"}"#), error("INVALID_DURATION"));
    }
    #[test]
    fn unicode_and_nul() {
        let value = "Привет שלום 🦀\0";
        let request = serde_json::to_vec(&json!({"op":"text","value":{"runs":[{"text":value}]}})).unwrap();
        assert_eq!(dispatch(&request)["value"], value);
    }
    #[test]
    fn invalid_input() {
        assert_eq!(dispatch(&[0xff]), error("INVALID_UTF8"));
        assert_eq!(dispatch(b"{"), error("INVALID_JSON"));
        assert_eq!(dispatch(br#"{"op":"other"}"#), error("UNKNOWN_OPERATION"));
        assert_eq!(dispatch(br#"{"op":"text"}"#), error("MISSING_VALUE"));
    }
    #[test]
    fn search_page_through_dispatch() {
        let r = dispatch(br#"{"op":"search_page","value":{"kind":"youtube#searchListResponse","items":[{"id":{"videoId":"abcdefghijk"},"snippet":{"title":"Video","channelTitle":"Channel"}}]}}"#);
        assert_eq!(r["ok"], true);
        assert_eq!(r["value"]["items"][0]["id"], "abcdefghijk");
        assert_eq!(dispatch(br#"{"op":"search_page","value":{}}"#), error("INVALID_SEARCH_RESPONSE"));
    }
    #[test]
    fn metadata_through_dispatch() {
        let r = dispatch(br#"{"op":"video_metadata","id":"abcdefghijk","value":{"kind":"youtube#videoListResponse","items":[{"id":"abcdefghijk","snippet":{"title":"Video","channelTitle":"Channel"},"contentDetails":{"duration":"PT3M"}}]}}"#);
        assert_eq!(r["ok"], true);
        assert_eq!(r["value"]["duration_seconds"], 180);
        assert_eq!(dispatch(br#"{"op":"video_metadata","id":"abcdefghijk","value":{"kind":"youtube#videoListResponse","items":[]}}"#), error("VIDEO_UNAVAILABLE"));
    }
    #[test]
    fn bounds() {
        assert_eq!(dispatch(&vec![b' '; MAX_BYTES+1]), error("REQUEST_TOO_LARGE"));
        assert_eq!(encode(json!({"value":"x".repeat(MAX_BYTES)})), b"{\"error\":\"RESPONSE_TOO_LARGE\",\"ok\":false}");
    }
}
