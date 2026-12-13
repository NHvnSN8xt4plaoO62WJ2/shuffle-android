package net.ftshuffle.app;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

final class History extends SQLiteOpenHelper {
    static final int CAPACITY = 500;
    private static final long TTL_MS = 24L * 60 * 60 * 1000;
    // Snowflake IDs may exceed signed 64-bit precision.
    private static final String NEWEST = " ORDER BY length(q.id) DESC, q.id DESC";
    private static final String FIELDS = "c.id,c.creator,c.script_id,c.title,c.tags,c.duration,c.published";
    // Independent helpers in the viewer and the picker can write the same file.
    private static final Object LOCK = new Object();

    private final Prefs prefs;
    History(Context context, String name) {
        super(context, Prefs.checks && "history.db".equals(name) ? "phone-check-history.db" : name, null, 4);
        prefs = new Prefs(context);
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE seen(id TEXT NOT NULL PRIMARY KEY)");
        onUpgrade(db, 1, 4);
    }

    private static void createQueue(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE queued(seq INTEGER PRIMARY KEY, id TEXT NOT NULL UNIQUE, checked_ms INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX queued_time ON queued(checked_ms)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 1 || oldVersion >= newVersion || newVersion > 4)
            throw new IllegalStateException("Unsupported history version");
        if (oldVersion == 1) createQueue(db);
        if (oldVersion < 3 && newVersion >= 3) {
            // The old cache was checked without creator or script identifiers.
            if (oldVersion == 2) db.execSQL("DELETE FROM queued");
            for (String table : new String[]{"queued", "seen"}) {
                db.execSQL("ALTER TABLE " + table + " ADD COLUMN creator TEXT");
                db.execSQL("ALTER TABLE " + table + " ADD COLUMN script_id TEXT");
                db.execSQL("CREATE UNIQUE INDEX " + table + "_script ON " + table
                        + "(script_id) WHERE script_id IS NOT NULL");
            }
            db.execSQL("CREATE TABLE rotation(slot INTEGER NOT NULL)");
            db.execSQL("INSERT INTO rotation(slot) VALUES(0)");
        }
        if (newVersion == 4) {
            db.execSQL("ALTER TABLE rotation ADD COLUMN reserved TEXT");
            db.execSQL("ALTER TABLE rotation ADD COLUMN standby TEXT");
            db.execSQL("CREATE TRIGGER release_slot AFTER DELETE ON queued BEGIN "
                    + "UPDATE rotation SET reserved=CASE WHEN reserved=OLD.id THEN standby ELSE reserved END, "
                    + "standby=NULL WHERE reserved=OLD.id OR standby=OLD.id; END");
            db.execSQL("CREATE TABLE clips(id TEXT PRIMARY KEY NOT NULL, creator TEXT, script_id TEXT,"
                    + "title TEXT DEFAULT '', tags TEXT DEFAULT '', duration INTEGER DEFAULT 0, published INTEGER DEFAULT 0)");
            for (String table : new String[]{"seen", "queued"}) {
                db.execSQL("INSERT OR IGNORE INTO clips(id,creator,script_id) SELECT id,creator,script_id FROM " + table);
            }
            db.execSQL("CREATE TABLE favorites(id TEXT PRIMARY KEY NOT NULL)");
            db.execSQL("CREATE TABLE bans(id TEXT NOT NULL, author INTEGER NOT NULL, UNIQUE(id,author))");
            db.execSQL("CREATE TABLE signals(id TEXT PRIMARY KEY NOT NULL, watched INTEGER NOT NULL DEFAULT 0,"
                    + " completed INTEGER NOT NULL DEFAULT 0, broken INTEGER NOT NULL DEFAULT 0)");
        }
    }

    private int expire(SQLiteDatabase db, long now) {
        int age = prefs.age();
        String checkCutoff = Long.toString(now - TTL_MS);
        if (age <= 0) return db.delete("queued", "checked_ms<=?", new String[]{checkCutoff});
        return db.delete("queued", "checked_ms<=? OR id IN (SELECT q.id FROM queued q "
                        + "JOIN clips c ON c.id=q.id WHERE c.published<?)",
                new String[]{checkCutoff, Long.toString(now - age * TTL_MS)});
    }

    boolean seen(String id) {
        synchronized (LOCK) {
            return DatabaseUtils.queryNumEntries(getReadableDatabase(), "seen", "id=?", new String[]{id}) != 0;
        }
    }

    long count() {
        synchronized (LOCK) {
            return DatabaseUtils.queryNumEntries(getReadableDatabase(), "seen");
        }
    }

