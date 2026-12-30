package com.eza.spicyex.hooks;

import java.util.ArrayList;
import java.util.List;

/** Pure target and lifecycle decisions for the album-cover lyric overlay. */
final class NowPlayingArtworkTargetResolver {
    enum Kind { COVER, CANVAS, AMBIGUOUS, NONE }
    enum OpenAction { ARTWORK, FULLSCREEN }
    enum TrackChangeAction { KEEP_ARTWORK, CLOSE_ARTWORK, TRANSFER_FULLSCREEN, NONE }
    enum PendingCanvasAction { WAIT, CANCEL, LAUNCH_FULLSCREEN }
    enum TheaterMediaKind { COVER, CANVAS_PORTRAIT, VIDEO_LANDSCAPE, AMBIGUOUS, NONE }
    enum TheaterCandidateKind { VIDEO, SQUARE_COVER, CANVAS_BACKDROP }
    enum ActiveSurface { ARTWORK, THEATER, LIVE_CARD }

    static final class TheaterCandidate {
        final TheaterCandidateKind candidateKind;
        final boolean video;
        final int fullLeft;
        final int fullTop;
        final int fullRight;
        final int fullBottom;
        final boolean visible;

        TheaterCandidate(boolean video, int fullLeft, int fullTop, int fullRight, int fullBottom,
                         boolean visible) {
            this(video ? TheaterCandidateKind.VIDEO : TheaterCandidateKind.SQUARE_COVER,
                    fullLeft, fullTop, fullRight, fullBottom, visible);
        }

        TheaterCandidate(TheaterCandidateKind candidateKind,
                         int fullLeft, int fullTop, int fullRight, int fullBottom,
                         boolean visible) {
            this.candidateKind = candidateKind == null
                    ? TheaterCandidateKind.SQUARE_COVER : candidateKind;
            this.video = this.candidateKind == TheaterCandidateKind.VIDEO;
            this.fullLeft = fullLeft;
            this.fullTop = fullTop;
            this.fullRight = fullRight;
            this.fullBottom = fullBottom;
            this.visible = visible;
        }

        int fullWidth() {
            return fullRight - fullLeft;
        }

        int fullHeight() {
            return fullBottom - fullTop;
        }
    }

    static final class TheaterResolution {
        final TheaterMediaKind kind;
        final TheaterCandidate target;

        TheaterResolution(TheaterMediaKind kind, TheaterCandidate target) {
            this.kind = kind;
            this.target = target;
        }
    }

    static final class Candidate {
        final boolean video;
        final int left;
        final int top;
        final int right;
        final int bottom;

        Candidate(boolean video, int left, int top, int right, int bottom) {
            this.video = video;
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }
    }

    static final class Resolution {
        final Kind kind;
        final Candidate cover;

        Resolution(Kind kind, Candidate cover) {
            this.kind = kind;
            this.cover = cover;
        }
    }

    static final class UnavailableGrace {
        final boolean defer;
        final boolean armed;
        final int retriesRemaining;

        UnavailableGrace(boolean defer, boolean armed, int retriesRemaining) {
            this.defer = defer;
            this.armed = armed;
            this.retriesRemaining = retriesRemaining;
        }
    }

    private NowPlayingArtworkTargetResolver() {
    }

    static Resolution resolve(List<Candidate> candidates) {
        if (candidates == null || candidates.isEmpty()) return new Resolution(Kind.NONE, null);
        for (Candidate candidate : candidates) {
            if (candidate != null && candidate.video) return new Resolution(Kind.CANVAS, null);
        }
        List<Candidate> uniqueCovers = new ArrayList<>();
        for (Candidate candidate : candidates) {
            if (candidate == null || candidate.video || width(candidate) <= 0 || height(candidate) <= 0) continue;
            boolean duplicate = false;
            for (Candidate existing : uniqueCovers) {
                if (sameBounds(existing, candidate)) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) uniqueCovers.add(candidate);
        }
        if (uniqueCovers.size() == 1) return new Resolution(Kind.COVER, uniqueCovers.get(0));
        if (uniqueCovers.size() > 1) return new Resolution(Kind.AMBIGUOUS, null);
        return new Resolution(Kind.NONE, null);
    }

    static OpenAction openAction(String configuredTarget, Resolution resolution) {
        return "Artwork".equals(configuredTarget)
                && resolution != null
                && resolution.kind == Kind.COVER
                ? OpenAction.ARTWORK
                : OpenAction.FULLSCREEN;
    }

