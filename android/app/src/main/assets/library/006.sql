-- Destructive privacy migration: remove old per-event Google Takeout data.
DROP INDEX IF EXISTS rec_takeout_stamp;
DROP TABLE IF EXISTS rec_takeout;
CREATE TABLE rec_import_topics (
    topic TEXT PRIMARY KEY NOT NULL
        CHECK(length(topic) BETWEEN 1 AND 32 AND topic NOT GLOB '*[^a-z0-9_-]*'),
    recent REAL NOT NULL CHECK(recent >= 0 AND recent <= 4),
    long_term REAL NOT NULL CHECK(long_term >= 0 AND long_term <= 6)
) WITHOUT ROWID;
DELETE FROM rec_cache WHERE source GLOB 'import-*';
DELETE FROM rec_requests WHERE source GLOB 'import-*';
UPDATE videos SET rec_text=NULL,rec_language=NULL
    WHERE (rec_text IS NOT NULL OR rec_language IS NOT NULL)
    AND NOT EXISTS (SELECT 1 FROM rec_cache WHERE video_id=videos.id)
    AND NOT EXISTS (SELECT 1 FROM rec_evidence WHERE video_id=videos.id);
DELETE FROM videos WHERE
    NOT EXISTS (SELECT 1 FROM history WHERE video_id=videos.id)
    AND NOT EXISTS (SELECT 1 FROM collections WHERE video_id=videos.id)
    AND NOT EXISTS (SELECT 1 FROM feed WHERE video_id=videos.id)
    AND NOT EXISTS (SELECT 1 FROM rec_cache WHERE video_id=videos.id)
    AND NOT EXISTS (SELECT 1 FROM rec_evidence WHERE video_id=videos.id);
