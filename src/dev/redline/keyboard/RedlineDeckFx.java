package dev.redline.keyboard;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;

/**
 * Redline Keyboard v5.0.0 OMEGA — Zero-allocation ambient chassis, reactive keystroke energy field,
 * micro-spark particle pool, and kinetic cadence telemetry renderer.
 *
 * Strictly adheres to the <= 8.33ms @ 120Hz frame budget:
 * - Zero object allocations during draw/update (primitive SoA pools + reusable Paints/Shaders/Matrices).
 * - Automatic idle sleep: reports needsNextFrame() == false the instant transient waves/sparks decay.
 * - Pure OLED (BD_PURE_OLED) and static Neural Mesh (BD_NEURAL_MESH) preserve RenderNode deck caching.
 */
final class RedlineDeckFx {
    static final String[] BACKDROPS = {
            "Pure OLED",
            "Neural Mesh",
            "Aurora Horizon",
            "Starfield Drift",
            "Pulse Circuit",
            "Chroma Matrix",
            // ── A3: motion ── ambient occult backdrops
            "Drifting Embers",
            "Sigil Rotation",
            "Scanlines",
            "Breathing Glow",
            "Slime Drip"
    };

    static final int BD_PURE_OLED = 0;
    static final int BD_NEURAL_MESH = 1;
    static final int BD_AURORA = 2;
    static final int BD_STARFIELD = 3;
    static final int BD_CIRCUIT = 4;
    static final int BD_CHROMA = 5;
    // ── A3: motion ──
    static final int BD_EMBERS = 6;
    static final int BD_SIGIL = 7;
    static final int BD_SCANLINES = 8;
    static final int BD_BREATH = 9;
    static final int BD_SLIME = 10;
    private static final int AMBIENT_EMBERS = 28;
    private static final int SLIME_COLS = 14;
    private static final int MAX_SCANLINES = 200;

    private static final int MAX_WAVES = 8;
    private static final int MAX_SPARKS = 32;
    private static final int STAR_COUNT = 40;
    private static final int PULSE_COUNT = 6;

    // Precomputed trig table for deterministic spark fan dispersion
    private static final int TRIG_N = 16;
    private static final float[] COS_LUT = new float[TRIG_N];
    private static final float[] SIN_LUT = new float[TRIG_N];
    private static final float[] PENTA_COS = new float[5]; // A3: motion
    private static final float[] PENTA_SIN = new float[5];

    static {
        for (int i = 0; i < TRIG_N; i++) {
            double a = (i * 2.0 * Math.PI) / TRIG_N + 0.19;
            COS_LUT[i] = (float) Math.cos(a);
            SIN_LUT[i] = (float) Math.sin(a);
        }
        for (int i = 0; i < 5; i++) { // A3: inverted pentagram, first vertex pointing down
            double a = Math.PI / 2.0 + i * 2.0 * Math.PI / 5.0;
            PENTA_COS[i] = (float) Math.cos(a);
            PENTA_SIN[i] = (float) Math.sin(a);
        }
    }

    private final float dp;

    // Configuration
    int backdropMode = BD_NEURAL_MESH;
    boolean reactiveEnabled = true;
    boolean cadenceRailEnabled = true;
    // ── A3: motion ── ambient strength (0..1) and frame-rate cap for animated backdrops (0 = display rate)
    float ambientIntensity = 1f;
    int ambientFps = 30;
    private final float[] amX = new float[AMBIENT_EMBERS];
    private final float[] amY = new float[AMBIENT_EMBERS];
    private final float[] amSpeed = new float[AMBIENT_EMBERS];
    private final float[] amPhase = new float[AMBIENT_EMBERS];
    private final float[] amSize = new float[AMBIENT_EMBERS];
    private final float[] slimeColX = new float[SLIME_COLS];
    private final float[] slimeColW = new float[SLIME_COLS];
    private final float[] slimeColSpeed = new float[SLIME_COLS];
    private final float[] slimeColPhase = new float[SLIME_COLS];
    private final float[] slimeColReach = new float[SLIME_COLS];
    private final float[] scanBuf = new float[MAX_SCANLINES * 4];
    private final float[] sigilBuf = new float[24 * 4];
    private Shader cachedBandShader = null;
    private int cachedBandColor = 0;
    private Shader cachedBreathShader = null;
    private int cachedBreathPrimary = 0;
    private int cachedBreathSecondary = 0;

    // Shockwave ring pool (SoA, zero allocations)
    private final float[] waveX = new float[MAX_WAVES];
    private final float[] waveY = new float[MAX_WAVES];
    private final float[] waveAge = new float[MAX_WAVES];
    private final float[] waveMaxLife = new float[MAX_WAVES];
    private final float[] waveMaxRad = new float[MAX_WAVES];
    private final int[] waveColor = new int[MAX_WAVES];
    private final boolean[] waveAlive = new boolean[MAX_WAVES];
    private int waveCursor = 0;
    private int liveWaves = 0;

    // Micro-spark particle pool (SoA, zero allocations)
    private final float[] spX = new float[MAX_SPARKS];
    private final float[] spY = new float[MAX_SPARKS];
    private final float[] spVx = new float[MAX_SPARKS];
    private final float[] spVy = new float[MAX_SPARKS];
    private final float[] spAge = new float[MAX_SPARKS];
    private final float[] spLife = new float[MAX_SPARKS];
    private final float[] spSize = new float[MAX_SPARKS];
    private final int[] spColor = new int[MAX_SPARKS];
    private final boolean[] spAlive = new boolean[MAX_SPARKS];
    private int spCursor = 0;
    private int liveSparks = 0;
    private int sparkRngState = 0x5A17E9C3;

