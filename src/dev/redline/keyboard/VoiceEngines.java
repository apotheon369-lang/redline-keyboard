package dev.redline.keyboard;

import android.annotation.TargetApi;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.speech.ModelDownloadListener;
import android.speech.RecognitionSupport;
import android.speech.RecognitionSupportCallback;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executor;

/**
 * Picks which speech engine to try, and in what order.
 *
 * A phone can advertise an engine that can't run: the on-device service may be disabled, or the offline
 * language pack may never have been downloaded. So each session walks a short ladder and remembers, for
 * a while, the engines that failed to start.
 */
final class VoiceEngines {
    /** Android's dedicated on-device recogniser (API 31+). */
    static final int DEVICE = 0;
    /** The system recogniser, told to stay offline. Needs a downloaded language pack. */
    static final int LOCAL = 1;
    /** The system recogniser, free to use the network. */
    static final int ONLINE = 2;

    /** The speech service needs a moment to close one session before it accepts the next. */
    static final long SETTLE_MS = 350L;
    static final int MAX_BUSY_RETRIES = 3;

    private static final long BAD_FOR_MS = 10L * 60L * 1000L;
    private static final long[] badUntil = new long[3];

    private VoiceEngines() {}

    static boolean isBusy(int error) {
        return error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || error == SpeechRecognizer.ERROR_CLIENT;
    }

    /** Pure ladder: best engine first. ONLINE is always present, so the ladder is never empty. */
    static int[] plan(boolean preferOffline, boolean hasDevice, boolean deviceBad, boolean localBad) {
        boolean device = hasDevice && !deviceBad;
        if (preferOffline) {
            if (device && !localBad) return new int[]{DEVICE, LOCAL, ONLINE};
            if (device) return new int[]{DEVICE, ONLINE};
            if (!localBad) return new int[]{LOCAL, ONLINE};
            return new int[]{ONLINE};
        }
        return localBad ? new int[]{ONLINE} : new int[]{ONLINE, LOCAL};
    }

    static int[] plan(Context ctx, boolean preferOffline) {
        return plan(preferOffline, deviceAdvertised(ctx), isBad(DEVICE), isBad(LOCAL));
    }

