package dev.redline.keyboard;

import android.content.Context;
import android.content.res.Configuration;
import android.os.Build;

/**
 * WCAG AA+ certified AMOLED Dark, Daylight & Material You palettes for Redline Keyboard v4.0.0 APEX.
 * Designed for GPU-accelerated neon glow layers, adaptive contrast enforcement, and zero frame drops.
 */
public final class RedlineTheme {
    public final String id;
    public final String name;
    public final String subtitle;
    public final boolean isLight;

    public final int deckBg;          // Outer keyboard chassis background
    public final int toolbarBg;       // Top command / suggestion strip background
    public final int keyBg;           // Standard letter key fill
    public final int keyPressedBg;    // Pressed key fill
    public final int keyBorder;       // Hairline keycap bevel
    public final int keyEdgeBg;       // Sculpted keycap bottom edge / lip shadow
    public final int specialKeyBg;    // Shift, Del, Sym, Tab, Ctrl key fill
    public final int actionKeyBg;     // Enter / Go / Send key fill
    public final int actionKeyText;   // Text color on action key
    public final int primaryText;     // Main key label
    public final int hintText;        // Top-right alt-symbol hint
    public final int accentPrimary;   // Primary neon laser (horizon, press glow, caps, swipe outer)
    public final int accentSecondary; // Secondary neon plasma (Ctrl/Alt, corner hints, voice wave)
    public final int neonCore;        // Hot inner core for swipe trail & laser highlights
    public final int popupBg;         // Floating key preview / long-press popup fill
    public final int dividerColor;    // Hairline separator lines
    public final int chipBg;          // Suggestion / clipboard pill background
    public final int chipText;        // Suggestion / clipboard pill text

    // ── A1: theme unity — derived top-bar tokens (computed once per theme instance) ──
    /** Top-bar secondary accent: a lifted tone of {@link #accentPrimary}, so the bar never drifts off-hue. */
    public final int barAccent;
    /** Top-bar label colour, guaranteed ≥ 4.5:1 against {@link #chipBg} and {@link #toolbarBg}. */
    public final int barText;
    /** True when the "transparent glass" top-bar style is active (view draws a frosted sheen). */
    public final boolean barGlass;

    private RedlineTheme(
            String id, String name, String subtitle, boolean isLight,
            int deckBg, int toolbarBg, int keyBg, int keyPressedBg, int keyBorder, int keyEdgeBg,
            int specialKeyBg, int actionKeyBg, int actionKeyText,
            int primaryText, int hintText, int accentPrimary, int accentSecondary,
            int neonCore, int popupBg, int dividerColor, int chipBg, int chipText) {
        this(id, name, subtitle, isLight, new int[]{
                deckBg, toolbarBg, keyBg, keyPressedBg, keyBorder, keyEdgeBg,
                specialKeyBg, actionKeyBg, actionKeyText,
                primaryText, hintText, accentPrimary, accentSecondary,
                neonCore, popupBg, dividerColor, chipBg, chipText}, false);
    }

    private RedlineTheme(String id, String name, String subtitle, boolean isLight, int[] t, boolean glass) {
        this.id = id;
        this.name = name;
        this.subtitle = subtitle;
        this.isLight = isLight;
        this.deckBg = t[T_DECK];
        this.toolbarBg = t[T_TOOLBAR];
        this.keyBg = t[T_KEY];
        this.keyPressedBg = t[T_PRESSED];
        this.keyBorder = t[T_BORDER];
        this.keyEdgeBg = t[T_EDGE];
        this.specialKeyBg = t[T_SPECIAL];
        this.actionKeyBg = t[T_ACTION];
        this.actionKeyText = t[T_ACTION_TEXT];
        this.primaryText = t[T_PRIMARY];
        this.hintText = t[T_HINT];
        this.accentPrimary = t[T_ACCENT];
        this.accentSecondary = t[T_ACCENT2];
        this.neonCore = t[T_CORE];
        this.popupBg = t[T_POPUP];
        this.dividerColor = t[T_DIVIDER];
        this.chipBg = t[T_CHIP];
        this.chipText = t[T_CHIP_TEXT];
        this.barGlass = glass;
        int lifted = blend(accentPrimary, neonCore, isLight ? 0.0f : 0.30f);
        this.barAccent = ensureContrast(ensureContrast(lifted, chipBg, 4.5), toolbarBg, 4.5);
        this.barText = ensureContrast(ensureContrast(chipText, chipBg, 4.5), toolbarBg, 4.5);
    }

    private static final int T_DECK = 0, T_TOOLBAR = 1, T_KEY = 2, T_PRESSED = 3, T_BORDER = 4, T_EDGE = 5,
            T_SPECIAL = 6, T_ACTION = 7, T_ACTION_TEXT = 8, T_PRIMARY = 9, T_HINT = 10, T_ACCENT = 11,
            T_ACCENT2 = 12, T_CORE = 13, T_POPUP = 14, T_DIVIDER = 15, T_CHIP = 16, T_CHIP_TEXT = 17;

