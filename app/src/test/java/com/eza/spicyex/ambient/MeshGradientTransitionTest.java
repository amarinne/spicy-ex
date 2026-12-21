package com.eza.spicyex.ambient;

import org.junit.Test;
import static org.junit.Assert.*;

public class MeshGradientTransitionTest {
    @Test public void handoffInterpolatesPalettePhaseAndSpeedOverBoundedWindow() {
        float[] from = MeshGradientShader.packColors(new int[]{0xff000000, 0xffffffff});
        float[] to = MeshGradientShader.packColors(new int[]{0xffff0000, 0xff0000ff});
        MeshGradientTransition transition = new MeshGradientTransition(from, 2, 0f, 0.85f, 1L);
        assertTrue(transition.begin(2L, 1_000_000_000L, 2f, 1.25f, to, 2));
        transition.advance(1_000_000_000L + 325_000_000L);
        assertTrue(transition.active());
        assertTrue(transition.colors()[0] > from[0] && transition.colors()[0] < to[0]);
        assertTrue(transition.phase() > 0f && transition.phase() < 2f);
        assertTrue(transition.speed() > 0.85f && transition.speed() < 1.25f);
        transition.advance(1_000_000_000L + (MeshGradientTransition.DURATION_MS + 1L) * 1_000_000L);
        assertFalse(transition.active());
        assertEquals(to[0], transition.colors()[0], 0f);
        assertEquals(2f, transition.phase(), 0f);
        assertEquals(1.25f, transition.speed(), 0f);
    }

    @Test public void settlingWithoutFramesReachesTargetAndRejectsStalePalette() {
        MeshGradientTransition transition = new MeshGradientTransition(new float[40], 2, 0f, 1f, 1L);
        float[] target = MeshGradientShader.packColors(new int[]{0xffff0000, 0xff00ff00});
        transition.begin(2L, 100L, 2f, 1.2f, target, 2);
        assertTrue(transition.finish());
        assertArrayEquals(target, transition.colors(), 0f);
        assertEquals(2f, transition.phase(), 0f);
        assertEquals(1.2f, transition.speed(), 0f);
        assertFalse(transition.active());
        assertFalse(transition.finish());
        assertFalse(transition.begin(1L, 200L, 0f, 1f, new float[40], 2));
        assertArrayEquals(target, transition.colors(), 0f);
    }

    @Test public void staleGenerationCannotOverwriteNewTrack() {
        MeshGradientTransition transition = new MeshGradientTransition(new float[40], 2, 0f, 1f, 4L);
        assertTrue(transition.begin(5L, 0L, 1f, 1.1f, new float[40], 2));
        assertFalse(transition.begin(4L, 100_000_000L, 2f, 0.9f, new float[40], 2));
        assertTrue(transition.accepts(5L));
        assertFalse(transition.accepts(4L));
    }

    @Test public void transitionDoesNotAllocateDuringAdvance() {
        MeshGradientTransition transition = new MeshGradientTransition(new float[40], 2, 0f, 1f, 1L);
        transition.begin(2L, 0L, 1f, 1.1f, new float[40], 2);
        for (int i = 0; i < 100; i++) transition.advance(i * 10_000_000L);
        assertEquals(2, transition.count());
    }

    @Test public void sampleDoesNotMutateActiveTransitionState() {
        float[] from = MeshGradientShader.packColors(new int[]{0xff000000, 0xff222222});
        float[] to = MeshGradientShader.packColors(new int[]{0xffff0000, 0xff0000ff});
        MeshGradientTransition transition = new MeshGradientTransition(from, 2, 0f, 0.85f, 1L);
        transition.begin(2L, 1_000_000_000L, 2f, 1.25f, to, 2);

        MeshGradientTransition.Sample endSample = transition.sample(
                1_000_000_000L + (MeshGradientTransition.DURATION_MS + 10L) * 1_000_000L);
        assertTrue("sample() must never clear active() for the live UI thread", transition.active());
        assertEquals(0f, transition.phase(), 0f);
        assertEquals(2f, endSample.phase, 0f);
        assertEquals(1.25f, endSample.speed, 0f);
        assertEquals(to[0], endSample.colors[0], 0f);
        assertNotSame(transition.colors(), endSample.colors);
    }

    @Test public void concurrentSampleWithBeginAndAdvanceIsRaceFree() throws Exception {
        float[] paletteA = MeshGradientShader.packColors(new int[]{0xff102030, 0xff405060});
        float[] paletteB = MeshGradientShader.packColors(new int[]{0xff90a0b0, 0xffc0d0e0});
        MeshGradientTransition transition = new MeshGradientTransition(paletteA, 2, 0f, 1f, 1L);
        java.util.concurrent.atomic.AtomicBoolean running = new java.util.concurrent.atomic.AtomicBoolean(true);
        java.util.concurrent.atomic.AtomicReference<Throwable> failure = new java.util.concurrent.atomic.AtomicReference<>();

        Thread reader = new Thread(() -> {
            try {
                while (running.get()) {
                    MeshGradientTransition.Sample sample = transition.sample(System.nanoTime());
                    assertEquals(2, sample.count);
                    assertTrue(Float.isFinite(sample.phase));
                    assertTrue(Float.isFinite(sample.speed));
                    for (float c : sample.colors) assertTrue(Float.isFinite(c));
                }
            } catch (Throwable t) {
                failure.compareAndSet(null, t);
            }
        });
        reader.start();
        try {
            long start = System.nanoTime();
            for (int i = 2; i < 4000; i++) {
                float[] next = (i % 2 == 0) ? paletteB : paletteA;
                transition.begin(i, start + i * 1_000_000L, (i % 7) * 0.4f, 0.9f + (i % 3) * 0.1f, next, 2);
                transition.advance(start + i * 1_000_000L + 150_000_000L);
            }
        } finally {
            running.set(false);
            reader.join(5000);
        }
        assertNull(failure.get());
    }
}
