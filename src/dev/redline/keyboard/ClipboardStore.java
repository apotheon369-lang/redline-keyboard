package dev.redline.keyboard;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PersistableBundle;
import android.os.SystemClock;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Local-only clipboard history tracker (v4.0.0 APEX — zero network, privacy-hardened).
 * Features SHA-256-hashed expired/incognito blocklists (zero plaintext secrets retained in RAM),
 * incognito pause-snapshot & resume verification, proactive Handler TTL expiry pruning (90s),
 * expanded sensitive-pattern detection (spaced/hyphenated OTPs, Luhn PANs, JWT/API tokens,
 * strong digit-less passwords), O(1) LinkedHashSet deduplication, zero Binder IPC in UI getters,
 * serialized pin persistence, single-item deletion, and instant search.
 */
public final class ClipboardStore {
    private static final int MAX_RECENT = 20;
    private static final int MAX_PINNED = 25;
    private static final int MAX_ITEM_CHARS = 4000;
    private static final long SENSITIVE_TTL_MS = 90_000L;
    private static final int MAX_EXPIRED_MEMORY = 64;
    private static final String EXTRA_IS_SENSITIVE_COMPAT = "android.content.extra.IS_SENSITIVE";
    private static final char[] HEX_DIGITS = "0123456789abcdef".toCharArray();

    private final Context ctx;
    private final RedlinePrefs prefs;
    private final ClipboardManager cm;
    private final Object lock = new Object();
    private final Handler expiryHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService refreshExecutor;

    // Stored oldest -> newest for O(1) move-to-front (remove + add) and O(1) oldest eviction.
    // Reversed to newest -> oldest when returned to UI or persisted.
    private final LinkedHashSet<String> recent = new LinkedHashSet<>();
    private final LinkedHashSet<String> pinned = new LinkedHashSet<>();
    private final Map<String, Long> sensitiveSince = new HashMap<>();

    // Bounded SHA-256 hex digests: never retain plaintext expired or incognito secrets in RAM
    private final LinkedHashSet<String> expiredSensitiveHashes = new LinkedHashSet<>();
    private final LinkedHashSet<String> incognitoBlockedHashes = new LinkedHashSet<>();

    private boolean registered = false;
    private volatile boolean capturePaused = false;
    private boolean pendingResumeCheck = false;
    private boolean sawClipChangeWhilePaused = false;
    private String preIncognitoClipHash = null;
    private long preIncognitoTimestampMs = -1L;
    private long pausedAtWallMs = 0L;
    private String lastObservedClipHash = null;
    private long lastObservedTimestampMs = -1L;

    private final Runnable proactivePruneTask = this::runProactivePrune;
    private final ClipboardManager.OnPrimaryClipChangedListener listener = this::onPrimaryClipChanged;

    private static final class ClipSnapshot {
        final String text;
        final long timestampMs;

