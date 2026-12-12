package dev.redline.keyboard;

import android.content.Context;
import android.os.SystemClock;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Redline v4.0.0 APEX Offline AI Autocorrect + Contextual Bigram + O(log N) Prefix Engine.
 *
 * - 75,000-word frequency-ranked lexicon (res/raw/words.txt, built by docs/vocab/build_vocab.py)
 *   with display casing (London, iPhone), lock-free immutable DictSnapshot
 *   (sorted 2-char radix prefix index, parallel length/rank/bitmask arrays, O(1) 1-char index)
 * - Sub-0.3ms Ukkonen banded proximity DP (|i-j| <= 3) with 26x26 live-geometry LUT,
 *   26-bit letter-presence bitmask pruning, reachable length bounds & 2-word missed-space split
 * - Unified smoothed contextual bigram model blending static + user bigrams with sentence reset;
 *   bundled phrase table (res/raw/bigrams.txt: bigrams, trigrams, sentence starters) loaded off-thread
 * - Blocklist (user words + built-in offensive filter) and PersonalModel seam for RedlineMemory
 * - Strict incognito isolation on all read & write paths + copy-on-write UserLearningSnapshot
 * - Atomic fsync persistence with debounced single-writer loop and zero startup races
 */
public final class WordEngine {
    private static final int MAX_SUGGESTIONS = 3;
    private static final int MAX_WORD_LEN = 24;
    private static final int DP_BAND = 3;
    private static final int RADIX_DIM = 27; // 'a'..'z' (0..25), other/apostrophe (26)
    private static final int TOP_1CHAR_LIMIT = 24;
    private static final int MAX_USER_WORDS = 2000;
    private static final int MAX_BIGRAM_KEYS = 1500;
    private static final int MAX_BIGRAMS_PER_KEY = 10;
    private static final int USER_WORD_INITIAL_BOOST = 3;
    private static final int USER_WORD_STEP = 2;
    private static final int USER_WORD_MAX_BOOST = 60;
    private static final int USER_BIGRAM_INITIAL_BOOST = 3;
    private static final int USER_BIGRAM_STEP = 2;
    private static final int USER_BIGRAM_MAX_BOOST = 40;
    private static final long SAVE_DEBOUNCE_MS = 2500L;
    private static final String USER_DICT_FILENAME = "redline_user_learning.tsv";

    public interface LoadListener {
        void onDictionaryLoaded(List<String> words);
    }

    // ── A5: vocab ── seam for personal memory (A6 RedlineMemory), blocklist, context table
    /**
     * Pluggable personal-score provider (the "super memory"). WordEngine calls it on hot paths
     * (every keystroke's suggestions, every swipe candidate that survives pruning), so
     * implementations must be thread-safe, non-blocking, allocation-free and fast (~1 µs).
     * All strings passed in are lowercase. WordEngine never calls it while learning is paused
     * (incognito / password fields) and never surfaces a blocked word it returns.
     */
    public interface PersonalModel {
        /**
         * Personal affinity of {@code candidate} in [0, 1]; 0 = no opinion.
         * {@code prevWord} is the previous word in the sentence, or null when there is no context
         * (first word, or a plain completion request).
         */
        float boost(String prevWord, String candidate);

        /**
         * Up to {@code max} personal next-word picks for the context, best first, or null.
         * {@code prev2} (the word before {@code prevWord}) may be null.
         */
        String[] predict(String prev2, String prevWord, int max);
    }

    /** Words above this rank are handed to the swipe decoder (its index costs ~450 bytes/word). */
    public static final int SWIPE_LEXICON_CAP = 26000;
    /** Valid-but-rare words past this rank may still be corrected to a very common near-key word. */
    private static final int RARE_VALID_RANK = 50000;
    private static final String BIGRAMS_RES = "bigrams";
    private static final String BLOCKLIST_RES = "blocked_builtin";

    private volatile PersonalModel personalModel = null;
    // Immutable blocklist snapshots, swapped atomically (read lock-free on hot paths)
    private volatile BlockList builtinBlock = BlockList.EMPTY;
    private volatile BlockList userBlock = BlockList.EMPTY;
    private volatile boolean builtinFilterOn = true;
    // Next-word context table: "word" -> nexts, "w1 w2" -> nexts (trigram), "^" -> sentence starters
    private volatile Map<String, String[]> ctxNext = STATIC_BIGRAMS;

    /** Plugs in (or removes, with null) the personal-memory scorer. Safe to call from any thread. */
    public void setPersonalModel(PersonalModel model) {
        personalModel = model;
    }

    public PersonalModel getPersonalModel() {
        return personalModel;
    }

    /**
     * True when {@code word} must never be suggested, auto-corrected to, swiped or learned:
     * it is on the user's blocklist, or on the built-in offensive list while that filter is on.
     * Case-insensitive; cheap enough for per-candidate checks.
     */
    public boolean isBlocked(String word) {
        if (word == null || word.isEmpty()) return false;
        String low = word.toLowerCase(Locale.US);
        if (userBlock.matches(low)) return true;
        return builtinFilterOn && builtinBlock.matches(low);
    }

    /** Replaces the user's blocked words (lowercased; "stem*" blocks every word starting with stem). */
    public void setUserBlockedWords(java.util.Collection<String> words) {
        BlockList bl = BlockList.from(words);
        userBlock = bl;
        purgeBlockedFromLearning();
    }

    /** Built-in offensive/slur filter switch (default on). */
    public void setBuiltinFilterEnabled(boolean on) {
        builtinFilterOn = on;
        if (on) purgeBlockedFromLearning();
    }

    public boolean isBuiltinFilterEnabled() {
        return builtinFilterOn;
    }

    /** True if {@code word} is in the bundled lexicon (case-insensitive). */
    public boolean isKnownWord(String word) {
        if (word == null || word.isEmpty()) return false;
        return dict.wordRank.containsKey(word.toLowerCase(Locale.US));
    }

    /** Frequency rank of {@code word} in the bundled lexicon (0 = most common), or -1 if unknown. */
    public int getWordRank(String word) {
        if (word == null || word.isEmpty()) return -1;
        Integer r = dict.wordRank.get(word.toLowerCase(Locale.US));
        return r != null ? r : -1;
    }

    /** Number of words in the loaded lexicon (0 until loadAsync finishes). */
    public int getLexiconSize() {
        return dict.words.size();
    }

    private float personalBoost(String normPrev, String candLower) {
        PersonalModel pm = personalModel;
        if (pm == null || learningPaused) return 0f;
        try {
            float b = pm.boost(normPrev, candLower);
            if (!(b > 0f)) return 0f; // also rejects NaN
            return b > 1f ? 1f : b;
        } catch (Throwable ignored) {
            return 0f;
        }
    }

    private void purgeBlockedFromLearning() {
        boolean changed = false;
        synchronized (userDataLock) {
            java.util.Iterator<String> it = userBoost.keySet().iterator();
            while (it.hasNext()) {
                if (isBlocked(it.next())) {
                    it.remove();
                    changed = true;
                }
            }
            java.util.Iterator<Map.Entry<String, Map<String, Integer>>> bit = userBigrams.entrySet().iterator();
            while (bit.hasNext()) {
                Map.Entry<String, Map<String, Integer>> e = bit.next();
                if (isBlocked(e.getKey())) {
                    bit.remove();
                    changed = true;
                    continue;
                }
                java.util.Iterator<String> nit = e.getValue().keySet().iterator();
                while (nit.hasNext()) {
                    if (isBlocked(nit.next())) {
                        nit.remove();
                        changed = true;
                    }
                }
                if (e.getValue().isEmpty()) bit.remove();
            }
            if (changed) userSnap = buildFullUserSnapshotLocked();
        }
        if (changed) scheduleSave(false);
    }

    /** Immutable exact-word set + prefix stems ("fag*"). */
    private static final class BlockList {
        static final BlockList EMPTY = new BlockList(Collections.<String>emptySet(), new String[0]);
        final Set<String> exact;
        final String[] stems;

        BlockList(Set<String> exact, String[] stems) {
            this.exact = exact;
            this.stems = stems;
        }

        boolean matches(String low) {
            if (exact.contains(low)) return true;
            for (String s : stems) {
                if (low.startsWith(s)) return true;
            }
            return false;
        }

        static BlockList from(java.util.Collection<String> words) {
            if (words == null || words.isEmpty()) return EMPTY;
            Set<String> ex = new HashSet<>();
            List<String> st = new ArrayList<>();
            for (String raw : words) {
                if (raw == null) continue;
                String w = raw.trim().toLowerCase(Locale.US);
                if (w.isEmpty() || w.startsWith("#") || w.startsWith("[")) continue;
                if (w.endsWith("*")) {
                    String stem = w.substring(0, w.length() - 1).trim();
                    if (stem.length() >= 2) st.add(stem);
                } else {
                    ex.add(w);
                }
            }
            if (ex.isEmpty() && st.isEmpty()) return EMPTY;
            return new BlockList(Collections.unmodifiableSet(ex), st.toArray(new String[0]));
        }
    }
    // ── end A5: vocab ──

    // Standard QWERTY 2D key coordinates for default 26x26 proximity LUT
    private static final float[] QWERTY_X = new float[26];
    private static final float[] QWERTY_Y = new float[26];
    private static final GeoLut DEFAULT_GEO_LUT;

    static {
        String[] rows = {"qwertyuiop", "asdfghjkl", "zxcvbnm"};
        float[] off = {0f, 0.45f, 1.45f};
        for (int r = 0; r < 3; r++) {
            for (int c = 0; c < rows[r].length(); c++) {
                int idx = rows[r].charAt(c) - 'a';
                QWERTY_X[idx] = off[r] + c;
                QWERTY_Y[idx] = r;
            }
        }
        DEFAULT_GEO_LUT = GeoLut.fromNormalized(QWERTY_X, QWERTY_Y);
    }

    // Broken tokenizer contraction-stem artifacts present in words.txt that pollute suggestions & swipe
    private static final Set<String> EXCLUDED_JUNK = new HashSet<>(Arrays.asList(
            "didn", "doesn", "isn", "aren", "wasn", "weren", "hasn", "hadn",
            "wouldn", "couldn", "shouldn", "mustn", "ain", "ve", "ll", "nt", "ther"
    ));

    // Missing common English contractions injected into dictionary at load time
    private static final String[] EXTRA_CONTRACTIONS = {
            "he's", "she's", "where's", "when's", "why's", "how's",
            "he'll", "she'll", "he'd", "she'd", "it'll", "it'd",
            "that'll", "that'd", "who'll", "who'd", "who've",
            "what'll", "what'd", "could've", "would've", "should've",
            "might've", "must've", "y'all", "o'clock", "ma'am"
    };

    // Essential developer / Linux / Termux / modern slang terms to protect from false-positive autocorrect
    private static final String[] EXTRA_TECH_AND_SLANG = {
            "vim", "nvim", "tmux", "zsh", "bash", "sudo", "chmod", "chown", "grep",
            "awk", "sed", "curl", "wget", "git", "npm", "pip", "cargo", "docker",
            "kubectl", "nginx", "redis", "postgres", "sqlite", "mongo", "kafka",
            "pytorch", "regex", "async", "await", "const", "struct", "enum", "impl",
            "func", "bool", "uint", "json", "yaml", "toml", "html", "css", "http",
            "https", "ssh", "sql", "api", "sdk", "cli", "gui", "cpu", "gpu", "ram",
            "ssd", "usb", "vpn", "dns", "tcp", "udp", "tls", "jwt", "oauth", "grpc",
            "wasm", "llvm", "cuda", "gg", "wp", "fr", "rn", "dm", "smh", "ngl",
            "fyi", "afk", "wip", "nvm", "irl", "tldr", "diy", "wtf", "bro", "bruh",
            "redline", "sith", "apk", "apks", "adb", "termux", "tonite", "thx", "pls", "kb", "wifi", "repo", "repos",
            "fam", "vibe", "vibes", "legit", "lowkey", "highkey", "sus", "yeet"
    };

    // Unambiguous typos & capitalization/contraction fixes (never valid standalone lowercase words)
    private static final Map<String, String> QUICK_FIX = new HashMap<>();
    // Ambiguous contractions that are also valid words or acronyms (skipped on ALL-CAPS, context, or user undo)
    private static final Map<String, String> AMBIGUOUS_FIX = new HashMap<>();
    // Non-forced contraction suggestions shown in suggestion strip (never auto-replaced without strong context)
    private static final Map<String, String> CONTRACTION_HINT = new HashMap<>();

    // Previous-word context sets for disambiguating AMBIGUOUS_FIX & "its"/"it's"
    private static final Set<String> LETS_VERB_PREV = new HashSet<>(Arrays.asList(
            "it", "that", "this", "he", "she", "which", "who", "what", "never",
            "always", "just", "also", "still", "even", "often", "usually", "rarely",
            "sometimes", "only", "really", "easily", "simply", "actually", "barely"
    ));

