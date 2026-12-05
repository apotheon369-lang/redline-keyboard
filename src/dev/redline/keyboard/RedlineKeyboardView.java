package dev.redline.keyboard;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Insets;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RecordingCanvas;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.DisplayCutout;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.OverScroller;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Redline Keyboard v4.0.0 APEX 120Hz Hardware-Accelerated Neon Canvas View.
 *
 * Features:
 * - Static idle-deck RenderNode (API 29+) / Bitmap cache with dirty-key overlay compositing
 * - Pre-baked per-key, toolbar, suggestion, and panel glyph metrics (zero per-frame HarfBuzz churn)
 * - 12-slot dt-normalized spring keycap micro-depression/rebound & ease-out-cubic afterglow ring
 * - Time-aged velocity-tapered neon plasma swipe ribbon with squared-distance sampling & rewind()
 * - Vsync-native 120Hz Voice HUD equalizer with Paint.breakText() tail clipping
 * - Inertial OverScroller + VelocityTracker inline panels with contiguous >=44dp hitboxes & neon scrollbar
 * - Zero-alloc pooled toolbar buttons, suggestion chips, and hoisted Ultron Menu tables
 */
public final class RedlineKeyboardView extends ViewGroup {

    public interface Listener {
        void onKeyPress(KeySpec key, boolean shifted);
        void onCommitText(String text);
        void onWritingKey(String before, String after);
        void onOutdent();
        void onDeleteChar();
        void onDeleteWord();
        void onCursorMove(int delta);
        void onTextEditingAction(RedlineTextEditingPanel.Action action, boolean selecting);
        void onSuggestionPicked(String word);
        void onSwipeGesture(float[] xs, float[] ys, int count, float keyWidth, int shiftState);
        void onKeyGeometryChanged(float[] centersX, float[] centersY, float keyWidth);
        void onVoiceToggle();
        void onLinkGrab();
        void onShiftToggle();
        void onShiftLock();
        void onCtrlToggle();
        void onAltToggle();
        void onLayerSwitch(KeyboardLayouts.Layer layer);
        void onOpenSettings();
        void onSwitchIme();
        void onHaptic(boolean light);
        List<String> getClipboardItems();
        boolean isClipPinned(String item);
        void onToggleClipPin(String item);
        void onClearRecentClips();
        List<String> getSnippets();
    }

    public enum PanelMode {
        NONE,
        CLIPBOARD,
        SNIPPETS,
        EMOJI,
        TOOLS,
        MATH,
        MARKDOWN,
        EDITING,
        ULTRON_MENU,
        ARCADE,
        ARCADE2
    }

    public static final int SHIFT_OFF = 0;
    public static final int SHIFT_ONCE = 1;
    public static final int SHIFT_LOCK = 2;

    private static final int MAX_SWIPE_PTS = 256;
    private static final int MAX_GLOW_SLOTS = 12;
    private static final float TOOLBAR_HEIGHT_DP = 48f;
    private static final long SWIPE_TAIL_LIFE_MS = 220L;
    private static final long SWIPE_FADE_MS = 220L;
    private static final int SWIPE_TAPER_BUCKETS = 8;

    // Hoisted Ultron Menu static tables (zero per-frame array/String allocation)
    private static final String[] ULTRON_TAB_LABELS = { "ARCADE", "TOOLS", "FX & SFX" };
    private static final String[] ULTRON_TOOL_TITLES = {
            "🔐 GEN PASS",
            "🕒 TIMESTAMP",
            "🔑 HEX TOKEN",
            "🧹 CLEAR CLIPS",
            "⌨ TERMINAL DECK",
            "✕ BACK TO KEYS"
    };
    private static final String[] ULTRON_TOOL_SUBS = {
            "16-char strong password",
            "Insert ISO timestamp",
            "12-byte random hex",
            "Wipe recent clipboard",
            "OFF · Show >_ dev strip",
            "Resume typing"
    };
    private static final String ULTRON_DEV_ON_SUB = "ON · Hide >_ dev strip";
    private static final int[] ULTRON_TOOL_ACCENTS = {
            0xFF00E5FF,
            0xFF2BFF8C,
            0xFFFFE14A,
            0xFFFF2A44,
            0xFFFF3DF0,
            0xFFFF8FA3
    };
    private static final String[] ULTRON_FX_SUBS = {
            "Tap to cycle SFX profile",
            "Glide typing engine",
            "Tap for strong pulse test",
            "Resume typing"
    };
    private static final int[] ULTRON_FX_ACCENTS = {
            0xFFFF2A44,
            0xFF2BFF8C,
            0xFF00E5FF,
            0xFFFF8FA3
    };
    private static final String ULTRON_SWIPE_ON = "⚡ SWIPE: ON";
    private static final String ULTRON_SWIPE_OFF = "⚡ SWIPE: OFF";
    private static final String ULTRON_HAPTICS_TITLE = "📳 HAPTICS";
    private static final String ULTRON_BACK_TITLE = "✕ BACK TO KEYS";

    private final float dp;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private RedlineSoundEngine soundEngine;
    private RedlinePrefs prefsRef;
    private RedlineArcadeGame arcadeGame;
    private RedlineSideScrollerGame sideScrollerGame;
    private final RectF[] ultronMenuRects = new RectF[6];
    private final RectF[] ultronTabRects = new RectF[3];
    private int ultronMenuTab = 0;
    private boolean ultronHyperMode = false;
    private String cachedSoundProfileLabel = null;
    private String cachedSoundCardTitle = "🔊 SOUND: SITH";

    public void setSoundEngine(RedlineSoundEngine engine) {
        this.soundEngine = engine;
        this.cachedSoundProfileLabel = null;
    }

    private Listener listener;

    // Theme, Font & settings
    private RedlineTheme theme = RedlineTheme.REDLINE_CRIMSON;
    private Typeface keyTypeface = Typeface.SANS_SERIF;
    private Typeface enochianTypeface;
    private Typeface rlyehTypeface;
    private boolean enochianLoadAttempted = false;
    private boolean rlyehLoadAttempted = false;
    private Typeface mathTypeface;
    private boolean mathLoadAttempted = false;

    /** PUA script glyphs need the Sanctum fonts; one-shot load flags prevent per-frame AssetManager retries. */
    private Typeface faceFor(String s, Typeface fallback) {
        if (s == null || s.isEmpty()) return fallback;
        int cp = s.codePointAt(0);
        if (KeyboardLayouts.isEnochian(cp)) {
            if (!enochianLoadAttempted) {
                enochianLoadAttempted = true;
                enochianTypeface = loadAssetFace("fonts/SanctumEnochian.otf");
            }
            return enochianTypeface != null ? enochianTypeface : fallback;
        }
        if (KeyboardLayouts.isRlyeh(cp)) {
            if (!rlyehLoadAttempted) {
                rlyehLoadAttempted = true;
                rlyehTypeface = loadAssetFace("fonts/SanctumRlyeh.otf");
            }
            return rlyehTypeface != null ? rlyehTypeface : fallback;
        }
        return fallback;
    }

    private Typeface loadAssetFace(String path) {
        try {
            return Typeface.createFromAsset(getContext().getAssets(), path);
        } catch (Throwable t) {
            return null;
        }
    }

    private Typeface uiTypeface = Typeface.MONOSPACE;
    private Typeface devBarTypeface = null;   // optional separate font for the ESC/TAB/CTRL bar
    private float fontScale = 1.05f;
    private Typeface toolbarTypeface = Typeface.MONOSPACE;
    private RedlineToolbar[] toolbarSlots = RedlineToolbar.DEFAULTS;
    private int toolbarStyle;
    private boolean heavyKeyGlyphs;
    private float neonFactor = 0.82f; // 0..1
    private int heightPct = 104;
    private int keyRadiusDp = 6;
    private final KeySkin skin;
    private boolean showAltHints = true;
    private boolean numberRow = true;
    private boolean swipeTypingEnabled = true;
    private boolean swipeUpSym = true;
    private boolean spaceCursor = true;
    private boolean showKeyPopup = true;
    private boolean suggestionsEnabled = true;
    private boolean passwordMode = false;
    private boolean incognito = false;   // ◐ shown on the settings button while nothing is learned

    public void setIncognito(boolean on) {
        if (incognito == on) return;
        incognito = on;
        layoutToolbar(getWidth());
        markDeckDirty();
        invalidate();
    }

    // Pre-allocated KeySpecs for altCode action dispatch (zero per-press allocation)
    private static final KeySpec ALT_SPEC_CTRL_C = KeySpec.special(KeySpec.CODE_CTRL_C, "^C", null, 1f, false);
    private static final KeySpec ALT_SPEC_SHIFT_TAB = KeySpec.special(KeySpec.CODE_SHIFT_TAB, "S-TAB", null, 1f, false);
    private static final KeySpec ALT_SPEC_PAGE_UP = KeySpec.special(KeySpec.CODE_PAGE_UP, "PGUP", null, 1f, false);
    private static final KeySpec ALT_SPEC_PAGE_DOWN = KeySpec.special(KeySpec.CODE_PAGE_DOWN, "PGDN", null, 1f, false);
    private static final KeySpec ALT_SPEC_WORD_LEFT = KeySpec.special(KeySpec.CODE_WORD_LEFT, "W←", null, 1f, false);
    private static final KeySpec ALT_SPEC_WORD_RIGHT = KeySpec.special(KeySpec.CODE_WORD_RIGHT, "W→", null, 1f, false);
    private static final KeySpec ALT_SPEC_COPY = KeySpec.special(KeySpec.CODE_COPY, "CPY", null, 1f, false);

    private int alphaVariant = KeyboardLayouts.ALPHA_STANDARD;

    // Edge-to-edge WindowInsets (Android 14/15 gesture pill, nav bar, landscape cutouts)
    private int systemNavBottomPx = 0;
    private int systemLeftInsetPx = 0;
    private int systemRightInsetPx = 0;

    // Live IME state
    private KeyboardLayouts.Layer currentLayer = KeyboardLayouts.Layer.ALPHA;
    /** Full-keyboard script mode (toolbar SCRIPT button): 0 Latin, 1 Enochian, 2 R'lyehian. Persisted. */
    private int scriptMode = -1;
    private static final String SCRIPT_PREFS = "redline_script_mode";
    private static final String[] SCRIPT_BTN_LABELS = {
            "ABC", "\uE005\uE000\uE001", "\uE100\uE106\uE10C"};
    private PanelMode panelMode = PanelMode.NONE;
    private boolean devBarVisible = false;
    private int shiftState = SHIFT_OFF;
    private boolean ctrlActive = false;
    private boolean altActive = false;
    private String actionLabel = "↵";
    private List<String> suggestions = Collections.emptyList();
    private String quickPastePreview = null;

    // Live AI Voice HUD state (vsync-driven, zero Handler polling)
    private boolean voiceListening = false;
    private String voiceStatusText = "";
    private String voicePartialText = "";
    private String transientBanner = null;
    private final float[] voiceBars = new float[14];
    private final RectF voiceStopRect = new RectF();
    private float targetRms = 0.15f;

    // Layout geometry
    private List<List<KeySpec>> rows = new ArrayList<>();
    private final List<List<KeyMetric>> rowMetrics = new ArrayList<>();
    private final List<KeySpec> devBarKeys = KeyboardLayouts.buildDevBar();
    private final KeyMetric[] devBarMetrics;
    private final RectF toolbarRect = new RectF();
    private final RectF keyAreaRect = new RectF();
    private float keyRowHeight = 0f;
    private int keyRowCount = 0;
    private final RedlineTextEditingPanel textEditingPanel;
    private final Button textEditingShortcut;
    private final Rect textEditingShortcutBounds = new Rect();

    // Pooled toolbar buttons, suggestion chips, and panel tabs (zero-alloc on keystroke)
    private final List<ToolbarBtn> toolbarButtons = new ArrayList<>(12);
    private int toolbarBtnCount = 0;
    private final List<SuggestionChip> suggestionChips = new ArrayList<>(4);
    private int suggestionChipCount = 0;
    private float suggestionsAreaLeft = 0f;
    private float suggestionsAreaRight = 0f;
    private float suggestionsAreaTop = 0f;
    private float suggestionsAreaBottom = 0f;

    private float approxKeyWidth;
    private LinearGradient horizonBleedShader = null;

    // Reusable scratch arrays for key geometry (zero alloc in computeKeyBounds)
    private final float[] scratchCentersX = new float[26];
    private final float[] scratchCentersY = new float[26];
    private final float[] cachedCentersX = new float[26];
    private final float[] cachedCentersY = new float[26];
    private float cachedKeyWidth = 0f;
    private boolean hasCachedKeyGeometry = false;
    private boolean geometrySentToListener = false;

    // Static idle-deck cache (RenderNode on API 29+ hardware canvas, Bitmap fallback on API 26-28 / software)
    private Api29DeckNode api29DeckNode = null;
    private Bitmap deckBitmap = null;
    private Canvas deckBitmapCanvas = null;
    private int deckCacheW = 0;
    private int deckCacheH = 0;
    private boolean deckCacheDirty = true;

    // Panel geometry & inertial scrolling
    private final List<PanelItem> panelItems = new ArrayList<>();
    private final List<ToolbarBtn> panelTabs = new ArrayList<>(8);
    private int panelTabCount = 0;
    private int glyphTabIndex = 0;
    private int mathTabIndex;
    private int markdownTabIndex;
    private final RectF panelHeaderRect = new RectF();
    private final RectF panelCloseBtn = new RectF();
    private final RectF panelClearBtn = new RectF();
    private float panelScrollY = 0f;
    private float panelMaxScrollY = 0f;
    private float panelOverscrollY = 0f;
    private float panelTouchDownY = 0f;
    private float panelLastY = 0f;
    private boolean panelDragging = false;
    private boolean panelTouchActive = false;
    private int panelPointerId = -1;
    private PanelItem panelPressedItem = null;
    private boolean panelLongPressTriggered = false;
    private final OverScroller panelScroller;
    private VelocityTracker panelVelocityTracker = null;
    private final int minFlingVelocity;
    private final int maxFlingVelocity;
    private final float panelTouchSlop;

    // Active touch tracking
    private int activePointerId = -1;
    private int chordShiftPointerId = -1;
    private boolean chordShiftUsed = false;
    private boolean keyDownShifted = false;
    private KeySpec pressedKey = null;
    private int pressedRow = -1;
    private int pressedCol = -1;
    private long pressedKeyDownMs = 0L;
    private float pressedSpringDisp = 0f;
    private float downX, downY;
    private float lastMoveX;
    private float lastTrackX;
    private boolean spaceTrackpadActive = false;
    private boolean deleteSwipeActive = false;
    private boolean swipeUpTriggered = false;
    private boolean longPressActive = false;
    private int popupSelectedIndex = 0;
    private float popupAnchorX = 0f;
    private boolean popupSlid = false;
    private final RectF popupStripRect = new RectF();
    private String[] cachedPopupLabels = new String[16];
    private int cachedPopupCount = 0;
    private long lastShiftTapMs = 0L;

    // Swipe / Glide typing stroke buffer (zero allocation)
    private boolean swipeGlideActive = false;
    private final float[] swipeX = new float[MAX_SWIPE_PTS];
    private final float[] swipeY = new float[MAX_SWIPE_PTS];
    private final long[] swipeT = new long[MAX_SWIPE_PTS];
    private int swipeCount = 0;
    private float swipeTotalDist = 0f;
    private int swipeShiftSnapshot = SHIFT_OFF;
    private KeySpec swipeSecondLetter = null;
    private boolean swipeVisitedThirdLetter = false;
    private final Path swipePath = new Path();
    private boolean swipePathDirty = true;
    private long swipeFadeEndMs = 0L;

    // 12-slot dt-normalized spring & ease-out-cubic afterglow ring buffer (zero allocation)
    private final KeySpec[] glowKeys = new KeySpec[MAX_GLOW_SLOTS];
    private final int[] glowRow = new int[MAX_GLOW_SLOTS];
    private final int[] glowCol = new int[MAX_GLOW_SLOTS];
    private final long[] glowStarts = new long[MAX_GLOW_SLOTS];
    private final long[] glowEnds = new long[MAX_GLOW_SLOTS];
    private final float[] glowSpringDisp = new float[MAX_GLOW_SLOTS];
    private final float[] glowSpringVel = new float[MAX_GLOW_SLOTS];
    private int glowCursor = 0;
    private long lastFrameTimeMs = 0L;

    // Repeating key (Backspace, Arrows)
    private boolean repeating = false;
    private int repeatCount = 0;

    // Reusable Paints & RectFs (zero allocation in onDraw)
    private final Paint pDeck = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pNeon = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pTrail = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pHint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pSmall = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF tmpRect = new RectF();
    private final RectF keyFace = new RectF();
    private final Path keyOutline = new Path();
    private final RectF previewRect = new RectF();
    private final RectF popupCellRect = new RectF();
    private final RectF bannerRect = new RectF();

    private final Runnable repeatRunnable = new Runnable() {
        @Override
        public void run() {
            if (!repeating || pressedKey == null || deleteSwipeActive
                    || !isAttachedToWindow() || getWindowVisibility() != VISIBLE) {
                repeating = false;
                return;
            }
            if (listener != null) {
                if (pressedKey.code == KeySpec.CODE_DELETE) {
                    if (repeatCount > 12) listener.onDeleteWord();
                    else listener.onDeleteChar();
                    listener.onHaptic(true);
                } else {
                    listener.onKeyPress(pressedKey, false);
                    listener.onHaptic(true);
                }
            }
            repeatCount++;
            handler.postDelayed(this, repeatCount > 10 ? 45L : 75L);
        }
    };

    private final Runnable longPressRunnable = () -> {
        if (pressedKey == null || swipeGlideActive || spaceTrackpadActive || deleteSwipeActive
                || !isAttachedToWindow()) {
            return;
        }
        if (pressedKey.repeatable) {
            repeating = true;
            repeatCount = 0;
            handler.post(repeatRunnable);
            return;
        }
        if (pressedKey.code == KeySpec.CODE_SPACE) {
            // Long-hold space cycles the script: LATIN -> ENOCHIAN -> R'LYEHIAN -> LATIN.
            // The space key shows the active script's name; the system nav-bar keyboard icon still switches IMEs.
            if (listener != null) listener.onHaptic(false);
            resetTouchState();
            cycleScript();
            return;
        }
        if (pressedKey.altCode != 0) {
            if (listener != null) {
                listener.onHaptic(false);
            }
            dispatchSpecialCode(pressedKey.altCode, pressedKey, keyDownShifted);
            resetTouchState();
            invalidate();
            return;
        }
        if (pressedKey.popups != null && pressedKey.popups.length > 0) {
            longPressActive = true;
            popupSelectedIndex = 0;
            popupAnchorX = lastMoveX;
            popupSlid = false;
            computePopupStripRect(pressedKey);
            if (listener != null) listener.onHaptic(true);
            invalidate();
        }
    };

    private final Runnable panelLongPressRunnable = () -> {
        if (panelMode == PanelMode.CLIPBOARD && panelPressedItem != null && !panelDragging) {
            panelLongPressTriggered = true;
            String val = panelPressedItem.value;
            panelPressedItem = null;
            if (listener != null) {
                listener.onHaptic(false);
                listener.onToggleClipPin(val);
            }
            rebuildPanelItems();
            invalidate();
        }
    };

    private final Runnable clearBannerRunnable = () -> {
        transientBanner = null;
        syncTextEditingControls();
        invalidate();
    };

