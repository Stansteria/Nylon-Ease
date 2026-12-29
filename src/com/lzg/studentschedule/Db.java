package com.lzg.studentschedule;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.UUID;

/**
 * Local SQLite storage for courses / events / todos.
 * v4 (1.22 beta): every row carries sync_id (stable UUID),
 * updated_at (ms) and deleted (tombstone) for account sync with
 * the web version — same record-level merge semantics as
 * shared/merge.js (newer updatedAt wins, tombstones propagate,
 * sample rows never sync). Deletes of real rows write tombstones
 * instead of physical deletes so a stale copy on another device
 * cannot resurrect them.
 */
public final class Db extends SQLiteOpenHelper {
    private static Db instance;

    /** Server-clock offset (ms) for updated_at stamps: a skewed
     *  phone clock must not make fresh edits lose to older data
     *  from another device. Sync updates it from serverTime. */
    private static volatile long clockOffsetMs;

    public static void setClockOffsetMs(long offset) {
        if (Math.abs(offset) < 7L * 86400000L) clockOffsetMs = offset;
    }

    public static long now() {
        return System.currentTimeMillis() + clockOffsetMs;
    }

    public static synchronized Db get(Context ctx) {
        if (instance == null) instance = new Db(ctx.getApplicationContext());
        return instance;
    }

    private Db(Context ctx) { super(ctx, "student_schedule.db", null, 4); }

    public static final class Course {
        public long id;
        public String name = "";
        public int weekday;          // 1=Mon .. 7=Sun
        public int startMin;         // minutes from midnight
        public int endMin;
        public String room = "";
        public String teacher = "";
        public String weeks = "";    // e.g. 1-16周 / 单周
        public int colorIndex;
        public boolean sample;
        public boolean imported; // from image import, replaced on re-import
        public String syncId = "";
        public long updatedAt;
        public boolean deleted;
    }

    public static final class Event {
        public long id;
        public String title = "";
        public String date = "";     // yyyy-MM-dd
        public int startMin = -1;    // -1 = all day
        public int endMin = -1;      // -1 = no explicit end
        public String place = "";
        public String note = "";
        public boolean sample;
        public String syncId = "";
        public long updatedAt;
        public boolean deleted;
    }

    public static final class Todo {
        public long id;
        public String title = "";
        public String dueDate = "";  // yyyy-MM-dd, may be empty
        public int dueMin = -1;
        public int priority;         // 0 normal, 1 important
        public String courseName = "";
        public boolean done;
        public boolean sample;
        public String syncId = "";
        public long updatedAt;
        public boolean deleted;
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE courses(id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "name TEXT,weekday INTEGER,start_min INTEGER,end_min INTEGER,"
                + "room TEXT,teacher TEXT,weeks TEXT,color INTEGER,sample INTEGER,"
                + "imported INTEGER DEFAULT 0,"
                + "sync_id TEXT,updated_at INTEGER DEFAULT 0,deleted INTEGER DEFAULT 0)");
        db.execSQL("CREATE TABLE events(id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "title TEXT,date TEXT,start_min INTEGER,place TEXT,note TEXT,sample INTEGER,"
                + "end_min INTEGER DEFAULT -1,"
                + "sync_id TEXT,updated_at INTEGER DEFAULT 0,deleted INTEGER DEFAULT 0)");
        db.execSQL("CREATE TABLE todos(id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "title TEXT,due_date TEXT,due_min INTEGER,priority INTEGER,"
                + "course TEXT,done INTEGER,sample INTEGER,"
                + "sync_id TEXT,updated_at INTEGER DEFAULT 0,deleted INTEGER DEFAULT 0)");
        seed(db);
    }

