#!/usr/bin/env python3
"""Rebuild the Redline Keyboard word data (res/raw/words.txt, bigrams.txt, blocked_builtin.txt).

Reproducible, offline once the inputs are present:
  * wordfreq (pip install wordfreq) -- English word frequencies blended from subtitles, Reddit,
    Twitter, Wikipedia, news and books, so casual words rank like people actually type them.
    wordfreq data is CC BY-SA 4.0 (Robyn Speer / Exquisite Corpus); words.txt is derived from it.
  * /usr/share/dict/american-english + british-english (Arch package `words`, SCOWL-based) --
    the spelling whitelist that keeps junk tokens out.
  * docs/vocab/extra_words.txt   curated slang / tech / gaming words with zipf floors and casing
  * docs/vocab/phrases.txt       curated everyday phrases -> bigram + trigram next-word table
  * docs/vocab/seed_bigrams.tsv  the hand-ranked next-word lists from WordEngine v4.1
  * docs/vocab/words_v4.txt      the previous 18k list (words the dictionaries lack but v4 had)
  * docs/vocab/blocked_builtin.txt  built-in offensive filter ([slur] entries never enter the lexicon)

Usage:
  python3 -m venv /tmp/vv && /tmp/vv/bin/pip install wordfreq
  /tmp/vv/bin/python docs/vocab/build_vocab.py            # from the repo root
  /tmp/vv/bin/python docs/vocab/build_vocab.py --size 75000

Output formats (UTF-8, '\\n'):
  words.txt    one word per line, most frequent first; casing is the display form (London, iPhone).
  bigrams.txt  "<key>\\t<next1> <next2> ..." best first. key = one word (bigram), two words separated
               by a space (trigram) or "^" (sentence start). Lines starting with '#' are comments.
"""
import argparse
import collections
import math
import os
import re
import sys

import wordfreq

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
RAW = os.path.join(ROOT, "res", "raw")
DICTS = ["/usr/share/dict/american-english", "/usr/share/dict/british-english"]

WORD_RE = re.compile(r"^[A-Za-z]+(?:'[A-Za-z]+)?$")

# Contractions we keep (possessives like "women's" are handled by the engine's apostrophe rules).
CONTRACTIONS = set("""
i'm i've i'll i'd you're you've you'll you'd he's he'll he'd she's she'll she'd it's it'll it'd
we're we've we'll we'd they're they've they'll they'd that's that'll that'd there's there'll there'd
here's what's what'll what'd what've who's who'll who'd who've where's where'd when's why's how's
how'd let's can't won't don't doesn't didn't isn't aren't wasn't weren't haven't hasn't hadn't
wouldn't couldn't shouldn't mustn't needn't ain't could've would've should've might've must've
y'all o'clock ma'am everyone's everybody's somebody's someone's nobody's nothing's something's
""".split())

# Tokens that must never be dictionary words: apostrophe-less contractions and classic typos the
# engine auto-fixes (keep in sync with WordEngine.QUICK_FIX / AMBIGUOUS_FIX), and tokenizer junk.
EXCLUDE = set("""
dont didnt doesnt isnt arent wasnt werent havent hasnt hadnt wouldnt couldnt shouldnt mustnt
youre youve youll youd theyre theyve theyll theyd weve thats whats whos heres theres wheres
whens whys hows hes shes itll itd thatll thatd whod wholl whove whatll whatd wouldve couldve
shouldve mightve mustve aint yall oclock maam ive im
teh tge hte adn nad taht wiht becuase bcuz recieve definately definitly seperate untill tommorow
tomorow keybaord keybord swpie acurate awesoem woudl coudl shoudl realy helo prolly probly thier
freind beleive wierd alot
didn doesn isn aren wasn weren hasn hadn wouldn couldn shouldn mustn ain ve ll nt ther
""".split())

SINGLE_LETTERS_OK = {"a", "i"}

# extra_words.txt floors are written as wordfreq zipf values; chat apps use these words far more than
# the blended corpus suggests, so lift every floor a little (zipf 3.8 -> about rank 3000, not 9000).
CHILL_LIFT = 0.5
# Words wordfreq never saw (zipf 0) only fill the list when it is still short of --size.
FILLER_SCORE = 0.5


