package com.eza.spicyex.auto;

import android.os.Bundle;
import com.eza.spicyex.Settings;
import com.eza.spicyex.hooks.AutoPrototypePublisher;
import com.eza.spicyex.hooks.AutoPrototypePublisher.NextTransition;
import com.eza.spicyex.lyrics.AppliedLine;
import com.eza.spicyex.lyrics.BackgroundLine;
import com.eza.spicyex.lyrics.LyricsDocument;
import com.eza.spicyex.lyrics.LyricsLine;
import com.eza.spicyex.lyrics.render.LyricTimeline;
import com.eza.spicyex.lyrics.render.ResponseCreditOutro;
import org.junit.Test;
import static org.junit.Assert.*;

public class AutoPrefetchTransitionTest {
    @Test public void bgLineStartingBeforeNextLeadStillPrefetchesNextLeadWhenDuetUnchanged() {
        LyricsDocument doc = syncedDoc(
                lead("lead one", 1000, 5000),
                bg("echo", 2000, 3500),
                lead("lead two", 5000, 9000));
        int index = AutoLyricPresentation.rowAt(doc, 1500);
        int duet = AutoDuetLayout.concurrentRowAt(doc.appliedLines, index, 1500);
        assertEquals(0, index);
        assertEquals(1, duet);

        NextTransition next = AutoPrototypePublisher.findNextTransition(doc, 1500, index, duet);
        assertNotNull(next);
        assertEquals(5000L, next.atMs);
        assertEquals(2, next.rowIndex);
        assertEquals(-1, next.duetIndex);

        Bundle current = currentRowBundle(doc, index, duet, 1500);
        Bundle encoded = AutoPrototypeProvider.sanitizeRow(AutoPrototypePublisher.encodeNext(doc, next));
        Bundle selected = AutoLyricsView.selectNext(current, encoded);
        assertEquals(2, selected.getInt("lineIndex"));
        assertEquals("lead two", selected.getString("line"));
        assertFalse(selected.containsKey("duet"));
    }

    @Test public void secondBgLineUnderSameLeadPrefetchesDuetSwitchOnExactMillisecond() {
        LyricsDocument doc = syncedDoc(
                lead("long lead", 1000, 9000),
                bg("first echo", 1500, 3000),
                bg("second echo", 4500, 6500),
                lead("next lead", 9000, 12000));
        int index = AutoLyricPresentation.rowAt(doc, 2000);
        int duet = AutoDuetLayout.concurrentRowAt(doc.appliedLines, index, 2000);
        assertEquals(0, index);
        assertEquals(1, duet);

        NextTransition next = AutoPrototypePublisher.findNextTransition(doc, 2000, index, duet);
        assertNotNull(next);
        assertEquals(4500L, next.atMs);
        assertEquals(0, next.rowIndex);
        assertEquals(2, next.duetIndex);

        Bundle current = currentRowBundle(doc, index, duet, 2000);
        Bundle encoded = AutoPrototypeProvider.sanitizeRow(AutoPrototypePublisher.encodeNext(doc, next));
        Bundle selected = AutoLyricsView.selectNext(current, encoded);
        assertEquals(0, selected.getInt("lineIndex"));
        assertEquals("long lead", selected.getString("line"));
        Bundle switchedDuet = selected.getBundle("duet");
        assertNotNull(switchedDuet);
        assertEquals(2, switchedDuet.getInt("lineIndex"));
        assertEquals("second echo", switchedDuet.getString("line"));
    }

    @Test public void nestedCompanionEndingMidPrimaryLinePrefetchesEndTimestampTransition() {
        LyricsDocument doc = syncedDoc(
                lead("sustained lead", 1000, 8000),
                bg("outer harmony", 1500, 6000),
                bg("inner response", 2500, 4000),
                lead("next lead", 8000, 11000));
        int index = AutoLyricPresentation.rowAt(doc, 3000);
        int duet = AutoDuetLayout.concurrentRowAt(doc.appliedLines, index, 3000);
        assertEquals(0, index);
        assertEquals(2, duet);

        NextTransition next = AutoPrototypePublisher.findNextTransition(doc, 3000, index, duet);
        assertNotNull(next);
        assertEquals(4000L, next.atMs);
        assertEquals(0, next.rowIndex);
        assertEquals(1, next.duetIndex);

        Bundle current = currentRowBundle(doc, index, duet, 3000);
        Bundle encoded = AutoPrototypeProvider.sanitizeRow(AutoPrototypePublisher.encodeNext(doc, next));
        Bundle selected = AutoLyricsView.selectNext(current, encoded);
        assertEquals(0, selected.getInt("lineIndex"));
        Bundle remainingDuet = selected.getBundle("duet");
        assertNotNull(remainingDuet);
        assertEquals(1, remainingDuet.getInt("lineIndex"));
        assertEquals("outer harmony", remainingDuet.getString("line"));
    }

