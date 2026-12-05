package dev.redline.keyboard;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Zero-dependency, cryptographically hardened secret utilities for Redline Keyboard.
 * Engineered to eliminate timing attacks, credential predictability, and secret leakage.
 *
 * CLASSIFICATION: DEFENSIVE
 * Legal Scope: G=1 authorized client-side credential generation & memory hygiene.
 */
public final class RedlineSecretTools {

    private static final SecureRandom RNG = new SecureRandom();
    private static final double LOG2 = Math.log(2.0);

    private static final String UPPER = "ABCDEFGHJKLMNPQRSTUVWXYZ"; // Excludes easily confused chars (I, O)
    private static final String LOWER = "abcdefghijkmnopqrstuvwxyz"; // Excludes l
    private static final String DIGITS = "23456789";                // Excludes 0, 1
    private static final String SYMBOLS = "!@#$%^&*()-_=+[]{}?";
    private static final String ALL_CHARS = UPPER + LOWER + DIGITS + SYMBOLS;

    private static final char[] HEX = "0123456789abcdef".toCharArray();
    private static final char[] BASE62 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz".toCharArray();
    private static final char[] BASE64URL = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_".toCharArray();

    // Immutable, thread-safe UTC ISO-8601 formatter (API 26+)
    private static final DateTimeFormatter ISO_UTC = DateTimeFormatter.ISO_INSTANT;

