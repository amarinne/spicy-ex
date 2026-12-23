package com.eza.spicyex.auto;

import com.eza.spicyex.lyrics.AppliedLine;
import com.eza.spicyex.lyrics.SyllableSegment;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class AutoSurfaceFitTest {
    @Test public void secondaryRowsBelongOnlyToFullPlayer() {
        assertTrue(AutoSurfaceFit.secondaryAllowed("player-full"));
        assertFalse(AutoSurfaceFit.secondaryAllowed("player"));
        assertFalse(AutoSurfaceFit.secondaryAllowed("weather"));
        assertFalse(AutoSurfaceFit.secondaryAllowed(null));
    }

    @Test public void duetFitsBothLyricSurfacesAndCapsEachSection() {
        assertTrue(AutoSurfaceFit.duetAllowed("player"));
        assertTrue(AutoSurfaceFit.duetAllowed("player-full"));
        assertFalse(AutoSurfaceFit.duetAllowed("weather"));
        assertFalse(AutoSurfaceFit.duetAllowed(null));
        assertEquals(1, AutoSurfaceFit.secondaryLineCap(true));
        assertEquals(2, AutoSurfaceFit.secondaryLineCap(false));
    }

    @Test public void dotsFollowThreeCalculatedStepsAndStayLitInsteadOfRepeating() {
        AppliedLine gap = com.eza.spicyex.lyrics.render.LyricTimeline.createAppliedDotRow(1000, 10550, false);
        assertEquals(4000, gap.words.get(0).endMs);
        assertEquals(7000, gap.words.get(1).endMs);
        assertEquals(10000, gap.words.get(2).endMs);
        assertEquals(.35f, AutoSurfaceFit.dotAlpha(gap, 1000, 0), .001f);
        assertEquals(1f, AutoSurfaceFit.dotAlpha(gap, 4000, 0), .001f);
        assertEquals(.35f, AutoSurfaceFit.dotAlpha(gap, 4000, 1), .001f);
        assertEquals(1f, AutoSurfaceFit.dotAlpha(gap, 7000, 1), .001f);
        assertEquals(.35f, AutoSurfaceFit.dotAlpha(gap, 7000, 2), .001f);
        assertEquals(1f, AutoSurfaceFit.dotAlpha(gap, 10000, 2), .001f);
        for (long pos = 4000; pos <= 10000; pos += 30)
            assertEquals(1f, AutoSurfaceFit.dotAlpha(gap, pos, 0), .001f);
        assertEquals(.5f, AutoSurfaceFit.dotAlpha(gap, 10300, 2), .001f);
        assertEquals(0f, AutoSurfaceFit.dotAlpha(gap, 10550, 2), .001f);
    }
    @Test public void dotSpeedChangesWithGapLengthAndPlayheadNotWallTime() {
        AppliedLine shortGap = com.eza.spicyex.lyrics.render.LyricTimeline.createAppliedDotRow(0, 6550, false);
        AppliedLine longGap = com.eza.spicyex.lyrics.render.LyricTimeline.createAppliedDotRow(0, 18550, false);
        assertTrue(AutoSurfaceFit.dotAlpha(shortGap, 1000, 0) > AutoSurfaceFit.dotAlpha(longGap, 1000, 0));
        AppliedLine shifted = com.eza.spicyex.lyrics.render.LyricTimeline.createAppliedDotRow(50000, 56550, false);
        assertEquals(AutoSurfaceFit.dotAlpha(shortGap, 1000, 0), AutoSurfaceFit.dotAlpha(shifted, 51000, 0), .001f);
    }
    @Test public void readableSentenceCapTracksContentWidthAndFontScale() {
        assertEquals(56, AutoSurfaceFit.comfortableMaximum(378, 1f));
        assertEquals(56, AutoSurfaceFit.comfortableMaximum(384, 1f));
        assertEquals(80, AutoSurfaceFit.comfortableMaximum(706, 1f));
        assertEquals(56, AutoSurfaceFit.comfortableMaximum(756, 2f));
        assertEquals(56, AutoSurfaceFit.comfortableMaximum(100, 1f));
        assertEquals(80, AutoSurfaceFit.comfortableMaximum(2000, 1f));
    }
    @Test public void selectsLargestFitIncludingSecondaryReserve() {
        assertEquals(70, AutoSurfaceFit.largestSize(24, 128, size -> size * 2 + 60 <= 200));
        assertEquals(128, AutoSurfaceFit.largestSize(24, 128, size -> true));
        assertEquals(-1, AutoSurfaceFit.largestSize(24, 128, size -> false));
        // Recovers from a 1sp non-monotonic hinting dip at mid-range.
        assertEquals(52, AutoSurfaceFit.largestSize(24, 80, size -> size <= 50 || size == 52));
        assertTrue(AutoSurfaceFit.pages("text", (start, end) -> false).isEmpty());
    }

    @Test public void geometryAwareBudgetExpandsTallAndSquareCardsWithoutTouchingWeatherOrMeta() {
        // Tall compact card (screenshot proportions ~496x690 @1x): 5 lines solo, 3 duet, maxSp 72, soft fill 86%, secondary allowed.
        AutoSurfaceFit.FitBudget tallSolo = AutoSurfaceFit.budget("player", false, 496, 690, 1f, 1f, 544f, false);
        assertEquals(32, tallSolo.minimumSp);
        assertEquals(72, tallSolo.maximumSp);
        assertEquals(5, tallSolo.maxMainLines);
        assertEquals(Math.round(690 * 0.86f), tallSolo.fitHeightPx);
        assertEquals(690, tallSolo.hardHeightPx);
        assertTrue(tallSolo.secondaryAllowed);
        assertEquals(2, tallSolo.secondaryLineCap);
        assertEquals(36, tallSolo.secondaryMinMainSp);
        assertEquals(16, tallSolo.duetGapPx);

        AutoSurfaceFit.FitBudget tallDuet = AutoSurfaceFit.budget("player", false, 496, 690, 1f, 1f, 544f, true);
        assertEquals(3, tallDuet.maxMainLines);
        assertFalse(AutoSurfaceFit.duetKeepsSecondary("player"));

        // Square compact card (341x316 @1x): 4 lines solo (avoids premature paging), 32..56sp, no secondary, full height.
        AutoSurfaceFit.FitBudget square = AutoSurfaceFit.budget("player", false, 341, 316, 1f, 1f, 365f, false);
        assertEquals(32, square.minimumSp);
        assertEquals(56, square.maximumSp);
        assertEquals(4, square.maxMainLines);
        assertEquals(316, square.fitHeightPx);
        assertFalse(square.secondaryAllowed);

        // Wide full player (756x396 @1x): 4 lines solo, 3 duet, 24..80sp, secondary allowed.
        AutoSurfaceFit.FitBudget fullSolo = AutoSurfaceFit.budget("player-full", false, 756, 396, 1f, 1f, 780f, false);
        assertEquals(24, fullSolo.minimumSp);
        assertEquals(80, fullSolo.maximumSp);
        assertEquals(4, fullSolo.maxMainLines);
        assertTrue(fullSolo.secondaryAllowed);
        assertTrue(AutoSurfaceFit.duetKeepsSecondary("player-full"));
        AutoSurfaceFit.FitBudget fullDuet = AutoSurfaceFit.budget("player-full", false, 756, 396, 1f, 1f, 780f, true);
        assertEquals(3, fullDuet.maxMainLines);

        // Compact metadata strip & frozen Coolwalk weather card keep their exact caps.
        AutoSurfaceFit.FitBudget meta = AutoSurfaceFit.budget(AutoSurfaceFit.TARGET_PLAYER_META, false, 420, 72, 1f, 1f, 600f, false);
        assertEquals(24, meta.minimumSp);
        assertEquals(32, meta.maximumSp);
        assertEquals(1, meta.maxMainLines);
        assertEquals(4, meta.duetGapPx);
        assertTrue(meta.secondaryAllowed);

        AutoSurfaceFit.FitBudget weather = AutoSurfaceFit.budget("weather", false, 320, 480, 1f, 1f, 320f, false);
        assertEquals(24, weather.minimumSp);
        assertEquals(28, weather.maximumSp);
        assertEquals(3, weather.maxMainLines);
        assertFalse(weather.secondaryAllowed);

        // Full-card Cielo lyric takeover (player-card) unlocks centered multi-line + reading/translation + duet + 80sp ceiling.
        AutoSurfaceFit.FitBudget cardWide = AutoSurfaceFit.budget(AutoSurfaceFit.TARGET_PLAYER_CARD, false, 600, 196, 1f, 1f, 600f, false);
        assertEquals(24, cardWide.minimumSp);
        assertEquals(80, cardWide.maximumSp);
        assertEquals(3, cardWide.maxMainLines);
        assertTrue(cardWide.secondaryAllowed);
        assertEquals(2, cardWide.secondaryLineCap);
        assertTrue(AutoSurfaceFit.duetAllowed(AutoSurfaceFit.TARGET_PLAYER_CARD));
        assertTrue(AutoSurfaceFit.duetKeepsSecondary(AutoSurfaceFit.TARGET_PLAYER_CARD));

        AutoSurfaceFit.FitBudget cardTall = AutoSurfaceFit.budget(AutoSurfaceFit.TARGET_PLAYER_CARD, false, 496, 690, 1f, 1f, 544f, false);
        assertEquals(80, cardTall.maximumSp);
        assertEquals(5, cardTall.maxMainLines);
        assertEquals(Math.round(690 * 0.86f), cardTall.fitHeightPx);
        assertTrue(cardTall.secondaryAllowed);

        // Narrow tall card (~355dp wide) caps font proportionally so short CJK/Latin tokens don't explode into 3-char towers.
        AutoSurfaceFit.FitBudget cardNarrowTall = AutoSurfaceFit.budget(AutoSurfaceFit.TARGET_PLAYER_CARD, false, 355, 670, 1f, 1f, 355f, false);
        assertEquals(60, cardNarrowTall.maximumSp);
    }

    @Test public void smoothWidthAndSecondaryScalingStayMonotonic() {
        int prevMax = 0;
        float prevPlayerSec = 0f, prevFullSec = 0f;
        for (int w = 200; w <= 800; w += 20) {
            int max = AutoSurfaceFit.smoothWidthMaximum(w, 1f);
            assertTrue("smoothWidthMaximum regressed at " + w, max >= prevMax);
            prevMax = max;
        }
        assertEquals(56, AutoSurfaceFit.smoothWidthMaximum(420, 1f));
        assertEquals(68, AutoSurfaceFit.smoothWidthMaximum(510, 1f));
        assertEquals(80, AutoSurfaceFit.smoothWidthMaximum(600, 1f));
        for (int sp = 24; sp <= 80; sp++) {
            float pSec = AutoSurfaceFit.secondaryTextSp("player", sp);
            float fSec = AutoSurfaceFit.secondaryTextSp("player-full", sp);
            assertTrue(pSec >= prevPlayerSec && pSec >= 18f && pSec <= 28f);
            assertTrue(fSec >= prevFullSec && fSec >= 20f && fSec <= 32f);
            prevPlayerSec = pSec;
            prevFullSec = fSec;
        }
    }
    @Test public void pagesCoverTextWithoutSplittingSurrogateOrCombiningMark() {
        String text = "alpha 🎵 e\u0301 beta 界かな";
        List<int[]> pages = AutoSurfaceFit.pages(text, (start, end) -> end - start <= 7);
        int next = 0;
        for (int[] page : pages) {
            assertEquals(next, page[0]); assertTrue(page[1] > page[0]);
            if (page[1] < text.length()) {
                assertFalse(Character.isLowSurrogate(text.charAt(page[1])));
                assertNotEquals(Character.NON_SPACING_MARK, Character.getType(text.charAt(page[1])));
            }
            next = page[1];
        }
        assertEquals(text.length(), next);
    }
    @Test public void japaneseVerbStaysWholeAcrossPagesAndSlices() {
        AppliedLine line = new AppliedLine(); line.text = "曖昧な心を 解かして繋いだ";
        line.displayLayoutGroups = java.util.Arrays.asList(
                new com.eza.spicyex.lyrics.DisplayLayoutGroup(0, 3, "ja", true, 1),
                new com.eza.spicyex.lyrics.DisplayLayoutGroup(3, 5, "ja", true, 1),
                new com.eza.spicyex.lyrics.DisplayLayoutGroup(6, 10, "ja", true, 1),
                new com.eza.spicyex.lyrics.DisplayLayoutGroup(10, 13, "ja", true, 1));
        List<int[]> pages = AutoSurfaceFit.pages(line.text, line.displayLayoutGroups,
                (start, end) -> end - start <= 11);
        assertEquals(2, pages.size());
        // Balanced split lands on the space boundary (6), keeping both verbs whole instead of
        // packing 10 characters on page 1 and stranding "繋いだ" on page 2.
        assertEquals(6, pages.get(0)[1]);
        assertEquals("曖昧な心を", line.text.substring(pages.get(0)[0], pages.get(0)[1]).trim());
        assertEquals("解かして繋いだ", line.text.substring(pages.get(1)[0], pages.get(1)[1]).trim());
        // Even without spaces, a midpoint inside "解かして" [5,9] snaps to a group boundary.
        AppliedLine unspaced = new AppliedLine(); unspaced.text = "曖昧な心を解かして繋いだ";
        unspaced.displayLayoutGroups = java.util.Arrays.asList(
                new com.eza.spicyex.lyrics.DisplayLayoutGroup(0, 3, "ja", true, 1),
                new com.eza.spicyex.lyrics.DisplayLayoutGroup(3, 5, "ja", true, 1),
                new com.eza.spicyex.lyrics.DisplayLayoutGroup(5, 9, "ja", true, 1),
                new com.eza.spicyex.lyrics.DisplayLayoutGroup(9, 12, "ja", true, 1));
        List<int[]> unspacedPages = AutoSurfaceFit.pages(unspaced.text, unspaced.displayLayoutGroups,
                (start, end) -> end - start <= 9);
        assertEquals(2, unspacedPages.size());
        assertEquals(5, unspacedPages.get(0)[1]);
        AppliedLine last = AutoLyricsView.slice(line, 10, 13);
        assertEquals("繋いだ", last.text);
        assertEquals(0, last.displayLayoutGroups.get(0).start);
        assertEquals(3, last.displayLayoutGroups.get(0).end);
        assertSame(last.displayLayoutGroups, com.eza.spicyex.lyrics.render.DisplayLayoutGroupPlanner.forLine(last));
        String before = AutoLyricsView.contentSignature(last);
        last.displayLayoutGroups = java.util.Collections.emptyList();
        assertNotEquals(before, AutoLyricsView.contentSignature(last));
    }
    @Test public void oversizedJapaneseGroupCanStillPageWithoutLosingText() {
        String text = "繋いだ";
        List<int[]> pages = AutoSurfaceFit.pages(text, java.util.Collections.singletonList(
                new com.eza.spicyex.lyrics.DisplayLayoutGroup(0, 3, "ja", true, 1)),
                (start, end) -> end - start <= 2);
        assertEquals(2, pages.size());
        assertEquals(0, pages.get(0)[0]); assertEquals(3, pages.get(1)[1]);
    }
    @Test public void pageBreakBalancesTwoPageLinesInsteadOfGreedyFill() {
        String text = "alpha beta gamma delta";
        List<int[]> pages = AutoSurfaceFit.pages(text, (start, end) -> wordsIn(text, start, end) <= 3);
        assertEquals(2, pages.size());
        assertEquals(2, wordsIn(text, pages.get(0)[0], pages.get(0)[1]));
        assertEquals(2, wordsIn(text, pages.get(1)[0], pages.get(1)[1]));

        // Two short trailing words used to bypass the 1-word orphan guard ([7] | [2]).
        String nine = "one two three four five six seven eight nine";
        List<int[]> ninePages = AutoSurfaceFit.pages(nine, (start, end) -> wordsIn(nine, start, end) <= 7);
        assertEquals(2, ninePages.size());
        assertEquals(5, wordsIn(nine, ninePages.get(0)[0], ninePages.get(0)[1]));
        assertEquals(4, wordsIn(nine, ninePages.get(1)[0], ninePages.get(1)[1]));
    }
    @Test public void pageBreakKeepsEarlierPageSlightlyFullerOnNearTie() {
        String text = "alpha beta gamma delta epsilon";
        List<int[]> pages = AutoSurfaceFit.pages(text, (start, end) -> wordsIn(text, start, end) <= 3);
        assertEquals(2, pages.size());
        assertEquals(3, wordsIn(text, pages.get(0)[0], pages.get(0)[1]));
        assertEquals(2, wordsIn(text, pages.get(1)[0], pages.get(1)[1]));
    }
    @Test public void pageBreakBalancesThreePagesAndPrefersClausePunctuation() {
        String threePage = "I don't know why I keep waiting for you to call me back tonight";
        List<int[]> pages = AutoSurfaceFit.pages(threePage, (start, end) -> wordsIn(threePage, start, end) <= 6);
        assertEquals(3, pages.size());
        int shortest = Integer.MAX_VALUE, longest = 0;
        for (int[] page : pages) {
            int len = threePage.substring(page[0], page[1]).trim().length();
            shortest = Math.min(shortest, len);
            longest = Math.max(longest, len);
        }
        // Greedy would cut 23 | 26 | 12 (ratio 0.46); balanced splits 23 | 18 | 20 (ratio 0.78).
        assertTrue("expected visually balanced 3-page lengths, got min=" + shortest + " max=" + longest,
                shortest / (float) longest >= 0.75f);

        String clause = "Don't stop believing, hold on to that feeling!";
        List<int[]> clausePages = AutoSurfaceFit.pages(clause, (start, end) -> end - start <= 32);
        assertEquals(2, clausePages.size());
        assertEquals("Don't stop believing,", clause.substring(clausePages.get(0)[0], clausePages.get(0)[1]).trim());
        assertEquals("hold on to that feeling!", clause.substring(clausePages.get(1)[0], clausePages.get(1)[1]).trim());
    }
    @Test public void pageBreakPrefersNaturalPunctuationAndDelimiterSeamsWhenSuitable() {
        // 41% / 59% comma seam beats exact 50/50 cut after "I'll".
        String comma = "When the lights go down, I'll still be waiting here for you";
        List<int[]> commaPages = AutoSurfaceFit.pages(comma, (start, end) -> end - start <= 38);
        assertEquals(2, commaPages.size());
        assertEquals("When the lights go down,", comma.substring(commaPages.get(0)[0], commaPages.get(0)[1]).trim());
        assertEquals("I'll still be waiting here for you", comma.substring(commaPages.get(1)[0], commaPages.get(1)[1]).trim());

        // Strong punctuation (! at 33% / 67%) keeps the exclamation intact.
        String exclaim = "I love you! Never gonna let you go";
        List<int[]> exclaimPages = AutoSurfaceFit.pages(exclaim, (start, end) -> end - start <= 24);
        assertEquals(2, exclaimPages.size());
        assertEquals("I love you!", exclaim.substring(exclaimPages.get(0)[0], exclaimPages.get(0)[1]).trim());
        assertEquals("Never gonna let you go", exclaim.substring(exclaimPages.get(1)[0], exclaimPages.get(1)[1]).trim());

        // Opening parenthesis stays with its parenthetical ad-lib on page 2.
        String paren = "Hold on to me (don't let me go)";
        List<int[]> parenPages = AutoSurfaceFit.pages(paren, (start, end) -> end - start <= 20);
        assertEquals(2, parenPages.size());
        assertEquals("Hold on to me", paren.substring(parenPages.get(0)[0], parenPages.get(0)[1]).trim());
        assertEquals("(don't let me go)", paren.substring(parenPages.get(1)[0], parenPages.get(1)[1]).trim());

        // CJK comma seam beats raw midpoint.
        String zhComma = "今天天气真不错，我们一起去散步吧";
        List<int[]> zhPages = AutoSurfaceFit.pages(zhComma, (start, end) -> end - start <= 12);
        assertEquals(2, zhPages.size());
        assertEquals("今天天气真不错，", zhComma.substring(zhPages.get(0)[0], zhPages.get(0)[1]));
        assertEquals("我们一起去散步吧", zhComma.substring(zhPages.get(1)[0], zhPages.get(1)[1]));

        // Early lopsided comma ("Yeah,") is NOT suitable (would create a 13% runt); balance instead.
        String lopsided = "Yeah, I've been waiting for you all night long";
        List<int[]> lopsidedPages = AutoSurfaceFit.pages(lopsided, (start, end) -> end - start <= 42);
        assertEquals(2, lopsidedPages.size());
        assertNotEquals("Yeah,", lopsided.substring(lopsidedPages.get(0)[0], lopsidedPages.get(0)[1]).trim());
        assertTrue(lopsided.substring(lopsidedPages.get(0)[0], lopsidedPages.get(0)[1]).trim().length() >= 18);

        // Title abbreviation ("Mr.") is not a sentence seam.
        String abbrev = "Mr. Brightside is playing on the radio";
        List<int[]> abbrevPages = AutoSurfaceFit.pages(abbrev, (start, end) -> end - start <= 35);
        assertEquals(2, abbrevPages.size());
        assertNotEquals("Mr.", abbrev.substring(abbrevPages.get(0)[0], abbrevPages.get(0)[1]).trim());
    }
    @Test public void pageBreakBalancesCjkKoreanMixedAndUnavoidableOneWordLines() {
        // Mixed Latin + CJK balances at the space rather than stranding "世界" alone.
        String mixed = "hello world 世界";
        List<int[]> mixedPages = AutoSurfaceFit.pages(mixed, (start, end) -> end - start <= 12);
        assertEquals(2, mixedPages.size());
        assertEquals("hello", mixed.substring(mixedPages.get(0)[0], mixedPages.get(0)[1]).trim());
        assertEquals("world 世界", mixed.substring(mixedPages.get(1)[0], mixedPages.get(1)[1]).trim());

        // Korean is space-separated: never split inside a Hangul word when word boundaries fit.
        String korean = "사랑해요 너를 정말로 많이 보고싶어";
        List<int[]> koPages = AutoSurfaceFit.pages(korean, (start, end) -> end - start <= 14);
        assertEquals(2, koPages.size());
        String koFirst = korean.substring(koPages.get(0)[0], koPages.get(0)[1]).trim();
        String koSecond = korean.substring(koPages.get(1)[0], koPages.get(1)[1]).trim();
        assertEquals("사랑해요 너를 정말로", koFirst);
        assertEquals("많이 보고싶어", koSecond);

        // Unspaced Chinese balances evenly instead of cutting [12] | [3].
        String chinese = "今天天气真不错我们一起去散步吧";
        List<int[]> zhPages = AutoSurfaceFit.pages(chinese, (start, end) -> end - start <= 12);
        assertEquals(2, zhPages.size());
        int firstLen = zhPages.get(0)[1] - zhPages.get(0)[0];
        int secondLen = zhPages.get(1)[1] - zhPages.get(1)[0];
        assertTrue("expected balanced Chinese split, got " + firstLen + " | " + secondLen,
                Math.abs(firstLen - secondLen) <= 1);

        // Unavoidable 1-word pages still succeed.
        String pair = "alpha beta";
        List<int[]> pairPages = AutoSurfaceFit.pages(pair, (start, end) -> wordsIn(pair, start, end) <= 1);
        assertEquals(2, pairPages.size());
        assertEquals(1, wordsIn(pair, pairPages.get(0)[0], pairPages.get(0)[1]));
    }
    @Test public void pageBreakHonorsCustomProportionalExtentAndNonUniformFits() {
        // "iii iii iii WWW WWW": by char count the midpoint is after word 3, but with real
        // proportional widths (W = 3x i) the balanced midpoint moves right to keep widths even.
        String text = "iii iii iii WWW WWW";
        AutoSurfaceFit.PageExtent proportional = (start, end) -> {
            int w = 0;
            String s = text.substring(start, end).trim();
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                w += c == 'W' ? 30 : c == ' ' ? 6 : 8;
            }
            return w;
        };
        List<int[]> pages = AutoSurfaceFit.pages(text, null,
                (start, end) -> proportional.measure(start, end) <= 220, proportional);
        assertEquals(2, pages.size());
        assertEquals("iii iii iii WWW", text.substring(pages.get(0)[0], pages.get(0)[1]).trim());
        assertEquals("WWW", text.substring(pages.get(1)[0], pages.get(1)[1]).trim());
    }
    @Test public void bridgeRejectsOverlappingOutOfRangeAndSurrogateSplitGroups() {
        AutoSurfaceFit.validateGroups("🎵繋いだ", new int[]{0, 2, 2, 5});
        for (int[] invalid : new int[][]{{0}, {0, 3, 2, 5}, {0, 6}, {0, 1}, {-1, 2}}) {
            try { AutoSurfaceFit.validateGroups("🎵繋いだ", invalid); fail("accepted invalid groups"); }
            catch (IllegalArgumentException expected) { }
        }
    }
    @Test public void seekChoosesPageFromCurrentPositionNotPreviousPage() {
        AppliedLine line = new AppliedLine(); line.text = "🎵 hello world";
        SyllableSegment first = word(0, 1, 100, 200), second = word(2, 7, 200, 400);
        line.words.add(first); line.words.add(second);
        List<int[]> pages = AutoSurfaceFit.pages(line.text, (start, end) -> end - start <= 5);
        int forward = AutoSurfaceFit.pageAt(pages, AutoLyricsView.sourceOffset(line, 300));
        int backward = AutoSurfaceFit.pageAt(pages, AutoLyricsView.sourceOffset(line, 120));
        assertTrue(forward > backward);
        assertEquals(0, backward);
        assertEquals(5, AutoLyricsView.sourceOffset(line, 300));
    }
    @Test public void slicedWordKeepsTimingAndUsesCodePointOffsets() {
        AppliedLine line = new AppliedLine(); line.text = "🎵 hello";
        line.words.add(word(2, 7, 1200, 1800));
        AppliedLine sliced = AutoLyricsView.slice(line, 3, line.text.length());
        assertEquals("hello", sliced.text); assertEquals(1, sliced.words.size());
        SyllableSegment copied = sliced.words.get(0);
        assertEquals(1200, copied.startMs); assertEquals(1800, copied.endMs);
        assertEquals(0, copied.canonicalStartCp); assertEquals(5, copied.canonicalEndCp);
        assertEquals(2, line.words.get(0).canonicalStartCp);
    }
    @Test public void oversizedTimedTokenVisitsEveryPageAndRetainsAuthoredTiming() {
        AppliedLine line = new AppliedLine(); line.text = "abcdefgh";
        line.words.add(word(0, 8, 100, 900));
        List<int[]> pages = AutoSurfaceFit.pages(line.text, (start, end) -> end - start <= 2);
        assertEquals(4, pages.size());
        for (int i = 0; i < pages.size(); i++) {
            assertEquals(i, AutoSurfaceFit.pageAt(pages, AutoLyricsView.sourceOffset(line, 150 + i * 200)));
            AppliedLine part = AutoLyricsView.slice(line, pages.get(i)[0], pages.get(i)[1]);
            assertEquals(1, part.words.size());
            assertEquals(100, part.words.get(0).startMs); assertEquals(900, part.words.get(0).endMs);
            assertEquals(0, part.words.get(0).canonicalStartCp); assertEquals(2, part.words.get(0).canonicalEndCp);
            assertEquals(part.text, part.words.get(0).text);
        }
        assertEquals(0, AutoLyricsView.sourceOffset(new AppliedLine(), 100));
    }
    @Test public void timingCorrectionChangesContentSignature() {
        AppliedLine line = new AppliedLine(); line.text = "same"; line.words.add(word(0, 4, 100, 900));
        String before = AutoLyricsView.contentSignature(line);
        line.words.get(0).endMs = 1000;
        assertNotEquals(before, AutoLyricsView.contentSignature(line));
        before = AutoLyricsView.contentSignature(line); line.endMs = 2000;
        assertNotEquals(before, AutoLyricsView.contentSignature(line));
        before = AutoLyricsView.contentSignature(line); line.syntheticWords = true;
        assertNotEquals(before, AutoLyricsView.contentSignature(line));
    }
    @Test public void projectedPresetSuppressesMotionWithoutChangingOtherSurfaces() throws Exception {
        java.lang.reflect.Constructor<?> constructor = java.util.Arrays.stream(
                com.eza.spicyex.lyrics.render.LyricsRenderConfig.class.getDeclaredConstructors())
                .max(java.util.Comparator.comparingInt(java.lang.reflect.Constructor::getParameterCount)).get();
        constructor.setAccessible(true);
        Class<?>[] types = constructor.getParameterTypes(); Object[] values = new Object[types.length];
        for (int i = 0; i < types.length; i++) {
            if (types[i] == boolean.class) values[i] = true;
            else if (types[i] == int.class) values[i] = 0;
            else if (types[i] == float.class) values[i] = 1f;
            else if (types[i] == com.eza.spicyex.lyrics.render.LyricsMotionConfig.class) {
                values[i] = com.eza.spicyex.lyrics.render.LyricsMotionConfig.read(null);
            }
            else if (types[i] == com.eza.spicyex.lyrics.ai.TranslationConfig.class) {
                values[i] = com.eza.spicyex.lyrics.ai.TranslationConfig.read(null);
            }
            else if (types[i] == com.eza.spicyex.lyrics.render.LyricsInk.class) {
                values[i] = null;
            }
            else if (types[i].isEnum()) values[i] = enumValue(types[i]);
            else values[i] = "Word lift";
        }
        com.eza.spicyex.lyrics.render.LyricsRenderConfig original =
                (com.eza.spicyex.lyrics.render.LyricsRenderConfig) constructor.newInstance(values);
        com.eza.spicyex.lyrics.render.LyricsRenderConfig auto = original.forAndroidAuto();
        assertNull(original.ink);
        assertEquals(com.eza.spicyex.lyrics.render.LyricsInk.DARK, auto.ink);
        assertEquals(com.eza.spicyex.lyrics.render.LyricsInk.LIGHT,
                auto.withInk(com.eza.spicyex.lyrics.render.LyricsInk.LIGHT).ink);
        assertFalse(auto.wordBounceEnabled); assertFalse(auto.appleLift); assertFalse(auto.appleStyle);
        assertFalse(auto.glowBlurEnabled); assertFalse(auto.lineBlurEnabled);
        assertTrue(auto.lineGradientEnabled); assertFalse(auto.lineSyncFillTopDown());
        assertTrue(auto.lineSyncFillSentence());
        assertTrue(original.wordBounceEnabled); assertTrue(original.forLiveCard().wordBounceEnabled);
    }
    /** The value a stored-label enum reads as: the lift curve the fixture names, else its default. */
    private static Object enumValue(Class<?> type) {
        Object[] constants = type.getEnumConstants();
        for (Object constant : constants) {
            if (constant instanceof com.eza.spicyex.settings.values.StoredValue
                    && "Word lift".equals(((com.eza.spicyex.settings.values.StoredValue) constant)
                            .storedLabel())) {
                return constant;
            }
        }
        for (Object constant : constants) {
            if (constant instanceof com.eza.spicyex.settings.values.StoredValue
                    && ((com.eza.spicyex.settings.values.StoredValue) constant).isDefault()) {
                return constant;
            }
        }
        return constants[0];
    }

    private static int wordsIn(String text, int start, int end) {
        String page = text.substring(start, end).trim();
        return page.isEmpty() ? 0 : page.split("\\s+").length;
    }

    private static SyllableSegment word(int start, int end, long from, long to) {
        SyllableSegment word = new SyllableSegment(); word.canonicalStartCp = start; word.canonicalEndCp = end;
        word.startMs = from; word.endMs = to; return word;
    }
}
