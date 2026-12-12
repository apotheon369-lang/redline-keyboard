package dev.redline.keyboard;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Insets;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioFocusRequest;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import java.lang.ref.WeakReference;
import java.util.ArrayList;

/**
 * Translucent foreground AI Voice Capture overlay (v4.0.0 APEX).
 * Features:
 * - Unrestricted Android 11-15 foreground mic access with AudioFocusRequest
 * - MAX_SESSION_MS watchdog, monotonic SystemClock.elapsedRealtime() timers, sustained RMS gate
 * - Full onSaveInstanceState persistence & static WeakReference RecognitionListener (zero leaks)
 * - Android 14/15 edge-to-edge WindowInsets nav-bar clearance & API 34 transition/back APIs
 * - Live zero-allocation Canvas multi-bar RMS spectrum visualizer & bounded scrollable transcript
 * - Unified RedlineFonts typography, explicit Cancel vs Insert semantics, Retry & Offline chips
 */
public final class VoiceCaptureActivity extends Activity {

    public static final String EXTRA_ORIGIN_PKG = "dev.redline.keyboard.EXTRA_ORIGIN_PKG";
    public static final String EXTRA_ORIGIN_FIELD_ID = "dev.redline.keyboard.EXTRA_ORIGIN_FIELD_ID";

    private static final int REQ_MIC = 801;
    private static final int REQ_SYSTEM_SPEECH = 802;

    private static final String STATE_AWAITING_PERM = "awaiting_perm";
    private static final String STATE_LAUNCHED_FALLBACK = "launched_fallback";
    private static final String STATE_LAST_PARTIAL = "last_partial";
    private static final String STATE_PERM_START_MS = "perm_start_ms";
    private static final String STATE_COMPLETED = "completed";
    private static final String STATE_ORIGIN_PKG = "origin_pkg";
    private static final String STATE_ORIGIN_FIELD_ID = "origin_field_id";

    private static final long START_READY_TIMEOUT_MS = 3500L;
    private static final long IDLE_SILENCE_TIMEOUT_MS = 12000L;
    private static final long DECODE_TIMEOUT_MS = 6000L;
    private static final long FINALIZE_TIMEOUT_MS = 650L;
    private static final long MAX_SESSION_MS = 60000L;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private RedlinePrefs prefs;
    private RedlineTheme activeTheme;
    private SpeechRecognizer recognizer;
    private AudioFocusRequest activeAudioFocus;
    private Object backCallbackToken;

    private LinearLayout cardView;
    private TextView statusTv;
    private TextView modeChip;
    private MaxHeightScrollView liveScroll;
    private TextView liveTextTv;
    private SpectrumView spectrumView;

    private String lastPartial = "";
    private String restoredPrefix = "";
    private final java.util.ArrayDeque<String> bankedPrefixes = new java.util.ArrayDeque<>();
    private String originPkg = null;
    private int originFieldId = 0;
    private boolean launchedSystemFallback = false;
    private boolean awaitingPermission = false;
    private boolean completed = false;
    private boolean finalizing = false;
    private boolean readyReceived = false;
    private boolean gotAudioOrSpeech = false;
    private int sustainedRmsFrames = 0;
    private long startMs = 0L;
    private long permRequestStartMs = 0L;
    private int sessionSeq = 0;
    private int[] ladder = null;
    private int rung = 0;
    private int busyRetries = 0;
    private float smoothedRms = 0f;
    private float dp;

    private Runnable startWatchdog;
    private Runnable idleWatchdog;
    private Runnable maxSessionWatchdog;
    private Runnable finalizeWatchdog;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new RedlinePrefs(this);
        VoiceController.prewarmServiceDiscoveryAsync(this);
        dp = getResources().getDisplayMetrics().density;

        Intent launchIntent = getIntent();
        if (launchIntent != null) {
            String extraPkg = launchIntent.getStringExtra(EXTRA_ORIGIN_PKG);
            if (extraPkg != null && !extraPkg.isEmpty()) {
                originPkg = extraPkg;
                originFieldId = launchIntent.getIntExtra(EXTRA_ORIGIN_FIELD_ID, 0);
            }
        }

        boolean restoredFromState = false;
        if (savedInstanceState != null) {
            restoredFromState = true;
            awaitingPermission = savedInstanceState.getBoolean(STATE_AWAITING_PERM, false);
            launchedSystemFallback = savedInstanceState.getBoolean(STATE_LAUNCHED_FALLBACK, false);
            lastPartial = savedInstanceState.getString(STATE_LAST_PARTIAL, "");
            if (lastPartial == null) lastPartial = "";
            restoredPrefix = lastPartial.trim();
            permRequestStartMs = savedInstanceState.getLong(STATE_PERM_START_MS, 0L);
            completed = savedInstanceState.getBoolean(STATE_COMPLETED, false);
            String savedOriginPkg = savedInstanceState.getString(STATE_ORIGIN_PKG, null);
            if (savedOriginPkg != null && !savedOriginPkg.isEmpty()) {
                originPkg = savedOriginPkg;
                originFieldId = savedInstanceState.getInt(STATE_ORIGIN_FIELD_ID, originFieldId);
            }
        }

