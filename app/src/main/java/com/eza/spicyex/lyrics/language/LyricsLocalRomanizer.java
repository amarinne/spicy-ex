package com.eza.spicyex.lyrics.language;

import com.eza.spicyex.lyrics.reading.JapaneseReading;

import com.eza.spicyex.lyrics.SpicyTextDetection;
import com.eza.spicyex.lyrics.reading.JapaneseReadingPolicyModels;


import com.eza.spicyex.settings.values.KoreanDisplayMode;
import com.eza.spicyex.lyrics.AppliedLine;
import com.eza.spicyex.lyrics.LyricsDisplayMode;
import com.eza.spicyex.lyrics.LyricsDocument;
import com.eza.spicyex.lyrics.LyricsLine;
import com.eza.spicyex.lyrics.SyllableSegment;

import com.eza.spicyex.settings.SpotifyPlusConfig;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.eza.spicyex.xposed.platform.XpLog;
import static com.eza.spicyex.lyrics.LyricUtils.isBlank;
import static com.eza.spicyex.lyrics.LyricUtils.safe;

/** Local Japanese/Chinese/generic romanization helpers for lyric documents. */
public final class LyricsLocalRomanizer {
    private static final String TAG = "[SpotifyPlusLocalRomanizer]";

    private LyricsLocalRomanizer() {
    }

    public static boolean shouldLocalRomanize(boolean showRomanization, String chineseMode, LyricsDocument doc, LyricsLine line, String fullText) {
        if (!showRomanization || line == null || isBlank(line.text)) return false;
        if (SpicyTextDetection.hasCjkIdeograph(line.text)
                && ReadingLanguagePolicy.language(line.text, line.detection, doc == null ? "" : doc.language).isEmpty()) return false;
        List<SpicyTextDetection.Script> scripts = scriptsFor(doc, fullText);
        boolean chineseLine = isChineseLine(doc, line);
        if (chineseLine) {
            if (isBlank(chineseMode)) return false;
            boolean hasReading = line.readingRenderPlan != null || !isBlank(line.romanizedText);
            return !hasReading
                    || isBlank(line.chineseMode)
                    || !normalizeChineseMode(line.chineseMode).equals(normalizeChineseMode(chineseMode));
        }
        if (isJapaneseLine(doc, line)) return true;
        if (line.readingRenderPlan != null) return false;
        return SpicyRomanizer.canRomanizeLocally(line.text, scripts, doc == null ? "" : doc.language);
    }

    /**
     * Per-song memoization cache scoped to one Sound-lane pass. Eliminates duplicate linguistic
     * analysis for repeated chorus lines and repeated single-character/word timing segments while
     * preserving per-line timestamps and fail-closed segment alignment.
     */
    public static final class RunCache {
        final Map<String, String> chineseLines = new HashMap<>();
        final Map<String, JapaneseReading> japaneseLines = new HashMap<>();
        final Map<String, String> segments = new HashMap<>();
    }

    public static String romanizeLine(RomanizationOptions opts, LyricsDocument doc, LyricsLine line, String fullText) {
        return romanizeLine(opts, doc, line, fullText, null);
    }

