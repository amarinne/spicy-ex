package com.eza.spicyex.lyrics.language;

import com.eza.spicyex.lyrics.reading.JapaneseReading;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * JmdictFurigana as flat primitive arrays instead of a
 * {@code HashMap<String, List<FuriganaSegment>>}.
 *
 * <p>The dictionary holds about 231,600 unique entries over about 581,700 reading segments. Storing
 * them as seven flat primitive arrays keeps retained memory around ~13.5 MiB and lets lookups run
 * with zero allocations on misses and a single tag-filtered linear probe.
 */
final class FuriganaTable {
    private static final int ID_BITS = 21;
    private static final int ID_MASK = (1 << ID_BITS) - 1;       // up to 2,097,151 entries
    private static final int TAG_MASK = ~ID_MASK;                // top 11 bits of smeared hash

    // Packed segment metadata layout (positive int):
    // bits 21..30: start (0..1023), bits 11..20: end (0..1023), bits 0..10: reading length (0..2047).
    // Negative value (-1 - wideIndex) indexes wideSegData[wideIndex * 3 + {0:start, 1:end, 2:rLen}].
    private static final int MAX_PACKED_SPAN = 1023;
    private static final int MAX_PACKED_READ_LEN = 2047;

    private final char[] keyBlob;
    private final int[] keyOffset;           // entryCount + 1
    private final char[] readingBlob;
    private final int[] entryReadingOffset;  // entryCount + 1
    private final int[] segMeta;             // segmentCount
    private final int[] wideSegData;         // null in JMdict; 3 ints per wide segment
    private final int[] entryOffset;         // entryCount + 1, indexes segMeta
    private final int[] index;               // power-of-two slots: (tag & TAG_MASK) | (entry + 1), 0 = empty
    private final int entryCount;

    private FuriganaTable(char[] keyBlob, int[] keyOffset, char[] readingBlob,
                          int[] entryReadingOffset, int[] segMeta, int[] wideSegData,
                          int[] entryOffset, int[] index, int entryCount) {
        this.keyBlob = keyBlob;
        this.keyOffset = keyOffset;
        this.readingBlob = readingBlob;
        this.entryReadingOffset = entryReadingOffset;
        this.segMeta = segMeta;
        this.wideSegData = wideSegData;
        this.entryOffset = entryOffset;
        this.index = index;
        this.entryCount = entryCount;
    }

    boolean isEmpty() {
        return entryCount == 0;
    }

    int size() {
        return entryCount;
    }

    /** Exact retained bytes across the flat primitive arrays. */
    long retainedBytes() {
        long bytes = (long) keyBlob.length * 2 + (long) readingBlob.length * 2
                + (long) keyOffset.length * 4 + (long) entryReadingOffset.length * 4
                + (long) segMeta.length * 4 + (long) entryOffset.length * 4
                + (long) index.length * 4;
        if (wideSegData != null) bytes += (long) wideSegData.length * 4;
        return bytes;
    }

    /** Segments for {@code key}, or null when the key is absent. */
    List<JapaneseReading.FuriganaSegment> lookup(String key) {
        int entry = find(key);
        return entry < 0 ? null : decodeEntry(entry);
    }

    /** Zero-allocation lookup for {@code Kana.toHiragana(surface) + "|" + Kana.toHiragana(kana)}. */
    List<JapaneseReading.FuriganaSegment> lookupPair(String surface, String kana) {
        if (entryCount == 0 || surface == null || kana == null) return null;
        int sLen = surface.length();
        int kLen = kana.length();
        int totalLen = sLen + 1 + kLen;
        int h = 0;
        for (int i = 0; i < sLen; i++) h = 31 * h + Kana.hiragana(surface.charAt(i));
        h = 31 * h + '|';
        for (int i = 0; i < kLen; i++) h = 31 * h + Kana.hiragana(kana.charAt(i));
        int[] idx = index;
        int mask = idx.length - 1;
        int smeared = smear(h);
        int tag = smeared & TAG_MASK;
        int slot = smeared & mask;
        while (true) {
            int stored = idx[slot];
            if (stored == 0) return null;
            if ((stored & TAG_MASK) == tag) {
                int entry = (stored & ID_MASK) - 1;
                if (keyEqualsPair(entry, surface, sLen, kana, kLen, totalLen)) {
                    return decodeEntry(entry);
                }
            }
            slot = (slot + 1) & mask;
        }
    }

