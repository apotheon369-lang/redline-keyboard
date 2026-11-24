package dev.redline.keyboard;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.provider.Settings;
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
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import java.util.List;

/**
 * Redline Keyboard Neon Command & Customization Studio.
 * Includes AI Voice mic permission manager, Font Studio (6 bundled + custom .ttf/.otf import),
 * Neon Overdrive intensity & 6 themes, Swipe Typing controls, ergonomics, and custom snippets.
 */
public final class RedlineSettingsActivity extends Activity {

    public static final String EXTRA_REQUEST_MIC = "redline_request_mic";
    private static final int REQ_MIC_PERM = 701;
    private static final int REQ_PICK_FONT = 702;
    private static final int REQ_PICK_DEVBAR_FONT = 703;

    private static final String STATE_SANDBOX = "state_sandbox";
    private static final String STATE_SNIP_DRAFT = "state_snip_draft";
    private static final String STATE_SCROLL_Y = "state_scroll_y";

    private static final Typeface MONO_BOLD = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD);

    private RedlinePrefs prefs;
    private float dp;
    private ScrollView scrollView;
    private EditText sandboxEdit;
    private EditText snipInputEdit;
    private TextView statusBadge;
    private Button micBtn;
    private LinearLayout themeGrid;
    private LinearLayout fontGrid;
    private LinearLayout snippetContainer;

    private String savedSandboxText = "";
    private String savedSnipDraft = "";
    private int savedScrollY = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new RedlinePrefs(this);
        dp = getResources().getDisplayMetrics().density;

        if (savedInstanceState != null) {
            savedSandboxText = savedInstanceState.getString(STATE_SANDBOX, "");
            savedSnipDraft = savedInstanceState.getString(STATE_SNIP_DRAFT, "");
            savedScrollY = savedInstanceState.getInt(STATE_SCROLL_Y, 0);
        }

        buildUi();

        if (savedInstanceState == null && getIntent() != null
                && getIntent().getBooleanExtra(EXTRA_REQUEST_MIC, false)) {
            getIntent().removeExtra(EXTRA_REQUEST_MIC);
            requestMicPermission();
        }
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
        outState.putInt(STATE_SCROLL_Y, savedScrollY);
    }

    private void captureTransientState() {
        if (sandboxEdit != null && sandboxEdit.getText() != null) {
            savedSandboxText = sandboxEdit.getText().toString();
        }
        if (snipInputEdit != null && snipInputEdit.getText() != null) {
            savedSnipDraft = snipInputEdit.getText().toString();
        }
        if (scrollView != null) {
            savedScrollY = scrollView.getScrollY();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateImeStatus();
        updateMicButton();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            // Immediately refresh IME status after system input method picker dialog closes
            updateImeStatus();
            updateMicButton();
        }
    }

    private void requestMicPermission() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "AI Voice microphone is ready! Tap 🎙 on the keyboard.", Toast.LENGTH_SHORT).show();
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
            if (grantResults != null && grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "Microphone granted — tap 🎙 on Redline to dictate!", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "Microphone permission denied — tap again to open App Info.", Toast.LENGTH_LONG).show();
            }
        }
    }

    private void launchFontPicker() {
        launchFontPicker(REQ_PICK_FONT);
    }

    private void launchFontPicker(int requestCode) {
        final int REQ_PICK_FONT = requestCode;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        try {
            startActivityForResult(intent, REQ_PICK_FONT);
        } catch (ActivityNotFoundException e) {
            try {
                Intent fallback = new Intent(Intent.ACTION_GET_CONTENT);
                fallback.addCategory(Intent.CATEGORY_OPENABLE);
                fallback.setType("*/*");
                startActivityForResult(fallback, REQ_PICK_FONT);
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
        if (requestCode == REQ_PICK_DEVBAR_FONT && resultCode == RESULT_OK && data != null) {
            Uri uri = data.getData();
            if (uri != null && RedlineFonts.importDevBarFont(this, uri)) {
                prefs.setDevBarFontName(sanitizeFontDisplayName(queryDisplayName(uri), uri));
                prefs.setDevBarFont(RedlineFonts.DEVBAR_CUSTOM);
                Toast.makeText(this, "Dev bar font loaded: " + prefs.getDevBarFontName() + " — open Termux or tap >_ to see it", Toast.LENGTH_LONG).show();
                rebuildUiPreservingState();
            } else {
                Toast.makeText(this, "Invalid font file — choose a valid .ttf or .otf file (max 12MB).", Toast.LENGTH_LONG).show();
            }
            return;
        }
        if (requestCode == REQ_PICK_FONT && resultCode == RESULT_OK && data != null) {
            Uri uri = data.getData();
            if (uri != null && RedlineFonts.importCustomFont(this, uri)) {
                String name = sanitizeFontDisplayName(queryDisplayName(uri), uri);
                prefs.setCustomFontName(name);
                prefs.setFontId(RedlineFonts.ID_CUSTOM);
                Toast.makeText(this, "Custom font loaded: " + prefs.getCustomFontName(), Toast.LENGTH_SHORT).show();
                rebuildUiPreservingState();
            } else {
                Toast.makeText(this, "Invalid font file — choose a valid .ttf or .otf file (max 12MB).", Toast.LENGTH_LONG).show();
            }
        }
    }

    private String queryDisplayName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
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

    private String getVersionLabel() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            if (pi != null && pi.versionName != null && !pi.versionName.isEmpty()) {
                return "v" + pi.versionName;
            }
        } catch (Throwable ignored) {}
        return "v2.4";
    }

    private void rebuildUiPreservingState() {
        captureTransientState();
        buildUi();
    }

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
                    ctrl.setSystemBarsAppearance(
                            0,
                            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
                }
            } else {
                View decor = w.getDecorView();
                int flags = decor.getSystemUiVisibility();
                flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                if (Build.VERSION.SDK_INT >= 27) {
                    flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                }
                decor.setSystemUiVisibility(flags);
            }
        } catch (Throwable ignored) {}
    }

    private void buildUi() {
        RedlineTheme t = prefs.getTheme();
        Typeface activeTf = RedlineFonts.load(this, prefs.getFontId(), true);

        configureSystemBars(t);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(t.deckBg);
        scroll.setFillViewport(true);
        scroll.setFitsSystemWindows(false);
        this.scrollView = scroll;

        final int baseH = px(16);
        final int baseTop = px(14);
        final int baseBottom = px(38);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(baseH, baseTop, baseH, baseBottom);
        scroll.addView(root);

        // Edge-to-edge Android 14/15 + display cutout + IME window insets handling
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                Insets bars = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                Insets ime = insets.getInsets(WindowInsets.Type.ime());
                int bottomInset = Math.max(bars.bottom, ime.bottom);
                root.setPadding(
                        baseH + bars.left,
                        baseTop + bars.top,
                        baseH + bars.right,
                        baseBottom + bottomInset);
                return WindowInsets.CONSUMED;
            } else {
                root.setPadding(
                        baseH + insets.getSystemWindowInsetLeft(),
                        baseTop + insets.getSystemWindowInsetTop(),
                        baseH + insets.getSystemWindowInsetRight(),
                        baseBottom + insets.getSystemWindowInsetBottom());
                return insets.consumeSystemWindowInsets();
            }
        });

        // Top neon laser bar
        View laser = new View(this);
        laser.setBackgroundColor(t.accentPrimary);
        root.addView(laser, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(2)));

        // Header
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, px(14), 0, px(4));

        TextView title = new TextView(this);
        title.setText("REDLINE // " + getVersionLabel());
        title.setTextColor(t.primaryText);
        title.setTextSize(21f);
        title.setTypeface(activeTf);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        statusBadge = new TextView(this);
        statusBadge.setTextSize(10.5f);
        statusBadge.setTypeface(MONO_BOLD);
        statusBadge.setPadding(px(8), px(4), px(8), px(4));
        header.addView(statusBadge);
        root.addView(header);

        TextView sub = new TextView(this);
        sub.setText("Swipe Glide · Word Assumption · AI Autocorrect · Voice · Fonts");
        sub.setTextColor(t.hintText);
        sub.setTextSize(12f);
        sub.setPadding(0, 0, 0, px(14));
        root.addView(sub);

        // Quick Setup Buttons
        LinearLayout setupRow = new LinearLayout(this);
        setupRow.setOrientation(LinearLayout.HORIZONTAL);

        Button btnEnable = makeActionButton("1. ENABLE IME", t.actionKeyBg, t.actionKeyText, t.accentPrimary);
        btnEnable.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS));
            } catch (Throwable ex) {
                Toast.makeText(this, "Open Android Settings → System → Languages & Input", Toast.LENGTH_LONG).show();
            }
        });
        LinearLayout.LayoutParams bp1 = new LinearLayout.LayoutParams(0, px(44), 1f);
        bp1.rightMargin = px(8);
        setupRow.addView(btnEnable, bp1);

        Button btnSwitch = makeActionButton("2. SWITCH KEYBOARD", t.specialKeyBg, t.primaryText, t.accentSecondary);
        btnSwitch.setOnClickListener(v -> {
            if (!isImeEnabled()) {
                Toast.makeText(this, "Enable Redline Keyboard first (Step 1).", Toast.LENGTH_SHORT).show();
            }
            try {
                InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) {
                    imm.showInputMethodPicker();
                }
            } catch (Throwable ex) {
                Toast.makeText(this, "Open Android Settings → System → Keyboard to switch.", Toast.LENGTH_LONG).show();
            }
        });
        setupRow.addView(btnSwitch, new LinearLayout.LayoutParams(0, px(44), 1f));
        root.addView(setupRow);

        // Live Typing / Swipe / Voice Sandbox
        addSectionHeader(root, "LIVE TEST DECK (TAP · SWIPE · 🎙 VOICE)", t);
        EditText sandbox = new EditText(this);
        sandbox.setHint("Test glide swipe, 🎙 AI voice dictation, neon glow & custom fonts...");
        sandbox.setHintTextColor(0xFF8E93AB);
        sandbox.setTextColor(t.primaryText);
        sandbox.setTextSize(15f);
        sandbox.setTypeface(activeTf);
        sandbox.setMinLines(2);
        sandbox.setPadding(px(12), px(12), px(12), px(12));
        sandbox.setBackground(makeCardBg(t.keyBg, t.accentPrimary, 8));
        if (!savedSandboxText.isEmpty()) {
            sandbox.setText(savedSandboxText);
            sandbox.setSelection(savedSandboxText.length());
        }
        this.sandboxEdit = sandbox;
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sp.bottomMargin = px(10);
        root.addView(sandbox, sp);

        // Core Smart Typing Controls right at top
        addSectionHeader(root, "SMART TYPING (SWIPE · ASSUMPTION · AUTOCORRECT)", t);
        LinearLayout smartCard = makeCardContainer(t);
        addToggleRow(smartCard, "Swipe / Glide Typing", "Glide across letters with neon trail (auto-spaces & 1-tap ⌫ undo)",
                prefs.isSwipeTypingEnabled(), t, v -> prefs.setSwipeTypingEnabled(v));
        addToggleRow(smartCard, "AI Autocorrect", "Auto-fix typos & contractions on Space (1-tap ⌫ reverts original)",
                prefs.isAutoCorrectEnabled(), t, v -> prefs.setAutoCorrectEnabled(v));
        addToggleRow(smartCard, "Word Assumption (Next-Word)", "Predict next words after Space & learn your personal phrases",
                prefs.isNextWordEnabled(), t, v -> prefs.setNextWordEnabled(v));
        addToggleRow(smartCard, "Word Suggestion Strip", "Show top 3 live completions, fixes & next-word chips",
                prefs.isSuggestionsEnabled(), t, v -> prefs.setSuggestionsEnabled(v));
        addToggleRow(smartCard, "◐ Incognito Always", "Learn nothing & keep copies out of history everywhere (auto-on in incognito tabs & password fields)",
                prefs.isIncognitoAlways(), t, v -> prefs.setIncognitoAlways(v));
        root.addView(smartCard);

        // AI Voice Section
        addSectionHeader(root, "AI VOICE DICTATION (🎙)", t);
        LinearLayout voiceCard = makeCardContainer(t);
        micBtn = makeActionButton("GRANT MICROPHONE ACCESS", t.specialKeyBg, t.accentSecondary, t.accentSecondary);
        micBtn.setOnClickListener(v -> requestMicPermission());
        LinearLayout.LayoutParams mbp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(42));
        mbp.bottomMargin = px(8);
        voiceCard.addView(micBtn, mbp);
        addToggleRow(voiceCard, "Smart Voice Punctuation", "Auto-convert 'period', 'comma', 'question mark', 'new line'",
                prefs.isVoiceSmartPunct(), t, v -> prefs.setVoiceSmartPunct(v));
        addToggleRow(voiceCard, "Always Use Foreground Voice Overlay", "Opens floating neon mic HUD (guaranteed on all Android 13+ ROMs)",
                prefs.isVoiceForegroundMode(), t, v -> prefs.setVoiceForegroundMode(v));
        addToggleRow(voiceCard, "Prefer On-Device Offline Voice", "Request strictly local speech recognition when installed",
                prefs.isVoiceOfflineOnly(), t, v -> prefs.setVoiceOfflineOnly(v));
        root.addView(voiceCard);

        // Font Studio Section
        addSectionHeader(root, "FONT STUDIO", t);
        fontGrid = new LinearLayout(this);
        fontGrid.setOrientation(LinearLayout.VERTICAL);
        root.addView(fontGrid);
        renderFontCards();

        Button importFontBtn = makeActionButton("+ IMPORT CUSTOM .TTF / .OTF FONT", t.specialKeyBg, t.accentSecondary, t.accentSecondary);
        importFontBtn.setOnClickListener(v -> launchFontPicker());
        LinearLayout.LayoutParams ifp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(44));
        ifp.bottomMargin = px(8);
        root.addView(importFontBtn, ifp);

        // ◈ Dev bar font (ESC · TAB · CTRL · ALT · arrows), separate from the keys
        addSectionHeader(root, ">_ DEV BAR FONT (ESC · TAB · CTRL ROW)", t);
        String devSel = prefs.getDevBarFont();
        String devName = prefs.getDevBarFontName();
        LinearLayout devRow = new LinearLayout(this);
        devRow.setOrientation(LinearLayout.HORIZONTAL);
        String[][] devOpts = {
                {RedlineFonts.DEVBAR_KEYBOARD, "KEYBOARD"},
                {RedlineFonts.DEVBAR_PIXEL, "PIXEL"},
                {RedlineFonts.DEVBAR_CUSTOM, devName.isEmpty() ? "+ IMPORT" : devName.toUpperCase(java.util.Locale.US)}};
        for (String[] o : devOpts) {
            boolean on = o[0].equals(devSel);
            Button b = makeActionButton((on ? "◉ " : "") + o[1],
                    on ? t.actionKeyBg : t.specialKeyBg, on ? t.actionKeyText : t.primaryText,
                    on ? t.accentPrimary : t.keyBorder);
            b.setSingleLine(true);
            b.setOnClickListener(v -> {
                if (RedlineFonts.DEVBAR_CUSTOM.equals(o[0]) && prefs.getDevBarFontName().isEmpty()) {
                    launchFontPicker(REQ_PICK_DEVBAR_FONT);
                    return;
                }
                prefs.setDevBarFont(o[0]);
                rebuildUiPreservingState();
            });
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, px(42), 1f);
            bp.rightMargin = px(6);
            devRow.addView(b, bp);
        }
        LinearLayout.LayoutParams drp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        drp.bottomMargin = px(6);
        root.addView(devRow, drp);
        if (!devName.isEmpty()) {
            Button devImport = makeActionButton("IMPORT A DIFFERENT .TTF FOR THE >_ BAR", t.specialKeyBg, t.accentSecondary, t.accentSecondary);
            devImport.setOnClickListener(v -> launchFontPicker(REQ_PICK_DEVBAR_FONT));
            LinearLayout.LayoutParams dip = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(40));
            dip.bottomMargin = px(8);
            root.addView(devImport, dip);
        }

        LinearLayout fontTuneCard = makeCardContainer(t);
        addSliderRow(fontTuneCard, "Key Font Size", prefs.getFontScalePct(), 80, 135, "%", t,
                val -> prefs.setFontScalePct(val));
        addToggleRow(fontTuneCard, "Bold Keycap Glyphs", "Crisp high-contrast bold typography on keys",
                prefs.isBoldKeys(), t, v -> { prefs.setBoldKeys(v); renderFontCards(); });
        root.addView(fontTuneCard);

        // Neon & Themes Section
        addSectionHeader(root, "NEON OVERDRIVE & PALETTES", t);
        LinearLayout neonCard = makeCardContainer(t);
        addSliderRow(neonCard, "Neon Glow Intensity", prefs.getNeonIntensity(), 0, 100, "%", t,
                val -> prefs.setNeonIntensity(val));
        LinearLayout.LayoutParams ncp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ncp.bottomMargin = px(8);
        root.addView(neonCard, ncp);

        themeGrid = new LinearLayout(this);
        themeGrid.setOrientation(LinearLayout.VERTICAL);
        root.addView(themeGrid);
        renderThemeCards();

        // Ergonomics & Haptics
        addSectionHeader(root, "ERGONOMICS & HAPTICS", t);
        LinearLayout sliderCard = makeCardContainer(t);
        addSliderRow(sliderCard, "Keyboard Height", prefs.getHeightPct(), 85, 130, "%", t,
                val -> prefs.setHeightPct(val));
        addSliderRow(sliderCard, "Haptic Pulse (0 = off)", prefs.getHapticMs(), 0, 35, "ms", t,
                val -> prefs.setHapticMs(val));
        addSliderRow(sliderCard, "Keycap Corner Radius", prefs.getKeyRadiusDp(), 2, 14, "dp", t,
                val -> prefs.setKeyRadiusDp(val));
        root.addView(sliderCard);

        // Feature Toggles
        addSectionHeader(root, "LAYOUT & POWER FEATURES", t);
        LinearLayout toggleCard = makeCardContainer(t);
        addToggleRow(toggleCard, "Dedicated Number Row", "Always show 1–0 row above QWERTY",
                prefs.isNumberRowEnabled(), t, v -> prefs.setNumberRowEnabled(v));
        addToggleRow(toggleCard, "Auto Dev Bar in Termux", "Auto-show ESC/TAB/CTRL/ALT/Arrows in terminals",
                prefs.isAutoDevTermux(), t, v -> prefs.setAutoDevTermux(v));
        addToggleRow(toggleCard, "Always Show Dev Toolbar", "Keep ESC/TAB/CTRL/ALT bar open in every app",
                prefs.isDevBarDefault(), t, v -> prefs.setDevBarDefault(v));
        addToggleRow(toggleCard, "Swipe-Up for Alt Symbol", "Short upward flick on any key types its corner symbol",
                prefs.isSwipeUpSymEnabled(), t, v -> prefs.setSwipeUpSymEnabled(v));
        addToggleRow(toggleCard, "Spacebar Cursor Trackpad", "Slide thumb on spacebar to scrub cursor left/right",
                prefs.isSpaceCursorEnabled(), t, v -> prefs.setSpaceCursorEnabled(v));
        addToggleRow(toggleCard, "Double-Space Period", "Insert '. ' on quick double-space (off in Termux)",
                prefs.isDoubleSpaceDotEnabled(), t, v -> prefs.setDoubleSpaceDotEnabled(v));
        addToggleRow(toggleCard, "Smart Auto-Capitalization", "Capitalize sentence starts (off in Termux & passwords)",
                prefs.isAutoCapsEnabled(), t, v -> prefs.setAutoCapsEnabled(v));
        addToggleRow(toggleCard, "Floating Key Preview", "Neon-rimmed keycap badge above thumb on tap",
                prefs.isKeyPopupEnabled(), t, v -> prefs.setKeyPopupEnabled(v));
        root.addView(toggleCard);

        // Custom Snippets Manager
        addSectionHeader(root, "QUICK SNIPPETS (⚡ DRAWER)", t);
        LinearLayout snipCard = makeCardContainer(t);

        LinearLayout addRow = new LinearLayout(this);
        addRow.setOrientation(LinearLayout.HORIZONTAL);
        addRow.setGravity(Gravity.CENTER_VERTICAL);
        addRow.setPadding(0, 0, 0, px(10));

        EditText snipInput = new EditText(this);
        snipInput.setHint("Snippet, or ;key text to expand on Space");
        snipInput.setHintTextColor(0xFF8E93AB);
        snipInput.setTextColor(t.primaryText);
        snipInput.setTextSize(13.5f);
        snipInput.setSingleLine(true);
        snipInput.setTypeface(Typeface.MONOSPACE);
        snipInput.setPadding(px(10), px(8), px(10), px(8));
        snipInput.setBackground(makeCardBg(t.deckBg, t.keyBorder, 6));
        if (!savedSnipDraft.isEmpty()) {
            snipInput.setText(savedSnipDraft);
            snipInput.setSelection(savedSnipDraft.length());
        }
        this.snipInputEdit = snipInput;
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ip.rightMargin = px(8);
        addRow.addView(snipInput, ip);

        Button addBtn = makeActionButton("+ ADD", t.actionKeyBg, t.actionKeyText, t.accentPrimary);
        addBtn.setOnClickListener(v -> {
            String txt = snipInput.getText().toString();
            if (!txt.trim().isEmpty()) {
                List<String> list = prefs.getSnippets();
                list.add(0, txt);
                prefs.setSnippets(list);
                snipInput.setText("");
                savedSnipDraft = "";
                renderSnippets();
            }
        });
        addRow.addView(addBtn, new LinearLayout.LayoutParams(px(74), px(38)));
        snipCard.addView(addRow);

        snippetContainer = new LinearLayout(this);
        snippetContainer.setOrientation(LinearLayout.VERTICAL);
        snipCard.addView(snippetContainer);
        root.addView(snipCard);
        renderSnippets();

        setContentView(scroll);
        scroll.requestApplyInsets();
        if (savedScrollY > 0) {
            final int targetY = savedScrollY;
            scroll.post(() -> scroll.scrollTo(0, targetY));
        }

        updateImeStatus();
        updateMicButton();
    }

    private void renderFontCards() {
        fontGrid.removeAllViews();
        RedlineTheme t = prefs.getTheme();
        boolean hasCustom = RedlineFonts.hasCustomFont(this);
        String activeId = prefs.getFontId();
        if (RedlineFonts.ID_CUSTOM.equals(activeId) && !hasCustom) {
            activeId = RedlineFonts.ID_RAJDHANI;
        }
        boolean bold = prefs.isBoldKeys();

        for (RedlineFonts.FontOption opt : RedlineFonts.BUILT_IN) {
            addFontCard(opt.id, opt.name, opt.subtitle, activeId.equals(opt.id),
                    RedlineFonts.load(this, opt.id, bold), t, false);
        }
        if (hasCustom) {
            addFontCard(RedlineFonts.ID_CUSTOM, "CUSTOM: " + prefs.getCustomFontName(),
                    "Imported user .ttf / .otf font",
                    RedlineFonts.ID_CUSTOM.equals(activeId),
                    RedlineFonts.load(this, RedlineFonts.ID_CUSTOM, bold), t, true);
        }
    }

    private void addFontCard(String id, String name, String subtitle, boolean selected,
                             Typeface tf, RedlineTheme t, boolean removable) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(px(12), px(10), px(12), px(10));
        row.setBackground(makeCardBg(t.keyBg, selected ? t.accentPrimary : t.keyBorder, 8));

        TextView sample = new TextView(this);
        sample.setText("Aa");
        sample.setTextColor(selected ? t.accentPrimary : t.accentSecondary);
        sample.setTextSize(20f);
        sample.setTypeface(tf);
        sample.setGravity(Gravity.CENTER);
        sample.setBackground(makeCardBg(t.deckBg, selected ? t.accentPrimary : t.keyBorder, 6));
        row.addView(sample, new LinearLayout.LayoutParams(px(46), px(38)));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(px(12), 0, px(8), 0);

        TextView titleTv = new TextView(this);
        titleTv.setText(name);
        titleTv.setTextColor(t.primaryText);
        titleTv.setTextSize(14f);
        titleTv.setTypeface(tf);
        texts.addView(titleTv);

        TextView subTv = new TextView(this);
        subTv.setText(subtitle);
        subTv.setTextColor(0xFF9EA3B8);
        subTv.setTextSize(11f);
        texts.addView(subTv);

        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView badge = new TextView(this);
        badge.setText(selected ? "ACTIVE" : "USE");
        badge.setTextColor(selected ? t.accentPrimary : t.hintText);
        badge.setTextSize(11f);
        badge.setTypeface(MONO_BOLD);
        row.addView(badge);

        if (removable) {
            TextView del = new TextView(this);
            del.setText("✕");
            del.setTextColor(t.accentPrimary);
            del.setTextSize(14f);
            del.setGravity(Gravity.CENTER);
            del.setPadding(px(12), px(6), px(4), px(6));
            del.setOnClickListener(v -> {
                RedlineFonts.deleteCustomFont(this);
                if (RedlineFonts.ID_CUSTOM.equals(prefs.getFontId())) {
                    prefs.setFontId(RedlineFonts.ID_RAJDHANI);
                }
                Toast.makeText(this, "Custom font removed.", Toast.LENGTH_SHORT).show();
                rebuildUiPreservingState();
            });
            row.addView(del);
        }

        row.setOnClickListener(v -> {
            prefs.setFontId(id);
            rebuildUiPreservingState();
        });

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = px(7);
        fontGrid.addView(row, lp);
    }

    private void renderThemeCards() {
        themeGrid.removeAllViews();
        RedlineTheme active = prefs.getTheme();

        for (RedlineTheme item : RedlineTheme.ALL) {
            boolean selected = item.id.equals(active.id);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(px(12), px(10), px(12), px(10));
            row.setBackground(makeCardBg(item.keyBg, selected ? item.accentPrimary : item.keyBorder, 8));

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
            name.setTextSize(13.5f);
            name.setTypeface(MONO_BOLD);
            texts.addView(name);

            TextView desc = new TextView(this);
            desc.setText(item.subtitle);
            desc.setTextColor(item.hintText);
            desc.setTextSize(11f);
            texts.addView(desc);

            row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView tag = new TextView(this);
            tag.setText(selected ? "ACTIVE" : "SELECT");
            tag.setTextColor(selected ? item.accentPrimary : item.hintText);
            tag.setTextSize(11f);
            tag.setTypeface(MONO_BOLD);
            row.addView(tag);

            row.setOnClickListener(v -> {
                prefs.setThemeId(item.id);
                rebuildUiPreservingState();
            });

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = px(7);
            themeGrid.addView(row, lp);
        }
    }

    private void renderSnippets() {
        snippetContainer.removeAllViews();
        RedlineTheme t = prefs.getTheme();
        List<String> list = prefs.getSnippets();
        if (list.isEmpty()) {
            Button resetBtn = makeActionButton("RESTORE DEFAULT SNIPPETS", t.specialKeyBg, t.hintText, t.keyBorder);
            resetBtn.setOnClickListener(v -> {
                prefs.resetDefaultSnippets();
                renderSnippets();
            });
            snippetContainer.addView(resetBtn, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, px(38)));
            return;
        }
        for (int i = 0; i < list.size(); i++) {
            final int idx = i;
            String s = list.get(i);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(px(10), px(4), px(4), px(4));
            row.setBackground(makeCardBg(t.deckBg, t.keyBorder, 6));

            TextView tv = new TextView(this);
            tv.setText(s.replace("\n", "↵"));
            tv.setTextColor(t.primaryText);
            tv.setTextSize(13f);
            tv.setTypeface(Typeface.MONOSPACE);
            row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView del = new TextView(this);
            del.setText("✕");
            del.setTextColor(t.accentPrimary);
            del.setTextSize(14f);
            del.setGravity(Gravity.CENTER);
            del.setMinWidth(px(36));
            del.setMinHeight(px(36));
            del.setPadding(px(10), px(6), px(10), px(6));
            del.setOnClickListener(v -> {
                List<String> updated = prefs.getSnippets();
                if (idx >= 0 && idx < updated.size()) {
                    updated.remove(idx);
                    prefs.setSnippets(updated);
                    renderSnippets();
                }
            });
            row.addView(del);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = px(5);
            snippetContainer.addView(row, lp);
        }
    }

    private void updateMicButton() {
        if (micBtn == null) return;
        RedlineTheme t = prefs.getTheme();
        boolean granted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        if (granted) {
            micBtn.setText("● MICROPHONE READY — TAP 🎙 ON KEYBOARD");
            micBtn.setTextColor(0xFF00E676);
            micBtn.setBackground(makeCardBg(0xFF082214, 0xFF00E676, 7));
        } else {
            micBtn.setText("🎙 GRANT MICROPHONE ACCESS FOR AI VOICE");
            micBtn.setTextColor(t.accentSecondary);
            micBtn.setBackground(makeCardBg(t.specialKeyBg, t.accentSecondary, 7));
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
        if (statusBadge == null) return;
        RedlineTheme t = prefs.getTheme();
        boolean enabled = isImeEnabled();
        boolean selected = isImeSelected();

        if (selected) {
            statusBadge.setText("● ACTIVE");
            statusBadge.setTextColor(0xFF00E676);
            statusBadge.setBackground(makeCardBg(0xFF082214, 0xFF00E676, 6));
        } else if (enabled) {
            statusBadge.setText("◐ ENABLED");
            statusBadge.setTextColor(t.accentSecondary);
            statusBadge.setBackground(makeCardBg(0xFF261C07, t.accentSecondary, 6));
        } else {
            statusBadge.setText("○ SETUP");
            statusBadge.setTextColor(t.accentPrimary);
            statusBadge.setBackground(makeCardBg(0xFF280B10, t.accentPrimary, 6));
        }
    }

    private void addSectionHeader(LinearLayout parent, String text, RedlineTheme t) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(t.accentPrimary);
        tv.setTextSize(11.5f);
        tv.setTypeface(MONO_BOLD);
        tv.setPadding(px(2), px(14), 0, px(7));
        parent.addView(tv);
    }

    private LinearLayout makeCardContainer(RedlineTheme t) {
        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setPadding(px(12), px(10), px(12), px(10));
        ll.setBackground(makeCardBg(t.keyBg, t.keyBorder, 8));
        return ll;
    }

    private interface IntConsumer { void accept(int v); }
    private interface BoolConsumer { void accept(boolean v); }

    private void addSliderRow(LinearLayout parent, String label, int current, int min, int max,
                              String unit, RedlineTheme t, IntConsumer onChange) {
        int clamped = Math.max(min, Math.min(max, current));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, px(4), 0, px(8));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(t.primaryText);
        tv.setTextSize(13.5f);
        top.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView valTv = new TextView(this);
        valTv.setText(clamped + unit);
        valTv.setTextColor(t.accentSecondary);
        valTv.setTextSize(13f);
        valTv.setTypeface(MONO_BOLD);
        top.addView(valTv);
        row.addView(top);

        SeekBar bar = new SeekBar(this);
        bar.setMax(max - min);
        bar.setProgress(clamped - min);
        bar.setThumbTintList(ColorStateList.valueOf(t.accentPrimary));
        bar.setProgressTintList(ColorStateList.valueOf(t.accentPrimary));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(t.keyBorder));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int v = min + progress;
                valTv.setText(v + unit);
                if (fromUser) onChange.accept(v);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        row.addView(bar);
        parent.addView(row);
    }

    private void addToggleRow(LinearLayout parent, String title, String subtitle, boolean checked,
                              RedlineTheme t, BoolConsumer onChange) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, px(6), 0, px(6));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextColor(t.primaryText);
        tv.setTextSize(13.5f);
        texts.addView(tv);

        TextView sub = new TextView(this);
        sub.setText(subtitle);
        sub.setTextColor(0xFF9EA3B8);
        sub.setTextSize(11.5f);
        texts.addView(sub);

        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Switch sw = new Switch(this);
        sw.setChecked(checked);
        int[][] states = new int[][]{
                new int[]{android.R.attr.state_checked},
                new int[]{}
        };
        sw.setThumbTintList(new ColorStateList(states, new int[]{t.accentPrimary, 0xFFB0B4C8}));
        sw.setTrackTintList(new ColorStateList(states, new int[]{
                RedlineTheme.withAlpha(t.accentPrimary, 120),
                t.keyBorder
        }));
        sw.setOnCheckedChangeListener((btn, isChecked) -> onChange.accept(isChecked));
        row.addView(sw);

        row.setOnClickListener(v -> sw.toggle());
        parent.addView(row);
    }

    private Button makeActionButton(String label, int bg, int fg, int stroke) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextColor(fg);
        b.setTextSize(12f);
        b.setTypeface(MONO_BOLD);
        b.setBackground(makeCardBg(bg, stroke, 7));
        b.setAllCaps(false);
        return b;
    }

    private View makeSwatch(int fill, int stroke) {
        View v = new View(this);
        v.setBackground(makeCardBg(fill, stroke, 4));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(16), px(24));
        lp.rightMargin = px(3);
        v.setLayoutParams(lp);
        return v;
    }

    private GradientDrawable makeCardBg(int fill, int stroke, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setStroke(px(1), stroke);
        d.setCornerRadius(px(radiusDp));
        return d;
    }

    private int px(int v) {
        return Math.round(v * dp);
    }
}