    private int[] tokens() {
        return new int[]{deckBg, toolbarBg, keyBg, keyPressedBg, keyBorder, keyEdgeBg,
                specialKeyBg, actionKeyBg, actionKeyText, primaryText, hintText, accentPrimary,
                accentSecondary, neonCore, popupBg, dividerColor, chipBg, chipText};
    }
    // ── end A1 ──

    public static final RedlineTheme REDLINE_CRIMSON = new RedlineTheme(
            "redline_crimson", "REDLINE NEON", "Obsidian base · Sith crimson · Soft-pink labels", false,
            0xFF060002, 0xFF0A0002, 0xFF16070B, 0xFF3A0E18, 0xFF4A1B29, 0xFF0B0205,
            0xFF230B12, 0xFFC8102E, 0xFFFFF2F5,
            0xFFFFEBF0, 0xFFD994A4, 0xFFFF3855, 0xFFFF7A90,
            0xFFFFD4DC, 0xFF18050A, 0xFF36111B, 0xFF170B10, 0xFFFFEBF0
    );

    public static final RedlineTheme SITH_LORD = new RedlineTheme(
            "sith_lord", "SITH PLASMA", "Pure AMOLED #000 · Saber scarlet · Molten gold", false,
            0xFF000000, 0xFF060201, 0xFF0D0707, 0xFF2B0D0A, 0xFF4D2118, 0xFF050202,
            0xFF1A0D0B, 0xFFD61C22, 0xFFFFF8F0,
            0xFFFFF2E2, 0xFFE8A958, 0xFFFF3E2E, 0xFFFFB830,
            0xFFFFE7B0, 0xFF160806, 0xFF3B1A12, 0xFF140907, 0xFFFFEEDB
    );

    public static final RedlineTheme CYBER_PULSE = new RedlineTheme(
            "cyber_pulse", "CYBER PULSE", "Deep void · Hot neon magenta · Electric cyan", false,
            0xFF03040A, 0xFF070814, 0xFF0F1020, 0xFF210724, 0xFF33345E, 0xFF070812,
            0xFF16162E, 0xFFC40C68, 0xFFFFFFFF,
            0xFFF4F6FF, 0xFF3CF2FF, 0xFFFF429E, 0xFF00F5FF,
            0xFFE0FCFF, 0xFF180A22, 0xFF2C2047, 0xFF121226, 0xFFEDF0FF
    );

    public static final RedlineTheme AMBER_TERMINAL = new RedlineTheme(
            "amber_terminal", "AMBER CRT", "Pitch black · Phosphor amber · Overdrive red", false,
            0xFF040402, 0xFF0A0804, 0xFF13100A, 0xFF2B1C06, 0xFF45361B, 0xFF080603,
            0xFF1C160D, 0xFFFFA800, 0xFF080500,
            0xFFFFF3D6, 0xFFFFC145, 0xFFFFB41F, 0xFFFF6652,
            0xFFFFF0BF, 0xFF221806, 0xFF3A2B12, 0xFF17130B, 0xFFFFE8B5
    );

    public static final RedlineTheme VENOM_MATRIX = new RedlineTheme(
            "venom_matrix", "MATRIX NEON", "Pure void · Laser emerald · Hyper cyan", false,
            0xFF020504, 0xFF050B08, 0xFF0B1410, 0xFF0B3020, 0xFF204736, 0xFF050A08,
            0xFF112119, 0xFF00E676, 0xFF02140A,
            0xFFE8FFF2, 0xFF38ECFF, 0xFF00FF88, 0xFF00E5FF,
            0xFFD4FFEC, 0xFF071E14, 0xFF193D2D, 0xFF0D1A14, 0xFFDFFFEA
    );

    public static final RedlineTheme STEALTH_OBSIDIAN = new RedlineTheme(
            "stealth_obsidian", "STEALTH OPS", "Pitch black · Tactical steel · Surgical crimson", false,
            0xFF000000, 0xFF050508, 0xFF0E0E13, 0xFF1F0F16, 0xFF323246, 0xFF060609,
            0xFF161620, 0xFFC61C34, 0xFFFFFFFF,
            0xFFEFEFF6, 0xFFA2A8C2, 0xFFFF4258, 0xFFFFB41F,
            0xFFFFD4DA, 0xFF161620, 0xFF262636, 0xFF12121A, 0xFFE6E6F2
    );

    public static final RedlineTheme APEX_TITANIUM = new RedlineTheme(
            "apex_titanium", "APEX TITANIUM", "Machined gunmetal · Ice silver · Cobalt laser", false,
            0xFF090B10, 0xFF0E121A, 0xFF171C26, 0xFF23324D, 0xFF38455C, 0xFF0C0F16,
            0xFF212938, 0xFF2563EB, 0xFFFFFFFF,
            0xFFF2F6FF, 0xFF94AED4, 0xFF52A8FF, 0xFF7CE8FF,
            0xFFDDF3FF, 0xFF1B2333, 0xFF2E3A4F, 0xFF141A24, 0xFFEAF0FA
    );

