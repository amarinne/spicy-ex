package com.eza.spicyex.lyrics.language;

import com.eza.spicyex.lyrics.SpicyTextDetection;
import com.eza.spicyex.lyrics.reading.JapaneseReadingPolicyModels;

import com.atilika.kuromoji.unidic.Token;
import com.atilika.kuromoji.unidic.Tokenizer;
import com.atilika.kuromoji.viterbi.ViterbiNode;

import com.eza.spicyex.lyrics.language.mandarin.MandarinEza;
import com.eza.spicyex.lyrics.language.mandarin.MandarinReadingLine;
import com.eza.spicyex.lyrics.language.mandarin.MandarinSandhi;
import com.eza.spicyex.lyrics.language.mandarin.MandarinToken;
import net.sourceforge.pinyin4j.PinyinHelper;
import net.sourceforge.pinyin4j.format.HanyuPinyinCaseType;
import net.sourceforge.pinyin4j.format.HanyuPinyinOutputFormat;
import net.sourceforge.pinyin4j.format.HanyuPinyinToneType;
import net.sourceforge.pinyin4j.format.HanyuPinyinVCharType;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.HashMap;
import com.eza.spicyex.lyrics.reading.JapaneseReading;
import com.eza.spicyex.lyrics.reading.JapaneseReading.FuriganaSegment;
import com.eza.spicyex.lyrics.reading.JapaneseReading.ReadingGroup;
import com.eza.spicyex.lyrics.reading.JapaneseReadingPolicyModels;
import static com.eza.spicyex.lyrics.LyricUtils.isBlank;
import static com.eza.spicyex.lyrics.LyricUtils.safe;

/**
 * Android dependency-backed JP/CN processing.
 *
 * JP architecture (see docs/JAPANESE_NLP_AUDIT_AND_PLAN.md):
 * - Kuromoji UniDic lattice owns segmentation, readings, and conjugation;
 *   we do not hand-write grammar rules on top of it.
 * - One reading-of-record (orthographic kana) per token drives BOTH romaji
 *   and furigana, so the two can never disagree.
 * - The lexical override layer must stay tiny and every entry must cite a
 *   reason the dictionary cannot supply the reading (see applyProductiveOverrides).
     * - Furigana resolution is dictionary/rule first. Per-kanji splits are used
     *   only when reading decomposition is unique; otherwise broad ruby wins.
     *   See docs/JAPANESE_FURIGANA_RULESET.md.
 */
public final class SpicyJapaneseChineseProcessor {
    private static final class Entry {
        AnalysisText analysisText;
        int tokenIndex;
        int analysisStart;
        int analysisEnd;
        int start;
        int end;
        String sourceText;
        String surface;
        String readingKana; // hiragana reading-of-record; null when token has no reading
        String dictionaryReadingKana;
        String dictionaryReadingSource;
        String readingReason;
        String ruleId; // stable reading-policy rule ID (fixtures/reading-policy) when a rule decided
        Integer ruleVersion;
        boolean boundaryBefore; // removed provider/authored whitespace preceded this token
        boolean hardBoundaryBefore; // explicit hard boundary; blocks phonetic/projection attachment
        String readingGroupId;
        String projectionGroupId;
        String diagnosticId;
        boolean providerMatched;
        boolean providerValidated;
        String providerReadingKana;
        final List<String> providerEvidenceIds = new ArrayList<>();
        final List<JapaneseReadingPolicyModels.ReadingDecision> decisions = new ArrayList<>();
        String romaji;
        Token token;
    }

    /** Minimal synthetic token used after a reviewed grammar-boundary correction. */
    private static final class GrammarToken extends Token {
        private final String pos1;
        private final String pos2;
        private final String lemma;
        private final String reading;

        GrammarToken(String surface, String pos1, String pos2, String lemma, String reading) {
            super(0, surface, ViterbiNode.Type.KNOWN, 0, null);
            this.pos1 = pos1;
            this.pos2 = pos2;
            this.lemma = lemma;
            this.reading = reading;
        }

        @Override public String getPartOfSpeechLevel1() { return pos1; }
        @Override public String getPartOfSpeechLevel2() { return pos2; }
        @Override public String getPartOfSpeechLevel3() { return "*"; }
        @Override public String getPartOfSpeechLevel4() { return "*"; }
        @Override public String getLemma() { return lemma; }
        @Override public String getLemmaReadingForm() { return reading; }
        @Override public String getPronunciation() { return reading; }
        @Override public String getWrittenForm() { return lemma; }
        @Override public String getWrittenBaseForm() { return lemma; }
        @Override public String getConjugationForm() { return "*"; }
        @Override public String getConjugationType() { return "*"; }
    }

    static final class JapaneseDebugToken {
        final String surface;
        final int analysisStart, analysisEnd, displayStart, displayEnd;
        final String partOfSpeech1, partOfSpeech2, pronunciation, lemma, lemmaReading;
        final String dictionaryReading, selectedReading, readingReason, ruleId, romaji, readingGroupId;
        final Integer ruleVersion;
        final boolean boundaryBefore;

        JapaneseDebugToken(Entry entry) {
            surface = entry.surface;
            analysisStart = entry.analysisStart;
            analysisEnd = entry.analysisEnd;
            displayStart = entry.start;
            displayEnd = entry.end;
            Token token = entry.token;
            partOfSpeech1 = token == null ? "" : safe(token.getPartOfSpeechLevel1());
            partOfSpeech2 = token == null ? "" : safe(token.getPartOfSpeechLevel2());
            pronunciation = token == null ? "" : safe(token.getPronunciation());
            lemma = token == null ? "" : safe(token.getLemma());
            lemmaReading = token == null ? "" : safe(token.getLemmaReadingForm());
            dictionaryReading = safe(entry.dictionaryReadingKana);
            selectedReading = safe(entry.readingKana);
            readingReason = safe(entry.readingReason);
            ruleId = safe(entry.ruleId);
            ruleVersion = entry.ruleVersion;
            boundaryBefore = entry.boundaryBefore;
            readingGroupId = safe(entry.readingGroupId);
            romaji = safe(entry.romaji);
        }
    }

    static final class JapaneseDebugSnapshot {
        final String displayText, analysisText, romaji;
        final int[] analysisToDisplayUtf16;
        final List<JapaneseDebugToken> tokens;
        final List<FuriganaSegment> furigana;
        final List<ReadingGroup> groups;
        final JapaneseReadingPolicyModels.ReadingContext readingContext;
        final List<JapaneseReadingPolicyModels.ReadingDecision> readingDecisions;
        final List<String> diagnostics;

        JapaneseDebugSnapshot(String displayText, AnalysisText analysis, List<Entry> entries,
                              String romaji, List<FuriganaSegment> furigana,
                              JapaneseReadingPolicyModels.ReadingContext readingContext,
                              List<JapaneseReadingPolicyModels.ReadingDecision> readingDecisions,
                              List<String> diagnostics) {
            this.displayText = displayText;
            this.analysisText = analysis.text;
            this.analysisToDisplayUtf16 = analysis.originalOffsets.clone();
            this.tokens = new ArrayList<>();
            for (Entry entry : entries) this.tokens.add(new JapaneseDebugToken(entry));
            this.romaji = safe(romaji);
            this.furigana = immutableCopy(furigana);
            this.groups = immutableCopy(readingGroups(entries));
            this.readingContext = readingContext;
            this.readingDecisions = immutableCopy(readingDecisions);
            this.diagnostics = immutableCopy(diagnostics);
        }
    }

    private static final class NormalizedText {
        final String rawText;
        final String text;
        final int[] rawToCanonicalUtf16;

        NormalizedText(String rawText, String text, int[] rawToCanonicalUtf16) {
            this.rawText = rawText == null ? "" : rawText;
            this.text = text == null ? "" : text;
            this.rawToCanonicalUtf16 = rawToCanonicalUtf16 == null ? new int[]{0} : rawToCanonicalUtf16;
        }

        int canonicalOffset(int rawOffset) {
            int safe = Math.max(0, Math.min(rawOffset, rawToCanonicalUtf16.length - 1));
            return rawToCanonicalUtf16[safe];
        }
    }

    private static final class AnalysisText {
        final String text;
        final int[] originalOffsets;
        /** Analysis UTF-16 offsets directly after removed whitespace (boundary evidence for rules). */
        final java.util.Set<Integer> boundaryOffsets;

        AnalysisText(String text, int[] originalOffsets) {
            this(text, originalOffsets, null);
        }

        AnalysisText(String text, int[] originalOffsets, java.util.Set<Integer> boundaryOffsets) {
            this.text = text == null ? "" : text;
            this.originalOffsets = originalOffsets == null ? new int[0] : originalOffsets;
            this.boundaryOffsets = boundaryOffsets == null ? java.util.Collections.emptySet() : boundaryOffsets;
        }

        int originalStart(int analysisStart) {
            if (originalOffsets.length == 0) return analysisStart;
            int safe = Math.max(0, Math.min(analysisStart, originalOffsets.length - 1));
            return originalOffsets[safe];
        }

        int originalEnd(int analysisEnd) {
            if (originalOffsets.length == 0) return analysisEnd;
            int safe = Math.max(0, Math.min(analysisEnd - 1, originalOffsets.length - 1));
            return originalOffsets[safe] + 1;
        }
    }

    private static final class FinalizedAnalysis {
        final String sourceText;
        final AnalysisText analysisText;
        final List<Entry> entries;
        final JapaneseReadingPolicyModels.ReadingContext readingContext;
        final List<JapaneseReadingPolicyModels.ReadingDecision> readingDecisions;
        final List<String> diagnostics;

        FinalizedAnalysis(String sourceText, AnalysisText analysisText, List<Entry> entries,
                          JapaneseReadingPolicyModels.ReadingContext readingContext,
                          List<JapaneseReadingPolicyModels.ReadingDecision> readingDecisions,
                          List<String> diagnostics) {
            this.sourceText = sourceText;
            this.analysisText = analysisText;
            this.entries = entries;
            this.readingContext = readingContext;
            this.readingDecisions = immutableCopy(readingDecisions);
            this.diagnostics = immutableCopy(diagnostics);
        }
    }

    private static final class TokenFuriganaReading {
        final String text;
        final int targetStart;
        final int targetEnd;

        TokenFuriganaReading(String text, int targetStart, int targetEnd) {
            this.text = text == null ? "" : text;
            this.targetStart = targetStart;
            this.targetEnd = targetEnd;
        }
    }

    private static final class RomajiGroup {
        final int start;
        final int end;
        final String romaji;

        RomajiGroup(int start, int end, String romaji) {
            this.start = start;
            this.end = end;
            this.romaji = romaji == null ? "" : romaji;
        }
    }

    private static final class ReadingOfRecord {
        final String kana;
        final String source;

        ReadingOfRecord(String kana, String source) {
            this.kana = kana;
            this.source = source;
        }
    }

    private static final int PINYIN_BMP_START = 0x3400;
    private static final int PINYIN_BMP_END = 0xA000;

    private static final class PinyinTrieNode {
        final int[] keys;
        final PinyinTrieNode[] children;
        final PinyinTrieNode[] rootBmp;
        final String reading;
        volatile String plainReading;
        volatile String tonedReading;

        PinyinTrieNode(int[] keys, PinyinTrieNode[] children, PinyinTrieNode[] rootBmp, String reading) {
            this.keys = keys;
            this.children = children;
            this.rootBmp = rootBmp;
            this.reading = reading;
        }

        PinyinTrieNode step(int cp) {
            if (rootBmp != null && cp >= PINYIN_BMP_START && cp < PINYIN_BMP_END) {
                return rootBmp[cp - PINYIN_BMP_START];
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
            int idx = java.util.Arrays.binarySearch(k, cp);
            return idx < 0 ? null : children[idx];
        }

        String formatted(boolean tones) {
            if (tones) {
                String cached = tonedReading;
                if (cached == null) {
                    cached = formatNumberedPinyinPhrase(reading, true);
                    tonedReading = cached;
                }
                return cached;
            }
            String cached = plainReading;
            if (cached == null) {
                cached = formatNumberedPinyinPhrase(reading, false);
                plainReading = cached;
            }
            return cached;
        }
    }

    private static final class PinyinBuilderNode {
        HashMap<Integer, PinyinBuilderNode> children;
        String reading;

        PinyinTrieNode compact(boolean isRoot) {
            if (children == null || children.isEmpty()) {
                return new PinyinTrieNode(null, null, null, reading);
            }
            int size = children.size();
            int[] keys = new int[size];
            int p = 0;
            for (Integer k : children.keySet()) keys[p++] = k;
            java.util.Arrays.sort(keys);
            PinyinTrieNode[] nodes = new PinyinTrieNode[size];
            PinyinTrieNode[] bmp = isRoot ? new PinyinTrieNode[PINYIN_BMP_END - PINYIN_BMP_START] : null;
            for (int i = 0; i < size; i++) {
                int key = keys[i];
                PinyinTrieNode child = children.get(key).compact(false);
                nodes[i] = child;
                if (bmp != null && key >= PINYIN_BMP_START && key < PINYIN_BMP_END) {
                    bmp[key - PINYIN_BMP_START] = child;
                }
            }
            return new PinyinTrieNode(keys, nodes, bmp, reading);
        }
    }

    private static final class PinyinPhraseMatch {
        final int endIndex;
        final PinyinTrieNode node;

        PinyinPhraseMatch(int endIndex, PinyinTrieNode node) {
            this.endIndex = endIndex;
            this.node = node;
        }
    }

    private static final int PINYIN_CACHE_START = 0x3400;
    private static final int PINYIN_CACHE_END = 0xA000;
    private static final String[] PINYIN_CHAR_PLAIN = new String[PINYIN_CACHE_END - PINYIN_CACHE_START];
    private static final String[] PINYIN_CHAR_TONED = new String[PINYIN_CACHE_END - PINYIN_CACHE_START];

    private static volatile PinyinTrieNode pinyinPhraseTrie;
    private static final String[] HIRA_SINGLE = new String[96];
    private static final String[][] HIRA_DIGRAPH = new String[96][8];
    private static final boolean[][] HIRA_FOREIGN_DIGRAPH = new boolean[96][8];
    private static final HanyuPinyinOutputFormat PINYIN_FORMAT = new HanyuPinyinOutputFormat();
    private static final HanyuPinyinOutputFormat PINYIN_FORMAT_NUMBERED = new HanyuPinyinOutputFormat();
    private static final HanyuPinyinOutputFormat PINYIN_FORMAT_TONED = new HanyuPinyinOutputFormat();

    static {
        initKana();
        PINYIN_FORMAT.setCaseType(HanyuPinyinCaseType.LOWERCASE);
        PINYIN_FORMAT.setToneType(HanyuPinyinToneType.WITHOUT_TONE);
        PINYIN_FORMAT.setVCharType(HanyuPinyinVCharType.WITH_V);
        PINYIN_FORMAT_NUMBERED.setCaseType(HanyuPinyinCaseType.LOWERCASE);
        PINYIN_FORMAT_NUMBERED.setToneType(HanyuPinyinToneType.WITH_TONE_NUMBER);
        PINYIN_FORMAT_NUMBERED.setVCharType(HanyuPinyinVCharType.WITH_V);
        // Tone-mark variant needs ü as a real unicode char (WITH_V is invalid with tone marks).
        PINYIN_FORMAT_TONED.setCaseType(HanyuPinyinCaseType.LOWERCASE);
        PINYIN_FORMAT_TONED.setToneType(HanyuPinyinToneType.WITH_TONE_MARK);
        PINYIN_FORMAT_TONED.setVCharType(HanyuPinyinVCharType.WITH_U_UNICODE);
    }

    private SpicyJapaneseChineseProcessor() {
    }

    private static <T> List<T> immutableCopy(List<T> values) {
        return Collections.unmodifiableList(values == null ? new ArrayList<>() : new ArrayList<>(values));
    }

    private static NormalizedText normalizeWithOffsets(String rawText) {
        String raw = safe(rawText);
        int len = raw.length();
        int[] map = new int[len + 1];
        if (Normalizer.isNormalized(raw, Normalizer.Form.NFKC)) {
            for (int i = 0; i < len; ) {
                int cp = raw.codePointAt(i);
                int next = i + Character.charCount(cp);
                map[i] = i;
                for (int j = i + 1; j < next; j++) map[j] = i;
                i = next;
            }
            map[len] = len;
            return new NormalizedText(raw, raw, map);
        }
        map[0] = 0;
        for (int i = 0; i < len; ) {
            int cp = raw.codePointAt(i);
            int next = i + Character.charCount(cp);
            int before = map[i];
            int normalizedLength = Normalizer.normalize(raw.substring(0, next), Normalizer.Form.NFKC).length();
            for (int j = i + 1; j < next; j++) map[j] = before;
            map[next] = normalizedLength;
            i = next;
        }
        return new NormalizedText(raw, Normalizer.normalize(raw, Normalizer.Form.NFKC), map);
    }

    private static List<FuriganaSegment> mapProviderFurigana(
            List<FuriganaSegment> furigana, NormalizedText normalized) {
        if (furigana == null) return null;
        ArrayList<FuriganaSegment> mapped = new ArrayList<>();
        for (FuriganaSegment segment : furigana) {
            if (segment == null) continue;
            mapped.add(new FuriganaSegment(normalized.canonicalOffset(segment.start),
                    normalized.canonicalOffset(segment.end), segment.reading));
        }
        return mapped;
    }

    public static boolean canRomanizeJapanese(String text) {
        return SpicyTextDetection.itemJapaneseTest(text);
    }

    public static boolean canRomanizeChinese(String text) {
        return SpicyTextDetection.itemChineseTest(text);
    }

    public static JapaneseReading analyzeJapaneseLine(String text, String fullSpacedRomaji) {
        return analyzeJapaneseLine(text, fullSpacedRomaji, null);
    }

