package dev.redline.keyboard;

import android.Manifest;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.speech.RecognitionListener;
import android.speech.RecognitionService;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Redline Instant AI Voice Dictation Engine (v4.0.0 APEX — Android 8 - 15).
 *
 * Features:
 * 1. Transient AudioFocusRequest (AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE) per session
 * 2. Static WeakReference session-guarded RecognitionListener + full handler teardown on release()
 * 3. Off-UI-thread PackageManager RecognitionService discovery caching
 * 4. Monotonic SystemClock.elapsedRealtime() watchdogs & sustained-RMS speech gate
 * 5. Graceful stopListening() + 700ms final-rescoring window on manual stop(true)
 * 6. BadParcelableException-safe Bundle extraction & single-pass context-aware punctuation formatter
 */
public final class VoiceController {

    public interface Callback {
        void onVoiceStateChanged(boolean listening, String statusText);
        void onVoiceRms(float normalizedLevel); // 0..1
        void onVoicePartial(String partialText);
        void onVoiceFinal(String formattedText);
        void onVoicePermissionNeeded();
        void onVoiceNeedForegroundFallback();
        void onVoiceError(String message);
    }

    private static final long START_READY_TIMEOUT_MS = 3500L;
    private static final long IDLE_SILENCE_TIMEOUT_MS = 12000L;
    private static final long DECODE_TIMEOUT_MS = 6000L;
    private static final long FINALIZE_TIMEOUT_MS = 700L;
    private static final long MAX_SESSION_MS = 60000L;

    static final float RMS_SPEECH_THRESHOLD_DB = 2.5f;
    static final int RMS_SUSTAINED_FRAMES_REQUIRED = 4;