    // Deterministic starfield (normalized coordinates [0..1])
    private final float[] starX = new float[STAR_COUNT];
    private final float[] starY = new float[STAR_COUNT];
    private final float[] starSpeed = new float[STAR_COUNT];
    private final float[] starPhase = new float[STAR_COUNT];
    private final float[] starRadius = new float[STAR_COUNT];

    // Kinetic cadence smoothing (exponential decay)
    private float cadenceEnergy = 0f; // 0..1 normalized burst velocity
    private long lastTapMs = 0L;

    // Reusable paints & cached shaders (zero per-frame allocations)
    private final Paint pFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pGlow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix shaderMatrix = new Matrix();

    private Shader cachedAuroraShader = null;
    private int cachedAuroraPrimary = 0;
    private int cachedAuroraSecondary = 0;

    private Shader cachedChromaShader = null;
    private int cachedChromaPrimary = 0;
    private int cachedChromaSecondary = 0;

    private Shader cachedWaveShader = null;
    private int cachedWaveColor = 0;

    private Shader cachedRailShader = null;
    private int cachedRailPrimary = 0;
    private int cachedRailSecondary = 0;
    private int cachedRailCore = 0;

    RedlineDeckFx(float dp) {
        this.dp = dp;
        pFill.setStyle(Paint.Style.FILL);
        pStroke.setStyle(Paint.Style.STROKE);
        pStroke.setStrokeCap(Paint.Cap.ROUND);
        pGlow.setStyle(Paint.Style.FILL);

        // Seed deterministic parallax stars
        int s = 0x13579BDF;
        for (int i = 0; i < STAR_COUNT; i++) {
            s = xorshift(s);
            starX[i] = (s & 0xFFFF) / 65535f;
            s = xorshift(s);
            starY[i] = (s & 0xFFFF) / 65535f;
            s = xorshift(s);
            starSpeed[i] = 0.012f + ((s & 0xFF) / 255f) * 0.036f;
            s = xorshift(s);
            starPhase[i] = ((s & 0xFF) / 255f) * 6.28318f;
            starRadius[i] = (0.7f + ((i % 3) * 0.45f)) * dp;
        }
        // ── A3: motion ── deterministic ambient embers
        for (int i = 0; i < AMBIENT_EMBERS; i++) {
            s = xorshift(s);
            amX[i] = (s & 0xFFFF) / 65535f;
            s = xorshift(s);
            amY[i] = (s & 0xFFFF) / 65535f;
            s = xorshift(s);
            amSpeed[i] = 0.035f + ((s & 0xFF) / 255f) * 0.07f;
            amPhase[i] = (((s >>> 8) & 0xFF) / 255f) * 6.28318f;
            amSize[i] = (0.8f + ((s >>> 16) & 0x3) * 0.4f) * dp;
        }
        // Deterministic viscous slime drip columns
        for (int i = 0; i < SLIME_COLS; i++) {
            s = xorshift(s);
            slimeColX[i] = (i + 0.5f + (((s & 0xFF) / 255f) - 0.5f) * 0.55f) / SLIME_COLS;
            s = xorshift(s);
            slimeColW[i] = (4.5f + ((s & 0xFF) / 255f) * 5.5f) * dp;
            s = xorshift(s);
            slimeColSpeed[i] = 0.28f + ((s & 0xFF) / 255f) * 0.42f;
            slimeColPhase[i] = (((s >>> 8) & 0xFF) / 255f) * 6.28318f;
            slimeColReach[i] = 0.24f + (((s >>> 16) & 0xFF) / 255f) * 0.56f;
        }
    }

    void load(RedlinePrefs prefs) {
        if (prefs == null) return;
        backdropMode = prefs.getDeckBackdrop();
        reactiveEnabled = prefs.isDeckReactiveFx();
        cadenceRailEnabled = prefs.isCadenceRailEnabled();
        // ── A3: motion ──
        ambientIntensity = prefs.getAmbientIntensity() / 100f;
        ambientFps = RedlineMotion.fpsForIndex(prefs.getAmbientFpsIndex());
    }

    // ── A3: motion ── delay between ambient-only frames (0 = vsync)
    long ambientFrameDelayMs() {
        return ambientFps > 0 ? Math.max(1L, 1000L / ambientFps) : 0L;
    }

    /** True if the ambient backdrop itself animates every frame (prevents static deck caching). */
    boolean animatesBackdrop() {
        if (!RedlineMotion.animationsAllowed() || ambientIntensity <= 0f) return false; // A3: master switch
        return backdropMode == BD_AURORA
                || backdropMode == BD_EMBERS
                || backdropMode == BD_SIGIL
                || backdropMode == BD_SCANLINES
                || backdropMode == BD_BREATH
                || backdropMode == BD_SLIME
                || backdropMode == BD_STARFIELD
                || backdropMode == BD_CIRCUIT
                || backdropMode == BD_CHROMA;
    }

    /** True if transient shockwaves, micro-sparks, or cadence decay require another vsync frame. */
    boolean hasActiveTransients() {
        return liveWaves > 0 || liveSparks > 0 || cadenceEnergy > 0.008f;
    }

    void clearTransients() {
        for (int i = 0; i < MAX_WAVES; i++) waveAlive[i] = false;
        for (int i = 0; i < MAX_SPARKS; i++) spAlive[i] = false;
        liveWaves = 0;
        liveSparks = 0;
        cadenceEnergy = 0f;
        lastTapMs = 0L;
    }

