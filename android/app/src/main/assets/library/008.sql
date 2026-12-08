CREATE TABLE rec_watch_sessions (video_id TEXT NOT NULL REFERENCES history(video_id) ON DELETE CASCADE, visit_key TEXT NOT NULL, PRIMARY KEY(video_id,visit_key));
INSERT INTO rec_watch_sessions(video_id,visit_key)
SELECT e.video_id,e.key FROM rec_evidence e JOIN history h ON h.video_id=e.video_id
WHERE e.kind='watch' AND e.active>=5000 AND e.covered>=5000 AND e.key IN
 (SELECT e2.key FROM rec_evidence e2 WHERE e2.video_id=e.video_id AND e2.kind='watch' AND e2.active>=5000 AND e2.covered>=5000 ORDER BY e2.stamp,e2.key LIMIT 2);
