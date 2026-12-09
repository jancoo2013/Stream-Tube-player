ALTER TABLE rec_evidence ADD COLUMN viewing_calibrated INTEGER NOT NULL DEFAULT 0;
ALTER TABLE rec_watch_sessions ADD COLUMN viewing_calibrated INTEGER NOT NULL DEFAULT 0;