    private static final Set<String> ILL_ADJ_PREV = new HashSet<>(Arrays.asList(
            "am", "is", "was", "are", "were", "be", "been", "being", "feel", "feels",
            "feeling", "felt", "get", "gets", "getting", "got", "look", "looks",
            "looked", "seem", "seems", "seemed", "become", "became", "fell", "fall",
            "very", "too", "quite", "seriously", "critically", "gravely", "mentally",
            "terminally", "physically", "chronically", "horribly", "terribly",
            "slightly", "somewhat", "pretty", "extremely", "severely", "acutely",
            "an", "the", "no", "any", "speak", "spoke", "mean", "meant"
    ));

    private static final Set<String> ID_NOUN_PREV = new HashSet<>(Arrays.asList(
            "my", "your", "his", "her", "their", "our", "the", "an", "a", "user",
            "app", "package", "session", "device", "order", "account", "photo",
            "student", "employee", "tax", "caller", "face", "touch", "valid",
            "new", "old", "same", "unique", "by", "with", "for", "of", "no", "check"
    ));

    private static final Set<String> ITS_CONTRACTION_PREV = new HashSet<>(Arrays.asList(
            "yes", "yeah", "yep", "nope", "oh", "well", "hey", "okay", "ok",
            "actually", "honestly", "obviously", "clearly", "apparently", "maybe",
            "probably", "hopefully", "luckily", "unfortunately", "glad", "sure",
            "bet", "guess", "suppose", "think", "believe", "means", "mean"
    ));

    static {
        // Unambiguous pronoun/contraction casing & missing-apostrophe fixes
        QUICK_FIX.put("i", "I");
        QUICK_FIX.put("i'm", "I'm");
        QUICK_FIX.put("i've", "I've");
        QUICK_FIX.put("i'll", "I'll");
        QUICK_FIX.put("i'd", "I'd");
        QUICK_FIX.put("ive", "I've");
        QUICK_FIX.put("dont", "don't");
        QUICK_FIX.put("didnt", "didn't");
        QUICK_FIX.put("doesnt", "doesn't");
        QUICK_FIX.put("isnt", "isn't");
        QUICK_FIX.put("arent", "aren't");
        QUICK_FIX.put("wasnt", "wasn't");
        QUICK_FIX.put("werent", "weren't");
        QUICK_FIX.put("havent", "haven't");
        QUICK_FIX.put("hasnt", "hasn't");
        QUICK_FIX.put("hadnt", "hadn't");
        QUICK_FIX.put("wouldnt", "wouldn't");
        QUICK_FIX.put("couldnt", "couldn't");
        QUICK_FIX.put("shouldnt", "shouldn't");
        QUICK_FIX.put("mustnt", "mustn't");
        QUICK_FIX.put("youre", "you're");
        QUICK_FIX.put("youve", "you've");
        QUICK_FIX.put("youll", "you'll");
        QUICK_FIX.put("youd", "you'd");
        QUICK_FIX.put("theyre", "they're");
        QUICK_FIX.put("theyve", "they've");
        QUICK_FIX.put("theyll", "they'll");
        QUICK_FIX.put("theyd", "they'd");
        QUICK_FIX.put("weve", "we've");
        QUICK_FIX.put("thats", "that's");
        QUICK_FIX.put("whats", "what's");
        QUICK_FIX.put("whos", "who's");
        QUICK_FIX.put("heres", "here's");
        QUICK_FIX.put("theres", "there's");
        QUICK_FIX.put("wheres", "where's");
        QUICK_FIX.put("whens", "when's");
        QUICK_FIX.put("whys", "why's");
        QUICK_FIX.put("hows", "how's");
        QUICK_FIX.put("hes", "he's");
        QUICK_FIX.put("shes", "she's");
        QUICK_FIX.put("itll", "it'll");
        QUICK_FIX.put("itd", "it'd");
        QUICK_FIX.put("thatll", "that'll");
        QUICK_FIX.put("thatd", "that'd");
        QUICK_FIX.put("whod", "who'd");
        QUICK_FIX.put("wholl", "who'll");
        QUICK_FIX.put("whove", "who've");
        QUICK_FIX.put("whatll", "what'll");
        QUICK_FIX.put("whatd", "what'd");
        QUICK_FIX.put("wouldve", "would've");
        QUICK_FIX.put("couldve", "could've");
        QUICK_FIX.put("shouldve", "should've");
        QUICK_FIX.put("mightve", "might've");
        QUICK_FIX.put("mustve", "must've");
        QUICK_FIX.put("aint", "ain't");
        QUICK_FIX.put("yall", "y'all");
        QUICK_FIX.put("oclock", "o'clock");
        QUICK_FIX.put("maam", "ma'am");

        // Notorious typos
        QUICK_FIX.put("teh", "the");
        QUICK_FIX.put("tge", "the");
        QUICK_FIX.put("hte", "the");
        QUICK_FIX.put("adn", "and");
        QUICK_FIX.put("nad", "and");
        QUICK_FIX.put("taht", "that");
        QUICK_FIX.put("wiht", "with");
        QUICK_FIX.put("becuase", "because");
        QUICK_FIX.put("bcuz", "because");
        QUICK_FIX.put("recieve", "receive");
        QUICK_FIX.put("definately", "definitely");
        QUICK_FIX.put("definitly", "definitely");
        QUICK_FIX.put("seperate", "separate");
        QUICK_FIX.put("untill", "until");
        QUICK_FIX.put("tommorow", "tomorrow");
        QUICK_FIX.put("tomorow", "tomorrow");
        QUICK_FIX.put("conplexity", "complexity");
        QUICK_FIX.put("keybaord", "keyboard");
        QUICK_FIX.put("keybord", "keyboard");
        QUICK_FIX.put("swpie", "swipe");
        QUICK_FIX.put("acurate", "accurate");
        QUICK_FIX.put("awesoem", "awesome");
        QUICK_FIX.put("woudl", "would");
        QUICK_FIX.put("coudl", "could");
        QUICK_FIX.put("shoudl", "should");
        QUICK_FIX.put("realy", "really");
        QUICK_FIX.put("helo", "hello");
        QUICK_FIX.put("prolly", "probably");
        QUICK_FIX.put("probly", "probably");
        QUICK_FIX.put("thier", "their");
        QUICK_FIX.put("freind", "friend");
        QUICK_FIX.put("beleive", "believe");
        QUICK_FIX.put("wierd", "weird");
        QUICK_FIX.put("alot", "a lot");
        QUICK_FIX.put("infact", "in fact");
        QUICK_FIX.put("thankyou", "thank you");
        QUICK_FIX.put("ofthe", "of the");
        QUICK_FIX.put("yuo", "you");
        QUICK_FIX.put("tounge", "tongue");

        // Ambiguous contractions: autocorrect on lowercase/Titlecase, skip on ALL-CAPS (ID/IM/ILL),
        // contextual disambiguation via prevWord, and honor 1-tap Backspace undo (userBoost >= 2)
        AMBIGUOUS_FIX.put("im", "I'm");
        AMBIGUOUS_FIX.put("ill", "I'll");
        AMBIGUOUS_FIX.put("id", "I'd");
        AMBIGUOUS_FIX.put("cant", "can't");
        AMBIGUOUS_FIX.put("wont", "won't");
        AMBIGUOUS_FIX.put("lets", "let's");

        // Valid words that commonly have a contraction twin (offer in suggestion bar without forcing)
        CONTRACTION_HINT.put("its", "it's");
        CONTRACTION_HINT.put("were", "we're");
        CONTRACTION_HINT.put("well", "we'll");
        CONTRACTION_HINT.put("hell", "he'll");
        CONTRACTION_HINT.put("shell", "she'll");
        CONTRACTION_HINT.put("shed", "she'd");
        CONTRACTION_HINT.put("wed", "we'd");
    }

    // Conversational & tech next-word prediction ("word assumption") bigrams
    private static final Map<String, String[]> STATIC_BIGRAMS = new HashMap<>();
    static {
        // Core pronouns & contractions (5 ranked continuations each for instant inline prediction)
        putBg("i", "am", "think", "want", "have", "need");
        putBg("i'm", "not", "going", "just", "on", "about");
        putBg("i've", "been", "got", "never", "seen", "heard");
        putBg("i'll", "be", "send", "let", "check", "do");
        putBg("i'd", "like", "love", "rather", "be", "say");
        putBg("you", "are", "can", "want", "know", "need");
        putBg("you're", "welcome", "right", "not", "good", "going");
        putBg("you've", "got", "been", "never", "done");
        putBg("you'll", "be", "need", "see", "get");
        putBg("we", "are", "can", "need", "should", "have");
        putBg("we're", "going", "not", "good", "almost", "still");
        putBg("we've", "got", "been", "already", "done");
        putBg("we'll", "be", "see", "get", "figure");
        putBg("he", "is", "was", "said", "has", "can");
        putBg("he's", "not", "going", "a", "been", "just");
        putBg("she", "is", "was", "said", "has", "can");
        putBg("she's", "not", "going", "a", "been", "just");
        putBg("they", "are", "were", "have", "can", "don't");
        putBg("they're", "not", "going", "all", "still", "just");
        putBg("it", "is", "was", "looks", "works", "should");
        putBg("it's", "a", "not", "so", "just", "all");
        putBg("that", "is", "was", "would", "makes", "looks");
        putBg("that's", "so", "why", "awesome", "not", "good");
        putBg("this", "is", "one", "looks", "should", "was");
        putBg("these", "are", "look", "days", "things");
        putBg("those", "are", "look", "were", "days");

        // Question words & auxiliaries
        putBg("what", "is", "are", "do", "about", "time");
        putBg("what's", "up", "going", "the", "wrong", "new");
        putBg("how", "are", "do", "to", "about", "much");
        putBg("how's", "it", "everything", "that", "your");
        putBg("where", "are", "is", "do", "did", "can");
        putBg("where's", "the", "my", "everyone", "it");
        putBg("when", "are", "do", "you", "we", "is");
        putBg("why", "are", "do", "not", "is", "did");
        putBg("who", "is", "are", "was", "else", "knows");
        putBg("are", "you", "we", "they", "there", "all");
        putBg("is", "it", "that", "this", "there", "not");
        putBg("was", "it", "just", "that", "going", "not");
        putBg("were", "you", "they", "we", "going", "just");
        putBg("be", "there", "back", "right", "able", "good");
        putBg("been", "a", "working", "trying", "thinking", "waiting");
        putBg("do", "you", "not", "it", "we", "that");
        putBg("does", "it", "not", "that", "this", "anyone");
        putBg("did", "you", "not", "it", "that", "we");
        putBg("don't", "know", "think", "worry", "want", "have");
        putBg("didn't", "know", "see", "mean", "get", "work");
        putBg("doesn't", "matter", "work", "make", "seem", "look");
        putBg("can", "you", "we", "i", "get", "do");
        putBg("can't", "wait", "believe", "even", "find", "get");
        putBg("could", "you", "be", "have", "we", "do");
        putBg("would", "you", "be", "like", "have", "love");
        putBg("should", "be", "we", "i", "have", "work");
        putBg("will", "be", "you", "do", "let", "check");
        putBg("won't", "be", "work", "let", "have", "take");

        // High-frequency conversational verbs
        putBg("want", "to", "a", "some", "me", "it");
        putBg("need", "to", "a", "more", "help", "some");
        putBg("going", "to", "on", "home", "well", "out");
        putBg("gonna", "be", "do", "go", "get", "try");
        putBg("wanna", "go", "do", "see", "get", "try");
        putBg("have", "to", "a", "you", "been", "any");
        putBg("has", "been", "to", "a", "the", "any");
        putBg("had", "to", "a", "been", "the", "some");
        putBg("get", "it", "the", "a", "back", "some");
        putBg("got", "it", "to", "a", "the", "back");
        putBg("know", "what", "if", "how", "that", "where");
        putBg("think", "so", "it", "we", "about", "that");
        putBg("let", "me", "us", "him", "her", "it");
        putBg("let's", "go", "do", "make", "see", "get");
        putBg("make", "it", "a", "sure", "sense", "the");
        putBg("send", "me", "it", "the", "you", "over");
        putBg("give", "me", "it", "you", "a", "him");
        putBg("show", "me", "you", "the", "up", "it");
        putBg("tell", "me", "you", "him", "her", "them");
        putBg("see", "you", "if", "what", "how", "it");
        putBg("like", "to", "a", "the", "it", "that");
        putBg("love", "to", "it", "this", "you", "that");
        putBg("hope", "you", "it", "so", "we", "that");
        putBg("feel", "like", "good", "better", "free", "ill");
        putBg("feels", "like", "good", "better", "great", "ill");
        putBg("try", "to", "it", "again", "this");
        putBg("trying", "to", "out", "my", "hard");
        putBg("working", "on", "out", "fine", "great");
        putBg("looking", "for", "at", "good", "forward");
        putBg("waiting", "for", "on", "to", "here");
        putBg("coming", "over", "back", "home", "from", "soon");
        putBg("getting", "ready", "better", "there", "back");
        putBg("check", "it", "out", "the", "my");
        putBg("take", "a", "care", "it", "the");
        putBg("come", "over", "back", "on", "here", "in");
        putBg("go", "to", "back", "ahead", "home");
        putBg("keep", "it", "going", "in", "the");
        putBg("put", "it", "the", "on", "in");
        putBg("turn", "off", "on", "it", "around", "the");
        putBg("call", "me", "you", "back", "him");
        putBg("text", "me", "you", "back", "him");

        // Greetings, politeness & quick replies
        putBg("thank", "you", "god", "so", "goodness");
        putBg("thanks", "for", "so", "a", "again");
        putBg("please", "send", "let", "check", "don't");
        putBg("sorry", "about", "for", "i", "to");
        putBg("good", "morning", "night", "idea", "luck", "point");
        putBg("hey", "man", "there", "how", "what's");
        putBg("hello", "there", "everyone", "world", "how");
        putBg("hi", "there", "how", "everyone", "again");
        putBg("yeah", "i", "that's", "it's", "for", "sure");
        putBg("sure", "thing", "i", "we", "let's");
        putBg("okay", "cool", "sounds", "i'll", "got");
        putBg("ok", "cool", "sounds", "i'll", "got");
        putBg("wait", "a", "for", "what", "until");
        putBg("hold", "on", "up", "a", "the");

        // Prepositions, conjunctions & determiners
        putBg("in", "the", "a", "my", "this", "front");
        putBg("on", "the", "my", "your", "it", "top");
        putBg("at", "the", "all", "least", "home", "work");
        putBg("to", "be", "the", "do", "get", "go");
        putBg("for", "the", "you", "a", "me", "now");
        putBg("with", "the", "you", "me", "a", "that");
        putBg("from", "the", "my", "here", "now", "home");
        putBg("about", "the", "it", "that", "to", "this");
        putBg("of", "the", "course", "my", "this", "all");
        putBg("and", "the", "i", "then", "we", "it");
        putBg("but", "i", "it", "the", "we", "not");
        putBg("or", "not", "something", "maybe", "we");
        putBg("if", "you", "it", "we", "i", "not");
        putBg("so", "i", "we", "good", "much", "far");
        putBg("because", "i", "it", "of", "the", "we");
        putBg("just", "a", "wanted", "like", "got", "about");
        putBg("right", "now", "here", "there", "away", "back");
        putBg("a", "lot", "new", "good", "few", "little");
        putBg("the", "new", "best", "same", "first", "only");
        putBg("my", "phone", "keyboard", "way", "bad", "head");
        putBg("your", "phone", "way", "own", "time", "turn");
        putBg("our", "way", "best", "own", "new");
        putBg("their", "own", "way", "new", "best");
        putBg("his", "own", "way", "phone", "name");
        putBg("her", "own", "way", "phone", "name");
        putBg("me", "too", "know", "a", "the", "if");
        putBg("up", "to", "the", "for", "with", "and");
        putBg("out", "of", "the", "to", "here", "there");
        putBg("back", "to", "in", "on", "home", "up");
        putBg("over", "here", "there", "the", "to");
        putBg("into", "the", "it", "a", "my");
        putBg("after", "the", "that", "work", "all");
        putBg("before", "the", "we", "i", "you");
        putBg("without", "a", "the", "any", "me");

        // Adverbs, modifiers & common phrases
        putBg("not", "sure", "yet", "really", "going", "a");
        putBg("no", "problem", "worries", "way", "idea", "thanks");
        putBg("all", "good", "the", "right", "of", "day");
        putBg("new", "keyboard", "apk", "update", "one");
        putBg("looks", "great", "awesome", "good", "like");
        putBg("sounds", "good", "great", "like", "awesome");
        putBg("pretty", "good", "cool", "much", "sure");
        putBg("too", "much", "bad", "fast", "late");
        putBg("very", "fast", "good", "clean", "nice");
        putBg("more", "than", "of", "time", "info");
        putBg("really", "good", "cool", "want", "need");
        putBg("still", "working", "here", "not", "waiting");
        putBg("already", "did", "have", "got", "done");
        putBg("maybe", "we", "i", "later", "tomorrow");
        putBg("probably", "not", "going", "be", "just");
        putBg("actually", "i", "that's", "it's", "never");
        putBg("always", "a", "good", "be", "here");
        putBg("never", "mind", "seen", "been", "had");
        putBg("here", "is", "are", "we", "you");
        putBg("there", "is", "are", "was", "you");
        putBg("now", "i", "we", "that", "it's");
        putBg("some", "of", "more", "time", "stuff");
        putBg("any", "time", "idea", "chance", "way");
        putBg("one", "more", "of", "thing", "day");
        putBg("next", "time", "week", "step", "one");
        putBg("last", "night", "time", "week", "one");
        putBg("used", "to", "for", "in", "the", "a");
        putBg("supposed", "to", "be");
        putBg("able", "to", "get", "do", "see");
        putBg("instead", "of", "we", "i");
    }

