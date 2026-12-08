CREATE TABLE rec_takeout (
    event_key TEXT PRIMARY KEY NOT NULL,
    kind TEXT NOT NULL CHECK(kind IN ('SUBSCRIPTION','WATCH','SEARCH','LIKE','SAVED')),
    video TEXT,
    channel TEXT,
    stamp INTEGER,
    topics INTEGER NOT NULL CHECK(topics >= 0)
) WITHOUT ROWID;
CREATE INDEX rec_takeout_stamp ON rec_takeout(stamp DESC);
