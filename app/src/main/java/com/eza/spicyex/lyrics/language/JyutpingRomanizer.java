package com.eza.spicyex.lyrics.language;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/** Android port/adaptation of Spicy to-jyutping path. Uses packaged to-jyutping-derived char map. */
final class JyutpingRomanizer {
    private static final int BMP_START = 0x3400;
    private static final int BMP_END = 0xA000;

    static final class Segment {
        final String reading;
        final int codePoint;
        /** Source code points covered: 1 for a character, the phrase length for a phrase. */
        final int length;
        Segment(String reading, int codePoint) { this(reading, codePoint, 1); }
        Segment(String reading, int codePoint, int length) {
            this.reading = reading; this.codePoint = codePoint; this.length = length;
        }
    }
    static final class TrieWalk {
        final java.util.List<Segment> segments;
        TrieWalk(java.util.List<Segment> segments) { this.segments = segments; }
    }

    private static final class CharMap {
        final String[] bmp = new String[BMP_END - BMP_START];
        final HashMap<Integer, String> extra = new HashMap<>(256);

        void put(int cp, String reading) {
            if (cp >= BMP_START && cp < BMP_END) {
                bmp[cp - BMP_START] = reading;
            } else {
                extra.put(cp, reading);
            }
        }

        String get(int cp) {
            if (cp >= BMP_START && cp < BMP_END) return bmp[cp - BMP_START];
            return extra.get(cp);
        }
    }

    private static final class TrieNode {
        final int[] keys;
        final TrieNode[] children;
        final TrieNode[] rootBmp;
        final String reading;

        TrieNode(int[] keys, TrieNode[] children, TrieNode[] rootBmp, String reading) {
            this.keys = keys;
            this.children = children;
            this.rootBmp = rootBmp;
            this.reading = reading;
        }

        TrieNode step(int cp) {
            if (rootBmp != null && cp >= BMP_START && cp < BMP_END) {
                return rootBmp[cp - BMP_START];
            }
            int[] k = keys;
            if (k == null) return null;
            int len = k.length;
            if (len <= 8) {
                for (int i = 0; i < len; i++) {
                    int key = k[i];
                    if (key == cp) return children[i];
                    if (key > cp) return null;
                }
                return null;
            }
            int idx = Arrays.binarySearch(k, cp);
            return idx < 0 ? null : children[idx];
        }
    }

    private static final class BuilderNode {
        HashMap<Integer, BuilderNode> children;
        String reading;

        TrieNode compact(boolean isRoot) {
            if (children == null || children.isEmpty()) {
                return new TrieNode(null, null, null, reading);
            }
            int size = children.size();
            int[] keys = new int[size];
            int p = 0;
            for (Integer k : children.keySet()) keys[p++] = k;
            Arrays.sort(keys);
            TrieNode[] nodes = new TrieNode[size];
            TrieNode[] bmp = isRoot ? new TrieNode[BMP_END - BMP_START] : null;
            for (int i = 0; i < size; i++) {
                int key = keys[i];
                TrieNode child = children.get(key).compact(false);
                nodes[i] = child;
                if (bmp != null && key >= BMP_START && key < BMP_END) {
                    bmp[key - BMP_START] = child;
                }
            }
            return new TrieNode(keys, nodes, bmp, reading);
        }
    }

    private static volatile CharMap map;
    private static volatile TrieNode trie;

    /**
     * Cantonese revision 2 (cjk-labs {@code docs/eza-cantonese-revision-2.md}, policy
     * {@code eza-2026-11-15.3/adapter-2026-11-18.5}). Part of the romanization cache key.
     */
    static final String REVISION = "adapter-2026-11-18.5";
    /** R2a: interjections and sentence-final particles keep the bare vowel. */
    private static final String PARTICLES = "啊呀吖哦喔噢哎唉欸誒噯嗄";

    private JyutpingRomanizer() {}

