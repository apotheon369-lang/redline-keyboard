package dev.redline.keyboard;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * AXIOM: offline text commands for the keyboard. Pure Java, no Android, no network.
 * Every command takes the source text (selection, or the current line / paragraph) and returns a
 * {@link Result}: replacement text, or only a banner message when the text should stay as it is.
 */
public final class AxiomEngine {

    private AxiomEngine() {}

    // Command ids (stable: saved nowhere, but the panel grid indexes them)
    public static final int CALC = 0;
    public static final int FORGE = 1;
    public static final int CONVERT = 2;
    public static final int CASE = 3;
    public static final int JSON = 4;
    public static final int B64 = 5;
    public static final int URL = 6;
    public static final int HASH = 7;
    public static final int SORT = 8;
    public static final int COUNT = 9;
    public static final int STATS = 10;
    public static final int TIME = 11;
    public static final int COUNT_COMMANDS = 12;

    /** Which part of the field a command reads when nothing is selected. */
    public static final int SCOPE_LINE = 0;
    public static final int SCOPE_PARAGRAPH = 1;
    public static final int SCOPE_NONE = 2;

    public static int scopeOf(int cmd) {
        switch (cmd) {
            case CALC: case CONVERT: case CASE: case B64: case URL: case HASH: return SCOPE_LINE;
            case TIME: return SCOPE_NONE;
            default: return SCOPE_PARAGRAPH;
        }
    }

    public static final class Result {
        public final String replacement; // null = leave text alone
        public final String banner;      // short status for the toolbar banner
        public final boolean append;     // true = insert after the source instead of replacing it

        Result(String replacement, String banner, boolean append) {
            this.replacement = replacement;
            this.banner = banner;
            this.append = append;
        }

        static Result replace(String text, String banner) { return new Result(text, banner, false); }
        static Result append(String text, String banner) { return new Result(text, banner, true); }
        static Result info(String banner) { return new Result(null, banner, false); }
    }

    public static Result run(int cmd, String src, int caseStep) {
        String s = src == null ? "" : src;
        try {
            switch (cmd) {
                case CALC: return calc(s);
                case FORGE: return Result.replace(forge(s), s.trim().isEmpty() ? "FORGE · template — fill it, tap again" : "FORGE · AXIOM prompt built");
                case CONVERT: return convert(s);
                case CASE: return changeCase(s, caseStep);
                case JSON: return json(s);
                case B64: return base64(s);
                case URL: return url(s);
                case HASH: return hash(s);
                case SORT: return sort(s);
                case COUNT: return count(s);
                case STATS: return stats(s);
                case TIME: return time();
                default: return Result.info("AXIOM · unknown command");
            }
        } catch (RuntimeException e) {
            String m = e.getMessage();
            return Result.info("AXIOM · " + (m == null || m.isEmpty() ? "can't parse that" : m));
        }
    }

    // =============================================================================== CALC

    /** "2+2*3" → appends " = 8"; "x = 3 sin(pi/2)" style text: evaluates the part after the last '='. */
    static Result calc(String line) {
        String t = line.trim();
        if (t.isEmpty()) throw new IllegalArgumentException("type an expression first");
        String expr = t;
        boolean endsWithEq = t.endsWith("=");
        if (endsWithEq) expr = t.substring(0, t.length() - 1);
        int eq = expr.lastIndexOf('=');
        if (eq >= 0) expr = expr.substring(eq + 1);
        double v = new Calc(expr).parse();
        String out = fmt(v);
        return Result.append(endsWithEq ? " " + out : " = " + out, "CALC · " + out);
    }

    static String fmt(double v) {
        if (Double.isNaN(v)) return "NaN";
        if (Double.isInfinite(v)) return v > 0 ? "∞" : "-∞";
        if (v == Math.rint(v) && Math.abs(v) < 1e15) return Long.toString((long) v);
        String s = String.format(Locale.US, "%.10g", v);
        if (s.contains("e") || s.contains("E")) return s;
        s = s.contains(".") ? s.replaceAll("0+$", "").replaceAll("\\.$", "") : s;
        return s;
    }

    /** Recursive-descent calculator: + - * / % ^ (right assoc), unary ±, ( ), functions, pi/e/tau, k/M suffix-free. */
    static final class Calc {
        private final String s;
        private int i;

        Calc(String s) {
            this.s = s.replace('×', '*').replace('÷', '/').replace('−', '-').replace("**", "^").replace("π", "pi")
                    .replace("√", "sqrt").replace(",", "");
        }

        double parse() {
            double v = expr();
            ws();
            if (i < s.length()) throw new IllegalArgumentException("unexpected '" + s.charAt(i) + "'");
            return v;
        }

        private void ws() { while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++; }

        private boolean eat(char c) {
            ws();
            if (i < s.length() && s.charAt(i) == c) { i++; return true; }
            return false;
        }

        private double expr() {
            double v = term();
            while (true) {
                if (eat('+')) v += term();
                else if (eat('-')) v -= term();
                else return v;
            }
        }