    // Context-safety word sets to preserve normal English prose in formatSpokenText()
    private static final Set<String> PERIOD_PREV_BLOCK = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "a", "the", "this", "that", "my", "her", "his", "our", "their", "its", "your",
            "grace", "time", "waiting", "trial", "short", "long", "brief", "extended", "certain",
            "pay", "billing", "probation", "gestation", "incubation", "recovery", "cooling",
            "quiet", "busy", "dark", "golden", "modern", "ancient", "early", "late", "same",
            "entire", "whole", "next", "last", "first", "second", "third", "final", "one", "two", "three"
    )));
    private static final Set<String> PERIOD_NEXT_BLOCK = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "of", "in", "for", "was", "is", "are", "were", "between", "from", "during",
            "piece", "drama", "table", "end", "after", "before", "when", "where", "until"
    )));
    private static final Set<String> COLON_PREV_BLOCK = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "a", "the", "my", "his", "her", "your", "our", "their"
    )));
    private static final Set<String> COLON_NEXT_BLOCK = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "cancer", "cleanse", "health", "surgery", "polyp", "polyps", "scope", "screening", "wall"
    )));
    private static final Set<String> DASH_PREV_BLOCK = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "door", "a", "the", "mad", "quick", "yard", "meter", "slap", "rainbow", "geometry",
            "pine", "car", "front", "rear", "on", "to", "and", "will", "can", "would", "could", "might"
    )));
    private static final Set<String> DASH_NEXT_BLOCK = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "of", "to", "out", "in", "off", "away", "cam", "board", "for", "through",
            "into", "around", "down", "up", "back", "over"
    )));
    private static final Set<String> SLASH_PREV_BLOCK = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "a", "the", "to", "and", "will", "can", "would", "could", "might"
    )));
    private static final Set<String> SLASH_NEXT_BLOCK = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "prices", "costs", "budgets", "rates", "spending", "jobs", "taxes",
            "the", "a", "through", "at", "down", "it", "them"
    )));

    // Cached off-UI-thread PackageManager discovery results
    private static final Object SERVICE_CACHE_LOCK = new Object();
    private static volatile ComponentName cachedRecService = null;
    private static volatile boolean recServiceResolved = false;
    private static volatile Boolean cachedSystemSpeechAvailable = null;
    private static volatile boolean prewarmStarted = false;

    private final Context ctx;
    private final RedlinePrefs prefs;
    private final Callback callback;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private SpeechRecognizer recognizer;
    private AudioFocusRequest activeAudioFocus;
    private volatile boolean listening = false;
    private volatile boolean released = false;
    private boolean finalizing = false;
    private boolean readyReceived = false;
    private boolean gotAudioOrSpeech = false;
    private int sustainedRmsFrames = 0;
    private String lastPartial = "";
    private long startMs = 0L;
    private int sessionSeq = 0;
    private float smoothedRms = 0f;
    private int[] ladder = {VoiceEngines.ONLINE};
    private int rung = 0;
    private boolean handsFreeRunning = false;
    private int busyRetries = 0;

    private Runnable startWatchdog;
    private Runnable idleWatchdog;
    private Runnable maxSessionWatchdog;
    private Runnable finalizeWatchdog;

    public VoiceController(Context serviceCtx, RedlinePrefs prefs, Callback callback) {
        // Keep the actual Service/Activity context (NOT getApplicationContext) so Android 13+ mic attribution works.
        this.ctx = serviceCtx;
        this.prefs = prefs;
        this.callback = callback;
        prewarmServiceDiscoveryAsync(serviceCtx);
    }

    /** The keyboard must still be on screen for hands-free dictation to reopen the mic. */
    private boolean hostReady() {
        return !(ctx instanceof android.inputmethodservice.InputMethodService)
                || ((android.inputmethodservice.InputMethodService) ctx).isInputViewShown();
    }

    public boolean isListening() {
        return listening;
    }

    public boolean hasMicPermission() {
        if (ctx == null) return false;
        try {
            return ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    public void toggle() {
        if (released) return;
        runOnMain(() -> {
            if (released) return;
            if (listening) {
                stop(true);
            } else {
                start();
            }
        });
    }

    public void start() {
        if (released) return;
        runOnMain(() -> {
            if (released) return;
            if (!hasMicPermission()) {
                resetStateAndDestroy();
                callback.onVoiceRms(0f);
                callback.onVoiceStateChanged(false, null);
                callback.onVoicePermissionNeeded();
                return;
            }
            if (prefs.isVoiceForegroundMode()) {
                resetStateAndDestroy();
                callback.onVoiceRms(0f);
                callback.onVoiceStateChanged(false, null);
                callback.onVoiceNeedForegroundFallback();
                return;
            }

            ladder = VoiceEngines.plan(ctx, prefs.isVoiceOfflineOnly());
            rung = 0;
            handsFreeRunning = false;
            busyRetries = 0;
            beginAttempt(false);
        });
    }

    /** Starts listening on the current rung. {@code resumed} keeps the bar quiet between hands-free phrases. */
    private void beginAttempt(boolean resumed) {
        final int engine = ladder[rung];
        // Tear down any prior session before creating a fresh recognizer
        final int mySession = ++sessionSeq;
        finalizing = false;
        cancelWatchdogs();
        destroyRecognizerOnMain();

        try {
            recognizer = VoiceEngines.create(ctx, engine);
            if (recognizer == null) {
                if (advance()) return;
                listening = false;
                smoothedRms = 0f;
                callback.onVoiceRms(0f);
                callback.onVoiceStateChanged(false, null);
                callback.onVoiceNeedForegroundFallback();
                return;
            }
            recognizer.setRecognitionListener(new ListenerImpl(this, mySession));

            activeAudioFocus = requestDictationAudioFocus(ctx);
            Intent intent = buildRecognizerIntent(ctx, engine != VoiceEngines.ONLINE);
            lastPartial = "";
            readyReceived = false;
            gotAudioOrSpeech = false;
            sustainedRmsFrames = 0;
            smoothedRms = 0f;
            startMs = SystemClock.elapsedRealtime();
            listening = true;

            callback.onVoiceRms(0f);
            callback.onVoiceStateChanged(true, resumed ? "KEEP TALKING" : "OPENING MIC...");
            armStartWatchdog(mySession);
            armMaxSessionWatchdog(mySession);
            recognizer.startListening(intent);
        } catch (Throwable t) {
            sessionSeq++;
            finalizing = false;
            cancelWatchdogs();
            destroyRecognizerOnMain();
            listening = false;
            smoothedRms = 0f;
            lastPartial = "";
            callback.onVoiceRms(0f);
            callback.onVoiceStateChanged(false, null);
            callback.onVoiceNeedForegroundFallback();
        }
    }

    /** Moves to the next engine after one failed to start. False when there is nothing left to try. */
    private boolean advance() {
        VoiceEngines.markBad(ladder[rung]);
        if (rung + 1 >= ladder.length) return false;
        rung++;
        beginAfterSettle(false);
        return true;
    }

    /** Same engine again after a "busy" reply, which only means the last session is still closing. */
    private boolean retryBusy() {
        if (busyRetries >= VoiceEngines.MAX_BUSY_RETRIES) return false;
        busyRetries++;
        beginAfterSettle(handsFreeRunning);
        return true;
    }

    private void beginAfterSettle(boolean resumed) {
        final int mySession = ++sessionSeq;
        cancelWatchdogs();
        destroyRecognizerOnMain();
        listening = true; // STOP must still work during the gap
        mainHandler.postDelayed(() -> {
            if (!released && listening && mySession == sessionSeq) beginAttempt(resumed);
        }, VoiceEngines.SETTLE_MS);
    }

    public void stop(boolean commitPartialIfNeeded) {
        if (released) return;
        runOnMain(() -> {
            if (released || !listening) return;

            // Manual stop with commit: invoke graceful stopListening() + 700ms rescore window
            if (commitPartialIfNeeded && !finalizing && recognizer != null
                    && (readyReceived || gotAudioOrSpeech || !lastPartial.trim().isEmpty())) {
                final int mySession = sessionSeq;
                finalizing = true;
                cancelWatchdogs();
                smoothedRms = 0f;
                callback.onVoiceRms(0f);
                callback.onVoiceStateChanged(true, "FINALIZING...");
                armFinalizeWatchdog(mySession);
                try {
                    recognizer.stopListening();
                    return;
                } catch (Throwable ignored) {
                    // Fall through to immediate commit below
                }
            }

            finishStopImmediateOnMain(commitPartialIfNeeded);
        });
    }

    private void finishStopImmediateOnMain(boolean commitPartialIfNeeded) {
        sessionSeq++;
        listening = false;
        finalizing = false;
        cancelWatchdogs();
        destroyRecognizerOnMain();

        smoothedRms = 0f;
        callback.onVoiceRms(0f);

        String pending = lastPartial;
        lastPartial = "";
        if (commitPartialIfNeeded && !pending.trim().isEmpty()) {
            String out = formatSpokenText(pending, prefs.isVoiceSmartPunct());
            if (!out.isEmpty()) {
                callback.onVoiceFinal(out);
            }
        }
        callback.onVoiceStateChanged(false, null);
    }

    public void cancel() {
        stop(false);
    }

    public void release() {
        released = true;
        mainHandler.removeCallbacksAndMessages(null);
        runOnMain(this::resetStateAndDestroy);
    }

    private void resetStateAndDestroy() {
        sessionSeq++;
        listening = false;
        finalizing = false;
        readyReceived = false;
        gotAudioOrSpeech = false;
        sustainedRmsFrames = 0;
        lastPartial = "";
        smoothedRms = 0f;
        cancelWatchdogs();
        destroyRecognizerOnMain();
    }

    private void runOnMain(Runnable r) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            r.run();
        } else {
            mainHandler.post(r);
        }
    }

    private void destroyRecognizerOnMain() {
        if (recognizer != null) {
            SpeechRecognizer rec = recognizer;
            recognizer = null;
            try {
                rec.cancel();
            } catch (Throwable ignored) {}
            try {
                rec.destroy();
            } catch (Throwable ignored) {}
        }
        if (activeAudioFocus != null) {
            AudioFocusRequest req = activeAudioFocus;
            activeAudioFocus = null;
            abandonDictationAudioFocus(ctx, req);
        }
    }

    private void cancelWatchdogs() {
        if (startWatchdog != null) {
            mainHandler.removeCallbacks(startWatchdog);
            startWatchdog = null;
        }
        if (idleWatchdog != null) {
            mainHandler.removeCallbacks(idleWatchdog);
            idleWatchdog = null;
        }
        if (maxSessionWatchdog != null) {
            mainHandler.removeCallbacks(maxSessionWatchdog);
            maxSessionWatchdog = null;
        }
        if (finalizeWatchdog != null) {
            mainHandler.removeCallbacks(finalizeWatchdog);
            finalizeWatchdog = null;
        }
    }

    private void armStartWatchdog(int mySession) {
        if (startWatchdog != null) {
            mainHandler.removeCallbacks(startWatchdog);
        }
        startWatchdog = () -> {
            if (released || mySession != sessionSeq || !listening || readyReceived || gotAudioOrSpeech) return;
            if (advance()) return;
            // Background IME recognizer hung without ever becoming ready -> foreground fallback
            sessionSeq++;
            listening = false;
            finalizing = false;
            cancelWatchdogs();
            destroyRecognizerOnMain();
            smoothedRms = 0f;
            lastPartial = "";
            callback.onVoiceRms(0f);
            callback.onVoiceStateChanged(false, null);
            callback.onVoiceNeedForegroundFallback();
        };
        mainHandler.postDelayed(startWatchdog, START_READY_TIMEOUT_MS);
    }

    private void armIdleWatchdog(int mySession, long delayMs) {
        if (idleWatchdog != null) {
            mainHandler.removeCallbacks(idleWatchdog);
        }
        idleWatchdog = () -> handleSessionTimeout(mySession);
        mainHandler.postDelayed(idleWatchdog, delayMs);
    }

    private void armMaxSessionWatchdog(int mySession) {
        if (maxSessionWatchdog != null) {
            mainHandler.removeCallbacks(maxSessionWatchdog);
        }
        maxSessionWatchdog = () -> handleSessionTimeout(mySession);
        mainHandler.postDelayed(maxSessionWatchdog, MAX_SESSION_MS);
    }

    private void armFinalizeWatchdog(int mySession) {
        if (finalizeWatchdog != null) {
            mainHandler.removeCallbacks(finalizeWatchdog);
        }
        finalizeWatchdog = () -> {
            if (released || mySession != sessionSeq || !listening) return;
            finishStopImmediateOnMain(true);
        };
        mainHandler.postDelayed(finalizeWatchdog, FINALIZE_TIMEOUT_MS);
    }

    private void handleSessionTimeout(int mySession) {
        if (released || mySession != sessionSeq || !listening) return;
        sessionSeq++;
        listening = false;
        finalizing = false;
        cancelWatchdogs();
        destroyRecognizerOnMain();
        smoothedRms = 0f;
        callback.onVoiceRms(0f);

        String pending = lastPartial;
        lastPartial = "";
        if (!pending.trim().isEmpty()) {
            String out = formatSpokenText(pending, prefs.isVoiceSmartPunct());
            if (!out.isEmpty()) {
                callback.onVoiceFinal(out);
            }
            callback.onVoiceStateChanged(false, null);
        } else {
            callback.onVoiceStateChanged(false, null);
            callback.onVoiceError("VOICE TIMEOUT — TRY AGAIN");
        }
    }

    // ---- AudioFocus helpers (shared with VoiceCaptureActivity) ----

    static AudioFocusRequest requestDictationAudioFocus(Context ctx) {
        if (ctx == null) return null;
        try {
            Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
            AudioManager am = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return null;
            AudioAttributes attrs = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build();
            AudioFocusRequest req = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                    .setAudioAttributes(attrs)
                    .setWillPauseWhenDucked(false)
                    .build();
            am.requestAudioFocus(req);
            return req;
        } catch (Throwable ignored) {
            return null;
        }
    }

    static void abandonDictationAudioFocus(Context ctx, AudioFocusRequest req) {
        if (ctx == null || req == null) return;
        try {
            Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
            AudioManager am = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                am.abandonAudioFocusRequest(req);
            }
        } catch (Throwable ignored) {}
    }

    // ---- Off-UI-thread PackageManager Discovery Cache ----

    static void prewarmServiceDiscoveryAsync(Context ctx) {
        if (ctx == null || prewarmStarted) return;
        final Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        synchronized (SERVICE_CACHE_LOCK) {
            if (prewarmStarted) return;
            prewarmStarted = true;
        }
        Thread t = new Thread(() -> {
            resolveExplicitRecService(app);
            resolveSystemSpeechAvailable(app);
        }, "redline-voice-pm");
        t.setDaemon(true);
        t.start();
    }

    private static ComponentName resolveExplicitRecService(Context ctx) {
        if (recServiceResolved) return cachedRecService;
        synchronized (SERVICE_CACHE_LOCK) {
            if (recServiceResolved) return cachedRecService;
            ComponentName found = null;
            try {
                PackageManager pm = ctx.getPackageManager();
                List<ResolveInfo> services = pm.queryIntentServices(
                        new Intent(RecognitionService.SERVICE_INTERFACE), 0);
                if (services != null && !services.isEmpty()) {
                    ResolveInfo pick = null;
                    for (ResolveInfo ri : services) {
                        if (ri == null || ri.serviceInfo == null || !ri.serviceInfo.enabled) continue;
                        if (pick == null) pick = ri;
                        String pkg = ri.serviceInfo.packageName != null
                                ? ri.serviceInfo.packageName.toLowerCase(Locale.US) : "";
                        if (pkg.contains("google") || pkg.contains("speech")
                                || pkg.contains("futo") || pkg.contains("whisper")) {
                            pick = ri;
                            break;
                        }
                    }
                    if (pick != null && pick.serviceInfo != null) {
                        found = new ComponentName(pick.serviceInfo.packageName, pick.serviceInfo.name);
                    }
                }
            } catch (Throwable ignored) {}
            cachedRecService = found;
            recServiceResolved = true;
            return found;
        }
    }

    private static boolean resolveSystemSpeechAvailable(Context ctx) {
        Boolean cached = cachedSystemSpeechAvailable;
        if (cached != null) return cached;
        boolean avail = false;
        try {
            Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            avail = i.resolveActivity(ctx.getPackageManager()) != null;
        } catch (Throwable ignored) {}
        cachedSystemSpeechAvailable = avail;
        return avail;
    }

    // ---- Safe Parcelable Extraction (shared with VoiceCaptureActivity) ----

    static ArrayList<String> safeGetStringArrayList(Bundle bundle, String key) {
        if (bundle == null || key == null) return null;
        try {
            return bundle.getStringArrayList(key);
        } catch (Throwable ignored) {
            // Guards against OEM BadParcelableException / ClassCastException
            return null;
        }
    }

    static ArrayList<String> safeGetStringArrayListExtra(Intent intent, String key) {
        if (intent == null || key == null) return null;
        try {
            return intent.getStringArrayListExtra(key);
        } catch (Throwable ignored) {
            return null;
        }
    }

    // ---- Public Static Helpers (Locked Contract) ----

    public static SpeechRecognizer createBestRecognizer(Context ctx, boolean preferOffline) {
        if (ctx == null) return null;

        try {
            if (preferOffline && Build.VERSION.SDK_INT >= 31
                    && SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx)) {
                return SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx);
            }
        } catch (Throwable ignored) {}

        try {
            if (SpeechRecognizer.isRecognitionAvailable(ctx)) {
                return SpeechRecognizer.createSpeechRecognizer(ctx);
            }
        } catch (Throwable ignored) {}

        // Explicit RecognitionService discovery fallback (uses off-UI-thread cache when prewarmed)
        try {
            ComponentName cn = resolveExplicitRecService(ctx);
            if (cn != null) {
                return SpeechRecognizer.createSpeechRecognizer(ctx, cn);
            }
        } catch (Throwable ignored) {}

        try {
            if (Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx)) {
                return SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx);
            }
        } catch (Throwable ignored) {}

        return null;
    }

    public static Intent buildRecognizerIntent(Context ctx, boolean preferOffline) {
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.getPackageName());
        intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3);
        String lang = Locale.getDefault().toLanguageTag();
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, lang);
        intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1800);
        intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1500);
        if (preferOffline) {
            intent.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
        }
        return intent;
    }

    public static boolean canLaunchSystemSpeechIntent(Context ctx) {
        if (ctx == null) return false;
        return resolveSystemSpeechAvailable(ctx);
    }

    public static boolean isOfflineLanguageError(int error) {
        return error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED
                || error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE
                || error == SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT
                || error == SpeechRecognizer.ERROR_CANNOT_LISTEN_TO_DOWNLOAD_EVENTS;
    }

    public static boolean isFallbackError(int error) {
        return error == SpeechRecognizer.ERROR_AUDIO
                || error == SpeechRecognizer.ERROR_SERVER
                || error == SpeechRecognizer.ERROR_CLIENT
                || error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY
                || error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS
                || error == SpeechRecognizer.ERROR_TOO_MANY_REQUESTS
                || error == SpeechRecognizer.ERROR_SERVER_DISCONNECTED
                || isOfflineLanguageError(error);
    }

    public static float normalizeRms(float rmsdB) {
        if (Float.isNaN(rmsdB)) return 0f;
        if (Float.isInfinite(rmsdB)) return rmsdB > 0f ? 1f : 0f;
        float norm = (rmsdB + 2f) / 11f;
        if (norm < 0f) return 0f;
        if (norm > 1f) return 1f;
        return norm;
    }

    public static String describeError(int error) {
        switch (error) {
            case SpeechRecognizer.ERROR_NETWORK:
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
                return "VOICE NETWORK ERROR";
            case SpeechRecognizer.ERROR_NO_MATCH:
                return "DIDN'T CATCH THAT — TRY AGAIN";
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                return "NO VOICE HEARD";
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                return "MICROPHONE PERMISSION NEEDED";
            case SpeechRecognizer.ERROR_AUDIO:
                return "MICROPHONE BUSY OR BLOCKED";
            case SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED:
            case SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE:
                return "OFFLINE VOICE PACK UNAVAILABLE";
            case SpeechRecognizer.ERROR_SERVER_DISCONNECTED:
            case SpeechRecognizer.ERROR_SERVER:
                return "VOICE SERVICE DISCONNECTED";
            default:
                return "VOICE ERR " + error;
        }
    }

    // ---- Fast Single-Pass Context-Aware Spoken Punctuation Formatter ----

    private static final int SPACING_WORD = 0;        // space before, space after
    private static final int SPACING_ATTACH_LEFT = 1; // no space before, space after (.,!?;:) closing")
    private static final int SPACING_ATTACH_RIGHT = 2;// space before, no space after (( # opening")
    private static final int SPACING_TIGHT = 3;       // no space before, no space after (/ \ _ - @)
    private static final int SPACING_NEWLINE = 4;     // no space before or after (\n, \n\n)

    /**
     * Single-pass spoken punctuation & capitalization formatter (zero regex passes).
     * Preserves normal English prose ("period of time", "door dash", "slash prices"),
     * cleans spaces around / \ _ - @ ", capitalizes sentence starts, and never falsely
     * capitalizes after ellipsis (...).
     */
    public static String formatSpokenText(String raw, boolean smartPunct) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return "";
        if (!smartPunct) return trimmed;

        // 1. Linear tokenization splitting horizontal whitespace and isolating '\n'
        int len = trimmed.length();
        ArrayList<String> tokens = new ArrayList<>(Math.max(8, len / 4));
        ArrayList<String> lower = new ArrayList<>(Math.max(8, len / 4));
        int pos = 0;
        while (pos < len) {
            char c = trimmed.charAt(pos);
            if (c == '\r') {
                pos++;
                continue;
            }
            if (c == '\n') {
                tokens.add("\n");
                lower.add("\n");
                pos++;
                continue;
            }
            if (c == ' ' || c == '\t') {
                pos++;
                continue;
            }
            int start = pos;
            while (pos < len) {
                char ch = trimmed.charAt(pos);
                if (ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r') break;
                pos++;
            }
            String tok = trimmed.substring(start, pos);
            tokens.add(tok);
            lower.add(tok.toLowerCase(Locale.US));
        }

        int count = tokens.size();
        if (count == 0) return "";

        // 2. Single pass phrase/punctuation resolution + spacing + capitalization
        StringBuilder out = new StringBuilder(len + 8);
        boolean capNext = true;
        boolean suppressNextSpace = true; // start of output needs no leading space
        boolean inQuote = false;
        String prevWordLower = null;

        int i = 0;
        while (i < count) {
            String w0 = lower.get(i);
            String w1 = (i + 1 < count) ? lower.get(i + 1) : null;
            String w2 = (i + 2 < count) ? lower.get(i + 2) : null;

            String emitted = null;
            int spacing = SPACING_WORD;
            int consumed = 1;
            boolean nextCapTrigger = false;
            boolean preservesCapState = false;

            // Existing newline token
            if ("\n".equals(w0)) {
                emitted = "\n";
                spacing = SPACING_NEWLINE;
                nextCapTrigger = true;
            }
            // 3-word commands
            else if ("dot".equals(w0) && "dot".equals(w1) && "dot".equals(w2)) {
                emitted = "...";
                spacing = SPACING_ATTACH_LEFT;
                consumed = 3;
                // Ellipsis MUST NOT falsely capitalize the following word
                nextCapTrigger = false;
            }
            // 2-word unambiguous commands
            else if ("new".equals(w0) && "paragraph".equals(w1)) {
                emitted = "\n\n";
                spacing = SPACING_NEWLINE;
                consumed = 2;
                nextCapTrigger = true;
            } else if ("new".equals(w0) && "line".equals(w1)) {
                emitted = "\n";
                spacing = SPACING_NEWLINE;
                consumed = 2;
                nextCapTrigger = true;
            } else if ("question".equals(w0) && "mark".equals(w1)) {
                emitted = "?";
                spacing = SPACING_ATTACH_LEFT;
                consumed = 2;
                nextCapTrigger = true;
            } else if ("exclamation".equals(w0) && ("mark".equals(w1) || "point".equals(w1))) {
                emitted = "!";
                spacing = SPACING_ATTACH_LEFT;
                consumed = 2;
                nextCapTrigger = true;
            } else if ("semi".equals(w0) && "colon".equals(w1)) {
                emitted = ";";
                spacing = SPACING_ATTACH_LEFT;
                consumed = 2;
            } else if ("full".equals(w0) && "stop".equals(w1)) {
                emitted = ".";
                spacing = SPACING_ATTACH_LEFT;
                consumed = 2;
                nextCapTrigger = true;
            } else if (("open".equals(w0) || "left".equals(w0))
                    && ("parenthesis".equals(w1) || "paren".equals(w1))) {
                emitted = "(";
                spacing = SPACING_ATTACH_RIGHT;
                consumed = 2;
                preservesCapState = true;
            } else if (("close".equals(w0) || "right".equals(w0))
                    && ("parenthesis".equals(w1) || "paren".equals(w1))) {
                emitted = ")";
                spacing = SPACING_ATTACH_LEFT;
                consumed = 2;
            } else if ("open".equals(w0) && "quote".equals(w1)) {
                emitted = "\"";
                spacing = SPACING_ATTACH_RIGHT;
                consumed = 2;
                inQuote = true;
                preservesCapState = true;
            } else if ("close".equals(w0) && "quote".equals(w1)) {
                emitted = "\"";
                spacing = SPACING_ATTACH_LEFT;
                consumed = 2;
                inQuote = false;
            } else if ("quotation".equals(w0) && "mark".equals(w1)) {
                emitted = "\"";
                spacing = inQuote ? SPACING_ATTACH_LEFT : SPACING_ATTACH_RIGHT;
                inQuote = !inQuote;
                consumed = 2;
                preservesCapState = inQuote;
            } else if ("at".equals(w0) && "sign".equals(w1)) {
                emitted = "@";
                spacing = SPACING_TIGHT;
                consumed = 2;
            } else if ("hash".equals(w0) && "tag".equals(w1)) {
                emitted = "#";
                spacing = SPACING_ATTACH_RIGHT;
                consumed = 2;
            } else if ("back".equals(w0) && "slash".equals(w1)) {
                emitted = "\\";
                spacing = SPACING_TIGHT;
                consumed = 2;
            } else if ("forward".equals(w0) && "slash".equals(w1)) {
                emitted = "/";
                spacing = SPACING_TIGHT;
                consumed = 2;
            }
            // 1-word unambiguous commands
            else if ("newline".equals(w0)) {
                emitted = "\n";
                spacing = SPACING_NEWLINE;
                nextCapTrigger = true;
            } else if ("ellipsis".equals(w0)) {
                emitted = "...";
                spacing = SPACING_ATTACH_LEFT;
                nextCapTrigger = false;
            } else if ("semicolon".equals(w0)) {
                emitted = ";";
                spacing = SPACING_ATTACH_LEFT;
            } else if ("comma".equals(w0)) {
                emitted = ",";
                spacing = SPACING_ATTACH_LEFT;
            } else if ("hashtag".equals(w0)) {
                emitted = "#";
                spacing = SPACING_ATTACH_RIGHT;
            } else if ("backslash".equals(w0)) {
                emitted = "\\";
                spacing = SPACING_TIGHT;
            } else if ("underscore".equals(w0)) {
                emitted = "_";
                spacing = SPACING_TIGHT;
            } else if ("hyphen".equals(w0)) {
                emitted = "-";
                spacing = SPACING_TIGHT;
            }
            // Context-sensitive 1-word commands (preserve normal English prose!)
            else if ("period".equals(w0)
                    && !PERIOD_PREV_BLOCK.contains(prevWordLower)
                    && !PERIOD_NEXT_BLOCK.contains(w1)) {
                emitted = ".";
                spacing = SPACING_ATTACH_LEFT;
                nextCapTrigger = true;
            } else if ("colon".equals(w0)
                    && !COLON_PREV_BLOCK.contains(prevWordLower)
                    && !COLON_NEXT_BLOCK.contains(w1)) {
                emitted = ":";
                spacing = SPACING_ATTACH_LEFT;
            } else if ("dash".equals(w0)
                    && !DASH_PREV_BLOCK.contains(prevWordLower)
                    && !DASH_NEXT_BLOCK.contains(w1)) {
                emitted = "-";
                spacing = SPACING_TIGHT;
            } else if ("slash".equals(w0)
                    && !SLASH_PREV_BLOCK.contains(prevWordLower)
                    && !SLASH_NEXT_BLOCK.contains(w1)) {
                emitted = "/";
                spacing = SPACING_TIGHT;
            }

            if (emitted != null) {
                if (spacing == SPACING_ATTACH_LEFT || spacing == SPACING_TIGHT || spacing == SPACING_NEWLINE) {
                    trimTrailingHorizontalSpace(out);
                } else if (!suppressNextSpace && out.length() > 0) {
                    out.append(' ');
                }
                out.append(emitted);
                suppressNextSpace = (spacing == SPACING_ATTACH_RIGHT
                        || spacing == SPACING_TIGHT
                        || spacing == SPACING_NEWLINE);
                if (nextCapTrigger) {
                    capNext = true;
                } else if (!preservesCapState) {
                    capNext = false;
                }
                prevWordLower = null;
                i += consumed;
                continue;
            }

            // Regular spoken word token
            String word = tokens.get(i);
            String formattedWord = formatWordToken(word, w0, capNext);

            // Handle standalone punctuation characters already emitted by Android ASR
            if (formattedWord.length() == 1) {
                char only = formattedWord.charAt(0);
                if (only == '.' || only == ',' || only == '!' || only == '?' || only == ';' || only == ':' || only == ')') {
                    trimTrailingHorizontalSpace(out);
                    out.append(only);
                    suppressNextSpace = false;
                    capNext = (only == '.' || only == '!' || only == '?');
                    prevWordLower = null;
                    i++;
                    continue;
                } else if (only == '/' || only == '\\' || only == '_' || only == '-' || only == '@') {
                    trimTrailingHorizontalSpace(out);
                    out.append(only);
                    suppressNextSpace = true;
                    capNext = false;
                    prevWordLower = null;
                    i++;
                    continue;
                } else if (only == '(') {
                    if (!suppressNextSpace && out.length() > 0) out.append(' ');
                    out.append('(');
                    suppressNextSpace = true;
                    prevWordLower = null;
                    i++;
                    continue;
                }
            }

            if (!suppressNextSpace && out.length() > 0) {
                out.append(' ');
            }
            out.append(formattedWord);
            suppressNextSpace = false;

            // Check if ASR already attached sentence-ending punctuation to this word (ignoring ellipsis "...")
            capNext = endsWithSentenceTerminal(formattedWord);
            prevWordLower = stripTrailingPunct(w0);
            i++;
        }

        return out.toString().trim();
    }

    private static void trimTrailingHorizontalSpace(StringBuilder sb) {
        while (sb.length() > 0) {
            char last = sb.charAt(sb.length() - 1);
            if (last == ' ' || last == '\t') {
                sb.setLength(sb.length() - 1);
            } else {
                break;
            }
        }
    }

    private static String formatWordToken(String orig, String lower, boolean capNext) {
        // Pronoun "i" and contractions "i'm", "i've", "i'll", "i'd"
        if ("i".equals(lower)) {
            return "I";
        }
        if (lower.length() >= 3 && lower.charAt(0) == 'i') {
            char q = lower.charAt(1);
            if (q == '\'' || q == '\u2019') {
                String tail = lower.substring(2);
                if ("m".equals(tail) || "ve".equals(tail) || "ll".equals(tail) || "d".equals(tail)) {
                    return "I" + orig.substring(1);
                }
            }
        }
        if (!capNext || orig.isEmpty()) return orig;
        // Preserve URLs/domains like http://... or www.example.com
        if (lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("www.")) {
            return orig;
        }
        // Capitalize first letter (skipping leading opening quote/paren if attached by ASR)
        int len = orig.length();
        for (int k = 0; k < len; k++) {
            char c = orig.charAt(k);
            if (Character.isLetter(c)) {
                if (Character.isLowerCase(c)) {
                    return orig.substring(0, k) + Character.toUpperCase(c) + orig.substring(k + 1);
                }
                return orig;
            }
            if (c != '(' && c != '"' && c != '\'' && c != '\u201C') {
                return orig;
            }
        }
        return orig;
    }

    private static boolean endsWithSentenceTerminal(String word) {
        int end = word.length() - 1;
        while (end >= 0 && (word.charAt(end) == '"' || word.charAt(end) == ')' || word.charAt(end) == '\u201D')) {
            end--;
        }
        if (end < 0) return false;
        char c = word.charAt(end);
        if (c == '!' || c == '?') return true;
        if (c == '.') {
            // Do NOT capitalize after ellipsis ("..." or "..")
            if (end >= 1 && word.charAt(end - 1) == '.') return false;
            return true;
        }
        return false;
    }

    private static String stripTrailingPunct(String s) {
        int end = s.length();
        while (end > 0) {
            char c = s.charAt(end - 1);
            if (c == '.' || c == ',' || c == '!' || c == '?' || c == ';' || c == ':' || c == '"' || c == ')') {
                end--;
            } else {
                break;
            }
        }
        return end == s.length() ? s : s.substring(0, end);
    }

    // ---- Static Session-Isolated Listener (Zero Service Context Leak) ----

    private static final class ListenerImpl implements RecognitionListener {
        private final WeakReference<VoiceController> ownerRef;
        private final int mySession;

        ListenerImpl(VoiceController owner, int mySession) {
            this.ownerRef = new WeakReference<>(owner);
            this.mySession = mySession;
        }

        private VoiceController activeOwner() {
            VoiceController c = ownerRef.get();
            if (c == null || c.released || mySession != c.sessionSeq || !c.listening) {
                return null;
            }
            return c;
        }

        @Override
        public void onReadyForSpeech(Bundle params) {
            VoiceController c = activeOwner();
            if (c == null || c.finalizing) return;
            c.readyReceived = true;
            if (c.startWatchdog != null) {
                c.mainHandler.removeCallbacks(c.startWatchdog);
                c.startWatchdog = null;
            }
            c.armIdleWatchdog(mySession, IDLE_SILENCE_TIMEOUT_MS);
            c.callback.onVoiceStateChanged(true,
                    VoiceEngines.readyLabel(c.ladder[c.rung], c.prefs.isVoiceOfflineOnly()));
        }

        @Override
        public void onBeginningOfSpeech() {
            VoiceController c = activeOwner();
            if (c == null || c.finalizing) return;
            c.readyReceived = true;
            c.gotAudioOrSpeech = true;
            if (c.startWatchdog != null) {
                c.mainHandler.removeCallbacks(c.startWatchdog);
                c.startWatchdog = null;
            }
            c.armIdleWatchdog(mySession, IDLE_SILENCE_TIMEOUT_MS);
            c.callback.onVoiceStateChanged(true, "PICKING UP...");
        }

        @Override
        public void onRmsChanged(float rmsdB) {
            VoiceController c = activeOwner();
            if (c == null || c.finalizing) return;
            if (!Float.isNaN(rmsdB) && !Float.isInfinite(rmsdB) && rmsdB > RMS_SPEECH_THRESHOLD_DB) {
                c.sustainedRmsFrames++;
                if (c.sustainedRmsFrames >= RMS_SUSTAINED_FRAMES_REQUIRED) {
                    c.gotAudioOrSpeech = true;
                }
            } else {
                c.sustainedRmsFrames = 0;
            }
            float rawNorm = normalizeRms(rmsdB);
            c.smoothedRms += (rawNorm - c.smoothedRms) * 0.45f;
            if (c.smoothedRms < 0f) c.smoothedRms = 0f;
            if (c.smoothedRms > 1f) c.smoothedRms = 1f;
            c.callback.onVoiceRms(c.smoothedRms);
        }

        @Override
        public void onBufferReceived(byte[] buffer) {}

        @Override
        public void onEndOfSpeech() {
            VoiceController c = activeOwner();
            if (c == null) return;
            c.smoothedRms = 0f;
            c.callback.onVoiceRms(0f);
            if (!c.finalizing) {
                c.armIdleWatchdog(mySession, DECODE_TIMEOUT_MS);
                c.callback.onVoiceStateChanged(true, "DECODING...");
            }
        }

        @Override
        public void onError(int error) {
            VoiceController c = activeOwner();
            if (c == null) return;
            boolean wasFinalizing = c.finalizing;
            long elapsed = SystemClock.elapsedRealtime() - c.startMs;
            if (!wasFinalizing && !c.gotAudioOrSpeech && VoiceEngines.isBusy(error) && c.retryBusy()) return;
            if (!wasFinalizing && c.lastPartial.trim().isEmpty()
                    && VoiceEngines.shouldAdvance(error, c.gotAudioOrSpeech, elapsed) && c.advance()) {
                return;
            }
            c.sessionSeq++;
            c.listening = false;
            c.finalizing = false;
            c.cancelWatchdogs();
            c.destroyRecognizerOnMain();

            c.smoothedRms = 0f;
            c.callback.onVoiceRms(0f);

            String pending = c.lastPartial;
            c.lastPartial = "";

            if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                c.callback.onVoiceStateChanged(false, null);
                if (!c.hasMicPermission()) {
                    c.callback.onVoicePermissionNeeded();
                } else {
                    c.callback.onVoiceNeedForegroundFallback();
                }
                return;
            }

            if (!pending.trim().isEmpty()) {
                String out = formatSpokenText(pending, c.prefs.isVoiceSmartPunct());
                if (!out.isEmpty()) {
                    c.callback.onVoiceFinal(out);
                }
                c.callback.onVoiceStateChanged(false, null);
                return;
            }

            if (wasFinalizing) {
                c.callback.onVoiceStateChanged(false, null);
                return;
            }

            if (c.handsFreeRunning && (error == SpeechRecognizer.ERROR_NO_MATCH
                    || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)) {
                // Silence after a phrase simply ends a hands-free run
                c.handsFreeRunning = false;
                c.callback.onVoiceStateChanged(false, null);
                return;
            }

            boolean quickSilentFailure = !c.gotAudioOrSpeech && elapsed < 1200L
                    && error != SpeechRecognizer.ERROR_NETWORK
                    && error != SpeechRecognizer.ERROR_NETWORK_TIMEOUT;
            if (isFallbackError(error) || quickSilentFailure) {
                c.callback.onVoiceStateChanged(false, null);
                c.callback.onVoiceNeedForegroundFallback();
                return;
            }

            c.callback.onVoiceStateChanged(false, null);
            c.callback.onVoiceError(describeError(error));
        }

        @Override
        public void onResults(Bundle results) {
            VoiceController c = activeOwner();
            if (c == null) return;
            final boolean stopRequested = c.finalizing;
            c.sessionSeq++;
            c.listening = false;
            c.finalizing = false;
            c.cancelWatchdogs();
            c.destroyRecognizerOnMain();

            c.smoothedRms = 0f;
            c.callback.onVoiceRms(0f);

            String pending = c.lastPartial;
            c.lastPartial = "";

            String best = null;
            ArrayList<String> matches = safeGetStringArrayList(results, SpeechRecognizer.RESULTS_RECOGNITION);
            if (matches != null) {
                for (String m : matches) {
                    if (m != null && !m.trim().isEmpty()) {
                        best = m;
                        break;
                    }
                }
            }
            if (best == null && !pending.trim().isEmpty()) {
                best = pending;
            }
            if (best != null) {
                String out = formatSpokenText(best, c.prefs.isVoiceSmartPunct());
                if (!out.isEmpty()) {
                    c.callback.onVoiceFinal(out);
                    // onVoiceFinal can hide or release the keyboard, so re-check before reopening the mic
                    if (!stopRequested && !c.released && c.prefs.isVoiceHandsFree() && c.hostReady()) {
                        c.handsFreeRunning = true;
                        c.busyRetries = 0;
                        c.beginAfterSettle(true);
                        return;
                    }
                }
            }
            c.callback.onVoiceStateChanged(false, null);
        }

        @Override
        public void onPartialResults(Bundle partialResults) {
            VoiceController c = activeOwner();
            if (c == null) return;
            ArrayList<String> matches = safeGetStringArrayList(partialResults, SpeechRecognizer.RESULTS_RECOGNITION);
            if (matches != null && !matches.isEmpty()) {
                String p = matches.get(0);
                if (p != null && !p.trim().isEmpty()) {
                    c.readyReceived = true;
                    c.gotAudioOrSpeech = true;
                    if (c.startWatchdog != null) {
                        c.mainHandler.removeCallbacks(c.startWatchdog);
                        c.startWatchdog = null;
                    }
                    if (!c.finalizing) {
                        c.armIdleWatchdog(mySession, IDLE_SILENCE_TIMEOUT_MS);
                    }
                    if (!p.equals(c.lastPartial)) {
                        c.lastPartial = p;
                        c.callback.onVoicePartial(p);
                    }
                }
            }
        }

        @Override
        public void onEvent(int eventType, Bundle params) {}
    }
}
