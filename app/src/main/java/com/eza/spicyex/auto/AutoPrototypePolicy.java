package com.eza.spicyex.auto;

/** Fail-closed rules shared by the producer, transport, and rendering adapter. */
public final class AutoPrototypePolicy {
    public static final long MAX_AGE_MS = 8000;
    public static final long PAUSE_RELEASE_MS = 3000;
    public static final long WEATHER_RECOVERY_GRACE_MS = 1500;
    private AutoPrototypePolicy() { }
    /**
     * Use the slot-table recovery scan immediately only when no weather scope was observed on this
     * connection (for example, during a cold DexKit scan). When a weather scope was already
     * captured, targeted recomposition gets a brief grace window before falling back to a full scan.
     */
    public static boolean shouldRecoverWeather(boolean active, boolean spotify, long connectionEmissions,
                                               boolean weatherScopeObserved, long readySinceMs, long now) {
        return shouldRecoverWeather(active, spotify, connectionEmissions, weatherScopeObserved,
                readySinceMs, now, false);
    }

    /**
     * Treat an absent weather card (e.g. {@code PORTRAIT_SHORT} single-card Cielo dashboard)
     * separately from a missed weather composition so no recovery scans run while weather is absent.
     */
    public static boolean shouldRecoverWeather(boolean active, boolean spotify, long connectionEmissions,
                                               boolean weatherScopeObserved, long readySinceMs, long now,
                                               boolean weatherCardAbsent) {
        if (!active || !spotify || connectionEmissions > 0 || weatherCardAbsent) return false;
        if (!weatherScopeObserved) return true;
        return readySinceMs > 0 && now >= readySinceMs && now - readySinceMs >= WEATHER_RECOVERY_GRACE_MS;
    }
    /** A seen weather card or a read dashboard list decides; card dispatches are the fallback. */
    static boolean weatherCardAbsent(boolean weatherSeen, boolean dashboardListObserved,
                                     boolean weatherInList, boolean otherCardDispatched) {
        if (weatherSeen) return false;
        if (dashboardListObserved) return !weatherInList;
        return otherCardDispatched;
    }
    public static boolean suppressFullProgress(boolean takeover, boolean spotify, float contentHeightDp) {
        return takeover && spotify && contentHeightDp > 0 && contentHeightDp <= 400;
    }
    /**
     * The extra line, not the screen height, decides whether the full player gives up its
     * native title/artist row. Main only keeps the size-based host layout.
     */
    public static boolean suppressFullSongInfo(boolean takeover, boolean spotify, boolean extraLine) {
        return takeover && spotify && extraLine;
    }
    public static boolean fullPlayerTakeover(boolean ready, boolean hasSyncedLyrics, boolean stress, boolean nativeWithoutLyrics) {
        return ready && (hasSyncedLyrics || stress || !nativeWithoutLyrics);
    }
    public static boolean suppressCompactThumbnail(boolean playerReady, boolean spotify, boolean weatherVisible) {
        return suppressCompactThumbnail(playerReady, spotify, weatherVisible, true);
    }

    public static boolean suppressCompactThumbnail(boolean playerReady, boolean spotify,
                                                   boolean weatherVisible, boolean artworkSlotOwned) {
        return playerReady && spotify && !weatherVisible && artworkSlotOwned;
    }

    public static boolean suppressCompactBadge(boolean playerReady, boolean spotify, boolean weatherVisible) {
        return suppressCompactBadge(playerReady, spotify, weatherVisible, true);
    }

    public static boolean suppressCompactBadge(boolean playerReady, boolean spotify,
                                               boolean weatherVisible, boolean artworkSlotOwned) {
        return playerReady && spotify && !weatherVisible && artworkSlotOwned;
    }
    public static boolean fresh(long sampledAt, long now) {
        return sampledAt > 0 && sampledAt <= now && now - sampledAt < MAX_AGE_MS;
    }
    public static boolean sameSession(int currentGeneration, String currentUri, int generation, String uri) {
        return currentGeneration == generation && currentUri != null && !currentUri.isEmpty() && currentUri.equals(uri);
    }
    public static long position(long sampledPosition, long sampledAt, boolean playing, long now) {
        return position(sampledPosition, sampledAt, playing, 1d, now);
    }
    /** Matches the shared lyrics clock's bounded rate; zero means buffering, not paused. */
    public static double playbackRate(double rate) {
        return Double.isNaN(rate) || rate < 0d || rate > 8d ? 1d : rate;
    }
    public static long position(long sampledPosition, long sampledAt, boolean playing, double rate, long now) {
        return sampledPosition + (playing ? Math.round(Math.max(0, now - sampledAt) * playbackRate(rate)) : 0);
    }

    /** Holds the native surface through lyric gaps and brief pauses, independent of row timing. */
    public static final class PlaybackHold {
        private boolean active;
        private long pausedAt = -1;
        public boolean update(boolean valid, boolean playing, long now) {
            return update(valid, playing, now, PAUSE_RELEASE_MS);
        }
        public boolean update(boolean valid, boolean playing, long now, long pauseHoldMs) {
            if (!valid) { active = false; pausedAt = -1; }
            else if (playing) { active = true; pausedAt = -1; }
            else if (active) {
                if (pausedAt < 0) pausedAt = now;
                if (now - pausedAt >= pauseHoldMs) active = false;
            }
            return active;
        }
    }
}