    @Override public void onUpgrade(SQLiteDatabase db, int o, int n) {
        if (o < 4) ensureSyncColumns(db);
        if (o < 3) {
            // v1.21(beta): track image-imported courses so a new
            // import replaces the old timetable. Existing rows get
            // 2 (legacy: source unknown, treated as imported so the
            // first re-import still clears the old timetable);
            // manually added courses from now on get 0 and survive.
            try {
                db.execSQL("ALTER TABLE courses ADD COLUMN imported"
                        + " INTEGER DEFAULT 2");
            } catch (Exception ignored) { /* column already there */ }
        }
        if (o < 2) {
            // v0.3: events gain an explicit end time.
            try {
                db.execSQL("ALTER TABLE events ADD COLUMN end_min INTEGER DEFAULT -1");
            } catch (Exception ignored) { /* column already there */ }
        }
    }

    @Override public void onOpen(SQLiteDatabase db) {
        super.onOpen(db);
        // Self-heal: 1.21(beta) code 42 created fresh databases at
        // version 3 WITHOUT the imported column (onCreate missed it),
        // so saveCourse threw "no column named imported" and imports
        // failed entirely. Those devices are already at v3 and will
        // never re-run onUpgrade, so check on every open.
        ensureImportedColumn(db);
        ensureSyncColumns(db);
    }

    private static void ensureImportedColumn(SQLiteDatabase db) {
        Cursor c = db.rawQuery("PRAGMA table_info(courses)", null);
        boolean has = false;
        while (c.moveToNext()) {
            if ("imported".equals(c.getString(1))) { has = true; break; }
        }
        c.close();
        if (!has) {
            // DEFAULT 2 = legacy rows, cleared on first re-import.
            db.execSQL("ALTER TABLE courses ADD COLUMN imported"
                    + " INTEGER DEFAULT 2");
        }
    }

    /**
     * v4 sync columns, added idempotently (onUpgrade + onOpen
     * self-heal, same pattern as imported). Existing rows get a
     * fresh UUID and updated_at = migration time: on first login
     * they upload as-is (cloud empty) or merge record-by-record
     * (cloud has data) — nothing is overwritten wholesale.
     */
    private static void ensureSyncColumns(SQLiteDatabase db) {
        for (String table : new String[]{"courses", "events", "todos"}) {
            java.util.Set<String> cols = new java.util.HashSet<>();
            Cursor c = db.rawQuery("PRAGMA table_info(" + table + ")", null);
            while (c.moveToNext()) cols.add(c.getString(1));
            c.close();
            if (!cols.contains("sync_id")) {
                db.execSQL("ALTER TABLE " + table + " ADD COLUMN sync_id TEXT");
            }
            if (!cols.contains("updated_at")) {
                db.execSQL("ALTER TABLE " + table
                        + " ADD COLUMN updated_at INTEGER DEFAULT 0");
            }
            if (!cols.contains("deleted")) {
                db.execSQL("ALTER TABLE " + table
                        + " ADD COLUMN deleted INTEGER DEFAULT 0");
            }
            // Backfill rows that have no sync id yet.
            Cursor r = db.rawQuery("SELECT id FROM " + table
                    + " WHERE sync_id IS NULL OR sync_id=''", null);
            long now = System.currentTimeMillis();
            while (r.moveToNext()) {
                ContentValues v = new ContentValues();
                v.put("sync_id", UUID.randomUUID().toString());
                v.put("updated_at", now);
                db.update(table, v, "id=?",
                        new String[]{String.valueOf(r.getLong(0))});
            }
            r.close();
        }
    }