    // 1,040 distinct clean words (alphabetically ordered, sampled without replacement):
    // 4 words -> log2(1040*1039*1038*1037) = 40.08 bits; 6 words -> 60.11 bits.
    private static final String[] PASSPHRASE_WORDS = {
        // A (64)
        "abacus", "abbey", "acorn", "active", "actor", "adapt", "adder", "adept",
        "admin", "admit", "adobe", "adopt", "aegis", "aerial", "affix", "agate",
        "agent", "agile", "agree", "ahead", "aider", "aisle", "alarm", "album",
        "alder", "alert", "algae", "alias", "alibi", "align", "alloy", "almond",
        "aloha", "alpha", "alpine", "altar", "alter", "amber", "amble", "amend",
        "amity", "ample", "amulet", "anchor", "angel", "angle", "angst", "anime",
        "ankle", "annex", "anode", "antic", "anvil", "aorta", "apex", "aphid",
        "apple", "apply", "apron", "arbor", "arcane", "archer", "ardor", "arena",
        // B (64)
        "bacon", "badge", "badger", "bagel", "baker", "balm", "bamboo", "banjo",
        "banner", "banyan", "barber", "barge", "barley", "barn", "baron", "barrel",
        "basalt", "basin", "basket", "bastion", "batch", "baton", "bayou", "beacon",
        "beagle", "beaker", "beaver", "began", "beige", "belfry", "beluga", "bench",
        "beret", "berry", "berth", "beryl", "bevel", "bison", "blade", "blanch",
        "blank", "blast", "blaze", "bleak", "blend", "bless", "blimp", "blink",
        "bliss", "blitz", "block", "blond", "bloom", "bluff", "blunt", "blurb",
        "blush", "board", "boast", "bobcat", "bodice", "boiler", "bolero", "bonfire",
        // C (80)
        "cabin", "cable", "cacao", "cache", "cactus", "cadet", "cadre", "cairn",
        "calico", "calyx", "camel", "cameo", "camera", "campus", "canal", "canary",
        "cancel", "candid", "candle", "candy", "canine", "canker", "cannon", "canoe",
        "canon", "canopy", "canto", "canvas", "canyon", "caper", "capon", "carat",
        "carbon", "carboy", "cardio", "cargo", "carob", "carol", "carpet", "carrot",
        "cartel", "carton", "carve", "cashew", "casing", "casino", "casket", "castle",
        "casual", "catnip", "cattle", "causal", "cavern", "caviar", "cedar", "celery",
        "cellar", "cement", "censer", "census", "center", "cereal", "chafe", "chaff",
        "chain", "chair", "chalet", "chalk", "champ", "chance", "chant", "chaos",
        "chapel", "charm", "chart", "chasm", "chateau", "check", "cheek", "cipher",
        // D (56)
        "dabble", "dacha", "dactyl", "dagger", "dahlia", "daily", "dainty", "dairy",
        "daisy", "damask", "damson", "dance", "dander", "danger", "dangle", "dapper",
        "dapple", "daring", "darken", "darts", "datum", "daub", "daunt", "davit",
        "dawdle", "dazzle", "deacon", "dealer", "dealt", "debate", "debit", "debut",
        "decade", "decaf", "decal", "decay", "decent", "decide", "deck", "decode",
        "decoy", "decree", "deduce", "deed", "deepen", "deer", "defeat", "defect",
        "defend", "defer", "define", "deftly", "defuse", "degree", "deign", "deluge",
        // E (40)
        "eager", "eagle", "earful", "earl", "early", "earned", "earth", "earwax",
        "easel", "easter", "eatery", "eaves", "ebony", "echoes", "eclair", "eclipse",
        "eddy", "edible", "edict", "edify", "editor", "eel", "eerie", "efface",
        "effect", "effort", "eggnog", "egret", "eighth", "eighty", "either", "eject",
        "elapse", "elate", "elbow", "elder", "elect", "elegy", "ember", "enigma",
        // F (56)
        "fable", "fabric", "facade", "facet", "factor", "faded", "famed", "faint",
        "fairly", "fairy", "faith", "falcon", "fallen", "fallow", "falter", "family",
        "famine", "famous", "fanatic", "fancy", "fandom", "fanfare", "fang", "farad",
        "farce", "faring", "farmer", "farrow", "fascia", "fasten", "fatal", "father",
        "fathom", "fatten", "faucet", "fault", "fauna", "favor", "fawn", "fealty",
        "feast", "feat", "fedora", "feeble", "feeder", "feeler", "feign", "feint",
        "feline", "fell", "fellow", "felon", "felt", "femur", "fence", "fennel",
        // G (48)
        "gable", "gadfly", "gadget", "gaffer", "gaggle", "gaiety", "gainer", "gaiter",
        "galaxy", "galena", "galley", "gallon", "gallop", "galore", "gambit", "gamble",
        "gambol", "gamer", "gamin", "gamma", "gamut", "gander", "gang", "gantry",
        "garage", "garb", "garble", "garden", "gargle", "garish", "garlic", "garner",
        "garnet", "garret", "garter", "gasket", "gaslit", "gasp", "gastric", "gate",
        "gather", "gaucho", "gauge", "gaunt", "gauze", "gavel", "gazebo", "glacier",
        // H (48)
        "habit", "hackle", "haddock", "haggis", "haggle", "hail", "hairdo", "halite",
        "hall", "halma", "halo", "halter", "halve", "hamlet", "hammer", "hamper",
        "hamster", "handy", "hangar", "hanger", "hanker", "hansom", "happen", "happy",
        "harbor", "harden", "hardy", "harem", "hark", "harmony", "harm", "harper",
        "harrow", "harsh", "harvest", "hash", "hasp", "hassle", "hasten", "hasty",
        "hatch", "hatter", "haughty", "haunch", "haunt", "haven", "havoc", "horizon",
        // I (32)
        "ibex", "ibis", "icebox", "icecap", "iceman", "icicle", "icing", "iconic",
        "ideal", "ideate", "idiom", "idle", "idler", "idyll", "igloo", "ignite",
        "ignore", "iguana", "ileum", "iliac", "image", "imago", "imbibe", "imbue",
        "immune", "impact", "impair", "impala", "impart", "impede", "impel", "inferno",
        // J (16)
        "jabber", "jackal", "jacket", "jaded", "jagged", "jaguar", "jailer", "jalopy",
        "jamb", "jangle", "jargon", "jasper", "jaunt", "jaunty", "javel", "jester",
        // K (16)
        "kabob", "kaftan", "kaiser", "kalmia", "kaolin", "kapok", "kappa", "karate",
        "karma", "kayak", "kebab", "keel", "keenly", "keeper", "kelpie", "kinetic",
        // L (48)
        "label", "lacquer", "labile", "labor", "lace", "lacer", "lackey", "lacuna",
        "ladder", "laden", "lading", "ladle", "lager", "lagoon", "laird", "lake",
        "lambda", "lamina", "lamp", "lance", "lancet", "landed", "lander", "lane",
        "languid", "lanky", "lanolin", "lantern", "lapel", "lapin", "lapis", "lapse",
        "larch", "larder", "large", "largo", "lariat", "lark", "larva", "larynx",
        "laser", "lash", "lasso", "lastly", "latch", "latent", "later", "lather",
        // M (56)
        "macaw", "mace", "macho", "macro", "madam", "madcap", "madden", "madder",
        "madly", "madman", "madras", "maenad", "maestro", "mafia", "magenta", "maggot",
        "magic", "magma", "magnet", "magnum", "magpie", "mahout", "maiden", "mailer",
        "maim", "mainly", "maize", "major", "maker", "makeup", "malady", "malice",
        "malign", "mall", "mallard", "mallet", "mallow", "malt", "mamba", "mambo",
        "mammal", "mammon", "manage", "manatee", "mandala", "mane", "manger", "mangle",
        "mango", "maniac", "manic", "manila", "manor", "mantle", "matrix", "monolith",
        // N (32)
        "nabob", "nacho", "nacre", "nadir", "naiad", "nailer", "naive", "naked",
        "namely", "namer", "nanny", "napalm", "nape", "napery", "napkin", "narwhal",
        "nasal", "natal", "nation", "native", "natural", "nature", "naught", "nautical",
        "naval", "navel", "navy", "near", "nearly", "neatly", "nebula", "nectar",
        // O (32)
        "oaken", "oakum", "oared", "oasis", "oaten", "oath", "oatmeal", "obelisk",
        "obese", "obey", "object", "oblate", "oblige", "oblong", "oboe", "obolus",
        "obsess", "obsidian", "obtain", "obtuse", "obvert", "occult", "occupy", "occur",
        "ocean", "ocelot", "octal", "ochre", "octave", "octavo", "octet", "ocular",
        // P (72)
        "pacer", "pachy", "pacify", "pack", "packet", "pact", "paddle", "paddock",
        "paddy", "padlock", "padre", "paean", "pagan", "pageant", "pager", "pagoda",
        "paid", "pail", "pain", "paint", "paired", "pajama", "palace", "palate",
        "palaver", "pale", "paler", "palet", "paling", "pallid", "pallor", "palmar",
        "palmy", "palp", "palsy", "palter", "paltry", "pampa", "pamper", "panama",
        "panda", "pander", "panel", "pang", "panic", "panier", "panner", "pannier",
        "pano", "pansy", "pantry", "panzer", "papacy", "papal", "papaw", "papaya",
        "paper", "papery", "paprika", "pappy", "papule", "parade", "parcel", "parch",
        "pardon", "parent", "pariah", "parish", "parka", "parlay", "phantom", "pulsar",
        // Q (8)
        "quack", "quaff", "quail", "quaint", "quake", "qualm", "quantum", "quartz",
        // R (56)
        "rabbi", "rabbit", "rabble", "rabid", "rabies", "raccoon", "racer", "racial",
        "rack", "racket", "radiant", "racy", "radar", "radial", "radian", "radio",
        "radish", "radium", "radius", "radon", "raffia", "raffle", "raft", "rafter",
        "ragbag", "raged", "ragged", "raging", "raglan", "ragman", "ragout", "ragtag",
        "raider", "rail", "railer", "raiment", "rain", "rainy", "raise", "raisin",
        "rajah", "rake", "rakish", "rally", "ramble", "ramen", "ramify", "ramjet",
        "rammer", "ramose", "ramp", "rampage", "ramrod", "ranch", "rancid", "redline",
        // S (88)
        "saber", "sable", "sabot", "sabra", "sabre", "sac", "sachem", "sachet",
        "sack", "sacral", "sacred", "sacrum", "sadden", "saddle", "sadhu", "saddler",
        "sadly", "safari", "safe", "safely", "safety", "saffron", "saga", "sagely",
        "sagger", "sago", "saguaro", "sahib", "sail", "sailor", "saint", "saith",
        "sake", "salaam", "salad", "salami", "salary", "saline", "saliva", "sallow",
        "sally", "salmon", "salon", "saloon", "salsa", "salt", "salted", "salter",
        "salty", "salute", "salve", "salver", "salvo", "samba", "sambar", "sambuk",
        "same", "samite", "samosa", "sampan", "sample", "sanctum", "sand", "sandal",
        "sander", "sandy", "sane", "sanely", "sang", "sanger", "sanity", "sank",
        "sanny", "santa", "sapid", "sapling", "sapor", "sapper", "sappy", "saran",
        "sarape", "sard", "saree", "sari", "sentinel", "shadow", "solaris", "specter",
        // T (56)
        "tabard", "tabby", "table", "tablet", "taboo", "tabor", "tabula", "tacit",
        "tack", "tacker", "tackle", "tacky", "taco", "tact", "tactic", "tael",
        "taffy", "taiga", "tail", "tailor", "taint", "taken", "taker", "takin",
        "talc", "talcum", "tale", "talent", "taler", "talk", "talker", "talkie",
        "talky", "tall", "taller", "tallow", "tally", "talmud", "talon", "talus",
        "tamale", "tamar", "tame", "tamely", "tamer", "tamp", "tamper", "tandem",
        "tang", "tangle", "tango", "tangy", "tank", "taper", "tempest", "titan",
        // U (16)
        "udder", "ukase", "ulcer", "ulna", "ulster", "ultima", "ultra", "umbel",
        "umber", "umbra", "umiak", "umlaut", "umpire", "unable", "unarm", "unban",
        // V (24)
        "vacant", "vacate", "vacuum", "vagary", "vague", "vain", "vainly", "valance",
        "vale", "valet", "valid", "valise", "valkyrie", "valley", "valor", "valiant",
        "valse", "value", "valued", "valve", "vamp", "vandal", "vector", "vortex",
        // W (24)
        "wabble", "wacky", "wadder", "waddle", "wade", "wader", "wadge", "wadian",
        "wafer", "waffle", "waft", "wafter", "wager", "wages", "waggle", "waggon",
        "wagon", "waif", "wail", "wailer", "wain", "waist", "wait", "waiter",
        // X/Y/Z (8)
        "xenon", "xylem", "yacht", "yarrow", "yellow", "yonder", "zenith", "zephyr"
    };

