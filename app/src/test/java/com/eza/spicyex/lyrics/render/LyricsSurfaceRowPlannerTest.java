package com.eza.spicyex.lyrics.render;

import com.eza.spicyex.lyrics.AppliedLine;
import com.eza.spicyex.lyrics.LyricsDocument;
import com.eza.spicyex.lyrics.LyricsLine;
import com.eza.spicyex.lyrics.ScriptClassifier;
import com.eza.spicyex.lyrics.SyllableSegment;

import com.eza.spicyex.lyrics.reading.JapaneseReading;

import com.eza.spicyex.lyrics.language.LyricsLocalRomanizer;
import com.eza.spicyex.lyrics.language.SpicyJapaneseChineseProcessor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import com.eza.spicyex.lyrics.reading.ReadingModels.RenderPlan;
import com.eza.spicyex.lyrics.reading.ReadingModels.CanonicalSpanMapping;
import com.eza.spicyex.lyrics.reading.ReadingModels.TextRange;
import com.eza.spicyex.lyrics.reading.ReadingModels.TimedReadingUnit;
import com.eza.spicyex.lyrics.language.ReadingPlanFactory;

public class LyricsSurfaceRowPlannerTest {
    @Test public void phoneSentenceFillSweepsVisualLinesInReadingOrder() {
        LyricsSurfaceRowPlanner.SurfacePolicy policy = new LyricsSurfaceRowPlanner.SurfacePolicy(
                1f, false, false, "off", false, false, true, false, false,
                "Regular", "system", 1f, true, true);
        LyricsSurfaceRowPlanner.RowPlan row = LyricsSurfaceRowPlanner.plan(line("Hello world"), null, policy);
        assertTrue(row.options.lineLevelFillSentence);
        assertTrue(row.options.continuousSentenceFill);
        assertTrue(row.options.sequentialLineFill);
    }

    @Test
    public void wholeLineAiReadingRemainsRenderableWithoutAPlan() {
        AppliedLine line = line("ก็ไม่รู้");
        line.romanizedText = "ko mai ru";

        assertEquals("ko mai ru", LyricsRowViewFactory.displayReading(line));
    }

    @Test
    public void alignedPlanReadingStillOutranksLegacyText() {
        AppliedLine line = line("歌");
        line.romanizedText = "stale";
        line.readingRenderPlan = ReadingPlanFactory.lineFallback(
                line.sourceLine, "uta", "remoteFallback");

        assertEquals("uta", LyricsRowViewFactory.displayReading(line));
    }

    @Test
    public void adaptiveSectioningSelectsOnlyTheRecentWrappingModes() {
        assertEquals(LyricsRowViewFactory.AdaptiveBreakMode.NONE,
                LyricsRowViewFactory.adaptiveBreakMode(false, true, 35));
        assertEquals(LyricsRowViewFactory.AdaptiveBreakMode.NONE,
                LyricsRowViewFactory.adaptiveBreakMode(true, true, 22));
        assertEquals(LyricsRowViewFactory.AdaptiveBreakMode.BALANCED,
                LyricsRowViewFactory.adaptiveBreakMode(true, false, 35));
        assertEquals(LyricsRowViewFactory.AdaptiveBreakMode.CJK_PHRASE,
                LyricsRowViewFactory.adaptiveBreakMode(true, true, 33));
    }

    @Test
    public void adaptiveSectioningPolicyThreadsToMountedRowOptions() {
        AppliedLine source = line("plain upstream wrapping");
        LyricsSurfaceRowPlanner.SurfacePolicy policy = new LyricsSurfaceRowPlanner.SurfacePolicy(
                1f, false, false, "off", false,
                false, false, false, false,
                "Medium", "default", 1f, false, true,
                false, false, false);

        LyricsSurfaceRowPlanner.RowPlan plan = LyricsSurfaceRowPlanner.plan(source, document(source), policy);

        assertFalse(plan.options.adaptiveSectioningEnabled);
        assertTrue(plan.options.wrapLongLines);
    }

    @Test
    public void adaptiveTextSizeOffKeepsBaseSizeConstant() {
        String longLine = "Yeah, I always know the truth";
        assertTrue(LyricVisuals.lyricTextSizeSp(longLine) < LyricVisuals.lyricTextSizeSp("Moving on"));
        assertEquals(28, LyricVisuals.lyricTextSizeSp(longLine, false));
        assertEquals(28, LyricVisuals.lyricTextSizeSp("Moving on", false));
    }

    @Test
    public void adaptiveTextSizePolicyThreadsToMountedRowOptions() {
        AppliedLine source = line("plain upstream wrapping");
        LyricsSurfaceRowPlanner.SurfacePolicy policy = new LyricsSurfaceRowPlanner.SurfacePolicy(
                1f, false, false, "off", false,
                false, false, false, false,
                "Medium", "default", 1f, false, true,
                false, false, false, false);

        LyricsSurfaceRowPlanner.RowPlan plan = LyricsSurfaceRowPlanner.plan(source, document(source), policy);

        assertFalse(plan.options.adaptiveTextSizeEnabled);

        LyricsSurfaceRowPlanner.RowPlan defaultPlan = LyricsSurfaceRowPlanner.plan(
                line("plain upstream wrapping"), document(source),
                LyricsSurfaceRowPlanner.SurfacePolicy.defaultPolicy());

        assertTrue(defaultPlan.options.adaptiveTextSizeEnabled);
    }

    @Test
    public void fullscreenDisablesLiveCardHorizontalSafetyPadding() {
        AppliedLine fullscreen = line("hello bright world");

        LyricsSurfaceRowPlanner.RowPlan fullscreenPlan = LyricsSurfaceRowPlanner.plan(
                fullscreen, document(fullscreen), LyricsSurfaceRowPlanner.SurfacePolicy.fullscreen(null, false, false, "off"));

        assertFalse(fullscreenPlan.options.horizontalSafetyPadding);
    }

    @Test
    public void theaterUsesOneGutterAndCompactFitsTighterThanFull() {
        LyricsSurfaceRowPlanner.SurfacePolicy full =
                LyricsSurfaceRowPlanner.SurfacePolicy.theater(null, false);
        LyricsSurfaceRowPlanner.SurfacePolicy compact =
                LyricsSurfaceRowPlanner.SurfacePolicy.theater(null, true);

        assertTrue(full.wrapLongLines);
        assertFalse(full.horizontalSafetyPadding);
        assertFalse(compact.horizontalSafetyPadding);
        assertTrue(full.textSizeMultiplier > compact.textSizeMultiplier);
        assertTrue(full.lineSpacingMultiplier > compact.lineSpacingMultiplier);
    }

    @Test
    public void artworkUsesSharedFullscreenSemanticsWithBoundedSurfacePadding() {
        AppliedLine artwork = line("hello bright world");

        LyricsSurfaceRowPlanner.RowPlan plan = LyricsSurfaceRowPlanner.plan(
                artwork, document(artwork), LyricsSurfaceRowPlanner.SurfacePolicy.artwork(null));

        assertTrue(plan.options.wrapLongLines);
        assertTrue(plan.options.horizontalSafetyPadding);
        assertFalse(plan.options.showRomanization);
        assertFalse(plan.options.showTranslation);
    }

    @Test
    public void fullscreenAndLiveCardShareSyntheticWordPlanning() {
        AppliedLine fullscreen = line("hello bright world");
        AppliedLine liveCard = line("hello bright world");
        LyricsDocument doc = document(fullscreen);
        LyricsDocument liveDoc = document(liveCard);

        LyricsSurfaceRowPlanner.SurfacePolicy fullscreenPolicy = new LyricsSurfaceRowPlanner.SurfacePolicy(
                1f, true, true, "off", true,
                false, false, true, false,
                "Medium", "default", 1f, false, true);
        LyricsSurfaceRowPlanner.SurfacePolicy livePolicy = new LyricsSurfaceRowPlanner.SurfacePolicy(
                0.30f, true, false, "off", true,
                false, false, true, false,
                "Medium", "default", 0.68f, false, false);

        LyricsSurfaceRowPlanner.plan(fullscreen, doc, fullscreenPolicy);
        LyricsSurfaceRowPlanner.plan(liveCard, liveDoc, livePolicy);

        assertTrue(fullscreen.syntheticWords);
        assertTrue(liveCard.syntheticWords);
        assertEquals(fullscreen.words.size(), liveCard.words.size());
        for (int i = 0; i < fullscreen.words.size(); i++) {
            assertEquals(fullscreen.words.get(i).text, liveCard.words.get(i).text);
            assertEquals(fullscreen.words.get(i).startMs, liveCard.words.get(i).startMs);
            assertEquals(fullscreen.words.get(i).endMs, liveCard.words.get(i).endMs);
        }
    }

