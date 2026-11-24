package dev.redline.keyboard;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Local-only SharedPreferences store for Redline Keyboard v2.
 * Includes corrupt-preference type recovery, strict range clamping, and live listener hooks.
 */
public final class RedlinePrefs {
    private static final String PREFS_NAME = "redline_keyboard_prefs";

    public static final String KEY_THEME = "theme_id";
    public static final String KEY_FONT = "font_id";
    public static final String KEY_CUSTOM_FONT_NAME = "custom_font_name";
    public static final String KEY_FONT_SCALE_PCT = "font_scale_pct";     // 80..135 (default 105)
    public static final String KEY_BOLD_KEYS = "bold_keys";               // default true
    public static final String KEY_NEON_INTENSITY = "neon_intensity";     // 0..100 (default 82)
    public static final String KEY_SWIPE_TYPING = "swipe_typing";         // default true
    public static final String KEY_AUTO_CORRECT = "auto_correct";         // default true
    public static final String KEY_NEXT_WORD = "next_word_predict";       // default true
    public static final String KEY_VOICE_OFFLINE = "voice_offline";       // default false
    public static final String KEY_VOICE_SMART_PUNCT = "voice_smart_punct"; // default true
    public static final String KEY_VOICE_FG_MODE = "voice_fg_mode";       // default false (auto-fallback)
    public static final String KEY_HEIGHT_PCT = "height_pct";             // 85..130 (default 104)
    public static final String KEY_NUMBER_ROW = "number_row";             // default true
    public static final String KEY_DEV_BAR_DEFAULT = "dev_bar_default";   // default false
    public static final String KEY_AUTO_DEV_TERMUX = "auto_dev_termux";   // default true
    public static final String KEY_SWIPE_UP_SYM = "swipe_up_sym";         // default true
    public static final String KEY_SPACE_CURSOR = "space_cursor";         // default true
    public static final String KEY_DOUBLE_SPACE_DOT = "double_space_dot"; // default true
    public static final String KEY_AUTO_CAPS = "auto_caps";               // default true
    public static final String KEY_SUGGESTIONS = "suggestions";           // default true
    public static final String KEY_KEY_POPUP = "key_popup";               // default true
    public static final String KEY_HAPTIC_MS = "haptic_ms";               // 0..35 (default 12)
    public static final String KEY_KEY_RADIUS_DP = "key_radius_dp";       // 2..14 (default 6)
    public static final String KEY_SNIPPETS = "custom_snippets_v1";
    public static final String KEY_INCOGNITO = "incognito_always";         // default false
    public static final String KEY_DEVBAR_FONT = "devbar_font";            // "" keyboard | "pixel" | "custom"
    public static final String KEY_DEVBAR_FONT_NAME = "devbar_font_name";  // display name of the imported font
    public static final String KEY_PINNED_CLIPS = "pinned_clips_v1";
    public static final String KEY_MIC_PERM_ASKED = "mic_perm_asked";

    private static final String SEP = "\u001F";
    private static final Pattern SEP_PATTERN = Pattern.compile(Pattern.quote(SEP));

    private static final String[] DEFAULT_SNIPPETS = new String[]{
            "sudo ",
            "git status",
            "git diff --stat",
            "ls -la ",
            "| grep -i ",
            "() => {}",
            "chmod +x ",
            "curl -sL ",
            "#!/usr/bin/env bash\n",
            "https://",
            "127.0.0.1:",
            ";shrug ¯\\_(ツ)_/¯",
            ";lh 127.0.0.1:"
    };

    private final SharedPreferences sp;