    private static final double PASSPHRASE_BITS_PER_WORD = Math.log(PASSPHRASE_WORDS.length) / LOG2;

    private RedlineSecretTools() {}

    /**
     * Generates an enterprise-grade password meeting NIST SP 800-63B guidelines.
     * Guarantees at least 1 uppercase, 1 lowercase, 1 digit, and 1 symbol.
     * Length is clamped to [12, 64]. Temporary buffers are wiped in {@code finally}.
     */
    public static String generatePassword(int length) {
        int len = Math.max(12, Math.min(64, length));
        char[] out = new char[len];
        try {
            // Guaranteed distribution in first 4 positions
            out[0] = UPPER.charAt(RNG.nextInt(UPPER.length()));
            out[1] = LOWER.charAt(RNG.nextInt(LOWER.length()));
            out[2] = DIGITS.charAt(RNG.nextInt(DIGITS.length()));
            out[3] = SYMBOLS.charAt(RNG.nextInt(SYMBOLS.length()));

            // Fill remaining positions uniformly from all character classes
            for (int i = 4; i < len; i++) {
                out[i] = ALL_CHARS.charAt(RNG.nextInt(ALL_CHARS.length()));
            }

            // Fisher-Yates cryptographically uniform shuffle
            for (int i = len - 1; i > 0; i--) {
                int j = RNG.nextInt(i + 1);
                char tmp = out[i];
                out[i] = out[j];
                out[j] = tmp;
            }

            return new String(out);
        } finally {
            wipe(out);
        }
    }

