package com.eza.spicyex.lyrics.language;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.eza.spicyex.lyrics.LyricsShellSettings;
import com.eza.spicyex.settings.values.ChineseMode;

import org.junit.Test;

/** Ensures Mandarin g2pM warms only when the active Chinese mode can invoke it. */
public final class MandarinReadingsWarmGuardTest {

    @Test
    public void offAndNonMandarinEzaModesDoNotWarmMandarinReader() {
        LyricsShellSettings shell = new LyricsShellSettings(null, null);
        assertFalse(MandarinReadings.neededForMode(shell.defaultChineseMode(ChineseMode.OFF.storedLabel())));
        assertFalse(MandarinReadings.neededForMode(""));
        assertFalse(MandarinReadings.neededForMode(null));
        assertFalse(MandarinReadings.neededForMode("off"));
        assertFalse(MandarinReadings.neededForMode(ChineseMode.PINYIN.storedLabel()));
        assertFalse(MandarinReadings.neededForMode(ChineseMode.JYUTPING.storedLabel()));
        assertFalse(MandarinReadings.neededForMode(ChineseMode.AUTO.storedLabel()));
        assertFalse(MandarinReadings.neededForMode(ChineseMode.JYUTPING_EZA.storedLabel()));
    }

    @Test
    public void mandarinEzaModesWarmMandarinReader() {
        assertTrue(MandarinReadings.neededForMode(ChineseMode.PINYIN_EZA.storedLabel()));
        assertTrue(MandarinReadings.neededForMode(ChineseMode.AUTO_EZA.storedLabel()));
    }
}
