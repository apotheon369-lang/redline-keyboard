package dev.redline.keyboard;

import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.inputmethodservice.InputMethodService;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.text.InputType;
import android.text.TextUtils;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowInsetsController;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Redline Keyboard Android InputMethodService.
 * Integrates SHARK2+DP swipe decoding, AI autocorrect with cursor-verified 1-tap undo,
 * next-word assumption bigrams, instant AI voice dictation with foreground fallback,
 * live preference reloading, custom fonts, GPU neon rendering, Termux hardware Ctrl/Alt keys,
 * clipboard & snippets.
 */
public final class RedlineImeService extends InputMethodService
        implements RedlineKeyboardView.Listener, VoiceController.Callback {

    private static final String PREFS_NAME = "redline_keyboard_prefs";
    private static final long EXTERNAL_VOICE_TTL_MS = 15_000L;
    private static final long UNDO_ECHO_WINDOW_MS = 160L;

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
    }

    // Shared bridge for foreground VoiceCaptureActivity fallback delivery
    private static volatile RedlineImeService activeInstance = null;
    private static volatile String pendingExternalVoiceText = null;
    private static volatile long pendingExternalVoiceMs = 0L;

    public static void deliverExternalVoiceText(String text) {
        if (text == null || text.isEmpty()) return;
        pendingExternalVoiceText = text;
        pendingExternalVoiceMs = SystemClock.uptimeMillis();
        RedlineImeService inst = activeInstance;
        if (inst != null) {
            inst.mainHandler.post(inst::tryFlushPendingVoiceText);
        }
    }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private SharedPreferences rawSharedPrefs;
    private final SharedPreferences.OnSharedPreferenceChangeListener prefChangeListener =
            (sp, key) -> mainHandler.post(() -> handleLivePrefChange(key));

    private RedlinePrefs prefs;
    private WordEngine wordEngine;
    private SwipeDecoder swipeDecoder;
    private VoiceController voiceController;
    private ClipboardStore clipboardStore;
    private RedlineKeyboardView keyboardView;
    private Vibrator vibrator;

    private int shiftState = RedlineKeyboardView.SHIFT_OFF;
    private boolean shiftFromAutoCaps = false;
    private boolean ctrlActive = false;
    private boolean altActive = false;

    // Current EditorInfo context
    private boolean isPasswordField = false;
    private boolean isIncognitoField = false;   // IME_FLAG_NO_PERSONALIZED_LEARNING (incognito tabs, private apps)
    private boolean isTerminalField = false;
    private boolean isTerminalPackage = false;
    private boolean isUrlOrEmail = false;
    private boolean isNoSuggestionsField = false;
    private boolean isMultiLine = false;
    private int currentInputType = InputType.TYPE_NULL;
    private String currentPackageName = "";
    private int currentFieldId = 0;
    private int imeActionId = EditorInfo.IME_ACTION_NONE;
    private String currentActionLabel = "↵";
    private KeyboardLayouts.Layer currentInitialLayer = KeyboardLayouts.Layer.ALPHA;

    // Previous field identity for safe layer preservation on restartInput
    private String lastStartedPkg = "";
    private int lastStartedFieldId = -1;
    private int lastStartedInputType = -1;

    // Selection tracking
    private int currentSelStart = -1;
    private int currentSelEnd = -1;
    private long lastSpaceMs = 0L;

    // Swipe undo / swap state (cursor- & text-verified)
    private int lastSwipedTotalChars = 0;
    private String lastSwipedCommittedText = null;
    private boolean lastSwipedHadLeadingSpace = false;
    private int lastSwipedShiftState = RedlineKeyboardView.SHIFT_OFF;

    // Auto-space absorption state (for swipe, suggestion pick, and voice final)
    private boolean lastAutoTrailingSpace = false;

    // AI Autocorrect undo & bigram state (cursor- & text-verified)
    private String lastAutoFixOriginal = null;
    private int lastAutoFixCommittedLen = 0;
    private String lastAutoFixCommittedText = null;
    private long undoCommitUptimeMs = 0L;
    private String lastCommittedWord = "";

    // Duplicate voice guard
    private String lastVoiceFinalText = "";
    private long lastVoiceFinalMs = 0L;

    // Live streaming voice composing state
    private boolean voiceComposingActive = false;
    private boolean voiceComposingNeedSpace = false;

    @Override
    public void onCreate() {
        super.onCreate();
        activeInstance = this;
        prefs = new RedlinePrefs(this);
        rawSharedPrefs = getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        rawSharedPrefs.registerOnSharedPreferenceChangeListener(prefChangeListener);

        wordEngine = new WordEngine();
        swipeDecoder = new SwipeDecoder();
        wordEngine.loadAsync(this, words -> swipeDecoder.setDictionary(words));
        voiceController = new VoiceController(this, prefs, this);
        clipboardStore = new ClipboardStore(this, prefs);
        clipboardStore.start();

        vibrator = resolveVibrator();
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
            return (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Override
    public void onDestroy() {
        mainHandler.removeCallbacksAndMessages(null);
        if (rawSharedPrefs != null) {
            try {
                rawSharedPrefs.unregisterOnSharedPreferenceChangeListener(prefChangeListener);
            } catch (Throwable ignored) {}
        }
        if (activeInstance == this) activeInstance = null;
        if (voiceController != null) voiceController.release();
        if (clipboardStore != null) clipboardStore.stop();
        super.onDestroy();
    }

    private void handleLivePrefChange(String key) {
        if (keyboardView == null || prefs == null) return;
        if (RedlinePrefs.KEY_PINNED_CLIPS.equals(key)) return;
        if (RedlinePrefs.KEY_SNIPPETS.equals(key)) {
            shortcutCache = null;
            keyboardView.invalidate();
            return;
        }
        if (RedlinePrefs.KEY_INCOGNITO.equals(key)) {
            boolean always = prefs.isIncognitoAlways();
            if (wordEngine != null) wordEngine.setLearningPaused(always || isIncognitoField || isPasswordField);
            if (clipboardStore != null) clipboardStore.setCapturePaused(always || isIncognitoField);
            keyboardView.setIncognito(always || isIncognitoField);
            return;
        }
        keyboardView.applyPrefs(prefs);
        syncNavBarColor();
        if (RedlinePrefs.KEY_DEV_BAR_DEFAULT.equals(key) || RedlinePrefs.KEY_AUTO_DEV_TERMUX.equals(key)) {
            keyboardView.setEditorContext(
                    isPasswordField,
                    isUrlOrEmail,
                    currentActionLabel,
                    shouldShowDevBar(),
                    keyboardView.getLayer());
        }
        updateAutoCaps(false);
        refreshSuggestions();
    }

    @Override
    public boolean onEvaluateFullscreenMode() {
        return false;
    }

    @Override
    public View onCreateInputView() {
        keyboardView = new RedlineKeyboardView(this);
        keyboardView.setListener(this);
        keyboardView.applyPrefs(prefs);
        syncNavBarColor();
        return keyboardView;
    }

    @Override
    public void onStartInput(EditorInfo attribute, boolean restarting) {
        super.onStartInput(attribute, restarting);
        parseEditorInfo(attribute);
        currentSelStart = attribute != null ? attribute.initialSelStart : -1;
        currentSelEnd = attribute != null ? attribute.initialSelEnd : -1;

        clearUndoAndSwipeState();
        voiceComposingActive = false;

        if (!restarting) {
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
        parseEditorInfo(info);
        if (keyboardView == null) return;

        boolean sameFieldClass = restarting
                && lastStartedPkg.equals(currentPackageName)
                && lastStartedFieldId == currentFieldId
                && (lastStartedInputType & InputType.TYPE_MASK_CLASS) == (currentInputType & InputType.TYPE_MASK_CLASS);

        lastStartedPkg = currentPackageName;
        lastStartedFieldId = currentFieldId;
        lastStartedInputType = currentInputType;

        keyboardView.applyPrefs(prefs);
        syncNavBarColor();
        if (clipboardStore != null) {
            clipboardStore.captureCurrent();
        }
        clearUndoAndSwipeState();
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
                isUrlOrEmail,
                currentActionLabel,
                shouldShowDevBar(),
                targetLayer);

        updateAutoCaps(!sameFieldClass);
        refreshSuggestions();
        tryFlushPendingVoiceText();
        keyboardView.setIncognito(isIncognitoField || prefs.isIncognitoAlways());
        if (isIncognitoField && !sameFieldClass) {
            keyboardView.showTransientBanner("◐ INCOGNITO · NOTHING LEARNED OR SAVED");
        }
    }

    @Override
    public void onWindowShown() {
        super.onWindowShown();
        if (keyboardView != null && prefs != null) {
            keyboardView.applyPrefs(prefs);
        }
        syncNavBarColor();
        if (clipboardStore != null) {
            clipboardStore.captureCurrent();
        }
        tryFlushPendingVoiceText();
    }

    @Override
    public void onWindowHidden() {
        if (voiceController != null && voiceController.isListening()) {
            voiceController.stop(false);
        }
        clearVoiceComposing(getCurrentInputConnection());
        clearUndoAndSwipeState();
        ctrlActive = false;
        altActive = false;
        if (keyboardView != null) {
            keyboardView.setModifiers(false, false);
        }
        super.onWindowHidden();
    }

    @Override
    public void onFinishInputView(boolean finishingInput) {
        if (voiceController != null && voiceController.isListening()) {
            voiceController.stop(true);
        } else {
            clearVoiceComposing(getCurrentInputConnection());
        }
        clearUndoAndSwipeState();
        ctrlActive = false;
        altActive = false;
        if (keyboardView != null) {
            keyboardView.setModifiers(false, false);
        }
        super.onFinishInputView(finishingInput);
    }

    @Override
    public void onFinishInput() {
        if (voiceController != null && voiceController.isListening()) {
            voiceController.stop(false);
        }
        clearVoiceComposing(getCurrentInputConnection());
        clearUndoAndSwipeState();
        lastSpaceMs = 0L;
        lastCommittedWord = "";
        ctrlActive = false;
        altActive = false;
        shiftFromAutoCaps = false;
        currentSelStart = -1;
        currentSelEnd = -1;
        imeActionId = EditorInfo.IME_ACTION_NONE;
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
        boolean privateField = isIncognitoField || isPasswordField
                || (prefs != null && prefs.isIncognitoAlways());
        if (wordEngine != null) wordEngine.setLearningPaused(privateField);
        if (clipboardStore != null) {
            clipboardStore.setCapturePaused(isIncognitoField || (prefs != null && prefs.isIncognitoAlways()));
        }

        isUrlOrEmail = cls == InputType.TYPE_CLASS_TEXT && (
                var == InputType.TYPE_TEXT_VARIATION_URI
                        || var == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                        || var == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS);

        isTerminalPackage = TERMINAL_PACKAGES.contains(pkg)
                || pkgLow.contains("termux")
                || pkgLow.contains("terminal");

        isTerminalField = inputType == InputType.TYPE_NULL || isTerminalPackage;

        isMultiLine = cls == InputType.TYPE_CLASS_TEXT && (
                (flags & InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0
                        || (flags & InputType.TYPE_TEXT_FLAG_IME_MULTI_LINE) != 0);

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

    private boolean shouldShowDevBar() {
        if (prefs == null) return false;
        boolean autoTerm = prefs.isAutoDevTermux()
                && (isTerminalPackage || (currentInputType == InputType.TYPE_NULL && !getPackageName().equals(currentPackageName)));
        return prefs.isDevBarDefault() || autoTerm;
    }

    private void clearUndoAndSwipeState() {
        lastSwipedTotalChars = 0;
        lastSwipedCommittedText = null;
        lastSwipedHadLeadingSpace = false;
        lastAutoTrailingSpace = false;
        lastAutoFixOriginal = null;
        lastAutoFixCommittedLen = 0;
        lastAutoFixCommittedText = null;
        undoCommitUptimeMs = 0L;
    }

    private void clearVoiceComposing(InputConnection ic) {
        if (voiceComposingActive) {
            voiceComposingActive = false;
            if (ic != null) {
                try {
                    ic.setComposingText("", 1);
                } catch (Throwable ignored) {}
            }
        }
    }

    private void finishVoiceComposingIfActive(InputConnection ic) {
        if (voiceComposingActive) {
            voiceComposingActive = false;
            if (ic != null) {
                try {
                    ic.finishComposingText();
                } catch (Throwable ignored) {}
            }
        }
    }

    private void tryFlushPendingVoiceText() {
        String txt = pendingExternalVoiceText;
        if (txt == null || txt.isEmpty()) return;
        if (SystemClock.uptimeMillis() - pendingExternalVoiceMs > EXTERNAL_VOICE_TTL_MS) {
            pendingExternalVoiceText = null;
            return;
        }
        InputConnection ic = getCurrentInputConnection();
        EditorInfo ei = getCurrentInputEditorInfo();
        if (ic == null || ei == null) return;
        // Do not flush into VoiceCaptureActivity's own dummy TYPE_NULL window while it finishes
        if (getPackageName().equals(ei.packageName) && ei.inputType == InputType.TYPE_NULL) {
            return;
        }
        if (isPasswordField) {
            pendingExternalVoiceText = null;
            return;
        }
        pendingExternalVoiceText = null;
        onVoiceFinal(txt);
    }

    @Override
    public void onUpdateSelection(int oldSelStart, int oldSelEnd, int newSelStart, int newSelEnd,
                                  int candidatesStart, int candidatesEnd) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd);
        currentSelStart = newSelStart;
        currentSelEnd = newSelEnd;

        InputConnection ic = getCurrentInputConnection();
        boolean hasSelectionRange = (newSelStart != newSelEnd);
        boolean outsideEchoWindow = undoCommitUptimeMs > 0L
                && (SystemClock.uptimeMillis() - undoCommitUptimeMs) > UNDO_ECHO_WINDOW_MS;
        boolean selectionChanged = (newSelStart != oldSelStart || newSelEnd != oldSelEnd);

        if (hasSelectionRange || (outsideEchoWindow && selectionChanged)) {
            clearUndoAndSwipeState();
            lastSpaceMs = 0L;
        } else if (ic != null) {
            if (lastAutoFixCommittedText != null && !textBeforeCursorMatches(ic, lastAutoFixCommittedText)) {
                lastAutoFixOriginal = null;
                lastAutoFixCommittedLen = 0;
                lastAutoFixCommittedText = null;
            }
            if (lastSwipedCommittedText != null && !textBeforeCursorMatches(ic, lastSwipedCommittedText)) {
                lastSwipedTotalChars = 0;
                lastSwipedCommittedText = null;
                lastSwipedHadLeadingSpace = false;
            }
            if (lastAutoTrailingSpace && !textBeforeCursorMatches(ic, " ")) {
                lastAutoTrailingSpace = false;
            }
        }

        if (voiceComposingActive && candidatesStart == -1 && candidatesEnd == -1 && selectionChanged) {
            voiceComposingActive = false;
        }

        if (keyboardView != null && !voiceComposingActive) {
            updateAutoCaps(false);
            if (lastSwipedTotalChars == 0) {
                refreshSuggestions();
            }
        }
    }

    private void syncNavBarColor() {
        try {
            Dialog d = getWindow();
            if (d != null) {
                Window w = d.getWindow();
                if (w != null && prefs != null) {
                    w.setNavigationBarColor(prefs.getTheme().deckBg);
                    if (Build.VERSION.SDK_INT >= 29) {
                        w.setNavigationBarContrastEnforced(false);
                    }
                    if (Build.VERSION.SDK_INT >= 30) {
                        WindowInsetsController wic = w.getInsetsController();
                        if (wic != null) {
                            wic.setSystemBarsAppearance(0, WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
                        }
                    } else {
                        View decor = w.getDecorView();
                        if (decor != null) {
                            int vis = decor.getSystemUiVisibility();
                            decor.setSystemUiVisibility(vis & ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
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
    }

    @Override
    public void onSwipeGesture(float[] xs, float[] ys, int count, float keyWidth, int shiftSnapshot) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null || swipeDecoder == null || wordEngine == null) return;

        finishVoiceComposingIfActive(ic);

        List<String> rawCandidates = swipeDecoder.decode(xs, ys, count, keyWidth, wordEngine.getUserBoostSnapshot());
        if (rawCandidates == null || rawCandidates.isEmpty()) return;

        List<String> formatted = new ArrayList<>(rawCandidates.size());
        for (String w : rawCandidates) {
            formatted.add(applyShiftCase(w, shiftSnapshot));
        }

        String best = formatted.get(0);
        boolean allowAutoSpacing = !isPasswordField && !isUrlOrEmail && !isTerminalField;
        boolean needLeadSpace = allowAutoSpacing && shouldInsertLeadingSpace(ic);
        boolean addTrailSpace = allowAutoSpacing;
        String toCommit = (needLeadSpace ? " " : "") + best + (addTrailSpace ? " " : "");
        ic.commitText(toCommit, 1);

        clearUndoAndSwipeState();
        lastSwipedTotalChars = toCommit.length();
        lastSwipedCommittedText = toCommit;
        lastSwipedHadLeadingSpace = needLeadSpace;
        lastAutoTrailingSpace = addTrailSpace;
        lastSwipedShiftState = shiftSnapshot;
        undoCommitUptimeMs = SystemClock.uptimeMillis();
        lastSpaceMs = 0L;

        if (!isPasswordField && !isTerminalField && !isNoSuggestionsField) {
            wordEngine.learnWord(rawCandidates.get(0));
            if (!lastCommittedWord.isEmpty()) {
                wordEngine.learnBigram(lastCommittedWord, rawCandidates.get(0));
            }
            lastCommittedWord = rawCandidates.get(0);
        }

        if (shiftState == RedlineKeyboardView.SHIFT_ONCE) {
            shiftState = RedlineKeyboardView.SHIFT_OFF;
            shiftFromAutoCaps = false;
            if (keyboardView != null) keyboardView.setShiftState(shiftState);
        }

        if (keyboardView != null) {
            if (isPasswordField || isNoSuggestionsField || !prefs.isSuggestionsEnabled()) {
                keyboardView.setSuggestions(Collections.emptyList(), null);
            } else {
                keyboardView.setSuggestions(formatted, null);
            }
        }
    }

    private boolean shouldInsertLeadingSpace(InputConnection ic) {
        CharSequence before = safeGetTextBeforeCursor(ic, 2);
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
                voiceComposingNeedSpace = shouldInsertLeadingSpace(ic);
                voiceComposingActive = true;
            }
            try {
                ic.setComposingText((voiceComposingNeedSpace ? " " : "") + partialText, 1);
            } catch (Throwable ignored) {}
        }
    }

    @Override
    public void onVoiceFinal(String formattedText) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null || formattedText == null || formattedText.isEmpty()) return;

        // Dedupe guard against duplicate OEM recognizer callbacks within 700ms
        long now = SystemClock.uptimeMillis();
        if (formattedText.equals(lastVoiceFinalText) && (now - lastVoiceFinalMs) < 700L) {
            clearVoiceComposing(ic);
            return;
        }
        lastVoiceFinalText = formattedText;
        lastVoiceFinalMs = now;

        String out = formattedText;
        if (shiftState == RedlineKeyboardView.SHIFT_LOCK) {
            out = out.toUpperCase(Locale.US);
        } else if (shiftState == RedlineKeyboardView.SHIFT_ONCE && Character.isLetter(out.charAt(0))) {
            out = Character.toUpperCase(out.charAt(0)) + out.substring(1);
        }

        boolean allowAutoSpace = !isTerminalField && !isUrlOrEmail && !isPasswordField;
        boolean needSpace = voiceComposingActive
                ? voiceComposingNeedSpace
                : (allowAutoSpace
                    && shouldInsertLeadingSpace(ic)
                    && !out.startsWith(".") && !out.startsWith(",")
                    && !out.startsWith("!") && !out.startsWith("?")
                    && !out.startsWith(";") && !out.startsWith(":"));

        // commitText cleanly replaces active composing text ONCE with zero duplication
        voiceComposingActive = false;
        boolean addTrail = allowAutoSpace && !out.endsWith("\n") && !out.endsWith(" ");
        ic.commitText((needSpace ? " " : "") + out + (addTrail ? " " : ""), 1);

        clearUndoAndSwipeState();
        lastAutoTrailingSpace = addTrail;
        undoCommitUptimeMs = now;
        lastSpaceMs = 0L;

        if (shiftState == RedlineKeyboardView.SHIFT_ONCE) {
            shiftState = RedlineKeyboardView.SHIFT_OFF;
            shiftFromAutoCaps = false;
            if (keyboardView != null) keyboardView.setShiftState(shiftState);
        }
        updateAutoCaps(false);
        refreshSuggestions();
    }

    @Override
    public void onVoicePermissionNeeded() {
        if (keyboardView != null) {
            keyboardView.showTransientBanner("GRANT MIC ACCESS...");
        }
        try {
            Intent i = new Intent(this, VoiceCaptureActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            startActivity(i);
        } catch (Throwable ignored) {}
    }

    @Override
    public void onVoiceNeedForegroundFallback() {
        clearVoiceComposing(getCurrentInputConnection());
        try {
            Intent i = new Intent(this, VoiceCaptureActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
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

    @Override
    public void onKeyPress(KeySpec key, boolean shifted) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null || key == null) return;

        finishVoiceComposingIfActive(ic);
        lastSwipedTotalChars = 0;
        lastSwipedCommittedText = null;
        lastSwipedHadLeadingSpace = false;

        switch (key.code) {
            case KeySpec.CODE_ESC:
                sendHardwareKey(ic, KeyEvent.KEYCODE_ESCAPE, currentMeta());
                clearOneShotMods();
                return;
            case KeySpec.CODE_TAB:
                sendHardwareKey(ic, KeyEvent.KEYCODE_TAB, currentMeta());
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
            case KeySpec.CODE_PASTE:
                handlePaste(ic);
                return;
            case KeySpec.CODE_COPY:
                ic.performContextMenuAction(android.R.id.copy);
                return;
            case KeySpec.CODE_SELECT_ALL:
                ic.performContextMenuAction(android.R.id.selectAll);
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
        ic.commitText(out, 1);
        lastSpaceMs = 0L;

        if (shiftState == RedlineKeyboardView.SHIFT_ONCE) {
            shiftState = RedlineKeyboardView.SHIFT_OFF;
            shiftFromAutoCaps = false;
            if (keyboardView != null) keyboardView.setShiftState(shiftState);
        }
        refreshSuggestions();
    }

    private void handlePaste(InputConnection ic) {
        clearUndoAndSwipeState();
        boolean pasted = false;
        try {
            pasted = ic.performContextMenuAction(android.R.id.paste);
        } catch (Throwable ignored) {}
        if (!pasted && clipboardStore != null) {
            String latest = clipboardStore.getLatestText();
            if (latest != null && !latest.isEmpty()) {
                ic.commitText(latest, 1);
            }
        }
        lastSpaceMs = 0L;
        updateAutoCaps(false);
        refreshSuggestions();
    }

    private static boolean isSentenceOrClausePunct(char c) {
        return c == '.' || c == ',' || c == '!' || c == '?' || c == ';' || c == ':';
    }

    private void handlePunctuation(InputConnection ic, String punct) {
        // Absorb verified auto-trailing space from swipe / suggestion / voice so "hello " + "." -> "hello. "
        if (lastAutoTrailingSpace && !isTerminalField && !isUrlOrEmail && !isPasswordField
                && canAbsorbTrailingSpace(ic)) {
            ic.beginBatchEdit();
            try {
                ic.deleteSurroundingText(1, 0);
                ic.commitText(punct + " ", 1);
            } finally {
                ic.endBatchEdit();
            }
            clearUndoAndSwipeState();
            lastSpaceMs = 0L;
            resetOneShotShift();
            updateAutoCaps(false);
            refreshSuggestions();
            return;
        }

        lastAutoTrailingSpace = false;
        ic.beginBatchEdit();
        try {
            maybeAutoCorrectCurrentWord(ic, punct);
            ic.commitText(punct, 1);
        } finally {
            ic.endBatchEdit();
        }
        lastSpaceMs = 0L;
        resetOneShotShift();
        updateAutoCaps(false);
        refreshSuggestions();
    }

    private boolean canAbsorbTrailingSpace(InputConnection ic) {
        CharSequence before = safeGetTextBeforeCursor(ic, 2);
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

        finishVoiceComposingIfActive(ic);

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
        ic.commitText(text, 1);
        lastSpaceMs = 0L;
        resetOneShotShift();
        updateAutoCaps(false);
        refreshSuggestions();
    }

    @Override
    public void onDeleteChar() {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        lastSpaceMs = 0L;

        if (voiceComposingActive) {
            clearVoiceComposing(ic);
            return;
        }

        if (ctrlActive || altActive) {
            sendHardwareKey(ic, KeyEvent.KEYCODE_DEL, currentMeta());
            clearOneShotMods();
            clearUndoAndSwipeState();
            return;
        }

        // If user has an active selection range, delete the selection cleanly (never trigger undo)
        CharSequence selected = safeGetSelectedText(ic);
        if (selected != null && selected.length() > 0) {
            clearUndoAndSwipeState();
            ic.commitText("", 1);
            updateAutoCaps(false);
            refreshSuggestions();
            return;
        }

        // 1-tap Backspace undo of last AI auto-correction (strictly verified against text before cursor!)
        if (lastAutoFixOriginal != null && lastAutoFixCommittedLen > 0 && !isTerminalField
                && lastAutoFixCommittedText != null
                && textBeforeCursorMatches(ic, lastAutoFixCommittedText)) {
            String restore = lastAutoFixOriginal;
            int delLen = lastAutoFixCommittedLen;
            clearUndoAndSwipeState();

            ic.beginBatchEdit();
            try {
                ic.deleteSurroundingText(delLen, 0);
                ic.commitText(restore, 1);
            } finally {
                ic.endBatchEdit();
            }
            if (!isPasswordField && !isTerminalField && !isNoSuggestionsField) {
                wordEngine.learnWord(restore);
                wordEngine.learnWord(restore);
            }
            updateAutoCaps(false);
            refreshSuggestions();
            return;
        }

        // 1-tap undo of entire last swiped word (strictly verified against text before cursor!)
        if (lastSwipedTotalChars > 0 && !isTerminalField
                && lastSwipedCommittedText != null
                && textBeforeCursorMatches(ic, lastSwipedCommittedText)) {
            int delLen = lastSwipedTotalChars;
            clearUndoAndSwipeState();
            ic.deleteSurroundingText(delLen, 0);
            updateAutoCaps(false);
            refreshSuggestions();
            return;
        }

        clearUndoAndSwipeState();

        if (isTerminalField) {
            sendHardwareKey(ic, KeyEvent.KEYCODE_DEL, currentMeta());
            return;
        }

        // Delete full grapheme / emoji cluster (surrogate pairs, VS-16, ZWJ sequences) cleanly
        CharSequence before = safeGetTextBeforeCursor(ic, 16);
        if (before == null || before.length() == 0) {
            sendHardwareKey(ic, KeyEvent.KEYCODE_DEL, 0);
        } else {
            int delLen = computeLastGraphemeLength(before);
            ic.deleteSurroundingText(delLen, 0);
        }
        updateAutoCaps(false);
        refreshSuggestions();
    }

    private static int computeLastGraphemeLength(CharSequence text) {
        int end = text.length();
        if (end <= 0) return 0;
        int idx = end;

        // Step back over one code point, plus any variation selectors / combining marks / skin tones / ZWJ chains
        while (idx > 0) {
            int cp = Character.codePointBefore(text, idx);
            int charCount = Character.charCount(cp);
            idx -= charCount;

            // Regional indicator pair (country flags)
            if (isRegionalIndicator(cp) && idx > 0) {
                int prevCp = Character.codePointBefore(text, idx);
                if (isRegionalIndicator(prevCp)) {
                    idx -= Character.charCount(prevCp);
                }
                break;
            }

            // Variation selectors, combining marks, skin-tone modifiers, keycap enclosing mark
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
        lastSpaceMs = 0L;
        clearVoiceComposing(ic);
        clearUndoAndSwipeState();

        if (isTerminalField) {
            sendHardwareKey(ic, KeyEvent.KEYCODE_W, KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_LEFT_ON);
            return;
        }

        CharSequence selected = safeGetSelectedText(ic);
        if (selected != null && selected.length() > 0) {
            ic.commitText("", 1);
            updateAutoCaps(false);
            refreshSuggestions();
            return;
        }

        CharSequence before = safeGetTextBeforeCursor(ic, 48);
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
            ic.deleteSurroundingText(count, 0);
        }
        updateAutoCaps(false);
        refreshSuggestions();
    }

    @Override
    public void onCursorMove(int delta) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null || delta == 0) return;
        finishVoiceComposingIfActive(ic);
        clearUndoAndSwipeState();
        lastSpaceMs = 0L;
        int kc = delta > 0 ? KeyEvent.KEYCODE_DPAD_RIGHT : KeyEvent.KEYCODE_DPAD_LEFT;
        int steps = Math.abs(delta);
        for (int i = 0; i < steps; i++) {
            sendHardwareKey(ic, kc, 0);
        }
    }

    @Override
    public void onSuggestionPicked(String word) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null || word == null || word.isEmpty()) return;

        finishVoiceComposingIfActive(ic);

        boolean allowAutoSpace = !isPasswordField && !isUrlOrEmail && !isTerminalField;

        // Swapping a freshly swiped word with an alternate candidate (strictly verified!)
        if (lastSwipedTotalChars > 0 && lastSwipedCommittedText != null
                && textBeforeCursorMatches(ic, lastSwipedCommittedText)) {
            int delLen = lastSwipedTotalChars;
            boolean hadLead = lastSwipedHadLeadingSpace;
            int snapShift = lastSwipedShiftState;
            String replacement = (hadLead ? " " : "") + applyShiftCase(word, snapShift) + (allowAutoSpace ? " " : "");

            ic.beginBatchEdit();
            try {
                ic.deleteSurroundingText(delLen, 0);
                ic.commitText(replacement, 1);
            } finally {
                ic.endBatchEdit();
            }

            lastSwipedTotalChars = replacement.length();
            lastSwipedCommittedText = replacement;
            lastAutoTrailingSpace = allowAutoSpace;
            undoCommitUptimeMs = SystemClock.uptimeMillis();
            if (!isPasswordField && !isTerminalField && !isNoSuggestionsField) {
                wordEngine.learnWord(word);
                lastCommittedWord = word;
            }
            return;
        }

        clearUndoAndSwipeState();
        String cur = getCurrentWordBeforeCursor(ic);
        boolean needLeadSpace = allowAutoSpace && cur.isEmpty() && shouldInsertLeadingSpace(ic);
        String toCommit = (needLeadSpace ? " " : "") + word + (allowAutoSpace ? " " : "");

        ic.beginBatchEdit();
        try {
            if (!cur.isEmpty()) {
                ic.deleteSurroundingText(cur.length(), 0);
            }
            ic.commitText(toCommit, 1);
        } finally {
            ic.endBatchEdit();
        }

        lastAutoTrailingSpace = allowAutoSpace;
        undoCommitUptimeMs = SystemClock.uptimeMillis();
        lastSpaceMs = 0L;

        if (!isPasswordField && !isTerminalField && !isNoSuggestionsField) {
            wordEngine.learnWord(word);
            if (!lastCommittedWord.isEmpty()) {
                wordEngine.learnBigram(lastCommittedWord, word);
            }
            lastCommittedWord = word;
        }
        resetOneShotShift();
        updateAutoCaps(false);
        refreshSuggestions();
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
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.showInputMethodPicker();
        } catch (Throwable ignored) {}
    }

    @Override
    public void onHaptic(boolean light) {
        if (prefs == null || vibrator == null) return;
        int ms = prefs.getHapticMs();
        if (ms <= 0) return;
        try {
            if (!vibrator.hasVibrator()) return;
            int dur = light ? Math.max(4, (int) (ms * 0.7f)) : ms;
            if (Build.VERSION.SDK_INT >= 26) {
                int amp = vibrator.hasAmplitudeControl()
                        ? (light ? 95 : 175)
                        : VibrationEffect.DEFAULT_AMPLITUDE;
                vibrator.vibrate(VibrationEffect.createOneShot(dur, amp));
            } else {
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

    @Override
    public List<String> getSnippets() {
        return prefs != null ? prefs.getSnippets() : Collections.emptyList();
    }

    private void maybeAutoCorrectCurrentWord(InputConnection ic, String trailingStr) {
        lastAutoFixOriginal = null;
        lastAutoFixCommittedLen = 0;
        lastAutoFixCommittedText = null;
        if (prefs == null || !prefs.isAutoCorrectEnabled()
                || isPasswordField || isTerminalField || isUrlOrEmail || isNoSuggestionsField) {
            return;
        }
        String typed = getCurrentWordBeforeCursor(ic);
        if (typed.isEmpty()) return;
        String fixed = wordEngine.autoCorrect(typed);
        if (fixed != null && !fixed.equals(typed)) {
            ic.deleteSurroundingText(typed.length(), 0);
            ic.commitText(fixed, 1);
            String trail = trailingStr != null ? trailingStr : "";
            lastAutoFixOriginal = typed;
            lastAutoFixCommittedText = fixed + trail;
            lastAutoFixCommittedLen = lastAutoFixCommittedText.length();
            undoCommitUptimeMs = SystemClock.uptimeMillis();
            if (!lastCommittedWord.isEmpty()) {
                wordEngine.learnBigram(lastCommittedWord, fixed);
            }
            lastCommittedWord = fixed;
        } else {
            if (typed.length() >= 2) wordEngine.learnWord(typed);
            if (!lastCommittedWord.isEmpty()) {
                wordEngine.learnBigram(lastCommittedWord, typed);
            }
            lastCommittedWord = typed;
        }
    }

    private void handleSpace(InputConnection ic) {
        long now = SystemClock.uptimeMillis();
        lastAutoTrailingSpace = false;

        if (prefs.isDoubleSpaceDotEnabled() && !isTerminalField && !isUrlOrEmail && !isPasswordField
                && lastSpaceMs > 0L && (now - lastSpaceMs) < 380L) {
            CharSequence before = safeGetTextBeforeCursor(ic, 3);
            if (before != null && before.length() >= 2
                    && before.charAt(before.length() - 1) == ' ') {
                char prev = before.charAt(before.length() - 2);
                if (Character.isLetterOrDigit(prev) || prev == ')' || prev == ']' || prev == '"') {
                    ic.beginBatchEdit();
                    try {
                        ic.deleteSurroundingText(1, 0);
                        ic.commitText(". ", 1);
                    } finally {
                        ic.endBatchEdit();
                    }
                    clearUndoAndSwipeState();
                    lastSpaceMs = 0L;
                    updateAutoCaps(false);
                    refreshSuggestions();
                    return;
                }
            }
        }

        if (tryExpandShortcut(ic)) {
            lastSpaceMs = 0L;
            updateAutoCaps(false);
            refreshSuggestions();
            return;
        }

        ic.beginBatchEdit();
        try {
            maybeAutoCorrectCurrentWord(ic, " ");
            ic.commitText(" ", 1);
        } finally {
            ic.endBatchEdit();
        }
        lastSpaceMs = now;
        updateAutoCaps(false);
        refreshSuggestions();
    }

    // ◈ Text shortcuts (";key text" snippets). Cached; rebuilt when snippets change.
    private java.util.Map<String, String> shortcutCache = null;

    private java.util.Map<String, String> shortcuts() {
        java.util.Map<String, String> m = shortcutCache;
        if (m == null) {
            m = new java.util.HashMap<>();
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

    /** ";key" right before the cursor + Space → the shortcut's text. ⌫ right after restores ";key". */
    private boolean tryExpandShortcut(InputConnection ic) {
        if (isTerminalField || isPasswordField || isUrlOrEmail) return false;
        java.util.Map<String, String> map = shortcuts();
        if (map.isEmpty()) return false;
        CharSequence before = safeGetTextBeforeCursor(ic, 20);
        if (before == null || before.length() < 2) return false;
        int i = before.length();
        while (i > 0 && !Character.isWhitespace(before.charAt(i - 1))) i--;
        String token = before.subSequence(i, before.length()).toString();
        if (token.length() < 2 || token.charAt(0) != ';') return false;
        String body = map.get(token.substring(1).toLowerCase(Locale.US));
        if (body == null) return false;
        char last = body.charAt(body.length() - 1);
        String insert = (Character.isWhitespace(last) || last == ':' || last == '/') ? body : body + " ";
        ic.beginBatchEdit();
        try {
            ic.deleteSurroundingText(token.length(), 0);
            ic.commitText(insert, 1);
        } finally {
            ic.endBatchEdit();
        }
        clearUndoAndSwipeState();
        lastAutoFixOriginal = token;
        lastAutoFixCommittedText = insert;
        lastAutoFixCommittedLen = insert.length();
        undoCommitUptimeMs = SystemClock.uptimeMillis();
        return true;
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
            try {
                ic.finishComposingText();
            } catch (Throwable ignored) {}
            boolean handled = false;
            try {
                handled = ic.performEditorAction(imeActionId);
            } catch (Throwable ignored) {}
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
            ic.commitText("\n", 1);
        } else {
            sendHardwareKey(ic, KeyEvent.KEYCODE_ENTER, 0);
        }

        clearOneShotMods();
        resetOneShotShift();
        updateAutoCaps(false);
        refreshSuggestions();
    }

    private void updateAutoCaps(boolean forceReset) {
        if (keyboardView == null || prefs == null) return;
        if (shiftState == RedlineKeyboardView.SHIFT_LOCK) return;

        // Never overwrite an explicit manual Shift tap during async onUpdateSelection callbacks!
        if (!forceReset && shiftState == RedlineKeyboardView.SHIFT_ONCE && !shiftFromAutoCaps) {
            return;
        }

        if (!prefs.isAutoCapsEnabled() || isPasswordField || isTerminalField || isUrlOrEmail || isNoSuggestionsField) {
            if (forceReset || shiftFromAutoCaps) {
                shiftState = RedlineKeyboardView.SHIFT_OFF;
                shiftFromAutoCaps = false;
                keyboardView.setShiftState(shiftState);
            }
            return;
        }

        InputConnection ic = getCurrentInputConnection();
        EditorInfo ei = getCurrentInputEditorInfo();
        if (ic == null || ei == null) return;

        int capModes = ei.inputType & (TextUtils.CAP_MODE_CHARACTERS
                | TextUtils.CAP_MODE_WORDS
                | TextUtils.CAP_MODE_SENTENCES);
        if (capModes == 0 && (ei.inputType & InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_TEXT) {
            capModes = TextUtils.CAP_MODE_SENTENCES;
        }

        int caps = 0;
        try {
            caps = ic.getCursorCapsMode(capModes);
        } catch (Throwable ignored) {}

        // Fallback for WebViews / custom EditTexts where getCursorCapsMode returns 0 at sentence boundaries
        if (caps == 0 && (capModes & TextUtils.CAP_MODE_SENTENCES) != 0) {
            CharSequence before = safeGetTextBeforeCursor(ic, 4);
            if (before != null) {
                int len = before.length();
                if (len == 0 && currentSelStart == 0) {
                    caps = TextUtils.CAP_MODE_SENTENCES;
                } else if (len >= 1 && before.charAt(len - 1) == '\n') {
                    caps = TextUtils.CAP_MODE_SENTENCES;
                } else if (len >= 2 && before.charAt(len - 1) == ' ') {
                    char prev = before.charAt(len - 2);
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
        if (isPasswordField || !prefs.isSuggestionsEnabled()) {
            keyboardView.setSuggestions(Collections.emptyList(), null);
            return;
        }
        if (isNoSuggestionsField) {
            keyboardView.setSuggestions(Collections.emptyList(),
                    clipboardStore != null ? clipboardStore.getLatestText() : null);
            return;
        }
        InputConnection ic = getCurrentInputConnection();
        String word = ic != null ? getCurrentWordBeforeCursor(ic) : "";
        if (word.length() >= 1) {
            List<String> list = wordEngine.suggest(word,
                    prefs.isAutoCorrectEnabled() && !isTerminalField && !isUrlOrEmail);
            keyboardView.setSuggestions(list, null);
        } else if (prefs.isNextWordEnabled() && !isTerminalField && !isUrlOrEmail) {
            String prev = getPreviousCompletedWord(ic);
            boolean cap = (shiftState != RedlineKeyboardView.SHIFT_OFF);
            List<String> nexts = wordEngine.predictNextWords(prev, cap);
            keyboardView.setSuggestions(nexts, null);
        } else {
            keyboardView.setSuggestions(Collections.emptyList(),
                    clipboardStore != null ? clipboardStore.getLatestText() : null);
        }
    }

    private String getPreviousCompletedWord(InputConnection ic) {
        if (ic == null) return "";
        CharSequence before = safeGetTextBeforeCursor(ic, 40);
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

    private String getCurrentWordBeforeCursor(InputConnection ic) {
        CharSequence before = safeGetTextBeforeCursor(ic, 32);
        if (before == null || before.length() == 0) return "";
        int i = before.length();
        while (i > 0) {
            char c = before.charAt(i - 1);
            if (Character.isLetter(c) || c == '\'') i--;
            else break;
        }
        return before.subSequence(i, before.length()).toString();
    }

    private static CharSequence safeGetTextBeforeCursor(InputConnection ic, int n) {
        if (ic == null || n <= 0) return null;
        try {
            return ic.getTextBeforeCursor(n, 0);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static CharSequence safeGetSelectedText(InputConnection ic) {
        if (ic == null) return null;
        try {
            return ic.getSelectedText(0);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean textBeforeCursorMatches(InputConnection ic, String expected) {
        if (ic == null || expected == null || expected.isEmpty()) return false;
        CharSequence before = safeGetTextBeforeCursor(ic, expected.length());
        return before != null && before.length() == expected.length()
                && expected.contentEquals(before);
    }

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
        int flags = KeyEvent.FLAG_SOFT_KEYBOARD | KeyEvent.FLAG_KEEP_TOUCH_MODE;
        try {
            ic.sendKeyEvent(new KeyEvent(
                    downTime, downTime, KeyEvent.ACTION_DOWN, keyCode, 0, normMeta,
                    KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags, InputDevice.SOURCE_KEYBOARD));
            ic.sendKeyEvent(new KeyEvent(
                    downTime, downTime, KeyEvent.ACTION_UP, keyCode, 0, normMeta,
                    KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags, InputDevice.SOURCE_KEYBOARD));
        } catch (Throwable ignored) {}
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