    /**
     * Generates a high-entropy Diceware-style passphrase sampled WITHOUT replacement
     * from 1,040 distinct words (>=40 bits at 4 words, >=60 bits at 6 words).
     * Word count is clamped to [3, 6].
     */
    public static String generatePassphrase(int wordCount) {
        int count = Math.max(3, Math.min(6, wordCount));
        int poolLen = PASSPHRASE_WORDS.length;
        int[] picked = new int[count];
        char[] out = null;
        try {
            int totalChars = count - 1; // hyphens
            for (int i = 0; i < count; i++) {
                int idx;
                while (true) {
                    idx = RNG.nextInt(poolLen);
                    boolean dup = false;
                    for (int j = 0; j < i; j++) {
                        if (picked[j] == idx) {
                            dup = true;
                            break;
                        }
                    }
                    if (!dup) break;
                }
                picked[i] = idx;
                totalChars += PASSPHRASE_WORDS[idx].length();
            }

            out = new char[totalChars];
            int pos = 0;
            for (int i = 0; i < count; i++) {
                if (i > 0) out[pos++] = '-';
                String w = PASSPHRASE_WORDS[picked[i]];
                w.getChars(0, w.length(), out, pos);
                pos += w.length();
            }
            return new String(out);
        } finally {
            Arrays.fill(picked, 0);
            wipe(out);
        }
    }

