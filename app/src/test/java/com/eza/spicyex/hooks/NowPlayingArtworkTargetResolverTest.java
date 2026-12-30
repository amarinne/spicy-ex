package com.eza.spicyex.hooks;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

public class NowPlayingArtworkTargetResolverTest {
    @Test
    public void uniqueCoverAllowsArtworkButCanvasAlwaysFallsBack() {
        NowPlayingArtworkTargetResolver.Candidate cover = cover(10, 20, 210, 220);
        NowPlayingArtworkTargetResolver.Resolution coverResolution =
                NowPlayingArtworkTargetResolver.resolve(Collections.singletonList(cover));

        assertEquals(NowPlayingArtworkTargetResolver.Kind.COVER, coverResolution.kind);
        assertEquals(NowPlayingArtworkTargetResolver.OpenAction.ARTWORK,
                NowPlayingArtworkTargetResolver.openAction("Artwork", coverResolution));
        assertEquals(NowPlayingArtworkTargetResolver.OpenAction.FULLSCREEN,
                NowPlayingArtworkTargetResolver.openAction("Fullscreen", coverResolution));

        NowPlayingArtworkTargetResolver.Resolution canvas = NowPlayingArtworkTargetResolver.resolve(
                Arrays.asList(cover, new NowPlayingArtworkTargetResolver.Candidate(true, 0, 0, 200, 200)));
        assertEquals(NowPlayingArtworkTargetResolver.Kind.CANVAS, canvas.kind);
        assertEquals(NowPlayingArtworkTargetResolver.OpenAction.FULLSCREEN,
                NowPlayingArtworkTargetResolver.openAction("Artwork", canvas));
    }

    @Test
    public void distinctCoversAreAmbiguousButDuplicateBoundsAreOneTarget() {
        assertEquals(NowPlayingArtworkTargetResolver.Kind.AMBIGUOUS,
                NowPlayingArtworkTargetResolver.resolve(Arrays.asList(
                        cover(0, 0, 200, 200), cover(220, 0, 420, 200))).kind);
        assertEquals(NowPlayingArtworkTargetResolver.Kind.COVER,
                NowPlayingArtworkTargetResolver.resolve(Arrays.asList(
                        cover(0, 0, 200, 200), cover(0, 0, 200, 200))).kind);
    }

    @Test
    public void trackChangeMatrixIsEdgeTriggeredAndStayAware() {
        assertEquals(NowPlayingArtworkTargetResolver.TrackChangeAction.CLOSE_ARTWORK,
                NowPlayingArtworkTargetResolver.trackChangeAction(true, false,
                        NowPlayingArtworkTargetResolver.Kind.COVER,
                        NowPlayingArtworkTargetResolver.Kind.COVER));
        assertEquals(NowPlayingArtworkTargetResolver.TrackChangeAction.KEEP_ARTWORK,
                NowPlayingArtworkTargetResolver.trackChangeAction(true, true,
                        NowPlayingArtworkTargetResolver.Kind.COVER,
                        NowPlayingArtworkTargetResolver.Kind.COVER));
        assertEquals(NowPlayingArtworkTargetResolver.TrackChangeAction.TRANSFER_FULLSCREEN,
                NowPlayingArtworkTargetResolver.trackChangeAction(true, true,
                        NowPlayingArtworkTargetResolver.Kind.COVER,
                        NowPlayingArtworkTargetResolver.Kind.CANVAS));
        assertEquals(NowPlayingArtworkTargetResolver.TrackChangeAction.NONE,
                NowPlayingArtworkTargetResolver.trackChangeAction(true, true,
                        NowPlayingArtworkTargetResolver.Kind.CANVAS,
                        NowPlayingArtworkTargetResolver.Kind.CANVAS));
        assertEquals(NowPlayingArtworkTargetResolver.TrackChangeAction.CLOSE_ARTWORK,
                NowPlayingArtworkTargetResolver.trackChangeAction(true, true,
                        NowPlayingArtworkTargetResolver.Kind.COVER,
                        NowPlayingArtworkTargetResolver.Kind.NONE));
    }