    /**
     * Common analysis entry point. Every caller — including the boundary-aware overload used by
     * {@link LyricsLocalRomanizer} — runs under a resource lease, so memory trimming defers instead
     * of releasing the tokenizer or dictionaries mid-analysis.
     */
    static JapaneseReading analyzeJapaneseLine(
            String text, String fullSpacedRomaji,
            List<JapaneseReadingPolicyModels.BoundaryEvidence> explicitBoundaries) {
        JapaneseReadingEngine engine = JapaneseReadingEngine.shared();
        engine.beginUse();
        try {
            if (isBlank(text)) return null;
            NormalizedText normalized = normalizeWithOffsets(text);
            String sourceText = normalized.text;
            if (!SpicyTextDetection.itemJapaneseTest(sourceText)) return null;

            FinalizedAnalysis finalized = finalizeJapaneseAnalysis(
                    normalized.rawText, sourceText, null, explicitBoundaries);
            String romaji = buildRomaji(finalized.entries);
            if (isBlank(romaji) && !isBlank(fullSpacedRomaji)) romaji = fullSpacedRomaji;
            List<FuriganaSegment> furigana = buildFurigana(sourceText, finalized.entries);
            return new JapaneseReading(sourceText, romaji, furigana, readingGroups(finalized.entries),
                    finalized.readingContext, finalized.readingDecisions, finalized.diagnostics);
        } finally {
            engine.endUse();
        }
    }

    public static String romanizeJapaneseLine(String text) {
        JapaneseReading reading = analyzeJapaneseLine(text, null);
        if (reading == null) return text;
        return isBlank(reading.romaji) ? null : reading.romaji;
    }

    /**
     * Derive romaji from provider-supplied furigana while keeping local token
     * boundaries, particle rules, and spacing. Used when provider ruby is kept so
     * romaji cannot disagree with the displayed reading.
     */
    public static String romanizeJapaneseLineFromFurigana(String text, List<FuriganaSegment> furigana) {
        JapaneseReading reading = analyzeJapaneseLineWithProviderFurigana(text, furigana);
        return reading == null ? "" : reading.romaji;
    }

    public static JapaneseReading analyzeJapaneseLineWithProviderFurigana(String text, List<FuriganaSegment> furigana) {
        return analyzeJapaneseLineWithProviderFurigana(text, furigana, null);
    }

    /** Upgrades provider/cache payloads to the same finalized full-line analysis used locally. */
    public static JapaneseReading finalizeParsedJapaneseReading(JapaneseReading parsed) {
        return finalizeParsedJapaneseReading(parsed, parsed == null ? "" : parsed.sourceText);
    }

    /** Full-line upgrade also covers provider payloads that only contain compact romaji text. */
    public static JapaneseReading finalizeParsedJapaneseReading(JapaneseReading parsed, String fallbackSourceText) {
        if (parsed != null && !parsed.groups.isEmpty()) return parsed;
        String sourceText = parsed == null || isBlank(parsed.sourceText)
                ? safe(fallbackSourceText) : parsed.sourceText;
        // Kana is the only script proof of Japanese at parse time: Han-only text must not be
        // analyzed here, or every Chinese line enters the pipeline carrying Japanese furigana
        // that an abstaining detector can never clear. Kanji-only Japanese lines are analyzed
        // post-detection in the Sound lane, where the document vote owns the ja decision.
        if (isBlank(sourceText) || !SpicyTextDetection.hasKana(sourceText)) return parsed;
        JapaneseReading finalized = parsed == null || parsed.furigana.isEmpty()
                ? analyzeJapaneseLine(sourceText, null)
                : analyzeJapaneseLineWithProviderFurigana(sourceText, parsed.furigana);
        return finalized == null || isBlank(finalized.romaji) ? parsed : finalized;
    }

    static JapaneseReading analyzeJapaneseLineWithProviderFurigana(
            String text, List<FuriganaSegment> furigana,
            List<JapaneseReadingPolicyModels.BoundaryEvidence> explicitBoundaries) {
        JapaneseReadingEngine engine = JapaneseReadingEngine.shared();
        engine.beginUse();
        try {
            if (isBlank(text) || furigana == null || furigana.isEmpty()) return null;
            NormalizedText normalized = normalizeWithOffsets(text);
            String sourceText = normalized.text;
            if (!SpicyTextDetection.itemJapaneseTest(sourceText)) return null;

            List<FuriganaSegment> mappedFurigana = mapProviderFurigana(furigana, normalized);
            FinalizedAnalysis finalized = finalizeJapaneseAnalysis(
                    normalized.rawText, sourceText, mappedFurigana, explicitBoundaries);
            return new JapaneseReading(sourceText, buildRomaji(finalized.entries),
                    buildFurigana(sourceText, finalized.entries, mappedFurigana), readingGroups(finalized.entries),
                    finalized.readingContext, finalized.readingDecisions, finalized.diagnostics);
        } finally {
            engine.endUse();
        }
    }

    static JapaneseDebugSnapshot debugJapaneseSnapshot(String text, List<FuriganaSegment> providerFurigana) {
        return debugJapaneseSnapshot(text, providerFurigana, null);
    }

    static JapaneseDebugSnapshot debugJapaneseSnapshot(
            String text, List<FuriganaSegment> providerFurigana,
            List<JapaneseReadingPolicyModels.BoundaryEvidence> explicitBoundaries) {
        JapaneseReadingEngine engine = JapaneseReadingEngine.shared();
        engine.beginUse();
        try {
            NormalizedText normalized = normalizeWithOffsets(safe(text));
            List<FuriganaSegment> mappedFurigana = mapProviderFurigana(providerFurigana, normalized);
            FinalizedAnalysis finalized = finalizeJapaneseAnalysis(
                    normalized.rawText, normalized.text, mappedFurigana, explicitBoundaries);
            String romaji = buildRomaji(finalized.entries);
            return new JapaneseDebugSnapshot(normalized.text, finalized.analysisText, finalized.entries, romaji,
                    buildFurigana(normalized.text, finalized.entries, mappedFurigana), finalized.readingContext,
                    finalized.readingDecisions, finalized.diagnostics);
        } finally {
            engine.endUse();
        }
    }

    static JapaneseReading debugJapaneseProjectionForTest(
            String text, List<String> tokenParts,
            List<JapaneseReadingPolicyModels.BoundaryEvidence> explicitBoundaries) {
        String sourceText = Normalizer.normalize(safe(text), Normalizer.Form.NFKC);
        ArrayList<Entry> entries = new ArrayList<>();
        int offset = 0;
        for (String rawPart : tokenParts == null ? Collections.singletonList(sourceText) : tokenParts) {
            String part = Normalizer.normalize(safe(rawPart), Normalizer.Form.NFKC);
            if (part.isEmpty() || !sourceText.regionMatches(offset, part, 0, part.length())) {
                throw new IllegalArgumentException("projection token parts must exactly cover input");
            }
            Entry entry = new Entry();
            entry.tokenIndex = entries.size();
            entry.analysisStart = offset;
            entry.analysisEnd = offset + part.length();
            entry.start = entry.analysisStart;
            entry.end = entry.analysisEnd;
            entry.sourceText = sourceText;
            entry.surface = part;
            entry.readingKana = Kana.toHiragana(part);
            entry.dictionaryReadingKana = entry.readingKana;
            entry.dictionaryReadingSource = "authored-kana";
            entry.readingReason = "authored-kana";
            entry.boundaryBefore = offset == 0;
            entries.add(entry);
            offset += part.length();
        }
        if (offset != sourceText.length()) {
            throw new IllegalArgumentException("projection token parts must exactly cover input");
        }
        applyExplicitBoundaries(sourceText, entries, explicitBoundaries);
        finalizeCrossTokenKana(entries);
        for (Entry entry : entries) entry.romaji = entryRomaji(entry);
        applyRomajiSokuonProjection(entries);
        ArrayList<String> diagnostics = new ArrayList<>();
        for (Entry entry : entries) {
            if (!isBlank(entry.diagnosticId) && !diagnostics.contains(entry.diagnosticId)) {
                diagnostics.add(entry.diagnosticId);
            }
        }
        return new JapaneseReading(sourceText, buildRomaji(entries), Collections.emptyList(),
                readingGroups(entries), null, null, diagnostics);
    }

    static JapaneseDebugSnapshot debugJapaneseFallbackSnapshotForTest(String text, String diagnosticId) {
        String sourceText = Normalizer.normalize(safe(text), Normalizer.Form.NFKC);
        AnalysisText analysis = analysisTextForJapanese(sourceText);
        List<Entry> entries = fallbackEntries(sourceText, analysis, diagnosticId);
        for (Entry entry : entries) entry.romaji = entryRomaji(entry);
        ArrayList<String> diagnostics = new ArrayList<>();
        diagnostics.add(diagnosticId);
        return new JapaneseDebugSnapshot(sourceText, analysis, entries, buildRomaji(entries),
                buildFurigana(sourceText, entries),
                buildReadingContext(sourceText, sourceText, analysis, entries, null, null),
                Collections.emptyList(), diagnostics);
    }

    private static void applyProviderFuriganaOverrides(String sourceText, List<Entry> entries, List<FuriganaSegment> furigana) {
        ArrayList<FuriganaSegment> sorted = new ArrayList<>(furigana);
        sorted.sort((a, b) -> Integer.compare(a.start, b.start));

        int previousEnd = -1;
        for (FuriganaSegment segment : sorted) {
            if (segment == null || isBlank(segment.reading) || segment.start < 0
                    || segment.end <= segment.start || segment.end > sourceText.length()
                    || segment.start < previousEnd || !isKanjiRun(sourceText, segment.start, segment.end)) return;
            previousEnd = segment.end;
        }

        for (Entry entry : entries) {
            if (!SpicyTextDetection.itemJapaneseTest(entry.surface)) continue;
            String reading = readingFromProviderFurigana(sourceText, entry.start, entry.end, sorted);
            if (isBlank(reading) || !reading.equals(entry.dictionaryReadingKana)) continue;
            entry.providerMatched = true;
            entry.providerReadingKana = reading;
            for (int i = 0; i < sorted.size(); i++) {
                FuriganaSegment segment = sorted.get(i);
                if (segment.start >= entry.start && segment.end <= entry.end) {
                    entry.providerEvidenceIds.add("provider-" + i);
                }
            }
            if (!isBlank(entry.ruleId)) continue;
            String previousCandidateId = fallbackCandidateId(entry);
            entry.readingKana = reading;
            entry.readingReason = "providerRubyValidated";
            entry.providerValidated = true;
            ArrayList<String> evidenceIds = new ArrayList<>(entry.providerEvidenceIds);
            evidenceIds.add(tokenId(entry));
            entry.decisions.add(new JapaneseReadingPolicyModels.ReadingDecision(
                    "select", "resolved", "provider-ruby-validated", null, null,
                    codePointRange(entry, entry.start, entry.end), previousCandidateId,
                    tokenId(entry) + ":provider", fallbackCandidateId(entry), reading,
                    evidenceIds, null));
        }
    }

    private static boolean isKanjiRun(String text, int start, int end) {
        for (int i = start; i < end;) {
            int cp = text.codePointAt(i);
            if (!isCjkCodePoint(cp)) return false;
            i += Character.charCount(cp);
        }
        return true;
    }

    private static String readingFromProviderFurigana(String sourceText, int start, int end, List<FuriganaSegment> furigana) {
        StringBuilder reading = new StringBuilder();
        boolean usedProvider = false;
        int pos = start;
        while (pos < end) {
            int cp = sourceText.codePointAt(pos);
            int cpLen = Character.charCount(cp);
            boolean kanji = isCjkCodePoint(cp);
            FuriganaSegment segment = kanji ? furiganaSegmentAt(furigana, pos) : null;
            if (kanji && segment != null && segment.start >= start && segment.end <= end
                    && segment.start <= pos && segment.end > pos) {
                if (pos == segment.start) {
                    reading.append(Kana.toHiragana(segment.reading));
                    usedProvider = true;
                }
                pos = Math.min(end, segment.end);
                continue;
            }
            if (kanji) return null;
            if ((cp >= 0x3040 && cp <= 0x309F) || cp == 'ー') {
                reading.append((char) cp);
            }
            pos += cpLen;
        }
        return usedProvider ? reading.toString() : null;
    }

    private static FuriganaSegment furiganaSegmentAt(List<FuriganaSegment> furigana, int index) {
        for (FuriganaSegment segment : furigana) {
            if (segment == null || segment.end <= segment.start) continue;
            if (index >= segment.start && index < segment.end) return segment;
        }
        return null;
    }

    public static List<String> romanizeJapaneseSyllables(String lineText, List<String> syllableTexts) {
        ArrayList<String> out = new ArrayList<>();
        if (syllableTexts == null) return out;
        for (int i = 0; i < syllableTexts.size(); i++) out.add("");
        if (isBlank(lineText) || syllableTexts.isEmpty()) return out;

        String sourceText = Normalizer.normalize(lineText, Normalizer.Form.NFKC);
        if (!SpicyTextDetection.itemJapaneseTest(sourceText)) return out;

        JapaneseReadingEngine engine = JapaneseReadingEngine.shared();
        engine.beginUse();
        try {
            List<Entry> entries = buildEntries(sourceText, analysisTextForJapanese(sourceText));
            if (entries.isEmpty()) return out;
            return mapGroupsToSyllables(sourceText, readingGroups(entries), syllableTexts);
        } finally {
            engine.endUse();
        }
    }

    /**
     * Finalized-analysis projection: consumes an already-analyzed reading's groups
     * instead of tokenizing the line a second time. Callers holding a JapaneseReading
     * (render planning, segment romanization) must use this overload.
     */
    public static List<String> romanizeJapaneseSyllables(JapaneseReading reading, List<String> syllableTexts) {
        if (syllableTexts == null) return new ArrayList<>();
        if (reading == null || reading.groups.isEmpty() || syllableTexts.isEmpty()) {
            ArrayList<String> out = new ArrayList<>(syllableTexts.size());
            for (int i = 0; i < syllableTexts.size(); i++) out.add("");
            return out;
        }
        return mapGroupsToSyllables(reading.sourceText, reading.groups, syllableTexts);
    }

    /** Projects finalized full-line analysis onto one canonical source range. */
    public static String romanizeJapaneseRange(JapaneseReading reading, int startCp, int endCp) {
        if (reading == null || startCp < 0 || endCp <= startCp) return "";
        // Provider and older cache payloads do not carry finalized groups. Keep the authoritative
        // full-line reading visible as one unit instead of falling back to section tokenization.
        if (reading.groups.isEmpty()) return startCp == 0 ? reading.romaji : "";
        int sourceCpLength = reading.sourceText.codePointCount(0, reading.sourceText.length());
        int safeStartCp = Math.min(startCp, sourceCpLength);
        int safeEndCp = Math.min(endCp, sourceCpLength);
        int start = reading.sourceText.offsetByCodePoints(0, safeStartCp);
        int end = reading.sourceText.offsetByCodePoints(0, safeEndCp);
        StringBuilder out = new StringBuilder();
        for (ReadingGroup group : reading.groups) {
            if (group == null || isBlank(group.romaji)) continue;
            // A tokenizer group belongs to the visual section where the group starts. A later
            // section that only continues the same word stays blank.
            if (group.start < start || group.start >= end) continue;
            if (out.length() > 0) out.append(' ');
            out.append(group.romaji);
        }
        return normalizeSpaces(out.toString());
    }

    private static List<ReadingGroup> readingGroups(List<Entry> entries) {
        ArrayList<ReadingGroup> out = new ArrayList<>();
        for (RomajiGroup group : romajiGroups(entries)) {
            out.add(new ReadingGroup(group.start, group.end, group.romaji));
        }
        return out;
    }

    private static List<String> mapGroupsToSyllables(String sourceText, List<ReadingGroup> groups,
                                                     List<String> syllableTexts) {
        int sylCount = syllableTexts.size();
        ArrayList<String> out = new ArrayList<>(sylCount);
        int sourceLen = sourceText.length();
        int groupCount = groups.size();
        int groupCursor = 0;
        int syllPos = 0;
        StringBuilder romaji = null;
        for (int si = 0; si < sylCount; si++) {
            String rawSyl = safe(syllableTexts.get(si));
            String syllableText = isFastNfkcIdentity(rawSyl) || Normalizer.isNormalized(rawSyl, Normalizer.Form.NFKC)
                    ? rawSyl : Normalizer.normalize(rawSyl, Normalizer.Form.NFKC);
            while (syllPos < sourceLen && Character.isWhitespace(sourceText.charAt(syllPos))) syllPos++;
            int syllStart = syllPos;
            int syllEnd = Math.min(sourceLen, syllStart + syllableText.length());
            syllPos = syllEnd;

            while (groupCursor < groupCount && groups.get(groupCursor).end <= syllStart) {
                groupCursor++;
            }
            String single = null;
            int matched = 0;
            for (int gi = groupCursor; gi < groupCount; gi++) {
                ReadingGroup group = groups.get(gi);
                if (group.start >= syllEnd) break;
                if (isBlank(group.romaji)) continue;
                if (group.end <= syllStart) continue;
                // Emit each full-line analysis group once, at the provider chunk where it begins.
                // Continuation chunks stay blank, so provider timing cannot split morphology
                // (殺/した -> koroshita, not satsu/shita or koroshi/ta).
                if (group.start >= syllStart) {
                    if (matched == 0) {
                        single = group.romaji;
                    } else {
                        if (romaji == null) romaji = new StringBuilder(32);
                        if (matched == 1) {
                            romaji.setLength(0);
                            romaji.append(single);
                        }
                        if (romaji.length() > 0) romaji.append(' ');
                        romaji.append(group.romaji);
                    }
                    matched++;
                }
            }
            if (matched == 0) {
                out.add("");
            } else if (matched == 1) {
                out.add(normalizeSpaces(single));
            } else {
                out.add(normalizeSpaces(romaji.toString()));
            }
        }
        return out;
    }

    private static List<RomajiGroup> romajiGroups(List<Entry> entries) {
        ArrayList<RomajiGroup> groups = new ArrayList<>();
        if (entries == null || entries.isEmpty()) return groups;
        for (int i = 0; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            if (entry == null || isBlank(entry.romaji)) continue;
            StringBuilder romaji = new StringBuilder();
            int start = entry.start;
            int end = entry.end;
            Entry prev = i > 0 ? entries.get(i - 1) : null;
            appendToken(romaji, entry.romaji, shouldNoSpaceBefore(entry, prev));
            int j = i;
            while (j + 1 < entries.size()) {
                Entry next = entries.get(j + 1);
                if (next == null || !shouldNoSpaceBefore(next, entries.get(j))) break;
                end = Math.max(end, next.end);
                appendToken(romaji, next.romaji, true);
                j++;
            }
            groups.add(new RomajiGroup(start, end, normalizeSpaces(romaji.toString())));
            i = j;
        }
        return groups;
    }