    static TrackChangeAction trackChangeAction(
            boolean artworkVisible,
            boolean stayInLyrics,
            Kind previousStableTarget,
            Kind nextTarget
    ) {
        if (!artworkVisible) return TrackChangeAction.NONE;
        if (!stayInLyrics) return TrackChangeAction.CLOSE_ARTWORK;
        if (previousStableTarget == Kind.COVER && nextTarget == Kind.CANVAS) {
            return TrackChangeAction.TRANSFER_FULLSCREEN;
        }
        if (nextTarget == Kind.COVER) return TrackChangeAction.KEEP_ARTWORK;
        if (nextTarget == Kind.AMBIGUOUS || nextTarget == Kind.NONE) {
            return TrackChangeAction.CLOSE_ARTWORK;
        }
        return TrackChangeAction.NONE;
    }

    static UnavailableGrace unavailableGrace(
            Kind previousStableTarget,
            Kind nextTarget,
            boolean armed,
            int retriesRemaining
    ) {
        boolean unavailable = nextTarget == Kind.NONE || nextTarget == Kind.AMBIGUOUS;
        if (previousStableTarget != Kind.COVER || !unavailable) {
            return new UnavailableGrace(false, false, 0);
        }
        if (!armed) return new UnavailableGrace(true, true, 2);
        if (retriesRemaining > 0) {
            return new UnavailableGrace(true, true, retriesRemaining - 1);
        }
        return new UnavailableGrace(false, true, 0);
    }

    static PendingCanvasAction pendingCanvasAction(
            boolean pending,
            String originTrackId,
            String currentTrackId,
            boolean stayInLyrics,
            long elapsedMs,
            long settleMs,
            Kind currentTarget
    ) {
        if (!pending) return PendingCanvasAction.CANCEL;
        if (!originTrackId.equals(currentTrackId)) {
            return stayInLyrics ? PendingCanvasAction.LAUNCH_FULLSCREEN : PendingCanvasAction.CANCEL;
        }
        if (elapsedMs < settleMs) return PendingCanvasAction.WAIT;
        return currentTarget == Kind.CANVAS
                ? PendingCanvasAction.LAUNCH_FULLSCREEN
                : PendingCanvasAction.CANCEL;
    }

    /**
     * Classifies Now Playing host media for Upper Theater using full unclipped view bounds (never
     * scroll-clipped rectangles, which would distort aspect ratios when the user scrolls down).
     *
     * <p>Landscape video ({@code aspect >= 1.1}) is evaluated before the full-bleed height check.
     * Multiple distinct video surfaces or unclassified video geometry fail safe to {@link
     * TheaterMediaKind#AMBIGUOUS} so an opaque cover backdrop never draws over video.
     */
    static TheaterResolution resolveTheaterMedia(
            List<TheaterCandidate> candidates,
            int overlayHeightPx
    ) {
        if (candidates == null || candidates.isEmpty()) {
            return new TheaterResolution(TheaterMediaKind.NONE, null);
        }
        List<TheaterCandidate> uniqueVideos = new ArrayList<>();
        for (TheaterCandidate candidate : candidates) {
            if (candidate == null || !candidate.video || !candidate.visible
                    || candidate.fullWidth() <= 0 || candidate.fullHeight() <= 0) continue;
            boolean duplicate = false;
            for (TheaterCandidate existing : uniqueVideos) {
                if (sameTheaterBounds(existing, candidate)) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) uniqueVideos.add(candidate);
        }
        if (uniqueVideos.size() > 1) {
            return new TheaterResolution(TheaterMediaKind.AMBIGUOUS, null);
        }
        if (uniqueVideos.size() == 1) {
            TheaterCandidate video = uniqueVideos.get(0);
            float aspect = video.fullWidth() / (float) video.fullHeight();
            if (aspect >= 1.1f) {
                return new TheaterResolution(TheaterMediaKind.VIDEO_LANDSCAPE, video);
            }
            boolean tallCanvas = aspect < 0.85f
                    || (overlayHeightPx > 0 && video.fullHeight() >= overlayHeightPx * 0.60f);
            if (tallCanvas) {
                return new TheaterResolution(TheaterMediaKind.CANVAS_PORTRAIT, video);
            }
            return new TheaterResolution(TheaterMediaKind.AMBIGUOUS, null);
        }

        List<TheaterCandidate> uniqueCovers = new ArrayList<>();
        for (TheaterCandidate candidate : candidates) {
            if (candidate == null
                    || candidate.candidateKind != TheaterCandidateKind.SQUARE_COVER
                    || !candidate.visible
                    || candidate.fullWidth() <= 0 || candidate.fullHeight() <= 0) continue;
            boolean duplicate = false;
            for (TheaterCandidate existing : uniqueCovers) {
                if (sameTheaterBounds(existing, candidate)) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) uniqueCovers.add(candidate);
        }
        if (uniqueCovers.size() == 1) {
            return new TheaterResolution(TheaterMediaKind.COVER, uniqueCovers.get(0));
        }
        if (uniqueCovers.size() > 1) {
            return new TheaterResolution(TheaterMediaKind.AMBIGUOUS, null);
        }

        // Canvas tracks render a full-bleed backdrop ImageView directly under music_container
        // (and an INVISIBLE VideoSurfaceView until playback starts, or no VideoSurfaceView at all
        // for static-image Canvas). Classify them as CANVAS_PORTRAIT immediately instead of
        // falling back to NONE / 1-line mode until the video finishes buffering.
        List<TheaterCandidate> uniqueBackdrops = new ArrayList<>();
        for (TheaterCandidate candidate : candidates) {
            if (candidate == null
                    || candidate.candidateKind != TheaterCandidateKind.CANVAS_BACKDROP
                    || !candidate.visible
                    || candidate.fullWidth() <= 0 || candidate.fullHeight() <= 0) continue;
            float aspect = candidate.fullWidth() / (float) candidate.fullHeight();
            boolean tallBackdrop = aspect < 1.1f
                    && (overlayHeightPx > 0
                    ? candidate.fullHeight() >= overlayHeightPx * 0.60f
                    : aspect < 0.85f);
            if (!tallBackdrop) continue;
            boolean duplicate = false;
            for (TheaterCandidate existing : uniqueBackdrops) {
                if (sameTheaterBounds(existing, candidate)) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) uniqueBackdrops.add(candidate);
        }
        if (uniqueBackdrops.size() == 1) {
            return new TheaterResolution(TheaterMediaKind.CANVAS_PORTRAIT, uniqueBackdrops.get(0));
        }
        if (uniqueBackdrops.size() > 1) {
            return new TheaterResolution(TheaterMediaKind.AMBIGUOUS, null);
        }
        return new TheaterResolution(TheaterMediaKind.NONE, null);
    }