    @Test
    public void firstUnavailableAfterCoverArmsBoundedGraceWithoutTrackChange() {
        NowPlayingArtworkTargetResolver.UnavailableGrace first =
                NowPlayingArtworkTargetResolver.unavailableGrace(
                        NowPlayingArtworkTargetResolver.Kind.COVER,
                        NowPlayingArtworkTargetResolver.Kind.NONE, false, 0);
        assertTrue(first.defer);
        assertEquals(2, first.retriesRemaining);
        NowPlayingArtworkTargetResolver.UnavailableGrace second =
                NowPlayingArtworkTargetResolver.unavailableGrace(
                        NowPlayingArtworkTargetResolver.Kind.COVER,
                        NowPlayingArtworkTargetResolver.Kind.AMBIGUOUS,
                        first.armed, first.retriesRemaining);
        NowPlayingArtworkTargetResolver.UnavailableGrace third =
                NowPlayingArtworkTargetResolver.unavailableGrace(
                        NowPlayingArtworkTargetResolver.Kind.COVER,
                        NowPlayingArtworkTargetResolver.Kind.NONE,
                        second.armed, second.retriesRemaining);
        NowPlayingArtworkTargetResolver.UnavailableGrace exhausted =
                NowPlayingArtworkTargetResolver.unavailableGrace(
                        NowPlayingArtworkTargetResolver.Kind.COVER,
                        NowPlayingArtworkTargetResolver.Kind.NONE,
                        third.armed, third.retriesRemaining);
        assertTrue(second.defer);
        assertTrue(third.defer);
        assertFalse(exhausted.defer);
    }

    @Test
    public void pendingCanvasTransferIsTrackAndSettleAware() {
        assertEquals(NowPlayingArtworkTargetResolver.PendingCanvasAction.CANCEL,
                NowPlayingArtworkTargetResolver.pendingCanvasAction(
                        true, "A", "B", false, 10, 400,
                        NowPlayingArtworkTargetResolver.Kind.CANVAS));
        assertEquals(NowPlayingArtworkTargetResolver.PendingCanvasAction.LAUNCH_FULLSCREEN,
                NowPlayingArtworkTargetResolver.pendingCanvasAction(
                        true, "A", "B", true, 10, 400,
                        NowPlayingArtworkTargetResolver.Kind.NONE));
        assertEquals(NowPlayingArtworkTargetResolver.PendingCanvasAction.WAIT,
                NowPlayingArtworkTargetResolver.pendingCanvasAction(
                        true, "A", "A", true, 399, 400,
                        NowPlayingArtworkTargetResolver.Kind.CANVAS));
        assertEquals(NowPlayingArtworkTargetResolver.PendingCanvasAction.LAUNCH_FULLSCREEN,
                NowPlayingArtworkTargetResolver.pendingCanvasAction(
                        true, "A", "A", true, 400, 400,
                        NowPlayingArtworkTargetResolver.Kind.CANVAS));
        assertEquals(NowPlayingArtworkTargetResolver.PendingCanvasAction.CANCEL,
                NowPlayingArtworkTargetResolver.pendingCanvasAction(
                        true, "A", "A", true, 400, 400,
                        NowPlayingArtworkTargetResolver.Kind.COVER));
    }

