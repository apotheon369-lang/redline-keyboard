package dev.redline.keyboard;

import android.graphics.RectF;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Represents a single rendered key cap on the keyboard canvas.
 */
public final class KeySpec {
    public static final int CODE_SHIFT = -1;
    public static final int CODE_DELETE = -2;
    public static final int CODE_MODE_SYM1 = -3;
    public static final int CODE_MODE_SYM2 = -4;
    public static final int CODE_MODE_ALPHA = -5;
    public static final int CODE_ENTER = -6;
    public static final int CODE_SPACE = 32;
    public static final int CODE_EMOJI = -7;
    public static final int CODE_SWITCH_IME = -8;
    public static final int CODE_MODE_NUMPAD = -9;

    // Dev / Terminal toolbar codes
    public static final int CODE_ESC = -20;
    public static final int CODE_TAB = -21;
    public static final int CODE_CTRL = -22;
    public static final int CODE_ALT = -23;
    public static final int CODE_LEFT = -24;
    public static final int CODE_DOWN = -25;
    public static final int CODE_UP = -26;
    public static final int CODE_RIGHT = -27;
    public static final int CODE_HOME = -28;
    public static final int CODE_END = -29;
    public static final int CODE_PASTE = -30;
    public static final int CODE_COPY = -31;
    public static final int CODE_SELECT_ALL = -32;

    public final int code;          // Unicode char code (>0) or special negative code
    public final String label;      // Display text
    public final String upperLabel; // Precomputed uppercase display text (zero alloc in onDraw)
    public final String altText;    // Swipe-up / primary long-press text (shown in corner)
    public final String[] popups;   // Sliding long-press popup choices (first is altText)
    public final float weight;      // Relative horizontal width weight within row
    public final boolean special;   // Styled as special/modifier keycap
    public final boolean repeatable;// Supports hold-to-repeat (Delete, Arrows)

    // Computed layout rect in view coordinates
    public final RectF bounds = new RectF();
    public final RectF drawRect = new RectF();

    public KeySpec(int code, String label, String altText, String[] popups,
                   float weight, boolean special, boolean repeatable) {
        this.code = code;
        this.label = label != null ? label : "";
        this.upperLabel = (code >= 'a' && code <= 'z')
                ? this.label.toUpperCase(Locale.ROOT)
                : this.label;
        this.altText = altText;
        this.popups = popups;
        this.weight = weight;
        this.special = special;
        this.repeatable = repeatable;
    }

    public static KeySpec letter(char ch, String alt, String... extraPopups) {
        return new KeySpec(ch, String.valueOf(ch), alt, buildPopups(alt, extraPopups), 1.0f, false, false);
    }

    public static KeySpec sym(String text, String alt, String... extraPopups) {
        int code = text != null && text.length() == 1 ? text.charAt(0) : 0;
        return new KeySpec(code, text, alt, buildPopups(alt, extraPopups), 1.0f, false, false);
    }

    public static KeySpec symWeighted(String text, String alt, float weight, boolean special, String... extraPopups) {
        int code = text != null && text.length() == 1 ? text.charAt(0) : 0;
        return new KeySpec(code, text, alt, buildPopups(alt, extraPopups), weight, special, false);
    }

    public static KeySpec special(int code, String label, String alt, float weight, boolean repeatable) {
        String[] pop = (alt != null && !alt.isEmpty()) ? new String[]{alt} : null;
        return new KeySpec(code, label, alt, pop, weight, true, repeatable);
    }

    private static String[] buildPopups(String alt, String[] extraPopups) {
        boolean hasAlt = alt != null && !alt.isEmpty();
        boolean hasExtra = extraPopups != null && extraPopups.length > 0;
        if (!hasAlt && !hasExtra) return null;

        List<String> list = new ArrayList<>((hasAlt ? 1 : 0) + (hasExtra ? extraPopups.length : 0));
        if (hasAlt) {
            list.add(alt);
        }
        if (hasExtra) {
            for (String s : extraPopups) {
                if (s != null && !s.isEmpty() && !list.contains(s)) {
                    list.add(s);
                }
            }
        }
        return list.isEmpty() ? null : list.toArray(new String[0]);
    }

    public boolean isLetter() {
        return code >= 'a' && code <= 'z';
    }

    public boolean isPrintable() {
        return code >= 0 && code != CODE_SPACE;
    }
}
