package com.eza.spicyex.lyrics.language;

import com.eza.spicyex.lyrics.LyricUtils;
import com.eza.spicyex.lyrics.reading.JapaneseReading;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * JmdictFurigana as flat primitive arrays instead of a
 * {@code HashMap<String, List<FuriganaSegment>>}.
 *
 * <p>The dictionary holds about 234,000 entries over about 586,000 reading segments. As an object
 * graph that is roughly 2.1 million live objects and ~88MB - inside Spotify's process, whose heap
 * stops growing at 512MB, so the tail of that allocation is what produced "Failed to allocate a
 * 1048592 byte allocation" while fullscreen lyrics were loading. The same data as eight arrays is
 * ~14MB, and costs the GC eight objects to trace rather than millions, which is why collections
 * were freeing only ~1MB a pass before.
 *
 * <p>Keys are concatenated into one char blob and found through an open-addressed index, so a
 * lookup allocates nothing until it hits, and a miss allocates nothing at all.
 */
final class FuriganaTable {
    private final char[] keyBlob;
    private final int[] keyOffset;      // entryCount + 1
    private final char[] readingBlob;
    private final int[] readingOffset;  // segmentCount + 1
    private final short[] spanStart;    // segmentCount
    private final short[] spanEnd;      // segmentCount
    private final int[] entryOffset;    // entryCount + 1, indexes the segment arrays
    private final int[] index;          // power-of-two slots, entry number + 1, 0 = empty
    private final int entryCount;