    @Test public void samePrimaryRowEndingDuetOmitsDuetBundleSoSelectNextClearsIt() {
        LyricsDocument doc = syncedDoc(
                lead("lead line", 1000, 8000),
                bg("echo", 2000, 4000));
        Bundle current = currentRowBundle(doc, 0, 1, 3000);
        assertNotNull(current.getBundle("duet"));

        Bundle encoded = AutoPrototypeProvider.sanitizeRow(
                AutoPrototypePublisher.encodeNext(doc, new NextTransition(4000L, 0, -1)));
        assertFalse(encoded.containsKey("duet"));
        Bundle selected = AutoLyricsView.selectNext(current, encoded);
        assertEquals(0, selected.getInt("lineIndex"));
        assertEquals("lead line", selected.getString("line"));
        assertFalse(selected.containsKey("duet"));
    }

    @Test public void bgLineBeforeInterludeAndShortGapBothPrefetchRealNextRow() {
        LyricsDocument interludeDoc = syncedDoc(
                lead("first", 1000, 2000),
                bg("echo", 1200, 1800),
                dots(2000, 7000),
                lead("second", 7000, 9000));
        NextTransition toDots = AutoPrototypePublisher.findNextTransition(interludeDoc, 1100, 0, 1);
        assertNotNull(toDots);
        assertEquals(2000L, toDots.atMs);
        assertEquals(2, toDots.rowIndex);
        assertEquals(-1, toDots.duetIndex);

        LyricsDocument shortGapDoc = syncedDoc(
                lead("first", 1000, 2000),
                dots(2000, 4000),
                lead("second", 4000, 6000));
        NextTransition acrossShortGap = AutoPrototypePublisher.findNextTransition(shortGapDoc, 1500, 0, -1);
        assertNotNull(acrossShortGap);
        assertEquals(4000L, acrossShortGap.atMs);
        assertEquals(2, acrossShortGap.rowIndex);
        assertEquals(-1, acrossShortGap.duetIndex);
    }

    @Test public void trailingBgLineAndSourceBackgroundLinesExtendLastVocalEndMs() {
        LyricsDocument applied = new LyricsDocument();
        applied.type = "Line";
        applied.durationMs = 25000;
        LyricsLine source = new LyricsLine();
        source.text = "final lead";
        source.startMs = 10000;
        source.endMs = 15000;
        BackgroundLine trailingBg = new BackgroundLine();
        trailingBg.text = "ooh fading out";
        trailingBg.startMs = 14000;
        trailingBg.endMs = 18500;
        source.backgroundLines.add(trailingBg);
        applied.lines.add(source);
        LyricTimeline.applySyncedRows(applied);

        assertEquals(18500L, AutoPrototypePublisher.lastVocalEndMs(applied));
        assertEquals(ResponseCreditOutro.lastVocalEndMs(applied), AutoPrototypePublisher.lastVocalEndMs(applied));

        // Standalone applied bgLine without sourceLine also extends lastVocalEndMs.
        LyricsDocument standalone = syncedDoc(
                lead("final lead", 10000, 15000),
                bg("trailing echo", 14500, 17200),
                dots(17200, 24000));
        assertEquals(17200L, AutoPrototypePublisher.lastVocalEndMs(standalone));

        // Blank bgLine and dot rows do not extend lastVocalEndMs; gap-extended lead keeps source endMs.
        LyricsDocument extendedLeadDoc = new LyricsDocument();
        extendedLeadDoc.type = "Line";
        AppliedLine gapExtended = lead("lead", 1000, 5000);
        LyricsLine srcLead = new LyricsLine();
        srcLead.text = "lead";
        srcLead.startMs = 1000;
        srcLead.endMs = 3000;
        gapExtended.sourceLine = srcLead;
        extendedLeadDoc.appliedLines.add(gapExtended);
        extendedLeadDoc.appliedLines.add(bg("   ", 2500, 9000));
        extendedLeadDoc.appliedLines.add(dots(5000, 15000));
        assertEquals(3000L, AutoPrototypePublisher.lastVocalEndMs(extendedLeadDoc));
    }

