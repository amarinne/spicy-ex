package com.eza.spicyex.lyrics.render;

import com.eza.spicyex.lyrics.reading.JapaneseReading;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.Collections;
import com.eza.spicyex.lyrics.language.ReadingPlanFactory;

import org.junit.Test;
import com.eza.spicyex.lyrics.AppliedLine;
import com.eza.spicyex.lyrics.LyricsLine;

public class LyricsSecondaryRowUpdaterTest {
    @Test
    public void refreshDecisionCopiesJapaneseReadingAndRemountsWhenFuriganaAppears() {
        AppliedLine row = row("今年");
        JapaneseReading reading = reading(row.text, "ことし");
        row.sourceLine.japaneseReading = reading;

        LyricsSecondaryRowUpdater.RefreshDecision decision = LyricsSecondaryRowUpdater.decideRefresh(
                row, "", "", true, false, "furigana_only", true);

        assertTrue(decision.japaneseReadingChanged);
        assertTrue(decision.remountForFurigana);

        row.japaneseReading = row.sourceLine.japaneseReading;
        assertSame(reading, row.japaneseReading);
    }

    @Test
    public void refreshDecisionDoesNotRemountUnmountedRowWhenFuriganaAppears() {
        AppliedLine row = row("今年");
        row.sourceLine.japaneseReading = reading(row.text, "ことし");

        LyricsSecondaryRowUpdater.RefreshDecision decision = LyricsSecondaryRowUpdater.decideRefresh(
                row, "", "", true, false, "furigana_only", false);

        assertTrue(decision.japaneseReadingChanged);
        assertFalse(decision.remountForFurigana);
    }

    @Test
    public void readingPlanAppearanceRemountsMountedRow() {
        AppliedLine row = row("사랑");
        row.sourceLine.readingRenderPlan = ReadingPlanFactory.lineFallback(row.sourceLine, "sarang", "remoteFallback");
        LyricsSecondaryRowUpdater.RefreshDecision decision = LyricsSecondaryRowUpdater.decideRefresh(
                row, "", "", true, false, "off", true);
        assertTrue(decision.readingPlanChanged);
        assertTrue(decision.remountForReadingPlan);
    }

    private static AppliedLine row(String text) {
        AppliedLine row = new AppliedLine();
        row.text = text;
        row.romanizedText = "";
        row.translatedText = "";
        row.sourceLine = new LyricsLine();
        row.sourceLine.text = text;
        return row;
    }

    private static JapaneseReading reading(String text, String ruby) {
        return new JapaneseReading(
                text,
                "kotoshi",
                Collections.singletonList(new JapaneseReading.FuriganaSegment(0, text.length(), ruby)));
    }
}
