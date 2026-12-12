package dev.redline.keyboard;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.SparseArray;

import java.util.Random;

/**
 * Key Studio v4.0.0 APEX renderer: shape, texture, shadow, spacing, border and press effects for every keycap.
 * Shared by the keyboard and the live preview in Settings so both always match with zero-jank GPU performance.
 * Defaults reproduce the classic Redline look (cut corners, flat edge, solid fill).
 */
final class KeySkin {
    static final String[] SHAPES = {"Redline cut", "Rounded", "Capsule", "Sharp square", "Octagon",
            "Slanted", "Orb", "Tab top", "Crest", "Saturn hexagon", "Black cube", "Pixel step", "Coffin",
            "Sigil notch", "Shield", "Apex squircle", "Cyber chamfer", "Tactical notch", "Diamond prism"};
    static final String[] TEXTURES = {"Solid", "Gloss", "Gradient", "Carbon fiber", "Brushed metal",
            "Scanlines", "Dot mesh", "Grain", "Frosted glass", "Holographic", "Ember", "Ectoplasm",
            "Saturn rings", "Cube facets", "Pixel dither", "Hex lattice", "Void core",
            "Liquid glass", "Anodized alloy", "OLED rimlight",
            "Prism glass", "Obsidian circuit", "Quantum weave", "Plasma core", "Living slime"};
    static final String[] SHADOWS = {"None", "Flat edge", "Soft drop", "Long shadow", "3D keycap",
            "Neon halo", "Floating", "Inner carve", "Sculpted PBT"};
    static final String[] PRESS_FX = {"Discharge", "Spirit ripple", "Flash", "Sink only", "Soul burst", "Ring pulse", "Glitch",
            "Pixel shatter", "Cube implode", "Shockwave", "Chromatic split", "Arc bolt",
            "Sigil flash", "Slime splat"}; // A3: motion + Slime FX

    static final int SH_CUT = 0, SH_ROUND = 1, SH_CAPSULE = 2, SH_SQUARE = 3, SH_OCTAGON = 4, SH_SLANT = 5,
            SH_ORB = 6, SH_TAB = 7, SH_CREST = 8, SH_HEX = 9, SH_CUBE = 10, SH_PIXEL = 11, SH_COFFIN = 12,
            SH_NOTCH = 13, SH_SHIELD = 14, SH_SQUIRCLE = 15, SH_BEVEL_PRO = 16, SH_PILL_NOTCH = 17, SH_PRISM = 18;
    static final int TX_SOLID = 0, TX_GLOSS = 1, TX_GRADIENT = 2, TX_CARBON = 3, TX_BRUSHED = 4, TX_SCAN = 5,
            TX_DOTS = 6, TX_GRAIN = 7, TX_GLASS = 8, TX_HOLO = 9, TX_EMBER = 10, TX_ECTO = 11,
            TX_RINGS = 12, TX_FACETS = 13, TX_DITHER = 14, TX_HEXNET = 15, TX_VOID = 16,
            TX_LIQUID_GLASS = 17, TX_ANODIZED = 18, TX_RIMLIGHT = 19,
            TX_PRISM_GLASS = 20, TX_OBSIDIAN_CIRCUIT = 21, TX_QUANTUM_WEAVE = 22, TX_PLASMA_CORE = 23,
            TX_SLIME = 24;
    static final int SD_NONE = 0, SD_FLAT = 1, SD_SOFT = 2, SD_LONG = 3, SD_3D = 4, SD_NEON = 5,
            SD_FLOAT = 6, SD_INNER = 7, SD_SCULPTED = 8;
    static final int FX_DISCHARGE = 0, FX_RIPPLE = 1, FX_FLASH = 2, FX_SINK = 3, FX_BURST = 4, FX_RING = 5, FX_GLITCH = 6,
            FX_SHATTER = 7, FX_IMPLODE = 8, FX_SHOCKWAVE = 9, FX_PRISM_SPLIT = 10, FX_ARC_BOLT = 11,
            FX_SIGIL = 12, FX_SLIME = 13; // A3: motion + Slime FX

    /** Swatches for the colour override pickers (0 = use theme). */
    static final int[] SWATCHES = {0, 0xFF000000, 0xFF0B0B10, 0xFF1A1A22, 0xFF2B2B36, 0xFF3D3D4C,
            0xFFFFFFFF, 0xFFC8D4EC, 0xFF14080D, 0xFF3A0A14, 0xFF7A0F24, 0xFFFF2442, 0xFFFF6B8A,
            0xFFFF8A1C, 0xFFFFE03A, 0xFFB6FF3A, 0xFF3DFF7A, 0xFF0D3B26, 0xFF29E8FF, 0xFF0B3A52,
            0xFF4A7DFF, 0xFF161E4A, 0xFFB44DFF, 0xFF2A0F4A, 0xFFFF3FD5, 0xFF4A0A3A};
    static final String[] SWATCH_NAMES = {"Theme default", "Pure black", "Void", "Graphite", "Gunmetal",
            "Slate", "White", "Silver", "Blood night", "Oxblood", "Crimson deep", "Rosso", "Rose",
            "Orange", "Gold", "Lime", "Toxic green", "Moss", "Cyan", "Abyss teal", "Electric blue",
            "Midnight", "Violet", "Deep violet", "Magenta", "Plum"};

    /** One-tap looks: shape, texture, amount, shadow, depth, gap, border, press fx, sweep. */
    static final String[] PRESETS = {"Omega Sovereign", "Axiom Precision", "Reactor Core", "Quantum Stealth",
            "Redline Classic", "Phantom Glass", "Ectoplasm Wraith", "Hellforge",
            "Holo Revenant", "Carbon Racer", "Obsidian Rune", "Neon Seance", "Bone Orbs", "Throne of Saturn",
            "Black Cube", "Arcade Pixel", "Crypt Coffin", "Enochian Sigil",
            "Apex Liquid", "Machined Alloy", "OLED Rimlight", "Sculpted PBT", "Aegis Shield", "Void Singularity",
            "Toxic Slime"};
    private static final int[][] PRESET_VALUES = {
            {SH_BEVEL_PRO, TX_PRISM_GLASS, 84, SD_NEON, 3, 2, 2, FX_SHOCKWAVE, 1},
            {SH_SQUIRCLE, TX_OBSIDIAN_CIRCUIT, 78, SD_SCULPTED, 3, 1, 2, FX_PRISM_SPLIT, 1},
            {SH_PRISM, TX_PLASMA_CORE, 82, SD_3D, 4, 2, 2, FX_ARC_BOLT, 0},
            {SH_PILL_NOTCH, TX_QUANTUM_WEAVE, 74, SD_FLOAT, 4, 1, 1, FX_DISCHARGE, 0},
            {SH_CUT, TX_SOLID, 55, SD_FLAT, 2, 0, 2, FX_DISCHARGE, 0},
            {SH_ROUND, TX_GLASS, 70, SD_FLOAT, 4, 1, 1, FX_RIPPLE, 1},
            {SH_CAPSULE, TX_ECTO, 75, SD_NEON, 3, 1, 1, FX_RIPPLE, 1},
            {SH_OCTAGON, TX_EMBER, 80, SD_3D, 4, 1, 2, FX_BURST, 0},
            {SH_CAPSULE, TX_HOLO, 60, SD_FLOAT, 5, 2, 1, FX_RIPPLE, 1},
            {SH_ROUND, TX_CARBON, 70, SD_3D, 3, 0, 1, FX_FLASH, 0},
            {SH_SQUARE, TX_GRAIN, 65, SD_INNER, 3, 1, 1, FX_SINK, 0},
            {SH_SLANT, TX_SCAN, 55, SD_NEON, 3, 1, 2, FX_BURST, 1},
            {SH_ORB, TX_GLOSS, 70, SD_SOFT, 4, 1, 1, FX_RIPPLE, 0},
            {SH_HEX, TX_RINGS, 70, SD_NEON, 3, 1, 1, FX_RING, 1},
            {SH_CUBE, TX_FACETS, 80, SD_3D, 4, 1, 1, FX_IMPLODE, 0},
            {SH_PIXEL, TX_DITHER, 60, SD_FLAT, 3, 1, 2, FX_SHATTER, 0},
            {SH_COFFIN, TX_GRAIN, 70, SD_INNER, 3, 1, 1, FX_GLITCH, 0},
            {SH_NOTCH, TX_HEXNET, 65, SD_NEON, 3, 1, 1, FX_RING, 1},
            {SH_SQUIRCLE, TX_LIQUID_GLASS, 80, SD_FLOAT, 4, 2, 1, FX_RIPPLE, 1},
            {SH_SQUIRCLE, TX_ANODIZED, 72, SD_SCULPTED, 3, 1, 1, FX_SINK, 0},
            {SH_SQUIRCLE, TX_RIMLIGHT, 85, SD_NEON, 2, 2, 2, FX_DISCHARGE, 0},
            {SH_ROUND, TX_GRADIENT, 52, SD_SCULPTED, 4, 1, 1, FX_FLASH, 0},
            {SH_SHIELD, TX_ANODIZED, 70, SD_3D, 3, 1, 2, FX_BURST, 0},
            {SH_OCTAGON, TX_VOID, 85, SD_NEON, 4, 2, 1, FX_IMPLODE, 1},
            {SH_CAPSULE, TX_SLIME, 84, SD_NEON, 3, 1, 1, FX_SLIME, 1}};

    // Precomputed trig LUTs for FX_BURST (8 rays), FX_SHATTER (10 shards), and FX_SLIME (7 organic lobes)
    private static final float[] BURST_COS = new float[8];
    private static final float[] BURST_SIN = new float[8];
    private static final float[] SHATTER_COS = new float[10];
    private static final float[] SHATTER_SIN = new float[10];
    private static final float[] SLIME_COS = new float[7];
    private static final float[] SLIME_SIN = new float[7];
    private static final float[] SLIME_REACH = {0.82f, 1.05f, 0.74f, 0.96f, 0.88f, 1.02f, 0.78f};
    private static final float[] SLIME_TIP = {0.14f, 0.17f, 0.12f, 0.16f, 0.13f, 0.15f, 0.11f};