    public static String romanizeChineseLine(String text, String mode) {
        return romanizeChineseLine(text, mode, false);
    }

    public static String romanizeChineseLine(String text, String mode, boolean tones) {
        return romanizeChineseLine(text, mode, tones, ChineseOutputStyle.fromSetting(mode));
    }

    public static String romanizeChineseLine(String text, String mode, boolean tones,
                                             ChineseOutputStyle style) {
        if (ZhuyinResolver.contains(text)) {
            return ZhuyinResolver.join(chineseReadingParts(text, mode, tones, style));
        }
        return romanizeChineseBase(text, mode, tones, style);
    }

    public static List<ZhuyinResolver.Part> chineseReadingParts(String text, String mode,
                                                               boolean tones, ChineseOutputStyle style) {
        return ZhuyinResolver.renderParts(text, tones, style == ChineseOutputStyle.EZA,
                part -> romanizeChineseBase(part, mode, tones, style));
    }

    private static boolean isFastNfkcIdentity(String s) {
        for (int i = 0, len = s.length(); i < len; i++) {
            char c = s.charAt(i);
            if ((c >= 0x20 && c <= 0x7E)
                    || (c >= 0x4E00 && c <= 0x9FFF)
                    || (c >= 0x3041 && c <= 0x3096)
                    || (c >= 0x30A1 && c <= 0x30FA)
                    || c == 0x30FC
                    || (c >= 0xAC00 && c <= 0xD7A3)) {
                continue;
            }
            return false;
        }
        return true;
    }

    private static String romanizeChineseBase(String text, String mode, boolean tones, ChineseOutputStyle style) {
        boolean isJyutping;
        if ("pinyin".equals(mode) || "pinyin-eza".equals(mode)) {
            isJyutping = false;
        } else if ("jyutping".equals(mode) || "jyutping-eza".equals(mode) || "cantonese".equals(mode)) {
            isJyutping = true;
        } else {
            String effectiveMode = mode == null ? "" : mode.toLowerCase(Locale.ROOT)
                    .replace("-eza", "").replace("_eza", "");
            isJyutping = "jyutping".equalsIgnoreCase(effectiveMode)
                    || "cantonese".equalsIgnoreCase(effectiveMode);
        }
        if (isJyutping) {
            if (style == ChineseOutputStyle.EZA) {
                // Convert each dictionary/trie reading before appending passthrough content.
                return convertJyutpingSegments(text, tones);
            }
            // Canonical mode keeps authored Latin tokens and digits intact. Strip tone numbers
            // only from the structured Jyutping segments, never from the joined line.
            return tones ? JyutpingRomanizer.romanize(text) : stripJyutpingSegments(text);
        }
        if (style == ChineseOutputStyle.EZA) return convertPinyinSegments(text, tones);
        return romanizeChinesePinyinBase(text, tones);
    }

    private static String convertPinyinSegments(String text, boolean tones) {
        if (isBlank(text)) return text;
        if (text.length() == 1) {
            com.eza.spicyex.lyrics.language.mandarin.MandarinReader reader = MandarinReadings.reader();
            return reader == null ? text : reader.renderSingleCharEza(text, tones);
        }
        MandarinReadingLine line = MandarinReadings.read(text);
        if (line == null) return text;
        return MandarinEza.render(line, tones);
    }

    private static String convertJyutpingSegments(String text, boolean tones) {
        if (isBlank(text)) return text;
        return JyutpingRomanizer.romanizeEza(text, tones);
    }

    private static String stripJyutpingSegments(String text) {
        if (isBlank(text)) return text;
        return JyutpingRomanizer.romanizeStripped(text);
    }

    private static List<Entry> buildEntries(String sourceText) {
        return finalizeJapaneseAnalysis(sourceText, sourceText, null, null).entries;
    }

    private static List<Entry> buildEntries(String sourceText, AnalysisText analysisText) {
        return finalizeJapaneseAnalysis(sourceText, sourceText, analysisText, null, null).entries;
    }

    private static FinalizedAnalysis finalizeJapaneseAnalysis(
            String rawSourceText, String sourceText, List<FuriganaSegment> providerFurigana,
            List<JapaneseReadingPolicyModels.BoundaryEvidence> explicitBoundaries) {
        return finalizeJapaneseAnalysis(rawSourceText, sourceText,
                analysisTextForJapanese(sourceText, explicitBoundaries),
                providerFurigana, explicitBoundaries);
    }

    private static FinalizedAnalysis finalizeJapaneseAnalysis(
            String rawSourceText, String sourceText, AnalysisText analysisText,
            List<FuriganaSegment> providerFurigana,
            List<JapaneseReadingPolicyModels.BoundaryEvidence> explicitBoundaries) {
        List<Entry> entries = buildRawEntries(sourceText, analysisText);
        applyExplicitBoundaries(sourceText, entries, explicitBoundaries);
        applyAnalyzerParityCorrections(entries);
        applyGrammarBoundaryCorrections(entries);
        applyProductiveOverrides(entries);
        if (providerFurigana != null && !providerFurigana.isEmpty()) {
            applyProviderFuriganaOverrides(sourceText, entries, providerFurigana);
        }
        applyReadingDefaults(entries);
        finalizeCrossTokenKana(entries);
        for (Entry entry : entries) entry.romaji = entryRomaji(entry);
        applyRomajiSokuonProjection(entries);
        for (Entry entry : entries) {
            if (entry.providerValidated && !safe(entry.readingKana).equals(safe(entry.providerReadingKana))) {
                entry.providerValidated = false;
            }
        }
        ArrayList<JapaneseReadingPolicyModels.ReadingDecision> decisions = new ArrayList<>();
        ArrayList<String> diagnostics = new ArrayList<>();
        for (Entry entry : entries) {
            decisions.addAll(entry.decisions);
            if (!isBlank(entry.diagnosticId) && !diagnostics.contains(entry.diagnosticId)) {
                diagnostics.add(entry.diagnosticId);
            }
        }
        JapaneseReadingPolicyModels.ReadingContext context = buildReadingContext(
                rawSourceText, sourceText, analysisText, entries, providerFurigana, explicitBoundaries);
        return new FinalizedAnalysis(sourceText, analysisText, entries, context, decisions, diagnostics);
    }

    /**
     * Normalize a known Java/TypeScript UniDic lattice split without promoting tokenizer internals
     * into language policy. Browser UniDic emits 上目/遣い; kuromoji-unidic 0.9 emits 上/目遣い.
     * Both project to the reviewed product reading 上目=うわめ + 遣い=つかい.
     */
    private static void applyAnalyzerParityCorrections(List<Entry> entries) {
        for (int i = 0; i + 1 < entries.size(); i++) {
            Entry first = entries.get(i);
            Entry second = entries.get(i + 1);
            if (!"上".equals(first.surface) || !"目遣い".equals(second.surface)
                    || !adjacentWithoutHardBoundary(first, second)) continue;
            first.readingKana = "うわめ";
            second.readingKana = "つかい";
            first.readingReason = second.readingReason = "analyzer-parity:unidic-browser-tokenization";
        }
    }

    /**
     * Repairs a bounded UniDic lexical collision after a finite lyric clause:
     * よこ+の / よそ+の can be sentence-final よ plus この / その.
     * Written lexical 横の and 余所の stay analyzer-owned.
     */
    private static void applyGrammarBoundaryCorrections(List<Entry> entries) {
        for (int i = 0; i + 1 < entries.size(); i++) {
            Entry ambiguous = entries.get(i);
            Entry particleNo = entries.get(i + 1);
            if (!("よこ".equals(ambiguous.surface) || "よそ".equals(ambiguous.surface))
                    || !"の".equals(particleNo.surface)
                    || particleNo.token == null
                    || !"助詞".equals(safe(particleNo.token.getPartOfSpeechLevel1()))
                    || !adjacentWithoutHardBoundary(ambiguous, particleNo)
                    || !followsFiniteClause(entries, i)) continue;

            String demonstrative = "よこ".equals(ambiguous.surface) ? "この" : "その";
            int splitAnalysis = ambiguous.analysisStart + 1;
            int splitDisplay = ambiguous.end - 1; // soft whitespace may sit between よ and こ/そ
            ambiguous.analysisEnd = splitAnalysis;
            ambiguous.end = ambiguous.start + 1;
            ambiguous.surface = "よ";
            ambiguous.token = grammarToken("よ", "助詞", "終助詞");
            ambiguous.dictionaryReadingKana = "よ";
            ambiguous.dictionaryReadingSource = "authored-kana";
            ambiguous.readingKana = "よ";
            ambiguous.readingReason = "authored-kana";

            particleNo.analysisStart = splitAnalysis;
            particleNo.start = splitDisplay;
            particleNo.surface = demonstrative;
            particleNo.token = grammarToken(demonstrative, "連体詞", "*");
            particleNo.dictionaryReadingKana = demonstrative;
            particleNo.dictionaryReadingSource = "authored-kana";
            particleNo.readingKana = demonstrative;
            particleNo.readingReason = "authored-kana";
            particleNo.boundaryBefore = false;
            particleNo.hardBoundaryBefore = false;

            decide(ambiguous, "よ", "ja.reading.grammar.particle-demonstrative",
                    "rule:ja.reading.grammar.particle-demonstrative");
            decide(particleNo, demonstrative, "ja.reading.grammar.particle-demonstrative",
                    "rule:ja.reading.grammar.particle-demonstrative");
        }
    }

    private static Token grammarToken(String surface, String pos1, String pos2) {
        return new GrammarToken(surface, pos1, pos2, surface, surface);
    }

    private static boolean followsFiniteClause(List<Entry> entries, int ambiguousIndex) {
        Entry ambiguous = entries.get(ambiguousIndex);
        Entry previous = ambiguousIndex > 0 ? entries.get(ambiguousIndex - 1) : null;
        if (!adjacentWithoutHardBoundary(previous, ambiguous)) return false;
        if (isFiniteClauseEntry(previous)) return true;
        if (previous == null || previous.token == null || ambiguousIndex < 2
                || !"助詞".equals(safe(previous.token.getPartOfSpeechLevel1()))
                || !"接続助詞".equals(safe(previous.token.getPartOfSpeechLevel2()))) return false;
        Entry beforePrevious = entries.get(ambiguousIndex - 2);
        return adjacentWithoutHardBoundary(beforePrevious, previous) && isFiniteClauseEntry(beforePrevious);
    }

    private static boolean isFiniteClauseEntry(Entry entry) {
        if (entry == null || entry.token == null) return false;
        String pos1 = safe(entry.token.getPartOfSpeechLevel1());
        return "動詞".equals(pos1) || "助動詞".equals(pos1)
                || "形容詞".equals(pos1) || "形状詞".equals(pos1);
    }

    private static void applyExplicitBoundaries(
            String sourceText, List<Entry> entries,
            List<JapaneseReadingPolicyModels.BoundaryEvidence> boundaries) {
        if (boundaries == null || boundaries.isEmpty()) return;
        int codePointLength = sourceText.codePointCount(0, sourceText.length());
        for (JapaneseReadingPolicyModels.BoundaryEvidence boundary : boundaries) {
            if (boundary == null || !("authored-whitespace".equals(boundary.kind)
                    || "provider-fragment".equals(boundary.kind))) continue;
            int cpOffset = Math.max(0, Math.min(boundary.offset, codePointLength));
            int utf16Offset = sourceText.offsetByCodePoints(0, cpOffset);
            for (Entry entry : entries) {
                if (entry.start != utf16Offset) continue;
                entry.boundaryBefore = true;
                if ("hard".equals(boundary.strength)) entry.hardBoundaryBefore = true;
            }
        }
    }

    private static List<Entry> buildRawEntries(String sourceText, AnalysisText analysisText) {
        String analysisSource = analysisText == null ? sourceText : analysisText.text;
        List<Token> tokens;
        try {
            tokens = tokenizer().tokenize(analysisSource);
        } catch (Throwable t) {
            return fallbackEntries(sourceText, analysisText, "tokenizer.exception");
        }
        List<Entry> entries = new ArrayList<>();
        int charPos = 0;
        boolean pendingWhitespace = false;
        for (Token token : tokens) {
            String surface = safe(token.getSurface());
            boolean skippedWhitespace = pendingWhitespace;
            pendingWhitespace = false;
            if (!surface.isEmpty() && (charPos + surface.length() > analysisSource.length()
                    || !analysisSource.regionMatches(charPos, surface, 0, surface.length()))) {
                while (charPos < analysisSource.length()
                        && Character.isWhitespace(analysisSource.codePointAt(charPos))) {
                    skippedWhitespace = true;
                    charPos += Character.charCount(analysisSource.codePointAt(charPos));
                }
            }
            int end = charPos + surface.length();
            if (surface.isEmpty() || end > analysisSource.length()
                    || !analysisSource.regionMatches(charPos, surface, 0, surface.length())) {
                return fallbackEntries(sourceText, analysisText, "tokenizer.incomplete-coverage");
            }
            if (surface.trim().isEmpty()) {
                charPos = end;
                pendingWhitespace = true;
                continue;
            }
            Entry entry = new Entry();
            entry.analysisText = analysisText;
            entry.tokenIndex = entries.size();
            entry.analysisStart = charPos;
            entry.analysisEnd = end;
            entry.start = analysisText == null ? charPos : analysisText.originalStart(charPos);
            entry.end = analysisText == null ? end : analysisText.originalEnd(end);
            entry.sourceText = sourceText;
            entry.surface = surface;
            entry.token = token;
            entry.boundaryBefore = charPos == 0 || skippedWhitespace;
            entry.hardBoundaryBefore = isPunctuationSurface(surface);
            ReadingOfRecord selected = selectReadingOfRecord(token, surface);
            entry.readingKana = selected.kana;
            entry.dictionaryReadingKana = entry.readingKana;
            entry.dictionaryReadingSource = selected.source;
            entry.readingReason = selected.source;
            entries.add(entry);
            charPos = end;
        }
        while (charPos < analysisSource.length()
                && Character.isWhitespace(analysisSource.codePointAt(charPos))) {
            charPos += Character.charCount(analysisSource.codePointAt(charPos));
        }
        if (charPos != analysisSource.length()) {
            return fallbackEntries(sourceText, analysisText, "tokenizer.incomplete-coverage");
        }
        return entries;
    }

    private static List<Entry> fallbackEntries(String sourceText, AnalysisText analysisText, String diagnosticId) {
        ArrayList<Entry> entries = new ArrayList<>();
        if (isBlank(sourceText)) return entries;
        Entry entry = new Entry();
        entry.analysisText = analysisText;
        entry.tokenIndex = 0;
        entry.analysisStart = 0;
        entry.analysisEnd = analysisText == null ? sourceText.length() : analysisText.text.length();
        entry.start = 0;
        entry.end = sourceText.length();
        entry.sourceText = sourceText;
        entry.surface = sourceText;
        entry.dictionaryReadingSource = "passthrough";
        entry.readingReason = "passthrough";
        entry.boundaryBefore = true;
        entry.diagnosticId = diagnosticId;
        entries.add(entry);
        return entries;
    }

    private static boolean isBmpOnly(String text) {
        if (text == null) return true;
        for (int i = 0, n = text.length(); i < n; i++) {
            if (Character.isHighSurrogate(text.charAt(i))) return false;
        }
        return true;
    }

    private static int cpCountPrefix(String text, int utf16End, boolean bmpOnly) {
        if (bmpOnly) return utf16End;
        return text.codePointCount(0, utf16End);
    }