    @Test
    public void theaterMediaClassifiesCoverCanvasLandscapeAndAmbiguousSafely() {
        // Unique square cover -> COVER
        NowPlayingArtworkTargetResolver.TheaterResolution coverRes =
                NowPlayingArtworkTargetResolver.resolveTheaterMedia(
                        Collections.singletonList(theaterCover(40, 120, 740, 820, true)), 1800);
        assertEquals(NowPlayingArtworkTargetResolver.TheaterMediaKind.COVER, coverRes.kind);

        // 9:16 portrait Canvas video wins over cover -> CANVAS_PORTRAIT
        NowPlayingArtworkTargetResolver.TheaterCandidate portraitCanvas =
                theaterVideo(0, 0, 1080, 1920, true);
        NowPlayingArtworkTargetResolver.TheaterResolution canvasRes =
                NowPlayingArtworkTargetResolver.resolveTheaterMedia(
                        Arrays.asList(theaterCover(40, 120, 740, 820, true), portraitCanvas), 1800);
        assertEquals(NowPlayingArtworkTargetResolver.TheaterMediaKind.CANVAS_PORTRAIT, canvasRes.kind);

        // 16:9 landscape video (aspect >= 1.1) classified as VIDEO_LANDSCAPE even if tall relative
        // to a short overlay (landscape check precedes height check).
        NowPlayingArtworkTargetResolver.TheaterCandidate landscapeVideo =
                theaterVideo(0, 100, 1080, 708, true);
        NowPlayingArtworkTargetResolver.TheaterResolution mvRes =
                NowPlayingArtworkTargetResolver.resolveTheaterMedia(
                        Collections.singletonList(landscapeVideo), 900);
        assertEquals(NowPlayingArtworkTargetResolver.TheaterMediaKind.VIDEO_LANDSCAPE, mvRes.kind);

        // Multiple distinct video surfaces -> AMBIGUOUS (never falls back to opaque COVER).
        NowPlayingArtworkTargetResolver.TheaterResolution multiVideo =
                NowPlayingArtworkTargetResolver.resolveTheaterMedia(
                        Arrays.asList(portraitCanvas, landscapeVideo), 1800);
        assertEquals(NowPlayingArtworkTargetResolver.TheaterMediaKind.AMBIGUOUS, multiVideo.kind);

        // Hidden video does not block cover detection.
        NowPlayingArtworkTargetResolver.TheaterResolution hiddenVideo =
                NowPlayingArtworkTargetResolver.resolveTheaterMedia(
                        Arrays.asList(
                                theaterVideo(0, 0, 1080, 1920, false),
                                theaterCover(40, 120, 740, 820, true)),
                        1800);
        assertEquals(NowPlayingArtworkTargetResolver.TheaterMediaKind.COVER, hiddenVideo.kind);

        // Full-bleed Canvas backdrop image (canvas_video_content while video_surface is still
        // INVISIBLE / buffering, or canvas_image_content) resolves immediately to CANVAS_PORTRAIT
        // instead of NONE so multi-line layout and double-tap toggle work before video loads.
        NowPlayingArtworkTargetResolver.TheaterResolution bufferingCanvas =
                NowPlayingArtworkTargetResolver.resolveTheaterMedia(
                        Collections.singletonList(theaterCanvasBackdrop(0, 0, 1080, 2400, true)),
                        2400);
        assertEquals(NowPlayingArtworkTargetResolver.TheaterMediaKind.CANVAS_PORTRAIT,
                bufferingCanvas.kind);

        // Unfolded Fold3 portrait Canvas backdrop (aspect 0.80, full overlay height) also resolves.
        NowPlayingArtworkTargetResolver.TheaterResolution unfoldedCanvas =
                NowPlayingArtworkTargetResolver.resolveTheaterMedia(
                        Collections.singletonList(theaterCanvasBackdrop(0, 0, 1768, 2208, true)),
                        2208);
        assertEquals(NowPlayingArtworkTargetResolver.TheaterMediaKind.CANVAS_PORTRAIT,
                unfoldedCanvas.kind);

        // Landscape or short direct-child image never misclassifies as CANVAS_PORTRAIT.
        NowPlayingArtworkTargetResolver.TheaterResolution landscapeBackdrop =
                NowPlayingArtworkTargetResolver.resolveTheaterMedia(
                        Collections.singletonList(theaterCanvasBackdrop(0, 100, 1080, 708, true)),
                        1800);
        assertEquals(NowPlayingArtworkTargetResolver.TheaterMediaKind.NONE,
                landscapeBackdrop.kind);
        NowPlayingArtworkTargetResolver.TheaterResolution shortPortraitBackdrop =
                NowPlayingArtworkTargetResolver.resolveTheaterMedia(
                        Collections.singletonList(theaterCanvasBackdrop(200, 200, 600, 800, true)),
                        1800);
        assertEquals(NowPlayingArtworkTargetResolver.TheaterMediaKind.NONE,
                shortPortraitBackdrop.kind);

        // Square cover inside cover_art_container still takes priority over a backdrop candidate.
        NowPlayingArtworkTargetResolver.TheaterResolution coverOverBackdrop =
                NowPlayingArtworkTargetResolver.resolveTheaterMedia(
                        Arrays.asList(
                                theaterCanvasBackdrop(0, 0, 1080, 2400, true),
                                theaterCover(40, 120, 740, 820, true)),
                        2400);
        assertEquals(NowPlayingArtworkTargetResolver.TheaterMediaKind.COVER, coverOverBackdrop.kind);

        // Active 16:9 video still takes priority over a Canvas backdrop.
        NowPlayingArtworkTargetResolver.TheaterResolution videoOverBackdrop =
                NowPlayingArtworkTargetResolver.resolveTheaterMedia(
                        Arrays.asList(
                                theaterCanvasBackdrop(0, 0, 1080, 2400, true),
                                landscapeVideo),
                        2400);
        assertEquals(NowPlayingArtworkTargetResolver.TheaterMediaKind.VIDEO_LANDSCAPE,
                videoOverBackdrop.kind);
    }

