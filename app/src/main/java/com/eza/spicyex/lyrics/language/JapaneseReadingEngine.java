package com.eza.spicyex.lyrics.language;

import com.eza.spicyex.lyrics.reading.JapaneseReading;

import com.atilika.kuromoji.unidic.Tokenizer;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.zip.GZIPInputStream;

/**
 * Owner of the full build's Japanese analysis resources.
 *
 * <p>The UniDic tokenizer and both JMdict tables are loaded lazily and can be dropped again under
 * memory pressure through {@link #trimMemory()}. This replaces the old static fields on
 * {@link SpicyJapaneseChineseProcessor}: the processor keeps its static API as a compatibility
 * wrapper, but residency now lives here and is reclaimable.
 *
 * <p>Persistent reading artifacts on disk are untouched by trimming; the next analysis reloads
 * from the packaged dictionaries.
 */
public final class JapaneseReadingEngine {
    private static volatile JapaneseReadingEngine shared;

    static {
        com.eza.spicyex.lyrics.session.LyricsMemoryPressure.addReclaimer(level -> {
            JapaneseReadingEngine current = shared;
            if (current != null) current.trimMemory();
        });
    }

    private volatile Tokenizer tokenizer;
    private volatile FuriganaTable jmdictFurigana;
    private volatile Map<String, String> jmdictPreferredReadings;
    /** Active analysis count. A trim never drops resources an analysis is still using. */
    private int activeUses;
    private boolean trimPending;
    private int tokenizerLoads;
    /** Test seam: fired each time {@link #tokenizer()} is consulted, before returning. */
    volatile Runnable tokenizerObserverForTest;

    private static volatile android.content.Context appContext;

    /**
     * Application context, used only to reach the extracted dictionary cache that
     * {@link MappedTokenizerBuilder} maps. A null one simply means the tokenizer loads the way it
     * always did.
     */
    public static void attachContext(android.content.Context context) {
        if (context == null) return;
        android.content.Context applicationContext = context.getApplicationContext();
        appContext = applicationContext == null ? context : applicationContext;
    }

    public static JapaneseReadingEngine shared() {
        JapaneseReadingEngine local = shared;
        if (local != null) return local;
        synchronized (JapaneseReadingEngine.class) {
            if (shared == null) shared = new JapaneseReadingEngine();
            return shared;
        }
    }

    /**
     * Marks the start of one analysis that may touch the tokenizer or dictionaries.
     *
     * <p>{@link #trimMemory()} defers its release while any use is active, so a memory callback
     * racing with processing cannot force a second resource load for interleaved work.
     */
    void beginUse() {
        synchronized (this) {
            activeUses++;
        }
    }

    /** Ends one analysis; a deferred trim releases resources when the last use ends. */
    void endUse() {
        synchronized (this) {
            if (activeUses > 0) activeUses--;
            if (activeUses == 0 && trimPending) clearLocked();
        }
    }

    /** UniDic tokenizer, built on first use. */
    public Tokenizer tokenizer() {
        Runnable observer = tokenizerObserverForTest;
        if (observer != null) observer.run();
        Tokenizer local = tokenizer;
        if (local != null) return local;
        synchronized (this) {
            if (tokenizer == null) {
                tokenizer = MappedTokenizerBuilder.build(appContext);
                tokenizerLoads++;
            }
            return tokenizer;
        }
    }

    /** Exposed for tests: how many times the tokenizer was constructed. */
    int tokenizerLoadsForTest() {
        synchronized (this) {
            return tokenizerLoads;
        }
    }

    /** Exposed for tests: how many analyses currently hold a resource lease. */
    public int activeUsesForTest() {
        synchronized (this) {
            return activeUses;
        }
    }

    /** Exposed for tests: lets a JVM test fail an analysis while its resource lease is held. */
    public void setTokenizerObserverForTest(Runnable observer) {
        tokenizerObserverForTest = observer;
    }

    /** JMdict furigana span table, loaded only when decomposition needs it. */
    public FuriganaTable jmdictFurigana() {
        FuriganaTable local = jmdictFurigana;
        if (local != null) return local;
        synchronized (this) {
            if (jmdictFurigana == null) jmdictFurigana = loadJmdictFurigana();
            return jmdictFurigana;
        }
    }