        private double term() {
            double v = power();
            while (true) {
                ws();
                if (eat('*')) v *= power();
                else if (eat('/')) v /= power();
                else if (eat('%')) v %= power();
                else if (i < s.length() && (s.charAt(i) == '(' || Character.isLetter(s.charAt(i)))) v *= power(); // 2pi, 3(4)
                else return v;
            }
        }

        private double power() {
            double b = unary();
            if (eat('^')) return Math.pow(b, power());
            return b;
        }

        private double unary() {
            if (eat('-')) return -unary();
            if (eat('+')) return unary();
            double v = atom();
            while (eat('!')) v = factorial(v);
            return v;
        }

        private double atom() {
            ws();
            if (eat('(')) {
                double v = expr();
                if (!eat(')')) throw new IllegalArgumentException("missing ')'");
                return v;
            }
            int st = i;
            if (i < s.length() && (Character.isDigit(s.charAt(i)) || s.charAt(i) == '.')) {
                while (i < s.length() && (Character.isDigit(s.charAt(i)) || s.charAt(i) == '.')) i++;
                if (i < s.length() && (s.charAt(i) == 'e' || s.charAt(i) == 'E') && i + 1 < s.length()
                        && (Character.isDigit(s.charAt(i + 1)) || ((s.charAt(i + 1) == '-' || s.charAt(i + 1) == '+')
                        && i + 2 < s.length() && Character.isDigit(s.charAt(i + 2))))) {
                    i += 2;
                    while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
                }
                return Double.parseDouble(s.substring(st, i));
            }
            if (i < s.length() && Character.isLetter(s.charAt(i))) {
                while (i < s.length() && (Character.isLetterOrDigit(s.charAt(i)) || s.charAt(i) == '_')) i++;
                String name = s.substring(st, i).toLowerCase(Locale.ROOT);
                switch (name) {
                    case "pi": return Math.PI;
                    case "e": return Math.E;
                    case "tau": return Math.PI * 2;
                    case "phi": return (1 + Math.sqrt(5)) / 2;
                    default: break;
                }
                if (!eat('(')) throw new IllegalArgumentException("unknown '" + name + "'");
                List<Double> args = new ArrayList<>();
                if (!eat(')')) {
                    do { args.add(expr()); } while (eat(';') || eat(','));
                    if (!eat(')')) throw new IllegalArgumentException("missing ')'");
                }
                return fn(name, args);
            }
            throw new IllegalArgumentException(i < s.length() ? "unexpected '" + s.charAt(i) + "'" : "incomplete");
        }

        private static double fn(String n, List<Double> a) {
            double x = a.isEmpty() ? Double.NaN : a.get(0);
            switch (n) {
                case "sin": return Math.sin(x);
                case "cos": return Math.cos(x);
                case "tan": return Math.tan(x);
                case "asin": return Math.asin(x);
                case "acos": return Math.acos(x);
                case "atan": return a.size() > 1 ? Math.atan2(x, a.get(1)) : Math.atan(x);
                case "sind": return Math.sin(Math.toRadians(x));
                case "cosd": return Math.cos(Math.toRadians(x));
                case "tand": return Math.tan(Math.toRadians(x));
                case "rad": return Math.toRadians(x);
                case "deg": return Math.toDegrees(x);
                case "sqrt": return Math.sqrt(x);
                case "cbrt": return Math.cbrt(x);
                case "ln": return Math.log(x);
                case "log": return a.size() > 1 ? Math.log(x) / Math.log(a.get(1)) : Math.log10(x);
                case "log2": return Math.log(x) / Math.log(2);
                case "exp": return Math.exp(x);
                case "abs": return Math.abs(x);
                case "floor": return Math.floor(x);
                case "ceil": return Math.ceil(x);
                case "round": return Math.rint(x);
                case "sign": return Math.signum(x);
                case "min": { double m = Double.POSITIVE_INFINITY; for (double d : a) m = Math.min(m, d); return m; }
                case "max": { double m = Double.NEGATIVE_INFINITY; for (double d : a) m = Math.max(m, d); return m; }
                case "sum": { double m = 0; for (double d : a) m += d; return m; }
                case "avg": case "mean": { double m = 0; for (double d : a) m += d; return a.isEmpty() ? Double.NaN : m / a.size(); }
                case "hyp": case "hypot": return Math.hypot(x, a.size() > 1 ? a.get(1) : 0);
                case "fact": return factorial(x);
                case "ncr": return choose(x, a.size() > 1 ? a.get(1) : 0);
                case "pct": return a.size() > 1 ? x / 100.0 * a.get(1) : x / 100.0;
                default: throw new IllegalArgumentException("unknown function " + n);
            }
        }

        static double factorial(double v) {
            if (v < 0 || v != Math.rint(v)) throw new IllegalArgumentException("factorial needs n ≥ 0");
            if (v > 170) return Double.POSITIVE_INFINITY;
            double r = 1;
            for (int k = 2; k <= (int) v; k++) r *= k;
            return r;
        }

