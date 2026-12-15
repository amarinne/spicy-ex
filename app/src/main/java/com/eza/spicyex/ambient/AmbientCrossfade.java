package com.eza.spicyex.ambient;

/** Smoothstep outgoing-alpha clock for ambient shader/artwork/palette crossfades. */
public final class AmbientCrossfade {
    private long startedNanos;
    private long durationNanos;
    private boolean active;

    /** Starts a crossfade of {@code durationMs}; non-positive durations settle immediately. */
    public boolean begin(long nowNanos, long durationMs) {
        if (durationMs <= 0L) {
            active = false;
            return false;
        }
        startedNanos = nowNanos;
        durationNanos = durationMs * 1_000_000L;
        active = true;
        return true;
    }

    /**
     * Returns the outgoing layer's alpha in {@code [0, 1]} at {@code nowNanos} and clears
     * {@link #active()} once the crossfade reaches completion.
     */
    public float outgoingAlpha(long nowNanos) {
        if (!active) return 0f;
        long elapsed = Math.max(0L, nowNanos - startedNanos);
        float linear = Math.min(1f, elapsed / (float) Math.max(1L, durationNanos));
        if (linear >= 1f) {
            active = false;
            return 0f;
        }
        float eased = linear * linear * (3f - 2f * linear);
        return Math.max(0f, 1f - eased);
    }

    public boolean active() {
        return active;
    }

    public void cancel() {
        active = false;
    }
}