    /**
     * Spotlight must build word spans even when the stored fill direction is top-to-bottom, so
     * switching that (now hidden) control cannot silently turn Spotlight into a line fade.
     */
    @Test
    public void spotlightAsksForWordSpansWhateverTheFillDirection() throws Exception {
        LyricsRenderConfig config = LyricsRenderConfig.read(null, null);
        setField(config, "lineSyncFillMode", com.eza.spicyex.settings.values.LineSyncFill.TOP_TO_BOTTOM);
        setField(config, "spotlight", true);

        assertTrue(LyricsSurfaceRowPlanner.SurfacePolicy.wantsWordSpans(config));
        assertTrue(LyricsSurfaceRowPlanner.SurfacePolicy.fullscreen(config, false, false, "off")
                .wordLevelFill);
        assertTrue(LyricsSurfaceRowPlanner.SurfacePolicy.artwork(config).wordLevelFill);

        AppliedLine fullscreen = line("hello bright world");
        LyricsSurfaceRowPlanner.plan(fullscreen, document(fullscreen),
                LyricsSurfaceRowPlanner.SurfacePolicy.fullscreen(config, false, false, "off"));
        assertTrue(fullscreen.syntheticWords);

        setField(config, "spotlight", false);
        assertFalse(LyricsSurfaceRowPlanner.SurfacePolicy.wantsWordSpans(config));
        AppliedLine wash = line("hello bright world");
        LyricsSurfaceRowPlanner.plan(wash, document(wash),
                LyricsSurfaceRowPlanner.SurfacePolicy.fullscreen(config, false, false, "off"));
        assertFalse(wash.syntheticWords);
    }

    private static void setField(LyricsRenderConfig config, String name, Object value)
            throws Exception {
        java.lang.reflect.Field field = LyricsRenderConfig.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(config, value);
    }

    @Test
    public void separateRomanizationUsesTimedRowWhenReadingUnitsCoverWords() {
        AppliedLine line = line("hello world");
        line.words.add(word("hello", false));
        line.words.add(word("world", false));
        java.util.ArrayList<TimedReadingUnit> timed = new java.util.ArrayList<>();
        timed.add(new TimedReadingUnit("0", new TextRange(0, 5), "heh-loh", "en-0"));
        timed.add(new TimedReadingUnit("1", new TextRange(6, 11), "world", "en-1"));
        line.readingRenderPlan = new RenderPlan("line", java.util.Collections.emptyList(),
                java.util.Collections.emptyList(), timed, "heh-loh world", null);

        assertTrue(LyricsRowViewFactory.canBuildTimedRomanRow(line, true, false));
        assertTrue(LyricsRowViewFactory.canBuildTimedRomanRow(line, true, true));
        assertFalse(LyricsRowViewFactory.canBuildTimedRomanRow(line, false, true));
    }

    @Test
    public void alignedCyrillicReadingUsesTimedRomanRow() {
        AppliedLine line = line("Я тебя люблю");
        line.words.add(word("Я", false));
        line.words.add(word("тебя", false));
        line.words.add(word("люблю", false));
        line.romanizedText = "Ya tebya lyublyu";

        assertEquals(java.util.Arrays.asList("Ya", "tebya", "lyublyu"),
                LyricsRowViewFactory.alignedCyrillicReadingWords(line));
        assertTrue(LyricsRowViewFactory.canBuildTimedRomanRow(line, true, false));
    }

    @Test
    public void authoritativeCyrillicFallbackReadingUsesTimedRomanRow() {
        AppliedLine line = line("Я тебя люблю");
        line.words.add(word("Я", false));
        line.words.add(word("тебя", false));
        line.words.add(word("люблю", false));
        line.readingRenderPlan = ReadingPlanFactory.lineFallback(line.sourceLine, "Ya tebya lyublyu", "local");
        line.romanizedText = "";

        assertEquals(java.util.Arrays.asList("Ya", "tebya", "lyublyu"),
                LyricsRowViewFactory.alignedCyrillicReadingWords(line));
        assertTrue(LyricsRowViewFactory.canBuildTimedRomanRow(line, true, false));
    }

    @Test
    public void japaneseWordModeCreatesSyntheticWordsForLineOnlyTiming() {
        AppliedLine line = line("今年も早い");
        LyricsSurfaceRowPlanner.SurfacePolicy policy = new LyricsSurfaceRowPlanner.SurfacePolicy(
                1f, false, false, "off", false,
                false, false, true, false,
                "Medium", "default", 1f, false, true);

        LyricsSurfaceRowPlanner.plan(line, document(line), policy);

        assertTrue(line.syntheticWords);
        assertTrue(line.words.size() >= 2);
    }

    @Test
    public void mismatchedCyrillicReadingKeepsWholeLineFallback() {
        AppliedLine line = line("Я тебя люблю");
        line.words.add(word("Я", false));
        line.words.add(word("тебя", false));
        line.words.add(word("люблю", false));
        line.romanizedText = "Ya tebya lyublyu segodnya";

        assertTrue(LyricsRowViewFactory.alignedCyrillicReadingWords(line).isEmpty());
        assertFalse(LyricsRowViewFactory.canBuildTimedRomanRow(line, true, false));
    }

    @Test
    public void authoritativeLineFallbackDoesNotReRomanizeTimedChildren() {
        AppliedLine line = line("嗚呼時過ぎる消えない Adore");
        line.words.add(word("嗚呼", true));
        line.words.add(word("時", true));
        line.words.add(word("過ぎる", false));
        line.words.add(word("消えない", true));
        line.words.add(word("A", true));
        line.words.add(word("dore", false));
        line.readingRenderPlan = new RenderPlan("line", java.util.Collections.emptyList(),
                java.util.Collections.emptyList(), java.util.Collections.emptyList(),
                "aa toki sugiru kienai Adore", null);

        assertFalse(LyricsRowViewFactory.canBuildTimedRomanRow(line, true, true));
        assertEquals("aa toki sugiru kienai Adore", LyricsRowViewFactory.displayReading(line));
    }

    @Test
    public void syntheticJapaneseUsesAuthoritativeTokenizerSpacedRomajiLine() {
        AppliedLine line = line("電車がホームに ホームに");
        line.japaneseReading = SpicyJapaneseChineseProcessor.analyzeJapaneseLine(line.text, null);
        line.readingRenderPlan = new RenderPlan("line", java.util.Collections.emptyList(),
                java.util.Collections.emptyList(), java.util.Collections.singletonList(
                new TimedReadingUnit("line", new TextRange(0, 12),
                        line.japaneseReading.romaji, "jp-0")),
                line.japaneseReading.romaji, null);
        line.syntheticWords = true;
        SyllableSegment first = word("電車が", false);
        first.boundaryProvenance = "syntheticLineWords";
        first.canonicalStartCp = 0;
        first.canonicalEndCp = 3;
        SyllableSegment second = word("ホームに", true);
        second.boundaryProvenance = "syntheticLineWords";
        second.canonicalStartCp = 3;
        second.canonicalEndCp = 7;
        SyllableSegment third = word("ホームに", false);
        third.boundaryProvenance = "syntheticLineWords";
        third.canonicalStartCp = 8;
        third.canonicalEndCp = 12;
        line.words.add(first);
        line.words.add(second);
        line.words.add(third);

        assertEquals("densha ga hoomu ni hoomu ni", LyricsRowViewFactory.displayReading(line));
        assertTrue(LyricsRowViewFactory.canBuildTimedRomanRow(line, true, true));
        LyricsRowViewFactory.RomanizedWordProvider provider = (ignoredLine, segment, ignoredText) ->
                LyricsLocalRomanizer.romanizeDisplaySegment(null, null, line, segment, line.text);
        java.util.Map<String, TimedReadingUnit> noTimedMatches = java.util.Collections.emptyMap();
        LyricsRowViewFactory.Options options = new LyricsRowViewFactory.Options();
        assertEquals("densha ga", LyricsRowViewFactory.romanizedWordText(
                line, first, 0, noTimedMatches, options, provider));
        assertEquals("hoomu ni", LyricsRowViewFactory.romanizedWordText(
                line, second, 1, noTimedMatches, options, provider));
        assertEquals("hoomu ni", LyricsRowViewFactory.romanizedWordText(
                line, third, 2, noTimedMatches, options, provider));
    }

    @Test
    public void unmatchedSyntheticSpanUsesProviderEvenWhenReadingPlanExists() {
        AppliedLine line = line("hello world");
        SyllableSegment synthetic = word("hello", false);
        java.util.ArrayList<TimedReadingUnit> timed = new java.util.ArrayList<>();
        timed.add(new TimedReadingUnit("source-span", new TextRange(0, 11),
                "heh-loh world", "source"));
        line.readingRenderPlan = new RenderPlan("line", java.util.Collections.emptyList(),
                java.util.Collections.emptyList(), timed, "heh-loh world", null);

        String reading = LyricsRowViewFactory.romanizedWordText(
                line, synthetic, 0, java.util.Collections.singletonMap("source-span", timed.get(0)),
                new LyricsRowViewFactory.Options(), (ignoredLine, ignoredSegment, ignoredText) -> "heh-loh");

        assertEquals("heh-loh", reading);
    }

    @Test
    public void lineFallbackDoesNotEnableRendererTimeWordProcessing() {
        AppliedLine line = line("hello world");
        line.romanizedText = "heh-loh world";
        LyricsDocument doc = document(line);
        LyricsSurfaceRowPlanner.SurfacePolicy policy = new LyricsSurfaceRowPlanner.SurfacePolicy(
                1f, true, false, "off", true,
                false, false, false, false,
                "Medium", "default", 1f, false, true);

        LyricsSurfaceRowPlanner.RowPlan plan = LyricsSurfaceRowPlanner.plan(line, doc, policy);

        assertTrue(plan.options.attachTransliterationToWords);
        assertTrue(plan.options.documentText.isEmpty());
    }