    public static final RedlineTheme SOLAR_ECLIPSE = new RedlineTheme(
            "solar_eclipse", "SOLAR ECLIPSE", "Corona void · Molten gold · Ultraviolet rim", false,
            0xFF05030A, 0xFF0B0714, 0xFF140E21, 0xFF2E1E0F, 0xFF423061, 0xFF080510,
            0xFF1F1633, 0xFFFF9500, 0xFF0D0600,
            0xFFFFF6E6, 0xFFC4A2FF, 0xFFFFB830, 0xFFBC80FF,
            0xFFFFF0C2, 0xFF1C132E, 0xFF33244D, 0xFF130D20, 0xFFFFF0D8
    );

    public static final RedlineTheme ARCTIC_DAYLIGHT = new RedlineTheme(
            "arctic_daylight", "ARCTIC DAYLIGHT", "Porcelain daylight · Deep ink · WCAG AAA", true,
            0xFFE2E8F0, 0xFFD8E1EC, 0xFFFFFFFF, 0xFFCFE0F7, 0xFFB0C0D4, 0xFFA2B3C9,
            0xFFD5DFEC, 0xFF0A54C2, 0xFFFFFFFF,
            0xFF0B1320, 0xFF3F506B, 0xFF0A54C2, 0xFFC4143C,
            0xFF1E6CE0, 0xFFFFFFFF, 0xFFB8C5D8, 0xFFF4F7FB, 0xFF0B1320
    );

    public static final RedlineTheme SAKURA_CARBON = new RedlineTheme(
            "sakura_carbon", "SAKURA CARBON", "Charcoal weave · Blossom rose · Pearl ink", false,
            0xFF0A080B, 0xFF110D12, 0xFF1B151D, 0xFF3C1C30, 0xFF4A354E, 0xFF0E0A0F,
            0xFF271E2B, 0xFFD4326E, 0xFFFFFFFF,
            0xFFFFF2F6, 0xFFDE9FB8, 0xFFFF7EB6, 0xFFFFC1DC,
            0xFFFFE5F0, 0xFF231926, 0xFF38293D, 0xFF18121A, 0xFFFFECF2
    );

    public static final RedlineTheme GHOST_MONOCHROME = new RedlineTheme(
            "ghost_monochrome", "GHOST MONO", "Pure AMOLED #000 · Stark white · Surgical silver", false,
            0xFF000000, 0xFF060606, 0xFF111111, 0xFF2C2C2C, 0xFF3D3D3D, 0xFF050505,
            0xFF1D1D1D, 0xFFECECEC, 0xFF080808,
            0xFFFFFFFF, 0xFFB0B0B0, 0xFFFFFFFF, 0xFFCCCCCC,
            0xFFFFFFFF, 0xFF191919, 0xFF2E2E2E, 0xFF121212, 0xFFF2F2F2
    );

    public static final RedlineTheme DYNAMIC_YOU = new RedlineTheme(
            "dynamic_you", "MATERIAL YOU", "Android 12+ wallpaper palette · Adaptive contrast", false,
            0xFF0E0C13, 0xFF15121D, 0xFF1E1A29, 0xFF382D4F, 0xFF453B5E, 0xFF0A080F,
            0xFF2B253A, 0xFFD0BCFF, 0xFF1D1138,
            0xFFF4EEFF, 0xFFBEAEE0, 0xFFD0BCFF, 0xFFEFB8C8,
            0xFFF5ECFF, 0xFF262036, 0xFF38304C, 0xFF1A1624, 0xFFF0E9FF
    );

    public static final RedlineTheme OMEGA_SOVEREIGN = new RedlineTheme(
            "omega_sovereign", "OMEGA SOVEREIGN", "Abyssal OLED · Sovereign crimson · Quantum cyan", false,
            0xFF030004, 0xFF08010A, 0xFF120610, 0xFF340B1B, 0xFF4F1830, 0xFF070106,
            0xFF1D0A18, 0xFFD91438, 0xFFFFF5F8,
            0xFFFFEFF4, 0xFF66F2FF, 0xFFFF244C, 0xFF00F0FF,
            0xFFFFDDE6, 0xFF170713, 0xFF381226, 0xFF150812, 0xFFFFEDF3
    );

    public static final RedlineTheme AXIOM_VOID = new RedlineTheme(
            "axiom_void", "AXIOM VOID", "Calculus obsidian · Ultraviolet · Surgical crimson", false,
            0xFF020306, 0xFF070812, 0xFF101120, 0xFF251A42, 0xFF3E3468, 0xFF05060D,
            0xFF181930, 0xFF6E35E8, 0xFFFFFFFF,
            0xFFF3EEFF, 0xFFFF7A98, 0xFFB388FF, 0xFFFF365F,
            0xFFEBE0FF, 0xFF16162B, 0xFF2F2852, 0xFF131325, 0xFFF0EAFF
    );

