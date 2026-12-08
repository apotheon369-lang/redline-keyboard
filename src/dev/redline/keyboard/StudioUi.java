package dev.redline.keyboard;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.OvershootInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

/**
 * Settings Studio chrome kit: Sith palette tokens, motion tokens and custom-drawn controls
 * (glow cards, neon slider with value bubble, spring toggle, segmented picker, animated tab strip).
 *
 * Everything here is plain Views + Canvas. Text colours are chosen for >= 4.5:1 contrast on
 * {@link #SURFACE}/{@link #OBSIDIAN}; every interactive control is at least 48dp tall.
 */
final class StudioUi {

    private StudioUi() {}

    // ---- Sith palette (settings chrome) ----
    static final int OBSIDIAN = 0xFF060002;
    static final int SURFACE = 0xFF0D0307;      // card fill
    static final int SURFACE_HI = 0xFF170710;   // raised control fill
    static final int TRACK = 0xFF2A0C15;        // inactive slider / toggle track
    static final int CRIMSON = 0xFFFF1E3C;      // 5.4:1 on OBSIDIAN
    static final int CRIMSON_HI = 0xFFFF2A44;
    static final int CRIMSON_DEEP = 0xFF7A0A1C; // selected fill behind pink-white text (8:1)
    static final int PINK = 0xFFFFE8EC;         // primary text
    static final int MUTED = 0xFFC7A6AE;        // secondary text, ~9:1 on SURFACE
    static final int VIOLET = 0xFFB388FF;       // values, ~7:1 on SURFACE
    static final int HAIRLINE = 0x73FF1E3C;     // crimson hairline borders

    // ---- Motion tokens ----
    static final int DUR_FAST = 140;
    static final int DUR_ENTER = 240;
    static final int STAGGER_MS = 28;
    /** cubic-bezier(0.2, 0.8, 0.2, 1) — decisive ease-out. */
    static final PathInterpolator EASE_OUT = new PathInterpolator(0.2f, 0.8f, 0.2f, 1f);

    static boolean motionOn() {
        return ValueAnimator.areAnimatorsEnabled();
    }

    static int alpha(int color, int a) {
        return (Math.max(0, Math.min(255, a)) << 24) | (color & 0x00FFFFFF);
    }

