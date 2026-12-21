package com.eza.spicyex.lyrics.language;

import com.eza.spicyex.lyrics.ChineseCharacterForm;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/** Phrase-aware display projection using the desktop OpenCC s2tw and t2s dictionaries.
 * Matching, segmentation, and IDS handling are adapted from opencc-js (MIT).
 * See the bundled opencc licenses and provenance for the Apache-2.0 dictionary data. */
public final class ChineseCharacterConverter {
    private ChineseCharacterConverter() {}

    public static String convert(String text, ChineseCharacterForm form) {
        if (text == null) return "";
        if (form == null || form == ChineseCharacterForm.ORIGINAL || text.isEmpty()) return text;
        int[] input = codePoints(text);
        int[] normalized = convertPoints(input, Common.NORMALIZATION);
        if (form == ChineseCharacterForm.SIMPLIFIED) {
            return convertToString(normalized, Simplified.CONVERSION, text, normalized == input);
        }
        return traditionalString(normalized, true);
    }

    /** Convert once with full phrase context, then project canonical code-point spans. */
    public static Projection project(String text, ChineseCharacterForm form) {
        Projection source = Projection.identity(text == null ? "" : text);
        if (form == null || form == ChineseCharacterForm.ORIGINAL || source.text.isEmpty()) return source;
        Projection normalized = source.through(Common.NORMALIZATION);
        if (form == ChineseCharacterForm.SIMPLIFIED) return normalized.through(Simplified.CONVERSION);
        return traditional(normalized, true);
    }

    /**
     * The Cantonese lookup form (revision 2, R1). A passage with no traditional-only characters
     * is read through OpenCC cn→t without regional variants, because the Jyutping lexicon ranks
     * traditional readings. Otherwise, or when the conversion would change the code-point count,
     * the source is returned unchanged.
     */
    public static String cantoneseLookupForm(String text) {
        if (text == null || text.isEmpty()) return text == null ? "" : text;
        if (text.length() == 1) {
            char c = text.charAt(0);
            if (!Character.isSurrogate(c)) {
                return cantoneseLookupSingleBmp(text, c);
            }
        }
        int[] input = codePoints(text);
        if (Simplified.CONVERSION.changesAny(input)) return text;
        String converted = traditionalString(input, false);
        return converted.codePointCount(0, converted.length()) == input.length
                ? converted : text;
    }

    /** Zero-allocation single BMP character Cantonese lookup form (matching {@link #cantoneseLookupForm}). */
    static int cantoneseLookupSingleChar(int cp) {
        if (cp < 0 || cp > 0xFFFF) return cp;
        String simp = Simplified.CONVERSION.singleValue(cp);
        if (simp != null && !(simp.length() == 1 && simp.charAt(0) == cp)) {
            return cp;
        }
        String trad = Traditional.CONVERSION.singleValue(cp);
        if (trad == null || trad.isEmpty()) return cp;
        if (trad.length() == 1 && !Character.isSurrogate(trad.charAt(0))) return trad.charAt(0);
        if (trad.codePointCount(0, trad.length()) == 1) return trad.codePointAt(0);
        return cp;
    }

    private static String cantoneseLookupSingleBmp(String original, char c) {
        String simp = Simplified.CONVERSION.singleValue(c);
        if (simp != null && !(simp.length() == 1 && simp.charAt(0) == c)) {
            return original;
        }
        String trad = Traditional.CONVERSION.singleValue(c);
        if (trad == null || trad.isEmpty()) return original;
        return trad.codePointCount(0, trad.length()) == 1 ? trad : original;
    }

    private static int[] convertPoints(int[] input, Trie dictionary) {
        if (!dictionary.changesAny(input)) return input;
        String converted = convertToString(input, dictionary, null, false);
        return codePoints(converted);
    }