    public static final RedlineTheme AETHERIUM_GOLD = new RedlineTheme(
            "aetherium_gold", "AETHERIUM GOLD", "Carbon void · Machined bullion · Ice plasma", false,
            0xFF040406, 0xFF0A090D, 0xFF141319, 0xFF2E2410, 0xFF4D3F22, 0xFF07070A,
            0xFF1D1B22, 0xFFE5AD2E, 0xFF090702,
            0xFFFFF8E8, 0xFF7BE8FF, 0xFFF5C451, 0xFF56E3FF,
            0xFFFFF2CC, 0xFF1B1812, 0xFF3D321B, 0xFF16141A, 0xFFFFF4DC
    );

    // ── A1: occult / neon presets (contrast primary/hint/chip/action ≥ 4.5:1 vs their bg, verified) ──
    public static final RedlineTheme BLOODMOON = new RedlineTheme(
            "bloodmoon", "BLOODMOON", "Eclipse black · Arterial red · Blood-orange halo", false,
            0xFF080102, 0xFF100305, 0xFF1C0508, 0xFF4A0A12, 0xFF5A1620, 0xFF0A0103,
            0xFF2A080D, 0xFFB3121F, 0xFFFFF0F0,
            0xFFFFE3E0, 0xFFE88A7A, 0xFFFF2E2E, 0xFFFF7A3D,
            0xFFFFD2C2, 0xFF22070B, 0xFF3E0E15, 0xFF1A0508, 0xFFFFE3E0
    );

    public static final RedlineTheme OBSIDIAN_EMBER = new RedlineTheme(
            "obsidian_ember", "OBSIDIAN EMBER", "Volcanic glass · Forge ember · Crimson spark", false,
            0xFF050303, 0xFF0B0706, 0xFF151010, 0xFF3A1A0C, 0xFF4A2A1C, 0xFF080505,
            0xFF211813, 0xFFE0561A, 0xFF120500,
            0xFFFFEFE2, 0xFFF0A070, 0xFFFF6A1F, 0xFFFF2A44,
            0xFFFFD9B8, 0xFF1E1410, 0xFF3A2418, 0xFF18110E, 0xFFFFEFE2
    );

    public static final RedlineTheme VIOLET_HEX = new RedlineTheme(
            "violet_hex", "VIOLET HEX", "Witch-light violet · Hexed magenta · Void ink", false,
            0xFF06030C, 0xFF0C0717, 0xFF150D24, 0xFF33205A, 0xFF45306E, 0xFF08050F,
            0xFF201538, 0xFF7C3AED, 0xFFFFFFFF,
            0xFFF3EBFF, 0xFFC9A8FF, 0xFFB388FF, 0xFFFF2A8C,
            0xFFEDE0FF, 0xFF1C1230, 0xFF2E2048, 0xFF140C22, 0xFFF3EBFF
    );

    public static final RedlineTheme TOXIC_SIGIL = new RedlineTheme(
            "toxic_sigil", "TOXIC SIGIL", "Swamp black · Radioactive sigil · Acid lime", false,
            0xFF020602, 0xFF050C05, 0xFF0C160C, 0xFF1D3A12, 0xFF2C4A22, 0xFF040804,
            0xFF132213, 0xFF7CFF2B, 0xFF061200,
            0xFFEFFFE6, 0xFFA6F07A, 0xFF9CFF3A, 0xFFD4FF3A,
            0xFFEAFFD0, 0xFF102010, 0xFF1E3418, 0xFF0B150B, 0xFFEFFFE6
    );

    public static final RedlineTheme GOLD_RELIC = new RedlineTheme(
            "gold_relic", "GOLD RELIC", "Reliquary black · Gilded sigils · Martyr red", false,
            0xFF060402, 0xFF0D0904, 0xFF17110A, 0xFF3A2A0C, 0xFF5A4218, 0xFF090603,
            0xFF231A0E, 0xFFD4A017, 0xFF120C00,
            0xFFFFF6DC, 0xFFE6C36A, 0xFFFFC93A, 0xFFFF3A3A,
            0xFFFFF0B8, 0xFF1E160C, 0xFF3E2E14, 0xFF15100A, 0xFFFFF6DC
    );

    public static final RedlineTheme ABYSS_TEAL = new RedlineTheme(
            "abyss_teal", "ABYSS TEAL", "Trench black · Bioluminescent teal · Deep-sea rose", false,
            0xFF010607, 0xFF030C0E, 0xFF081517, 0xFF0C3A3E, 0xFF1A4448, 0xFF020809,
            0xFF0F2124, 0xFF14B8A6, 0xFF001412,
            0xFFE6FFFC, 0xFF7FE6DA, 0xFF2EF2D8, 0xFFFF2A6A,
            0xFFD0FFF8, 0xFF0C1E20, 0xFF183236, 0xFF071315, 0xFFE6FFFC
    );