    public static String romanizeLine(RomanizationOptions opts, LyricsDocument doc, LyricsLine line,
                                      String fullText, RunCache cache) {
        try {
            if (line == null) return "";
            if (SpicyTextDetection.hasCjkIdeograph(line.text)
                    && ReadingLanguagePolicy.language(line.text, line.detection, doc == null ? "" : doc.language).isEmpty()) return "";
            List<SpicyTextDetection.Script> scripts = scriptsFor(doc, fullText);
            if (doc != null && isChineseLine(doc, line)) {
                if (opts == null || isBlank(opts.chineseMode)) {
                    line.readingRenderPlan = null;
                    line.romanizedText = "";
                    return "";
                }
                // Chinese mode changes must discard the previous plan and segment output. Otherwise
                // an aligned row can keep displaying the prior mode before fallback resolution runs.
                line.japaneseReading = new JapaneseReading("", "", new ArrayList<>());
                line.readingRenderPlan = null;
                line.romanizedText = "";
                String selectedMode = opts.chineseMode
                        + (opts.chineseOutputStyle == ChineseOutputStyle.EZA ? "-eza" : "");
                line.chineseMode = normalizeChineseMode(selectedMode);
                if (ZhuyinResolver.contains(line.text)) {
                    List<ZhuyinResolver.Part> parts = SpicyJapaneseChineseProcessor.chineseReadingParts(
                            line.text, line.chineseMode, opts.chineseTones, opts.chineseOutputStyle);
                    String display = ZhuyinResolver.join(parts);
                    line.readingRenderPlan = ReadingPlanFactory.zhuyin(line, parts);
                    return display;
                }
                if (cache != null) {
                    String key = line.chineseMode + '|' + (opts.chineseTones ? '1' : '0')
                            + '|' + opts.chineseOutputStyle + '|' + line.text;
                    String cached = cache.chineseLines.get(key);
                    if (cached != null) return cached;
                    String computed = SpicyJapaneseChineseProcessor.romanizeChineseLine(
                            line.text, line.chineseMode, opts.chineseTones, opts.chineseOutputStyle);
                    if (computed != null) cache.chineseLines.put(key, computed);
                    return computed;
                }
                return SpicyJapaneseChineseProcessor.romanizeChineseLine(line.text, line.chineseMode, opts.chineseTones,
                        opts.chineseOutputStyle);
            }
            if (doc != null && isJapaneseLine(doc, line)) {
                line.chineseMode = "";
                List<JapaneseReadingPolicyModels.BoundaryEvidence> boundaries = japaneseAnalysisBoundaries(line);
                boolean hasProviderFurigana = line.japaneseReading != null
                        && line.japaneseReading.furigana != null
                        && !line.japaneseReading.furigana.isEmpty();
                String jpKey = cache == null ? null : japaneseCacheKey(
                        line.text, boundaries, hasProviderFurigana ? line.japaneseReading.furigana : null);
                if (hasProviderFurigana) {
                    JapaneseReading providerAware = cache != null && cache.japaneseLines.containsKey(jpKey)
                            ? cache.japaneseLines.get(jpKey)
                            : SpicyJapaneseChineseProcessor.analyzeJapaneseLineWithProviderFurigana(
                                    line.text, line.japaneseReading.furigana, boundaries);
                    if (cache != null) cache.japaneseLines.put(jpKey, providerAware);
                    if (providerAware != null) line.japaneseReading = providerAware;
                    String romaji = providerAware == null ? "" : providerAware.romaji;
                    if (!isBlank(romaji)) {
                        line.readingRenderPlan = ReadingPlanFactory.japanese(line, providerAware);
                        return line.readingRenderPlan == null ? romaji : line.readingRenderPlan.joinedDisplayText;
                    }
                    return "";
                }
                JapaneseReading local = cache != null && cache.japaneseLines.containsKey(jpKey)
                        ? cache.japaneseLines.get(jpKey)
                        : SpicyJapaneseChineseProcessor.analyzeJapaneseLine(line.text, null, boundaries);
                if (cache != null) cache.japaneseLines.put(jpKey, local);
                if (local != null) {
                    line.japaneseReading = local;
                    if (!isBlank(local.romaji)) {
                        line.readingRenderPlan = ReadingPlanFactory.japanese(line, local);
                        return line.readingRenderPlan == null ? local.romaji : line.readingRenderPlan.joinedDisplayText;
                    }
                }
                return "";
            }
            if (scripts.contains(SpicyTextDetection.Script.KOREAN)
                    && SpicyTextDetection.itemKoreanTest(line.text)
            ) {
                KoreanDisplayMode mode = opts == null ? KoreanDisplayMode.RR_STANDARD : KoreanDisplayMode.fromSetting(opts.koreanMode);
                if (mode == KoreanDisplayMode.OFF) {
                    line.readingRenderPlan = null;
                    line.romanizedText = "";
                    return "";
                }
                line.readingRenderPlan = ReadingPlanFactory.korean(line, mode);
                if (line.readingRenderPlan != null) {
                    // The plan is authoritative. Do not leave a provider line-level translit
                    // beside it; that stale value can mount a duplicate legacy row.
                    line.romanizedText = "";
                    return line.readingRenderPlan.joinedDisplayText;
                }
                return "";
            }
            // Generic local modes (including Cyrillic Russian/Ukrainian) do not create a plan
            // themselves. Drop any plan from the previous cycle before fallback resolution rebuilds it.
            line.readingRenderPlan = null;
            line.romanizedText = "";
            return SpicyRomanizer.romanizeLine(line.text, scripts,
                    line.detection != null && line.detection.hasLanguage() ? line.detection.language
                            : doc == null ? "" : doc.language, opts);
        } catch (Throwable t) {
            XpLog.log(TAG + " local romanization failed: " + t);
            return "";
        }
    }

