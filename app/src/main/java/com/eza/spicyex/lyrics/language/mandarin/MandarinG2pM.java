package com.eza.spicyex.lyrics.language.mandarin;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pinned g2pM Mandarin reading engine (cjk-labs {@code mandarin-g2pm-model-first-v1}).
 *
 * <p>Policy, matching the pinned TypeScript port exactly:
 * <ol>
 *   <li>A 1:1 simplified shadow is used for phrase lookup and for model context when the pinned
 *       model vocabulary does not know the original code point.</li>
 *   <li>An exact whole-input phrase entry (entire normalized input is one Han run and an
 *       unambiguous phrase key) is authoritative.</li>
 *   <li>Otherwise g2pM decides characters that are polyphonic in the digest and present in the
 *       model vocabulary. Digest eligibility is keyed by the source character only: the shadow is
 *       a model-input and phrase-lookup convenience, never a source of polyphone coverage.</li>
 *   <li>The longest unambiguous phrase covering the position supplies the reading only for
 *       positions the model did not decide.</li>
 *   <li>Otherwise the character default from the pinyin-data table is used.</li>
 * </ol>
 *
 * <p>No candidate mask is applied to the model logits. Neutral selected readings stay tone 5.
 * The engine performs no I/O; the pack loader passes verified bytes. Standard Pinyin does not use
 * this engine: it stays on the plain pinyin4j package path.
 */
public final class MandarinG2pM {
    public static final String MANIFEST_SCHEMA = "cjk-labs.zh.mandarin-g2pm.manifest.v1";
    public static final String MANIFEST_FORMAT = "mandarin-g2pm-f32-v1";
    public static final String POLICY_ID = "mandarin-g2pm-model-first-v1";

    private static final Pattern NUMBERED = Pattern.compile("^([a-züê]+)([1-5])$");
    private static final String[] EMPTY_STRINGS = new String[0];

    public enum Status { READING, PASSTHROUGH, UNAVAILABLE }

    /** One code-point-aligned syllable or passthrough result. */
    public static final class Syllable {
        public final Status status;
        public final int index;
        public final String character;
        public final String normalized;
        /** Canonical numbered reading with neutral 5, or {@code null}. */
        public final String raw;
        /** {@code phrase}, {@code model}, or {@code character}, or {@code null}. */
        public final String basis;
        public final String reason;
        public final String[] candidates;
        public final int contextStart;
        public final int contextEnd;
        /** Dense 876-class logits when the model decided this position, otherwise {@code null}. */
        public final float[] logits;

        Syllable(Status status, int index, String character, String normalized, String raw,
                 String basis, String reason, String[] candidates, int contextStart, int contextEnd,
                 float[] logits) {
            this.status = status;
            this.index = index;
            this.character = character;
            this.normalized = normalized;
            this.raw = raw;
            this.basis = basis;
            this.reason = reason;
            this.candidates = candidates;
            this.contextStart = contextStart;
            this.contextEnd = contextEnd;
            this.logits = logits;
        }

        public boolean hasContext() {
            return contextStart >= 0 && contextEnd > contextStart;
        }
    }

    /** Counts for one reading line. */
    public static final class Counts {
        public int total;
        public int model;
        public int phrase;
        public int character;
        public int passthrough;
        public int unavailable;
    }

    /** One reading result, code-point aligned to {@link #input}. */
    public static final class Line {
        public final String input;
        public final String normalized;
        public final List<Syllable> syllables;
        public final Counts counts;
        public final int modelTokens;
        public final int modelPositions;

        Line(String input, String normalized, List<Syllable> syllables, Counts counts,
             int modelTokens, int modelPositions) {
            this.input = input;
            this.normalized = normalized;
            this.syllables = syllables;
            this.counts = counts;
            this.modelTokens = modelTokens;
            this.modelPositions = modelPositions;
        }
    }

    /** One pinyin-data character row. */
    public static final class CharacterEntry {
        public final String defaultReading;
        public final String[] candidates;
        public final String defaultSource;

        CharacterEntry(String defaultReading, String[] candidates, String defaultSource) {
            this.defaultReading = defaultReading;
            this.candidates = candidates;
            this.defaultSource = defaultSource;
        }
    }

    private final CharacterTable characters;
    private final DigestTable digest;
    private final PhraseTable phrases;
    private final IntIntMap shadow;
    private final int vocabularySize;
    private final IntIntMap vocabSingleCp;
    private final int unkIndex;
    private final int bosIndex;
    private final int eosIndex;
    private final String[] classes;
    private final int[] classSylIds;
    private final String[] syllableDict;
    private final String[] syllableLetters;
    private final byte[] syllableTone;
    private final G2pMModel model;
    private final int minPhraseLength;
    private final int maxPhraseLength;
    /** Max phrase length starting with each BMP char; prunes unsuccessful phrase scans. */
    private final byte[] maxPhraseByFirstChar;

    private static final int SCRATCH_MAX_CP = 256;

    private static final class LineScratch {
        int[] sourceCps = new int[64];
        int[] shapedCps = new int[64];
        boolean[] han = new boolean[64];
        int[] charEntryIds = new int[64];
        int[] digestEntryIds = new int[64];
        int[] modelTokenIds = new int[64];
        int[] fillSylIds = new int[64];
        int[] fillStart = new int[64];
        int[] fillEnd = new int[64];
        int[] modelPosIndices = new int[64];
        int[] modelIds = new int[66];
        int[] modelPositions = new int[64];
        int[] topCls = new int[64];
        int[] modelSylIdAtPos = new int[64];
        int[] bestLen = new int[64];
        int[] bestSyl = new int[64];
        boolean[] ambiguous = new boolean[64];
        int[] bestStart = new int[64];
        int[] bestFinish = new int[64];
        char[] phraseKeyBuf = new char[64];
        int[] charEnds = new int[32];
        int[] hashes = new int[32];
        final int[] singleIds = new int[3];
        final int[] singlePos = {1};
        final int[] singleCls = new int[1];

        void ensure(int n) {
            if (n > sourceCps.length) {
                int cap = Math.max(n, sourceCps.length << 1);
                sourceCps = new int[cap];
                shapedCps = new int[cap];
                han = new boolean[cap];
                charEntryIds = new int[cap];
                digestEntryIds = new int[cap];
                modelTokenIds = new int[cap];
                fillSylIds = new int[cap];
                fillStart = new int[cap];
                fillEnd = new int[cap];
                modelPosIndices = new int[cap];
                modelIds = new int[cap + 2];
                modelPositions = new int[cap];
                topCls = new int[cap];
                modelSylIdAtPos = new int[cap];
                bestLen = new int[cap];
                bestSyl = new int[cap];
                ambiguous = new boolean[cap];
                bestStart = new int[cap];
                bestFinish = new int[cap];
            }
        }

        void ensurePhraseLimit(int maxLimit) {
            if (maxLimit * 2 + 2 > phraseKeyBuf.length) {
                phraseKeyBuf = new char[Math.max(maxLimit * 2 + 2, phraseKeyBuf.length << 1)];
            }
            if (maxLimit + 1 > charEnds.length) {
                int cap = Math.max(maxLimit + 1, charEnds.length << 1);
                charEnds = new int[cap];
                hashes = new int[cap];
            }
        }
    }

    private static final ThreadLocal<LineScratch> LINE_SCRATCH = ThreadLocal.withInitial(LineScratch::new);

    private MandarinG2pM(CharacterTable characters, DigestTable digest,
                         PhraseTable phrases, int minPhraseLength, int maxPhraseLength,
                         byte[] maxPhraseByFirstChar,
                         IntIntMap shadow,
                         int vocabularySize, IntIntMap vocabSingleCp,
                         int unkIndex, int bosIndex, int eosIndex,
                         String[] classes, int[] classSylIds,
                         String[] syllableDict, String[] syllableLetters, byte[] syllableTone,
                         G2pMModel model) {
        this.characters = characters;
        this.digest = digest;
        this.phrases = phrases;
        this.shadow = shadow;
        this.vocabularySize = vocabularySize;
        this.vocabSingleCp = vocabSingleCp;
        this.unkIndex = unkIndex;
        this.bosIndex = bosIndex;
        this.eosIndex = eosIndex;
        this.classes = classes;
        this.classSylIds = classSylIds;
        this.syllableDict = syllableDict;
        this.syllableLetters = syllableLetters;
        this.syllableTone = syllableTone;
        this.model = model;
        this.minPhraseLength = minPhraseLength;
        this.maxPhraseLength = maxPhraseLength;
        this.maxPhraseByFirstChar = maxPhraseByFirstChar;
    }

    /** Direct phrase-table lookup for one already-normalized token surface. */
    String[][] phraseReadings(String normalizedToken) {
        int id = phrases.find(normalizedToken);
        return id < 0 ? null : phrases.getRows(id);
    }

    /**
     * Tri-state neutral check for one normalized token at {@code at}:
     * {@code -1} if absent from phrase table, {@code 1} if all rows have tone 5 at {@code at},
     * {@code 0} otherwise.
     */
    int phraseNeutralAt(String normalizedToken, int at) {
        return phrases.neutralAt(normalizedToken, at);
    }

    private int maxPhraseStartingWith(int firstCp) {
        if (firstCp <= 0xFFFF) {
            int limit = maxPhraseByFirstChar[firstCp] & 0xFF;
            return limit == 255 ? maxPhraseLength : limit;
        }
        return maxPhraseLength;
    }

    /** Parsed counts and construction facts for pack receipts and tests. */
    public int characterCount() {
        return characters.size;
    }

    public int phraseCount() {
        return phrases.totalRows;
    }

    public int digestCount() {
        return digest.size;
    }

    public int shadowCount() {
        return shadow.size;
    }

    public int classCount() {
        return classes.length;
    }

    public int vocabularySize() {
        return vocabularySize;
    }

    public int maxPhraseLength() {
        return maxPhraseLength;
    }

    public String[] classes() {
        return classes.clone();
    }

    public float[][] modelLogits(int[] inputIds, int[] positions) {
        return model.logits(inputIds, positions);
    }

    /** 1:1 simplified shadow for one code point, used by the tokenizer. */
    public String normalize(String character) {
        if (character == null || character.isEmpty()) return character;
        int cp = character.codePointAt(0);
        if (Character.charCount(cp) != character.length()) return character;
        int mapped = shadow.getOrDefault(cp, -1);
        if (mapped < 0) return character;
        return mapped <= 0xFFFF ? String.valueOf((char) mapped) : new String(Character.toChars(mapped));
    }

    int normalizeCp(int cp) {
        int mapped = shadow.getOrDefault(cp, -1);
        return mapped < 0 ? cp : mapped;
    }

    private int vocabIdForCp(int cp) {
        return vocabSingleCp.getOrDefault(cp, -1);
    }

    /** The exact g2pM token sequence the reader would build: BOS, line, EOS. */
    public int[] modelInputIds(String text) {
        String input = text == null ? "" : text;
        int utf16Len = input.length();
        int cpCount = input.codePointCount(0, utf16Len);
        int[] ids = new int[cpCount + 2];
        ids[0] = bosIndex;
        int at = 0;
        for (int index = 0; index < cpCount; index++) {
            int cp = input.codePointAt(at);
            at += Character.charCount(cp);
            int id = isHanCp(cp) ? vocabIdForCp(cp) : -1;
            if (id < 0) {
                id = vocabIdForCp(normalizeCp(cp));
            }
            ids[index + 1] = id < 0 ? unkIndex : id;
        }
        ids[ids.length - 1] = eosIndex;
        return ids;
    }

    /** Dense logits for explicit positions in {@link #modelInputIds(String)}, for parity checks. */
    public float[][] logits(String text, int[] positions) {
        return model.logits(modelInputIds(text), positions);
    }

    /**
     * Fast single-BMP-Han resolution matching {@link #read(String)} exactly:
     * returns the canonical numbered reading (e.g. {@code "de5"}), {@code "?"} when unavailable,
     * or {@code null} when {@code ch} is not a Han character.
     */
    String readSingleHanRaw(char ch) {
        int cp = ch;
        if (!isHanCp(cp)) return null;
        int norm = normalizeCp(cp);
        if (minPhraseLength <= 1) {
            int[] single = {norm};
            int[] exact = exactWholePhraseSylIds(single, 1);
            if (exact != null && exact.length == 1) {
                return syllableDict[exact[0]];
            }
        }
        int digestId = digest.find(cp);
        if (digestId >= 0 && digest.readingCount(digestId) > 1) {
            int tokId = vocabIdForCp(cp);
            if (tokId < 0) tokId = vocabIdForCp(norm);
            if (tokId >= 0) {
                return classes[model.topClassForSingle(bosIndex, tokId, eosIndex)];
            }
        }
        int charId = characters.find(cp);
        if (charId < 0 && norm != cp) charId = characters.find(norm);
        if (charId >= 0) return syllableDict[characters.defaultSylId(charId)];
        if (digestId >= 0 && digest.readingCount(digestId) == 1) {
            return syllableDict[digest.readingSylId(digestId, 0)];
        }
        return "?";
    }