    /** Emits a reactive energy shockwave + micro-sparks on key impact and bumps kinetic cadence. */
    void onKeyImpact(float cx, float cy, int primaryColor, int secondaryColor, float neonFactor,
                     long nowMs, boolean strong) {
        // Update exponentially-weighted typing cadence velocity
        if (cadenceRailEnabled) {
            if (lastTapMs > 0L) {
                long gap = Math.max(35L, nowMs - lastTapMs);
                float instant = Math.min(1f, 260f / gap);
                cadenceEnergy = Math.min(1f, Math.max(cadenceEnergy * 0.72f + instant * 0.36f, cadenceEnergy + 0.14f));
            } else {
                cadenceEnergy = Math.min(1f, cadenceEnergy + 0.24f);
            }
            lastTapMs = nowMs;
        }

        if (!reactiveEnabled || neonFactor <= 0.05f) return;

        // Spawn radial shockwave in fixed ring buffer
        int wIdx = waveCursor;
        waveCursor = (waveCursor + 1) % MAX_WAVES;
        if (!waveAlive[wIdx]) liveWaves++;
        waveAlive[wIdx] = true;
        waveX[wIdx] = cx;
        waveY[wIdx] = cy;
        waveAge[wIdx] = 0f;
        waveMaxLife[wIdx] = strong ? 0.36f : 0.28f;
        waveMaxRad[wIdx] = (strong ? 58f : 44f) * dp;
        waveColor[wIdx] = strong ? secondaryColor : primaryColor;

        // Spawn 4..6 crisp micro-sparks
        int count = strong ? 6 : 4;
        for (int i = 0; i < count; i++) {
            int sIdx = spCursor;
            spCursor = (spCursor + 1) % MAX_SPARKS;
            if (!spAlive[sIdx]) liveSparks++;
            spAlive[sIdx] = true;
            sparkRngState = xorshift(sparkRngState);
            int dir = (sparkRngState & 0x7FFFFFFF) % TRIG_N;
            sparkRngState = xorshift(sparkRngState);
            float spd = (55f + ((sparkRngState & 0xFF) / 255f) * (strong ? 115f : 78f)) * dp;
            spX[sIdx] = cx + COS_LUT[dir] * (4f * dp);
            spY[sIdx] = cy + SIN_LUT[dir] * (4f * dp);
            spVx[sIdx] = COS_LUT[dir] * spd;
            spVy[sIdx] = SIN_LUT[dir] * spd - (14f * dp);
            spAge[sIdx] = 0f;
            spLife[sIdx] = 0.20f + ((sparkRngState >>> 8) & 0xFF) / 255f * 0.16f;
            spSize[sIdx] = (1.3f + (i & 1) * 0.65f) * dp;
            spColor[sIdx] = ((i & 1) == 0) ? primaryColor : secondaryColor;
        }
    }

    /** Emits a lightweight spark trail pulse while glide-typing. */
    void onSwipeSpark(float x, float y, int color, float neonFactor) {
        if (!reactiveEnabled || neonFactor <= 0.1f) return;
        int sIdx = spCursor;
        spCursor = (spCursor + 1) % MAX_SPARKS;
        if (!spAlive[sIdx]) liveSparks++;
        spAlive[sIdx] = true;
        sparkRngState = xorshift(sparkRngState);
        int dir = (sparkRngState & 0x7FFFFFFF) % TRIG_N;
        float spd = (22f + ((sparkRngState & 0x7F) / 127f) * 38f) * dp;
        spX[sIdx] = x;
        spY[sIdx] = y;
        spVx[sIdx] = COS_LUT[dir] * spd;
        spVy[sIdx] = SIN_LUT[dir] * spd;
        spAge[sIdx] = 0f;
        spLife[sIdx] = 0.22f;
        spSize[sIdx] = 1.4f * dp;
        spColor[sIdx] = color;
    }

    /** Steps all active transient physics with clamped dt (seconds). */
    void step(float dt) {
        if (cadenceEnergy > 0.008f) {
            cadenceEnergy *= (float) Math.exp(-1.55f * dt);
            if (cadenceEnergy <= 0.008f) cadenceEnergy = 0f;
        }

        if (liveWaves > 0) {
            int alive = 0;
            for (int i = 0; i < MAX_WAVES; i++) {
                if (!waveAlive[i]) continue;
                waveAge[i] += dt;
                if (waveAge[i] >= waveMaxLife[i]) {
                    waveAlive[i] = false;
                } else {
                    alive++;
                }
            }
            liveWaves = alive;
        }

        if (liveSparks > 0) {
            float drag = (float) Math.exp(-5.8f * dt);
            int alive = 0;
            for (int i = 0; i < MAX_SPARKS; i++) {
                if (!spAlive[i]) continue;
                spAge[i] += dt;
                if (spAge[i] >= spLife[i]) {
                    spAlive[i] = false;
                } else {
                    spX[i] += spVx[i] * dt;
                    spY[i] += spVy[i] * dt;
                    spVx[i] *= drag;
                    spVy[i] *= drag;
                    alive++;
                }
            }
            liveSparks = alive;
        }
    }

    /**
     * Draws the chassis ambient backdrop over {@code deckArea}.
     * Safe for static RenderNode recording when backdropMode is BD_PURE_OLED or BD_NEURAL_MESH.
     */
    void drawBackdrop(Canvas c, float left, float top, float right, float bottom,
                      RedlineTheme theme, float neonFactor, long nowMs) {
        if (backdropMode == BD_PURE_OLED || theme == null) return;
        float w = right - left;
        float h = bottom - top;
        if (w <= 4f || h <= 4f) return;

        float nf = Math.max(0.18f, neonFactor) * ambientIntensity; // A3: intensity slider
        if (nf <= 0.005f) return;
        if (!RedlineMotion.animationsAllowed()) nowMs = 0L; // A3: animations off -> one frozen pose
        int primary = theme.accentPrimary;
        int secondary = theme.accentSecondary;

        switch (backdropMode) {
            case BD_NEURAL_MESH:
                drawNeuralMesh(c, left, top, right, bottom, primary, secondary, theme.isLight, nf);
                break;
            case BD_AURORA:
                drawAuroraHorizon(c, left, top, right, bottom, primary, secondary, theme.isLight, nf, nowMs);
                break;
            case BD_STARFIELD:
                drawStarfield(c, left, top, right, bottom, primary, secondary, theme, nf, nowMs);
                break;
            case BD_CIRCUIT:
                drawPulseCircuit(c, left, top, right, bottom, primary, secondary, theme.isLight, nf, nowMs);
                break;
            case BD_CHROMA:
                drawChromaMatrix(c, left, top, right, bottom, primary, secondary, theme.isLight, nf, nowMs);
                break;
            // ── A3: motion ──
            case BD_EMBERS:
                drawAmbientEmbers(c, left, top, right, bottom, primary, theme.neonCore, theme.isLight, nf, nowMs);
                break;
            case BD_SIGIL:
                drawSigilRotation(c, left, top, right, bottom, primary, secondary, theme.isLight, nf, nowMs);
                break;
            case BD_SCANLINES:
                drawScanlines(c, left, top, right, bottom, primary, theme.neonCore, theme.isLight, nf, nowMs);
                break;
            case BD_BREATH:
                drawBreathingGlow(c, left, top, right, bottom, primary, secondary, theme.isLight, nf, nowMs);
                break;
            case BD_SLIME:
                drawSlimeDrip(c, left, top, right, bottom, primary, secondary, theme.neonCore, theme.isLight, nf, nowMs);
                break;
            default:
                break;
        }
    }