    static String romanize(String text) {
        if (text == null || text.trim().isEmpty()) return text;
        String lookupText = ChineseCharacterConverter.cantoneseLookupForm(text);
        int[] source = toCodePoints(text);
        int[] lookup = (lookupText == null || lookupText == text || lookupText.equals(text))
                ? source : toCodePoints(lookupText);
        if (lookup.length != source.length) lookup = source;
        TrieNode localTrie = trie();
        CharMap local = map();
        StringBuilder out = new StringBuilder(text.length() * 4);
        boolean lastWasReading = false;
        for (int i = 0; i < lookup.length; ) {
            TrieNode node = localTrie;
            TrieNode matchedNode = null;
            int phraseEnd = i;
            for (int j = i; j < lookup.length; j++) {
                node = node.step(lookup[j]);
                if (node == null) break;
                if (node.reading != null) {
                    matchedNode = node;
                    phraseEnd = j + 1;
                }
            }
            if (matchedNode != null) {
                if (out.length() > 0 && lastWasReading) out.append(' ');
                out.append(preferNgInitial(matchedNode.reading, source, i));
                lastWasReading = true;
                i = phraseEnd;
                continue;
            }
            String value = local.get(lookup[i]);
            if (value != null && !isBlankAscii(value)) {
                if (out.length() > 0 && lastWasReading) out.append(' ');
                out.append(preferNgInitial(value, source, i));
                lastWasReading = true;
            } else {
                int cp = source[i];
                if (out.length() > 0 && lastWasReading && shouldSeparateFallback(cp)) out.append(' ');
                out.appendCodePoint(cp);
                lastWasReading = false;
            }
            i++;
        }
        return collapseSpacesAndTrim(out);
    }

    /** Streaming Cantonese eza式 rendering without intermediate Segment lists. */
    static String romanizeEza(String text, boolean tones) {
        if (text == null) return null;
        int tLen = text.length();
        if (tLen == 1) {
            char c = text.charAt(0);
            if (c <= ' ') return text;
            if (!Character.isSurrogate(c)) {
                int lookupCp = ChineseCharacterConverter.cantoneseLookupSingleChar(c);
                TrieNode matched = trie().step(lookupCp);
                String raw = (matched != null && matched.reading != null)
                        ? matched.reading : map().get(lookupCp);
                if (raw != null && !isBlankAscii(raw)) {
                    return EzaChineseRomanizer.cantonese(preferNgInitialSingle(raw, c), tones);
                }
                return text;
            }
        }
        String lookupText = ChineseCharacterConverter.cantoneseLookupForm(text);
        int[] source = toCodePoints(text);
        int[] lookup = (lookupText == null || lookupText == text || lookupText.equals(text))
                ? source : toCodePoints(lookupText);
        if (lookup.length != source.length) lookup = source;
        TrieNode localTrie = trie();
        CharMap local = map();
        StringBuilder out = new StringBuilder(tLen * 4);
        boolean lastReading = false;
        for (int i = 0; i < lookup.length; ) {
            TrieNode node = localTrie;
            TrieNode matchedNode = null;
            int phraseEnd = i;
            for (int j = i; j < lookup.length; j++) {
                node = node.step(lookup[j]);
                if (node == null) break;
                if (node.reading != null) {
                    matchedNode = node;
                    phraseEnd = j + 1;
                }
            }
            if (matchedNode != null) {
                if (out.length() > 0 && lastReading) out.append(' ');
                EzaChineseRomanizer.appendCantonese(out, preferNgInitial(matchedNode.reading, source, i), tones);
                lastReading = true;
                i = phraseEnd;
                continue;
            }
            String value = local.get(lookup[i]);
            if (value != null && !isBlankAscii(value)) {
                if (out.length() > 0 && lastReading) out.append(' ');
                EzaChineseRomanizer.appendCantonese(out, preferNgInitial(value, source, i), tones);
                lastReading = true;
            } else {
                int cp = source[i];
                if (out.length() > 0 && lastReading && cp < 128 && Character.isLetterOrDigit(cp)) out.append(' ');
                out.appendCodePoint(cp);
                lastReading = false;
            }
            i++;
        }
        return collapseSpacesAndTrim(out);
    }

