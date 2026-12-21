package com.eza.spicyex.hooks;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.eza.spicyex.References;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;

public class PlaybackBridgeTest {
    @Test
    public void playerStateTakesPriorityOverBufferingSession() {
        PlaybackBridge bridge = new PlaybackBridge();
        assertEquals(Boolean.TRUE, bridge.playerStatePlaying(new State(true, false), false));
        assertEquals(Boolean.FALSE, bridge.playerStatePlaying(new State(true, true), true));
        assertEquals(Boolean.FALSE, bridge.playerStatePlaying(new State(false, false), true));
    }

    @Test
    public void unreadableAccessorsFallBackToSession() {
        PlaybackBridge bridge = new PlaybackBridge();
        assertNull(bridge.playerStatePlaying(new BrokenState(), false));
        assertEquals(Boolean.TRUE, bridge.playerStatePlaying(new BrokenState(), true));
    }

    private static final class State {
        private final boolean playing;
        private final boolean paused;

        State(boolean playing, boolean paused) {
            this.playing = playing;
            this.paused = paused;
        }

        public boolean isPlaying() { return playing; }
        public boolean isPaused() { return paused; }
    }

    private static final class BrokenState {
        public boolean isPlaying() { throw new IllegalStateException(); }
        public boolean isPaused() { throw new IllegalStateException(); }
    }

    static class Wrapper {
        public Object getState() { return null; }
        public Object getState(int ignored) { return null; }
    }

    @Test public void wrapperPreflightRejectsOverloadsAndUnrelatedMethods() throws Exception {
        assertEquals(true, PlaybackBridge.isStateGetter(Wrapper.class.getMethod("getState")));
        assertEquals(false, PlaybackBridge.isStateGetter(Wrapper.class.getMethod("getState", int.class)));
        assertEquals(false, PlaybackBridge.isStateGetter(Wrapper.class.getMethod("toString")));
    }

    private static final class AltState {
        private final boolean playing;
        private final boolean paused;

        AltState(boolean playing, boolean paused) {
            this.playing = playing;
            this.paused = paused;
        }

        public boolean playing() { return playing; }
        public boolean paused() { return paused; }
    }

    @Test
    public void concurrentPlayerStatePlayingAcrossDistinctClassesNeverTearsAccessorCache() throws Exception {
        PlaybackBridge bridge = new PlaybackBridge();
        State playingA = new State(true, false);
        AltState pausedB = new AltState(true, true);
        int threads = 4;
        int iterations = 10_000;
        CountDownLatch start = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        List<Thread> workers = new ArrayList<>();

        for (int t = 0; t < threads; t++) {
            final boolean useA = (t % 2) == 0;
            Thread worker = new Thread(() -> {
                try {
                    assertTrue(start.await(5L, TimeUnit.SECONDS));
                    for (int i = 0; i < iterations; i++) {
                        Boolean result = useA
                                ? bridge.playerStatePlaying(playingA, false)
                                : bridge.playerStatePlaying(pausedB, true);
                        Boolean expected = useA ? Boolean.TRUE : Boolean.FALSE;
                        if (!expected.equals(result)) {
                            throw new AssertionError("expected " + expected + " but got " + result);
                        }
                    }
                } catch (Throwable err) {
                    failure.compareAndSet(null, err);
                }
            });
            workers.add(worker);
            worker.start();
        }
        start.countDown();
        for (Thread worker : workers) {
            worker.join(10_000L);
            assertTrue("worker timed out", !worker.isAlive());
        }
        if (failure.get() != null) {
            throw new AssertionError("concurrent accessor cache read failed", failure.get());
        }
    }

    @Test
    public void referencesCrossThreadMirrorsAreVolatile() throws Exception {
        assertTrue("References.currentActivity must be volatile",
                Modifier.isVolatile(References.class.getDeclaredField("currentActivity").getModifiers()));
        assertTrue("References.accessToken must be volatile",
                Modifier.isVolatile(References.class.getDeclaredField("accessToken").getModifiers()));
    }
}
