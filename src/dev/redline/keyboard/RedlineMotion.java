package dev.redline.keyboard;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Build;

import java.util.List;

/**
 * Redline motion engine (A3): free-floating key-impact effects, swipe afterimage trail, typing-combo heat,
 * spring key-preview pop in/out, panel slide+fade transitions, staggered toolbar entry, suggestion-strip
 * slide/fade and committed-word fly-up.
 *
 * Contract (same as RedlineDeckFx):
 * - Zero per-frame allocations: fixed SoA pools, preallocated Paints / RectF / float buffers, shaders cached
 *   per theme colour and re-positioned with a Matrix.
 * - dt clamped to [0, 50ms]; first step after idle is clamped to one 60Hz frame so effects never "jump".
 * - Durations follow Android's animator duration scale; scale 0 (or the master "Animations" switch off)
 *   disables every effect and {@link #isAnimating()} reports false so the view stops requesting frames.
 * - Colours come only from the active RedlineTheme tokens passed in at draw time.
 *
 * Worst-case bounded work per frame: 16 impacts x <=14 draw ops + 64 embers x 2 + 48 trail segments x 2
 * + heat band 2 + combo text 2 + fly-up 2 + preview ghost 4 + veils <= 16  ~= 450 canvas ops, all O(1) each.
 * Typical typing frame: 1-3 impacts + <=20 embers ~= 30-60 ops.
 */
final class RedlineMotion {

    // ── Settings vocabulary ─────────────────────────────────────────────────────────────────────
    static final String[] IMPACT_FX = {"Off", "Ripple ring", "Ember sparks", "Glitch split", "Sigil flash",
            "Shockwave", "Pop spring", "Ritual (cycle all)", "Slime splash"};
    static final int IM_OFF = 0, IM_RIPPLE = 1, IM_EMBERS = 2, IM_GLITCH = 3, IM_SIGIL = 4, IM_SHOCK = 5,
            IM_POP = 6, IM_RITUAL = 7, IM_SLIME = 8;

    static final String[] FPS_CAPS = {"15 fps (max battery)", "24 fps", "30 fps", "60 fps", "Display rate"};
    private static final int[] FPS_VALUES = {15, 24, 30, 60, 0};

    /** Master "Animations" switch, static so the view's static animatorsEnabled() can see it. */
    static volatile boolean masterOn = true;

    /** True when the master switch is on and Android's animator duration scale is not 0. */
    static boolean animationsAllowed() {
        return masterOn && (Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled());
    }

    // ── Motion tokens: springs are unit-mass (k = stiffness 1/s^2, c = damping 1/s, zeta = c / 2sqrt(k)) ──
    static final float POP_K = 520f, POP_C = 17f;          // zeta 0.37: lively key-cap rebound, ~3 visible rings
    static final float PREVIEW_K = 900f, PREVIEW_C = 42f;  // zeta 0.70: ~4.6% overshoot, settles in ~190ms
    static final float PANEL_K = 340f, PANEL_C = 31f;      // zeta 0.84: ~1% overshoot, settles in ~300ms
    static final float STAGGER_K = 520f, STAGGER_C = 34f;  // zeta 0.75: toolbar icons / suggestion chips
    static final float SIGIL_K = 620f, SIGIL_C = 22f;      // zeta 0.44: sigil snaps open with a bounce

    // Cubic-bezier curves (CSS-style control points)
    static final CubicBezier EASE_OUT_EXPO = new CubicBezier(0.16f, 1f, 0.3f, 1f);
    static final CubicBezier EMPHASIZED = new CubicBezier(0.05f, 0.7f, 0.1f, 1f);
    static final CubicBezier STANDARD = new CubicBezier(0.2f, 0f, 0f, 1f);
    static final CubicBezier EXIT = new CubicBezier(0.3f, 0f, 0.8f, 0.15f);

    private static final float STAGGER_STEP_S = 0.032f;    // per-icon delay
    private static final float PANEL_LIFE_S = 0.42f;
    private static final float PANEL_FADE_S = 0.22f;
    private static final float TOOLBAR_FADE_S = 0.18f;
    private static final float SUGGEST_FADE_S = 0.16f;
    private static final float FLY_LIFE_S = 0.46f;
    private static final float PREVIEW_EXIT_S = 0.12f;

    // ── Configuration ───────────────────────────────────────────────────────────────────────────
    int impactFx = IM_RIPPLE;
    float intensity = 0.8f;
    boolean swipeTrail = true;
    boolean comboHeat = true;
    boolean previewSpring = true;
    boolean panelMotion = true;
    boolean suggestMotion = true;
    private float timeScale = 1f; // 1 / animator duration scale

    private final float dp;
    private int rng = 0x2F6B1D37;
    private int ritualCursor = 0;
    private boolean wasAnimating = false;

    // ── Impact pool (SoA) ───────────────────────────────────────────────────────────────────────
    private static final int MAX_IMPACTS = 16;
    private final int[] imType = new int[MAX_IMPACTS];
    private final float[] imX = new float[MAX_IMPACTS];
    private final float[] imY = new float[MAX_IMPACTS];
    private final float[] imHw = new float[MAX_IMPACTS];
    private final float[] imHh = new float[MAX_IMPACTS];
    private final float[] imAge = new float[MAX_IMPACTS];
    private final float[] imLife = new float[MAX_IMPACTS];
    private final float[] imSize = new float[MAX_IMPACTS];
    private final float[] imRot = new float[MAX_IMPACTS];
    private final int[] imSeed = new int[MAX_IMPACTS];
    private final boolean[] imAlive = new boolean[MAX_IMPACTS];
    private int imCursor = 0;
    private int liveImpacts = 0;

    // ── Ember particle pool (SoA) ───────────────────────────────────────────────────────────────
    private static final int MAX_EMBERS = 64;
    private final float[] emX = new float[MAX_EMBERS];
    private final float[] emY = new float[MAX_EMBERS];
    private final float[] emVx = new float[MAX_EMBERS];
    private final float[] emVy = new float[MAX_EMBERS];
    private final float[] emAge = new float[MAX_EMBERS];
    private final float[] emLife = new float[MAX_EMBERS];
    private final float[] emSize = new float[MAX_EMBERS];
    private final float[] emPhase = new float[MAX_EMBERS];
    private final boolean[] emAlive = new boolean[MAX_EMBERS];
    private int emCursor = 0;
    private int liveEmbers = 0;

    // ── Viscous slime droplet pool (SoA, gravity-dripping) ──────────────────────────────────────
    private static final int MAX_SLIME = 48;
    private final float[] slX = new float[MAX_SLIME];
    private final float[] slY = new float[MAX_SLIME];
    private final float[] slVx = new float[MAX_SLIME];
    private final float[] slVy = new float[MAX_SLIME];
    private final float[] slAge = new float[MAX_SLIME];
    private final float[] slLife = new float[MAX_SLIME];
    private final float[] slSize = new float[MAX_SLIME];
    private final boolean[] slAlive = new boolean[MAX_SLIME];
    private int slCursor = 0;
    private int liveSlime = 0;

