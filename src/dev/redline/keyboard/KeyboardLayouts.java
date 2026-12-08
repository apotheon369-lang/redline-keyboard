package dev.redline.keyboard;

import android.graphics.Paint;
import java.util.ArrayList;
import java.util.List;

/**
 * Clean, responsive layouts for QWERTY, SYM1, SYM2, NUMPAD, occult scripts, and the Dev/Terminal bar.
 */
public final class KeyboardLayouts {

    public static final int ALPHA_STANDARD = 0;
    public static final int ALPHA_URL = 1;
    public static final int ALPHA_EMAIL = 2;

    public enum Layer {
        ALPHA,
        SYM1,
        SYM2,
        NUMPAD,
        ENOCHIAN,
        RLYEH
    }

    // Lazily cached immutable layout prototypes (cloned into fresh KeySpecs with clean RectFs)
    private static final KeySpec[][][][][] ALPHA_CACHE = new KeySpec[5][2][3][][]; // A2: [arrangement]
    private static volatile KeySpec[][] SYM1_CACHE;
    private static volatile KeySpec[][] SYM2_CACHE;
    private static volatile KeySpec[][] NUMPAD_CACHE;
    private static volatile KeySpec[][] ENOCHIAN_CACHE;
    private static volatile KeySpec[][] RLYEH_CACHE;
    private static volatile KeySpec[] DEVBAR_CACHE;

    public static List<List<KeySpec>> buildAlpha(boolean includeNumberRow, boolean isUrlOrEmail) {
        return buildAlpha(includeNumberRow, isUrlOrEmail ? ALPHA_URL : ALPHA_STANDARD);
    }

    public static List<List<KeySpec>> buildAlpha(boolean includeNumberRow, int variant) {
        return buildAlpha(includeNumberRow, variant, ARR_QWERTY);
    }

    /** A2: alpha layer in any key arrangement (QWERTY, QWERTZ, AZERTY, Colemak, Dvorak). */
    public static List<List<KeySpec>> buildAlpha(boolean includeNumberRow, int variant, int arrangement) {
        int numIdx = includeNumberRow ? 1 : 0;
        int safeVar = (variant >= ALPHA_STANDARD && variant <= ALPHA_EMAIL) ? variant : ALPHA_STANDARD;
        int arr = (arrangement >= 0 && arrangement < ARRANGEMENTS.length) ? arrangement : ARR_QWERTY;
        KeySpec[][] proto = ALPHA_CACHE[arr][numIdx][safeVar];
        if (proto == null) {
            proto = arr == ARR_QWERTY
                    ? createAlphaPrototype(includeNumberRow, safeVar)
                    : createArrangedPrototype(arr, includeNumberRow, safeVar);
            ALPHA_CACHE[arr][numIdx][safeVar] = proto;
        }
        return cloneRows(proto);
    }

    // ── A2: key arrangements ─────────────────────────────────────────────
    public static final int ARR_QWERTY = 0, ARR_QWERTZ = 1, ARR_AZERTY = 2, ARR_COLEMAK = 3, ARR_DVORAK = 4;
    public static final String[] ARRANGEMENTS = {"QWERTY", "QWERTZ", "AZERTY", "Colemak", "Dvorak"};

    /**
     * Three letter rows per arrangement. Any non a-z char becomes a punctuation key. All 26 letters appear
     * exactly once so swipe typing (which keys off letter centres) works in every arrangement.
     */
    private static final String[][] ARR_ROWS = {
            {"qwertyuiop", "asdfghjkl", "zxcvbnm"},
            {"qwertzuiop", "asdfghjkl", "yxcvbnm"},
            {"azertyuiop", "qsdfghjklm", "wxcvbn'"},
            {"qwfpgjluy'", "arstdhneio", "zxcvbkm"},
            {"',.pyfgcrl", "aoeuidhtns", "qjkxbmwvz"},
    };