    private List<JapaneseReading.FuriganaSegment> decodeEntry(int entry) {
        int from = entryOffset[entry];
        int to = entryOffset[entry + 1];
        int rPos = entryReadingOffset[entry];
        ArrayList<JapaneseReading.FuriganaSegment> out = new ArrayList<>(to - from);
        for (int i = from; i < to; i++) {
            int meta = segMeta[i];
            int st;
            int en;
            int rLen;
            if (meta >= 0) {
                st = (meta >>> 21) & 0x3FF;
                en = (meta >>> 11) & 0x3FF;
                rLen = meta & 0x7FF;
            } else {
                int w = (-1 - meta) * 3;
                st = wideSegData[w];
                en = wideSegData[w + 1];
                rLen = wideSegData[w + 2];
            }
            out.add(new JapaneseReading.FuriganaSegment(
                    st, en, new String(readingBlob, rPos, rLen)));
            rPos += rLen;
        }
        return out;
    }

    private boolean keyEqualsPair(int entry, String surface, int sLen, String kana, int kLen, int totalLen) {
        int from = keyOffset[entry];
        if (keyOffset[entry + 1] - from != totalLen) return false;
        char[] blob = keyBlob;
        for (int i = 0; i < sLen; i++) {
            if (blob[from + i] != Kana.hiragana(surface.charAt(i))) return false;
        }
        if (blob[from + sLen] != '|') return false;
        int kBase = from + sLen + 1;
        for (int i = 0; i < kLen; i++) {
            if (blob[kBase + i] != Kana.hiragana(kana.charAt(i))) return false;
        }
        return true;
    }

    private int find(String key) {
        if (key == null || entryCount == 0) return -1;
        int[] idx = index;
        int mask = idx.length - 1;
        int smeared = smear(hash(key));
        int tag = smeared & TAG_MASK;
        int slot = smeared & mask;
        while (true) {
            int stored = idx[slot];
            if (stored == 0) return -1;
            if ((stored & TAG_MASK) == tag) {
                int entry = (stored & ID_MASK) - 1;
                if (keyEquals(entry, key)) return entry;
            }
            slot = (slot + 1) & mask;
        }
    }

    private boolean keyEquals(int entry, String key) {
        int from = keyOffset[entry];
        int length = keyOffset[entry + 1] - from;
        if (length != key.length()) return false;
        char[] blob = keyBlob;
        for (int i = 0; i < length; i++) {
            if (blob[from + i] != key.charAt(i)) return false;
        }
        return true;
    }

    private static int hash(CharSequence key) {
        int h = 0;
        for (int i = 0, n = key.length(); i < n; i++) h = 31 * h + key.charAt(i);
        return h;
    }

    private static int smear(int h) {
        h ^= h >>> 16;
        h *= 0x85ebca6b;
        h ^= h >>> 13;
        return h;
    }

    static final class Builder {
        private char[] keys;
        private int keyLength;
        private int[] keyOffset;
        private char[] readings;
        private int readingLength;
        private int[] entryReadingOffset;
        private int[] segMeta;
        private int[] wideSegData;
        private int wideSegCount;
        private int segmentCount;
        private int[] entryOffset;
        private int entryCount;
        private int[] index;

        Builder() {
            this(1 << 12, 1 << 12, 1 << 16, 1 << 16);
        }

        Builder(int expectedEntries, int expectedSegments, int expectedKeyChars, int expectedReadingChars) {
            int entryCap = Math.max(16, expectedEntries + 2);
            int segCap = Math.max(16, expectedSegments + 2);
            int indexCap = 16;
            while (indexCap <= expectedEntries * 2) indexCap <<= 1;
            this.keys = new char[Math.max(64, expectedKeyChars)];
            this.keyOffset = new int[entryCap];
            this.readings = new char[Math.max(64, expectedReadingChars)];
            this.entryReadingOffset = new int[entryCap];
            this.segMeta = new int[segCap];
            this.entryOffset = new int[entryCap];
            this.index = new int[indexCap];
        }