    // ── Swipe afterimage trail (ring buffer) ────────────────────────────────────────────────────
    private static final int MAX_TRAIL = 48;
    private static final float TRAIL_LIFE_S = 0.42f;
    private final float[] trX = new float[MAX_TRAIL];
    private final float[] trY = new float[MAX_TRAIL];
    private final float[] trAge = new float[MAX_TRAIL];
    private final int[] trStroke = new int[MAX_TRAIL];
    private int trHead = 0;   // next write index
    private int trCount = 0;
    private int trStrokeId = 0;
    private long trLastDownMs = -1L;

    // ── Combo heat ──────────────────────────────────────────────────────────────────────────────
    private float heat = 0f;
    private float heatIdle = 0f;
    private int combo = 0;
    private long lastTapMs = 0L;
    private float heatEmberAcc = 0f;
    private float clock = 0f;
    private float lastStepDt = 0f;
    private final char[] comboChars = new char[8];
    private int comboLen = 0;
    private int comboShown = -1;

    // ── Panel / toolbar / suggestions ───────────────────────────────────────────────────────────
    private int lastPanel = -1;
    private float panelAge = 99f;
    private boolean panelToKeyboard = false;
    private float toolbarAge = 99f;
    private float suggestAge = 99f;
    private String lastFirstSuggestion = null;
    private int lastSuggestionCount = 0;

    // ── Word fly-up ─────────────────────────────────────────────────────────────────────────────
    private String flyWord = null;
    private float flyX, flyY, flyTextSize;
    private Typeface flyFace = null;
    private float flyAge = 99f;

    // ── Preview pop-out ghost ───────────────────────────────────────────────────────────────────
    private final RectF ghostRect = new RectF();
    private String ghostText = null;
    private Typeface ghostFace = null;
    private float ghostTextSize, ghostRadius;
    private int ghostRim;
    private boolean previewSeenThisFrame = false;
    private boolean previewSeenLastFrame = false;
    private float ghostAge = 99f;

    // ── Drawing resources (allocated once) ──────────────────────────────────────────────────────
    private final Paint pFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pGlow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF tmpRect = new RectF();
    private final float[] lineBuf = new float[48];
    private final Matrix matrix = new Matrix();
    private Shader heatShader = null;
    private int heatShaderColor = 0;

    private static final float[] STAR_COS = new float[5];
    private static final float[] STAR_SIN = new float[5];
    private static final float[] RAY_COS = new float[8];
    private static final float[] RAY_SIN = new float[8];

    static {
        // Inverted pentagram: first vertex points straight down
        for (int i = 0; i < 5; i++) {
            double a = Math.PI / 2.0 + i * 2.0 * Math.PI / 5.0;
            STAR_COS[i] = (float) Math.cos(a);
            STAR_SIN[i] = (float) Math.sin(a);
        }
        for (int i = 0; i < 8; i++) {
            double a = i * Math.PI / 4.0 + Math.PI / 8.0;
            RAY_COS[i] = (float) Math.cos(a);
            RAY_SIN[i] = (float) Math.sin(a);
        }
    }

    RedlineMotion(float dp) {
        this.dp = dp;
        pFill.setStyle(Paint.Style.FILL);
        pGlow.setStyle(Paint.Style.FILL);
        pStroke.setStyle(Paint.Style.STROKE);
        pStroke.setStrokeCap(Paint.Cap.ROUND);
        pStroke.setStrokeJoin(Paint.Join.ROUND);
        pText.setTextAlign(Paint.Align.CENTER);
        pText.setTypeface(Typeface.DEFAULT_BOLD);
    }

    void load(RedlinePrefs prefs) {
        if (prefs == null) return;
        masterOn = prefs.isMotionMaster();
        impactFx = Math.max(0, Math.min(IMPACT_FX.length - 1, prefs.getMotionImpactFx()));
        intensity = Math.max(0f, Math.min(1f, prefs.getMotionIntensity() / 100f));
        swipeTrail = prefs.isMotionSwipeTrail();
        comboHeat = prefs.isMotionComboHeat();
        previewSpring = prefs.isMotionPreviewSpring();
        panelMotion = prefs.isMotionPanels();
        suggestMotion = prefs.isMotionSuggestions();
        refreshDurationScale();
        if (!animationsAllowed()) clear();
    }

