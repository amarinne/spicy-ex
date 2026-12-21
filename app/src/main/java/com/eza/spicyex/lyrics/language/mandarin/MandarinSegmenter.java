package com.eza.spicyex.lyrics.language.mandarin;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Portable jieba DAG + HMM segmentation, kept from the existing verified reader.
 *
 * <p>The segmenter supplies feet (tokens), part-of-speech tags, and contained search subwords used
 * by the frozen eza式 sandhi and spelling layers. It has no reading authority: syllables come from
 * {@link MandarinG2pM} and may carry evidence ranges that cross these tokens.
 */
public final class MandarinSegmenter {
    /** One segmented surface inside a Han run. */
    public static final class Surface {
        public final String text;
        public final int start;
        public final int end;
        public final String tag;
        /** Contained search-subword ranges, relative to the surface. */
        public final List<int[]> subwords;

        Surface(String text, int start, int end, String tag, List<int[]> subwords) {
            this.text = text;
            this.start = start;
            this.end = end;
            this.tag = tag;
            this.subwords = subwords;
        }
    }

    private static final double[] LOG_SMALL = new double[4096];
    private static final double[] POW10 = {
            1e0, 1e1, 1e2, 1e3, 1e4, 1e5, 1e6, 1e7, 1e8, 1e9,
            1e10, 1e11, 1e12, 1e13, 1e14, 1e15, 1e16, 1e17, 1e18, 1e19,
            1e20, 1e21, 1e22
    };

    static {
        LOG_SMALL[0] = 0.0;
        for (int i = 1; i < LOG_SMALL.length; i++) LOG_SMALL[i] = Math.log(i);
    }

    /**
     * Compact flat open-addressed dictionary for jieba.tsv: stores words in a single {@code char[]}
     * blob and metadata in one packed {@code int[] meta} (8-bit tag + 24-bit frequency) plus
     * tag-filtered open-addressed {@code int[] index} ({@code (tag & TAG_MASK) | (id + 1)}).
     */
    private static final class JiebaTable {
        private static final int ID_MASK = 0x1F_FFFF;     // up to 2,097,151 entries
        private static final int TAG_MASK = ~ID_MASK;     // top 11 bits of mixed hash
        private static final int FREQ_MASK = 0xFF_FFFF;   // 24 bits: 0..16,777,214; 0xFFFFFF = overflow
        private static final int FREQ_OVERFLOW = 0xFF_FFFF;
        private static final int TAG_WIDE = 0xFF;

        char[] wordBlob;
        int wordBlobLen;
        int[] wordOffset;
        int[] meta; // (tagByte << 24) | (freq24)
        Map<Integer, Double> freqOverflow;
        short[] tagIdxWide;
        int[] index; // (tag & TAG_MASK) | (id + 1), 0 = empty
        int mask;
        int size;
        String[] tags;

        JiebaTable(int estEntries, int estChars) {
            int initEntries = Math.max(16, estEntries);
            int cap = 16;
            while (cap * 7L < (initEntries + 1L) * 10L) cap <<= 1;
            int initChars = Math.max(64, estChars);
            this.wordBlob = new char[initChars];
            this.wordOffset = new int[initEntries + 1];
            this.meta = new int[initEntries];
            this.index = new int[cap];
            this.mask = cap - 1;
        }

        void ensureWordSpace(int needed) {
            int required = wordBlobLen + needed;
            if (required > wordBlob.length) {
                int next = Math.max(required, wordBlob.length + (wordBlob.length >> 1));
                wordBlob = Arrays.copyOf(wordBlob, next);
            }
        }

        double logFreqAt(int id) {
            int f = meta[id] & FREQ_MASK;
            if (f != FREQ_OVERFLOW) return f < LOG_SMALL.length ? LOG_SMALL[f] : Math.log(f);
            double d = freqOverflow.get(id);
            return d == 0.0 ? 0.0 : Math.log(d);
        }

        boolean isPositiveFreq(int id) {
            int f = meta[id] & FREQ_MASK;
            if (f != FREQ_OVERFLOW) return f > 0;
            return freqOverflow.get(id) > 0.0;
        }

        double freqAt(int id) {
            int f = meta[id] & FREQ_MASK;
            return f != FREQ_OVERFLOW ? (double) f : freqOverflow.get(id);
        }

        String tagAt(int id) {
            int t = meta[id] >>> 24;
            if (t == TAG_WIDE) t = tagIdxWide[id] & 0xFFFF;
            return tags[t];
        }

        private void storeMeta(int id, int intFreq, double doubleFreq, int tag) {
            int fBits;
            if (intFreq >= 0 && intFreq < FREQ_OVERFLOW) {
                fBits = intFreq;
            } else {
                fBits = FREQ_OVERFLOW;
                if (freqOverflow == null) freqOverflow = new HashMap<>(8);
                freqOverflow.put(id, intFreq >= 0 ? (double) intFreq : doubleFreq);
            }
            int tBits;
            if (tag < TAG_WIDE) {
                tBits = tag;
            } else {
                tBits = TAG_WIDE;
                if (tagIdxWide == null) tagIdxWide = new short[meta.length];
                tagIdxWide[id] = (short) tag;
            }
            meta[id] = (tBits << 24) | fBits;
        }

        /** Inserts or replaces a decoded word, returning the delta to add to {@code total}. */
        double putDecodedWord(int wordStart, int wordLen, int hash, int intFreq,
                              double doubleFreq, int tag) {
            int mixed = mix(hash);
            int hTag = mixed & TAG_MASK;
            int slot = mixed & mask;
            int[] idx = index;
            int[] offs = wordOffset;
            char[] blob = wordBlob;
            while (true) {
                int stored = idx[slot];
                if (stored == 0) {
                    if ((size + 1L) * 10L >= idx.length * 7L) {
                        rehash();
                        idx = index;
                        slot = mixed & mask;
                        while (idx[slot] != 0) slot = (slot + 1) & mask;
                    }
                    if (size >= meta.length) {
                        int next = Math.max(size + 16, meta.length + (meta.length >> 1));
                        wordOffset = Arrays.copyOf(wordOffset, next + 1);
                        meta = Arrays.copyOf(meta, next);
                        if (tagIdxWide != null) tagIdxWide = Arrays.copyOf(tagIdxWide, next);
                    }
                    wordOffset[size + 1] = wordBlobLen;
                    storeMeta(size, intFreq, doubleFreq, tag);
                    idx[slot] = hTag | (size + 1);
                    size++;
                    return intFreq >= 0 ? (double) intFreq : doubleFreq;
                }
                if ((stored & TAG_MASK) == hTag) {
                    int existing = (stored & ID_MASK) - 1;
                    int eStart = offs[existing];
                    if (offs[existing + 1] - eStart == wordLen
                            && equalsBlob(blob, eStart, wordStart, wordLen)) {
                        wordBlobLen = wordStart;
                        double oldFreq = freqAt(existing);
                        double newFreq = intFreq >= 0 ? (double) intFreq : doubleFreq;
                        storeMeta(existing, intFreq, doubleFreq, tag);
                        return newFreq - oldFreq;
                    }
                }
                slot = (slot + 1) & mask;
            }
        }