    /**
     * Strict mutual-exclusion routing across Now Playing surfaces: {@code Artwork > Theater > Card}.
     *
     * <p>When Theater is enabled and expanded (multi-line / video-bg takeover mode), static cover
     * tracks stay in {@link ActiveSurface#THEATER} even when lyrics are unavailable, loading, or
     * unsynced so normal album-art songs always convert cleanly to stock Spotify's video-background
     * layout. Collapsing to 1-line mode ({@code theaterExpanded == false}) returns to {@link
     * ActiveSurface#LIVE_CARD}.
     */
    static ActiveSurface selectActiveSurface(
            boolean artworkVisible,
            boolean theaterEnabled,
            boolean theaterExpanded,
            boolean theaterHostReady,
            boolean safeHeightOk,
            boolean syncedDocumentReady,
            TheaterMediaKind mediaKind,
            int belowVideoHeightPx,
            int minBelowVideoPx
    ) {
        if (artworkVisible) return ActiveSurface.ARTWORK;
        if (!theaterEnabled || !theaterExpanded || !theaterHostReady || !safeHeightOk) {
            return ActiveSurface.LIVE_CARD;
        }
        if (mediaKind == TheaterMediaKind.COVER) {
            return ActiveSurface.THEATER;
        }
        if (mediaKind == TheaterMediaKind.CANVAS_PORTRAIT && syncedDocumentReady) {
            return ActiveSurface.THEATER;
        }
        if (mediaKind == TheaterMediaKind.VIDEO_LANDSCAPE
                && syncedDocumentReady
                && belowVideoHeightPx >= Math.max(1, minBelowVideoPx)) {
            return ActiveSurface.THEATER;
        }
        return ActiveSurface.LIVE_CARD;
    }

    /** Backwards-compatible overload defaulting to expanded mode for existing callers/tests. */
    static ActiveSurface selectActiveSurface(
            boolean artworkVisible,
            boolean theaterEnabled,
            boolean theaterHostReady,
            boolean safeHeightOk,
            boolean syncedDocumentReady,
            TheaterMediaKind mediaKind,
            int belowVideoHeightPx,
            int minBelowVideoPx
    ) {
        return selectActiveSurface(artworkVisible, theaterEnabled, true, theaterHostReady,
                safeHeightOk, syncedDocumentReady, mediaKind, belowVideoHeightPx, minBelowVideoPx);
    }

    private static boolean sameTheaterBounds(TheaterCandidate left, TheaterCandidate right) {
        return left != null && right != null
                && left.fullLeft == right.fullLeft && left.fullTop == right.fullTop
                && left.fullRight == right.fullRight && left.fullBottom == right.fullBottom;
    }

    private static int width(Candidate candidate) {
        return candidate.right - candidate.left;
    }

    private static int height(Candidate candidate) {
        return candidate.bottom - candidate.top;
    }

    private static boolean sameBounds(Candidate left, Candidate right) {
        return left.left == right.left && left.top == right.top
                && left.right == right.right && left.bottom == right.bottom;
    }
}