    void clearSeen() {
        synchronized (LOCK) {
            SQLiteDatabase db = getWritableDatabase();
            db.beginTransaction();
            try {
                db.delete("seen", null, null);
                db.delete("signals", null, null);
                db.execSQL("UPDATE rotation SET slot=0,reserved=NULL,standby=NULL");
                db.execSQL("DELETE FROM clips WHERE id NOT IN (SELECT id FROM queued UNION SELECT id FROM favorites"
                        + " UNION SELECT id FROM bans WHERE author=0) AND coalesce(creator,'') NOT IN (SELECT id FROM bans WHERE author=1)");
                db.setTransactionSuccessful();
            } finally { db.endTransaction(); }
        }
    }

    boolean known(String id) {
        synchronized (LOCK) {
            if (seen(id) || blocked(id)) return true;
            long now = System.currentTimeMillis();
            int age = prefs.age();
            return DatabaseUtils.queryNumEntries(getReadableDatabase(), "queued",
                    "id=? AND checked_ms>? AND (SELECT published FROM clips WHERE id=queued.id)>=?",
                    new String[]{id, Long.toString(now - TTL_MS), age > 0 ? Long.toString(now - age * TTL_MS) : "0"}) != 0;
        }
    }

    int ready() {
        synchronized (LOCK) {
            SQLiteDatabase db = getWritableDatabase();
            expire(db, System.currentTimeMillis());
            return (int) DatabaseUtils.queryNumEntries(db, "queued");
        }
    }

    boolean offer(String id) {
        return offer(id, null, null);
    }

    private static String numeric(String value) {
        return value != null && value.matches("[0-9]{1,20}") ? value : null;
    }

    boolean offer(String id, String creator, String scriptId) {
        if (numeric(id) == null) return false;
        Clip old = clip(id);
        if (old != null && creator == null && scriptId == null) return offer(old);
        return offer(new Clip(id, clean(creator), clean(scriptId), "", "", 0, 0));
    }

    private static String clean(String s) { return s == null ? "" : s; }
    boolean offer(Clip candidate) {
        if (candidate == null || numeric(candidate.id) == null) return false;
        String id = candidate.id;
        String creator = numeric(candidate.creator);
        String script = numeric(candidate.scriptId);
        synchronized (LOCK) {
            SQLiteDatabase db = getWritableDatabase();
            db.beginTransaction();
            try {
                long now = System.currentTimeMillis();
                expire(db, now);
                boolean added = false;
                if (!seen(id) && !bannedId(db,id,creator) && prefs.accepts(candidate)
                        && DatabaseUtils.queryNumEntries(db, "queued") < CAPACITY
                        && (script == null || DatabaseUtils.queryNumEntries(db, "seen",
                        "script_id=?", new String[]{script}) == 0)) {
                    ContentValues row = new ContentValues();
                    row.put("id", id);
                    row.put("creator", creator);
                    row.put("script_id", script);
                    row.put("checked_ms", now);
                    added = db.insertWithOnConflict("queued", null, row, SQLiteDatabase.CONFLICT_IGNORE) != -1;
                    if (added) {
                        row.remove("checked_ms");
                        row.put("title", clean(candidate.title));
                        row.put("tags", clean(candidate.tags));
                        row.put("duration", candidate.duration);
                        row.put("published", candidate.published);
                        db.insertWithOnConflict("clips",null,row,SQLiteDatabase.CONFLICT_REPLACE);
                    }
                }
                db.setTransactionSuccessful();
                return added;
            } finally { db.endTransaction(); }
        }
    }

    private static boolean mark(SQLiteDatabase db, String id) {
        ContentValues row = new ContentValues();
        row.put("id", id);
        db.execSQL("INSERT OR IGNORE INTO clips(id) VALUES(?)",new Object[]{id});
        try (Cursor metadata = db.rawQuery("SELECT creator,script_id FROM clips WHERE id=?", new String[]{id})) {
            if (metadata.moveToFirst()) {
                row.put("creator", metadata.getString(0));
                row.put("script_id", metadata.getString(1));
            }
        }
        db.delete("queued", "id=?", new String[]{id});
        return db.insertWithOnConflict("seen", null, row, SQLiteDatabase.CONFLICT_IGNORE) != -1;
    }

    boolean remember(String id) {
        synchronized (LOCK) {
            SQLiteDatabase db = getWritableDatabase();
            db.beginTransaction();
            try {
                boolean added = mark(db, id);
                db.setTransactionSuccessful();
                return added;
            } finally { db.endTransaction(); }
        }
    }

