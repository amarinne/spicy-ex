package com.eza.spicyex.hooks;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** A drifted Spotify symbol in one hook part must not skip the parts installed after it. */
public class NativeSpicyLyricsHookPartTest {

    @Test
    public void failedPartDoesNotStopLaterParts() {
        List<String> installed = new ArrayList<>();
        assertFalse(NativeSpicyLyricsHook.installPart("capture", () -> {
            throw new NoSuchMethodError("drifted");
        }));
        assertTrue(NativeSpicyLyricsHook.installPart("takeover", () -> installed.add("takeover")));
        assertEquals(List.of("takeover"), installed);
    }
}