        static double choose(double n, double k) {
            if (k < 0 || k > n) return 0;
            double r = 1;
            for (int j = 1; j <= (int) k; j++) r = r * (n - k + j) / j;
            return Math.rint(r);
        }
    }

    // =============================================================================== CONVERT

    private static final Pattern CONV = Pattern.compile(
            "(-?[0-9]*\\.?[0-9]+)\\s*([a-zA-Z°/²]+)\\s+(?:to|in|as|->|→)\\s+([a-zA-Z°/²]+)\\s*$");

    /** Unit → [dimension, factor to base]. Temperature is handled apart. */
    private static final Map<String, double[]> UNITS = new LinkedHashMap<>();

    private static void u(int dim, double f, String... names) {
        for (String n : names) UNITS.put(n, new double[] {dim, f});
    }

    static {
        // 0 length (m)
        u(0, 1e-3, "mm"); u(0, 1e-2, "cm"); u(0, 1, "m", "meter", "meters", "metre", "metres");
        u(0, 1000, "km", "kms"); u(0, 0.0254, "in", "inch", "inches"); u(0, 0.3048, "ft", "foot", "feet");
        u(0, 0.9144, "yd", "yard", "yards"); u(0, 1609.344, "mi", "mile", "miles"); u(0, 1852, "nmi");
        // 1 mass (kg)
        u(1, 1e-6, "mg"); u(1, 1e-3, "g", "gram", "grams"); u(1, 1, "kg", "kilo", "kilos");
        u(1, 0.45359237, "lb", "lbs", "pound", "pounds"); u(1, 0.028349523125, "oz", "ounce", "ounces");
        u(1, 6.35029318, "st", "stone"); u(1, 1000, "t", "tonne", "tonnes");
        // 2 data (bytes)
        u(2, 0.125, "bit", "bits"); u(2, 1, "b", "byte", "bytes"); u(2, 1e3, "kb"); u(2, 1e6, "mb");
        u(2, 1e9, "gb"); u(2, 1e12, "tb"); u(2, 1024, "kib"); u(2, 1048576, "mib"); u(2, 1073741824, "gib");
        u(2, 1099511627776.0, "tib");
        // 3 time (s)
        u(3, 1e-3, "ms"); u(3, 1, "s", "sec", "secs", "second", "seconds"); u(3, 60, "min", "mins", "minute", "minutes");
        u(3, 3600, "h", "hr", "hrs", "hour", "hours"); u(3, 86400, "d", "day", "days"); u(3, 604800, "wk", "week", "weeks");
        u(3, 31557600, "yr", "year", "years");
        // 4 speed (m/s)
        u(4, 1, "m/s", "mps"); u(4, 1000.0 / 3600, "km/h", "kmh", "kph"); u(4, 0.44704, "mph");
        u(4, 0.514444, "kn", "knot", "knots");
        // 5 volume (L)
        u(5, 1e-3, "ml"); u(5, 1, "l", "liter", "liters", "litre", "litres"); u(5, 3.785411784, "gal", "gallon", "gallons");
        u(5, 0.946352946, "qt", "quart", "quarts"); u(5, 0.473176473, "pt", "pint", "pints");
        u(5, 0.2365882365, "cup", "cups"); u(5, 0.0295735295625, "floz");
        u(5, 0.01478676478125, "tbsp"); u(5, 0.00492892159375, "tsp");
        // 6 area (m²)
        u(6, 1, "m2", "m²", "sqm"); u(6, 1e6, "km2", "km²"); u(6, 0.09290304, "ft2", "ft²", "sqft");
        u(6, 4046.8564224, "acre", "acres"); u(6, 10000, "ha", "hectare", "hectares");
        // 7 energy (J)
        u(7, 1, "j", "joule", "joules"); u(7, 1000, "kj"); u(7, 4.184, "cal"); u(7, 4184, "kcal");
        u(7, 3600000, "kwh"); u(7, 3600, "wh");
    }

    static Result convert(String line) {
        Matcher m = CONV.matcher(line.trim());
        if (!m.find()) throw new IllegalArgumentException("write it like: 5 km to mi");
        double v = Double.parseDouble(m.group(1));
        String from = m.group(2).toLowerCase(Locale.ROOT).replace("°", "");
        String to = m.group(3).toLowerCase(Locale.ROOT).replace("°", "");
        double out;
        if (isTemp(from) && isTemp(to)) {
            double c = toCelsius(v, from);
            out = fromCelsius(c, to);
        } else {
            double[] a = UNITS.get(from), b = UNITS.get(to);
            if (a == null) throw new IllegalArgumentException("unknown unit " + from);
            if (b == null) throw new IllegalArgumentException("unknown unit " + to);
            if (a[0] != b[0]) throw new IllegalArgumentException(from + " and " + to + " don't mix");
            out = v * a[1] / b[1];
        }
        String r = fmt(Math.abs(out) >= 1e-4 ? Math.round(out * 1e6) / 1e6 : out) + " " + m.group(3);
        return Result.append(" = " + r, "CONVERT · " + r);
    }

