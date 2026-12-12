package dev.redline.keyboard;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.UserManager;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

/**
 * Local-only SharedPreferences store for Redline Keyboard (v4.0.0 APEX).
 * Features Direct Boot device-protected storage fallback, process-shared lock-free volatile
 * Snapshot caching refreshed by a strong-referenced listener, XML 1.0-safe JSONArray persistence
 * with seamless legacy delimiter migration, strict bounds clamping on all mutations, strong-ref
 * listener management, and an atomic BatchEditor transaction API.
 */
public final class RedlinePrefs {
    private static final String PREFS_NAME = "redline_keyboard_prefs";

    public static final String KEY_THEME = "theme_id";
    public static final String KEY_FONT = "font_id";
    public static final String KEY_CUSTOM_FONT_NAME = "custom_font_name";
    public static final String KEY_FONT_SCALE_PCT = "font_scale_pct";     // 80..135 (default 105)
    public static final String KEY_BOLD_KEYS = "bold_keys";               // default true (legacy fallback)
    public static final String KEY_KEY_WEIGHT = "key_weight";             // 0..2
    public static final String KEY_TOOLBAR_STYLE = "toolbar_style";       // 0..2
    public static final String KEY_TOOLBAR_FONT = "toolbar_font";         // 0..2
    public static final String KEY_TOOLBAR_SLOTS = "toolbar_slots_v1";
    public static final String KEY_SOUND_VOLUME = "sound_volume_pct";     // 0..100 (default 55)
    public static final String KEY_NEON_INTENSITY = "neon_intensity";     // 0..100 (default 82)
    public static final String KEY_SWIPE_TYPING = "swipe_typing";         // default true
    public static final String KEY_SOUND_PROFILE = "sound_profile";       // 0=off,1=sith,2=mech,3=arcade...
    public static final String KEY_AUTO_CORRECT = "auto_correct";         // default true
    public static final String KEY_NEXT_WORD = "next_word_predict";       // default true
    public static final String KEY_VOICE_OFFLINE = "voice_offline";       // default false
    public static final String KEY_VOICE_SMART_PUNCT = "voice_smart_punct"; // default true
    public static final String KEY_VOICE_HANDS_FREE = "voice_hands_free"; // default false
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

    // ---- Hardware volume keys (only while the keyboard is on screen) ----
    public static final String KEY_VOL_DOWN_ACTION = "vol_down_action";   // index into VOLUME_ACTIONS (default 1 = Space)
    public static final String KEY_VOL_UP_ACTION = "vol_up_action";       // default 0 = system volume
    public static final String KEY_VOL_REPEAT = "vol_repeat";             // hold to repeat, default true
    public static final String[] VOLUME_ACTIONS = {
            "Off (change volume)", "Space", "Backspace", "Enter", "Cursor ←", "Cursor →", "Tab", "Shift"};

    // ---- Key Studio (shape / texture / shadow / press fx / colours) ----
    public static final String KEY_SKIN_SHAPE = "skin_shape";
    public static final String KEY_SKIN_TEXTURE = "skin_texture";
    public static final String KEY_SKIN_TEXTURE_AMT = "skin_texture_amt";
    public static final String KEY_SKIN_SHADOW = "skin_shadow";
    public static final String KEY_SKIN_SHADOW_DEPTH = "skin_shadow_depth";
    public static final String KEY_SKIN_GAP = "skin_gap";
    public static final String KEY_SKIN_BORDER = "skin_border";
    public static final String KEY_SKIN_PRESS_FX = "skin_press_fx";
    public static final String KEY_SKIN_SWEEP = "skin_sweep";
    public static final String KEY_SKIN_HINTS = "skin_hints";
    public static final String KEY_DECK_BACKDROP = "deck_backdrop";
    public static final String KEY_DECK_REACTIVE_FX = "deck_reactive_fx";
    public static final String KEY_CADENCE_RAIL = "cadence_rail";
    public static final String KEY_SKIN_COLOR_PREFIX = "skin_color_";

    public static final int SKIN_FILL = 0, SKIN_SPECIAL = 1, SKIN_LABEL = 2, SKIN_ACCENT = 3, SKIN_SHADOW = 4;
    public static final String[] SKIN_COLOR_SLOTS = {"Letter key colour", "Special key colour", "Label colour",
            "Glow / accent colour", "Shadow colour"};


    private static final String LEGACY_SEP = "\u001F";
    private static final Pattern LEGACY_SEP_PATTERN = Pattern.compile(Pattern.quote(LEGACY_SEP));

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

    private static final List<String> DEFAULT_SNIPPETS_LIST =
            Collections.unmodifiableList(Arrays.asList(DEFAULT_SNIPPETS));