    private static final String[] SENTENCE_STARTERS = new String[]{"i", "the", "hey"};
    private static final String[] FALLBACK_CAP = new String[]{"i", "the", "and"};
    private static final String[] FALLBACK_MID = new String[]{"the", "to", "and"};

    private static void putBg(String prev, String... nexts) {
        STATIC_BIGRAMS.put(prev, nexts);
    }

    // Reusable per-thread DP row buffers (zero per-call allocation)
    private static final ThreadLocal<DpScratch> DP_SCRATCH = new ThreadLocal<DpScratch>() {
        @Override
        protected DpScratch initialValue() {
            return new DpScratch();
        }
    };

    // Lock-free immutable dictionary & geometry snapshots
    private volatile DictSnapshot dict = DictSnapshot.EMPTY;
    private volatile GeoLut geoLut = DEFAULT_GEO_LUT;
    private final Object geoLock = new Object();
    private final float[] lastGeoX = new float[26];
    private final float[] lastGeoY = new float[26];
    private boolean hasLiveGeo = false;

    // Load coordination (LoadListener is NEVER invoked while holding loadLock)
    private final Object loadLock = new Object();
    private boolean loading = false;
    private boolean loaded = false;
    private final List<LoadListener> pendingListeners = new ArrayList<>();

    // Adaptive user learning: mutated under userDataLock, read lock-free via userSnap
    private final Object userDataLock = new Object();
    private final Map<String, Integer> userBoost = new HashMap<>();
    private final Map<String, Map<String, Integer>> userBigrams = new HashMap<>();
    private int clearGeneration = 0;
    private volatile UserLearningSnapshot userSnap = UserLearningSnapshot.EMPTY;

    // Single-writer debounced atomic persistence
    private volatile File userDictFile = null;
    private final Object saveLock = new Object();
    private boolean savePending = false;
    private boolean saveDirty = false;
    private boolean saveImmediate = false;
    private boolean dirtyBeforeDiskReady = false;
    private long lastDirtyAtMs = 0L;

    // Incognito / password fields: nothing typed there may be learned, saved, or surfaced.
    private volatile boolean learningPaused = false;

    public void loadAsync(final Context ctx, final LoadListener onLoaded) {
        if (ctx == null) return;
        final Context appCtx = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;

        List<String> alreadyLoadedWords = null;
        synchronized (loadLock) {
            if (loaded) {
                alreadyLoadedWords = dict.words;
            } else {
                if (onLoaded != null) {
                    pendingListeners.add(onLoaded);
                }
                if (loading) {
                    return;
                }
                loading = true;
            }
        }

        // Invoke LoadListener strictly OUTSIDE loadLock to prevent lock-ordering deadlocks
        if (alreadyLoadedWords != null) {
            if (onLoaded != null && !alreadyLoadedWords.isEmpty()) {
                try {
                    onLoaded.onDictionaryLoaded(swipeLexicon(dict));
                } catch (Throwable ignored) {
                }
            }
            return;
        }

        Thread loader = new Thread(() -> {
            DictSnapshot built = null;
            try {
                // Load persisted user learning into local maps BEFORE publishing userDictFile
                File filesDir = appCtx.getFilesDir();
                if (filesDir != null) {
                    File targetFile = new File(filesDir, USER_DICT_FILENAME);
                    int genBeforeLoad;
                    synchronized (userDataLock) {
                        genBeforeLoad = clearGeneration;
                    }
                    Map<String, Integer> diskBoost = new HashMap<>();
                    Map<String, Map<String, Integer>> diskBigrams = new HashMap<>();
                    loadUserLearningIntoMaps(targetFile, diskBoost, diskBigrams);

                    boolean needFlush;
                    synchronized (userDataLock) {
                        if (clearGeneration == genBeforeLoad) {
                            mergeDiskLearningLocked(diskBoost, diskBigrams);
                            userSnap = buildFullUserSnapshotLocked();
                        }
                    }
                    // Publish userDictFile inside saveLock only after disk state has been safely merged
                    synchronized (saveLock) {
                        userDictFile = targetFile;
                        needFlush = dirtyBeforeDiskReady;
                        dirtyBeforeDiskReady = false;
                    }
                    if (needFlush) {
                        scheduleSave(false);
                    }
                }

                // ── A5: vocab ── built-in offensive filter first, so nothing slips through early
                List<String> blockLines = readRawLines(appCtx, BLOCKLIST_RES);
                if (blockLines != null) builtinBlock = BlockList.from(blockLines);

                int resId = appCtx.getResources().getIdentifier("words", "raw", appCtx.getPackageName());
                if (resId != 0) {
                    try (InputStream is = appCtx.getResources().openRawResource(resId);
                         BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                        built = buildSnapshotFromStream(br);
                    }
                }
            } catch (Throwable ignored) {
            }
            // ── A5: vocab ── phrase table (bigrams + trigrams + sentence starters), off the UI thread
            try {
                List<String> ctxLines = readRawLines(appCtx, BIGRAMS_RES);
                if (ctxLines != null) {
                    Map<String, String[]> table = parseContextTable(ctxLines);
                    if (!table.isEmpty()) ctxNext = table;
                }
            } catch (Throwable ignored) {
            }

            List<LoadListener> listenersToNotify;
            synchronized (loadLock) {
                loading = false;
                if (built != null && !built.words.isEmpty()) {
                    dict = built;
                    loaded = true;
                }
                listenersToNotify = new ArrayList<>(pendingListeners);
                pendingListeners.clear();
            }

            if (built != null && !built.words.isEmpty()) {
                for (LoadListener l : listenersToNotify) {
                    try {
                        l.onDictionaryLoaded(swipeLexicon(built));
                    } catch (Throwable ignored) {
                    }
                }
            }
        }, "redline-dict-load");
        loader.setDaemon(true);
        loader.start();
    }

    /**
     * Updates the 26x26 keyboard proximity LUT from live KeyboardView key centers.
     */
    public void updateKeyGeometry(float[] centersX, float[] centersY, float keyWidth) {
        if (centersX == null || centersY == null
                || centersX.length < 26 || centersY.length < 26
                || !Float.isFinite(keyWidth) || keyWidth <= 1f) {
            return;
        }
        for (int i = 0; i < 26; i++) {
            if (!Float.isFinite(centersX[i]) || !Float.isFinite(centersY[i])) {
                return;
            }
        }

        // Measure actual row pitch from top row ('q'..'p') to bottom row ('z'..'m') so vertical
        // proximity scales consistently across portrait/landscape heights.
        float topY = (centersY['q' - 'a'] + centersY['t' - 'a'] + centersY['p' - 'a']) / 3f;
        float botY = (centersY['z' - 'a'] + centersY['v' - 'a'] + centersY['m' - 'a']) / 3f;
        float rowPitch = Math.abs(botY - topY) * 0.5f;
        if (!Float.isFinite(rowPitch) || rowPitch < keyWidth * 0.70f || rowPitch > keyWidth * 2.60f) {
            rowPitch = keyWidth;
        }

        float[] nx = new float[26];
        float[] ny = new float[26];
        for (int i = 0; i < 26; i++) {
            nx[i] = centersX[i] / keyWidth;
            ny[i] = centersY[i] / rowPitch;
        }

        synchronized (geoLock) {
            boolean changed = !hasLiveGeo;
            if (!changed) {
                for (int i = 0; i < 26; i++) {
                    if (Math.abs(nx[i] - lastGeoX[i]) > 0.015f
                            || Math.abs(ny[i] - lastGeoY[i]) > 0.015f) {
                        changed = true;
                        break;
                    }
                }
            }
            if (!changed) return;
            System.arraycopy(nx, 0, lastGeoX, 0, 26);
            System.arraycopy(ny, 0, lastGeoY, 0, 26);
            hasLiveGeo = true;
            geoLut = GeoLut.fromNormalized(nx, ny);
        }
    }