    /**
     * Fused zero-churn path for {@link MandarinReader#read(String)}: avoids intermediate
     * {@code String[]} code-point arrays, {@code float[876]} logit allocations, and {@code HashMap}s.
     */
    MandarinReadingLine readReadingLine(String input, MandarinSegmenter segmenter) {
        int utf16Len = input.length();
        if (utf16Len == 0) {
            return new MandarinReadingLine(input, Collections.emptyList());
        }
        int firstCp = input.codePointAt(0);
        if (Character.charCount(firstCp) == utf16Len && minPhraseLength >= 2) {
            return readSingleCodePointLine(input, firstCp, segmenter);
        }
        int cpCount = input.codePointCount(0, utf16Len);
        boolean allBmp = cpCount == utf16Len;
        LineScratch sc = cpCount <= SCRATCH_MAX_CP ? LINE_SCRATCH.get() : null;
        int[] sourceCps;
        int[] shapedCps;
        boolean[] han;
        int[] charEntryIds;
        int[] digestEntryIds;
        int[] modelTokenIds;
        if (sc != null) {
            sc.ensure(cpCount);
            sourceCps = sc.sourceCps;
            shapedCps = sc.shapedCps;
            han = sc.han;
            charEntryIds = sc.charEntryIds;
            digestEntryIds = sc.digestEntryIds;
            modelTokenIds = sc.modelTokenIds;
        } else {
            sourceCps = new int[cpCount];
            shapedCps = new int[cpCount];
            han = new boolean[cpCount];
            charEntryIds = new int[cpCount];
            digestEntryIds = new int[cpCount];
            modelTokenIds = new int[cpCount];
        }
        int[] cpToUtf16 = allBmp ? null : new int[cpCount + 1];

        boolean wholeHan = true;
        int at = 0;
        for (int i = 0; i < cpCount; i++) {
            if (!allBmp) cpToUtf16[i] = at;
            int cp = input.codePointAt(at);
            at += Character.charCount(cp);
            sourceCps[i] = cp;
            int norm = normalizeCp(cp);
            shapedCps[i] = norm;
            boolean isH = isHanCp(cp);
            han[i] = isH;
            if (!isH) {
                wholeHan = false;
                charEntryIds[i] = -1;
                digestEntryIds[i] = -1;
                modelTokenIds[i] = vocabIdForCp(norm);
            } else {
                int ce = characters.find(cp);
                if (ce < 0 && norm != cp) ce = characters.find(norm);
                charEntryIds[i] = ce;
                digestEntryIds[i] = digest.find(cp);
                int tokId = vocabIdForCp(cp);
                if (tokId < 0) tokId = vocabIdForCp(norm);
                modelTokenIds[i] = tokId;
            }
        }
        if (!allBmp) cpToUtf16[cpCount] = utf16Len;

        // Exact whole-input phrase check or per-Han-run phrase fill.
        int[] exactSylIds = null;
        int[] fillSylIds = null;
        int[] fillStart = null;
        int[] fillEnd = null;
        if (wholeHan) {
            exactSylIds = exactWholePhraseSylIds(shapedCps, cpCount);
        }
        if (exactSylIds == null) {
            if (sc != null) {
                fillSylIds = sc.fillSylIds;
                fillStart = sc.fillStart;
                fillEnd = sc.fillEnd;
            } else {
                fillSylIds = new int[cpCount];
                fillStart = new int[cpCount];
                fillEnd = new int[cpCount];
            }
            Arrays.fill(fillSylIds, 0, cpCount, -1);
            for (int s = 0; s < cpCount; ) {
                if (!han[s]) { s++; continue; }
                int e = s + 1;
                while (e < cpCount && han[e]) e++;
                if (e - s >= 2) {
                    fillFromPhrasesCps(shapedCps, s, e, fillSylIds, fillStart, fillEnd, sc);
                }
                s = e;
            }
        }

        // Collect model positions and run BiLSTM argmax (zero float[876] allocations).
        int[] modelPosIndices = sc != null ? sc.modelPosIndices : new int[cpCount];
        int modelPosCount = 0;
        if (exactSylIds == null) {
            for (int i = 0; i < cpCount; i++) {
                if (!han[i]) continue;
                int de = digestEntryIds[i];
                if (de >= 0 && digest.readingCount(de) > 1 && modelTokenIds[i] >= 0) {
                    modelPosIndices[modelPosCount++] = i;
                }
            }
        }

        int[] modelSylIdAtPos = null;
        if (modelPosCount > 0) {
            int[] ids = sc != null ? sc.modelIds : new int[cpCount + 2];
            ids[0] = bosIndex;
            for (int i = 0; i < cpCount; i++) {
                int tid = modelTokenIds[i];
                ids[i + 1] = tid < 0 ? unkIndex : tid;
            }
            ids[cpCount + 1] = eosIndex;
            int[] positions = sc != null ? sc.modelPositions : new int[modelPosCount];
            for (int k = 0; k < modelPosCount; k++) positions[k] = modelPosIndices[k] + 1;
            int[] topCls = sc != null ? sc.topCls : new int[modelPosCount];
            model.topClasses(ids, cpCount + 2, positions, modelPosCount, topCls);
            modelSylIdAtPos = sc != null ? sc.modelSylIdAtPos : new int[cpCount];
            Arrays.fill(modelSylIdAtPos, 0, cpCount, -1);
            for (int k = 0; k < modelPosCount; k++) {
                modelSylIdAtPos[modelPosIndices[k]] = classSylIds[topCls[k]];
            }
        }

        // Group runs by token kind and segment Han runs directly on shapedCps.
        List<MandarinToken> tokens = new ArrayList<>();
        for (int start = 0; start < cpCount; ) {
            String tokenKind = MandarinReader.kindOfCp(shapedCps[start]);
            int end = start + 1;
            if ("han".equals(tokenKind)) {
                while (end < cpCount && isHanCp(shapedCps[end])) end++;
                List<MandarinSegmenter.Surface> surfaces = segmenter.segmentCps(shapedCps, start, end);
                for (int si = 0, sn = surfaces.size(); si < sn; si++) {
                    MandarinSegmenter.Surface surface = surfaces.get(si);
                    int tokenStart = start + surface.start;
                    int tokenEnd = start + surface.end;
                    List<String> subwords;
                    if (surface.subwords.isEmpty()) {
                        subwords = null;
                    } else {
                        subwords = new ArrayList<>(surface.subwords.size());
                        for (int k = 0; k < surface.subwords.size(); k++) {
                            int[] range = surface.subwords.get(k);
                            subwords.add(sliceText(input, cpToUtf16, tokenStart + range[0], tokenStart + range[1]));
                        }
                    }
                    int tokenLen = tokenEnd - tokenStart;
                    String phraseToken = tokenLen >= 2 ? surface.text : null;
                    List<MandarinSyllable> syllables = new ArrayList<>(tokenLen);
                    for (int index = tokenStart; index < tokenEnd; index++) {
                        syllables.add(buildReaderSyllable(index, sourceCps[index], han[index], cpCount,
                                charEntryIds[index], digestEntryIds[index],
                                exactSylIds, fillSylIds, fillStart, fillEnd, modelSylIdAtPos,
                                phraseToken, index - tokenStart));
                    }
                    tokens.add(new MandarinToken(
                            sliceText(input, cpToUtf16, tokenStart, tokenEnd),
                            tokenStart, tokenEnd, "han", surface.tag, subwords, syllables));
                }
            } else {
                while (end < cpCount
                        && MandarinReader.kindOfCp(shapedCps[end]).equals(tokenKind)) {
                    end++;
                }
                tokens.add(new MandarinToken(
                        sliceText(input, cpToUtf16, start, end),
                        start, end, tokenKind, "x", null, null));
            }
            start = end;
        }
        return new MandarinReadingLine(input, tokens);
    }

    /** Zero-scratch fast path for single-codepoint inputs (hot during synced syllable segments). */
    private MandarinReadingLine readSingleCodePointLine(String input, int cp,
                                                        MandarinSegmenter segmenter) {
        int norm = normalizeCp(cp);
        String kind = MandarinReader.kindOfCp(norm);
        if (!"han".equals(kind)) {
            MandarinToken tok = new MandarinToken(input, 0, 1, kind, "x", null, null);
            return new MandarinReadingLine(input, Collections.singletonList(tok));
        }
        boolean isHan = isHanCp(cp);
        String tag = segmenter.tagForSingleCp(norm);
        if (!isHan) {
            MandarinSyllable syl = MandarinSyllable.unavailable(
                    "No Mandarin reading is supplied for this character.");
            MandarinToken tok = new MandarinToken(input, 0, 1, "han", tag, null,
                    Collections.singletonList(syl));
            return new MandarinReadingLine(input, Collections.singletonList(tok));
        }
        int ce = characters.find(cp);
        if (ce < 0 && norm != cp) ce = characters.find(norm);
        int de = digest.find(cp);
        int sylId = -1;
        String basis = null;
        int ctxStart = -1;
        int ctxEnd = -1;
        if (de >= 0 && digest.readingCount(de) > 1) {
            int tokId = vocabIdForCp(cp);
            if (tokId < 0) tokId = vocabIdForCp(norm);
            if (tokId >= 0) {
                LineScratch sc = LINE_SCRATCH.get();
                int[] ids = sc.singleIds;
                ids[0] = bosIndex;
                ids[1] = tokId;
                ids[2] = eosIndex;
                model.topClasses(ids, 3, sc.singlePos, 1, sc.singleCls);
                sylId = classSylIds[sc.singleCls[0]];
                basis = "model";
                ctxStart = 0;
                ctxEnd = 1;
            }
        }
        if (sylId < 0) {
            if (ce >= 0) {
                sylId = characters.defaultSylId(ce);
                basis = "character";
            } else if (de >= 0 && digest.readingCount(de) == 1) {
                sylId = digest.readingSylId(de, 0);
                basis = "character";
            } else {
                MandarinSyllable syl = MandarinSyllable.unavailable(
                        ce >= 0 ? "no-reading" : "no-character-data");
                MandarinToken tok = new MandarinToken(input, 0, 1, "han", tag, null,
                        Collections.singletonList(syl));
                return new MandarinReadingLine(input, Collections.singletonList(tok));
            }
        }
        MandarinSyllable syl = finalizeSyllable(cp, ce, de, sylId, basis, ctxStart, ctxEnd, null, 0);
        MandarinToken tok = new MandarinToken(input, 0, 1, "han", tag, null,
                Collections.singletonList(syl));
        return new MandarinReadingLine(input, Collections.singletonList(tok));
    }

    private MandarinSyllable buildReaderSyllable(int index, int sourceCp, boolean isHan, int cpCount,
                                                 int charEntryId, int digestEntryId,
                                                 int[] exactSylIds, int[] fillSylIds,
                                                 int[] fillStart, int[] fillEnd,
                                                 int[] modelSylIdAtPos,
                                                 String phraseToken, int atInToken) {
        if (!isHan) {
            return MandarinSyllable.unavailable("No Mandarin reading is supplied for this character.");
        }
        int sylId;
        String basis;
        int contextStart = -1;
        int contextEnd = -1;
        if (exactSylIds != null) {
            sylId = exactSylIds[index];
            basis = "phrase";
            contextStart = 0;
            contextEnd = cpCount;
        } else if (modelSylIdAtPos != null && modelSylIdAtPos[index] >= 0) {
            sylId = modelSylIdAtPos[index];
            basis = "model";
            contextStart = 0;
            contextEnd = cpCount;
        } else if (fillSylIds != null && fillSylIds[index] >= 0) {
            sylId = fillSylIds[index];
            basis = "phrase";
            contextStart = fillStart[index];
            contextEnd = fillEnd[index];
        } else if (charEntryId >= 0) {
            sylId = characters.defaultSylId(charEntryId);
            basis = "character";
        } else if (digestEntryId >= 0 && digest.readingCount(digestEntryId) == 1) {
            sylId = digest.readingSylId(digestEntryId, 0);
            basis = "character";
        } else {
            return MandarinSyllable.unavailable(
                    charEntryId >= 0 ? "no-reading" : "no-character-data");
        }
        return finalizeSyllable(sourceCp, charEntryId, digestEntryId, sylId, basis,
                contextStart, contextEnd, phraseToken, atInToken);
    }

