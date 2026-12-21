package com.eza.spicyex.hooks;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayDeque;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.Test;

/** Regression tests for Bugs #10 and #13 in LyricsActivityTakeoverHook. */
public class LyricsActivityTakeoverLifecycleTest {
    // Bug #10: rapid layout changes extend one follow burst instead of stacking FrameCallbacks.
    @Test
    public void miniPlayerFollowBurstExtendsSingleCallbackInsteadOfStacking() {
        AtomicLong nowNanos = new AtomicLong(1_000_000_000L);
        AtomicBoolean alive = new AtomicBoolean(true);
        ArrayDeque<Runnable> posted = new ArrayDeque<>();
        AtomicInteger postCalls = new AtomicInteger();
        AtomicInteger cancelCalls = new AtomicInteger();
        AtomicInteger repositionCalls = new AtomicInteger();

        LyricsActivityTakeoverHook.MiniPlayerFollowBurst burst =
                new LyricsActivityTakeoverHook.MiniPlayerFollowBurst(
                        new LyricsActivityTakeoverHook.MiniPlayerFollowBurst.FrameHost() {
                            @Override public long nanoTime() { return nowNanos.get(); }
                            @Override public boolean isAlive() { return alive.get(); }
                            @Override public void postFrame(Runnable step) {
                                postCalls.incrementAndGet();
                                posted.addLast(step);
                            }
                            @Override public void cancelFrame(Runnable step) {
                                cancelCalls.incrementAndGet();
                                posted.remove(step);
                            }
                        },
                        repositionCalls::incrementAndGet,
                        500_000_000L);

        // 5 rapid layout changes within 100ms must schedule only ONE FrameCallback.
        for (int i = 0; i < 5; i++) {
            nowNanos.addAndGet(20_000_000L);
            burst.trigger();
        }
        assertEquals(1, postCalls.get());
        assertEquals(1, posted.size());
        assertTrue(burst.isScheduled());

        // Frame 1 at +200ms (still before extended deadline at 1.6s): runs once and reschedules once.
        nowNanos.set(1_200_000_000L);
        posted.removeFirst().run();
        assertEquals(1, repositionCalls.get());
        assertEquals(1, posted.size());
        assertTrue(burst.isScheduled());

        // Frame 2 past extended deadline (1.7s): runs final reposition and stops.
        nowNanos.set(1_700_000_000L);
        posted.removeFirst().run();
        assertEquals(2, repositionCalls.get());
        assertTrue(posted.isEmpty());
        assertFalse(burst.isScheduled());
        assertEquals(0, cancelCalls.get());
    }

    @Test
    public void miniPlayerFollowBurstCancelRemovesScheduledCallbackAndStopsTriggers() {
        AtomicLong nowNanos = new AtomicLong(1_000_000_000L);
        ArrayDeque<Runnable> posted = new ArrayDeque<>();
        AtomicInteger cancelCalls = new AtomicInteger();

        LyricsActivityTakeoverHook.MiniPlayerFollowBurst burst =
                new LyricsActivityTakeoverHook.MiniPlayerFollowBurst(
                        new LyricsActivityTakeoverHook.MiniPlayerFollowBurst.FrameHost() {
                            @Override public long nanoTime() { return nowNanos.get(); }
                            @Override public boolean isAlive() { return true; }
                            @Override public void postFrame(Runnable step) { posted.addLast(step); }
                            @Override public void cancelFrame(Runnable step) {
                                cancelCalls.incrementAndGet();
                                posted.remove(step);
                            }
                        },
                        () -> {},
                        500_000_000L);

        burst.trigger();
        assertEquals(1, posted.size());
        burst.cancel();
        assertEquals(1, cancelCalls.get());
        assertTrue(posted.isEmpty());
        assertFalse(burst.isScheduled());

        // Subsequent layout notifications after button removal/unbind must not reschedule.
        burst.trigger();
        assertTrue(posted.isEmpty());
    }

    @Test
    public void miniPlayerButtonBindingUnbindsLayoutListenerOnce() {
        AtomicInteger removed = new AtomicInteger();
        LyricsActivityTakeoverHook.MiniPlayerButtonBinding binding =
                new LyricsActivityTakeoverHook.MiniPlayerButtonBinding(removed::incrementAndGet);

        assertFalse(binding.isUnbound());
        binding.unbind();
        assertTrue(binding.isUnbound());
        assertEquals(1, removed.get());

        // Toggling off and detaching from window both call unbind; teardown stays idempotent.
        binding.unbind();
        assertEquals(1, removed.get());
    }

    // Bug #13: fresh open must animate even though onCreate/onResume activated session before focus.
    @Test
    public void freshOpenDistinguishesFirstMountFromRotationContinuation() {
        LyricsActivityTakeoverHook.TakeoverSessionState state =
                new LyricsActivityTakeoverHook.TakeoverSessionState();

        // Native card launch (unarmed) stays untouched.
        assertEquals(LyricsActivityTakeoverHook.TakeoverActivation.NONE,
                state.activate(true, false, false));

        // User taps Extra lyrics / mini-player button.
        state.arm();
        // Activity.onCreate activates session immediately for back/finish ownership.
        assertEquals(LyricsActivityTakeoverHook.TakeoverActivation.FRESH_OPEN,
                state.activate(true, false, false));
        assertTrue(state.isActive());
        // Activity.onResume keeps FRESH_OPEN until first mount actually runs.
        assertEquals(LyricsActivityTakeoverHook.TakeoverActivation.FRESH_OPEN,
                state.activate(true, false, false));
        // Activity.onWindowFocusChanged mounts root for the first time: NOT a rotation continuation.
        assertEquals(LyricsActivityTakeoverHook.TakeoverActivation.FRESH_OPEN,
                state.activate(true, false, false));
        assertFalse("fresh open must run fade-up entrance animation",
                state.consumeRotationContinuation());

        // Orientation change recreates activity while session stays active.
        assertEquals(LyricsActivityTakeoverHook.TakeoverActivation.ROTATION_CONTINUATION,
                state.activate(true, false, false));
        assertTrue("rotation recreate must skip fade-up and show immediately",
                state.consumeRotationContinuation());

        // Explicit exit ends session so next native open stays untouched and next armed open animates.
        state.markExplicitExit();
        assertFalse(state.isActive());
        assertEquals(LyricsActivityTakeoverHook.TakeoverActivation.NONE,
                state.activate(true, false, false));

        state.arm();
        assertEquals(LyricsActivityTakeoverHook.TakeoverActivation.FRESH_OPEN,
                state.activate(true, false, false));
        assertFalse(state.consumeRotationContinuation());
    }
}
