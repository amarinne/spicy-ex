package com.eza.spicyex.lyrics.render;

import com.eza.spicyex.lyrics.reading.JapaneseReading;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class FuriganaTextSegmentTest {
    @Test
    public void wordLevelFuriganaKeepsCompoundReadingAtSegmentStart() {
        JapaneseReading.FuriganaSegment segment =
                new JapaneseReading.FuriganaSegment(0, 2, "ことし");
        assertTrue(FuriganaText.segmentStartsInWord(segment, 0, 1));
        assertFalse(FuriganaText.segmentStartsInWord(segment, 1, 2));
    }
}