    public RedlinePrefs(Context ctx) {
        Context app = ctx.getApplicationContext();
        this.sp = (app != null ? app : ctx).getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public void registerListener(SharedPreferences.OnSharedPreferenceChangeListener listener) {
        if (listener != null) {
            sp.registerOnSharedPreferenceChangeListener(listener);
        }
    }

    public void unregisterListener(SharedPreferences.OnSharedPreferenceChangeListener listener) {
        if (listener != null) {
            sp.unregisterOnSharedPreferenceChangeListener(listener);
        }
    }

    public RedlineTheme getTheme() {
        return RedlineTheme.byId(safeGetString(KEY_THEME, RedlineTheme.REDLINE_CRIMSON.id));
    }

    public void setThemeId(String id) {
        String valid = RedlineTheme.byId(id).id;
        sp.edit().putString(KEY_THEME, valid).apply();
    }

    public String getFontId() {
        String id = safeGetString(KEY_FONT, RedlineFonts.ID_RAJDHANI);
        return (id == null || id.isEmpty()) ? RedlineFonts.ID_RAJDHANI : id;
    }

    public void setFontId(String id) {
        String safe = (id == null || id.isEmpty()) ? RedlineFonts.ID_RAJDHANI : id;
        sp.edit().putString(KEY_FONT, safe).apply();
    }

    public String getDevBarFont() {
        String v = safeGetString(KEY_DEVBAR_FONT, "");
        return v == null ? "" : v;
    }

    public void setDevBarFont(String v) {
        sp.edit().putString(KEY_DEVBAR_FONT, v == null ? "" : v).apply();
    }

    public String getDevBarFontName() {
        String n = safeGetString(KEY_DEVBAR_FONT_NAME, "");
        return n == null ? "" : n.trim();
    }

    public void setDevBarFontName(String name) {
        String safe = name == null ? "" : name.trim();
        if (safe.length() > 48) safe = safe.substring(0, 48);
        sp.edit().putString(KEY_DEVBAR_FONT_NAME, safe).apply();
    }

    public String getCustomFontName() {
        String name = safeGetString(KEY_CUSTOM_FONT_NAME, "Custom Font");
        return (name == null || name.trim().isEmpty()) ? "Custom Font" : name;
    }

    public void setCustomFontName(String name) {
        String safe = (name == null || name.trim().isEmpty()) ? "Custom Font" : name.trim();
        if (safe.length() > 48) safe = safe.substring(0, 48);
        sp.edit().putString(KEY_CUSTOM_FONT_NAME, safe).apply();
    }

    public int getFontScalePct() {
        return clamp(safeGetInt(KEY_FONT_SCALE_PCT, 105), 80, 135);
    }

    public void setFontScalePct(int pct) {
        sp.edit().putInt(KEY_FONT_SCALE_PCT, clamp(pct, 80, 135)).apply();
    }

    public boolean isBoldKeys() {
        return safeGetBoolean(KEY_BOLD_KEYS, true);
    }

    public void setBoldKeys(boolean v) {
        sp.edit().putBoolean(KEY_BOLD_KEYS, v).apply();
    }

    public int getNeonIntensity() {
        return clamp(safeGetInt(KEY_NEON_INTENSITY, 82), 0, 100);
    }

    public void setNeonIntensity(int v) {
        sp.edit().putInt(KEY_NEON_INTENSITY, clamp(v, 0, 100)).apply();
    }

    public boolean isSwipeTypingEnabled() {
        return safeGetBoolean(KEY_SWIPE_TYPING, true);
    }

    public void setSwipeTypingEnabled(boolean v) {
        sp.edit().putBoolean(KEY_SWIPE_TYPING, v).apply();
    }

    public boolean isAutoCorrectEnabled() {
        return safeGetBoolean(KEY_AUTO_CORRECT, true);
    }

    public void setAutoCorrectEnabled(boolean v) {
        sp.edit().putBoolean(KEY_AUTO_CORRECT, v).apply();
    }

    public boolean isNextWordEnabled() {
        return safeGetBoolean(KEY_NEXT_WORD, true);
    }

    public void setNextWordEnabled(boolean v) {
        sp.edit().putBoolean(KEY_NEXT_WORD, v).apply();
    }

    public boolean isVoiceOfflineOnly() {
        return safeGetBoolean(KEY_VOICE_OFFLINE, false);
    }

    public void setVoiceOfflineOnly(boolean v) {
        sp.edit().putBoolean(KEY_VOICE_OFFLINE, v).apply();
    }

    public boolean isVoiceSmartPunct() {
        return safeGetBoolean(KEY_VOICE_SMART_PUNCT, true);
    }

    public void setVoiceSmartPunct(boolean v) {
        sp.edit().putBoolean(KEY_VOICE_SMART_PUNCT, v).apply();
    }

    public boolean isVoiceForegroundMode() {
        return safeGetBoolean(KEY_VOICE_FG_MODE, false);
    }

    public void setVoiceForegroundMode(boolean v) {
        sp.edit().putBoolean(KEY_VOICE_FG_MODE, v).apply();
    }

    public int getHeightPct() {
        return clamp(safeGetInt(KEY_HEIGHT_PCT, 104), 85, 130);
    }

    public void setHeightPct(int pct) {
        sp.edit().putInt(KEY_HEIGHT_PCT, clamp(pct, 85, 130)).apply();
    }

    public boolean isNumberRowEnabled() {
        return safeGetBoolean(KEY_NUMBER_ROW, true);
    }

    public void setNumberRowEnabled(boolean v) {
        sp.edit().putBoolean(KEY_NUMBER_ROW, v).apply();
    }

    public boolean isDevBarDefault() {
        return safeGetBoolean(KEY_DEV_BAR_DEFAULT, false);
    }

    public void setDevBarDefault(boolean v) {
        sp.edit().putBoolean(KEY_DEV_BAR_DEFAULT, v).apply();
    }

    public boolean isAutoDevTermux() {
        return safeGetBoolean(KEY_AUTO_DEV_TERMUX, true);
    }

    public void setAutoDevTermux(boolean v) {
        sp.edit().putBoolean(KEY_AUTO_DEV_TERMUX, v).apply();
    }

    public boolean isSwipeUpSymEnabled() {
        return safeGetBoolean(KEY_SWIPE_UP_SYM, true);
    }

    public void setSwipeUpSymEnabled(boolean v) {
        sp.edit().putBoolean(KEY_SWIPE_UP_SYM, v).apply();
    }

    public boolean isSpaceCursorEnabled() {
        return safeGetBoolean(KEY_SPACE_CURSOR, true);
    }

    public void setSpaceCursorEnabled(boolean v) {
        sp.edit().putBoolean(KEY_SPACE_CURSOR, v).apply();
    }

    public boolean isIncognitoAlways() {
        return safeGetBoolean(KEY_INCOGNITO, false);
    }

    public void setIncognitoAlways(boolean v) {
        sp.edit().putBoolean(KEY_INCOGNITO, v).apply();
    }

    /**
     * ◈ Text shortcuts: a snippet written ";key text…" expands when you type ;key then Space.
     * key = 1..16 letters/digits. Returns the lower-case key, or null for a plain snippet.
     */
    public static String snippetTrigger(String s) {
        if (s == null || s.length() < 3 || s.charAt(0) != ';') return null;
        int sp = s.indexOf(' ');
        if (sp < 2 || sp > 17 || sp == s.length() - 1) return null;
        for (int i = 1; i < sp; i++) {
            if (!Character.isLetterOrDigit(s.charAt(i))) return null;
        }
        return s.substring(1, sp).toLowerCase(Locale.US);
    }

    /** The text a snippet inserts (its body, without any ";key " trigger prefix). */
    public static String snippetBody(String s) {
        String k = snippetTrigger(s);
        return k == null ? s : s.substring(k.length() + 2);
    }

    public boolean isDoubleSpaceDotEnabled() {
        return safeGetBoolean(KEY_DOUBLE_SPACE_DOT, true);
    }

    public void setDoubleSpaceDotEnabled(boolean v) {
        sp.edit().putBoolean(KEY_DOUBLE_SPACE_DOT, v).apply();
    }

    public boolean isAutoCapsEnabled() {
        return safeGetBoolean(KEY_AUTO_CAPS, true);
    }

    public void setAutoCapsEnabled(boolean v) {
        sp.edit().putBoolean(KEY_AUTO_CAPS, v).apply();
    }

    public boolean isSuggestionsEnabled() {
        return safeGetBoolean(KEY_SUGGESTIONS, true);
    }

    public void setSuggestionsEnabled(boolean v) {
        sp.edit().putBoolean(KEY_SUGGESTIONS, v).apply();
    }

    public boolean isKeyPopupEnabled() {
        return safeGetBoolean(KEY_KEY_POPUP, true);
    }

    public void setKeyPopupEnabled(boolean v) {
        sp.edit().putBoolean(KEY_KEY_POPUP, v).apply();
    }

    public int getHapticMs() {
        return clamp(safeGetInt(KEY_HAPTIC_MS, 12), 0, 35);
    }

    public void setHapticMs(int ms) {
        sp.edit().putInt(KEY_HAPTIC_MS, clamp(ms, 0, 35)).apply();
    }

    public int getKeyRadiusDp() {
        return clamp(safeGetInt(KEY_KEY_RADIUS_DP, 6), 2, 14);
    }

    public void setKeyRadiusDp(int dp) {
        sp.edit().putInt(KEY_KEY_RADIUS_DP, clamp(dp, 2, 14)).apply();
    }

    public boolean wasMicPermissionAsked() {
        return safeGetBoolean(KEY_MIC_PERM_ASKED, false);
    }

    public void setMicPermissionAsked(boolean asked) {
        sp.edit().putBoolean(KEY_MIC_PERM_ASKED, asked).apply();
    }

    public List<String> getSnippets() {
        String raw = safeGetString(KEY_SNIPPETS, null);
        if (raw == null) {
            return new ArrayList<>(Arrays.asList(DEFAULT_SNIPPETS));
        }
        List<String> out = new ArrayList<>();
        if (!raw.isEmpty()) {
            for (String part : SEP_PATTERN.split(raw, -1)) {
                if (!part.isEmpty()) out.add(part);
            }
        }
        return out;
    }

    public void setSnippets(List<String> snippets) {
        if (snippets == null) {
            sp.edit().putString(KEY_SNIPPETS, "").apply();
            return;
        }
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (String item : snippets) {
            if (item == null) continue;
            String clean = item.replace(SEP, "");
            if (clean.isEmpty()) continue;
            if (!first) sb.append(SEP);
            sb.append(clean);
            first = false;
        }
        sp.edit().putString(KEY_SNIPPETS, sb.toString()).apply();
    }

    public void resetDefaultSnippets() {
        sp.edit().remove(KEY_SNIPPETS).apply();
    }

    public List<String> getPinnedClips() {
        String raw = safeGetString(KEY_PINNED_CLIPS, "");
        List<String> out = new ArrayList<>();
        if (raw != null && !raw.isEmpty()) {
            for (String part : SEP_PATTERN.split(raw, -1)) {
                if (!part.isEmpty()) out.add(part);
            }
        }
        return out;
    }

    public void setPinnedClips(List<String> clips) {
        if (clips == null) {
            sp.edit().putString(KEY_PINNED_CLIPS, "").apply();
            return;
        }
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (String item : clips) {
            if (item == null) continue;
            String clean = item.replace(SEP, "");
            if (clean.isEmpty()) continue;
            if (!first) sb.append(SEP);
            sb.append(clean);
            first = false;
        }
        sp.edit().putString(KEY_PINNED_CLIPS, sb.toString()).apply();
    }

    private int safeGetInt(String key, int defVal) {
        try {
            return sp.getInt(key, defVal);
        } catch (ClassCastException e) {
            sp.edit().remove(key).apply();
            return defVal;
        } catch (Throwable t) {
            return defVal;
        }
    }

    private boolean safeGetBoolean(String key, boolean defVal) {
        try {
            return sp.getBoolean(key, defVal);
        } catch (ClassCastException e) {
            sp.edit().remove(key).apply();
            return defVal;
        } catch (Throwable t) {
            return defVal;
        }
    }

    private String safeGetString(String key, String defVal) {
        try {
            return sp.getString(key, defVal);
        } catch (ClassCastException e) {
            sp.edit().remove(key).apply();
            return defVal;
        } catch (Throwable t) {
            return defVal;
        }
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
