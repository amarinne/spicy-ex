package com.eza.spicyex.auto;

import com.eza.spicyex.lyrics.LyricsDocument;
import com.eza.spicyex.lyrics.SpicyOrgPolicy;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class AutoResponseCreditTest {
    @Test public void orgDocumentsProjectUntilTheirOriginalRetentionDeadline() {
        LyricsDocument org = new LyricsDocument();
        org.fetchSource = "spicy_org_cache";
        org.spicyOrgFetchedAtMs = 1000;
        assertTrue(AutoResponseCredit.documentAllowed(org, 1000 + SpicyOrgPolicy.RETENTION_MS - 1));
        assertFalse(AutoResponseCredit.documentAllowed(org, 1000 + SpicyOrgPolicy.RETENTION_MS));
        assertFalse(AutoResponseCredit.documentAllowed(org, 999));
        assertFalse(AutoResponseCredit.documentAllowed(null, 1000));
        org.fetchSource = "native";
        assertTrue(AutoResponseCredit.documentAllowed(org, Long.MAX_VALUE));
    }

    @Test public void projectedPacketKeepsTheAcquisitionClock() {
        assertTrue(AutoResponseCredit.packetAllowed(true, 1000, 1000 + SpicyOrgPolicy.RETENTION_MS - 1));
        assertFalse(AutoResponseCredit.packetAllowed(true, 1000, 1000 + SpicyOrgPolicy.RETENTION_MS));
        assertFalse(AutoResponseCredit.packetAllowed(true, 0, 1000));
        assertFalse(AutoResponseCredit.packetAllowed(true, 1001, 1000));
        assertTrue(AutoResponseCredit.packetAllowed(false, 0, 1000));
    }

    @Test public void creditReplacesOutroAtExactBoundaryAndSeekingBackRestoresLyrics() {
        assertFalse(AutoResponseCredit.outro(true, 8000, 8699, true));
        assertTrue(AutoResponseCredit.outro(true, 8000, 8700, true));
        assertFalse(AutoLyricPresentation.nativeArtwork(true, true, 1000, 8000, 8700, false, true));
        assertTrue(AutoLyricPresentation.nativeArtwork(true, true, 1000, 8000, 8700, false, false));
        assertFalse(AutoResponseCredit.outro(true, 8000, 2000, true));
        assertTrue(AutoLyricPresentation.nativeArtwork(true, true, 4000, 8000, 3000, false, true));
        assertFalse(AutoResponseCredit.outro(false, 8000, 8700, true));
        assertFalse(AutoResponseCredit.outro(true, 0, 8700, true));
        assertFalse(AutoResponseCredit.outro(true, 8000, 8700, false));
    }

    @Test public void creditWindowStaysBoundedWithoutExtendingPastItsVisibleEpisode() {
        assertFalse(AutoResponseCredit.outroWindow(true, 8000, 8699, true));
        assertTrue(AutoResponseCredit.outroWindow(true, 8000, 8700, true));
        assertTrue(AutoResponseCredit.outroWindow(true, 8000, 18699, true));
        assertFalse(AutoResponseCredit.outroWindow(true, 8000, 18700, true));
        assertFalse(AutoResponseCredit.outroWindow(true, 8000, 8700, false));
        assertFalse(AutoResponseCredit.outroWindow(false, 8000, 8700, true));
    }

    @Test public void creditSizingKeepsPreferredRangeAndReadableFloors() {
        assertEquals(20f, AutoResponseCredit.preferredSp(15f), 0.001f);
        assertEquals(21.28f, AutoResponseCredit.preferredSp(21.28f), 0.001f);
        assertEquals(24f, AutoResponseCredit.preferredSp(28f), 0.001f);
        assertEquals(14, AutoResponseCredit.minimumSp(AutoSurfaceFit.TARGET_PLAYER_META));
        assertEquals(16, AutoResponseCredit.minimumSp("player"));
        assertEquals(16, AutoResponseCredit.minimumSp("player-full"));
        assertEquals(16, AutoResponseCredit.minimumSp("weather"));
        assertEquals(14, AutoSurfaceFit.minimumSp(AutoSurfaceFit.TARGET_PLAYER_META, true));
        assertEquals(16, AutoSurfaceFit.minimumSp("player", true));
    }

    @Test public void creditPagesPreferNewlineBlocksAndKeepAttributionGrouped() {
        String credit = "Written by: Casey Luong, Elie Rizk, John Mayer\n"
                + "Lyrics from Spicy Lyrics\n"
                + "uploaded by spikerko, made by gc";
        // Budget fits up to 75 chars (enough for writers+provider, or provider+contributors, not all 3).
        List<int[]> pages = AutoResponseCredit.pages(credit, (start, end) -> end - start <= 75);
        assertEquals(2, pages.size());
        assertEquals("Written by: Casey Luong, Elie Rizk, John Mayer",
                credit.substring(pages.get(0)[0], pages.get(0)[1]));
        assertEquals("Lyrics from Spicy Lyrics\nuploaded by spikerko, made by gc",
                credit.substring(pages.get(1)[0], pages.get(1)[1]));
    }

    @Test public void longWriterListBreaksAtCommasAndBalancesFinalTwoPages() {
        String credit = "Written by: Writer One, Writer Two, Writer Three, Writer Four, "
                + "Writer Five, Writer Six, Writer Seven, Writer Eight";
        // Budget fits ~75 chars: greedy would leave 1 writer on page 2; balanced splits ~evenly at a comma.
        List<int[]> pages = AutoResponseCredit.pages(credit, (start, end) -> end - start <= 75);
        assertEquals(2, pages.size());
        String p0 = credit.substring(pages.get(0)[0], pages.get(0)[1]);
        String p1 = credit.substring(pages.get(1)[0], pages.get(1)[1]);
        assertTrue("first page should end cleanly at a comma: " + p0, p0.endsWith(","));
        assertFalse("second page should not start with whitespace: " + p1, Character.isWhitespace(p1.charAt(0)));
        assertTrue("first page should not split a writer name", p0.endsWith("Writer Four,") || p0.endsWith("Writer Three,"));
        assertTrue("second page should carry remaining writers", p1.endsWith("Writer Eight"));
    }

    @Test public void multiPageLongWritersAndAttributionCoverEveryCharacterWithoutLeadingNewlines() {
        String credit = "Written by: Alpha One, Beta Two, Gamma Three, Delta Four, Epsilon Five, "
                + "Zeta Six, Eta Seven, Theta Eight, Iota Nine, Kappa Ten\n"
                + "Lyrics from Spicy Lyrics\n"
                + "uploaded by spikerko, made by gc";
        List<int[]> pages = AutoResponseCredit.pages(credit, (start, end) -> end - start <= 60);
        assertTrue("expected multiple pages, got " + pages.size(), pages.size() >= 3);
        StringBuilder joined = new StringBuilder();
        for (int[] range : pages) {
            String slice = credit.substring(range[0], range[1]);
            assertFalse(slice.isEmpty());
            assertFalse(Character.isWhitespace(slice.charAt(0)));
            assertFalse(Character.isWhitespace(slice.charAt(slice.length() - 1)));
            assertTrue(slice.length() <= 60);
            if (joined.length() > 0) joined.append(' ');
            joined.append(slice);
        }
        assertTrue(joined.toString().contains("Written by: Alpha One"));
        assertTrue(joined.toString().contains("Kappa Ten"));
        assertTrue(joined.toString().contains("Lyrics from Spicy Lyrics"));
        assertTrue(joined.toString().contains("uploaded by spikerko, made by gc"));
    }

    @Test public void creditPagesFallbackToWordsThenGraphemesAndRejectImpossibleBox() {
        String spaced = "Written by: Uncommaed Writer Name Without Any Separators";
        List<int[]> wordPages = AutoResponseCredit.pages(spaced, (start, end) -> end - start <= 22);
        assertTrue(wordPages.size() >= 3);
        for (int[] range : wordPages) {
            assertTrue(range[1] - range[0] <= 22);
            assertFalse(Character.isWhitespace(spaced.charAt(range[0])));
        }

        String unbroken = "🎵🎵🎵🎵🎵🎵";
        List<int[]> graphemePages = AutoResponseCredit.pages(unbroken, (start, end) -> end - start <= 4);
        assertEquals(3, graphemePages.size());
        for (int[] range : graphemePages) {
            assertFalse(Character.isLowSurrogate(unbroken.charAt(range[0])));
            if (range[1] < unbroken.length()) assertFalse(Character.isLowSurrogate(unbroken.charAt(range[1])));
        }

        assertTrue(AutoResponseCredit.pages(spaced, (start, end) -> false).isEmpty());
        assertTrue(AutoResponseCredit.pages("   \n  ", (start, end) -> true).isEmpty());
        assertTrue(AutoResponseCredit.pages(null, (start, end) -> true).isEmpty());
    }

    @Test public void creditPageIndexPacesEvenlyAcrossOutroEpisode() {
        assertEquals(0, AutoResponseCredit.pageIndex(1, 9000, 10_000));
        assertEquals(0, AutoResponseCredit.pageIndex(2, 0, 10_000));
        assertEquals(0, AutoResponseCredit.pageIndex(2, 4999, 10_000));
        assertEquals(1, AutoResponseCredit.pageIndex(2, 5000, 10_000));
        assertEquals(1, AutoResponseCredit.pageIndex(2, 9999, 10_000));
        assertEquals(1, AutoResponseCredit.pageIndex(2, 20_000, 10_000));

        assertEquals(0, AutoResponseCredit.pageIndex(3, 3333, 10_000));
        assertEquals(1, AutoResponseCredit.pageIndex(3, 3334, 10_000));
        assertEquals(1, AutoResponseCredit.pageIndex(3, 6666, 10_000));
        assertEquals(2, AutoResponseCredit.pageIndex(3, 6667, 10_000));
        assertEquals(0, AutoResponseCredit.pageIndex(3, -500, 10_000));
    }
}