    private static boolean isTemp(String u) {
        return u.equals("c") || u.equals("f") || u.equals("k") || u.equals("celsius") || u.equals("fahrenheit")
                || u.equals("kelvin");
    }

    private static double toCelsius(double v, String u) {
        char c = u.charAt(0);
        return c == 'f' ? (v - 32) * 5 / 9 : c == 'k' ? v - 273.15 : v;
    }

    private static double fromCelsius(double c, String u) {
        char k = u.charAt(0);
        return k == 'f' ? c * 9 / 5 + 32 : k == 'k' ? c + 273.15 : c;
    }

    // =============================================================================== TEXT

    public static final String[] CASE_NAMES = {"UPPER", "lower", "Title", "camelCase", "snake_case", "kebab-case", "Sentence"};

    static Result changeCase(String s, int step) {
        if (s.trim().isEmpty()) throw new IllegalArgumentException("nothing to recase");
        int k = Math.floorMod(step, CASE_NAMES.length);
        String out;
        switch (k) {
            case 0: out = s.toUpperCase(Locale.ROOT); break;
            case 1: out = s.toLowerCase(Locale.ROOT); break;
            case 2: out = title(s); break;
            case 3: out = joinWords(s, "", true); break;
            case 4: out = joinWords(s, "_", false); break;
            case 5: out = joinWords(s, "-", false); break;
            default: {
                String l = s.toLowerCase(Locale.ROOT);
                int i = 0;
                while (i < l.length() && !Character.isLetter(l.charAt(i))) i++;
                out = i < l.length() ? l.substring(0, i) + Character.toUpperCase(l.charAt(i)) + l.substring(i + 1) : l;
            }
        }
        return Result.replace(out, "CASE · " + CASE_NAMES[k]);
    }

