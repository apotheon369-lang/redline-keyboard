package dev.redline.keyboard;

import android.graphics.Paint;
import android.graphics.Typeface;
import java.util.ArrayList;
import java.util.List;

/** Keyboard palettes. The displayed label can differ from what the editor receives. */
final class RedlineWritingKeys {
    static final class Entry {
        enum Kind {
            TEXT,
            PAIR,
            BACKSPACE,
            OUTDENT
        }

        final String label;
        final String before;
        final String after;
        final Kind kind;

        Entry(String label, String before, String after) {
            this(label, before, after,
                    (after != null && !after.isEmpty()) ? Kind.PAIR
                            : ((before == null || before.isEmpty()) && "⌫".equals(label)
                                    ? Kind.BACKSPACE : Kind.TEXT));
        }

        Entry(String label, String before, String after, Kind kind) {
            this.label = label;
            this.before = before;
            this.after = after;
            this.kind = kind;
        }
    }

    static final String[] MATH_TABS = {"Calc", "Sets", "Greek", "Power", "Stats", "Arrows", "More"};
    static final Entry[][] MATH = {
        symbols(
            "7", "8", "9", "÷", "×", "−",
            "4", "5", "6", "+", "±", "∓",
            "1", "2", "3", "=", "≠", "≈",
            "0", ".", "␣", "⌫", "%", "^",
            ",", "‰", "°", "(", ")", "[",
            "]", "{", "}", "<", ">", "≤",
            "≥", "≪", "≫", "≡", "≢", "≅",
            "≃", "∼", "∝", "∞", "√", "∛",
            "∜", "∑", "∏", "∐", "∫", "∬",
            "∭", "∮", "∯", "∰", "∂", "∇",
            "∆", "ℏ", "∠", "∡", "⊥", "∥",
            "⊿", "⊕", "⊖", "⊗", "⊘", "⊙",
            "·", "⋅", "∙", "∣", "∤", "…",
            "⋯"
        ),
        symbols(
            "∈", "∉", "∋", "∌", "⊂", "⊃", "⊆", "⊇", "⊊", "⊋", "⊄", "⊅", "⊈", "⊉",
            "∪", "∩", "⋃", "⋂", "∅", "∖", "∁", "△", "⨯",
            "∀", "∃", "∄", "¬", "∧", "∨", "⊻", "⊼", "⊽", "⊤", "⊥", "⊢", "⊨", "⊬", "⊭",
            "ℕ", "ℤ", "ℚ", "ℝ", "ℂ", "ℍ", "ℙ", "ℵ", "ℶ", "℘", "ℓ"
        ),
        symbols(
            "α", "β", "γ", "δ", "ε", "ζ", "η", "θ", "ι", "κ", "λ", "μ",
            "ν", "ξ", "ο", "π", "ρ", "σ", "τ", "υ", "φ", "χ", "ψ", "ω",
            "Α", "Β", "Γ", "Δ", "Ε", "Ζ", "Η", "Θ", "Ι", "Κ", "Λ", "Μ",
            "Ν", "Ξ", "Ο", "Π", "Ρ", "Σ", "Τ", "Υ", "Φ", "Χ", "Ψ", "Ω",
            "ϵ", "ϑ", "ϰ", "ϖ", "ϱ", "ς", "ϕ"
        ),
        symbols(
            "⁰", "¹", "²", "³", "⁴", "⁵", "⁶", "⁷", "⁸", "⁹", "⁺", "⁻", "⁼", "⁽", "⁾", "ⁿ", "ⁱ",
            "₀", "₁", "₂", "₃", "₄", "₅", "₆", "₇", "₈", "₉", "₊", "₋", "₌", "₍", "₎",
            "ₐ", "ₑ", "ₕ", "ᵢ", "ⱼ", "ₖ", "ₗ", "ₘ", "ₙ", "ₒ", "ₚ", "ᵣ", "ₛ", "ₜ", "ᵤ", "ᵥ", "ₓ",
            "½", "⅓", "⅔", "¼", "¾", "⅕", "⅖", "⅗", "⅘", "⅙", "⅚", "⅐", "⅛", "⅜", "⅝", "⅞", "⅑", "⅒",
            "⁄", "^", "_"
        ),
        {
            text("x̄", "x̄"), text("ȳ", "ȳ"), text("μ", "μ"), text("σ", "σ"),
            text("σ²", "σ²"), text("ρ", "ρ"), text("χ²", "χ²"), text("p̂", "p̂"),
            text("x̃", "x̃"), text("ℙ", "ℙ"), text("𝔼", "𝔼"), text("ℕ", "ℕ"),
            text("∑", "∑"), text("∏", "∏"), text("√", "√"), text("∝", "∝"),
            text("∼", "∼"), text("≈", "≈"), text("≔", "≔"), text("≜", "≜"),
            text("≟", "≟"), text("∴", "∴"), text("∵", "∵"),
            pair("log", "log(", ")"), pair("ln", "ln(", ")"), pair("exp", "exp(", ")"),
            pair("lim", "lim(", ")"), pair("sin", "sin(", ")"), pair("cos", "cos(", ")"),
            pair("tan", "tan(", ")"), pair("asin", "asin(", ")"), pair("acos", "acos(", ")"),
            pair("atan", "atan(", ")"), pair("sinh", "sinh(", ")"), pair("cosh", "cosh(", ")"),
            pair("tanh", "tanh(", ")"), text("mod", " mod "),
            pair("gcd", "gcd(", ")"), pair("lcm", "lcm(", ")"), pair("det", "det(", ")"),
            pair("min", "min(", ")"), pair("max", "max(", ")"),
            pair("argmin", "argmin(", ")"), pair("argmax", "argmax(", ")"),
            text("!", "!"), pair("| |", "|", "|"), pair("‖ ‖", "‖", "‖"),
            pair("⌊ ⌋", "⌊", "⌋"), pair("⌈ ⌉", "⌈", "⌉"), pair("⟨ ⟩", "⟨", "⟩")
        },
        symbols(
            "←", "→", "↑", "↓", "↔", "↕", "↖", "↗", "↘", "↙",
            "⇐", "⇒", "⇑", "⇓", "⇔", "⇕", "↦", "↤", "⟵", "⟶",
            "⟷", "⟸", "⟹", "⟺", "⟼", "↪", "↩", "↣", "↠", "↞",
            "⇀", "↼", "↽", "⇁", "⇌", "⇋", "↛", "↚", "⇏", "⇍",
            "⇎", "↝", "↜", "⤴", "⤵"
        ),
        advancedOperators(null)
    };

