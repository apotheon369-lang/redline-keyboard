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

    private RedlineTheme(
            String id, String name, String subtitle, boolean isLight,
            int deckBg, int toolbarBg, int keyBg, int keyPressedBg, int keyBorder, int keyEdgeBg,
            int specialKeyBg, int actionKeyBg, int actionKeyText,
            int primaryText, int hintText, int accentPrimary, int accentSecondary,
            int neonCore, int popupBg, int dividerColor, int chipBg, int chipText) {
        this.id = id;
        this.name = name;
        this.subtitle = subtitle;
        this.isLight = isLight;
        this.deckBg = deckBg;
        this.toolbarBg = toolbarBg;
        this.keyBg = keyBg;
        this.keyPressedBg = keyPressedBg;
        this.keyBorder = keyBorder;
        this.keyEdgeBg = keyEdgeBg;
        this.specialKeyBg = specialKeyBg;
        this.actionKeyBg = actionKeyBg;
        this.actionKeyText = actionKeyText;
        this.primaryText = primaryText;
        this.hintText = hintText;
        this.accentPrimary = accentPrimary;
        this.accentSecondary = accentSecondary;
        this.neonCore = neonCore;
        this.popupBg = popupBg;
        this.dividerColor = dividerColor;
        this.chipBg = chipBg;
        this.chipText = chipText;
    }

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

    public static final RedlineTheme[] ALL = new RedlineTheme[]{
            REDLINE_CRIMSON,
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
