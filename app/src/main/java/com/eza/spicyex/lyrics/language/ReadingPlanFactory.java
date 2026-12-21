package com.eza.spicyex.lyrics.language;

import com.eza.spicyex.lyrics.reading.JapaneseReading;

import com.eza.spicyex.lyrics.reading.CodePointRanges;
import com.eza.spicyex.lyrics.reading.DefaultCanonicalLineBuilder;
import com.eza.spicyex.lyrics.reading.DefaultRenderPlanBuilder;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.eza.spicyex.settings.values.KoreanDisplayMode;
import com.eza.spicyex.lyrics.LyricsLine;
import com.eza.spicyex.lyrics.SyllableSegment;
import com.eza.spicyex.lyrics.language.SpicyJapaneseChineseProcessor;
import com.eza.spicyex.lyrics.SpicyTextDetection;
import com.eza.spicyex.lyrics.reading.ReadingModels.CanonicalLine;
import com.eza.spicyex.lyrics.reading.ReadingModels.CanonicalSpanMapping;
import com.eza.spicyex.lyrics.reading.ReadingModels.ParagraphProvenance;
import com.eza.spicyex.lyrics.reading.ReadingModels.ParsedLine;
import com.eza.spicyex.lyrics.reading.ReadingModels.ReadingAnnotation;
import com.eza.spicyex.lyrics.reading.ReadingModels.ReadingProvenance;
import com.eza.spicyex.lyrics.reading.ReadingModels.ReadingUnit;
import com.eza.spicyex.lyrics.reading.ReadingModels.ReadingUnitKind;
import com.eza.spicyex.lyrics.reading.ReadingModels.RenderPlan;
import com.eza.spicyex.lyrics.reading.ReadingModels.SourceSpan;
import com.eza.spicyex.lyrics.reading.ReadingModels.TextRange;
import com.eza.spicyex.lyrics.reading.ReadingModels.TimedReadingUnit;

public final class ReadingPlanFactory {
    /**
     * Exact NFD-stripped single ASCII Latin base letter for precomposed Latin characters
     * (covering all Vietnamese eza式 & accented Pinyin vowels), computed once from {@link Normalizer}.
     */
    private static final char[] LATIN_BASE_00C0 = buildLatinBaseTable(0x00C0, 0x0200);
    private static final char[] LATIN_BASE_1EA0 = buildLatinBaseTable(0x1EA0, 0x1F00);

    private static char[] buildLatinBaseTable(int start, int end) {
        char[] table = new char[end - start];
        for (int cp = start; cp < end; cp++) {
            String nfd = Normalizer.normalize(String.valueOf((char) cp), Normalizer.Form.NFD);
            if (nfd.isEmpty()) continue;
            char base = nfd.charAt(0);
            if (!((base >= 'A' && base <= 'Z') || (base >= 'a' && base <= 'z'))) continue;
            boolean restAllMarks = true;
            for (int i = 1; i < nfd.length(); i++) {
                int type = Character.getType(nfd.charAt(i));
                if (type != Character.NON_SPACING_MARK
                        && type != Character.COMBINING_SPACING_MARK
                        && type != Character.ENCLOSING_MARK) {
                    restAllMarks = false;
                    break;
                }
            }
            if (restAllMarks) table[cp - start] = base;
        }
        return table;
    }

    private static char fastLatinBase(char c) {
        if (c >= 0x00C0 && c < 0x0200) return LATIN_BASE_00C0[c - 0x00C0];
        if (c >= 0x1EA0 && c < 0x1F00) return LATIN_BASE_1EA0[c - 0x1EA0];
        return 0;
    }

    private ReadingPlanFactory() {}

