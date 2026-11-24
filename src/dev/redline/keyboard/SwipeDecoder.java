package dev.redline.keyboard;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * High-accuracy SHARK2 + Exact Monotonic DP Alignment + Inflection-Corner + Log-Frequency Glide Engine.
 *
 * Precomputes 28-point location & scale-normalized shape templates for 18,000+ words on a background
 * thread using the keyboard's live QWERTY key coordinates, publishing immutable lock-free snapshots
 * for ~1-3ms top-1 decoding without UI stalls or race conditions.
 */
public final class SwipeDecoder {
    private static final int SAMPLES = 28;
    private static final int MAX_RESULTS = 3;
    private static final int MAX_START_END_KEYS = 5;
    private static final int MAX_SEQ_LEN = 24;

    // Everyday English 2-letter words (prevents obscure 2-letter corpus abbreviations from stealing swipes)
    private static final Set<String> COMMON_TWO_LETTER = new HashSet<>(Arrays.asList(
            "to", "of", "in", "it", "is", "on", "be", "so", "do", "at",
            "me", "my", "we", "if", "no", "hi", "ok", "he", "go", "up",
            "oh", "as", "an", "us", "or", "by", "am", "ai", "tv", "mr",
            "ms", "dr", "ha", "ya", "yo", "uh", "ah", "um", "eh", "ow",
            "aw", "vs", "id", "ad", "ex", "ox", "ax", "gg", "dm", "fr", "rn"
    ));

    // Guarded by `this` for mutation; published atomically via immutable IndexSnapshot
    private final float[] currentKeyX = new float[26];
    private final float[] currentKeyY = new float[26];
    private boolean geometryReady = false;
    private List<String> sourceWords = Collections.emptyList();

    private final AtomicInteger buildGeneration = new AtomicInteger(0);
    private volatile IndexSnapshot index = null;

    public synchronized void setDictionary(List<String> words) {
        this.sourceWords = words != null ? new ArrayList<>(words) : Collections.emptyList();
        if (geometryReady && !this.sourceWords.isEmpty()) {
            rebuildTemplatesAsync();
        }
    }

    public synchronized void updateKeyGeometry(float[] centersX, float[] centersY, float keyWidth) {
        if (centersX == null || centersY == null
                || centersX.length < 26 || centersY.length < 26
                || !Float.isFinite(keyWidth) || keyWidth <= 1f) {
            return;
        }

        float[] normX = new float[26];
        float[] normY = new float[26];
        boolean changed = !geometryReady;
        for (int i = 0; i < 26; i++) {
            float cx = centersX[i];
            float cy = centersY[i];
            if (!Float.isFinite(cx) || !Float.isFinite(cy)) {
                return;
            }
            normX[i] = cx / keyWidth;
            normY[i] = cy / keyWidth;
            if (!changed) {
                if (Math.abs(normX[i] - currentKeyX[i]) > 0.015f
                        || Math.abs(normY[i] - currentKeyY[i]) > 0.015f) {
                    changed = true;
                }
            }
        }
        if (!changed) return;

        System.arraycopy(normX, 0, currentKeyX, 0, 26);
        System.arraycopy(normY, 0, currentKeyY, 0, 26);
        geometryReady = true;
        if (!sourceWords.isEmpty()) {
            rebuildTemplatesAsync();
        }
    }