    @Test public void preferenceRevisionFilterMatchesOnlyAndroidAutoDisplaySettings() {
        assertTrue(AutoPrototypePublisher.isAutoDisplaySettingKey(Settings.AUTO_SECONDARY_TEXT.key));
        assertTrue(AutoPrototypePublisher.isAutoDisplaySettingKey(Settings.AUTO_DUET.key));

        assertFalse(AutoPrototypePublisher.isAutoDisplaySettingKey(Settings.AUTO_ENABLED.key));
        assertFalse(AutoPrototypePublisher.isAutoDisplaySettingKey(Settings.AUTO_RESUME_FOLLOW.key));
        assertFalse(AutoPrototypePublisher.isAutoDisplaySettingKey(Settings.AUTO_RESUME_FOLLOW_DELAY_SECONDS.key));
        assertFalse(AutoPrototypePublisher.isAutoDisplaySettingKey(Settings.AUTO_SKIP_INTRO_OUTRO.key));
        assertFalse(AutoPrototypePublisher.isAutoDisplaySettingKey("auto_resume_follow"));
        assertFalse(AutoPrototypePublisher.isAutoDisplaySettingKey("auto_resume_follow_delay_seconds"));
        assertFalse(AutoPrototypePublisher.isAutoDisplaySettingKey("auto_skip_intro_outro"));
        assertFalse(AutoPrototypePublisher.isAutoDisplaySettingKey(null));
    }

    private static LyricsDocument syncedDoc(AppliedLine... rows) {
        LyricsDocument doc = new LyricsDocument();
        doc.type = "Line";
        for (AppliedLine row : rows) doc.appliedLines.add(row);
        return doc;
    }

    private static AppliedLine lead(String text, long startMs, long endMs) {
        AppliedLine row = new AppliedLine();
        row.text = text;
        row.startMs = startMs;
        row.endMs = endMs;
        return row;
    }

    private static AppliedLine bg(String text, long startMs, long endMs) {
        AppliedLine row = lead(text, startMs, endMs);
        row.bgLine = true;
        return row;
    }

    private static AppliedLine dots(long startMs, long endMs) {
        AppliedLine row = new AppliedLine();
        row.dotLine = true;
        row.text = "• • •";
        row.startMs = startMs;
        row.endMs = endMs;
        return row;
    }

    private static Bundle currentRowBundle(LyricsDocument doc, int index, int duet, long pos) {
        Bundle b = new Bundle();
        b.putString("trackUri", "spotify:track:prefetch");
        b.putInt("generation", 3);
        b.putBoolean("documentResolved", true);
        b.putString(Settings.AUTO_SECONDARY_TEXT.key, "Both");
        b.putBoolean(Settings.AUTO_DUET.key, true);
        AppliedLine line = doc.appliedLines.get(index);
        b.putInt("lineIndex", index);
        b.putString("line", line.text);
        b.putLong("lineStartMs", line.startMs);
        b.putLong("lineEndMs", line.endMs);
        b.putString("presentation", AutoLyricPresentation.mode(doc, index));
        b.putBoolean("vocalActive", AutoLyricPresentation.vocalActiveAt(doc, pos));
        if (duet >= 0) {
            AppliedLine companion = doc.appliedLines.get(duet);
            Bundle duetBundle = new Bundle();
            duetBundle.putInt("lineIndex", duet);
            duetBundle.putString("line", companion.text);
            duetBundle.putLong("lineStartMs", companion.startMs);
            duetBundle.putLong("lineEndMs", companion.endMs);
            duetBundle.putString("presentation", AutoLyricPresentation.mode(doc, duet));
            b.putBundle("duet", duetBundle);
        }
        return b;
    }
}
