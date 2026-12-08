package dev.redline.keyboard;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Build;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewParent;

/**
 * Live, tappable WYSIWYG mini keyboard for Settings ▸ Key Studio (v5.0.0 OMEGA).
 * Shares the real KeySkin and RedlineDeckFx renderers with pure GPU-native halo drawing (zero setShadowLayer).
 */
final class KeySkinPreview extends View {
    private static final String[] LABELS = {"Q", "W", "E", "R", "T", "Y", "⇧", "SPACE", "⏎"};
    private static final String[] HINTS = {"1", "2", "3", "4", "5", "6", null, null, null};
    private static final float[] WEIGHTS = {1f, 1f, 1f, 1f, 1f, 1f, 1.4f, 3.2f, 1.4f};

    private final RedlinePrefs prefs;
    private final float dp;
    private final KeySkin skin;
    private final RedlineDeckFx deckFx;
    private final RectF railRect = new RectF();
    private final RectF[] rects = new RectF[LABELS.length];
    private final RectF[] keyFaces = new RectF[LABELS.length];
    private final Path[] keyPaths = new Path[LABELS.length];
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bgPaint = new Paint();
    private final Paint.FontMetrics fm = new Paint.FontMetrics();

    private RedlineTheme theme;
    private int radiusDp;
    private int pressed = -1;
    private int released = -1;
    private long releasedAt;
    private long lastFrameMs = 0L;
    private float neon;
    private float fontScale = 1.0f;
    private float opticalScale = 1.0f;
    private float baselineShift = 0.0f;
    private boolean showHints = true;
    private float heightScale = 1f;
    private long pulseAt = 0L;
    private static final long PULSE_MS = 560L;
    private final Paint pulsePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Runnable sweepWakeRunnable = new Runnable() {
        @Override
        public void run() {
            if (isAttachedToWindow() && getVisibility() == VISIBLE && getWindowVisibility() == VISIBLE) {
                invalidate();
            }
        }
    };

    KeySkinPreview(Context context, RedlinePrefs prefs) {
        super(context);
        this.prefs = prefs;
        this.dp = context.getResources().getDisplayMetrics().density;
        this.skin = new KeySkin(dp);
        this.deckFx = new RedlineDeckFx(dp);
        for (int i = 0; i < LABELS.length; i++) {
            rects[i] = new RectF();
            keyFaces[i] = new RectF();
            keyPaths[i] = new Path();
        }
        text.setTextAlign(Paint.Align.CENTER);
        hintPaint.setTextAlign(Paint.Align.RIGHT);
        setContentDescription("Key style preview. Tap a key to test the press effect and reactive energy field.");
        refresh();
    }

