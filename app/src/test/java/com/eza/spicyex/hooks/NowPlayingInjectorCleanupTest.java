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

    @Test
    public void selectSmallArtIndexPrefersConstraintAnchorThenSquareImageBeforeTrackInfo() {
        boolean[] isImage = {true, false, true, true};
        int[] widths = {144, 0, 144, 80};
        int[] heights = {144, -2, 144, 40};

        // Explicit startToEnd constraint anchor wins when present.
        assertEquals(2, NowPlayingInjector.selectSmallArtIndex(
                2, 1, isImage, widths, heights, 96, 216));

        // Without anchor (e.g. obfuscated ConstraintLayout fields), square ImageView before
        // trackInfoView is selected.
        assertEquals(0, NowPlayingInjector.selectSmallArtIndex(
                -1, 1, isImage, widths, heights, 96, 216));

        // Non-square / out-of-range ImageViews are rejected.
        boolean[] nonSquare = {true, false};
        assertEquals(-1, NowPlayingInjector.selectSmallArtIndex(
                -1, 1, nonSquare, new int[]{144, 0}, new int[]{100, -2}, 96, 216));
        assertEquals(-1, NowPlayingInjector.selectSmallArtIndex(
                -1, 1, nonSquare, new int[]{40, 0}, new int[]{40, -2}, 96, 216));
    }

    @Test
    public void nowPlayingActivityUsesImmediateInjectionScheduleAndAnimatedEntry() {
        String npvName = "com.spotify.nowplaying.musicinstallation.NowPlayingActivity";
        String mainName = "com.spotify.music.MainActivity";
        assertTrue(NowPlayingInjector.isNowPlayingActivityName(npvName));
        assertFalse(NowPlayingInjector.isNowPlayingActivityName(mainName));
        assertFalse(NowPlayingInjector.isNowPlayingActivityName(null));
        assertEquals(0L, NowPlayingInjector.retryDelaysForActivity(npvName)[0]);
        assertEquals(700L, NowPlayingInjector.retryDelaysForActivity(mainName)[0]);
        assertEquals(0L, NowPlayingInjector.alignmentDelaysForActivity(npvName)[0]);
        assertEquals(500L, NowPlayingInjector.alignmentDelaysForActivity(mainName)[0]);
        assertTrue(NowPlayingLyricController.shouldAnimateTheaterEntryOnStart(true, true, true));
        assertFalse(NowPlayingLyricController.shouldAnimateTheaterEntryOnStart(true, false, true));
        assertFalse(NowPlayingLyricController.shouldAnimateTheaterEntryOnStart(false, true, true));
        assertFalse(NowPlayingLyricController.shouldAnimateTheaterEntryOnStart(true, true, false));

        // Fast media discovery while carousel cover/video has not bound yet (32ms vs 250ms settle).
        assertEquals(NowPlayingLyricController.THEATER_MEDIA_NONE_RETRY_MS,
                NowPlayingLyricController.theaterMediaRetryIntervalMs(
                        NowPlayingArtworkTargetResolver.TheaterMediaKind.NONE));
        assertEquals(NowPlayingLyricController.THEATER_MEDIA_SETTLE_RETRY_MS,
                NowPlayingLyricController.theaterMediaRetryIntervalMs(
                        NowPlayingArtworkTargetResolver.TheaterMediaKind.COVER));
        assertEquals(NowPlayingLyricController.THEATER_MEDIA_SETTLE_RETRY_MS,
                NowPlayingLyricController.theaterMediaRetryIntervalMs(
                        NowPlayingArtworkTargetResolver.TheaterMediaKind.CANVAS_PORTRAIT));

        // Suppress fleeting 1-line card/note flashes while expanded Theater settles on entry,
        // then allow fallback once settle checks finish (even if geometry never becomes ready
        // on a retained detached/reparented host) or in 1-line collapsed mode.
        assertTrue(NowPlayingLyricController.shouldSuppressLiveCardWhileTheaterSettling(
                true, true, true, false,
                NowPlayingArtworkTargetResolver.TheaterMediaKind.NONE, true, 0));
        assertTrue(NowPlayingLyricController.shouldSuppressLiveCardWhileTheaterSettling(
                true, true, true, false,
                NowPlayingArtworkTargetResolver.TheaterMediaKind.NONE, false, 4));
        assertFalse("unavailable geometry must fall back to live card once settle budget is exhausted",
                NowPlayingLyricController.shouldSuppressLiveCardWhileTheaterSettling(
                        true, true, true, false,
                        NowPlayingArtworkTargetResolver.TheaterMediaKind.NONE, false, 0));
        assertFalse("unavailable geometry with stale non-NONE media must also fall back once exhausted",
                NowPlayingLyricController.shouldSuppressLiveCardWhileTheaterSettling(
                        true, true, true, false,
                        NowPlayingArtworkTargetResolver.TheaterMediaKind.COVER, false, 0));
        assertTrue(NowPlayingLyricController.shouldSuppressLiveCardWhileTheaterSettling(
                true, true, true, true,
                NowPlayingArtworkTargetResolver.TheaterMediaKind.NONE, false, 4));
        assertTrue(NowPlayingLyricController.shouldSuppressLiveCardWhileTheaterSettling(
                true, true, true, true,
                NowPlayingArtworkTargetResolver.TheaterMediaKind.NONE, true, 0));
        assertFalse(NowPlayingLyricController.shouldSuppressLiveCardWhileTheaterSettling(
                true, true, true, true,
                NowPlayingArtworkTargetResolver.TheaterMediaKind.NONE, false, 0));
        assertFalse(NowPlayingLyricController.shouldSuppressLiveCardWhileTheaterSettling(
                true, false, true, false,
                NowPlayingArtworkTargetResolver.TheaterMediaKind.NONE, true, 16));
        assertFalse(NowPlayingLyricController.shouldSuppressLiveCardWhileTheaterSettling(
                true, true, true, true,
                NowPlayingArtworkTargetResolver.TheaterMediaKind.AMBIGUOUS, false, 16));
    }

    @Test
    public void retainedHostResumeWithUnavailableGeometryFallsBackToLiveCardWhenSettleExhausts() {
        // Simulate stop() -> start() on a retained controller whose overlay detached or reparented:
        // start() arms dirty=true and 16 fast 32ms settle checks while geometry remains unavailable.
        boolean dirty = true;
        int checks = NowPlayingLyricController.THEATER_MEDIA_START_SETTLE_CHECKS;
        NowPlayingArtworkTargetResolver.TheaterMediaKind media =
                NowPlayingArtworkTargetResolver.TheaterMediaKind.NONE;
        boolean geometryReady = false;

        // First frame clears dirty and still suppresses while settle checks remain.
        dirty = false;
        assertEquals(NowPlayingArtworkTargetResolver.ActiveSurface.LIVE_CARD,
                NowPlayingArtworkTargetResolver.selectActiveSurface(
                        false, true, true, geometryReady, false, true, media, 0, 90));
        assertTrue(NowPlayingLyricController.shouldSuppressLiveCardWhileTheaterSettling(
                true, true, true, geometryReady, media, dirty, checks));
        assertEquals(NowPlayingLyricController.THEATER_MEDIA_NONE_RETRY_MS,
                NowPlayingLyricController.theaterMediaRetryIntervalMs(media));

        // Drain the settle budget while geometry stays unavailable.
        while (checks > 0) {
            checks--;
        }
        assertFalse("retained-host resume must allow live-card fallback once settle checks exhaust",
                NowPlayingLyricController.shouldSuppressLiveCardWhileTheaterSettling(
                        true, true, true, geometryReady, media, dirty, checks));

        // Only a positively identified same-bounds portrait Canvas handoff preserves CANVAS_FULL
        // without clearing; landscape replacement (changed bounds), unknown bounds, or non-Canvas
        // tracked kinds must clear synchronously before draw.
        assertTrue(NowPlayingInjector.isMatchingPortraitCanvasHandoff(
                NowPlayingArtworkTargetResolver.TheaterMediaKind.CANVAS_PORTRAIT, true, false));
        assertFalse("landscape or resized video replacing Canvas must clear before draw",
                NowPlayingInjector.isMatchingPortraitCanvasHandoff(
                        NowPlayingArtworkTargetResolver.TheaterMediaKind.CANVAS_PORTRAIT, true, true));
        assertFalse("unknown video bounds must clear before draw",
                NowPlayingInjector.isMatchingPortraitCanvasHandoff(
                        NowPlayingArtworkTargetResolver.TheaterMediaKind.CANVAS_PORTRAIT, false, false));
        assertFalse("cover-to-video transition must always clear before draw",
                NowPlayingInjector.isMatchingPortraitCanvasHandoff(
                        NowPlayingArtworkTargetResolver.TheaterMediaKind.COVER, true, false));
        assertFalse("landscape video layout change must always clear before draw",
                NowPlayingInjector.isMatchingPortraitCanvasHandoff(
                        NowPlayingArtworkTargetResolver.TheaterMediaKind.VIDEO_LANDSCAPE, true, false));
    }

    private static final class FakeVideoObserverHost implements NowPlayingInjector.CachedVideoObserverHost {
        boolean activeCachedVideo;
        boolean cachedVideoBoundsChanged;
        boolean detachedTrackedView;
        boolean observedGroupChanged;
        boolean activeVideoInSubtree;
        boolean activeVideoBoundsChangedInSubtree;
        boolean invalidated;
        boolean theaterNotified;
        boolean theaterVideoEscalated;
        final List<Boolean> theaterNotifications = new ArrayList<>();
        final List<NowPlayingArtworkTargetResolver.Kind> artworkNotifications = new ArrayList<>();

        @Override public boolean hasActiveCachedVideo() { return activeCachedVideo; }
        @Override public boolean hasCachedVideoBoundsChanged() { return cachedVideoBoundsChanged; }
        @Override public boolean hasDetachedTrackedView() { return detachedTrackedView; }
        @Override public boolean hasObservedGroupChanged() { return observedGroupChanged; }
        @Override public boolean hasActiveVideoInSubtree() { return activeVideoInSubtree; }
        @Override public boolean hasActiveVideoBoundsChangedInSubtree() { return activeVideoBoundsChangedInSubtree; }
        @Override public void markInvalidated() { invalidated = true; }
        @Override public void notifyArtworkInvalidated(NowPlayingArtworkTargetResolver.Kind kind) {
            artworkNotifications.add(kind);
        }
        @Override public void notifyTheaterInvalidated(boolean videoAppeared) {
            if (theaterNotified && (!videoAppeared || theaterVideoEscalated)) return;
            theaterNotified = true;
            if (videoAppeared) theaterVideoEscalated = true;
            theaterNotifications.add(videoAppeared);
        }
    }

    @Test
    public void cachedVideoObserverClearsSynchronouslyOnReplacementLandscapeVideoWithoutChildCountChange() {
        // Active portrait Canvas: cached video view is hidden/removed and replaced by a newly
        // inflated 16:9 landscape video (same parent childCount -> observedGroupChanged=false on
        // preDraw, activeCachedVideo=false). Both onGlobalLayout and onPreDraw must validate the
        // live subtree and emit videoAppeared=true synchronously before draw.
        FakeVideoObserverHost host = new FakeVideoObserverHost();
        NowPlayingInjector.CachedVideoObserverState observer =
                new NowPlayingInjector.CachedVideoObserverState(
                        NowPlayingArtworkTargetResolver.Kind.CANVAS, host);
        observer.updateTrackedTheater(
                NowPlayingArtworkTargetResolver.TheaterMediaKind.CANVAS_PORTRAIT, true);

        // Steady-state playing portrait Canvas: O(1) no-op.
        host.activeCachedVideo = true;
        host.activeVideoInSubtree = true;
        observer.onGlobalLayout();
        observer.onPreDraw();
        assertFalse(host.invalidated);
        assertTrue(host.theaterNotifications.isEmpty());

        // Cached Canvas video disappears and a new 16:9 landscape video replaces it without a
        // child-count change (observedGroupChanged=false).
        host.activeCachedVideo = false;
        host.activeVideoInSubtree = true;
        host.activeVideoBoundsChangedInSubtree = true;
        observer.onGlobalLayout();
        assertTrue(host.invalidated);
        assertEquals(1, host.theaterNotifications.size());
        assertTrue("replacement landscape video must clear CANVAS_FULL synchronously before draw",
                host.theaterNotifications.get(0));

        // Same sequence verified through onPreDraw alone.
        FakeVideoObserverHost preDrawHost = new FakeVideoObserverHost();
        NowPlayingInjector.CachedVideoObserverState preDrawObserver =
                new NowPlayingInjector.CachedVideoObserverState(
                        NowPlayingArtworkTargetResolver.Kind.CANVAS, preDrawHost);
        preDrawObserver.updateTrackedTheater(
                NowPlayingArtworkTargetResolver.TheaterMediaKind.CANVAS_PORTRAIT, true);
        preDrawHost.activeCachedVideo = false;
        preDrawHost.activeVideoInSubtree = true;
        preDrawHost.activeVideoBoundsChangedInSubtree = true;
        preDrawObserver.onPreDraw();
        assertTrue(preDrawHost.invalidated);
        assertEquals(1, preDrawHost.theaterNotifications.size());
        assertTrue(preDrawHost.theaterNotifications.get(0));
    }

    @Test
    public void cachedVideoObserverDistinguishesMatchingPortraitHandoffFromMismatchedSubtreeVideo() {
        // 1) Buffering Canvas (Kind.NONE): cached VideoSurfaceView flips VISIBLE at matching
        // portrait bounds with no mismatched video in subtree -> preserves CANVAS_FULL (false).
        FakeVideoObserverHost handoffHost = new FakeVideoObserverHost();
        NowPlayingInjector.CachedVideoObserverState handoffObserver =
                new NowPlayingInjector.CachedVideoObserverState(
                        NowPlayingArtworkTargetResolver.Kind.NONE, handoffHost);
        handoffObserver.updateTrackedTheater(
                NowPlayingArtworkTargetResolver.TheaterMediaKind.CANVAS_PORTRAIT, true);
        handoffHost.activeCachedVideo = true;
        handoffHost.cachedVideoBoundsChanged = false;
        handoffHost.activeVideoInSubtree = true;
        handoffHost.activeVideoBoundsChangedInSubtree = false;
        handoffObserver.onPreDraw();
        assertTrue(handoffHost.invalidated);
        assertEquals(1, handoffHost.theaterNotifications.size());
        assertFalse("matching portrait Canvas handoff keeps CANVAS_FULL without blinking",
                handoffHost.theaterNotifications.get(0));

        // If a mismatched landscape video then appears before rebuild, false -> true escalates.
        handoffHost.activeVideoBoundsChangedInSubtree = true;
        handoffObserver.onPreDraw();
        assertEquals(2, handoffHost.theaterNotifications.size());
        assertTrue("subsequent mismatched video must escalate false -> true",
                handoffHost.theaterNotifications.get(1));

        // 2) Buffering Canvas (Kind.NONE): cached video becomes active at matching bounds, but a
        // newly added mismatched landscape video also exists in the live subtree -> must emit true.
        FakeVideoObserverHost mixedHost = new FakeVideoObserverHost();
        NowPlayingInjector.CachedVideoObserverState mixedObserver =
                new NowPlayingInjector.CachedVideoObserverState(
                        NowPlayingArtworkTargetResolver.Kind.NONE, mixedHost);
        mixedObserver.updateTrackedTheater(
                NowPlayingArtworkTargetResolver.TheaterMediaKind.CANVAS_PORTRAIT, true);
        mixedHost.activeCachedVideo = true;
        mixedHost.cachedVideoBoundsChanged = false;
        mixedHost.activeVideoInSubtree = true;
        mixedHost.activeVideoBoundsChangedInSubtree = true;
        mixedObserver.onGlobalLayout();
        assertTrue(mixedHost.invalidated);
        assertEquals(1, mixedHost.theaterNotifications.size());
        assertTrue("live subtree landscape mismatch must override cached-only match",
                mixedHost.theaterNotifications.get(0));

        // 3) Buffering Canvas (Kind.NONE): untracked container replacement with identical child
        // count (caught via identity hash in observedGroupChanged, or detached backdrop image) ->
        // emits videoAppeared=true synchronously before draw.
        FakeVideoObserverHost replaceHost = new FakeVideoObserverHost();
        NowPlayingInjector.CachedVideoObserverState replaceObserver =
                new NowPlayingInjector.CachedVideoObserverState(
                        NowPlayingArtworkTargetResolver.Kind.NONE, replaceHost);
        replaceObserver.updateTrackedTheater(
                NowPlayingArtworkTargetResolver.TheaterMediaKind.CANVAS_PORTRAIT, true);
        replaceHost.observedGroupChanged = true;
        replaceHost.activeVideoInSubtree = true;
        replaceHost.activeVideoBoundsChangedInSubtree = true;
        replaceObserver.onGlobalLayout();
        assertTrue(replaceHost.invalidated);
        assertEquals(1, replaceHost.theaterNotifications.size());
        assertTrue(replaceHost.theaterNotifications.get(0));

        // 4) Playing Canvas stalls/hides with NO replacement video in subtree -> emits false so
        // next frame keeps CANVAS_PORTRAIT via the backdrop image with zero blink.
        FakeVideoObserverHost stallHost = new FakeVideoObserverHost();
        NowPlayingInjector.CachedVideoObserverState stallObserver =
                new NowPlayingInjector.CachedVideoObserverState(
                        NowPlayingArtworkTargetResolver.Kind.CANVAS, stallHost);
        stallObserver.updateTrackedTheater(
                NowPlayingArtworkTargetResolver.TheaterMediaKind.CANVAS_PORTRAIT, true);
        stallHost.activeCachedVideo = false;
        stallHost.activeVideoInSubtree = false;
        stallObserver.onPreDraw();
        assertTrue(stallHost.invalidated);
        assertEquals(1, stallHost.theaterNotifications.size());
        assertFalse(stallHost.theaterNotifications.get(0));
    }

    private static final class FakeBitmap {
        final String id;
        boolean recycled;

        FakeBitmap(String id) {
            this.id = id;
        }

        void recycle() {
            recycled = true;
        }
    }

    private static final class FakeDrawable {
        final FakeBitmap bitmap;

        FakeDrawable(FakeBitmap bitmap) {
            this.bitmap = bitmap;
        }
    }

    private static final class FakeConversionHost
            implements NowPlayingInjector.ConversionHost<FakeDrawable, FakeBitmap> {
        boolean coverPresent = true;
        boolean coverHidden;
        int applyCoverCalls;
        boolean lastCoverAnimate;
        boolean smallArtAttached = true;
        boolean smallArtVisible;
        int smallArtVisibilityChanges;
        boolean lastSmallArtAnimate;
        boolean preDrawGuardAttached;
        boolean fullBleedClipEnabled;
        FakeDrawable smallArtDrawable;
        FakeBitmap coverBitmap;
        int installBitmapCalls;

        @Override public boolean hasCover() { return coverPresent; }

        @Override public void applyCoverHidden(boolean hidden, boolean animate) {
            coverHidden = hidden;
            lastCoverAnimate = animate;
            applyCoverCalls++;
        }

        @Override public boolean hasSmallArt() { return smallArtAttached; }

        @Override public boolean isSmallArtVisible() { return smallArtVisible; }

        @Override public void setSmallArtVisible(boolean visible, boolean animate) {
            smallArtVisible = visible;
            lastSmallArtAnimate = animate;
            smallArtVisibilityChanges++;
        }

        @Override public void attachSmallArtPreDrawGuard() { preDrawGuardAttached = true; }

        @Override public void detachSmallArtPreDrawGuard() { preDrawGuardAttached = false; }

        @Override public void ensureSmallArtOutline() {}

        @Override public FakeDrawable currentSmallArtDrawable() { return smallArtDrawable; }

        @Override public FakeBitmap drawableBitmap(FakeDrawable drawable) { return drawable.bitmap; }

        @Override public boolean isBitmapRecycled(FakeBitmap bitmap) { return bitmap.recycled; }

        @Override public FakeBitmap currentCoverBitmap() { return coverBitmap; }

        @Override public void clearSmallArtDrawable() { smallArtDrawable = null; }

        @Override public void clearSmallArtDrawableIfMatches(FakeDrawable expected) {
            // Mirrors footerSmallArtRef.get() — clears even if smallArt is currently detached.
            if (smallArtDrawable == expected) smallArtDrawable = null;
        }

        @Override public FakeDrawable installSmallArtBitmap(FakeBitmap bitmap) {
            installBitmapCalls++;
            smallArtDrawable = new FakeDrawable(bitmap);
            return smallArtDrawable;
        }

        @Override public void applyFullBleedClip(boolean enabled) {
            fullBleedClipEnabled = enabled;
        }
    }

    @Test
    public void steadyCoverHiddenFramesDoNotCancelInFlightAnimation() {
        FakeConversionHost host = new FakeConversionHost();
        NowPlayingInjector.TheaterConversionState<FakeDrawable, FakeBitmap> state =
                new NowPlayingInjector.TheaterConversionState<>(host);
        FakeBitmap trackA = new FakeBitmap("track-A");
        host.coverBitmap = trackA;

        // First frame enters takeover with 260ms cover animation + footer layout transition.
        state.setVideoLayoutConverted(true, false, true);
        assertTrue(host.coverHidden);
        assertTrue(host.lastCoverAnimate);
        assertEquals(1, host.applyCoverCalls);
        assertTrue(host.smallArtVisible);
        assertTrue(host.lastSmallArtAnimate);
        assertEquals(1, host.smallArtVisibilityChanges);
        assertEquals(1, host.installBitmapCalls);

        // Steady frames keep calling the idempotent boundary without cancelling cover animation
        // or re-installing drawables.
        for (int i = 0; i < 10; i++) {
            state.setVideoLayoutConverted(true, false, false);
        }
        assertEquals(1, host.applyCoverCalls);
        assertEquals(1, host.smallArtVisibilityChanges);
        assertEquals(1, host.installBitmapCalls);
        assertTrue(host.lastCoverAnimate);

        // Collapsing flips desired state and applies cleanly.
        state.setVideoLayoutConverted(false, true, true);
        assertFalse(host.coverHidden);
        assertTrue(host.lastCoverAnimate);
        assertEquals(2, host.applyCoverCalls);
        assertFalse(host.smallArtVisible);
        assertFalse(host.preDrawGuardAttached);
    }

    @Test
    public void theaterDetachAndSameTurnReattachRestoresConversionAndFallbackArt() {
        FakeConversionHost host = new FakeConversionHost();
        NowPlayingInjector.TheaterConversionState<FakeDrawable, FakeBitmap> state =
                new NowPlayingInjector.TheaterConversionState<>(host);
        FakeBitmap metadataFallback = new FakeBitmap("track-A-meta");

        // Active COVER_THEATER with metadata fallback artwork.
        state.setVideoLayoutConverted(true, false, true);
        state.setSmallArtFallback(metadataFallback);
        state.setFullBleedClipEnabled(true);
        assertTrue(host.coverHidden);
        assertTrue(host.smallArtVisible);
        assertTrue(host.preDrawGuardAttached);
        assertTrue(host.fullBleedClipEnabled);
        assertSame(metadataFallback, host.smallArtDrawable.bitmap);

        // Same-turn theaterView detach resets host binding without controller.stop().
        state.onTheaterDetached();
        host.coverPresent = false;
        state.onCoverChanged(false);
        assertFalse(host.coverHidden);
        assertFalse(host.smallArtVisible);
        assertFalse(host.preDrawGuardAttached);
        assertFalse(host.fullBleedClipEnabled);
        assertEquals(null, host.smallArtDrawable);

        // Reattach and next frame on the same track re-binds cover and calls the authoritative
        // binding boundary again.
        host.coverPresent = true;
        state.onCoverChanged(true);
        state.setVideoLayoutConverted(true, false, false);
        state.setSmallArtFallback(metadataFallback);
        state.setFullBleedClipEnabled(true);

        assertTrue(host.coverHidden);
        assertTrue(host.smallArtVisible);
        assertTrue(host.preDrawGuardAttached);
        assertTrue(host.fullBleedClipEnabled);
        assertSame(metadataFallback, host.smallArtDrawable.bitmap);
    }

    @Test
    public void stopAndRecycleNeverLeaveRecycledFallbackDrawableInSmallArt() {
        FakeConversionHost host = new FakeConversionHost();
        NowPlayingInjector.TheaterConversionState<FakeDrawable, FakeBitmap> state =
                new NowPlayingInjector.TheaterConversionState<>(host);
        FakeBitmap trackA = new FakeBitmap("track-A-meta");
        FakeBitmap trackB = new FakeBitmap("track-B-meta");

        // Order A (controller.stop() order): clear fallback before recycling, even if smallArt detached.
        state.setVideoLayoutConverted(true, false, false);
        state.setSmallArtFallback(trackA);
        assertSame(trackA, host.smallArtDrawable.bitmap);
        host.smallArtAttached = false;
        state.setSmallArtFallback(null);
        assertEquals("fallback must detach from retained ImageView before bitmap.recycle()",
                null, host.smallArtDrawable);
        trackA.recycle();
        state.setVideoLayoutConverted(false, true, false);

        // Resume on Track B with fresh artwork.
        host.smallArtAttached = true;
        state.setVideoLayoutConverted(true, false, false);
        state.setSmallArtFallback(trackB);
        assertSame(trackB, host.smallArtDrawable.bitmap);

        // Order B (defensive deactivation-first order): deactivation itself detaches owned drawable.
        state.setVideoLayoutConverted(false, true, false);
        assertEquals(null, host.smallArtDrawable);
        trackB.recycle();
        state.setSmallArtFallback(null);

        // Order C (external recycled drawable left in smallArt): stripped and replaced on re-entry.
        FakeBitmap staleExternal = new FakeBitmap("stale-external");
        staleExternal.recycle();
        host.smallArtDrawable = new FakeDrawable(staleExternal);
        FakeBitmap trackC = new FakeBitmap("track-C-meta");
        state.setVideoLayoutConverted(true, false, false);
        state.setSmallArtFallback(trackC);
        assertSame(trackC, host.smallArtDrawable.bitmap);
    }

    @Test
    public void collapseTrackChangeReexpandReplacesStaleArtAndPreservesSpotifyOwnBitmap() {
        FakeConversionHost host = new FakeConversionHost();
        NowPlayingInjector.TheaterConversionState<FakeDrawable, FakeBitmap> state =
                new NowPlayingInjector.TheaterConversionState<>(host);
        FakeBitmap trackA = new FakeBitmap("track-A");
        FakeBitmap trackB = new FakeBitmap("track-B");

        // Track A in takeover uses fallback.
        state.setVideoLayoutConverted(true, false, false);
        state.setSmallArtFallback(trackA);
        assertSame(trackA, host.smallArtDrawable.bitmap);

        // Collapse clears fallback ownership + drawable; Track B re-expands with fresh Track B art.
        state.setVideoLayoutConverted(false, true, true);
        assertEquals(null, host.smallArtDrawable);
        state.setVideoLayoutConverted(true, false, true);
        state.setSmallArtFallback(trackB);
        assertSame(trackB, host.smallArtDrawable.bitmap);

        // When Spotify's own binder loads a fresh non-recycled bitmap, fallback must not overwrite it.
        FakeBitmap spotifyNative = new FakeBitmap("spotify-native-C");
        host.smallArtDrawable = new FakeDrawable(spotifyNative);
        state.setSmallArtFallback(trackB);
        assertSame(spotifyNative, host.smallArtDrawable.bitmap);
    }

    @Test
    public void coverContainerDetachAndRebindWhileConvertedHidesNewCoverImmediately() {
        FakeConversionHost host = new FakeConversionHost();
        NowPlayingInjector.TheaterConversionState<FakeDrawable, FakeBitmap> state =
                new NowPlayingInjector.TheaterConversionState<>(host);

        state.setVideoLayoutConverted(true, false, true);
        assertEquals(1, host.applyCoverCalls);
        assertTrue(host.lastCoverAnimate);

        // Cover view detaches (e.g. carousel recycle) while conversion stays active.
        host.coverPresent = false;
        host.coverHidden = false;
        state.onCoverChanged(false);

        // New cover view binds: hidden immediately (animate=false) with zero flash.
        host.coverPresent = true;
        state.onCoverChanged(true);
        assertTrue(host.coverHidden);
        assertFalse(host.lastCoverAnimate);
        assertEquals(2, host.applyCoverCalls);
    }
}
