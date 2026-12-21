package com.eza.spicyex.hooks;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

/** Regression tests for Bug #9: NowPlayingInjector re-injection and ViewTreeObserver cleanup. */
public class NowPlayingInjectorCleanupTest {
    private static final class FakeObserver implements NowPlayingInjector.ObserverRemoval {
        boolean alive;
        int removeCalls;

        FakeObserver(boolean alive) {
            this.alive = alive;
        }

        @Override public boolean isAlive() { return alive; }

        @Override public void removeListeners() { removeCalls++; }
    }

    @Test
    public void replaceSlotStopsPreviousControllerOnReinjection() {
        Map<String, String> slots = new HashMap<>();
        List<String> stopped = new ArrayList<>();

        NowPlayingInjector.replaceSlot(slots, "MainActivity", "controller-1", stopped::add);
        assertTrue(stopped.isEmpty());

        // Second inject for same Activity replaces controller-1 and stops it.
        NowPlayingInjector.replaceSlot(slots, "MainActivity", "controller-2", stopped::add);
        assertEquals(1, stopped.size());
        assertEquals("controller-1", stopped.get(0));
        assertSame("controller-2", slots.get("MainActivity"));

        // Re-putting the same controller does not stop itself.
        NowPlayingInjector.replaceSlot(slots, "MainActivity", "controller-2", stopped::add);
        assertEquals(1, stopped.size());
    }

    @Test
    public void removeSlotIfSameDetachesInvalidCachedTargetWithoutRemovingReplacement() {
        Map<String, String> targets = new HashMap<>();
        targets.put("MainActivity", "stale-target");

        assertTrue(NowPlayingInjector.removeSlotIfSame(targets, "MainActivity", "stale-target"));
        assertFalse(targets.containsKey("MainActivity"));

        // If another target replaced it concurrently, removeSlotIfSame leaves the replacement intact.
        targets.put("MainActivity", "fresh-target");
        assertFalse(NowPlayingInjector.removeSlotIfSame(targets, "MainActivity", "stale-target"));
        assertSame("fresh-target", targets.get("MainActivity"));
    }

    @Test
    public void detachObserversFallsBackToCurrentObserverWhenSavedObserverDied() {
        FakeObserver deadFloating = new FakeObserver(false);
        FakeObserver liveWindow = new FakeObserver(true);

        NowPlayingInjector.detachObservers(deadFloating, liveWindow);
        assertEquals(0, deadFloating.removeCalls);
        assertEquals("must fall back to live observer after floating observer merge",
                1, liveWindow.removeCalls);
    }

    @Test
    public void detachObserversSkipsDuplicateCallWhenSavedEqualsFallback() {
        FakeObserver live = new FakeObserver(true);
        AtomicInteger calls = new AtomicInteger();
        NowPlayingInjector.ObserverRemoval same = new NowPlayingInjector.ObserverRemoval() {
            @Override public boolean isAlive() { return live.isAlive(); }
            @Override public void removeListeners() { calls.incrementAndGet(); }
        };

        NowPlayingInjector.detachObservers(same, same);
        assertEquals(1, calls.get());
    }
}