        private int encodeWideSegMeta(int s, int e, int rLen) {
            int idx = wideSegCount++;
            int needed = (idx + 1) * 3;
            if (wideSegData == null) {
                wideSegData = new int[Math.max(12, needed)];
            } else if (needed > wideSegData.length) {
                wideSegData = Arrays.copyOf(wideSegData, Math.max(needed, wideSegData.length << 1));
            }
            int base = idx * 3;
            wideSegData[base] = s;
            wideSegData[base + 1] = e;
            wideSegData[base + 2] = rLen;
            return -1 - idx;
        }

        /**
         * Compact, C2-friendly single-line streaming UTF-8 parser for {@code surface|reading|spec}.
         * Cold fallback paths live in separate methods so the hot path compiles to Tier 4 early.
         */
        void addLineUtf8(byte[] buf, int start, int end) {
            if (buf[start] == (byte) 0xEF && start + 2 < end
                    && buf[start + 1] == (byte) 0xBB && buf[start + 2] == (byte) 0xBF) {
                start += 3;
            }
            int lineLen = end - start;
            if (lineLen < 5) return;

            int keyStart = keyLength;
            if (keyStart + lineLen > keys.length) keys = ensure(keys, keyStart + lineLen);
            char[] kArr = keys;
            int keyPos = keyStart;
            int hash = 0;
            int firstPipe = -1;
            int secondPipe = -1;
            int i = start;

            while (i < end) {
                byte b0s = buf[i];
                if (b0s >= -31 && b0s <= -17 && b0s != -19) {
                    if (i + 2 >= end) { addLineUtf8Slow(buf, start, end); return; }
                    byte b1 = buf[i + 1];
                    byte b2 = buf[i + 2];
                    if (b1 >= -64 || b2 >= -64) { addLineUtf8Slow(buf, start, end); return; }
                    int ch = ((b0s & 0x0F) << 12) | ((b1 & 0x3F) << 6) | (b2 & 0x3F);
                    if ((char) (ch - 0x30A1) <= 0x55) ch -= 0x60;
                    kArr[keyPos++] = (char) ch;
                    hash = 31 * hash + ch;
                    i += 3;
                } else if (b0s >= 0) {
                    if (b0s == '|') {
                        if (firstPipe < 0) {
                            if (i == start) return;
                            firstPipe = i;
                            kArr[keyPos++] = '|';
                            hash = 31 * hash + '|';
                            i++;
                            continue;
                        }
                        if (i <= firstPipe + 1 || i >= end - 1) return;
                        secondPipe = i;
                        break;
                    }
                    kArr[keyPos++] = (char) b0s;
                    hash = 31 * hash + b0s;
                    i++;
                } else if (b0s >= -62 && b0s <= -33 && i + 1 < end) {
                    byte b1 = buf[i + 1];
                    if (b1 >= -64) { addLineUtf8Slow(buf, start, end); return; }
                    int ch = ((b0s & 0x1F) << 6) | (b1 & 0x3F);
                    kArr[keyPos++] = (char) ch;
                    hash = 31 * hash + ch;
                    i += 2;
                } else {
                    addLineUtf8Slow(buf, start, end);
                    return;
                }
            }
            if (secondPipe < 0) return;
            int keyLen = keyPos - keyStart;

            // Single tag-filtered probe.
            int[] idxTable = index;
            int mask = idxTable.length - 1;
            int smeared = smear(hash);
            int tag = smeared & TAG_MASK;
            int slot = smeared & mask;
            int[] kOff = keyOffset;
            while (true) {
                int stored = idxTable[slot];
                if (stored == 0) break;
                if ((stored & TAG_MASK) == tag) {
                    int entry = (stored & ID_MASK) - 1;
                    int eFrom = kOff[entry];
                    if (kOff[entry + 1] - eFrom == keyLen && sameKeyBlob(kArr, eFrom, keyStart, keyLen)) {
                        return;
                    }
                }
                slot = (slot + 1) & mask;
            }

            int specStart = secondPipe + 1;
            int specLen = end - specStart;
            int origReadLen = readingLength;
            int origSegCount = segmentCount;
            int origWide = wideSegCount;

            if (origReadLen + specLen > readings.length) readings = ensure(readings, origReadLen + specLen);
            if (origSegCount + 20 >= segMeta.length) segMeta = ensure(segMeta, origSegCount + 20);
            char[] rArr = readings;
            int[] sMeta = segMeta;
            int rLen = origReadLen;
            int segs = origSegCount;
            int pos = specStart;

            while (pos < end) {
                int p = pos;
                int d0 = buf[p] - '0';
                int s;
                if ((d0 | (9 - d0)) >= 0) {
                    s = d0;
                    p++;
                    while (p < end) {
                        int d = buf[p] - '0';
                        if ((d | (9 - d)) < 0) break;
                        s = s * 10 + d;
                        p++;
                    }
                } else {
                    addLineUtf8Slow(buf, start, end);
                    wideSegCount = origWide;
                    return;
                }
                int sDigits = p - pos;
                boolean ok = sDigits <= 9 && p < end;
                int e = s + 1;
                if (ok && buf[p] == '-') {
                    p++;
                    int eStart = p;
                    int rawEnd = 0;
                    while (p < end) {
                        int d = buf[p] - '0';
                        if ((d | (9 - d)) < 0) break;
                        rawEnd = rawEnd * 10 + d;
                        p++;
                    }
                    int eDigits = p - eStart;
                    ok = eDigits > 0 && eDigits <= 9 && p < end;
                    e = rawEnd + 1;
                }
                if (!ok || buf[p] != ':') {
                    while (p < end && buf[p] != ';') p++;
                    pos = p + 1;
                    continue;
                }
                p++; // skip ':'
                if (e <= s) {
                    while (p < end && buf[p] != ';') p++;
                    pos = p + 1;
                    continue;
                }
                if (s > Short.MAX_VALUE || e > Short.MAX_VALUE) {
                    if (p < end && buf[p] != ';') {
                        wideSegCount = origWide;
                        return;
                    }
                    pos = p + 1;
                    continue;
                }
                int rPos = rLen;
                while (p < end) {
                    byte b0s = buf[p];
                    if (b0s >= -31 && b0s <= -17 && b0s != -19) {
                        if (p + 2 >= end) { wideSegCount = origWide; addLineUtf8Slow(buf, start, end); return; }
                        byte b1 = buf[p + 1];
                        byte b2 = buf[p + 2];
                        if (b1 >= -64 || b2 >= -64) { wideSegCount = origWide; addLineUtf8Slow(buf, start, end); return; }
                        int ch = ((b0s & 0x0F) << 12) | ((b1 & 0x3F) << 6) | (b2 & 0x3F);
                        if ((char) (ch - 0x30A1) <= 0x55) ch -= 0x60;
                        rArr[rPos++] = (char) ch;
                        p += 3;
                    } else if (b0s >= 0) {
                        if (b0s == ';') break;
                        rArr[rPos++] = (char) b0s;
                        p++;
                    } else if (b0s >= -62 && b0s <= -33 && p + 1 < end) {
                        byte b1 = buf[p + 1];
                        if (b1 >= -64) { wideSegCount = origWide; addLineUtf8Slow(buf, start, end); return; }
                        rArr[rPos++] = (char) (((b0s & 0x1F) << 6) | (b1 & 0x3F));
                        p += 2;
                    } else {
                        wideSegCount = origWide;
                        addLineUtf8Slow(buf, start, end);
                        return;
                    }
                }
                int rSegLen = rPos - rLen;
                if (rSegLen > 0) {
                    if (segs + 2 > sMeta.length) {
                        segMeta = ensure(sMeta, segs + 16);
                        sMeta = segMeta;
                    }
                    sMeta[segs++] = (s <= MAX_PACKED_SPAN && e <= MAX_PACKED_SPAN && rSegLen <= MAX_PACKED_READ_LEN)
                            ? ((s << 21) | (e << 11) | rSegLen)
                            : encodeWideSegMeta(s, e, rSegLen);
                    rLen = rPos;
                }
                pos = p + 1;
            }
            if (segs == origSegCount) {
                wideSegCount = origWide;
                return;
            }
            commitEntry(keyStart, keyPos, origReadLen, rLen, origSegCount, segs, smeared, tag, slot);
        }