    /**
     * Generates a structured API token with prefix (e.g., "rl_live_...").
     * 33 Base62 characters provide 196.49 bits (> 192 bits) of cryptographic entropy.
     */
    public static String generateApiKey(String prefix) {
        String p = (prefix == null || prefix.isEmpty()) ? "rl_live_" : prefix;
        int prefixLen = p.length();
        char[] buf = new char[prefixLen + 33];
        try {
            p.getChars(0, prefixLen, buf, 0);
            for (int i = 0; i < 33; i++) {
                buf[prefixLen + i] = BASE62[RNG.nextInt(BASE62.length)];
            }
            return new String(buf);
        } finally {
            wipe(buf);
        }
    }

    /**
     * Generates an RFC 4122 version 4 UUID using {@link SecureRandom} (122 bits of entropy).
     */
    public static String generateUuidV4() {
        byte[] buf = new byte[16];
        char[] out = new char[36];
        try {
            RNG.nextBytes(buf);
            buf[6] = (byte) ((buf[6] & 0x0F) | 0x40); // Version 4
            buf[8] = (byte) ((buf[8] & 0x3F) | 0x80); // RFC 4122 variant 1

            int o = 0;
            for (int i = 0; i < 16; i++) {
                if (i == 4 || i == 6 || i == 8 || i == 10) {
                    out[o++] = '-';
                }
                int v = buf[i] & 0xFF;
                out[o++] = HEX[v >>> 4];
                out[o++] = HEX[v & 0x0F];
            }
            return new String(out);
        } finally {
            wipe(buf);
            wipe(out);
        }
    }

    /**
     * Generates an RFC 4648 URL-safe Base64 token without padding for {@code bytes} random bytes.
     * Byte count is clamped to [4, 64].
     */
    public static String generateBase64UrlToken(int bytes) {
        int count = Math.max(4, Math.min(64, bytes));
        byte[] buf = new byte[count];
        char[] out = new char[(count * 4 + 2) / 3];
        try {
            RNG.nextBytes(buf);
            int i = 0;
            int o = 0;
            while (i + 3 <= count) {
                int v = ((buf[i] & 0xFF) << 16)
                        | ((buf[i + 1] & 0xFF) << 8)
                        | (buf[i + 2] & 0xFF);
                out[o++] = BASE64URL[(v >>> 18) & 0x3F];
                out[o++] = BASE64URL[(v >>> 12) & 0x3F];
                out[o++] = BASE64URL[(v >>> 6) & 0x3F];
                out[o++] = BASE64URL[v & 0x3F];
                i += 3;
            }
            int rem = count - i;
            if (rem == 1) {
                int v = buf[i] & 0xFF;
                out[o++] = BASE64URL[v >>> 2];
                out[o++] = BASE64URL[(v & 0x03) << 4];
            } else if (rem == 2) {
                int v = ((buf[i] & 0xFF) << 8) | (buf[i + 1] & 0xFF);
                out[o++] = BASE64URL[v >>> 10];
                out[o++] = BASE64URL[(v >>> 4) & 0x3F];
                out[o++] = BASE64URL[(v & 0x0F) << 2];
            }
            return new String(out, 0, o);
        } finally {
            wipe(buf);
            wipe(out);
        }
    }