    /** Streaming tone-stripped Jyutping without intermediate Segment lists or regex splits. */
    static String romanizeStripped(String text) {
        if (text == null) return null;
        String lookupText = ChineseCharacterConverter.cantoneseLookupForm(text);
        int[] source = toCodePoints(text);
        int[] lookup = (lookupText == null || lookupText == text || lookupText.equals(text))
                ? source : toCodePoints(lookupText);
        if (lookup.length != source.length) lookup = source;
        TrieNode localTrie = trie();
        CharMap local = map();
        StringBuilder out = new StringBuilder(text.length() * 4);
        boolean lastReading = false;
        for (int i = 0; i < lookup.length; ) {
            TrieNode node = localTrie;
            TrieNode matchedNode = null;
            int phraseEnd = i;
            for (int j = i; j < lookup.length; j++) {
                node = node.step(lookup[j]);
                if (node == null) break;
                if (node.reading != null) {
                    matchedNode = node;
                    phraseEnd = j + 1;
                }
            }
            if (matchedNode != null) {
                if (out.length() > 0 && lastReading) out.append(' ');
                appendStrippedReading(out, preferNgInitial(matchedNode.reading, source, i));
                lastReading = true;
                i = phraseEnd;
                continue;
            }
            String value = local.get(lookup[i]);
            if (value != null && !isBlankAscii(value)) {
                if (out.length() > 0 && lastReading) out.append(' ');
                appendStrippedReading(out, preferNgInitial(value, source, i));
                lastReading = true;
            } else {
                int cp = source[i];
                if (out.length() > 0 && lastReading && cp >= 0 && cp < 128 && Character.isLetterOrDigit(cp)) out.append(' ');
                out.appendCodePoint(cp);
                lastReading = false;
            }
            i++;
        }
        return collapseSpacesAndTrim(out);
    }

    private static void appendStrippedReading(StringBuilder out, String reading) {
        int len = reading.length();
        int pos = 0;
        boolean first = true;
        while (pos < len) {
            while (pos < len && Character.isWhitespace(reading.charAt(pos))) pos++;
            if (pos >= len) break;
            int end = pos;
            while (end < len && !Character.isWhitespace(reading.charAt(end))) end++;
            if (!first) out.append(' ');
            first = false;
            int stripEnd = end;
            if (stripEnd > pos) {
                char last = reading.charAt(stripEnd - 1);
                if (last >= '1' && last <= '9') stripEnd--;
            }
            out.append(reading, pos, stripEnd);
            pos = end;
        }
    }

    /** Direct zero-Segment tone-class extraction for {@link ChineseSongGuess}. */
    static void fillToneClasses(String han, String lookupText, int[] tones) {
        int n = han.length();
        String effectiveLookup = (lookupText != null && lookupText.length() == n) ? lookupText : han;
        TrieNode localTrie = trie();
        CharMap local = map();
        for (int i = 0; i < n; ) {
            TrieNode node = localTrie;
            TrieNode matchedNode = null;
            int phraseEnd = i;
            for (int j = i; j < n; j++) {
                node = node.step(effectiveLookup.charAt(j));
                if (node == null) break;
                if (node.reading != null) {
                    matchedNode = node;
                    phraseEnd = j + 1;
                }
            }
            if (matchedNode != null) {
                int segLen = phraseEnd - i;
                String reading = matchedNode.reading;
                if (segLen == 1) {
                    tones[i] = singleSyllableToneClass(reading);
                } else {
                    fillPhraseToneClasses(reading, segLen, tones, i);
                }
                i = phraseEnd;
                continue;
            }
            String value = local.get(effectiveLookup.charAt(i));
            if (value != null && !isBlankAscii(value)) {
                tones[i] = singleSyllableToneClass(value);
            }
            i++;
        }
    }