    private void drawNeuralMesh(Canvas c, float l, float t, float r, float b,
                                int primary, int secondary, boolean isLight, float nf) {
        float w = r - l;
        float h = b - t;
        float cell = 24f * dp;
        int gridAlpha = Math.round((isLight ? 16 : 24) * nf);
        pStroke.setShader(null);
        pStroke.setStrokeWidth(Math.max(1f, 0.7f * dp));
        pStroke.setColor(RedlineTheme.withAlpha(primary, gridAlpha));

        for (float x = l + cell * 0.5f; x < r; x += cell) {
            c.drawLine(x, t, x, b, pStroke);
        }
        for (float y = t + cell * 0.5f; y < b; y += cell) {
            c.drawLine(l, y, r, y, pStroke);
        }

        // Precision intersection nodes (every 2nd grid point)
        pFill.setShader(null);
        pFill.setColor(RedlineTheme.withAlpha(secondary, Math.round((isLight ? 24 : 44) * nf)));
        float nodeR = 1.1f * dp;
        float step2 = cell * 2f;
        for (float y = t + cell * 0.5f; y < b; y += step2) {
            for (float x = l + cell * 0.5f; x < r; x += step2) {
                c.drawCircle(x, y, nodeR, pFill);
            }
        }

        // Subtle tactical corner brackets framing the keyboard chassis
        drawCornerReticles(c, l + 3f * dp, t + 3f * dp, r - 3f * dp, b - 3f * dp,
                RedlineTheme.withAlpha(primary, Math.round((isLight ? 52 : 85) * nf)), 8f * dp);

        // Soft upper horizon bloom
        ensureAuroraShader(primary, secondary);
        shaderMatrix.setScale(w, h * 0.42f);
        shaderMatrix.postTranslate(l, t);
        cachedAuroraShader.setLocalMatrix(shaderMatrix);
        pGlow.setShader(cachedAuroraShader);
        pGlow.setAlpha(Math.round((isLight ? 22 : 42) * nf));
        c.drawRect(l, t, r, t + h * 0.42f, pGlow);
        pGlow.setShader(null);
    }

    private void drawAuroraHorizon(Canvas c, float l, float t, float r, float b,
                                   int primary, int secondary, boolean isLight, float nf, long nowMs) {
        float w = r - l;
        float h = b - t;
        float phase = (nowMs % 9000L) / 9000f * 6.28318f;

        ensureAuroraShader(primary, secondary);
        float driftX = (float) Math.sin(phase) * w * 0.16f;
        shaderMatrix.setScale(w * 1.25f, h * 0.72f);
        shaderMatrix.postTranslate(l - w * 0.125f + driftX, t);
        cachedAuroraShader.setLocalMatrix(shaderMatrix);
        pGlow.setShader(cachedAuroraShader);
        pGlow.setAlpha(Math.round((isLight ? 36 : 74) * nf));
        c.drawRect(l, t, r, b, pGlow);
        pGlow.setShader(null);

        // Two counter-drifting soft plasma wave bands
        pStroke.setShader(null);
        float bandY1 = t + h * (0.28f + 0.08f * (float) Math.sin(phase));
        float bandY2 = t + h * (0.66f + 0.08f * (float) Math.cos(phase * 1.3f));
        pStroke.setStrokeWidth(16f * dp);
        pStroke.setColor(RedlineTheme.withAlpha(primary, Math.round((isLight ? 12 : 24) * nf)));
        c.drawLine(l, bandY1, r, bandY1 + 14f * dp * (float) Math.cos(phase), pStroke);
        pStroke.setStrokeWidth(12f * dp);
        pStroke.setColor(RedlineTheme.withAlpha(secondary, Math.round((isLight ? 10 : 20) * nf)));
        c.drawLine(l, bandY2, r, bandY2 - 12f * dp * (float) Math.sin(phase), pStroke);
    }

    private void drawStarfield(Canvas c, float l, float t, float r, float b,
                               int primary, int secondary, RedlineTheme theme, float nf, long nowMs) {
        boolean isLight = theme.isLight;
        float w = r - l;
        float h = b - t;
        float timeSec = (nowMs % 100000L) / 1000f;
        pFill.setShader(null);

        for (int i = 0; i < STAR_COUNT; i++) {
            float sx = l + ((starX[i] + timeSec * starSpeed[i]) % 1.0f) * w;
            float sy = t + starY[i] * h;
            float twinkle = 0.45f + 0.55f * (float) Math.sin(timeSec * 2.6f + starPhase[i]);
            int starTone = theme.primaryText;
            int col = (i % 5 == 0) ? primary : ((i % 5 == 1) ? secondary : starTone); // A3: theme token, no hard-coded white
            int alpha = Math.round((isLight ? 60 : 120) * nf * twinkle);
            pFill.setColor(RedlineTheme.withAlpha(col, alpha));
            c.drawCircle(sx, sy, starRadius[i], pFill);
        }
    }

