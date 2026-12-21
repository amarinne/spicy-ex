package com.eza.spicyex.ambient;

/** Allocation-free palette and motion interpolation for one Mesh Gradient handoff. */
public final class MeshGradientTransition {
    public static final long DURATION_MS = 650L;
    private static final int FLOAT_COUNT = MeshGradientShader.MAX_COLORS * 4;

    private final float[] current = new float[FLOAT_COUNT];
    private final float[] from = new float[FLOAT_COUNT];
    private final float[] target = new float[FLOAT_COUNT];
    private int count;
    private float phase;
    private float phaseFrom;
    private float phaseTarget;
    private float speed = MeshGradientMotionProfile.NEUTRAL_SPEED;
    private float speedFrom = speed;
    private float speedTarget = speed;
    private long generation = Long.MIN_VALUE;
    private long startedNanos;
    private boolean active;

    public MeshGradientTransition(float[] initial, int initialCount, float initialPhase,
                                  float initialSpeed, long initialGeneration) {
        if (initial != null) System.arraycopy(initial, 0, current, 0, Math.min(initial.length, FLOAT_COUNT));
        count = clampCount(initialCount);
        phase = phaseFrom = phaseTarget = initialPhase;
        speed = speedFrom = speedTarget = initialSpeed;
        generation = initialGeneration;
    }

    /** Immutable read-only sample for off-UI-thread snapshots without mutating live transition state. */
    public static final class Sample {
        public final float[] colors;
        public final int count;
        public final float phase;
        public final float speed;

        Sample(float[] colors, int count, float phase, float speed) {
            this.colors = colors;
            this.count = count;
            this.phase = phase;
            this.speed = speed;
        }
    }

    /** Starts or retargets a handoff. Older generations cannot overwrite a newer track. */
    public synchronized boolean begin(long nextGeneration, long nowNanos, float nextPhase, float nextSpeed,
                         float[] nextColors, int nextCount) {
        if (nextGeneration < generation) return false;
        advance(nowNanos);
        System.arraycopy(current, 0, from, 0, current.length);
        for (int i = 0; i < target.length; i++) target[i] = 0f;
        if (nextColors != null) {
            System.arraycopy(nextColors, 0, target, 0, Math.min(nextColors.length, target.length));
        }
        count = clampCount(nextCount);
        phaseFrom = phase;
        speedFrom = speed;
        float phaseDelta = nextPhase - phase;
        while (phaseDelta > Math.PI) phaseDelta -= MeshGradientMotionProfile.TWO_PI;
        while (phaseDelta < -Math.PI) phaseDelta += MeshGradientMotionProfile.TWO_PI;
        phaseTarget = phase + phaseDelta;
        speedTarget = clamp(nextSpeed, MeshGradientMotionProfile.MIN_SPEED,
                MeshGradientMotionProfile.MAX_SPEED);
        generation = nextGeneration;
        startedNanos = nowNanos;
        active = true;
        return true;
    }

    public synchronized boolean advance(long nowNanos) {
        if (!active) return false;
        long elapsedMs = Math.max(0L, (nowNanos - startedNanos) / 1_000_000L);
        float linear = Math.min(1f, elapsedMs / (float) DURATION_MS);
        float eased = linear * linear * (3f - 2f * linear);
        for (int i = 0; i < current.length; i++) {
            current[i] = from[i] + (target[i] - from[i]) * eased;
        }
        phase = phaseFrom + (phaseTarget - phaseFrom) * eased;
        speed = speedFrom + (speedTarget - speedFrom) * eased;
        if (linear >= 1f) {
            active = false;
            System.arraycopy(target, 0, current, 0, current.length);
            phase = phaseTarget;
            speed = speedTarget;
        }
        return true;
    }

    /** Computes an immutable snapshot at {@code nowNanos} without mutating transition state. */
    public synchronized Sample sample(long nowNanos) {
        float[] sampledColors = new float[FLOAT_COUNT];
        if (!active) {
            System.arraycopy(current, 0, sampledColors, 0, FLOAT_COUNT);
            return new Sample(sampledColors, count, phase, speed);
        }
        long elapsedMs = Math.max(0L, (nowNanos - startedNanos) / 1_000_000L);
        float linear = Math.min(1f, elapsedMs / (float) DURATION_MS);
        if (linear >= 1f) {
            System.arraycopy(target, 0, sampledColors, 0, FLOAT_COUNT);
            return new Sample(sampledColors, count, phaseTarget, speedTarget);
        }
        float eased = linear * linear * (3f - 2f * linear);
        for (int i = 0; i < FLOAT_COUNT; i++) {
            sampledColors[i] = from[i] + (target[i] - from[i]) * eased;
        }
        float sampledPhase = phaseFrom + (phaseTarget - phaseFrom) * eased;
        float sampledSpeed = speedFrom + (speedTarget - speedFrom) * eased;
        return new Sample(sampledColors, count, sampledPhase, sampledSpeed);
    }

    /** Settles a handoff when playback, motion, or visibility cannot provide animation frames. */
    public synchronized boolean finish() {
        if (!active) return false;
        System.arraycopy(target, 0, current, 0, current.length);
        phase = phaseTarget;
        speed = speedTarget;
        active = false;
        return true;
    }

    public synchronized boolean accepts(long expectedGeneration) {
        return expectedGeneration == generation;
    }

    public synchronized float[] colors() { return current; }
    public synchronized int count() { return count; }
    public synchronized float phase() { return phase; }
    public synchronized float speed() { return speed; }
    public synchronized long generation() { return generation; }
    public synchronized boolean active() { return active; }

    private static int clampCount(int value) {
        return Math.max(0, Math.min(MeshGradientShader.MAX_COLORS, value));
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }
}