    /** True when this failure means "this engine can't run", so the next one deserves a try. */
    static boolean shouldAdvance(int error, boolean heardSpeech, long elapsedMs) {
        if (heardSpeech) return false;
        if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) return false;
        if (error == SpeechRecognizer.ERROR_NETWORK || error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT) return true;
        return VoiceController.isFallbackError(error) || elapsedMs < 1200L;
    }

    static synchronized void markBad(int engine) {
        if (engine != ONLINE) badUntil[engine] = SystemClock.elapsedRealtime() + BAD_FOR_MS;
    }

    static synchronized void clearBad(int engine) {
        badUntil[engine] = 0L;
    }

    private static synchronized boolean isBad(int engine) {
        return SystemClock.elapsedRealtime() < badUntil[engine];
    }

    private static boolean deviceAdvertised(Context ctx) {
        try {
            return Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx);
        } catch (Throwable ignored) {
            return false;
        }
    }

    static SpeechRecognizer create(Context ctx, int engine) {
        if (engine == DEVICE) {
            try {
                return Build.VERSION.SDK_INT >= 31 ? SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx) : null;
            } catch (Throwable ignored) {
                return null;
            }
        }
        return VoiceController.createBestRecognizer(ctx, false);
    }

    private static final java.util.regex.Pattern SCRATCH_TAIL =
            java.util.regex.Pattern.compile(".*\\S[\\s,.;!?]+scratch that[\\s.!?]*",
                    java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.DOTALL);

    /** The whole phrase is the undo command. */
    static boolean isScratch(String text) {
        String t = text == null ? "" : text.toLowerCase(Locale.US).replaceAll("[^a-z ]", "").trim();
        return t.equals("scratch that");
    }

    /** A longer phrase that ends by taking itself back. */
    static boolean endsWithScratch(String text) {
        return text != null && !isScratch(text) && SCRATCH_TAIL.matcher(text).matches();
    }

    /** Characters as a person sees them, which is what one backspace removes. */
    static int countCharacters(String text) {
        java.text.BreakIterator it = java.text.BreakIterator.getCharacterInstance();
        it.setText(text);
        int n = 0;
        while (it.next() != java.text.BreakIterator.DONE) n++;
        return n;
    }

    /** What the user sees while this engine listens. Says so when an offline request had to go online. */
    static String readyLabel(int engine, boolean preferOffline) {
        if (engine != ONLINE) return "SPEAK NOW · OFFLINE";
        return preferOffline ? "ONLINE · OFFLINE UNAVAILABLE" : "SPEAK NOW";
    }

    // ---- Offline language pack ----

    interface PackListener {
        /** {@code canDownload} is true when tapping the row should start a download. */
        void onPackStatus(String label, boolean canDownload);
    }

    /** Checks and downloads the offline pack. Main thread only; call {@link #close()} when finished. */
    static final class Pack {
        private final Context ctx;
        private final PackListener listener;
        private final Handler main = new Handler(Looper.getMainLooper());
        private SpeechRecognizer recognizer;
        private boolean closed;
        private static final long POLL_MS = 3000L;
        private int pollsLeft = 0;
        private final Runnable poll = this::check;

        Pack(Context ctx, PackListener listener) {
            this.ctx = ctx;
            this.listener = listener;
        }

        private boolean open() {
            if (closed || Build.VERSION.SDK_INT < 33) return false;
            drop(); // an idle connection dies silently, so each request opens its own
            recognizer = VoiceController.createBestRecognizer(ctx, false);
            return recognizer != null;
        }

        private void report(String label, boolean canDownload) {
            if (!closed) listener.onPackStatus(label, canDownload);
        }

        /** Result of a check. While a download we started is running, look again shortly. */
        private void checked(boolean installed, boolean pending) {
            if (closed) return;
            main.removeCallbacks(poll);
            if (installed) {
                pollsLeft = 0;
                clearBad(LOCAL);
                report("Installed", false);
            } else if (pollsLeft > 0) {
                pollsLeft--;
                report("Waiting on Google…", true); // it may be downloading, or its dialog was cancelled
                main.postDelayed(poll, POLL_MS);
            } else {
                report(pending ? "Queued · Tap" : "Download", true);
            }
        }

        void check() {
            if (!open()) {
                report("Unsupported", false);
                return;
            }
            try {
                Api33.check(this);
            } catch (Throwable t) {
                report("Download", true);
            }
        }

        void download() {
            if (!open()) {
                report("Unsupported", false);
                return;
            }
            report("Starting…", false);
            // Google's service opens this screen itself, but Android blocks it from the background
            // and the request then hangs. Opened from our visible settings page, it works.
            try {
                ctx.startActivity(new Intent("com.google.recognition.action.DOWNLOAD_LANGUAGE")
                        .setPackage("com.google.android.tts")
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag()));
                pollsLeft = 100;
                main.removeCallbacks(poll);
                main.postDelayed(poll, POLL_MS);
                return;
            } catch (Throwable ignored) {
                // Not Google's recogniser: use the standard request below
            }
            try {
                if (Build.VERSION.SDK_INT >= 34) {
                    Api34.download(this);
                } else {
                    Api33.download(this);
                    report("Requested", true);
                }
            } catch (Throwable t) {
                report("Failed · Retry", true);
            }
        }

        void close() {
            closed = true;
            main.removeCallbacks(poll);
            drop();
        }

        private void drop() {
            if (recognizer != null) {
                try {
                    recognizer.destroy();
                } catch (Throwable ignored) {}
                recognizer = null;
            }
        }
    }

    static boolean containsLanguage(List<String> tags, String want) {
        if (tags == null || want == null) return false;
        String w = want.replace('_', '-').toLowerCase(Locale.ROOT);
        for (String t : tags) {
            if (t != null && t.replace('_', '-').toLowerCase(Locale.ROOT).equals(w)) return true;
        }
        return false;
    }

    @TargetApi(33)
    private static final class Api33 {
        static void check(Pack p) {
            Executor ex = p.main::post;
            p.recognizer.checkRecognitionSupport(VoiceController.buildRecognizerIntent(p.ctx, true), ex,
                    new RecognitionSupportCallback() {
                        @Override
                        public void onSupportResult(RecognitionSupport s) {
                            String lang = Locale.getDefault().toLanguageTag();
                            p.checked(containsLanguage(s.getInstalledOnDeviceLanguages(), lang),
                                    containsLanguage(s.getPendingOnDeviceLanguages(), lang));
                        }

                        @Override
                        public void onError(int error) {
                            p.checked(false, false);
                        }
                    });
        }

        static void download(Pack p) {
            p.recognizer.triggerModelDownload(VoiceController.buildRecognizerIntent(p.ctx, true));
        }
    }

    @TargetApi(34)
    private static final class Api34 {
        static void download(Pack p) {
            Executor ex = p.main::post;
            p.recognizer.triggerModelDownload(VoiceController.buildRecognizerIntent(p.ctx, true), ex,
                    new ModelDownloadListener() {
                        @Override
                        public void onProgress(int percent) {
                            p.report(percent + "%", false);
                        }

                        @Override
                        public void onSuccess() {
                            clearBad(LOCAL);
                            p.report("Installed", false);
                        }

                        @Override
                        public void onScheduled() {
                            p.report("Scheduled", true);
                        }

                        @Override
                        public void onError(int error) {
                            p.report("Failed (" + error + ") · Retry", true);
                        }
                    });
        }
    }
}