    private void rebuildTemplatesAsync() {
        final int gen = buildGeneration.incrementAndGet();
        final List<String> wordsSnapshot = sourceWords;
        final float[] kx = Arrays.copyOf(currentKeyX, 26);
        final float[] ky = Arrays.copyOf(currentKeyY, 26);

        Thread t = new Thread(() -> {
            @SuppressWarnings("unchecked")
            List<Template>[][] grid = new ArrayList[26][26];
            int total = wordsSnapshot.size();
            double logMax = Math.log(Math.max(2, total) + 2.0);
            float[] rawX = new float[MAX_SEQ_LEN];
            float[] rawY = new float[MAX_SEQ_LEN];
            char[] seq = new char[MAX_SEQ_LEN];

            for (int rank = 0; rank < total; rank++) {
                // Abort promptly if a newer geometry or dictionary update superseded this build
                if ((rank & 0x3FF) == 0 && buildGeneration.get() != gen) {
                    return;
                }

                String w = wordsSnapshot.get(rank);
                if (w == null || w.length() < 2) continue;

                int seqLen = 0;
                char prev = 0;
                boolean hasApostrophe = false;
                for (int i = 0; i < w.length() && seqLen < MAX_SEQ_LEN; i++) {
                    char c = w.charAt(i);
                    if (c >= 'A' && c <= 'Z') c = (char) (c + ('a' - 'A'));
                    if (c >= 'a' && c <= 'z') {
                        if (c != prev) {
                            seq[seqLen++] = c;
                            prev = c;
                        }
                    } else if (c == '\'') {
                        hasApostrophe = true;
                    }
                }
                if (seqLen < 2) continue;

                int first = seq[0] - 'a';
                int last = seq[seqLen - 1] - 'a';
                for (int i = 0; i < seqLen; i++) {
                    int idx = seq[i] - 'a';
                    rawX[i] = kx[idx];
                    rawY[i] = ky[idx];
                }

                float idealLen = pathLength(rawX, rawY, seqLen);
                if (!Float.isFinite(idealLen) || idealLen < 0.05f) continue;

                float[] locX = new float[SAMPLES];
                float[] locY = new float[SAMPLES];
                resample(rawX, rawY, seqLen, locX, locY);

                float[] shpX = new float[SAMPLES];
                float[] shpY = new float[SAMPLES];
                normalizeShape(locX, locY, shpX, shpY);

                byte[] seqBytes = new byte[seqLen];
                for (int i = 0; i < seqLen; i++) seqBytes[i] = (byte) (seq[i] - 'a');

                float baseFreqPenalty = (float) (0.46 * (Math.log(rank + 2.0) / logMax));
                // Strongly suppress rare 2-letter corpus abbreviations (e.g. "ot", "mt", "ne", "ir", "fp")
                if (w.length() == 2 && !COMMON_TWO_LETTER.contains(w) && rank >= 400) {
                    baseFreqPenalty += 0.42f;
                }
                // Gentle tie-break so exact non-contraction words (e.g. "well" vs "we'll", "were" vs "we're")
                // aren't overshadowed solely by manual top-100 contraction ordering, while keeping
                // "don't", "can't", "i'm", "it's", "won't" decisively ahead of unpunctuated forms.
                if (hasApostrophe && (w.equals("we'll") || w.equals("we're"))) {
                    baseFreqPenalty += 0.06f;
                }

                Template tmpl = new Template(w, seqBytes, baseFreqPenalty, idealLen, locX, locY, shpX, shpY);
                if (grid[first][last] == null) {
                    grid[first][last] = new ArrayList<>(16);
                }
                grid[first][last].add(tmpl);
            }

            if (buildGeneration.get() == gen) {
                index = new IndexSnapshot(kx, ky, grid);
            }
        }, "redline-swipe-index");
        t.setDaemon(true);
        t.start();
    }