        private void commitEntry(int keyStart, int keyPos, int origReadLen, int newReadLen,
                                 int origSegCount, int newSegCount, int smeared, int tag, int slot) {
            readingLength = newReadLen;
            segmentCount = newSegCount;
            int eCount = entryCount;
            boolean needRehash = (eCount + 1) * 2 >= index.length;
            if (needRehash) rehash(index.length << 1);

            keyLength = keyPos;
            if (eCount + 2 > keyOffset.length) {
                keyOffset = ensure(keyOffset, eCount + 2);
                entryOffset = ensure(entryOffset, eCount + 2);
                entryReadingOffset = ensure(entryReadingOffset, eCount + 2);
            }
            keyOffset[eCount] = keyStart;
            entryOffset[eCount] = origSegCount;
            entryReadingOffset[eCount] = origReadLen;
            eCount++;
            entryCount = eCount;
            keyOffset[eCount] = keyPos;
            entryOffset[eCount] = newSegCount;
            entryReadingOffset[eCount] = newReadLen;

            if (needRehash) {
                insertHash(index, smeared, eCount);
            } else {
                index[slot] = tag | eCount;
            }
        }

        /** Rare fallback for non-BMP, 2-byte/0xE0/0xED-0xEF UTF-8, or leading '+' span specs. */
        private void addLineUtf8Slow(byte[] buf, int start, int end) {
            String line = new String(buf, start, end - start, StandardCharsets.UTF_8);
            int first = line.indexOf('|');
            int second = first < 0 ? -1 : line.indexOf('|', first + 1);
            if (first <= 0 || second <= first + 1 || second >= line.length() - 1) return;
            String key = Kana.toHiragana(line.substring(0, first)) + "|"
                    + Kana.toHiragana(line.substring(first + 1, second));
            List<JapaneseReading.FuriganaSegment> segs =
                    JapaneseReadingEngine.parseJmdictSpanSpec(line.substring(second + 1));
            if (!segs.isEmpty()) add(key, segs);
        }

