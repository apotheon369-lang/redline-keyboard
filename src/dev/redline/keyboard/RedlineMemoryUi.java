package dev.redline.keyboard;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;

/**
 * Settings dialogs for {@link RedlineMemory}: stats, browse/search/delete words, text expansions,
 * forget-recent, wipe, and SAF export/import. Kept out of RedlineSettingsActivity so that file only
 * needs a few rows. No network: export/import use Storage Access Framework documents only.
 */
final class RedlineMemoryUi {
    static final int REQ_EXPORT = 761;
    static final int REQ_IMPORT = 762;
    private static final int BROWSE_LIMIT = 300;

    private RedlineMemoryUi() {
    }

    static String statsLine(Activity a) {
        RedlineMemory.Stats st = RedlineMemory.get(a).stats();
        return String.format(Locale.US, "%,d words · %,d phrases · %s",
                st.words, st.phrases, humanBytes(st.fileBytes));
    }

    private static String humanBytes(long b) {
        if (b < 1024) return b + " B";
        if (b < 1024 * 1024) return String.format(Locale.US, "%.1f KB", b / 1024f);
        return String.format(Locale.US, "%.1f MB", b / (1024f * 1024f));
    }

    static void showStats(Activity a) {
        RedlineMemory.Stats st = RedlineMemory.get(a).stats();
        String msg = String.format(Locale.US,
                "Words learned: %,d%nPersonal words (used %d+ times): %,d%nPhrases (2–3 word): %,d%n"
                        + "Apps with own weighting: %d%nAutocorrections you rejected: %,d%n"
                        + "Text expansions: %d%nOn-device size: %s%n%n"
                        + "Stored only in this app's private storage. Never backed up, never sent anywhere "
                        + "(the keyboard has no internet permission). Nothing is learned in password, "
                        + "incognito or no-learning fields, or from e-mails, links and numbers.",
                st.words, RedlineMemory.PROMOTE_USES, st.personalWords, st.phrases, st.apps,
                st.rejections, st.snippets, humanBytes(st.fileBytes));
        new AlertDialog.Builder(a, R.style.RedlineAlertDialogTheme)
                .setTitle("Memory")
                .setMessage(msg)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    // ---------------------------------------------------------------------------------------------
    // Browse / search / delete
    // ---------------------------------------------------------------------------------------------

    static void showBrowse(Activity a, RedlineTheme t) {
        final RedlineMemory mem = RedlineMemory.get(a);
        LinearLayout root = column(a);
        EditText search = new EditText(a);
        search.setHint("Search learned words");
        search.setSingleLine(true);
        search.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        search.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        search.setTextColor(t.primaryText);
        root.addView(search, matchWrap());
        final LinearLayout list = column(a);
        ScrollView sv = new ScrollView(a);
        sv.addView(list);
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(a, 360)));