def read_lines(path):
    with open(path, encoding="utf-8", errors="ignore") as f:
        for line in f:
            line = line.strip()
            if line and not line.startswith("#"):
                yield line


def load_blocklist():
    """Returns (slur_exact, slur_stems, all_lines) from blocked_builtin.txt."""
    exact, stems, lines = set(), [], []
    section = None
    for line in read_lines(os.path.join(HERE, "blocked_builtin.txt")):
        if line.startswith("["):
            section = line.strip("[]")
            lines.append(line)
            continue
        w = line.lower()
        lines.append(w)
        if section == "slur":
            if w.endswith("*"):
                stems.append(w[:-1])
            else:
                exact.add(w)
    return exact, stems, lines


def load_dicts():
    lower, cased = set(), {}
    for path in DICTS:
        if not os.path.exists(path):
            sys.exit("missing %s (pacman -S words)" % path)
        for w in read_lines(path):
            if not WORD_RE.match(w) or "'" in w:
                continue
            lw = w.lower()
            if w == lw:
                lower.add(lw)
            elif lw not in cased or (cased[lw].isupper() and not w.isupper()):
                cased[lw] = w  # Capitalized beats ALLCAPS (Bush over BUSH)
    return lower, cased


def load_extras():
    extras = {}
    for line in read_lines(os.path.join(HERE, "extra_words.txt")):
        parts = line.split()
        w = parts[0]
        if not WORD_RE.match(w):
            continue
        floor = float(parts[1]) if len(parts) > 1 else 3.0
        lw = w.lower()
        prev = extras.get(lw)
        # Keep the higher floor; a cased spelling (GitHub) wins over a lowercase duplicate.
        form = w if (prev is None or w != lw) else prev[0]
        extras[lw] = (form, max(floor, prev[1] if prev else 0.0))
    return extras


def build_words(size):
    slur_exact, slur_stems, _ = load_blocklist()
    lower, cased = load_dicts()
    extras = load_extras()
    old = set()
    old_path = os.path.join(HERE, "words_v4.txt")  # the 18k v4 list: vetted words dicts may lack
    if os.path.exists(old_path):
        old = {w.lower() for w in read_lines(old_path)}

    def is_slur(lw):
        return lw in slur_exact or any(lw.startswith(s) for s in slur_stems)

    scored = {}  # lw -> (score, form)

    def offer(lw, form, score):
        if lw in EXCLUDE or is_slur(lw) or len(lw) > 24:
            return
        if len(lw) == 1 and lw not in SINGLE_LETTERS_OK:
            return
        cur = scored.get(lw)
        if cur is None or score > cur[0]:
            scored[lw] = (score, form)

    for lw in wordfreq.top_n_list("en", 1_000_000, wordlist="large"):
        if not WORD_RE.match(lw):
            continue
        z = wordfreq.zipf_frequency(lw, "en", wordlist="large")
        if "'" in lw:
            if lw in CONTRACTIONS:
                offer(lw, lw, z)
            continue
        if lw in lower:
            offer(lw, lw, z)
        elif lw in cased:
            form = cased[lw]
            if form.isupper():
                # Acronyms (TV, NASA): only common ones, 3+ letters unless very common.
                if z >= 3.6 and (len(lw) >= 3 or z >= 4.3):
                    offer(lw, form, z - 0.25)
            elif len(lw) >= 3 and z >= 2.6:
                # Names / places: useful, but never above plain conversational words.
                offer(lw, form, z - 0.45)
        elif lw in old and z >= 2.8:
            offer(lw, lw, z - 0.2)

    # Plain dictionary words wordfreq has never seen still deserve a slot at the very bottom.
    for lw in lower:
        if lw not in scored:
            offer(lw, lw, FILLER_SCORE - len(lw) * 0.01)

    for lw, (form, floor) in extras.items():
        z = wordfreq.zipf_frequency(lw, "en", wordlist="large")
        offer(lw, form, max(z, floor + CHILL_LIFT))
        # A curated cased form always wins the display spelling.
        if form != lw and lw in scored:
            scored[lw] = (scored[lw][0], form)

    for c in CONTRACTIONS:
        if c not in scored:
            offer(c, c, max(2.5, wordfreq.zipf_frequency(c, "en", wordlist="large")))

    ranked = sorted(scored.items(), key=lambda kv: (-kv[1][0], len(kv[0]), kv[0]))
    ranked = ranked[:size]
    return [form for _, (_, form) in ranked]


