//! Bounded parser for official YouTube Data API videos.list responses.
use serde::{Deserialize, Serialize};
use serde_json::Value;

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct VideoMetadata {
    pub id: String,
    pub title: String,
    pub channel: String,
    pub description: Option<String>,
    pub published_at: Option<String>,
    pub duration_seconds: Option<u64>,
    pub view_count: Option<String>,
    pub like_count: Option<String>,
    pub comment_count: Option<String>,
    pub broadcast: Option<String>,
    pub embeddable: Option<bool>,
}

pub fn valid_id(s: &str) -> bool {
    s.len() == 11 && s.bytes().all(|c| c.is_ascii_alphanumeric() || c == b'_' || c == b'-')
}

fn text(v: &Value, ptr: &str, max: usize) -> Option<String> {
    let s = v.pointer(ptr)?.as_str()?;
    (s.len() <= max && !s.trim().is_empty()).then(|| s.to_owned())
}

fn count(v: &Value, ptr: &str) -> Option<String> {
    let s = v.pointer(ptr)?.as_str()?;
    (!s.is_empty() && s.bytes().all(|c| c.is_ascii_digit()) && s.parse::<u64>().is_ok())
        .then(|| s.to_owned())
}

/// YouTube's integral ISO 8601 day/hour/minute/second representation.
/// Reject calendar-dependent years/months, repeated/out-of-order units and overflow.
pub fn parse_duration(s: &str) -> Option<u64> {
    let s = s.strip_prefix('P')?;
    let (date, time) = match s.split_once('T') {
        Some((d, t)) if !t.is_empty() => (d, Some(t)),
        Some(_) => return None,
        None => (s, None),
    };
    let mut total = 0u64;
    let mut any = false;
    if !date.is_empty() {
        let d = date.strip_suffix('D')?;
        if d.is_empty() || !d.bytes().all(|c| c.is_ascii_digit()) { return None; }
        total = d.parse::<u64>().ok()?.checked_mul(86400)?;
        any = true;
    }
    if let Some(time) = time {
        let mut n = None::<u64>;
        let mut last = 0;
        for c in time.bytes() {
            if c.is_ascii_digit() {
                n = Some(n.unwrap_or(0).checked_mul(10)?.checked_add((c-b'0') as u64)?);
                continue;
            }
            let (order, factor) = match c {
                b'H' => (1, 3600),
                b'M' => (2, 60),
                b'S' => (3, 1),
                _ => return None,
            };
            if order <= last { return None; }
            total = total.checked_add(n.take()?.checked_mul(factor)?)?;
            last = order;
            any = true;
        }
        if n.is_some() || last == 0 { return None; }
    }
    any.then_some(total)
}

pub fn parse_video(v: &Value, expected_id: &str) -> Result<VideoMetadata, &'static str> {
    if !valid_id(expected_id) { return Err("INVALID_VIDEO_ID"); }
    if v.get("error").is_some() { return Err("API_ERROR"); }
    if v.get("kind").and_then(Value::as_str) != Some("youtube#videoListResponse") {
        return Err("INVALID_VIDEO_RESPONSE");
    }
    let items = v.get("items").and_then(Value::as_array).ok_or("INVALID_VIDEO_RESPONSE")?;
    if items.is_empty() { return Err("VIDEO_UNAVAILABLE"); }
    if items.len() != 1 { return Err("INVALID_VIDEO_RESPONSE"); }
    let item = &items[0];
    if item.get("id").and_then(Value::as_str) != Some(expected_id) { return Err("VIDEO_ID_MISMATCH"); }
    let title = text(item, "/snippet/title", 4096).ok_or("INVALID_VIDEO_RESPONSE")?;
    let channel = text(item, "/snippet/channelTitle", 4096).ok_or("INVALID_VIDEO_RESPONSE")?;
    let broadcast = text(item, "/snippet/liveBroadcastContent", 32)
        .filter(|s| matches!(s.as_str(), "live" | "upcoming" | "none"));
    let duration_seconds = if matches!(broadcast.as_deref(), Some("live" | "upcoming")) {
        None
    } else {
        item.pointer("/contentDetails/duration").and_then(Value::as_str).and_then(parse_duration)
    };
    Ok(VideoMetadata {
        id: expected_id.to_owned(), title, channel,
        description: text(item, "/snippet/description", 24_000),
        published_at: text(item, "/snippet/publishedAt", 64),
        duration_seconds,
        view_count: count(item, "/statistics/viewCount"),
        like_count: count(item, "/statistics/likeCount"),
        comment_count: count(item, "/statistics/commentCount"),
        broadcast,
        embeddable: item.pointer("/status/embeddable").and_then(Value::as_bool),
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;
    const ID: &str = "abcdefghijk";
    fn sample() -> Value {
        json!({"kind":"youtube#videoListResponse","items":[{"id":ID,
            "snippet":{"title":"Видео שלום 🦀","channelTitle":"Канал","description":"Line 1\nLine 2","publishedAt":"2026-01-01T00:00:00Z","liveBroadcastContent":"none"},
            "contentDetails":{"duration":"P1DT2H3M4S"},
            "statistics":{"viewCount":"18446744073709551615","likeCount":"0"},
            "status":{"embeddable":false}}]})
    }
    #[test]
    fn complete_metadata() {
        let m = parse_video(&sample(), ID).unwrap();
        assert_eq!(m.title, "Видео שלום 🦀");
        assert_eq!(m.description.as_deref(), Some("Line 1\nLine 2"));
        assert_eq!(m.duration_seconds, Some(93784));
        assert_eq!(m.view_count.as_deref(), Some("18446744073709551615"));
        assert_eq!(m.like_count.as_deref(), Some("0"));
        assert_eq!(m.comment_count,None);
        assert_eq!(m.embeddable,Some(false));
    }
    #[test]
    fn optional_fields_and_live() {
        let mut v = sample();
        v["items"][0]["snippet"]["liveBroadcastContent"] = json!("live");
        v["items"][0]["statistics"]["viewCount"] = json!("-1");
        v["items"][0]["status"] = Value::Null;
        let m = parse_video(&v,ID).unwrap();
        assert_eq!(m.duration_seconds,None);
        assert_eq!(m.broadcast.as_deref(),Some("live"));
        assert_eq!(m.view_count,None);
        assert_eq!(m.embeddable,None);
    }
    #[test]
    fn rejects_wrong_id_and_malformed_response() {
        assert_eq!(parse_video(&sample(),"xxxxxxxxxxx"),Err("VIDEO_ID_MISMATCH"));
        assert_eq!(parse_video(&sample(),"bad"),Err("INVALID_VIDEO_ID"));
        assert_eq!(parse_video(&json!({"kind":"youtube#videoListResponse","items":[]}),ID),Err("VIDEO_UNAVAILABLE"));
        assert_eq!(parse_video(&json!({"kind":"youtube#videoListResponse"}),ID),Err("INVALID_VIDEO_RESPONSE"));
        assert_eq!(parse_video(&json!({"error":{}}),ID),Err("API_ERROR"));
    }
    #[test]
    fn duration_bounds() {
        for (s,n) in [("PT0S",0),("PT59S",59),("PT2H3M",7380),("P1D",86400),("P1DT2S",86402)] {
            assert_eq!(parse_duration(s),Some(n),"{s}");
        }
        for s in ["P","PT","PT1M2H","PT1S2S","PT1","P1M","PT-1S","PT18446744073709551615H","P1DT","PT1.5S"] {
            assert_eq!(parse_duration(s),None,"{s}");
        }
    }
}