    private static String convertToString(int[] input, Trie dictionary, String originalIfUnchanged,
                                          boolean canReturnOriginal) {
        StringBuilder out = null;
        for (int start = 0; start < input.length; ) {
            long packed = dictionary.matchPacked(input, start, input.length, false);
            if (packed >= 0L) {
                int matchEnd = (int) (packed >>> 32);
                String value = dictionary.valueOf((int) packed);
                if (out == null) {
                    if (matchesSlice(value, input, start, matchEnd)) {
                        start = matchEnd;
                        continue;
                    }
                    out = new StringBuilder(input.length * 2);
                    appendCodePoints(out, input, 0, start);
                }
                out.append(value);
                start = matchEnd;
            } else {
                int end = unmatchedEnd(input, start, input.length);
                if (out != null) appendCodePoints(out, input, start, end);
                start = end;
            }
        }
        if (out == null) {
            return (canReturnOriginal && originalIfUnchanged != null)
                    ? originalIfUnchanged : new String(input, 0, input.length);
        }
        return out.toString();
    }

    private static String traditionalString(int[] input, boolean regionalVariants) {
        StringBuilder output = new StringBuilder(input.length * 2);
        for (int start = 0; start < input.length; ) {
            long packed = Traditional.CONVERSION.matchPacked(input, start, input.length, true);
            if (packed >= 0L) {
                int phraseEnd = (int) (packed >>> 32);
                String phraseValue = Traditional.CONVERSION.valueOf((int) packed);
                if (regionalVariants) {
                    int[] phrasePoints = codePoints(phraseValue);
                    output.append(convertToString(phrasePoints, Traditional.VARIANTS, phraseValue, true));
                } else {
                    output.append(phraseValue);
                }
                start = phraseEnd;
            } else {
                int end = unmatchedEnd(input, start, input.length);
                while (end < input.length
                        && Traditional.CONVERSION.matchEnd(input, end, input.length, true) < 0) {
                    end = unmatchedEnd(input, end, input.length);
                }
                if (regionalVariants) {
                    StringBuilder seg = new StringBuilder(end - start);
                    appendConvertedRange(seg, input, start, end, Traditional.CONVERSION);
                    String segText = seg.toString();
                    output.append(convertToString(codePoints(segText), Traditional.VARIANTS, segText, true));
                } else {
                    appendConvertedRange(output, input, start, end, Traditional.CONVERSION);
                }
                start = end;
            }
        }
        return output.toString();
    }

    private static void appendConvertedRange(StringBuilder out, int[] input, int rangeStart,
                                             int rangeEnd, Trie dictionary) {
        for (int start = rangeStart; start < rangeEnd; ) {
            long packed = dictionary.matchPacked(input, start, rangeEnd, false);
            if (packed >= 0L) {
                int matchEnd = (int) (packed >>> 32);
                out.append(dictionary.valueOf((int) packed));
                start = matchEnd;
            } else {
                int end = unmatchedEnd(input, start, rangeEnd);
                appendCodePoints(out, input, start, end);
                start = end;
            }
        }
    }

    private static void appendCodePoints(StringBuilder out, int[] input, int start, int end) {
        for (int i = start; i < end; i++) out.appendCodePoint(input[i]);
    }

    private static boolean matchesSlice(String value, int[] input, int start, int end) {
        int pos = 0;
        int len = value.length();
        for (int i = start; i < end; i++) {
            if (pos >= len) return false;
            int cp = value.codePointAt(pos);
            if (cp != input[i]) return false;
            pos += Character.charCount(cp);
        }
        return pos == len;
    }

    private static Projection traditional(Projection normalized, boolean regionalVariants) {
        int[] input = codePoints(normalized.text);
        int[] boundaries = new int[input.length + 1];
        StringBuilder output = new StringBuilder(normalized.text.length());
        int outputCp = 0;
        for (int start = 0; start < input.length;) {
            Match phrase = Traditional.CONVERSION.match(input, start, input.length, true);
            int end;
            if (phrase != null) {
                end = phrase.end;
            } else {
                // OpenCC keeps each contiguous unmatched region as one segment.
                end = unmatchedEnd(input, start, input.length);
                while (end < input.length
                        && Traditional.CONVERSION.match(input, end, input.length, true) == null) {
                    end = unmatchedEnd(input, end, input.length);
                }
            }
            Projection segment = Projection.identity(new String(input, start, end - start))
                    .through(Traditional.CONVERSION);
            if (regionalVariants) segment = segment.through(Traditional.VARIANTS);
            output.append(segment.text);
            for (int i = start; i <= end; i++) boundaries[i] = outputCp + segment.mapBoundary(i - start);
            outputCp += segment.targetOffsets.length - 1;
            start = end;
        }
        return normalized.then(output.toString(), boundaries);
    }