    @Test
    public void noAttachedTransliterationKeepsSecondaryLineProviderOff() {
        AppliedLine line = line("hello world");
        line.romanizedText = "heh-loh world";
        LyricsDocument doc = document(line);
        LyricsSurfaceRowPlanner.SurfacePolicy policy = new LyricsSurfaceRowPlanner.SurfacePolicy(
                1f, true, false, "off", false,
                false, false, false, false,
                "Medium", "default", 1f, false, true);

        LyricsSurfaceRowPlanner.RowPlan plan = LyricsSurfaceRowPlanner.plan(line, doc, policy);

        assertFalse(plan.options.attachTransliterationToWords);
    }

    @Test
    public void chineseSentenceSyncCreatesTimedLayoutGroupsWithoutSpaces() {
        AppliedLine line = line("看看鏡子裡的你帶著");
        line.sourceLine.detection = com.eza.spicyex.lyrics.DetectionResult.detected("",
                line.text, ScriptClassifier.ScriptClass.CHINESE, "zh", .99);
        line.startMs = 1000;
        line.endMs = 5000;
        LyricsSurfaceRowPlanner.SurfacePolicy policy = new LyricsSurfaceRowPlanner.SurfacePolicy(
                1f, false, false, "off", false,
                false, true, false, false,
                "Medium", "default", 1f, false, true);

        LyricsSurfaceRowPlanner.RowPlan plan = LyricsSurfaceRowPlanner.plan(
                line, document(line), policy);

        assertTrue(plan.line.syntheticWords);
        assertTrue(plan.line.words.size() > 1);
        assertEquals(plan.line.startMs, plan.line.words.get(0).startMs);
        assertEquals(plan.line.endMs,
                plan.line.words.get(plan.line.words.size() - 1).endMs);
    }

    @Test
    public void japaneseFuriganaDoesNotCreateSyntheticWords() {
        AppliedLine line = line("今年 は");
        line.japaneseReading = new JapaneseReading(
                "今年 は", "kotoshi wa", java.util.Collections.singletonList(
                new JapaneseReading.FuriganaSegment(0, 2, "ことし")));
        LyricsSurfaceRowPlanner.SurfacePolicy policy = new LyricsSurfaceRowPlanner.SurfacePolicy(
                1f, true, false, "furigana_only", true,
                false, false, true, false,
                "Medium", "default", 1f, false, true);

        LyricsSurfaceRowPlanner.RowPlan plan = LyricsSurfaceRowPlanner.plan(line, document(line), policy);

        assertFalse(line.syntheticWords);
        assertTrue(line.words.isEmpty());
        assertTrue(plan.options.showJapaneseFurigana);
        assertNotNull(plan.options);
    }

    @Test
    public void japaneseSentenceFillSynthesizesLayoutGroupWordsWithoutSpaces() {
        AppliedLine line = line("君は歌う");
        LyricsSurfaceRowPlanner.SurfacePolicy policy = new LyricsSurfaceRowPlanner.SurfacePolicy(
                1f, true, false, "romaji_only", false,
                false, true, false, false, "Medium", "default", 1f,
                false, true, false, false, true);

        LyricsSurfaceRowPlanner.plan(line, document(line), policy);

        assertTrue(line.syntheticWords);
        assertTrue(line.words.size() >= 2);
    }

    @Test
    public void japaneseSyntheticSectionsOnlyExposeAuthoredMainLineSpaces() {
        AppliedLine line = line("銀河を超えて 君を探すの 行ったり来たり");
        line.japaneseReading = SpicyJapaneseChineseProcessor.analyzeJapaneseLine(line.text, null);
        LyricsSurfaceRowPlanner.SurfacePolicy policy = new LyricsSurfaceRowPlanner.SurfacePolicy(
                1f, true, false, "romaji_only", false,
                false, true, false, false, "Medium", "default", 1f,
                false, true, false, false, true);

        LyricsSurfaceRowPlanner.plan(line, document(line), policy);

        assertTrue(line.syntheticWords);
        int visibleBoundaries = 0;
        for (SyllableSegment segment : line.words) {
            if (segment == null || segment.text.trim().isEmpty() || !segment.boundaryAfter) continue;
            visibleBoundaries++;
            int end = com.eza.spicyex.lyrics.reading.CodePointRanges
                    .codePointOffsetToUtf16Index(line.text, segment.canonicalEndCp);
            assertTrue(end < line.text.length());
            assertTrue(Character.isWhitespace(line.text.codePointAt(end)));
        }
        assertEquals(2, visibleBoundaries);
    }

    @Test
    public void japaneseFuriganaCrossingTimedWordsIsDetectedBeforeCoalescing() {
        AppliedLine line = line("今年も早いね");
        line.words.add(word("今", false));
        line.words.add(word("年", true));
        line.words.add(word("も", false));
        line.words.add(word("早い", false));
        line.words.add(word("ね", false));
        line.japaneseReading = new JapaneseReading(
                line.text, "kotoshi mo hayai ne", java.util.Collections.singletonList(
                new JapaneseReading.FuriganaSegment(0, 2, "ことし")));

        assertTrue(FuriganaText.hasRubyCrossingWordBoundaries(line));
    }

    @Test
    public void jukujikunRubyCoalescesOnlyCrossedTimingSpans() {
        AppliedLine line = line("「今年も早いね」と");
        String[] texts = {"「今", "年", "も", "早", "いね」", "と"};
        java.util.ArrayList<TimedReadingUnit> timed = new java.util.ArrayList<>();
        int cp = 0;
        for (int i = 0; i < texts.length; i++) {
            SyllableSegment segment = word(texts[i], i > 0);
            segment.startMs = 1000L + i * 100L;
            segment.endMs = segment.startMs + 100L;
            line.words.add(segment);
            int next = cp + texts[i].codePointCount(0, texts[i].length());
            timed.add(new TimedReadingUnit(String.valueOf(i), new TextRange(cp, next),
                    i == 0 ? "kotoshi" : "", "jp-0"));
            cp = next;
        }
        line.japaneseReading = new JapaneseReading(
                line.text, "kotoshi mo hayai ne to", java.util.Collections.singletonList(
                new JapaneseReading.FuriganaSegment(1, 3, "ことし")));
        line.readingRenderPlan = new RenderPlan("line", java.util.Collections.emptyList(),
                java.util.Collections.emptyList(), timed, "kotoshi mo hayai ne to", null);
        RenderPlan sourcePlan = line.readingRenderPlan;

        LyricsSurfaceRowPlanner.coalesceTimedWordsForRuby(line);

        assertEquals(5, line.words.size());
        assertEquals("「今年", line.words.get(0).text);
        assertEquals(1000L, line.words.get(0).startMs);
        assertEquals(1200L, line.words.get(0).endMs);
        assertFalse(FuriganaText.hasRubyCrossingWordBoundaries(line));
        assertSame(sourcePlan, line.readingRenderPlan);
        assertEquals(6, line.readingRenderPlan.timedReadingUnits.size());
        assertEquals("kotoshi", line.readingRenderPlan.timedReadingUnits.get(0).text);
        assertEquals("1", line.readingRenderPlan.timedReadingUnits.get(1).spanId);
    }

    @Test
    public void numericPersonRubyCoalescingPreservesCanonicalText() {
        for (String digit : new String[]{"1", "2"}) {
            AppliedLine line = line(digit + "人");
            SyllableSegment number = word(digit, false);
            number.spanId = "number";
            SyllableSegment person = word("人", false);
            person.spanId = "person";
            person.boundaryAfter = true;
            person.boundaryProvenance = "testBoundary";
            line.words.add(number);
            line.words.add(person);
            line.japaneseReading = new JapaneseReading(
                    line.text, "1".equals(digit) ? "hitori" : "futari",
                    java.util.Collections.singletonList(
                            new JapaneseReading.FuriganaSegment(
                                    0, 2, "1".equals(digit) ? "ひとり" : "ふたり")));
            line.readingRenderPlan = new RenderPlan("line", java.util.Arrays.asList(
                    new CanonicalSpanMapping("number", new TextRange(0, 1)),
                    new CanonicalSpanMapping("person", new TextRange(1, 2))),
                    java.util.Collections.emptyList(), java.util.Collections.emptyList(),
                    line.japaneseReading.romaji, null);

            LyricsSurfaceRowPlanner.coalesceTimedWordsForRuby(line);

            assertEquals(1, line.words.size());
            assertEquals(digit + "人", line.words.get(0).text);
            assertEquals("number+person", line.words.get(0).spanId);
            assertTrue(line.words.get(0).boundaryAfter);
            assertEquals("testBoundary", line.words.get(0).boundaryProvenance);
            assertFalse(FuriganaText.hasRubyCrossingWordBoundaries(line));
        }
    }

    @Test
    public void japanesePerKanjiFuriganaCanStayWordLevel() {
        AppliedLine line = line("残念");
        line.words.add(word("残", false));
        line.words.add(word("念", true));
        java.util.ArrayList<JapaneseReading.FuriganaSegment> segments = new java.util.ArrayList<>();
        segments.add(new JapaneseReading.FuriganaSegment(0, 1, "ざん"));
        segments.add(new JapaneseReading.FuriganaSegment(1, 2, "ねん"));
        line.japaneseReading = new JapaneseReading(line.text, "zannen", segments);

        assertFalse(FuriganaText.hasRubyCrossingWordBoundaries(line));
    }

