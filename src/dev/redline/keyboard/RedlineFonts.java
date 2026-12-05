package dev.redline.keyboard;

import android.content.Context;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * Bundled pro cyberpunk/terminal Typeface manager + custom user .ttf/.otf loader.
 * Caches base and weighted Typefaces in memory so onDraw() performs zero allocations and zero native leaks.
 */
public final class RedlineFonts {

    public static final class FontOption {
        public final String id;
        public final String name;
        public final String subtitle;
        public final String assetPath; // null for system or custom
        public final boolean isHeavyWeight;
        public final float opticalScale;
        public final float baselineShift;

        public FontOption(String id, String name, String subtitle, String assetPath) {
            this(id, name, subtitle, assetPath, false, 1.0f, 0.0f);
        }

        public FontOption(String id, String name, String subtitle, String assetPath,
                          boolean isHeavyWeight, float opticalScale, float baselineShift) {
            this.id = id;
            this.name = name;
            this.subtitle = subtitle;
            this.assetPath = assetPath;
            this.isHeavyWeight = isHeavyWeight;
            this.opticalScale = opticalScale;
            this.baselineShift = baselineShift;
        }
    }

    public static final String ID_RAJDHANI = "rajdhani";
    public static final String ID_ORBITRON = "orbitron";
    public static final String ID_OXANIUM = "oxanium";
    public static final String ID_JETBRAINS = "jetbrainsmono";
    public static final String ID_SHARETECH = "sharetechmono";
    public static final String ID_JETBRAINS_HEAVY = "jetbrains-heavy";
    public static final String ID_ARCHIVO_BLACK = "archivo-black";
    public static final String ID_DEJAVU_SERIF = "dejavu-serif";
    public static final String ID_PIRATA_ONE = "pirata-one";
    public static final String ID_GRENZE_BLACK = "grenze-black";
    public static final String ID_SYSTEM = "system_sans";
    public static final String ID_CUSTOM = "custom_file";

    public static final FontOption[] BUILT_IN = new FontOption[]{
            new FontOption(ID_RAJDHANI, "TACTICAL TECH", "Rajdhani · Razor angular cyberpunk",
                    "fonts/rajdhani.ttf", false, 1.06f, 0.0f),
            new FontOption(ID_OXANIUM, "PLASMA DISPLAY", "Oxanium · Futuristic neon geometry",
                    "fonts/oxanium.ttf", false, 1.00f, 0.0f),
            new FontOption(ID_ORBITRON, "CYBER HUD", "Orbitron · Bold Sith sci-fi display",
                    "fonts/orbitron.ttf", false, 0.88f, 0.0f),
            new FontOption(ID_JETBRAINS, "REDLINE MONO", "JetBrains Mono · Crisp dev monospace",
                    "fonts/jetbrainsmono.ttf", false, 0.95f, 0.0f),
            new FontOption(ID_SHARETECH, "TERMINAL CRT", "Share Tech Mono · Retro hacker CRT",
                    "fonts/sharetechmono.ttf", false, 1.02f, 0.0f),
            new FontOption(ID_JETBRAINS_HEAVY, "REDLINE MONO HEAVY", "JetBrains Mono ExtraBold · Heavy fixed-width",
                    "fonts/jetbrainsmono-extrabold.ttf", true, 0.94f, 0.0f),
            new FontOption(ID_ARCHIVO_BLACK, "ARCHIVO BLACK", "Black-weight sans · Thick, clean strokes",
                    "fonts/archivo-black.ttf", true, 0.94f, 0.0f),
            new FontOption(ID_DEJAVU_SERIF, "CONDENSED SERIF", "DejaVu Serif Condensed · Classic and legible",
                    "fonts/dejavu-serif-condensed.ttf", false, 0.96f, 0.0f),
            new FontOption(ID_PIRATA_ONE, "PIRATA ONE", "Hand-drawn display · Sharp blackletter",
                    "fonts/pirata-one.ttf", false, 1.12f, 0.03f),
            new FontOption(ID_GRENZE_BLACK, "GRENZE GOTHIC BLACK", "Grenze Gotisch Black · Heavy gothic serif",
                    "fonts/grenze-gotisch-black.ttf", true, 1.04f, 0.02f),
            new FontOption(ID_SYSTEM, "CLEAN SANS", "Android System Sans · Minimal neutral",
                    null, false, 1.00f, 0.0f)
    };