        private static boolean equalsBlob(char[] blob, int a, int b, int len) {
            for (int i = 0; i < len; i++) {
                if (blob[a + i] != blob[b + i]) return false;
            }
            return true;
        }

        private void rehash() {
            int newCap = index.length << 1;
            int[] next = new int[newCap];
            int newMask = newCap - 1;
            char[] blob = wordBlob;
            int[] offs = wordOffset;
            for (int id = 0; id < size; id++) {
                int start = offs[id];
                int end = offs[id + 1];
                int h = 0;
                for (int i = start; i < end; i++) h = 31 * h + blob[i];
                int mixed = mix(h);
                int slot = mixed & newMask;
                while (next[slot] != 0) slot = (slot + 1) & newMask;
                next[slot] = (mixed & TAG_MASK) | (id + 1);
            }
            index = next;
            mask = newMask;
        }

        int find(char[] key, int len, int hash) {
            int mixed = mix(hash);
            int hTag = mixed & TAG_MASK;
            int slot = mixed & mask;
            int[] idx = index;
            int[] offs = wordOffset;
            char[] blob = wordBlob;
            while (true) {
                int stored = idx[slot];
                if (stored == 0) return -1;
                if ((stored & TAG_MASK) == hTag) {
                    int id = (stored & ID_MASK) - 1;
                    int start = offs[id];
                    if (offs[id + 1] - start == len) {
                        boolean eq = true;
                        for (int i = 0; i < len; i++) {
                            if (blob[start + i] != key[i]) {
                                eq = false;
                                break;
                            }
                        }
                        if (eq) return id;
                    }
                }
                slot = (slot + 1) & mask;
            }
        }

        int findSingleBmp(char c) {
            int mixed = mix(c);
            int hTag = mixed & TAG_MASK;
            int slot = mixed & mask;
            int[] idx = index;
            int[] offs = wordOffset;
            char[] blob = wordBlob;
            while (true) {
                int stored = idx[slot];
                if (stored == 0) return -1;
                if ((stored & TAG_MASK) == hTag) {
                    int id = (stored & ID_MASK) - 1;
                    int start = offs[id];
                    if (offs[id + 1] - start == 1 && blob[start] == c) return id;
                }
                slot = (slot + 1) & mask;
            }
        }

        private static int mix(int h) {
            h ^= h >>> 16;
            h *= 0x85ebca6b;
            return h ^ (h >>> 13);
        }
    }

    private static final int SCRATCH_MAX_LEN = 256;

    private static final class SegScratch {
        double[] score = new double[65];
        int[] next = new int[64];
        int[] bestId = new int[64];
        int[] segStarts = new int[64];
        int[] segEnds = new int[64];
        int[] segIds = new int[64];
        char[] keyBuf = new char[64];

        void ensure(int n) {
            if (n > next.length) {
                int cap = Math.max(n, next.length << 1);
                score = new double[cap + 1];
                next = new int[cap];
                bestId = new int[cap];
                segStarts = new int[cap];
                segEnds = new int[cap];
                segIds = new int[cap];
            }
            if (n * 2 + 2 > keyBuf.length) {
                keyBuf = new char[Math.max(n * 2 + 2, keyBuf.length << 1)];
            }
        }
    }

    private static final ThreadLocal<SegScratch> SEG_SCRATCH = ThreadLocal.withInitial(SegScratch::new);

    private final JiebaTable dictionary;
    private final double[] hmmStart = new double[4];
    private final double[][] transition = new double[4][4];
    private final IntDoubleMap[] emission = new IntDoubleMap[4];
    private final byte[] maxWordByFirstChar = new byte[65536];
    private double total;
    private final double logTotal;
    private int maxWord = 1;

    private MandarinSegmenter(byte[] jiebaBytes, byte[] hmmBytes) {
        this.dictionary = parseJieba(jiebaBytes);
        parseHmm(hmmBytes);
        if (!(total > 0) || dictionary.size == 0) {
            throw new IllegalArgumentException("Incomplete Mandarin segmentation data.");
        }
        this.logTotal = Math.log(total);
    }

    public int dictionarySize() {
        return dictionary.size;
    }

    /** Segment one Han run, using its normalized shadow code points. */
    public List<Surface> segment(String[] points) {
        if (points == null || points.length == 0) return Collections.emptyList();
        int[] cps = new int[points.length];
        for (int i = 0; i < points.length; i++) {
            cps[i] = points[i].codePointAt(0);
        }
        return segmentCps(cps, 0, cps.length);
    }

    /** Fast tag lookup for a single normalized Han code point (bypasses full DP segmentation). */
    String tagForSingleCp(int cp) {
        int id;
        if (cp <= 0xFFFF) {
            id = dictionary.findSingleBmp((char) cp);
        } else {
            char hi = Character.highSurrogate(cp);
            char lo = Character.lowSurrogate(cp);
            char[] pair = {hi, lo};
            id = dictionary.find(pair, 2, 31 * hi + lo);
        }
        return id < 0 ? "x" : dictionary.tagAt(id);
    }

