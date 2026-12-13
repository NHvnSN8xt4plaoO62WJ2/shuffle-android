package net.ftshuffle.app;

import android.content.Context;
import java.util.UUID;

final class KeyCheck {
    private static void must(boolean condition) {
        if (!condition) throw new AssertionError("Handy key storage or URL scope");
    }

    static void run(Context c) throws Exception {
        must(HandyKey.allowed("https://faptap.net/v/9999999999999999999"));
        for (String url : new String[]{null, "http://faptap.net/v/1", "https://faptap.net.evil.example/v/1",
                "https://faptap.net@evil.example/v/1", "https://other.example/v/1", "https://faptap.net/",
                "https://faptap.net/v/1/x", "https://faptap.net/v/1?x=3", "https://faptap.net/v/%2f1"}) {
            must(!HandyKey.allowed(url));
        }
        String example = UUID.randomUUID().toString().replace("-", "");
        HandyKey h = new HandyKey(c, true);
        try {
            must(h.forget() && !h.present());
            must(!h.save(example.substring(0,4)) && !h.save(example + "'") && !h.save(example + example + "a"));
            must(h.save(example) && h.present());
            HandyKey reopened = new HandyKey(c, true);
            must(example.equals(reopened.read()));
            must(reopened.save(example.substring(0,5)) && example.substring(0,5).equals(h.read()));
        } finally { must(h.forget() && !h.present() && h.read() == null); }
    }
}