    private FuriganaTable(char[] keyBlob, int[] keyOffset, char[] readingBlob,
                          int[] readingOffset, short[] spanStart, short[] spanEnd,
                          int[] entryOffset, int[] index, int entryCount) {
        this.keyBlob = keyBlob;
        this.keyOffset = keyOffset;
        this.readingBlob = readingBlob;
        this.readingOffset = readingOffset;
        this.spanStart = spanStart;
        this.spanEnd = spanEnd;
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

    /** Exact retained bytes, since the table is nothing but these eight arrays. */
    long retainedBytes() {
        return (long) keyBlob.length * 2 + (long) readingBlob.length * 2
                + (long) spanStart.length * 2 + (long) spanEnd.length * 2
                + (long) keyOffset.length * 4 + (long) readingOffset.length * 4
                + (long) entryOffset.length * 4 + (long) index.length * 4;
    }

    /** Segments for {@code key}, or null when the key is absent. */
    List<JapaneseReading.FuriganaSegment> lookup(String key) {
        int entry = find(key);
        if (entry < 0) return null;
        int from = entryOffset[entry];
        int to = entryOffset[entry + 1];
        ArrayList<JapaneseReading.FuriganaSegment> out = new ArrayList<>(to - from);
        for (int i = from; i < to; i++) {
            out.add(new JapaneseReading.FuriganaSegment(
                    spanStart[i], spanEnd[i],
                    new String(readingBlob, readingOffset[i],
                            readingOffset[i + 1] - readingOffset[i])));
        }
        return out;
    }

    private int find(String key) {
        if (key == null || entryCount == 0) return -1;
        int mask = index.length - 1;
        int slot = smear(hash(key)) & mask;
        // Load factor is capped below 1, so an empty slot always terminates the probe.
        while (true) {
            int stored = index[slot];
            if (stored == 0) return -1;
            int entry = stored - 1;
            if (keyEquals(entry, key)) return entry;
            slot = (slot + 1) & mask;
        }
    }

    private boolean keyEquals(int entry, String key) {
        int from = keyOffset[entry];
        int length = keyOffset[entry + 1] - from;
        if (length != key.length()) return false;
        for (int i = 0; i < length; i++) {
            if (keyBlob[from + i] != key.charAt(i)) return false;
        }
        return true;
    }

    private static int hash(CharSequence key) {
        int h = 0;
        for (int i = 0, n = key.length(); i < n; i++) h = 31 * h + key.charAt(i);
        return h;
    }

    // Kana keys share long prefixes, so the raw hash clusters badly in the low bits that linear
    // probing depends on. This is HashMap's spreader, for the same reason.
    private static int smear(int h) {
        return h ^ (h >>> 16);
    }

    static final class Builder {
        private char[] keys;
        private int keyLength;
        private int[] keyOffset;
        private char[] readings;
        private int readingLength;
        private int[] readingOffset;
        private short[] spanStart;
        private short[] spanEnd;
        private int segmentCount;
        private int[] entryOffset;
        private int entryCount;
        private int[] index;

        // Reusable scratch buffers for zero-allocation streaming line loads.
        private char[] lineKeyBuf = new char[64];
        private short[] lineSpanStart = new short[16];
        private short[] lineSpanEnd = new short[16];
        private char[] lineReadBuf = new char[128];
        private int[] lineReadOff = new int[17];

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
            this.readingOffset = new int[segCap];
            this.spanStart = new short[segCap];
            this.spanEnd = new short[segCap];
            this.entryOffset = new int[entryCap];
            this.index = new int[indexCap];
        }

        /**
         * Streaming parser for one {@code surface|reading|spec} line from {@code JmdictFurigana.txt}.
         * Matches {@code parseJmdictSpanSpec} + {@link #add} while avoiding intermediate strings,
         * lists, regex splits, and FuriganaSegment allocations.
         */
        void addLine(char[] buf, int start, int end) {
            if (start < end && buf[start] == '\uFEFF') start++;
            int first = indexOfChar(buf, start, end, '|');
            int second = first < 0 ? -1 : indexOfChar(buf, first + 1, end, '|');
            if (first <= start || second <= first + 1 || second >= end - 1) return;

            int keyLen = second - start;
            if (keyLen > lineKeyBuf.length) {
                lineKeyBuf = new char[Math.max(keyLen, lineKeyBuf.length << 1)];
            }
            int hash = 0;
            for (int i = 0; i < keyLen; i++) {
                char c = Kana.hiragana(buf[start + i]);
                lineKeyBuf[i] = c;
                hash = 31 * hash + c;
            }
            // Fast skip when an earlier row already recorded this key.
            if (probe(lineKeyBuf, keyLen, hash) >= 0) return;

            int specStart = second + 1;
            if (LyricUtils.isBlank(buf, specStart, end)) return;

            int segs = 0;
            int readLen = 0;
            lineReadOff[0] = 0;
            int pos = specStart;
            while (pos <= end) {
                int semi = indexOfChar(buf, pos, end, ';');
                int partEnd = semi < 0 ? end : semi;
                if (!LyricUtils.isBlank(buf, pos, partEnd)) {
                    int colon = indexOfChar(buf, pos, partEnd, ':');
                    if (colon > pos && colon < partEnd - 1) {
                        int dash = indexOfChar(buf, pos, colon, '-');
                        int s;
                        int e;
                        boolean ok;
                        if (dash > pos) {
                            s = parseNonNegInt(buf, pos, dash);
                            int rawEnd = parseNonNegInt(buf, dash + 1, colon);
                            ok = s >= 0 && rawEnd >= 0;
                            e = rawEnd + 1;
                        } else {
                            s = parseNonNegInt(buf, pos, colon);
                            ok = s >= 0;
                            e = s + 1;
                        }
                        if (ok && e > s) {
                            if (s > Short.MAX_VALUE || e > Short.MAX_VALUE) return;
                            int rStart = colon + 1;
                            int rLen = partEnd - rStart;
                            if (rLen > 0) {
                                if (segs >= lineSpanStart.length) {
                                    int nextCap = lineSpanStart.length << 1;
                                    lineSpanStart = Arrays.copyOf(lineSpanStart, nextCap);
                                    lineSpanEnd = Arrays.copyOf(lineSpanEnd, nextCap);
                                    lineReadOff = Arrays.copyOf(lineReadOff, nextCap + 1);
                                }
                                if (readLen + rLen > lineReadBuf.length) {
                                    int nextCap = lineReadBuf.length;
                                    while (nextCap < readLen + rLen) nextCap <<= 1;
                                    lineReadBuf = Arrays.copyOf(lineReadBuf, nextCap);
                                }
                                for (int i = 0; i < rLen; i++) {
                                    lineReadBuf[readLen + i] = Kana.hiragana(buf[rStart + i]);
                                }
                                lineSpanStart[segs] = (short) s;
                                lineSpanEnd[segs] = (short) e;
                                readLen += rLen;
                                segs++;
                                lineReadOff[segs] = readLen;
                            }
                        }
                    }
                }
                if (semi < 0) break;
                pos = semi + 1;
            }
            if (segs == 0) return;

            if ((entryCount + 1) * 2 >= index.length) rehash(index.length << 1);

            keys = ensure(keys, keyLength + keyLen);
            System.arraycopy(lineKeyBuf, 0, keys, keyLength, keyLen);
            keyLength += keyLen;

            readings = ensure(readings, readingLength + readLen);
            System.arraycopy(lineReadBuf, 0, readings, readingLength, readLen);
            readingOffset = ensure(readingOffset, segmentCount + segs + 1);
            spanStart = ensure(spanStart, segmentCount + segs);
            spanEnd = ensure(spanEnd, segmentCount + segs);
            for (int i = 0; i < segs; i++) {
                readingOffset[segmentCount + i] = readingLength + lineReadOff[i];
                spanStart[segmentCount + i] = lineSpanStart[i];
                spanEnd[segmentCount + i] = lineSpanEnd[i];
            }
            readingLength += readLen;
            segmentCount += segs;
            readingOffset[segmentCount] = readingLength;

            keyOffset = ensure(keyOffset, entryCount + 2);
            entryOffset = ensure(entryOffset, entryCount + 2);
            keyOffset[entryCount] = keyLength - keyLen;
            entryOffset[entryCount] = segmentCount - segs;
            entryCount++;
            keyOffset[entryCount] = keyLength;
            entryOffset[entryCount] = segmentCount;

            insertHash(index, hash, entryCount);
        }

        void add(String key, List<JapaneseReading.FuriganaSegment> segments) {
            if (key == null || key.isEmpty() || segments == null || segments.isEmpty()) return;
            // Spans are character offsets inside one word, so short is ample; an entry that
            // somehow does not fit is dropped rather than silently truncated into a wrong span.
            for (int i = 0; i < segments.size(); i++) {
                JapaneseReading.FuriganaSegment segment = segments.get(i);
                if (segment == null) return;
                if (segment.start < 0 || segment.start > Short.MAX_VALUE) return;
                if (segment.end < 0 || segment.end > Short.MAX_VALUE) return;
            }
            if (probe(key) >= 0) return;
            // Grow before the entry is recorded. Rehashing afterwards would reinsert it from
            // keyOffset and then insert() would add a second slot for the same entry, leaking a
            // slot per growth until the table has no empty slot left to terminate a probe.
            if ((entryCount + 1) * 2 >= index.length) rehash(index.length << 1);

            keys = ensure(keys, keyLength + key.length());
            key.getChars(0, key.length(), keys, keyLength);
            keyLength += key.length();

            for (int i = 0; i < segments.size(); i++) {
                JapaneseReading.FuriganaSegment segment = segments.get(i);
                String text = segment.reading;
                readings = ensure(readings, readingLength + text.length());
                text.getChars(0, text.length(), readings, readingLength);
                readingOffset = ensure(readingOffset, segmentCount + 2);
                readingOffset[segmentCount] = readingLength;
                readingLength += text.length();
                spanStart = ensure(spanStart, segmentCount + 1);
                spanEnd = ensure(spanEnd, segmentCount + 1);
                spanStart[segmentCount] = (short) segment.start;
                spanEnd[segmentCount] = (short) segment.end;
                segmentCount++;
            }

            keyOffset = ensure(keyOffset, entryCount + 2);
            entryOffset = ensure(entryOffset, entryCount + 2);
            keyOffset[entryCount] = keyLength - key.length();
            entryOffset[entryCount] = segmentCount - segments.size();
            entryCount++;
            keyOffset[entryCount] = keyLength;
            entryOffset[entryCount] = segmentCount;
            readingOffset[segmentCount] = readingLength;

            insert(index, key, entryCount);
        }

        FuriganaTable build() {
            if (entryCount == 0) {
                return new FuriganaTable(new char[0], new int[1], new char[0], new int[1],
                        new short[0], new short[0], new int[1], new int[1], 0);
            }
            return new FuriganaTable(
                    Arrays.copyOf(keys, keyLength),
                    Arrays.copyOf(keyOffset, entryCount + 1),
                    Arrays.copyOf(readings, readingLength),
                    Arrays.copyOf(readingOffset, segmentCount + 1),
                    Arrays.copyOf(spanStart, segmentCount),
                    Arrays.copyOf(spanEnd, segmentCount),
                    Arrays.copyOf(entryOffset, entryCount + 1),
                    index, entryCount);
        }

        /** Entry number holding {@code key}, or -1. Mirrors {@link FuriganaTable#find}. */
        private int probe(String key) {
            int mask = index.length - 1;
            int slot = smear(hash(key)) & mask;
            while (true) {
                int stored = index[slot];
                if (stored == 0) return -1;
                int entry = stored - 1;
                if (sameKey(entry, key)) return entry;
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
                int slot = smear(h) & mask;
                while (grown[slot] != 0) slot = (slot + 1) & mask;
                grown[slot] = entry + 1;
            }
            index = grown;
        }

        private int probe(char[] key, int length, int hash) {
            int mask = index.length - 1;
            int slot = smear(hash) & mask;
            while (true) {
                int stored = index[slot];
                if (stored == 0) return -1;
                int entry = stored - 1;
                if (sameKey(entry, key, length)) return entry;
                slot = (slot + 1) & mask;
            }
        }

        private boolean sameKey(int entry, char[] key, int length) {
            int from = keyOffset[entry];
            if (keyOffset[entry + 1] - from != length) return false;
            for (int i = 0; i < length; i++) {
                if (keys[from + i] != key[i]) return false;
            }
            return true;
        }

        private static void insertHash(int[] table, int hash, int entryNumber) {
            int mask = table.length - 1;
            int slot = smear(hash) & mask;
            while (table[slot] != 0) slot = (slot + 1) & mask;
            table[slot] = entryNumber;
        }

        private static int indexOfChar(char[] buf, int start, int end, char target) {
            for (int i = start; i < end; i++) {
                if (buf[i] == target) return i;
            }
            return -1;
        }

        private static int parseNonNegInt(char[] buf, int start, int end) {
            if (start < end && buf[start] == '+') start++;
            if (start >= end || end - start > 9) return -1;
            int val = 0;
            for (int i = start; i < end; i++) {
                char c = buf[i];
                if (c < '0' || c > '9') return -1;
                val = val * 10 + (c - '0');
            }
            return val;
        }

        private void insert(int[] table, String key, int entryNumber) {
            int mask = table.length - 1;
            int slot = smear(hash(key)) & mask;
            while (table[slot] != 0) slot = (slot + 1) & mask;
            table[slot] = entryNumber;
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

        private static short[] ensure(short[] array, int needed) {
            if (needed <= array.length) return array;
            int capacity = array.length;
            while (capacity < needed) capacity <<= 1;
            return Arrays.copyOf(array, capacity);
        }
    }
}