    private static Clip from(Cursor c) {
        return new Clip(c.getString(0), c.getString(1), c.getString(2), c.getString(3),
                c.getString(4), c.getInt(5), c.getLong(6));
    }

    Clip clip(String id) {
        if (numeric(id) == null) return null;
        synchronized (LOCK) {
            try (Cursor c = getReadableDatabase().rawQuery("SELECT " + FIELDS + " FROM clips c WHERE id=?", new String[]{id})) {
                return c.moveToFirst() ? from(c) : null;
            }
        }
    }

    boolean favorite(String id) {
        synchronized (LOCK) {
            return numeric(id) != null && DatabaseUtils.queryNumEntries(getReadableDatabase(),
                    "favorites","id=?",new String[]{id}) != 0;
        }
    }

    boolean toggleFavorite(String id) {
        if (numeric(id) == null) return false;
        synchronized (LOCK) {
            SQLiteDatabase db = getWritableDatabase();
            if (db.delete("favorites","id=?",new String[]{id}) > 0) return false;
            if (blocked(id)) return false;
            db.execSQL("INSERT OR IGNORE INTO clips(id) VALUES(?)",new Object[]{id});
            db.execSQL("INSERT INTO favorites(id) VALUES(?)",new Object[]{id});
            return true;
        }
    }

    List<Clip> favorites() {
        List<Clip> result = new ArrayList<>();
        synchronized (LOCK) {
            try (Cursor c = getReadableDatabase().rawQuery("SELECT " + FIELDS
                    + " FROM favorites f JOIN clips c ON c.id=f.id ORDER BY f.rowid DESC",null)) {
                while (c.moveToNext()) result.add(from(c));
            }
        }
        return result;
    }

    private static boolean bannedId(SQLiteDatabase db, String id, String creator) {
        return DatabaseUtils.queryNumEntries(db,"bans","(id=? AND author=0) OR (id=? AND author=1)",
                new String[]{id,clean(creator)}) > 0;
    }

    boolean blocked(String id) {
        if (numeric(id) == null) return false;
        synchronized (LOCK) {
            return DatabaseUtils.queryNumEntries(getReadableDatabase(),"bans",
                    "(id=? AND author=0) OR (id=(SELECT creator FROM clips WHERE id=?) AND author=1)",
                    new String[]{id,id}) > 0;
        }
    }

    private static void ban(SQLiteDatabase db, String key, boolean author) {
        db.execSQL("INSERT OR IGNORE INTO bans(id,author) VALUES(?,?)",new Object[]{key,author?1:0});
        db.delete("queued",author?"creator=?":"id=?",new String[]{key});
    }

    void block(String id, boolean author) {
        synchronized (LOCK) {
            String key = id;
            if (author) {
                Clip current = clip(id);
                if (current == null) return;
                key = current.creator;
            }
            if (numeric(key) == null) return;
            SQLiteDatabase db = getWritableDatabase();
            db.beginTransaction();
            try {
                ban(db,key,author);
                db.setTransactionSuccessful();
            } finally { db.endTransaction(); }
        }
    }

    List<String> banned(boolean authors) {
        List<String> ids = new ArrayList<>();
        synchronized (LOCK) {
            try (Cursor c = getReadableDatabase().rawQuery(
                    "SELECT id FROM bans WHERE author=? ORDER BY rowid DESC",new String[]{authors?"1":"0"})) {
                while (c.moveToNext()) ids.add(c.getString(0));
            }
        }
        return ids;
    }

    void unban(String id, boolean author) {
        synchronized (LOCK) {
            SQLiteDatabase db = getWritableDatabase();
            db.beginTransaction();
            try {
                int removed = db.delete("bans","id=? AND author=?",new String[]{id,author?"1":"0"});
                if (!author && removed > 0 && db.delete("signals","id=? AND broken=1",new String[]{id}) > 0) {
                    db.delete("seen","id=?",new String[]{id});
                }
                db.setTransactionSuccessful();
            } finally { db.endTransaction(); }
        }
    }

    void broken(String id) {
        if (numeric(id) == null) return;
        synchronized (LOCK) {
            SQLiteDatabase db = getWritableDatabase();
            db.beginTransaction();
            try {
                ban(db,id,false);
                db.execSQL("INSERT OR REPLACE INTO signals(id,broken) VALUES(?,1)",new Object[]{id});
                db.setTransactionSuccessful();
            } finally { db.endTransaction(); }
        }
    }

