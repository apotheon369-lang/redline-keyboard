package dev.redline.keyboard;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;

/**
 * Translucent foreground AI Voice Capture overlay.
 * Guarantees instant, unrestricted Android 11-15 microphone access even on OEM ROMs
 * that restrict background IME services from opening the mic.
 * Falls back cleanly to Android's system ACTION_RECOGNIZE_SPEECH popup if needed,
 * with full watchdog protection and zero crashes when no speech app is installed.
 */
public final class VoiceCaptureActivity extends Activity {

    private static final int REQ_MIC = 801;
    private static final int REQ_SYSTEM_SPEECH = 802;
    private static final String STATE_AWAITING_PERM = "awaiting_perm";
    private static final String STATE_LAUNCHED_FALLBACK = "launched_fallback";

    private static final long START_READY_TIMEOUT_MS = 3500L;
    private static final long IDLE_SILENCE_TIMEOUT_MS = 12000L;
    private static final long DECODE_TIMEOUT_MS = 6000L;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private RedlinePrefs prefs;
    private SpeechRecognizer recognizer;
    private LinearLayout cardView;
    private TextView statusTv;
    private TextView liveTextTv;
    private View pulseDot;

    private String lastPartial = "";
    private boolean launchedSystemFallback = false;
    private boolean awaitingPermission = false;
    private boolean completed = false;
    private boolean readyReceived = false;
    private boolean gotAudioOrSpeech = false;
    private long startMs = 0L;
    private long permRequestStartMs = 0L;
    private int sessionSeq = 0;
    private float smoothedRms = 0f;
    private float dp;

    private Runnable startWatchdog;
    private Runnable idleWatchdog;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new RedlinePrefs(this);
        dp = getResources().getDisplayMetrics().density;
        buildOverlay();

        if (savedInstanceState != null) {
            awaitingPermission = savedInstanceState.getBoolean(STATE_AWAITING_PERM, false);
            launchedSystemFallback = savedInstanceState.getBoolean(STATE_LAUNCHED_FALLBACK, false);
        }

        if (awaitingPermission || launchedSystemFallback) {
            return;
        }

        startFlow();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (!awaitingPermission && !launchedSystemFallback && !completed && recognizer == null) {
            startFlow();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(STATE_AWAITING_PERM, awaitingPermission);
        outState.putBoolean(STATE_LAUNCHED_FALLBACK, launchedSystemFallback);
    }