    /** JMdict preferred readings, loaded only when the preferred-reading fallback is reached. */
    public Map<String, String> jmdictPreferredReadings() {
        Map<String, String> local = jmdictPreferredReadings;
        if (local != null) return local;
        synchronized (this) {
            if (jmdictPreferredReadings == null) {
                jmdictPreferredReadings = loadJmdictPreferredReadings();
            }
            return jmdictPreferredReadings;
        }
    }

    /** Releases the tokenizer and dictionary tables when no analysis is using them. */
    public void trimMemory() {
        synchronized (this) {
            if (activeUses > 0) {
                trimPending = true;
                return;
            }
            clearLocked();
        }
    }

    private void clearLocked() {
        tokenizer = null;
        jmdictFurigana = null;
        jmdictPreferredReadings = null;
        trimPending = false;
    }

    private static FuriganaTable loadJmdictFurigana() {
        // JmdictFurigana holds ~231.6k entries, ~581.7k segments, ~2.393M key chars, ~1.085M reading chars.
        FuriganaTable.Builder out = new FuriganaTable.Builder(232_000, 582_000, 2_395_000, 1_087_000);
        try (InputStream in = LanguageModelPack.openOrClasspath(
                "jmdict/JmdictFurigana.txt.gz", "/jmdict/JmdictFurigana.txt.gz")) {
            if (in == null) return out.build();
            try (GZIPInputStream gz = new GZIPInputStream(in, 65_536)) {
                byte[] buf = new byte[65_536];
                int carry = 0;
                int read;
                while ((read = gz.read(buf, carry, buf.length - carry)) >= 0) {
                    int total = carry + read;
                    int lineStart = 0;
                    for (int i = 0; i < total; i++) {
                        if (buf[i] != '\n') continue;
                        int lineEnd = i;
                        if (lineEnd > lineStart && buf[lineEnd - 1] == '\r') lineEnd--;
                        if (lineEnd > lineStart) out.addLineUtf8(buf, lineStart, lineEnd);
                        lineStart = i + 1;
                    }
                    carry = total - lineStart;
                    if (carry > 0) {
                        if (carry == buf.length) {
                            buf = Arrays.copyOf(buf, buf.length << 1);
                        } else if (lineStart > 0) {
                            System.arraycopy(buf, lineStart, buf, 0, carry);
                        }
                    }
                }
                if (carry > 0) {
                    int lineEnd = carry;
                    if (buf[lineEnd - 1] == '\r') lineEnd--;
                    if (lineEnd > 0) out.addLineUtf8(buf, 0, lineEnd);
                }
            }
        } catch (Throwable ignored) {
        }
        return out.build();
    }

    private static Map<String, String> loadJmdictPreferredReadings() {
        // JmdictPreferredReadings holds ~2,319 entries, ~6.5k key chars, ~8.7k value chars.
        FlatStringMap.Builder out = new FlatStringMap.Builder(2_350, 6_700, 9_000);
        try (InputStream in = LanguageModelPack.openOrClasspath(
                "jmdict/JmdictPreferredReadings.txt.gz", "/jmdict/JmdictPreferredReadings.txt.gz")) {
            if (in == null) return out.build();
            try (GZIPInputStream gz = new GZIPInputStream(in, 16_384)) {
                byte[] buf = new byte[16_384];
                int carry = 0;
                int read;
                while ((read = gz.read(buf, carry, buf.length - carry)) >= 0) {
                    int total = carry + read;
                    int lastNl = total - 1;
                    while (lastNl >= 0 && buf[lastNl] != '\n') lastNl--;
                    if (lastNl >= 0) {
                        int chunkEnd = lastNl + 1;
                        out.addChunkUtf8(buf, 0, chunkEnd);
                        carry = total - chunkEnd;
                        if (carry > 0) {
                            System.arraycopy(buf, chunkEnd, buf, 0, carry);
                        }
                    } else {
                        carry = total;
                        if (carry == buf.length) {
                            buf = Arrays.copyOf(buf, buf.length << 1);
                        }
                    }
                }
                if (carry > 0) {
                    int lineEnd = carry;
                    if (buf[lineEnd - 1] == '\r') lineEnd--;
                    if (lineEnd > 0) out.addLineUtf8(buf, 0, lineEnd);
                }
            }
        } catch (Throwable ignored) {
        }
        return out.build();
    }