    private void drawPulseCircuit(Canvas c, float l, float t, float r, float b,
                                  int primary, int secondary, boolean isLight, float nf, long nowMs) {
        float w = r - l;
        float h = b - t;
        float timeSec = (nowMs % 60000L) / 1000f;

        pStroke.setShader(null);
        pStroke.setStrokeWidth(Math.max(1f, 0.9f * dp));
        int traceAlpha = Math.round((isLight ? 22 : 34) * nf);
        pStroke.setColor(RedlineTheme.withAlpha(primary, traceAlpha));

        // 4 horizontal bus lines with stepped PCB dog-legs
        for (int row = 1; row <= 4; row++) {
            float y = t + h * (row / 5f);
            float bendX = l + w * (0.20f + 0.18f * row);
            float jog = ((row & 1) == 0 ? 5f : -5f) * dp;
            c.drawLine(l, y, bendX, y, pStroke);
            c.drawLine(bendX, y, bendX + 8f * dp, y + jog, pStroke);
            c.drawLine(bendX + 8f * dp, y + jog, r, y + jog, pStroke);
        }

        // Traveling neon signal pulses along the circuit buses
        pFill.setShader(null);
        for (int i = 0; i < PULSE_COUNT; i++) {
            int row = (i % 4) + 1;
            float y = t + h * (row / 5f);
            float bendX = l + w * (0.20f + 0.18f * row);
            float jog = ((row & 1) == 0 ? 5f : -5f) * dp;
            float frac = (timeSec * (0.22f + 0.06f * (i % 3)) + i * 0.17f) % 1f;
            float px = l + frac * w;
            float py = (px < bendX) ? y : ((px < bendX + 8f * dp) ? y + jog * ((px - bendX) / (8f * dp)) : y + jog);
            int col = ((i & 1) == 0) ? primary : secondary;

            pStroke.setStrokeWidth(2.4f * dp);
            pStroke.setColor(RedlineTheme.withAlpha(col, Math.round((isLight ? 95 : 155) * nf)));
            c.drawLine(Math.max(l, px - 18f * dp), py, px, py, pStroke);
            pFill.setColor(RedlineTheme.withAlpha(col, Math.round(220 * nf)));
            c.drawCircle(px, py, 2.2f * dp, pFill);
        }
    }

    private void drawChromaMatrix(Canvas c, float l, float t, float r, float b,
                                  int primary, int secondary, boolean isLight, float nf, long nowMs) {
        float w = r - l;
        float h = b - t;
        float drift = ((nowMs % 7500L) / 7500f) * w;

        ensureChromaShader(primary, secondary);
        shaderMatrix.setScale(w * 0.9f, h);
        shaderMatrix.postTranslate(l + drift, t);
        cachedChromaShader.setLocalMatrix(shaderMatrix);
        pGlow.setShader(cachedChromaShader);
        pGlow.setAlpha(Math.round((isLight ? 24 : 52) * nf));
        c.drawRect(l, t, r, b, pGlow);
        pGlow.setShader(null);
    }

    // ── A3: motion ── ambient occult backdrops (all bounded, zero allocation once shaders are cached)

    /** 28 embers rising with a sine sway; 2 draw ops each = 56 ops/frame. */
    private void drawAmbientEmbers(Canvas c, float l, float t, float r, float b,
                                   int primary, int core, boolean isLight, float nf, long nowMs) {
        float w = r - l, h = b - t;
        float sec = (nowMs % 600000L) / 1000f;
        pFill.setShader(null);
        for (int i = 0; i < AMBIENT_EMBERS; i++) {
            float yf = amY[i] - sec * amSpeed[i];
            yf -= (float) Math.floor(yf);                    // wrap 0..1, rising
            float sway = (float) Math.sin(sec * 0.8f + amPhase[i]) * 0.018f;
            float xf = amX[i] + sway;
            float x = l + (xf - (float) Math.floor(xf)) * w;
            float y = t + yf * h;
            float life = Math.min(1f, yf * 3f);              // fade out near the top edge
            float flick = 0.6f + 0.4f * (float) Math.sin(sec * 5.3f + amPhase[i] * 3f);
            int a = Math.round((isLight ? 70 : 150) * nf * life * flick);
            if (a <= 3) continue;
            pFill.setColor(RedlineTheme.withAlpha(primary, a / 4));
            c.drawCircle(x, y, amSize[i] * 3f, pFill);
            pFill.setColor(RedlineTheme.withAlpha((i % 4 == 0) ? core : primary, a));
            c.drawCircle(x, y, amSize[i], pFill);
        }
    }