    void refreshDurationScale() {
        float s = 1f;
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                s = ValueAnimator.getDurationScale();
            } catch (Throwable ignored) {
                s = 1f;
            }
        }
        timeScale = (s > 0.01f) ? Math.min(10f, 1f / s) : 1f;
    }

    /** Frames per second cap for ambient backdrops, 0 = display rate. */
    static int fpsForIndex(int idx) {
        return FPS_VALUES[Math.max(0, Math.min(FPS_VALUES.length - 1, idx))];
    }

    void clear() {
        for (int i = 0; i < MAX_IMPACTS; i++) imAlive[i] = false;
        for (int i = 0; i < MAX_EMBERS; i++) emAlive[i] = false;
        for (int i = 0; i < MAX_SLIME; i++) slAlive[i] = false;
        liveImpacts = 0;
        liveEmbers = 0;
        liveSlime = 0;
        trCount = 0;
        heat = 0f;
        combo = 0;
        lastTapMs = 0L;
        ghostAge = 99f;
        ghostText = null;
        previewSeenLastFrame = false;
        previewSeenThisFrame = false;
    }

    /** Keyboard hidden: drop everything; the next shown frame staggers the toolbar in again. */
    void onHidden() {
        clear();
        flyAge = 99f;
        flyWord = null;
        panelAge = 99f;
        toolbarAge = 99f;
        suggestAge = 99f;
        lastPanel = -1;
        wasAnimating = false;
    }

    // ── Frame lifecycle ─────────────────────────────────────────────────────────────────────────

    /** Call once at the top of onDraw. panelOrdinal: PanelMode.ordinal(); noneOrdinal: PanelMode.NONE. */
    void beginFrame(float dt, int panelOrdinal, int noneOrdinal) {
        if (!animationsAllowed()) {
            if (wasAnimating || liveImpacts > 0 || liveEmbers > 0 || liveSlime > 0) {
                clear();
                panelAge = toolbarAge = suggestAge = flyAge = 99f;
                heat = 0f;
                combo = 0;
                wasAnimating = false;
            }
            lastPanel = panelOrdinal;
            return;
        }
        if (panelOrdinal != lastPanel) {
            boolean firstShow = lastPanel < 0;
            panelToKeyboard = panelOrdinal == noneOrdinal;
            panelAge = (panelMotion && !firstShow) ? 0f : 99f;
            toolbarAge = panelMotion ? 0f : 99f;
            lastPanel = panelOrdinal;
            wasAnimating = wasAnimating || panelMotion;
            return; // newly-started transitions draw their t=0 pose this frame
        }
        float d = Math.max(0f, Math.min(0.05f, dt));
        if (!wasAnimating) d = Math.min(d, 0.0167f);
        step(d * timeScale);
    }

    private void step(float dt) {
        lastStepDt = dt;
        clock += dt;
        if (clock > 3600f) clock -= 3600f;
        panelAge += dt;
        toolbarAge += dt;
        suggestAge += dt;
        flyAge += dt;
        ghostAge += dt;

        if (liveImpacts > 0) {
            int alive = 0;
            for (int i = 0; i < MAX_IMPACTS; i++) {
                if (!imAlive[i]) continue;
                imAge[i] += dt;
                if (imAge[i] >= imLife[i]) imAlive[i] = false;
                else alive++;
            }
            liveImpacts = alive;
        }

        if (liveEmbers > 0) {
            float drag = (float) Math.exp(-2.4f * dt);
            float buoy = -120f * dp * dt;
            int alive = 0;
            for (int i = 0; i < MAX_EMBERS; i++) {
                if (!emAlive[i]) continue;
                emAge[i] += dt;
                if (emAge[i] >= emLife[i]) {
                    emAlive[i] = false;
                    continue;
                }
                emVy[i] += buoy;
                emVx[i] += (float) Math.sin(emPhase[i] + emAge[i] * 9f) * 40f * dp * dt;
                emVx[i] *= drag;
                emVy[i] *= drag;
                emX[i] += emVx[i] * dt;
                emY[i] += emVy[i] * dt;
                alive++;
            }
            liveEmbers = alive;
        }

        if (liveSlime > 0) {
            float drag = (float) Math.exp(-2.8f * dt);
            float grav = 320f * dp * dt;
            int alive = 0;
            for (int i = 0; i < MAX_SLIME; i++) {
                if (!slAlive[i]) continue;
                slAge[i] += dt;
                if (slAge[i] >= slLife[i]) {
                    slAlive[i] = false;
                    continue;
                }
                slVy[i] += grav;
                slVx[i] *= drag;
                slVy[i] *= drag;
                slX[i] += slVx[i] * dt;
                slY[i] += slVy[i] * dt;
                alive++;
            }
            liveSlime = alive;
        }

        if (trCount > 0) {
            for (int n = 0; n < trCount; n++) {
                int idx = (trHead - 1 - n + MAX_TRAIL) % MAX_TRAIL;
                trAge[idx] += dt;
            }
            // Oldest points expire first: trim from the tail
            while (trCount > 0) {
                int tail = (trHead - trCount + MAX_TRAIL) % MAX_TRAIL;
                if (trAge[tail] >= TRAIL_LIFE_S) trCount--;
                else break;
            }
        }

        if (heat > 0f) {
            heatIdle += dt;
            if (heatIdle > 0.35f) {
                heat *= (float) Math.exp(-1.35f * dt);
                if (heat < 0.01f) {
                    heat = 0f;
                    combo = 0;
                }
            }
        }
    }

    /** True while any motion effect still needs another frame. */
    boolean isAnimating() {
        if (!animationsAllowed()) return false;
        boolean a = liveImpacts > 0 || liveEmbers > 0 || liveSlime > 0 || trCount > 0 || heat > 0f
                || panelAge < PANEL_LIFE_S || toolbarAge < toolbarLife() || suggestAge < suggestLife()
                || flyAge < FLY_LIFE_S || ghostAge < PREVIEW_EXIT_S;
        wasAnimating = a;
        return a;
    }

    /** True while the toolbar / suggestion strip animate, so the static deck cache must not be used. */
    boolean blocksDeckCache() {
        return animationsAllowed() && (toolbarAge < toolbarLife() || suggestAge < suggestLife());
    }

    private float toolbarLife() {
        return 0.36f + STAGGER_STEP_S * 10f;
    }

    private float suggestLife() {
        return 0.32f + STAGGER_STEP_S * 3f;
    }

    // ── Input events ────────────────────────────────────────────────────────────────────────────

    /** Key went down: spawns the selected impact effect and feeds combo heat. */
    void onKeyDown(RectF keyRect, long nowMs, boolean strong) {
        if (!animationsAllowed() || keyRect == null || keyRect.isEmpty()) return;
        float cx = keyRect.centerX(), cy = keyRect.centerY();

        if (comboHeat) {
            long gap = lastTapMs > 0L ? Math.max(30L, nowMs - lastTapMs) : 1000L;
            if (gap < 420L) combo++;
            else if (gap > 1200L) combo = 1;
            else combo = Math.max(1, combo / 2);
            float speed = Math.max(0f, Math.min(1f, (420f - gap) / 300f));
            heat = Math.min(1f, heat + 0.025f + 0.085f * speed);
            heatIdle = 0f;
            lastTapMs = nowMs;
            if (combo > 0 && combo % 25 == 0) {
                // Milestone: a large sigil blooms over the struck key
                spawnImpact(IM_SIGIL, cx, cy, keyRect.width() * 0.5f, keyRect.height() * 0.5f,
                        Math.max(keyRect.width(), keyRect.height()) * 2.4f, true);
            }
        }

        int type = impactFx;
        if (type == IM_OFF || intensity <= 0.01f) return;
        if (type == IM_RITUAL) {
            int pick = ritualCursor;
            ritualCursor = (ritualCursor + 1) % 7;
            type = pick < 6 ? (IM_RIPPLE + pick) : IM_SLIME;
        }
        float span = Math.max(keyRect.width(), keyRect.height()) * (1f + 0.45f * heat) * (strong ? 1.35f : 1f);
        spawnImpact(type, cx, cy, keyRect.width() * 0.5f, keyRect.height() * 0.5f, span, strong);
        if (type == IM_EMBERS) {
            int n = 7 + Math.round(6f * heat) + (strong ? 4 : 0);
            for (int i = 0; i < n; i++) spawnEmber(cx, cy - keyRect.height() * 0.15f, 1f, 0.38f);
        } else if (type == IM_SLIME) {
            int n = 6 + Math.round(5f * heat) + (strong ? 4 : 0);
            for (int i = 0; i < n; i++) spawnSlimeDrop(cx, cy, strong ? 1.25f : 1f);
        }
    }

    private void spawnImpact(int type, float cx, float cy, float hw, float hh, float span, boolean strong) {
        int i = imCursor;
        imCursor = (imCursor + 1) % MAX_IMPACTS;
        if (!imAlive[i]) liveImpacts++;
        imAlive[i] = true;
        imType[i] = type;
        imX[i] = cx;
        imY[i] = cy;
        imHw[i] = hw;
        imHh[i] = hh;
        imAge[i] = 0f;
        imSize[i] = span;
        rng = xorshift(rng);
        imSeed[i] = rng;
        imRot[i] = ((rng >>> 8) & 0xFF) / 255f * 1.2566f; // random start within one star arm
        switch (type) {
            case IM_RIPPLE: imLife[i] = 0.46f; break;
            case IM_EMBERS: imLife[i] = 0.18f; break;
            case IM_GLITCH: imLife[i] = 0.24f; break;
            case IM_SIGIL: imLife[i] = strong ? 0.75f : 0.58f; break;
            case IM_SHOCK: imLife[i] = 0.52f; break;
            case IM_POP: imLife[i] = 0.62f; break;
            case IM_SLIME: imLife[i] = strong ? 0.62f : 0.48f; break;
            default: imLife[i] = 0.3f; break;
        }
    }

    private void spawnEmber(float x, float y, float power, float life) {
        int i = emCursor;
        emCursor = (emCursor + 1) % MAX_EMBERS;
        if (!emAlive[i]) liveEmbers++;
        emAlive[i] = true;
        rng = xorshift(rng);
        float ang = (float) (((rng & 0xFFFF) / 65535f) * Math.PI * 2.0);
        rng = xorshift(rng);
        float spd = (30f + ((rng & 0xFF) / 255f) * 110f) * dp * power;
        emX[i] = x;
        emY[i] = y;
        emVx[i] = (float) Math.cos(ang) * spd;
        emVy[i] = (float) Math.sin(ang) * spd * 0.7f - 40f * dp * power;
        emAge[i] = 0f;
        emLife[i] = life * (0.7f + ((rng >>> 8) & 0xFF) / 255f * 0.6f);
        emSize[i] = (1.0f + ((rng >>> 16) & 0x3) * 0.45f) * dp;
        emPhase[i] = ((rng >>> 4) & 0xFF) / 255f * 6.283f;
    }

    private void spawnSlimeDrop(float x, float y, float power) {
        int i = slCursor;
        slCursor = (slCursor + 1) % MAX_SLIME;
        if (!slAlive[i]) liveSlime++;
        slAlive[i] = true;
        rng = xorshift(rng);
        float ang = (float) (((rng & 0xFFFF) / 65535f) * Math.PI * 2.0);
        rng = xorshift(rng);
        float spd = (42f + ((rng & 0xFF) / 255f) * 115f) * dp * power;
        slX[i] = x + (float) Math.cos(ang) * 4f * dp;
        slY[i] = y + (float) Math.sin(ang) * 3f * dp;
        slVx[i] = (float) Math.cos(ang) * spd;
        slVy[i] = (float) Math.sin(ang) * spd * 0.65f - 62f * dp * power;
        slAge[i] = 0f;
        slLife[i] = (0.38f + (((rng >>> 8) & 0xFF) / 255f) * 0.28f);
        slSize[i] = (2.2f + ((rng >>> 16) & 0x3) * 0.95f) * dp;
    }

    /** Swipe-typing sample: extends the neon afterimage trail. */
    void onSwipePoint(float x, float y, long downMs) {
        if (!swipeTrail || !animationsAllowed()) return;
        if (downMs != trLastDownMs) {
            trLastDownMs = downMs;
            trStrokeId++;
        } else if (trCount > 0) {
            int last = (trHead - 1 + MAX_TRAIL) % MAX_TRAIL;
            float dx = x - trX[last], dy = y - trY[last];
            if (dx * dx + dy * dy < 36f * dp * dp) return; // >= 6dp spacing
        }
        trX[trHead] = x;
        trY[trHead] = y;
        trAge[trHead] = 0f;
        trStroke[trHead] = trStrokeId;
        trHead = (trHead + 1) % MAX_TRAIL;
        if (trCount < MAX_TRAIL) trCount++;
    }

    /** New suggestion list arrived: chips slide+fade in when the content actually changed. */
    void onSuggestionsChanged(List<String> list) {
        if (!suggestMotion || !animationsAllowed()) return;
        int n = list != null ? list.size() : 0;
        String first = n > 0 ? list.get(0) : null;
        boolean same = n == lastSuggestionCount
                && (first == null ? lastFirstSuggestion == null : first.equals(lastFirstSuggestion));
        lastSuggestionCount = n;
        lastFirstSuggestion = first;
        if (!same && n > 0) suggestAge = 0f;
    }

    /** A suggestion was committed: the word flies up subtly out of its chip. */
    void onWordCommitted(String word, RectF chipRect, float textSize, Typeface face) {
        if (!suggestMotion || !animationsAllowed() || word == null || chipRect == null) return;
        flyWord = word;
        flyX = chipRect.centerX();
        flyY = chipRect.centerY();
        flyTextSize = textSize;
        flyFace = face;
        flyAge = 0f;
    }

    // ── Hooks used inside the view's draw passes ────────────────────────────────────────────────

    /** Spring pop-in scale for the floating key preview (analytic, stateless). */
    float previewScale(long elapsedMs) {
        if (!previewSpring || !animationsAllowed()) return 1f;
        float t = Math.max(0f, elapsedMs / 1000f) * timeScale;
        return 0.78f + 0.22f * springStep(t, PREVIEW_K, PREVIEW_C);
    }

    boolean previewSettled(long elapsedMs) {
        if (!previewSpring || !animationsAllowed()) return true;
        return Math.max(0f, elapsedMs / 1000f) * timeScale >= springSettleTime(PREVIEW_K, PREVIEW_C);
    }

    /** Records the preview bubble drawn this frame so it can pop out after release. */
    void notePreview(RectF rect, float radius, String text, int rim, Typeface face, float textSize) {
        if (!previewSpring) return;
        previewSeenThisFrame = true;
        ghostRect.set(rect);
        ghostRadius = radius;
        ghostText = text;
        ghostRim = rim;
        ghostFace = face;
        ghostTextSize = textSize;
    }

    /** Vertical offset (px) for toolbar button {@code i} during its staggered entry. */
    float toolbarOffsetY(int i) {
        float local = toolbarAge - i * STAGGER_STEP_S;
        if (local <= 0f) return 9f * dp;
        return (1f - springStep(local, STAGGER_K, STAGGER_C)) * 9f * dp;
    }

    /** Veil alpha (0..255, toolbarBg) over toolbar button {@code i} during its staggered fade-in. */
    int toolbarVeilAlpha(int i) {
        float local = toolbarAge - i * STAGGER_STEP_S;
        if (local <= 0f) return 255;
        float p = Math.min(1f, local / TOOLBAR_FADE_S);
        return Math.round(255f * (1f - STANDARD.ease(p)));
    }

    boolean toolbarAnimating() {
        return toolbarAge < toolbarLife() && animationsAllowed();
    }

    boolean suggestionsAnimating() {
        return suggestAge < suggestLife() && animationsAllowed();
    }

    float suggestionOffsetY(int i) {
        float local = suggestAge - i * STAGGER_STEP_S;
        if (local <= 0f) return 7f * dp;
        return (1f - springStep(local, STAGGER_K, STAGGER_C)) * 7f * dp;
    }

    int suggestionVeilAlpha(int i) {
        float local = suggestAge - i * STAGGER_STEP_S;
        if (local <= 0f) return 255;
        float p = Math.min(1f, local / SUGGEST_FADE_S);
        return Math.round(255f * (1f - STANDARD.ease(p)));
    }

    /** Draws a veil of {@code color} over {@code r} (slightly expanded) with alpha {@code a}. */
    void drawVeil(Canvas c, RectF r, int color, int a) {
        if (a <= 2) return;
        pFill.setShader(null);
        pFill.setColor(RedlineTheme.withAlpha(color, a));
        c.drawRect(r.left - 2f * dp, r.top - 2f * dp, r.right + 2f * dp, r.bottom + 2f * dp, pFill);
    }

    boolean panelAnimating() {
        return panelAge < PANEL_LIFE_S && animationsAllowed();
    }

    /** Opens a translated layer for panel content; pair with {@link #endPanelContent}. */
    void beginPanelContent(Canvas c) {
        c.save();
        if (panelAge < PANEL_LIFE_S && !panelToKeyboard) {
            c.translate(0f, (1f - springStep(panelAge, PANEL_K, PANEL_C)) * 26f * dp);
        }
    }

    void endPanelContent(Canvas c, RectF area, int deckBg) {
        c.restore();
        drawPanelVeil(c, area, deckBg);
    }

    /** Fade veil over the content area while a panel (or the keyboard returning) transitions in. */
    void drawPanelVeil(Canvas c, RectF area, int deckBg) {
        if (panelAge >= PANEL_FADE_S || !animationsAllowed()) return;
        int a = Math.round(255f * (1f - STANDARD.ease(Math.min(1f, panelAge / PANEL_FADE_S))));
        if (a <= 2) return;
        pFill.setShader(null);
        pFill.setColor(RedlineTheme.withAlpha(deckBg, a));
        c.drawRect(area, pFill);
    }

    // ── Overlay drawing ─────────────────────────────────────────────────────────────────────────

    /**
     * Draws all keyboard-mode overlays (return veil, heat, trail, impacts, embers, combo, fly-up).
     * Returns true while another frame is needed.
     */
    boolean drawKeyboardOverlays(Canvas c, RedlineTheme theme, RectF keyArea, RectF toolbar, float neonFactor) {
        if (theme == null || !animationsAllowed()) return false;
        float nf = intensity * (0.45f + 0.55f * Math.max(0f, Math.min(1f, neonFactor)));
        int primary = theme.accentPrimary, secondary = theme.accentSecondary, core = theme.neonCore;

        if (panelToKeyboard) drawPanelVeil(c, keyArea, theme.deckBg);
        if (comboHeat && heat > 0.02f) drawHeat(c, keyArea, primary, core, nf);
        if (trCount >= 2) drawTrail(c, primary, core, nf);
        if (liveImpacts > 0) drawImpacts(c, primary, secondary, core, nf);
        if (liveEmbers > 0) drawEmbers(c, primary, core, nf);
        if (liveSlime > 0) drawSlimeDrops(c, primary, secondary, core, nf);
        if (comboHeat && combo >= 5 && heat > 0.2f) drawCombo(c, keyArea, primary, core, theme.primaryText, nf);
        if (flyAge < FLY_LIFE_S && flyWord != null) drawFly(c, primary, theme.chipText, nf);
        return isAnimating();
    }

    /** Draws the key-preview pop-out ghost after release. Call after the live preview pass. */
    boolean drawPreviewGhost(Canvas c, RedlineTheme theme) {
        boolean seen = previewSeenThisFrame;
        if (previewSeenLastFrame && !seen && ghostText != null && animationsAllowed()) ghostAge = 0f;
        previewSeenLastFrame = seen;
        previewSeenThisFrame = false;
        if (seen || ghostAge >= PREVIEW_EXIT_S || ghostText == null || theme == null) return false;

        float t = Math.min(1f, ghostAge / PREVIEW_EXIT_S);
        float e = EXIT.ease(t);
        float s = 1f - 0.24f * e;
        float inv = 1f - t;
        int a = Math.round(255f * inv * inv);
        if (a <= 3) return true;
        c.save();
        c.translate(0f, -4f * dp * e);
        c.scale(s, s, ghostRect.centerX(), ghostRect.bottom);
        pFill.setShader(null);
        pFill.setColor(RedlineTheme.withAlpha(theme.popupBg, a));
        c.drawRoundRect(ghostRect, ghostRadius, ghostRadius, pFill);
        pStroke.setShader(null);
        pStroke.setStrokeWidth(1.8f * dp);
        pStroke.setColor(RedlineTheme.withAlpha(ghostRim, a));
        c.drawRoundRect(ghostRect, ghostRadius, ghostRadius, pStroke);
        pText.setTypeface(ghostFace != null ? ghostFace : Typeface.DEFAULT_BOLD);
        pText.setTextSize(ghostTextSize);
        pText.setColor(RedlineTheme.withAlpha(theme.primaryText, a));
        float base = ghostRect.centerY() - (pText.descent() + pText.ascent()) * 0.5f;
        c.drawText(ghostText, ghostRect.centerX(), base, pText);
        c.restore();
        return true;
    }

    private void drawImpacts(Canvas c, int primary, int secondary, int core, float nf) {
        pStroke.setShader(null);
        pFill.setShader(null);
        for (int i = 0; i < MAX_IMPACTS; i++) {
            if (!imAlive[i]) continue;
            float age = imAge[i];
            float t = Math.min(1f, age / imLife[i]);
            float inv = 1f - t;
            float cx = imX[i], cy = imY[i], span = imSize[i];
            switch (imType[i]) {
                case IM_RIPPLE: {
                    float e = EASE_OUT_EXPO.ease(t);
                    float r = span * (0.22f + 0.62f * e);
                    pStroke.setStrokeWidth(Math.max(1f, (2.6f * inv + 0.6f) * dp));
                    pStroke.setColor(RedlineTheme.withAlpha(primary, Math.round(225f * nf * pow16(inv))));
                    c.drawCircle(cx, cy, r, pStroke);
                    float t2 = Math.max(0f, (age - 0.07f) / (imLife[i] - 0.07f));
                    if (t2 > 0f && t2 < 1f) {
                        float r2 = span * (0.18f + 0.48f * EASE_OUT_EXPO.ease(t2));
                        pStroke.setStrokeWidth(Math.max(1f, 1.2f * dp));
                        pStroke.setColor(RedlineTheme.withAlpha(secondary, Math.round(150f * nf * (1f - t2))));
                        c.drawCircle(cx, cy, r2, pStroke);
                    }
                    break;
                }
                case IM_EMBERS: { // brief hot core flash; the particles live in the ember pool
                    pFill.setColor(RedlineTheme.withAlpha(core, Math.round(170f * nf * inv * inv)));
                    c.drawCircle(cx, cy, span * 0.16f * (0.6f + 0.4f * inv), pFill);
                    break;
                }
                case IM_GLITCH: {
                    // Chromatic split: two offset key outlines + horizontal tear slices, jitter per 16ms bucket
                    int bucket = (int) (age * 60f);
                    int h = xorshift(imSeed[i] ^ (bucket * 0x9E3779B1));
                    float jit = ((h & 0xFF) / 255f - 0.5f) * 2f;
                    float dx = (2.5f + 2.5f * jit) * dp * inv;
                    float hw = imHw[i], hh = imHh[i];
                    int a = Math.round(215f * nf * inv);
                    pStroke.setStrokeWidth(Math.max(1f, 1.5f * dp));
                    pStroke.setColor(RedlineTheme.withAlpha(primary, a));
                    c.drawRect(cx - hw - dx, cy - hh, cx + hw - dx, cy + hh, pStroke);
                    pStroke.setColor(RedlineTheme.withAlpha(secondary, a));
                    c.drawRect(cx - hw + dx, cy - hh + dx * 0.3f, cx + hw + dx, cy + hh + dx * 0.3f, pStroke);
                    float band = Math.max(1f, Math.min(2.4f * dp, hh * 0.18f));
                    for (int k = 0; k < 3; k++) {
                        h = xorshift(h);
                        float y = cy - hh + ((h & 0xFFFF) / 65535f) * (hh * 2f - band);
                        float off = (((h >>> 16) & 0xFF) / 255f - 0.5f) * 10f * dp * inv;
                        pFill.setColor(RedlineTheme.withAlpha((k & 1) == 0 ? core : primary, Math.round(a * 0.8f)));
                        c.drawRect(cx - hw * 1.15f + off, y, cx + hw * 1.15f + off, y + band, pFill);
                    }
                    break;
                }
                case IM_SIGIL: {
                    float open = springStep(age, SIGIL_K, SIGIL_C);
                    float r = span * 0.42f * open;
                    if (r < 1f) break;
                    float rot = imRot[i] + age * 2.2f + (1f - open) * 0.9f;
                    float fade = 1f - EXIT.ease(t);
                    int a = Math.round(235f * nf * fade);
                    float cr = (float) Math.cos(rot), sr = (float) Math.sin(rot);
                    // Vertices of the rotated inverted pentagram
                    int o = 0;
                    for (int k = 0; k < 5; k++) {
                        int j = (k * 2) % 5, j2 = (k * 2 + 2) % 5;
                        float ax = STAR_COS[j] * cr - STAR_SIN[j] * sr, ay = STAR_COS[j] * sr + STAR_SIN[j] * cr;
                        float bx = STAR_COS[j2] * cr - STAR_SIN[j2] * sr, by = STAR_COS[j2] * sr + STAR_SIN[j2] * cr;
                        lineBuf[o++] = cx + ax * r;
                        lineBuf[o++] = cy + ay * r;
                        lineBuf[o++] = cx + bx * r;
                        lineBuf[o++] = cy + by * r;
                    }
                    pStroke.setStrokeWidth(Math.max(1f, 3.4f * dp));
                    pStroke.setColor(RedlineTheme.withAlpha(primary, Math.round(a * 0.32f)));
                    c.drawLines(lineBuf, 0, 20, pStroke);
                    pStroke.setStrokeWidth(Math.max(1f, 1.3f * dp));
                    pStroke.setColor(RedlineTheme.withAlpha(core, a));
                    c.drawLines(lineBuf, 0, 20, pStroke);
                    pStroke.setColor(RedlineTheme.withAlpha(primary, a));
                    c.drawCircle(cx, cy, r * 1.08f, pStroke);
                    pStroke.setStrokeWidth(Math.max(1f, 0.8f * dp));
                    pStroke.setColor(RedlineTheme.withAlpha(secondary, Math.round(a * 0.6f)));
                    c.drawCircle(cx, cy, r * 1.22f, pStroke);
                    break;
                }
                case IM_SHOCK: {
                    float e = EMPHASIZED.ease(t);
                    float r = span * (0.25f + 1.15f * e);
                    int a = Math.round(220f * nf * pow16(inv));
                    pStroke.setStrokeWidth(Math.max(1f, (6f * inv + 0.8f) * dp));
                    pStroke.setColor(RedlineTheme.withAlpha(primary, Math.round(a * 0.45f)));
                    c.drawCircle(cx, cy, r, pStroke);
                    pStroke.setStrokeWidth(Math.max(1f, 1.4f * dp));
                    pStroke.setColor(RedlineTheme.withAlpha(core, a));
                    c.drawCircle(cx, cy, r, pStroke);
                    float r0 = r * 0.82f, r1 = r * 1.08f;
                    pStroke.setColor(RedlineTheme.withAlpha(secondary, Math.round(a * 0.7f)));
                    int o = 0;
                    for (int k = 0; k < 8; k++) {
                        lineBuf[o++] = cx + RAY_COS[k] * r0;
                        lineBuf[o++] = cy + RAY_SIN[k] * r0;
                        lineBuf[o++] = cx + RAY_COS[k] * r1;
                        lineBuf[o++] = cy + RAY_SIN[k] * r1;
                    }
                    c.drawLines(lineBuf, 0, 32, pStroke);
                    break;
                }
                case IM_POP: {
                    // Impulse response of an underdamped spring: key outline swells then rings back to rest
                    float s = 1f + 0.22f * springImpulse(age, POP_K, POP_C);
                    float hw = imHw[i] * s, hh = imHh[i] * s;
                    tmpRect.set(cx - hw, cy - hh, cx + hw, cy + hh);
                    float rad = Math.min(hw, hh) * 0.28f;
                    float fade = pow16(inv);
                    pFill.setColor(RedlineTheme.withAlpha(primary, Math.round(46f * nf * fade)));
                    c.drawRoundRect(tmpRect, rad, rad, pFill);
                    pStroke.setStrokeWidth(Math.max(1f, 1.8f * dp));
                    pStroke.setColor(RedlineTheme.withAlpha(core, Math.round(220f * nf * fade)));
                    c.drawRoundRect(tmpRect, rad, rad, pStroke);
                    break;
                }
                case IM_SLIME: {
                    // Gooey splatter ring with viscous lobes + glossy highlight
                    float e = EASE_OUT_EXPO.ease(t);
                    float fade = pow16(inv);
                    int a = Math.round(185f * nf * fade);
                    if (a <= 4) break;
                    float rx = span * (0.22f + 0.34f * e);
                    float ry = span * (0.18f + 0.28f * e);
                    float sag = t * t * 10f * dp;
                    pFill.setColor(RedlineTheme.withAlpha(primary, Math.round(a * 0.62f)));
                    tmpRect.set(cx - rx, cy - ry + sag * 0.35f, cx + rx, cy + ry + sag * 0.75f);
                    c.drawOval(tmpRect, pFill);
                    pStroke.setStrokeWidth(Math.max(1.2f * dp, 3.2f * dp * inv));
                    pStroke.setColor(RedlineTheme.withAlpha(secondary, Math.round(a * 0.85f)));
                    for (int k = 0; k < 6; k++) {
                        int rIdx = (k + (imSeed[i] & 7)) & 7;
                        float dx = RAY_COS[rIdx], dy = RAY_SIN[rIdx];
                        float dist = span * (0.28f + 0.42f * e) * (0.78f + 0.22f * ((k + 1) & 1));
                        float tx = cx + dx * dist;
                        float ty = cy + dy * dist * 0.82f + sag;
                        c.drawLine(cx + dx * rx * 0.5f, cy + dy * ry * 0.5f, tx, ty, pStroke);
                        float br = (2.4f + (k % 2) * 1.1f) * dp * (0.55f + 0.45f * inv);
                        pFill.setColor(RedlineTheme.withAlpha(primary, a));
                        c.drawCircle(tx, ty, br, pFill);
                        pFill.setColor(RedlineTheme.withAlpha(core, Math.round(a * 0.95f)));
                        c.drawCircle(tx - br * 0.3f, ty - br * 0.3f, br * 0.35f, pFill);
                    }
                    break;
                }
                default:
                    break;
            }
        }
    }

    private void drawEmbers(Canvas c, int primary, int core, float nf) {
        pFill.setShader(null);
        for (int i = 0; i < MAX_EMBERS; i++) {
            if (!emAlive[i]) continue;
            float t = emAge[i] / emLife[i];
            float inv = 1f - t;
            float flicker = 0.75f + 0.25f * (float) Math.sin(emPhase[i] + emAge[i] * 38f);
            int a = Math.round(240f * nf * inv * flicker);
            if (a <= 4) continue;
            int col = lerpColor(core, primary, Math.min(1f, t * 1.6f)); // white-hot -> accent as it cools
            float sz = emSize[i] * (0.5f + 0.5f * inv);
            pFill.setColor(RedlineTheme.withAlpha(primary, a / 5));
            c.drawCircle(emX[i], emY[i], sz * 2.6f, pFill);
            pFill.setColor(RedlineTheme.withAlpha(col, a));
            c.drawRect(emX[i] - sz, emY[i] - sz, emX[i] + sz, emY[i] + sz, pFill);
        }
    }

    private void drawSlimeDrops(Canvas c, int primary, int secondary, int core, float nf) {
        pFill.setShader(null);
        for (int i = 0; i < MAX_SLIME; i++) {
            if (!slAlive[i]) continue;
            float t = slAge[i] / slLife[i];
            float inv = 1f - t;
            int a = Math.round(230f * nf * pow16(inv));
            if (a <= 4) continue;
            float sz = slSize[i] * (0.55f + 0.45f * inv);
            float stretch = Math.min(2.1f, 1f + Math.abs(slVy[i]) / (260f * dp));
            int col = (i & 1) == 0 ? primary : lerpColor(primary, secondary, 0.45f);
            // Soft slime halo
            pFill.setColor(RedlineTheme.withAlpha(col, a / 4));
            c.drawCircle(slX[i], slY[i], sz * 1.85f, pFill);
            // Teardrop-stretched goo body
            pFill.setColor(RedlineTheme.withAlpha(col, a));
            tmpRect.set(slX[i] - sz, slY[i] - sz * stretch, slX[i] + sz, slY[i] + sz * stretch);
            c.drawOval(tmpRect, pFill);
            // Glossy wet specular dot
            pFill.setColor(RedlineTheme.withAlpha(core, Math.round(a * 0.92f)));
            c.drawCircle(slX[i] - sz * 0.30f, slY[i] - sz * 0.34f, Math.max(0.8f * dp, sz * 0.34f), pFill);
        }
    }

    private void drawTrail(Canvas c, int primary, int core, float nf) {
        pStroke.setShader(null);
        // Two passes (wide glow, then hot core); newest segment last so it sits on top
        for (int pass = 0; pass < 2; pass++) {
            for (int n = trCount - 1; n >= 1; n--) {
                int a0 = (trHead - 1 - n + MAX_TRAIL) % MAX_TRAIL;     // older point
                int a1 = (trHead - n + MAX_TRAIL) % MAX_TRAIL;         // newer point
                if (trStroke[a0] != trStroke[a1]) continue;
                float life = 1f - Math.min(1f, trAge[a1] / TRAIL_LIFE_S);
                if (life <= 0.02f) continue;
                float w = (pass == 0 ? 7f : 2.2f) * dp * (0.25f + 0.75f * life);
                int alpha = Math.round((pass == 0 ? 70f : 220f) * nf * life * life);
                pStroke.setStrokeWidth(w);
                pStroke.setColor(RedlineTheme.withAlpha(pass == 0 ? primary : core, alpha));
                c.drawLine(trX[a0], trY[a0], trX[a1], trY[a1], pStroke);
            }
        }
    }

    private void drawHeat(Canvas c, RectF area, int primary, int core, float nf) {
        float h = area.height() * (0.16f + 0.42f * heat);
        float flicker = 0.86f + 0.14f * (float) Math.sin(clock * 23f) * (float) Math.sin(clock * 7.3f);
        ensureHeatShader(primary);
        matrix.setScale(1f, h);
        matrix.postTranslate(0f, area.bottom - h);
        heatShader.setLocalMatrix(matrix);
        pGlow.setShader(heatShader);
        pGlow.setAlpha(Math.round(Math.min(255f, 165f * heat * nf * flicker)));
        c.drawRect(area.left, area.bottom - h, area.right, area.bottom, pGlow);
        pGlow.setShader(null);
        // Hot rim line along the bottom edge
        pFill.setShader(null);
        pFill.setColor(RedlineTheme.withAlpha(core, Math.round(150f * heat * nf * flicker)));
        c.drawRect(area.left, area.bottom - 1.5f * dp, area.right, area.bottom, pFill);

        // Rising heat embers, emitted at up to 18/s when the combo runs hot
        if (heat > 0.3f && liveEmbers < MAX_EMBERS - 4) {
            heatEmberAcc += (heat - 0.3f) * 26f * lastStepDt;
            while (heatEmberAcc >= 1f) {
                heatEmberAcc -= 1f;
                rng = xorshift(rng);
                float x = area.left + ((rng & 0xFFFF) / 65535f) * area.width();
                spawnEmber(x, area.bottom - 2f * dp, 0.6f, 0.9f);
            }
        }
    }

    private void drawCombo(Canvas c, RectF area, int primary, int core, int text, float nf) {
        if (comboShown != combo) {
            comboShown = combo;
            comboLen = 0;
            int v = Math.min(combo, 9999999);
            comboChars[comboLen++] = '×';
            int start = comboLen;
            do {
                comboChars[comboLen++] = (char) ('0' + v % 10);
                v /= 10;
            } while (v > 0 && comboLen < comboChars.length);
            for (int lo = start, hi = comboLen - 1; lo < hi; lo++, hi--) {
                char tc = comboChars[lo];
                comboChars[lo] = comboChars[hi];
                comboChars[hi] = tc;
            }
        }
        float a = Math.min(1f, (heat - 0.2f) * 2.5f) * nf;
        float sz = (11f + 7f * heat) * dp;
        float x = area.right - 26f * dp, y = area.top + sz + 4f * dp;
        pText.setTypeface(Typeface.DEFAULT_BOLD);
        pText.setTextSize(sz);
        pText.setStyle(Paint.Style.STROKE);
        pText.setStrokeWidth(3f * dp);
        pText.setColor(RedlineTheme.withAlpha(primary, Math.round(110f * a)));
        c.drawText(comboChars, 0, comboLen, x, y, pText);
        pText.setStyle(Paint.Style.FILL);
        pText.setColor(RedlineTheme.withAlpha(heat > 0.7f ? core : text, Math.round(230f * a)));
        c.drawText(comboChars, 0, comboLen, x, y, pText);
    }

    private void drawFly(Canvas c, int primary, int text, float nf) {
        float t = Math.min(1f, flyAge / FLY_LIFE_S);
        float rise = EASE_OUT_EXPO.ease(t) * 18f * dp;
        float fade = 1f - EXIT.ease(t);
        float s = 1f + 0.12f * t;
        pText.setTypeface(flyFace != null ? flyFace : Typeface.DEFAULT_BOLD);
        pText.setTextSize(flyTextSize * s);
        float base = flyY - rise - (pText.descent() + pText.ascent()) * 0.5f;
        float nfx = Math.max(0.6f, nf);
        pText.setStyle(Paint.Style.STROKE);
        pText.setStrokeWidth(2.4f * dp);
        pText.setColor(RedlineTheme.withAlpha(primary, Math.round(120f * fade * nfx)));
        c.drawText(flyWord, flyX, base, pText);
        pText.setStyle(Paint.Style.FILL);
        pText.setColor(RedlineTheme.withAlpha(text, Math.round(235f * fade * nfx)));
        c.drawText(flyWord, flyX, base, pText);
    }

    private void ensureHeatShader(int color) {
        if (heatShader != null && heatShaderColor == color) return;
        heatShaderColor = color;
        heatShader = new LinearGradient(0f, 1f, 0f, 0f,
                new int[]{RedlineTheme.withAlpha(color, 255), RedlineTheme.withAlpha(color, 90),
                        RedlineTheme.withAlpha(color, 0)},
                new float[]{0f, 0.35f, 1f}, Shader.TileMode.CLAMP);
    }

    // ── Spring & easing math (allocation free) ──────────────────────────────────────────────────

    /** Step response of a unit-mass spring released from 0 toward 1 with zero initial velocity. */
    static float springStep(float t, float k, float c) {
        if (t <= 0f) return 0f;
        float w0 = (float) Math.sqrt(k);
        float z = c / (2f * w0);
        if (z < 1f) {
            float wd = w0 * (float) Math.sqrt(1f - z * z);
            float env = (float) Math.exp(-z * w0 * t);
            return 1f - env * ((float) Math.cos(wd * t) + (z * w0 / wd) * (float) Math.sin(wd * t));
        }
        float env = (float) Math.exp(-w0 * t);
        return 1f - env * (1f + w0 * t);
    }

    /** Normalised impulse response (peak ~1) of an underdamped spring: a kick that rings back to 0. */
    static float springImpulse(float t, float k, float c) {
        if (t <= 0f) return 0f;
        float w0 = (float) Math.sqrt(k);
        float z = Math.min(0.95f, c / (2f * w0));
        float wd = w0 * (float) Math.sqrt(1f - z * z);
        return (float) Math.exp(-z * w0 * t) * (float) Math.sin(wd * t);
    }

    /** Time for the envelope to fall under 0.2% (visually settled). */
    static float springSettleTime(float k, float c) {
        float w0 = (float) Math.sqrt(k);
        float z = Math.min(1f, c / (2f * w0));
        return 6.2f / (z * w0);
    }

    private static float pow16(float x) {
        // fade curve x^1.375 (x * x^0.25 * x^0.125), sqrt-only: no Math.pow per particle
        return x * (float) Math.sqrt(Math.sqrt(x)) * (float) Math.sqrt(Math.sqrt(Math.sqrt(x)));
    }

    static int lerpColor(int a, int b, float t) {
        float u = Math.max(0f, Math.min(1f, t));
        int ar = (a >> 16) & 255, ag = (a >> 8) & 255, ab = a & 255;
        int br = (b >> 16) & 255, bg = (b >> 8) & 255, bb = b & 255;
        return 0xFF000000
                | (Math.round(ar + (br - ar) * u) << 16)
                | (Math.round(ag + (bg - ag) * u) << 8)
                | Math.round(ab + (bb - ab) * u);
    }

    private static int xorshift(int x) {
        x ^= (x << 13);
        x ^= (x >>> 17);
        x ^= (x << 5);
        return x == 0 ? 0x1234567 : x;
    }

    /** CSS-style cubic-bezier(x1, y1, x2, y2) evaluated without allocation (Newton + bisection). */
    static final class CubicBezier {
        private final float cx, bx, ax, cy, by, ay;

        CubicBezier(float x1, float y1, float x2, float y2) {
            cx = 3f * x1;
            bx = 3f * (x2 - x1) - cx;
            ax = 1f - cx - bx;
            cy = 3f * y1;
            by = 3f * (y2 - y1) - cy;
            ay = 1f - cy - by;
        }

        private float sampleX(float t) {
            return ((ax * t + bx) * t + cx) * t;
        }

        private float sampleY(float t) {
            return ((ay * t + by) * t + cy) * t;
        }

        private float slopeX(float t) {
            return (3f * ax * t + 2f * bx) * t + cx;
        }

        float ease(float x) {
            if (x <= 0f) return 0f;
            if (x >= 1f) return 1f;
            float t = x;
            for (int i = 0; i < 6; i++) {
                float err = sampleX(t) - x;
                if (Math.abs(err) < 1e-4f) return sampleY(t);
                float d = slopeX(t);
                if (Math.abs(d) < 1e-5f) break;
                t -= err / d;
            }
            float lo = 0f, hi = 1f;
            t = x;
            for (int i = 0; i < 12; i++) {
                float sx = sampleX(t);
                if (Math.abs(sx - x) < 1e-4f) break;
                if (sx < x) lo = t;
                else hi = t;
                t = (lo + hi) * 0.5f;
            }
            return sampleY(t);
        }
    }
}
