package dev.redline.keyboard;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Build;
import android.os.PersistableBundle;
import android.os.SystemClock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * Local-only clipboard history tracker (zero network, skips sensitive/password clips).
 * Hardened for Android 10-15 background clipboard restrictions, URI permission safety,
 * thread-safe pinning/persistence, and bounded memory usage.
 */
public final class ClipboardStore {
    private static final int MAX_RECENT = 20;
    private static final int MAX_PINNED = 25;
    private static final int MAX_ITEM_CHARS = 4000;
    private static final String EXTRA_IS_SENSITIVE_COMPAT = "android.content.extra.IS_SENSITIVE";

    private final Context ctx;
    private final RedlinePrefs prefs;
    private final ClipboardManager cm;
    private final Object lock = new Object();
    private final List<String> recent = new ArrayList<>();
    private final List<String> pinned = new ArrayList<>();
    private boolean registered = false;

    // ◈ Sensitive-clip auto-expiry: one-time codes and password/key-looking text leave history
    // after SENSITIVE_TTL_MS unless pinned. Expired text is remembered (bounded) so the same
    // unchanged system clip can't be re-captured back into history.
    private static final long SENSITIVE_TTL_MS = 90_000L;
    private static final int MAX_EXPIRED_MEMORY = 64;
    private final Map<String, Long> sensitiveSince = new HashMap<>();
    private final LinkedHashSet<String> expiredSensitive = new LinkedHashSet<>();

    private final ClipboardManager.OnPrimaryClipChangedListener listener = this::captureCurrent;

    public ClipboardStore(Context ctx, RedlinePrefs prefs) {
        this.ctx = ctx != null ? ctx.getApplicationContext() : null;
        this.prefs = prefs;
        ClipboardManager mgr = null;
        if (this.ctx != null) {
            try {
                mgr = (ClipboardManager) this.ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            } catch (Throwable ignored) {}
        }
        this.cm = mgr;
        if (prefs != null) {
            try {
                List<String> saved = prefs.getPinnedClips();
                if (saved != null) {
                    for (String s : saved) {
                        if (s != null && !s.trim().isEmpty() && s.length() <= MAX_ITEM_CHARS && !this.pinned.contains(s)) {
                            this.pinned.add(s);
                            if (this.pinned.size() >= MAX_PINNED) break;
                        }
                    }
                }
            } catch (Throwable ignored) {}
        }
    }

    public void start() {
        boolean shouldCapture = false;
        synchronized (lock) {
            if (!registered && cm != null) {
                try {
                    cm.addPrimaryClipChangedListener(listener);
                    registered = true;
                    shouldCapture = true;
                } catch (Throwable ignored) {}
            }
        }
        if (shouldCapture) {
            captureCurrent();
        }
    }

    public void stop() {
        synchronized (lock) {
            if (registered && cm != null) {
                try {
                    cm.removePrimaryClipChangedListener(listener);
                } catch (Throwable ignored) {}
                registered = false;
            }
        }
    }

    // While an incognito field is focused, copies are not recorded into history.
    private volatile boolean capturePaused = false;

    public void setCapturePaused(boolean paused) {
        capturePaused = paused;
    }

    // Last text copied while incognito: never let it into history later either.
    private volatile String incognitoClip = null;

    public void captureCurrent() {
        if (cm == null || ctx == null) return;
        String captured = readPrimaryClipTextSafely();
        if (captured == null) return;
        if (capturePaused) {
            incognitoClip = captured;
            return;
        }
        if (captured.equals(incognitoClip)) return;

        synchronized (lock) {
            if (expiredSensitive.contains(captured)) return;
            if (looksSensitive(captured) && !sensitiveSince.containsKey(captured)) {
                sensitiveSince.put(captured, SystemClock.elapsedRealtime());
            }
            recent.remove(captured);
            recent.add(0, captured);
            while (recent.size() > MAX_RECENT) {
                recent.remove(recent.size() - 1);
            }
        }
    }

    private String readPrimaryClipTextSafely() {
        try {
            if (!cm.hasPrimaryClip()) return null;
            ClipData clip = cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) return null;

            // Respect Android 13+ ClipDescription.EXTRA_IS_SENSITIVE and pre-API-33 password manager convention
            ClipDescription desc = clip.getDescription();
            if (desc != null) {
                PersistableBundle extras = desc.getExtras();
                if (extras != null) {
                    if (Build.VERSION.SDK_INT >= 33
                            && extras.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false)) {
                        return null;
                    }
                    if (extras.getBoolean(EXTRA_IS_SENSITIVE_COMPAT, false)) {
                        return null;
                    }
                }
            }