    private static String japaneseCacheKey(
            String text,
            List<JapaneseReadingPolicyModels.BoundaryEvidence> boundaries,
            List<JapaneseReading.FuriganaSegment> providerFurigana) {
        if ((boundaries == null || boundaries.isEmpty())
                && (providerFurigana == null || providerFurigana.isEmpty())) {
            return text;
        }
        StringBuilder key = new StringBuilder(text.length() + 32);
        key.append(text);
        if (boundaries != null && !boundaries.isEmpty()) {
            key.append('\u0001');
            for (JapaneseReadingPolicyModels.BoundaryEvidence b : boundaries) {
                key.append(b.offset).append(':').append(b.kind).append(':').append(b.strength).append(',');
            }
        }
        if (providerFurigana != null && !providerFurigana.isEmpty()) {
            key.append('\u0002');
            for (JapaneseReading.FuriganaSegment f : providerFurigana) {
                if (f == null) continue;
                key.append(f.start).append('-').append(f.end).append('=').append(safe(f.reading)).append(',');
            }
        }
        return key.toString();
    }

    public static void populateLocalSegmentRomanization(RomanizationOptions opts, LyricsDocument doc, LyricsLine line, String fullText) {
        populateLocalSegmentRomanization(opts, doc, line, fullText, null);
    }

    public static void populateLocalSegmentRomanization(RomanizationOptions opts, LyricsDocument doc,
                                                        LyricsLine line, String fullText, RunCache cache) {
        if (line == null || line.syllables == null || line.syllables.isEmpty()) return;
        if (line.readingRenderPlan != null) {
            clearSegmentRomanization(line);
            return;
        }
        List<SpicyTextDetection.Script> scripts = scriptsFor(doc, fullText);
        if (isJapaneseLine(doc, line)) {
            ArrayList<String> syllableTexts = new ArrayList<>();
            for (SyllableSegment seg : line.syllables) syllableTexts.add(seg == null ? "" : seg.text);
            // Reuse the finalized line analysis when romanizeLine already produced one;
            // only lines that never went through analysis tokenize here.
            boolean hasFinalizedReading = line.japaneseReading != null
                    && !line.japaneseReading.groups.isEmpty();
            List<String> localSyllables = hasFinalizedReading
                    ? SpicyJapaneseChineseProcessor.romanizeJapaneseSyllables(line.japaneseReading, syllableTexts)
                    : SpicyJapaneseChineseProcessor.romanizeJapaneseSyllables(line.text, syllableTexts);
            if (localSyllables.size() == line.syllables.size()) {
                for (int i = 0; i < line.syllables.size(); i++) {
                    SyllableSegment seg = line.syllables.get(i);
                    if (seg == null || !isBlank(seg.romanizedText)) continue;
                    String local = localSyllables.get(i);
                    seg.romanizedText = !isBlank(local) && !local.equals(seg.text) && !SpicyTextDetection.hasRomanizableScript(local)
                            ? local : "";
                }
                return;
            }
        }
        if (opts != null && scripts.contains(SpicyTextDetection.Script.KOREAN)
                && SpicyTextDetection.itemKoreanTest(line.text)
                && populateKoreanSegments(line, opts)) {
            return;
        }
        String detLang = line.detection != null ? safe(line.detection.language) : "";
        String lineMode = safe(line.chineseMode);
        for (SyllableSegment seg : line.syllables) {
            if (seg == null || isBlank(seg.text)) continue;
            if (!isBlank(seg.romanizedText)) continue;
            if (cache != null) {
                String segKey = detLang + '|' + lineMode + '|' + seg.text;
                String cached = cache.segments.get(segKey);
                if (cached != null) {
                    seg.romanizedText = cached;
                    continue;
                }
                String local = romanizeText(opts, doc, seg.text, fullText, line.chineseMode, line.detection);
                String resolved = !isBlank(local) && !local.equals(seg.text)
                        && !SpicyTextDetection.hasRomanizableScript(local) ? local : "";
                cache.segments.put(segKey, resolved);
                seg.romanizedText = resolved;
            } else {
                String local = romanizeText(opts, doc, seg.text, fullText, line.chineseMode, line.detection);
                seg.romanizedText = !isBlank(local) && !local.equals(seg.text) && !SpicyTextDetection.hasRomanizableScript(local)
                        ? local : "";
            }
        }
        if (!isBlank(line.romanizedText)) {
            com.eza.spicyex.lyrics.reading.ReadingModels.RenderPlan plan =
                    ReadingPlanFactory.timedLegacy(line, line.romanizedText, "LocalScript");
            if (ReadingPlanFactory.hasTransformedReading(plan)) {
                line.readingRenderPlan = plan;
                clearSegmentRomanization(line);
            } else {
                // Provider compatibility fields sometimes repeat the source script verbatim.
                // A timed copy is still not a pronunciation and must not create a duplicate row.
                line.readingRenderPlan = null;
                line.romanizedText = "";
            }
        }
    }