    private static DictSnapshot buildSnapshotFromStream(BufferedReader br) throws Exception {
        List<String> temp = new ArrayList<>(80000);
        Set<String> set = new HashSet<>(110000);
        Map<String, Integer> ranks = new HashMap<>(110000);
        // ── A5: vocab ── display casing for words that are not plain lowercase (London, iPhone, TV)
        Map<String, String> display = new HashMap<>(8192);

        String line;
        int r = 0;
        boolean injectedContractions = false;
        boolean injectedTech = false;

        while ((line = br.readLine()) != null) {
            String raw = line.trim();
            if (raw.isEmpty() || raw.charAt(0) == '#') continue;
            String w = raw.toLowerCase(Locale.US);
            if (w.length() > MAX_WORD_LEN) continue;
            if (EXCLUDED_JUNK.contains(w)) continue;
            if (!raw.equals(w) && !set.contains(w)) display.put(w, raw);

            // Inject missing common contractions right around natural contraction ranks (~rank 100)
            if (!injectedContractions && r >= 100) {
                injectedContractions = true;
                for (String extra : EXTRA_CONTRACTIONS) {
                    if (set.add(extra)) {
                        temp.add(extra);
                        ranks.put(extra, r++);
                    }
                }
            }
            // Inject essential developer / Linux / Termux / modern slang terms around rank 2200
            if (!injectedTech && r >= 2200) {
                injectedTech = true;
                for (String extra : EXTRA_TECH_AND_SLANG) {
                    if (set.add(extra)) {
                        temp.add(extra);
                        ranks.put(extra, r++);
                    }
                }
            }

            if (set.add(w)) {
                temp.add(w);
                ranks.put(w, r++);
            }
        }

        // If dictionary was shorter than thresholds, still append extra contractions & tech words
        if (!injectedContractions) {
            for (String extra : EXTRA_CONTRACTIONS) {
                if (set.add(extra)) {
                    temp.add(extra);
                    ranks.put(extra, r++);
                }
            }
        }
        if (!injectedTech) {
            for (String extra : EXTRA_TECH_AND_SLANG) {
                if (set.add(extra)) {
                    temp.add(extra);
                    ranks.put(extra, r++);
                }
            }
        }

        return new DictSnapshot(temp, ranks, display);
    }