    private static int singleSyllableToneClass(String reading) {
        int s = 0, e = reading.length();
        while (s < e && reading.charAt(s) <= ' ') s++;
        while (e > s && reading.charAt(e - 1) <= ' ') e--;
        if (s >= e) return -1;
        for (int p = s; p < e; p++) {
            if (Character.isWhitespace(reading.charAt(p))) return -1;
        }
        return toneClassChar(reading.charAt(e - 1));
    }

    private static void fillPhraseToneClasses(String reading, int segLen, int[] tones, int index) {
        int rLen = reading.length();
        int count = 0;
        int p = 0;
        while (p < rLen) {
            while (p < rLen && Character.isWhitespace(reading.charAt(p))) p++;
            if (p >= rLen) break;
            while (p < rLen && !Character.isWhitespace(reading.charAt(p))) p++;
            count++;
        }
        if (count != segLen) return;
        int k = 0;
        p = 0;
        while (p < rLen && index + k < tones.length) {
            while (p < rLen && Character.isWhitespace(reading.charAt(p))) p++;
            if (p >= rLen) break;
            while (p < rLen && !Character.isWhitespace(reading.charAt(p))) p++;
            tones[index + k] = toneClassChar(reading.charAt(p - 1));
            k++;
        }
    }

    private static int toneClassChar(char last) {
        switch (last) {
            case '4': return 0;
            case '6': return 1;
            case '3': case '5': return 2;
            case '1': case '2': return 3;
            default: return -1;
        }
    }

    private static String collapseSpacesAndTrim(StringBuilder raw) {
        int len = raw.length();
        int start = 0;
        while (start < len && raw.charAt(start) <= ' ') start++;
        int end = len;
        while (end > start && raw.charAt(end - 1) <= ' ') end--;
        if (start >= end) return "";
        // Fast path: already clean single-spaced ASCII spaces.
        boolean clean = true;
        boolean prevSpace = false;
        for (int i = start; i < end; i++) {
            char c = raw.charAt(i);
            if (c == '\t') { clean = false; break; }
            if (c == ' ') {
                if (prevSpace) { clean = false; break; }
                prevSpace = true;
            } else {
                prevSpace = false;
            }
        }
        if (clean) return raw.substring(start, end);
        StringBuilder out = new StringBuilder(end - start);
        prevSpace = false;
        for (int i = start; i < end; i++) {
            char c = raw.charAt(i);
            if (c == ' ' || c == '\t') {
                if (!prevSpace) {
                    out.append(' ');
                    prevSpace = true;
                }
            } else {
                out.append(c);
                prevSpace = false;
            }
        }
        return out.toString();
    }

    /**
     * Reads the source text (R1): a passage without traditional-only characters is looked up
     * through its character-preserving traditional form, because the lexicon ranks traditional
     * readings (simplified 离 would read ci1, 離 reads lei4). Passthrough segments keep the
     * source code points; phrase segments carry {@code codePoint == -1}.
     */
    static TrieWalk walk(String text) {
        return walk(text, true);
    }

    /** {@code ngInitial == false} returns the lexicon readings without the R2 ng insertion. */
    static TrieWalk walk(String text, boolean ngInitial) {
        if (text == null) return new TrieWalk(new java.util.ArrayList<>());
        String lookupText = ChineseCharacterConverter.cantoneseLookupForm(text);
        return walkWithLookupForm(text, lookupText, ngInitial);
    }