    /** Direct code-point segmentation over {@code cps[runStart..runEnd)} without intermediate strings. */
    List<Surface> segmentCps(int[] cps, int runStart, int runEnd) {
        int n = runEnd - runStart;
        if (n <= 0) return Collections.emptyList();
        double[] score;
        int[] next;
        int[] bestId;
        int[] segStarts;
        int[] segEnds;
        int[] segIds;
        char[] keyBuf;
        if (n <= SCRATCH_MAX_LEN) {
            SegScratch sc = SEG_SCRATCH.get();
            sc.ensure(n);
            score = sc.score;
            next = sc.next;
            bestId = sc.bestId;
            segStarts = sc.segStarts;
            segEnds = sc.segEnds;
            segIds = sc.segIds;
            keyBuf = sc.keyBuf;
            score[n] = 0.0;
        } else {
            score = new double[n + 1];
            next = new int[n];
            bestId = new int[n];
            segStarts = new int[n];
            segEnds = new int[n];
            segIds = new int[n];
            keyBuf = new char[Math.min(maxWord, n) * 2 + 2];
        }
        double log = logTotal;
        for (int start = n - 1; start >= 0; start--) {
            double best = Double.NEGATIVE_INFINITY;
            int stop = start + 1;
            int stopId = -1;
            boolean found = false;
            int firstCp = cps[runStart + start];
            int maxForFirst = maxWordStartingWith(firstCp);
            int limit = Math.min(n, start + maxForFirst);
            int kLen = 0;
            int h = 0;
            for (int end = start + 1; end <= limit; end++) {
                int cp = cps[runStart + end - 1];
                if (cp <= 0xFFFF) {
                    if (kLen + 1 > keyBuf.length) keyBuf = Arrays.copyOf(keyBuf, keyBuf.length << 1);
                    char c = (char) cp;
                    keyBuf[kLen++] = c;
                    h = 31 * h + c;
                } else {
                    if (kLen + 2 > keyBuf.length) keyBuf = Arrays.copyOf(keyBuf, keyBuf.length << 1);
                    char hi = Character.highSurrogate(cp);
                    char lo = Character.lowSurrogate(cp);
                    keyBuf[kLen++] = hi;
                    keyBuf[kLen++] = lo;
                    h = 31 * (31 * h + hi) + lo;
                }
                int entryId = dictionary.find(keyBuf, kLen, h);
                if (entryId < 0) continue;
                found = true;
                double candidate = dictionary.logFreqAt(entryId) - log + score[end];
                if (candidate >= best) {
                    best = candidate;
                    stop = end;
                    stopId = entryId;
                }
            }
            score[start] = found ? best : -log + score[start + 1];
            next[start] = stop;
            bestId[start] = stopId;
        }

        // Collapse single-char runs via HMM, emitting (start, end, entryId) ranges directly.
        int segCount = 0;
        int singleStart = -1;
        for (int index = 0; index < n; ) {
            int stop = next[index];
            if (stop - index == 1) {
                if (singleStart < 0) singleStart = index;
            } else {
                if (singleStart >= 0) {
                    segCount = flushSingles(cps, runStart, singleStart, index,
                            bestId, keyBuf, segStarts, segEnds, segIds, segCount);
                    singleStart = -1;
                }
                segStarts[segCount] = index;
                segEnds[segCount] = stop;
                segIds[segCount] = bestId[index];
                segCount++;
            }
            index = stop;
        }
        if (singleStart >= 0) {
            segCount = flushSingles(cps, runStart, singleStart, n,
                    bestId, keyBuf, segStarts, segEnds, segIds, segCount);
        }

        List<Surface> out = new ArrayList<>(segCount);
        for (int s = 0; s < segCount; s++) {
            int offset = segStarts[s];
            int finish = segEnds[s];
            int size = finish - offset;
            int entryId = segIds[s];
            if (entryId == Integer.MIN_VALUE) {
                entryId = findSlice(cps, runStart + offset, runStart + finish, keyBuf);
            }
            List<int[]> subwords;
            if (size <= 2) {
                subwords = Collections.emptyList();
            } else {
                subwords = new ArrayList<>();
                for (int width = 2; width <= 3; width++) {
                    if (size <= width) continue;
                    for (int index = 0; index + width <= size; index++) {
                        int found = findSlice(cps, runStart + offset + index,
                                runStart + offset + index + width, keyBuf);
                        if (found >= 0 && dictionary.isPositiveFreq(found)) {
                            subwords.add(new int[] {index, index + width});
                        }
                    }
                }
                if (subwords.isEmpty()) subwords = Collections.emptyList();
            }
            String surface = fromCodePoints(cps, runStart + offset, runStart + finish, keyBuf);
            String tag = entryId < 0 ? "x" : dictionary.tagAt(entryId);
            out.add(new Surface(surface, offset, finish, tag, subwords));
        }
        return out;
    }

    private int flushSingles(int[] cps, int runStart, int singleStart, int singleEnd,
                             int[] bestId, char[] keyBuf,
                             int[] segStarts, int[] segEnds, int[] segIds, int segCount) {
        int count = singleEnd - singleStart;
        if (count == 0) return segCount;
        if (count == 1) {
            segStarts[segCount] = singleStart;
            segEnds[segCount] = singleEnd;
            segIds[segCount] = bestId[singleStart];
            return segCount + 1;
        }
        if (findSlice(cps, runStart + singleStart, runStart + singleEnd, keyBuf) < 0) {
            return hmmCutCps(cps, runStart, singleStart, singleEnd, segStarts, segEnds, segIds, segCount);
        }
        for (int i = singleStart; i < singleEnd; i++) {
            segStarts[segCount] = i;
            segEnds[segCount] = i + 1;
            segIds[segCount] = bestId[i];
            segCount++;
        }
        return segCount;
    }

