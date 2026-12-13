package net.ftshuffle.app;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class PickerTest {
    private static final String HLS = "#EXTM3U\n#EXTINF:4.01,\npart1.ts\n#EXT-X-ENDLIST\n";
    private static final String CSV = "0,50\n500,80\n";
    private static final String CDN = "https://a.b-cdn.net/720p/index.m3u8";

    private static void expect(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static class State implements Picker.Hooks {
        final Set<String> history = new HashSet<>();
        int attempt;
        boolean stop;
        public boolean seen(String id) { return history.contains(id); }
        public void progress(int n) { attempt = n; }
        public boolean cancelled() { return stop; }
    }

    private static String video(String id) {
        return "{\"data\":{\"id\":\"" + id + "\",\"stream_url_selfhosted\":\"yes\","
                + "\"script\":{\"url\":\"scripts/" + id + ".csv\",\"total_actions\":2}}}";
    }

    private static class Feed implements Picker.Fetch {
        int draws, roots, sessions, requests;
        boolean denyHead, denyRandom;
        public void beginDraw() { draws++; }
        public String get(String url) throws IOException {
            if (url.endsWith("/")) { roots++; return ""; }
            if (url.endsWith("/session")) { sessions++; return "{}"; }
            if (url.contains("/api/videos?")) return "{\"data\":{\"videos\":[]}}";
            if (url.endsWith("/random")) {
                requests++;
                if (denyRandom) throw new Picker.RateLimited();
                return video(Integer.toString(requests));
            }
            if (url.endsWith(".csv")) return CSV;
            if (url.endsWith("/bunny-sources")) {
                return "{\"data\":[{\"format\":\"hls\",\"quality\":\"720\",\"url\":\"" + CDN + "\"}]}";
            }
            expect(CDN.equals(url), "only fetch manifest");
            return HLS;
        }
        public boolean hasSegment(String url) throws IOException {
            if (denyHead) throw new Picker.RateLimited();
            return url.endsWith("/part1.ts");
        }
    }

    private static void testCatalog() throws Exception {
        Picker.Catalog shared = new Picker.Catalog();
        AtomicInteger pages = new AtomicInteger(), random = new AtomicInteger();
        long start = 2_000_000_000_000_000_001L;
        class Latest extends Feed {
            public String get(String url) throws IOException {
                if (url.contains("/api/videos?")) {
                    int page = pages.incrementAndGet();
                    expect(url.endsWith("?limit=24&page=" + page + "&order_by=created_at.desc"), "ordered pagination");
                    StringBuilder sb = new StringBuilder("{\"data\":{\"videos\":[");
                    for (int i = 0; i < 24; i++) {
                        if (i > 0) sb.append(',');
                        sb.append("{\"id\":\"").append(start - (page - 1) * 24 - i).append("\"}");
                    }
                    return sb.append("]}}").toString();
                }
                if (url.endsWith("/random")) return video(Integer.toString(random.incrementAndGet()));
                if (url.matches(".*/videos/[0-9]+")) {
                    String id = url.substring(url.lastIndexOf('/') + 1);
                    return video(id).replace("\"data\":{", "\"data\":{\"user\":{\"id\":\"1234\"},");
                }
                return super.get(url);
            }
        }
        Set<String> all = ConcurrentHashMap.newKeySet();
        List<Future<?>> tasks = new ArrayList<>();
        ExecutorService executor = Executors.newFixedThreadPool(4);
        try {
            for (int i = 0; i < 4; i++) tasks.add(executor.submit(() -> {
                State state = new State();
                state.history.add(Long.toString(start));
                Picker.Session session = new Picker.Session(state, new Latest(), shared);
                for (int n = 0; n < 10; n++) {
                    String id = session.next();
                    expect(id != null && !state.seen(id) && all.add(id), "distinct results across workers");
                    expect(id.equals(session.lastScript()), "exact script ID");
                    expect(session.lastFresh() == (id.length() == 19), "catalog flag");
                    expect((session.lastFresh() ? "1234" : "").equals(session.lastCreator()), "creator ID");
                }
                return null;
            }));
            for (Future<?> task : tasks) task.get();
        } finally { executor.shutdownNow(); }
        expect(all.size() == 40 && pages.get() == 2 && random.get() == 2, "19 fresh per 20 draws");
        Feed offline = new Feed() {
            public String get(String url) throws IOException {
                if (url.contains("/api/videos?")) throw new IOException("Unknown host");
                return super.get(url);
            }
        };
        expect("1".equals(Picker.pick(new State(), offline)), "fallback if latest API unavailable");
        Feed limited = new Feed() {
            public String get(String url) throws IOException {
                if (url.contains("/api/videos?")) throw new Picker.RateLimited();
                return super.get(url);
            }
        };
        try {
            Picker.pick(new State(), limited);
            throw new AssertionError("ignored catalog rate limit");
        } catch (Picker.RateLimited expected) { expect(limited.requests == 0, "no random on 429"); }
    }

    private static void testSession() throws IOException {
        State s = new State();
        Feed feed = new Feed();
        Picker.Session session = new Picker.Session(s, feed);
        for (int i = 1; i <= 8; i++) s.history.add(Integer.toString(i));
        expect(session.next() == null && s.attempt == 8, "eight attempts then yield");
        expect("9".equals(session.next()) && s.attempt == 1, "attempt count resets");
        expect("10".equals(session.next()), "same guest, new candidate");
        expect(feed.roots == 1 && feed.sessions == 1 && feed.draws == 3, "one login and fresh deadlines");
        feed.denyHead = true;
        try {
            session.next();
            throw new AssertionError("ignored CDN rate limit");
        } catch (Picker.RateLimited expected) {
            expect(feed.requests == 11, "no retry on CDN rate limit");
        }
        feed.denyHead = false;
        feed.denyRandom = true;
        try {
            session.next();
            throw new AssertionError("ignored API rate limit");
        } catch (Picker.RateLimited expected) {
            expect(feed.requests == 12, "no retry on API rate limit");
        }
        s.stop = true;
        try {
            session.next();
            throw new AssertionError("cancelled session continued");
        } catch (InterruptedIOException expected) {
            expect(feed.requests == 12, "cancel before network");
        }
    }

    private static void testFilters() throws IOException {
        String recent = Instant.now().minusSeconds(10).toString();
        String old = Instant.now().minusSeconds(15 * 86400).toString();
        String details = "\"name\":\"Example\",\"duration\":123,\"created_at\":\"" + recent
                + "\",\"tags\":[{\"name\":\"One\"},{\"name\":\" Two \"}],\"user\":{\"id\":\"5678\"}";
        AtomicInteger previews = new AtomicInteger(), checks = new AtomicInteger(), csv = new AtomicInteger();
        State filter = new State() {
            public int maxAgeDays() { return 7; }
            public boolean acceptPreview(Clip c) {
                previews.incrementAndGet();
                expect(c.scriptId.isEmpty() && c.tags.equals("One,Two"), "preview metadata");
                return c.duration >= 100;
            }
            public boolean accept(Clip c) {
                checks.incrementAndGet();
                expect(c.title.equals("Example") && c.creator.equals("5678"), "full metadata");
                expect(c.published == Instant.parse(recent).toEpochMilli(), "UTC timestamp");
                return c.scriptId.equals("3");
            }
        };
        Feed feed = new Feed() {
            @Override public String get(String url) throws IOException {
                if (url.contains("/api/videos?")) {
                    return "{\"data\":{\"videos\":[{\"id\":\"1\"," + details.replace("123,", "42,")
                            + "},{\"id\":\"2\"," + details.replace(recent, old)
                            + "},{\"id\":\"3\"}]}}";
                }
                if (url.endsWith("/3")) return video("3").replace("\"data\":{", "\"data\":{" + details + ",");
                if (url.endsWith(".csv")) csv.incrementAndGet();
                return super.get(url);
            }
        };
        Picker.Session session = new Picker.Session(filter, feed);
        expect("3".equals(session.next()), "partial preview rechecked");
        expect(previews.get() == 1 && checks.get() == 1 && csv.get() == 1, "reject early");
        expect("3".equals(session.lastClip().id) && session.lastClip().duration == 123, "selected clip retained");

        AtomicInteger pages = new AtomicInteger();
        Feed stale = new Feed() {
            public String get(String url) throws IOException {
                if (!url.contains("/api/videos?")) return super.get(url);
                pages.incrementAndGet();
                String row = "{\"id\":\"2\",\"created_at\":\"" + old + "\"}";
                return "{\"data\":{\"videos\":[" + String.join(",", java.util.Collections.nCopies(24, row)) + "]}}";
            }
        };
        Picker.Session aged = new Picker.Session(filter, stale);
        for (int i = 0; i < 21; i++) expect(aged.next() == null, "exhausted window");
        expect(pages.get() == 1 && stale.requests == 0, "back off at confirmed cutoff");

        Feed empty = new Feed() {
            public String get(String url) throws IOException {
                if (url.endsWith(".csv")) throw new AssertionError("reject via full metadata before CSV");
                String json = super.get(url);
                return json.replace("\"data\":{\"id\":", "\"data\":{" + details + ",\"id\":");
            }
        };
        Picker.Session fallback = new Picker.Session(filter, empty);
        expect(fallback.next() == null && fallback.lastClip() == null, "rejected detail");
        expect(fallback.next() == null && empty.requests == 1, "empty catalog allows bounded fallback");
    }

    public static void main(String[] args) throws Exception {
        testSession();
        testCatalog();
        testFilters();
        expect(Picker.validCsv(CSV, 2), "simple script");
        expect(Picker.validCsv("\ufeff0,0\r\n49,100", 2), "BOM and CRLF");
        expect(!Picker.validCsv(CSV, 3), "truncated script");
        expect(!Picker.validCsv("11,0\n9,80", 2), "unordered script");
        expect(!Picker.validCsv("0,0\n1,101", 2), "out of range");
        expect(!Picker.validCsv("{\"error\":\"denied\"}", 2), "JSON instead of CSV");
        expect("https://a.b-cdn.net/720p/part1.ts".equals(Picker.firstSegment(CDN,HLS)), "HLS media playlist");
        expect(Picker.firstSegment(CDN,"#EXTM3U\n#EXTINF:4,\n")==null, "no segment");
        expect(Picker.firstSegment(CDN,"#EXTM3U\n#EXTINF:NaN,\nx.ts")==null, "bad duration");
        expect(Picker.firstSegment(CDN,"<html>error</html>")==null, "non-playlist");
        expect(Picker.firstSegment(CDN,HLS.replace("part1.ts","https://example.org/1.ts"))==null, "foreign segment");
        expect(Picker.cdn(CDN + "?q=1"), "valid CDN");
        expect(!Picker.cdn("http://x.b-cdn.net/a.m3u8"), "cleartext");
        expect(!Picker.cdn("https://a.b-cdn.net.example/a.m3u8"), "spoofed domain");
        expect(!Picker.cdn("https://x@a.b-cdn.net/a.m3u8"), "userinfo");
        expect(!Picker.cdn("https://a.b-cdn.net/a.ts"), "media segment");

        State s = new State();
        s.history.add("1");
        String target = "2000000000000000001";
        String[] draws = {"{}", video("1"), video("2"), video("2"), video("3"), video("4"), video(target)};
        List<String> assets = new ArrayList<>();
        String result = Picker.pick(s, new Picker.Fetch(){
            public boolean hasSegment(String url) { return s.attempt > 6 && url.endsWith("/part1.ts"); }
            public String get(String url) {
            if (url.endsWith("/") || url.endsWith("/session")) return "{}";
            if (url.contains("/api/videos?")) return "{}";
            if (url.endsWith("/random")) return draws[s.attempt - 1];
            if (url.endsWith(".csv")) {
                assets.add(url);
                return url.endsWith("/2.csv") ? "server failure" : CSV;
            }
            if (url.endsWith("/bunny-sources")) {
                return "{\"data\":[{\"format\":\"hls\",\"quality\":\"720\",\"url\":\"" + CDN + "\"}]}";
            }
            expect(CDN.equals(url), "only check HLS");
            return s.attempt == 5 ? "<html>error</html>" : HLS;
            }
        });
        expect(target.equals(result) && s.attempt == 7, "retain exact id after failures");
        expect(assets.size() == 4, "skip history and duplicate");
        s.history.add(target);
        expect(Picker.pick(s, url -> video(target)) == null && s.attempt == 8, "never reset history");
        try {
            Picker.pick(s, url -> {
                if (url.endsWith("/random")) s.stop = true;
                return video("4");
            });
            throw new AssertionError("cancelled search cannot return a result");
        } catch (InterruptedIOException expected) {}
        System.out.println("Picker offline tests passed");
        if (args.length > 0 && args[0].equals("--live")) {
            State live = new State();
            Picker.Session session = new Picker.Session(live);
            for (int n = 0; n < 4; n++) {
                long before = System.nanoTime();
                String chosen = session.next();
                expect(chosen != null && live.history.add(chosen), "live fresh result");
                Clip clip = session.lastClip();
                expect(clip.id.equals(chosen) && clip.duration > 0 && clip.published > 0
                        && !clip.title.isEmpty(), "live clip metadata");
                System.out.println("Live verification: attempt=" + live.attempt + " fresh=" + session.lastFresh()
                        + " creator=" + !session.lastCreator().isEmpty() + " script=" + !session.lastScript().isEmpty()
                        + " tags=" + !clip.tags.isEmpty()
                        + " ms=" + (System.nanoTime() - before) / 1_000_000L);
            }
        }
    }
}
