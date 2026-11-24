package dev.redline.keyboard;

import android.Manifest;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognitionService;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Redline Instant AI Voice Dictation Engine (Android 8 - 15).
 *
 * Handles:
 * 1. Proper Service Context + EXTRA_CALLING_PACKAGE (required by Google/OEM Speech Services)
 * 2. Smart recognizer selection (On-Device API 31+ -> Default -> Explicit RecognitionService ComponentName)
 * 3. Reliable automatic fallback to foreground VoiceCaptureActivity on ALL Android 11-15 IME mic/service errors
 * 4. Session-isolated callbacks, watchdog timeouts (no hung "listening" state), bounded smoothed RMS [0..1]
 * 5. Word-boundary-safe spoken punctuation formatting that preserves domains, filenames, and regular words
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
    private static final long MAX_SESSION_MS = 60000L;

    // Pre-compiled word-boundary spoken punctuation patterns (longest phrases first)
    private static final Pattern P_NEW_PARAGRAPH = Pattern.compile("(?i)\\bnew paragraph\\b");
    private static final Pattern P_NEW_LINE = Pattern.compile("(?i)\\b(?:new line|newline)\\b");
    private static final Pattern P_QUESTION = Pattern.compile("(?i)\\bquestion mark\\b");
    private static final Pattern P_EXCLAMATION = Pattern.compile("(?i)\\b(?:exclamation mark|exclamation point)\\b");
    private static final Pattern P_ELLIPSIS = Pattern.compile("(?i)\\b(?:ellipsis|dot dot dot)\\b");
    private static final Pattern P_SEMICOLON = Pattern.compile("(?i)\\b(?:semicolon|semi colon)\\b");
    private static final Pattern P_COLON = Pattern.compile("(?i)\\bcolon\\b");
    private static final Pattern P_COMMA = Pattern.compile("(?i)\\bcomma\\b");
    private static final Pattern P_PERIOD = Pattern.compile("(?i)\\b(?:period|full stop)\\b");
    private static final Pattern P_OPEN_PAREN = Pattern.compile("(?i)\\b(?:open parenthesis|open paren|left parenthesis|left paren)\\b");
    private static final Pattern P_CLOSE_PAREN = Pattern.compile("(?i)\\b(?:close parenthesis|close paren|right parenthesis|right paren)\\b");
    private static final Pattern P_QUOTE = Pattern.compile("(?i)\\b(?:open quote|close quote|quotation mark)\\b");
    private static final Pattern P_AT_SIGN = Pattern.compile("(?i)\\bat sign\\b");
    private static final Pattern P_HASHTAG = Pattern.compile("(?i)\\b(?:hashtag|hash tag)\\b[ \\t]*");
    private static final Pattern P_BACKSLASH = Pattern.compile("(?i)\\b(?:back slash|backslash)\\b");
    private static final Pattern P_SLASH = Pattern.compile("(?i)\\b(?:forward slash|slash)\\b");
    private static final Pattern P_UNDERSCORE = Pattern.compile("(?i)\\bunderscore\\b");
    private static final Pattern P_DASH = Pattern.compile("(?i)\\b(?:dash|hyphen)\\b");

    private static final Pattern P_SPACE_BEFORE_PUNCT = Pattern.compile("[ \\t]+([.,!?;:)])");
    private static final Pattern P_SPACE_AFTER_OPEN_PAREN = Pattern.compile("\\([ \\t]+");
    private static final Pattern P_SPACE_AROUND_NL = Pattern.compile("[ \\t]*\\n[ \\t]*");
    private static final Pattern P_MULTI_SPACE = Pattern.compile("[ \\t]{2,}");
    private static final Pattern P_PRONOUN_I = Pattern.compile("\\bi\\b");
    private static final Pattern P_PRONOUN_I_CONTRACTION = Pattern.compile("\\bi(['\u2019](?:m|ve|ll|d))\\b");
    private static final String BACKSLASH_REPL = Matcher.quoteReplacement("\\");

    private final Context ctx;
    private final RedlinePrefs prefs;
    private final Callback callback;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private SpeechRecognizer recognizer;
    private volatile boolean listening = false;
    private boolean readyReceived = false;
    private boolean gotAudioOrSpeech = false;
    private String lastPartial = "";
    private long startMs = 0L;
    private int sessionSeq = 0;
    private float smoothedRms = 0f;

    private Runnable startWatchdog;
    private Runnable idleWatchdog;
    private Runnable maxSessionWatchdog;

    public VoiceController(Context serviceCtx, RedlinePrefs prefs, Callback callback) {
        // Keep the actual Service/Activity context (NOT getApplicationContext) so Android 13+ mic attribution works.
        this.ctx = serviceCtx;
        this.prefs = prefs;
        this.callback = callback;
    }

    public boolean isListening() {
        return listening;
    }

    public boolean hasMicPermission() {
        try {
            return ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    public void toggle() {
        runOnMain(() -> {
            if (listening) {
                stop(true);
            } else {
                start();
            }
        });
    }

    public void start() {
        runOnMain(() -> {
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

            // Tear down any prior session before creating a fresh recognizer
            final int mySession = ++sessionSeq;
            cancelWatchdogs();
            destroyRecognizerOnMain();

            try {
                recognizer = createBestRecognizer(ctx, prefs.isVoiceOfflineOnly());
                if (recognizer == null) {
                    listening = false;
                    smoothedRms = 0f;
                    callback.onVoiceRms(0f);
                    callback.onVoiceStateChanged(false, null);
                    callback.onVoiceNeedForegroundFallback();
                    return;
                }
                recognizer.setRecognitionListener(new ListenerImpl(mySession));

                Intent intent = buildRecognizerIntent(ctx, prefs.isVoiceOfflineOnly());
                lastPartial = "";
                readyReceived = false;
                gotAudioOrSpeech = false;
                smoothedRms = 0f;
                startMs = System.currentTimeMillis();
                listening = true;

                callback.onVoiceRms(0f);
                callback.onVoiceStateChanged(true, "MIC LIVE — SPEAK");
                armStartWatchdog(mySession);
                armMaxSessionWatchdog(mySession);
                recognizer.startListening(intent);
            } catch (Throwable t) {
                sessionSeq++;
                cancelWatchdogs();
                destroyRecognizerOnMain();
                listening = false;
                smoothedRms = 0f;
                lastPartial = "";
                callback.onVoiceRms(0f);
                callback.onVoiceStateChanged(false, null);
                callback.onVoiceNeedForegroundFallback();
            }
        });
    }

    public void stop(boolean commitPartialIfNeeded) {
        runOnMain(() -> {
            if (!listening) return;
            sessionSeq++;
            listening = false;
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
        });
    }

    public void cancel() {
        stop(false);
    }

    public void release() {
        runOnMain(this::resetStateAndDestroy);
    }

    private void resetStateAndDestroy() {
        sessionSeq++;
        listening = false;
        readyReceived = false;
        gotAudioOrSpeech = false;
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

    private void destroyRecognizer() {
        runOnMain(this::destroyRecognizerOnMain);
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
    }

    private void armStartWatchdog(int mySession) {
        if (startWatchdog != null) {
            mainHandler.removeCallbacks(startWatchdog);
        }
        startWatchdog = () -> {
            if (mySession != sessionSeq || !listening || readyReceived || gotAudioOrSpeech) return;
            // Background IME recognizer hung without ever becoming ready -> foreground fallback!
            sessionSeq++;
            listening = false;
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

    private void handleSessionTimeout(int mySession) {
        if (mySession != sessionSeq || !listening) return;
        sessionSeq++;
        listening = false;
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

        // Explicit RecognitionService discovery fallback (handles OEMs where default setting is blank)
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
                    ComponentName cn = new ComponentName(pick.serviceInfo.packageName, pick.serviceInfo.name);
                    return SpeechRecognizer.createSpeechRecognizer(ctx, cn);
                }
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
        intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L);
        intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L);
        if (preferOffline) {
            intent.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
        }
        return intent;
    }

    public static boolean canLaunchSystemSpeechIntent(Context ctx) {
        if (ctx == null) return false;
        try {
            Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            return i.resolveActivity(ctx.getPackageManager()) != null;
        } catch (Throwable t) {
            return false;
        }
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

    public static String formatSpokenText(String raw, boolean smartPunct) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.isEmpty()) return "";
        if (!smartPunct) return s;

        s = P_NEW_PARAGRAPH.matcher(s).replaceAll("\n\n");
        s = P_NEW_LINE.matcher(s).replaceAll("\n");
        s = P_QUESTION.matcher(s).replaceAll("?");
        s = P_EXCLAMATION.matcher(s).replaceAll("!");
        s = P_ELLIPSIS.matcher(s).replaceAll("...");
        s = P_SEMICOLON.matcher(s).replaceAll(";");
        s = P_COLON.matcher(s).replaceAll(":");
        s = P_COMMA.matcher(s).replaceAll(",");
        s = P_PERIOD.matcher(s).replaceAll(".");
        s = P_OPEN_PAREN.matcher(s).replaceAll("(");
        s = P_CLOSE_PAREN.matcher(s).replaceAll(")");
        s = P_QUOTE.matcher(s).replaceAll("\"");
        s = P_AT_SIGN.matcher(s).replaceAll("@");
        s = P_HASHTAG.matcher(s).replaceAll("#");
        s = P_BACKSLASH.matcher(s).replaceAll(BACKSLASH_REPL);
        s = P_SLASH.matcher(s).replaceAll("/");
        s = P_UNDERSCORE.matcher(s).replaceAll("_");
        s = P_DASH.matcher(s).replaceAll("-");

        // Clean horizontal spacing without collapsing intentional double newlines or breaking domains like google.com
        s = P_SPACE_BEFORE_PUNCT.matcher(s).replaceAll("$1");
        s = P_SPACE_AFTER_OPEN_PAREN.matcher(s).replaceAll("(");
        s = P_SPACE_AROUND_NL.matcher(s).replaceAll("\n");
        s = P_MULTI_SPACE.matcher(s).replaceAll(" ");

        s = P_PRONOUN_I.matcher(s).replaceAll("I");
        s = P_PRONOUN_I_CONTRACTION.matcher(s).replaceAll("I$1");

        StringBuilder out = new StringBuilder(s.length());
        boolean capNext = false;
        int len = s.length();
        for (int i = 0; i < len; i++) {
            char c = s.charAt(i);
            if (capNext && Character.isLetter(c)) {
                out.append(Character.toUpperCase(c));
                capNext = false;
            } else {
                out.append(c);
                if (c == '\n') {
                    capNext = true;
                } else if (c == '.' || c == '!' || c == '?') {
                    // Only trigger sentence-start capitalization when followed by whitespace (not in google.com / file.txt)
                    if (i + 1 < len && Character.isWhitespace(s.charAt(i + 1))) {
                        capNext = true;
                    }
                } else if (!Character.isWhitespace(c) && c != '(' && c != '"') {
                    capNext = false;
                }
            }
        }
        return out.toString().trim();
    }

    private final class ListenerImpl implements RecognitionListener {
        private final int mySession;

        ListenerImpl(int mySession) {
            this.mySession = mySession;
        }

        private boolean isActive() {
            return mySession == sessionSeq && listening;
        }

        @Override
        public void onReadyForSpeech(Bundle params) {
            if (!isActive()) return;
            readyReceived = true;
            if (startWatchdog != null) {
                mainHandler.removeCallbacks(startWatchdog);
                startWatchdog = null;
            }
            armIdleWatchdog(mySession, IDLE_SILENCE_TIMEOUT_MS);
            callback.onVoiceStateChanged(true, "SPEAK NOW");
        }

        @Override
        public void onBeginningOfSpeech() {
            if (!isActive()) return;
            readyReceived = true;
            gotAudioOrSpeech = true;
            if (startWatchdog != null) {
                mainHandler.removeCallbacks(startWatchdog);
                startWatchdog = null;
            }
            armIdleWatchdog(mySession, IDLE_SILENCE_TIMEOUT_MS);
            callback.onVoiceStateChanged(true, "PICKING UP...");
        }

        @Override
        public void onRmsChanged(float rmsdB) {
            if (!isActive()) return;
            if (!Float.isNaN(rmsdB) && !Float.isInfinite(rmsdB) && rmsdB > 1.5f) {
                gotAudioOrSpeech = true;
            }
            float rawNorm = normalizeRms(rmsdB);
            smoothedRms += (rawNorm - smoothedRms) * 0.45f;
            if (smoothedRms < 0f) smoothedRms = 0f;
            if (smoothedRms > 1f) smoothedRms = 1f;
            callback.onVoiceRms(smoothedRms);
        }

        @Override
        public void onBufferReceived(byte[] buffer) {}

        @Override
        public void onEndOfSpeech() {
            if (!isActive()) return;
            smoothedRms = 0f;
            callback.onVoiceRms(0f);
            armIdleWatchdog(mySession, DECODE_TIMEOUT_MS);
            callback.onVoiceStateChanged(true, "DECODING...");
        }

        @Override
        public void onError(int error) {
            if (!isActive()) return;
            long elapsed = System.currentTimeMillis() - startMs;
            sessionSeq++;
            listening = false;
            cancelWatchdogs();
            destroyRecognizerOnMain();

            smoothedRms = 0f;
            callback.onVoiceRms(0f);

            String pending = lastPartial;
            lastPartial = "";

            if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                callback.onVoiceStateChanged(false, null);
                if (!hasMicPermission()) {
                    callback.onVoicePermissionNeeded();
                } else {
                    // Android 11-15 blocked background IME service mic access -> open foreground capture!
                    callback.onVoiceNeedForegroundFallback();
                }
                return;
            }

            // If we already captured partial speech, commit it cleanly BEFORE ending voice state!
            if (!pending.trim().isEmpty()) {
                String out = formatSpokenText(pending, prefs.isVoiceSmartPunct());
                if (!out.isEmpty()) {
                    callback.onVoiceFinal(out);
                }
                callback.onVoiceStateChanged(false, null);
                return;
            }

            // Auto-fallback to foreground VoiceCaptureActivity on Android 11-15 IME/service/mic errors
            // or immediate silent-mute timeouts (< 1200ms with no audio heard).
            boolean quickSilentFailure = !gotAudioOrSpeech && elapsed < 1200L
                    && error != SpeechRecognizer.ERROR_NETWORK
                    && error != SpeechRecognizer.ERROR_NETWORK_TIMEOUT;
            if (isFallbackError(error) || quickSilentFailure) {
                callback.onVoiceStateChanged(false, null);
                callback.onVoiceNeedForegroundFallback();
                return;
            }

            callback.onVoiceStateChanged(false, null);
            callback.onVoiceError(describeError(error));
        }

        @Override
        public void onResults(Bundle results) {
            if (!isActive()) return;
            sessionSeq++;
            listening = false;
            cancelWatchdogs();
            destroyRecognizerOnMain();

            smoothedRms = 0f;
            callback.onVoiceRms(0f);

            String pending = lastPartial;
            lastPartial = "";

            String best = null;
            ArrayList<String> matches = results != null
                    ? results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) : null;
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
                String out = formatSpokenText(best, prefs.isVoiceSmartPunct());
                if (!out.isEmpty()) {
                    callback.onVoiceFinal(out);
                }
            }
            callback.onVoiceStateChanged(false, null);
        }

        @Override
        public void onPartialResults(Bundle partialResults) {
            if (!isActive()) return;
            ArrayList<String> matches = partialResults != null
                    ? partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) : null;
            if (matches != null && !matches.isEmpty()) {
                String p = matches.get(0);
                if (p != null && !p.trim().isEmpty()) {
                    readyReceived = true;
                    gotAudioOrSpeech = true;
                    if (startWatchdog != null) {
                        mainHandler.removeCallbacks(startWatchdog);
                        startWatchdog = null;
                    }
                    armIdleWatchdog(mySession, IDLE_SILENCE_TIMEOUT_MS);
                    if (!p.equals(lastPartial)) {
                        lastPartial = p;
                        callback.onVoicePartial(p);
                    }
                }
            }
        }

        @Override
        public void onEvent(int eventType, Bundle params) {}
    }
}
