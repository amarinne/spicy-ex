package com.eza.spicyex.auto;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertSame;

import android.os.Bundle;
import android.os.SystemClock;
import org.junit.After;
import org.junit.Test;

public class AutoStateKeysTest {
    private final AutoStateKeys keys = new AutoStateKeys();

    @After public void restoreClock() { SystemClock.setElapsedRealtimeForTest(1000); }

    @Test public void oneStateIsDecodedOnce() {
        SystemClock.setElapsedRealtimeForTest(1000);
        Bundle state = state("First");
        String key = keys.of(state);
        assertEquals(AutoLyricsView.sampleKey(state), key);
        assertSame(key, keys.of(state));
        assertEquals("", keys.of(null));
    }

    @Test public void reachingThePrefetchedRowChangesTheKeyWithoutANewState() {
        SystemClock.setElapsedRealtimeForTest(1000);
        Bundle state = state("First");
        String current = keys.of(state);
        SystemClock.setElapsedRealtimeForTest(3000);
        String next = keys.of(state);
        assertNotEquals(current, next);
        assertEquals(AutoLyricsView.sampleKey(state), next);
        SystemClock.setElapsedRealtimeForTest(1000);
        assertEquals("a corrected clock returns to the current row", current, keys.of(state));
    }

    @Test public void aNewStateIsNeverAnsweredFromTheOldOne() {
        SystemClock.setElapsedRealtimeForTest(1000);
        assertNotEquals(keys.of(state("First")), keys.of(state("Second")));
    }

    private static Bundle state(String line) {
        Bundle state = row(line, 0);
        state.putInt("generation", 1);
        state.putString("trackUri", "spotify:track:1");
        state.putBoolean("playing", true);
        state.putLong("sampledAt", 1000);
        state.putLong("positionMs", 500);
        state.putBundle("next", row("Next row", 1));
        state.putLong("nextAtMs", 2000);
        return state;
    }

    private static Bundle row(String line, int index) {
        Bundle row = new Bundle();
        row.putString("line", line);
        row.putString("presentation", "lyric");
        row.putInt("lineIndex", index);
        row.putLong("lineEndMs", 2000);
        return row;
    }
}