    /** Walks {@code text} using a precomputed {@link ChineseCharacterConverter#cantoneseLookupForm}. */
    static TrieWalk walkWithLookupForm(String text, String lookupText, boolean ngInitial) {
        if (text == null || text.isEmpty()) return new TrieWalk(new java.util.ArrayList<>());
        int[] source = toCodePoints(text);
        int[] lookup = (lookupText == null || lookupText == text || lookupText.equals(text))
                ? source : toCodePoints(lookupText);
        if (lookup.length != source.length) lookup = source;
        java.util.ArrayList<Segment> segments = new java.util.ArrayList<>(lookup.length);
        TrieNode localTrie = trie();
        CharMap local = map();
        for (int i = 0; i < lookup.length; ) {
            TrieNode node = localTrie;
            TrieNode matchedNode = null;
            int phraseEnd = i;
            for (int j = i; j < lookup.length; j++) {
                node = node.step(lookup[j]);
                if (node == null) break;
                if (node.reading != null) {
                    matchedNode = node;
                    phraseEnd = j + 1;
                }
            }
            if (matchedNode != null) {
                String reading = matchedNode.reading;
                segments.add(new Segment(ngInitial ? preferNgInitial(reading, source, i) : reading, -1,
                        phraseEnd - i));
                i = phraseEnd;
                continue;
            }
            String value = local.get(lookup[i]);
            segments.add(value == null || isBlankAscii(value)
                    ? new Segment(null, source[i])
                    : new Segment(ngInitial ? preferNgInitial(value, source, i) : value, source[i]));
            i++;
        }
        return new TrieWalk(segments);
    }

    private static int[] toCodePoints(String text) {
        int len = text.length();
        int count = text.codePointCount(0, len);
        int[] out = new int[count];
        if (count == len) {
            for (int i = 0; i < len; i++) out[i] = text.charAt(i);
            return out;
        }
        int at = 0;
        for (int i = 0; i < count; i++) {
            int cp = text.codePointAt(at);
            out[i] = cp;
            at += Character.charCount(cp);
        }
        return out;
    }

