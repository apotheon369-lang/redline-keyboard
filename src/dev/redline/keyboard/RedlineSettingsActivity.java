package dev.redline.keyboard;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Insets;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.Editable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Redline Keyboard v4.0.0 APEX Settings Studio.
 *
 * Features a 5-tab Studio architecture with a pinned collapsible interactive KeySkinPreview +
 * live sandbox stage, zero-rebuild theme/font switching, async font importing & preview loading,
 * smart auto-collapsing Quick-Setup Wizard, lazy SoundEngine, and high-contrast Material Dark dialogs.
 */
public final class RedlineSettingsActivity extends Activity {

    public static final String EXTRA_REQUEST_MIC = "redline_request_mic";

    private static final int REQ_MIC_PERM = 701;
    private static final int REQ_PICK_FONT = 702;
    private static final int REQ_PICK_DEVBAR_FONT = 703;

    private static final int TAB_OVERVIEW = 0;
    private static final int TAB_KEY_STUDIO = 1;
    private static final int TAB_THEMES_FONTS = 2;
    private static final int TAB_TYPING_DEV = 3;
    private static final int TAB_COUNT = 4;

    private static final String STATE_SANDBOX = "state_sandbox";
    private static final String STATE_SNIP_DRAFT = "state_snip_draft";
    private static final String STATE_ACTIVE_TAB = "state_active_tab";
    private static final String STATE_STAGE_EXPANDED = "state_stage_expanded";
    private static final String STATE_SETUP_FORCED = "state_setup_forced";
    private static final String STATE_TAB_SCROLLS = "state_tab_scrolls";

    private static final String USER_DICT_FILENAME = "redline_user_learning.tsv";
    private static final int MAX_SNIPPET_LENGTH = 160;
    private static final long DRAG_PREVIEW_THROTTLE_MS = 60L;