    private MandarinSyllable finalizeSyllable(int sourceCp, int charEntryId, int digestEntryId,
                                              int sylId, String basis, int contextStart, int contextEnd,
                                              String phraseToken, int atInToken) {
        String letters = syllableLetters[sylId];
        int selectedTone = syllableTone[sylId];
        boolean neutral = selectedTone == 5;
        int citationTone = selectedTone;

        int candCount;
        if (charEntryId >= 0) {
            candCount = characters.candCount(charEntryId);
            if (neutral) {
                for (int k = 0; k < candCount; k++) {
                    int cid = characters.candSylId(charEntryId, k);
                    int ct = syllableTone[cid];
                    if (ct != 5 && syllableLetters[cid].equals(letters)) {
                        citationTone = ct;
                        break;
                    }
                }
            }
        } else if (digestEntryId >= 0) {
            candCount = digest.readingCount(digestEntryId);
            if (neutral) {
                for (int k = 0; k < candCount; k++) {
                    int cid = digest.readingSylId(digestEntryId, k);
                    int ct = syllableTone[cid];
                    if (ct != 5 && syllableLetters[cid].equals(letters)) {
                        citationTone = ct;
                        break;
                    }
                }
            }
        } else {
            candCount = 0;
        }

        if (sourceCp == '一') {
            letters = "yi";
            citationTone = 1;
            neutral = false;
        } else if (sourceCp == '不') {
            letters = "bu";
            citationTone = 4;
            neutral = false;
        }

        boolean alwaysNeutral = false;
        if (neutral) {
            int state = phraseToken != null ? phrases.neutralAt(phraseToken, atInToken) : -1;
            if (state >= 0) {
                alwaysNeutral = state == 1;
            } else if (candCount > 0) {
                boolean allTone5 = true;
                if (charEntryId >= 0) {
                    for (int k = 0; k < candCount; k++) {
                        if (syllableTone[characters.candSylId(charEntryId, k)] != 5) {
                            allTone5 = false;
                            break;
                        }
                    }
                } else {
                    for (int k = 0; k < candCount; k++) {
                        if (syllableTone[digest.readingSylId(digestEntryId, k)] != 5) {
                            allTone5 = false;
                            break;
                        }
                    }
                }
                alwaysNeutral = allTone5;
            } else {
                alwaysNeutral = selectedTone == 5;
            }
        }

        List<String> alternatives = null;
        if (candCount > 1) {
            ArrayList<String> alts = new ArrayList<>(candCount);
            if (charEntryId >= 0) {
                for (int k = 0; k < candCount; k++) {
                    alts.add(syllableDict[characters.candSylId(charEntryId, k)]);
                }
            } else {
                for (int k = 0; k < candCount; k++) {
                    alts.add(syllableDict[digest.readingSylId(digestEntryId, k)]);
                }
            }
            alternatives = alts;
        }

        return MandarinSyllable.fromData(letters, citationTone, neutral, alwaysNeutral,
                basis, contextStart, contextEnd, null, alternatives);
    }

    private static String sliceText(String text, int[] cpToUtf16, int cpStart, int cpEnd) {
        return cpToUtf16 == null
                ? text.substring(cpStart, cpEnd)
                : text.substring(cpToUtf16[cpStart], cpToUtf16[cpEnd]);
    }

    /** Read with the full model-first policy, returning full dense logits when the model decides. */
    public Line read(String text) {
        String input = text == null ? "" : text;
        int utf16Len = input.length();
        int cpCount = input.codePointCount(0, utf16Len);
        boolean allBmp = cpCount == utf16Len;
        int[] sourceCps = new int[cpCount];
        int[] shapedCps = new int[cpCount];
        int[] cpToUtf16 = allBmp ? null : new int[cpCount + 1];
        boolean[] han = new boolean[cpCount];
        int[] charEntryIds = new int[cpCount];
        int[] digestEntryIds = new int[cpCount];
        int[] modelTokenIds = new int[cpCount];

        boolean wholeHan = cpCount > 0;
        int at = 0;
        for (int i = 0; i < cpCount; i++) {
            if (!allBmp) cpToUtf16[i] = at;
            int cp = input.codePointAt(at);
            at += Character.charCount(cp);
            sourceCps[i] = cp;
            int norm = normalizeCp(cp);
            shapedCps[i] = norm;
            boolean isH = isHanCp(cp);
            han[i] = isH;
            if (!isH) {
                wholeHan = false;
                charEntryIds[i] = -1;
                digestEntryIds[i] = -1;
                modelTokenIds[i] = vocabIdForCp(norm);
            } else {
                int ce = characters.find(cp);
                if (ce < 0 && norm != cp) ce = characters.find(norm);
                charEntryIds[i] = ce;
                digestEntryIds[i] = digest.find(cp);
                int tokId = vocabIdForCp(cp);
                if (tokId < 0) tokId = vocabIdForCp(norm);
                modelTokenIds[i] = tokId;
            }
        }
        if (!allBmp) cpToUtf16[cpCount] = utf16Len;

        int[] exactSylIds = wholeHan ? exactWholePhraseSylIds(shapedCps, cpCount) : null;
        int[] fillSylIds = null;
        int[] fillStart = null;
        int[] fillEnd = null;
        if (exactSylIds == null) {
            fillSylIds = new int[cpCount];
            Arrays.fill(fillSylIds, -1);
            fillStart = new int[cpCount];
            fillEnd = new int[cpCount];
            for (int s = 0; s < cpCount; ) {
                if (!han[s]) { s++; continue; }
                int e = s + 1;
                while (e < cpCount && han[e]) e++;
                if (e - s >= 2) {
                    fillFromPhrasesCps(shapedCps, s, e, fillSylIds, fillStart, fillEnd, null);
                }
                s = e;
            }
        }

        int[] modelPosIndices = new int[cpCount];
        int modelPosCount = 0;
        if (exactSylIds == null) {
            for (int i = 0; i < cpCount; i++) {
                if (!han[i]) continue;
                int de = digestEntryIds[i];
                if (de >= 0 && digest.readingCount(de) > 1 && modelTokenIds[i] >= 0) {
                    modelPosIndices[modelPosCount++] = i;
                }
            }
        }

        float[][] logitsByPos = null;
        int modelTokens = 0;
        if (modelPosCount > 0) {
            int[] ids = new int[cpCount + 2];
            ids[0] = bosIndex;
            for (int i = 0; i < cpCount; i++) {
                int tid = modelTokenIds[i];
                ids[i + 1] = tid < 0 ? unkIndex : tid;
            }
            ids[cpCount + 1] = eosIndex;
            modelTokens = ids.length;
            int[] positions = new int[modelPosCount];
            for (int k = 0; k < modelPosCount; k++) positions[k] = modelPosIndices[k] + 1;
            float[][] raw = model.logits(ids, positions);
            logitsByPos = new float[cpCount][];
            for (int k = 0; k < raw.length; k++) {
                logitsByPos[modelPosIndices[k]] = raw[k];
            }
        }

        Counts counts = new Counts();
        counts.total = cpCount;
        List<Syllable> syllables = new ArrayList<>(cpCount);
        StringBuilder normalizedOut = new StringBuilder(utf16Len);

        for (int index = 0; index < cpCount; index++) {
            int cp = sourceCps[index];
            int normCp = shapedCps[index];
            String character = sliceText(input, cpToUtf16, index, index + 1);
            String normalized = normCp == cp ? character
                    : (normCp <= 0xFFFF ? String.valueOf((char) normCp) : new String(Character.toChars(normCp)));
            normalizedOut.append(normalized);

            if (!han[index]) {
                syllables.add(new Syllable(Status.PASSTHROUGH, index, character,
                        normalized, null, null, null, null, -1, -1, null));
                counts.passthrough++;
                continue;
            }

            float[] positionLogits = logitsByPos == null ? null : logitsByPos[index];
            String modelReading = positionLogits == null ? null : topReading(positionLogits);
            int ce = charEntryIds[index];
            int de = digestEntryIds[index];
            String[] candidates = ce >= 0
                    ? characters.candidatesArray(ce, syllableDict)
                    : (de >= 0 ? digest.readingsArray(de, syllableDict) : EMPTY_STRINGS);

            String raw;
            String basis;
            int contextStart = -1;
            int contextEnd = -1;
            if (exactSylIds != null) {
                raw = syllableDict[exactSylIds[index]];
                basis = "phrase";
                contextStart = 0;
                contextEnd = cpCount;
                counts.phrase++;
            } else if (modelReading != null) {
                raw = modelReading;
                basis = "model";
                contextStart = 0;
                contextEnd = cpCount;
                counts.model++;
            } else if (fillSylIds != null && fillSylIds[index] >= 0) {
                raw = syllableDict[fillSylIds[index]];
                basis = "phrase";
                contextStart = fillStart[index];
                contextEnd = fillEnd[index];
                counts.phrase++;
            } else if (ce >= 0) {
                raw = syllableDict[characters.defaultSylId(ce)];
                basis = "character";
                counts.character++;
            } else if (de >= 0 && digest.readingCount(de) == 1) {
                raw = syllableDict[digest.readingSylId(de, 0)];
                basis = "character";
                counts.character++;
            } else {
                syllables.add(new Syllable(Status.UNAVAILABLE, index, character,
                        normalized, null, null,
                        ce >= 0 ? "no-reading" : "no-character-data",
                        candidates, -1, -1, positionLogits));
                counts.unavailable++;
                continue;
            }
            syllables.add(new Syllable(Status.READING, index, character, normalized,
                    raw, basis, null, candidates, contextStart, contextEnd, positionLogits));
        }
        return new Line(input, normalizedOut.toString(), syllables, counts,
                modelTokens, modelPosCount);
    }