    private int hmmCutCps(int[] cps, int runStart, int singleStart, int singleEnd,
                          int[] segStarts, int[] segEnds, int[] segIds, int segCount) {
        int len = singleEnd - singleStart;
        double minimum = -3.14e100;
        byte[] previous = new byte[len * 4];
        IntDoubleMap e0 = emission[0];
        IntDoubleMap e1 = emission[1];
        IntDoubleMap e2 = emission[2];
        IntDoubleMap e3 = emission[3];
        double[] t0 = transition[0];
        double[] t1 = transition[1];
        double[] t2 = transition[2];
        double[] t3 = transition[3];

        int firstCp = cps[runStart + singleStart];
        double s0 = hmmStart[0] + e0.getOrDefault(firstCp, minimum);
        double s1 = hmmStart[1] + e1.getOrDefault(firstCp, minimum);
        double s2 = hmmStart[2] + e2.getOrDefault(firstCp, minimum);
        double s3 = hmmStart[3] + e3.getOrDefault(firstCp, minimum);

        for (int at = 1; at < len; at++) {
            int cp = cps[runStart + singleStart + at];
            int base = at << 2;

            // state 0: allowed {1, 3}
            double em0 = e0.getOrDefault(cp, minimum);
            double v10 = s1 + t1[0] + em0;
            double v30 = s3 + t3[0] + em0;
            double ns0;
            if (v30 >= v10) { ns0 = v30; previous[base] = 3; } else { ns0 = v10; previous[base] = 1; }

            // state 1: allowed {0, 2}
            double em1 = e1.getOrDefault(cp, minimum);
            double v01 = s0 + t0[1] + em1;
            double v21 = s2 + t2[1] + em1;
            double ns1;
            if (v21 >= v01) { ns1 = v21; previous[base + 1] = 2; } else { ns1 = v01; previous[base + 1] = 0; }

            // state 2: allowed {2, 0}
            double em2 = e2.getOrDefault(cp, minimum);
            double v22 = s2 + t2[2] + em2;
            double v02 = s0 + t0[2] + em2;
            double ns2;
            if (v02 >= v22) { ns2 = v02; previous[base + 2] = 0; } else { ns2 = v22; previous[base + 2] = 2; }

            // state 3: allowed {3, 1}
            double em3 = e3.getOrDefault(cp, minimum);
            double v33 = s3 + t3[3] + em3;
            double v13 = s1 + t1[3] + em3;
            double ns3;
            if (v13 >= v33) { ns3 = v13; previous[base + 3] = 1; } else { ns3 = v33; previous[base + 3] = 3; }

            s0 = ns0; s1 = ns1; s2 = ns2; s3 = ns3;
        }

        byte[] path = new byte[len];
        int state = s1 > s3 ? 1 : 3;
        for (int at = len - 1; at >= 0; at--) {
            path[at] = (byte) state;
            state = previous[(at << 2) + state];
        }
        int start = 0;
        for (int at = 0; at < len; at++) {
            if (path[at] == 1 || path[at] == 3) {
                segStarts[segCount] = singleStart + start;
                segEnds[segCount] = singleStart + at + 1;
                segIds[segCount] = Integer.MIN_VALUE;
                segCount++;
                start = at + 1;
            }
        }
        if (start < len) {
            segStarts[segCount] = singleStart + start;
            segEnds[segCount] = singleEnd;
            segIds[segCount] = Integer.MIN_VALUE;
            segCount++;
        }
        return segCount;
    }

    private int findSlice(int[] cps, int from, int to, char[] scratch) {
        int needed = (to - from) * 2;
        char[] buf = needed <= scratch.length ? scratch : new char[needed];
        int len = 0;
        int h = 0;
        for (int i = from; i < to; i++) {
            int cp = cps[i];
            if (cp <= 0xFFFF) {
                char c = (char) cp;
                buf[len++] = c;
                h = 31 * h + c;
            } else {
                char hi = Character.highSurrogate(cp);
                char lo = Character.lowSurrogate(cp);
                buf[len++] = hi;
                buf[len++] = lo;
                h = 31 * (31 * h + hi) + lo;
            }
        }
        return dictionary.find(buf, len, h);
    }

    private static String fromCodePoints(int[] cps, int from, int to, char[] scratch) {
        int needed = (to - from) * 2;
        char[] buf = needed <= scratch.length ? scratch : new char[needed];
        int len = 0;
        for (int i = from; i < to; i++) {
            int cp = cps[i];
            if (cp <= 0xFFFF) {
                buf[len++] = (char) cp;
            } else {
                buf[len++] = Character.highSurrogate(cp);
                buf[len++] = Character.lowSurrogate(cp);
            }
        }
        return new String(buf, 0, len);
    }

    private JiebaTable parseJieba(byte[] data) {
        int estEntries = data.length >= 100_000
                ? (int) (data.length / 14L) + 16
                : Math.max(16, (int) (data.length / 12L) + 16);
        int estChars = Math.max(64, (int) (data.length / 5L) + 4096);
        JiebaTable table = new JiebaTable(estEntries, estChars);
        TagPool tagPool = new TagPool(128);
        int len = data.length;
        int pos = 0;
        while (pos < len) {
            byte firstByte = data[pos];
            if (firstByte == '\n') { pos++; continue; }
            if (firstByte == '\r') {
                if (pos + 1 < len && data[pos + 1] == '\n') { pos += 2; continue; }
                pos++;
                continue;
            }
            pos = parseJiebaLine(data, pos, len, table, tagPool);
        }
        table.tags = tagPool.toArray();
        return table;
    }

