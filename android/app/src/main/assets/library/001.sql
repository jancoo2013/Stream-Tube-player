CREATE TABLE videos (id TEXT PRIMARY KEY NOT NULL CHECK(length(id)=11 AND id NOT GLOB '*[^A-Za-z0-9_-]*'), title TEXT, channel_name TEXT, channel_id TEXT, thumbnail TEXT, duration_s INTEGER, views INTEGER, published TEXT, published_ms INTEGER);
CREATE TABLE history (video_id TEXT PRIMARY KEY NOT NULL REFERENCES videos(id) ON DELETE CASCADE, watched_ms INTEGER NOT NULL);
CREATE INDEX history_recent ON history(watched_ms DESC);
CREATE TABLE positions (video_id TEXT PRIMARY KEY NOT NULL REFERENCES videos(id) ON DELETE CASCADE, position_ms INTEGER NOT NULL CHECK(position_ms >= 0));
CREATE TABLE collections (kind TEXT NOT NULL CHECK(kind IN ('favorite','later')), video_id TEXT NOT NULL REFERENCES videos(id) ON DELETE CASCADE, added_ms INTEGER NOT NULL, PRIMARY KEY(kind,video_id));
CREATE TABLE subscriptions (id TEXT PRIMARY KEY NOT NULL CHECK(length(id)=24 AND substr(id,1,2)='UC' AND id NOT GLOB '*[^A-Za-z0-9_-]*'), name TEXT, avatar TEXT);
CREATE TABLE settings (name TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL);