    public static final RedlineTheme ROSE_GRIMOIRE = new RedlineTheme(
            "rose_grimoire", "ROSE GRIMOIRE", "Vellum night · Thorned rose · Pale petal ink", false,
            0xFF080306, 0xFF10060C, 0xFF1C0B15, 0xFF4A1838, 0xFF5A2A48, 0xFF0A0408,
            0xFF2A1222, 0xFFC2185B, 0xFFFFFFFF,
            0xFFFFEAF3, 0xFFF4A6C8, 0xFFFF5C9A, 0xFFFFB3CF,
            0xFFFFE0EC, 0xFF24101C, 0xFF3E1A30, 0xFF1A0A14, 0xFFFFEAF3
    );

    public static final RedlineTheme PURE_OLED = new RedlineTheme(
            "pure_oled", "PURE OLED", "True #000 · Red-on-black labels · Zero glow waste", false,
            0xFF000000, 0xFF000000, 0xFF000000, 0xFF2A0008, 0xFF3A0A12, 0xFF000000,
            0xFF0A0003, 0xFFFF1E3C, 0xFF000000,
            0xFFFF2A44, 0xFFFF6B80, 0xFFFF1E3C, 0xFFFF8FA3,
            0xFFFFE8EC, 0xFF0A0003, 0xFF2A0008, 0xFF000000, 0xFFFF2A44
    );

    // ── A1: custom accent (hue + background tint chosen in Settings) ──
    public static final String CUSTOM_ID = "custom_accent";
    public static final int CUSTOM_DEFAULT_HUE = 352;
    public static final int CUSTOM_DEFAULT_TINT = 35;
    /** Placeholder listed in {@link #ALL}; the live one is built by {@link #custom(int, int)}. */
    public static final RedlineTheme CUSTOM_ACCENT = custom(CUSTOM_DEFAULT_HUE, CUSTOM_DEFAULT_TINT);

    /**
     * Builds a full dark palette from one accent hue (0..359) and a background tint (0..100 — how much
     * of the hue bleeds into the black chassis). Every text token is contrast-enforced (≥ 4.5:1).
     */
    public static RedlineTheme custom(int hueDeg, int tintPct) {
        float h = ((hueDeg % 360) + 360) % 360;
        float t = Math.max(0, Math.min(100, tintPct)) / 100f;
        float bs = 0.30f + 0.55f * t;                      // background saturation
        int deck = hsv(h, bs, 0.016f + 0.020f * t);
        int toolbar = hsv(h, bs, 0.034f + 0.026f * t);
        int key = hsv(h, bs, 0.072f + 0.040f * t);
        int special = hsv(h, bs, 0.115f + 0.050f * t);
        int edge = hsv(h, bs, 0.024f);
        int accent = hsv(h, 0.86f, 1.0f);
        int accent2 = hsv(h + 24f, 0.45f, 1.0f);
        int core = hsv(h, 0.12f, 1.0f);
        int pressed = blend(key, accent, 0.28f);
        int border = hsv(h, 0.55f, 0.30f);
        int popup = hsv(h, bs, 0.10f + 0.04f * t);
        int divider = hsv(h, 0.50f, 0.20f);
        int chip = hsv(h, bs, 0.065f + 0.035f * t);
        int action = hsv(h, 0.88f, 0.82f);
        int actionTxt = contrastRatio(0xFFFFFFFF, action) >= contrastRatio(0xFF000000, action)
                ? 0xFFFFFFFF : hsv(h, 0.9f, 0.08f);
        actionTxt = ensureContrast(actionTxt, action, 4.5);
        int primary = ensureContrast(ensureContrast(hsv(h, 0.07f, 1.0f), key, 7.0), special, 4.5);
        int hint = ensureContrast(hsv(h, 0.35f, 0.95f), key, 4.5);
        int safeAccent = ensureContrast(accent, special, 4.5);
        int safeAccent2 = ensureContrast(accent2, special, 4.5);
        int chipTxt = ensureContrast(primary, chip, 7.0);
        return new RedlineTheme(CUSTOM_ID, "CUSTOM ACCENT", "Your hue · Tuned in Settings › Custom accent", false,
                new int[]{deck, toolbar, key, pressed, border, edge, special, action, actionTxt,
                        primary, hint, safeAccent, safeAccent2, core, popup, divider, chip, chipTxt}, false);
    }

