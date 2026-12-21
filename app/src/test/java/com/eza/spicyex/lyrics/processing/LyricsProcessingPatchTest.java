package com.eza.spicyex.lyrics.processing;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import com.eza.spicyex.lyrics.LyricsDocument;
import com.eza.spicyex.lyrics.LyricsLine;
import com.eza.spicyex.lyrics.SyllableSegment;
import com.eza.spicyex.lyrics.language.ReadingPlanFactory;
import com.eza.spicyex.lyrics.reading.JapaneseReading;
import java.util.Collections;

public class LyricsProcessingPatchTest {

    @Test
    public void applyToUpdatesDocumentFlagsAndLineFields() {
        LyricsDocument doc = document(line("original", "old romanized", "old translated"));
        doc.romanizationPending = true;
        doc.translationPending = true;
        doc.processingPending = true;

        LyricsProcessingPatch patch = new LyricsProcessingPatch()
                .setSoundFlags(false, true)
                .setMeaningFlags(false, true);
        patch.changed = 2;

        LyricsProcessingPatch.LinePatch linePatch = new LyricsProcessingPatch.LinePatch(0);
        linePatch.setRomanizedText("new romanized");
        linePatch.setTranslatedText("new translated");
        patch.addLinePatch(linePatch);

        patch.applyTo(doc);

        assertFalse(doc.romanizationPending);
        assertFalse(doc.translationPending);
        assertFalse(doc.processingPending);
        assertTrue(doc.includesRomanization);
        assertTrue(doc.includesTranslation);
        assertEquals(2, patch.changed);
        assertEquals("new romanized", doc.lines.get(0).romanizedText);
        assertEquals("new translated", doc.lines.get(0).translatedText);
    }

    @Test
    public void fromLineMovesRomanizationIntoPlan() {
        LyricsLine source = line("kana", "romaji", "translated");
        source.chineseMode = "pinyin";
        source.syllables.add(segment("ka", "ka"));
        source.syllables.add(segment("na", "na"));
        LyricsDocument doc = document(line("kana", "", ""));
        doc.lines.get(0).syllables.add(segment("ka", ""));
        doc.lines.get(0).syllables.add(segment("na", ""));

        LyricsProcessingPatch patch = new LyricsProcessingPatch();
        patch.addLinePatch(LyricsProcessingPatch.soundLine(0, source));
        LyricsProcessingPatch.LinePatch meaning = new LyricsProcessingPatch.LinePatch(0);
        meaning.setTranslatedText(source.translatedText);
        patch.addLinePatch(meaning);
        patch.applyTo(doc);

        LyricsLine target = doc.lines.get(0);
        assertEquals("", target.romanizedText);
        assertEquals("romaji", target.readingRenderPlan.joinedDisplayText);
        assertEquals("translated", target.translatedText);
        assertEquals("pinyin", target.chineseMode);
        assertEquals("", target.syllables.get(0).romanizedText);
        assertEquals("", target.syllables.get(1).romanizedText);
    }

    @Test
    public void outOfRangeLinePatchIsNoOp() {
        LyricsDocument doc = document(line("a", "old", ""));
        LyricsProcessingPatch patch = new LyricsProcessingPatch();
        LyricsProcessingPatch.LinePatch linePatch = new LyricsProcessingPatch.LinePatch(9);
        linePatch.setRomanizedText("new");
        patch.addLinePatch(linePatch);

        patch.applyTo(doc);

        assertEquals("old", doc.lines.get(0).romanizedText);
    }

    @Test
    public void soundLineClearsExistingRenderPlanWhenClearedAndMarksLocalLineFallbackAsLocal() {
        LyricsLine existing = line("안녕하세요", "", "");
        existing.readingRenderPlan = ReadingPlanFactory.lineFallback(existing, "annyeonghaseyo", "local");
        existing.japaneseReading = new JapaneseReading("안녕하세요", "annyeonghaseyo", Collections.emptyList());
        LyricsDocument doc = document(existing);

        LyricsLine cleared = line("안녕하세요", "", "");
        cleared.readingRenderPlan = null;
        cleared.japaneseReading = null;
        LyricsProcessingPatch clearPatch = new LyricsProcessingPatch();
        clearPatch.addLinePatch(LyricsProcessingPatch.soundLine(0, cleared));
        clearPatch.applyTo(doc);

        assertNull("cleared soundLine must clear stale readingRenderPlan",
                doc.lines.get(0).readingRenderPlan);
        assertNull("cleared soundLine must clear stale japaneseReading",
                doc.lines.get(0).japaneseReading);
        assertEquals("", doc.lines.get(0).romanizedText);

        LyricsLine localLine = line("привет", "privet", "");
        LyricsProcessingPatch localPatch = new LyricsProcessingPatch();
        localPatch.addLinePatch(LyricsProcessingPatch.soundLine(0, localLine));
        localPatch.applyTo(doc);

        assertNotNull(doc.lines.get(0).readingRenderPlan);
        assertEquals("local fallback plan must carry local-line-fallback provenance, not line-fallback",
                "local-line-fallback",
                doc.lines.get(0).readingRenderPlan.readingUnits.get(0).logicalGroupId);
    }

    private static LyricsDocument document(LyricsLine... lines) {
        LyricsDocument doc = new LyricsDocument();
        for (LyricsLine line : lines) doc.lines.add(line);
        return doc;
    }

    private static LyricsLine line(String text, String romanized, String translated) {
        LyricsLine line = new LyricsLine();
        line.text = text;
        line.romanizedText = romanized;
        line.translatedText = translated;
        return line;
    }

    private static SyllableSegment segment(String text, String romanized) {
        SyllableSegment segment = new SyllableSegment();
        segment.text = text;
        segment.romanizedText = romanized;
        return segment;
    }
}