    // ── A5: vocab ── raw resource + context table helpers
    private static List<String> readRawLines(Context ctx, String name) {
        int resId = ctx.getResources().getIdentifier(name, "raw", ctx.getPackageName());
        if (resId == 0) return null;
        List<String> out = new ArrayList<>(1024);
        try (InputStream is = ctx.getResources().openRawResource(resId);
             BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                String t = line.trim();
                if (!t.isEmpty() && t.charAt(0) != '#') out.add(t);
            }
        } catch (Throwable ignored) {
            return null;
        }
        return out;
    }

    /** Parses "key\tnext1 next2 ..." lines; built-in STATIC_BIGRAMS fill keys the file lacks. */
    private static Map<String, String[]> parseContextTable(List<String> lines) {
        Map<String, String[]> table = new HashMap<>(lines.size() * 2 + STATIC_BIGRAMS.size() * 2);
        for (String line : lines) {
            int tab = line.indexOf('\t');
            if (tab <= 0 || tab >= line.length() - 1) continue;
            String key = line.substring(0, tab).trim().toLowerCase(Locale.US);
            String[] nexts = line.substring(tab + 1).trim().toLowerCase(Locale.US).split(" +");
            if (key.isEmpty() || nexts.length == 0) continue;
            table.put(key, nexts);
        }
        if (table.isEmpty()) return table;
        for (Map.Entry<String, String[]> e : STATIC_BIGRAMS.entrySet()) {
            if (!table.containsKey(e.getKey())) table.put(e.getKey(), e.getValue());
        }
        return Collections.unmodifiableMap(table);
    }

    /** The top of the lexicon, in display casing, for the swipe index (bounded memory). */
    private static List<String> swipeLexicon(DictSnapshot snap) {
        int n = Math.min(snap.words.size(), SWIPE_LEXICON_CAP);
        List<String> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            out.add(snap.display(snap.words.get(i)));
        }
        return out;
    }

    public void setLearningPaused(boolean paused) {
        learningPaused = paused;
    }

    public boolean isLearningPaused() {
        return learningPaused;
    }

    /**
     * Clears all learned user words and bigrams in memory and atomically purges disk persistence.
     */
    public void clearUserLearning() {
        synchronized (userDataLock) {
            clearGeneration++;
            userBoost.clear();
            userBigrams.clear();
            userSnap = UserLearningSnapshot.EMPTY;
        }
        scheduleSave(true);
    }

    public void learnWord(String word) {
        if (learningPaused || word == null) return;
        String clean = word.trim();
        if (!isValidWordToken(clean, 2, 32)) return;
        String low = clean.toLowerCase(Locale.US);
        if (isBlocked(low)) return; // ── A5: vocab ── blocked words are never learned
        synchronized (userDataLock) {
            Integer cur = userBoost.get(low);
            int next = (cur == null)
                    ? USER_WORD_INITIAL_BOOST
                    : Math.min(cur + USER_WORD_STEP, USER_WORD_MAX_BOOST);
            userBoost.put(low, next);
            if (userBoost.size() > MAX_USER_WORDS) {
                trimLowestEntries(userBoost, MAX_USER_WORDS - 200);
            }
            userSnap = buildWordUpdatedSnapshotLocked(userSnap);
        }
        scheduleSave(false);
    }

    public void learnBigram(String prevWord, String nextWord) {
        if (learningPaused || prevWord == null || nextWord == null) return;
        String p = normalizeBigramPrev(prevWord);
        if (p == null) return;
        String n = nextWord.trim().toLowerCase(Locale.US);
        if (!isValidWordToken(p, 1, 24)) return;
        boolean validNext = "a".equals(n) || "i".equals(n) || isValidWordToken(n, 2, 24);
        if (!validNext) return;
        if (isBlocked(p) || isBlocked(n)) return; // ── A5: vocab ──
        synchronized (userDataLock) {
            String evictedKey = null;
            Map<String, Integer> inner = userBigrams.get(p);
            if (inner == null) {
                if (userBigrams.size() >= MAX_BIGRAM_KEYS) {
                    evictedKey = evictWeakestBigramKeyLocked();
                }
                inner = new HashMap<>();
                userBigrams.put(p, inner);
            }
            Integer cur = inner.get(n);
            int next = (cur == null)
                    ? USER_BIGRAM_INITIAL_BOOST
                    : Math.min(cur + USER_BIGRAM_STEP, USER_BIGRAM_MAX_BOOST);
            inner.put(n, next);
            if (inner.size() > MAX_BIGRAMS_PER_KEY) {
                trimLowestEntries(inner, MAX_BIGRAMS_PER_KEY - 2);
            }
            userSnap = buildBigramUpdatedSnapshotLocked(userSnap, p, inner, evictedKey);
        }
        scheduleSave(false);
    }

    /**
     * Lock-free, zero-copy snapshot of user word boost counts (empty during incognito/password mode).
     */
    public Map<String, Integer> getUserBoostSnapshot() {
        if (learningPaused) return Collections.emptyMap();
        return userSnap.boostMap;
    }

    /**
     * Next-Word Prediction ("Word Assumption") blending smoothed static & user bigrams,
     * with sentence-ending punctuation reset and strict incognito isolation.
     */
    public List<String> predictNextWords(String prevWord, boolean capitalize) {
        return predictNextWords(null, prevWord, capitalize);
    }

    // ── A5: vocab ──
    /**
     * Next-word prediction from the raw text before the cursor: picks the last two words of the
     * current sentence itself so trigram context ("let me" -> know) works without extra plumbing.
     */
    public List<String> predictNextWordsFromText(CharSequence before, boolean capitalize) {
        String[] two = lastTwoWords(before);
        return predictNextWords(two[0], two[1], capitalize);
    }

    /**
     * Trigram + bigram + personal-memory next-word prediction. {@code prev2} (the word before
     * {@code prevWord}) may be null. Blocked words are never returned.
     */
    public List<String> predictNextWords(String prev2, String prevWord, boolean capitalize) {
        List<String> out = new ArrayList<>(MAX_SUGGESTIONS);
        final Map<String, String[]> table = ctxNext;
        final DictSnapshot snap = this.dict;
        String cleanPrev = prevWord == null ? "" : prevWord.trim();
        String low = (cleanPrev.isEmpty() || endsSentence(cleanPrev))
                ? "" : stripTrailingPunct(cleanPrev).toLowerCase(Locale.US);
        if (low.isEmpty()) {
            String[] starters = table.get("^");
            if (starters == null) starters = SENTENCE_STARTERS;
            String[] personal = personalPredict(null, null);
            if (personal != null) {
                for (int i = 0; i < personal.length && out.size() < 1; i++) {
                    addPrediction(out, personal[i], capitalize, snap);
                }
            }
            for (int i = 0; i < starters.length && out.size() < MAX_SUGGESTIONS; i++) {
                addPrediction(out, starters[i], capitalize, snap);
            }
            for (int i = 0; i < SENTENCE_STARTERS.length && out.size() < MAX_SUGGESTIONS; i++) {
                addPrediction(out, SENTENCE_STARTERS[i], capitalize, snap);
            }
            return out;
        }
        String low2 = null;
        if (prev2 != null) {
            String c2 = prev2.trim();
            if (!c2.isEmpty() && !endsSentence(c2)) {
                c2 = stripTrailingPunct(c2).toLowerCase(Locale.US);
                if (!c2.isEmpty()) low2 = c2;
            }
        }

        String[] tri = low2 != null ? table.get(low2 + " " + low) : null;
        String[] builtIn = table.get(low);
        BigramEntry[] learned = learningPaused ? null : userSnap.bigrams.get(low);
        String[] personal = personalPredict(low2, low);

        // Unified smoothed ranking into a top-K tracker (slack slots absorb blocked words)
        String[] topWords = new String[MAX_SUGGESTIONS + 3];
        int[] topScores = new int[MAX_SUGGESTIONS + 3];
        int topCount = 0;

        if (tri != null) {
            for (int i = 0; i < tri.length; i++) {
                // Trigram evidence outranks plain bigrams ("see you" -> soon beats "you" -> want)
                topCount = insertTopWord(topWords, topScores, topCount, tri[i], Math.max(101, 140 - i * 9));
            }
        }

        if (builtIn != null) {
            for (int i = 0; i < builtIn.length; i++) {
                String w = builtIn[i];
                int score = Math.max(30, 100 - i * 14);
                if (learned != null) {
                    int uc = findUserBigramCount(learned, w);
                    if (uc > 0) {
                        score += Math.min(55, uc * 6);
                    }
                }
                topCount = insertTopWord(topWords, topScores, topCount, w, score);
            }
        }

        if (learned != null) {
            for (int i = 0; i < learned.length; i++) {
                BigramEntry e = learned[i];
                if (builtIn != null && containsString(builtIn, e.word)) {
                    continue; // Already scored with combined static+user boost
                }
                // Smoothed user weight: single accidental hit (count <= 3) stays below top static
                // continuations; repeated usage (count >= 7) earns slot #0.
                int score;
                if (e.count <= USER_BIGRAM_INITIAL_BOOST) {
                    score = 48;
                } else if (e.count <= 5) {
                    score = 78;
                } else {
                    score = Math.min(135, 78 + (e.count - 5) * 14);
                }
                topCount = insertTopWord(topWords, topScores, topCount, e.word, score);
            }
        }

        if (personal != null) {
            for (int i = 0; i < personal.length; i++) {
                String w = personal[i];
                if (w == null || w.isEmpty()) continue;
                topCount = insertTopWord(topWords, topScores, topCount,
                        w.toLowerCase(Locale.US), Math.max(90, 135 - i * 15)); // personal habits ~ trigram strength
            }
        }

        for (int i = 0; i < topCount && out.size() < MAX_SUGGESTIONS; i++) {
            addPrediction(out, topWords[i], capitalize, snap);
        }

        // Fallback common continuations
        String[] fb = capitalize ? FALLBACK_CAP : FALLBACK_MID;
        for (int i = 0; i < fb.length && out.size() < MAX_SUGGESTIONS; i++) {
            addPrediction(out, fb[i], capitalize, snap);
        }
        return out;
    }

    private void addPrediction(List<String> out, String low, boolean capitalize, DictSnapshot snap) {
        if (low == null || low.isEmpty() || isBlocked(low)) return;
        String cand = formatNext(snap.display(low), capitalize);
        if (!out.contains(cand)) out.add(cand);
    }

    private String[] personalPredict(String prev2, String prev) {
        PersonalModel pm = personalModel;
        if (pm == null || learningPaused) return null;
        try {
            return pm.predict(prev2, prev, MAX_SUGGESTIONS);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** {prev2, prev} of the current sentence before the cursor (either may be ""). */
    static String[] lastTwoWords(CharSequence before) {
        String[] out = {"", ""};
        if (before == null) return out;
        int end = before.length();
        for (int slot = 1; slot >= 0; slot--) {
            while (end > 0) {
                char c = before.charAt(end - 1);
                if (Character.isLetter(c) || c == '\'' || c == '\u2019') break;
                if (c == '.' || c == '!' || c == '?' || c == '\n' || c == '\u2026') return out;
                end--;
            }
            if (end == 0) return out;
            int start = end;
            while (start > 0) {
                char c = before.charAt(start - 1);
                if (Character.isLetter(c) || c == '\'' || c == '\u2019') start--;
                else break;
            }
            out[slot] = before.subSequence(start, end).toString().replace('\u2019', '\'');
            end = start;
        }
        return out;
    }
    // ── end A5: vocab ──

    /**
     * AI Autocorrect without previous-word context.
     */
    public String autoCorrect(String rawWord) {
        return autoCorrect(rawWord, null);
    }

    /**
     * Context-aware AI Autocorrect: returns corrected word if `rawWord` is a clear typo,
     * contraction, or missed-space split, or null if valid / protected / user-learned.
     */
    public String autoCorrect(String rawWord, String prevWord) {
        if (rawWord == null || rawWord.isEmpty()) return null;

        // Never mangle words containing digits or non-letter/non-apostrophe symbols (e.g. v2, mp3, sha256)
        boolean hasLower = false;
        boolean hasUpperAfterFirst = false;
        boolean hasUpper = false;
        boolean hasApostrophe = false;
        boolean hasLetter = false;
        for (int i = 0; i < rawWord.length(); i++) {
            char c = rawWord.charAt(i);
            if (c >= 'a' && c <= 'z') {
                hasLower = true;
                hasLetter = true;
            } else if (c >= 'A' && c <= 'Z') {
                hasUpper = true;
                hasLetter = true;
                if (i > 0) hasUpperAfterFirst = true;
            } else if (c == '\'') {
                hasApostrophe = true;
            } else {
                return null;
            }
        }
        if (!hasLetter) return null;

        // Preserve camelCase / PascalCase brand & code identifiers (iPhone, GitHub, macOS, camelCase)
        if (hasUpperAfterFirst && hasLower) {
            return null;
        }

        String low = rawWord.toLowerCase(Locale.US);
        boolean allUpper = rawWord.length() > 1 && hasUpper && !hasLower;
        boolean firstUpper = rawWord.charAt(0) >= 'A' && rawWord.charAt(0) <= 'Z';

        // 1. Unambiguous fast-path contractions & notorious typos (always applies, including "i" -> "I")
        String quick = QUICK_FIX.get(low);
        if (quick != null) {
            // Protect short ALL-CAPS acronyms/commands from contraction mangling (IVE, SHES, WHOS, AINT, HES, HELO)
            if (allUpper && rawWord.length() <= 5 && (quick.indexOf('\'') >= 0 || "helo".equals(low))) {
                return null;
            }
            String formatted = applyCase(quick, firstUpper, allUpper);
            return formatted.equals(rawWord) ? null : formatted;
        }

        final String normPrev = normalizeBigramPrev(prevWord);

        // 2. Ambiguous contractions ("im"->"I'm", "ill"->"I'll", "id"->"I'd", "cant"->"can't", "lets"->"let's")
        String ambig = AMBIGUOUS_FIX.get(low);
        if (ambig != null) {
            if (allUpper) return null;
            if (isUserLearned(low)) return null;
            if (shouldSkipAmbiguousFix(low, normPrev)) return null;
            String formatted = applyCase(ambig, firstUpper, allUpper);
            return formatted.equals(rawWord) ? null : formatted;
        }

        // Contextual "its" -> "it's" disambiguation (only when prevWord strongly predicts "it's")
        if ("its".equals(low) && !allUpper && normPrev != null && !isUserLearned(low)) {
            if (ITS_CONTRACTION_PREV.contains(normPrev)) {
                String formatted = applyCase("it's", firstUpper, false);
                return formatted.equals(rawWord) ? null : formatted;
            }
        }

        // 3. Protect short ALL-CAPS acronyms (API, SQL, SSH, GPU, CLI, JSON, YAML, TOML, HTTP, HTTPS)
        if (allUpper && rawWord.length() <= 5) {
            return null;
        }

        // Never fuzzy-autocorrect 1-2 letter tokens (gg, js, py, rs, dm, fr, rn)
        if (low.length() < 3 || low.length() > 20) return null;

        final DictSnapshot snap = this.dict;

        // 4. Already valid in dictionary? (── A5: vocab ── a very rare word one near-key slip away
        //    from a very common one is still treated as a typo: "chill" ranking, ⌫ undo teaches it)
        Integer validRank = snap.wordRank.get(low);
        if (validRank != null) {
            if (validRank < RARE_VALID_RANK || hasApostrophe || isUserLearned(low) || low.length() < 4) {
                return null;
            }
            DpScratch rs = DP_SCRATCH.get();
            String common = findBestCorrection(low, normPrev, snap, geoLut, rs);
            if (common == null || rs.lastBestEd > 0.6f) return null;
            Integer cr = snap.wordRank.get(common);
            if (cr == null || cr >= 3000) return null;
            String formattedCommon = applyCase(snap.display(common), firstUpper, allUpper);
            return formattedCommon.equals(rawWord) ? null : formattedCommon;
        }

        // 5. Valid possessives & contractions (e.g. dog's, user's, app's, John's, boss's, students')
        if (hasApostrophe && isValidApostropheForm(low, firstUpper, snap)) {
            return null;
        }

        // 6. Explicitly learned / undone by user >= 2 times (disabled during incognito)?
        if (isUserLearned(low)) return null;

        // 7. Banded proximity-weighted Damerau-Levenshtein typo correction + missed-space split recovery
        DpScratch scratch = DP_SCRATCH.get();
        String best = findBestCorrection(low, normPrev, snap, geoLut, scratch);
        float bestEd = scratch.lastBestEd;

        if (!hasApostrophe && low.length() >= 5 && (best == null || bestEd > 0.72f)) {
            String swapped = unswapNeighbours(low, snap);
            if (swapped != null) return applyCase(snap.display(swapped), firstUpper, allUpper);
        }

        if (!hasApostrophe && low.length() >= 4 && (best == null || bestEd > 0.72f)) {
            String split = findBestSpaceSplit(low, snap);
            if (split != null) {
                String formattedSplit = applySplitCase(split, firstUpper, allUpper);
                return formattedSplit.equals(rawWord) ? null : formattedSplit;
            }
        }

        if (best == null || best.equals(low)) return null;
        String formatted = applyCase(snap.display(best), firstUpper, allUpper);
        return formatted.equals(rawWord) ? null : formatted;
    }

    /**
     * Suggests top 3 completions / typo corrections without previous-word context.
     */
    public List<String> suggest(String prefix, boolean autoCorrectEnabled) {
        return suggest(prefix, null, autoCorrectEnabled);
    }

    /**
     * Fast O(log N + K) contextual prefix completions & smart autocorrect suggestions.
     * Skips non-alpha prefixes immediately and defers fuzzy slot-#0 hijacking when
     * strong exact prefix completions exist.
     */
    public List<String> suggest(String prefix, String prevWord, boolean autoCorrectEnabled) {
        if (prefix == null || prefix.isEmpty()) return Collections.emptyList();

        // Validate prefix immediately: skip numbers, symbols, underscores, and pure-apostrophe tokens
        boolean hasLetter = false;
        boolean hasLower = false;
        boolean hasUpper = false;
        for (int i = 0; i < prefix.length(); i++) {
            char c = prefix.charAt(i);
            if (c >= 'a' && c <= 'z') {
                hasLetter = true;
                hasLower = true;
            } else if (c >= 'A' && c <= 'Z') {
                hasLetter = true;
                hasUpper = true;
            } else if (c == '\'') {
                // Allowed inside contractions/possessives
            } else {
                return Collections.emptyList();
            }
        }
        if (!hasLetter) return Collections.emptyList();

        String low = prefix.toLowerCase(Locale.US);
        boolean allUpper = prefix.length() > 1 && hasUpper && !hasLower;
        boolean firstUpper = prefix.charAt(0) >= 'A' && prefix.charAt(0) <= 'Z';
        final String normPrev = normalizeBigramPrev(prevWord);
        final DictSnapshot snap = this.dict;
        final UserLearningSnapshot uSnap = learningPaused ? UserLearningSnapshot.EMPTY : this.userSnap;

        List<String> out = new ArrayList<>(MAX_SUGGESTIONS);

        // 1. Instant slot #0 for unambiguous QUICK_FIX / AMBIGUOUS_FIX (and contextual "its" -> "it's")
        boolean hasImmediateFix = false;
        if (autoCorrectEnabled) {
            String immediate = tryImmediateFix(prefix, low, firstUpper, allUpper, normPrev);
            if (immediate != null && !immediate.equals(prefix)) {
                out.add(immediate);
                hasImmediateFix = true;
            }
        }

        // 2. Offer contraction twin for valid ambiguous words (e.g. "its" -> "it's", "were" -> "we're")
        String hint = CONTRACTION_HINT.get(low);
        if (hint == null && "lets".equals(low) && !hasImmediateFix) {
            hint = "let's";
        }
        if (hint != null && out.size() < MAX_SUGGESTIONS) {
            String formattedHint = applyCase(hint, firstUpper, allUpper);
            if (!out.contains(formattedHint)) {
                out.add(formattedHint);
            }
        }

        // 3. Fast O(log N + K) exact prefix lookup in DictSnapshot + sorted UserLearningSnapshot
        int maxRankSeen = Integer.MAX_VALUE;
        int dictMatchCount = 0;
        String[] topWords = new String[MAX_SUGGESTIONS + 4];
        int[] topScores = new int[MAX_SUGGESTIONS + 4];
        int topCount = 0;
        int dictSize = snap.words.size();

        // 3a. Dictionary prefix candidates
        if (dictSize > 0) {
            if (low.length() == 1) {
                int c0 = radixIndex(low.charAt(0));
                if (c0 < 26) {
                    String[] top1 = snap.top1Words[c0];
                    int[] top1Ranks = snap.top1Ranks[c0];
                    for (int i = 0; i < top1.length; i++) {
                        String w = top1[i];
                        if (w.equals(low)) continue;
                        int rank = top1Ranks[i];
                        if (rank < maxRankSeen) maxRankSeen = rank;
                        dictMatchCount++;
                        int score = scorePrefixCandidate(w, low, rank, dictSize, uSnap, normPrev);
                        topCount = insertTopWord(topWords, topScores, topCount, w, score);
                    }
                }
            } else {
                int rIdx = radixIndex(low.charAt(0)) * RADIX_DIM + radixIndex(low.charAt(1));
                int lo = snap.radixStart[rIdx];
                int hi = snap.radixEnd[rIdx];
                if (lo < hi) {
                    int pos = lowerBound(snap.sortedWords, lo, hi, low);
                    for (int i = pos; i < hi; i++) {
                        String w = snap.sortedWords[i];
                        if (!w.startsWith(low)) break;
                        if (w.equals(low)) continue;
                        int rank = snap.sortedRanks[i];
                        if (rank < maxRankSeen) maxRankSeen = rank;
                        dictMatchCount++;
                        int score = scorePrefixCandidate(w, low, rank, dictSize, uSnap, normPrev);
                        topCount = insertTopWord(topWords, topScores, topCount, w, score);
                    }
                }
            }
        }

        // 3b. User-learned prefix candidates (O(log U + K), completely skipped when learningPaused)
        int userMatchCount = 0;
        if (uSnap.sortedWords.length > 0) {
            int uPos = lowerBound(uSnap.sortedWords, 0, uSnap.sortedWords.length, low);
            for (int i = uPos; i < uSnap.sortedWords.length; i++) {
                String w = uSnap.sortedWords[i];
                if (!w.startsWith(low)) break;
                if (w.equals(low)) continue;
                userMatchCount++;
                // Skip if already scored as a dictionary word (user boost was already blended in)
                if (snap.wordSet.contains(w)) continue;
                int boost = uSnap.sortedWordBoosts[i];
                int score = scoreUserOnlyPrefix(w, low, boost, normPrev);
                topCount = insertTopWord(topWords, topScores, topCount, w, score);
            }
        }

        // 4. Smart mid-word autocorrect deferral:
        //    Only run fuzzy typo correction in slot #0 when no strong exact prefix completions exist
        //    (e.g., "keybo" has strong completion "keyboard" -> skip hijack; "wrold" / "fom" -> fix!).
        boolean strongPrefix = (maxRankSeen < 6000) || (dictMatchCount >= 2 && maxRankSeen < 11000) || (userMatchCount > 0);
        boolean ranFuzzy = false;
        if (autoCorrectEnabled && !hasImmediateFix && !strongPrefix && low.length() >= 3 && !snap.wordSet.contains(low)) {
            ranFuzzy = true;
            String fix = autoCorrect(prefix, prevWord);
            if (fix != null && !fix.equals(prefix) && !out.contains(fix)) {
                out.add(0, fix);
                if (out.size() > MAX_SUGGESTIONS) {
                    out.remove(out.size() - 1);
                }
            }
        }

        // 5. Append top prefix completions (── A5: vocab ── blocked words skipped, display casing)
        for (int i = 0; i < topCount && out.size() < MAX_SUGGESTIONS; i++) {
            if (isBlocked(topWords[i])) continue;
            String formatted = applyCase(snap.display(topWords[i]), firstUpper, allUpper);
            if (!out.contains(formatted)) {
                out.add(formatted);
            }
        }

        // 6. Fallback proximity correction when strip still has < 2 suggestions on an unknown 3+ char token
        if (out.size() < 2 && low.length() >= 3 && !ranFuzzy && !hasImmediateFix && !snap.wordSet.contains(low)) {
            DpScratch scratch = DP_SCRATCH.get();
            String corr = findBestCorrection(low, normPrev, snap, geoLut, scratch);
            if (corr != null && !corr.equals(low)) {
                String formatted = applyCase(snap.display(corr), firstUpper, allUpper);
                if (!out.contains(formatted)) {
                    out.add(formatted);
                }
            }
        }
        return out;
    }

    // ===================== CONTEXTUAL BIGRAM HELPERS (SHARED WITH SwipeDecoder) =====================

    /**
     * Normalizes a previous word for bigram lookup, returning null if empty or sentence-ending.
     */
    String normalizeBigramPrev(String prevWord) {
        if (prevWord == null) return null;
        String trimmed = prevWord.trim();
        if (trimmed.isEmpty() || endsSentence(trimmed)) return null;
        String stripped = stripTrailingPunct(trimmed);
        if (stripped.isEmpty()) return null;
        return stripped.toLowerCase(Locale.US);
    }

    /**
     * Returns smoothed contextual bigram affinity in [0.0f, 1.0f] for `candidateLower` following `normPrev`.
     * Respects `learningPaused` strictly.
     */
    float bigramBonusNormalized(String normPrev, String candidateLower) {
        if (candidateLower == null) return 0f;
        // ── A5: vocab ── swipe hands over display casing ("London"); keys are lowercase
        char c0 = candidateLower.isEmpty() ? 'a' : candidateLower.charAt(0);
        if (c0 >= 'A' && c0 <= 'Z') candidateLower = candidateLower.toLowerCase(Locale.US);
        float personal = personalBoost(normPrev, candidateLower);
        if (normPrev == null) return personal;
        float base = bigramBonusBase(normPrev, candidateLower);
        if (personal == 0f) return base;
        if (base == 0f) return personal;
        return Math.min(1.0f, Math.max(base, personal) + Math.min(base, personal) * 0.35f);
    }

    private float bigramBonusBase(String normPrev, String candidateLower) {
        float staticScore = 0f;
        String[] builtIn = ctxNext.get(normPrev);
        if (builtIn != null) {
            for (int i = 0; i < builtIn.length; i++) {
                if (builtIn[i].equals(candidateLower)) {
                    staticScore = Math.max(0.25f, 0.85f - i * 0.13f);
                    break;
                }
            }
        }

        float userScore = 0f;
        if (!learningPaused) {
            BigramEntry[] learned = userSnap.bigrams.get(normPrev);
            if (learned != null) {
                int uc = findUserBigramCount(learned, candidateLower);
                if (uc > 0) {
                    if (uc <= USER_BIGRAM_INITIAL_BOOST) {
                        userScore = 0.30f;
                    } else {
                        userScore = Math.min(0.90f, 0.30f + (uc - USER_BIGRAM_INITIAL_BOOST) * 0.10f);
                    }
                }
            }
        }

        if (staticScore == 0f) return userScore;
        if (userScore == 0f) return staticScore;
        return Math.min(1.0f, Math.max(staticScore, userScore) + Math.min(staticScore, userScore) * 0.35f);
    }

    private String tryImmediateFix(String rawWord, String low, boolean firstUpper, boolean allUpper, String normPrev) {
        String quick = QUICK_FIX.get(low);
        if (quick != null) {
            if (allUpper && rawWord.length() <= 5 && (quick.indexOf('\'') >= 0 || "helo".equals(low))) {
                return null;
            }
            String formatted = applyCase(quick, firstUpper, allUpper);
            return formatted.equals(rawWord) ? null : formatted;
        }
        String ambig = AMBIGUOUS_FIX.get(low);
        if (ambig != null) {
            if (allUpper || isUserLearned(low) || shouldSkipAmbiguousFix(low, normPrev)) {
                return null;
            }
            String formatted = applyCase(ambig, firstUpper, allUpper);
            return formatted.equals(rawWord) ? null : formatted;
        }
        if ("its".equals(low) && !allUpper && normPrev != null && !isUserLearned(low)) {
            if (ITS_CONTRACTION_PREV.contains(normPrev)) {
                String formatted = applyCase("it's", firstUpper, false);
                return formatted.equals(rawWord) ? null : formatted;
            }
        }
        return null;
    }

    private boolean shouldSkipAmbiguousFix(String low, String normPrev) {
        if (normPrev == null) return false;
        if ("lets".equals(low)) {
            if (LETS_VERB_PREV.contains(normPrev)) return true;
            return bigramBonusNormalized(normPrev, "lets") > bigramBonusNormalized(normPrev, "let's");
        }
        if ("ill".equals(low)) {
            if (ILL_ADJ_PREV.contains(normPrev)) return true;
            return bigramBonusNormalized(normPrev, "ill") > bigramBonusNormalized(normPrev, "i'll");
        }
        if ("id".equals(low)) {
            if (ID_NOUN_PREV.contains(normPrev)) return true;
            return bigramBonusNormalized(normPrev, "id") > bigramBonusNormalized(normPrev, "i'd");
        }
        return false;
    }

    private int scorePrefixCandidate(String w, String low, int rank, int dictSize,
                                     UserLearningSnapshot uSnap, String normPrev) {
        int score = (dictSize - rank) * 2 - (w.length() - low.length()) * 140;
        Integer ub = uSnap.boostMap.get(w);
        if (ub != null && ub > 0) {
            if (ub <= USER_WORD_INITIAL_BOOST) {
                score += 1800;
            } else {
                score += Math.min(18000, 1800 + (ub - USER_WORD_INITIAL_BOOST) * 900);
            }
        }
        float bg = bigramBonusNormalized(normPrev, w); // ── A5: vocab ── includes personal memory
        if (bg > 0f) {
            score += (int) (bg * (normPrev != null ? 14000f : 9000f));
        }
        return score;
    }

    private int scoreUserOnlyPrefix(String w, String low, int boost, String normPrev) {
        int extraPen = (w.length() - low.length()) * 100;
        int score;
        if (boost <= USER_WORD_INITIAL_BOOST) {
            score = 12000 - extraPen;
        } else {
            score = Math.min(42000, 14000 + (boost - USER_WORD_INITIAL_BOOST) * 1800) - extraPen;
        }
        if (normPrev != null) {
            float bg = bigramBonusNormalized(normPrev, w);
            if (bg > 0f) {
                score += (int) (bg * 14000f);
            }
        }
        return score;
    }

    private boolean isUserLearned(String low) {
        if (learningPaused) return false;
        Integer ub = userSnap.boostMap.get(low);
        return ub != null && ub >= 2;
    }

    private static boolean isValidApostropheForm(String low, boolean firstUpper, DictSnapshot snap) {
        int ap = low.indexOf('\'');
        if (ap <= 0) return false;
        if (low.indexOf('\'', ap + 1) >= 0) return false;
        String stem = low.substring(0, ap);
        String suffix = low.substring(ap + 1);
        boolean validSuffix = "s".equals(suffix) || "d".equals(suffix)
                || "ll".equals(suffix) || "re".equals(suffix)
                || "ve".equals(suffix) || "m".equals(suffix)
                || (suffix.isEmpty() && stem.endsWith("s"));
        if (!validSuffix) return false;
        if (snap.wordSet.contains(stem)) return true;
        return firstUpper && stem.length() >= 2;
    }

    // ===================== BANDED PROXIMITY DP + BITMASK PRUNING + SPLIT RECOVERY =====================

    /** Two swapped neighbours ("overhual") point at one word even when it is too rare for the fuzzy search. */
    private String unswapNeighbours(String low, DictSnapshot snap) {
        String best = null;
        int bestRank = RARE_VALID_RANK;
        char[] cs = low.toCharArray();
        for (int i = 1; i < cs.length; i++) {
            if (cs[i] == cs[i - 1]) continue;
            char t = cs[i];
            cs[i] = cs[i - 1];
            cs[i - 1] = t;
            String cand = new String(cs);
            cs[i - 1] = cs[i];
            cs[i] = t;
            Integer rank = snap.wordRank.get(cand);
            if (rank != null && rank < bestRank && !isBlocked(cand)) {
                bestRank = rank;
                best = cand;
            }
        }
        return best;
    }

    private String findBestCorrection(String low, String normPrev, DictSnapshot snap,
                                      GeoLut lut, DpScratch scratch) {
        scratch.lastBestEd = Float.MAX_VALUE;
        if (snap.words.isEmpty()) return null;
        int len = low.length();

        float maxAllowedCost;
        int maxRank;
        int maxBitDiff;
        if (len <= 3) {
            maxAllowedCost = 0.78f;
            maxRank = 5000;
            maxBitDiff = 2;
        } else if (len == 4) {
            maxAllowedCost = 1.18f;
            maxRank = 7500;
            maxBitDiff = 4;
        } else if (len == 5) {
            maxAllowedCost = 1.45f;
            maxRank = 9500;
            maxBitDiff = 4;
        } else {
            maxAllowedCost = 2.05f;
            maxRank = 11000;
            maxBitDiff = 4;
        }

        // Count consecutive duplicates in `low` for mathematically exact deletion lower-bound pruning
        int lowDupCount = 0;
        for (int i = 1; i < len; i++) {
            if (low.charAt(i) == low.charAt(i - 1)) lowDupCount++;
        }

        int maxDelta = (0.45f * 2f <= maxAllowedCost) ? 2 : 1;
        int minLen = Math.max(2, len - maxDelta);
        int maxLen = Math.min(MAX_WORD_LEN, len + maxDelta);
        char a0 = low.charAt(0);
        char a1 = len >= 2 ? low.charAt(1) : 0;
        int lowMask = letterBitmask(low);

        float[] prev2 = scratch.prev2;
        float[] prev1 = scratch.prev1;
        float[] curr = scratch.curr;

        String bestWord = null;
        float bestScore = Float.MAX_VALUE;
        float bestEd = Float.MAX_VALUE;
        double logDenom = Math.log(maxRank + 2.0);

        for (int clen = minLen; clen <= maxLen; clen++) {
            int diff = clen - len;
            if (diff < 0) {
                int delN = -diff;
                float minDelCost = Math.min(delN, lowDupCount) * 0.45f
                        + Math.max(0, delN - lowDupCount) * 1.0f;
                if (minDelCost > maxAllowedCost) continue;
            } else if (diff > 0) {
                if (diff * 0.45f > maxAllowedCost) continue;
            }

            String[] bucket = snap.byLengthWords[clen];
            if (bucket == null || bucket.length == 0) continue;
            int[] ranks = snap.byLengthRanks[clen];
            int[] masks = snap.byLengthMasks[clen];
            int bucketLen = bucket.length;

            for (int bi = 0; bi < bucketLen; bi++) {
                int rank = ranks[bi];
                // Length buckets preserve strict rank order, so stop immediately once rank >= maxRank
                if (rank >= maxRank) break;

                // 1-instruction 26-bit letter-presence bitmask prune
                if (Integer.bitCount(lowMask ^ masks[bi]) > maxBitDiff) continue;

                String cand = bucket[bi];
                if (cand.equals(low)) continue;

                // Fast first-char proximity filter (using 26x26 LUT) for 4+ letter words
                if (len >= 4) {
                    char b0 = cand.charAt(0);
                    if (a0 != b0 && lut.dist(a0, b0) > 1.55f) {
                        char b1 = clen >= 2 ? cand.charAt(1) : 0;
                        boolean firstSwap = (a0 == b1 && a1 == b0);
                        boolean omittedFirst = (a0 == b1 && clen == len + 1);
                        boolean extraFirst = (a1 == b0 && clen == len - 1);
                        if (!firstSwap && !omittedFirst && !extraFirst) {
                            continue;
                        }
                    }
                }

                float ed = proximityEditDistance(low, cand, maxAllowedCost, lut, prev2, prev1, curr);
                if (ed <= maxAllowedCost && !isBlocked(cand)) { // ── A5: vocab ── never correct *to* a blocked word
                    float freqBias = (float) (0.28 * (Math.log(rank + 2.0) / logDenom));
                    float bgBonus = (normPrev != null) ? bigramBonusNormalized(normPrev, cand) : 0f;
                    float score = ed + freqBias - bgBonus * 0.24f;
                    if (score < bestScore) {
                        bestScore = score;
                        bestWord = cand;
                        bestEd = ed;
                    }
                }
            }
        }
        scratch.lastBestEd = bestEd;
        return bestWord;
    }

    /**
     * Fast 2-word missed-space split recovery (e.g. "inthe"->"in the", "ofthe"->"of the").
     */
    private String findBestSpaceSplit(String low, DictSnapshot snap) {
        int len = low.length();
        if (len < 4 || len > 18 || snap.wordRank.isEmpty()) return null;

        String bestSplit = null;
        float bestScore = Float.MAX_VALUE;
        double logNorm = Math.log(3002.0);

        for (int k = 1; k < len; k++) {
            int rightLen = len - k;
            String left = low.substring(0, k);
            if (k == 1 && !("a".equals(left) || "i".equals(left))) continue;
            String right = low.substring(k);
            if (rightLen == 1 && !("a".equals(right) || "i".equals(right))) continue;

            Integer rLeftObj = snap.wordRank.get(left);
            if (rLeftObj == null) continue;
            Integer rRightObj = snap.wordRank.get(right);
            if (rRightObj == null) continue;

            int rLeft = rLeftObj;
            int rRight = rRightObj;

            // Check static bigram affinity for the pair
            boolean isStaticPair = false;
            if (isBlocked(left) || isBlocked(right)) continue; // ── A5: vocab ──
            String[] nexts = ctxNext.get(left);
            if (nexts != null && containsString(nexts, right)) {
                isStaticPair = true;
            }

            // Require either a known static bigram of common words, or two ultra-high-frequency words
            if (isStaticPair) {
                if (rLeft >= 2500 || rRight >= 2500) continue;
            } else {
                if (rLeft >= 300 || rRight >= 300) continue;
            }

            float score = (float) ((Math.log(rLeft + 2.0) + Math.log(rRight + 2.0)) / logNorm)
                    - (isStaticPair ? 0.55f : 0f);
            if (score < bestScore) {
                bestScore = score;
                bestSplit = left + " " + right;
            }
        }
        return bestSplit;
    }

    /**
     * Ukkonen banded (|i - j| <= DP_BAND) keyboard-proximity weighted Damerau-Levenshtein
     * distance using the precomputed 26x26 GeoLut and zero per-call allocations.
     */
    private static float proximityEditDistance(String a, String b, float maxCost, GeoLut lut,
                                               float[] prev2, float[] prev1, float[] curr) {
        int la = a.length();
        int lb = b.length();
        if (Math.abs(la - lb) > 2) return maxCost + 1f;

        final float inf = maxCost + 2f;
        final float[] subLut = lut.subCost;

        int initMax = Math.min(lb, DP_BAND + 1);
        for (int j = 0; j <= initMax; j++) {
            prev1[j] = (j <= DP_BAND) ? j : inf;
        }
        for (int j = 0; j <= lb; j++) {
            prev2[j] = inf;
        }

        for (int i = 1; i <= la; i++) {
            char ca = a.charAt(i - 1);
            char caPrev = (i > 1) ? a.charAt(i - 2) : 0;
            float delCost = (ca == caPrev) ? 0.45f : 1.0f;
            int caRow = (ca >= 'a' && ca <= 'z') ? (ca - 'a') * 26 : -1;

            int jMin = Math.max(1, i - DP_BAND);
            int jMax = Math.min(lb, i + DP_BAND);

            curr[jMin - 1] = (jMin == 1) ? i : inf;
            if (jMax < lb) {
                curr[jMax + 1] = inf;
            }

            float rowMin = (jMin == 1) ? i : inf;

            for (int j = jMin; j <= jMax; j++) {
                char cb = b.charAt(j - 1);
                char cbPrev = (j > 1) ? b.charAt(j - 2) : 0;

                float subCost;
                if (ca == cb) {
                    subCost = 0f;
                } else if (caRow >= 0 && cb >= 'a' && cb <= 'z') {
                    subCost = subLut[caRow + (cb - 'a')];
                } else {
                    subCost = 1.15f;
                }

                float insCost = (cb == cbPrev) ? 0.45f : 0.95f;

                float del = prev1[j] + delCost;
                float ins = curr[j - 1] + insCost;
                float sub = prev1[j - 1] + subCost;
                float v = Math.min(sub, Math.min(del, ins));

                // Adjacent character transposition
                if (i > 1 && j > 1 && ca == cbPrev && caPrev == cb) {
                    float tr = prev2[j - 2] + 0.42f;
                    if (tr < v) v = tr;
                }

                curr[j] = v;
                if (v < rowMin) rowMin = v;
            }

            if (rowMin > maxCost) return maxCost + 1f;

            float[] tmp = prev2;
            prev2 = prev1;
            prev1 = curr;
            curr = tmp;
        }
        return prev1[lb];
    }

    // ===================== STRING, CASING & INDEX UTILITIES =====================

    private static boolean endsSentence(String s) {
        int i = s.length() - 1;
        // Skip trailing closing quotes/brackets
        while (i >= 0) {
            char c = s.charAt(i);
            if (c == '"' || c == '\'' || c == ')' || c == ']' || c == '}'
                    || c == '\u201D' || c == '\u2019') {
                i--;
            } else {
                break;
            }
        }
        if (i < 0) return false;
        char last = s.charAt(i);
        return last == '.' || last == '!' || last == '?' || last == '\u2026' || last == '\n';
    }

    private static String stripTrailingPunct(String s) {
        int end = s.length();
        while (end > 0) {
            char c = s.charAt(end - 1);
            if (Character.isLetter(c) || c == '\'') break;
            end--;
        }
        return s.substring(0, end);
    }

    private static String formatNext(String w, boolean capitalize) {
        if ("i".equals(w)) return "I";
        if (w.startsWith("i'")) return "I" + w.substring(1);
        if (hasInnerUpper(w)) return w; // ── A5: vocab ── iPhone, GitHub, TV keep their casing
        if (capitalize && !w.isEmpty()) {
            return Character.toUpperCase(w.charAt(0)) + w.substring(1);
        }
        return w;
    }

    private static String applyCase(String word, boolean firstUpper, boolean allUpper) {
        if (allUpper) return word.toUpperCase(Locale.US);
        if ("i".equals(word)) return "I";
        if (word.startsWith("i'")) return "I" + word.substring(1);
        if (hasInnerUpper(word)) return word; // ── A5: vocab ──
        if (firstUpper && !word.isEmpty()) {
            return Character.toUpperCase(word.charAt(0)) + word.substring(1);
        }
        return word;
    }

    private static String applySplitCase(String split, boolean firstUpper, boolean allUpper) {
        if (allUpper) return split.toUpperCase(Locale.US);
        int sp = split.indexOf(' ');
        if (sp <= 0) return applyCase(split, firstUpper, false);
        String left = applyCase(split.substring(0, sp), firstUpper, false);
        String right = applyCase(split.substring(sp + 1), false, false);
        return left + " " + right;
    }

    private static boolean hasInnerUpper(String w) {
        for (int i = 1; i < w.length(); i++) {
            char c = w.charAt(i);
            if (c >= 'A' && c <= 'Z') return true;
        }
        return false;
    }

    private static int letterBitmask(String s) {
        int mask = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 'a' && c <= 'z') {
                mask |= (1 << (c - 'a'));
            }
        }
        return mask;
    }

    private static int radixIndex(char c) {
        return (c >= 'a' && c <= 'z') ? (c - 'a') : 26;
    }

    private static int lowerBound(String[] arr, int lo, int hi, String key) {
        int l = lo;
        int r = hi;
        while (l < r) {
            int mid = (l + r) >>> 1;
            if (arr[mid].compareTo(key) < 0) {
                l = mid + 1;
            } else {
                r = mid;
            }
        }
        return l;
    }

    private static int insertTopWord(String[] words, int[] scores, int count, String word, int score) {
        int cap = words.length;
        // Check duplicate
        for (int i = 0; i < count; i++) {
            if (words[i].equals(word)) {
                if (score <= scores[i]) return count;
                scores[i] = score;
                int p = i;
                while (p > 0 && scores[p] > scores[p - 1]) {
                    int ts = scores[p];
                    scores[p] = scores[p - 1];
                    scores[p - 1] = ts;
                    String tw = words[p];
                    words[p] = words[p - 1];
                    words[p - 1] = tw;
                    p--;
                }
                return count;
            }
        }
        int pos;
        if (count < cap) {
            pos = count++;
        } else if (score <= scores[cap - 1]) {
            return count;
        } else {
            pos = cap - 1;
        }
        while (pos > 0 && score > scores[pos - 1]) {
            scores[pos] = scores[pos - 1];
            words[pos] = words[pos - 1];
            pos--;
        }
        scores[pos] = score;
        words[pos] = word;
        return count;
    }

    private static int findUserBigramCount(BigramEntry[] entries, String word) {
        for (int i = 0; i < entries.length; i++) {
            if (entries[i].word.equals(word)) return entries[i].count;
        }
        return 0;
    }

    private static boolean containsString(String[] arr, String target) {
        for (int i = 0; i < arr.length; i++) {
            if (arr[i].equals(target)) return true;
        }
        return false;
    }

    private static boolean isValidWordToken(String s, int minLen, int maxLen) {
        if (s == null) return false;
        int len = s.length();
        if (len < minLen || len > maxLen) return false;
        for (int i = 0; i < len; i++) {
            char c = s.charAt(i);
            if (!Character.isLetter(c) && c != '\'' && c != '-') return false;
        }
        return true;
    }

    // ===================== IMMUTABLE USER SNAPSHOT BUILDERS =====================

    private UserLearningSnapshot buildFullUserSnapshotLocked() {
        Map<String, Integer> boostCopy = Collections.unmodifiableMap(new HashMap<>(userBoost));
        String[] sortedW = userBoost.keySet().toArray(new String[0]);
        Arrays.sort(sortedW);
        int[] sortedB = new int[sortedW.length];
        for (int i = 0; i < sortedW.length; i++) {
            Integer v = userBoost.get(sortedW[i]);
            sortedB[i] = v != null ? v : 0;
        }

        Map<String, BigramEntry[]> bgCopy = new HashMap<>(userBigrams.size() * 2 + 1);
        for (Map.Entry<String, Map<String, Integer>> e : userBigrams.entrySet()) {
            bgCopy.put(e.getKey(), toSortedBigramArray(e.getValue()));
        }
        return new UserLearningSnapshot(boostCopy, sortedW, sortedB, Collections.unmodifiableMap(bgCopy));
    }

    private UserLearningSnapshot buildWordUpdatedSnapshotLocked(UserLearningSnapshot prev) {
        Map<String, Integer> boostCopy = Collections.unmodifiableMap(new HashMap<>(userBoost));
        String[] sortedW = userBoost.keySet().toArray(new String[0]);
        Arrays.sort(sortedW);
        int[] sortedB = new int[sortedW.length];
        for (int i = 0; i < sortedW.length; i++) {
            Integer v = userBoost.get(sortedW[i]);
            sortedB[i] = v != null ? v : 0;
        }
        return new UserLearningSnapshot(boostCopy, sortedW, sortedB, prev.bigrams);
    }

    private UserLearningSnapshot buildBigramUpdatedSnapshotLocked(UserLearningSnapshot prev,
                                                                  String key,
                                                                  Map<String, Integer> inner,
                                                                  String evictedKey) {
        Map<String, BigramEntry[]> bgCopy = new HashMap<>(prev.bigrams);
        if (evictedKey != null) {
            bgCopy.remove(evictedKey);
        }
        // Defensive cleanup in case userBigrams shrank by more than one key
        if (bgCopy.size() > userBigrams.size()) {
            bgCopy.keySet().retainAll(userBigrams.keySet());
        }
        bgCopy.put(key, toSortedBigramArray(inner));
        return new UserLearningSnapshot(prev.boostMap, prev.sortedWords, prev.sortedWordBoosts,
                Collections.unmodifiableMap(bgCopy));
    }

    private static BigramEntry[] toSortedBigramArray(Map<String, Integer> inner) {
        if (inner == null || inner.isEmpty()) return new BigramEntry[0];
        BigramEntry[] arr = new BigramEntry[inner.size()];
        int idx = 0;
        for (Map.Entry<String, Integer> e : inner.entrySet()) {
            arr[idx++] = new BigramEntry(e.getKey(), e.getValue());
        }
        Arrays.sort(arr, (a, b) -> Integer.compare(b.count, a.count));
        return arr;
    }

    // ===================== BOUNDED ATOMIC LOCAL PERSISTENCE =====================

    private static void loadUserLearningIntoMaps(File file,
                                                 Map<String, Integer> outBoost,
                                                 Map<String, Map<String, Integer>> outBigrams) {
        if (file == null) return;
        File src = file;
        if (!src.isFile()) {
            File bak = new File(file.getParentFile(), file.getName() + ".bak");
            if (bak.isFile()) {
                src = bak;
            } else {
                return;
            }
        }
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(new FileInputStream(src), StandardCharsets.UTF_8))) {
            String line;
            int lineCount = 0;
            while ((line = br.readLine()) != null && lineCount < 25000) {
                lineCount++;
                if (line.isEmpty()) continue;
                String[] parts = line.split("\t");
                if (parts.length == 3 && "W".equals(parts[0])) {
                    String w = parts[1].toLowerCase(Locale.US);
                    if (!isValidWordToken(w, 2, 32)) continue;
                    int cnt = parseBoundedInt(parts[2], 1, USER_WORD_MAX_BOOST);
                    if (cnt <= 0) continue;
                    if (outBoost.size() < MAX_USER_WORDS) {
                        Integer cur = outBoost.get(w);
                        outBoost.put(w, cur == null ? cnt : Math.min(USER_WORD_MAX_BOOST, Math.max(cur, cnt)));
                    }
                } else if (parts.length == 4 && "B".equals(parts[0])) {
                    String p = parts[1].toLowerCase(Locale.US);
                    String n = parts[2].toLowerCase(Locale.US);
                    if (!isValidWordToken(p, 1, 24)) continue;
                    if (!("a".equals(n) || "i".equals(n) || isValidWordToken(n, 2, 24))) continue;
                    int cnt = parseBoundedInt(parts[3], 1, USER_BIGRAM_MAX_BOOST);
                    if (cnt <= 0) continue;
                    Map<String, Integer> inner = outBigrams.get(p);
                    if (inner == null) {
                        if (outBigrams.size() >= MAX_BIGRAM_KEYS) continue;
                        inner = new HashMap<>();
                        outBigrams.put(p, inner);
                    }
                    if (inner.size() < MAX_BIGRAMS_PER_KEY) {
                        Integer cur = inner.get(n);
                        inner.put(n, cur == null ? cnt : Math.min(USER_BIGRAM_MAX_BOOST, Math.max(cur, cnt)));
                    }
                }
            }
        } catch (Throwable ignored) {
            // Corrupt or unreadable file: gracefully continue with clean in-memory state
        }
    }

    private void mergeDiskLearningLocked(Map<String, Integer> diskBoost,
                                         Map<String, Map<String, Integer>> diskBigrams) {
        for (Map.Entry<String, Integer> e : diskBoost.entrySet()) {
            String w = e.getKey();
            int diskCnt = e.getValue();
            Integer memCnt = userBoost.get(w);
            if (memCnt != null) {
                userBoost.put(w, Math.min(USER_WORD_MAX_BOOST, Math.max(diskCnt, memCnt)));
            } else if (userBoost.size() < MAX_USER_WORDS) {
                userBoost.put(w, diskCnt);
            }
        }
        for (Map.Entry<String, Map<String, Integer>> e : diskBigrams.entrySet()) {
            String p = e.getKey();
            Map<String, Integer> inner = userBigrams.get(p);
            if (inner == null) {
                if (userBigrams.size() >= MAX_BIGRAM_KEYS) continue;
                inner = new HashMap<>();
                userBigrams.put(p, inner);
            }
            for (Map.Entry<String, Integer> ne : e.getValue().entrySet()) {
                String n = ne.getKey();
                int diskCnt = ne.getValue();
                Integer memCnt = inner.get(n);
                if (memCnt != null) {
                    inner.put(n, Math.min(USER_BIGRAM_MAX_BOOST, Math.max(diskCnt, memCnt)));
                } else if (inner.size() < MAX_BIGRAMS_PER_KEY) {
                    inner.put(n, diskCnt);
                }
            }
        }
    }

    private void scheduleSave(boolean immediate) {
        synchronized (saveLock) {
            if (userDictFile == null) {
                dirtyBeforeDiskReady = true;
                if (immediate) saveImmediate = true;
                return;
            }
            saveDirty = true;
            if (immediate) saveImmediate = true;
            lastDirtyAtMs = SystemClock.elapsedRealtime();
            if (savePending) return;
            savePending = true;
        }

        Thread t = new Thread(() -> {
            while (true) {
                long waitMs;
                File target;
                synchronized (saveLock) {
                    if (!saveDirty) {
                        savePending = false;
                        return;
                    }
                    if (saveImmediate) {
                        waitMs = 0L;
                    } else {
                        long elapsed = SystemClock.elapsedRealtime() - lastDirtyAtMs;
                        waitMs = SAVE_DEBOUNCE_MS - elapsed;
                    }
                    if (waitMs <= 0L) {
                        saveDirty = false;
                        saveImmediate = false;
                        target = userDictFile;
                    } else {
                        target = null;
                    }
                }
                if (waitMs > 0L) {
                    try {
                        Thread.sleep(Math.min(waitMs, SAVE_DEBOUNCE_MS));
                    } catch (InterruptedException ignored) {
                    }
                    continue;
                }
                if (target != null) {
                    writeUserLearningToDisk(target);
                }
            }
        }, "redline-dict-save");
        t.setDaemon(true);
        t.start();
    }

    private void writeUserLearningToDisk(File target) {
        if (target == null) return;
        // Lock-free read of immutable copy-on-write snapshot
        final UserLearningSnapshot snap = this.userSnap;

        File parent = target.getParentFile();
        File tmp = new File(parent, target.getName() + ".tmp");
        File bak = new File(parent, target.getName() + ".bak");
        try {
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            try (FileOutputStream fos = new FileOutputStream(tmp);
                 BufferedWriter bw = new BufferedWriter(new OutputStreamWriter(fos, StandardCharsets.UTF_8))) {
                for (Map.Entry<String, Integer> e : snap.boostMap.entrySet()) {
                    bw.write("W\t");
                    bw.write(e.getKey());
                    bw.write('\t');
                    bw.write(Integer.toString(e.getValue()));
                    bw.newLine();
                }
                for (Map.Entry<String, BigramEntry[]> e : snap.bigrams.entrySet()) {
                    String prev = e.getKey();
                    BigramEntry[] entries = e.getValue();
                    for (int i = 0; i < entries.length; i++) {
                        bw.write("B\t");
                        bw.write(prev);
                        bw.write('\t');
                        bw.write(entries[i].word);
                        bw.write('\t');
                        bw.write(Integer.toString(entries[i].count));
                        bw.newLine();
                    }
                }
                bw.flush();
                fos.getFD().sync();
            }

            if (!tmp.renameTo(target)) {
                // Safe backup-assisted atomic fallback if filesystem refuses overwrite rename
                if (bak.exists()) {
                    bak.delete();
                }
                boolean movedOld = !target.exists() || target.renameTo(bak);
                if (movedOld && tmp.renameTo(target)) {
                    if (bak.exists()) bak.delete();
                } else if (movedOld && bak.exists() && !target.exists()) {
                    bak.renameTo(target);
                }
            }
        } catch (Throwable ignored) {
            try {
                if (tmp.exists()) tmp.delete();
            } catch (Throwable ignored2) {
            }
        }
    }

    private static int parseBoundedInt(String s, int min, int max) {
        try {
            int v = Integer.parseInt(s.trim());
            if (v < min) return min;
            if (v > max) return max;
            return v;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static void trimLowestEntries(Map<String, Integer> map, int keepCount) {
        if (map.size() <= keepCount) return;
        List<Map.Entry<String, Integer>> entries = new ArrayList<>(map.entrySet());
        Collections.sort(entries, (a, b) -> Integer.compare(b.getValue(), a.getValue()));
        map.clear();
        for (int i = 0; i < keepCount && i < entries.size(); i++) {
            Map.Entry<String, Integer> e = entries.get(i);
            map.put(e.getKey(), e.getValue());
        }
    }

    private String evictWeakestBigramKeyLocked() {
        String weakestKey = null;
        int weakestScore = Integer.MAX_VALUE;
        for (Map.Entry<String, Map<String, Integer>> e : userBigrams.entrySet()) {
            int sum = 0;
            for (Integer v : e.getValue().values()) sum += v;
            if (sum < weakestScore) {
                weakestScore = sum;
                weakestKey = e.getKey();
            }
        }
        if (weakestKey != null) {
            userBigrams.remove(weakestKey);
        }
        return weakestKey;
    }

    // ===================== IMMUTABLE SNAPSHOT & SCRATCH STRUCTURES =====================

    private static final class GeoLut {
        final float[] dist = new float[26 * 26];
        final float[] subCost = new float[26 * 26];

        static GeoLut fromNormalized(float[] nx, float[] ny) {
            GeoLut lut = new GeoLut();
            for (int a = 0; a < 26; a++) {
                int row = a * 26;
                float ax = nx[a];
                float ay = ny[a];
                for (int b = 0; b < 26; b++) {
                    if (a == b) {
                        lut.dist[row + b] = 0f;
                        lut.subCost[row + b] = 0f;
                    } else {
                        float dx = ax - nx[b];
                        float dy = ay - ny[b];
                        float d = (float) Math.sqrt(dx * dx + dy * dy);
                        lut.dist[row + b] = d;
                        lut.subCost[row + b] = (d <= 1.25f) ? 0.58f : (d <= 1.75f ? 0.85f : 1.15f);
                    }
                }
            }
            return lut;
        }

        float dist(char a, char b) {
            if (a < 'a' || a > 'z' || b < 'a' || b > 'z') return 3f;
            return dist[(a - 'a') * 26 + (b - 'a')];
        }
    }

    private static final class DpScratch {
        final float[] prev2 = new float[MAX_WORD_LEN + 2];
        final float[] prev1 = new float[MAX_WORD_LEN + 2];
        final float[] curr = new float[MAX_WORD_LEN + 2];
        float lastBestEd = Float.MAX_VALUE;
    }

    private static final class BigramEntry {
        final String word;
        final int count;

        BigramEntry(String word, int count) {
            this.word = word;
            this.count = count;
        }
    }

    private static final class UserLearningSnapshot {
        static final UserLearningSnapshot EMPTY = new UserLearningSnapshot(
                Collections.emptyMap(), new String[0], new int[0], Collections.emptyMap());

        final Map<String, Integer> boostMap;
        final String[] sortedWords;
        final int[] sortedWordBoosts;
        final Map<String, BigramEntry[]> bigrams;

        UserLearningSnapshot(Map<String, Integer> boostMap,
                             String[] sortedWords,
                             int[] sortedWordBoosts,
                             Map<String, BigramEntry[]> bigrams) {
            this.boostMap = boostMap;
            this.sortedWords = sortedWords;
            this.sortedWordBoosts = sortedWordBoosts;
            this.bigrams = bigrams;
        }
    }

    private static final class DictSnapshot {
        static final DictSnapshot EMPTY = new DictSnapshot(
                Collections.<String>emptyList(), Collections.<String, Integer>emptyMap(),
                Collections.<String, String>emptyMap());

        final List<String> words;
        final Set<String> wordSet;
        final Map<String, Integer> wordRank;
        final Map<String, String> displayForms;

        // Parallel rank-ordered length buckets + 26-bit letter bitmasks for zero-HashMap DP
        final String[][] byLengthWords = new String[MAX_WORD_LEN + 1][];
        final int[][] byLengthRanks = new int[MAX_WORD_LEN + 1][];
        final int[][] byLengthMasks = new int[MAX_WORD_LEN + 1][];

        // Lexicographically sorted prefix index + 2-char radix ranges
        final String[] sortedWords;
        final int[] sortedRanks;
        final int[] radixStart = new int[RADIX_DIM * RADIX_DIM];
        final int[] radixEnd = new int[RADIX_DIM * RADIX_DIM];

        // Precomputed O(1) top-frequency completions per 1-char prefix ('a'..'z')
        final String[][] top1Words = new String[26][];
        final int[][] top1Ranks = new int[26][];

        DictSnapshot(List<String> words, Map<String, Integer> wordRank, Map<String, String> displayForms) {
            this.words = Collections.unmodifiableList(words);
            this.wordRank = Collections.unmodifiableMap(wordRank);
            // ── A5: vocab ── key-set view instead of a second 75k-entry HashSet
            this.wordSet = this.wordRank.keySet();
            this.displayForms = Collections.unmodifiableMap(displayForms);

            int n = words.size();
            int[] lenCounts = new int[MAX_WORD_LEN + 1];
            int[] top1Counts = new int[26];
            for (int i = 0; i < n; i++) {
                String w = words.get(i);
                int len = w.length();
                if (len >= 1 && len <= MAX_WORD_LEN) {
                    lenCounts[len]++;
                }
                if (len >= 2) {
                    char c0 = w.charAt(0);
                    if (c0 >= 'a' && c0 <= 'z' && top1Counts[c0 - 'a'] < TOP_1CHAR_LIMIT) {
                        top1Counts[c0 - 'a']++;
                    }
                }
            }

            for (int len = 1; len <= MAX_WORD_LEN; len++) {
                if (lenCounts[len] > 0) {
                    byLengthWords[len] = new String[lenCounts[len]];
                    byLengthRanks[len] = new int[lenCounts[len]];
                    byLengthMasks[len] = new int[lenCounts[len]];
                }
            }
            for (int c = 0; c < 26; c++) {
                top1Words[c] = new String[top1Counts[c]];
                top1Ranks[c] = new int[top1Counts[c]];
            }

            int[] lenPos = new int[MAX_WORD_LEN + 1];
            int[] top1Pos = new int[26];
            for (int i = 0; i < n; i++) {
                String w = words.get(i);
                int len = w.length();
                if (len >= 1 && len <= MAX_WORD_LEN) {
                    int p = lenPos[len]++;
                    byLengthWords[len][p] = w;
                    byLengthRanks[len][p] = i;
                    byLengthMasks[len][p] = letterBitmask(w);
                }
                if (len >= 2) {
                    char c0 = w.charAt(0);
                    if (c0 >= 'a' && c0 <= 'z') {
                        int idx = c0 - 'a';
                        int tp = top1Pos[idx];
                        if (tp < top1Words[idx].length) {
                            top1Words[idx][tp] = w;
                            top1Ranks[idx][tp] = i;
                            top1Pos[idx] = tp + 1;
                        }
                    }
                }
            }

            // Build lexicographically sorted word array + parallel ranks + 2-char radix index
            String[] sorted = words.toArray(new String[0]);
            Arrays.sort(sorted);
            int[] sRanks = new int[n];
            Arrays.fill(radixStart, -1);
            for (int i = 0; i < n; i++) {
                String w = sorted[i];
                Integer r = wordRank.get(w);
                sRanks[i] = r != null ? r : i;
                if (w.length() >= 2) {
                    int rIdx = radixIndex(w.charAt(0)) * RADIX_DIM + radixIndex(w.charAt(1));
                    if (radixStart[rIdx] == -1) {
                        radixStart[rIdx] = i;
                    }
                    radixEnd[rIdx] = i + 1;
                }
            }
            for (int i = 0; i < radixStart.length; i++) {
                if (radixStart[i] == -1) {
                    radixStart[i] = 0;
                    radixEnd[i] = 0;
                }
            }
            this.sortedWords = sorted;
            this.sortedRanks = sRanks;
        }

        /** Display spelling of a lowercase lexicon word ("london" -> "London"). */
        String display(String low) {
            String d = displayForms.get(low);
            return d != null ? d : low;
        }
    }
}