    // ── A1: top-bar style ──
    public static final int TOP_BAR_THEME = 0, TOP_BAR_MATCH = 1, TOP_BAR_DARKER = 2, TOP_BAR_GLASS = 3,
            TOP_BAR_ACCENT = 4;
    public static final String[] TOP_BAR_STYLES = {
            "Theme tuned", "Match keys", "Darker", "Transparent glass", "Accent-tinted"};

    /**
     * Folds Key Studio colour overrides (0 = use theme) into the theme so the top bar, chips, popups and
     * panel headers share the keys' palette, then applies the chosen top-bar style.
     */
    public static RedlineTheme unify(RedlineTheme base, int skinFill, int skinSpecial, int skinLabel,
                                     int skinAccent, int topBarStyle) {
        if (base == null) base = REDLINE_CRIMSON;
        boolean skinned = skinFill != 0 || skinSpecial != 0 || skinLabel != 0 || skinAccent != 0;
        if (!skinned && topBarStyle == TOP_BAR_THEME) return base;
        int[] t = base.tokens();
        boolean light = base.isLight;
        if (skinFill != 0) {
            int f = 0xFF000000 | skinFill;
            t[T_KEY] = f;
            t[T_DECK] = blend(t[T_DECK], f, 0.22f);
            t[T_TOOLBAR] = blend(t[T_TOOLBAR], f, 0.40f);
            t[T_CHIP] = blend(t[T_CHIP], f, 0.75f);
            t[T_POPUP] = blend(f, light ? 0xFFFFFFFF : 0xFF000000, 0.10f);
            t[T_EDGE] = blend(f, 0xFF000000, 0.55f);
        }
        if (skinSpecial != 0) t[T_SPECIAL] = 0xFF000000 | skinSpecial;
        if (skinAccent != 0) {
            int a = 0xFF000000 | skinAccent;
            t[T_ACCENT] = a;
            t[T_ACCENT2] = blend(a, light ? 0xFF000000 : 0xFFFFFFFF, 0.38f);
            t[T_CORE] = blend(a, light ? 0xFF000000 : 0xFFFFFFFF, 0.72f);
            t[T_PRESSED] = blend(t[T_KEY], a, 0.28f);
            t[T_BORDER] = blend(t[T_BORDER], a, 0.35f);
            t[T_DIVIDER] = blend(t[T_DECK], a, 0.30f);
        }
        if (skinLabel != 0) {
            t[T_PRIMARY] = 0xFF000000 | skinLabel;
            t[T_CHIP_TEXT] = t[T_PRIMARY];
        }
        boolean glass = false;
        int ink = light ? 0xFF000000 : 0xFFFFFFFF;
        switch (topBarStyle) {
            case TOP_BAR_MATCH:
                t[T_TOOLBAR] = blend(t[T_DECK], t[T_KEY], 0.70f);
                t[T_CHIP] = t[T_SPECIAL];
                t[T_DIVIDER] = t[T_BORDER];
                break;
            case TOP_BAR_DARKER:
                t[T_TOOLBAR] = light ? blend(t[T_DECK], 0xFF000000, 0.10f) : blend(t[T_DECK], 0xFF000000, 0.65f);
                t[T_CHIP] = light ? blend(t[T_KEY], 0xFF000000, 0.06f) : blend(t[T_KEY], 0xFF000000, 0.30f);
                t[T_DIVIDER] = blend(t[T_DIVIDER], 0xFF000000, 0.30f);
                break;
            case TOP_BAR_GLASS:
                glass = true;
                t[T_TOOLBAR] = blend(t[T_DECK], ink, light ? 0.04f : 0.06f);
                t[T_CHIP] = blend(t[T_TOOLBAR], ink, light ? 0.06f : 0.08f);
                t[T_DIVIDER] = blend(t[T_TOOLBAR], ink, 0.22f);
                break;
            case TOP_BAR_ACCENT:
                t[T_TOOLBAR] = blend(t[T_DECK], t[T_ACCENT], light ? 0.14f : 0.18f);
                t[T_CHIP] = blend(t[T_KEY], t[T_ACCENT], light ? 0.16f : 0.24f);
                t[T_DIVIDER] = blend(t[T_DECK], t[T_ACCENT], 0.55f);
                break;
            default:
                break;
        }
        // Re-enforce readability after every override.
        t[T_PRIMARY] = ensureContrast(t[T_PRIMARY], t[T_KEY], 4.5);
        t[T_HINT] = ensureContrast(t[T_HINT], t[T_KEY], 4.5);
        t[T_CHIP_TEXT] = ensureContrast(ensureContrast(t[T_CHIP_TEXT], t[T_CHIP], 4.5), t[T_TOOLBAR], 4.5);
        return new RedlineTheme(base.id, base.name, base.subtitle, light, t, glass);
    }

    /** HSV (h in degrees, s/v in 0..1) to opaque ARGB. */
    public static int hsv(float h, float s, float v) {
        return android.graphics.Color.HSVToColor(new float[]{((h % 360f) + 360f) % 360f,
                Math.max(0f, Math.min(1f, s)), Math.max(0f, Math.min(1f, v))});
    }