    void record(String id, long watchedMs, boolean completed) {
        if (numeric(id) == null || watchedMs <= 0) return;
        synchronized (LOCK) {
            SQLiteDatabase db = getWritableDatabase();
            db.beginTransaction();
            try {
                db.execSQL("INSERT OR IGNORE INTO signals(id) VALUES(?)",new Object[]{id});
                db.execSQL("UPDATE signals SET watched=max(watched,?),completed=max(completed,?) WHERE id=? AND broken=0",
                        new Object[]{watchedMs,completed?1:0,id});
                db.setTransactionSuccessful();
            } finally { db.endTransaction(); }
        }
    }

    long[] stats() {
        synchronized (LOCK) {
            try (Cursor c = getReadableDatabase().rawQuery("SELECT "
                    + "sum(broken=0 AND (watched>=8000 OR completed=1)),"
                    + "sum(broken=0 AND watched<8000 AND completed=0),sum(broken) FROM signals", null)) {
                c.moveToFirst();
                return new long[]{c.getLong(0),c.getLong(1),c.getLong(2)};
            }
        }
    }

    void refilter() {
        synchronized (LOCK) {
            SQLiteDatabase db=getWritableDatabase();
            db.beginTransaction();
            try {
                expire(db,System.currentTimeMillis());
                List<String> rejected = new ArrayList<>();
                try (Cursor c = db.rawQuery("SELECT " + FIELDS + " FROM queued q JOIN clips c ON q.id=c.id",null)) {
                    while (c.moveToNext()) {
                        Clip item=from(c);
                        if (!prefs.accepts(item)) rejected.add(item.id);
                    }
                }
                for (String id : rejected) db.delete("queued","id=?",new String[]{id});
                db.execSQL("UPDATE rotation SET reserved=NULL,standby=NULL");
                db.setTransactionSuccessful();
            } finally { db.endTransaction(); }
        }
    }

    private static final class Taste {
        private final Map<String,Double> creators = new HashMap<>();
        private final Map<String,Double> tags = new HashMap<>();
        private static void adjust(Map<String,Double> weights,String key,double delta) {
            if (!key.isEmpty()) weights.put(key,weights.getOrDefault(key,0d)+delta);
        }
        Taste(SQLiteDatabase db, boolean enabled) {
            if (!enabled) return;
            try (Cursor c = db.rawQuery("SELECT c.creator,c.tags,c.duration,s.watched,s.completed, f.id IS NOT NULL "
                    + "FROM (SELECT id FROM favorites UNION SELECT id FROM (SELECT id FROM signals WHERE broken=0 "
                    + "ORDER BY rowid DESC LIMIT 150)) x JOIN clips c ON c.id=x.id "
                    + "LEFT JOIN signals s ON c.id=s.id LEFT JOIN favorites f ON c.id=f.id "
                    + "WHERE coalesce(s.broken,0)=0",null)) {
                while (c.moveToNext()) {
                    long ms = c.getLong(3);
                    boolean completed = c.getInt(4) == 1;
                    boolean liked = c.getInt(5) == 1;
                    double weight = liked ? 2 : 0;
                    if (completed) weight += 1.5;
                    else if (ms > 0 && ms < 8000 && !liked) weight -= 1;
                    else if (ms > 40000 || c.getInt(2)>0 && ms >= c.getInt(2)*550L) weight += 1;
                    if (weight == 0) continue;
                    adjust(creators,clean(c.getString(0)),weight);
                    for (String tag : Prefs.tags(c.getString(1))) adjust(tags,tag,weight);
                }
            }
        }
        double bonus(Clip item) {
            double creator = creators.getOrDefault(item.creator,0d);
            double matching = 0;
            if (!tags.isEmpty()) {
                for (String tag : Prefs.tags(item.tags)) matching += tags.getOrDefault(tag,0d);
            }
            return Math.max(-2,Math.min(2,creator)) + Math.max(-1.5,Math.min(1.5,matching*0.6));
        }
    }

