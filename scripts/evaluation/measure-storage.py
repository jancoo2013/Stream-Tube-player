"""Measure the packaged schema with full automatic row budgets and explicit synthetic metadata."""
from pathlib import Path
import sqlite3
import tempfile

schema = Path(__file__).resolve().parents[2] / "android/app/src/main/assets/library"
with tempfile.TemporaryDirectory() as tmp:
    path = Path(tmp) / "sample.db"
    db = sqlite3.connect(path)
    db.execute("PRAGMA foreign_keys=ON")
    for migration in sorted(schema.glob("*.sql")):
        db.executescript(migration.read_text())
    db.commit()
    empty = path.stat().st_size
    for i in range(768 + 320):
        video = str(i).zfill(11)
        db.execute("""INSERT INTO videos(id,title,channel_name,channel_id,thumbnail,duration_s,published_ms,rec_text)
                   VALUES(?,?,?,?,?,?,?,?)""",
                   (video,"Пример заголовка видео " + str(i),"Example channel","UC"+"a"*22,
                    "https://i.ytimg.com/vi/"+video+"/hqdefault.jpg",360,1,"w" * 400))
        if i < 768:
            db.execute("""INSERT INTO rec_evidence(key,kind,video_id,stamp,active,media,covered,duration)
                        VALUES(?,'watch',?,1,90000,180000,180000,360000)""",(f"{i:036}",video))
        else:
            db.execute("INSERT INTO rec_cache VALUES(?,?,?)",(f"topic:example{i//30}",video,1))
    db.executemany("INSERT INTO rec_requests VALUES(?,1,1,0)",[(f"topic:q{i}",) for i in range(64)])
    db.commit()
    db.close()
    print(f"SQLite {sqlite3.sqlite_version}, empty {empty:,} bytes, filled {path.stat().st_size:,} bytes, "
          f"increment {path.stat().st_size-empty:,} bytes")