    /** Compact per-line Jieba TSV parser called 349k+ times so C2 compiles it to Tier 4 early. */
    private int parseJiebaLine(byte[] data, int lineStart, int len,
                               JiebaTable table, TagPool tagPool) {
        int wordStart = table.wordBlobLen;
        if (wordStart + 64 > table.wordBlob.length) table.ensureWordSpace(64);
        char[] blob = table.wordBlob;
        int wPos = wordStart;
        int wordHash = 0;
        int wordLen = 0;
        boolean slowWord = false;
        int p = lineStart;
        while (p < len) {
            byte b0s = data[p];
            if (b0s >= -31 && b0s <= -17 && b0s != -19) {
                if (p + 2 >= len) { slowWord = true; break; }
                byte b1 = data[p + 1];
                byte b2 = data[p + 2];
                if (b1 >= -64 || b2 >= -64) { slowWord = true; break; }
                int ch = ((b0s & 0x0F) << 12) | ((b1 & 0x3F) << 6) | (b2 & 0x3F);
                if (wPos >= blob.length) {
                    table.wordBlobLen = wPos;
                    table.ensureWordSpace(64);
                    blob = table.wordBlob;
                }
                blob[wPos++] = (char) ch;
                wordHash = 31 * wordHash + ch;
                p += 3;
                wordLen++;
            } else if (b0s >= 0) {
                if (b0s == '\t') break;
                if (b0s == '\n' || b0s == '\r') throw new IllegalArgumentException("Invalid jieba TSV.");
                if (wPos >= blob.length) {
                    table.wordBlobLen = wPos;
                    table.ensureWordSpace(64);
                    blob = table.wordBlob;
                }
                blob[wPos++] = (char) b0s;
                wordHash = 31 * wordHash + b0s;
                p++;
                wordLen++;
            } else {
                slowWord = true;
                break;
            }
        }
        if (slowWord) {
            int[] out = decodeJiebaWordSlow(data, lineStart, p, len, table, wordStart);
            p = out[0];
            wPos = out[1];
            wordHash = out[2];
            wordLen = out[3];
        } else if (p >= len || data[p] != '\t' || p <= lineStart) {
            throw new IllegalArgumentException("Invalid jieba TSV.");
        }
        table.wordBlobLen = wPos;
        int charLen = wPos - wordStart;

        int fStart = p + 1;
        p = fStart;
        int intFreq = 0;
        boolean fastInt = true;
        while (p < len) {
            byte b = data[p];
            if (b == '\t') break;
            int d = b - '0';
            if ((d | (9 - d)) >= 0) {
                intFreq = intFreq * 10 + d;
            } else {
                if (b == '\n' || b == '\r') throw new IllegalArgumentException("Invalid jieba TSV.");
                fastInt = false;
            }
            p++;
        }
        if (p >= len || data[p] != '\t' || p <= fStart) {
            throw new IllegalArgumentException("Invalid jieba TSV.");
        }
        if (p - fStart > 9) fastInt = false;
        double doubleFreq = 0.0;
        if (!fastInt) {
            intFreq = -1;
            doubleFreq = parseJiebaDoubleFreq(data, fStart, p);
        }

        int tagStart = p + 1;
        int tagId;
        if (tagStart + 1 < len && data[tagStart + 1] == '\n' && data[tagStart] >= 0) {
            byte tb0 = data[tagStart];
            if (tb0 == '\n' || tb0 == '\r') throw new IllegalArgumentException("Invalid jieba TSV.");
            tagId = tagPool.internAscii1(tb0);
            p = tagStart + 1;
        } else if (tagStart + 2 < len && data[tagStart + 2] == '\n'
                && data[tagStart] >= 'a' && data[tagStart] <= 'z'
                && data[tagStart + 1] >= 'a' && data[tagStart + 1] <= 'z') {
            tagId = tagPool.internAscii2(data[tagStart], data[tagStart + 1]);
            p = tagStart + 2;
        } else {
            p = tagStart;
            int tagHash = 0;
            boolean asciiTag = true;
            while (p < len) {
                byte b = data[p];
                if (b == '\n') break;
                if (b == '\r') {
                    if (p + 1 < len && data[p + 1] == '\n') { p++; break; }
                    if (p + 1 == len) { p++; break; }
                }
                if (b < 0) asciiTag = false;
                else tagHash = 31 * tagHash + b;
                p++;
            }
            int end = (p > tagStart && p <= len && data[p - 1] == '\r') ? p - 1 : p;
            if (end <= tagStart) throw new IllegalArgumentException("Invalid jieba TSV.");
            tagId = asciiTag
                    ? tagPool.internAscii(data, tagStart, end, tagHash)
                    : tagPool.internId(data, tagStart, end);
        }

        total += table.putDecodedWord(wordStart, charLen, wordHash, intFreq, doubleFreq, tagId);
        if (wordLen > maxWord) maxWord = wordLen;
        char firstChar = table.wordBlob[wordStart];
        if (!Character.isHighSurrogate(firstChar)) {
            int clamped = Math.min(255, wordLen);
            if ((maxWordByFirstChar[firstChar] & 0xFF) < clamped) {
                maxWordByFirstChar[firstChar] = (byte) clamped;
            }
        }
        return p < len ? p + 1 : len;
    }

    private static int[] decodeJiebaWordSlow(byte[] data, int lineStart, int p, int len,
                                             JiebaTable table, int wordStart) {
        int first = p;
        while (first < len && data[first] != '\t' && data[first] != '\n' && data[first] != '\r') first++;
        if (first >= len || data[first] != '\t' || first <= lineStart) {
            throw new IllegalArgumentException("Invalid jieba TSV.");
        }
        String decoded = new String(data, lineStart, first - lineStart, StandardCharsets.UTF_8);
        table.wordBlobLen = wordStart;
        table.ensureWordSpace(decoded.length());
        char[] blob = table.wordBlob;
        int wPos = wordStart;
        int wordHash = 0;
        for (int k = 0, dn = decoded.length(); k < dn; k++) {
            char c = decoded.charAt(k);
            blob[wPos++] = c;
            wordHash = 31 * wordHash + c;
        }
        return new int[]{first, wPos, wordHash, decoded.codePointCount(0, decoded.length())};
    }

    private static double parseJiebaDoubleFreq(byte[] data, int start, int end) {
        try {
            return Double.parseDouble(new String(data, start, end - start, StandardCharsets.UTF_8));
        } catch (NumberFormatException invalid) {
            throw new IllegalArgumentException("Invalid jieba frequency.", invalid);
        }
    }

    private int maxWordStartingWith(int firstCp) {
        if (firstCp <= 0xFFFF) {
            int limit = maxWordByFirstChar[firstCp] & 0xFF;
            return limit == 255 ? maxWord : limit;
        }
        return maxWord;
    }

    private static final class TagPool {
        private String[] table;
        private int[] ids;
        private String[] byId;
        private final int[] singleAscii = new int[128];
        private final int[] twoLower = new int[26 * 26];
        private int mask;
        private int size;

        TagPool(int initialCapacity) {
            int cap = 16;
            while (cap < initialCapacity) cap <<= 1;
            table = new String[cap];
            ids = new int[cap];
            byId = new String[initialCapacity];
            mask = cap - 1;
            Arrays.fill(singleAscii, -1);
            Arrays.fill(twoLower, -1);
        }

        int internAscii1(byte b0) {
            int cached = singleAscii[b0];
            if (cached >= 0) return cached;
            int id = internString(String.valueOf((char) b0));
            singleAscii[b0] = id;
            return id;
        }