    static int lerpColor(int a, int b, float t) {
        float u = Math.max(0f, Math.min(1f, t));
        return Color.argb(
                Math.round(Color.alpha(a) + (Color.alpha(b) - Color.alpha(a)) * u),
                Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * u),
                Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * u),
                Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * u));
    }

    /** Staggered fade + rise for every visible child (180–260ms, ease-out). */
    static void staggerIn(ViewGroup container, float dp) {
        if (container == null) return;
        int n = 0;
        for (int i = 0; i < container.getChildCount(); i++) {
            View v = container.getChildAt(i);
            if (v.getVisibility() != View.VISIBLE) continue;
            enter(v, n++, dp);
        }
    }

    static void enter(View v, int index, float dp) {
        v.animate().cancel();
        if (!motionOn()) {
            v.setAlpha(1f);
            v.setTranslationY(0f);
            return;
        }
        v.setAlpha(0f);
        v.setTranslationY(14f * dp);
        v.animate().alpha(1f).translationY(0f)
                .setStartDelay(Math.min(index, 9) * (long) STAGGER_MS)
                .setDuration(DUR_ENTER - Math.min(index, 4) * 15L)
                .setInterpolator(EASE_OUT)
                .start();
    }

    /** Tactile press: quick scale-down on touch, springy release. Never consumes the event. */
    static void attachPress(View v, float pressedScale) {
        v.setOnTouchListener((view, e) -> {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) {
                if (motionOn()) {
                    view.animate().scaleX(pressedScale).scaleY(pressedScale)
                            .setStartDelay(0).setDuration(DUR_FAST).setInterpolator(EASE_OUT).start();
                }
            } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                if (motionOn()) {
                    view.animate().scaleX(1f).scaleY(1f).setStartDelay(0).setDuration(260)
                            .setInterpolator(new OvershootInterpolator(2.4f)).start();
                } else {
                    view.setScaleX(1f);
                    view.setScaleY(1f);
                }
            }
            return false;
        });
    }

    static GradientDrawable pill(int fill, int stroke, float radiusPx, float strokePx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radiusPx);
        if (stroke != 0) d.setStroke(Math.max(1, Math.round(strokePx)), stroke);
        return d;
    }

    // =========================================================================
    // Glow card: chamfered obsidian slab, crimson hairline, soft outer glow, top sheen
    // =========================================================================

    static final class GlowCard extends Drawable {
        private final float dp;
        private final int fill;
        private final int border;
        private final int glow;
        private final float cut;
        private final boolean hero;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private Shader sheen;
        private int alpha = 255;

        GlowCard(float dp, int fill, int border, int glow, boolean hero) {
            this.dp = dp;
            this.fill = fill;
            this.border = border;
            this.glow = glow;
            this.hero = hero;
            this.cut = (hero ? 14f : 10f) * dp;
        }

        /** Space the glow occupies outside the slab; card content padding must exceed this. */
        static float inset(float dp) {
            return 4f * dp;
        }

        @Override
        protected void onBoundsChange(Rect b) {
            float in = inset(dp);
            float l = b.left + in, t = b.top + in, r = b.right - in, bt = b.bottom - in;
            float c = Math.min(cut, Math.min(r - l, bt - t) * 0.3f);
            path.reset();
            path.moveTo(l, t);
            path.lineTo(r - c, t);
            path.lineTo(r, t + c);
            path.lineTo(r, bt);
            path.lineTo(l + c * 0.6f, bt);
            path.lineTo(l, bt - c * 0.6f);
            path.close();
            sheen = new LinearGradient(0, t, 0, t + Math.max(1f, (bt - t) * 0.45f),
                    alpha(border, hero ? 46 : 28), 0x00000000, Shader.TileMode.CLAMP);
        }

        @Override
        public void draw(Canvas c) {
            Rect b = getBounds();
            if (b.isEmpty()) return;
            float a = alpha / 255f;
            // Outer glow: three soft strokes, widest/faintest first (GPU-friendly, no blur masks)
            p.setShader(null);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeJoin(Paint.Join.MITER);
            float[] widths = {7f, 4.5f, 2.4f};
            int[] alphas = hero ? new int[]{22, 40, 70} : new int[]{12, 22, 42};
            for (int i = 0; i < widths.length; i++) {
                p.setStrokeWidth(widths[i] * dp);
                p.setColor(alpha(glow, Math.round(alphas[i] * a)));
                c.drawPath(path, p);
            }
            // Slab
            p.setStyle(Paint.Style.FILL);
            p.setColor(alpha(fill, Math.round(Color.alpha(fill) * a)));
            c.drawPath(path, p);
            p.setShader(sheen);
            p.setAlpha(alpha);
            c.drawPath(path, p);
            p.setShader(null);
            // Hairline
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1f, dp));
            p.setColor(alpha(border, Math.round(Color.alpha(border) * a)));
            c.drawPath(path, p);
            // Hot accent tick on the top-left edge
            float in = inset(dp);
            p.setStyle(Paint.Style.FILL);
            p.setColor(alpha(CRIMSON_HI, Math.round(255 * a)));
            c.drawRect(b.left + in, b.top + in - 0.5f * dp, b.left + in + (hero ? 56f : 28f) * dp,
                    b.top + in + 1.5f * dp, p);
        }

        @Override public void setAlpha(int a) { alpha = a; invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter f) { p.setColorFilter(f); invalidateSelf(); }
        @SuppressWarnings("deprecation")
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    // =========================================================================
    // Neon slider: thick track, glowing thumb, live value bubble while dragging
    // =========================================================================

    static final class NeonSlider extends SeekBar {
        private final float dp;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private int min;
        private String unit = "";
        private float bubble;
        private ValueAnimator bubbleAnim;

        NeonSlider(Context ctx, float dp) {
            super(ctx);
            this.dp = dp;
            setBackground(null);
            setProgressDrawable(new ColorDrawable(0));
            GradientDrawable thumb = new GradientDrawable();
            thumb.setShape(GradientDrawable.OVAL);
            thumb.setColor(0);
            thumb.setSize(Math.round(24 * dp), Math.round(24 * dp));
            setThumb(thumb);
            setSplitTrack(false);
            setPadding(Math.round(16 * dp), 0, Math.round(16 * dp), 0);
            tp.setTextAlign(Paint.Align.CENTER);
            tp.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
            tp.setTextSize(12f * dp);
        }

        void setValueFormat(int min, String unit) {
            this.min = min;
            this.unit = unit == null ? "" : unit;
            invalidate();
        }

        @Override
        protected synchronized void onMeasure(int wSpec, int hSpec) {
            int w = View.getDefaultSize(getSuggestedMinimumWidth(), wSpec);
            setMeasuredDimension(w, Math.round(60f * dp));
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (!isEnabled()) return false;
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) animateBubble(1f);
            else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) animateBubble(0f);
            return super.onTouchEvent(e);
        }

        private void animateBubble(float target) {
            if (bubbleAnim != null) bubbleAnim.cancel();
            if (!motionOn()) {
                bubble = target;
                invalidate();
                return;
            }
            bubbleAnim = ValueAnimator.ofFloat(bubble, target);
            bubbleAnim.setDuration(target > 0f ? 180 : 220);
            bubbleAnim.setInterpolator(target > 0f ? new OvershootInterpolator(1.8f) : EASE_OUT);
            bubbleAnim.addUpdateListener(va -> {
                bubble = (float) va.getAnimatedValue();
                invalidate();
            });
            bubbleAnim.start();
        }

        @Override
        protected synchronized void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            if (w <= 0) return;
            float left = getPaddingLeft(), right = w - getPaddingRight();
            float cy = h - 18f * dp;
            int max = Math.max(1, getMax());
            float frac = Math.max(0f, Math.min(1f, getProgress() / (float) max));
            float tx = left + frac * (right - left);
            float th = 3.5f * dp;

            // Track
            p.setShader(null);
            p.setStyle(Paint.Style.FILL);
            p.setColor(TRACK);
            r.set(left, cy - th, right, cy + th);
            c.drawRoundRect(r, th, th, p);
            // Detents for small ranges
            if (max <= 12) {
                p.setColor(alpha(PINK, 70));
                for (int i = 0; i <= max; i++) {
                    float x = left + (right - left) * i / (float) max;
                    c.drawCircle(x, cy, 1.3f * dp, p);
                }
            }
            // Active fill + glow
            if (tx > left + 0.5f) {
                p.setColor(alpha(CRIMSON, 40));
                r.set(left - 2f * dp, cy - th - 3f * dp, tx + 2f * dp, cy + th + 3f * dp);
                c.drawRoundRect(r, th + 3f * dp, th + 3f * dp, p);
                p.setShader(new LinearGradient(left, 0, Math.max(left + 1f, tx), 0,
                        CRIMSON_DEEP, CRIMSON_HI, Shader.TileMode.CLAMP));
                r.set(left, cy - th, tx, cy + th);
                c.drawRoundRect(r, th, th, p);
                p.setShader(null);
            }
            // Thumb: halo, crimson ring, obsidian core, pink pip
            boolean active = isPressed() || bubble > 0.02f;
            float rad = (10f + 2.5f * bubble) * dp;
            p.setColor(alpha(CRIMSON, Math.round(36 + 50 * bubble)));
            c.drawCircle(tx, cy, rad + (6f + 6f * bubble) * dp, p);
            p.setColor(active ? CRIMSON_HI : CRIMSON);
            c.drawCircle(tx, cy, rad, p);
            p.setColor(OBSIDIAN);
            c.drawCircle(tx, cy, rad - 3f * dp, p);
            p.setColor(PINK);
            c.drawCircle(tx, cy, 2.4f * dp, p);
            if (isFocused()) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(2f * dp);
                p.setColor(VIOLET);
                c.drawCircle(tx, cy, rad + 4f * dp, p);
                p.setStyle(Paint.Style.FILL);
            }
            // Value bubble
            if (bubble > 0.02f) {
                String label = (min + getProgress()) + unit;
                float tw = tp.measureText(label);
                float bw = Math.max(36f * dp, tw + 18f * dp);
                float bh = 24f * dp * Math.min(1.1f, bubble);
                float by = cy - rad - 8f * dp - bh;
                float bx = Math.max(bw / 2f, Math.min(w - bw / 2f, tx));
                int a = Math.round(255 * Math.min(1f, bubble));
                p.setColor(alpha(CRIMSON, Math.round(a * 0.35f)));
                r.set(bx - bw / 2f - 2f * dp, by - 2f * dp, bx + bw / 2f + 2f * dp, by + bh + 2f * dp);
                c.drawRoundRect(r, 8f * dp, 8f * dp, p);
                p.setColor(alpha(CRIMSON_DEEP, a));
                r.set(bx - bw / 2f, by, bx + bw / 2f, by + bh);
                c.drawRoundRect(r, 6f * dp, 6f * dp, p);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(Math.max(1f, dp));
                p.setColor(alpha(CRIMSON_HI, a));
                c.drawRoundRect(r, 6f * dp, 6f * dp, p);
                p.setStyle(Paint.Style.FILL);
                tp.setColor(alpha(PINK, a));
                tp.setTextSize(12f * dp * Math.min(1f, bubble));
                c.drawText(label, bx, by + bh / 2f - (tp.ascent() + tp.descent()) / 2f, tp);
            }
        }
    }

    // =========================================================================
    // Spring toggle: CompoundButton (Switch semantics for TalkBack) with overshoot knob
    // =========================================================================

    static final class SpringToggle extends CompoundButton {
        private final float dp;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private float pos;
        private ValueAnimator anim;

        SpringToggle(Context ctx, float dp) {
            super(ctx);
            this.dp = dp;
            setButtonDrawable(null);
            setBackground(null);
            setClickable(true);
            setFocusable(true);
            pos = isChecked() ? 1f : 0f;
        }

        @Override
        protected void onMeasure(int wSpec, int hSpec) {
            setMeasuredDimension(Math.round(64f * dp), Math.round(48f * dp));
        }

        @Override
        public void setChecked(boolean checked) {
            boolean changed = checked != isChecked();
            super.setChecked(checked);
            float target = checked ? 1f : 0f;
            if (anim != null) anim.cancel();
            if (!changed || dp == 0f || !isAttachedToWindow() || !motionOn()) {
                pos = target;
                invalidate();
                return;
            }
            anim = ValueAnimator.ofFloat(pos, target);
            anim.setDuration(320);
            anim.setInterpolator(new OvershootInterpolator(2.6f));
            anim.addUpdateListener(va -> {
                pos = (float) va.getAnimatedValue();
                invalidate();
            });
            anim.start();
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        }

        @Override
        protected void drawableStateChanged() {
            super.drawableStateChanged();
            invalidate();
        }

        @Override
        public CharSequence getAccessibilityClassName() {
            return Switch.class.getName();
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            float tw = 52f * dp, th = 30f * dp;
            float l = (w - tw) / 2f, t = (h - th) / 2f;
            float k = Math.max(0f, Math.min(1f, pos));
            r.set(l, t, l + tw, t + th);
            if (k > 0.01f) {
                p.setStyle(Paint.Style.FILL);
                p.setColor(alpha(CRIMSON, Math.round(46 * k)));
                r.inset(-4f * dp, -4f * dp);
                c.drawRoundRect(r, th, th, p);
                r.inset(4f * dp, 4f * dp);
            }
            p.setStyle(Paint.Style.FILL);
            p.setColor(lerpColor(TRACK, CRIMSON_DEEP, k));
            c.drawRoundRect(r, th / 2f, th / 2f, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1f, 1.2f * dp));
            p.setColor(lerpColor(0xFF6A2C3A, CRIMSON_HI, k));
            c.drawRoundRect(r, th / 2f, th / 2f, p);
            if (isFocused()) {
                p.setColor(VIOLET);
                p.setStrokeWidth(2f * dp);
                r.inset(-3f * dp, -3f * dp);
                c.drawRoundRect(r, th, th, p);
            }
            // Knob (pos may overshoot slightly past the ends — that is the spring)
            float kr = (isPressed() ? 12.5f : 11f) * dp;
            float travel = tw - 2f * (th / 2f);
            float cx = l + th / 2f + travel * pos;
            float cy = t + th / 2f;
            p.setStyle(Paint.Style.FILL);
            p.setColor(0x66000000);
            c.drawCircle(cx, cy + 1.5f * dp, kr, p);
            p.setColor(lerpColor(MUTED, PINK, k));
            c.drawCircle(cx, cy, kr, p);
            p.setColor(lerpColor(0xFF3A1820, CRIMSON, k));
            c.drawCircle(cx, cy, 3.2f * dp, p);
        }
    }

    // =========================================================================
    // Indicator row: shared base for the segmented picker and the studio tab strip
    // =========================================================================

    interface OnPick { void pick(int index); }

    static class IndicatorRow extends LinearLayout {
        protected final float dp;
        protected final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        protected final RectF r = new RectF();
        protected int selected = -1;
        protected float indL = -1f, indR = -1f;
        private ValueAnimator anim;
        protected boolean dimmed;

        IndicatorRow(Context ctx, float dp) {
            super(ctx);
            this.dp = dp;
            setWillNotDraw(false);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
        }

        void setDimmed(boolean d) {
            dimmed = d;
            invalidate();
        }

        void moveIndicator(int index, boolean animate) {
            selected = index;
            View child = (index >= 0 && index < getChildCount()) ? getChildAt(index) : null;
            if (child == null || child.getWidth() == 0) {
                post(() -> snapIndicator());
                return;
            }
            float tl = child.getLeft(), tr = child.getRight();
            if (anim != null) anim.cancel();
            if (!animate || indL < 0f || !motionOn()) {
                indL = tl;
                indR = tr;
                invalidate();
                return;
            }
            final float sl = indL, sr = indR;
            anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(260);
            anim.setInterpolator(EASE_OUT);
            // Leading edge moves first, trailing edge follows: a stretchy, alive indicator
            final boolean right = tl > sl;
            anim.addUpdateListener(va -> {
                float f = (float) va.getAnimatedValue();
                float lead = Math.min(1f, f * 1.35f);
                float lag = f;
                indL = sl + (tl - sl) * (right ? lag : lead);
                indR = sr + (tr - sr) * (right ? lead : lag);
                invalidate();
            });
            anim.start();
        }

        private void snapIndicator() {
            View child = (selected >= 0 && selected < getChildCount()) ? getChildAt(selected) : null;
            if (child == null) return;
            indL = child.getLeft();
            indR = child.getRight();
            invalidate();
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r2, int b) {
            super.onLayout(changed, l, t, r2, b);
            if (changed) snapIndicator();
        }
    }

    /** Inline segmented picker (2–4 short options) with a sliding glowing selection. */
    static final class Segmented extends IndicatorRow {
        private final TextView[] items;
        private final String groupLabel;
        private final OnPick onPick;

        Segmented(Context ctx, float dp, String groupLabel, String[] labels, int sel, OnPick onPick) {
            super(ctx, dp);
            this.groupLabel = groupLabel;
            this.onPick = onPick;
            int pad = Math.round(3 * dp);
            setPadding(pad, pad, pad, pad);
            items = new TextView[labels.length];
            for (int i = 0; i < labels.length; i++) {
                final int idx = i;
                TextView tv = new TextView(ctx);
                tv.setText(labels[i]);
                tv.setGravity(Gravity.CENTER);
                tv.setTextSize(12.5f);
                tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                tv.setSingleLine(true);
                tv.setMinHeight(Math.round(44 * dp));
                tv.setPadding(Math.round(8 * dp), 0, Math.round(8 * dp), 0);
                tv.setClickable(true);
                tv.setFocusable(true);
                tv.setOnClickListener(v -> {
                    if (selected == idx) return;
                    select(idx, true);
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    if (this.onPick != null) this.onPick.pick(idx);
                });
                attachPress(tv, 0.94f);
                addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                items[i] = tv;
            }
            select(sel, false);
        }

        void select(int idx, boolean animate) {
            int s = Math.max(0, Math.min(items.length - 1, idx));
            for (int i = 0; i < items.length; i++) {
                boolean on = i == s;
                items[i].setTextColor(on ? PINK : MUTED);
                items[i].setSelected(on);
                String state = on ? "selected" : "not selected";
                items[i].setContentDescription(groupLabel + ": " + items[i].getText() + ", "
                        + (i + 1) + " of " + items.length);
                if (Build.VERSION.SDK_INT >= 30) items[i].setStateDescription(state);
                else items[i].setContentDescription(items[i].getContentDescription() + ", " + state);
            }
            moveIndicator(s, animate);
        }

        @Override
        protected void dispatchDraw(Canvas c) {
            float rad = 10f * dp;
            r.set(0, 0, getWidth(), getHeight());
            p.setStyle(Paint.Style.FILL);
            p.setColor(OBSIDIAN);
            c.drawRoundRect(r, rad, rad, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1f, dp));
            p.setColor(HAIRLINE);
            r.inset(0.5f * dp, 0.5f * dp);
            c.drawRoundRect(r, rad, rad, p);
            if (indR > indL) {
                r.set(indL, getPaddingTop(), indR, getHeight() - getPaddingBottom());
                float ir = rad - 3f * dp;
                p.setStyle(Paint.Style.FILL);
                p.setColor(alpha(CRIMSON, 50));
                r.inset(-2f * dp, -2f * dp);
                c.drawRoundRect(r, ir + 2f * dp, ir + 2f * dp, p);
                r.inset(2f * dp, 2f * dp);
                p.setColor(CRIMSON_DEEP);
                c.drawRoundRect(r, ir, ir, p);
                p.setStyle(Paint.Style.STROKE);
                p.setColor(CRIMSON_HI);
                c.drawRoundRect(r, ir, ir, p);
            }
            super.dispatchDraw(c);
        }
    }

    /** Bold studio tab strip: glowing slab + underline that stretches between tabs. */
    static final class TabStrip extends IndicatorRow {
        TabStrip(Context ctx, float dp) {
            super(ctx, dp);
        }

        @Override
        protected void dispatchDraw(Canvas c) {
            if (indR > indL) {
                float a = dimmed ? 0.35f : 1f;
                float top = getPaddingTop() + 4f * dp, bot = getHeight() - getPaddingBottom() - 4f * dp;
                r.set(indL, top, indR, bot);
                p.setStyle(Paint.Style.FILL);
                p.setColor(alpha(CRIMSON, Math.round(36 * a)));
                r.inset(-3f * dp, -3f * dp);
                c.drawRoundRect(r, 14f * dp, 14f * dp, p);
                r.inset(3f * dp, 3f * dp);
                p.setColor(alpha(CRIMSON_DEEP, Math.round(255 * a)));
                c.drawRoundRect(r, 11f * dp, 11f * dp, p);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(Math.max(1f, dp));
                p.setColor(alpha(CRIMSON_HI, Math.round(255 * a)));
                c.drawRoundRect(r, 11f * dp, 11f * dp, p);
                // Underline laser
                p.setStyle(Paint.Style.FILL);
                float inset = 14f * dp;
                p.setColor(alpha(CRIMSON_HI, Math.round(90 * a)));
                c.drawRect(indL + inset - 2f * dp, getHeight() - 5f * dp, indR - inset + 2f * dp, getHeight(), p);
                p.setColor(alpha(PINK, Math.round(255 * a)));
                c.drawRect(indL + inset, getHeight() - 3f * dp, indR - inset, getHeight() - 1f * dp, p);
            }
            super.dispatchDraw(c);
        }
    }
}