    private void seed(SQLiteDatabase db) {
        // Sample data relative to "today" so the home page looks alive on
        // first launch. Clearly marked 示例 and removable in one tap.
        Calendar cal = Calendar.getInstance();
        int todayWd = weekdayOf(cal);
        String today = fmtDate(cal);
        cal.add(Calendar.DAY_OF_YEAR, 1);
        String tomorrow = fmtDate(cal);

        insertCourse(db, "高等数学（示例）", todayWd, 8 * 60, 9 * 60 + 40,
                "教学一楼 201", "王老师", "1-16周", 0, true);
        insertCourse(db, "大学英语（示例）", todayWd, 10 * 60, 11 * 60 + 40,
                "外语楼 305", "李老师", "1-16周", 2, true);
        insertCourse(db, "数据结构（示例）", todayWd % 7 + 1, 14 * 60, 15 * 60 + 40,
                "实验楼 402", "张老师", "1-14周", 1, true);
        insertCourse(db, "体育（示例）", (todayWd + 1) % 7 + 1, 16 * 60, 17 * 60 + 40,
                "体育馆", "", "1-16周", 3, true);

        ContentValues e = new ContentValues();
        e.put("title", "社团招新宣讲（示例）"); e.put("date", tomorrow);
        e.put("start_min", 19 * 60); e.put("end_min", 20 * 60 + 30);
        e.put("place", "学生活动中心");
        e.put("note", ""); e.put("sample", 1);
        db.insert("events", null, e);

        ContentValues t = new ContentValues();
        t.put("title", "完成高数习题册 P41-P45（示例）"); t.put("due_date", today);
        t.put("due_min", 23 * 60); t.put("priority", 1);
        t.put("course", "高等数学"); t.put("done", 0); t.put("sample", 1);
        db.insert("todos", null, t);
        t.clear();
        t.put("title", "预习数据结构第三章（示例）"); t.put("due_date", tomorrow);
        t.put("due_min", -1); t.put("priority", 0);
        t.put("course", "数据结构"); t.put("done", 0); t.put("sample", 1);
        db.insert("todos", null, t);
    }

    private long insertCourse(SQLiteDatabase db, String name, int wd, int s, int en,
                              String room, String teacher, String weeks, int color,
                              boolean sample) {
        ContentValues v = new ContentValues();
        v.put("name", name); v.put("weekday", wd); v.put("start_min", s);
        v.put("end_min", en); v.put("room", room); v.put("teacher", teacher);
        v.put("weeks", weeks); v.put("color", color); v.put("sample", sample ? 1 : 0);
        return db.insert("courses", null, v);
    }

    // ---- helpers ----
    public static int weekdayOf(Calendar cal) {
        int d = cal.get(Calendar.DAY_OF_WEEK); // Sun=1..Sat=7
        return d == Calendar.SUNDAY ? 7 : d - 1;
    }

