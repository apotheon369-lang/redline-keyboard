package dev.redline.keyboard;

import android.content.Context;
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
 * Redline v2.2 Offline AI Autocorrect + Next-Word Assumption (Bigram) + Prefix Completion Engine.
 *
 * - 18,000+ frequency-ranked curated dictionary with lock-free immutable snapshot reads
 * - Zero-allocation keyboard-proximity weighted Damerau-Levenshtein typo autocorrect
 * - Built-in contraction, double-letter & common-typo fast fixes with false-positive protection
 * - Conversational + persistent bounded user-learned next-word prediction ("word assumption")
 */
public final class WordEngine {
    private static final int MAX_SUGGESTIONS = 3;
    private static final int MAX_WORD_LEN = 24;
    private static final int MAX_USER_WORDS = 2000;
    private static final int MAX_BIGRAM_KEYS = 1500;
    private static final int MAX_BIGRAMS_PER_KEY = 10;
    private static final long SAVE_DEBOUNCE_MS = 4000L;
    private static final String USER_DICT_FILENAME = "redline_user_learning.tsv";

    public interface LoadListener {
        void onDictionaryLoaded(List<String> words);
    }

    // Standard QWERTY 2D key coordinates for proximity-weighted typo scoring
    private static final float[] QWERTY_X = new float[26];
    private static final float[] QWERTY_Y = new float[26];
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
            "fam", "vibe", "vibes", "legit", "lowkey", "highkey", "sus", "yeet"
    };

    // Unambiguous typos & capitalization/contraction fixes (never valid standalone lowercase words)
    private static final Map<String, String> QUICK_FIX = new HashMap<>();
    // Ambiguous contractions that are also valid words or acronyms (skipped on ALL-CAPS or user undo)
    private static final Map<String, String> AMBIGUOUS_FIX = new HashMap<>();
    // Non-forced contraction suggestions shown in suggestion strip (never auto-replaced on space)
    private static final Map<String, String> CONTRACTION_HINT = new HashMap<>();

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
        QUICK_FIX.put("shes", "she's");
        QUICK_FIX.put("itll", "it'll");
        QUICK_FIX.put("thatll", "that'll");
        QUICK_FIX.put("wouldve", "would've");
        QUICK_FIX.put("couldve", "could've");
        QUICK_FIX.put("shouldve", "should've");
        QUICK_FIX.put("mightve", "might've");
        QUICK_FIX.put("mustve", "must've");
        QUICK_FIX.put("aint", "ain't");
        QUICK_FIX.put("yall", "y'all");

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
        QUICK_FIX.put("alright", "alright");
        QUICK_FIX.put("alot", "a lot");

        // Ambiguous contractions: autocorrect on lowercase/Titlecase, skip on ALL-CAPS (ID/IM/ILL)
        // and respect 1-tap Backspace undo (userBoost >= 2)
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
        putBg("i", "am", "have", "want");
        putBg("i'm", "not", "going", "just");
        putBg("i've", "been", "got", "never");
        putBg("i'll", "be", "send", "do");
        putBg("i'd", "like", "love", "rather");
        putBg("you", "are", "can", "want");
        putBg("you're", "welcome", "right", "not");
        putBg("we", "are", "can", "need");
        putBg("we're", "going", "not", "good");
        putBg("he", "is", "was", "said");
        putBg("he's", "not", "going", "a");
        putBg("she", "is", "was", "said");
        putBg("she's", "not", "going", "a");
        putBg("they", "are", "were", "have");
        putBg("they're", "not", "going", "all");
        putBg("it", "is", "was", "looks");
        putBg("it's", "a", "not", "so");
        putBg("that", "is", "was", "would");
        putBg("that's", "so", "why", "awesome");
        putBg("this", "is", "one", "looks");
        putBg("what", "is", "are", "do");
        putBg("what's", "up", "going", "the");
        putBg("how", "are", "do", "to");
        putBg("where", "are", "is", "do");
        putBg("where's", "the", "my", "everyone");
        putBg("when", "are", "do", "you");
        putBg("why", "are", "do", "not");
        putBg("who", "is", "are", "was");
        putBg("are", "you", "we", "they");
        putBg("is", "it", "that", "this");
        putBg("was", "it", "just", "that");
        putBg("were", "you", "they", "we");
        putBg("be", "there", "back", "right");
        putBg("been", "a", "working", "trying");
        putBg("do", "you", "not", "it");
        putBg("does", "it", "not", "that");
        putBg("did", "you", "not", "it");
        putBg("don't", "know", "think", "worry");
        putBg("didn't", "know", "see", "mean");
        putBg("doesn't", "matter", "work", "make");
        putBg("can", "you", "we", "i");
        putBg("can't", "wait", "believe", "even");
        putBg("could", "you", "be", "have");
        putBg("would", "you", "be", "like");
        putBg("should", "be", "we", "i");
        putBg("will", "be", "you", "do");
        putBg("won't", "be", "work", "let");
        putBg("want", "to", "a", "some");
        putBg("need", "to", "a", "more");
        putBg("going", "to", "on", "home");
        putBg("gonna", "be", "do", "go");
        putBg("wanna", "go", "do", "see");
        putBg("have", "to", "a", "you");
        putBg("has", "been", "to", "a");
        putBg("had", "to", "a", "been");
        putBg("get", "it", "the", "a");
        putBg("got", "it", "to", "a");
        putBg("know", "what", "if", "how");
        putBg("think", "so", "it", "we");
        putBg("let", "me", "us", "him");
        putBg("let's", "go", "do", "make");
        putBg("make", "it", "a", "sure");
        putBg("send", "me", "it", "the");
        putBg("give", "me", "it", "you");
        putBg("show", "me", "you", "the");
        putBg("tell", "me", "you", "him");
        putBg("see", "you", "if", "what");
        putBg("thank", "you", "god", "so");
        putBg("thanks", "for", "so", "a");
        putBg("please", "send", "let", "check");
        putBg("sorry", "about", "for", "i");
        putBg("good", "morning", "night", "idea");
        putBg("hey", "man", "there", "how");
        putBg("hello", "there", "everyone", "world");
        putBg("hi", "there", "how", "everyone");
        putBg("in", "the", "a", "my");
        putBg("on", "the", "my", "your");
        putBg("at", "the", "all", "least");
        putBg("to", "be", "the", "do");
        putBg("for", "the", "you", "a");
        putBg("with", "the", "you", "me");
        putBg("from", "the", "my", "here");
        putBg("about", "the", "it", "that");
        putBg("of", "the", "course", "my");
        putBg("and", "the", "i", "then");
        putBg("but", "i", "it", "the");
        putBg("if", "you", "it", "we");
        putBg("so", "i", "we", "good");
        putBg("because", "i", "it", "of");
        putBg("just", "a", "wanted", "like");
        putBg("right", "now", "here", "there");
        putBg("a", "lot", "new", "good");
        putBg("the", "new", "best", "same");
        putBg("my", "phone", "keyboard", "voice");
        putBg("your", "phone", "voice", "own");
        putBg("new", "keyboard", "apk", "update");
        putBg("looks", "great", "awesome", "good");
        putBg("sounds", "good", "great", "like");
        putBg("all", "good", "the", "right");
        putBg("no", "problem", "worries", "way");
        putBg("not", "sure", "yet", "really");
        putBg("pretty", "good", "cool", "much");
        putBg("too", "much", "bad", "fast");
        putBg("very", "fast", "good", "clean");
        putBg("more", "than", "of", "time");
    }

    private static final String[] SENTENCE_STARTERS = new String[]{"i", "the", "hey"};

    private static void putBg(String prev, String... nexts) {
        STATIC_BIGRAMS.put(prev, nexts);
    }

    // Lock-free immutable dictionary snapshot
    private volatile DictSnapshot dict = DictSnapshot.EMPTY;

    // Load coordination
    private final Object loadLock = new Object();
    private boolean loading = false;
    private boolean loaded = false;
    private final List<LoadListener> pendingListeners = new ArrayList<>();

    // Adaptive user learning + debounced persistence
    private final Map<String, Integer> userBoost = new HashMap<>();
    private final Map<String, Map<String, Integer>> userBigrams = new HashMap<>();
    private volatile File userDictFile = null;
    private final Object saveLock = new Object();
    private boolean savePending = false;
    private boolean saveDirty = false;

    public void loadAsync(final Context ctx, final LoadListener onLoaded) {
        if (ctx == null) return;
        final Context appCtx = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;

        synchronized (loadLock) {
            if (loaded) {
                if (onLoaded != null) {
                    List<String> words = dict.words;
                    if (!words.isEmpty()) {
                        onLoaded.onDictionaryLoaded(new ArrayList<>(words));
                    }
                }
                return;
            }
            if (onLoaded != null) {
                pendingListeners.add(onLoaded);
            }
            if (loading) {
                return;
            }
            loading = true;
        }

        Thread loader = new Thread(() -> {
            DictSnapshot built = null;
            try {
                // Set up persistence path and load saved user learning first
                File filesDir = appCtx.getFilesDir();
                if (filesDir != null) {
                    userDictFile = new File(filesDir, USER_DICT_FILENAME);
                    loadUserLearningFromDisk(userDictFile);
                }

                int resId = appCtx.getResources().getIdentifier("words", "raw", appCtx.getPackageName());
                if (resId != 0) {
                    try (InputStream is = appCtx.getResources().openRawResource(resId);
                         BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                        built = buildSnapshotFromStream(br);
                    }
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
                        l.onDictionaryLoaded(new ArrayList<>(built.words));
                    } catch (Throwable ignored) {}
                }
            }
        }, "redline-dict-load");
        loader.setDaemon(true);
        loader.start();
    }

    private static DictSnapshot buildSnapshotFromStream(BufferedReader br) throws Exception {
        List<String> temp = new ArrayList<>(18500);
        Set<String> set = new HashSet<>(24000);
        Map<String, Integer> ranks = new HashMap<>(24000);

        String line;
        int r = 0;
        boolean injectedContractions = false;
        boolean injectedTech = false;

        while ((line = br.readLine()) != null) {
            String w = line.trim().toLowerCase(Locale.US);
            if (w.isEmpty() || w.length() > MAX_WORD_LEN) continue;
            if (EXCLUDED_JUNK.contains(w)) continue;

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

        return new DictSnapshot(temp, set, ranks);
    }

    // Incognito / password fields: nothing typed there may be learned or saved.
    private volatile boolean learningPaused = false;

    public void setLearningPaused(boolean paused) {
        learningPaused = paused;
    }

    public boolean isLearningPaused() {
        return learningPaused;
    }

    public void learnWord(String word) {
        if (learningPaused || word == null) return;
        String clean = word.trim();
        if (!isValidWordToken(clean, 2, 32)) return;
        String low = clean.toLowerCase(Locale.US);
        synchronized (userBoost) {
            Integer cur = userBoost.get(low);
            userBoost.put(low, cur == null ? 1 : Math.min(cur + 1, 50));
            if (userBoost.size() > MAX_USER_WORDS) {
                trimLowestEntries(userBoost, MAX_USER_WORDS - 200);
            }
        }
        scheduleSave();
    }

    public void learnBigram(String prevWord, String nextWord) {
        if (learningPaused || prevWord == null || nextWord == null) return;
        String p = prevWord.trim().toLowerCase(Locale.US);
        String n = nextWord.trim().toLowerCase(Locale.US);
        if (!isValidWordToken(p, 1, 24)) return;
        boolean validNext = "a".equals(n) || "i".equals(n) || isValidWordToken(n, 2, 24);
        if (!validNext) return;
        synchronized (userBigrams) {
            Map<String, Integer> inner = userBigrams.get(p);
            if (inner == null) {
                if (userBigrams.size() >= MAX_BIGRAM_KEYS) {
                    evictWeakestBigramKey();
                }
                inner = new HashMap<>();
                userBigrams.put(p, inner);
            }
            Integer cur = inner.get(n);
            inner.put(n, cur == null ? 1 : Math.min(cur + 1, 30));
            if (inner.size() > MAX_BIGRAMS_PER_KEY) {
                trimLowestEntries(inner, MAX_BIGRAMS_PER_KEY - 2);
            }
        }
        scheduleSave();
    }

    public Map<String, Integer> getUserBoostSnapshot() {
        synchronized (userBoost) {
            return new HashMap<>(userBoost);
        }
    }

    /**
     * Next-Word Prediction ("Word Assumption") based on previous word + adaptive user bigrams.
     */
    public List<String> predictNextWords(String prevWord, boolean capitalize) {
        List<String> out = new ArrayList<>(MAX_SUGGESTIONS);
        String cleanPrev = prevWord == null ? "" : prevWord.trim();
        if (cleanPrev.isEmpty()) {
            for (String s : SENTENCE_STARTERS) {
                out.add(formatNext(s, capitalize));
            }
            return out;
        }
        String low = stripTrailingPunct(cleanPrev).toLowerCase(Locale.US);
        if (low.isEmpty()) {
            for (String s : SENTENCE_STARTERS) {
                out.add(formatNext(s, capitalize));
            }
            return out;
        }

        // 1. User-learned personal bigrams first
        synchronized (userBigrams) {
            Map<String, Integer> learned = userBigrams.get(low);
            if (learned != null && !learned.isEmpty()) {
                List<Map.Entry<String, Integer>> sorted = new ArrayList<>(learned.entrySet());
                Collections.sort(sorted, (a, b) -> Integer.compare(b.getValue(), a.getValue()));
                for (Map.Entry<String, Integer> e : sorted) {
                    String cand = formatNext(e.getKey(), capitalize);
                    if (!out.contains(cand)) {
                        out.add(cand);
                        if (out.size() >= MAX_SUGGESTIONS) return out;
                    }
                }
            }
        }

        // 2. Built-in conversational & tech bigrams
        String[] builtIn = STATIC_BIGRAMS.get(low);
        if (builtIn != null) {
            for (String w : builtIn) {
                String cand = formatNext(w, capitalize);
                if (!out.contains(cand)) {
                    out.add(cand);
                    if (out.size() >= MAX_SUGGESTIONS) return out;
                }
            }
        }

        // 3. Fallback common continuations
        String[] fallback = new String[]{"i", "the", "and"};
        String[] midFallback = new String[]{"the", "to", "and"};
        for (String w : (capitalize ? fallback : midFallback)) {
            String cand = formatNext(w, capitalize);
            if (!out.contains(cand)) {
                out.add(cand);
                if (out.size() >= MAX_SUGGESTIONS) break;
            }
        }
        return out;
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
        if (capitalize && !w.isEmpty()) {
            return Character.toUpperCase(w.charAt(0)) + w.substring(1);
        }
        return w;
    }

    /**
     * AI Autocorrect: returns corrected word if `rawWord` is a clear typo or contraction,
     * or null if `rawWord` is already valid, an acronym/camelCase/token with digits, or user-learned.
     */
    public String autoCorrect(String rawWord) {
        if (rawWord == null || rawWord.isEmpty()) return null;

        // Never mangle words containing digits or non-letter/non-apostrophe symbols (e.g. v2, mp3, sha256)
        boolean hasLower = false;
        boolean hasUpperAfterFirst = false;
        boolean hasUpper = false;
        boolean hasApostrophe = false;
        for (int i = 0; i < rawWord.length(); i++) {
            char c = rawWord.charAt(i);
            if (c >= 'a' && c <= 'z') {
                hasLower = true;
            } else if (c >= 'A' && c <= 'Z') {
                hasUpper = true;
                if (i > 0) hasUpperAfterFirst = true;
            } else if (c == '\'') {
                hasApostrophe = true;
            } else {
                // Digits, underscores, hyphens, non-ASCII symbols -> leave untouched
                return null;
            }
        }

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
            if (quick.equals(rawWord)) return null;
            // Don't mangle short ALL-CAPS acronyms if they happen to collide, except clear typos like TEH/ADN
            if (allUpper) return quick.toUpperCase(Locale.US);
            if (firstUpper && !quick.isEmpty()) {
                return Character.toUpperCase(quick.charAt(0)) + quick.substring(1);
            }
            return quick;
        }

        // 2. Ambiguous contractions ("im"->"I'm", "ill"->"I'll", "id"->"I'd", "cant"->"can't", etc.)
        //    Skip on ALL-CAPS (ID, IM, ILL) and honor user undo/learning (userBoost >= 2)
        String ambig = AMBIGUOUS_FIX.get(low);
        if (ambig != null) {
            if (allUpper) return null;
            if (isUserLearned(low)) return null;
            if (ambig.equals(rawWord)) return null;
            if (firstUpper && !ambig.isEmpty()) {
                return Character.toUpperCase(ambig.charAt(0)) + ambig.substring(1);
            }
            return ambig;
        }

        // 3. Protect short ALL-CAPS acronyms (API, SQL, SSH, GPU, CLI, JSON, YAML, TOML, HTTP, HTTPS)
        if (allUpper && rawWord.length() <= 5) {
            return null;
        }

        // Never fuzzy-autocorrect 1-2 letter tokens (gg, js, py, rs, dm, fr, rn)
        if (low.length() < 3 || low.length() > 20) return null;

        final DictSnapshot snap = this.dict;

        // 4. Already valid in dictionary?
        if (snap.wordSet.contains(low)) return null;

        // 5. Valid possessives & contractions (e.g. dog's, user's, app's, John's, boss's, students')
        if (hasApostrophe && isValidApostropheForm(low, firstUpper, snap)) {
            return null;
        }

        // 6. Explicitly learned / undone by user >= 2 times?
        if (isUserLearned(low)) return null;

        // 7. Proximity-weighted Damerau-Levenshtein typo correction from dictionary
        String best = findBestCorrection(low, snap);
        if (best == null || best.equals(low)) return null;
        return applyCase(best, firstUpper, allUpper);
    }

    private boolean isUserLearned(String low) {
        synchronized (userBoost) {
            Integer ub = userBoost.get(low);
            return ub != null && ub >= 2;
        }
    }

    private static boolean isValidApostropheForm(String low, boolean firstUpper, DictSnapshot snap) {
        int ap = low.indexOf('\'');
        if (ap <= 0) return false;
        // Reject multiple apostrophes unless e.g. o'clock (already in dict)
        if (low.indexOf('\'', ap + 1) >= 0) return false;
        String stem = low.substring(0, ap);
        String suffix = low.substring(ap + 1);
        boolean validSuffix = "s".equals(suffix) || "d".equals(suffix)
                || "ll".equals(suffix) || "re".equals(suffix)
                || "ve".equals(suffix) || "m".equals(suffix)
                || (suffix.isEmpty() && stem.endsWith("s"));
        if (!validSuffix) return false;
        if (snap.wordSet.contains(stem)) return true;
        // Capitalized proper-noun possessive like "John's", "Alex's", "Termux's"
        return firstUpper && stem.length() >= 2;
    }

    private static String findBestCorrection(String low, DictSnapshot snap) {
        if (snap.words.isEmpty()) return null;
        int len = low.length();
        // Tighter thresholds for 3-4 letter words prevent false positives on slang/dev terms
        float maxAllowedCost;
        int maxRank;
        if (len <= 3) {
            maxAllowedCost = 0.78f;
            maxRank = 5000;
        } else if (len == 4) {
            maxAllowedCost = 1.18f;
            maxRank = 7500;
        } else if (len == 5) {
            maxAllowedCost = 1.45f;
            maxRank = 9500;
        } else {
            maxAllowedCost = 2.05f;
            maxRank = 11000;
        }

        int minLen = Math.max(2, len - 2);
        int maxLen = Math.min(MAX_WORD_LEN, len + 2);
        char a0 = low.charAt(0);
        char a1 = len >= 2 ? low.charAt(1) : 0;

        // Reusable zero-allocation DP row buffers
        float[] prev2 = new float[MAX_WORD_LEN + 2];
        float[] prev1 = new float[MAX_WORD_LEN + 2];
        float[] curr = new float[MAX_WORD_LEN + 2];

        String bestWord = null;
        float bestScore = Float.MAX_VALUE;
        double logDenom = Math.log(maxRank + 2.0);

        for (int clen = minLen; clen <= maxLen; clen++) {
            List<String> bucket = snap.byLength[clen];
            if (bucket == null || bucket.isEmpty()) continue;

            for (int bi = 0; bi < bucket.size(); bi++) {
                String cand = bucket.get(bi);
                Integer rankObj = snap.wordRank.get(cand);
                int rank = rankObj != null ? rankObj : maxRank;
                // Length buckets preserve rank order, so once rank exceeds maxRank we can stop!
                if (rank >= maxRank) break;

                if (cand.equals(low)) continue;

                // Fast first-char proximity filter for 5+ letter words, while preserving:
                // 1) adjacent first-key substitution, 2) first-2 transposition,
                // 3) omitted first char ("eyboard"->"keyboard"), 4) extra first char ("skeyboard"->"keyboard")
                if (len >= 5) {
                    char b0 = cand.charAt(0);
                    if (a0 != b0 && keyDist(a0, b0) > 1.55f) {
                        char b1 = clen >= 2 ? cand.charAt(1) : 0;
                        boolean firstSwap = (a0 == b1 && a1 == b0);
                        boolean omittedFirst = (a0 == b1 && clen == len + 1);
                        boolean extraFirst = (a1 == b0 && clen == len - 1);
                        if (!firstSwap && !omittedFirst && !extraFirst) {
                            continue;
                        }
                    }
                }

                float ed = proximityEditDistance(low, cand, maxAllowedCost, prev2, prev1, curr);
                if (ed <= maxAllowedCost) {
                    float freqBias = (float) (0.28 * (Math.log(rank + 2.0) / logDenom));
                    float score = ed + freqBias;
                    if (score < bestScore) {
                        bestScore = score;
                        bestWord = cand;
                    }
                }
            }
        }
        return bestWord;
    }

    /**
     * Suggests top 3 completions / typo corrections while actively typing a word.
     * Slot #0 is the primary autocorrect candidate when the typed word has a typo!
     */
    public List<String> suggest(String prefix, boolean autoCorrectEnabled) {
        if (prefix == null || prefix.isEmpty()) return Collections.emptyList();
        String low = prefix.toLowerCase(Locale.US);
        boolean allUpper = prefix.length() > 1 && prefix.equals(prefix.toUpperCase(Locale.US));
        boolean firstUpper = Character.isUpperCase(prefix.charAt(0));

        List<String> out = new ArrayList<>(MAX_SUGGESTIONS);
        boolean ranAutoCorrect = false;

        // If AI autocorrect has a strong fix for this exact word, put it in slot #0
        if (autoCorrectEnabled) {
            ranAutoCorrect = true;
            String fix = autoCorrect(prefix);
            if (fix != null && !fix.equals(prefix)) {
                out.add(fix);
            }
        }

        // Offer contraction twin for valid ambiguous words (e.g. "its" -> "it's", "were" -> "we're")
        String hint = CONTRACTION_HINT.get(low);
        if (hint != null && out.size() < MAX_SUGGESTIONS) {
            String formattedHint = applyCase(hint, firstUpper, allUpper);
            if (!out.contains(formattedHint)) {
                out.add(formattedHint);
            }
        }

        List<Scored> matches = new ArrayList<>(28);
        Set<String> seen = new HashSet<>(32);

        synchronized (userBoost) {
            for (Map.Entry<String, Integer> e : userBoost.entrySet()) {
                String w = e.getKey();
                if (w.startsWith(low) && !w.equals(low) && seen.add(w)) {
                    matches.add(new Scored(w, 60000 + e.getValue() * 200 - (w.length() - low.length()) * 10));
                }
            }
        }

        final DictSnapshot snap = this.dict;
        List<String> words = snap.words;
        int size = words.size();
        int dictFound = 0;
        for (int i = 0; i < size; i++) {
            String w = words.get(i);
            if (w.startsWith(low)) {
                if (w.equals(low)) continue;
                if (seen.add(w)) {
                    int score = (size - i) * 2 - (w.length() - low.length()) * 140;
                    matches.add(new Scored(w, score));
                }
                if (++dictFound >= 24) break;
            }
        }

        Collections.sort(matches, (a, b) -> Integer.compare(b.score, a.score));
        for (Scored s : matches) {
            String formatted = applyCase(s.word, firstUpper, allUpper);
            if (!out.contains(formatted)) {
                out.add(formatted);
                if (out.size() >= MAX_SUGGESTIONS) break;
            }
        }

        // If still fewer than 2 suggestions and word >= 3 chars, add proximity typo match
        if (out.size() < 2 && low.length() >= 3 && !ranAutoCorrect && !snap.wordSet.contains(low)) {
            String corr = findBestCorrection(low, snap);
            if (corr != null && !corr.equals(low)) {
                String formatted = applyCase(corr, firstUpper, allUpper);
                if (!out.contains(formatted)) out.add(formatted);
            }
        }
        return out;
    }

    /**
     * Zero-allocation QWERTY keyboard-proximity weighted Damerau-Levenshtein distance
     * with reduced cost for missing/extra repeated letters and early cutoff.
     */
    private static float proximityEditDistance(String a, String b, float maxCost,
                                               float[] prev2, float[] prev1, float[] curr) {
        int la = a.length(), lb = b.length();
        if (Math.abs(la - lb) > 2) return maxCost + 1f;

        for (int j = 0; j <= lb; j++) {
            prev1[j] = j;
            prev2[j] = maxCost + 2f;
        }

        for (int i = 1; i <= la; i++) {
            char ca = a.charAt(i - 1);
            char caPrev = (i > 1) ? a.charAt(i - 2) : 0;
            curr[0] = i;
            float rowMin = curr[0];

            for (int j = 1; j <= lb; j++) {
                char cb = b.charAt(j - 1);
                char cbPrev = (j > 1) ? b.charAt(j - 2) : 0;

                float subCost;
                if (ca == cb) {
                    subCost = 0f;
                } else {
                    float kd = keyDist(ca, cb);
                    // Adjacent keys on QWERTY cost only 0.58 instead of 1.0
                    subCost = (kd <= 1.25f) ? 0.58f : (kd <= 1.75f ? 0.85f : 1.15f);
                }

                // Missing or accidental repeated letters (e.g. "helo"->"hello", "helllo"->"hello")
                float delCost = (ca == caPrev) ? 0.45f : 1.0f;
                float insCost = (cb == cbPrev) ? 0.45f : 0.95f;

                float del = prev1[j] + delCost;
                float ins = curr[j - 1] + insCost;
                float sub = prev1[j - 1] + subCost;
                float v = Math.min(sub, Math.min(del, ins));

                // Adjacent character transposition (e.g. "teh"->"the", "keybaord"->"keyboard", "swpie"->"swipe")
                if (i > 1 && j > 1 && ca == cbPrev && caPrev == cb) {
                    v = Math.min(v, prev2[j - 2] + 0.55f);
                }

                curr[j] = v;
                if (v < rowMin) rowMin = v;
            }

            if (rowMin > maxCost) return maxCost + 1f;

            // Rotate row buffers (prev2 <- prev1 <- curr) without allocating
            float[] tmp = prev2;
            prev2 = prev1;
            prev1 = curr;
            curr = tmp;
        }
        return prev1[lb];
    }

    private static float keyDist(char a, char b) {
        if (a < 'a' || a > 'z' || b < 'a' || b > 'z') return 3f;
        float dx = QWERTY_X[a - 'a'] - QWERTY_X[b - 'a'];
        float dy = QWERTY_Y[a - 'a'] - QWERTY_Y[b - 'a'];
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    private static String applyCase(String word, boolean firstUpper, boolean allUpper) {
        if (allUpper) return word.toUpperCase(Locale.US);
        if ("i".equals(word)) return "I";
        if (word.startsWith("i'")) return "I" + word.substring(1);
        if (firstUpper && !word.isEmpty()) {
            return Character.toUpperCase(word.charAt(0)) + word.substring(1);
        }
        return word;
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

    // ===================== BOUNDED LOCAL PERSISTENCE =====================

    private void loadUserLearningFromDisk(File file) {
        if (file == null || !file.isFile()) return;
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            int lineCount = 0;
            while ((line = br.readLine()) != null && lineCount < 25000) {
                lineCount++;
                if (line.isEmpty()) continue;
                String[] parts = line.split("\t");
                if (parts.length == 3 && "W".equals(parts[0])) {
                    String w = parts[1].toLowerCase(Locale.US);
                    if (!isValidWordToken(w, 2, 32)) continue;
                    int cnt = parseBoundedInt(parts[2], 1, 50);
                    if (cnt <= 0) continue;
                    synchronized (userBoost) {
                        if (userBoost.size() < MAX_USER_WORDS) {
                            Integer cur = userBoost.get(w);
                            userBoost.put(w, cur == null ? cnt : Math.min(50, Math.max(cur, cnt)));
                        }
                    }
                } else if (parts.length == 4 && "B".equals(parts[0])) {
                    String p = parts[1].toLowerCase(Locale.US);
                    String n = parts[2].toLowerCase(Locale.US);
                    if (!isValidWordToken(p, 1, 24)) continue;
                    if (!("a".equals(n) || "i".equals(n) || isValidWordToken(n, 2, 24))) continue;
                    int cnt = parseBoundedInt(parts[3], 1, 30);
                    if (cnt <= 0) continue;
                    synchronized (userBigrams) {
                        Map<String, Integer> inner = userBigrams.get(p);
                        if (inner == null) {
                            if (userBigrams.size() >= MAX_BIGRAM_KEYS) continue;
                            inner = new HashMap<>();
                            userBigrams.put(p, inner);
                        }
                        if (inner.size() < MAX_BIGRAMS_PER_KEY) {
                            Integer cur = inner.get(n);
                            inner.put(n, cur == null ? cnt : Math.min(30, Math.max(cur, cnt)));
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
            // Corrupt or unreadable file: gracefully ignore and continue with clean in-memory state
        }
    }

    private void scheduleSave() {
        final File target = userDictFile;
        if (target == null) return;
        synchronized (saveLock) {
            saveDirty = true;
            if (savePending) return;
            savePending = true;
        }
        Thread t = new Thread(() -> {
            try {
                Thread.sleep(SAVE_DEBOUNCE_MS);
            } catch (InterruptedException ignored) {}
            while (true) {
                synchronized (saveLock) {
                    if (!saveDirty) {
                        savePending = false;
                        return;
                    }
                    saveDirty = false;
                }
                writeUserLearningToDisk(target);
            }
        }, "redline-dict-save");
        t.setDaemon(true);
        t.start();
    }

    private void writeUserLearningToDisk(File target) {
        if (target == null) return;
        Map<String, Integer> boostCopy;
        synchronized (userBoost) {
            boostCopy = new HashMap<>(userBoost);
        }
        Map<String, Map<String, Integer>> bigramCopy = new HashMap<>();
        synchronized (userBigrams) {
            for (Map.Entry<String, Map<String, Integer>> e : userBigrams.entrySet()) {
                bigramCopy.put(e.getKey(), new HashMap<>(e.getValue()));
            }
        }

        File tmp = new File(target.getParentFile(), target.getName() + ".tmp");
        try {
            File parent = target.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            try (BufferedWriter bw = new BufferedWriter(
                    new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8))) {
                for (Map.Entry<String, Integer> e : boostCopy.entrySet()) {
                    bw.write("W\t");
                    bw.write(e.getKey());
                    bw.write('\t');
                    bw.write(Integer.toString(e.getValue()));
                    bw.newLine();
                }
                for (Map.Entry<String, Map<String, Integer>> e : bigramCopy.entrySet()) {
                    String prev = e.getKey();
                    for (Map.Entry<String, Integer> inner : e.getValue().entrySet()) {
                        bw.write("B\t");
                        bw.write(prev);
                        bw.write('\t');
                        bw.write(inner.getKey());
                        bw.write('\t');
                        bw.write(Integer.toString(inner.getValue()));
                        bw.newLine();
                    }
                }
                bw.flush();
            }
            if (!tmp.renameTo(target)) {
                // Fallback if renameTo fails on some filesystems
                target.delete();
                tmp.renameTo(target);
            }
        } catch (Throwable ignored) {
            try { tmp.delete(); } catch (Throwable ignored2) {}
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

    private void evictWeakestBigramKey() {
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
    }

    private static final class DictSnapshot {
        static final DictSnapshot EMPTY = new DictSnapshot(
                Collections.emptyList(), Collections.emptySet(), Collections.emptyMap());

        final List<String> words;
        final Set<String> wordSet;
        final Map<String, Integer> wordRank;
        @SuppressWarnings("unchecked")
        final List<String>[] byLength = new List[MAX_WORD_LEN + 1];

        DictSnapshot(List<String> words, Set<String> wordSet, Map<String, Integer> wordRank) {
            this.words = Collections.unmodifiableList(words);
            this.wordSet = Collections.unmodifiableSet(wordSet);
            this.wordRank = Collections.unmodifiableMap(wordRank);
            for (int i = 0; i < words.size(); i++) {
                String w = words.get(i);
                int len = w.length();
                if (len >= 1 && len <= MAX_WORD_LEN) {
                    if (byLength[len] == null) {
                        byLength[len] = new ArrayList<>(256);
                    }
                    byLength[len].add(w);
                }
            }
        }
    }

    private static final class Scored {
        final String word;
        final int score;
        Scored(String word, int score) {
            this.word = word;
            this.score = score;
        }
    }
}