    /**
     * Returns an ISO-8601 UTC timestamp truncated to whole seconds (e.g., {@code 2026-12-05T12:52:34Z}).
     * Thread-safe and zero-SimpleDateFormat allocation via {@link DateTimeFormatter#ISO_INSTANT}.
     */
    public static String timestamp() {
        return ISO_UTC.format(Instant.now().truncatedTo(ChronoUnit.SECONDS));
    }

    /**
     * Returns a lowercase hexadecimal string of {@code bytes} cryptographically random bytes.
     * Byte count is clamped to [4, 64].
     */
    public static String hexToken(int bytes) {
        int count = Math.max(4, Math.min(64, bytes));
        byte[] buf = new byte[count];
        char[] out = new char[count * 2];
        try {
            RNG.nextBytes(buf);
            for (int i = 0; i < count; i++) {
                int v = buf[i] & 0xFF;
                out[i * 2] = HEX[v >>> 4];
                out[i * 2 + 1] = HEX[v & 0x0F];
            }
            return new String(out);
        } finally {
            wipe(buf);
            wipe(out);
        }
    }

    /** Zeroizes a sensitive character buffer in place. */
    public static void wipe(char[] buf) {
        if (buf != null) {
            Arrays.fill(buf, '\0');
        }
    }

    /** Zeroizes a sensitive byte buffer in place. */
    public static void wipe(byte[] buf) {
        if (buf != null) {
            Arrays.fill(buf, (byte) 0);
        }
    }

    /**
     * Constant-time byte comparison to prevent side-channel timing attacks.
     * Essential defense against verification or MAC timing leaks.
     */
    public static boolean constantTimeEquals(byte[] a, byte[] b) {
        if (a == null || b == null) return a == b;
        if (a.length != b.length) return false;

        int result = 0;
        for (int i = 0; i < a.length; i++) {
            result |= a[i] ^ b[i];
        }
        return result == 0;
    }