    @Test
    public void surfaceRoutingEnforcesArtworkOverTheaterOverLiveCard() {
        assertEquals(NowPlayingArtworkTargetResolver.ActiveSurface.ARTWORK,
                NowPlayingArtworkTargetResolver.selectActiveSurface(
                        true, true, true, true, true,
                        NowPlayingArtworkTargetResolver.TheaterMediaKind.COVER, 0, 90));
        assertEquals(NowPlayingArtworkTargetResolver.ActiveSurface.THEATER,
                NowPlayingArtworkTargetResolver.selectActiveSurface(
                        false, true, true, true, true,
                        NowPlayingArtworkTargetResolver.TheaterMediaKind.CANVAS_PORTRAIT, 0, 90));
        assertEquals(NowPlayingArtworkTargetResolver.ActiveSurface.THEATER,
                NowPlayingArtworkTargetResolver.selectActiveSurface(
                        false, true, true, true, true,
                        NowPlayingArtworkTargetResolver.TheaterMediaKind.VIDEO_LANDSCAPE, 120, 90));
        // Insufficient below-video space fails closed to LIVE_CARD.
        assertEquals(NowPlayingArtworkTargetResolver.ActiveSurface.LIVE_CARD,
                NowPlayingArtworkTargetResolver.selectActiveSurface(
                        false, true, true, true, true,
                        NowPlayingArtworkTargetResolver.TheaterMediaKind.VIDEO_LANDSCAPE, 60, 90));
        // Ambiguous or disabled theater falls back to LIVE_CARD.
        assertEquals(NowPlayingArtworkTargetResolver.ActiveSurface.LIVE_CARD,
                NowPlayingArtworkTargetResolver.selectActiveSurface(
                        false, true, true, true, true,
                        NowPlayingArtworkTargetResolver.TheaterMediaKind.AMBIGUOUS, 0, 90));
        assertEquals(NowPlayingArtworkTargetResolver.ActiveSurface.LIVE_CARD,
                NowPlayingArtworkTargetResolver.selectActiveSurface(
                        false, false, true, true, true,
                        NowPlayingArtworkTargetResolver.TheaterMediaKind.COVER, 0, 90));
        // Collapsed 1-line mode returns to LIVE_CARD even when theater and lyrics are ready.
        assertEquals(NowPlayingArtworkTargetResolver.ActiveSurface.LIVE_CARD,
                NowPlayingArtworkTargetResolver.selectActiveSurface(
                        false, true, false, true, true, true,
                        NowPlayingArtworkTargetResolver.TheaterMediaKind.COVER, 0, 90));
        assertEquals(NowPlayingArtworkTargetResolver.ActiveSurface.LIVE_CARD,
                NowPlayingArtworkTargetResolver.selectActiveSurface(
                        false, true, false, true, true, true,
                        NowPlayingArtworkTargetResolver.TheaterMediaKind.CANVAS_PORTRAIT, 0, 90));
        // Expanded COVER mode stays in THEATER even when lyrics are unavailable / loading / unsynced.
        assertEquals(NowPlayingArtworkTargetResolver.ActiveSurface.THEATER,
                NowPlayingArtworkTargetResolver.selectActiveSurface(
                        false, true, true, true, true, false,
                        NowPlayingArtworkTargetResolver.TheaterMediaKind.COVER, 0, 90));
        // Expanded CANVAS_PORTRAIT without synced lyrics falls back to LIVE_CARD so Spotify's
        // native Canvas video stays unobstructed with no orphan controls.
        assertEquals(NowPlayingArtworkTargetResolver.ActiveSurface.LIVE_CARD,
                NowPlayingArtworkTargetResolver.selectActiveSurface(
                        false, true, true, true, true, false,
                        NowPlayingArtworkTargetResolver.TheaterMediaKind.CANVAS_PORTRAIT, 0, 90));
        // VIDEO_LANDSCAPE still requires synced lyrics and minimum below-video height.
        assertEquals(NowPlayingArtworkTargetResolver.ActiveSurface.LIVE_CARD,
                NowPlayingArtworkTargetResolver.selectActiveSurface(
                        false, true, true, true, true, false,
                        NowPlayingArtworkTargetResolver.TheaterMediaKind.VIDEO_LANDSCAPE, 120, 90));
    }

    private static NowPlayingArtworkTargetResolver.Candidate cover(
            int left, int top, int right, int bottom
    ) {
        return new NowPlayingArtworkTargetResolver.Candidate(false, left, top, right, bottom);
    }

    private static NowPlayingArtworkTargetResolver.TheaterCandidate theaterCover(
            int left, int top, int right, int bottom, boolean visible
    ) {
        return new NowPlayingArtworkTargetResolver.TheaterCandidate(
                false, left, top, right, bottom, visible);
    }

    private static NowPlayingArtworkTargetResolver.TheaterCandidate theaterVideo(
            int left, int top, int right, int bottom, boolean visible
    ) {
        return new NowPlayingArtworkTargetResolver.TheaterCandidate(
                true, left, top, right, bottom, visible);
    }

    private static NowPlayingArtworkTargetResolver.TheaterCandidate theaterCanvasBackdrop(
            int left, int top, int right, int bottom, boolean visible
    ) {
        return new NowPlayingArtworkTargetResolver.TheaterCandidate(
                NowPlayingArtworkTargetResolver.TheaterCandidateKind.CANVAS_BACKDROP,
                left, top, right, bottom, visible);
    }
}