    private static String title(String s) {
        StringBuilder b = new StringBuilder(s.length());
        boolean start = true;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isLetter(c)) {
                b.append(start ? Character.toUpperCase(c) : Character.toLowerCase(c));
                start = false;
            } else {
                b.append(c);
                start = Character.isWhitespace(c) || c == '-' || c == '_' || c == '/';
            }
        }
        return b.toString();
    }

    private static String joinWords(String s, String sep, boolean camel) {
        // split on spaces, separators and camel humps
        String spaced = s.replaceAll("([a-z0-9])([A-Z])", "$1 $2").replaceAll("[^A-Za-z0-9]+", " ").trim();
        if (spaced.isEmpty()) return s;
        String[] w = spaced.split(" ");
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < w.length; i++) {
            String x = w[i].toLowerCase(Locale.ROOT);
            if (camel) {
                b.append(i == 0 ? x : Character.toUpperCase(x.charAt(0)) + x.substring(1));
            } else {
                if (i > 0) b.append(sep);
                b.append(x);
            }
        }
        return b.toString();
    }

    static Result json(String s) {
        String t = s.trim();
        if (t.isEmpty()) throw new IllegalArgumentException("no JSON here");
        boolean pretty = t.indexOf('\n') < 0;
        Object v = new Json(t).parse();
        StringBuilder b = new StringBuilder();
        Json.write(v, b, pretty ? 0 : -1);
        return Result.replace(b.toString(), pretty ? "JSON · pretty" : "JSON · minified");
    }

    static Result base64(String s) {
        String t = s.trim();
        if (t.isEmpty()) throw new IllegalArgumentException("nothing to encode");
        if (t.matches("[A-Za-z0-9+/_-]+={0,2}") && t.length() % 4 == 0 && t.length() >= 4) {
            try {
                boolean urlSafe = t.indexOf('-') >= 0 || t.indexOf('_') >= 0;
                byte[] d = (urlSafe ? java.util.Base64.getUrlDecoder() : java.util.Base64.getDecoder()).decode(t);
                String out = new String(d, StandardCharsets.UTF_8);
                if (printable(out)) return Result.replace(out, "B64 · decoded");
            } catch (IllegalArgumentException ignored) {
                // not base64 after all → encode
            }
        }
        return Result.replace(java.util.Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8)),
                "B64 · encoded");
    }

    private static boolean printable(String s) {
        int bad = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '�' || (c < 0x20 && c != '\n' && c != '\r' && c != '\t')) bad++;
        }
        return !s.isEmpty() && bad == 0;
    }

    static Result url(String s) {
        if (s.trim().isEmpty()) throw new IllegalArgumentException("nothing to encode");
        try {
            if (s.matches(".*%[0-9A-Fa-f]{2}.*")) {
                return Result.replace(java.net.URLDecoder.decode(s, "UTF-8"), "URL · decoded");
            }
            return Result.replace(java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20"), "URL · encoded");
        } catch (java.io.UnsupportedEncodingException | IllegalArgumentException e) {
            throw new IllegalArgumentException("bad % escape");
        }
    }

    static Result hash(String s) {
        if (s.isEmpty()) throw new IllegalArgumentException("nothing to hash");
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder b = new StringBuilder(64);
            for (byte x : d) b.append(String.format(Locale.US, "%02x", x));
            return Result.append("\nsha256: " + b, "HASH · SHA-256 appended");
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalArgumentException("no SHA-256");
        }
    }

    static Result sort(String s) {
        String[] lines = s.split("\n", -1);
        if (lines.length < 2) {
            // a single line: sort comma or space separated items
            String sep = s.contains(",") ? "," : " ";
            List<String> items = new ArrayList<>();
            for (String x : s.split(sep.equals(",") ? "," : "\\s+")) if (!x.trim().isEmpty()) items.add(x.trim());
            List<String> uniq = new ArrayList<>(new LinkedHashSet<>(items));
            Collections.sort(uniq, String.CASE_INSENSITIVE_ORDER);
            return Result.replace(String.join(sep.equals(",") ? ", " : " ", uniq),
                    "SORT · " + uniq.size() + " items" + (uniq.size() < items.size() ? ", dupes cut" : ""));
        }
        List<String> keep = new ArrayList<>();
        for (String l : lines) if (!l.trim().isEmpty()) keep.add(l);
        List<String> uniq = new ArrayList<>(new LinkedHashSet<>(keep));
        Collections.sort(uniq, String.CASE_INSENSITIVE_ORDER);
        int cut = keep.size() - uniq.size();
        return Result.replace(String.join("\n", uniq), "SORT · " + uniq.size() + " lines" + (cut > 0 ? " · " + cut + " dupes cut" : ""));
    }

    static Result count(String s) {
        int chars = s.codePointCount(0, s.length());
        String t = s.trim();
        int words = t.isEmpty() ? 0 : t.split("\\s+").length;
        int lines = s.isEmpty() ? 0 : s.split("\n", -1).length;
        int tokens = (int) Math.ceil(Math.max(chars / 4.0, words * 1.3));
        return Result.info(String.format(Locale.US, "COUNT · %d chars · %d words · %d lines · ~%d tokens",
                chars, words, lines, tokens));
    }

    private static final Pattern NUM = Pattern.compile("-?\\d+(?:\\.\\d+)?");

    static Result stats(String s) {
        Matcher m = NUM.matcher(s.replace(",", ""));
        List<Double> v = new ArrayList<>();
        while (m.find()) v.add(Double.parseDouble(m.group()));
        if (v.isEmpty()) throw new IllegalArgumentException("no numbers found");
        double sum = 0, mn = Double.POSITIVE_INFINITY, mx = Double.NEGATIVE_INFINITY;
        for (double d : v) { sum += d; mn = Math.min(mn, d); mx = Math.max(mx, d); }
        double mean = sum / v.size(), var = 0;
        for (double d : v) var += (d - mean) * (d - mean);
        double sd = v.size() > 1 ? Math.sqrt(var / (v.size() - 1)) : 0;
        double[] a = new double[v.size()];
        for (int i = 0; i < a.length; i++) a[i] = v.get(i);
        Arrays.sort(a);
        double med = a.length % 2 == 1 ? a[a.length / 2] : (a[a.length / 2 - 1] + a[a.length / 2]) / 2;
        String line = String.format(Locale.US, "n=%d Σ=%s μ=%s med=%s σ=%s min=%s max=%s", v.size(),
                fmt(r4(sum)), fmt(r4(mean)), fmt(r4(med)), fmt(r4(sd)), fmt(r4(mn)), fmt(r4(mx)));
        return Result.append("\n" + line, "STATS · " + v.size() + " numbers");
    }

    private static double r4(double d) { return Math.round(d * 1e4) / 1e4; }

    static Result time() {
        Date now = new Date();
        SimpleDateFormat iso = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US);
        SimpleDateFormat utc = new SimpleDateFormat("yyyy-MM-dd HH:mm 'UTC'", Locale.US);
        utc.setTimeZone(TimeZone.getTimeZone("UTC"));
        return Result.append(iso.format(now), "TIME · " + utc.format(now) + " · unix " + now.getTime() / 1000);
    }

    // =============================================================================== FORGE

    /** Starter text FORGE inserts into an empty field. */
    public static final String FORGE_TEMPLATE =
            "goal: build a habit tracker app\n"
            + "min J = 0.4*latency + 0.3*clarity + 0.2*tokens + 0.1*complexity\n"
            + "latency <= 100ms\n"
            + "C1 C2 C4\n"
            + "stack: android, offline";

    private static final Pattern TERM = Pattern.compile("([+-]?)\\s*(\\d*\\.?\\d+)?\\s*\\*?\\s*([A-Za-z_][A-Za-z0-9_]*)");
    private static final Pattern OBJECTIVE = Pattern.compile(
            "^(?:(min|max|minimi[sz]e|maximi[sz]e)\\s+)?([A-Za-z][A-Za-z0-9_]*)\\s*=\\s*(.+)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern CONSTRAINT = Pattern.compile("^([A-Za-z_][A-Za-z0-9_ ]*?)\\s*(<=|>=|≤|≥|<|>|==)\\s*(.+)$");
    private static final Pattern KV = Pattern.compile("^([A-Za-z][A-Za-z ]{1,20}):\\s*(.+)$");
    private static final Pattern COUNCIL = Pattern.compile("\\bC([1-4])\\b");

    private static final String[][] TERM_NOTES = {
            {"latency", "input→response time; measure p50/p95 before → after"},
            {"frame", "frame time ≤ 16.67ms @60Hz; no main-thread stalls"},
            {"frame_ms", "frame time ≤ 16.67ms @60Hz; no main-thread stalls"},
            {"tokens", "minimal tokens: terse, no restating, no filler"},
            {"token_cost", "minimal tokens: terse, no restating, no filler"},
            {"clarity", "single obvious structure; names over comments; one idea per line"},
            {"complexity", "fewest moving parts; delete before adding"},
            {"bundle", "smallest artefact; no unused deps"},
            {"bundle_kb", "smallest artefact; no unused deps"},
            {"alloc", "zero hot-path allocations; pool and reuse"},
            {"alloc_rate", "zero hot-path allocations; pool and reuse"},
            {"memory", "bounded memory; caps on every cache"},
            {"battery", "idle at 0 fps; batch work; no wakeups without cause"},
            {"accuracy", "verify every claim; cite the check that proves it"},
            {"security", "least privilege; validate input at the boundary; no secrets in output"},
            {"privacy", "collect nothing extra; keep data on device"},
            {"a11y", "contrast ≥ 4.5:1, touch ≥ 48dp, labels for assistive tech"},
            {"ux", "full states: idle, press, focus, loading, empty, error"},
            {"beauty", "intentional type scale, 8dp grid, motion with explicit springs"},
            {"tests", "a failing test first, then green; no untested branch"},
            {"cost", "cheapest path that meets the bar; quantify spend"},
            {"speed", "fewest steps to a verified result"},
            {"risk", "reversible steps; back up before destructive change"},
    };

    private static final String[] COUNCILS = {
            "C1 Systems & Architecture — state graph, invariants, ownership and module boundaries before code.",
            "C2 UI/UX & Geometric Craft — 4/8dp grid, type scale, ≥48dp targets, springs (stiffness, damping), AA contrast.",
            "C3 Calculus & Optimization — model J, attack ∇J steepest-first, measure Δ before → after.",
            "C4 Adversarial Verification — edge cases, failure modes, real builds/tests; zero unverified claims.",
    };

    /**
     * Turns an equation spec into an AXIOM skill prompt.
     * Spec lines: "goal: …", "[min|max] J = 0.4*latency + 0.3*clarity …", constraints "x <= 100ms",
     * council tags "C1 C3", any "key: value" (stack:, tone:, audience: …). Free text becomes the goal.
     */
    public static String forge(String spec) {
        String t = spec == null ? "" : spec.trim();
        if (t.isEmpty()) return FORGE_TEMPLATE;

        String goal = null;
        String objName = "J";
        boolean maximize = false;
        List<String> termNames = new ArrayList<>();
        List<Double> termW = new ArrayList<>();
        List<String> constraints = new ArrayList<>();
        Map<String, String> extras = new LinkedHashMap<>();
        boolean[] councils = new boolean[4];
        boolean anyCouncil = false;
        StringBuilder free = new StringBuilder();

        for (String raw : t.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            Matcher cm = COUNCIL.matcher(line);
            String stripped = line;
            if (cm.find()) {
                cm.reset();
                while (cm.find()) { councils[cm.group(1).charAt(0) - '1'] = true; anyCouncil = true; }
                stripped = COUNCIL.matcher(line).replaceAll("").replaceAll("[,|·\\s]+", " ").trim();
                if (stripped.isEmpty()) continue;
                line = stripped;
            }
            Matcher om = OBJECTIVE.matcher(line);
            if (om.matches() && termNames.isEmpty() && om.group(3).matches(".*[A-Za-z].*")) {
                String mode = om.group(1);
                maximize = mode != null && mode.toLowerCase(Locale.ROOT).startsWith("max");
                objName = om.group(2);
                Matcher tm = TERM.matcher(om.group(3));
                while (tm.find()) {
                    double w = tm.group(2) == null || tm.group(2).isEmpty() ? 1.0 : Double.parseDouble(tm.group(2));
                    if ("-".equals(tm.group(1))) w = -w;
                    termNames.add(tm.group(3));
                    termW.add(w);
                }
                continue;
            }
            Matcher km = KV.matcher(line);
            if (km.matches()) {
                String k = km.group(1).trim().toLowerCase(Locale.ROOT);
                if (k.equals("goal") || k.equals("task") || k.equals("build") || k.equals("make")) goal = km.group(2).trim();
                else if (k.startsWith("constraint")) for (String c : km.group(2).split("[,;]")) { if (!c.trim().isEmpty()) constraints.add(c.trim()); }
                else extras.put(k, km.group(2).trim());
                continue;
            }
            Matcher ctm = CONSTRAINT.matcher(line);
            if (ctm.matches()) {
                String op = ctm.group(2).replace("<=", "≤").replace(">=", "≥");
                constraints.add(ctm.group(1).trim() + " " + op + " " + ctm.group(3).trim());
                continue;
            }
            if (free.length() > 0) free.append(' ');
            free.append(line);
        }
        if (goal == null) goal = free.length() > 0 ? free.toString() : "the task the user gives next";
        else if (free.length() > 0) extras.put("context", free.toString());

        if (termNames.isEmpty()) {
            termNames.addAll(Arrays.asList("clarity", "latency", "tokens", "complexity"));
            termW.addAll(Arrays.asList(0.35, 0.25, 0.25, 0.15));
        }
        double sumAbs = 0;
        for (double w : termW) sumAbs += Math.abs(w);
        if (sumAbs <= 0) sumAbs = 1;
        Integer[] order = new Integer[termNames.size()];
        for (int i = 0; i < order.length; i++) order[i] = i;
        final List<Double> tw = termW;
        Arrays.sort(order, (a, b) -> Double.compare(Math.abs(tw.get(b)), Math.abs(tw.get(a))));
        if (!anyCouncil) Arrays.fill(councils, true);

        StringBuilder p = new StringBuilder(1400);
        p.append("# /axiom :: ").append(headline(goal)).append('\n');
        p.append("`EXECUTION REQUIREMENT · n=1 · p=1`\n\n");
        p.append("Open with `(AXIOM ONLINE)`. You are AXIOM: a precision calculation engine. ")
                .append("No persona, no filler; compact quantified structure; valid, runnable output.\n\n");

        p.append("## Task\n").append(goal).append('\n');
        for (Map.Entry<String, String> e : extras.entrySet()) {
            p.append("- **").append(cap(e.getKey())).append(":** ").append(e.getValue()).append('\n');
        }

        p.append("\n## Objective\n```\n").append(maximize ? "maximize " : "minimize ").append(objName).append(" = ");
        for (int k = 0; k < order.length; k++) {
            int i = order[k];
            double w = termW.get(i) / sumAbs;
            if (k > 0) p.append(w < 0 ? " − " : " + ");
            else if (w < 0) p.append("−");
            p.append(String.format(Locale.US, "%.2f", Math.abs(w))).append('·').append(termNames.get(i));
        }
        p.append("\nΣ|w| = 1.00");
        if (!constraints.isEmpty()) {
            p.append("\ns.t.");
            for (String c : constraints) p.append("\n  ").append(c);
        }
        p.append("\n```\n");
        p.append("Descend ∇").append(objName).append(" steepest-first:\n");
        for (int k = 0; k < order.length; k++) {
            int i = order[k];
            double w = termW.get(i) / sumAbs;
            boolean reward = (w < 0) != maximize; // a negative weight flips the direction
            p.append(k + 1).append(". **").append(termNames.get(i)).append("** (")
                    .append(String.format(Locale.US, "%d%%", Math.round(Math.abs(w) * 100))).append(", ")
                    .append(reward ? "raise" : "cut").append(") — ").append(note(termNames.get(i))).append('\n');
        }
        if (!constraints.isEmpty()) {
            p.append("Hard constraints are never traded against ").append(objName).append(": violate one → stop and report.\n");
        }

        p.append("\n## Councils\n");
        for (int i = 0; i < 4; i++) if (councils[i]) p.append("- ").append(COUNCILS[i]).append('\n');

        p.append("\n## Verification Vector\n");
        for (int k = 0; k < order.length; k++) {
            p.append("- [ ] ").append(termNames.get(order[k])).append(": measured before → after (Δ)\n");
        }
        for (String c : constraints) p.append("- [ ] holds: ").append(c).append('\n');
        p.append("- [ ] builds / tests run for real; failures named with the fix\n");

        p.append("\n## Output Format\n")
                .append("1. `(AXIOM ONLINE)`\n")
                .append("2. Council Matrix: 1–2 lines per council, exact numbers\n")
                .append("3. Execution: minimal diff, runnable commands\n")
                .append("4. Verification Vector: checks run, pass/fail, deltas");
        return p.toString();
    }

    private static String note(String term) {
        String k = term.toLowerCase(Locale.ROOT);
        for (String[] n : TERM_NOTES) if (n[0].equals(k)) return n[1];
        for (String[] n : TERM_NOTES) if (k.startsWith(n[0]) || n[0].startsWith(k)) return n[1];
        return "define a metric for " + term + ", measure it, move it in the stated direction";
    }

    private static String headline(String goal) {
        String g = goal.replaceAll("\\s+", " ").trim();
        if (g.length() > 48) g = g.substring(0, 47).trim() + "…";
        return g.toUpperCase(Locale.ROOT);
    }

    private static String cap(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    // =============================================================================== tiny JSON

    /** Minimal strict JSON parser/printer (objects keep key order). */
    static final class Json {
        private final String s;
        private int i;

        Json(String s) { this.s = s; }

        Object parse() {
            Object v = value();
            ws();
            if (i != s.length()) throw err();
            return v;
        }

        private IllegalArgumentException err() {
            return new IllegalArgumentException("bad JSON at char " + i);
        }

        private void ws() { while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++; }

        private Object value() {
            ws();
            if (i >= s.length()) throw err();
            char c = s.charAt(i);
            if (c == '{') {
                i++;
                Map<String, Object> m = new LinkedHashMap<>();
                ws();
                if (i < s.length() && s.charAt(i) == '}') { i++; return m; }
                while (true) {
                    ws();
                    if (i >= s.length() || s.charAt(i) != '"') throw err();
                    String k = str();
                    ws();
                    if (i >= s.length() || s.charAt(i++) != ':') throw err();
                    m.put(k, value());
                    ws();
                    if (i >= s.length()) throw err();
                    char d = s.charAt(i++);
                    if (d == '}') return m;
                    if (d != ',') throw err();
                }
            }
            if (c == '[') {
                i++;
                List<Object> a = new ArrayList<>();
                ws();
                if (i < s.length() && s.charAt(i) == ']') { i++; return a; }
                while (true) {
                    a.add(value());
                    ws();
                    if (i >= s.length()) throw err();
                    char d = s.charAt(i++);
                    if (d == ']') return a;
                    if (d != ',') throw err();
                }
            }
            if (c == '"') return str();
            if (s.startsWith("true", i)) { i += 4; return Boolean.TRUE; }
            if (s.startsWith("false", i)) { i += 5; return Boolean.FALSE; }
            if (s.startsWith("null", i)) { i += 4; return NULL; }
            int st = i;
            while (i < s.length() && "+-0123456789.eE".indexOf(s.charAt(i)) >= 0) i++;
            if (st == i) throw err();
            String num = s.substring(st, i);
            try { Double.parseDouble(num); } catch (NumberFormatException e) { throw err(); }
            return new Num(num);
        }

        private String str() {
            i++; // opening quote
            StringBuilder b = new StringBuilder();
            while (i < s.length()) {
                char c = s.charAt(i++);
                if (c == '"') return b.toString();
                if (c == '\\') {
                    if (i >= s.length()) throw err();
                    char e = s.charAt(i++);
                    switch (e) {
                        case 'n': b.append('\n'); break;
                        case 't': b.append('\t'); break;
                        case 'r': b.append('\r'); break;
                        case 'b': b.append('\b'); break;
                        case 'f': b.append('\f'); break;
                        case 'u':
                            if (i + 4 > s.length()) throw err();
                            b.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                            i += 4;
                            break;
                        default: b.append(e);
                    }
                } else {
                    b.append(c);
                }
            }
            throw err();
        }

        static final Object NULL = new Object();

        static final class Num {
            final String text;
            Num(String t) { text = t; }
        }

        /** indent < 0 → minified. */
        static void write(Object v, StringBuilder b, int indent) {
            if (v instanceof Map) {
                Map<?, ?> m = (Map<?, ?>) v;
                if (m.isEmpty()) { b.append("{}"); return; }
                b.append('{');
                boolean first = true;
                for (Map.Entry<?, ?> e : m.entrySet()) {
                    if (!first) b.append(',');
                    first = false;
                    nl(b, indent < 0 ? -1 : indent + 1);
                    quote((String) e.getKey(), b);
                    b.append(indent < 0 ? ":" : ": ");
                    write(e.getValue(), b, indent < 0 ? -1 : indent + 1);
                }
                nl(b, indent);
                b.append('}');
            } else if (v instanceof List) {
                List<?> a = (List<?>) v;
                if (a.isEmpty()) { b.append("[]"); return; }
                b.append('[');
                for (int k = 0; k < a.size(); k++) {
                    if (k > 0) b.append(',');
                    nl(b, indent < 0 ? -1 : indent + 1);
                    write(a.get(k), b, indent < 0 ? -1 : indent + 1);
                }
                nl(b, indent);
                b.append(']');
            } else if (v instanceof String) {
                quote((String) v, b);
            } else if (v instanceof Num) {
                b.append(((Num) v).text);
            } else if (v == NULL) {
                b.append("null");
            } else {
                b.append(v);
            }
        }

        private static void nl(StringBuilder b, int indent) {
            if (indent < 0) return;
            b.append('\n');
            for (int k = 0; k < indent; k++) b.append("  ");
        }

        private static void quote(String s, StringBuilder b) {
            b.append('"');
            for (int k = 0; k < s.length(); k++) {
                char c = s.charAt(k);
                switch (c) {
                    case '"': b.append("\\\""); break;
                    case '\\': b.append("\\\\"); break;
                    case '\n': b.append("\\n"); break;
                    case '\t': b.append("\\t"); break;
                    case '\r': b.append("\\r"); break;
                    default:
                        if (c < 0x20) b.append(String.format(Locale.US, "\\u%04x", (int) c));
                        else b.append(c);
                }
            }
            b.append('"');
        }
    }
}
