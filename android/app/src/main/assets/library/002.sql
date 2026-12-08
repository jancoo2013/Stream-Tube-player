ALTER TABLE subscriptions ADD COLUMN refreshed_ms INTEGER;
CREATE TABLE feed (channel_id TEXT NOT NULL REFERENCES subscriptions(id) ON DELETE CASCADE, video_id TEXT NOT NULL REFERENCES videos(id) ON DELETE CASCADE, ordinal INTEGER NOT NULL, PRIMARY KEY(channel_id,video_id));
CREATE TABLE segment_cache (video_id TEXT PRIMARY KEY NOT NULL, fetched_ms INTEGER NOT NULL, segments TEXT NOT NULL);