        int internAscii2(byte b0, byte b1) {
            int slot = (b0 - 'a') * 26 + (b1 - 'a');
            int cached = twoLower[slot];
            if (cached >= 0) return cached;
            int id = internString(new String(new char[]{(char) b0, (char) b1}));
            twoLower[slot] = id;
            return id;
        }

        int internAscii(byte[] data, int start, int end, int h) {
            int len = end - start;
            int idx = h & mask;
            String[] tbl = table;
            while (true) {
                String existing = tbl[idx];
                if (existing == null) {
                    return insert(idx, new String(data, start, len, StandardCharsets.US_ASCII));
                }
                if (existing.length() == len) {
                    boolean eq = true;
                    for (int i = 0; i < len; i++) {
                        if (existing.charAt(i) != (char) data[start + i]) {
                            eq = false;
                            break;
                        }
                    }
                    if (eq) return ids[idx];
                }
                idx = (idx + 1) & mask;
            }
        }

        int internId(byte[] data, int start, int end) {
            int len = end - start;
            boolean ascii = true;
            int h = 0;
            for (int i = start; i < end; i++) {
                byte b = data[i];
                if (b < 0) {
                    ascii = false;
                    break;
                }
                h = 31 * h + b;
            }
            if (!ascii) {
                return internString(new String(data, start, len, StandardCharsets.UTF_8));
            }
            int idx = h & mask;
            while (true) {
                String existing = table[idx];
                if (existing == null) {
                    return insert(idx, new String(data, start, len, StandardCharsets.US_ASCII));
                }
                if (existing.length() == len) {
                    boolean eq = true;
                    for (int i = 0; i < len; i++) {
                        if (existing.charAt(i) != (char) data[start + i]) {
                            eq = false;
                            break;
                        }
                    }
                    if (eq) return ids[idx];
                }
                idx = (idx + 1) & mask;
            }
        }

        private int internString(String s) {
            int h = s.hashCode();
            int idx = h & mask;
            while (true) {
                String existing = table[idx];
                if (existing == null) return insert(idx, s);
                if (existing.equals(s)) return ids[idx];
                idx = (idx + 1) & mask;
            }
        }

        private int insert(int idx, String created) {
            int id = size;
            if (size == byId.length) byId = Arrays.copyOf(byId, byId.length * 2);
            byId[size] = created;
            table[idx] = created;
            ids[idx] = id;
            size++;
            if (size * 4 >= table.length * 3) rehash();
            return id;
        }

        private void rehash() {
            String[] old = table;
            int[] oldIds = ids;
            int newCap = old.length << 1;
            String[] next = new String[newCap];
            int[] nextIds = new int[newCap];
            int newMask = newCap - 1;
            for (int i = 0; i < old.length; i++) {
                String s = old[i];
                if (s == null) continue;
                int idx = s.hashCode() & newMask;
                while (next[idx] != null) idx = (idx + 1) & newMask;
                next[idx] = s;
                nextIds[idx] = oldIds[i];
            }
            table = next;
            ids = nextIds;
            mask = newMask;
        }

        String[] toArray() {
            return Arrays.copyOf(byId, size);
        }
    }

    private void parseHmm(byte[] data) {
        boolean sawStart = false;
        boolean sawTransition = false;
        boolean sawEmission = false;
        HmmJsonParser p = new HmmJsonParser(data);
        p.expect('{');
        if (!p.tryConsume('}')) {
            while (true) {
                String name = p.readString();
                p.expect(':');
                if ("start".equals(name)) {
                    p.expect('[');
                    int idx = 0;
                    if (!p.tryConsume(']')) {
                        while (true) {
                            if (idx >= 4) throw new IllegalArgumentException("Invalid jieba HMM.");
                            hmmStart[idx++] = p.readDouble();
                            if (p.tryConsume(']')) break;
                            p.expect(',');
                        }
                    }
                    if (idx != 4) throw new IllegalArgumentException("Invalid jieba HMM.");
                    sawStart = true;
                } else if ("transition".equals(name)) {
                    p.expect('[');
                    int rowIdx = 0;
                    if (!p.tryConsume(']')) {
                        while (true) {
                            if (rowIdx >= 4) throw new IllegalArgumentException("Invalid jieba HMM.");
                            p.expect('[');
                            int colIdx = 0;
                            if (!p.tryConsume(']')) {
                                while (true) {
                                    if (colIdx >= 4) throw new IllegalArgumentException("Invalid jieba HMM.");
                                    transition[rowIdx][colIdx++] = p.readDouble();
                                    if (p.tryConsume(']')) break;
                                    p.expect(',');
                                }
                            }
                            if (colIdx != 4) throw new IllegalArgumentException("Invalid jieba HMM.");
                            rowIdx++;
                            if (p.tryConsume(']')) break;
                            p.expect(',');
                        }
                    }
                    if (rowIdx != 4) throw new IllegalArgumentException("Invalid jieba HMM.");
                    sawTransition = true;
                } else if ("emission".equals(name)) {
                    p.expect('[');
                    int stateIdx = 0;
                    boolean large = data.length >= 256_000;
                    if (!p.tryConsume(']')) {
                        while (true) {
                            if (stateIdx >= 4) throw new IllegalArgumentException("Invalid jieba HMM.");
                            int initCap = !large ? 64 : (stateIdx == 3 ? 32_768 : 16_384);
                            IntDoubleMap map = new IntDoubleMap(initCap);
                            p.expect('{');
                            if (!p.tryConsume('}')) {
                                while (true) {
                                    int cp = p.readSingleCodePointKey();
                                    p.expect(':');
                                    map.put(cp, p.readDouble());
                                    if (p.tryConsume('}')) break;
                                    p.expect(',');
                                }
                            }
                            emission[stateIdx++] = map;
                            if (p.tryConsume(']')) break;
                            p.expect(',');
                        }
                    }
                    if (stateIdx != 4) throw new IllegalArgumentException("Invalid jieba HMM.");
                    sawEmission = true;
                } else {
                    p.skipValue();
                }
                if (p.tryConsume('}')) break;
                p.expect(',');
            }
        }
        p.expectEof();
        if (!sawStart || !sawTransition || !sawEmission) {
            throw new IllegalArgumentException("Invalid jieba HMM.");
        }
    }

    /** Zero-allocation strict streaming JSON byte parser tailored for {@code hmm.json}. */
    private static final class HmmJsonParser {
        private final byte[] buf;
        private final int len;
        private int pos;