        if (completed) {
            finishQuietly();
            return;
        }

        if (Build.VERSION.SDK_INT >= 33) {
            backCallbackToken = Api33Back.register(this, this::cancelAndFinish);
        }

        buildOverlay();

        if (!lastPartial.isEmpty() && liveTextTv != null) {
            liveTextTv.setText(lastPartial);
        }

        if (awaitingPermission || launchedSystemFallback) {
            return;
        }

        startFlow(restoredFromState && !lastPartial.trim().isEmpty());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null) {
            String extraPkg = intent.getStringExtra(EXTRA_ORIGIN_PKG);
            if (extraPkg != null && !extraPkg.isEmpty()) {
                originPkg = extraPkg;
                originFieldId = intent.getIntExtra(EXTRA_ORIGIN_FIELD_ID, 0);
            }
        }
        if (!awaitingPermission && !launchedSystemFallback && !completed && recognizer == null) {
            startFlow(false);
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(STATE_AWAITING_PERM, awaitingPermission);
        outState.putBoolean(STATE_LAUNCHED_FALLBACK, launchedSystemFallback);
        outState.putString(STATE_LAST_PARTIAL, lastPartial);
        outState.putLong(STATE_PERM_START_MS, permRequestStartMs);
        outState.putBoolean(STATE_COMPLETED, completed);
        if (originPkg != null && !originPkg.isEmpty()) {
            outState.putString(STATE_ORIGIN_PKG, originPkg);
            outState.putInt(STATE_ORIGIN_FIELD_ID, originFieldId);
        }
    }

    private void startFlow(boolean preserveTranscript) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            awaitingPermission = true;
            permRequestStartMs = SystemClock.elapsedRealtime();
            if (statusTv != null) statusTv.setText("REQUESTING MIC ACCESS...");
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
        } else {
            beginListening(preserveTranscript);
        }
    }

    private void buildOverlay() {
        RedlineTheme t = prefs.getResolvedTheme(this); // A1: unified theme
        activeTheme = t;
        Typeface tf = RedlineFonts.load(this, prefs.getFontId(), true);

        if (Build.VERSION.SDK_INT >= 30) {
            Api30Insets.enableEdgeToEdge(getWindow());
        }

        final FrameLayout backdrop = new FrameLayout(this);
        backdrop.setBackgroundColor(0xB8000000);
        // Explicit Cancel semantics: tapping outside the voice card cancels rather than silently inserting
        backdrop.setOnClickListener(v -> cancelAndFinish());

        backdrop.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                return Api30Insets.applyPadding(v, insets);
            }
            return applyLegacyInsets(v, insets);
        });

        cardView = new LinearLayout(this);
        cardView.setOrientation(LinearLayout.VERTICAL);
        cardView.setGravity(Gravity.CENTER_HORIZONTAL);
        cardView.setPadding(px(20), px(18), px(20), px(18));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(t.keyBg);
        bg.setStroke(px(2), t.accentPrimary);
        bg.setCornerRadius(px(16));
        cardView.setBackground(bg);
        cardView.setOnClickListener(v -> {}); // consume taps inside card

        // Header row: status label + offline/auto toggle chip
        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        statusTv = new TextView(this);
        statusTv.setText("REDLINE AI VOICE // CONNECTING...");
        statusTv.setTextColor(t.accentSecondary);
        statusTv.setTextSize(12.5f);
        statusTv.setTypeface(tf);
        statusTv.setSingleLine(true);
        topRow.addView(statusTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        modeChip = new TextView(this);
        modeChip.setTextSize(10.5f);
        modeChip.setTypeface(tf);
        modeChip.setPadding(px(9), px(4), px(9), px(4));
        updateModeChipAppearance();
        modeChip.setOnClickListener(v -> toggleOfflineModeAndRestart());
        LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chipLp.leftMargin = px(8);
        topRow.addView(modeChip, chipLp);

        cardView.addView(topRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Live zero-alloc Canvas multi-bar RMS spectrum visualizer
        spectrumView = new SpectrumView(this, t.accentPrimary, t.accentSecondary, t.neonCore, t.dividerColor);
        LinearLayout.LayoutParams specLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, px(44));
        specLp.topMargin = px(12);
        specLp.bottomMargin = px(8);
        cardView.addView(spectrumView, specLp);

        // Bounded scrollable live transcript view (never pushes controls offscreen)
        liveScroll = new MaxHeightScrollView(this, px(148));
        liveScroll.setFillViewport(false);
        liveScroll.setVerticalScrollBarEnabled(true);
        liveScroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);

        liveTextTv = new TextView(this);
        liveTextTv.setText("Listening...");
        liveTextTv.setTextColor(t.primaryText);
        liveTextTv.setTextSize(17.5f);
        liveTextTv.setTypeface(tf);
        liveTextTv.setGravity(Gravity.CENTER_HORIZONTAL);
        liveTextTv.setMinLines(2);
        liveTextTv.setPadding(px(4), px(6), px(4), px(10));
        liveScroll.addView(liveTextTv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        scrollLp.bottomMargin = px(12);
        cardView.addView(liveScroll, scrollLp);

        // Action buttons: explicit CANCEL | RETRY | INSERT
        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);

        Button cancelBtn = makeBtn("CANCEL", t.specialKeyBg, t.hintText, t.keyBorder, tf);
        cancelBtn.setOnClickListener(v -> cancelAndFinish());
        LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(0, px(44), 1f);
        b1.rightMargin = px(8);
        btnRow.addView(cancelBtn, b1);

        Button retryBtn = makeBtn("RETRY", t.specialKeyBg, t.accentSecondary, t.accentSecondary, tf);
        retryBtn.setOnClickListener(v -> restartListening());
        LinearLayout.LayoutParams b2 = new LinearLayout.LayoutParams(0, px(44), 1f);
        b2.rightMargin = px(8);
        btnRow.addView(retryBtn, b2);

        Button doneBtn = makeBtn("INSERT", t.actionKeyBg, t.actionKeyText, t.accentPrimary, tf);
        doneBtn.setOnClickListener(v -> finishWithCurrent());
        btnRow.addView(doneBtn, new LinearLayout.LayoutParams(0, px(44), 1.25f));

        cardView.addView(btnRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        clp.setMargins(px(16), px(16), px(16), px(20));
        backdrop.addView(cardView, clp);

        setContentView(backdrop);
        backdrop.requestApplyInsets();
    }

    private void updateModeChipAppearance() {
        if (modeChip == null || activeTheme == null) return;
        boolean offline = prefs.isVoiceOfflineOnly();
        // Show where the audio really goes, not just what was asked for
        boolean wentOnline = offline && ladder != null && ladder[rung] == VoiceEngines.ONLINE;
        if (wentOnline) offline = false;
        modeChip.setText(wentOnline ? "ONLINE" : offline ? "OFFLINE" : "AUTO");
        modeChip.setTextColor(offline ? activeTheme.accentPrimary : activeTheme.hintText);
        GradientDrawable d = new GradientDrawable();
        d.setColor(activeTheme.specialKeyBg);
        d.setStroke(px(1), offline ? activeTheme.accentPrimary : activeTheme.keyBorder);
        d.setCornerRadius(px(6));
        modeChip.setBackground(d);
    }

    private void toggleOfflineModeAndRestart() {
        if (completed) return;
        boolean next = !prefs.isVoiceOfflineOnly();
        prefs.setVoiceOfflineOnly(next);
        updateModeChipAppearance();
        restartListening();
    }

    private void restartListening() {
        if (completed || isFinishing() || isDestroyed()) return;
        launchedSystemFallback = false;
        finalizing = false;
        restoredPrefix = "";
        bankedPrefixes.clear();
        lastPartial = "";
        ladder = null;
        if (liveTextTv != null) liveTextTv.setText("Listening...");
        if (statusTv != null) statusTv.setText("RESTARTING MIC...");
        startFlow(false);
    }

    private void beginListening(boolean preserveTranscript) {
        if (completed || isFinishing() || isDestroyed()) return;
        final int mySession = ++sessionSeq;
        finalizing = false;
        cancelWatchdogs();
        destroyRecOnMain();

        if (!preserveTranscript) {
            restoredPrefix = "";
            bankedPrefixes.clear();
            lastPartial = "";
        }
        readyReceived = false;
        gotAudioOrSpeech = false;
        sustainedRmsFrames = 0;
        smoothedRms = 0f;
        if (liveTextTv != null) {
            liveTextTv.setText(lastPartial.trim().isEmpty() ? "Listening..." : lastPartial);
        }
        if (spectrumView != null) {
            spectrumView.setLevel(0f);
            spectrumView.setActive(true);
        }
        startMs = SystemClock.elapsedRealtime();

        if (ladder == null) {
            ladder = VoiceEngines.plan(this, prefs.isVoiceOfflineOnly());
            rung = 0;
            busyRetries = 0;
        }
        final int engine = ladder[rung];
        updateModeChipAppearance();
        final boolean preferOffline = engine != VoiceEngines.ONLINE;
        recognizer = VoiceEngines.create(this, engine);
        if (recognizer == null) {
            if (advance(preserveTranscript)) return;
            launchSystemIntentFallback(preferOffline);
            return;
        }

        recognizer.setRecognitionListener(new CaptureListener(this, mySession, preferOffline));
        activeAudioFocus = VoiceController.requestDictationAudioFocus(this);

        try {
            armStartWatchdog(mySession, preferOffline);
            armMaxSessionWatchdog(mySession);
            recognizer.startListening(VoiceController.buildRecognizerIntent(this, preferOffline));
        } catch (Throwable t) {
            sessionSeq++;
            cancelWatchdogs();
            destroyRecOnMain();
            launchSystemIntentFallback(preferOffline);
        }
    }

    /** Moves to the next engine after one failed to start. False when there is nothing left to try. */
    private boolean advance(boolean preserveTranscript) {
        if (ladder == null) return false;
        VoiceEngines.markBad(ladder[rung]);
        if (rung + 1 >= ladder.length) return false;
        rung++;
        beginAfterSettle(preserveTranscript);
        return true;
    }

    /** Same engine again after a "busy" reply, which only means the last session is still closing. */
    private boolean retryBusy() {
        if (busyRetries >= VoiceEngines.MAX_BUSY_RETRIES) return false;
        busyRetries++;
        beginAfterSettle(!lastPartial.trim().isEmpty());
        return true;
    }

    private void beginAfterSettle(boolean preserveTranscript) {
        final int mySession = ++sessionSeq;
        cancelWatchdogs();
        destroyRecOnMain();
        mainHandler.postDelayed(() -> {
            if (!completed && mySession == sessionSeq) beginListening(preserveTranscript);
        }, VoiceEngines.SETTLE_MS);
    }

    private void launchSystemIntentFallback(boolean preferOffline) {
        if (completed || launchedSystemFallback || isFinishing() || isDestroyed()) {
            cancelAndFinish();
            return;
        }
        launchedSystemFallback = true;
        sessionSeq++;
        finalizing = false;
        cancelWatchdogs();
        destroyRecOnMain();
        resetSpectrum();

        if (!VoiceController.canLaunchSystemSpeechIntent(this)) {
            showToastAndFinish("No speech recognition service installed on this device.");
            return;
        }

        if (cardView != null) {
            cardView.setVisibility(View.INVISIBLE);
        }

        try {
            Intent i = VoiceController.buildRecognizerIntent(this, preferOffline);
            i.putExtra(RecognizerIntent.EXTRA_PROMPT, "Redline AI Voice — Speak now");
            launchForResultLegacy(i, REQ_SYSTEM_SPEECH);
        } catch (ActivityNotFoundException e) {
            showToastAndFinish("No speech recognition app available.");
        } catch (Throwable t) {
            showToastAndFinish("Unable to start system voice recognition.");
        }
    }

    @SuppressWarnings("deprecation")
    private void launchForResultLegacy(Intent intent, int requestCode) {
        startActivityForResult(intent, requestCode);
    }

    @SuppressWarnings("deprecation")
    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_SYSTEM_SPEECH) {
            if (resultCode == RESULT_OK && data != null) {
                ArrayList<String> list = VoiceController.safeGetStringArrayListExtra(
                        data, RecognizerIntent.EXTRA_RESULTS);
                if (list != null) {
                    for (String s : list) {
                        if (s != null && !s.trim().isEmpty()) {
                            deliverAndClose(combineWithPrefix(s));
                            return;
                        }
                    }
                }
            }
            cancelAndFinish();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_MIC) return;
        awaitingPermission = false;

        if (grantResults != null && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            beginListening(!lastPartial.trim().isEmpty());
            return;
        }

        long elapsed = SystemClock.elapsedRealtime() - permRequestStartMs;
        boolean permanentlyDenied = !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
                && elapsed < 400L;
        if (permanentlyDenied && VoiceController.canLaunchSystemSpeechIntent(this)) {
            launchSystemIntentFallback(prefs.isVoiceOfflineOnly());
            return;
        }

        if (permanentlyDenied) {
            showToastAndFinish("Microphone permission denied — enable it in Android App Info.");
        } else {
            showToastAndFinish("Microphone permission required for voice dictation.");
        }
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        cancelAndFinish();
    }

    private void finishWithCurrent() {
        if (completed) return;
        // If actively listening, give ASR a brief 650ms stopListening() rescore window before falling back to partial
        if (!finalizing && recognizer != null
                && (readyReceived || gotAudioOrSpeech || !lastPartial.trim().isEmpty())) {
            final int mySession = sessionSeq;
            finalizing = true;
            cancelWatchdogs();
            resetSpectrum();
            if (statusTv != null) statusTv.setText("FINALIZING...");
            armFinalizeWatchdog(mySession);
            try {
                recognizer.stopListening();
                return;
            } catch (Throwable ignored) {
                // Fall through to immediate commit below
            }
        }
        commitCurrentOrCancel();
    }

    private void commitCurrentOrCancel() {
        if (completed) return;
        sessionSeq++;
        finalizing = false;
        cancelWatchdogs();
        destroyRecOnMain();
        resetSpectrum();
        if (!lastPartial.trim().isEmpty()) {
            deliverAndClose(lastPartial);
        } else {
            cancelAndFinish();
        }
    }

    private void cancelAndFinish() {
        if (completed) return;
        completed = true;
        sessionSeq++;
        finalizing = false;
        lastPartial = "";
        cancelWatchdogs();
        destroyRecOnMain();
        resetSpectrum();
        finishQuietly();
    }

    private void showToastAndFinish(String msg) {
        if (completed) return;
        if (msg != null && !msg.isEmpty()) {
            try {
                Toast.makeText(getApplicationContext(), msg, Toast.LENGTH_SHORT).show();
            } catch (Throwable ignored) {}
        }
        cancelAndFinish();
    }

    private String combineWithPrefix(String piece) {
        String p = piece != null ? piece.trim() : "";
        if (restoredPrefix == null || restoredPrefix.isEmpty()) return p;
        if (p.isEmpty()) return restoredPrefix;
        if (VoiceEngines.endsWithScratch(p)) return restoredPrefix;
        if (VoiceEngines.isScratch(p)) return bankedPrefixes.isEmpty() ? "" : bankedPrefixes.peekLast();
        return restoredPrefix + " " + p;
    }

    private void deliverAndClose(String rawText) {
        if (completed) return;
        completed = true;
        sessionSeq++;
        finalizing = false;
        restoredPrefix = "";
        bankedPrefixes.clear();
        lastPartial = "";
        cancelWatchdogs();
        destroyRecOnMain();
        resetSpectrum();
        String formatted = VoiceController.formatSpokenText(rawText, prefs.isVoiceSmartPunct());
        if (!formatted.isEmpty()) {
            RedlineImeService.deliverExternalVoiceText(formatted, originPkg, originFieldId);
        }
        finishQuietly();
    }

    private void finishQuietly() {
        finish();
        if (Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0);
        } else {
            suppressExitTransitionLegacy();
        }
    }

    @SuppressWarnings("deprecation")
    private void suppressExitTransitionLegacy() {
        overridePendingTransition(0, 0);
    }

    @SuppressWarnings("deprecation")
    private static WindowInsets applyLegacyInsets(View v, WindowInsets insets) {
        v.setPadding(
                insets.getSystemWindowInsetLeft(),
                insets.getSystemWindowInsetTop(),
                insets.getSystemWindowInsetRight(),
                insets.getSystemWindowInsetBottom());
        return insets.consumeSystemWindowInsets();
    }

    private void armStartWatchdog(int mySession, boolean preferOffline) {
        cancelStartWatchdog();
        startWatchdog = () -> {
            if (mySession != sessionSeq || completed || readyReceived || gotAudioOrSpeech) return;
            if (advance(!lastPartial.trim().isEmpty())) return;
            launchSystemIntentFallback(preferOffline);
        };
        mainHandler.postDelayed(startWatchdog, START_READY_TIMEOUT_MS);
    }

    private void cancelStartWatchdog() {
        if (startWatchdog != null) {
            mainHandler.removeCallbacks(startWatchdog);
            startWatchdog = null;
        }
    }

    private void armIdleWatchdog(int mySession, long delayMs) {
        if (idleWatchdog != null) {
            mainHandler.removeCallbacks(idleWatchdog);
        }
        idleWatchdog = () -> handleTimeout(mySession, "NO VOICE HEARD");
        mainHandler.postDelayed(idleWatchdog, delayMs);
    }

    private void armMaxSessionWatchdog(int mySession) {
        if (maxSessionWatchdog != null) {
            mainHandler.removeCallbacks(maxSessionWatchdog);
        }
        maxSessionWatchdog = () -> handleTimeout(mySession, "VOICE TIMEOUT — TRY AGAIN");
        mainHandler.postDelayed(maxSessionWatchdog, MAX_SESSION_MS);
    }

    private void armFinalizeWatchdog(int mySession) {
        if (finalizeWatchdog != null) {
            mainHandler.removeCallbacks(finalizeWatchdog);
        }
        finalizeWatchdog = () -> {
            if (mySession != sessionSeq || completed) return;
            commitCurrentOrCancel();
        };
        mainHandler.postDelayed(finalizeWatchdog, FINALIZE_TIMEOUT_MS);
    }

    private void handleTimeout(int mySession, String emptyMsg) {
        if (mySession != sessionSeq || completed) return;
        if (!lastPartial.trim().isEmpty()) {
            deliverAndClose(lastPartial);
        } else {
            showToastAndFinish(emptyMsg);
        }
    }

    private void cancelWatchdogs() {
        cancelStartWatchdog();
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

    private void resetSpectrum() {
        smoothedRms = 0f;
        if (spectrumView != null) {
            spectrumView.setLevel(0f);
            spectrumView.setActive(false);
        }
    }

    private void destroyRecOnMain() {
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
            VoiceController.abandonDictationAudioFocus(this, req);
        }
    }

    @Override
    protected void onDestroy() {
        sessionSeq++;
        finalizing = false;
        mainHandler.removeCallbacksAndMessages(null);
        if (Build.VERSION.SDK_INT >= 33 && backCallbackToken != null) {
            Api33Back.unregister(this, backCallbackToken);
            backCallbackToken = null;
        }
        resetSpectrum();
        destroyRecOnMain();
        super.onDestroy();
    }

    private Button makeBtn(String label, int fill, int text, int stroke, Typeface tf) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextColor(text);
        b.setTextSize(12.5f);
        b.setTypeface(tf);
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setStroke(px(1), stroke);
        d.setCornerRadius(px(8));
        b.setBackground(d);
        b.setAllCaps(false);
        return b;
    }

    private int px(int v) {
        return Math.round(v * dp);
    }

    // ---- Static WeakReference RecognitionListener (Zero Activity/View Leak) ----

    private static final class CaptureListener implements RecognitionListener {
        private final WeakReference<VoiceCaptureActivity> ref;
        private final int mySession;
        private final boolean preferOffline;

        CaptureListener(VoiceCaptureActivity act, int mySession, boolean preferOffline) {
            this.ref = new WeakReference<>(act);
            this.mySession = mySession;
            this.preferOffline = preferOffline;
        }

        private VoiceCaptureActivity active() {
            VoiceCaptureActivity a = ref.get();
            if (a == null || a.completed || mySession != a.sessionSeq || a.isFinishing() || a.isDestroyed()) {
                return null;
            }
            return a;
        }

        @Override
        public void onReadyForSpeech(Bundle params) {
            VoiceCaptureActivity a = active();
            if (a == null || a.finalizing) return;
            a.readyReceived = true;
            a.cancelStartWatchdog();
            a.armIdleWatchdog(mySession, IDLE_SILENCE_TIMEOUT_MS);
            if (a.statusTv != null) a.statusTv.setText(
                    VoiceEngines.readyLabel(a.ladder[a.rung], a.prefs.isVoiceOfflineOnly()));
        }

        @Override
        public void onBeginningOfSpeech() {
            VoiceCaptureActivity a = active();
            if (a == null || a.finalizing) return;
            a.readyReceived = true;
            a.gotAudioOrSpeech = true;
            a.cancelStartWatchdog();
            a.armIdleWatchdog(mySession, IDLE_SILENCE_TIMEOUT_MS);
            if (a.statusTv != null) a.statusTv.setText("PICKING UP VOICE...");
        }

        @Override
        public void onRmsChanged(float rmsdB) {
            VoiceCaptureActivity a = active();
            if (a == null || a.finalizing) return;
            if (!Float.isNaN(rmsdB) && !Float.isInfinite(rmsdB)
                    && rmsdB > VoiceController.RMS_SPEECH_THRESHOLD_DB) {
                a.sustainedRmsFrames++;
                if (a.sustainedRmsFrames >= VoiceController.RMS_SUSTAINED_FRAMES_REQUIRED) {
                    a.gotAudioOrSpeech = true;
                }
            } else {
                a.sustainedRmsFrames = 0;
            }
            float rawNorm = VoiceController.normalizeRms(rmsdB);
            a.smoothedRms += (rawNorm - a.smoothedRms) * 0.45f;
            if (a.smoothedRms < 0f) a.smoothedRms = 0f;
            if (a.smoothedRms > 1f) a.smoothedRms = 1f;
            if (a.spectrumView != null) {
                a.spectrumView.setLevel(a.smoothedRms);
            }
        }

        @Override
        public void onBufferReceived(byte[] buffer) {}

        @Override
        public void onEndOfSpeech() {
            VoiceCaptureActivity a = active();
            if (a == null) return;
            a.resetSpectrum();
            if (!a.finalizing) {
                a.armIdleWatchdog(mySession, DECODE_TIMEOUT_MS);
                if (a.statusTv != null) a.statusTv.setText("DECODING...");
            }
        }

        @Override
        public void onError(int error) {
            VoiceCaptureActivity a = active();
            if (a == null) return;
            boolean wasFinalizing = a.finalizing;
            long elapsed = SystemClock.elapsedRealtime() - a.startMs;
            if (!wasFinalizing && !a.gotAudioOrSpeech && VoiceEngines.isBusy(error) && a.retryBusy()) return;
            if (!wasFinalizing && a.lastPartial.trim().isEmpty()
                    && VoiceEngines.shouldAdvance(error, a.gotAudioOrSpeech, elapsed) && a.advance(false)) {
                return;
            }
            a.sessionSeq++;
            a.finalizing = false;
            a.cancelWatchdogs();
            a.destroyRecOnMain();
            a.resetSpectrum();

            if (!a.lastPartial.trim().isEmpty()) {
                a.deliverAndClose(a.lastPartial);
                return;
            }
            if (wasFinalizing) {
                a.cancelAndFinish();
                return;
            }

            boolean quickSilentFailure = !a.gotAudioOrSpeech && elapsed < 1200L
                    && error != SpeechRecognizer.ERROR_NETWORK
                    && error != SpeechRecognizer.ERROR_NETWORK_TIMEOUT;
            if (!a.launchedSystemFallback && (VoiceController.isFallbackError(error) || quickSilentFailure)) {
                boolean fallbackOffline = preferOffline && !VoiceController.isOfflineLanguageError(error);
                a.launchSystemIntentFallback(fallbackOffline);
                return;
            }

            a.showToastAndFinish(VoiceController.describeError(error));
        }

        @Override
        public void onResults(Bundle results) {
            VoiceCaptureActivity a = active();
            if (a == null) return;
            boolean stopRequested = a.finalizing;
            a.sessionSeq++;
            a.finalizing = false;
            a.cancelWatchdogs();
            a.destroyRecOnMain();
            a.resetSpectrum();

            String best = null;
            ArrayList<String> list = VoiceController.safeGetStringArrayList(
                    results, SpeechRecognizer.RESULTS_RECOGNITION);
            if (list != null) {
                for (String s : list) {
                    if (s != null && !s.trim().isEmpty()) {
                        best = s;
                        break;
                    }
                }
            }
            boolean scratchInField = VoiceEngines.isScratch(best) && a.restoredPrefix.isEmpty();
            if (best != null && !stopRequested && !scratchInField && a.prefs.isVoiceHandsFree()) {
                // Hands-free: bank this phrase and keep listening until silence or INSERT
                String before = a.restoredPrefix;
                a.lastPartial = VoiceEngines.endsWithScratch(best) ? before : a.combineWithPrefix(best);
                if (VoiceEngines.isScratch(best)) a.bankedPrefixes.pollLast();
                else if (!a.lastPartial.equals(before)) a.bankedPrefixes.addLast(before);
                a.restoredPrefix = a.lastPartial;
                if (a.liveTextTv != null) a.liveTextTv.setText(a.lastPartial);
                a.busyRetries = 0;
                a.beginAfterSettle(true);
            } else if (best != null) {
                a.deliverAndClose(a.combineWithPrefix(best));
            } else if (!a.lastPartial.trim().isEmpty()) {
                a.deliverAndClose(a.lastPartial);
            } else {
                a.cancelAndFinish();
            }
        }

        @Override
        public void onPartialResults(Bundle partialResults) {
            VoiceCaptureActivity a = active();
            if (a == null) return;
            ArrayList<String> list = VoiceController.safeGetStringArrayList(
                    partialResults, SpeechRecognizer.RESULTS_RECOGNITION);
            if (list != null && !list.isEmpty()) {
                String p = list.get(0);
                if (p != null && !p.trim().isEmpty()) {
                    a.readyReceived = true;
                    a.gotAudioOrSpeech = true;
                    a.cancelStartWatchdog();
                    if (!a.finalizing) {
                        a.armIdleWatchdog(mySession, IDLE_SILENCE_TIMEOUT_MS);
                    }
                    String combined = a.combineWithPrefix(p);
                    a.lastPartial = combined;
                    if (a.liveTextTv != null) {
                        a.liveTextTv.setText(combined);
                    }
                    if (a.liveScroll != null) {
                        final MaxHeightScrollView scroller = a.liveScroll;
                        scroller.post(() -> scroller.fullScroll(View.FOCUS_DOWN));
                    }
                }
            }
        }

        @Override
        public void onEvent(int eventType, Bundle params) {}
    }

    // ---- Bounded ScrollView keeping long transcripts from pushing buttons offscreen ----

    private static final class MaxHeightScrollView extends ScrollView {
        private final int maxHeightPx;

        MaxHeightScrollView(Context ctx, int maxHeightPx) {
            super(ctx);
            this.maxHeightPx = maxHeightPx;
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int capped = MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST);
            super.onMeasure(widthMeasureSpec, capped);
        }
    }

    // ---- Zero-Allocation 60fps Canvas Multi-Bar RMS Equalizer Visualizer ----

    private static final class SpectrumView extends View {
        private static final int NUM_BARS = 15;

        private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint peakPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint railPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF barRect = new RectF();

        private final float[] barLevels = new float[NUM_BARS];
        private final float[] peakLevels = new float[NUM_BARS];
        private final float[] centerWeights = new float[NUM_BARS];
        private final float[] phaseOffsets = new float[NUM_BARS];

        private final int colorPrimary;
        private final int colorSecondary;
        private final float density;

        private float inputLevel = 0f;
        private boolean active = false;
        private long lastFrameMs = 0L;

        SpectrumView(Context ctx, int primary, int secondary, int core, int rail) {
            super(ctx);
            this.colorPrimary = primary;
            this.colorSecondary = secondary;
            this.density = ctx.getResources().getDisplayMetrics().density;

            barPaint.setStyle(Paint.Style.FILL);
            glowPaint.setStyle(Paint.Style.FILL);
            glowPaint.setColor((primary & 0x00FFFFFF) | 0x38000000);
            peakPaint.setStyle(Paint.Style.FILL);
            peakPaint.setColor(core);
            railPaint.setStyle(Paint.Style.FILL);
            railPaint.setColor((rail & 0x00FFFFFF) | 0x66000000);

            float mid = (NUM_BARS - 1) * 0.5f;
            for (int i = 0; i < NUM_BARS; i++) {
                float dist = Math.abs(i - mid) / mid; // 0 at center, 1 at edges
                centerWeights[i] = 1.0f - 0.58f * dist * dist;
                phaseOffsets[i] = i * 0.62f;
                barLevels[i] = 0.08f;
                peakLevels[i] = 0.08f;
            }
        }

        void setLevel(float norm) {
            if (norm < 0f) norm = 0f;
            if (norm > 1f) norm = 1f;
            this.inputLevel = norm;
            if (active) {
                postInvalidateOnAnimation();
            }
        }

        void setActive(boolean active) {
            this.active = active;
            if (active) {
                lastFrameMs = SystemClock.elapsedRealtime();
                postInvalidateOnAnimation();
            } else {
                inputLevel = 0f;
                for (int i = 0; i < NUM_BARS; i++) {
                    barLevels[i] = 0.06f;
                    peakLevels[i] = 0.06f;
                }
                invalidate();
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            active = false;
            super.onDetachedFromWindow();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            long now = SystemClock.elapsedRealtime();
            float dt = (lastFrameMs > 0L) ? Math.min(0.05f, Math.max(0.008f, (now - lastFrameMs) / 1000f)) : 0.016f;
            lastFrameMs = now;
            double timeSec = now * 0.0065;

            // Center hairline rail
            float cy = h * 0.5f;
            float railH = Math.max(1f, density);
            canvas.drawRect(0f, cy - railH * 0.5f, w, cy + railH * 0.5f, railPaint);

            float gap = Math.max(3f * density, (w * 0.34f) / NUM_BARS);
            float totalGap = gap * (NUM_BARS - 1);
            float barW = Math.max(2f * density, (w - totalGap) / NUM_BARS);
            float corner = barW * 0.45f;
            float maxHalfH = (h - 6f * density) * 0.5f;
            float minHalfH = Math.max(2f * density, maxHalfH * 0.10f);

            float x = 0f;
            for (int i = 0; i < NUM_BARS; i++) {
                float target;
                if (active) {
                    float wave1 = (float) Math.sin(timeSec + phaseOffsets[i]);
                    float wave2 = (float) Math.cos(timeSec * 1.63 - phaseOffsets[i] * 0.7f);
                    float harmonic = 0.5f + 0.32f * wave1 + 0.18f * wave2;
                    float idleFloor = 0.10f + 0.10f * harmonic * centerWeights[i];
                    float voiceBoost = inputLevel * centerWeights[i] * (0.55f + 0.65f * harmonic);
                    target = Math.min(1f, idleFloor + voiceBoost);
                } else {
                    target = 0.06f;
                }

                float cur = barLevels[i];
                float alpha = (target > cur) ? Math.min(1f, dt * 22f) : Math.min(1f, dt * 8.5f);
                cur += (target - cur) * alpha;
                barLevels[i] = cur;

                float peak = peakLevels[i];
                if (cur >= peak) {
                    peak = cur;
                } else {
                    peak = Math.max(cur, peak - dt * 0.95f);
                }
                peakLevels[i] = peak;

                float halfH = Math.max(minHalfH, cur * maxHalfH);
                // Outer subtle neon glow halo
                barRect.set(x - density, cy - halfH - density, x + barW + density, cy + halfH + density);
                canvas.drawRoundRect(barRect, corner + density, corner + density, glowPaint);

                // Core spectrum bar (center bars primary accent, outer bars secondary accent)
                barPaint.setColor((i >= 4 && i <= NUM_BARS - 5) ? colorPrimary : colorSecondary);
                barRect.set(x, cy - halfH, x + barW, cy + halfH);
                canvas.drawRoundRect(barRect, corner, corner, barPaint);

                // Floating peak-hold cap when voice is active
                if (active && peak > 0.24f) {
                    float peakY = cy - Math.min(maxHalfH, peak * maxHalfH) - 2f * density;
                    float capH = Math.max(1.5f * density, 2f * density);
                    barRect.set(x, peakY - capH, x + barW, peakY);
                    canvas.drawRoundRect(barRect, capH * 0.5f, capH * 0.5f, peakPaint);
                }

                x += barW + gap;
            }

            if (active) {
                postInvalidateOnAnimation();
            }
        }
    }

    // ---- Isolated API 30 / API 33 Helpers (Safe on API 26-29 ART Verifier) ----

    private static final class Api30Insets {
        static void enableEdgeToEdge(Window w) {
            if (w == null) return;
            try {
                w.setDecorFitsSystemWindows(false);
            } catch (Throwable ignored) {}
        }

        static WindowInsets applyPadding(View v, WindowInsets insets) {
            Insets bars = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return WindowInsets.CONSUMED;
        }
    }

    private static final class Api33Back {
        static Object register(Activity activity, Runnable onBack) {
            try {
                OnBackInvokedCallback cb = onBack::run;
                activity.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                        OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb);
                return cb;
            } catch (Throwable ignored) {
                return null;
            }
        }

        static void unregister(Activity activity, Object token) {
            if (token instanceof OnBackInvokedCallback) {
                try {
                    activity.getOnBackInvokedDispatcher()
                            .unregisterOnBackInvokedCallback((OnBackInvokedCallback) token);
                } catch (Throwable ignored) {}
            }
        }
    }
}