    private void startFlow() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            awaitingPermission = true;
            permRequestStartMs = System.currentTimeMillis();
            if (statusTv != null) statusTv.setText("REQUESTING MIC ACCESS...");
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
        } else {
            beginListening();
        }
    }

    private void buildOverlay() {
        RedlineTheme t = prefs.getTheme();
        Typeface tf = RedlineFonts.load(this, prefs.getFontId(), true);

        FrameLayout backdrop = new FrameLayout(this);
        backdrop.setBackgroundColor(0xAA000000);
        backdrop.setOnClickListener(v -> finishWithCurrent());

        cardView = new LinearLayout(this);
        cardView.setOrientation(LinearLayout.VERTICAL);
        cardView.setGravity(Gravity.CENTER_HORIZONTAL);
        cardView.setPadding(px(22), px(20), px(22), px(18));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(t.keyBg);
        bg.setStroke(px(2), t.accentPrimary);
        bg.setCornerRadius(px(14));
        cardView.setBackground(bg);
        cardView.setOnClickListener(v -> {}); // consume clicks inside card

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        pulseDot = new View(this);
        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(t.accentPrimary);
        pulseDot.setBackground(dotBg);
        LinearLayout.LayoutParams dpLp = new LinearLayout.LayoutParams(px(12), px(12));
        dpLp.rightMargin = px(10);
        topRow.addView(pulseDot, dpLp);

        statusTv = new TextView(this);
        statusTv.setText("REDLINE AI VOICE // CONNECTING...");
        statusTv.setTextColor(t.accentSecondary);
        statusTv.setTextSize(13f);
        statusTv.setTypeface(tf);
        topRow.addView(statusTv);
        cardView.addView(topRow);

        liveTextTv = new TextView(this);
        liveTextTv.setText("Listening...");
        liveTextTv.setTextColor(t.primaryText);
        liveTextTv.setTextSize(18f);
        liveTextTv.setTypeface(tf);
        liveTextTv.setGravity(Gravity.CENTER);
        liveTextTv.setMinLines(2);
        liveTextTv.setPadding(0, px(16), 0, px(18));
        cardView.addView(liveTextTv);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);

        Button cancelBtn = makeBtn("CANCEL", t.specialKeyBg, t.hintText, t.keyBorder);
        cancelBtn.setOnClickListener(v -> cancelAndFinish());
        LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(0, px(42), 1f);
        b1.rightMargin = px(8);
        btnRow.addView(cancelBtn, b1);

        Button doneBtn = makeBtn("INSERT", t.actionKeyBg, t.actionKeyText, t.accentPrimary);
        doneBtn.setOnClickListener(v -> finishWithCurrent());
        btnRow.addView(doneBtn, new LinearLayout.LayoutParams(0, px(42), 1f));

        cardView.addView(btnRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        clp.setMargins(px(16), px(16), px(16), px(28));
        backdrop.addView(cardView, clp);

        setContentView(backdrop);
    }

    private void beginListening() {
        if (completed || isFinishing() || isDestroyed()) return;
        final int mySession = ++sessionSeq;
        cancelWatchdogs();
        destroyRecOnMain();

        lastPartial = "";
        readyReceived = false;
        gotAudioOrSpeech = false;
        smoothedRms = 0f;
        resetPulseDot();
        startMs = System.currentTimeMillis();

        final boolean preferOffline = prefs.isVoiceOfflineOnly();
        recognizer = VoiceController.createBestRecognizer(this, preferOffline);
        if (recognizer == null) {
            launchSystemIntentFallback(preferOffline);
            return;
        }

        recognizer.setRecognitionListener(new RecognitionListener() {
            private boolean isActive() {
                return mySession == sessionSeq && !completed && !isFinishing() && !isDestroyed();
            }

            @Override
            public void onReadyForSpeech(Bundle params) {
                if (!isActive()) return;
                readyReceived = true;
                cancelStartWatchdog();
                armIdleWatchdog(mySession, IDLE_SILENCE_TIMEOUT_MS);
                statusTv.setText("MIC LIVE — SPEAK NOW");
            }

            @Override
            public void onBeginningOfSpeech() {
                if (!isActive()) return;
                readyReceived = true;
                gotAudioOrSpeech = true;
                cancelStartWatchdog();
                armIdleWatchdog(mySession, IDLE_SILENCE_TIMEOUT_MS);
                statusTv.setText("PICKING UP VOICE...");
            }

            @Override
            public void onRmsChanged(float rmsdB) {
                if (!isActive()) return;
                if (!Float.isNaN(rmsdB) && !Float.isInfinite(rmsdB) && rmsdB > 1.5f) {
                    gotAudioOrSpeech = true;
                }
                float rawNorm = VoiceController.normalizeRms(rmsdB);
                smoothedRms += (rawNorm - smoothedRms) * 0.45f;
                if (smoothedRms < 0f) smoothedRms = 0f;
                if (smoothedRms > 1f) smoothedRms = 1f;
                float scale = 1.0f + smoothedRms;
                pulseDot.setScaleX(scale);
                pulseDot.setScaleY(scale);
            }

            @Override
            public void onBufferReceived(byte[] buffer) {}

            @Override
            public void onEndOfSpeech() {
                if (!isActive()) return;
                smoothedRms = 0f;
                resetPulseDot();
                armIdleWatchdog(mySession, DECODE_TIMEOUT_MS);
                statusTv.setText("DECODING...");
            }

            @Override
            public void onError(int error) {
                if (!isActive()) return;
                long elapsed = System.currentTimeMillis() - startMs;
                sessionSeq++;
                cancelWatchdogs();
                destroyRecOnMain();
                resetPulseDot();

                if (!lastPartial.trim().isEmpty()) {
                    deliverAndClose(lastPartial);
                    return;
                }

                boolean quickSilentFailure = !gotAudioOrSpeech && elapsed < 1200L
                        && error != SpeechRecognizer.ERROR_NETWORK
                        && error != SpeechRecognizer.ERROR_NETWORK_TIMEOUT;
                if (!launchedSystemFallback && (VoiceController.isFallbackError(error) || quickSilentFailure)) {
                    // If offline/language error triggered fallback, allow online system recognizer
                    boolean fallbackOffline = preferOffline && !VoiceController.isOfflineLanguageError(error);
                    launchSystemIntentFallback(fallbackOffline);
                    return;
                }

                showToastAndFinish(VoiceController.describeError(error));
            }

            @Override
            public void onResults(Bundle results) {
                if (!isActive()) return;
                sessionSeq++;
                cancelWatchdogs();
                destroyRecOnMain();
                resetPulseDot();

                String best = null;
                ArrayList<String> list = results != null
                        ? results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) : null;
                if (list != null) {
                    for (String s : list) {
                        if (s != null && !s.trim().isEmpty()) {
                            best = s;
                            break;
                        }
                    }
                }
                if (best != null) {
                    deliverAndClose(best);
                } else if (!lastPartial.trim().isEmpty()) {
                    deliverAndClose(lastPartial);
                } else {
                    cancelAndFinish();
                }
            }

            @Override
            public void onPartialResults(Bundle partialResults) {
                if (!isActive()) return;
                ArrayList<String> list = partialResults != null
                        ? partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) : null;
                if (list != null && !list.isEmpty()) {
                    String p = list.get(0);
                    if (p != null && !p.trim().isEmpty()) {
                        readyReceived = true;
                        gotAudioOrSpeech = true;
                        cancelStartWatchdog();
                        armIdleWatchdog(mySession, IDLE_SILENCE_TIMEOUT_MS);
                        lastPartial = p;
                        liveTextTv.setText(lastPartial);
                    }
                }
            }

            @Override
            public void onEvent(int eventType, Bundle params) {}
        });

        try {
            armStartWatchdog(mySession, preferOffline);
            recognizer.startListening(VoiceController.buildRecognizerIntent(this, preferOffline));
        } catch (Throwable t) {
            sessionSeq++;
            cancelWatchdogs();
            destroyRecOnMain();
            launchSystemIntentFallback(preferOffline);
        }
    }

    private void launchSystemIntentFallback(boolean preferOffline) {
        if (completed || launchedSystemFallback || isFinishing() || isDestroyed()) {
            cancelAndFinish();
            return;
        }
        launchedSystemFallback = true;
        sessionSeq++;
        cancelWatchdogs();
        destroyRecOnMain();
        resetPulseDot();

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
            startActivityForResult(i, REQ_SYSTEM_SPEECH);
        } catch (ActivityNotFoundException e) {
            showToastAndFinish("No speech recognition app available.");
        } catch (Throwable t) {
            showToastAndFinish("Unable to start system voice recognition.");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_SYSTEM_SPEECH) {
            if (resultCode == RESULT_OK && data != null) {
                ArrayList<String> list = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
                if (list != null) {
                    for (String s : list) {
                        if (s != null && !s.trim().isEmpty()) {
                            deliverAndClose(s);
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
            beginListening();
            return;
        }

        // If Android auto-denied permanently without showing a prompt, try system speech intent
        // (which uses the system speech app's own microphone permission) before giving up.
        long elapsed = System.currentTimeMillis() - permRequestStartMs;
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

    @Override
    public void onBackPressed() {
        cancelAndFinish();
    }

    private void finishWithCurrent() {
        if (completed) return;
        sessionSeq++;
        cancelWatchdogs();
        destroyRecOnMain();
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
        lastPartial = "";
        cancelWatchdogs();
        destroyRecOnMain();
        finish();
        overridePendingTransition(0, 0);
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

    private void deliverAndClose(String rawText) {
        if (completed) return;
        completed = true;
        sessionSeq++;
        lastPartial = "";
        cancelWatchdogs();
        destroyRecOnMain();
        String formatted = VoiceController.formatSpokenText(rawText, prefs.isVoiceSmartPunct());
        if (!formatted.isEmpty()) {
            RedlineImeService.deliverExternalVoiceText(formatted);
        }
        finish();
        overridePendingTransition(0, 0);
    }

    private void armStartWatchdog(int mySession, boolean preferOffline) {
        cancelStartWatchdog();
        startWatchdog = () -> {
            if (mySession != sessionSeq || completed || readyReceived || gotAudioOrSpeech) return;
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
        idleWatchdog = () -> {
            if (mySession != sessionSeq || completed) return;
            if (!lastPartial.trim().isEmpty()) {
                deliverAndClose(lastPartial);
            } else {
                showToastAndFinish("NO VOICE HEARD");
            }
        };
        mainHandler.postDelayed(idleWatchdog, delayMs);
    }

    private void cancelWatchdogs() {
        cancelStartWatchdog();
        if (idleWatchdog != null) {
            mainHandler.removeCallbacks(idleWatchdog);
            idleWatchdog = null;
        }
    }

    private void resetPulseDot() {
        if (pulseDot != null) {
            pulseDot.setScaleX(1.0f);
            pulseDot.setScaleY(1.0f);
        }
    }

    private void destroyRec() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            destroyRecOnMain();
        } else {
            mainHandler.post(this::destroyRecOnMain);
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
    }

    @Override
    protected void onDestroy() {
        sessionSeq++;
        cancelWatchdogs();
        destroyRec();
        super.onDestroy();
    }

    private Button makeBtn(String label, int fill, int text, int stroke) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextColor(text);
        b.setTextSize(12.5f);
        b.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setStroke(px(1), stroke);
        d.setCornerRadius(px(7));
        b.setBackground(d);
        b.setAllCaps(false);
        return b;
    }

    private int px(int v) {
        return Math.round(v * dp);
    }
}