    public static String fmtDate(Calendar cal) {
        return String.format("%04d-%02d-%02d", cal.get(Calendar.YEAR),
                cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH));
    }

    public static String fmtMin(int min) {
        if (min < 0) return "";
        return String.format("%02d:%02d", min / 60, min % 60);
    }

    // ---- courses ----
    public List<Course> courses() { return queryCourses(false); }

    /** All non-sample courses incl. tombstones (sync export). */
    public List<Course> coursesForSync() { return queryCourses(true); }

    private List<Course> queryCourses(boolean forSync) {
        List<Course> out = new ArrayList<>();
        Cursor c = getReadableDatabase().query("courses", null,
                forSync ? "sample=0" : "deleted=0", null, null, null,
                "weekday ASC, start_min ASC");
        while (c.moveToNext()) {
            Course x = new Course();
            x.id = c.getLong(0); x.name = str(c, 1); x.weekday = c.getInt(2);
            x.startMin = c.getInt(3); x.endMin = c.getInt(4); x.room = str(c, 5);
            x.teacher = str(c, 6); x.weeks = str(c, 7); x.colorIndex = c.getInt(8);
            x.sample = c.getInt(9) == 1;
            x.imported = c.getInt(c.getColumnIndexOrThrow("imported")) != 0;
            readSync(c, x);
            out.add(x);
        }
        c.close();
        return out;
    }

    private static void readSync(Cursor c, Course x) {
        x.syncId = str(c, c.getColumnIndexOrThrow("sync_id"));
        x.updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at"));
        x.deleted = c.getInt(c.getColumnIndexOrThrow("deleted")) != 0;
    }
    private static void readSync(Cursor c, Event x) {
        x.syncId = str(c, c.getColumnIndexOrThrow("sync_id"));
        x.updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at"));
        x.deleted = c.getInt(c.getColumnIndexOrThrow("deleted")) != 0;
    }
    private static void readSync(Cursor c, Todo x) {
        x.syncId = str(c, c.getColumnIndexOrThrow("sync_id"));
        x.updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at"));
        x.deleted = c.getInt(c.getColumnIndexOrThrow("deleted")) != 0;
    }

    private static void putSync(ContentValues v, String syncId,
                                long updatedAt, boolean deleted) {
        v.put("sync_id", syncId == null || syncId.isEmpty()
                ? UUID.randomUUID().toString() : syncId);
        v.put("updated_at", updatedAt);
        v.put("deleted", deleted ? 1 : 0);
    }

    /** Tombstone delete (sample rows are physically removed). */
    private void tombstone(String table, long id) {
        SQLiteDatabase db = getWritableDatabase();
        Cursor c = db.query(table, new String[]{"sample"}, "id=?",
                new String[]{String.valueOf(id)}, null, null, null);
        boolean sample = c.moveToFirst() && c.getInt(0) == 1;
        c.close();
        if (sample) {
            db.delete(table, "id=?", new String[]{String.valueOf(id)});
        } else {
            ContentValues v = new ContentValues();
            v.put("deleted", 1);
            v.put("updated_at", now());
            db.update(table, v, "id=?", new String[]{String.valueOf(id)});
        }
    }

    public List<Course> coursesOnWeekday(int wd) {
        List<Course> out = new ArrayList<>();
        for (Course c : courses()) if (c.weekday == wd) out.add(c);
        return out;
    }

    public long saveCourse(Course x) {
        x.updatedAt = now();
        x.deleted = false;
        if (x.syncId == null || x.syncId.isEmpty()) {
            x.syncId = UUID.randomUUID().toString();
        }
        ContentValues v = courseValues(x);
        if (x.id > 0) {
            getWritableDatabase().update("courses", v, "id=?",
                    new String[]{String.valueOf(x.id)});
            return x.id;
        }
        return getWritableDatabase().insert("courses", null, v);
    }

    public void deleteCourse(long id) { tombstone("courses", id); }

    // ---- events ----
    public List<Event> events() { return queryEvents(false); }
    public List<Event> eventsForSync() { return queryEvents(true); }

    private List<Event> queryEvents(boolean forSync) {
        List<Event> out = new ArrayList<>();
        Cursor c = getReadableDatabase().query("events", null,
                forSync ? "sample=0" : "deleted=0", null, null, null,
                "date ASC, start_min ASC");
        while (c.moveToNext()) {
            Event x = new Event();
            x.id = c.getLong(0); x.title = str(c, 1); x.date = str(c, 2);
            x.startMin = c.getInt(3); x.place = str(c, 4); x.note = str(c, 5);
            x.sample = c.getInt(6) == 1;
            x.endMin = c.getInt(c.getColumnIndexOrThrow("end_min"));
            readSync(c, x);
            out.add(x);
        }
        c.close();
        return out;
    }

    public long saveEvent(Event x) {
        x.updatedAt = now();
        x.deleted = false;
        if (x.syncId == null || x.syncId.isEmpty()) {
            x.syncId = UUID.randomUUID().toString();
        }
        ContentValues v = eventValues(x);
        if (x.id > 0) {
            getWritableDatabase().update("events", v, "id=?",
                    new String[]{String.valueOf(x.id)});
            return x.id;
        }
        return getWritableDatabase().insert("events", null, v);
    }

    public void deleteEvent(long id) { tombstone("events", id); }

    private static ContentValues eventValues(Event x) {
        ContentValues v = new ContentValues();
        v.put("title", x.title); v.put("date", x.date);
        v.put("start_min", x.startMin); v.put("end_min", x.endMin);
        v.put("place", x.place); v.put("note", x.note);
        v.put("sample", x.sample ? 1 : 0);
        putSync(v, x.syncId, x.updatedAt, x.deleted);
        return v;
    }

    // ---- todos ----
    public List<Todo> todos() { return queryTodos(false); }
    public List<Todo> todosForSync() { return queryTodos(true); }

    private List<Todo> queryTodos(boolean forSync) {
        List<Todo> out = new ArrayList<>();
        Cursor c = getReadableDatabase().query("todos", null,
                forSync ? "sample=0" : "deleted=0", null, null, null,
                "done ASC, (due_date='') ASC, due_date ASC, due_min ASC, priority DESC, id ASC");
        while (c.moveToNext()) {
            Todo x = new Todo();
            x.id = c.getLong(0); x.title = str(c, 1); x.dueDate = str(c, 2);
            x.dueMin = c.getInt(3); x.priority = c.getInt(4); x.courseName = str(c, 5);
            x.done = c.getInt(6) == 1; x.sample = c.getInt(7) == 1;
            readSync(c, x);
            out.add(x);
        }
        c.close();
        return out;
    }

    public long saveTodo(Todo x) {
        x.updatedAt = now();
        x.deleted = false;
        if (x.syncId == null || x.syncId.isEmpty()) {
            x.syncId = UUID.randomUUID().toString();
        }
        ContentValues v = todoValues(x);
        if (x.id > 0) {
            getWritableDatabase().update("todos", v, "id=?",
                    new String[]{String.valueOf(x.id)});
            return x.id;
        }
        return getWritableDatabase().insert("todos", null, v);
    }

    public void deleteTodo(long id) { tombstone("todos", id); }

    private static ContentValues todoValues(Todo x) {
        ContentValues v = new ContentValues();
        v.put("title", x.title); v.put("due_date", x.dueDate);
        v.put("due_min", x.dueMin); v.put("priority", x.priority);
        v.put("course", x.courseName);
        v.put("done", x.done ? 1 : 0); v.put("sample", x.sample ? 1 : 0);
        putSync(v, x.syncId, x.updatedAt, x.deleted);
        return v;
    }

    public int openTodoCount() {
        int n = 0;
        for (Todo t : todos()) if (!t.done) n++;
        return n;
    }

    // ---- maintenance ----
    public boolean hasSampleData() {
        SQLiteDatabase db = getReadableDatabase();
        for (String table : new String[]{"courses", "events", "todos"}) {
            Cursor c = db.rawQuery("SELECT COUNT(*) FROM " + table + " WHERE sample=1", null);
            if (c.moveToFirst() && c.getInt(0) > 0) { c.close(); return true; }
            c.close();
        }
        return false;
    }

    public void clearSampleData() {
        SQLiteDatabase db = getWritableDatabase();
        for (String table : new String[]{"courses", "events", "todos"}) {
            db.delete(table, "sample=1", null);
        }
    }

    /**
     * Replace the previously imported timetable with new courses in a
     * single transaction: insert every new course first, then delete
     * old imported rows (incl. legacy). Manual courses survive. Any
     * failure rolls the whole thing back, leaving the old timetable
     * untouched. Returns the number imported.
     */
    public int replaceImportedCourses(final List<Course> fresh) {
        return importCourses(fresh, true);
    }

    /** Append mode: insert new courses, keep every existing course. */
    public int appendImportedCourses(final List<Course> fresh) {
        return importCourses(fresh, false);
    }

    private int importCourses(final List<Course> fresh,
                              final boolean replace) {
        final SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            ImportReplacer.Ops<Course> ops =
                    new ImportReplacer.Ops<Course>() {
                        @Override public long insert(Course x) {
                            return insertImportedCourse(db, x);
                        }

                        @Override public int deleteOldImported(
                                List<Long> keepIds) {
                            StringBuilder keep = new StringBuilder();
                            for (int i = 0; i < keepIds.size(); i++) {
                                if (i > 0) keep.append(',');
                                keep.append(keepIds.get(i));
                            }
                            // Tombstone (not physical delete) so the
                            // old timetable cannot resurrect.
                            ContentValues tv = new ContentValues();
                            tv.put("deleted", 1);
                            tv.put("updated_at", now());
                            int removed = db.update("courses", tv,
                                    "imported != 0 AND deleted=0"
                                            + " AND id NOT IN ("
                                            + keep + ")", null);
                            // Sample courses go too, same transaction.
                            db.delete("courses", "sample=1", null);
                            return removed;
                        }
                    };
            int n = replace ? ImportReplacer.replace(fresh, ops)
                    : ImportReplacer.append(fresh, ops);
            db.setTransactionSuccessful();
            return n;
        } finally {
            db.endTransaction();
        }
    }

    private long insertImportedCourse(SQLiteDatabase db, Course x) {
        x.imported = true;
        x.sample = false;
        x.syncId = UUID.randomUUID().toString();
        x.updatedAt = now();
        x.deleted = false;
        // Never store an invisible course: clamp into the grid.
        if (x.weekday < 1) x.weekday = 1;
        if (x.weekday > 7) x.weekday = 7;
        if (x.startMin < 0) x.startMin = 8 * 60;
        if (x.startMin > 23 * 60) x.startMin = 23 * 60;
        if (x.endMin <= x.startMin) x.endMin = x.startMin + 100;
        if (x.endMin > 24 * 60) x.endMin = 24 * 60;
        if (x.name == null) x.name = "";
        if (x.room == null) x.room = "";
        if (x.teacher == null) x.teacher = "";
        if (x.weeks == null) x.weeks = "";
        return db.insert("courses", null, courseValues(x));
    }

    private static ContentValues courseValues(Course x) {
        ContentValues v = new ContentValues();
        v.put("name", x.name); v.put("weekday", x.weekday);
        v.put("start_min", x.startMin); v.put("end_min", x.endMin);
        v.put("room", x.room); v.put("teacher", x.teacher);
        v.put("weeks", x.weeks); v.put("color", x.colorIndex);
        v.put("sample", x.sample ? 1 : 0);
        v.put("imported", x.imported ? 1 : 0);
        putSync(v, x.syncId, x.updatedAt, x.deleted);
        return v;
    }

    /** Remove only sample courses (after a real timetable import). */
    public void clearSampleCourses() {
        getWritableDatabase().delete("courses", "sample=1", null);
    }

    /**
     * Clear everything: sample rows physically, real rows as
     * tombstones so a logged-in clear also propagates to other
     * devices instead of being undone by the next sync.
     */
    public void clearAllData() {
        SQLiteDatabase db = getWritableDatabase();
        long now = now();
        for (String table : new String[]{"courses", "events", "todos"}) {
            db.delete(table, "sample=1", null);
            ContentValues v = new ContentValues();
            v.put("deleted", 1);
            v.put("updated_at", now);
            db.update(table, v, "deleted=0", null);
        }
    }

    /** Physically wipe local rows (account switch: pull-only). */
    public void wipeLocalData() {
        SQLiteDatabase db = getWritableDatabase();
        for (String table : new String[]{"courses", "events", "todos"}) {
            db.delete(table, null, null);
        }
    }

    /**
     * Apply the server-merged dataset: upsert by sync_id in one
     * transaction. Local sample rows are untouched (never synced);
     * local rows absent from the merged set are kept (merge result
     * is a superset by construction, so absence means sample).
     */
    public void applyMerged(List<Course> courses, List<Event> events,
                            List<Todo> todos) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (Course x : courses) {
                x.sample = false;
                upsertBySyncId(db, "courses", x.syncId, courseValues(x));
            }
            for (Event x : events) {
                x.sample = false;
                upsertBySyncId(db, "events", x.syncId, eventValues(x));
            }
            for (Todo x : todos) {
                x.sample = false;
                upsertBySyncId(db, "todos", x.syncId, todoValues(x));
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    private static void upsertBySyncId(SQLiteDatabase db, String table,
                                       String syncId, ContentValues v) {
        if (syncId == null || syncId.isEmpty()) return;
        int n = db.update(table, v, "sync_id=?", new String[]{syncId});
        if (n == 0) db.insert(table, null, v);
    }

    private static String str(Cursor c, int i) {
        String s = c.getString(i);
        return s == null ? "" : s;
    }
}