    public List<String> decode(float[] pxX, float[] pxY, int count, float keyWidth,
                               Map<String, Integer> userBoost) {
        final IndexSnapshot snap = this.index;
        if (snap == null || pxX == null || pxY == null
                || !Float.isFinite(keyWidth) || keyWidth <= 1f) {
            return Collections.emptyList();
        }
        int safeCount = Math.min(count, Math.min(pxX.length, pxY.length));
        if (safeCount < 2) {
            return Collections.emptyList();
        }

        // Convert to normalized key-width units, filtering non-finite points & zero-distance duplicates
        float[] ux = new float[safeCount];
        float[] uy = new float[safeCount];
        int nPts = 0;
        for (int i = 0; i < safeCount; i++) {
            float rawX = pxX[i];
            float rawY = pxY[i];
            if (!Float.isFinite(rawX) || !Float.isFinite(rawY)) continue;
            float nx = rawX / keyWidth;
            float ny = rawY / keyWidth;
            if (nPts == 0 || Math.abs(nx - ux[nPts - 1]) > 1e-4f || Math.abs(ny - uy[nPts - 1]) > 1e-4f) {
                ux[nPts] = nx;
                uy[nPts] = ny;
                nPts++;
            }
        }
        if (nPts < 2) return Collections.emptyList();

        float uLen = pathLength(ux, uy, nPts);
        // Allow short adjacent-key 2-letter glides (e.g. "we", "as", "er") once promoted to swipe
        if (!Float.isFinite(uLen) || uLen < 0.38f) return Collections.emptyList();

        final float[] kx = snap.keyX;
        final float[] ky = snap.keyY;
        final List<Template>[][] grid = snap.buckets;

        float startX = ux[0], startY = uy[0];
        float endX = ux[nPts - 1], endY = uy[nPts - 1];

        int[] startKeys = new int[MAX_START_END_KEYS];
        float[] startDists = new float[MAX_START_END_KEYS];
        int nStart = findNearestKeys(kx, ky, startX, startY, 1.70f, startKeys, startDists);

        int[] endKeys = new int[MAX_START_END_KEYS];
        float[] endDists = new float[MAX_START_END_KEYS];
        int nEnd = findNearestKeys(kx, ky, endX, endY, 1.70f, endKeys, endDists);

        if (nStart == 0 || nEnd == 0) return Collections.emptyList();

        float[] uLocX = new float[SAMPLES];
        float[] uLocY = new float[SAMPLES];
        resample(ux, uy, nPts, uLocX, uLocY);

        float[] uShpX = new float[SAMPLES];
        float[] uShpY = new float[SAMPLES];
        normalizeShape(uLocX, uLocY, uShpX, uShpY);

        // Extract local-minima inflection corners (sharpest point of each intentional turn)
        float[] cornerX = new float[16];
        float[] cornerY = new float[16];
        int nCorners = extractCorners(uLocX, uLocY, cornerX, cornerY);

        // Preallocate DP scratch buffers once per decode
        float[] dpPrev = new float[SAMPLES];
        float[] dpCurr = new float[SAMPLES];

        List<Scored> results = new ArrayList<>(24);

        for (int si = 0; si < nStart; si++) {
            int sk = startKeys[si];
            float sDist = startDists[si];
            for (int ei = 0; ei < nEnd; ei++) {
                int ek = endKeys[ei];
                float eDist = endDists[ei];
                List<Template> bucket = grid[sk][ek];
                if (bucket == null) continue;

                float endBaseCost = sDist * 1.15f + eDist * 1.25f;

                for (int bi = 0; bi < bucket.size(); bi++) {
                    Template t = bucket.get(bi);

                    // Fast length-ratio pre-filter
                    if (uLen < t.idealLen * 0.44f - 0.80f || uLen > t.idealLen * 2.05f + 2.2f) {
                        continue;
                    }

                    // Channel 1 & 2: Absolute location + normalized shape L2 curves
                    float locSum = 0f;
                    float shpSum = 0f;
                    final float[] tLocX = t.locX;
                    final float[] tLocY = t.locY;
                    final float[] tShpX = t.shpX;
                    final float[] tShpY = t.shpY;
                    for (int k = 0; k < SAMPLES; k++) {
                        float dx1 = uLocX[k] - tLocX[k];
                        float dy1 = uLocY[k] - tLocY[k];
                        locSum += (float) Math.sqrt(dx1 * dx1 + dy1 * dy1);

                        float dx2 = uShpX[k] - tShpX[k];
                        float dy2 = uShpY[k] - tShpY[k];
                        shpSum += (float) Math.sqrt(dx2 * dx2 + dy2 * dy2);
                    }
                    float locCost = locSum / SAMPLES;
                    float shpCost = shpSum / SAMPLES;

                    if (locCost > 2.65f) continue;

                    // Channel 3: Exact Monotonic DP letter-to-stroke alignment
                    float alignCost = dpMonotonicAlignmentCost(kx, ky, t.seq, uLocX, uLocY, dpPrev, dpCurr);

                    // Channel 4: Unexplained inflection corner penalty (catches skipped turns)
                    float cornerCost = cornerCoverageCost(kx, ky, t.seq, cornerX, cornerY, nCorners);

                    // Channel 5: Path-length consistency
                    float lenRatioDiff = Math.abs(uLen - t.idealLen) / Math.max(1.8f, t.idealLen);

                    // Channel 6: Log-frequency prior + user-learned boost
                    float freqPenalty = t.baseFreqPenalty;
                    if (userBoost != null) {
                        Integer ub = userBoost.get(t.word);
                        if (ub != null && ub > 0) {
                            freqPenalty -= Math.min(0.28f, ub * 0.045f);
                        }
                    }

                    float totalCost = locCost * 1.12f
                            + shpCost * 0.68f
                            + endBaseCost * 0.58f
                            + alignCost * 1.55f
                            + cornerCost * 1.05f
                            + lenRatioDiff * 0.20f
                            + freqPenalty;

                    if (Float.isFinite(totalCost)) {
                        results.add(new Scored(t.word, totalCost));
                    }
                }
            }
        }

        if (results.isEmpty()) return Collections.emptyList();
        Collections.sort(results, (a, b) -> Float.compare(a.cost, b.cost));

        List<String> out = new ArrayList<>(MAX_RESULTS);
        for (int i = 0; i < results.size(); i++) {
            String w = results.get(i).word;
            if (!out.contains(w)) {
                out.add(w);
                if (out.size() >= MAX_RESULTS) break;
            }
        }
        return out;
    }