    /** Slowly rotating inverted pentagram in a double ring + counter-rotating ticks; 9 draw ops/frame. */
    private void drawSigilRotation(Canvas c, float l, float t, float r, float b,
                                   int primary, int secondary, boolean isLight, float nf, long nowMs) {
        float w = r - l, h = b - t;
        float cx = l + w * 0.5f, cy = t + h * 0.52f;
        float rad = Math.min(w, h) * 0.40f;
        double rot = (nowMs % 120000L) / 120000.0 * Math.PI * 2.0;   // one turn / 120 s
        double counter = -(nowMs % 90000L) / 90000.0 * Math.PI * 2.0; // ticks: one turn / 90 s
        float pulse = 0.8f + 0.2f * (float) Math.sin((nowMs % 6000L) / 6000.0 * Math.PI * 2.0);
        int a = Math.round((isLight ? 26 : 46) * nf * pulse);
        float cr = (float) Math.cos(rot), sr = (float) Math.sin(rot);
        int o = 0;
        for (int k = 0; k < 5; k++) {
            int j = (k * 2) % 5, j2 = (k * 2 + 2) % 5;
            sigilBuf[o++] = cx + (PENTA_COS[j] * cr - PENTA_SIN[j] * sr) * rad;
            sigilBuf[o++] = cy + (PENTA_COS[j] * sr + PENTA_SIN[j] * cr) * rad;
            sigilBuf[o++] = cx + (PENTA_COS[j2] * cr - PENTA_SIN[j2] * sr) * rad;
            sigilBuf[o++] = cy + (PENTA_COS[j2] * sr + PENTA_SIN[j2] * cr) * rad;
        }
        pStroke.setShader(null);
        pStroke.setStrokeWidth(Math.max(1f, 1.1f * dp));
        pStroke.setColor(RedlineTheme.withAlpha(primary, a));
        c.drawLines(sigilBuf, 0, 20, pStroke);
        c.drawCircle(cx, cy, rad, pStroke);
        pStroke.setColor(RedlineTheme.withAlpha(secondary, Math.round(a * 0.7f)));
        c.drawCircle(cx, cy, rad * 1.16f, pStroke);
        float cc = (float) Math.cos(counter), sc = (float) Math.sin(counter);
        o = 0;
        for (int k = 0; k < 24; k++) {
            double ang = k * (Math.PI / 12.0);
            float ux = (float) Math.cos(ang), uy = (float) Math.sin(ang);
            float rx = ux * cc - uy * sc, ry = ux * sc + uy * cc;
            float r0 = rad * 1.03f, r1 = rad * ((k % 3 == 0) ? 1.14f : 1.09f);
            sigilBuf[o++] = cx + rx * r0;
            sigilBuf[o++] = cy + ry * r0;
            sigilBuf[o++] = cx + rx * r1;
            sigilBuf[o++] = cy + ry * r1;
        }
        c.drawLines(sigilBuf, 0, 96, pStroke);
        pFill.setShader(null);
        pFill.setColor(RedlineTheme.withAlpha(primary, Math.round(a * 1.4f)));
        for (int k = 0; k < 5; k++) {
            c.drawCircle(cx + (PENTA_COS[k] * cr - PENTA_SIN[k] * sr) * rad,
                    cy + (PENTA_COS[k] * sr + PENTA_SIN[k] * cr) * rad, 1.8f * dp, pFill);
        }
    }

    /** CRT scanlines every 3dp (one drawLines call, <= 200 lines) + one sweeping band; 2 draw ops/frame. */
    private void drawScanlines(Canvas c, float l, float t, float r, float b,
                               int primary, int core, boolean isLight, float nf, long nowMs) {
        float h = b - t;
        float pitch = Math.max(2f, 3f * dp);
        int n = 0;
        for (float y = t + pitch * 0.5f; y < b && n < MAX_SCANLINES; y += pitch) {
            int o = n * 4;
            scanBuf[o] = l;
            scanBuf[o + 1] = y;
            scanBuf[o + 2] = r;
            scanBuf[o + 3] = y;
            n++;
        }
        pStroke.setShader(null);
        pStroke.setStrokeWidth(Math.max(1f, 0.6f * dp));
        pStroke.setColor(RedlineTheme.withAlpha(primary, Math.round((isLight ? 14 : 22) * nf)));
        c.drawLines(scanBuf, 0, n * 4, pStroke);
        float bandH = 22f * dp;
        float by = t - bandH + ((nowMs % 5200L) / 5200f) * (h + bandH);
        ensureBandShader(core);
        shaderMatrix.setScale(1f, bandH);
        shaderMatrix.postTranslate(0f, by);
        cachedBandShader.setLocalMatrix(shaderMatrix);
        pGlow.setShader(cachedBandShader);
        pGlow.setAlpha(Math.round((isLight ? 30 : 54) * nf));
        c.drawRect(l, Math.max(t, by), r, Math.min(b, by + bandH), pGlow);
        pGlow.setShader(null);
    }

    /** Soft radial glow from below that breathes on a 5.2 s smoothstepped cosine cycle; 2 draw ops/frame. */
    private void drawBreathingGlow(Canvas c, float l, float t, float r, float b,
                                   int primary, int secondary, boolean isLight, float nf, long nowMs) {
        float w = r - l, h = b - t;
        float ph = (nowMs % 5200L) / 5200f;
        float breath = 0.5f - 0.5f * (float) Math.cos(ph * 6.28318f);
        breath = breath * breath * (3f - 2f * breath);       // smoothstep: lingers at full inhale/exhale
        ensureBreathShader(primary, secondary);
        shaderMatrix.setScale(w * (0.55f + 0.08f * breath), h * (0.9f + 0.2f * breath));
        shaderMatrix.postTranslate(l + w * 0.5f, b);
        cachedBreathShader.setLocalMatrix(shaderMatrix);
        pGlow.setShader(cachedBreathShader);
        pGlow.setAlpha(Math.round((isLight ? 24 : 40 + 70 * breath) * nf));
        c.drawRect(l, t, r, b, pGlow);
        pGlow.setShader(null);
        pFill.setShader(null);
        pFill.setColor(RedlineTheme.withAlpha(primary, Math.round((30 + 90 * breath) * nf)));
        c.drawRect(l, b - Math.max(1f, dp), r, b, pFill);
    }

