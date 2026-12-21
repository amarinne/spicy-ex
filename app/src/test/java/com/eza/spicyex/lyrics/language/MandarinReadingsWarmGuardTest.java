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

    @Test
    public void transientLoadFailureDoesNotLatchOutSubsequentRetry() throws Exception {
        java.util.concurrent.atomic.AtomicInteger attempts = new java.util.concurrent.atomic.AtomicInteger();
        com.eza.spicyex.lyrics.language.mandarin.MandarinReader.PackSource fallback =
                new com.eza.spicyex.lyrics.language.mandarin.MandarinReader.PackSource() {
                    @Override
                    public byte[] manifest() throws java.io.IOException {
                        if (attempts.incrementAndGet() == 1) {
                            throw new java.io.IOException("transient-load-error");
                        }
                        return readResource("manifest.json");
                    }

                    @Override
                    public byte[] file(String fileName) throws java.io.IOException {
                        return readResource(fileName);
                    }
                };
        try {
            MandarinReadings.setPackSourceForTest(fallback);
            org.junit.Assert.assertNull(MandarinReadings.reader());
            org.junit.Assert.assertNotNull(MandarinReadings.failure());
            assertTrue(MandarinReadings.failure().contains("transient-load-error"));

            com.eza.spicyex.lyrics.language.mandarin.MandarinReader retried = MandarinReadings.reader();
            org.junit.Assert.assertNotNull(retried);
            org.junit.Assert.assertNull(MandarinReadings.failure());
            org.junit.Assert.assertEquals(2, attempts.get());
        } finally {
            MandarinReadings.setPackSourceForTest(null);
        }
    }

    private static byte[] readResource(String name) throws java.io.IOException {
        String path = "/" + com.eza.spicyex.lyrics.language.mandarin.MandarinReader.PACK_DIRECTORY + name;
        try (java.io.InputStream in = MandarinReadingsWarmGuardTest.class.getResourceAsStream(path)) {
            if (in == null) throw new java.io.IOException("Missing resource: " + path);
            return in.readAllBytes();
        }
    }
}