    private static final String CUSTOM_FONT_FILENAME = "custom_user_font.ttf";

    // ◈ Dev bar (ESC · TAB · CTRL · ALT · arrows) font slot, independent of the keys.
    public static final String DEVBAR_KEYBOARD = "";          // same font as the keys
    public static final String DEVBAR_PIXEL = "pixel";        // bundled Silkscreen (SIL OFL 1.1)
    public static final String DEVBAR_CUSTOM = "custom";      // user-imported .ttf/.otf (e.g. Dactyl)
    private static final String DEVBAR_PIXEL_ASSET = "fonts/silkscreen.ttf";
    private static final String DEVBAR_FONT_FILENAME = "devbar_user_font.ttf";
    private static final String ID_DEVBAR = "devbar_" + DEVBAR_CUSTOM;   // cache key of the imported one
    private static final int MIN_FONT_BYTES = 1024;
    private static final int MAX_FONT_BYTES = 12 * 1024 * 1024; // 12MB safety cap

    private static final Map<String, Typeface> BASE_CACHE = new HashMap<>();
    private static final Map<String, Typeface> CACHE = new HashMap<>();
    private static final Object IMPORT_LOCK = new Object();

    private static Context safeAppContext(Context ctx) {
        if (ctx == null) return null;
        Context app = ctx.getApplicationContext();
        return app != null ? app : ctx;
    }

    public static FontOption findById(String id) {
        if (id == null || id.isEmpty()) return null;
        for (FontOption opt : BUILT_IN) {
            if (opt.id.equals(id)) return opt;
        }
        return null;
    }

    public static File getCustomFontFile(Context ctx) {
        Context app = safeAppContext(ctx);
        if (app == null) return null;
        File dir = app.getFilesDir();
        return dir != null ? new File(dir, CUSTOM_FONT_FILENAME) : null;
    }

    private static File getDevBarFontFile(Context ctx) {
        Context app = safeAppContext(ctx);
        if (app == null) return null;
        File dir = app.getFilesDir();
        return dir != null ? new File(dir, DEVBAR_FONT_FILENAME) : null;
    }

