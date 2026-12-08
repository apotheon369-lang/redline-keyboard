package dev.redline.keyboard;

/** Shortcuts shared by the top strip, its settings, and the Tools drawer. */
enum RedlineToolbar {
    DEV("Terminal", ">_"),
    CLIP("Clipboard", "CLP"),
    ULTRON("Ultron deck", "◈"),
    VOICE("Voice", "🎙\uFE0E"),
    SNIPPETS("Snippets", "⚡\uFE0E"),
    EMOJI("Glyphs", "☠\uFE0E"),
    MATH("Math", "∑"),
    MARKDOWN("Markdown", "MD"),
    EDITING("Edit text", "Edit"),
    LINK("Link grab", "⇩\uFE0E"),
    TUNE("Quick tune", "◐"),
    STUDIO("KeyStudio", "✥"),
    AXIOM("Axiom", "Δ"),
    NONE("Empty", "");

    private static final RedlineToolbar[] DEFAULT_SLOTS = { DEV, CLIP, VOICE, MATH, MARKDOWN };

    /**
     * Kept for source compatibility; prefer {@link #defaultSlots()} so callers never mutate shared state.
     */
    static final RedlineToolbar[] DEFAULTS = DEFAULT_SLOTS.clone();

    final String title;
    final String label;

    RedlineToolbar(String title, String label) {
        this.title = title;
        this.label = label;
    }

    /** Returns a defensive copy of the default 5-slot toolbar configuration. */
    static RedlineToolbar[] defaultSlots() {
        return DEFAULT_SLOTS.clone();
    }
}
