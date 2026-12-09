"""Exercise the exact packaged migrations against a real, file-backed SQLite database."""
import sqlite3
import tempfile
import unittest
from pathlib import Path

SCHEMA = Path(__file__).resolve().parents[1] / "android/app/src/main/assets/library"


class SchemaTest(unittest.TestCase):
    def test_fresh_database_has_no_prepopulated_profile_or_library(self):
        with tempfile.TemporaryDirectory() as tmp:
            db = sqlite3.connect(Path(tmp) / "fresh.db")
            db.execute("PRAGMA foreign_keys=ON")
            for migration in sorted(SCHEMA.glob("*.sql")):
                db.executescript(migration.read_text())
            for table in ("videos", "history", "positions", "collections", "subscriptions",
                          "settings", "rec_evidence", "rec_cache", "rec_requests", "rec_exclusions", "rec_import_topics", "rec_topic_metadata", "rec_watch_sessions", "rec_import_watch", "rec_import_watch_key",
                          "rec_negative_feedback"):
                with self.subTest(table=table):
                    self.assertEqual(db.execute(f"SELECT COUNT(*) FROM {table}").fetchone(), (0,))
            db.close()

    def test_upgrade_reopen_and_constraints(self):
        with tempfile.TemporaryDirectory() as tmp:
            file = Path(tmp) / "library.db"
            db = sqlite3.connect(file)
            db.executescript((SCHEMA / "001.sql").read_text())
            video, channel = "a" * 11, "UC" + "b" * 22
            db.execute("INSERT INTO videos(id,title) VALUES(?,?)", (video, "Original"))
            db.execute("INSERT INTO history VALUES(?,?)", (video, 100))
            db.execute("INSERT INTO positions VALUES(?,?)", (video, 1200))
            for kind in ("favorite", "later"):
                db.execute("INSERT OR IGNORE INTO collections VALUES(?,?,?)", (kind, video, 1))
                db.execute("INSERT OR IGNORE INTO collections VALUES(?,?,?)", (kind, video, 2))
            db.execute("INSERT INTO subscriptions VALUES(?,?,?)", (channel, "Channel", None))
            settings = [("quality", "720"), ("rec.languages", "ru,en"),
                        ("rec.manualTopics", '[{"id":"politics","weight":0}]')]
            db.executemany("INSERT INTO settings VALUES(?,?)", settings)
            db.commit()
            db.close()
            db = sqlite3.connect(file)
            db.execute("PRAGMA foreign_keys=ON")
            db.executescript((SCHEMA / "002.sql").read_text())
            db.executescript((SCHEMA / "003.sql").read_text())
            db.executescript((SCHEMA / "004.sql").read_text())
            db.executescript((SCHEMA / "005.sql").read_text())
            self.assertEqual(db.execute("SELECT kind FROM rec_evidence ORDER BY kind").fetchall(),
                             [("favorite",), ("later",), ("legacy",), ("sub",)])
            self.assertEqual(db.execute("SELECT SUM(active),SUM(media),SUM(covered) FROM rec_evidence").fetchone(), (0, 0, 0))
            self.assertEqual(db.execute("SELECT last_failure_ms FROM subscriptions").fetchone(), (None,))
            self.assertEqual(db.execute("SELECT title FROM videos").fetchone(), ("Original",))
            self.assertEqual(db.execute("SELECT COUNT(*) FROM collections").fetchone(), (2,))
            self.assertEqual(db.execute("SELECT watched_ms FROM history").fetchone(), (100,))
            self.assertEqual(db.execute("SELECT position_ms FROM positions").fetchone(), (1200,))
            self.assertEqual(db.execute("SELECT id FROM subscriptions").fetchone(), (channel,))
            self.assertEqual(db.execute("SELECT name,value FROM settings ORDER BY name").fetchall(), settings)
            # Destroy the original per-event Takeout table as part of the privacy upgrade.
            db.execute("INSERT INTO rec_takeout VALUES(?,?,?,?,?,?)",
                       ("watch:secret0001:1", "WATCH", "secret0001", channel, 1, 2))
            db.executescript((SCHEMA / "006.sql").read_text())
            self.assertEqual(db.execute("SELECT COUNT(*) FROM rec_import_topics").fetchone(), (0,))
            self.assertIsNone(db.execute(
                "SELECT name FROM sqlite_master WHERE type='table' AND name='rec_takeout'").fetchone())
            db.execute("INSERT INTO rec_import_topics VALUES(?,?,?)", ("science", 1.5, 2.5))
            for bad in ("a" * 80, "my private search", "chess:secret-id"):
                with self.assertRaises(sqlite3.IntegrityError):
                    db.execute("INSERT INTO rec_import_topics VALUES(?,?,?)", (bad, 1, 1))
            self.assertEqual(db.execute("SELECT topic FROM rec_import_topics").fetchall(), [("science",)])
            db.execute("INSERT INTO feed VALUES(?,?,?)", (channel, video, 0))
            db.execute("DELETE FROM subscriptions")
            self.assertEqual(db.execute("SELECT COUNT(*) FROM feed").fetchone(), (0,))
            for bad in ("short", "bad.value!!"):
                with self.assertRaises(sqlite3.IntegrityError):
                    db.execute("INSERT INTO videos(id) VALUES(?)", (bad,))
            db.close()

    def test_topic_metadata_upgrade_preserves_library_and_cascades(self):
        with tempfile.TemporaryDirectory() as tmp:
            db = sqlite3.connect(Path(tmp) / "topic.db")
            db.execute("PRAGMA foreign_keys=ON")
            for migration in sorted(SCHEMA.glob("*.sql")):
                if migration.name < "007.sql":
                    db.executescript(migration.read_text())
            video = "a" * 11
            db.execute("INSERT INTO videos(id,title) VALUES(?,?)", (video, "Original"))
            db.execute("INSERT INTO history VALUES(?,?)", (video, 100))
            db.execute("INSERT INTO positions VALUES(?,?)", (video, 1200))
            # Exercise the exact v1.5 (schema 6) to v1.6 upgrade, including
            # existing settings, interests, collections and subscription data.
            channel = "UC" + "b" * 22
            db.execute("INSERT INTO subscriptions(id,name,avatar) VALUES(?,?,?)", (channel, "Channel", None))
            db.execute("INSERT INTO collections VALUES(?,?,?)", ("favorite", video, 10))
            db.execute("INSERT INTO collections VALUES(?,?,?)", ("later", video, 20))
            db.execute("INSERT INTO rec_import_topics VALUES(?,?,?)", ("science", 1.5, 2.5))
            db.executemany("INSERT INTO settings VALUES(?,?)", [
                ("rec.manualTopics", '[{"id":"science","weight":85}]'),
                ("rec.languages", "ru,en"), ("quality", "720")
            ])
            db.commit()
            db.close()
            db = sqlite3.connect(Path(tmp) / "topic.db")
            db.execute("PRAGMA foreign_keys=ON")
            preserved = ("history", "positions", "collections", "subscriptions", "settings", "rec_import_topics")
            before = {table: db.execute(f"SELECT * FROM {table} ORDER BY 1,2").fetchall() for table in preserved}
            db.executescript((SCHEMA / "007.sql").read_text())
            for table, expected in before.items():
                with self.subTest(table=table):
                    self.assertEqual(db.execute(f"SELECT * FROM {table} ORDER BY 1,2").fetchall(), expected)
            self.assertEqual(db.execute("PRAGMA foreign_key_check").fetchall(), [])
            self.assertEqual(db.execute("SELECT title FROM videos").fetchone(), ("Original",))
            self.assertEqual(db.execute("SELECT position_ms FROM positions").fetchone(), (1200,))
            self.assertEqual(db.execute("SELECT COUNT(*) FROM rec_topic_metadata").fetchone(), (0,))
            sql = "INSERT INTO rec_topic_metadata VALUES(?,?,?,?,?)"
            for row in (("b"*11,"Title","Description",1,0),
                        (video,"x"*241,"Description",1,0),
                        (video,"Title","x"*10001,1,0),
                        (video,"Title","Description",-1,0),
                        (video,"Title","Description",1,-1)):
                with self.assertRaises(sqlite3.IntegrityError):
                    db.execute(sql,row)
            db.execute(sql,(video,"Original","x"*10000,100,0))
            self.assertEqual(db.execute("SELECT length(description) FROM rec_topic_metadata").fetchone(), (10000,))
            db.execute("DELETE FROM videos WHERE id=?", (video,))
            self.assertEqual(db.execute("SELECT COUNT(*) FROM rec_topic_metadata").fetchone(), (0,))
            db.close()

    def test_repeat_watch_migration_preserves_history_and_only_counts_confirmed_visits(self):
        db = sqlite3.connect(":memory:")
        db.execute("PRAGMA foreign_keys=ON")
        for migration in sorted(SCHEMA.glob("*.sql")):
            if migration.name < "008.sql":
                db.executescript(migration.read_text())
        ids = ["a"*11, "b"*11, "c"*11, "d"*11]
        for video in ids:
            db.execute("INSERT INTO videos(id,title) VALUES(?,?)", (video, "Video"))
        for video in ids[:3]:
            db.execute("INSERT INTO history(video_id,watched_ms) VALUES(?,?)", (video, 100))
            db.execute("INSERT INTO positions VALUES(?,?)", (video, 1200))
        for video, key, active, covered in [
            (ids[0],"a1",5000,5000), (ids[0],"a2",6000,6000), (ids[0],"a3",7000,7000),
            (ids[1],"b1",5000,5000), (ids[1],"b2",5000,4999),
            (ids[2],"c1",4999,5000), (ids[3],"d1",6000,6000)
        ]:
            db.execute("""INSERT INTO rec_evidence(key,kind,video_id,stamp,active,media,covered,duration)
                          VALUES(?,'watch',?,100,?,?,?,300000)""",
                       (key,video,active,covered,covered))
        db.executescript((SCHEMA / "008.sql").read_text())
        self.assertEqual(db.execute("SELECT video_id,visit_key FROM rec_watch_sessions ORDER BY 1,2").fetchall(),
                         [(ids[0],"a1"), (ids[0],"a2"), (ids[1],"b1")])
        self.assertEqual(db.execute("SELECT count(*) FROM history").fetchone(), (3,))
        self.assertEqual(db.execute("SELECT count(*) FROM positions").fetchone(), (3,))
        db.execute("""INSERT INTO history(video_id,watched_ms) VALUES(?,?)
                      ON CONFLICT(video_id) DO UPDATE SET watched_ms=excluded.watched_ms""", (ids[0],200))
        self.assertEqual(db.execute("SELECT count(*) FROM rec_watch_sessions WHERE video_id=?", (ids[0],)).fetchone(), (2,))
        db.execute("DELETE FROM history WHERE video_id=?", (ids[0],))
        self.assertEqual(db.execute("SELECT count(*) FROM rec_watch_sessions WHERE video_id=?", (ids[0],)).fetchone(), (0,))
        self.assertEqual(db.execute("PRAGMA foreign_key_check").fetchall(), [])
        db.close()


    def test_import_watch_index_migration_preserves_existing_library(self):
        db = sqlite3.connect(":memory:")
        db.execute("PRAGMA foreign_keys=ON")
        for migration in sorted(SCHEMA.glob("*.sql")):
            if migration.name < "009.sql":
                db.executescript(migration.read_text())
        video = "a" * 11
        db.execute("INSERT INTO videos(id,title) VALUES(?,?)", (video, "Original"))
        db.execute("INSERT INTO history VALUES(?,?)", (video, 100))
        db.execute("INSERT INTO rec_import_topics VALUES(?,?,?)", ("science", 1, 2))
        db.executescript((SCHEMA / "009.sql").read_text())
        self.assertEqual(db.execute("SELECT * FROM history").fetchall(), [(video, 100)])
        self.assertEqual(db.execute("SELECT topic FROM rec_import_topics").fetchall(), [("science",)])
        self.assertEqual(db.execute("SELECT count(*) FROM rec_import_watch").fetchone(), (0,))
        db.execute("INSERT INTO rec_import_watch_key VALUES(1,?)", (bytes(60),))
        db.execute("INSERT INTO rec_import_watch VALUES(?)", ("a" * 32,))
        for invalid in (video, "g" * 32, "a" * 33):
            with self.assertRaises(sqlite3.IntegrityError):
                db.execute("INSERT INTO rec_import_watch VALUES(?)", (invalid,))
        with self.assertRaises(sqlite3.IntegrityError):
            db.execute("INSERT INTO rec_import_watch_key VALUES(2,?)", (bytes(60),))
        db.close()


    def test_viewing_calibration_upgrade_preserves_history_and_imported_privacy_index(self):
        migrations = sorted(SCHEMA.glob("*.sql"))
        for version in (6, 7, 8, 9):
            with self.subTest(version=version), tempfile.TemporaryDirectory() as tmp:
                path = Path(tmp) / "calibration.db"
                db = sqlite3.connect(path)
                db.execute("PRAGMA foreign_keys=ON")
                for migration in migrations[:version]:
                    db.executescript(migration.read_text())
                video = "a" * 11
                fingerprint = "c" * 32
                envelope = bytes(range(60))
                db.execute("INSERT INTO videos(id,title) VALUES(?,?)", (video, "Original"))
                db.execute("INSERT INTO history VALUES(?,?)", (video, 100))
                db.execute("INSERT INTO positions VALUES(?,?)", (video, 1200))
                db.execute("INSERT INTO settings VALUES('rec.languages','ru,en')")
                db.execute("INSERT INTO rec_import_topics VALUES('science',1,2)")
                for key in ("legacy-first", "legacy-second"):
                    db.execute("""INSERT INTO rec_evidence(key,kind,video_id,stamp,active,covered,duration)
                                  VALUES(?,'watch',?,100,150000,150000,300000)""", (key, video))
                    if version >= 8:
                        db.execute("INSERT INTO rec_watch_sessions VALUES(?,?)", (video, key))
                if version >= 9:
                    db.execute("INSERT INTO rec_import_watch VALUES(?)", (fingerprint,))
                    db.execute("INSERT INTO rec_import_watch_key VALUES(1,?)", (envelope,))
                for migration in migrations[version:]:
                    db.executescript(migration.read_text())
                db.close()
                db = sqlite3.connect(path)
                db.execute("PRAGMA foreign_keys=ON")
                self.assertEqual(db.execute("SELECT * FROM history").fetchall(), [(video, 100)])
                self.assertEqual(db.execute("SELECT * FROM positions").fetchall(), [(video, 1200)])
                self.assertEqual(db.execute("SELECT * FROM settings").fetchall(), [("rec.languages", "ru,en")])
                self.assertEqual(db.execute("SELECT topic FROM rec_import_topics").fetchall(), [("science",)])
                self.assertEqual(db.execute("SELECT * FROM rec_import_watch").fetchall(),
                                 [(fingerprint,)] if version >= 9 else [])
                self.assertEqual(db.execute("SELECT * FROM rec_import_watch_key").fetchall(),
                                 [(1, envelope)] if version >= 9 else [])
                self.assertEqual(db.execute("SELECT viewing_calibrated,covered FROM rec_evidence").fetchall(),
                                 [(0, 150000), (0, 150000)])
                confirmed = "SELECT COUNT(*) FROM rec_watch_sessions WHERE viewing_calibrated=1"
                self.assertEqual(db.execute(confirmed).fetchone(), (0,))
                self.assertEqual(db.execute("SELECT COUNT(*) FROM rec_watch_sessions").fetchone(), (2,))
                for key in ("calibrated-first", "calibrated-first", "calibrated-second"):
                    db.execute("INSERT OR IGNORE INTO rec_watch_sessions VALUES(?,?,1)", (video, key))
                self.assertEqual(db.execute(confirmed).fetchone(), (2,))
                self.assertEqual(db.execute("PRAGMA foreign_key_check").fetchall(), [])
                db.close()


    def test_negative_feedback_upgrade_and_scoped_undo(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "negative.db"
            db = sqlite3.connect(path)
            db.execute("PRAGMA foreign_keys=ON")
            for migration in sorted(SCHEMA.glob("*.sql"))[:10]:
                db.executescript(migration.read_text())
            first, second = "a" * 11, "b" * 11
            db.executemany("INSERT INTO rec_exclusions VALUES(?,?,?)",
                           [("video", first, "Old video"), ("channel", first, "Different exclusion")])
            db.executescript((SCHEMA / "011.sql").read_text())
            self.assertEqual(db.execute("SELECT count(*) FROM rec_exclusions").fetchone(), (2,))
            self.assertEqual(db.execute("SELECT count(*) FROM rec_negative_feedback").fetchone(), (0,))
            db.execute("INSERT INTO rec_exclusions VALUES('video',?,?)", (second, "Second video"))
            sql = "INSERT INTO rec_negative_feedback(video_id,title,stamp) VALUES(?,?,?)"
            db.executemany(sql, [(first, "Quantum interference experiments", 100),
                                (second, "Quantum interference experiments", 200)])
            with self.assertRaises(sqlite3.IntegrityError):
                db.execute(sql, (first, "Duplicate", 300))
            with self.assertRaises(sqlite3.IntegrityError):
                db.execute(sql, ("c" * 11, "Missing exclusion", 100))
            db.commit()
            db.close()
            db = sqlite3.connect(path)
            db.execute("PRAGMA foreign_keys=ON")
            self.assertEqual(db.execute("SELECT video_id,stamp FROM rec_negative_feedback ORDER BY stamp").fetchall(),
                             [(first, 100), (second, 200)])
            db.execute("DELETE FROM rec_exclusions WHERE kind='video' AND id=?", (first,))
            db.execute("DELETE FROM rec_exclusions WHERE kind='video' AND id=?", (first,))
            self.assertEqual(db.execute("SELECT video_id FROM rec_negative_feedback").fetchall(), [(second,)])
            self.assertEqual(db.execute("SELECT kind,id FROM rec_exclusions ORDER BY kind").fetchall(),
                             [("channel", first), ("video", second)])
            self.assertEqual(db.execute("PRAGMA foreign_key_check").fetchall(), [])
            db.close()


if __name__ == "__main__":
    unittest.main()