    /**
     * Code-point-aware hybrid Shannon + repetition-penalized entropy estimator (in bits).
     * Recognizes word-based passphrases, periodic repeats, character runs, and astral Unicode.
     */
    public static double estimateEntropyBits(CharSequence secret) {
        if (secret == null || secret.length() == 0) return 0.0;

        int charLen = secret.length();
        int totalCp = Character.codePointCount(secret, 0, charLen);
        if (totalCp <= 0) return 0.0;

        // Detect hyphen/space/underscore-separated lowercase alphabetic passphrases
        Double passphraseBits = tryEstimateWordPassphrase(secret);
        if (passphraseBits != null) {
            return passphraseBits;
        }

        int[] cps = new int[totalCp];
        try {
            Map<Integer, Integer> freq = new HashMap<>();
            boolean hasUpper = false;
            boolean hasLower = false;
            boolean hasDigit = false;
            boolean hasAsciiSym = false;
            boolean hasNonAscii = false;

            int idx = 0;
            for (int i = 0; i < charLen; ) {
                int cp = Character.codePointAt(secret, i);
                i += Character.charCount(cp);
                cps[idx++] = cp;

                Integer prev = freq.get(cp);
                freq.put(cp, prev == null ? 1 : prev + 1);

                if (cp >= 'A' && cp <= 'Z') {
                    hasUpper = true;
                } else if (cp >= 'a' && cp <= 'z') {
                    hasLower = true;
                } else if (cp >= '0' && cp <= '9') {
                    hasDigit = true;
                } else if (cp >= 0x20 && cp <= 0x7E) {
                    hasAsciiSym = true;
                } else {
                    hasNonAscii = true;
                }
            }

            int poolSize = 0;
            if (hasUpper) poolSize += 26;
            if (hasLower) poolSize += 26;
            if (hasDigit) poolSize += 10;
            if (hasAsciiSym) poolSize += 32;
            if (hasNonAscii) poolSize += 64;
            if (poolSize <= 1) return 0.0;

            double bitsPerPoolChar = Math.log(poolSize) / LOG2;
            if (totalCp == 1) {
                return bitsPerPoolChar;
            }

            // Empirical Shannon entropy per code point
            double shannonPerCp = 0.0;
            for (Integer count : freq.values()) {
                double p = (double) count / totalCp;
                shannonPerCp -= p * (Math.log(p) / LOG2);
            }

            // Transition-weighted effective length (penalizes identical runs & +/-1 sequences)
            double effectiveLen = 1.0;
            for (int i = 1; i < totalCp; i++) {
                int delta = cps[i] - cps[i - 1];
                if (delta == 0) {
                    effectiveLen += 0.15;
                } else if (delta == 1 || delta == -1) {
                    effectiveLen += 0.35;
                } else {
                    effectiveLen += 1.0;
                }
            }

            // Periodic repetition cap (e.g. "aA1!aA1!aA1!" has period 4)
            int period = detectSmallestPeriod(cps);
            if (period > 0 && period < totalCp) {
                double periodCap = period + 0.25 * (totalCp - period);
                if (effectiveLen > periodCap) {
                    effectiveLen = periodCap;
                }
            }

            double maxShannon = Math.log(totalCp) / LOG2;
            double normalizedShannon = maxShannon > 0.0 ? Math.min(1.0, shannonPerCp / maxShannon) : 0.0;
            double uniqueRatio = (double) freq.size() / totalCp;
            double diversityWeight = Math.min(1.0, normalizedShannon * (0.4 + 0.6 * uniqueRatio));

            return Math.max(0.0, effectiveLen * bitsPerPoolChar * diversityWeight);
        } finally {
            Arrays.fill(cps, 0);
        }
    }

    private static int detectSmallestPeriod(int[] cps) {
        int n = cps.length;
        int half = n / 2;
        for (int p = 1; p <= half; p++) {
            boolean matches = true;
            for (int i = p; i < n; i++) {
                if (cps[i] != cps[i % p]) {
                    matches = false;
                    break;
                }
            }
            if (matches) return p;
        }
        return 0;
    }

    /**
     * If {@code secret} is a delimiter-separated sequence of >=3 lowercase alphabetic words,
     * estimates entropy from distinct word count rather than raw character count.
     */
    private static Double tryEstimateWordPassphrase(CharSequence secret) {
        int len = secret.length();
        char delim = 0;
        int wordStart = 0;
        int wordCount = 0;
        Set<String> distinct = new HashSet<>();

        for (int i = 0; i <= len; i++) {
            boolean end = (i == len);
            char c = end ? 0 : secret.charAt(i);
            if (!end && (c == '-' || c == ' ' || c == '_')) {
                if (delim == 0) delim = c;
                else if (delim != c) return null;
                end = true;
            }
            if (end) {
                int wLen = i - wordStart;
                if (wLen < 2 || wLen > 16) return null;
                distinct.add(secret.subSequence(wordStart, i).toString());
                wordCount++;
                wordStart = i + 1;
            } else if (c < 'a' || c > 'z') {
                return null;
            }
        }
        if (delim == 0 || wordCount < 3) return null;
        int dupWords = wordCount - distinct.size();
        return distinct.size() * PASSPHRASE_BITS_PER_WORD + dupWords * 1.0;
    }
}
