package dev.redline.keyboard;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Redline v4.0.0 APEX High-Speed SHARK2 + Monotonic DP + Adaptive-Corner + Contextual Glide Engine.
 *
 * - Packs all 18,000+ word templates into contiguous flat primitive slabs inside immutable
 *   IndexSnapshot (eliminating ~92,500 heap array objects and maximizing L1/L2 cache locality)
 * - Precomputes 26x28 keySamplePen & nCornersx26 cornerKeyDist LUTs once per decode (sub-1ms)
 * - Consistent 0.88f vertical keycap damping, 4-anchor + locCost branch-and-bound pruning,
 *   zero-allocation 3-slot top-K tracker, single-pass resample(), and adaptive 1/2-sample corners
 * - Full contraction tie-breaking, double-letter dwell/loop disambiguation, single-worker
 *   cancellable index builder, atomic aspect-ratio projection during resize, contextual bigram
 *   scoring via WordEngine, and sub-0.5ms decodePreview() for live glide feedback.
 */
public final class SwipeDecoder {
    private static final int SAMPLES = 28;
    private static final int MAX_RESULTS = 3;
    private static final int MAX_START_END_KEYS = 6;
    private static final int PREVIEW_START_END_KEYS = 3;
    private static final int MAX_SEQ_LEN = 24;
    private static final int MAX_CORNERS = 16;
    private static final int BUCKET_COUNT = 26 * 26;
    private static final float Y_DAMP = 0.88f;

    // Everyday English 2-letter words (prevents obscure 2-letter corpus abbreviations from stealing swipes)
    private static final Set<String> COMMON_TWO_LETTER = new HashSet<>(Arrays.asList(
            "to", "of", "in", "it", "is", "on", "be", "so", "do", "at",
            "me", "my", "we", "if", "no", "hi", "ok", "he", "go", "up",
            "oh", "as", "an", "us", "or", "by", "am", "ai", "tv", "mr",
            "ms", "dr", "ha", "ya", "yo", "uh", "ah", "um", "eh", "ow",
            "aw", "vs", "id", "ad", "ex", "ox", "ax", "gg", "dm", "fr", "rn"
    ));

    // Contraction twins that collide geometrically with common plain English words
    // ("hell"/"he'll", "shell"/"she'll", "shed"/"she'd", "well"/"we'll", "were"/"we're", "wed"/"we'd")
    private static final Set<String> CONTRACTION_TIEBREAK = new HashSet<>(Arrays.asList(
            "he'll", "she'll", "she'd", "we'll", "we're", "we'd"
    ));

    // Per-thread reusable scratch buffers (zero heap allocations during decode / decodePreview)
    private static final ThreadLocal<DecodeScratch> SCRATCH = new ThreadLocal<DecodeScratch>() {
        @Override
        protected DecodeScratch initialValue() {
            return new DecodeScratch();
        }
    };

    // Guarded by `this` for mutation; published atomically via immutable LiveGeometry & IndexSnapshot
    private final float[] currentKeyX = new float[26];
    private final float[] currentKeyY = new float[26];
    private boolean geometryReady = false;
    private List<String> sourceWords = Collections.emptyList();

    private final AtomicInteger buildGeneration = new AtomicInteger(0);
    private final AtomicInteger geoGeneration = new AtomicInteger(0);
    private volatile LiveGeometry liveGeo = null;
    private volatile IndexSnapshot index = null;

    // Single-worker cancellable build queue (prevents overlapping ~10MB rebuild threads)
    private final Object buildLock = new Object();
    private BuildJob pendingJob = null;
    private boolean buildWorkerActive = false;

    // ── A5: vocab ── blocklist source that also applies in incognito (when no engine is passed)
    private volatile WordEngine blockSource = null;

    public void setBlocklistSource(WordEngine engine) {
        blockSource = engine;
    }

    private boolean isBlockedWord(WordEngine engine, String word) {
        WordEngine src = engine != null ? engine : blockSource;
        return src != null && src.isBlocked(word);
    }
    // ── end A5: vocab ──