    /** Immutable source-to-display map. All arguments and results use Unicode code points. */
    public static final class Projection {
        public final String text;
        private final int[] sourceBoundaries;
        private final int[] targetOffsets;

        private Projection(String text, int[] sourceBoundaries) {
            this.text = text;
            this.sourceBoundaries = sourceBoundaries;
            this.targetOffsets = utf16Offsets(text);
        }

        public int sourceCodePointCount() { return sourceBoundaries.length - 1; }

        public int mapBoundary(int sourceCp) {
            if (sourceCp < 0 || sourceCp >= sourceBoundaries.length) {
                throw new IndexOutOfBoundsException("Invalid source code-point boundary: " + sourceCp);
            }
            return sourceBoundaries[sourceCp];
        }

        public String slice(int startCp, int endCp) {
            if (endCp < startCp) throw new IndexOutOfBoundsException("Reversed source range");
            return text.substring(targetOffsets[mapBoundary(startCp)], targetOffsets[mapBoundary(endCp)]);
        }

        static Projection identity(String text) {
            int count = text.codePointCount(0, text.length());
            int[] boundaries = new int[count + 1];
            for (int i = 0; i <= count; i++) boundaries[i] = i;
            return new Projection(text, boundaries);
        }

        Projection then(String target, int[] nextBoundaries) {
            int[] composed = new int[sourceBoundaries.length];
            for (int i = 0; i < composed.length; i++) composed[i] = nextBoundaries[sourceBoundaries[i]];
            return new Projection(target, composed);
        }

        Projection through(Trie dictionary) {
            int[] input = codePoints(text);
            int[] boundaries = new int[input.length + 1];
            StringBuilder output = new StringBuilder(text.length());
            int outputCp = 0;
            for (int start = 0; start < input.length;) {
                Match match = dictionary.match(input, start, input.length, false);
                int end = match == null ? unmatchedEnd(input, start, input.length) : match.end;
                String replacement = match == null ? new String(input, start, end - start) : match.value;
                int replacementCp = replacement.codePointCount(0, replacement.length());
                for (int i = start; i <= end; i++) {
                    // Equal-length substitutions retain each timed character's ownership.
                    boundaries[i] = outputCp
                            + (int) ((long) (i - start) * replacementCp / (end - start));
                }
                output.append(replacement);
                outputCp += replacementCp;
                start = end;
            }
            return then(output.toString(), boundaries);
        }
    }

    private static final class Common {
        static final Trie NORMALIZATION = readGroup(0, "CJK_Compatibility_Ideographs");
    }

    private static final class Simplified {
        static final Trie CONVERSION = readGroup(0, "TSPhrases", "TSCharacters");
    }

    private static final class Traditional {
        // The phrase terminals also form the segmentation trie, without duplicating its storage.
        static final Trie CONVERSION = readGroup(2,
                "STPhrases", "STPhrases_GeneratedFromRegionalPhrases", "STCharacters");
        static final Trie VARIANTS = readGroup(0, "TWVariantsPhrases", "TWVariants");
    }

    private static Trie readGroup(int segmentationDictionaries, String... dictionaries) {
        TrieBuilder builder = new TrieBuilder();
        // OpenCC loads groups in reverse; the first listed dictionary wins duplicate keys.
        for (int i = dictionaries.length - 1; i >= 0; i--) {
            String path = "/opencc/" + dictionaries[i] + ".txt";
            try (InputStream stream = ChineseCharacterConverter.class.getResourceAsStream(path)) {
                if (stream == null) throw new IOException("Missing bundled dictionary " + path);
                builder.read(new InputStreamReader(stream, StandardCharsets.UTF_8), i < segmentationDictionaries);
            } catch (IOException error) {
                throw new IllegalStateException("Cannot load Chinese character dictionary", error);
            }
        }
        return builder.build();
    }

    /** Compact immutable trie. Builder maps are discarded after loading a dictionary group. */
    static final class Trie {
        private static final int ROOT_BMP_START = 0x3400;
        private static final int ROOT_BMP_END = 0xA000;
        private final int[] firstEdge, edgeCounts, edgeCodePoints, edgeTargets;
        private final String[] values;
        private final boolean[] segmentationTerminals;
        /** O(1) root transition table for BMP Han code points (0x3400..0x9FFF); 0 = absent. */
        private final int[] rootBmp;

