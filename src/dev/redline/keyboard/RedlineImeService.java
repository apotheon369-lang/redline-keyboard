package dev.redline.keyboard;

import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.inputmethodservice.InputMethodService;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.text.InputType;
import android.text.TextUtils;
import android.util.Size;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsetsController;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InlineSuggestion;
import android.view.inputmethod.InlineSuggestionsRequest;
import android.view.inputmethod.InlineSuggestionsResponse;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.view.inputmethod.SurroundingText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.inline.InlineContentView;
import android.widget.inline.InlinePresentationSpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Redline Keyboard v4.0.0 APEX Android InputMethodService.
 *
 * - Single-IPC API 31+ SurroundingText pipeline & monotonic selection-echo deduplicator
 * - Zero-leak unified privacy/incognito architecture across learning, bigrams, clipboard & voice
 * - Off-thread sequence-guarded SHARK2+DP swipe decoding with live geometry forwarding
 * - Android 11-15 native Inline Autofill Suggestions strip
 * - Adaptive WCAG luminance navigation bar theming & API 28+ smart IME switching
 * - Pre-cached Vibrator capabilities & VibrationEffects (zero per-tap IPC/alloc)
 */
public final class RedlineImeService extends InputMethodService
        implements RedlineKeyboardView.Listener, VoiceController.Callback {

    private static final long EXTERNAL_VOICE_TTL_MS = 15_000L;
    private static final long UNDO_ECHO_WINDOW_MS = 160L;
    private static final long SELF_EDIT_ECHO_WINDOW_MS = 180L;
    private static final long WINDOW_SHOWN_DEDUPE_MS = 120L;
    private static final int SURROUNDING_BEFORE_CHARS = 48;
    private static final int SURROUNDING_AFTER_CHARS = 8;
    private static final int MAX_INLINE_SUGGESTIONS = 6;

    private static final Set<String> TERMINAL_PACKAGES = new HashSet<>();
    static {
        TERMINAL_PACKAGES.add("com.termux");
        TERMINAL_PACKAGES.add("com.termux.x11");
        TERMINAL_PACKAGES.add("jackpal.androidterm");
        TERMINAL_PACKAGES.add("com.sonelli.juicessh");
        TERMINAL_PACKAGES.add("org.connectbot");
        TERMINAL_PACKAGES.add("com.server.auditor.ssh.client");
        TERMINAL_PACKAGES.add("com.offsec.nhterm");
        TERMINAL_PACKAGES.add("com.foxdebug.acode");
        TERMINAL_PACKAGES.add("com.termoneplus");
        TERMINAL_PACKAGES.add("tech.ula");
        TERMINAL_PACKAGES.add("io.neoterm");
    }

    // Shared bridge for foreground VoiceCaptureActivity fallback delivery (field-bound to prevent cross-app leaks)
    private static volatile RedlineImeService activeInstance = null;
    private static volatile String pendingExternalVoiceText = null;
    private static volatile long pendingExternalVoiceMs = 0L;
    private static volatile String pendingExternalVoicePkg = null;
    private static volatile int pendingExternalVoiceFieldId = 0;
    private static volatile String externalVoiceOriginPkg = null;
    private static volatile int externalVoiceOriginFieldId = 0;

    public static void deliverExternalVoiceText(String text) {
        deliverExternalVoiceText(text, externalVoiceOriginPkg, externalVoiceOriginFieldId);
    }

    public static void deliverExternalVoiceText(String text, String originPkg, int originFieldId) {
        if (text == null || text.isEmpty()) return;
        String resolvedPkg = (originPkg != null && !originPkg.isEmpty())
                ? originPkg
                : externalVoiceOriginPkg;
        int resolvedFieldId = (originPkg != null && !originPkg.isEmpty())
                ? originFieldId
                : externalVoiceOriginFieldId;
        if (resolvedPkg == null || resolvedPkg.isEmpty()) {
            // Fail closed: never queue unattributed external voice text across process death
            clearPendingExternalVoice();
            return;
        }
        pendingExternalVoiceText = text;
        pendingExternalVoiceMs = SystemClock.uptimeMillis();
        pendingExternalVoicePkg = resolvedPkg;
        pendingExternalVoiceFieldId = resolvedFieldId;
        RedlineImeService inst = activeInstance;
        if (inst != null && !inst.destroyed) {
            inst.mainHandler.post(inst::tryFlushPendingVoiceText);
        }
    }

    private static void clearPendingExternalVoice() {
        pendingExternalVoiceText = null;
        pendingExternalVoiceMs = 0L;
        pendingExternalVoicePkg = null;
        pendingExternalVoiceFieldId = 0;
    }

    private static final class TextSnapshot {
        final CharSequence before;
        final CharSequence selected;
        final int offset;

        TextSnapshot(CharSequence before, CharSequence selected, int offset) {
            this.before = before;
            this.selected = selected;
            this.offset = offset;
        }
    }

    private static final class AutoCorrectResult {
        final int deltaChars;
        final CharSequence beforeAfterFix;

        AutoCorrectResult(int deltaChars, CharSequence beforeAfterFix) {
            this.deltaChars = deltaChars;
            this.beforeAfterFix = beforeAfterFix;
        }
    }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private volatile boolean destroyed = false;

    private final SharedPreferences.OnSharedPreferenceChangeListener prefChangeListener =
            (sp, key) -> {
                if (destroyed) return;
                mainHandler.post(() -> {
                    if (!destroyed) handleLivePrefChange(key);
                });
            };

    private RedlinePrefs prefs;
    private WordEngine wordEngine;
    // ── A6: memory ──
    private RedlineMemory memory;
    private final Runnable memoryWipeHook = () -> mainHandler.post(() -> {
        if (wordEngine != null) wordEngine.clearUserLearning();
        lastCommittedWord = "";
    });
    // ── end A6 ──
    private SwipeDecoder swipeDecoder;
    private VoiceController voiceController;
    private ClipboardStore clipboardStore;
    private RedlineSoundEngine soundEngine;

    // Input view hierarchy (keyboardView + Android 11+ Inline Autofill strip)
    private HorizontalScrollView inlineBarScroll;
    private LinearLayout inlineBarContainer;
    private RedlineKeyboardView keyboardView;
    private long inlineResponseSeq = 0L;

    // Dedicated single-thread off-UI swipe decoder & sequence/session guards
    private ExecutorService swipeExecutor;
    private final AtomicLong swipeGeneration = new AtomicLong(0L);
    private final AtomicLong swipePreviewGeneration = new AtomicLong(0L);
    private int inputSessionId = 0;

    // Pre-cached Vibrator capabilities & VibrationEffects (zero per-tap IPC/alloc)
    private Vibrator vibrator;
    private boolean vibratorPresent = false;
    private boolean vibratorHasAmplitude = false;
    private int cachedHapticMs = 12;
    private VibrationEffect cachedLightEffect = null;
    private VibrationEffect cachedStrongEffect = null;

    // Hot cached preference flags (selectively refreshed in handleLivePrefChange)
    private boolean cachedIncognitoAlways = false;
    private boolean cachedAutoCorrectEnabled = true;
    private boolean cachedNextWordEnabled = true;
    private boolean cachedAutoCapsEnabled = true;
    private boolean cachedSuggestionsEnabled = true;
    private boolean cachedDoubleSpaceDotEnabled = true;
    private boolean cachedDevBarDefault = false;
    private boolean cachedAutoDevTermux = true;
    private int cachedVolDownAction = 1;
    private int cachedVolUpAction = 0;
    private boolean cachedVolRepeat = true;
    private boolean prefsDirty = true;

    // Modifiers & shift state
    private int shiftState = RedlineKeyboardView.SHIFT_OFF;
    private boolean shiftFromAutoCaps = false;
    private boolean ctrlActive = false;
    private boolean altActive = false;

    // Current EditorInfo context
    private boolean isPasswordField = false;
    private boolean isIncognitoField = false;   // IME_FLAG_NO_PERSONALIZED_LEARNING
    private boolean isTerminalField = false;
    private boolean isTerminalPackage = false;
    /** A terminal's text box, including those that pose as a visible password to turn suggestions off. */
    private boolean isConsoleField = false;
    private boolean isUrlOrEmail = false;
    private int alphaVariant = KeyboardLayouts.ALPHA_STANDARD;
    private boolean isNoSuggestionsField = false;
    private boolean isMultiLine = false;
    private boolean isCapCharactersField = false;
    private int currentInputType = InputType.TYPE_NULL;
    private String currentPackageName = "";
    private int currentFieldId = 0;
    private int imeActionId = EditorInfo.IME_ACTION_NONE;
    private String currentActionLabel = "↵";
    private KeyboardLayouts.Layer currentInitialLayer = KeyboardLayouts.Layer.ALPHA;

    // Deduplication state for onStartInput / onStartInputView / onWindowShown
    private EditorInfo lastParsedEditorInfo = null;
    private long lastStartInputViewMs = 0L;

    // Previous field identity for safe layer preservation on restartInput
    private String lastStartedPkg = "";
    private int lastStartedFieldId = -1;
    private int lastStartedInputType = -1;

    // Selection tracking & monotonic self-edit echo deduplicator
    private int currentSelStart = -1;
    private int currentSelEnd = -1;
    private long lastSpaceMs = 0L;
    private long editToken = 0L;
    private long lastHandledEditToken = 0L;
    private long lastSelfEditMs = 0L;
    private int pendingSelfEditCount = 0;
    private int predictedCursor = -1;
    private int selfEditRangeLo = -1;
    private int selfEditRangeHi = -1;

    // Swipe undo / swap state (cursor- & text-verified)
    private int lastSwipedTotalChars = 0;
    private String lastSwipedCommittedText = null;
    private boolean lastSwipedHadLeadingSpace = false;
    private int lastSwipedShiftState = RedlineKeyboardView.SHIFT_OFF;

    // Auto-space absorption state (for swipe, suggestion pick, and voice final)
    private boolean lastAutoTrailingSpace = false;

    // AI Autocorrect & shortcut undo + bigram state (cursor- & text-verified)
    private String lastAutoFixOriginal = null;
    private int lastAutoFixCommittedLen = 0;
    private String lastAutoFixCommittedText = null;
    private boolean lastAutoFixWasShortcut = false;
    private long undoCommitUptimeMs = 0L;
    private String lastCommittedWord = "";

    // Duplicate voice guard
    private String lastVoiceFinalText = "";
    private long lastVoiceFinalMs = 0L;
    // Exact text of recent dictations, newest last, for "scratch that"
    private final java.util.ArrayDeque<String> voiceHistory = new java.util.ArrayDeque<>();
    private static final int MAX_VOICE_HISTORY = 10;
    private static final int MAX_CONSOLE_SCRATCH = 500;
    /** True while nothing has been typed, moved or refocused since the last dictation. */
    private boolean voiceTailIntact = false;

    // Live streaming voice composing state
    private boolean voiceComposingActive = false;
    private boolean voiceComposingNeedSpace = false;

    // Text shortcuts (";key text" snippets). Cached; rebuilt when snippets change.
    private Map<String, String> shortcutCache = null;

    @Override
    public void onCreate() {
        // Redline paints its own dark deck: keep Android's force-dark (debug.hwui.force_dark) from repainting it white.
        setTheme(R.style.RedlineImeTheme);
        super.onCreate();
        destroyed = false;
        activeInstance = this;
        prefs = new RedlinePrefs(this);
        prefs.registerListener(prefChangeListener);

        swipeExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "redline-swipe-decode");
            t.setDaemon(true);
            return t;
        });

        wordEngine = new WordEngine();
        swipeDecoder = new SwipeDecoder();
        // ── A5: vocab ── blocklist (user + built-in offensive filter) before anything loads
        swipeDecoder.setBlocklistSource(wordEngine);
        syncVocabPrefs();
        wordEngine.loadAsync(this, words -> {
            if (!destroyed && swipeDecoder != null) {
                swipeDecoder.setDictionary(words);
            }
        });
        voiceController = new VoiceController(this, prefs, this);
        clipboardStore = new ClipboardStore(this, prefs);
        // ── A6: memory ──
        memory = RedlineMemory.get(this);
        memory.addWipeListener(memoryWipeHook);
        memory.setBlockFilter(wordEngine::isBlocked);
        wordEngine.setPersonalModel(memory);
        // ── end A6 ──

        soundEngine = new RedlineSoundEngine(this);
        vibrator = resolveVibrator();
        initVibratorCapabilities();
        refreshAllCachedPrefs();
        syncSoundPrefs();
        syncPrivacyState();
        clipboardStore.start();
    }

    private boolean isVoiceBlocked() {
        return isPasswordField && !isConsoleField;
    }

    private boolean isPrivateSession() {
        return isIncognitoField || cachedIncognitoAlways || isPasswordField;
    }

    private void syncPrivacyState() {
        boolean priv = isPrivateSession();
        if (wordEngine != null) {
            wordEngine.setLearningPaused(priv);
        }
        if (clipboardStore != null) {
            clipboardStore.setCapturePaused(priv);
        }
        if (memory != null) memory.setExternalPrivate(priv); // ── A6: memory ──
        if (priv) {
            lastCommittedWord = "";
        }
        if (keyboardView != null) {
            keyboardView.setIncognito(isIncognitoField || cachedIncognitoAlways);
        }
    }

    private void syncSoundPrefs() {
        if (soundEngine == null || prefs == null) return;
        soundEngine.setProfile(prefs.getSoundProfile());
        soundEngine.setVolume(prefs.getSoundVolume() / 100f);
    }

    private Vibrator resolveVibrator() {
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                VibratorManager vm = (VibratorManager) getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
                if (vm != null) {
                    Vibrator v = vm.getDefaultVibrator();
                    if (v != null) return v;
                }
            }
            return getLegacyVibrator();
        } catch (Throwable ignored) {
            return null;
        }
    }

    @SuppressWarnings("deprecation")
    private Vibrator getLegacyVibrator() {
        return (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
    }

    private void initVibratorCapabilities() {
        vibratorPresent = false;
        vibratorHasAmplitude = false;
        if (vibrator == null) return;
        try {
            vibratorPresent = vibrator.hasVibrator();
            if (vibratorPresent && Build.VERSION.SDK_INT >= 26) {
                vibratorHasAmplitude = vibrator.hasAmplitudeControl();
            }
        } catch (Throwable ignored) {
            vibratorPresent = false;
            vibratorHasAmplitude = false;
        }
    }

    private void refreshHapticCache() {
        cachedHapticMs = prefs != null ? prefs.getHapticMs() : 0;
        if (vibratorPresent && cachedHapticMs > 0 && Build.VERSION.SDK_INT >= 26) {
            try {
                int lightDur = Math.max(4, (int) (cachedHapticMs * 0.7f));
                int lightAmp = vibratorHasAmplitude ? 95 : VibrationEffect.DEFAULT_AMPLITUDE;
                int strongAmp = vibratorHasAmplitude ? 175 : VibrationEffect.DEFAULT_AMPLITUDE;
                cachedLightEffect = VibrationEffect.createOneShot(lightDur, lightAmp);
                cachedStrongEffect = VibrationEffect.createOneShot(cachedHapticMs, strongAmp);
            } catch (Throwable ignored) {
                cachedLightEffect = null;
                cachedStrongEffect = null;
            }
        } else {
            cachedLightEffect = null;
            cachedStrongEffect = null;
        }
    }

    private void refreshAllCachedPrefs() {
        if (prefs == null) return;
        cachedIncognitoAlways = prefs.isIncognitoAlways();
        cachedAutoCorrectEnabled = prefs.isAutoCorrectEnabled();
        cachedNextWordEnabled = prefs.isNextWordEnabled();
        cachedAutoCapsEnabled = prefs.isAutoCapsEnabled();
        cachedSuggestionsEnabled = prefs.isSuggestionsEnabled();
        cachedDoubleSpaceDotEnabled = prefs.isDoubleSpaceDotEnabled();
        cachedDevBarDefault = prefs.isDevBarDefault();
        cachedAutoDevTermux = prefs.isAutoDevTermux();
        cachedVolDownAction = prefs.getVolDownAction();
        cachedVolUpAction = prefs.getVolUpAction();
        cachedVolRepeat = prefs.isVolRepeat();
        refreshHapticCache();
    }

    @Override
    public void onDestroy() {
        destroyed = true;
        swipeGeneration.incrementAndGet();
        mainHandler.removeCallbacksAndMessages(null);
        if (prefs != null) {
            try {
                prefs.unregisterListener(prefChangeListener);
            } catch (Throwable ignored) {}
        }
        if (swipeExecutor != null) {
            try {
                swipeExecutor.shutdownNow();
            } catch (Throwable ignored) {}
            swipeExecutor = null;
        }
        clearInlineSuggestions();
        if (keyboardView != null) {
            keyboardView.setListener(null);
            keyboardView.setSoundEngine(null);
            keyboardView = null;
        }
        inlineBarScroll = null;
        inlineBarContainer = null;
        if (activeInstance == this) activeInstance = null;
        if (voiceController != null) voiceController.release();
        if (clipboardStore != null) clipboardStore.stop();
        if (soundEngine != null) soundEngine.release();
        if (memory != null) { // ── A6: memory ──
            memory.removeWipeListener(memoryWipeHook);
            memory.endSession();
        }
        super.onDestroy();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        swipeGeneration.incrementAndGet();
        clearUndoAndSwipeState();
        resetSelfEditTracker();
        volumeKeyConsumed[0] = false;
        volumeKeyConsumed[1] = false;
        if (keyboardView != null) {
            keyboardView.requestLayout();
            keyboardView.invalidate();
        }
        syncNavBarColor();
        applyInlineBarTheme();
    }

    // ── A5: vocab ──
    private void syncVocabPrefs() {
        if (wordEngine == null || prefs == null) return;
        wordEngine.setBuiltinFilterEnabled(prefs.isOffensiveFilterEnabled());
        wordEngine.setUserBlockedWords(prefs.getBlockedWords());
    }

    private void handleLivePrefChange(String key) {
        if (destroyed || prefs == null) return;

        if (key == null) {
            refreshAllCachedPrefs();
            syncSoundPrefs();
            syncPrivacyState();
            syncVocabPrefs(); // ── A5: vocab ──
            shortcutCache = null;
            if (keyboardView != null) {
                keyboardView.applyPrefs(prefs);
                prefsDirty = false;
                syncNavBarColor();
                applyInlineBarTheme();
                updateAutoCaps(false);
                refreshSuggestions();
            } else {
                prefsDirty = true;
            }
            return;
        }

        // Handle KEY_INCOGNITO BEFORE keyboardView == null check so privacy state ALWAYS updates immediately
        if (RedlinePrefs.KEY_INCOGNITO.equals(key)) {
            cachedIncognitoAlways = prefs.isIncognitoAlways();
            syncPrivacyState();
            if (keyboardView != null) {
                refreshSuggestions();
            }
            return;
        }

        if (RedlinePrefs.KEY_SOUND_PROFILE.equals(key) || RedlinePrefs.KEY_SOUND_VOLUME.equals(key)) {
            syncSoundPrefs();
            return;
        }
        if (RedlinePrefs.KEY_HAPTIC_MS.equals(key)) {
            refreshHapticCache();
            return;
        }
        if (RedlinePrefs.KEY_VOL_DOWN_ACTION.equals(key)
                || RedlinePrefs.KEY_VOL_UP_ACTION.equals(key)
                || RedlinePrefs.KEY_VOL_REPEAT.equals(key)) {
            cachedVolDownAction = prefs.getVolDownAction();
            cachedVolUpAction = prefs.getVolUpAction();
            cachedVolRepeat = prefs.isVolRepeat();
            return;
        }
        if (RedlinePrefs.KEY_PINNED_CLIPS.equals(key)
                || RedlinePrefs.KEY_MIC_PERM_ASKED.equals(key)
                || RedlinePrefs.KEY_VOICE_OFFLINE.equals(key)
                || RedlinePrefs.KEY_VOICE_SMART_PUNCT.equals(key)
                || RedlinePrefs.KEY_VOICE_FG_MODE.equals(key)) {
            return;
        }
        if (RedlinePrefs.KEY_DOUBLE_SPACE_DOT.equals(key)) {
            cachedDoubleSpaceDotEnabled = prefs.isDoubleSpaceDotEnabled();
            return;
        }
        if (RedlinePrefs.KEY_AUTO_CORRECT.equals(key)) {
            cachedAutoCorrectEnabled = prefs.isAutoCorrectEnabled();
            if (keyboardView != null) refreshSuggestions();
            return;
        }
        if (RedlinePrefs.KEY_NEXT_WORD.equals(key)) {
            cachedNextWordEnabled = prefs.isNextWordEnabled();
            if (keyboardView != null) refreshSuggestions();
            return;
        }
        // ── A5: vocab ──
        if (RedlinePrefs.KEY_VOCAB_BLOCKED.equals(key) || RedlinePrefs.KEY_VOCAB_OFFENSIVE_FILTER.equals(key)) {
            syncVocabPrefs();
            if (keyboardView != null) refreshSuggestions();
            return;
        }
        if (RedlinePrefs.KEY_AUTO_CAPS.equals(key)) {
            cachedAutoCapsEnabled = prefs.isAutoCapsEnabled();
            if (keyboardView != null) updateAutoCaps(false);
            return;
        }
        if (RedlinePrefs.KEY_SNIPPETS.equals(key)) {
            shortcutCache = null;
            if (keyboardView != null) keyboardView.invalidate();
            return;
        }
        if (RedlinePrefs.KEY_DEV_BAR_DEFAULT.equals(key) || RedlinePrefs.KEY_AUTO_DEV_TERMUX.equals(key)) {
            cachedDevBarDefault = prefs.isDevBarDefault();
            cachedAutoDevTermux = prefs.isAutoDevTermux();
            if (keyboardView != null) {
                keyboardView.setEditorContext(
                        isPasswordField,
                        isUrlOrEmail,
                        currentActionLabel,
                        shouldShowDevBar(),
                        keyboardView.getLayer());
            }
            return;
        }
        if (RedlinePrefs.KEY_SUGGESTIONS.equals(key)) {
            cachedSuggestionsEnabled = prefs.isSuggestionsEnabled();
            if (keyboardView == null) {
                prefsDirty = true;
                return;
            }
            keyboardView.applyPrefs(prefs);
            prefsDirty = false;
            refreshSuggestions();
            return;
        }
        if (RedlinePrefs.KEY_THEME.equals(key)) {
            if (keyboardView == null) {
                prefsDirty = true;
                return;
            }
            keyboardView.applyPrefs(prefs);
            prefsDirty = false;
            syncNavBarColor();
            applyInlineBarTheme();
            return;
        }

        // Visual / skin / font / layout / toolbar / arcade preference changed
        if (keyboardView == null) {
            prefsDirty = true;
            return;
        }
        keyboardView.applyPrefs(prefs);
        prefsDirty = false;
    }

    @Override
    public boolean onEvaluateFullscreenMode() {
        return false;
    }

    @Override
    public View onCreateInputView() {
        // Cleanly detach any prior RedlineKeyboardView instance if Android recreates the input view
        if (keyboardView != null) {
            keyboardView.setListener(null);
            keyboardView.setSoundEngine(null);
            keyboardView = null;
        }
        clearInlineSuggestions();

        keyboardView = new RedlineKeyboardView(this);
        keyboardView.setListener(this);
        keyboardView.setSoundEngine(soundEngine);
        if (prefs != null) {
            keyboardView.applyPrefs(prefs);
            prefsDirty = false;
        }
        keyboardView.setIncognito(isIncognitoField || cachedIncognitoAlways);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        inlineBarScroll = new HorizontalScrollView(this);
        inlineBarScroll.setHorizontalScrollBarEnabled(false);
        inlineBarScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        inlineBarScroll.setVisibility(View.GONE);
        int vPad = dpPx(4);
        int hPad = dpPx(6);
        inlineBarScroll.setPadding(hPad, vPad, hPad, vPad);

        inlineBarContainer = new LinearLayout(this);
        inlineBarContainer.setOrientation(LinearLayout.HORIZONTAL);
        inlineBarContainer.setGravity(Gravity.CENTER_VERTICAL);
        inlineBarScroll.addView(inlineBarContainer, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        applyInlineBarTheme();

        root.addView(inlineBarScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(keyboardView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        syncNavBarColor();
        root.setForceDarkAllowed(false);
        getWindow().getWindow().getDecorView().setForceDarkAllowed(false);
        return root;
    }

    // ===================== ANDROID 11+ INLINE AUTOFILL SUGGESTIONS =====================

    @Override
    public InlineSuggestionsRequest onCreateInlineSuggestionsRequest(Bundle uiExtras) {
        if (Build.VERSION.SDK_INT < 30 || destroyed) {
            return null;
        }
        try {
            int minW = dpPx(72);
            int maxW = dpPx(240);
            int chipH = dpPx(38);
            InlinePresentationSpec spec = new InlinePresentationSpec.Builder(
                    new Size(minW, chipH),
                    new Size(maxW, chipH))
                    .setStyle(Bundle.EMPTY)
                    .build();
            return new InlineSuggestionsRequest.Builder(Collections.singletonList(spec))
                    .setMaxSuggestionCount(MAX_INLINE_SUGGESTIONS)
                    .build();
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Override
    public boolean onInlineSuggestionsResponse(InlineSuggestionsResponse response) {
        if (Build.VERSION.SDK_INT < 30 || destroyed) {
            return false;
        }
        try {
            if (inlineBarContainer == null || inlineBarScroll == null) {
                return false;
            }
            final long seq = ++inlineResponseSeq;
            inlineBarContainer.removeAllViews();

            List<InlineSuggestion> suggestions = response != null ? response.getInlineSuggestions() : null;
            if (suggestions == null || suggestions.isEmpty()) {
                inlineBarScroll.setVisibility(View.GONE);
                return true;
            }

            final int chipH = dpPx(38);
            final int chipGap = dpPx(6);
            final Size chipSize = new Size(ViewGroup.LayoutParams.WRAP_CONTENT, chipH);
            int count = Math.min(suggestions.size(), MAX_INLINE_SUGGESTIONS);

            for (int i = 0; i < count; i++) {
                InlineSuggestion suggestion = suggestions.get(i);
                if (suggestion == null) continue;
                try {
                    suggestion.inflate(this, chipSize, mainHandler::post, contentView -> {
                        if (destroyed || seq != inlineResponseSeq
                                || contentView == null
                                || inlineBarContainer == null
                                || inlineBarScroll == null) {
                            return;
                        }
                        attachInlineChip(contentView, chipGap);
                    });
                } catch (Throwable ignored) {}
            }
            return true;
        } catch (Throwable ignored) {
            clearInlineSuggestions();
            return false;
        }
    }

    private void attachInlineChip(InlineContentView contentView, int chipGapPx) {
        if (Build.VERSION.SDK_INT < 30) return;
        try {
            contentView.setZOrderedOnTop(true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = chipGapPx;
            inlineBarContainer.addView(contentView, lp);
            if (inlineBarScroll.getVisibility() != View.VISIBLE) {
                inlineBarScroll.setVisibility(View.VISIBLE);
            }
        } catch (Throwable ignored) {}
    }

    private void clearInlineSuggestions() {
        inlineResponseSeq++;
        if (inlineBarContainer != null) {
            inlineBarContainer.removeAllViews();
        }
        if (inlineBarScroll != null) {
            inlineBarScroll.setVisibility(View.GONE);
        }
    }

    private void applyInlineBarTheme() {
        if (inlineBarScroll == null || prefs == null) return;
        RedlineTheme theme = prefs.getResolvedTheme(this);
        inlineBarScroll.setBackgroundColor(theme.toolbarBg);
    }

    private int dpPx(int dpVal) {
        float density = getResources().getDisplayMetrics().density;
        return Math.max(1, Math.round(dpVal * density));
    }

    // ===================== LIFECYCLE =====================

    @Override
    public void onStartInput(EditorInfo attribute, boolean restarting) {
        super.onStartInput(attribute, restarting);
        inputSessionId++;
        swipeGeneration.incrementAndGet();
        parseEditorInfo(attribute);
        lastParsedEditorInfo = attribute;
        if (memory != null) memory.beginSession(attribute); // ── A6: memory ──
        currentSelStart = attribute != null ? attribute.initialSelStart : -1;
        currentSelEnd = attribute != null ? attribute.initialSelEnd : -1;

        clearUndoAndSwipeState();
        resetSelfEditTracker();
        voiceComposingActive = false;

        if (!restarting) {
            clearInlineSuggestions();
            lastSpaceMs = 0L;
            lastCommittedWord = "";
            ctrlActive = false;
            altActive = false;
            shiftFromAutoCaps = false;
            if (voiceController != null && voiceController.isListening()) {
                voiceController.stop(false);
            }
            if (keyboardView != null) {
                keyboardView.setModifiers(false, false);
            }
        }
    }

    @Override
    public void onStartInputView(EditorInfo info, boolean restarting) {
        super.onStartInputView(info, restarting);
        inputSessionId++;
        swipeGeneration.incrementAndGet();

        // Deduplicate parseEditorInfo when onStartInput just parsed the exact same EditorInfo instance
        if (info != lastParsedEditorInfo) {
            parseEditorInfo(info);
            lastParsedEditorInfo = info;
            if (memory != null) memory.beginSession(info); // ── A6: memory ──
        }
        if (keyboardView == null) return;

        boolean sameFieldClass = restarting
                && lastStartedPkg.equals(currentPackageName)
                && lastStartedFieldId == currentFieldId
                && (lastStartedInputType & InputType.TYPE_MASK_CLASS) == (currentInputType & InputType.TYPE_MASK_CLASS);

        lastStartedPkg = currentPackageName;
        lastStartedFieldId = currentFieldId;
        lastStartedInputType = currentInputType;

        if (prefsDirty && prefs != null) {
            keyboardView.applyPrefs(prefs);
            applyInlineBarTheme();
            prefsDirty = false;
        }
        syncNavBarColor();
        if (clipboardStore != null && !isPrivateSession()) {
            clipboardStore.captureCurrent();
        }
        clearUndoAndSwipeState();
        resetSelfEditTracker();
        lastSpaceMs = 0L;
        voiceComposingActive = false;

        if (!sameFieldClass) {
            ctrlActive = false;
            altActive = false;
            keyboardView.setModifiers(false, false);
        }

        KeyboardLayouts.Layer targetLayer = sameFieldClass ? keyboardView.getLayer() : currentInitialLayer;
        keyboardView.setEditorContext(
                isPasswordField,
                alphaVariant,
                currentActionLabel,
                shouldShowDevBar(),
                targetLayer);

        InputConnection ic = getCurrentInputConnection();
        TextSnapshot snap = readTextSnapshot(ic, false);
        CharSequence before = snap != null ? snap.before : null;
        int snapOffset = snap != null ? snap.offset : -1;
        updateAutoCapsWithBefore(ic, !sameFieldClass, before, snapOffset);
        refreshSuggestionsWithBefore(ic, before);

        tryFlushPendingVoiceText();
        keyboardView.setIncognito(isIncognitoField || cachedIncognitoAlways);
        if ((isIncognitoField || cachedIncognitoAlways) && !sameFieldClass) {
            keyboardView.showTransientBanner("◐ INCOGNITO · NOTHING LEARNED OR SAVED");
        }
        lastStartInputViewMs = SystemClock.uptimeMillis();
    }

    @Override
    public void onWindowShown() {
        super.onWindowShown();
        boolean recentStartView = (SystemClock.uptimeMillis() - lastStartInputViewMs) < WINDOW_SHOWN_DEDUPE_MS;
        if (!recentStartView) {
            if (prefsDirty && keyboardView != null && prefs != null) {
                keyboardView.applyPrefs(prefs);
                applyInlineBarTheme();
                prefsDirty = false;
            }
            syncNavBarColor();
            if (clipboardStore != null && !isPrivateSession()) {
                clipboardStore.captureCurrent();
            }
            tryFlushPendingVoiceText();
        } else if (pendingExternalVoiceText != null) {
            tryFlushPendingVoiceText();
        }
    }

    @Override
    public void onWindowHidden() {
        swipeGeneration.incrementAndGet();
        volumeKeyConsumed[0] = false;
        volumeKeyConsumed[1] = false;
        clearInlineSuggestions();
        if (voiceController != null && voiceController.isListening()) {
            voiceController.stop(false);
        }
        clearVoiceComposing(getCurrentInputConnection());
        clearUndoAndSwipeState();
        resetSelfEditTracker();
        ctrlActive = false;
        altActive = false;
        if (keyboardView != null) {
            keyboardView.setModifiers(false, false);
        }
        super.onWindowHidden();
    }

    @Override
    public void onFinishInputView(boolean finishingInput) {
        swipeGeneration.incrementAndGet();
        volumeKeyConsumed[0] = false;
        volumeKeyConsumed[1] = false;
        if (finishingInput) {
            clearInlineSuggestions();
        }
        if (voiceController != null && voiceController.isListening()) {
            voiceController.stop(true);
        } else {
            clearVoiceComposing(getCurrentInputConnection());
        }
        clearUndoAndSwipeState();
        resetSelfEditTracker();
        ctrlActive = false;
        altActive = false;
        if (keyboardView != null) {
            keyboardView.setModifiers(false, false);
        }
        super.onFinishInputView(finishingInput);
    }

    @Override
    public void onFinishInput() {
        inputSessionId++;
        swipeGeneration.incrementAndGet();
        volumeKeyConsumed[0] = false;
        volumeKeyConsumed[1] = false;
        clearInlineSuggestions();
        if (voiceController != null && voiceController.isListening()) {
            voiceController.stop(false);
        }
        clearVoiceComposing(getCurrentInputConnection());
        clearUndoAndSwipeState();
        resetSelfEditTracker();
        lastParsedEditorInfo = null;
        lastSpaceMs = 0L;
        lastCommittedWord = "";
        ctrlActive = false;
        altActive = false;
        shiftFromAutoCaps = false;
        currentSelStart = -1;
        currentSelEnd = -1;
        imeActionId = EditorInfo.IME_ACTION_NONE;

        // Reset field-scoped privacy & context flags and restore clipboard/learning pause states
        isIncognitoField = false;
        isPasswordField = false;
        isTerminalField = false;
        isTerminalPackage = false;
        isConsoleField = false;
        isUrlOrEmail = false;
        alphaVariant = KeyboardLayouts.ALPHA_STANDARD;
        isNoSuggestionsField = false;
        isMultiLine = false;
        isCapCharactersField = false;
        currentPackageName = "";
        currentFieldId = 0;
        syncPrivacyState();
        if (memory != null) memory.endSession(); // ── A6: memory ──

        if (keyboardView != null) {
            keyboardView.setModifiers(false, false);
        }
        super.onFinishInput();
    }

    private void parseEditorInfo(EditorInfo info) {
        int inputType = info != null ? info.inputType : InputType.TYPE_NULL;
        int cls = inputType & InputType.TYPE_MASK_CLASS;
        int var = inputType & InputType.TYPE_MASK_VARIATION;
        int flags = inputType & InputType.TYPE_MASK_FLAGS;
        String pkg = info != null && info.packageName != null ? info.packageName : "";
        String pkgLow = pkg.toLowerCase(Locale.US);

        currentInputType = inputType;
        currentPackageName = pkg;
        currentFieldId = info != null ? info.fieldId : 0;

        isPasswordField = (cls == InputType.TYPE_CLASS_TEXT && (
                var == InputType.TYPE_TEXT_VARIATION_PASSWORD
                        || var == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
                        || var == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD))
                || (cls == InputType.TYPE_CLASS_NUMBER && var == InputType.TYPE_NUMBER_VARIATION_PASSWORD);

        isIncognitoField = info != null
                && (info.imeOptions & EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0;
        syncPrivacyState();

        boolean isEmailVar = cls == InputType.TYPE_CLASS_TEXT && (
                var == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                        || var == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS);
        boolean isUriVar = cls == InputType.TYPE_CLASS_TEXT
                && var == InputType.TYPE_TEXT_VARIATION_URI;
        isUrlOrEmail = isEmailVar || isUriVar;
        alphaVariant = isEmailVar ? KeyboardLayouts.ALPHA_EMAIL
                : (isUriVar ? KeyboardLayouts.ALPHA_URL : KeyboardLayouts.ALPHA_STANDARD);

        isTerminalPackage = TERMINAL_PACKAGES.contains(pkg)
                || pkgLow.contains("termux")
                || pkgLow.contains("terminal")
                || pkgLow.contains("ssh")
                || pkgLow.contains("neoterm")
                || pkgLow.contains("nhterm")
                || pkgLow.contains("tmux")
                || pkgLow.contains("xterm")
                || pkgLow.contains("putty");

        // Refined heuristic: avoid misclassifying games, Compose/Canvas views, or search bars as terminals
        boolean hasTextMetadata = info != null && (
                info.initialSelStart >= 0
                        || info.initialSelEnd >= 0
                        || !TextUtils.isEmpty(info.hintText)
                        || !TextUtils.isEmpty(info.actionLabel)
                        || ((info.imeOptions & EditorInfo.IME_MASK_ACTION) != EditorInfo.IME_ACTION_NONE
                        && (info.imeOptions & EditorInfo.IME_MASK_ACTION) != EditorInfo.IME_ACTION_UNSPECIFIED));
        boolean isRawRemoteTerminal = (inputType == InputType.TYPE_NULL)
                && !hasTextMetadata
                && !getPackageName().equals(pkg)
                && isLikelyRemoteOrConsolePackage(pkgLow);
        isTerminalField = isTerminalPackage || isRawRemoteTerminal;
        // Only trusted hosts: elsewhere this same shape can be a real password with "show" switched on
        boolean posesAsPassword = cls == InputType.TYPE_CLASS_TEXT
                && var == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                && (flags & InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) != 0
                && (isTerminalPackage || "dev.omalauncher".equals(pkg));
        isConsoleField = posesAsPassword || (isTerminalField && !isPasswordField);

        isMultiLine = cls == InputType.TYPE_CLASS_TEXT && (
                (flags & InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0
                        || (flags & InputType.TYPE_TEXT_FLAG_IME_MULTI_LINE) != 0);

        isCapCharactersField = cls == InputType.TYPE_CLASS_TEXT
                && (flags & InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS) != 0;

        isNoSuggestionsField = isPasswordField
                || cls == InputType.TYPE_CLASS_NUMBER
                || cls == InputType.TYPE_CLASS_PHONE
                || cls == InputType.TYPE_CLASS_DATETIME
                || (cls == InputType.TYPE_CLASS_TEXT && (
                (flags & InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) != 0
                        || var == InputType.TYPE_TEXT_VARIATION_FILTER));

        if (cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE) {
            currentInitialLayer = KeyboardLayouts.Layer.NUMPAD;
        } else if (cls == InputType.TYPE_CLASS_DATETIME) {
            currentInitialLayer = KeyboardLayouts.Layer.SYM1;
        } else {
            currentInitialLayer = KeyboardLayouts.Layer.ALPHA;
        }

        imeActionId = EditorInfo.IME_ACTION_NONE;
        currentActionLabel = "↵";
        if (info != null) {
            boolean noEnterAction = (info.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0;
            if (info.actionId != 0 && !noEnterAction) {
                imeActionId = info.actionId;
                if (info.actionLabel != null && info.actionLabel.length() > 0) {
                    String lbl = info.actionLabel.toString().trim().toUpperCase(Locale.US);
                    currentActionLabel = lbl.length() > 5 ? lbl.substring(0, 5) : lbl;
                } else {
                    currentActionLabel = "DONE";
                }
            } else {
                int action = info.imeOptions & EditorInfo.IME_MASK_ACTION;
                if (!noEnterAction && action != EditorInfo.IME_ACTION_NONE
                        && action != EditorInfo.IME_ACTION_UNSPECIFIED) {
                    imeActionId = action;
                    switch (action) {
                        case EditorInfo.IME_ACTION_GO: currentActionLabel = "GO"; break;
                        case EditorInfo.IME_ACTION_SEARCH: currentActionLabel = "SRCH"; break;
                        case EditorInfo.IME_ACTION_SEND: currentActionLabel = "SEND"; break;
                        case EditorInfo.IME_ACTION_NEXT: currentActionLabel = "NEXT"; break;
                        case EditorInfo.IME_ACTION_PREVIOUS: currentActionLabel = "PREV"; break;
                        case EditorInfo.IME_ACTION_DONE: currentActionLabel = "DONE"; break;
                        default: currentActionLabel = "↵"; break;
                    }
                }
            }
        }
    }

    private static boolean isLikelyRemoteOrConsolePackage(String pkgLow) {
        return pkgLow.contains("vnc")
                || pkgLow.contains("rdp")
                || pkgLow.contains("x11")
                || pkgLow.contains("xserver")
                || pkgLow.contains("xsdl")
                || pkgLow.contains("dosbox")
                || pkgLow.contains("qemu")
                || pkgLow.contains("limbo")
                || pkgLow.contains("linux");
    }

    private boolean shouldShowDevBar() {
        if (prefs == null) return false;
        return cachedDevBarDefault || (cachedAutoDevTermux && isTerminalPackage);
    }

    private void clearUndoAndSwipeState() {
        voiceTailIntact = false;
        lastSwipedTotalChars = 0;
        lastSwipedCommittedText = null;
        lastSwipedHadLeadingSpace = false;
        lastAutoTrailingSpace = false;
        lastAutoFixOriginal = null;
        lastAutoFixCommittedLen = 0;
        lastAutoFixCommittedText = null;
        lastAutoFixWasShortcut = false;
        undoCommitUptimeMs = 0L;
    }

    private void resetSelfEditTracker() {
        editToken++;
        lastHandledEditToken = editToken;
        pendingSelfEditCount = 0;
        predictedCursor = -1;
        selfEditRangeLo = -1;
        selfEditRangeHi = -1;
        lastSelfEditMs = 0L;
    }

    private void markSelfEdit(int deltaChars) {
        long now = SystemClock.uptimeMillis();
        if (pendingSelfEditCount == 0 || (now - lastSelfEditMs) > SELF_EDIT_ECHO_WINDOW_MS) {
            if (currentSelStart >= 0 && currentSelEnd >= 0) {
                int base = Math.min(currentSelStart, currentSelEnd);
                predictedCursor = Math.max(0, base + deltaChars);
                selfEditRangeLo = predictedCursor;
                selfEditRangeHi = predictedCursor;
            } else {
                predictedCursor = -1;
                selfEditRangeLo = -1;
                selfEditRangeHi = -1;
            }
            pendingSelfEditCount = 1;
        } else {
            if (predictedCursor >= 0) {
                predictedCursor = Math.max(0, predictedCursor + deltaChars);
                selfEditRangeLo = Math.min(selfEditRangeLo, predictedCursor);
                selfEditRangeHi = Math.max(selfEditRangeHi, predictedCursor);
            }
            pendingSelfEditCount++;
        }
        editToken++;
        lastSelfEditMs = now;
    }

    private void clearVoiceComposing(InputConnection ic) {
        if (voiceComposingActive) {
            voiceComposingActive = false;
            safeSetComposingText(ic, "", 1);
        }
    }

    private void finishVoiceComposingIfActive(InputConnection ic) {
        if (voiceComposingActive) {
            voiceComposingActive = false;
            safeFinishComposingText(ic);
        }
    }

    private void tryFlushPendingVoiceText() {
        if (destroyed) return;
        String txt = pendingExternalVoiceText;
        if (txt == null || txt.isEmpty()) return;
        if (SystemClock.uptimeMillis() - pendingExternalVoiceMs > EXTERNAL_VOICE_TTL_MS) {
            clearPendingExternalVoice();
            return;
        }
        InputConnection ic = getCurrentInputConnection();
        EditorInfo ei = getCurrentInputEditorInfo();
        if (ic == null || ei == null) return;
        // Do not flush into VoiceCaptureActivity's own dummy TYPE_NULL window while it finishes
        if (getPackageName().equals(ei.packageName) && ei.inputType == InputType.TYPE_NULL) {
            return;
        }
        // Strictly verify originating (packageName, fieldId) — fail closed on missing origin
        String originPkg = pendingExternalVoicePkg;
        int originFieldId = pendingExternalVoiceFieldId;
        String activePkg = ei.packageName != null ? ei.packageName : "";
        if (originPkg == null || originPkg.isEmpty()
                || !originPkg.equals(activePkg)
                || originFieldId != ei.fieldId) {
            clearPendingExternalVoice();
            return;
        }
        if (isVoiceBlocked()) {
            clearPendingExternalVoice();
            return;
        }
        clearPendingExternalVoice();
        onVoiceFinal(txt);
    }

    @Override
    public void onUpdateSelection(int oldSelStart, int oldSelEnd, int newSelStart, int newSelEnd,
                                  int candidatesStart, int candidatesEnd) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd);
        long now = SystemClock.uptimeMillis();
        currentSelStart = newSelStart;
        currentSelEnd = newSelEnd;

        boolean hasSelectionRange = (newSelStart != newSelEnd);
        boolean selectionChanged = (newSelStart != oldSelStart || newSelEnd != oldSelEnd);

        if (voiceComposingActive && candidatesStart == -1 && candidatesEnd == -1 && selectionChanged) {
            voiceComposingActive = false;
        }

        // Fast-path: skip redundant IPC + WordEngine passes for self-initiated edit echoes
        if (!hasSelectionRange
                && pendingSelfEditCount > 0
                && editToken != lastHandledEditToken
                && (now - lastSelfEditMs) <= SELF_EDIT_ECHO_WINDOW_MS
                && (predictedCursor < 0 || (newSelStart >= selfEditRangeLo && newSelStart <= selfEditRangeHi))) {
            pendingSelfEditCount--;
            if (predictedCursor >= 0 && newSelStart == predictedCursor) {
                pendingSelfEditCount = 0;
                predictedCursor = -1;
                lastHandledEditToken = editToken;
            } else if (pendingSelfEditCount <= 0) {
                pendingSelfEditCount = 0;
                predictedCursor = -1;
                lastHandledEditToken = editToken;
            }
            return;
        }

        // External cursor move, selection range, or out-of-window update: reset echo tracker
        pendingSelfEditCount = 0;
        predictedCursor = -1;
        lastHandledEditToken = editToken;

        InputConnection ic = getCurrentInputConnection();
        boolean outsideEchoWindow = undoCommitUptimeMs > 0L
                && (now - undoCommitUptimeMs) > UNDO_ECHO_WINDOW_MS;

        TextSnapshot snap = null;
        if (hasSelectionRange || (outsideEchoWindow && selectionChanged)) {
            // A console's cursor report describes a stand-in buffer, not a real move by the user
            boolean keepVoiceTail = voiceTailIntact && isConsoleField && !hasSelectionRange;
            clearUndoAndSwipeState();
            voiceTailIntact = keepVoiceTail;
            lastSpaceMs = 0L;
        } else if (ic != null && (lastAutoFixCommittedText != null
                || lastSwipedCommittedText != null
                || lastAutoTrailingSpace)) {
            snap = readTextSnapshot(ic, false);
            CharSequence before = snap != null ? snap.before : null;
            if (lastAutoFixCommittedText != null && !endsWithText(before, lastAutoFixCommittedText)) {
                lastAutoFixOriginal = null;
                lastAutoFixCommittedLen = 0;
                lastAutoFixCommittedText = null;
                lastAutoFixWasShortcut = false;
            }
            if (lastSwipedCommittedText != null && !endsWithText(before, lastSwipedCommittedText)) {
                lastSwipedTotalChars = 0;
                lastSwipedCommittedText = null;
                lastSwipedHadLeadingSpace = false;
            }
            if (lastAutoTrailingSpace && !endsWithText(before, " ")) {
                lastAutoTrailingSpace = false;
            }
        }

        if (keyboardView != null && !voiceComposingActive) {
            if (snap == null && ic != null) {
                snap = readTextSnapshot(ic, false);
            }
            CharSequence before = snap != null ? snap.before : null;
            int snapOffset = snap != null ? snap.offset : -1;
            updateAutoCapsWithBefore(ic, false, before, snapOffset);
            if (lastSwipedTotalChars == 0) {
                refreshSuggestionsWithBefore(ic, before);
            }
        }
    }

    @SuppressWarnings("deprecation")
    private void syncNavBarColor() {
        try {
            Dialog d = getWindow();
            if (d != null) {
                Window w = d.getWindow();
                if (w != null && prefs != null) {
                    RedlineTheme theme = prefs.getResolvedTheme(this);
                    w.setNavigationBarColor(theme.deckBg);
                    if (Build.VERSION.SDK_INT >= 29) {
                        w.setNavigationBarContrastEnforced(false);
                    }
                    // Adaptive WCAG relative luminance: crisp dark nav icons on light themes
                    boolean lightNav = RedlineTheme.relativeLuminance(theme.deckBg) > 0.45;
                    if (Build.VERSION.SDK_INT >= 30) {
                        WindowInsetsController wic = w.getInsetsController();
                        if (wic != null) {
                            wic.setSystemBarsAppearance(
                                    lightNav ? WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS : 0,
                                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
                        }
                    } else {
                        View decor = w.getDecorView();
                        if (decor != null) {
                            int vis = decor.getSystemUiVisibility();
                            if (lightNav) {
                                vis |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                            } else {
                                vis &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                            }
                            decor.setSystemUiVisibility(vis);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
    }

    // ===================== SWIPE / GLIDE DECODING =====================

    @Override
    public void onKeyGeometryChanged(float[] centersX, float[] centersY, float keyWidth) {
        if (swipeDecoder != null) {
            swipeDecoder.updateKeyGeometry(centersX, centersY, keyWidth);
        }
        if (wordEngine != null) {
            wordEngine.updateKeyGeometry(centersX, centersY, keyWidth);
        }
    }

    @Override
    public void onSwipePreview(float[] xs, float[] ys, int count, float keyWidth, int shiftSnapshot) {
        if (destroyed || swipeDecoder == null || wordEngine == null || keyboardView == null
                || xs == null || ys == null || isPasswordField || isNoSuggestionsField || !cachedSuggestionsEnabled) {
            return;
        }
        int safeCount = Math.min(count, Math.min(xs.length, ys.length));
        if (safeCount < 4) return;

        final float[] xsCopy = Arrays.copyOf(xs, safeCount);
        final float[] ysCopy = Arrays.copyOf(ys, safeCount);
        final long commitGen = swipeGeneration.get();
        final long previewGen = swipePreviewGeneration.incrementAndGet();
        final int fieldSession = inputSessionId;
        final boolean privSession = isPrivateSession();
        final String prevWordCtx = privSession ? "" : lastCommittedWord;
        final SwipeDecoder decoderRef = swipeDecoder;
        final WordEngine engineRef = wordEngine;
        final ExecutorService exec = swipeExecutor;
        if (exec == null || exec.isShutdown()) return;

        try {
            exec.execute(() -> {
                if (destroyed || swipeGeneration.get() != commitGen || swipePreviewGeneration.get() != previewGen) {
                    return;
                }
                Map<String, Integer> boost = privSession
                        ? Collections.emptyMap()
                        : engineRef.getUserBoostSnapshot();
                List<String> rawCandidates = decoderRef.decodePreview(
                        xsCopy, ysCopy, safeCount, keyWidth,
                        boost, prevWordCtx, privSession ? null : engineRef);
                if (destroyed || swipeGeneration.get() != commitGen
                        || swipePreviewGeneration.get() != previewGen
                        || rawCandidates == null || rawCandidates.isEmpty()) {
                    return;
                }
                List<String> formatted = formatSwipeCandidates(rawCandidates, shiftSnapshot, privSession);
                mainHandler.post(() -> {
                    if (destroyed || swipeGeneration.get() != commitGen
                            || swipePreviewGeneration.get() != previewGen
                            || inputSessionId != fieldSession || keyboardView == null) {
                        return;
                    }
                    keyboardView.setSuggestions(formatted, null);
                });
            });
        } catch (RejectedExecutionException ignored) {}
    }

    @Override
    public void onSwipeGesture(float[] xs, float[] ys, int count, float keyWidth, int shiftSnapshot) {
        if (destroyed || swipeDecoder == null || wordEngine == null || xs == null || ys == null) return;
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;

        int safeCount = Math.min(count, Math.min(xs.length, ys.length));
        if (safeCount < 2) return;

        finishVoiceComposingIfActive(ic);
        if (soundEngine != null) soundEngine.playKey(KeySpec.CODE_SPACE);

        // Snapshot stroke arrays before dispatching off-UI (RedlineKeyboardView reuses its buffers)
        final float[] xsCopy = Arrays.copyOf(xs, safeCount);
        final float[] ysCopy = Arrays.copyOf(ys, safeCount);
        final long gen = swipeGeneration.incrementAndGet();
        swipePreviewGeneration.incrementAndGet();
        final int fieldSession = inputSessionId;
        final boolean privSession = isPrivateSession();
        final String prevWordCtx = privSession ? "" : lastCommittedWord;
        final SwipeDecoder decoderRef = swipeDecoder;
        final WordEngine engineRef = wordEngine;
        final ExecutorService exec = swipeExecutor;
        if (exec == null || exec.isShutdown()) return;

        try {
            exec.execute(() -> {
                if (destroyed || swipeGeneration.get() != gen) return;
                Map<String, Integer> boost = privSession
                        ? Collections.emptyMap()
                        : engineRef.getUserBoostSnapshot();
                List<String> rawCandidates = decoderRef.decode(
                        xsCopy, ysCopy, safeCount, keyWidth,
                        boost, prevWordCtx, privSession ? null : engineRef);
                if (destroyed || swipeGeneration.get() != gen
                        || rawCandidates == null || rawCandidates.isEmpty()) {
                    return;
                }
                mainHandler.post(() -> {
                    if (destroyed || swipeGeneration.get() != gen || inputSessionId != fieldSession) {
                        return;
                    }
                    commitSwipeCandidates(rawCandidates, shiftSnapshot);
                });
            });
        } catch (RejectedExecutionException ignored) {}
    }

    private List<String> formatSwipeCandidates(List<String> rawCandidates, int shiftSnapshot, boolean privSession) {
        List<String> formatted = new ArrayList<>(rawCandidates.size());
        for (String w : rawCandidates) {
            String out = applyShiftCase(w, shiftSnapshot);
            if (!privSession && shiftSnapshot == RedlineKeyboardView.SHIFT_OFF && memory != null && w != null) {
                String surf = memory.preferredSurface(w.toLowerCase(Locale.ROOT), true);
                if (surf != null && surf.equalsIgnoreCase(w)) out = surf;
            }
            formatted.add(out);
        }
        return formatted;
    }

    private void commitSwipeCandidates(List<String> rawCandidates, int shiftSnapshot) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null || rawCandidates == null || rawCandidates.isEmpty()) return;

        List<String> formatted = formatSwipeCandidates(rawCandidates, shiftSnapshot, isPrivateSession());

        String best = formatted.get(0);
        boolean allowAutoSpacing = !isPasswordField && !isUrlOrEmail && !isTerminalField;
        TextSnapshot snap = allowAutoSpacing ? readTextSnapshot(ic, false) : null;
        boolean needLeadSpace = allowAutoSpacing
                && shouldInsertLeadingSpaceFrom(snap != null ? snap.before : null);
        boolean addTrailSpace = allowAutoSpacing;
        String toCommit = (needLeadSpace ? " " : "") + best + (addTrailSpace ? " " : "");
        if (!safeCommitText(ic, toCommit, 1)) return;
        markSelfEdit(toCommit.length());

        clearUndoAndSwipeState();
        lastSwipedTotalChars = toCommit.length();
        lastSwipedCommittedText = toCommit;
        lastSwipedHadLeadingSpace = needLeadSpace;
        lastAutoTrailingSpace = addTrailSpace;
        lastSwipedShiftState = shiftSnapshot;
        undoCommitUptimeMs = SystemClock.uptimeMillis();
        lastSpaceMs = 0L;

        if (!isPrivateSession() && !isTerminalField && !isNoSuggestionsField && wordEngine != null) {
            wordEngine.learnWord(rawCandidates.get(0));
            if (!lastCommittedWord.isEmpty()) {
                wordEngine.learnBigram(lastCommittedWord, rawCandidates.get(0));
            }
            lastCommittedWord = rawCandidates.get(0);
        }
        memoryLearn(snap != null ? snap.before : null, best); // ── A6: memory ──

        resetOneShotShift();

        if (keyboardView != null) {
            if (isPasswordField || isNoSuggestionsField || !cachedSuggestionsEnabled) {
                keyboardView.setSuggestions(Collections.emptyList(), null);
            } else {
                keyboardView.setSuggestions(formatted, null);
            }
        }
    }

    private static boolean shouldInsertLeadingSpaceFrom(CharSequence before) {
        if (before == null || before.length() == 0) return false;
        char last = before.charAt(before.length() - 1);
        return Character.isLetterOrDigit(last)
                || last == '.' || last == ',' || last == '!' || last == '?'
                || last == ';' || last == ':' || last == ')' || last == ']' || last == '"';
    }

    private static String applyShiftCase(String word, int shift) {
        if (word == null || word.isEmpty()) return "";
        if (shift == RedlineKeyboardView.SHIFT_LOCK) {
            return word.toUpperCase(Locale.US);
        }
        if (shift == RedlineKeyboardView.SHIFT_ONCE || "i".equals(word) || word.startsWith("i'")) {
            return Character.toUpperCase(word.charAt(0)) + word.substring(1);
        }
        return word;
    }

    // ===================== AI VOICE CALLBACKS =====================

    @Override
    public void onVoiceToggle() {
        if (isVoiceBlocked()) {
            if (voiceController != null && voiceController.isListening()) {
                voiceController.stop(false);
            }
            if (keyboardView != null) {
                keyboardView.showTransientBanner("VOICE DISABLED IN PASSWORDS");
            }
            return;
        }
        if (voiceController != null) {
            voiceController.toggle();
        }
    }

    @Override
    public void onVoiceStateChanged(boolean listening, String statusText) {
        if (!listening && voiceComposingActive) {
            clearVoiceComposing(getCurrentInputConnection());
        }
        if (keyboardView != null) {
            keyboardView.setVoiceState(listening, statusText);
        }
    }

    @Override
    public void onVoiceRms(float normalizedLevel) {
        if (keyboardView != null) {
            keyboardView.setVoiceRms(normalizedLevel);
        }
    }

    @Override
    public void onVoicePartial(String partialText) {
        if (keyboardView != null) {
            keyboardView.setVoicePartial(partialText);
        }
        InputConnection ic = getCurrentInputConnection();
        if (ic != null && partialText != null && !partialText.isEmpty() && !isTerminalField && !isPasswordField) {
            if (!voiceComposingActive) {
                TextSnapshot snap = readTextSnapshot(ic, false);
                voiceComposingNeedSpace = shouldInsertLeadingSpaceFrom(snap != null ? snap.before : null);
                voiceComposingActive = true;
            }
            safeSetComposingText(ic, (voiceComposingNeedSpace ? " " : "") + partialText, 1);
        }
    }

    @Override
    public void onVoiceFinal(String formattedText) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null || formattedText == null || formattedText.isEmpty()) return;
        if (isVoiceBlocked()) {
            clearVoiceComposing(ic);
            return;
        }

        // Dedupe guard against duplicate OEM recognizer callbacks within 700ms
        long now = SystemClock.uptimeMillis();
        if (formattedText.equals(lastVoiceFinalText) && (now - lastVoiceFinalMs) < 700L) {
            clearVoiceComposing(ic);
            return;
        }
        lastVoiceFinalText = formattedText;
        lastVoiceFinalMs = now;
        if (VoiceEngines.endsWithScratch(formattedText)) {
            // "...never mind, scratch that" in one breath: nothing was committed yet, so drop the phrase
            clearVoiceComposing(ic);
            if (keyboardView != null) keyboardView.showTransientBanner("SCRATCHED");
            return;
        }
        if (VoiceEngines.isScratch(formattedText)) {
            boolean done = scratchLastDictation(ic);
            if (keyboardView != null) keyboardView.showTransientBanner(done ? "SCRATCHED" : "CAN'T SCRATCH THAT");
            return;
        }

        swipeGeneration.incrementAndGet();
        String out = formattedText;
        if (shiftState == RedlineKeyboardView.SHIFT_LOCK) {
            out = out.toUpperCase(Locale.US);
        } else if (shiftState == RedlineKeyboardView.SHIFT_ONCE && Character.isLetter(out.charAt(0))) {
            out = Character.toUpperCase(out.charAt(0)) + out.substring(1);
        }

        boolean allowAutoSpace = !isTerminalField && !isUrlOrEmail && !isPasswordField;
        boolean needSpace;
        if (voiceComposingActive) {
            needSpace = voiceComposingNeedSpace;
        } else if (allowAutoSpace
                && !out.startsWith(".") && !out.startsWith(",")
                && !out.startsWith("!") && !out.startsWith("?")
                && !out.startsWith(";") && !out.startsWith(":")) {
            TextSnapshot snap = readTextSnapshot(ic, false);
            needSpace = shouldInsertLeadingSpaceFrom(snap != null ? snap.before : null);
        } else {
            needSpace = false;
        }

        // commitText cleanly replaces active composing text ONCE with zero duplication
        voiceComposingActive = false;
        // Consoles rarely report the text before the cursor, so a trailing space keeps phrases apart
        boolean addTrail = (allowAutoSpace || isConsoleField) && !out.endsWith("\n") && !out.endsWith(" ");
        String committed = (needSpace ? " " : "") + out + (addTrail ? " " : "");
        if (!safeCommitText(ic, committed, 1)) return;
        markSelfEdit(committed.length());
        // In a console, older entries are only reachable while the text after them is all dictation
        if (isConsoleField && !voiceTailIntact) voiceHistory.clear();
        voiceHistory.addLast(committed);
        if (voiceHistory.size() > MAX_VOICE_HISTORY) voiceHistory.pollFirst();

        clearUndoAndSwipeState();
        voiceTailIntact = true;
        lastAutoTrailingSpace = addTrail;
        undoCommitUptimeMs = now;
        lastSpaceMs = 0L;

        resetOneShotShift();
        TextSnapshot afterSnap = readTextSnapshot(ic, false);
        CharSequence afterBefore = afterSnap != null ? afterSnap.before : null;
        int snapOffset = afterSnap != null ? afterSnap.offset : -1;
        updateAutoCapsWithBefore(ic, false, afterBefore, snapOffset);
        refreshSuggestionsWithBefore(ic, afterBefore);
    }

    /** Removes the last dictation. False when it can't be sure that text is still before the cursor. */
    private boolean scratchLastDictation(InputConnection ic) {
        clearVoiceComposing(ic);
        String last = voiceHistory.peekLast();
        if (last == null) return false;
        if (isConsoleField) {
            // Consoles don't report their text, so rely on nothing having been typed since.
            // A line break may have run a command already, and that can't be backspaced.
            if (!voiceTailIntact || last.indexOf('\n') >= 0 || last.length() > MAX_CONSOLE_SCRATCH) return false;
            int taps = VoiceEngines.countCharacters(last);
            voiceHistory.pollLast();
            for (int i = 0; i < taps; i++) sendHardwareKey(ic, KeyEvent.KEYCODE_DEL, 0);
            return true;
        }
        CharSequence before = ic.getTextBeforeCursor(last.length(), 0);
        if (before == null || !last.contentEquals(before)) return false;
        if (!ic.deleteSurroundingText(last.length(), 0)) return false;
        voiceHistory.pollLast();
        lastAutoTrailingSpace = false;
        return true;
    }

    @Override
    public void onVoicePermissionNeeded() {
        if (keyboardView != null) {
            keyboardView.showTransientBanner("GRANT MIC ACCESS...");
        }
        launchVoiceCaptureActivity();
    }

    @Override
    public void onVoiceNeedForegroundFallback() {
        clearVoiceComposing(getCurrentInputConnection());
        launchVoiceCaptureActivity();
    }

    private void launchVoiceCaptureActivity() {
        if (isVoiceBlocked()) return;
        String originPkg = currentPackageName;
        int originFieldId = currentFieldId;
        if (originPkg == null || originPkg.isEmpty()) {
            EditorInfo ei = getCurrentInputEditorInfo();
            if (ei != null && ei.packageName != null) {
                originPkg = ei.packageName;
                originFieldId = ei.fieldId;
            }
        }
        externalVoiceOriginPkg = originPkg;
        externalVoiceOriginFieldId = originFieldId;
        try {
            Intent i = new Intent(this, VoiceCaptureActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            if (originPkg != null && !originPkg.isEmpty()) {
                i.putExtra(VoiceCaptureActivity.EXTRA_ORIGIN_PKG, originPkg);
                i.putExtra(VoiceCaptureActivity.EXTRA_ORIGIN_FIELD_ID, originFieldId);
            }
            startActivity(i);
        } catch (Throwable ignored) {}
    }

    @Override
    public void onVoiceError(String message) {
        clearVoiceComposing(getCurrentInputConnection());
        if (keyboardView != null && message != null) {
            keyboardView.showTransientBanner(message.toUpperCase(Locale.US));
        }
    }

    // ===================== KEY EVENTS =====================

    // ---- Hardware volume keys -> keyboard actions (customisable in Settings ▸ Volume keys) ----
    private static final KeySpec VOL_SPACE = KeySpec.special(KeySpec.CODE_SPACE, " ", null, 1f, true);
    private static final KeySpec VOL_ENTER = KeySpec.special(KeySpec.CODE_ENTER, "⏎", null, 1f, false);
    private static final KeySpec VOL_TAB = KeySpec.special(KeySpec.CODE_TAB, "TAB", null, 1f, false);
    private final boolean[] volumeKeyConsumed = new boolean[2];

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        int slot = volumeSlot(keyCode);
        if (slot >= 0 && prefs != null && keyboardView != null && isInputViewShown()) {
            int action = slot == 0 ? cachedVolDownAction : cachedVolUpAction;
            if (action != 0) {
                if (event.getRepeatCount() == 0 || (cachedVolRepeat && action != 7)) {
                    performVolumeAction(action);
                }
                volumeKeyConsumed[slot] = true;
                return true;
            }
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        int slot = volumeSlot(keyCode);
        if (slot >= 0 && volumeKeyConsumed[slot]) {
            volumeKeyConsumed[slot] = false;
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }

    private static int volumeSlot(int keyCode) {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) return 0;
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) return 1;
        return -1;
    }

    private void performVolumeAction(int action) {
        switch (action) {
            case 1: onKeyPress(VOL_SPACE, false); break;
            case 2: onDeleteChar(); break;
            case 3: onKeyPress(VOL_ENTER, false); break;
            case 4: onCursorMove(-1); break;
            case 5: onCursorMove(1); break;
            case 6: onKeyPress(VOL_TAB, false); break;
            case 7: onShiftToggle(); break;
            default: return;
        }
        onHaptic(true);
    }

    @Override
    public void onKeyPress(KeySpec key, boolean shifted) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null || key == null) return;

        swipeGeneration.incrementAndGet();
        finishVoiceComposingIfActive(ic);
        if (soundEngine != null) soundEngine.playKey(key.code);
        lastSwipedTotalChars = 0;
        lastSwipedCommittedText = null;
        lastSwipedHadLeadingSpace = false;

        switch (key.code) {
            case KeySpec.CODE_ESC:
                sendHardwareKey(ic, KeyEvent.KEYCODE_ESCAPE, currentMeta());
                clearOneShotMods();
                return;
            case KeySpec.CODE_CTRL_C:
                clearUndoAndSwipeState();
                sendHardwareKey(ic, KeyEvent.KEYCODE_C, KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_LEFT_ON);
                clearOneShotMods();
                return;
            case KeySpec.CODE_TAB:
                sendHardwareKey(ic, KeyEvent.KEYCODE_TAB, currentMeta());
                clearOneShotMods();
                return;
            case KeySpec.CODE_SHIFT_TAB:
                clearUndoAndSwipeState();
                sendHardwareKey(ic, KeyEvent.KEYCODE_TAB,
                        KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON | currentMeta());
                clearOneShotMods();
                return;
            case KeySpec.CODE_LEFT:
                clearUndoAndSwipeState();
                sendHardwareKey(ic, KeyEvent.KEYCODE_DPAD_LEFT, currentMeta());
                return;
            case KeySpec.CODE_RIGHT:
                clearUndoAndSwipeState();
                sendHardwareKey(ic, KeyEvent.KEYCODE_DPAD_RIGHT, currentMeta());
                return;
            case KeySpec.CODE_WORD_LEFT:
                clearUndoAndSwipeState();
                sendHardwareKey(ic, KeyEvent.KEYCODE_DPAD_LEFT,
                        KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_LEFT_ON | currentMeta());
                clearOneShotMods();
                return;
            case KeySpec.CODE_WORD_RIGHT:
                clearUndoAndSwipeState();
                sendHardwareKey(ic, KeyEvent.KEYCODE_DPAD_RIGHT,
                        KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_LEFT_ON | currentMeta());
                clearOneShotMods();
                return;
            case KeySpec.CODE_UP:
                clearUndoAndSwipeState();
                sendHardwareKey(ic, KeyEvent.KEYCODE_DPAD_UP, currentMeta());
                return;
            case KeySpec.CODE_DOWN:
                clearUndoAndSwipeState();
                sendHardwareKey(ic, KeyEvent.KEYCODE_DPAD_DOWN, currentMeta());
                return;
            case KeySpec.CODE_HOME:
                clearUndoAndSwipeState();
                sendHardwareKey(ic, KeyEvent.KEYCODE_MOVE_HOME, currentMeta());
                return;
            case KeySpec.CODE_END:
                clearUndoAndSwipeState();
                sendHardwareKey(ic, KeyEvent.KEYCODE_MOVE_END, currentMeta());
                return;
            case KeySpec.CODE_PAGE_UP:
                clearUndoAndSwipeState();
                sendHardwareKey(ic, KeyEvent.KEYCODE_PAGE_UP, currentMeta());
                clearOneShotMods();
                return;
            case KeySpec.CODE_PAGE_DOWN:
                clearUndoAndSwipeState();
                sendHardwareKey(ic, KeyEvent.KEYCODE_PAGE_DOWN, currentMeta());
                clearOneShotMods();
                return;
            case KeySpec.CODE_PASTE:
                handlePaste(ic);
                return;
            case KeySpec.CODE_COPY:
                if (!isPasswordField) {
                    safePerformContextMenuAction(ic, android.R.id.copy);
                }
                return;
            case KeySpec.CODE_SELECT_ALL:
                safePerformContextMenuAction(ic, android.R.id.selectAll);
                return;
            case KeySpec.CODE_ENTER:
                handleEnter(ic);
                return;
            case KeySpec.CODE_SPACE:
                if (ctrlActive || altActive) {
                    sendHardwareKey(ic, KeyEvent.KEYCODE_SPACE, currentMeta());
                    clearOneShotMods();
                    return;
                }
                handleSpace(ic);
                return;
        }

        if (ctrlActive || altActive) {
            if (sendModifiedChar(ic, key.code)) {
                clearOneShotMods();
                clearUndoAndSwipeState();
                return;
            }
        }

        String out = key.label != null ? key.label : "";
        if (out.isEmpty()) return;
        if (key.isLetter() && shifted) {
            out = out.toUpperCase(Locale.US);
        }

        if (out.length() == 1 && isSentenceOrClausePunct(out.charAt(0))) {
            handlePunctuation(ic, out);
            return;
        }

        clearUndoAndSwipeState();
        if (!safeCommitText(ic, out, 1)) return;
        markSelfEdit(out.length());
        lastSpaceMs = 0L;

        if (isCapCharactersField && cachedAutoCapsEnabled
                && !isPasswordField && !isTerminalField && !isUrlOrEmail && !isNoSuggestionsField) {
            if (shiftState == RedlineKeyboardView.SHIFT_OFF) {
                shiftState = RedlineKeyboardView.SHIFT_ONCE;
                shiftFromAutoCaps = true;
                if (keyboardView != null) keyboardView.setShiftState(shiftState);
            }
        } else {
            resetOneShotShift();
        }
        TextSnapshot snap = readTextSnapshot(ic, false);
        refreshSuggestionsWithBefore(ic, snap != null ? snap.before : null);
    }

    private void handlePaste(InputConnection ic) {
        clearUndoAndSwipeState();
        boolean pasted = safePerformContextMenuAction(ic, android.R.id.paste);
        if (!pasted && clipboardStore != null) {
            String latest = clipboardStore.getLatestText();
            if (latest != null && !latest.isEmpty()) {
                pasted = safeCommitText(ic, latest, 1);
            }
        }
        if (!pasted) {
            pasteSystemText(ic);
        }
        lastSpaceMs = 0L;
        TextSnapshot snap = readTextSnapshot(ic, false);
        CharSequence before = snap != null ? snap.before : null;
        int snapOffset = snap != null ? snap.offset : -1;
        updateAutoCapsWithBefore(ic, false, before, snapOffset);
        refreshSuggestionsWithBefore(ic, before);
    }

    private static boolean isSentenceOrClausePunct(char c) {
        return c == '.' || c == ',' || c == '!' || c == '?' || c == ';' || c == ':';
    }

    private void handlePunctuation(InputConnection ic, String punct) {
        TextSnapshot snap = readTextSnapshot(ic, false);
        CharSequence before = snap != null ? snap.before : null;
        int snapOffset = snap != null ? snap.offset : -1;

        // Absorb verified auto-trailing space from swipe / suggestion / voice so "hello " + "." -> "hello. "
        if (lastAutoTrailingSpace && !isTerminalField && !isUrlOrEmail && !isPasswordField
                && canAbsorbTrailingSpaceFrom(before)) {
            safeBeginBatchEdit(ic);
            try {
                safeDeleteSurroundingText(ic, 1, 0);
                safeCommitText(ic, punct + " ", 1);
            } finally {
                safeEndBatchEdit(ic);
            }
            markSelfEdit(punct.length());
            clearUndoAndSwipeState();
            lastSpaceMs = 0L;
            resetOneShotShift();
            CharSequence afterBefore = replaceSuffix(before, 1, punct + " ", snapOffset);
            updateAutoCapsWithBefore(ic, false, afterBefore, snapOffset);
            refreshSuggestionsWithBefore(ic, afterBefore);
            return;
        }

        lastAutoTrailingSpace = false;
        AutoCorrectResult ac;
        safeBeginBatchEdit(ic);
        try {
            ac = maybeAutoCorrectCurrentWord(ic, punct, before);
            safeCommitText(ic, punct, 1);
        } finally {
            safeEndBatchEdit(ic);
        }
        markSelfEdit(ac.deltaChars + punct.length());
        lastSpaceMs = 0L;
        resetOneShotShift();
        CharSequence afterBefore = replaceSuffix(ac.beforeAfterFix, 0, punct, snapOffset);
        updateAutoCapsWithBefore(ic, false, afterBefore, snapOffset);
        refreshSuggestionsWithBefore(ic, afterBefore);
    }

    private static boolean canAbsorbTrailingSpaceFrom(CharSequence before) {
        return before != null && before.length() >= 2
                && before.charAt(before.length() - 1) == ' '
                && !Character.isWhitespace(before.charAt(before.length() - 2));
    }

    private void resetOneShotShift() {
        if (shiftState == RedlineKeyboardView.SHIFT_ONCE) {
            shiftState = RedlineKeyboardView.SHIFT_OFF;
            shiftFromAutoCaps = false;
            if (keyboardView != null) keyboardView.setShiftState(shiftState);
        }
    }

    @Override
    public void onCommitText(String text) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null || text == null || text.isEmpty()) return;

        swipeGeneration.incrementAndGet();
        finishVoiceComposingIfActive(ic);
        if (soundEngine != null) soundEngine.playKey(KeySpec.CODE_SPACE);

        if ((ctrlActive || altActive) && text.length() == 1) {
            if (sendModifiedChar(ic, text.charAt(0))) {
                clearOneShotMods();
                clearUndoAndSwipeState();
                return;
            }
        }

        if (text.length() == 1 && isSentenceOrClausePunct(text.charAt(0))) {
            handlePunctuation(ic, text);
            return;
        }

        clearUndoAndSwipeState();
        if (!safeCommitText(ic, text, 1)) return;
        markSelfEdit(text.length());
        lastSpaceMs = 0L;
        resetOneShotShift();
        TextSnapshot snap = readTextSnapshot(ic, false);
        CharSequence before = snap != null ? snap.before : null;
        int snapOffset = snap != null ? snap.offset : -1;
        updateAutoCapsWithBefore(ic, false, before, snapOffset);
        refreshSuggestionsWithBefore(ic, before);
    }

    @Override
    public void onWritingKey(String before, String after) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        String safeBefore = before != null ? before : "";
        String safeAfter = after != null ? after : "";
        if (safeBefore.isEmpty() && safeAfter.isEmpty()) return;

        swipeGeneration.incrementAndGet();
        finishVoiceComposingIfActive(ic);
        clearUndoAndSwipeState();
        clearOneShotMods();
        lastSpaceMs = 0L;
        if (soundEngine != null) soundEngine.playKey(0);

        if (safeAfter.isEmpty()) {
            if (!safeCommitText(ic, safeBefore, 1)) return;
            markSelfEdit(safeBefore.length());
        } else {
            TextSnapshot snap = readTextSnapshot(ic, true);
            CharSequence selected = snap != null ? snap.selected : null;
            String selStr = selected != null ? selected.toString() : "";
            // Commit the suffix with the cursor before it, then fill in the prefix and selection.
            safeBeginBatchEdit(ic);
            try {
                if (safeCommitText(ic, safeAfter, 0)) {
                    safeCommitText(ic, safeBefore + selStr, 1);
                }
            } finally {
                safeEndBatchEdit(ic);
            }
            markSelfEdit(safeBefore.length() + selStr.length());
        }
        resetOneShotShift();
        TextSnapshot afterSnap = readTextSnapshot(ic, false);
        CharSequence afterBefore = afterSnap != null ? afterSnap.before : null;
        int snapOffset = afterSnap != null ? afterSnap.offset : -1;
        updateAutoCapsWithBefore(ic, false, afterBefore, snapOffset);
        refreshSuggestionsWithBefore(ic, afterBefore);
    }

    @Override
    public void onOutdent() {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;

        swipeGeneration.incrementAndGet();
        finishVoiceComposingIfActive(ic);
        clearUndoAndSwipeState();
        clearOneShotMods();
        lastSpaceMs = 0L;
        if (soundEngine != null) soundEngine.playKey(KeySpec.CODE_TAB);

        CharSequence before = null;
        try {
            before = ic.getTextBeforeCursor(512, 0);
        } catch (Throwable ignored) {}

        if (before != null && before.length() > 0) {
            int len = before.length();
            int lastNl = -1;
            for (int i = len - 1; i >= 0; i--) {
                if (before.charAt(i) == '\n') {
                    lastNl = i;
                    break;
                }
            }
            if (lastNl >= 0 || len < 512) {
                int lineStart = lastNl + 1;
                int lineBeforeLen = len - lineStart;
                if (lineBeforeLen > 0) {
                    int removeCount = 0;
                    char first = before.charAt(lineStart);
                    if (first == '\t') {
                        removeCount = 1;
                    } else if (first == ' ') {
                        int maxSpaces = Math.min(4, lineBeforeLen);
                        while (removeCount < maxSpaces && before.charAt(lineStart + removeCount) == ' ') {
                            removeCount++;
                        }
                    }
                    if (removeCount > 0) {
                        if (removeCount == lineBeforeLen) {
                            if (safeDeleteSurroundingText(ic, removeCount, 0)) {
                                markSelfEdit(-removeCount);
                            }
                        } else {
                            String rest = before.subSequence(lineStart + removeCount, len).toString();
                            safeBeginBatchEdit(ic);
                            try {
                                if (safeDeleteSurroundingText(ic, lineBeforeLen, 0)) {
                                    safeCommitText(ic, rest, 1);
                                }
                            } finally {
                                safeEndBatchEdit(ic);
                            }
                            markSelfEdit(-removeCount);
                        }
                        resetOneShotShift();
                        TextSnapshot afterSnap = readTextSnapshot(ic, false);
                        CharSequence afterBefore = afterSnap != null ? afterSnap.before : null;
                        int snapOffset = afterSnap != null ? afterSnap.offset : -1;
                        updateAutoCapsWithBefore(ic, false, afterBefore, snapOffset);
                        refreshSuggestionsWithBefore(ic, afterBefore);
                        return;
                    }
                }
            }
        }

        // Terminal fallback: send Shift+Tab when cursor has no readable leading spaces
        if (isTerminalField) {
            sendHardwareKey(ic, KeyEvent.KEYCODE_TAB, KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON);
        }
    }

    @Override
    public void onDeleteChar() {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        if (soundEngine != null) soundEngine.playKey(KeySpec.CODE_DELETE);
        deleteChar(ic, true);
    }

    private void deleteChar(InputConnection ic, boolean useDevModifiers) {
        swipeGeneration.incrementAndGet();
        lastSpaceMs = 0L;

        if (voiceComposingActive) {
            clearVoiceComposing(ic);
            return;
        }

        if (useDevModifiers && (ctrlActive || altActive)) {
            sendHardwareKey(ic, KeyEvent.KEYCODE_DEL, currentMeta());
            clearOneShotMods();
            clearUndoAndSwipeState();
            return;
        }

        if (isTerminalField) {
            clearUndoAndSwipeState();
            sendHardwareKey(ic, KeyEvent.KEYCODE_DEL, useDevModifiers ? currentMeta() : 0);
            return;
        }

        // Single-IPC snapshot fetches both active selection and up to 48 chars before cursor
        TextSnapshot snap = readTextSnapshot(ic, true);
        CharSequence selected = snap != null ? snap.selected : null;
        CharSequence before = snap != null ? snap.before : null;
        int snapOffset = snap != null ? snap.offset : -1;

        // If user has an active selection range, delete the selection cleanly (never trigger undo)
        if (selected != null && selected.length() > 0) {
            clearUndoAndSwipeState();
            safeCommitText(ic, "", 1);
            markSelfEdit(0);
            updateAutoCapsWithBefore(ic, false, before, snapOffset);
            refreshSuggestionsWithBefore(ic, before);
            return;
        }
        if (selected == null && currentSelStart >= 0 && currentSelEnd >= 0
                && currentSelStart != currentSelEnd) {
            clearUndoAndSwipeState();
            sendHardwareKey(ic, KeyEvent.KEYCODE_DEL, 0);
            return;
        }

        // 1-tap Backspace undo of last AI auto-correction / shortcut (strictly verified!)
        if (lastAutoFixOriginal != null && lastAutoFixCommittedLen > 0
                && lastAutoFixCommittedText != null
                && endsWithText(before, lastAutoFixCommittedText)) {
            String restore = lastAutoFixOriginal;
            int delLen = lastAutoFixCommittedLen;
            boolean wasShortcut = lastAutoFixWasShortcut;
            String rejectedFix = lastAutoFixCommittedText; // ── A6: memory ──
            clearUndoAndSwipeState();

            safeBeginBatchEdit(ic);
            try {
                safeDeleteSurroundingText(ic, delLen, 0);
                safeCommitText(ic, restore, 1);
            } finally {
                safeEndBatchEdit(ic);
            }
            markSelfEdit(restore.length() - delLen);
            if (!wasShortcut && !isPrivateSession() && !isNoSuggestionsField && wordEngine != null) {
                wordEngine.learnWord(restore);
            }
            if (!wasShortcut && memory != null && rejectedFix != null // ── A6: memory ──
                    && !isPrivateSession() && !isTerminalField && !isNoSuggestionsField) {
                memory.rejectCorrection(restore, rejectedFix.trim());
            }
            CharSequence afterBefore = replaceSuffix(before, delLen, restore, snapOffset);
            updateAutoCapsWithBefore(ic, false, afterBefore, snapOffset);
            refreshSuggestionsWithBefore(ic, afterBefore);
            return;
        }

        // 1-tap undo of entire last swiped word (strictly verified!)
        if (lastSwipedTotalChars > 0
                && lastSwipedCommittedText != null
                && endsWithText(before, lastSwipedCommittedText)) {
            int delLen = lastSwipedTotalChars;
            clearUndoAndSwipeState();
            if (!safeDeleteSurroundingText(ic, delLen, 0)) {
                sendHardwareKey(ic, KeyEvent.KEYCODE_DEL, 0);
                return;
            }
            markSelfEdit(-delLen);
            CharSequence afterBefore = replaceSuffix(before, delLen, "", snapOffset);
            updateAutoCapsWithBefore(ic, false, afterBefore, snapOffset);
            refreshSuggestionsWithBefore(ic, afterBefore);
            return;
        }

        clearUndoAndSwipeState();

        // Delete full grapheme / emoji cluster (up to 32+ chars lookbehind, parity-aware flags)
        if (before == null || before.length() == 0) {
            sendHardwareKey(ic, KeyEvent.KEYCODE_DEL, 0);
            return;
        }
        int delLen = computeLastGraphemeLength(before);
        if (!safeDeleteSurroundingText(ic, delLen, 0)) {
            sendHardwareKey(ic, KeyEvent.KEYCODE_DEL, 0);
            return;
        }
        markSelfEdit(-delLen);
        CharSequence afterBefore = replaceSuffix(before, delLen, "", snapOffset);
        updateAutoCapsWithBefore(ic, false, afterBefore, snapOffset);
        refreshSuggestionsWithBefore(ic, afterBefore);
    }

    private static int computeLastGraphemeLength(CharSequence text) {
        int end = text.length();
        if (end <= 0) return 0;
        int idx = end;

        // Parity-aware Regional Indicator (country flag) deletion:
        // even trailing RI run -> delete pair (1 flag); odd run -> delete lone trailing RI
        int lastCp = Character.codePointBefore(text, idx);
        if (isRegionalIndicator(lastCp)) {
            int riCount = 0;
            int scan = idx;
            while (scan > 0) {
                int cp = Character.codePointBefore(text, scan);
                if (!isRegionalIndicator(cp)) break;
                riCount++;
                scan -= Character.charCount(cp);
            }
            int toDelete = (riCount >= 2 && (riCount & 1) == 0) ? 2 : 1;
            for (int i = 0; i < toDelete && idx > 0; i++) {
                int cp = Character.codePointBefore(text, idx);
                idx -= Character.charCount(cp);
            }
            return Math.max(1, end - idx);
        }

        // Step back over one base code point plus variation selectors / combining marks / skin tones / tags / ZWJ chains
        while (idx > 0) {
            int cp = Character.codePointBefore(text, idx);
            int charCount = Character.charCount(cp);
            idx -= charCount;

            if (isEmojiModifierOrCombining(cp)) {
                continue;
            }

            // If preceded by ZWJ (U+200D), keep consuming the joined emoji cluster
            if (idx > 0 && text.charAt(idx - 1) == '\u200D') {
                idx--;
                continue;
            }
            break;
        }
        return Math.max(1, end - idx);
    }

    private static boolean isRegionalIndicator(int cp) {
        return cp >= 0x1F1E6 && cp <= 0x1F1FF;
    }

    private static boolean isEmojiModifierOrCombining(int cp) {
        if (cp == 0xFE0F || cp == 0xFE0E || cp == 0x20E3) return true;
        if (cp >= 0x1F3FB && cp <= 0x1F3FF) return true; // Fitzpatrick skin tones
        if (cp >= 0xE0020 && cp <= 0xE007F) return true; // Tag characters (subdivision flags)
        int type = Character.getType(cp);
        return type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK;
    }

    @Override
    public void onDeleteWord() {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        swipeGeneration.incrementAndGet();
        lastSpaceMs = 0L;
        clearVoiceComposing(ic);
        clearUndoAndSwipeState();

        if (isTerminalField) {
            sendHardwareKey(ic, KeyEvent.KEYCODE_W, KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_LEFT_ON);
            return;
        }

        TextSnapshot snap = readTextSnapshot(ic, true);
        CharSequence selected = snap != null ? snap.selected : null;
        CharSequence before = snap != null ? snap.before : null;
        int snapOffset = snap != null ? snap.offset : -1;

        if (selected != null && selected.length() > 0) {
            safeCommitText(ic, "", 1);
            markSelfEdit(0);
            updateAutoCapsWithBefore(ic, false, before, snapOffset);
            refreshSuggestionsWithBefore(ic, before);
            return;
        }

        if (before == null || before.length() == 0) {
            sendHardwareKey(ic, KeyEvent.KEYCODE_DEL, 0);
            return;
        }
        int i = before.length();
        while (i > 0 && Character.isWhitespace(before.charAt(i - 1))) i--;
        while (i > 0 && !Character.isWhitespace(before.charAt(i - 1))) i--;
        // Never split a UTF-16 surrogate pair
        if (i > 0 && i < before.length() && Character.isLowSurrogate(before.charAt(i))) {
            i--;
        }
        int count = before.length() - i;
        if (count > 0) {
            if (!safeDeleteSurroundingText(ic, count, 0)) {
                sendHardwareKey(ic, KeyEvent.KEYCODE_DEL, 0);
                return;
            }
            markSelfEdit(-count);
        }
        CharSequence afterBefore = replaceSuffix(before, count, "", snapOffset);
        updateAutoCapsWithBefore(ic, false, afterBefore, snapOffset);
        refreshSuggestionsWithBefore(ic, afterBefore);
    }

    @Override
    public void onCursorMove(int delta) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null || delta == 0) return;
        swipeGeneration.incrementAndGet();
        finishVoiceComposingIfActive(ic);
        if (soundEngine != null) soundEngine.playKey(KeySpec.CODE_SPACE);
        clearUndoAndSwipeState();
        lastSpaceMs = 0L;
        int kc = delta > 0 ? KeyEvent.KEYCODE_DPAD_RIGHT : KeyEvent.KEYCODE_DPAD_LEFT;
        int steps = Math.abs(delta);
        safeBeginBatchEdit(ic);
        try {
            for (int i = 0; i < steps; i++) {
                sendHardwareKey(ic, kc, 0);
            }
        } finally {
            safeEndBatchEdit(ic);
        }
    }

    @Override
    public void onTextEditingAction(RedlineTextEditingPanel.Action action, boolean selecting) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null || action == null || action == RedlineTextEditingPanel.Action.BACK) return;
        if (soundEngine != null) {
            boolean delTone = (action == RedlineTextEditingPanel.Action.DELETE
                    || action == RedlineTextEditingPanel.Action.CUT);
            soundEngine.playKey(delTone ? KeySpec.CODE_DELETE : KeySpec.CODE_LEFT);
        }
        if (action == RedlineTextEditingPanel.Action.SELECT) return;

        swipeGeneration.incrementAndGet();
        finishVoiceComposingIfActive(ic);
        clearUndoAndSwipeState();
        pendingSelfEditCount = 0;
        predictedCursor = -1;
        lastSpaceMs = 0L;

        if (action == RedlineTextEditingPanel.Action.DELETE) {
            deleteChar(ic, false);
            return;
        }
        if (action == RedlineTextEditingPanel.Action.COPY || action == RedlineTextEditingPanel.Action.CUT) {
            if (isPasswordField) return;
            int ctxAction = action.contextAction != 0
                    ? action.contextAction
                    : (action == RedlineTextEditingPanel.Action.CUT ? android.R.id.cut : android.R.id.copy);
            safePerformContextMenuAction(ic, ctxAction);
            if (action == RedlineTextEditingPanel.Action.CUT) {
                updateAutoCaps(false);
                refreshSuggestions();
            }
            return;
        }
        if (action == RedlineTextEditingPanel.Action.UNDO) {
            int ctxAction = action.contextAction != 0 ? action.contextAction : android.R.id.undo;
            if (!safePerformContextMenuAction(ic, ctxAction)) {
                sendHardwareKey(ic, KeyEvent.KEYCODE_Z, KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_LEFT_ON);
            }
            updateAutoCaps(false);
            refreshSuggestions();
            return;
        }
        if (action == RedlineTextEditingPanel.Action.REDO) {
            int ctxAction = action.contextAction != 0 ? action.contextAction : android.R.id.redo;
            if (!safePerformContextMenuAction(ic, ctxAction)) {
                sendHardwareKey(ic, KeyEvent.KEYCODE_Z,
                        KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_LEFT_ON
                                | KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON);
            }
            updateAutoCaps(false);
            refreshSuggestions();
            return;
        }
        if (action.contextAction != 0) {
            boolean handled = safePerformContextMenuAction(ic, action.contextAction);
            if (!handled && action == RedlineTextEditingPanel.Action.PASTE) {
                pasteSystemText(ic);
            }
            if (action == RedlineTextEditingPanel.Action.PASTE) {
                updateAutoCaps(false);
                refreshSuggestions();
            }
        } else {
            sendEditingNavigation(ic, action, selecting);
        }
    }

    // ---- LINK GRAB: hand a direct file link from the clipboard to the browser to download.
    // The keyboard itself stays offline (no INTERNET permission); stream pages are refused.
    private static final java.util.regex.Pattern LINK_RX =
            java.util.regex.Pattern.compile("https?://[^\\s<>\"']+", java.util.regex.Pattern.CASE_INSENSITIVE);
    private static final String[] LINK_DIRECT_EXT = {
            ".mp3", ".flac", ".wav", ".ogg", ".opus", ".m4a", ".aac", ".aiff",
            ".mp4", ".webm", ".mkv", ".mov", ".zip", ".7z", ".pdf", ".apk"};

    @Override
    public void onLinkGrab() {
        String url = null;
        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
        try {
            ClipData clip = clipboard != null ? clipboard.getPrimaryClip() : null;
            CharSequence text = (clip != null && clip.getItemCount() > 0) ? clip.getItemAt(0).getText() : null;
            if (text != null) {
                java.util.regex.Matcher m = LINK_RX.matcher(text);
                if (m.find()) url = m.group().replaceAll("[).,;!?]+$", "");
            }
        } catch (RuntimeException ignored) {}
        if (url == null) { linkToast("LINK GRAB: copy a file link first"); return; }
        android.net.Uri uri = android.net.Uri.parse(url);
        String path = uri.getPath() == null ? "" : uri.getPath().toLowerCase(java.util.Locale.ROOT);
        boolean direct = false;
        for (String ext : LINK_DIRECT_EXT) if (path.endsWith(ext)) { direct = true; break; }
        if (!direct) { linkToast("LINK GRAB: not a direct file link"); return; }
        try {
            android.content.Intent view = new android.content.Intent(android.content.Intent.ACTION_VIEW, uri);
            view.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(view);
            linkToast("LINK GRAB: opening " + uri.getLastPathSegment());
        } catch (RuntimeException e) {
            linkToast("LINK GRAB: no browser available to download it");
        }
    }

    private void linkToast(String msg) {
        try { android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show(); }
        catch (RuntimeException ignored) {}
    }

    private void pasteSystemText(InputConnection ic) {
        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
        if (clipboard == null) return;
        try {
            ClipData clip = clipboard.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) return;
            CharSequence text = clip.getItemAt(0).getText();
            if (!TextUtils.isEmpty(text)) safeCommitText(ic, text, 1);
        } catch (RuntimeException ignored) {}
    }

    private static void sendEditingNavigation(InputConnection ic,
                                              RedlineTextEditingPanel.Action action, boolean selecting) {
        int kc = action.keyCode;
        int meta = action.cursorModifiers(selecting);
        if (kc == KeyEvent.KEYCODE_UNKNOWN) {
            if (action == RedlineTextEditingPanel.Action.WORD_LEFT) {
                kc = KeyEvent.KEYCODE_DPAD_LEFT;
                meta |= KeyEvent.META_CTRL_ON | (selecting ? KeyEvent.META_SHIFT_ON : 0);
            } else if (action == RedlineTextEditingPanel.Action.WORD_RIGHT) {
                kc = KeyEvent.KEYCODE_DPAD_RIGHT;
                meta |= KeyEvent.META_CTRL_ON | (selecting ? KeyEvent.META_SHIFT_ON : 0);
            } else {
                return;
            }
        }
        if ((meta & KeyEvent.META_CTRL_ON) != 0) {
            meta |= KeyEvent.META_CTRL_LEFT_ON;
        }
        if (!selecting) {
            sendHardwareKey(ic, kc, meta);
            return;
        }

        // Android text widgets track the Shift key itself in their selection state.
        long downTime = SystemClock.uptimeMillis();
        try {
            ic.sendKeyEvent(softKeyEvent(downTime, KeyEvent.ACTION_DOWN,
                    KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON));
            sendHardwareKey(ic, kc, meta | KeyEvent.META_SHIFT_LEFT_ON);
        } catch (RuntimeException ignored) {
        } finally {
            try {
                ic.sendKeyEvent(softKeyEvent(downTime, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SHIFT_LEFT, 0));
            } catch (RuntimeException ignored) {}
        }
    }

    @Override
    public void onSuggestionPicked(String word) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null || word == null || word.isEmpty()) return;

        swipeGeneration.incrementAndGet();
        finishVoiceComposingIfActive(ic);
        if (soundEngine != null) soundEngine.playKey(KeySpec.CODE_SPACE);

        boolean allowAutoSpace = !isPasswordField && !isUrlOrEmail && !isTerminalField;
        TextSnapshot snap = readTextSnapshot(ic, false);
        CharSequence before = snap != null ? snap.before : null;
        int snapOffset = snap != null ? snap.offset : -1;

        // Swapping a freshly swiped word with an alternate candidate (strictly verified!)
        if (lastSwipedTotalChars > 0 && lastSwipedCommittedText != null
                && endsWithText(before, lastSwipedCommittedText)) {
            int delLen = lastSwipedTotalChars;
            boolean hadLead = lastSwipedHadLeadingSpace;
            int snapShift = lastSwipedShiftState;
            String replacement = (hadLead ? " " : "") + applyShiftCase(word, snapShift) + (allowAutoSpace ? " " : "");

            safeBeginBatchEdit(ic);
            try {
                safeDeleteSurroundingText(ic, delLen, 0);
                safeCommitText(ic, replacement, 1);
            } finally {
                safeEndBatchEdit(ic);
            }
            markSelfEdit(replacement.length() - delLen);

            lastSwipedTotalChars = replacement.length();
            lastSwipedCommittedText = replacement;
            lastAutoTrailingSpace = allowAutoSpace;
            undoCommitUptimeMs = SystemClock.uptimeMillis();
            if (!isPrivateSession() && !isTerminalField && !isNoSuggestionsField && wordEngine != null) {
                wordEngine.learnWord(word);
                lastCommittedWord = word;
            }
            return;
        }

        clearUndoAndSwipeState();
        String cur = extractCurrentWord(before);
        boolean needLeadSpace = allowAutoSpace && cur.isEmpty() && shouldInsertLeadingSpaceFrom(before);
        String toCommit = (needLeadSpace ? " " : "") + word + (allowAutoSpace ? " " : "");

        safeBeginBatchEdit(ic);
        try {
            if (!cur.isEmpty()) {
                safeDeleteSurroundingText(ic, cur.length(), 0);
            }
            safeCommitText(ic, toCommit, 1);
        } finally {
            safeEndBatchEdit(ic);
        }
        markSelfEdit(toCommit.length() - cur.length());

        lastAutoTrailingSpace = allowAutoSpace;
        undoCommitUptimeMs = SystemClock.uptimeMillis();
        lastSpaceMs = 0L;

        if (!isPrivateSession() && !isTerminalField && !isNoSuggestionsField && wordEngine != null) {
            wordEngine.learnWord(word);
            if (!lastCommittedWord.isEmpty()) {
                wordEngine.learnBigram(lastCommittedWord, word);
            }
            lastCommittedWord = word;
        }
        memoryLearn(replaceSuffix(before, cur.length(), needLeadSpace ? " " : "", -1), word); // ── A6: memory ──
        resetOneShotShift();
        CharSequence afterBefore = replaceSuffix(before, cur.length(), toCommit, snapOffset);
        updateAutoCapsWithBefore(ic, false, afterBefore, snapOffset);
        refreshSuggestionsWithBefore(ic, afterBefore);
    }

    @Override
    public void onShiftToggle() {
        shiftState = (shiftState == RedlineKeyboardView.SHIFT_OFF)
                ? RedlineKeyboardView.SHIFT_ONCE : RedlineKeyboardView.SHIFT_OFF;
        shiftFromAutoCaps = false;
        if (keyboardView != null) keyboardView.setShiftState(shiftState);
    }

    @Override
    public void onShiftLock() {
        shiftState = RedlineKeyboardView.SHIFT_LOCK;
        shiftFromAutoCaps = false;
        if (keyboardView != null) keyboardView.setShiftState(shiftState);
    }

    @Override
    public void onCtrlToggle() {
        ctrlActive = !ctrlActive;
        if (keyboardView != null) keyboardView.setModifiers(ctrlActive, altActive);
    }

    @Override
    public void onAltToggle() {
        altActive = !altActive;
        if (keyboardView != null) keyboardView.setModifiers(ctrlActive, altActive);
    }

    @Override
    public void onLayerSwitch(KeyboardLayouts.Layer layer) {
        if (keyboardView != null && layer != null) {
            keyboardView.setLayer(layer);
        }
    }

    @Override
    public void onOpenSettings() {
        try {
            Intent i = new Intent(this, RedlineSettingsActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable ignored) {}
    }

    @Override
    public void onSwitchIme() {
        try {
            if (Build.VERSION.SDK_INT >= 28 && shouldOfferSwitchingToNextInputMethod()) {
                if (switchToNextInputMethod(false)) {
                    return;
                }
            }
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.showInputMethodPicker();
        } catch (Throwable ignored) {}
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onHaptic(boolean light) {
        if (!vibratorPresent || vibrator == null || cachedHapticMs <= 0) return;
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                VibrationEffect fx = light ? cachedLightEffect : cachedStrongEffect;
                if (fx != null) {
                    vibrator.vibrate(fx);
                }
            } else {
                int dur = light ? Math.max(4, (int) (cachedHapticMs * 0.7f)) : cachedHapticMs;
                vibrator.vibrate(dur);
            }
        } catch (Throwable ignored) {}
    }

    @Override
    public List<String> getClipboardItems() {
        return clipboardStore != null ? clipboardStore.getAllItems() : Collections.emptyList();
    }

    @Override
    public boolean isClipPinned(String item) {
        return clipboardStore != null && clipboardStore.isPinned(item);
    }

    @Override
    public void onToggleClipPin(String item) {
        if (clipboardStore != null) clipboardStore.togglePin(item);
    }

    @Override
    public void onClearRecentClips() {
        if (clipboardStore != null) clipboardStore.clearRecent();
    }

    // ── AXIOM commands ─────────────────────────────────────────────────────────────────────
    private int axiomCaseStep = 0;
    private String axiomLastCaseOut = null;

    @Override
    public void onAxiomCommand(int cmd) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null || keyboardView == null) return;
        if (isPasswordField) {
            keyboardView.showTransientBanner("AXIOM · OFF IN PASSWORD FIELDS");
            return;
        }
        CharSequence selCs = safeGetSelectedText(ic);
        String sel = selCs != null ? selCs.toString() : "";
        boolean hasSel = !sel.isEmpty();
        String src;
        if (hasSel) {
            src = sel;
        } else {
            int scope = AxiomEngine.scopeOf(cmd);
            if (scope == AxiomEngine.SCOPE_NONE) {
                src = "";
            } else {
                CharSequence beforeCs = safeGetTextBeforeCursor(ic, 8000);
                String before = beforeCs != null ? beforeCs.toString() : "";
                int cut;
                if (scope == AxiomEngine.SCOPE_LINE) {
                    cut = before.lastIndexOf('\n') + 1;
                } else {
                    int para = before.lastIndexOf("\n\n");
                    cut = para < 0 ? 0 : para + 2;
                }
                src = before.substring(Math.min(cut, before.length()));
            }
        }
        // CASE cycles while the text is still the last result; any other text restarts at UPPER
        if (cmd == AxiomEngine.CASE) {
            axiomCaseStep = src.equals(axiomLastCaseOut) ? axiomCaseStep + 1 : 0;
        }
        AxiomEngine.Result r = AxiomEngine.run(cmd, src, axiomCaseStep);
        if (cmd == AxiomEngine.CASE) axiomLastCaseOut = r.replacement;

        if (r.replacement != null) {
            finishVoiceComposingIfActive(ic);
            clearUndoAndSwipeState();
            int deltaChars = 0;
            safeBeginBatchEdit(ic);
            try {
                if (r.append) {
                    String ins = hasSel ? sel + r.replacement : r.replacement;
                    safeCommitText(ic, ins, 1);
                    deltaChars = r.replacement.length();
                } else if (hasSel) {
                    safeCommitText(ic, r.replacement, 1);
                    deltaChars = r.replacement.length() - sel.length();
                    if (cmd == AxiomEngine.CASE) {
                        // keep the recased text selected so the next tap cycles it
                        try {
                            android.view.inputmethod.ExtractedText et =
                                    ic.getExtractedText(new android.view.inputmethod.ExtractedTextRequest(), 0);
                            if (et != null) {
                                int end = et.startOffset + et.selectionEnd;
                                ic.setSelection(Math.max(0, end - r.replacement.length()), end);
                            }
                        } catch (RuntimeException ignored) {}
                    }
                } else {
                    if (!src.isEmpty()) safeDeleteSurroundingText(ic, src.length(), 0);
                    safeCommitText(ic, r.replacement, 1);
                    deltaChars = r.replacement.length() - src.length();
                }
            } finally {
                safeEndBatchEdit(ic);
            }
            markSelfEdit(deltaChars);
            updateAutoCaps(false);
            refreshSuggestions();
        }
        if (r.banner != null) keyboardView.showTransientBanner(r.banner);
    }

    @Override
    public List<String> getSnippets() {
        return prefs != null ? prefs.getSnippets() : Collections.emptyList();
    }

    // ===================== AUTOCORRECT, SPACE, SHORTCUTS & ENTER =====================

    private AutoCorrectResult maybeAutoCorrectCurrentWord(InputConnection ic, String trailingStr,
                                                          CharSequence before) {
        lastAutoFixOriginal = null;
        lastAutoFixCommittedLen = 0;
        lastAutoFixCommittedText = null;
        lastAutoFixWasShortcut = false;
        if (prefs == null || wordEngine == null || !cachedAutoCorrectEnabled
                || isPasswordField || isTerminalField || isUrlOrEmail || isNoSuggestionsField) {
            if (!cachedAutoCorrectEnabled && memory != null) { // ── A6: memory learns with autocorrect off too
                CharSequence mb = before != null ? before : safeGetTextBeforeCursor(ic, 64);
                String tw = extractCurrentWord(mb);
                if (!tw.isEmpty()) memoryLearn(replaceSuffix(mb, tw.length(), "", -1), tw);
            }
            return new AutoCorrectResult(0, before);
        }
        CharSequence srcBefore = before != null ? before : safeGetTextBeforeCursor(ic, 32);
        String typed = extractCurrentWord(srcBefore);
        if (typed.isEmpty()) return new AutoCorrectResult(0, srcBefore);

        boolean priv = isPrivateSession();
        String prevCtx = priv ? "" : lastCommittedWord;
        String fixed = wordEngine.autoCorrect(typed, prevCtx);
        fixed = memoryFilterCorrection(typed, fixed, priv); // ── A6: memory ──
        if (fixed != null && !fixed.equals(typed)) {
            safeDeleteSurroundingText(ic, typed.length(), 0);
            safeCommitText(ic, fixed, 1);
            String trail = trailingStr != null ? trailingStr : "";
            lastAutoFixOriginal = typed;
            lastAutoFixCommittedText = fixed + trail;
            lastAutoFixCommittedLen = lastAutoFixCommittedText.length();
            lastAutoFixWasShortcut = false;
            undoCommitUptimeMs = SystemClock.uptimeMillis();
            if (!priv) {
                if (!lastCommittedWord.isEmpty()) {
                    wordEngine.learnBigram(lastCommittedWord, fixed);
                }
                lastCommittedWord = fixed;
            }
            memoryLearn(replaceSuffix(srcBefore, typed.length(), "", -1), fixed); // ── A6: memory ──
            CharSequence updatedBefore = replaceSuffix(srcBefore, typed.length(), fixed, -1);
            return new AutoCorrectResult(fixed.length() - typed.length(), updatedBefore);
        } else {
            if (!priv) {
                if (typed.length() >= 2) wordEngine.learnWord(typed);
                if (!lastCommittedWord.isEmpty()) {
                    wordEngine.learnBigram(lastCommittedWord, typed);
                }
                lastCommittedWord = typed;
            }
            memoryLearn(replaceSuffix(srcBefore, typed.length(), "", -1), typed); // ── A6: memory ──
            return new AutoCorrectResult(0, srcBefore);
        }
    }

    private void handleSpace(InputConnection ic) {
        long now = SystemClock.uptimeMillis();
        lastAutoTrailingSpace = false;

        TextSnapshot snap = readTextSnapshot(ic, false);
        CharSequence before = snap != null ? snap.before : null;
        int snapOffset = snap != null ? snap.offset : -1;

        if (cachedDoubleSpaceDotEnabled && !isTerminalField && !isUrlOrEmail && !isPasswordField
                && lastSpaceMs > 0L && (now - lastSpaceMs) < 380L) {
            if (before != null && before.length() >= 2
                    && before.charAt(before.length() - 1) == ' ') {
                char prev = before.charAt(before.length() - 2);
                if (Character.isLetterOrDigit(prev) || prev == ')' || prev == ']' || prev == '"') {
                    safeBeginBatchEdit(ic);
                    try {
                        safeDeleteSurroundingText(ic, 1, 0);
                        safeCommitText(ic, ". ", 1);
                    } finally {
                        safeEndBatchEdit(ic);
                    }
                    markSelfEdit(1);
                    clearUndoAndSwipeState();
                    lastSpaceMs = 0L;
                    CharSequence afterBefore = replaceSuffix(before, 1, ". ", snapOffset);
                    updateAutoCapsWithBefore(ic, false, afterBefore, snapOffset);
                    refreshSuggestionsWithBefore(ic, afterBefore);
                    return;
                }
            }
        }

        CharSequence shortcutAfter = tryExpandShortcut(ic, before, snapOffset);
        if (shortcutAfter == null) shortcutAfter = tryExpandMemorySnippet(ic, before, snapOffset); // ── A6 ──
        if (shortcutAfter != null) {
            lastSpaceMs = 0L;
            updateAutoCapsWithBefore(ic, false, shortcutAfter, snapOffset);
            refreshSuggestionsWithBefore(ic, shortcutAfter);
            return;
        }

        AutoCorrectResult ac;
        safeBeginBatchEdit(ic);
        try {
            ac = maybeAutoCorrectCurrentWord(ic, " ", before);
            safeCommitText(ic, " ", 1);
        } finally {
            safeEndBatchEdit(ic);
        }
        markSelfEdit(ac.deltaChars + 1);
        lastSpaceMs = now;
        CharSequence afterBefore = replaceSuffix(ac.beforeAfterFix, 0, " ", snapOffset);
        updateAutoCapsWithBefore(ic, false, afterBefore, snapOffset);
        refreshSuggestionsWithBefore(ic, afterBefore);
    }

    private Map<String, String> shortcuts() {
        Map<String, String> m = shortcutCache;
        if (m == null) {
            m = new HashMap<>();
            if (prefs != null) {
                for (String s : prefs.getSnippets()) {
                    String k = RedlinePrefs.snippetTrigger(s);
                    if (k != null && !m.containsKey(k)) m.put(k, RedlinePrefs.snippetBody(s));
                }
            }
            shortcutCache = m;
        }
        return m;
    }

    /** ";key" right before the cursor + Space -> the shortcut's text. Backspace right after restores ";key". */
    private CharSequence tryExpandShortcut(InputConnection ic, CharSequence before, int snapOffset) {
        if (isTerminalField || isPasswordField || isUrlOrEmail) return null;
        Map<String, String> map = shortcuts();
        if (map.isEmpty()) return null;
        if (before == null || before.length() < 2) return null;
        int i = before.length();
        while (i > 0 && !Character.isWhitespace(before.charAt(i - 1))) i--;
        String token = before.subSequence(i, before.length()).toString();
        if (token.length() < 2 || token.charAt(0) != ';') return null;
        String body = map.get(token.substring(1).toLowerCase(Locale.US));
        if (body == null || body.isEmpty()) return null;
        char last = body.charAt(body.length() - 1);
        String insert = (Character.isWhitespace(last) || last == ':' || last == '/') ? body : body + " ";
        safeBeginBatchEdit(ic);
        try {
            safeDeleteSurroundingText(ic, token.length(), 0);
            safeCommitText(ic, insert, 1);
        } finally {
            safeEndBatchEdit(ic);
        }
        markSelfEdit(insert.length() - token.length());
        clearUndoAndSwipeState();
        lastAutoFixOriginal = token;
        lastAutoFixCommittedText = insert;
        lastAutoFixCommittedLen = insert.length();
        lastAutoFixWasShortcut = true;
        undoCommitUptimeMs = SystemClock.uptimeMillis();
        CharSequence after = replaceSuffix(before, token.length(), insert, snapOffset);
        return after != null ? after : insert;
    }

    private void handleEnter(InputConnection ic) {
        lastSpaceMs = 0L;
        finishVoiceComposingIfActive(ic);
        clearUndoAndSwipeState();

        if (ctrlActive || altActive) {
            sendHardwareKey(ic, KeyEvent.KEYCODE_ENTER, currentMeta());
            clearOneShotMods();
            updateAutoCaps(false);
            refreshSuggestions();
            return;
        }

        if (imeActionId != EditorInfo.IME_ACTION_NONE && !isTerminalField) {
            if (imeActionId == EditorInfo.IME_ACTION_SEND
                    || imeActionId == EditorInfo.IME_ACTION_SEARCH
                    || imeActionId == EditorInfo.IME_ACTION_GO
                    || imeActionId == EditorInfo.IME_ACTION_DONE) {
                TextSnapshot snap = readTextSnapshot(ic, false);
                safeBeginBatchEdit(ic);
                try {
                    maybeAutoCorrectCurrentWord(ic, "", snap != null ? snap.before : null);
                } finally {
                    safeEndBatchEdit(ic);
                }
            }
            safeFinishComposingText(ic);
            boolean handled = safePerformEditorAction(ic, imeActionId);
            if (!handled) {
                if (imeActionId == EditorInfo.IME_ACTION_DONE) {
                    requestHideSelf(0);
                } else if (imeActionId != EditorInfo.IME_ACTION_NEXT
                        && imeActionId != EditorInfo.IME_ACTION_PREVIOUS) {
                    sendHardwareKey(ic, KeyEvent.KEYCODE_ENTER, 0);
                }
            }
        } else if (isTerminalField) {
            sendHardwareKey(ic, KeyEvent.KEYCODE_ENTER, currentMeta());
        } else if (isMultiLine) {
            safeCommitText(ic, "\n", 1);
            markSelfEdit(1);
        } else {
            sendHardwareKey(ic, KeyEvent.KEYCODE_ENTER, 0);
        }

        clearOneShotMods();
        resetOneShotShift();
        TextSnapshot afterSnap = readTextSnapshot(ic, false);
        CharSequence afterBefore = afterSnap != null ? afterSnap.before : null;
        int snapOffset = afterSnap != null ? afterSnap.offset : -1;
        updateAutoCapsWithBefore(ic, false, afterBefore, snapOffset);
        refreshSuggestionsWithBefore(ic, afterBefore);
    }

    // ===================== AUTO-CAPS & SUGGESTIONS =====================

    private void updateAutoCaps(boolean forceReset) {
        InputConnection ic = getCurrentInputConnection();
        TextSnapshot snap = readTextSnapshot(ic, false);
        updateAutoCapsWithBefore(ic, forceReset,
                snap != null ? snap.before : null,
                snap != null ? snap.offset : -1);
    }

    private void updateAutoCapsWithBefore(InputConnection ic, boolean forceReset,
                                          CharSequence before, int snapOffset) {
        if (keyboardView == null || prefs == null) return;
        if (shiftState == RedlineKeyboardView.SHIFT_LOCK) return;

        // Never overwrite an explicit manual Shift tap during async onUpdateSelection callbacks!
        if (!forceReset && shiftState == RedlineKeyboardView.SHIFT_ONCE && !shiftFromAutoCaps) {
            return;
        }

        if (!cachedAutoCapsEnabled || isPasswordField || isTerminalField || isUrlOrEmail || isNoSuggestionsField) {
            if (forceReset || shiftFromAutoCaps) {
                shiftState = RedlineKeyboardView.SHIFT_OFF;
                shiftFromAutoCaps = false;
                keyboardView.setShiftState(shiftState);
            }
            return;
        }

        if (ic == null) ic = getCurrentInputConnection();
        EditorInfo ei = getCurrentInputEditorInfo();
        if (ic == null || ei == null) return;

        int capModes = ei.inputType & (TextUtils.CAP_MODE_CHARACTERS
                | TextUtils.CAP_MODE_WORDS
                | TextUtils.CAP_MODE_SENTENCES);
        if (capModes == 0 && (ei.inputType & InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_TEXT) {
            capModes = TextUtils.CAP_MODE_SENTENCES;
        }

        // Fast skip: mid-word after a letter/digit never triggers WORD or SENTENCE auto-caps
        boolean midWordFastSkip = (capModes & TextUtils.CAP_MODE_CHARACTERS) == 0
                && before != null && before.length() > 0
                && Character.isLetterOrDigit(before.charAt(before.length() - 1));

        int caps = midWordFastSkip ? 0 : safeGetCursorCapsMode(ic, capModes);

        // Fallback for WebViews / custom EditTexts where getCursorCapsMode returns 0 at sentence boundaries
        if (caps == 0 && !midWordFastSkip && (capModes & TextUtils.CAP_MODE_SENTENCES) != 0) {
            CharSequence checkBefore = before != null ? before : safeGetTextBeforeCursor(ic, 4);
            if (checkBefore != null) {
                int len = checkBefore.length();
                if (len == 0 && (snapOffset == 0 || currentSelStart == 0)) {
                    caps = TextUtils.CAP_MODE_SENTENCES;
                } else if (len >= 1 && checkBefore.charAt(len - 1) == '\n') {
                    caps = TextUtils.CAP_MODE_SENTENCES;
                } else if (len >= 2 && checkBefore.charAt(len - 1) == ' ') {
                    char prev = checkBefore.charAt(len - 2);
                    if (prev == '.' || prev == '!' || prev == '?') {
                        caps = TextUtils.CAP_MODE_SENTENCES;
                    }
                }
            }
        }

        if (caps != 0) {
            shiftState = RedlineKeyboardView.SHIFT_ONCE;
            shiftFromAutoCaps = true;
        } else {
            shiftState = RedlineKeyboardView.SHIFT_OFF;
            shiftFromAutoCaps = false;
        }
        keyboardView.setShiftState(shiftState);
    }

    private void refreshSuggestions() {
        if (keyboardView == null || prefs == null) return;
        if (isPasswordField || !cachedSuggestionsEnabled) {
            keyboardView.setSuggestions(Collections.emptyList(), null);
            return;
        }
        if (isNoSuggestionsField) {
            String quickClip = (!isPrivateSession() && clipboardStore != null)
                    ? clipboardStore.getLatestText() : null;
            keyboardView.setSuggestions(Collections.emptyList(), quickClip);
            return;
        }
        InputConnection ic = getCurrentInputConnection();
        TextSnapshot snap = readTextSnapshot(ic, false);
        refreshSuggestionsWithBefore(ic, snap != null ? snap.before : null);
    }

    private void refreshSuggestionsWithBefore(InputConnection ic, CharSequence before) {
        if (keyboardView == null || prefs == null) return;
        if (isPasswordField || !cachedSuggestionsEnabled) {
            keyboardView.setSuggestions(Collections.emptyList(), null);
            return;
        }
        boolean priv = isPrivateSession();
        String quickClip = (!priv && clipboardStore != null) ? clipboardStore.getLatestText() : null;
        if (isNoSuggestionsField || wordEngine == null) {
            keyboardView.setSuggestions(Collections.emptyList(), quickClip);
            return;
        }

        CharSequence srcBefore = before;
        if (srcBefore == null && ic != null) {
            TextSnapshot snap = readTextSnapshot(ic, false);
            srcBefore = snap != null ? snap.before : null;
        }

        String word = extractCurrentWord(srcBefore);
        if (word.length() >= 1) {
            String prevCtx = priv ? "" : lastCommittedWord;
            List<String> list = wordEngine.suggest(
                    word,
                    prevCtx,
                    cachedAutoCorrectEnabled && !isTerminalField && !isUrlOrEmail);
            if (memory != null && !priv && !isTerminalField && !isUrlOrEmail) { // ── A6: memory ──
                list = memory.rerank(list, word, 3);
            }
            keyboardView.setSuggestions(list, null);
        } else if (cachedNextWordEnabled && !isTerminalField && !isUrlOrEmail) {
            boolean cap = (shiftState != RedlineKeyboardView.SHIFT_OFF);
            // ── A5: vocab ── trigram-aware: the engine reads the last two words itself
            List<String> nexts = (srcBefore == null || priv)
                    ? wordEngine.predictNextWords(extractPreviousCompletedWord(srcBefore), cap)
                    : wordEngine.predictNextWordsFromText(srcBefore, cap);
            keyboardView.setSuggestions(nexts, null);
        } else {
            keyboardView.setSuggestions(Collections.emptyList(), quickClip);
        }
    }

    // ── A6: memory ──────────────────────────────────────────────────────────────────────────
    // RedlineMemory glue: learning gates, autocorrect vetoes, next-word merge, snippet expansion.

    /** Learn a committed word into RedlineMemory when the field allows personal learning. */
    private void memoryLearn(CharSequence textBeforeWord, String word) {
        if (memory == null || word == null || isPrivateSession() || isTerminalField
                || isUrlOrEmail || isNoSuggestionsField) {
            return;
        }
        memory.learnCommitted(textBeforeWord, word);
    }

    /** Drop rejected / personal-word corrections; apply strong capitalisation habits. */
    private String memoryFilterCorrection(String typed, String fixed, boolean priv) {
        if (memory == null || priv || typed == null) return fixed;
        if (fixed != null && !fixed.equals(typed)) {
            if (memory.isCorrectionRejected(typed, fixed) || memory.isPersonalWord(typed)) return null;
            return fixed;
        }
        // No engine fix: honour habits like "sarah" -> "Sarah", "iphone" -> "iPhone" (undo rejects it).
        String low = typed.toLowerCase(Locale.ROOT);
        if (!typed.equals(low)) return fixed;
        String surf = memory.preferredSurface(low, true);
        if (surf != null && !surf.equals(typed) && surf.equalsIgnoreCase(typed)
                && !memory.isCorrectionRejected(typed, surf)) {
            return surf;
        }
        return fixed;
    }

    /** "omw" + Space -> "on my way " from RedlineMemory snippets. Backspace right after undoes it. */
    private CharSequence tryExpandMemorySnippet(InputConnection ic, CharSequence before, int snapOffset) {
        if (memory == null || isTerminalField || isPasswordField || isUrlOrEmail) return null;
        if (before == null || before.length() == 0 || !memory.hasSnippets()) return null;
        int i = before.length();
        int stop = Math.max(0, i - RedlineMemory.MAX_TRIGGER_LEN - 1);
        while (i > stop && !Character.isWhitespace(before.charAt(i - 1))) i--;
        if (i == stop && stop > 0) return null;
        String token = before.subSequence(i, before.length()).toString();
        if (token.isEmpty()) return null;
        String body = memory.expansionFor(token);
        if (body == null) return null;
        // "Omw" -> "On my way"; "OMW" stays as typed casing for the first letter only.
        if (Character.isUpperCase(token.charAt(0)) && !body.isEmpty() && Character.isLowerCase(body.charAt(0))) {
            body = Character.toUpperCase(body.charAt(0)) + body.substring(1);
        }
        char last = body.charAt(body.length() - 1);
        String insert = (Character.isWhitespace(last) || last == ':' || last == '/') ? body : body + " ";
        safeBeginBatchEdit(ic);
        try {
            safeDeleteSurroundingText(ic, token.length(), 0);
            safeCommitText(ic, insert, 1);
        } finally {
            safeEndBatchEdit(ic);
        }
        markSelfEdit(insert.length() - token.length());
        clearUndoAndSwipeState();
        lastAutoFixOriginal = token;
        lastAutoFixCommittedText = insert;
        lastAutoFixCommittedLen = insert.length();
        lastAutoFixWasShortcut = true;
        undoCommitUptimeMs = SystemClock.uptimeMillis();
        if (memory != null) memory.resetContext();
        CharSequence after = replaceSuffix(before, token.length(), insert, snapOffset);
        return after != null ? after : insert;
    }
    // ── end A6 ──────────────────────────────────────────────────────────────────────────────

    private static String extractPreviousCompletedWord(CharSequence before) {
        if (before == null || before.length() == 0) return "";
        int end = before.length();
        while (end > 0 && Character.isWhitespace(before.charAt(end - 1))) end--;
        if (end == 0) return "";
        char last = before.charAt(end - 1);
        if (last == '.' || last == '!' || last == '?' || last == '\n') return "";
        int start = end;
        while (start > 0) {
            char c = before.charAt(start - 1);
            if (Character.isLetter(c) || c == '\'') start--;
            else break;
        }
        return before.subSequence(start, end).toString();
    }

    private static String extractCurrentWord(CharSequence before) {
        if (before == null || before.length() == 0) return "";
        int i = before.length();
        while (i > 0) {
            char c = before.charAt(i - 1);
            if (Character.isLetter(c) || c == '\'') i--;
            else break;
        }
        return before.subSequence(i, before.length()).toString();
    }

    private static boolean endsWithText(CharSequence before, String expected) {
        if (before == null || expected == null || expected.isEmpty()) return false;
        int bLen = before.length();
        int eLen = expected.length();
        if (bLen < eLen) return false;
        for (int i = 0; i < eLen; i++) {
            if (before.charAt(bLen - eLen + i) != expected.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    private static CharSequence replaceSuffix(CharSequence before, int removeLen,
                                              String append, int snapOffset) {
        if (before == null) return null;
        int len = before.length();
        int keep = Math.max(0, len - Math.max(0, removeLen));
        boolean emptyAppend = (append == null || append.isEmpty());
        if (keep == 0 && emptyAppend && snapOffset != 0) {
            return null;
        }
        StringBuilder sb = new StringBuilder(keep + (emptyAppend ? 0 : append.length()));
        if (keep > 0) sb.append(before, 0, keep);
        if (!emptyAppend) sb.append(append);
        return sb;
    }

    // ===================== SINGLE-IPC SURROUNDING TEXT & SAFE IPC HELPERS =====================

    private static final class Api31Helper {
        static TextSnapshot getSurrounding(InputConnection ic) {
            try {
                SurroundingText st = ic.getSurroundingText(
                        SURROUNDING_BEFORE_CHARS, SURROUNDING_AFTER_CHARS, 0);
                if (st != null) {
                    CharSequence full = st.getText();
                    int selStart = st.getSelectionStart();
                    int selEnd = st.getSelectionEnd();
                    if (full != null && selStart >= 0 && selEnd >= 0) {
                        int lo = Math.max(0, Math.min(full.length(), Math.min(selStart, selEnd)));
                        int hi = Math.max(lo, Math.min(full.length(), Math.max(selStart, selEnd)));
                        CharSequence before = full.subSequence(0, lo);
                        CharSequence selected = (hi > lo) ? full.subSequence(lo, hi) : "";
                        return new TextSnapshot(before, selected, st.getOffset());
                    }
                }
            } catch (RuntimeException ignored) {}
            return null;
        }
    }

    private static TextSnapshot readTextSnapshot(InputConnection ic, boolean needSelected) {
        if (ic == null) return null;
        if (Build.VERSION.SDK_INT >= 31) {
            TextSnapshot st = Api31Helper.getSurrounding(ic);
            if (st != null) return st;
        }
        CharSequence before = safeGetTextBeforeCursor(ic, SURROUNDING_BEFORE_CHARS);
        CharSequence selected = needSelected ? safeGetSelectedText(ic) : null;
        return new TextSnapshot(before, selected, -1);
    }

    private static CharSequence safeGetTextBeforeCursor(InputConnection ic, int n) {
        if (ic == null || n <= 0) return null;
        try {
            return ic.getTextBeforeCursor(n, 0);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static CharSequence safeGetSelectedText(InputConnection ic) {
        if (ic == null) return null;
        try {
            return ic.getSelectedText(0);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static boolean safeBeginBatchEdit(InputConnection ic) {
        if (ic == null) return false;
        try {
            return ic.beginBatchEdit();
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static void safeEndBatchEdit(InputConnection ic) {
        if (ic == null) return;
        try {
            ic.endBatchEdit();
        } catch (RuntimeException ignored) {}
    }

    private static boolean safeCommitText(InputConnection ic, CharSequence text, int newCursorPosition) {
        if (ic == null || text == null) return false;
        try {
            return ic.commitText(text, newCursorPosition);
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static boolean safeDeleteSurroundingText(InputConnection ic, int beforeLength, int afterLength) {
        if (ic == null) return false;
        try {
            return ic.deleteSurroundingText(beforeLength, afterLength);
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static boolean safeSetComposingText(InputConnection ic, CharSequence text, int newCursorPosition) {
        if (ic == null || text == null) return false;
        try {
            return ic.setComposingText(text, newCursorPosition);
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static void safeFinishComposingText(InputConnection ic) {
        if (ic == null) return;
        try {
            ic.finishComposingText();
        } catch (RuntimeException ignored) {}
    }

    private static boolean safePerformContextMenuAction(InputConnection ic, int id) {
        if (ic == null || id == 0) return false;
        try {
            return ic.performContextMenuAction(id);
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static boolean safePerformEditorAction(InputConnection ic, int actionCode) {
        if (ic == null) return false;
        try {
            return ic.performEditorAction(actionCode);
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static int safeGetCursorCapsMode(InputConnection ic, int reqModes) {
        if (ic == null) return 0;
        try {
            return ic.getCursorCapsMode(reqModes);
        } catch (RuntimeException ignored) {
            return 0;
        }
    }

    // ===================== MODIFIERS & HARDWARE KEYS =====================

    private int currentMeta() {
        int meta = 0;
        if (ctrlActive) meta |= KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_LEFT_ON;
        if (altActive) meta |= KeyEvent.META_ALT_ON | KeyEvent.META_ALT_LEFT_ON;
        // Only apply Shift meta when explicitly toggled by user, NEVER from auto-caps!
        if (shiftState != RedlineKeyboardView.SHIFT_OFF && !shiftFromAutoCaps) {
            meta |= KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON;
        }
        return KeyEvent.normalizeMetaState(meta);
    }

    private void clearOneShotMods() {
        if (ctrlActive || altActive) {
            ctrlActive = false;
            altActive = false;
            if (keyboardView != null) keyboardView.setModifiers(false, false);
        }
        if (shiftState == RedlineKeyboardView.SHIFT_ONCE && !shiftFromAutoCaps) {
            shiftState = RedlineKeyboardView.SHIFT_OFF;
            if (keyboardView != null) keyboardView.setShiftState(shiftState);
        }
    }

    private static void sendHardwareKey(InputConnection ic, int keyCode, int metaState) {
        if (ic == null || keyCode == KeyEvent.KEYCODE_UNKNOWN) return;
        int normMeta = KeyEvent.normalizeMetaState(metaState);
        long downTime = SystemClock.uptimeMillis();
        try {
            ic.sendKeyEvent(softKeyEvent(downTime, KeyEvent.ACTION_DOWN, keyCode, normMeta));
            ic.sendKeyEvent(softKeyEvent(downTime, KeyEvent.ACTION_UP, keyCode, normMeta));
        } catch (RuntimeException ignored) {}
    }

    private static KeyEvent softKeyEvent(long downTime, int action, int keyCode, int meta) {
        int flags = KeyEvent.FLAG_SOFT_KEYBOARD | KeyEvent.FLAG_KEEP_TOUCH_MODE;
        return new KeyEvent(downTime, SystemClock.uptimeMillis(), action, keyCode, 0, meta,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags, InputDevice.SOURCE_KEYBOARD);
    }

    private boolean sendModifiedChar(InputConnection ic, int code) {
        int extraShift = 0;
        int kc = charToKeyCode(code);
        if (kc == KeyEvent.KEYCODE_UNKNOWN) {
            if (code >= 'A' && code <= 'Z') {
                kc = KeyEvent.KEYCODE_A + (code - 'A');
                extraShift = KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON;
            } else {
                switch (code) {
                    case '@': kc = KeyEvent.KEYCODE_2; extraShift = KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON; break;
                    case '^': kc = KeyEvent.KEYCODE_6; extraShift = KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON; break;
                    case '_': kc = KeyEvent.KEYCODE_MINUS; extraShift = KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON; break;
                    case '~': kc = KeyEvent.KEYCODE_GRAVE; extraShift = KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON; break;
                    case '!': kc = KeyEvent.KEYCODE_1; extraShift = KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON; break;
                    case '#': kc = KeyEvent.KEYCODE_3; extraShift = KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON; break;
                    case '$': kc = KeyEvent.KEYCODE_4; extraShift = KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON; break;
                    case '%': kc = KeyEvent.KEYCODE_5; extraShift = KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON; break;
                    case '&': kc = KeyEvent.KEYCODE_7; extraShift = KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON; break;
                    case '*': kc = KeyEvent.KEYCODE_8; extraShift = KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON; break;
                    case '(': kc = KeyEvent.KEYCODE_9; extraShift = KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON; break;
                    case ')': kc = KeyEvent.KEYCODE_0; extraShift = KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON; break;
                    case '+': kc = KeyEvent.KEYCODE_EQUALS; extraShift = KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON; break;
                    case '{': kc = KeyEvent.KEYCODE_LEFT_BRACKET; extraShift = KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON; break;
                    case '}': kc = KeyEvent.KEYCODE_RIGHT_BRACKET; extraShift = KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON; break;
                    case '|': kc = KeyEvent.KEYCODE_BACKSLASH; extraShift = KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON; break;
                    case ':': kc = KeyEvent.KEYCODE_SEMICOLON; extraShift = KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON; break;
                    case '"': kc = KeyEvent.KEYCODE_APOSTROPHE; extraShift = KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON; break;
                    case '<': kc = KeyEvent.KEYCODE_COMMA; extraShift = KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON; break;
                    case '>': kc = KeyEvent.KEYCODE_PERIOD; extraShift = KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON; break;
                    case '?': kc = KeyEvent.KEYCODE_SLASH; extraShift = KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON; break;
                    default: return false;
                }
            }
        }
        sendHardwareKey(ic, kc, currentMeta() | extraShift);
        return true;
    }

    private static int charToKeyCode(int code) {
        if (code >= 'a' && code <= 'z') return KeyEvent.KEYCODE_A + (code - 'a');
        if (code >= '0' && code <= '9') return KeyEvent.KEYCODE_0 + (code - '0');
        switch (code) {
            case ' ': return KeyEvent.KEYCODE_SPACE;
            case '-': return KeyEvent.KEYCODE_MINUS;
            case '=': return KeyEvent.KEYCODE_EQUALS;
            case '[': return KeyEvent.KEYCODE_LEFT_BRACKET;
            case ']': return KeyEvent.KEYCODE_RIGHT_BRACKET;
            case '\\': return KeyEvent.KEYCODE_BACKSLASH;
            case ';': return KeyEvent.KEYCODE_SEMICOLON;
            case '\'': return KeyEvent.KEYCODE_APOSTROPHE;
            case ',': return KeyEvent.KEYCODE_COMMA;
            case '.': return KeyEvent.KEYCODE_PERIOD;
            case '/': return KeyEvent.KEYCODE_SLASH;
            case '`': return KeyEvent.KEYCODE_GRAVE;
            default: return KeyEvent.KEYCODE_UNKNOWN;
        }
    }
}
