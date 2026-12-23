package com.eza.spicyex.auto;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class AutoPrototypePolicyTest {
    @Test public void shortFullPlayerRemovesProgressOnlyDuringSpotifyTakeover() {
        assertTrue(AutoPrototypePolicy.suppressFullProgress(true, true, 340));
        assertTrue(AutoPrototypePolicy.suppressFullProgress(true, true, 400));
        assertFalse(AutoPrototypePolicy.suppressFullProgress(true, true, 401));
        assertFalse(AutoPrototypePolicy.suppressFullProgress(true, true, 640));
        assertFalse(AutoPrototypePolicy.suppressFullProgress(false, true, 400));
        assertFalse(AutoPrototypePolicy.suppressFullProgress(true, false, 400));
        assertFalse(AutoPrototypePolicy.suppressFullProgress(true, true, 0));
        assertFalse(AutoPrototypePolicy.suppressFullProgress(true, true, Float.NaN));
    }
    @Test public void extraLineAloneDecidesFullSongInfoSuppression() {
        assertTrue(AutoPrototypePolicy.suppressFullSongInfo(true, true, true));
        assertFalse(AutoPrototypePolicy.suppressFullSongInfo(true, true, false));
        assertFalse(AutoPrototypePolicy.suppressFullSongInfo(false, true, true));
        assertFalse(AutoPrototypePolicy.suppressFullSongInfo(true, false, true));
    }
    @Test public void fullPlayerRequiresSyncedLyricsButStressStillExercisesTheSurface() {
        assertFalse(AutoPrototypePolicy.fullPlayerTakeover(true, false, false, true));
        assertTrue(AutoPrototypePolicy.fullPlayerTakeover(true, true, false, true));
        assertTrue(AutoPrototypePolicy.fullPlayerTakeover(true, false, true, true));
        assertFalse(AutoPrototypePolicy.fullPlayerTakeover(false, true, true, true));
        assertTrue(AutoPrototypePolicy.fullPlayerTakeover(true, false, false, false));
        assertFalse(AutoPrototypePolicy.fullPlayerTakeover(false, false, false, false));
    }
    @Test public void noFitAndPauseReleaseRestoreFullBadge() {
        AutoSurfaceReadiness surfaces = new AutoSurfaceReadiness();
        surfaces.reject("player-full", "row");
        boolean surfaceReadyFull = surfaces.allows("player-full", "row");
        assertFalse(surfaceReadyFull);
        boolean noFitTakeover = AutoPrototypePolicy.fullPlayerTakeover(surfaceReadyFull, true, false, true);
        AutoFullBadgeOwnership ownership = new AutoFullBadgeOwnership();
        ownership.enter(new Object(), true, false);
        assertFalse(ownership.suppress(noFitTakeover, true));
        AutoPrototypePolicy.PlaybackHold hold = new AutoPrototypePolicy.PlaybackHold();
        assertTrue(hold.update(true, true, 100));
        assertTrue(hold.update(true, false, 200));
        boolean pausedTakeover = AutoPrototypePolicy.fullPlayerTakeover(
                hold.update(true, false, 3200), true, false, true);
        assertFalse(ownership.suppress(pausedTakeover, true));
        ownership.exit();
    }
    @Test public void compactBadgeSuppressesOnlyWithoutWeatherToPreserveAdjacentNative() {
        boolean playerReady = true;
        assertTrue(AutoPrototypePolicy.suppressCompactBadge(playerReady, true, false));
        assertFalse(AutoPrototypePolicy.suppressCompactBadge(playerReady, true, true));
        AutoSurfaceReadiness surfaces = new AutoSurfaceReadiness();
        surfaces.reject("player", "row");
        boolean noFitPlayer = surfaces.allows("player", "row");
        assertFalse(AutoPrototypePolicy.suppressCompactBadge(noFitPlayer, true, false));
        assertFalse(AutoPrototypePolicy.suppressCompactBadge(false, true, false));
        assertFalse(AutoPrototypePolicy.suppressCompactBadge(true, false, false));
    }
    @Test public void configuredHoldCanReleaseImmediatelyOrKeepAPauseLonger() {
        AutoPrototypePolicy.PlaybackHold hold = new AutoPrototypePolicy.PlaybackHold();
        assertTrue(hold.update(true, true, 0, 0));
        assertFalse(hold.update(true, false, 100, 0));
        assertTrue(hold.update(true, true, 200, 5000));
        assertTrue(hold.update(true, false, 300, 5000));
        assertTrue(hold.update(true, false, 5299, 5000));
        assertFalse(hold.update(true, false, 5300, 5000));
    }
    @Test public void playbackClockAdvancesBetweenSamplesButPausedAndFutureSamplesDoNot() {
        assertEquals(1200, AutoPrototypePolicy.position(1000, 5000, true, 5200));
        assertEquals(1000, AutoPrototypePolicy.position(1000, 5000, false, 5200));
        assertEquals(1000, AutoPrototypePolicy.position(1000, 5000, true, 4999));
    }
    @Test public void pausedSamplesDoNotExtendThreeSecondHold() {
        AutoPrototypePolicy.PlaybackHold hold = new AutoPrototypePolicy.PlaybackHold();
        assertFalse(hold.update(true, false, 0));
        assertTrue(hold.update(true, true, 100));
        assertTrue(hold.update(true, false, 200));
        assertTrue(hold.update(true, false, 3199));
        assertFalse(hold.update(true, false, 3200));
        assertFalse(hold.update(true, false, 3300));
    }
    @Test public void resumeCancelsPauseDeadlineAndInvalidSessionReleasesImmediately() {
        AutoPrototypePolicy.PlaybackHold hold = new AutoPrototypePolicy.PlaybackHold();
        assertTrue(hold.update(true, true, 0));
        assertTrue(hold.update(true, false, 100));
        assertTrue(hold.update(true, true, 3099));
        assertTrue(hold.update(true, false, 3100));
        assertTrue(hold.update(true, false, 6099));
        assertFalse(hold.update(false, false, 6100));
        assertFalse(hold.update(true, false, 6101));
        assertTrue(hold.update(true, true, 6102));
        assertFalse(hold.update(false, true, 6103));
    }
    @Test public void repeatedDeliveryDoesNotExtendSampleLifetime() {
        long sample = 1000;
        assertTrue(AutoPrototypePolicy.fresh(sample, 8999));
        assertFalse(AutoPrototypePolicy.fresh(sample, 9000));
        assertFalse(AutoPrototypePolicy.fresh(sample, 100000));
    }
    @Test public void missingAndFutureSamplesFailClosed() {
        assertFalse(AutoPrototypePolicy.fresh(0, 100));
        assertFalse(AutoPrototypePolicy.fresh(-1, 100));
        assertFalse(AutoPrototypePolicy.fresh(101, 100));
    }
    @Test public void documentMustMatchBothGenerationAndTrack() {
        assertTrue(AutoPrototypePolicy.sameSession(4, "spotify:a", 4, "spotify:a"));
        assertFalse(AutoPrototypePolicy.sameSession(4, "spotify:a", 3, "spotify:a"));
        assertFalse(AutoPrototypePolicy.sameSession(4, "spotify:a", 4, "spotify:b"));
        assertFalse(AutoPrototypePolicy.sameSession(4, "", 4, ""));
        assertFalse(AutoPrototypePolicy.sameSession(4, null, 4, null));
    }

    @Test public void weatherCardAbsenceTrustsTheDashboardListOverOtherDispatches() {
        assertFalse(AutoPrototypePolicy.weatherCardAbsent(true, true, false, true));
        assertFalse(AutoPrototypePolicy.weatherCardAbsent(false, true, true, true));
        assertTrue(AutoPrototypePolicy.weatherCardAbsent(false, true, false, false));
        assertTrue(AutoPrototypePolicy.weatherCardAbsent(false, false, false, true));
        assertFalse(AutoPrototypePolicy.weatherCardAbsent(false, false, false, false));
    }

    @Test public void sessionValidAndPlaybackActiveNeverLetCreditOutroOverrideExpiryOrPause() {
        assertTrue(AutoPrototypePolicy.sessionValid(true, true, true, true, true));
        assertFalse(AutoPrototypePolicy.sessionValid(false, true, true, true, true));
        assertFalse(AutoPrototypePolicy.sessionValid(true, false, true, true, true));
        assertFalse(AutoPrototypePolicy.sessionValid(true, true, false, true, true));
        assertFalse(AutoPrototypePolicy.sessionValid(true, true, true, false, true));
        assertFalse(AutoPrototypePolicy.sessionValid(true, true, true, true, false));

        assertTrue(AutoPrototypePolicy.playbackActive(true, false));
        assertTrue(AutoPrototypePolicy.playbackActive(false, true));
        assertFalse(AutoPrototypePolicy.playbackActive(false, false));
    }

    @Test public void surfaceVisibleAllowsProjectedDisplaysAndHidesBackgroundDashboardBehindFullPlayer() {
        // Classic Gearhead Dashboard virtual display keeps working.
        assertTrue(AutoPrototypePolicy.surfaceVisible("weather", true, true, true, 2, "Dashboard", true, false));
        assertTrue(AutoPrototypePolicy.surfaceVisible("player", true, true, true, 2, "Dashboard", true, false));
        assertTrue(AutoPrototypePolicy.surfaceVisible(AutoSurfaceFit.TARGET_PLAYER_META, true, true, true, 2, "Dashboard", true, false));

        // Non-default projected displays with any name work when visible and not covered by full player.
        assertTrue(AutoPrototypePolicy.surfaceVisible("weather", true, true, true, 3, "ProjectionDisplay", true, false));
        assertTrue(AutoPrototypePolicy.surfaceVisible("player", true, true, true, 3, "CieloMain", true, false));
        assertTrue(AutoPrototypePolicy.surfaceVisible("player-full", true, true, true, 1, "ProjectionDisplay", true, false));
        assertTrue(AutoPrototypePolicy.surfaceVisible("player-full", true, true, true, 1, "ProjectionDisplay", true, true));

        // Background dashboard cards covered by full player or hidden window must fail closed.
        assertFalse(AutoPrototypePolicy.surfaceVisible("weather", true, true, true, 3, "ProjectionDisplay", true, true));
        assertFalse(AutoPrototypePolicy.surfaceVisible("player", true, true, true, 2, "Dashboard", true, true));
        assertFalse(AutoPrototypePolicy.surfaceVisible("weather", true, true, false, 3, "ProjectionDisplay", true, false));
        assertFalse(AutoPrototypePolicy.surfaceVisible("player", true, false, true, 3, "ProjectionDisplay", true, false));
        assertFalse(AutoPrototypePolicy.surfaceVisible("player", false, true, true, 3, "ProjectionDisplay", true, false));
        assertFalse(AutoPrototypePolicy.surfaceVisible("player", true, true, true, 3, "ProjectionDisplay", false, false));

        // Phone default display (displayId == 0) never qualifies unless explicitly named Dashboard.
        assertFalse(AutoPrototypePolicy.surfaceVisible("player", true, true, true, 0, "Built-in Screen", true, false));
        assertFalse(AutoPrototypePolicy.surfaceVisible("player-full", true, true, true, 0, "Dashboard", true, false));
    }

    @Test public void artworkTransitionCaptureGatesOutDashboardAndSkipsDashboardRoots() {
        assertTrue(AutoPrototypePolicy.shouldCaptureArtworkTransition(
                true, true, false, true, false, true, true, false));
        // Already ready, Dashboard-only (full unobserved), weather visible, immediate, or animations off -> skip.
        assertFalse(AutoPrototypePolicy.shouldCaptureArtworkTransition(
                true, true, true, true, false, true, true, false));
        assertFalse(AutoPrototypePolicy.shouldCaptureArtworkTransition(
                true, true, false, true, false, true, false, false));
        assertFalse(AutoPrototypePolicy.shouldCaptureArtworkTransition(
                true, true, false, true, false, true, true, true));
        assertFalse(AutoPrototypePolicy.shouldCaptureArtworkTransition(
                true, true, false, true, true, true, true, false));
        assertFalse(AutoPrototypePolicy.shouldCaptureArtworkTransition(
                true, true, false, true, false, false, true, false));
        assertFalse(AutoPrototypePolicy.shouldCaptureArtworkTransition(
                false, true, false, true, false, true, true, false));
        assertFalse(AutoPrototypePolicy.shouldCaptureArtworkTransition(
                true, false, false, true, false, true, true, false));

        assertTrue(AutoArtworkTransition.shouldCaptureRoot(true, 1, "ProjectionDisplay", 1280, 720));
        assertFalse(AutoArtworkTransition.shouldCaptureRoot(true, 2, "Dashboard", 1280, 720));
        assertFalse(AutoArtworkTransition.shouldCaptureRoot(true, 0, "Built-in Screen", 1080, 2400));
        assertFalse(AutoArtworkTransition.shouldCaptureRoot(false, 1, "ProjectionDisplay", 1280, 720));
        assertFalse(AutoArtworkTransition.shouldCaptureRoot(true, 1, "ProjectionDisplay", 0, 720));
    }

    @Test public void rememberWeakPrunesClearedReferencesAndDeduplicatesLiveScopes() {
        List<WeakReference<Object>> refs = new ArrayList<>();
        Object liveA = new Object();
        Object liveB = new Object();
        refs.add(new WeakReference<>(null));
        refs.add(new WeakReference<>(liveA));
        refs.add(new WeakReference<>(null));

        AutoPrototypePolicy.rememberWeak(refs, liveA);
        assertEquals(1, refs.size());
        assertSame(liveA, refs.get(0).get());

        refs.add(new WeakReference<>(null));
        AutoPrototypePolicy.rememberWeak(refs, liveB);
        assertEquals(2, refs.size());
        assertSame(liveA, refs.get(0).get());
        assertSame(liveB, refs.get(1).get());

        AutoPrototypePolicy.rememberWeak(refs, null);
        assertEquals(2, refs.size());
    }

    @Test public void diagnosticsRefreshCadenceRunsOnTransitionsAndAtOneHertz() {
        assertTrue(AutoPrototypePolicy.shouldRefreshDiagnostics(0, 1000, false));
        assertFalse(AutoPrototypePolicy.shouldRefreshDiagnostics(1000, 1100, false));
        assertFalse(AutoPrototypePolicy.shouldRefreshDiagnostics(1000, 1999, false));
        assertTrue(AutoPrototypePolicy.shouldRefreshDiagnostics(1000, 2000, false));
        assertTrue(AutoPrototypePolicy.shouldRefreshDiagnostics(1000, 1100, true));
        assertTrue(AutoPrototypePolicy.shouldRefreshDiagnostics(1000, 900, false));
    }
}