        final Runnable[] render = new Runnable[1];
        render[0] = () -> {
            list.removeAllViews();
            String q = search.getText() != null ? search.getText().toString() : "";
            List<RedlineMemory.WordInfo> words = mem.browse(q, BROWSE_LIMIT);
            if (words.isEmpty()) {
                list.addView(label(a, q.isEmpty() ? "Nothing learned yet." : "No match.", t, false));
                return;
            }
            for (RedlineMemory.WordInfo w : words) {
                LinearLayout row = new LinearLayout(a);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                TextView tv = label(a, w.word + "   ×" + w.uses + " · "
                        + DateUtils.getRelativeTimeSpanString(w.lastUsedMs), t, true);
                row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                Button del = new Button(a);
                del.setText("✕");
                del.setContentDescription("Forget " + w.word);
                del.setOnClickListener(v -> {
                    mem.deleteWord(w.word);
                    render[0].run();
                });
                row.addView(del, new LinearLayout.LayoutParams(dp(a, 48), ViewGroup.LayoutParams.WRAP_CONTENT));
                list.addView(row, matchWrap());
            }
        };
        final Handler h = new Handler(Looper.getMainLooper());
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int st, int c, int af) { }
            @Override public void onTextChanged(CharSequence s, int st, int b, int c) { }
            @Override public void afterTextChanged(Editable s) {
                h.removeCallbacks(render[0]);
                h.postDelayed(render[0], 200);
            }
        });
        render[0].run();
        new AlertDialog.Builder(a, R.style.RedlineAlertDialogTheme)
                .setTitle("Learned words")
                .setView(pad(a, root))
                .setPositiveButton("Done", null)
                .setOnDismissListener(d -> h.removeCallbacks(render[0]))
                .show();
    }

    // ---------------------------------------------------------------------------------------------
    // Text expansions (snippets) + suggested expansions
    // ---------------------------------------------------------------------------------------------

    static void showSnippets(Activity a, RedlineTheme t) {
        final RedlineMemory mem = RedlineMemory.get(a);
        LinearLayout root = column(a);
        root.addView(label(a, "Type the shortcut, then Space. Backspace right after undoes it.", t, false));

        LinearLayout addRow = new LinearLayout(a);
        addRow.setOrientation(LinearLayout.HORIZONTAL);
        final EditText trig = new EditText(a);
        trig.setHint("omw");
        trig.setSingleLine(true);
        trig.setTypeface(Typeface.MONOSPACE);
        trig.setTextColor(t.primaryText);
        trig.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        addRow.addView(trig, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.35f));
        final EditText body = new EditText(a);
        body.setHint("on my way");
        body.setTextColor(t.primaryText);
        body.setMaxLines(4);
        body.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        addRow.addView(body, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.65f));
        root.addView(addRow, matchWrap());
        Button add = new Button(a);
        add.setText("Add / update");
        root.addView(add, matchWrap());

        final LinearLayout list = column(a);
        ScrollView sv = new ScrollView(a);
        sv.addView(list);
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(a, 320)));

        final Runnable[] render = new Runnable[1];
        render[0] = () -> {
            list.removeAllViews();
            Map<String, String> snips = mem.getSnippets();
            if (snips.isEmpty()) list.addView(label(a, "No expansions yet.", t, false));
            for (Map.Entry<String, String> e : snips.entrySet()) {
                LinearLayout row = new LinearLayout(a);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                TextView tv = label(a, e.getKey() + "  →  " + e.getValue().replace("\n", "↵"), t, true);
                tv.setOnClickListener(v -> {
                    trig.setText(e.getKey());
                    body.setText(e.getValue());
                });
                row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                Button del = new Button(a);
                del.setText("✕");
                del.setContentDescription("Remove expansion " + e.getKey());
                del.setOnClickListener(v -> {
                    mem.removeSnippet(e.getKey());
                    render[0].run();
                });
                row.addView(del, new LinearLayout.LayoutParams(dp(a, 48), ViewGroup.LayoutParams.WRAP_CONTENT));
                list.addView(row, matchWrap());
            }
            List<String[]> sugg = mem.suggestedSnippets(5);
            if (!sugg.isEmpty()) {
                TextView hdr = label(a, "SUGGESTED — phrases you type a lot", t, false);
                hdr.setTextColor(t.accentPrimary);
                hdr.setPadding(0, dp(a, 12), 0, dp(a, 4));
                list.addView(hdr);
                for (String[] s : sugg) {
                    Button b = new Button(a);
                    b.setAllCaps(false);
                    b.setText("+  " + s[0] + "  →  " + s[1]);
                    b.setOnClickListener(v -> {
                        mem.putSnippet(s[0], s[1]);
                        render[0].run();
                    });
                    list.addView(b, matchWrap());
                }
            }
        };
        add.setOnClickListener(v -> {
            String tr = trig.getText() != null ? trig.getText().toString() : "";
            String bd = body.getText() != null ? body.getText().toString() : "";
            if (!mem.putSnippet(tr, bd)) {
                Toast.makeText(a, "Shortcut: 1–" + RedlineMemory.MAX_TRIGGER_LEN
                        + " characters, no spaces; text can't be empty.", Toast.LENGTH_LONG).show();
                return;
            }
            trig.setText("");
            body.setText("");
            render[0].run();
        });
        render[0].run();
        new AlertDialog.Builder(a, R.style.RedlineAlertDialogTheme)
                .setTitle("Text expansions")
                .setView(pad(a, root))
                .setPositiveButton("Done", null)
                .show();
    }

    // ---------------------------------------------------------------------------------------------
    // Forget / wipe
    // ---------------------------------------------------------------------------------------------

    static void confirmForget(Activity a, long windowMs, String what, Runnable after) {
        new AlertDialog.Builder(a, R.style.RedlineAlertDialogTheme)
                .setTitle("Forget the " + what + "?")
                .setMessage("Erases every word and phrase you used in the " + what
                        + " (including older words you used again in that time). Text expansions are kept.")
                .setPositiveButton("Forget", (d, w) -> {
                    int n = RedlineMemory.get(a).forgetSince(System.currentTimeMillis() - windowMs);
                    Toast.makeText(a, "Forgot " + n + " entries.", Toast.LENGTH_SHORT).show();
                    if (after != null) after.run();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    static void confirmWipe(Activity a, Runnable after) {
        new AlertDialog.Builder(a, R.style.RedlineAlertDialogTheme)
                .setTitle("Wipe all memory?")
                .setMessage("Deletes every learned word, phrase, habit, rejected correction and text "
                        + "expansion from this device, plus the keyboard's learned-word list. This can't be undone.")
                .setPositiveButton("Wipe", (d, w) -> {
                    RedlineMemory.get(a).wipeAll();
                    Toast.makeText(a, "Memory wiped.", Toast.LENGTH_SHORT).show();
                    if (after != null) after.run();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    // ---------------------------------------------------------------------------------------------
    // Export / import via Storage Access Framework (user picks the file; no network)
    // ---------------------------------------------------------------------------------------------

    static void startExport(Activity a) {
        new AlertDialog.Builder(a, R.style.RedlineAlertDialogTheme)
                .setTitle("Export memory")
                .setMessage("The file is NOT encrypted: it holds the words and phrases you type. "
                        + "Keep it somewhere private.")
                .setPositiveButton("Choose file", (d, w) -> {
                    Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("application/octet-stream");
                    i.putExtra(Intent.EXTRA_TITLE, "redline-memory.rlm");
                    launch(a, i, REQ_EXPORT);
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    static void startImport(Activity a) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        launch(a, i, REQ_IMPORT);
    }

    @SuppressWarnings("deprecation")
    private static void launch(Activity a, Intent i, int req) {
        try {
            a.startActivityForResult(i, req);
        } catch (Throwable t) {
            Toast.makeText(a, "No file picker available.", Toast.LENGTH_SHORT).show();
        }
    }

    /** Returns true if the result belonged to memory export/import. */
    static boolean handleActivityResult(Activity a, int requestCode, Uri uri, ExecutorService bg,
                                        Runnable after) {
        if (requestCode != REQ_EXPORT && requestCode != REQ_IMPORT) return false;
        if (uri == null || bg == null || bg.isShutdown()) return true;
        final boolean export = requestCode == REQ_EXPORT;
        final RedlineMemory mem = RedlineMemory.get(a);
        bg.execute(() -> {
            String msg;
            try {
                if (export) {
                    try (OutputStream os = a.getContentResolver().openOutputStream(uri, "wt")) {
                        if (os == null) throw new java.io.IOException("no stream");
                        mem.exportTo(os);
                    }
                    msg = "Memory exported.";
                } else {
                    int words;
                    try (InputStream is = a.getContentResolver().openInputStream(uri)) {
                        if (is == null) throw new java.io.IOException("no stream");
                        words = mem.importFrom(is);
                    }
                    msg = String.format(Locale.US, "Memory imported · %,d words.", words);
                }
            } catch (Throwable t) {
                msg = export ? "Export failed." : "Import failed: not a Redline memory file.";
            }
            final String m = msg;
            a.runOnUiThread(() -> {
                if (a.isFinishing() || a.isDestroyed()) return;
                Toast.makeText(a, m, Toast.LENGTH_LONG).show();
                if (after != null) after.run();
            });
        });
        return true;
    }

    // ---------------------------------------------------------------------------------------------
    // Tiny view helpers
    // ---------------------------------------------------------------------------------------------

    private static LinearLayout column(Activity a) {
        LinearLayout l = new LinearLayout(a);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private static TextView label(Activity a, String text, RedlineTheme t, boolean mono) {
        TextView tv = new TextView(a);
        tv.setText(text);
        tv.setTextColor(t.primaryText);
        tv.setTextSize(13.5f);
        if (mono) tv.setTypeface(Typeface.MONOSPACE);
        tv.setPadding(0, dp(a, 4), 0, dp(a, 4));
        return tv;
    }

    private static LinearLayout pad(Activity a, LinearLayout v) {
        int p = dp(a, 18);
        v.setPadding(p, dp(a, 8), p, 0);
        return v;
    }

    private static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static int dp(Activity a, int v) {
        return Math.round(v * a.getResources().getDisplayMetrics().density);
    }
}
