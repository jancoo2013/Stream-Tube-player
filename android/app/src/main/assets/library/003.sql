ALTER TABLE subscriptions ADD COLUMN last_failure_ms INTEGER;
CREATE INDEX collection_video ON collections(video_id);
CREATE INDEX feed_video ON feed(video_id);