    /**
     * Exact O(N * SAMPLES) monotonic dynamic programming alignment:
     * maps every letter seq[0..n-1] to a non-decreasing sample index s in [0..SAMPLES-1]
     * minimizing total distance from each letter key to its matched stroke point.
     * Consistent deadzone across all letters including 2-letter words, with small tolerance
     * for start/end hooks (samples 0..2 and SAMPLES-3..SAMPLES-1).
     */
    private static float dpMonotonicAlignmentCost(float[] keyX, float[] keyY,
                                                  byte[] seq, float[] uLocX, float[] uLocY,
                                                  float[] prev, float[] curr) {
        int n = seq.length;
        if (n < 2) return 0f;

        // Letter 0 aligns near stroke start (samples 0..2) with consistent deadzone
        float k0x = keyX[seq[0]];
        float k0y = keyY[seq[0]];
        for (int s = 0; s < SAMPLES; s++) {
            if (s <= 2) {
                float dx0 = uLocX[s] - k0x;
                float dy0 = uLocY[s] - k0y;
                float d0 = (float) Math.sqrt(dx0 * dx0 + dy0 * dy0);
                prev[s] = Math.max(0f, d0 - 0.28f) + s * 0.04f;
            } else {
                prev[s] = 1e6f;
            }
        }

        // Prefix minimum makes each subsequent letter O(SAMPLES)
        for (int i = 1; i < n; i++) {
            float kx = keyX[seq[i]];
            float ky = keyY[seq[i]];
            float runMin = 1e6f;
            for (int s = 0; s < SAMPLES; s++) {
                if (prev[s] < runMin) runMin = prev[s];
                float dx = uLocX[s] - kx;
                float dy = uLocY[s] - ky;
                float dist = (float) Math.sqrt(dx * dx + dy * dy);
                float pen = Math.max(0f, dist - 0.28f);
                curr[s] = runMin + pen;
            }
            float[] tmp = prev;
            prev = curr;
            curr = tmp;
        }

        // Last letter aligns near stroke end (samples SAMPLES-3..SAMPLES-1)
        float bestEnd = prev[SAMPLES - 1];
        for (int s = Math.max(0, SAMPLES - 3); s < SAMPLES - 1; s++) {
            float cand = prev[s] + (SAMPLES - 1 - s) * 0.04f;
            if (cand < bestEnd) bestEnd = cand;
        }
        return bestEnd / n;
    }