    private static JapaneseReadingPolicyModels.ReadingContext buildReadingContext(
            String rawSourceText, String sourceText, AnalysisText analysisText, List<Entry> entries,
            List<FuriganaSegment> providerFurigana,
            List<JapaneseReadingPolicyModels.BoundaryEvidence> explicitBoundaries) {
        boolean bmpOnly = isBmpOnly(sourceText);
        int srcLen = sourceText.length();
        int entryCount = entries.size();
        ArrayList<JapaneseReadingPolicyModels.ReadingTokenEvidence> tokens = new ArrayList<>(entryCount);
        boolean hasPos4 = false;
        boolean hasLemma = false;
        boolean hasPron = false;
        for (int ei = 0; ei < entryCount; ei++) {
            Entry entry = entries.get(ei);
            String tid = tokenId(entry);
            ArrayList<JapaneseReadingPolicyModels.ReadingCandidate> candidates = new ArrayList<>(2);
            if (!isBlank(entry.dictionaryReadingKana)) {
                candidates.add(new JapaneseReadingPolicyModels.ReadingCandidate(
                        tid + ":" + entry.dictionaryReadingSource, entry.dictionaryReadingKana,
                        entry.dictionaryReadingSource, "accepted"));
            } else {
                candidates.add(new JapaneseReadingPolicyModels.ReadingCandidate(
                        tid + ":passthrough", entry.surface, "passthrough", "accepted"));
            }
            if (entry.providerValidated && !isBlank(entry.readingKana)) {
                candidates.add(new JapaneseReadingPolicyModels.ReadingCandidate(
                        tid + ":provider", entry.readingKana, "provider", "accepted"));
            }
            if (!isBlank(entry.ruleId) && !isBlank(entry.readingKana)) {
                candidates.add(new JapaneseReadingPolicyModels.ReadingCandidate(
                        tid + ":rule:" + entry.ruleId, entry.readingKana,
                        "reviewed-policy", "accepted"));
            }
            Token token = entry.token;
            String pos1 = token == null ? null : safe(token.getPartOfSpeechLevel1());
            String pos2 = token == null ? null : safe(token.getPartOfSpeechLevel2());
            String pos3 = token == null ? null : safe(token.getPartOfSpeechLevel3());
            String pos4 = token == null ? null : safe(token.getPartOfSpeechLevel4());
            String lemma = token == null ? null : safe(token.getLemma());
            String writtenBase = token == null ? null : safe(token.getWrittenBaseForm());
            String lemmaReading = token == null ? null : Kana.toHiragana(safe(token.getLemmaReadingForm()));
            String pron = token == null ? null : safe(token.getPronunciation());
            String conjType = token == null ? null : safe(token.getConjugationType());
            String conjForm = token == null ? null : safe(token.getConjugationForm());
            if (!hasPos4 && pos4 != null && !isBlank(pos4)) hasPos4 = true;
            if (!hasLemma && lemma != null && !isBlank(lemma)) hasLemma = true;
            if (!hasPron && pron != null && !isBlank(pron)) hasPron = true;
            int safeStart = Math.max(0, Math.min(entry.start, srcLen));
            int safeEnd = Math.max(safeStart, Math.min(entry.end, srcLen));
            tokens.add(new JapaneseReadingPolicyModels.ReadingTokenEvidence(
                    tid, entry.surface,
                    new JapaneseReadingPolicyModels.CodePointRange(
                            cpCountPrefix(sourceText, safeStart, bmpOnly),
                            cpCountPrefix(sourceText, safeEnd, bmpOnly)),
                    pos1, pos2, pos3, pos4, lemma, writtenBase, null,
                    lemmaReading, pron, conjType, conjForm, candidates));
        }

        ArrayList<JapaneseReadingPolicyModels.BoundaryEvidence> boundaries = new ArrayList<>(entryCount + 4);
        boundaries.add(new JapaneseReadingPolicyModels.BoundaryEvidence(0, "line", "hard", null));
        boundaries.add(new JapaneseReadingPolicyModels.BoundaryEvidence(
                cpCountPrefix(sourceText, srcLen, bmpOnly), "line", "hard", null));
        if (analysisText != null && !analysisText.boundaryOffsets.isEmpty()) {
            for (Integer analysisOffset : analysisText.boundaryOffsets) {
                int displayOffset = analysisText.originalStart(analysisOffset);
                boundaries.add(new JapaneseReadingPolicyModels.BoundaryEvidence(
                        cpCountPrefix(sourceText, Math.max(0, Math.min(displayOffset, srcLen)), bmpOnly),
                        "authored-whitespace", "soft", null));
            }
        }
        for (int i = 1; i < entryCount; i++) {
            Entry previous = entries.get(i - 1);
            Entry current = entries.get(i);
            if (current.start > previous.end && isBlankRange(sourceText, previous.end, current.start)) {
                boundaries.add(new JapaneseReadingPolicyModels.BoundaryEvidence(
                        cpCountPrefix(sourceText, current.start, bmpOnly),
                        "authored-whitespace", "hard", null));
            }
        }
        for (int i = 0; i < entryCount; i++) {
            Entry entry = entries.get(i);
            if (isPunctuationSurface(entry.surface)) {
                boundaries.add(new JapaneseReadingPolicyModels.BoundaryEvidence(
                        cpCountPrefix(sourceText, Math.max(0, Math.min(entry.start, srcLen)), bmpOnly),
                        "punctuation", "hard", null));
            }
        }

        ArrayList<JapaneseReadingPolicyModels.ProviderReadingEvidence> providerEvidence =
                providerFurigana == null || providerFurigana.isEmpty()
                        ? new ArrayList<>(0) : new ArrayList<>(providerFurigana.size());
        if (providerFurigana != null && !providerFurigana.isEmpty()) {
            ArrayList<FuriganaSegment> sorted = new ArrayList<>(providerFurigana);
            sorted.sort((a, b) -> Integer.compare(a.start, b.start));
            for (int i = 0; i < sorted.size(); i++) {
                FuriganaSegment segment = sorted.get(i);
                Entry owner = null;
                for (int ei = 0; ei < entryCount; ei++) {
                    Entry entry = entries.get(ei);
                    if (segment.start >= entry.start && segment.end <= entry.end) {
                        owner = entry;
                        break;
                    }
                }
                String provId = "provider-" + i;
                boolean accepted = owner != null && owner.providerValidated
                        && owner.providerEvidenceIds.contains(provId);
                boolean matched = owner != null && owner.providerMatched
                        && owner.providerEvidenceIds.contains(provId);
                int safeStart = Math.max(0, Math.min(segment.start, srcLen));
                int safeEnd = Math.max(safeStart, Math.min(segment.end, srcLen));
                providerEvidence.add(new JapaneseReadingPolicyModels.ProviderReadingEvidence(
                        provId, "provider-ruby",
                        new JapaneseReadingPolicyModels.CodePointRange(
                                cpCountPrefix(sourceText, safeStart, bmpOnly),
                                cpCountPrefix(sourceText, safeEnd, bmpOnly)),
                        accepted && owner != null ? tokenId(owner) + ":provider" : null,
                        Kana.toHiragana(segment.reading), accepted ? "accepted" : "rejected",
                        accepted ? "provider-ruby-validated"
                                : matched ? "higher-priority-policy-decision"
                                : "invalid-partial-or-reading-mismatch"));
            }
        }

        if (explicitBoundaries != null) {
            for (int i = 0, n = explicitBoundaries.size(); i < n; i++) {
                JapaneseReadingPolicyModels.BoundaryEvidence boundary = explicitBoundaries.get(i);
                if (boundary != null) boundaries.add(boundary);
            }
        }
        java.util.TreeMap<String, JapaneseReadingPolicyModels.BoundaryEvidence> uniqueBoundaries = new java.util.TreeMap<>();
        for (int i = 0, n = boundaries.size(); i < n; i++) {
            JapaneseReadingPolicyModels.BoundaryEvidence boundary = boundaries.get(i);
            String key = boundary.offset + ":" + boundary.kind;
            JapaneseReadingPolicyModels.BoundaryEvidence existing = uniqueBoundaries.get(key);
            if (existing == null || ("hard".equals(boundary.strength) && !"hard".equals(existing.strength))) {
                uniqueBoundaries.put(key, boundary);
            }
        }
        boundaries = new ArrayList<>(uniqueBoundaries.values());

        boolean hasAuthoredBoundaries = false;
        boolean hasProviderBoundaries = false;
        for (int i = 0, n = boundaries.size(); i < n; i++) {
            String kind = boundaries.get(i).kind;
            if ("authored-whitespace".equals(kind)) hasAuthoredBoundaries = true;
            else if ("provider-fragment".equals(kind)) hasProviderBoundaries = true;
        }
        ArrayList<String> capabilities = new ArrayList<>(7);
        capabilities.add("source-display-map");
        if (hasPos4) capabilities.add("pos1-4");
        if (hasLemma) capabilities.add("lemma");
        if (hasPron) capabilities.add("pronunciation");
        if (hasAuthoredBoundaries) capabilities.add("authored-boundaries");
        if (hasProviderBoundaries) capabilities.add("provider-boundaries");
        if (providerFurigana != null && !providerFurigana.isEmpty()) capabilities.add("provider-readings");
        return new JapaneseReadingPolicyModels.ReadingContext(
                sourceText, rawSourceText, tokens, boundaries, providerEvidence,
                Collections.emptyList(), capabilities);
    }

    private static boolean isBlankRange(String text, int start, int end) {
        for (int i = start; i < end; i++) {
            if (text.charAt(i) > ' ') return false;
        }
        return true;
    }

    private static AnalysisText analysisTextForJapanese(String sourceText) {
        return analysisTextForJapanese(sourceText, null);
    }

    private static AnalysisText analysisTextForJapanese(
            String sourceText,
            List<JapaneseReadingPolicyModels.BoundaryEvidence> explicitBoundaries) {
        if (isBlank(sourceText)) return new AnalysisText(sourceText, null);
        if (explicitBoundaries == null || explicitBoundaries.isEmpty()) {
            return identityAnalysisText(sourceText);
        }
        java.util.HashSet<Integer> softWhitespace = null;
        int codePointLength = -1;
        for (int bi = 0, bn = explicitBoundaries.size(); bi < bn; bi++) {
            JapaneseReadingPolicyModels.BoundaryEvidence boundary = explicitBoundaries.get(bi);
            if (boundary == null || !"inferred-soft".equals(boundary.kind)
                    || !"soft".equals(boundary.strength)) continue;
            if (codePointLength < 0) codePointLength = sourceText.codePointCount(0, sourceText.length());
            int codePointOffset = Math.max(0, Math.min(boundary.offset, codePointLength));
            int cursor = sourceText.offsetByCodePoints(0, codePointOffset);
            while (cursor > 0) {
                int previous = sourceText.codePointBefore(cursor);
                if (!Character.isWhitespace(previous)) break;
                cursor -= Character.charCount(previous);
                if (hasJapaneseBeforeAndAfter(sourceText, cursor, cursor + Character.charCount(previous))) {
                    if (softWhitespace == null) softWhitespace = new java.util.HashSet<>();
                    softWhitespace.add(cursor);
                }
            }
        }
        if (softWhitespace == null || softWhitespace.isEmpty()) {
            return identityAnalysisText(sourceText);
        }
        return buildJapaneseAnalysisText(sourceText, softWhitespace);
    }

    private static AnalysisText identityAnalysisText(String sourceText) {
        int len = sourceText.length();
        int[] map = new int[len];
        for (int i = 0; i < len; i++) map[i] = i;
        return new AnalysisText(sourceText, map, Collections.emptySet());
    }

    /**
     * Package-compatible whitespace policy: canonical whitespace is authored and hard by default.
     * Only adapter-declared inferred-soft whitespace is removed before analysis.
     */
    private static AnalysisText buildJapaneseAnalysisText(
            String sourceText, java.util.Set<Integer> selectedWhitespace) {
        StringBuilder normalized = new StringBuilder();
        ArrayList<Integer> offsets = new ArrayList<>();
        java.util.HashSet<Integer> boundaries = new java.util.HashSet<>();
        for (int i = 0; i < sourceText.length(); ) {
            int cp = sourceText.codePointAt(i);
            int len = Character.charCount(cp);
            boolean internalWhitespace = Character.isWhitespace(cp)
                    && hasJapaneseBeforeAndAfter(sourceText, i, i + len);
            boolean remove = internalWhitespace
                    && selectedWhitespace != null && selectedWhitespace.contains(i);
            if (remove) {
                boundaries.add(normalized.length());
                i += len;
                continue;
            }
            normalized.appendCodePoint(cp);
            for (int j = 0; j < len; j++) offsets.add(i + j);
            i += len;
        }
        int[] map = new int[offsets.size()];
        for (int i = 0; i < offsets.size(); i++) map[i] = offsets.get(i);
        return new AnalysisText(normalized.toString(), map, boundaries);
    }

    private static boolean hasJapaneseBeforeAndAfter(String text, int whitespaceStart, int whitespaceEnd) {
        int before = previousCodePoint(text, whitespaceStart);
        int after = nextCodePoint(text, whitespaceEnd);
        return isJapaneseCodePoint(before) && isJapaneseCodePoint(after);
    }

    private static int previousCodePoint(String text, int index) {
        int i = index;
        while (i > 0) {
            int cp = text.codePointBefore(i);
            if (!Character.isWhitespace(cp)) return cp;
            i -= Character.charCount(cp);
        }
        return -1;
    }

    private static int nextCodePoint(String text, int index) {
        int i = index;
        while (i < text.length()) {
            int cp = text.codePointAt(i);
            if (!Character.isWhitespace(cp)) return cp;
            i += Character.charCount(cp);
        }
        return -1;
    }

    private static boolean isJapaneseCodePoint(int cp) {
        if (cp < 0) return false;
        return (cp >= 0x3040 && cp <= 0x30FF) || isCjkCodePoint(cp);
    }

    private static boolean isCjkCodePoint(int cp) {
        return (cp >= 0x3400 && cp <= 0x4DBF) || (cp >= 0x4E00 && cp <= 0x9FFF) || cp == 0x3005;
    }

    /**
     * Orthographic-kana reading-of-record for a token, in hiragana. UniDic pron is phonological
     * (ホントー, ツズク); {@link #orthographicKana} restores the spelling. Mirrors
     * selectReadingOfRecord in japanese-lyrics-processor.
     */
    private static ReadingOfRecord selectReadingOfRecord(Token token, String surface) {
        if (!SpicyTextDetection.itemJapaneseTest(surface)) return new ReadingOfRecord(null, "passthrough");
        String pron = safe(token.getPronunciation());
        String lemmaYomi = safe(token.getLemmaReadingForm());
        if (isKanaOnly(surface) && (!surface.contains("ー") || isBlank(pron) || "*".equals(pron))) {
            String spoken = Kana.toHiragana(pron);
            return new ReadingOfRecord(voiceFusedParticles(
                    expandIterationMarks(Kana.toHiragana(surface), spoken), spoken), "authored-kana");
        }
        if (isBlank(pron) || "*".equals(pron)) {
            return new ReadingOfRecord(null, "passthrough");
        }
        return new ReadingOfRecord(orthographicKana(Kana.toHiragana(surface), Kana.toHiragana(pron),
                Kana.toHiragana(lemmaYomi)), "analyzer-pronunciation");
    }

    /** Expands ゝゞヽヾ, which stand for the previous mora and have no reading of their own. */
    private static String expandIterationMarks(String kana, String spoken) {
        StringBuilder out = new StringBuilder(kana.length());
        for (int i = 0; i < kana.length(); i++) {
            char c = kana.charAt(i);
            boolean voicedMark = c == 'ゞ' || c == 'ヾ';
            if (out.length() == 0 || !(voicedMark || c == 'ゝ' || c == 'ヽ')) {
                out.append(c);
                continue;
            }
            char previous = out.charAt(out.length() - 1);
            char base = "がぎぐげござじずぜぞだぢづでどばびぶべぼ".indexOf(previous) < 0 ? previous
                    : Normalizer.normalize(String.valueOf(previous), Normalizer.Form.NFD).charAt(0);
            if (voicedMark) {
                out.append(Normalizer.normalize(base + "\u3099", Normalizer.Form.NFC));
            } else {
                // づゝ is づつ but ばゝ is ばば: only the analyzer can tell a plain mark after a
                // voiced mora apart.
                out.append(spoken.length() == kana.length() && spoken.charAt(i) == base ? base : previous);
            }
        }
        return out.toString();
    }

    /** は and へ spoken わ and え inside a kana word are fused particles (こんにちは, あるいは). */
    private static String voiceFusedParticles(String kana, String spoken) {
        if (kana.length() < 2 || spoken.length() != kana.length()) return kana;
        StringBuilder out = new StringBuilder(kana);
        for (int i = 0; i < kana.length(); i++) {
            char written = kana.charAt(i);
            if (written != 'を' && isSpokenParticle(spoken.charAt(i), written)) out.setCharAt(i, spoken.charAt(i));
        }
        return out.toString();
    }

    /**
     * Restores orthographic kana from a phonetic pronunciation; every argument is hiragana.
     * Authored okurigana is the strongest evidence (招い / まねー is まねい), then the lemma for as
     * long as it still aligns (大通り, 片付ける), then the previous vowel.
     */
    private static String orthographicKana(String surface, String spoken, String lemma) {
        int length = spoken.length();
        char[] resolved = new char[length];
        boolean[] authoredLongMark = new boolean[length];

        for (int i = length - 1, from = surface.length() - 1; i >= 0 && from >= 0; i--, from--) {
            char kana = surface.charAt(from);
            char heard = spoken.charAt(i);
            if (kana < 0x3040 || kana > 0x30FF) break;
            if (heard == 'ー' && kana == 'ー') {
                authoredLongMark[i] = true;
            } else if (heard == kana || isOrthographicVariant(heard, kana)
                    || (heard == 'ー' && extendsVowel(spoken, i, kana))) {
                resolved[i] = kana;
            } else if (!isSpokenParticle(heard, kana)) {
                break;
            }
        }

        for (int i = 0; i < length && i < lemma.length(); i++) {
            char kana = lemma.charAt(i);
            char heard = spoken.charAt(i);
            if (heard == kana) {
                // A lemma ー is loanword spelling (メーク). Past a respelling it is only another
                // phonetic mark (金平糖).
                if (kana == 'ー' && resolved[i] == 0 && spoken.regionMatches(0, lemma, 0, i)) {
                    resolved[i] = kana;
                }
                continue;
            }
            if (!isOrthographicVariant(heard, kana)
                    && !(heard == 'ー' && extendsVowel(spoken, i, kana))) break;
            if (resolved[i] == 0) resolved[i] = kana;
        }

        StringBuilder out = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            if (resolved[i] != 0) {
                out.append(resolved[i]);
            } else if (spoken.charAt(i) != 'ー') {
                out.append(spoken.charAt(i));
            } else {
                char vowel = lastVowel(out.toString());
                // An authored ー repeats its vowel (すげー is すげえ); only a phonetic one can
                // stand for えい.
                out.append(vowel == 'e' && authoredLongMark[i] ? 'え' : conventionalLongVowel(vowel));
            }
        }
        return out.toString();
    }

    /** Pronunciation merges ず/づ and じ/ぢ; orthography does not. */
    private static boolean isOrthographicVariant(char spoken, char written) {
        return (spoken == 'ず' && written == 'づ') || (spoken == 'じ' && written == 'ぢ');
    }

    /** Topic and direction particles inside a word keep their spoken value, as standalone ones do. */
    private static boolean isSpokenParticle(char spoken, char written) {
        return (spoken == 'わ' && written == 'は') || (spoken == 'え' && written == 'へ')
                || (spoken == 'お' && written == 'を');
    }

    /** Whether kana can spell the long mark at index. Anything else is a different mora. */
    private static boolean extendsVowel(String spoken, int index, char kana) {
        switch (lastVowel(spoken.substring(0, index))) {
            case 'a': return kana == 'あ';
            case 'i': return kana == 'い';
            case 'u': return kana == 'う';
            case 'e': return kana == 'え' || kana == 'い';
            case 'o': return kana == 'お' || kana == 'う' || kana == 'ほ';
            default: return false;
        }
    }

    private static char lastVowel(String kana) {
        String romaji = romanizeKana(kana);
        for (int i = romaji.length() - 1; i >= 0; i--) {
            if ("aeiou".indexOf(romaji.charAt(i)) >= 0) return romaji.charAt(i);
        }
        return 0;
    }

    private static String readingOfRecord(Token token, String surface) {
        return selectReadingOfRecord(token, surface).kana;
    }

