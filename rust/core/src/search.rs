//! Parser for YouTube Data API v3 search.list responses; no network or credentials.
use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::collections::HashSet;

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct SearchVideo {
    pub id: String,
    pub title: String,
    pub channel: String,
    pub published_at: Option<String>,
    pub thumbnail: Option<String>,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct SearchPage {
    pub items: Vec<SearchVideo>,
    pub next_page_token: Option<String>,
}

fn video_id(s: &str) -> bool {
    s.len() == 11 && s.bytes().all(|c| c.is_ascii_alphanumeric() || c == b'_' || c == b'-')
}

fn bounded_string(v: &Value, ptr: &str, limit: usize) -> Option<String> {
    let s = v.pointer(ptr)?.as_str()?;
    (!s.trim().is_empty() && s.len() <= limit).then(|| s.to_owned())
}

pub fn parse_search_page(v: &Value) -> Result<SearchPage, &'static str> {
    if v.get("error").is_some() { return Err("API_ERROR"); }
    if v.get("kind").and_then(Value::as_str) != Some("youtube#searchListResponse") {
        return Err("INVALID_SEARCH_RESPONSE");
    }
    let items = match v.get("items") {
        Some(Value::Array(items)) => items.as_slice(),
        None => &[],
        _ => return Err("INVALID_SEARCH_RESPONSE"),
    };
    if items.len() > 10 { return Err("TOO_MANY_RESULTS"); }
    let mut seen = HashSet::new();
    let mut result = Vec::new();
    for item in items {
        let Some(id) = bounded_string(item, "/id/videoId", 11).filter(|s| video_id(s)) else { continue; };
        let Some(title) = bounded_string(item, "/snippet/title", 4096) else { continue; };
        let Some(channel) = bounded_string(item, "/snippet/channelTitle", 4096) else { continue; };
        if !seen.insert(id.clone()) { continue; }
        let thumbnail = ["/snippet/thumbnails/medium/url", "/snippet/thumbnails/default/url"]
            .iter().find_map(|ptr| bounded_string(item, ptr, 2048).filter(|s| s.starts_with("https://")));
        result.push(SearchVideo {
            id, title, channel,
            published_at: bounded_string(item, "/snippet/publishedAt", 64),
            thumbnail,
        });
    }
    if !items.is_empty() && result.is_empty() { return Err("INVALID_SEARCH_ITEMS"); }
    Ok(SearchPage { items: result, next_page_token: bounded_string(v, "/nextPageToken", 2048) })
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    fn item(id: &str) -> Value {
        json!({"id":{"videoId":id},"snippet":{"title":"Привет שלום 🦀","channelTitle":"Channel","publishedAt":"2026-01-01T00:00:00Z","thumbnails":{"medium":{"url":"https://example.org/image.jpg"}}}})
    }
    #[test]
    fn parses_unicode_and_pagination() {
        let p = parse_search_page(&json!({"kind":"youtube#searchListResponse","nextPageToken":"CAoQAA","items":[item("abcdefghijk")]})).unwrap();
        assert_eq!(p.items[0].title, "Привет שלום 🦀");
        assert_eq!(p.items[0].thumbnail.as_deref(), Some("https://example.org/image.jpg"));
        assert_eq!(p.next_page_token.as_deref(), Some("CAoQAA"));
    }
    #[test]
    fn deduplicates_and_skips_malformed_items() {
        let p = parse_search_page(&json!({"kind":"youtube#searchListResponse","items":[item("abcdefghijk"),item("abcdefghijk"),item("bad"),{}]})).unwrap();
        assert_eq!(p.items.len(),1);
    }
    #[test]
    fn handles_empty_and_errors() {
        assert!(parse_search_page(&json!({"kind":"youtube#searchListResponse","items":[]})).unwrap().items.is_empty());
        assert_eq!(parse_search_page(&json!({"error":{}})),Err("API_ERROR"));
        assert_eq!(parse_search_page(&json!({})),Err("INVALID_SEARCH_RESPONSE"));
        assert_eq!(parse_search_page(&json!({"kind":"youtube#searchListResponse","items":{}})),Err("INVALID_SEARCH_RESPONSE"));
        assert_eq!(parse_search_page(&json!({"kind":"youtube#searchListResponse","items":[{}]})),Err("INVALID_SEARCH_ITEMS"));
    }
    #[test]
    fn bounds_results_and_rejects_insecure_thumbnail() {
        assert_eq!(parse_search_page(&json!({"kind":"youtube#searchListResponse","items":vec![item("abcdefghijk");11]})),Err("TOO_MANY_RESULTS"));
        let mut i = item("abcdefghijk");
        i["snippet"]["thumbnails"]["medium"]["url"] = json!("http://example.org/a");
        let p = parse_search_page(&json!({"kind":"youtube#searchListResponse","items":[i]})).unwrap();
        assert_eq!(p.items[0].thumbnail,None);
    }
}
