package com.eza.spicyex.lyrics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class LyricUtilsTest {
    @Test
    public void cleanInvisiblesRemovesZeroWidthAndBom() {
        assertEquals("Thisis", LyricUtils.cleanInvisibles("This\u200Bis"));
        assertEquals("This is a", LyricUtils.cleanInvisibles("This \u200Bis \u200Ba"));
        assertEquals("clean", LyricUtils.cleanInvisibles("\uFEFFclean\uFEFF"));
    }

    @Test
    public void cleanInvisiblesNormalizesNbspAndRuns() {
        assertEquals("hello world", LyricUtils.cleanInvisibles(" hello\u00A0\t world  "));
        assertEquals("a b c", LyricUtils.cleanInvisibles("a  b\t\tc"));
    }

    @Test
    public void cleanInvisiblesPreservesIndicJoiners() {
        assertEquals("क\u200Dष क\u200Cष", LyricUtils.cleanInvisibles("क\u200Dष\u00A0क\u200Cष"));
    }

    @Test
    public void formatBytesUsesBinaryUnitsAndOmitsTrailingPointZero() {
        long kib = 1024L;
        long mib = kib * kib;
        long gib = mib * kib;
        assertEquals("0 B", LyricUtils.formatBytes(-5L));
        assertEquals("0 B", LyricUtils.formatBytes(0L));
        assertEquals("512 B", LyricUtils.formatBytes(512L));
        assertEquals("1 KB", LyricUtils.formatBytes(kib));
        assertEquals("38 KB", LyricUtils.formatBytes(38L * kib));
        assertEquals("1.5 KB", LyricUtils.formatBytes(1536L));
        assertEquals("1 MB", LyricUtils.formatBytes(mib - 1L));
        assertEquals("1.5 MB", LyricUtils.formatBytes(1_572_864L));
        assertEquals("1 GB", LyricUtils.formatBytes(gib));
        assertEquals("1024 GB", LyricUtils.formatBytes(1024L * gib));
    }

    @Test
    public void safeTruncatesAndIsBlankChecksCharSlice() {
        assertEquals("", LyricUtils.safe(null, 4));
        assertEquals("", LyricUtils.safe("abc", 0));
        assertEquals("abc", LyricUtils.safe("abc", 5));
        assertEquals("ab", LyricUtils.safe("abcd", 2));

        char[] chars = "  a \t ".toCharArray();
        assertTrue(LyricUtils.isBlank(null, 0, 2));
        assertTrue(LyricUtils.isBlank(chars, 0, 2));
        assertFalse(LyricUtils.isBlank(chars, 1, 4));
        assertTrue(LyricUtils.isBlank(chars, 3, 6));
    }
}