    // ── A3: motion ── inverted-pentagram LUT for FX_SIGIL + theme secondary used by split FX
    private static final float[] SIGIL_COS = new float[5];
    private static final float[] SIGIL_SIN = new float[5];
    private final float[] sigilLines = new float[20];
    /** Secondary FX colour (view sets theme.accentSecondary); 0 = derive from the press colour. */
    int fxAltColor = 0;
    /** Theme primary / hot-core tokens for FX + holo texture (view sets them each frame; 0 = derive). */
    int fxPrimaryColor = 0;
    int fxCoreColor = 0;
    private int holoPrimary = 0, holoAlt = 0, holoCore = 0;

    static {
        for (int i = 0; i < 5; i++) {
            double a = Math.PI / 2.0 + i * 2.0 * Math.PI / 5.0;
            SIGIL_COS[i] = (float) Math.cos(a);
            SIGIL_SIN[i] = (float) Math.sin(a);
        }
        for (int i = 0; i < 8; i++) {
            double a = i * Math.PI / 4.0 + 0.39;
            BURST_COS[i] = (float) Math.cos(a);
            BURST_SIN[i] = (float) Math.sin(a);
        }
        for (int i = 0; i < 7; i++) {
            double a = i * (Math.PI * 2.0 / 7.0) + 0.27 + (i % 2 == 0 ? 0.11 : -0.09);
            SLIME_COS[i] = (float) Math.cos(a);
            SLIME_SIN[i] = (float) Math.sin(a);
        }
        for (int i = 0; i < 10; i++) {
            double a = i * Math.PI / 5.0 + 0.2;
            SHATTER_COS[i] = (float) Math.cos(a);
            SHATTER_SIN[i] = (float) Math.sin(a);
        }
    }

    // Sweep timing: active light beam glides for 1900ms, then idles off-screen for 2300ms (4200ms cycle)
    private static final long SWEEP_PERIOD_MS = 4200L;
    private static final long SWEEP_ACTIVE_MS = 1900L;
    private static final int ACCENT_CACHE_SIZE = 4;

    /**
     * Density-keyed static lazy cache for procedural BitmapShaders.
     * Shared across IME and KeySkinPreview so only the active texture is ever rasterized, once per density.
     */
    private static final SparseArray<TileCache> TILE_CACHES = new SparseArray<>(2);

    private static final class TileCache {
        final float dp;
        private Shader carbon, brushed, scan, dots, grain, dither, hexnet, anodized, circuit, quantumWeave;

        TileCache(float dp) {
            this.dp = dp;
        }

