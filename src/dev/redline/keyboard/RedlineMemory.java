package dev.redline.keyboard;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.InputType;
import android.view.inputmethod.EditorInfo;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Redline SUPER MEMORY — the keyboard's personal, on-device language model.
 *
 * <p>What it learns (only from text the user commits, only outside private fields):
 * <ul>
 *   <li>Unigrams with exponential recency decay (half-life {@link #HALF_LIFE_MIN} = 30 days).</li>
 *   <li>Bigrams and trigrams (context → next word) for next-word prediction.</li>
 *   <li>Personal words (names, slang, own spellings): surfaced as completions and protected from
 *       autocorrect once used {@link #PROMOTE_USES} times.</li>
 *   <li>Rejected autocorrections (backspace-undo): that typed→fix pair is never applied again.</li>
 *   <li>Per-app (package) word weighting and capitalization habits (Sarah, iPhone, NASA).</li>
 *   <li>Frequent 3-word phrases → suggested text-expansion snippets.</li>
 * </ul>
 *
 * <p>Privacy: nothing is learned in password / number-password / IME_FLAG_NO_PERSONALIZED_LEARNING
 * fields, in incognito, in URL/email fields, or for tokens that look like e-mails, URLs, card or
 * phone numbers, OTP codes or any run of digits. The store is a single gzip file in the app-private
 * files dir, excluded from backup and device transfer. There is no network code: the app has no
 * INTERNET permission. Export / import only ever go to a file the user picks via SAF.
 *
 * <p>Threading: all state lives behind {@code lock}; every operation is O(1) hash work except
 * prediction (O(k) over at most {@link #MAX_NEXT_PER_CTX} followers) and management actions. Disk I/O
 * runs on one daemon thread, debounced {@link #SAVE_DEBOUNCE_MS} after the last change, written to a
 * temp file, fsynced and atomically renamed.
 */
public final class RedlineMemory implements WordEngine.PersonalModel {

    // ---- Tunables ----------------------------------------------------------------------------
    static final int HALF_LIFE_MIN = 30 * 24 * 60;          // 30 days, in minutes
    static final int PROMOTE_USES = 3;                       // personal word after N uses
    static final int MAX_UNIGRAMS = 50_000;
    static final int MAX_NGRAMS = 100_000;                   // bigram + trigram followers in total
    static final int MAX_NEXT_PER_CTX = 12;
    static final int MAX_APPS = 32;
    static final int MAX_WORDS_PER_APP = 3_000;
    static final int MAX_REJECTIONS = 5_000;
    static final int MAX_SNIPPETS = 500;
    static final int MAX_TRIGGER_LEN = 24;
    static final int MAX_SNIPPET_BODY = 2_000;
    static final int MAX_WORD_LEN = 32;
    static final long SAVE_DEBOUNCE_MS = 2_500L;
    static final long MAX_IMPORT_BYTES = 32L * 1024 * 1024; // decompressed cap for imports

    private static final String FILE_NAME = "redline_memory.bin";
    private static final String TMP_NAME = "redline_memory.bin.tmp";
    private static final String CFG_PREFS = "redline_memory_cfg";
    private static final String CFG_ENABLED = "memory_enabled";
    private static final int MAGIC = 0x524C4D31;             // "RLM1"
    private static final int VERSION = 1;
    private static final double LN2_OVER_HALF = Math.log(2.0) / HALF_LIFE_MIN;

    // ---- Entry types ---------------------------------------------------------------------------
    /** One personal word. Score s is valid at minute t; effective score decays from there. */
    static final class Uni {
        float s;
        int t;            // last use (minutes since epoch)
        int f;            // first use
        int n;            // raw use count
        int lower;        // mid-sentence lower-case uses
        int capFirst;     // mid-sentence Capitalised uses
        String surface;   // preferred mixed-case surface (iPhone, McDonald) or null
    }

    /** Followers of one context (a word for bigrams, "w1 w2" for trigrams). Small parallel arrays. */
    static final class Next {
        String[] w = new String[4];
        float[] s = new float[4];
        int[] t = new int[4];
        int size;
    }

    /** Per-app weight of one word. */
    static final class Aw {
        float s;
        int t;

        Aw(float s, int t) {
            this.s = s;
            this.t = t;
        }
    }

    static final class Rej {
        int count;
        int t;
    }

    /** Settings stats. */
    public static final class Stats {
        public int words;
        public int personalWords;
        public int phrases;
        public int apps;
        public int rejections;
        public int snippets;
        public long fileBytes;
    }

    /** One learned word for the browse list. */
    public static final class WordInfo {
        public final String word;
        public final int uses;
        public final float score;
        public final long lastUsedMs;

        WordInfo(String word, int uses, float score, long lastUsedMs) {
            this.word = word;
            this.uses = uses;
            this.score = score;
            this.lastUsedMs = lastUsedMs;
        }
    }

    /** Optional extra veto, e.g. WordEngine's blocklist (profanity / junk). Lower-case input. */
    public interface BlockFilter {
        boolean isBlocked(String lowerWord);
    }

    // ---- Singleton (IME and Settings share one process) ----------------------------------------
    private static volatile RedlineMemory instance;

    public static RedlineMemory get(Context ctx) {
        RedlineMemory m = instance;
        if (m == null) {
            synchronized (RedlineMemory.class) {
                m = instance;
                if (m == null) {
                    Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
                    m = new RedlineMemory(app);
                    instance = m;
                    m.loadAsync();
                }
            }
        }
        return m;
    }

    // ---- State (guarded by lock) ---------------------------------------------------------------
    private final Object lock = new Object();
    private final Context appCtx;
    private final SharedPreferences cfg;
    private HashMap<String, Uni> uni = new HashMap<>(1024);
    private HashMap<String, Next> bi = new HashMap<>(1024);
    private HashMap<String, Next> tri = new HashMap<>(1024);
    private int ngramCount = 0;
    private LinkedHashMap<String, HashMap<String, Aw>> apps = new LinkedHashMap<>(16, 0.75f, true);
    private HashMap<String, Rej> rejections = new HashMap<>();
    private LinkedHashMap<String, String> snippets = new LinkedHashMap<>();
    private int generation = 0;
    private boolean dirty = false;
    private boolean loaded = false;

    // Session context (UI thread, but also guarded by lock for simplicity)
    private String prev1 = null;
    private String prev2 = null;
    private HashMap<String, Aw> curApp = null;
    private String curPkg = "";
    private volatile boolean sessionPrivate = false;
    private volatile boolean externalPrivate = false;
    private volatile boolean enabled;
    private volatile BlockFilter blockFilter = null;

    // Sorted personal-word index for O(log n + k) prefix completion, rebuilt off-thread on save.
    private volatile String[] promotedIndex = new String[0];

    private final ScheduledExecutorService io;
    private boolean savePending = false;
    private final CopyOnWriteArrayList<Runnable> wipeListeners = new CopyOnWriteArrayList<>();

    private RedlineMemory(Context app) {
        this.appCtx = app;
        this.cfg = app.getSharedPreferences(CFG_PREFS, Context.MODE_PRIVATE);
        this.enabled = cfg.getBoolean(CFG_ENABLED, true);
        ScheduledThreadPoolExecutor ex = new ScheduledThreadPoolExecutor(1, r -> {
            Thread th = new Thread(r, "redline-memory-io");
            th.setDaemon(true);
            th.setPriority(Thread.MIN_PRIORITY + 1);
            return th;
        });
        ex.setRemoveOnCancelPolicy(true);
        this.io = ex;
    }

    // =============================================================================================
    // Configuration & privacy
    // =============================================================================================

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean on) {
        enabled = on;
        cfg.edit().putBoolean(CFG_ENABLED, on).apply();
        if (!on) resetContext();
    }

    public void setBlockFilter(BlockFilter f) {
        blockFilter = f;
    }

    /** Runs (on the caller's thread of wipeAll) after a full wipe, e.g. to clear WordEngine too. */
    public void addWipeListener(Runnable r) {
        if (r != null) wipeListeners.addIfAbsent(r);
    }

    public void removeWipeListener(Runnable r) {
        wipeListeners.remove(r);
    }

    /**
     * Clears only the running keyboard's WordEngine learning (the listeners), leaving super memory intact.
     * Used by Settings "Clear learned dictionary": deleting the file alone let a live IME write it back.
     */
    public void notifyEngineClear() {
        for (Runnable r : wipeListeners) {
            try {
                r.run();
            } catch (Throwable ignored) {
            }
        }
    }

    /** True for any field the user or app marked as private: never learn, never personalise. */
    public static boolean isPrivateField(EditorInfo info) {
        if (info == null) return false;
        if ((info.imeOptions & EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0) return true;
        int type = info.inputType;
        int cls = type & InputType.TYPE_MASK_CLASS;
        int var = type & InputType.TYPE_MASK_VARIATION;
        if (cls == InputType.TYPE_CLASS_TEXT) {
            return var == InputType.TYPE_TEXT_VARIATION_PASSWORD
                    || var == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
                    || var == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    || var == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                    || var == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
                    || var == InputType.TYPE_TEXT_VARIATION_URI;
        }
        // Number, phone, date/time fields: nothing worth learning and often OTPs / PINs.
        return cls != InputType.TYPE_NULL;
    }

    /** Call from onStartInput / onStartInputView. */
    public void beginSession(EditorInfo info) {
        boolean priv = isPrivateField(info);
        String pkg = (info != null && info.packageName != null) ? info.packageName : "";
        synchronized (lock) {
            sessionPrivate = priv;
            prev1 = null;
            prev2 = null;
            curPkg = pkg;
            curApp = (priv || pkg.isEmpty()) ? null : apps.get(pkg);
        }
    }

    /** Call from onFinishInput: drop the context and flush soon. */
    public void endSession() {
        synchronized (lock) {
            prev1 = null;
            prev2 = null;
            curApp = null;
            curPkg = "";
            sessionPrivate = false;
        }
        flushSoon();
    }

    /** Incognito-always and similar IME-level switches. */
    public void setExternalPrivate(boolean priv) {
        externalPrivate = priv;
        if (priv) resetContext();
    }

    private boolean canLearn() {
        return enabled && !sessionPrivate && !externalPrivate;
    }

    private boolean canPersonalise() {
        return enabled && !sessionPrivate && !externalPrivate;
    }

    /** Forget the running n-gram context (sentence end, cursor jump, sensitive token). */
    public void resetContext() {
        synchronized (lock) {
            prev1 = null;
            prev2 = null;
        }
    }

    // =============================================================================================
    // Sensitive-token filters (pure functions; no allocation)
    // =============================================================================================

    /** A word we are willing to store: letters plus inner apostrophes/hyphens, 1..32 chars. */
    static boolean isLearnableWord(String w) {
        if (w == null) return false;
        int len = w.length();
        if (len == 0 || len > MAX_WORD_LEN) return false;
        boolean letter = false;
        for (int i = 0; i < len; i++) {
            char c = w.charAt(i);
            if (Character.isLetter(c)) {
                letter = true;
            } else if ((c == '\'' || c == '’' || c == '-') && i > 0 && i < len - 1) {
                // inner punctuation is fine
            } else {
                return false;
            }
        }
        if (!letter) return false;
        if (len == 1) {
            char c = Character.toLowerCase(w.charAt(0));
            return c == 'a' || c == 'i';
        }
        return true;
    }

    /**
     * True when the whitespace-delimited chunk looks like something that must never be learned:
     * e-mail, URL/domain/path, handle, or any token with 3+ digits (OTP, PIN, card, phone, IDs).
     */
    public static boolean isSensitiveChunk(CharSequence chunk) {
        if (chunk == null) return false;
        int len = chunk.length();
        int digits = 0;
        int run = 0;
        int maxRun = 0;
        for (int i = 0; i < len; i++) {
            char c = chunk.charAt(i);
            if (c >= '0' && c <= '9') {
                digits++;
                run++;
                if (run > maxRun) maxRun = run;
                continue;
            }
            run = 0;
            if (c == '@' || c == '/' || c == '\\' || c == ':' || c == '=' || c == '#' || c == '_'
                    || c == '%' || c == '&' || c == '?' && i < len - 1) {
                return true;
            }
            // dot between two non-space chars → domain / file / abbreviation like a.b.c
            if (c == '.' && i > 0 && i < len - 1 && !Character.isWhitespace(chunk.charAt(i + 1))) {
                return true;
            }
        }
        return digits >= 3 || maxRun >= 3;
    }

    /** True if the user has asked us (or the engine's blocklist says) never to keep this word. */
    private boolean isVetoed(String low) {
        BlockFilter bf = blockFilter;
        if (bf != null) {
            try {
                if (bf.isBlocked(low)) return true;
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    private static int nowMin() {
        return (int) (System.currentTimeMillis() / 60_000L);
    }

    static float decayed(float s, int t, int now) {
        int dt = now - t;
        if (dt <= 0) return s;
        return (float) (s * Math.exp(-LN2_OVER_HALF * dt));
    }

    // =============================================================================================
    // Learning
    // =============================================================================================

    /**
     * Learn one committed word. {@code textBefore} is the text that precedes the word (may be null);
     * it is inspected (last ~64 chars only, never stored) to detect sentence starts and words that are
     * part of an e-mail / URL / number chunk.
     */
    public void learnCommitted(CharSequence textBefore, String word) {
        if (!canLearn() || word == null) return;
        // Inspect only the tail of the preceding text; nothing of it is stored.
        boolean sentenceStart = true;
        if (textBefore != null) {
            int end = textBefore.length();
            int stop = Math.max(0, end - 64);
            int i = end;
            while (i > stop && !Character.isWhitespace(textBefore.charAt(i - 1))) i--;
            if (i < end) {
                // Text glued to the word ("john@" + "gmail", "+44" + "x"): part of one chunk.
                if (i == stop && stop > 0) {
                    resetContext(); // a 64+ char token: never learn from it
                    return;
                }
                CharSequence attached = textBefore.subSequence(i, end);
                if (isSensitiveChunk(attached) || hasDigit(attached)) {
                    resetContext();
                    return;
                }
                char a = attached.charAt(attached.length() - 1);
                if (a == '.' || a == '!' || a == '?') {
                    resetContext();
                } else {
                    sentenceStart = false;
                }
            } else {
                int j = i;
                while (j > stop && Character.isWhitespace(textBefore.charAt(j - 1))
                        && textBefore.charAt(j - 1) != '\n') {
                    j--;
                }
                if (j > stop) {
                    char p = textBefore.charAt(j - 1);
                    sentenceStart = (p == '.' || p == '!' || p == '?' || p == '\n');
                } else {
                    sentenceStart = true; // start of the field (or a huge gap): new context
                }
                if (sentenceStart) resetContext();
            }
        }
        String clean = stripEdgePunct(word);
        if (!isLearnableWord(clean)) {
            resetContext();
            return;
        }
        String low = clean.toLowerCase(Locale.ROOT);
        if (isVetoed(low)) {
            resetContext();
            return;
        }
        int now = nowMin();
        synchronized (lock) {
            if (low.length() >= 2) {
                Uni u = uni.get(low);
                if (u == null) {
                    u = new Uni();
                    u.f = now;
                    uni.put(low, u);
                    u.s = 1f;
                } else {
                    u.s = decayed(u.s, u.t, now) + 1f;
                }
                u.t = now;
                if (u.n < Integer.MAX_VALUE) u.n++;
                if (!sentenceStart) noteCase(u, clean, low);
                if (!curPkg.isEmpty()) {
                    HashMap<String, Aw> m = curApp;
                    if (m == null) {
                        m = new HashMap<>(64);
                        apps.put(curPkg, m);
                        curApp = m;
                        if (apps.size() > MAX_APPS) {
                            Iterator<String> it = apps.keySet().iterator();
                            String eldest = it.next();
                            if (!eldest.equals(curPkg)) it.remove();
                        }
                    }
                    Aw v = m.get(low);
                    if (v == null) {
                        if (m.size() >= MAX_WORDS_PER_APP) pruneApp(m, now);
                        m.put(low, new Aw(1f, now));
                    } else {
                        v.s = decayed(v.s, v.t, now) + 1f;
                        v.t = now;
                    }
                }
            }
            if (prev1 != null) {
                bump(bi, prev1, low, now);
                if (prev2 != null) {
                    bump(tri, prev2 + ' ' + prev1, low, now);
                }
            }
            prev2 = prev1;
            prev1 = low;
            markDirtyLocked();
        }
    }

    private static boolean hasDigit(CharSequence cs) {
        for (int i = 0; i < cs.length(); i++) {
            char c = cs.charAt(i);
            if (c >= '0' && c <= '9') return true;
        }
        return false;
    }

    private static String stripEdgePunct(String w) {
        int a = 0;
        int b = w.length();
        while (a < b && !Character.isLetterOrDigit(w.charAt(a))) a++;
        while (b > a && !Character.isLetterOrDigit(w.charAt(b - 1))) b--;
        return (a == 0 && b == w.length()) ? w : w.substring(a, b);
    }

    private static void noteCase(Uni u, String surface, String low) {
        if (surface.equals(low)) {
            u.lower++;
            return;
        }
        boolean firstUpper = Character.isUpperCase(surface.charAt(0));
        boolean restLower = true;
        boolean anyLowerAfter = false;
        for (int i = 1; i < surface.length(); i++) {
            char c = surface.charAt(i);
            if (Character.isUpperCase(c)) restLower = false;
            else if (Character.isLowerCase(c)) anyLowerAfter = true;
        }
        if (firstUpper && restLower) {
            u.capFirst++;
            if (u.surface != null && !u.surface.equals(surface)) u.surface = null;
        } else if (anyLowerAfter || !firstUpper) {
            // Mixed case (iPhone, McDonald, GitHub)
            u.capFirst++;
            u.surface = surface;
        } else {
            // ALL CAPS: only a habit when never typed otherwise (NASA, SQL)
            u.capFirst++;
            u.surface = surface;
        }
    }

    private void bump(HashMap<String, Next> map, String ctx, String w, int now) {
        Next nx = map.get(ctx);
        if (nx == null) {
            nx = new Next();
            map.put(ctx, nx);
        }
        for (int i = 0; i < nx.size; i++) {
            if (nx.w[i].equals(w)) {
                nx.s[i] = decayed(nx.s[i], nx.t[i], now) + 1f;
                nx.t[i] = now;
                return;
            }
        }
        if (nx.size >= MAX_NEXT_PER_CTX) {
            int weakest = 0;
            float ws = Float.MAX_VALUE;
            for (int i = 0; i < nx.size; i++) {
                float e = decayed(nx.s[i], nx.t[i], now);
                if (e < ws) {
                    ws = e;
                    weakest = i;
                }
            }
            nx.w[weakest] = w;
            nx.s[weakest] = 1f;
            nx.t[weakest] = now;
            return;
        }
        if (nx.size == nx.w.length) {
            int cap = Math.min(MAX_NEXT_PER_CTX, nx.size * 2);
            nx.w = Arrays.copyOf(nx.w, cap);
            nx.s = Arrays.copyOf(nx.s, cap);
            nx.t = Arrays.copyOf(nx.t, cap);
        }
        nx.w[nx.size] = w;
        nx.s[nx.size] = 1f;
        nx.t[nx.size] = now;
        nx.size++;
        ngramCount++;
    }

    private static void pruneApp(HashMap<String, Aw> m, int now) {
        // Drop the weakest quarter. O(n log n) but runs at most once per 750 new words per app.
        int n = m.size();
        float[] scores = new float[n];
        int k = 0;
        for (Aw v : m.values()) scores[k++] = decayed(v.s, v.t, now);
        Arrays.sort(scores);
        float cut = scores[n / 4];
        m.values().removeIf(v -> decayed(v.s, v.t, now) <= cut);
    }

    /** The user backspaced an autocorrection: never turn {@code typed} into {@code fix} again. */
    public void rejectCorrection(String typed, String fix) {
        if (!canLearn() || typed == null || fix == null) return;
        String a = typed.trim().toLowerCase(Locale.ROOT);
        String b = fix.trim().toLowerCase(Locale.ROOT);
        if (a.isEmpty() || b.isEmpty() || a.length() > MAX_WORD_LEN || b.length() > 64) return;
        if (!isLearnableWord(a)) return;
        synchronized (lock) {
            String key = a + '\u0001' + b;
            Rej r = rejections.get(key);
            if (r == null) {
                if (rejections.size() >= MAX_REJECTIONS) pruneOldestRejection();
                r = new Rej();
                rejections.put(key, r);
            }
            r.count++;
            r.t = nowMin();
            // The typed form is clearly wanted: make sure it counts as a used word.
            Uni u = uni.get(a);
            if (u != null) u.n = Math.max(u.n, PROMOTE_USES);
            markDirtyLocked();
        }
    }

    private void pruneOldestRejection() {
        String oldest = null;
        int ot = Integer.MAX_VALUE;
        for (Map.Entry<String, Rej> e : rejections.entrySet()) {
            if (e.getValue().t < ot) {
                ot = e.getValue().t;
                oldest = e.getKey();
            }
        }
        if (oldest != null) rejections.remove(oldest);
    }

    // =============================================================================================
    // Reading (suggestion / autocorrect integration)
    // =============================================================================================

    /** True if the user once undid exactly this autocorrection (case-insensitive). */
    public boolean isCorrectionRejected(String typed, String fix) {
        if (!enabled || typed == null || fix == null) return false;
        String key = typed.toLowerCase(Locale.ROOT) + '\u0001' + fix.trim().toLowerCase(Locale.ROOT);
        synchronized (lock) {
            return rejections.containsKey(key);
        }
    }

    /** A personal word the user has typed at least {@link #PROMOTE_USES} times — never autocorrect. */
    public boolean isPersonalWord(String word) {
        if (!canPersonalise() || word == null) return false;
        String low = word.toLowerCase(Locale.ROOT);
        synchronized (lock) {
            Uni u = uni.get(low);
            return u != null && u.n >= PROMOTE_USES;
        }
    }

    /**
     * Personal score for ranking: log-scaled decayed frequency plus a per-app bonus.
     * 0 when unknown, in private fields or when memory is off. Accepts any case.
     */
    public float personalScore(String word) {
        if (!canPersonalise() || word == null || word.isEmpty()) return 0f;
        String low = isAllLower(word) ? word : word.toLowerCase(Locale.ROOT);
        int now = nowMin();
        synchronized (lock) {
            Uni u = uni.get(low);
            if (u == null) return 0f;
            float score = (float) (Math.log1p(decayed(u.s, u.t, now)) / Math.log(2.0));
            HashMap<String, Aw> m = curApp;
            if (m != null) {
                Aw v = m.get(low);
                if (v != null) score += 0.5f * (float) (Math.log1p(decayed(v.s, v.t, now)) / Math.log(2.0));
            }
            return score;
        }
    }

    private static boolean isAllLower(String w) {
        for (int i = 0; i < w.length(); i++) {
            if (Character.isUpperCase(w.charAt(i))) return false;
        }
        return true;
    }

    /**
     * The user's habitual spelling of a word ("Sarah", "iPhone", "NASA"), or null if they type it
     * in lower case / have no strong habit.
     */
    public String preferredSurface(String lowerWord) {
        return preferredSurface(lowerWord, false);
    }

    /** {@code strict}: habit strong enough to auto-apply on Space (3+ uses, almost never lower). */
    public String preferredSurface(String lowerWord, boolean strict) {
        if (!canPersonalise() || lowerWord == null || lowerWord.isEmpty()) return null;
        synchronized (lock) {
            Uni u = uni.get(lowerWord);
            if (u == null) return null;
            if (strict ? (u.capFirst < 3 || u.capFirst < 8 * u.lower)
                       : (u.capFirst < 2 || u.capFirst < 4 * u.lower)) {
                return null;
            }
            if (u.surface != null) return u.surface;
            return Character.toUpperCase(lowerWord.charAt(0)) + lowerWord.substring(1);
        }
    }

    // ---- WordEngine.PersonalModel (A5 seam) -----------------------------------------------------

    /**
     * Personal affinity in [0, 1]: decayed unigram frequency, current-app weighting and, when a
     * previous word is given, the personal bigram strength. Lower-case inputs; no allocation.
     */
    @Override
    public float boost(String prevWord, String candidate) {
        if (!canPersonalise() || candidate == null) return 0f;
        int now = nowMin();
        synchronized (lock) {
            float b = 0f;
            Uni u = uni.get(candidate);
            if (u != null) {
                float e = decayed(u.s, u.t, now);
                b = 0.7f * e / (e + 6f);
                HashMap<String, Aw> m = curApp;
                if (m != null) {
                    Aw v = m.get(candidate);
                    if (v != null) {
                        float ae = decayed(v.s, v.t, now);
                        b += 0.15f * ae / (ae + 3f);
                    }
                }
            }
            if (prevWord != null) {
                Next nx = bi.get(prevWord);
                if (nx != null) {
                    for (int i = 0; i < nx.size; i++) {
                        if (nx.w[i].equals(candidate)) {
                            float e = decayed(nx.s[i], nx.t[i], now);
                            b = Math.max(b, e / (e + 2f)) + 0.1f * b;
                            break;
                        }
                    }
                }
            }
            return b > 1f ? 1f : b;
        }
    }

    /** Personal next words for (prev2, prevWord), trigram first; null when there is no opinion. */
    @Override
    public String[] predict(String prev2, String prevWord, int max) {
        if (!canPersonalise() || prevWord == null || prevWord.isEmpty() || max <= 0) return null;
        List<String> l = predictNext(prev2, prevWord, max);
        return l.isEmpty() ? null : l.toArray(new String[0]);
    }

    /**
     * Fill empty suggestion slots with the user's own words for {@code prefix} (names, slang the
     * bundled lexicon lacks) and apply capitalisation habits. Engine order is kept: ranking boosts
     * already flow through {@link #boost}.
     */
    public List<String> rerank(List<String> engine, String prefix, int max) {
        if (!canPersonalise() || prefix == null || prefix.isEmpty()) return engine;
        String lowPrefix = prefix.toLowerCase(Locale.ROOT);
        boolean prefixLower = isAllLower(prefix);
        ArrayList<String> out = new ArrayList<>(max);
        if (engine != null) {
            for (int i = 0; i < engine.size() && out.size() < max; i++) {
                String w = engine.get(i);
                if (w == null) continue;
                if (prefixLower && isAllLower(w)) {
                    String surf = preferredSurface(w);
                    if (surf != null) w = surf;
                }
                if (!containsIgnoreCase(out, w)) out.add(w);
            }
        }
        if (out.size() >= max) return out;
        BlockFilter bf = blockFilter;
        String[] idx = promotedIndex;
        int pos = lowerBound(idx, lowPrefix);
        for (int i = pos; i < idx.length && out.size() < max; i++) {
            String w = idx[i];
            if (!w.startsWith(lowPrefix)) break;
            if (w.equals(lowPrefix) || containsIgnoreCase(out, w)) continue;
            if (bf != null && bf.isBlocked(w)) continue;
            if (personalScore(w) <= 0f) continue; // deleted / forgotten since the index was built
            String surf = prefixLower ? preferredSurface(w) : null;
            out.add(surf != null ? surf : (prefixLower ? w : matchCase(w, prefix)));
        }
        return out;
    }

    private static String matchCase(String low, String pattern) {
        if (pattern.length() > 1 && pattern.equals(pattern.toUpperCase(Locale.ROOT))) {
            return low.toUpperCase(Locale.ROOT);
        }
        if (Character.isUpperCase(pattern.charAt(0))) {
            return Character.toUpperCase(low.charAt(0)) + low.substring(1);
        }
        return low;
    }

    private static boolean containsIgnoreCase(List<String> list, String w) {
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).equalsIgnoreCase(w)) return true;
        }
        return false;
    }

    private static int lowerBound(String[] a, String key) {
        int lo = 0;
        int hi = a.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (a[mid].compareTo(key) < 0) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }

    /**
     * Personal next-word prediction from the running context (trigram first, then bigram).
     * Returns lower-case words the user has actually followed this context with at least twice
     * (decayed), best first. Without {@code prevWord2} the running learning context supplies it.
     */
    public List<String> predictNext(String prevWord2, String prevWord, int max) {
        if (!canPersonalise()) return Collections.emptyList();
        if (prevWord == null || prevWord.isEmpty()) return Collections.emptyList();
        String p1 = stripEdgePunct(prevWord).toLowerCase(Locale.ROOT);
        if (p1.isEmpty()) return Collections.emptyList();
        String p2 = null;
        if (prevWord2 != null && !prevWord2.isEmpty()) {
            p2 = stripEdgePunct(prevWord2).toLowerCase(Locale.ROOT);
            if (p2.isEmpty()) p2 = null;
        }
        int now = nowMin();
        synchronized (lock) {
            if (p2 == null && p1.equals(prev1)) p2 = prev2; // running context from learning
            String[] topW = new String[max];
            float[] topS = new float[max];
            int count = 0;
            if (p2 != null) {
                count = collect(tri.get(p2 + ' ' + p1), 2.0f, 1.6f, now, topW, topS, count);
            }
            count = collect(bi.get(p1), 1.0f, 1.8f, now, topW, topS, count);
            ArrayList<String> out = new ArrayList<>(count);
            for (int i = 0; i < count; i++) out.add(topW[i]);
            return out;
        }
    }

    private static int collect(Next nx, float weight, float minEff, int now,
                               String[] topW, float[] topS, int count) {
        if (nx == null) return count;
        for (int i = 0; i < nx.size; i++) {
            float e = decayed(nx.s[i], nx.t[i], now);
            if (e < minEff) continue;
            float sc = e * weight;
            String w = nx.w[i];
            int existing = -1;
            for (int k = 0; k < count; k++) {
                if (topW[k].equals(w)) {
                    existing = k;
                    break;
                }
            }
            if (existing >= 0) {
                if (sc <= topS[existing]) continue;
                // remove then re-insert with the better score
                for (int k = existing; k < count - 1; k++) {
                    topW[k] = topW[k + 1];
                    topS[k] = topS[k + 1];
                }
                count--;
            }
            int pos = count;
            while (pos > 0 && topS[pos - 1] < sc) pos--;
            if (pos >= topW.length) continue;
            int last = Math.min(count, topW.length - 1);
            for (int k = last; k > pos; k--) {
                topW[k] = topW[k - 1];
                topS[k] = topS[k - 1];
            }
            topW[pos] = w;
            topS[pos] = sc;
            if (count < topW.length) count++;
        }
        return count;
    }

    // =============================================================================================
    // Snippets (text expansion)
    // =============================================================================================

    /** Normalise a trigger: 1..24 chars, no whitespace, lower-case. Returns null if invalid. */
    public static String normalizeTrigger(String raw) {
        if (raw == null) return null;
        String t = raw.trim();
        if (t.isEmpty() || t.length() > MAX_TRIGGER_LEN) return null;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (Character.isWhitespace(c) || c < 0x20 || c == 0x7F) return null;
        }
        return t.toLowerCase(Locale.ROOT);
    }

    static String sanitizeBody(String raw) {
        if (raw == null) return null;
        StringBuilder sb = new StringBuilder(Math.min(raw.length(), MAX_SNIPPET_BODY));
        for (int i = 0; i < raw.length() && sb.length() < MAX_SNIPPET_BODY; i++) {
            char c = raw.charAt(i);
            if ((c < 0x20 && c != '\n' && c != '\t') || c == 0x7F) continue;
            sb.append(c);
        }
        String s = sb.toString();
        return s.trim().isEmpty() ? null : s;
    }

    /** Expansion for a typed token (exact trigger, case-insensitive) or null. */
    public String expansionFor(String token) {
        if (token == null || token.isEmpty() || token.length() > MAX_TRIGGER_LEN) return null;
        synchronized (lock) {
            if (snippets.isEmpty()) return null;
            return snippets.get(token.toLowerCase(Locale.ROOT));
        }
    }

    public boolean hasSnippets() {
        synchronized (lock) {
            return !snippets.isEmpty();
        }
    }

    public LinkedHashMap<String, String> getSnippets() {
        synchronized (lock) {
            return new LinkedHashMap<>(snippets);
        }
    }

    /** Returns false if the trigger/body is invalid or the cap is reached. */
    public boolean putSnippet(String trigger, String body) {
        String t = normalizeTrigger(trigger);
        String b = sanitizeBody(body);
        if (t == null || b == null) return false;
        synchronized (lock) {
            if (!snippets.containsKey(t) && snippets.size() >= MAX_SNIPPETS) return false;
            snippets.put(t, b);
            markDirtyLocked();
        }
        return true;
    }

    public void removeSnippet(String trigger) {
        String t = normalizeTrigger(trigger);
        if (t == null) return;
        synchronized (lock) {
            if (snippets.remove(t) != null) markDirtyLocked();
        }
    }

    /**
     * Phrases the user types often (decayed trigram score ≥ 6) that are not yet snippets,
     * as {trigger, phrase} pairs; trigger = initials ("on my way" → "omw").
     */
    public List<String[]> suggestedSnippets(int max) {
        int now = nowMin();
        ArrayList<String[]> out = new ArrayList<>();
        ArrayList<Float> sc = new ArrayList<>();
        synchronized (lock) {
            for (Map.Entry<String, Next> e : tri.entrySet()) {
                Next nx = e.getValue();
                for (int i = 0; i < nx.size; i++) {
                    float eff = decayed(nx.s[i], nx.t[i], now);
                    if (eff < 6f) continue;
                    String phrase = e.getKey() + ' ' + nx.w[i];
                    String trig = initials(phrase);
                    if (trig.length() < 2 || snippets.containsKey(trig) || snippets.containsValue(phrase)) continue;
                    if (uni.containsKey(trig)) continue; // would hijack a real word the user types
                    int pos = 0;
                    while (pos < sc.size() && sc.get(pos) >= eff) pos++;
                    out.add(pos, new String[]{trig, phrase});
                    sc.add(pos, eff);
                    if (out.size() > max) {
                        out.remove(out.size() - 1);
                        sc.remove(sc.size() - 1);
                    }
                }
            }
        }
        return out;
    }

    private static String initials(String phrase) {
        StringBuilder sb = new StringBuilder(4);
        boolean start = true;
        for (int i = 0; i < phrase.length(); i++) {
            char c = phrase.charAt(i);
            if (c == ' ') {
                start = true;
            } else if (start) {
                if (Character.isLetter(c)) sb.append(c);
                start = false;
            }
        }
        return sb.toString();
    }

    // =============================================================================================
    // Management (settings)
    // =============================================================================================

    public Stats stats() {
        Stats st = new Stats();
        synchronized (lock) {
            st.words = uni.size();
            for (Uni u : uni.values()) if (u.n >= PROMOTE_USES) st.personalWords++;
            st.phrases = ngramCount;
            st.apps = apps.size();
            st.rejections = rejections.size();
            st.snippets = snippets.size();
        }
        File f = new File(appCtx.getFilesDir(), FILE_NAME);
        st.fileBytes = f.exists() ? f.length() : 0L;
        return st;
    }

    /** Learned words containing {@code query} (any case), strongest first. */
    public List<WordInfo> browse(String query, int limit) {
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        int now = nowMin();
        ArrayList<WordInfo> all = new ArrayList<>();
        synchronized (lock) {
            for (Map.Entry<String, Uni> e : uni.entrySet()) {
                String w = e.getKey();
                if (!q.isEmpty() && !w.contains(q)) continue;
                Uni u = e.getValue();
                String shown = u.surface != null ? u.surface : w;
                all.add(new WordInfo(shown, u.n, decayed(u.s, u.t, now), u.t * 60_000L));
            }
        }
        Collections.sort(all, (a, b) -> Float.compare(b.score, a.score));
        return all.size() > limit ? new ArrayList<>(all.subList(0, limit)) : all;
    }

    /** Remove a word everywhere: unigram, per-app weights, every n-gram that contains it. */
    public void deleteWord(String word) {
        if (word == null) return;
        String low = word.trim().toLowerCase(Locale.ROOT);
        if (low.isEmpty()) return;
        synchronized (lock) {
            uni.remove(low);
            for (HashMap<String, Aw> m : apps.values()) m.remove(low);
            removeWordFromNgrams(bi, low);
            removeWordFromNgrams(tri, low);
            rejections.keySet().removeIf(k -> k.startsWith(low + '\u0001'));
            if (low.equals(prev1) || low.equals(prev2)) {
                prev1 = null;
                prev2 = null;
            }
            markDirtyLocked();
        }
        rebuildIndexAsync();
    }

    private void removeWordFromNgrams(HashMap<String, Next> map, String low) {
        Iterator<Map.Entry<String, Next>> it = map.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Next> e = it.next();
            Next nx = e.getValue();
            if (ctxContains(e.getKey(), low)) {
                ngramCount -= nx.size;
                it.remove();
                continue;
            }
            for (int i = nx.size - 1; i >= 0; i--) {
                if (nx.w[i].equals(low)) removeAt(nx, i);
            }
            if (nx.size == 0) it.remove();
        }
    }

    private static boolean ctxContains(String ctx, String low) {
        int sp = ctx.indexOf(' ');
        if (sp < 0) return ctx.equals(low);
        return ctx.substring(0, sp).equals(low) || ctx.substring(sp + 1).equals(low);
    }

    private void removeAt(Next nx, int i) {
        int last = nx.size - 1;
        nx.w[i] = nx.w[last];
        nx.s[i] = nx.s[last];
        nx.t[i] = nx.t[last];
        nx.w[last] = null;
        nx.size--;
        ngramCount--;
    }

    /**
     * Forget everything used since {@code sinceMs}: every word, phrase, per-app weight and
     * rejection touched in that window is erased entirely (deliberately over-deletes for privacy).
     * Snippets are user-authored and kept.
     */
    public int forgetSince(long sinceMs) {
        int cut = (int) (sinceMs / 60_000L);
        int removed = 0;
        synchronized (lock) {
            Iterator<Uni> ui = uni.values().iterator();
            while (ui.hasNext()) {
                if (ui.next().t >= cut) {
                    ui.remove();
                    removed++;
                }
            }
            removed += forgetNgrams(bi, cut);
            removed += forgetNgrams(tri, cut);
            for (HashMap<String, Aw> m : apps.values()) {
                m.values().removeIf(v -> v.t >= cut);
            }
            rejections.values().removeIf(r -> r.t >= cut);
            prev1 = null;
            prev2 = null;
            markDirtyLocked();
        }
        rebuildIndexAsync();
        flushSoon();
        return removed;
    }

    private int forgetNgrams(HashMap<String, Next> map, int cut) {
        int removed = 0;
        Iterator<Next> it = map.values().iterator();
        while (it.hasNext()) {
            Next nx = it.next();
            for (int i = nx.size - 1; i >= 0; i--) {
                if (nx.t[i] >= cut) {
                    removeAt(nx, i);
                    removed++;
                }
            }
            if (nx.size == 0) it.remove();
        }
        return removed;
    }

    /** Erase all memory (learned data AND snippets) from RAM and disk. */
    public void wipeAll() {
        synchronized (lock) {
            generation++;
            uni = new HashMap<>(1024);
            bi = new HashMap<>(1024);
            tri = new HashMap<>(1024);
            ngramCount = 0;
            apps = new LinkedHashMap<>(16, 0.75f, true);
            rejections = new HashMap<>();
            snippets = new LinkedHashMap<>();
            prev1 = null;
            prev2 = null;
            curApp = null;
            dirty = false;
        }
        promotedIndex = new String[0];
        io.execute(() -> {
            File dir = appCtx.getFilesDir();
            new File(dir, FILE_NAME).delete();
            new File(dir, TMP_NAME).delete();
            new File(dir, FILE_NAME + ".bad").delete();
        });
        for (Runnable r : wipeListeners) {
            try {
                r.run();
            } catch (Throwable ignored) {
            }
        }
    }

    // =============================================================================================
    // Persistence
    // =============================================================================================

    private void markDirtyLocked() {
        dirty = true;
        if (!savePending) {
            savePending = true;
            try {
                io.schedule(this::saveNow, SAVE_DEBOUNCE_MS, TimeUnit.MILLISECONDS);
            } catch (Throwable ignored) {
                savePending = false;
            }
        }
    }

    /** Persist pending changes as soon as possible (off the calling thread). */
    public void flushSoon() {
        try {
            io.execute(this::saveNow);
        } catch (Throwable ignored) {
        }
    }

    private void loadAsync() {
        io.execute(() -> {
            int gen;
            synchronized (lock) {
                gen = generation;
            }
            Loaded disk = null;
            File f = new File(appCtx.getFilesDir(), FILE_NAME);
            if (f.exists()) {
                try (InputStream in = new FileInputStream(f)) {
                    disk = readFrom(in, Long.MAX_VALUE);
                } catch (Throwable t) {
                    // Corrupt: keep a copy aside once so the next save does not destroy evidence.
                    File bad = new File(appCtx.getFilesDir(), FILE_NAME + ".bad");
                    if (!bad.exists()) f.renameTo(bad);
                }
            }
            synchronized (lock) {
                if (disk != null && gen == generation) {
                    boolean hadSessionData = !uni.isEmpty() || ngramCount > 0 || !snippets.isEmpty()
                            || !rejections.isEmpty();
                    // Merge anything learned while loading on top of the disk state.
                    Loaded live = new Loaded();
                    live.uni = uni;
                    live.bi = bi;
                    live.tri = tri;
                    live.apps = apps;
                    live.rej = rejections;
                    live.snippets = snippets;
                    uni = disk.uni;
                    bi = disk.bi;
                    tri = disk.tri;
                    apps = disk.apps;
                    rejections = disk.rej;
                    snippets = disk.snippets;
                    ngramCount = countNgrams(bi) + countNgrams(tri);
                    mergeLocked(live);
                    if (!curPkg.isEmpty()) curApp = apps.get(curPkg);
                    if (hadSessionData) markDirtyLocked();
                }
                loaded = true;
            }
            rebuildIndex();
        });
    }

    private void saveNow() {
        byte[] raw;
        int gen;
        synchronized (lock) {
            savePending = false;
            if (!dirty || !loaded) {
                if (dirty) markDirtyLocked(); // not loaded yet: retry later, never clobber disk
                return;
            }
            pruneLocked();
            gen = generation;
            ByteArrayOutputStream bos = new ByteArrayOutputStream(64 * 1024);
            try {
                writeLocked(new DataOutputStream(bos));
            } catch (IOException e) {
                return;
            }
            raw = bos.toByteArray();
            dirty = false;
        }
        rebuildIndex();
        File dir = appCtx.getFilesDir();
        File tmp = new File(dir, TMP_NAME);
        File dst = new File(dir, FILE_NAME);
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            GZIPOutputStream gz = new GZIPOutputStream(new BufferedOutputStream(fos, 16 * 1024));
            gz.write(raw);
            gz.finish();
            gz.flush();
            fos.getFD().sync();
        } catch (Throwable t) {
            tmp.delete();
            synchronized (lock) {
                markDirtyLocked();
            }
            return;
        }
        synchronized (lock) {
            if (gen != generation) {
                tmp.delete(); // wiped while writing: do not resurrect data
                return;
            }
            if (!tmp.renameTo(dst)) {
                tmp.delete();
                markDirtyLocked();
            }
        }
    }

    private void rebuildIndexAsync() {
        try {
            io.execute(this::rebuildIndex);
        } catch (Throwable ignored) {
        }
    }

    private void rebuildIndex() {
        String[] keys;
        synchronized (lock) {
            ArrayList<String> k = new ArrayList<>(Math.min(uni.size(), 8192));
            for (Map.Entry<String, Uni> e : uni.entrySet()) {
                if (e.getValue().n >= PROMOTE_USES) k.add(e.getKey());
            }
            keys = k.toArray(new String[0]);
        }
        Arrays.sort(keys);
        promotedIndex = keys;
    }

    /** Enforce caps by dropping the weakest (decayed) entries down to 90% of each cap. */
    private void pruneLocked() {
        int now = nowMin();
        if (uni.size() > MAX_UNIGRAMS) {
            int target = MAX_UNIGRAMS * 9 / 10;
            float[] sc = new float[uni.size()];
            int i = 0;
            for (Uni u : uni.values()) sc[i++] = decayed(u.s, u.t, now);
            Arrays.sort(sc);
            float cut = sc[uni.size() - target];
            uni.values().removeIf(u -> decayed(u.s, u.t, now) < cut);
        }
        if (ngramCount > MAX_NGRAMS) {
            int target = MAX_NGRAMS * 9 / 10;
            float[] sc = new float[ngramCount];
            int i = 0;
            for (Next nx : bi.values()) for (int k = 0; k < nx.size && i < sc.length; k++) sc[i++] = decayed(nx.s[k], nx.t[k], now);
            for (Next nx : tri.values()) for (int k = 0; k < nx.size && i < sc.length; k++) sc[i++] = decayed(nx.s[k], nx.t[k], now);
            Arrays.sort(sc, 0, i);
            float cut = sc[Math.max(0, i - target)];
            pruneNgramsBelow(bi, cut, now);
            pruneNgramsBelow(tri, cut, now);
            ngramCount = countNgrams(bi) + countNgrams(tri);
        }
    }

    private void pruneNgramsBelow(HashMap<String, Next> map, float cut, int now) {
        Iterator<Next> it = map.values().iterator();
        while (it.hasNext()) {
            Next nx = it.next();
            for (int k = nx.size - 1; k >= 0; k--) {
                if (decayed(nx.s[k], nx.t[k], now) < cut) removeAt(nx, k);
            }
            if (nx.size == 0) it.remove();
        }
    }

    private static int countNgrams(HashMap<String, Next> map) {
        int c = 0;
        for (Next nx : map.values()) c += nx.size;
        return c;
    }

    // ---- Binary format (inside gzip) ---------------------------------------------------------
    // int MAGIC, int VERSION, long savedAtMs
    // int nUni   { UTF w, float s, int t, int f, int n, int lower, int capFirst, UTF surface|"" }
    // int nBiCtx { UTF ctx, int k { UTF w, float s, int t } }        (same for trigrams)
    // int nApps  { UTF pkg, int k { UTF w, float s, int t } }
    // int nRej   { UTF key, int count, int t }
    // int nSnip  { UTF trigger, UTF body }

    private void writeLocked(DataOutputStream out) throws IOException {
        out.writeInt(MAGIC);
        out.writeInt(VERSION);
        out.writeLong(System.currentTimeMillis());
        out.writeInt(uni.size());
        for (Map.Entry<String, Uni> e : uni.entrySet()) {
            Uni u = e.getValue();
            out.writeUTF(e.getKey());
            out.writeFloat(u.s);
            out.writeInt(u.t);
            out.writeInt(u.f);
            out.writeInt(u.n);
            out.writeInt(u.lower);
            out.writeInt(u.capFirst);
            out.writeUTF(u.surface != null ? u.surface : "");
        }
        writeNgrams(out, bi);
        writeNgrams(out, tri);
        out.writeInt(apps.size());
        for (Map.Entry<String, HashMap<String, Aw>> e : apps.entrySet()) {
            out.writeUTF(e.getKey());
            out.writeInt(e.getValue().size());
            for (Map.Entry<String, Aw> w : e.getValue().entrySet()) {
                out.writeUTF(w.getKey());
                out.writeFloat(w.getValue().s);
                out.writeInt(w.getValue().t);
            }
        }
        out.writeInt(rejections.size());
        for (Map.Entry<String, Rej> e : rejections.entrySet()) {
            out.writeUTF(e.getKey());
            out.writeInt(e.getValue().count);
            out.writeInt(e.getValue().t);
        }
        out.writeInt(snippets.size());
        for (Map.Entry<String, String> e : snippets.entrySet()) {
            out.writeUTF(e.getKey());
            out.writeUTF(e.getValue());
        }
        out.flush();
    }

    private static void writeNgrams(DataOutputStream out, HashMap<String, Next> map) throws IOException {
        out.writeInt(map.size());
        for (Map.Entry<String, Next> e : map.entrySet()) {
            Next nx = e.getValue();
            out.writeUTF(e.getKey());
            out.writeInt(nx.size);
            for (int i = 0; i < nx.size; i++) {
                out.writeUTF(nx.w[i]);
                out.writeFloat(nx.s[i]);
                out.writeInt(nx.t[i]);
            }
        }
    }

    static final class Loaded {
        HashMap<String, Uni> uni = new HashMap<>(1024);
        HashMap<String, Next> bi = new HashMap<>(1024);
        HashMap<String, Next> tri = new HashMap<>(1024);
        LinkedHashMap<String, HashMap<String, Aw>> apps = new LinkedHashMap<>(16, 0.75f, true);
        HashMap<String, Rej> rej = new HashMap<>();
        LinkedHashMap<String, String> snippets = new LinkedHashMap<>();
    }

    /** Strict reader: validates magic, counts, string shapes and caps. Throws on any malformation. */
    private static Loaded readFrom(InputStream raw, long maxBytes) throws IOException {
        DataInputStream in = new DataInputStream(new BufferedInputStream(
                new CappedInputStream(new GZIPInputStream(raw, 16 * 1024), maxBytes), 16 * 1024));
        if (in.readInt() != MAGIC) throw new IOException("bad magic");
        int ver = in.readInt();
        if (ver < 1 || ver > VERSION) throw new IOException("bad version");
        in.readLong();
        Loaded L = new Loaded();
        int now = nowMin();
        int nUni = count(in, MAX_UNIGRAMS * 2);
        for (int i = 0; i < nUni; i++) {
            String w = in.readUTF();
            Uni u = new Uni();
            u.s = finite(in.readFloat());
            u.t = clampTime(in.readInt(), now);
            u.f = clampTime(in.readInt(), now);
            u.n = Math.max(0, in.readInt());
            u.lower = Math.max(0, in.readInt());
            u.capFirst = Math.max(0, in.readInt());
            String surf = in.readUTF();
            if (!isLearnableWord(w) || !w.equals(w.toLowerCase(Locale.ROOT))) continue;
            if (!surf.isEmpty() && surf.equalsIgnoreCase(w)) u.surface = surf;
            L.uni.put(w, u);
        }
        readNgrams(in, L.bi, now, false);
        readNgrams(in, L.tri, now, true);
        int nApps = count(in, MAX_APPS * 4);
        for (int a = 0; a < nApps; a++) {
            String pkg = in.readUTF();
            int k = count(in, MAX_WORDS_PER_APP * 2);
            HashMap<String, Aw> m = new HashMap<>(Math.max(16, k * 2));
            for (int i = 0; i < k; i++) {
                String w = in.readUTF();
                float s = finite(in.readFloat());
                int t = clampTime(in.readInt(), now);
                if (isLearnableWord(w) && m.size() < MAX_WORDS_PER_APP) m.put(w, new Aw(s, t));
            }
            if (isPackageName(pkg) && L.apps.size() < MAX_APPS) L.apps.put(pkg, m);
        }
        int nRej = count(in, MAX_REJECTIONS * 2);
        for (int i = 0; i < nRej; i++) {
            String key = in.readUTF();
            Rej r = new Rej();
            r.count = Math.max(1, in.readInt());
            r.t = clampTime(in.readInt(), now);
            if (key.indexOf('\u0001') > 0 && key.length() <= 100 && L.rej.size() < MAX_REJECTIONS) L.rej.put(key, r);
        }
        int nSnip = count(in, MAX_SNIPPETS * 2);
        for (int i = 0; i < nSnip; i++) {
            String t = normalizeTrigger(in.readUTF());
            String b = sanitizeBody(in.readUTF());
            if (t != null && b != null && L.snippets.size() < MAX_SNIPPETS) L.snippets.put(t, b);
        }
        return L;
    }

    private static void readNgrams(DataInputStream in, HashMap<String, Next> map, int now, boolean trigram)
            throws IOException {
        int nCtx = count(in, MAX_NGRAMS * 2);
        for (int c = 0; c < nCtx; c++) {
            String ctx = in.readUTF();
            int k = count(in, MAX_NEXT_PER_CTX);
            Next nx = new Next();
            nx.w = new String[Math.max(1, k)];
            nx.s = new float[Math.max(1, k)];
            nx.t = new int[Math.max(1, k)];
            for (int i = 0; i < k; i++) {
                String w = in.readUTF();
                float s = finite(in.readFloat());
                int t = clampTime(in.readInt(), now);
                if (isLearnableWord(w)) {
                    nx.w[nx.size] = w;
                    nx.s[nx.size] = s;
                    nx.t[nx.size] = t;
                    nx.size++;
                }
            }
            if (nx.size > 0 && isValidCtx(ctx, trigram)) map.put(ctx, nx);
        }
    }

    private static boolean isValidCtx(String ctx, boolean trigram) {
        int sp = ctx.indexOf(' ');
        if (!trigram) return sp < 0 && isLearnableWord(ctx);
        return sp > 0 && ctx.indexOf(' ', sp + 1) < 0
                && isLearnableWord(ctx.substring(0, sp)) && isLearnableWord(ctx.substring(sp + 1));
    }

    private static boolean isPackageName(String p) {
        if (p.isEmpty() || p.length() > 200) return false;
        for (int i = 0; i < p.length(); i++) {
            char c = p.charAt(i);
            if (!(Character.isLetterOrDigit(c) || c == '.' || c == '_')) return false;
        }
        return true;
    }

    private static int count(DataInputStream in, int max) throws IOException {
        int n = in.readInt();
        if (n < 0 || n > max) throw new IOException("bad count");
        return n;
    }

    private static float finite(float f) {
        return (Float.isNaN(f) || Float.isInfinite(f) || f < 0f) ? 0f : Math.min(f, 1e6f);
    }

    private static int clampTime(int t, int now) {
        return (t < 0 || t > now + 1) ? now : t;
    }

    /** Merge {@code src} into the live maps (scores add after decay, counts add). Lock held. */
    private void mergeLocked(Loaded src) {
        int now = nowMin();
        for (Map.Entry<String, Uni> e : src.uni.entrySet()) {
            Uni s = e.getValue();
            Uni d = uni.get(e.getKey());
            if (d == null) {
                uni.put(e.getKey(), s);
            } else {
                d.s = decayed(d.s, d.t, now) + decayed(s.s, s.t, now);
                d.t = now;
                d.f = Math.min(d.f, s.f);
                d.n += s.n;
                d.lower += s.lower;
                d.capFirst += s.capFirst;
                if (s.surface != null) d.surface = s.surface;
            }
        }
        mergeNgrams(bi, src.bi, now);
        mergeNgrams(tri, src.tri, now);
        for (Map.Entry<String, HashMap<String, Aw>> e : src.apps.entrySet()) {
            HashMap<String, Aw> d = apps.get(e.getKey());
            if (d == null) {
                if (apps.size() < MAX_APPS) apps.put(e.getKey(), e.getValue());
                continue;
            }
            for (Map.Entry<String, Aw> w : e.getValue().entrySet()) {
                Aw dv = d.get(w.getKey());
                Aw sv = w.getValue();
                if (dv == null) {
                    if (d.size() < MAX_WORDS_PER_APP) d.put(w.getKey(), sv);
                } else {
                    dv.s = decayed(dv.s, dv.t, now) + decayed(sv.s, sv.t, now);
                    dv.t = now;
                }
            }
        }
        for (Map.Entry<String, Rej> e : src.rej.entrySet()) {
            if (!rejections.containsKey(e.getKey()) && rejections.size() < MAX_REJECTIONS) {
                rejections.put(e.getKey(), e.getValue());
            }
        }
        for (Map.Entry<String, String> e : src.snippets.entrySet()) {
            if (snippets.size() < MAX_SNIPPETS || snippets.containsKey(e.getKey())) {
                snippets.put(e.getKey(), e.getValue());
            }
        }
        pruneLocked();
    }

    private void mergeNgrams(HashMap<String, Next> dst, HashMap<String, Next> src, int now) {
        for (Map.Entry<String, Next> e : src.entrySet()) {
            Next s = e.getValue();
            for (int i = 0; i < s.size; i++) {
                Next d = dst.get(e.getKey());
                int at = -1;
                if (d != null) {
                    for (int k = 0; k < d.size; k++) if (d.w[k].equals(s.w[i])) at = k;
                }
                if (at >= 0) {
                    d.s[at] = decayed(d.s[at], d.t[at], now) + decayed(s.s[i], s.t[i], now);
                    d.t[at] = now;
                } else {
                    bump(dst, e.getKey(), s.w[i], now);
                    Next nd = dst.get(e.getKey());
                    for (int k = 0; k < nd.size; k++) {
                        if (nd.w[k].equals(s.w[i])) {
                            nd.s[k] = s.s[i];
                            nd.t[k] = s.t[i];
                        }
                    }
                }
            }
        }
    }

    // ---- Export / import (SAF streams provided by the caller; call off the UI thread) -----------

    /** Writes a gzip snapshot of the whole memory (including snippets) to {@code out}. */
    public void exportTo(OutputStream out) throws IOException {
        byte[] raw;
        synchronized (lock) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(64 * 1024);
            writeLocked(new DataOutputStream(bos));
            raw = bos.toByteArray();
        }
        GZIPOutputStream gz = new GZIPOutputStream(new BufferedOutputStream(out, 16 * 1024));
        gz.write(raw);
        gz.finish();
        gz.flush();
    }

    /** Validates and merges a previously exported file. Returns number of words afterwards. */
    public int importFrom(InputStream in) throws IOException {
        Loaded L = readFrom(in, MAX_IMPORT_BYTES);
        int words;
        synchronized (lock) {
            mergeLocked(L);
            ngramCount = countNgrams(bi) + countNgrams(tri);
            if (!curPkg.isEmpty()) curApp = apps.get(curPkg);
            markDirtyLocked();
            words = uni.size();
        }
        rebuildIndexAsync();
        return words;
    }

    /** Guards against gzip bombs in imported files. */
    private static final class CappedInputStream extends java.io.FilterInputStream {
        private long left;

        CappedInputStream(InputStream in, long cap) {
            super(in);
            this.left = cap;
        }

        @Override
        public int read() throws IOException {
            if (left <= 0) throw new IOException("too large");
            int b = super.read();
            if (b >= 0) left--;
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (left <= 0) throw new IOException("too large");
            int r = super.read(b, off, (int) Math.min(len, left));
            if (r > 0) left -= r;
            return r;
        }
    }
}