    /**
     * Compact read-only {@link Map}{@code <String, String>} backed by flat {@code char[]} blobs
     * and an open-addressed {@code int[]} table. Allocates zero {@code HashMap.Node} or per-entry
     * {@code String} objects at load time and is 100% reclaimable on {@link #trimMemory()}.
     */
    private static final class FlatStringMap extends AbstractMap<String, String> {
        private static final int ID_BITS = 21;
        private static final int ID_MASK = (1 << ID_BITS) - 1;
        private static final int TAG_MASK = ~ID_MASK;

        private final char[] keyBlob;
        private final int[] keyOffset;   // entryCount + 1
        private final char[] valBlob;
        private final int[] valStart;    // entryCount
        private final int[] valEnd;      // entryCount
        private final int[] index;       // power-of-two slots: (tag & TAG_MASK) | (entry + 1)
        private final int entryCount;

        private FlatStringMap(char[] keyBlob, int[] keyOffset, char[] valBlob,
                              int[] valStart, int[] valEnd, int[] index, int entryCount) {
            this.keyBlob = keyBlob;
            this.keyOffset = keyOffset;
            this.valBlob = valBlob;
            this.valStart = valStart;
            this.valEnd = valEnd;
            this.index = index;
            this.entryCount = entryCount;
        }

        @Override
        public int size() {
            return entryCount;
        }

        @Override
        public boolean isEmpty() {
            return entryCount == 0;
        }

        @Override
        public boolean containsKey(Object key) {
            return key instanceof String && find((String) key) >= 0;
        }

        @Override
        public String get(Object key) {
            if (!(key instanceof String)) return null;
            int entry = find((String) key);
            if (entry < 0) return null;
            int from = valStart[entry];
            return new String(valBlob, from, valEnd[entry] - from);
        }

        @Override
        public Set<Entry<String, String>> entrySet() {
            return new AbstractSet<Entry<String, String>>() {
                @Override
                public int size() {
                    return entryCount;
                }

                @Override
                public boolean contains(Object o) {
                    if (!(o instanceof Entry)) return false;
                    Entry<?, ?> e = (Entry<?, ?>) o;
                    if (!(e.getKey() instanceof String) || !(e.getValue() instanceof String)) {
                        return false;
                    }
                    int idx = find((String) e.getKey());
                    if (idx < 0) return false;
                    String target = (String) e.getValue();
                    int from = valStart[idx];
                    int len = valEnd[idx] - from;
                    if (len != target.length()) return false;
                    for (int i = 0; i < len; i++) {
                        if (valBlob[from + i] != target.charAt(i)) return false;
                    }
                    return true;
                }

                @Override
                public Iterator<Entry<String, String>> iterator() {
                    return new Iterator<Entry<String, String>>() {
                        private int cursor;

                        @Override
                        public boolean hasNext() {
                            return cursor < entryCount;
                        }

                        @Override
                        public Entry<String, String> next() {
                            if (cursor >= entryCount) throw new NoSuchElementException();
                            int idx = cursor++;
                            String k = new String(keyBlob, keyOffset[idx], keyOffset[idx + 1] - keyOffset[idx]);
                            String v = new String(valBlob, valStart[idx], valEnd[idx] - valStart[idx]);
                            return new SimpleImmutableEntry<>(k, v);
                        }
                    };
                }
            };
        }

