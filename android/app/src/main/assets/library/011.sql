CREATE TABLE rec_negative_feedback (
    video_id TEXT NOT NULL PRIMARY KEY,
    kind TEXT NOT NULL DEFAULT 'video' CHECK(kind='video'),
    title TEXT NOT NULL CHECK(length(title) BETWEEN 1 AND 240),
    stamp INTEGER NOT NULL CHECK(stamp>=0),
    FOREIGN KEY(kind,video_id) REFERENCES rec_exclusions(kind,id) ON DELETE CASCADE
);
CREATE INDEX rec_negative_feedback_time ON rec_negative_feedback(stamp DESC,video_id);
