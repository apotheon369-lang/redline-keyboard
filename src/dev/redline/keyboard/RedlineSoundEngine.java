package dev.redline.keyboard;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.SoundPool;
import android.os.SystemClock;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicLongArray;

/**
 * Zero-latency 48kHz procedural PCM sound engine for Redline Keyboard (v4.0.0 APEX).
 * Synthesizes key clicks and Firewall arcade sound effects on-demand into versioned,
 * exact-byte-validated WAV cache buffers played via SoundPool with zero resampling latency,
 * raised-cosine anti-click envelopes, deterministic xorshift32 PRNG, and lock-free playback.
 */
public final class RedlineSoundEngine {
    public static final int PROFILE_OFF = 0;
    public static final int PROFILE_SITH = 1;
    public static final int PROFILE_MECH = 2;
    public static final int PROFILE_ARCADE = 3;
    private static final int PROFILE_PIXEL_RELAY = 8;

    static final String[] LABELS = {"Mute", "Sith", "Mechanical", "8-Bit",
            "Deep Thock", "Glass", "Typewriter", "Velvet", "Pixel Relay"};

    private static final int SAMPLE_RATE = 48000;
    private static final int MAX_STREAMS = 12;
    private static final String CACHE_DIR_NAME = "redline_sfx_v4";
    private static final long RINGER_CACHE_MS = 150L;
    private static final long PREVIEW_WINDOW_MS = 700L;

    // 512 sample readiness bits (8 * 64) for O(1) lock-free lookup on the audio hot path
    private static final int LOADED_BITS_WORDS = 8;
    private static final int MAX_BITSET_SAMPLE_ID = LOADED_BITS_WORDS * 64;

    private final Context appCtx;
    private final AudioManager audioManager;
    private final Object poolLock = new Object();
    private final Object profileLock = new Object();
    private final Object previewLock = new Object();
    private final ExecutorService worker;

    private volatile SoundPool pool;
    private volatile int profile = PROFILE_SITH;
    private volatile float volume = 0.55f;
    private volatile boolean released = false;

    private static final long RETRY_COOLDOWN_MS = 3000L;
    private final AtomicIntegerArray keySounds = new AtomicIntegerArray(LABELS.length * 4);
    private final boolean[] profileRequested = new boolean[LABELS.length];
    private final long[] profileLastFailMs = new long[LABELS.length];
    private final AtomicLongArray loadedBits = new AtomicLongArray(LOADED_BITS_WORDS);

    // Arcade game SFX (loaded lazily on first arcade trigger)
    private volatile int sfxLaser, sfxExplosion, sfxHit, sfxPowerup, sfxGameOver;
    private boolean arcadeRequested = false;
    private long arcadeLastFailMs = 0L;

    // Pending single-shot preview replay when switching to an unloaded profile in Settings
    private volatile int pendingPreviewProfile = -1;
    private volatile int pendingPreviewKind = -1;
    private volatile int pendingPreviewKeyCode = 0;
    private volatile long pendingPreviewAtMs = 0L;

    // Lightweight ringer mode cache to avoid repeated Binder IPC during rapid typing chords
    private volatile int cachedRingerMode = AudioManager.RINGER_MODE_NORMAL;
    private volatile long lastRingerCheckMs = 0L;

    // Deterministic lock-free xorshift32 PRNG state for subtle per-stroke pitch organicity
    private int prngState = 0x517CC1B7;

    private File cacheDir;

