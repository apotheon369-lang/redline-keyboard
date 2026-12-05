package dev.redline.keyboard;

import android.graphics.RectF;
import java.util.Arrays;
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
    public static final int CODE_MODE_ENOCHIAN = -40;
    public static final int CODE_MODE_RLYEH = -41;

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

    // Extended DevBar swipe-up action codes
    public static final int CODE_CTRL_C = -33;
    public static final int CODE_SHIFT_TAB = -34;
    public static final int CODE_PAGE_UP = -35;
    public static final int CODE_PAGE_DOWN = -36;
    public static final int CODE_WORD_LEFT = -37;
    public static final int CODE_WORD_RIGHT = -38;

    public final int code;          // Unicode code point (>0) or special negative code
    public final String label;      // Display text
    public final String upperLabel; // Precomputed uppercase display text (zero alloc in onDraw)
    public final String altText;    // Swipe-up / primary long-press text (shown in corner)
    public final int altCode;       // Optional special action code triggered on swipe-up (0 = none)
    public final String[] popups;   // Sliding long-press popup choices (first is altText)
    public final float weight;      // Relative horizontal width weight within row
    public final boolean special;   // Styled as special/modifier keycap
    public final boolean repeatable;// Supports hold-to-repeat (Delete, Arrows)

    // Computed layout rect in view coordinates
    public final RectF bounds = new RectF();
    public final RectF drawRect = new RectF();

    public KeySpec(int code, String label, String altText, String[] popups,
                   float weight, boolean special, boolean repeatable) {
        this(code, label, altText, 0, popups, weight, special, repeatable);
    }

    public KeySpec(int code, String label, String altText, int altCode, String[] popups,
                   float weight, boolean special, boolean repeatable) {
        this.code = code;
        this.label = label != null ? label : "";
        this.upperLabel = (code >= 'a' && code <= 'z')
                ? this.label.toUpperCase(Locale.ROOT)
                : this.label;
        this.altText = altText;
        this.altCode = altCode;
        this.popups = popups;
        this.weight = weight;
        this.special = special;
        this.repeatable = repeatable;
    }

    private KeySpec(int code, String label, String upperLabel, String altText, int altCode,
                    String[] popups, float weight, boolean special, boolean repeatable) {
        this.code = code;
        this.label = label;
        this.upperLabel = upperLabel;
        this.altText = altText;
        this.altCode = altCode;
        this.popups = popups;
        this.weight = weight;
        this.special = special;
        this.repeatable = repeatable;
    }

    /** Creates a lightweight instance sharing immutable metadata with fresh layout rects. */
    KeySpec copy() {
        return new KeySpec(code, label, upperLabel, altText, altCode, popups, weight, special, repeatable);
    }

    public static KeySpec letter(char ch, String alt, String... extraPopups) {
        return new KeySpec(ch, String.valueOf(ch), alt, 0, buildPopups(alt, extraPopups), 1.0f, false, false);
    }

    public static KeySpec sym(String text, String alt, String... extraPopups) {
        int code = singleCodePointOrZero(text);
        return new KeySpec(code, text, alt, 0, buildPopups(alt, extraPopups), 1.0f, false, false);
    }

    public static KeySpec symWeighted(String text, String alt, float weight, boolean special, String... extraPopups) {
        int code = singleCodePointOrZero(text);
        return new KeySpec(code, text, alt, 0, buildPopups(alt, extraPopups), weight, special, false);
    }

    public static KeySpec special(int code, String label, String alt, float weight, boolean repeatable) {
        return specialWithAltCode(code, label, alt, 0, weight, repeatable);
    }

    public static KeySpec specialWithAltCode(int code, String label, String alt, int altCode,
                                             float weight, boolean repeatable) {
        // Only populate text popups when altCode == 0; action-coded keys dispatch altCode directly
        // on swipe-up or long-press instead of committing literal hint strings ("^C", "ALT", "123").
        String[] pop = (altCode == 0 && alt != null && !alt.isEmpty()) ? new String[]{alt} : null;
        return new KeySpec(code, label, alt, altCode, pop, weight, true, repeatable);
    }

    private static int singleCodePointOrZero(String text) {
        if (text == null || text.isEmpty()) return 0;
        int cp = Character.codePointAt(text, 0);
        return Character.charCount(cp) == text.length() ? cp : 0;
    }

    private static String[] buildPopups(String alt, String[] extraPopups) {
        boolean hasAlt = alt != null && !alt.isEmpty();
        boolean hasExtra = extraPopups != null && extraPopups.length > 0;
        if (!hasAlt && !hasExtra) return null;
        if (hasAlt && !hasExtra) return new String[]{alt};

        int max = (hasAlt ? 1 : 0) + extraPopups.length;
        String[] buf = new String[max];
        int count = 0;
        if (hasAlt) {
            buf[count++] = alt;
        }
        for (int i = 0; i < extraPopups.length; i++) {
            String s = extraPopups[i];
            if (s == null || s.isEmpty()) continue;
            boolean dup = false;
            for (int j = 0; j < count; j++) {
                if (buf[j].equals(s)) {
                    dup = true;
                    break;
                }
            }
            if (!dup) {
                buf[count++] = s;
            }
        }
        if (count == 0) return null;
        return count == buf.length ? buf : Arrays.copyOf(buf, count);
    }

    public boolean isLetter() {
        return code >= 'a' && code <= 'z';
    }

    public boolean isPrintable() {
        return code > 0 && code != CODE_SPACE;
    }
}
