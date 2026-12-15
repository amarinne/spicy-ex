package com.eza.spicyex.hooks;

import android.view.View;

import com.eza.spicyex.lyrics.CatalogSource.MatchMethod;
import com.eza.spicyex.lyrics.CatalogSource.ProviderStatus;
import com.eza.spicyex.lyrics.CatalogSource.SelectionMode;
import com.eza.spicyex.lyrics.CatalogSource.SourceId;
import com.eza.spicyex.lyrics.CatalogSource.TimingLevel;
import com.eza.spicyex.lyrics.catalog.CatalogCandidate;
import com.eza.spicyex.lyrics.catalog.CatalogPickerModel;
import com.eza.spicyex.lyrics.catalog.CatalogPickerModel.Row;
import com.eza.spicyex.lyrics.catalog.CatalogPickerModel.RowKind;
import com.eza.spicyex.lyrics.catalog.CatalogResolver;
import com.eza.spicyex.lyrics.catalog.CatalogSelection;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** Pins row alignment, localization fallback, and tap-state guards in {@link LyricsSourcePickerDialog}. */
public class LyricsSourcePickerDialogTest {
    private static int nextId;

    private static CatalogCandidate cand(SourceId source, TimingLevel timing) {
        String id = source.id + "|item|d" + (nextId++);
        return new CatalogCandidate(id, "track", source, "item", MatchMethod.STRONG_SEARCH, 0.9,
                0L, timing, true, true, true, false, false, false, true,
                "d", "{}", "[]", new byte[0], 1, 1, System.currentTimeMillis());
    }

    private static Row findKind(List<Row> rows, RowKind kind) {
        for (Row row : rows) {
            if (row.kind == kind) return row;
        }
        return null;
    }

    private static Row findSource(List<Row> rows, SourceId source) {
        for (Row row : rows) {
            if (row.kind == RowKind.SOURCE && source == row.sourceId) return row;
        }
        return null;
    }

    @Test
    public void emptySubtitlesCollapseForAutoAndDeleteButStayReservedForImport() {
        assertEquals(View.GONE, LyricsSourcePickerDialog.subtitleVisibility(RowKind.AUTO, ""));
        assertEquals(View.GONE, LyricsSourcePickerDialog.subtitleVisibility(RowKind.ACTION_DELETE_TRACK, ""));
        assertEquals(View.VISIBLE, LyricsSourcePickerDialog.subtitleVisibility(
                RowKind.ACTION_DELETE_TRACK, "All saved lyric sources for this song"));

        assertEquals(View.INVISIBLE, LyricsSourcePickerDialog.subtitleVisibility(RowKind.ACTION_IMPORT, ""));
        assertEquals(View.VISIBLE, LyricsSourcePickerDialog.subtitleVisibility(
                RowKind.ACTION_IMPORT, "Importing…"));
    }

    @Test
    public void deleteRowResolvesLocalizedFallbackUnlessArmed() {
        CatalogCandidate apple = cand(SourceId.APPLE, TimingLevel.SYLLABLE);
        List<Row> rows = CatalogPickerModel.build(Collections.singletonList(apple),
                Collections.<SourceId, ProviderStatus>emptyMap(), null,
                CatalogResolver.resolve(Collections.singletonList(apple), null));
        Row deleteRow = findKind(rows, RowKind.ACTION_DELETE_TRACK);
        assertNotNull(deleteRow);

        assertEquals("Clear saved lyrics",
                LyricsSourcePickerDialog.resolveRowTitle(deleteRow, false, null));
        Row armed = deleteRow.withTitle("Tap again to delete");
        assertEquals("Tap again to delete",
                LyricsSourcePickerDialog.resolveRowTitle(armed, true, null));
    }

    @Test
    public void selectedTitleKeepsCheckmarkPrefixAndCleanContentDescription() {
        assertEquals("✓ Auto", LyricsSourcePickerDialog.formatRowTitle("Auto", true));
        assertEquals("Auto", LyricsSourcePickerDialog.formatRowTitle("Auto", false));
        assertEquals("Auto, selected",
                LyricsSourcePickerDialog.formatContentDescription("Auto", "", true));
        assertEquals("Apple Music · Syllable, Available, selected",
                LyricsSourcePickerDialog.formatContentDescription("Apple Music · Syllable", "Available", true));
    }