    void refresh() {
        skin.load(prefs);
        deckFx.load(prefs);
        theme = prefs.getResolvedTheme(getContext()); // A1: unified theme (custom accent + skin + top bar)
        if (theme != null) { // ── A3: motion ── theme tokens for press FX + holo texture
            skin.fxAltColor = theme.accentSecondary;
            skin.fxPrimaryColor = theme.accentPrimary;
            skin.fxCoreColor = theme.neonCore;
        }
        radiusDp = prefs.getKeyRadiusDp();
        neon = prefs.getNeonIntensity() / 100f;
        showHints = prefs.isSkinHints();
        fontScale = prefs.getFontScalePct() / 100f;

        // Hero preview follows the real key height (32..72dp, 46dp = 1.0)
        float hs = Math.max(0.7f, Math.min(1.56f, prefs.getKeyHeightDp() / 46f));
        if (Math.abs(hs - heightScale) > 0.005f) {
            heightScale = hs;
            requestLayout();
        }
        // Scan-line pulse so every settings change visibly "lands" in the preview
        pulseAt = android.animation.ValueAnimator.areAnimatorsEnabled() ? SystemClock.uptimeMillis() : 0L;

        String fontId = prefs.getFontId();
        int keyWeight = prefs.getKeyWeight();
        Typeface tf = RedlineFonts.load(getContext(), fontId, keyWeight);
        RedlineFonts.FontOption opt = RedlineFonts.findById(fontId);
        opticalScale = (opt != null) ? opt.opticalScale : 1.0f;
        baselineShift = (opt != null) ? opt.baselineShift : 0.0f;

        boolean heavyFakeBold = keyWeight == 2
                && (opt == null || !opt.isHeavyWeight)
                && (Build.VERSION.SDK_INT < 28 || tf.getWeight() < 850);
        text.setTypeface(tf);
        text.setFakeBoldText(heavyFakeBold);
        hintPaint.setTypeface(tf);

        removeCallbacks(sweepWakeRunnable);
        invalidate();
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int w = MeasureSpec.getSize(widthSpec);
        setMeasuredDimension(w, Math.round(122f * dp * heightScale));
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        skin.setViewWidth(w);
        railRect.set(0f, 0f, w, 4f * dp);
        float pad = 6f * dp, gap = 5f * dp;
        float topOffset = 5f * dp;
        float rowH = (h - topOffset - pad * 2f - gap) / 2f;
        layoutRow(0, 6, pad, topOffset + pad, w - pad, rowH, gap);
        layoutRow(6, 9, pad, topOffset + pad + rowH + gap, w - pad, rowH, gap);
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(sweepWakeRunnable);
        deckFx.clearTransients();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility != VISIBLE) {
            removeCallbacks(sweepWakeRunnable);
            deckFx.clearTransients();
        } else if (skin.animates() || deckFx.animatesBackdrop()) {
            invalidate();
        }
    }

    private void layoutRow(int from, int to, float left, float top, float right, float h, float gap) {
        float total = 0f;
        for (int i = from; i < to; i++) total += WEIGHTS[i];
        float unit = (right - left - gap * (to - from - 1)) / total;
        float x = left;
        for (int i = from; i < to; i++) {
            float w = unit * WEIGHTS[i];
            rects[i].set(x, top, x + w, top + h);
            x += w + gap;
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int a = e.getActionMasked();
        ViewParent parent = getParent();
        if (a == MotionEvent.ACTION_DOWN) {
            int idx = hit(e.getX(), e.getY());
            pressed = idx;
            if (idx >= 0) {
                if (theme != null) {
                    int accent = skin.accentColor != 0 ? skin.accentColor : theme.accentPrimary;
                    deckFx.onKeyImpact(rects[idx].centerX(), rects[idx].centerY(),
                            accent, theme.accentSecondary, neon, SystemClock.uptimeMillis(), idx == 8 || idx == 7);
                }
                if (parent != null) parent.requestDisallowInterceptTouchEvent(true);
                invalidate();
                return true;
            }
            return false;
        }
        if (a == MotionEvent.ACTION_MOVE) {
            int idx = hit(e.getX(), e.getY());
            if (idx != pressed) {
                if (pressed >= 0 && idx < 0) {
                    released = pressed;
                    releasedAt = SystemClock.uptimeMillis();
                }
                pressed = idx;
                invalidate();
            }
            return true;
        }
        if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
            boolean hadPress = pressed >= 0;
            if (hadPress) {
                released = pressed;
                releasedAt = SystemClock.uptimeMillis();
                pressed = -1;
            }
            if (parent != null) parent.requestDisallowInterceptTouchEvent(false);
            if (a == MotionEvent.ACTION_UP && hadPress) performClick();
            invalidate();
            return true;
        }
        return super.onTouchEvent(e);
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    private int hit(float x, float y) {
        for (int i = 0; i < rects.length; i++) {
            if (rects[i].contains(x, y)) return i;
        }
        return -1;
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0 || theme == null) return;

        long now = SystemClock.uptimeMillis();
        float dt = (lastFrameMs > 0L)
                ? Math.min(0.05f, Math.max(0.001f, (now - lastFrameMs) / 1000f))
                : 0.00833f;
        lastFrameMs = now;

        skin.beginFrame(now, w);
        deckFx.step(dt);

        bgPaint.setColor(theme.deckBg);
        c.drawRect(0, 0, w, h, bgPaint);

        // Live OMEGA Deck Backdrop + Reactive Energy Field Underlay + Top Cadence Rail
        deckFx.drawBackdrop(c, 0f, 3f * dp, w, h, theme, neon, now);
        deckFx.drawReactiveUnderlay(c, neon);
        deckFx.drawCadenceRail(c, railRect, theme, neon, false, false);

        int accent = skin.accentColor != 0 ? skin.accentColor : theme.accentPrimary;
        float glow = 0f;
        if (released >= 0) {
            glow = 1f - (now - releasedAt) / (float) skin.afterglowMs();
            if (glow <= 0f) {
                glow = 0f;
                released = -1;
            }
        }

        float radius = radiusDp * dp;
        boolean inKeyFx = (skin.pressFx == KeySkin.FX_DISCHARGE
                || skin.pressFx == KeySkin.FX_FLASH
                || skin.pressFx == KeySkin.FX_IMPLODE);
        boolean overlayFx = (skin.pressFx == KeySkin.FX_RIPPLE
                || skin.pressFx == KeySkin.FX_BURST
                || skin.pressFx == KeySkin.FX_RING
                || skin.pressFx == KeySkin.FX_GLITCH
                || skin.pressFx == KeySkin.FX_SHATTER
                || skin.pressFx == KeySkin.FX_SHOCKWAVE
                || skin.pressFx == KeySkin.FX_PRISM_SPLIT
                || skin.pressFx == KeySkin.FX_ARC_BOLT);

        for (int i = 0; i < LABELS.length; i++) {
            boolean isPressed = (i == pressed);
            boolean special = (i >= 6 && i != 7);
            boolean action = (i == 8);
            int bg;
            if (action) {
                bg = isPressed
                        ? KeySkin.darker(theme.actionKeyBg, theme.isLight ? 0.82f : 0.72f)
                        : theme.actionKeyBg;
            } else if (isPressed) {
                bg = theme.keyPressedBg;
            } else if (special) {
                bg = skin.specialColor != 0 ? skin.specialColor : theme.specialKeyBg;
            } else {
                bg = skin.fillColor != 0 ? skin.fillColor : theme.keyBg;
            }

            int border;
            if (action && isPressed) {
                border = theme.neonCore;
            } else if (isPressed || action) {
                border = accent;
            } else {
                border = theme.keyBorder;
            }

            RectF face = keyFaces[i];
            Path path = keyPaths[i];
            face.set(rects[i]);
            skin.drawBody(c, face, path, radius, bg, border, isPressed, isPressed, accent, theme.keyEdgeBg, neon, now);

            float ag = (i == released) ? glow : 0f;
            if (inKeyFx && (isPressed || ag > 0f)) {
                skin.drawPress(c, path, face, isPressed, isPressed ? 1f : ag, accent);
            }

            // Effective background luminance for WCAG contrast guard (TX_RIMLIGHT & custom fill swatches)
            int contrastBg = skin.effectiveFillColor(bg, accent, isPressed);
            boolean needContrastGuard = (skin.texture == KeySkin.TX_RIMLIGHT)
                    || (skin.fillColor != 0)
                    || (skin.specialColor != 0);
            int labelCol;
            if (action) {
                labelCol = (skin.texture == KeySkin.TX_RIMLIGHT)
                        ? RedlineTheme.ensureContrast(theme.actionKeyText, contrastBg, 4.5)
                        : theme.actionKeyText;
            } else if (skin.labelColor != 0) {
                labelCol = skin.labelColor;
            } else {
                int baseText = (i == 7) ? theme.hintText : theme.primaryText;
                labelCol = needContrastGuard
                        ? RedlineTheme.ensureContrast(baseText, contrastBg, 4.5)
                        : baseText;
            }

            // Top-right alt-symbol hint ("1".."6") so typography & hint contrast are previewed live
            if (showHints && HINTS[i] != null && face.height() >= 24f * dp) {
                int hintCol = needContrastGuard
                        ? RedlineTheme.ensureContrast(theme.hintText, contrastBg, 3.5)
                        : theme.hintText;
                hintPaint.setColor(hintCol);
                hintPaint.setTextSize(8.5f * dp * Math.min(1.15f, fontScale));
                c.drawText(HINTS[i], face.right - 3.5f * dp, face.top + 9.5f * dp, hintPaint);
            }

            float baseSize = (LABELS[i].length() > 2 ? 10.5f : 16.5f) * dp * fontScale * opticalScale;
            float maxHSize = face.height() * 0.56f;
            float textSize = Math.min(baseSize, Math.max(8f * dp, maxHSize));
            text.setTextSize(textSize);
            text.getFontMetrics(fm);
            float baselineY = face.centerY() - (fm.ascent + fm.descent) * 0.5f + textSize * baselineShift;

            // GPU-native translucent stroke halo (eliminates slow software setShadowLayer Gaussian blur!)
            boolean applyGlow = (isPressed || action) && neon > 0.1f && !theme.isLight;
            if (applyGlow) {
                text.setStyle(Paint.Style.STROKE);
                text.setStrokeWidth(2.6f * dp);
                text.setColor(RedlineTheme.withAlpha(accent, Math.round(96 * neon)));
                c.drawText(LABELS[i], face.centerX(), baselineY, text);
                text.setStyle(Paint.Style.FILL);
            }
            text.setColor(labelCol);
            c.drawText(LABELS[i], face.centerX(), baselineY, text);
        }

        if (overlayFx) {
            if (released >= 0 && released < LABELS.length && released != pressed && glow > 0f) {
                skin.drawPress(c, keyPaths[released], keyFaces[released], false, glow, accent);
            }
            if (pressed >= 0 && pressed < LABELS.length) {
                skin.drawPress(c, keyPaths[pressed], keyFaces[pressed], true, 1f, accent);
            }
        }

        deckFx.drawSparksOverlay(c, neon);

        boolean pulsing = false;
        if (pulseAt > 0L) {
            float pt = (now - pulseAt) / (float) PULSE_MS;
            if (pt >= 1f) {
                pulseAt = 0L;
            } else {
                pulsing = true;
                // ease-out sweep band + fading rim
                float e = 1f - (1f - pt) * (1f - pt) * (1f - pt);
                float y = e * h;
                float band = 18f * dp;
                pulsePaint.setStyle(Paint.Style.FILL);
                pulsePaint.setShader(new android.graphics.LinearGradient(0, y - band, 0, y,
                        RedlineTheme.withAlpha(accent, 0), RedlineTheme.withAlpha(accent, Math.round(90 * (1f - pt))),
                        android.graphics.Shader.TileMode.CLAMP));
                c.drawRect(0, Math.max(0f, y - band), w, y, pulsePaint);
                pulsePaint.setShader(null);
                pulsePaint.setColor(RedlineTheme.withAlpha(theme.neonCore, Math.round(200 * (1f - pt))));
                c.drawRect(0, y - 1f * dp, w, y + 0.5f * dp, pulsePaint);
                pulsePaint.setStyle(Paint.Style.STROKE);
                pulsePaint.setStrokeWidth(2f * dp);
                pulsePaint.setColor(RedlineTheme.withAlpha(accent, Math.round(150 * (1f - pt))));
                c.drawRect(dp, dp, w - dp, h - dp, pulsePaint);
            }
        }

        // Only continue animating when attached, visible, and actively changing pixels
        if (isAttachedToWindow() && getVisibility() == VISIBLE && getWindowVisibility() == VISIBLE) {
            boolean needsContinuous = (released >= 0) || pulsing
                    || deckFx.animatesBackdrop()
                    || deckFx.hasActiveTransients()
                    || (pressed >= 0 && (skin.pressFx == KeySkin.FX_GLITCH || skin.pressFx == KeySkin.FX_ARC_BOLT));
            if (needsContinuous) {
                postInvalidateOnAnimation();
            } else if (skin.animates()) {
                if (skin.isSweepIdle(now)) {
                    removeCallbacks(sweepWakeRunnable);
                    postDelayed(sweepWakeRunnable, skin.nextSweepWakeMs(now));
                } else {
                    postInvalidateOnAnimation();
                }
            }
        }
    }
}