        HmmJsonParser(byte[] buf) {
            this.buf = buf;
            this.len = buf.length;
        }

        private void skipWs() {
            byte[] b = buf;
            int p = pos;
            int n = len;
            while (p < n) {
                byte c = b[p];
                if (c == ' ' || c == '\n' || c == '\r' || c == '\t') p++;
                else break;
            }
            pos = p;
        }

        void expect(char expected) {
            skipWs();
            if (pos >= len || buf[pos] != (byte) expected) {
                throw new IllegalArgumentException("Invalid jieba HMM.");
            }
            pos++;
        }

        boolean tryConsume(char expected) {
            skipWs();
            if (pos < len && buf[pos] == (byte) expected) {
                pos++;
                return true;
            }
            return false;
        }

        void expectEof() {
            skipWs();
            if (pos != len) throw new IllegalArgumentException("Invalid jieba HMM.");
        }

        /** Reads a JSON string key that must represent exactly one Unicode code point. */
        int readSingleCodePointKey() {
            skipWs();
            byte[] b = buf;
            int p = pos;
            int n = len;
            if (p >= n || b[p] != '"') throw new IllegalArgumentException("Invalid jieba HMM.");
            p++;
            if (p >= n) throw new IllegalArgumentException("Invalid jieba HMM.");
            byte b0s = b[p];
            // Fast path: unescaped 3-byte UTF-8 U+1000..U+CFFF (99.9%+ of hmm.json keys)
            if (b0s >= -31 && b0s <= -20 && p + 3 < n && b[p + 3] == '"') {
                byte b1 = b[p + 1];
                byte b2 = b[p + 2];
                if (b1 < -64 && b2 < -64) {
                    pos = p + 4;
                    return ((b0s & 0x0F) << 12) | ((b1 & 0x3F) << 6) | (b2 & 0x3F);
                }
            } else if ((b0s & 0xF0) == 0xE0 && p + 3 < n && b[p + 3] == '"') {
                int b1 = b[p + 1] & 0xFF;
                int b2 = b[p + 2] & 0xFF;
                if ((b1 & 0xC0) == 0x80 && (b2 & 0xC0) == 0x80) {
                    int ch = ((b0s & 0x0F) << 12) | ((b1 & 0x3F) << 6) | (b2 & 0x3F);
                    if (ch >= 0x800 && (ch < 0xD800 || ch > 0xDFFF)) {
                        pos = p + 4;
                        return ch;
                    }
                }
            } else if (b0s >= 0 && b0s != '"' && b0s != '\\' && b0s >= 0x20
                    && p + 1 < n && b[p + 1] == '"') {
                pos = p + 2;
                return b0s;
            } else if ((b0s & 0xE0) == 0xC0 && p + 2 < n && b[p + 2] == '"') {
                int b0 = b0s & 0xFF;
                int b1 = b[p + 1] & 0xFF;
                if (b0 >= 0xC2 && (b1 & 0xC0) == 0x80) {
                    pos = p + 3;
                    return ((b0 & 0x1F) << 6) | (b1 & 0x3F);
                }
            } else if ((b0s & 0xF8) == 0xF0 && p + 4 < n && b[p + 4] == '"') {
                int b1 = b[p + 1] & 0xFF;
                int b2 = b[p + 2] & 0xFF;
                int b3 = b[p + 3] & 0xFF;
                if ((b1 & 0xC0) == 0x80 && (b2 & 0xC0) == 0x80 && (b3 & 0xC0) == 0x80) {
                    int cp = ((b0s & 0x07) << 18) | ((b1 & 0x3F) << 12) | ((b2 & 0x3F) << 6) | (b3 & 0x3F);
                    if (cp >= 0x10000 && cp <= 0x10FFFF) {
                        pos = p + 5;
                        return cp;
                    }
                }
            }
            // Fallback: full JSON string decode (handles unicode escapes and validation)
            String key = readString();
            if (key.codePointCount(0, key.length()) != 1) {
                throw new IllegalArgumentException("Invalid HMM emission.");
            }
            return key.codePointAt(0);
        }

        String readString() {
            skipWs();
            if (pos >= len || buf[pos] != '"') throw new IllegalArgumentException("Invalid jieba HMM.");
            pos++;
            int start = pos;
            boolean hasEscape = false;
            while (pos < len) {
                byte c = buf[pos];
                if (c == '"') {
                    String s = hasEscape ? decodeEscaped(start, pos)
                            : new String(buf, start, pos - start, StandardCharsets.UTF_8);
                    pos++;
                    return s;
                }
                if (c == '\\') {
                    hasEscape = true;
                    pos += 2;
                    continue;
                }
                if (c >= 0 && c < 0x20) throw new IllegalArgumentException("Invalid jieba HMM.");
                pos++;
            }
            throw new IllegalArgumentException("Invalid jieba HMM.");
        }

        private String decodeEscaped(int start, int end) {
            String raw = new String(buf, start, end - start, StandardCharsets.UTF_8);
            StringBuilder sb = new StringBuilder(raw.length());
            int n = raw.length();
            for (int i = 0; i < n; i++) {
                char c = raw.charAt(i);
                if (c != '\\') {
                    sb.append(c);
                    continue;
                }
                if (++i >= n) throw new IllegalArgumentException("Invalid jieba HMM.");
                char esc = raw.charAt(i);
                switch (esc) {
                    case '"': sb.append('"'); break;
                    case '\\': sb.append('\\'); break;
                    case '/': sb.append('/'); break;
                    case 'b': sb.append('\b'); break;
                    case 'f': sb.append('\f'); break;
                    case 'n': sb.append('\n'); break;
                    case 'r': sb.append('\r'); break;
                    case 't': sb.append('\t'); break;
                    case 'u':
                        if (i + 4 >= n) throw new IllegalArgumentException("Invalid jieba HMM.");
                        int hex = 0;
                        for (int k = 1; k <= 4; k++) {
                            int d = Character.digit(raw.charAt(i + k), 16);
                            if (d < 0) throw new IllegalArgumentException("Invalid jieba HMM.");
                            hex = (hex << 4) | d;
                        }
                        sb.append((char) hex);
                        i += 4;
                        break;
                    default:
                        throw new IllegalArgumentException("Invalid jieba HMM.");
                }
            }
            return sb.toString();
        }