    private List<String> rank(SQLiteDatabase db, int limit, int size) {
        List<String> result = new ArrayList<>();
        if (size == 0 || limit <= 0) return result;
        limit = Math.min(size,limit);
        int slot;
        String reserved,standby;
        try (Cursor c = db.rawQuery("SELECT slot,reserved,standby FROM rotation",null)) {
            c.moveToFirst();
            slot=c.getInt(0);
            reserved=c.getString(1);
            standby=c.getString(2);
        }
        if (reserved != null && (limit == 1 || limit == 2 && standby != null)) {
            result.add(reserved);
            if (limit == 2) result.add(standby);
            return result;
        }
        boolean variety = prefs.variety();
        ArrayList<String> recent = new ArrayList<>();
        if (variety) {
            try (Cursor c=db.rawQuery("SELECT creator FROM seen ORDER BY rowid DESC LIMIT 2",null)) {
                while (c.moveToNext()) recent.add(c.getString(0));
            }
        }
        List<Clip> pool = new ArrayList<>();
        Map<String,Long> sequence = new HashMap<>();
        // Include enough rows for the fresh window, the reserved preview and any FIFO slots.
        String poolSql = "SELECT " + FIELDS + ",q.seq FROM queued q JOIN clips c ON q.id=c.id "
                + "WHERE q.id IN (SELECT q.id FROM queued q" + NEWEST + " LIMIT " + (limit+12) + ") "
                + "OR q.id=(SELECT reserved FROM rotation) OR q.id=(SELECT standby FROM rotation) "
                + "OR q.seq IN (SELECT seq FROM queued ORDER BY seq LIMIT "
                + limit + ")" + NEWEST;
        try (Cursor c=db.rawQuery(poolSql,null)) {
            while (c.moveToNext()) {
                pool.add(from(c));
                sequence.put(c.getString(0),c.getLong(7));
            }
        }
        Taste taste = new Taste(db,prefs.learned());
        Map<String,Double> scores = new HashMap<>();
        while (result.size()<limit && !pool.isEmpty()) {
            Clip selected=null;
            if (reserved != null) {
                for (Clip item : pool) if (reserved.equals(item.id)) selected=item;
                reserved=standby;
                standby=null;
            }
            if (selected==null && slot==19) {
                for (Clip item : pool) {
                    if (selected==null || sequence.get(item.id)<sequence.get(selected.id)) selected=item;
                }
            }
            if (selected==null) {
                int window = Math.min(pool.size(),Math.max(1,Math.min(12,size*2/3)));
                double best=Double.NEGATIVE_INFINITY;
                for (int i=0;i<window;i++) {
                    Clip item=pool.get(i);
                    Double base=scores.get(item.id);
                    if (base==null) {
                        base=prefs.score(item)+taste.bonus(item);
                        scores.put(item.id,base);
                    }
                    double score = base + ThreadLocalRandom.current().nextDouble();
                    if (variety && !item.creator.isEmpty() && recent.contains(item.creator)) score-=20;
                    if (score>best) { best=score; selected=item; }
                }
            }
            result.add(selected.id);
            recent.add(0,selected.creator);
            if (recent.size()>2) recent.remove(2);
            pool.remove(selected);
            slot=(slot+1)%20;
            size--;
        }
        return result;
    }

    private List<String> freshRank(SQLiteDatabase db, int limit) {
        expire(db, System.currentTimeMillis());
        List<String> result;
        // A reserved item can cross its publication or verification cutoff during ranking.
        do {
            result = rank(db, limit, (int)DatabaseUtils.queryNumEntries(db,"queued"));
        } while (!result.isEmpty() && expire(db, System.currentTimeMillis()) > 0);
        return result;
    }

    List<String> upcoming(int limit) {
        synchronized (LOCK) {
            SQLiteDatabase db=getWritableDatabase();
            db.beginTransaction();
            try {
                List<String> result=freshRank(db,limit);
                if (!result.isEmpty()) db.execSQL("UPDATE rotation SET reserved=? WHERE reserved IS NULL",
                        new Object[]{result.get(0)});
                if (result.size()>1) db.execSQL("UPDATE rotation SET standby=? WHERE standby IS NULL",
                        new Object[]{result.get(1)});
                db.setTransactionSuccessful();
                return result;
            } finally { db.endTransaction(); }
        }
    }

    String take() {
        synchronized (LOCK) {
            SQLiteDatabase db = getWritableDatabase();
            db.beginTransaction();
            try {
                List<String> choices=freshRank(db,1);
                String id=choices.isEmpty() ? null : choices.get(0);
                if (id != null && !mark(db, id)) id = null;
                if (id != null && DatabaseUtils.queryNumEntries(db,"queued") > 0)
                    db.execSQL("UPDATE rotation SET slot=(slot+1)%20");
                db.setTransactionSuccessful();
                return id;
            } finally { db.endTransaction(); }
        }
    }

    void rollback(String id) {
        synchronized (LOCK) {
            getWritableDatabase().delete("seen", "id=?", new String[]{id});
        }
    }
}