    @Test
    public void inferredPackedBoundaryDoesNotMakeRubyAttachToPreviousKana() {
        AppliedLine line = line("I let you go 君のためなら");
        line.words.add(word("I", false));
        line.words.add(word("let", false));
        line.words.add(word("you", false));
        line.words.add(word("go", false));
        line.words.add(word("君のた", true));
        line.words.add(word("めなら", true));
        line.japaneseReading = new JapaneseReading(
                line.text, "I let you go kimi no tame nara", java.util.Collections.singletonList(
                new JapaneseReading.FuriganaSegment(13, 14, "きみ")));

        assertFalse(FuriganaText.hasRubyCrossingWordBoundaries(line));
        assertTrue(FuriganaText.segmentStartsInWord(line.japaneseReading.furigana.get(0), 13, 16));
    }

    @Test
    public void rubyWordRangesUseStablePlanSpansForDuplicateText() {
        AppliedLine line = line("君君");
        SyllableSegment first = word("君", false);
        first.spanId = "left";
        SyllableSegment second = word("君", true);
        second.spanId = "right";
        line.words.add(first);
        line.words.add(second);
        line.readingRenderPlan = new RenderPlan("line", java.util.Arrays.asList(
                new CanonicalSpanMapping("left", new TextRange(0, 1)),
                new CanonicalSpanMapping("right", new TextRange(1, 2))),
                java.util.Collections.emptyList(), java.util.Collections.emptyList(), "", null);

        int[] right = FuriganaText.wordRange(line, second, 1, 0);
        assertEquals(1, right[0]);
        assertEquals(2, right[1]);
    }

    @Test
    public void liveCardScrollCanNormalizeRightAlignedLineWithoutMutatingSource() {
        AppliedLine source = line("right aligned lyric");
        source.oppositeAligned = true;
        LyricsSurfaceRowPlanner.SurfacePolicy policy = new LyricsSurfaceRowPlanner.SurfacePolicy(
                0.30f, false, false, "off", false,
                false, false, false, false,
                "Medium", "default", 0.68f, false, false, true);

        LyricsSurfaceRowPlanner.RowPlan plan = LyricsSurfaceRowPlanner.plan(source, document(source), policy);

        assertTrue(source.oppositeAligned);
        assertNotNull(plan.line);
        assertFalse(plan.line.oppositeAligned);
        assertEquals(source.text, plan.line.text);
        assertEquals(source.startMs, plan.line.startMs);
    }