        private static boolean sameKeyBlob(char[] kArr, int a, int b, int len) {
            for (int k = 0; k < len; k++) {
                if (kArr[a + k] != kArr[b + k]) return false;
            }
            return true;
        }

        void add(String key, List<JapaneseReading.FuriganaSegment> segments) {
            if (key == null || key.isEmpty() || segments == null || segments.isEmpty()) return;
            for (int i = 0; i < segments.size(); i++) {
                JapaneseReading.FuriganaSegment segment = segments.get(i);
                if (segment == null) return;
                if (segment.start < 0 || segment.start > Short.MAX_VALUE) return;
                if (segment.end < 0 || segment.end > Short.MAX_VALUE) return;
            }
            if (probe(key) >= 0) return;
            if ((entryCount + 1) * 2 >= index.length) rehash(index.length << 1);

            int keyStart = keyLength;
            keys = ensure(keys, keyLength + key.length());
            key.getChars(0, key.length(), keys, keyLength);
            keyLength += key.length();

            int origReadLen = readingLength;
            int origSegCount = segmentCount;
            for (int i = 0; i < segments.size(); i++) {
                JapaneseReading.FuriganaSegment segment = segments.get(i);
                String text = segment.reading;
                readings = ensure(readings, readingLength + text.length());
                text.getChars(0, text.length(), readings, readingLength);
                readingLength += text.length();
                segMeta = ensure(segMeta, segmentCount + 1);
                int rLen = text.length();
                segMeta[segmentCount++] = (segment.start <= MAX_PACKED_SPAN
                        && segment.end <= MAX_PACKED_SPAN && rLen <= MAX_PACKED_READ_LEN)
                        ? ((segment.start << 21) | (segment.end << 11) | rLen)
                        : encodeWideSegMeta(segment.start, segment.end, rLen);
            }

            keyOffset = ensure(keyOffset, entryCount + 2);
            entryOffset = ensure(entryOffset, entryCount + 2);
            entryReadingOffset = ensure(entryReadingOffset, entryCount + 2);
            keyOffset[entryCount] = keyStart;
            entryOffset[entryCount] = origSegCount;
            entryReadingOffset[entryCount] = origReadLen;
            entryCount++;
            keyOffset[entryCount] = keyLength;
            entryOffset[entryCount] = segmentCount;
            entryReadingOffset[entryCount] = readingLength;

            insert(index, key, entryCount);
        }