    private static char conventionalLongVowel(char vowel) {
        switch (vowel) {
            case 'a': return 'あ';
            case 'i': case 'e': return 'い'; // え-row long vowels are conventionally spelled えい
            case 'u': case 'o': return 'う'; // お-row long vowels are conventionally spelled おう
            default: return 'ー';
        }
    }

    /**
     * The ONLY hand-maintained reading layer, implementing the shared reading policy
     * (nihongo-grammar-lab japanese-reading-policy; vendored conformance corpus under
     * app/src/test/resources/japanese-reading-policy). The dictionary owns grammar and
     * context; a rule fires here solely when the dictionary cannot know the answer.
     * Every decision carries a stable cross-product ruleId; the desktop TypeScript
     * processor implements the same rules natively. Kana decisions all complete before
     * any romaji is derived. Verified against UniDic 2.1.2 output
     * (docs/JAPANESE_NLP_AUDIT_AND_PLAN.md §2.4).
     *
     * Song-specific aesthetic readings (gikun: 運命→さだめ etc.) are undecidable
     * from text and belong in a future per-track override store, not here.
     *
     * Known low-frequency reading edges are documented in
     * docs/ROMANIZATION_AUDIT_BACKLOG.md JP-3.
     */
    private static void applyProductiveOverrides(List<Entry> entries) {
        for (int i = 0; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            Token token = entry.token;
            if (token == null) continue;
            Entry prevEntry = i > 0 ? entries.get(i - 1) : null;
            Entry nextEntry = i + 1 < entries.size() ? entries.get(i + 1) : null;

            boolean afterNochi = prevEntry != null && "のち".equals(prevEntry.surface)
                    && adjacentWithoutHardBoundary(prevEntry, entry);
            if (!afterNochi && prevEntry != null && "ち".equals(prevEntry.surface) && i > 1) {
                Entry beforeNochi = entries.get(i - 2);
                afterNochi = "の".equals(beforeNochi.surface)
                        && adjacentWithoutHardBoundary(beforeNochi, prevEntry)
                        && adjacentWithoutHardBoundary(prevEntry, entry);
            }
            if ("雨".equals(entry.surface) && afterNochi) {
                decide(entry, "あめ", "ja.reading.context.ame-after-nochi",
                        "rule:ja.reading.context.ame-after-nochi");
                continue;
            }

            // UniDic 2.1.2 lacks the kanji orthography 響めく for どよめく (its own
            // lemma for どよめき is 響動めき; JMdict marks the word usually-kana), so
            // the tokenizer falls back to 響(ヒビキ)+めく suffix. 響 directly before
            // the めく suffix can only read どよ; standalone 響/響く are untouched.
            if ("響".equals(entry.surface) && nextEntry != null && nextEntry.token != null
                    && adjacent(entry, nextEntry) && !nextEntry.boundaryBefore
                    && "接尾辞".equals(safe(nextEntry.token.getPartOfSpeechLevel1()))
                    && "めく".equals(safe(nextEntry.token.getLemma()))) {
                decide(entry, "どよ", "ja.reading.lexical.doyomeku", "lexicalOverride:doyomeku");
                continue;
            }

            // UniDic prefers the formal ワタクシ for bare 私; sung Japanese is
            // essentially always わたし. POS-guarded so 私立 etc. are untouched.
            if ("私".equals(entry.surface) && "代名詞".equals(token.getPartOfSpeechLevel1())) {
                decide(entry, "わたし", "ja.reading.register.watashi", "lexicalOverride:watashiPronoun");
                continue;
            }

            // Honorific くん needs positive attachment evidence. A suffix tag alone is not
            // enough: lyric sections can place generic katakana directly before independent 君.
            if ("君".equals(entry.surface) && !isAttachedPersonNameHonorific(prevEntry, entry)) {
                decide(entry, "きみ", "ja.reading.context.kimi-kun", "rule:ja.reading.context.kimi-kun");
                continue;
            }

            // Rendaku: 〜方 as a plural-person suffix directly after a pronoun reads
            // がた (あなた方/君方). kuromoji-unidic 2.1.2 emits unvoiced カタ, tagged
            // 接尾辞 or 名詞 depending on context. Demonstratives (この方) are 連体詞,
            // so "kono kata" is untouched.
            if ("方".equals(entry.surface) && "かた".equals(entry.readingKana)
                    && adjacentWithoutHardBoundary(prevEntry, entry)) {
                String pos1 = safe(token.getPartOfSpeechLevel1());
                Token prev = prevEntry.token;
                if (("接尾辞".equals(pos1) || "名詞".equals(pos1))
                        && prev != null && "代名詞".equals(prev.getPartOfSpeechLevel1())) {
                    decide(entry, "がた", "ja.reading.context.gata-after-pronoun", "lexicalOverride:gataAfterPronoun");
                    continue;
                }
            }

            // 何 as an independent pronoun before a case particle reads なに. The attached
            // particles も and か also keep the full なに reading (何も/何か), rather than
            // inheriting UniDic's shortened なん. Lexicalized なん constructions
            // (何でも/何です/counters/何の) keep the analyzer reading.
            if ("何".equals(entry.surface) && "なん".equals(entry.readingKana) && nextEntry != null
                    && nextEntry.token != null && !nextEntry.boundaryBefore
                    && "助詞".equals(safe(nextEntry.token.getPartOfSpeechLevel1()))
                    && (("格助詞".equals(safe(nextEntry.token.getPartOfSpeechLevel2()))
                            && ("が".equals(nextEntry.surface) || "を".equals(nextEntry.surface)
                                || "に".equals(nextEntry.surface) || "から".equals(nextEntry.surface)))
                        || "も".equals(nextEntry.surface) || "か".equals(nextEntry.surface))) {
                decide(entry, "なに", "ja.reading.context.nan-nani", "rule:ja.reading.context.nan-nani");
                continue;
            }

            // 時 after a finite clause or determiner is the temporal noun とき, not the
            // clock counter じ. Compounds (時計/時代/lexical 一時) stay analyzer-owned.
            if ("時".equals(entry.surface) && prevEntry != null
                    && prevEntry.token != null && !isNumericEntry(prevEntry) && !entry.boundaryBefore) {
                String prevPos1 = safe(prevEntry.token.getPartOfSpeechLevel1());
                if ("動詞".equals(prevPos1) || "助動詞".equals(prevPos1)
                        || "形容詞".equals(prevPos1)) {
                    decide(entry, "とき", "ja.reading.context.toki-ji", "rule:ja.reading.context.toki-ji");
                    continue;
                }
            }

            // Bounded clock-hour readings 0-24: 4→よ, 7→しち, 9→く, 0→れい. Arabic digits
            // are unreadable to UniDic; Kanji numerals get the generic reading (四→よん).
            if ("時".equals(entry.surface) && prevEntry != null && isNumericEntry(prevEntry)) {
                int runStart = numericRunStart(entries, i);
                Integer value = numeralValue(concatSurfaces(entries, runStart, i));
                if (value != null && value >= 0 && value <= 24) {
                    applyHourReading(entries, runStart, i, value);
                    decide(entry, "じ", "ja.reading.number.hour", "rule:ja.reading.number.hour");
                    continue;
                }
            }

            // Native one/two-person counts: 1人→ひとり, 2人→ふたり. Kanji 一人/二人 are
            // already lexical UniDic tokens; three and above stay Sino-Japanese.
            if ("人".equals(entry.surface) && "にん".equals(entry.readingKana)
                    && "接尾辞".equals(safe(token.getPartOfSpeechLevel1()))
                    && prevEntry != null && isArabicDigitEntry(prevEntry)
                    && ("1".equals(prevEntry.surface) || "2".equals(prevEntry.surface))) {
                String nativeReading = "1".equals(prevEntry.surface) ? "ひとり" : "ふたり";
                prevEntry.readingKana = nativeReading;
                entry.readingKana = "";
                recordRangeDecision(prevEntry, entry, "ja.reading.number.person-native",
                        "person-native", nativeReading);
                continue;
            }

        }
    }

    private static boolean isAttachedPersonNameHonorific(Entry previous, Entry kimi) {
        if (previous == null || previous.token == null || kimi == null || kimi.token == null
                || kimi.boundaryBefore || !adjacent(previous, kimi)
                || !"接尾辞".equals(safe(kimi.token.getPartOfSpeechLevel1()))) return false;
        return "名詞".equals(safe(previous.token.getPartOfSpeechLevel1()))
                && "固有名詞".equals(safe(previous.token.getPartOfSpeechLevel2()))
                && "人名".equals(safe(previous.token.getPartOfSpeechLevel3()));
    }

    private static void applyReadingDefaults(List<Entry> entries) {
        for (int i = 0; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            Entry previous = i > 0 ? entries.get(i - 1) : null;
            Entry next = i + 1 < entries.size() ? entries.get(i + 1) : null;
            Token token = entry.token;

            // UniDic can select the literary なんどき reading for a standalone 何時 token.
            // In lyric-register clock questions, the ordinary reading is なんじ. Keep lexical
            // 何時も/いつ and other already-resolved readings analyzer-owned.
            if ("何時".equals(entry.surface) && "なんどき".equals(entry.readingKana)
                    && isBlank(entry.ruleId) && !entry.providerValidated
                    && (next == null || next.token == null || !"も".equals(next.surface))) {
                decide(entry, "なんじ", "ja.reading.policy.nanji-default",
                        "rule:ja.reading.policy.nanji-default");
                continue;
            }

            // Lyrics use independent 何 as なに far more often than the bare analyzer
            // default なん. This is a reviewed default, so validated provider evidence
            // must win. Strong nan evidence (particles, copula, suffix/counter, and
            // lexicalized forms) remains analyzer-owned.
            if ("何".equals(entry.surface) && "なん".equals(entry.readingKana)
                    && token != null && "代名詞".equals(safe(token.getPartOfSpeechLevel1()))
                    && isBlank(entry.ruleId) && !entry.providerValidated
                    && (next == null || next.token == null
                        || (!"助詞".equals(safe(next.token.getPartOfSpeechLevel1()))
                            && !"助動詞".equals(safe(next.token.getPartOfSpeechLevel1()))
                            && !"接尾辞".equals(safe(next.token.getPartOfSpeechLevel1()))))) {
                decide(entry, "なに", "ja.reading.policy.nani-default",
                        "rule:ja.reading.policy.nani-default");
                continue;
            }

            boolean compoundLeft = adjacentWithoutHardBoundary(previous, entry)
                    && previous.token != null
                    && ("名詞".equals(safe(previous.token.getPartOfSpeechLevel1()))
                        || "接頭辞".equals(safe(previous.token.getPartOfSpeechLevel1())));
            String preferred = isBlank(entry.ruleId) && !entry.providerValidated
                    && entry.token != null && isAllKanjiCommonNoun(entry)
                    && !compoundLeft
                    ? JapaneseReadingEngine.shared().jmdictPreferredReadings()
                            .get(Kana.toHiragana(entry.surface))
                    : null;
            if (!isBlank(preferred) && !preferred.equals(entry.readingKana)
                    && jmdictFuriganaSegments(entry.surface, preferred) != null) {
                decide(entry, preferred, "ja.reading.policy.preferred-lexical-reading",
                        "rule:ja.reading.policy.preferred-lexical-reading");
            } else if ("明日".equals(entry.surface) && !entry.providerValidated
                    && ("あす".equals(entry.readingKana) || "みょうにち".equals(entry.readingKana))) {
                decide(entry, "あした", "ja.reading.policy.ashita-default", "rule:ja.reading.policy.ashita-default");
            }
        }
    }

    private static boolean isAllKanjiCommonNoun(Entry entry) {
        if (entry == null || entry.token == null || isBlank(entry.surface)
                || entry.surface.codePointCount(0, entry.surface.length()) < 2
                || !"名詞".equals(safe(entry.token.getPartOfSpeechLevel1()))
                || !"普通名詞".equals(safe(entry.token.getPartOfSpeechLevel2()))) return false;
        for (int i = 0; i < entry.surface.length();) {
            int cp = entry.surface.codePointAt(i);
            if (!((cp >= 0x3400 && cp <= 0x4DBF) || (cp >= 0x4E00 && cp <= 0x9FFF) || cp == 0x3005)) {
                return false;
            }
            i += Character.charCount(cp);
        }
        return true;
    }

    private static void decide(Entry entry, String kana, String ruleId, String reason) {
        String previousCandidateId = isBlank(entry.readingKana) ? null : fallbackCandidateId(entry);
        entry.readingKana = kana;
        entry.ruleId = ruleId;
        entry.ruleVersion = ruleVersion(ruleId);
        entry.readingReason = reason;
        if (isBlank(kana)) return;
        entry.decisions.add(new JapaneseReadingPolicyModels.ReadingDecision(
                "select", "resolved", reasonId(reason), ruleId, entry.ruleVersion,
                codePointRange(entry, entry.start, entry.end), previousCandidateId,
                tokenId(entry) + ":rule:" + ruleId, fallbackCandidateId(entry), kana,
                Collections.singletonList(tokenId(entry)), null));
    }

    private static int ruleVersion(String ruleId) {
        if ("ja.reading.phonetic.cross-token-sokuon".equals(ruleId)) return 2;
        if ("ja.reading.context.ame-after-nochi".equals(ruleId)
                || "ja.reading.phonetic.ichi-following-allomorph".equals(ruleId)) return 1;
        return 1;
    }

    private static String reasonId(String reason) {
        if (reason == null) return "";
        int colon = reason.indexOf(':');
        return colon >= 0 && colon + 1 < reason.length() ? reason.substring(colon + 1) : reason;
    }

    private static String tokenId(Entry entry) {
        return "token-" + Math.max(0, entry.tokenIndex);
    }

    private static String fallbackCandidateId(Entry entry) {
        return tokenId(entry) + ":" + (isBlank(entry.dictionaryReadingSource)
                ? "passthrough" : entry.dictionaryReadingSource);
    }

    private static JapaneseReadingPolicyModels.CodePointRange codePointRange(Entry entry, int start, int end) {
        String source = safe(entry.sourceText);
        int safeStart = Math.max(0, Math.min(start, source.length()));
        int safeEnd = Math.max(safeStart, Math.min(end, source.length()));
        return new JapaneseReadingPolicyModels.CodePointRange(
                source.codePointCount(0, safeStart), source.codePointCount(0, safeEnd));
    }

    private static boolean isArabicDigitEntry(Entry entry) {
        if (entry == null || isBlank(entry.surface)) return false;
        for (int i = 0; i < entry.surface.length(); i++) {
            char c = entry.surface.charAt(i);
            if (c < '0' || c > '9') return false;
        }
        return true;
    }

    private static boolean isKanjiNumeralEntry(Entry entry) {
        if (entry == null || entry.token == null || isBlank(entry.surface)) return false;
        if (!"数詞".equals(safe(entry.token.getPartOfSpeechLevel2()))) return false;
        for (int i = 0; i < entry.surface.length(); i++) {
            if ("〇零一二三四五六七八九十".indexOf(entry.surface.charAt(i)) < 0) return false;
        }
        return true;
    }

    private static boolean isNumericEntry(Entry entry) {
        return isArabicDigitEntry(entry) || isKanjiNumeralEntry(entry);
    }

    /** First index of the contiguous numeric run ending directly before counterIndex. */
    private static int numericRunStart(List<Entry> entries, int counterIndex) {
        int start = counterIndex;
        while (start > 0 && isNumericEntry(entries.get(start - 1))
                && !entries.get(start).boundaryBefore) {
            start--;
        }
        return start;
    }

    private static String concatSurfaces(List<Entry> entries, int start, int end) {
        StringBuilder out = new StringBuilder();
        for (int i = start; i < end; i++) out.append(entries.get(i).surface);
        return out.toString();
    }

    /** Conservative integer numeral parse: Arabic, or positional Kanji up to 99. */
    private static Integer numeralValue(String surface) {
        if (isBlank(surface)) return null;
        boolean digits = true;
        for (int i = 0; i < surface.length(); i++) {
            char c = surface.charAt(i);
            if (c < '0' || c > '9') { digits = false; break; }
        }
        if (digits) return surface.length() <= 2 ? Integer.valueOf(surface) : null;
        int tenIndex = surface.indexOf('十');
        if (tenIndex < 0) {
            return surface.length() == 1 ? digitValueBoxed(surface.charAt(0)) : null;
        }
        String tensPart = surface.substring(0, tenIndex);
        String onesPart = surface.substring(tenIndex + 1);
        if (tensPart.length() > 1 || onesPart.length() > 1 || onesPart.indexOf('十') >= 0) return null;
        Integer tens = tensPart.isEmpty() ? Integer.valueOf(1) : digitValueBoxed(tensPart.charAt(0));
        Integer ones = onesPart.isEmpty() ? Integer.valueOf(0) : digitValueBoxed(onesPart.charAt(0));
        if (tens == null || ones == null || tens == 0) return null;
        return tens * 10 + ones;
    }

    private static Integer digitValueBoxed(char kanji) {
        switch (kanji) {
            case '〇': case '零': return 0;
            case '一': return 1;
            case '二': return 2;
            case '三': return 3;
            case '四': return 4;
            case '五': return 5;
            case '六': return 6;
            case '七': return 7;
            case '八': return 8;
            case '九': return 9;
            default: return null;
        }
    }

    private static final String[] HOUR_ONES = {
            "", "いち", "に", "さん", "よ", "ご", "ろく", "しち", "はち", "く"
    };

    private static void applyHourReading(List<Entry> entries, int runStart, int counterIndex, int value) {
        String tens = value >= 20 ? "にじゅう" : value >= 10 ? "じゅう" : "";
        String ones = value == 0 ? "れい" : HOUR_ONES[value % 10];
        if (counterIndex - runStart == 1) {
            decide(entries.get(runStart), tens + ones, "ja.reading.number.hour", "rule:ja.reading.number.hour");
            return;
        }
        decide(entries.get(runStart), tens, "ja.reading.number.hour", "rule:ja.reading.number.hour");
        for (int i = runStart + 1; i < counterIndex - 1; i++) {
            decide(entries.get(i), "", "ja.reading.number.hour", "rule:ja.reading.number.hour");
        }
        decide(entries.get(counterIndex - 1), ones, "ja.reading.number.hour", "rule:ja.reading.number.hour");
    }