    static final String[] MD_TABS = {"Style", "Lists", "Links", "Blocks", "Notes"};
    static final Entry[][] MD = {
        {
            pair("Bold", "**", "**"), pair("Italic", "*", "*"), pair("Bold italic", "***", "***"),
            pair("Strike", "~~", "~~"), pair("Highlight", "==", "=="), pair("Inline code", "`", "`"),
            pair("Comment", "%%", "%%"), text("Hard break", "  \n"), text("Divider", "\n---\n"),
            text("Heading 1", "# "), text("Heading 2", "## "), text("Heading 3", "### "),
            text("Heading 4", "#### "), text("Heading 5", "##### "), text("Heading 6", "###### ")
        },
        {
            text("Bullet", "- "), text("Numbered", "1. "), text("Task", "- [ ] "), text("Done", "- [x] "),
            text("In progress", "- [/] "), text("Canceled", "- [-] "), text("Quote", "> "),
            text("Indent", "    "), outdent("Outdent"),
            text("Due date", "📅 "), text("High priority", "⏫ ")
        },
        {
            pair("Wiki link", "[[", "]]"), pair("Wiki alias", "[[", "|alias]]"),
            pair("Embed note", "![[", "]]"), pair("Link", "[", "](https://)"),
            pair("Image", "![", "](https://)"), pair("Autolink", "<", ">"),
            pair("Footnote", "[^", "]"), text("Footnote def", "[^1]: "), text("Tag", "#"),
            text("Block ID", " ^")
        },
        {
            pair("Code fence", "```\n", "\n```"),
            pair("Code (lang)", "```", "\n\n```"),
            pair("Bash", "```bash\n", "\n```"),
            pair("Python", "```python\n", "\n```"),
            pair("JSON", "```json\n", "\n```"),
            pair("Diff", "```diff\n", "\n```"),
            pair("Mermaid", "```mermaid\n", "\n```"),
            pair("Inline math", "$", "$"),
            pair("Math block", "$$\n", "\n$$"),
            text("Table", "| Name | Value |\n| --- | --- |\n|  |  |\n"),
            pair("Details", "<details>\n<summary>Title</summary>\n\n", "\n</details>"),
            pair("Dataview", "```dataview\n", "\n```"),
            pair("YAML", "---\n", "\n---")
        },
        {
            text("Note", "> [!note]\n> "), text("Tip", "> [!tip]\n> "),
            text("Info", "> [!info]\n> "), text("Warning", "> [!warning]\n> "),
            text("Important", "> [!important]\n> "), text("Fold closed", "> [!note]- Title\n> "),
            text("Fold open", "> [!note]+ Title\n> "),
            text("Daily note", "# Daily Log\n\n> [!tip] Top outcomes\n> - [ ] \n\n## Quick Log\n- "),
            text("Meeting", "# Meeting\n\n## Agenda\n- \n\n## Decisions\n- \n\n## Actions\n- [ ] ")
        }
    };