        FuriganaTable build() {
            if (entryCount == 0) {
                return new FuriganaTable(new char[0], new int[1], new char[0], new int[1],
                        new int[0], null, new int[1], new int[1], 0);
            }
            int[] wide = wideSegCount == 0 ? null : Arrays.copyOf(wideSegData, wideSegCount * 3);
            return new FuriganaTable(
                    trimIfSparse(keys, keyLength),
                    trimIfSparse(keyOffset, entryCount + 1),
                    trimIfSparse(readings, readingLength),
                    trimIfSparse(entryReadingOffset, entryCount + 1),
                    trimIfSparse(segMeta, segmentCount),
                    wide,
                    trimIfSparse(entryOffset, entryCount + 1),
                    index, entryCount);
        }

        private static char[] trimIfSparse(char[] array, int used) {
            return array.length > used + (used >>> 3) + 1024 ? Arrays.copyOf(array, used) : array;
        }

        private static int[] trimIfSparse(int[] array, int used) {
            return array.length > used + (used >>> 3) + 1024 ? Arrays.copyOf(array, used) : array;
        }

        private int probe(String key) {
            int[] idx = index;
            int mask = idx.length - 1;
            int smeared = smear(hash(key));
            int tag = smeared & TAG_MASK;
            int slot = smeared & mask;
            while (true) {
                int stored = idx[slot];
                if (stored == 0) return -1;
                if ((stored & TAG_MASK) == tag) {
                    int entry = (stored & ID_MASK) - 1;
                    if (sameKey(entry, key)) return entry;
                }
                slot = (slot + 1) & mask;
            }
        }

        private boolean sameKey(int entry, String key) {
            int from = keyOffset[entry];
            int length = keyOffset[entry + 1] - from;
            if (length != key.length()) return false;
            for (int i = 0; i < length; i++) {
                if (keys[from + i] != key.charAt(i)) return false;
            }
            return true;
        }

        private void rehash(int capacity) {
            int[] grown = new int[capacity];
            int mask = capacity - 1;
            for (int entry = 0; entry < entryCount; entry++) {
                int from = keyOffset[entry];
                int to = keyOffset[entry + 1];
                int h = 0;
                for (int i = from; i < to; i++) h = 31 * h + keys[i];
                int smeared = smear(h);
                int slot = smeared & mask;
                while (grown[slot] != 0) slot = (slot + 1) & mask;
                grown[slot] = (smeared & TAG_MASK) | (entry + 1);
            }
            index = grown;
        }

        private static void insertHash(int[] table, int smeared, int entryNumber) {
            int mask = table.length - 1;
            int slot = smeared & mask;
            while (table[slot] != 0) slot = (slot + 1) & mask;
            table[slot] = (smeared & TAG_MASK) | entryNumber;
        }

        private void insert(int[] table, String key, int entryNumber) {
            insertHash(table, smear(hash(key)), entryNumber);
        }

        private static char[] ensure(char[] array, int needed) {
            if (needed <= array.length) return array;
            int capacity = array.length;
            while (capacity < needed) capacity <<= 1;
            return Arrays.copyOf(array, capacity);
        }

        private static int[] ensure(int[] array, int needed) {
            if (needed <= array.length) return array;
            int capacity = array.length;
            while (capacity < needed) capacity <<= 1;
            return Arrays.copyOf(array, capacity);
        }
    }
}
