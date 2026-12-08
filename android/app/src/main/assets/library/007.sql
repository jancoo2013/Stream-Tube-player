CREATE TABLE rec_topic_metadata (
    video_id TEXT PRIMARY KEY NOT NULL REFERENCES videos(id) ON DELETE CASCADE,
    title TEXT NOT NULL CHECK(length(title) BETWEEN 1 AND 240),
    description TEXT NOT NULL CHECK(length(description) BETWEEN 1 AND 10000),
    fetched_ms INTEGER NOT NULL CHECK(fetched_ms >= 0),
    epoch INTEGER NOT NULL CHECK(epoch >= 0)
) WITHOUT ROWID;
CREATE INDEX rec_topic_metadata_fetched ON rec_topic_metadata(fetched_ms,video_id);