    public RedlineKeyboardView(Context context) {
        super(context);
        this.dp = context.getResources().getDisplayMetrics().density;
        this.approxKeyWidth = 36f * this.dp;
        this.skin = new KeySkin(this.dp);
        this.panelScroller = new OverScroller(context);
        ViewConfiguration vc = ViewConfiguration.get(context);
        this.minFlingVelocity = vc.getScaledMinimumFlingVelocity();
        this.maxFlingVelocity = vc.getScaledMaximumFlingVelocity();
        this.panelTouchSlop = Math.max(8f * this.dp, vc.getScaledTouchSlop());
        this.devBarMetrics = new KeyMetric[devBarKeys.size()];
        for (int i = 0; i < devBarMetrics.length; i++) devBarMetrics[i] = new KeyMetric();
        for (int i = 0; i < ultronMenuRects.length; i++) ultronMenuRects[i] = new RectF();
        for (int i = 0; i < ultronTabRects.length; i++) ultronTabRects[i] = new RectF();
        setWillNotDraw(false);
        textEditingPanel = new RedlineTextEditingPanel(context, this::handleTextEditingAction);
        textEditingPanel.setVisibility(GONE);
        addView(textEditingPanel);
        textEditingShortcut = new Button(context);
        textEditingShortcut.setBackground(null);
        textEditingShortcut.setContentDescription(RedlineToolbar.EDITING.title);
        textEditingShortcut.setSoundEffectsEnabled(false);
        textEditingShortcut.setOnFocusChangeListener((view, focused) -> {
            markDeckDirty();
            invalidate();
        });
        textEditingShortcut.setOnClickListener(view -> {
            if (listener != null) listener.onHaptic(true);
            activateShortcut(RedlineToolbar.EDITING);
        });
        textEditingShortcut.setVisibility(GONE);
        addView(textEditingShortcut);

        pStroke.setStyle(Paint.Style.STROKE);
        pNeon.setStyle(Paint.Style.STROKE);
        pTrail.setStyle(Paint.Style.STROKE);
        pTrail.setStrokeCap(Paint.Cap.ROUND);
        pTrail.setStrokeJoin(Paint.Join.ROUND);

        pText.setTextAlign(Paint.Align.CENTER);
        pHint.setTextAlign(Paint.Align.RIGHT);
        pHint.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        pSmall.setTextAlign(Paint.Align.CENTER);
        pSmall.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));

        rebuildKeyRows();
    }

    private RedlineArcadeGame ensureArcadeGame() {
        if (arcadeGame == null) {
            arcadeGame = new RedlineArcadeGame(getContext());
            if (prefsRef != null) {
                arcadeGame.applySettings(prefsRef);
            }
        }
        return arcadeGame;
    }

    private RedlineSideScrollerGame ensureSideScrollerGame() {
        if (sideScrollerGame == null) {
            sideScrollerGame = new RedlineSideScrollerGame(getContext());
            if (prefsRef != null) {
                sideScrollerGame.applySettings(prefsRef);
            }
        }
        return sideScrollerGame;
    }

    public void setListener(Listener listener) {
        boolean changed = (this.listener != listener);
        this.listener = listener;
        if (changed) {
            geometrySentToListener = false;
            if (listener != null && hasCachedKeyGeometry) {
                geometrySentToListener = true;
                listener.onKeyGeometryChanged(cachedCentersX, cachedCentersY, cachedKeyWidth);
            }
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        cancelAllActivity();
        handler.removeCallbacks(clearBannerRunnable);
        transientBanner = null;
        releaseDeckCache();
        if (arcadeGame != null) {
            arcadeGame.release();
        }
        if (sideScrollerGame != null) {
            sideScrollerGame.release();
        }
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility != VISIBLE) {
            cancelAllActivity();
            lastFrameTimeMs = 0L;
        } else if (voiceListening) {
            lastFrameTimeMs = 0L;
            postInvalidateOnAnimation();
        }
    }

    @Override
    public WindowInsets onApplyWindowInsets(WindowInsets insets) {
        if (insets != null) {
            int maxBot = Math.round(64f * dp);
            int maxSide = Math.round(48f * dp);
            int newBottom;
            int newLeft;
            int newRight;
            if (Build.VERSION.SDK_INT >= 30) {
                Insets nav = insets.getInsets(WindowInsets.Type.navigationBars());
                Insets cut = insets.getInsets(WindowInsets.Type.displayCutout());
                newBottom = Math.min(maxBot, Math.max(0, nav.bottom));
                newLeft = Math.min(maxSide, Math.max(0, Math.max(nav.left, cut.left)));
                newRight = Math.min(maxSide, Math.max(0, Math.max(nav.right, cut.right)));
            } else {
                int[] legacy = extractLegacyInsets(insets, maxBot, maxSide);
                newBottom = legacy[0];
                newLeft = legacy[1];
                newRight = legacy[2];
            }
            if (newBottom != systemNavBottomPx || newLeft != systemLeftInsetPx || newRight != systemRightInsetPx) {
                systemNavBottomPx = newBottom;
                systemLeftInsetPx = newLeft;
                systemRightInsetPx = newRight;
                markDeckDirty();
                requestLayout();
                if (getWidth() > 0 && getHeight() > 0) {
                    computeKeyBounds(getWidth(), getHeight());
                    invalidate();
                }
            }
        }
        return super.onApplyWindowInsets(insets);
    }

    @SuppressWarnings("deprecation")
    private static int[] extractLegacyInsets(WindowInsets insets, int maxBot, int maxSide) {
        int b = Math.min(maxBot, Math.max(0, insets.getSystemWindowInsetBottom()));
        int l = Math.min(maxSide, Math.max(0, insets.getSystemWindowInsetLeft()));
        int r = Math.min(maxSide, Math.max(0, insets.getSystemWindowInsetRight()));
        if (Build.VERSION.SDK_INT >= 28) {
            DisplayCutout dc = insets.getDisplayCutout();
            if (dc != null) {
                l = Math.min(maxSide, Math.max(l, dc.getSafeInsetLeft()));
                r = Math.min(maxSide, Math.max(r, dc.getSafeInsetRight()));
            }
        }
        return new int[]{b, l, r};
    }

    private void cancelAllActivity() {
        cancelTimers();
        handler.removeCallbacks(panelLongPressRunnable);
        panelScroller.abortAnimation();
        panelOverscrollY = 0f;
        swipeGlideActive = false;
        swipeCount = 0;
        swipeFadeEndMs = 0L;
        swipePathDirty = true;
        if (chordShiftPointerId != -1) {
            chordShiftPointerId = -1;
            markDeckDirty();
        }
        chordShiftUsed = false;
        resetTouchState();
        resetPanelTouchState();
        clearAfterglows();
        if (arcadeGame != null) {
            arcadeGame.suspend();
        }
        if (sideScrollerGame != null) {
            sideScrollerGame.suspend();
        }
    }

    /** True while the arcade panel owns the key area (volume keys then drive the game). */
    public boolean isArcadeActive() {
        return panelMode == PanelMode.ARCADE || panelMode == PanelMode.ARCADE2;
    }

    /** Volume down = BURST / confirm, volume up = pause. */
    public void arcadeVolumeKey(boolean volumeDown) {
        if (panelMode == PanelMode.ARCADE2) {
            if (sideScrollerGame == null) return;
            sideScrollerGame.onVolumeKey(volumeDown, arcadeHost);
            postInvalidateOnAnimation();
            return;
        }
        if (panelMode != PanelMode.ARCADE || arcadeGame == null) return;
        arcadeGame.onVolumeKey(volumeDown, arcadeHost);
        postInvalidateOnAnimation();
    }

    public void applyPrefs(RedlinePrefs prefs) {
        this.theme = prefs.getResolvedTheme(getContext());
        this.heightPct = prefs.getHeightPct();
        this.keyRadiusDp = prefs.getKeyRadiusDp();
        this.numberRow = prefs.isNumberRowEnabled();
        this.prefsRef = prefs;
        if (arcadeGame != null) {
            arcadeGame.applySettings(prefs);
        }
        if (sideScrollerGame != null) {
            sideScrollerGame.applySettings(prefs);
        }
        skin.load(prefs);
        showAltHints = prefs.isSkinHints();
        this.swipeTypingEnabled = prefs.isSwipeTypingEnabled();
        this.swipeUpSym = prefs.isSwipeUpSymEnabled();
        this.spaceCursor = prefs.isSpaceCursorEnabled();
        this.showKeyPopup = prefs.isKeyPopupEnabled();
        this.suggestionsEnabled = prefs.isSuggestionsEnabled();
        this.fontScale = prefs.getFontScalePct() / 100f;
        int keyWeight = prefs.getKeyWeight();
        this.toolbarSlots = prefs.getToolbarSlots();
        this.toolbarStyle = prefs.getToolbarStyle();
        this.neonFactor = prefs.getNeonIntensity() / 100f;

        String fontId = prefs.getFontId();
        RedlineFonts.FontOption fontOpt = RedlineFonts.findById(fontId);
        this.keyTypeface = RedlineFonts.load(getContext(), fontId, keyWeight);
        this.heavyKeyGlyphs = keyWeight == 2
                && (fontOpt == null || !fontOpt.isHeavyWeight)
                && (Build.VERSION.SDK_INT < 28 || keyTypeface.getWeight() < 850);
        this.uiTypeface = RedlineFonts.load(getContext(), fontId, true);
        pSmall.setTypeface(uiTypeface);
        this.devBarTypeface = RedlineFonts.loadDevBar(getContext(), prefs.getDevBarFont());
        switch (prefs.getToolbarFont()) {
            case 1: toolbarTypeface = Typeface.MONOSPACE; break;
            case 2: toolbarTypeface = Typeface.SANS_SERIF; break;
            default: toolbarTypeface = uiTypeface; break;
        }
        rebuildHorizonShader();

        // Clear stale KeySpec references before rebuilding key rows
        cancelTimers();
        clearAfterglows();
        resetTouchState();
        rebuildKeyRows();
        layoutToolbar(getWidth());
        markDeckDirty();
        requestLayout();
        invalidate();
    }

    private void rebuildHorizonShader() {
        int bleedAlpha = Math.round(38 * neonFactor);
        horizonBleedShader = new LinearGradient(
                0f, 0f, 0f, 18f * dp,
                RedlineTheme.withAlpha(theme.accentPrimary, bleedAlpha),
                0x00000000,
                Shader.TileMode.CLAMP);
    }

    public void setEditorContext(boolean passwordMode, boolean isUrlOrEmail,
                                 String actionLabel, boolean devBarVisible,
                                 KeyboardLayouts.Layer initialLayer) {
        setEditorContext(passwordMode,
                isUrlOrEmail ? KeyboardLayouts.ALPHA_URL : KeyboardLayouts.ALPHA_STANDARD,
                actionLabel, devBarVisible, initialLayer);
    }

    public void setEditorContext(boolean passwordMode, int alphaVariant,
                                 String actionLabel, boolean devBarVisible,
                                 KeyboardLayouts.Layer initialLayer) {
        cancelAllActivity();
        this.passwordMode = passwordMode;
        textEditingPanel.setCopyEnabled(!passwordMode);
        this.alphaVariant = alphaVariant;
        this.actionLabel = actionLabel != null ? actionLabel : "↵";
        this.devBarVisible = devBarVisible;
        this.currentLayer = initialLayer != null ? initialLayer : KeyboardLayouts.Layer.ALPHA;
        this.panelMode = PanelMode.NONE;
        rebuildKeyRows();
        syncTextEditingControls();
        markDeckDirty();
        requestLayout();
        invalidate();
    }

    private int scriptMode() {
        if (scriptMode < 0) {
            int v = 0;
            try {
                v = getContext().getSharedPreferences(SCRIPT_PREFS, Context.MODE_PRIVATE).getInt("mode", 0);
            } catch (Throwable ignored) {}
            scriptMode = (v >= 0 && v <= 2) ? v : 0;
        }
        return scriptMode;
    }

    /** Password fields always get Latin so a secret is never typed in glyphs by accident. */
    private int effectiveScript() {
        return passwordMode ? KeyboardLayouts.SCRIPT_LATIN : scriptMode();
    }

    /** Toolbar SCRIPT button: Latin -> Enochian -> R'lyehian -> Latin, swapping the whole QWERTY. */
    private void cycleScript() {
        scriptMode = (scriptMode() + 1) % 3;
        try {
            getContext().getSharedPreferences(SCRIPT_PREFS, Context.MODE_PRIVATE)
                    .edit().putInt("mode", scriptMode).apply();
        } catch (Throwable ignored) {}
        cancelAllActivity();
        currentLayer = KeyboardLayouts.Layer.ALPHA;
        panelMode = PanelMode.NONE;
        rebuildKeyRows();
        layoutToolbar(getWidth());
        syncTextEditingControls();
        markDeckDirty();
        invalidate();
    }

    public void setLayer(KeyboardLayouts.Layer layer) {
        cancelAllActivity();
        this.currentLayer = layer != null ? layer : KeyboardLayouts.Layer.ALPHA;
        this.panelMode = PanelMode.NONE;
        rebuildKeyRows();
        syncTextEditingControls();
        markDeckDirty();
        invalidate();
    }

    public KeyboardLayouts.Layer getLayer() {
        return currentLayer;
    }

    public void setShiftState(int state) {
        if (this.shiftState != state) {
            this.shiftState = state;
            markDeckDirty();
            invalidate();
        }
    }

    public void setModifiers(boolean ctrl, boolean alt) {
        if (this.ctrlActive != ctrl || this.altActive != alt) {
            this.ctrlActive = ctrl;
            this.altActive = alt;
            markDeckDirty();
            invalidate();
        }
    }

    public void setSuggestions(List<String> list, String quickPaste) {
        this.suggestions = list != null ? list : Collections.emptyList();
        this.quickPastePreview = quickPaste;
        int w = getWidth();
        if (w > 0 && !voiceListening && !devBarVisible && toolbarBtnCount > 0) {
            layoutSuggestionChipsOnly();
        } else {
            layoutToolbar(w);
        }
        markDeckDirty();
        invalidate();
    }

    public void setVoiceState(boolean listening, String status) {
        boolean wasListening = this.voiceListening;
        this.voiceListening = listening;
        this.voiceStatusText = status != null ? status : "";
        if (!listening) {
            this.voicePartialText = "";
        } else if (!wasListening) {
            lastFrameTimeMs = 0L;
        }
        layoutToolbar(getWidth());
        markDeckDirty();
        if (listening) {
            postInvalidateOnAnimation();
        } else {
            invalidate();
        }
    }

    public void setVoiceRms(float normalized) {
        this.targetRms = Math.max(0.08f, Math.min(1f, normalized));
    }

    public void setVoicePartial(String partial) {
        this.voicePartialText = partial != null ? partial : "";
        invalidate();
    }

    public void showTransientBanner(String msg) {
        this.transientBanner = msg;
        syncTextEditingControls();
        handler.removeCallbacks(clearBannerRunnable);
        handler.postDelayed(clearBannerRunnable, 2000L);
        invalidate();
    }

    private void rebuildKeyRows() {
        clearAfterglows();
        pressedKey = null;
        pressedRow = -1;
        pressedCol = -1;
        switch (currentLayer) {
            case SYM1: rows = KeyboardLayouts.buildSym1(); break;
            case SYM2: rows = KeyboardLayouts.buildSym2(); break;
            case NUMPAD: rows = KeyboardLayouts.buildNumpad(); break;
            case ENOCHIAN: rows = KeyboardLayouts.buildEnochian(); break;
            case RLYEH: rows = KeyboardLayouts.buildRlyeh(); break;
            case ALPHA:
            default:
                rows = KeyboardLayouts.buildScriptAlpha(effectiveScript(), numberRow, alphaVariant);
                break;
        }
        markDeckDirty();
        if (getWidth() > 0 && getHeight() > 0) {
            computeKeyBounds(getWidth(), getHeight());
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        float scale = heightPct / 100f;
        float toolbarH = TOOLBAR_HEIGHT_DP * dp;
        // Keep keyboard height consistent across ALPHA/SYM1/SYM2/NUMPAD so switching layers never jumps or squashes rows
        int rowCount = numberRow ? 5 : 4;
        float baseRowH = (rowCount == 5 ? 49f : 55f) * dp * scale;
        float padBottom = 10f * dp + systemNavBottomPx;
        int desiredH = Math.round(toolbarH + rowCount * baseRowH + padBottom);
        int hMode = MeasureSpec.getMode(heightMeasureSpec);
        int hSize = MeasureSpec.getSize(heightMeasureSpec);
        int finalH = desiredH;
        if (hMode == MeasureSpec.EXACTLY) {
            finalH = hSize;
        } else if (hMode == MeasureSpec.AT_MOST && hSize > 0) {
            finalH = Math.min(desiredH, hSize);
        }
        setMeasuredDimension(w, finalH);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        skin.setViewWidth(w);
        rebuildHorizonShader();
        markDeckDirty();
        computeKeyBounds(w, h);
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        if (textEditingShortcut.getVisibility() == VISIBLE) {
            layoutEditingChild(textEditingShortcut, textEditingShortcutBounds.left,
                    textEditingShortcutBounds.top, textEditingShortcutBounds.right,
                    textEditingShortcutBounds.bottom);
        }
        if (textEditingPanel.getVisibility() == VISIBLE) {
            layoutEditingChild(textEditingPanel, Math.round(keyAreaRect.left), Math.round(keyAreaRect.top),
                    Math.round(keyAreaRect.right), Math.round(keyAreaRect.bottom));
        }
    }

    private static void layoutEditingChild(View child, int left, int top, int right, int bottom) {
        child.measure(MeasureSpec.makeMeasureSpec(Math.max(0, right - left), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(Math.max(0, bottom - top), MeasureSpec.EXACTLY));
        child.layout(left, top, right, bottom);
    }

    private void computeKeyBounds(int w, int h) {
        if (w <= 0 || h <= 0) return;
        float toolbarH = TOOLBAR_HEIGHT_DP * dp;
        float leftEdge = systemLeftInsetPx;
        float rightEdge = w - systemRightInsetPx;
        float innerW = Math.max(1f, rightEdge - leftEdge);
        float bottomReserve = 10f * dp + systemNavBottomPx;

        toolbarRect.set(leftEdge, 0, rightEdge, toolbarH);
        keyAreaRect.set(leftEdge, toolbarH, rightEdge, Math.max(toolbarH + 1f, h - bottomReserve));

        layoutToolbar(w);
        layoutUltronMenu();

        int numRows = rows.size();
        keyRowCount = numRows;
        if (numRows == 0) {
            keyRowHeight = 0f;
            return;
        }

        float areaH = keyAreaRect.height();
        float rowH = areaH / numRows;
        keyRowHeight = rowH;
        float hPad = 2.8f * dp;
        float vPad = 3.0f * dp;
        float sideMargin = 3f * dp;

        boolean hasAllLetters = (currentLayer == KeyboardLayouts.Layer.ALPHA);
        int letterCount = 0;
        float sumLetterW = 0f;
        int maxCols = 0;

        for (int r = 0; r < numRows; r++) {
            List<KeySpec> row = rows.get(r);
            if (row.size() > maxCols) maxCols = row.size();
            float totalWeight = 0f;
            for (int i = 0; i < row.size(); i++) totalWeight += row.get(i).weight;
            if (totalWeight <= 0f) continue;

            float rowInset = sideMargin;
            if (currentLayer == KeyboardLayouts.Layer.ALPHA && row.size() == 9 && !row.get(0).special) {
                rowInset = innerW * 0.048f;
            }
            float usableW = Math.max(1f, innerW - rowInset * 2f);
            float top = keyAreaRect.top + r * rowH;
            float bottom = top + rowH;
            // Extend bottom row hit target slightly into bottom breathing padding (never into system nav bar inset)
            float hitBottom = (r == numRows - 1) ? Math.min(h - systemNavBottomPx, bottom + 8f * dp) : bottom;
            float curX = leftEdge + rowInset;

            for (int i = 0; i < row.size(); i++) {
                KeySpec k = row.get(i);
                float kw = usableW * (k.weight / totalWeight);
                float left = curX;
                float right = curX + kw;

                float hitLeft = (i == 0) ? leftEdge : left;
                float hitRight = (i == row.size() - 1) ? rightEdge : right;
                k.bounds.set(hitLeft, top, hitRight, hitBottom);
                k.drawRect.set(left + hPad, top + vPad, right - hPad, bottom - vPad);
                curX = right;

                if (k.isLetter()) {
                    int idx = k.code - 'a';
                    scratchCentersX[idx] = k.drawRect.centerX();
                    scratchCentersY[idx] = k.drawRect.centerY();
                    letterCount++;
                    sumLetterW += kw;
                }
            }
        }

        if (hasAllLetters && letterCount == 26) {
            approxKeyWidth = sumLetterW / 26f;
            boolean changed = !hasCachedKeyGeometry || Math.abs(approxKeyWidth - cachedKeyWidth) > 0.25f;
            if (!changed) {
                for (int i = 0; i < 26; i++) {
                    if (Math.abs(scratchCentersX[i] - cachedCentersX[i]) > 0.5f
                            || Math.abs(scratchCentersY[i] - cachedCentersY[i]) > 0.5f) {
                        changed = true;
                        break;
                    }
                }
            }
            if (changed) {
                System.arraycopy(scratchCentersX, 0, cachedCentersX, 0, 26);
                System.arraycopy(scratchCentersY, 0, cachedCentersY, 0, 26);
                cachedKeyWidth = approxKeyWidth;
                hasCachedKeyGeometry = true;
                geometrySentToListener = false;
            }
            if (listener != null && !geometrySentToListener) {
                geometrySentToListener = true;
                listener.onKeyGeometryChanged(cachedCentersX, cachedCentersY, cachedKeyWidth);
            }
        } else {
            // Dynamic density-scaled fallback on non-ALPHA layers (NUMPAD, SYM1, SYM2, ENOCHIAN, RLYEH)
            float fallbackCols = Math.max(4, Math.min(10, maxCols));
            approxKeyWidth = Math.max(30f * dp, (innerW - sideMargin * 2f) / fallbackCols);
        }

        bakeAllKeyMetrics();
        markDeckDirty();

        if (panelMode != PanelMode.NONE && panelMode != PanelMode.ULTRON_MENU && panelMode != PanelMode.ARCADE
                && panelMode != PanelMode.ARCADE2) {
            rebuildPanelItems();
        }
    }

    private void bakeAllKeyMetrics() {
        int numRows = rows.size();
        while (rowMetrics.size() < numRows) {
            rowMetrics.add(new ArrayList<>(12));
        }
        float gapInset = skin.gapDp > 0 ? skin.gapDp * dp : 0f;

        for (int r = 0; r < numRows; r++) {
            List<KeySpec> row = rows.get(r);
            List<KeyMetric> mRow = rowMetrics.get(r);
            int cols = row.size();
            while (mRow.size() < cols) {
                mRow.add(new KeyMetric());
            }
            for (int i = 0; i < cols; i++) {
                KeySpec k = row.get(i);
                KeyMetric m = mRow.get(i);
                float faceW = Math.max(1f, k.drawRect.width() - gapInset);

                if (k.code == KeySpec.CODE_SPACE) {
                    m.lowerTypeface = uiTypeface;
                    m.fakeBold = false;
                    float sz = 10.5f * dp * Math.min(1.15f, fontScale);
                    pSmall.setTypeface(uiTypeface);
                    pSmall.setTextSize(sz);
                    float maxW = Math.max(1f, faceW - 4f * dp);
                    float measured = pSmall.measureText("SPACE");
                    if (measured > maxW) {
                        sz = sz * maxW / measured;
                        pSmall.setTextSize(sz);
                        measured = maxW;
                    }
                    m.lowerTextSize = sz;
                    m.lowerBaselineOffset = -(pSmall.descent() + pSmall.ascent()) * 0.5f;
                    m.spaceLabelWidth = measured;
                } else {
                    String disp = (k.code == KeySpec.CODE_ENTER) ? actionLabel
                            : (k.code == KeySpec.CODE_SHIFT ? "⇧" : k.label);
                    m.fakeBold = !k.special && heavyKeyGlyphs;
                    m.lowerTypeface = k.special ? uiTypeface : faceFor(disp, keyTypeface);
                    float baseSize = (disp.length() > 2) ? 12.0f : (k.special ? 17f : 19.5f);
                    float effScale = (disp.length() > 2) ? Math.min(1.12f, fontScale) : fontScale;
                    float sz = baseSize * dp * effScale;
                    pText.setTypeface(m.lowerTypeface);
                    pText.setFakeBoldText(m.fakeBold);
                    pText.setTextSize(sz);
                    float maxW = Math.max(1f, faceW - 6f * dp);
                    float measured = pText.measureText(disp);
                    if (measured > maxW) {
                        sz = sz * maxW / measured;
                        pText.setTextSize(sz);
                    }
                    m.lowerTextSize = sz;
                    m.lowerBaselineOffset = -(pText.descent() + pText.ascent()) * 0.5f;

                    if (k.isLetter()) {
                        String uDisp = k.upperLabel;
                        m.upperTypeface = faceFor(uDisp, keyTypeface);
                        float uBase = (uDisp.length() > 2) ? 12.0f : 19.5f;
                        float uScale = (uDisp.length() > 2) ? Math.min(1.12f, fontScale) : fontScale;
                        float uSz = uBase * dp * uScale;
                        pText.setTypeface(m.upperTypeface);
                        pText.setTextSize(uSz);
                        float uMeas = pText.measureText(uDisp);
                        if (uMeas > maxW) {
                            uSz = uSz * maxW / uMeas;
                            pText.setTextSize(uSz);
                        }
                        m.upperTextSize = uSz;
                        m.upperBaselineOffset = -(pText.descent() + pText.ascent()) * 0.5f;
                    } else if (k.code == KeySpec.CODE_SHIFT) {
                        m.upperTypeface = uiTypeface;
                        float uSz = 17f * dp * fontScale;
                        pText.setTypeface(uiTypeface);
                        pText.setFakeBoldText(false);
                        pText.setTextSize(uSz);
                        float uMeas = pText.measureText("⇪");
                        if (uMeas > maxW) {
                            uSz = uSz * maxW / uMeas;
                            pText.setTextSize(uSz);
                        }
                        m.upperTextSize = uSz;
                        m.upperBaselineOffset = -(pText.descent() + pText.ascent()) * 0.5f;
                    }
                    pText.setFakeBoldText(false);
                }

                m.altTextSize = (k.altText != null && k.altText.length() > 2) ? 7.8f * dp : 9.5f * dp;
            }
        }
        bakeDevBarMetrics();
    }

    private void bakeDevBarMetrics() {
        Typeface tf = devBarTypeface != null ? devBarTypeface : uiTypeface;
        pSmall.setTypeface(tf);
        float baseSz = (devBarTypeface != null ? 11f : 10f) * dp;
        for (int i = 0; i < devBarKeys.size(); i++) {
            KeySpec k = devBarKeys.get(i);
            KeyMetric m = devBarMetrics[i];
            m.lowerTypeface = tf;
            float sz = baseSz;
            pSmall.setTextSize(sz);
            float avail = Math.max(1f, k.drawRect.width() - 3f * dp);
            float measured = pSmall.measureText(k.label);
            if (measured > avail) {
                sz = sz * avail / measured;
                pSmall.setTextSize(sz);
            }
            m.lowerTextSize = sz;
            m.lowerBaselineOffset = -(pSmall.descent() + pSmall.ascent()) * 0.5f;
        }
        pSmall.setTypeface(uiTypeface);
    }

    private void layoutToolbar(int w) {
        layoutToolbarButtons(w);
        syncTextEditingControls();
    }

    private ToolbarBtn obtainToolbarBtn(String id, String label, float left, float top, float right, float bottom, boolean active) {
        ToolbarBtn b;
        if (toolbarBtnCount < toolbarButtons.size()) {
            b = toolbarButtons.get(toolbarBtnCount);
        } else {
            b = new ToolbarBtn();
            toolbarButtons.add(b);
        }
        toolbarBtnCount++;
        b.set(id, label, left, top, right, bottom, active);
        return b;
    }

    private SuggestionChip obtainSuggestionChip(String rawValue, String displayLabel, boolean isQuickPaste,
                                                float left, float top, float right, float bottom) {
        SuggestionChip c;
        if (suggestionChipCount < suggestionChips.size()) {
            c = suggestionChips.get(suggestionChipCount);
        } else {
            c = new SuggestionChip();
            suggestionChips.add(c);
        }
        suggestionChipCount++;
        c.set(rawValue, displayLabel, isQuickPaste, left, top, right, bottom);
        return c;
    }

    private ToolbarBtn obtainPanelTab(String id, String label, float left, float top, float right, float bottom, boolean active) {
        ToolbarBtn b;
        if (panelTabCount < panelTabs.size()) {
            b = panelTabs.get(panelTabCount);
        } else {
            b = new ToolbarBtn();
            panelTabs.add(b);
        }
        panelTabCount++;
        b.set(id, label, left, top, right, bottom, active);
        return b;
    }

    private void layoutToolbarButtons(int w) {
        toolbarBtnCount = 0;
        suggestionChipCount = 0;
        if (w <= 0) return;

        float leftEdge = toolbarRect.width() > 0f ? toolbarRect.left : systemLeftInsetPx;
        float rightEdge = toolbarRect.width() > 0f ? toolbarRect.right : (w - systemRightInsetPx);
        float innerW = rightEdge - leftEdge;
        if (innerW <= 0f) return;

        // Guard toolbarRect.bottom when applyPrefs() runs before first layout
        float toolbarTop = toolbarRect.bottom > 0f ? toolbarRect.top : 0f;
        float toolbarBottom = toolbarRect.bottom > 0f ? toolbarRect.bottom : (TOOLBAR_HEIGHT_DP * dp);
        float top = toolbarTop + 5f * dp;
        float bottom = Math.max(top + 1f, toolbarBottom - 3.5f * dp);
        float pad = 4f * dp;

        if (voiceListening) {
            voiceStopRect.set(leftEdge + pad, top, leftEdge + pad + 72f * dp, bottom);
            return;
        }

        if (devBarVisible) {
            float closeW = 32f * dp;
            float micW = 32f * dp;
            obtainToolbarBtn("DEV_TOGGLE", "×", leftEdge + pad, top, leftEdge + pad + closeW, bottom, true);
            obtainToolbarBtn("VOICE", "🎙", rightEdge - pad - micW, top, rightEdge - pad, bottom, false);

            float startX = leftEdge + pad + closeW + 3f * dp;
            float endX = rightEdge - pad - micW - 3f * dp;
            float editW = (innerW >= 380f * dp ? 48f : 36f) * dp;
            addToolbarShortcut(RedlineToolbar.EDITING, endX - editW, top, endX, bottom);
            endX -= editW + 3f * dp;
            float usableW = Math.max(1f, endX - startX);
            float totalW = 0f;
            for (int i = 0; i < devBarKeys.size(); i++) totalW += devBarKeys.get(i).weight;
            float curX = startX;
            for (int i = 0; i < devBarKeys.size(); i++) {
                KeySpec k = devBarKeys.get(i);
                float kw = usableW * (k.weight / totalW);
                k.bounds.set(curX, toolbarTop, curX + kw, toolbarBottom);
                k.drawRect.set(curX + 1.2f * dp, top, curX + kw - 1.2f * dp, bottom);
                curX += kw;
            }
            bakeToolbarButtonMetrics();
            bakeDevBarMetrics();
            return;
        }

        int visible = 3; // Tools, Script and Settings use the shared width. Edit has a larger target.
        for (RedlineToolbar tool : toolbarSlots) if (isConfigurableToolbarButton(tool)) visible++;
        float gap = 3f * dp;
        float editW = Math.min(48f * dp, innerW * 0.17f);
        float btnW = Math.min(34f * dp,
                (innerW - editW - 2 * pad - (visible + 2) * gap - 82f * dp) / visible);
        btnW = Math.max(20f * dp, btnW);
        float xL = leftEdge + pad;
        obtainToolbarBtn("TOOLS", "⋯", xL, top, xL + btnW, bottom, panelMode == PanelMode.TOOLS);
        xL += btnW + gap;
        int sm = effectiveScript();
        obtainToolbarBtn("SCRIPT", SCRIPT_BTN_LABELS[sm], xL, top, xL + btnW, bottom, sm != 0);
        xL += btnW + gap;
        addToolbarShortcut(RedlineToolbar.EDITING, xL, top, xL + editW, bottom);
        xL += editW + gap;
        for (int i = 0; i < 2; i++) {
            RedlineToolbar tool = toolbarSlots[i];
            if (!isConfigurableToolbarButton(tool)) continue;
            addToolbarShortcut(tool, xL, top, xL + btnW, bottom);
            xL += btnW + gap;
        }

        float xR = rightEdge - pad;
        obtainToolbarBtn("SETTINGS", incognito ? "◐" : "⚙", xR - btnW, top, xR, bottom, incognito);
        xR -= btnW + gap;
        for (int i = toolbarSlots.length - 1; i >= 2; i--) {
            RedlineToolbar tool = toolbarSlots[i];
            if (!isConfigurableToolbarButton(tool)) continue;
            addToolbarShortcut(tool, xR - btnW, top, xR, bottom);
            xR -= btnW + gap;
        }

        suggestionsAreaLeft = xL;
        suggestionsAreaRight = xR;
        suggestionsAreaTop = top;
        suggestionsAreaBottom = bottom;

        bakeToolbarButtonMetrics();
        layoutSuggestionChipsOnly();
    }

    /** Zero-allocation update of suggestion/quick-paste chips on every keystroke. */
    private void layoutSuggestionChipsOnly() {
        suggestionChipCount = 0;
        if (panelMode == PanelMode.EDITING || panelMode == PanelMode.ARCADE
                || panelMode == PanelMode.ARCADE2 || panelMode == PanelMode.ULTRON_MENU) return;

        float xL = suggestionsAreaLeft;
        float xR = suggestionsAreaRight;
        float midW = xR - xL;
        if (midW < 36f * dp) return;

        if (!passwordMode && suggestionsEnabled && !suggestions.isEmpty()) {
            int n = Math.min(3, suggestions.size());
            float chipW = (midW - (n - 1) * 3.5f * dp) / n;
            for (int i = 0; i < n; i++) {
                float cl = xL + i * (chipW + 3.5f * dp);
                String raw = suggestions.get(i);
                String disp = raw.length() > 20 ? raw.substring(0, 19) + "…" : raw;
                obtainSuggestionChip(raw, disp, false, cl, suggestionsAreaTop, cl + chipW, suggestionsAreaBottom);
            }
        } else if (!passwordMode && quickPastePreview != null && !quickPastePreview.isEmpty()) {
            String preview = quickPastePreview.replace('\n', ' ').trim();
            if (preview.length() > 18) preview = preview.substring(0, 17) + "…";
            String disp = "⎘ " + preview;
            obtainSuggestionChip(quickPastePreview, disp, true, xL, suggestionsAreaTop, xR, suggestionsAreaBottom);
        }
        bakeSuggestionChipMetrics();
    }

    private void bakeToolbarButtonMetrics() {
        pSmall.setTypeface(devBarVisible ? uiTypeface : toolbarTypeface);
        for (int i = 0; i < toolbarBtnCount; i++) {
            ToolbarBtn b = toolbarButtons.get(i);
            boolean isIconBtn = "VOICE".equals(b.id) || "EMOJI".equals(b.id) || "SNIPPETS".equals(b.id)
                    || "SETTINGS".equals(b.id) || "TOOLS".equals(b.id) || "MATH".equals(b.id);
            float sz = (isIconBtn ? 14f : 11f) * dp;
            boolean scriptBtn = "SCRIPT".equals(b.id);
            pSmall.setTypeface(scriptBtn ? faceFor(b.label, toolbarTypeface) : (devBarVisible ? uiTypeface : toolbarTypeface));
            if (scriptBtn && !"ABC".equals(b.label)) sz = 13f * dp;
            pSmall.setTextSize(sz);
            float avail = Math.max(1f, b.rect.width() - 4f * dp);
            float measured = pSmall.measureText(b.label);
            if (measured > avail) {
                sz = sz * avail / measured;
                pSmall.setTextSize(sz);
            }
            b.fittedTextSize = sz;
            b.baselineOffset = -(pSmall.descent() + pSmall.ascent()) * 0.5f;
        }
        pSmall.setTypeface(uiTypeface);
    }

    private void bakeSuggestionChipMetrics() {
        pText.setTypeface(keyTypeface);
        float baseSz = 12.5f * dp;
        for (int i = 0; i < suggestionChipCount; i++) {
            SuggestionChip chip = suggestionChips.get(i);
            float sz = baseSz;
            pText.setTextSize(sz);
            float maxTextW = Math.max(8f * dp, chip.rect.width() - 6f * dp);
            float measured = pText.measureText(chip.displayLabel);
            if (measured > maxTextW) {
                sz = Math.max(9.2f * dp, baseSz * (maxTextW / measured));
                pText.setTextSize(sz);
            }
            chip.fittedTextSize = sz;
            chip.baselineOffset = -(pText.descent() + pText.ascent()) * 0.5f;
        }
    }

    private static boolean isConfigurableToolbarButton(RedlineToolbar tool) {
        return tool != RedlineToolbar.NONE && tool != RedlineToolbar.EDITING;
    }

    private void addToolbarShortcut(RedlineToolbar tool, float left, float top, float right, float bottom) {
        boolean active;
        switch (tool) {
            case CLIP: active = panelMode == PanelMode.CLIPBOARD; break;
            case ULTRON: active = panelMode == PanelMode.ULTRON_MENU || panelMode == PanelMode.ARCADE
                    || panelMode == PanelMode.ARCADE2; break;
            case MATH: active = panelMode == PanelMode.MATH; break;
            case MARKDOWN: active = panelMode == PanelMode.MARKDOWN; break;
            case EMOJI: active = panelMode == PanelMode.EMOJI; break;
            case SNIPPETS: active = panelMode == PanelMode.SNIPPETS; break;
            case EDITING: active = panelMode == PanelMode.EDITING; break;
            default: active = false; break;
        }
        obtainToolbarBtn(tool.name(), tool.label, left, top, right, bottom, active);
    }

    private void syncTextEditingControls() {
        boolean editing = panelMode == PanelMode.EDITING;
        if (editing) {
            textEditingPanel.setAppearance(theme, toolbarTypeface);
            textEditingPanel.setVisibility(VISIBLE);
        } else if (textEditingPanel.getVisibility() == VISIBLE) {
            textEditingPanel.setVisibility(GONE);
            textEditingPanel.setSelecting(false);
        }

        if (transientBanner != null) {
            textEditingShortcut.setVisibility(GONE);
            return;
        }

        float tbBottom = toolbarRect.bottom > 0f ? toolbarRect.bottom : (TOOLBAR_HEIGHT_DP * dp);
        for (int i = 0; i < toolbarBtnCount; i++) {
            ToolbarBtn button = toolbarButtons.get(i);
            if (!button.id.equals(RedlineToolbar.EDITING.name())) continue;
            int left = Math.round(button.rect.left);
            int right = Math.round(button.rect.right);
            int bottom = Math.round(tbBottom);
            if (textEditingShortcutBounds.left != left || textEditingShortcutBounds.right != right
                    || textEditingShortcutBounds.bottom != bottom) {
                textEditingShortcutBounds.set(left, 0, right, bottom);
                requestLayout();
            }
            textEditingShortcut.setSelected(editing);
            textEditingShortcut.setVisibility(VISIBLE);
            return;
        }
        textEditingShortcut.setVisibility(GONE);
    }

    private void handleTextEditingAction(RedlineTextEditingPanel.Action action, boolean selecting) {
        if (panelMode != PanelMode.EDITING) return;
        if (listener != null) listener.onHaptic(true);
        if (action == RedlineTextEditingPanel.Action.BACK) {
            openPanel(PanelMode.EDITING);
        } else if (listener != null) {
            listener.onTextEditingAction(action, selecting);
        }
    }

    private void openPanel(PanelMode mode) {
        cancelAllActivity();
        if (this.panelMode == mode) {
            this.panelMode = PanelMode.NONE;
        } else {
            this.panelMode = mode;
            this.panelScrollY = 0f;
            this.panelOverscrollY = 0f;
            if (mode == PanelMode.ULTRON_MENU) {
                layoutUltronMenu();
            } else if (mode != PanelMode.EDITING && mode != PanelMode.ARCADE && mode != PanelMode.ARCADE2) {
                rebuildPanelItems();
            }
        }
        layoutToolbar(getWidth());
        markDeckDirty();
        invalidate();
    }

    private void layoutUltronMenu() {
        for (int i = 0; i < ultronTabRects.length; i++) ultronTabRects[i].setEmpty();
        for (int i = 0; i < ultronMenuRects.length; i++) ultronMenuRects[i].setEmpty();
        if (keyAreaRect.width() <= 0f || keyAreaRect.height() <= 0f) return;

        float pad = 10f * dp;
        float gap = Math.min(7f * dp, keyAreaRect.height() / 14f);
        float tabH = Math.min(44f * dp, Math.max(32f * dp, keyAreaRect.height() * 0.25f));
        float tabTop = keyAreaRect.top + gap;
        float gridW = Math.max(0f, keyAreaRect.width() - pad * 2f);
        float tabW = (gridW - gap * 2f) / 3f;

        for (int i = 0; i < 3; i++) {
            float tl = keyAreaRect.left + pad + i * (tabW + gap);
            ultronTabRects[i].set(tl, tabTop, tl + tabW, tabTop + tabH);
        }

        float gridTop = tabTop + tabH + gap;
        float gridH = Math.max(gap * 2f, keyAreaRect.bottom - gridTop - gap);
        float left = keyAreaRect.left + pad;

        if (ultronMenuTab == 0) {
            float heroH = (gridH - gap * 2f) * 0.42f;
            float midH = (gridH - gap * 2f) * 0.34f;
            float botH = gridH - gap * 2f - heroH - midH;
            float halfW = (gridW - gap) * 0.5f;

            ultronMenuRects[0].set(left, gridTop, left + halfW, gridTop + heroH);
            ultronMenuRects[4].set(left + halfW + gap, gridTop, left + gridW, gridTop + heroH);
            float midTop = gridTop + heroH + gap;
            ultronMenuRects[1].set(left, midTop, left + halfW, midTop + midH);
            ultronMenuRects[2].set(left + halfW + gap, midTop, left + gridW, midTop + midH);
            float botTop = midTop + midH + gap;
            ultronMenuRects[3].set(left, botTop, left + gridW, botTop + botH);
        } else if (ultronMenuTab == 1) {
            float cellW = (gridW - gap) * 0.5f;
            float cellH = (gridH - gap * 2f) / 3f;
            for (int i = 0; i < 6; i++) {
                int col = i % 2;
                int row = i / 2;
                float l = left + col * (cellW + gap);
                float t = gridTop + row * (cellH + gap);
                ultronMenuRects[i].set(l, t, l + cellW, t + cellH);
            }
        } else {
            float cellW = (gridW - gap) * 0.5f;
            float cellH = (gridH - gap) * 0.5f;
            for (int i = 0; i < 4; i++) {
                int col = i % 2;
                int row = i / 2;
                float l = left + col * (cellW + gap);
                float t = gridTop + row * (cellH + gap);
                ultronMenuRects[i].set(l, t, l + cellW, t + cellH);
            }
        }
    }

    private void rebuildPanelItems() {
        panelItems.clear();
        panelTabCount = 0;
        panelScroller.abortAnimation();
        panelOverscrollY = 0f;
        if (panelMode == PanelMode.NONE || panelMode == PanelMode.EDITING
                || panelMode == PanelMode.ULTRON_MENU || panelMode == PanelMode.ARCADE
                || panelMode == PanelMode.ARCADE2 || keyAreaRect.width() <= 0f) {
            return;
        }

        float leftEdge = keyAreaRect.left;
        float rightEdge = keyAreaRect.right;
        float w = keyAreaRect.width();
        float headerH = 44f * dp;
        panelHeaderRect.set(leftEdge, keyAreaRect.top, rightEdge, keyAreaRect.top + headerH);
        panelCloseBtn.set(rightEdge - 60f * dp, keyAreaRect.top + 3f * dp, rightEdge - 5f * dp, keyAreaRect.top + headerH - 3f * dp);
        panelClearBtn.set(rightEdge - 128f * dp, keyAreaRect.top + 3f * dp, rightEdge - 65f * dp, keyAreaRect.top + headerH - 3f * dp);

        float contentTop = panelHeaderRect.bottom + 4f * dp;
        float pad = 6f * dp;

        if (panelMode == PanelMode.MATH || panelMode == PanelMode.MARKDOWN || panelMode == PanelMode.TOOLS) {
            buildWritingPanel(contentTop, pad);
        } else if (panelMode == PanelMode.EMOJI) {
            layoutPanelTabs(KeyboardLayouts.GLYPH_TAB_LABELS, glyphTabIndex);
            int safeTab = Math.max(0, Math.min(glyphTabIndex, KeyboardLayouts.GLYPH_PAGES.length - 1));
            String[] page = KeyboardLayouts.GLYPH_PAGES[safeTab];
            boolean isKaomojiTab = (safeTab == KeyboardLayouts.GLYPH_PAGES.length - 1);
            int cols = isKaomojiTab ? 2 : 8;
            float cellW = (w - pad * 2f) / cols;
            float cellH = 44f * dp;
            for (int i = 0; i < page.length; i++) {
                String g = page[i];
                int r = i / cols;
                int c = i % cols;
                float l = leftEdge + pad + c * cellW;
                float t = contentTop + r * cellH;
                RectF hit = new RectF(l, t, l + cellW, t + cellH);
                RectF draw = new RectF(l + 2f * dp, t + 2f * dp, l + cellW - 2f * dp, t + cellH - 2f * dp);
                panelItems.add(new PanelItem(g, g, false, hit, draw));
            }
            int totalRows = (page.length + cols - 1) / cols;
            panelMaxScrollY = Math.max(0f, totalRows * cellH + 8f * dp - (keyAreaRect.bottom - contentTop));
        } else if (panelMode == PanelMode.SNIPPETS) {
            List<String> snips = listener != null ? listener.getSnippets() : Collections.emptyList();
            int cols = 2;
            float cellW = (w - pad * 2f) / cols;
            float cellH = 46f * dp;
            for (int i = 0; i < snips.size(); i++) {
                int r = i / cols;
                int c = i % cols;
                String raw = snips.get(i);
                String trig = RedlinePrefs.snippetTrigger(raw);
                String s = RedlinePrefs.snippetBody(raw);
                String disp = (trig != null ? ";" + trig + " → " : "") + s.replace("\n", "↵");
                if (disp.length() > 22) disp = disp.substring(0, 21) + "…";
                float l = leftEdge + pad + c * cellW;
                float t = contentTop + r * cellH;
                RectF hit = new RectF(l, t, l + cellW, t + cellH);
                RectF draw = new RectF(l + 3f * dp, t + 3f * dp, l + cellW - 3f * dp, t + cellH - 3f * dp);
                panelItems.add(new PanelItem(disp, s, false, hit, draw));
            }
            int totalRows = (snips.size() + cols - 1) / cols;
            panelMaxScrollY = Math.max(0f, totalRows * cellH + 8f * dp - (keyAreaRect.bottom - contentTop));
        } else if (panelMode == PanelMode.CLIPBOARD) {
            List<String> items = listener != null ? listener.getClipboardItems() : Collections.emptyList();
            float itemH = 46f * dp;
            for (int i = 0; i < items.size(); i++) {
                String raw = items.get(i);
                boolean pinned = listener != null && listener.isClipPinned(raw);
                String disp = raw.replace('\n', ' ').trim();
                if (disp.length() > 44) disp = disp.substring(0, 43) + "…";
                float t = contentTop + i * itemH;
                RectF hit = new RectF(leftEdge, t, rightEdge, t + itemH);
                RectF draw = new RectF(leftEdge + pad, t + 2.5f * dp, rightEdge - pad, t + itemH - 2.5f * dp);
                panelItems.add(new PanelItem((pinned ? "★ " : "") + disp, raw, pinned, hit, draw));
            }
            panelMaxScrollY = Math.max(0f, items.size() * itemH + 8f * dp - (keyAreaRect.bottom - contentTop));
        }
        panelScrollY = Math.max(0f, Math.min(panelScrollY, panelMaxScrollY));
        bakePanelMetrics();
    }

    private void layoutPanelTabs(String[] labels, int selected) {
        float left = panelHeaderRect.left + 5f * dp;
        float gap = 3f * dp;
        float width = (panelCloseBtn.left - 5f * dp - left - (labels.length - 1) * gap) / labels.length;
        for (int i = 0; i < labels.length; i++) {
            float x = left + i * (width + gap);
            obtainPanelTab("TAB_" + i, labels[i], x, panelCloseBtn.top, x + width, panelCloseBtn.bottom, i == selected);
        }
    }

    private void buildWritingPanel(float top, float pad) {
        boolean math = panelMode == PanelMode.MATH;
        boolean tools = panelMode == PanelMode.TOOLS;
        if (math && !mathLoadAttempted) {
            mathLoadAttempted = true;
            mathTypeface = loadAssetFace("fonts/noto-sans-math.ttf");
        }
        RedlineWritingKeys.Entry[] entries;
        if (tools) {
            RedlineToolbar[] shortcuts = RedlineToolbar.values();
            entries = new RedlineWritingKeys.Entry[shortcuts.length - 1];
            for (int i = 0; i < entries.length; i++) {
                RedlineToolbar shortcut = shortcuts[i];
                entries[i] = new RedlineWritingKeys.Entry(shortcut.title, shortcut.name(), "");
            }
        } else if (math) {
            layoutPanelTabs(RedlineWritingKeys.MATH_TABS, mathTabIndex);
            entries = RedlineWritingKeys.mathEntries(mathTabIndex, mathTypeface);
        } else {
            layoutPanelTabs(RedlineWritingKeys.MD_TABS, markdownTabIndex);
            entries = RedlineWritingKeys.MD[markdownTabIndex];
        }

        float width = keyAreaRect.width() - 2f * pad;
        int cols = math ? (mathTabIndex == 0 ? 6 : Math.max(4, Math.min(8, (int) (width / (43f * dp)))))
                : (width >= 325f * dp ? 3 : 2);
        float cellW = width / cols;
        float cellH = 44f * dp;
        for (int i = 0; i < entries.length; i++) {
            RedlineWritingKeys.Entry entry = entries[i];
            float x = keyAreaRect.left + pad + (i % cols) * cellW;
            float y = top + (i / cols) * cellH;
            RectF hit = new RectF(x, y, x + cellW, y + cellH);
            RectF draw = new RectF(x + 2f * dp, y + 2f * dp, x + cellW - 2f * dp, y + cellH - 2f * dp);
            panelItems.add(new PanelItem(entry.label, entry.before, entry.after, entry.kind, hit, draw));
        }
        int numRows = (entries.length + cols - 1) / cols;
        panelMaxScrollY = Math.max(0f, top + numRows * cellH + 4f * dp - keyAreaRect.bottom);
        panelScrollY = Math.min(panelScrollY, panelMaxScrollY);
    }

    private void bakePanelMetrics() {
        // Pre-bake panel tab metrics
        pSmall.setTypeface(Typeface.SANS_SERIF);
        for (int i = 0; i < panelTabCount; i++) {
            ToolbarBtn tab = panelTabs.get(i);
            float sz = 10.5f * dp;
            pSmall.setTextSize(sz);
            float avail = Math.max(1f, tab.rect.width() - 4f * dp);
            float measured = pSmall.measureText(tab.label);
            if (measured > avail) {
                sz = sz * avail / measured;
                pSmall.setTextSize(sz);
            }
            tab.fittedTextSize = sz;
            tab.baselineOffset = -(pSmall.descent() + pSmall.ascent()) * 0.5f;
        }
        pSmall.setTypeface(uiTypeface);

        // Pre-bake panel item metrics (zero measureText / codePointCount / ascent / descent in drawPanel)
        Typeface safeMathFace = mathTypeface != null ? mathTypeface : Typeface.SANS_SERIF;
        for (int i = 0; i < panelItems.size(); i++) {
            PanelItem item = panelItems.get(i);
            if (panelMode == PanelMode.CLIPBOARD) {
                item.typeface = Typeface.MONOSPACE;
                item.fittedTextSize = 13f * dp;
                pText.setTypeface(item.typeface);
                pText.setTextSize(item.fittedTextSize);
                item.baselineOffset = -(pText.descent() + pText.ascent()) * 0.5f;
            } else if (panelMode == PanelMode.MATH || panelMode == PanelMode.MARKDOWN || panelMode == PanelMode.TOOLS) {
                item.typeface = (panelMode == PanelMode.MATH) ? safeMathFace : Typeface.SANS_SERIF;
                float sz = (panelMode == PanelMode.MATH && item.label.codePointCount(0, item.label.length()) <= 2
                        ? 20f : 13f) * dp;
                pText.setTypeface(item.typeface);
                pText.setTextSize(sz);
                float avail = Math.max(1f, item.drawRect.width() - 6f * dp);
                float measured = pText.measureText(item.label);
                if (measured > avail) {
                    sz = sz * avail / measured;
                    pText.setTextSize(sz);
                }
                item.fittedTextSize = sz;
                item.baselineOffset = -(pText.descent() + pText.ascent()) * 0.5f;
            } else if (panelMode == PanelMode.EMOJI) {
                boolean wide = item.label.length() > 3;
                item.typeface = Typeface.SANS_SERIF;
                float sz = (wide ? 12.5f : 20f) * dp;
                pText.setTypeface(item.typeface);
                pText.setTextSize(sz);
                if (wide) {
                    float avail = Math.max(1f, item.drawRect.width() - 6f * dp);
                    float measured = pText.measureText(item.label);
                    if (measured > avail) {
                        sz = sz * avail / measured;
                        pText.setTextSize(sz);
                    }
                }
                item.fittedTextSize = sz;
                item.baselineOffset = -(pText.descent() + pText.ascent()) * 0.5f;
            } else {
                item.typeface = Typeface.MONOSPACE;
                float sz = 12.5f * dp;
                pText.setTypeface(item.typeface);
                pText.setTextSize(sz);
                item.fittedTextSize = sz;
                item.baselineOffset = -(pText.descent() + pText.ascent()) * 0.5f;
            }
        }
    }

    private void markDeckDirty() {
        deckCacheDirty = true;
    }

    private void releaseDeckCache() {
        if (Build.VERSION.SDK_INT >= 29 && api29DeckNode != null) {
            api29DeckNode.discard();
        }
        if (deckBitmap != null) {
            deckBitmap.recycle();
            deckBitmap = null;
            deckBitmapCanvas = null;
        }
        deckCacheW = 0;
        deckCacheH = 0;
        deckCacheDirty = true;
    }

    private boolean canUseStaticDeckCache() {
        return panelMode == PanelMode.NONE
                && !voiceListening
                && !skin.animates()
                && !shadowOverflowsKeyBounds();
    }

    private boolean shadowOverflowsKeyBounds() {
        if (skin.shadowDepthDp <= 0) return false;
        switch (skin.shadow) {
            case KeySkin.SD_LONG:
            case KeySkin.SD_NEON:
                return true;
            case KeySkin.SD_SOFT:
                return (skin.shadowDepthDp * 0.96f + 1.4f) > (3.0f + skin.gapDp * 0.5f);
            case KeySkin.SD_FLOAT:
                return (skin.shadowDepthDp * 1.3f) > (3.0f + skin.gapDp * 0.5f);
            default:
                return false;
        }
    }

    private boolean drawCachedStaticDeck(Canvas c, int w, int h, long now) {
        boolean hw = c.isHardwareAccelerated();
        if (Build.VERSION.SDK_INT >= 29 && hw) {
            if (api29DeckNode == null) {
                api29DeckNode = new Api29DeckNode();
            }
            if (deckCacheDirty || deckCacheW != w || deckCacheH != h || !api29DeckNode.hasDisplayList()) {
                Canvas rc = api29DeckNode.beginRecording(w, h);
                drawStaticDeckContents(rc, w, h, now);
                api29DeckNode.endRecording();
                deckCacheW = w;
                deckCacheH = h;
                deckCacheDirty = false;
            }
            api29DeckNode.draw(c);
            return true;
        }

        // Software / API 26-28 Bitmap fallback
        if (deckBitmap == null || deckCacheW != w || deckCacheH != h || deckBitmap.isRecycled()) {
            if (deckBitmap != null) {
                deckBitmap.recycle();
                deckBitmap = null;
                deckBitmapCanvas = null;
            }
            try {
                deckBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                deckBitmapCanvas = new Canvas(deckBitmap);
                deckCacheW = w;
                deckCacheH = h;
                deckCacheDirty = true;
            } catch (OutOfMemoryError oom) {
                deckBitmap = null;
                deckBitmapCanvas = null;
                return false;
            }
        }
        if (deckCacheDirty) {
            drawStaticDeckContents(deckBitmapCanvas, w, h, now);
            deckCacheDirty = false;
        }
        c.drawBitmap(deckBitmap, 0f, 0f, null);
        return true;
    }

    private void drawStaticDeckContents(Canvas c, int w, int h, long now) {
        pDeck.setColor(theme.deckBg);
        c.drawRect(0, 0, w, h, pDeck);
        drawToolbarStrip(c, w, now, 0.00833f, true);

        float radius = keyRadiusDp * dp;
        int numRows = rows.size();
        for (int r = 0; r < numRows; r++) {
            List<KeySpec> row = rows.get(r);
            List<KeyMetric> mRow = (r < rowMetrics.size()) ? rowMetrics.get(r) : null;
            int cols = row.size();
            for (int i = 0; i < cols; i++) {
                KeySpec key = row.get(i);
                KeyMetric m = (mRow != null && i < mRow.size()) ? mRow.get(i) : null;
                drawKey(c, key, m, radius, false, 0f, 0f, now);
            }
        }
    }

    private void drawToolbarStrip(Canvas c, int w, long now, float dt, boolean staticIdleOnly) {
        if (!staticIdleOnly) {
            pDeck.setColor(theme.deckBg);
            c.drawRect(0, 0, w, toolbarRect.bottom, pDeck);
        }
        pFill.setColor(theme.toolbarBg);
        c.drawRect(toolbarRect, pFill);

        if (neonFactor > 0.05f && horizonBleedShader != null) {
            pFill.setShader(horizonBleedShader);
            c.drawRect(0, 0, w, 18f * dp, pFill);
            pFill.setShader(null);
        }

        // Broken rail and status lights echo the low-resolution controls.
        pFill.setColor(theme.dividerColor);
        c.drawRect(toolbarRect.left, 0, toolbarRect.right, dp, pFill);
        pFill.setColor((!staticIdleOnly && voiceListening) ? theme.accentSecondary : theme.accentPrimary);
        c.drawRect(toolbarRect.left + 6f * dp, 0,
                Math.min(toolbarRect.left + 47f * dp, toolbarRect.right), 2f * dp, pFill);
        pFill.setColor(theme.accentSecondary);
        c.drawRect(toolbarRect.right - 14f * dp, 0, toolbarRect.right - 10f * dp, 2f * dp, pFill);
        c.drawRect(toolbarRect.right - 7f * dp, 0, toolbarRect.right - 4f * dp, 2f * dp, pFill);

        pFill.setColor(theme.dividerColor);
        c.drawRect(0, toolbarRect.bottom - 1f, w, toolbarRect.bottom, pFill);

        drawToolbar(c, now, dt, staticIdleOnly);
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        long now = SystemClock.uptimeMillis();
        float dt = (lastFrameTimeMs > 0L)
                ? Math.min(0.05f, Math.max(0.001f, (now - lastFrameTimeMs) / 1000f))
                : 0.00833f;
        lastFrameTimeMs = now;

        // O(1)/frame shader matrix update inside KeySkin
        skin.beginFrame(now, w);

        boolean needsNextFrame = false;
        boolean animOn = animatorsEnabled();

        // Non-keyboard panel modes draw live
        if (panelMode != PanelMode.NONE) {
            pDeck.setColor(theme.deckBg);
            c.drawRect(0, 0, w, h, pDeck);
            drawToolbarStrip(c, w, now, dt, false);

            if (voiceListening && isAttachedToWindow() && getWindowVisibility() == VISIBLE) {
                needsNextFrame = true;
            }

            if (panelMode == PanelMode.EDITING) {
                if (needsNextFrame) postInvalidateOnAnimation();
                return;
            }
            if (panelMode == PanelMode.ARCADE) {
                RedlineArcadeGame game = ensureArcadeGame();
                game.updateAndDraw(c, keyAreaRect.left, keyAreaRect.top, keyAreaRect.right, keyAreaRect.bottom, arcadeHost);
                if (game.needsFrame() || needsNextFrame) postInvalidateOnAnimation();
                return;
            }
            if (panelMode == PanelMode.ARCADE2) {
                RedlineSideScrollerGame game2 = ensureSideScrollerGame();
                game2.updateAndDraw(c, keyAreaRect.left, keyAreaRect.top, keyAreaRect.right, keyAreaRect.bottom, arcadeHost);
                if (game2.needsFrame() || needsNextFrame) postInvalidateOnAnimation();
                return;
            }
            if (panelMode == PanelMode.ULTRON_MENU) {
                drawUltronMenu(c);
                if (needsNextFrame) postInvalidateOnAnimation();
                return;
            }
            if (drawPanel(c, dt) || needsNextFrame) {
                postInvalidateOnAnimation();
            }
            return;
        }

        // Step active keycap spring depression
        boolean hasActiveKey = (pressedKey != null && !swipeGlideActive && !isDevBarKey(pressedKey));
        if (hasActiveKey) {
            if (animOn) {
                float step = 1f - (float) Math.exp(-38f * dt);
                pressedSpringDisp += (1f - pressedSpringDisp) * step;
                if (1f - pressedSpringDisp > 0.01f) needsNextFrame = true;
            } else {
                pressedSpringDisp = 1f;
            }
        } else {
            pressedSpringDisp = 0f;
        }

        // Step 12-slot dt-normalized spring & ease-out-cubic afterglow ring
        boolean hasAnyGlow = false;
        boolean hasAnySpring = false;
        if (animOn) {
            for (int i = 0; i < MAX_GLOW_SLOTS; i++) {
                KeySpec gk = glowKeys[i];
                if (gk == null) continue;
                boolean glowLive = (neonFactor > 0.05f && now < glowEnds[i]);
                boolean springLive = (Math.abs(glowSpringDisp[i]) > 0.004f || Math.abs(glowSpringVel[i]) > 0.02f);
                if (springLive) {
                    // Critically/slightly-underdamped spring (k=340, c=26) -> snappy 60/90/120Hz tactile rebound
                    float acc = -340f * glowSpringDisp[i] - 26f * glowSpringVel[i];
                    glowSpringVel[i] += acc * dt;
                    glowSpringDisp[i] += glowSpringVel[i] * dt;
                    if (Math.abs(glowSpringDisp[i]) <= 0.004f && Math.abs(glowSpringVel[i]) <= 0.02f) {
                        glowSpringDisp[i] = 0f;
                        glowSpringVel[i] = 0f;
                        springLive = false;
                    }
                }
                if (glowLive || springLive) {
                    if (glowLive) hasAnyGlow = true;
                    if (springLive) hasAnySpring = true;
                    needsNextFrame = true;
                } else {
                    glowKeys[i] = null;
                    glowRow[i] = -1;
                    glowCol[i] = -1;
                    glowStarts[i] = 0L;
                    glowEnds[i] = 0L;
                    glowSpringDisp[i] = 0f;
                    glowSpringVel[i] = 0f;
                }
            }
        } else {
            clearAfterglows();
        }

        float radius = keyRadiusDp * dp;

        // 1. Static idle-deck cache fast path OR full draw fallback
        boolean usedCache = canUseStaticDeckCache() && drawCachedStaticDeck(c, w, h, now);
        if (usedCache) {
            // Overdraw toolbar only when live dynamic toolbar content is active
            boolean liveDevPress = devBarVisible && pressedKey != null && isDevBarKey(pressedKey);
            if (voiceListening || transientBanner != null || liveDevPress) {
                drawToolbarStrip(c, w, now, dt, false);
            }

            // Redraw ONLY animating/glowing keys & currently pressed key over cleared bounds
            if (hasAnyGlow || hasAnySpring) {
                for (int i = 0; i < MAX_GLOW_SLOTS; i++) {
                    KeySpec gk = glowKeys[i];
                    if (gk == null || (hasActiveKey && gk == pressedKey)) continue;
                    clearKeyCell(c, gk);
                    KeyMetric gm = getMetricForSlot(glowRow[i], glowCol[i], gk);
                    float ag = (neonFactor > 0.05f && now < glowEnds[i]) ? computeAfterglowAlpha(i, now) : 0f;
                    drawKey(c, gk, gm, radius, false, ag, glowSpringDisp[i], now);
                }
            }
            if (hasActiveKey) {
                clearKeyCell(c, pressedKey);
                KeyMetric pm = getMetricForSlot(pressedRow, pressedCol, pressedKey);
                drawKey(c, pressedKey, pm, radius, true, 0f, pressedSpringDisp, now);
            }
        } else {
            pDeck.setColor(theme.deckBg);
            c.drawRect(0, 0, w, h, pDeck);
            drawToolbarStrip(c, w, now, dt, false);

            int numRows = rows.size();
            for (int r = 0; r < numRows; r++) {
                List<KeySpec> row = rows.get(r);
                List<KeyMetric> mRow = (r < rowMetrics.size()) ? rowMetrics.get(r) : null;
                int cols = row.size();
                for (int i = 0; i < cols; i++) {
                    KeySpec key = row.get(i);
                    KeyMetric m = (mRow != null && i < mRow.size()) ? mRow.get(i) : null;
                    boolean isP = (hasActiveKey && key == pressedKey);
                    float ag = (!isP && hasAnyGlow) ? getAfterglowAlpha(key, now) : 0f;
                    float disp = isP ? pressedSpringDisp : (hasAnySpring ? getSpringDisp(key) : 0f);
                    drawKey(c, key, m, radius, isP, ag, disp, now);
                }
            }
        }

        // 2. Overlay press FX (recompute keyOutline per key before skin.drawPress!)
        if (skin.pressFx != KeySkin.FX_DISCHARGE && skin.pressFx != KeySkin.FX_FLASH && skin.pressFx != KeySkin.FX_SINK) {
            int fxColor = skin.accentColor != 0 ? skin.accentColor : theme.accentPrimary;
            float gapHalf = skin.gapDp > 0 ? skin.gapDp * dp * 0.5f : 0f;
            if (hasAnyGlow) {
                for (int i = 0; i < MAX_GLOW_SLOTS; i++) {
                    KeySpec gk = glowKeys[i];
                    if (gk != null && now < glowEnds[i] && (!hasActiveKey || gk != pressedKey)) {
                        keyFace.set(gk.drawRect);
                        if (gapHalf > 0f) keyFace.inset(gapHalf, gapHalf);
                        if (!keyFace.isEmpty()) {
                            skin.path(keyOutline, keyFace, radius);
                            skin.drawPress(c, keyOutline, keyFace, false, computeAfterglowAlpha(i, now), fxColor);
                        }
                    }
                }
            }
            if (hasActiveKey && !pressedKey.drawRect.isEmpty()) {
                keyFace.set(pressedKey.drawRect);
                if (gapHalf > 0f) keyFace.inset(gapHalf, gapHalf);
                if (!keyFace.isEmpty()) {
                    skin.path(keyOutline, keyFace, radius);
                    skin.drawPress(c, keyOutline, keyFace, true, 1f, fxColor);
                }
            }
        }

        if (skin.animates() || (hasActiveKey && skin.pressFx == KeySkin.FX_GLITCH)) {
            needsNextFrame = true;
        }
        if (voiceListening && isAttachedToWindow() && getWindowVisibility() == VISIBLE) {
            needsNextFrame = true;
        }

        // 3. Time-aged Velocity-Tapered Plasma Swipe Ribbon (or ~220ms fadeout)
        if (swipeGlideActive && swipeCount >= 2) {
            if (drawNeonSwipeTrail(c, 1.0f, now)) {
                needsNextFrame = true;
            }
        } else if (swipeCount >= 2 && now < swipeFadeEndMs) {
            float fade = Math.max(0f, Math.min(1f, (swipeFadeEndMs - now) / (float) SWIPE_FADE_MS));
            drawNeonSwipeTrail(c, fade, now);
            needsNextFrame = true;
        } else if (!swipeGlideActive && pressedKey == null && swipeCount > 0) {
            swipeCount = 0;
            swipePathDirty = true;
        }

        // 4. Spring-eased floating key preview OR sliding long-press popup
        if (hasActiveKey && !spaceTrackpadActive && !deleteSwipeActive) {
            if (longPressActive && pressedKey.popups != null && pressedKey.popups.length > 0) {
                drawPopupStrip(c, pressedKey);
            } else if (showKeyPopup && !passwordMode && (pressedKey.isPrintable() || swipeUpTriggered)) {
                if (drawKeyPreview(c, pressedKey, now)) {
                    needsNextFrame = true;
                }
            }
        }

        if (needsNextFrame) {
            postInvalidateOnAnimation();
        }
    }

    private void clearKeyCell(Canvas c, KeySpec k) {
        float l = Math.max(keyAreaRect.left, k.bounds.left);
        float t = Math.max(keyAreaRect.top, k.bounds.top);
        float r = Math.min(keyAreaRect.right, k.bounds.right);
        float b = Math.min(getHeight(), k.bounds.bottom);
        if (r > l && b > t) {
            pDeck.setColor(theme.deckBg);
            c.drawRect(l, t, r, b, pDeck);
        }
    }

    private KeyMetric getMetricForSlot(int r, int col, KeySpec k) {
        if (r >= 0 && r < rowMetrics.size()) {
            List<KeyMetric> mRow = rowMetrics.get(r);
            if (col >= 0 && col < mRow.size() && r < rows.size() && col < rows.get(r).size()
                    && rows.get(r).get(col) == k) {
                return mRow.get(col);
            }
        }
        return null;
    }

    private boolean isDevBarKey(KeySpec k) {
        if (k == null) return false;
        for (int i = 0; i < devBarKeys.size(); i++) {
            if (devBarKeys.get(i) == k) return true;
        }
        return false;
    }

    private void drawToolbar(Canvas c, long now, float dt, boolean staticIdleOnly) {
        pSmall.setTextAlign(Paint.Align.CENTER);
        float r = 6f * dp;

        // Live AI Voice HUD mode (vsync-native 120Hz equalizer + Paint.breakText clipping)
        if (!staticIdleOnly && voiceListening) {
            float barLerp = 1f - (float) Math.exp(-16f * dt);
            for (int i = 0; i < voiceBars.length; i++) {
                float phase = (float) Math.sin(now * 0.012 + i * 0.65);
                float env = 1f - Math.abs(i - 6.5f) / 8.5f;
                float want = Math.max(0.12f, Math.min(1f, (0.22f + targetRms * 0.85f) * (0.55f + 0.45f * phase) * env + 0.12f));
                voiceBars[i] += (want - voiceBars[i]) * barLerp;
            }

            drawNeonOutline(c, voiceStopRect, r, theme.accentPrimary, 0.9f);
            pFill.setColor(theme.actionKeyBg);
            c.drawRoundRect(voiceStopRect, r, r, pFill);
            pSmall.setColor(theme.actionKeyText);
            pSmall.setTextSize(11f * dp);
            drawCenteredText(c, "■ STOP", voiceStopRect, pSmall);

            // 14-bar live neon audio spectrum
            float waveLeft = voiceStopRect.right + 8f * dp;
            float barW = 3.2f * dp;
            float gap = 2.6f * dp;
            float maxBarH = toolbarRect.height() - 14f * dp;
            float cy = toolbarRect.centerY();
            for (int i = 0; i < voiceBars.length; i++) {
                float bh = Math.max(4f * dp, voiceBars[i] * maxBarH);
                float bx = waveLeft + i * (barW + gap);
                pFill.setColor((i % 2 == 0) ? theme.accentPrimary : theme.accentSecondary);
                c.drawRoundRect(bx, cy - bh / 2f, bx + barW, cy + bh / 2f, 2f * dp, 2f * dp, pFill);
            }

            // Streaming partial transcript or status (exact Paint.breakText() tail clipping)
            float txtLeft = waveLeft + voiceBars.length * (barW + gap) + 10f * dp;
            float txtRight = toolbarRect.right - 6f * dp;
            if (txtRight > txtLeft + 16f * dp) {
                String msg = !voicePartialText.isEmpty() ? voicePartialText : voiceStatusText;
                pSmall.setTextAlign(Paint.Align.LEFT);
                pSmall.setColor(!voicePartialText.isEmpty() ? theme.primaryText : theme.accentSecondary);
                pSmall.setTextSize(12f * dp);
                float availW = txtRight - txtLeft;
                float textY = toolbarRect.centerY() - (pSmall.descent() + pSmall.ascent()) * 0.5f;
                c.save();
                c.clipRect(txtLeft, toolbarRect.top, txtRight, toolbarRect.bottom);
                if (pSmall.measureText(msg) <= availW) {
                    c.drawText(msg, txtLeft, textY, pSmall);
                } else {
                    float ellW = pSmall.measureText("…");
                    float remW = Math.max(1f, availW - ellW);
                    int keep = pSmall.breakText(msg, false, remW, null);
                    int startIdx = Math.max(0, msg.length() - keep);
                    if (startIdx > 0 && startIdx < msg.length() && Character.isLowSurrogate(msg.charAt(startIdx))) {
                        startIdx++;
                    }
                    c.drawText("…", txtLeft, textY, pSmall);
                    if (startIdx < msg.length()) {
                        c.drawText(msg, startIdx, msg.length(), txtLeft + ellW, textY, pSmall);
                    }
                }
                c.restore();
                pSmall.setTextAlign(Paint.Align.CENTER);
            }
            return;
        }

        // Full-width neon overlay pill for transient banners (never collides with toolbar buttons!)
        if (!staticIdleOnly && transientBanner != null) {
            bannerRect.set(toolbarRect.left + 6f * dp, toolbarRect.top + 5f * dp,
                    toolbarRect.right - 6f * dp, toolbarRect.bottom - 3.5f * dp);
            pFill.setColor(theme.chipBg);
            c.drawRoundRect(bannerRect, r, r, pFill);
            if (neonFactor > 0.1f) {
                drawNeonOutline(c, bannerRect, r, theme.accentSecondary, 0.55f);
            }
            pStroke.setColor(theme.accentSecondary);
            pStroke.setStrokeWidth(1.1f * dp);
            c.drawRoundRect(bannerRect, r, r, pStroke);
            pSmall.setColor(theme.accentSecondary);
            pSmall.setTextSize(11.5f * dp);
            c.save();
            c.clipRect(bannerRect.left + 6f * dp, bannerRect.top, bannerRect.right - 6f * dp, bannerRect.bottom);
            drawFittedLabel(c, transientBanner, bannerRect, pSmall);
            c.restore();
            return;
        }

        boolean useCutCorners = !devBarVisible && toolbarStyle == 0;
        if (!devBarVisible) {
            pSmall.setTypeface(toolbarTypeface);
            if (toolbarStyle == 1) r = 16f * dp;
        }
        for (int i = 0; i < toolbarBtnCount; i++) {
            ToolbarBtn b = toolbarButtons.get(i);
            boolean isVoiceBtn = "VOICE".equals(b.id);
            boolean flat = !devBarVisible && toolbarStyle == 2 && !b.active;
            if (useCutCorners) {
                setCutCorners(b.rect, 4f * dp);
            }
            if (!flat) {
                pFill.setColor(b.active ? theme.keyPressedBg : theme.chipBg);
                if (useCutCorners) {
                    c.drawPath(keyOutline, pFill);
                } else {
                    c.drawRoundRect(b.rect, r, r, pFill);
                }
            }

            if ((b.active || isVoiceBtn) && neonFactor > 0.1f) {
                int glowCol = isVoiceBtn ? theme.accentSecondary : theme.accentPrimary;
                float glowStr = b.active ? 0.85f : 0.40f;
                if (useCutCorners) {
                    drawNeonPathOutline(c, keyOutline, glowCol, glowStr);
                } else {
                    drawNeonOutline(c, b.rect, r, glowCol, glowStr);
                }
            }
            pStroke.setColor(b.active ? theme.accentPrimary : (isVoiceBtn ? theme.accentSecondary : theme.keyBorder));
            pStroke.setStrokeWidth(1f * dp);
            if (!flat) {
                if (useCutCorners) c.drawPath(keyOutline, pStroke);
                else c.drawRoundRect(b.rect, r, r, pStroke);
            }

            boolean edit = "EDITING".equals(b.id);
            pSmall.setColor(b.active && !edit ? theme.accentPrimary
                    : (isVoiceBtn ? theme.accentSecondary : theme.primaryText));
            pSmall.setTextSize(b.fittedTextSize);
            boolean scriptBtn = "SCRIPT".equals(b.id);
            Typeface prevFace = pSmall.getTypeface();
            if (scriptBtn) pSmall.setTypeface(faceFor(b.label, prevFace));
            c.drawText(b.label, b.rect.centerX(), b.rect.centerY() + b.baselineOffset, pSmall);
            if (scriptBtn) pSmall.setTypeface(prevFace);

            if (edit && textEditingShortcut.isFocused()) {
                pStroke.setColor(theme.accentPrimary);
                pStroke.setStrokeWidth(1.5f * dp);
                if (useCutCorners) c.drawPath(keyOutline, pStroke);
                else c.drawRoundRect(b.rect, r, r, pStroke);
            }
        }
        pSmall.setTypeface(uiTypeface);

        if (devBarVisible) {
            Typeface devTf = devBarTypeface != null ? devBarTypeface : uiTypeface;
            pSmall.setTypeface(devTf);
            boolean glow = neonFactor > 0.1f;
            for (int i = 0; i < devBarKeys.size(); i++) {
                KeySpec k = devBarKeys.get(i);
                KeyMetric m = devBarMetrics[i];
                boolean ctrlOrAltHeld = (k.code == KeySpec.CODE_CTRL && (ctrlActive || altActive))
                        || (k.code == KeySpec.CODE_ALT && altActive);
                boolean active = ctrlOrAltHeld || (!staticIdleOnly && k == pressedKey);
                pFill.setColor(active ? theme.keyPressedBg : theme.specialKeyBg);
                c.drawRoundRect(k.drawRect, r, r, pFill);

                if (active && neonFactor > 0.05f) {
                    drawNeonOutline(c, k.drawRect, r, theme.accentSecondary, 0.9f);
                }
                pStroke.setColor(active ? theme.accentSecondary : theme.keyBorder);
                pStroke.setStrokeWidth(active ? 1.4f * dp : 1f * dp);
                c.drawRoundRect(k.drawRect, r, r, pStroke);

                // ◈ held CTRL / ALT: a lit LED in the key's top-left corner (clear of top-right alt hint)
                if (ctrlOrAltHeld) {
                    pFill.setColor(theme.accentSecondary);
                    c.drawCircle(k.drawRect.left + 4.5f * dp, k.drawRect.top + 4.5f * dp, 1.8f * dp, pFill);
                }

                // Swipe-up / long-press alt action hint in top-right corner of DevBar key
                boolean hasDevAlt = k.altText != null && !k.altText.isEmpty() && k.drawRect.height() >= 22f * dp;
                if (hasDevAlt) {
                    boolean altHighlight = (k.code == KeySpec.CODE_CTRL && altActive)
                            || (!staticIdleOnly && k == pressedKey && swipeUpTriggered);
                    pHint.setColor(altHighlight ? theme.accentSecondary : theme.hintText);
                    pHint.setTextSize((k.altText.length() > 3 ? 6.4f : 7.2f) * dp);
                    c.drawText(k.altText, k.drawRect.right - 2.5f * dp, k.drawRect.top + 8.5f * dp, pHint);
                }

                float tx = k.drawRect.centerX();
                float ty = k.drawRect.centerY() + m.lowerBaselineOffset + (hasDevAlt ? 2.5f * dp : 0f);
                pSmall.setTextSize(m.lowerTextSize);

                // GPU-native translucent halo pass (zero setShadowLayer software Gaussian blur!)
                if (glow) {
                    int haloColor = active ? theme.accentSecondary : theme.accentPrimary;
                    pSmall.setStyle(Paint.Style.STROKE);
                    pSmall.setStrokeWidth((active ? 2.6f : 1.8f) * dp);
                    pSmall.setColor(RedlineTheme.withAlpha(haloColor, Math.round((active ? 105 : 58) * neonFactor)));
                    c.drawText(k.label, tx, ty, pSmall);
                    pSmall.setStyle(Paint.Style.FILL);
                }

                pSmall.setColor(active ? theme.accentSecondary : theme.primaryText);
                c.drawText(k.label, tx, ty, pSmall);
            }
            pSmall.setTypeface(uiTypeface);
            return;
        }

        pText.setTypeface(keyTypeface);
        for (int i = 0; i < suggestionChipCount; i++) {
            SuggestionChip chip = suggestionChips.get(i);
            pFill.setColor(theme.chipBg);
            c.drawRoundRect(chip.rect, r, r, pFill);

            int rim = chip.isQuickPaste ? theme.accentSecondary : (i == 0 ? theme.accentPrimary : theme.keyBorder);
            if ((i == 0 || chip.isQuickPaste) && neonFactor > 0.1f) {
                drawNeonOutline(c, chip.rect, r, rim, 0.45f);
            }
            pStroke.setColor(rim);
            pStroke.setStrokeWidth(1f * dp);
            c.drawRoundRect(chip.rect, r, r, pStroke);

            pText.setColor(chip.isQuickPaste ? theme.accentSecondary : theme.chipText);
            pText.setTextSize(chip.fittedTextSize);
            c.save();
            c.clipRect(chip.rect.left + 2f * dp, chip.rect.top, chip.rect.right - 2f * dp, chip.rect.bottom);
            c.drawText(chip.displayLabel, chip.rect.centerX(), chip.rect.centerY() + chip.baselineOffset, pText);
            c.restore();
        }
    }

    private void drawKey(Canvas c, KeySpec key, KeyMetric metric, float radius,
                         boolean isPressed, float afterglow, float springDisp, long now) {
        boolean isAction = (key.code == KeySpec.CODE_ENTER);
        boolean isEffectiveShift = (shiftState != SHIFT_OFF || chordShiftPointerId != -1);
        boolean isShiftActive = (key.code == KeySpec.CODE_SHIFT && isEffectiveShift);
        boolean isCapsLock = (key.code == KeySpec.CODE_SHIFT && shiftState == SHIFT_LOCK);
        boolean isDelSwipe = (isPressed && key.code == KeySpec.CODE_DELETE && deleteSwipeActive);

        int bg;
        int border;
        if (isAction) {
            bg = theme.actionKeyBg;
            border = theme.accentPrimary;
        } else if (isDelSwipe) {
            bg = theme.keyPressedBg;
            border = theme.accentSecondary;
        } else if (isPressed) {
            bg = theme.keyPressedBg;
            border = theme.accentPrimary;
        } else if (isShiftActive) {
            bg = theme.keyPressedBg;
            border = isCapsLock ? theme.accentSecondary : theme.accentPrimary;
        } else if (key.special) {
            bg = theme.specialKeyBg;
            border = theme.keyBorder;
        } else {
            bg = theme.keyBg;
            border = theme.keyBorder;
        }

        // Key Studio colour overrides (0 = follow theme)
        if (!isAction && !isPressed && !isShiftActive && !isDelSwipe) {
            if (key.special) {
                if (skin.specialColor != 0) bg = skin.specialColor;
            } else if (skin.fillColor != 0) {
                bg = skin.fillColor;
            }
        }
        int accent = skin.accentColor != 0 ? skin.accentColor : theme.accentPrimary;
        if (skin.accentColor != 0 && border == theme.accentPrimary) border = accent;

        keyFace.set(key.drawRect);
        if (keyFace.isEmpty()) return;

        boolean hasSpringTransform = Math.abs(springDisp) > 0.002f;
        if (hasSpringTransform) {
            float scale = 1f - 0.032f * springDisp;
            float dy = 0.8f * dp * springDisp;
            c.save();
            c.translate(0f, dy);
            c.scale(scale, scale, keyFace.centerX(), keyFace.centerY());
        }

        // Shape, shadow, texture & border; single frame timestamp `now` (zero SystemClock calls per key)
        skin.drawBody(c, keyFace, keyOutline, radius, bg, border, isPressed || isShiftActive || isDelSwipe,
                isPressed, accent, theme.dividerColor, neonFactor, now);
        if (isPressed || afterglow > 0f) {
            if (skin.pressFx == KeySkin.FX_DISCHARGE) {
                drawKeyDischarge(c, keyFace, isPressed, afterglow, isDelSwipe);
            } else if (skin.pressFx == KeySkin.FX_FLASH) {
                skin.drawPress(c, keyOutline, keyFace, isPressed, isPressed ? 1f : afterglow,
                        isDelSwipe ? theme.accentSecondary : accent);
            }
        }

        // Caps lock plasma bar
        if (isCapsLock) {
            pFill.setColor(theme.accentSecondary);
            float bw = keyFace.width() * 0.46f;
            float cx = keyFace.centerX();
            c.drawRect(cx - bw / 2f, keyFace.bottom - 5.5f * dp,
                    cx + bw / 2f, keyFace.bottom - 3.5f * dp, pFill);
        }

        // Label text (zero String allocations, pre-baked metrics!)
        String display = key.label;
        boolean useUpperMetric = false;
        boolean dynamicLabel = false;
        if (isAction) {
            display = actionLabel;
        } else if (isDelSwipe) {
            display = "WORD";
            dynamicLabel = true;
        } else if (key.code == KeySpec.CODE_SPACE) {
            if (isPressed && spaceTrackpadActive) {
                display = "◀  CURSOR  ▶";
                dynamicLabel = true;
            } else if (ctrlActive && altActive) {
                display = "CTRL + ALT";
                dynamicLabel = true;
            } else if (ctrlActive) {
                display = "CTRL ACTIVE";
                dynamicLabel = true;
            } else if (altActive) {
                display = "ALT ACTIVE";
                dynamicLabel = true;
            } else {
                display = "SPACE";
            }
        } else if (key.isLetter() && isEffectiveShift) {
            display = key.upperLabel;
            useUpperMetric = true;
        } else if (key.code == KeySpec.CODE_SHIFT) {
            display = isCapsLock ? "⇪" : "⇧";
            useUpperMetric = isCapsLock;
        }

        int contrastBg = skin.effectiveFillColor(bg, accent, isPressed);
        boolean needContrastGuard = (skin.texture == KeySkin.TX_RIMLIGHT)
                || (skin.fillColor != 0)
                || (skin.specialColor != 0);
        int txtColor;
        if (isAction) {
            txtColor = (skin.texture == KeySkin.TX_RIMLIGHT)
                    ? RedlineTheme.ensureContrast(theme.actionKeyText, contrastBg, 4.5)
                    : theme.actionKeyText;
        } else if (isDelSwipe) {
            txtColor = needContrastGuard
                    ? RedlineTheme.ensureContrast(theme.accentSecondary, contrastBg, 4.5)
                    : theme.accentSecondary;
        } else if (key.code == KeySpec.CODE_SPACE) {
            int baseSpace = ((isPressed && spaceTrackpadActive) || ctrlActive || altActive)
                    ? theme.accentSecondary : theme.hintText;
            txtColor = needContrastGuard
                    ? RedlineTheme.ensureContrast(baseSpace, contrastBg, 4.5)
                    : baseSpace;
        } else if (skin.labelColor != 0) {
            txtColor = skin.labelColor;
        } else {
            txtColor = needContrastGuard
                    ? RedlineTheme.ensureContrast(theme.primaryText, contrastBg, 4.5)
                    : theme.primaryText;
        }

        if (key.code == KeySpec.CODE_SPACE) {
            pSmall.setColor(txtColor);
            float labelW;
            if (!dynamicLabel && metric != null) {
                pSmall.setTextSize(metric.lowerTextSize);
                c.drawText(display, keyFace.centerX(), keyFace.centerY() + metric.lowerBaselineOffset, pSmall);
                labelW = metric.spaceLabelWidth;
            } else {
                pSmall.setTextSize(10.5f * dp * Math.min(1.15f, fontScale));
                drawFittedLabel(c, display, keyFace, pSmall);
                labelW = pSmall.measureText(display);
            }

            pFill.setColor((isPressed && spaceTrackpadActive) ? theme.accentSecondary : theme.accentPrimary);
            float centerY = keyFace.centerY();
            if (keyFace.width() > labelW + 40f * dp) {
                c.drawRect(keyFace.left + 9f * dp, centerY - dp,
                        keyFace.left + 15f * dp, centerY + dp, pFill);
                c.drawRect(keyFace.right - 15f * dp, centerY - dp,
                        keyFace.right - 9f * dp, centerY + dp, pFill);
            }
        } else if (!dynamicLabel && metric != null) {
            pText.setColor(txtColor);
            pText.setTypeface(useUpperMetric ? metric.upperTypeface : metric.lowerTypeface);
            pText.setTextSize(useUpperMetric ? metric.upperTextSize : metric.lowerTextSize);
            pText.setFakeBoldText(metric.fakeBold);
            float baseOff = useUpperMetric ? metric.upperBaselineOffset : metric.lowerBaselineOffset;
            c.drawText(display, keyFace.centerX(), keyFace.centerY() + baseOff, pText);
            if (metric.fakeBold) pText.setFakeBoldText(false);
        } else {
            float baseSize = (display.length() > 2) ? 12.0f : (key.special ? 17f : 19.5f);
            float effScale = (display.length() > 2) ? Math.min(1.12f, fontScale) : fontScale;
            pText.setColor(txtColor);
            pText.setTypeface(key.special ? uiTypeface : faceFor(display, keyTypeface));
            float sz = baseSize * dp * effScale;
            pText.setTextSize(sz);
            pText.setFakeBoldText(!key.special && heavyKeyGlyphs);
            float maxW = Math.max(1f, keyFace.width() - 6f * dp);
            float measured = pText.measureText(display);
            if (measured > maxW) pText.setTextSize(sz * maxW / measured);
            drawCenteredText(c, display, keyFace, pText);
            pText.setFakeBoldText(false);
        }

        // Top-right corner alternate symbol hint
        if (showAltHints && key.altText != null && !key.altText.isEmpty()
                && keyFace.width() > 22f * dp && keyFace.height() > 30f * dp) {
            int baseHint = isPressed ? theme.accentSecondary : theme.hintText;
            pHint.setColor(needContrastGuard
                    ? RedlineTheme.ensureContrast(baseHint, contrastBg, 3.5)
                    : baseHint);
            pHint.setTextSize(metric != null ? metric.altTextSize : (key.altText.length() > 2 ? 7.8f * dp : 9.5f * dp));
            c.drawText(key.altText,
                    keyFace.right - 4f * dp,
                    keyFace.top + 10.5f * dp,
                    pHint);
        }

        if (hasSpringTransform) {
            c.restore();
        }
    }

    private void setCutCorners(RectF rect, float radius) {
        // Only the right-hand corners are cut, like the OWL command panels.
        float cut = Math.min(radius, Math.min(rect.width(), rect.height()) / 4f);
        keyOutline.rewind();
        keyOutline.moveTo(rect.left, rect.top);
        keyOutline.lineTo(rect.right - cut, rect.top);
        keyOutline.lineTo(rect.right, rect.top + cut);
        keyOutline.lineTo(rect.right, rect.bottom - cut);
        keyOutline.lineTo(rect.right - cut, rect.bottom);
        keyOutline.lineTo(rect.left, rect.bottom);
        keyOutline.close();
    }

    private void drawKeyDischarge(Canvas c, RectF face, boolean pressed, float afterglow,
                                  boolean alternate) {
        if (face.width() < 12f * dp || face.height() < 10f * dp) return;
        float strength = pressed ? 1f : afterglow * neonFactor;
        int color = alternate ? theme.accentSecondary : theme.accentPrimary;
        pFill.setColor(RedlineTheme.withAlpha(color, Math.round(strength * 235)));
        float x = face.left + 3f * dp;
        float y = face.bottom - 4f * dp;
        float length = Math.min(face.width() - 7f * dp, (5f + 10f * (1f - afterglow)) * dp);
        c.drawRect(x, y, x + length, y + 2f * dp, pFill);
        if (!pressed && x + length + 4f * dp < face.right) {
            c.drawRect(x + length + 2f * dp, y - dp, x + length + 4f * dp, y + dp, pFill);
        }
    }

    /**
     * Pure GPU-native multi-pass neon outline (no slow software BlurMaskFilter).
     */
    private void drawNeonOutline(Canvas c, RectF rect, float radius, int color, float strength) {
        float s = strength * neonFactor;
        if (s <= 0.02f) return;

        // Outer soft halo
        tmpRect.set(rect.left - 1.5f * dp, rect.top - 1.5f * dp, rect.right + 1.5f * dp, rect.bottom + 1.5f * dp);
        pNeon.setColor(RedlineTheme.withAlpha(color, Math.round(52 * s)));
        pNeon.setStrokeWidth(4.5f * dp);
        c.drawRoundRect(tmpRect, radius + 1.5f * dp, radius + 1.5f * dp, pNeon);

        // Inner bright rim
        pNeon.setColor(RedlineTheme.withAlpha(color, Math.round(135 * s)));
        pNeon.setStrokeWidth(2.1f * dp);
        c.drawRoundRect(rect, radius, radius, pNeon);
    }

    /** GPU-native multi-pass neon outline matching cut-corner polygons. */
    private void drawNeonPathOutline(Canvas c, Path path, int color, float strength) {
        float s = strength * neonFactor;
        if (s <= 0.02f) return;
        pNeon.setColor(RedlineTheme.withAlpha(color, Math.round(52 * s)));
        pNeon.setStrokeWidth(5.0f * dp);
        c.drawPath(path, pNeon);
        pNeon.setColor(RedlineTheme.withAlpha(color, Math.round(135 * s)));
        pNeon.setStrokeWidth(2.1f * dp);
        c.drawPath(path, pNeon);
    }

    /**
     * Time-aged Velocity-Tapered Plasma Swipe Ribbon (zero allocation, swipePath.rewind()).
     * Returns true if aging tail segments still require a subsequent 120Hz frame.
     */
    private boolean drawNeonSwipeTrail(Canvas c, float fade, long now) {
        if (swipeCount < 2 || fade <= 0.01f) return false;

        // Find first sample still within the 220ms plasma tail lifetime (keep >=2 pts while gliding)
        int start = 0;
        if (swipeGlideActive) {
            while (start < swipeCount - 2 && (now - swipeT[start]) > SWIPE_TAIL_LIFE_MS) {
                start++;
            }
        } else {
            long ageCutoff = SWIPE_TAIL_LIFE_MS + SWIPE_FADE_MS;
            while (start < swipeCount - 2 && (now - swipeT[start]) > ageCutoff) {
                start++;
            }
        }

        int liveSegs = swipeCount - 1 - start;
        if (liveSegs <= 0) return false;

        float nf = Math.max(0.35f, neonFactor) * fade;

        // Post-lift fadeout fast path: build spline ONCE via swipePath.rewind() and reuse across all fadeout frames
        if (!swipeGlideActive) {
            if (swipePathDirty) {
                swipePath.rewind();
                swipePath.moveTo(swipeX[start], swipeY[start]);
                for (int i = start + 1; i < swipeCount - 1; i++) {
                    float midX = (swipeX[i] + swipeX[i + 1]) * 0.5f;
                    float midY = (swipeY[i] + swipeY[i + 1]) * 0.5f;
                    swipePath.quadTo(swipeX[i], swipeY[i], midX, midY);
                }
                swipePath.lineTo(swipeX[swipeCount - 1], swipeY[swipeCount - 1]);
                swipePathDirty = false;
            }
            float wFade = 0.45f + 0.55f * fade;
            pTrail.setColor(RedlineTheme.withAlpha(theme.accentPrimary, Math.round(70 * nf)));
            pTrail.setStrokeWidth(Math.max(1.5f * dp, 14f * dp * wFade));
            c.drawPath(swipePath, pTrail);

            pTrail.setColor(RedlineTheme.withAlpha(theme.accentPrimary, Math.round(210 * fade)));
            pTrail.setStrokeWidth(Math.max(1.0f * dp, 6.0f * dp * wFade));
            c.drawPath(swipePath, pTrail);

            pTrail.setColor(RedlineTheme.withAlpha(theme.neonCore, Math.round(240 * fade)));
            pTrail.setStrokeWidth(Math.max(0.7f * dp, 2.3f * dp * wFade));
            c.drawPath(swipePath, pTrail);
            return false;
        }

        int buckets = Math.min(SWIPE_TAPER_BUCKETS, liveSegs);
        float segsPerBucket = liveSegs / (float) buckets;

        // Reuse swipePath via rewind() across tapered buckets (tail -> head)
        for (int b = 0; b < buckets; b++) {
            int i0 = start + (int) (b * segsPerBucket);
            int i1 = (b == buckets - 1) ? (swipeCount - 1) : (start + (int) ((b + 1) * segsPerBucket));
            if (i1 <= i0) continue;

            // Compute midpoint age & local velocity for width/alpha modulation
            int midIdx = (i0 + i1) >>> 1;
            float ageMs = Math.max(0f, now - swipeT[midIdx]);
            float ageLife = Math.max(0.08f, Math.min(1f, 1f - ageMs / (float) SWIPE_TAIL_LIFE_MS));
            float posFrac = (b + 0.5f) / buckets;
            float taper = (0.18f + 0.82f * posFrac) * ageLife;

            float dx = swipeX[i1] - swipeX[i0];
            float dy = swipeY[i1] - swipeY[i0];
            float dtMs = Math.max(1f, swipeT[i1] - swipeT[i0]);
            float vel = (float) Math.sqrt(dx * dx + dy * dy) / dtMs; // px/ms
            float velBoost = 0.82f + 0.45f * Math.min(1f, vel / (1.8f * dp));

            swipePath.rewind();
            if (i0 > start) {
                float prevMidX = (swipeX[i0 - 1] + swipeX[i0]) * 0.5f;
                float prevMidY = (swipeY[i0 - 1] + swipeY[i0]) * 0.5f;
                swipePath.moveTo(prevMidX, prevMidY);
            } else {
                swipePath.moveTo(swipeX[i0], swipeY[i0]);
            }
            for (int k = i0; k < i1; k++) {
                float mx = (swipeX[k] + swipeX[k + 1]) * 0.5f;
                float my = (swipeY[k] + swipeY[k + 1]) * 0.5f;
                swipePath.quadTo(swipeX[k], swipeY[k], mx, my);
            }
            if (i1 == swipeCount - 1) {
                swipePath.lineTo(swipeX[i1], swipeY[i1]);
            }

            float wScale = taper * velBoost;
            // Pass 1: outer plasma aura
            pTrail.setColor(RedlineTheme.withAlpha(theme.accentPrimary, Math.round(72 * nf * taper)));
            pTrail.setStrokeWidth(Math.max(1.5f * dp, 14.5f * dp * wScale));
            c.drawPath(swipePath, pTrail);

            // Pass 2: vibrant mid neon beam
            pTrail.setColor(RedlineTheme.withAlpha(theme.accentPrimary, Math.round(215 * fade * taper)));
            pTrail.setStrokeWidth(Math.max(1.0f * dp, 6.2f * dp * wScale));
            c.drawPath(swipePath, pTrail);

            // Pass 3: white-hot laser core
            pTrail.setColor(RedlineTheme.withAlpha(theme.neonCore, Math.round(242 * fade * taper)));
            pTrail.setStrokeWidth(Math.max(0.7f * dp, 2.4f * dp * wScale));
            c.drawPath(swipePath, pTrail);
        }
        swipePathDirty = true;

        // Live velocity-reactive fingertip spark core
        float tx = swipeX[swipeCount - 1];
        float ty = swipeY[swipeCount - 1];
        float headPulse = 1f + 0.14f * (float) Math.sin(now * 0.024);
        pFill.setColor(RedlineTheme.withAlpha(theme.accentSecondary, Math.round(155 * nf)));
        c.drawCircle(tx, ty, 8.8f * dp * headPulse, pFill);
        pFill.setColor(theme.neonCore);
        c.drawCircle(tx, ty, 3.6f * dp, pFill);
        // Keep ticking at 120Hz while tail segments are still aging out behind a paused finger
        return (start < swipeCount - 2) || (now - swipeT[swipeCount - 1] < SWIPE_TAIL_LIFE_MS);
    }

    /** Spring-eased floating key preview with safe top-row clamp (never collides with toolbar). */
    private boolean drawKeyPreview(Canvas c, KeySpec key, long now) {
        boolean animOn = animatorsEnabled();
        float prog = animOn ? Math.max(0f, Math.min(1f, (now - pressedKeyDownMs) / 75f)) : 1f;
        float inv = 1f - prog;
        float ease = 1f - inv * inv * inv;
        float scale = 0.86f + 0.14f * ease;
        float lift = (1f - ease) * 5f * dp;

        boolean effectiveShift = (keyDownShifted || shiftState != SHIFT_OFF || chordShiftPointerId != -1);
        String text = (swipeUpTriggered && key.altText != null)
                ? key.altText
                : (key.isLetter() && effectiveShift ? key.upperLabel : key.label);
        float pw = Math.max(key.drawRect.width() * 1.25f, 44f * dp);
        if (text.length() > 2) {
            pw = Math.max(pw, 58f * dp);
        }
        // Enochian / R'lyehian glyphs: show the letter's name under it (Font Chamber style)
        String letterName = (!swipeUpTriggered && !text.isEmpty())
                ? KeyboardLayouts.scriptLetterName(text.codePointAt(0)) : null;
        if (letterName != null) pw = Math.max(pw, 64f * dp);
        float ph = (letterName != null ? 62f : 52f) * dp;
        float cx = key.drawRect.centerX();
        float minL = toolbarRect.left + 4f * dp;
        float maxL = Math.max(minL, toolbarRect.right - pw - 4f * dp);
        float left = Math.max(minL, Math.min(maxL, cx - pw / 2f));

        // Safe top-row clamp: never overlap toolbarRect
        float safeTop = toolbarRect.bottom + 2f * dp;
        float bottom = key.drawRect.top - 4f * dp;
        float top = bottom - ph;
        boolean clampedTop = false;
        if (top < safeTop) {
            clampedTop = true;
            top = safeTop;
            ph = Math.min(44f * dp, Math.max(30f * dp, key.drawRect.height()));
        }

        previewRect.set(left, top + lift, left + pw, top + ph + lift);
        float rad = (keyRadiusDp + 2) * dp;
        int rim = swipeUpTriggered ? theme.accentSecondary : theme.accentPrimary;

        c.save();
        if (prog < 1f) {
            c.scale(scale, scale, previewRect.centerX(), previewRect.bottom);
        }

        // Subtle keycap stem when floating above the key
        if (!clampedTop && key.drawRect.top > previewRect.bottom - 1f) {
            float stemHalfW = Math.min(key.drawRect.width() * 0.28f, pw * 0.28f);
            pFill.setColor(RedlineTheme.withAlpha(theme.popupBg, 235));
            c.drawRect(cx - stemHalfW, previewRect.bottom - 2f * dp, cx + stemHalfW, key.drawRect.top + 1f * dp, pFill);
        }

        drawNeonOutline(c, previewRect, rad, rim, 1.0f);
        pFill.setColor(theme.popupBg);
        c.drawRoundRect(previewRect, rad, rad, pFill);
        pStroke.setColor(rim);
        pStroke.setStrokeWidth(1.8f * dp);
        c.drawRoundRect(previewRect, rad, rad, pStroke);

        pText.setColor(swipeUpTriggered ? theme.accentSecondary : theme.primaryText);
        float baseSz = (text.length() > 2 ? 15f : 26f) * dp * Math.min(1.15f, fontScale);
        pText.setTextSize(baseSz);
        pText.setTypeface(faceFor(text, keyTypeface));
        c.save();
        c.clipRect(previewRect.left + 3f * dp, previewRect.top, previewRect.right - 3f * dp, previewRect.bottom);
        if (letterName != null) {
            float fullBottom = previewRect.bottom;
            float nameH = Math.min(16f * dp, previewRect.height() * 0.32f);
            previewRect.bottom = fullBottom - nameH;
            drawFittedLabel(c, text, previewRect, pText);
            previewRect.bottom = fullBottom;
            Paint.Align prevAlign = pSmall.getTextAlign();
            Typeface prevFace = pSmall.getTypeface();
            pSmall.setColor(theme.accentPrimary);
            pSmall.setTypeface(keyTypeface);
            pSmall.setTextAlign(Paint.Align.CENTER);
            pSmall.setTextSize(Math.min(10f * dp, nameH * 0.8f));
            c.drawText(letterName, previewRect.centerX(), fullBottom - nameH * 0.3f, pSmall);
            pSmall.setTextAlign(prevAlign);
            pSmall.setTypeface(prevFace);
        } else {
            drawFittedLabel(c, text, previewRect, pText);
        }
        c.restore();
        c.restore();

        return animOn && prog < 1f;
    }

    private void computePopupStripRect(KeySpec key) {
        if (key == null || key.popups == null || key.popups.length == 0) {
            cachedPopupCount = 0;
            return;
        }
        float leftBound = (toolbarRect.width() > 0f ? toolbarRect.left : 0f) + 6f * dp;
        float rightBound = (toolbarRect.width() > 0f ? toolbarRect.right : getWidth()) - 6f * dp;
        float maxW = Math.max(40f * dp, rightBound - leftBound);

        float cellW = 38f * dp;
        float stripW = Math.min(maxW, key.popups.length * cellW + 8f * dp);
        float stripH = 46f * dp;

        float left = key.drawRect.centerX() - stripW / 2f;
        left = Math.max(leftBound, Math.min(rightBound - stripW, left));
        float bottom = key.drawRect.top - 6f * dp;
        float top = Math.max(toolbarRect.bottom + 2f * dp, bottom - stripH);
        popupStripRect.set(left, top, left + stripW, top + stripH);

        // Pre-format popup labels once (eliminates per-frame toUpperCase allocations in drawPopupStrip)
        int n = key.popups.length;
        if (cachedPopupLabels.length < n) {
            cachedPopupLabels = new String[n];
        }
        boolean effectiveShift = (keyDownShifted || shiftState != SHIFT_OFF || chordShiftPointerId != -1);
        for (int i = 0; i < n; i++) {
            cachedPopupLabels[i] = formatPopupItem(key.popups[i], effectiveShift);
        }
        cachedPopupCount = n;
    }

    private void drawPopupStrip(Canvas c, KeySpec key) {
        String[] pop = key.popups;
        if (pop == null || pop.length == 0) return;
        if (popupStripRect.isEmpty() || cachedPopupCount != pop.length) {
            computePopupStripRect(key);
        }

        float cellW = (popupStripRect.width() - 8f * dp) / pop.length;
        float rad = 8f * dp;

        drawNeonOutline(c, popupStripRect, rad, theme.accentPrimary, 0.9f);
        pFill.setColor(theme.popupBg);
        c.drawRoundRect(popupStripRect, rad, rad, pFill);
        pStroke.setColor(theme.accentPrimary);
        pStroke.setStrokeWidth(1.6f * dp);
        c.drawRoundRect(popupStripRect, rad, rad, pStroke);

        int popupSelTextColor = RedlineTheme.ensureContrast(theme.actionKeyText, theme.accentPrimary, 4.5);
        for (int i = 0; i < cachedPopupCount; i++) {
            float cl = popupStripRect.left + 4f * dp + i * cellW;
            popupCellRect.set(cl + 1f * dp, popupStripRect.top + 4f * dp,
                    cl + cellW - 1f * dp, popupStripRect.bottom - 4f * dp);
            boolean sel = (i == popupSelectedIndex);
            if (sel) {
                pFill.setColor(theme.accentPrimary);
                c.drawRoundRect(popupCellRect, 5f * dp, 5f * dp, pFill);
            }
            String itemText = cachedPopupLabels[i];
            pText.setColor(sel ? popupSelTextColor : theme.primaryText);
            pText.setTextSize(itemText.length() > 2 ? 12f * dp : 18f * dp);
            pText.setTypeface(faceFor(itemText, keyTypeface));
            c.save();
            c.clipRect(popupCellRect.left + 1f * dp, popupCellRect.top, popupCellRect.right - 1f * dp, popupCellRect.bottom);
            drawFittedLabel(c, itemText, popupCellRect, pText);
            c.restore();
        }
    }

    private static String formatPopupItem(String raw, boolean shifted) {
        if (!shifted || raw == null || raw.length() != 1) return raw;
        char ch = raw.charAt(0);
        if (Character.isLetter(ch) && ch != 'ß') {
            return raw.toUpperCase(Locale.ROOT);
        }
        return raw;
    }

    private final RedlineArcadeGame.Host arcadeHost = new RedlineArcadeGame.Host() {
        @Override
        public void onArcadeExit() {
            panelMode = PanelMode.NONE;
            layoutToolbar(getWidth());
            markDeckDirty();
            invalidate();
        }
        @Override
        public void onArcadeHaptic(boolean light) {
            if (listener != null) listener.onHaptic(light);
        }
        @Override
        public RedlineSoundEngine getSoundEngine() {
            return soundEngine;
        }
    };

    private void drawUltronMenu(Canvas c) {
        pFill.setColor(theme.deckBg);
        c.drawRect(keyAreaRect, pFill);

        if (ultronTabRects[0].isEmpty()) return;

        for (int i = 0; i < 3; i++) {
            boolean active = (i == ultronMenuTab);
            setCutCorners(ultronTabRects[i], 4f * dp);
            int tabBg = active ? theme.keyPressedBg : theme.keyBg;
            pFill.setColor(tabBg);
            c.drawPath(keyOutline, pFill);
            pStroke.setColor(active ? theme.accentPrimary : theme.keyBorder);
            pStroke.setStrokeWidth((active ? 1.5f : 0.9f) * dp);
            c.drawPath(keyOutline, pStroke);

            pText.setTextAlign(Paint.Align.CENTER);
            pText.setTypeface(Typeface.MONOSPACE);
            pText.setColor(RedlineTheme.ensureContrast(active ? theme.accentPrimary : theme.primaryText, tabBg, 4.5));
            pText.setTextSize(10.5f * dp);
            drawFittedLabel(c, ULTRON_TAB_LABELS[i], ultronTabRects[i], pText);
        }

        if (ultronMenuTab == 0) {
            drawUltronCard(c, ultronMenuRects[0], "FIREWALL",
                    "Launch pixel shooter", theme.accentPrimary, true);
            drawUltronCard(c, ultronMenuRects[4], "STARFRONT VANGUARD",
                    "Launch side-scroller", theme.accentSecondary, true);
            drawUltronCard(c, ultronMenuRects[1],
                    ultronHyperMode ? "HYPER MODE" : "STANDARD MODE",
                    "Tap to switch", theme.accentSecondary, false);
            drawUltronCard(c, ultronMenuRects[2], "INCOGNITO",
                    incognito ? "On" : "Off", incognito ? theme.accentSecondary : theme.primaryText, false);
            drawUltronCard(c, ultronMenuRects[3], "BACK TO KEYS",
                    "", theme.primaryText, false);
        } else if (ultronMenuTab == 1) {
            for (int i = 0; i < 6; i++) {
                String sub = (i == 4 && devBarVisible) ? ULTRON_DEV_ON_SUB : ULTRON_TOOL_SUBS[i];
                drawUltronCard(c, ultronMenuRects[i], ULTRON_TOOL_TITLES[i], sub, ULTRON_TOOL_ACCENTS[i], false);
            }
        } else {
            String sndLabel = (soundEngine != null) ? soundEngine.getProfileLabel() : "SITH";
            if (!sndLabel.equals(cachedSoundProfileLabel)) {
                cachedSoundProfileLabel = sndLabel;
                cachedSoundCardTitle = "🔊 SOUND: " + sndLabel;
            }
            drawUltronCard(c, ultronMenuRects[0], cachedSoundCardTitle, ULTRON_FX_SUBS[0], ULTRON_FX_ACCENTS[0], false);
            drawUltronCard(c, ultronMenuRects[1], swipeTypingEnabled ? ULTRON_SWIPE_ON : ULTRON_SWIPE_OFF,
                    ULTRON_FX_SUBS[1], ULTRON_FX_ACCENTS[1], false);
            drawUltronCard(c, ultronMenuRects[2], ULTRON_HAPTICS_TITLE, ULTRON_FX_SUBS[2], ULTRON_FX_ACCENTS[2], false);
            drawUltronCard(c, ultronMenuRects[3], ULTRON_BACK_TITLE, ULTRON_FX_SUBS[3], ULTRON_FX_ACCENTS[3], false);
        }
    }

    private void drawUltronCard(Canvas c, RectF rect, String title, String sub, int rawAccent, boolean hero) {
        if (rect.isEmpty()) return;
        int cardBg = hero ? theme.keyPressedBg : theme.keyBg;
        int accent = RedlineTheme.ensureContrast(rawAccent, cardBg, 4.5);

        setCutCorners(rect, (hero ? 9f : 5f) * dp);
        pFill.setColor(cardBg);
        c.drawPath(keyOutline, pFill);
        pStroke.setColor(hero ? accent : theme.keyBorder);
        pStroke.setStrokeWidth((hero ? 1.6f : 1.0f) * dp);
        c.drawPath(keyOutline, pStroke);

        pText.setTextAlign(Paint.Align.CENTER);
        pText.setTypeface(Typeface.MONOSPACE);
        pText.setColor(accent);
        pText.setTextSize(Math.min((hero ? 20f : 11.5f) * dp, rect.height() * 0.55f));
        boolean showSub = !sub.isEmpty() && rect.height() >= 28f * dp;
        tmpRect.set(rect);
        tmpRect.inset(6f * dp, 0f);
        if (showSub) tmpRect.bottom = rect.centerY() + 3f * dp;
        drawFittedLabel(c, title, tmpRect, pText);

        if (showSub) {
            tmpRect.top = rect.centerY() + dp;
            tmpRect.bottom = rect.bottom;
            pSmall.setTextAlign(Paint.Align.CENTER);
            pSmall.setColor(RedlineTheme.ensureContrast(theme.primaryText, cardBg, 4.5));
            pSmall.setTextSize((hero ? 11f : 9.5f) * dp);
            drawFittedLabel(c, sub, tmpRect, pSmall);
        }
    }

    private void handleUltronMenuTouch(float x, float y) {
        for (int i = 0; i < ultronTabRects.length; i++) {
            if (!ultronTabRects[i].isEmpty() && ultronTabRects[i].contains(x, y)) {
                ultronMenuTab = i;
                layoutUltronMenu();
                if (listener != null) listener.onHaptic(true);
                if (soundEngine != null) soundEngine.playKey(KeySpec.CODE_SHIFT);
                invalidate();
                return;
            }
        }

        for (int i = 0; i < ultronMenuRects.length; i++) {
            if (!ultronMenuRects[i].isEmpty() && ultronMenuRects[i].contains(x, y)) {
                if (ultronMenuTab == 0) {
                    if (listener != null) listener.onHaptic(true);
                    switch (i) {
                        case 0:
                            if (sideScrollerGame != null) sideScrollerGame.suspend();
                            panelMode = PanelMode.ARCADE;
                            ensureArcadeGame().start(keyAreaRect.left, keyAreaRect.top,
                                    keyAreaRect.right, keyAreaRect.bottom, ultronHyperMode);
                            if (soundEngine != null) soundEngine.playPowerup();
                            layoutToolbar(getWidth());
                            markDeckDirty();
                            invalidate();
                            return;
                        case 1: // Toggle Hyper mode
                            ultronHyperMode = !ultronHyperMode;
                            if (soundEngine != null) soundEngine.playKey(KeySpec.CODE_ENTER);
                            invalidate();
                            return;
                        case 2: { // Toggle Incognito Shield (syncs prefs + live UI state cleanly)
                            boolean nextIncog = prefsRef != null ? !prefsRef.isIncognitoAlways() : !incognito;
                            if (prefsRef != null) {
                                prefsRef.setIncognitoAlways(nextIncog);
                            }
                            this.incognito = nextIncog;
                            if (soundEngine != null) soundEngine.playKey(KeySpec.CODE_ENTER);
                            layoutToolbar(getWidth());
                            markDeckDirty();
                            invalidate();
                            return;
                        }
                        case 4: // STARFRONT VANGUARD side-scroller
                            if (arcadeGame != null) arcadeGame.suspend();
                            panelMode = PanelMode.ARCADE2;
                            ensureSideScrollerGame().start(keyAreaRect.left, keyAreaRect.top,
                                    keyAreaRect.right, keyAreaRect.bottom);
                            if (soundEngine != null) soundEngine.playPowerup();
                            layoutToolbar(getWidth());
                            markDeckDirty();
                            invalidate();
                            return;
                        case 3: // Back to Keys
                        default:
                            panelMode = PanelMode.NONE;
                            layoutToolbar(getWidth());
                            markDeckDirty();
                            invalidate();
                            return;
                    }
                } else if (ultronMenuTab == 1) {
                    if (listener != null) listener.onHaptic(true);
                    switch (i) {
                        case 0: // Generate 16-char password
                            if (listener != null) listener.onCommitText(RedlineSecretTools.generatePassword(16));
                            if (soundEngine != null) soundEngine.playKey(KeySpec.CODE_ENTER);
                            return;
                        case 1: // Insert timestamp
                            if (listener != null) listener.onCommitText(RedlineSecretTools.timestamp());
                            if (soundEngine != null) soundEngine.playKey(KeySpec.CODE_ENTER);
                            return;
                        case 2: // Insert 12-byte hex token
                            if (listener != null) listener.onCommitText(RedlineSecretTools.hexToken(12));
                            if (soundEngine != null) soundEngine.playKey(KeySpec.CODE_ENTER);
                            return;
                        case 3: // Clear recent clips
                            if (listener != null) listener.onClearRecentClips();
                            if (soundEngine != null) soundEngine.playKey(KeySpec.CODE_DELETE);
                            return;
                        case 4: // Toggle Terminal Deck
                            devBarVisible = !devBarVisible;
                            panelMode = PanelMode.NONE;
                            layoutToolbar(getWidth());
                            markDeckDirty();
                            invalidate();
                            return;
                        case 5: // Back to Keys
                        default:
                            panelMode = PanelMode.NONE;
                            layoutToolbar(getWidth());
                            markDeckDirty();
                            invalidate();
                            return;
                    }
                } else {
                    switch (i) {
                        case 0: // Cycle Sound Profile
                            if (listener != null) listener.onHaptic(true);
                            if (soundEngine != null) {
                                int next = soundEngine.cycleProfile();
                                if (prefsRef != null) prefsRef.setSoundProfile(next);
                                cachedSoundProfileLabel = null;
                                soundEngine.playKey(KeySpec.CODE_ENTER);
                            }
                            invalidate();
                            return;
                        case 1: // Toggle Swipe Typing
                            if (listener != null) listener.onHaptic(true);
                            swipeTypingEnabled = !swipeTypingEnabled;
                            if (prefsRef != null) {
                                prefsRef.setBoolean(RedlinePrefs.KEY_SWIPE_TYPING, swipeTypingEnabled);
                            }
                            if (soundEngine != null) soundEngine.playKey(KeySpec.CODE_ENTER);
                            invalidate();
                            return;
                        case 2: // Strong Haptic Test
                            if (listener != null) listener.onHaptic(false);
                            if (soundEngine != null) soundEngine.playPowerup();
                            return;
                        case 3: // Back to Keys
                        default:
                            if (listener != null) listener.onHaptic(true);
                            panelMode = PanelMode.NONE;
                            layoutToolbar(getWidth());
                            markDeckDirty();
                            invalidate();
                            return;
                    }
                }
            }
        }
    }

    /** Draws inline panel with inertial OverScroller fling, edge overscroll glow, and slim neon scrollbar. */
    private boolean drawPanel(Canvas c, float dt) {
        boolean panelNeedsFrame = false;
        if (panelScroller.computeScrollOffset()) {
            int currY = panelScroller.getCurrY();
            if (currY < 0) {
                panelScrollY = 0f;
                panelOverscrollY = Math.max(-18f * dp, currY);
            } else if (currY > panelMaxScrollY) {
                panelScrollY = panelMaxScrollY;
                panelOverscrollY = Math.min(18f * dp, currY - panelMaxScrollY);
            } else {
                panelScrollY = currY;
                panelOverscrollY = 0f;
            }
            panelNeedsFrame = true;
        } else if (!panelDragging && Math.abs(panelOverscrollY) > 0.3f) {
            panelOverscrollY *= (float) Math.exp(-18f * dt);
            if (Math.abs(panelOverscrollY) <= 0.3f) {
                panelOverscrollY = 0f;
            } else {
                panelNeedsFrame = true;
            }
        }

        pFill.setColor(theme.toolbarBg);
        c.drawRect(panelHeaderRect, pFill);

        float r = 5f * dp;
        if (panelTabCount > 0) {
            pSmall.setTypeface(Typeface.SANS_SERIF);
            for (int i = 0; i < panelTabCount; i++) {
                ToolbarBtn tab = panelTabs.get(i);
                pFill.setColor(tab.active ? theme.keyPressedBg : theme.chipBg);
                c.drawRoundRect(tab.rect, r, r, pFill);
                if (tab.active && neonFactor > 0.1f) {
                    drawNeonOutline(c, tab.rect, r, theme.accentPrimary, 0.75f);
                }
                pStroke.setColor(tab.active ? theme.accentPrimary : theme.keyBorder);
                pStroke.setStrokeWidth(tab.active ? 1.3f * dp : 1f * dp);
                c.drawRoundRect(tab.rect, r, r, pStroke);

                pSmall.setColor(tab.active ? theme.accentPrimary : theme.hintText);
                pSmall.setTextSize(tab.fittedTextSize);
                c.drawText(tab.label, tab.rect.centerX(), tab.rect.centerY() + tab.baselineOffset, pSmall);
            }
            pSmall.setTypeface(uiTypeface);
        } else {
            String title = panelMode == PanelMode.TOOLS ? "TOOLS"
                    : panelMode == PanelMode.CLIPBOARD ? "CLIPBOARD // HOLD TO PIN ★"
                    : "SNIPPETS // QUICK MACROS";
            float titleClipR = (panelMode == PanelMode.CLIPBOARD ? panelClearBtn.left : panelCloseBtn.left) - 6f * dp;

            pSmall.setColor(theme.accentPrimary);
            pSmall.setTextAlign(Paint.Align.LEFT);
            pSmall.setTextSize(11f * dp);
            c.save();
            c.clipRect(panelHeaderRect.left + 8f * dp, panelHeaderRect.top,
                    Math.max(panelHeaderRect.left + 20f * dp, titleClipR), panelHeaderRect.bottom);
            c.drawText(title, panelHeaderRect.left + 10f * dp,
                    panelHeaderRect.centerY() - (pSmall.descent() + pSmall.ascent()) * 0.5f, pSmall);
            c.restore();
            pSmall.setTextAlign(Paint.Align.CENTER);
        }

        if (panelMode == PanelMode.CLIPBOARD) {
            pFill.setColor(theme.specialKeyBg);
            c.drawRoundRect(panelClearBtn, r, r, pFill);
            pStroke.setColor(theme.keyBorder);
            pStroke.setStrokeWidth(1f * dp);
            c.drawRoundRect(panelClearBtn, r, r, pStroke);
            pSmall.setColor(theme.hintText);
            pSmall.setTextSize(10.5f * dp);
            drawCenteredText(c, "CLEAR", panelClearBtn, pSmall);
        }

        pFill.setColor(theme.actionKeyBg);
        c.drawRoundRect(panelCloseBtn, r, r, pFill);
        pSmall.setColor(theme.actionKeyText);
        pSmall.setTextSize(10.5f * dp);
        drawCenteredText(c, "KEYS", panelCloseBtn, pSmall);

        c.save();
        c.clipRect(keyAreaRect.left, panelHeaderRect.bottom, keyAreaRect.right, keyAreaRect.bottom);
        c.translate(0, -panelScrollY - panelOverscrollY * 0.25f);

        if (panelItems.isEmpty()) {
            pText.setColor(theme.hintText);
            pText.setTextSize(13f * dp);
            pText.setTypeface(keyTypeface);
            String emptyMsg = (panelMode == PanelMode.SNIPPETS)
                    ? "No snippets yet — add quick macros in Settings."
                    : "No items yet — copy any text to see it here.";
            tmpRect.set(keyAreaRect.left + 12f * dp, panelHeaderRect.bottom + 24f * dp,
                    keyAreaRect.right - 12f * dp, panelHeaderRect.bottom + 76f * dp);
            drawFittedLabel(c, emptyMsg, tmpRect, pText);
        } else {
            float visTop = panelHeaderRect.bottom + panelScrollY - 12f * dp;
            float visBot = keyAreaRect.bottom + panelScrollY + 12f * dp;
            for (int i = 0; i < panelItems.size(); i++) {
                PanelItem item = panelItems.get(i);
                if (item.drawRect.bottom < visTop || item.drawRect.top > visBot) continue;

                boolean pressed = (item == panelPressedItem);
                pFill.setColor(pressed ? theme.keyPressedBg : theme.keyBg);
                c.drawRoundRect(item.drawRect, r, r, pFill);
                pStroke.setColor(pressed ? theme.accentPrimary : (item.pinned ? theme.accentSecondary : theme.keyBorder));
                pStroke.setStrokeWidth(1f * dp);
                c.drawRoundRect(item.drawRect, r, r, pStroke);

                pText.setTypeface(item.typeface);
                pText.setTextSize(item.fittedTextSize);
                if (panelMode == PanelMode.CLIPBOARD) {
                    pText.setTextAlign(Paint.Align.LEFT);
                    pText.setColor(item.pinned ? theme.accentSecondary : theme.primaryText);
                    c.save();
                    c.clipRect(item.drawRect.left + 8f * dp, item.drawRect.top,
                            item.drawRect.right - 8f * dp, item.drawRect.bottom);
                    c.drawText(item.label, item.drawRect.left + 10f * dp,
                            item.drawRect.centerY() + item.baselineOffset, pText);
                    c.restore();
                    pText.setTextAlign(Paint.Align.CENTER);
                } else if (panelMode == PanelMode.SNIPPETS) {
                    pText.setColor(theme.primaryText);
                    c.save();
                    c.clipRect(item.drawRect.left + 4f * dp, item.drawRect.top,
                            item.drawRect.right - 4f * dp, item.drawRect.bottom);
                    c.drawText(item.label, item.drawRect.centerX(),
                            item.drawRect.centerY() + item.baselineOffset, pText);
                    c.restore();
                } else {
                    pText.setColor(theme.primaryText);
                    c.drawText(item.label, item.drawRect.centerX(),
                            item.drawRect.centerY() + item.baselineOffset, pText);
                }
            }
        }
        c.restore();

        // Elastic overscroll neon edge glow indicator
        if (Math.abs(panelOverscrollY) > 1f) {
            float alphaFrac = Math.min(1f, Math.abs(panelOverscrollY) / (18f * dp));
            int glowA = Math.round(110 * alphaFrac * Math.max(0.4f, neonFactor));
            pFill.setColor(RedlineTheme.withAlpha(theme.accentPrimary, glowA));
            float barH = 3.5f * dp * alphaFrac;
            if (panelOverscrollY < 0f) {
                c.drawRect(keyAreaRect.left, panelHeaderRect.bottom, keyAreaRect.right, panelHeaderRect.bottom + barH, pFill);
            } else {
                c.drawRect(keyAreaRect.left, keyAreaRect.bottom - barH, keyAreaRect.right, keyAreaRect.bottom, pFill);
            }
        }

        // Slim neon scrollbar thumb
        if (panelMaxScrollY > 1f) {
            float viewportH = Math.max(1f, keyAreaRect.bottom - panelHeaderRect.bottom - 8f * dp);
            float totalH = viewportH + panelMaxScrollY;
            float thumbH = Math.max(24f * dp, viewportH * (viewportH / totalH));
            float scrollFrac = Math.max(0f, Math.min(1f, panelScrollY / panelMaxScrollY));
            float thumbTop = panelHeaderRect.bottom + 4f * dp + scrollFrac * (viewportH - thumbH);
            float thumbW = 2.8f * dp;
            float thumbRight = keyAreaRect.right - 2f * dp;
            float thumbLeft = thumbRight - thumbW;
            int sbAlpha = panelDragging || !panelScroller.isFinished() ? 225 : 135;
            pFill.setColor(RedlineTheme.withAlpha(theme.accentPrimary, sbAlpha));
            c.drawRoundRect(thumbLeft, thumbTop, thumbRight, thumbTop + thumbH, thumbW * 0.5f, thumbW * 0.5f, pFill);
        }

        return panelNeedsFrame;
    }

    private void drawFittedLabel(Canvas c, String label, RectF rect, Paint paint) {
        float size = paint.getTextSize();
        float measured = paint.measureText(label);
        float available = Math.max(1f, rect.width() - 4f * dp);
        if (measured > available) paint.setTextSize(size * available / measured);
        drawCenteredText(c, label, rect, paint);
        paint.setTextSize(size);
    }

    private static void drawCenteredText(Canvas c, String text, RectF r, Paint p) {
        float y = r.centerY() - (p.descent() + p.ascent()) * 0.5f;
        c.drawText(text, r.centerX(), y, p);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        int idx = e.getActionIndex();
        float x = e.getX(idx);
        float y = e.getY(idx);

        // Route touches cleanly when an inline panel is open (zero fall-through to keys underneath!)
        if (panelMode == PanelMode.EDITING) {
            if (action == MotionEvent.ACTION_DOWN && y <= toolbarRect.bottom) {
                handleToolbarTap(x, y);
            }
            return true;
        }
        if (panelMode == PanelMode.ARCADE) {
            if (action == MotionEvent.ACTION_DOWN && y <= toolbarRect.bottom) {
                handleToolbarTap(x, y);
                return true;
            }
            ensureArcadeGame().onTouch(e, arcadeHost);
            postInvalidateOnAnimation();
            return true;
        }
        if (panelMode == PanelMode.ARCADE2) {
            if (action == MotionEvent.ACTION_DOWN && y <= toolbarRect.bottom) {
                handleToolbarTap(x, y);
                return true;
            }
            ensureSideScrollerGame().onTouch(e, arcadeHost);
            postInvalidateOnAnimation();
            return true;
        }
        if (panelMode == PanelMode.ULTRON_MENU) {
            if (action == MotionEvent.ACTION_DOWN) {
                if (y <= toolbarRect.bottom) {
                    handleToolbarTap(x, y);
                } else {
                    handleUltronMenuTouch(x, y);
                }
            }
            return true;
        }
        if (panelMode != PanelMode.NONE) {
            if (panelTouchActive) {
                return handlePanelTouch(e);
            }
            if (action == MotionEvent.ACTION_DOWN) {
                if (y >= keyAreaRect.top) {
                    panelTouchActive = true;
                    return handlePanelTouch(e);
                }
                if (y <= toolbarRect.bottom) {
                    handleToolbarTap(x, y);
                }
                return true;
            }
            return true;
        }

        switch (action) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN: {
                if (action == MotionEvent.ACTION_POINTER_DOWN) {
                    // Never allow a stray second finger to cancel an active glide, trackpad, word-delete, or popup!
                    if (swipeGlideActive || spaceTrackpadActive || deleteSwipeActive || longPressActive) {
                        return true;
                    }

                    // Shift-chord support: holding Shift with thumb 1 while tapping letters with thumb 2
                    if (pressedKey != null && pressedKey.code == KeySpec.CODE_SHIFT && y > toolbarRect.bottom) {
                        KeySpec chordHit = findKeyAt(x, y);
                        if (chordHit != null && chordHit.code != KeySpec.CODE_SHIFT) {
                            chordShiftPointerId = activePointerId;
                            chordShiftUsed = true;
                            markDeckDirty();
                            cancelTimers();
                            if (shiftState == SHIFT_OFF && listener != null) {
                                listener.onShiftToggle();
                            }
                            resetTouchState();
                        }
                    }

                    // Multi-touch fast two-thumb rollover: commit prior key in press order & reset cleanly!
                    if (pressedKey != null) {
                        if (!repeating) {
                            addAfterglow(pressedKey, pressedRow, pressedCol, pressedSpringDisp);
                            commitKey(pressedKey, swipeUpTriggered, keyDownShifted);
                        }
                        cancelTimers();
                        swipeCount = 0;
                        swipeFadeEndMs = 0L;
                        swipePathDirty = true;
                        resetTouchState();
                    }
                } else {
                    // Fresh primary touch: ensure no stale state or ghost swipe trail lingers
                    if (chordShiftPointerId != -1) {
                        chordShiftPointerId = -1;
                        markDeckDirty();
                    }
                    chordShiftUsed = false;
                    swipeFadeEndMs = 0L;
                    swipePathDirty = true;
                }

                if (y <= toolbarRect.bottom) {
                    if (handleToolbarTap(x, y)) {
                        postInvalidateOnAnimation();
                        return true;
                    }
                    // Empty space in non-dev toolbar should not leak down to row 0
                    if (!devBarVisible) {
                        postInvalidateOnAnimation();
                        return true;
                    }
                }

                int hitRow = -1;
                int hitCol = -1;
                KeySpec hit = null;
                if (devBarVisible && y <= toolbarRect.bottom) {
                    for (int i = 0; i < devBarKeys.size(); i++) {
                        KeySpec k = devBarKeys.get(i);
                        if (k.bounds.contains(x, y)) {
                            hit = k;
                            break;
                        }
                    }
                } else if (keyRowCount > 0 && keyRowHeight > 0f && y >= keyAreaRect.top) {
                    int r = (int) ((y - keyAreaRect.top) / keyRowHeight);
                    if (r < 0) r = 0;
                    if (r >= keyRowCount) r = keyRowCount - 1;
                    List<KeySpec> row = rows.get(r);
                    for (int i = 0; i < row.size(); i++) {
                        KeySpec k = row.get(i);
                        if (k.bounds.contains(x, y)) {
                            hit = k;
                            hitRow = r;
                            hitCol = i;
                            break;
                        }
                    }
                }

                if (hit != null) {
                    long now = SystemClock.uptimeMillis();
                    activePointerId = e.getPointerId(idx);
                    pressedKey = hit;
                    pressedRow = hitRow;
                    pressedCol = hitCol;
                    pressedKeyDownMs = now;
                    pressedSpringDisp = 0.25f;
                    // Snapshot shift state at key-down so early Shift-thumb release still commits uppercase
                    keyDownShifted = (shiftState != SHIFT_OFF || chordShiftPointerId != -1);
                    downX = x;
                    downY = y;
                    lastMoveX = x;
                    lastTrackX = x;
                    spaceTrackpadActive = false;
                    deleteSwipeActive = false;
                    swipeUpTriggered = false;
                    longPressActive = false;
                    repeating = false;

                    // Initialize glide stroke buffer if starting on a letter key in ALPHA layer
                    swipeGlideActive = false;
                    swipeCount = 0;
                    swipeFadeEndMs = 0L;
                    swipePathDirty = true;
                    swipeTotalDist = 0f;
                    swipeSecondLetter = null;
                    swipeVisitedThirdLetter = false;
                    if (swipeTypingEnabled && currentLayer == KeyboardLayouts.Layer.ALPHA && hit.isLetter()) {
                        swipeX[0] = x;
                        swipeY[0] = y;
                        swipeT[0] = now;
                        swipeCount = 1;
                        swipeShiftSnapshot = (chordShiftPointerId != -1 && shiftState == SHIFT_OFF)
                                ? SHIFT_ONCE : shiftState;
                    }

                    if (listener != null) listener.onHaptic(true);

                    cancelTimers();
                    long lpDelay;
                    if (hit.code == KeySpec.CODE_SPACE) {
                        lpDelay = 560L; // Prevent accidental IME picker when hesitating before trackpad drag
                    } else if (hit.repeatable) {
                        lpDelay = 340L;
                    } else {
                        lpDelay = 290L;
                    }
                    handler.postDelayed(longPressRunnable, lpDelay);
                    postInvalidateOnAnimation();
                } else {
                    postInvalidateOnAnimation();
                }
                return true;
            }

            case MotionEvent.ACTION_MOVE: {
                int pIdx = e.findPointerIndex(activePointerId);
                if (pIdx < 0 || pressedKey == null) return true;
                float mx = e.getX(pIdx);
                float my = e.getY(pIdx);
                lastMoveX = mx;

                // Sliding long-press popup selection (deadzone prevents right-edge micro-jitter jump)
                if (longPressActive && pressedKey.popups != null && pressedKey.popups.length > 0) {
                    if (!popupSlid && Math.abs(mx - popupAnchorX) > 10f * dp) {
                        popupSlid = true;
                    }
                    if (popupSlid) {
                        float innerL = popupStripRect.left + 4f * dp;
                        float innerW = Math.max(1f, popupStripRect.width() - 8f * dp);
                        float rel = (mx - innerL) / innerW;
                        int newIdx = (int) Math.floor(rel * pressedKey.popups.length);
                        newIdx = Math.max(0, Math.min(pressedKey.popups.length - 1, newIdx));
                        if (newIdx != popupSelectedIndex) {
                            popupSelectedIndex = newIdx;
                            if (listener != null) listener.onHaptic(true);
                            invalidate();
                        }
                    }
                    return true;
                }

                // Spacebar horizontal cursor trackpad
                if (pressedKey.code == KeySpec.CODE_SPACE) {
                    float dxTotal = mx - downX;
                    if (Math.abs(dxTotal) > 10f * dp) {
                        handler.removeCallbacks(longPressRunnable);
                    }
                    if (spaceCursor) {
                        if (!spaceTrackpadActive && Math.abs(dxTotal) > 16f * dp) {
                            spaceTrackpadActive = true;
                            cancelTimers();
                            lastTrackX = mx;
                            if (listener != null) {
                                listener.onCursorMove(dxTotal > 0 ? 1 : -1);
                                listener.onHaptic(true);
                            }
                            invalidate();
                        } else if (spaceTrackpadActive) {
                            float step = 14f * dp;
                            float deltaX = mx - lastTrackX;
                            int moves = 0;
                            while (deltaX >= step && moves < 8) {
                                if (listener != null) {
                                    listener.onCursorMove(1);
                                    listener.onHaptic(true);
                                }
                                lastTrackX += step;
                                deltaX = mx - lastTrackX;
                                moves++;
                            }
                            while (deltaX <= -step && moves < 8) {
                                if (listener != null) {
                                    listener.onCursorMove(-1);
                                    listener.onHaptic(true);
                                }
                                lastTrackX -= step;
                                deltaX = mx - lastTrackX;
                                moves++;
                            }
                        }
                    }
                    return true;
                }

                // Swipe-left on Backspace -> delete whole words
                if (pressedKey.code == KeySpec.CODE_DELETE) {
                    float dxTotal = mx - downX;
                    if (!deleteSwipeActive && dxTotal < -14f * dp) {
                        handler.removeCallbacks(longPressRunnable);
                    }
                    if (!deleteSwipeActive && dxTotal < -24f * dp) {
                        deleteSwipeActive = true;
                        repeating = false;
                        cancelTimers();
                        lastTrackX = mx;
                        if (listener != null) {
                            listener.onDeleteWord();
                            listener.onHaptic(false);
                        }
                        invalidate();
                    } else if (deleteSwipeActive) {
                        float step = 28f * dp;
                        int moves = 0;
                        while (mx - lastTrackX <= -step && moves < 3) {
                            lastTrackX -= step;
                            moves++;
                            if (listener != null) {
                                listener.onDeleteWord();
                                listener.onHaptic(true);
                            }
                        }
                    }
                    return true;
                }

                // Glide / Swipe Typing vs Flick-Up Alt Symbol disambiguation
                if (swipeTypingEnabled && currentLayer == KeyboardLayouts.Layer.ALPHA
                        && pressedKey.isLetter() && swipeCount > 0) {
                    long now = SystemClock.uptimeMillis();
                    long evTime = e.getEventTime();
                    int hist = e.getHistorySize();
                    float minStep = 2.5f * dp;
                    for (int h = 0; h < hist; h++) {
                        long dtHist = Math.max(0L, Math.min(80L, evTime - e.getHistoricalEventTime(h)));
                        appendSwipePoint(e.getHistoricalX(pIdx, h), e.getHistoricalY(pIdx, h), minStep, now - dtHist);
                    }
                    appendSwipePoint(mx, my, minStep, now);

                    if (!swipeGlideActive) {
                        float dxDown = mx - downX;
                        float dy = my - downY;
                        float absDx = Math.abs(dxDown);
                        float netDistSq = dxDown * dxDown + dy * dy;

                        // Cancel long-press as soon as thumb starts moving meaningfully
                        if (swipeTotalDist > 10f * dp) {
                            cancelTimers();
                        }

                        KeySpec under = findKeyAt(mx, my);
                        boolean movedToAnotherLetter = (under != null && under.isLetter() && under != pressedKey);
                        if (movedToAnotherLetter) {
                            if (swipeSecondLetter == null) {
                                swipeSecondLetter = under;
                            } else if (under != swipeSecondLetter) {
                                swipeVisitedThirdLetter = true;
                            }
                        }

                        boolean canFlickUp = swipeUpSym && pressedKey.altText != null && !pressedKey.altText.isEmpty();
                        boolean straightUpBand = canFlickUp
                                && dy < -20f * dp
                                && absDx < approxKeyWidth * 0.36f
                                && Math.abs(dy) > absDx * 2.1f
                                && swipeTotalDist < approxKeyWidth * 1.30f
                                && !swipeVisitedThirdLetter;

                        float minGlideDist = Math.max(16f * dp, approxKeyWidth * 0.48f);
                        float netThresh = approxKeyWidth * 0.54f;
                        if (swipeTotalDist >= minGlideDist
                                && !straightUpBand
                                && (movedToAnotherLetter || netDistSq >= netThresh * netThresh
                                    || absDx >= approxKeyWidth * 0.46f || dy >= approxKeyWidth * 0.50f)) {
                            swipeGlideActive = true;
                            swipeUpTriggered = false;
                            cancelTimers();
                            postInvalidateOnAnimation();
                            return true;
                        }

                        if (canFlickUp) {
                            boolean wantFlick = straightUpBand && dy < -24f * dp;
                            if (wantFlick != swipeUpTriggered) {
                                swipeUpTriggered = wantFlick;
                                if (wantFlick) {
                                    cancelTimers();
                                    if (listener != null) listener.onHaptic(true);
                                }
                                invalidate();
                            }
                        }
                        return true;
                    } else {
                        postInvalidateOnAnimation();
                        return true;
                    }
                }

                // Swipe-up alt symbol/action for printable keys and altCode action keys (DevBar, ?123, =\<)
                boolean hasAltCode = pressedKey.altCode != 0;
                if (!swipeGlideActive && pressedKey.altText != null && !pressedKey.altText.isEmpty()
                        && (hasAltCode || (swipeUpSym && pressedKey.isPrintable()))) {
                    float upThresh = isDevBarKey(pressedKey) ? 16f * dp : 24f * dp;
                    boolean nowUp = (downY - my) > upThresh && Math.abs(mx - downX) < approxKeyWidth * 0.75f;
                    if (nowUp != swipeUpTriggered) {
                        swipeUpTriggered = nowUp;
                        if (nowUp) {
                            cancelTimers();
                            if (listener != null) listener.onHaptic(true);
                        }
                        invalidate();
                    }
                }
                if (!swipeUpTriggered && pressedKey.repeatable) {
                    float dxR = mx - downX;
                    float dyR = my - downY;
                    float driftMax = 40f * dp;
                    if (dxR * dxR + dyR * dyR > driftMax * driftMax) {
                        cancelTimers();
                    }
                }
                return true;
            }

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP: {
                int pid = e.getPointerId(idx);
                if (pid == chordShiftPointerId) {
                    chordShiftPointerId = -1;
                    markDeckDirty();
                    if (chordShiftUsed && shiftState == SHIFT_ONCE && listener != null) {
                        listener.onShiftToggle();
                    }
                    chordShiftUsed = false;
                    invalidate();
                    if (pid != activePointerId) return true;
                }
                if (pid != activePointerId) return true;
                cancelTimers();

                if (swipeGlideActive && swipeCount >= 2) {
                    long now = SystemClock.uptimeMillis();
                    long evTime = e.getEventTime();
                    int hist = e.getHistorySize();
                    float minStep = 1.5f * dp;
                    for (int h = 0; h < hist; h++) {
                        long dtHist = Math.max(0L, Math.min(80L, evTime - e.getHistoricalEventTime(h)));
                        appendSwipePoint(e.getHistoricalX(idx, h), e.getHistoricalY(idx, h), minStep, now - dtHist);
                    }
                    appendSwipePoint(x, y, minStep, now);

                    if (listener != null) {
                        listener.onSwipeGesture(swipeX, swipeY, swipeCount, approxKeyWidth, swipeShiftSnapshot);
                        listener.onHaptic(true);
                    }
                    swipeFadeEndMs = now + SWIPE_FADE_MS;
                    swipeGlideActive = false;
                    resetTouchState();
                    postInvalidateOnAnimation();
                    return true;
                }

                if (pressedKey != null) {
                    addAfterglow(pressedKey, pressedRow, pressedCol, pressedSpringDisp);

                    if (longPressActive && pressedKey.popups != null && pressedKey.popups.length > 0) {
                        int safeIdx = Math.max(0, Math.min(pressedKey.popups.length - 1, popupSelectedIndex));
                        boolean effectiveShift = (keyDownShifted || shiftState != SHIFT_OFF || chordShiftPointerId != -1);
                        String chosen = formatPopupItem(pressedKey.popups[safeIdx], effectiveShift);
                        if (listener != null) listener.onCommitText(chosen);
                    } else if (!spaceTrackpadActive && !deleteSwipeActive && !repeating) {
                        commitKey(pressedKey, swipeUpTriggered, keyDownShifted);
                    }
                }
                swipeCount = 0;
                resetTouchState();
                postInvalidateOnAnimation();
                return true;
            }

            case MotionEvent.ACTION_CANCEL: {
                cancelTimers();
                swipeGlideActive = false;
                swipeCount = 0;
                swipeFadeEndMs = 0L;
                swipePathDirty = true;
                if (chordShiftPointerId != -1) {
                    chordShiftPointerId = -1;
                    markDeckDirty();
                }
                chordShiftUsed = false;
                resetTouchState();
                invalidate();
                return true;
            }
        }
        return true;
    }

    private void appendSwipePoint(float px, float py, float minStepPx, long sampleTimeMs) {
        if (swipeCount <= 0) return;
        // Downsample in-place if stroke exceeds buffer so long words never drop their ending
        if (swipeCount >= MAX_SWIPE_PTS) {
            int write = 1;
            for (int read = 2; read < swipeCount - 1; read += 2) {
                swipeX[write] = swipeX[read];
                swipeY[write] = swipeY[read];
                swipeT[write] = swipeT[read];
                write++;
            }
            swipeX[write] = swipeX[swipeCount - 1];
            swipeY[write] = swipeY[swipeCount - 1];
            swipeT[write] = swipeT[swipeCount - 1];
            swipeCount = write + 1;
        }
        float dx = px - swipeX[swipeCount - 1];
        float dy = py - swipeY[swipeCount - 1];
        float distSq = dx * dx + dy * dy;
        if (distSq >= minStepPx * minStepPx) {
            float dist = (float) Math.sqrt(distSq);
            swipeX[swipeCount] = px;
            swipeY[swipeCount] = py;
            swipeT[swipeCount] = sampleTimeMs;
            swipeCount++;
            swipeTotalDist += dist;
            swipePathDirty = true;
        }
    }

    private boolean handleToolbarTap(float x, float y) {
        if (voiceListening) {
            // Require tap on the STOP button (generous slop around voiceStopRect) instead of anywhere on toolbar
            float slop = 6f * dp;
            if (x >= voiceStopRect.left - slop && x <= voiceStopRect.right + slop
                    && y >= toolbarRect.top && y <= toolbarRect.bottom) {
                if (listener != null) {
                    listener.onHaptic(false);
                    listener.onVoiceToggle();
                }
            }
            return true;
        }
        if (transientBanner != null) return true;

        // Generous vertical hit zone across full toolbar height (horizontal slop +/- 2dp)
        float slopX = 2.0f * dp;
        for (int i = 0; i < toolbarBtnCount; i++) {
            ToolbarBtn b = toolbarButtons.get(i);
            if (x >= b.rect.left - slopX && x <= b.rect.right + slopX
                    && y >= toolbarRect.top && y <= toolbarRect.bottom) {
                if (listener != null) listener.onHaptic(true);
                if ("SETTINGS".equals(b.id)) {
                    if (listener != null) listener.onOpenSettings();
                } else if ("TOOLS".equals(b.id)) {
                    openPanel(PanelMode.TOOLS);
                } else if ("SCRIPT".equals(b.id)) {
                    cycleScript();
                } else {
                    activateShortcut("DEV_TOGGLE".equals(b.id) ? RedlineToolbar.DEV : RedlineToolbar.valueOf(b.id));
                }
                return true;
            }
        }

        if (!devBarVisible) {
            for (int i = 0; i < suggestionChipCount; i++) {
                SuggestionChip chip = suggestionChips.get(i);
                if (x >= chip.rect.left - slopX && x <= chip.rect.right + slopX
                        && y >= toolbarRect.top && y <= toolbarRect.bottom) {
                    if (listener != null) {
                        listener.onHaptic(true);
                        if (chip.isQuickPaste && quickPastePreview != null) {
                            listener.onCommitText(quickPastePreview);
                        } else {
                            listener.onSuggestionPicked(chip.rawValue);
                        }
                    }
                    return true;
                }
            }
        }
        return false;
    }

    private void activateShortcut(RedlineToolbar shortcut) {
        switch (shortcut) {
            case DEV:
                cancelAllActivity();
                devBarVisible = !devBarVisible;
                panelMode = PanelMode.NONE;
                layoutToolbar(getWidth());
                markDeckDirty();
                invalidate();
                break;
            case CLIP: openPanel(PanelMode.CLIPBOARD); break;
            case ULTRON: openPanel(PanelMode.ULTRON_MENU); break;
            case SNIPPETS: openPanel(PanelMode.SNIPPETS); break;
            case EMOJI: openPanel(PanelMode.EMOJI); break;
            case MATH: openPanel(PanelMode.MATH); break;
            case MARKDOWN: openPanel(PanelMode.MARKDOWN); break;
            case EDITING: openPanel(PanelMode.EDITING); break;
            case VOICE:
                cancelAllActivity();
                panelMode = PanelMode.NONE;
                layoutToolbar(getWidth());
                markDeckDirty();
                invalidate();
                if (listener != null) listener.onVoiceToggle();
                break;
            case LINK:
                if (listener != null) listener.onLinkGrab();
                break;
            case NONE: break;
        }
    }

    private boolean handlePanelTouch(MotionEvent e) {
        int action = e.getActionMasked();
        int idx = e.getActionIndex();

        switch (action) {
            case MotionEvent.ACTION_DOWN: {
                float x = e.getX(idx);
                float y = e.getY(idx);
                panelPointerId = e.getPointerId(idx);

                if (!panelScroller.isFinished()) {
                    panelScroller.abortAnimation();
                }

                // Full 44dp header hit targets
                if (y >= panelHeaderRect.top && y <= panelHeaderRect.bottom) {
                    if (x >= panelCloseBtn.left - 3f * dp && x <= panelHeaderRect.right) {
                        if (listener != null) listener.onHaptic(true);
                        resetPanelTouchState();
                        panelMode = PanelMode.NONE;
                        layoutToolbar(getWidth());
                        markDeckDirty();
                        invalidate();
                        return true;
                    }
                    if (panelTabCount > 0) {
                        for (int ti = 0; ti < panelTabCount; ti++) {
                            ToolbarBtn tab = panelTabs.get(ti);
                            if (x >= tab.rect.left - 2f * dp && x <= tab.rect.right + 2f * dp) {
                                if (listener != null) listener.onHaptic(true);
                                if (panelMode == PanelMode.MATH) mathTabIndex = ti;
                                else if (panelMode == PanelMode.MARKDOWN) markdownTabIndex = ti;
                                else glyphTabIndex = ti;
                                panelScrollY = 0f;
                                resetPanelTouchState();
                                rebuildPanelItems();
                                invalidate();
                                return true;
                            }
                        }
                    }
                    if (panelMode == PanelMode.CLIPBOARD
                            && x >= panelClearBtn.left - 3f * dp && x <= panelClearBtn.right + 3f * dp) {
                        if (listener != null) {
                            listener.onHaptic(false);
                            listener.onClearRecentClips();
                        }
                        resetPanelTouchState();
                        rebuildPanelItems();
                        invalidate();
                        return true;
                    }
                }

                if (panelVelocityTracker == null) {
                    panelVelocityTracker = VelocityTracker.obtain();
                } else {
                    panelVelocityTracker.clear();
                }
                panelVelocityTracker.addMovement(e);

                panelTouchDownY = y;
                panelLastY = y;
                panelDragging = false;
                panelLongPressTriggered = false;
                panelPressedItem = findPanelItem(x, y + panelScrollY);
                if (panelPressedItem != null && panelMode == PanelMode.CLIPBOARD) {
                    handler.removeCallbacks(panelLongPressRunnable);
                    handler.postDelayed(panelLongPressRunnable, 420L);
                }
                invalidate();
                return true;
            }

            case MotionEvent.ACTION_MOVE: {
                int pIdx = e.findPointerIndex(panelPointerId);
                if (pIdx < 0) return true;
                if (panelVelocityTracker != null) {
                    panelVelocityTracker.addMovement(e);
                }
                float y = e.getY(pIdx);
                float dy = y - panelLastY;
                if (!panelDragging && Math.abs(y - panelTouchDownY) > panelTouchSlop) {
                    panelDragging = true;
                    panelPressedItem = null;
                    handler.removeCallbacks(panelLongPressRunnable);
                }
                if (panelDragging) {
                    float nextScroll = panelScrollY - dy;
                    if (nextScroll < 0f) {
                        panelScrollY = 0f;
                        panelOverscrollY = Math.max(-18f * dp, panelOverscrollY - dy * 0.35f);
                    } else if (nextScroll > panelMaxScrollY) {
                        panelScrollY = panelMaxScrollY;
                        panelOverscrollY = Math.min(18f * dp, panelOverscrollY - dy * 0.35f);
                    } else {
                        panelScrollY = nextScroll;
                        panelOverscrollY = 0f;
                    }
                    panelLastY = y;
                    postInvalidateOnAnimation();
                }
                return true;
            }

            case MotionEvent.ACTION_POINTER_UP: {
                int pid = e.getPointerId(idx);
                if (pid == panelPointerId) {
                    int newIdx = (idx == 0) ? 1 : 0;
                    if (newIdx < e.getPointerCount()) {
                        panelPointerId = e.getPointerId(newIdx);
                        panelLastY = e.getY(newIdx);
                    }
                }
                return true;
            }

            case MotionEvent.ACTION_UP: {
                handler.removeCallbacks(panelLongPressRunnable);
                boolean launchedFling = false;
                if (panelDragging && panelVelocityTracker != null && panelMaxScrollY > 0f) {
                    panelVelocityTracker.addMovement(e);
                    panelVelocityTracker.computeCurrentVelocity(1000, maxFlingVelocity);
                    int vy = Math.round(-panelVelocityTracker.getYVelocity(panelPointerId));
                    if (Math.abs(vy) >= minFlingVelocity) {
                        panelScroller.fling(0, Math.round(panelScrollY), 0, vy,
                                0, 0, 0, Math.round(panelMaxScrollY), 0, Math.round(14f * dp));
                        launchedFling = true;
                    }
                } else if (!panelDragging && !panelLongPressTriggered && panelPressedItem != null) {
                    PanelMode mode = panelMode;
                    PanelItem item = panelPressedItem;
                    if (listener != null) listener.onHaptic(true);
                    if (mode == PanelMode.TOOLS) {
                        activateShortcut(RedlineToolbar.valueOf(item.value));
                    } else if (listener != null) {
                        if (mode == PanelMode.MATH || mode == PanelMode.MARKDOWN) {
                            if (item.entryKind == RedlineWritingKeys.Entry.Kind.BACKSPACE) {
                                listener.onDeleteChar();
                            } else if (item.entryKind == RedlineWritingKeys.Entry.Kind.OUTDENT) {
                                listener.onOutdent();
                            } else {
                                listener.onWritingKey(item.value, item.suffix);
                            }
                        } else {
                            listener.onCommitText(item.value);
                        }
                    }
                    if (mode == PanelMode.CLIPBOARD || mode == PanelMode.SNIPPETS || mode == PanelMode.MARKDOWN) {
                        panelMode = PanelMode.NONE;
                        layoutToolbar(getWidth());
                        markDeckDirty();
                    }
                }
                resetPanelTouchState();
                if (launchedFling || Math.abs(panelOverscrollY) > 0.3f) {
                    postInvalidateOnAnimation();
                } else {
                    invalidate();
                }
                return true;
            }

            case MotionEvent.ACTION_CANCEL: {
                handler.removeCallbacks(panelLongPressRunnable);
                resetPanelTouchState();
                if (Math.abs(panelOverscrollY) > 0.3f) {
                    postInvalidateOnAnimation();
                } else {
                    invalidate();
                }
                return true;
            }
        }
        return true;
    }

    private PanelItem findPanelItem(float x, float scrolledY) {
        if (scrolledY - panelScrollY < panelHeaderRect.bottom) return null;
        for (int i = 0; i < panelItems.size(); i++) {
            PanelItem item = panelItems.get(i);
            if (item.hitRect.contains(x, scrolledY)) return item;
        }
        return null;
    }

    /** O(1) row-indexed key lookup (scans only the single matching row instead of all 46 keys). */
    private KeySpec findKeyAt(float x, float y) {
        if (devBarVisible && y <= toolbarRect.bottom) {
            for (int i = 0; i < devBarKeys.size(); i++) {
                KeySpec k = devBarKeys.get(i);
                if (k.bounds.contains(x, y)) return k;
            }
        }
        if (keyRowCount > 0 && keyRowHeight > 0f && y >= keyAreaRect.top) {
            int r = (int) ((y - keyAreaRect.top) / keyRowHeight);
            if (r < 0) r = 0;
            if (r >= keyRowCount) r = keyRowCount - 1;
            List<KeySpec> row = rows.get(r);
            for (int i = 0; i < row.size(); i++) {
                KeySpec k = row.get(i);
                if (k.bounds.contains(x, y)) return k;
            }
        }
        return null;
    }

    private void commitKey(KeySpec key, boolean useAlt, boolean downShiftSnapshot) {
        if (listener == null || key == null) return;
        if (useAlt) {
            if (key.altCode != 0) {
                dispatchSpecialCode(key.altCode, key, downShiftSnapshot);
                return;
            }
            if (key.altText != null && !key.altText.isEmpty()) {
                listener.onCommitText(key.altText);
                return;
            }
        }
        dispatchSpecialCode(key.code, key, downShiftSnapshot);
    }

    private void dispatchSpecialCode(int actionCode, KeySpec sourceKey, boolean downShiftSnapshot) {
        if (listener == null) return;
        switch (actionCode) {
            case KeySpec.CODE_SHIFT: {
                long now = SystemClock.uptimeMillis();
                if (now - lastShiftTapMs < 320L && shiftState == SHIFT_ONCE) {
                    listener.onShiftLock();
                    lastShiftTapMs = 0L;
                } else {
                    listener.onShiftToggle();
                    lastShiftTapMs = now;
                }
                break;
            }
            case KeySpec.CODE_DELETE: listener.onDeleteChar(); break;
            case KeySpec.CODE_MODE_SYM1: listener.onLayerSwitch(KeyboardLayouts.Layer.SYM1); break;
            case KeySpec.CODE_MODE_SYM2: listener.onLayerSwitch(KeyboardLayouts.Layer.SYM2); break;
            case KeySpec.CODE_MODE_ALPHA: listener.onLayerSwitch(KeyboardLayouts.Layer.ALPHA); break;
            case KeySpec.CODE_MODE_NUMPAD: listener.onLayerSwitch(KeyboardLayouts.Layer.NUMPAD); break;
            case KeySpec.CODE_MODE_ENOCHIAN: listener.onLayerSwitch(KeyboardLayouts.Layer.ENOCHIAN); break;
            case KeySpec.CODE_MODE_RLYEH: listener.onLayerSwitch(KeyboardLayouts.Layer.RLYEH); break;
            case KeySpec.CODE_CTRL: listener.onCtrlToggle(); break;
            case KeySpec.CODE_ALT: listener.onAltToggle(); break;
            case KeySpec.CODE_CTRL_C:
                listener.onKeyPress(ALT_SPEC_CTRL_C, false);
                break;
            case KeySpec.CODE_SHIFT_TAB:
                listener.onKeyPress(ALT_SPEC_SHIFT_TAB, false);
                break;
            case KeySpec.CODE_PAGE_UP:
                listener.onKeyPress(ALT_SPEC_PAGE_UP, false);
                break;
            case KeySpec.CODE_PAGE_DOWN:
                listener.onKeyPress(ALT_SPEC_PAGE_DOWN, false);
                break;
            case KeySpec.CODE_WORD_LEFT:
                listener.onKeyPress(ALT_SPEC_WORD_LEFT, false);
                break;
            case KeySpec.CODE_WORD_RIGHT:
                listener.onKeyPress(ALT_SPEC_WORD_RIGHT, false);
                break;
            case KeySpec.CODE_COPY:
                listener.onKeyPress(ALT_SPEC_COPY, false);
                break;
            default:
                if (sourceKey != null) {
                    listener.onKeyPress(sourceKey,
                            downShiftSnapshot || shiftState != SHIFT_OFF || chordShiftPointerId != -1);
                }
                break;
        }
    }

    private static boolean animatorsEnabled() {
        return Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled();
    }

    private void addAfterglow(KeySpec k, int rowIdx, int colIdx, float startDisp) {
        if (k == null || isDevBarKey(k) || !animatorsEnabled()) return;
        long now = SystemClock.uptimeMillis();
        long dur = skin.afterglowMs();
        long end = (neonFactor > 0.05f && dur > 0L) ? (now + dur) : now;
        float disp = Math.max(0.35f, Math.min(1f, startDisp));

        for (int i = 0; i < MAX_GLOW_SLOTS; i++) {
            if (glowKeys[i] == k) {
                glowRow[i] = rowIdx;
                glowCol[i] = colIdx;
                glowStarts[i] = now;
                glowEnds[i] = end;
                glowSpringDisp[i] = disp;
                glowSpringVel[i] = -2.4f;
                return;
            }
        }
        glowKeys[glowCursor] = k;
        glowRow[glowCursor] = rowIdx;
        glowCol[glowCursor] = colIdx;
        glowStarts[glowCursor] = now;
        glowEnds[glowCursor] = end;
        glowSpringDisp[glowCursor] = disp;
        glowSpringVel[glowCursor] = -2.4f;
        glowCursor = (glowCursor + 1) % MAX_GLOW_SLOTS;
    }

    /** Guarded ease-out-cubic afterglow decay in [0f, 1f]. */
    private float computeAfterglowAlpha(int slot, long now) {
        long dur = glowEnds[slot] - glowStarts[slot];
        if (dur <= 0L || now >= glowEnds[slot]) return 0f;
        float rem = (glowEnds[slot] - now) / (float) dur;
        if (rem <= 0f) return 0f;
        if (rem >= 1f) return 1f;
        return rem * rem * rem;
    }

    private float getAfterglowAlpha(KeySpec k, long now) {
        for (int i = 0; i < MAX_GLOW_SLOTS; i++) {
            if (glowKeys[i] == k && now < glowEnds[i]) {
                return computeAfterglowAlpha(i, now);
            }
        }
        return 0f;
    }

    private float getSpringDisp(KeySpec k) {
        for (int i = 0; i < MAX_GLOW_SLOTS; i++) {
            if (glowKeys[i] == k) {
                return glowSpringDisp[i];
            }
        }
        return 0f;
    }

    private void clearAfterglows() {
        for (int i = 0; i < MAX_GLOW_SLOTS; i++) {
            glowKeys[i] = null;
            glowRow[i] = -1;
            glowCol[i] = -1;
            glowStarts[i] = 0L;
            glowEnds[i] = 0L;
            glowSpringDisp[i] = 0f;
            glowSpringVel[i] = 0f;
        }
    }

    private void cancelTimers() {
        handler.removeCallbacks(longPressRunnable);
        handler.removeCallbacks(repeatRunnable);
        repeating = false;
    }

    private void resetTouchState() {
        activePointerId = -1;
        pressedKey = null;
        pressedRow = -1;
        pressedCol = -1;
        pressedSpringDisp = 0f;
        keyDownShifted = false;
        spaceTrackpadActive = false;
        deleteSwipeActive = false;
        swipeUpTriggered = false;
        longPressActive = false;
        popupSlid = false;
        repeating = false;
        swipeSecondLetter = null;
        swipeVisitedThirdLetter = false;
    }

    private void resetPanelTouchState() {
        panelTouchActive = false;
        panelPointerId = -1;
        panelPressedItem = null;
        panelDragging = false;
        panelLongPressTriggered = false;
        if (panelVelocityTracker != null) {
            panelVelocityTracker.recycle();
            panelVelocityTracker = null;
        }
    }

    /** Isolated API 29+ RenderNode holder so API 26-28 class verification stays clean. */
    private static final class Api29DeckNode {
        private final RenderNode node;

        Api29DeckNode() {
            this.node = new RenderNode("RedlineIdleDeck");
        }

        boolean hasDisplayList() {
            return node.hasDisplayList();
        }

        RecordingCanvas beginRecording(int w, int h) {
            node.setPosition(0, 0, w, h);
            return node.beginRecording(w, h);
        }

        void endRecording() {
            node.endRecording();
        }

        void draw(Canvas c) {
            c.drawRenderNode(node);
        }

        void discard() {
            node.discardDisplayList();
        }
    }

    private static final class KeyMetric {
        Typeface lowerTypeface;
        float lowerTextSize;
        float lowerBaselineOffset;
        Typeface upperTypeface;
        float upperTextSize;
        float upperBaselineOffset;
        float spaceLabelWidth;
        float altTextSize;
        boolean fakeBold;
    }

    private static final class ToolbarBtn {
        String id;
        String label;
        final RectF rect = new RectF();
        boolean active;
        float fittedTextSize;
        float baselineOffset;

        void set(String id, String label, float left, float top, float right, float bottom, boolean active) {
            this.id = id;
            this.label = label;
            this.rect.set(left, top, right, bottom);
            this.active = active;
        }
    }

    private static final class SuggestionChip {
        String rawValue;
        String displayLabel;
        boolean isQuickPaste;
        final RectF rect = new RectF();
        float fittedTextSize;
        float baselineOffset;

        void set(String rawValue, String displayLabel, boolean isQuickPaste,
                 float left, float top, float right, float bottom) {
            this.rawValue = rawValue;
            this.displayLabel = displayLabel;
            this.isQuickPaste = isQuickPaste;
            this.rect.set(left, top, right, bottom);
        }
    }

    private static final class PanelItem {
        final String label;
        final String value;
        final String suffix;
        final RedlineWritingKeys.Entry.Kind entryKind;
        final boolean pinned;
        final RectF hitRect;
        final RectF drawRect;
        Typeface typeface;
        float fittedTextSize;
        float baselineOffset;

        PanelItem(String label, String value, boolean pinned, RectF hitRect, RectF drawRect) {
            this(label, value, "", RedlineWritingKeys.Entry.Kind.TEXT, pinned, hitRect, drawRect);
        }

        PanelItem(String label, String value, String suffix, RedlineWritingKeys.Entry.Kind entryKind,
                  RectF hitRect, RectF drawRect) {
            this(label, value, suffix, entryKind != null ? entryKind : RedlineWritingKeys.Entry.Kind.TEXT,
                    false, hitRect, drawRect);
        }

        private PanelItem(String label, String value, String suffix, RedlineWritingKeys.Entry.Kind entryKind,
                          boolean pinned, RectF hitRect, RectF drawRect) {
            this.label = label;
            this.value = value;
            this.suffix = suffix;
            this.entryKind = entryKind;
            this.pinned = pinned;
            this.hitRect = hitRect;
            this.drawRect = drawRect;
        }
    }
}
