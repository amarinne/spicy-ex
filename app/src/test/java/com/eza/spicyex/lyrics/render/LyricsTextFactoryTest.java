package com.eza.spicyex.lyrics.render;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class LyricsTextFactoryTest {
    @Test
    public void indicFontFallbackPredicateDetectsIndicScripts() {
        assertTrue(LyricsTextFactory.shouldUseSystemFallbackForText("तुम ही हो"));
        assertTrue(LyricsTextFactory.shouldUseSystemFallbackForText("ਸਾਡਾ ਪਿਆਰ"));
        assertTrue(LyricsTextFactory.shouldUseSystemFallbackForText("ভালোবাসਾ"));
        assertFalse(LyricsTextFactory.shouldUseSystemFallbackForText("hello world"));
    }

    @Test
    public void mixedJapaneseFontFallbackTargetsOnlyCjkRuns() {
        java.util.List<int[]> ranges = LyricsTextFactory.cjkFontRanges("また今日 Hit my phone up");
        assertEquals(1, ranges.size());
        assertEquals(0, ranges.get(0)[0]);
        assertEquals(4, ranges.get(0)[1]);
    }

    @Test
    public void numericPersonUnitSharesOneCjkFontRun() {
        // 1人 must fold the ASCII digit into the CJK run so the ruby span [0,2] is drawn once.
        java.util.List<int[]> ranges = LyricsTextFactory.cjkFontRanges("1人で立ってるバス停");
        assertEquals(1, ranges.size());
        assertEquals(0, ranges.get(0)[0]);
        assertEquals(10, ranges.get(0)[1]);
    }

    @Test
    public void standaloneDigitsKeepLatinFont() {
        // "3年前" folds the digit (adjacent to CJK), but a lone Arabic numeral does not.
        assertEquals(1, LyricsTextFactory.cjkFontRanges("3年前").size());
        java.util.List<int[]> ranges = LyricsTextFactory.cjkFontRanges("track 2024 ready");
        assertTrue(ranges.isEmpty());
    }

    @Test
    public void supplementaryHanSharesTheCjkFontRun() {
        String text = "男或女也不要再壓抑心\uD855\uDE83";
        java.util.List<int[]> ranges = LyricsTextFactory.cjkFontRanges(text);
        assertEquals(1, ranges.size());
        assertEquals(0, ranges.get(0)[0]);
        assertEquals(text.length(), ranges.get(0)[1]);
    }

    @Test
    public void cjkAdjacentAndFullwidthPunctuationShareCjkFontRun() {
        // ASCII ? and fullwidth ？ on Japanese lines must not fall back to bold Latin SpotifyMix.
        String asciiQ = "私はどう映る?";
        java.util.List<int[]> asciiRanges = LyricsTextFactory.cjkFontRanges(asciiQ);
        assertEquals(1, asciiRanges.size());
        assertEquals(0, asciiRanges.get(0)[0]);
        assertEquals(asciiQ.length(), asciiRanges.get(0)[1]);

        String fullwidthQ = "私はどう映る？";
        java.util.List<int[]> fullwidthRanges = LyricsTextFactory.cjkFontRanges(fullwidthQ);
        assertEquals(1, fullwidthRanges.size());
        assertEquals(0, fullwidthRanges.get(0)[0]);
        assertEquals(fullwidthQ.length(), fullwidthRanges.get(0)[1]);

        String wrapped = "(私はどう映る?!)";
        java.util.List<int[]> wrappedRanges = LyricsTextFactory.cjkFontRanges(wrapped);
        assertEquals(1, wrappedRanges.size());
        assertEquals(0, wrappedRanges.get(0)[0]);
        assertEquals(wrapped.length(), wrappedRanges.get(0)[1]);

        // Pure Latin question stays on the configured Latin font.
        assertTrue(LyricsTextFactory.cjkFontRanges("Do you miss me anymore?").isEmpty());
    }

    @Test
    public void standalonePunctuationTokenFollowsCjkLineContext() {
        String jpLine = "私はどう映る?";
        assertTrue(LyricsTextFactory.isCjkPunctuationContext(jpLine, "?", 6));
        java.util.List<int[]> jpTokenRanges = LyricsTextFactory.cjkFontRanges("?", true);
        assertEquals(1, jpTokenRanges.size());
        assertEquals(0, jpTokenRanges.get(0)[0]);
        assertEquals(1, jpTokenRanges.get(0)[1]);

        // Mixed line where ? follows Latin text must keep the Latin font.
        String mixedLine = "また今日 Hit my phone up?";
        assertFalse(LyricsTextFactory.isCjkPunctuationContext(mixedLine, "?", mixedLine.length() - 1));
        assertTrue(LyricsTextFactory.cjkFontRanges("?", false).isEmpty());

        // Split ASCII digits directly adjacent to CJK ("花びらがゆっくりと2人" / "20人") share CJK font;
        // space-separated digits ("また今日 2024") keep the Latin font even per-character.
        assertTrue(LyricsTextFactory.isCjkPunctuationContext("花びらがゆっくりと2人", "2", 9));
        assertTrue(LyricsTextFactory.isCjkPunctuationContext("花びらがゆっくりと20人", "2", 9));
        assertTrue(LyricsTextFactory.isCjkPunctuationContext("花びらがゆっくりと20人", "0", 10));
        assertEquals(1, LyricsTextFactory.cjkFontRanges("2", true).size());
        assertFalse(LyricsTextFactory.isCjkPunctuationContext("また今日 2024", "2024", 5));
        assertFalse(LyricsTextFactory.isCjkPunctuationContext("また今日 2024", "2", 5));
        assertFalse(LyricsTextFactory.isCjkPunctuationContext("また今日 2024", "4", 8));
        assertTrue(LyricsTextFactory.cjkFontRanges("2", false).isEmpty());
    }
}
