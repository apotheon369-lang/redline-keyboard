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
    public static final String KEY_VOL_IN_GAME = "vol_in_game";           // arcade: down = BURST, up = pause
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
    public static final String KEY_SKIN_COLOR_PREFIX = "skin_color_";

    public static final int SKIN_FILL = 0, SKIN_SPECIAL = 1, SKIN_LABEL = 2, SKIN_ACCENT = 3, SKIN_SHADOW = 4;
    public static final String[] SKIN_COLOR_SLOTS = {"Letter key colour", "Special key colour", "Label colour",
            "Glow / accent colour", "Shadow colour"};

    // ---- Arcade customisation ----
    public static final String KEY_ARCADE_DIFFICULTY = "arcade_difficulty";
    public static final String KEY_ARCADE_PAINT = "arcade_paint";
    public static final String KEY_ARCADE_BACKDROP = "arcade_backdrop";
    public static final String KEY_ARCADE_BOSS_EVERY = "arcade_boss_every";
    public static final String KEY_ARCADE_SPEED_PCT = "arcade_speed_pct";
    public static final String KEY_ARCADE_START_LIVES = "arcade_start_lives";
    public static final String KEY_ARCADE_PARTICLES = "arcade_particles";
    public static final String KEY_ARCADE_FIRE_MODE = "arcade_fire_mode2";
    public static final String KEY_ARCADE_SHAKE = "arcade_shake";
    public static final String KEY_ARCADE_SFX = "arcade_sfx";
    public static final String KEY_ARCADE_HAPTICS = "arcade_haptics";
    public static final String KEY_ARCADE_DMG_NUMBERS = "arcade_dmg_numbers";

    public static final String[] ARCADE_DIFFICULTIES = {"Cadet", "Pilot", "Ace", "Nightmare"};
    public static final String[] ARCADE_PAINTS = {"Rosso Corsa", "Giallo Modena", "Blu Elettrico", "Verde Acido",
            "Viola Neon", "Bianco Avus", "Nero Carbon", "Oro Sole"};
    public static final String[] ARCADE_BACKDROPS = {"Nebula", "Deep starfield", "Synth grid"};
    public static final String[] ARCADE_FIRE_MODES = {"FIRE button (manual)", "Fire while touching", "Auto-fire"};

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
            KEY_VOL_IN_GAME,
            KEY_SKIN_SWEEP,
            KEY_SKIN_HINTS,
            KEY_ARCADE_SHAKE,
            KEY_ARCADE_SFX,
            KEY_ARCADE_HAPTICS,
            KEY_ARCADE_DMG_NUMBERS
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

    // ---- Theme & Font ----

    public RedlineTheme getTheme() {
        return cache.snapshot.theme;
    }

    /** Returns the active theme resolved against Android 12+ Material You system colors when DYNAMIC_YOU is selected. */
    public RedlineTheme getResolvedTheme(Context ctx) {
        RedlineTheme stored = cache.snapshot.theme;
        return ctx != null ? RedlineTheme.resolve(ctx, stored.id) : stored;
    }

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
        applyAndSync(sp.edit().putInt(KEY_FONT_SCALE_PCT, clamp(pct, 80, 135)));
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
        applyAndSync(sp.edit().putInt(KEY_KEY_RADIUS_DP, clamp(dp, 2, 14)));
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

    public boolean isVolInGame() {
        return cache.snapshot.volInGame;
    }

    public void setVolInGame(boolean v) {
        applyAndSync(sp.edit().putBoolean(KEY_VOL_IN_GAME, v));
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
                .remove(KEY_SKIN_HINTS);
        for (int i = 0; i < SKIN_COLOR_SLOTS.length; i++) {
            e.remove(KEY_SKIN_COLOR_PREFIX + i);
        }
        applyAndSync(e);
    }

    // ---- Arcade customisation ----

    public int getArcadeDifficulty() {
        return cache.snapshot.arcadeDifficulty;
    }

    public void setArcadeDifficulty(int v) {
        applyAndSync(sp.edit().putInt(KEY_ARCADE_DIFFICULTY, clamp(v, 0, ARCADE_DIFFICULTIES.length - 1)));
    }

    public int getArcadePaint() {
        return cache.snapshot.arcadePaint;
    }

    public void setArcadePaint(int v) {
        applyAndSync(sp.edit().putInt(KEY_ARCADE_PAINT, clamp(v, 0, ARCADE_PAINTS.length - 1)));
    }

    public int getArcadeBackdrop() {
        return cache.snapshot.arcadeBackdrop;
    }

    public void setArcadeBackdrop(int v) {
        applyAndSync(sp.edit().putInt(KEY_ARCADE_BACKDROP, clamp(v, 0, ARCADE_BACKDROPS.length - 1)));
    }

    public int getArcadeBossEvery() {
        return cache.snapshot.arcadeBossEvery;
    }

    public void setArcadeBossEvery(int v) {
        applyAndSync(sp.edit().putInt(KEY_ARCADE_BOSS_EVERY, clamp(v, 2, 6)));
    }

    public int getArcadeSpeedPct() {
        return cache.snapshot.arcadeSpeedPct;
    }

    public void setArcadeSpeedPct(int v) {
        applyAndSync(sp.edit().putInt(KEY_ARCADE_SPEED_PCT, clamp(v, 60, 140)));
    }

    public int getArcadeStartLives() {
        return cache.snapshot.arcadeStartLives;
    }

    public void setArcadeStartLives(int v) {
        applyAndSync(sp.edit().putInt(KEY_ARCADE_START_LIVES, clamp(v, 1, 6)));
    }

    public int getArcadeParticles() {
        return cache.snapshot.arcadeParticles;
    }

    public void setArcadeParticles(int v) {
        applyAndSync(sp.edit().putInt(KEY_ARCADE_PARTICLES, clamp(v, 0, 100)));
    }

    public int getArcadeFireMode() {
        return cache.snapshot.arcadeFireMode;
    }

    public void setArcadeFireMode(int v) {
        applyAndSync(sp.edit().putInt(KEY_ARCADE_FIRE_MODE, clamp(v, 0, ARCADE_FIRE_MODES.length - 1)));
    }

    public boolean isArcadeShake() {
        return cache.snapshot.arcadeShake;
    }

    public void setArcadeShake(boolean v) {
        applyAndSync(sp.edit().putBoolean(KEY_ARCADE_SHAKE, v));
    }

    public boolean isArcadeSfx() {
        return cache.snapshot.arcadeSfx;
    }

    public void setArcadeSfx(boolean v) {
        applyAndSync(sp.edit().putBoolean(KEY_ARCADE_SFX, v));
    }

    public boolean isArcadeHaptics() {
        return cache.snapshot.arcadeHaptics;
    }

    public void setArcadeHaptics(boolean v) {
        applyAndSync(sp.edit().putBoolean(KEY_ARCADE_HAPTICS, v));
    }

    public boolean isArcadeDamageNumbers() {
        return cache.snapshot.arcadeDmgNumbers;
    }

    public void setArcadeDamageNumbers(boolean v) {
        applyAndSync(sp.edit().putBoolean(KEY_ARCADE_DMG_NUMBERS, v));
    }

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
        final boolean volInGame;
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
        final int[] skinColors;
        final int arcadeDifficulty;
        final int arcadePaint;
        final int arcadeBackdrop;
        final int arcadeBossEvery;
        final int arcadeSpeedPct;
        final int arcadeStartLives;
        final int arcadeParticles;
        final int arcadeFireMode;
        final boolean arcadeShake;
        final boolean arcadeSfx;
        final boolean arcadeHaptics;
        final boolean arcadeDmgNumbers;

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

            this.fontScalePct = clamp(safeGetInt(sp, KEY_FONT_SCALE_PCT, 105), 80, 135);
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
            this.keyRadiusDp = clamp(safeGetInt(sp, KEY_KEY_RADIUS_DP, 6), 2, 14);
            this.micPermAsked = safeGetBoolean(sp, KEY_MIC_PERM_ASKED, false);

            this.snippets = decodeStringList(sp, KEY_SNIPPETS, DEFAULT_SNIPPETS_LIST);
            this.pinnedClips = decodeStringList(sp, KEY_PINNED_CLIPS, Collections.emptyList());

            this.soundProfile = clamp(safeGetInt(sp, KEY_SOUND_PROFILE, RedlineSoundEngine.PROFILE_SITH),
                    0, RedlineSoundEngine.LABELS.length - 1);
            this.soundVolume = clamp(safeGetInt(sp, KEY_SOUND_VOLUME, 55), 0, 100);

            this.volDownAction = clamp(safeGetInt(sp, KEY_VOL_DOWN_ACTION, 1), 0, VOLUME_ACTIONS.length - 1);
            this.volUpAction = clamp(safeGetInt(sp, KEY_VOL_UP_ACTION, 0), 0, VOLUME_ACTIONS.length - 1);
            this.volRepeat = safeGetBoolean(sp, KEY_VOL_REPEAT, true);
            this.volInGame = safeGetBoolean(sp, KEY_VOL_IN_GAME, true);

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
            this.skinColors = new int[SKIN_COLOR_SLOTS.length];
            for (int i = 0; i < SKIN_COLOR_SLOTS.length; i++) {
                this.skinColors[i] = safeGetInt(sp, KEY_SKIN_COLOR_PREFIX + i, 0);
            }

            this.arcadeDifficulty = clamp(safeGetInt(sp, KEY_ARCADE_DIFFICULTY, 1), 0, ARCADE_DIFFICULTIES.length - 1);
            this.arcadePaint = clamp(safeGetInt(sp, KEY_ARCADE_PAINT, 0), 0, ARCADE_PAINTS.length - 1);
            this.arcadeBackdrop = clamp(safeGetInt(sp, KEY_ARCADE_BACKDROP, 0), 0, ARCADE_BACKDROPS.length - 1);
            this.arcadeBossEvery = clamp(safeGetInt(sp, KEY_ARCADE_BOSS_EVERY, 3), 2, 6);
            this.arcadeSpeedPct = clamp(safeGetInt(sp, KEY_ARCADE_SPEED_PCT, 100), 60, 140);
            this.arcadeStartLives = clamp(safeGetInt(sp, KEY_ARCADE_START_LIVES, 3), 1, 6);
            this.arcadeParticles = clamp(safeGetInt(sp, KEY_ARCADE_PARTICLES, 80), 0, 100);
            this.arcadeFireMode = clamp(safeGetInt(sp, KEY_ARCADE_FIRE_MODE, 0), 0, ARCADE_FIRE_MODES.length - 1);
            this.arcadeShake = safeGetBoolean(sp, KEY_ARCADE_SHAKE, true);
            this.arcadeSfx = safeGetBoolean(sp, KEY_ARCADE_SFX, true);
            this.arcadeHaptics = safeGetBoolean(sp, KEY_ARCADE_HAPTICS, true);
            this.arcadeDmgNumbers = safeGetBoolean(sp, KEY_ARCADE_DMG_NUMBERS, true);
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