        ClipSnapshot(String text, long timestampMs) {
            this.text = text;
            this.timestampMs = timestampMs;
        }
    }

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
        this.refreshExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "redline-clip-sync");
            t.setDaemon(true);
            return t;
        });

        if (prefs != null) {
            try {
                List<String> saved = prefs.getPinnedClipsReadOnly();
                if (saved != null && !saved.isEmpty()) {
                    // saved is newest-first; load oldest-first into LinkedHashSet (capped at MAX_PINNED)
                    int limit = Math.min(saved.size(), MAX_PINNED);
                    List<String> validNewestFirst = new ArrayList<>(limit);
                    LinkedHashSet<String> seen = new LinkedHashSet<>(limit * 2);
                    for (String s : saved) {
                        if (s != null && !s.trim().isEmpty() && s.length() <= MAX_ITEM_CHARS && seen.add(s)) {
                            validNewestFirst.add(s);
                            if (validNewestFirst.size() >= MAX_PINNED) break;
                        }
                    }
                    for (int i = validNewestFirst.size() - 1; i >= 0; i--) {
                        this.pinned.add(validNewestFirst.get(i));
                    }
                }
            } catch (Throwable ignored) {}
        }
    }

    public void start() {
        boolean shouldInitialSync = false;
        synchronized (lock) {
            if (!registered && cm != null) {
                try {
                    cm.addPrimaryClipChangedListener(listener);
                    registered = true;
                    shouldInitialSync = true;
                } catch (Throwable ignored) {}
            }
            scheduleNextPruneLocked();
        }
        if (shouldInitialSync) {
            captureCurrentAsync();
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
            expiryHandler.removeCallbacks(proactivePruneTask);
        }
        try {
            refreshExecutor.shutdownNow();
        } catch (Throwable ignored) {}
    }

    public void setCapturePaused(boolean paused) {
        if (capturePaused == paused) {
            return;
        }
        if (paused) {
            ClipSnapshot before = readPrimaryClipSafely();
            String beforeHash = (before != null) ? sha256Hex(before.text) : null;
            long beforeTs = (before != null) ? before.timestampMs : -1L;
            long wallNow = System.currentTimeMillis();
            synchronized (lock) {
                if (!capturePaused) {
                    if (pendingResumeCheck) {
                        if (before != null) {
                            evaluatePendingResumeLocked(before);
                            capturePaused = true;
                            sawClipChangeWhilePaused = false;
                            preIncognitoClipHash = beforeHash;
                            preIncognitoTimestampMs = beforeTs;
                            pausedAtWallMs = wallNow;
                        } else {
                            // Still unfocused across back-to-back private fields: retain original pause snapshot.
                            capturePaused = true;
                            pendingResumeCheck = false;
                        }
                    } else {
                        capturePaused = true;
                        sawClipChangeWhilePaused = false;
                        if (before != null) {
                            preIncognitoClipHash = beforeHash;
                            preIncognitoTimestampMs = beforeTs;
                        } else {
                            preIncognitoClipHash = lastObservedClipHash;
                            preIncognitoTimestampMs = lastObservedTimestampMs;
                        }
                        pausedAtWallMs = wallNow;
                    }
                }
            }
            return;
        }

        // Resuming from incognito: inspect current clip BEFORE re-enabling capture so any
        // secret copied while background/incognito reads were blocked is permanently hashed out.
        // If IME lacks window focus on Android 10-15 (after == null), keep pendingResumeCheck=true
        // and enforce verification on the first non-null readPrimaryClipSafely() in captureCurrent().
        ClipSnapshot after = readPrimaryClipSafely();
        synchronized (lock) {
            if (capturePaused) {
                capturePaused = false;
                if (after != null) {
                    evaluatePendingResumeLocked(after);
                } else {
                    pendingResumeCheck = true;
                }
            }
        }
    }

    private void evaluatePendingResumeLocked(ClipSnapshot snap) {
        String afterHash = sha256Hex(snap.text);
        boolean createdDuringPause = snap.timestampMs > 0L && snap.timestampMs >= pausedAtWallMs;
        boolean timestampChanged = preIncognitoTimestampMs > 0L
                && snap.timestampMs > 0L
                && snap.timestampMs != preIncognitoTimestampMs;
        // Conservative: when pre-incognito snapshot was empty or unreadable, treat any post-incognito
        // clip as potentially created during incognito and hash-block it.
        boolean hashChanged = (preIncognitoClipHash == null) || !afterHash.equals(preIncognitoClipHash);
        if (sawClipChangeWhilePaused || createdDuringPause || timestampChanged || hashChanged) {
            addBoundedHashLocked(incognitoBlockedHashes, afterHash);
        }
        pendingResumeCheck = false;
        sawClipChangeWhilePaused = false;
        preIncognitoClipHash = null;
        preIncognitoTimestampMs = -1L;
        pausedAtWallMs = 0L;
    }

    private void onPrimaryClipChanged() {
        synchronized (lock) {
            if (capturePaused || pendingResumeCheck) {
                sawClipChangeWhilePaused = true;
            }
        }
        captureCurrent();
    }

    private void captureCurrentAsync() {
        try {
            if (!refreshExecutor.isShutdown()) {
                refreshExecutor.execute(this::captureCurrent);
            }
        } catch (Throwable ignored) {}
    }

    public void captureCurrent() {
        if (cm == null || ctx == null) return;
        ClipSnapshot snap = readPrimaryClipSafely();
        synchronized (lock) {
            pruneExpiredLocked();
            if (snap == null) {
                if (capturePaused || pendingResumeCheck) {
                    sawClipChangeWhilePaused = true;
                }
                return;
            }
            String captured = snap.text;
            String hash = sha256Hex(captured);
            if (capturePaused) {
                sawClipChangeWhilePaused = true;
                addBoundedHashLocked(incognitoBlockedHashes, hash);
                return;
            }
            if (pendingResumeCheck) {
                evaluatePendingResumeLocked(snap);
            }
            lastObservedClipHash = hash;
            lastObservedTimestampMs = snap.timestampMs;
            if (incognitoBlockedHashes.contains(hash) || expiredSensitiveHashes.contains(hash)) {
                return;
            }

            if (looksSensitive(captured) && !sensitiveSince.containsKey(captured)) {
                sensitiveSince.put(captured, SystemClock.elapsedRealtime());
            }

            // O(1) dedup + move-to-most-recent (tail of LinkedHashSet)
            recent.remove(captured);
            recent.add(captured);
            while (recent.size() > MAX_RECENT) {
                Iterator<String> oldestIt = recent.iterator();
                String evicted = oldestIt.next();
                oldestIt.remove();
                if (!pinned.contains(evicted)) {
                    sensitiveSince.remove(evicted);
                }
            }
            scheduleNextPruneLocked();
        }
    }

    private ClipSnapshot readPrimaryClipSafely() {
        if (cm == null || ctx == null) return null;
        try {
            if (!cm.hasPrimaryClip()) return null;
            ClipData clip = cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) return null;

            long ts = -1L;
            ClipDescription desc = clip.getDescription();
            if (desc != null) {
                ts = desc.getTimestamp();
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

            // Ignore raw intent:// URIs and content:// URIs (avoid SecurityException / intent leaks)
            CharSequence cs = item.getText();
            if (cs == null && item.getUri() == null && item.getIntent() == null) {
                cs = item.coerceToText(ctx);
            }
            if (cs == null) return null;

            String text = cs.toString();
            if (text.isEmpty() || text.trim().isEmpty() || text.length() > MAX_ITEM_CHARS) {
                return null;
            }
            return new ClipSnapshot(text, ts);
        } catch (SecurityException ignored) {
            // Expected on Android 10-15 when IME does not currently hold window focus
            return null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * Detects sensitive secrets that should auto-expire from clipboard history:
     * - Plain, spaced, or hyphenated 4-8 digit OTP codes
     * - Luhn-valid 13-19 digit payment card numbers (plain, spaced, or hyphenated)
     * - JWTs (eyJ... with 2 dots), Bearer tokens, and known API key prefixes (including >128 chars)
     * - Long high-entropy single-token secrets (>128 chars)
     * - Passwords mixing 3+ char classes with digits, or strong digit-less passwords (upper+lower+symbol)
     */
    static boolean looksSensitive(String s) {
        if (s == null) return false;
        String t = s.trim();
        int n = t.length();
        if (n < 4) return false;

        // 1. Bearer token ("Bearer <token>")
        if (n >= 23 && (t.startsWith("Bearer ") || t.startsWith("bearer "))) {
            String tok = t.substring(7).trim();
            if (tok.length() >= 16 && !containsWhitespace(tok)) {
                return true;
            }
        }

        // 2. Plain / spaced / hyphenated OTP (4..8 digits) or Luhn payment card (13..19 digits)
        if (n <= 24) {
            int digitCount = 0;
            boolean digitsAndSepOnly = true;
            for (int i = 0; i < n; i++) {
                char c = t.charAt(i);
                if (c >= '0' && c <= '9') {
                    digitCount++;
                } else if (c != ' ' && c != '-') {
                    digitsAndSepOnly = false;
                    break;
                }
            }
            if (digitsAndSepOnly) {
                if (digitCount >= 4 && digitCount <= 8) {
                    return true;
                }
                if (digitCount >= 13 && digitCount <= 19 && passesLuhn(t)) {
                    return true;
                }
            }
        }

        if (n < 8) return false;

        // Exclude URLs
        if (t.contains("://") || t.startsWith("www.")) return false;
        if (containsWhitespace(t)) return false;

        // 3. JWT (eyJ<hdr>.<payload>.<sig>)
        if (n >= 24 && t.startsWith("eyJ")) {
            int dot1 = t.indexOf('.');
            if (dot1 > 4) {
                int dot2 = t.indexOf('.', dot1 + 1);
                if (dot2 > dot1 + 4 && dot2 < n - 1) {
                    return true;
                }
            }
        }

        // 4. Known API key / personal access token prefixes (any length up to MAX_ITEM_CHARS)
        if (hasKnownSecretPrefix(t)) {
            return true;
        }

        // Exclude plain email addresses (local@domain.tld without password-only symbols)
        int at = t.indexOf('@');
        if (at > 0 && t.indexOf('.', at) > at && isPlausibleEmail(t)) {
            return false;
        }

        // Exclude simple unix/windows file paths
        if (t.startsWith("/") || t.startsWith("./") || t.startsWith("~/")) {
            return false;
        }

        // 5. Character-class & entropy analysis (supports tokens >128 chars too)
        boolean up = false, low = false, dig = false, sym = false;
        boolean hasNonIdentSym = false;
        int symCount = 0;
        for (int i = 0; i < n; i++) {
            char c = t.charAt(i);
            if (Character.isUpperCase(c)) {
                up = true;
            } else if (Character.isLowerCase(c)) {
                low = true;
            } else if (Character.isDigit(c)) {
                dig = true;
            } else {
                sym = true;
                symCount++;
                if (c != '_' && c != '-' && c != '.') {
                    hasNonIdentSym = true;
                }
            }
        }
        int classes = (up ? 1 : 0) + (low ? 1 : 0) + (dig ? 1 : 0) + (sym ? 1 : 0);

        // Long single-token secret (>128 chars, e.g. base64 key / OAuth token / API secret)
        if (n > 128) {
            return classes >= 3 || (dig && (up || low));
        }

        // Standard password: digits + 3+ classes
        if (dig && classes >= 3) {
            return true;
        }

        // Strong digit-less password: upper + lower + non-identifier symbol (or >= 2 symbols) & length >= 10
        if (n >= 10 && up && low && sym && (hasNonIdentSym || symCount >= 2)) {
            return true;
        }

        return false;
    }

    private static boolean hasKnownSecretPrefix(String t) {
        if (t.length() < 16) return false;
        return t.startsWith("sk_")
                || t.startsWith("sk-")
                || t.startsWith("pk_live_")
                || t.startsWith("rk_live_")
                || t.startsWith("ghp_")
                || t.startsWith("gho_")
                || t.startsWith("ghu_")
                || t.startsWith("ghs_")
                || t.startsWith("ghr_")
                || t.startsWith("github_pat_")
                || t.startsWith("glpat-")
                || t.startsWith("xoxb-")
                || t.startsWith("xoxp-")
                || t.startsWith("xoxa-")
                || t.startsWith("AKIA")
                || t.startsWith("ASIA")
                || t.startsWith("AIza");
    }

    private static boolean containsWhitespace(String s) {
        for (int i = 0, len = s.length(); i < len; i++) {
            if (Character.isWhitespace(s.charAt(i))) return true;
        }
        return false;
    }

    private static boolean isPlausibleEmail(String s) {
        int atCount = 0;
        for (int i = 0, len = s.length(); i < len; i++) {
            char c = s.charAt(i);
            if (c == '@') {
                atCount++;
                if (atCount > 1) return false;
            } else if (!Character.isLetterOrDigit(c)
                    && c != '.' && c != '_' && c != '-' && c != '+') {
                return false;
            }
        }
        return atCount == 1;
    }

    private static boolean passesLuhn(String s) {
        int sum = 0;
        boolean dbl = false;
        int digits = 0;
        for (int i = s.length() - 1; i >= 0; i--) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') continue;
            int d = c - '0';
            if (dbl) {
                d *= 2;
                if (d > 9) d -= 9;
            }
            sum += d;
            dbl = !dbl;
            digits++;
        }
        return digits >= 13 && digits <= 19 && (sum % 10 == 0);
    }

    private void runProactivePrune() {
        synchronized (lock) {
            pruneExpiredLocked();
            scheduleNextPruneLocked();
        }
    }

    private void scheduleNextPruneLocked() {
        expiryHandler.removeCallbacks(proactivePruneTask);
        if (sensitiveSince.isEmpty()) return;
        long now = SystemClock.elapsedRealtime();
        long minRemaining = Long.MAX_VALUE;
        for (Long since : sensitiveSince.values()) {
            long rem = SENSITIVE_TTL_MS - (now - since);
            if (rem < minRemaining) {
                minRemaining = rem;
            }
        }
        long delay = Math.max(50L, minRemaining);
        expiryHandler.postDelayed(proactivePruneTask, delay);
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
            recent.remove(k);
            addBoundedHashLocked(expiredSensitiveHashes, sha256Hex(k));
        }
    }

    private static void addBoundedHashLocked(LinkedHashSet<String> set, String hash) {
        if (hash == null || hash.isEmpty()) return;
        set.remove(hash);
        set.add(hash);
        while (set.size() > MAX_EXPIRED_MEMORY) {
            Iterator<String> first = set.iterator();
            first.next();
            first.remove();
        }
    }

    /** Returns the most recent clip from memory cache (zero synchronous Binder IPC). */
    public String getLatestText() {
        synchronized (lock) {
            pruneExpiredLocked();
            String lastRecent = getLastElement(recent);
            if (lastRecent != null) return lastRecent;
            return getLastElement(pinned);
        }
    }

    /** Returns pinned (newest first) followed by unpinned recent (newest first), zero Binder IPC. */
    public List<String> getAllItems() {
        synchronized (lock) {
            pruneExpiredLocked();
            List<String> out = new ArrayList<>(pinned.size() + recent.size());
            appendReversed(pinned, out, null);
            appendReversed(recent, out, pinned);
            return out;
        }
    }

    /** Case-insensitive search across pinned and recent clipboard items (zero Binder IPC). */
    public List<String> search(String query) {
        if (query == null || query.trim().isEmpty()) {
            return getAllItems();
        }
        String needle = query.trim().toLowerCase(Locale.ROOT);
        synchronized (lock) {
            pruneExpiredLocked();
            List<String> out = new ArrayList<>();
            List<String> all = new ArrayList<>(pinned.size() + recent.size());
            appendReversed(pinned, all, null);
            appendReversed(recent, all, pinned);
            for (String item : all) {
                if (item.toLowerCase(Locale.ROOT).contains(needle)) {
                    out.add(item);
                }
            }
            return out;
        }
    }

    /** Removes a single item from recent and/or pinned history (and hashes it out if sensitive). */
    public boolean deleteItem(String text) {
        if (text == null || text.isEmpty()) return false;
        synchronized (lock) {
            boolean removedRecent = recent.remove(text);
            boolean removedPinned = pinned.remove(text);
            boolean wasSensitive = sensitiveSince.remove(text) != null || looksSensitive(text);
            if ((removedRecent || removedPinned) && wasSensitive) {
                addBoundedHashLocked(expiredSensitiveHashes, sha256Hex(text));
            }
            if (removedPinned) {
                persistPinnedLocked();
            }
            scheduleNextPruneLocked();
            return removedRecent || removedPinned;
        }
    }

    public boolean isPinned(String item) {
        if (item == null || item.isEmpty()) return false;
        synchronized (lock) {
            return pinned.contains(item);
        }
    }

    /** Returns remaining auto-expiry time in ms for a sensitive clip, or -1 if not expiring. */
    public long getSensitiveRemainingMs(String item) {
        if (item == null || item.isEmpty()) return -1L;
        synchronized (lock) {
            if (pinned.contains(item)) return -1L;
            Long since = sensitiveSince.get(item);
            if (since == null) return -1L;
            long rem = SENSITIVE_TTL_MS - (SystemClock.elapsedRealtime() - since);
            return Math.max(0L, rem);
        }
    }

    public void togglePin(String item) {
        if (item == null || item.trim().isEmpty() || item.length() > MAX_ITEM_CHARS) return;
        synchronized (lock) {
            pruneExpiredLocked();
            if (pinned.contains(item)) {
                pinned.remove(item);
                // If sensitive and already aged out while pinned, purge from recent too
                if (looksSensitive(item) && !sensitiveSince.containsKey(item)) {
                    recent.remove(item);
                    addBoundedHashLocked(expiredSensitiveHashes, sha256Hex(item));
                }
            } else {
                pinned.remove(item);
                pinned.add(item);
                while (pinned.size() > MAX_PINNED) {
                    Iterator<String> oldestIt = pinned.iterator();
                    String evictedPin = oldestIt.next();
                    oldestIt.remove();
                    if (!recent.contains(evictedPin)) {
                        sensitiveSince.remove(evictedPin);
                    }
                }
            }
            persistPinnedLocked();
            scheduleNextPruneLocked();
        }
    }

    public void clearRecent() {
        synchronized (lock) {
            Iterator<Map.Entry<String, Long>> it = sensitiveSince.entrySet().iterator();
            while (it.hasNext()) {
                String k = it.next().getKey();
                if (!pinned.contains(k)) {
                    addBoundedHashLocked(expiredSensitiveHashes, sha256Hex(k));
                    it.remove();
                }
            }
            recent.clear();
            scheduleNextPruneLocked();
        }
    }

    private void persistPinnedLocked() {
        if (prefs == null) return;
        List<String> snapshot = new ArrayList<>(pinned.size());
        appendReversed(pinned, snapshot, null);
        try {
            prefs.setPinnedClips(snapshot);
        } catch (Throwable ignored) {}
    }

    private static String getLastElement(LinkedHashSet<String> set) {
        if (set.isEmpty()) return null;
        String last = null;
        for (String s : set) {
            last = s;
        }
        return last;
    }

    private static void appendReversed(LinkedHashSet<String> src, List<String> dest, LinkedHashSet<String> skipSet) {
        if (src.isEmpty()) return;
        List<String> tmp = new ArrayList<>(src);
        Collections.reverse(tmp);
        for (String item : tmp) {
            if (skipSet == null || !skipSet.contains(item)) {
                dest.add(item);
            }
        }
    }

    private static String sha256Hex(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(text.getBytes(StandardCharsets.UTF_8));
            char[] hex = new char[digest.length * 2];
            for (int i = 0; i < digest.length; i++) {
                int v = digest[i] & 0xFF;
                hex[i * 2] = HEX_DIGITS[v >>> 4];
                hex[i * 2 + 1] = HEX_DIGITS[v & 0x0F];
            }
            return new String(hex);
        } catch (Throwable t) {
            // Fallback should never trigger on Android/JDK 11 where SHA-256 is required
            return Integer.toHexString(text.hashCode()) + ":" + text.length();
        }
    }
}