    private void drawSlimeDrip(Canvas c, float l, float t, float r, float b,
                               int primary, int secondary, int core, boolean isLight, float nf, long nowMs) {
        float w = r - l;
        float h = b - t;
        float sec = (nowMs % 600000L) / 1000f;
        int baseAlpha = Math.round((isLight ? 52 : 84) * nf);
        int sheenAlpha = Math.round((isLight ? 70 : 120) * nf);
        int rimAlpha = Math.round((isLight ? 95 : 155) * nf);

        // Viscous ceiling band along top of deck
        pFill.setShader(null);
        pFill.setColor(RedlineTheme.withAlpha(primary, Math.round(baseAlpha * 0.72f)));
        c.drawRect(l, t, r, t + 5.5f * dp, pFill);

        pStroke.setShader(null);
        pStroke.setStrokeCap(Paint.Cap.ROUND);
        for (int i = 0; i < SLIME_COLS; i++) {
            float x = l + slimeColX[i] * w;
            float wave = 0.5f + 0.5f * (float) Math.sin(sec * slimeColSpeed[i] + slimeColPhase[i]);
            // Slow viscous hang + gentle swell at the bottom of the cycle
            float drop = h * slimeColReach[i] * (0.42f + 0.58f * wave * wave);
            float bw = slimeColW[i];
            int col = (i % 3 == 0) ? secondary : primary;

            // Soft outer ooze glow
            pStroke.setStrokeWidth(bw * 1.45f);
            pStroke.setColor(RedlineTheme.withAlpha(col, baseAlpha / 3));
            c.drawLine(x, t + 2f * dp, x, t + drop, pStroke);

            // Main viscous strand
            pStroke.setStrokeWidth(bw * 0.76f);
            pStroke.setColor(RedlineTheme.withAlpha(col, baseAlpha));
            c.drawLine(x, t + 2f * dp, x, t + drop, pStroke);

            // Bulbous teardrop tip
            float tipR = bw * (0.58f + 0.22f * wave);
            pFill.setColor(RedlineTheme.withAlpha(col, rimAlpha));
            c.drawCircle(x, t + drop, tipR, pFill);

            // Glossy wet specular bead on the tip
            pFill.setColor(RedlineTheme.withAlpha(core, sheenAlpha));
            c.drawCircle(x - tipR * 0.28f, t + drop - tipR * 0.28f, Math.max(1f * dp, tipR * 0.32f), pFill);
        }
    }