            ClipData.Item item = clip.getItemAt(0);
            if (item == null) return null;

            // Prefer direct text without triggering content:// URI opens (which throw SecurityException or block)
            CharSequence cs = item.getText();
            if (cs == null && item.getUri() == null) {
                cs = item.coerceToText(ctx);
            }
            if (cs == null) return null;

            String text = cs.toString();
            if (text.isEmpty() || text.trim().isEmpty() || text.length() > MAX_ITEM_CHARS) {
                return null;
            }
            return text;
        } catch (SecurityException ignored) {
            // Expected on Android 10-15 when IME does not currently hold window focus
            return null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** One-time codes (4-8 digits) and single-token secrets mixing 3+ character classes. */
    static boolean looksSensitive(String s) {
        if (s == null) return false;
        String t = s.trim();
        int n = t.length();
        if (n >= 4 && n <= 8) {
            boolean allDigits = true;
            for (int i = 0; i < n; i++) {
                if (!Character.isDigit(t.charAt(i))) { allDigits = false; break; }
            }
            if (allDigits) return true;
        }
        if (n < 8 || n > 128) return false;
        if (t.contains("://") || t.startsWith("www.")) return false;            // links
        int at = t.indexOf('@');
        if (at > 0 && t.indexOf('.', at) > at) return false;                     // email addresses
        boolean up = false, low = false, dig = false, sym = false;
        for (int i = 0; i < n; i++) {
            char c = t.charAt(i);
            if (Character.isWhitespace(c)) return false;                         // prose, not a secret
            if (Character.isUpperCase(c)) up = true;
            else if (Character.isLowerCase(c)) low = true;
            else if (Character.isDigit(c)) dig = true;
            else sym = true;
        }
        int classes = (up ? 1 : 0) + (low ? 1 : 0) + (dig ? 1 : 0) + (sym ? 1 : 0);
        return dig && classes >= 3;
    }

    private void pruneExpiredLocked() {
        if (sensitiveSince.isEmpty()) return;
        long now = SystemClock.elapsedRealtime();
        Iterator<Map.Entry<String, Long>> it = sensitiveSince.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Long> e = it.next();
            if (now - e.getValue() < SENSITIVE_TTL_MS) continue;
            String k = e.getKey();
            it.remove();
            if (pinned.contains(k)) continue;          // the user chose to keep it
            recent.remove(k);
            expiredSensitive.add(k);
            while (expiredSensitive.size() > MAX_EXPIRED_MEMORY) {
                Iterator<String> first = expiredSensitive.iterator();
                first.next();
                first.remove();
            }
        }
    }

    public String getLatestText() {
        captureCurrent();
        synchronized (lock) {
            pruneExpiredLocked();
            if (!recent.isEmpty()) return recent.get(0);
            if (!pinned.isEmpty()) return pinned.get(0);
            return null;
        }
    }

    public List<String> getAllItems() {
        captureCurrent();
        synchronized (lock) {
            pruneExpiredLocked();
            List<String> out = new ArrayList<>(pinned.size() + recent.size());
            out.addAll(pinned);
            for (String r : recent) {
                if (!pinned.contains(r)) out.add(r);
            }
            return out;
        }
    }

    public boolean isPinned(String item) {
        if (item == null || item.isEmpty()) return false;
        synchronized (lock) {
            return pinned.contains(item);
        }
    }

    public void togglePin(String item) {
        if (item == null || item.trim().isEmpty() || item.length() > MAX_ITEM_CHARS) return;
        List<String> snapshot;
        synchronized (lock) {
            if (pinned.contains(item)) {
                pinned.remove(item);
            } else {
                pinned.add(0, item);
                while (pinned.size() > MAX_PINNED) {
                    pinned.remove(pinned.size() - 1);
                }
            }
            snapshot = new ArrayList<>(pinned);
        }
        if (prefs != null) {
            try {
                prefs.setPinnedClips(snapshot);
            } catch (Throwable ignored) {}
        }
    }

    public void clearRecent() {
        synchronized (lock) {
            for (String k : sensitiveSince.keySet()) {
                if (!pinned.contains(k)) expiredSensitive.add(k);
            }
            sensitiveSince.clear();
            recent.clear();
        }
    }
}