        private int find(String key) {
            if (entryCount == 0) return -1;
            int[] idx = index;
            int mask = idx.length - 1;
            int h = 0;
            for (int i = 0, n = key.length(); i < n; i++) h = 31 * h + key.charAt(i);
            int smeared = smear(h);
            int tag = smeared & TAG_MASK;
            int slot = smeared & mask;
            while (true) {
                int stored = idx[slot];
                if (stored == 0) return -1;
                if ((stored & TAG_MASK) == tag) {
                    int entry = (stored & ID_MASK) - 1;
                    int from = keyOffset[entry];
                    int len = keyOffset[entry + 1] - from;
                    if (len == key.length()) {
                        boolean eq = true;
                        for (int i = 0; i < len; i++) {
                            if (keyBlob[from + i] != key.charAt(i)) {
                                eq = false;
                                break;
                            }
                        }
                        if (eq) return entry;
                    }
                }
                slot = (slot + 1) & mask;
            }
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
            private char[] vals;
            private int valLength;
            private int[] valStart;
            private int[] valEnd;
            private int[] index;
            private int entryCount;

            Builder(int expectedEntries, int expectedKeyChars, int expectedValChars) {
                int cap = Math.max(16, expectedEntries + 2);
                int indexCap = 16;
                while (indexCap <= expectedEntries * 2) indexCap <<= 1;
                this.keys = new char[Math.max(64, expectedKeyChars)];
                this.keyOffset = new int[cap];
                this.vals = new char[Math.max(64, expectedValChars)];
                this.valStart = new int[cap];
                this.valEnd = new int[cap];
                this.index = new int[indexCap];
            }

            void addChunkUtf8(byte[] buf, int start, int end) {
                int pos = start;
                while (pos < end) {
                    int nl = pos;
                    while (nl < end && buf[nl] != '\n') nl++;
                    int lineEnd = nl > pos && buf[nl - 1] == '\r' ? nl - 1 : nl;
                    if (lineEnd > pos) addLineUtf8(buf, pos, lineEnd);
                    pos = nl + 1;
                }
            }

            void addLineUtf8(byte[] buf, int start, int end) {
                if (start + 2 < end
                        && buf[start] == (byte) 0xEF
                        && buf[start + 1] == (byte) 0xBB
                        && buf[start + 2] == (byte) 0xBF) {
                    start += 3;
                }
                int sep = -1;
                for (int i = start; i < end; i++) {
                    if (buf[i] == '|') {
                        sep = i;
                        break;
                    }
                }
                if (sep <= start || sep >= end - 1) return;

                int keyStart = keyLength;
                int valStartPos = valLength;
                keys = ensure(keys, keyStart + (sep - start));
                vals = ensure(vals, valStartPos + (end - sep - 1));

                int kPos = decodeHiraganaUtf8(buf, start, sep, keys, keyStart);
                int vPos = kPos < 0 ? -1 : decodeHiraganaUtf8(buf, sep + 1, end, vals, valStartPos);
                if (vPos < 0) {
                    String k = Kana.toHiragana(new String(buf, start, sep - start, StandardCharsets.UTF_8));
                    String v = Kana.toHiragana(new String(buf, sep + 1, end - (sep + 1), StandardCharsets.UTF_8));
                    keys = ensure(keys, keyStart + k.length());
                    vals = ensure(vals, valStartPos + v.length());
                    k.getChars(0, k.length(), keys, keyStart);
                    v.getChars(0, v.length(), vals, valStartPos);
                    kPos = keyStart + k.length();
                    vPos = valStartPos + v.length();
                }

                int keyLen = kPos - keyStart;
                int h = 0;
                for (int i = keyStart; i < kPos; i++) h = 31 * h + keys[i];
                int smeared = smear(h);
                int tag = smeared & TAG_MASK;

                int[] idx = index;
                int mask = idx.length - 1;
                int slot = smeared & mask;
                while (true) {
                    int stored = idx[slot];
                    if (stored == 0) break;
                    if ((stored & TAG_MASK) == tag) {
                        int existing = (stored & ID_MASK) - 1;
                        int eFrom = keyOffset[existing];
                        if (keyOffset[existing + 1] - eFrom == keyLen) {
                            boolean eq = true;
                            for (int i = 0; i < keyLen; i++) {
                                if (keys[eFrom + i] != keys[keyStart + i]) {
                                    eq = false;
                                    break;
                                }
                            }
                            if (eq) {
                                // Match HashMap.put overwrite semantics on duplicate key.
                                valStart[existing] = valStartPos;
                                valEnd[existing] = vPos;
                                valLength = vPos;
                                return;
                            }
                        }
                    }
                    slot = (slot + 1) & mask;
                }

                boolean needRehash = (entryCount + 1) * 2 >= index.length;
                if (needRehash) rehash(index.length << 1);

                keyOffset = ensure(keyOffset, entryCount + 2);
                valStart = ensure(valStart, entryCount + 1);
                valEnd = ensure(valEnd, entryCount + 1);
                keyOffset[entryCount] = keyStart;
                valStart[entryCount] = valStartPos;
                valEnd[entryCount] = vPos;
                entryCount++;
                keyLength = kPos;
                valLength = vPos;
                keyOffset[entryCount] = keyLength;

                if (needRehash) {
                    int m = index.length - 1;
                    int s = smeared & m;
                    while (index[s] != 0) s = (s + 1) & m;
                    index[s] = tag | entryCount;
                } else {
                    index[slot] = tag | entryCount;
                }
            }

            FlatStringMap build() {
                if (entryCount == 0) {
                    return new FlatStringMap(new char[0], new int[1], new char[0],
                            new int[0], new int[0], new int[1], 0);
                }
                return new FlatStringMap(keys, keyOffset, vals, valStart, valEnd, index, entryCount);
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

            private static char[] ensure(char[] array, int needed) {
                if (needed <= array.length) return array;
                int cap = array.length;
                while (cap < needed) cap <<= 1;
                return Arrays.copyOf(array, cap);
            }

            private static int[] ensure(int[] array, int needed) {
                if (needed <= array.length) return array;
                int cap = array.length;
                while (cap < needed) cap <<= 1;
                return Arrays.copyOf(array, cap);
            }
        }
    }