        Shader getCarbon() {
            if (carbon == null) {
                int s = Math.max(2, Math.round(3f * dp));
                Bitmap cb = Bitmap.createBitmap(s * 2, s * 2, Bitmap.Config.ARGB_8888);
                Canvas cc = new Canvas(cb);
                Paint p = new Paint();
                for (int q = 0; q < 4; q++) {
                    int ox = (q % 2) * s, oy = (q / 2) * s;
                    boolean vertical = (q == 0 || q == 3);
                    for (int i = 0; i < s; i++) {
                        int a = 18 + Math.round(60f * (float) Math.sin(Math.PI * (i + 0.5f) / s));
                        p.setColor(withAlpha(Color.WHITE, a));
                        if (vertical) cc.drawRect(ox + i, oy, ox + i + 1, oy + s, p);
                        else cc.drawRect(ox, oy + i, ox + s, oy + i + 1, p);
                    }
                }
                carbon = new BitmapShader(cb, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
            }
            return carbon;
        }

        Shader getBrushed() {
            if (brushed == null) {
                Random rnd = new Random(19);
                Bitmap br = Bitmap.createBitmap(128, 64, Bitmap.Config.ARGB_8888);
                Canvas bc = new Canvas(br);
                Paint p = new Paint();
                for (int y = 0; y < 64; y++) {
                    p.setColor(withAlpha(rnd.nextBoolean() ? Color.WHITE : Color.BLACK, 10 + rnd.nextInt(60)));
                    bc.drawRect(0, y, 128, y + 1, p);
                }
                brushed = new BitmapShader(br, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
            }
            return brushed;
        }

        Shader getScan() {
            if (scan == null) {
                int sh = Math.max(3, Math.round(3f * dp));
                Bitmap sc = Bitmap.createBitmap(1, sh, Bitmap.Config.ARGB_8888);
                Canvas scc = new Canvas(sc);
                Paint p = new Paint();
                p.setColor(withAlpha(Color.BLACK, 200));
                scc.drawRect(0, 0, 1, Math.max(1, sh / 3), p);
                p.setColor(withAlpha(Color.WHITE, 40));
                scc.drawRect(0, sh - 1, 1, sh, p);
                scan = new BitmapShader(sc, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
            }
            return scan;
        }

        Shader getDots() {
            if (dots == null) {
                int ds = Math.max(4, Math.round(5f * dp));
                Bitmap db = Bitmap.createBitmap(ds, ds, Bitmap.Config.ARGB_8888);
                Canvas dc = new Canvas(db);
                Paint ap = new Paint(Paint.ANTI_ALIAS_FLAG);
                ap.setColor(withAlpha(Color.WHITE, 140));
                dc.drawCircle(ds / 2f, ds / 2f, Math.max(0.8f, 0.85f * dp), ap);
                dots = new BitmapShader(db, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
            }
            return dots;
        }

        Shader getGrain() {
            if (grain == null) {
                Random rnd = new Random(7);
                int gs = 64;
                int[] px = new int[gs * gs];
                for (int i = 0; i < px.length; i++) {
                    px[i] = withAlpha(rnd.nextBoolean() ? Color.WHITE : Color.BLACK, rnd.nextInt(76));
                }
                grain = new BitmapShader(Bitmap.createBitmap(px, gs, gs, Bitmap.Config.ARGB_8888),
                        Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
            }
            return grain;
        }

        Shader getDither() {
            if (dither == null) {
                int px2 = Math.max(2, Math.round(2f * dp));
                Bitmap dth = Bitmap.createBitmap(px2 * 2, px2 * 2, Bitmap.Config.ARGB_8888);
                Canvas dtc = new Canvas(dth);
                Paint p = new Paint();
                p.setColor(withAlpha(Color.BLACK, 150));
                dtc.drawRect(0, 0, px2, px2, p);
                dtc.drawRect(px2, px2, px2 * 2, px2 * 2, p);
                dither = new BitmapShader(dth, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
            }
            return dither;
        }

        Shader getHexnet() {
            if (hexnet == null) {
                int hs = Math.max(8, Math.round(9f * dp));
                int hw = Math.round(hs * 1.732f);
                Bitmap hx = Bitmap.createBitmap(hw, hs * 3, Bitmap.Config.ARGB_8888);
                Canvas hc = new Canvas(hx);
                Paint hp = new Paint(Paint.ANTI_ALIAS_FLAG);
                hp.setStyle(Paint.Style.STROKE);
                hp.setStrokeWidth(Math.max(1f, 0.8f * dp));
                hp.setColor(withAlpha(Color.WHITE, 120));
                Path hpath = new Path();
                float hh = hw / 2f;
                hpath.moveTo(hh, 0); hpath.lineTo(hh, hs * 0.5f);
                hpath.lineTo(0, hs); hpath.lineTo(0, hs * 2f); hpath.lineTo(hh, hs * 2.5f); hpath.lineTo(hh, hs * 3f);
                hpath.moveTo(hh, hs * 0.5f); hpath.lineTo(hw, hs); hpath.lineTo(hw, hs * 2f); hpath.lineTo(hh, hs * 2.5f);
                hc.drawPath(hpath, hp);
                hexnet = new BitmapShader(hx, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
            }
            return hexnet;
        }

        Shader getAnodized() {
            if (anodized == null) {
                Random rnd = new Random(404);
                int w = 64, h = 64;
                int[] px = new int[w * h];
                for (int y = 0; y < h; y++) {
                    int band = (y % 2 == 0) ? 14 : 6;
                    for (int x = 0; x < w; x++) {
                        int a = band + rnd.nextInt(32);
                        px[y * w + x] = withAlpha(rnd.nextBoolean() ? Color.WHITE : Color.BLACK, a);
                    }
                }
                anodized = new BitmapShader(Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888),
                        Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
            }
            return anodized;
        }

        Shader getCircuit() {
            if (circuit == null) {
                int s = Math.max(24, Math.round(22f * dp));
                Bitmap cb = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
                Canvas cc = new Canvas(cb);
                Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(Math.max(1f, 0.9f * dp));
                p.setColor(withAlpha(Color.WHITE, 115));
                float q = s * 0.25f;
                float h = s * 0.5f;
                float tq = s * 0.75f;
                cc.drawLine(0f, q, q, q, p);
                cc.drawLine(q, q, h, h, p);
                cc.drawLine(h, h, s, h, p);
                cc.drawLine(tq, 0f, tq, q, p);
                cc.drawLine(q, tq, tq, tq, p);
                p.setStyle(Paint.Style.FILL);
                p.setColor(withAlpha(Color.WHITE, 175));
                cc.drawCircle(h, h, Math.max(1.2f, 1.25f * dp), p);
                cc.drawCircle(q, tq, Math.max(1.0f, 1.0f * dp), p);
                circuit = new BitmapShader(cb, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
            }
            return circuit;
        }

        Shader getQuantumWeave() {
            if (quantumWeave == null) {
                int s = Math.max(8, Math.round(8f * dp));
                Bitmap qb = Bitmap.createBitmap(s * 2, s * 2, Bitmap.Config.ARGB_8888);
                Canvas qc = new Canvas(qb);
                Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(Math.max(1f, 1.1f * dp));
                p.setColor(withAlpha(Color.WHITE, 78));
                qc.drawLine(0f, s, s, 0f, p);
                qc.drawLine(s, 0f, s * 2f, s, p);
                qc.drawLine(0f, s * 2f, s, s, p);
                qc.drawLine(s, s, s * 2f, s * 2f, p);
                p.setColor(withAlpha(Color.BLACK, 92));
                qc.drawLine(0f, s + dp, s, dp, p);
                qc.drawLine(s, dp, s * 2f, s + dp, p);
                quantumWeave = new BitmapShader(qb, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
            }
            return quantumWeave;
        }
    }

    private static TileCache obtainTiles(float dp) {
        int key = Math.max(1, Math.round(dp * 10f));
        synchronized (TILE_CACHES) {
            TileCache tc = TILE_CACHES.get(key);
            if (tc == null) {
                if (TILE_CACHES.size() >= 3) {
                    TILE_CACHES.clear();
                }
                tc = new TileCache(dp);
                TILE_CACHES.put(key, tc);
            }
            return tc;
        }
    }

    // settings (package-private contract)
    int shape = SH_CUT, texture = TX_SOLID, textureAmt = 55, shadow = SD_FLAT, shadowDepthDp = 2, gapDp = 0,
            border = 2, pressFx = FX_DISCHARGE;
    boolean sweep;
    int fillColor, specialColor, labelColor, accentColor, shadowColor;

    private final float dp;
    private final TileCache tiles;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tex = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path tmp = new Path();
    private final RectF r2 = new RectF();
    private final RectF r3 = new RectF();
    private final Matrix m = new Matrix();
    private final float[] radii = new float[8];

    // Lazy per-instance unit gradients (zero bitmap memory)
    private Shader gloss, shade, glassSheen, liquidGlass, anodizedSheen, holo, sweepShader;

    // 4-slot (texture, accent) shader ring cache for TX_EMBER, TX_ECTO, TX_VOID
    private final int[] accentCacheTex = new int[ACCENT_CACHE_SIZE];
    private final int[] accentCacheColor = new int[ACCENT_CACHE_SIZE];
    private final Shader[] accentCacheShader = new Shader[ACCENT_CACHE_SIZE];
    private int accentCacheCursor = 0;

    // Frame-invariant state updated O(1)/frame by beginFrame()
    private float viewWidth = 1080f;
    private long frameNow = 0L;
    private long lastFrameNow = -1L;
    private float lastFrameWidth = -1f;
    private float holoMatrixWidth = -1f;
    private boolean sweepVisibleThisFrame = false;
    private float sweepLeft = 0f, sweepRight = 0f;
    /** The host turns this off while the board rests, so an untouched keyboard stops drawing. */
    boolean sweepAwake = true;
    /** Set while the host records its static deck; it then paints the beam itself with drawSweep(). */
    boolean sweepDeferred = false;

    KeySkin(float dp) {
        this.dp = Math.max(0.5f, dp);
        this.tiles = obtainTiles(this.dp);
        stroke.setStyle(Paint.Style.STROKE);
    }

    void load(RedlinePrefs p) {
        if (p == null) return;
        shape = clamp(p.getSkinShape(), 0, SHAPES.length - 1);
        texture = clamp(p.getSkinTexture(), 0, TEXTURES.length - 1);
        textureAmt = clamp(p.getSkinTextureAmt(), 0, 100);
        shadow = clamp(p.getSkinShadow(), 0, SHADOWS.length - 1);
        shadowDepthDp = clamp(p.getSkinShadowDepth(), 0, 10);
        gapDp = clamp(p.getSkinGap(), 0, 8);
        border = clamp(p.getSkinBorder(), 0, 6);
        pressFx = clamp(p.getSkinPressFx(), 0, PRESS_FX.length - 1);
        sweep = p.isSkinSweep();
        fillColor = p.getSkinColor(RedlinePrefs.SKIN_FILL);
        specialColor = p.getSkinColor(RedlinePrefs.SKIN_SPECIAL);
        labelColor = p.getSkinColor(RedlinePrefs.SKIN_LABEL);
        accentColor = p.getSkinColor(RedlinePrefs.SKIN_ACCENT);
        shadowColor = p.getSkinColor(RedlinePrefs.SKIN_SHADOW);
    }

    static void applyPreset(RedlinePrefs p, int index) {
        if (p == null) return;
        int[] v = PRESET_VALUES[Math.max(0, Math.min(PRESET_VALUES.length - 1, index))];
        p.editBatch()
                .setSkinShape(v[0])
                .setSkinTexture(v[1])
                .setSkinTextureAmt(v[2])
                .setSkinShadow(v[3])
                .setSkinShadowDepth(v[4])
                .setSkinGap(v[5])
                .setSkinBorder(v[6])
                .setSkinPressFx(v[7])
                .setSkinSweep(v[8] == 1)
                .apply();
    }

    void setViewWidth(float w) {
        if (w > 0f && w != viewWidth) {
            viewWidth = w;
            holoMatrixWidth = -1f;
        }
    }

    /**
     * Hoists frame-invariant Shader local matrix updates (TX_HOLO & sweep beam) to O(1) per frame.
     * Safe to call once at the start of {@code onDraw()}; also lazily invoked by {@link #drawBody} if skipped.
     */
    void beginFrame(long now, float viewWidth) {
        if (viewWidth > 0f && viewWidth != this.viewWidth) {
            this.viewWidth = viewWidth;
            holoMatrixWidth = -1f;
        }
        frameNow = now;
        lastFrameNow = now;
        lastFrameWidth = this.viewWidth;

        if (texture == TX_HOLO && holoMatrixWidth != this.viewWidth) {
            ensureHolo();
            m.setScale(this.viewWidth * 0.5f, this.viewWidth * 0.5f);
            holo.setLocalMatrix(m);
            holoMatrixWidth = this.viewWidth;
        }

        if (sweep && sweepAwake) {
            long phaseMs = Math.floorMod(now, SWEEP_PERIOD_MS);
            if (phaseMs < SWEEP_ACTIVE_MS) {
                ensureSweep();
                float band = this.viewWidth * 0.24f;
                float t = phaseMs / (float) SWEEP_ACTIVE_MS;
                float x = t * (this.viewWidth + band * 3f) - band * 1.5f;
                m.setScale(band, band);
                m.postTranslate(x, 0f);
                sweepShader.setLocalMatrix(m);
                sweepLeft = x - band * 2f;
                sweepRight = x + band * 2f;
                sweepVisibleThisFrame = true;
            } else {
                sweepVisibleThisFrame = false;
            }
        } else {
            sweepVisibleThisFrame = false;
        }
    }

    /** True when sweep is enabled but currently in its off-screen dwell window. */
    boolean isSweepIdle(long now) {
        return sweep && Math.floorMod(now, SWEEP_PERIOD_MS) >= SWEEP_ACTIVE_MS;
    }

    /** Milliseconds until the next active sweep beam enters the viewport. */
    long nextSweepWakeMs(long now) {
        if (!sweep) return 0L;
        long phaseMs = Math.floorMod(now, SWEEP_PERIOD_MS);
        return phaseMs < SWEEP_ACTIVE_MS ? 0L : Math.max(16L, SWEEP_PERIOD_MS - phaseMs);
    }

    /** Press effects that need a longer release tail. */
    long afterglowMs() {
        return (pressFx == FX_RIPPLE || pressFx == FX_BURST || pressFx == FX_RING || pressFx == FX_SHATTER
                || pressFx == FX_IMPLODE || pressFx == FX_SHOCKWAVE || pressFx == FX_PRISM_SPLIT
                || pressFx == FX_ARC_BOLT || pressFx == FX_SIGIL) ? 380L : 140L;
    }

    boolean sweepVisible() {
        return sweep && sweepVisibleThisFrame && sweepShader != null;
    }

    /** True when the beam overlaps this horizontal span, so keys outside it can be skipped. */
    boolean sweepTouches(float left, float right) {
        return right >= sweepLeft && left <= sweepRight;
    }

    void drawSweep(Canvas c, Path keyPath) {
        tex.setShader(sweepShader);
        tex.setAlpha(255);
        c.drawPath(keyPath, tex);
        tex.setShader(null);
    }

    boolean animates() {
        return sweep;
    }

    private boolean isGlassTexture() {
        return texture == TX_GLASS || texture == TX_LIQUID_GLASS || texture == TX_PRISM_GLASS;
    }

    // ------------------------------------------------------------------ shapes

    void path(Path out, RectF r, float radius) {
        out.rewind();
        float w = r.width(), h = r.height();
        if (w <= 0f || h <= 0f) return;
        float small = Math.min(w, h);
        switch (shape) {
            case SH_ROUND: {
                float rad = Math.min(radius * 1.2f + 2f * dp, small / 2f);
                out.addRoundRect(r, rad, rad, Path.Direction.CW);
                break;
            }
            case SH_SQUIRCLE: {
                // Continuous G2-like superellipse keycap via 4 smooth cubic Bezier corners
                float c = Math.min(radius * 1.55f + 2.2f * dp, small * 0.44f);
                float hdl = c * 0.27f;
                float l = r.left, t = r.top, ri = r.right, b = r.bottom;
                out.moveTo(l + c, t);
                out.lineTo(ri - c, t);
                out.cubicTo(ri - hdl, t, ri, t + hdl, ri, t + c);
                out.lineTo(ri, b - c);
                out.cubicTo(ri, b - hdl, ri - hdl, b, ri - c, b);
                out.lineTo(l + c, b);
                out.cubicTo(l + hdl, b, l, b - hdl, l, b - c);
                out.lineTo(l, t + c);
                out.cubicTo(l, t + hdl, l + hdl, t, l + c, t);
                out.close();
                break;
            }
            case SH_CAPSULE:
                out.addRoundRect(r, small / 2f, small / 2f, Path.Direction.CW);
                break;
            case SH_SQUARE:
                out.addRect(r, Path.Direction.CW);
                break;
            case SH_OCTAGON: {
                float c = Math.min(radius * 1.1f + dp, small / 3f);
                out.moveTo(r.left + c, r.top);
                out.lineTo(r.right - c, r.top);
                out.lineTo(r.right, r.top + c);
                out.lineTo(r.right, r.bottom - c);
                out.lineTo(r.right - c, r.bottom);
                out.lineTo(r.left + c, r.bottom);
                out.lineTo(r.left, r.bottom - c);
                out.lineTo(r.left, r.top + c);
                out.close();
                break;
            }
            case SH_SLANT: {
                float s = Math.min(h * 0.16f, w * 0.14f);
                out.moveTo(r.left + s, r.top);
                out.lineTo(r.right, r.top);
                out.lineTo(r.right - s, r.bottom);
                out.lineTo(r.left, r.bottom);
                out.close();
                break;
            }
            case SH_ORB:
                if (w > h * 1.35f) {
                    out.addRoundRect(r, h / 2f, h / 2f, Path.Direction.CW);
                } else {
                    float d = small * 0.98f;
                    out.addOval(r.centerX() - d / 2f, r.centerY() - d / 2f, r.centerX() + d / 2f,
                            r.centerY() + d / 2f, Path.Direction.CW);
                }
                break;
            case SH_TAB: {
                float rad = Math.min(radius * 1.8f + 2f * dp, small / 2f);
                radii[0] = radii[1] = radii[2] = radii[3] = rad;
                radii[4] = radii[5] = radii[6] = radii[7] = 1.5f * dp;
                out.addRoundRect(r, radii, Path.Direction.CW);
                break;
            }
            case SH_CREST: {
                float c = Math.min(h * 0.28f, w * 0.3f);
                out.moveTo(r.left, r.top);
                out.lineTo(r.right, r.top);
                out.lineTo(r.right, r.bottom - c);
                out.lineTo(r.right - c, r.bottom);
                out.lineTo(r.left + c, r.bottom);
                out.lineTo(r.left, r.bottom - c);
                out.close();
                break;
            }
            case SH_HEX: { // Saturn's north-pole hexagon, stretched to the key
                float c = Math.min(h * 0.5f, w * 0.28f);
                out.moveTo(r.left + c, r.top);
                out.lineTo(r.right - c, r.top);
                out.lineTo(r.right, r.centerY());
                out.lineTo(r.right - c, r.bottom);
                out.lineTo(r.left + c, r.bottom);
                out.lineTo(r.left, r.centerY());
                out.close();
                break;
            }
            case SH_CUBE: { // square face with a bevelled top-right: reads as a cube corner
                float b = Math.min(small * 0.2f, 7f * dp);
                out.moveTo(r.left, r.top + b);
                out.lineTo(r.left + b, r.top);
                out.lineTo(r.right, r.top);
                out.lineTo(r.right, r.bottom - b);
                out.lineTo(r.right - b, r.bottom);
                out.lineTo(r.left, r.bottom);
                out.close();
                break;
            }
            case SH_PIXEL: { // two-step pixel corners, matches the arcade sprites
                float st = Math.max(1f, Math.min(small / 8f, 3f * dp));
                out.moveTo(r.left + 2 * st, r.top);
                out.lineTo(r.right - 2 * st, r.top);
                out.lineTo(r.right - 2 * st, r.top + st);
                out.lineTo(r.right - st, r.top + st);
                out.lineTo(r.right - st, r.top + 2 * st);
                out.lineTo(r.right, r.top + 2 * st);
                out.lineTo(r.right, r.bottom - 2 * st);
                out.lineTo(r.right - st, r.bottom - 2 * st);
                out.lineTo(r.right - st, r.bottom - st);
                out.lineTo(r.right - 2 * st, r.bottom - st);
                out.lineTo(r.right - 2 * st, r.bottom);
                out.lineTo(r.left + 2 * st, r.bottom);
                out.lineTo(r.left + 2 * st, r.bottom - st);
                out.lineTo(r.left + st, r.bottom - st);
                out.lineTo(r.left + st, r.bottom - 2 * st);
                out.lineTo(r.left, r.bottom - 2 * st);
                out.lineTo(r.left, r.top + 2 * st);
                out.lineTo(r.left + st, r.top + 2 * st);
                out.lineTo(r.left + st, r.top + st);
                out.lineTo(r.left + 2 * st, r.top + st);
                out.close();
                break;
            }
            case SH_COFFIN: {
                float in = Math.min(w * 0.12f, h * 0.2f);
                float shoulder = r.top + h * 0.3f;
                out.moveTo(r.left + in, r.top);
                out.lineTo(r.right - in, r.top);
                out.lineTo(r.right, shoulder);
                out.lineTo(r.right - in * 0.6f, r.bottom);
                out.lineTo(r.left + in * 0.6f, r.bottom);
                out.lineTo(r.left, shoulder);
                out.close();
                break;
            }
            case SH_NOTCH: { // inward notches at all four corners, like a seal
                float n = Math.min(small * 0.18f, 5f * dp);
                out.moveTo(r.left + n, r.top);
                out.lineTo(r.right - n, r.top);
                out.lineTo(r.right - n, r.top + n);
                out.lineTo(r.right, r.top + n);
                out.lineTo(r.right, r.bottom - n);
                out.lineTo(r.right - n, r.bottom - n);
                out.lineTo(r.right - n, r.bottom);
                out.lineTo(r.left + n, r.bottom);
                out.lineTo(r.left + n, r.bottom - n);
                out.lineTo(r.left, r.bottom - n);
                out.lineTo(r.left, r.top + n);
                out.lineTo(r.left + n, r.top + n);
                out.close();
                break;
            }
            case SH_SHIELD: {
                float tip = Math.min(h * 0.3f, w * 0.35f);
                out.moveTo(r.left, r.top);
                out.lineTo(r.right, r.top);
                out.lineTo(r.right, r.bottom - tip);
                out.quadTo(r.right, r.bottom - tip * 0.25f, r.centerX(), r.bottom);
                out.quadTo(r.left, r.bottom - tip * 0.25f, r.left, r.bottom - tip);
                out.close();
                break;
            }
            case SH_BEVEL_PRO: { // CNC aerospace asymmetric chamfer (wide TR/BL, tight TL/BR)
                float big = Math.min(radius * 1.35f + 2.2f * dp, small * 0.34f);
                float sm = Math.min(radius * 0.55f + 0.8f * dp, small * 0.16f);
                out.moveTo(r.left + sm, r.top);
                out.lineTo(r.right - big, r.top);
                out.lineTo(r.right, r.top + big);
                out.lineTo(r.right, r.bottom - sm);
                out.lineTo(r.right - sm, r.bottom);
                out.lineTo(r.left + big, r.bottom);
                out.lineTo(r.left, r.bottom - big);
                out.lineTo(r.left, r.top + sm);
                out.close();
                break;
            }
            case SH_PILL_NOTCH: { // Tactical capsule with precision top optical notch
                float rad = Math.min(radius * 1.4f + 2f * dp, small * 0.42f);
                float nw = Math.min(w * 0.14f, 6f * dp);
                float nh = Math.min(h * 0.09f, 2.5f * dp);
                float cx = r.centerX();
                out.moveTo(r.left + rad, r.top);
                out.lineTo(cx - nw, r.top);
                out.lineTo(cx - nw * 0.55f, r.top + nh);
                out.lineTo(cx + nw * 0.55f, r.top + nh);
                out.lineTo(cx + nw, r.top);
                out.lineTo(r.right - rad, r.top);
                out.quadTo(r.right, r.top, r.right, r.top + rad);
                out.lineTo(r.right, r.bottom - rad);
                out.quadTo(r.right, r.bottom, r.right - rad, r.bottom);
                out.lineTo(r.left + rad, r.bottom);
                out.quadTo(r.left, r.bottom, r.left, r.bottom - rad);
                out.lineTo(r.left, r.top + rad);
                out.quadTo(r.left, r.top, r.left + rad, r.top);
                out.close();
                break;
            }
            case SH_PRISM: { // Faceted crystalline 6-vertex keycap
                float vx = Math.min(w * 0.18f, 8.5f * dp);
                float vy = Math.min(h * 0.22f, 8.5f * dp);
                out.moveTo(r.left + vx, r.top);
                out.lineTo(r.right - vx, r.top);
                out.lineTo(r.right, r.top + vy);
                out.lineTo(r.right, r.bottom - vy);
                out.lineTo(r.right - vx, r.bottom);
                out.lineTo(r.left + vx, r.bottom);
                out.lineTo(r.left, r.bottom - vy);
                out.lineTo(r.left, r.top + vy);
                out.close();
                break;
            }
            default: { // classic Redline: right-hand corners cut
                float cut = Math.min(radius, small / 4f);
                out.moveTo(r.left, r.top);
                out.lineTo(r.right - cut, r.top);
                out.lineTo(r.right, r.top + cut);
                out.lineTo(r.right, r.bottom - cut);
                out.lineTo(r.right - cut, r.bottom);
                out.lineTo(r.left, r.bottom);
                out.close();
            }
        }
    }

    // ------------------------------------------------------------------ body

    /**
     * Draws shadow, body, texture and border for one key.
     *
     * @param face   in: the key's draw rect. out: the face rect labels should be centred in.
     * @param work   scratch path; holds the final face outline afterwards.
     */
    void drawBody(Canvas c, RectF face, Path work, float radius, int bg, int borderColor, boolean emphasise,
                  boolean pressed, int accent, int edgeColor, float neon, long now) {
        if (now != lastFrameNow || viewWidth != lastFrameWidth) {
            beginFrame(now, viewWidth);
        }
        if (gapDp > 0) face.inset(gapDp * dp * 0.5f, gapDp * dp * 0.5f);
        if (face.width() < 2f || face.height() < 2f) return;

        float depth = Math.min(shadowDepthDp * dp, face.height() / (shadow == SD_FLAT ? 8f : 5f));
        int shadowCol = shadowColor != 0 ? shadowColor : edgeColor;
        boolean glass = isGlassTexture();

        switch (shadow) {
            case SD_FLAT:
            case SD_3D: {
                if (!glass) {
                    path(work, face, radius);
                    fill.setShader(null);
                    fill.setColor(shadow == SD_3D ? (shadowColor != 0 ? shadowColor : darker(bg, 0.48f)) : shadowCol);
                    c.drawPath(work, fill);
                } else if (!pressed && depth > 0.5f) {
                    // Glass shadow exclusion: draw only the exposed bottom lip using axis-aligned clipRect (no stencil)
                    path(work, face, radius);
                    fill.setShader(null);
                    fill.setColor(withAlpha(shadow == SD_3D ? darker(bg, 0.45f) : shadowCol, 150));
                    int sc = c.save();
                    c.clipRect(face.left - 1f, face.bottom - depth - 0.5f, face.right + 1f, face.bottom + 1f);
                    c.drawPath(work, fill);
                    c.restoreToCount(sc);
                }
                face.bottom -= depth;
                if (pressed) face.offset(0f, depth);
                break;
            }
            case SD_SCULPTED: {
                // Mechanical PBT sculpted keycap: base skirt + side-angled lip with zero clipPath
                float skirt = Math.max(dp, depth);
                if (!glass) {
                    path(work, face, radius);
                    fill.setShader(null);
                    fill.setColor(shadowColor != 0 ? shadowColor : darker(bg, 0.42f));
                    c.drawPath(work, fill);
                } else if (!pressed && skirt > 0.5f) {
                    path(work, face, radius);
                    fill.setShader(null);
                    fill.setColor(withAlpha(shadowColor != 0 ? shadowColor : darker(bg, 0.42f), 140));
                    int sc = c.save();
                    c.clipRect(face.left - 1f, face.bottom - skirt - 0.5f, face.right + 1f, face.bottom + 1f);
                    c.drawPath(work, fill);
                    c.restoreToCount(sc);
                }
                float sideTaper = Math.min(1.6f * dp, face.width() * 0.04f);
                face.left += sideTaper;
                face.right -= sideTaper;
                face.bottom -= skirt;
                if (pressed) face.offset(0f, skirt * 0.78f);
                break;
            }
            case SD_SOFT: {
                // Single path build + 2 offset/scaled draw passes
                float lift = pressed ? 0.35f : 1f;
                int baseCol = shadowColor != 0 ? shadowColor : Color.BLACK;
                path(work, face, radius);
                fill.setShader(null);
                float cx = face.centerX(), cy = face.centerY();
                float w = face.width(), h = face.height();
                for (int i = 2; i >= 1; i--) {
                    float sx = (w + i * 2.2f * dp * lift) / w;
                    float sy = (h + i * 1.4f * dp * lift) / h;
                    c.save();
                    c.translate(0f, depth * (i * 0.48f) * lift);
                    c.scale(sx, sy, cx, cy);
                    fill.setColor(withAlpha(baseCol, i == 2 ? 30 : 62));
                    c.drawPath(work, fill);
                    c.restore();
                }
                break;
            }
            case SD_LONG: {
                // Single path build + incremental Canvas.translate() instead of 9x path rebuilds
                int steps = Math.max(2, Math.min(6, Math.round(depth * 1.5f / dp)));
                float step = depth * 1.6f / steps * (pressed ? 0.4f : 1f);
                path(work, face, radius);
                fill.setShader(null);
                fill.setColor(withAlpha(shadowColor != 0 ? shadowColor : Color.BLACK, 64));
                c.save();
                for (int i = 1; i <= steps; i++) {
                    c.translate(step, step);
                    c.drawPath(work, fill);
                }
                c.restore();
                break;
            }
            case SD_NEON: {
                float s = Math.max(0.25f, neon) * (pressed ? 1.5f : 1f);
                int col = shadowColor != 0 ? shadowColor : accent;
                r2.set(face);
                r2.inset(-1.5f * dp, -1.5f * dp);
                path(work, r2, radius + 1.5f * dp);
                stroke.setShader(null);
                stroke.setColor(withAlpha(col, Math.min(255, Math.round(45 * s))));
                stroke.setStrokeWidth(Math.max(2f, depth + 3f * dp));
                c.drawPath(work, stroke);
                stroke.setColor(withAlpha(col, Math.min(255, Math.round(90 * s))));
                stroke.setStrokeWidth(Math.max(1f, depth * 0.6f + dp));
                c.drawPath(work, stroke);
                break;
            }
            case SD_FLOAT: {
                // Single path build + 2 transformed draw passes
                float lift = pressed ? 0.25f : 1f;
                int baseCol = shadowColor != 0 ? shadowColor : Color.BLACK;
                path(work, face, radius);
                fill.setShader(null);
                float cx = face.centerX(), cy = face.centerY();
                float sx = Math.max(0.85f, (face.width() - 3f * dp) / face.width());
                c.save();
                c.translate(0f, depth * 1.3f * lift);
                c.scale(sx, 1f, cx, cy);
                fill.setColor(withAlpha(baseCol, 56));
                c.drawPath(work, fill);
                c.restore();

                c.save();
                c.translate(0f, depth * 0.6f * lift);
                fill.setColor(withAlpha(baseCol, 52));
                c.drawPath(work, fill);
                c.restore();

                face.offset(0f, -depth * 0.35f * lift);
                break;
            }
            default:
                break;
        }

        // Fixed pressed inset: scale by min(width, height) so Spacebar never squishes vertically
        if (pressed && (shadow == SD_NONE || shadow == SD_INNER || shadow == SD_NEON || shadow == SD_SOFT
                || shadow == SD_LONG || shadow == SD_FLOAT)) {
            float k = Math.min(Math.min(face.width(), face.height()) * 0.03f, 2.2f * dp);
            face.inset(k, k);
        }

        path(work, face, radius);
        fill.setShader(null);
        int bodyFill;
        if (texture == TX_RIMLIGHT) {
            bodyFill = pressed ? darker(accent, 0.28f) : 0xFF000000;
        } else if (texture == TX_PRISM_GLASS) {
            bodyFill = withAlpha(bg, pressed ? 196 : 158);
        } else if (texture == TX_LIQUID_GLASS) {
            bodyFill = withAlpha(bg, pressed ? 175 : 142);
        } else if (texture == TX_GLASS) {
            bodyFill = withAlpha(bg, pressed ? 160 : 125);
        } else if (texture == TX_SLIME) {
            bodyFill = withAlpha(bg, pressed ? 215 : 185);
        } else {
            bodyFill = bg;
        }
        fill.setColor(bodyFill);
        c.drawPath(work, fill);
        drawTexture(c, work, face, accent);

        if (shadow == SD_INNER) {
            c.save();
            c.clipPath(work);
            tmp.set(work);
            tmp.offset(1.6f * dp, 1.8f * dp);
            stroke.setShader(null);
            stroke.setColor(withAlpha(shadowColor != 0 ? shadowColor : Color.BLACK, pressed ? 200 : 150));
            stroke.setStrokeWidth(3.2f * dp);
            c.drawPath(tmp, stroke);
            c.restore();
        }
        if (!sweepDeferred && sweepVisible()) drawSweep(c, work);
        if (border > 0 || emphasise || texture == TX_RIMLIGHT) {
            stroke.setShader(null);
            if (texture == TX_RIMLIGHT) {
                int alpha = clamp(Math.round(clamp(textureAmt, 0, 100) * 2.55f), 80, 255);
                stroke.setColor(withAlpha(accent, alpha));
                float bw = Math.max(1.1f * dp, border * 0.55f * dp);
                stroke.setStrokeWidth(emphasise ? bw * 1.35f : bw);
                c.drawPath(work, stroke);
            } else {
                stroke.setColor(borderColor);
                float bw = border * 0.5f * dp;
                stroke.setStrokeWidth(emphasise ? Math.max(bw, 0.7f * dp) * 1.4f : bw);
                c.drawPath(work, stroke);
            }
        }
        if (shadow == SD_3D && !pressed) {
            // Top highlight & bottom shade without clipPath GPU stencil overhead
            float insetX = Math.min(face.width() * 0.28f, Math.max(radius * 0.85f, face.height() * 0.26f));
            fill.setShader(null);
            fill.setColor(withAlpha(Color.WHITE, 46));
            c.drawRect(face.left + insetX, face.top + 0.5f * dp,
                    face.right - insetX, face.top + Math.max(1.2f, dp * 1.3f), fill);
            fill.setColor(withAlpha(Color.BLACK, 60));
            c.drawRect(face.left + insetX, face.bottom - dp * 1.5f,
                    face.right - insetX, face.bottom - 0.3f * dp, fill);
        } else if (shadow == SD_SCULPTED) {
            // Concave PBT keycap dish & subtle top lip (zero clipPath)
            float dishInset = Math.min(face.width(), face.height()) * 0.11f;
            r2.set(face.left + dishInset, face.top + dishInset * 0.7f,
                    face.right - dishInset, face.bottom - dishInset * 1.15f);
            if (r2.width() > 4f * dp && r2.height() > 4f * dp) {
                float dishRad = Math.min(radius, Math.min(r2.width(), r2.height()) * 0.35f);
                fill.setShader(null);
                fill.setColor(withAlpha(pressed ? accent : Color.BLACK, pressed ? 26 : 30));
                c.drawRoundRect(r2, dishRad, dishRad, fill);
                stroke.setShader(null);
                stroke.setStrokeWidth(Math.max(1f, 0.85f * dp));
                stroke.setColor(withAlpha(Color.WHITE, pressed ? 24 : 38));
                c.drawRoundRect(r2, dishRad, dishRad, stroke);
            }
        }

        // Optical center adjustment for asymmetric tapered shapes so centered legends look balanced
        if (shape == SH_SHIELD) {
            face.bottom -= face.height() * 0.10f;
        } else if (shape == SH_CREST) {
            face.bottom -= face.height() * 0.07f;
        } else if (shape == SH_COFFIN) {
            face.bottom -= face.height() * 0.06f;
        }
    }

    private void drawTexture(Canvas c, Path p, RectF r, int accent) {
        if (texture == TX_SOLID || textureAmt <= 0) return;
        int alpha = clamp(Math.round(clamp(textureAmt, 0, 100) * 2.55f), 0, 255);
        Shader s;
        switch (texture) {
            case TX_GLOSS:
                ensureGloss();
                s = unit(gloss, r, false);
                break;
            case TX_GRADIENT:
                ensureShade();
                s = unit(shade, r, false);
                break;
            case TX_CARBON:
                s = tiles.getCarbon();
                break;
            case TX_BRUSHED:
                s = tiles.getBrushed();
                break;
            case TX_SCAN:
                s = tiles.getScan();
                break;
            case TX_DOTS:
                s = tiles.getDots();
                break;
            case TX_GRAIN:
                s = tiles.getGrain();
                break;
            case TX_GLASS:
                ensureGlassSheen();
                s = unit(glassSheen, r, false);
                break;
            case TX_LIQUID_GLASS: {
                ensureLiquidGlass();
                s = unit(liquidGlass, r, false);
                tex.setShader(s);
                tex.setAlpha(alpha);
                c.drawPath(p, tex);
                tex.setShader(null);
                // Crisp shape-conforming specular inner rim bevel (zero clipPath, zero path rebuild)
                if (r.width() > 4f * dp && r.height() > 4f * dp) {
                    float sx = (r.width() - 1.6f * dp) / r.width();
                    float sy = (r.height() - 1.6f * dp) / r.height();
                    stroke.setShader(null);
                    stroke.setStrokeWidth(Math.max(1f, 1.0f * dp));
                    stroke.setColor(withAlpha(Color.WHITE, Math.min(180, alpha * 2 / 3)));
                    c.save();
                    c.scale(sx, sy, r.centerX(), r.centerY());
                    c.drawPath(p, stroke);
                    c.restore();
                }
                return;
            }
            case TX_ANODIZED: {
                ensureAnodizedSheen();
                tex.setShader(unit(anodizedSheen, r, false));
                tex.setAlpha(Math.min(255, alpha * 3 / 4));
                c.drawPath(p, tex);
                tex.setShader(tiles.getAnodized());
                tex.setAlpha(Math.min(255, alpha * 2 / 3));
                c.drawPath(p, tex);
                tex.setShader(null);
                return;
            }
            case TX_RIMLIGHT: {
                // Shape-conforming inner razor neon halo trace inside pure OLED keycap
                if (r.width() > 5f * dp && r.height() > 5f * dp) {
                    float sx = (r.width() - 2.8f * dp) / r.width();
                    float sy = (r.height() - 2.8f * dp) / r.height();
                    stroke.setShader(null);
                    stroke.setStrokeWidth(Math.max(1f, 1.1f * dp));
                    stroke.setColor(withAlpha(accent, alpha / 2));
                    c.save();
                    c.scale(sx, sy, r.centerX(), r.centerY());
                    c.drawPath(p, stroke);
                    c.restore();
                }
                return;
            }
            case TX_PRISM_GLASS: {
                // Chromatic refractive liquid obsidian: upper meniscus + cyan/accent dual-edge dispersion
                ensureLiquidGlass();
                tex.setShader(unit(liquidGlass, r, false));
                tex.setAlpha(Math.min(255, alpha));
                c.drawPath(p, tex);
                tex.setShader(null);
                if (r.width() > 5f * dp && r.height() > 5f * dp) {
                    float sx = (r.width() - 1.8f * dp) / r.width();
                    float sy = (r.height() - 1.8f * dp) / r.height();
                    stroke.setShader(null);
                    stroke.setStrokeWidth(Math.max(1f, 0.95f * dp));
                    c.save();
                    c.translate(-0.6f * dp, -0.5f * dp);
                    c.scale(sx, sy, r.centerX(), r.centerY());
                    stroke.setColor(withAlpha(fxAltColor != 0 ? fxAltColor : 0xFF808080, Math.min(165, alpha * 2 / 3))); // A3: theme token
                    c.drawPath(p, stroke);
                    c.restore();

                    c.save();
                    c.translate(0.6f * dp, 0.5f * dp);
                    c.scale(sx, sy, r.centerX(), r.centerY());
                    stroke.setColor(withAlpha(accent, Math.min(185, alpha * 3 / 4)));
                    c.drawPath(p, stroke);
                    c.restore();
                }
                return;
            }
            case TX_OBSIDIAN_CIRCUIT: {
                ensureAnodizedSheen();
                tex.setShader(unit(anodizedSheen, r, false));
                tex.setAlpha(Math.min(255, alpha / 2));
                c.drawPath(p, tex);
                tex.setShader(tiles.getCircuit());
                tex.setAlpha(Math.min(255, alpha * 4 / 5));
                c.drawPath(p, tex);
                tex.setShader(null);
                // Crisp top-edge accent micro-trace
                float inset = Math.min(r.width() * 0.22f, 7f * dp);
                fill.setShader(null);
                fill.setColor(withAlpha(accent, Math.min(190, alpha * 2 / 3)));
                c.drawRect(r.left + inset, r.top + 0.8f * dp, r.right - inset, r.top + 1.8f * dp, fill);
                return;
            }
            case TX_QUANTUM_WEAVE: {
                ensureAnodizedSheen();
                tex.setShader(unit(anodizedSheen, r, false));
                tex.setAlpha(Math.min(255, alpha * 2 / 3));
                c.drawPath(p, tex);
                tex.setShader(tiles.getQuantumWeave());
                tex.setAlpha(Math.min(255, alpha * 3 / 4));
                c.drawPath(p, tex);
                tex.setShader(null);
                return;
            }
            case TX_PLASMA_CORE: {
                s = unit(getAccentShader(TX_PLASMA_CORE, accent), r, false);
                break;
            }
            case TX_SLIME: {
                int save = c.save();
                c.clipPath(p);
                tex.setShader(unit(getAccentShader(TX_SLIME, accent), r, false));
                tex.setAlpha(alpha);
                c.drawPath(p, tex);
                tex.setShader(null);
                // Glossy wet meniscus specular band along upper-left + two tiny suspended slime bubbles
                fill.setShader(null);
                int hiCol = lightenTowardWhite(accent, 0.72f);
                fill.setColor(withAlpha(hiCol, Math.min(200, alpha * 2 / 3)));
                float mw = Math.max(4f * dp, r.width() * 0.44f);
                float mh = Math.max(1.6f * dp, r.height() * 0.11f);
                r3.set(r.left + r.width() * 0.14f, r.top + r.height() * 0.11f,
                        r.left + r.width() * 0.14f + mw, r.top + r.height() * 0.11f + mh);
                c.drawRoundRect(r3, mh * 0.5f, mh * 0.5f, fill);
                // Deterministic suspended micro-bubbles
                int seed = Float.floatToIntBits(r.left * 3.1f + r.top * 7.3f);
                float b1x = r.left + r.width() * (0.24f + ((seed & 0x1F) / 31f) * 0.48f);
                float b1y = r.top + r.height() * (0.52f + (((seed >>> 5) & 0x1F) / 31f) * 0.28f);
                float b1r = Math.max(1.2f * dp, Math.min(r.width(), r.height()) * 0.085f);
                fill.setColor(withAlpha(hiCol, Math.min(130, alpha / 2)));
                c.drawCircle(b1x, b1y, b1r, fill);
                fill.setColor(withAlpha(Color.WHITE, Math.min(180, alpha * 2 / 3)));
                c.drawCircle(b1x - b1r * 0.32f, b1y - b1r * 0.32f, b1r * 0.35f, fill);
                c.restoreToCount(save);
                return;
            }
            case TX_HOLO: {
                ensureHolo();
                if (holoMatrixWidth != viewWidth) {
                    m.setScale(viewWidth * 0.5f, viewWidth * 0.5f);
                    holo.setLocalMatrix(m);
                    holoMatrixWidth = viewWidth;
                }
                s = holo;
                break;
            }
            case TX_EMBER:
            case TX_ECTO:
            case TX_VOID:
                s = unit(getAccentShader(texture, accent), r, false);
                break;
            case TX_DITHER:
                s = tiles.getDither();
                break;
            case TX_HEXNET:
                s = tiles.getHexnet();
                break;
            case TX_RINGS: { // tilted planetary rings crossing the cap: single clip + single rotate
                int save = c.save();
                c.clipPath(p);
                stroke.setShader(null);
                float cx = r.centerX(), cy = r.centerY();
                c.rotate(-14f, cx, cy);
                for (int i = 0; i < 3; i++) {
                    float k = 0.55f + i * 0.22f;
                    r3.set(cx - r.width() * k, cy - r.height() * k * 0.32f,
                            cx + r.width() * k, cy + r.height() * k * 0.32f);
                    stroke.setStrokeWidth(Math.max(1f, (1.6f - i * 0.4f) * dp));
                    stroke.setColor(withAlpha(i == 1 ? Color.WHITE : accent, alpha * (3 - i) / 4));
                    c.drawOval(r3, stroke);
                }
                c.restoreToCount(save);
                return;
            }
            case TX_FACETS: { // isometric cube: lit top band, shadowed right band
                int save = c.save();
                c.clipPath(p);
                float b = Math.min(Math.min(r.width(), r.height()) * 0.22f, 8f * dp);
                fill.setShader(null);
                fill.setColor(withAlpha(Color.WHITE, alpha / 3));
                c.drawRect(r.left, r.top, r.right, r.top + b, fill);
                fill.setColor(withAlpha(Color.BLACK, alpha * 2 / 3));
                c.drawRect(r.right - b, r.top + b, r.right, r.bottom, fill);
                fill.setColor(withAlpha(accent, alpha / 2));
                c.drawRect(r.left, r.top + b, r.right - b, r.top + b + Math.max(1f, dp), fill);
                c.drawRect(r.right - b, r.top + b, r.right - b + Math.max(1f, dp), r.bottom, fill);
                c.restoreToCount(save);
                return;
            }
            default:
                return;
        }
        tex.setShader(s);
        tex.setAlpha(alpha);
        c.drawPath(p, tex);
        if (texture == TX_ECTO || texture == TX_GLASS) {
            tex.setShader(tiles.getGrain());
            tex.setAlpha(alpha / 3);
            c.drawPath(p, tex);
        }
        tex.setShader(null);
    }

    private Shader getAccentShader(int texId, int accent) {
        for (int i = 0; i < ACCENT_CACHE_SIZE; i++) {
            if (accentCacheShader[i] != null && accentCacheTex[i] == texId && accentCacheColor[i] == accent) {
                return accentCacheShader[i];
            }
        }
        Shader created;
        if (texId == TX_EMBER) {
            created = new LinearGradient(0f, 1f, 0f, 0f,
                    new int[]{withAlpha(accent, 255), withAlpha(accent, 90), withAlpha(accent, 0)},
                    new float[]{0f, 0.35f, 0.8f}, Shader.TileMode.CLAMP);
        } else if (texId == TX_ECTO) {
            created = new RadialGradient(0.3f, 0.75f, 0.85f,
                    new int[]{withAlpha(accent, 200), withAlpha(accent, 60), withAlpha(accent, 0)},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
        } else if (texId == TX_PLASMA_CORE) {
            created = new RadialGradient(0.5f, 0.5f, 0.65f,
                    new int[]{withAlpha(lightenTowardWhite(accent, 0.5f), 210),
                            withAlpha(accent, 140), withAlpha(accent, 28), 0x00000000},
                    new float[]{0f, 0.34f, 0.72f, 1f}, Shader.TileMode.CLAMP);
        } else if (texId == TX_SLIME) {
            created = new RadialGradient(0.32f, 0.28f, 0.92f,
                    new int[]{withAlpha(lightenTowardWhite(accent, 0.38f), 205),
                            withAlpha(accent, 155), withAlpha(darker(accent, 0.55f), 115), 0x10000000},
                    new float[]{0f, 0.38f, 0.78f, 1f}, Shader.TileMode.CLAMP);
        } else {
            created = new RadialGradient(0.5f, 0.5f, 0.6f,
                    new int[]{0xF0000000, 0xA0000000, withAlpha(accent, 130), withAlpha(accent, 0)},
                    new float[]{0f, 0.35f, 0.7f, 1f}, Shader.TileMode.CLAMP);
        }
        int slot = accentCacheCursor;
        accentCacheCursor = (accentCacheCursor + 1) % ACCENT_CACHE_SIZE;
        accentCacheTex[slot] = texId;
        accentCacheColor[slot] = accent;
        accentCacheShader[slot] = created;
        return created;
    }

    private Shader unit(Shader s, RectF r, boolean square) {
        m.setScale(r.width(), square ? r.width() : r.height());
        m.postTranslate(r.left, r.top);
        s.setLocalMatrix(m);
        return s;
    }

    private void ensureSweep() {
        if (sweepShader == null) {
            sweepShader = new LinearGradient(0f, 0f, 1f, 0.45f,
                    new int[]{0x00FFFFFF, 0x38FFFFFF, 0x00FFFFFF}, null, Shader.TileMode.CLAMP);
        }
    }

    private void ensureGloss() {
        if (gloss == null) {
            gloss = new LinearGradient(0f, 0f, 0f, 1f,
                    new int[]{0xB0FFFFFF, 0x30FFFFFF, 0x00FFFFFF, 0x00FFFFFF},
                    new float[]{0f, 0.45f, 0.5f, 1f}, Shader.TileMode.CLAMP);
        }
    }

    private void ensureShade() {
        if (shade == null) {
            shade = new LinearGradient(0f, 0f, 0f, 1f,
                    new int[]{0x70FFFFFF, 0x00FFFFFF, 0xA0000000},
                    new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP);
        }
    }

    private void ensureGlassSheen() {
        if (glassSheen == null) {
            glassSheen = new LinearGradient(0f, 0f, 1f, 1f,
                    new int[]{0x55FFFFFF, 0x10FFFFFF, 0x00FFFFFF, 0x30FFFFFF, 0x00FFFFFF},
                    new float[]{0f, 0.3f, 0.55f, 0.62f, 0.75f}, Shader.TileMode.CLAMP);
        }
    }

    private void ensureLiquidGlass() {
        if (liquidGlass == null) {
            liquidGlass = new LinearGradient(0f, 0f, 0f, 1f,
                    new int[]{0x96FFFFFF, 0x32FFFFFF, 0x00FFFFFF, 0x08FFFFFF, 0x38FFFFFF},
                    new float[]{0f, 0.22f, 0.52f, 0.84f, 1f}, Shader.TileMode.CLAMP);
        }
    }

    private void ensureAnodizedSheen() {
        if (anodizedSheen == null) {
            anodizedSheen = new LinearGradient(0f, 0f, 0f, 1f,
                    new int[]{0x42FFFFFF, 0x0AFFFFFF, 0x00000000, 0x3A000000},
                    new float[]{0f, 0.28f, 0.62f, 1f}, Shader.TileMode.CLAMP);
        }
    }

    // ── A3: motion ── holo hues derived from the active theme (was a fixed rainbow)
    private void ensureHolo() {
        int p = fxPrimaryColor != 0 ? fxPrimaryColor : (accentColor != 0 ? accentColor : 0xFFFF1A2E);
        int a = fxAltColor != 0 ? fxAltColor : darker(p, 0.55f);
        int k = fxCoreColor != 0 ? fxCoreColor : lightenTowardWhite(p, 0.6f);
        if (holo != null && holoPrimary == p && holoAlt == a && holoCore == k) return;
        holoPrimary = p;
        holoAlt = a;
        holoCore = k;
        holo = new LinearGradient(0f, 0f, 1f, 0.6f,
                new int[]{p, a, k, darker(p, 0.7f), a, p},
                null, Shader.TileMode.MIRROR);
    }

    // ------------------------------------------------------------------ press effects

    /** Draws the selected press / release effect. strength: 1 while held, fading 1->0 after release. */
    void drawPress(Canvas c, Path facePath, RectF face, boolean pressed, float strength, int color) {
        if (strength <= 0.01f || pressFx == FX_SINK) return;
        float clampedStrength = Math.max(0f, Math.min(1f, strength));
        float cx = face.centerX(), cy = face.centerY();
        float span = Math.min(face.width(), face.height() * 1.6f);
        switch (pressFx) {
            case FX_DISCHARGE: {
                float barLeft = face.left + 3f * dp;
                float barW = Math.max(4f * dp, Math.min(face.width() - 7f * dp, 16f * dp));
                float barBottom = face.bottom - 2f * dp;
                float barTop = barBottom - Math.max(1.8f, 2.2f * dp);
                fill.setShader(null);
                fill.setColor(withAlpha(color, Math.round(70 * clampedStrength)));
                c.drawRect(barLeft - dp, barTop - dp, barLeft + barW + dp, barBottom + dp, fill);
                fill.setColor(withAlpha(color, Math.round(238 * clampedStrength)));
                c.drawRect(barLeft, barTop, barLeft + barW, barBottom, fill);
                break;
            }
            case FX_RIPPLE: {
                float t = pressed ? 0.15f : 1f - clampedStrength;
                float rad = span * (0.25f + 0.75f * t);
                stroke.setShader(null);
                stroke.setStrokeWidth(Math.max(1f, 2.2f * dp * (pressed ? 1f : clampedStrength)));
                stroke.setColor(withAlpha(color, Math.round(230 * clampedStrength)));
                c.drawCircle(cx, cy, rad, stroke);
                stroke.setColor(withAlpha(color, Math.round(90 * clampedStrength)));
                c.drawCircle(cx, cy, rad * 0.62f, stroke);
                break;
            }
            case FX_FLASH:
                fill.setShader(null);
                fill.setColor(withAlpha(color, Math.round(150 * clampedStrength)));
                c.drawPath(facePath, fill);
                break;
            case FX_BURST: {
                float t = pressed ? 0.2f : 1f - clampedStrength;
                stroke.setShader(null);
                stroke.setStrokeWidth(Math.max(1f, 1.8f * dp));
                stroke.setColor(withAlpha(color, Math.round(240 * clampedStrength)));
                float r0 = span * (0.2f + 0.45f * t), r1 = r0 + span * 0.22f;
                for (int i = 0; i < 8; i++) {
                    float cs = BURST_COS[i], sn = BURST_SIN[i];
                    c.drawLine(cx + cs * r0, cy + sn * r0, cx + cs * r1, cy + sn * r1, stroke);
                }
                fill.setShader(null);
                fill.setColor(withAlpha(color, Math.round(80 * clampedStrength)));
                c.drawCircle(cx, cy, span * 0.18f * (1f + t), fill);
                break;
            }
            case FX_RING: { // Saturn ring flattening outward
                float t = pressed ? 0.2f : 1f - clampedStrength;
                float rw = span * (0.4f + 0.9f * t);
                r3.set(cx - rw, cy - rw * 0.28f, cx + rw, cy + rw * 0.28f);
                stroke.setShader(null);
                stroke.setStrokeWidth(Math.max(1f, 2f * dp));
                stroke.setColor(withAlpha(color, Math.round(230 * clampedStrength)));
                c.drawOval(r3, stroke);
                fill.setShader(null);
                fill.setColor(withAlpha(color, Math.round(110 * clampedStrength)));
                c.drawCircle(cx, cy, span * 0.16f, fill);
                break;
            }
            case FX_GLITCH: {
                fill.setShader(null);
                long timeBucket = pressed ? (frameNow / 45L) : (long) (clampedStrength * 37f);
                long seed = timeBucket ^ (Float.floatToIntBits(face.left) * 13L);
                float bandH = Math.min(2f * dp, Math.max(1f, face.height() * 0.12f));
                float maxRange = Math.max(0f, face.height() - bandH);
                int altColor = lightenTowardWhite(color, 0.55f);
                for (int i = 0; i < 4; i++) {
                    int pct = (int) Math.floorMod(seed * 31L + i * 17L, 100L);
                    float y = face.top + maxRange * (pct / 99f);
                    float off = ((i & 1) == 0 ? 1 : -1) * 3.5f * dp * clampedStrength;
                    fill.setColor(withAlpha((i & 1) == 0 ? color : altColor, Math.round(175 * clampedStrength)));
                    c.drawRect(face.left + off, y, face.right + off, y + bandH, fill);
                }
                break;
            }
            case FX_SHATTER: {
                float t = pressed ? 0.15f : 1f - clampedStrength;
                float sq = Math.max(2f, 3f * dp);
                fill.setShader(null);
                fill.setColor(withAlpha(color, Math.round(255 * clampedStrength)));
                float baseD = span * (0.15f + 0.6f * t);
                for (int i = 0; i < 10; i++) {
                    float d = baseD * (0.7f + 0.3f * (i % 3));
                    float x = cx + SHATTER_COS[i] * d;
                    float y = cy + SHATTER_SIN[i] * d * 0.7f;
                    c.drawRect(x, y, x + sq, y + sq, fill);
                }
                break;
            }
            case FX_IMPLODE: { // square collapses into the key centre
                float t = pressed ? 0.3f : 1f - clampedStrength;
                float half = span * 0.55f * (1f - t);
                fill.setShader(null);
                fill.setColor(withAlpha(Color.BLACK, Math.round(120 * clampedStrength)));
                c.drawPath(facePath, fill);
                stroke.setShader(null);
                stroke.setStrokeWidth(Math.max(1f, 1.6f * dp));
                stroke.setColor(withAlpha(color, Math.round(230 * clampedStrength)));
                c.drawRect(cx - half, cy - half * 0.7f, cx + half, cy + half * 0.7f, stroke);
                break;
            }
            case FX_SHOCKWAVE: { // Dual-phase expanding interference wave + 45-deg precision ticks
                float t = pressed ? 0.14f : 1f - clampedStrength;
                float rOuter = span * (0.28f + 0.92f * t);
                float rInner = rOuter * 0.64f;
                stroke.setShader(null);
                stroke.setStrokeWidth(Math.max(1f, 2.4f * dp * clampedStrength));
                stroke.setColor(withAlpha(color, Math.round(235 * clampedStrength)));
                c.drawCircle(cx, cy, rOuter, stroke);
                stroke.setStrokeWidth(Math.max(1f, 1.2f * dp * clampedStrength));
                stroke.setColor(withAlpha(lightenTowardWhite(color, 0.55f), Math.round(180 * clampedStrength)));
                c.drawCircle(cx, cy, rInner, stroke);
                float tick0 = rOuter * 0.85f;
                float tick1 = rOuter + 4.5f * dp;
                for (int i = 0; i < 4; i++) {
                    int lut = i * 2 + 1;
                    float cs = BURST_COS[lut], sn = BURST_SIN[lut];
                    c.drawLine(cx + cs * tick0, cy + sn * tick0, cx + cs * tick1, cy + sn * tick1, stroke);
                }
                break;
            }
            case FX_PRISM_SPLIT: { // Chromatic aberration ghost-outline snap (zero allocations)
                float shift = (pressed ? 2.4f : 4.2f * clampedStrength) * dp;
                stroke.setShader(null);
                stroke.setStrokeWidth(Math.max(1f, 1.8f * dp * clampedStrength));
                c.save();
                c.translate(-shift, -shift * 0.35f);
                stroke.setColor(withAlpha(fxAltColor != 0 ? fxAltColor : lightenTowardWhite(color, 0.6f),
                        Math.round(215 * clampedStrength))); // A3: theme token instead of hard-coded cyan
                c.drawPath(facePath, stroke);
                c.restore();
                c.save();
                c.translate(shift, shift * 0.35f);
                stroke.setColor(withAlpha(color, Math.round(230 * clampedStrength)));
                c.drawPath(facePath, stroke);
                c.restore();
                break;
            }
            case FX_ARC_BOLT: { // Jagged plasma arc snapping diagonally across the keycap
                stroke.setShader(null);
                float j = 3.8f * dp * clampedStrength;
                long seed = (pressed ? (frameNow / 55L) : (long) (clampedStrength * 29f))
                        ^ (Float.floatToIntBits(face.left) * 17L);
                float s1 = ((seed & 1L) == 0L ? 1f : -1f) * j;
                float s2 = (((seed >> 1) & 1L) == 0L ? -1f : 1f) * j;
                float x0 = face.left + 2f * dp, y0 = face.bottom - 2f * dp;
                float x3 = face.right - 2f * dp, y3 = face.top + 2f * dp;
                float x1 = x0 + (x3 - x0) * 0.33f + s1, y1 = y0 + (y3 - y0) * 0.33f - s1 * 0.6f;
                float x2 = x0 + (x3 - x0) * 0.67f + s2, y2 = y0 + (y3 - y0) * 0.67f + s2 * 0.6f;
                stroke.setStrokeWidth(Math.max(1.5f, 3.2f * dp * clampedStrength));
                stroke.setColor(withAlpha(color, Math.round(110 * clampedStrength)));
                c.drawLine(x0, y0, x1, y1, stroke);
                c.drawLine(x1, y1, x2, y2, stroke);
                c.drawLine(x2, y2, x3, y3, stroke);
                stroke.setStrokeWidth(Math.max(1f, 1.3f * dp * clampedStrength));
                stroke.setColor(withAlpha(lightenTowardWhite(color, 0.7f), Math.round(245 * clampedStrength)));
                c.drawLine(x0, y0, x1, y1, stroke);
                c.drawLine(x1, y1, x2, y2, stroke);
                c.drawLine(x2, y2, x3, y3, stroke);
                break;
            }
            case FX_SIGIL: { // A3: inverted pentagram that turns while held and opens out on release
                float t = pressed ? 0.12f : 1f - clampedStrength;
                float open = 1f - (1f - t) * (1f - t) * (1f - t);          // ease-out cubic
                float rad = Math.min(face.width(), face.height()) * (0.30f + 0.32f * open);
                double rot = (frameNow % 2400L) / 2400.0 * Math.PI * 2.0 + t * 1.2;
                float cr = (float) Math.cos(rot), sr = (float) Math.sin(rot);
                int o = 0;
                for (int k = 0; k < 5; k++) {
                    int a = (k * 2) % 5, b = (k * 2 + 2) % 5;
                    sigilLines[o++] = cx + (SIGIL_COS[a] * cr - SIGIL_SIN[a] * sr) * rad;
                    sigilLines[o++] = cy + (SIGIL_COS[a] * sr + SIGIL_SIN[a] * cr) * rad;
                    sigilLines[o++] = cx + (SIGIL_COS[b] * cr - SIGIL_SIN[b] * sr) * rad;
                    sigilLines[o++] = cy + (SIGIL_COS[b] * sr + SIGIL_SIN[b] * cr) * rad;
                }
                stroke.setShader(null);
                stroke.setStrokeWidth(Math.max(1f, 2.8f * dp * clampedStrength));
                stroke.setColor(withAlpha(color, Math.round(90 * clampedStrength)));
                c.drawLines(sigilLines, 0, 20, stroke);
                stroke.setStrokeWidth(Math.max(1f, 1.1f * dp));
                stroke.setColor(withAlpha(lightenTowardWhite(color, 0.5f), Math.round(235 * clampedStrength)));
                c.drawLines(sigilLines, 0, 20, stroke);
                stroke.setColor(withAlpha(fxAltColor != 0 ? fxAltColor : color, Math.round(160 * clampedStrength)));
                c.drawCircle(cx, cy, rad * 1.1f, stroke);
                break;
            }
            case FX_SLIME: { // Viscous glossy slime splat with elastic tendrils, specular droplets & gravity drips
                float t = pressed ? 0.18f : 1f - clampedStrength;
                float spread = 1f - (1f - t) * (1f - t) * (1f - t);
                int slimeCol = color;
                int deepCol = darker(color, 0.62f);
                int glossCol = lightenTowardWhite(color, 0.76f);
                int aMain = Math.round(215 * clampedStrength);
                int aGloss = Math.round(230 * clampedStrength);

                // Central viscous puddle (squashes slightly wider than tall)
                float prx = span * (0.24f + 0.18f * spread);
                float pry = span * (0.20f + 0.15f * spread);
                fill.setShader(null);
                fill.setColor(withAlpha(deepCol, Math.round(110 * clampedStrength)));
                r3.set(cx - prx * 1.08f, cy - pry * 1.02f + 1.5f * dp, cx + prx * 1.08f, cy + pry * 1.08f + 1.5f * dp);
                c.drawOval(r3, fill);
                fill.setColor(withAlpha(slimeCol, aMain));
                r3.set(cx - prx, cy - pry, cx + prx, cy + pry);
                c.drawOval(r3, fill);

                // 7 organic goo tendrils + bulbous droplet tips + wet specular beads
                stroke.setShader(null);
                stroke.setStrokeCap(Paint.Cap.ROUND);
                long keySeed = Float.floatToIntBits(face.left * 5.7f + face.top * 11.3f);
                float rot = ((keySeed & 0xFF) / 255f) * 0.9f;
                float cr = (float) Math.cos(rot), sr = (float) Math.sin(rot);
                for (int i = 0; i < 7; i++) {
                    float dx = SLIME_COS[i] * cr - SLIME_SIN[i] * sr;
                    float dy = SLIME_COS[i] * sr + SLIME_SIN[i] * cr;
                    float reach = span * (0.20f + 0.44f * spread) * SLIME_REACH[i];
                    float grav = (dy > -0.2f ? 1f : 0.45f) * t * t * 9.5f * dp;
                    float tx = cx + dx * reach;
                    float ty = cy + dy * reach * 0.85f + grav;
                    float tipR = Math.max(1.8f * dp, span * SLIME_TIP[i] * (0.75f + 0.35f * (1f - t * 0.5f)));
                    // Viscous connecting neck thins as the droplet stretches away
                    stroke.setStrokeWidth(Math.max(1.2f * dp, tipR * (1.25f - 0.65f * t)));
                    stroke.setColor(withAlpha(slimeCol, Math.round(aMain * (0.9f - 0.35f * t))));
                    c.drawLine(cx + dx * prx * 0.55f, cy + dy * pry * 0.55f, tx, ty, stroke);
                    fill.setColor(withAlpha(slimeCol, aMain));
                    c.drawCircle(tx, ty, tipR, fill);
                    fill.setColor(withAlpha(glossCol, aGloss));
                    c.drawCircle(tx - tipR * 0.30f, ty - tipR * 0.30f, tipR * 0.34f, fill);
                }
                // Wet specular crescent on the central puddle
                fill.setColor(withAlpha(glossCol, aGloss));
                r3.set(cx - prx * 0.56f, cy - pry * 0.58f, cx + prx * 0.12f, cy - pry * 0.16f);
                c.drawOval(r3, fill);
                break;
            }
            default:
                break;
        }
    }

    // ------------------------------------------------------------------ colour helpers

    /** Effective opaque background color of the key face for WCAG label/hint contrast checks. */
    int effectiveFillColor(int bg, int accent, boolean pressed) {
        if (texture == TX_RIMLIGHT) {
            return pressed ? darker(accent, 0.28f) : 0xFF000000;
        }
        return bg;
    }

    static int withAlpha(int color, int a) {
        return (Math.max(0, Math.min(255, a)) << 24) | (color & 0x00FFFFFF);
    }

    static int darker(int c, float k) {
        float f = Math.max(0f, k);
        int a = (c >>> 24) & 0xFF;
        int r = clamp(Math.round(((c >> 16) & 255) * f), 0, 255);
        int g = clamp(Math.round(((c >> 8) & 255) * f), 0, 255);
        int b = clamp(Math.round((c & 255) * f), 0, 255);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static int lightenTowardWhite(int c, float t) {
        int a = (c >>> 24) & 0xFF;
        int r = clamp(Math.round(((c >> 16) & 255) + (255 - ((c >> 16) & 255)) * t), 0, 255);
        int g = clamp(Math.round(((c >> 8) & 255) + (255 - ((c >> 8) & 255)) * t), 0, 255);
        int b = clamp(Math.round((c & 255) + (255 - (c & 255)) * t), 0, 255);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