    private static volatile Entry[] cachedMathMoreWithFace;
    private static volatile Typeface cachedMathFaceRef;

    private RedlineWritingKeys() {}

    /**
     * Returns Math panel entries for {@code tabIndex}. For the "More" tab (index 6), probes
     * {@link Paint#hasGlyph(String)} using the bundled {@code noto-sans-math.ttf} typeface when
     * available so older API 26-29 devices do not drop renderable Unicode math operators.
     */
    static Entry[] mathEntries(int tabIndex, Typeface mathFace) {
        if (tabIndex < 0 || tabIndex >= MATH.length) return MATH[0];
        if (tabIndex != MATH.length - 1 || mathFace == null) {
            return MATH[tabIndex];
        }
        Entry[] cached = cachedMathMoreWithFace;
        if (cached != null && cachedMathFaceRef == mathFace) {
            return cached;
        }
        Paint probe = new Paint();
        probe.setTypeface(mathFace);
        Entry[] built = advancedOperators(probe);
        cachedMathFaceRef = mathFace;
        cachedMathMoreWithFace = built;
        return built;
    }

    /**
     * Filters Unicode mathematical operator blocks through {@link Paint#hasGlyph(String)}
     * so the "More" tab never renders missing-glyph (.notdef) tofu boxes.
     */
    static Entry[] advancedOperators(Paint probe) {
        Paint paint = probe;
        if (paint == null) {
            try {
                paint = new Paint();
            } catch (Throwable ignored) {
                paint = null;
            }
        }
        int[][] blocks = {
            {0x2200, 0x22FF}, {0x27C0, 0x27EF}, {0x27F0, 0x27FF},
            {0x2900, 0x297F}, {0x2980, 0x29FF}, {0x2A00, 0x2AFF}
        };
        List<Entry> entries = new ArrayList<>(512);
        char[] chars = new char[2];
        for (int[] block : blocks) {
            for (int cp = block[0]; cp <= block[1]; cp++) {
                if (!Character.isDefined(cp) || Character.isISOControl(cp)) continue;
                int type = Character.getType(cp);
                if (type == Character.PRIVATE_USE || type == Character.SURROGATE
                        || type == Character.UNASSIGNED) {
                    continue;
                }
                int len = Character.toChars(cp, chars, 0);
                String symbol = new String(chars, 0, len);
                if (hasRenderableGlyph(paint, symbol)) {
                    entries.add(text(symbol, symbol));
                }
            }
        }
        return entries.toArray(new Entry[0]);
    }

    private static boolean hasRenderableGlyph(Paint paint, String symbol) {
        if (paint == null) return true;
        try {
            return paint.hasGlyph(symbol);
        } catch (Throwable ignored) {
            return true;
        }
    }

    private static Entry[] symbols(String... tokens) {
        Entry[] entries = new Entry[tokens.length];
        for (int i = 0; i < tokens.length; i++) {
            String token = tokens[i];
            if ("␣".equals(token)) {
                entries[i] = text(token, " ");
            } else if ("⌫".equals(token)) {
                entries[i] = new Entry(token, "", "", Entry.Kind.BACKSPACE);
            } else {
                entries[i] = text(token, token);
            }
        }
        return entries;
    }

    private static Entry text(String label, String value) {
        return new Entry(label, value, "", Entry.Kind.TEXT);
    }

    private static Entry pair(String label, String before, String after) {
        return new Entry(label, before, after, Entry.Kind.PAIR);
    }

    private static Entry outdent(String label) {
        return new Entry(label, "", "", Entry.Kind.OUTDENT);
    }
}