    private static float cornerCoverageCost(float[] keyX, float[] keyY,
                                            byte[] seq, float[] cx, float[] cy, int nCorners) {
        if (nCorners == 0) return 0f;
        float excessSum = 0f;
        for (int c = 0; c < nCorners; c++) {
            float minD2 = Float.MAX_VALUE;
            float cornerX = cx[c];
            float cornerY = cy[c];
            for (int i = 0; i < seq.length; i++) {
                byte b = seq[i];
                float dx = keyX[b] - cornerX;
                float dy = keyY[b] - cornerY;
                float d2 = dx * dx + dy * dy;
                if (d2 < minD2) minD2 = d2;
            }
            float d = (float) Math.sqrt(minD2);
            if (d > 0.65f) {
                excessSum += (d - 0.65f);
            }
        }
        return Math.min(3.0f, excessSum * 0.55f);
    }

    /**
     * Extracts sharp inflection corners by finding local minima of turning-angle cosine.
     * Avoids flanking-point shift and double-counting of a single turn.
     */
    private static int extractCorners(float[] x, float[] y, float[] outX, float[] outY) {
        float[] cosArr = new float[SAMPLES];
        Arrays.fill(cosArr, 2.0f);
        for (int i = 2; i < SAMPLES - 2; i++) {
            float v1x = x[i] - x[i - 2];
            float v1y = y[i] - y[i - 2];
            float v2x = x[i + 2] - x[i];
            float v2y = y[i + 2] - y[i];
            float l1 = (float) Math.sqrt(v1x * v1x + v1y * v1y);
            float l2 = (float) Math.sqrt(v2x * v2x + v2y * v2y);
            if (l1 < 0.09f || l2 < 0.09f) continue;
            cosArr[i] = (v1x * v2x + v1y * v2y) / (l1 * l2);
        }

        int count = 0;
        int lastPicked = -4;
        for (int i = 2; i < SAMPLES - 2 && count < outX.length; i++) {
            float c = cosArr[i];
            // cos < 0.74 corresponds to turning angle > ~42 degrees
            if (c < 0.74f && c <= cosArr[i - 1] && c <= cosArr[i + 1]) {
                if (i - lastPicked >= 2) {
                    outX[count] = x[i];
                    outY[count] = y[i];
                    count++;
                    lastPicked = i;
                } else if (count > 0 && c < cosArr[lastPicked]) {
                    // Replace previous corner if this adjacent sample is sharper
                    outX[count - 1] = x[i];
                    outY[count - 1] = y[i];
                    lastPicked = i;
                }
            }
        }
        return count;
    }

    private static int findNearestKeys(float[] keyX, float[] keyY, float x, float y,
                                       float maxRadius, int[] outKeys, float[] outDists) {
        int found = 0;
        float maxR2 = maxRadius * maxRadius;
        for (int k = 0; k < 26; k++) {
            float dx = keyX[k] - x;
            // Keys are ~1.4-1.6x taller than wide; gentle vertical damping prevents off-center
            // top/bottom hits inside a keycap from missing the intended key.
            float dy = (keyY[k] - y) * 0.88f;
            float d2 = dx * dx + dy * dy;
            if (d2 > maxR2) continue;
            float d = (float) Math.sqrt(d2);
            int pos = found;
            if (pos < outKeys.length) {
                found++;
            } else if (d >= outDists[outKeys.length - 1]) {
                continue;
            } else {
                pos = outKeys.length - 1;
            }
            while (pos > 0 && d < outDists[pos - 1]) {
                outKeys[pos] = outKeys[pos - 1];
                outDists[pos] = outDists[pos - 1];
                pos--;
            }
            outKeys[pos] = k;
            outDists[pos] = d;
        }
        return found;
    }

