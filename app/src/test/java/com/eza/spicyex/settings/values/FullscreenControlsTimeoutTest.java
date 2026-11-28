package com.eza.spicyex.settings.values;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class FullscreenControlsTimeoutTest {
    @Test
    public void parseSecondsAcceptsNewRangeAndLegacyValues() {
        assertEquals(1, FullscreenControlsTimeout.parseSeconds("1 second"));
        assertEquals(17, FullscreenControlsTimeout.parseSeconds("17 seconds"));
        assertEquals(30, FullscreenControlsTimeout.parseSeconds("30 seconds"));
        assertEquals(30, FullscreenControlsTimeout.parseSeconds("99 seconds"));
        assertEquals(0, FullscreenControlsTimeout.parseSeconds("Always"));
        assertEquals(0, FullscreenControlsTimeout.parseSeconds("Always on"));
        assertEquals(0, FullscreenControlsTimeout.parseSeconds(null));
        assertEquals(0, FullscreenControlsTimeout.parseSeconds(""));
    }

    @Test
    public void formatValueSerializesCanonically() {
        assertEquals("1 second", FullscreenControlsTimeout.formatValue(1));
        assertEquals("12 seconds", FullscreenControlsTimeout.formatValue(12));
        assertEquals("30 seconds", FullscreenControlsTimeout.formatValue(30));
        assertEquals("Always", FullscreenControlsTimeout.formatValue(0));
        assertEquals("Always", FullscreenControlsTimeout.formatValue(-5));
        assertEquals("Always", FullscreenControlsTimeout.formatValue(31));
    }
}
