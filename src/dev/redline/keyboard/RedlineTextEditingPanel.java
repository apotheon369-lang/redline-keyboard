package dev.redline.keyboard;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.os.Build;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.TextView;
import android.widget.ToggleButton;

final class RedlineTextEditingPanel extends ViewGroup {
    enum Action {
        BACK("↩", "Back to keyboard"),
        UP("↑", "Move cursor up", KeyEvent.KEYCODE_DPAD_UP),
        LEFT("←", "Move cursor left", KeyEvent.KEYCODE_DPAD_LEFT),
        SELECT("Select", "Selection mode"),
        RIGHT("→", "Move cursor right", KeyEvent.KEYCODE_DPAD_RIGHT),
        DOWN("↓", "Move cursor down", KeyEvent.KEYCODE_DPAD_DOWN),
        SELECT_ALL("Select all", "Select all", KeyEvent.KEYCODE_UNKNOWN, android.R.id.selectAll),
        COPY("Copy", "Copy", KeyEvent.KEYCODE_UNKNOWN, android.R.id.copy),
        CUT("Cut", "Cut", KeyEvent.KEYCODE_UNKNOWN, android.R.id.cut),
        PASTE("Paste", "Paste", KeyEvent.KEYCODE_UNKNOWN, android.R.id.paste),
        UNDO("Undo", "Undo", KeyEvent.KEYCODE_UNKNOWN, android.R.id.undo),
        REDO("Redo", "Redo", KeyEvent.KEYCODE_UNKNOWN, android.R.id.redo),
        START("Start", "Go to start of text", KeyEvent.KEYCODE_MOVE_HOME),
        END("End", "Go to end of text", KeyEvent.KEYCODE_MOVE_END),
        WORD_LEFT("W←", "Move left one word", KeyEvent.KEYCODE_DPAD_LEFT),
        WORD_RIGHT("W→", "Move right one word", KeyEvent.KEYCODE_DPAD_RIGHT),
        DELETE("⌫", "Backspace");

        final String label;
        final String description;
        final int keyCode;
        final int contextAction;

        Action(String label, String description) {
            this(label, description, KeyEvent.KEYCODE_UNKNOWN);
        }

        Action(String label, String description, int keyCode) {
            this(label, description, keyCode, 0);
        }

        Action(String label, String description, int keyCode, int contextAction) {
            this.label = label;
            this.description = description;
            this.keyCode = keyCode;
            this.contextAction = contextAction;
        }

        int cursorModifiers(boolean selecting) {
            int meta = 0;
            if (this == START || this == END || this == WORD_LEFT || this == WORD_RIGHT) {
                meta |= KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_LEFT_ON;
            }
            if (selecting) {
                meta |= KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON;
            }
            return meta;
        }

        boolean repeats() {
            return this == UP || this == LEFT || this == RIGHT || this == DOWN
                    || this == WORD_LEFT || this == WORD_RIGHT || this == DELETE;
        }
    }

    interface Listener {
        void onAction(Action action, boolean selecting);
    }

    private static final long REPEAT_INITIAL_DELAY_MS = 280L;
    private static final long REPEAT_MID_DELAY_MS = 65L;
    private static final long REPEAT_FAST_DELAY_MS = 32L;
    private static final int REPEAT_ACCEL_THRESHOLD = 10;

    private final float dp;
    private final TextView title;
    private final EditKey[] buttons = new EditKey[Action.values().length];
    private final Listener listener;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private RedlineTheme theme = RedlineTheme.REDLINE_CRIMSON;
    private Typeface typeface = Typeface.MONOSPACE;
    private boolean selecting;

    RedlineTextEditingPanel(Context context, Listener listener) {
        super(context);
        dp = getResources().getDisplayMetrics().density;
        this.listener = listener;
        setWillNotDraw(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setClickable(true);
        setSoundEffectsEnabled(false);

        title = new TextView(context);
        title.setText("Text editing");
        title.setTextColor(theme.primaryText);
        title.setTextSize(15);
        title.setTypeface(typeface, Typeface.BOLD);
        title.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        title.setSingleLine(true);
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);

        for (Action action : Action.values()) {
            EditKey key = new EditKey(context, action);
            buttons[action.ordinal()] = key;
            addView(key);
            if (action == Action.BACK) addView(title);
        }
    }

    void setAppearance(RedlineTheme theme, Typeface typeface) {
        if (this.theme == theme && this.typeface == typeface) return;
        boolean typefaceChanged = this.typeface != typeface;
        this.theme = theme;
        this.typeface = typeface;
        title.setTextColor(theme.primaryText);
        title.setTypeface(typeface, Typeface.BOLD);
        invalidate();
        for (EditKey button : buttons) {
            if (typefaceChanged) {
                button.rebuildTextMetrics();
            }
            button.invalidate();
        }
    }