    /** Linear RGB mix of two colours (keeps {@code c0}'s alpha). */
    public static int mix(int c0, int c1, float t) {
        return blend(c0, c1, t);
    }
    // ── end A1 ──

    public static final RedlineTheme[] ALL = new RedlineTheme[]{
            OMEGA_SOVEREIGN,
            REDLINE_CRIMSON,
            // ── A1 ──
            PURE_OLED,
            BLOODMOON,
            OBSIDIAN_EMBER,
            ROSE_GRIMOIRE,
            VIOLET_HEX,
            TOXIC_SIGIL,
            GOLD_RELIC,
            ABYSS_TEAL,
            CUSTOM_ACCENT,
            // ── end A1 ──
            AXIOM_VOID,
            AETHERIUM_GOLD,
            SITH_LORD,
            CYBER_PULSE,
            AMBER_TERMINAL,
            VENOM_MATRIX,
            STEALTH_OBSIDIAN,
            APEX_TITANIUM,
            SOLAR_ECLIPSE,
            ARCTIC_DAYLIGHT,
            SAKURA_CARBON,
            GHOST_MONOCHROME,
            DYNAMIC_YOU
    };

    public static RedlineTheme byId(String id) {
        if (id != null) {
            for (RedlineTheme t : ALL) {
                if (t.id.equals(id)) return t;
            }
        }
        return REDLINE_CRIMSON;
    }

    /**
     * Resolves a theme ID with live Material You system palette support on Android 12+ (API 31+).
     */
    public static RedlineTheme resolve(Context ctx, String id) {
        if (DYNAMIC_YOU.id.equals(id)) {
            return resolveDynamic(ctx);
        }
        return byId(id);
    }

    /**
     * Builds a live Material You palette from Android 12+ {@code android.R.color.system_*} tokens,
     * automatically adapting to system Dark / Light mode and guaranteeing WCAG AA+ contrast.
     * Falls back cleanly to the static {@link #DYNAMIC_YOU} palette on API &lt; 31 or null Context.
     */
    public static RedlineTheme resolveDynamic(Context ctx) {
        if (ctx == null || Build.VERSION.SDK_INT < 31) {
            return DYNAMIC_YOU;
        }
        try {
            int uiMode = ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
            boolean dark = (uiMode == Configuration.UI_MODE_NIGHT_YES);
            if (dark) {
                int deck = ctx.getColor(android.R.color.system_neutral1_900);
                int toolbar = blend(deck, ctx.getColor(android.R.color.system_neutral2_800), 0.30f);
                int key = ctx.getColor(android.R.color.system_neutral1_800);
                int special = ctx.getColor(android.R.color.system_neutral2_800);
                int accent1 = ctx.getColor(android.R.color.system_accent1_200);
                int accent2 = ctx.getColor(android.R.color.system_accent3_200);
                int pressed = blend(key, accent1, 0.24f);
                int border = ctx.getColor(android.R.color.system_neutral2_700);
                int edge = blend(deck, 0xFF000000, 0.45f);
                int actionBg = ctx.getColor(android.R.color.system_accent1_300);
                int actionText = ensureContrast(ctx.getColor(android.R.color.system_accent1_900), actionBg, 5.0);
                int primary = ensureContrast(ctx.getColor(android.R.color.system_neutral1_50), key, 7.0);
                int hint = ensureContrast(ctx.getColor(android.R.color.system_neutral2_200), key, 4.5);
                int safeAccent1 = ensureContrast(accent1, special, 5.0);
                int safeAccent2 = ensureContrast(accent2, special, 5.0);
                int core = ctx.getColor(android.R.color.system_accent1_100);
                int popup = blend(key, accent1, 0.14f);
                int divider = ctx.getColor(android.R.color.system_neutral2_700);
                int chip = blend(toolbar, key, 0.65f);
                int chipTxt = ensureContrast(primary, chip, 7.0);
                return new RedlineTheme(
                        DYNAMIC_YOU.id, DYNAMIC_YOU.name, DYNAMIC_YOU.subtitle, false,
                        deck, toolbar, key, pressed, border, edge,
                        special, actionBg, actionText,
                        primary, hint, safeAccent1, safeAccent2,
                        core, popup, divider, chip, chipTxt
                );
            } else {
                int deck = ctx.getColor(android.R.color.system_neutral2_100);
                int toolbar = blend(deck, ctx.getColor(android.R.color.system_neutral2_200), 0.35f);
                int key = ctx.getColor(android.R.color.system_neutral1_10);
                int special = ctx.getColor(android.R.color.system_neutral2_200);
                int accent1 = ctx.getColor(android.R.color.system_accent1_600);
                int accent2 = ctx.getColor(android.R.color.system_accent3_600);
                int pressed = ctx.getColor(android.R.color.system_accent1_100);
                int border = ctx.getColor(android.R.color.system_neutral2_300);
                int edge = ctx.getColor(android.R.color.system_neutral2_300);
                int actionBg = ctx.getColor(android.R.color.system_accent1_600);
                int actionText = ensureContrast(0xFFFFFFFF, actionBg, 5.0);
                int primary = ensureContrast(ctx.getColor(android.R.color.system_neutral1_900), key, 7.0);
                int hint = ensureContrast(ctx.getColor(android.R.color.system_neutral2_700), key, 4.5);
                int safeAccent1 = ensureContrast(accent1, special, 5.0);
                int safeAccent2 = ensureContrast(accent2, special, 5.0);
                int core = ctx.getColor(android.R.color.system_accent1_500);
                int popup = key;
                int divider = ctx.getColor(android.R.color.system_neutral2_300);
                int chip = ctx.getColor(android.R.color.system_neutral1_50);
                int chipTxt = ensureContrast(primary, chip, 7.0);
                return new RedlineTheme(
                        DYNAMIC_YOU.id, DYNAMIC_YOU.name, DYNAMIC_YOU.subtitle, true,
                        deck, toolbar, key, pressed, border, edge,
                        special, actionBg, actionText,
                        primary, hint, safeAccent1, safeAccent2,
                        core, popup, divider, chip, chipTxt
                );
            }
        } catch (Throwable ignored) {
            return DYNAMIC_YOU;
        }
    }