    /** Whole-line phonetic resolution precedes projection onto provider timing spans. */
    public static RenderPlan zhuyin(LyricsLine line,
            List<com.eza.spicyex.lyrics.language.ZhuyinResolver.Part> parts) {
        String display = com.eza.spicyex.lyrics.language.ZhuyinResolver.join(parts);
        if (display.equals(line.text)) return null;
        if (line.syllables == null || line.syllables.isEmpty()) return lineFallback(line, display, "local");
        List<SourceSpan> spans = new ArrayList<>();
        for (int index = 0; index < line.syllables.size(); index++) {
            SyllableSegment seg = line.syllables.get(index);
            if (seg == null) return lineFallback(line, display, "local");
            spans.add(new SourceSpan(spanId(seg, index), seg.sourceText, seg.text, seg.startMs, seg.endMs,
                    seg.providerPartOfWord, null));
        }
        ParsedLine parsed = new ParsedLine("line-" + line.startMs + "-" + line.endMs, line.text, spans,
                null, ParagraphProvenance.UNAVAILABLE, Collections.emptyMap());
        CanonicalLine canonical = new DefaultCanonicalLineBuilder().build(parsed);
        // Provider normalization must not silently turn original UTF-16 ranges into different coordinates.
        if (!canonical.text.equals(line.text)) return lineFallback(line, display, "local");
        int count = canonical.spanMappings.size();
        int[] groups = new int[count];
        for (int i = 0; i < count; i++) groups[i] = i;
        int[] owners = new int[parts.size()];
        for (int p = 0; p < parts.size(); p++) {
            com.eza.spicyex.lyrics.language.ZhuyinResolver.Part part = parts.get(p);
            int start = line.text.codePointCount(0, part.start);
            int end = line.text.codePointCount(0, part.end);
            int first = -1, last = -1;
            for (int i = 0; i < count; i++) {
                TextRange range = canonical.spanMappings.get(i).canonicalRange;
                if (range.startCp < end && range.endCp > start) {
                    if (first < 0) first = i;
                    last = i;
                }
            }
            if (first < 0) first = p > 0 ? owners[p - 1] : 0;
            owners[p] = first;
            // A resolved syllable crossing chunks has one display owner and shared timing identity.
            if (last > first) {
                int group = groups[first];
                for (int i = first; i <= last; i++) {
                    int old = groups[i];
                    for (int j = 0; j < count; j++) if (groups[j] == old) groups[j] = group;
                }
            }
        }
        StringBuilder[] output = new StringBuilder[count];
        for (int i = 0; i < count; i++) output[i] = new StringBuilder();
        for (int p = 0; p < parts.size(); p++) output[groups[owners[p]]].append(parts.get(p).text);
        List<ReadingUnit> units = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            CanonicalSpanMapping mapping = canonical.spanMappings.get(i);
            units.add(new ReadingUnit(mapping.canonicalRange, output[i].toString(),
                    ReadingUnitKind.TRANSFORMED, "zhuyin-" + groups[i], Collections.singletonList(mapping.spanId)));
        }
        RenderPlan plan = new DefaultRenderPlanBuilder().build(parsed, canonical, Collections.singletonList(
                new ReadingAnnotation("Zhuyin", "mandarin", ReadingProvenance.LOCAL, units)));
        return validAuthoritativePlan(plan, display) ? plan : lineFallback(line, display, "local");
    }

    public static RenderPlan korean(LyricsLine line, KoreanDisplayMode mode) {
        if (line == null || mode == KoreanDisplayMode.OFF) return null;
        String lineId = "line-" + line.startMs + "-" + line.endMs;
        int sylCount = line.syllables == null ? 0 : line.syllables.size();
        CanonicalLine canonical = tryBuildCanonicalFastFromSegments(lineId, line.text, line.syllables, false, true);
        if (canonical == null) {
            List<SourceSpan> spans = new ArrayList<>(Math.max(1, sylCount));
            if (sylCount > 0) {
                for (int index = 0; index < sylCount; index++) {
                    SyllableSegment seg = line.syllables.get(index);
                    if (seg == null) continue;
                    spans.add(new SourceSpan(spanId(seg, index), seg.sourceText, seg.text, seg.startMs, seg.endMs,
                            seg.providerPartOfWord, null));
                }
            } else {
                spans.add(new SourceSpan("0", line.text, line.text, line.startMs, line.endMs, false, null));
            }
            ParsedLine parsed = new ParsedLine(lineId, line.text, spans, null,
                    ParagraphProvenance.UNAVAILABLE, Collections.emptyMap());
            canonical = new DefaultCanonicalLineBuilder().build(parsed);
        }
        List<ReadingUnit> units = buildKoreanUnitsFast(canonical, mode);
        return buildValidatedPlan(lineId, canonical.spanMappings, units, null);
    }

    private static List<ReadingUnit> buildKoreanUnitsFast(CanonicalLine canonical, KoreanDisplayMode mode) {
        KoreanDisplayMode effective = mode == null ? KoreanDisplayMode.RR_STANDARD : mode;
        SpicyRomanizer.KoreanRomanizeResult result = SpicyRomanizer.romanizeKoreanForDisplay(canonical.text, effective);
        List<String> aligned = KoreanReadingProcessor.alignPieces(result.syllablePieces, result.display);
        int alignedSize = aligned.size();

        int mappingCount = canonical.spanMappings.size();
        List<ReadingUnit> units = new ArrayList<>(mappingCount);
        String cText = canonical.text;
        int cLen = cText.length();
        // Incremental UTF-16 & word-group cursor avoids O(N^2) prefix slicing per span.
        int scanCp = 0;
        int scanUtf16 = 0;
        int group = 0;
        boolean inWord = false;
        StringBuilder unitBuf = new StringBuilder(32);

        for (int index = 0; index < mappingCount; index++) {
            CanonicalSpanMapping mapping = canonical.spanMappings.get(index);
            int startCp = mapping.canonicalRange.startCp;
            int endCp = mapping.canonicalRange.endCp;
            int previousEnd = index > 0 ? canonical.spanMappings.get(index - 1).canonicalRange.endCp : 0;

            String unitText;
            int limit = Math.min(endCp, alignedSize);
            if (limit - previousEnd == 1) {
                unitText = aligned.get(previousEnd);
            } else if (limit <= previousEnd) {
                unitText = "";
            } else {
                unitBuf.setLength(0);
                for (int cp = previousEnd; cp < limit; cp++) unitBuf.append(aligned.get(cp));
                unitText = unitBuf.toString();
            }

            if (startCp < scanCp) {
                scanCp = 0;
                scanUtf16 = 0;
                group = 0;
                inWord = false;
            }
            while (scanCp < startCp && scanUtf16 < cLen) {
                int cp = cText.codePointAt(scanUtf16);
                if (Character.isWhitespace(cp)) {
                    if (inWord) group++;
                    inWord = false;
                } else {
                    inWord = true;
                }
                scanUtf16 += Character.charCount(cp);
                scanCp++;
            }
            int startUtf16 = scanUtf16;
            int endUtf16 = startUtf16;
            int spanCps = endCp - startCp;
            for (int k = 0; k < spanCps && endUtf16 < cLen; k++) {
                endUtf16 += Character.charCount(cText.codePointAt(endUtf16));
            }
            units.add(new ReadingUnit(mapping.canonicalRange, unitText,
                    koreanUnitKind(cText, startUtf16, endUtf16),
                    "group-" + group,
                    Collections.singletonList(mapping.spanId)));
        }
        return units;
    }

    private static ReadingUnitKind koreanUnitKind(String text, int start, int end) {
        boolean hasHangul = false;
        boolean punctuationOnly = end > start;
        for (int i = start; i < end; ) {
            char c = text.charAt(i);
            if (c >= 0xAC00 && c <= 0xD7A3) {
                hasHangul = true;
                punctuationOnly = false;
                i++;
                continue;
            }
            int cp = text.codePointAt(i);
            if (Character.UnicodeScript.of(cp) == Character.UnicodeScript.HANGUL) hasHangul = true;
            if (punctuationOnly) {
                int type = Character.getType(cp);
                boolean punctuation = (type >= Character.CONNECTOR_PUNCTUATION && type <= Character.OTHER_PUNCTUATION)
                        || (type >= Character.MATH_SYMBOL && type <= Character.OTHER_SYMBOL);
                punctuationOnly = punctuation;
            }
            i += Character.charCount(cp);
        }
        if (hasHangul) return ReadingUnitKind.TRANSFORMED;
        return punctuationOnly ? ReadingUnitKind.PUNCTUATION : ReadingUnitKind.PASSTHROUGH;
    }

    /** Rebinds a cached intra-song {@link RenderPlan} template to another repeated line's ID. */
    static RenderPlan rebindLineId(RenderPlan template, LyricsLine line) {
        if (template == null || line == null) return template;
        return new RenderPlan("line-" + line.startMs + "-" + line.endMs,
                template.sourceUnits, template.readingUnits, template.timedReadingUnits,
                template.joinedDisplayText, template.translation);
    }

    public static RenderPlan japanese(LyricsLine line, JapaneseReading reading) {
        if (line == null || reading == null || reading.romaji == null || reading.romaji.isEmpty()) return null;
        String lineId = "line-" + line.startMs + "-" + line.endMs;
        List<SyllableSegment> sourceSegments = line.syllables == null || line.syllables.isEmpty()
                ? Collections.singletonList(singleSegment(line)) : line.syllables;
        List<String> texts = new ArrayList<>(sourceSegments.size());
        for (int index = 0, n = sourceSegments.size(); index < n; index++) {
            SyllableSegment seg = sourceSegments.get(index);
            texts.add(seg == null || seg.text == null ? "" : seg.text.trim());
        }
        CanonicalLine canonical = tryBuildCanonicalFastFromSegments(lineId, line.text, sourceSegments, true, false);
        if (canonical == null) {
            List<SourceSpan> spans = new ArrayList<>(sourceSegments.size());
            for (int index = 0, n = sourceSegments.size(); index < n; index++) {
                SyllableSegment seg = sourceSegments.get(index);
                String text = texts.get(index);
                spans.add(new SourceSpan(spanId(seg, index), seg == null ? text : seg.sourceText, text,
                        seg == null ? line.startMs : seg.startMs,
                        seg == null ? line.endMs : seg.endMs,
                        seg == null ? null : seg.providerPartOfWord, null));
            }
            ParsedLine parsed = new ParsedLine(lineId, line.text, spans, null,
                    ParagraphProvenance.UNAVAILABLE, Collections.emptyMap());
            canonical = new DefaultCanonicalLineBuilder().build(parsed);
        }
        // Finalized-analysis reuse: the reading already carries its analysis groups,
        // so timing projection must not tokenize the line a second time.
        List<String> parts = SpicyJapaneseChineseProcessor.romanizeJapaneseSyllables(reading, texts);
        for (int index = 0; index < parts.size(); index++) {
            if ((parts.get(index) == null || parts.get(index).isEmpty())
                    && containsLatin(texts.get(index))
                    && !ownedByEarlierReadingGroup(reading, texts, index)) {
                parts.set(index, texts.get(index));
            }
        }
        parts = align(parts, reading.romaji);
        if (parts == null) return lineFallback(line, reading.romaji, "local");
        int mappingCount = canonical.spanMappings.size();
        List<ReadingUnit> units = new ArrayList<>(mappingCount);
        int group = 0;
        for (int index = 0; index < mappingCount; index++) {
            if (index > 0 && parts.get(index) != null && !parts.get(index).isEmpty()) group++;
            String source = texts.get(index);
            CanonicalSpanMapping mapping = canonical.spanMappings.get(index);
            units.add(new ReadingUnit(mapping.canonicalRange, parts.get(index),
                    SpicyTextDetection.itemJapaneseTest(source) ? ReadingUnitKind.TRANSFORMED : ReadingUnitKind.PASSTHROUGH,
                    "jp-" + group, Collections.singletonList(mapping.spanId)));
        }
        RenderPlan plan = buildValidatedPlan(lineId, canonical.spanMappings, units, reading.romaji);
        return plan != null ? plan : lineFallback(line, reading.romaji, "local");
    }

    private static SyllableSegment singleSegment(LyricsLine line) {
        SyllableSegment seg = new SyllableSegment();
        seg.spanId = "line";
        seg.text = line.text;
        seg.startMs = line.startMs;
        seg.endMs = line.endMs;
        return seg;
    }

    /** A full-line group can own several provider chunks (A + dore -> Adore). Keep later chunks
     * blank instead of restoring them as duplicate Latin passthrough. */
    private static boolean ownedByEarlierReadingGroup(
            JapaneseReading reading,
            List<String> texts,
            int targetIndex
    ) {
        if (reading == null || reading.groups == null || reading.groups.isEmpty()
                || targetIndex < 0 || targetIndex >= texts.size()) return false;
        String source = Normalizer.normalize(
                reading.sourceText == null ? "" : reading.sourceText, Normalizer.Form.NFKC);
        int cursor = 0;
        for (int index = 0; index <= targetIndex; index++) {
            while (cursor < source.length() && Character.isWhitespace(source.codePointAt(cursor))) {
                cursor += Character.charCount(source.codePointAt(cursor));
            }
            String text = Normalizer.normalize(texts.get(index) == null ? "" : texts.get(index),
                    Normalizer.Form.NFKC);
            int start = cursor;
            int end = Math.min(source.length(), start + text.length());
            cursor = end;
            if (index != targetIndex) continue;
            for (JapaneseReading.ReadingGroup group : reading.groups) {
                if (group != null && group.start < start && group.end > start) return true;
            }
        }
        return false;
    }

    private static boolean containsLatin(String text) {
        if (text == null || text.isEmpty()) return false;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            if ((cp >= 'A' && cp <= 'Z') || (cp >= 'a' && cp <= 'z')
                    || (cp >= 0x80 && Character.UnicodeScript.of(cp) == Character.UnicodeScript.LATIN)) {
                return true;
            }
            i += Character.charCount(cp);
        }
        return false;
    }

    private static List<String> align(List<String> input, String display) {
        int inputSize = input.size();
        int[] chunkShapeLengths = new int[inputSize];
        StringBuilder inputShape = new StringBuilder(display.length());
        for (int i = 0; i < inputSize; i++) {
            chunkShapeLengths[i] = appendAlignmentShape(input.get(i), inputShape);
        }
        StringBuilder displayShapeBuf = new StringBuilder(display.length());
        int displayShapeLen = appendAlignmentShape(display, displayShapeBuf);
        if (sameContent(inputShape, displayShapeBuf)) {
            int[] shapeEndUtf16 = buildShapeEndOffsets(display, displayShapeLen);
            List<String> exact = new ArrayList<>(inputSize);
            int displayCursor = 0;
            int shapeCursor = 0;
            for (int i = 0; i < inputSize; i++) {
                int chunkShapeLength = chunkShapeLengths[i];
                if (chunkShapeLength == 0) {
                    exact.add("");
                    continue;
                }
                shapeCursor += chunkShapeLength;
                if (shapeCursor <= 0 || shapeCursor > displayShapeLen) return null;
                int displayEnd = shapeEndUtf16[shapeCursor];
                if (displayEnd <= 0 || displayEnd < displayCursor) return null;
                exact.add(display.substring(displayCursor, displayEnd));
                displayCursor = displayEnd;
            }
            if (displayCursor < display.length()) {
                for (int index = exact.size() - 1; index >= 0; index--) {
                    if (!exact.get(index).isEmpty()) {
                        exact.set(index, exact.get(index) + display.substring(displayCursor));
                        break;
                    }
                }
            }
            return joinedEquals(exact, display) ? exact : null;
        }
        List<String> out = new ArrayList<>(input);
        int cursor = 0;
        for (int index = 0; index < out.size(); index++) {
            String text = out.get(index) == null ? "" : out.get(index);
            if (text.isEmpty()) continue;
            int found = display.indexOf(text, cursor);
            if (found < 0) return null;
            out.set(index, found == cursor ? text : display.substring(cursor, found) + text);
            cursor = found + text.length();
        }
        boolean any = false;
        for (String value : out) any |= value != null && !value.isEmpty();
        if (!any && !out.isEmpty()) out.set(0, display);
        else if (cursor < display.length()) {
            for (int index = out.size() - 1; index >= 0; index--) {
                if (out.get(index) != null && !out.get(index).isEmpty()) {
                    out.set(index, out.get(index) + display.substring(cursor));
                    break;
                }
            }
        }
        return joinedEquals(out, display) ? out : null;
    }

    /**
     * Single linear pass mapping each alignment-shape code point count to the first UTF-16 end
     * index in {@code display} where {@code alignmentShape(display.substring(0, end))} reaches it.
     */
    private static int[] buildShapeEndOffsets(String display, int displayShapeLen) {
        int[] ends = new int[displayShapeLen + 1];
        int seen = 0;
        boolean previousBaseWasLatin = false;
        int len = display.length();
        for (int index = 0; index < len; ) {
            char ch = display.charAt(index);
            if (ch < 0x80) {
                int next = index + 1;
                if (Character.isWhitespace(ch)) {
                    previousBaseWasLatin = false;
                } else {
                    seen++;
                    previousBaseWasLatin = (ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z');
                    if (seen <= displayShapeLen && ends[seen] == 0) ends[seen] = next;
                }
                index = next;
                continue;
            }
            char fastBase = fastLatinBase(ch);
            if (fastBase != 0) {
                int next = index + 1;
                seen++;
                previousBaseWasLatin = true;
                if (seen <= displayShapeLen && ends[seen] == 0) ends[seen] = next;
                index = next;
                continue;
            }
            int cp = display.codePointAt(index);
            int next = index + Character.charCount(cp);
            String nfd = Normalizer.normalize(display.substring(index, next), Normalizer.Form.NFD);
            for (int j = 0; j < nfd.length(); ) {
                int dcp = nfd.codePointAt(j);
                int type = Character.getType(dcp);
                boolean mark = type == Character.NON_SPACING_MARK
                        || type == Character.COMBINING_SPACING_MARK
                        || type == Character.ENCLOSING_MARK;
                if (mark) {
                    if (!previousBaseWasLatin) seen++;
                } else if (Character.isWhitespace(dcp)) {
                    previousBaseWasLatin = false;
                } else {
                    seen++;
                    previousBaseWasLatin = Character.UnicodeScript.of(dcp) == Character.UnicodeScript.LATIN;
                }
                j += Character.charCount(dcp);
            }
            if (seen <= displayShapeLen && ends[seen] == 0) ends[seen] = next;
            index = next;
        }
        return ends;
    }

    /**
     * Appends the alignment shape of {@code value} to {@code out} and returns the number of code
     * points appended. Fast-paths pure ASCII and precomposed Latin vowels without invoking {@link Normalizer}.
     */
    private static int appendAlignmentShape(String value, StringBuilder out) {
        if (value == null || value.isEmpty()) return 0;
        int len = value.length();
        boolean fastPath = true;
        for (int i = 0; i < len; i++) {
            char c = value.charAt(i);
            if (c >= 0x80 && fastLatinBase(c) == 0) {
                fastPath = false;
                break;
            }
        }
        if (fastPath) {
            int added = 0;
            for (int i = 0; i < len; i++) {
                char c = value.charAt(i);
                if (c < 0x80) {
                    if (!Character.isWhitespace(c)) {
                        out.append(c);
                        added++;
                    }
                } else {
                    out.append(fastLatinBase(c));
                    added++;
                }
            }
            return added;
        }
        String normalized = Normalizer.normalize(value, Normalizer.Form.NFD);
        int added = 0;
        boolean previousBaseWasLatin = false;
        for (int index = 0; index < normalized.length(); ) {
            int cp = normalized.codePointAt(index);
            int type = Character.getType(cp);
            boolean mark = type == Character.NON_SPACING_MARK
                    || type == Character.COMBINING_SPACING_MARK
                    || type == Character.ENCLOSING_MARK;
            if (mark) {
                // Tone marks may differ between whole-phrase and isolated pinyin. Thai, Indic,
                // and other script marks carry letters' meaning and must remain part of shape.
                if (!previousBaseWasLatin) {
                    out.appendCodePoint(cp);
                    added++;
                }
            } else if (Character.isWhitespace(cp)) {
                previousBaseWasLatin = false;
            } else {
                out.appendCodePoint(cp);
                added++;
                previousBaseWasLatin = Character.UnicodeScript.of(cp) == Character.UnicodeScript.LATIN;
            }
            index += Character.charCount(cp);
        }
        return added;
    }

    private static boolean sameContent(StringBuilder a, StringBuilder b) {
        int len = a.length();
        if (len != b.length()) return false;
        for (int i = 0; i < len; i++) {
            if (a.charAt(i) != b.charAt(i)) return false;
        }
        return true;
    }

    private static boolean joinedEquals(List<String> values, String expected) {
        int pos = 0;
        int expectedLen = expected.length();
        for (int i = 0, n = values.size(); i < n; i++) {
            String value = values.get(i);
            if (value == null || value.isEmpty()) continue;
            int vLen = value.length();
            if (pos + vLen > expectedLen || !expected.regionMatches(pos, value, 0, vLen)) return false;
            pos += vLen;
        }
        return pos == expectedLen;
    }

    private static boolean validAuthoritativePlan(RenderPlan plan, String display) {
        return plan != null
                && DefaultRenderPlanBuilder.validate(plan).valid
                && (display == null ? "" : display).equals(plan.joinedDisplayText);
    }

    public static RenderPlan timedLegacy(LyricsLine line, String display, String processor) {
        if (line == null || line.syllables == null || line.syllables.isEmpty() || display == null || display.isEmpty()) return null;
        int sylCount = line.syllables.size();
        List<String> chunks = new ArrayList<>(sylCount);
        for (int i = 0; i < sylCount; i++) {
            SyllableSegment seg = line.syllables.get(i);
            String value = seg.romanizedText == null || seg.romanizedText.isEmpty() ? seg.text : seg.romanizedText;
            chunks.add(value == null ? "" : value.trim());
        }
        chunks = align(chunks, display);
        if (chunks == null) return lineFallback(line, display, "local");
        String lineId = "line-" + line.startMs + "-" + line.endMs;
        CanonicalLine canonical = tryBuildCanonicalFastFromSegments(lineId, line.text, line.syllables, false, false);
        if (canonical == null) {
            List<SourceSpan> spans = new ArrayList<>(sylCount);
            for (int index = 0; index < sylCount; index++) {
                SyllableSegment seg = line.syllables.get(index);
                spans.add(new SourceSpan(spanId(seg, index), seg.sourceText, seg.text, seg.startMs, seg.endMs,
                        seg.providerPartOfWord, null));
            }
            ParsedLine parsed = new ParsedLine(lineId, line.text, spans, null,
                    ParagraphProvenance.UNAVAILABLE, Collections.emptyMap());
            canonical = new DefaultCanonicalLineBuilder().build(parsed);
        }
        int mappingCount = canonical.spanMappings.size();
        List<ReadingUnit> units = new ArrayList<>(mappingCount);
        for (int index = 0; index < mappingCount; index++) {
            String source = line.syllables.get(index).text == null ? "" : line.syllables.get(index).text.trim();
            String chunk = chunks.get(index);
            CanonicalSpanMapping mapping = canonical.spanMappings.get(index);
            units.add(new ReadingUnit(mapping.canonicalRange, chunk,
                    chunk.trim().equals(source) ? ReadingUnitKind.PASSTHROUGH : ReadingUnitKind.TRANSFORMED,
                    "legacy-" + index, Collections.singletonList(mapping.spanId)));
        }
        RenderPlan plan = buildValidatedPlan(lineId, canonical.spanMappings, units, display);
        return plan != null ? plan : lineFallback(line, display, "local");
    }

    public static RenderPlan lineFallback(LyricsLine line, String display, String provenance) {
        if (line == null || display == null || display.isEmpty()) return null;
        String lineId = "line-" + line.startMs + "-" + line.endMs;
        String rawText = line.text == null ? "" : line.text;
        int canonicalCpLen;
        if (isFastNfkcIdentity(rawText)) {
            int s = 0, e = rawText.length();
            while (s < e && rawText.charAt(s) == ' ') s++;
            while (e > s && rawText.charAt(e - 1) == ' ') e--;
            canonicalCpLen = e - s;
        } else {
            ParsedLine parsed = new ParsedLine(lineId, line.text,
                    Collections.singletonList(new SourceSpan("line", line.text, line.text, line.startMs, line.endMs, false, null)),
                    null, ParagraphProvenance.UNAVAILABLE, Collections.emptyMap());
            CanonicalLine canonical = new DefaultCanonicalLineBuilder().build(parsed);
            canonicalCpLen = CodePointRanges.length(canonical.text);
        }
        boolean local = "local".equals(provenance);
        TextRange range = new TextRange(0, canonicalCpLen);
        CanonicalSpanMapping sourceMapping = new CanonicalSpanMapping("line", range);
        ReadingUnit unit = new ReadingUnit(range, display, ReadingUnitKind.TRANSFORMED,
                local ? "local-line-fallback" : "line-fallback", Collections.emptyList());
        return new RenderPlan(lineId, Collections.singletonList(sourceMapping),
                Collections.singletonList(unit), Collections.emptyList(), display, null);
    }

    /**
     * Direct validated {@link RenderPlan} builder matching {@link DefaultRenderPlanBuilder#build}
     * and {@link DefaultRenderPlanBuilder#validate} without redundant sorting or double string joins.
     */
    private static RenderPlan buildValidatedPlan(String lineId,
                                                 List<CanonicalSpanMapping> sourceUnits,
                                                 List<ReadingUnit> units,
                                                 String expectedDisplay) {
        int count = units.size();
        boolean sorted = true;
        for (int i = 1; i < count; i++) {
            if (units.get(i).canonicalRange.startCp < units.get(i - 1).canonicalRange.startCp) {
                sorted = false;
                break;
            }
        }
        if (!sorted) {
            units.sort(Comparator.comparingInt(unit -> unit.canonicalRange.startCp));
        }
        List<TimedReadingUnit> timed = new ArrayList<>(count);
        StringBuilder joined = new StringBuilder(expectedDisplay != null ? expectedDisplay.length() : count * 6);
        Set<String> owners = count <= 1 ? null : new HashSet<>(Math.max(16, (int) (count / 0.75f) + 1));
        for (int i = 0; i < count; i++) {
            ReadingUnit unit = units.get(i);
            joined.append(unit.text);
            List<String> refs = unit.timingRefs;
            for (int r = 0, rn = refs.size(); r < rn; r++) {
                String ref = refs.get(r);
                if (owners != null && !owners.add(ref)) return null;
                timed.add(new TimedReadingUnit(ref, unit.canonicalRange, unit.text, unit.logicalGroupId));
            }
        }
        String joinedStr = joined.toString();
        if (expectedDisplay != null && !expectedDisplay.equals(joinedStr)) return null;
        return new RenderPlan(lineId, sourceUnits, units, timed, joinedStr, null);
    }

    /**
     * NFKC-identity fast path for {@link DefaultCanonicalLineBuilder#build}, matching
     * {@link com.eza.spicyex.lyrics.reading.ProviderBoundaryResolver} bit-for-bit on BMP strings
     * with no NFKC transformations or invisible characters. Returns {@code null} to fall back.
     */
    private static CanonicalLine tryBuildCanonicalFastFromSegments(
            String lineId, String displayText, List<SyllableSegment> segments,
            boolean trimDisplayFallback, boolean allowEmptyFallback) {
        String safeDisplay = displayText == null ? "" : displayText;
        if (!isFastNfkcIdentity(safeDisplay)) return null;
        int segCount = segments == null ? 0 : segments.size();
        if (segCount == 0) {
            if (!allowEmptyFallback) return null;
            String core = trimAsciiSpace(safeDisplay);
            List<CanonicalSpanMapping> mappings = Collections.singletonList(
                    new CanonicalSpanMapping("0", new TextRange(0, core.length())));
            return new CanonicalLine(lineId, core, mappings, Collections.emptyList(), Collections.emptyList());
        }
        String[] spanIds = new String[segCount];
        String[] raws = new String[segCount];
        String[] cores = new String[segCount];
        Boolean[] partOfWords = new Boolean[segCount];
        boolean hasWordContinuation = false;
        int outCount = 0;
        for (int i = 0; i < segCount; i++) {
            SyllableSegment seg = segments.get(i);
            if (seg == null) {
                if (allowEmptyFallback) continue;
                return null;
            }
            String disp = seg.text == null ? "" : (trimDisplayFallback ? seg.text.trim() : seg.text);
            String raw = seg.sourceText == null || seg.sourceText.isEmpty() ? disp : seg.sourceText;
            if (!isFastNfkcIdentity(raw)) return null;
            spanIds[outCount] = spanId(seg, i);
            raws[outCount] = raw;
            cores[outCount] = trimAsciiSpace(raw);
            partOfWords[outCount] = seg.providerPartOfWord;
            if (Boolean.TRUE.equals(seg.providerPartOfWord)) hasWordContinuation = true;
            outCount++;
        }
        if (outCount == 0) {
            return new CanonicalLine(lineId, "", Collections.emptyList(), Collections.emptyList(), Collections.emptyList());
        }
        // Align complete line against safeDisplay (exact match to ProviderBoundaryResolver.alignCompleteLine).
        String cand = trimAsciiSpace(safeDisplay);
        boolean completeAligned = false;
        boolean completeHasWs = false;
        boolean[] sepHasSpace = null;
        if (!cand.isEmpty()) {
            int candLen = cand.length();
            int cursor = 0;
            boolean ok = true;
            if (outCount > 1) sepHasSpace = new boolean[outCount - 1];
            for (int i = 0; i < outCount; i++) {
                String core = cores[i];
                if (core.isEmpty()) { ok = false; break; }
                int found = cand.indexOf(core, cursor);
                if (found < 0 || !onlyAsciiSpace(cand, cursor, found)) { ok = false; break; }
                if (i > 0) sepHasSpace[i - 1] = found > cursor;
                cursor = found + core.length();
            }
            if (ok && onlyAsciiSpace(cand, cursor, candLen)) {
                completeAligned = true;
                completeHasWs = cand.indexOf(' ') >= 0;
            }
        }
        StringBuilder text = new StringBuilder(safeDisplay.length() + outCount);
        List<CanonicalSpanMapping> mappings = new ArrayList<>(outCount);
        for (int i = 0; i < outCount; i++) {
            String core = cores[i];
            int startCp = text.length();
            text.append(core);
            int endCp = text.length();
            mappings.add(new CanonicalSpanMapping(spanIds[i], new TextRange(startCp, endCp)));
            if (i >= outCount - 1) continue;
            if (isFastBoundary(raws[i], cores[i], partOfWords[i], raws[i + 1], cores[i + 1],
                    completeAligned, completeAligned && sepHasSpace[i], completeHasWs, hasWordContinuation)) {
                text.append(' ');
            }
        }
        return new CanonicalLine(lineId, text.toString(), mappings, Collections.emptyList(), Collections.emptyList());
    }

    private static boolean isFastBoundary(
            String curRaw, String curCore, Boolean curPartOfWord,
            String nextRaw, String nextCore,
            boolean completeAligned, boolean sepHasWs, boolean completeHasWs, boolean hasWordContinuation) {
        boolean numericPerson = ("1".equals(curCore) || "2".equals(curCore))
                && !nextCore.isEmpty() && nextCore.charAt(0) == '人';
        boolean rawEdgeWs = endsWithSpace(curRaw) || startsWithSpace(nextRaw);
        boolean providerGap = rawEdgeWs || sepHasWs;
        if (numericPerson && providerGap) return false;
        if (rawEdgeWs) return true;
        if (sepHasWs) return true;
        if (hasWordContinuation && Boolean.FALSE.equals(curPartOfWord)
                && !curCore.isEmpty() && !nextCore.isEmpty()
                && isFastJapaneseChar(curCore.charAt(curCore.length() - 1))
                && isFastJapaneseChar(nextCore.charAt(0))) {
            return true;
        }
        int scriptRel = fastScriptRelation(curCore, nextCore);
        if (scriptRel == 1) return false;
        if (scriptRel == 2) return true;
        if (completeAligned && !sepHasWs && completeHasWs) return false;
        if (curPartOfWord != null) return !curPartOfWord;
        return false;
    }

    private static int fastScriptRelation(String previous, String next) {
        if (previous.isEmpty() || next.isEmpty()) return 0;
        char prevChar = previous.charAt(previous.length() - 1);
        char nextChar = next.charAt(0);
        if (("1".equals(previous) || "2".equals(previous)) && nextChar == '人') return 1;
        if (isFastClosingPunct(nextChar) || isFastJoinPunct(nextChar)
                || isFastOpeningPunct(prevChar) || isFastJoinPunct(prevChar)) {
            return 1;
        }
        boolean prevJa = isFastJapaneseChar(prevChar);
        boolean nextJa = isFastJapaneseChar(nextChar);
        if (prevJa && nextJa) return 1;
        if ((isFastLatinOrDigit(prevChar) && nextJa) || (prevJa && isFastLatinOrDigit(nextChar))) {
            return 2;
        }
        int prevScript = fastLetterScript(prevChar);
        int nextScript = fastLetterScript(nextChar);
        if (prevScript != 0 && nextScript != 0 && prevScript != nextScript) return 2;
        return 0;
    }

    private static boolean isFastNfkcIdentity(String s) {
        for (int i = 0, len = s.length(); i < len; i++) {
            char c = s.charAt(i);
            if ((c >= 0x20 && c <= 0x7E)
                    || (c >= 0x4E00 && c <= 0x9FFF)
                    || (c >= 0x3041 && c <= 0x3096)
                    || (c >= 0x30A1 && c <= 0x30FA)
                    || c == 0x30FC
                    || (c >= 0xAC00 && c <= 0xD7A3)
                    || (c >= 0x0410 && c <= 0x044F)
                    || c == 0x3001 || c == 0x3002
                    || (c >= 0x300C && c <= 0x300F)) {
                continue;
            }
            return false;
        }
        return true;
    }

    private static String trimAsciiSpace(String s) {
        int start = 0;
        int end = s.length();
        while (start < end && s.charAt(start) == ' ') start++;
        while (end > start && s.charAt(end - 1) == ' ') end--;
        return (start == 0 && end == s.length()) ? s : s.substring(start, end);
    }

    private static boolean onlyAsciiSpace(String s, int start, int end) {
        for (int i = start; i < end; i++) {
            if (s.charAt(i) != ' ') return false;
        }
        return true;
    }

    private static boolean startsWithSpace(String s) {
        return !s.isEmpty() && s.charAt(0) == ' ';
    }

    private static boolean endsWithSpace(String s) {
        return !s.isEmpty() && s.charAt(s.length() - 1) == ' ';
    }

    private static boolean isFastJapaneseChar(char c) {
        return (c >= 0x4E00 && c <= 0x9FFF)
                || (c >= 0x3041 && c <= 0x3096)
                || (c >= 0x30A1 && c <= 0x30FA);
    }

    private static boolean isFastLatinOrDigit(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9');
    }

    private static int fastLetterScript(char c) {
        if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')) return 1;
        if (c >= 0xAC00 && c <= 0xD7A3) return 2;
        if (c >= 0x4E00 && c <= 0x9FFF) return 3;
        if (c >= 0x3041 && c <= 0x3096) return 4;
        if (c >= 0x30A1 && c <= 0x30FA) return 5;
        if (c >= 0x0410 && c <= 0x044F) return 6;
        return 0;
    }

    private static boolean isFastClosingPunct(char c) {
        return c == ',' || c == '.' || c == ';' || c == ':' || c == '!' || c == '?'
                || c == ')' || c == ']' || c == '}'
                || c == '、' || c == '。' || c == '」' || c == '』';
    }

    private static boolean isFastOpeningPunct(char c) {
        return c == '(' || c == '[' || c == '{' || c == '「' || c == '『';
    }

    private static boolean isFastJoinPunct(char c) {
        return c == '\'' || c == '-';
    }

    /** True only when a plan contains reading work, not source-script passthrough timing. */
    public static boolean hasTransformedReading(RenderPlan plan) {
        if (plan == null || plan.readingUnits == null) return false;
        for (ReadingUnit unit : plan.readingUnits) {
            if (unit != null && unit.kind == ReadingUnitKind.TRANSFORMED
                    && unit.text != null && !unit.text.trim().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private static String spanId(SyllableSegment segment, int index) {
        if (segment != null && segment.spanId != null && !segment.spanId.trim().isEmpty()) return segment.spanId;
        return String.valueOf(index);
    }
}
