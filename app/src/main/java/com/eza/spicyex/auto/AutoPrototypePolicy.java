package com.eza.spicyex.auto;

import java.lang.ref.WeakReference;
import java.util.List;

/** Fail-closed rules shared by the producer, transport, and rendering adapter. */
public final class AutoPrototypePolicy {
    public static final long MAX_AGE_MS = 8000;
    public static final long PAUSE_RELEASE_MS = 3000;
    public static final long WEATHER_RECOVERY_GRACE_MS = 1500;
    public static final long DIAGNOSTIC_METRICS_INTERVAL_MS = 1000;

    /** Tracks which full-player native composable was replaced so restoration fades only that slot. */
    enum FullOwnedSurface {
        NONE,
        CONTENT,
        ARTWORK
    }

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

    /** Valid playback session requires live freshness and retention policy; credit outro cannot override expiry. */
    public static boolean sessionValid(boolean enabled, boolean spotify, boolean hasTrack,
                                       boolean fresh, boolean creditAllowed) {
        return enabled && spotify && hasTrack && fresh && creditAllowed;
    }

    /** True while Spotify is actively playing or under synthetic stress; credit outro never blocks pause release. */
    public static boolean playbackActive(boolean playing, boolean stress) {
        return playing || stress;
    }

    /**
     * Compose packs 3 dirty bits per parameter (10 parameters per {@code $changed} int, starting at
     * bit 1). Clearing this mask forces Compose to check the mutated parameter dynamically.
     */
    static int composeChangedMask(int paramIndex) {
        if (paramIndex < 0) throw new IllegalArgumentException("Negative parameter index: " + paramIndex);
        return 0x7 << ((paramIndex % 10) * 3 + 1);
    }

    /**
     * Locate the optional {@code Modifier} parameter in {@code fullMediaArtwork}'s
     * {@code (artModel, [boolean], [modifier], composer, changed)} signature, or {@code -1} if absent.
     */
    static int fullArtworkModifierIndex(Class<?>[] paramTypes, Class<?> modifierType) {
        if (paramTypes == null || modifierType == null || paramTypes.length < 4 || paramTypes.length > 5) {
            return -1;
        }
        int end = paramTypes.length - 2;
        for (int i = 1; i < end; i++) {
            if (paramTypes[i] == modifierType) return i;
        }
        return -1;
    }

    /** Keep compact slot ownership alive through phase-2 native fade-in so the right slot restores. */
    static boolean shouldRetainCompactOwnedMode(boolean active, boolean releasing,
                                                boolean spotify, boolean weatherVisible) {
        return (active || releasing) && spotify && !weatherVisible;
    }

    /** Fade {@code mediaContentSlot}'s modifier only when restoring an owned {@code ARTWORK_SLOT}. */
    static boolean shouldFadeRestoringCompactArtworkSlot(boolean compactInstalled, boolean targetReady,
                                                         boolean weatherVisible, float nativeAlpha,
                                                         AutoCompactPlacement.SlotMode currentMode,
                                                         AutoCompactPlacement.SlotMode ownedMode) {
        return compactInstalled && !targetReady && !weatherVisible && nativeAlpha < 1f
                && currentMode == AutoCompactPlacement.SlotMode.ARTWORK_SLOT
                && ownedMode == AutoCompactPlacement.SlotMode.ARTWORK_SLOT;
    }

    /** Fade only {@code mediaTextContainer}'s modifier when restoring an owned {@code METADATA_SLOT}. */
    static boolean shouldFadeRestoringCompactMetadataSlot(boolean compactInstalled, boolean metaReady,
                                                          boolean weatherVisible, float nativeAlpha,
                                                          AutoCompactPlacement.SlotMode ownedMode) {
        return compactInstalled && !metaReady && !weatherVisible && nativeAlpha < 1f
                && ownedMode == AutoCompactPlacement.SlotMode.METADATA_SLOT;
    }

    /** Fade {@code fullMediaContent} only if the whole body (song info + artwork) was replaced. */
    static boolean shouldFadeRestoringFullContent(boolean fullInstalled, boolean fullReady,
                                                  boolean spotify, float nativeAlpha,
                                                  FullOwnedSurface owned) {
        return fullInstalled && !fullReady && spotify && nativeAlpha < 1f
                && owned == FullOwnedSurface.CONTENT;
    }

    /** Fade {@code fullMediaArtwork} only when Main-only replaced artwork alone and a Modifier exists. */
    static boolean shouldFadeRestoringFullArtwork(boolean fullInstalled, boolean fullReady,
                                                  boolean spotify, float nativeAlpha,
                                                  FullOwnedSurface owned, int modifierIndex) {
        return modifierIndex >= 0 && fullInstalled && !fullReady && spotify && nativeAlpha < 1f
                && owned == FullOwnedSurface.ARTWORK;
    }

    /**
     * Gate expensive full-screen {@code root.draw()} transition snapshots to full-player entrances
     * so Dashboard-only transitions never allocate and draw a 16 MiB frame only to discard it.
     */
    static boolean shouldCaptureArtworkTransition(boolean fullInstalled, boolean fullActive,
                                                  boolean lastFullReady, boolean spotify,
                                                  boolean immediate, boolean animationsEnabled,
                                                  boolean fullSurfaceObserved, boolean weatherVisible) {
        return fullInstalled && fullActive && !lastFullReady && spotify && !immediate
                && animationsEnabled && fullSurfaceObserved && !weatherVisible;
    }

    /**
     * Decide whether a mounted lyric surface is visibly presented on a projected display.
     * Preserves Gearhead's named {@code "Dashboard"} virtual display and also allows non-default
     * projected displays ({@code displayId > 0 && STATE_ON}) while failing closed on default phone
     * displays, off displays, hidden/background windows, or dashboard cards covered by the full player.
     */
    public static boolean surfaceVisible(String tag, boolean attached, boolean shown,
                                         boolean windowVisible, int displayId,
                                         String displayName, boolean displayOn,
                                         boolean fullPlayerVisible) {
        if (!attached || !shown || !windowVisible || !displayOn) return false;
        if ("player-full".equals(tag)) return displayId > 0;
        if (fullPlayerVisible) return false;
        return "Dashboard".equals(displayName) || displayId > 0;
    }

    /** Refresh heavy per-view diagnostic strings on state/layout transitions or at a 1 Hz cadence. */
    static boolean shouldRefreshDiagnostics(long lastRefreshMs, long nowMs, boolean stateChanged) {
        return stateChanged || lastRefreshMs <= 0 || nowMs < lastRefreshMs
                || nowMs - lastRefreshMs >= DIAGNOSTIC_METRICS_INTERVAL_MS;
    }

    /** Prune cleared weak references and append {@code item} once if not already tracked. */
    static void rememberWeak(List<WeakReference<Object>> refs, Object item) {
        if (item == null) return;
        boolean found = false;
        for (int i = refs.size() - 1; i >= 0; i--) {
            Object existing = refs.get(i).get();
            if (existing == null) refs.remove(i);
            else if (existing == item) found = true;
        }
        if (!found) refs.add(new WeakReference<>(item));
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
