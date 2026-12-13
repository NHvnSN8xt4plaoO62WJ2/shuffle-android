package net.ftshuffle.app;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.CookieManager;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class Picker {
    private static final String SITE = "https://faptap.net";
    private static final String VIDEOS = SITE + "/api/videos/";
    private static final int LIMIT = 8;
    private static volatile Catalog SHARED = new Catalog();
    static void resetCatalog(){ SHARED=new Catalog(); }

    public interface Hooks {
        boolean seen(String id);
        void progress(int attempt);
        boolean cancelled();
        default int maxAgeDays() { return 0; }
        default boolean accept(Clip clip) { return true; }
        default boolean acceptPreview(Clip clip) { return true; }
    }

    interface Fetch {
        default void beginDraw() {}
        String get(String url) throws IOException;
        default boolean hasSegment(String url) throws IOException { return false; }
    }

    private Picker() {}

    public static final class RateLimited extends IOException {
        public RateLimited() { super("HTTP 429"); }
    }

    // Only public IDs cross lane boundaries. Each worker fetches details with its own cookies.
    static final class Catalog {
        private static final int PAGE_SIZE = 24;
        private static final int MAX_PAGES = 48;
        private static final long REFRESH = 600_000_000_000L;
        private final ArrayDeque<String> block = new ArrayDeque<>();
        private final Set<String> assigned = new HashSet<>();
        private int page = 1, turn, ageEndDays;
        private boolean filtered;
        private long refreshAt, retryAt, limitedUntil, nextFallback;

        synchronized boolean preferFresh() throws RateLimited {
            long now = System.nanoTime();
            if (limitedUntil != 0 && limitedUntil - now > 0) throw new RateLimited();
            turn = (turn + 1) % 20;
            return turn != 0;
        }

        synchronized boolean claim(String id) { return assigned.add(id); }

        synchronized boolean allowFallback(int days) {
            long now = System.nanoTime();
            if (days <= 0 && !filtered) return true;
            if (days > 0 && ageEndDays >= days && block.isEmpty()) return false;
            // A missing catalog is not proof of age. Try random occasionally, across all four lanes.
            if (nextFallback != 0 && nextFallback - now > 0) return false;
            nextFallback = now + 15_000_000_000L;
            return true;
        }

        synchronized String nextId(Hooks h, Fetch fetch) throws IOException {
            check(h);
            long now = System.nanoTime();
            if (limitedUntil != 0 && limitedUntil - now > 0) throw new RateLimited();
            if (retryAt != 0 && retryAt - now > 0) return null;
            int days = h.maxAgeDays();
            boolean refresh = (refreshAt != 0 && now - refreshAt >= 0)
                    || (ageEndDays > 0 && (days == 0 || ageEndDays < days));
            // Skip already queued/seen entries before fetching per-video metadata.
            int pagesRead = 0;
            while (true) {
                if (!refresh) {
                    while (!block.isEmpty()) {
                        check(h);
                        String id = block.removeFirst();
                        if (claim(id) && !h.seen(id)) return id;
                    }
                    if (page > MAX_PAGES || pagesRead >= 2) return null;
                }
                int requesting = refresh ? 1 : page;
                String url = SITE + "/api/videos?limit=" + PAGE_SIZE + "&page=" + requesting
                        + "&order_by=created_at.desc";
                JSONArray items;
                try {
                    items = new JSONObject(fetch.get(url)).getJSONObject("data").getJSONArray("videos");
                } catch (RateLimited e) {
                    limitedUntil = System.nanoTime() + 120_000_000_000L;
                    throw e;
                } catch (IOException | JSONException e) {
                    check(h);
                    retryAt = System.nanoTime() + 60_000_000_000L;
                    return null;
                }
                check(h);
                pagesRead++;
                if (refresh || refreshAt == 0) refreshAt = now + REFRESH;
                if (refresh && page > MAX_PAGES) {
                    page = 1;
                    ageEndDays = 0;
                    filtered = false;
                    assigned.clear();
                }
                if (requesting == page) {
                    page = items.length() < PAGE_SIZE ? MAX_PAGES + 1 : page + 1;
                }
                ArrayList<String> ids = new ArrayList<>();
                boolean allOld = days > 0 && items.length() > 0;
                for (int i = 0; i < items.length(); i++) {
                    JSONObject video = items.optJSONObject(i);
                    if (video == null) { allOld = false; continue; }
                    long published = publishedAt(video);
                    if (tooOld(published, days)) continue;
                    allOld = false;
                    if (video.optBoolean("is_private") || video.optBoolean("is_softdeleted")) continue;
                    String id = video.optString("id", "");
                    if (!id.matches("[0-9]{1,20}") || assigned.contains(id)) continue;
                    // A partial preview still gets a detail request before filters are enforced.
                    if (published > 0 && video.optInt("duration", 0) > 0 && video.optJSONArray("tags") != null
                            && !h.acceptPreview(metadata(video, id, "", published))) {
                        filtered = true;
                        continue;
                    }
                    ids.add(id);
                }
                if (allOld) {
                    ageEndDays = days;
                    page = MAX_PAGES + 1;
                }
                Collections.shuffle(ids);
                for (String id : ids) block.addFirst(id);
                refresh = false;
            }
        }
    }

    /** One sequential queue worker. Session cookies never leave this instance. */
    public static final class Session {
        private final Hooks hooks;
        private final Fetch fetch;
        private final Catalog catalog;
        private boolean initialized;
        private Clip lastClip;
        private boolean fresh;

        public Session(Hooks hooks) { this(hooks, new Guest(hooks), SHARED); }
        public Clip lastClip() { return lastClip; }
        public String lastCreator() { return lastClip == null ? "" : lastClip.creator; }
        public String lastScript() { return lastClip == null ? "" : lastClip.scriptId; }
        public boolean lastFresh() { return fresh; }

        Session(Hooks hooks, Fetch fetch) {
            this(hooks, fetch, new Catalog());
        }

        Session(Hooks hooks, Fetch fetch, Catalog catalog) {
            this.hooks = hooks;
            this.fetch = fetch;
            this.catalog = catalog;
        }

        public String next() throws IOException {
            lastClip = null;
            fresh = false;
            check(hooks);
            fetch.beginDraw();
            if (!initialized) {
                fetch.get(SITE + "/");
                check(hooks);
                fetch.get(SITE + "/api/session");
                initialized = true;
            }
            return draw(this);
        }
    }

    public static String pick(Hooks h) throws IOException {
        return new Session(h).next();
    }

    static String pick(Hooks h, Fetch fetch) throws IOException {
        return new Session(h, fetch).next();
    }

    private static long publishedAt(JSONObject video) {
        try {
            return Instant.parse(video.optString("created_at", "")).toEpochMilli();
        } catch (DateTimeParseException | ArithmeticException e) { return 0; }
    }

    private static boolean tooOld(long published, int days) {
        return days > 0 && published > 0 && published < System.currentTimeMillis() - days * 86_400_000L;
    }

    private static Clip metadata(JSONObject video, String id, String scriptId, long published) {
        JSONObject user = video.optJSONObject("user");
        String creator = user == null ? "" : user.optString("id", "");
        StringBuilder tags = new StringBuilder();
        JSONArray entries = video.optJSONArray("tags");
        if (entries != null) {
            for (int i = 0; i < entries.length(); i++) {
                JSONObject entry = entries.optJSONObject(i);
                if (entry == null) continue;
                String tag = entry.optString("name", "").replace(',', ' ').trim();
                if (tag.isEmpty()) continue;
                if (tags.length() > 0) tags.append(',');
                tags.append(tag);
            }
        }
        return new Clip(id, creator.matches("[0-9]+") ? creator : "", scriptId,
                video.optString("name", "").trim(), tags.toString(),
                Math.max(0, video.optInt("duration", 0)), published);
    }

    private static String draw(Session session) throws IOException {
        Hooks h = session.hooks;
        Fetch fetch = session.fetch;
        Catalog catalog = session.catalog;
        boolean preferFresh = catalog.preferFresh();
        for (int attempt = 1; attempt <= LIMIT; attempt++) {
            check(h);
            h.progress(attempt);
            check(h);
            try {
                String expected = preferFresh ? catalog.nextId(h, fetch) : null;
                check(h);
                if (expected == null && !catalog.allowFallback(h.maxAgeDays())) {
                    if (preferFresh) return null;
                    preferFresh = true;
                    continue;
                }
                if (h.maxAgeDays() > 0) preferFresh = true;
                String json = fetch.get(VIDEOS + (expected == null ? "random" : expected));
                check(h);
                JSONObject video = new JSONObject(json).getJSONObject("data");
                String id = video.getString("id");
                if (!id.matches("[0-9]{1,20}")
                        || (expected != null ? !expected.equals(id) : !catalog.claim(id) || h.seen(id))
                        || video.optString("stream_url_selfhosted", "").trim().isEmpty()
                        || video.optBoolean("is_private") || video.optBoolean("is_softdeleted")) continue;
                JSONObject script = video.getJSONObject("script");
                String path = script.getString("url");
                int count = script.getInt("total_actions");
                if (!path.matches("scripts/[0-9]{1,20}\\.csv") || count < 2) continue;
                check(h);
                long published = publishedAt(video);
                if (tooOld(published, h.maxAgeDays())) continue;
                String scriptId = path.substring("scripts/".length(), path.length() - ".csv".length());
                Clip clip = metadata(video, id, scriptId, published);
                if (!h.accept(clip)) continue;
                check(h);
                if (!validCsv(fetch.get(SITE + "/api/assets/" + path), count)) continue;
                check(h);
                JSONArray sources = new JSONObject(fetch.get(VIDEOS + id + "/bunny-sources")).getJSONArray("data");
                String playlist = null;
                for (int i = 0; i < sources.length(); i++) {
                    JSONObject source = sources.optJSONObject(i);
                    if (source == null || !"hls".equals(source.optString("format"))) continue;
                    String url = source.optString("url");
                    if (!cdn(url)) continue;
                    if (playlist == null) playlist = url;
                    if ("720".equals(source.optString("quality"))) {
                        playlist = url;
                        break;
                    }
                }
                check(h);
                if (playlist == null) continue;
                String first = firstSegment(playlist, fetch.get(playlist));
                check(h);
                if (first != null && fetch.hasSegment(first)) {
                    check(h);
                    session.lastClip = clip;
                    session.fresh = expected != null;
                    return id;
                }
            } catch (JSONException | CandidateFailure ignored) {
                // One unavailable script or stream must not abort the whole draw.
            }
        }
        check(h);
        return null;
    }

    private static void check(Hooks h) throws InterruptedIOException {
        if (h.cancelled() || Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
    }

    static boolean cdn(String url) {
        try {
            URI u = URI.create(url);
            return "https".equals(u.getScheme()) && u.getHost() != null
                    && u.getHost().endsWith(".b-cdn.net") && u.getRawUserInfo() == null
                    && (u.getPort() == -1 || u.getPort() == 443)
                    && u.getPath().endsWith(".m3u8") && u.getRawFragment() == null;
        } catch (IllegalArgumentException ex) { return false; }
    }

    static boolean validCsv(String text, int expected) {
        int rows = 0, prior = -1;
        int pos = text.startsWith("\ufeff") ? 1 : 0;
        while (pos < text.length()) {
            int newline = text.indexOf('\n', pos);
            int end = newline < 0 ? text.length() : newline;
            if (end > pos && text.charAt(end - 1) == '\r') end--;
            int comma = text.indexOf(',', pos);
            if (comma <= pos || comma >= end - 1 || end - pos > 14) return false;
            try {
                int time = Integer.parseInt(text.substring(pos, comma));
                int value = Integer.parseInt(text.substring(comma + 1, end));
                if (time < 0 || time < prior || value < 0 || value > 100) return false;
                prior = time;
            } catch (NumberFormatException e) { return false; }
            rows++;
            if (newline < 0) break;
            pos = newline + 1;
        }
        return rows == expected && rows >= 2 && prior > 0;
    }

    static String firstSegment(String playlist, String text) {
        if (!text.startsWith("#EXTM3U\n") && !text.startsWith("#EXTM3U\r\n")) return null;
        boolean duration = false;
        for (String line : text.split("\n", 64)) {
            line = line.trim();
            if (line.startsWith("#EXTINF:")) {
                int comma = line.indexOf(',');
                if (comma < 9) return null;
                try {
                    double seconds = Double.parseDouble(line.substring(8, comma));
                    duration = seconds > 0 && !Double.isInfinite(seconds);
                } catch (NumberFormatException e) { return null; }
            } else if (duration && !line.isEmpty() && !line.startsWith("#")) {
                try {
                    URI base = URI.create(playlist);
                    URI segment = base.resolve(line);
                    if (!cdn(playlist) || !"https".equals(segment.getScheme())
                            || !base.getRawAuthority().equals(segment.getRawAuthority())
                            || segment.getRawFragment() != null || !segment.getPath().endsWith(".ts")) return null;
                    return segment.toASCIIString();
                } catch (IllegalArgumentException ex) { return null; }
            }
        }
        return null;
    }

    private static final class CandidateFailure extends IOException {}

    private static final class Guest implements Fetch {
        private final CookieManager cookies = new CookieManager();
        private final Hooks hooks;
        private long deadline;
        private long nextRequest = System.nanoTime();

        Guest(Hooks h) { hooks = h; }

        @Override public void beginDraw() {
            deadline = System.nanoTime() + 40_000_000_000L;
        }

        private void paceCandidate() throws IOException {
            long wait;
            while ((wait = nextRequest - System.nanoTime()) > 0) {
                timeout();
                try {
                    Thread.sleep(Math.min(100, wait / 1_000_000L + 1));
                } catch (InterruptedException stopped) {
                    Thread.currentThread().interrupt();
                    throw new InterruptedIOException();
                }
            }
            nextRequest = System.nanoTime() + 750_000_000L;
        }

        @Override public boolean hasSegment(String url) throws IOException {
            HttpURLConnection conn = (HttpURLConnection)new URL(url).openConnection();
            try {
                conn.setRequestMethod("HEAD");
                conn.setInstanceFollowRedirects(false);
                conn.setUseCaches(false);
                conn.setConnectTimeout(timeout());
                conn.setReadTimeout(timeout());
                int status = conn.getResponseCode();
                if (status == 429) throw new RateLimited();
                timeout();
                String type = conn.getContentType();
                return status == 200 && conn.getContentLengthLong() > 0 && type != null
                        && (type.startsWith("video/") || type.startsWith("application/octet-stream"));
            } finally { conn.disconnect(); }
        }

        private int timeout() throws IOException {
            check(hooks);
            long millis = (deadline - System.nanoTime()) / 1_000_000L;
            if (millis < 1) throw new IOException("Timeout");
            return (int)Math.min(millis, 6500);
        }

        public String get(String url) throws IOException {
            boolean local = url.startsWith(SITE + "/");
            if (!local && !cdn(url)) throw new CandidateFailure();
            if (url.startsWith(VIDEOS) && !url.endsWith("/bunny-sources")) paceCandidate();
            HttpURLConnection conn = (HttpURLConnection)new URL(url).openConnection();
            try {
                conn.setConnectTimeout(timeout());
                conn.setReadTimeout(timeout());
                conn.setInstanceFollowRedirects(false);
                conn.setUseCaches(false);
                if (local) {
                    Map<String, List<String>> headers = cookies.get(URI.create(url), Collections.emptyMap());
                    for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
                        for (String value : entry.getValue()) conn.addRequestProperty(entry.getKey(), value);
                    }
                }
                int status = conn.getResponseCode();
                if (status == 429) throw new RateLimited();
                if (local && (status == 401 || status == 403)) {
                    throw new IOException("HTTP " + status);
                }
                if (status != 200) throw new CandidateFailure();
                if (local) cookies.put(URI.create(url), conn.getHeaderFields());
                try (InputStream input = conn.getInputStream()) {
                    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                    byte[] chunk = new byte[8192];
                    for (;;) {
                        timeout();
                        int size = input.read(chunk);
                        if (size < 0) break;
                        if (bytes.size() + size > 2_000_000) throw new CandidateFailure();
                        bytes.write(chunk, 0, size);
                    }
                    return bytes.toString("UTF-8");
                }
            } finally { conn.disconnect(); }
        }
    }
}