    public synchronized void setDictionary(List<String> words) {
        this.sourceWords = words != null ? new ArrayList<>(words) : Collections.emptyList();
        if (geometryReady && !this.sourceWords.isEmpty()) {
            enqueueRebuildLocked();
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
        float rawMinX = Float.MAX_VALUE, rawMaxX = -Float.MAX_VALUE;
        float rawMinY = Float.MAX_VALUE, rawMaxY = -Float.MAX_VALUE;
        boolean changed = !geometryReady;
        for (int i = 0; i < 26; i++) {
            float cx = centersX[i];
            float cy = centersY[i];
            if (!Float.isFinite(cx) || !Float.isFinite(cy)) {
                return;
            }
            if (cx < rawMinX) rawMinX = cx;
            if (cx > rawMaxX) rawMaxX = cx;
            if (cy < rawMinY) rawMinY = cy;
            if (cy > rawMaxY) rawMaxY = cy;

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

        int gGen = geoGeneration.incrementAndGet();
        liveGeo = new LiveGeometry(rawMinX, rawMaxX - rawMinX, rawMinY, rawMaxY - rawMinY, keyWidth, gGen);

        if (!sourceWords.isEmpty()) {
            enqueueRebuildLocked();
        }
    }

    private void enqueueRebuildLocked() {
        final int gen = buildGeneration.incrementAndGet();
        final LiveGeometry lg = this.liveGeo;
        final int gGen = lg != null ? lg.geoGen : 0;
        final BuildJob job = new BuildJob(
                gen,
                gGen,
                sourceWords,
                Arrays.copyOf(currentKeyX, 26),
                Arrays.copyOf(currentKeyY, 26)
        );

        boolean startWorker = false;
        synchronized (buildLock) {
            pendingJob = job;
            if (!buildWorkerActive) {
                buildWorkerActive = true;
                startWorker = true;
            }
        }
        if (startWorker) {
            Thread t = new Thread(this::runBuildWorker, "redline-swipe-index");
            t.setDaemon(true);
            t.start();
        }
    }

    private void runBuildWorker() {
        try {
            while (true) {
                BuildJob job;
                synchronized (buildLock) {
                    job = pendingJob;
                    pendingJob = null;
                    if (job == null) {
                        buildWorkerActive = false;
                        return;
                    }
                }
                if (buildGeneration.get() != job.gen) {
                    continue;
                }
                IndexSnapshot built = null;
                try {
                    built = buildIndexSnapshot(job);
                } catch (Throwable ignored) {
                    // Protect worker loop from OOM or transient runtime errors
                }
                if (built != null && buildGeneration.get() == job.gen) {
                    index = built;
                }
            }
        } finally {
            synchronized (buildLock) {
                buildWorkerActive = false;
            }
        }
    }

    private IndexSnapshot buildIndexSnapshot(BuildJob job) {
        final List<String> wordsSnapshot = job.words;
        final float[] kx = job.keyX;
        final float[] ky = job.keyY;
        final int gen = job.gen;
        final int total = wordsSnapshot.size();
        if (total == 0) return null;

        // Pass 1: Validate words, count bucket sizes & total sequence bytes (zero per-word objects)
        int[] bucketCounts = new int[BUCKET_COUNT];
        byte[] validSeqLens = new byte[total];
        int[] validDoubleMask = new int[total];
        byte[] validFlags = new byte[total];
        short[] validBuckets = new short[total];

        int validTotal = 0;
        int totalSeqBytes = 0;
        float[] rawX = new float[MAX_SEQ_LEN];
        float[] rawY = new float[MAX_SEQ_LEN];
        float[] segLens = new float[MAX_SEQ_LEN];
        byte[] seqTmp = new byte[MAX_SEQ_LEN];

        for (int rank = 0; rank < total; rank++) {
            if ((rank & 0x7F) == 0 && buildGeneration.get() != gen) {
                return null;
            }
            String w = wordsSnapshot.get(rank);
            if (w == null || w.length() < 2) continue;

            int seqLen = 0;
            char prev = 0;
            boolean hasApostrophe = false;
            int dblMask = 0;
            for (int i = 0; i < w.length() && seqLen < MAX_SEQ_LEN; i++) {
                char c = w.charAt(i);
                if (c >= 'A' && c <= 'Z') c = (char) (c + ('a' - 'A'));
                if (c >= 'a' && c <= 'z') {
                    if (c != prev) {
                        seqTmp[seqLen++] = (byte) (c - 'a');
                        prev = c;
                    } else {
                        dblMask |= (1 << (c - 'a'));
                    }
                } else if (c == '\'') {
                    hasApostrophe = true;
                }
            }
            if (seqLen < 2) continue;

            for (int i = 0; i < seqLen; i++) {
                int idx = seqTmp[i] & 0xFF;
                rawX[i] = kx[idx];
                rawY[i] = ky[idx];
            }
            float idealLen = computeSegmentLengths(rawX, rawY, seqLen, segLens);
            if (!Float.isFinite(idealLen) || idealLen < 0.05f) continue;

            int first = seqTmp[0] & 0xFF;
            int last = seqTmp[seqLen - 1] & 0xFF;
            int bIdx = first * 26 + last;

            validSeqLens[rank] = (byte) seqLen;
            validDoubleMask[rank] = dblMask;
            validFlags[rank] = hasApostrophe ? (byte) 1 : (byte) 0;
            validBuckets[rank] = (short) bIdx;
            bucketCounts[bIdx]++;
            validTotal++;
            totalSeqBytes += seqLen;
        }

        if (validTotal == 0 || buildGeneration.get() != gen) {
            return null;
        }

        // Prefix sums for contiguous bucket ranges
        int[] bucketStart = new int[BUCKET_COUNT];
        int[] bucketEnd = new int[BUCKET_COUNT];
        int[] bucketCursor = new int[BUCKET_COUNT];
        int offset = 0;
        for (int b = 0; b < BUCKET_COUNT; b++) {
            bucketStart[b] = offset;
            bucketCursor[b] = offset;
            offset += bucketCounts[b];
            bucketEnd[b] = offset;
        }

        // Allocate flat primitive slabs once
        String[] words = new String[validTotal];
        float[] baseFreqPenalty = new float[validTotal];
        float[] idealLenArr = new float[validTotal];
        int[] seqOffset = new int[validTotal];
        byte[] seqLenArr = new byte[validTotal];
        int[] doubleMaskArr = new int[validTotal];
        byte[] seqSlab = new byte[totalSeqBytes];
        float[] locXSlab = new float[validTotal * SAMPLES];
        float[] locYSlab = new float[validTotal * SAMPLES];
        float[] shpXSlab = new float[validTotal * SAMPLES];
        float[] shpYSlab = new float[validTotal * SAMPLES];

        float[] locX = new float[SAMPLES];
        float[] locY = new float[SAMPLES];
        float[] shpX = new float[SAMPLES];
        float[] shpY = new float[SAMPLES];
        double logMax = Math.log(Math.max(2, total) + 2.0);
        int seqCursor = 0;

        // Pass 2: Populate flat slabs in bucket order while preserving frequency rank within each bucket
        for (int rank = 0; rank < total; rank++) {
            if ((rank & 0x7F) == 0 && buildGeneration.get() != gen) {
                return null;
            }
            int sLen = validSeqLens[rank] & 0xFF;
            if (sLen == 0) continue;

            String w = wordsSnapshot.get(rank);
            int curSeq = 0;
            char prev = 0;
            for (int i = 0; i < w.length() && curSeq < sLen; i++) {
                char c = w.charAt(i);
                if (c >= 'A' && c <= 'Z') c = (char) (c + ('a' - 'A'));
                if (c >= 'a' && c <= 'z' && c != prev) {
                    byte kIdx = (byte) (c - 'a');
                    seqTmp[curSeq] = kIdx;
                    rawX[curSeq] = kx[kIdx];
                    rawY[curSeq] = ky[kIdx];
                    curSeq++;
                    prev = c;
                }
            }

            float idealLen = computeSegmentLengths(rawX, rawY, sLen, segLens);
            resampleWithSegLens(rawX, rawY, sLen, segLens, idealLen, locX, locY);
            normalizeShape(locX, locY, shpX, shpY);

            float freqPen = (float) (0.46 * (Math.log(rank + 2.0) / logMax));
            if (w.length() == 2 && !COMMON_TWO_LETTER.contains(w.toLowerCase(Locale.US)) && rank >= 400) {
                freqPen += 0.42f;
            }
            if (validFlags[rank] != 0 && CONTRACTION_TIEBREAK.contains(w)) {
                freqPen += 0.065f;
            }

            int bIdx = validBuckets[rank] & 0xFFFF;
            int tid = bucketCursor[bIdx]++;
            words[tid] = w;
            baseFreqPenalty[tid] = freqPen;
            idealLenArr[tid] = idealLen;
            seqOffset[tid] = seqCursor;
            seqLenArr[tid] = (byte) sLen;
            doubleMaskArr[tid] = validDoubleMask[rank];

            System.arraycopy(seqTmp, 0, seqSlab, seqCursor, sLen);
            seqCursor += sLen;

            int slabBase = tid * SAMPLES;
            System.arraycopy(locX, 0, locXSlab, slabBase, SAMPLES);
            System.arraycopy(locY, 0, locYSlab, slabBase, SAMPLES);
            System.arraycopy(shpX, 0, shpXSlab, slabBase, SAMPLES);
            System.arraycopy(shpY, 0, shpYSlab, slabBase, SAMPLES);
        }

        // Compute normalized key bounding box for atomic aspect-ratio projection during resizes
        float minKX = Float.MAX_VALUE, maxKX = -Float.MAX_VALUE;
        float minKY = Float.MAX_VALUE, maxKY = -Float.MAX_VALUE;
        for (int i = 0; i < 26; i++) {
            if (kx[i] < minKX) minKX = kx[i];
            if (kx[i] > maxKX) maxKX = kx[i];
            if (ky[i] < minKY) minKY = ky[i];
            if (ky[i] > maxKY) maxKY = ky[i];
        }

        return new IndexSnapshot(
                job.geoGen,
                kx, ky,
                minKX, maxKX - minKX, minKY, maxKY - minKY,
                bucketStart, bucketEnd,
                words, baseFreqPenalty, idealLenArr,
                seqOffset, seqLenArr, doubleMaskArr,
                seqSlab, locXSlab, locYSlab, shpXSlab, shpYSlab
        );
    }

    /**
     * Decodes a completed swipe path into up to 3 top-ranked dictionary words.
     */
    public List<String> decode(float[] pxX, float[] pxY, int count, float keyWidth,
                               Map<String, Integer> userBoost) {
        return decodeInternal(pxX, pxY, count, keyWidth, userBoost, null, null, false);
    }

    /**
     * Context-aware swipe decoder incorporating WordEngine smoothed bigram context.
     */
    public List<String> decode(float[] pxX, float[] pxY, int count, float keyWidth,
                               Map<String, Integer> userBoost, String prevWord, WordEngine engine) {
        return decodeInternal(pxX, pxY, count, keyWidth, userBoost, prevWord, engine, false);
    }

    /**
     * Sub-0.5ms live mid-swipe preview decoder (top-3 start/end keys + tighter pruning).
     */
    public List<String> decodePreview(float[] pxX, float[] pxY, int count, float keyWidth,
                                      Map<String, Integer> userBoost) {
        return decodeInternal(pxX, pxY, count, keyWidth, userBoost, null, null, true);
    }

    /**
     * Context-aware sub-0.5ms live mid-swipe preview decoder.
     */
    public List<String> decodePreview(float[] pxX, float[] pxY, int count, float keyWidth,
                                      Map<String, Integer> userBoost, String prevWord, WordEngine engine) {
        return decodeInternal(pxX, pxY, count, keyWidth, userBoost, prevWord, engine, true);
    }

    private List<String> decodeInternal(float[] pxX, float[] pxY, int count, float keyWidth,
                                        Map<String, Integer> userBoost,
                                        String prevWord, WordEngine engine,
                                        boolean previewMode) {
        final IndexSnapshot snap = this.index;
        if (snap == null || pxX == null || pxY == null
                || !Float.isFinite(keyWidth) || keyWidth <= 1f) {
            return Collections.emptyList();
        }
        int safeCount = Math.min(count, Math.min(pxX.length, pxY.length));
        if (safeCount < 2) {
            return Collections.emptyList();
        }

        final DecodeScratch sc = SCRATCH.get();
        sc.ensurePointCapacity(safeCount);
        final float[] rawNormX = sc.rawNormX;
        final float[] rawNormY = sc.rawNormY;
        final float[] ux = sc.ux;
        final float[] uy = sc.uy;

        // Atomic aspect-ratio matching when a geometry resize rebuild is still in flight
        final LiveGeometry live = this.liveGeo;
        final boolean useAffine = (live != null && live.geoGen != snap.geoGen
                && live.rawSpanX > 1f && live.rawSpanY > 1f
                && snap.spanKeyX > 0.1f && snap.spanKeyY > 0.1f);
        final float invLiveSpanX = useAffine ? (snap.spanKeyX / live.rawSpanX) : 0f;
        final float invLiveSpanY = useAffine ? (snap.spanKeyY / live.rawSpanY) : 0f;
        final float invKeyWidth = 1f / keyWidth;

        int rawPts = 0;
        int nPts = 0;
        for (int i = 0; i < safeCount; i++) {
            float rx = pxX[i];
            float ry = pxY[i];
            if (!Float.isFinite(rx) || !Float.isFinite(ry)) continue;
            float nx;
            float ny;
            if (useAffine) {
                nx = snap.minKeyX + (rx - live.rawMinX) * invLiveSpanX;
                ny = snap.minKeyY + (ry - live.rawMinY) * invLiveSpanY;
            } else {
                nx = rx * invKeyWidth;
                ny = ry * invKeyWidth;
            }
            rawNormX[rawPts] = nx;
            rawNormY[rawPts] = ny;
            rawPts++;

            if (nPts == 0 || Math.abs(nx - ux[nPts - 1]) > 1e-4f || Math.abs(ny - uy[nPts - 1]) > 1e-4f) {
                ux[nPts] = nx;
                uy[nPts] = ny;
                nPts++;
            }
        }
        if (nPts < 2) return Collections.emptyList();

        // Trim thumb lift-off recoil hook: a short sharp reverse tail at the final sample
        if (nPts >= 6) {
            float tx = ux[nPts - 1] - ux[nPts - 2];
            float ty = uy[nPts - 1] - uy[nPts - 2];
            float px = ux[nPts - 2] - ux[nPts - 3];
            float py = uy[nPts - 2] - uy[nPts - 3];
            float tLen2 = tx * tx + ty * ty;
            float pLen2 = px * px + py * py;
            if (tLen2 > 1e-6f && tLen2 < 0.22f && pLen2 > 1e-4f) {
                float dot = (tx * px + ty * py) / (float) Math.sqrt(tLen2 * pLen2);
                if (dot < -0.35f) nPts--;
            }
        }

        // Corner-preserving 3-point smoothing on interior samples (smooths digitizer jitter without rounding sharp letter turns)
        if (nPts >= 5) {
            float prevX = ux[0];
            float prevY = uy[0];
            for (int i = 1; i < nPts - 1; i++) {
                float curX = ux[i];
                float curY = uy[i];
                float nextX = ux[i + 1];
                float nextY = uy[i + 1];
                float v1x = curX - prevX, v1y = curY - prevY;
                float v2x = nextX - curX, v2y = nextY - curY;
                float l1Sq = v1x * v1x + v1y * v1y;
                float l2Sq = v2x * v2x + v2y * v2y;
                if (l1Sq > 1e-6f && l2Sq > 1e-6f) {
                    float dot = v1x * v2x + v1y * v2y;
                    if (dot > 0f && dot * dot > 0.16f * l1Sq * l2Sq) {
                        ux[i] = prevX * 0.20f + curX * 0.60f + nextX * 0.20f;
                        uy[i] = prevY * 0.20f + curY * 0.60f + nextY * 0.20f;
                    }
                }
                prevX = curX;
                prevY = curY;
            }
        }

        float uLen = computeSegmentLengths(ux, uy, nPts, sc.segLens);
        if (!Float.isFinite(uLen) || uLen < 0.28f) return Collections.emptyList();

        final float[] kx = snap.keyX;
        final float[] ky = snap.keyY;

        int maxSE = previewMode ? PREVIEW_START_END_KEYS : MAX_START_END_KEYS;
        int nStart = findNearestKeys(kx, ky, ux[0], uy[0], 1.95f, sc.startKeys, sc.startDists, maxSE);
        int nEnd = findNearestKeys(kx, ky, ux[nPts - 1], uy[nPts - 1], 1.95f, sc.endKeys, sc.endDists, maxSE);
        if (nStart == 0 || nEnd == 0) return Collections.emptyList();

        final float[] uLocX = sc.uLocX;
        final float[] uLocY = sc.uLocY;
        resampleWithSegLens(ux, uy, nPts, sc.segLens, uLen, uLocX, uLocY);

        final float[] uShpX = sc.uShpX;
        final float[] uShpY = sc.uShpY;
        normalizeShape(uLocX, uLocY, uShpX, uShpY);

        // Adaptive 1/2-sample inflection corner extraction
        final float[] cornerX = sc.cornerX;
        final float[] cornerY = sc.cornerY;
        int nCorners = extractCorners(uLocX, uLocY, uLen, sc.cos1, sc.cos2, sc.effCos, cornerX, cornerY);

        // Precompute 26x28 keySamplePen LUT ONCE (728 sqrts total with consistent 0.88f Y damping)
        final float[] keySamplePen = sc.keySamplePen;
        for (int k = 0; k < 26; k++) {
            float kxv = kx[k];
            float kyv = ky[k];
            int row = k * SAMPLES;
            for (int s = 0; s < SAMPLES; s++) {
                float dx = uLocX[s] - kxv;
                float dy = (uLocY[s] - kyv) * Y_DAMP;
                float d = (float) Math.sqrt(dx * dx + dy * dy);
                float pen = d - 0.28f;
                keySamplePen[row + s] = pen > 0f ? pen : 0f;
            }
        }

        // Precompute nCorners x 26 cornerKeyDist LUT ONCE (<= 416 sqrts total with 0.88f Y damping)
        final float[] cornerKeyDist = sc.cornerKeyDist;
        for (int c = 0; c < nCorners; c++) {
            float cxv = cornerX[c];
            float cyv = cornerY[c];
            int row = c * 26;
            for (int k = 0; k < 26; k++) {
                float dx = kx[k] - cxv;
                float dy = (ky[k] - cyv) * Y_DAMP;
                cornerKeyDist[row + k] = (float) Math.sqrt(dx * dx + dy * dy);
            }
        }

        // Detect per-key dwell / micro-reversal / loop signal for double-letter words ("too", "off", "add", "bee")
        final float[] keyDwellScore = sc.keyDwellScore;
        final int dwellKeyMask = previewMode
                ? 0
                : computeKeyDwell(kx, ky, rawNormX, rawNormY, rawPts, keyDwellScore);

        final String normPrev = (engine != null && prevWord != null && !prevWord.isEmpty())
                ? engine.normalizeBigramPrev(prevWord)
                : null;
        final boolean hasUserBoost = (userBoost != null && !userBoost.isEmpty());
        // ── A5: vocab ── the engine also credits personal memory without a previous word
        final float fixedCreditMax = (hasUserBoost ? 0.28f : 0f) + (engine != null ? 0.26f : 0f);

        // Flat slab references
        final int[] bucketStart = snap.bucketStart;
        final int[] bucketEnd = snap.bucketEnd;
        final String[] words = snap.words;
        final float[] baseFreqPenArr = snap.baseFreqPenalty;
        final float[] idealLenArr = snap.idealLen;
        final int[] seqOffsetArr = snap.seqOffset;
        final byte[] seqLenArr = snap.seqLen;
        final int[] doubleMaskArr = snap.doubleMask;
        final byte[] seqSlab = snap.seqSlab;
        final float[] locXSlab = snap.locXSlab;
        final float[] locYSlab = snap.locYSlab;
        final float[] shpXSlab = snap.shpXSlab;
        final float[] shpYSlab = snap.shpYSlab;

        final float[] dpPrev = sc.dpPrev;
        final float[] dpCurr = sc.dpCurr;

        // Zero-allocation 3-slot top-K tracker
        final String[] topWords = sc.topWords;
        final float[] topCosts = sc.topCosts;
        int topCount = 0;
        float cutoff = Float.MAX_VALUE;

        final float maxLocCost = previewMode ? 2.65f : 3.15f;
        final float maxAnchorSum = previewMode ? 12.2f : 15.4f;
        final float u5x = uLocX[5], u5y = uLocY[5];
        final float u11x = uLocX[11], u11y = uLocY[11];
        final float u17x = uLocX[17], u17y = uLocY[17];
        final float u22x = uLocX[22], u22y = uLocY[22];

        for (int si = 0; si < nStart; si++) {
            int sk = sc.startKeys[si];
            float sDist = sc.startDists[si];
            int rowBase = sk * 26;
            for (int ei = 0; ei < nEnd; ei++) {
                int ek = sc.endKeys[ei];
                int bIdx = rowBase + ek;
                int bStart = bucketStart[bIdx];
                int bEnd = bucketEnd[bIdx];
                if (bStart >= bEnd) continue;

                float endWeighted = (sDist * 1.15f + sc.endDists[ei] * 1.25f) * 0.58f;

                for (int tid = bStart; tid < bEnd; tid++) {
                    float tIdealLen = idealLenArr[tid];
                    // Fast length-ratio pre-filter
                    if (uLen < tIdealLen * 0.38f - 0.90f || uLen > tIdealLen * 2.35f + 2.6f) {
                        continue;
                    }

                    float lenRatioDiff = Math.abs(uLen - tIdealLen) / Math.max(1.8f, tIdealLen);
                    float tFreqPen = baseFreqPenArr[tid];
                    int dm = doubleMaskArr[tid] & dwellKeyMask;
                    float maxCredit = fixedCreditMax + (dm != 0 ? 0.14f : 0f);
                    float baseLower = endWeighted + lenRatioDiff * 0.20f + tFreqPen - maxCredit;
                    if (topCount == MAX_RESULTS && baseLower >= cutoff) {
                        continue;
                    }

                    int slabBase = tid * SAMPLES;

                    // 4-Anchor branch-and-bound pre-filter (samples 5, 11, 17, 22) with 0.88f Y damping
                    float adx0 = u5x - locXSlab[slabBase + 5];
                    float ady0 = (u5y - locYSlab[slabBase + 5]) * Y_DAMP;
                    float adx1 = u11x - locXSlab[slabBase + 11];
                    float ady1 = (u11y - locYSlab[slabBase + 11]) * Y_DAMP;
                    float adx2 = u17x - locXSlab[slabBase + 17];
                    float ady2 = (u17y - locYSlab[slabBase + 17]) * Y_DAMP;
                    float adx3 = u22x - locXSlab[slabBase + 22];
                    float ady3 = (u22y - locYSlab[slabBase + 22]) * Y_DAMP;
                    float anchorSum = (float) Math.sqrt(adx0 * adx0 + ady0 * ady0)
                            + (float) Math.sqrt(adx1 * adx1 + ady1 * ady1)
                            + (float) Math.sqrt(adx2 * adx2 + ady2 * ady2)
                            + (float) Math.sqrt(adx3 * adx3 + ady3 * ady3);
                    if (anchorSum > maxAnchorSum) continue;
                    if (topCount == MAX_RESULTS && baseLower + anchorSum * (1.12f / SAMPLES) >= cutoff) {
                        continue;
                    }

                    // Channel 1: Absolute location L2 curve (with 0.88f Y damping) + running early exit
                    float locMaxSum = maxLocCost * SAMPLES;
                    if (topCount == MAX_RESULTS) {
                        float budgetLocSum = (cutoff - baseLower) * (SAMPLES / 1.12f);
                        if (budgetLocSum < locMaxSum) locMaxSum = budgetLocSum;
                    }
                    float locSum = 0f;
                    boolean pruned = false;
                    for (int k = 0; k < SAMPLES; k++) {
                        float dx1 = uLocX[k] - locXSlab[slabBase + k];
                        float dy1 = (uLocY[k] - locYSlab[slabBase + k]) * Y_DAMP;
                        locSum += (float) Math.sqrt(dx1 * dx1 + dy1 * dy1);
                        if (locSum > locMaxSum) {
                            pruned = true;
                            break;
                        }
                    }
                    if (pruned) continue;
                    float locWeighted = (locSum / SAMPLES) * 1.12f;

                    // Channel 2: Scale-normalized shape L2 curve + running early exit
                    float shpMaxSum = (topCount == MAX_RESULTS)
                            ? (cutoff - baseLower - locWeighted) * (SAMPLES / 0.68f)
                            : Float.MAX_VALUE;
                    float shpSum = 0f;
                    for (int k = 0; k < SAMPLES; k++) {
                        float dx2 = uShpX[k] - shpXSlab[slabBase + k];
                        float dy2 = uShpY[k] - shpYSlab[slabBase + k];
                        shpSum += (float) Math.sqrt(dx2 * dx2 + dy2 * dy2);
                        if (shpSum > shpMaxSum) {
                            pruned = true;
                            break;
                        }
                    }
                    if (pruned) continue;
                    float shpWeighted = (shpSum / SAMPLES) * 0.68f;

                    // Channel 3: Exact Monotonic DP letter-to-stroke alignment using precomputed LUT
                    int seqOff = seqOffsetArr[tid];
                    int sLen = seqLenArr[tid] & 0xFF;
                    float alignBudget = (topCount == MAX_RESULTS)
                            ? (cutoff - baseLower - locWeighted - shpWeighted) / 1.55f
                            : Float.MAX_VALUE;
                    float alignCost = dpMonotonicAlignmentCost(
                            seqSlab, seqOff, sLen, keySamplePen, dpPrev, dpCurr, alignBudget);
                    if (alignCost > alignBudget) continue;
                    float alignWeighted = alignCost * 1.55f;

                    // Channel 4: Unexplained inflection corner penalty using precomputed LUT
                    float cornerCost = cornerCoverageCost(seqSlab, seqOff, sLen, cornerKeyDist, nCorners);

                    // Channel 5 & 6: Log-frequency prior + user boost + contextual bigram + double-letter dwell
                    String word = words[tid];
                    float freqPenalty = tFreqPen;
                    if (hasUserBoost) {
                        Integer ub = userBoost.get(word);
                        if (ub != null && ub > 0) {
                            freqPenalty -= Math.min(0.28f, ub * 0.045f);
                        }
                    }
                    if (engine != null) {
                        float bg = engine.bigramBonusNormalized(normPrev, word);
                        if (bg > 0f) {
                            freqPenalty -= bg * 0.26f;
                        }
                    }
                    if (dm != 0) {
                        freqPenalty -= maxDwellForMask(dm, keyDwellScore) * 0.14f;
                    }

                    float totalCost = locWeighted
                            + shpWeighted
                            + endWeighted
                            + alignWeighted
                            + cornerCost * 1.05f
                            + lenRatioDiff * 0.20f
                            + freqPenalty;

                    if (Float.isFinite(totalCost) && (topCount < MAX_RESULTS || totalCost < cutoff)
                            && !isBlockedWord(engine, word)) { // ── A5: vocab ──
                        topCount = insertTopResult(topWords, topCosts, topCount, word, totalCost);
                        if (topCount == MAX_RESULTS) {
                            cutoff = topCosts[MAX_RESULTS - 1];
                        }
                    }
                }
            }
        }

        if (topCount == 0) return Collections.emptyList();
        List<String> out = new ArrayList<>(topCount);
        for (int i = 0; i < topCount; i++) {
            out.add(topWords[i]);
            topWords[i] = null;
        }
        return out;
    }

    /**
     * Zero-sqrt O(N * SAMPLES) monotonic DP alignment using precomputed 26x28 keySamplePen LUT,
     * with monotonic row-minimum branch-and-bound early exit.
     */
    private static float dpMonotonicAlignmentCost(byte[] seqSlab, int seqOff, int n,
                                                  float[] keySamplePen,
                                                  float[] prev, float[] curr,
                                                  float maxAllowedAvg) {
        if (n < 2) return 0f;
        final float maxAllowedSum = (maxAllowedAvg < 1e5f) ? (maxAllowedAvg * n) : 1e9f;

        int row0 = (seqSlab[seqOff] & 0xFF) * SAMPLES;
        prev[0] = keySamplePen[row0];
        prev[1] = keySamplePen[row0 + 1] + 0.04f;
        prev[2] = keySamplePen[row0 + 2] + 0.08f;
        for (int s = 3; s < SAMPLES; s++) {
            prev[s] = 1e6f;
        }

        for (int i = 1; i < n; i++) {
            int row = (seqSlab[seqOff + i] & 0xFF) * SAMPLES;
            float runMin = 1e6f;
            float rowBest = 1e6f;
            for (int s = 0; s < SAMPLES; s++) {
                float p = prev[s];
                if (p < runMin) runMin = p;
                float val = runMin + keySamplePen[row + s];
                curr[s] = val;
                if (val < rowBest) rowBest = val;
            }
            if (rowBest > maxAllowedSum) {
                return maxAllowedAvg + 1f;
            }
            float[] tmp = prev;
            prev = curr;
            curr = tmp;
        }

        float bestEnd = prev[SAMPLES - 1];
        for (int s = SAMPLES - 3; s < SAMPLES - 1; s++) {
            float cand = prev[s] + (SAMPLES - 1 - s) * 0.04f;
            if (cand < bestEnd) bestEnd = cand;
        }
        return bestEnd / n;
    }

    /**
     * Zero-sqrt unexplained corner penalty using precomputed nCorners x 26 cornerKeyDist LUT.
     */
    private static float cornerCoverageCost(byte[] seqSlab, int seqOff, int n,
                                            float[] cornerKeyDist, int nCorners) {
        if (nCorners == 0) return 0f;
        float excessSum = 0f;
        for (int c = 0; c < nCorners; c++) {
            int row = c * 26;
            float minD = Float.MAX_VALUE;
            for (int i = 0; i < n; i++) {
                float d = cornerKeyDist[row + (seqSlab[seqOff + i] & 0xFF)];
                if (d < minD) minD = d;
            }
            if (minD > 0.65f) {
                excessSum += (minD - 0.65f);
            }
        }
        return Math.min(3.0f, excessSum * 0.55f);
    }

    /**
     * Adaptive 1/2-sample inflection corner extraction:
     * captures sharp 180-degree hairpin reversals on short words (e.g. "were", "dad", "mom")
     * and dense turns on 10+ letter words without introducing jitter on smooth glides.
     */
    private static int extractCorners(float[] x, float[] y, float uLen,
                                      float[] cos1, float[] cos2, float[] effCos,
                                      float[] outX, float[] outY) {
        Arrays.fill(cos1, 2.0f);
        Arrays.fill(cos2, 2.0f);
        Arrays.fill(effCos, 2.0f);

        // Stride-1 turning cosine (captures tight hairpin apexes)
        for (int i = 1; i < SAMPLES - 1; i++) {
            float v1x = x[i] - x[i - 1];
            float v1y = y[i] - y[i - 1];
            float v2x = x[i + 1] - x[i];
            float v2y = y[i + 1] - y[i];
            float l1 = (float) Math.sqrt(v1x * v1x + v1y * v1y);
            float l2 = (float) Math.sqrt(v2x * v2x + v2y * v2y);
            if (l1 >= 0.045f && l2 >= 0.045f) {
                cos1[i] = (v1x * v2x + v1y * v2y) / (l1 * l2);
            }
        }

        // Stride-2 turning cosine (smooths micro-jitter on standard glides)
        for (int i = 2; i < SAMPLES - 2; i++) {
            float v1x = x[i] - x[i - 2];
            float v1y = y[i] - y[i - 2];
            float v2x = x[i + 2] - x[i];
            float v2y = y[i + 2] - y[i];
            float l1 = (float) Math.sqrt(v1x * v1x + v1y * v1y);
            float l2 = (float) Math.sqrt(v2x * v2x + v2y * v2y);
            if (l1 >= 0.08f && l2 >= 0.08f) {
                cos2[i] = (v1x * v2x + v1y * v2y) / (l1 * l2);
            }
        }

        boolean denseLong = uLen > 11.5f;
        for (int i = 1; i < SAMPLES - 1; i++) {
            float c1 = cos1[i];
            float c2 = cos2[i];
            if (c1 < -0.15f) {
                // Sharp hairpin reversal (> ~99 degrees): trust exact stride-1 apex
                effCos[i] = c1;
            } else if (denseLong && c1 < 0.65f) {
                // Dense long word: avoid stride-2 aliasing across adjacent turns
                effCos[i] = Math.min(c1, c2);
            } else if (c2 < 2.0f) {
                effCos[i] = c2;
            } else if (c1 < 0.55f) {
                // Stride-2 chord collapsed on a tight local reversal: fall back to stride-1
                effCos[i] = c1;
            }
        }

        int count = 0;
        int lastPicked = -4;
        for (int i = 1; i < SAMPLES - 1 && count < MAX_CORNERS; i++) {
            float c = effCos[i];
            if (c < 0.74f && c <= effCos[i - 1] && c <= effCos[i + 1]) {
                int minSep = (denseLong || c < -0.15f) ? 1 : 2;
                if (i - lastPicked >= minSep) {
                    outX[count] = x[i];
                    outY[count] = y[i];
                    count++;
                    lastPicked = i;
                } else if (count > 0 && c < effCos[lastPicked]) {
                    outX[count - 1] = x[i];
                    outY[count - 1] = y[i];
                    lastPicked = i;
                }
            }
        }
        return count;
    }

    /**
     * Detects intentional dwell pauses, micro-wiggles, or small loops on individual keys
     * from the raw (pre-deduplicated) touch stream to disambiguate double-letter words
     * ("too"/"to", "off"/"of", "add"/"ad", "bee"/"be").
     */
    private static int computeKeyDwell(float[] kx, float[] ky,
                                       float[] rx, float[] ry, int rawPts,
                                       float[] outScore) {
        Arrays.fill(outScore, 0f);
        if (rawPts < 5) return 0;

        int runKey = -1;
        int runSamples = 0;
        float runPath = 0f;
        boolean runReversal = false;

        // Skip initial 2 touch-down settling points so slow swipe starts don't falsely trigger doubles
        for (int i = 2; i < rawPts; i++) {
            float px = rx[i];
            float py = ry[i];

            int nearest = -1;
            float bestD2 = 0.48f * 0.48f;
            for (int k = 0; k < 26; k++) {
                float dx = kx[k] - px;
                float dy = (ky[k] - py) * Y_DAMP;
                float d2 = dx * dx + dy * dy;
                if (d2 < bestD2) {
                    bestD2 = d2;
                    nearest = k;
                }
            }

            if (nearest >= 0 && nearest == runKey) {
                runSamples++;
                float sdx = px - rx[i - 1];
                float sdy = py - ry[i - 1];
                runPath += (float) Math.sqrt(sdx * sdx + sdy * sdy);
                if (i + 1 < rawPts) {
                    float n1x = px - rx[i - 1];
                    float n1y = py - ry[i - 1];
                    float n2x = rx[i + 1] - px;
                    float n2y = ry[i + 1] - py;
                    float l1 = n1x * n1x + n1y * n1y;
                    float l2 = n2x * n2x + n2y * n2y;
                    if (l1 > 0.0004f && l2 > 0.0004f && (n1x * n2x + n1y * n2y) < 0f) {
                        runReversal = true;
                    }
                }
            } else {
                if (runKey >= 0) {
                    recordDwellRun(outScore, runKey, runSamples, runPath, runReversal, false);
                }
                runKey = nearest;
                runSamples = (nearest >= 0) ? 1 : 0;
                runPath = 0f;
                runReversal = false;
            }
        }
        if (runKey >= 0) {
            recordDwellRun(outScore, runKey, runSamples, runPath, runReversal, true);
        }

        int mask = 0;
        for (int k = 0; k < 26; k++) {
            if (outScore[k] > 0.20f) {
                mask |= (1 << k);
            }
        }
        return mask;
    }

    private static void recordDwellRun(float[] outScore, int key, int samples,
                                       float pathInKey, boolean hasReversal, boolean isEndKey) {
        float s = 0f;
        int minSamples = isEndKey ? 4 : 5;
        if (samples >= minSamples) {
            s += Math.min(0.65f, (samples - minSamples + 1) * 0.16f);
        }
        if (pathInKey >= 0.52f) {
            s += Math.min(0.75f, (pathInKey - 0.35f) * 0.90f);
        }
        if (hasReversal && (samples >= 3 || pathInKey >= 0.25f)) {
            s += 0.65f;
        }
        if (s > 1.0f) s = 1.0f;
        if (s > outScore[key]) {
            outScore[key] = s;
        }
    }

    private static float maxDwellForMask(int mask, float[] keyDwellScore) {
        float best = 0f;
        int m = mask;
        while (m != 0) {
            int bit = Integer.numberOfTrailingZeros(m);
            float v = keyDwellScore[bit];
            if (v > best) best = v;
            m &= (m - 1);
        }
        return best;
    }

    private static int findNearestKeys(float[] keyX, float[] keyY, float x, float y,
                                       float maxRadius, int[] outKeys, float[] outDists, int limit) {
        int found = 0;
        float maxR2 = maxRadius * maxRadius;
        for (int k = 0; k < 26; k++) {
            float dx = keyX[k] - x;
            float dy = (keyY[k] - y) * Y_DAMP;
            float d2 = dx * dx + dy * dy;
            if (d2 > maxR2) continue;
            float d = (float) Math.sqrt(d2);
            int pos = found;
            if (pos < limit) {
                found++;
            } else if (d >= outDists[limit - 1]) {
                continue;
            } else {
                pos = limit - 1;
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

    private static int insertTopResult(String[] words, float[] costs, int count, String word, float cost) {
        for (int i = 0; i < count; i++) {
            if (words[i].equals(word)) {
                if (cost >= costs[i]) return count;
                costs[i] = cost;
                int p = i;
                while (p > 0 && costs[p] < costs[p - 1]) {
                    float tc = costs[p];
                    costs[p] = costs[p - 1];
                    costs[p - 1] = tc;
                    String tw = words[p];
                    words[p] = words[p - 1];
                    words[p - 1] = tw;
                    p--;
                }
                return count;
            }
        }
        int pos;
        if (count < MAX_RESULTS) {
            pos = count++;
        } else if (cost >= costs[MAX_RESULTS - 1]) {
            return count;
        } else {
            pos = MAX_RESULTS - 1;
        }
        while (pos > 0 && cost < costs[pos - 1]) {
            costs[pos] = costs[pos - 1];
            words[pos] = words[pos - 1];
            pos--;
        }
        costs[pos] = cost;
        words[pos] = word;
        return count;
    }

    /**
     * Single-pass segment-length computation (reused by resampleWithSegLens with zero extra sqrts).
     */
    private static float computeSegmentLengths(float[] x, float[] y, int n, float[] outSegLens) {
        float total = 0f;
        for (int i = 0; i < n - 1; i++) {
            float dx = x[i + 1] - x[i];
            float dy = y[i + 1] - y[i];
            float len = (float) Math.sqrt(dx * dx + dy * dy);
            outSegLens[i] = len;
            total += len;
        }
        return total;
    }

    private static void resampleWithSegLens(float[] x, float[] y, int n,
                                            float[] segLens, float total,
                                            float[] outX, float[] outY) {
        if (n <= 1 || !Float.isFinite(total) || total < 1e-4f) {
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
                float segLen = segLens[seg];
                if (acc + segLen >= target) break;
                acc += segLen;
                seg++;
            }
            float segLen = segLens[seg];
            float t = segLen > 1e-5f ? Math.max(0f, Math.min(1f, (target - acc) / segLen)) : 0f;
            outX[k] = x[seg] + t * (x[seg + 1] - x[seg]);
            outY[k] = y[seg] + t * (y[seg + 1] - y[seg]);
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

    // ===================== IMMUTABLE SNAPSHOT, BUILD JOB & SCRATCH STRUCTURES =====================

    private static final class LiveGeometry {
        final float rawMinX;
        final float rawSpanX;
        final float rawMinY;
        final float rawSpanY;
        final float keyWidth;
        final int geoGen;

        LiveGeometry(float rawMinX, float rawSpanX, float rawMinY, float rawSpanY,
                     float keyWidth, int geoGen) {
            this.rawMinX = rawMinX;
            this.rawSpanX = rawSpanX;
            this.rawMinY = rawMinY;
            this.rawSpanY = rawSpanY;
            this.keyWidth = keyWidth;
            this.geoGen = geoGen;
        }
    }

    private static final class BuildJob {
        final int gen;
        final int geoGen;
        final List<String> words;
        final float[] keyX;
        final float[] keyY;

        BuildJob(int gen, int geoGen, List<String> words, float[] keyX, float[] keyY) {
            this.gen = gen;
            this.geoGen = geoGen;
            this.words = words;
            this.keyX = keyX;
            this.keyY = keyY;
        }
    }

    private static final class IndexSnapshot {
        final int geoGen;
        final float[] keyX;
        final float[] keyY;
        final float minKeyX;
        final float spanKeyX;
        final float minKeyY;
        final float spanKeyY;

        final int[] bucketStart;
        final int[] bucketEnd;
        final String[] words;
        final float[] baseFreqPenalty;
        final float[] idealLen;
        final int[] seqOffset;
        final byte[] seqLen;
        final int[] doubleMask;

        final byte[] seqSlab;
        final float[] locXSlab;
        final float[] locYSlab;
        final float[] shpXSlab;
        final float[] shpYSlab;

        IndexSnapshot(int geoGen, float[] keyX, float[] keyY,
                      float minKeyX, float spanKeyX, float minKeyY, float spanKeyY,
                      int[] bucketStart, int[] bucketEnd,
                      String[] words, float[] baseFreqPenalty, float[] idealLen,
                      int[] seqOffset, byte[] seqLen, int[] doubleMask,
                      byte[] seqSlab, float[] locXSlab, float[] locYSlab,
                      float[] shpXSlab, float[] shpYSlab) {
            this.geoGen = geoGen;
            this.keyX = keyX;
            this.keyY = keyY;
            this.minKeyX = minKeyX;
            this.spanKeyX = spanKeyX;
            this.minKeyY = minKeyY;
            this.spanKeyY = spanKeyY;
            this.bucketStart = bucketStart;
            this.bucketEnd = bucketEnd;
            this.words = words;
            this.baseFreqPenalty = baseFreqPenalty;
            this.idealLen = idealLen;
            this.seqOffset = seqOffset;
            this.seqLen = seqLen;
            this.doubleMask = doubleMask;
            this.seqSlab = seqSlab;
            this.locXSlab = locXSlab;
            this.locYSlab = locYSlab;
            this.shpXSlab = shpXSlab;
            this.shpYSlab = shpYSlab;
        }
    }

    private static final class DecodeScratch {
        float[] rawNormX = new float[256];
        float[] rawNormY = new float[256];
        float[] ux = new float[256];
        float[] uy = new float[256];
        float[] segLens = new float[256];

        final float[] uLocX = new float[SAMPLES];
        final float[] uLocY = new float[SAMPLES];
        final float[] uShpX = new float[SAMPLES];
        final float[] uShpY = new float[SAMPLES];

        final float[] cos1 = new float[SAMPLES];
        final float[] cos2 = new float[SAMPLES];
        final float[] effCos = new float[SAMPLES];
        final float[] cornerX = new float[MAX_CORNERS];
        final float[] cornerY = new float[MAX_CORNERS];

        final int[] startKeys = new int[MAX_START_END_KEYS];
        final float[] startDists = new float[MAX_START_END_KEYS];
        final int[] endKeys = new int[MAX_START_END_KEYS];
        final float[] endDists = new float[MAX_START_END_KEYS];

        final float[] keySamplePen = new float[26 * SAMPLES];
        final float[] cornerKeyDist = new float[MAX_CORNERS * 26];
        final float[] keyDwellScore = new float[26];

        final float[] dpPrev = new float[SAMPLES];
        final float[] dpCurr = new float[SAMPLES];

        final String[] topWords = new String[MAX_RESULTS];
        final float[] topCosts = new float[MAX_RESULTS];

        void ensurePointCapacity(int n) {
            if (n > rawNormX.length) {
                int cap = Math.max(n, rawNormX.length * 2);
                rawNormX = new float[cap];
                rawNormY = new float[cap];
                ux = new float[cap];
                uy = new float[cap];
                segLens = new float[cap];
            }
        }
    }
}
