package com.eza.spicyex.lyrics.language.mandarin;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;

import java.io.IOException;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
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

    private static final class PhraseSelection {
        final String[] readings;
        final int start;
        final int end;

        PhraseSelection(String[] readings, int start, int end) {
            this.readings = readings;
            this.start = start;
            this.end = end;
        }
    }

    private static final class Prepared {
        final String character;
        final String normalized;
        final String modelCharacter;
        final boolean han;
        final CharacterEntry entry;
        final String[] digestReadings;
        final boolean inModelVocabulary;

        Prepared(String character, String normalized, String modelCharacter, boolean han,
                 CharacterEntry entry, String[] digestReadings, boolean inModelVocabulary) {
            this.character = character;
            this.normalized = normalized;
            this.modelCharacter = modelCharacter;
            this.han = han;
            this.entry = entry;
            this.digestReadings = digestReadings;
            this.inModelVocabulary = inModelVocabulary;
        }
    }

    private final Map<String, CharacterEntry> characters;
    private final Map<String, String[]> digest;
    private final PhraseTable phrases;
    private final Map<String, String> shadow;
    private final String[] tokens;
    private final Map<String, Integer> tokenToIndex;
    private final int padIndex;
    private final int unkIndex;
    private final int bosIndex;
    private final int eosIndex;
    private final String[] classes;
    private final G2pMModel model;
    private final int maxPhraseLength;
    /** Max phrase length starting with each BMP char; prunes unsuccessful phrase scans. */
    private final byte[] maxPhraseByFirstChar;

    private MandarinG2pM(Map<String, CharacterEntry> characters, Map<String, String[]> digest,
                         PhraseTable phrases, int maxPhraseLength,
                         byte[] maxPhraseByFirstChar,
                         Map<String, String> shadow,
                         String[] tokens, Map<String, Integer> tokenToIndex,
                         int padIndex, int unkIndex, int bosIndex, int eosIndex,
                         String[] classes, G2pMModel model) {
        this.characters = characters;
        this.digest = digest;
        this.phrases = phrases;
        this.shadow = shadow;
        this.tokens = tokens;
        this.tokenToIndex = tokenToIndex;
        this.padIndex = padIndex;
        this.unkIndex = unkIndex;
        this.bosIndex = bosIndex;
        this.eosIndex = eosIndex;
        this.classes = classes;
        this.model = model;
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

    private int maxPhraseStartingWith(String first) {
        if (first.length() == 1) {
            int limit = maxPhraseByFirstChar[first.charAt(0)] & 0xFF;
            return limit == 255 ? maxPhraseLength : limit;
        }
        return maxPhraseLength;
    }

    /** Parsed counts and construction facts for pack receipts and tests. */
    public int characterCount() {
        return characters.size();
    }

    public int phraseCount() {
        return phrases.totalRows;
    }

    public int digestCount() {
        return digest.size();
    }

    public int shadowCount() {
        return shadow.size();
    }

    public int classCount() {
        return classes.length;
    }

    public int vocabularySize() {
        return tokens.length;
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
        return shadow.getOrDefault(character, character);
    }

    /** The exact g2pM token sequence the reader would build: BOS, line, EOS. */
    public int[] modelInputIds(String text) {
        String[] source = points(text == null ? "" : text);
        int[] ids = new int[source.length + 2];
        ids[0] = bosIndex;
        for (int index = 0; index < source.length; index++) {
            String character = source[index];
            String normalized = normalize(character);
            String modelCharacter = isHan(character) && tokenToIndex.containsKey(character)
                    ? character : normalized;
            Integer id = tokenToIndex.get(modelCharacter);
            ids[index + 1] = id == null ? unkIndex : id;
        }
        ids[ids.length - 1] = eosIndex;
        return ids;
    }

    /** Dense logits for explicit positions in {@link #modelInputIds(String)}, for parity checks. */
    public float[][] logits(String text, int[] positions) {
        return model.logits(modelInputIds(text), positions);
    }

    /** Read with the full model-first policy, used by the eza式 lane. */
    public Line read(String text) {
        String input = text == null ? "" : text;
        String[] source = points(input);
        Prepared[] prepared = prepare(source);

        Map<Integer, PhraseSelection> exact = new HashMap<>();
        Map<Integer, PhraseSelection> fill = new HashMap<>();
        boolean wholeHan = prepared.length > 0;
        for (Prepared item : prepared) {
            if (!item.han) {
                wholeHan = false;
                break;
            }
        }
        if (wholeHan) {
            PhraseSelection whole = phraseForRun(join(normalized(prepared), 0, prepared.length));
            if (whole != null) {
                PhraseSelection shared = new PhraseSelection(whole.readings, 0, prepared.length);
                for (int index = 0; index < prepared.length; index++) {
                    exact.put(index, shared);
                }
            }
        }
        if (exact.isEmpty()) {
            for (int[] run : hanRuns(prepared)) fillFromPhrases(prepared, run[0], run[1], fill);
        }

        List<Integer> modelPositions = new ArrayList<>();
        for (int index = 0; index < prepared.length; index++) {
            Prepared item = prepared[index];
            if (!item.han || exact.containsKey(index)) continue;
            if (item.digestReadings.length > 1 && item.inModelVocabulary) modelPositions.add(index);
        }

        Map<Integer, float[]> logits = new HashMap<>();
        int modelTokens = 0;
        if (!modelPositions.isEmpty()) {
            int[] ids = new int[prepared.length + 2];
            ids[0] = bosIndex;
            for (int index = 0; index < prepared.length; index++) {
                Integer id = tokenToIndex.get(prepared[index].modelCharacter);
                ids[index + 1] = id == null ? unkIndex : id;
            }
            ids[ids.length - 1] = eosIndex;
            modelTokens = ids.length;
            int[] positions = new int[modelPositions.size()];
            for (int at = 0; at < positions.length; at++) positions[at] = modelPositions.get(at) + 1;
            float[][] raw = model.logits(ids, positions);
            for (int at = 0; at < raw.length; at++) {
                logits.put(modelPositions.get(at), raw[at]);
            }
        }

        Counts counts = new Counts();
        counts.total = source.length;
        List<Syllable> syllables = new ArrayList<>(source.length);
        String[] normalizedChars = normalized(prepared);

        for (int index = 0; index < prepared.length; index++) {
            Prepared item = prepared[index];
            if (!item.han) {
                syllables.add(new Syllable(Status.PASSTHROUGH, index, item.character,
                        item.normalized, null, null, null, null, -1, -1, null));
                counts.passthrough++;
                continue;
            }
            PhraseSelection phrase = exact.get(index);
            String exactReading = phrase == null ? null : phrase.readings[index - phrase.start];
            PhraseSelection fillPhrase = fill.get(index);
            String fillReading = fillPhrase == null ? null : fillPhrase.readings[0];
            float[] positionLogits = logits.get(index);
            String modelReading = positionLogits == null ? null : topReading(positionLogits);
            String[] candidates = item.entry != null ? item.entry.candidates : item.digestReadings;

            String raw;
            String basis;
            int contextStart = -1;
            int contextEnd = -1;
            if (exactReading != null) {
                raw = exactReading;
                basis = "phrase";
                contextStart = phrase.start;
                contextEnd = phrase.end;
                counts.phrase++;
            } else if (modelReading != null) {
                raw = modelReading;
                basis = "model";
                contextStart = 0;
                contextEnd = normalizedChars.length;
                counts.model++;
            } else if (fillReading != null) {
                raw = fillReading;
                basis = "phrase";
                contextStart = fillPhrase.start;
                contextEnd = fillPhrase.end;
                counts.phrase++;
            } else if (item.entry != null) {
                raw = item.entry.defaultReading;
                basis = "character";
                counts.character++;
            } else if (item.digestReadings.length == 1) {
                raw = item.digestReadings[0];
                basis = "character";
                counts.character++;
            } else {
                syllables.add(new Syllable(Status.UNAVAILABLE, index, item.character,
                        item.normalized, null, null,
                        item.entry != null ? "no-reading" : "no-character-data",
                        candidates, -1, -1, positionLogits));
                counts.unavailable++;
                continue;
            }
            syllables.add(new Syllable(Status.READING, index, item.character, item.normalized,
                    raw, basis, null, candidates, contextStart, contextEnd, positionLogits));
        }
        return new Line(input, join(normalizedChars, 0, normalizedChars.length), syllables, counts,
                modelTokens, modelPositions.size());
    }

    private Prepared[] prepare(String[] source) {
        Prepared[] prepared = new Prepared[source.length];
        for (int index = 0; index < source.length; index++) {
            String character = source[index];
            String normalized = shadow.getOrDefault(character, character);
            boolean han = isHan(character);
            CharacterEntry entry = null;
            if (han) {
                entry = characters.get(character);
                if (entry == null) entry = characters.get(normalized);
            }
            String modelCharacter = han && tokenToIndex.containsKey(character) ? character : normalized;
            String[] readings = new String[0];
            if (han) {
                String[] original = digest.get(character);
                readings = original == null ? new String[0] : original;
            }
            prepared[index] = new Prepared(character, normalized, modelCharacter, han, entry,
                    readings, han && tokenToIndex.containsKey(modelCharacter));
        }
        return prepared;
    }

    private static String[] normalized(Prepared[] prepared) {
        String[] out = new String[prepared.length];
        for (int index = 0; index < prepared.length; index++) out[index] = prepared[index].normalized;
        return out;
    }

    private PhraseSelection phraseForRun(String run) {
        int id = phrases.find(run);
        if (id < 0) return null;
        if (!phrases.hasExtraRows(id)) {
            return new PhraseSelection(phrases.primaryRow(id), 0, 0);
        }
        String[][] rows = phrases.getRows(id);
        String[] first = rows[0];
        for (int i = 1; i < rows.length; i++) {
            if (!Arrays.equals(first, rows[i])) return null;
        }
        return new PhraseSelection(first, 0, 0);
    }

    /**
     * Longest unambiguous phrase reading for every position the caller did not resolve. Equal
     * length conflicts with different readings leave the position at its character default.
     */
    private void fillFromPhrases(Prepared[] prepared, int start, int end,
                                 Map<Integer, PhraseSelection> target) {
        int runLen = end - start;
        if (runLen < 2) return;
        int[] bestLen = new int[runLen];
        String[] bestReading = new String[runLen];
        boolean[] ambiguous = new boolean[runLen];
        int[] bestStart = new int[runLen];
        int[] bestFinish = new int[runLen];
        StringBuilder keyBuf = new StringBuilder(Math.min(maxPhraseLength, runLen) * 2);
        int[] charEnds = new int[Math.min(maxPhraseLength, runLen) + 1];

        for (int offset = start; offset < end; offset++) {
            int maxForFirst = maxPhraseStartingWith(prepared[offset].normalized);
            int limit = Math.min(maxForFirst, end - offset);
            if (limit < 2) continue;
            // Build longest prefix once and shrink length for shorter candidates.
            keyBuf.setLength(0);
            for (int k = 0; k < limit; k++) {
                keyBuf.append(prepared[offset + k].normalized);
                charEnds[k + 1] = keyBuf.length();
            }
            for (int length = limit; length >= 2; length--) {
                keyBuf.setLength(charEnds[length]);
                int entryId = phrases.find(keyBuf);
                if (entryId < 0) continue;
                int sylStart = phrases.sylOffset[entryId];
                for (int offsetInPhrase = 0; offsetInPhrase < length; offsetInPhrase++) {
                    int rel = (offset - start) + offsetInPhrase;
                    String reading = phrases.syllableAt(sylStart + offsetInPhrase);
                    int cur = bestLen[rel];
                    if (length > cur) {
                        bestLen[rel] = length;
                        bestReading[rel] = reading;
                        ambiguous[rel] = false;
                        bestStart[rel] = offset;
                        bestFinish[rel] = offset + length;
                    } else if (length == cur && !ambiguous[rel] && !reading.equals(bestReading[rel])) {
                        ambiguous[rel] = true;
                    }
                }
                List<short[]> extras = phrases.extraRows(entryId);
                if (extras != null) {
                    for (int r = 0; r < extras.size(); r++) {
                        short[] row = extras.get(r);
                        for (int offsetInPhrase = 0; offsetInPhrase < length; offsetInPhrase++) {
                            int rel = (offset - start) + offsetInPhrase;
                            String reading = phrases.syllableById(row[offsetInPhrase]);
                            int cur = bestLen[rel];
                            if (length > cur) {
                                bestLen[rel] = length;
                                bestReading[rel] = reading;
                                ambiguous[rel] = false;
                                bestStart[rel] = offset;
                                bestFinish[rel] = offset + length;
                            } else if (length == cur && !ambiguous[rel] && !reading.equals(bestReading[rel])) {
                                ambiguous[rel] = true;
                            }
                        }
                    }
                }
            }
        }
        for (int rel = 0; rel < runLen; rel++) {
            if (bestLen[rel] > 0 && !ambiguous[rel]) {
                target.put(start + rel, new PhraseSelection(
                        new String[] {bestReading[rel]}, bestStart[rel], bestFinish[rel]));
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
        String[] source = points(text == null ? "" : text);
        List<PhraseMatch> matches = new ArrayList<>();
        for (int start = 0; start < source.length; ) {
            if (!isHan(source[start])) {
                start++;
                continue;
            }
            int end = start;
            while (end < source.length && isHan(source[end])) end++;
            for (int offset = start; offset < end; offset++) {
                String firstNorm = normalize(source[offset]);
                int limit = Math.min(maxPhraseStartingWith(firstNorm), end - offset);
                if (limit < 2) continue;
                StringBuilder key = new StringBuilder(limit * 2);
                int[] charEnds = new int[limit + 1];
                for (int k = 0; k < limit; k++) {
                    key.append(k == 0 ? firstNorm : normalize(source[offset + k]));
                    charEnds[k + 1] = key.length();
                }
                for (int length = limit; length >= 2; length--) {
                    key.setLength(charEnds[length]);
                    int id = phrases.find(key);
                    if (id < 0) continue;
                    String[][] rows = phrases.getRows(id);
                    Set<String> distinct = new LinkedHashSet<>();
                    for (String[] reading : rows) distinct.add(String.join(" ", reading));
                    matches.add(new PhraseMatch(key.toString(), offset, offset + length,
                            distinct.toArray(new String[0])));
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

    private static List<int[]> hanRuns(Prepared[] prepared) {
        List<int[]> runs = new ArrayList<>();
        int start = -1;
        for (int index = 0; index < prepared.length; index++) {
            if (prepared[index].han) {
                if (start < 0) start = index;
            } else if (start >= 0) {
                runs.add(new int[] {start, index});
                start = -1;
            }
        }
        if (start >= 0) runs.add(new int[] {start, prepared.length});
        return runs;
    }

    private static int maxPhraseLength(Map<String, String[][]> phrases) {
        int maximum = 2;
        for (String key : phrases.keySet()) {
            int length = points(key).length;
            if (length > maximum) maximum = length;
        }
        return maximum;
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

        ParsedVocab vocab = parseVocabulary(vocabJson);
        String[] vocabulary = vocab.tokens;
        int expectedVocab = counts.get("vocab").getAsInt();
        if (vocabulary.length != expectedVocab) {
            throw new IllegalArgumentException("Model vocabulary count differs from the manifest.");
        }
        SlicePool syllablePool = new SlicePool(2048);
        String[] classes = parseClasses(text(classesText), syllablePool);
        if (classes.length != counts.get("classes").getAsInt()) {
            throw new IllegalArgumentException("Class count differs from the manifest.");
        }
        Map<String, CharacterEntry> characters = parseCharacters(text(charactersTsv), syllablePool);
        if (characters.size() != counts.get("characters").getAsInt()) {
            throw new IllegalArgumentException("Character count differs from the manifest.");
        }
        Map<String, String> shadow = parseShadow(text(t2sTsv));
        if (shadow.size() != counts.get("t2s").getAsInt()) {
            throw new IllegalArgumentException("T2S count differs from the manifest.");
        }
        Map<String, String[]> digest = parseDigest(text(digestJson), syllablePool);
        if (digest.size() != counts.get("digest").getAsInt()) {
            throw new IllegalArgumentException("Digest count differs from the manifest.");
        }
        int expectedPhrases = counts.get("phrases").getAsInt();
        ParsedPhrases parsedPhrases = parsePhrases(phrasesTsv, expectedPhrases, syllablePool);
        if (parsedPhrases.table.totalRows != expectedPhrases) {
            throw new IllegalArgumentException("Phrase count differs from the manifest.");
        }
        PhraseTable phrases = parsedPhrases.table;

        Map<String, Integer> tokenToIndex = new HashMap<>(vocabulary.length * 2);
        for (int index = 0; index < vocabulary.length; index++) {
            if (tokenToIndex.put(vocabulary[index], index) != null) {
                throw new IllegalArgumentException("Duplicate model vocabulary token.");
            }
        }
        int pad = vocab.padIndex;
        int unk = vocab.unkIndex;
        int bos = vocab.bosIndex;
        int eos = vocab.eosIndex;
        if (!"<PAD>".equals(vocabulary[pad]) || !"<UNK>".equals(vocabulary[unk])
                || !"시".equals(vocabulary[bos]) || !"끝".equals(vocabulary[eos])) {
            throw new IllegalArgumentException("Special tokens differ from the pinned g2pM vocabulary.");
        }

        G2pMModel model = new G2pMModel(parseTensors(modelJson, modelBytes),
                vocabulary.length, classes.length);
        return new MandarinG2pM(characters, digest, phrases, parsedPhrases.maxPhraseLength,
                parsedPhrases.maxPhraseByFirstChar,
                shadow, vocabulary, tokenToIndex, pad, unk, bos, eos, classes, model);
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

    private static final class ParsedVocab {
        final String[] tokens;
        final int padIndex;
        final int unkIndex;
        final int bosIndex;
        final int eosIndex;

        ParsedVocab(String[] tokens, int padIndex, int unkIndex, int bosIndex, int eosIndex) {
            this.tokens = tokens;
            this.padIndex = padIndex;
            this.unkIndex = unkIndex;
            this.bosIndex = bosIndex;
            this.eosIndex = eosIndex;
        }
    }

    private static ParsedVocab parseVocabulary(byte[] source) {
        JsonObject root = JsonParser.parseString(text(source)).getAsJsonObject();
        JsonArray tokens = root.getAsJsonArray("tokens");
        if (tokens == null || tokens.size() == 0) {
            throw new IllegalArgumentException("Model vocabulary is empty.");
        }
        String[] out = new String[tokens.size()];
        for (int index = 0; index < out.length; index++) {
            JsonElement token = tokens.get(index);
            if (token == null || !token.isJsonPrimitive() || !token.getAsJsonPrimitive().isString()) {
                throw new IllegalArgumentException("Model vocabulary token is invalid.");
            }
            out[index] = token.getAsString();
        }
        return new ParsedVocab(out, root.get("padIndex").getAsInt(), root.get("unkIndex").getAsInt(),
                root.get("bosIndex").getAsInt(), root.get("eosIndex").getAsInt());
    }

    private static String[] parseClasses(String source, SlicePool pool) {
        List<String> classes = new ArrayList<>(1024);
        Set<String> seen = new LinkedHashSet<>(1536);
        int len = source.length();
        int lineStart = 0;
        while (lineStart < len) {
            int nl = source.indexOf('\n', lineStart);
            int lineEnd = nl < 0 ? len : nl;
            int end = lineEnd > lineStart && source.charAt(lineEnd - 1) == '\r' ? lineEnd - 1 : lineEnd;
            if (end > lineStart) {
                String canonical = canonicalSlice(source, lineStart, end, pool);
                if (canonical == null) throw new IllegalArgumentException("Malformed g2pM class label.");
                if (!seen.add(canonical)) throw new IllegalArgumentException("Duplicate g2pM class label.");
                classes.add(canonical);
            }
            lineStart = nl < 0 ? len : nl + 1;
        }
        if (classes.isEmpty()) throw new IllegalArgumentException("Class table is empty.");
        return classes.toArray(new String[0]);
    }

    private static Map<String, CharacterEntry> parseCharacters(String source, SlicePool pool) {
        Map<String, CharacterEntry> out = new HashMap<>(65_536);
        int len = source.length();
        int lineStart = 0;
        String[] candidateScratch = new String[16];
        while (lineStart < len) {
            int nl = source.indexOf('\n', lineStart);
            int lineEnd = nl < 0 ? len : nl;
            int end = lineEnd > lineStart && source.charAt(lineEnd - 1) == '\r' ? lineEnd - 1 : lineEnd;
            if (end > lineStart) {
                int t1 = indexOfChar(source, '\t', lineStart, end);
                int t2 = t1 < 0 ? -1 : indexOfChar(source, '\t', t1 + 1, end);
                int t3 = t2 < 0 ? -1 : indexOfChar(source, '\t', t2 + 1, end);
                if (t1 < 0 || t2 < 0 || t3 < 0 || indexOfChar(source, '\t', t3 + 1, end) >= 0) {
                    throw new IllegalArgumentException("Malformed character row.");
                }
                int codePoint = parseHexCodePoint(source, lineStart, t1);
                String character = codePoint <= 0xFFFF
                        ? String.valueOf((char) codePoint)
                        : new String(Character.toChars(codePoint));
                String defaultReading = canonicalSlice(source, t1 + 1, t2, pool);
                int candCount = 0;
                int segStart = t2 + 1;
                while (segStart <= t3) {
                    int comma = indexOfChar(source, ',', segStart, t3);
                    int segEnd = comma < 0 ? t3 : comma;
                    String cand = canonicalSlice(source, segStart, segEnd, pool);
                    if (cand != null && !containsPrefix(candidateScratch, candCount, cand)) {
                        if (candCount == candidateScratch.length) {
                            candidateScratch = Arrays.copyOf(candidateScratch, candCount * 2);
                        }
                        candidateScratch[candCount++] = cand;
                    }
                    if (comma < 0) break;
                    segStart = comma + 1;
                }
                String[] candidates = Arrays.copyOf(candidateScratch, candCount);
                String defaultSource;
                int srcLen = t3 + 1 <= end ? end - (t3 + 1) : 0;
                if (srcLen == 4 && source.regionMatches(t3 + 1, "8105", 0, 4)) {
                    defaultSource = "8105";
                } else if (srcLen == 6 && source.regionMatches(t3 + 1, "pinyin", 0, 6)) {
                    defaultSource = "pinyin";
                } else {
                    throw new IllegalArgumentException("Character row has inconsistent readings.");
                }
                if (defaultReading == null || candidates.length == 0
                        || !contains(candidates, defaultReading)) {
                    throw new IllegalArgumentException("Character row has inconsistent readings.");
                }
                if (out.put(character, new CharacterEntry(defaultReading, candidates, defaultSource)) != null) {
                    throw new IllegalArgumentException("Duplicate character row.");
                }
            }
            lineStart = nl < 0 ? len : nl + 1;
        }
        return out;
    }

    private static Map<String, String> parseShadow(String source) {
        Map<String, String> out = new HashMap<>(4096);
        int len = source.length();
        int lineStart = 0;
        while (lineStart < len) {
            int nl = source.indexOf('\n', lineStart);
            int lineEnd = nl < 0 ? len : nl;
            int end = lineEnd > lineStart && source.charAt(lineEnd - 1) == '\r' ? lineEnd - 1 : lineEnd;
            if (end > lineStart) {
                int tab = indexOfChar(source, '\t', lineStart, end);
                if (tab < 0 || indexOfChar(source, '\t', tab + 1, end) >= 0) {
                    throw new IllegalArgumentException("Malformed traditional/simplified row.");
                }
                if (source.codePointCount(lineStart, tab) != 1
                        || source.codePointCount(tab + 1, end) != 1) {
                    throw new IllegalArgumentException("Malformed traditional/simplified row.");
                }
                String from = source.substring(lineStart, tab);
                String to = source.substring(tab + 1, end);
                if (from.equals(to)) {
                    throw new IllegalArgumentException("Malformed traditional/simplified row.");
                }
                out.put(from, to);
            }
            lineStart = nl < 0 ? len : nl + 1;
        }
        return out;
    }

    private static Map<String, String[]> parseDigest(String source, SlicePool pool) {
        Map<String, String[]> out = new HashMap<>(8192);
        List<String> readings = new ArrayList<>(8);
        try (JsonReader reader = new JsonReader(new StringReader(source))) {
            reader.beginObject();
            while (reader.hasNext()) {
                String character = reader.nextName();
                if (character.codePointCount(0, character.length()) != 1) {
                    throw new IllegalArgumentException("Malformed digest entry.");
                }
                readings.clear();
                reader.beginArray();
                while (reader.hasNext()) {
                    String raw = reader.nextString();
                    String canonical = canonicalSlice(raw, 0, raw.length(), pool);
                    if (canonical == null) throw new IllegalArgumentException("Malformed digest reading.");
                    readings.add(canonical);
                }
                reader.endArray();
                if (readings.isEmpty()) throw new IllegalArgumentException("Empty digest entry.");
                out.put(character, readings.toArray(new String[0]));
            }
            reader.endObject();
        } catch (IOException | IllegalStateException invalid) {
            throw new IllegalArgumentException("Malformed digest entry.", invalid);
        }
        return out;
    }

    /**
     * Compact flat open-addressed table for phrases.tsv: stores keys in a single {@code char[]}
     * blob and readings as {@code short[]} indices into the interned syllable dictionary, avoiding
     * ~1.3M heap objects during pack load and enabling zero-allocation {@link CharSequence} probes.
     */
    private static final class PhraseTable {
        char[] keyBlob;
        int keyBlobLen;
        int[] keyOffset;
        short[] syllableIds;
        int sylLen;
        int[] sylOffset;
        int[] index;
        int mask;
        int uniqueCount;
        int totalRows;
        Map<Integer, List<short[]>> extraRows;
        String[] syllableDict;

        PhraseTable(int expectedRows) {
            int initEntries = Math.max(16, expectedRows);
            int cap = 16;
            while (cap * 7L < (initEntries + 1L) * 10L) cap <<= 1;
            int initKeyChars = Math.max(64, (int) Math.min((long) initEntries * 3L, 1_100_000L));
            int initSyls = Math.max(64, (int) Math.min((long) initEntries * 3L, 1_100_000L));
            this.keyBlob = new char[initKeyChars];
            this.keyOffset = new int[initEntries + 1];
            this.syllableIds = new short[initSyls];
            this.sylOffset = new int[initEntries + 1];
            this.index = new int[cap];
            Arrays.fill(this.index, -1);
            this.mask = cap - 1;
        }

        void ensureKeySpace(int needed) {
            int required = keyBlobLen + needed;
            if (required > keyBlob.length) {
                int next = Math.max(required, keyBlob.length + (keyBlob.length >> 1));
                keyBlob = Arrays.copyOf(keyBlob, next);
            }
        }

        void putDecodedKey(int keyStart, int keyLen, int hash, short[] rowScratch, int sylCount) {
            int slot = mix(hash) & mask;
            while (true) {
                int existing = index[slot];
                if (existing < 0) {
                    if ((uniqueCount + 1L) * 10L >= index.length * 7L) {
                        rehash();
                        slot = mix(hash) & mask;
                        while (index[slot] >= 0) slot = (slot + 1) & mask;
                    }
                    if (uniqueCount + 1 >= keyOffset.length) {
                        int next = Math.max(uniqueCount + 2, keyOffset.length + (keyOffset.length >> 1));
                        keyOffset = Arrays.copyOf(keyOffset, next);
                        sylOffset = Arrays.copyOf(sylOffset, next);
                    }
                    int reqSyl = sylLen + sylCount;
                    if (reqSyl > syllableIds.length) {
                        int next = Math.max(reqSyl, syllableIds.length + (syllableIds.length >> 1));
                        syllableIds = Arrays.copyOf(syllableIds, next);
                    }
                    System.arraycopy(rowScratch, 0, syllableIds, sylLen, sylCount);
                    sylLen += sylCount;
                    keyOffset[uniqueCount + 1] = keyBlobLen;
                    sylOffset[uniqueCount + 1] = sylLen;
                    index[slot] = uniqueCount;
                    uniqueCount++;
                    totalRows++;
                    return;
                }
                int eStart = keyOffset[existing];
                if (keyOffset[existing + 1] - eStart == keyLen
                        && equalsBlob(eStart, keyStart, keyLen)) {
                    // Duplicate phrase key (only 2 in the 317k pack): rewind blob and append extra row.
                    keyBlobLen = keyStart;
                    if (extraRows == null) extraRows = new HashMap<>(4);
                    List<short[]> list = extraRows.get(existing);
                    if (list == null) {
                        list = new ArrayList<>(2);
                        extraRows.put(existing, list);
                    }
                    list.add(Arrays.copyOf(rowScratch, sylCount));
                    totalRows++;
                    return;
                }
                slot = (slot + 1) & mask;
            }
        }

        private boolean equalsBlob(int a, int b, int len) {
            char[] blob = keyBlob;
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
            char[] blob = keyBlob;
            int[] offs = keyOffset;
            for (int id = 0; id < uniqueCount; id++) {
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
            int[] offs = keyOffset;
            char[] blob = keyBlob;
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

        String syllableAt(int pos) {
            return syllableDict[syllableIds[pos] & 0xFFFF];
        }

        String syllableById(short id) {
            return syllableDict[id & 0xFFFF];
        }

        boolean hasExtraRows(int id) {
            return extraRows != null && extraRows.containsKey(id);
        }

        List<short[]> extraRows(int id) {
            return extraRows == null ? null : extraRows.get(id);
        }

        String[] primaryRow(int id) {
            int start = sylOffset[id];
            int count = sylOffset[id + 1] - start;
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
            int start = sylOffset[id];
            int len = sylOffset[id + 1] - start;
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

        private static int mix(int h) {
            h ^= h >>> 16;
            h *= 0x85ebca6b;
            h ^= h >>> 13;
            h *= 0xc2b2ae35;
            h ^= h >>> 16;
            return h;
        }
    }

    private static final class ParsedPhrases {
        final PhraseTable table;
        final int maxPhraseLength;
        final byte[] maxPhraseByFirstChar;

        ParsedPhrases(PhraseTable table, int maxPhraseLength, byte[] maxPhraseByFirstChar) {
            this.table = table;
            this.maxPhraseLength = maxPhraseLength;
            this.maxPhraseByFirstChar = maxPhraseByFirstChar;
        }
    }

    private static ParsedPhrases parsePhrases(byte[] source, int expectedRows, SlicePool pool) {
        PhraseTable table = new PhraseTable(expectedRows);
        byte[] maxByFirst = new byte[65536];
        int maxLen = 2;
        int len = source.length;
        int lineStart = 0;
        short[] rowScratch = new short[32];
        char[] sylScratch = new char[32];

        while (lineStart < len) {
            int nl = indexOfByte(source, (byte) '\n', lineStart, len);
            int lineEnd = nl < 0 ? len : nl;
            int end = lineEnd > lineStart && source[lineEnd - 1] == '\r' ? lineEnd - 1 : lineEnd;
            if (end > lineStart) {
                int tab = indexOfByte(source, (byte) '\t', lineStart, end);
                if (tab <= lineStart) throw new IllegalArgumentException("Malformed phrase row.");

                int keyStart = table.keyBlobLen;
                table.ensureKeySpace(tab - lineStart);
                int textCodePoints = decodeUtf8ToBlob(source, lineStart, tab, table);
                int keyLen = table.keyBlobLen - keyStart;
                if (textCodePoints > maxLen) maxLen = textCodePoints;
                char firstChar = table.keyBlob[keyStart];
                if (!Character.isHighSurrogate(firstChar)) {
                    int clamped = Math.min(255, textCodePoints);
                    if ((maxByFirst[firstChar] & 0xFF) < clamped) {
                        maxByFirst[firstChar] = (byte) clamped;
                    }
                }
                int keyHash = 0;
                char[] blob = table.keyBlob;
                for (int i = keyStart; i < keyStart + keyLen; i++) keyHash = 31 * keyHash + blob[i];

                if (textCodePoints > rowScratch.length) rowScratch = new short[textCodePoints * 2];
                int segStart = tab + 1;
                int scanEnd = end;
                while (scanEnd > segStart && source[scanEnd - 1] == ' ') scanEnd--;
                if (scanEnd == segStart) {
                    throw new IllegalArgumentException("Phrase reading does not align: "
                            + new String(table.keyBlob, keyStart, keyLen));
                }
                int count = 0;
                int pos = segStart;
                while (pos <= scanEnd) {
                    int space = indexOfByte(source, (byte) ' ', pos, scanEnd);
                    int segEnd = space < 0 ? scanEnd : space;
                    if (count >= textCodePoints) {
                        throw new IllegalArgumentException("Phrase reading does not align: "
                                + new String(table.keyBlob, keyStart, keyLen));
                    }
                    int sylId = canonicalSliceBytes(source, pos, segEnd, sylScratch, pool);
                    if (sylId < 0) {
                        throw new IllegalArgumentException("Phrase has a malformed reading: "
                                + new String(table.keyBlob, keyStart, keyLen));
                    }
                    rowScratch[count++] = (short) sylId;
                    if (space < 0) break;
                    pos = space + 1;
                }
                if (count != textCodePoints) {
                    throw new IllegalArgumentException("Phrase reading does not align: "
                            + new String(table.keyBlob, keyStart, keyLen));
                }

                table.putDecodedKey(keyStart, keyLen, keyHash, rowScratch, count);
            }
            lineStart = nl < 0 ? len : nl + 1;
        }
        table.syllableDict = pool.toArray();
        return new ParsedPhrases(table, maxLen, maxByFirst);
    }

    private static int indexOfByte(byte[] src, byte target, int start, int end) {
        for (int i = start; i < end; i++) {
            if (src[i] == target) return i;
        }
        return -1;
    }

    /** Decodes UTF-8 {@code src[start..end)} into {@code table.keyBlob}, returning code-point count. */
    private static int decodeUtf8ToBlob(byte[] src, int start, int end, PhraseTable table) {
        int pos = table.keyBlobLen;
        char[] out = table.keyBlob;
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
        table.keyBlobLen = pos;
        return codePoints;
    }

    private static int decodeUtf8Fallback(byte[] src, int start, int end, PhraseTable table) {
        String decoded = new String(src, start, end - start, StandardCharsets.UTF_8);
        table.ensureKeySpace(decoded.length());
        decoded.getChars(0, decoded.length(), table.keyBlob, table.keyBlobLen);
        table.keyBlobLen += decoded.length();
        return decoded.codePointCount(0, decoded.length());
    }

    private static int canonicalSliceBytes(byte[] src, int start, int end,
                                           char[] scratch, SlicePool pool) {
        while (start < end && (src[start] & 0xFF) <= ' ') start++;
        while (end > start && (src[end - 1] & 0xFF) <= ' ') end--;
        int byteLen = end - start;
        if (byteLen < 2) return -1;
        int tone = src[end - 1] & 0xFF;
        boolean fast = tone >= '1' && tone <= '5' && byteLen < scratch.length;
        int cLen = 0;
        if (fast) {
            for (int i = start; i < end - 1; i++) {
                int b = src[i] & 0xFF;
                if (b >= 'a' && b <= 'z' && b != 'v') {
                    scratch[cLen++] = (char) b;
                } else if (b == 0xC3 && i + 1 < end - 1) {
                    int b2 = src[i + 1] & 0xFF;
                    if (b2 == 0xBC) {
                        scratch[cLen++] = 'ü';
                        i++;
                    } else if (b2 == 0xAA) {
                        scratch[cLen++] = 'ê';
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
        }
        if (fast && cLen > 0) {
            scratch[cLen++] = (char) tone;
            return pool.internId(scratch, 0, cLen);
        }
        String fallback = canonical(new String(src, start, end - start, StandardCharsets.UTF_8));
        return fallback == null ? -1 : pool.internId(fallback, 0, fallback.length());
    }

    private static int indexOfChar(String src, char target, int start, int end) {
        int found = src.indexOf(target, start);
        return (found >= 0 && found < end) ? found : -1;
    }

    private static int parseHexCodePoint(String src, int start, int end) {
        if (start >= end || end - start > 8) {
            throw new IllegalArgumentException("Malformed character code point.");
        }
        int val = 0;
        for (int i = start; i < end; i++) {
            int digit = Character.digit(src.charAt(i), 16);
            if (digit < 0) throw new IllegalArgumentException("Malformed character code point.");
            val = (val << 4) | digit;
        }
        return val;
    }

    private static boolean containsPrefix(String[] arr, int len, String target) {
        for (int i = 0; i < len; i++) {
            if (arr[i].equals(target)) return true;
        }
        return false;
    }

    /** Fast canonical validator + string interner over a slice; matches {@link #canonical(String)}. */
    private static String canonicalSlice(String src, int start, int end, SlicePool pool) {
        while (start < end && src.charAt(start) <= ' ') start++;
        while (end > start && src.charAt(end - 1) <= ' ') end--;
        int len = end - start;
        if (len < 2) return null;
        char tone = src.charAt(end - 1);
        boolean fast = tone >= '1' && tone <= '5';
        if (fast) {
            for (int i = start; i < end - 1; i++) {
                char c = src.charAt(i);
                if (!((c >= 'a' && c <= 'z' && c != 'v') || c == 'ü' || c == 'ê')) {
                    fast = false;
                    break;
                }
            }
        }
        if (fast) {
            return pool.intern(src, start, end);
        }
        String fallback = canonical(src.substring(start, end));
        return fallback == null ? null : pool.intern(fallback, 0, fallback.length());
    }

    /** Open-addressed slice interner that assigns dense IDs for repeated canonical syllables. */
    private static final class SlicePool {
        private String[] table;
        private int[] ids;
        private String[] byId;
        private int mask;
        private int size;

        SlicePool(int initialCapacity) {
            int cap = 16;
            while (cap < initialCapacity) cap <<= 1;
            table = new String[cap];
            ids = new int[cap];
            byId = new String[initialCapacity];
            mask = cap - 1;
        }

        String intern(String src, int start, int end) {
            return byId[internId(src, start, end)];
        }

        int internId(String src, int start, int end) {
            int len = end - start;
            int h = 0;
            for (int i = start; i < end; i++) h = 31 * h + src.charAt(i);
            int idx = (h ^ (h >>> 16)) & mask;
            while (true) {
                String existing = table[idx];
                if (existing == null) {
                    String created = (start == 0 && end == src.length()) ? src : src.substring(start, end);
                    return insert(idx, created);
                }
                if (existing.length() == len && src.regionMatches(start, existing, 0, len)) {
                    return ids[idx];
                }
                idx = (idx + 1) & mask;
            }
        }

        int internId(char[] src, int start, int end) {
            int len = end - start;
            int h = 0;
            for (int i = start; i < end; i++) h = 31 * h + src[i];
            int idx = (h ^ (h >>> 16)) & mask;
            while (true) {
                String existing = table[idx];
                if (existing == null) {
                    return insert(idx, new String(src, start, len));
                }
                if (existing.length() == len) {
                    boolean eq = true;
                    for (int i = 0; i < len; i++) {
                        if (existing.charAt(i) != src[start + i]) {
                            eq = false;
                            break;
                        }
                    }
                    if (eq) return ids[idx];
                }
                idx = (idx + 1) & mask;
            }
        }

        private int insert(int idx, String created) {
            int id = size;
            if (id == byId.length) byId = Arrays.copyOf(byId, byId.length * 2);
            byId[id] = created;
            table[idx] = created;
            ids[idx] = id;
            size++;
            if (size * 4 >= table.length * 3) rehash();
            return id;
        }

        String[] toArray() {
            return Arrays.copyOf(byId, size);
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
                int h = s.hashCode();
                int idx = (h ^ (h >>> 16)) & newMask;
                while (next[idx] != null) idx = (idx + 1) & newMask;
                next[idx] = s;
                nextIds[idx] = oldIds[i];
            }
            table = next;
            ids = nextIds;
            mask = newMask;
        }
    }

    /** Canonical numbered reading: lowercase letters plus one tone digit, neutral 5. */
    public static String canonical(String raw) {
        if (raw == null) return null;
        String value = raw.trim().toLowerCase(Locale.ROOT)
                .replace("u:", "ü").replace('v', 'ü');
        Matcher matcher = NUMBERED.matcher(value);
        return matcher.matches() ? value : null;
    }

    private static String[] unique(String[] values) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String value : values) {
            String canonical = canonical(value);
            if (canonical != null) out.add(canonical);
        }
        return out.toArray(new String[0]);
    }

    private static boolean contains(String[] values, String value) {
        for (String item : values) {
            if (item.equals(value)) return true;
        }
        return false;
    }

    public static boolean isHan(String value) {
        return value != null && value.length() > 0
                && Character.UnicodeScript.of(value.codePointAt(0)) == Character.UnicodeScript.HAN;
    }

    static String[] points(String text) {
        if (text == null || text.isEmpty()) return new String[0];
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

    /** UTF-8 lines without a trailing empty row, as the TypeScript pack parsers read them. */
    private static List<String> lines(String text) {
        List<String> out = new ArrayList<>();
        int start = 0;
        for (int index = 0; index < text.length(); index++) {
            if (text.charAt(index) != '\n') continue;
            int end = index;
            if (end > start && text.charAt(end - 1) == '\r') end--;
            if (end > start) out.add(text.substring(start, end));
            start = index + 1;
        }
        if (start < text.length()) {
            int end = text.length();
            if (end > start && text.charAt(end - 1) == '\r') end--;
            if (end > start) out.add(text.substring(start, end));
        }
        return out;
    }

    private static String text(byte[] source) {
        return new String(source, StandardCharsets.UTF_8);
    }

    private static String string(JsonObject object, String name) {
        JsonElement value = object.get(name);
        return value == null || value.isJsonNull() ? null : value.getAsString();
    }

    private static int integer(byte[] json, String name) {
        JsonObject root = JsonParser.parseString(text(json)).getAsJsonObject();
        return root.get(name).getAsInt();
    }
}
