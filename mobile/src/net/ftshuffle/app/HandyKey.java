package net.ftshuffle.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.text.InputType;
import android.util.Base64;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.webkit.WebView;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.Toast;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class HandyKey {
    private static final String FIELD = "encrypted";
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final WeakHashMap<WebView,String> attempts = new WeakHashMap<>();
    private static int revision;
    private final String alias;
    private final SharedPreferences prefs;

    HandyKey(Context c) { this(c, false); }

    HandyKey(Context c, boolean test) {
        alias = c.getPackageName() + (test ? ".qa.handyk.v1" : ".handyk.v1");
        prefs = c.getSharedPreferences(alias, Context.MODE_PRIVATE);
    }

    boolean present() { return prefs.contains(FIELD); }

    static boolean allowed(String url) {
        return url != null && url.matches("https://faptap[.]net/v/[0-9]{1,20}");
    }

    private static boolean valid(String text) {
        return text != null && text.matches("[A-Za-z0-9]{5,64}");
    }

    private SecretKey secret(boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        SecretKey existing = (SecretKey) store.getKey(alias, null);
        if (existing != null || !create) return existing;
        KeyGenerator gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(alias,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build());
        return gen.generateKey();
    }

    boolean save(String value) throws Exception {
        if (!valid(value)) return false;
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, secret(true));
        byte[] raw = value.getBytes(StandardCharsets.US_ASCII);
        try {
            String encoded = Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + "."
                    + Base64.encodeToString(cipher.doFinal(raw), Base64.NO_WRAP);
            return prefs.edit().putString(FIELD, encoded).commit();
        } finally { Arrays.fill(raw, (byte)0); }
    }

    String read() throws Exception {
        String encoded = prefs.getString(FIELD, null);
        if (encoded == null) return null;
        int split = encoded.indexOf('.');
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, secret(false), new GCMParameterSpec(128,
                Base64.decode(encoded.substring(0, split), Base64.NO_WRAP)));
        byte[] raw = cipher.doFinal(Base64.decode(encoded.substring(split + 1), Base64.NO_WRAP));
        try {
            String value = new String(raw, StandardCharsets.US_ASCII);
            return valid(value) ? value : null;
        } finally { Arrays.fill(raw, (byte)0); }
    }

    boolean forget() { return prefs.edit().remove(FIELD).commit(); }

    void edit(Activity a, Runnable saved, Runnable closed) {
        boolean has = present();
        EditText field = new EditText(a);
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        field.setSaveEnabled(false);
        field.setHint(has ? "New connection key" : "Connection key");
        int pad = Math.round(24 * a.getResources().getDisplayMetrics().density);
        FrameLayout input = new FrameLayout(a);
        input.setPadding(pad, 0, pad, 0);
        input.addView(field, FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        AlertDialog.Builder builder = new AlertDialog.Builder(a)
                .setTitle(has ? "Handy key saved" : "Connect Handy")
                .setMessage("Shuffle encrypts your key on this device and shares it with FapTap to connect. The site keeps its own copy in the built-in browser."
                        + (has ? "\n\nForget removes only the copy saved by Shuffle. FapTap may still connect." : ""))
                .setView(input)
                .setPositiveButton("Save", null)
                .setNegativeButton("Cancel", null);
        if (has) builder.setNeutralButton("Forget", null);
        AlertDialog dialog = builder.create();
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.setOnDismissListener(d -> {field.getText().clear();closed.run();});
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String value = field.getText().toString().trim();
            if (!valid(value)) {
                field.setError("Use 5 to 64 English letters or digits.");
                return;
            }
            dialog.dismiss();
            change(a, value, saved);
        });
        if (has) dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            dialog.dismiss();
            change(a, null, saved);
        });
    }

    private void change(Activity a, String value, Runnable saved) {
        revision++;
        IO.execute(() -> {
            boolean ok;
            try { ok = value == null ? forget() : save(value); }
            catch (Exception e) { ok = false; }
            boolean success = ok;
            a.runOnUiThread(() -> {
                attempts.clear();
                if (a.isFinishing() || a.isDestroyed()) return;
                if (success) saved.run();
                else Toast.makeText(a, "Could not update your Handy key.", Toast.LENGTH_SHORT).show();
            });
        });
    }

    void restore(WebView web) {
        if (web == null || !present()) return;
        String url = web.getUrl();
        if (!allowed(url) || url.equals(attempts.get(web))) return;
        // A broken page can lose its own settings on every load.
        attempts.put(web, url);
        int ticket = revision;
        IO.execute(() -> {
            String value;
            try { value = read(); }
            catch (Exception e) { value = null; }
            if (value == null) return;
            String js = "(()=>{if(window!==top||location.origin!=='https://faptap.net'||location.pathname!=='"
                    + url.substring("https://faptap.net".length()) + "'||location.href!=='" + url + "')return false;"
                    + "try{const k='" + value + "';let h=JSON.parse(localStorage.getItem('handy')||'{}');"
                    + "if(!h||typeof h!=='object'||Array.isArray(h))h={};"
                    + "if(h.key===k)return false;h.key=k;localStorage.setItem('handy',JSON.stringify(h));"
                    + "return true}catch{return false}})()";
            web.post(() -> {
                if (ticket != revision || !web.isAttachedToWindow() || !url.equals(web.getUrl())) return;
                web.evaluateJavascript(js, changed -> {
                    if ("true".equals(changed) && ticket == revision && web.isAttachedToWindow()
                            && url.equals(web.getUrl())) web.reload();
                });
            });
        });
    }
}