    public RedlineSoundEngine(Context context) {
        Context app = context != null ? context.getApplicationContext() : null;
        this.appCtx = app != null ? app : context;
        AudioManager am = null;
        if (this.appCtx != null) {
            try {
                am = (AudioManager) this.appCtx.getSystemService(Context.AUDIO_SERVICE);
            } catch (Throwable ignored) {}
        }
        this.audioManager = am;
        this.worker = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "redline-sfx-v4");
            t.setDaemon(true);
            return t;
        });
        initAsync();
    }

    public void setProfile(int profile) {
        int clamped = Math.max(PROFILE_OFF, Math.min(LABELS.length - 1, profile));
        synchronized (profileLock) {
            this.profile = clamped;
        }
        if (clamped != PROFILE_OFF) {
            ensureProfileLoadedAsync(clamped);
        }
    }

    public int getProfile() {
        return profile;
    }

    public String getProfileLabel() {
        int p = profile;
        if (p < 0 || p >= LABELS.length) p = PROFILE_OFF;
        return LABELS[p].toUpperCase(Locale.ROOT);
    }

    public int cycleProfile() {
        int next;
        synchronized (profileLock) {
            next = (profile + 1) % LABELS.length;
            profile = next;
        }
        if (next != PROFILE_OFF) {
            ensureProfileLoadedAsync(next);
        }
        return next;
    }

    public void setVolume(float vol) {
        if (Float.isNaN(vol)) return;
        this.volume = Math.max(0f, Math.min(1f, vol));
    }

    private void initAsync() {
        if (appCtx == null || released) return;
        try {
            worker.execute(() -> {
                if (released) return;
                SoundPool sp = null;
                try {
                    AudioAttributes attrs = new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build();
                    sp = new SoundPool.Builder()
                            .setMaxStreams(MAX_STREAMS)
                            .setAudioAttributes(attrs)
                            .build();
                    sp.setOnLoadCompleteListener(this::onSampleLoadComplete);

                    File dir = new File(appCtx.getCacheDir(), CACHE_DIR_NAME);
                    if (!dir.exists()) {
                        //noinspection ResultOfMethodCallIgnored
                        dir.mkdirs();
                    }

                    synchronized (poolLock) {
                        if (released) {
                            safeReleasePool(sp);
                            return;
                        }
                        this.cacheDir = dir;
                        this.pool = sp;
                        sp = null;
                    }

                    // Lazy-load ONLY the currently active profile at startup
                    int active = this.profile;
                    if (active != PROFILE_OFF) {
                        loadProfileOnWorker(active);
                    }
                } catch (Throwable ignored) {
                    if (sp != null) safeReleasePool(sp);
                }
            });
        } catch (Throwable ignored) {}
    }

    private void ensureProfileLoadedAsync(final int slot) {
        if (released || slot <= PROFILE_OFF || slot >= LABELS.length) return;
        long now = SystemClock.elapsedRealtime();
        synchronized (poolLock) {
            if (profileRequested[slot]) return;
            long lastFail = profileLastFailMs[slot];
            if (lastFail != 0L && (now - lastFail) < RETRY_COOLDOWN_MS) return;
        }
        try {
            worker.execute(() -> loadProfileOnWorker(slot));
        } catch (Throwable ignored) {}
    }

    private void ensureArcadeLoadedAsync() {
        if (released) return;
        long now = SystemClock.elapsedRealtime();
        synchronized (poolLock) {
            if (arcadeRequested) return;
            if (arcadeLastFailMs != 0L && (now - arcadeLastFailMs) < RETRY_COOLDOWN_MS) return;
        }
        try {
            worker.execute(this::loadArcadeOnWorker);
        } catch (Throwable ignored) {}
    }

    private static int keySoundIdx(int slot, int kind) {
        return (slot << 2) | (kind & 3);
    }

    private int loadKeySound(SoundPool sp, File dir, int slot, int kind,
                             String filename, int ms, int minSamples, PcmSupplier supplier) {
        int existing = keySounds.get(keySoundIdx(slot, kind));
        if (existing > 0) return existing;
        int sid = loadSynthSafe(sp, dir, filename, ms, minSamples, supplier);
        if (sid > 0) {
            keySounds.set(keySoundIdx(slot, kind), sid);
            if (isSampleLoaded(sid)) {
                maybeTriggerPendingPreview(sid);
            }
        }
        return sid;
    }

    private void loadProfileOnWorker(int slot) {
        if (released || slot <= PROFILE_OFF || slot >= LABELS.length) return;
        SoundPool sp;
        File dir;
        synchronized (poolLock) {
            if (released || pool == null || cacheDir == null || profileRequested[slot]) return;
            profileRequested[slot] = true;
            sp = pool;
            dir = cacheDir;
        }

        int s0 = 0, s1 = 0, s2 = 0, s3 = 0;
        switch (slot) {
            case PROFILE_SITH:
                s0 = loadKeySound(sp, dir, slot, 0, "sith_key.wav", 18, 64,
                        () -> synthClick(1350f, 320f, 18, 0.70f, 0x101));
                s1 = loadKeySound(sp, dir, slot, 1, "sith_space.wav", 28, 64,
                        () -> synthClick(480f, 140f, 28, 0.85f, 0x102));
                s2 = loadKeySound(sp, dir, slot, 2, "sith_del.wav", 22, 64,
                        () -> synthClick(760f, 210f, 22, 0.75f, 0x103));
                s3 = loadKeySound(sp, dir, slot, 3, "sith_enter.wav", 42, 64,
                        () -> synthDualTone(520f, 880f, 42, 0.80f));
                break;

            case PROFILE_MECH:
                s0 = loadKeySound(sp, dir, slot, 0, "mech_key.wav", 14, 64,
                        () -> synthMech(2400f, 14, 0.80f, 0x201));
                s1 = loadKeySound(sp, dir, slot, 1, "mech_space.wav", 24, 64,
                        () -> synthMech(900f, 24, 0.90f, 0x202));
                s2 = loadKeySound(sp, dir, slot, 2, "mech_del.wav", 18, 64,
                        () -> synthMech(1500f, 18, 0.80f, 0x203));
                s3 = loadKeySound(sp, dir, slot, 3, "mech_enter.wav", 28, 64,
                        () -> synthMech(1100f, 28, 0.95f, 0x204));
                break;

            case PROFILE_ARCADE:
                s0 = loadKeySound(sp, dir, slot, 0, "arc_key.wav", 18, 64,
                        () -> synthSquare(880f, 660f, 18, 0.55f));
                s1 = loadKeySound(sp, dir, slot, 1, "arc_space.wav", 24, 64,
                        () -> synthSquare(440f, 520f, 24, 0.60f));
                s2 = loadKeySound(sp, dir, slot, 2, "arc_del.wav", 22, 64,
                        () -> synthSquare(520f, 280f, 22, 0.60f));
                s3 = loadKeySound(sp, dir, slot, 3, "arc_enter.wav", 38, 64,
                        () -> synthSquare(660f, 1100f, 38, 0.65f));
                break;

            case 4: // Deep Thock
                s0 = loadKeySound(sp, dir, slot, 0, "deep_thock_0.wav", 22, 64,
                        () -> synthMech(370f, 22, 0.66f, 0x401));
                s1 = loadKeySound(sp, dir, slot, 1, "deep_thock_1.wav", 32, 64,
                        () -> synthMech(205f, 32, 0.75f, 0x402));
                s2 = loadKeySound(sp, dir, slot, 2, "deep_thock_2.wav", 24, 64,
                        () -> synthMech(530f, 24, 0.62f, 0x403));
                s3 = loadKeySound(sp, dir, slot, 3, "deep_thock_3.wav", 35, 64,
                        () -> synthMech(295f, 35, 0.80f, 0x404));
                break;

            case 5: // Glass
                s0 = loadKeySound(sp, dir, slot, 0, "glass_0.wav", 27, 64,
                        () -> synthChime(1870f, 27, 0.43f));
                s1 = loadKeySound(sp, dir, slot, 1, "glass_1.wav", 38, 64,
                        () -> synthChime(880f, 38, 0.46f));
                s2 = loadKeySound(sp, dir, slot, 2, "glass_2.wav", 23, 64,
                        () -> synthChime(1260f, 23, 0.45f));
                s3 = loadKeySound(sp, dir, slot, 3, "glass_3.wav", 66, 64,
                        () -> synthChime(1397f, 66, 0.53f));
                break;

            case 6: // Typewriter
                s0 = loadKeySound(sp, dir, slot, 0, "typewriter_0.wav", 13, 64,
                        () -> synthMech(3200f, 13, 0.62f, 0x601));
                s1 = loadKeySound(sp, dir, slot, 1, "typewriter_1.wav", 25, 64,
                        () -> synthMech(1020f, 25, 0.75f, 0x602));
                s2 = loadKeySound(sp, dir, slot, 2, "typewriter_2.wav", 20, 64,
                        () -> synthMech(2100f, 20, 0.66f, 0x603));
                s3 = loadKeySound(sp, dir, slot, 3, "typewriter_3.wav", 67, 64,
                        () -> synthDualTone(2637f, 1976f, 67, 0.57f));
                break;

            case 7: // Velvet
                s0 = loadKeySound(sp, dir, slot, 0, "velvet_0.wav", 19, 64,
                        () -> synthChime(600f, 19, 0.29f));
                s1 = loadKeySound(sp, dir, slot, 1, "velvet_1.wav", 27, 64,
                        () -> synthChime(250f, 27, 0.36f));
                s2 = loadKeySound(sp, dir, slot, 2, "velvet_2.wav", 20, 64,
                        () -> synthChime(405f, 20, 0.32f));
                s3 = loadKeySound(sp, dir, slot, 3, "velvet_3.wav", 43, 64,
                        () -> synthChime(510f, 43, 0.38f));
                break;

            case PROFILE_PIXEL_RELAY:
                s0 = loadKeySound(sp, dir, slot, 0, "pixel_relay_0.wav", 12, 64,
                        () -> synthSquare(1280f, 720f, 12, 0.28f));
                s1 = loadKeySound(sp, dir, slot, 1, "pixel_relay_1.wav", 22, 64,
                        () -> synthMech(280f, 22, 0.42f, 0x802));
                s2 = loadKeySound(sp, dir, slot, 2, "pixel_relay_2.wav", 20, 64,
                        () -> synthSquare(660f, 300f, 20, 0.33f));
                s3 = loadKeySound(sp, dir, slot, 3, "pixel_relay_3.wav", 31, 64,
                        () -> synthDualTone(620f, 930f, 31, 0.43f));
                break;

            default:
                break;
        }

        if (!released && (s0 <= 0 || s1 <= 0 || s2 <= 0 || s3 <= 0)) {
            synchronized (poolLock) {
                profileRequested[slot] = false;
                profileLastFailMs[slot] = SystemClock.elapsedRealtime();
            }
        }
    }

    private void loadArcadeOnWorker() {
        if (released) return;
        SoundPool sp;
        File dir;
        synchronized (poolLock) {
            if (released || pool == null || cacheDir == null || arcadeRequested) return;
            arcadeRequested = true;
            sp = pool;
            dir = cacheDir;
        }

        if (sfxLaser <= 0) {
            sfxLaser = loadSynthSafe(sp, dir, "sfx_laser.wav", 55, 64,
                    () -> synthSquare(1480f, 360f, 55, 0.65f));
        }
        if (sfxExplosion <= 0) {
            sfxExplosion = loadSynthSafe(sp, dir, "sfx_boom.wav", 140, 128,
                    () -> synthNoiseDecay(140, 0.85f, 0xA02));
        }
        if (sfxHit <= 0) {
            sfxHit = loadSynthSafe(sp, dir, "sfx_hit.wav", 70, 64,
                    () -> synthSquare(320f, 110f, 70, 0.75f));
        }
        if (sfxPowerup <= 0) {
            sfxPowerup = loadSynthSafe(sp, dir, "sfx_pwr.wav", 95, 64,
                    () -> synthDualTone(660f, 1320f, 95, 0.70f));
        }
        if (sfxGameOver <= 0) {
            sfxGameOver = loadSynthSafe(sp, dir, "sfx_over.wav", 240, 64,
                    () -> synthSquare(440f, 110f, 240, 0.75f));
        }

        if (!released && (sfxLaser <= 0 || sfxExplosion <= 0 || sfxHit <= 0
                || sfxPowerup <= 0 || sfxGameOver <= 0)) {
            synchronized (poolLock) {
                arcadeRequested = false;
                arcadeLastFailMs = SystemClock.elapsedRealtime();
            }
        }
    }

    private void onSampleLoadComplete(SoundPool sp, int sampleId, int status) {
        if (released || status != 0 || sampleId <= 0) return;
        markSampleLoaded(sampleId);
        maybeTriggerPendingPreview(sampleId);
    }

    private void maybeTriggerPendingPreview(int sampleId) {
        int keyCodeToPlay = Integer.MIN_VALUE;
        synchronized (previewLock) {
            int pProf = pendingPreviewProfile;
            int pKind = pendingPreviewKind;
            if (pProf > PROFILE_OFF && pProf == this.profile && pKind >= 0 && pKind < 4) {
                if (keySounds.get(keySoundIdx(pProf, pKind)) == sampleId) {
                    long age = SystemClock.elapsedRealtime() - pendingPreviewAtMs;
                    pendingPreviewProfile = -1;
                    pendingPreviewKind = -1;
                    if (age >= 0L && age <= PREVIEW_WINDOW_MS) {
                        keyCodeToPlay = pendingPreviewKeyCode;
                    }
                }
            }
        }
        if (keyCodeToPlay != Integer.MIN_VALUE) {
            playKey(keyCodeToPlay);
        }
    }

    private void markSampleLoaded(int sampleId) {
        if (sampleId <= 0 || sampleId >= MAX_BITSET_SAMPLE_ID) return;
        int word = sampleId >>> 6;
        long bit = 1L << (sampleId & 63);
        while (true) {
            long cur = loadedBits.get(word);
            long next = cur | bit;
            if (cur == next || loadedBits.compareAndSet(word, cur, next)) {
                return;
            }
        }
    }

    private boolean isSampleLoaded(int sampleId) {
        if (sampleId <= 0) return false;
        if (sampleId >= MAX_BITSET_SAMPLE_ID) return true;
        int word = sampleId >>> 6;
        long bit = 1L << (sampleId & 63);
        return (loadedBits.get(word) & bit) != 0L;
    }

    private boolean isMutedBySystem() {
        if (audioManager == null) return false;
        long now = SystemClock.elapsedRealtime();
        int mode = cachedRingerMode;
        if (now - lastRingerCheckMs >= RINGER_CACHE_MS || lastRingerCheckMs == 0L) {
            try {
                mode = audioManager.getRingerMode();
                cachedRingerMode = mode;
                lastRingerCheckMs = now;
            } catch (Throwable ignored) {}
        }
        return mode != AudioManager.RINGER_MODE_NORMAL;
    }

    public void playKey(int keyCode) {
        if (released) return;
        int p = this.profile;
        float vol = this.volume;
        if (p <= PROFILE_OFF || p >= LABELS.length || vol <= 0f) return;
        if (isMutedBySystem()) return;

        SoundPool sp = this.pool;
        if (sp == null) return;

        int kind;
        switch (keyCode) {
            case KeySpec.CODE_SPACE:
                kind = 1;
                break;
            case KeySpec.CODE_DELETE:
                kind = 2;
                break;
            case KeySpec.CODE_ENTER:
                kind = 3;
                break;
            default:
                kind = 0;
                break;
        }

        int id = keySounds.get(keySoundIdx(p, kind));
        if (id == 0 || !isSampleLoaded(id)) {
            synchronized (previewLock) {
                pendingPreviewProfile = p;
                pendingPreviewKind = kind;
                pendingPreviewKeyCode = keyCode;
                pendingPreviewAtMs = SystemClock.elapsedRealtime();
            }
            ensureProfileLoadedAsync(p);
            int recheckId = keySounds.get(keySoundIdx(p, kind));
            if (recheckId > 0 && isSampleLoaded(recheckId)) {
                maybeTriggerPendingPreview(recheckId);
            }
            return;
        }

        float rate;
        if (kind == 0) {
            float basePitch = 1.0f;
            if (keyCode < 0) {
                // Modifiers / special keys: slightly deeper mechanical weight
                basePitch = 0.94f;
            } else if (keyCode >= '0' && keyCode <= '9') {
                // Number row: crisp slightly higher transient
                basePitch = 1.04f;
            } else if (keyCode > 0 && !Character.isLetter(keyCode)) {
                // Punctuation & symbols
                basePitch = 1.02f;
            }
            rate = basePitch + (nextRandFloat() - 0.5f) * 0.06f;
        } else {
            rate = 0.99f + nextRandFloat() * 0.02f;
        }
        if (rate < 0.5f) rate = 0.5f;
        if (rate > 2.0f) rate = 2.0f;

        try {
            sp.play(id, vol, vol, 1, 0, rate);
        } catch (Throwable ignored) {}
    }

    public void playLaser() {
        playGameSfx(sfxLaser, 0.45f, 1.0f);
    }

    public void playExplosion() {
        playGameSfx(sfxExplosion, 0.65f, 0.92f + nextRandFloat() * 0.18f);
    }

    public void playHit() {
        playGameSfx(sfxHit, 0.60f, 1.0f);
    }

    public void playPowerup() {
        playGameSfx(sfxPowerup, 0.65f, 1.0f);
    }

    public void playGameOver() {
        playGameSfx(sfxGameOver, 0.70f, 1.0f);
    }

    public void playBossAlarm() {
        playGameSfx(sfxGameOver, 0.75f, 1.45f);
    }

    public void playBossDeath() {
        playGameSfx(sfxExplosion, 0.90f, 0.55f);
    }

    private void playGameSfx(int id, float scale, float rate) {
        if (released) return;
        int p = this.profile;
        float vol = this.volume;
        if (p == PROFILE_OFF || vol <= 0f) return;
        if (isMutedBySystem()) return;

        if (id == 0) {
            ensureArcadeLoadedAsync();
            return;
        }
        if (!isSampleLoaded(id)) return;

        SoundPool sp = this.pool;
        if (sp == null) return;
        float v = Math.min(1.0f, vol * scale);
        try {
            sp.play(id, v, v, 1, 0, rate);
        } catch (Throwable ignored) {}
    }

    public void release() {
        SoundPool sp;
        synchronized (poolLock) {
            if (released) return;
            released = true;
            sp = this.pool;
            this.pool = null;
            for (int i = 0; i < LOADED_BITS_WORDS; i++) {
                loadedBits.set(i, 0L);
            }
        }
        try {
            worker.shutdownNow();
        } catch (Throwable ignored) {}
        if (sp != null) {
            safeReleasePool(sp);
        }
    }

    private static void safeReleasePool(SoundPool sp) {
        try {
            sp.setOnLoadCompleteListener(null);
        } catch (Throwable ignored) {}
        try {
            sp.release();
        } catch (Throwable ignored) {}
    }

    // Lock-free deterministic xorshift32 PRNG returning [0, 1)
    private float nextRandFloat() {
        int x = prngState;
        x ^= (x << 13);
        x ^= (x >>> 17);
        x ^= (x << 5);
        prngState = (x == 0) ? 0x517CC1B7 : x;
        return (x & 0x00FFFFFF) / 16777216.0f;
    }

    private static int xorshiftNext(int state) {
        int x = (state == 0) ? 0x6D2B79F5 : state;
        x ^= (x << 13);
        x ^= (x >>> 17);
        x ^= (x << 5);
        return x;
    }

    private static double xorshiftBipolar(int state) {
        return ((state & 0x00FFFFFF) / 8388608.0) - 1.0;
    }

    private interface PcmSupplier {
        short[] generate();
    }

    private static int calcSampleCount(int ms, int minSamples) {
        return Math.max(minSamples, (SAMPLE_RATE * ms) / 1000);
    }

    /**
     * Loads a cached 48kHz WAV into SoundPool with exact-byte-length validation
     * and per-file error recovery (never tears down the whole SoundPool on a single I/O error).
     */
    private int loadSynthSafe(SoundPool sp, File dir, String filename, int ms, int minSamples, PcmSupplier supplier) {
        if (released) return 0;
        File file = new File(dir, filename);
        long expectedBytes = 44L + (long) calcSampleCount(ms, minSamples) * 2L;
        try {
            if (!file.isFile() || file.length() != expectedBytes) {
                if (!dir.isDirectory()) {
                    //noinspection ResultOfMethodCallIgnored
                    dir.mkdirs();
                }
                short[] pcm = supplier.generate();
                long actualExpected = 44L + (long) pcm.length * 2L;
                File draft = File.createTempFile("sfx-", ".wav", dir);
                try {
                    writeWav(draft, pcm);
                    if (!draft.renameTo(file)) {
                        // Concurrent writer may have already published the valid file; otherwise replace
                        if (!file.isFile() || file.length() != actualExpected) {
                            //noinspection ResultOfMethodCallIgnored
                            file.delete();
                            if (!draft.renameTo(file)) {
                                return 0;
                            }
                        }
                    }
                } finally {
                    if (draft.exists()) {
                        //noinspection ResultOfMethodCallIgnored
                        draft.delete();
                    }
                }
            }
            synchronized (poolLock) {
                if (released || this.pool != sp) return 0;
                return sp.load(file.getAbsolutePath(), 1);
            }
        } catch (Throwable ignored) {
            return 0;
        }
    }

    /**
     * Raised-cosine anti-click attack & release fade to guarantee zero DC step pops.
     */
    private static double edgeEnvelope(int i, int n, int attackSamples, int releaseSamples) {
        double g = 1.0;
        if (attackSamples > 0 && i < attackSamples) {
            g *= 0.5 * (1.0 - Math.cos(Math.PI * i / attackSamples));
        }
        int rem = n - 1 - i;
        if (releaseSamples > 0 && rem < releaseSamples) {
            g *= 0.5 * (1.0 - Math.cos(Math.PI * rem / releaseSamples));
        }
        return g;
    }

    private static short clampPcm(double s) {
        double scaled = s * 32767.0;
        if (scaled > 32767.0) return 32767;
        if (scaled < -32767.0) return -32767;
        return (short) scaled;
    }

    private static short[] synthClick(float fStart, float fEnd, int ms, float amp, int seed) {
        int n = calcSampleCount(ms, 64);
        short[] out = new short[n];
        int attack = Math.min(n / 10, (SAMPLE_RATE * 1) / 1000);       // ~1ms raised-cosine attack
        int release = Math.min(n / 4, (SAMPLE_RATE * 3) / 1000);       // ~3ms raised-cosine release
        double phase = 0.0;
        int rng = seed;
        for (int i = 0; i < n; i++) {
            double t = (double) i / n;
            double env = Math.exp(-t * 5.5) * edgeEnvelope(i, n, attack, release);
            double freq = fStart + (fEnd - fStart) * t;
            phase += 2.0 * Math.PI * freq / SAMPLE_RATE;
            double transientNoise = 0.0;
            if (i < n / 5) {
                rng = xorshiftNext(rng);
                transientNoise = xorshiftBipolar(rng) * 0.35;
            }
            double s = (Math.sin(phase) * 0.8 + transientNoise) * env * amp;
            out[i] = clampPcm(s);
        }
        return out;
    }

    private static short[] synthMech(float freq, int ms, float amp, int seed) {
        int n = calcSampleCount(ms, 64);
        short[] out = new short[n];
        int attack = Math.min(n / 12, (SAMPLE_RATE / 2000));           // ~0.5ms crisp attack
        int release = Math.min(n / 4, (SAMPLE_RATE * 3) / 1000);       // ~3ms anti-click release
        double phase = 0.0;
        int rng = seed;
        for (int i = 0; i < n; i++) {
            double t = (double) i / n;
            double env = Math.exp(-t * 7.5) * edgeEnvelope(i, n, attack, release);
            phase += 2.0 * Math.PI * freq / SAMPLE_RATE;
            double click = 0.0;
            if (i < n / 4) {
                rng = xorshiftNext(rng);
                click = xorshiftBipolar(rng) * 0.65;
            }
            double body = Math.sin(phase) * 0.55;
            double s = (click + body) * env * amp;
            out[i] = clampPcm(s);
        }
        return out;
    }

    private static short[] synthSquare(float fStart, float fEnd, int ms, float amp) {
        int n = calcSampleCount(ms, 64);
        short[] out = new short[n];
        int attack = Math.min(n / 10, (SAMPLE_RATE * 2) / 1000);       // ~2ms anti-click attack
        int release = Math.min(n / 5, (SAMPLE_RATE * 4) / 1000);       // ~4ms anti-click release
        double phase = 0.0;
        for (int i = 0; i < n; i++) {
            double t = (double) i / n;
            double env = (1.0 - t) * (1.0 - t * 0.4) * edgeEnvelope(i, n, attack, release);
            double freq = fStart + (fEnd - fStart) * t;
            phase += 2.0 * Math.PI * freq / SAMPLE_RATE;
            double sq = Math.sin(phase) >= 0.0 ? 1.0 : -1.0;
            double s = sq * env * amp * 0.65;
            out[i] = clampPcm(s);
        }
        return out;
    }

    private static short[] synthDualTone(float f1, float f2, int ms, float amp) {
        int n = calcSampleCount(ms, 64);
        short[] out = new short[n];
        int attack = Math.min(n / 10, (SAMPLE_RATE * 2) / 1000);
        int release = Math.min(n / 4, (SAMPLE_RATE * 5) / 1000);
        double p1 = 0.0, p2 = 0.0;
        int half = n / 2;
        for (int i = 0; i < n; i++) {
            double t = (double) i / n;
            double env = Math.exp(-t * 3.5) * edgeEnvelope(i, n, attack, release);
            double f = (i < half) ? f1 : f2;
            p1 += 2.0 * Math.PI * f / SAMPLE_RATE;
            p2 += 2.0 * Math.PI * (f * 1.5) / SAMPLE_RATE;
            double s = (Math.sin(p1) * 0.7 + Math.sin(p2) * 0.3) * env * amp;
            out[i] = clampPcm(s);
        }
        return out;
    }

    private static short[] synthChime(float frequency, int ms, float amp) {
        int n = calcSampleCount(ms, 64);
        short[] out = new short[n];
        int attack = Math.min(n / 10, (SAMPLE_RATE * 2) / 1000);
        int release = Math.min(n / 4, (SAMPLE_RATE * 5) / 1000);
        for (int i = 0; i < n; i++) {
            double t = (double) i / n;
            double phase = 2.0 * Math.PI * frequency * i / SAMPLE_RATE;
            double tone = Math.sin(phase) + 0.22 * Math.sin(phase * 2.76) * Math.exp(-t * 5.0);
            double env = Math.exp(-t * 5.5) * edgeEnvelope(i, n, attack, release);
            double s = tone * env * amp * 0.80;
            out[i] = clampPcm(s);
        }
        return out;
    }

    private static short[] synthNoiseDecay(int ms, float amp, int seed) {
        int n = calcSampleCount(ms, 128);
        short[] out = new short[n];
        int attack = Math.min(n / 12, (SAMPLE_RATE * 2) / 1000);
        int release = Math.min(n / 5, (SAMPLE_RATE * 8) / 1000);
        double lp = 0.0;
        int rng = seed;
        for (int i = 0; i < n; i++) {
            double t = (double) i / n;
            double env = Math.exp(-t * 4.2) * edgeEnvelope(i, n, attack, release);
            rng = xorshiftNext(rng);
            double rnd = xorshiftBipolar(rng);
            // Adjusted one-pole coefficient for 48kHz to preserve warm sub-bass boom
            lp = lp * 0.84 + rnd * 0.16;
            double s = lp * 1.45 * env * amp;
            out[i] = clampPcm(s);
        }
        return out;
    }

    private static void writeWav(File file, short[] pcm) throws IOException {
        int dataSize = pcm.length * 2;
        byte[] header = new byte[44];
        int totalDataLen = dataSize + 36;
        int byteRate = SAMPLE_RATE * 2;

        header[0] = 'R'; header[1] = 'I'; header[2] = 'F'; header[3] = 'F';
        putIntLE(header, 4, totalDataLen);
        header[8] = 'W'; header[9] = 'A'; header[10] = 'V'; header[11] = 'E';
        header[12] = 'f'; header[13] = 'm'; header[14] = 't'; header[15] = ' ';
        putIntLE(header, 16, 16);
        putShortLE(header, 20, (short) 1);
        putShortLE(header, 22, (short) 1);
        putIntLE(header, 24, SAMPLE_RATE);
        putIntLE(header, 28, byteRate);
        putShortLE(header, 32, (short) 2);
        putShortLE(header, 34, (short) 16);
        header[36] = 'd'; header[37] = 'a'; header[38] = 't'; header[39] = 'a';
        putIntLE(header, 40, dataSize);

        try (FileOutputStream fos = new FileOutputStream(file)) {
            fos.write(header);
            byte[] buf = new byte[dataSize];
            for (int i = 0; i < pcm.length; i++) {
                buf[i * 2] = (byte) (pcm[i] & 0xff);
                buf[i * 2 + 1] = (byte) ((pcm[i] >> 8) & 0xff);
            }
            fos.write(buf);
        }
    }

    private static void putIntLE(byte[] b, int off, int v) {
        b[off] = (byte) (v & 0xff);
        b[off + 1] = (byte) ((v >> 8) & 0xff);
        b[off + 2] = (byte) ((v >> 16) & 0xff);
        b[off + 3] = (byte) ((v >> 24) & 0xff);
    }

    private static void putShortLE(byte[] b, int off, short v) {
        b[off] = (byte) (v & 0xff);
        b[off + 1] = (byte) ((v >> 8) & 0xff);
    }
}