    public static int withAlpha(int color, int alpha) {
        int a = Math.max(0, Math.min(255, alpha));
        return (a << 24) | (color & 0x00FFFFFF);
    }

    /**
     * WCAG 2.1 relative luminance in [0.0, 1.0] for an ARGB color (ignoring alpha).
     */
    public static double relativeLuminance(int color) {
        double r = linearizeChannel((color >> 16) & 0xFF);
        double g = linearizeChannel((color >> 8) & 0xFF);
        double b = linearizeChannel(color & 0xFF);
        return 0.2126 * r + 0.7152 * g + 0.0722 * b;
    }

    /**
     * WCAG 2.1 contrast ratio in [1.0, 21.0] between foreground and background colors.
     */
    public static double contrastRatio(int fg, int bg) {
        double l1 = relativeLuminance(fg);
        double l2 = relativeLuminance(bg);
        double lighter = Math.max(l1, l2);
        double darker = Math.min(l1, l2);
        return (lighter + 0.05) / (darker + 0.05);
    }

    /**
     * Adjusts {@code fg} toward white or black (whichever yields higher contrast against {@code bg})
     * by the minimum amount required to achieve at least {@code minRatio} WCAG contrast.
     * Preserves {@code fg}'s alpha channel.
     */
    public static int ensureContrast(int fg, int bg, double minRatio) {
        double targetRatio = Math.max(1.0, Math.min(21.0, minRatio));
        if (contrastRatio(fg, bg) >= targetRatio) {
            return fg;
        }
        int alpha = (fg >>> 24) & 0xFF;
        double whiteRatio = contrastRatio(0xFFFFFFFF, bg);
        double blackRatio = contrastRatio(0xFF000000, bg);
        int target = (whiteRatio >= blackRatio) ? 0xFFFFFFFF : 0xFF000000;
        if (Math.max(whiteRatio, blackRatio) < targetRatio) {
            return (alpha << 24) | (target & 0x00FFFFFF);
        }

        float lo = 0f;
        float hi = 1f;
        int best = target;
        for (int i = 0; i < 12; i++) {
            float mid = (lo + hi) * 0.5f;
            int candidate = blend(fg, target, mid);
            if (contrastRatio(candidate, bg) >= targetRatio) {
                best = candidate;
                hi = mid;
            } else {
                lo = mid;
            }
        }
        return (alpha << 24) | (best & 0x00FFFFFF);
    }

    private static double linearizeChannel(int channel) {
        double s = channel / 255.0;
        return (s <= 0.04045) ? (s / 12.92) : Math.pow((s + 0.055) / 1.055, 2.4);
    }

    private static int blend(int c0, int c1, float t) {
        float f = Math.max(0f, Math.min(1f, t));
        int a = (c0 >>> 24) & 0xFF;
        int r0 = (c0 >> 16) & 0xFF, g0 = (c0 >> 8) & 0xFF, b0 = c0 & 0xFF;
        int r1 = (c1 >> 16) & 0xFF, g1 = (c1 >> 8) & 0xFF, b1 = c1 & 0xFF;
        int r = Math.max(0, Math.min(255, Math.round(r0 + (r1 - r0) * f)));
        int g = Math.max(0, Math.min(255, Math.round(g0 + (g1 - g0) * f)));
        int b = Math.max(0, Math.min(255, Math.round(b0 + (b1 - b0) * f)));
        return (a << 24) | (r << 16) | (g << 8) | b;
    }
}