    private static int decodeHiraganaUtf8(byte[] buf, int start, int end, char[] out, int outPos) {
        int i = start;
        while (i < end) {
            byte b0s = buf[i];
            if (b0s >= -31 && b0s <= -20) {
                if (i + 2 >= end) return -1;
                byte b1 = buf[i + 1];
                byte b2 = buf[i + 2];
                if (b1 >= -64 || b2 >= -64) return -1;
                int ch = ((b0s & 0x0F) << 12) | ((b1 & 0x3F) << 6) | (b2 & 0x3F);
                if ((char) (ch - 0x30A1) <= 0x55) ch -= 0x60;
                out[outPos++] = (char) ch;
                i += 3;
            } else if (b0s >= 0) {
                out[outPos++] = (char) b0s;
                i++;
            } else {
                int b0 = b0s & 0xFF;
                if ((b0 & 0xF0) == 0xE0 && i + 2 < end) {
                    byte b1 = buf[i + 1];
                    byte b2 = buf[i + 2];
                    if (b1 >= -64 || b2 >= -64) return -1;
                    int ch = ((b0 & 0x0F) << 12) | ((b1 & 0x3F) << 6) | (b2 & 0x3F);
                    if (ch < 0x800 || (ch >= 0xD800 && ch <= 0xDFFF)) return -1;
                    out[outPos++] = (char) ch;
                    i += 3;
                } else if ((b0 & 0xE0) == 0xC0 && i + 1 < end) {
                    byte b1 = buf[i + 1];
                    if (b1 >= -64 || b0 < 0xC2) return -1;
                    out[outPos++] = (char) (((b0 & 0x1F) << 6) | (b1 & 0x3F));
                    i += 2;
                } else if ((b0 & 0xF8) == 0xF0 && i + 3 < end) {
                    byte b1 = buf[i + 1];
                    byte b2 = buf[i + 2];
                    byte b3 = buf[i + 3];
                    if (b1 >= -64 || b2 >= -64 || b3 >= -64) return -1;
                    int cp = ((b0 & 0x07) << 18) | ((b1 & 0x3F) << 12) | ((b2 & 0x3F) << 6) | (b3 & 0x3F);
                    if (cp < 0x10000 || cp > 0x10FFFF) return -1;
                    out[outPos++] = Character.highSurrogate(cp);
                    out[outPos++] = Character.lowSurrogate(cp);
                    i += 4;
                } else {
                    return -1;
                }
            }
        }
        return outPos;
    }

    static List<JapaneseReading.FuriganaSegment> parseJmdictSpanSpec(String spec) {
        ArrayList<JapaneseReading.FuriganaSegment> segments = new ArrayList<>();
        if (spec == null || spec.trim().isEmpty()) return segments;
        String[] parts = spec.split(";");
        for (String part : parts) {
            if (part == null || part.trim().isEmpty()) continue;
            int colon = part.indexOf(':');
            if (colon <= 0 || colon >= part.length() - 1) continue;
            String range = part.substring(0, colon);
            String reading = Kana.toHiragana(part.substring(colon + 1));
            int dash = range.indexOf('-');
            try {
                int start;
                int end;
                if (dash > 0) {
                    start = Integer.parseInt(range.substring(0, dash));
                    end = Integer.parseInt(range.substring(dash + 1)) + 1;
                } else {
                    start = Integer.parseInt(range);
                    end = start + 1;
                }
                if (start >= 0 && end > start && !reading.isEmpty()) {
                    segments.add(new JapaneseReading.FuriganaSegment(start, end, reading));
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return segments;
    }
}