        Trie(int[] firstEdge, int[] edgeCounts, int[] edgeCodePoints, int[] edgeTargets,
                String[] values, boolean[] segmentationTerminals) {
            this.firstEdge = firstEdge;
            this.edgeCounts = edgeCounts;
            this.edgeCodePoints = edgeCodePoints;
            this.edgeTargets = edgeTargets;
            this.values = values;
            this.segmentationTerminals = segmentationTerminals;
            int[] bmp = null;
            if (edgeCounts.length > 0 && edgeCounts[0] > 64) {
                bmp = new int[ROOT_BMP_END - ROOT_BMP_START];
                int f = firstEdge[0];
                int end = f + edgeCounts[0];
                for (int e = f; e < end; e++) {
                    int cp = edgeCodePoints[e];
                    if (cp >= ROOT_BMP_START && cp < ROOT_BMP_END) {
                        bmp[cp - ROOT_BMP_START] = edgeTargets[e];
                    }
                }
            }
            this.rootBmp = bmp;
        }

        private int stepRoot(int cp) {
            if (rootBmp != null && cp >= ROOT_BMP_START && cp < ROOT_BMP_END) {
                int target = rootBmp[cp - ROOT_BMP_START];
                return target == 0 ? -1 : target;
            }
            return stepChild(0, cp);
        }

        private int stepChild(int node, int cp) {
            int count = edgeCounts[node];
            if (count == 0) return -1;
            int start = firstEdge[node];
            if (count <= 8) {
                int end = start + count;
                for (int i = start; i < end; i++) {
                    int k = edgeCodePoints[i];
                    if (k == cp) return edgeTargets[i];
                    if (k > cp) return -1;
                }
                return -1;
            }
            int edge = Arrays.binarySearch(edgeCodePoints, start, start + count, cp);
            return edge < 0 ? -1 : edgeTargets[edge];
        }

        String valueOf(int node) {
            return values[node];
        }

        String singleValue(int cp) {
            int node = stepRoot(cp);
            return node < 0 ? null : values[node];
        }

        boolean changesAny(int[] input) {
            for (int start = 0; start < input.length; ) {
                int node = stepRoot(input[start]);
                int matchedEnd = -1;
                String value = null;
                if (node >= 0) {
                    if (values[node] != null) {
                        matchedEnd = start + 1;
                        value = values[node];
                    }
                    for (int i = start + 1; i < input.length; i++) {
                        node = stepChild(node, input[i]);
                        if (node < 0) break;
                        if (values[node] != null) {
                            matchedEnd = i + 1;
                            value = values[node];
                        }
                    }
                }
                if (matchedEnd > start) {
                    if (!matchesSlice(value, input, start, matchedEnd)) return true;
                    start = matchedEnd;
                } else {
                    start = unmatchedEnd(input, start, input.length);
                }
            }
            return false;
        }

        long matchPacked(int[] input, int start, int limit, boolean segmentationOnly) {
            int node = stepRoot(input[start]);
            if (node < 0) return -1L;
            int matchedEnd = -1;
            int matchedNode = -1;
            if (values[node] != null && (!segmentationOnly || segmentationTerminals[node])) {
                matchedEnd = start + 1;
                matchedNode = node;
            }
            for (int i = start + 1; i < limit; i++) {
                node = stepChild(node, input[i]);
                if (node < 0) break;
                if (values[node] != null && (!segmentationOnly || segmentationTerminals[node])) {
                    matchedEnd = i + 1;
                    matchedNode = node;
                }
            }
            return matchedEnd < 0 ? -1L : (((long) matchedEnd) << 32) | (matchedNode & 0xFFFFFFFFL);
        }

        int matchEnd(int[] input, int start, int limit, boolean segmentationOnly) {
            int node = stepRoot(input[start]);
            if (node < 0) return -1;
            int matchedEnd = -1;
            if (values[node] != null && (!segmentationOnly || segmentationTerminals[node])) {
                matchedEnd = start + 1;
            }
            for (int i = start + 1; i < limit; i++) {
                node = stepChild(node, input[i]);
                if (node < 0) break;
                if (values[node] != null && (!segmentationOnly || segmentationTerminals[node])) {
                    matchedEnd = i + 1;
                }
            }
            return matchedEnd;
        }

