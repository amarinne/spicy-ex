package com.eza.spicyex.hooks;

import com.eza.spicyex.lyrics.LyricUtils;
import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.View;
import android.view.animation.PathInterpolator;

import com.eza.spicyex.lyrics.cache.SpotifyArtworkCache;
import com.eza.spicyex.lyrics.render.NowPlayingTheaterView;
import com.eza.spicyex.settings.SpotifyPlusConfig;
import com.eza.spicyex.settings.values.LiveCardTapMode;
import com.eza.spicyex.ui.Motion;
import com.eza.spicyex.Settings;
import com.eza.spicyex.SpotifyTrack;
import com.eza.spicyex.lyrics.AppliedLine;
import com.eza.spicyex.lyrics.render.ArtworkLyricsOverlayView;
import com.eza.spicyex.lyrics.render.LiveLyricCardView;
import com.eza.spicyex.lyrics.render.LyricTimeline;
import com.eza.spicyex.lyrics.LyricsDocument;
import com.eza.spicyex.lyrics.processing.LyricsDocumentProcessor;
import com.eza.spicyex.lyrics.providers.LyricsFetchErrors;
import com.eza.spicyex.lyrics.LyricsLine;
import com.eza.spicyex.lyrics.language.LyricsLocalRomanizer;
import com.eza.spicyex.lyrics.language.SoundWithholdPolicy;
import com.eza.spicyex.lyrics.ChineseCharacterForm;
import com.eza.spicyex.lyrics.render.LyricsRenderConfig;
import com.eza.spicyex.lyrics.render.LyricsRenderMode;
import com.eza.spicyex.lyrics.render.LyricsRowViewFactory;
import com.eza.spicyex.lyrics.render.ResponseCreditOutro;
import com.eza.spicyex.lyrics.session.LyricPipelineMetrics;
import com.eza.spicyex.lyrics.render.LyricsShellLifecycle;
import com.eza.spicyex.lyrics.language.RomanizationOptions;
import com.eza.spicyex.lyrics.language.SpicyJapaneseChineseProcessor;
import com.eza.spicyex.lyrics.SpicyTextDetection;
import com.eza.spicyex.xposed.platform.XpLog;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Drives the {@link LiveLyricCardView} that replaces Spotify's now-playing lyric snippet. Runs a
 * vsync loop (so the current line inherits the fullscreen engine's karaoke wash): polls position via
 * the hook, fetches lyrics on track change, swaps the 3 lines on active-line change, and washes the
 * current line's gradient each frame. Paused on activity pause, stopped on destroy.
 *
 * <p>The loop is demand-gated rather than free-running. A frame is drawn only while the player
 * advances and a mounted surface still projects something new: the card or the expanded artwork
 * overlay is on screen with a timed document that has not run past its last sung row, or a canvas
 * handoff is settling. Otherwise the loop drops to one re-check per
 * {@link NativeRuntime#IDLE_FRAME_PROBE_MS}; that probe is what resumes it after a pause, a re-attach, or any
 * change that arrives without a callback.
 */
final class NowPlayingLyricController {
    private static final long CANVAS_TRANSFER_SETTLE_MS = 400L;
    /** No rendered position in the current frame pass. */
    static final long NO_POSITION_MS = Long.MIN_VALUE;

    static long frameTimeMs(long frameTimeNanos) {
        return frameTimeNanos / 1_000_000L;
    }

    static long monotonicNowMs() {
        return frameTimeMs(System.nanoTime());
    }

    static boolean isCanvasTransferSettled(long armedAtMs, long nowMs) {
        return nowMs - armedAtMs >= CANVAS_TRANSFER_SETTLE_MS;
    }

    static boolean shouldRunTheaterMediaCheck(boolean dirty, int settleChecksRemaining,
                                              long lastCheckMs, long nowMs,
                                              long retryIntervalMs) {
        if (dirty) return true;
        return settleChecksRemaining > 0 && nowMs - lastCheckMs >= retryIntervalMs;
    }
    static final class TheaterGeometry {
        static final TheaterGeometry UNAVAILABLE =
                new TheaterGeometry(false, 0, 0, 0, 0, 0, 0, 0, 0, 0);
        final boolean ready;
        final int overlayHeight;
        final int theaterHeightPx;
        final int topInsetPx;
        final int bottomInsetPx;
        final int safeHeightPx;
        final int bleedLeftPx;
        final int bleedTopPx;
        final int bleedRightPx;
        final int bleedBottomPx;

        TheaterGeometry(boolean ready, int overlayHeight, int theaterHeightPx,
                        int topInsetPx, int bottomInsetPx, int safeHeightPx,
                        int bleedLeftPx, int bleedTopPx, int bleedRightPx, int bleedBottomPx) {
            this.ready = ready;
            this.overlayHeight = overlayHeight;
            this.theaterHeightPx = theaterHeightPx;
            this.topInsetPx = topInsetPx;
            this.bottomInsetPx = bottomInsetPx;
            this.safeHeightPx = safeHeightPx;
            this.bleedLeftPx = bleedLeftPx;
            this.bleedTopPx = bleedTopPx;
            this.bleedRightPx = bleedRightPx;
            this.bleedBottomPx = bleedBottomPx;
        }
    }

    interface ArtworkTargetHost {
        NowPlayingArtworkTargetResolver.Resolution resolve(boolean applyBounds);
        default NowPlayingArtworkTargetResolver.TheaterResolution resolveTheaterMedia() {
            return new NowPlayingArtworkTargetResolver.TheaterResolution(
                    NowPlayingArtworkTargetResolver.TheaterMediaKind.NONE, null);
        }
        default TheaterGeometry theaterGeometry() {
            return TheaterGeometry.UNAVAILABLE;
        }
        void setTheaterCoverHidden(boolean hidden);
        default void setTheaterVideoLayoutConverted(boolean converted,
                                                    boolean restoreSmallArtHidden,
                                                    boolean animate) {
            setTheaterCoverHidden(converted);
        }
        default void setTheaterSmallArtFallback(Bitmap bitmap) {
        }
        default void setTheaterFullBleedClipEnabled(boolean enabled) {
        }
        void invalidate();
        void setInvalidationListener(TargetInvalidationListener listener);
        default void setTheaterInvalidationListener(TheaterInvalidationListener listener) {
        }
    }

    interface TargetInvalidationListener {
        void onTargetInvalidated(NowPlayingArtworkTargetResolver.Kind kind);
    }

    interface TheaterInvalidationListener {
        void onTheaterMediaInvalidated(boolean videoAppeared);
        void onTheaterGeometryChanged();
    }

    private final NativeSpicyLyricsHook hook;
    private final Activity activity;
    private final LiveLyricCardView card;
    private final ArtworkLyricsOverlayView artworkOverlay;
    private final NowPlayingTheaterView theaterView;
    private final ArtworkTargetHost artworkTargetHost;
    private final LyricsShellLifecycle artworkBackLifecycle;
    private final SpotifyPlusConfig config;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final SharedPreferences preferences;
    private boolean preferencesRegistered;
    private boolean preferenceRefreshPosted;
    private final Runnable preferenceRefreshRunnable = this::refreshPreferences;
    private final SharedPreferences.OnSharedPreferenceChangeListener preferenceListener =
            (prefs, key) -> schedulePreferenceRefresh();

    private static final String PREF_THEATER_EXPANDED = "lyrics_now_playing_theater_expanded";
    static final long THEATER_MEDIA_NONE_RETRY_MS = 32L;
    static final long THEATER_MEDIA_SETTLE_RETRY_MS = 250L;
    static final int THEATER_MEDIA_START_SETTLE_CHECKS = 16;
    static final int THEATER_MEDIA_RESOLVED_SETTLE_CHECKS = 3;
    private static final PathInterpolator CARD_TRANSITION_INTERPOLATOR =
            new PathInterpolator(0.20f, 0f, 0f, 1f);

    // Inherited from the same shared Spotify-side prefs the fullscreen screen reads — no separate
    // per-component config. Refreshed on each fetch so panel/chip toggles take effect on next track.
    private LyricsRenderConfig renderConfig;
    private ChineseCharacterForm characterForm = ChineseCharacterForm.ORIGINAL;
    private boolean theaterEnabled = true;
    private boolean theaterExpanded = true;
    private boolean pendingModeEnterAnimate;
    private boolean videoLayoutConvertedActive;
    private boolean cardFrozenForTheater;
    private boolean theaterMediaDirty = true;
    private int theaterMediaSettleChecksRemaining;
    private long lastTheaterMediaCheckMs;
    private NowPlayingArtworkTargetResolver.TheaterResolution cachedTheaterMedia =
            new NowPlayingArtworkTargetResolver.TheaterResolution(
                    NowPlayingArtworkTargetResolver.TheaterMediaKind.NONE, null);
    private String theaterMediaArtTrackId = "";
    private Bitmap theaterMiniCoverBitmap;
    private long lastTheaterArtRetryMs;
    private int theaterArtRetryCount;
    private static final long THEATER_ART_RETRY_INTERVAL_MS = 1000L;
    private static final int THEATER_ART_MAX_RETRIES = 4;

    private LyricsDocument cardDocument;
    private LyricsDocument artworkDocument;
    private volatile String currentId = "";   // track currently on screen
    private String loadedId = "";
    private static final long LOADING_SHIMMER_DELAY_MS = 250L;
    private String loadingId = "";
    private long loadingStartedAtMs;
    private boolean loadingShimmerShown;
    private String failedId = "";    // track known to have no lyrics — don't show stale / re-fetch
    private boolean placeholderShown;
    private int fetchGen;
    private int lastIdx = Integer.MIN_VALUE;
    private AppliedLine miniProjectedLine;
    private AppliedLine miniProjectedSource;
    private String miniProjectedBackgroundKey = "";
    private long lastTrackCheckMs;
    private long lastCardTapMs;
    private long lastFrameMs;
    /** A vsync callback is queued. */
    private boolean framePosted;
    /** The last demand decision: true while frames are actually needed. */
    private boolean frameLoopContinuous;
    /** Playback state read once per frame pass; reused by the demand decision. */
    private boolean framePlaying;
    /** Whether the last frame pass observed a usable current track. */
    private boolean frameHadTrack;
    /** Position rendered by the current frame pass, or {@link #NO_POSITION_MS} before it. */
    private long framePositionMs = NO_POSITION_MS;
    /** Mounted document {@link #sungEndMs} was derived from, and that end. */
    private LyricsDocument sungEndDocument;
    private long sungEndMs;
    private long lastArtworkTargetCheckMs;
    private long nextFetchAllowedMs;
    private int artworkTargetRefreshesRemaining;
    private boolean artworkUnavailableGraceArmed;
    private int artworkUnavailableRetriesRemaining;
    private boolean pendingCanvasTransfer;
    private String pendingCanvasTrackId = "";
    private long pendingCanvasAtMs;
    private volatile boolean running;
    private LyricsSessionManager.SessionSubscription sessionSubscription;
    private LyricsSessionManager.LyricsRequest lyricRequest;
    private volatile int observedGeneration = -1;
    private SpotifyTrack throttledTrack;
    private long throttledTrackAtMs;
    private boolean throttledTrackInitialized;
    private boolean frameErrorLogged;
    /** First publication after an activity resume replaces stale surface state in full. */
    private volatile boolean authoritativeReplayRequired;
    private final AtomicLong projectionRevision = new AtomicLong();
    private NowPlayingArtworkTargetResolver.Kind lastStableArtworkTarget =
            NowPlayingArtworkTargetResolver.Kind.NONE;
    private final LyricsSessionManager.Listener sessionListener = new LyricsSessionManager.Listener() {
        @Override public void onSessionChanged(LyricsSessionManager.Snapshot snapshot) {
            if (!running || snapshot == null) return;
            if (snapshot.generation != observedGeneration) observedGeneration = snapshot.generation;
            if ("no_lyrics".equals(snapshot.status) && cardDocument == null) {
                String id = LyricUtils.trackIdFromUri(snapshot.trackUri);
                if (id.equals(currentId)) {
                    loadingId = "";
                    failedId = id;
                }
            }
            requestFrame();
        }

        @Override public void onDocumentChanged(LyricsSessionManager.Snapshot snapshot,
                                                LyricsDocument nextDocument) {
            if (!running || snapshot == null || snapshot.track == null) return;
            if (nextDocument == null) {
                retireSessionDocument(snapshot);
                return;
            }
            acceptSessionDocument(snapshot, nextDocument);
        }
    };

    private void retireSessionDocument(LyricsSessionManager.Snapshot snapshot) {
        String id = LyricUtils.trackIdFromUri(snapshot.trackUri);
        if (!id.equals(currentId)) return;
        projectionRevision.incrementAndGet();
        loadedId = "";
        cardDocument = null;
        artworkDocument = null;
        card.clear();
        artworkOverlay.clearDocument();
        if (theaterView != null
                && theaterView.getPresentation() == NowPlayingTheaterView.Presentation.COVER_THEATER
                && theaterEnabled && theaterExpanded) {
            theaterView.clearLyricsOnly();
        } else {
            deactivateTheater(true, false);
        }
        lastIdx = Integer.MIN_VALUE;
        clearMiniProjection();
        placeholderShown = false;
        failedId = "no_lyrics".equals(snapshot.status) ? id : "";
        requestFrame();
    }

    private final Choreographer.FrameCallback frame = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long frameTimeNanos) {
            framePosted = false;
            if (!running) return;
            try {
                onFrame(frameTimeMs(frameTimeNanos));
            } catch (Throwable t) {
                if (!frameErrorLogged) {
                    frameErrorLogged = true;
                    XpLog.log(NativeSpicyLyricsHook.TAG + " live card frame error: " + android.util.Log.getStackTraceString(t));
                }
            }
            // Queued or dropped from here: the pass above is what produced the state this reads.
            updateFrameDemand();
        }
    };

    /**
     * The idle loop. It runs only while no frames are queued, and re-arms itself so a missed
     * transition cannot strand the card: playback start, view re-attach, and a deferred handoff all
     * arrive through here. It is removed as soon as demand opens again.
     */
    private final Runnable idleFrameProbe = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            requestFrame();
            handler.postDelayed(this, NativeRuntime.IDLE_FRAME_PROBE_MS);
        }
    };

    NowPlayingLyricController(
            NativeSpicyLyricsHook hook,
            Activity activity,
            LiveLyricCardView card,
            ArtworkLyricsOverlayView artworkOverlay,
            NowPlayingTheaterView theaterView,
            ArtworkTargetHost artworkTargetHost
    ) {
        this.hook = hook;
        this.activity = activity;
        this.card = card;
        this.artworkOverlay = artworkOverlay;
        this.theaterView = theaterView;
        this.artworkTargetHost = artworkTargetHost;
        this.artworkTargetHost.setInvalidationListener(this::onArtworkTargetInvalidated);
        this.artworkTargetHost.setTheaterInvalidationListener(new TheaterInvalidationListener() {
            @Override public void onTheaterMediaInvalidated(boolean videoAppeared) {
                handleTheaterMediaInvalidated(videoAppeared);
            }

            @Override public void onTheaterGeometryChanged() {
                theaterMediaDirty = true;
                requestFrame();
            }
        });
        this.artworkBackLifecycle = new LyricsShellLifecycle(activity, this::closeArtwork);
        this.config = SpotifyPlusConfig.from(activity);
        this.preferences = activity.getSharedPreferences(SpotifyPlusConfig.PREFS_NAME, Context.MODE_PRIVATE);
        this.theaterExpanded = this.preferences.getBoolean(PREF_THEATER_EXPANDED, true);
        refreshConfig();
        this.card.setOnClickListener(v -> handleCardTap());
        this.artworkOverlay.setActions(this::closeArtwork, this::expandArtwork);
        this.artworkOverlay.setSegmentRomanizer(this::segmentArtworkRomanizedText);
        if (this.theaterView != null) {
            this.theaterView.attachAmbientController(activity, NativeRuntime.HTTP, config);
            this.theaterView.setSegmentRomanizer(this::segmentArtworkRomanizedText);
            this.theaterView.setActions(() -> toggleTheaterMode(true));
        }
    }

    private boolean refreshConfig() {
        LyricsRenderConfig next = LyricsRenderConfig.read(activity, config);
        ChineseCharacterForm nextCharacterForm = currentCharacterForm();
        boolean nextTheaterEnabled = config.get(Settings.NOW_PLAYING_THEATER);
        LiveCardTapMode nextTapMode = config.get(Settings.LIVE_CARD_TAP_MODE, LiveCardTapMode.class);
        boolean characterFormChanged = characterForm != nextCharacterForm;
        boolean theaterEnabledChanged = theaterEnabled != nextTheaterEnabled;
        characterForm = nextCharacterForm;
        theaterEnabled = nextTheaterEnabled;
        if (theaterView != null) {
            theaterView.setTapMode(nextTapMode);
        }
        // F11: one shared definition of "what changed". The hand-rolled comparison drifted
        // and missed live-card size, Apple, blur, and bounce-scope fields, leaving mounted
        // content stale until an unrelated change.
        boolean changed = renderConfig == null || renderConfig.diff(next).hasChanges;
        boolean motionChanged = renderConfig == null
                || renderConfig.motion == null || next.motion == null
                || renderConfig.motion.focusPosition != next.motion.focusPosition
                || renderConfig.motion.focusCustomPercent != next.motion.focusCustomPercent
                || renderConfig.motion.lineSlideAnimation != next.motion.lineSlideAnimation
                || renderConfig.motion.appleCascadeSpeed != next.motion.appleCascadeSpeed
                || renderConfig.motion.appleSpringStrength != next.motion.appleSpringStrength;
        renderConfig = next;
        if (changed) {
            card.applyConfig(renderConfig);
            artworkOverlay.applyConfig(renderConfig);
            if (theaterView != null) theaterView.applyConfig(renderConfig);
        } else if (motionChanged && theaterView != null) {
            theaterView.applyMotionConfig(renderConfig.motion);
        }
        if (characterFormChanged) {
            if (applyCharacterForm(cardDocument, characterForm)) card.invalidateMountedContent();
            if (applyCharacterForm(artworkDocument, characterForm)) {
                artworkOverlay.invalidateMountedContent();
                if (theaterView != null) theaterView.invalidateMountedContent();
            }
            lastIdx = Integer.MIN_VALUE;
            clearMiniProjection();
        }
        if (theaterEnabledChanged) {
            if (!theaterEnabled) {
                theaterMediaSettleChecksRemaining = 0;
                deactivateTheater(false, false);
            } else {
                theaterMediaDirty = true;
                theaterMediaSettleChecksRemaining = theaterView != null ? THEATER_MEDIA_START_SETTLE_CHECKS : 0;
            }
        }
        return changed || motionChanged || characterFormChanged || theaterEnabledChanged;
    }

    private ChineseCharacterForm currentCharacterForm() {
        return ChineseCharacterForm.fromSetting(config.get(Settings.CHINESE_CHARACTER_FORM));
    }

    static boolean applyCharacterForm(LyricsDocument document, ChineseCharacterForm form) {
        return LyricTimeline.setChineseCharacterForm(document, form);
    }

    static boolean shouldAnimateTheaterEntryOnStart(boolean theaterEnabled, boolean theaterExpanded,
                                                    boolean hasTheaterView) {
        return theaterEnabled && theaterExpanded && hasTheaterView;
    }

    static long theaterMediaRetryIntervalMs(NowPlayingArtworkTargetResolver.TheaterMediaKind kind) {
        return kind == NowPlayingArtworkTargetResolver.TheaterMediaKind.NONE
                ? THEATER_MEDIA_NONE_RETRY_MS
                : THEATER_MEDIA_SETTLE_RETRY_MS;
    }

    static boolean shouldSuppressLiveCardWhileTheaterSettling(
            boolean theaterEnabled,
            boolean theaterExpanded,
            boolean hasTheaterView,
            boolean theaterGeometryReady,
            NowPlayingArtworkTargetResolver.TheaterMediaKind mediaKind,
            boolean mediaDirty,
            int settleChecksRemaining
    ) {
        if (!theaterEnabled || !theaterExpanded || !hasTheaterView) return false;
        boolean stillSettling = mediaDirty || settleChecksRemaining > 0;
        if (!stillSettling) return false;
        return !theaterGeometryReady
                || mediaKind == NowPlayingArtworkTargetResolver.TheaterMediaKind.NONE;
    }

    void start() {
        if (running) return;
        running = true;
        // Fullscreen pauses this controller but leaves the injected card mounted. Spotify can
        // detach/rebind parts of the Now Playing hierarchy while the fullscreen activity owns the
        // window, and preference changes made there arrive while our listener is unregistered.
        // Rebuild the retained row from the shared document on resume so secondary text cannot
        // disappear merely because the active line index stayed unchanged across the handoff.
        refreshConfig();
        card.invalidateMountedContent();
        lastFrameMs = 0L;
        throttledTrackInitialized = false;
        authoritativeReplayRequired = true;
        synchronizeTrackBeforeSubscription();
        if (shouldAnimateTheaterEntryOnStart(theaterEnabled, theaterExpanded, theaterView != null)) {
            pendingModeEnterAnimate = true;
            theaterMediaDirty = true;
            theaterMediaSettleChecksRemaining = THEATER_MEDIA_START_SETTLE_CHECKS;
        }
        registerPreferenceListener();
        sessionSubscription = hook.subscribeLyricsSession(sessionListener);
        frameLoopContinuous = false;
        requestFrame();
    }

    /** Asks for one frame; a no-op while one is already queued or the controller is stopped. */
    private void requestFrame() {
        if (!running || framePosted) return;
        // Only an idle loop restarts the delta clock. Resetting it from inside a running loop
        // would report a 0 delta and advance every spring by a fixed 1/60 s per real frame.
        if (!frameLoopContinuous) lastFrameMs = 0L;
        framePosted = true;
        Choreographer.getInstance().postFrameCallback(frame);
    }

    private void cancelPendingFrame() {
        if (!framePosted) return;
        framePosted = false;
        Choreographer.getInstance().removeFrameCallback(frame);
    }

    /** Keeps the loop open while the pass has work, and parks it on the idle probe when it does not. */
    private void updateFrameDemand() {
        if (!running) return;
        boolean cardShown = !cardFrozenForTheater && card.isShown();
        boolean artworkShown = artworkOverlay.isShown();
        boolean theaterShown = theaterView != null && theaterView.isVisiblyOnScreen();
        boolean theaterSettling = frameHadTrack && theaterEnabled && theaterView != null
                && theaterMediaSettleChecksRemaining > 0;
        boolean theaterAnimating = frameHadTrack && theaterView != null
                && (theaterShown || theaterView.isExitingMode())
                && theaterView.hasPendingAnimation();
        boolean open = frameDemandOpen(
                pendingCanvasTransfer
                        || (artworkShown && artworkTargetRefreshesRemaining > 0)
                        || theaterSettling
                        || theaterAnimating,
                framePlaying,
                cardShown || artworkShown || theaterShown,
                timedSurfaceLive(cardShown, artworkShown, theaterShown),
                framePositionMs,
                sungEndMs());
        if (!open) {
            if (frameLoopContinuous) {
                frameLoopContinuous = false;
                LyricPipelineMetrics.increment(LyricPipelineMetrics.Counter.LIVE_CARD_FRAME_LOOP_IDLED);
                NativeSpicyLyricsHook.dbg("frameDemand", "live card frame loop idle");
            }
            // A pass can request a frame before it decides the work is done (a tap, a target
            // invalidation, a track change). The gate is the authority: drop it.
            cancelPendingFrame();
            handler.removeCallbacks(idleFrameProbe);
            handler.postDelayed(idleFrameProbe, NativeRuntime.IDLE_FRAME_PROBE_MS);
            return;
        }
        if (!frameLoopContinuous) {
            frameLoopContinuous = true;
            LyricPipelineMetrics.increment(LyricPipelineMetrics.Counter.LIVE_CARD_FRAME_LOOP_ENTERED);
            NativeSpicyLyricsHook.dbg("frameDemand", "live card frame loop continuous");
        }
        handler.removeCallbacks(idleFrameProbe);
        requestFrame();
    }

    /**
     * The one rule for "the pass that just ran needs another frame". Callers only request a frame
     * on a state change; this decides whether the loop stays open afterwards.
     *
     * <p>Playback has to be advancing first: when it is not, the hook stops extrapolating the
     * position, so a repeated frame redraws the same pixels. The projection is unsettled while the
     * playhead is still inside the document's sung span — the wash, the line sync fill and the
     * overflow glide all read the position every frame there — and until the credit-outro hold
     * window opens, because that is where the last row is cleared. Past it the card holds a settled
     * frame: the outro itself is static text on a wall-clock window, so the idle probe presents and
     * retires it.
     *
     * @param forcedWork a canvas handoff settling, or a bounded artwork target refresh burst
     * @param playing    playback is advancing
     * @param surfaceShown the card or the artwork overlay is attached and visible
     * @param timedSurface that on-screen surface has a document whose rows carry timing
     * @param positionMs the position the last pass rendered, or {@link #NO_POSITION_MS}
     * @param sungEndMs  end of the last sung row of the mounted document
     */
    static boolean frameDemandOpen(
            boolean forcedWork,
            boolean playing,
            boolean surfaceShown,
            boolean timedSurface,
            long positionMs,
            long sungEndMs
    ) {
        if (forcedWork) return true;
        if (!playing || !surfaceShown) return false;
        if (!timedSurface) return false;
        if (positionMs == NO_POSITION_MS || sungEndMs <= 0L) return false;
        return positionMs < sungEndMs + ResponseCreditOutro.HOLD_MS;
    }

    private boolean timedSurfaceLive(boolean cardShown, boolean artworkShown, boolean theaterShown) {
        if (cardShown && cardDocument != null && !isUnsyncedDocument(cardDocument)) return true;
        if (artworkShown && artworkDocument != null) return true;
        return theaterShown && artworkDocument != null && !isUnsyncedDocument(artworkDocument);
    }

    /**
     * End of the last sung row, cached per mounted document. Both the credit-outro clock and the
     * frame gate need it, and deriving it walks every row.
     */
    private long sungEndMs() {
        LyricsDocument document = cardDocument != null ? cardDocument : artworkDocument;
        if (document == sungEndDocument) return sungEndMs;
        sungEndDocument = document;
        sungEndMs = ResponseCreditOutro.lastVocalEndMs(document);
        return sungEndMs;
    }

    private void synchronizeTrackBeforeSubscription() {
        SpotifyTrack liveTrack = hook.getCurrentTrackSafely();
        String liveId = liveTrack == null ? "" : LyricUtils.trackIdFromUri(liveTrack.uri);
        if (liveId.equals(currentId)) return;
        currentId = liveId;
        projectionRevision.incrementAndGet();
        loadedId = "";
        loadingId = "";
        cardDocument = null;
        artworkDocument = null;
        card.clear();
        artworkOverlay.clearDocument();
        deactivateTheater(true, false);
        theaterMediaDirty = true;
        theaterMediaSettleChecksRemaining = theaterEnabled && theaterView != null
                ? THEATER_MEDIA_START_SETTLE_CHECKS : 0;
        clearTheaterMediaArt();
        artworkTargetHost.invalidate();
        lastIdx = Integer.MIN_VALUE;
        clearMiniProjection();
        placeholderShown = false;
    }

    void stop() {
        running = false;
        projectionRevision.incrementAndGet();
        fetchGen++;
        if (lyricRequest != null) lyricRequest.close();
        lyricRequest = null;
        loadingId = "";
        if (sessionSubscription != null) sessionSubscription.close();
        sessionSubscription = null;
        artworkBackLifecycle.stop();
        artworkOverlay.hideOverlay();
        clearTheaterMediaArt();
        deactivateTheater(true, false);
        cachedTheaterMedia = new NowPlayingArtworkTargetResolver.TheaterResolution(
                NowPlayingArtworkTargetResolver.TheaterMediaKind.NONE, null);
        theaterMediaSettleChecksRemaining = 0;
        clearPendingCanvasTransfer();
        unregisterPreferenceListener();
        frameLoopContinuous = false;
        cancelPendingFrame();
        handler.removeCallbacks(idleFrameProbe);
        handler.removeCallbacksAndMessages(null);
    }

    boolean consumeArtworkBack() {
        if (!artworkOverlay.isOverlayVisible()) return false;
        closeArtwork();
        return true;
    }

    private void onFrame(long nowMs) {
        float deltaSeconds = lastFrameMs <= 0L ? (1f / 60f)
                : Math.max(1f / 120f, Math.min(1f / 15f, (nowMs - lastFrameMs) / 1000f));
        lastFrameMs = nowMs;
        framePositionMs = NO_POSITION_MS;
        frameHadTrack = false;
        framePlaying = hook.isPlayerActuallyPlaying();
        SpotifyTrack track = currentTrackThrottled(nowMs);
        if (track == null) return;
        frameHadTrack = true;
        String id = LyricUtils.trackIdFromUri(track.uri);

        evaluatePendingCanvasTransfer(id, nowMs);

        // On track change, drop the previous song's line immediately so a no-lyric next song can't
        // show a stale lyric while (or instead of) loading.
        if (!id.equals(currentId)) {
            boolean artworkWasVisible = artworkOverlay.isOverlayVisible();
            if (artworkWasVisible && !LyricsShellChromeConfig.read(config).stayInLyrics) {
                closeArtwork();
            }
            currentId = id;
            projectionRevision.incrementAndGet();
            artworkTargetHost.invalidate();
            artworkTargetRefreshesRemaining = artworkWasVisible ? 3 : 0;
            boolean keepCoverTheaterAlive = theaterEnabled && theaterExpanded && theaterView != null
                    && !theaterView.isExitingMode()
                    && theaterView.getPresentation() == NowPlayingTheaterView.Presentation.COVER_THEATER;
            if (keepCoverTheaterAlive) {
                // Keep full-bleed ambient bg & stock video-bg layout conversion alive across
                // cover-to-cover track changes so the next song never flashes static big cover art.
                theaterView.clearLyricsOnly();
            } else {
                deactivateTheater(true, false);
            }
            theaterMediaDirty = true;
            theaterMediaSettleChecksRemaining = theaterEnabled && theaterView != null
                    ? THEATER_MEDIA_START_SETTLE_CHECKS : 0;
            clearTheaterMediaArt();
            card.clearAnimated();
            lastIdx = Integer.MIN_VALUE;
            clearMiniProjection();
            placeholderShown = false;
            loadingShimmerShown = false;
            loadingStartedAtMs = 0L;
            nextFetchAllowedMs = 0L;
            cardDocument = null;
            artworkDocument = null;
            artworkOverlay.clearDocument();
            loadedId = "";
        }

        updateArtworkTarget(nowMs);
        refreshTheaterMediaIfNeeded(nowMs);

        // Track-change / fetch check is throttled — only the gradient needs per-frame work.
        if (nowMs - lastTrackCheckMs > 400) {
            lastTrackCheckMs = nowMs;
            if (!id.isEmpty() && nowMs >= nextFetchAllowedMs
                    && !id.equals(loadedId) && !id.equals(loadingId) && !id.equals(failedId)) {
                fetch(track, id);
            }
        }
        // No lyrics for this track → expanded COVER tracks still keep stock video-bg conversion;
        // 1-line mode / non-cover tracks show a ♪ placeholder (set once).
        if (id.equals(failedId)) {
            NowPlayingArtworkTargetResolver.ActiveSurface noLyricsSurface =
                    routeActiveSurface(track, id, false);
            if (noLyricsSurface == NowPlayingArtworkTargetResolver.ActiveSurface.THEATER) {
                if (theaterView != null) theaterView.clearLyricsOnly();
                return;
            }
            if (shouldSuppressLiveCardWhileTheaterSettling(
                    theaterEnabled, theaterExpanded, theaterView != null,
                    artworkTargetHost.theaterGeometry().ready,
                    cachedTheaterMedia.kind, theaterMediaDirty, theaterMediaSettleChecksRemaining)) {
                return;
            }
            loadingShimmerShown = false;
            if (!placeholderShown) { card.setInterlude(true); placeholderShown = true; }
            return;
        }
        if (cardDocument == null || !id.equals(loadedId)) {
            NowPlayingArtworkTargetResolver.ActiveSurface loadingSurface =
                    routeActiveSurface(track, id, false);
            if (loadingSurface == NowPlayingArtworkTargetResolver.ActiveSurface.THEATER) {
                if (theaterView != null) theaterView.clearLyricsOnly();
                return;
            }
            if (shouldSuppressLiveCardWhileTheaterSettling(
                    theaterEnabled, theaterExpanded, theaterView != null,
                    artworkTargetHost.theaterGeometry().ready,
                    cachedTheaterMedia.kind, theaterMediaDirty, theaterMediaSettleChecksRemaining)) {
                return;
            }
            if (id.equals(loadingId) && !loadingShimmerShown
                    && loadingStartedAtMs > 0L && nowMs - loadingStartedAtMs >= LOADING_SHIMMER_DELAY_MS) {
                card.setLoadingShimmer();
                loadingShimmerShown = true;
            }
            return; // not loaded for THIS track → stay cleared or shimmering
        }

        long pos = renderConfig.adjustedPositionMs(
                hook.readBestMeasuredProgressMs(track, framePlaying));
        framePositionMs = pos;

        boolean syncedReady = !isUnsyncedDocument(cardDocument)
                && cardDocument.appliedLines != null && !cardDocument.appliedLines.isEmpty();
        NowPlayingArtworkTargetResolver.ActiveSurface activeSurface =
                routeActiveSurface(track, id, syncedReady);

        if (activeSurface == NowPlayingArtworkTargetResolver.ActiveSurface.ARTWORK) {
            if (artworkDocument != null) artworkOverlay.renderFrame(pos, deltaSeconds);
        } else if (activeSurface == NowPlayingArtworkTargetResolver.ActiveSurface.THEATER) {
            if (theaterView != null) {
                if (!syncedReady) {
                    theaterView.clearLyricsOnly();
                } else if (theaterView.isShowingLyrics()) {
                    theaterView.renderFrame(pos, deltaSeconds);
                }
            }
            return;
        }
        if (shouldSuppressLiveCardWhileTheaterSettling(
                theaterEnabled, theaterExpanded, theaterView != null,
                artworkTargetHost.theaterGeometry().ready,
                cachedTheaterMedia.kind, theaterMediaDirty, theaterMediaSettleChecksRemaining)) {
            // Avoid a fleeting 1-line card/note flash while Theater waits for NowPlayingActivity's
            // carousel cover/video layout to bind on entry.
            return;
        }

        if (card.renderCreditOutro(cardDocument, pos)) {
            lastIdx = Integer.MIN_VALUE;
            return;
        }

        // Unsynced lyrics: no line tracks playback, so the live card can't karaoke-follow —
        // show the interlude indicator (set once) and leave reading to the fullscreen screen.
        if (isUnsyncedDocument(cardDocument)) {
            if (!placeholderShown) { card.setInterlude(renderConfig.interludeNoteIcon); placeholderShown = true; }
            return;
        }

        List<AppliedLine> lines = cardDocument.appliedLines;
        if (lines == null || lines.isEmpty()) return;
        int idx = LyricTimeline.findPrimaryActiveRow(lines, pos);
        if (idx < 0 || idx >= lines.size()) {
            if (lastIdx != -1) { card.clearAnimated(); lastIdx = -1; }
            return;
        }
        AppliedLine cur = lines.get(idx);
        AppliedLine miniLine = projectMiniLine(cur, pos);
        boolean lineChanged = idx != lastIdx;
        if (idx != lastIdx) {
            lastIdx = idx;
        }
        card.renderLine(activity, miniLine, renderConfig, pos, deltaSeconds,
                cardDocument,
                this::segmentRomanizedText,
                lineChanged);
    }

    /**
     * The fullscreen surface mounts lead and background rows separately. The compact card has
     * room for one row, so keep any simultaneously active parenthetical/background lyric in that
     * row instead of silently dropping it. The projection deliberately has no word list: its
     * karaoke fill is therefore driven by the projected line's own start/end window.
     */
    private AppliedLine projectMiniLine(AppliedLine lead, long positionMs) {
        if (lead == null || lead.sourceLine == null) return lead;
        StringBuilder text = new StringBuilder(lead.text == null ? "" : lead.text);
        StringBuilder romanized = new StringBuilder(LyricsRowViewFactory.displayReading(lead));
        StringBuilder translated = new StringBuilder(LyricsRowViewFactory.displayTranslation(lead));
        StringBuilder key = new StringBuilder();
        for (AppliedLine background : activeBackgroundRows(cardDocument, lead, positionMs)) {
            if (key.length() > 0) key.append('');
            key.append(background.startMs).append(':').append(background.endMs).append(':').append(background.text);
            appendMiniPart(text, background.text);
            appendMiniPart(romanized, LyricsRowViewFactory.displayReading(background));
            appendMiniPart(translated, LyricsRowViewFactory.displayTranslation(background));
        }
        String backgroundKey = key.toString();
        if (backgroundKey.isEmpty()) return lead;
        if (miniProjectedSource == lead && backgroundKey.equals(miniProjectedBackgroundKey)) {
            return miniProjectedLine;
        }
        AppliedLine projected = new AppliedLine();
        projected.text = text.toString();
        projected.romanizedText = romanized.toString();
        projected.translatedText = translated.toString();
        projected.startMs = lead.startMs;
        projected.endMs = Math.max(projected.startMs + 1, lead.endMs);
        projected.totalMs = projected.endMs - projected.startMs;
        projected.oppositeAligned = lead.oppositeAligned;
        miniProjectedSource = lead;
        miniProjectedBackgroundKey = backgroundKey;
        miniProjectedLine = projected;
        return projected;
    }

    static List<AppliedLine> activeBackgroundRows(LyricsDocument document, AppliedLine lead, long positionMs) {
        java.util.ArrayList<AppliedLine> rows = new java.util.ArrayList<>();
        if (document == null || lead == null || lead.sourceLine == null) return rows;
        for (AppliedLine row : document.appliedLines) {
            if (row != null && row.bgLine && row.sourceLine == lead.sourceLine
                    && LyricTimeline.isRowActiveAt(row, positionMs) && !LyricUtils.isBlank(row.text)) rows.add(row);
        }
        return rows;
    }

    private static void appendMiniPart(StringBuilder target, String value) {
        if (LyricUtils.isBlank(value)) return;
        if (target.length() > 0) target.append('\n');
        target.append(value);
    }

    private void clearMiniProjection() {
        miniProjectedLine = null;
        miniProjectedSource = null;
        miniProjectedBackgroundKey = "";
    }

    private void handleCardTap() {
        refreshConfig();
        requestFrame();
        LiveCardTapMode mode = config.get(Settings.LIVE_CARD_TAP_MODE, LiveCardTapMode.class);
        if (mode == LiveCardTapMode.OFF) return;
        long now = SystemClock.uptimeMillis();
        if (mode == LiveCardTapMode.SINGLE_TAP) {
            onCardTapConfirmed();
            return;
        }
        if (now - lastCardTapMs <= 340L) {
            lastCardTapMs = 0L;
            onCardTapConfirmed();
        } else {
            lastCardTapMs = now;
        }
    }

    private void onCardTapConfirmed() {
        if (canToggleIntoTheater()) {
            toggleTheaterMode(true);
            return;
        }
        openConfiguredTapTarget();
    }

    private boolean canToggleIntoTheater() {
        if (!theaterEnabled || theaterView == null || artworkOverlay.isOverlayVisible()) return false;
        TheaterGeometry geo = artworkTargetHost.theaterGeometry();
        if (!geo.ready || geo.safeHeightPx < dp(140)) return false;
        if (theaterMediaDirty
                || cachedTheaterMedia.kind == NowPlayingArtworkTargetResolver.TheaterMediaKind.NONE) {
            theaterMediaDirty = true;
            refreshTheaterMediaIfNeeded(monotonicNowMs());
        }
        if (cachedTheaterMedia.kind == NowPlayingArtworkTargetResolver.TheaterMediaKind.COVER) {
            return true;
        }
        boolean syncedReady = cardDocument != null && artworkDocument != null
                && !isUnsyncedDocument(cardDocument)
                && cardDocument.appliedLines != null && !cardDocument.appliedLines.isEmpty();
        if (cachedTheaterMedia.kind == NowPlayingArtworkTargetResolver.TheaterMediaKind.CANVAS_PORTRAIT) {
            return syncedReady;
        }
        if (cachedTheaterMedia.kind == NowPlayingArtworkTargetResolver.TheaterMediaKind.VIDEO_LANDSCAPE
                && cachedTheaterMedia.target != null && syncedReady) {
            int localVideoBottom = cachedTheaterMedia.target.fullBottom - geo.bleedTopPx;
            int belowVideoTopPx = Math.max(geo.topInsetPx, localVideoBottom + dp(8));
            int localFooterTop = geo.theaterHeightPx - geo.bottomInsetPx;
            return (localFooterTop - belowVideoTopPx) >= dp(90);
        }
        return false;
    }

    private void toggleTheaterMode(boolean animate) {
        if (!theaterEnabled || theaterView == null) return;
        boolean nextExpanded = !theaterExpanded;
        theaterExpanded = nextExpanded;
        preferences.edit().putBoolean(PREF_THEATER_EXPANDED, nextExpanded).apply();
        if (nextExpanded) {
            pendingModeEnterAnimate = animate;
            requestFrame();
            return;
        }
        pendingModeEnterAnimate = false;
        boolean restoreSmallArt = videoLayoutConvertedActive
                || cachedTheaterMedia.kind == NowPlayingArtworkTargetResolver.TheaterMediaKind.COVER;
        videoLayoutConvertedActive = false;
        artworkTargetHost.setTheaterVideoLayoutConverted(false, restoreSmallArt, animate);
        setCardFrozenForTheater(false, animate);
        if (animate && theaterView.isActiveOnScreen()) {
            theaterView.animateExitAndHide(() -> {
                if (!theaterExpanded) {
                    artworkTargetHost.setTheaterFullBleedClipEnabled(false);
                }
                requestFrame();
            });
        } else {
            artworkTargetHost.setTheaterFullBleedClipEnabled(false);
            theaterView.hideAndClear();
        }
        requestFrame();
    }

    private void openConfiguredTapTarget() {
        String target = config.get(com.eza.spicyex.Settings.LIVE_CARD_TAP_TARGET);
        NowPlayingArtworkTargetResolver.Resolution resolution = artworkTargetHost.resolve(true);
        NowPlayingArtworkTargetResolver.OpenAction action =
                NowPlayingArtworkTargetResolver.openAction(target, resolution);
        if (action == NowPlayingArtworkTargetResolver.OpenAction.ARTWORK) {
            clearPendingCanvasTransfer();
            // Strict mutual exclusion: clear Theater before Artwork mounts the shared document.
            deactivateTheater(true, false);
            lastStableArtworkTarget = NowPlayingArtworkTargetResolver.Kind.COVER;
            artworkUnavailableGraceArmed = false;
            artworkUnavailableRetriesRemaining = 0;
            artworkOverlay.setDocument(artworkDocument, renderConfig);
            artworkOverlay.showOverlay();
            artworkBackLifecycle.start();
            requestFrame();
        } else {
            hook.launchNativeLyricsFullscreen(activity);
        }
    }

    private void handleTheaterMediaInvalidated(boolean videoAppeared) {
        theaterMediaDirty = true;
        if (videoAppeared && theaterView != null) {
            // Do not paint even a single Canvas or cover frame over changed/landscape/new video
            // geometry, and never hide Spotify's own small artwork when transitioning onto a video
            // track. Same-bounds portrait Canvas handoffs emit videoAppeared=false from the host.
            videoLayoutConvertedActive = false;
            artworkTargetHost.setTheaterVideoLayoutConverted(false, false, false);
            artworkTargetHost.setTheaterFullBleedClipEnabled(false);
            theaterView.hideAndClear();
        }
        requestFrame();
    }

    private void refreshTheaterMediaIfNeeded(long nowMs) {
        if (theaterView == null || !theaterEnabled) {
            theaterMediaSettleChecksRemaining = 0;
            return;
        }
        long retryIntervalMs = theaterMediaRetryIntervalMs(cachedTheaterMedia.kind);
        if (!shouldRunTheaterMediaCheck(theaterMediaDirty, theaterMediaSettleChecksRemaining,
                lastTheaterMediaCheckMs, nowMs, retryIntervalMs)) {
            return;
        }
        if (!theaterMediaDirty) {
            theaterMediaSettleChecksRemaining--;
            artworkTargetHost.invalidate();
        }
        theaterMediaDirty = false;
        lastTheaterMediaCheckMs = nowMs;
        cachedTheaterMedia = artworkTargetHost.resolveTheaterMedia();
        if (cachedTheaterMedia.kind != NowPlayingArtworkTargetResolver.TheaterMediaKind.NONE
                && theaterMediaSettleChecksRemaining > THEATER_MEDIA_RESOLVED_SETTLE_CHECKS) {
            theaterMediaSettleChecksRemaining = THEATER_MEDIA_RESOLVED_SETTLE_CHECKS;
        }
    }

    private NowPlayingArtworkTargetResolver.ActiveSurface routeActiveSurface(
            SpotifyTrack track,
            String trackId,
            boolean syncedReady
    ) {
        TheaterGeometry geo = artworkTargetHost.theaterGeometry();
        int minSafePx = dp(140);
        int minBelowVideoPx = dp(90);
        int belowVideoTopPx = 0;
        int belowVideoHeightPx = 0;
        if (cachedTheaterMedia.kind == NowPlayingArtworkTargetResolver.TheaterMediaKind.VIDEO_LANDSCAPE
                && cachedTheaterMedia.target != null && geo.ready) {
            int localVideoBottom = cachedTheaterMedia.target.fullBottom - geo.bleedTopPx;
            belowVideoTopPx = Math.max(geo.topInsetPx, localVideoBottom + dp(8));
            int localFooterTop = geo.theaterHeightPx - geo.bottomInsetPx;
            belowVideoHeightPx = Math.max(0, localFooterTop - belowVideoTopPx);
        }
        NowPlayingArtworkTargetResolver.ActiveSurface surface =
                NowPlayingArtworkTargetResolver.selectActiveSurface(
                        artworkOverlay.isOverlayVisible(),
                        theaterEnabled,
                        theaterExpanded,
                        theaterView != null && geo.ready,
                        geo.safeHeightPx >= minSafePx,
                        syncedReady && artworkDocument != null,
                        cachedTheaterMedia.kind,
                        belowVideoHeightPx,
                        minBelowVideoPx);
        if (surface != NowPlayingArtworkTargetResolver.ActiveSurface.THEATER) {
            if (surface == NowPlayingArtworkTargetResolver.ActiveSurface.ARTWORK) {
                deactivateTheater(true, false);
            } else if (theaterView == null || !theaterView.isExitingMode()) {
                deactivateTheater(false, false);
            }
            return surface;
        }

        // Strict mutual exclusion: Theater runs only while Artwork is hidden and cleared.
        artworkOverlay.hideOverlay();
        boolean animateEnter = pendingModeEnterAnimate;
        pendingModeEnterAnimate = false;

        theaterView.applyBleedPadding(geo.bleedLeftPx, geo.bleedTopPx, geo.bleedRightPx, geo.bleedBottomPx);
        theaterView.applySafeInsets(geo.topInsetPx, geo.bottomInsetPx, belowVideoTopPx);
        NowPlayingTheaterView.Presentation presentation = selectTheaterPresentation(
                cachedTheaterMedia.kind);
        if (syncedReady && artworkDocument != null
                && (theaterView.getPresentation() == NowPlayingTheaterView.Presentation.HIDDEN
                        || theaterView.isExitingMode())) {
            theaterView.setDocument(artworkDocument, renderConfig);
        }
        boolean convertCoverToVideoLayout =
                presentation == NowPlayingTheaterView.Presentation.COVER_THEATER;
        if (convertCoverToVideoLayout) {
            updateTheaterTrackArt(track, trackId);
            theaterView.updateAmbientTrack(track, syncedReady ? artworkDocument : null);
            theaterView.setAmbientPlaying(framePlaying);
        } else if (videoLayoutConvertedActive) {
            videoLayoutConvertedActive = false;
            artworkTargetHost.setTheaterVideoLayoutConverted(false, false, false);
        }
        boolean usesFullBleed = presentation == NowPlayingTheaterView.Presentation.COVER_THEATER
                || presentation == NowPlayingTheaterView.Presentation.CANVAS_FULL
                || presentation == NowPlayingTheaterView.Presentation.BELOW_VIDEO;
        artworkTargetHost.setTheaterFullBleedClipEnabled(usesFullBleed);

        if (animateEnter) {
            final boolean shouldConvertCover = convertCoverToVideoLayout;
            theaterView.setPresentation(presentation, true, () -> {
                if (!running || !theaterEnabled || !theaterExpanded) return;
                if (shouldConvertCover) {
                    videoLayoutConvertedActive = true;
                    artworkTargetHost.setTheaterVideoLayoutConverted(true, false, true);
                }
                setCardFrozenForTheater(true, true);
                requestFrame();
            });
        } else {
            theaterView.setPresentation(presentation, false);
            if (!theaterView.isPendingModeEnter()) {
                if (convertCoverToVideoLayout) {
                    videoLayoutConvertedActive = true;
                    // Always route through the host binding's authoritative, idempotent boundary so
                    // steady frames preserve in-flight cover animations while same-turn detach/reattach
                    // recovers conversion without controller-side shadow state going stale.
                    artworkTargetHost.setTheaterVideoLayoutConverted(true, false, false);
                }
                setCardFrozenForTheater(true, false);
            }
        }
        return surface;
    }

    private static NowPlayingTheaterView.Presentation selectTheaterPresentation(
            NowPlayingArtworkTargetResolver.TheaterMediaKind mediaKind
    ) {
        if (mediaKind == NowPlayingArtworkTargetResolver.TheaterMediaKind.COVER) {
            return NowPlayingTheaterView.Presentation.COVER_THEATER;
        }
        if (mediaKind == NowPlayingArtworkTargetResolver.TheaterMediaKind.CANVAS_PORTRAIT) {
            return NowPlayingTheaterView.Presentation.CANVAS_FULL;
        }
        if (mediaKind == NowPlayingArtworkTargetResolver.TheaterMediaKind.VIDEO_LANDSCAPE) {
            return NowPlayingTheaterView.Presentation.BELOW_VIDEO;
        }
        return NowPlayingTheaterView.Presentation.HIDDEN;
    }

    private void deactivateTheater(boolean clearDocument, boolean animate) {
        if (theaterView != null) {
            boolean alreadyInactive = theaterView.getPresentation() == NowPlayingTheaterView.Presentation.HIDDEN
                    && theaterView.getVisibility() != View.VISIBLE
                    && !cardFrozenForTheater
                    && !videoLayoutConvertedActive;
            if (!alreadyInactive || clearDocument) {
                boolean restoreSmallArt = videoLayoutConvertedActive
                        && cachedTheaterMedia.kind == NowPlayingArtworkTargetResolver.TheaterMediaKind.COVER;
                videoLayoutConvertedActive = false;
                artworkTargetHost.setTheaterVideoLayoutConverted(false, restoreSmallArt, animate);
                artworkTargetHost.setTheaterFullBleedClipEnabled(false);
                if (clearDocument) theaterView.clearDocument();
                theaterView.hideAndClear();
            }
        }
        setCardFrozenForTheater(false, animate);
    }

    private void setCardFrozenForTheater(boolean frozen, boolean animate) {
        if (cardFrozenForTheater == frozen) return;
        cardFrozenForTheater = frozen;
        card.animate().cancel();
        card.setFrozenForTheater(frozen);
        if (frozen) {
            // Keep the footer card View.VISIBLE at alpha=0 (never INVISIBLE/GONE) so Spotify's
            // animateLayoutChanges LayoutTransition never starts a 300 ms DISAPPEARING fade or
            // flashes the card back at alpha=1 inside mDisappearingChildren.
            if (animate && Motion.animationsEnabled() && card.isAttachedToWindow()
                    && card.getVisibility() == View.VISIBLE && card.getAlpha() > 0.01f) {
                card.animate()
                        .alpha(0f)
                        .translationY(-dp(14))
                        .setStartDelay(0L)
                        .setDuration(Motion.dur(140))
                        .setInterpolator(CARD_TRANSITION_INTERPOLATOR)
                        .withLayer()
                        .withEndAction(() -> {
                            if (cardFrozenForTheater) {
                                card.setAlpha(0f);
                                card.setTranslationY(0f);
                                if (loadingShimmerShown) {
                                    card.clear();
                                    loadingShimmerShown = false;
                                }
                            }
                        })
                        .start();
            } else {
                card.setAlpha(0f);
                card.setTranslationY(0f);
                if (loadingShimmerShown) {
                    card.clear();
                    loadingShimmerShown = false;
                }
            }
        } else {
            lastIdx = Integer.MIN_VALUE;
            placeholderShown = false;
            loadingShimmerShown = false;
            card.invalidateMountedContent();
            if (card.getVisibility() != View.VISIBLE) {
                card.setVisibility(View.VISIBLE);
            }
            if (animate && Motion.animationsEnabled() && card.isAttachedToWindow()) {
                card.setAlpha(0f);
                card.setTranslationY(-dp(10));
                card.animate()
                        .alpha(1f)
                        .translationY(0f)
                        .setStartDelay(Motion.dur(200))
                        .setDuration(Motion.dur(320))
                        .setInterpolator(CARD_TRANSITION_INTERPOLATOR)
                        .withLayer()
                        .start();
            } else {
                card.setAlpha(1f);
                card.setTranslationY(0f);
            }
        }
    }

    private void updateTheaterTrackArt(SpotifyTrack track, String trackId) {
        if (theaterView == null || track == null || trackId.isEmpty()) return;
        boolean alreadyLoadedTrack = trackId.equals(theaterMediaArtTrackId);
        if (alreadyLoadedTrack && theaterMiniCoverBitmap != null) {
            if (!theaterMiniCoverBitmap.isRecycled()) {
                artworkTargetHost.setTheaterSmallArtFallback(theaterMiniCoverBitmap);
            }
            return;
        }
        long now = SystemClock.uptimeMillis();
        if (alreadyLoadedTrack) {
            if (theaterArtRetryCount >= THEATER_ART_MAX_RETRIES
                    || now - lastTheaterArtRetryMs < THEATER_ART_RETRY_INTERVAL_MS) {
                return;
            }
            theaterArtRetryCount++;
        } else {
            clearTheaterMediaArt();
            theaterMediaArtTrackId = trackId;
        }
        lastTheaterArtRetryMs = now;
        Bitmap snap = SpotifyArtworkCache.snapshot(track.imageId, track.uri);
        if (snap != null && !snap.isRecycled()) {
            theaterMiniCoverBitmap = snap;
            artworkTargetHost.setTheaterSmallArtFallback(snap);
        }
    }

    private void clearTheaterMediaArt() {
        artworkTargetHost.setTheaterSmallArtFallback(null);
        if (theaterMiniCoverBitmap != null) {
            if (!theaterMiniCoverBitmap.isRecycled()) theaterMiniCoverBitmap.recycle();
            theaterMiniCoverBitmap = null;
        }
        theaterMediaArtTrackId = "";
        lastTheaterArtRetryMs = 0L;
        theaterArtRetryCount = 0;
    }

    private int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    private void closeArtwork() {
        closeArtwork(true);
    }

    private void closeArtwork(boolean clearPendingTransfer) {
        artworkBackLifecycle.stop();
        artworkOverlay.hideOverlay();
        artworkUnavailableGraceArmed = false;
        artworkUnavailableRetriesRemaining = 0;
        if (clearPendingTransfer) clearPendingCanvasTransfer();
        requestFrame();
    }

    private void expandArtwork() {
        closeArtwork();
        hook.launchNativeLyricsFullscreen(activity);
    }

    private void onArtworkTargetInvalidated(NowPlayingArtworkTargetResolver.Kind kind) {
        if (!artworkOverlay.isOverlayVisible()) return;
        if (kind == NowPlayingArtworkTargetResolver.Kind.CANVAS) {
            armPendingCanvasTransfer();
            closeArtwork(false);
            return;
        }
        closeArtwork();
    }

    private void updateArtworkTarget(long nowMs) {
        if (!artworkOverlay.isOverlayVisible() || nowMs - lastArtworkTargetCheckMs < 250L) return;
        lastArtworkTargetCheckMs = nowMs;
        boolean boundedRefreshPending = artworkTargetRefreshesRemaining > 0;
        if (boundedRefreshPending) {
            artworkTargetHost.invalidate();
            artworkTargetRefreshesRemaining--;
        }
        NowPlayingArtworkTargetResolver.Resolution resolution = artworkTargetHost.resolve(true);
        NowPlayingArtworkTargetResolver.UnavailableGrace grace =
                NowPlayingArtworkTargetResolver.unavailableGrace(
                        lastStableArtworkTarget,
                        resolution.kind,
                        artworkUnavailableGraceArmed,
                        artworkUnavailableRetriesRemaining);
        artworkUnavailableGraceArmed = grace.armed;
        artworkUnavailableRetriesRemaining = grace.retriesRemaining;
        if (grace.defer) {
            artworkTargetHost.invalidate();
            return;
        }
        NowPlayingArtworkTargetResolver.TrackChangeAction action =
                NowPlayingArtworkTargetResolver.trackChangeAction(
                        true,
                        true,
                        lastStableArtworkTarget,
                        resolution.kind);
        if (resolution.kind == NowPlayingArtworkTargetResolver.Kind.COVER
                || resolution.kind == NowPlayingArtworkTargetResolver.Kind.CANVAS) {
            NowPlayingArtworkTargetResolver.Kind previous = lastStableArtworkTarget;
            if (action == NowPlayingArtworkTargetResolver.TrackChangeAction.TRANSFER_FULLSCREEN
                    && previous == NowPlayingArtworkTargetResolver.Kind.COVER) {
                armPendingCanvasTransfer();
                closeArtwork(false);
                lastStableArtworkTarget = NowPlayingArtworkTargetResolver.Kind.CANVAS;
                return;
            }
            lastStableArtworkTarget = resolution.kind;
        }
        if (action == NowPlayingArtworkTargetResolver.TrackChangeAction.CLOSE_ARTWORK) closeArtwork();
    }

    private void armPendingCanvasTransfer() {
        if (pendingCanvasTransfer) return;
        pendingCanvasTransfer = true;
        pendingCanvasTrackId = currentId;
        pendingCanvasAtMs = monotonicNowMs();
        requestFrame();
    }

    private void evaluatePendingCanvasTransfer(String nextTrackId, long nowMs) {
        if (!pendingCanvasTransfer) return;
        boolean trackChanged = !pendingCanvasTrackId.equals(nextTrackId);
        NowPlayingArtworkTargetResolver.Kind target = NowPlayingArtworkTargetResolver.Kind.NONE;
        if (!trackChanged && isCanvasTransferSettled(pendingCanvasAtMs, nowMs)) {
            target = artworkTargetHost.resolve(false).kind;
        }
        NowPlayingArtworkTargetResolver.PendingCanvasAction action =
                NowPlayingArtworkTargetResolver.pendingCanvasAction(
                        true, pendingCanvasTrackId, nextTrackId,
                        LyricsShellChromeConfig.read(config).stayInLyrics,
                        Math.max(0L, nowMs - pendingCanvasAtMs),
                        CANVAS_TRANSFER_SETTLE_MS, target);
        if (action == NowPlayingArtworkTargetResolver.PendingCanvasAction.WAIT) return;
        clearPendingCanvasTransfer();
        if (action == NowPlayingArtworkTargetResolver.PendingCanvasAction.LAUNCH_FULLSCREEN) {
            hook.launchNativeLyricsFullscreen(activity);
        }
    }

    private void clearPendingCanvasTransfer() {
        pendingCanvasTransfer = false;
        pendingCanvasTrackId = "";
        pendingCanvasAtMs = 0L;
    }

    private void refreshPreferences() {
        preferenceRefreshPosted = false;
        if (!running) return;
        if (refreshConfig()) lastIdx = Integer.MIN_VALUE;
        requestFrame();
    }

    private void schedulePreferenceRefresh() {
        if (!running || preferenceRefreshPosted) return;
        preferenceRefreshPosted = true;
        handler.post(preferenceRefreshRunnable);
    }

    private void registerPreferenceListener() {
        if (preferencesRegistered) return;
        preferences.registerOnSharedPreferenceChangeListener(preferenceListener);
        preferencesRegistered = true;
    }

    private void unregisterPreferenceListener() {
        if (!preferencesRegistered) return;
        preferences.unregisterOnSharedPreferenceChangeListener(preferenceListener);
        preferencesRegistered = false;
        preferenceRefreshPosted = false;
        handler.removeCallbacks(preferenceRefreshRunnable);
    }

    private void fetch(SpotifyTrack track, final String id) {
        if (lyricRequest != null) lyricRequest.close();
        loadingId = id;
        loadingStartedAtMs = monotonicNowMs();
        loadingShimmerShown = false;
        final int gen = ++fetchGen;
        try {
        lyricRequest = hook.fetchLyrics(track, new NativeSpicyLyricsHook.LyricsResultCallback() {
            @Override
            public void onSuccess(LyricsDocument doc) {
                // SessionSubscription owns document delivery, including later processing upgrades.
            }

            @Override
            public void onError(String error) {
                handler.post(() -> {
                    if (gen != fetchGen) return;
                    loadingId = "";
                    loadingStartedAtMs = 0L;
                    if (LyricsFetchErrors.isDurableNoLyrics(error)) {
                        loadingShimmerShown = false;
                        failedId = id; // durable no lyrics — keep the placeholder and avoid retry spam
                        return;
                    }
                    // Transient provider/network/native misses should retry, but not every frame.
                    if (id.equals(currentId)) {
                        if (loadingShimmerShown) {
                            card.clearAnimated();
                            loadingShimmerShown = false;
                        }
                        nextFetchAllowedMs = monotonicNowMs() + 5000L;
                    }
                });
            }
        });
        } catch (Throwable t) {
            // A synchronous fetch failure must not leave loadingId stuck (blocks all retries).
            loadingId = "";
            nextFetchAllowedMs = monotonicNowMs() + 5000L;
        }
    }

    private void acceptSessionDocument(LyricsSessionManager.Snapshot snapshot, LyricsDocument doc) {
        String id = LyricUtils.trackIdFromUri(snapshot.trackUri);
        SpotifyTrack liveTrack = hook.getCurrentTrackSafely();
        String liveId = liveTrack == null ? "" : LyricUtils.trackIdFromUri(liveTrack.uri);
        if (!NowPlayingSessionGuard.matchesCurrentTrack(id, liveId, currentId)) return;
        int generation = snapshot.generation;
        final boolean replayRequired = authoritativeReplayRequired;
        LyricsRenderConfig fetchConfig = renderConfig;
        ChineseCharacterForm fetchCharacterForm = currentCharacterForm();
        // Fast-path same-base derived updates (streamed AI lines, Google preview, reading gap
        // fill) directly on the main thread so rapid partials never supersede each other in
        // LYRICS_IO and drop before reaching the live card / artwork overlay.
        if (!replayRequired && id.equals(loadedId) && cardDocument != null && artworkDocument != null
                && cardDocument.chineseCharacterForm == fetchCharacterForm
                && artworkDocument.chineseCharacterForm == fetchCharacterForm
                && LyricsDocumentProcessor.sameCanonicalBase(cardDocument, doc)) {
            projectionRevision.incrementAndGet();
            LyricsDocument nextCardDocument = LyricsDocument.copyOf(doc);
            if (nextCardDocument != null) {
                nextCardDocument.chineseCharacterForm = fetchCharacterForm;
                applyCharacterForm(nextCardDocument, fetchCharacterForm);
                if (tryMergeMountedProjection(id, nextCardDocument, false)) return;
            }
        }
        long revision = projectionRevision.incrementAndGet();
        RomanizationOptions fetchOptions = romanizationOptions().forDocument(doc);
        NativeRuntime.LYRICS_IO.execute(() -> {
            try {
                if (isProjectionStale(id, generation, revision)) return;
                // Detached: the worker must never mutate the session's document or the mounted
                // documents. Both are read on the main thread while this runs.
                LyricsDocument nextCardDocument = LyricsDocument.copyOf(doc);
                if (nextCardDocument == null) return;
                nextCardDocument.chineseCharacterForm = fetchCharacterForm;
                LyricsDocumentProcessor.applyProcessedCachePreservingAi(
                        activity.getApplicationContext(), nextCardDocument,
                        fetchOptions, NativeRuntime.GOOGLE_PROCESSING_VERSION);
                if (isProjectionStale(id, generation, revision)) return;
                // Same as fullscreen: the composed document already carries span readings from the
                // session's Sound artifact, so only derive when it does not.
                if (LyricsDocumentProcessor.needsSurfaceLocalRomanization(nextCardDocument)) {
                    prepareSurfaceRomanization(nextCardDocument, fetchConfig, fetchOptions,
                            fetchConfig != null && (fetchConfig.transliterationEnabled
                                    || fetchConfig.liveCardShowTransliteration));
                }
                if (isProjectionStale(id, generation, revision)) return;
                LyricsDocument nextArtworkDocument = LyricsDocument.copyOf(nextCardDocument);
                if (nextArtworkDocument == null) return;
                if (isProjectionStale(id, generation, revision)) return;
                LyricTimeline.applySyncedRows(nextCardDocument);
                if (isProjectionStale(id, generation, revision)) return;
                LyricTimeline.applySyncedRows(nextArtworkDocument);
                if (isProjectionStale(id, generation, revision)) return;
                // The guarded merge, applied-row refresh, and invalidation run together on the
                // main thread, like fullscreen's commitAndRenderDocument: a worker that passed
                // an earlier guard can no longer overwrite a newer publication and then discard
                // its own invalidation as stale.
                handler.post(() -> {
                    if (isProjectionStale(id, generation, revision)) return;
                    ChineseCharacterForm currentForm = currentCharacterForm();
                    applyCharacterForm(nextCardDocument, currentForm);
                    applyCharacterForm(nextArtworkDocument, currentForm);
                    if (tryMergeMountedProjection(id, nextCardDocument, replayRequired)) return;
                    LyricPipelineMetrics.increment(
                            LyricPipelineMetrics.Counter.DOCUMENT_REBUILD);
                    commitProjectedDocument(id, generation, revision, nextCardDocument,
                            nextArtworkDocument, replayRequired);
                });
            } catch (Throwable t) {
                handler.post(() -> {
                    if (!running || projectionRevision.get() != revision) return;
                    loadingId = "";
                    nextFetchAllowedMs = monotonicNowMs() + 5000L;
                });
            }
        });
    }

    /**
     * F5: absorbs a prepared publication into the mounted documents. Main thread only: the
     * caller holds a fresh staleness check, so the merge, row refresh, and invalidation land
     * as one atomic step that no racing worker can interleave.
     *
     * @return true when the mounted documents absorbed the publication and no replacement
     *         is required.
     */
    private boolean tryMergeMountedProjection(String id, LyricsDocument nextCardDocument,
                                              boolean replayRequired) {
        // A derived-layer completion republishes the whole document over an unchanged
        // canonical base. Absorb it into the documents already mounted instead of building
        // two fresh ones and replanning every row: this surface publishes several times per
        // track as the lanes settle, and the artwork overlay keeps its document identity.
        LyricsDocument mountedCard = cardDocument;
        LyricsDocument mountedArtwork = artworkDocument;
        if ((mountedCard != null && mountedCard.chineseCharacterForm != nextCardDocument.chineseCharacterForm)
                || (mountedArtwork != null
                && mountedArtwork.chineseCharacterForm != nextCardDocument.chineseCharacterForm)) {
            return false;
        }
        LyricsDocumentProcessor.DerivedMergeResult cardMerge =
                NowPlayingSessionGuard.mayMergeMountedProjection(
                        replayRequired,
                        id.equals(loadedId),
                        mountedCard != null,
                        mountedArtwork != null)
                        ? LyricsDocumentProcessor.mergeDerivedPublication(mountedCard,
                                nextCardDocument)
                        : LyricsDocumentProcessor.DerivedMergeResult.DIFFERENT_BASE;
        if (cardMerge == LyricsDocumentProcessor.DerivedMergeResult.DIFFERENT_BASE) {
            return false;
        }
        boolean cardChanged = cardMerge == LyricsDocumentProcessor.DerivedMergeResult.CHANGED;
        boolean artworkChanged =
                LyricsDocumentProcessor.mergeDerivedPublication(mountedArtwork, nextCardDocument)
                        == LyricsDocumentProcessor.DerivedMergeResult.CHANGED;
        boolean cardProjectionChanged = LyricTimeline.refreshChineseCharacterProjection(mountedCard);
        boolean artworkProjectionChanged = LyricTimeline.refreshChineseCharacterProjection(mountedArtwork);
        boolean cardRowsChanged = LyricTimeline.refreshAppliedDerivedText(mountedCard) || cardProjectionChanged;
        boolean artworkRowsChanged =
                LyricTimeline.refreshAppliedDerivedText(mountedArtwork) || artworkProjectionChanged;
        if (cardChanged || artworkChanged || cardRowsChanged || artworkRowsChanged) {
            LyricPipelineMetrics.increment(LyricPipelineMetrics.Counter.LAYER_LOCAL_UPDATE);
            if (cardChanged || cardRowsChanged) card.invalidateMountedContent();
            if (artworkChanged || artworkRowsChanged) {
                artworkOverlay.invalidateMountedContent();
                if (theaterView != null) theaterView.refreshSecondaryRows();
            }
            lastIdx = Integer.MIN_VALUE;
            clearMiniProjection();
        }
        if (cardChanged || artworkChanged || cardRowsChanged || artworkRowsChanged) requestFrame();
        return true;
    }

    private boolean isProjectionStale(String id, int generation, long revision) {
        return NowPlayingSessionGuard.projectionIsStale(
                running, revision, projectionRevision.get(), generation, observedGeneration,
                id, currentId);
    }

    private void commitProjectedDocument(
            String id,
            int generation,
            long revision,
            LyricsDocument nextCardDocument,
            LyricsDocument nextArtworkDocument,
            boolean authoritativeReplay
    ) {
        if (!running || revision != projectionRevision.get() || generation != observedGeneration) return;
        SpotifyTrack currentTrack = hook.getCurrentTrackSafely();
        String currentTrackId = currentTrack == null ? ""
                : LyricUtils.trackIdFromUri(currentTrack.uri);
        if (!NowPlayingSessionGuard.matchesCurrentTrack(id, currentTrackId, currentId)) return;
        loadingId = "";
        refreshConfig();
        if (nextCardDocument.appliedLines == null || nextCardDocument.appliedLines.isEmpty()) {
            failedId = id;
            requestFrame(); // renders the placeholder
            return;
        }
        currentId = id;
        failedId = "";
        cardDocument = nextCardDocument;
        artworkDocument = nextArtworkDocument;
        if (authoritativeReplay) authoritativeReplayRequired = false;
        if (artworkOverlay.isOverlayVisible()) {
            artworkOverlay.setDocument(artworkDocument, renderConfig);
        } else if (theaterView != null && !isUnsyncedDocument(artworkDocument)) {
            theaterView.setDocument(artworkDocument, renderConfig);
        }
        loadedId = id;
        lastIdx = Integer.MIN_VALUE;
        clearMiniProjection();
        requestFrame();
    }

    private SpotifyTrack currentTrackThrottled(long nowMs) {
        if (!throttledTrackInitialized || nowMs - throttledTrackAtMs >= 250L) {
            throttledTrack = hook.getCurrentTrackSafely();
            throttledTrackAtMs = nowMs;
            throttledTrackInitialized = true;
        }
        return throttledTrack;
    }

    private void prepareSurfaceRomanization(LyricsDocument doc, LyricsRenderConfig config,
                                             RomanizationOptions opts, boolean enabled) {
        if (config == null || !enabled || doc == null || doc.lines == null) return;
        String fullText = LyricsDocumentProcessor.collectText(doc);
        for (LyricsLine line : doc.lines) {
            if (line == null || line.interlude || LyricUtils.isBlank(line.text)) continue;
            if (SoundWithholdPolicy.withholdRow(opts, line.text, line.detection, doc.language)) {
                if (line.readingRenderPlan == null
                        && !SpicyTextDetection.allowsProviderTransliteration(line.text, line.romanizedText)) {
                    line.romanizedText = "";
                }
                continue;
            }
            boolean japanese = SpicyJapaneseChineseProcessor.canRomanizeJapanese(line.text);
            boolean missingJapaneseReading = japanese && (line.japaneseReading == null
                    || line.japaneseReading.furigana == null
                    || line.japaneseReading.furigana.isEmpty());
            boolean finalizedNonJapanesePlan = !japanese && line.readingRenderPlan != null
                    && !LyricUtils.isBlank(line.readingRenderPlan.joinedDisplayText);
            if (finalizedNonJapanesePlan) continue;
            if (!missingJapaneseReading && !japanese && !LyricUtils.isBlank(line.romanizedText)
                    && !SpicyTextDetection.hasRomanizableScript(line.romanizedText)
                    && !SpicyTextDetection.hasRomanizableScript(line.text)) continue;
            String local = LyricsLocalRomanizer.romanizeLine(opts, doc, line, fullText);
            if (!LyricUtils.isBlank(local) && !local.equals(line.text) && !SpicyTextDetection.hasRomanizableScript(local)) {
                line.romanizedText = line.readingRenderPlan == null ? local : "";
            }
        }
    }

    private RomanizationOptions romanizationOptions() {
        return new RomanizationOptions(renderConfig.defaultChineseMode, renderConfig.koreanMode,
                renderConfig.chineseTones, renderConfig.defaultCyrillicMode, renderConfig.cyrillicKeepSigns);
    }

    private String segmentRomanizedText(AppliedLine line,
                                        com.eza.spicyex.lyrics.SyllableSegment segment,
                                        String fullText) {
        return segmentRomanizedText(cardDocument, line, segment, fullText);
    }

    private String segmentArtworkRomanizedText(AppliedLine line,
                                               com.eza.spicyex.lyrics.SyllableSegment segment,
                                               String fullText) {
        return segmentRomanizedText(artworkDocument != null ? artworkDocument : cardDocument,
                line, segment, fullText);
    }

    private String segmentRomanizedText(LyricsDocument doc,
                                        AppliedLine line,
                                        com.eza.spicyex.lyrics.SyllableSegment segment,
                                        String fullText) {
        // LyricsRowViewFactory calls this only after no timed reading unit matched this segment.
        // Synthetic sentence words do not share the source plan's span IDs, so the plan can exist
        // while this exact display segment still needs the local per-segment fallback.
        return LyricsLocalRomanizer.romanizeDisplaySegment(
                romanizationOptions().forDocument(doc), doc, line, segment, fullText);
    }

    private boolean isUnsyncedDocument(LyricsDocument doc) {
        return LyricsRenderMode.isStatic(doc);
    }

}