    private static final Typeface MONO_BOLD = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD);
    private static final Typeface UI_MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private static final int READY_TEXT = 0xFF7BE3B0;

    private RedlinePrefs prefs;
    private float dp;
    private RedlineSoundEngine soundPreview; // Lazily allocated on first sound interaction
    private ExecutorService bgExecutor;

    // Pinned chrome views (created once, re-themed in-place — never torn down!)
    private LinearLayout rootShell;
    private LinearLayout mastheadBox;
    private TextView mastheadTitle;
    private TextView mastheadMeta;
    private TextView statusBadge;

    private LinearLayout stageCard;
    private TextView stageTitle;
    private TextView stageMetaChip;
    private TextView stageToggleBtn;
    private LinearLayout stageBody;
    private KeySkinPreview skinPreview;
    private TextView stageTelemetryStrip;
    private EditText sandboxEdit;
    private long sandboxStartMs = 0L;
    private long sandboxLastKeyMs = 0L;
    private int sandboxKeyCount = 0;

    private HorizontalScrollView tabBarScroll;
    private LinearLayout tabBarRow;
    private final TextView[] tabPills = new TextView[TAB_COUNT];
    private View tabBarDivider;

    private ScrollView contentScroll;
    private LinearLayout tabHost;
    private final LinearLayout[] tabContainers = new LinearLayout[TAB_COUNT];
    private final boolean[] tabBuilt = new boolean[TAB_COUNT];
    private final boolean[] tabDirty = new boolean[TAB_COUNT];
    private final int[] tabScrollY = new int[TAB_COUNT];

    // Live references within tabs for zero-rebuild updates
    private LinearLayout setupWizardCard;
    private TextView setupCollapsedBanner;
    private TextView step1Badge;
    private TextView step2Badge;
    private TextView step3Badge;
    private Button micBtn;
    private VoiceEngines.Pack voicePack;
    private boolean voicePackCanDownload = false;

    private LinearLayout themeGrid;
    private LinearLayout fontGrid;
    private LinearLayout devBarHost;
    private LinearLayout snippetContainer;
    private EditText snipInputEdit;
    private LinearLayout presetStripRow;
    private int activePresetChip = -1;

    private final List<Runnable> keyStudioSyncers = new ArrayList<>();
    private final List<Runnable> toolbarSyncers = new ArrayList<>();
    private final List<TextView> presetChipViews = new ArrayList<>();

    // Transient UI state
    private int activeTab = TAB_OVERVIEW;
    private boolean stageExpanded = true;
    private boolean setupForcedOpen = false;
    private String savedSandboxText = "";
    private String savedSnipDraft = "";
    private int fontRenderGeneration = 0;

    // Studio chrome: section registry (search + per-section reset), tab strip, search box
    private final List<List<SectionInfo>> tabSections = new ArrayList<>();
    private final java.util.IdentityHashMap<View, SectionInfo> cardSections = new java.util.IdentityHashMap<>();
    private final java.util.Set<View> dividerViews =
            java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<View, Boolean>());
    private SectionInfo currentSection;
    private int buildingTab = -1;
    private SectionInfo attributingSection;
    private SectionInfo lastAttributedSection;
    private long lastAttributedMs = 0L;
    private android.content.SharedPreferences studioUiPrefs;
    private boolean searchActive = false;
    private final java.util.IdentityHashMap<View, Integer> searchSavedVis = new java.util.IdentityHashMap<>();
    private TextView searchEmptyView;
    private EditText searchEdit;
    private StudioUi.TabStrip tabStrip;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new RedlinePrefs(this);
        dp = getResources().getDisplayMetrics().density;
        for (int i = 0; i < TAB_COUNT; i++) tabSections.add(new ArrayList<>());
        studioUiPrefs = getSharedPreferences("redline_settings_studio", Context.MODE_PRIVATE);
        prefs.registerListener(studioPrefListener);
        bgExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "redline-settings-io");
            t.setDaemon(true);
            return t;
        });

        if (savedInstanceState != null) {
            savedSandboxText = savedInstanceState.getString(STATE_SANDBOX, "");
            savedSnipDraft = savedInstanceState.getString(STATE_SNIP_DRAFT, "");
            activeTab = clamp(savedInstanceState.getInt(STATE_ACTIVE_TAB, TAB_OVERVIEW), 0, TAB_COUNT - 1);
            stageExpanded = savedInstanceState.getBoolean(STATE_STAGE_EXPANDED, true);
            setupForcedOpen = savedInstanceState.getBoolean(STATE_SETUP_FORCED, false);
            int[] scrolls = savedInstanceState.getIntArray(STATE_TAB_SCROLLS);
            if (scrolls != null) {
                System.arraycopy(scrolls, 0, tabScrollY, 0, Math.min(scrolls.length, TAB_COUNT));
            }
        }

        buildShellOnce();
        selectTab(activeTab, false);

        if (savedInstanceState == null && getIntent() != null
                && getIntent().getBooleanExtra(EXTRA_REQUEST_MIC, false)) {
            getIntent().removeExtra(EXTRA_REQUEST_MIC);
            requestMicPermission();
        }
    }

    @Override
    protected void onDestroy() {
        if (prefs != null) prefs.unregisterListener(studioPrefListener);
        if (voicePack != null) {
            voicePack.close();
            voicePack = null;
        }
        if (bgExecutor != null) {
            bgExecutor.shutdownNow();
            bgExecutor = null;
        }
        if (soundPreview != null) {
            soundPreview.release();
            soundPreview = null;
        }
        super.onDestroy();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && intent.getBooleanExtra(EXTRA_REQUEST_MIC, false)) {
            intent.removeExtra(EXTRA_REQUEST_MIC);
            requestMicPermission();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        captureTransientState();
        outState.putString(STATE_SANDBOX, savedSandboxText);
        outState.putString(STATE_SNIP_DRAFT, savedSnipDraft);
        outState.putInt(STATE_ACTIVE_TAB, activeTab);
        outState.putBoolean(STATE_STAGE_EXPANDED, stageExpanded);
        outState.putBoolean(STATE_SETUP_FORCED, setupForcedOpen);
        outState.putIntArray(STATE_TAB_SCROLLS, tabScrollY);
    }

    private void captureTransientState() {
        if (sandboxEdit != null && sandboxEdit.getText() != null) {
            savedSandboxText = sandboxEdit.getText().toString();
        }
        if (snipInputEdit != null && snipInputEdit.getText() != null) {
            savedSnipDraft = snipInputEdit.getText().toString();
        }
        if (contentScroll != null) {
            tabScrollY[activeTab] = contentScroll.getScrollY();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateImeStatus();
        updateMicButton();
        if (skinPreview != null) {
            skinPreview.refresh();
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            updateImeStatus();
            updateMicButton();
            if (voicePack != null) voicePack.check(); // back from Google's download screen
        }
    }

    // -------------------------------------------------------------------------
    // Permissions & Async Font Importer
    // -------------------------------------------------------------------------

    private void requestMicPermission() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "AI Voice microphone is ready! Tap 🎙 on the keyboard.", Toast.LENGTH_SHORT).show();
            updateMicButton();
            return;
        }
        if (prefs.wasMicPermissionAsked() && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
            Toast.makeText(this, "Enable Microphone permission in Android App Info.", Toast.LENGTH_LONG).show();
            openAppInfoSettings();
            return;
        }
        prefs.setMicPermissionAsked(true);
        requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC_PERM);
    }

    private void openAppInfoSettings() {
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            i.setData(Uri.fromParts("package", getPackageName(), null));
            startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(this, "Open Android Settings → Apps → Redline Keyboard → Permissions", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_MIC_PERM) {
            updateMicButton();
            updateImeStatus();
            if (grantResults != null && grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "Microphone granted — tap 🎙 on Redline to dictate!", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "Microphone permission denied — tap again to open App Info.", Toast.LENGTH_LONG).show();
            }
        }
    }

    private void launchFontPicker(int requestCode) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        try {
            startActivityForResult(intent, requestCode);
        } catch (ActivityNotFoundException e) {
            try {
                Intent fallback = new Intent(Intent.ACTION_GET_CONTENT);
                fallback.addCategory(Intent.CATEGORY_OPENABLE);
                fallback.setType("*/*");
                startActivityForResult(fallback, requestCode);
            } catch (Throwable t) {
                Toast.makeText(this, "Unable to open file picker on this device.", Toast.LENGTH_SHORT).show();
            }
        } catch (Throwable t) {
            Toast.makeText(this, "Unable to open font picker.", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) return;
        final Uri uri = data.getData();
        if (uri == null) return;
        if (RedlineMemoryUi.handleActivityResult(this, requestCode, uri, bgExecutor, // ── A6: memory ──
                this::refreshMemoryStats)) {
            return;
        }

        if (requestCode == REQ_PICK_DEVBAR_FONT || requestCode == REQ_PICK_FONT) {
            final boolean isDevBar = (requestCode == REQ_PICK_DEVBAR_FONT);
            Toast.makeText(this, R.string.toast_font_loading, Toast.LENGTH_SHORT).show();
            final Context appCtx = getApplicationContext();
            if (bgExecutor == null || bgExecutor.isShutdown()) return;
            bgExecutor.execute(() -> {
                boolean ok = isDevBar
                        ? RedlineFonts.importDevBarFont(appCtx, uri)
                        : RedlineFonts.importCustomFont(appCtx, uri);
                String name = ok ? sanitizeFontDisplayName(queryDisplayName(appCtx, uri), uri) : null;
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (!ok) {
                        Toast.makeText(this, R.string.toast_font_invalid, Toast.LENGTH_LONG).show();
                        return;
                    }
                    if (isDevBar) {
                        prefs.setDevBarFontName(name);
                        prefs.setDevBarFont(RedlineFonts.DEVBAR_CUSTOM);
                        Toast.makeText(this, "Dev bar font loaded: " + prefs.getDevBarFontName(), Toast.LENGTH_LONG).show();
                        if (devBarHost != null) renderDevBarSection();
                    } else {
                        prefs.setCustomFontName(name);
                        prefs.setFontId(RedlineFonts.ID_CUSTOM);
                        Toast.makeText(this, "Custom font loaded: " + prefs.getCustomFontName(), Toast.LENGTH_SHORT).show();
                        onFontChangedInPlace();
                    }
                });
            });
        }
    }

    private static String queryDisplayName(Context ctx, Uri uri) {
        try (Cursor c = ctx.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                return c.getString(0);
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static String sanitizeFontDisplayName(String displayName, Uri uri) {
        String raw = displayName;
        if (raw == null || raw.trim().isEmpty()) {
            raw = uri != null ? uri.getLastPathSegment() : null;
        }
        if (raw == null || raw.trim().isEmpty()) {
            return "Custom Font";
        }
        int slash = Math.max(raw.lastIndexOf('/'), raw.lastIndexOf(':'));
        if (slash >= 0 && slash + 1 < raw.length()) {
            raw = raw.substring(slash + 1);
        }
        raw = raw.trim();
        if (raw.length() > 40) {
            raw = raw.substring(0, 39) + "…";
        }
        return raw.isEmpty() ? "Custom Font" : raw;
    }

    @SuppressWarnings("deprecation")
    private String getVersionLabel() {
        try {
            PackageInfo pi;
            if (Build.VERSION.SDK_INT >= 33) {
                pi = getPackageManager().getPackageInfo(getPackageName(), PackageManager.PackageInfoFlags.of(0));
            } else {
                pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            }
            if (pi != null && pi.versionName != null && !pi.versionName.isEmpty()) {
                return "v" + pi.versionName + " OMEGA";
            }
        } catch (Throwable ignored) {}
        return getString(R.string.studio_version_fallback);
    }

    // -------------------------------------------------------------------------
    // System Bars & Theme Contrast Utilities
    // -------------------------------------------------------------------------

    @SuppressWarnings("deprecation")
    private void configureSystemBars(RedlineTheme t) {
        try {
            Window w = getWindow();
            if (w == null) return;
            if (Build.VERSION.SDK_INT >= 30) {
                w.setDecorFitsSystemWindows(false);
            }
            w.setStatusBarColor(t.deckBg);
            w.setNavigationBarColor(t.deckBg);
            if (Build.VERSION.SDK_INT >= 30) {
                WindowInsetsController ctrl = w.getInsetsController();
                if (ctrl != null) {
                    int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                            | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                    ctrl.setSystemBarsAppearance(t.isLight ? mask : 0, mask);
                }
            } else {
                View decor = w.getDecorView();
                int flags = decor.getSystemUiVisibility();
                if (t.isLight) {
                    flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                    if (Build.VERSION.SDK_INT >= 27) {
                        flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                    }
                } else {
                    flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                    if (Build.VERSION.SDK_INT >= 27) {
                        flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                    }
                }
                decor.setSystemUiVisibility(flags);
            }
        } catch (Throwable ignored) {}
    }

    /** Theme-derived muted text guaranteed >= 4.5:1 contrast against the given surface. */
    private static int mutedText(RedlineTheme t, int surface) {
        int base = blend(t.primaryText, surface, 0.68f);
        return RedlineTheme.ensureContrast(base, surface, 4.5);
    }

    private static int readableAccent(int accent, int surface) {
        return RedlineTheme.ensureContrast(accent, surface, 4.5);
    }

    private static int blend(int fg, int bg, float fgWeight) {
        float w = Math.max(0f, Math.min(1f, fgWeight));
        int r = Math.round(Color.red(fg) * w + Color.red(bg) * (1f - w));
        int g = Math.round(Color.green(fg) * w + Color.green(bg) * (1f - w));
        int b = Math.round(Color.blue(fg) * w + Color.blue(bg) * (1f - w));
        return Color.rgb(r, g, b);
    }

    // -------------------------------------------------------------------------
    // Shell Construction (Created ONCE — Zero-Rebuild Architecture)
    // -------------------------------------------------------------------------

    @SuppressWarnings("deprecation")
    private void buildShellOnce() {
        RedlineTheme t = prefs.getResolvedTheme(this);
        configureSystemBars(chromeTheme());

        rootShell = new LinearLayout(this);
        rootShell.setOrientation(LinearLayout.VERTICAL);
        rootShell.setBackground(makeShellBg());
        rootShell.setFitsSystemWindows(false);

        final int padH = px(14);
        final int padTop = px(10);
        final int padBottom = px(8);
        rootShell.setPadding(padH, padTop, padH, padBottom);

        rootShell.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                Insets bars = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                Insets ime = insets.getInsets(WindowInsets.Type.ime());
                int bottomInset = Math.max(bars.bottom, ime.bottom);
                rootShell.setPadding(
                        padH + bars.left,
                        padTop + bars.top,
                        padH + bars.right,
                        padBottom + bottomInset);
                return WindowInsets.CONSUMED;
            } else {
                rootShell.setPadding(
                        padH + insets.getSystemWindowInsetLeft(),
                        padTop + insets.getSystemWindowInsetTop(),
                        padH + insets.getSystemWindowInsetRight(),
                        padBottom + insets.getSystemWindowInsetBottom());
                return insets.consumeSystemWindowInsets();
            }
        });

        // 1. Pinned Compact Masthead
        buildMasthead(t);
        rootShell.addView(mastheadBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 2. Pinned Collapsible Live KeySkinPreview + Sandbox Stage
        buildPinnedStage(t);
        LinearLayout.LayoutParams stageLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stageLp.topMargin = px(8);
        rootShell.addView(stageCard, stageLp);

        // 3. Pinned Studio tab strip with animated glowing indicator
        buildTabBar(t);
        LinearLayout.LayoutParams tabLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tabLp.topMargin = px(8);
        rootShell.addView(tabBarScroll, tabLp);

        // 3b. Search box: filters every section & row across all tabs
        rootShell.addView(buildSearchBox(), makeSearchLp());

        tabBarDivider = new View(this);
        tabBarDivider.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{RedlineTheme.withAlpha(StudioUi.CRIMSON, 0), RedlineTheme.withAlpha(StudioUi.CRIMSON, 140),
                        RedlineTheme.withAlpha(StudioUi.CRIMSON, 0)}));
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, px(1)));
        divLp.topMargin = px(8);
        rootShell.addView(tabBarDivider, divLp);

        // 4. Scrollable Active Tab Content Area
        contentScroll = new ScrollView(this);
        contentScroll.setFillViewport(true);
        contentScroll.setVerticalScrollBarEnabled(false);

        tabHost = new LinearLayout(this);
        tabHost.setOrientation(LinearLayout.VERTICAL);
        searchEmptyView = new TextView(this);
        searchEmptyView.setTextColor(StudioUi.MUTED);
        searchEmptyView.setTextSize(14f);
        searchEmptyView.setGravity(Gravity.CENTER);
        searchEmptyView.setPadding(px(16), px(40), px(16), px(40));
        searchEmptyView.setVisibility(View.GONE);
        searchEmptyView.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        tabHost.addView(searchEmptyView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        for (int i = 0; i < TAB_COUNT; i++) {
            LinearLayout page = new LinearLayout(this);
            page.setOrientation(LinearLayout.VERTICAL);
            page.setPadding(0, px(6), 0, px(28));
            page.setVisibility(View.GONE);
            tabContainers[i] = page;
            tabHost.addView(page, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        contentScroll.addView(tabHost, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        rootShell.addView(contentScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(rootShell);
        rootShell.requestApplyInsets();

        // Entrance: hero, stage, tabs and search rise in with a short stagger
        StudioUi.enter(mastheadBox, 0, dp);
        StudioUi.enter(stageCard, 1, dp);
        StudioUi.enter(tabBarScroll, 2, dp);
    }

    /** The settings chrome always wears the Sith palette; only the preview shows the active theme. */
    private static RedlineTheme chromeTheme() {
        return RedlineTheme.REDLINE_CRIMSON;
    }

    private Drawable makeShellBg() {
        return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFF14020A, StudioUi.OBSIDIAN, StudioUi.OBSIDIAN});
    }

    private LinearLayout.LayoutParams makeSearchLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = px(8);
        return lp;
    }

    private View buildSearchBox() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(px(14), 0, px(4), 0);
        box.setMinimumHeight(px(48));

        TextView glyph = new TextView(this);
        glyph.setText("⌕");
        glyph.setTextColor(StudioUi.CRIMSON);
        glyph.setTextSize(18f);
        glyph.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        box.addView(glyph);

        searchEdit = new EditText(this);
        searchEdit.setHint("Search settings");
        searchEdit.setContentDescription("Search settings");
        searchEdit.setHintTextColor(StudioUi.MUTED);
        searchEdit.setTextColor(StudioUi.PINK);
        searchEdit.setTextSize(14.5f);
        searchEdit.setSingleLine(true);
        searchEdit.setBackground(null);
        searchEdit.setMinHeight(px(48));
        searchEdit.setPadding(px(10), 0, px(6), 0);
        searchEdit.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        box.addView(searchEdit, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView clear = new TextView(this);
        clear.setText("✕");
        clear.setTextColor(StudioUi.PINK);
        clear.setTextSize(15f);
        clear.setGravity(Gravity.CENTER);
        clear.setContentDescription("Clear search");
        clear.setVisibility(View.GONE);
        clear.setOnClickListener(v -> searchEdit.setText(""));
        StudioUi.attachPress(clear, 0.88f);
        box.addView(clear, new LinearLayout.LayoutParams(px(48), px(48)));

        searchEdit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable e) {
                String q = e == null ? "" : e.toString();
                clear.setVisibility(q.isEmpty() ? View.GONE : View.VISIBLE);
                applySearch(q);
            }
        });
        searchEdit.setOnFocusChangeListener((v, has) -> box.setBackground(makeSearchBg(has)));
        box.setBackground(makeSearchBg(false));
        return box;
    }

    private Drawable makeSearchBg(boolean focused) {
        return StudioUi.pill(StudioUi.SURFACE,
                focused ? StudioUi.CRIMSON_HI : RedlineTheme.withAlpha(StudioUi.CRIMSON, 90),
                px(14), focused ? 1.6f * dp : dp);
    }

    private void buildMasthead(RedlineTheme t) {
        mastheadBox = new LinearLayout(this);
        mastheadBox.setOrientation(LinearLayout.HORIZONTAL);
        mastheadBox.setGravity(Gravity.CENTER_VERTICAL);
        mastheadBox.setBackground(new MastheadBackground(chromeTheme(), px(16), px(2), Math.max(1f, dp)));
        mastheadBox.setPadding(px(16), px(16), px(16), px(16));

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);

        mastheadTitle = new TextView(this);
        mastheadTitle.setText(R.string.studio_brand);
        mastheadTitle.setTextColor(StudioUi.PINK);
        mastheadTitle.setTextSize(32f);
        mastheadTitle.setLetterSpacing(0.06f);
        mastheadTitle.setTypeface(RedlineFonts.load(this, "archivo-black", false));
        mastheadTitle.setIncludeFontPadding(false);
        mastheadTitle.setShadowLayer(14f * dp, 0f, 0f, RedlineTheme.withAlpha(StudioUi.CRIMSON, 170));
        mastheadTitle.addOnLayoutChangeListener((v, l, tp, r, b, ol, ot, or, ob) -> {
            if (r - l == or - ol) return;
            mastheadTitle.getPaint().setShader(new LinearGradient(0, 0, Math.max(1, r - l), 0,
                    new int[]{StudioUi.PINK, 0xFFFF8A9C, StudioUi.CRIMSON_HI}, new float[]{0f, 0.55f, 1f},
                    Shader.TileMode.CLAMP));
            mastheadTitle.invalidate();
        });
        if (Build.VERSION.SDK_INT >= 28) mastheadTitle.setAccessibilityHeading(true);
        left.addView(mastheadTitle);

        mastheadMeta = new TextView(this);
        mastheadMeta.setText(getString(R.string.studio_subtitle) + " · " + getVersionLabel());
        mastheadMeta.setTextColor(StudioUi.MUTED);
        mastheadMeta.setTextSize(12f);
        mastheadMeta.setLetterSpacing(0.04f);
        mastheadMeta.setTypeface(MONO_BOLD);
        mastheadMeta.setPadding(0, px(6), 0, 0);
        left.addView(mastheadMeta);

        mastheadBox.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        statusBadge = new TextView(this);
        statusBadge.setTextSize(11f);
        statusBadge.setTypeface(MONO_BOLD);
        statusBadge.setGravity(Gravity.CENTER);
        statusBadge.setMinHeight(px(48));
        statusBadge.setPadding(px(12), px(6), px(12), px(6));
        StudioUi.attachPress(statusBadge, 0.94f);
        statusBadge.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        statusBadge.setOnClickListener(v -> {
            if (isImeSelected()) {
                setupForcedOpen = !setupForcedOpen;
                if (activeTab != TAB_OVERVIEW) {
                    selectTab(TAB_OVERVIEW, true);
                }
                updateImeStatus();
            } else {
                selectTab(TAB_OVERVIEW, true);
            }
        });
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        badgeLp.setMarginStart(px(8));
        mastheadBox.addView(statusBadge, badgeLp);
    }

    private void buildPinnedStage(RedlineTheme t) {
        stageCard = new LinearLayout(this);
        stageCard.setOrientation(LinearLayout.VERTICAL);
        int heroIn = Math.round(StudioUi.GlowCard.inset(dp));
        stageCard.setPadding(px(12) + heroIn, px(6) + heroIn, px(12) + heroIn, px(10) + heroIn);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        stageTitle = new TextView(this);
        stageTitle.setText(R.string.stage_header);
        stageTitle.setTextColor(t.primaryText);
        stageTitle.setTextSize(12f);
        stageTitle.setLetterSpacing(0.14f);
        stageTitle.setAllCaps(true);
        stageTitle.setTypeface(Typeface.create("sans-serif-black", Typeface.NORMAL));
        stageTitle.setCompoundDrawablePadding(px(8));
        stageTitle.setCompoundDrawablesRelative(makeLiveDot(), null, null, null);
        header.addView(stageTitle);

        stageMetaChip = new TextView(this);
        stageMetaChip.setTextSize(10f);
        stageMetaChip.setTypeface(MONO_BOLD);
        stageMetaChip.setSingleLine(true);
        stageMetaChip.setEllipsize(TextUtils.TruncateAt.END);
        stageMetaChip.setPadding(px(8), 0, px(8), 0);
        header.addView(stageMetaChip, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        stageToggleBtn = new TextView(this);
        stageToggleBtn.setTextSize(11f);
        stageToggleBtn.setTypeface(MONO_BOLD);
        stageToggleBtn.setGravity(Gravity.CENTER);
        stageToggleBtn.setMinHeight(px(48));
        stageToggleBtn.setMinWidth(px(48));
        stageToggleBtn.setPadding(px(12), px(4), px(12), px(4));
        StudioUi.attachPress(stageToggleBtn, 0.92f);
        stageToggleBtn.setOnClickListener(v -> {
            stageExpanded = !stageExpanded;
            applyStageVisibility();
        });
        header.addView(stageToggleBtn);
        header.setOnClickListener(v -> {
            stageExpanded = !stageExpanded;
            applyStageVisibility();
        });
        stageCard.addView(header);

        stageBody = new LinearLayout(this);
        stageBody.setOrientation(LinearLayout.VERTICAL);
        stageBody.setPadding(0, px(8), 0, 0);

        skinPreview = new KeySkinPreview(this, prefs);
        LinearLayout.LayoutParams prevLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        prevLp.bottomMargin = px(6);
        stageBody.addView(skinPreview, prevLp);

        stageTelemetryStrip = new TextView(this);
        stageTelemetryStrip.setTextSize(10f);
        stageTelemetryStrip.setTypeface(MONO_BOLD);
        stageTelemetryStrip.setSingleLine(true);
        stageTelemetryStrip.setEllipsize(TextUtils.TruncateAt.END);
        stageTelemetryStrip.setPadding(px(8), px(4), px(8), px(4));
        LinearLayout.LayoutParams telLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        telLp.bottomMargin = px(6);
        stageBody.addView(stageTelemetryStrip, telLp);

        sandboxEdit = new EditText(this);
        sandboxEdit.setHint(R.string.stage_hint_sandbox);
        sandboxEdit.setTextSize(14.5f);
        sandboxEdit.setSingleLine(false);
        sandboxEdit.setMaxLines(2);
        sandboxEdit.setMinHeight(px(48));
        sandboxEdit.setPadding(px(12), px(9), px(12), px(9));
        if (!savedSandboxText.isEmpty()) {
            sandboxEdit.setText(savedSandboxText);
            sandboxEdit.setSelection(savedSandboxText.length());
        }
        sandboxEdit.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                long now = SystemClock.uptimeMillis();
                if (s == null || s.length() == 0) {
                    sandboxStartMs = 0L;
                    sandboxLastKeyMs = 0L;
                    sandboxKeyCount = 0;
                } else {
                    if (sandboxStartMs == 0L || (sandboxLastKeyMs > 0L && now - sandboxLastKeyMs > 4500L)) {
                        sandboxStartMs = now;
                        sandboxKeyCount = Math.max(1, count);
                    } else if (count > 0) {
                        sandboxKeyCount += count;
                    }
                    sandboxLastKeyMs = now;
                }
                updateStageTelemetry(prefs.getResolvedTheme(RedlineSettingsActivity.this));
            }

            @Override
            public void afterTextChanged(Editable s) {}
        });
        stageBody.addView(sandboxEdit, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        stageCard.addView(stageBody);
        restylePinnedStage(t);
        applyStageVisibility();
    }

    private void applyStageVisibility() {
        if (stageBody == null || stageToggleBtn == null) return;
        stageBody.setVisibility(stageExpanded ? View.VISIBLE : View.GONE);
        stageToggleBtn.setText(stageExpanded
                ? ("▲ " + getString(R.string.stage_toggle_hide))
                : ("▼ " + getString(R.string.stage_toggle_show)));
        if (stageExpanded && skinPreview != null) {
            skinPreview.refresh();
        }
    }

    private void updateStageMetaChip(RedlineTheme t) {
        if (stageMetaChip != null) {
            int shapeIdx = clamp(prefs.getSkinShape(), 0, KeySkin.SHAPES.length - 1);
            stageMetaChip.setText("· " + t.name + " · " + KeySkin.SHAPES[shapeIdx]);
            stageMetaChip.setTextColor(StudioUi.VIOLET);
        }
        updateStageTelemetry(t);
    }

    private void updateStageTelemetry(RedlineTheme t) {
        if (stageTelemetryStrip == null || t == null) return;
        double ratio = RedlineTheme.contrastRatio(t.primaryText, t.keyBg);
        String grade = ratio >= 7.0 ? "AAA" : (ratio >= 4.5 ? "AA" : "LOW");
        int bdIdx = clamp(prefs.getDeckBackdrop(), 0, RedlineDeckFx.BACKDROPS.length - 1);
        int wpm = 0;
        if (sandboxKeyCount >= 2 && sandboxStartMs > 0L && sandboxLastKeyMs > sandboxStartMs) {
            double mins = Math.max(0.015, (sandboxLastKeyMs - sandboxStartMs) / 60000.0);
            wpm = (int) Math.round((sandboxKeyCount / 5.0) / mins);
        }
        String text = String.format(Locale.US,
                "WCAG %.1f:1 %s · FX:%s · NEON %d%% · BURST %d WPM",
                ratio, grade, RedlineDeckFx.BACKDROPS[bdIdx].toUpperCase(Locale.US),
                prefs.getNeonIntensity(), wpm);
        stageTelemetryStrip.setText(text);
        stageTelemetryStrip.setTextColor(readableAccent(t.accentSecondary, t.toolbarBg));
        stageTelemetryStrip.setBackground(makeCardBg(t.toolbarBg, t.dividerColor, 4));
    }

    private static final String[] TAB_GLYPHS = {"◉", "⬢", "◐", "▤"};

    private void buildTabBar(RedlineTheme t) {
        tabBarScroll = new HorizontalScrollView(this);
        tabBarScroll.setHorizontalScrollBarEnabled(false);
        tabBarScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);

        tabStrip = new StudioUi.TabStrip(this, dp);
        tabStrip.setPadding(0, px(2), 0, px(4));
        tabBarRow = tabStrip;

        int[] labelIds = {
                R.string.tab_overview,
                R.string.tab_key_studio,
                R.string.tab_themes_fonts,
                R.string.tab_typing_dev
        };
        for (int i = 0; i < TAB_COUNT; i++) {
            final int tabIdx = i;
            TextView pill = new TextView(this);
            String glyph = i < TAB_GLYPHS.length ? TAB_GLYPHS[i] + "  " : "";
            String label = i < labelIds.length ? getString(labelIds[i]) : ("TAB " + (i + 1));
            pill.setText(glyph + label);
            pill.setContentDescription(label + " tab");
            pill.setTextSize(12.5f);
            pill.setLetterSpacing(0.08f);
            pill.setTypeface(Typeface.create("sans-serif-black", Typeface.NORMAL));
            pill.setGravity(Gravity.CENTER);
            pill.setMinHeight(px(52));
            pill.setPadding(px(18), px(10), px(18), px(10));
            pill.setOnClickListener(v -> {
                if (searchActive && searchEdit != null) searchEdit.setText("");
                selectTab(tabIdx, true);
            });
            StudioUi.attachPress(pill, 0.94f);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i < TAB_COUNT - 1) lp.setMarginEnd(px(4));
            tabBarRow.addView(pill, lp);
            tabPills[i] = pill;
        }
        tabBarScroll.addView(tabBarRow);
        restyleTabBar(t);
    }

    private void selectTab(int tabIndex, boolean savePreviousScroll) {
        int next = clamp(tabIndex, 0, TAB_COUNT - 1);
        if (savePreviousScroll && contentScroll != null) {
            tabScrollY[activeTab] = contentScroll.getScrollY();
        }
        activeTab = next;

        if (!tabBuilt[next] || tabDirty[next]) {
            populateTab(next);
            tabBuilt[next] = true;
            tabDirty[next] = false;
        }

        boolean changed = tabContainers[next].getVisibility() != View.VISIBLE;
        for (int i = 0; i < TAB_COUNT; i++) {
            tabContainers[i].setVisibility(i == next ? View.VISIBLE : View.GONE);
        }
        if (changed && !searchActive) StudioUi.staggerIn(tabContainers[next], dp);

        RedlineTheme t = prefs.getResolvedTheme(this);
        restyleTabBar(t);
        if (tabStrip != null) tabStrip.moveIndicator(next, true);

        final TextView selectedPill = tabPills[next];
        if (selectedPill != null && tabBarScroll != null) {
            tabBarScroll.post(() -> {
                int targetX = Math.max(0, selectedPill.getLeft() - px(24));
                tabBarScroll.smoothScrollTo(targetX, 0);
            });
        }

        final int restoreY = tabScrollY[next];
        if (contentScroll != null) {
            contentScroll.post(() -> contentScroll.scrollTo(0, restoreY));
        }

        if (next == TAB_OVERVIEW) {
            updateImeStatus();
            updateMicButton();
        }
    }

    // -------------------------------------------------------------------------
    // Zero-Rebuild In-Place Rebinding (Theme / Font / Reset)
    // -------------------------------------------------------------------------

    private void onThemeChangedInPlace() {
        RedlineTheme t = prefs.getResolvedTheme(this);
        configureSystemBars(chromeTheme());

        // Re-theme pinned stage (sandboxEdit stays attached & keeps IME focus!)
        restylePinnedStage(t);
        if (skinPreview != null) skinPreview.refresh();

        // Re-theme tab bar & divider
        restyleTabBar(t);

        // Mark off-screen tabs dirty; refresh ONLY the currently visible tab preserving scroll
        captureTransientState();
        for (int i = 0; i < TAB_COUNT; i++) {
            if (i != activeTab) {
                tabDirty[i] = true;
            }
        }
        populateTab(activeTab);
        tabBuilt[activeTab] = true;
        tabDirty[activeTab] = false;

        final int keepY = tabScrollY[activeTab];
        if (contentScroll != null) {
            contentScroll.post(() -> contentScroll.scrollTo(0, keepY));
        }

        updateImeStatus();
        updateMicButton();

        // Keep an active search filter applied to the freshly rebuilt rows
        if (searchActive && searchEdit != null && searchEdit.getText() != null) {
            applySearch(searchEdit.getText().toString());
        }
    }

    private void onFontChangedInPlace() {
        RedlineTheme t = prefs.getResolvedTheme(this);
        Typeface activeTf = RedlineFonts.load(this, prefs.getFontId(), prefs.getKeyWeight());
        if (sandboxEdit != null) {
            sandboxEdit.setTypeface(activeTf);
        }
        if (skinPreview != null) {
            skinPreview.refresh();
        }
        if (fontGrid != null) {
            renderFontCards();
        }
        updateStageMetaChip(t);
    }

    private void restylePinnedStage(RedlineTheme t) {
        if (stageCard == null) return;
        stageCard.setBackground(new StudioUi.GlowCard(dp, StudioUi.SURFACE, StudioUi.CRIMSON, StudioUi.CRIMSON, true));
        stageTitle.setTextColor(StudioUi.PINK);
        updateStageMetaChip(t);
        stageToggleBtn.setTextColor(StudioUi.PINK);
        stageToggleBtn.setBackground(makeInteractiveBg(StudioUi.OBSIDIAN,
                RedlineTheme.withAlpha(StudioUi.CRIMSON, 110), StudioUi.CRIMSON, 12));

        Typeface activeTf = RedlineFonts.load(this, prefs.getFontId(), prefs.getKeyWeight());
        sandboxEdit.setHintTextColor(mutedText(t, t.toolbarBg));
        sandboxEdit.setTextColor(t.primaryText);
        sandboxEdit.setTypeface(activeTf);
        sandboxEdit.setBackground(makeInputBg(t));
    }

    private void restyleTabBar(RedlineTheme t) {
        for (int i = 0; i < TAB_COUNT; i++) {
            TextView pill = tabPills[i];
            if (pill == null) continue;
            boolean sel = (i == activeTab);
            pill.setTextColor(sel ? StudioUi.PINK : StudioUi.MUTED);
            pill.setBackground(makeRowRipple(chromeTheme()));
            pill.setSelected(sel);
            if (Build.VERSION.SDK_INT >= 30) pill.setStateDescription(sel ? "selected" : null);
        }
    }

    private void populateTab(int tabIndex) {
        LinearLayout container = tabContainers[tabIndex];
        container.removeAllViews();
        // Forget the old section/row registry for this tab before rebuilding it
        for (SectionInfo old : tabSections.get(tabIndex)) {
            for (View card : old.cards) cardSections.remove(card);
        }
        tabSections.get(tabIndex).clear();
        currentSection = null;
        buildingTab = tabIndex;
        // Settings chrome is always Sith; each tab's rows inherit it through the helpers.
        RedlineTheme t = chromeTheme();
        switch (tabIndex) {
            case TAB_OVERVIEW:
                buildOverviewTab(container, t);
                break;
            case TAB_KEY_STUDIO:
                buildKeyStudioTab(container, t);
                break;
            case TAB_THEMES_FONTS:
                buildThemesFontsTab(container, t);
                break;
            case TAB_TYPING_DEV:
                buildTypingDevTab(container, t);
                break;
        }
        buildingTab = -1;
        currentSection = null;
    }

    /** Pulsing crimson "live" dot for the hero preview header. */
    private Drawable makeLiveDot() {
        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(StudioUi.CRIMSON_HI);
        dot.setStroke(px(2), RedlineTheme.withAlpha(StudioUi.CRIMSON, 90));
        dot.setBounds(0, 0, px(10), px(10));
        if (StudioUi.motionOn()) {
            android.animation.ObjectAnimator pulse = android.animation.ObjectAnimator.ofInt(dot, "alpha", 255, 90);
            pulse.setDuration(900);
            pulse.setRepeatMode(android.animation.ValueAnimator.REVERSE);
            pulse.setRepeatCount(android.animation.ValueAnimator.INFINITE);
            pulse.addUpdateListener(a -> { if (stageTitle != null) stageTitle.invalidate(); });
            pulse.start();
        }
        return dot;
    }

    // -------------------------------------------------------------------------
    // TAB 0: OVERVIEW (Quick-Setup Wizard, Voice, Ergonomics, Sound, Reset)
    // -------------------------------------------------------------------------

    private void buildOverviewTab(LinearLayout root, RedlineTheme t) {
        // Smart Collapsible Quick-Setup Wizard
        setupWizardCard = makeCardContainer(t);
        LinearLayout.LayoutParams wizLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wizLp.topMargin = px(8);

        TextView wizTitle = new TextView(this);
        wizTitle.setText(R.string.setup_wizard_title);
        wizTitle.setTextColor(t.primaryText);
        wizTitle.setTextSize(15f);
        wizTitle.setTypeface(UI_MEDIUM);
        wizTitle.setPadding(0, 0, 0, px(8));
        setupWizardCard.addView(wizTitle);

        // 3-step visual progress chips
        LinearLayout stepStrip = new LinearLayout(this);
        stepStrip.setOrientation(LinearLayout.HORIZONTAL);
        stepStrip.setPadding(0, 0, 0, px(10));
        step1Badge = makeWizardStepChip(getString(R.string.setup_step_1), t);
        step2Badge = makeWizardStepChip(getString(R.string.setup_step_2), t);
        step3Badge = makeWizardStepChip(getString(R.string.setup_step_3), t);
        LinearLayout.LayoutParams sp1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        sp1.setMarginEnd(px(5));
        LinearLayout.LayoutParams sp2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        sp2.setMarginEnd(px(5));
        LinearLayout.LayoutParams sp3 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        stepStrip.addView(step1Badge, sp1);
        stepStrip.addView(step2Badge, sp2);
        stepStrip.addView(step3Badge, sp3);
        setupWizardCard.addView(stepStrip);

        LinearLayout actions = new LinearLayout(this);
        Button enableBtn = makeActionButton(getString(R.string.action_enable_redline),
                t.actionKeyBg, t.actionKeyText, t.accentPrimary);
        enableBtn.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS));
            } catch (Throwable ex) {
                Toast.makeText(this, "Open Android Settings → System → Languages & Input", Toast.LENGTH_LONG).show();
            }
        });
        LinearLayout.LayoutParams enLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        enLp.setMarginEnd(px(8));
        actions.addView(enableBtn, enLp);

        Button switchBtn = makeActionButton(getString(R.string.action_switch_keyboard),
                t.specialKeyBg, t.primaryText, t.keyBorder);
        switchBtn.setOnClickListener(v -> {
            if (!isImeEnabled()) {
                Toast.makeText(this, "Enable Redline Keyboard first.", Toast.LENGTH_SHORT).show();
            }
            try {
                InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) imm.showInputMethodPicker();
            } catch (Throwable ex) {
                Toast.makeText(this, "Open Android Settings → System → Keyboard to switch.", Toast.LENGTH_LONG).show();
            }
        });
        actions.addView(switchBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        setupWizardCard.addView(actions);
        root.addView(setupWizardCard, wizLp);

        // Compact collapsed banner shown when ACTIVE & wizard auto-collapsed
        setupCollapsedBanner = new TextView(this);
        setupCollapsedBanner.setText(R.string.setup_active_summary);
        setupCollapsedBanner.setTextColor(mutedText(t, t.keyBg));
        setupCollapsedBanner.setTextSize(12f);
        setupCollapsedBanner.setPadding(px(12), px(9), px(12), px(9));
        setupCollapsedBanner.setBackground(makeInteractiveBg(t.keyBg, t.keyBorder, t.accentPrimary, 5));
        setupCollapsedBanner.setOnClickListener(v -> {
            setupForcedOpen = true;
            updateImeStatus();
        });
        LinearLayout.LayoutParams banLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        banLp.topMargin = px(8);
        root.addView(setupCollapsedBanner, banLp);

        // Voice Dictation
        addSectionHeader(root, "Voice Dictation", t);
        LinearLayout voiceCard = makeCardContainer(t);
        micBtn = makeActionButton(getString(R.string.action_grant_mic),
                t.specialKeyBg, readableAccent(t.accentSecondary, t.specialKeyBg), t.keyBorder);
        micBtn.setOnClickListener(v -> requestMicPermission());
        LinearLayout.LayoutParams mbp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mbp.bottomMargin = px(6);
        voiceCard.addView(micBtn, mbp);
        addToggleRow(voiceCard, "Smart Voice Punctuation",
                "Auto-convert 'period', 'comma', 'question mark', 'new line'",
                prefs.isVoiceSmartPunct(), t, true, prefs::setVoiceSmartPunct);
        addToggleRow(voiceCard, "Always Use Foreground Voice Overlay",
                "Opens floating neon mic HUD (guaranteed on Android 13+ ROMs)",
                prefs.isVoiceForegroundMode(), t, true, prefs::setVoiceForegroundMode);
        addToggleRow(voiceCard, "Prefer On-Device Offline Voice",
                "Uses the offline pack when it is installed, otherwise goes online and says so",
                prefs.isVoiceOfflineOnly(), t, true, prefs::setVoiceOfflineOnly);
        TextView[] packPill = new TextView[1];
        packPill[0] = addActionRow(voiceCard, "Offline Voice Pack", "Checking…", t, true, v -> {
            if (voicePack != null && voicePackCanDownload) voicePack.download();
        });
        if (voicePack != null) voicePack.close();
        voicePack = new VoiceEngines.Pack(this, (label, canDownload) -> {
            voicePackCanDownload = canDownload;
            packPill[0].setText(label);
        });
        voicePack.check();
        addToggleRow(voiceCard, "Hands-Free Dictation",
                "Keeps listening between sentences until you stop or go quiet. Say 'scratch that' to undo",
                prefs.isVoiceHandsFree(), t, false, prefs::setVoiceHandsFree);
        root.addView(voiceCard);

        // ── A2: sizing & layouts ── (true dp geometry; replaces the old "Keyboard Height %" slider)
        // Height = top bar + every row + bottom padding, so each slider below changes the real size.
        addSectionHeader(root, "Key Size & Layout", t, prefs::resetGeometry);
        LinearLayout geoLayoutCard = makeCardContainer(t);
        addChoiceRow(geoLayoutCard, "Layout Mode", RedlinePrefs.LAYOUT_MODES, prefs.getLayoutMode(), t, true,
                prefs::setLayoutMode);
        addChoiceRow(geoLayoutCard, "Key Arrangement", KeyboardLayouts.ARRANGEMENTS, prefs.getArrangement(), t, true,
                prefs::setArrangement);
        addSliderRow(geoLayoutCard, "One-Handed Width", prefs.getOneHandPct(), 60, 92, "%", t, false,
                prefs::setOneHandPct, null);
        addDivider(geoLayoutCard, t);
        addSliderRow(geoLayoutCard, "Split Centre Gap", prefs.getSplitGapPct(), 8, 40, "%", t, false,
                prefs::setSplitGapPct, null);
        addDivider(geoLayoutCard, t);
        addToggleRow(geoLayoutCard, "Auto Split on Wide Screens",
                "Split the keys for thumbs when the keyboard is 600dp or wider (landscape, tablets)",
                prefs.isAutoSplit(), t, false, prefs::setAutoSplit);
        root.addView(geoLayoutCard);

        LinearLayout geoKeysCard = makeCardContainer(t);
        addSliderRow(geoKeysCard, "Key Height", prefs.getKeyHeightDp(), 32, 72, "dp", t, false,
                prefs::setKeyHeightDp, null);
        addDivider(geoKeysCard, t);
        addSliderRow(geoKeysCard, "Row Gap (vertical)", prefs.getRowGapDp(), 0, 16, "dp", t, false,
                prefs::setRowGapDp, null);
        addDivider(geoKeysCard, t);
        addSliderRow(geoKeysCard, "Key Gap (horizontal)", prefs.getKeyGapDp(), 0, 16, "dp", t, false,
                prefs::setKeyGapDp, null);
        addDivider(geoKeysCard, t);
        addSliderRow(geoKeysCard, "Side Margins", prefs.getSideMarginDp(), 0, 48, "dp", t, false,
                prefs::setSideMarginDp, null);
        addDivider(geoKeysCard, t);
        addSliderRow(geoKeysCard, "Bottom Padding (gesture bar)", prefs.getBottomPadDp(), 0, 40, "dp", t, false,
                prefs::setBottomPadDp, null);
        addDivider(geoKeysCard, t);
        addSliderRow(geoKeysCard, "Number Row Height", prefs.getNumberRowPct(), 50, 100, "%", t, false,
                prefs::setNumberRowPct, null);
        addDivider(geoKeysCard, t);
        addSliderRow(geoKeysCard, "Spacebar Row Height", prefs.getSpaceRowPct(), 70, 130, "%", t, false,
                prefs::setSpaceRowPct, null);
        addDivider(geoKeysCard, t);
        addSliderRow(geoKeysCard, "Spacebar Width", prefs.getSpaceWidthPct(), 50, 160, "%", t, false,
                prefs::setSpaceWidthPct, null);
        root.addView(geoKeysCard);

        LinearLayout geoBarCard = makeCardContainer(t);
        addSliderRow(geoBarCard, "Top Bar Height", prefs.getToolbarHeightDp(), 32, 64, "dp", t, false,
                prefs::setToolbarHeightDp, null);
        addDivider(geoBarCard, t);
        addSliderRow(geoBarCard, "Top Bar Icon & Text Size", prefs.getToolbarTextPct(), 70, 150, "%", t, false,
                prefs::setToolbarTextPct, null);
        root.addView(geoBarCard);

        // KeyStudio per-key drag & resize summary + reset
        KeyStudio ksPreview = new KeyStudio();
        ksPreview.load(prefs.getStudioLayout());
        int ksCount = ksPreview.size();
        LinearLayout ksCard = makeCardContainer(t);
        TextView ksNote = new TextView(this);
        ksNote.setText("Move & resize individual keys from ULTRON → TOOLS → KEYSTUDIO (or add ✥ KeyStudio to the toolbar).");
        ksNote.setTextSize(11.5f);
        ksNote.setTextColor(mutedText(t, t.toolbarBg));
        ksNote.setPadding(0, px(2), 0, px(8));
        ksCard.addView(ksNote);
        addDivider(ksCard, t);
        final TextView[] ksPillRef = new TextView[1];
        ksPillRef[0] = addActionRow(ksCard, "Reset KeyStudio Layout",
                ksCount > 0 ? ksCount + " moved" : "Default", t, false, v -> {
                    prefs.setStudioLayout("");
                    if (ksPillRef[0] != null) ksPillRef[0].setText("Default");
                    Toast.makeText(this, "KeyStudio key positions & sizes reset.", Toast.LENGTH_SHORT).show();
                });
        root.addView(ksCard);
        // ── end A2 ──

        // Ergonomics & Haptics
        addSectionHeader(root, "Ergonomics & Haptics", t);
        LinearLayout ergoCard = makeCardContainer(t);
        addSliderRow(ergoCard, "Haptic Pulse (0 = off)", prefs.getHapticMs(), 0, 35, "ms", t, false,
                prefs::setHapticMs, null);
        root.addView(ergoCard);

        // Key Sounds (Lazy SoundEngine)
        addSectionHeader(root, "Key Sounds", t);
        LinearLayout soundCard = makeCardContainer(t);
        addChoiceRow(soundCard, "Sound Profile", RedlineSoundEngine.LABELS, prefs.getSoundProfile(), t, true,
                profile -> {
                    prefs.setSoundProfile(profile);
                    playSoundPreview();
                });
        addSliderRow(soundCard, "Sound Volume", prefs.getSoundVolume(), 0, 100, "%", t, false,
                vol -> {
                    prefs.setSoundVolume(vol);
                    playSoundPreview();
                }, null);
        addDivider(soundCard, t);
        addActionRow(soundCard, "Preview Key Sound", "Play sample click", t, false, v -> playSoundPreview());
        root.addView(soundCard);

        // Data & Maintenance
        addSectionHeader(root, getString(R.string.maintenance_title), t);
        LinearLayout maintCard = makeCardContainer(t);
        addActionRow(maintCard, getString(R.string.action_clear_dict), "Wipe learned words", t, true,
                v -> confirmClearLearnedDictionary());
        addActionRow(maintCard, getString(R.string.action_reset_all), "Restore v5.0 OMEGA defaults", t, false,
                v -> confirmResetAllSettings());
        root.addView(maintCard);

        updateImeStatus();
        updateMicButton();
    }

    private TextView makeWizardStepChip(String label, RedlineTheme t) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(10.5f);
        tv.setTypeface(MONO_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setMaxLines(1);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setPadding(px(6), px(6), px(6), px(6));
        tv.setTextColor(mutedText(t, t.specialKeyBg));
        tv.setBackground(makeCardBg(t.specialKeyBg, t.keyBorder, 4));
        return tv;
    }

    // -------------------------------------------------------------------------
    // TAB 1: KEY STUDIO (Visual Presets, Shape, Texture, Shadow, Colors, FX)
    // -------------------------------------------------------------------------

    private void buildKeyStudioTab(LinearLayout root, RedlineTheme t) {
        keyStudioSyncers.clear();
        presetChipViews.clear();

        // Horizontal Visual Preset Gallery
        addSectionHeader(root, "Supernatural Presets", t);
        HorizontalScrollView presetScroll = new HorizontalScrollView(this);
        presetScroll.setHorizontalScrollBarEnabled(false);
        presetStripRow = new LinearLayout(this);
        presetStripRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < KeySkin.PRESETS.length; i++) {
            final int idx = i;
            TextView chip = new TextView(this);
            chip.setText("✦ " + KeySkin.PRESETS[i]);
            chip.setTextSize(12f);
            chip.setTypeface(UI_MEDIUM);
            chip.setPadding(px(13), px(10), px(13), px(10));
            chip.setMinHeight(px(48));
            chip.setGravity(Gravity.CENTER);
            chip.setOnClickListener(v -> {
                KeySkin.applyPreset(prefs, idx);
                activePresetChip = idx;
                restylePresetChips();
                syncKeyStudioControls();
                refreshPreviewAndChip();
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i < KeySkin.PRESETS.length - 1) clp.setMarginEnd(px(6));
            presetStripRow.addView(chip, clp);
            presetChipViews.add(chip);
        }
        presetScroll.addView(presetStripRow);
        root.addView(presetScroll);
        restylePresetChips();

        // Geometry & Material
        addSectionHeader(root, "Geometry & Surface", t);
        LinearLayout geomCard = makeCardContainer(t);
        keyStudioSyncers.add(addChoiceRow(geomCard, "Key Shape", KeySkin.SHAPES, prefs.getSkinShape(), t, true,
                v -> { prefs.setSkinShape(v); activePresetChip = -1; restylePresetChips(); refreshPreviewAndChip(); })
                .syncer(() -> prefs.getSkinShape()));
        keyStudioSyncers.add(addChoiceRow(geomCard, "Texture", KeySkin.TEXTURES, prefs.getSkinTexture(), t, true,
                v -> { prefs.setSkinTexture(v); activePresetChip = -1; restylePresetChips(); refreshPreviewAndChip(); })
                .syncer(() -> prefs.getSkinTexture()));
        keyStudioSyncers.add(addSliderRow(geomCard, "Texture Strength", prefs.getSkinTextureAmt(), 0, 100, "%", t, true,
                v -> { prefs.setSkinTextureAmt(v); refreshPreviewAndChip(); }, () -> prefs.getSkinTextureAmt()));
        addDivider(geomCard, t);
        keyStudioSyncers.add(addChoiceRow(geomCard, "Shadow", KeySkin.SHADOWS, prefs.getSkinShadow(), t, true,
                v -> { prefs.setSkinShadow(v); activePresetChip = -1; restylePresetChips(); refreshPreviewAndChip(); })
                .syncer(() -> prefs.getSkinShadow()));
        keyStudioSyncers.add(addSliderRow(geomCard, "Shadow Depth", prefs.getSkinShadowDepth(), 0, 10, "dp", t, true,
                v -> { prefs.setSkinShadowDepth(v); refreshPreviewAndChip(); }, () -> prefs.getSkinShadowDepth()));
        addDivider(geomCard, t);
        keyStudioSyncers.add(addChoiceRow(geomCard, "Press Effect", KeySkin.PRESS_FX, prefs.getSkinPressFx(), t, true,
                v -> { prefs.setSkinPressFx(v); activePresetChip = -1; restylePresetChips(); refreshPreviewAndChip(); })
                .syncer(() -> prefs.getSkinPressFx()));
        keyStudioSyncers.add(addSliderRow(geomCard, "Key Spacing", prefs.getSkinGap(), 0, 8, "dp", t, true,
                v -> { prefs.setSkinGap(v); refreshPreviewAndChip(); }, () -> prefs.getSkinGap()));
        addDivider(geomCard, t);
        keyStudioSyncers.add(addSliderRow(geomCard, "Border Width (0 = none)", prefs.getSkinBorder(), 0, 6, "", t, true,
                v -> { prefs.setSkinBorder(v); refreshPreviewAndChip(); }, () -> prefs.getSkinBorder()));
        addDivider(geomCard, t);
        keyStudioSyncers.add(addSliderRow(geomCard, "Corner Size", prefs.getKeyRadiusDp(), 0, 24, "dp", t, true,
                v -> { prefs.setKeyRadiusDp(v); refreshPreviewAndChip(); }, () -> prefs.getKeyRadiusDp()));
        root.addView(geomCard);

        // Color Overrides (High-Contrast Swatch Chips!)
        addSectionHeader(root, "Custom Key Colors", t);
        LinearLayout colorCard = makeCardContainer(t);
        for (int slot = 0; slot < RedlinePrefs.SKIN_COLOR_SLOTS.length; slot++) {
            boolean divider = slot < RedlinePrefs.SKIN_COLOR_SLOTS.length - 1;
            keyStudioSyncers.add(addColorRow(colorCard, slot, t, divider));
        }
        root.addView(colorCard);

        // OMEGA Ambient Chassis & Reactive HUD
        addSectionHeader(root, "OMEGA Deck FX & HUD", t);
        LinearLayout deckFxCard = makeCardContainer(t);
        keyStudioSyncers.add(addChoiceRow(deckFxCard, "Deck Backdrop", RedlineDeckFx.BACKDROPS,
                prefs.getDeckBackdrop(), t, true,
                v -> { prefs.setDeckBackdrop(v); refreshPreviewAndChip(); })
                .syncer(() -> prefs.getDeckBackdrop()));
        keyStudioSyncers.add(addToggleRow(deckFxCard, "Reactive Energy Field & Sparks",
                "Zero-alloc shockwave rings & micro-sparks on every keystroke and swipe",
                prefs.isDeckReactiveFx(), t, true,
                v -> { prefs.setDeckReactiveFx(v); refreshPreviewAndChip(); }, () -> prefs.isDeckReactiveFx()));
        keyStudioSyncers.add(addToggleRow(deckFxCard, "Kinetic Cadence Laser Rail",
                "Live velocity-reactive plasma gauge across the top command strip",
                prefs.isCadenceRailEnabled(), t, false,
                v -> { prefs.setCadenceRailEnabled(v); refreshPreviewAndChip(); }, () -> prefs.isCadenceRailEnabled()));
        root.addView(deckFxCard);

        // ── A3: motion ──
        addSectionHeader(root, "Motion & Animations", t);
        LinearLayout motionCard = makeCardContainer(t);
        keyStudioSyncers.add(addToggleRow(motionCard, "Animations",
                "Master switch for every effect. Also follows Android's animation scale (0 = off)",
                prefs.isMotionMaster(), t, true,
                v -> { prefs.setMotionMaster(v); refreshPreviewAndChip(); }, () -> prefs.isMotionMaster()));
        keyStudioSyncers.add(addChoiceRow(motionCard, "Key Impact Effect", RedlineMotion.IMPACT_FX,
                prefs.getMotionImpactFx(), t, true,
                v -> { prefs.setMotionImpactFx(v); refreshPreviewAndChip(); })
                .syncer(() -> prefs.getMotionImpactFx()));
        keyStudioSyncers.add(addSliderRow(motionCard, "Effect Intensity", prefs.getMotionIntensity(), 0, 100, "%", t,
                false, v -> { prefs.setMotionIntensity(v); refreshPreviewAndChip(); }, () -> prefs.getMotionIntensity()));
        addDivider(motionCard, t);
        keyStudioSyncers.add(addToggleRow(motionCard, "Combo Heat",
                "Typing fast builds a rising ember glow and a combo counter",
                prefs.isMotionComboHeat(), t, true,
                v -> { prefs.setMotionComboHeat(v); refreshPreviewAndChip(); }, () -> prefs.isMotionComboHeat()));
        keyStudioSyncers.add(addToggleRow(motionCard, "Neon Swipe Afterimage",
                "Glide-typing leaves a fading neon trail",
                prefs.isMotionSwipeTrail(), t, true,
                v -> { prefs.setMotionSwipeTrail(v); refreshPreviewAndChip(); }, () -> prefs.isMotionSwipeTrail()));
        keyStudioSyncers.add(addToggleRow(motionCard, "Springy Key Preview",
                "Key bubble springs in and pops out on release",
                prefs.isMotionPreviewSpring(), t, true,
                v -> { prefs.setMotionPreviewSpring(v); refreshPreviewAndChip(); }, () -> prefs.isMotionPreviewSpring()));
        keyStudioSyncers.add(addToggleRow(motionCard, "Panel Transitions",
                "Panels slide and fade in; toolbar icons arrive one after another",
                prefs.isMotionPanels(), t, true,
                v -> { prefs.setMotionPanels(v); refreshPreviewAndChip(); }, () -> prefs.isMotionPanels()));
        keyStudioSyncers.add(addToggleRow(motionCard, "Suggestion Motion",
                "New suggestions slide in; a picked word floats up",
                prefs.isMotionSuggestions(), t, true,
                v -> { prefs.setMotionSuggestions(v); refreshPreviewAndChip(); }, () -> prefs.isMotionSuggestions()));
        keyStudioSyncers.add(addSliderRow(motionCard, "Backdrop Intensity", prefs.getAmbientIntensity(), 0, 100, "%", t,
                false, v -> { prefs.setAmbientIntensity(v); refreshPreviewAndChip(); }, () -> prefs.getAmbientIntensity()));
        addDivider(motionCard, t);
        keyStudioSyncers.add(addChoiceRow(motionCard, "Backdrop Frame Rate", RedlineMotion.FPS_CAPS,
                prefs.getAmbientFpsIndex(), t, false,
                v -> { prefs.setAmbientFpsIndex(v); refreshPreviewAndChip(); })
                .syncer(() -> prefs.getAmbientFpsIndex()));
        root.addView(motionCard);
        // ── end A3: motion ──

        // Ambient FX & Reset
        addSectionHeader(root, "Effects & Reset", t);
        LinearLayout fxCard = makeCardContainer(t);
        keyStudioSyncers.add(addToggleRow(fxCard, "Spectral Sweep",
                "Slow ghost-light passes across keys (uses slightly more battery)",
                prefs.isSkinSweep(), t, true,
                v -> { prefs.setSkinSweep(v); refreshPreviewAndChip(); }, () -> prefs.isSkinSweep()));
        keyStudioSyncers.add(addToggleRow(fxCard, "Corner Symbol Hints",
                "Show small swipe-up alt symbol on each key",
                prefs.isSkinHints(), t, true,
                v -> { prefs.setSkinHints(v); refreshPreviewAndChip(); }, () -> prefs.isSkinHints()));
        addActionRow(fxCard, "Reset Key Studio", "Classic Redline look", t, false, v -> {
            prefs.resetSkin();
            activePresetChip = 0;
            restylePresetChips();
            syncKeyStudioControls();
            refreshPreviewAndChip();
            Toast.makeText(this, "Key Studio reset to Classic Redline.", Toast.LENGTH_SHORT).show();
        });
        root.addView(fxCard);
    }

    private void restylePresetChips() {
        RedlineTheme t = chromeTheme();
        for (int i = 0; i < presetChipViews.size(); i++) {
            TextView chip = presetChipViews.get(i);
            boolean sel = (i == activePresetChip);
            if (sel) {
                chip.setTextColor(t.actionKeyText);
                chip.setBackground(makeInteractiveBg(t.actionKeyBg, t.accentPrimary, t.actionKeyText, 5));
            } else {
                chip.setTextColor(t.primaryText);
                chip.setBackground(makeInteractiveBg(t.keyBg, t.keyBorder, t.accentPrimary, 5));
            }
        }
    }

    private void syncKeyStudioControls() {
        for (Runnable r : keyStudioSyncers) {
            r.run();
        }
    }

    private void refreshPreviewAndChip() {
        if (skinPreview != null) skinPreview.refresh();
        updateStageMetaChip(prefs.getResolvedTheme(this));
    }

    // -------------------------------------------------------------------------
    // TAB 2: THEMES & FONTS (Glow, Palettes, Async Font Studio, Dev Bar Font)
    // -------------------------------------------------------------------------

    private void buildThemesFontsTab(LinearLayout root, RedlineTheme t) {
        addSectionHeader(root, "Glow & Palettes", t);
        LinearLayout neonCard = makeCardContainer(t);
        addSliderRow(neonCard, "Neon Glow Intensity", prefs.getNeonIntensity(), 0, 100, "%", t, true,
                val -> { prefs.setNeonIntensity(val); refreshPreviewAndChip(); }, null);
        LinearLayout.LayoutParams ncp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ncp.bottomMargin = px(8);
        root.addView(neonCard, ncp);

        themeGrid = new LinearLayout(this);
        themeGrid.setOrientation(LinearLayout.VERTICAL);
        root.addView(themeGrid);
        renderThemeCards();

        // ── A1: top bar style + custom accent ──
        addSectionHeader(root, "Top Bar & Custom Accent", t);
        LinearLayout a1Card = makeCardContainer(t);
        addChoiceRow(a1Card, "Top bar style", RedlineTheme.TOP_BAR_STYLES, prefs.getTopBarStyle(), t, true,
                v -> { prefs.setTopBarStyle(v); onThemeChangedInPlace(); });
        addSliderRow(a1Card, "Custom accent hue", prefs.getCustomAccentHue(), 0, 359, "°", t, false,
                val -> { prefs.setCustomAccentHue(val); onA1CustomAccentChanged(); }, null);
        addSliderRow(a1Card, "Custom background tint", prefs.getCustomBgTint(), 0, 100, "%", t, false,
                val -> { prefs.setCustomBgTint(val); onA1CustomAccentChanged(); }, null);
        addActionRow(a1Card, "Apply custom accent theme", "USE", t, false, v -> {
            prefs.setThemeId(RedlineTheme.CUSTOM_ID);
            onThemeChangedInPlace();
        });
        LinearLayout.LayoutParams a1p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        a1p.bottomMargin = px(8);
        root.addView(a1Card, a1p);
        // ── end A1 ──

        // Font Studio
        addSectionHeader(root, "Font Studio", t);
        LinearLayout fontTuneCard = makeCardContainer(t);
        addSliderRow(fontTuneCard, "Key Font Size", prefs.getFontScalePct(), 60, 160, "%", t, true,
                val -> { prefs.setFontScalePct(val); refreshPreviewAndChip(); }, null);
        addDivider(fontTuneCard, t);
        addChoiceRow(fontTuneCard, "Key Weight", new String[]{"Regular", "Bold", "Thick Bold"},
                prefs.getKeyWeight(), t, false, v -> {
                    prefs.setKeyWeight(v);
                    onFontChangedInPlace();
                });
        LinearLayout.LayoutParams ftp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ftp.bottomMargin = px(8);
        root.addView(fontTuneCard, ftp);

        fontGrid = new LinearLayout(this);
        fontGrid.setOrientation(LinearLayout.VERTICAL);
        root.addView(fontGrid);
        renderFontCards();

        Button importFontBtn = makeActionButton("Import .ttf / .otf Key Font",
                t.specialKeyBg, readableAccent(t.accentSecondary, t.specialKeyBg), t.keyBorder);
        importFontBtn.setOnClickListener(v -> launchFontPicker(REQ_PICK_FONT));
        LinearLayout.LayoutParams ifp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ifp.topMargin = px(4);
        ifp.bottomMargin = px(4);
        root.addView(importFontBtn, ifp);

        // Dev Bar Font (checking RedlineFonts.hasDevBarFont(this) + delete button!)
        addSectionHeader(root, "Dev Bar Font", t);
        devBarHost = new LinearLayout(this);
        devBarHost.setOrientation(LinearLayout.VERTICAL);
        root.addView(devBarHost);
        renderDevBarSection();
    }

    // ── A1: custom accent edits re-theme everything only when the custom theme is active ──
    private void onA1CustomAccentChanged() {
        if (RedlineTheme.CUSTOM_ID.equals(prefs.getTheme().id)) {
            onThemeChangedInPlace();
        } else {
            renderThemeCards();
        }
    }
    // ── end A1 ──

    private void renderThemeCards() {
        if (themeGrid == null) return;
        themeGrid.removeAllViews();
        RedlineTheme active = prefs.getResolvedTheme(this);

        for (RedlineTheme rawItem : RedlineTheme.ALL) {
            RedlineTheme item = prefs.resolveThemePreview(this, rawItem.id); // A1: custom accent aware
            boolean selected = item.id.equals(active.id);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(px(12), px(10), px(12), px(10));
            row.setBackground(makeInteractiveBg(item.keyBg,
                    selected ? item.accentPrimary : item.keyBorder, item.accentPrimary, 5));

            LinearLayout swatches = new LinearLayout(this);
            swatches.setOrientation(LinearLayout.HORIZONTAL);
            swatches.addView(makeSwatch(item.deckBg, item.keyBorder));
            swatches.addView(makeSwatch(item.accentPrimary, item.accentPrimary));
            swatches.addView(makeSwatch(item.accentSecondary, item.accentSecondary));
            row.addView(swatches);

            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.setPadding(px(12), 0, px(8), 0);

            TextView name = new TextView(this);
            name.setText(item.name);
            name.setTextColor(item.primaryText);
            name.setTextSize(14f);
            name.setTypeface(UI_MEDIUM);
            texts.addView(name);

            TextView desc = new TextView(this);
            desc.setText(item.subtitle);
            desc.setTextColor(mutedText(item, item.keyBg));
            desc.setTextSize(12f);
            texts.addView(desc);

            row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            if (selected) {
                row.setSelected(true);
                row.addView(activeTag(item));
            }

            row.setOnClickListener(v -> {
                if (!item.id.equals(prefs.getResolvedTheme(this).id)) {
                    prefs.setThemeId(item.id);
                    onThemeChangedInPlace();
                }
            });

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = px(7);
            themeGrid.addView(row, lp);
        }
    }

    private void renderFontCards() {
        if (fontGrid == null) return;
        fontGrid.removeAllViews();
        final int gen = ++fontRenderGeneration;
        RedlineTheme t = chromeTheme();
        boolean hasCustom = RedlineFonts.hasCustomFont(this);
        String activeId = prefs.getFontId();
        if (RedlineFonts.ID_CUSTOM.equals(activeId) && !hasCustom) {
            activeId = RedlineFonts.ID_RAJDHANI;
        }
        final int weight = prefs.getKeyWeight();

        final List<String> asyncIds = new ArrayList<>();
        final List<TextView> asyncSamples = new ArrayList<>();

        for (RedlineFonts.FontOption opt : RedlineFonts.BUILT_IN) {
            TextView sample = addFontCard(opt.id, opt.name, opt.subtitle, activeId.equals(opt.id), t, false);
            asyncIds.add(opt.id);
            asyncSamples.add(sample);
        }
        if (hasCustom) {
            TextView sample = addFontCard(RedlineFonts.ID_CUSTOM, "CUSTOM: " + prefs.getCustomFontName(),
                    "Imported user .ttf / .otf font", RedlineFonts.ID_CUSTOM.equals(activeId), t, true);
            asyncIds.add(RedlineFonts.ID_CUSTOM);
            asyncSamples.add(sample);
        }

        // Load font card preview Typefaces off the UI thread so cold-start & tab switches stay 60-120fps!
        final Context appCtx = getApplicationContext();
        if (bgExecutor != null && !bgExecutor.isShutdown()) {
            bgExecutor.execute(() -> {
                for (int i = 0; i < asyncIds.size(); i++) {
                    if (gen != fontRenderGeneration) return;
                    final String id = asyncIds.get(i);
                    final TextView target = asyncSamples.get(i);
                    final Typeface loaded = RedlineFonts.load(appCtx, id, weight);
                    final RedlineFonts.FontOption opt = RedlineFonts.findById(id);
                    final boolean heavyFakeBold = weight == 2
                            && (opt == null || !opt.isHeavyWeight)
                            && (Build.VERSION.SDK_INT < 28 || loaded.getWeight() < 850);
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed() || gen != fontRenderGeneration) return;
                        target.setTypeface(loaded);
                        target.getPaint().setFakeBoldText(heavyFakeBold);
                        target.invalidate();
                    });
                }
            });
        }
    }

    private TextView addFontCard(String id, String name, String subtitle, boolean selected,
                                 RedlineTheme t, boolean removable) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(px(12), px(10), px(12), px(10));
        row.setBackground(makeInteractiveBg(t.keyBg, selected ? t.accentPrimary : t.keyBorder, t.accentPrimary, 5));

        TextView sample = new TextView(this);
        sample.setText("Aa");
        sample.setTextColor(selected ? t.primaryText : readableAccent(t.accentSecondary, t.deckBg));
        sample.setTextSize(20f);
        sample.setTypeface(UI_MEDIUM);
        sample.setGravity(Gravity.CENTER);
        sample.setBackground(makeCardBg(t.deckBg, selected ? t.accentPrimary : t.keyBorder, 4));
        row.addView(sample, new LinearLayout.LayoutParams(px(46), px(38)));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(px(12), 0, px(8), 0);

        TextView titleTv = new TextView(this);
        titleTv.setText(name);
        titleTv.setTextColor(t.primaryText);
        titleTv.setTextSize(14f);
        titleTv.setTypeface(UI_MEDIUM);
        texts.addView(titleTv);

        TextView subTv = new TextView(this);
        subTv.setText(subtitle);
        subTv.setTextColor(mutedText(t, t.keyBg));
        subTv.setTextSize(12f);
        texts.addView(subTv);

        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (selected) {
            row.setSelected(true);
            row.addView(activeTag(t));
        }

        if (removable) {
            Button del = makeActionButton("✕", t.specialKeyBg, t.primaryText, t.keyBorder);
            del.setContentDescription("Remove custom font");
            del.setOnClickListener(v -> {
                RedlineFonts.deleteCustomFont(this);
                if (RedlineFonts.ID_CUSTOM.equals(prefs.getFontId())) {
                    prefs.setFontId(RedlineFonts.ID_RAJDHANI);
                }
                Toast.makeText(this, "Custom font removed.", Toast.LENGTH_SHORT).show();
                onFontChangedInPlace();
            });
            LinearLayout.LayoutParams delParams = new LinearLayout.LayoutParams(px(44), ViewGroup.LayoutParams.WRAP_CONTENT);
            delParams.setMarginStart(px(6));
            row.addView(del, delParams);
        }

        row.setOnClickListener(v -> {
            prefs.setFontId(id);
            onFontChangedInPlace();
        });

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = px(7);
        fontGrid.addView(row, lp);
        return sample;
    }

    private void renderDevBarSection() {
        if (devBarHost == null) return;
        devBarHost.removeAllViews();
        RedlineTheme t = chromeTheme();

        boolean hasCustomFile = RedlineFonts.hasDevBarFont(this);
        String devSel = prefs.getDevBarFont();
        if (RedlineFonts.DEVBAR_CUSTOM.equals(devSel) && !hasCustomFile) {
            devSel = RedlineFonts.DEVBAR_KEYBOARD;
            prefs.setDevBarFont(devSel);
        }
        String devName = hasCustomFile
                ? (prefs.getDevBarFontName().isEmpty() ? "Custom" : prefs.getDevBarFontName())
                : "Import";

        LinearLayout devRow = new LinearLayout(this);
        devRow.setOrientation(LinearLayout.HORIZONTAL);
        String[][] devOpts = {
                {RedlineFonts.DEVBAR_KEYBOARD, "Keyboard"},
                {RedlineFonts.DEVBAR_PIXEL, "Pixel"},
                {RedlineFonts.DEVBAR_CUSTOM, devName}
        };
        for (int i = 0; i < devOpts.length; i++) {
            final String optId = devOpts[i][0];
            String optLabel = devOpts[i][1];
            boolean on = optId.equals(devSel);
            Button b = makeActionButton((on ? "◉ " : "") + optLabel,
                    on ? t.actionKeyBg : t.specialKeyBg,
                    on ? t.actionKeyText : t.primaryText,
                    on ? t.accentPrimary : t.keyBorder);
            b.setMaxLines(1);
            b.setEllipsize(TextUtils.TruncateAt.END);
            b.setOnClickListener(v -> {
                if (RedlineFonts.DEVBAR_CUSTOM.equals(optId) && !RedlineFonts.hasDevBarFont(this)) {
                    launchFontPicker(REQ_PICK_DEVBAR_FONT);
                    return;
                }
                prefs.setDevBarFont(optId);
                renderDevBarSection();
            });
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i < devOpts.length - 1) bp.setMarginEnd(px(6));
            devRow.addView(b, bp);
        }
        devBarHost.addView(devRow);

        if (hasCustomFile) {
            LinearLayout manageRow = new LinearLayout(this);
            manageRow.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams mrp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            mrp.topMargin = px(6);

            Button replaceBtn = makeActionButton("Replace Dev Bar Font",
                    t.specialKeyBg, readableAccent(t.accentSecondary, t.specialKeyBg), t.keyBorder);
            replaceBtn.setOnClickListener(v -> launchFontPicker(REQ_PICK_DEVBAR_FONT));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            rlp.setMarginEnd(px(6));
            manageRow.addView(replaceBtn, rlp);

            Button deleteBtn = makeActionButton("✕ Remove",
                    t.specialKeyBg, t.primaryText, t.keyBorder);
            deleteBtn.setContentDescription("Remove custom dev bar font");
            deleteBtn.setOnClickListener(v -> {
                RedlineFonts.deleteDevBarFont(this);
                prefs.setDevBarFontName("");
                if (RedlineFonts.DEVBAR_CUSTOM.equals(prefs.getDevBarFont())) {
                    prefs.setDevBarFont(RedlineFonts.DEVBAR_KEYBOARD);
                }
                Toast.makeText(this, "Dev bar custom font removed.", Toast.LENGTH_SHORT).show();
                renderDevBarSection();
            });
            manageRow.addView(deleteBtn, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            devBarHost.addView(manageRow, mrp);
        }
    }

    // -------------------------------------------------------------------------
    // TAB 3: TYPING & DEV (Smart Typing, Layout, Top Bar, Volume Keys, Snippets)
    // -------------------------------------------------------------------------

    private void buildTypingDevTab(LinearLayout root, RedlineTheme t) {
        toolbarSyncers.clear();

        // Smart Typing
        addSectionHeader(root, "Smart Typing", t);
        LinearLayout smartCard = makeCardContainer(t);
        addToggleRow(smartCard, "Swipe / Glide Typing",
                "Glide across letters with neon trail (auto-spaces & 1-tap ⌫ undo)",
                prefs.isSwipeTypingEnabled(), t, true, prefs::setSwipeTypingEnabled);
        addToggleRow(smartCard, "AI Autocorrect",
                "Auto-fix typos & contractions on Space (1-tap ⌫ reverts original)",
                prefs.isAutoCorrectEnabled(), t, true, prefs::setAutoCorrectEnabled);
        addToggleRow(smartCard, "Word Assumption (Next-Word)",
                "Predict next words after Space & learn your personal phrases",
                prefs.isNextWordEnabled(), t, true, prefs::setNextWordEnabled);
        addToggleRow(smartCard, "Word Suggestion Strip",
                "Show top 3 live completions, fixes & next-word chips",
                prefs.isSuggestionsEnabled(), t, true, prefs::setSuggestionsEnabled);
        addToggleRow(smartCard, "◐ Incognito Always",
                "Learn nothing & skip clipboard history everywhere (auto-on in passwords)",
                prefs.isIncognitoAlways(), t, false, prefs::setIncognitoAlways);
        root.addView(smartCard);

        buildVocabSection(root, t); // ── A5: vocab ──

        // Layout & Shortcuts
        addSectionHeader(root, "Layout & Shortcuts", t);
        LinearLayout layoutCard = makeCardContainer(t);
        addToggleRow(layoutCard, "Dedicated Number Row",
                "Always show 1–0 row above QWERTY",
                prefs.isNumberRowEnabled(), t, true, prefs::setNumberRowEnabled);
        addToggleRow(layoutCard, "Auto Dev Bar in Termux",
                "Auto-show ESC/TAB/CTRL/ALT/Arrows in terminals",
                prefs.isAutoDevTermux(), t, true, prefs::setAutoDevTermux);
        addToggleRow(layoutCard, "Always Show Dev Toolbar",
                "Keep ESC/TAB/CTRL/ALT bar open in every app",
                prefs.isDevBarDefault(), t, true, prefs::setDevBarDefault);
        addToggleRow(layoutCard, "Swipe-Up for Alt Symbol",
                "Short upward flick on any key types its corner symbol",
                prefs.isSwipeUpSymEnabled(), t, true, prefs::setSwipeUpSymEnabled);
        addToggleRow(layoutCard, "Spacebar Cursor Trackpad",
                "Slide thumb on spacebar to scrub cursor left/right",
                prefs.isSpaceCursorEnabled(), t, true, prefs::setSpaceCursorEnabled);
        addToggleRow(layoutCard, "Double-Space Period",
                "Insert '. ' on quick double-space (off in Termux)",
                prefs.isDoubleSpaceDotEnabled(), t, true, prefs::setDoubleSpaceDotEnabled);
        addToggleRow(layoutCard, "Smart Auto-Capitalization",
                "Capitalize sentence starts (off in Termux & passwords)",
                prefs.isAutoCapsEnabled(), t, true, prefs::setAutoCapsEnabled);
        addToggleRow(layoutCard, "Floating Key Preview",
                "Neon-rimmed keycap badge above thumb on tap",
                prefs.isKeyPopupEnabled(), t, false, prefs::setKeyPopupEnabled);
        root.addView(layoutCard);

        // Top Bar Customization
        addSectionHeader(root, "Top Bar", t);
        LinearLayout barCard = makeCardContainer(t);
        toolbarSyncers.add(addChoiceRow(barCard, "Button Style", new String[]{"Outlined", "Pill", "Minimal"},
                prefs.getToolbarStyle(), t, true, prefs::setToolbarStyle)
                .syncer(() -> prefs.getToolbarStyle()));
        toolbarSyncers.add(addChoiceRow(barCard, "Label Font", new String[]{"Keycap font", "Monospace", "Clean sans"},
                prefs.getToolbarFont(), t, true, prefs::setToolbarFont)
                .syncer(() -> prefs.getToolbarFont()));

        RedlineToolbar[] shortcuts = Arrays.stream(RedlineToolbar.values())
                .filter(shortcut -> shortcut != RedlineToolbar.EDITING)
                .toArray(RedlineToolbar[]::new);
        String[] choices = new String[shortcuts.length];
        for (int i = 0; i < shortcuts.length; i++) choices[i] = shortcuts[i].title;

        RedlineToolbar[] slots = prefs.getToolbarSlots();
        String[] positions = {"Left 1", "Left 2", "Right 1", "Right 2", "Right 3"};
        TextView[] slotPills = new TextView[slots.length];
        Runnable syncSlots = () -> {
            RedlineToolbar[] cur = prefs.getToolbarSlots();
            for (int i = 0; i < cur.length && i < slotPills.length; i++) {
                slotPills[i].setText(cur[i].title);
            }
        };
        toolbarSyncers.add(syncSlots);

        for (int i = 0; i < slots.length; i++) {
            final int index = i;
            String posLabel = i < positions.length ? positions[i] : ("Slot " + (i + 1));
            slotPills[i] = addActionRow(barCard, posLabel, slots[i].title, t, true, v -> {
                int selected = Math.max(0, Arrays.asList(shortcuts).indexOf(prefs.getToolbarSlots()[index]));
                showChoices(posLabel, choices, selected, value -> {
                    prefs.setToolbarSlot(index, shortcuts[value]);
                    syncSlots.run();
                });
            });
        }
        addActionRow(barCard, "Restore Top Bar Defaults", "Reset 5 slots", t, false, v -> {
            prefs.resetToolbar();
            for (Runnable r : toolbarSyncers) r.run();
            Toast.makeText(this, "Top bar defaults restored.", Toast.LENGTH_SHORT).show();
        });
        root.addView(barCard);

        // Hardware Volume Keys
        addSectionHeader(root, "Volume Keys", t);
        LinearLayout volCard = makeCardContainer(t);
        addChoiceRow(volCard, "Volume Down", RedlinePrefs.VOLUME_ACTIONS, prefs.getVolDownAction(), t, true,
                prefs::setVolDownAction);
        addChoiceRow(volCard, "Volume Up", RedlinePrefs.VOLUME_ACTIONS, prefs.getVolUpAction(), t, true,
                prefs::setVolUpAction);
        addToggleRow(volCard, "Hold to Repeat",
                "Keep the volume key held to repeat Space / Backspace / cursor",
                prefs.isVolRepeat(), t, true, prefs::setVolRepeat);
        root.addView(volCard);

        // Quick Snippets Manager (Sanitized, capped, deduped!)
        addSectionHeader(root, "Quick Snippets", t);
        LinearLayout snipCard = makeCardContainer(t);

        LinearLayout addRow = new LinearLayout(this);
        addRow.setOrientation(LinearLayout.HORIZONTAL);
        addRow.setGravity(Gravity.CENTER_VERTICAL);
        addRow.setPadding(0, 0, 0, px(10));

        EditText snipInput = new EditText(this);
        snipInput.setHint("Snippet, or ;key text to expand on Space");
        snipInput.setHintTextColor(mutedText(t, t.toolbarBg));
        snipInput.setTextColor(t.primaryText);
        snipInput.setTextSize(13.5f);
        snipInput.setSingleLine(true);
        snipInput.setTypeface(Typeface.MONOSPACE);
        snipInput.setPadding(px(10), px(8), px(10), px(8));
        snipInput.setBackground(makeInputBg(t));
        if (!savedSnipDraft.isEmpty()) {
            snipInput.setText(savedSnipDraft);
            snipInput.setSelection(savedSnipDraft.length());
        }
        this.snipInputEdit = snipInput;
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ip.setMarginEnd(px(8));
        addRow.addView(snipInput, ip);

        Button addBtn = makeActionButton("Add", t.actionKeyBg, t.actionKeyText, t.accentPrimary);
        addBtn.setOnClickListener(v -> handleAddSnippet(snipInput));
        addRow.addView(addBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        snipCard.addView(addRow);

        snippetContainer = new LinearLayout(this);
        snippetContainer.setOrientation(LinearLayout.VERTICAL);
        snipCard.addView(snippetContainer);
        root.addView(snipCard);
        renderSnippets();
        buildMemorySection(root, t); // ── A6: memory ──
    }

    // ── A6: memory ──────────────────────────────────────────────────────────────────────────
    private TextView memoryStatsPill;

    private void refreshMemoryStats() {
        if (memoryStatsPill != null) memoryStatsPill.setText(RedlineMemoryUi.statsLine(this));
    }

    /** MEMORY rows: on/off, stats, browse/delete, expansions, forget, wipe, export/import (SAF). */
    private void buildMemorySection(LinearLayout root, RedlineTheme t) {
        final RedlineMemory mem = RedlineMemory.get(this);
        addSectionHeader(root, "Memory", t);
        LinearLayout card = makeCardContainer(t);
        addToggleRow(card, "Super Memory",
                "Learn your words, names, phrases & habits on this device only (never in passwords/incognito)",
                mem.isEnabled(), t, true, mem::setEnabled);
        memoryStatsPill = addActionRow(card, "Stats", RedlineMemoryUi.statsLine(this), t, true,
                v -> RedlineMemoryUi.showStats(this));
        addActionRow(card, "Learned words", "Browse", t, true, v -> RedlineMemoryUi.showBrowse(this, t));
        addActionRow(card, "Text expansions", "Edit", t, true, v -> RedlineMemoryUi.showSnippets(this, t));
        addActionRow(card, "Forget last hour", "Forget", t, true,
                v -> RedlineMemoryUi.confirmForget(this, 3_600_000L, "last hour", this::refreshMemoryStats));
        addActionRow(card, "Forget last day", "Forget", t, true,
                v -> RedlineMemoryUi.confirmForget(this, 86_400_000L, "last day", this::refreshMemoryStats));
        addActionRow(card, "Export to file", "Export", t, true, v -> RedlineMemoryUi.startExport(this));
        addActionRow(card, "Import from file", "Import", t, true, v -> RedlineMemoryUi.startImport(this));
        addActionRow(card, "Wipe all memory", "Wipe", t, false,
                v -> RedlineMemoryUi.confirmWipe(this, this::refreshMemoryStats));
        root.addView(card);
    }
    // ── end A6 ──────────────────────────────────────────────────────────────────────────────

    private void handleAddSnippet(EditText snipInput) {
        String raw = snipInput.getText() != null ? snipInput.getText().toString() : "";
        String clean = sanitizeSnippetInput(raw);
        if (clean.isEmpty()) {
            Toast.makeText(this, "Enter a non-empty snippet.", Toast.LENGTH_SHORT).show();
            return;
        }
        List<String> list = prefs.getSnippets();
        if (list.contains(clean)) {
            Toast.makeText(this, "Snippet already exists.", Toast.LENGTH_SHORT).show();
            return;
        }
        list.add(0, clean);
        prefs.setSnippets(list);
        snipInput.setText("");
        savedSnipDraft = "";
        renderSnippets();
    }

    private static String sanitizeSnippetInput(String raw) {
        if (raw == null) return "";
        StringBuilder sb = new StringBuilder(Math.min(raw.length(), MAX_SNIPPET_LENGTH));
        for (int i = 0; i < raw.length() && sb.length() < MAX_SNIPPET_LENGTH; i++) {
            char c = raw.charAt(i);
            // Strip ASCII control chars (including \u001F separator & NUL), keep \t and \n
            if (c < 0x20 && c != '\n' && c != '\t') continue;
            if (c == 0x7F) continue;
            sb.append(c);
        }
        String out = sb.toString();
        return out.trim().isEmpty() ? "" : out;
    }

    private void renderSnippets() {
        if (snippetContainer == null) return;
        snippetContainer.removeAllViews();
        RedlineTheme t = chromeTheme();
        List<String> list = prefs.getSnippets();
        if (list.isEmpty()) {
            Button resetBtn = makeActionButton("Restore Default Snippets", t.specialKeyBg, t.primaryText, t.keyBorder);
            resetBtn.setOnClickListener(v -> {
                prefs.resetDefaultSnippets();
                renderSnippets();
            });
            snippetContainer.addView(resetBtn, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return;
        }
        for (int i = 0; i < list.size(); i++) {
            final int idx = i;
            String s = list.get(i);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(px(10), px(4), px(4), px(4));
            row.setBackground(makeCardBg(t.deckBg, t.keyBorder, 4));

            TextView tv = new TextView(this);
            tv.setText(s.replace("\n", "↵"));
            tv.setTextColor(t.primaryText);
            tv.setTextSize(13f);
            tv.setTypeface(Typeface.MONOSPACE);
            row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            Button del = makeActionButton("✕", t.specialKeyBg, t.primaryText, t.keyBorder);
            del.setContentDescription("Remove snippet: " + s);
            del.setOnClickListener(v -> {
                List<String> updated = prefs.getSnippets();
                if (idx >= 0 && idx < updated.size()) {
                    updated.remove(idx);
                    prefs.setSnippets(updated);
                    renderSnippets();
                }
            });
            LinearLayout.LayoutParams delParams = new LinearLayout.LayoutParams(px(44), ViewGroup.LayoutParams.WRAP_CONTENT);
            delParams.setMarginStart(px(6));
            row.addView(del, delParams);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = px(5);
            snippetContainer.addView(row, lp);
        }
    }

    // ── A5: vocab ── Vocabulary & Blocked Words (offensive filter toggle + user blocklist editor)
    private LinearLayout blockedContainer;

    private void buildVocabSection(LinearLayout root, RedlineTheme t) {
        addSectionHeader(root, "Vocabulary & Blocked Words", t);
        LinearLayout card = makeCardContainer(t);
        addToggleRow(card, "Filter Offensive Words",
                "Never suggest, autocorrect to, swipe or learn slurs & explicit words (built-in list)",
                prefs.isOffensiveFilterEnabled(), t, true, prefs::setOffensiveFilterEnabled);

        LinearLayout addRow = new LinearLayout(this);
        addRow.setOrientation(LinearLayout.HORIZONTAL);
        addRow.setGravity(Gravity.CENTER_VERTICAL);
        addRow.setPadding(0, px(8), 0, px(10));

        EditText input = new EditText(this);
        input.setHint("Word to block (end with * to block a whole stem)");
        input.setHintTextColor(mutedText(t, t.toolbarBg));
        input.setTextColor(t.primaryText);
        input.setTextSize(13.5f);
        input.setSingleLine(true);
        input.setPadding(px(10), px(8), px(10), px(8));
        input.setBackground(makeInputBg(t));
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ip.setMarginEnd(px(8));
        addRow.addView(input, ip);

        Button addBtn = makeActionButton("Block", t.actionKeyBg, t.actionKeyText, t.accentPrimary);
        addBtn.setOnClickListener(v -> {
            String raw = input.getText() != null ? input.getText().toString() : "";
            List<String> list = prefs.getBlockedWords();
            int added = 0;
            boolean invalid = false;
            // Accept several words at once: "word1, word2 word3"
            for (String part : raw.split("[,\\s]+")) {
                if (part.isEmpty()) continue;
                String n = RedlinePrefs.normalizeBlockedWord(part);
                if (n.isEmpty()) {
                    invalid = true;
                } else if (!list.contains(n)) {
                    list.add(n);
                    added++;
                }
            }
            if (added == 0) {
                Toast.makeText(this, invalid ? "Use letters only (optionally ending in *)."
                        : "Enter a word that isn't blocked yet.", Toast.LENGTH_SHORT).show();
                return;
            }
            prefs.setBlockedWords(list);
            input.setText("");
            renderBlockedWords();
        });
        addRow.addView(addBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(addRow);

        blockedContainer = new LinearLayout(this);
        blockedContainer.setOrientation(LinearLayout.VERTICAL);
        card.addView(blockedContainer);
        root.addView(card);
        renderBlockedWords();
    }

    private void renderBlockedWords() {
        if (blockedContainer == null) return;
        blockedContainer.removeAllViews();
        RedlineTheme t = chromeTheme();
        List<String> list = prefs.getBlockedWords();
        if (list.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("No blocked words yet. Blocked words are never suggested, autocorrected to or learned.");
            empty.setTextColor(mutedText(t, t.toolbarBg));
            empty.setTextSize(12.5f);
            empty.setPadding(px(4), px(2), px(4), px(6));
            blockedContainer.addView(empty);
            return;
        }
        for (String w : list) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(px(10), px(4), px(4), px(4));
            row.setBackground(makeCardBg(t.deckBg, t.keyBorder, 4));

            TextView tv = new TextView(this);
            tv.setText(w);
            tv.setTextColor(t.primaryText);
            tv.setTextSize(13f);
            row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            Button del = makeActionButton("✕", t.specialKeyBg, t.primaryText, t.keyBorder);
            del.setContentDescription("Unblock word: " + w);
            del.setOnClickListener(v -> {
                List<String> updated = prefs.getBlockedWords();
                if (updated.remove(w)) {
                    prefs.setBlockedWords(updated);
                    renderBlockedWords();
                }
            });
            LinearLayout.LayoutParams delParams = new LinearLayout.LayoutParams(px(44), ViewGroup.LayoutParams.WRAP_CONTENT);
            delParams.setMarginStart(px(6));
            row.addView(del, delParams);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = px(5);
            blockedContainer.addView(row, lp);
        }
    }
    // ── end A5: vocab ──

    // -------------------------------------------------------------------------
    // Maintenance Actions (Clear Learned Dictionary / Reset All Settings)
    // -------------------------------------------------------------------------

    private void confirmClearLearnedDictionary() {
        new AlertDialog.Builder(this, R.style.RedlineAlertDialogTheme)
                .setTitle(R.string.dialog_clear_dict_title)
                .setMessage(R.string.dialog_clear_dict_msg)
                .setPositiveButton("Clear", (d, w) -> {
                    final Context appCtx = getApplicationContext();
                    // live IME clears its in-memory copy too, else it re-saves the deleted words
                    RedlineMemory.get(appCtx).notifyEngineClear();
                    if (bgExecutor != null && !bgExecutor.isShutdown()) {
                        bgExecutor.execute(() -> {
                            try {
                                File filesDir = appCtx.getFilesDir();
                                if (filesDir != null) {
                                    File dict = new File(filesDir, USER_DICT_FILENAME);
                                    if (dict.exists()) dict.delete();
                                    File tmp = new File(filesDir, USER_DICT_FILENAME + ".tmp");
                                    if (tmp.exists()) tmp.delete();
                                }
                            } catch (Throwable ignored) {}
                            runOnUiThread(() -> {
                                if (!isFinishing() && !isDestroyed()) {
                                    Toast.makeText(this, R.string.toast_dict_cleared, Toast.LENGTH_SHORT).show();
                                }
                            });
                        });
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void confirmResetAllSettings() {
        new AlertDialog.Builder(this, R.style.RedlineAlertDialogTheme)
                .setTitle(R.string.dialog_reset_all_title)
                .setMessage(R.string.dialog_reset_all_msg)
                .setPositiveButton("Reset All", (d, w) -> {
                    prefs.resetAll();
                    RedlineFonts.deleteCustomFont(this);
                    RedlineFonts.deleteDevBarFont(this);
                    activePresetChip = -1;
                    savedSnipDraft = "";
                    onThemeChangedInPlace();
                    Toast.makeText(this, R.string.toast_all_reset, Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    // -------------------------------------------------------------------------
    // Lazy Sound Preview
    // -------------------------------------------------------------------------

    private void playSoundPreview() {
        if (soundPreview == null) {
            soundPreview = new RedlineSoundEngine(this);
        }
        soundPreview.setProfile(prefs.getSoundProfile());
        soundPreview.setVolume(prefs.getSoundVolume() / 100f);
        soundPreview.playKey(0);
    }

    // -------------------------------------------------------------------------
    // IME & Mic Live Status Sync
    // -------------------------------------------------------------------------

    private void updateMicButton() {
        if (micBtn == null) return;
        RedlineTheme t = chromeTheme();
        boolean granted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        if (granted) {
            micBtn.setText(R.string.action_mic_ready);
            micBtn.setTextColor(READY_TEXT);
            micBtn.setBackground(makeInteractiveBg(0xFF10231C, 0xFF345F4E, READY_TEXT, 5));
        } else {
            micBtn.setText(R.string.action_grant_mic);
            micBtn.setTextColor(readableAccent(t.accentSecondary, t.specialKeyBg));
            micBtn.setBackground(makeInteractiveBg(t.specialKeyBg, t.keyBorder, t.accentSecondary, 5));
        }
    }

    private boolean isImeEnabled() {
        try {
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                List<InputMethodInfo> list = imm.getEnabledInputMethodList();
                if (list != null) {
                    String pkg = getPackageName();
                    String svc = RedlineImeService.class.getName();
                    for (InputMethodInfo info : list) {
                        if (info != null && pkg.equals(info.getPackageName())
                                && (info.getServiceName() == null || svc.equals(info.getServiceName()))) {
                            return true;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private boolean isImeSelected() {
        try {
            String def = Settings.Secure.getString(getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
            if (def == null || def.isEmpty()) return false;
            ComponentName cn = ComponentName.unflattenFromString(def);
            if (cn != null) {
                return getPackageName().equals(cn.getPackageName())
                        && RedlineImeService.class.getName().equals(cn.getClassName());
            }
            return def.startsWith(getPackageName() + "/");
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void updateImeStatus() {
        boolean enabled = isImeEnabled();
        boolean selected = isImeSelected();
        boolean micReady = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;

        if (statusBadge != null) {
            if (selected) {
                statusBadge.setText(R.string.status_active);
                statusBadge.setTextColor(READY_TEXT);
                statusBadge.setBackground(makeCardBg(0xFF10231C, 0xFF345F4E, 14));
            } else if (enabled) {
                statusBadge.setText(R.string.status_enabled);
                statusBadge.setTextColor(0xFFFFC378);
                statusBadge.setBackground(makeCardBg(0xFF241B12, 0xFF6D4B28, 14));
            } else {
                statusBadge.setText(R.string.status_setup_required);
                statusBadge.setTextColor(0xFFFFA1AA);
                statusBadge.setBackground(makeCardBg(0xFF28171C, 0xFF733543, 14));
            }
        }

        // Smart auto-collapsing wizard: collapses smoothly once Redline is active unless user toggled it open
        if (setupWizardCard != null && setupCollapsedBanner != null) {
            boolean showWizard = !selected || setupForcedOpen;
            setupWizardCard.setVisibility(showWizard ? View.VISIBLE : View.GONE);
            setupCollapsedBanner.setVisibility(showWizard ? View.GONE : View.VISIBLE);
        }

        RedlineTheme t = chromeTheme();
        styleWizardChip(step1Badge, enabled, !enabled, t);
        styleWizardChip(step2Badge, selected, enabled && !selected, t);
        styleWizardChip(step3Badge, selected && micReady, selected && !micReady, t);
    }

    private void styleWizardChip(TextView chip, boolean done, boolean current, RedlineTheme t) {
        if (chip == null) return;
        if (done) {
            chip.setTextColor(READY_TEXT);
            chip.setBackground(makeCardBg(0xFF10231C, 0xFF345F4E, 4));
        } else if (current) {
            chip.setTextColor(readableAccent(t.accentPrimary, t.specialKeyBg));
            chip.setBackground(makeCardBg(t.specialKeyBg, t.accentPrimary, 4));
        } else {
            chip.setTextColor(mutedText(t, t.specialKeyBg));
            chip.setBackground(makeCardBg(t.specialKeyBg, t.keyBorder, 4));
        }
    }

    // -------------------------------------------------------------------------
    // Anti-UI-Slop Two-Column Row Builders (Choice, Color, Action, Slider, Toggle)
    // -------------------------------------------------------------------------

    private interface IntConsumer { void accept(int v); }
    private interface IntSupplier { int get(); }
    private interface BoolConsumer { void accept(boolean v); }
    private interface BoolSupplier { boolean get(); }

    private static final class ChoiceRowHandle {
        private final TextView valuePill;
        private final String[] choices;
        private final int[] selection;
        private final StudioUi.Segmented segmented;

        ChoiceRowHandle(TextView valuePill, String[] choices, int[] selection) {
            this(valuePill, choices, selection, null);
        }

        ChoiceRowHandle(TextView valuePill, String[] choices, int[] selection, StudioUi.Segmented segmented) {
            this.valuePill = valuePill;
            this.choices = choices;
            this.selection = selection;
            this.segmented = segmented;
        }

        Runnable syncer(IntSupplier supplier) {
            return () -> {
                int clamped = clamp(supplier.get(), 0, choices.length - 1);
                selection[0] = clamped;
                valuePill.setText(choices[clamped]);
                if (segmented != null) segmented.select(clamped, true);
            };
        }
    }

    /** 2–4 short options render as an inline segmented picker; longer lists open a dialog. */
    private static boolean fitsSegmented(String[] choices) {
        if (choices.length < 2 || choices.length > 4) return false;
        int total = 0;
        for (String s : choices) {
            if (s == null || s.length() > 12) return false;
            total += s.length();
        }
        return total <= 34;
    }

    private ChoiceRowHandle addChoiceRow(LinearLayout parent, String label, String[] choices, int current,
                                         RedlineTheme t, boolean dividerAfter, IntConsumer change) {
        final String[] safeChoices = (choices != null && choices.length > 0) ? choices : new String[]{"Default"};
        int clamped = clamp(current, 0, safeChoices.length - 1);
        int[] selection = {clamped};
        final SectionInfo sec = sectionFor(parent);

        if (fitsSegmented(safeChoices)) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(px(4), px(12), px(4), px(12));
            row.addView(makeRowLabel(label, t));
            // Detached pill keeps ChoiceRowHandle's text API alive for existing syncers.
            TextView valuePill = makeValuePill(safeChoices[clamped], t);
            StudioUi.Segmented seg = new StudioUi.Segmented(this, dp, label, safeChoices, clamped, index -> {
                int safeIdx = clamp(index, 0, safeChoices.length - 1);
                selection[0] = safeIdx;
                valuePill.setText(safeChoices[safeIdx]);
                commitAttributed(sec, () -> change.accept(safeIdx));
            });
            LinearLayout.LayoutParams segLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            segLp.topMargin = px(8);
            row.addView(seg, segLp);
            parent.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            registerRow(sec, row, label + " " + TextUtils.join(" ", safeChoices));
            if (dividerAfter) addDivider(parent, t);
            return new ChoiceRowHandle(valuePill, safeChoices, selection, seg);
        }

        LinearLayout row = makeTwoColumnRow(t);
        TextView titleTv = makeRowLabel(label, t);
        row.addView(titleTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView valuePill = makeValuePill(safeChoices[clamped], t);
        row.addView(valuePill);
        row.addView(makeChevron(t));
        row.setContentDescription(label + ", " + safeChoices[clamped] + ". Double-tap to change.");

        row.setOnClickListener(v -> showChoices(label, safeChoices, selection[0], index -> {
            int safeIdx = clamp(index, 0, safeChoices.length - 1);
            selection[0] = safeIdx;
            valuePill.setText(safeChoices[safeIdx]);
            row.setContentDescription(label + ", " + safeChoices[safeIdx] + ". Double-tap to change.");
            commitAttributed(sec, () -> change.accept(safeIdx));
        }));

        parent.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        registerRow(sec, row, label + " " + TextUtils.join(" ", safeChoices));
        if (dividerAfter) addDivider(parent, t);
        return new ChoiceRowHandle(valuePill, safeChoices, selection);
    }

    /** Colour row: label + current name, then an inline swatch grid (48dp targets, glowing selection ring). */
    private Runnable addColorRow(LinearLayout parent, int slot, RedlineTheme t, boolean dividerAfter) {
        String label = RedlinePrefs.SKIN_COLOR_SLOTS[slot];
        int[] sel = {findSwatchIndex(prefs.getSkinColor(slot))};
        final SectionInfo sec = sectionFor(parent);
        int swatchCount = Math.min(KeySkin.SWATCHES.length, KeySkin.SWATCH_NAMES.length);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(px(4), px(12), px(4), px(8));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(makeRowLabel(label, t), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView valuePill = makeValuePill("", t);
        top.addView(valuePill);
        row.addView(top);

        HorizontalScrollView strip = new HorizontalScrollView(this);
        strip.setHorizontalScrollBarEnabled(false);
        strip.setClipToPadding(false);
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.HORIZONTAL);
        grid.setPadding(0, px(8), 0, 0);
        final View[] cells = new View[swatchCount];

        Runnable syncVisual = () -> {
            int idx = clamp(findSwatchIndex(prefs.getSkinColor(slot)), 0, swatchCount - 1);
            sel[0] = idx;
            valuePill.setText(KeySkin.SWATCH_NAMES[idx]);
            for (int i = 0; i < swatchCount; i++) {
                if (cells[i] == null) continue;
                boolean on = i == idx;
                int col = KeySkin.SWATCHES[i];
                GradientDrawable d = new GradientDrawable();
                d.setShape(GradientDrawable.OVAL);
                d.setColor(col == 0 ? StudioUi.SURFACE_HI : col);
                if (on) {
                    d.setStroke(px(3), StudioUi.CRIMSON_HI);
                } else if (col == 0) {
                    d.setStroke(Math.max(1, px(1)), StudioUi.MUTED, px(3), px(3));
                } else {
                    d.setStroke(Math.max(1, px(1)), RedlineTheme.withAlpha(StudioUi.PINK, 110));
                }
                cells[i].setBackground(d);
                cells[i].setScaleX(on ? 1.12f : 1f);
                cells[i].setScaleY(on ? 1.12f : 1f);
                cells[i].setContentDescription(label + ": " + KeySkin.SWATCH_NAMES[i] + (on ? ", selected" : ""));
                cells[i].setSelected(on);
            }
        };

        for (int i = 0; i < swatchCount; i++) {
            final int idx = i;
            View cell = new View(this);
            cell.setFocusable(true);
            cell.setClickable(true);
            cell.setOnClickListener(v -> {
                prefsSetSkinColorAttributed(sec, slot, KeySkin.SWATCHES[idx]);
                syncVisual.run();
                v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
            });
            StudioUi.attachPress(cell, 0.88f);
            // 34dp disc inside a 48dp touch cell
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(34), px(34));
            lp.setMargins(px(7), px(7), px(7), px(7));
            grid.addView(cell, lp);
            cells[i] = cell;
        }
        strip.addView(grid);
        row.addView(strip);
        syncVisual.run();
        strip.post(() -> {
            View c = cells[clamp(sel[0], 0, swatchCount - 1)];
            if (c != null) strip.scrollTo(Math.max(0, c.getLeft() - px(48)), 0);
        });

        parent.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        registerRow(sec, row, label + " colour color");
        if (dividerAfter) addDivider(parent, t);
        return syncVisual;
    }

    private void prefsSetSkinColorAttributed(SectionInfo sec, int slot, int color) {
        commitAttributed(sec, () -> prefs.setSkinColor(slot, color));
    }

    private static int findSwatchIndex(int storedColor) {
        for (int i = 0; i < KeySkin.SWATCHES.length; i++) {
            if (KeySkin.SWATCHES[i] == storedColor) return i;
        }
        return 0;
    }

    private TextView addActionRow(LinearLayout parent, String label, String pillText,
                                  RedlineTheme t, boolean dividerAfter, View.OnClickListener onClick) {
        LinearLayout row = makeTwoColumnRow(t);
        TextView titleTv = makeRowLabel(label, t);
        row.addView(titleTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView valuePill = makeValuePill(pillText, t);
        row.addView(valuePill);
        row.addView(makeChevron(t));
        row.setOnClickListener(onClick);

        parent.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        registerRow(sectionFor(parent), row, label + " " + pillText);
        if (dividerAfter) addDivider(parent, t);
        return valuePill;
    }

    /**
     * Slider row: custom neon slider (thick track, glowing thumb, live value bubble). Updates the value
     * pill during drag and commits on release (with optional throttled live preview for KeySkinPreview).
     */
    private Runnable addSliderRow(LinearLayout parent, String label, int current, int min, int max,
                                  String unit, RedlineTheme t, boolean livePreviewDrag,
                                  IntConsumer onCommit, IntSupplier externalGetter) {
        int clamped = clamp(current, min, max);
        final SectionInfo sec = sectionFor(parent);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(px(4), px(12), px(4), px(4));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView tv = makeRowLabel(label, t);
        top.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView valTv = makeValuePill(clamped + unit, t);
        valTv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        top.addView(valTv);
        row.addView(top);

        StudioUi.NeonSlider bar = new StudioUi.NeonSlider(this, dp);
        bar.setValueFormat(min, unit);
        bar.setContentDescription(label);
        bar.setMax(max - min);
        bar.setProgress(clamped - min);
        final boolean ticks = (max - min) <= 40;

        final long[] lastDragWriteMs = {0L};
        final boolean[] programmatic = {false};
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int v = min + progress;
                valTv.setText(v + unit);
                if (Build.VERSION.SDK_INT >= 30) seekBar.setStateDescription(v + unit);
                if (fromUser && ticks) {
                    seekBar.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
                }
                if (fromUser && !programmatic[0] && livePreviewDrag) {
                    long now = SystemClock.uptimeMillis();
                    if (now - lastDragWriteMs[0] >= DRAG_PREVIEW_THROTTLE_MS) {
                        lastDragWriteMs[0] = now;
                        commitAttributed(sec, () -> onCommit.accept(v));
                    }
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {}

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                int v = min + seekBar.getProgress();
                valTv.setText(v + unit);
                commitAttributed(sec, () -> onCommit.accept(v));
            }
        });
        // Keyboard / TalkBack adjustments don't fire start/stop tracking: commit them on key-up.
        bar.setOnKeyListener((v, keyCode, event) -> {
            if (event.getAction() == android.view.KeyEvent.ACTION_UP) {
                commitAttributed(sec, () -> onCommit.accept(min + bar.getProgress()));
            }
            return false;
        });
        row.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        parent.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        registerRow(sec, row, label);

        return () -> {
            if (externalGetter == null) return;
            int updated = clamp(externalGetter.get(), min, max);
            programmatic[0] = true;
            bar.setProgress(updated - min);
            valTv.setText(updated + unit);
            programmatic[0] = false;
        };
    }

    private void addToggleRow(LinearLayout parent, String title, String subtitle, boolean checked,
                              RedlineTheme t, boolean dividerAfter, BoolConsumer onChange) {
        addToggleRow(parent, title, subtitle, checked, t, dividerAfter, onChange, null);
    }

    private Runnable addToggleRow(LinearLayout parent, String title, String subtitle, boolean checked,
                                  RedlineTheme t, boolean dividerAfter, BoolConsumer onChange,
                                  BoolSupplier externalGetter) {
        final SectionInfo sec = sectionFor(parent);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(px(56));
        row.setPadding(px(4), px(10), px(0), px(10));
        row.setBackground(makeRowRipple(t));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView tv = makeRowLabel(title, t);
        texts.addView(tv);

        TextView sub = new TextView(this);
        sub.setText(subtitle);
        sub.setTextColor(StudioUi.MUTED);
        sub.setTextSize(12.5f);
        sub.setLineSpacing(0f, 1.1f);
        sub.setPadding(0, px(2), 0, 0);
        if (subtitle != null && !subtitle.isEmpty()) texts.addView(sub);

        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textParams.setMarginEnd(px(8));
        row.addView(texts, textParams);

        StudioUi.SpringToggle sw = new StudioUi.SpringToggle(this, dp);
        sw.setChecked(checked);
        sw.setContentDescription(title);
        final boolean[] programmatic = {false};
        sw.setOnCheckedChangeListener((btn, isChecked) -> {
            if (!programmatic[0]) commitAttributed(sec, () -> onChange.accept(isChecked));
        });
        row.addView(sw);

        row.setOnClickListener(v -> sw.toggle());
        StudioUi.attachPress(row, 0.985f);
        parent.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        registerRow(sec, row, title + " " + (subtitle == null ? "" : subtitle));
        if (dividerAfter) addDivider(parent, t);

        return () -> {
            if (externalGetter == null) return;
            programmatic[0] = true;
            sw.setChecked(externalGetter.get());
            programmatic[0] = false;
        };
    }

    private void showChoices(String title, String[] options, int current, IntConsumer chosen) {
        int safeCurrent = (options != null && options.length > 0)
                ? clamp(current, -1, options.length - 1) : -1;
        new AlertDialog.Builder(this, R.style.RedlineAlertDialogTheme)
                .setTitle(title)
                .setSingleChoiceItems(options, safeCurrent, (dialog, index) -> {
                    dialog.dismiss();
                    chosen.accept(index);
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    // -------------------------------------------------------------------------
    // UI Primitives & Drawables
    // -------------------------------------------------------------------------

    private LinearLayout makeTwoColumnRow(RedlineTheme t) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(px(56));
        row.setPadding(px(4), px(12), px(2), px(12));
        row.setBackground(makeRowRipple(t));
        row.setFocusable(true);
        StudioUi.attachPress(row, 0.985f);
        return row;
    }

    private TextView makeRowLabel(String label, RedlineTheme t) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(StudioUi.PINK);
        tv.setTextSize(15f);
        tv.setTypeface(UI_MEDIUM);
        return tv;
    }

    private TextView makeValuePill(String text, RedlineTheme t) {
        TextView pill = new TextView(this);
        pill.setText(text);
        pill.setTextColor(StudioUi.VIOLET);
        pill.setTextSize(12f);
        pill.setTypeface(MONO_BOLD);
        pill.setSingleLine(true);
        pill.setEllipsize(TextUtils.TruncateAt.END);
        pill.setMaxWidth(px(160));
        pill.setPadding(px(10), px(5), px(10), px(5));
        pill.setBackground(StudioUi.pill(StudioUi.OBSIDIAN, RedlineTheme.withAlpha(StudioUi.VIOLET, 90), px(8), dp));
        return pill;
    }

    private TextView makeChevron(RedlineTheme t) {
        TextView ch = new TextView(this);
        ch.setText("›");
        ch.setTextColor(StudioUi.CRIMSON);
        ch.setTextSize(20f);
        ch.setTypeface(MONO_BOLD);
        ch.setPadding(px(8), 0, px(2), 0);
        ch.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return ch;
    }

    private void addDivider(LinearLayout parent, RedlineTheme t) {
        View d = new View(this);
        d.setBackgroundColor(RedlineTheme.withAlpha(StudioUi.CRIMSON, 38));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, px(1)));
        lp.setMarginStart(px(4));
        lp.setMarginEnd(px(4));
        parent.addView(d, lp);
        dividerViews.add(d);
    }

    private void addSectionHeader(LinearLayout parent, String text, RedlineTheme t) {
        addSectionHeader(parent, text, t, null);
    }

    /**
     * Bold section header: crimson index, tracked caps title, hairline rule and a "reset section" button.
     * Every row added after this header (via the row helpers) is searchable and its preference keys are
     * tracked so the reset button restores exactly what the user changed here.
     */
    private void addSectionHeader(LinearLayout parent, String text, RedlineTheme t, Runnable extraReset) {
        SectionInfo sec = new SectionInfo(text, extraReset);
        currentSection = sec;
        if (buildingTab >= 0 && buildingTab < TAB_COUNT) tabSections.get(buildingTab).add(sec);
        int index = (buildingTab >= 0 && buildingTab < TAB_COUNT) ? tabSections.get(buildingTab).size() : 1;

        LinearLayout heading = new LinearLayout(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        heading.setPadding(px(2), px(24), 0, px(8));

        TextView num = new TextView(this);
        num.setText(String.format(Locale.US, "%02d", index));
        num.setTextColor(StudioUi.CRIMSON);
        num.setTextSize(12f);
        num.setTypeface(MONO_BOLD);
        num.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams numLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        numLp.setMarginEnd(px(8));
        heading.addView(num, numLp);

        TextView tv = new TextView(this);
        tv.setText(text.toUpperCase(Locale.US));
        tv.setContentDescription(text);
        tv.setTextColor(StudioUi.PINK);
        tv.setTextSize(13.5f);
        tv.setLetterSpacing(0.12f);
        tv.setTypeface(Typeface.create("sans-serif-black", Typeface.NORMAL));
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        if (Build.VERSION.SDK_INT >= 28) tv.setAccessibilityHeading(true);
        heading.addView(tv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        View rule = new View(this);
        rule.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{RedlineTheme.withAlpha(StudioUi.CRIMSON, 150), RedlineTheme.withAlpha(StudioUi.CRIMSON, 0)}));
        LinearLayout.LayoutParams ruleLp = new LinearLayout.LayoutParams(0, Math.max(1, px(1)), 1f);
        ruleLp.setMarginStart(px(12));
        ruleLp.setMarginEnd(px(8));
        heading.addView(rule, ruleLp);

        TextView reset = new TextView(this);
        reset.setText("↺ RESET");
        reset.setTextColor(StudioUi.MUTED);
        reset.setTextSize(11f);
        reset.setTypeface(MONO_BOLD);
        reset.setGravity(Gravity.CENTER);
        reset.setMinHeight(px(48));
        reset.setMinWidth(px(48));
        reset.setPadding(px(10), 0, px(10), 0);
        reset.setContentDescription("Reset " + text + " section to defaults");
        reset.setBackground(makeInteractiveBg(StudioUi.OBSIDIAN, RedlineTheme.withAlpha(StudioUi.CRIMSON, 70),
                StudioUi.CRIMSON, 12));
        reset.setOnClickListener(v -> confirmResetSection(sec));
        StudioUi.attachPress(reset, 0.92f);
        heading.addView(reset, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        sec.header = heading;
        parent.addView(heading);
    }

    private LinearLayout makeCardContainer(RedlineTheme t) {
        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL);
        int in = Math.round(StudioUi.GlowCard.inset(dp));
        ll.setPadding(px(14) + in, px(6) + in, px(14) + in, px(6) + in);
        ll.setBackground(new StudioUi.GlowCard(dp, StudioUi.SURFACE, StudioUi.HAIRLINE, StudioUi.CRIMSON, false));
        if (currentSection != null) {
            currentSection.cards.add(ll);
            cardSections.put(ll, currentSection);
        }
        return ll;
    }

    private Button makeActionButton(String label, int bg, int fg, int stroke) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextColor(RedlineTheme.ensureContrast(fg, bg, 4.5));
        b.setTextSize(13.5f);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        b.setLetterSpacing(0.03f);
        b.setStateListAnimator(null);
        b.setMinHeight(px(48));
        b.setMinimumWidth(px(48));
        b.setPadding(px(16), px(12), px(16), px(12));
        b.setBackground(makeInteractiveBg(bg, stroke, fg, 12));
        b.setAllCaps(false);
        StudioUi.attachPress(b, 0.95f);
        return b;
    }

    private TextView activeTag(RedlineTheme theme) {
        TextView tag = new TextView(this);
        tag.setText("● ACTIVE");
        tag.setTextColor(StudioUi.PINK);
        tag.setTextSize(10.5f);
        tag.setTypeface(MONO_BOLD);
        tag.setLetterSpacing(0.08f);
        tag.setPadding(px(9), px(5), px(9), px(5));
        tag.setBackground(StudioUi.pill(StudioUi.CRIMSON_DEEP, StudioUi.CRIMSON_HI, px(10), dp));
        return tag;
    }

    // -------------------------------------------------------------------------
    // Section registry: search filter, per-section reset, live-preview attribution
    // -------------------------------------------------------------------------

    private static final class SectionInfo {
        final String title;
        final Runnable extraReset;
        View header;
        final List<View> cards = new ArrayList<>();
        final List<View> rows = new ArrayList<>();
        final List<String> rowText = new ArrayList<>();

        SectionInfo(String title, Runnable extraReset) {
            this.title = title;
            this.extraReset = extraReset;
        }
    }

    private SectionInfo sectionFor(View parent) {
        SectionInfo s = cardSections.get(parent);
        return s != null ? s : currentSection;
    }

    private void registerRow(SectionInfo sec, View row, String text) {
        if (sec == null) return;
        sec.rows.add(row);
        sec.rowText.add(text == null ? "" : text.toLowerCase(Locale.US));
    }

    /** Runs a setting change, attributing any preference keys it writes to the section; refreshes the hero preview. */
    private void commitAttributed(SectionInfo sec, Runnable change) {
        attributingSection = sec;
        try {
            change.run();
        } finally {
            attributingSection = null;
            lastAttributedSection = sec;
            lastAttributedMs = SystemClock.uptimeMillis();
        }
        schedulePreviewRefresh();
    }

    private final Runnable previewRefreshRunnable = () -> {
        if (isFinishing() || isDestroyed()) return;
        refreshPreviewAndChip();
    };

    private void schedulePreviewRefresh() {
        if (rootShell == null) return;
        rootShell.removeCallbacks(previewRefreshRunnable);
        rootShell.postDelayed(previewRefreshRunnable, 24L);
    }

    private final android.content.SharedPreferences.OnSharedPreferenceChangeListener studioPrefListener =
            (sp, key) -> {
                if (key == null) return;
                SectionInfo s = attributingSection;
                if (s == null && SystemClock.uptimeMillis() - lastAttributedMs < 400L) s = lastAttributedSection;
                if (s == null || studioUiPrefs == null) return;
                String k = "sec_" + s.title;
                java.util.Set<String> cur = new java.util.HashSet<>(
                        studioUiPrefs.getStringSet(k, java.util.Collections.<String>emptySet()));
                if (cur.add(key)) studioUiPrefs.edit().putStringSet(k, cur).apply();
            };

    private void confirmResetSection(SectionInfo sec) {
        java.util.Set<String> stored = studioUiPrefs != null
                ? studioUiPrefs.getStringSet("sec_" + sec.title, null) : null;
        final List<String> keys = stored != null ? new ArrayList<>(stored) : new ArrayList<>();
        if (keys.isEmpty() && sec.extraReset == null) {
            Toast.makeText(this, sec.title + " is already at its defaults.", Toast.LENGTH_SHORT).show();
            return;
        }
        String msg = keys.isEmpty()
                ? "Restore this section to its defaults?"
                : "Restore the " + keys.size() + (keys.size() == 1 ? " setting" : " settings")
                        + " you changed here to defaults?";
        new AlertDialog.Builder(this, R.style.RedlineAlertDialogTheme)
                .setTitle("Reset " + sec.title)
                .setMessage(msg)
                .setPositiveButton("Reset", (d, w) -> {
                    prefs.resetKeys(keys);
                    if (studioUiPrefs != null) studioUiPrefs.edit().remove("sec_" + sec.title).apply();
                    if (sec.extraReset != null) sec.extraReset.run();
                    onThemeChangedInPlace();
                    Toast.makeText(this, sec.title + " reset.", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void hideForSearch(View v) {
        if (v == null) return;
        if (!searchSavedVis.containsKey(v)) searchSavedVis.put(v, v.getVisibility());
        v.setVisibility(View.GONE);
    }

    private void showForSearch(View v) {
        if (v == null) return;
        if (!searchSavedVis.containsKey(v)) searchSavedVis.put(v, v.getVisibility());
        v.setVisibility(View.VISIBLE);
    }

    /** Filters every tab's sections/rows by query; an empty query restores the normal single-tab view. */
    private void applySearch(String raw) {
        String q = raw == null ? "" : raw.trim().toLowerCase(Locale.US);
        if (q.isEmpty()) {
            if (!searchActive) return;
            searchActive = false;
            for (java.util.Map.Entry<View, Integer> e : searchSavedVis.entrySet()) {
                e.getKey().setVisibility(e.getValue());
            }
            searchSavedVis.clear();
            if (searchEmptyView != null) searchEmptyView.setVisibility(View.GONE);
            if (tabStrip != null) tabStrip.setDimmed(false);
            selectTab(activeTab, false);
            return;
        }
        if (!searchActive && contentScroll != null) tabScrollY[activeTab] = contentScroll.getScrollY();
        searchActive = true;
        if (tabStrip != null) tabStrip.setDimmed(true);
        int hits = 0;
        for (int i = 0; i < TAB_COUNT; i++) {
            if (!tabBuilt[i] || tabDirty[i]) {
                int saveBuilding = buildingTab;
                populateTab(i);
                buildingTab = saveBuilding;
                tabBuilt[i] = true;
                tabDirty[i] = false;
            }
            LinearLayout page = tabContainers[i];
            showForSearch(page);
            for (int c = 0; c < page.getChildCount(); c++) hideForSearch(page.getChildAt(c));
            for (SectionInfo s : tabSections.get(i)) {
                boolean headerHit = s.title.toLowerCase(Locale.US).contains(q);
                boolean any = false;
                for (int r = 0; r < s.rows.size(); r++) {
                    boolean hit = headerHit || s.rowText.get(r).contains(q);
                    if (hit) {
                        showForSearch(s.rows.get(r));
                        any = true;
                        hits++;
                    } else {
                        hideForSearch(s.rows.get(r));
                    }
                }
                if (headerHit && s.rows.isEmpty()) {
                    any = true;
                    hits++;
                }
                if (any) {
                    showForSearch(s.header);
                    for (View card : s.cards) {
                        showForSearch(card);
                        if (card instanceof ViewGroup && !headerHit) {
                            ViewGroup g = (ViewGroup) card;
                            for (int k = 0; k < g.getChildCount(); k++) {
                                View ch = g.getChildAt(k);
                                if (dividerViews.contains(ch)) hideForSearch(ch);
                            }
                        }
                    }
                }
            }
        }
        if (searchEmptyView != null) {
            searchEmptyView.setText("No settings match “" + raw.trim() + "”");
            searchEmptyView.setVisibility(hits == 0 ? View.VISIBLE : View.GONE);
        }
        if (contentScroll != null) contentScroll.scrollTo(0, 0);
    }

    private Drawable makeRowRipple(RedlineTheme t) {
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(0xFFFFFFFF);
        mask.setCornerRadius(px(4));
        return new RippleDrawable(
                ColorStateList.valueOf(RedlineTheme.withAlpha(t.accentPrimary, 36)), null, mask);
    }

    private Drawable makeInteractiveBg(int fill, int stroke, int highlight, int radiusDp) {
        StateListDrawable surface = new StateListDrawable();
        surface.addState(new int[]{android.R.attr.state_focused}, makeCardBg(fill, highlight, radiusDp));
        surface.addState(new int[0], makeCardBg(fill, stroke, radiusDp));
        return new RippleDrawable(ColorStateList.valueOf(RedlineTheme.withAlpha(highlight, 48)), surface, null);
    }

    private Drawable makeInputBg(RedlineTheme theme) {
        StateListDrawable surface = new StateListDrawable();
        surface.addState(new int[]{android.R.attr.state_focused}, makeCardBg(theme.toolbarBg, theme.accentPrimary, 5));
        surface.addState(new int[0], makeCardBg(theme.toolbarBg, theme.keyBorder, 5));
        return surface;
    }

    private View makeSwatch(int fill, int stroke) {
        View v = new View(this);
        v.setBackground(makeCardBg(fill, stroke, 3));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(15), px(24));
        lp.setMarginEnd(px(3));
        v.setLayoutParams(lp);
        return v;
    }

    private GradientDrawable makeCircleSwatch(int fill, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(fill);
        d.setStroke(Math.max(1, px(1)), stroke);
        return d;
    }

    private GradientDrawable makeCardBg(int fill, int stroke, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setStroke(Math.max(1, px(1)), stroke);
        d.setCornerRadius(px(radiusDp));
        return d;
    }

    private int px(int v) {
        return Math.round(v * dp);
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    @SuppressWarnings("deprecation")
    private static final class ChamferCardDrawable extends Drawable {
        private final RedlineTheme theme;
        private final int cut;
        private final float strokeWidth;
        private final boolean accentRail;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path frame = new Path();
        private int alpha = 255;

        ChamferCardDrawable(RedlineTheme theme, int cut, float strokeWidth, boolean accentRail) {
            this.theme = theme;
            this.cut = cut;
            this.strokeWidth = strokeWidth;
            this.accentRail = accentRail;
        }

        @Override
        protected void onBoundsChange(Rect bounds) {
            float half = strokeWidth * 0.5f;
            float left = bounds.left + half;
            float top = bounds.top + half;
            float right = bounds.right - half;
            float bottom = bounds.bottom - half;
            float c = Math.min(cut, Math.min(bounds.width(), bounds.height()) * 0.25f);
            frame.reset();
            frame.moveTo(left, top);
            frame.lineTo(right - c, top);
            frame.lineTo(right, top + c);
            frame.lineTo(right, bottom);
            frame.lineTo(left + c * 0.6f, bottom);
            frame.lineTo(left, bottom - c * 0.6f);
            frame.close();
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (b.isEmpty()) return;
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(theme.keyBg);
            paint.setAlpha(alpha);
            canvas.drawPath(frame, paint);

            // Hairline top specular reflection
            paint.setColor(RedlineTheme.withAlpha(0xFFFFFFFF, theme.isLight ? 72 : 24));
            canvas.drawRect(b.left + strokeWidth, b.top + strokeWidth,
                    Math.max(b.left + strokeWidth, b.right - cut), b.top + strokeWidth * 2f, paint);

            if (accentRail) {
                paint.setColor(RedlineTheme.withAlpha(theme.accentPrimary, alpha));
                canvas.drawRect(b.left, b.top, b.left + Math.max(2f, strokeWidth * 2.2f),
                        b.bottom - cut * 0.6f, paint);
            }

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(strokeWidth);
            paint.setColor(accentRail ? theme.accentPrimary : theme.keyBorder);
            paint.setAlpha(accentRail ? Math.round(alpha * 0.65f) : alpha);
            canvas.drawPath(frame, paint);
        }

        @Override
        public void setAlpha(int alpha) {
            this.alpha = alpha;
            invalidateSelf();
        }

        @Override
        public void setColorFilter(ColorFilter filter) {
            paint.setColorFilter(filter);
            invalidateSelf();
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    @SuppressWarnings("deprecation")
    private static final class MastheadBackground extends Drawable {
        private final RedlineTheme theme;
        private final int cut;
        private final int unit;
        private final float strokeWidth;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path frame = new Path();
        private Shader bgShader;
        private Shader railShader;
        private int alpha = 255;

        MastheadBackground(RedlineTheme theme, int cut, int unit, float strokeWidth) {
            this.theme = theme;
            this.cut = cut;
            this.unit = unit;
            this.strokeWidth = strokeWidth;
        }

        @Override
        protected void onBoundsChange(Rect bounds) {
            float half = strokeWidth * 0.5f;
            float left = bounds.left + half;
            float top = bounds.top + half;
            float right = bounds.right - half;
            float bottom = bounds.bottom - half;
            frame.reset();
            frame.moveTo(left, top);
            frame.lineTo(right, top);
            frame.lineTo(right, bottom - cut);
            frame.lineTo(right - cut, bottom);
            frame.lineTo(left, bottom);
            frame.close();

            int topShade = blend(theme.accentPrimary, theme.keyBg, theme.isLight ? 0.08f : 0.14f);
            bgShader = new LinearGradient(bounds.left, bounds.top, bounds.right, bounds.bottom,
                    new int[]{topShade, theme.keyBg, theme.toolbarBg},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
            railShader = new LinearGradient(bounds.left, bounds.top,
                    bounds.left + Math.max(1f, bounds.width() * 0.52f), bounds.top,
                    new int[]{theme.accentPrimary, theme.accentSecondary, theme.neonCore},
                    new float[]{0f, 0.7f, 1f}, Shader.TileMode.CLAMP);
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (b.isEmpty()) return;

            paint.setStyle(Paint.Style.FILL);
            paint.setShader(bgShader);
            paint.setAlpha(alpha);
            canvas.drawPath(frame, paint);
            paint.setShader(null);

            // Subtle aerospace telemetry grid micro-lines
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1f, strokeWidth * 0.7f));
            paint.setColor(RedlineTheme.withAlpha(theme.accentPrimary, theme.isLight ? 16 : 24));
            float step = Math.max(14f, unit * 9f);
            for (float x = b.left + step; x < b.right - cut; x += step) {
                canvas.drawLine(x, b.top + unit * 2, x, b.bottom - unit, paint);
            }

            // Outer chamfered bezel
            paint.setStrokeWidth(strokeWidth);
            paint.setColor(theme.keyBorder);
            paint.setAlpha(alpha);
            canvas.drawPath(frame, paint);

            // Glowing multi-stop OMEGA laser top horizon rail
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(railShader);
            paint.setAlpha(alpha);
            canvas.drawRect(b.left, b.top, b.left + b.width() * 0.52f, b.top + unit * 1.4f, paint);
            paint.setShader(null);

            // Illuminated 4-LED telemetry cluster
            for (int index = 0; index < 4; index++) {
                float right = b.right - cut - index * unit * 3;
                int ledCol = (index == 0) ? theme.accentSecondary
                        : (index == 1 ? theme.accentPrimary : theme.keyBorder);
                paint.setColor(ledCol);
                paint.setAlpha(alpha);
                canvas.drawRect(right - unit * 2, b.top + unit * 4, right, b.top + unit * 6, paint);
            }

            // CNC bottom-right chamfer accent stroke
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(strokeWidth * 1.6f);
            paint.setColor(theme.accentPrimary);
            paint.setAlpha(Math.round(alpha * 0.85f));
            canvas.drawLine(b.right - strokeWidth, b.bottom - cut,
                    b.right - cut, b.bottom - strokeWidth, paint);
        }

        @Override
        public void setAlpha(int alpha) {
            this.alpha = alpha;
            invalidateSelf();
        }

        @Override
        public void setColorFilter(ColorFilter filter) {
            paint.setColorFilter(filter);
            invalidateSelf();
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