        double readDouble() {
            skipWs();
            byte[] b = buf;
            int n = len;
            int start = pos;
            if (start >= n) throw new IllegalArgumentException("Invalid jieba HMM.");
            int p = start;
            boolean neg = false;
            if (b[p] == '-') {
                neg = true;
                p++;
                if (p >= n) throw new IllegalArgumentException("Invalid jieba HMM.");
            }
            long mantissa = 0L;
            int sigDigits = 0;
            boolean fast = true;
            if (b[p] == '0') {
                p++;
            } else if (b[p] >= '1' && b[p] <= '9') {
                while (p < n && b[p] >= '0' && b[p] <= '9') {
                    int d = b[p++] - '0';
                    if (sigDigits < 15) {
                        mantissa = mantissa * 10L + d;
                        sigDigits++;
                    } else {
                        fast = false;
                    }
                }
            } else {
                throw new IllegalArgumentException("Invalid jieba HMM.");
            }
            int fracDigits = 0;
            if (p < n && b[p] == '.') {
                p++;
                int fracStart = p;
                while (p < n && b[p] >= '0' && b[p] <= '9') {
                    int d = b[p++] - '0';
                    fracDigits++;
                    if (sigDigits == 0 && d == 0) {
                        // leading fractional zero does not consume significant digits
                    } else if (sigDigits < 15) {
                        mantissa = mantissa * 10L + d;
                        sigDigits++;
                    } else {
                        fast = false;
                    }
                }
                if (p == fracStart) throw new IllegalArgumentException("Invalid jieba HMM.");
            }
            if (p < n && (b[p] == 'e' || b[p] == 'E')) {
                fast = false;
                p++;
                if (p < n && (b[p] == '+' || b[p] == '-')) p++;
                int expStart = p;
                while (p < n && b[p] >= '0' && b[p] <= '9') p++;
                if (p == expStart) throw new IllegalArgumentException("Invalid jieba HMM.");
            }
            pos = p;
            if (fast && fracDigits <= 22) {
                double val = fracDigits == 0 ? (double) mantissa : ((double) mantissa) / POW10[fracDigits];
                return neg ? -val : val;
            }
            try {
                double val = Double.parseDouble(
                        new String(b, start, p - start, StandardCharsets.US_ASCII));
                if (Double.isNaN(val) || Double.isInfinite(val)) {
                    throw new IllegalArgumentException("Invalid jieba HMM.");
                }
                return val;
            } catch (NumberFormatException invalid) {
                throw new IllegalArgumentException("Invalid jieba HMM.", invalid);
            }
        }

        void skipValue() {
            skipWs();
            if (pos >= len) throw new IllegalArgumentException("Invalid jieba HMM.");
            byte c = buf[pos];
            if (c == '"') {
                readString();
            } else if (c == '{') {
                pos++;
                if (!tryConsume('}')) {
                    while (true) {
                        readString();
                        expect(':');
                        skipValue();
                        if (tryConsume('}')) break;
                        expect(',');
                    }
                }
            } else if (c == '[') {
                pos++;
                if (!tryConsume(']')) {
                    while (true) {
                        skipValue();
                        if (tryConsume(']')) break;
                        expect(',');
                    }
                }
            } else if (c == 't' && pos + 4 <= len && buf[pos + 1] == 'r'
                    && buf[pos + 2] == 'u' && buf[pos + 3] == 'e') {
                pos += 4;
            } else if (c == 'f' && pos + 5 <= len && buf[pos + 1] == 'a'
                    && buf[pos + 2] == 'l' && buf[pos + 3] == 's' && buf[pos + 4] == 'e') {
                pos += 5;
            } else if (c == 'n' && pos + 4 <= len && buf[pos + 1] == 'u'
                    && buf[pos + 2] == 'l' && buf[pos + 3] == 'l') {
                pos += 4;
            } else {
                readDouble();
            }
        }
    }

    /** Compact open-addressed codepoint-to-double map for HMM emissions ({@code 0 = empty}). */
    private static final class IntDoubleMap {
        private int[] keys; // codePoint + 1, 0 = empty
        private double[] values;
        private int mask;
        private int size;

        IntDoubleMap(int initialCapacity) {
            int cap = 16;
            while (cap < initialCapacity) cap <<= 1;
            keys = new int[cap];
            values = new double[cap];
            mask = cap - 1;
        }

        void put(int key, double value) {
            if ((size + 1) * 4 >= keys.length * 3) rehash();
            int stored = key + 1;
            int idx = mix(key) & mask;
            int[] ks = keys;
            while (true) {
                int k = ks[idx];
                if (k == 0) {
                    ks[idx] = stored;
                    values[idx] = value;
                    size++;
                    return;
                }
                if (k == stored) {
                    values[idx] = value;
                    return;
                }
                idx = (idx + 1) & mask;
            }
        }

        double getOrDefault(int key, double fallback) {
            int stored = key + 1;
            int idx = mix(key) & mask;
            int[] ks = keys;
            while (true) {
                int k = ks[idx];
                if (k == 0) return fallback;
                if (k == stored) return values[idx];
                idx = (idx + 1) & mask;
            }
        }

        private void rehash() {
            int[] oldKeys = keys;
            double[] oldVals = values;
            int newCap = oldKeys.length << 1;
            int[] nextKeys = new int[newCap];
            double[] nextVals = new double[newCap];
            int newMask = newCap - 1;
            for (int i = 0; i < oldKeys.length; i++) {
                int stored = oldKeys[i];
                if (stored == 0) continue;
                int idx = mix(stored - 1) & newMask;
                while (nextKeys[idx] != 0) idx = (idx + 1) & newMask;
                nextKeys[idx] = stored;
                nextVals[idx] = oldVals[i];
            }
            keys = nextKeys;
            values = nextVals;
            mask = newMask;
        }

        private static int mix(int x) {
            x ^= x >>> 16;
            x *= 0x7feb352d;
            x ^= x >>> 15;
            return x;
        }
    }

    public static MandarinSegmenter load(byte[] jiebaTsv, byte[] hmmJson) {
        return new MandarinSegmenter(jiebaTsv, hmmJson);
    }
}