    void setSelecting(boolean selecting) {
        if (this.selecting == selecting) return;
        this.selecting = selecting;
        EditKey select = buttons[Action.SELECT.ordinal()];
        select.invalidate();
        select.sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
    }

    void setCopyEnabled(boolean enabled) {
        buttons[Action.COPY.ordinal()].setEnabled(enabled);
        buttons[Action.CUT.ordinal()].setEnabled(enabled);
    }

    private void dispatchAction(Action action) {
        if (action == Action.BACK) {
            setSelecting(false);
        } else if (action == Action.SELECT) {
            setSelecting(!selecting);
        } else if (action == Action.SELECT_ALL) {
            setSelecting(true);
        } else if (action == Action.CUT || action == Action.PASTE || action == Action.DELETE
                || action == Action.UNDO || action == Action.REDO) {
            setSelecting(false);
        }
        listener.onAction(action, selecting);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getSize(widthMeasureSpec);
        int height = MeasureSpec.getSize(heightMeasureSpec);
        setMeasuredDimension(width, height);
        layoutControls(width, height, true);
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        layoutControls(right - left, bottom - top, false);
    }

    private void layoutControls(int width, int height, boolean measuring) {
        float pad = Math.min(6f * dp, Math.min(width, height) / 14f);
        float gap = pad;
        float headerHeight = Math.min(44f * dp, height * 0.21f);
        float headerBottom = pad + headerHeight;
        float gridTop = headerBottom + gap;
        float column = (width - 2f * pad + gap) / 4f;
        float row = (height - gridTop - pad + gap) / 4f;
        boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;

        float backW = Math.max(headerHeight, 44f * dp);
        float hdrBtnW = Math.min(58f * dp, Math.max(44f * dp, width * 0.16f));
        if (rtl) {
            float backRight = width - pad;
            float backLeft = backRight - backW;
            float redoLeft = pad;
            float undoLeft = redoLeft + hdrBtnW + gap;
            place(buttons[Action.BACK.ordinal()], backLeft, pad, backRight, headerBottom, measuring);
            place(buttons[Action.REDO.ordinal()], redoLeft, pad, redoLeft + hdrBtnW, headerBottom, measuring);
            place(buttons[Action.UNDO.ordinal()], undoLeft, pad, undoLeft + hdrBtnW, headerBottom, measuring);
            place(title, undoLeft + hdrBtnW + 8f * dp, pad, backLeft - 8f * dp, headerBottom, measuring);
        } else {
            float backLeft = pad;
            float backRight = backLeft + backW;
            float redoRight = width - pad;
            float redoLeft = redoRight - hdrBtnW;
            float undoRight = redoLeft - gap;
            float undoLeft = undoRight - hdrBtnW;
            place(buttons[Action.BACK.ordinal()], backLeft, pad, backRight, headerBottom, measuring);
            place(buttons[Action.UNDO.ordinal()], undoLeft, pad, undoRight, headerBottom, measuring);
            place(buttons[Action.REDO.ordinal()], redoLeft, pad, redoRight, headerBottom, measuring);
            place(title, backRight + 8f * dp, pad, undoLeft - 8f * dp, headerBottom, measuring);
        }

        // 4x4 grid: in RTL, mirror the action column to the start side while preserving
        // physical left/right arrow ergonomics (← stays left of ↑/↓, → stays right of ↑/↓).
        float dpadOff = rtl ? 1f : 0f;
        float actCol = rtl ? 0f : 3f;
        placeCell(Action.LEFT, dpadOff + 0f, 0f, dpadOff + 1f, 2f, pad, gap, gridTop, column, row, measuring);
        placeCell(Action.UP, dpadOff + 1f, 0f, dpadOff + 2f, 1f, pad, gap, gridTop, column, row, measuring);
        placeCell(Action.RIGHT, dpadOff + 2f, 0f, dpadOff + 3f, 2f, pad, gap, gridTop, column, row, measuring);
        placeCell(Action.SELECT, dpadOff + 1f, 1f, dpadOff + 2f, 2f, pad, gap, gridTop, column, row, measuring);
        placeCell(Action.WORD_LEFT, dpadOff + 0f, 2f, dpadOff + 1f, 3f, pad, gap, gridTop, column, row, measuring);
        placeCell(Action.DOWN, dpadOff + 1f, 2f, dpadOff + 2f, 3f, pad, gap, gridTop, column, row, measuring);
        placeCell(Action.WORD_RIGHT, dpadOff + 2f, 2f, dpadOff + 3f, 3f, pad, gap, gridTop, column, row, measuring);
        placeCell(Action.START, dpadOff + 0f, 3f, dpadOff + 1f, 4f, pad, gap, gridTop, column, row, measuring);
        placeCell(Action.END, dpadOff + 1f, 3f, dpadOff + 2f, 4f, pad, gap, gridTop, column, row, measuring);

        placeCell(Action.SELECT_ALL, actCol, 0f, actCol + 1f, 1f, pad, gap, gridTop, column, row, measuring);
        placeCell(Action.COPY, actCol, 1f, actCol + 1f, 2f, pad, gap, gridTop, column, row, measuring);
        placeCell(Action.CUT, actCol, 2f, actCol + 1f, 3f, pad, gap, gridTop, column, row, measuring);
        placeCell(Action.PASTE, dpadOff + 2f, 3f, dpadOff + 3f, 4f, pad, gap, gridTop, column, row, measuring);
        placeCell(Action.DELETE, actCol, 3f, actCol + 1f, 4f, pad, gap, gridTop, column, row, measuring);
    }