    @Test
    public void autoModeNoOpsAutoTapButAllowsPinningTheAutoWinner() {
        CatalogCandidate apple = cand(SourceId.APPLE, TimingLevel.SYLLABLE);
        CatalogCandidate lrclib = cand(SourceId.LRCLIB, TimingLevel.LINE);
        List<CatalogCandidate> candidates = Arrays.asList(apple, lrclib);
        List<Row> rows = CatalogPickerModel.build(candidates,
                Collections.<SourceId, ProviderStatus>emptyMap(), null,
                CatalogResolver.resolve(candidates, null));

        boolean autoActive = LyricsSourcePickerDialog.isAutoActive(rows);
        assertTrue(autoActive);
        Row autoRow = findKind(rows, RowKind.AUTO);
        Row winnerRow = findSource(rows, SourceId.APPLE);
        Row otherRow = findSource(rows, SourceId.LRCLIB);
        assertNotNull(autoRow);
        assertNotNull(winnerRow);
        assertNotNull(otherRow);
        assertTrue(winnerRow.selected);

        assertTrue(LyricsSourcePickerDialog.isAlreadyActiveSelection(autoRow, autoActive));
        assertFalse("tapping the Auto winner must stay allowed so users can pin it",
                LyricsSourcePickerDialog.isAlreadyActiveSelection(winnerRow, autoActive));
        assertFalse(LyricsSourcePickerDialog.isAlreadyActiveSelection(otherRow, autoActive));
    }

    @Test
    public void manualPinNoOpsPinnedSourceTapButAllowsSwitchingToAutoOrAnotherSource() {
        CatalogCandidate apple = cand(SourceId.APPLE, TimingLevel.SYLLABLE);
        CatalogCandidate lrclib = cand(SourceId.LRCLIB, TimingLevel.LINE);
        List<CatalogCandidate> candidates = Arrays.asList(apple, lrclib);
        CatalogSelection manual = new CatalogSelection("track", SelectionMode.MANUAL,
                lrclib.candidateId, SourceId.LRCLIB, "item", "d");
        List<Row> rows = CatalogPickerModel.build(candidates,
                Collections.<SourceId, ProviderStatus>emptyMap(), manual,
                CatalogResolver.resolve(candidates, null));

        boolean autoActive = LyricsSourcePickerDialog.isAutoActive(rows);
        assertFalse(autoActive);
        Row autoRow = findKind(rows, RowKind.AUTO);
        Row pinnedRow = findSource(rows, SourceId.LRCLIB);
        Row otherRow = findSource(rows, SourceId.APPLE);
        assertNotNull(autoRow);
        assertNotNull(pinnedRow);
        assertNotNull(otherRow);
        assertTrue(pinnedRow.selected);

        assertFalse(LyricsSourcePickerDialog.isAlreadyActiveSelection(autoRow, autoActive));
        assertTrue(LyricsSourcePickerDialog.isAlreadyActiveSelection(pinnedRow, autoActive));
        assertFalse(LyricsSourcePickerDialog.isAlreadyActiveSelection(otherRow, autoActive));
    }

    @Test
    public void unstoredSpicyOrgWithoutKeyDisablesAndDimsRow() {
        CatalogCandidate apple = cand(SourceId.APPLE, TimingLevel.SYLLABLE);
        List<Row> rows = CatalogPickerModel.build(Collections.singletonList(apple),
                Collections.<SourceId, ProviderStatus>emptyMap(), null,
                CatalogResolver.resolve(Collections.singletonList(apple), null));

        Row spicyOrg = findSource(rows, SourceId.SPICY_ORG);
        Row lrclib = findSource(rows, SourceId.LRCLIB);
        assertNotNull(spicyOrg);
        assertNotNull(lrclib);
        assertFalse(spicyOrg.stored);

        assertTrue(LyricsSourcePickerDialog.isSpicyOrgKeyMissing(spicyOrg, false));
        assertFalse(LyricsSourcePickerDialog.isSpicyOrgKeyMissing(spicyOrg, true));
        assertFalse(LyricsSourcePickerDialog.isSpicyOrgKeyMissing(lrclib, false));
        assertEquals(0.55f, LyricsSourcePickerDialog.rowAlpha(false, true), 0.0001f);
        assertEquals(1f, LyricsSourcePickerDialog.rowAlpha(false, false), 0.0001f);
        assertEquals(0.5f, LyricsSourcePickerDialog.rowAlpha(true, false), 0.0001f);

        CatalogCandidate storedOrg = cand(SourceId.SPICY_ORG, TimingLevel.SYLLABLE);
        List<Row> storedRows = CatalogPickerModel.build(Collections.singletonList(storedOrg),
                Collections.<SourceId, ProviderStatus>emptyMap(), null,
                CatalogResolver.resolve(Collections.singletonList(storedOrg), null));
        Row storedOrgRow = findSource(storedRows, SourceId.SPICY_ORG);
        assertNotNull(storedOrgRow);
        assertTrue(storedOrgRow.stored);
        assertFalse("stored SpicyLyrics.org candidate stays usable without key",
                LyricsSourcePickerDialog.isSpicyOrgKeyMissing(storedOrgRow, false));
    }
}