    private static boolean isBlankAscii(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) > ' ') return false;
        }
        return true;
    }

    private static String preferNgInitialSingle(String reading, int sourceCp) {
        int len = reading.length();
        int s = 0;
        while (s < len && reading.charAt(s) <= ' ') s++;
        int e = len;
        while (e > s && reading.charAt(e - 1) <= ' ') e--;
        if (s >= e) return "";
        int firstSpace = -1;
        for (int i = s; i < e; i++) {
            if (Character.isWhitespace(reading.charAt(i))) {
                firstSpace = i;
                break;
            }
        }
        if (firstSpace < 0) {
            boolean particle = PARTICLES.indexOf(sourceCp) >= 0;
            char c = reading.charAt(s);
            String trimmed = (s == 0 && e == len) ? reading : reading.substring(s, e);
            return (!particle && (c == 'a' || c == 'o' || c == 'u')) ? "ng" + trimmed : trimmed;
        }
        return preferNgInitial(reading, new int[]{sourceCp}, 0);
    }

    /**
     * R2: a null-initial syllable starting with a, o or u takes the initial ng (愛 ngoi3,
     * 屋 nguk1), except interjections and sentence-final particles (R2a). Syllables align with
     * the source characters from {@code start}; the lexicon gives one syllable per character.
     */
    private static String preferNgInitial(String reading, int[] source, int start) {
        int len = reading.length();
        int s = 0;
        while (s < len && reading.charAt(s) <= ' ') s++;
        int e = len;
        while (e > s && reading.charAt(e - 1) <= ' ') e--;
        if (s >= e) return "";
        // Fast path for single-syllable reading (no internal whitespace).
        int firstSpace = -1;
        for (int i = s; i < e; i++) {
            if (Character.isWhitespace(reading.charAt(i))) {
                firstSpace = i;
                break;
            }
        }
        if (firstSpace < 0) {
            boolean particle = start < source.length && PARTICLES.indexOf(source[start]) >= 0;
            char c = reading.charAt(s);
            if (!particle && (c == 'a' || c == 'o' || c == 'u')) {
                return "ng" + (s == 0 && e == len ? reading : reading.substring(s, e));
            }
            return s == 0 && e == len ? reading : reading.substring(s, e);
        }
        StringBuilder out = new StringBuilder(e - s + 8);
        int pos = s;
        int k = 0;
        while (pos < e) {
            while (pos < e && Character.isWhitespace(reading.charAt(pos))) pos++;
            if (pos >= e) break;
            int segEnd = pos;
            while (segEnd < e && !Character.isWhitespace(reading.charAt(segEnd))) segEnd++;
            int index = start + k;
            boolean particle = index < source.length && PARTICLES.indexOf(source[index]) >= 0;
            if (k > 0) out.append(' ');
            char c = reading.charAt(pos);
            if (!particle && (c == 'a' || c == 'o' || c == 'u')) out.append("ng");
            out.append(reading, pos, segEnd);
            k++;
            pos = segEnd;
        }
        return out.toString();
    }

    /** The context-free lexicon reading of one character, without R2; null when absent. */
    static String characterReading(int codePoint) {
        String value = map().get(codePoint);
        if (value == null) return null;
        int len = value.length();
        int s = 0;
        while (s < len && value.charAt(s) <= ' ') s++;
        int e = len;
        while (e > s && value.charAt(e - 1) <= ' ') e--;
        if (s >= e) return null;
        return (s == 0 && e == len) ? value : value.substring(s, e);
    }

    private static boolean shouldSeparateFallback(int cp) {
        return cp < 128 && Character.isLetterOrDigit(cp);
    }

    private static CharMap map() {
        CharMap local = map;
        if (local != null) return local;
        synchronized (JyutpingRomanizer.class) {
            if (map == null) map = buildMap();
            return map;
        }
    }

    private static TrieNode trie() {
        TrieNode local = trie;
        if (local != null) return local;
        synchronized (JyutpingRomanizer.class) {
            if (trie == null) trie = buildTrie();
            return trie;
        }
    }

    private static CharMap buildMap() {
        CharMap out = new CharMap();
        String data = JyutpingCharMapData.data();
        int len = data.length();
        int pos = 0;
        while (pos < len) {
            int nl = data.indexOf('\n', pos);
            int end = nl < 0 ? len : nl;
            if (end - pos >= 3) {
                int eq = data.indexOf('=', pos);
                if (eq > pos && eq < end - 1) {
                    int cp = data.codePointAt(pos);
                    out.put(cp, data.substring(eq + 1, end));
                }
            }
            pos = nl < 0 ? len : nl + 1;
        }
        return out;
    }

    private static TrieNode buildTrie() {
        BuilderNode root = new BuilderNode();
        String data = JyutpingTrieData.data();
        int len = data.length();
        int pos = 0;
        while (pos < len) {
            int nl = data.indexOf('\n', pos);
            int end = nl < 0 ? len : nl;
            int eq = data.indexOf('=', pos);
            if (eq > pos && eq < end - 1) {
                int rStart = eq + 1;
                while (rStart < end && data.charAt(rStart) <= ' ') rStart++;
                int rEnd = end;
                while (rEnd > rStart && data.charAt(rEnd - 1) <= ' ') rEnd--;
                if (rEnd > rStart) {
                    String reading = data.substring(rStart, rEnd);
                    BuilderNode node = root;
                    for (int i = pos; i < eq; ) {
                        int cp = data.codePointAt(i);
                        if (node.children == null) node.children = new HashMap<>(4);
                        BuilderNode next = node.children.get(cp);
                        if (next == null) {
                            next = new BuilderNode();
                            node.children.put(cp, next);
                        }
                        node = next;
                        i += Character.charCount(cp);
                    }
                    node.reading = reading;
                }
            }
            pos = nl < 0 ? len : nl + 1;
        }
        return root.compact(true);
    }
}