def tokenize(phrase):
    phrase = phrase.lower().replace("’", "'")
    return [t for t in re.findall(r"[a-z]+(?:'[a-z]+)?", phrase)]


def build_bigrams(lexicon_lower):
    zipf = lambda w: wordfreq.zipf_frequency(w, "en", wordlist="large")
    bi = collections.defaultdict(collections.Counter)
    tri = collections.defaultdict(collections.Counter)
    start = collections.Counter()
    skipped = set()

    for line in read_lines(os.path.join(HERE, "phrases.txt")):
        weight = 1.0
        if "|" in line:
            line, w = line.rsplit("|", 1)
            weight = float(w)
        toks = tokenize(line)
        if not toks:
            continue
        bad = [t for t in toks if t not in lexicon_lower]
        if bad:
            skipped.update(bad)
        start[toks[0]] += weight
        for i in range(len(toks) - 1):
            a, b = toks[i], toks[i + 1]
            if a in lexicon_lower and b in lexicon_lower:
                # Earlier positions in a phrase are a little more reliable as cues.
                bi[a][b] += weight * 10.0
            if i + 2 < len(toks):
                c = toks[i + 2]
                if a in lexicon_lower and b in lexicon_lower and c in lexicon_lower:
                    tri[a + " " + b][c] += weight * 10.0

    for line in read_lines(os.path.join(HERE, "seed_bigrams.tsv")):
        prev, nexts = line.split("\t")
        for i, n in enumerate(nexts.split()):
            if prev in lexicon_lower and n in lexicon_lower:
                bi[prev][n] += 40.0 - i * 5.0

    def ranked(counter, k):
        # Phrase evidence first; unigram frequency breaks ties so "the" beats "thee".
        items = sorted(counter.items(), key=lambda kv: (-(kv[1] + zipf(kv[0]) * 0.15), kv[0]))
        return [w for w, _ in items[:k]]

    out = ["# Redline next-word table, generated by docs/vocab/build_vocab.py -- do not hand edit.",
           "# key<TAB>next words best first. key: word | 'w1 w2' (trigram) | ^ (sentence start)"]
    out.append("^\t" + " ".join(ranked(start, 10)))
    for k in sorted(bi):
        out.append(k + "\t" + " ".join(ranked(bi[k], 8)))
    for k in sorted(tri):
        out.append(k + "\t" + " ".join(ranked(tri[k], 5)))
    return out, len(bi), len(tri), skipped


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--size", type=int, default=75000)
    args = ap.parse_args()

    words = build_words(args.size)
    with open(os.path.join(RAW, "words.txt"), "w", encoding="utf-8") as f:
        f.write("\n".join(words) + "\n")
    lexicon_lower = {w.lower() for w in words}

    lines, nbi, ntri, skipped = build_bigrams(lexicon_lower)
    with open(os.path.join(RAW, "bigrams.txt"), "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")

    _, _, block_lines = load_blocklist()
    with open(os.path.join(RAW, "blocked_builtin.txt"), "w", encoding="utf-8") as f:
        f.write("# Generated from docs/vocab/blocked_builtin.txt -- edit that file, then rerun.\n")
        f.write("\n".join(block_lines) + "\n")

    print("words.txt   %d words, %d bytes" % (len(words), os.path.getsize(os.path.join(RAW, "words.txt"))))
    print("bigrams.txt %d bigram keys, %d trigram keys, %d bytes"
          % (nbi, ntri, os.path.getsize(os.path.join(RAW, "bigrams.txt"))))
    if skipped:
        print("phrase tokens not in lexicon (pairs skipped): " + " ".join(sorted(skipped)))


if __name__ == "__main__":
    main()