    @Test
    public void theaterPolicyInheritsAppleTypographyFlagsAndAnchorHoldsThroughGaps() throws Exception {
        LyricsRenderConfig apple = LyricsRenderConfig.read(null, null);
        java.lang.reflect.Field motionField = LyricsRenderConfig.class.getDeclaredField("motion");
        motionField.setAccessible(true);
        LyricsMotionConfig appleMotion = LyricsMotionConfig.read(new com.eza.spicyex.settings.SettingsReader() {
            @SuppressWarnings("unchecked")
            @Override
            public <T> T get(com.eza.spicyex.Settings.Setting<T> setting) {
                if (setting == com.eza.spicyex.Settings.ANIMATION_STYLE) {
                    return (T) com.eza.spicyex.settings.values.AnimationStyle.APPLE_MUSIC.storedLabel();
                }
                if (setting == com.eza.spicyex.Settings.APPLE_COMPACT_TEXT) {
                    return (T) Boolean.TRUE;
                }
                return setting.defaultValue;
            }
        });
        motionField.set(apple, appleMotion);
        java.lang.reflect.Field appleStyleField = LyricsRenderConfig.class.getDeclaredField("appleStyle");
        appleStyleField.setAccessible(true);
        appleStyleField.setBoolean(apple, true);
        java.lang.reflect.Field appleCompactField = LyricsRenderConfig.class.getDeclaredField("appleCompactText");
        appleCompactField.setAccessible(true);
        appleCompactField.setBoolean(apple, true);
        java.lang.reflect.Field lineBlurField = LyricsRenderConfig.class.getDeclaredField("lineBlurEnabled");
        lineBlurField.setAccessible(true);
        lineBlurField.setBoolean(apple, true);
        java.lang.reflect.Field blurQualityField = LyricsRenderConfig.class.getDeclaredField("blurQuality");
        blurQualityField.setAccessible(true);
        blurQualityField.setFloat(apple, 0.80f);

        LyricsSurfaceRowPlanner.SurfacePolicy theater =
                LyricsSurfaceRowPlanner.SurfacePolicy.theater(apple, false);
        assertTrue(theater.appleStyle);
        assertTrue(theater.appleCompactText);

        AppliedLine first = line("first");
        first.startMs = 1000L;
        first.endMs = 3000L;
        AppliedLine second = line("second");
        second.startMs = 10000L;
        second.endMs = 14000L;
        java.util.List<AppliedLine> rows = java.util.Arrays.asList(first, second);
        assertEquals(0, NowPlayingTheaterView.resolveScrollAnchor(rows, -1, 500L));
        assertEquals(0, NowPlayingTheaterView.resolveScrollAnchor(rows, -1, 5000L));
        assertEquals(1, NowPlayingTheaterView.resolveScrollAnchor(rows, -1, 15000L));
        assertEquals(1, NowPlayingTheaterView.resolveScrollAnchor(rows, 1, 11000L));

        // Exercise the real computeTopFocusScrollTarget -> resolveEffectiveEdgeBands pipeline.
        // 1) Compact viewport with tight 190dp row in 200dp viewport (topPad=8, bottomPad=8 -> y=8..198).
        float compact190Scroll = NowPlayingTheaterView.computeTopFocusScrollTarget(
                200, 190, 100, true, 200, 8, 8, true);
        int top190 = Math.round(200 - compact190Scroll);
        long tightBands = NowPlayingTheaterView.resolveEffectiveEdgeBands(
                48, 52, 190, 200, top190, top190 + 190, 24);
        assertEquals(8, top190);
        assertEquals(8, (int) (tightBands >> 32));
        assertEquals(2, (int) (tightBands & 0xffffffffL));

        // 2) Exact fit (200/200) must get 0/0 bands (no bottom fade on an entirely fitting row).
        float exact200Scroll = NowPlayingTheaterView.computeTopFocusScrollTarget(
                200, 200, 0, false, 200, 0, 0, true);
        int top200 = Math.round(200 - exact200Scroll);
        long exactBands = NowPlayingTheaterView.resolveEffectiveEdgeBands(
                48, 52, 200, 200, top200, top200 + 200, 24);
        assertEquals(0, (int) (exactBands >> 32));
        assertEquals(0, (int) (exactBands & 0xffffffffL));

        // 3) Strictly oversized row (240/200) protects primary lyric at y=0 (top=0) and caps bottom fade.
        long oversizedBands = NowPlayingTheaterView.resolveEffectiveEdgeBands(
                48, 52, 240, 200, 0, 240, 24);
        assertEquals(0, (int) (oversizedBands >> 32));
        assertEquals(24, (int) (oversizedBands & 0xffffffffL));

        // 3b) Unified full-stage viewport geometry: both COVER_THEATER and CANVAS_FULL have zero
        // floating buttons and identical framing across standard and cramped stages (12dp bottom
        // clearance above footer art; BELOW_VIDEO keeps 4dp).
        NowPlayingTheaterView.ViewportGeometry cover500 =
                NowPlayingTheaterView.computeViewportGeometry(
                        NowPlayingTheaterView.Presentation.COVER_THEATER, 500, 1f);
        NowPlayingTheaterView.ViewportGeometry canvas500 =
                NowPlayingTheaterView.computeViewportGeometry(
                        NowPlayingTheaterView.Presentation.CANVAS_FULL, 500, 1f);
        assertEquals(4, cover500.topMargin);
        assertEquals(12, cover500.bottomMargin);
        assertEquals(0, cover500.rightMargin);
        assertEquals(24, cover500.padLeft);
        assertEquals(24, cover500.padRight);
        assertEquals(cover500.topMargin, canvas500.topMargin);
        assertEquals(cover500.bottomMargin, canvas500.bottomMargin);
        assertEquals(cover500.rightMargin, canvas500.rightMargin);
        assertEquals(cover500.padLeft, canvas500.padLeft);
        assertEquals(cover500.padRight, canvas500.padRight);

        NowPlayingTheaterView.ViewportGeometry canvasCramped =
                NowPlayingTheaterView.computeViewportGeometry(
                        NowPlayingTheaterView.Presentation.CANVAS_FULL, 180, 1f);
        assertEquals(4, canvasCramped.topMargin);
        assertEquals(12, canvasCramped.bottomMargin);
        assertEquals(0, canvasCramped.rightMargin);
        assertEquals(24, canvasCramped.padRight);
        assertEquals(0, NowPlayingTheaterView.resolveCrampedRightZoomExtraPx(0, 564, 0, 540));

        NowPlayingTheaterView.ViewportGeometry below500 =
                NowPlayingTheaterView.computeViewportGeometry(
                        NowPlayingTheaterView.Presentation.BELOW_VIDEO, 160, 1f);
        assertEquals(0, below500.topMargin);
        assertEquals(4, below500.bottomMargin);
        assertEquals(0, below500.rightMargin);
        assertEquals(24, below500.padRight);

        // Full-stage bottom edge fade target softens to 36dp (capped at 12% viewport height);
        // compact BELOW_VIDEO keeps 24dp.
        assertEquals(36, NowPlayingTheaterView.computeBaseEdgeFadeBottomPx(false, 500, 1f));
        assertEquals(24, NowPlayingTheaterView.computeBaseEdgeFadeBottomPx(false, 200, 1f));
        assertEquals(24, NowPlayingTheaterView.computeBaseEdgeFadeBottomPx(true, 500, 1f));
        assertEquals(0, NowPlayingTheaterView.computeBaseEdgeFadeBottomPx(false, 0, 1f));

        // 4) Edge-hit transition detection across row 0 -> mid-song -> reverse without remount.
        assertEquals(NowPlayingTheaterView.EDGE_HIT_BOTTOM,
                NowPlayingTheaterView.computeEdgeHits(80f, 600f, 400, 0, 58, 64));
        assertEquals(NowPlayingTheaterView.EDGE_HIT_TOP | NowPlayingTheaterView.EDGE_HIT_BOTTOM,
                NowPlayingTheaterView.computeEdgeHits(-120f, 600f, 400, 0, 58, 64));
        assertEquals(0,
                NowPlayingTheaterView.computeEdgeHits(80f, 300f, 400, 0, 58, 64));

        // 4b) Single-pass AGSL dissolve curve: C1 seamless join at inner boundary (u=0 -> r=0, a=1)
        // and smooth melt to zero opacity at outer edge (u=1 -> a=0), with gentle cubic onset.
        assertEquals(0f, EdgeBlurPyramid.dissolveRadius(22.5f, 0f), 0.0001f);
        assertEquals(1f, EdgeBlurPyramid.dissolveAlpha(0f), 0.0001f);
        assertTrue(EdgeBlurPyramid.dissolveRadius(22.5f, 0.2f) < 0.25f);
        assertTrue(EdgeBlurPyramid.dissolveAlpha(0.5f) == 0.5f);
        assertEquals(22.5f, EdgeBlurPyramid.dissolveRadius(22.5f, 1f), 0.0001f);
        assertEquals(0f, EdgeBlurPyramid.dissolveAlpha(1f), 0.0001f);

        // 5) Unified fullscreen opacity and brightness pipeline across Cover, Canvas, and
        // Below-Video theater: finished (sung) lines stay bright (0.82 normal / 0.72 dim-passed),
        // strictly brighter than upcoming lines (0.42 / 0.38), with no separate dimmed video fork.
        AppliedLine finishedRow = line("finished");
        AppliedLine upcomingRow = line("upcoming");
        AppliedLine activeRow = line("active");
        float activeRest = 0f;
        float finishedNormal = 0f;
        float upcomingNormal = 0f;
        for (int step = 0; step < 60; step++) {
            activeRest = LyricsAnimationApplier.stepLineOpacity(activeRow, true, false, 0.016f, false);
            finishedNormal = LyricsAnimationApplier.stepLineOpacity(finishedRow, false, true, 0.016f, false);
            upcomingNormal = LyricsAnimationApplier.stepLineOpacity(upcomingRow, false, false, 0.016f, false);
        }
        assertEquals(1.0f, activeRest, 0.001f);
        assertEquals(0.82f, finishedNormal, 0.001f);
        assertEquals(0.42f, upcomingNormal, 0.001f);
        assertTrue("finished line stays clearly brighter than upcoming", finishedNormal > upcomingNormal);
        AppliedLine finishedDimPassed = line("finished-apple-dim");
        AppliedLine upcomingDimPassed = line("upcoming-apple-dim");
        float finishedDimRest = 0f;
        float upcomingDimRest = 0f;
        for (int step = 0; step < 60; step++) {
            finishedDimRest = LyricsAnimationApplier.stepLineOpacity(finishedDimPassed, false, true, 0.016f, true);
            upcomingDimRest = LyricsAnimationApplier.stepLineOpacity(upcomingDimPassed, false, false, 0.016f, true);
        }
        assertEquals(0.72f, finishedDimRest, 0.001f);
        assertEquals(0.38f, upcomingDimRest, 0.001f);
        assertEquals(0.85f, SpicyAnimatedTextView.resolveSungAlpha(false, 0f), 0.0001f);
        assertEquals(0.35f, SpicyAnimatedTextView.resolveUnsungAlpha(false, null), 0.0001f);
        assertEquals(0.42f, LyricsAnimationApplier.spotlightBrightness(0f), 0.0001f);

        // Peek-scroll combined top fade + bottom dissolve stays bounded to remaining height (zero overlap).
        int[] scrollEdges = new int[4];
        NowPlayingTheaterView.resolveScrollEdgeLengths(232, 172, 48, 52, 48, 48, 52, scrollEdges);
        assertEquals(0, scrollEdges[0]); // blurTop=0 during status-bar scroll
        assertTrue("topClear + fadeTop + max(blurBottom,fadeBottom) <= h",
                172 + scrollEdges[2] + Math.max(scrollEdges[1], scrollEdges[3]) <= 232);
        assertEquals(17, scrollEdges[2]);
        assertEquals(43, scrollEdges[1]);
        assertEquals(43, scrollEdges[3]);

        // Both full-stage presentations have zero floating buttons and claim full vertical room.
        assertEquals(0, NowPlayingTheaterView.computeViewportGeometry(
                NowPlayingTheaterView.Presentation.CANVAS_FULL, 160, 1f).rightMargin);
        assertEquals(12, NowPlayingTheaterView.computeViewportGeometry(
                NowPlayingTheaterView.Presentation.CANVAS_FULL, 260, 1f).bottomMargin);

        // Entering sliding view defers the enter animator until mounted lyric rows finish layout
        // so row inflation never eats the animation clock and snaps in one frame.
        assertTrue(NowPlayingTheaterView.shouldDeferModeEnterUntilLayout(true, false, false));
        assertTrue(NowPlayingTheaterView.shouldDeferModeEnterUntilLayout(true, true, true));
        assertFalse(NowPlayingTheaterView.shouldDeferModeEnterUntilLayout(true, true, false));
        assertFalse(NowPlayingTheaterView.shouldDeferModeEnterUntilLayout(false, false, true));

        // End footer credit never renders at y=0 before lyric rows are actually mounted above it.
        assertFalse(NowPlayingTheaterView.shouldShowEndFooter(false, false));
        assertFalse(NowPlayingTheaterView.shouldShowEndFooter(true, false));
        assertFalse(NowPlayingTheaterView.shouldShowEndFooter(false, true));
        assertTrue(NowPlayingTheaterView.shouldShowEndFooter(true, true));

        // Load-lift reveal arms on track changes and late network arrivals (once rows are visible),
        // but stays off while enter transition itself is pending or still at rowsAlpha <= 0.15.
        assertFalse(NowPlayingTheaterView.shouldArmLoadEntrance(true, true, false, true, false, 0f));
        assertFalse(NowPlayingTheaterView.shouldArmLoadEntrance(true, true, false, false, true, 0.10f));
        assertTrue(NowPlayingTheaterView.shouldArmLoadEntrance(true, true, false, false, true, 0.35f));
        assertTrue(NowPlayingTheaterView.shouldArmLoadEntrance(true, true, false, false, false, 1f));
        assertFalse(NowPlayingTheaterView.shouldArmLoadEntrance(true, true, true, false, false, 1f));
        assertFalse(NowPlayingTheaterView.shouldArmLoadEntrance(false, true, false, false, false, 1f));

        // Furigana shadow pass flag toggles cleanly without leaking opaque ruby color.
        assertFalse(FuriganaText.FuriganaSpan.isShadowPass());
        FuriganaText.FuriganaSpan.onBeginShadowDraw();
        assertTrue(FuriganaText.FuriganaSpan.isShadowPass());
        FuriganaText.FuriganaSpan.onEndShadowDraw();
        assertFalse(FuriganaText.FuriganaSpan.isShadowPass());

        // 5b) Canvas Full atmospheric scrim + Below Video strict transparency.
        float[] belowStops = NowPlayingTheaterView.lowerScrimStops(0.40f, 0.61f);
        assertEquals(NowPlayingTheaterView.BELOW_VIDEO_SCRIM_COLORS.length, belowStops.length);
        for (int i = 1; i < belowStops.length; i++) assertTrue(belowStops[i] >= belowStops[i - 1]);
        float fullMid = sampleGradientAlpha(NowPlayingTheaterView.CANVAS_FULL_SCRIM_COLORS,
                NowPlayingTheaterView.CANVAS_FULL_SCRIM_STOPS, 0.54f);
        assertTrue("Canvas Full scrim stays atmospheric (0.30..0.45)", fullMid >= 0.30f && fullMid <= 0.45f);
        // Below Video stays 100% transparent through bandTopFrac (zero bleed onto 16:9 video).
        assertEquals(0f, sampleGradientAlpha(NowPlayingTheaterView.BELOW_VIDEO_SCRIM_COLORS, belowStops, 0.40f), 0.0001f);
        assertEquals(0f, sampleGradientAlpha(NowPlayingTheaterView.BELOW_VIDEO_SCRIM_COLORS, belowStops, 0.25f), 0.0001f);
        float belowFocus = sampleGradientAlpha(NowPlayingTheaterView.BELOW_VIDEO_SCRIM_COLORS,
                belowStops, 0.40f + (0.61f - 0.40f) * 0.60f);
        assertTrue("Below Video scrim ramps smoothly below video", belowFocus >= 0.28f && belowFocus <= 0.45f);

        // Pre-indexed sourceLine cascade distance matches source line spacing in O(1) per row.
        LyricsLine src0 = new LyricsLine();
        LyricsLine src1 = new LyricsLine();
        LyricsLine src2 = new LyricsLine();
        AppliedLine row0 = line("lead 0"); row0.sourceLine = src0;
        AppliedLine row0Bg = line("bg 0"); row0Bg.sourceLine = src0; row0Bg.bgLine = true;
        AppliedLine row1 = line("lead 1"); row1.sourceLine = src1;
        AppliedLine row2 = line("lead 2"); row2.sourceLine = src2;
        AppliedLine rowNoSrc = line("dot"); rowNoSrc.sourceLine = null;
        java.util.List<AppliedLine> cascadeRows = java.util.Arrays.asList(row0, row0Bg, row1, row2, rowNoSrc);
        java.util.Map<LyricsLine, Integer> srcIndexMap = NowPlayingTheaterView.buildSourceLineIndexMap(
                java.util.Arrays.asList(src0, src1, src2));
        assertEquals(0f, NowPlayingTheaterView.signedCascadeDistance(cascadeRows, srcIndexMap, row0Bg, 1, 0), 0.001f);
        assertEquals(1f, NowPlayingTheaterView.signedCascadeDistance(cascadeRows, srcIndexMap, row1, 2, 0), 0.001f);
        assertEquals(2f, NowPlayingTheaterView.signedCascadeDistance(cascadeRows, srcIndexMap, row2, 3, 0), 0.001f);
        assertEquals(-1f, NowPlayingTheaterView.signedCascadeDistance(cascadeRows, srcIndexMap, row0, 0, 2), 0.001f);
        assertEquals(4f, NowPlayingTheaterView.signedCascadeDistance(cascadeRows, srcIndexMap, rowNoSrc, 4, 0), 0.001f);
        assertEquals(0f, NowPlayingTheaterView.signedCascadeDistance(cascadeRows, srcIndexMap, row1, 2, -1), 0.001f);

        // Top-focused Now Playing scroll target: 1 prev line -> focus current (+ duet) -> more next lines.
        // Line 0 (no prev row): sits right at topPad.
        assertEquals(-24f, NowPlayingTheaterView.computeTopFocusScrollTarget(
                0, 160, 0, false, 1200, 24, 24, false), 0.01f);
        // Normal prev line (160px) fits completely above current (at y = 24 + 160 = 184px), leaving >1000px below.
        assertEquals(816f, NowPlayingTheaterView.computeTopFocusScrollTarget(
                1000, 180, 160, true, 1200, 24, 24, false), 0.01f);
        // Very tall prev line (400px) caps headroom to 28% of viewport (336px) so current + next lines stay visible.
        assertEquals(664f, NowPlayingTheaterView.computeTopFocusScrollTarget(
                1000, 360, 400, true, 1200, 24, 24, false), 0.01f);
        // Compact band with tall duet (current + duet = 400px in 480px viewport): shrinks headroom so both fit.
        assertEquals(944f, NowPlayingTheaterView.computeTopFocusScrollTarget(
                1000, 400, 140, true, 480, 20, 24, true), 0.01f);

        // Focus range frames concurrent duet partner and attached background vocal together with active line.
        AppliedLine prevSolo = line("prev");
        prevSolo.startMs = 0; prevSolo.endMs = 9000;
        AppliedLine duetA = line("voice A");
        duetA.startMs = 10000; duetA.endMs = 15000; duetA.oppositeAligned = false;
        AppliedLine duetB = line("voice B");
        duetB.startMs = 11000; duetB.endMs = 16000; duetB.oppositeAligned = true;
        AppliedLine nextSolo = line("next");
        nextSolo.startMs = 16000; nextSolo.endMs = 20000;
        java.util.List<AppliedLine> duetList = java.util.Arrays.asList(prevSolo, duetA, duetB, nextSolo);
        // While only voice A is active, focus is [1..1].
        long r1 = NowPlayingTheaterView.resolveFocusRange(duetList, 1, 10500);
        assertEquals(1, (int) (r1 >> 32));
        assertEquals(1, (int) (r1 & 0xffffffffL));
        // While both voice A and opposite-aligned voice B are active (anchor moved to 2), focus frames [1..2].
        long r2 = NowPlayingTheaterView.resolveFocusRange(duetList, 2, 12000);
        assertEquals(1, (int) (r2 >> 32));
        assertEquals(2, (int) (r2 & 0xffffffffL));
        // Attached background vocal shares sourceLine and stays grouped with its lead.
        com.eza.spicyex.lyrics.LyricsLine sharedLead = new com.eza.spicyex.lyrics.LyricsLine();
        duetA.sourceLine = sharedLead;
        AppliedLine bgRow = line("bg harmony");
        bgRow.bgLine = true; bgRow.sourceLine = sharedLead; bgRow.startMs = 11000; bgRow.endMs = 12000;
        long rBg = NowPlayingTheaterView.resolveFocusRange(
                java.util.Arrays.asList(prevSolo, duetA, bgRow, nextSolo), 1, 10500);
        assertEquals(1, (int) (rBg >> 32));
        assertEquals(2, (int) (rBg & 0xffffffffL));
        // Combined duet + intervening ended background row: [lead A (10-20s), bg A (11-12s),
        // opposite lead B (13-19s)] at 14s keeps lead A framed when primary anchor is lead B.
        AppliedLine leadA = line("lead A");
        leadA.startMs = 10000; leadA.endMs = 20000; leadA.oppositeAligned = false;
        leadA.sourceLine = sharedLead;
        AppliedLine leadB = line("lead B");
        leadB.startMs = 13000; leadB.endMs = 19000; leadB.oppositeAligned = true;
        java.util.List<AppliedLine> interleavedDuet = java.util.Arrays.asList(leadA, bgRow, leadB);
        long rInterleaved = NowPlayingTheaterView.resolveFocusRange(interleavedDuet, 2, 14000);
        assertEquals(0, (int) (rInterleaved >> 32));
        assertEquals(2, (int) (rInterleaved & 0xffffffffL));
        assertEquals(-12f, NowPlayingTheaterView.computeTopFocusScrollTarget(
                0, 440, 0, false, 480, 12, 12, false), 0.01f);
        // Forward traversal also spans an intervening bg row to include a concurrent duet lead.
        long rInterleavedFwd = NowPlayingTheaterView.resolveFocusRange(interleavedDuet, 0, 14000);
        assertEquals(0, (int) (rInterleavedFwd >> 32));
        assertEquals(2, (int) (rInterleavedFwd & 0xffffffffL));
        // Once lead A ends (at 21s while lead B still active if extended), do not pull stale lead A.
        leadB.endMs = 22000;
        long rAfterAEnded = NowPlayingTheaterView.resolveFocusRange(interleavedDuet, 2, 21000);
        assertEquals(2, (int) (rAfterAEnded >> 32));
        assertEquals(2, (int) (rAfterAEnded & 0xffffffffL));
        // Four+ intervening background rows: [lead A (10-20s), bg1..bg4 (ended before 14s),
        // opposite lead B (13-22s)] at 14s still keeps the full duet group framed in both
        // directions (no artificial probe cutoff) and stops at ended leads / dot barriers.
        java.util.List<AppliedLine> fourBgDuet = new java.util.ArrayList<>();
        fourBgDuet.add(leadA);
        for (int b = 0; b < 4; b++) {
            AppliedLine bg = line("bg " + b);
            bg.bgLine = true;
            bg.sourceLine = sharedLead;
            bg.startMs = 11000 + b * 200L;
            bg.endMs = 12000 + b * 200L;
            fourBgDuet.add(bg);
        }
        fourBgDuet.add(leadB);
        long rFourBgBack = NowPlayingTheaterView.resolveFocusRange(fourBgDuet, 5, 14000);
        assertEquals(0, (int) (rFourBgBack >> 32));
        assertEquals(5, (int) (rFourBgBack & 0xffffffffL));
        assertEquals(-12f, NowPlayingTheaterView.computeTopFocusScrollTarget(
                0, 600, 0, false, 720, 12, 12, false), 0.01f);
        long rFourBgFwd = NowPlayingTheaterView.resolveFocusRange(fourBgDuet, 0, 14000);
        assertEquals(0, (int) (rFourBgFwd >> 32));
        assertEquals(5, (int) (rFourBgFwd & 0xffffffffL));
        long rFourBgEndedA = NowPlayingTheaterView.resolveFocusRange(fourBgDuet, 5, 21000);
        assertEquals(5, (int) (rFourBgEndedA >> 32));
        assertEquals(5, (int) (rFourBgEndedA & 0xffffffffL));
        // Intervening dot row still halts backward/forward probing across separate sections.
        AppliedLine dotBarrier = line("♪");
        dotBarrier.dotLine = true;
        java.util.List<AppliedLine> dotSeparated = java.util.Arrays.asList(leadA, dotBarrier, leadB);
        long rDotBack = NowPlayingTheaterView.resolveFocusRange(dotSeparated, 2, 14000);
        assertEquals(2, (int) (rDotBack >> 32));
        assertEquals(2, (int) (rDotBack & 0xffffffffL));

        // Linear-time mode-transition rowsAlpha guarantees zero opacity overlap with the 1-line
        // card on both enter (card clears at 0.25 <= 0.30 start) and exit (rows clear at 0.68
        // before card starts fading back in at 1 - 200/520 = 0.615).
        assertEquals(0f, NowPlayingTheaterView.modeTransitionRowsAlpha(0f, false), 0.0001f);
        assertEquals(0f, NowPlayingTheaterView.modeTransitionRowsAlpha(0.25f, false), 0.0001f);
        assertEquals(0f, NowPlayingTheaterView.modeTransitionRowsAlpha(
                NowPlayingTheaterView.ENTER_ROWS_LINEAR_START, false), 0.0001f);
        assertTrue(NowPlayingTheaterView.modeTransitionRowsAlpha(0.50f, false) > 0.3f);
        assertEquals(1f, NowPlayingTheaterView.modeTransitionRowsAlpha(1f, false), 0.0001f);
        assertEquals(1f, NowPlayingTheaterView.modeTransitionRowsAlpha(1f, true), 0.0001f);
        assertTrue(NowPlayingTheaterView.modeTransitionRowsAlpha(0.84f, true) > 0.4f);
        assertEquals(0f, NowPlayingTheaterView.modeTransitionRowsAlpha(
                NowPlayingTheaterView.EXIT_ROWS_LINEAR_CLEAR, true), 0.0001f);
        assertEquals(0f, NowPlayingTheaterView.modeTransitionRowsAlpha(0.615f, true), 0.0001f);
        assertEquals(0f, NowPlayingTheaterView.modeTransitionRowsAlpha(0f, true), 0.0001f);

        // Virtualized 50-row direct entry into a duet spanning 11 ended background rows:
        // A at 0 (10-20s), bg1..bg11 at 1..11 (ended), opposite B at 12 (13-22s), future rows 13..49.
        // Expanded BoundedLyricWindow covers both focus endpoints (0..12) instead of leaving index 0 unmounted.
        java.util.List<AppliedLine> longVirtualized = new java.util.ArrayList<>();
        longVirtualized.add(leadA);
        for (int b = 0; b < 11; b++) {
            AppliedLine bg = line("bg long " + b);
            bg.bgLine = true;
            bg.sourceLine = sharedLead;
            bg.startMs = 11000 + b * 100L;
            bg.endMs = 12000 + b * 100L;
            longVirtualized.add(bg);
        }
        longVirtualized.add(leadB);
        for (int k = 13; k < 50; k++) {
            AppliedLine future = line("future " + k);
            future.startMs = 30000 + k * 1000L;
            future.endMs = 31000 + k * 1000L;
            longVirtualized.add(future);
        }
        long rLong = NowPlayingTheaterView.resolveFocusRange(longVirtualized, 12, 14000);
        int longStart = (int) (rLong >> 32);
        int longEnd = (int) (rLong & 0xffffffffL);
        assertEquals(0, longStart);
        assertEquals(12, longEnd);
        BoundedLyricWindow theaterWindow = new BoundedLyricWindow(32, 10, 14);
        BoundedLyricWindow.Range baseRange = theaterWindow.rangeFor(50, 12);
        assertEquals(2, baseRange.start);
        assertTrue(NowPlayingTheaterView.needsFocusRemount(
                baseRange.start, baseRange.end, Math.max(0, longStart - 1), longEnd));
        BoundedLyricWindow.Range expandedRange = theaterWindow.rangeFor(
                50, 12, Math.max(0, longStart - 1), longEnd);
        assertEquals(0, expandedRange.start);
        assertEquals(26, expandedRange.end);
        assertFalse(NowPlayingTheaterView.needsFocusRemount(
                expandedRange.start, expandedRange.end, Math.max(0, longStart - 1), longEnd));
        // When focusStart > 0 (e.g., focus [10..22] on 50 rows), requiredStart = focusStart - 1 = 9
        // ensures the single previous line above the duet is also mounted.
        BoundedLyricWindow.Range midExpanded = theaterWindow.rangeFor(50, 22, 9, 22);
        assertEquals(9, midExpanded.start);
        assertEquals(36, midExpanded.end);

        // Mid-enter cancellation must preserve exact intermediate progress and rowsAlpha without
        // snapping to (1f, 1f) when Android fires onAnimationCancel + onAnimationEnd during reversal.
        NowPlayingTheaterView.ModeTransitionState mt = new NowPlayingTheaterView.ModeTransitionState();
        int enterTok = mt.beginEnter();
        assertTrue(mt.applyEnterFrame(enterTok, 0f, 0f, 0.87f, 0.50f));
        float midVisual = mt.visualProgress();
        float midRows = mt.rowsAlpha();
        assertEquals(0.87f, midVisual, 0.0001f);
        assertTrue(midRows > 0.4f && midRows < 0.6f);
        // Reversing to exit invalidates enterTok before cancel runs; neither cancelled nor stale
        // enter completion may overwrite the interrupted progress with (1f, 1f).
        int exitTok = mt.beginExit();
        assertFalse(mt.completeEnter(enterTok, true));
        assertFalse(mt.completeEnter(enterTok, false));
        assertEquals(midVisual, mt.visualProgress(), 0.0001f);
        assertEquals(midRows, mt.rowsAlpha(), 0.0001f);
        assertTrue(mt.applyExitFrame(exitTok, midVisual, midRows, 0f, 0f));
        assertEquals(midVisual, mt.visualProgress(), 0.0001f);
        assertEquals(midRows, mt.rowsAlpha(), 0.0001f);
        assertTrue(mt.applyExitFrame(exitTok, midVisual, midRows, 0.5f, 0.5f));
        assertEquals(midVisual * 0.5f, mt.visualProgress(), 0.0001f);
        assertEquals(0f, mt.rowsAlpha(), 0.0001f);
        // Reversing back to enter mid-exit prevents stale exit completion from hiding theater
        // and resumes smoothly from the interrupted visual progress (never resetting to 0).
        float midExitVisual = mt.visualProgress();
        int reEnterTok = mt.beginEnter();
        assertFalse(mt.completeExit(exitTok, true));
        assertFalse(mt.completeExit(exitTok, false));
        assertEquals(midExitVisual, mt.visualProgress(), 0.0001f);
        assertEquals(0f, mt.rowsAlpha(), 0.0001f);
        assertTrue(mt.completeEnter(reEnterTok, false));
        assertEquals(1f, mt.visualProgress(), 0.0001f);
        assertEquals(1f, mt.rowsAlpha(), 0.0001f);

        // Now Playing theater disables per-row distance blur across ALL backgrounds (cover ambient,
        // 9:16 Canvas video, and landscape video) via one single unified fullscreen pipeline.
        LyricsRenderConfig theaterCfg = apple.forTheater();
        assertFalse(theaterCfg.lineBlurEnabled);
        assertEquals(0f, theaterCfg.blurQuality, 0.0001f);
        assertEquals(null, theaterCfg.ink);
        assertTrue(theaterCfg.appleStyle);
        assertEquals(apple.motion.appleDimPassed(), theaterCfg.appleDimPassed);
        assertEquals(apple.translationBright, theaterCfg.translationBright);

        // End footer formatting matches fullscreen's writer/source/provider credit.
        LyricsDocument creditDoc = document(line("end"));
        creditDoc.type = "Syllable";
        creditDoc.provider = "Apple Music Cache";
        String withWriters = NowPlayingTheaterView.buildSourceFooterText(creditDoc, true);
        assertTrue(withWriters.contains("Syllable"));
        assertFalse(withWriters.contains("lyrics provided by"));
        String withoutWriters = NowPlayingTheaterView.buildSourceFooterText(creditDoc, false);
        assertTrue(withoutWriters.contains("Syllable"));
        assertTrue(withoutWriters.contains("lyrics provided by Apple Music"));

        // Measured coverage remount triggers when short rows leave empty space at viewport bottom
        // or top before the index-edge buffer fires.
        assertTrue(NowPlayingTheaterView.needsCoverageRemount(
                0, 24, 40, 15, 0, 1000, 650f, 400, 48));
        assertFalse(NowPlayingTheaterView.needsCoverageRemount(
                0, 24, 40, 10, 0, 1500, 400f, 400, 48));
        assertFalse(NowPlayingTheaterView.needsCoverageRemount(
                0, 18, 19, 15, 0, 700, 500f, 400, 48));

        // Steady frames where rows stay visible with unchanged geometry must NOT reset scroll
        // initialization (otherwise smooth springs and Apple row cascades snap every frame).
        assertFalse(NowPlayingTheaterView.shouldResetScrollAfterVisibilitySync(true, true, false));
        assertFalse(NowPlayingTheaterView.shouldResetScrollAfterVisibilitySync(false, false, false));
        assertFalse(NowPlayingTheaterView.shouldResetScrollAfterVisibilitySync(true, false, true));
        assertTrue(NowPlayingTheaterView.shouldResetScrollAfterVisibilitySync(false, true, false));
        assertTrue(NowPlayingTheaterView.shouldResetScrollAfterVisibilitySync(true, true, true));
    }