    private void ensureBandShader(int color) {
        if (cachedBandShader != null && cachedBandColor == color) return;
        cachedBandColor = color;
        cachedBandShader = new LinearGradient(0f, 0f, 0f, 1f,
                new int[]{0x00000000, RedlineTheme.withAlpha(color, 200), 0x00000000},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
    }

    private void ensureBreathShader(int primary, int secondary) {
        if (cachedBreathShader != null && cachedBreathPrimary == primary && cachedBreathSecondary == secondary) return;
        cachedBreathPrimary = primary;
        cachedBreathSecondary = secondary;
        cachedBreathShader = new RadialGradient(0f, 0f, 1f,
                new int[]{RedlineTheme.withAlpha(primary, 255), RedlineTheme.withAlpha(secondary, 90), 0x00000000},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
    }

    /**
     * Draws live shockwave rings & radial sub-chassis glow beneath keys (or over deck gutters).
     */
    void drawReactiveUnderlay(Canvas c, float neonFactor) {
        if (!reactiveEnabled || liveWaves == 0 || neonFactor <= 0.05f) return;

        for (int i = 0; i < MAX_WAVES; i++) {
            if (!waveAlive[i]) continue;
            float t = waveAge[i] / waveMaxLife[i];
            if (t >= 1f) continue;
            float inv = 1f - t;
            float easeOut = 1f - inv * inv * inv;
            float rad = 10f * dp + (waveMaxRad[i] - 10f * dp) * easeOut;
            float alphaFrac = inv * inv * neonFactor;
            int col = waveColor[i];

            // Soft radial sub-glow (GPU RadialGradient scaled via Matrix, zero allocations)
            ensureWaveShader(col);
            shaderMatrix.setScale(rad, rad);
            shaderMatrix.postTranslate(waveX[i], waveY[i]);
            cachedWaveShader.setLocalMatrix(shaderMatrix);
            pGlow.setShader(cachedWaveShader);
            pGlow.setAlpha(Math.round(92 * alphaFrac));
            c.drawCircle(waveX[i], waveY[i], rad, pGlow);
            pGlow.setShader(null);

            // Crisp expanding wavefront ring
            pStroke.setShader(null);
            pStroke.setStrokeWidth(Math.max(1f, (2.2f * inv + 0.6f) * dp));
            pStroke.setColor(RedlineTheme.withAlpha(col, Math.round(165 * alphaFrac)));
            c.drawCircle(waveX[i], waveY[i], rad * 0.85f, pStroke);
        }
    }

    /** Draws crisp micro-sparks on top of the deck layer. */
    void drawSparksOverlay(Canvas c, float neonFactor) {
        if (!reactiveEnabled || liveSparks == 0 || neonFactor <= 0.05f) return;

        pFill.setShader(null);
        for (int i = 0; i < MAX_SPARKS; i++) {
            if (!spAlive[i]) continue;
            float t = spAge[i] / spLife[i];
            if (t >= 1f) continue;
            float inv = 1f - t;
            int alpha = Math.round(230 * inv * inv * neonFactor);
            if (alpha <= 4) continue;
            float sz = spSize[i] * (0.45f + 0.55f * inv);
            pFill.setColor(RedlineTheme.withAlpha(spColor[i], alpha));
            c.drawRect(spX[i] - sz, spY[i] - sz, spX[i] + sz, spY[i] + sz, pFill);
        }
    }

    /**
     * Draws the top OMEGA precision kinetic cadence laser rail across {@code toolbarRect}.
     */
    void drawCadenceRail(Canvas c, RectF toolbarRect, RedlineTheme theme, float neonFactor,
                         boolean voiceListening, boolean incognito) {
        if (theme == null || toolbarRect.isEmpty()) return;
        float railH = 2.2f * dp;
        float w = toolbarRect.width();

        // Base hairline channel
        pFill.setShader(null);
        pFill.setColor(theme.dividerColor);
        c.drawRect(toolbarRect.left, toolbarRect.top, toolbarRect.right, toolbarRect.top + dp, pFill);

        // Accent segment (expands dynamically with typing cadence velocity when enabled)
        float baseFrac = voiceListening ? 1.0f : (cadenceRailEnabled ? (0.14f + 0.86f * cadenceEnergy) : 0.14f);
        float segW = Math.min(w, Math.max(42f * dp, w * baseFrac));

        ensureRailShader(theme.accentPrimary, theme.accentSecondary, theme.neonCore);
        shaderMatrix.setScale(Math.max(1f, segW), 1f);
        shaderMatrix.postTranslate(toolbarRect.left, toolbarRect.top);
        cachedRailShader.setLocalMatrix(shaderMatrix);
        pGlow.setShader(cachedRailShader);
        pGlow.setAlpha(Math.round(Math.max(0.45f, neonFactor) * 255));
        c.drawRect(toolbarRect.left, toolbarRect.top, toolbarRect.left + segW, toolbarRect.top + railH, pGlow);
        pGlow.setShader(null);

        // Glowing leading tip dot when kinetic cadence is active
        if (cadenceRailEnabled && cadenceEnergy > 0.05f && !voiceListening) {
            float tipX = toolbarRect.left + segW;
            pFill.setColor(RedlineTheme.withAlpha(theme.neonCore, Math.round(235 * Math.min(1f, cadenceEnergy * 1.4f))));
            c.drawCircle(tipX, toolbarRect.top + railH * 0.5f, 2.2f * dp, pFill);
        }

        // Right-hand tactical status LED pips
        int pip1 = incognito ? theme.accentSecondary : theme.accentPrimary;
        int pip2 = voiceListening ? theme.accentPrimary : theme.accentSecondary;
        pFill.setColor(pip1);
        c.drawRect(toolbarRect.right - 15f * dp, toolbarRect.top, toolbarRect.right - 10f * dp, railH, pFill);
        pFill.setColor(pip2);
        c.drawRect(toolbarRect.right - 8f * dp, toolbarRect.top, toolbarRect.right - 4f * dp, railH, pFill);
    }

    /** Utility: draws crisp 4-corner aerospace HUD brackets inside a rect. */
    void drawCornerReticles(Canvas c, float l, float t, float r, float b, int color, float armLen) {
        float arm = Math.min(armLen, Math.min((r - l) * 0.25f, (b - t) * 0.25f));
        if (arm <= 1f) return;
        pStroke.setShader(null);
        pStroke.setStrokeWidth(Math.max(1f, 1.15f * dp));
        pStroke.setColor(color);
        // Top-left
        c.drawLine(l, t + arm, l, t, pStroke);
        c.drawLine(l, t, l + arm, t, pStroke);
        // Top-right
        c.drawLine(r - arm, t, r, t, pStroke);
        c.drawLine(r, t, r, t + arm, pStroke);
        // Bottom-left
        c.drawLine(l, b - arm, l, b, pStroke);
        c.drawLine(l, b, l + arm, b, pStroke);
        // Bottom-right
        c.drawLine(r - arm, b, r, b, pStroke);
        c.drawLine(r, b - arm, r, b, pStroke);
    }

    private void ensureAuroraShader(int primary, int secondary) {
        if (cachedAuroraShader != null && cachedAuroraPrimary == primary && cachedAuroraSecondary == secondary) {
            return;
        }
        cachedAuroraPrimary = primary;
        cachedAuroraSecondary = secondary;
        cachedAuroraShader = new LinearGradient(
                0f, 0f, 1f, 1f,
                new int[]{
                        RedlineTheme.withAlpha(primary, 155),
                        RedlineTheme.withAlpha(secondary, 95),
                        0x00000000
                },
                new float[]{0f, 0.45f, 1f},
                Shader.TileMode.CLAMP);
    }

    private void ensureChromaShader(int primary, int secondary) {
        if (cachedChromaShader != null && cachedChromaPrimary == primary && cachedChromaSecondary == secondary) {
            return;
        }
        cachedChromaPrimary = primary;
        cachedChromaSecondary = secondary;
        cachedChromaShader = new LinearGradient(
                0f, 0f, 1f, 0.55f,
                new int[]{
                        RedlineTheme.withAlpha(primary, 120),
                        RedlineTheme.withAlpha(secondary, 110),
                        RedlineTheme.withAlpha(RedlineTheme.mix(primary, secondary, 0.5f), 0x55), // A1: was hard-coded violet
                        RedlineTheme.withAlpha(primary, 120)
                },
                null,
                Shader.TileMode.MIRROR);
    }

    private void ensureWaveShader(int color) {
        if (cachedWaveShader != null && cachedWaveColor == color) return;
        cachedWaveColor = color;
        cachedWaveShader = new RadialGradient(
                0f, 0f, 1f,
                new int[]{
                        RedlineTheme.withAlpha(color, 185),
                        RedlineTheme.withAlpha(color, 65),
                        0x00000000
                },
                new float[]{0f, 0.52f, 1f},
                Shader.TileMode.CLAMP);
    }

    private void ensureRailShader(int primary, int secondary, int core) {
        if (cachedRailShader != null && cachedRailPrimary == primary
                && cachedRailSecondary == secondary && cachedRailCore == core) {
            return;
        }
        cachedRailPrimary = primary;
        cachedRailSecondary = secondary;
        cachedRailCore = core;
        cachedRailShader = new LinearGradient(
                0f, 0f, 1f, 0f,
                new int[]{primary, secondary, core},
                new float[]{0f, 0.72f, 1f},
                Shader.TileMode.CLAMP);
    }

    private static int xorshift(int x) {
        x ^= (x << 13);
        x ^= (x >>> 17);
        x ^= (x << 5);
        return x;
    }
}
