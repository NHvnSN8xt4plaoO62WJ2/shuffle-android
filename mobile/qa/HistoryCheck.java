package net.ftshuffle.app;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

final class HistoryCheck {
    private static void must(boolean condition, String reason) {
        if (!condition) throw new AssertionError("Queue: " + reason);
    }

    private static Clip example(String id, String creator, String tags) {
        return new Clip(id, creator, "9"+id, "Sample "+id, tags, 120, System.currentTimeMillis());
    }

    static void run(Context context) throws Exception {
        Context c = new ContextWrapper(context) {
            @Override public SharedPreferences getSharedPreferences(String name, int mode) {
                return super.getSharedPreferences("history-check-"+name,mode);
            }
        };
        Prefs prefs = new Prefs(c);
        prefs.store.edit().clear().commit();
        try (History h=new History(c,null)) {
            Clip failed=example("100","12","A");
            must(h.offer(failed) && "100".equals(h.take()),"broken setup");
            h.broken("100");
            h.unban("100",true);
            must(h.seen("100") && h.blocked("100") && h.stats()[2]==1,"unrelated unban");
            h.unban("100",false);
            must(!h.known("100") && h.stats()[2]==0 && h.offer(failed)
                    && "100".equals(h.take()),"broken retry allowed");
            h.record("100",14000,false);
            h.block("100",false);
            h.unban("100",false);
            must(h.seen("100") && !h.blocked("100") && !h.offer(failed)
                    && h.stats()[0]==1,"ordinary unban preserves watched");
        }
        try (History h=new History(c,null)) {
            must(h.offer(example("200","1","A")) && h.offer(example("201","2","B"))
                    && h.offer(example("202","3","C")), "reserve setup");
            must(h.upcoming(2).size()==2,"reserve pair");
            h.refilter();
            SQLiteDatabase db=h.getWritableDatabase();
            must(DatabaseUtils.queryNumEntries(db,"rotation","reserved IS NULL AND standby IS NULL",null)==1,
                    "refilter clears both reservations");
            List<String> pair=h.upcoming(2);
            db.execSQL("UPDATE clips SET published=? WHERE id=?",new Object[]{
                    System.currentTimeMillis()-7*86400000L-1,pair.get(0)});
            prefs.store.edit().putInt("age",7).commit();
            must(!h.known(pair.get(0)) && pair.get(1).equals(h.upcoming(1).get(0)) && h.ready()==2,
                    "age change expires pinned item");
            db.execSQL("UPDATE clips SET published=? WHERE id=?",new Object[]{
                    System.currentTimeMillis()-7*86400000L-1,pair.get(1)});
            must("200".equals(h.take()) && !h.seen(pair.get(1)),"date cutoff rechecked on take");
            must(h.offer(example("203","4","D")) && h.upcoming(1).size()==1,"ttl reserve");
            db.execSQL("UPDATE queued SET checked_ms=?",new Object[]{System.currentTimeMillis()-86400000L});
            must(h.take()==null && !h.known("203"),"reserved TTL expired");
            prefs.store.edit().clear().commit();
        }
        try (History h = new History(c,null); SQLiteDatabase v3 = SQLiteDatabase.create(null)) {
            v3.execSQL("CREATE TABLE seen(id TEXT NOT NULL PRIMARY KEY)");
            h.onUpgrade(v3,1,3);
            v3.execSQL("INSERT INTO seen(id,creator,script_id) VALUES('10','1','234')");
            v3.execSQL("INSERT INTO queued(id,checked_ms,creator,script_id) VALUES('20',?,'2','235')",
                    new Object[]{System.currentTimeMillis()});
            h.onUpgrade(v3,3,4);
            must(DatabaseUtils.queryNumEntries(v3,"seen")==1 && DatabaseUtils.queryNumEntries(v3,"queued")==1
                    && DatabaseUtils.queryNumEntries(v3,"clips")==2
                    && DatabaseUtils.queryNumEntries(v3,"clips","id='20' AND creator='2' AND script_id='235'")==1,
                    "v3 migration preserves seen, queued, creator, script");
            must(h.offer(example("10","1","A, B")) && h.offer(example("20","2","C"))
                    && h.offer(example("30","3","D")), "clips");
            List<String> preview=h.upcoming(8);
            must(new HashSet<>(preview).size()==3 && h.ready()==3 && h.count()==0, "preview untouched");
            String selected=preview.get(0);
            must(h.offer(example("40","4","A")) && preview.subList(0,2).equals(h.upcoming(2))
                    && selected.equals(h.take()) && preview.get(1).equals(h.upcoming(1).get(0)), "stable preview");
            must(h.toggleFavorite(selected) && h.favorite(selected) && h.favorites().size()==1
                    && h.favorites().get(0).title.equals("Sample "+selected),"favorite metadata");
            String other=h.upcoming(1).get(0);
            h.block(other,false);
            must(h.blocked(other) && h.banned(false).contains(other) && !other.equals(h.take()),
                    "block removes preview");
            h.unban(other,false);
            must(!h.blocked(other),"unban");
            h.block(selected,true);
            String creator=h.clip(selected).creator;
            must(h.blocked(selected) && h.banned(true).contains(creator)
                    && !h.offer(example("50",creator,"E")), "author ban");
            h.unban(creator,true);
            must(!h.blocked(selected) && h.offer(example("50",creator,"E")), "unban author");
            h.record(selected,50000,false);
            h.record(selected,1000,false);
            h.record("60",2000,false);
            h.record("61",0,false);
            h.record("62",3000,true);
            h.broken("50");
            h.broken("50");
            must(h.blocked("50") && h.known("50") && Arrays.equals(h.stats(),new long[]{2,1,1}),
                    "unique stats and broken ban");
            h.clearSeen();
            must(Arrays.equals(h.stats(),new long[3]) && h.blocked("50") && h.favorite(selected)
                    && !h.toggleFavorite(selected),"clear keeps bans and favorites");
        }
        try (History h=new History(c,null)) {
            must(h.offer(example("50","1","A")) && h.remember("50"), "seed learned");
            must(h.offer(example("51","2","B")) && h.remember("51"), "seed skipped");
            h.record("50",50000,false);
            h.record("51",3000,false);
            prefs.store.edit().putBoolean("variety",false).commit();
            must(h.offer(example("52","1","A")) && h.offer(example("53","1","A"))
                    && h.offer(example("54","2","B")), "rank candidates");
            must("53".equals(h.take()),"watch time over skip");
            prefs.store.edit().putString("avoid","B").commit();
            h.refilter();
            must(h.ready()==1 && !h.known("54") && !h.offer(example("54","2","B")),"refilter");
            prefs.store.edit().clear().commit();
        }
        try (History h=new History(c,null)) {
            must(h.offer(example("50","1","A")) && h.toggleFavorite("50") && h.remember("50"),
                    "favorite seed");
            must(h.offer(example("51","2","B")) && h.offer(example("52","3","A"))
                    && h.offer(example("53","4","B")) && h.offer(example("54","5","A")),
                    "category choices");
            prefs.store.edit().putString("likes","A").commit();
            must("54".equals(h.upcoming(1).get(0)) && "54".equals(h.take()), "liked tags");
            prefs.store.edit().clear().commit();
        }
        try (History h = new History(c, null); SQLiteDatabase legacy = SQLiteDatabase.create(null)) {
            legacy.execSQL("CREATE TABLE seen(id TEXT NOT NULL PRIMARY KEY)");
            legacy.execSQL("INSERT INTO seen(id) VALUES ('2000000000000000001')");
            h.onUpgrade(legacy, 1, 3);
            must(DatabaseUtils.queryNumEntries(legacy, "seen", "id='2000000000000000001'") == 1
                    && DatabaseUtils.queryNumEntries(legacy, "queued") == 0
                    && DatabaseUtils.queryNumEntries(legacy, "rotation") == 1, "v1 migration");

            must(h.take() == null && !h.offer("x"), "empty or invalid");
            must(h.remember("1") && !h.offer("1") && h.known("1"), "seen excluded");
            must(h.offer("2") && !h.offer("2") && h.known("2") && !h.seen("2"), "duplicate excluded");
            must(h.remember("2") && h.ready() == 0 && !h.remember("2"), "manual navigation");
            must(h.offer("3"), "expiry setup");
            h.getWritableDatabase().execSQL("UPDATE queued SET checked_ms=?", new Object[]{
                    System.currentTimeMillis() - 86400001L});
            must(!h.known("3") && h.ready() == 0 && h.take() == null && h.count() == 2, "expiry");
            must(h.offer("3") && "3".equals(h.take()) && !h.offer("3"), "recheck and take");
            must(History.CAPACITY == 500, "capacity");
            ArrayList<String> descending = new ArrayList<>();
            for (int i = 0; i < History.CAPACITY; i++) {
                String id = Integer.toString(501 + i);
                must(h.offer(id), "fill");
                descending.add(0, id);
            }
            must(h.ready() == 500 && !h.offer("1001"), "bounded");
            for (int i = 0; i < 19; i++) {
                String id = h.take();
                must(descending.subList(0, 12).remove(id) && h.seen(id), "fresh window");
            }
            must("501".equals(h.take()) && h.ready() == 480 && h.offer("1001"), "FIFO and refill");
        }

        try (History h = new History(c, null); SQLiteDatabase v2 = SQLiteDatabase.create(null)) {
            v2.execSQL("CREATE TABLE seen(id TEXT NOT NULL PRIMARY KEY)");
            v2.execSQL("INSERT INTO seen(id) VALUES ('12')");
            h.onUpgrade(v2, 1, 2);
            v2.execSQL("INSERT INTO queued(id,checked_ms) VALUES('13',?)", new Object[]{System.currentTimeMillis()});
            h.onUpgrade(v2, 2, 3);
            must(DatabaseUtils.queryNumEntries(v2, "seen", "id='12' AND script_id IS NULL") == 1
                    && DatabaseUtils.queryNumEntries(v2, "queued") == 0, "v2 preserve seen, expire queue");

            must(h.offer("13","81","44") && !h.offer("14","82","44"), "queued script duplicate");
            must("13".equals(h.take()) && !h.offer("14","82","44"), "seen script duplicate");
            must(h.offer("15","82","45") && h.remember("15") && !h.offer("16","83","45"), "manual script");
            must(h.offer("21","81","51") && h.offer("22","82","52") && h.offer("23","81","53")
                    && h.offer("24","83","54") && h.offer("25","82","55"), "author choices");
            must("24".equals(h.take()), "prefer fresh author outside last two");
            must("23".equals(h.take()), "rotate last two authors");
            h.clearSeen();
            must(h.count() == 0 && !h.known("24") && h.ready() == 3 && h.known("21")
                    && h.known("22") && h.known("25"), "clear history preserves queue");
            must(DatabaseUtils.longForQuery(h.getReadableDatabase(), "SELECT slot FROM rotation", null) == 0,
                    "clear resets rotation");
            must(h.offer("24","83","54") && !h.offer("27","82","55"), "clear seen leaves queued scripts");
        }

        try (History h = new History(c, null)) {
            must(h.offer("9999999999999999999","81","") && h.offer("10000000000000000000","81",""), "large ids");
            must("10000000000000000000".equals(h.take()), "prefer newest over older");
            must("9999999999999999999".equals(h.take()), "author fallback");
        }

        String fixture = "shuffle-queue-qa.db";
        try (History h = new History(c, fixture)) {
            while (h.take() != null) { /* prior interrupted test */ }
            h.rollback("42");
            must(h.offer("42"), "persist");
        }
        try (History a = new History(c, fixture); History b = new History(c, fixture)) {
            must(a.ready() == 1 && b.known("42"), "reopen");
            CountDownLatch start = new CountDownLatch(1);
            FutureTask<String> left = new FutureTask<>(() -> { start.await(); return a.take(); });
            FutureTask<String> right = new FutureTask<>(() -> { start.await(); return b.take(); });
            new Thread(left).start();
            new Thread(right).start();
            start.countDown();
            String first = left.get(5, TimeUnit.SECONDS);
            String second = right.get(5, TimeUnit.SECONDS);
            must(("42".equals(first) && second == null) || ("42".equals(second) && first == null), "race");
            must(a.seen("42") && b.ready() == 0 && !b.offer("42"), "atomic transfer");
        }
    }
}
