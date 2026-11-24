package dev.redline.keyboard;

import android.content.Context;
import android.graphics.Typeface;
import android.net.Uri;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/**
 * Bundled pro cyberpunk/terminal Typeface manager + custom user .ttf/.otf loader.
 * Caches Typefaces in memory so onDraw() performs zero allocations and zero native leaks.
 */
public final class RedlineFonts {

    public static final class FontOption {
        public final String id;
        public final String name;
        public final String subtitle;
        public final String assetPath; // null for system or custom

        public FontOption(String id, String name, String subtitle, String assetPath) {
            this.id = id;
            this.name = name;
            this.subtitle = subtitle;
            this.assetPath = assetPath;
        }
    }

    public static final String ID_RAJDHANI = "rajdhani";
    public static final String ID_ORBITRON = "orbitron";
    public static final String ID_OXANIUM = "oxanium";
    public static final String ID_JETBRAINS = "jetbrainsmono";
    public static final String ID_SHARETECH = "sharetechmono";
    public static final String ID_SYSTEM = "system_sans";
    public static final String ID_CUSTOM = "custom_file";

    public static final FontOption[] BUILT_IN = new FontOption[]{
            new FontOption(ID_RAJDHANI, "TACTICAL TECH", "Rajdhani · Razor angular cyberpunk", "fonts/rajdhani.ttf"),
            new FontOption(ID_OXANIUM, "PLASMA DISPLAY", "Oxanium · Futuristic neon geometry", "fonts/oxanium.ttf"),
            new FontOption(ID_ORBITRON, "CYBER HUD", "Orbitron · Bold Sith sci-fi display", "fonts/orbitron.ttf"),
            new FontOption(ID_JETBRAINS, "REDLINE MONO", "JetBrains Mono · Crisp dev monospace", "fonts/jetbrainsmono.ttf"),
            new FontOption(ID_SHARETECH, "TERMINAL CRT", "Share Tech Mono · Retro hacker CRT", "fonts/sharetechmono.ttf"),
            new FontOption(ID_SYSTEM, "CLEAN SANS", "Android System Sans · Minimal neutral", null)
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
    private static final Map<String, Typeface> CACHE = new HashMap<>();

    private static Context safeAppContext(Context ctx) {
        if (ctx == null) return null;
        Context app = ctx.getApplicationContext();
        return app != null ? app : ctx;
    }

    public static File getCustomFontFile(Context ctx) {
        Context app = safeAppContext(ctx);
        return new File(app.getFilesDir(), CUSTOM_FONT_FILENAME);
    }

    public static boolean hasCustomFont(Context ctx) {
        if (ctx == null) return false;
        try {
            File f = getCustomFontFile(ctx);
            return f.isFile() && f.length() >= MIN_FONT_BYTES;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void deleteCustomFont(Context ctx) {
        if (ctx == null) return;
        try {
            File f = getCustomFontFile(ctx);
            if (f.exists()) f.delete();
        } catch (Throwable ignored) {}
        synchronized (CACHE) {
            CACHE.remove(ID_CUSTOM + "_0");
            CACHE.remove(ID_CUSTOM + "_1");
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
        try {
            File f = new File(safeAppContext(ctx).getFilesDir(), DEVBAR_FONT_FILENAME);
            if (f.exists()) f.delete();
        } catch (Throwable ignored) {}
        synchronized (CACHE) {
            CACHE.remove(ID_DEVBAR);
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
            if (DEVBAR_PIXEL.equals(which)) {
                tf = Typeface.createFromAsset(app.getAssets(), DEVBAR_PIXEL_ASSET);
            } else if (DEVBAR_CUSTOM.equals(which)) {
                File f = new File(app.getFilesDir(), DEVBAR_FONT_FILENAME);
                if (f.isFile() && f.length() >= MIN_FONT_BYTES) tf = Typeface.createFromFile(f);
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
        File tmp = new File(app.getFilesDir(), fileName + ".tmp");
        File dest = new File(app.getFilesDir(), fileName);

        try {
            int total = 0;
            byte[] header = new byte[4];
            int headerRead = 0;

            try (InputStream in = app.getContentResolver().openInputStream(uri)) {
                if (in == null) return false;
                try (FileOutputStream out = new FileOutputStream(tmp)) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        if (headerRead < 4) {
                            int copy = Math.min(4 - headerRead, n);
                            System.arraycopy(buf, 0, header, headerRead, copy);
                            headerRead += copy;
                        }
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

            // Reject truncated/non-font files BEFORE calling native Typeface parser
            if (total < MIN_FONT_BYTES || !hasValidFontMagic(header, headerRead)) {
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

            synchronized (CACHE) {
                CACHE.remove(cacheId + "_0");
                CACHE.remove(cacheId + "_1");
                CACHE.remove(cacheId);
            }
            return true;
        } catch (Throwable t) {
            return false;
        } finally {
            if (tmp.exists()) {
                try { tmp.delete(); } catch (Throwable ignored) {}
            }
        }
    }

    public static Typeface load(Context ctx, String fontId, boolean bold) {
        if (fontId == null || fontId.isEmpty()) fontId = ID_RAJDHANI;
        String cacheKey = fontId + (bold ? "_1" : "_0");
        synchronized (CACHE) {
            Typeface cached = CACHE.get(cacheKey);
            if (cached != null) return cached;
        }

        Context app = safeAppContext(ctx);
        Typeface base = null;
        if (app != null) {
            if (ID_CUSTOM.equals(fontId)) {
                try {
                    File f = getCustomFontFile(app);
                    if (f.isFile() && f.length() >= MIN_FONT_BYTES) {
                        Typeface candidate = Typeface.createFromFile(f);
                        if (candidate != null && candidate != Typeface.DEFAULT) {
                            base = candidate;
                        }
                    }
                } catch (Throwable ignored) {}
            } else {
                for (FontOption opt : BUILT_IN) {
                    if (opt.id.equals(fontId)) {
                        if (opt.assetPath != null) {
                            try {
                                base = Typeface.createFromAsset(app.getAssets(), opt.assetPath);
                            } catch (Throwable ignored) {}
                        }
                        break;
                    }
                }
            }
        }

        boolean fellBack = (base == null);
        if (fellBack) {
            base = Typeface.SANS_SERIF;
        }

        Typeface finalTf;
        try {
            finalTf = bold ? Typeface.create(base, Typeface.BOLD) : base;
            if (finalTf == null) finalTf = base;
        } catch (Throwable t) {
            finalTf = Typeface.SANS_SERIF;
        }

        // Only cache missing custom font fallback if not custom, so a future import loads immediately
        if (!fellBack || !ID_CUSTOM.equals(fontId)) {
            synchronized (CACHE) {
                CACHE.put(cacheKey, finalTf);
            }
        }
        return finalTf;
    }
}
