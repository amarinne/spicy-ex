package com.eza.spicyex.lyrics.render;

import static org.junit.Assert.assertEquals;

import com.eza.spicyex.lyrics.AppliedLine;
import com.eza.spicyex.lyrics.BackgroundLine;
import com.eza.spicyex.lyrics.LyricsDocument;
import com.eza.spicyex.lyrics.LyricsLine;
import org.junit.Test;

/** A backing vocal shares its lead's source line but fills over its own window. */
public class BackgroundRowFillEndTest {
    @Test public void backingVocalFillsToItsOwnEndOnEitherSideOfTheLead() {
        assertEquals(17000L, backgroundFillEnd(13000, 17000));
        assertEquals(12000L, backgroundFillEnd(11000, 12000));
    }

    private static long backgroundFillEnd(long startMs, long endMs) {
        LyricsDocument doc = new LyricsDocument();
        doc.type = "Syllable";
        LyricsLine lead = new LyricsLine();
        lead.text = "lead"; lead.startMs = 10000; lead.endMs = 14000;
        BackgroundLine background = new BackgroundLine();
        background.text = "(ooh)"; background.startMs = startMs; background.endMs = endMs;
        lead.backgroundLines.add(background);
        doc.lines.add(lead);
        LyricTimeline.applySyncedRows(doc);
        for (AppliedLine row : doc.appliedLines) if (row.bgLine) return LyricTimeline.fillEndMs(row);
        throw new AssertionError("no background row");
    }
}