    public static boolean hasCustomFont(Context ctx) {
        if (ctx == null) return false;
        try {
            File f = getCustomFontFile(ctx);
            return f != null && f.isFile() && f.length() >= MIN_FONT_BYTES;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean hasDevBarFont(Context ctx) {
        if (ctx == null) return false;
        try {
            File f = getDevBarFontFile(ctx);
            return f != null && f.isFile() && f.length() >= MIN_FONT_BYTES;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void deleteCustomFont(Context ctx) {
        if (ctx == null) return;
        synchronized (IMPORT_LOCK) {
            try {
                File f = getCustomFontFile(ctx);
                if (f != null && f.exists()) f.delete();
            } catch (Throwable ignored) {}
            evictCachePrefix(ID_CUSTOM);
        }
    }

    /**
     * Checks whether the first 4 bytes match a valid SFNT/TrueType/OpenType/TTC font header.
     */
    private static boolean hasValidFontMagic(byte[] hdr, int len) {
        if (hdr == null || len < 4) return false;
        int b0 = hdr[0] & 0xFF;
        int b1 = hdr[1] & 0xFF;
        int b2 = hdr[2] & 0xFF;
        int b3 = hdr[3] & 0xFF;
        // TrueType: 0x00010000
        if (b0 == 0x00 && b1 == 0x01 && b2 == 0x00 && b3 == 0x00) return true;
        // OpenType CFF: "OTTO"
        if (b0 == 'O' && b1 == 'T' && b2 == 'T' && b3 == 'O') return true;
        // Apple TrueType: "true"
        if (b0 == 't' && b1 == 'r' && b2 == 'u' && b3 == 'e') return true;
        // TrueType Collection: "ttcf"
        if (b0 == 't' && b1 == 't' && b2 == 'c' && b3 == 'f') return true;
        return false;
    }

    public static boolean importCustomFont(Context ctx, Uri uri) {
        return importFontInto(ctx, uri, CUSTOM_FONT_FILENAME, ID_CUSTOM);
    }

    public static boolean importDevBarFont(Context ctx, Uri uri) {
        return importFontInto(ctx, uri, DEVBAR_FONT_FILENAME, ID_DEVBAR);
    }

    public static void deleteDevBarFont(Context ctx) {
        if (ctx == null) return;
        synchronized (IMPORT_LOCK) {
            try {
                File f = getDevBarFontFile(ctx);
                if (f != null && f.exists()) f.delete();
            } catch (Throwable ignored) {}
            evictCachePrefix(ID_DEVBAR);
        }
    }

    /** Dev-bar typeface for "pixel" / "custom", or null to use the keyboard's own UI font. */
    public static Typeface loadDevBar(Context ctx, String which) {
        if (ctx == null || which == null || which.isEmpty()) return null;
        String key = "devbar_" + which;
        synchronized (CACHE) {
            Typeface cached = CACHE.get(key);
            if (cached != null) return cached;
        }
        Typeface tf = null;
        try {
            Context app = safeAppContext(ctx);
            if (app != null) {
                if (DEVBAR_PIXEL.equals(which)) {
                    tf = Typeface.createFromAsset(app.getAssets(), DEVBAR_PIXEL_ASSET);
                } else if (DEVBAR_CUSTOM.equals(which)) {
                    File f = getDevBarFontFile(app);
                    if (f != null && f.isFile() && f.length() >= MIN_FONT_BYTES) {
                        tf = Typeface.createFromFile(f);
                    }
                }
            }
        } catch (Throwable ignored) {}
        if (tf == null || tf == Typeface.DEFAULT) return null;
        synchronized (CACHE) {
            CACHE.put(key, tf);
        }
        return tf;
    }

    private static boolean importFontInto(Context ctx, Uri uri, String fileName, String cacheId) {
        if (ctx == null || uri == null) return false;
        Context app = safeAppContext(ctx);
        if (app == null) return false;
        File dir = app.getFilesDir();
        if (dir == null) return false;

        synchronized (IMPORT_LOCK) {
            File tmp = new File(dir, fileName + ".tmp");
            File dest = new File(dir, fileName);

            try {
                int total = 0;
                byte[] header = new byte[4];
                int headerRead = 0;

                try (InputStream in = app.getContentResolver().openInputStream(uri)) {
                    if (in == null) return false;

                    // Validate 4-byte font magic BEFORE creating or writing any temp file on disk
                    while (headerRead < 4) {
                        int n = in.read(header, headerRead, 4 - headerRead);
                        if (n <= 0) break;
                        headerRead += n;
                    }
                    if (!hasValidFontMagic(header, headerRead)) {
                        return false;
                    }

                    try (FileOutputStream out = new FileOutputStream(tmp)) {
                        out.write(header, 0, headerRead);
                        total = headerRead;

                        byte[] buf = new byte[16384];
                        int n;
                        while ((n = in.read(buf)) > 0) {
                            total += n;
                            if (total > MAX_FONT_BYTES) {
                                return false;
                            }
                            out.write(buf, 0, n);
                        }
                        out.flush();
                        try {
                            out.getFD().sync();
                        } catch (Throwable ignored) {}
                    }
                }

                // Reject truncated files BEFORE calling native Typeface parser
                if (total < MIN_FONT_BYTES) {
                    return false;
                }

                // Validate font parses cleanly after stream is fully closed
                Typeface test = Typeface.createFromFile(tmp);
                if (test == null || test == Typeface.DEFAULT) {
                    return false;
                }

                // Atomic POSIX replace; if rename fails, preserve previous file on failure
                if (!tmp.renameTo(dest)) {
                    if (dest.exists() && dest.delete() && tmp.renameTo(dest)) {
                        // replaced after explicit delete
                    } else {
                        return false;
                    }
                }

                evictCachePrefix(cacheId);
                return true;
            } catch (Throwable t) {
                return false;
            } finally {
                if (tmp.exists()) {
                    try { tmp.delete(); } catch (Throwable ignored) {}
                }
            }
        }
    }

    private static void evictCachePrefix(String cacheId) {
        String prefix = cacheId + "_";
        synchronized (CACHE) {
            BASE_CACHE.remove(cacheId);
            CACHE.remove(cacheId);
            Iterator<String> it = CACHE.keySet().iterator();
            while (it.hasNext()) {
                if (it.next().startsWith(prefix)) {
                    it.remove();
                }
            }
        }
    }

    public static Typeface load(Context ctx, String fontId, boolean bold) {
        return load(ctx, fontId, bold ? 1 : 0);
    }

    public static Typeface load(Context ctx, String fontId, int weight) {
        if (fontId == null || fontId.isEmpty()) fontId = ID_RAJDHANI;
        int clampedWeight = Math.max(0, Math.min(2, weight));
        String cacheKey = fontId + "_" + clampedWeight;

        Typeface base = null;
        synchronized (CACHE) {
            Typeface cached = CACHE.get(cacheKey);
            if (cached != null) return cached;
            base = BASE_CACHE.get(fontId);
        }

        boolean isSystem = ID_SYSTEM.equals(fontId);
        FontOption opt = findById(fontId);
        boolean fellBack = false;

        if (base == null) {
            if (isSystem) {
                base = Typeface.SANS_SERIF;
            } else {
                Context app = safeAppContext(ctx);
                if (app != null) {
                    if (ID_CUSTOM.equals(fontId)) {
                        try {
                            File f = getCustomFontFile(app);
                            if (f != null && f.isFile() && f.length() >= MIN_FONT_BYTES) {
                                Typeface candidate = Typeface.createFromFile(f);
                                if (candidate != null && candidate != Typeface.DEFAULT) {
                                    base = candidate;
                                }
                            }
                        } catch (Throwable ignored) {}
                    } else if (opt != null && opt.assetPath != null) {
                        try {
                            base = Typeface.createFromAsset(app.getAssets(), opt.assetPath);
                        } catch (Throwable ignored) {}
                    }
                }
                if (base == null) {
                    fellBack = true;
                    base = Typeface.SANS_SERIF;
                }
            }
            if (!fellBack || isSystem) {
                synchronized (CACHE) {
                    BASE_CACHE.put(fontId, base);
                }
            }
        }

        Typeface finalTf;
        try {
            if (opt != null && opt.isHeavyWeight && !fellBack) {
                // Already Black/ExtraBold static face: skip synthetic emboldening to avoid smeared counters
                finalTf = base;
            } else if (clampedWeight == 2 && Build.VERSION.SDK_INT >= 28) {
                finalTf = Typeface.create(base, 900, false);
            } else if (clampedWeight > 0) {
                finalTf = Typeface.create(base, Typeface.BOLD);
            } else {
                finalTf = base;
            }
            if (finalTf == null) finalTf = base;
        } catch (Throwable t) {
            finalTf = Typeface.SANS_SERIF;
        }

        // Never poison the cache with fallback SANS_SERIF (e.g. ctx == null or unimported custom font)
        if (!fellBack || isSystem) {
            synchronized (CACHE) {
                CACHE.put(cacheKey, finalTf);
            }
        }
        return finalTf;
    }
}