    private static float pathLength(float[] x, float[] y, int n) {
        float total = 0f;
        for (int i = 1; i < n; i++) {
            float dx = x[i] - x[i - 1];
            float dy = y[i] - y[i - 1];
            total += (float) Math.sqrt(dx * dx + dy * dy);
        }
        return total;
    }

    private static void resample(float[] x, float[] y, int n, float[] outX, float[] outY) {
        if (n <= 1) {
            Arrays.fill(outX, x[0]);
            Arrays.fill(outY, y[0]);
            return;
        }
        float total = pathLength(x, y, n);
        if (!Float.isFinite(total) || total < 1e-4f) {
            Arrays.fill(outX, x[0]);
            Arrays.fill(outY, y[0]);
            return;
        }
        float step = total / (SAMPLES - 1);
        outX[0] = x[0];
        outY[0] = y[0];

        int seg = 0;
        float acc = 0f;
        for (int k = 1; k < SAMPLES - 1; k++) {
            float target = k * step;
            while (seg < n - 2) {
                float dx = x[seg + 1] - x[seg];
                float dy = y[seg + 1] - y[seg];
                float segLen = (float) Math.sqrt(dx * dx + dy * dy);
                if (acc + segLen >= target) break;
                acc += segLen;
                seg++;
            }
            float dx = x[seg + 1] - x[seg];
            float dy = y[seg + 1] - y[seg];
            float segLen = (float) Math.sqrt(dx * dx + dy * dy);
            float t = segLen > 1e-5f ? Math.max(0f, Math.min(1f, (target - acc) / segLen)) : 0f;
            outX[k] = x[seg] + t * dx;
            outY[k] = y[seg] + t * dy;
        }
        outX[SAMPLES - 1] = x[n - 1];
        outY[SAMPLES - 1] = y[n - 1];
    }

    private static void normalizeShape(float[] inX, float[] inY, float[] outX, float[] outY) {
        float meanX = 0f, meanY = 0f;
        float minX = Float.MAX_VALUE, maxX = -Float.MAX_VALUE;
        float minY = Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
        for (int i = 0; i < SAMPLES; i++) {
            float vx = inX[i];
            float vy = inY[i];
            meanX += vx;
            meanY += vy;
            if (vx < minX) minX = vx;
            if (vx > maxX) maxX = vx;
            if (vy < minY) minY = vy;
            if (vy > maxY) maxY = vy;
        }
        meanX /= SAMPLES;
        meanY /= SAMPLES;
        float scale = Math.max(1.2f, Math.max(maxX - minX, maxY - minY));
        float invScale = 1f / scale;
        for (int i = 0; i < SAMPLES; i++) {
            outX[i] = (inX[i] - meanX) * invScale;
            outY[i] = (inY[i] - meanY) * invScale;
        }
    }

    private static final class IndexSnapshot {
        final float[] keyX;
        final float[] keyY;
        final List<Template>[][] buckets;

        IndexSnapshot(float[] keyX, float[] keyY, List<Template>[][] buckets) {
            this.keyX = keyX;
            this.keyY = keyY;
            this.buckets = buckets;
        }
    }

    private static final class Template {
        final String word;
        final byte[] seq;
        final float baseFreqPenalty;
        final float idealLen;
        final float[] locX;
        final float[] locY;
        final float[] shpX;
        final float[] shpY;

        Template(String word, byte[] seq, float baseFreqPenalty, float idealLen,
                 float[] locX, float[] locY, float[] shpX, float[] shpY) {
            this.word = word;
            this.seq = seq;
            this.baseFreqPenalty = baseFreqPenalty;
            this.idealLen = idealLen;
            this.locX = locX;
            this.locY = locY;
            this.shpX = shpX;
            this.shpY = shpY;
        }
    }

    private static final class Scored {
        final String word;
        final float cost;

        Scored(String word, float cost) {
            this.word = word;
            this.cost = cost;
        }
    }
}