    private static String entryRomaji(Entry entry) {
        Token token = entry.token;
        // Particle renderings: は→wa, へ→e follow pronunciation; を stays "wo" by
        // project convention (matches desktop Spicy output and existing golden tests).
        if (token != null && "助詞".equals(token.getPartOfSpeechLevel1())) {
            if ("は".equals(entry.surface)) return "wa";
            if ("へ".equals(entry.surface)) return "e";
            if ("を".equals(entry.surface)) return "wo";
        }
        if (entry.readingKana == null) return entry.surface;
        if ("っ".equals(entry.readingKana)) return "";
        // Rule-decided empty kana marks a merged numeric/counter member: no romaji of its own.
        if (entry.readingKana.isEmpty() && entry.ruleId != null) return "";
        if ("ー".equals(entry.surface)) return safe(romanizeKana(entry.readingKana));
        String projectionKana = isKatakanaOnly(entry.surface) ? entry.surface : entry.readingKana;
        String romaji = romanizeKana(projectionKana, allowsForeignKanaContraction(entry.surface));
        return isBlank(romaji) ? entry.surface : romaji;
    }

    /** Finalizes cross-token kana and records decisions before any romaji projection. */
    private static void finalizeCrossTokenKana(List<Entry> entries) {
        for (int i = 0; i + 1 < entries.size(); i++) {
            Entry entry = entries.get(i);
            Entry next = entries.get(i + 1);
            if (!adjacentWithoutHardBoundary(entry, next)) continue;
            if ("一".equals(entry.surface) && "いち".equals(entry.readingKana)
                    && "歩".equals(next.surface) && "ほ".equals(next.readingKana)) {
                entry.readingKana = "いっ";
                next.readingKana = "ぽ";
                recordRangeDecision(entry, next, "ja.reading.phonetic.ippo", "ippo-step", "いっぽ");
                continue;
            }
            boolean numericalIchi = "一".equals(entry.surface) && "いち".equals(entry.readingKana)
                    && entry.token != null
                    && "名詞".equals(safe(entry.token.getPartOfSpeechLevel1()))
                    && "数詞".equals(safe(entry.token.getPartOfSpeechLevel2()));
            if (numericalIchi
                    && (next.token == null || !"助詞".equals(safe(next.token.getPartOfSpeechLevel1())))
                    // 九 is the next digit of a year or number, not a counter.
                    && !"九".equals(next.surface) && startsWithKRow(next.readingKana)) {
                entry.readingKana = "いっ";
                recordRangeDecision(entry, next, "ja.reading.phonetic.ichi-k-row",
                        "ichi-k-row", safe(entry.readingKana) + safe(next.readingKana));
                continue;
            }
            IchiFollowingAllomorph allomorph = numericalIchi ? ichiFollowingAllomorph(next) : null;
            if (allomorph != null) {
                entry.readingKana = "いっ";
                next.readingKana = allomorph.outputKana;
                recordRangeDecision(entry, next, "ja.reading.phonetic.ichi-following-allomorph",
                        "ichi-following-allomorph", entry.readingKana + next.readingKana);
                continue;
            }
            if (isSmallKanaOnly(next.readingKana)
                    && isLicensedForeignKatakanaPair(safe(entry.surface) + safe(next.surface))) {
                String groupId = "projection-group-" + i;
                entry.projectionGroupId = groupId;
                next.projectionGroupId = groupId;
                continue;
            }
            // Latin passthrough has no reading: あっbaby must not become abbaby.
            if (entry.readingKana != null && entry.readingKana.endsWith("っ")
                    && !isBlank(next.readingKana) && startsWithConsonant(entryRomaji(next))) {
                recordRangeDecision(entry, next, "ja.reading.phonetic.cross-token-sokuon",
                        "cross-token-sokuon", safe(entry.readingKana) + safe(next.readingKana));
            }
        }
        for (int i = 0; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            if (i > 0 && "ー".equals(entry.surface)
                    && adjacentWithoutHardBoundary(entries.get(i - 1), entry)) {
                extendPreviousVowel(entries.get(i - 1), entry);
            }
            if (entry.readingKana == null || !entry.readingKana.endsWith("っ")) continue;
            Entry next = i + 1 < entries.size() ? entries.get(i + 1) : null;
            boolean resolved = next != null && !isBlank(entry.readingGroupId)
                    && entry.readingGroupId.equals(next.readingGroupId);
            if (!resolved && (next == null || adjacentWithoutHardBoundary(entry, next))) {
                entry.diagnosticId = "ja.romaji.sokuon.unresolved";
            }
        }
    }

    /** A held ー split off by the analyzer (好き+ー) takes the vowel it holds. */
    private static void extendPreviousVowel(Entry previous, Entry held) {
        String romaji = isBlank(previous.readingKana) ? "" : safe(entryRomaji(previous));
        int vowel = romaji.isEmpty() ? -1 : "aiueo".indexOf(romaji.charAt(romaji.length() - 1));
        if (vowel >= 0) held.readingKana = String.valueOf("あいうえお".charAt(vowel));
    }

    private static void recordRangeDecision(Entry first, Entry last, String ruleId,
                                            String reasonId, String selectedKana) {
        // 買っ+ちゃっ+て overlaps two pairs. Reusing the group keeps the first pair resolved.
        String groupId = !isBlank(first.readingGroupId) ? first.readingGroupId
                : "reading-group-" + first.tokenIndex + "-" + last.tokenIndex + "-" + first.decisions.size();
        first.ruleId = ruleId;
        last.ruleId = ruleId;
        first.ruleVersion = ruleVersion(ruleId);
        last.ruleVersion = first.ruleVersion;
        first.readingGroupId = groupId;
        last.readingGroupId = groupId;
        first.readingReason = "rule:" + ruleId;
        last.readingReason = "rule:" + ruleId;
        ArrayList<String> evidenceIds = new ArrayList<>();
        evidenceIds.add(tokenId(first));
        evidenceIds.add(tokenId(last));
        first.decisions.add(new JapaneseReadingPolicyModels.ReadingDecision(
                "select", "resolved", reasonId, ruleId, first.ruleVersion,
                codePointRange(first, first.start, last.end), fallbackCandidateId(first),
                tokenId(first) + ":rule:" + ruleId, fallbackCandidateId(first), selectedKana,
                evidenceIds, null));
    }

    /** Romaji projection of finalized kana; trailing っ doubles the next consonant. */
    private static void applyRomajiSokuonProjection(List<Entry> entries) {
        for (int i = 0; i + 1 < entries.size(); i++) {
            Entry entry = entries.get(i);
            Entry next = entries.get(i + 1);
            if (!adjacent(entry, next)) continue;
            if (!isBlank(entry.projectionGroupId)
                    && entry.projectionGroupId.equals(next.projectionGroupId)) {
                entry.romaji = romanizeKana(safe(entry.readingKana) + safe(next.readingKana), true);
                next.romaji = "";
                continue;
            }
            if (!isBlank(entry.readingGroupId) && entry.readingGroupId.equals(next.readingGroupId)
                    && entry.readingKana != null && entry.readingKana.endsWith("っ")
                    && startsWithConsonant(next.romaji)) {
                next.romaji = next.romaji.charAt(0) + next.romaji;
            }
        }
    }

    private static boolean adjacentWithoutHardBoundary(Entry left, Entry right) {
        return adjacent(left, right) && !right.hardBoundaryBefore;
    }

    /** Inferred-soft whitespace is absent from the analyzed text, so it does not separate tokens. */
    private static boolean adjacent(Entry left, Entry right) {
        return left != null && right != null && left.analysisEnd == right.analysisStart;
    }

    private static boolean isPunctuationChar(char c) {
        switch (c) {
            case '。': case '、': case '？': case '！': case '…': case '・':
            case '「': case '」': case '『': case '』': case '（': case '）':
            case '(': case ')': case '.': case '?': case '!': case ',':
                return true;
            default:
                return false;
        }
    }

    private static boolean isPunctuationSurface(String surface) {
        if (surface == null || surface.isEmpty()) return false;
        for (int i = 0, n = surface.length(); i < n; i++) {
            if (!isPunctuationChar(surface.charAt(i))) return false;
        }
        return true;
    }

    private static boolean isPunctuationOrSpaceSurface(String surface) {
        if (surface == null || surface.isEmpty()) return false;
        for (int i = 0, n = surface.length(); i < n; i++) {
            char c = surface.charAt(i);
            if (!isPunctuationChar(c) && c != ' ' && c != '\t' && c != '\n' && c != '\r' && c != '\f' && c != '\u000B') {
                return false;
            }
        }
        return true;
    }

    private static final class IchiFollowingAllomorph {
        final String surface;
        final String[] inputKana;
        final String outputKana;
        final String[] pos1;

        IchiFollowingAllomorph(String surface, String[] inputKana, String outputKana, String[] pos1) {
            this.surface = surface;
            this.inputKana = inputKana;
            this.outputKana = outputKana;
            this.pos1 = pos1;
        }
    }

    private static final IchiFollowingAllomorph[] ICHI_FOLLOWING_ALLOMORPHS = {
            new IchiFollowingAllomorph("冊", new String[]{"さつ"}, "さつ", new String[]{"接尾辞"}),
            new IchiFollowingAllomorph("等", new String[]{"とう"}, "とう", new String[]{"名詞", "接尾辞"}),
            new IchiFollowingAllomorph("着", new String[]{"ちゃく"}, "ちゃく", new String[]{"名詞", "接尾辞"}),
            new IchiFollowingAllomorph("本", new String[]{"ほん", "ぽん"}, "ぽん", new String[]{"接尾辞"}),
            new IchiFollowingAllomorph("杯", new String[]{"はい", "ばい", "ぱい"}, "ぱい", new String[]{"名詞", "接尾辞"}),
            new IchiFollowingAllomorph("匹", new String[]{"ひき", "びき", "ぴき"}, "ぴき", new String[]{"接尾辞"})
    };

    private static IchiFollowingAllomorph ichiFollowingAllomorph(Entry entry) {
        if (entry == null || entry.token == null) return null;
        String pos1 = safe(entry.token.getPartOfSpeechLevel1());
        for (IchiFollowingAllomorph item : ICHI_FOLLOWING_ALLOMORPHS) {
            if (!item.surface.equals(entry.surface) || !contains(item.inputKana, entry.readingKana)
                    || !contains(item.pos1, pos1)) continue;
            return item;
        }
        return null;
    }

    private static boolean contains(String[] values, String value) {
        if (values == null) return false;
        for (String item : values) if (item.equals(value)) return true;
        return false;
    }

    private static boolean isSmallKanaOnly(String kana) {
        return kana != null && kana.length() == 1 && "ぁぃぅぇぉゅ".indexOf(kana.charAt(0)) >= 0;
    }

    private static boolean startsWithKRow(String kana) {
        return !isBlank(kana)
                && ("かきくけこカキクケコ".indexOf(kana.charAt(0)) >= 0);
    }

    public static String romanizeChinesePinyinLine(String text) {
        return romanizeChinesePinyinLine(text, false);
    }

    public static String romanizeChinesePinyinLine(String text, boolean tones) {
        return romanizeChineseLine(text, "pinyin", tones, ChineseOutputStyle.CANONICAL);
    }

    static String formatAuthoredPinyin(String numbered, boolean tones) {
        if (tones && numbered.startsWith("ê")) {
            int tone = numbered.charAt(numbered.length() - 1) - '0';
            String mark = tone == 1 ? "\u0304" : tone == 2 ? "\u0301"
                    : tone == 3 ? "\u030c" : tone == 4 ? "\u0300" : "";
            return Normalizer.normalize("ê" + mark, Normalizer.Form.NFC);
        }
        return tones ? numberedPinyinToToneMark(numbered) : stripPinyinToneNumber(numbered);
    }

    private static String romanizeChinesePinyinBase(String text, boolean tones) {
        if (isBlank(text)) return text;
        PinyinTrieNode phrases = pinyinPhraseTrie();
        StringBuilder out = new StringBuilder(text.length() * 5);
        boolean lastWasPinyin = false;
        int len = text.length();
        for (int i = 0; i < len; ) {
            PinyinTrieNode matchedNode = null;
            int matchedEnd = i;
            PinyinTrieNode cursor = phrases;
            for (int j = i; j < len; ) {
                int cp = text.codePointAt(j);
                cursor = cursor.step(cp);
                if (cursor == null) break;
                j += Character.charCount(cp);
                if (cursor.reading != null) {
                    matchedNode = cursor;
                    matchedEnd = j;
                }
            }
            if (matchedNode != null) {
                if (out.length() > 0 && lastWasPinyin) out.append(' ');
                out.append(matchedNode.formatted(tones));
                lastWasPinyin = true;
                i = matchedEnd;
                continue;
            }

            int cp = text.codePointAt(i);
            String part = Character.charCount(cp) == 1 ? lookupSinglePinyin((char) cp, tones) : null;
            if (part != null) {
                if (out.length() > 0 && lastWasPinyin) out.append(' ');
                out.append(part);
                lastWasPinyin = true;
            } else {
                out.appendCodePoint(cp);
                lastWasPinyin = false;
            }
            i += Character.charCount(cp);
        }
        return normalizeSpaces(out.toString());
    }

    private static String lookupSinglePinyin(char ch, boolean tones) {
        int idx = ch - PINYIN_CACHE_START;
        String[] cache = tones ? PINYIN_CHAR_TONED : PINYIN_CHAR_PLAIN;
        if (idx >= 0 && idx < cache.length) {
            String cached = cache[idx];
            if (cached != null) return cached.isEmpty() ? null : cached;
        }
        String part = null;
        try {
            String[] values = PinyinHelper.toHanyuPinyinStringArray(
                    ch, tones ? PINYIN_FORMAT_TONED : PINYIN_FORMAT);
            if (values != null && values.length > 0) part = values[0];
        } catch (Throwable ignored) {
        }
        if (idx >= 0 && idx < cache.length) {
            cache[idx] = part == null ? "" : part;
        }
        return part;
    }

    /** Longest-match phrase ranges for display wrapping. These ranges never change timing owners. */
    public static List<int[]> chineseLayoutRanges(String text) {
        ArrayList<int[]> out = new ArrayList<>();
        if (isBlank(text)) return out;
        PinyinTrieNode phrases = pinyinPhraseTrie();
        for (int i = 0; i < text.length();) {
            int cp = text.codePointAt(i);
            if (Character.isWhitespace(cp)) {
                i += Character.charCount(cp);
                continue;
            }
            PinyinPhraseMatch phrase = matchPinyinPhrase(phrases, text, i);
            int end = phrase == null ? i + Character.charCount(cp) : phrase.endIndex;
            out.add(new int[]{i, end});
            i = end;
        }
        return out;
    }

    private static PinyinTrieNode pinyinPhraseTrie() {
        PinyinTrieNode local = pinyinPhraseTrie;
        if (local != null) return local;
        synchronized (SpicyJapaneseChineseProcessor.class) {
            if (pinyinPhraseTrie == null) pinyinPhraseTrie = buildPinyinPhraseTrie();
            return pinyinPhraseTrie;
        }
    }

