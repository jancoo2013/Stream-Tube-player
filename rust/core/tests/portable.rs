use serde_json::{json, Value};
use videoplayer_core::{json as helpers, types::{Item, Storyboard, VideoItem}};

#[test]
fn video_model_round_trip() {
    let video = VideoItem {
        id: "fixture-01".into(),
        title: "Тестовое видео — שלום".into(),
        channel_name: "Fixture channel".into(),
        duration_secs: Some(3723),
        ..Default::default()
    };
    let item = Item::Video(video.clone());
    let encoded = serde_json::to_string(&item).unwrap();
    let decoded: Item = serde_json::from_str(&encoded).unwrap();
    assert_eq!(decoded.as_video(), Some(&video));
}

#[test]
fn text_shapes_and_nested_lookup() {
    let v = json!({"outer": [{"title": {"runs": [{"text":"Привет "},{"text":"שלום"}]}}, {"title":{"simpleText":"second"}}]});
    assert_eq!(helpers::text(helpers::find(&v,"title").unwrap()), "Привет שלום");
    let mut all = Vec::new();
    helpers::find_all(&v, "title", &mut all);
    assert_eq!(all.len(), 2);
    assert_eq!(helpers::text(all[1]), "second");
    assert_eq!(helpers::text(&json!({"content":"plain"})), "plain");
    assert_eq!(helpers::opt_text(Some(&Value::Null)), None);
    assert_eq!(helpers::s(&v,"/outer/1/title/simpleText").as_deref(), Some("second"));
}

#[test]
fn thumbnail_selection_and_overflow() {
    let v = json!({"thumbnails":[{"width":120,"height":90,"url":"//example.org/small.jpg"},{"width":640,"height":360,"url":"//example.org/card.jpg"},{"width":u64::MAX,"height":u64::MAX,"url":"//example.org/large.jpg"}]});
    assert_eq!(helpers::best_thumb(&v).as_deref(), Some("https://example.org/card.jpg"));
    assert_eq!(helpers::small_thumb(&v).as_deref(), Some("https://example.org/small.jpg"));
    assert_eq!(helpers::best_thumb(&Value::Null), None);
}

#[test]
fn duration_and_relative_time_boundaries() {
    assert_eq!(helpers::parse_duration("1:02:03"), Some(3723));
    assert_eq!(helpers::format_duration(3723), "1:02:03");
    assert_eq!(helpers::parse_duration("18446744073709551615:01"), None);
    assert_eq!(helpers::parse_duration("1:x"), None);
    assert_eq!(helpers::parse_relative_time_at("3 days ago", 1_000_000), Some(740_800));
    assert_eq!(helpers::parse_relative_time_at("9223372036854775807 years ago", 0), None);
    assert_eq!(helpers::parse_relative_time_at("1 day ago", i64::MIN), None);
    assert!(helpers::relative_from_ts(i64::MIN).ends_with("years ago"));
}

#[test]
fn storyboard_bounds() {
    let mut s = Storyboard { url_template: "https://example.org/sheet$M.jpg".into(), count: 20, cols: 4, rows: 2, interval_ms: 1000, ..Default::default() };
    assert_eq!(s.frame_at(9.0,20.0), Some(("https://example.org/sheet1.jpg".into(),1,0)));
    assert_eq!(s.frame_at(999.0,20.0), Some(("https://example.org/sheet2.jpg".into(),3,0)));
    s.cols = 0;
    assert_eq!(s.frame_at(1.0,20.0), None);
    s.cols = u32::MAX;
    assert_eq!(s.frame_at(1.0,20.0), None);
}
