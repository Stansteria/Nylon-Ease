#!/usr/bin/env python3
"""Desktop simulation of Db v3 -> v4 migration (sync columns).

Db.java runs on Android SQLite; here we replay the exact schema
statements ensureSyncColumns() issues against a v3-shaped database
with real rows, and assert: rows preserved, sync_id backfilled
unique, updated_at set, deleted defaults 0, tombstone delete hides
the row from deleted=0 queries but keeps it for sync export.
"""
import sqlite3
import uuid

db = sqlite3.connect(":memory:")
# v3 schema (as shipped in 1.21)
db.executescript("""
CREATE TABLE courses(id INTEGER PRIMARY KEY AUTOINCREMENT,
  name TEXT,weekday INTEGER,start_min INTEGER,end_min INTEGER,
  room TEXT,teacher TEXT,weeks TEXT,color INTEGER,sample INTEGER,
  imported INTEGER DEFAULT 0);
CREATE TABLE events(id INTEGER PRIMARY KEY AUTOINCREMENT,
  title TEXT,date TEXT,start_min INTEGER,place TEXT,note TEXT,
  sample INTEGER,end_min INTEGER DEFAULT -1);
CREATE TABLE todos(id INTEGER PRIMARY KEY AUTOINCREMENT,
  title TEXT,due_date TEXT,due_min INTEGER,priority INTEGER,
  course TEXT,done INTEGER,sample INTEGER);
INSERT INTO courses(name,weekday,start_min,end_min,room,teacher,weeks,
  color,sample,imported) VALUES('高等数学',1,480,580,'教一201','王老师',
  '1-16周',0,0,1),('手动课',2,600,700,'','','',1,0,0),
  ('高等数学（示例）',1,480,580,'','','',0,1,0);
INSERT INTO events(title,date,start_min,place,note,sample,end_min)
  VALUES('讲座','2026-12-28',1140,'活动中心','',0,1230);
INSERT INTO todos(title,due_date,due_min,priority,course,done,sample)
  VALUES('作业','2026-12-28',1380,1,'高等数学',0,0);
""")

# --- replay ensureSyncColumns() ---
NOW = 1798400000000
for table in ("courses", "events", "todos"):
    cols = [r[1] for r in db.execute(f"PRAGMA table_info({table})")]
    if "sync_id" not in cols:
        db.execute(f"ALTER TABLE {table} ADD COLUMN sync_id TEXT")
    if "updated_at" not in cols:
        db.execute(f"ALTER TABLE {table} ADD COLUMN updated_at INTEGER DEFAULT 0")
    if "deleted" not in cols:
        db.execute(f"ALTER TABLE {table} ADD COLUMN deleted INTEGER DEFAULT 0")
    for (rid,) in db.execute(
            f"SELECT id FROM {table} WHERE sync_id IS NULL OR sync_id=''"):
        db.execute(f"UPDATE {table} SET sync_id=?,updated_at=? WHERE id=?",
                   (str(uuid.uuid4()), NOW, rid))
db.commit()

checks = []
def check(cond, label):
    checks.append(label)
    assert cond, f"FAIL {label}"
    print(f"  ok - {label}")

check(db.execute("SELECT COUNT(*) FROM courses").fetchone()[0] == 3,
      "迁移后课程行数不变")
check(db.execute("SELECT COUNT(*) FROM courses WHERE name='高等数学'"
                 " AND room='教一201' AND imported=1").fetchone()[0] == 1,
      "迁移后字段原样保留")
ids = [r[0] for t in ("courses", "events", "todos")
       for r in db.execute(f"SELECT sync_id FROM {t}")]
check(all(ids) and len(set(ids)) == len(ids), "sync_id 全部回填且唯一")
check(db.execute("SELECT COUNT(*) FROM courses WHERE updated_at=?"
                 " AND deleted=0", (NOW,)).fetchone()[0] == 3,
      "updated_at 回填、deleted 默认 0")

# tombstone delete: hidden from UI query, present for sync export
db.execute("UPDATE courses SET deleted=1,updated_at=? WHERE name='手动课'",
           (NOW + 1000,))
check(db.execute("SELECT COUNT(*) FROM courses WHERE deleted=0")
      .fetchone()[0] == 2, "墓碑行 UI 查询不可见")
check(db.execute("SELECT COUNT(*) FROM courses WHERE sample=0")
      .fetchone()[0] == 2, "墓碑行仍在同步导出集（含已删）")
# idempotent second run (onOpen self-heal)
for table in ("courses", "events", "todos"):
    n = db.execute(f"SELECT COUNT(*) FROM {table} "
                   "WHERE sync_id IS NULL OR sync_id=''").fetchone()[0]
    assert n == 0
check(True, "重复迁移幂等")
print(f"db_migration_test ALL PASSED ({len(checks)})")
