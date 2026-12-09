CREATE TABLE rec_import_watch_key (
    slot INTEGER PRIMARY KEY CHECK(slot=1),
    envelope BLOB NOT NULL CHECK(typeof(envelope)='blob' AND length(envelope)=60)
);
CREATE TABLE rec_import_watch (
    fingerprint TEXT PRIMARY KEY NOT NULL CHECK(length(fingerprint)=32 AND fingerprint NOT GLOB '*[^0-9a-f]*')
) WITHOUT ROWID;