    private static AppliedLine line(String text) {
        AppliedLine line = new AppliedLine();
        line.text = text;
        line.startMs = 1000L;
        line.endMs = 4000L;
        line.sourceLine = new LyricsLine();
        line.sourceLine.text = text;
        line.sourceLine.startMs = line.startMs;
        line.sourceLine.endMs = line.endMs;
        return line;
    }

    private static SyllableSegment word(String text, boolean partOfWord) {
        SyllableSegment seg = new SyllableSegment();
        seg.text = text;
        seg.partOfWord = partOfWord;
        return seg;
    }

    private static LyricsDocument document(AppliedLine line) {
        LyricsDocument doc = new LyricsDocument();
        doc.appliedLines.add(line);
        if (line != null && line.sourceLine != null) doc.lines.add(line.sourceLine);
        return doc;
    }

    @Test
    public void stageTapObserverSupportsDoubleTapSingleTapAndOffAndRejectsDrags() {
        final int DOWN = android.view.MotionEvent.ACTION_DOWN;
        final int MOVE = android.view.MotionEvent.ACTION_MOVE;
        final int UP = android.view.MotionEvent.ACTION_UP;
        final int CANCEL = android.view.MotionEvent.ACTION_CANCEL;
        final int POINTER_DOWN = android.view.MotionEvent.ACTION_POINTER_DOWN;

        NowPlayingTheaterView.StageTapObserver obs =
                new NowPlayingTheaterView.StageTapObserver(24, 180, 40L, 300L, 260L);

        // Default DOUBLE_TAP: valid double-tap triggers once and resets so triple-tap does not fire twice.
        assertFalse(obs.onTouch(DOWN, 100L, 100L, 200f, 300f));
        assertFalse(obs.onTouch(UP, 100L, 160L, 205f, 304f));
        assertFalse(obs.onTouch(DOWN, 280L, 280L, 210f, 310f));
        assertTrue(obs.onTouch(UP, 280L, 330L, 212f, 312f));
        assertFalse(obs.isTracking());
        assertFalse(obs.onTouch(DOWN, 420L, 420L, 210f, 310f));
        assertFalse(obs.onTouch(UP, 420L, 470L, 210f, 310f));

        // SINGLE_TAP triggers on a clean single tap unless allowSingleTap is false (Canvas Peek),
        // and still rejects drags and slow presses.
        obs.setMode(com.eza.spicyex.settings.values.LiveCardTapMode.SINGLE_TAP);
        assertFalse(obs.onTouch(DOWN, 800L, 800L, 150f, 200f, true));
        assertTrue(obs.onTouch(UP, 800L, 860L, 152f, 202f, true));
        assertFalse(obs.onTouch(DOWN, 900L, 900L, 150f, 200f, false));
        assertFalse(obs.onTouch(UP, 900L, 950L, 150f, 200f, false));
        assertFalse(obs.onTouch(DOWN, 960L, 960L, 150f, 200f, true));
        assertFalse(obs.onTouch(MOVE, 960L, 980L, 190f, 200f, true));
        assertFalse(obs.onTouch(UP, 960L, 995L, 190f, 200f, true));

        // OFF never triggers.
        obs.setMode(com.eza.spicyex.settings.values.LiveCardTapMode.OFF);
        assertFalse(obs.onTouch(DOWN, 1000L, 1000L, 150f, 200f, true));
        assertFalse(obs.onTouch(UP, 1000L, 1040L, 150f, 200f, true));

        obs.setMode(com.eza.spicyex.settings.values.LiveCardTapMode.DOUBLE_TAP);

        // Matches AOSP GestureDetector first-DOWN deadline: DOWN=0, UP=130, second DOWN=325
        // exceeds 0 + 300ms even though 325 - 130 = 195ms <= 300ms, so Spotify's single-tap
        // already fired; Theater must reject and re-arm Tap 2 as a fresh Tap 1.
        obs.reset();
        assertFalse(obs.onTouch(DOWN, 0L, 0L, 200f, 300f));
        assertFalse(obs.onTouch(UP, 0L, 130L, 200f, 300f));
        assertFalse(obs.onTouch(DOWN, 325L, 325L, 200f, 300f)); // 325 - 0 >= 300 -> rejected
        assertFalse(obs.onTouch(UP, 325L, 385L, 200f, 300f));   // becomes fresh Tap 1
        assertFalse(obs.onTouch(DOWN, 520L, 520L, 205f, 305f)); // 195ms after 325 < 300 -> valid
        assertTrue(obs.onTouch(UP, 520L, 570L, 205f, 305f));

        // Capacitive bounce (< 40ms) does not fire, and expired gap (> 300ms) re-arms Tap 2 as Tap 1.
        obs.reset();
        assertFalse(obs.onTouch(DOWN, 1000L, 1000L, 100f, 100f));
        assertFalse(obs.onTouch(UP, 1000L, 1050L, 100f, 100f));
        assertFalse(obs.onTouch(DOWN, 1070L, 1070L, 100f, 100f)); // 20ms < 40ms
        assertFalse(obs.onTouch(UP, 1070L, 1120L, 100f, 100f));   // becomes new Tap 1
        assertFalse(obs.onTouch(DOWN, 1500L, 1500L, 100f, 100f)); // 430ms after 1070, re-arms
        assertFalse(obs.onTouch(UP, 1500L, 1550L, 100f, 100f));
        assertFalse(obs.onTouch(DOWN, 1700L, 1700L, 108f, 105f)); // 200ms after 1500 < 300
        assertTrue(obs.onTouch(UP, 1700L, 1760L, 110f, 105f));

        // Horizontal carousel swipe or vertical PeekScrollView drag cancels double-tap.
        obs.reset();
        assertFalse(obs.onTouch(DOWN, 2000L, 2000L, 200f, 200f));
        assertFalse(obs.onTouch(UP, 2000L, 2040L, 200f, 200f));
        assertFalse(obs.onTouch(DOWN, 2150L, 2150L, 200f, 200f));
        assertFalse(obs.onTouch(MOVE, 2150L, 2170L, 235f, 200f)); // dx=35 > 24 slop
        assertFalse(obs.onTouch(UP, 2150L, 2190L, 235f, 200f));
        assertFalse(obs.isTracking());

        // Jump on ACTION_UP beyond touchSlop, distant second tap, slow tap, multitouch, and cancel.
        obs.reset();
        assertFalse(obs.onTouch(DOWN, 3000L, 3000L, 200f, 200f));
        assertFalse(obs.onTouch(UP, 3000L, 3040L, 200f, 200f));
        assertFalse(obs.onTouch(DOWN, 3160L, 3160L, 200f, 200f));
        assertFalse(obs.onTouch(UP, 3160L, 3200L, 200f, 240f)); // dy=40 > 24 on UP
        assertFalse(obs.isTracking());

        obs.reset();
        assertFalse(obs.onTouch(DOWN, 4000L, 4000L, 100f, 100f));
        assertFalse(obs.onTouch(UP, 4000L, 4040L, 100f, 100f));
        assertFalse(obs.onTouch(DOWN, 4150L, 4150L, 400f, 100f)); // dx=300 >= 180 doubleTapSlop
        assertFalse(obs.onTouch(UP, 4150L, 4190L, 400f, 100f));

        obs.reset();
        assertFalse(obs.onTouch(DOWN, 5000L, 5000L, 100f, 100f));
        assertFalse(obs.onTouch(UP, 5000L, 5350L, 100f, 100f)); // 350ms > 300ms maxTap
        assertFalse(obs.isTracking());

        obs.reset();
        assertFalse(obs.onTouch(DOWN, 6000L, 6000L, 100f, 100f));
        assertFalse(obs.onTouch(UP, 6000L, 6040L, 100f, 100f));
        assertFalse(obs.onTouch(DOWN, 6160L, 6160L, 100f, 100f));
        assertFalse(obs.onTouch(POINTER_DOWN, 6160L, 6170L, 100f, 100f));
        assertFalse(obs.onTouch(UP, 6160L, 6200L, 100f, 100f));
        assertFalse(obs.isTracking());

        obs.reset();
        assertFalse(obs.onTouch(DOWN, 7000L, 7000L, 100f, 100f));
        assertFalse(obs.onTouch(UP, 7000L, 7040L, 100f, 100f));
        assertFalse(obs.onTouch(DOWN, 7160L, 7160L, 100f, 100f));
        assertFalse(obs.onTouch(CANCEL, 7160L, 7180L, 100f, 100f));
        assertFalse(obs.onTouch(UP, 7160L, 7200L, 100f, 100f));
        assertFalse(obs.isTracking());
    }

    private static float sampleGradientAlpha(int[] colors, float[] stops, float position) {
        if (position <= stops[0]) return (colors[0] >>> 24) / 255f;
        int last = stops.length - 1;
        if (position >= stops[last]) return (colors[last] >>> 24) / 255f;
        for (int i = 0; i < last; i++) {
            if (position <= stops[i + 1]) {
                float span = stops[i + 1] - stops[i];
                float t = span <= 0f ? 1f : (position - stops[i]) / span;
                float a0 = (colors[i] >>> 24) / 255f;
                float a1 = (colors[i + 1] >>> 24) / 255f;
                return a0 + (a1 - a0) * t;
            }
        }
        return (colors[last] >>> 24) / 255f;
    }
}