    private static boolean populateKoreanSegments(LyricsLine line, RomanizationOptions opts) {
        if (line == null || isBlank(line.text) || line.syllables == null || line.syllables.isEmpty()) return false;
        KoreanDisplayMode mode = opts == null ? KoreanDisplayMode.RR_STANDARD : KoreanDisplayMode.fromSetting(opts.koreanMode);
        if (mode == KoreanDisplayMode.OFF) {
            line.readingRenderPlan = null;
            clearSegmentRomanization(line);
            return false;
        }
        line.readingRenderPlan = ReadingPlanFactory.korean(line, mode);
        if (line.readingRenderPlan == null) return false;
        clearSegmentRomanization(line);
        return true;
    }

    public static void clearSegmentRomanization(LyricsLine line) {
        if (line == null || line.syllables == null) return;
        for (SyllableSegment seg : line.syllables) {
            if (seg != null) seg.romanizedText = "";
        }
    }

    public static boolean shouldGoogleRomanize(boolean showRomanization, LyricsLine line) {
        if (!showRomanization || line == null || isBlank(line.text)
                || !SpicyTextDetection.hasNonLatinLetter(line.text)) return false;
        if (line.readingRenderPlan != null) return false;
        if (ReadingLanguagePolicy.unresolvedHan(line.text, line.detection)) return false;
        return isBlank(line.romanizedText) || SpicyTextDetection.hasRomanizableScript(line.romanizedText);
    }

    public static String normalizeChineseMode(String mode) {
        if (mode != null && mode.toLowerCase(java.util.Locale.ROOT).endsWith("-eza")) {
            String base = mode.substring(0, mode.length() - 4);
            return ("jyutping".equalsIgnoreCase(base) || "cantonese".equalsIgnoreCase(base))
                    ? SpotifyPlusConfig.CHINESE_MODE_JYUTPING + "-eza"
                    : SpotifyPlusConfig.CHINESE_MODE_PINYIN + "-eza";
        }
        if ("jyutping".equalsIgnoreCase(mode) || "cantonese".equalsIgnoreCase(mode)) return SpotifyPlusConfig.CHINESE_MODE_JYUTPING;
        return SpotifyPlusConfig.CHINESE_MODE_PINYIN;
    }

    public static String romanizeText(RomanizationOptions opts, LyricsDocument doc, String text, String fullText, String lineChineseMode) {
        return romanizeText(opts, doc, text, fullText, lineChineseMode, null);
    }

    private static String romanizeText(RomanizationOptions opts, LyricsDocument doc, String text,
            String fullText, String lineChineseMode,
            com.eza.spicyex.lyrics.DetectionResult detection) {
        try {
            String language = ReadingLanguagePolicy.language(text, detection, doc == null ? "" : doc.language);
            if (SpicyTextDetection.hasCjkIdeograph(text) && language.isEmpty()) return "";
            List<SpicyTextDetection.Script> scripts = scriptsFor(doc, fullText);
            if ("zh".equals(language) && SpicyTextDetection.itemChineseTest(text)) {
                if (opts == null || isBlank(opts.chineseMode)) return "";
                String mode = normalizeChineseMode(isBlank(lineChineseMode) ? opts.chineseMode : lineChineseMode);
                return SpicyJapaneseChineseProcessor.romanizeChineseLine(text, mode, opts.chineseTones,
                        isBlank(lineChineseMode) ? opts.chineseOutputStyle
                                : ChineseOutputStyle.fromSetting(lineChineseMode));
            }
            if ("ja".equals(language)) {
                JapaneseReading local =
                        SpicyJapaneseChineseProcessor.analyzeJapaneseLine(text, null);
                return local == null ? "" : safe(local.romaji);
            }
            return SpicyRomanizer.romanizeLine(text, scripts, language, opts);
        } catch (Throwable t) {
            XpLog.log(TAG + " local segment romanization failed: " + t);
            return "";
        }
    }

    /** Resolve one display segment after a reading-plan span lookup did not match it. */
    public static String romanizeDisplaySegment(RomanizationOptions opts, LyricsDocument doc,
                                                AppliedLine line, SyllableSegment segment,
                                                String fullText) {
        if (segment == null || isBlank(segment.text)) return "";
        if (!isBlank(segment.romanizedText)) return segment.romanizedText;
        if (LyricsDisplayMode.isJapaneseLine(line) && line.japaneseReading != null
                && "syntheticLineWords".equals(segment.boundaryProvenance)) {
            return SpicyJapaneseChineseProcessor.romanizeJapaneseRange(
                    line.japaneseReading, segment.canonicalStartCp, segment.canonicalEndCp);
        }
        LyricsLine source = line == null ? null : line.sourceLine;
        String local = romanizeText(opts, line != null && line.bgLine ? null : doc, segment.text, fullText,
                source == null || line.bgLine ? "" : source.chineseMode, ReadingLanguagePolicy.detectionFor(line));
        if (isBlank(local) || local.equals(segment.text)
                || SpicyTextDetection.hasRomanizableScript(local)) return "";
        segment.romanizedText = local;
        return local;
    }