    // Swipe-up symbols stay on the same POSITION in every arrangement, so symbol muscle memory carries over.
    private static final String[] POS_TOP_NONUM = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "0"};
    private static final String[] POS_TOP_NONUM_X = {"!", "@", "#", "$", "%", "^", "&", "*", "(", ")"};
    private static final String[] POS_TOP_NUM = {"~", "\\", "=", "{", "}", "|", "_", "<", ">", "/"};
    private static final String[] POS_TOP_NUM_X = {"`", "|", null, "[", "]", "\\", null, null, null, "?"};
    private static final String[] POS_HOME = {"@", "#", "$", "%", "&", "-", "+", "(", ")", ";"};
    private static final String[] POS_HOME_X = {null, "§", "€", "_", "^", "—", "±", "[", "]", ":"};
    private static final String[] POS_BOTTOM = {"*", "\"", "'", ":", ";", "!", "?", "/", "_"};
    private static final String[] POS_BOTTOM_X = {"•", "«", "`", ";", ":", "¡", "¿", "\\", "-"};

    /** Accent / extra long-press choices that travel with the letter, whatever the arrangement. */
    private static String[] accentsFor(char ch) {
        switch (ch) {
            case 'a': return new String[]{"á", "à", "â", "ä", "ã", "æ"};
            case 'c': return new String[]{"ç", "©"};
            case 'e': return new String[]{"é", "è", "ê", "ë", "€"};
            case 'i': return new String[]{"í", "ì", "î", "ï"};
            case 'n': return new String[]{"ñ"};
            case 'o': return new String[]{"ó", "ò", "ô", "ö", "ø", "œ"};
            case 's': return new String[]{"ß", "§"};
            case 'u': return new String[]{"ú", "ù", "û", "ü"};
            case 'y': return new String[]{"ÿ"};
            case 't': return new String[]{"™"};
            default: return new String[0];
        }
    }

    private static String at(String[] a, int i) {
        return (i >= 0 && i < a.length) ? a[i] : null;
    }

    private static KeySpec arrangedKey(char ch, String alt, String extra) {
        if (ch >= 'a' && ch <= 'z') {
            String[] acc = accentsFor(ch);
            String[] pop = new String[acc.length + 1];
            pop[0] = extra;
            System.arraycopy(acc, 0, pop, 1, acc.length);
            return KeySpec.letter(ch, alt, pop);
        }
        String t = String.valueOf(ch);
        switch (ch) {
            case '\'': return KeySpec.sym(t, "\"", "`", "’", "‘");
            case ',': return KeySpec.sym(t, ";", ":");
            case '.': return KeySpec.sym(t, "?", "!", "…");
            default: return KeySpec.sym(t, alt, extra);
        }
    }

    private static KeySpec[] arrangedRow(String letters, String[] alts, String[] extras) {
        KeySpec[] row = new KeySpec[letters.length()];
        for (int i = 0; i < row.length; i++) {
            row[i] = arrangedKey(letters.charAt(i), at(alts, i), at(extras, i));
        }
        return row;
    }

    private static KeySpec[][] createArrangedPrototype(int arr, boolean includeNumberRow, int variant) {
        // Reuse QWERTY's number row and spacebar row verbatim; rebuild only the three letter rows.
        KeySpec[][] qwerty = createAlphaPrototype(includeNumberRow, variant);
        String[] spec = ARR_ROWS[arr];
        int base = includeNumberRow ? 1 : 0;
        KeySpec[][] out = new KeySpec[qwerty.length][];
        for (int r = 0; r < base; r++) out[r] = qwerty[r];
        out[base] = arrangedRow(spec[0], includeNumberRow ? POS_TOP_NUM : POS_TOP_NONUM,
                includeNumberRow ? POS_TOP_NUM_X : POS_TOP_NONUM_X);
        out[base + 1] = arrangedRow(spec[1], POS_HOME, POS_HOME_X);
        KeySpec[] mid = arrangedRow(spec[2], POS_BOTTOM, POS_BOTTOM_X);
        // Long bottom rows (Dvorak's 9 letters) get slimmer Shift/Delete so letters keep a usable width.
        float modW = mid.length >= 9 ? 1.05f : (mid.length <= 6 ? 1.6f : 1.48f);
        KeySpec[] bottom = new KeySpec[mid.length + 2];
        bottom[0] = KeySpec.special(KeySpec.CODE_SHIFT, "⇧", null, modW, false);
        System.arraycopy(mid, 0, bottom, 1, mid.length);
        bottom[bottom.length - 1] = KeySpec.special(KeySpec.CODE_DELETE, "⌫", null, modW, true);
        out[base + 2] = bottom;
        for (int r = base + 3; r < qwerty.length; r++) out[r] = qwerty[r];
        return out;
    }
    // ── end A2 arrangements ──────────────────────────────────────────────

    private static KeySpec[][] createAlphaPrototype(boolean includeNumberRow, int variant) {
        List<KeySpec[]> rows = new ArrayList<>(includeNumberRow ? 5 : 4);
        if (includeNumberRow) {
            rows.add(new KeySpec[]{
                    KeySpec.sym("1", "!", "¹", "½"),
                    KeySpec.sym("2", "@", "²", "⅔"),
                    KeySpec.sym("3", "#", "³", "¾"),
                    KeySpec.sym("4", "$", "€", "£", "¥"),
                    KeySpec.sym("5", "%", "‰"),
                    KeySpec.sym("6", "^"),
                    KeySpec.sym("7", "&"),
                    KeySpec.sym("8", "*", "•", "×"),
                    KeySpec.sym("9", "(", "[", "{"),
                    KeySpec.sym("0", ")", "]", "}", "°")
            });
        }

        // Top letter row: if number row is hidden, top-row alts are 1..0; otherwise dev symbols!
        if (!includeNumberRow) {
            rows.add(new KeySpec[]{
                    KeySpec.letter('q', "1", "!"),
                    KeySpec.letter('w', "2", "@"),
                    KeySpec.letter('e', "3", "é", "è", "ê", "ë"),
                    KeySpec.letter('r', "4", "$"),
                    KeySpec.letter('t', "5", "%", "™"),
                    KeySpec.letter('y', "6", "^", "ÿ"),
                    KeySpec.letter('u', "7", "&", "ú", "ù", "û", "ü"),
                    KeySpec.letter('i', "8", "*", "í", "ì", "î", "ï"),
                    KeySpec.letter('o', "9", "(", "ó", "ò", "ô", "ö", "ø"),
                    KeySpec.letter('p', "0", ")")
            });
        } else {
            rows.add(new KeySpec[]{
                    KeySpec.letter('q', "~", "`"),
                    KeySpec.letter('w', "\\", "|"),
                    KeySpec.letter('e', "=", "é", "è", "ê", "ë"),
                    KeySpec.letter('r', "{", "["),
                    KeySpec.letter('t', "}", "]"),
                    KeySpec.letter('y', "|", "\\"),
                    KeySpec.letter('u', "_", "ú", "ù", "û", "ü"),
                    KeySpec.letter('i', "<", "í", "ì", "î", "ï"),
                    KeySpec.letter('o', ">", "ó", "ò", "ô", "ö", "ø"),
                    KeySpec.letter('p', "/", "?")
            });
        }

        // Home row (classic quick-symbol mapping + accents)
        rows.add(new KeySpec[]{
                KeySpec.letter('a', "@", "á", "à", "â", "ä", "ã", "æ"),
                KeySpec.letter('s', "#", "ß", "§", "$"),
                KeySpec.letter('d', "$", "€", "£"),
                KeySpec.letter('f', "%", "_"),
                KeySpec.letter('g', "&", "^"),
                KeySpec.letter('h', "-", "—", "–"),
                KeySpec.letter('j', "+", "±"),
                KeySpec.letter('k', "(", "[", "{"),
                KeySpec.letter('l', ")", "]", "}")
        });

        // Bottom letter row
        rows.add(new KeySpec[]{
                KeySpec.special(KeySpec.CODE_SHIFT, "⇧", null, 1.48f, false),
                KeySpec.letter('z', "*", "•"),
                KeySpec.letter('x', "\"", "«", "»"),
                KeySpec.letter('c', "'", "`", "ç", "©"),
                KeySpec.letter('v', ":", ";"),
                KeySpec.letter('b', ";", ":"),
                KeySpec.letter('n', "!", "ñ", "¡"),
                KeySpec.letter('m', "?", "¿"),
                KeySpec.special(KeySpec.CODE_DELETE, "⌫", null, 1.48f, true)
        });

        // Spacebar row tailored by ALPHA_STANDARD / ALPHA_URL / ALPHA_EMAIL
        KeySpec leftPunct;
        KeySpec rightPunct;
        if (variant == ALPHA_EMAIL) {
            leftPunct = KeySpec.symWeighted("@", "_", 1.0f, true, "-", "+", ".", "/");
            rightPunct = KeySpec.symWeighted(".", ".com", 1.0f, true, "@gmail.com", ".org", ".net", ".io", ".edu");
        } else if (variant == ALPHA_URL) {
            leftPunct = KeySpec.symWeighted("/", ":", 1.0f, true, "https://", "-", "_", "@", "?");
            rightPunct = KeySpec.symWeighted(".", ".com", 1.0f, true, ".org", ".io", ".dev", ".net", "/");
        } else {
            leftPunct = KeySpec.symWeighted(",", "/", 1.0f, true, ";", ":", "-", "_", "(", ")");
            rightPunct = KeySpec.symWeighted(".", "?", 1.0f, true, "!", ",", ":", ";", "...", "'", "\"", "/");
        }

        rows.add(new KeySpec[]{
                KeySpec.specialWithAltCode(KeySpec.CODE_MODE_SYM1, "?123", "123",
                        KeySpec.CODE_MODE_NUMPAD, 1.45f, false),
                leftPunct,
                KeySpec.special(KeySpec.CODE_SPACE, "REDLINE", null, 4.7f, false),
                rightPunct,
                KeySpec.special(KeySpec.CODE_ENTER, "↵", null, 1.65f, false)
        });
        return rows.toArray(new KeySpec[0][]);
    }

    public static List<List<KeySpec>> buildSym1() {
        KeySpec[][] proto = SYM1_CACHE;
        if (proto == null) {
            proto = new KeySpec[][]{
                    {
                            KeySpec.sym("1", "¹"), KeySpec.sym("2", "²"), KeySpec.sym("3", "³"),
                            KeySpec.sym("4", "¼"), KeySpec.sym("5", "½"), KeySpec.sym("6", "¾"),
                            KeySpec.sym("7", "№"), KeySpec.sym("8", "∞"), KeySpec.sym("9", "["),
                            KeySpec.sym("0", "°", "]")
                    },
                    {
                            KeySpec.sym("@", null), KeySpec.sym("#", "№"), KeySpec.sym("$", "€", "£", "¥", "₿"),
                            KeySpec.sym("_", "—"), KeySpec.sym("&", "§"), KeySpec.sym("-", "–", "—"),
                            KeySpec.sym("+", "±"), KeySpec.sym("=", "≠", "≈", "≡"),
                            KeySpec.sym("(", "<", "{", "["), KeySpec.sym(")", ">", "}", "]")
                    },
                    {
                            KeySpec.specialWithAltCode(KeySpec.CODE_MODE_SYM2, "=\\<", "123",
                                    KeySpec.CODE_MODE_NUMPAD, 1.25f, false),
                            KeySpec.sym("*", "×", "•"), KeySpec.sym("\"", "«", "»"), KeySpec.sym("'", "`"),
                            KeySpec.sym(":", "::"), KeySpec.sym(";", null), KeySpec.sym("/", "\\"),
                            KeySpec.sym("!", "¡"), KeySpec.sym("?", "¿"),
                            KeySpec.special(KeySpec.CODE_DELETE, "⌫", null, 1.25f, true)
                    },
                    {
                            KeySpec.special(KeySpec.CODE_MODE_ALPHA, "ABC", null, 1.25f, false),
                            KeySpec.special(KeySpec.CODE_MODE_NUMPAD, "123", null, 0.95f, false),
                            KeySpec.symWeighted(",", ";", 0.9f, true, ":"),
                            KeySpec.special(KeySpec.CODE_SPACE, "SPACE", null, 4.7f, false),
                            KeySpec.symWeighted(".", "...", 0.9f, true, "/", "!", "?"),
                            KeySpec.special(KeySpec.CODE_ENTER, "↵", null, 1.3f, false)
                    }
            };
            SYM1_CACHE = proto;
        }
        return cloneRows(proto);
    }

    // ------------------------------------------------------------ occult scripts (Sith Sanctum PUA)
    // Enochian: 21 letters, Dee's order, U+E000+i. Swipe-up gives the Latin equivalent.
    private static final String[] ENO_LATIN = {"b", "c", "g", "d", "f", "a", "e", "m", "i", "h", "l",
            "p", "q", "n", "x", "o", "r", "z", "u", "s", "t"};
    // R'lyehian: 24 letters U+E100+i, plus the Severing mark U+E118.
    private static final String[] RLY_SOUND = {"a", "e", "i", "o", "u", "y", "b", "d", "f", "g", "gh", "h",
            "k", "l", "m", "n", "ng", "p", "r", "s", "t", "th", "w", "z"};

    public static boolean isEnochian(int cp) { return cp >= 0xE000 && cp <= 0xE014; }
    public static boolean isRlyeh(int cp) { return cp >= 0xE100 && cp <= 0xE118; }

    private static KeySpec pua(int cp, String latin) {
        return new KeySpec(cp, new String(Character.toChars(cp)), latin, 0, new String[]{latin}, 1.0f, false, false);
    }

    public static List<List<KeySpec>> buildEnochian() {
        KeySpec[][] proto = ENOCHIAN_CACHE;
        if (proto == null) {
            // Balanced 8.0f total weight across all 4 rows so every letter column aligns uniformly
            KeySpec[] row0 = new KeySpec[8];
            for (int i = 0; i < 8; i++) row0[i] = pua(0xE000 + i, ENO_LATIN[i]);
            KeySpec[] row1 = new KeySpec[8];
            for (int i = 0; i < 8; i++) row1[i] = pua(0xE000 + 8 + i, ENO_LATIN[8 + i]);
            KeySpec[] row2 = new KeySpec[7];
            row2[0] = KeySpec.special(KeySpec.CODE_MODE_RLYEH, "R'LY", null, 1.5f, false);
            for (int i = 0; i < 5; i++) row2[i + 1] = pua(0xE000 + 16 + i, ENO_LATIN[16 + i]);
            row2[6] = KeySpec.special(KeySpec.CODE_DELETE, "⌫", null, 1.5f, true);
            KeySpec[] row3 = new KeySpec[]{
                    KeySpec.special(KeySpec.CODE_MODE_ALPHA, "ABC", null, 1.3f, false),
                    KeySpec.symWeighted(",", ";", 0.85f, true),
                    KeySpec.special(KeySpec.CODE_SPACE, "ENOCHIAN", null, 3.55f, false),
                    KeySpec.symWeighted(".", ",", 0.85f, true, "?", "!"),
                    KeySpec.special(KeySpec.CODE_ENTER, "↵", null, 1.45f, false)
            };
            proto = new KeySpec[][]{row0, row1, row2, row3};
            ENOCHIAN_CACHE = proto;
        }
        return cloneRows(proto);
    }

    public static List<List<KeySpec>> buildRlyeh() {
        KeySpec[][] proto = RLYEH_CACHE;
        if (proto == null) {
            // Balanced 9.0f total weight across all 4 rows so every letter column aligns uniformly
            KeySpec[] row0 = new KeySpec[9];
            for (int i = 0; i < 9; i++) row0[i] = pua(0xE100 + i, RLY_SOUND[i]);
            KeySpec[] row1 = new KeySpec[9];
            for (int i = 0; i < 9; i++) row1[i] = pua(0xE100 + 9 + i, RLY_SOUND[9 + i]);
            KeySpec[] row2 = new KeySpec[8];
            row2[0] = KeySpec.special(KeySpec.CODE_MODE_ENOCHIAN, "ENO", null, 1.45f, false);
            for (int i = 0; i < 6; i++) row2[i + 1] = pua(0xE100 + 18 + i, RLY_SOUND[18 + i]);
            row2[7] = KeySpec.special(KeySpec.CODE_DELETE, "⌫", null, 1.55f, true);
            KeySpec[] row3 = new KeySpec[]{
                    KeySpec.special(KeySpec.CODE_MODE_ALPHA, "ABC", null, 1.4f, false),
                    pua(0xE118, "'"),
                    KeySpec.special(KeySpec.CODE_SPACE, "R'LYEHIAN", null, 4.1f, false),
                    KeySpec.symWeighted(".", ",", 1.0f, true, "?", "!"),
                    KeySpec.special(KeySpec.CODE_ENTER, "↵", null, 1.5f, false)
            };
            proto = new KeySpec[][]{row0, row1, row2, row3};
            RLYEH_CACHE = proto;
        }
        return cloneRows(proto);
    }

    // ------------------------------------------------------------ full-keyboard script mode (toolbar toggle)
    // The QWERTY alpha layer with every Latin letter swapped for its glyph, so muscle memory carries over.
    public static final int SCRIPT_LATIN = 0;
    public static final int SCRIPT_ENOCHIAN = 1;
    public static final int SCRIPT_RLYEH = 2;
    public static final String[] SCRIPT_NAMES = {"LATIN", "ENOCHIAN", "R'LYEHIAN"};

    // a..z -> Enochian index (Dee's order). Sanctum's transliteration: c=k, g=j, i=y, u=v=w.
    private static final int[] ENO_FOR_LATIN = {
            5, 0, 1, 3, 6, 4, 2, 9, 8, 2, 1, 10, 7, 13, 15, 11, 12, 16, 19, 20, 18, 18, 18, 14, 8, 17};
    // a..z -> R'lyehian index; x = Kth+Shog (two glyphs).
    private static final int[] RLY_FOR_LATIN = {
            0, 6, 12, 7, 1, 8, 9, 11, 2, 9, 12, 13, 14, 15, 3, 17, 12, 18, 19, 20, 4, 8, 22, -1, 5, 23};
    private static final KeySpec[][][][][][] SCRIPT_CACHE = new KeySpec[5][3][2][3][][]; // A2: [arrangement]

    public static String scriptGlyph(int script, char latin) {
        int i = latin - 'a';
        if (i < 0 || i >= 26) return null;
        if (script == SCRIPT_ENOCHIAN) return new String(Character.toChars(0xE000 + ENO_FOR_LATIN[i]));
        if (script == SCRIPT_RLYEH) {
            if (RLY_FOR_LATIN[i] < 0) return new String(Character.toChars(0xE10C)) + new String(Character.toChars(0xE113));
            return new String(Character.toChars(0xE100 + RLY_FOR_LATIN[i]));
        }
        return null;
    }

    /** Latin -> script, matching Sith Sanctum's translators (R'lyehian digraphs ph th gh sh fh ng, ' = Severing). */
    public static String transliterate(int script, String latin) {
        if (latin == null) return "";
        String s = latin.toLowerCase(java.util.Locale.ROOT);
        StringBuilder out = new StringBuilder(s.length() * 2);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (script == SCRIPT_RLYEH && i + 1 < s.length()) {
                String two = s.substring(i, i + 2);
                int d = -1;
                switch (two) {
                    case "ph": d = 0xE111; break;
                    case "th": d = 0xE115; break;
                    case "gh": d = 0xE10A; break;
                    case "sh": d = 0xE113; break;
                    case "fh": d = 0xE108; break;
                    case "ng": d = 0xE110; break;
                    default: break;
                }
                if (d > 0) { out.appendCodePoint(d); i++; continue; }
            }
            if (script == SCRIPT_RLYEH && (c == '\'' || c == '\u2019')) { out.appendCodePoint(0xE118); continue; }
            String g = scriptGlyph(script, c);
            out.append(g != null ? g : String.valueOf(c));
        }
        return out.toString();
    }

    private static String cp(int c) { return new String(Character.toChars(c)); }

    /** Letter names in glyph-index order, matching Sith Sanctum's Font Chamber cards. */
    private static final String[] ENO_NAMES = {
            "PA", "VEH", "GED", "GAL", "OR", "UN", "GRAPH", "TAL", "GON", "NA", "UR",
            "MALS", "GER", "DRUX", "PAL", "MED", "DON", "CEPH", "VAN", "FAM", "GISG"};
    private static final String[] RLY_NAMES = {
            "AZH", "EHL", "ITH", "OTH", "ULG", "YOG", "BHOL", "DAGH", "FHTAG", "GNAR", "GHROTH",
            "HAST", "KTH", "LENG", "MGLW", "NAFL", "NGAI", "PHNG", "RLYEH", "SHOG", "TSATH",
            "THOG", "WGAH", "ZHAR", "SEVERING"};

    /** Name of the script letter for a glyph code point (PUA), or null if it is not a script glyph. */
    public static String scriptLetterName(int codePoint) {
        if (codePoint >= 0xE000 && codePoint < 0xE000 + ENO_NAMES.length) return ENO_NAMES[codePoint - 0xE000];
        if (codePoint >= 0xE100 && codePoint < 0xE100 + RLY_NAMES.length) return RLY_NAMES[codePoint - 0xE100];
        return null;
    }

    public static List<List<KeySpec>> buildScriptAlpha(int script, boolean includeNumberRow, int variant) {
        return buildScriptAlpha(script, includeNumberRow, variant, ARR_QWERTY);
    }

    /** A2: script keyboards follow the chosen arrangement too (glyph sits where its Latin letter sits). */
    public static List<List<KeySpec>> buildScriptAlpha(int script, boolean includeNumberRow, int variant,
                                                       int arrangement) {
        int arr = (arrangement >= 0 && arrangement < ARRANGEMENTS.length) ? arrangement : ARR_QWERTY;
        if (script != SCRIPT_ENOCHIAN && script != SCRIPT_RLYEH) return buildAlpha(includeNumberRow, variant, arr);
        int numIdx = includeNumberRow ? 1 : 0;
        int safeVar = (variant >= ALPHA_STANDARD && variant <= ALPHA_EMAIL) ? variant : ALPHA_STANDARD;
        KeySpec[][] proto = SCRIPT_CACHE[arr][script][numIdx][safeVar];
        if (proto == null) {
            List<List<KeySpec>> latin = buildAlpha(includeNumberRow, safeVar, arr);
            proto = new KeySpec[latin.size()][];
            for (int r = 0; r < latin.size(); r++) {
                List<KeySpec> row = latin.get(r);
                proto[r] = new KeySpec[row.size()];
                for (int i = 0; i < row.size(); i++) {
                    KeySpec k = row.get(i);
                    proto[r][i] = k.isLetter() ? scriptKey(script, (char) k.code, k.weight)
                            : (k.code == KeySpec.CODE_SPACE ? KeySpec.special(KeySpec.CODE_SPACE,
                                    SCRIPT_NAMES[script], null, k.weight, false) : k);
                }
            }
            SCRIPT_CACHE[arr][script][numIdx][safeVar] = proto;
        }
        return cloneRows(proto);
    }

    private static KeySpec scriptKey(int script, char latin, float weight) {
        String glyph = scriptGlyph(script, latin);
        String l = String.valueOf(latin);
        String[] popups;
        if (script == SCRIPT_RLYEH) {
            switch (latin) {
                case 'g': popups = new String[]{l, cp(0xE10A), cp(0xE118)}; break;      // gh = Ghroth
                case 'n': popups = new String[]{l, cp(0xE110), cp(0xE118)}; break;      // ng = Ngai
                case 't': popups = new String[]{l, cp(0xE115), cp(0xE118)}; break;      // th = Thog
                default:  popups = new String[]{l, cp(0xE118)}; break;                  // ' = Severing
            }
        } else {
            popups = new String[]{l};
        }
        return new KeySpec(glyph.codePointAt(0), glyph, l, 0, popups, weight, false, false);
    }

    public static List<List<KeySpec>> buildSym2() {
        KeySpec[][] proto = SYM2_CACHE;
        if (proto == null) {
            proto = new KeySpec[][]{
                    {
                            KeySpec.sym("~", "≈"), KeySpec.sym("`", "☠", "☢", "☣"), KeySpec.sym("|", "¦", "║"),
                            KeySpec.sym("•", "◦", "◆", "★"), KeySpec.sym("√", "∞", "∑"), KeySpec.sym("π", "λ", "Ω", "Δ"),
                            KeySpec.sym("÷", "±"), KeySpec.sym("×", "✕", "†", "‡"), KeySpec.sym("§", "¶", "©", "®", "™"),
                            KeySpec.sym("Δ", "Ω", "Σ", "λ")
                    },
                    {
                            KeySpec.sym("£", "¢"), KeySpec.sym("€", "₿"), KeySpec.sym("¥", "₹", "₩"),
                            KeySpec.sym("^", "⌃"), KeySpec.sym("°", "℃", "℉"), KeySpec.sym("=", "≠", "≈", "≡", "=="),
                            KeySpec.sym("{", "⟨", "「", "【"), KeySpec.sym("}", "⟩", "」", "】"), KeySpec.sym("\\", "╱", "╲"),
                            KeySpec.sym("%", "‰")
                    },
                    {
                            KeySpec.specialWithAltCode(KeySpec.CODE_MODE_SYM1, "?123", "123",
                                    KeySpec.CODE_MODE_NUMPAD, 1.48f, false),
                            KeySpec.sym("[", "«", "‹"), KeySpec.sym("]", "»", "›"), KeySpec.sym("<", "≤", "≪"),
                            KeySpec.sym(">", "≥", "≫"), KeySpec.sym("←", "↔", "⇐"), KeySpec.sym("→", "⇒", "➜", "➤"),
                            KeySpec.sym("⚡", "☠", "☢", "☣", "⚔", "★", "✓", "✗", "⌘"),
                            KeySpec.special(KeySpec.CODE_DELETE, "⌫", null, 1.48f, true)
                    },
                    {
                            KeySpec.special(KeySpec.CODE_MODE_ALPHA, "ABC", null, 1.35f, false),
                            KeySpec.special(KeySpec.CODE_MODE_ENOCHIAN, "ENO", null, 0.95f, false),
                            KeySpec.special(KeySpec.CODE_MODE_RLYEH, "R'LY", null, 0.95f, false),
                            KeySpec.special(KeySpec.CODE_SPACE, "SPACE", null, 3.9f, false),
                            KeySpec.special(KeySpec.CODE_MODE_NUMPAD, "123", null, 1.05f, false),
                            KeySpec.special(KeySpec.CODE_ENTER, "↵", null, 1.6f, false)
                    }
            };
            SYM2_CACHE = proto;
        }
        return cloneRows(proto);
    }

    public static List<List<KeySpec>> buildNumpad() {
        KeySpec[][] proto = NUMPAD_CACHE;
        if (proto == null) {
            // 5-column aligned grid (4.8f weight per row): operators left, 1-9/0 center, Space/Del/Enter right
            proto = new KeySpec[][]{
                    {
                            KeySpec.symWeighted("+", "=", 0.85f, true, "±", "%"),
                            KeySpec.sym("1", null), KeySpec.sym("2", null), KeySpec.sym("3", null),
                            KeySpec.symWeighted("-", "/", 0.95f, true, "—", "_")
                    },
                    {
                            KeySpec.symWeighted("*", "/", 0.85f, true, "×", "÷"),
                            KeySpec.sym("4", null), KeySpec.sym("5", null), KeySpec.sym("6", null),
                            KeySpec.special(KeySpec.CODE_SPACE, "␣", null, 0.95f, false)
                    },
                    {
                            KeySpec.symWeighted("#", "%", 0.85f, true, "$", "€", "£"),
                            KeySpec.sym("7", null), KeySpec.sym("8", null), KeySpec.sym("9", null),
                            KeySpec.special(KeySpec.CODE_DELETE, "⌫", null, 0.95f, true)
                    },
                    {
                            KeySpec.special(KeySpec.CODE_MODE_ALPHA, "ABC", null, 0.85f, false),
                            KeySpec.symWeighted("(", "[", 0.5f, true, "{"),
                            KeySpec.symWeighted(")", "]", 0.5f, true, "}"),
                            KeySpec.sym("0", "+", "*", "#"),
                            KeySpec.symWeighted(".", ",", 1.0f, true, ":", ";", "/"),
                            KeySpec.special(KeySpec.CODE_ENTER, "↵", null, 0.95f, false)
                    }
            };
            NUMPAD_CACHE = proto;
        }
        return cloneRows(proto);
    }

    public static List<KeySpec> buildDevBar() {
        KeySpec[] proto = DEVBAR_CACHE;
        if (proto == null) {
            // 9 spacious ergonomic terminal keys with swipe-up alts on EVERY key
            proto = new KeySpec[]{
                    KeySpec.specialWithAltCode(KeySpec.CODE_ESC, "ESC", "^C", KeySpec.CODE_CTRL_C, 1.05f, false),
                    KeySpec.specialWithAltCode(KeySpec.CODE_TAB, "TAB", "S-TAB", KeySpec.CODE_SHIFT_TAB, 1.05f, false),
                    KeySpec.specialWithAltCode(KeySpec.CODE_CTRL, "CTRL", "ALT", KeySpec.CODE_ALT, 1.15f, false),
                    KeySpec.specialWithAltCode(KeySpec.CODE_HOME, "HM", "PGUP", KeySpec.CODE_PAGE_UP, 0.95f, false),
                    KeySpec.specialWithAltCode(KeySpec.CODE_END, "END", "PGDN", KeySpec.CODE_PAGE_DOWN, 1.0f, false),
                    KeySpec.symWeighted("|", "~", 0.9f, true, "/", "\\", "`", "-"),
                    KeySpec.specialWithAltCode(KeySpec.CODE_LEFT, "←", "W←", KeySpec.CODE_WORD_LEFT, 0.95f, true),
                    KeySpec.specialWithAltCode(KeySpec.CODE_RIGHT, "→", "W→", KeySpec.CODE_WORD_RIGHT, 0.95f, true),
                    KeySpec.specialWithAltCode(KeySpec.CODE_PASTE, "PST", "CPY", KeySpec.CODE_COPY, 1.0f, false)
            };
            DEVBAR_CACHE = proto;
        }
        List<KeySpec> out = new ArrayList<>(proto.length);
        for (int i = 0; i < proto.length; i++) {
            out.add(proto[i].copy());
        }
        return out;
    }

    private static List<List<KeySpec>> cloneRows(KeySpec[][] proto) {
        List<List<KeySpec>> rows = new ArrayList<>(proto.length);
        for (int r = 0; r < proto.length; r++) {
            KeySpec[] src = proto[r];
            List<KeySpec> row = new ArrayList<>(src.length);
            for (int i = 0; i < src.length; i++) {
                row.add(src[i].copy());
            }
            rows.add(row);
        }
        return rows;
    }

    public static final String[] GLYPH_TAB_LABELS = new String[]{
            "☠\uFE0E SYM", "∑ MTH", "→ BOX", "☺\uFE0E EMJ", "ツ KAO"
    };

    // Tab 0: Skulls, Hazard, Gothic/Occult, Stars, Suits, Chess, Legal, Keyboard/System, Zodiac, Music
    public static final String[] GLYPH_SYMBOLS = new String[]{
            "☠", "☢", "☣", "⚡", "⚔", "⛧", "☥", "☦",
            "☧", "☨", "☩", "☪", "☯", "☮", "☸", "⚜",
            "⚚", "⚠", "⛔", "✕", "✗", "✘", "✓", "✔",
            "★", "☆", "✦", "✧", "✩", "✪", "✫", "✬",
            "✭", "✮", "✯", "✰", "✴", "✵", "✶", "✷",
            "✸", "✹", "✺", "✻", "❄", "❅", "❆", "☄",
            "♠", "♣", "♥", "♦", "♤", "♧", "♡", "♢",
            "♔", "♕", "♖", "♗", "♘", "♙", "♚", "♛",
            "♜", "♝", "♞", "♟", "†", "‡", "§", "¶",
            "©", "®", "™", "℠", "℗", "№", "℃", "℉",
            "°", "′", "″", "⌘", "⌥", "⌃", "⇧", "⇪",
            "⏎", "⌫", "⌦", "⎋", "⇥", "⏻", "⏼", "⌖",
            "⌚", "⌛", "☎", "✉", "✂", "✎", "✒", "♾",
            "♪", "♫", "♬", "♭", "♮", "♯", "⛨", "⚓",
            "⚙", "⚛", "⚖", "⛓", "⚰", "⚱", "☽", "☾",
            "☉", "♀", "♂", "♈", "♉", "♊", "♋", "♌",
            "♍", "♎", "♏", "♐", "♑", "♒", "♓", "⚐"
    };

    // Tab 1: Math, Logic, Sets, Greek, Superscripts, Subscripts, Fractions, Currencies
    public static final String[] GLYPH_MATH = new String[]{
            "±", "×", "÷", "≠", "≈", "≡", "≢", "≤",
            "≥", "≪", "≫", "∞", "√", "∛", "∜", "∑",
            "∏", "∫", "∮", "∂", "∇", "∆", "∈", "∉",
            "∋", "∅", "∩", "∪", "⊂", "⊃", "⊆", "⊇",
            "∀", "∃", "∄", "¬", "∧", "∨", "⊕", "⊗",
            "⊥", "⊢", "⊨", "∴", "∵", "∝", "∠", "∥",
            "‰", "‱", "α", "β", "γ", "δ", "ε", "ζ",
            "η", "θ", "ι", "κ", "λ", "μ", "ν", "ξ",
            "π", "ρ", "σ", "ς", "τ", "υ", "φ", "χ",
            "ψ", "ω", "Γ", "Δ", "Θ", "Λ", "Ξ", "Π",
            "Σ", "Φ", "Ψ", "Ω", "⁰", "¹", "²", "³",
            "⁴", "⁵", "⁶", "⁷", "⁸", "⁹", "⁺", "⁻",
            "ⁿ", "₀", "₁", "₂", "₃", "₄", "₅", "₆",
            "₇", "₈", "₉", "½", "⅓", "⅔", "¼", "¾",
            "⅕", "⅛", "⅜", "⅝", "⅞", "$", "€", "£",
            "¥", "¢", "₹", "₽", "₩", "₿", "₪", "₫",
            "฿", "₺", "₴", "₦", "₱", "₡", "₮", "¤"
    };

    // Tab 2: Arrows, Geometric Shapes, Bullets, Shading Blocks, Box Drawing, Fancy Brackets & Quotes
    public static final String[] GLYPH_ARROWS_BOX = new String[]{
            "←", "→", "↑", "↓", "↔", "↕", "↖", "↗",
            "↘", "↙", "⇐", "⇒", "⇑", "⇓", "⇔", "⇕",
            "➔", "➜", "➝", "➞", "➤", "➥", "➦", "↩",
            "↪", "↺", "↻", "⇄", "⇅", "⇆", "⇋", "⇌",
            "⇤", "⇥", "⤒", "⤓", "•", "◦", "‣", "⁃",
            "∙", "●", "○", "◉", "◎", "◌", "◍", "◐",
            "◑", "◒", "◓", "■", "□", "▪", "▫", "▬",
            "▭", "▮", "▯", "◆", "◇", "◈", "❖", "▲",
            "△", "▴", "▵", "▶", "▷", "▸", "▹", "▼",
            "▽", "▾", "▿", "◀", "◁", "◂", "◃", "⬡",
            "⬢", "░", "▒", "▓", "█", "▀", "▄", "▌",
            "▐", "─", "│", "┌", "┐", "└", "┘", "├",
            "┤", "┬", "┴", "┼", "═", "║", "╔", "╗",
            "╚", "╝", "╠", "╣", "╦", "╩", "╬", "╱",
            "╲", "╳", "«", "»", "‹", "›", "“", "”",
            "‘", "’", "—", "–", "…", "¡", "¿", "‽",
            "⟨", "⟩", "⟪", "⟫", "「", "」", "『", "』",
            "【", "】", "〔", "〕", "〖", "〗", "⦅", "⦆"
    };

    private static final String[] RAW_GLYPH_EMOJI = new String[]{
            "💀", "☠️", "🔥", "⚡", "😈", "👹", "👺", "👻",
            "👽", "🤖", "👾", "👀", "🧠", "🫀", "🩸", "🖤",
            "❤️‍🔥", "❤️", "💔", "💯", "😂", "🤣", "😭", "😎",
            "🫡", "🤔", "😤", "🤯", "🥶", "🥵", "🤡", "🤫",
            "🫠", "🤝", "👍", "👎", "👊", "✌️", "🤘", "🤙",
            "🖕", "🙏", "💪", "🚀", "🎯", "⚔️", "🗡️", "🛡️",
            "🔫", "💣", "🧨", "🔪", "⛓️", "🔐", "🔑", "💻",
            "🖥️", "📱", "📡", "🛰️", "🔧", "⚙️", "🧪", "🧬",
            "⚠️", "🚨", "☢️", "☣️", "✅", "❌", "⭕", "⭐",
            "🌟", "💫", "✨", "💎", "👑", "🏴", "🏴‍☠️", "🕶️",
            "🎧", "🎮", "🕹️", "🎲", "🃏", "🎵", "🔊", "🔋"
    };

    // Tab 3: Expanded Emojis (filtered via Paint.hasGlyph so older Android APIs never show tofu)
    public static final String[] GLYPH_EMOJI = filterRenderableGlyphs(RAW_GLYPH_EMOJI);

    // Tab 4: Kaomojis & Text Banners (rendered wide)
    public static final String[] GLYPH_KAOMOJI = new String[]{
            "¯\\_(ツ)_/¯", "(╯°□°)╯︵ ┻━┻",
            "┬─┬ノ( º _ ºノ)", "(⌐■_■)",
            "ಠ_ಠ", "(¬_¬)",
            "(•_•)", "ʕ•ᴥ•ʔ",
            "(づ｡◕‿‿◕｡)づ", "ヽ(´▽`)/",
            "(☞ﾟヮﾟ)☞", "☜(ﾟヮﾟ☜)",
            "(×_×)", "(⊙_☉)",
            "(ง'̀-'́)ง", "╰(*°▽°*)╯",
            "╚(ಠ_ಠ)=┐", "[̲̅$̲̅(̲̅ιοο̲̅)̲̅$̲̅]",
            "☠──⚡──☠", "═══❖═══"
    };

    public static final String[][] GLYPH_PAGES = new String[][]{
            GLYPH_SYMBOLS,
            GLYPH_MATH,
            GLYPH_ARROWS_BOX,
            GLYPH_EMOJI,
            GLYPH_KAOMOJI
    };

    public static final String[] EMOJI_GRID = GLYPH_EMOJI;

    private static String[] filterRenderableGlyphs(String[] raw) {
        Paint probe;
        try {
            probe = new Paint();
        } catch (Throwable ignored) {
            return raw;
        }
        List<String> valid = new ArrayList<>(raw.length);
        for (int i = 0; i < raw.length; i++) {
            String g = raw[i];
            boolean ok = true;
            try {
                ok = probe.hasGlyph(g);
            } catch (Throwable ignored) {
                ok = true;
            }
            if (ok) {
                valid.add(g);
            }
        }
        return valid.isEmpty() ? raw : valid.toArray(new String[0]);
    }
}