    private static final Set<String> BOOLEAN_KEYS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            KEY_BOLD_KEYS,
            KEY_SWIPE_TYPING,
            KEY_AUTO_CORRECT,
            KEY_NEXT_WORD,
            KEY_VOICE_OFFLINE,
            KEY_VOICE_SMART_PUNCT,
            KEY_VOICE_FG_MODE,
            KEY_VOICE_HANDS_FREE,
            KEY_NUMBER_ROW,
            KEY_DEV_BAR_DEFAULT,
            KEY_AUTO_DEV_TERMUX,
            KEY_SWIPE_UP_SYM,
            KEY_SPACE_CURSOR,
            KEY_DOUBLE_SPACE_DOT,
            KEY_AUTO_CAPS,
            KEY_SUGGESTIONS,
            KEY_KEY_POPUP,
            KEY_INCOGNITO,
            KEY_MIC_PERM_ASKED,
            KEY_VOL_REPEAT,
            KEY_SKIN_SWEEP,
            KEY_SKIN_HINTS,
            KEY_DECK_REACTIVE_FX,
            KEY_CADENCE_RAIL
    )));

    private static final Map<SharedPreferences, PrefCache> CACHE_BY_SP = new IdentityHashMap<>();

    private final SharedPreferences sp;
    private final PrefCache cache;

    public RedlinePrefs(Context ctx) {
        this.sp = resolvePreferences(ctx);
        this.cache = getOrCreateCache(this.sp);
    }

    private static SharedPreferences resolvePreferences(Context ctx) {
        if (ctx == null) {
            throw new IllegalArgumentException("Context must not be null");
        }
        Context app = ctx.getApplicationContext();
        Context base = app != null ? app : ctx;

        boolean unlocked = true;
        try {
            UserManager um = (UserManager) base.getSystemService(Context.USER_SERVICE);
            if (um != null) {
                unlocked = um.isUserUnlocked();
            }
        } catch (Throwable ignored) {}

        if (!unlocked) {
            return base.createDeviceProtectedStorageContext()
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        }
        try {
            return base.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        } catch (IllegalStateException e) {
            return base.createDeviceProtectedStorageContext()
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        }
    }

    private static PrefCache getOrCreateCache(SharedPreferences sp) {
        synchronized (CACHE_BY_SP) {
            PrefCache existing = CACHE_BY_SP.get(sp);
            if (existing != null) return existing;
            PrefCache created = new PrefCache(sp);
            CACHE_BY_SP.put(sp, created);
            return created;
        }
    }

    /**
     * Strong-referenced listener registry: caller lambdas and anonymous listeners are never
     * silently GC'd by SharedPreferences's internal WeakHashMap.
     */
    public void registerListener(SharedPreferences.OnSharedPreferenceChangeListener listener) {
        if (listener != null) {
            cache.externalListeners.addIfAbsent(listener);
        }
    }

    public void unregisterListener(SharedPreferences.OnSharedPreferenceChangeListener listener) {
        if (listener != null) {
            cache.externalListeners.remove(listener);
        }
    }

    private void applyAndSync(SharedPreferences.Editor editor) {
        int before = cache.notifySeq.get();
        editor.apply();
        if (cache.notifySeq.get() == before) {
            cache.refresh();
        }
    }

    /**
     * Clears all stored settings and guarantees the in-memory PrefCache snapshot and listeners
     * refresh immediately on Android 8-10 (API 26-29) as well as API 30+.
     */
    public void resetAll() {
        int before = cache.notifySeq.get();
        sp.edit().clear().apply();
        if (cache.notifySeq.get() == before) {
            cache.refresh();
            for (SharedPreferences.OnSharedPreferenceChangeListener l : cache.externalListeners) {
                try {
                    l.onSharedPreferenceChanged(sp, null);
                } catch (Throwable ignored) {}
            }
        }
    }

    /** Restores just the given keys to their defaults (used by Settings "reset section"). */
    public void resetKeys(java.util.Collection<String> keys) {
        if (keys == null || keys.isEmpty()) return;
        SharedPreferences.Editor ed = sp.edit();
        for (String k : keys) {
            if (k != null && !k.isEmpty()) ed.remove(k);
        }
        applyAndSync(ed);
    }

    // ---- Theme & Font ----

    public RedlineTheme getTheme() {
        return cache.snapshot.theme;
    }

    /** Returns the active theme resolved against Android 12+ Material You system colors when DYNAMIC_YOU is selected. */
    public RedlineTheme getResolvedTheme(Context ctx) {
        // ── A1: theme unity — custom accent + Key Studio colours + top-bar style fold into one theme ──
        RedlineTheme base = resolveThemePreview(ctx, cache.snapshot.theme.id);
        int[] sc = cache.snapshot.skinColors;
        return RedlineTheme.unify(base, sc[SKIN_FILL], sc[SKIN_SPECIAL], sc[SKIN_LABEL], sc[SKIN_ACCENT],
                getTopBarStyle());
    }

    // ── A1: theme unity / custom accent / top-bar style ──
    public static final String KEY_CUSTOM_ACCENT_HUE = "a1_custom_accent_hue";   // 0..359 (default 352)
    public static final String KEY_CUSTOM_BG_TINT = "a1_custom_bg_tint";         // 0..100 (default 35)
    public static final String KEY_TOP_BAR_STYLE = "a1_top_bar_style";           // RedlineTheme.TOP_BAR_*

    /** Base palette for a theme id (Material You / custom accent resolved), without Key Studio or top-bar overrides. */
    public RedlineTheme resolveThemePreview(Context ctx, String id) {
        if (RedlineTheme.CUSTOM_ID.equals(id)) {
            return RedlineTheme.custom(getCustomAccentHue(), getCustomBgTint());
        }
        return ctx != null ? RedlineTheme.resolve(ctx, id) : RedlineTheme.byId(id);
    }

    public int getCustomAccentHue() {
        return clamp(safeGetInt(sp, KEY_CUSTOM_ACCENT_HUE, RedlineTheme.CUSTOM_DEFAULT_HUE), 0, 359);
    }

    public void setCustomAccentHue(int hue) {
        applyAndSync(sp.edit().putInt(KEY_CUSTOM_ACCENT_HUE, clamp(hue, 0, 359)));
    }

    public int getCustomBgTint() {
        return clamp(safeGetInt(sp, KEY_CUSTOM_BG_TINT, RedlineTheme.CUSTOM_DEFAULT_TINT), 0, 100);
    }

    public void setCustomBgTint(int pct) {
        applyAndSync(sp.edit().putInt(KEY_CUSTOM_BG_TINT, clamp(pct, 0, 100)));
    }

    public int getTopBarStyle() {
        return clamp(safeGetInt(sp, KEY_TOP_BAR_STYLE, RedlineTheme.TOP_BAR_THEME),
                0, RedlineTheme.TOP_BAR_STYLES.length - 1);
    }

    public void setTopBarStyle(int style) {
        applyAndSync(sp.edit().putInt(KEY_TOP_BAR_STYLE,
                clamp(style, 0, RedlineTheme.TOP_BAR_STYLES.length - 1)));
    }
    // ── end A1 ──

    public void setThemeId(String id) {
        String valid = RedlineTheme.byId(id).id;
        applyAndSync(sp.edit().putString(KEY_THEME, valid));
    }

    public String getFontId() {
        return cache.snapshot.fontId;
    }

    public void setFontId(String id) {
        String safe = (id == null || id.isEmpty()) ? RedlineFonts.ID_RAJDHANI : id;
        applyAndSync(sp.edit().putString(KEY_FONT, safe));
    }

    public String getDevBarFont() {
        return cache.snapshot.devBarFont;
    }

    public void setDevBarFont(String v) {
        applyAndSync(sp.edit().putString(KEY_DEVBAR_FONT, v == null ? "" : v));
    }

    public String getDevBarFontName() {
        return cache.snapshot.devBarFontName;
    }

    public void setDevBarFontName(String name) {
        String safe = name == null ? "" : name.trim();
        if (safe.length() > 48) safe = safe.substring(0, 48);
        applyAndSync(sp.edit().putString(KEY_DEVBAR_FONT_NAME, safe));
    }

    public String getCustomFontName() {
        return cache.snapshot.customFontName;
    }

    public void setCustomFontName(String name) {
        String safe = (name == null || name.trim().isEmpty()) ? "Custom Font" : name.trim();
        if (safe.length() > 48) safe = safe.substring(0, 48);
        applyAndSync(sp.edit().putString(KEY_CUSTOM_FONT_NAME, safe));
    }

    public int getFontScalePct() {
        return cache.snapshot.fontScalePct;
    }

    public void setFontScalePct(int pct) {
        applyAndSync(sp.edit().putInt(KEY_FONT_SCALE_PCT, clamp(pct, 60, 160))); // A2: widened 80..135 -> 60..160
    }

    public int getKeyWeight() {
        return cache.snapshot.keyWeight;
    }

    public void setKeyWeight(int weight) {
        applyAndSync(sp.edit().putInt(KEY_KEY_WEIGHT, clamp(weight, 0, 2)));
    }

    // ---- Top Toolbar ----

    public RedlineToolbar[] getToolbarSlots() {
        return cache.snapshot.toolbarSlots.clone();
    }

    public void setToolbarSlot(int index, RedlineToolbar tool) {
        if (tool == null) return;
        synchronized (cache.writeLock) {
            RedlineToolbar[] slots = cache.snapshot.toolbarSlots.clone();
            if (index < 0 || index >= slots.length) return;
            if (tool != RedlineToolbar.NONE) {
                for (int i = 0; i < slots.length; i++) {
                    if (slots[i] == tool && i != index) {
                        slots[i] = slots[index];
                        break;
                    }
                }
            }
            slots[index] = tool;
            StringBuilder sb = new StringBuilder(64);
            for (int i = 0; i < slots.length; i++) {
                if (i > 0) sb.append(',');
                sb.append(slots[i].name());
            }
            applyAndSync(sp.edit().putString(KEY_TOOLBAR_SLOTS, sb.toString()));
        }
    }

    public void resetToolbar() {
        synchronized (cache.writeLock) {
            applyAndSync(sp.edit()
                    .remove(KEY_TOOLBAR_SLOTS)
                    .remove(KEY_TOOLBAR_STYLE)
                    .remove(KEY_TOOLBAR_FONT));
        }
    }

    public int getToolbarStyle() {
        return cache.snapshot.toolbarStyle;
    }

    public void setToolbarStyle(int style) {
        applyAndSync(sp.edit().putInt(KEY_TOOLBAR_STYLE, clamp(style, 0, 2)));
    }

    public int getToolbarFont() {
        return cache.snapshot.toolbarFont;
    }

    public void setToolbarFont(int font) {
        applyAndSync(sp.edit().putInt(KEY_TOOLBAR_FONT, clamp(font, 0, 2)));
    }

    // ---- Visuals, Typing & Voice ----

    public int getNeonIntensity() {
        return cache.snapshot.neonIntensity;
    }

    public void setNeonIntensity(int v) {
        applyAndSync(sp.edit().putInt(KEY_NEON_INTENSITY, clamp(v, 0, 100)));
    }

    public boolean isSwipeTypingEnabled() {
        return cache.snapshot.swipeTyping;
    }

    public void setSwipeTypingEnabled(boolean v) {
        applyAndSync(sp.edit().putBoolean(KEY_SWIPE_TYPING, v));
    }

    public boolean isAutoCorrectEnabled() {
        return cache.snapshot.autoCorrect;
    }

    public void setAutoCorrectEnabled(boolean v) {
        applyAndSync(sp.edit().putBoolean(KEY_AUTO_CORRECT, v));
    }

    public boolean isNextWordEnabled() {
        return cache.snapshot.nextWord;
    }

    public void setNextWordEnabled(boolean v) {
        applyAndSync(sp.edit().putBoolean(KEY_NEXT_WORD, v));
    }

    public boolean isVoiceOfflineOnly() {
        return cache.snapshot.voiceOffline;
    }

    public void setVoiceOfflineOnly(boolean v) {
        applyAndSync(sp.edit().putBoolean(KEY_VOICE_OFFLINE, v));
    }

    public boolean isVoiceSmartPunct() {
        return cache.snapshot.voiceSmartPunct;
    }

    public void setVoiceSmartPunct(boolean v) {
        applyAndSync(sp.edit().putBoolean(KEY_VOICE_SMART_PUNCT, v));
    }

    public boolean isVoiceHandsFree() {
        return cache.snapshot.voiceHandsFree;
    }

    public void setVoiceHandsFree(boolean v) {
        applyAndSync(sp.edit().putBoolean(KEY_VOICE_HANDS_FREE, v));
    }

    public boolean isVoiceForegroundMode() {
        return cache.snapshot.voiceFgMode;
    }

    public void setVoiceForegroundMode(boolean v) {
        applyAndSync(sp.edit().putBoolean(KEY_VOICE_FG_MODE, v));
    }

    public int getHeightPct() {
        return cache.snapshot.heightPct;
    }

    public void setHeightPct(int pct) {
        applyAndSync(sp.edit().putInt(KEY_HEIGHT_PCT, clamp(pct, 85, 130)));
    }

    public boolean isNumberRowEnabled() {
        return cache.snapshot.numberRow;
    }

    public void setNumberRowEnabled(boolean v) {
        applyAndSync(sp.edit().putBoolean(KEY_NUMBER_ROW, v));
    }

    public boolean isDevBarDefault() {
        return cache.snapshot.devBarDefault;
    }

    public void setDevBarDefault(boolean v) {
        applyAndSync(sp.edit().putBoolean(KEY_DEV_BAR_DEFAULT, v));
    }

    public boolean isAutoDevTermux() {
        return cache.snapshot.autoDevTermux;
    }

    public void setAutoDevTermux(boolean v) {
        applyAndSync(sp.edit().putBoolean(KEY_AUTO_DEV_TERMUX, v));
    }

    public boolean isSwipeUpSymEnabled() {
        return cache.snapshot.swipeUpSym;
    }

    public void setSwipeUpSymEnabled(boolean v) {
        applyAndSync(sp.edit().putBoolean(KEY_SWIPE_UP_SYM, v));
    }

    public boolean isSpaceCursorEnabled() {
        return cache.snapshot.spaceCursor;
    }

    public void setSpaceCursorEnabled(boolean v) {
        applyAndSync(sp.edit().putBoolean(KEY_SPACE_CURSOR, v));
    }

    public boolean isIncognitoAlways() {
        return cache.snapshot.incognitoAlways;
    }

    public void setIncognitoAlways(boolean v) {
        applyAndSync(sp.edit().putBoolean(KEY_INCOGNITO, v));
    }

    /**
     * Text shortcuts: a snippet written ";key text..." expands when you type ;key then Space.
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
        return cache.snapshot.doubleSpaceDot;
    }

    public void setDoubleSpaceDotEnabled(boolean v) {
        applyAndSync(sp.edit().putBoolean(KEY_DOUBLE_SPACE_DOT, v));
    }

    public boolean isAutoCapsEnabled() {
        return cache.snapshot.autoCaps;
    }

    public void setAutoCapsEnabled(boolean v) {
        applyAndSync(sp.edit().putBoolean(KEY_AUTO_CAPS, v));
    }

    public boolean isSuggestionsEnabled() {
        return cache.snapshot.suggestions;
    }

    public void setSuggestionsEnabled(boolean v) {
        applyAndSync(sp.edit().putBoolean(KEY_SUGGESTIONS, v));
    }

    public boolean isKeyPopupEnabled() {
        return cache.snapshot.keyPopup;
    }

    public void setKeyPopupEnabled(boolean v) {
        applyAndSync(sp.edit().putBoolean(KEY_KEY_POPUP, v));
    }

    public int getHapticMs() {
        return cache.snapshot.hapticMs;
    }

    public void setHapticMs(int ms) {
        applyAndSync(sp.edit().putInt(KEY_HAPTIC_MS, clamp(ms, 0, 35)));
    }

    public int getKeyRadiusDp() {
        return cache.snapshot.keyRadiusDp;
    }

    public void setKeyRadiusDp(int dp) {
        applyAndSync(sp.edit().putInt(KEY_KEY_RADIUS_DP, clamp(dp, 0, 24))); // A2: widened 2..14 -> 0..24
    }

    public boolean wasMicPermissionAsked() {
        return cache.snapshot.micPermAsked;
    }

    public void setMicPermissionAsked(boolean asked) {
        applyAndSync(sp.edit().putBoolean(KEY_MIC_PERM_ASKED, asked));
    }

    // ---- Snippets & Pinned Clips (XML-safe JSONArray with legacy \u001F read migration) ----

    /** Returns a mutable copy backed by the cached immutable Snapshot (zero XML/JSON parsing). */
    public List<String> getSnippets() {
        return new ArrayList<>(cache.snapshot.snippets);
    }

    /** Zero-allocation read-only view of cached snippets. */
    public List<String> getSnippetsReadOnly() {
        return cache.snapshot.snippets;
    }

    public void setSnippets(List<String> snippets) {
        applyAndSync(sp.edit().putString(KEY_SNIPPETS, encodeStringListJson(snippets)));
    }

    public void resetDefaultSnippets() {
        applyAndSync(sp.edit().remove(KEY_SNIPPETS));
    }

    /** Returns a mutable copy backed by the cached immutable Snapshot (zero XML/JSON parsing). */
    public List<String> getPinnedClips() {
        return new ArrayList<>(cache.snapshot.pinnedClips);
    }

    /** Zero-allocation read-only view of cached pinned clips. */
    public List<String> getPinnedClipsReadOnly() {
        return cache.snapshot.pinnedClips;
    }

    public void setPinnedClips(List<String> clips) {
        applyAndSync(sp.edit().putString(KEY_PINNED_CLIPS, encodeStringListJson(clips)));
    }

    // ---- Sound ----

    public int getSoundProfile() {
        return cache.snapshot.soundProfile;
    }

    public void setSoundProfile(int profile) {
        applyAndSync(sp.edit().putInt(KEY_SOUND_PROFILE, clamp(profile, 0, RedlineSoundEngine.LABELS.length - 1)));
    }

    public int getSoundVolume() {
        return cache.snapshot.soundVolume;
    }

    public void setSoundVolume(int pct) {
        applyAndSync(sp.edit().putInt(KEY_SOUND_VOLUME, clamp(pct, 0, 100)));
    }

    /** Validated boolean mutator: ignores unknown or non-boolean keys to prevent type corruption. */
    public void setBoolean(String key, boolean val) {
        if (key == null || !BOOLEAN_KEYS.contains(key)) return;
        applyAndSync(sp.edit().putBoolean(key, val));
    }

    // ---- Hardware volume keys ----

    public int getVolDownAction() {
        return cache.snapshot.volDownAction;
    }

    public void setVolDownAction(int v) {
        applyAndSync(sp.edit().putInt(KEY_VOL_DOWN_ACTION, clamp(v, 0, VOLUME_ACTIONS.length - 1)));
    }

    public int getVolUpAction() {
        return cache.snapshot.volUpAction;
    }

    public void setVolUpAction(int v) {
        applyAndSync(sp.edit().putInt(KEY_VOL_UP_ACTION, clamp(v, 0, VOLUME_ACTIONS.length - 1)));
    }

    public boolean isVolRepeat() {
        return cache.snapshot.volRepeat;
    }

    public void setVolRepeat(boolean v) {
        applyAndSync(sp.edit().putBoolean(KEY_VOL_REPEAT, v));
    }

    // ---- Key Studio ----

    public int getSkinShape() {
        return cache.snapshot.skinShape;
    }

    public void setSkinShape(int v) {
        applyAndSync(sp.edit().putInt(KEY_SKIN_SHAPE, clamp(v, 0, KeySkin.SHAPES.length - 1)));
    }

    public int getSkinTexture() {
        return cache.snapshot.skinTexture;
    }

    public void setSkinTexture(int v) {
        applyAndSync(sp.edit().putInt(KEY_SKIN_TEXTURE, clamp(v, 0, KeySkin.TEXTURES.length - 1)));
    }

    public int getSkinTextureAmt() {
        return cache.snapshot.skinTextureAmt;
    }

    public void setSkinTextureAmt(int v) {
        applyAndSync(sp.edit().putInt(KEY_SKIN_TEXTURE_AMT, clamp(v, 0, 100)));
    }

    public int getSkinShadow() {
        return cache.snapshot.skinShadow;
    }

    public void setSkinShadow(int v) {
        applyAndSync(sp.edit().putInt(KEY_SKIN_SHADOW, clamp(v, 0, KeySkin.SHADOWS.length - 1)));
    }

    public int getSkinShadowDepth() {
        return cache.snapshot.skinShadowDepth;
    }

    public void setSkinShadowDepth(int v) {
        applyAndSync(sp.edit().putInt(KEY_SKIN_SHADOW_DEPTH, clamp(v, 0, 10)));
    }

    public int getSkinGap() {
        return cache.snapshot.skinGap;
    }

    public void setSkinGap(int v) {
        applyAndSync(sp.edit().putInt(KEY_SKIN_GAP, clamp(v, 0, 8)));
    }

    public int getSkinBorder() {
        return cache.snapshot.skinBorder;
    }

    public void setSkinBorder(int v) {
        applyAndSync(sp.edit().putInt(KEY_SKIN_BORDER, clamp(v, 0, 6)));
    }

    public int getSkinPressFx() {
        return cache.snapshot.skinPressFx;
    }

    public void setSkinPressFx(int v) {
        applyAndSync(sp.edit().putInt(KEY_SKIN_PRESS_FX, clamp(v, 0, KeySkin.PRESS_FX.length - 1)));
    }

    public boolean isSkinSweep() {
        return cache.snapshot.skinSweep;
    }

    public void setSkinSweep(boolean v) {
        applyAndSync(sp.edit().putBoolean(KEY_SKIN_SWEEP, v));
    }

    public boolean isSkinHints() {
        return cache.snapshot.skinHints;
    }

    public void setSkinHints(boolean v) {
        applyAndSync(sp.edit().putBoolean(KEY_SKIN_HINTS, v));
    }

    public int getDeckBackdrop() {
        return cache.snapshot.deckBackdrop;
    }

    public void setDeckBackdrop(int v) {
        applyAndSync(sp.edit().putInt(KEY_DECK_BACKDROP, clamp(v, 0, RedlineDeckFx.BACKDROPS.length - 1)));
    }

    public boolean isDeckReactiveFx() {
        return cache.snapshot.deckReactiveFx;
    }

    public void setDeckReactiveFx(boolean v) {
        applyAndSync(sp.edit().putBoolean(KEY_DECK_REACTIVE_FX, v));
    }

    public boolean isCadenceRailEnabled() {
        return cache.snapshot.cadenceRail;
    }

    public void setCadenceRailEnabled(boolean v) {
        applyAndSync(sp.edit().putBoolean(KEY_CADENCE_RAIL, v));
    }

    // ── A3: motion ── (read straight from SharedPreferences: only touched in applyPrefs, never per frame)
    public static final String KEY_MOTION_MASTER = "motion_master";
    public static final String KEY_MOTION_IMPACT_FX = "motion_impact_fx";
    public static final String KEY_MOTION_INTENSITY = "motion_intensity";
    public static final String KEY_MOTION_SWIPE_TRAIL = "motion_swipe_trail";
    public static final String KEY_MOTION_COMBO_HEAT = "motion_combo_heat";
    public static final String KEY_MOTION_PREVIEW_SPRING = "motion_preview_spring";
    public static final String KEY_MOTION_PANELS = "motion_panels";
    public static final String KEY_MOTION_SUGGESTIONS = "motion_suggestions";
    public static final String KEY_AMBIENT_INTENSITY = "motion_ambient_intensity";
    public static final String KEY_AMBIENT_FPS = "motion_ambient_fps";

    public boolean isMotionMaster() { return sp.getBoolean(KEY_MOTION_MASTER, true); }
    public void setMotionMaster(boolean v) { applyAndSync(sp.edit().putBoolean(KEY_MOTION_MASTER, v)); }
    public int getMotionImpactFx() {
        return clamp(sp.getInt(KEY_MOTION_IMPACT_FX, RedlineMotion.IM_RIPPLE), 0, RedlineMotion.IMPACT_FX.length - 1);
    }
    public void setMotionImpactFx(int v) {
        applyAndSync(sp.edit().putInt(KEY_MOTION_IMPACT_FX, clamp(v, 0, RedlineMotion.IMPACT_FX.length - 1)));
    }
    public int getMotionIntensity() { return clamp(sp.getInt(KEY_MOTION_INTENSITY, 80), 0, 100); }
    public void setMotionIntensity(int v) { applyAndSync(sp.edit().putInt(KEY_MOTION_INTENSITY, clamp(v, 0, 100))); }
    public boolean isMotionSwipeTrail() { return sp.getBoolean(KEY_MOTION_SWIPE_TRAIL, true); }
    public void setMotionSwipeTrail(boolean v) { applyAndSync(sp.edit().putBoolean(KEY_MOTION_SWIPE_TRAIL, v)); }
    public boolean isMotionComboHeat() { return sp.getBoolean(KEY_MOTION_COMBO_HEAT, true); }
    public void setMotionComboHeat(boolean v) { applyAndSync(sp.edit().putBoolean(KEY_MOTION_COMBO_HEAT, v)); }
    public boolean isMotionPreviewSpring() { return sp.getBoolean(KEY_MOTION_PREVIEW_SPRING, true); }
    public void setMotionPreviewSpring(boolean v) { applyAndSync(sp.edit().putBoolean(KEY_MOTION_PREVIEW_SPRING, v)); }
    public boolean isMotionPanels() { return sp.getBoolean(KEY_MOTION_PANELS, true); }
    public void setMotionPanels(boolean v) { applyAndSync(sp.edit().putBoolean(KEY_MOTION_PANELS, v)); }
    public boolean isMotionSuggestions() { return sp.getBoolean(KEY_MOTION_SUGGESTIONS, true); }
    public void setMotionSuggestions(boolean v) { applyAndSync(sp.edit().putBoolean(KEY_MOTION_SUGGESTIONS, v)); }
    /** Ambient backdrop strength 0..100 (100 = original look). */
    public int getAmbientIntensity() { return clamp(sp.getInt(KEY_AMBIENT_INTENSITY, 100), 0, 100); }
    public void setAmbientIntensity(int v) { applyAndSync(sp.edit().putInt(KEY_AMBIENT_INTENSITY, clamp(v, 0, 100))); }
    /** Index into RedlineMotion.FPS_CAPS; default 2 = 30 fps. */
    public int getAmbientFpsIndex() {
        return clamp(sp.getInt(KEY_AMBIENT_FPS, 2), 0, RedlineMotion.FPS_CAPS.length - 1);
    }
    public void setAmbientFpsIndex(int v) {
        applyAndSync(sp.edit().putInt(KEY_AMBIENT_FPS, clamp(v, 0, RedlineMotion.FPS_CAPS.length - 1)));
    }
    // ── end A3: motion ──

    // ── A5: vocab ── (read straight from SharedPreferences: only touched on change, never per key)
    public static final String KEY_VOCAB_OFFENSIVE_FILTER = "vocab_offensive_filter"; // default true
    public static final String KEY_VOCAB_BLOCKED = "vocab_blocked_words_v1";          // JSON string list

    public boolean isOffensiveFilterEnabled() { return safeGetBoolean(sp, KEY_VOCAB_OFFENSIVE_FILTER, true); }
    public void setOffensiveFilterEnabled(boolean v) {
        applyAndSync(sp.edit().putBoolean(KEY_VOCAB_OFFENSIVE_FILTER, v));
    }

    /** User-blocked words, lowercase, sorted; "stem*" entries block every word with that start. */
    public List<String> getBlockedWords() {
        return new ArrayList<>(decodeStringList(sp, KEY_VOCAB_BLOCKED, Collections.<String>emptyList()));
    }

    public void setBlockedWords(List<String> words) {
        java.util.TreeSet<String> clean = new java.util.TreeSet<>();
        if (words != null) {
            for (String w : words) {
                String n = normalizeBlockedWord(w);
                if (!n.isEmpty()) clean.add(n);
            }
        }
        applyAndSync(sp.edit().putString(KEY_VOCAB_BLOCKED, encodeStringListJson(new ArrayList<>(clean))));
    }

    /** Lowercase, trimmed, letters/apostrophes/hyphens plus an optional trailing '*'; "" if invalid. */
    public static String normalizeBlockedWord(String raw) {
        if (raw == null) return "";
        String w = raw.trim().toLowerCase(Locale.US).replace('’', '\'');
        boolean stem = w.endsWith("*");
        if (stem) w = w.substring(0, w.length() - 1).trim();
        if (w.isEmpty() || w.length() > 32) return "";
        for (int i = 0; i < w.length(); i++) {
            char c = w.charAt(i);
            if (!Character.isLetter(c) && c != '\'' && c != '-') return "";
        }
        if (stem && w.length() < 2) return "";
        return stem ? w + "*" : w;
    }
    // ── end A5: vocab ──

    /** 0 = follow the theme. */
    public int getSkinColor(int slot) {
        if (slot < 0 || slot >= SKIN_COLOR_SLOTS.length) return 0;
        return cache.snapshot.skinColors[slot];
    }

    public void setSkinColor(int slot, int color) {
        if (slot < 0 || slot >= SKIN_COLOR_SLOTS.length) return;
        applyAndSync(sp.edit().putInt(KEY_SKIN_COLOR_PREFIX + slot, color));
    }

    public void resetSkin() {
        SharedPreferences.Editor e = sp.edit();
        e.remove(KEY_SKIN_SHAPE)
                .remove(KEY_SKIN_TEXTURE)
                .remove(KEY_SKIN_TEXTURE_AMT)
                .remove(KEY_SKIN_SHADOW)
                .remove(KEY_SKIN_SHADOW_DEPTH)
                .remove(KEY_SKIN_GAP)
                .remove(KEY_SKIN_BORDER)
                .remove(KEY_SKIN_PRESS_FX)
                .remove(KEY_SKIN_SWEEP)
                .remove(KEY_SKIN_HINTS)
                .remove(KEY_DECK_BACKDROP)
                .remove(KEY_DECK_REACTIVE_FX)
                .remove(KEY_CADENCE_RAIL);
        for (int i = 0; i < SKIN_COLOR_SLOTS.length; i++) {
            e.remove(KEY_SKIN_COLOR_PREFIX + i);
        }
        applyAndSync(e);
    }

    // ── KEYSTUDIO ─────────────────────────────────────────────────────────
    public static final String KEY_STUDIO_LAYOUT = "keystudio_layout_v1";   // "id=dx,dy,sw,sh;…"
    public static final String KEY_STUDIO_SNAP = "keystudio_snap";          // default true

    public String getStudioLayout() {
        return sp.getString(KEY_STUDIO_LAYOUT, "");
    }

    public void setStudioLayout(String v) {
        applyAndSync(sp.edit().putString(KEY_STUDIO_LAYOUT, v == null ? "" : v));
    }

    public boolean isStudioSnap() {
        return sp.getBoolean(KEY_STUDIO_SNAP, true);
    }

    public void setStudioSnap(boolean v) {
        applyAndSync(sp.edit().putBoolean(KEY_STUDIO_SNAP, v));
    }

    // ── A2: sizing & layouts ──────────────────────────────────────────────
    // True dp geometry for the key deck. Read straight from SharedPreferences (in-memory map) only when
    // the view re-lays out, never per frame. Any change reaches the IME through the shared live listener
    // (unknown keys fall through to keyboardView.applyPrefs), so sizes apply without restarting the IME.
    public static final String KEY_GEO_KEY_HEIGHT_DP = "geo_key_height_dp";     // 32..72 visual key height
    public static final String KEY_GEO_ROW_GAP_DP = "geo_row_gap_dp";           // 0..16 vertical gap between rows
    public static final String KEY_GEO_KEY_GAP_DP = "geo_key_gap_dp";           // 0..16 horizontal gap between keys
    public static final String KEY_GEO_SIDE_MARGIN_DP = "geo_side_margin_dp";   // 0..48 left/right margin
    public static final String KEY_GEO_BOTTOM_PAD_DP = "geo_bottom_pad_dp";     // 0..40 above gesture-nav inset
    public static final String KEY_GEO_TOOLBAR_DP = "geo_toolbar_dp";           // 32..64 top bar height
    public static final String KEY_GEO_TOOLBAR_TEXT_PCT = "geo_toolbar_text_pct"; // 70..150 top bar icon/text
    public static final String KEY_GEO_NUMROW_PCT = "geo_numrow_pct";           // 50..100 number row vs key height
    public static final String KEY_GEO_SPACE_ROW_PCT = "geo_space_row_pct";     // 70..130 spacebar row vs key height
    public static final String KEY_GEO_SPACE_WIDTH_PCT = "geo_space_width_pct"; // 50..160 spacebar width
    public static final String KEY_GEO_LAYOUT_MODE = "geo_layout_mode";         // LAYOUT_MODES index
    public static final String KEY_GEO_ONE_HAND_PCT = "geo_one_hand_pct";       // 60..92 one-handed width
    public static final String KEY_GEO_SPLIT_GAP_PCT = "geo_split_gap_pct";     // 8..40 split centre gap
    public static final String KEY_GEO_AUTO_SPLIT = "geo_auto_split";           // split automatically >= 600dp
    public static final String KEY_GEO_ARRANGEMENT = "geo_arrangement";         // KeyboardLayouts.ARRANGEMENTS

    public static final int LAYOUT_FULL = 0, LAYOUT_ONE_LEFT = 1, LAYOUT_ONE_RIGHT = 2, LAYOUT_SPLIT = 3,
            LAYOUT_COMPACT = 4;
    public static final String[] LAYOUT_MODES = {"Full width", "One-handed (left)", "One-handed (right)",
            "Split / thumb", "Compact"};

    private int geoInt(String key, int def, int lo, int hi) {
        return clamp(safeGetInt(sp, key, def), lo, hi);
    }

    private void geoPut(String key, int v, int lo, int hi) {
        applyAndSync(sp.edit().putInt(key, clamp(v, lo, hi)));
    }

    /** Visual key height in dp. Falls back to the legacy "Keyboard Height %" so old setups keep their size. */
    public int getKeyHeightDp() {
        int legacy = Math.round(46f * cache.snapshot.heightPct / 104f);
        return geoInt(KEY_GEO_KEY_HEIGHT_DP, clamp(legacy, 32, 72), 32, 72);
    }
    public void setKeyHeightDp(int v) { geoPut(KEY_GEO_KEY_HEIGHT_DP, v, 32, 72); }
    public int getRowGapDp() { return geoInt(KEY_GEO_ROW_GAP_DP, 6, 0, 16); }
    public void setRowGapDp(int v) { geoPut(KEY_GEO_ROW_GAP_DP, v, 0, 16); }
    public int getKeyGapDp() { return geoInt(KEY_GEO_KEY_GAP_DP, 6, 0, 16); }
    public void setKeyGapDp(int v) { geoPut(KEY_GEO_KEY_GAP_DP, v, 0, 16); }
    public int getSideMarginDp() { return geoInt(KEY_GEO_SIDE_MARGIN_DP, 3, 0, 48); }
    public void setSideMarginDp(int v) { geoPut(KEY_GEO_SIDE_MARGIN_DP, v, 0, 48); }
    public int getBottomPadDp() { return geoInt(KEY_GEO_BOTTOM_PAD_DP, 10, 0, 40); }
    public void setBottomPadDp(int v) { geoPut(KEY_GEO_BOTTOM_PAD_DP, v, 0, 40); }
    public int getToolbarHeightDp() { return geoInt(KEY_GEO_TOOLBAR_DP, 48, 32, 64); }
    public void setToolbarHeightDp(int v) { geoPut(KEY_GEO_TOOLBAR_DP, v, 32, 64); }
    public int getToolbarTextPct() { return geoInt(KEY_GEO_TOOLBAR_TEXT_PCT, 100, 70, 150); }
    public void setToolbarTextPct(int v) { geoPut(KEY_GEO_TOOLBAR_TEXT_PCT, v, 70, 150); }
    public int getNumberRowPct() { return geoInt(KEY_GEO_NUMROW_PCT, 88, 50, 100); }
    public void setNumberRowPct(int v) { geoPut(KEY_GEO_NUMROW_PCT, v, 50, 100); }
    public int getSpaceRowPct() { return geoInt(KEY_GEO_SPACE_ROW_PCT, 100, 70, 130); }
    public void setSpaceRowPct(int v) { geoPut(KEY_GEO_SPACE_ROW_PCT, v, 70, 130); }
    public int getSpaceWidthPct() { return geoInt(KEY_GEO_SPACE_WIDTH_PCT, 100, 50, 160); }
    public void setSpaceWidthPct(int v) { geoPut(KEY_GEO_SPACE_WIDTH_PCT, v, 50, 160); }
    public int getLayoutMode() { return geoInt(KEY_GEO_LAYOUT_MODE, LAYOUT_FULL, 0, LAYOUT_MODES.length - 1); }
    public void setLayoutMode(int v) { geoPut(KEY_GEO_LAYOUT_MODE, v, 0, LAYOUT_MODES.length - 1); }
    public int getOneHandPct() { return geoInt(KEY_GEO_ONE_HAND_PCT, 80, 60, 92); }
    public void setOneHandPct(int v) { geoPut(KEY_GEO_ONE_HAND_PCT, v, 60, 92); }
    public int getSplitGapPct() { return geoInt(KEY_GEO_SPLIT_GAP_PCT, 20, 8, 40); }
    public void setSplitGapPct(int v) { geoPut(KEY_GEO_SPLIT_GAP_PCT, v, 8, 40); }
    public int getArrangement() {
        return geoInt(KEY_GEO_ARRANGEMENT, KeyboardLayouts.ARR_QWERTY, 0, KeyboardLayouts.ARRANGEMENTS.length - 1);
    }
    public void setArrangement(int v) { geoPut(KEY_GEO_ARRANGEMENT, v, 0, KeyboardLayouts.ARRANGEMENTS.length - 1); }

    public boolean isAutoSplit() {
        return safeGetBoolean(sp, KEY_GEO_AUTO_SPLIT, true);
    }
    public void setAutoSplit(boolean v) { applyAndSync(sp.edit().putBoolean(KEY_GEO_AUTO_SPLIT, v)); }

    /** Restores every A2 geometry value (plus legacy height, corner size and label size) to defaults. */
    public void resetGeometry() {
        applyAndSync(sp.edit()
                .remove(KEY_GEO_KEY_HEIGHT_DP).remove(KEY_GEO_ROW_GAP_DP).remove(KEY_GEO_KEY_GAP_DP)
                .remove(KEY_GEO_SIDE_MARGIN_DP).remove(KEY_GEO_BOTTOM_PAD_DP).remove(KEY_GEO_TOOLBAR_DP)
                .remove(KEY_GEO_TOOLBAR_TEXT_PCT).remove(KEY_GEO_NUMROW_PCT).remove(KEY_GEO_SPACE_ROW_PCT)
                .remove(KEY_GEO_SPACE_WIDTH_PCT).remove(KEY_GEO_LAYOUT_MODE).remove(KEY_GEO_ONE_HAND_PCT)
                .remove(KEY_GEO_SPLIT_GAP_PCT).remove(KEY_GEO_AUTO_SPLIT)
                .remove(KEY_HEIGHT_PCT).remove(KEY_KEY_RADIUS_DP).remove(KEY_FONT_SCALE_PCT));
    }
    // ── end A2 ────────────────────────────────────────────────────────────

    // ---- Atomic multi-key BatchEditor transaction API ----

    public BatchEditor editBatch() {
        return new BatchEditor(this, sp.edit());
    }

    public static final class BatchEditor {
        private final RedlinePrefs owner;
        private final SharedPreferences.Editor editor;

        BatchEditor(RedlinePrefs owner, SharedPreferences.Editor editor) {
            this.owner = owner;
            this.editor = editor;
        }

        public BatchEditor setSkinShape(int v) {
            editor.putInt(KEY_SKIN_SHAPE, clamp(v, 0, KeySkin.SHAPES.length - 1));
            return this;
        }

        public BatchEditor setSkinTexture(int v) {
            editor.putInt(KEY_SKIN_TEXTURE, clamp(v, 0, KeySkin.TEXTURES.length - 1));
            return this;
        }

        public BatchEditor setSkinTextureAmt(int v) {
            editor.putInt(KEY_SKIN_TEXTURE_AMT, clamp(v, 0, 100));
            return this;
        }

        public BatchEditor setSkinShadow(int v) {
            editor.putInt(KEY_SKIN_SHADOW, clamp(v, 0, KeySkin.SHADOWS.length - 1));
            return this;
        }

        public BatchEditor setSkinShadowDepth(int v) {
            editor.putInt(KEY_SKIN_SHADOW_DEPTH, clamp(v, 0, 10));
            return this;
        }

        public BatchEditor setSkinGap(int v) {
            editor.putInt(KEY_SKIN_GAP, clamp(v, 0, 8));
            return this;
        }

        public BatchEditor setSkinBorder(int v) {
            editor.putInt(KEY_SKIN_BORDER, clamp(v, 0, 6));
            return this;
        }

        public BatchEditor setSkinPressFx(int v) {
            editor.putInt(KEY_SKIN_PRESS_FX, clamp(v, 0, KeySkin.PRESS_FX.length - 1));
            return this;
        }

        public BatchEditor setSkinSweep(boolean v) {
            editor.putBoolean(KEY_SKIN_SWEEP, v);
            return this;
        }

        public BatchEditor setSkinHints(boolean v) {
            editor.putBoolean(KEY_SKIN_HINTS, v);
            return this;
        }

        public BatchEditor setDeckBackdrop(int v) {
            editor.putInt(KEY_DECK_BACKDROP, clamp(v, 0, RedlineDeckFx.BACKDROPS.length - 1));
            return this;
        }

        public BatchEditor setDeckReactiveFx(boolean v) {
            editor.putBoolean(KEY_DECK_REACTIVE_FX, v);
            return this;
        }

        public BatchEditor setCadenceRailEnabled(boolean v) {
            editor.putBoolean(KEY_CADENCE_RAIL, v);
            return this;
        }

        public BatchEditor setSkinColor(int slot, int color) {
            if (slot >= 0 && slot < SKIN_COLOR_SLOTS.length) {
                editor.putInt(KEY_SKIN_COLOR_PREFIX + slot, color);
            }
            return this;
        }

        public BatchEditor setThemeId(String id) {
            editor.putString(KEY_THEME, RedlineTheme.byId(id).id);
            return this;
        }

        public BatchEditor setBoolean(String key, boolean val) {
            if (key != null && BOOLEAN_KEYS.contains(key)) {
                editor.putBoolean(key, val);
            }
            return this;
        }

        public void apply() {
            owner.applyAndSync(editor);
        }
    }

    // ---- Internal Snapshot & Serialization Helpers ----

    private static final class PrefCache {
        final SharedPreferences sp;
        final Object writeLock = new Object();
        final AtomicInteger notifySeq = new AtomicInteger(0);
        final CopyOnWriteArrayList<SharedPreferences.OnSharedPreferenceChangeListener> externalListeners =
                new CopyOnWriteArrayList<>();
        // Strong reference keeps this listener alive in SharedPreferences's WeakHashMap
        final SharedPreferences.OnSharedPreferenceChangeListener internalListener;
        volatile Snapshot snapshot;

        PrefCache(SharedPreferences sp) {
            this.sp = sp;
            this.snapshot = buildSnapshot(sp);
            this.internalListener = (sharedPrefs, key) -> {
                notifySeq.incrementAndGet();
                this.snapshot = buildSnapshot(sharedPrefs);
                for (SharedPreferences.OnSharedPreferenceChangeListener l : externalListeners) {
                    try {
                        l.onSharedPreferenceChanged(sharedPrefs, key);
                    } catch (Throwable ignored) {}
                }
            };
            sp.registerOnSharedPreferenceChangeListener(this.internalListener);
        }

        void refresh() {
            this.snapshot = buildSnapshot(sp);
        }
    }

    private static final class Snapshot {
        final RedlineTheme theme;
        final String fontId;
        final String devBarFont;
        final String devBarFontName;
        final String customFontName;
        final int fontScalePct;
        final int keyWeight;
        final RedlineToolbar[] toolbarSlots;
        final int toolbarStyle;
        final int toolbarFont;
        final int neonIntensity;
        final boolean swipeTyping;
        final boolean autoCorrect;
        final boolean nextWord;
        final boolean voiceOffline;
        final boolean voiceSmartPunct;
        final boolean voiceFgMode;
        final boolean voiceHandsFree;
        final int heightPct;
        final boolean numberRow;
        final boolean devBarDefault;
        final boolean autoDevTermux;
        final boolean swipeUpSym;
        final boolean spaceCursor;
        final boolean incognitoAlways;
        final boolean doubleSpaceDot;
        final boolean autoCaps;
        final boolean suggestions;
        final boolean keyPopup;
        final int hapticMs;
        final int keyRadiusDp;
        final boolean micPermAsked;
        final List<String> snippets;
        final List<String> pinnedClips;
        final int soundProfile;
        final int soundVolume;
        final int volDownAction;
        final int volUpAction;
        final boolean volRepeat;
        final int skinShape;
        final int skinTexture;
        final int skinTextureAmt;
        final int skinShadow;
        final int skinShadowDepth;
        final int skinGap;
        final int skinBorder;
        final int skinPressFx;
        final boolean skinSweep;
        final boolean skinHints;
        final int deckBackdrop;
        final boolean deckReactiveFx;
        final boolean cadenceRail;
        final int[] skinColors;

        Snapshot(SharedPreferences sp) {
            this.theme = RedlineTheme.byId(safeGetString(sp, KEY_THEME, RedlineTheme.REDLINE_CRIMSON.id));

            String fid = safeGetString(sp, KEY_FONT, RedlineFonts.ID_RAJDHANI);
            this.fontId = (fid == null || fid.isEmpty()) ? RedlineFonts.ID_RAJDHANI : fid;

            String dbf = safeGetString(sp, KEY_DEVBAR_FONT, "");
            this.devBarFont = dbf == null ? "" : dbf;

            String dbfn = safeGetString(sp, KEY_DEVBAR_FONT_NAME, "");
            this.devBarFontName = dbfn == null ? "" : dbfn.trim();

            String cfn = safeGetString(sp, KEY_CUSTOM_FONT_NAME, "Custom Font");
            this.customFontName = (cfn == null || cfn.trim().isEmpty()) ? "Custom Font" : cfn;

            this.fontScalePct = clamp(safeGetInt(sp, KEY_FONT_SCALE_PCT, 105), 60, 160); // A2: widened
            int oldWeight = safeGetBoolean(sp, KEY_BOLD_KEYS, true) ? 1 : 0;
            this.keyWeight = clamp(safeGetInt(sp, KEY_KEY_WEIGHT, oldWeight), 0, 2);

            this.toolbarSlots = parseToolbarSlots(safeGetString(sp, KEY_TOOLBAR_SLOTS, ""));
            this.toolbarStyle = clamp(safeGetInt(sp, KEY_TOOLBAR_STYLE, 0), 0, 2);
            this.toolbarFont = clamp(safeGetInt(sp, KEY_TOOLBAR_FONT, 0), 0, 2);

            this.neonIntensity = clamp(safeGetInt(sp, KEY_NEON_INTENSITY, 82), 0, 100);
            this.swipeTyping = safeGetBoolean(sp, KEY_SWIPE_TYPING, true);
            this.autoCorrect = safeGetBoolean(sp, KEY_AUTO_CORRECT, true);
            this.nextWord = safeGetBoolean(sp, KEY_NEXT_WORD, true);
            this.voiceOffline = safeGetBoolean(sp, KEY_VOICE_OFFLINE, false);
            this.voiceSmartPunct = safeGetBoolean(sp, KEY_VOICE_SMART_PUNCT, true);
            this.voiceFgMode = safeGetBoolean(sp, KEY_VOICE_FG_MODE, false);
            this.voiceHandsFree = safeGetBoolean(sp, KEY_VOICE_HANDS_FREE, false);
            this.heightPct = clamp(safeGetInt(sp, KEY_HEIGHT_PCT, 104), 85, 130);
            this.numberRow = safeGetBoolean(sp, KEY_NUMBER_ROW, true);
            this.devBarDefault = safeGetBoolean(sp, KEY_DEV_BAR_DEFAULT, false);
            this.autoDevTermux = safeGetBoolean(sp, KEY_AUTO_DEV_TERMUX, true);
            this.swipeUpSym = safeGetBoolean(sp, KEY_SWIPE_UP_SYM, true);
            this.spaceCursor = safeGetBoolean(sp, KEY_SPACE_CURSOR, true);
            this.incognitoAlways = safeGetBoolean(sp, KEY_INCOGNITO, false);
            this.doubleSpaceDot = safeGetBoolean(sp, KEY_DOUBLE_SPACE_DOT, true);
            this.autoCaps = safeGetBoolean(sp, KEY_AUTO_CAPS, true);
            this.suggestions = safeGetBoolean(sp, KEY_SUGGESTIONS, true);
            this.keyPopup = safeGetBoolean(sp, KEY_KEY_POPUP, true);
            this.hapticMs = clamp(safeGetInt(sp, KEY_HAPTIC_MS, 12), 0, 35);
            this.keyRadiusDp = clamp(safeGetInt(sp, KEY_KEY_RADIUS_DP, 6), 0, 24); // A2: widened
            this.micPermAsked = safeGetBoolean(sp, KEY_MIC_PERM_ASKED, false);

            this.snippets = decodeStringList(sp, KEY_SNIPPETS, DEFAULT_SNIPPETS_LIST);
            this.pinnedClips = decodeStringList(sp, KEY_PINNED_CLIPS, Collections.emptyList());

            this.soundProfile = clamp(safeGetInt(sp, KEY_SOUND_PROFILE, RedlineSoundEngine.PROFILE_SITH),
                    0, RedlineSoundEngine.LABELS.length - 1);
            this.soundVolume = clamp(safeGetInt(sp, KEY_SOUND_VOLUME, 55), 0, 100);

            this.volDownAction = clamp(safeGetInt(sp, KEY_VOL_DOWN_ACTION, 1), 0, VOLUME_ACTIONS.length - 1);
            this.volUpAction = clamp(safeGetInt(sp, KEY_VOL_UP_ACTION, 0), 0, VOLUME_ACTIONS.length - 1);
            this.volRepeat = safeGetBoolean(sp, KEY_VOL_REPEAT, true);

            this.skinShape = clamp(safeGetInt(sp, KEY_SKIN_SHAPE, 0), 0, KeySkin.SHAPES.length - 1);
            this.skinTexture = clamp(safeGetInt(sp, KEY_SKIN_TEXTURE, 0), 0, KeySkin.TEXTURES.length - 1);
            this.skinTextureAmt = clamp(safeGetInt(sp, KEY_SKIN_TEXTURE_AMT, 55), 0, 100);
            this.skinShadow = clamp(safeGetInt(sp, KEY_SKIN_SHADOW, 1), 0, KeySkin.SHADOWS.length - 1);
            this.skinShadowDepth = clamp(safeGetInt(sp, KEY_SKIN_SHADOW_DEPTH, 2), 0, 10);
            this.skinGap = clamp(safeGetInt(sp, KEY_SKIN_GAP, 0), 0, 8);
            this.skinBorder = clamp(safeGetInt(sp, KEY_SKIN_BORDER, 2), 0, 6);
            this.skinPressFx = clamp(safeGetInt(sp, KEY_SKIN_PRESS_FX, 0), 0, KeySkin.PRESS_FX.length - 1);
            this.skinSweep = safeGetBoolean(sp, KEY_SKIN_SWEEP, false);
            this.skinHints = safeGetBoolean(sp, KEY_SKIN_HINTS, true);
            this.deckBackdrop = clamp(safeGetInt(sp, KEY_DECK_BACKDROP, RedlineDeckFx.BD_NEURAL_MESH),
                    0, RedlineDeckFx.BACKDROPS.length - 1);
            this.deckReactiveFx = safeGetBoolean(sp, KEY_DECK_REACTIVE_FX, true);
            this.cadenceRail = safeGetBoolean(sp, KEY_CADENCE_RAIL, true);
            this.skinColors = new int[SKIN_COLOR_SLOTS.length];
            for (int i = 0; i < SKIN_COLOR_SLOTS.length; i++) {
                this.skinColors[i] = safeGetInt(sp, KEY_SKIN_COLOR_PREFIX + i, 0);
            }

        }
    }

    private static Snapshot buildSnapshot(SharedPreferences sp) {
        return new Snapshot(sp);
    }

    private static RedlineToolbar[] parseToolbarSlots(String value) {
        RedlineToolbar[] slots = RedlineToolbar.DEFAULTS.clone();
        if (value == null || value.isEmpty()) return slots;
        String[] stored = value.split(",", -1);
        if (stored.length != slots.length) return slots;
        try {
            for (int i = 0; i < slots.length; i++) {
                slots[i] = RedlineToolbar.valueOf(stored[i]);
            }
            return slots;
        } catch (IllegalArgumentException ignored) {
            return RedlineToolbar.DEFAULTS.clone();
        }
    }

    private static String encodeStringListJson(List<String> items) {
        JSONArray arr = new JSONArray();
        if (items != null) {
            for (String item : items) {
                if (item == null || item.isEmpty()) continue;
                arr.put(item);
            }
        }
        return arr.toString();
    }

    /**
     * Decodes a JSONArray string list, falling back transparently to legacy \u001F-delimited
     * format and automatically migrating legacy entries to XML 1.0-safe JSONArray storage.
     */
    private static List<String> decodeStringList(SharedPreferences sp, String key, List<String> defaultIfMissing) {
        String raw = safeGetString(sp, key, null);
        if (raw == null) {
            return defaultIfMissing;
        }
        if (raw.isEmpty()) {
            return Collections.emptyList();
        }
        if (raw.charAt(0) == '[') {
            try {
                JSONArray arr = new JSONArray(raw);
                List<String> out = new ArrayList<>(arr.length());
                for (int i = 0; i < arr.length(); i++) {
                    String s = arr.optString(i, null);
                    if (s != null && !s.isEmpty()) {
                        out.add(s);
                    }
                }
                return Collections.unmodifiableList(out);
            } catch (Throwable ignored) {
                // Fall through to legacy delimiter parser if a legacy item literally began with '['
            }
        }
        List<String> out = new ArrayList<>();
        for (String part : LEGACY_SEP_PATTERN.split(raw, -1)) {
            if (!part.isEmpty()) {
                out.add(part);
            }
        }
        // Seamless one-time migration off illegal XML 1.0 control char 0x1F
        try {
            sp.edit().putString(key, encodeStringListJson(out)).apply();
        } catch (Throwable ignored) {}
        return Collections.unmodifiableList(out);
    }

    private static int safeGetInt(SharedPreferences sp, String key, int defVal) {
        try {
            return sp.getInt(key, defVal);
        } catch (ClassCastException e) {
            sp.edit().remove(key).apply();
            return defVal;
        } catch (Throwable t) {
            return defVal;
        }
    }

    private static boolean safeGetBoolean(SharedPreferences sp, String key, boolean defVal) {
        try {
            return sp.getBoolean(key, defVal);
        } catch (ClassCastException e) {
            sp.edit().remove(key).apply();
            return defVal;
        } catch (Throwable t) {
            return defVal;
        }
    }

    private static String safeGetString(SharedPreferences sp, String key, String defVal) {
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