    private static boolean isChineseLine(LyricsDocument doc, LyricsLine line) {
        return line != null && SoundWithholdPolicy.isChineseLine(line.text, line.detection,
                doc == null ? "" : doc.language);
    }

    /**
     * Marks only provider-inferred Japanese gaps as removable from analyzer input.
     *
     * <p>Syllable lines already carry boundary provenance from the provider adapter. Line/static
     * payloads have no span provenance, so two or more Japanese-internal gaps are treated as the
     * provider's word-spacing convention; a lone gap remains authored/hard. Display text and all
     * returned ranges stay in the original spaced coordinates.
     */
    static List<JapaneseReadingPolicyModels.BoundaryEvidence> japaneseAnalysisBoundaries(LyricsLine line) {
        ArrayList<JapaneseReadingPolicyModels.BoundaryEvidence> out = new ArrayList<>();
        if (line == null || isBlank(line.text)) return out;
        if (line.syllables != null && !line.syllables.isEmpty()) {
            for (int index = 0; index + 1 < line.syllables.size(); index++) {
                SyllableSegment current = line.syllables.get(index);
                SyllableSegment next = line.syllables.get(index + 1);
                if (current == null || next == null || !current.boundaryAfter) continue;
                String provenance = safe(current.boundaryProvenance);
                if (!("providerFlagAfterSpan".equals(provenance)
                        || "completeProviderLine".equals(provenance))) continue;
                int offset = next.canonicalStartCp;
                if (offset > 0) out.add(new JapaneseReadingPolicyModels.BoundaryEvidence(
                        offset, "inferred-soft", "soft", current.spanId));
            }
            return out;
        }

        ArrayList<Integer> candidates = new ArrayList<>();
        for (int utf16 = 0; utf16 < line.text.length();) {
            int cp = line.text.codePointAt(utf16);
            int len = Character.charCount(cp);
            if (Character.isWhitespace(cp)) {
                int end = utf16 + len;
                while (end < line.text.length()) {
                    int next = line.text.codePointAt(end);
                    if (!Character.isWhitespace(next)) break;
                    end += Character.charCount(next);
                }
                if (japaneseOnBothSides(line.text, utf16, end)) {
                    candidates.add(line.text.codePointCount(0, end));
                }
                utf16 = end;
                continue;
            }
            utf16 += len;
        }
        if (candidates.size() < 2) return out;
        for (Integer offset : candidates) out.add(new JapaneseReadingPolicyModels.BoundaryEvidence(
                offset, "inferred-soft", "soft", "lineJapaneseSpacing"));
        return out;
    }

    private static boolean japaneseOnBothSides(String text, int start, int end) {
        int before = -1;
        for (int cursor = start; cursor > 0;) {
            int cp = text.codePointBefore(cursor);
            cursor -= Character.charCount(cp);
            if (!Character.isWhitespace(cp)) { before = cp; break; }
        }
        int after = -1;
        for (int cursor = end; cursor < text.length();) {
            int cp = text.codePointAt(cursor);
            cursor += Character.charCount(cp);
            if (!Character.isWhitespace(cp)) { after = cp; break; }
        }
        return isJapaneseCodePoint(before) && isJapaneseCodePoint(after);
    }

    private static boolean isJapaneseCodePoint(int cp) {
        if (cp < 0) return false;
        Character.UnicodeScript script = Character.UnicodeScript.of(cp);
        return script == Character.UnicodeScript.HAN
                || script == Character.UnicodeScript.HIRAGANA
                || script == Character.UnicodeScript.KATAKANA;
    }

    private static boolean isJapaneseLine(LyricsDocument doc, LyricsLine line) {
        return line != null && "ja".equals(ReadingLanguagePolicy.language(line.text,
                line.detection, doc == null ? "" : doc.language));
    }

    private static List<SpicyTextDetection.Script> scriptsFor(LyricsDocument doc, String fullText) {
        if (doc != null && !doc.detectedScripts.isEmpty()) return doc.detectedScripts;
        return SpicyTextDetection.detectPresentScripts(fullText, doc == null ? "" : doc.language, "");
    }

}
