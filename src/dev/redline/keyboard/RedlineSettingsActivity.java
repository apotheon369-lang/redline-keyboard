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
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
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
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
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
    private static final int TAB_ARCADE = 4;
    private static final int TAB_COUNT = 5;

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
    private EditText sandboxEdit;

    private HorizontalScrollView tabBarScroll;
    private LinearLayout tabBarRow;
    private final TextView[] tabPills = new TextView[TAB_COUNT];
    private View tabBarDivider;

    private ScrollView contentScroll;
    private FrameLayout tabHost;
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

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new RedlinePrefs(this);
        dp = getResources().getDisplayMetrics().density;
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
                return "v" + pi.versionName + " APEX";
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
        configureSystemBars(t);

        rootShell = new LinearLayout(this);
        rootShell.setOrientation(LinearLayout.VERTICAL);
        rootShell.setBackgroundColor(t.deckBg);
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

        // 3. Pinned 5-Tab Segmented Studio Bar
        buildTabBar(t);
        LinearLayout.LayoutParams tabLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tabLp.topMargin = px(8);
        rootShell.addView(tabBarScroll, tabLp);

        tabBarDivider = new View(this);
        tabBarDivider.setBackgroundColor(t.dividerColor);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, px(1)));
        divLp.topMargin = px(6);
        rootShell.addView(tabBarDivider, divLp);

        // 4. Scrollable Active Tab Content Area
        contentScroll = new ScrollView(this);
        contentScroll.setFillViewport(true);
        contentScroll.setVerticalScrollBarEnabled(false);

        tabHost = new FrameLayout(this);
        for (int i = 0; i < TAB_COUNT; i++) {
            LinearLayout page = new LinearLayout(this);
            page.setOrientation(LinearLayout.VERTICAL);
            page.setPadding(0, px(6), 0, px(28));
            page.setVisibility(View.GONE);
            tabContainers[i] = page;
            tabHost.addView(page, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        contentScroll.addView(tabHost, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        rootShell.addView(contentScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(rootShell);
        rootShell.requestApplyInsets();
    }

    private void buildMasthead(RedlineTheme t) {
        mastheadBox = new LinearLayout(this);
        mastheadBox.setOrientation(LinearLayout.HORIZONTAL);
        mastheadBox.setGravity(Gravity.CENTER_VERTICAL);
        mastheadBox.setBackground(new MastheadBackground(t, px(14), px(2), Math.max(1f, dp)));
        mastheadBox.setPadding(px(14), px(12), px(14), px(12));

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);

        mastheadTitle = new TextView(this);
        mastheadTitle.setText(R.string.studio_brand);
        mastheadTitle.setTextColor(t.primaryText);
        mastheadTitle.setTextSize(26f);
        mastheadTitle.setTypeface(RedlineFonts.load(this, "archivo-black", false));
        mastheadTitle.setIncludeFontPadding(false);
        if (Build.VERSION.SDK_INT >= 28) mastheadTitle.setAccessibilityHeading(true);
        left.addView(mastheadTitle);

        mastheadMeta = new TextView(this);
        mastheadMeta.setText(getString(R.string.studio_subtitle) + " · " + getVersionLabel());
        mastheadMeta.setTextColor(mutedText(t, t.keyBg));
        mastheadMeta.setTextSize(11.5f);
        mastheadMeta.setTypeface(UI_MEDIUM);
        mastheadMeta.setPadding(0, px(2), 0, 0);
        left.addView(mastheadMeta);

        mastheadBox.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        statusBadge = new TextView(this);
        statusBadge.setTextSize(10.5f);
        statusBadge.setTypeface(MONO_BOLD);
        statusBadge.setPadding(px(9), px(6), px(9), px(6));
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
        stageCard.setPadding(px(10), px(8), px(10), px(8));
        stageCard.setBackground(makeCardBg(t.keyBg, t.keyBorder, 6));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        stageTitle = new TextView(this);
        stageTitle.setText(R.string.stage_header);
        stageTitle.setTextColor(t.primaryText);
        stageTitle.setTextSize(12.5f);
        stageTitle.setTypeface(UI_MEDIUM);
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
        stageToggleBtn.setPadding(px(10), px(4), px(10), px(4));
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
        prevLp.bottomMargin = px(8);
        stageBody.addView(skinPreview, prevLp);

        sandboxEdit = new EditText(this);
        sandboxEdit.setHint(R.string.stage_hint_sandbox);
        sandboxEdit.setTextSize(14.5f);
        sandboxEdit.setSingleLine(false);
        sandboxEdit.setMaxLines(2);
        sandboxEdit.setMinHeight(px(44));
        sandboxEdit.setPadding(px(12), px(9), px(12), px(9));
        if (!savedSandboxText.isEmpty()) {
            sandboxEdit.setText(savedSandboxText);
            sandboxEdit.setSelection(savedSandboxText.length());
        }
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
        if (stageMetaChip == null) return;
        int shapeIdx = clamp(prefs.getSkinShape(), 0, KeySkin.SHAPES.length - 1);
        stageMetaChip.setText("· " + t.name + " · " + KeySkin.SHAPES[shapeIdx]);
        stageMetaChip.setTextColor(readableAccent(t.accentSecondary, t.keyBg));
    }

    private void buildTabBar(RedlineTheme t) {
        tabBarScroll = new HorizontalScrollView(this);
        tabBarScroll.setHorizontalScrollBarEnabled(false);

        tabBarRow = new LinearLayout(this);
        tabBarRow.setOrientation(LinearLayout.HORIZONTAL);
        tabBarRow.setGravity(Gravity.CENTER_VERTICAL);

        int[] labelIds = {
                R.string.tab_overview,
                R.string.tab_key_studio,
                R.string.tab_themes_fonts,
                R.string.tab_typing_dev,
                R.string.tab_arcade
        };
        for (int i = 0; i < TAB_COUNT; i++) {
            final int tabIdx = i;
            TextView pill = new TextView(this);
            pill.setText(labelIds[i]);
            pill.setTextSize(11.5f);
            pill.setTypeface(MONO_BOLD);
            pill.setGravity(Gravity.CENTER);
            pill.setMinHeight(px(38));
            pill.setPadding(px(13), px(8), px(13), px(8));
            pill.setOnClickListener(v -> selectTab(tabIdx, true));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i < TAB_COUNT - 1) lp.setMarginEnd(px(6));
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

        for (int i = 0; i < TAB_COUNT; i++) {
            tabContainers[i].setVisibility(i == next ? View.VISIBLE : View.GONE);
        }

        RedlineTheme t = prefs.getResolvedTheme(this);
        restyleTabBar(t);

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
        configureSystemBars(t);
        rootShell.setBackgroundColor(t.deckBg);

        // Re-theme masthead
        mastheadBox.setBackground(new MastheadBackground(t, px(14), px(2), Math.max(1f, dp)));
        mastheadTitle.setTextColor(t.primaryText);
        mastheadMeta.setTextColor(mutedText(t, t.keyBg));

        // Re-theme pinned stage (sandboxEdit stays attached & keeps IME focus!)
        restylePinnedStage(t);
        if (skinPreview != null) skinPreview.refresh();

        // Re-theme tab bar & divider
        restyleTabBar(t);
        if (tabBarDivider != null) tabBarDivider.setBackgroundColor(t.dividerColor);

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
        stageCard.setBackground(makeCardBg(t.keyBg, t.keyBorder, 6));
        stageTitle.setTextColor(t.primaryText);
        updateStageMetaChip(t);
        int toggleFg = readableAccent(t.accentPrimary, t.specialKeyBg);
        stageToggleBtn.setTextColor(toggleFg);
        stageToggleBtn.setBackground(makeInteractiveBg(t.specialKeyBg, t.keyBorder, t.accentPrimary, 4));

        Typeface activeTf = RedlineFonts.load(this, prefs.getFontId(), prefs.getKeyWeight());
        sandboxEdit.setHintTextColor(mutedText(t, t.toolbarBg));
        sandboxEdit.setTextColor(t.primaryText);
        sandboxEdit.setTypeface(activeTf);
        sandboxEdit.setBackground(makeInputBg(t));
    }

    private void restyleTabBar(RedlineTheme t) {
        int inactiveFg = mutedText(t, t.specialKeyBg);
        for (int i = 0; i < TAB_COUNT; i++) {
            TextView pill = tabPills[i];
            if (pill == null) continue;
            boolean sel = (i == activeTab);
            if (sel) {
                pill.setTextColor(t.actionKeyText);
                pill.setBackground(makeInteractiveBg(t.actionKeyBg, t.accentPrimary, t.actionKeyText, 18));
            } else {
                pill.setTextColor(inactiveFg);
                pill.setBackground(makeInteractiveBg(t.specialKeyBg, t.keyBorder, t.accentPrimary, 18));
            }
            pill.setSelected(sel);
        }
    }

    private void populateTab(int tabIndex) {
        LinearLayout container = tabContainers[tabIndex];
        container.removeAllViews();
        RedlineTheme t = prefs.getResolvedTheme(this);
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
            case TAB_ARCADE:
                buildArcadeTab(container, t);
                break;
        }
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
                "Request strictly local speech recognition when installed",
                prefs.isVoiceOfflineOnly(), t, false, prefs::setVoiceOfflineOnly);
        root.addView(voiceCard);

        // Ergonomics & Haptics
        addSectionHeader(root, "Ergonomics & Haptics", t);
        LinearLayout ergoCard = makeCardContainer(t);
        addSliderRow(ergoCard, "Keyboard Height", prefs.getHeightPct(), 85, 130, "%", t, false,
                prefs::setHeightPct, null);
        addDivider(ergoCard, t);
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
        addActionRow(maintCard, getString(R.string.action_reset_all), "Restore v4.0 defaults", t, false,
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
            chip.setPadding(px(12), px(9), px(12), px(9));
            chip.setMinHeight(px(40));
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
        keyStudioSyncers.add(addSliderRow(geomCard, "Corner Size", prefs.getKeyRadiusDp(), 2, 14, "dp", t, true,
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
        RedlineTheme t = prefs.getResolvedTheme(this);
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

        // Font Studio
        addSectionHeader(root, "Font Studio", t);
        LinearLayout fontTuneCard = makeCardContainer(t);
        addSliderRow(fontTuneCard, "Key Font Size", prefs.getFontScalePct(), 80, 135, "%", t, true,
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

    private void renderThemeCards() {
        if (themeGrid == null) return;
        themeGrid.removeAllViews();
        RedlineTheme active = prefs.getResolvedTheme(this);

        for (RedlineTheme rawItem : RedlineTheme.ALL) {
            RedlineTheme item = RedlineTheme.resolve(this, rawItem.id);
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
        RedlineTheme t = prefs.getResolvedTheme(this);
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
        RedlineTheme t = prefs.getResolvedTheme(this);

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
        addToggleRow(volCard, "Volume Keys in Arcade",
                "While playing: Vol- = BURST / launch, Vol+ = pause",
                prefs.isVolInGame(), t, false, prefs::setVolInGame);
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
    }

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
        RedlineTheme t = prefs.getResolvedTheme(this);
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

    // -------------------------------------------------------------------------
    // TAB 4: ARCADE (Alien Overdrive Customization & Progress Reset)
    // -------------------------------------------------------------------------

    private void buildArcadeTab(LinearLayout root, RedlineTheme t) {
        addSectionHeader(root, "Arcade · Alien Overdrive", t);
        LinearLayout card = makeCardContainer(t);
        addChoiceRow(card, "Difficulty", RedlinePrefs.ARCADE_DIFFICULTIES, prefs.getArcadeDifficulty(), t, true,
                prefs::setArcadeDifficulty);
        addChoiceRow(card, "Ship Paint", RedlinePrefs.ARCADE_PAINTS, prefs.getArcadePaint(), t, true,
                prefs::setArcadePaint);
        addChoiceRow(card, "Backdrop", RedlinePrefs.ARCADE_BACKDROPS, prefs.getArcadeBackdrop(), t, true,
                prefs::setArcadeBackdrop);
        addChoiceRow(card, "Firing Mode", RedlinePrefs.ARCADE_FIRE_MODES, prefs.getArcadeFireMode(), t, true,
                prefs::setArcadeFireMode);
        addSliderRow(card, "Boss Fight Every", prefs.getArcadeBossEvery(), 2, 6, " waves", t, false,
                prefs::setArcadeBossEvery, null);
        addDivider(card, t);
        addSliderRow(card, "Starting Hull", prefs.getArcadeStartLives(), 1, 6, "", t, false,
                prefs::setArcadeStartLives, null);
        addDivider(card, t);
        addSliderRow(card, "Game Speed", prefs.getArcadeSpeedPct(), 60, 140, "%", t, false,
                prefs::setArcadeSpeedPct, null);
        addDivider(card, t);
        addSliderRow(card, "Particle Density", prefs.getArcadeParticles(), 0, 100, "%", t, false,
                prefs::setArcadeParticles, null);
        addDivider(card, t);
        addToggleRow(card, "Screen Shake", "Shake on explosions, lasers and boss slams",
                prefs.isArcadeShake(), t, true, prefs::setArcadeShake);
        addToggleRow(card, "Game Sound Effects", "Lasers, explosions, boss alarms (uses key sound volume)",
                prefs.isArcadeSfx(), t, true, prefs::setArcadeSfx);
        addToggleRow(card, "Game Haptics", "Vibrate on kills, hits and pickups",
                prefs.isArcadeHaptics(), t, true, prefs::setArcadeHaptics);
        addToggleRow(card, "Score Popups", "Floating +points, CRIT and pickup labels",
                prefs.isArcadeDamageNumbers(), t, true, prefs::setArcadeDamageNumbers);
        addActionRow(card, "Reset Arcade Progress", "Wipe cores, hangar, rank", t, false,
                v -> new AlertDialog.Builder(this, R.style.RedlineAlertDialogTheme)
                        .setTitle("Reset arcade progress?")
                        .setMessage("Cores, hangar upgrades, pilot rank, unlocked sectors and best scores will be wiped.")
                        .setPositiveButton("Reset", (d, w) -> {
                            RedlineArcadeGame.resetProgress(this);
                            Toast.makeText(this, "Arcade progress reset.", Toast.LENGTH_SHORT).show();
                        })
                        .setNegativeButton(android.R.string.cancel, null)
                        .show());
        root.addView(card);
    }

    // -------------------------------------------------------------------------
    // Maintenance Actions (Clear Learned Dictionary / Reset All Settings)
    // -------------------------------------------------------------------------

    private void confirmClearLearnedDictionary() {
        new AlertDialog.Builder(this, R.style.RedlineAlertDialogTheme)
                .setTitle(R.string.dialog_clear_dict_title)
                .setMessage(R.string.dialog_clear_dict_msg)
                .setPositiveButton("Clear", (d, w) -> {
                    final Context appCtx = getApplicationContext();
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
        RedlineTheme t = prefs.getResolvedTheme(this);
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

        RedlineTheme t = prefs.getResolvedTheme(this);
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

        ChoiceRowHandle(TextView valuePill, String[] choices, int[] selection) {
            this.valuePill = valuePill;
            this.choices = choices;
            this.selection = selection;
        }

        Runnable syncer(IntSupplier supplier) {
            return () -> {
                int clamped = clamp(supplier.get(), 0, choices.length - 1);
                selection[0] = clamped;
                valuePill.setText(choices[clamped]);
            };
        }
    }

    private ChoiceRowHandle addChoiceRow(LinearLayout parent, String label, String[] choices, int current,
                                         RedlineTheme t, boolean dividerAfter, IntConsumer change) {
        final String[] safeChoices = (choices != null && choices.length > 0) ? choices : new String[]{"Default"};
        int clamped = clamp(current, 0, safeChoices.length - 1);
        int[] selection = {clamped};

        LinearLayout row = makeTwoColumnRow(t);
        TextView titleTv = makeRowLabel(label, t);
        row.addView(titleTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView valuePill = makeValuePill(safeChoices[clamped], t);
        row.addView(valuePill);
        row.addView(makeChevron(t));

        row.setOnClickListener(v -> showChoices(label, safeChoices, selection[0], index -> {
            int safeIdx = clamp(index, 0, safeChoices.length - 1);
            selection[0] = safeIdx;
            valuePill.setText(safeChoices[safeIdx]);
            change.accept(safeIdx);
        }));

        parent.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        if (dividerAfter) addDivider(parent, t);
        return new ChoiceRowHandle(valuePill, safeChoices, selection);
    }

    /** High-contrast color picker row: primary text label + bordered swatch dot + readable swatch name. */
    private Runnable addColorRow(LinearLayout parent, int slot, RedlineTheme t, boolean dividerAfter) {
        String label = RedlinePrefs.SKIN_COLOR_SLOTS[slot];
        int[] sel = {findSwatchIndex(prefs.getSkinColor(slot))};

        int swatchCount = Math.min(KeySkin.SWATCHES.length, KeySkin.SWATCH_NAMES.length);
        CharSequence[] dialogItems = new CharSequence[swatchCount];
        for (int i = 0; i < swatchCount; i++) {
            if (KeySkin.SWATCHES[i] == 0) {
                dialogItems[i] = KeySkin.SWATCH_NAMES[i];
            } else {
                SpannableString sp = new SpannableString("⬤  " + KeySkin.SWATCH_NAMES[i]);
                // Keep dark swatches visible against dark AlertDialog surface by ensuring bullet visibility
                int dotColor = RedlineTheme.ensureContrast(KeySkin.SWATCHES[i], 0xFF16070B, 2.2);
                sp.setSpan(new ForegroundColorSpan(dotColor), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                dialogItems[i] = sp;
            }
        }

        LinearLayout row = makeTwoColumnRow(t);
        TextView titleTv = makeRowLabel(label, t);
        row.addView(titleTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        View swatchDot = new View(this);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(px(16), px(16));
        dotLp.setMarginEnd(px(8));
        row.addView(swatchDot, dotLp);

        TextView valuePill = makeValuePill("", t);
        row.addView(valuePill);
        row.addView(makeChevron(t));

        Runnable syncVisual = () -> {
            int idx = clamp(findSwatchIndex(prefs.getSkinColor(slot)), 0, swatchCount - 1);
            sel[0] = idx;
            int col = KeySkin.SWATCHES[idx];
            valuePill.setText(KeySkin.SWATCH_NAMES[idx]);
            if (col == 0) {
                swatchDot.setBackground(makeCircleSwatch(t.keyBg, t.accentPrimary));
            } else {
                int ring = RedlineTheme.ensureContrast(t.primaryText, t.keyBg, 4.5);
                swatchDot.setBackground(makeCircleSwatch(col, RedlineTheme.withAlpha(ring, 180)));
            }
        };
        syncVisual.run();

        row.setOnClickListener(v -> new AlertDialog.Builder(this, R.style.RedlineAlertDialogTheme)
                .setTitle(label)
                .setSingleChoiceItems(dialogItems, sel[0], (d, index) -> {
                    d.dismiss();
                    int safeIdx = clamp(index, 0, swatchCount - 1);
                    prefs.setSkinColor(slot, KeySkin.SWATCHES[safeIdx]);
                    syncVisual.run();
                    refreshPreviewAndChip();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show());

        parent.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        if (dividerAfter) addDivider(parent, t);
        return syncVisual;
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
        if (dividerAfter) addDivider(parent, t);
        return valuePill;
    }

    /**
     * Slider row that updates the value label smoothly during drag and commits SharedPreferences
     * cleanly on onStopTrackingTouch() (with optional throttled live preview for KeySkinPreview).
     */
    private Runnable addSliderRow(LinearLayout parent, String label, int current, int min, int max,
                                  String unit, RedlineTheme t, boolean livePreviewDrag,
                                  IntConsumer onCommit, IntSupplier externalGetter) {
        int clamped = clamp(current, min, max);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(px(2), px(8), px(2), px(6));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView tv = makeRowLabel(label, t);
        top.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView valTv = makeValuePill(clamped + unit, t);
        top.addView(valTv);
        row.addView(top);

        SeekBar bar = new SeekBar(this);
        bar.setContentDescription(label);
        bar.setMax(max - min);
        bar.setProgress(clamped - min);
        bar.setThumbTintList(ColorStateList.valueOf(t.accentPrimary));
        bar.setProgressTintList(ColorStateList.valueOf(t.accentPrimary));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(t.keyBorder));

        final long[] lastDragWriteMs = {0L};
        final boolean[] programmatic = {false};
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int v = min + progress;
                valTv.setText(v + unit);
                if (fromUser && !programmatic[0] && livePreviewDrag) {
                    long now = SystemClock.uptimeMillis();
                    if (now - lastDragWriteMs[0] >= DRAG_PREVIEW_THROTTLE_MS) {
                        lastDragWriteMs[0] = now;
                        onCommit.accept(v);
                    }
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {}

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                int v = min + seekBar.getProgress();
                valTv.setText(v + unit);
                onCommit.accept(v);
            }
        });
        row.addView(bar);
        parent.addView(row);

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
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(px(2), px(8), px(2), px(8));
        row.setBackground(makeRowRipple(t));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView tv = makeRowLabel(title, t);
        texts.addView(tv);

        TextView sub = new TextView(this);
        sub.setText(subtitle);
        sub.setTextColor(mutedText(t, t.keyBg));
        sub.setTextSize(12f);
        texts.addView(sub);

        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textParams.setMarginEnd(px(12));
        row.addView(texts, textParams);

        Switch sw = new Switch(this);
        sw.setChecked(checked);
        sw.setContentDescription(title);
        sw.setMinHeight(px(48));
        int[][] states = new int[][]{
                new int[]{android.R.attr.state_checked},
                new int[]{}
        };
        sw.setThumbTintList(new ColorStateList(states, new int[]{t.accentPrimary, mutedText(t, t.keyBg)}));
        sw.setTrackTintList(new ColorStateList(states, new int[]{
                RedlineTheme.withAlpha(t.accentPrimary, 128),
                t.keyBorder
        }));
        final boolean[] programmatic = {false};
        sw.setOnCheckedChangeListener((btn, isChecked) -> {
            if (!programmatic[0]) onChange.accept(isChecked);
        });
        row.addView(sw);

        row.setOnClickListener(v -> sw.toggle());
        parent.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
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
        row.setMinimumHeight(px(48));
        row.setPadding(px(2), px(8), px(2), px(8));
        row.setBackground(makeRowRipple(t));
        return row;
    }

    private TextView makeRowLabel(String label, RedlineTheme t) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(t.primaryText);
        tv.setTextSize(14f);
        tv.setTypeface(UI_MEDIUM);
        return tv;
    }

    private TextView makeValuePill(String text, RedlineTheme t) {
        TextView pill = new TextView(this);
        pill.setText(text);
        pill.setTextColor(readableAccent(t.accentSecondary, t.specialKeyBg));
        pill.setTextSize(11.5f);
        pill.setTypeface(MONO_BOLD);
        pill.setSingleLine(true);
        pill.setEllipsize(TextUtils.TruncateAt.END);
        pill.setMaxWidth(px(150));
        pill.setPadding(px(8), px(4), px(8), px(4));
        pill.setBackground(makeCardBg(t.specialKeyBg, t.keyBorder, 4));
        return pill;
    }

    private TextView makeChevron(RedlineTheme t) {
        TextView ch = new TextView(this);
        ch.setText("›");
        ch.setTextColor(mutedText(t, t.keyBg));
        ch.setTextSize(17f);
        ch.setPadding(px(6), 0, px(2), 0);
        return ch;
    }

    private void addDivider(LinearLayout parent, RedlineTheme t) {
        View d = new View(this);
        d.setBackgroundColor(t.dividerColor);
        parent.addView(d, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, px(1))));
    }

    private void addSectionHeader(LinearLayout parent, String text, RedlineTheme t) {
        LinearLayout heading = new LinearLayout(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        heading.setPadding(0, px(16), 0, px(7));

        View marker = new View(this);
        marker.setBackgroundColor(t.accentPrimary);
        LinearLayout.LayoutParams markerParams = new LinearLayout.LayoutParams(px(10), px(3));
        markerParams.setMarginEnd(px(8));
        heading.addView(marker, markerParams);

        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(t.primaryText);
        tv.setTextSize(15f);
        tv.setTypeface(UI_MEDIUM);
        if (Build.VERSION.SDK_INT >= 28) tv.setAccessibilityHeading(true);
        heading.addView(tv);
        parent.addView(heading);
    }

    private LinearLayout makeCardContainer(RedlineTheme t) {
        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setPadding(px(12), px(6), px(12), px(6));
        ll.setBackground(makeCardBg(t.keyBg, t.keyBorder, 6));
        return ll;
    }

    private Button makeActionButton(String label, int bg, int fg, int stroke) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextColor(fg);
        b.setTextSize(13f);
        b.setTypeface(UI_MEDIUM);
        b.setStateListAnimator(null);
        b.setMinHeight(px(46));
        b.setMinimumWidth(px(44));
        b.setPadding(px(10), px(8), px(10), px(8));
        b.setBackground(makeInteractiveBg(bg, stroke, fg, 5));
        b.setAllCaps(false);
        return b;
    }

    private TextView activeTag(RedlineTheme theme) {
        TextView tag = new TextView(this);
        tag.setText("ACTIVE");
        tag.setTextColor(theme.actionKeyText);
        tag.setTextSize(10f);
        tag.setTypeface(MONO_BOLD);
        tag.setPadding(px(7), px(3), px(7), px(3));
        tag.setBackground(makeCardBg(theme.actionKeyBg, theme.accentPrimary, 4));
        return tag;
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
    private static final class MastheadBackground extends Drawable {
        private final RedlineTheme theme;
        private final int cut;
        private final int unit;
        private final float strokeWidth;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path frame = new Path();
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
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(theme.keyBg);
            paint.setAlpha(alpha);
            canvas.drawPath(frame, paint);

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(strokeWidth);
            paint.setColor(theme.keyBorder);
            paint.setAlpha(alpha);
            canvas.drawPath(frame, paint);

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(theme.accentPrimary);
            paint.setAlpha(alpha);
            canvas.drawRect(b.left, b.top, b.left + b.width() * 0.30f, b.top + unit, paint);

            for (int index = 0; index < 3; index++) {
                float right = b.right - cut - index * unit * 3;
                paint.setColor(index == 0 ? theme.accentSecondary : theme.keyBorder);
                paint.setAlpha(alpha);
                canvas.drawRect(right - unit * 2, b.top + unit * 4, right, b.top + unit * 6, paint);
            }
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
