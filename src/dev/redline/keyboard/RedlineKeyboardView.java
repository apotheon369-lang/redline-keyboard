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
        void onSwipePreview(float[] xs, float[] ys, int count, float keyWidth, int shiftState);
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
        /** AXIOM command on the selection, or the current line / paragraph (see AxiomEngine.scopeOf). */
        void onAxiomCommand(int cmd);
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
        ULTRON_MENU
    }

    public static final int SHIFT_OFF = 0;
    public static final int SHIFT_ONCE = 1;
    public static final int SHIFT_LOCK = 2;

    private static final int MAX_SWIPE_PTS = 256;
    private static final int MAX_GLOW_SLOTS = 12;
    private static final float TOOLBAR_HEIGHT_DP = 48f; // A2: legacy default only; live height = toolbarHeightPx()
    private static final long SWIPE_TAIL_LIFE_MS = 220L;
    private static final long SWIPE_FADE_MS = 220L;
    private static final int SWIPE_TAPER_BUCKETS = 8;

    // Hoisted Ultron Menu static tables (zero per-frame array/String allocation)
    private static final String[] ULTRON_TOOL_TITLES = {
            "🔐 GEN PASS",
            "🕒 TIMESTAMP",
            "🔑 HEX TOKEN",
            "🧹 CLEAR CLIPS",
            "⌨ TERMINAL DECK",
            "✥ KEYSTUDIO"
    };
    private static final String[] ULTRON_TOOL_SUBS = {
            "16-char strong password",
            "Insert ISO timestamp",
            "12-byte random hex",
            "Wipe recent clipboard",
            "OFF · Show >_ dev strip",
            "Move & resize any key"
    };
    private static final String ULTRON_DEV_ON_SUB = "ON · Hide >_ dev strip";
    // ── A1: ULTRON card accents derive from the active theme (rebuilt in applyPrefs, never per frame) ──
    private final int[] ULTRON_TOOL_ACCENTS = new int[6];
    private static final String[] ULTRON_FX_SUBS = {
            "Tap to cycle SFX profile",
            "Glide typing engine",
            "Tap for strong pulse test",
            "Resume typing"
    };
    private final int[] ULTRON_FX_ACCENTS = new int[4];

    private void rebuildThemeAccents() {
        RedlineTheme t = theme;
        ULTRON_TOOL_ACCENTS[0] = t.accentPrimary;
        ULTRON_TOOL_ACCENTS[1] = t.barAccent;
        ULTRON_TOOL_ACCENTS[2] = t.neonCore;
        ULTRON_TOOL_ACCENTS[3] = t.accentPrimary;
        ULTRON_TOOL_ACCENTS[4] = t.accentSecondary;
        ULTRON_TOOL_ACCENTS[5] = t.hintText;
        ULTRON_FX_ACCENTS[0] = t.accentPrimary;
        ULTRON_FX_ACCENTS[1] = t.accentSecondary;
        ULTRON_FX_ACCENTS[2] = t.barAccent;
        ULTRON_FX_ACCENTS[3] = t.hintText;
    }
    // ── end A1 ──
    private static final String ULTRON_SWIPE_ON = "⚡ SWIPE: ON";
    private static final String ULTRON_SWIPE_OFF = "⚡ SWIPE: OFF";
    private static final String ULTRON_HAPTICS_TITLE = "📳 HAPTICS";
    private static final String ULTRON_BACK_TITLE = "✕ BACK TO KEYS";

    private final float dp;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private RedlineSoundEngine soundEngine;
    private RedlinePrefs prefsRef;
    private final RectF[] ultronMenuRects = new RectF[AxiomEngine.COUNT_COMMANDS]; // 12: AXIOM grid is the largest
    private final RectF[] ultronTabRects = new RectF[4];
    private int ultronMenuTab = 0;
    // ── A4: ULTRON menu polish + TUNE (quick customise) tab ──
    private static final int ULTRON_TAB_TUNE = 3;
    private static final Typeface ULTRON_MONO_BOLD = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD);
    private static final int TUNE_MAX_THEMES = 8;
    private static final String[] ULTRON_TAB_TITLES = { "Δ AXIOM", "▦ TOOLS", "♪ FX", "◐ TUNE" };
    private static final String[] ULTRON_TOOL_ICONS = { "✱", "◷", "⬡", "⌫", ">_", "✥" };
    // AXIOM grid (index = AxiomEngine command id)
    private static final String[] AXIOM_ICONS = { "∑", "Δ", "⇄", "Aa", "{}", "⧉", "%", "#", "≡", "⌗", "σ", "◷" };
    private static final String[] AXIOM_NAMES = {
            "CALC", "FORGE", "CONVERT", "CASE", "JSON", "BASE64", "URL", "SHA-256", "SORT", "COUNT", "STATS", "TIME" };
    private static final String[] AXIOM_SUBS = {
            "line → = result", "equation → prompt", "5 km to mi", "cycle 7 cases", "pretty ⇄ min",
            "encode ⇄ decode", "encode ⇄ decode", "append digest", "lines A→Z, dedupe", "chars · tokens",
            "Σ μ σ med", "ISO stamp" };
    private static final String[] ULTRON_TOOL_NAMES = {
            "GEN PASS", "TIMESTAMP", "HEX TOKEN", "CLEAR CLIPS", "TERMINAL DECK", "KEYSTUDIO" };
    private static final String[] ULTRON_FX_ICONS = { "♪", "⚡︎", "≋", "✕" };
    private static final String[] TUNE_TOGGLE_LABELS = { "REACTIVE FX", "SWEEP", "LASER RAIL", "KEY POPUP" };
    // Quick-tune key height follows A2's real geometry pref (32..72dp), labels prebuilt for the draw path
    private static final String[] TUNE_HEIGHT_LABELS = new String[41];
    static {
        for (int i = 0; i < TUNE_HEIGHT_LABELS.length; i++) TUNE_HEIGHT_LABELS[i] = (32 + i) + "dp";
    }
    private final RectF[] tuneThemeRects = newUltronRects(TUNE_MAX_THEMES);
    private final RectF[] tuneToggleRects = newUltronRects(4);
    private final RectF tuneMinusRect = new RectF();
    private final RectF tunePlusRect = new RectF();
    private final RectF tuneValueRect = new RectF();
    private final RectF tuneSettingsRect = new RectF();
    private final RectF ultronFlashRect = new RectF();
    private long ultronFlashAt = 0L;
    private String cachedSoundName = null;
    private String cachedSoundName2 = null;

    private static RectF[] newUltronRects(int n) {
        RectF[] out = new RectF[n];
        for (int i = 0; i < n; i++) out[i] = new RectF();
        return out;
    }
    // ── end A4 fields ──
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
    private final RedlineDeckFx deckFx;
    // ── A3: motion ──
    private final RedlineMotion motion;
    private final Runnable ambientTick = this::invalidate;
    // The sweep beam runs at 30 fps and rests once the keyboard has gone untouched for a while
    private static final long SWEEP_FRAME_MS = 33L;
    private static final long SWEEP_REST_MS = 20000L;
    private long lastTouchMs = SystemClock.uptimeMillis();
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

    // ── A2: sizing ──────────────────────────────────────────────────────
    // Real dp geometry from Settings. Keyboard height = toolbar + sum(row pitches) + bottom pad + nav inset.
    private static final int MAX_GEO_ROWS = 8;
    private static final float MIN_HIT_DP = 40f;        // minimum touch row pitch, even when keys look small
    private float geoKeyHeightDp = 46f;
    private float geoRowGapDp = 6f;
    private float geoKeyGapDp = 6f;
    private float geoSideMarginDp = 3f;
    private float geoBottomPadDp = 10f;
    private float geoToolbarDp = 48f;
    private float geoToolbarTextScale = 1f;
    private float geoNumRowFrac = 0.88f;
    private float geoSpaceRowFrac = 1f;
    private float geoSpaceWidthScale = 1f;
    private int geoLayoutMode = RedlinePrefs.LAYOUT_FULL;
    private float geoOneHandFrac = 0.8f;
    private float geoSplitGapFrac = 0.2f;
    private boolean geoAutoSplit = true;
    private int geoArrangement = KeyboardLayouts.ARR_QWERTY;
    private final float[] rowTopPx = new float[MAX_GEO_ROWS + 1];
    private final RectF oneHandHandleRect = new RectF();
    private final RectF oneHandSwapRect = new RectF();
    private final RectF oneHandExpandRect = new RectF();
    // ── end A2 fields ───────────────────────────────────────────────────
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
    private long lastSwipePreviewMs = 0L;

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
        this.deckFx = new RedlineDeckFx(this.dp);
        this.motion = new RedlineMotion(this.dp); // ── A3: motion ──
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
        finishKeyStudio(true); // KEYSTUDIO: keyboard hidden mid-edit keeps the work
        handler.removeCallbacks(clearBannerRunnable);
        transientBanner = null;
        releaseDeckCache();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility != VISIBLE) {
            cancelAllActivity();
            motion.onHidden(); // ── A3: motion ──
            lastFrameTimeMs = 0L;
        } else {
            lastTouchMs = SystemClock.uptimeMillis(); // a freshly shown keyboard gets its beam back
            if (voiceListening) {
                lastFrameTimeMs = 0L;
                postInvalidateOnAnimation();
            }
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
    }

    public void applyPrefs(RedlinePrefs prefs) {
        this.theme = prefs.getResolvedTheme(getContext());
        rebuildThemeAccents(); // A1
        this.heightPct = prefs.getHeightPct();
        this.keyRadiusDp = prefs.getKeyRadiusDp();
        this.numberRow = prefs.isNumberRowEnabled();
        loadGeometry(prefs); // A2: sizing
        if (!studioEdit) studio.load(prefs.getStudioLayout()); // KEYSTUDIO
        studioSnap = prefs.isStudioSnap();
        this.prefsRef = prefs;
        skin.load(prefs);
        deckFx.load(prefs);
        motion.load(prefs); // ── A3: motion ──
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
        motion.onSuggestionsChanged(this.suggestions); // ── A3: motion ──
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
                rows = KeyboardLayouts.buildScriptAlpha(effectiveScript(), numberRow, alphaVariant, geoArrangement);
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
        // A2: height is the exact sum of its parts, measured on the ALPHA template so switching
        // ALPHA/SYM1/SYM2/NUMPAD never jumps: toolbar + every row pitch + bottom pad + nav inset.
        int rowCount = numberRow ? 5 : 4;
        float rowsDp = 0f;
        for (int r = 0; r < rowCount; r++) rowsDp += geoRowPitchDp(r, rowCount, numberRow);
        float padBottom = geoBottomPadDp * dp + systemNavBottomPx;
        int desiredH = Math.round(toolbarHeightPx() + rowsDp * dp + padBottom);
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

    // ── A2: sizing helpers ──────────────────────────────────────────────
    private void loadGeometry(RedlinePrefs p) {
        geoKeyHeightDp = p.getKeyHeightDp();
        geoRowGapDp = p.getRowGapDp();
        geoKeyGapDp = p.getKeyGapDp();
        geoSideMarginDp = p.getSideMarginDp();
        geoBottomPadDp = p.getBottomPadDp();
        geoToolbarDp = p.getToolbarHeightDp();
        geoToolbarTextScale = p.getToolbarTextPct() / 100f;
        geoNumRowFrac = p.getNumberRowPct() / 100f;
        geoSpaceRowFrac = p.getSpaceRowPct() / 100f;
        geoSpaceWidthScale = p.getSpaceWidthPct() / 100f;
        geoLayoutMode = p.getLayoutMode();
        geoOneHandFrac = p.getOneHandPct() / 100f;
        geoSplitGapFrac = p.getSplitGapPct() / 100f;
        geoAutoSplit = p.isAutoSplit();
        geoArrangement = p.getArrangement();
    }

    private boolean geoCompact() {
        return geoLayoutMode == RedlinePrefs.LAYOUT_COMPACT;
    }

    private float toolbarHeightPx() {
        return geoToolbarDp * (geoCompact() ? 0.88f : 1f) * dp;
    }

    /** Toolbar buttons grow/shrink with the bar so icons stay square-ish. */
    private float geoToolbarBtnScale() {
        return Math.max(0.75f, Math.min(1.3f, geoToolbarDp * (geoCompact() ? 0.88f : 1f) / 48f));
    }

    /** Visual key height (dp) for row r of n; number row and spacebar row have their own size. */
    private float geoRowVisualDp(int r, int n, boolean hasNumberRow) {
        float key = geoKeyHeightDp * (geoCompact() ? 0.84f : 1f);
        if (r == n - 1) return key * geoSpaceRowFrac;
        if (hasNumberRow && r == 0) return key * geoNumRowFrac;
        return key;
    }

    /** Row pitch (dp) = key + row gap, never below MIN_HIT_DP so small keys keep a 40dp touch row. */
    private float geoRowPitchDp(int r, int n, boolean hasNumberRow) {
        float gap = geoRowGapDp * (geoCompact() ? 0.6f : 1f);
        return Math.max(MIN_HIT_DP, geoRowVisualDp(r, n, hasNumberRow) + gap);
    }

    private float geoWeight(KeySpec k) {
        return k.code == KeySpec.CODE_SPACE ? k.weight * geoSpaceWidthScale : k.weight;
    }

    /** Row lookup for variable-height rows (O(rows), zero alloc). */
    private int rowIndexAt(float y) {
        int n = keyRowCount;
        if (n <= 0) return 0;
        if (n > MAX_GEO_ROWS) {
            int r = (int) ((y - keyAreaRect.top) / keyRowHeight);
            return Math.max(0, Math.min(n - 1, r));
        }
        for (int r = 0; r < n; r++) {
            if (y < rowTopPx[r + 1]) return r;
        }
        return n - 1;
    }

    /** One-handed handle: swap side (top button) or expand back to full width (bottom button). */
    private boolean handleOneHandTap(float x, float y) {
        if (oneHandHandleRect.isEmpty() || !oneHandHandleRect.contains(x, y)) return false;
        int next = -1;
        if (oneHandSwapRect.contains(x, y)) {
            next = geoLayoutMode == RedlinePrefs.LAYOUT_ONE_LEFT
                    ? RedlinePrefs.LAYOUT_ONE_RIGHT : RedlinePrefs.LAYOUT_ONE_LEFT;
        } else if (oneHandExpandRect.contains(x, y)) {
            next = RedlinePrefs.LAYOUT_FULL;
        }
        if (next >= 0) {
            if (listener != null) listener.onHaptic(true);
            geoLayoutMode = next;
            markDeckDirty();
            computeKeyBounds(getWidth(), getHeight());
            invalidate();
            if (prefsRef != null) prefsRef.setLayoutMode(next); // persists; live listener re-applies
        }
        return true; // the handle strip never leaks touches to keys
    }

    private void drawOneHandHandle(Canvas c, float radius) {
        if (oneHandHandleRect.isEmpty()) return;
        boolean left = geoLayoutMode == RedlinePrefs.LAYOUT_ONE_LEFT;
        // Hairline rail on the board edge
        pFill.setColor(RedlineTheme.withAlpha(theme.accentPrimary, 70));
        float railX = left ? oneHandHandleRect.left : oneHandHandleRect.right - 1.5f * dp;
        c.drawRect(railX, oneHandHandleRect.top + 6f * dp, railX + 1.5f * dp,
                oneHandHandleRect.bottom - 6f * dp, pFill);
        float rad = Math.min(radius, 10f * dp);
        pFill.setColor(theme.specialKeyBg);
        c.drawRoundRect(oneHandSwapRect, rad, rad, pFill);
        c.drawRoundRect(oneHandExpandRect, rad, rad, pFill);
        pStroke.setStrokeWidth(1.2f * dp);
        pStroke.setColor(RedlineTheme.withAlpha(theme.accentPrimary, 150));
        c.drawRoundRect(oneHandSwapRect, rad, rad, pStroke);
        c.drawRoundRect(oneHandExpandRect, rad, rad, pStroke);
        pSmall.setTypeface(uiTypeface);
        pSmall.setColor(theme.primaryText);
        pSmall.setTextSize(18f * dp);
        drawCenteredText(c, left ? "»" : "«", oneHandSwapRect, pSmall);
        drawCenteredText(c, "⤢", oneHandExpandRect, pSmall);
    }
    // ── end A2 helpers ──────────────────────────────────────────────────

    // ── KEYSTUDIO: move & resize any key ───────────────────────────────────────────────────
    private final KeyStudio studio = new KeyStudio();
    private boolean studioEdit = false;
    private boolean studioAny = false;       // current layer has at least one override
    private boolean studioSnap = true;
    private KeySpec studioSel = null;
    private String studioSelId = null;
    private int studioMode = 0;              // 0 idle, 1 move, 2 resize
    private float studioDownX, studioDownY, studioBaseW = 1f, studioBaseH = 1f;
    private final float[] studioStart = new float[4];
    private float studioBoardW = 1f, studioAreaH = 1f;
    private String studioLabel = "KEYSTUDIO · TAP A KEY";
    private final RectF studioTitleRect = new RectF();
    private final RectF studioResetKeyRect = new RectF();
    private final RectF studioResetLayerRect = new RectF();
    private final RectF studioSnapRect = new RectF();
    private final RectF studioDoneRect = new RectF();
    private final RectF studioHandleRect = new RectF();
    private final RectF studioTmp = new RectF();
    private final android.graphics.Path studioPath = new android.graphics.Path();

    /** Opens the in-keyboard editor: drag keys to move them, drag the corner handle to resize. */
    public void startKeyStudio() {
        panelMode = PanelMode.NONE;
        studioEdit = true;
        studioSel = null;
        studioSelId = null;
        studioMode = 0;
        updateStudioLabel();
        computeKeyBounds(getWidth(), getHeight());
        layoutStudioBar();
        if (listener != null) listener.onHaptic(true);
        invalidate();
    }

    public boolean isKeyStudioEditing() {
        return studioEdit;
    }

    private void finishKeyStudio(boolean save) {
        if (!studioEdit) return;
        studioEdit = false;
        studioSel = null;
        studioSelId = null;
        studioMode = 0;
        if (save && prefsRef != null) prefsRef.setStudioLayout(studio.serialize());
        computeKeyBounds(getWidth(), getHeight());
        layoutToolbar(getWidth());
        markDeckDirty();
        invalidate();
    }

    private void layoutStudioBar() {
        RectF t = toolbarRect;
        if (t.isEmpty()) return;
        float pad = 6f * dp;
        float h = t.height() - pad * 2f;
        float bw = Math.min(70f * dp, (t.width() - pad * 6f) / 5.2f);
        float r = t.right - pad;
        studioDoneRect.set(r - bw, t.top + pad, r, t.top + pad + h);
        r -= bw + pad;
        studioSnapRect.set(r - bw, t.top + pad, r, t.top + pad + h);
        r -= bw + pad;
        studioResetLayerRect.set(r - bw, t.top + pad, r, t.top + pad + h);
        r -= bw + pad;
        studioResetKeyRect.set(r - bw, t.top + pad, r, t.top + pad + h);
        studioTitleRect.set(t.left + pad, t.top + pad, studioResetKeyRect.left - pad, t.top + pad + h);
    }

    private void updateStudioLabel() {
        if (studioSel == null) {
            studioLabel = studio.isEmpty() ? "KEYSTUDIO · TAP A KEY" : "KEYSTUDIO · " + studio.size() + " KEYS MOVED";
            return;
        }
        String name = studioSel.code == KeySpec.CODE_SPACE ? "SPACE"
                : (studioSel.label == null || studioSel.label.isEmpty() ? "KEY" : studioSel.label.toUpperCase(java.util.Locale.ROOT));
        float[] o = studio.get(studioSelId);
        int sw = o == null ? 100 : Math.round(o[2] * 100f);
        int sh = o == null ? 100 : Math.round(o[3] * 100f);
        studioLabel = name + " · " + sw + "%×" + sh + "%";
    }

    /** Applies the key's override (if any) to the rects computed by the normal layout pass. */
    private void applyStudio(KeySpec k, float boardW, float areaH, float hGapHalf) {
        float[] o = studio.get(KeyStudio.idOf(currentLayer, k));
        if (o == null) return;
        studioAny = true;
        float hw = Math.max(4f * dp, k.drawRect.width() * o[2] * 0.5f);
        float hh = Math.max(4f * dp, k.drawRect.height() * o[3] * 0.5f);
        float cx = k.drawRect.centerX() + o[0] * boardW;
        float cy = k.drawRect.centerY() + o[1] * areaH;
        cx = Math.max(keyAreaRect.left + hw, Math.min(keyAreaRect.right - hw, cx));
        cy = Math.max(keyAreaRect.top + hh, Math.min(keyAreaRect.bottom - hh, cy));
        k.drawRect.set(cx - hw, cy - hh, cx + hw, cy + hh);
        float minHalf = MIN_HIT_DP * dp * 0.5f;
        k.bounds.set(k.drawRect.left - hGapHalf, Math.min(k.drawRect.top - hGapHalf, cy - minHalf),
                k.drawRect.right + hGapHalf, Math.max(k.drawRect.bottom + hGapHalf, cy + minHalf));
    }

    /**
     * Key under (x, y) once keys may have moved: the nearest key whose face (plus slop) contains the
     * point wins; otherwise the normal row scan. Returns row << 8 | col, or -1. O(keys), zero alloc.
     */
    private int studioHit(float x, float y, boolean anyFace) {
        int best = -1;
        float bestD = Float.MAX_VALUE;
        float slop = Math.max(4f * dp, geoKeyGapDp * dp * 0.5f);
        for (int r = 0; r < rows.size(); r++) {
            List<KeySpec> row = rows.get(r);
            for (int i = 0; i < row.size(); i++) {
                RectF d = row.get(i).drawRect;
                if (x >= d.left - slop && x <= d.right + slop && y >= d.top - slop && y <= d.bottom + slop) {
                    float dx = (x - d.centerX()) / Math.max(1f, d.width());
                    float dy = (y - d.centerY()) / Math.max(1f, d.height());
                    float dd = dx * dx + dy * dy;
                    if (dd < bestD) {
                        bestD = dd;
                        best = (r << 8) | i;
                    }
                }
            }
        }
        if (best >= 0 || anyFace) return best;
        if (keyRowCount > 0 && y >= keyAreaRect.top) {
            int r = rowIndexAt(y);
            List<KeySpec> row = rows.get(r);
            for (int i = 0; i < row.size(); i++) {
                if (row.get(i).bounds.contains(x, y)) return (r << 8) | i;
            }
        }
        return -1;
    }

    private void studioRelayout() {
        computeKeyBounds(getWidth(), getHeight());
        if (studioSel != null) {
            RectF d = studioSel.drawRect;
            float hs = 13f * dp;
            float cx = Math.min(d.right, keyAreaRect.right - hs);
            float cy = Math.min(d.bottom, keyAreaRect.bottom - hs);
            studioHandleRect.set(cx - hs, cy - hs, cx + hs, cy + hs);
        } else {
            studioHandleRect.setEmpty();
        }
        updateStudioLabel();
        invalidate();
    }

    private boolean handleStudioTouch(MotionEvent e, int action, float x, float y) {
        switch (action) {
            case MotionEvent.ACTION_DOWN: {
                studioMode = 0;
                if (y <= toolbarRect.bottom) {
                    studioBarTap(x, y);
                    return true;
                }
                if (studioSel != null && !studioHandleRect.isEmpty()) {
                    studioTmp.set(studioHandleRect);
                    studioTmp.inset(-8f * dp, -8f * dp);
                    if (studioTmp.contains(x, y)) {
                        float[] o = studio.edit(studioSelId);
                        System.arraycopy(o, 0, studioStart, 0, 4);
                        studioBaseW = Math.max(1f, studioSel.drawRect.width() / o[2]);
                        studioBaseH = Math.max(1f, studioSel.drawRect.height() / o[3]);
                        studioMode = 2;
                        studioDownX = x;
                        studioDownY = y;
                        if (listener != null) listener.onHaptic(true);
                        return true;
                    }
                }
                int p = studioHit(x, y, true);
                if (p >= 0) {
                    studioSel = rows.get(p >> 8).get(p & 0xFF);
                    studioSelId = KeyStudio.idOf(currentLayer, studioSel);
                    float[] o = studio.edit(studioSelId);
                    System.arraycopy(o, 0, studioStart, 0, 4);
                    studioMode = 1;
                    studioDownX = x;
                    studioDownY = y;
                    if (listener != null) listener.onHaptic(true);
                } else {
                    studioSel = null;
                    studioSelId = null;
                }
                studioRelayout();
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (studioMode == 0 || studioSel == null) return true;
                float[] o = studio.edit(studioSelId);
                if (studioMode == 1) {
                    o[0] = studioStart[0] + (x - studioDownX) / Math.max(1f, studioBoardW);
                    o[1] = studioStart[1] + (y - studioDownY) / Math.max(1f, studioAreaH);
                    if (studioSnap) {
                        o[0] = Math.round(o[0] * 96f) / 96f;
                        o[1] = Math.round(o[1] * 48f) / 48f;
                    }
                } else {
                    o[2] = studioStart[2] + 2f * (x - studioDownX) / studioBaseW;
                    o[3] = studioStart[3] + 2f * (y - studioDownY) / studioBaseH;
                    if (studioSnap) {
                        o[2] = Math.round(o[2] * 20f) / 20f;
                        o[3] = Math.round(o[3] * 20f) / 20f;
                    }
                }
                studio.clamp(o);
                studioRelayout();
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (studioSelId != null) studio.prune(studioSelId);
                studioMode = 0;
                studioRelayout();
                return true;
            default:
                return true;
        }
    }

    private void studioBarTap(float x, float y) {
        if (studioDoneRect.contains(x, y)) {
            finishKeyStudio(true);
            if (listener != null) listener.onHaptic(false);
            return;
        }
        if (studioSnapRect.contains(x, y)) {
            studioSnap = !studioSnap;
            if (prefsRef != null) prefsRef.setStudioSnap(studioSnap);
        } else if (studioResetKeyRect.contains(x, y)) {
            if (studioSelId != null) studio.reset(studioSelId);
        } else if (studioResetLayerRect.contains(x, y)) {
            studio.resetLayer(currentLayer);
            studioSel = null;
            studioSelId = null;
        } else {
            return;
        }
        if (listener != null) listener.onHaptic(true);
        studioRelayout();
    }

    private void drawStudioBarButton(Canvas c, RectF r, String label, boolean hot) {
        setCutCorners(r, 5f * dp);
        pFill.setColor(hot ? theme.keyPressedBg : theme.keyBg);
        c.drawPath(keyOutline, pFill);
        pStroke.setColor(hot ? theme.accentPrimary : RedlineTheme.withAlpha(theme.accentPrimary, 110));
        pStroke.setStrokeWidth((hot ? 1.6f : 1f) * dp);
        c.drawPath(keyOutline, pStroke);
        pSmall.setTypeface(ULTRON_MONO_BOLD);
        pSmall.setTextSize(10.5f * dp);
        pSmall.setColor(RedlineTheme.ensureContrast(hot ? theme.primaryText : theme.hintText,
                hot ? theme.keyPressedBg : theme.keyBg, 4.5));
        drawFittedLabel(c, label, r, pSmall);
    }

    private void drawStudioOverlay(Canvas c) {
        // alignment grid: 12 columns + row lines
        pStroke.setStrokeWidth(Math.max(1f, 0.8f * dp));
        pStroke.setColor(RedlineTheme.withAlpha(theme.accentPrimary, 34));
        float l = keyAreaRect.left, t = keyAreaRect.top, r = keyAreaRect.right, b = keyAreaRect.bottom;
        for (int i = 1; i < 12; i++) {
            float gx = l + (r - l) * i / 12f;
            c.drawLine(gx, t, gx, b, pStroke);
        }
        if (keyRowCount > 0 && keyRowCount <= MAX_GEO_ROWS) {
            for (int i = 1; i < keyRowCount; i++) c.drawLine(l, rowTopPx[i], r, rowTopPx[i], pStroke);
        }
        // moved keys: accent tick in the corner
        pFill.setColor(theme.accentSecondary);
        for (int ri = 0; ri < rows.size(); ri++) {
            List<KeySpec> row = rows.get(ri);
            for (int i = 0; i < row.size(); i++) {
                KeySpec k = row.get(i);
                if (studio.get(KeyStudio.idOf(currentLayer, k)) != null) {
                    c.drawCircle(k.drawRect.left + 4f * dp, k.drawRect.top + 4f * dp, 2.4f * dp, pFill);
                }
            }
        }
        // selection: outline, crosshair, resize handle
        if (studioSel != null) {
            RectF d = studioSel.drawRect;
            pStroke.setColor(RedlineTheme.withAlpha(theme.neonCore, 70));
            pStroke.setStrokeWidth(dp);
            c.drawLine(l, d.centerY(), r, d.centerY(), pStroke);
            c.drawLine(d.centerX(), t, d.centerX(), b, pStroke);
            pStroke.setColor(theme.accentPrimary);
            pStroke.setStrokeWidth(2f * dp);
            c.drawRect(d, pStroke);
            if (!studioHandleRect.isEmpty()) {
                RectF hr = studioHandleRect;
                studioPath.rewind();
                studioPath.moveTo(hr.right, hr.top);
                studioPath.lineTo(hr.right, hr.bottom);
                studioPath.lineTo(hr.left, hr.bottom);
                studioPath.close();
                pFill.setColor(theme.accentPrimary);
                c.drawPath(studioPath, pFill);
                pStroke.setColor(theme.neonCore);
                pStroke.setStrokeWidth(1.2f * dp);
                c.drawPath(studioPath, pStroke);
            }
        }
        // editor bar over the toolbar
        pFill.setColor(theme.toolbarBg);
        c.drawRect(toolbarRect, pFill);
        pFill.setColor(theme.accentPrimary);
        c.drawRect(toolbarRect.left, toolbarRect.bottom - 1.5f * dp, toolbarRect.right, toolbarRect.bottom, pFill);
        pSmall.setTypeface(ULTRON_MONO_BOLD);
        pSmall.setTextSize(11.5f * dp);
        pSmall.setColor(RedlineTheme.ensureContrast(theme.primaryText, theme.toolbarBg, 4.5));
        drawFittedLabel(c, studioLabel, studioTitleRect, pSmall);
        drawStudioBarButton(c, studioResetKeyRect, "⟲ KEY", false);
        drawStudioBarButton(c, studioResetLayerRect, "⟲ ALL", false);
        drawStudioBarButton(c, studioSnapRect, studioSnap ? "# SNAP" : "· FREE", studioSnap);
        drawStudioBarButton(c, studioDoneRect, "✓ DONE", true);
    }
    // ── end KEYSTUDIO ─────────────────────────────────────────────────────────────────────

    private void computeKeyBounds(int w, int h) {
        if (w <= 0 || h <= 0) return;
        // ── A2: sizing — every value below comes from Settings (dp), nothing hard-coded ──
        float toolbarH = toolbarHeightPx();
        float leftEdge = systemLeftInsetPx;
        float rightEdge = w - systemRightInsetPx;
        float innerW = Math.max(1f, rightEdge - leftEdge);
        float bottomReserve = geoBottomPadDp * dp + systemNavBottomPx;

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
        keyRowHeight = areaH / numRows;
        float sideMargin = geoSideMarginDp * dp;
        float hGapHalf = geoKeyGapDp * dp * 0.5f;

        // Horizontal board: full, one-handed (with swap/expand handle), or split for thumbs.
        int mode = geoLayoutMode;
        boolean oneLeft = mode == RedlinePrefs.LAYOUT_ONE_LEFT;
        boolean oneRight = mode == RedlinePrefs.LAYOUT_ONE_RIGHT;
        boolean split = mode == RedlinePrefs.LAYOUT_SPLIT
                || (mode == RedlinePrefs.LAYOUT_FULL && geoAutoSplit && innerW >= 600f * dp);
        float hitMinX = leftEdge;
        float hitMaxX = rightEdge;
        oneHandHandleRect.setEmpty();
        oneHandSwapRect.setEmpty();
        oneHandExpandRect.setEmpty();
        if (oneLeft || oneRight) {
            float handleW = Math.max(44f * dp, innerW * (1f - geoOneHandFrac));
            handleW = Math.min(handleW, innerW * 0.45f);
            if (oneLeft) {
                hitMaxX = rightEdge - handleW;
                oneHandHandleRect.set(hitMaxX, keyAreaRect.top, rightEdge, keyAreaRect.bottom);
            } else {
                hitMinX = leftEdge + handleW;
                oneHandHandleRect.set(leftEdge, keyAreaRect.top, hitMinX, keyAreaRect.bottom);
            }
            float bw = Math.min(oneHandHandleRect.width() - 8f * dp, 56f * dp);
            float bh = Math.max(MIN_HIT_DP * dp, Math.min(64f * dp, keyAreaRect.height() * 0.3f));
            float cx = oneHandHandleRect.centerX();
            float cy = oneHandHandleRect.centerY();
            float gap = 8f * dp;
            oneHandSwapRect.set(cx - bw * 0.5f, cy - gap * 0.5f - bh, cx + bw * 0.5f, cy - gap * 0.5f);
            oneHandExpandRect.set(cx - bw * 0.5f, cy + gap * 0.5f, cx + bw * 0.5f, cy + gap * 0.5f + bh);
        }
        float boardL = hitMinX + sideMargin;
        float boardR = hitMaxX - sideMargin;
        float boardW = Math.max(1f, boardR - boardL);
        float splitGapPx = split ? Math.min(boardW * 0.45f, innerW * geoSplitGapFrac) : 0f;

        // Vertical: per-row pitch from the dp template, scaled to the real area so layers never jump.
        boolean geoNumRow = currentLayer == KeyboardLayouts.Layer.ALPHA && numberRow && numRows == 5;
        boolean geoTemplate = numRows <= MAX_GEO_ROWS;
        float sumPitchDp = 0f;
        if (geoTemplate) {
            for (int r = 0; r < numRows; r++) sumPitchDp += geoRowPitchDp(r, numRows, geoNumRow);
        }
        float pitchScale = (geoTemplate && sumPitchDp > 0f) ? areaH / (sumPitchDp * dp) : 1f;
        float rowTop = keyAreaRect.top;
        if (geoTemplate) rowTopPx[0] = rowTop;

        boolean hasAllLetters = (currentLayer == KeyboardLayouts.Layer.ALPHA);
        boolean studioOn = !studio.isEmpty(); // KEYSTUDIO
        studioAny = false;
        studioBoardW = boardW;
        studioAreaH = areaH;
        int letterCount = 0;
        float sumLetterW = 0f;
        int maxCols = 0;

        for (int r = 0; r < numRows; r++) {
            List<KeySpec> row = rows.get(r);
            if (row.size() > maxCols) maxCols = row.size();

            float pitch;
            float visH;
            if (geoTemplate) {
                float pDp = geoRowPitchDp(r, numRows, geoNumRow);
                float vDp = geoRowVisualDp(r, numRows, geoNumRow);
                pitch = pDp * dp * pitchScale;
                float gapPx = Math.min((pDp - vDp) * dp, pitch * 0.5f);
                visH = Math.max(1f, pitch - gapPx);
            } else {
                pitch = keyRowHeight;
                visH = Math.max(1f, pitch - geoRowGapDp * dp);
            }
            float top = rowTop;
            float bottom = (r == numRows - 1) ? keyAreaRect.bottom : top + pitch;
            rowTop = bottom;
            if (geoTemplate) rowTopPx[r + 1] = bottom;
            float visTop = top + (bottom - top - visH) * 0.5f;
            float visBottom = visTop + visH;

            float totalWeight = 0f;
            for (int i = 0; i < row.size(); i++) totalWeight += geoWeight(row.get(i));
            if (totalWeight <= 0f) continue;

            float rowInset = 0f;
            if (currentLayer == KeyboardLayouts.Layer.ALPHA && row.size() == 9 && !row.get(0).special) {
                rowInset = boardW * 0.048f;
            }
            float usableW = Math.max(1f, boardW - rowInset * 2f - splitGapPx);
            float unit = usableW / totalWeight;
            float baseX = boardL + rowInset;

            // Split point: the key boundary nearest the row's middle (a spacebar spans the gap instead).
            float splitW = Float.MAX_VALUE;
            if (split) {
                float half = totalWeight * 0.5f;
                float acc = 0f;
                for (int i = 0; i < row.size(); i++) {
                    float ws = acc;
                    float we = acc + geoWeight(row.get(i));
                    if (ws < half - 1e-4f && we > half + 1e-4f) {
                        splitW = row.get(i).code == KeySpec.CODE_SPACE ? half
                                : ((half - ws) < (we - half) ? ws : we);
                        break;
                    }
                    if (Math.abs(we - half) <= 1e-4f) {
                        splitW = we;
                        break;
                    }
                    acc = we;
                }
            }
            // Extend the last row's touch target through the bottom padding (never into the nav-bar inset)
            float hitBottom = (r == numRows - 1) ? Math.max(bottom, h - systemNavBottomPx) : bottom;
            float acc = 0f;

            for (int i = 0; i < row.size(); i++) {
                KeySpec k = row.get(i);
                float ws = acc;
                float we = acc + geoWeight(k);
                acc = we;
                float left = baseX + ws * unit + (ws >= splitW - 1e-4f ? splitGapPx : 0f);
                float right = baseX + we * unit + (we > splitW + 1e-4f ? splitGapPx : 0f);
                float kw = right - left;

                float hitLeft = (i == 0) ? hitMinX : left;
                float hitRight = (i == row.size() - 1) ? hitMaxX : right;
                if (split && Math.abs(we - splitW) <= 1e-4f) hitRight = right + splitGapPx * 0.5f;
                if (split && Math.abs(ws - splitW) <= 1e-4f) hitLeft = left - splitGapPx * 0.5f;
                k.bounds.set(hitLeft, top, hitRight, hitBottom);
                float gx = Math.min(hGapHalf, kw * 0.3f);
                k.drawRect.set(left + gx, visTop, right - gx, visBottom);

                if (studioOn) applyStudio(k, boardW, areaH, hGapHalf); // KEYSTUDIO

                if (k.isLetter()) {
                    int idx = k.code - 'a';
                    scratchCentersX[idx] = k.drawRect.centerX();
                    scratchCentersY[idx] = k.drawRect.centerY();
                    letterCount++;
                    sumLetterW += k.drawRect.width();
                }
            }
        }
        // ── end A2 key rects ──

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
            if (!studioEdit && listener != null && !geometrySentToListener) {
                geometrySentToListener = true;
                listener.onKeyGeometryChanged(cachedCentersX, cachedCentersY, cachedKeyWidth);
            }
        } else {
            // Dynamic density-scaled fallback on non-ALPHA layers (NUMPAD, SYM1, SYM2, ENOCHIAN, RLYEH)
            float fallbackCols = Math.max(4, Math.min(10, maxCols));
            approxKeyWidth = Math.max(30f * dp, (innerW - sideMargin * 2f) / fallbackCols); // A2: margin from prefs
        }

        bakeAllKeyMetrics();
        markDeckDirty();
        if (studioEdit) layoutStudioBar(); // KEYSTUDIO

        if (panelMode != PanelMode.NONE && panelMode != PanelMode.ULTRON_MENU) {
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

                m.altTextSize = ((k.altText != null && k.altText.length() > 2) ? 7.8f * dp : 9.5f * dp)
                        * Math.max(0.85f, Math.min(1.25f, fontScale)); // A2: hints track label size
            }
        }
        bakeDevBarMetrics();
    }

    private void bakeDevBarMetrics() {
        Typeface tf = devBarTypeface != null ? devBarTypeface : uiTypeface;
        pSmall.setTypeface(tf);
        float baseSz = (devBarTypeface != null ? 11f : 10f) * dp * geoToolbarTextScale; // A2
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
        float toolbarBottom = toolbarRect.bottom > 0f ? toolbarRect.bottom : toolbarHeightPx();
        float top = toolbarTop + 5f * dp;
        float bottom = Math.max(top + 1f, toolbarBottom - 3.5f * dp);
        float pad = 4f * dp;

        if (voiceListening) {
            voiceStopRect.set(leftEdge + pad, top, leftEdge + pad + 72f * dp, bottom);
            return;
        }

        if (devBarVisible) {
            float closeW = 32f * dp * geoToolbarBtnScale(); // A2
            float micW = 32f * dp * geoToolbarBtnScale();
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
        float editW = Math.min(48f * dp * geoToolbarBtnScale(), innerW * 0.17f); // A2
        float btnW = Math.min(34f * dp * geoToolbarBtnScale(),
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
        if (panelMode == PanelMode.EDITING || panelMode == PanelMode.ULTRON_MENU) return;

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
            float sz = (isIconBtn ? 14f : 11f) * dp * geoToolbarTextScale; // A2
            boolean scriptBtn = "SCRIPT".equals(b.id);
            pSmall.setTypeface(scriptBtn ? faceFor(b.label, toolbarTypeface) : (devBarVisible ? uiTypeface : toolbarTypeface));
            if (scriptBtn && !"ABC".equals(b.label)) sz = 13f * dp * geoToolbarTextScale;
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
        float baseSz = 12.5f * dp * geoToolbarTextScale; // A2
        for (int i = 0; i < suggestionChipCount; i++) {
            SuggestionChip chip = suggestionChips.get(i);
            float sz = baseSz;
            pText.setTextSize(sz);
            float maxTextW = Math.max(8f * dp, chip.rect.width() - 6f * dp);
            float measured = pText.measureText(chip.displayLabel);
            if (measured > maxTextW) {
                sz = Math.max(9.2f * dp * Math.min(1f, geoToolbarTextScale), baseSz * (maxTextW / measured));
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
            case ULTRON: active = panelMode == PanelMode.ULTRON_MENU; break;
            case AXIOM: active = panelMode == PanelMode.ULTRON_MENU && ultronMenuTab == 0; break;
            case TUNE: active = panelMode == PanelMode.ULTRON_MENU && ultronMenuTab == ULTRON_TAB_TUNE; break;
            case STUDIO: active = studioEdit; break;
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

        float tbBottom = toolbarRect.bottom > 0f ? toolbarRect.bottom : toolbarHeightPx();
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
            } else if (mode != PanelMode.EDITING) {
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
        for (RectF r : tuneThemeRects) r.setEmpty();
        for (RectF r : tuneToggleRects) r.setEmpty();
        tuneMinusRect.setEmpty();
        tunePlusRect.setEmpty();
        tuneValueRect.setEmpty();
        tuneSettingsRect.setEmpty();
        if (keyAreaRect.width() <= 0f || keyAreaRect.height() <= 0f) return;

        int tabs = ultronTabRects.length;
        float pad = 10f * dp;
        float gap = Math.min(7f * dp, keyAreaRect.height() / 14f);
        float tabH = Math.min(44f * dp, Math.max(32f * dp, keyAreaRect.height() * 0.22f));
        float tabTop = keyAreaRect.top + gap;
        float gridW = Math.max(0f, keyAreaRect.width() - pad * 2f);
        float tabW = (gridW - gap * (tabs - 1)) / tabs;

        for (int i = 0; i < tabs; i++) {
            float tl = keyAreaRect.left + pad + i * (tabW + gap);
            ultronTabRects[i].set(tl, tabTop, tl + tabW, tabTop + tabH);
        }

        float gridTop = tabTop + tabH + gap;
        float gridH = Math.max(gap * 2f, keyAreaRect.bottom - gridTop - gap);
        float left = keyAreaRect.left + pad;

        if (ultronMenuTab == 0) {
            // AXIOM: 4 × 3 command grid
            float cellW = (gridW - gap * 3f) / 4f;
            float cellH = (gridH - gap * 2f) / 3f;
            for (int i = 0; i < AxiomEngine.COUNT_COMMANDS; i++) {
                int col = i % 4;
                int row = i / 4;
                float l = left + col * (cellW + gap);
                float t = gridTop + row * (cellH + gap);
                ultronMenuRects[i].set(l, t, l + cellW, t + cellH);
            }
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
        } else if (ultronMenuTab == 2) {
            float cellW = (gridW - gap) * 0.5f;
            float cellH = (gridH - gap) * 0.5f;
            for (int i = 0; i < 4; i++) {
                int col = i % 2;
                int row = i / 2;
                float l = left + col * (cellW + gap);
                float t = gridTop + row * (cellH + gap);
                ultronMenuRects[i].set(l, t, l + cellW, t + cellH);
            }
        } else {
            layoutTunePanel(left, gridTop, gridW, gridH, gap);
        }
    }

    /** TUNE tab: theme swatch row · key-height stepper + full settings · animation toggles. */
    private void layoutTunePanel(float left, float top, float w, float h, float gap) {
        float rowA = (h - gap * 2f) * 0.36f;
        float rowB = (h - gap * 2f) * 0.30f;
        float rowC = (h - gap * 2f) - rowA - rowB;

        int themes = Math.min(TUNE_MAX_THEMES, RedlineTheme.ALL.length);
        float sw = (w - gap * (themes - 1)) / Math.max(1, themes);
        for (int i = 0; i < themes; i++) {
            float l = left + i * (sw + gap);
            tuneThemeRects[i].set(l, top, l + sw, top + rowA);
        }

        float bTop = top + rowA + gap;
        float settingsW = w * 0.34f;
        float stepW = Math.min(rowB * 1.25f, 56f * dp);
        tuneMinusRect.set(left, bTop, left + stepW, bTop + rowB);
        float valR = left + w - settingsW - gap - stepW - gap;
        tuneValueRect.set(tuneMinusRect.right + gap, bTop, valR, bTop + rowB);
        tunePlusRect.set(valR + gap, bTop, valR + gap + stepW, bTop + rowB);
        tuneSettingsRect.set(left + w - settingsW, bTop, left + w, bTop + rowB);

        float cTop = bTop + rowB + gap;
        float tw = (w - gap * 3f) / 4f;
        for (int i = 0; i < 4; i++) {
            float l = left + i * (tw + gap);
            tuneToggleRects[i].set(l, cTop, l + tw, cTop + rowC);
        }
    }

    private void rebuildPanelItems() {
        panelItems.clear();
        panelTabCount = 0;
        panelScroller.abortAnimation();
        panelOverscrollY = 0f;
        if (panelMode == PanelMode.NONE || panelMode == PanelMode.EDITING
                || panelMode == PanelMode.ULTRON_MENU || keyAreaRect.width() <= 0f) {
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
                && !deckFx.animatesBackdrop()
                && !motion.blocksDeckCache() // ── A3: motion ──
                && !studioEdit && !studioAny // KEYSTUDIO: moved keys may overlap cells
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

    /** Paints the sweep beam over the cached deck, touching only the few keys under it. */
    private void drawSweepOverlay(Canvas c, float radius) {
        float gapHalf = skin.gapDp > 0 ? skin.gapDp * dp * 0.5f : 0f;
        for (int r = 0; r < rows.size(); r++) {
            List<KeySpec> row = rows.get(r);
            for (int i = 0; i < row.size(); i++) {
                KeySpec k = row.get(i);
                if (k == pressedKey || k.drawRect.isEmpty()
                        || !skin.sweepTouches(k.drawRect.left, k.drawRect.right)) continue;
                keyFace.set(k.drawRect);
                if (gapHalf > 0f) keyFace.inset(gapHalf, gapHalf);
                if (keyFace.isEmpty()) continue;
                skin.path(keyOutline, keyFace, radius);
                skin.drawSweep(c, keyOutline);
            }
        }
    }

    private void drawStaticDeckContents(Canvas c, int w, int h, long now) {
        skin.sweepDeferred = true;
        try {
            recordStaticDeck(c, w, h, now);
        } finally {
            skin.sweepDeferred = false;
        }
    }

    private void recordStaticDeck(Canvas c, int w, int h, long now) {
        pDeck.setColor(theme.deckBg);
        c.drawRect(0, 0, w, h, pDeck);
        deckFx.drawBackdrop(c, keyAreaRect.left, keyAreaRect.top, keyAreaRect.right, h, theme, neonFactor, now);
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
        drawOneHandHandle(c, radius); // A2
    }

    private void drawToolbarStrip(Canvas c, int w, long now, float dt, boolean staticIdleOnly) {
        if (!staticIdleOnly) {
            pDeck.setColor(theme.deckBg);
            c.drawRect(0, 0, w, toolbarRect.bottom, pDeck);
        }
        pFill.setColor(theme.toolbarBg);
        c.drawRect(toolbarRect, pFill);
        // ── A1: transparent-glass top bar — frosted upper sheen + bright top hairline ──
        if (theme.barGlass) {
            pFill.setColor(RedlineTheme.withAlpha(theme.isLight ? 0xFFFFFFFF : theme.primaryText, theme.isLight ? 70 : 14));
            c.drawRect(toolbarRect.left, toolbarRect.top, toolbarRect.right, toolbarRect.centerY(), pFill);
            pFill.setColor(RedlineTheme.withAlpha(theme.primaryText, theme.isLight ? 60 : 46));
            c.drawRect(toolbarRect.left, toolbarRect.top, toolbarRect.right, toolbarRect.top + Math.max(1f, dp), pFill);
        }
        // ── end A1 ──

        if (neonFactor > 0.05f && horizonBleedShader != null) {
            pFill.setShader(horizonBleedShader);
            c.drawRect(0, 0, w, 18f * dp, pFill);
            pFill.setShader(null);
        }

        // OMEGA precision laser cadence rail + status LEDs
        deckFx.drawCadenceRail(c, toolbarRect, theme, neonFactor, !staticIdleOnly && voiceListening, incognito);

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

        boolean sweepOn = animatorsEnabled() && skin.animates() && now - lastTouchMs < SWEEP_REST_MS;
        skin.sweepAwake = sweepOn;
        // O(1)/frame shader matrix update inside KeySkin
        skin.beginFrame(now, w);
        // ── A3: motion ──
        motion.beginFrame(dt, panelMode.ordinal(), PanelMode.NONE.ordinal());
        skin.fxAltColor = theme.accentSecondary;
        skin.fxPrimaryColor = theme.accentPrimary;
        skin.fxCoreColor = theme.neonCore;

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

            if (motion.isAnimating()) needsNextFrame = true; // ── A3: motion ── toolbar stagger in every panel
            if (panelMode == PanelMode.EDITING) {
                if (needsNextFrame) postInvalidateOnAnimation();
                return;
            }
            if (panelMode == PanelMode.ULTRON_MENU) {
                motion.beginPanelContent(c); // ── A3: motion ──
                drawUltronMenu(c, now);
                motion.endPanelContent(c, keyAreaRect, theme.deckBg);
                if (motion.isAnimating()) needsNextFrame = true;
                if (needsNextFrame || (animOn && deckFx.animatesBackdrop())) postInvalidateOnAnimation();
                return;
            }
            motion.beginPanelContent(c); // ── A3: motion ──
            boolean panelLive = drawPanel(c, dt);
            motion.endPanelContent(c, keyAreaRect, theme.deckBg);
            if (motion.isAnimating()) needsNextFrame = true;
            if (panelLive || needsNextFrame) {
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

        // Step OMEGA reactive shockwaves, micro-sparks & kinetic cadence rail
        if (animOn) {
            deckFx.step(dt);
        } else {
            deckFx.clearTransients();
        }
        boolean hasDeckTransients = animOn && deckFx.hasActiveTransients();
        if (hasDeckTransients) {
            needsNextFrame = true;
        }

        float radius = keyRadiusDp * dp;

        // 1. Static idle-deck cache fast path OR full draw fallback
        boolean usedCache = canUseStaticDeckCache() && drawCachedStaticDeck(c, w, h, now);
        if (usedCache) {
            // Overdraw toolbar only when live dynamic toolbar content is active
            boolean liveDevPress = devBarVisible && pressedKey != null && isDevBarKey(pressedKey);
            if (voiceListening || transientBanner != null || liveDevPress) {
                drawToolbarStrip(c, w, now, dt, false);
            } else if (hasDeckTransients) {
                // O(1) live cadence rail refresh without rebuilding toolbar or RenderNode
                deckFx.drawCadenceRail(c, toolbarRect, theme, neonFactor, false, incognito);
            }

            if (skin.sweepVisible()) drawSweepOverlay(c, radius);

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
            if (hasDeckTransients) {
                c.save();
                c.clipRect(keyAreaRect.left, keyAreaRect.top, keyAreaRect.right, h);
                deckFx.drawReactiveUnderlay(c, neonFactor * 0.72f);
                c.restore();
            }
        } else {
            pDeck.setColor(theme.deckBg);
            c.drawRect(0, 0, w, h, pDeck);
            deckFx.drawBackdrop(c, keyAreaRect.left, keyAreaRect.top, keyAreaRect.right, h, theme, neonFactor, now);
            if (hasDeckTransients) {
                c.save();
                c.clipRect(keyAreaRect.left, keyAreaRect.top, keyAreaRect.right, h);
                deckFx.drawReactiveUnderlay(c, neonFactor);
                c.restore();
            }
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
            drawOneHandHandle(c, radius); // A2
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

        if (hasDeckTransients) {
            c.save();
            c.clipRect(keyAreaRect.left, keyAreaRect.top, keyAreaRect.right, h);
            deckFx.drawSparksOverlay(c, neonFactor);
            c.restore();
        }
        // ── A3: motion ── impacts, embers, swipe afterimage, combo heat, word fly-up, panel-return veil
        if (motion.drawKeyboardOverlays(c, theme, keyAreaRect, toolbarRect, neonFactor)) needsNextFrame = true;

        if ((hasActiveKey && (skin.pressFx == KeySkin.FX_GLITCH || skin.pressFx == KeySkin.FX_ARC_BOLT
                        || skin.pressFx == KeySkin.FX_SIGIL))) { // ── A3: motion ── ambient backdrop moved to fps-capped tick below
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
        // ── A3: motion ── preview pop-out ghost + frame-rate-capped ambient backdrop tick
        if (motion.drawPreviewGhost(c, theme)) needsNextFrame = true;
        removeCallbacks(ambientTick);
        if (!needsNextFrame && animOn && deckFx.animatesBackdrop()) {
            long ambientDelay = deckFx.ambientFrameDelayMs();
            if (ambientDelay <= 0L) needsNextFrame = true;
            else postOnAnimationDelayed(ambientTick, ambientDelay);
        } else if (!needsNextFrame && sweepOn) {
            // Sleep through the gap between beams instead of redrawing an unchanged deck
            postOnAnimationDelayed(ambientTick, Math.max(SWEEP_FRAME_MS, skin.nextSweepWakeMs(now)));
        }

        if (studioEdit) drawStudioOverlay(c); // KEYSTUDIO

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

    /** Vector mic in the theme colour; the emoji glyph rendered tiny, grey and different on every phone. */
    private void drawMicIcon(Canvas c, RectF r, int color) {
        float u = Math.min(r.width(), r.height()) / 24f;
        float cx = r.centerX(), cy = r.centerY();
        pFill.setColor(color);
        c.drawRoundRect(cx - 3.2f * u, cy - 8.5f * u, cx + 3.2f * u, cy + 2.5f * u, 3.2f * u, 3.2f * u, pFill);
        pStroke.setColor(color);
        pStroke.setStrokeWidth(1.9f * u);
        c.drawArc(cx - 6f * u, cy - 6.5f * u, cx + 6f * u, cy + 5.5f * u, 0f, 180f, false, pStroke);
        c.drawLine(cx, cy + 5.5f * u, cx, cy + 8.5f * u, pStroke);
        c.drawLine(cx - 3.4f * u, cy + 8.5f * u, cx + 3.4f * u, cy + 8.5f * u, pStroke);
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
                pFill.setColor((i % 2 == 0) ? theme.accentPrimary : theme.barAccent);
                c.drawRoundRect(bx, cy - bh / 2f, bx + barW, cy + bh / 2f, 2f * dp, 2f * dp, pFill);
            }

            // Streaming partial transcript or status (exact Paint.breakText() tail clipping)
            float txtLeft = waveLeft + voiceBars.length * (barW + gap) + 10f * dp;
            float txtRight = toolbarRect.right - 6f * dp;
            if (txtRight > txtLeft + 16f * dp) {
                String msg = !voicePartialText.isEmpty() ? voicePartialText : voiceStatusText;
                pSmall.setTextAlign(Paint.Align.LEFT);
                pSmall.setColor(!voicePartialText.isEmpty() ? theme.primaryText : theme.barAccent);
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
                drawNeonOutline(c, bannerRect, r, theme.barAccent, 0.55f);
            }
            pStroke.setColor(theme.barAccent);
            pStroke.setStrokeWidth(1.1f * dp);
            c.drawRoundRect(bannerRect, r, r, pStroke);
            pSmall.setColor(theme.barAccent);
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
        boolean tbStagger = !staticIdleOnly && motion.toolbarAnimating(); // ── A3: motion ──
        for (int i = 0; i < toolbarBtnCount; i++) {
            ToolbarBtn b = toolbarButtons.get(i);
            if (tbStagger) {
                c.save();
                c.translate(0f, motion.toolbarOffsetY(i));
            }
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
                int glowCol = isVoiceBtn ? theme.barAccent : theme.accentPrimary;
                float glowStr = b.active ? 0.85f : 0.40f;
                if (useCutCorners) {
                    drawNeonPathOutline(c, keyOutline, glowCol, glowStr);
                } else {
                    drawNeonOutline(c, b.rect, r, glowCol, glowStr);
                }
            }
            pStroke.setColor(b.active ? theme.accentPrimary : (isVoiceBtn ? theme.barAccent : theme.keyBorder));
            pStroke.setStrokeWidth(1f * dp);
            if (!flat) {
                if (useCutCorners) c.drawPath(keyOutline, pStroke);
                else c.drawRoundRect(b.rect, r, r, pStroke);
            }

            boolean edit = "EDITING".equals(b.id);
            pSmall.setColor(b.active && !edit ? theme.accentPrimary
                    : (isVoiceBtn ? theme.barAccent : theme.barText));
            pSmall.setTextSize(b.fittedTextSize);
            boolean scriptBtn = "SCRIPT".equals(b.id);
            Typeface prevFace = pSmall.getTypeface();
            if (scriptBtn) pSmall.setTypeface(faceFor(b.label, prevFace));
            if (isVoiceBtn) drawMicIcon(c, b.rect, pSmall.getColor());
            else c.drawText(b.label, b.rect.centerX(), b.rect.centerY() + b.baselineOffset, pSmall);
            if (scriptBtn) pSmall.setTypeface(prevFace);

            if (edit && textEditingShortcut.isFocused()) {
                pStroke.setColor(theme.accentPrimary);
                pStroke.setStrokeWidth(1.5f * dp);
                if (useCutCorners) c.drawPath(keyOutline, pStroke);
                else c.drawRoundRect(b.rect, r, r, pStroke);
            }
            if (tbStagger) { // ── A3: motion ──
                c.restore();
                motion.drawVeil(c, b.rect, theme.toolbarBg, motion.toolbarVeilAlpha(i));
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
                    drawNeonOutline(c, k.drawRect, r, theme.barAccent, 0.9f);
                }
                pStroke.setColor(active ? theme.barAccent : theme.keyBorder);
                pStroke.setStrokeWidth(active ? 1.4f * dp : 1f * dp);
                c.drawRoundRect(k.drawRect, r, r, pStroke);

                // ◈ held CTRL / ALT: a lit LED in the key's top-left corner (clear of top-right alt hint)
                if (ctrlOrAltHeld) {
                    pFill.setColor(theme.barAccent);
                    c.drawCircle(k.drawRect.left + 4.5f * dp, k.drawRect.top + 4.5f * dp, 1.8f * dp, pFill);
                }

                // Swipe-up / long-press alt action hint in top-right corner of DevBar key
                boolean hasDevAlt = k.altText != null && !k.altText.isEmpty() && k.drawRect.height() >= 22f * dp;
                if (hasDevAlt) {
                    boolean altHighlight = (k.code == KeySpec.CODE_CTRL && altActive)
                            || (!staticIdleOnly && k == pressedKey && swipeUpTriggered);
                    pHint.setColor(altHighlight ? theme.barAccent : theme.hintText);
                    pHint.setTextSize((k.altText.length() > 3 ? 6.4f : 7.2f) * dp);
                    c.drawText(k.altText, k.drawRect.right - 2.5f * dp, k.drawRect.top + 8.5f * dp, pHint);
                }

                float tx = k.drawRect.centerX();
                float ty = k.drawRect.centerY() + m.lowerBaselineOffset + (hasDevAlt ? 2.5f * dp : 0f);
                pSmall.setTextSize(m.lowerTextSize);

                // GPU-native translucent halo pass (zero setShadowLayer software Gaussian blur!)
                if (glow) {
                    int haloColor = active ? theme.barAccent : theme.accentPrimary;
                    pSmall.setStyle(Paint.Style.STROKE);
                    pSmall.setStrokeWidth((active ? 2.6f : 1.8f) * dp);
                    pSmall.setColor(RedlineTheme.withAlpha(haloColor, Math.round((active ? 105 : 58) * neonFactor)));
                    c.drawText(k.label, tx, ty, pSmall);
                    pSmall.setStyle(Paint.Style.FILL);
                }

                pSmall.setColor(active ? theme.barAccent : theme.primaryText);
                c.drawText(k.label, tx, ty, pSmall);
            }
            pSmall.setTypeface(uiTypeface);
            return;
        }

        pText.setTypeface(keyTypeface);
        boolean sgMotion = !staticIdleOnly && motion.suggestionsAnimating(); // ── A3: motion ──
        for (int i = 0; i < suggestionChipCount; i++) {
            SuggestionChip chip = suggestionChips.get(i);
            if (sgMotion) {
                c.save();
                c.translate(0f, motion.suggestionOffsetY(i));
            }
            pFill.setColor(theme.chipBg);
            c.drawRoundRect(chip.rect, r, r, pFill);

            int rim = chip.isQuickPaste ? theme.barAccent : (i == 0 ? theme.accentPrimary : theme.keyBorder);
            if ((i == 0 || chip.isQuickPaste) && neonFactor > 0.1f) {
                drawNeonOutline(c, chip.rect, r, rim, 0.45f);
            }
            pStroke.setColor(rim);
            pStroke.setStrokeWidth(1f * dp);
            c.drawRoundRect(chip.rect, r, r, pStroke);

            pText.setColor(chip.isQuickPaste ? theme.barAccent : theme.barText);
            pText.setTextSize(chip.fittedTextSize);
            c.save();
            c.clipRect(chip.rect.left + 2f * dp, chip.rect.top, chip.rect.right - 2f * dp, chip.rect.bottom);
            c.drawText(chip.displayLabel, chip.rect.centerX(), chip.rect.centerY() + chip.baselineOffset, pText);
            c.restore();
            if (sgMotion) { // ── A3: motion ──
                c.restore();
                motion.drawVeil(c, chip.rect, theme.toolbarBg, motion.suggestionVeilAlpha(i));
            }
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

        // Action key machined top specular edge & neon presence
        if (isAction && !isPressed && keyFace.width() > 14f * dp) {
            float ins = Math.min(keyFace.width() * 0.22f, 8f * dp);
            pFill.setColor(RedlineTheme.withAlpha(0xFFFFFFFF, theme.isLight ? 90 : 72));
            c.drawRect(keyFace.left + ins, keyFace.top + 0.8f * dp,
                    keyFace.right - ins, keyFace.top + 2.0f * dp, pFill);
        }

        // Caps lock dual-segment plasma bar
        if (isCapsLock) {
            pFill.setColor(theme.accentSecondary);
            float bw = keyFace.width() * 0.46f;
            float cx = keyFace.centerX();
            c.drawRect(cx - bw / 2f, keyFace.bottom - 5.5f * dp,
                    cx + bw / 2f, keyFace.bottom - 3.5f * dp, pFill);
            pFill.setColor(theme.neonCore);
            c.drawRect(cx - bw * 0.22f, keyFace.bottom - 5.5f * dp,
                    cx + bw * 0.22f, keyFace.bottom - 3.5f * dp, pFill);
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
                int effScr = effectiveScript();
                if (effScr == KeyboardLayouts.SCRIPT_ENOCHIAN) {
                    display = "ENOCHIAN";
                    dynamicLabel = true;
                } else if (effScr == KeyboardLayouts.SCRIPT_RLYEH) {
                    display = "R'LYEHIAN";
                    dynamicLabel = true;
                } else {
                    display = "SPACE";
                }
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
        float prog = animOn ? Math.max(0f, Math.min(1f, (now - pressedKeyDownMs) / 85f)) : 1f;
        float inv = 1f - prog;
        // Subtle spring overshoot curve (bounded cleanly to <= 1.045x peak)
        float ease = 1f - inv * inv * inv;
        float overshoot = (prog < 1f) ? (1.7f * prog * inv * inv) : 0f;
        float scale = 0.84f + 0.16f * ease + 0.09f * overshoot;
        float lift = (1f - ease) * 5.5f * dp;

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
        if (motion.previewSpring && animOn) { // ── A3: motion ── spring pop-in (k=900, c=42)
            long elapsed = now - pressedKeyDownMs;
            float ps = motion.previewScale(elapsed);
            prog = motion.previewSettled(elapsed) ? 1f : 0f;
            if (prog < 1f) c.scale(ps, ps, previewRect.centerX(), previewRect.bottom);
        } else if (prog < 1f) {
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
        // Subtle top glass meniscus highlight inside preview capsule
        float specIns = Math.min(previewRect.width() * 0.2f, 8f * dp);
        pFill.setColor(RedlineTheme.withAlpha(theme.isLight ? 0xFFFFFFFF : theme.neonCore, theme.isLight ? 95 : 44)); // A1: theme-tinted gloss
        c.drawRect(previewRect.left + specIns, previewRect.top + 1.4f * dp,
                previewRect.right - specIns, previewRect.top + 2.8f * dp, pFill);
        pStroke.setColor(rim);
        pStroke.setStrokeWidth(1.8f * dp);
        c.drawRoundRect(previewRect, rad, rad, pStroke);
        // Precision inner bottom laser accent bar
        float barW = previewRect.width() * 0.36f;
        pFill.setColor(RedlineTheme.withAlpha(rim, 185));
        c.drawRect(previewRect.centerX() - barW * 0.5f, previewRect.bottom - 2.6f * dp,
                previewRect.centerX() + barW * 0.5f, previewRect.bottom - 1.2f * dp, pFill);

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
        motion.notePreview(previewRect, rad, text, rim, pText.getTypeface(), pText.getTextSize()); // ── A3: motion ──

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
        // Specular glass top edge
        float stripSpec = Math.min(popupStripRect.width() * 0.12f, 10f * dp);
        pFill.setColor(RedlineTheme.withAlpha(theme.isLight ? 0xFFFFFFFF : theme.neonCore, theme.isLight ? 90 : 38)); // A1: theme-tinted gloss
        c.drawRect(popupStripRect.left + stripSpec, popupStripRect.top + 1.2f * dp,
                popupStripRect.right - stripSpec, popupStripRect.top + 2.4f * dp, pFill);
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
                pFill.setColor(theme.neonCore);
                float pipW = Math.min(popupCellRect.width() * 0.42f, 12f * dp);
                c.drawRect(popupCellRect.centerX() - pipW * 0.5f, popupCellRect.bottom - 2.2f * dp,
                        popupCellRect.centerX() + pipW * 0.5f, popupCellRect.bottom - 0.8f * dp, pFill);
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

    private void drawUltronMenu(Canvas c, long now) {
        pFill.setColor(theme.deckBg);
        c.drawRect(keyAreaRect, pFill);
        deckFx.drawBackdrop(c, keyAreaRect.left, keyAreaRect.top, keyAreaRect.right, keyAreaRect.bottom,
                theme, neonFactor, now);

        if (ultronTabRects[0].isEmpty()) return;

        for (int i = 0; i < ultronTabRects.length; i++) {
            boolean active = (i == ultronMenuTab);
            RectF tr = ultronTabRects[i];
            setCutCorners(tr, 6f * dp);
            int tabBg = active ? theme.keyPressedBg : theme.keyBg;
            pFill.setColor(tabBg);
            c.drawPath(keyOutline, pFill);
            if (active) {
                // Glowing slab + hot underline laser
                pFill.setColor(RedlineTheme.withAlpha(theme.accentPrimary, 34));
                c.drawPath(keyOutline, pFill);
                drawNeonPathOutline(c, keyOutline, theme.accentPrimary, 0.9f);
            }
            pStroke.setColor(active ? theme.accentPrimary : RedlineTheme.withAlpha(theme.accentPrimary, 70));
            pStroke.setStrokeWidth((active ? 1.6f : 1f) * dp);
            c.drawPath(keyOutline, pStroke);
            if (active) {
                pFill.setColor(theme.accentPrimary);
                c.drawRect(tr.left + 8f * dp, tr.bottom - 3f * dp, tr.right - 10f * dp, tr.bottom - 1f * dp, pFill);
                pFill.setColor(theme.neonCore);
                c.drawRect(tr.left + 14f * dp, tr.bottom - 2.4f * dp, tr.right - 16f * dp, tr.bottom - 1.6f * dp, pFill);
            }

            pText.setTextAlign(Paint.Align.CENTER);
            pText.setTypeface(ULTRON_MONO_BOLD);
            pText.setColor(RedlineTheme.ensureContrast(active ? theme.primaryText : theme.hintText, tabBg, 4.5));
            pText.setTextSize(11.5f * dp);
            drawFittedLabel(c, ULTRON_TAB_TITLES[i], tr, pText);
        }

        if (ultronMenuTab == 0) {
            for (int i = 0; i < AxiomEngine.COUNT_COMMANDS; i++) {
                drawUltronCard(c, ultronMenuRects[i], AXIOM_ICONS[i], AXIOM_NAMES[i], AXIOM_SUBS[i],
                        i == AxiomEngine.FORGE ? theme.accentPrimary : ULTRON_TOOL_ACCENTS[i % 5], false,
                        i == AxiomEngine.FORGE);
            }
        } else if (ultronMenuTab == 1) {
            for (int i = 0; i < 6; i++) {
                String sub = (i == 4 && devBarVisible) ? ULTRON_DEV_ON_SUB : ULTRON_TOOL_SUBS[i];
                drawUltronCard(c, ultronMenuRects[i], ULTRON_TOOL_ICONS[i], ULTRON_TOOL_NAMES[i], sub,
                        ULTRON_TOOL_ACCENTS[i], false, i == 4 && devBarVisible);
            }
        } else if (ultronMenuTab == 2) {
            String sndLabel = (soundEngine != null) ? soundEngine.getProfileLabel() : "SITH";
            if (!sndLabel.equals(cachedSoundName)) {
                cachedSoundName = sndLabel;
                cachedSoundName2 = "SOUND: " + sndLabel;
            }
            drawUltronCard(c, ultronMenuRects[0], ULTRON_FX_ICONS[0], cachedSoundName2, ULTRON_FX_SUBS[0],
                    ULTRON_FX_ACCENTS[0], false, !"Mute".equalsIgnoreCase(sndLabel));
            drawUltronCard(c, ultronMenuRects[1], ULTRON_FX_ICONS[1], swipeTypingEnabled ? "SWIPE: ON" : "SWIPE: OFF",
                    ULTRON_FX_SUBS[1], ULTRON_FX_ACCENTS[1], false, swipeTypingEnabled);
            drawUltronCard(c, ultronMenuRects[2], ULTRON_FX_ICONS[2], "HAPTICS", ULTRON_FX_SUBS[2],
                    ULTRON_FX_ACCENTS[2], false, false);
            drawUltronCard(c, ultronMenuRects[3], ULTRON_FX_ICONS[3], "BACK TO KEYS", ULTRON_FX_SUBS[3],
                    ULTRON_FX_ACCENTS[3], false, false);
        } else {
            drawTunePanel(c);
        }

        // Press flash: a short accent bloom over whatever was just tapped
        if (ultronFlashAt > 0L && !ultronFlashRect.isEmpty()) {
            float f = (now - ultronFlashAt) / 240f;
            if (f >= 1f || !animatorsEnabled()) {
                ultronFlashAt = 0L;
            } else {
                float a = (1f - f) * (1f - f);
                setCutCorners(ultronFlashRect, 6f * dp);
                pFill.setColor(RedlineTheme.withAlpha(theme.neonCore, Math.round(70 * a)));
                c.drawPath(keyOutline, pFill);
                pStroke.setColor(RedlineTheme.withAlpha(theme.neonCore, Math.round(230 * a)));
                pStroke.setStrokeWidth(2f * dp);
                c.drawPath(keyOutline, pStroke);
                postInvalidateOnAnimation();
            }
        }
    }

    private void drawUltronCard(Canvas c, RectF rect, String title, String sub, int rawAccent, boolean hero) {
        drawUltronCard(c, rect, null, title, sub, rawAccent, hero, hero);
    }

    /**
     * Bold ULTRON card: chamfered slab, accent hairline, icon medallion, left-aligned caps title + sub.
     * Active cards glow and get a filled medallion; hero cards get reticles and a launch pill.
     */
    private void drawUltronCard(Canvas c, RectF rect, String icon, String title, String sub, int rawAccent,
                                boolean hero, boolean active) {
        if (rect.isEmpty()) return;
        int cardBg = (hero || active) ? theme.keyPressedBg : theme.keyBg;
        int accent = RedlineTheme.ensureContrast(rawAccent, cardBg, 4.5);

        setCutCorners(rect, (hero ? 10f : 6f) * dp);
        pFill.setColor(cardBg);
        c.drawPath(keyOutline, pFill);
        // Accent wash + top sheen
        pFill.setColor(RedlineTheme.withAlpha(accent, active ? 30 : 12));
        c.drawPath(keyOutline, pFill);
        pFill.setColor(RedlineTheme.withAlpha(0xFFFFFFFF, theme.isLight ? 70 : (hero ? 30 : 18)));
        c.drawRect(rect.left + 2f * dp, rect.top + 1f * dp,
                rect.right - (hero ? 12f : 8f) * dp, rect.top + 2.2f * dp, pFill);

        if ((hero || active) && neonFactor > 0.1f) {
            drawNeonPathOutline(c, keyOutline, accent, hero ? 0.85f : 0.7f);
        }
        pStroke.setColor((hero || active) ? accent : RedlineTheme.withAlpha(accent, 110));
        pStroke.setStrokeWidth(((hero || active) ? 1.6f : 1.1f) * dp);
        c.drawPath(keyOutline, pStroke);
        // Hot accent tick top-left
        pFill.setColor(accent);
        c.drawRect(rect.left, rect.top, rect.left + Math.min(rect.width() * 0.3f, (hero ? 48f : 22f) * dp),
                rect.top + 2f * dp, pFill);

        if (hero && rect.height() >= 34f * dp) {
            deckFx.drawCornerReticles(c, rect.left + 4f * dp, rect.top + 4f * dp,
                    rect.right - 9f * dp, rect.bottom - 4f * dp,
                    RedlineTheme.withAlpha(accent, 145), 6f * dp);
        }

        // Compact vertical layout for narrow cards (e.g. 4-column AXIOM command tiles)
        if (!hero && rect.width() < 124f * dp) {
            float cPad = 5f * dp;
            float avail = Math.max(10f * dp, rect.width() - cPad * 2f);
            float cx = rect.centerX();
            boolean showSub = sub != null && !sub.isEmpty() && rect.height() >= 42f * dp;
            if (icon != null && rect.height() >= 34f * dp) {
                pText.setTextAlign(Paint.Align.CENTER);
                pText.setTypeface(ULTRON_MONO_BOLD);
                pText.setColor(accent);
                float isz = Math.min(13.5f * dp, rect.height() * 0.25f);
                pText.setTextSize(isz);
                float iconY = rect.top + rect.height() * (showSub ? 0.26f : 0.34f) - (pText.descent() + pText.ascent()) * 0.5f;
                c.drawText(icon, cx, iconY, pText);
            }
            pText.setTextAlign(Paint.Align.CENTER);
            pText.setTypeface(ULTRON_MONO_BOLD);
            pText.setColor(RedlineTheme.ensureContrast(active ? accent : theme.primaryText, cardBg, 4.5));
            float ts = Math.min(11.5f * dp, rect.height() * 0.25f);
            pText.setTextSize(ts);
            float mw = pText.measureText(title);
            if (mw > avail) pText.setTextSize(ts * avail / mw);
            float titleY = rect.top + rect.height() * (showSub ? 0.56f : 0.68f) - (pText.descent() + pText.ascent()) * 0.5f;
            c.drawText(title, cx, titleY, pText);
            if (showSub) {
                pSmall.setTextAlign(Paint.Align.CENTER);
                pSmall.setColor(RedlineTheme.ensureContrast(theme.hintText, cardBg, 4.5));
                float ss = Math.min(8.5f * dp, rect.height() * 0.17f);
                pSmall.setTextSize(ss);
                float sw = pSmall.measureText(sub);
                if (sw > avail) pSmall.setTextSize(ss * avail / sw);
                float subY = rect.top + rect.height() * 0.82f - (pSmall.descent() + pSmall.ascent()) * 0.5f;
                c.drawText(sub, cx, subY, pSmall);
                pSmall.setTextSize(ss);
            }
            return;
        }

        float padX = (hero ? 14f : 8f) * dp;
        float textLeft = rect.left + padX;
        float textRight = rect.right - padX;

        // Icon medallion
        if (icon != null && rect.height() >= 26f * dp && rect.width() >= 124f * dp) {
            float mr = Math.min(rect.height() * (hero ? 0.24f : 0.3f), (hero ? 22f : 14f) * dp);
            float mcx = rect.left + padX + mr;
            float mcy = rect.centerY();
            pFill.setColor(active ? accent : RedlineTheme.withAlpha(accent, 40));
            c.drawCircle(mcx, mcy, mr, pFill);
            pStroke.setColor(accent);
            pStroke.setStrokeWidth(1.3f * dp);
            c.drawCircle(mcx, mcy, mr, pStroke);
            pText.setTextAlign(Paint.Align.CENTER);
            pText.setTypeface(ULTRON_MONO_BOLD);
            pText.setColor(active ? RedlineTheme.ensureContrast(cardBg, accent, 4.5) : accent);
            pText.setTextSize(mr * (icon.length() > 1 && icon.charAt(1) != '︎' ? 0.8f : 1.05f));
            c.drawText(icon, mcx, mcy - (pText.descent() + pText.ascent()) * 0.5f, pText);
            textLeft = mcx + mr + (hero ? 12f : 8f) * dp;
        }

        // Launch pill on hero cards
        if (hero && rect.width() >= 220f * dp && rect.height() >= 48f * dp) {
            float pw = 72f * dp, ph = 26f * dp;
            tmpRect.set(rect.right - padX - pw, rect.centerY() - ph / 2f, rect.right - padX, rect.centerY() + ph / 2f);
            pFill.setColor(accent);
            c.drawRoundRect(tmpRect, ph / 2f, ph / 2f, pFill);
            pSmall.setTextAlign(Paint.Align.CENTER);
            pSmall.setColor(RedlineTheme.ensureContrast(theme.actionKeyText, accent, 4.5));
            pSmall.setTextSize(11f * dp);
            drawCenteredText(c, "▶ PLAY", tmpRect, pSmall);
            textRight = tmpRect.left - 10f * dp;
        }

        float avail = Math.max(10f * dp, textRight - textLeft);
        boolean showSub = sub != null && !sub.isEmpty() && rect.height() >= 30f * dp;
        pText.setTextAlign(Paint.Align.LEFT);
        pText.setTypeface(ULTRON_MONO_BOLD);
        pText.setColor(RedlineTheme.ensureContrast(active || hero ? accent : theme.primaryText, cardBg, 4.5));
        float ts = Math.min((hero ? 20f : 12.5f) * dp, rect.height() * 0.42f);
        pText.setTextSize(ts);
        float mw = pText.measureText(title);
        if (mw > avail) pText.setTextSize(ts * avail / mw);
        float titleY = showSub ? rect.centerY() - 2f * dp : rect.centerY() - (pText.descent() + pText.ascent()) * 0.5f;
        c.drawText(title, textLeft, titleY, pText);

        if (showSub) {
            pSmall.setTextAlign(Paint.Align.LEFT);
            pSmall.setColor(RedlineTheme.ensureContrast(theme.hintText, cardBg, 4.5));
            float ss = (hero ? 10.5f : 9.5f) * dp;
            pSmall.setTextSize(ss);
            float sw = pSmall.measureText(sub);
            if (sw > avail) pSmall.setTextSize(ss * avail / sw);
            c.drawText(sub, textLeft, rect.centerY() + 2f * dp - pSmall.ascent(), pSmall);
            pSmall.setTextSize(ss);
        }
        pText.setTextAlign(Paint.Align.CENTER);
        pSmall.setTextAlign(Paint.Align.CENTER);
    }

    /** TUNE tab: quick theme swatches, key height stepper, animation toggles, full-settings shortcut. */
    private void drawTunePanel(Canvas c) {
        RedlineTheme[] all = RedlineTheme.ALL;
        int themes = Math.min(TUNE_MAX_THEMES, all.length);
        for (int i = 0; i < themes; i++) {
            RectF r = tuneThemeRects[i];
            if (r.isEmpty()) continue;
            RedlineTheme th = all[i];
            boolean on = th.id.equals(theme.id);
            setCutCorners(r, 5f * dp);
            pFill.setColor(th.deckBg);
            c.drawPath(keyOutline, pFill);
            // mini key + accent bar preview
            float inset = Math.min(r.width(), r.height()) * 0.2f;
            tmpRect.set(r.left + inset, r.top + inset, r.right - inset, r.bottom - inset * 1.6f);
            pFill.setColor(th.keyBg);
            c.drawRoundRect(tmpRect, 3f * dp, 3f * dp, pFill);
            pFill.setColor(th.accentPrimary);
            c.drawRect(r.left + inset, r.bottom - inset * 1.2f, r.right - inset, r.bottom - inset * 0.7f, pFill);
            pFill.setColor(th.accentSecondary);
            c.drawCircle(tmpRect.centerX(), tmpRect.centerY(), Math.min(tmpRect.width(), tmpRect.height()) * 0.18f, pFill);
            if (on) drawNeonPathOutline(c, keyOutline, theme.accentPrimary, 1f);
            pStroke.setColor(on ? theme.accentPrimary : th.keyBorder);
            pStroke.setStrokeWidth((on ? 2f : 1f) * dp);
            c.drawPath(keyOutline, pStroke);
        }

        int pct = prefsRef != null ? Math.max(32, Math.min(72, prefsRef.getKeyHeightDp())) : 46;
        drawTuneButton(c, tuneMinusRect, "−", false);
        drawTuneButton(c, tunePlusRect, "+", false);
        if (!tuneValueRect.isEmpty()) {
            setCutCorners(tuneValueRect, 5f * dp);
            pFill.setColor(theme.keyBg);
            c.drawPath(keyOutline, pFill);
            pStroke.setColor(RedlineTheme.withAlpha(theme.accentPrimary, 110));
            pStroke.setStrokeWidth(dp);
            c.drawPath(keyOutline, pStroke);
            // fill gauge
            float f = (pct - 32) / 40f;
            pFill.setColor(RedlineTheme.withAlpha(theme.accentPrimary, 60));
            c.drawRect(tuneValueRect.left + 2f * dp, tuneValueRect.bottom - 4f * dp,
                    tuneValueRect.left + 2f * dp + (tuneValueRect.width() - 4f * dp) * f, tuneValueRect.bottom - 2f * dp, pFill);
            pSmall.setTextAlign(Paint.Align.CENTER);
            pSmall.setColor(RedlineTheme.ensureContrast(theme.hintText, theme.keyBg, 4.5));
            pSmall.setTextSize(8.5f * dp);
            c.drawText("KEY HEIGHT", tuneValueRect.centerX(), tuneValueRect.top + 11f * dp, pSmall);
            pText.setTextAlign(Paint.Align.CENTER);
            pText.setTypeface(ULTRON_MONO_BOLD);
            pText.setColor(RedlineTheme.ensureContrast(theme.primaryText, theme.keyBg, 4.5));
            pText.setTextSize(Math.min(15f * dp, tuneValueRect.height() * 0.4f));
            c.drawText(TUNE_HEIGHT_LABELS[pct - 32], tuneValueRect.centerX(),
                    tuneValueRect.centerY() + 4f * dp - (pText.descent() + pText.ascent()) * 0.5f, pText);
        }
        drawTuneButton(c, tuneSettingsRect, "⚙︎ ALL SETTINGS", true);

        for (int i = 0; i < 4; i++) {
            boolean on = false;
            if (prefsRef != null) {
                switch (i) {
                    case 0: on = prefsRef.isDeckReactiveFx(); break;
                    case 1: on = prefsRef.isSkinSweep(); break;
                    case 2: on = prefsRef.isCadenceRailEnabled(); break;
                    default: on = prefsRef.isKeyPopupEnabled(); break;
                }
            }
            drawTuneToggle(c, tuneToggleRects[i], TUNE_TOGGLE_LABELS[i], on);
        }
    }

    private void drawTuneButton(Canvas c, RectF r, String label, boolean primary) {
        if (r.isEmpty()) return;
        setCutCorners(r, 5f * dp);
        int bg = primary ? theme.keyPressedBg : theme.specialKeyBg;
        pFill.setColor(bg);
        c.drawPath(keyOutline, pFill);
        if (primary) drawNeonPathOutline(c, keyOutline, theme.accentPrimary, 0.6f);
        pStroke.setColor(primary ? theme.accentPrimary : RedlineTheme.withAlpha(theme.accentPrimary, 110));
        pStroke.setStrokeWidth((primary ? 1.4f : 1f) * dp);
        c.drawPath(keyOutline, pStroke);
        pText.setTextAlign(Paint.Align.CENTER);
        pText.setTypeface(ULTRON_MONO_BOLD);
        pText.setColor(RedlineTheme.ensureContrast(primary ? theme.accentPrimary : theme.primaryText, bg, 4.5));
        pText.setTextSize(Math.min((primary ? 11f : 20f) * dp, r.height() * 0.5f));
        drawFittedLabel(c, label, r, pText);
    }

    private void drawTuneToggle(Canvas c, RectF r, String label, boolean on) {
        if (r.isEmpty()) return;
        setCutCorners(r, 5f * dp);
        int bg = on ? theme.keyPressedBg : theme.keyBg;
        pFill.setColor(bg);
        c.drawPath(keyOutline, pFill);
        if (on) drawNeonPathOutline(c, keyOutline, theme.accentPrimary, 0.7f);
        pStroke.setColor(on ? theme.accentPrimary : RedlineTheme.withAlpha(theme.accentPrimary, 80));
        pStroke.setStrokeWidth((on ? 1.4f : 1f) * dp);
        c.drawPath(keyOutline, pStroke);
        // mini switch
        float sh = Math.min(14f * dp, r.height() * 0.3f), swW = sh * 1.9f;
        float sx = r.centerX() - swW / 2f, sy = r.top + r.height() * 0.3f - sh / 2f;
        tmpRect.set(sx, sy, sx + swW, sy + sh);
        pFill.setColor(on ? theme.accentPrimary : theme.keyBorder);
        c.drawRoundRect(tmpRect, sh / 2f, sh / 2f, pFill);
        pFill.setColor(on ? theme.neonCore : theme.hintText);
        c.drawCircle(on ? tmpRect.right - sh / 2f : tmpRect.left + sh / 2f, tmpRect.centerY(), sh * 0.38f, pFill);
        pSmall.setTextAlign(Paint.Align.CENTER);
        pSmall.setColor(RedlineTheme.ensureContrast(on ? theme.primaryText : theme.hintText, bg, 4.5));
        float ts = 9.5f * dp;
        pSmall.setTextSize(ts);
        float mw = pSmall.measureText(label);
        float avail = r.width() - 6f * dp;
        if (mw > avail) pSmall.setTextSize(ts * avail / mw);
        c.drawText(label, r.centerX(), r.top + r.height() * 0.72f - (pSmall.descent() + pSmall.ascent()) * 0.5f, pSmall);
        pSmall.setTextSize(ts);
    }

    /** Handles a tap on the TUNE tab. Returns true when consumed. */
    private boolean handleTuneTouch(float x, float y) {
        if (prefsRef == null) return false;
        RedlineTheme[] all = RedlineTheme.ALL;
        for (int i = 0; i < Math.min(TUNE_MAX_THEMES, all.length); i++) {
            if (tuneThemeRects[i].contains(x, y)) {
                flashUltron(tuneThemeRects[i]);
                if (listener != null) listener.onHaptic(true);
                prefsRef.setThemeId(all[i].id); // service listener re-themes the deck live
                invalidate();
                return true;
            }
        }
        if (tuneMinusRect.contains(x, y) || tunePlusRect.contains(x, y)) {
            boolean up = tunePlusRect.contains(x, y);
            flashUltron(up ? tunePlusRect : tuneMinusRect);
            int kh = Math.max(32, Math.min(72, prefsRef.getKeyHeightDp() + (up ? 2 : -2)));
            if (listener != null) listener.onHaptic(true);
            prefsRef.setKeyHeightDp(kh);
            invalidate();
            return true;
        }
        if (tuneSettingsRect.contains(x, y)) {
            flashUltron(tuneSettingsRect);
            if (listener != null) {
                listener.onHaptic(true);
                listener.onOpenSettings();
            }
            return true;
        }
        for (int i = 0; i < 4; i++) {
            if (!tuneToggleRects[i].contains(x, y)) continue;
            flashUltron(tuneToggleRects[i]);
            if (listener != null) listener.onHaptic(true);
            switch (i) {
                case 0: prefsRef.setDeckReactiveFx(!prefsRef.isDeckReactiveFx()); break;
                case 1: prefsRef.setSkinSweep(!prefsRef.isSkinSweep()); break;
                case 2: prefsRef.setCadenceRailEnabled(!prefsRef.isCadenceRailEnabled()); break;
                default: prefsRef.setKeyPopupEnabled(!prefsRef.isKeyPopupEnabled()); break;
            }
            if (soundEngine != null) soundEngine.playKey(KeySpec.CODE_ENTER);
            invalidate();
            return true;
        }
        return false;
    }

    private void flashUltron(RectF r) {
        ultronFlashRect.set(r);
        ultronFlashAt = SystemClock.uptimeMillis();
    }

    /** Opens the ULTRON menu straight on the TUNE (quick customise) tab. */
    private void openQuickTune() {
        ultronMenuTab = ULTRON_TAB_TUNE;
        if (panelMode == PanelMode.ULTRON_MENU) {
            layoutUltronMenu();
            invalidate();
        } else {
            openPanel(PanelMode.ULTRON_MENU);
        }
    }

    private void handleUltronMenuTouch(float x, float y) {
        for (int i = 0; i < ultronTabRects.length; i++) {
            if (!ultronTabRects[i].isEmpty() && ultronTabRects[i].contains(x, y)) {
                flashUltron(ultronTabRects[i]);
                ultronMenuTab = i;
                layoutUltronMenu();
                if (listener != null) listener.onHaptic(true);
                if (soundEngine != null) soundEngine.playKey(KeySpec.CODE_SHIFT);
                invalidate();
                return;
            }
        }

        if (ultronMenuTab == ULTRON_TAB_TUNE) {
            handleTuneTouch(x, y);
            return;
        }

        for (int i = 0; i < ultronMenuRects.length; i++) {
            if (!ultronMenuRects[i].isEmpty() && ultronMenuRects[i].contains(x, y)) {
                flashUltron(ultronMenuRects[i]);
                if (ultronMenuTab == 0) {
                    if (i >= AxiomEngine.COUNT_COMMANDS) return;
                    if (listener != null) {
                        listener.onHaptic(true);
                        listener.onAxiomCommand(i);
                    }
                    if (soundEngine != null) soundEngine.playKey(KeySpec.CODE_ENTER);
                    invalidate();
                    return;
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
                        case 5: // KEYSTUDIO editor
                        default:
                            startKeyStudio();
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

        if (action == MotionEvent.ACTION_DOWN) lastTouchMs = e.getEventTime();

        if (studioEdit) return handleStudioTouch(e, action, x, y); // KEYSTUDIO

        // Route touches cleanly when an inline panel is open (zero fall-through to keys underneath!)
        if (panelMode == PanelMode.EDITING) {
            if (action == MotionEvent.ACTION_DOWN && y <= toolbarRect.bottom) {
                handleToolbarTap(x, y);
            }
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

                if (action == MotionEvent.ACTION_DOWN && handleOneHandTap(x, y)) { // A2: one-hand handle
                    return true;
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
                } else if (studioAny && y >= keyAreaRect.top) { // KEYSTUDIO: keys may have moved
                    int p = studioHit(x, y, false);
                    if (p >= 0) {
                        hitRow = p >> 8;
                        hitCol = p & 0xFF;
                        hit = rows.get(hitRow).get(hitCol);
                    }
                } else if (keyRowCount > 0 && keyRowHeight > 0f && y >= keyAreaRect.top) {
                    int r = rowIndexAt(y); // A2: rows have individual heights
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
                    if (animatorsEnabled() && !isDevBarKey(hit) && !hit.drawRect.isEmpty()) {
                        int fxAccent = skin.accentColor != 0 ? skin.accentColor : theme.accentPrimary;
                        boolean strongHit = (hit.code == KeySpec.CODE_ENTER || hit.code == KeySpec.CODE_SPACE);
                        deckFx.onKeyImpact(hit.drawRect.centerX(), hit.drawRect.centerY(),
                                fxAccent, theme.accentSecondary, neonFactor, now, strongHit);
                        motion.onKeyDown(hit.drawRect, now, strongHit); // ── A3: motion ──
                    }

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

                        float minGlideDist = Math.max(14f * dp, approxKeyWidth * 0.42f);
                        float netThresh = approxKeyWidth * 0.48f;
                        if (swipeTotalDist >= minGlideDist
                                && !straightUpBand
                                && (movedToAnotherLetter || netDistSq >= netThresh * netThresh
                                    || absDx >= approxKeyWidth * 0.42f || dy >= approxKeyWidth * 0.46f)) {
                            swipeGlideActive = true;
                            swipeUpTriggered = false;
                            lastSwipePreviewMs = 0L;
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
            if (swipeGlideActive && (swipeCount % 3 == 0) && animatorsEnabled()) {
                deckFx.onSwipeSpark(px, py, theme.accentSecondary, neonFactor);
            }
            if (swipeGlideActive) {
                motion.onSwipePoint(px, py, swipeT[0]); // ── A3: motion ──
                if (listener != null && swipeCount >= 4 && (sampleTimeMs - lastSwipePreviewMs) >= 65L) {
                    lastSwipePreviewMs = sampleTimeMs;
                    listener.onSwipePreview(swipeX, swipeY, swipeCount, approxKeyWidth, swipeShiftSnapshot);
                }
            }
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
                            motion.onWordCommitted(chip.displayLabel, chip.rect, chip.fittedTextSize, keyTypeface); // ── A3: motion ──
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
            case TUNE: openQuickTune(); break;
            case STUDIO: startKeyStudio(); break;
            case AXIOM:
                ultronMenuTab = 0;
                if (panelMode == PanelMode.ULTRON_MENU) { layoutUltronMenu(); invalidate(); } else openPanel(PanelMode.ULTRON_MENU);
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
        if (studioAny && y >= keyAreaRect.top) { // KEYSTUDIO
            int p = studioHit(x, y, false);
            return p >= 0 ? rows.get(p >> 8).get(p & 0xFF) : null;
        }
        if (keyRowCount > 0 && keyRowHeight > 0f && y >= keyAreaRect.top) {
            int r = rowIndexAt(y); // A2: rows have individual heights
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
        return RedlineMotion.animationsAllowed(); // ── A3: motion ── master switch + system animator scale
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
        deckFx.clearTransients();
        motion.clear(); // ── A3: motion ──
        removeCallbacks(ambientTick);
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
            // Rasterise the idle deck once into a GPU texture; otherwise every frame replays all its key paths
            this.node.setUseCompositingLayer(true, null);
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