    private static PinyinTrieNode buildPinyinPhraseTrie() {
        PinyinBuilderNode root = new PinyinBuilderNode();
        String data = PinyinPhraseData.data();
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
                    PinyinBuilderNode node = root;
                    for (int i = pos; i < eq; ) {
                        int cp = data.codePointAt(i);
                        if (node.children == null) node.children = new HashMap<>(4);
                        PinyinBuilderNode next = node.children.get(cp);
                        if (next == null) {
                            next = new PinyinBuilderNode();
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

    private static PinyinPhraseMatch matchPinyinPhrase(PinyinTrieNode root, String text, int startIndex) {
        PinyinTrieNode node = root;
        PinyinTrieNode matched = null;
        int readingEnd = startIndex;
        for (int i = startIndex; i < text.length();) {
            int cp = text.codePointAt(i);
            node = node.step(cp);
            if (node == null) break;
            i += Character.charCount(cp);
            if (node.reading != null) {
                matched = node;
                readingEnd = i;
            }
        }
        return matched == null ? null : new PinyinPhraseMatch(readingEnd, matched);
    }

    private static String formatNumberedPinyinPhrase(String reading, boolean tones) {
        if (isBlank(reading)) return "";
        int len = reading.length();
        StringBuilder out = new StringBuilder(len);
        int i = 0;
        while (i < len) {
            while (i < len && Character.isWhitespace(reading.charAt(i))) i++;
            if (i >= len) break;
            int start = i;
            while (i < len && !Character.isWhitespace(reading.charAt(i))) i++;
            if (out.length() > 0) out.append(' ');
            if (tones) {
                out.append(numberedPinyinToToneMark(reading.substring(start, i)));
            } else {
                int end = i;
                if (end > start) {
                    char last = reading.charAt(end - 1);
                    if (last >= '1' && last <= '5') end--;
                }
                out.append(reading, start, end);
            }
        }
        return out.toString();
    }

    private static String stripPinyinToneNumber(String syllable) {
        if (syllable == null || syllable.isEmpty()) return syllable == null ? "" : syllable;
        int last = syllable.length() - 1;
        char c = syllable.charAt(last);
        return (c >= '1' && c <= '5') ? syllable.substring(0, last) : syllable;
    }

    private static String numberedPinyinToToneMark(String syllable) {
        if (isBlank(syllable)) return "";
        int tone = 5;
        int last = syllable.length() - 1;
        if (last >= 0) {
            char c = syllable.charAt(last);
            if (c >= '1' && c <= '5') {
                tone = c - '0';
                syllable = syllable.substring(0, last);
            }
        }
        syllable = syllable.replace('v', 'ü').replace('V', 'Ü');
        if (tone <= 0 || tone >= 5) return syllable;

        int markIndex = pinyinToneMarkIndex(syllable);
        if (markIndex < 0) return syllable;
        char marked = toneMarkedVowel(syllable.charAt(markIndex), tone);
        if (marked == 0) return syllable;
        return syllable.substring(0, markIndex) + marked + syllable.substring(markIndex + 1);
    }

    private static int pinyinToneMarkIndex(String syllable) {
        int a = indexOfAny(syllable, "aA");
        if (a >= 0) return a;
        int e = indexOfAny(syllable, "eE");
        if (e >= 0) return e;
        int ou = syllable.indexOf("ou");
        if (ou >= 0) return ou;
        int oU = syllable.indexOf("Ou");
        if (oU >= 0) return oU;
        for (int i = syllable.length() - 1; i >= 0; i--) {
            char c = syllable.charAt(i);
            if ("iIuUüÜoO".indexOf(c) >= 0) return i;
        }
        return -1;
    }

    private static int indexOfAny(String value, String chars) {
        for (int i = 0; i < value.length(); i++) {
            if (chars.indexOf(value.charAt(i)) >= 0) return i;
        }
        return -1;
    }

    private static char toneMarkedVowel(char vowel, int tone) {
        switch (vowel) {
            case 'a': return "āáǎà".charAt(tone - 1);
            case 'e': return "ēéěè".charAt(tone - 1);
            case 'i': return "īíǐì".charAt(tone - 1);
            case 'o': return "ōóǒò".charAt(tone - 1);
            case 'u': return "ūúǔù".charAt(tone - 1);
            case 'ü': return "ǖǘǚǜ".charAt(tone - 1);
            case 'A': return "ĀÁǍÀ".charAt(tone - 1);
            case 'E': return "ĒÉĚÈ".charAt(tone - 1);
            case 'I': return "ĪÍǏÌ".charAt(tone - 1);
            case 'O': return "ŌÓǑÒ".charAt(tone - 1);
            case 'U': return "ŪÚǓÙ".charAt(tone - 1);
            case 'Ü': return "ǕǗǙǛ".charAt(tone - 1);
            default: return 0;
        }
    }

    private static String buildRomaji(List<Entry> entries) {
        StringBuilder out = new StringBuilder();
        boolean authored = false;
        boolean bounded = false;
        for (int i = 0; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            Entry previous = i > 0 ? entries.get(i - 1) : null;
            // A boundary in front of a silent token (lone っ, or 人 in 1人) still separates its
            // neighbours.
            authored |= hasAuthoredWhitespaceBefore(entry, previous);
            bounded |= authored || (previous != null && entry.hardBoundaryBefore);
            if (isBlank(entry.romaji)) continue;
            appendToken(out, entry.romaji, !bounded && shouldNoSpaceBefore(entry, previous), authored);
            authored = false;
            bounded = false;
        }
        return normalizeSpaces(out.toString());
    }

    private static boolean hasAuthoredWhitespaceBefore(Entry entry, Entry previous) {
        if (entry == null || previous == null || adjacent(previous, entry) || entry.sourceText == null
                || previous.end < 0 || entry.start <= previous.end
                || entry.start > entry.sourceText.length()) return false;
        String gap = entry.sourceText.substring(previous.end, entry.start);
        return !gap.isEmpty() && gap.trim().isEmpty();
    }

    private static List<FuriganaSegment> buildFurigana(String lineText, List<Entry> entries) {
        return buildFurigana(lineText, entries, null);
    }

    private static List<FuriganaSegment> buildFurigana(String lineText, List<Entry> entries, List<FuriganaSegment> provider) {
        List<FuriganaSegment> out = new ArrayList<>();
        for (int entryIndex = 0; entryIndex < entries.size(); entryIndex++) {
            Entry entry = entries.get(entryIndex);
            if (isBlank(entry.readingKana)) continue;
            if (entryIndex + 1 < entries.size()) {
                Entry next = entries.get(entryIndex + 1);
                if ("上".equals(entry.surface) && "目遣い".equals(next.surface)
                        && "うわめ".equals(entry.readingKana) && "つかい".equals(next.readingKana)
                        && adjacentWithoutHardBoundary(entry, next)) {
                    out.add(new FuriganaSegment(entry.start, entry.start + 1, "うわ"));
                    out.add(new FuriganaSegment(entry.start + 1, entry.start + 2, "め"));
                    out.add(new FuriganaSegment(entry.start + 2, entry.start + 3, "つか"));
                    entryIndex += 1;
                    continue;
                }
            }
            int groupEnd = readingGroupEnd(entries, entryIndex);
            if (groupEnd > entryIndex && shouldRenderGroupedNumericRuby(entries, entryIndex, groupEnd)) {
                StringBuilder groupedKana = new StringBuilder();
                for (int i = entryIndex; i <= groupEnd; i++) groupedKana.append(safe(entries.get(i).readingKana));
                out.add(new FuriganaSegment(entry.start, entries.get(groupEnd).end, groupedKana.toString()));
                entryIndex = groupEnd;
                continue;
            }
            if (entry.providerValidated && provider != null) {
                for (FuriganaSegment segment : provider) {
                    if (segment != null && segment.start >= entry.start && segment.end <= entry.end) {
                        out.add(new FuriganaSegment(segment.start, segment.end, Kana.toHiragana(segment.reading)));
                    }
                }
                continue;
            }
            List<TokenFuriganaReading> tokenSegments = kanaReadingSegments(entry.surface, entry.readingKana);
            for (TokenFuriganaReading segment : tokenSegments) {
                if (isBlank(segment.text)) continue;
                int start = Math.max(0, Math.min(lineText.length(), displayStart(entry, segment.targetStart)));
                int end = Math.max(start + 1, Math.min(lineText.length(), displayEnd(entry, segment.targetEnd)));
                out.add(new FuriganaSegment(start, end, segment.text));
            }
        }
        return out;
    }

    private static int readingGroupEnd(List<Entry> entries, int start) {
        if (entries == null || start < 0 || start >= entries.size()) return start;
        String groupId = entries.get(start).readingGroupId;
        if (isBlank(groupId)) return start;
        int end = start;
        while (end + 1 < entries.size() && groupId.equals(entries.get(end + 1).readingGroupId)) end++;
        return end;
    }

    private static boolean shouldRenderGroupedNumericRuby(List<Entry> entries, int start, int end) {
        boolean hasDigit = false;
        boolean hasKanji = false;
        for (int i = start; i <= end; i++) {
            String surface = safe(entries.get(i).surface);
            for (int offset = 0; offset < surface.length();) {
                int cp = surface.codePointAt(offset);
                hasDigit |= Character.isDigit(cp);
                hasKanji |= (cp >= 0x3400 && cp <= 0x4DBF) || (cp >= 0x4E00 && cp <= 0x9FFF) || cp == 0x3005;
                offset += Character.charCount(cp);
            }
        }
        return hasDigit && hasKanji;
    }

    private static int displayStart(Entry entry, int tokenOffset) {
        if (entry == null || entry.analysisText == null) return entry == null ? 0 : entry.start + tokenOffset;
        int analysisOffset = Math.max(entry.analysisStart, Math.min(entry.analysisEnd, entry.analysisStart + tokenOffset));
        return entry.analysisText.originalStart(analysisOffset);
    }

    private static int displayEnd(Entry entry, int tokenOffset) {
        if (entry == null || entry.analysisText == null) return entry == null ? 0 : entry.start + tokenOffset;
        int analysisOffset = Math.max(entry.analysisStart, Math.min(entry.analysisEnd, entry.analysisStart + tokenOffset));
        return entry.analysisText.originalEnd(analysisOffset);
    }

    /**
     * Furigana alignment: anchor the kana characters of the surface (okurigana)
     * against the reading, and give each contiguous kanji run ONE segment spanning
     * the whole run (jukugo ruby) — the kuroshiro approach. Never split a reading
     * across the kanji of a compound by guesswork.
     */
    private static boolean containsKanjiCodePoint(String text) {
        if (text == null) return false;
        for (int i = 0, n = text.length(); i < n; ) {
            int cp = text.codePointAt(i);
            if (isRubyBase(cp)) return true;
            i += Character.charCount(cp);
        }
        return false;
    }

    private static List<TokenFuriganaReading> kanaReadingSegments(String surface, String kana) {
        if (isBlank(kana) || "*".equals(kana)) return Collections.emptyList();

        List<TokenFuriganaReading> dictionary = jmdictFuriganaSegments(surface, kana);
        if (dictionary != null) return dictionary;

        if (!containsKanjiCodePoint(surface)) return Collections.emptyList();

        ArrayList<TokenFuriganaReading> segments = new ArrayList<>(2);
        String normalizedSurface = Kana.toHiragana(surface);
        int sLen = normalizedSurface.length();
        int[] cps = new int[normalizedSurface.codePointCount(0, sLen)];
        for (int i = 0, p = 0; p < cps.length; p++) {
            int cp = normalizedSurface.codePointAt(i);
            cps[p] = cp;
            i += Character.charCount(cp);
        }

        String spokenSurface = spokenKey(cps);
        String spokenKana = spokenKey(kana.codePoints().toArray());
        int kanaCursor = 0;
        int charIndex = 0;
        int kLen = kana.length();
        while (charIndex < cps.length) {
            int cp = cps[charIndex];
            if (isRubyKana(cp)) {
                if (kanaCursor < kLen && spokenKana.charAt(kanaCursor) == spokenSurface.charAt(charIndex)) kanaCursor++;
                charIndex++;
                continue;
            }
            if (!isRubyBase(cp)) {
                charIndex++;
                continue;
            }

            int start = charIndex;
            while (charIndex < cps.length && isRubyBase(cps[charIndex])) charIndex++;
            int end = charIndex;
            StringBuilder followingKana = null;
            for (int i = charIndex; i < cps.length; i++) {
                int fcp = cps[i];
                if (isRubyKana(fcp)) {
                    if (followingKana == null) followingKana = new StringBuilder(4);
                    followingKana.append((char) fcp);
                } else {
                    break;
                }
            }
            int readingStart = kanaCursor;
            if (followingKana != null && followingKana.length() > 0) {
                int runEnd = end + followingKana.length();
                boolean trailing = runEnd == cps.length;
                int nextIndex = okuriganaAnchorIndex(kana, kanaCursor, followingKana.toString(), trailing);
                if (nextIndex < 0) {
                    nextIndex = okuriganaAnchorIndex(
                            spokenKana, kanaCursor, spokenSurface.substring(end, runEnd), trailing);
                }
                kanaCursor = nextIndex >= 0 ? nextIndex : kLen;
            } else {
                kanaCursor = kLen;
            }
            String part = kana.substring(Math.min(readingStart, kLen), Math.min(kanaCursor, kLen));
            if (isBlank(part)) continue;
            segments.add(new TokenFuriganaReading(part, start, end));
        }
        return segments;
    }

    private static boolean isRubyKana(int cp) {
        return ((cp >= 0x3040 && cp <= 0x309F) || cp == 'ー') && !isRubyBase(cp);
    }

    /** Characters that carry ruby: Han plus 〆, 〇 and the counter marks ゕ/ゖ. */
    private static boolean isRubyBase(int cp) {
        return isCjkCodePoint(cp) || cp == '〆' || cp == '〇' || cp == 'ゕ' || cp == 'ゖ';
    }

    /**
     * One character per code point, under which an authored kana matches the way the reading
     * spells it (或いは is あるいわ, a long mark is its vowel).
     */
    private static String spokenKey(int[] codePoints) {
        StringBuilder out = new StringBuilder(codePoints.length);
        for (int cp : codePoints) {
            char c = Character.isBmpCodePoint(cp) ? (char) cp : '\uFFFD';
            if (c == 'ー') {
                int vowel = "aiueo".indexOf(lastVowel(out.toString()));
                if (vowel >= 0) c = "あいうえう".charAt(vowel);
            } else if (c == 'は') {
                c = 'わ';
            } else if (c == 'へ') {
                c = 'え';
            } else if (c == 'を') {
                c = 'お';
            }
            out.append(c);
        }
        return out.toString();
    }

    private static List<TokenFuriganaReading> jmdictFuriganaSegments(String surface, String kana) {
        FuriganaTable data = JapaneseReadingEngine.shared().jmdictFurigana();
        if (data.isEmpty()) return null;
        List<FuriganaSegment> segments = data.lookupPair(surface, kana);
        if (segments == null) return null;
        ArrayList<TokenFuriganaReading> out = new ArrayList<>(segments.size());
        for (int i = 0, n = segments.size(); i < n; i++) {
            FuriganaSegment segment = segments.get(i);
            out.add(new TokenFuriganaReading(segment.reading, segment.start, segment.end));
        }
        return out;
    }

    static List<FuriganaSegment> kanaReadingSegmentsForTest(String surface, String kana) {
        JapaneseReadingEngine engine = JapaneseReadingEngine.shared();
        engine.beginUse();
        try {
            return toFuriganaSegments(kanaReadingSegments(surface, kana));
        } finally {
            engine.endUse();
        }
    }

    static List<FuriganaSegment> parseJmdictSpanSpecForTest(String spec) {
        return JapaneseReadingEngine.parseJmdictSpanSpec(spec);
    }

    private static List<FuriganaSegment> toFuriganaSegments(List<TokenFuriganaReading> segments) {
        ArrayList<FuriganaSegment> out = new ArrayList<>();
        for (TokenFuriganaReading segment : segments) {
            out.add(new FuriganaSegment(segment.targetStart, segment.targetEnd, segment.text));
        }
        return out;
    }

    private static int okuriganaAnchorIndex(String kana, int kanaCursor, String okurigana, boolean trailing) {
        if (isBlank(kana) || isBlank(okurigana)) return -1;
        int safeCursor = Math.max(0, Math.min(kanaCursor, kana.length()));
        if (trailing && kana.substring(safeCursor).endsWith(okurigana)) return kana.length() - okurigana.length();
        // Kana between two kanji runs belongs to the first place it can follow the first run.
        int internal = trailing ? -1 : kana.indexOf(okurigana, safeCursor + 1);
        if (internal >= 0) return internal;
        int fallback = kana.lastIndexOf(okurigana);
        return fallback >= safeCursor ? fallback : -1;
    }

    /**
     * Approximate romaji for a syllable-boundary slice through the middle of a
     * token. Distributes the kanji-run reading evenly across its kanji — an
     * approximation used ONLY for karaoke syllable mapping, never for displayed
     * furigana.
     */
    private static String romanizeEntrySlice(Entry entry, int start, int end) {
        if (entry == null || isBlank(entry.surface) || isBlank(entry.readingKana)) return "";
        List<String> chars = codePoints(entry.surface);
        int safeStart = Math.max(0, Math.min(start, chars.size()));
        int safeEnd = Math.max(safeStart, Math.min(end, chars.size()));
        if (safeStart >= safeEnd) return "";

        List<String> perChar = perCharKanaApproximation(entry.surface, entry.readingKana);
        StringBuilder out = new StringBuilder();
        for (int i = safeStart; i < safeEnd && i < perChar.size(); i++) {
            String reading = perChar.get(i);
            if (isBlank(reading)) continue;
            String romaji = romanizeKana(reading);
            if (!isBlank(romaji)) out.append(romaji);
        }
        return normalizeSpaces(out.toString());
    }

    private static List<String> perCharKanaApproximation(String surface, String kana) {
        List<String> chars = codePoints(Kana.toHiragana(surface));
        ArrayList<String> out = new ArrayList<>();
        for (int i = 0; i < chars.size(); i++) out.add("");
        List<TokenFuriganaReading> segments = kanaReadingSegments(surface, kana);
        int segIndex = 0;
        for (int i = 0; i < chars.size(); i++) {
            String ch = chars.get(i);
            if (isKanaChar(ch)) {
                out.set(i, ch);
                continue;
            }
            while (segIndex < segments.size() && segments.get(segIndex).targetEnd <= i) segIndex++;
            if (segIndex < segments.size()) {
                TokenFuriganaReading seg = segments.get(segIndex);
                if (seg.targetStart <= i && i < seg.targetEnd) {
                    List<String> split = splitKanaEvenly(seg.text, seg.targetEnd - seg.targetStart);
                    int offset = i - seg.targetStart;
                    if (offset < split.size()) out.set(i, split.get(offset));
                }
            }
        }
        return out;
    }

    private static void appendToken(StringBuilder out, String romaji, boolean noSpaceBefore) {
        appendToken(out, romaji, noSpaceBefore, false);
    }

    private static void appendToken(StringBuilder out, String romaji, boolean noSpaceBefore,
                                    boolean forceSpaceBefore) {
        if (isBlank(romaji)) return;
        if (out.length() > 0 && !noSpaceBefore
                && (forceSpaceBefore || needsSpace(out, romaji))) out.append(' ');
        out.append(romaji);
    }

    private static boolean shouldNoSpaceBefore(Entry entry, Entry prevEntry) {
        if (prevEntry != null && (entry.hardBoundaryBefore
                || hasAuthoredWhitespaceBefore(entry, prevEntry))) return false;
        if (prevEntry != null && "ー".equals(entry.surface) && adjacent(prevEntry, entry)) return true;
        if (prevEntry != null && !isBlank(entry.readingGroupId)
                && entry.readingGroupId.equals(prevEntry.readingGroupId)) return true;
        if (prevEntry != null && !isBlank(entry.projectionGroupId)
                && entry.projectionGroupId.equals(prevEntry.projectionGroupId)) return true;
        if (isPunctuationOrSpaceSurface(entry.surface)) return true;
        if (shouldMergeNonJapaneseAscii(entry, prevEntry)) return true;
        if (shouldMergeJapaneseVerbContinuation(entry, prevEntry)) return true;
        if (shouldMergeDatte(entry, prevEntry)) return true;
        if (shouldMergeMekuSuffix(entry, prevEntry)) return true;
        if (shouldMergeFillerContinuation(entry, prevEntry)) return true;
        return entry.romaji != null && entry.romaji.length() == 1 && !Character.isLetterOrDigit(entry.romaji.charAt(0));
    }

    private static boolean shouldMergeFillerContinuation(Entry entry, Entry prevEntry) {
        if (entry == null || prevEntry == null || entry.token == null || prevEntry.token == null) return false;
        if (!adjacent(prevEntry, entry)) return false;
        return "感動詞".equals(safe(entry.token.getPartOfSpeechLevel1()))
                && "フィラー".equals(safe(entry.token.getPartOfSpeechLevel2()))
                && "感動詞".equals(safe(prevEntry.token.getPartOfSpeechLevel1()))
                && "フィラー".equals(safe(prevEntry.token.getPartOfSpeechLevel2()));
    }

    /** UniDic splits colloquial だって as copular だ + adverbial particle って. */
    private static boolean shouldMergeDatte(Entry entry, Entry prevEntry) {
        if (entry == null || prevEntry == null || entry.token == null || prevEntry.token == null) return false;
        if (!adjacent(prevEntry, entry)) return false;
        return "だ".equals(prevEntry.surface)
                && "助動詞".equals(safe(prevEntry.token.getPartOfSpeechLevel1()))
                && "って".equals(entry.surface)
                && "助詞".equals(safe(entry.token.getPartOfSpeechLevel1()))
                && "副助詞".equals(safe(entry.token.getPartOfSpeechLevel2()));
    }

    /**
     * The derivational suffix めく (謎めく, 春めく, 響めく) never stands alone;
     * bind it to its adjacent noun stem so split tokenizations read as one word
     * (doyomeki), matching single-token forms like 煌めき (kirameki).
     */
    private static boolean shouldMergeMekuSuffix(Entry entry, Entry prevEntry) {
        if (entry.token == null || prevEntry == null || prevEntry.token == null) return false;
        if (!adjacent(prevEntry, entry)) return false;
        return "接尾辞".equals(safe(entry.token.getPartOfSpeechLevel1()))
                && "めく".equals(safe(entry.token.getLemma()))
                && "名詞".equals(safe(prevEntry.token.getPartOfSpeechLevel1()));
    }

    private static boolean shouldMergeNonJapaneseAscii(Entry entry, Entry prevEntry) {
        if (entry == null || prevEntry == null) return false;
        if (!adjacent(prevEntry, entry)) return false;
        return isNonJapaneseAscii(entry.surface) && isNonJapaneseAscii(prevEntry.surface);
    }

    private static boolean isNonJapaneseAscii(String value) {
        if (isBlank(value) || SpicyTextDetection.itemJapaneseTest(value)) return false;
        for (int i = 0; i < value.length(); i++) {
            if (value.charAt(i) > 0x7F || Character.isWhitespace(value.charAt(i))) return false;
        }
        return true;
    }

    /**
     * Word-joining: verb stems bind their auxiliaries and conjunctive particles
     * (生き+て+いく → ikiteiku) — POS-sequence checks in the cutlet style, not
     * conjugation rules; the dictionary already did the conjugating.
     */
    private static boolean shouldMergeJapaneseVerbContinuation(Entry entry, Entry prevEntry) {
        if (entry.token == null || prevEntry == null || prevEntry.token == null) return false;
        String prevPos1 = safe(prevEntry.token.getPartOfSpeechLevel1());
        String prevPos2 = safe(prevEntry.token.getPartOfSpeechLevel2());
        String pos1 = safe(entry.token.getPartOfSpeechLevel1());
        String pos2 = safe(entry.token.getPartOfSpeechLevel2());
        boolean prevVerbLike = "動詞".equals(prevPos1) || "助動詞".equals(prevPos1) || "接続助詞".equals(prevPos2);
        if (!prevVerbLike) return false;
        if ("動詞".equals(pos1) && "非自立可能".equals(pos2)) return true;
        if ("助詞".equals(pos1) && "接続助詞".equals(pos2)) return true;
        if ("助動詞".equals(pos1)) {
            // です/でしょう/だろう read as standalone words in romaji (fork rule).
            String surface = entry.surface;
            if (surface.startsWith("でしょ") || surface.startsWith("です") || surface.startsWith("だろ")) return false;
            return true;
        }
        return false;
    }

    private static boolean needsSpace(StringBuilder out, String romaji) {
        char last = out.charAt(out.length() - 1);
        char first = romaji.charAt(0);
        return Character.isLetterOrDigit(last) && Character.isLetterOrDigit(first);
    }

    private static boolean startsWithConsonant(String value) {
        if (isBlank(value)) return false;
        char c = Character.toLowerCase(value.charAt(0));
        return c >= 'a' && c <= 'z' && "aeioun".indexOf(c) < 0;
    }

    private static boolean isLicensedForeignKatakanaPair(String kana) {
        switch (safe(kana)) {
            case "ファ": case "フィ": case "フェ": case "フォ":
            case "ティ": case "ディ": case "トゥ": case "ドゥ":
            case "テュ": case "デュ": case "フュ": case "ヴュ": case "イェ":
            case "クァ": case "クィ": case "クェ": case "クォ": case "グァ":
            case "ウィ": case "ウェ": case "ウォ":
            case "ツァ": case "ツィ": case "ツェ": case "ツォ":
            case "シェ": case "ジェ": case "チェ":
            case "ヴァ": case "ヴィ": case "ヴェ": case "ヴォ":
                return true;
            default:
                return false;
        }
    }

    private static boolean isLicensedForeignHiraganaPair(String kana) {
        switch (safe(kana)) {
            case "ふぁ": case "ふぃ": case "ふぇ": case "ふぉ":
            case "てぃ": case "でぃ": case "とぅ": case "どぅ":
            case "てゅ": case "でゅ": case "ふゅ": case "ゔゅ": case "いぇ":
            case "くぁ": case "くぃ": case "くぇ": case "くぉ": case "ぐぁ":
            case "うぃ": case "うぇ": case "うぉ":
            case "つぁ": case "つぃ": case "つぇ": case "つぉ":
            case "しぇ": case "じぇ": case "ちぇ":
            case "ゔぁ": case "ゔぃ": case "ゔぇ": case "ゔぉ":
                return true;
            default:
                return false;
        }
    }

    private static boolean allowsForeignKanaContraction(String surface) {
        if (isBlank(surface)) return true;
        for (int i = 0; i < surface.length(); i++) {
            char c = surface.charAt(i);
            if (c >= 'ァ' && c <= 'ヶ') return true;
        }
        return false;
    }

    private static boolean isKanaOnly(String value) {
        if (isBlank(value)) return false;
        for (int i = 0; i < value.length(); ) {
            int cp = value.codePointAt(i);
            if (!((cp >= 0x3040 && cp <= 0x30FF) || cp == 'ー')) return false;
            i += Character.charCount(cp);
        }
        return true;
    }

    private static boolean isKatakanaOnly(String value) {
        if (isBlank(value)) return false;
        for (int i = 0; i < value.length(); ) {
            int cp = value.codePointAt(i);
            if (!((cp >= 0x30A0 && cp <= 0x30FF) || cp == 'ー')) return false;
            i += Character.charCount(cp);
        }
        return true;
    }

    private static boolean isKanjiChar(String value) {
        if (isBlank(value)) return false;
        int cp = value.codePointAt(0);
        return (cp >= 0x3400 && cp <= 0x4DBF) || (cp >= 0x4E00 && cp <= 0x9FFF) || cp == 0x3005;
    }

    private static boolean isKanaChar(String value) {
        if (isBlank(value)) return false;
        int cp = value.codePointAt(0);
        return (cp >= 0x3040 && cp <= 0x309F) || cp == 'ー';
    }

    private static Tokenizer tokenizer() {
        return JapaneseReadingEngine.shared().tokenizer();
    }

    /**
     * Releases the tokenizer and JMdict tables. Persistent reading artifacts on disk stay; the next
     * Japanese analysis reloads lazily.
     */
    /**
     * Application context, forwarded to the reading engine so the UniDic tables can be served
     * from a mapped file instead of the Java heap. Safe to call more than once.
     */
    public static void attachContext(android.content.Context context) {
        JapaneseReadingEngine.attachContext(context);
        LanguageModelPack.attachContext(context);
    }

    public static void trimMemory() {
        JapaneseReadingEngine.shared().trimMemory();
    }


    private static List<String> splitKanaEvenly(String kana, int count) {
        List<String> morae = splitKanaMorae(kana);
        ArrayList<String> chunks = new ArrayList<>();
        int cursor = 0;
        for (int i = 0; i < count; i++) {
            int remainingMorae = morae.size() - cursor;
            int remainingSlots = count - i;
            int take = Math.max(1, (int) Math.ceil((double) remainingMorae / (double) remainingSlots));
            StringBuilder part = new StringBuilder();
            for (int j = 0; j < take && cursor + j < morae.size(); j++) part.append(morae.get(cursor + j));
            chunks.add(part.toString());
            cursor += take;
        }
        return chunks;
    }

    private static List<String> splitKanaMorae(String kana) {
        ArrayList<String> morae = new ArrayList<>();
        for (String ch : codePoints(kana)) {
            if (!morae.isEmpty() && ch.length() == 1 && smallKanaSlot(ch.charAt(0)) >= 0) {
                int last = morae.size() - 1;
                morae.set(last, morae.get(last) + ch);
            } else {
                morae.add(ch);
            }
        }
        return morae;
    }

    private static int smallKanaSlot(char c) {
        switch (c) {
            case 'ゃ': return 0;
            case 'ゅ': return 1;
            case 'ょ': return 2;
            case 'ぁ': return 3;
            case 'ぃ': return 4;
            case 'ぅ': return 5;
            case 'ぇ': return 6;
            case 'ぉ': return 7;
            default: return -1;
        }
    }

    private static List<String> codePoints(String value) {
        ArrayList<String> out = new ArrayList<>();
        for (int i = 0; i < safe(value).length(); ) {
            int cp = value.codePointAt(i);
            out.add(new String(Character.toChars(cp)));
            i += Character.charCount(cp);
        }
        return out;
    }

    private static String romanizeKana(String text) {
        return romanizeKana(text, true);
    }

    private static String romanizeKana(String text, boolean allowForeignKanaContraction) {
        if (text == null) return null;
        int len = text.length();
        StringBuilder out = new StringBuilder(len * 2);
        boolean doubleNext = false;
        boolean hasUpperOrNonAscii = false;
        for (int i = 0; i < len; i++) {
            char raw = text.charAt(i);
            char c = Kana.hiragana(raw);
            if (c == 'っ') {
                doubleNext = true;
                continue;
            }
            if (c == 'ー') {
                appendLongVowel(out);
                continue;
            }
            String mapped = null;
            int idx = c - 0x3040;
            if (idx >= 0 && idx < 96) {
                if (i + 1 < len) {
                    int slot = smallKanaSlot(Kana.hiragana(text.charAt(i + 1)));
                    if (slot >= 0) {
                        String di = HIRA_DIGRAPH[idx][slot];
                        if (di != null && (allowForeignKanaContraction || !HIRA_FOREIGN_DIGRAPH[idx][slot])) {
                            mapped = di;
                            i++;
                        }
                    }
                }
                if (mapped == null) mapped = HIRA_SINGLE[idx];
            }
            if (mapped != null) {
                if (doubleNext && startsWithConsonant(mapped)) out.append(mapped.charAt(0));
                out.append(mapped);
            } else {
                if ((raw >= 'A' && raw <= 'Z') || raw >= 0x80) hasUpperOrNonAscii = true;
                out.append(raw);
            }
            doubleNext = false;
        }
        String res = out.toString();
        return hasUpperOrNonAscii ? res.toLowerCase(Locale.ROOT) : res;
    }

    private static char normalizeKana(char c) {
        return Kana.hiragana(c);
    }

    private static void appendLongVowel(StringBuilder out) {
        for (int i = out.length() - 1; i >= 0; i--) {
            char c = Character.toLowerCase(out.charAt(i));
            if ("aeiou".indexOf(c) >= 0) {
                out.append(c);
                return;
            }
        }
    }

    private static String normalizeSpaces(String value) {
        String s = safe(value);
        int len = s.length();
        int start = 0;
        while (start < len && s.charAt(start) <= ' ') start++;
        int end = len;
        while (end > start && s.charAt(end - 1) <= ' ') end--;
        if (start >= end) return "";
        // Fast path: already trimmed with no tabs or consecutive spaces.
        boolean clean = true;
        boolean prevSpace = false;
        for (int i = start; i < end; i++) {
            char c = s.charAt(i);
            if (c == '\t') {
                clean = false;
                break;
            }
            if (c == ' ') {
                if (prevSpace) {
                    clean = false;
                    break;
                }
                prevSpace = true;
            } else {
                prevSpace = false;
            }
        }
        if (clean) return (start == 0 && end == len) ? s : s.substring(start, end);
        StringBuilder out = new StringBuilder(end - start);
        boolean inRun = false;
        for (int i = start; i < end; i++) {
            char c = s.charAt(i);
            if (c == ' ' || c == '\t') {
                if (!inRun) {
                    out.append(' ');
                    inRun = true;
                }
            } else {
                out.append(c);
                inRun = false;
            }
        }
        // Re-trim in case a collapsed tab bordered a control char <= ' '.
        int oStart = 0, oEnd = out.length();
        while (oStart < oEnd && out.charAt(oStart) <= ' ') oStart++;
        while (oEnd > oStart && out.charAt(oEnd - 1) <= ' ') oEnd--;
        return out.substring(oStart, oEnd);
    }

    private static void putKana(String kana, String romaji) {
        if (kana.length() == 1) {
            int idx = kana.charAt(0) - 0x3040;
            if (idx >= 0 && idx < 96) HIRA_SINGLE[idx] = romaji;
        } else if (kana.length() == 2) {
            int idx = kana.charAt(0) - 0x3040;
            int slot = smallKanaSlot(kana.charAt(1));
            if (idx >= 0 && idx < 96 && slot >= 0) {
                HIRA_DIGRAPH[idx][slot] = romaji;
                if (isLicensedForeignHiraganaPair(kana)) {
                    HIRA_FOREIGN_DIGRAPH[idx][slot] = true;
                }
            }
        }
    }

    private static void initKana() {
        String[][] base = {
                {"あ", "a"}, {"い", "i"}, {"う", "u"}, {"え", "e"}, {"お", "o"},
                {"か", "ka"}, {"き", "ki"}, {"く", "ku"}, {"け", "ke"}, {"こ", "ko"},
                {"さ", "sa"}, {"し", "shi"}, {"す", "su"}, {"せ", "se"}, {"そ", "so"},
                {"た", "ta"}, {"ち", "chi"}, {"つ", "tsu"}, {"て", "te"}, {"と", "to"},
                {"な", "na"}, {"に", "ni"}, {"ぬ", "nu"}, {"ね", "ne"}, {"の", "no"},
                {"は", "ha"}, {"ひ", "hi"}, {"ふ", "fu"}, {"へ", "he"}, {"ほ", "ho"},
                {"ま", "ma"}, {"み", "mi"}, {"む", "mu"}, {"め", "me"}, {"も", "mo"},
                {"や", "ya"}, {"ゆ", "yu"}, {"よ", "yo"},
                {"ら", "ra"}, {"り", "ri"}, {"る", "ru"}, {"れ", "re"}, {"ろ", "ro"},
                {"わ", "wa"}, {"を", "wo"}, {"ん", "n"},
                {"ゐ", "i"}, {"ゑ", "e"}, {"ゎ", "wa"}, {"ゕ", "ka"}, {"ゖ", "ke"},
                {"が", "ga"}, {"ぎ", "gi"}, {"ぐ", "gu"}, {"げ", "ge"}, {"ご", "go"},
                {"ざ", "za"}, {"じ", "ji"}, {"ず", "zu"}, {"ぜ", "ze"}, {"ぞ", "zo"},
                {"だ", "da"}, {"ぢ", "ji"}, {"づ", "zu"}, {"で", "de"}, {"ど", "do"},
                {"ば", "ba"}, {"び", "bi"}, {"ぶ", "bu"}, {"べ", "be"}, {"ぼ", "bo"},
                {"ぱ", "pa"}, {"ぴ", "pi"}, {"ぷ", "pu"}, {"ぺ", "pe"}, {"ぽ", "po"},
                {"ゔ", "vu"}, {"ぁ", "a"}, {"ぃ", "i"}, {"ぅ", "u"}, {"ぇ", "e"}, {"ぉ", "o"},
                {"ゃ", "ya"}, {"ゅ", "yu"}, {"ょ", "yo"},
                {"きゃ", "kya"}, {"きゅ", "kyu"}, {"きょ", "kyo"},
                {"しゃ", "sha"}, {"しゅ", "shu"}, {"しょ", "sho"},
                {"ちゃ", "cha"}, {"ちゅ", "chu"}, {"ちょ", "cho"},
                {"にゃ", "nya"}, {"にゅ", "nyu"}, {"にょ", "nyo"},
                {"ひゃ", "hya"}, {"ひゅ", "hyu"}, {"ひょ", "hyo"},
                {"みゃ", "mya"}, {"みゅ", "myu"}, {"みょ", "myo"},
                {"りゃ", "rya"}, {"りゅ", "ryu"}, {"りょ", "ryo"},
                {"ぎゃ", "gya"}, {"ぎゅ", "gyu"}, {"ぎょ", "gyo"},
                {"じゃ", "ja"}, {"じゅ", "ju"}, {"じょ", "jo"},
                {"ぢゃ", "ja"}, {"ぢゅ", "ju"}, {"ぢょ", "jo"},
                {"びゃ", "bya"}, {"びゅ", "byu"}, {"びょ", "byo"},
                {"ぴゃ", "pya"}, {"ぴゅ", "pyu"}, {"ぴょ", "pyo"},
                {"ふぁ", "fa"}, {"ふぃ", "fi"}, {"ふぇ", "fe"}, {"ふぉ", "fo"},
                {"てぃ", "ti"}, {"でぃ", "di"}, {"とぅ", "tu"}, {"どぅ", "du"},
                {"てゅ", "tyu"}, {"でゅ", "dyu"}, {"ふゅ", "fyu"}, {"ゔゅ", "vyu"}, {"いぇ", "ye"},
                {"くぁ", "kwa"}, {"くぃ", "kwi"}, {"くぇ", "kwe"}, {"くぉ", "kwo"}, {"ぐぁ", "gwa"},
                {"うぃ", "wi"}, {"うぇ", "we"}, {"うぉ", "wo"},
                {"つぁ", "tsa"}, {"つぃ", "tsi"}, {"つぇ", "tse"}, {"つぉ", "tso"},
                {"しぇ", "she"}, {"じぇ", "je"}, {"ちぇ", "che"},
                {"ゔぁ", "va"}, {"ゔぃ", "vi"}, {"ゔぇ", "ve"}, {"ゔぉ", "vo"}
        };
        for (String[] pair : base) putKana(pair[0], pair[1]);
    }

}