    private void placeCell(Action action, float x1, float y1, float x2, float y2, float pad,
                           float gap, float gridTop, float column, float row, boolean measuring) {
        place(buttons[action.ordinal()], pad + x1 * column, gridTop + y1 * row,
                pad + x2 * column - gap, gridTop + y2 * row - gap, measuring);
    }

    private static void place(View view, float left, float top, float right,
                              float bottom, boolean measuring) {
        int x = Math.round(left);
        int y = Math.round(top);
        int r = Math.max(x, Math.round(right));
        int b = Math.max(y, Math.round(bottom));
        if (measuring) {
            view.measure(MeasureSpec.makeMeasureSpec(r - x, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(b - y, MeasureSpec.EXACTLY));
        } else {
            view.layout(x, y, r, b);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(theme.deckBg);
        canvas.drawRect(0, 0, getWidth(), getHeight(), paint);
    }

    private final class EditKey extends View {
        private final Action action;
        private final Path restPath = new Path();
        private final Path pressedPath = new Path();
        private boolean geometryValid;
        private float cachedLeft;
        private float cachedRight;
        private float cachedRestBottom;
        private float cachedPressedBottom;
        private float cachedCut;
        private float cachedCenterX;
        private float cachedRestTextY;
        private float cachedPressedTextY;
        private float cachedTextSize;
        private Typeface cachedTypeface = Typeface.DEFAULT_BOLD;
        private int repeatTicks;

        private final Runnable repeat = new Runnable() {
            @Override
            public void run() {
                if (!isPressed() || !isShown() || !isAttachedToWindow()) return;
                repeatTicks++;
                dispatchAction(action);
                long nextDelay = repeatTicks >= REPEAT_ACCEL_THRESHOLD
                        ? REPEAT_FAST_DELAY_MS
                        : REPEAT_MID_DELAY_MS;
                postDelayed(this, nextDelay);
            }
        };

        EditKey(Context context, Action action) {
            super(context);
            this.action = action;
            setContentDescription(action.description);
            setSoundEffectsEnabled(false);
            setHapticFeedbackEnabled(true);
            setClickable(true);
            setFocusable(true);
            if (!action.repeats()) {
                setOnClickListener(v -> {
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    dispatchAction(action);
                });
            }
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            rebuildGeometry(w, h);
        }

        private void rebuildGeometry(int w, int h) {
            float left = 0.75f * dp;
            float right = w - 0.75f * dp;
            float restTop = 0.75f * dp;
            float restBottom = h - 2f * dp;
            float pressTop = 1.75f * dp;
            float pressBottom = h - 0.75f * dp;
            if (right <= left || restBottom <= restTop || pressBottom <= pressTop) {
                geometryValid = false;
                return;
            }
            float cut = Math.min(6f * dp, Math.min(right - left, restBottom - restTop) / 4f);
            buildChamferPath(restPath, left, restTop, right, restBottom, cut);
            buildChamferPath(pressedPath, left, pressTop, right, pressBottom, cut);

            cachedLeft = left;
            cachedRight = right;
            cachedRestBottom = restBottom;
            cachedPressedBottom = pressBottom;
            cachedCut = cut;
            cachedCenterX = (left + right) * 0.5f;
            geometryValid = true;
            rebuildTextMetrics();
        }

        private void rebuildTextMetrics() {
            if (!geometryValid) return;
            float restTop = 0.75f * dp;
            float pressTop = 1.75f * dp;
            boolean glyph = action.label.length() == 1;
            cachedTypeface = glyph ? Typeface.DEFAULT_BOLD : typeface;
            paint.setTypeface(cachedTypeface);
            float baseSize = (glyph ? 24f : 13.5f) * dp;
            float maxWidth = Math.max(1f, cachedRight - cachedLeft - 8f * dp);
            float fitSize = Math.min(baseSize, (cachedRestBottom - restTop) * 0.64f);
            paint.setTextSize(fitSize);
            float textWidth = paint.measureText(action.label);
            if (textWidth > maxWidth) {
                fitSize = fitSize * maxWidth / textWidth;
                paint.setTextSize(fitSize);
            }
            cachedTextSize = fitSize;
            float baselineOffset = (paint.ascent() + paint.descent()) * 0.5f;
            cachedRestTextY = (restTop + cachedRestBottom) * 0.5f - baselineOffset;
            cachedPressedTextY = (pressTop + cachedPressedBottom) * 0.5f - baselineOffset;
        }

        private void buildChamferPath(Path path, float left, float top, float right, float bottom, float cut) {
            path.rewind();
            path.moveTo(left + cut, top);
            path.lineTo(right, top);
            path.lineTo(right, bottom - cut);
            path.lineTo(right - cut, bottom);
            path.lineTo(left, bottom);
            path.lineTo(left, top + cut);
            path.close();
        }

        @Override
        public boolean performClick() {
            if (action.repeats()) {
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                dispatchAction(action);
                return true;
            }
            return super.performClick();
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (!isEnabled()) return false;
            if (!action.repeats()) {
                return super.onTouchEvent(event);
            }
            int kind = event.getActionMasked();
            switch (kind) {
                case MotionEvent.ACTION_DOWN:
                    setPressed(true);
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    repeatTicks = 0;
                    dispatchAction(action);
                    removeCallbacks(repeat);
                    postDelayed(repeat, REPEAT_INITIAL_DELAY_MS);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float slop = 8f * dp;
                    float x = event.getX();
                    float y = event.getY();
                    if (x < -slop || y < -slop || x > getWidth() + slop || y > getHeight() + slop) {
                        removeCallbacks(repeat);
                        setPressed(false);
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    removeCallbacks(repeat);
                    setPressed(false);
                    return true;
                default:
                    return true;
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            removeCallbacks(repeat);
            setPressed(false);
            super.onDetachedFromWindow();
        }

        @Override
        protected void onVisibilityChanged(View changedView, int visibility) {
            super.onVisibilityChanged(changedView, visibility);
            if (visibility != VISIBLE) {
                removeCallbacks(repeat);
                setPressed(false);
            }
        }

        @Override
        protected void drawableStateChanged() {
            super.drawableStateChanged();
            invalidate();
        }

        @Override
        public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            if (action == Action.SELECT) {
                info.setClassName(ToggleButton.class.getName());
                info.setCheckable(true);
                info.setChecked(selecting);
            } else {
                info.setClassName(Button.class.getName());
            }
            if (action.repeats()) {
                info.setLongClickable(false);
                info.removeAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_LONG_CLICK);
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (!geometryValid) return;
            boolean pressed = isPressed();
            boolean active = pressed || (action == Action.SELECT && selecting);
            Path outline = pressed ? pressedPath : restPath;
            float bottom = pressed ? cachedPressedBottom : cachedRestBottom;

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(active ? theme.keyPressedBg : theme.specialKeyBg);
            canvas.drawPath(outline, paint);

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth((active || isFocused() ? 1.4f : 1f) * dp);
            paint.setColor(isFocused() ? theme.accentSecondary
                    : active ? theme.accentPrimary : theme.keyBorder);
            canvas.drawPath(outline, paint);

            paint.setStyle(Paint.Style.FILL);
            paint.setTypeface(cachedTypeface);
            paint.setTextSize(cachedTextSize);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setColor(isEnabled() ? theme.primaryText
                    : RedlineTheme.withAlpha(theme.primaryText, 102));
            canvas.drawText(action.label, cachedCenterX,
                    pressed ? cachedPressedTextY : cachedRestTextY, paint);

            if (action == Action.SELECT && selecting) {
                paint.setColor(theme.accentPrimary);
                canvas.drawRect(cachedLeft + cachedCut + 2f * dp, bottom - 3f * dp,
                        cachedRight - cachedCut - 2f * dp, bottom - 1.5f * dp, paint);
            }
        }
    }
}