    private int[] exactWholePhraseSylIds(int[] shapedCps, int cpCount) {
        char[] buf = new char[cpCount * 2];
        int len = 0;
        int h = 0;
        for (int i = 0; i < cpCount; i++) {
            int cp = shapedCps[i];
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
        int id = phrases.find(buf, len, h);
        if (id < 0) return null;
        int start = phrases.sylStart(id);
        int count = phrases.sylEnd(id) - start;
        if (count != cpCount) return null;
        List<short[]> extras = phrases.extraRows(id);
        if (extras != null) {
            for (int r = 0; r < extras.size(); r++) {
                short[] row = extras.get(r);
                if (row.length != count) return null;
                for (int k = 0; k < count; k++) {
                    if (row[k] != phrases.syllableIds[start + k]) return null;
                }
            }
        }
        int[] out = new int[count];
        for (int k = 0; k < count; k++) out[k] = phrases.syllableIds[start + k] & 0xFFFF;
        return out;
    }

    /**
     * Longest unambiguous phrase reading for every position in {@code shapedCps[start..end)}.
     * Uses incremental hashing over {@code char[]} to eliminate repeated prefix hashing.
     */
    private void fillFromPhrasesCps(int[] shapedCps, int start, int end,
                                    int[] outSylIds, int[] outStart, int[] outEnd,
                                    LineScratch sc) {
        int runLen = end - start;
        if (runLen < 2) return;
        int maxLimit = Math.min(maxPhraseLength, runLen);
        int[] bestLen;
        int[] bestSyl;
        boolean[] ambiguous;
        int[] bestStart;
        int[] bestFinish;
        char[] keyBuf;
        int[] charEnds;
        int[] hashes;
        if (sc != null) {
            sc.ensurePhraseLimit(maxLimit);
            bestLen = sc.bestLen;
            bestSyl = sc.bestSyl;
            ambiguous = sc.ambiguous;
            bestStart = sc.bestStart;
            bestFinish = sc.bestFinish;
            keyBuf = sc.phraseKeyBuf;
            charEnds = sc.charEnds;
            hashes = sc.hashes;
            Arrays.fill(bestLen, 0, runLen, 0);
            Arrays.fill(ambiguous, 0, runLen, false);
        } else {
            bestLen = new int[runLen];
            bestSyl = new int[runLen];
            ambiguous = new boolean[runLen];
            bestStart = new int[runLen];
            bestFinish = new int[runLen];
            keyBuf = new char[maxLimit * 2 + 2];
            charEnds = new int[maxLimit + 1];
            hashes = new int[maxLimit + 1];
        }

        for (int offset = start; offset < end; offset++) {
            int maxForFirst = maxPhraseStartingWith(shapedCps[offset]);
            int limit = Math.min(maxForFirst, end - offset);
            if (limit < 2) continue;
            int kLen = 0;
            int h = 0;
            for (int k = 0; k < limit; k++) {
                int cp = shapedCps[offset + k];
                if (cp <= 0xFFFF) {
                    char c = (char) cp;
                    keyBuf[kLen++] = c;
                    h = 31 * h + c;
                } else {
                    char hi = Character.highSurrogate(cp);
                    char lo = Character.lowSurrogate(cp);
                    keyBuf[kLen++] = hi;
                    keyBuf[kLen++] = lo;
                    h = 31 * (31 * h + hi) + lo;
                }
                charEnds[k + 1] = kLen;
                hashes[k + 1] = h;
            }
            for (int length = limit; length >= 2; length--) {
                int entryId = phrases.find(keyBuf, charEnds[length], hashes[length]);
                if (entryId < 0) continue;
                int sylStart = phrases.sylStart(entryId);
                short[] sylArr = phrases.syllableIds;
                for (int offsetInPhrase = 0; offsetInPhrase < length; offsetInPhrase++) {
                    int rel = (offset - start) + offsetInPhrase;
                    int readingId = sylArr[sylStart + offsetInPhrase] & 0xFFFF;
                    int cur = bestLen[rel];
                    if (length > cur) {
                        bestLen[rel] = length;
                        bestSyl[rel] = readingId;
                        ambiguous[rel] = false;
                        bestStart[rel] = offset;
                        bestFinish[rel] = offset + length;
                    } else if (length == cur && !ambiguous[rel] && readingId != bestSyl[rel]) {
                        ambiguous[rel] = true;
                    }
                }
                List<short[]> extras = phrases.extraRows(entryId);
                if (extras != null) {
                    for (int r = 0; r < extras.size(); r++) {
                        short[] row = extras.get(r);
                        for (int offsetInPhrase = 0; offsetInPhrase < length; offsetInPhrase++) {
                            int rel = (offset - start) + offsetInPhrase;
                            int readingId = row[offsetInPhrase] & 0xFFFF;
                            int cur = bestLen[rel];
                            if (length > cur) {
                                bestLen[rel] = length;
                                bestSyl[rel] = readingId;
                                ambiguous[rel] = false;
                                bestStart[rel] = offset;
                                bestFinish[rel] = offset + length;
                            } else if (length == cur && !ambiguous[rel] && readingId != bestSyl[rel]) {
                                ambiguous[rel] = true;
                            }
                        }
                    }
                }
            }
        }
        for (int rel = 0; rel < runLen; rel++) {
            if (bestLen[rel] > 0 && !ambiguous[rel]) {
                int idx = start + rel;
                outSylIds[idx] = bestSyl[rel];
                outStart[idx] = bestStart[rel];
                outEnd[idx] = bestFinish[rel];
            }
        }
    }

    /** One phrase-table entry that matches the normalized input. */
    public static final class PhraseMatch {
        public final String text;
        public final int start;
        public final int end;
        /** Distinct whole-phrase readings, one space-separated syllable per code point. */
        public final String[] readings;

        PhraseMatch(String text, int start, int end, String[] readings) {
            this.text = text;
            this.start = start;
            this.end = end;
            this.readings = readings;
        }
    }

    /**
     * Every phrase-table entry of length two or more that matches a Han run of the input.
     *
     * <p>Layer 1 uses this to decide {@code alwaysNeutral}: a token whose whole-token phrase
     * readings are all neutral at a position keeps a preceding third tone.
     */
    public List<PhraseMatch> lookupPhrases(String text) {
        String input = text == null ? "" : text;
        int cpCount = input.codePointCount(0, input.length());
        int[] sourceCps = new int[cpCount];
        for (int i = 0, at = 0; i < cpCount; i++) {
            int cp = input.codePointAt(at);
            sourceCps[i] = cp;
            at += Character.charCount(cp);
        }
        List<PhraseMatch> matches = new ArrayList<>();
        for (int start = 0; start < cpCount; ) {
            if (!isHanCp(sourceCps[start])) {
                start++;
                continue;
            }
            int end = start;
            while (end < cpCount && isHanCp(sourceCps[end])) end++;
            for (int offset = start; offset < end; offset++) {
                int firstNorm = normalizeCp(sourceCps[offset]);
                int limit = Math.min(maxPhraseStartingWith(firstNorm), end - offset);
                if (limit < 2) continue;
                char[] keyBuf = new char[limit * 2 + 2];
                int[] charEnds = new int[limit + 1];
                int[] hashes = new int[limit + 1];
                int kLen = 0;
                int h = 0;
                for (int k = 0; k < limit; k++) {
                    int cp = k == 0 ? firstNorm : normalizeCp(sourceCps[offset + k]);
                    if (cp <= 0xFFFF) {
                        char c = (char) cp;
                        keyBuf[kLen++] = c;
                        h = 31 * h + c;
                    } else {
                        char hi = Character.highSurrogate(cp);
                        char lo = Character.lowSurrogate(cp);
                        keyBuf[kLen++] = hi;
                        keyBuf[kLen++] = lo;
                        h = 31 * (31 * h + hi) + lo;
                    }
                    charEnds[k + 1] = kLen;
                    hashes[k + 1] = h;
                }
                for (int length = limit; length >= 2; length--) {
                    int id = phrases.find(keyBuf, charEnds[length], hashes[length]);
                    if (id < 0) continue;
                    String[][] rows = phrases.getRows(id);
                    Set<String> distinct = new LinkedHashSet<>();
                    for (String[] reading : rows) distinct.add(String.join(" ", reading));
                    matches.add(new PhraseMatch(new String(keyBuf, 0, charEnds[length]),
                            offset, offset + length, distinct.toArray(new String[0])));
                }
            }
            start = end;
        }
        return matches;
    }

    private String topReading(float[] rawLogits) {
        int best = 0;
        for (int index = 1; index < rawLogits.length; index++) {
            if (rawLogits[index] > rawLogits[best]) best = index;
        }
        return classes[best];
    }

    /** Build the engine from verified pack bytes. */
    public static MandarinG2pM load(JsonObject manifest, byte[] modelBytes, byte[] vocabJson,
                                    byte[] classesText, byte[] charactersTsv, byte[] digestJson,
                                    byte[] phrasesTsv, byte[] t2sTsv) {
        if (!MANIFEST_SCHEMA.equals(string(manifest, "schema"))
                || !MANIFEST_FORMAT.equals(string(manifest, "format"))) {
            throw new IllegalArgumentException("Unsupported Mandarin g2pM manifest.");
        }
        JsonObject counts = manifest.getAsJsonObject("counts");
        if (counts == null) throw new IllegalArgumentException("Mandarin g2pM manifest has no counts.");
        JsonObject modelJson = manifest.getAsJsonObject("model");
        if (modelJson == null || !"float32".equals(string(modelJson, "dtype"))
                || !"little-endian".equals(string(modelJson, "byteOrder"))) {
            throw new IllegalArgumentException("Mandarin g2pM model layout is invalid.");
        }
        if (modelBytes.length != modelJson.get("byteLength").getAsInt()) {
            throw new IllegalArgumentException("Mandarin g2pM model length differs from its manifest.");
        }

        int expectedVocab = counts.get("vocab").getAsInt();
        ParsedVocab vocab = parseVocabulary(vocabJson, expectedVocab);
        if (vocab.vocabularySize != expectedVocab) {
            throw new IllegalArgumentException("Model vocabulary count differs from the manifest.");
        }

        SlicePool syllablePool = new SlicePool(2048);
        int[] classSylIds = parseClasses(classesText, syllablePool);
        if (classSylIds.length != counts.get("classes").getAsInt()) {
            throw new IllegalArgumentException("Class count differs from the manifest.");
        }

        int expectedChars = counts.get("characters").getAsInt();
        CharacterTable characters = parseCharacters(charactersTsv, expectedChars, syllablePool);
        if (characters.size != expectedChars) {
            throw new IllegalArgumentException("Character count differs from the manifest.");
        }

        int expectedT2s = counts.get("t2s").getAsInt();
        IntIntMap shadow = parseShadow(t2sTsv, expectedT2s);
        if (shadow.size != expectedT2s) {
            throw new IllegalArgumentException("T2S count differs from the manifest.");
        }

        int expectedDigest = counts.get("digest").getAsInt();
        DigestTable digest = parseDigest(digestJson, expectedDigest, syllablePool);
        if (digest.size != expectedDigest) {
            throw new IllegalArgumentException("Digest count differs from the manifest.");
        }

        int expectedPhrases = counts.get("phrases").getAsInt();
        ParsedPhrases parsedPhrases = parsePhrases(phrasesTsv, expectedPhrases, syllablePool);
        if (parsedPhrases.table.totalRows != expectedPhrases) {
            throw new IllegalArgumentException("Phrase count differs from the manifest.");
        }
        PhraseTable phrases = parsedPhrases.table;
        String[] syllableDict = phrases.syllableDict;
        String[] classes = new String[classSylIds.length];
        for (int i = 0; i < classSylIds.length; i++) classes[i] = syllableDict[classSylIds[i]];

        // Precompute syllable letters & tones once (~1.4k entries) for zero-alloc read().
        String[] syllableLetters = new String[syllableDict.length];
        byte[] syllableTone = new byte[syllableDict.length];
        for (int i = 0; i < syllableDict.length; i++) {
            String s = syllableDict[i];
            int slen = s.length();
            syllableLetters[i] = s.substring(0, slen - 1);
            char last = s.charAt(slen - 1);
            syllableTone[i] = (byte) (last >= '1' && last <= '5' ? last - '0' : 5);
        }

        G2pMModel model = new G2pMModel(parseTensors(modelJson, modelBytes),
                vocab.vocabularySize, classes.length);
        return new MandarinG2pM(characters, digest, phrases,
                parsedPhrases.minPhraseLength, parsedPhrases.maxPhraseLength,
                parsedPhrases.maxPhraseByFirstChar,
                shadow, vocab.vocabularySize, vocab.singleCpToId,
                vocab.unkIndex, vocab.bosIndex, vocab.eosIndex,
                classes, classSylIds, syllableDict, syllableLetters, syllableTone, model);
    }

    private static Map<String, float[]> parseTensors(JsonObject modelJson, byte[] bytes) {
        JsonArray tensors = modelJson.getAsJsonArray("tensors");
        if (tensors == null || tensors.size() == 0) {
            throw new IllegalArgumentException("Mandarin g2pM manifest has no tensors.");
        }
        ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        Map<String, float[]> out = new HashMap<>(tensors.size() * 2);
        for (JsonElement element : tensors) {
            JsonObject spec = element.getAsJsonObject();
            String name = string(spec, "name");
            int offset = spec.get("offset").getAsInt();
            JsonArray shape = spec.getAsJsonArray("shape");
            int length = 1;
            for (JsonElement size : shape) length *= size.getAsInt();
            if (name == null || offset < 0 || offset % 4 != 0 || offset + length * 4 > bytes.length) {
                throw new IllegalArgumentException("Invalid g2pM tensor " + name + ".");
            }
            if (out.containsKey(name)) throw new IllegalArgumentException("Duplicate g2pM tensor " + name + ".");
            float[] values = new float[length];
            buffer.position(offset);
            buffer.asFloatBuffer().get(values);
            out.put(name, values);
        }
        return out;
    }

    // ---------------------------------------------------------------- Vocab (direct byte JSON)

    private static final class ParsedVocab {
        final int vocabularySize;
        final IntIntMap singleCpToId;
        final int unkIndex;
        final int bosIndex;
        final int eosIndex;

        ParsedVocab(int vocabularySize, IntIntMap singleCpToId,
                    int unkIndex, int bosIndex, int eosIndex) {
            this.vocabularySize = vocabularySize;
            this.singleCpToId = singleCpToId;
            this.unkIndex = unkIndex;
            this.bosIndex = bosIndex;
            this.eosIndex = eosIndex;
        }
    }

    private static ParsedVocab parseVocabulary(byte[] source, int expectedVocab) {
        ByteJson p = new ByteJson(source, "Model vocabulary token is invalid.");
        IntIntMap singleCp = new IntIntMap(Math.max(16, expectedVocab));
        Map<String, Integer> multiCp = new HashMap<>(8);
        int count = 0;
        boolean sawTokens = false;
        int pad = -1, unk = -1, bos = -1, eos = -1;
        boolean sawPad = false, sawUnk = false, sawBos = false, sawEos = false;
        int padFoundIdx = -1, unkFoundIdx = -1, bosFoundIdx = -1, eosFoundIdx = -1;

        p.expect('{');
        if (!p.tryConsume('}')) {
            while (true) {
                String name = p.readString();
                p.expect(':');
                if ("tokens".equals(name)) {
                    p.expect('[');
                    if (!p.tryConsume(']')) {
                        while (true) {
                            int cp = p.tryReadSingleCodePointString();
                            if (cp >= 0) {
                                if (!singleCp.putIfAbsent(cp, count)) {
                                    throw new IllegalArgumentException("Duplicate model vocabulary token.");
                                }
                                if (cp == '시') bosFoundIdx = count;
                                else if (cp == '끝') eosFoundIdx = count;
                            } else {
                                String tok = p.readString();
                                if (tok.codePointCount(0, tok.length()) == 1) {
                                    int tcp = tok.codePointAt(0);
                                    if (!singleCp.putIfAbsent(tcp, count)) {
                                        throw new IllegalArgumentException("Duplicate model vocabulary token.");
                                    }
                                    if (tcp == '시') bosFoundIdx = count;
                                    else if (tcp == '끝') eosFoundIdx = count;
                                } else {
                                    if (multiCp.put(tok, count) != null) {
                                        throw new IllegalArgumentException("Duplicate model vocabulary token.");
                                    }
                                    if ("<PAD>".equals(tok)) padFoundIdx = count;
                                    else if ("<UNK>".equals(tok)) unkFoundIdx = count;
                                }
                            }
                            count++;
                            if (p.tryConsume(']')) break;
                            p.expect(',');
                        }
                    }
                    sawTokens = true;
                } else if ("padIndex".equals(name)) {
                    pad = p.readInt();
                    sawPad = true;
                } else if ("unkIndex".equals(name)) {
                    unk = p.readInt();
                    sawUnk = true;
                } else if ("bosIndex".equals(name)) {
                    bos = p.readInt();
                    sawBos = true;
                } else if ("eosIndex".equals(name)) {
                    eos = p.readInt();
                    sawEos = true;
                } else {
                    p.skipValue();
                }
                if (p.tryConsume('}')) break;
                p.expect(',');
            }
        }
        p.expectEof();
        if (!sawTokens || count == 0) {
            throw new IllegalArgumentException("Model vocabulary is empty.");
        }
        if (!sawPad || !sawUnk || !sawBos || !sawEos) {
            throw new IllegalArgumentException("Model vocabulary token is invalid.");
        }
        if (pad < 0 || pad >= count || unk < 0 || unk >= count
                || bos < 0 || bos >= count || eos < 0 || eos >= count
                || pad != padFoundIdx || unk != unkFoundIdx
                || bos != bosFoundIdx || eos != eosFoundIdx) {
            throw new IllegalArgumentException("Special tokens differ from the pinned g2pM vocabulary.");
        }
        return new ParsedVocab(count, singleCp, unk, bos, eos);
    }

    // ---------------------------------------------------------------- Classes (direct bytes)

    private static int[] parseClasses(byte[] source, SlicePool pool) {
        int[] out = new int[1024];
        int count = 0;
        boolean[] seen = new boolean[2048];
        int len = source.length;
        int pos = 0;
        while (pos < len) {
            int nl = indexOfByte(source, (byte) '\n', pos, len);
            int lineEnd = nl < 0 ? len : nl;
            int end = lineEnd > pos && source[lineEnd - 1] == '\r' ? lineEnd - 1 : lineEnd;
            if (end > pos) {
                int sylId = canonicalSliceBytes(source, pos, end, pool);
                if (sylId < 0) throw new IllegalArgumentException("Malformed g2pM class label.");
                if (sylId >= seen.length) seen = Arrays.copyOf(seen, Math.max(sylId + 1, seen.length << 1));
                if (seen[sylId]) throw new IllegalArgumentException("Duplicate g2pM class label.");
                seen[sylId] = true;
                if (count == out.length) out = Arrays.copyOf(out, out.length << 1);
                out[count++] = sylId;
            }
            pos = nl < 0 ? len : nl + 1;
        }
        if (count == 0) throw new IllegalArgumentException("Class table is empty.");
        return Arrays.copyOf(out, count);
    }

    // ---------------------------------------------------------------- Characters (flat primitive table)

    private static final class CharacterTable {
        int[] index; // id + 1, 0 = empty
        int mask;
        int[] codePoints;
        short[] defaultSyl;
        int[] candOffset;
        short[] candSyls;
        int candLen;
        int size;

        CharacterTable(int expectedEntries) {
            int initEntries = Math.max(16, expectedEntries);
            int cap = 16;
            while (cap * 7L < (initEntries + 1L) * 10L) cap <<= 1;
            this.index = new int[cap];
            this.mask = cap - 1;
            this.codePoints = new int[initEntries];
            this.defaultSyl = new short[initEntries];
            this.candOffset = new int[initEntries + 1];
            this.candSyls = new short[Math.max(64, initEntries + (initEntries >>> 2) + 1024)];
        }

        void putUnique(int cp, int defSyl, short[] cands, int candCount) {
            int slot = mixInt(cp) & mask;
            int[] idx = index;
            int[] cps = codePoints;
            while (true) {
                int stored = idx[slot];
                if (stored == 0) break;
                if (cps[stored - 1] == cp) {
                    throw new IllegalArgumentException("Duplicate character row.");
                }
                slot = (slot + 1) & mask;
            }
            if ((size + 1L) * 10L >= idx.length * 7L) {
                rehash();
                idx = index;
                slot = mixInt(cp) & mask;
                while (idx[slot] != 0) slot = (slot + 1) & mask;
            }
            if (size >= codePoints.length) {
                int next = Math.max(size + 16, codePoints.length + (codePoints.length >> 1));
                codePoints = Arrays.copyOf(codePoints, next);
                defaultSyl = Arrays.copyOf(defaultSyl, next);
                candOffset = Arrays.copyOf(candOffset, next + 1);
            }
            int reqCand = candLen + candCount;
            if (reqCand > candSyls.length) {
                int next = Math.max(reqCand, candSyls.length + (candSyls.length >> 1));
                candSyls = Arrays.copyOf(candSyls, next);
            }
            codePoints[size] = cp;
            defaultSyl[size] = (short) defSyl;
            System.arraycopy(cands, 0, candSyls, candLen, candCount);
            candLen = reqCand;
            candOffset[size + 1] = candLen;
            idx[slot] = size + 1;
            size++;
        }

        private void rehash() {
            int newCap = index.length << 1;
            int[] next = new int[newCap];
            int newMask = newCap - 1;
            int[] cps = codePoints;
            for (int id = 0; id < size; id++) {
                int slot = mixInt(cps[id]) & newMask;
                while (next[slot] != 0) slot = (slot + 1) & newMask;
                next[slot] = id + 1;
            }
            index = next;
            mask = newMask;
        }

        int find(int cp) {
            int slot = mixInt(cp) & mask;
            int[] idx = index;
            int[] cps = codePoints;
            while (true) {
                int stored = idx[slot];
                if (stored == 0) return -1;
                int id = stored - 1;
                if (cps[id] == cp) return id;
                slot = (slot + 1) & mask;
            }
        }

        int defaultSylId(int id) {
            return defaultSyl[id] & 0xFFFF;
        }

        int candCount(int id) {
            return candOffset[id + 1] - candOffset[id];
        }

        int candSylId(int id, int k) {
            return candSyls[candOffset[id] + k] & 0xFFFF;
        }

        String[] candidatesArray(int id, String[] sylDict) {
            int start = candOffset[id];
            int count = candOffset[id + 1] - start;
            String[] out = new String[count];
            for (int k = 0; k < count; k++) out[k] = sylDict[candSyls[start + k] & 0xFFFF];
            return out;
        }
    }

    private static CharacterTable parseCharacters(byte[] source, int expectedCount, SlicePool pool) {
        CharacterTable out = new CharacterTable(expectedCount);
        int len = source.length;
        int pos = 0;
        short[] candScratch = new short[16];
        while (pos < len) {
            int nl = indexOfByte(source, (byte) '\n', pos, len);
            int lineEnd = nl < 0 ? len : nl;
            int end = lineEnd > pos && source[lineEnd - 1] == '\r' ? lineEnd - 1 : lineEnd;
            if (end > pos) {
                int t1 = indexOfByte(source, (byte) '\t', pos, end);
                int t2 = t1 < 0 ? -1 : indexOfByte(source, (byte) '\t', t1 + 1, end);
                int t3 = t2 < 0 ? -1 : indexOfByte(source, (byte) '\t', t2 + 1, end);
                if (t1 < 0 || t2 < 0 || t3 < 0 || indexOfByte(source, (byte) '\t', t3 + 1, end) >= 0) {
                    throw new IllegalArgumentException("Malformed character row.");
                }
                int codePoint = parseHexCodePointBytes(source, pos, t1);
                int defaultSyl = canonicalSliceBytes(source, t1 + 1, t2, pool);
                int candCount = 0;
                boolean defaultInCands = false;
                int segStart = t2 + 1;
                while (segStart <= t3) {
                    int comma = indexOfByte(source, (byte) ',', segStart, t3);
                    int segEnd = comma < 0 ? t3 : comma;
                    int cid = canonicalSliceBytes(source, segStart, segEnd, pool);
                    if (cid >= 0) {
                        boolean dup = false;
                        for (int k = 0; k < candCount; k++) {
                            if ((candScratch[k] & 0xFFFF) == cid) { dup = true; break; }
                        }
                        if (!dup) {
                            if (candCount == candScratch.length) {
                                candScratch = Arrays.copyOf(candScratch, candCount * 2);
                            }
                            candScratch[candCount++] = (short) cid;
                            if (cid == defaultSyl) defaultInCands = true;
                        }
                    }
                    if (comma < 0) break;
                    segStart = comma + 1;
                }
                int srcStart = t3 + 1;
                int srcLen = end - srcStart;
                boolean validSource = (srcLen == 4
                        && source[srcStart] == '8' && source[srcStart + 1] == '1'
                        && source[srcStart + 2] == '0' && source[srcStart + 3] == '5')
                        || (srcLen == 6
                        && source[srcStart] == 'p' && source[srcStart + 1] == 'i'
                        && source[srcStart + 2] == 'n' && source[srcStart + 3] == 'y'
                        && source[srcStart + 4] == 'i' && source[srcStart + 5] == 'n');
                if (!validSource || defaultSyl < 0 || candCount == 0 || !defaultInCands) {
                    throw new IllegalArgumentException("Character row has inconsistent readings.");
                }
                out.putUnique(codePoint, defaultSyl, candScratch, candCount);
            }
            pos = nl < 0 ? len : nl + 1;
        }
        return out;
    }

    private static int parseHexCodePointBytes(byte[] src, int start, int end) {
        if (start >= end || end - start > 8) {
            throw new IllegalArgumentException("Malformed character code point.");
        }
        int val = 0;
        for (int i = start; i < end; i++) {
            int b = src[i] & 0xFF;
            int digit;
            if (b >= '0' && b <= '9') digit = b - '0';
            else if (b >= 'A' && b <= 'F') digit = b - ('A' - 10);
            else if (b >= 'a' && b <= 'f') digit = b - ('a' - 10);
            else throw new IllegalArgumentException("Malformed character code point.");
            val = (val << 4) | digit;
        }
        return val;
    }

    // ---------------------------------------------------------------- T2S Shadow (direct bytes)

    private static IntIntMap parseShadow(byte[] source, int expectedCount) {
        IntIntMap out = new IntIntMap(Math.max(16, expectedCount));
        int len = source.length;
        int pos = 0;
        while (pos < len) {
            int nl = indexOfByte(source, (byte) '\n', pos, len);
            int lineEnd = nl < 0 ? len : nl;
            int end = lineEnd > pos && source[lineEnd - 1] == '\r' ? lineEnd - 1 : lineEnd;
            if (end > pos) {
                int tab = indexOfByte(source, (byte) '\t', pos, end);
                if (tab <= pos || tab >= end - 1 || indexOfByte(source, (byte) '\t', tab + 1, end) >= 0) {
                    throw new IllegalArgumentException("Malformed traditional/simplified row.");
                }
                int fromCp = decodeSingleUtf8CodePoint(source, pos, tab);
                int toCp = decodeSingleUtf8CodePoint(source, tab + 1, end);
                if (fromCp < 0 || toCp < 0 || fromCp == toCp) {
                    throw new IllegalArgumentException("Malformed traditional/simplified row.");
                }
                out.put(fromCp, toCp);
            }
            pos = nl < 0 ? len : nl + 1;
        }
        return out;
    }

    private static int decodeSingleUtf8CodePoint(byte[] src, int start, int end) {
        int byteLen = end - start;
        if (byteLen <= 0) return -1;
        int b0 = src[start] & 0xFF;
        if (byteLen == 1 && b0 < 0x80) return b0;
        if (byteLen == 2 && (b0 & 0xE0) == 0xC0 && b0 >= 0xC2) {
            int b1 = src[start + 1] & 0xFF;
            if ((b1 & 0xC0) == 0x80) return ((b0 & 0x1F) << 6) | (b1 & 0x3F);
        } else if (byteLen == 3 && (b0 & 0xF0) == 0xE0) {
            int b1 = src[start + 1] & 0xFF;
            int b2 = src[start + 2] & 0xFF;
            if ((b1 & 0xC0) == 0x80 && (b2 & 0xC0) == 0x80) {
                int ch = ((b0 & 0x0F) << 12) | ((b1 & 0x3F) << 6) | (b2 & 0x3F);
                if (ch >= 0x800 && (ch < 0xD800 || ch > 0xDFFF)) return ch;
            }
        } else if (byteLen == 4 && (b0 & 0xF8) == 0xF0) {
            int b1 = src[start + 1] & 0xFF;
            int b2 = src[start + 2] & 0xFF;
            int b3 = src[start + 3] & 0xFF;
            if ((b1 & 0xC0) == 0x80 && (b2 & 0xC0) == 0x80 && (b3 & 0xC0) == 0x80) {
                int cp = ((b0 & 0x07) << 18) | ((b1 & 0x3F) << 12) | ((b2 & 0x3F) << 6) | (b3 & 0x3F);
                if (cp >= 0x10000 && cp <= 0x10FFFF) return cp;
            }
        }
        String s = new String(src, start, byteLen, StandardCharsets.UTF_8);
        return s.codePointCount(0, s.length()) == 1 ? s.codePointAt(0) : -1;
    }

    // ---------------------------------------------------------------- Digest (flat table + direct byte JSON)

    private static final class DigestTable {
        int[] index; // id + 1, 0 = empty
        int mask;
        int[] codePoints;
        int[] sylStart;
        int[] sylCount;
        short[] sylIds;
        int sylLen;
        int size;

        DigestTable(int expectedEntries) {
            int initEntries = Math.max(16, expectedEntries);
            int cap = 16;
            while (cap * 7L < (initEntries + 1L) * 10L) cap <<= 1;
            this.index = new int[cap];
            this.mask = cap - 1;
            this.codePoints = new int[initEntries];
            this.sylStart = new int[initEntries];
            this.sylCount = new int[initEntries];
            this.sylIds = new short[Math.max(64, initEntries * 2)];
        }

        void put(int cp, short[] readings, int count) {
            int req = sylLen + count;
            if (req > sylIds.length) {
                sylIds = Arrays.copyOf(sylIds, Math.max(req, sylIds.length + (sylIds.length >> 1)));
            }
            int startOff = sylLen;
            System.arraycopy(readings, 0, sylIds, startOff, count);
            sylLen = req;

            int slot = mixInt(cp) & mask;
            int[] idx = index;
            int[] cps = codePoints;
            while (true) {
                int stored = idx[slot];
                if (stored == 0) {
                    if ((size + 1L) * 10L >= idx.length * 7L) {
                        rehash();
                        idx = index;
                        slot = mixInt(cp) & mask;
                        while (idx[slot] != 0) slot = (slot + 1) & mask;
                    }
                    if (size >= codePoints.length) {
                        int next = Math.max(size + 16, codePoints.length + (codePoints.length >> 1));
                        codePoints = Arrays.copyOf(codePoints, next);
                        sylStart = Arrays.copyOf(sylStart, next);
                        sylCount = Arrays.copyOf(sylCount, next);
                    }
                    codePoints[size] = cp;
                    sylStart[size] = startOff;
                    sylCount[size] = count;
                    idx[slot] = size + 1;
                    size++;
                    return;
                }
                int id = stored - 1;
                if (cps[id] == cp) {
                    sylStart[id] = startOff;
                    sylCount[id] = count;
                    return;
                }
                slot = (slot + 1) & mask;
            }
        }

        private void rehash() {
            int newCap = index.length << 1;
            int[] next = new int[newCap];
            int newMask = newCap - 1;
            int[] cps = codePoints;
            for (int id = 0; id < size; id++) {
                int slot = mixInt(cps[id]) & newMask;
                while (next[slot] != 0) slot = (slot + 1) & newMask;
                next[slot] = id + 1;
            }
            index = next;
            mask = newMask;
        }

        int find(int cp) {
            int slot = mixInt(cp) & mask;
            int[] idx = index;
            int[] cps = codePoints;
            while (true) {
                int stored = idx[slot];
                if (stored == 0) return -1;
                int id = stored - 1;
                if (cps[id] == cp) return id;
                slot = (slot + 1) & mask;
            }
        }

        int readingCount(int id) {
            return sylCount[id];
        }

        int readingSylId(int id, int k) {
            return sylIds[sylStart[id] + k] & 0xFFFF;
        }

        String[] readingsArray(int id, String[] sylDict) {
            int start = sylStart[id];
            int count = sylCount[id];
            String[] out = new String[count];
            for (int k = 0; k < count; k++) out[k] = sylDict[sylIds[start + k] & 0xFFFF];
            return out;
        }
    }

    private static DigestTable parseDigest(byte[] source, int expectedCount, SlicePool pool) {
        DigestTable out = new DigestTable(expectedCount);
        ByteJson p = new ByteJson(source, "Malformed digest entry.");
        short[] scratch = new short[16];
        p.expect('{');
        if (!p.tryConsume('}')) {
            while (true) {
                int cp = p.tryReadSingleCodePointString();
                if (cp < 0) {
                    String key = p.readString();
                    if (key.codePointCount(0, key.length()) != 1) {
                        throw new IllegalArgumentException("Malformed digest entry.");
                    }
                    cp = key.codePointAt(0);
                }
                p.expect(':');
                p.expect('[');
                int count = 0;
                if (!p.tryConsume(']')) {
                    while (true) {
                        int sylId = p.readCanonicalSyllable(pool);
                        if (sylId < 0) throw new IllegalArgumentException("Malformed digest reading.");
                        if (count == scratch.length) scratch = Arrays.copyOf(scratch, count * 2);
                        scratch[count++] = (short) sylId;
                        if (p.tryConsume(']')) break;
                        p.expect(',');
                    }
                }
                if (count == 0) throw new IllegalArgumentException("Empty digest entry.");
                out.put(cp, scratch, count);
                if (p.tryConsume('}')) break;
                p.expect(',');
            }
        }
        p.expectEof();
        return out;
    }

    // ---------------------------------------------------------------- PhraseTable & single-pass parser

    /**
     * Compact flat open-addressed table for phrases.tsv: stores keys in a single {@code char[]}
     * blob and readings as {@code short[]} indices into the interned syllable dictionary. Uses
     * tag-filtered {@code int[] index} ({@code (tag & TAG_MASK) | (id + 1)}) and derives syllable
     * offsets from {@code keyOffset} plus a tiny sorted list of non-BMP entry IDs (saving 1.27 MB).
     */
    private static final class PhraseTable {
        private static final int ID_MASK = 0x1F_FFFF;     // up to 2,097,151 unique phrases
        private static final int TAG_MASK = ~ID_MASK;     // top 11 bits of mixed hash

        char[] keyBlob;
        int keyBlobLen;
        int[] keyOffset;
        short[] syllableIds;
        int sylLen;
        int[] nonBmpEntries; // sorted entry IDs, one per non-BMP char (27 ints for full pack)
        int nonBmpCount;
        int[] index; // (tag & TAG_MASK) | (id + 1), 0 = empty
        int mask;
        int uniqueCount;
        int totalRows;
        Map<Integer, List<short[]>> extraRows;
        String[] syllableDict;

        PhraseTable(int expectedRows) {
            int initEntries = Math.max(16, expectedRows);
            int cap = 16;
            while (cap * 7L < (initEntries + 1L) * 10L) cap <<= 1;
            int initChars = Math.max(64, (int) Math.min((long) initEntries * 265L / 100L + 1024L, 1_100_000L));
            this.keyBlob = new char[initChars];
            this.keyOffset = new int[initEntries + 1];
            this.syllableIds = new short[initChars];
            this.index = new int[cap];
            this.mask = cap - 1;
        }

        void ensureKeySpace(int needed) {
            int required = keyBlobLen + needed;
            if (required > keyBlob.length) {
                int next = Math.max(required, keyBlob.length + (keyBlob.length >> 1));
                keyBlob = Arrays.copyOf(keyBlob, next);
            }
        }

        void ensureSylSpace(int needed) {
            int required = sylLen + needed;
            if (required > syllableIds.length) {
                int next = Math.max(required, syllableIds.length + (syllableIds.length >> 1));
                syllableIds = Arrays.copyOf(syllableIds, next);
            }
        }

        int sylStart(int id) {
            int kOff = keyOffset[id];
            int nb = nonBmpCount;
            if (nb == 0 || id <= nonBmpEntries[0]) return kOff;
            return kOff - countLessThan(nonBmpEntries, nb, id);
        }

        int sylEnd(int id) {
            int nextId = id + 1;
            int kOff = keyOffset[nextId];
            int nb = nonBmpCount;
            if (nb == 0 || nextId <= nonBmpEntries[0]) return kOff;
            return kOff - countLessThan(nonBmpEntries, nb, nextId);
        }

        private static int countLessThan(int[] sorted, int len, int target) {
            int lo = 0;
            int hi = len;
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                if (sorted[mid] < target) lo = mid + 1;
                else hi = mid;
            }
            return lo;
        }

        void putDecodedDirect(int keyStart, int keyLen, int hash, int sylStartPos, int sylCount) {
            int mixed = mixInt(hash);
            int hTag = mixed & TAG_MASK;
            int slot = mixed & mask;
            int[] idx = index;
            int[] offs = keyOffset;
            char[] blob = keyBlob;
            while (true) {
                int stored = idx[slot];
                if (stored == 0) {
                    if ((uniqueCount + 1L) * 10L >= idx.length * 7L) {
                        rehash();
                        idx = index;
                        slot = mixed & mask;
                        while (idx[slot] != 0) slot = (slot + 1) & mask;
                    }
                    if (uniqueCount + 1 >= keyOffset.length) {
                        int next = Math.max(uniqueCount + 2, keyOffset.length + (keyOffset.length >> 1));
                        keyOffset = Arrays.copyOf(keyOffset, next);
                    }
                    sylLen = sylStartPos + sylCount;
                    if (keyLen != sylCount) {
                        int diff = keyLen - sylCount;
                        if (nonBmpEntries == null) nonBmpEntries = new int[Math.max(32, diff)];
                        if (nonBmpCount + diff > nonBmpEntries.length) {
                            nonBmpEntries = Arrays.copyOf(nonBmpEntries,
                                    Math.max(nonBmpCount + diff, nonBmpEntries.length << 1));
                        }
                        for (int d = 0; d < diff; d++) nonBmpEntries[nonBmpCount++] = uniqueCount;
                    }
                    keyOffset[uniqueCount + 1] = keyBlobLen;
                    idx[slot] = hTag | (uniqueCount + 1);
                    uniqueCount++;
                    totalRows++;
                    return;
                }
                if ((stored & TAG_MASK) == hTag) {
                    int existing = (stored & ID_MASK) - 1;
                    int eStart = offs[existing];
                    if (offs[existing + 1] - eStart == keyLen
                            && equalsBlob(blob, eStart, keyStart, keyLen)) {
                        keyBlobLen = keyStart;
                        if (extraRows == null) extraRows = new HashMap<>(4);
                        List<short[]> list = extraRows.get(existing);
                        if (list == null) {
                            list = new ArrayList<>(2);
                            extraRows.put(existing, list);
                        }
                        list.add(Arrays.copyOfRange(syllableIds, sylStartPos, sylStartPos + sylCount));
                        totalRows++;
                        return;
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
            char[] blob = keyBlob;
            int[] offs = keyOffset;
            for (int id = 0; id < uniqueCount; id++) {
                int start = offs[id];
                int end = offs[id + 1];
                int h = 0;
                for (int i = start; i < end; i++) h = 31 * h + blob[i];
                int mixed = mixInt(h);
                int slot = mixed & newMask;
                while (next[slot] != 0) slot = (slot + 1) & newMask;
                next[slot] = (mixed & TAG_MASK) | (id + 1);
            }
            index = next;
            mask = newMask;
        }

        int find(char[] key, int len, int hash) {
            int mixed = mixInt(hash);
            int hTag = mixed & TAG_MASK;
            int slot = mixed & mask;
            int[] idx = index;
            int[] offs = keyOffset;
            char[] blob = keyBlob;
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

        int find(CharSequence key) {
            int len = key.length();
            int h = 0;
            for (int i = 0; i < len; i++) h = 31 * h + key.charAt(i);
            int mixed = mixInt(h);
            int hTag = mixed & TAG_MASK;
            int slot = mixed & mask;
            int[] idx = index;
            int[] offs = keyOffset;
            char[] blob = keyBlob;
            while (true) {
                int stored = idx[slot];
                if (stored == 0) return -1;
                if ((stored & TAG_MASK) == hTag) {
                    int id = (stored & ID_MASK) - 1;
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
                }
                slot = (slot + 1) & mask;
            }
        }

        List<short[]> extraRows(int id) {
            return extraRows == null ? null : extraRows.get(id);
        }

        String[] primaryRow(int id) {
            int start = sylStart(id);
            int count = sylEnd(id) - start;
            String[] row = new String[count];
            for (int i = 0; i < count; i++) row[i] = syllableDict[syllableIds[start + i] & 0xFFFF];
            return row;
        }

        String[][] getRows(int id) {
            String[] first = primaryRow(id);
            List<short[]> extras = extraRows(id);
            if (extras == null || extras.isEmpty()) return new String[][]{first};
            String[][] out = new String[1 + extras.size()][];
            out[0] = first;
            for (int r = 0; r < extras.size(); r++) {
                short[] raw = extras.get(r);
                String[] row = new String[raw.length];
                for (int i = 0; i < raw.length; i++) row[i] = syllableDict[raw[i] & 0xFFFF];
                out[r + 1] = row;
            }
            return out;
        }

        int neutralAt(String key, int at) {
            int id = find(key);
            if (id < 0) return -1;
            int start = sylStart(id);
            int len = sylEnd(id) - start;
            if (at < 0 || at >= len || !isNeutralTone(syllableDict[syllableIds[start + at] & 0xFFFF])) {
                return 0;
            }
            List<short[]> extras = extraRows(id);
            if (extras != null) {
                for (int r = 0; r < extras.size(); r++) {
                    short[] row = extras.get(r);
                    if (at >= row.length || !isNeutralTone(syllableDict[row[at] & 0xFFFF])) {
                        return 0;
                    }
                }
            }
            return 1;
        }

        private static boolean isNeutralTone(String syl) {
            char last = syl.charAt(syl.length() - 1);
            return last == '5' || last < '1' || last > '5';
        }
    }

    private static final class ParsedPhrases {
        final PhraseTable table;
        final int minPhraseLength;
        final int maxPhraseLength;
        final byte[] maxPhraseByFirstChar;

        ParsedPhrases(PhraseTable table, int minPhraseLength, int maxPhraseLength,
                      byte[] maxPhraseByFirstChar) {
            this.table = table;
            this.minPhraseLength = minPhraseLength;
            this.maxPhraseLength = maxPhraseLength;
            this.maxPhraseByFirstChar = maxPhraseByFirstChar;
        }
    }

    private static ParsedPhrases parsePhrases(byte[] source, int expectedRows, SlicePool pool) {
        PhraseTable table = new PhraseTable(expectedRows);
        byte[] maxByFirst = new byte[65536];
        int[] minMax = {Integer.MAX_VALUE, 2};
        int len = source.length;
        int pos = 0;
        while (pos < len) {
            byte firstByte = source[pos];
            if (firstByte == '\n') { pos++; continue; }
            if (firstByte == '\r') {
                if (pos + 1 < len && source[pos + 1] == '\n') { pos += 2; continue; }
                pos++;
                continue;
            }
            pos = parsePhraseLine(source, pos, len, table, maxByFirst, pool, minMax);
        }
        table.syllableDict = pool.toArray();
        return new ParsedPhrases(table, minMax[0] == Integer.MAX_VALUE ? 2 : minMax[0], minMax[1], maxByFirst);
    }

    /** Compact per-line phrase parser called 317k+ times so C2 compiles it to Tier 4 early. */
    private static int parsePhraseLine(byte[] source, int lineStart, int len,
                                       PhraseTable table, byte[] maxByFirst, SlicePool pool, int[] minMax) {
        int keyStart = table.keyBlobLen;
        if (keyStart + 64 > table.keyBlob.length) table.ensureKeySpace(64);
        char[] blob = table.keyBlob;
        int kPos = keyStart;
        int keyHash = 0;
        int textCodePoints = 0;
        int p = lineStart;
        boolean slowKey = false;

        while (p < len) {
            byte b0s = source[p];
            if (b0s >= -31 && b0s <= -17 && b0s != -19) {
                if (p + 2 >= len) { slowKey = true; break; }
                byte b1 = source[p + 1];
                byte b2 = source[p + 2];
                if (b1 >= -64 || b2 >= -64) { slowKey = true; break; }
                int ch = ((b0s & 0x0F) << 12) | ((b1 & 0x3F) << 6) | (b2 & 0x3F);
                if (kPos >= blob.length) {
                    table.keyBlobLen = kPos;
                    table.ensureKeySpace(64);
                    blob = table.keyBlob;
                }
                blob[kPos++] = (char) ch;
                keyHash = 31 * keyHash + ch;
                p += 3;
                textCodePoints++;
            } else if (b0s >= 0) {
                if (b0s == '\t') break;
                if (b0s == '\n' || b0s == '\r') throw new IllegalArgumentException("Malformed phrase row.");
                if (kPos >= blob.length) {
                    table.keyBlobLen = kPos;
                    table.ensureKeySpace(64);
                    blob = table.keyBlob;
                }
                blob[kPos++] = (char) b0s;
                keyHash = 31 * keyHash + b0s;
                p++;
                textCodePoints++;
            } else {
                slowKey = true;
                break;
            }
        }
        if (slowKey) {
            int[] out = decodePhraseKeySlow(source, lineStart, p, len, table, keyStart);
            p = out[0];
            kPos = out[1];
            keyHash = out[2];
            textCodePoints = out[3];
            blob = table.keyBlob;
        } else if (p >= len || source[p] != '\t' || p <= lineStart) {
            throw new IllegalArgumentException("Malformed phrase row.");
        }

        table.keyBlobLen = kPos;
        int keyLen = kPos - keyStart;
        if (textCodePoints < minMax[0]) minMax[0] = textCodePoints;
        if (textCodePoints > minMax[1]) minMax[1] = textCodePoints;
        char firstChar = blob[keyStart];
        if (!Character.isHighSurrogate(firstChar)) {
            int clamped = Math.min(255, textCodePoints);
            if ((maxByFirst[firstChar] & 0xFF) < clamped) {
                maxByFirst[firstChar] = (byte) clamped;
            }
        }

        int sylStartPos = table.sylLen;
        if (sylStartPos + textCodePoints > table.syllableIds.length) {
            table.ensureSylSpace(textCodePoints);
        }
        short[] sylArr = table.syllableIds;
        p++; // skip '\t'

        int count = 0;
        while (p < len) {
            byte lead = source[p];
            if (lead == '\n') { p++; break; }
            if (lead == '\r') {
                if (p + 1 < len && source[p + 1] == '\n') { p += 2; break; }
                if (p + 1 == len) { p++; break; }
            }
            int sylStart = p;
            long letters = 0L;
            int tone = 0;
            boolean fast = true;
            while (p < len) {
                byte bs = source[p];
                if (bs >= 'a' && bs <= 'z') {
                    if (bs == 'v' || tone != 0) fast = false;
                    else letters = (letters << 5) | (bs - ('a' - 1));
                    p++;
                } else if (bs == ' ' || bs == '\n') {
                    break;
                } else if (bs >= '1' && bs <= '5') {
                    if (tone != 0 || p == sylStart) fast = false;
                    else tone = bs - '0';
                    p++;
                } else if (bs == '\r' && (p + 1 == len || source[p + 1] == '\n')) {
                    break;
                } else if (bs == (byte) 0xC3 && p + 1 < len) {
                    byte b2 = source[p + 1];
                    if (b2 == (byte) 0xBC && tone == 0) {
                        letters = (letters << 5) | ('v' - ('a' - 1));
                        p += 2;
                    } else if (b2 == (byte) 0xAA && tone == 0) {
                        letters = (letters << 5) | 27;
                        p += 2;
                    } else {
                        fast = false;
                        p++;
                    }
                } else {
                    fast = false;
                    p++;
                }
            }
            int sylId;
            if (fast && tone != 0 && (p - sylStart) <= 9 && (letters >>> 35) == 0L) {
                sylId = pool.internPacked((letters << 3) | tone);
            } else {
                if (p == sylStart && p < len && source[p] == ' ') {
                    int sp = p;
                    while (sp < len && source[sp] == ' ') sp++;
                    if (sp == len || source[sp] == '\n'
                            || (source[sp] == '\r' && (sp + 1 == len || source[sp + 1] == '\n'))) {
                        p = sp;
                        continue;
                    }
                }
                sylId = canonicalSliceBytes(source, sylStart, p, pool);
            }
            if (count >= textCodePoints) {
                throw new IllegalArgumentException("Phrase reading does not align: "
                        + new String(table.keyBlob, keyStart, keyLen));
            }
            if (sylId < 0) {
                throw new IllegalArgumentException("Phrase has a malformed reading: "
                        + new String(table.keyBlob, keyStart, keyLen));
            }
            sylArr[sylStartPos + count] = (short) sylId;
            count++;
            if (p < len && source[p] == ' ') {
                p++;
                if (p < len && (source[p] == ' ' || source[p] == '\n' || source[p] == '\r')) {
                    int sp = p;
                    while (sp < len && source[sp] == ' ') sp++;
                    if (sp == len || source[sp] == '\n'
                            || (source[sp] == '\r' && (sp + 1 == len || source[sp + 1] == '\n'))) {
                        p = sp;
                    }
                }
            }
        }
        if (count != textCodePoints) {
            throw new IllegalArgumentException("Phrase reading does not align: "
                    + new String(table.keyBlob, keyStart, keyLen));
        }

        table.putDecodedDirect(keyStart, keyLen, keyHash, sylStartPos, count);
        return p;
    }

    private static int[] decodePhraseKeySlow(byte[] source, int lineStart, int p, int len,
                                             PhraseTable table, int keyStart) {
        int tab = p;
        while (tab < len && source[tab] != '\t' && source[tab] != '\n' && source[tab] != '\r') tab++;
        if (tab >= len || source[tab] != '\t' || tab <= lineStart) {
            throw new IllegalArgumentException("Malformed phrase row.");
        }
        String decoded = new String(source, lineStart, tab - lineStart, StandardCharsets.UTF_8);
        table.keyBlobLen = keyStart;
        table.ensureKeySpace(decoded.length());
        char[] blob = table.keyBlob;
        int kPos = keyStart;
        int keyHash = 0;
        for (int i = 0, dn = decoded.length(); i < dn; i++) {
            char c = decoded.charAt(i);
            blob[kPos++] = c;
            keyHash = 31 * keyHash + c;
        }
        return new int[]{tab, kPos, keyHash, decoded.codePointCount(0, decoded.length())};
    }

    // ---------------------------------------------------------------- Packed syllable interner

    private static int canonicalSliceBytes(byte[] src, int start, int end, SlicePool pool) {
        while (start < end && (src[start] & 0xFF) <= ' ') start++;
        while (end > start && (src[end - 1] & 0xFF) <= ' ') end--;
        int byteLen = end - start;
        if (byteLen < 2) return -1;
        int tone = (src[end - 1] & 0xFF) - '0';
        if (tone >= 1 && tone <= 5 && byteLen <= 9) {
            long letters = 0L;
            int letterCount = 0;
            boolean fast = true;
            for (int i = start; i < end - 1; i++) {
                int b = src[i] & 0xFF;
                if (b >= 'a' && b <= 'z' && b != 'v') {
                    if (++letterCount > 7) { fast = false; break; }
                    letters = (letters << 5) | (b - ('a' - 1));
                } else if (b == 0xC3 && i + 1 < end - 1) {
                    int b2 = src[i + 1] & 0xFF;
                    if (b2 == 0xBC && ++letterCount <= 7) {
                        letters = (letters << 5) | ('v' - ('a' - 1));
                        i++;
                    } else if (b2 == 0xAA && ++letterCount <= 7) {
                        letters = (letters << 5) | 27;
                        i++;
                    } else {
                        fast = false;
                        break;
                    }
                } else {
                    fast = false;
                    break;
                }
            }
            if (fast && letterCount > 0) {
                return pool.internPacked((letters << 3) | tone);
            }
        }
        String fallback = canonical(new String(src, start, end - start, StandardCharsets.UTF_8));
        return fallback == null ? -1 : pool.internString(fallback);
    }

    /**
     * Open-addressed syllable interner with a single-array L1-resident {@code long[]} fast path
     * packing both the 38-bit syllable key (high 48 bits) and 16-bit ID (low 16 bits).
     */
    private static final class SlicePool {
        private static final long KEY_MASK = 0xFFFF_FFFF_FFFF_0000L;
        private static final long ID_MASK = 0xFFFFL;

        private long[] packedTable; // (packedKey << 16) | id, 0 = empty
        private int packedMask;
        private int packedSize;

        private String[] strTable;
        private int[] strIds;
        private int strMask;
        private String[] byId;
        private int size;

        SlicePool(int initialCapacity) {
            int cap = 16;
            while (cap < initialCapacity) cap <<= 1;
            int pCap = cap << 1; // 4096 entries = 32 KiB single array (~34% load factor)
            packedTable = new long[pCap];
            packedMask = pCap - 1;
            strTable = new String[cap];
            strIds = new int[cap];
            strMask = cap - 1;
            byId = new String[initialCapacity];
        }

        int internPacked(long packedKey) {
            long shifted = packedKey << 16;
            int idx = mixPacked(packedKey) & packedMask;
            long[] table = packedTable;
            while (true) {
                long entry = table[idx];
                if ((entry & KEY_MASK) == shifted) return (int) (entry & ID_MASK);
                if (entry == 0L) return internPackedMiss(packedKey);
                idx = (idx + 1) & packedMask;
            }
        }

        private int internPackedMiss(long packedKey) {
            String created = unpackSyllable(packedKey);
            int id = internString(created);
            putPacked(packedKey, id);
            return id;
        }

        private void putPacked(long packedKey, int id) {
            if ((packedSize + 1) * 4 >= packedTable.length * 3) rehashPacked();
            long shifted = packedKey << 16;
            int idx = mixPacked(packedKey) & packedMask;
            long[] table = packedTable;
            while (table[idx] != 0L) {
                if ((table[idx] & KEY_MASK) == shifted) return;
                idx = (idx + 1) & packedMask;
            }
            table[idx] = shifted | (id & ID_MASK);
            packedSize++;
        }

        private void rehashPacked() {
            long[] old = packedTable;
            int newCap = old.length << 1;
            long[] next = new long[newCap];
            int newMask = newCap - 1;
            for (int i = 0; i < old.length; i++) {
                long e = old[i];
                if (e == 0L) continue;
                int idx = mixPacked(e >>> 16) & newMask;
                while (next[idx] != 0L) idx = (idx + 1) & newMask;
                next[idx] = e;
            }
            packedTable = next;
            packedMask = newMask;
        }

        int internString(String s) {
            int h = s.hashCode();
            int idx = (h ^ (h >>> 16)) & strMask;
            String[] tbl = strTable;
            while (true) {
                String existing = tbl[idx];
                if (existing == null) {
                    int id = size;
                    if (id == byId.length) byId = Arrays.copyOf(byId, byId.length * 2);
                    byId[id] = s;
                    tbl[idx] = s;
                    strIds[idx] = id;
                    size++;
                    if (size * 4 >= tbl.length * 3) rehashStrings();
                    return id;
                }
                if (existing.equals(s)) return strIds[idx];
                idx = (idx + 1) & strMask;
            }
        }

        private void rehashStrings() {
            String[] old = strTable;
            int[] oldIds = strIds;
            int newCap = old.length << 1;
            String[] next = new String[newCap];
            int[] nextIds = new int[newCap];
            int newMask = newCap - 1;
            for (int i = 0; i < old.length; i++) {
                String s = old[i];
                if (s == null) continue;
                int h = s.hashCode();
                int idx = (h ^ (h >>> 16)) & newMask;
                while (next[idx] != null) idx = (idx + 1) & newMask;
                next[idx] = s;
                nextIds[idx] = oldIds[i];
            }
            strTable = next;
            strIds = nextIds;
            strMask = newMask;
        }

        String[] toArray() {
            return Arrays.copyOf(byId, size);
        }

        private static String unpackSyllable(long packedKey) {
            char[] buf = new char[8];
            int pos = 8;
            buf[--pos] = (char) ('0' + (int) (packedKey & 7L));
            long v = packedKey >>> 3;
            while (v != 0L) {
                int code = (int) (v & 31L);
                v >>>= 5;
                if (code == 27) buf[--pos] = 'ê';
                else if (code == ('v' - ('a' - 1))) buf[--pos] = 'ü';
                else buf[--pos] = (char) (('a' - 1) + code);
            }
            return new String(buf, pos, 8 - pos);
        }

        private static int mixPacked(long x) {
            return (int) (((x ^ (x >>> 29)) * 0x9E3779B97F4A7C15L) >>> 48);
        }
    }

    // ---------------------------------------------------------------- Primitive IntIntMap & ByteJson

    /** Compact open-addressed codepoint-to-int map ({@code 0 = empty}, stores {@code key + 1}). */
    private static final class IntIntMap {
        private int[] keys; // key + 1, 0 = empty
        private int[] values;
        private int mask;
        int size;

        IntIntMap(int expectedEntries) {
            int cap = 16;
            while (cap * 7L < (expectedEntries + 1L) * 10L) cap <<= 1;
            keys = new int[cap];
            values = new int[cap];
            mask = cap - 1;
        }

        void put(int key, int value) {
            if ((size + 1L) * 10L >= keys.length * 7L) rehash();
            int stored = key + 1;
            int idx = mixInt(key) & mask;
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

        boolean putIfAbsent(int key, int value) {
            if ((size + 1L) * 10L >= keys.length * 7L) rehash();
            int stored = key + 1;
            int idx = mixInt(key) & mask;
            int[] ks = keys;
            while (true) {
                int k = ks[idx];
                if (k == 0) {
                    ks[idx] = stored;
                    values[idx] = value;
                    size++;
                    return true;
                }
                if (k == stored) return false;
                idx = (idx + 1) & mask;
            }
        }

        int getOrDefault(int key, int fallback) {
            int stored = key + 1;
            int idx = mixInt(key) & mask;
            int[] ks = keys;
            while (true) {
                int k = ks[idx];
                if (k == 0) return fallback;
                if (k == stored) return values[idx];
                idx = (idx + 1) & mask;
            }
        }

        private void rehash() {
            int[] oldK = keys;
            int[] oldV = values;
            int newCap = oldK.length << 1;
            int[] nextK = new int[newCap];
            int[] nextV = new int[newCap];
            int newMask = newCap - 1;
            for (int i = 0; i < oldK.length; i++) {
                int stored = oldK[i];
                if (stored == 0) continue;
                int idx = mixInt(stored - 1) & newMask;
                while (nextK[idx] != 0) idx = (idx + 1) & newMask;
                nextK[idx] = stored;
                nextV[idx] = oldV[i];
            }
            keys = nextK;
            values = nextV;
            mask = newMask;
        }
    }

    /** Strict zero-DOM streaming JSON byte parser for {@code model-vocab.json} and {@code digest.json}. */
    private static final class ByteJson {
        private final byte[] buf;
        private final int len;
        private final String errMsg;
        private int pos;

        ByteJson(byte[] buf, String errMsg) {
            this.buf = buf;
            this.len = buf.length;
            this.errMsg = errMsg;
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
                throw new IllegalArgumentException(errMsg);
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
            if (pos != len) throw new IllegalArgumentException(errMsg);
        }

        /**
         * Fast-path for unescaped single-codepoint JSON strings. Returns the code point and
         * advances {@code pos}, or returns {@code -1} without advancing on multi-char/escaped strings.
         */
        int tryReadSingleCodePointString() {
            skipWs();
            byte[] b = buf;
            int p = pos;
            int n = len;
            if (p >= n || b[p] != '"') throw new IllegalArgumentException(errMsg);
            p++;
            if (p >= n) throw new IllegalArgumentException(errMsg);
            byte b0s = b[p];
            if ((b0s & 0xF0) == 0xE0 && p + 3 < n && b[p + 3] == '"') {
                int b1 = b[p + 1] & 0xFF;
                int b2 = b[p + 2] & 0xFF;
                if ((b1 & 0xC0) == 0x80 && (b2 & 0xC0) == 0x80) {
                    int ch = ((b0s & 0x0F) << 12) | ((b1 & 0x3F) << 6) | (b2 & 0x3F);
                    if (ch >= 0x800 && (ch < 0xD800 || ch > 0xDFFF)) {
                        pos = p + 4;
                        return ch;
                    }
                }
            } else if (b0s >= 0x20 && b0s != '"' && b0s != '\\'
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
            return -1;
        }

        int readCanonicalSyllable(SlicePool pool) {
            skipWs();
            byte[] b = buf;
            int n = len;
            if (pos >= n || b[pos] != '"') throw new IllegalArgumentException(errMsg);
            int start = pos + 1;
            int p = start;
            boolean hasEscape = false;
            while (p < n) {
                byte c = b[p];
                if (c == '"') {
                    pos = p + 1;
                    if (!hasEscape) {
                        return canonicalSliceBytes(b, start, p, pool);
                    }
                    String decoded = decodeEscaped(start, p);
                    String canon = canonical(decoded);
                    return canon == null ? -1 : pool.internString(canon);
                }
                if (c == '\\') {
                    hasEscape = true;
                    p += 2;
                    continue;
                }
                if (c >= 0 && c < 0x20) throw new IllegalArgumentException(errMsg);
                p++;
            }
            throw new IllegalArgumentException(errMsg);
        }

        String readString() {
            skipWs();
            if (pos >= len || buf[pos] != '"') throw new IllegalArgumentException(errMsg);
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
                if (c >= 0 && c < 0x20) throw new IllegalArgumentException(errMsg);
                pos++;
            }
            throw new IllegalArgumentException(errMsg);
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
                if (++i >= n) throw new IllegalArgumentException(errMsg);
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
                        if (i + 4 >= n) throw new IllegalArgumentException(errMsg);
                        int hex = 0;
                        for (int k = 1; k <= 4; k++) {
                            int d = Character.digit(raw.charAt(i + k), 16);
                            if (d < 0) throw new IllegalArgumentException(errMsg);
                            hex = (hex << 4) | d;
                        }
                        sb.append((char) hex);
                        i += 4;
                        break;
                    default:
                        throw new IllegalArgumentException(errMsg);
                }
            }
            return sb.toString();
        }

        int readInt() {
            skipWs();
            if (pos >= len) throw new IllegalArgumentException(errMsg);
            boolean neg = false;
            if (buf[pos] == '-') {
                neg = true;
                pos++;
                if (pos >= len) throw new IllegalArgumentException(errMsg);
            }
            int start = pos;
            long val = 0;
            if (buf[pos] == '0') {
                pos++;
            } else if (buf[pos] >= '1' && buf[pos] <= '9') {
                while (pos < len && buf[pos] >= '0' && buf[pos] <= '9') {
                    val = val * 10 + (buf[pos++] - '0');
                    if (val > 2_147_483_648L) throw new IllegalArgumentException(errMsg);
                }
            } else {
                throw new IllegalArgumentException(errMsg);
            }
            if (pos == start) throw new IllegalArgumentException(errMsg);
            if (pos < len && (buf[pos] == '.' || buf[pos] == 'e' || buf[pos] == 'E')) {
                throw new IllegalArgumentException(errMsg);
            }
            long signed = neg ? -val : val;
            if (signed < Integer.MIN_VALUE || signed > Integer.MAX_VALUE) {
                throw new IllegalArgumentException(errMsg);
            }
            return (int) signed;
        }

        void skipValue() {
            skipWs();
            if (pos >= len) throw new IllegalArgumentException(errMsg);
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
                // Skip JSON number
                if (buf[pos] == '-') pos++;
                int ns = pos;
                while (pos < len && buf[pos] >= '0' && buf[pos] <= '9') pos++;
                if (pos == ns) throw new IllegalArgumentException(errMsg);
                if (pos < len && buf[pos] == '.') {
                    pos++;
                    int fs = pos;
                    while (pos < len && buf[pos] >= '0' && buf[pos] <= '9') pos++;
                    if (pos == fs) throw new IllegalArgumentException(errMsg);
                }
                if (pos < len && (buf[pos] == 'e' || buf[pos] == 'E')) {
                    pos++;
                    if (pos < len && (buf[pos] == '+' || buf[pos] == '-')) pos++;
                    int es = pos;
                    while (pos < len && buf[pos] >= '0' && buf[pos] <= '9') pos++;
                    if (pos == es) throw new IllegalArgumentException(errMsg);
                }
            }
        }
    }

    private static int indexOfByte(byte[] src, byte target, int start, int end) {
        for (int i = start; i < end; i++) {
            if (src[i] == target) return i;
        }
        return -1;
    }

    private static int mixInt(int h) {
        h ^= h >>> 16;
        h *= 0x85ebca6b;
        h ^= h >>> 13;
        h *= 0xc2b2ae35;
        h ^= h >>> 16;
        return h;
    }

    /** Canonical numbered reading: lowercase letters plus one tone digit, neutral 5. */
    public static String canonical(String raw) {
        if (raw == null) return null;
        String value = raw.trim().toLowerCase(Locale.ROOT)
                .replace("u:", "ü").replace('v', 'ü');
        Matcher matcher = NUMBERED.matcher(value);
        return matcher.matches() ? value : null;
    }

    public static boolean isHan(String value) {
        return value != null && value.length() > 0 && isHanCp(value.codePointAt(0));
    }

    static boolean isHanCp(int cp) {
        if (cp >= 0x4E00 && cp <= 0x9FCC) return true;
        if (cp < 0x2E80) return false;
        return Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN;
    }

    static String[] points(String text) {
        if (text == null || text.isEmpty()) return EMPTY_STRINGS;
        int len = text.length();
        int count = text.codePointCount(0, len);
        String[] out = new String[count];
        for (int index = 0, at = 0; index < count; index++) {
            int codePoint = text.codePointAt(at);
            out[index] = codePoint <= 0xFFFF
                    ? String.valueOf((char) codePoint)
                    : new String(Character.toChars(codePoint));
            at += Character.charCount(codePoint);
        }
        return out;
    }

    static String join(String[] points, int start, int end) {
        if (start >= end) return "";
        if (end - start == 1) return points[start];
        StringBuilder out = new StringBuilder();
        for (int index = start; index < end; index++) out.append(points[index]);
        return out.toString();
    }

    private static String string(JsonObject object, String name) {
        JsonElement value = object.get(name);
        return value == null || value.isJsonNull() ? null : value.getAsString();
    }
}