        Match match(int[] input, int start, int limit, boolean segmentationOnly) {
            long packed = matchPacked(input, start, limit, segmentationOnly);
            return packed < 0L ? null : new Match((int) (packed >>> 32), values[(int) packed]);
        }
    }

    static final class TrieBuilder {
        private final ArrayList<Node> nodes = new ArrayList<>();
        TrieBuilder() { nodes.add(new Node(0)); }

        void read(Reader reader, boolean segmentation) throws IOException {
            BufferedReader lines = new BufferedReader(reader);
            for (String line; (line = lines.readLine()) != null;) {
                if (line.isEmpty() || line.charAt(0) == '#') continue;
                int tab = line.indexOf('\t');
                if (tab <= 0 || line.indexOf('\t', tab + 1) >= 0) {
                    throw new IOException("Invalid Chinese character dictionary entry");
                }
                Node node = nodes.get(0);
                for (int cp : codePoints(line.substring(0, tab))) {
                    if (node.children == null) node.children = new HashMap<>();
                    Node child = node.children.get(cp);
                    if (child == null) {
                        child = new Node(nodes.size());
                        nodes.add(child);
                        node.children.put(cp, child);
                    }
                    node = child;
                }
                node.value = line.substring(tab + 1);
                node.segmentation |= segmentation;
            }
        }

        Trie build() {
            int count = nodes.size();
            int[] first = new int[count], sizes = new int[count];
            int[] points = new int[count - 1], targets = new int[count - 1];
            String[] values = new String[count];
            boolean[] segmentation = new boolean[count];
            int edge = 0;
            for (Node node : nodes) {
                first[node.id] = edge;
                values[node.id] = node.value;
                segmentation[node.id] = node.segmentation;
                if (node.children == null) continue;
                int[] keys = new int[node.children.size()];
                int keyIndex = 0;
                for (int key : node.children.keySet()) keys[keyIndex++] = key;
                Arrays.sort(keys);
                sizes[node.id] = keys.length;
                for (int key : keys) {
                    points[edge] = key;
                    targets[edge++] = node.children.get(key).id;
                }
            }
            return new Trie(first, sizes, points, targets, values, segmentation);
        }
    }

    private static final class Node {
        final int id;
        Map<Integer, Node> children;
        String value;
        boolean segmentation;
        Node(int id) { this.id = id; }
    }

    private static final class Match {
        final int end;
        final String value;
        Match(int end, String value) { this.end = end; this.value = value; }
    }

    private static int[] codePoints(String text) {
        int[] points = new int[text.codePointCount(0, text.length())];
        for (int cp = 0, offset = 0; cp < points.length; cp++) {
            points[cp] = text.codePointAt(offset);
            offset += Character.charCount(points[cp]);
        }
        return points;
    }

    private static int[] utf16Offsets(String text) {
        int[] offsets = new int[text.codePointCount(0, text.length()) + 1];
        for (int cp = 0, offset = 0; cp < offsets.length - 1; cp++) {
            offsets[cp] = offset;
            offset += Character.charCount(text.codePointAt(offset));
            offsets[cp + 1] = offset;
        }
        return offsets;
    }

    private static int unmatchedEnd(int[] input, int start, int limit) {
        int idsEnd = ideographicDescriptionEnd(input, start, limit);
        return idsEnd > start ? idsEnd : start + 1;
    }

    private static int ideographicDescriptionEnd(int[] input, int start, int limit) {
        int cp = input[start];
        int arity = cp >= 0x2ff0 && cp <= 0x2ff1 ? 2
                : cp >= 0x2ff2 && cp <= 0x2ff3 ? 3
                : cp >= 0x2ff4 && cp <= 0x2fff ? 2 : 0;
        if (arity == 0) return 0;
        int end = start + 1;
        for (int child = 0; child < arity; child++) {
            if (end >= limit) return 0;
            int childEnd = ideographicDescriptionEnd(input, end, limit);
            end = childEnd > end ? childEnd : end + 1;
        }
        return end;
    }
}
