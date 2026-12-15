package com.eza.spicyex.lyrics.language.mandarin;

import com.google.gson.stream.JsonReader;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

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
    static {
        LOG_SMALL[0] = 0.0;
        for (int i = 1; i < LOG_SMALL.length; i++) LOG_SMALL[i] = Math.log(i);
    }

    private static double logFreq(double freq) {
        if (freq == 0.0) return 0.0;
        int i = (int) freq;
        if (i >= 1 && i < LOG_SMALL.length && (double) i == freq) {
            return LOG_SMALL[i];
        }
        return Math.log(freq);
    }

    /**
     * Compact flat open-addressed dictionary for jieba.tsv: stores words in a single {@code char[]}
     * blob and metadata in parallel primitive arrays, avoiding ~1.05M heap objects during pack load
     * and enabling zero-allocation {@link CharSequence} probes during Viterbi segmentation.
     */
    private static final class JiebaTable {
        char[] wordBlob;
        int wordBlobLen;
        int[] wordOffset;
        double[] frequency;
        double[] logFrequency;
        short[] tagIdx;
        int[] index;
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
            this.frequency = new double[initEntries];
            this.logFrequency = new double[initEntries];
            this.tagIdx = new short[initEntries];
            this.index = new int[cap];
            Arrays.fill(this.index, -1);
            this.mask = cap - 1;
        }

        void ensureWordSpace(int needed) {
            int required = wordBlobLen + needed;
            if (required > wordBlob.length) {
                int next = Math.max(required, wordBlob.length + (wordBlob.length >> 1));
                wordBlob = Arrays.copyOf(wordBlob, next);
            }
        }

        /** Inserts or replaces a decoded word, returning the delta to add to {@code total}. */
        double putDecodedWord(int wordStart, int wordLen, int hash, double freq, short tag) {
            int slot = mix(hash) & mask;
            while (true) {
                int existing = index[slot];
                if (existing < 0) {
                    if ((size + 1L) * 10L >= index.length * 7L) {
                        rehash();
                        slot = mix(hash) & mask;
                        while (index[slot] >= 0) slot = (slot + 1) & mask;
                    }
                    if (size >= frequency.length) {
                        int next = Math.max(size + 16, frequency.length + (frequency.length >> 1));
                        wordOffset = Arrays.copyOf(wordOffset, next + 1);
                        frequency = Arrays.copyOf(frequency, next);
                        logFrequency = Arrays.copyOf(logFrequency, next);
                        tagIdx = Arrays.copyOf(tagIdx, next);
                    }
                    wordOffset[size + 1] = wordBlobLen;
                    frequency[size] = freq;
                    logFrequency[size] = logFreq(freq);
                    tagIdx[size] = tag;
                    index[slot] = size;
                    size++;
                    return freq;
                }
                int eStart = wordOffset[existing];
                if (wordOffset[existing + 1] - eStart == wordLen
                        && equalsBlob(eStart, wordStart, wordLen)) {
                    wordBlobLen = wordStart;
                    double delta = freq - frequency[existing];
                    frequency[existing] = freq;
                    logFrequency[existing] = logFreq(freq);
                    tagIdx[existing] = tag;
                    return delta;
                }
                slot = (slot + 1) & mask;
            }
        }

        private boolean equalsBlob(int a, int b, int len) {
            char[] blob = wordBlob;
            for (int i = 0; i < len; i++) {
                if (blob[a + i] != blob[b + i]) return false;
            }
            return true;
        }

        private void rehash() {
            int newCap = index.length << 1;
            int[] next = new int[newCap];
            Arrays.fill(next, -1);
            int newMask = newCap - 1;
            char[] blob = wordBlob;
            int[] offs = wordOffset;
            for (int id = 0; id < size; id++) {
                int start = offs[id];
                int end = offs[id + 1];
                int h = 0;
                for (int i = start; i < end; i++) h = 31 * h + blob[i];
                int slot = mix(h) & newMask;
                while (next[slot] >= 0) slot = (slot + 1) & newMask;
                next[slot] = id;
            }
            index = next;
            mask = newMask;
        }

        int find(CharSequence key) {
            int len = key.length();
            int h = 0;
            for (int i = 0; i < len; i++) h = 31 * h + key.charAt(i);
            int slot = mix(h) & mask;
            int[] idx = index;
            int[] offs = wordOffset;
            char[] blob = wordBlob;
            while (true) {
                int id = idx[slot];
                if (id < 0) return -1;
                int start = offs[id];
                if (offs[id + 1] - start == len) {
                    boolean eq = true;
                    for (int i = 0; i < len; i++) {
                        if (blob[start + i] != key.charAt(i)) {
                            eq = false;
                            break;
                        }
                    }
                    if (eq) return id;
                }
                slot = (slot + 1) & mask;
            }
        }

        private static int mix(int h) {
            h ^= h >>> 16;
            h *= 0x85ebca6b;
            h ^= h >>> 13;
            h *= 0xc2b2ae35;
            h ^= h >>> 16;
            return h;
        }
    }

    private final JiebaTable dictionary;
    private final double[] hmmStart = new double[4];
    private final double[][] transition = new double[4][4];
    private final IntDoubleMap[] emission = new IntDoubleMap[4];
    private final byte[] maxWordByFirstChar = new byte[65536];
    private double total;
    private final double logTotal;
    private int maxWord = 1;

    private MandarinSegmenter(byte[] jiebaBytes, String hmmText) {
        this.dictionary = parseJieba(jiebaBytes);
        parseHmm(hmmText);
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
        double[] score = new double[points.length + 1];
        int[] next = new int[points.length];
        double log = logTotal;
        StringBuilder keyBuf = new StringBuilder(Math.min(maxWord, points.length) * 2);
        for (int start = points.length - 1; start >= 0; start--) {
            double best = Double.NEGATIVE_INFINITY;
            int stop = start + 1;
            boolean found = false;
            int maxForFirst = maxWordStartingWith(points[start]);
            int limit = Math.min(points.length, start + maxForFirst);
            keyBuf.setLength(0);
            for (int end = start + 1; end <= limit; end++) {
                keyBuf.append(points[end - 1]);
                int entryId = dictionary.find(keyBuf);
                if (entryId < 0) continue;
                found = true;
                double candidate = dictionary.logFrequency[entryId] - log + score[end];
                if (candidate >= best) {
                    best = candidate;
                    stop = end;
                }
            }
            score[start] = found ? best : -log + score[start + 1];
            next[start] = stop;
        }
        List<String> raw = new ArrayList<>();
        for (int index = 0; index < points.length; index = next[index]) {
            raw.add(join(points, index, next[index]));
        }
        List<String> grouped = new ArrayList<>();
        List<String> single = new ArrayList<>();
        for (String word : raw) {
            if (word.codePointCount(0, word.length()) == 1) {
                single.add(word);
            } else {
                flushSingles(grouped, single, keyBuf);
                grouped.add(word);
            }
        }
        flushSingles(grouped, single, keyBuf);

        List<Surface> out = new ArrayList<>(grouped.size());
        int offset = 0;
        for (String surface : grouped) {
            int size = surface.codePointCount(0, surface.length());
            int entryId = dictionary.find(surface);
            List<int[]> subwords = new ArrayList<>();
            for (int width = 2; width <= 3; width++) {
                if (size <= width) continue;
                for (int index = 0; index + width <= size; index++) {
                    keyBuf.setLength(0);
                    for (int k = 0; k < width; k++) keyBuf.append(points[offset + index + k]);
                    int found = dictionary.find(keyBuf);
                    if (found >= 0 && dictionary.frequency[found] > 0) {
                        subwords.add(new int[] {index, index + width});
                    }
                }
            }
            String tag = entryId < 0 ? "x" : dictionary.tags[dictionary.tagIdx[entryId] & 0xFFFF];
            out.add(new Surface(surface, offset, offset + size, tag, subwords));
            offset += size;
        }
        return out;
    }

    private void flushSingles(List<String> grouped, List<String> single, StringBuilder keyBuf) {
        int count = single.size();
        if (count == 0) return;
        if (count == 1) {
            grouped.add(single.get(0));
            single.clear();
            return;
        }
        keyBuf.setLength(0);
        for (int i = 0; i < count; i++) keyBuf.append(single.get(i));
        if (dictionary.find(keyBuf) < 0) {
            grouped.addAll(hmmCut(single.toArray(new String[0])));
        } else {
            grouped.addAll(single);
        }
        single.clear();
    }

    private List<String> hmmCut(String[] points) {
        if (points.length < 2) return Arrays.asList(points.clone());
        int[][] allowed = {{1, 3}, {0, 2}, {2, 0}, {3, 1}};
        double minimum = -3.14e100;
        double[][] scores = new double[points.length][4];
        int[][] previous = new int[points.length][4];
        int firstCp = points[0].codePointAt(0);
        for (int state = 0; state < 4; state++) {
            scores[0][state] = hmmStart[state] + emission[state].getOrDefault(firstCp, minimum);
        }
        for (int at = 1; at < points.length; at++) {
            int cp = points[at].codePointAt(0);
            for (int state = 0; state < 4; state++) {
                double best = Double.NEGATIVE_INFINITY;
                int from = 0;
                double emit = emission[state].getOrDefault(cp, minimum);
                for (int candidate : allowed[state]) {
                    double value = scores[at - 1][candidate] + transition[candidate][state] + emit;
                    if (value >= best) {
                        best = value;
                        from = candidate;
                    }
                }
                scores[at][state] = best;
                previous[at][state] = from;
            }
        }
        int[] path = new int[points.length];
        int state = scores[points.length - 1][1] > scores[points.length - 1][3] ? 1 : 3;
        for (int at = points.length - 1; at >= 0; at--) {
            path[at] = state;
            state = previous[at][state];
        }
        List<String> out = new ArrayList<>();
        int start = 0;
        for (int at = 0; at < points.length; at++) {
            if (path[at] == 1 || path[at] == 3) {
                out.add(join(points, start, at + 1));
                start = at + 1;
            }
        }
        if (start < points.length) out.add(join(points, start, points.length));
        return out;
    }

    private static String join(String[] points, int start, int end) {
        if (start >= end) return "";
        if (end - start == 1) return points[start];
        StringBuilder out = new StringBuilder();
        for (int index = start; index < end; index++) out.append(points[index]);
        return out.toString();
    }

    private JiebaTable parseJieba(byte[] data) {
        int estEntries = Math.max(16, (int) (data.length / 13L) + 16);
        int estChars = Math.max(64, (int) (data.length / 4L) + 64);
        JiebaTable table = new JiebaTable(estEntries, estChars);
        TagPool tagPool = new TagPool(128);
        int len = data.length;
        int lineStart = 0;
        while (lineStart < len) {
            int nl = indexOfByte(data, (byte) '\n', lineStart, len);
            int lineEnd = nl < 0 ? len : nl;
            int end = lineEnd > lineStart && data[lineEnd - 1] == '\r' ? lineEnd - 1 : lineEnd;
            if (end > lineStart) {
                int first = indexOfByte(data, (byte) '\t', lineStart, end);
                int second = first < 0 ? -1 : indexOfByte(data, (byte) '\t', first + 1, end);
                if (first <= lineStart || second <= first + 1 || second == end - 1) {
                    throw new IllegalArgumentException("Invalid jieba TSV.");
                }
                int wordStart = table.wordBlobLen;
                table.ensureWordSpace(first - lineStart);
                int wordLen = decodeUtf8ToBlob(data, lineStart, first, table);
                int charLen = table.wordBlobLen - wordStart;
                int wordHash = 0;
                char[] blob = table.wordBlob;
                for (int i = wordStart; i < wordStart + charLen; i++) {
                    wordHash = 31 * wordHash + blob[i];
                }
                double value = parseFrequencyBytes(data, first + 1, second);
                short tagId = tagPool.internId(data, second + 1, end);
                total += table.putDecodedWord(wordStart, charLen, wordHash, value, tagId);
                if (wordLen > maxWord) maxWord = wordLen;
                char firstChar = table.wordBlob[wordStart];
                if (!Character.isHighSurrogate(firstChar)) {
                    int clamped = Math.min(255, wordLen);
                    if ((maxWordByFirstChar[firstChar] & 0xFF) < clamped) {
                        maxWordByFirstChar[firstChar] = (byte) clamped;
                    }
                }
            }
            lineStart = nl < 0 ? len : nl + 1;
        }
        table.tags = tagPool.toArray();
        return table;
    }

    private int maxWordStartingWith(String first) {
        if (first.length() == 1) {
            int limit = maxWordByFirstChar[first.charAt(0)] & 0xFF;
            return limit == 255 ? maxWord : limit;
        }
        return maxWord;
    }

    private static int indexOfByte(byte[] data, byte target, int start, int end) {
        for (int i = start; i < end; i++) {
            if (data[i] == target) return i;
        }
        return -1;
    }

    private static int decodeUtf8ToBlob(byte[] src, int start, int end, JiebaTable table) {
        int pos = table.wordBlobLen;
        char[] out = table.wordBlob;
        int codePoints = 0;
        int i = start;
        while (i < end) {
            int b0 = src[i] & 0xFF;
            if (b0 < 0x80) {
                out[pos++] = (char) b0;
                i++;
                codePoints++;
            } else if ((b0 & 0xE0) == 0xC0 && i + 1 < end) {
                int b1 = src[i + 1] & 0xFF;
                if ((b1 & 0xC0) != 0x80 || b0 < 0xC2) {
                    return decodeUtf8Fallback(src, start, end, table);
                }
                out[pos++] = (char) (((b0 & 0x1F) << 6) | (b1 & 0x3F));
                i += 2;
                codePoints++;
            } else if ((b0 & 0xF0) == 0xE0 && i + 2 < end) {
                int b1 = src[i + 1] & 0xFF;
                int b2 = src[i + 2] & 0xFF;
                if ((b1 & 0xC0) != 0x80 || (b2 & 0xC0) != 0x80) {
                    return decodeUtf8Fallback(src, start, end, table);
                }
                int ch = ((b0 & 0x0F) << 12) | ((b1 & 0x3F) << 6) | (b2 & 0x3F);
                if (ch < 0x800 || (ch >= 0xD800 && ch <= 0xDFFF)) {
                    return decodeUtf8Fallback(src, start, end, table);
                }
                out[pos++] = (char) ch;
                i += 3;
                codePoints++;
            } else if ((b0 & 0xF8) == 0xF0 && i + 3 < end) {
                int b1 = src[i + 1] & 0xFF;
                int b2 = src[i + 2] & 0xFF;
                int b3 = src[i + 3] & 0xFF;
                if ((b1 & 0xC0) != 0x80 || (b2 & 0xC0) != 0x80 || (b3 & 0xC0) != 0x80) {
                    return decodeUtf8Fallback(src, start, end, table);
                }
                int cp = ((b0 & 0x07) << 18) | ((b1 & 0x3F) << 12) | ((b2 & 0x3F) << 6) | (b3 & 0x3F);
                if (cp < 0x10000 || cp > 0x10FFFF) {
                    return decodeUtf8Fallback(src, start, end, table);
                }
                out[pos++] = Character.highSurrogate(cp);
                out[pos++] = Character.lowSurrogate(cp);
                i += 4;
                codePoints++;
            } else {
                return decodeUtf8Fallback(src, start, end, table);
            }
        }
        table.wordBlobLen = pos;
        return codePoints;
    }

    private static int decodeUtf8Fallback(byte[] src, int start, int end, JiebaTable table) {
        String decoded = new String(src, start, end - start, StandardCharsets.UTF_8);
        table.ensureWordSpace(decoded.length());
        decoded.getChars(0, decoded.length(), table.wordBlob, table.wordBlobLen);
        table.wordBlobLen += decoded.length();
        return decoded.codePointCount(0, decoded.length());
    }

    private static double parseFrequencyBytes(byte[] data, int start, int end) {
        long whole = 0;
        boolean fastInt = end > start && end - start <= 15;
        if (fastInt) {
            for (int i = start; i < end; i++) {
                int c = data[i] & 0xFF;
                if (c < '0' || c > '9') {
                    fastInt = false;
                    break;
                }
                whole = whole * 10 + (c - '0');
            }
        }
        if (fastInt) return (double) whole;
        try {
            return Double.parseDouble(new String(data, start, end - start, StandardCharsets.UTF_8));
        } catch (NumberFormatException invalid) {
            throw new IllegalArgumentException("Invalid jieba frequency.", invalid);
        }
    }

    private static final class TagPool {
        private String[] table;
        private short[] ids;
        private String[] byId;
        private int mask;
        private int size;

        TagPool(int initialCapacity) {
            int cap = 16;
            while (cap < initialCapacity) cap <<= 1;
            table = new String[cap];
            ids = new short[cap];
            byId = new String[initialCapacity];
            mask = cap - 1;
        }

        short internId(byte[] data, int start, int end) {
            int len = end - start;
            boolean ascii = true;
            int h = 0;
            for (int i = start; i < end; i++) {
                int b = data[i] & 0xFF;
                if (b >= 0x80) {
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
                        if (existing.charAt(i) != (char) (data[start + i] & 0xFF)) {
                            eq = false;
                            break;
                        }
                    }
                    if (eq) return ids[idx];
                }
                idx = (idx + 1) & mask;
            }
        }

        private short internString(String s) {
            int h = s.hashCode();
            int idx = h & mask;
            while (true) {
                String existing = table[idx];
                if (existing == null) return insert(idx, s);
                if (existing.equals(s)) return ids[idx];
                idx = (idx + 1) & mask;
            }
        }

        private short insert(int idx, String created) {
            short id = (short) size;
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
            short[] oldIds = ids;
            int newCap = old.length << 1;
            String[] next = new String[newCap];
            short[] nextIds = new short[newCap];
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

    private void parseHmm(String text) {
        boolean sawStart = false;
        boolean sawTransition = false;
        boolean sawEmission = false;
        try (JsonReader reader = new JsonReader(new StringReader(text))) {
            reader.beginObject();
            while (reader.hasNext()) {
                String name = reader.nextName();
                if ("start".equals(name)) {
                    reader.beginArray();
                    int idx = 0;
                    while (reader.hasNext()) {
                        if (idx >= 4) throw new IllegalArgumentException("Invalid jieba HMM.");
                        hmmStart[idx++] = reader.nextDouble();
                    }
                    reader.endArray();
                    if (idx != 4) throw new IllegalArgumentException("Invalid jieba HMM.");
                    sawStart = true;
                } else if ("transition".equals(name)) {
                    reader.beginArray();
                    int rowIdx = 0;
                    while (reader.hasNext()) {
                        if (rowIdx >= 4) throw new IllegalArgumentException("Invalid jieba HMM.");
                        reader.beginArray();
                        int colIdx = 0;
                        while (reader.hasNext()) {
                            if (colIdx >= 4) throw new IllegalArgumentException("Invalid jieba HMM.");
                            transition[rowIdx][colIdx++] = reader.nextDouble();
                        }
                        reader.endArray();
                        if (colIdx != 4) throw new IllegalArgumentException("Invalid jieba HMM.");
                        rowIdx++;
                    }
                    reader.endArray();
                    if (rowIdx != 4) throw new IllegalArgumentException("Invalid jieba HMM.");
                    sawTransition = true;
                } else if ("emission".equals(name)) {
                    reader.beginArray();
                    int stateIdx = 0;
                    while (reader.hasNext()) {
                        if (stateIdx >= 4) throw new IllegalArgumentException("Invalid jieba HMM.");
                        IntDoubleMap map = new IntDoubleMap(16_384);
                        reader.beginObject();
                        while (reader.hasNext()) {
                            String key = reader.nextName();
                            if (key.codePointCount(0, key.length()) != 1) {
                                throw new IllegalArgumentException("Invalid HMM emission.");
                            }
                            map.put(key.codePointAt(0), reader.nextDouble());
                        }
                        reader.endObject();
                        emission[stateIdx++] = map;
                    }
                    reader.endArray();
                    if (stateIdx != 4) throw new IllegalArgumentException("Invalid jieba HMM.");
                    sawEmission = true;
                } else {
                    reader.skipValue();
                }
            }
            reader.endObject();
        } catch (IOException | IllegalStateException invalid) {
            throw new IllegalArgumentException("Invalid jieba HMM.", invalid);
        }
        if (!sawStart || !sawTransition || !sawEmission) {
            throw new IllegalArgumentException("Invalid jieba HMM.");
        }
    }

    /** Compact open-addressed codepoint-to-double map for HMM emissions (zero boxed Doubles). */
    private static final class IntDoubleMap {
        private static final int EMPTY = Integer.MIN_VALUE;
        private int[] keys;
        private double[] values;
        private int mask;
        private int size;

        IntDoubleMap(int initialCapacity) {
            int cap = 16;
            while (cap < initialCapacity) cap <<= 1;
            keys = new int[cap];
            Arrays.fill(keys, EMPTY);
            values = new double[cap];
            mask = cap - 1;
        }

        void put(int key, double value) {
            if ((size + 1) * 4 >= keys.length * 3) rehash();
            int idx = mix(key) & mask;
            while (true) {
                int k = keys[idx];
                if (k == EMPTY) {
                    keys[idx] = key;
                    values[idx] = value;
                    size++;
                    return;
                }
                if (k == key) {
                    values[idx] = value;
                    return;
                }
                idx = (idx + 1) & mask;
            }
        }

        double getOrDefault(int key, double fallback) {
            int idx = mix(key) & mask;
            while (true) {
                int k = keys[idx];
                if (k == EMPTY) return fallback;
                if (k == key) return values[idx];
                idx = (idx + 1) & mask;
            }
        }

        private void rehash() {
            int[] oldKeys = keys;
            double[] oldVals = values;
            int newCap = oldKeys.length << 1;
            int[] nextKeys = new int[newCap];
            Arrays.fill(nextKeys, EMPTY);
            double[] nextVals = new double[newCap];
            int newMask = newCap - 1;
            for (int i = 0; i < oldKeys.length; i++) {
                int k = oldKeys[i];
                if (k == EMPTY) continue;
                int idx = mix(k) & newMask;
                while (nextKeys[idx] != EMPTY) idx = (idx + 1) & newMask;
                nextKeys[idx] = k;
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
        return new MandarinSegmenter(jiebaTsv,
                new String(hmmJson, StandardCharsets.UTF_8));
    }
}
