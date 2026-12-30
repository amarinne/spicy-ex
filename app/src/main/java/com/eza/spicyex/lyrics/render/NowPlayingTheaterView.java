package com.eza.spicyex.lyrics.render;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.Shader;
import android.os.Build;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.animation.LinearInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.eza.spicyex.Settings;
import com.eza.spicyex.SpotifyTrack;
import com.eza.spicyex.lyrics.AppliedLine;
import com.eza.spicyex.lyrics.CatalogSource;
import com.eza.spicyex.lyrics.LyricUtils;
import com.eza.spicyex.lyrics.LyricsDocument;
import com.eza.spicyex.lyrics.LyricsLine;
import com.eza.spicyex.lyrics.SpicyOrgPolicy;
import com.eza.spicyex.settings.SpotifyPlusConfig;
import com.eza.spicyex.settings.values.LiveCardTapMode;
import com.eza.spicyex.ui.Motion;

import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import okhttp3.OkHttpClient;

/**
 * Full-bleed animated-background and video-preserving Now Playing lyric theater mounted at index 0
 * inside Spotify's {@code revised_template_overlay}.
 *
 * <p>On static-cover tracks in full takeover mode, mounts the user's selected
 * {@link LyricsAmbientController} background full-bleed across the entire screen (including behind
 * system bars) while {@code NowPlayingInjector} converts Spotify's stock layout into Spotify's
 * stock video-background layout (hiding the large cover and showing Spotify's native small album
 * art to the left of song title &amp; artist) — even when lyrics are unavailable. On real 9:16
 * Canvas tracks, turns the ambient layer off immediately so the real video plays unobstructed.
 *
 * <p>Ports the fullscreen presentation engine (blur-free fullscreen brightness/opacity rules,
 * Apple Music staggered {@link RowCascade} slide, {@link LoadEntrance} reveal, sub-pixel spring
 * scrolling, in-place {@link LyricsSecondaryRowUpdater} updates, and end-of-song writer/source/
 * attribution footer inside the scrolling column) adapted cleanly to the Now Playing stage.
 */
public final class NowPlayingTheaterView extends FrameLayout {
    public enum Presentation {
        HIDDEN,
        COVER_THEATER,
        CANVAS_FULL,
        BELOW_VIDEO
    }

    public interface Actions {
        void onToggleMode();
    }

    private static final int FULL_RENDER_THRESHOLD = 26;
    private static final int WINDOW_BEFORE_ACTIVE = 10;
    private static final int WINDOW_AFTER_ACTIVE = 14;
    private static final int REMOUNT_EDGE_BUFFER = 5;

    // Ported fullscreen motion constants (NativeSpicyShellView parity).
    private static final float SCROLL_SPRING_NEAR_FREQUENCY_HZ = 1.55f;
    private static final float SCROLL_SPRING_FREQUENCY_HZ = 1.30f;
    private static final float SCROLL_SPRING_DAMPING = 0.90f;

    private static final float ROW_CASCADE_STAGGER_SEC = 0.045f;
    private static final float ROW_CASCADE_MAX_DELAY_SEC = 0.32f;
    private static final float ROW_CASCADE_FREQUENCY_HZ = 1.7f;
    private static final float ROW_CASCADE_DAMPING = 0.72f;
    private static final float ROW_CASCADE_MAX_OFFSET_PX = 900f;
    private static final long ROW_CASCADE_MAX_LIFETIME_MS = 1600L;

    private static final float LOAD_REVEAL_FREQUENCY_HZ = 1.25f;
    private static final float LOAD_REVEAL_DAMPING = 0.78f;
    private static final float LOAD_REVEAL_DURATION_SEC = 1.05f;
    private static final float LOAD_REVEAL_FADE_SEC = 0.5f;
    private static final float LOAD_REVEAL_STAGGER_SEC = 0.055f;
    private static final float LOAD_REVEAL_MAX_DELAY_SEC = 0.38f;

    private static final LinearInterpolator LINEAR_INTERPOLATOR = new LinearInterpolator();
    private static final PathInterpolator MODE_INTERPOLATOR =
            new PathInterpolator(0.20f, 0f, 0f, 1f);
    private static final int MODE_ENTER_BASE_MS = 560;
    private static final int MODE_EXIT_BASE_MS = 520;
    static final float ENTER_ROWS_LINEAR_START = 0.30f;
    static final float EXIT_ROWS_LINEAR_CLEAR = 0.68f;

    // Atmospheric Andreas Larsen eased scrims (Material / Apple HIG 25–45% range, zero Mach banding).
    static final int[] CANVAS_FULL_SCRIM_COLORS = {
            0x42000000, 0x5C000000, 0x64000000, 0x52000000, 0x26000000, 0x00000000
    };
    static final float[] CANVAS_FULL_SCRIM_STOPS = {
            0.00f, 0.22f, 0.54f, 0.74f, 0.88f, 1.00f
    };
    static final int[] BELOW_VIDEO_SCRIM_COLORS = {
            0x00000000, 0x00000000, 0x14000000, 0x38000000,
            0x5C000000, 0x66000000, 0x36000000, 0x00000000
    };

    static final int EDGE_HIT_TOP = 1;
    static final int EDGE_HIT_BOTTOM = 1 << 1;

    private static final class RowCascade {
        final Spring spring;
        float delayRemaining;
        final long startedAtMs;

        RowCascade(float initialOffsetPx, LyricCascadeProfile profile) {
            this.spring = new Spring(initialOffsetPx, profile.frequencyHz, profile.damping);
            this.spring.setGoal(0f);
            this.delayRemaining = profile.delaySeconds;
            this.startedAtMs = SystemClock.uptimeMillis();
        }

        void bump(float delta) {
            spring.nudgePosition(delta);
        }
    }

    private static final class LoadEntrance {
        final float travelPx;
        final float timeScale;
        float delayRemaining;
        float elapsed;

        LoadEntrance(float travelPx, float delaySeconds, float timeScale) {
            this.travelPx = travelPx;
            this.delayRemaining = delaySeconds;
            this.timeScale = timeScale;
        }
    }

    private final FrameLayout ambientHost;
    private final ScrimView canvasFullScrim;
    private final ScrimView canvasLowerScrim;
    private final FrameLayout safeArea;
    private final TheaterLyricsViewport rowsViewport;
    private final LinearLayout rowsColumn;
    private final LyricsSpaceView topVirtualSpacer;
    private final LinearLayout rowsHost;
    private final LyricsSpaceView bottomVirtualSpacer;
    private final LinearLayout endFooterContainer;
    private final TextView writerFooter;
    private final TextView sourceFooter;
    private final SpicyOrgAttributionView responseAttribution;
    private final LyricsRowMountController rowMountController;
    private final LyricsSecondaryRowUpdater secondaryRowUpdater;

    private final StageTapObserver stageTapObserver;
    private long acceptedStageDownTime = Long.MIN_VALUE;

    private final FrameStyleBatcher styleBatcher;
    private final LyricsFrameRenderer frameRenderer;
    private final Set<Integer> visibleIndices = new HashSet<>();
    private final Rect visibilityProbeRect = new Rect();
    private final int[] viewportWindowLoc = new int[2];

    private final Map<AppliedLine, RowCascade> rowCascades = new WeakHashMap<>();
    private final Map<AppliedLine, LoadEntrance> loadEntrances = new WeakHashMap<>();
    private RowCascade footerCascade;
    private boolean pendingLoadEntrance;

    private Spring scrollSpring;
    private float currentScrollY;
    private boolean scrollInitialized;
    private int lastScrollTargetAnchor = Integer.MIN_VALUE;
    private boolean lastOutroScrollActive;
    private int lastRenderedAnchor = -1;
    private int lastRenderedActiveIndex = Integer.MIN_VALUE;
    private long lastRenderedPositionMs;
    private int lastVisStart = -1;
    private int lastVisEnd = -1;
    private boolean visibleIndicesDirty = true;
    private int shiftRefLineIndex = -1;
    private int shiftRefRowTopInColumn;
    private boolean pendingShiftCompensation;
    private boolean pendingPostLayoutStyle;
    private boolean spacerHeightsDirty;
    private long cachedLastVocalEndMs;
    private boolean hasAnyBuiltRowViews;
    private boolean endFooterHasContent;

    private ValueAnimator modeAnimator;
    private final ModeTransitionState modeTransitionState = new ModeTransitionState();
    private boolean pendingModeEnterAnimation;
    private boolean pendingModeEnterScheduled;
    private Runnable pendingModeEnterCallback;
    private final Runnable firePendingModeEnterRunnable = this::firePendingModeEnter;
    private boolean viewportHardwareLayerActive;

    private LyricsAmbientController ambientController;
    private boolean ambientStarted;
    private boolean ambientPausedForVisibility;
    private SpotifyTrack lastAmbientTrack;
    private String lastAmbientTrackUri = "";
    private LyricsDocument lastAmbientDocument;
    private Boolean lastAmbientPlaying;

    private LyricsTextFactory cachedTextFactory;
    private LyricsRowViewFactory cachedRowFactory;
    private LyricsSurfaceRowPlanner.SurfacePolicy cachedPolicy;
    private LyricsRenderConfig cachedPolicyConfig;
    private boolean cachedPolicyCompact;

    private Actions actions;
    private LyricsDocument document;
    private LyricsRenderConfig renderConfig;
    private LyricsRenderConfig effectiveRenderSource;
    private LyricsRenderConfig effectiveRenderConfig;
    private LyricsMotionConfig motionConfig;
    private LyricsRowViewFactory.RomanizedWordProvider segmentRomanizer;

    private Presentation presentation = Presentation.HIDDEN;
    private int safeTopPx;
    private int safeBottomPx;
    private int belowVideoTopPx;
    private int bleedLeftPx;
    private int bleedTopPx;
    private int bleedRightPx;
    private int bleedBottomPx;

    private boolean rowsMountedCompact;
    private int mountedWidthPx = -1;
    private int lastViewportTopMargin = -1;
    private int lastViewportBottomMargin = -1;
    private int lastViewportRightMargin = -1;
    private int lastLowerScrimFullHeight = -1;
    private int lastLowerScrimBandTop = -1;
    private int lastLowerScrimFooterTop = -1;
    private LyricsDocument cachedSourceLineIndexDoc;
    private int cachedSourceLineIndexSize = -1;
    private Map<LyricsLine, Integer> cachedSourceLineIndices = Collections.emptyMap();

    public NowPlayingTheaterView(Context context) {
        super(context);
        setId(View.generateViewId());
        setVisibility(GONE);
        setClickable(false);
        setFocusable(false);
        setFocusableInTouchMode(false);
        // Root does not clip so full-bleed background and scrim layers can bleed across
        // revised_template_overlay's fitsSystemWindows padding (status bar + nav bar).
        setClipChildren(false);
        setClipToPadding(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);

        ViewConfiguration vc = ViewConfiguration.get(context);
        int touchSlop = vc.getScaledTouchSlop();
        int doubleTapSlop = vc.getScaledDoubleTapSlop();
        long doubleTapTimeoutMs = ViewConfiguration.getDoubleTapTimeout();
        long maxTapMs = Math.min(260L, Math.max(1L, doubleTapTimeoutMs - 40L));
        stageTapObserver = new StageTapObserver(
                touchSlop, doubleTapSlop, 40L, doubleTapTimeoutMs, maxTapMs);

        // Full-bleed user-selected animated background acting like Spotify's Canvas video on
        // static-cover tracks. Turned GONE immediately on real video tracks.
        ambientHost = new FrameLayout(context);
        ambientHost.setVisibility(GONE);
        ambientHost.setClickable(false);
        ambientHost.setFocusable(false);
        ambientHost.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        addView(ambientHost, new LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // Full-bleed seamless ARGB vignette for Canvas Full mode (never opaque, zero seams).
        canvasFullScrim = new ScrimView(context);
        canvasFullScrim.setVisibility(GONE);
        canvasFullScrim.setClickable(false);
        canvasFullScrim.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        canvasFullScrim.setGradient(CANVAS_FULL_SCRIM_COLORS, CANVAS_FULL_SCRIM_STOPS);
        addView(canvasFullScrim, new LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // Full-bleed smoothly feathered lower scrim for Below-Video mode.
        canvasLowerScrim = new ScrimView(context);
        canvasLowerScrim.setVisibility(GONE);
        canvasLowerScrim.setClickable(false);
        canvasLowerScrim.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(canvasLowerScrim, new LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // Safe content region padded between Spotify's header bottom and footer content top.
        safeArea = new FrameLayout(context);
        safeArea.setClickable(false);
        safeArea.setFocusable(false);
        safeArea.setClipChildren(true);
        safeArea.setClipToPadding(true);
        addView(safeArea, new LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // Hardware-accelerated lyric viewport sized to the exact visible lyric bounds with
        // blur-free rendering and a 10-stop eased DST_OUT alpha edge dissolve.
        rowsViewport = new TheaterLyricsViewport(context, this::onRowsViewportLayout);
        rowsViewport.setClickable(false);
        rowsViewport.setFocusable(false);
        rowsViewport.setClipChildren(true);
        rowsViewport.setClipToPadding(false);
        safeArea.addView(rowsViewport, new LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        rowsColumn = new LinearLayout(context);
        rowsColumn.setOrientation(LinearLayout.VERTICAL);
        rowsColumn.setGravity(Gravity.TOP);
        rowsColumn.setClickable(false);
        rowsColumn.setFocusable(false);
        rowsColumn.setClipChildren(false);
        rowsColumn.setClipToPadding(false);
        rowsViewport.addView(rowsColumn, new LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        topVirtualSpacer = new LyricsSpaceView(context, 0);
        topVirtualSpacer.setClickable(false);
        topVirtualSpacer.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        rowsColumn.addView(topVirtualSpacer);

        rowsHost = new LinearLayout(context);
        rowsHost.setOrientation(LinearLayout.VERTICAL);
        rowsHost.setGravity(Gravity.TOP);
        rowsHost.setClickable(false);
        rowsHost.setFocusable(false);
        rowsHost.setClipChildren(false);
        rowsHost.setClipToPadding(false);
        rowsHost.setPadding(dp(24), 0, dp(24), 0);
        rowsColumn.addView(rowsHost, new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        rowsViewport.setContentHosts(rowsColumn, rowsHost);

        bottomVirtualSpacer = new LyricsSpaceView(context, 0);
        bottomVirtualSpacer.setClickable(false);
        bottomVirtualSpacer.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        rowsColumn.addView(bottomVirtualSpacer);

        // Fullscreen-parity end footer credit (writer + source + attribution) living directly
        // inside rowsColumn below the last lyric line so it glides in naturally at song end.
        LyricsTextFactory footerTextFactory = new LyricsTextFactory(context, safeConfig(context));
        endFooterContainer = new LinearLayout(context);
        endFooterContainer.setOrientation(LinearLayout.VERTICAL);
        endFooterContainer.setGravity(Gravity.CENTER_HORIZONTAL);
        endFooterContainer.setClickable(false);
        endFooterContainer.setFocusable(false);
        endFooterContainer.setClipChildren(false);
        endFooterContainer.setClipToPadding(false);
        endFooterContainer.setVisibility(GONE);

        writerFooter = footerTextFactory.createText(context, "", 12,
                Color.rgb(125, 125, 125), footerTextFactory.resolveTypeface(false));
        writerFooter.setGravity(Gravity.CENTER);
        writerFooter.setAlpha(0.85f);
        writerFooter.setPadding(dp(24), dp(24), dp(24), 0);
        writerFooter.setClickable(false);
        writerFooter.setFocusable(false);
        writerFooter.setVisibility(GONE);
        endFooterContainer.addView(writerFooter, new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        sourceFooter = footerTextFactory.createText(context, "", 12,
                Color.rgb(125, 125, 125), footerTextFactory.resolveTypeface(false));
        sourceFooter.setGravity(Gravity.CENTER);
        sourceFooter.setAlpha(0.85f);
        sourceFooter.setPadding(dp(24), dp(24), dp(24), dp(12));
        sourceFooter.setClickable(false);
        sourceFooter.setFocusable(false);
        sourceFooter.setVisibility(GONE);
        endFooterContainer.addView(sourceFooter, new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        responseAttribution = new SpicyOrgAttributionView(context);
        responseAttribution.setTextColor(Color.rgb(125, 125, 125));
        responseAttribution.setLinkTextColor(Color.rgb(160, 160, 160));
        responseAttribution.setAlpha(0.85f);
        responseAttribution.setBackgroundColor(Color.TRANSPARENT);
        responseAttribution.setPadding(dp(24), dp(4), dp(24), dp(12));
        responseAttribution.setClickable(false);
        endFooterContainer.addView(responseAttribution, new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        rowsColumn.addView(endFooterContainer, new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        rowMountController = new LyricsRowMountController(
                rowsHost, topVirtualSpacer, bottomVirtualSpacer,
                FULL_RENDER_THRESHOLD, WINDOW_BEFORE_ACTIVE, WINDOW_AFTER_ACTIVE);

        styleBatcher = new FrameStyleBatcher(context);
        frameRenderer = new LyricsFrameRenderer(context, styleBatcher);
        secondaryRowUpdater = new LyricsSecondaryRowUpdater(rowsHost,
                target -> LyricsLineViewState.invalidate(target, styleBatcher));
        motionConfig = readMotionConfig(context);
    }

    public void attachAmbientController(Activity activity, OkHttpClient http, SpotifyPlusConfig config) {
        if (ambientController != null || activity == null) return;
        ambientController = new LyricsAmbientController(activity, http, config);
        ambientHost.setBackground(ambientController.pageBackground());
        LyricsRenderConfig cfg = renderConfig != null
                ? renderConfig : LyricsRenderConfig.read(activity, config);
        ambientController.attachAnimatedLayer(ambientHost, cfg.backgroundStyle, cfg.darkening);
    }

    public void updateAmbientTrack(SpotifyTrack track, LyricsDocument doc) {
        if (ambientController == null) return;
        String uri = track == null || track.uri == null ? "" : track.uri;
        lastAmbientTrack = track;
        boolean trackChanged = !uri.equals(lastAmbientTrackUri);
        if (trackChanged) {
            lastAmbientTrackUri = uri;
            lastAmbientDocument = null;
            if (ambientStarted && track != null) {
                ambientController.updateForTrack(track, () -> ambientStarted);
            }
        }
        if (ambientStarted && doc != null && !uri.isEmpty() && doc != lastAmbientDocument) {
            lastAmbientDocument = doc;
            ambientController.updateForDocument(uri, doc);
        }
    }

    public void setAmbientPlaying(boolean playing) {
        if (ambientController == null) return;
        if (lastAmbientPlaying != null && lastAmbientPlaying == playing) return;
        lastAmbientPlaying = playing;
        ambientController.setPlaying(playing);
    }

    public void setActions(Actions actions) {
        this.actions = actions;
    }

    public void setTapMode(LiveCardTapMode mode) {
        stageTapObserver.setMode(mode);
    }

    private void updateControlsAndViewportForLyricsState() {
        boolean wasShowingRows = rowsViewport.getVisibility() == VISIBLE;
        boolean showRows = shouldShowLyricsRows(presentation);
        if (wasShowingRows != showRows) {
            rowsViewport.setVisibility(showRows ? VISIBLE : GONE);
            if (!showRows) {
                clearMountedRows();
            }
        }
        if (presentation != Presentation.HIDDEN) {
            boolean geomChanged = updateRowsViewportGeometry(presentation);
            updateLowerScrimGradient(getHeight());
            if (shouldResetScrollAfterVisibilitySync(wasShowingRows, showRows, geomChanged)) {
                scrollInitialized = false;
                requestLayout();
            }
        }
    }

    /** Pure steady-frame guard: never reset scroll or request layout when visibility and geometry match. */
    static boolean shouldResetScrollAfterVisibilitySync(
            boolean wasShowingRows, boolean nowShowingRows, boolean geometryChanged) {
        return nowShowingRows && (!wasShowingRows || geometryChanged);
    }

    private boolean hasLyricsContent() {
        return document != null && document.appliedLines != null && !document.appliedLines.isEmpty();
    }

    private boolean shouldShowLyricsRows(Presentation p) {
        return rendersLyrics(p) && hasLyricsContent();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        boolean handled = super.dispatchTouchEvent(ev);
        if (ev != null && ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
            if (!handled && isStageTapEligible() && isInsideSafeStage(ev.getX(), ev.getY())) {
                acceptedStageDownTime = ev.getDownTime();
            } else {
                acceptedStageDownTime = Long.MIN_VALUE;
            }
        }
        return handled;
    }

    /**
     * Passively observes window touch events after Spotify's native dispatch completes so
     * tapping/double-tapping the lyric stage (per {@link Settings#LIVE_CARD_TAP_MODE}) toggles
     * 1-line &lt;-&gt; full takeover mode without consuming non-button touches or interfering with
     * {@code PeekScrollView}, {@code track_carousel}, or Spotify's native overlay gestures.
     */
    public void observeWindowTouch(int actionMasked, long downTime, long eventTime,
                                   float x, float y) {
        if (!isStageTapEligible()) {
            if (stageTapObserver.isTracking() || acceptedStageDownTime != Long.MIN_VALUE) {
                resetStageTap();
            }
            return;
        }
        if (actionMasked == MotionEvent.ACTION_POINTER_DOWN
                || actionMasked == MotionEvent.ACTION_CANCEL) {
            resetStageTap();
            return;
        }
        boolean acceptedDown = acceptedStageDownTime != Long.MIN_VALUE
                && downTime == acceptedStageDownTime;
        if (actionMasked == MotionEvent.ACTION_DOWN && !acceptedDown) {
            resetStageTap();
            return;
        }
        if (actionMasked == MotionEvent.ACTION_UP) {
            acceptedStageDownTime = Long.MIN_VALUE;
        }
        if (!acceptedDown) return;
        if (stageTapObserver.onTouch(actionMasked, downTime, eventTime, x, y, true)) {
            if (actions != null) actions.onToggleMode();
        }
    }

    private boolean isStageTapEligible() {
        if (modeTransitionState.isExiting() || presentation == Presentation.HIDDEN) return false;
        if (stageTapObserver.getMode() == LiveCardTapMode.OFF) return false;
        return computeContainerVisibleOnScreen();
    }

    private boolean isInsideSafeStage(float localX, float localY) {
        int w = getWidth();
        int h = getHeight();
        return w > 0 && h > 0 && localX >= 0f && localX <= w
                && localY >= safeTopPx && localY <= h - safeBottomPx;
    }

    public void onHostWindowFocusLost() {
        resetStageTap();
    }

    private void resetStageTap() {
        acceptedStageDownTime = Long.MIN_VALUE;
        stageTapObserver.reset();
    }

    public void setSegmentRomanizer(LyricsRowViewFactory.RomanizedWordProvider romanizer) {
        if (this.segmentRomanizer == romanizer) return;
        this.segmentRomanizer = romanizer;
        invalidateMountedRows();
    }

    public void applyBleedPadding(int leftPx, int topPx, int rightPx, int bottomPx) {
        int l = Math.max(0, leftPx);
        int t = Math.max(0, topPx);
        int r = Math.max(0, rightPx);
        int b = Math.max(0, bottomPx);
        if (bleedLeftPx == l && bleedTopPx == t && bleedRightPx == r && bleedBottomPx == b) {
            return;
        }
        bleedLeftPx = l;
        bleedTopPx = t;
        bleedRightPx = r;
        bleedBottomPx = b;
        rowsViewport.setStatusBarTopPx(bleedTopPx);
        updateLowerScrimGradient(getHeight());
        requestLayout();
    }

    public void applySafeInsets(int topPx, int bottomPx, int belowVideoTopPx) {
        int clampedTop = Math.max(0, topPx);
        int clampedBottom = Math.max(0, bottomPx);
        int clampedBelow = Math.max(0, belowVideoTopPx);
        if (safeTopPx == clampedTop && safeBottomPx == clampedBottom
                && this.belowVideoTopPx == clampedBelow) {
            return;
        }
        safeTopPx = clampedTop;
        safeBottomPx = clampedBottom;
        this.belowVideoTopPx = clampedBelow;
        updateSafeAreaPadding();
        updateRowsViewportGeometry(presentation);
        updateLowerScrimGradient(getHeight());
        scrollInitialized = false;
        requestLayout();
    }

    public void setPresentation(Presentation next) {
        setPresentation(next, false, null);
    }

    public void setPresentation(Presentation next, boolean animateEnter) {
        setPresentation(next, animateEnter, null);
    }

    public void setPresentation(Presentation next, boolean animateEnter,
                                Runnable onEnterVisualStart) {
        Presentation target = next == null ? Presentation.HIDDEN : next;
        if (modeTransitionState.isExiting() && target != Presentation.HIDDEN) {
            modeTransitionState.cancelActive();
            modeTransitionState.clearExiting();
            cancelModeAnimator();
        }
        if (target == presentation && !animateEnter) {
            if (target == Presentation.COVER_THEATER && isAttachedToWindow() && !ambientStarted) {
                syncAmbientActive(true);
            }
            updateControlsAndViewportForLyricsState();
            if (pendingModeEnterAnimation && !shouldDeferModeEnterUntilLayout(
                    shouldShowLyricsRows(presentation), hasAnyBuiltRowViews,
                    rowsColumn.isLayoutRequested())) {
                schedulePendingModeEnter();
            }
            return;
        }
        boolean wasHidden = presentation == Presentation.HIDDEN || getVisibility() != VISIBLE;
        boolean compactChanged = isCompactPresentation(target) != isCompactPresentation(presentation);
        presentation = target;
        resetStageTap();

        if (target == Presentation.HIDDEN) {
            hideAndClear();
            return;
        }

        if (getVisibility() != VISIBLE) {
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_AUTO);
            setVisibility(VISIBLE);
        }

        // Full-bleed animated background runs ONLY on COVER_THEATER; immediately stopped/hidden on
        // real Canvas video and Below-Video modes.
        syncAmbientActive(target == Presentation.COVER_THEATER);

        boolean showRows = shouldShowLyricsRows(target);
        boolean showCanvasFullScrim = target == Presentation.CANVAS_FULL && showRows;
        boolean showCanvasLowerScrim = target == Presentation.BELOW_VIDEO && showRows;
        canvasFullScrim.setVisibility(showCanvasFullScrim ? VISIBLE : GONE);
        canvasLowerScrim.setVisibility(showCanvasLowerScrim ? VISIBLE : GONE);

        rowsViewport.setVisibility(showRows ? VISIBLE : GONE);
        if (!showRows) {
            clearMountedRows();
        }

        refreshEffectiveConfig();
        updateSafeAreaPadding();
        updateRowsViewportGeometry(target);
        updateLowerScrimGradient(getHeight());
        if (compactChanged) invalidateMountedRows();
        else scrollInitialized = false;
        requestLayout();

        if (animateEnter && (wasHidden || modeTransitionState.visualProgress() < 0.99f)) {
            prepareModeEnter(showRows, onEnterVisualStart);
        } else {
            cancelPendingModeEnter();
            if (onEnterVisualStart != null) onEnterVisualStart.run();
            if (!modeTransitionState.isExiting() && modeAnimator == null) {
                modeTransitionState.setSettled(1f, 1f, false);
                applyModeTransitionVisuals(false);
            }
        }
    }

    public boolean isPendingModeEnter() {
        return pendingModeEnterAnimation;
    }

    /**
     * Pure gate deciding whether entering sliding-lyric mode should wait for the first row mount
     * and layout pass before starting the transition clock (so inflating 25 lyric rows never eats
     * the animation duration and causes a visual snap).
     */
    static boolean shouldDeferModeEnterUntilLayout(boolean showRows, boolean hasMountedRows,
                                                   boolean layoutRequested) {
        return showRows && (!hasMountedRows || layoutRequested);
    }

    /**
     * Smoothly fades Theater out before calling {@link #hideAndClear()} and {@code onComplete},
     * keeping the animated background alive until alpha reaches 0 so returning to 1-line mode
     * never abruptly cuts.
     */
    public void animateExitAndHide(Runnable onComplete) {
        cancelPendingModeEnter();
        if (presentation == Presentation.HIDDEN || getVisibility() != VISIBLE) {
            hideAndClear();
            if (onComplete != null) onComplete.run();
            return;
        }
        if (!Motion.animationsEnabled() || !isAttachedToWindow()) {
            hideAndClear();
            if (onComplete != null) onComplete.run();
            return;
        }
        final int token = modeTransitionState.beginExit();
        cancelModeAnimator();
        resetStageTap();
        final float startVisual = modeTransitionState.visualProgress();
        final float startRowsAlpha = modeTransitionState.rowsAlpha();
        long duration = Math.max(120L, Math.round(Motion.dur(MODE_EXIT_BASE_MS) * startVisual));
        setViewportHardwareLayer(true);
        ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(duration);
        anim.setInterpolator(LINEAR_INTERPOLATOR);
        anim.addUpdateListener(a -> {
            float linearFrac = (float) a.getAnimatedValue();
            if (modeTransitionState.applyExitFrame(token, startVisual, startRowsAlpha,
                    MODE_INTERPOLATOR.getInterpolation(linearFrac), linearFrac)) {
                applyModeTransitionVisuals(true);
            }
        });
        anim.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled;

            @Override public void onAnimationCancel(Animator animation) {
                cancelled = true;
                setViewportHardwareLayer(false);
            }

            @Override public void onAnimationEnd(Animator animation) {
                if (modeAnimator == anim) modeAnimator = null;
                setViewportHardwareLayer(false);
                if (!modeTransitionState.completeExit(token, cancelled)) return;
                hideAndClear();
                if (onComplete != null) onComplete.run();
            }
        });
        modeAnimator = anim;
        anim.start();
    }

    public boolean isExitingMode() {
        return modeTransitionState.isExiting();
    }

    private void prepareModeEnter(boolean showRows, Runnable onEnterVisualStart) {
        if (!Motion.animationsEnabled() || !isAttachedToWindow()) {
            cancelPendingModeEnter();
            modeTransitionState.cancelActive();
            cancelModeAnimator();
            if (onEnterVisualStart != null) onEnterVisualStart.run();
            modeTransitionState.setSettled(1f, 1f, false);
            applyModeTransitionVisuals(false);
            return;
        }
        cancelPendingModeEnter();
        modeTransitionState.beginEnter();
        cancelModeAnimator();
        applyModeTransitionVisuals(false);
        pendingModeEnterAnimation = true;
        pendingModeEnterCallback = onEnterVisualStart;
        if (!shouldDeferModeEnterUntilLayout(showRows, hasAnyBuiltRowViews,
                rowsColumn.isLayoutRequested())) {
            schedulePendingModeEnter();
        }
    }

    private void schedulePendingModeEnter() {
        if (!pendingModeEnterAnimation || pendingModeEnterScheduled) return;
        pendingModeEnterScheduled = true;
        postOnAnimation(firePendingModeEnterRunnable);
    }

    private void firePendingModeEnter() {
        pendingModeEnterScheduled = false;
        if (!pendingModeEnterAnimation) return;
        if (shouldDeferModeEnterUntilLayout(
                shouldShowLyricsRows(presentation), hasAnyBuiltRowViews,
                rowsColumn.isLayoutRequested())) {
            // Cached lyrics arrived before the scheduled VSYNC; wait one frame for row mount and
            // layout so cover, background, footer, and multi-line lyrics animate together cleanly.
            return;
        }
        pendingModeEnterAnimation = false;
        Runnable callback = pendingModeEnterCallback;
        pendingModeEnterCallback = null;
        if (callback != null) callback.run();
        if (!Motion.animationsEnabled() || !isAttachedToWindow() || modeTransitionState.isExiting()
                || presentation == Presentation.HIDDEN) {
            if (!modeTransitionState.isExiting() && presentation != Presentation.HIDDEN) {
                modeTransitionState.setSettled(1f, 1f, false);
                applyModeTransitionVisuals(false);
            }
            return;
        }
        final int token = modeTransitionState.beginEnter();
        cancelModeAnimator();
        final float startVisual = modeTransitionState.visualProgress();
        final float startRowsAlpha = modeTransitionState.rowsAlpha();
        applyModeTransitionVisuals(false);
        long duration = Math.max(140L, Math.round(Motion.dur(MODE_ENTER_BASE_MS) * (1f - startVisual)));
        setViewportHardwareLayer(true);
        ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(duration);
        anim.setInterpolator(LINEAR_INTERPOLATOR);
        anim.addUpdateListener(a -> {
            float linearFrac = (float) a.getAnimatedValue();
            if (modeTransitionState.applyEnterFrame(token, startVisual, startRowsAlpha,
                    MODE_INTERPOLATOR.getInterpolation(linearFrac), linearFrac)) {
                applyModeTransitionVisuals(false);
            }
        });
        anim.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled;

            @Override public void onAnimationCancel(Animator animation) {
                cancelled = true;
                setViewportHardwareLayer(false);
            }

            @Override public void onAnimationEnd(Animator animation) {
                if (modeAnimator == anim) modeAnimator = null;
                setViewportHardwareLayer(false);
                if (modeTransitionState.completeEnter(token, cancelled)) {
                    applyModeTransitionVisuals(false);
                }
            }
        });
        modeAnimator = anim;
        anim.start();
    }

    private void cancelPendingModeEnter() {
        removeCallbacks(firePendingModeEnterRunnable);
        pendingModeEnterAnimation = false;
        pendingModeEnterScheduled = false;
        pendingModeEnterCallback = null;
    }

    private void setViewportHardwareLayer(boolean enabled) {
        if (viewportHardwareLayerActive == enabled) return;
        viewportHardwareLayerActive = enabled;
        rowsViewport.setLayerType(enabled ? LAYER_TYPE_HARDWARE : LAYER_TYPE_NONE, null);
    }

    private void cancelModeAnimator() {
        if (modeAnimator != null) {
            ValueAnimator running = modeAnimator;
            modeAnimator = null;
            running.cancel();
        }
        setViewportHardwareLayer(false);
    }

    /**
     * Maps linear mode-transition progress ({@code 0 = 1-line}, {@code 1 = sliding lyrics}) to
     * {@code rowsViewport} alpha so the fading 1-line card and multi-line lyric rows never share
     * non-zero opacity during enter or exit.
     */
    static float modeTransitionRowsAlpha(float linearProgress, boolean exiting) {
        float clamped = clamp01(linearProgress);
        if (exiting) {
            float u = clamp01((clamped - EXIT_ROWS_LINEAR_CLEAR) / (1f - EXIT_ROWS_LINEAR_CLEAR));
            return u * u * (3f - 2f * u);
        }
        float u = clamp01((clamped - ENTER_ROWS_LINEAR_START) / (1f - ENTER_ROWS_LINEAR_START));
        float inv = 1f - u;
        return 1f - inv * inv;
    }

    /**
     * Authoritative progress and cancellation state for Now Playing 1-line <-> Theater
     * transitions. Preserves exact intermediate progress and row alpha whenever an in-flight
     * enter or exit animator is cancelled and reversed.
     */
    static final class ModeTransitionState {
        private float visualProgress;
        private float rowsAlpha;
        private boolean exiting;
        private int activeToken;

        float visualProgress() { return visualProgress; }
        float rowsAlpha() { return rowsAlpha; }
        boolean isExiting() { return exiting; }

        void setSettled(float visual, float rows, boolean exiting) {
            this.visualProgress = clamp01(visual);
            this.rowsAlpha = clamp01(rows);
            this.exiting = exiting;
        }

        void clearExiting() {
            exiting = false;
        }

        void resetHidden() {
            activeToken++;
            visualProgress = 0f;
            rowsAlpha = 0f;
            exiting = false;
        }

        int cancelActive() {
            return ++activeToken;
        }

        int beginEnter() {
            boolean wasExiting = exiting;
            exiting = false;
            int token = ++activeToken;
            if (!wasExiting && visualProgress >= 0.99f) {
                visualProgress = 0f;
                rowsAlpha = 0f;
            }
            return token;
        }

        int beginExit() {
            exiting = true;
            return ++activeToken;
        }

        boolean applyEnterFrame(int token, float startVisual, float startRowsAlpha,
                                float easedFrac, float linearFrac) {
            if (token != activeToken || exiting) return false;
            visualProgress = clamp01(startVisual + (1f - startVisual) * easedFrac);
            rowsAlpha = clamp01(startRowsAlpha
                    + (1f - startRowsAlpha) * modeTransitionRowsAlpha(linearFrac, false));
            return true;
        }

        boolean completeEnter(int token, boolean cancelled) {
            if (cancelled || token != activeToken || exiting) return false;
            visualProgress = 1f;
            rowsAlpha = 1f;
            return true;
        }

        boolean applyExitFrame(int token, float startVisual, float startRowsAlpha,
                               float easedFrac, float linearFrac) {
            if (token != activeToken || !exiting) return false;
            visualProgress = clamp01(startVisual * (1f - easedFrac));
            rowsAlpha = clamp01(startRowsAlpha * modeTransitionRowsAlpha(1f - linearFrac, true));
            return true;
        }

        boolean completeExit(int token, boolean cancelled) {
            if (cancelled || token != activeToken || !exiting) return false;
            exiting = false;
            visualProgress = 0f;
            rowsAlpha = 0f;
            return true;
        }
    }

    private void applyModeTransitionVisuals(boolean exiting) {
        float visual = modeTransitionState.visualProgress();
        float rowsAlpha = modeTransitionState.rowsAlpha();
        float drift = (1f - visual) * dp(exiting ? 24 : 28);
        ambientHost.setAlpha(visual);
        canvasFullScrim.setAlpha(visual);
        canvasLowerScrim.setAlpha(visual);
        rowsViewport.setAlpha(rowsAlpha);
        rowsViewport.setTranslationY(drift);
    }

    public Presentation getPresentation() {
        return presentation;
    }

    public boolean isShowingLyrics() {
        return getVisibility() == VISIBLE && !modeTransitionState.isExiting()
                && shouldShowLyricsRows(presentation);
    }

    public boolean isActiveOnScreen() {
        return getVisibility() == VISIBLE && presentation != Presentation.HIDDEN;
    }

    public boolean hasUnsettledScroll() {
        if (!isShowingLyrics() || !hasLyricsContent()) {
            return false;
        }
        if (!scrollInitialized || pendingShiftCompensation || pendingPostLayoutStyle) return true;
        if (!rowCascades.isEmpty() || !loadEntrances.isEmpty() || footerCascade != null) return true;
        return scrollSpring != null && !scrollSpring.isAtRest(0.5f, 2f);
    }

    /** True while scroll springs, cascades, load reveals, transitions, or row springs need frames. */
    public boolean hasPendingAnimation() {
        if (modeAnimator != null || pendingModeEnterAnimation) return true;
        if (!isShowingLyrics() || document == null) return false;
        if (hasUnsettledScroll()) return true;
        if (visibleIndices.isEmpty() || lastVisEnd < lastVisStart) return false;
        return frameRenderer.hasPendingAnimation(document, visibleIndices, rowsHost,
                lastRenderedActiveIndex, lastVisStart, lastVisEnd);
    }

    public boolean isVisiblyOnScreen() {
        boolean visible = computeContainerVisibleOnScreen();
        syncAmbientVisibilityPause(visible);
        return visible;
    }

    private boolean computeContainerVisibleOnScreen() {
        if (!isActiveOnScreen() || !isShown() || getAlpha() <= 0.01f
                || getWidth() <= 0 || getHeight() <= 0) {
            return false;
        }
        // Respect Spotify's OverlayHidingFrameLayout fade (fades parent revised_template_overlay).
        ViewParent parent = getParent();
        while (parent instanceof View) {
            View v = (View) parent;
            if (v.getVisibility() != VISIBLE || v.getAlpha() <= 0.01f) return false;
            parent = v.getParent();
        }
        return getGlobalVisibleRect(visibilityProbeRect)
                && visibilityProbeRect.width() > 0 && visibilityProbeRect.height() > 0;
    }

    public void hideAndClear() {
        cancelPendingModeEnter();
        modeTransitionState.resetHidden();
        cancelModeAnimator();
        resetStageTap();
        if (presentation == Presentation.HIDDEN && getVisibility() == GONE
                && !ambientStarted && !hasAnyBuiltRowViews) {
            return;
        }
        presentation = Presentation.HIDDEN;
        syncAmbientActive(false);
        canvasFullScrim.setVisibility(GONE);
        canvasLowerScrim.setVisibility(GONE);
        rowsViewport.setVisibility(GONE);
        endFooterContainer.setVisibility(GONE);
        setVisibility(GONE);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        responseAttribution.bind(null);
        clearMountedRows();
    }

    /**
     * Clears only the lyric rows (for track changes, loading, or no-lyrics songs) while preserving
     * the full-bleed animated background and video-bg layout conversion on {@code COVER_THEATER}.
     */
    public void clearLyricsOnly() {
        if (document == null && !hasAnyBuiltRowViews
                && rowsViewport.getVisibility() != VISIBLE
                && endFooterContainer.getVisibility() != VISIBLE) {
            return;
        }
        document = null;
        cachedLastVocalEndMs = 0L;
        lastOutroScrollActive = false;
        pendingLoadEntrance = false;
        lastAmbientDocument = null;
        clearMountedRows();
        bindEndFooter(null);
        updateControlsAndViewportForLyricsState();
        if (pendingModeEnterAnimation && !shouldDeferModeEnterUntilLayout(
                shouldShowLyricsRows(presentation), hasAnyBuiltRowViews,
                rowsColumn.isLayoutRequested())) {
            schedulePendingModeEnter();
        }
    }

    static boolean shouldArmLoadEntrance(boolean hasDocument, boolean activeOnScreen,
                                         boolean exiting, boolean pendingModeEnter,
                                         boolean modeAnimatorRunning, float rowsAlpha) {
        return hasDocument && activeOnScreen && !exiting && !pendingModeEnter
                && (!modeAnimatorRunning || rowsAlpha > 0.15f);
    }

    static boolean shouldShowEndFooter(boolean hasFooterContent, boolean hasMountedRows) {
        return hasFooterContent && hasMountedRows;
    }

    public void setDocument(LyricsDocument nextDocument, LyricsRenderConfig nextConfig) {
        boolean documentChanged = document != nextDocument;
        if (documentChanged) {
            resetStageTap();
            clearMountedRows();
            cachedLastVocalEndMs = ResponseCreditOutro.lastVocalEndMs(nextDocument);
            lastOutroScrollActive = false;
            // Arm fullscreen-parity load-lift reveal when a fresh document arrives on an already
            // revealed theater surface (song change or late network arrival after enter reveal).
            pendingLoadEntrance = shouldArmLoadEntrance(
                    nextDocument != null,
                    isActiveOnScreen(),
                    modeTransitionState.isExiting(),
                    pendingModeEnterAnimation,
                    modeAnimator != null,
                    modeTransitionState.rowsAlpha());
        }
        document = nextDocument;
        renderConfig = nextConfig;
        if (nextConfig != null && nextConfig.motion != null) {
            motionConfig = nextConfig.motion;
        }
        refreshEffectiveConfig();
        bindEndFooter(nextDocument);
        if (documentChanged) {
            invalidateMountedRows();
        }
        if (ambientController != null && nextDocument != null && !lastAmbientTrackUri.isEmpty()
                && nextDocument != lastAmbientDocument) {
            lastAmbientDocument = nextDocument;
            ambientController.updateForDocument(lastAmbientTrackUri, nextDocument);
        }
        updateControlsAndViewportForLyricsState();
        if (isShowingLyrics()) {
            boolean showCanvasFullScrim = presentation == Presentation.CANVAS_FULL;
            boolean showCanvasLowerScrim = presentation == Presentation.BELOW_VIDEO;
            canvasFullScrim.setVisibility(showCanvasFullScrim ? VISIBLE : GONE);
            canvasLowerScrim.setVisibility(showCanvasLowerScrim ? VISIBLE : GONE);
            requestLayout();
        }
    }

    /**
     * Ported fullscreen in-place secondary row refresh: updates streamed AI translations and
     * derived readings without destroying mounted rows or snapping scroll position.
     */
    public void refreshSecondaryRows() {
        if (!isShowingLyrics() || document == null || renderConfig == null
                || document.appliedLines == null || document.appliedLines.isEmpty()) {
            return;
        }
        LyricsRenderConfig cfg = effectiveRenderConfig != null ? effectiveRenderConfig : renderConfig;
        boolean structureChanged = secondaryRowUpdater.refresh(
                document,
                cfg.transliterationEnabled,
                cfg.translationEnabled,
                cfg.defaultJapaneseReadingMode,
                cfg.translationBright);
        if (structureChanged) {
            rowMountController.invalidateRowHeightPrefix();
            rowMountController.markDirty();
            spacerHeightsDirty = true;
            visibleIndicesDirty = true;
            pendingPostLayoutStyle = true;
            requestLayout();
        }
    }

    public void applyConfig(LyricsRenderConfig nextConfig) {
        renderConfig = nextConfig;
        motionConfig = nextConfig != null && nextConfig.motion != null
                ? nextConfig.motion : readMotionConfig(getContext());
        refreshEffectiveConfig();
        cachedPolicyConfig = null;
        cachedPolicy = null;
        if (ambientController != null && nextConfig != null) {
            ambientController.applySettings(nextConfig.backgroundStyle, nextConfig.darkening);
            if (ambientStarted && lastAmbientTrack != null) {
                ambientController.updateForTrack(lastAmbientTrack, () -> ambientStarted);
            }
        }
        invalidateMountedRows();
    }

    public void applyMotionConfig(LyricsMotionConfig nextMotion) {
        LyricsMotionConfig resolved = nextMotion != null ? nextMotion : readMotionConfig(getContext());
        if (motionConfig == resolved) return;
        motionConfig = resolved;
        lastScrollTargetAnchor = Integer.MIN_VALUE;
        if (isShowingLyrics()) invalidate();
    }

    public void invalidateMountedContent() {
        invalidateMountedRows();
        if (isShowingLyrics()) requestLayout();
    }

    public void clearDocument() {
        resetStageTap();
        clearMountedRows();
        document = null;
        cachedLastVocalEndMs = 0L;
        lastOutroScrollActive = false;
        pendingLoadEntrance = false;
        lastAmbientDocument = null;
        bindEndFooter(null);
        invalidateMountedRows();
        updateControlsAndViewportForLyricsState();
    }

    private void bindEndFooter(LyricsDocument doc) {
        if (doc == null || doc.appliedLines == null || doc.appliedLines.isEmpty()) {
            endFooterHasContent = false;
            writerFooter.setText("");
            writerFooter.setVisibility(GONE);
            sourceFooter.setText("");
            sourceFooter.setVisibility(GONE);
            responseAttribution.bind(null);
            endFooterContainer.setVisibility(GONE);
            return;
        }
        boolean hasWriters = !LyricUtils.isBlank(doc.songWriters);
        writerFooter.setText(hasWriters ? "Written by: " + doc.songWriters.trim() : "");
        writerFooter.setVisibility(hasWriters ? VISIBLE : GONE);
        responseAttribution.bind(doc, false);
        String sourceText = buildSourceFooterText(doc, hasWriters);
        sourceFooter.setText(sourceText);
        sourceFooter.setVisibility(sourceText.isEmpty() ? GONE : VISIBLE);
        sourceFooter.setPadding(dp(24), dp(hasWriters ? 6 : 24), dp(24),
                responseAttribution.getVisibility() == VISIBLE ? dp(4) : dp(16));
        endFooterHasContent = writerFooter.getVisibility() == VISIBLE
                || sourceFooter.getVisibility() == VISIBLE
                || responseAttribution.getVisibility() == VISIBLE;
        // Keep the end footer hidden until lyric rows are mounted above it so Written by / Source
        // never flashes at the top of an empty viewport while lyrics are mounting.
        endFooterContainer.setVisibility(
                shouldShowEndFooter(endFooterHasContent, rowsHost.getChildCount() > 0) ? VISIBLE : GONE);
    }

    /** Formats fullscreen-parity end footer source text (pure, unit-tested). */
    static String buildSourceFooterText(LyricsDocument doc, boolean hasWriters) {
        if (doc == null) return "";
        String sourceLabel = SpicyOrgAttribution.sourceLabel(doc);
        String timing = displayTimingLabel(doc.type);
        StringBuilder sb = new StringBuilder();
        sb.append("Source: ").append(sourceLabel).append(" · ").append(timing);
        if (!hasWriters && !SpicyOrgPolicy.isRestricted(doc)) {
            sb.append("\nlyrics provided by ").append(cleanProviderLabel(doc.provider));
        }
        return sb.toString();
    }

    private static String displayTimingLabel(String documentType) {
        CatalogSource.TimingLevel level = CatalogSource.TimingLevel.fromDocumentType(documentType);
        if (level == null) return "Unsynced";
        switch (level) {
            case SYLLABLE: return "Syllable";
            case WORD: return "Word";
            case LINE: return "Line";
            default: return "Unsynced";
        }
    }

    private static String cleanProviderLabel(String provider) {
        String value = LyricUtils.safe(provider).trim();
        if (value.toLowerCase(Locale.ROOT).endsWith(" cache")) {
            value = value.substring(0, value.length() - " cache".length()).trim();
        }
        return value.isEmpty() ? "unknown" : value;
    }

    private void refreshEffectiveConfig() {
        if (renderConfig == null) {
            effectiveRenderSource = null;
            effectiveRenderConfig = null;
            return;
        }
        if (effectiveRenderConfig != null && effectiveRenderSource == renderConfig) {
            return;
        }
        effectiveRenderSource = renderConfig;
        effectiveRenderConfig = renderConfig.forTheater();
        cachedPolicyConfig = null;
        cachedPolicy = null;
    }

    public void renderFrame(long positionMs, float deltaSeconds) {
        if (!isShowingLyrics() || document == null || renderConfig == null
                || document.appliedLines == null || document.appliedLines.isEmpty()
                || rowsViewport.getWidth() <= 0 || rowsViewport.getHeight() <= 0) {
            return;
        }
        refreshEffectiveConfig();
        LyricsRenderConfig cfg = effectiveRenderConfig != null ? effectiveRenderConfig : renderConfig;
        lastRenderedPositionMs = positionMs;

        List<AppliedLine> lines = document.appliedLines;
        int totalLines = lines.size();
        boolean compact = isCompactPresentation(presentation);
        int width = Math.max(1, rowsViewport.getWidth()
                - rowsHost.getPaddingLeft() - rowsHost.getPaddingRight());
        if (rowsMountedCompact != compact || mountedWidthPx != width) {
            clearMountedRows();
            rowsMountedCompact = compact;
            mountedWidthPx = width;
        }

        boolean staticDoc = LyricsRenderMode.isStatic(document);
        int activeIndex = staticDoc ? 0 : LyricTimeline.findPrimaryActiveRow(lines, positionMs);
        boolean outroActive = !staticDoc
                && cachedLastVocalEndMs > 0L
                && positionMs >= cachedLastVocalEndMs + ResponseCreditOutro.HOLD_MS
                && endFooterContainer.getVisibility() == VISIBLE;
        int clampedAnchor = outroActive
                ? Math.max(0, totalLines - 1)
                : resolveScrollAnchor(lines, activeIndex, positionMs);
        lastRenderedAnchor = clampedAnchor;
        lastRenderedActiveIndex = activeIndex;

        // Refresh spacer heights whenever a mounted row reported a newly measured height.
        if (rowMountController.remeasureMountedRows(lines, rowMountController::remeasureLine)
                || spacerHeightsDirty) {
            spacerHeightsDirty = false;
            rowMountController.updateSpacerHeights(lines, rowHeightEstimator(lines, compact, cfg));
        }

        long focusRange = resolveFocusRange(lines, clampedAnchor, positionMs);
        int focusStart = (int) (focusRange >> 32);
        int focusEnd = (int) (focusRange & 0xffffffffL);
        int requiredMountStart = Math.max(0, focusStart - 1);
        int viewportH = Math.max(1, rowsViewport.getHeight());
        boolean indexEdgeRemount = rowMountController.shouldRemountWindowForViewport(
                lines, clampedAnchor, REMOUNT_EDGE_BUFFER);
        boolean focusRemount = !indexEdgeRemount && needsFocusRemount(
                mountedWindowStart(), mountedWindowEnd(), requiredMountStart, focusEnd);
        boolean coverageRemount = !indexEdgeRemount && !focusRemount && scrollInitialized
                && !rowsColumn.isLayoutRequested()
                && needsCoverageRemount(
                        mountedWindowStart(), mountedWindowEnd(), totalLines, clampedAnchor,
                        rowsHost.getTop(), rowsHost.getBottom(), currentScrollY, viewportH, dp(48));

        // Virtualized bounded window: mount ~25 rows around the active line, expanded only when a
        // resolved duet focus group + its single preceding line extends outside the base window.
        if (indexEdgeRemount || focusRemount || coverageRemount) {
            int previousDisplayRef = scrollInitialized
                    ? selectDisplayedShiftReference(lines, viewportH) : -1;
            captureShiftReference(lines, previousDisplayRef);
            ensureFactories(compact, cfg);
            boolean remounted = rowMountController.renderWindow(
                    lines,
                    clampedAnchor,
                    requiredMountStart,
                    focusEnd,
                    activeIndex,
                    this::buildRowView,
                    null,
                    this::releaseUnmountedRowView,
                    null,
                    rowHeightEstimator(lines, compact, cfg));
            if (remounted) {
                visibleIndicesDirty = true;
                pendingPostLayoutStyle = true;
                boolean displayedRegionSurvived = shiftRefLineIndex >= 0
                        && rowMountController.containsIndex(shiftRefLineIndex);
                if (displayedRegionSurvived) {
                    pendingShiftCompensation = scrollInitialized;
                } else {
                    shiftRefLineIndex = -1;
                    pendingShiftCompensation = false;
                    if (scrollInitialized) {
                        scrollInitialized = false;
                        scrollSpring = null;
                        clearRowCascade();
                    }
                }
            }
        }
        if (shouldShowEndFooter(endFooterHasContent, rowsHost.getChildCount() > 0)
                && endFooterContainer.getVisibility() != VISIBLE) {
            endFooterContainer.setVisibility(VISIBLE);
        }

        // Wait until layout completes after a remount; TheaterLyricsViewport.onLayout runs
        // shift compensation, initial snap, load entrance, and initial neighbor styling before draw.
        if (!rowsColumn.isLayoutRequested()) {
            if (pendingShiftCompensation) {
                applyShiftCompensation(lines);
                pendingShiftCompensation = false;
            }
            updateSmoothScroll(lines, clampedAnchor, positionMs, compact, outroActive, deltaSeconds);
            stepRowCascade(deltaSeconds);
            stepLoadEntrance(deltaSeconds);
            applyVisibleRowStyles(lines, positionMs, activeIndex, deltaSeconds, cfg);
            if (pendingModeEnterAnimation && !shouldDeferModeEnterUntilLayout(
                    shouldShowLyricsRows(presentation), hasAnyBuiltRowViews,
                    rowsColumn.isLayoutRequested())) {
                schedulePendingModeEnter();
            }
        }
    }

    private int mountedWindowStart() {
        int start = Integer.MAX_VALUE;
        for (int idx : rowMountController.mountedIndices()) {
            if (idx < start) start = idx;
        }
        return start == Integer.MAX_VALUE ? 0 : start;
    }

    private int mountedWindowEnd() {
        int end = -1;
        for (int idx : rowMountController.mountedIndices()) {
            if (idx > end) end = idx;
        }
        return end;
    }

    static boolean needsCoverageRemount(
            int windowStart,
            int windowEnd,
            int totalLines,
            int anchor,
            int hostTop,
            int hostBottom,
            float scrollY,
            int viewportH,
            int marginPx
    ) {
        if (totalLines <= FULL_RENDER_THRESHOLD || windowEnd < windowStart || hostBottom <= hostTop) {
            return false;
        }
        boolean lacksAbove = windowStart > 0
                && hostTop > scrollY - marginPx
                && (anchor - windowStart) < WINDOW_BEFORE_ACTIVE;
        boolean lacksBelow = windowEnd < totalLines - 1
                && hostBottom < scrollY + viewportH + marginPx
                && (windowEnd - anchor) < WINDOW_AFTER_ACTIVE;
        return lacksAbove || lacksBelow;
    }

    private int selectDisplayedShiftReference(List<AppliedLine> lines, int viewportH) {
        if (lines == null || viewportH <= 0) return -1;
        int hostTop = rowsHost.getTop();
        float viewportFocus = viewportH * 0.30f;
        int bestIdx = -1;
        float bestDist = Float.MAX_VALUE;
        for (int idx : rowMountController.mountedIndices()) {
            if (idx < 0 || idx >= lines.size()) continue;
            View child = LyricsLineViewState.attachedRowView(lines.get(idx), rowsHost);
            if (child == null || child.getHeight() <= 0) continue;
            float childTop = hostTop + child.getTop() - currentScrollY;
            float childBottom = hostTop + child.getBottom() - currentScrollY;
            if (childBottom <= 0f || childTop >= viewportH) continue;
            float dist = Math.abs((childTop + childBottom) * 0.5f - viewportFocus);
            if (dist < bestDist) {
                bestDist = dist;
                bestIdx = idx;
            }
        }
        return bestIdx;
    }

    private void applyVisibleRowStyles(List<AppliedLine> lines, long positionMs,
                                       int activeIndex, float deltaSeconds,
                                       LyricsRenderConfig cfg) {
        int totalLines = lines.size();
        int viewportH = Math.max(1, rowsViewport.getHeight());
        int buffer = dp(96);
        int hostTop = rowsHost.getTop();
        int visStart = Integer.MAX_VALUE;
        int visEnd = -1;
        for (int idx : rowMountController.mountedIndices()) {
            if (idx < 0 || idx >= totalLines) continue;
            View child = LyricsLineViewState.attachedRowView(lines.get(idx), rowsHost);
            if (child == null || child.getHeight() <= 0) continue;
            float childTop = hostTop + child.getTop() - currentScrollY;
            float childBottom = hostTop + child.getBottom() - currentScrollY;
            if (childBottom < -buffer || childTop > viewportH + buffer) continue;
            if (idx < visStart) visStart = idx;
            if (idx > visEnd) visEnd = idx;
        }
        if (visEnd < visStart && lastRenderedAnchor >= 0
                && rowMountController.containsIndex(lastRenderedAnchor)) {
            visStart = lastRenderedAnchor;
            visEnd = lastRenderedAnchor;
        }
        if (visEnd < visStart) return;

        if (visibleIndicesDirty || visStart != lastVisStart || visEnd != lastVisEnd) {
            visibleIndices.clear();
            for (int i = visStart; i <= visEnd; i++) {
                if (rowMountController.containsIndex(i)) visibleIndices.add(i);
            }
            lastVisStart = visStart;
            lastVisEnd = visEnd;
            visibleIndicesDirty = false;
        }
        if (visibleIndices.isEmpty()) return;

        if (LyricsRenderMode.isStatic(document)) {
            frameRenderer.applyStatic(document, visibleIndices, rowsHost);
        } else {
            syncCrampedZoomMargin();
            frameRenderer.applySynced(document, visibleIndices, rowsHost, cfg,
                    positionMs, activeIndex, deltaSeconds, false, visStart, visEnd);
        }
    }

    private void syncCrampedZoomMargin() {
        if (lastViewportRightMargin <= 0) {
            frameRenderer.setScaleRightMarginExtraPx(0f);
            return;
        }
        View root = rowsViewport.getRootView();
        int rootWidth = root == null ? 0 : root.getWidth();
        rowsViewport.getLocationInWindow(viewportWindowLoc);
        frameRenderer.setScaleRightMarginExtraPx(resolveCrampedRightZoomExtraPx(
                lastViewportRightMargin, rootWidth, viewportWindowLoc[0], rowsViewport.getWidth()));
    }

    static int resolveCrampedRightZoomExtraPx(int viewportRightMarginPx, int rootWidthPx,
                                              int viewportWindowLeftPx, int viewportWidthPx) {
        if (viewportRightMarginPx <= 0) return 0;
        if (rootWidthPx > 0 && viewportWidthPx > 0) {
            int measuredExtra = rootWidthPx - (viewportWindowLeftPx + viewportWidthPx);
            return Math.max(viewportRightMarginPx, measuredExtra);
        }
        return viewportRightMarginPx;
    }

    private void onRowsViewportLayout() {
        if (!isShowingLyrics() || document == null || renderConfig == null
                || document.appliedLines == null || document.appliedLines.isEmpty()) {
            return;
        }
        refreshEffectiveConfig();
        LyricsRenderConfig cfg = effectiveRenderConfig != null ? effectiveRenderConfig : renderConfig;
        List<AppliedLine> lines = document.appliedLines;
        if (pendingShiftCompensation) {
            applyShiftCompensation(lines);
            pendingShiftCompensation = false;
        }
        boolean outroActive = !LyricsRenderMode.isStatic(document)
                && cachedLastVocalEndMs > 0L
                && lastRenderedPositionMs >= cachedLastVocalEndMs + ResponseCreditOutro.HOLD_MS
                && endFooterContainer.getVisibility() == VISIBLE;
        if (!scrollInitialized && lastRenderedAnchor >= 0 && lastRenderedAnchor < lines.size()) {
            updateSmoothScroll(lines, lastRenderedAnchor, lastRenderedPositionMs,
                    isCompactPresentation(presentation), outroActive, 0f);
        }
        if (pendingLoadEntrance) {
            pendingLoadEntrance = false;
            if (shouldRunLoadEntrance()) {
                startLoadEntrance(lines, Math.max(0, lastRenderedAnchor));
            }
        }
        if (pendingPostLayoutStyle && lastRenderedAnchor >= 0 && lastRenderedAnchor < lines.size()) {
            pendingPostLayoutStyle = false;
            visibleIndicesDirty = true;
            applyVisibleRowStyles(lines, lastRenderedPositionMs, lastRenderedActiveIndex, 0f, cfg);
        }
        if (pendingModeEnterAnimation && !shouldDeferModeEnterUntilLayout(
                shouldShowLyricsRows(presentation), hasAnyBuiltRowViews,
                rowsColumn.isLayoutRequested())) {
            schedulePendingModeEnter();
        }
    }

    private void onRowMeasuredHeightChanged() {
        rowMountController.invalidateRowHeightPrefix();
        spacerHeightsDirty = true;
    }

    private void releaseUnmountedRowView(AppliedLine line) {
        if (line == null) return;
        rowCascades.remove(line);
        loadEntrances.remove(line);
        resetRowTransientTransform(line, LyricsLineViewState.rowView(line));
        int measured = LyricsLineViewState.measuredHeightPx(line);
        clearLineViewState(line);
        if (measured > 0) LyricsLineViewState.updateMeasuredHeight(line, measured);
    }

    private void captureShiftReference(List<AppliedLine> lines, int visibleRefIndex) {
        shiftRefLineIndex = -1;
        if (!scrollInitialized || visibleRefIndex < 0 || visibleRefIndex >= lines.size()
                || !rowMountController.containsIndex(visibleRefIndex)) {
            return;
        }
        View ref = LyricsLineViewState.attachedRowView(lines.get(visibleRefIndex), rowsHost);
        if (ref == null || ref.getHeight() <= 0) return;
        shiftRefLineIndex = visibleRefIndex;
        shiftRefRowTopInColumn = rowsHost.getTop() + ref.getTop();
    }

    private void applyShiftCompensation(List<AppliedLine> lines) {
        if (shiftRefLineIndex < 0 || shiftRefLineIndex >= lines.size()) return;
        View ref = LyricsLineViewState.attachedRowView(lines.get(shiftRefLineIndex), rowsHost);
        shiftRefLineIndex = -1;
        if (ref == null || ref.getHeight() <= 0) return;
        int newTop = rowsHost.getTop() + ref.getTop();
        int delta = newTop - shiftRefRowTopInColumn;
        if (delta != 0) {
            currentScrollY += delta;
            if (scrollSpring != null) scrollSpring.shift(delta);
            applyScrollTranslation(currentScrollY);
        }
    }

    private void applyScrollTranslation(float scrollY) {
        rowsColumn.setTranslationY(-scrollY);
        rowsViewport.onScrollTranslationUpdated();
    }

    private void updateSmoothScroll(List<AppliedLine> lines, int clampedAnchor, long positionMs,
                                    boolean compact, boolean outroActive, float deltaSeconds) {
        long focusRange = resolveFocusRange(lines, clampedAnchor, positionMs);
        int focusStart = (int) (focusRange >> 32);
        int focusEnd = (int) (focusRange & 0xffffffffL);
        View focusStartView = LyricsLineViewState.attachedRowView(lines.get(focusStart), rowsHost);
        if (focusStartView == null || focusStartView.getHeight() <= 0) return;
        View focusEndView = focusEnd == focusStart
                ? focusStartView
                : LyricsLineViewState.attachedRowView(lines.get(focusEnd), rowsHost);
        if (focusEndView == null || focusEndView.getHeight() <= 0) {
            focusEndView = focusStartView;
        }

        int viewportH = Math.max(1, rowsViewport.getHeight());
        int focusTop = rowsHost.getTop() + focusStartView.getTop();
        int focusBottom = rowsHost.getTop() + focusEndView.getBottom();
        int focusH = Math.max(1, focusBottom - focusTop);

        boolean hasPrevRow = focusStart > 0;
        int prevSpan = 0;
        if (hasPrevRow) {
            View prevView = LyricsLineViewState.attachedRowView(lines.get(focusStart - 1), rowsHost);
            if (prevView != null && prevView.getHeight() > 0) {
                prevSpan = Math.max(prevView.getHeight(), focusStartView.getTop() - prevView.getTop());
            } else {
                LyricsRenderConfig cfg = effectiveRenderConfig != null ? effectiveRenderConfig : renderConfig;
                prevSpan = rowHeightEstimator(lines, compact, cfg).heightForIndex(focusStart - 1);
            }
        }

        int baseTop = rowsViewport.baseEdgeFadeTopPx();
        int baseBottom = rowsViewport.baseEdgeFadeBottomPx();
        int topPad = dp(compact ? 8 : 12);
        int bottomPad = dp(compact ? 8 : 12);
        float normalDesiredScroll = computeTopFocusScrollTarget(
                focusTop, focusH, prevSpan, hasPrevRow, viewportH, topPad, bottomPad, compact);

        float desiredScroll;
        if (outroActive && endFooterContainer.getVisibility() == VISIBLE
                && endFooterContainer.getHeight() > 0) {
            // Smoothly bring the fullscreen end footer credit into view below the last lyric line
            // without abruptly wiping the final lyrics off screen.
            int footerBottom = endFooterContainer.getBottom();
            int safeBottomPad = Math.max(dp(12), baseBottom / 2);
            float footerScroll = footerBottom - (viewportH - safeBottomPad);
            desiredScroll = Math.max(normalDesiredScroll, footerScroll);
            rowsViewport.setActiveEdgeBands(baseTop, Math.min(baseBottom, dp(12)));
        } else {
            desiredScroll = normalDesiredScroll;
            int activeTargetTop = Math.round(focusTop - desiredScroll);
            int activeTargetBottom = activeTargetTop + focusH;
            long effectiveBands = resolveEffectiveEdgeBands(
                    baseTop, baseBottom, focusH, viewportH, activeTargetTop, activeTargetBottom, dp(24));
            rowsViewport.setActiveEdgeBands(
                    (int) (effectiveBands >> 32), (int) (effectiveBands & 0xffffffffL));
        }

        if (!scrollInitialized || !Motion.animationsEnabled()) {
            scrollSpring = null;
            clearRowCascade();
            currentScrollY = desiredScroll;
            scrollInitialized = true;
            lastScrollTargetAnchor = focusStart;
            lastOutroScrollActive = outroActive;
            applyScrollTranslation(currentScrollY);
            return;
        }

        boolean targetChanged = focusStart != lastScrollTargetAnchor
                || outroActive != lastOutroScrollActive;
        if (targetChanged) {
            lastScrollTargetAnchor = focusStart;
            lastOutroScrollActive = outroActive;
            float delta = desiredScroll - currentScrollY;
            if (Math.abs(delta) > 1f) {
                boolean useCascade = !outroActive
                        && isSlideAnimationEnabled()
                        && Math.abs(delta) <= glideCapPx(viewportH);
                if (useCascade) {
                    // Ported fullscreen Apple slide: jump column scroll immediately and let
                    // per-row staggered springs carry the wave (no two-spring fighting).
                    scrollSpring = null;
                    startRowCascade(lines, focusStart, delta);
                    currentScrollY = desiredScroll;
                    applyScrollTranslation(currentScrollY);
                    return;
                }
                clearRowCascade();
                float maxTravel = viewportH * 1.15f;
                if (Math.abs(delta) > maxTravel) {
                    currentScrollY = desiredScroll - Math.signum(delta) * maxTravel;
                    delta = desiredScroll - currentScrollY;
                    scrollSpring = null;
                }
                if (scrollSpring != null) {
                    scrollSpring.setGoal(desiredScroll);
                } else {
                    float frequency = scrollSpringFrequency(delta, viewportH);
                    float damping = scrollSpringDamping();
                    scrollSpring = new Spring(currentScrollY, frequency, damping);
                    scrollSpring.setGoal(desiredScroll);
                }
            }
        } else if (scrollSpring != null) {
            scrollSpring.setGoal(desiredScroll);
        } else if (rowCascades.isEmpty() && Math.abs(desiredScroll - currentScrollY) > 1f) {
            float delta = desiredScroll - currentScrollY;
            float frequency = scrollSpringFrequency(delta, viewportH);
            scrollSpring = new Spring(currentScrollY, frequency, scrollSpringDamping());
            scrollSpring.setGoal(desiredScroll);
        }

        if (scrollSpring != null) {
            float dt = Math.max(0.001f, Math.min(0.05f, deltaSeconds));
            currentScrollY = scrollSpring.step(dt);
            if (scrollSpring.isAtRest(0.5f, 2f)) {
                currentScrollY = desiredScroll;
                scrollSpring = null;
            }
        }
        applyScrollTranslation(currentScrollY);
    }

    private boolean isAppleStyle() {
        return renderConfig != null && renderConfig.appleStyle;
    }

    private boolean isSlideAnimationEnabled() {
        return isAppleStyle() && motionConfig != null && motionConfig.lineSlideAnimation;
    }

    private boolean shouldRunLoadEntrance() {
        return isAppleStyle() && motionConfig != null && motionConfig.loadLiftAnimation
                && Motion.animationsEnabled();
    }

    private float glideCapPx(int viewportH) {
        if (!isAppleStyle()) return ROW_CASCADE_MAX_OFFSET_PX;
        boolean landscape = getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_LANDSCAPE;
        if (viewportH > 0) return viewportH * (landscape ? 0.6f : 0.45f);
        return ROW_CASCADE_MAX_OFFSET_PX;
    }

    private float cascadeSpeedMultiplier() {
        if (!isAppleStyle()) return 1f;
        float speedPct = motionConfig != null ? motionConfig.appleCascadeSpeed
                : Settings.APPLE_CASCADE_SPEED.defaultValue;
        return Math.max(0.5f, Math.min(2f, speedPct / 100f));
    }

    private float elasticDamping(float baseDamping) {
        if (!isAppleStyle()) return baseDamping;
        float strengthPct = motionConfig != null ? motionConfig.appleSpringStrength
                : Settings.APPLE_SPRING_STRENGTH.defaultValue;
        float elasticity = (strengthPct - 100f) / 100f;
        return Math.max(0.45f, Math.min(0.95f, baseDamping - elasticity * 0.25f));
    }

    private float elasticFrequencyMultiplier() {
        if (!isAppleStyle()) return 1f;
        float strengthPct = motionConfig != null ? motionConfig.appleSpringStrength
                : Settings.APPLE_SPRING_STRENGTH.defaultValue;
        if (strengthPct <= 100f) return 1f;
        return 1f + ((strengthPct - 100f) / 100f) * 0.28f;
    }

    private void startRowCascade(List<AppliedLine> lines, int activeIndex, float scrollDelta) {
        if (lines == null || Math.abs(scrollDelta) < 0.5f) return;
        float speedMul = cascadeSpeedMultiplier();
        float stagger = ROW_CASCADE_STAGGER_SEC / speedMul;
        float maxDelay = ROW_CASCADE_MAX_DELAY_SEC / speedMul;
        float frequency = ROW_CASCADE_FREQUENCY_HZ * speedMul * elasticFrequencyMultiplier();
        float damping = elasticDamping(ROW_CASCADE_DAMPING);
        float direction = Math.signum(scrollDelta);
        float maxTrailing = 0f;
        Map<LyricsLine, Integer> sourceIndices = sourceLineIndices();
        for (int i : rowMountController.mountedIndices()) {
            if (i < 0 || i >= lines.size()) continue;
            AppliedLine line = lines.get(i);
            View row = LyricsLineViewState.attachedRowView(line, rowsHost);
            if (row == null) continue;
            float trailing = direction * signedCascadeDistance(
                    lines, sourceIndices, line, i, activeIndex);
            if (trailing > maxTrailing) maxTrailing = trailing;
            RowCascade existing = rowCascades.get(line);
            if (existing != null) {
                existing.bump(scrollDelta);
                row.setTranslationY(existing.spring.position());
                continue;
            }
            rowCascades.put(line, new RowCascade(scrollDelta, LyricCascadeProfile.forRow(
                    trailing, frequency, damping, stagger, maxDelay)));
            row.setTranslationY(scrollDelta);
        }
        if (endFooterContainer.getVisibility() == VISIBLE) {
            float footerTrailing = direction > 0f ? maxTrailing + 1f : 0f;
            if (footerCascade != null) {
                footerCascade.bump(scrollDelta);
                endFooterContainer.setTranslationY(footerCascade.spring.position());
            } else {
                footerCascade = new RowCascade(scrollDelta, LyricCascadeProfile.forRow(
                        footerTrailing, frequency, damping, stagger, maxDelay));
                endFooterContainer.setTranslationY(scrollDelta);
            }
        }
    }

    private Map<LyricsLine, Integer> sourceLineIndices() {
        if (document == null || document.lines == null || document.lines.isEmpty()) {
            cachedSourceLineIndexDoc = null;
            cachedSourceLineIndexSize = -1;
            cachedSourceLineIndices = Collections.emptyMap();
            return cachedSourceLineIndices;
        }
        int size = document.lines.size();
        if (cachedSourceLineIndexDoc != document || cachedSourceLineIndexSize != size) {
            cachedSourceLineIndices = buildSourceLineIndexMap(document.lines);
            cachedSourceLineIndexDoc = document;
            cachedSourceLineIndexSize = size;
        }
        return cachedSourceLineIndices;
    }

    static Map<LyricsLine, Integer> buildSourceLineIndexMap(List<LyricsLine> sourceLines) {
        if (sourceLines == null || sourceLines.isEmpty()) return Collections.emptyMap();
        IdentityHashMap<LyricsLine, Integer> map = new IdentityHashMap<>(sourceLines.size());
        for (int i = 0; i < sourceLines.size(); i++) {
            LyricsLine src = sourceLines.get(i);
            if (src != null && !map.containsKey(src)) {
                map.put(src, i);
            }
        }
        return map;
    }

    static float signedCascadeDistance(List<AppliedLine> lines,
                                       Map<LyricsLine, Integer> sourceLineIndices,
                                       AppliedLine line,
                                       int rowIndex,
                                       int activeIndex) {
        if (activeIndex < 0 || lines == null || activeIndex >= lines.size()) return 0f;
        AppliedLine active = lines.get(activeIndex);
        if (line != null && active != null && line.sourceLine != null
                && line.sourceLine == active.sourceLine) {
            return 0f;
        }
        if (sourceLineIndices != null && line != null && active != null
                && line.sourceLine != null && active.sourceLine != null) {
            Integer lineIdx = sourceLineIndices.get(line.sourceLine);
            Integer activeIdx = sourceLineIndices.get(active.sourceLine);
            if (lineIdx != null && activeIdx != null) return lineIdx - activeIdx;
        }
        return rowIndex - activeIndex;
    }

    private void stepRowCascade(float deltaSeconds) {
        if (rowCascades.isEmpty() && footerCascade == null) return;
        long now = SystemClock.uptimeMillis();
        Iterator<Map.Entry<AppliedLine, RowCascade>> it = rowCascades.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<AppliedLine, RowCascade> entry = it.next();
            View row = LyricsLineViewState.attachedRowView(entry.getKey(), rowsHost);
            RowCascade cascade = entry.getValue();
            if (row == null) {
                View detached = LyricsLineViewState.rowView(entry.getKey());
                if (detached != null) detached.setTranslationY(0f);
                it.remove();
                continue;
            }
            if (stepSingleCascade(row, cascade, deltaSeconds, now)) {
                it.remove();
            }
        }
        if (footerCascade != null) {
            if (endFooterContainer.getVisibility() != VISIBLE
                    || stepSingleCascade(endFooterContainer, footerCascade, deltaSeconds, now)) {
                endFooterContainer.setTranslationY(0f);
                footerCascade = null;
            }
        }
    }

    private static boolean stepSingleCascade(View target, RowCascade cascade,
                                             float deltaSeconds, long now) {
        if (now - cascade.startedAtMs > ROW_CASCADE_MAX_LIFETIME_MS) {
            float remaining = cascade.spring.position() * 0.72f;
            cascade.spring.snap(0f);
            cascade.spring.nudgePosition(remaining);
            target.setTranslationY(remaining);
            if (Math.abs(remaining) <= 0.5f) {
                target.setTranslationY(0f);
                return true;
            }
            return false;
        }
        float step = deltaSeconds;
        if (cascade.delayRemaining > 0f) {
            cascade.delayRemaining -= deltaSeconds;
            if (cascade.delayRemaining > 0f) return false;
            step = Math.min(deltaSeconds, -cascade.delayRemaining);
            cascade.delayRemaining = 0f;
        }
        float value = cascade.spring.step(Math.max(0.001f, Math.min(0.05f, step)));
        target.setTranslationY(value);
        if (cascade.spring.isAtRest(0.5f, 2f)) {
            target.setTranslationY(0f);
            return true;
        }
        return false;
    }

    private void clearRowCascade() {
        if (!rowCascades.isEmpty()) {
            for (AppliedLine line : rowCascades.keySet()) {
                View row = LyricsLineViewState.rowView(line);
                if (row != null) row.setTranslationY(0f);
            }
            rowCascades.clear();
        }
        if (footerCascade != null) {
            endFooterContainer.setTranslationY(0f);
            footerCascade = null;
        }
    }

    private void startLoadEntrance(List<AppliedLine> lines, int focus) {
        if (lines == null) return;
        clearRowCascade();
        clearLoadEntrance();
        float timeScale = 1f / cascadeSpeedMultiplier();
        Map<LyricsLine, Integer> sourceIndices = sourceLineIndices();
        for (int i : rowMountController.mountedIndices()) {
            if (i < 0 || i >= lines.size()) continue;
            AppliedLine line = lines.get(i);
            if (line == null) continue;
            View row = LyricsLineViewState.attachedRowView(line, rowsHost);
            if (row == null || row.getHeight() <= 0) continue;
            float travel = Math.max(dp(16), Math.min(dp(28), row.getHeight() * 0.4f));
            float distance = focus < 0
                    ? i
                    : Math.abs(signedCascadeDistance(lines, sourceIndices, line, i, focus));
            float delay = Math.min(LOAD_REVEAL_MAX_DELAY_SEC, LOAD_REVEAL_STAGGER_SEC
                    * (1f - (float) Math.pow(0.88f, distance)) / (1f - 0.88f)) * timeScale;
            loadEntrances.put(line, new LoadEntrance(travel, delay, timeScale));
            LyricsLineViewState.setEntranceProgress(line, 0f, 0f);
            applyLoadEntranceFrame(row, 0f, travel);
            row.setHasTransientState(true);
        }
    }

    private void stepLoadEntrance(float deltaSeconds) {
        if (loadEntrances.isEmpty()) return;
        Iterator<Map.Entry<AppliedLine, LoadEntrance>> it = loadEntrances.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<AppliedLine, LoadEntrance> entry = it.next();
            AppliedLine line = entry.getKey();
            LoadEntrance entrance = entry.getValue();
            View row = LyricsLineViewState.attachedRowView(line, rowsHost);
            if (row == null) {
                finishLoadEntrance(line, LyricsLineViewState.rowView(line), entrance);
                it.remove();
                continue;
            }
            float step = deltaSeconds;
            if (entrance.delayRemaining > 0f) {
                entrance.delayRemaining -= deltaSeconds;
                if (entrance.delayRemaining > 0f) continue;
                step = Math.min(deltaSeconds, -entrance.delayRemaining);
                entrance.delayRemaining = 0f;
            }
            entrance.elapsed += step;
            float t = entrance.elapsed / entrance.timeScale;
            if (t >= LOAD_REVEAL_DURATION_SEC) {
                finishLoadEntrance(line, row, entrance);
                it.remove();
                continue;
            }
            float fadeT = Math.min(1f, t / LOAD_REVEAL_FADE_SEC);
            float fade = 1f - (1f - fadeT) * (1f - fadeT) * (1f - fadeT);
            LyricsLineViewState.setEntranceProgress(line, fade, 0f);
            applyLoadEntranceFrame(row, loadRevealSpring(t), entrance.travelPx);
        }
    }

    private static float loadRevealSpring(float t) {
        double omega = 2d * Math.PI * LOAD_REVEAL_FREQUENCY_HZ;
        double zeta = LOAD_REVEAL_DAMPING;
        double omegaD = omega * Math.sqrt(1d - zeta * zeta);
        double envelope = Math.exp(-zeta * omega * t);
        return (float) (1d - envelope * (Math.cos(omegaD * t)
                + zeta * omega / omegaD * Math.sin(omegaD * t)));
    }

    private static void applyLoadEntranceFrame(View row, float progress, float travelPx) {
        if (row == null) return;
        float childOffset = travelPx * (1f - progress);
        if (row instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) row;
            for (int i = 0; i < group.getChildCount(); i++) {
                group.getChildAt(i).setTranslationY(childOffset);
            }
        }
    }

    private static void finishLoadEntrance(AppliedLine line, View row, LoadEntrance entrance) {
        LyricsLineViewState.setEntranceProgress(line, 1f);
        applyLoadEntranceFrame(row, 1f, entrance == null ? 0f : entrance.travelPx);
        if (row != null) row.setHasTransientState(false);
    }

    private void clearLoadEntrance() {
        if (loadEntrances.isEmpty()) return;
        for (Map.Entry<AppliedLine, LoadEntrance> entry : loadEntrances.entrySet()) {
            finishLoadEntrance(entry.getKey(),
                    LyricsLineViewState.rowView(entry.getKey()), entry.getValue());
        }
        loadEntrances.clear();
    }

    private static void resetRowTransientTransform(AppliedLine line, View row) {
        LyricsLineViewState.setEntranceProgress(line, 1f);
        if (row == null) return;
        row.animate().cancel();
        row.setTranslationY(0f);
        row.setScaleX(1f);
        row.setScaleY(1f);
        row.setHasTransientState(false);
        if (row instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) row;
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                child.animate().cancel();
                child.setTranslationY(0f);
                child.setAlpha(1f);
                if (Build.VERSION.SDK_INT >= 31) child.setRenderEffect(null);
            }
        }
    }

    static boolean needsFocusRemount(int mountedStart, int mountedEnd,
                                     int requiredStart, int requiredEnd) {
        if (mountedEnd < mountedStart) return true;
        return requiredStart < mountedStart || requiredEnd > mountedEnd;
    }

    /**
     * Resolves the packed {@code [focusStart, focusEnd]} row range around {@code anchor} so a
     * concurrent duet partner or attached background vocal stays framed together with the active
     * line right below the single previous line.
     */
    static long resolveFocusRange(List<AppliedLine> lines, int anchor, long positionMs) {
        if (lines == null || lines.isEmpty()) return packBands(0, 0);
        int clamped = Math.max(0, Math.min(anchor, lines.size() - 1));
        int start = clamped;
        int end = clamped;
        AppliedLine anchorLine = lines.get(clamped);
        if (anchorLine != null && !anchorLine.dotLine) {
            for (int probe = clamped - 1; probe >= 0; probe--) {
                AppliedLine prev = lines.get(probe);
                if (prev == null || prev.dotLine) break;
                if (LyricTimeline.isRowActiveAt(prev, positionMs)
                        && (prev.oppositeAligned != anchorLine.oppositeAligned || anchorLine.bgLine)) {
                    start = probe;
                    if (!prev.bgLine) break;
                } else if (!prev.bgLine) {
                    break;
                }
            }
            for (int probe = clamped + 1; probe < lines.size(); probe++) {
                AppliedLine next = lines.get(probe);
                if (next == null || next.dotLine) break;
                boolean sameSourceBg = next.bgLine
                        && anchorLine.sourceLine != null
                        && next.sourceLine == anchorLine.sourceLine;
                boolean concurrentDuet = LyricTimeline.isRowActiveAt(next, positionMs)
                        && (next.oppositeAligned != anchorLine.oppositeAligned || next.bgLine);
                if (sameSourceBg || concurrentDuet) {
                    end = probe;
                    if (!next.bgLine) break;
                } else if (!next.bgLine) {
                    break;
                }
            }
        }
        return packBands(start, end);
    }

    /**
     * Places the active focus block ({@code current} + optional {@code duet}) near the top of the
     * Now Playing viewport with space for at most one previous line above and maximum upcoming
     * lines visible below.
     */
    static float computeTopFocusScrollTarget(int focusTop, int focusHeight, int prevRowSpan,
                                             boolean hasPrevRow, int viewportH,
                                             int topPadPx, int bottomPadPx, boolean compact) {
        int safeTop = Math.max(0, topPadPx);
        int safeBottom = Math.max(0, bottomPadPx);
        if (viewportH <= 0 || focusHeight <= 0 || !hasPrevRow) {
            return focusTop - safeTop;
        }
        int idealHeadroom = safeTop + Math.max(0, prevRowSpan);
        int maxPrevBand = Math.round(viewportH * (compact ? 0.24f : 0.28f));
        int fitHeadroom = Math.max(safeTop, viewportH - safeBottom - focusHeight);
        int headroom = Math.max(safeTop, Math.min(idealHeadroom, Math.min(maxPrevBand, fitHeadroom)));
        return focusTop - headroom;
    }

    static long resolveEffectiveEdgeBands(int baseTop, int baseBottom, int rowHeight,
                                          int viewportH, int activeTargetTop,
                                          int activeTargetBottom, int oversizedBottomCap) {
        int safeBaseTop = Math.max(0, baseTop);
        int safeBaseBottom = Math.max(0, baseBottom);
        if (rowHeight <= 0 || viewportH <= 0) {
            return packBands(safeBaseTop, safeBaseBottom);
        }
        if (rowHeight > viewportH) {
            return packBands(0, Math.min(safeBaseBottom, Math.max(0, oversizedBottomCap)));
        }
        int effTop = Math.min(safeBaseTop, Math.max(0, activeTargetTop));
        int effBottom = Math.min(safeBaseBottom, Math.max(0, viewportH - activeTargetBottom));
        return packBands(effTop, effBottom);
    }

    static int computeEdgeHits(float contentTop, float contentBottom, int viewportH,
                               int topClear, int topReach, int bottomReach) {
        if (viewportH <= 0) return 0;
        int mask = 0;
        if (topReach > 0 && contentTop < topClear + topReach) mask |= EDGE_HIT_TOP;
        if (bottomReach > 0 && contentBottom > viewportH - bottomReach) mask |= EDGE_HIT_BOTTOM;
        return mask;
    }

    private static long packBands(int top, int bottom) {
        return (((long) Math.max(0, top)) << 32) | (Math.max(0, bottom) & 0xffffffffL);
    }

    private float scrollSpringFrequency(float distancePx, int viewportH) {
        float span = Math.max(1f, viewportH);
        float reach = Math.min(1f, Math.abs(distancePx) / span);
        float hz = SCROLL_SPRING_NEAR_FREQUENCY_HZ
                + (SCROLL_SPRING_FREQUENCY_HZ - SCROLL_SPRING_NEAR_FREQUENCY_HZ) * reach;
        return hz * cascadeSpeedMultiplier() * elasticFrequencyMultiplier();
    }

    private float scrollSpringDamping() {
        boolean slideEnabled = isSlideAnimationEnabled();
        return slideEnabled ? elasticDamping(SCROLL_SPRING_DAMPING) : 1f;
    }

    private static LyricsMotionConfig readMotionConfig(Context context) {
        if (context == null) return LyricsMotionConfig.read(null);
        try {
            return LyricsMotionConfig.read(SpotifyPlusConfig.from(context));
        } catch (Throwable ignored) {
            return LyricsMotionConfig.read(null);
        }
    }

    private static SpotifyPlusConfig safeConfig(Context context) {
        if (context == null) return null;
        try {
            return SpotifyPlusConfig.from(context);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private LyricsRowVirtualizer.RowHeightEstimator rowHeightEstimator(
            List<AppliedLine> lines, boolean compact, LyricsRenderConfig cfg) {
        int basePx = dp(compact ? 46 : 56);
        int secondaryPx = dp(compact ? 22 : 26);
        boolean showRoman = cfg != null && cfg.transliterationEnabled;
        boolean showTrans = cfg != null && cfg.translationEnabled;
        return index -> rowMountController.rowHeightForIndex(
                lines, index, basePx, secondaryPx, showRoman, showTrans);
    }

    private void ensureFactories(boolean compact, LyricsRenderConfig cfg) {
        if (cachedTextFactory == null) {
            Context ctx = getContext();
            cachedTextFactory = new LyricsTextFactory(ctx, safeConfig(ctx));
            cachedRowFactory = new LyricsRowViewFactory(ctx, cachedTextFactory);
        }
        if (cachedPolicy == null || cachedPolicyConfig != cfg
                || cachedPolicyCompact != compact) {
            cachedPolicy = LyricsSurfaceRowPlanner.SurfacePolicy.theater(cfg, compact);
            cachedPolicyConfig = cfg;
            cachedPolicyCompact = compact;
        }
    }

    private View buildRowView(AppliedLine line) {
        if (line == null || document == null || cachedRowFactory == null) return null;
        LyricsSurfaceRowPlanner.RowPlan plan =
                LyricsSurfaceRowPlanner.plan(line, document, cachedPolicy);
        LyricsRenderConfig cfg = effectiveRenderConfig != null ? effectiveRenderConfig : renderConfig;
        if (cfg != null && cfg.ink != null) {
            plan.options.ink = cfg.ink;
        }
        View row = cachedRowFactory.build(plan.line, plan.options, segmentRomanizer,
                this::onRowMeasuredHeightChanged);
        setNonClickableRecursive(row);
        hasAnyBuiltRowViews = true;
        return row;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        int fullW = getMeasuredWidth() + bleedLeftPx + bleedRightPx;
        int fullH = getMeasuredHeight() + bleedTopPx + bleedBottomPx;
        int wSpec = MeasureSpec.makeMeasureSpec(Math.max(0, fullW), MeasureSpec.EXACTLY);
        int hSpec = MeasureSpec.makeMeasureSpec(Math.max(0, fullH), MeasureSpec.EXACTLY);
        if (ambientHost.getVisibility() != GONE) ambientHost.measure(wSpec, hSpec);
        if (canvasFullScrim.getVisibility() != GONE) canvasFullScrim.measure(wSpec, hSpec);
        if (canvasLowerScrim.getVisibility() != GONE) canvasLowerScrim.measure(wSpec, hSpec);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w != oldw) invalidateMountedRows();
        if (h != oldh) {
            boolean geomChanged = updateRowsViewportGeometry(presentation);
            updateLowerScrimGradient(h);
            scrollInitialized = false;
            if (geomChanged && isInLayout()) {
                post(this::requestLayout);
            }
        }
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        int w = right - left;
        int h = bottom - top;
        int bl = -bleedLeftPx;
        int bt = -bleedTopPx;
        int br = w + bleedRightPx;
        int bb = h + bleedBottomPx;
        if (ambientHost.getVisibility() != GONE) ambientHost.layout(bl, bt, br, bb);
        if (canvasFullScrim.getVisibility() != GONE) canvasFullScrim.layout(bl, bt, br, bb);
        if (canvasLowerScrim.getVisibility() != GONE) canvasLowerScrim.layout(bl, bt, br, bb);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (presentation == Presentation.COVER_THEATER && !modeTransitionState.isExiting()) {
            syncAmbientActive(true);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        hideAndClear();
        super.onDetachedFromWindow();
    }

    private void syncAmbientActive(boolean shouldRun) {
        if (ambientController == null) {
            ambientHost.setVisibility(GONE);
            return;
        }
        if (shouldRun) {
            ambientHost.setVisibility(VISIBLE);
            if (!ambientStarted) {
                ambientStarted = true;
                ambientPausedForVisibility = false;
                lastAmbientDocument = null;
                lastAmbientPlaying = null;
                ambientController.start();
                if (renderConfig != null) {
                    ambientController.applySettings(
                            renderConfig.backgroundStyle, renderConfig.darkening);
                }
                if (lastAmbientTrack != null) {
                    ambientController.updateForTrack(lastAmbientTrack, () -> ambientStarted);
                }
                if (document != null && !lastAmbientTrackUri.isEmpty()) {
                    lastAmbientDocument = document;
                    ambientController.updateForDocument(lastAmbientTrackUri, document);
                }
            }
        } else {
            ambientHost.setVisibility(GONE);
            if (ambientStarted) {
                ambientStarted = false;
                ambientPausedForVisibility = false;
                lastAmbientDocument = null;
                lastAmbientPlaying = null;
                ambientController.stop();
            }
        }
    }

    private void syncAmbientVisibilityPause(boolean visibleNow) {
        if (ambientController == null || !ambientStarted) return;
        if (!visibleNow && !ambientPausedForVisibility) {
            ambientPausedForVisibility = true;
            ambientController.pauseAnimation();
        } else if (visibleNow && ambientPausedForVisibility) {
            ambientPausedForVisibility = false;
            ambientController.resumeAnimation();
        }
    }

    private void updateSafeAreaPadding() {
        int top = presentation == Presentation.BELOW_VIDEO && belowVideoTopPx > safeTopPx
                ? belowVideoTopPx : safeTopPx;
        if (safeArea.getPaddingTop() == top && safeArea.getPaddingBottom() == safeBottomPx) return;
        safeArea.setPadding(0, top, 0, safeBottomPx);
    }

    static final class ViewportGeometry {
        final int topMargin;
        final int bottomMargin;
        final int rightMargin;
        final int padLeft;
        final int padRight;

        ViewportGeometry(int topMargin, int bottomMargin, int rightMargin,
                         int padLeft, int padRight) {
            this.topMargin = topMargin;
            this.bottomMargin = bottomMargin;
            this.rightMargin = rightMargin;
            this.padLeft = padLeft;
            this.padRight = padRight;
        }
    }

    /**
     * Computes lyric viewport margins across modes. Both {@code COVER_THEATER} and
     * {@code CANVAS_FULL} have zero floating buttons and share identical full-stage framing
     * ({@code 4dp} top, {@code 12dp} bottom, {@code 24dp} horizontal padding) so cover and
     * video-bg layouts look identical while keeping upcoming lines clear of footer artwork.
     */
    static ViewportGeometry computeViewportGeometry(Presentation mode, int stageH, float density) {
        int dp4 = Math.round(4f * density);
        int dp12 = Math.round(12f * density);
        int dp24 = Math.round(24f * density);

        if (mode == Presentation.BELOW_VIDEO) {
            return new ViewportGeometry(0, dp4, 0, dp24, dp24);
        }
        return new ViewportGeometry(dp4, dp12, 0, dp24, dp24);
    }

    private boolean updateRowsViewportGeometry(Presentation mode) {
        boolean compact = isCompactPresentation(mode);
        int stageH = Math.max(0, getHeight() - safeArea.getPaddingTop() - safeBottomPx);
        ViewportGeometry geom = computeViewportGeometry(
                mode, stageH, getResources().getDisplayMetrics().density);

        if (rowsHost.getPaddingLeft() != geom.padLeft || rowsHost.getPaddingRight() != geom.padRight) {
            rowsHost.setPadding(geom.padLeft, 0, geom.padRight, 0);
        }
        rowsViewport.setCompactEdges(compact);

        boolean marginsChanged = geom.topMargin != lastViewportTopMargin
                || geom.bottomMargin != lastViewportBottomMargin
                || geom.rightMargin != lastViewportRightMargin;
        if (marginsChanged) {
            lastViewportTopMargin = geom.topMargin;
            lastViewportBottomMargin = geom.bottomMargin;
            lastViewportRightMargin = geom.rightMargin;
            LayoutParams vpLp = (LayoutParams) rowsViewport.getLayoutParams();
            vpLp.topMargin = geom.topMargin;
            vpLp.bottomMargin = geom.bottomMargin;
            vpLp.rightMargin = geom.rightMargin;
            rowsViewport.setLayoutParams(vpLp);
        }
        syncCrampedZoomMargin();
        return marginsChanged;
    }

    static int resolveScrollAnchor(List<AppliedLine> lines, int activeIndex, long positionMs) {
        if (lines == null || lines.isEmpty()) return 0;
        int last = lines.size() - 1;
        if (activeIndex >= 0) return Math.min(activeIndex, last);
        int nearest = 0;
        for (int i = 0; i <= last; i++) {
            AppliedLine line = lines.get(i);
            if (line == null) continue;
            if (line.startMs <= positionMs) nearest = i;
            else break;
        }
        return nearest;
    }

    private void updateLowerScrimGradient(int viewHeight) {
        if (presentation != Presentation.BELOW_VIDEO) return;
        int fullH = viewHeight + bleedTopPx + bleedBottomPx;
        if (fullH <= 0) return;
        int footerTopFull = bleedTopPx + Math.max(0, viewHeight - safeBottomPx);
        int stageH = Math.max(0, viewHeight - safeArea.getPaddingTop() - safeBottomPx);
        int bandTopFull = Math.max(bleedTopPx, footerTopFull - stageH);
        if (fullH == lastLowerScrimFullHeight && bandTopFull == lastLowerScrimBandTop
                && footerTopFull == lastLowerScrimFooterTop) {
            return;
        }
        lastLowerScrimFullHeight = fullH;
        lastLowerScrimBandTop = bandTopFull;
        lastLowerScrimFooterTop = footerTopFull;

        float footerFrac = clamp01(footerTopFull / (float) fullH);
        float bandTopFrac = clamp01(bandTopFull / (float) fullH);
        float[] stops = lowerScrimStops(bandTopFrac, footerFrac);
        canvasLowerScrim.setGradient(BELOW_VIDEO_SCRIM_COLORS, stops);
    }

    static float[] lowerScrimStops(float bandTopFrac, float footerFrac) {
        float clampedBandTop = clamp01(bandTopFrac);
        float clampedFooter = Math.max(clampedBandTop, clamp01(footerFrac));
        float bandSpan = Math.max(0f, clampedFooter - clampedBandTop);
        float footerSpan = Math.max(0f, 1f - clampedFooter);
        float[] raw = new float[]{
                0.00f,
                clampedBandTop,
                clamp01(clampedBandTop + bandSpan * 0.14f),
                clamp01(clampedBandTop + bandSpan * 0.32f),
                clamp01(clampedBandTop + bandSpan * 0.58f),
                clamp01(clampedBandTop + bandSpan * 0.85f),
                clamp01(clampedFooter + footerSpan * 0.30f),
                1.00f
        };
        return enforceMonotonicStops(raw);
    }

    private static float[] enforceMonotonicStops(float[] stops) {
        for (int i = 1; i < stops.length; i++) {
            if (stops[i] < stops[i - 1]) stops[i] = stops[i - 1];
        }
        return stops;
    }

    private static float clamp01(float value) {
        return Math.max(0f, Math.min(1f, value));
    }

    private static void setNonClickableRecursive(View view) {
        if (view == null) return;
        view.setClickable(false);
        view.setLongClickable(false);
        view.setFocusable(false);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                setNonClickableRecursive(group.getChildAt(i));
            }
        }
    }

    private void invalidateMountedRows() {
        clearMountedRows();
    }

    public void clearMountedRows() {
        clearRowCascade();
        clearLoadEntrance();
        if (hasAnyBuiltRowViews && document != null && document.appliedLines != null) {
            List<AppliedLine> lines = document.appliedLines;
            for (int i = 0; i < lines.size(); i++) {
                AppliedLine line = lines.get(i);
                if (LyricsLineViewState.rowView(line) != null) {
                    resetRowTransientTransform(line, LyricsLineViewState.rowView(line));
                    clearLineViewState(line);
                }
            }
        }
        hasAnyBuiltRowViews = false;
        endFooterContainer.setVisibility(GONE);
        styleBatcher.clearPendingWrites();
        rowMountController.reset();
        applyScrollTranslation(0f);
        visibleIndices.clear();
        lastVisStart = -1;
        lastVisEnd = -1;
        visibleIndicesDirty = true;
        mountedWidthPx = -1;
        scrollSpring = null;
        currentScrollY = 0f;
        scrollInitialized = false;
        lastScrollTargetAnchor = Integer.MIN_VALUE;
        lastOutroScrollActive = false;
        lastRenderedAnchor = -1;
        lastRenderedActiveIndex = Integer.MIN_VALUE;
        shiftRefLineIndex = -1;
        pendingShiftCompensation = false;
        pendingPostLayoutStyle = false;
        spacerHeightsDirty = false;
        cachedSourceLineIndexDoc = null;
        cachedSourceLineIndexSize = -1;
        cachedSourceLineIndices = Collections.emptyMap();
    }

    private void clearLineViewState(AppliedLine line) {
        LyricsLineViewState.clear(line, rowsHost,
                target -> LyricsLineViewState.invalidate(target, styleBatcher));
    }

    /**
     * Pure non-consuming stage tap observer supporting {@link LiveCardTapMode#OFF},
     * {@link LiveCardTapMode#SINGLE_TAP}, and {@link LiveCardTapMode#DOUBLE_TAP} (aligned with
     * Android's {@code GestureDetector} timing and slop rules) so tapping or double-tapping the
     * lyrics stage toggles 1-line &lt;-&gt; full takeover without interfering with horizontal
     * {@code track_carousel} swipes or vertical {@code PeekScrollView} scrolling.
     */
    static final class StageTapObserver {
        private final float touchSlopSq;
        private final float doubleTapSlopSq;
        private final long minInterTapMs;
        private final long doubleTapTimeoutMs;
        private final long maxTapDurationMs;

        private LiveCardTapMode mode = LiveCardTapMode.DOUBLE_TAP;
        private boolean activeGestureValid;
        private long activeDownTime = Long.MIN_VALUE;
        private float activeDownX;
        private float activeDownY;

        private boolean hasFirstTap;
        private long firstTapDownTime;
        private long firstTapUpTime;
        private float firstTapDownX;
        private float firstTapDownY;
        private boolean secondTapCandidate;

        StageTapObserver(int touchSlopPx, int doubleTapSlopPx,
                         long minInterTapMs, long doubleTapTimeoutMs,
                         long maxTapDurationMs) {
            float ts = Math.max(1f, touchSlopPx);
            float dts = Math.max(ts, doubleTapSlopPx);
            this.touchSlopSq = ts * ts;
            this.doubleTapSlopSq = dts * dts;
            this.minInterTapMs = Math.max(0L, minInterTapMs);
            this.doubleTapTimeoutMs = Math.max(this.minInterTapMs, doubleTapTimeoutMs);
            this.maxTapDurationMs = Math.max(1L, maxTapDurationMs);
        }

        void setMode(LiveCardTapMode nextMode) {
            LiveCardTapMode resolved = nextMode == null ? LiveCardTapMode.DOUBLE_TAP : nextMode;
            if (mode == resolved) return;
            mode = resolved;
            reset();
        }

        LiveCardTapMode getMode() {
            return mode;
        }

        boolean isTracking() {
            return activeGestureValid || hasFirstTap || secondTapCandidate;
        }

        void reset() {
            activeGestureValid = false;
            activeDownTime = Long.MIN_VALUE;
            hasFirstTap = false;
            secondTapCandidate = false;
        }

        boolean onTouch(int actionMasked, long downTime, long eventTime, float x, float y) {
            return onTouch(actionMasked, downTime, eventTime, x, y, true);
        }

        boolean onTouch(int actionMasked, long downTime, long eventTime, float x, float y,
                        boolean allowSingleTap) {
            if (mode == LiveCardTapMode.OFF) {
                reset();
                return false;
            }
            switch (actionMasked) {
                case MotionEvent.ACTION_DOWN: {
                    activeGestureValid = true;
                    activeDownTime = downTime;
                    activeDownX = x;
                    activeDownY = y;
                    if (mode == LiveCardTapMode.DOUBLE_TAP && hasFirstTap) {
                        long sinceFirstDown = eventTime - firstTapDownTime;
                        long interTap = eventTime - firstTapUpTime;
                        float dx = x - firstTapDownX;
                        float dy = y - firstTapDownY;
                        if (sinceFirstDown >= 0L && sinceFirstDown < doubleTapTimeoutMs
                                && interTap >= minInterTapMs && interTap <= doubleTapTimeoutMs
                                && (dx * dx + dy * dy) < doubleTapSlopSq) {
                            secondTapCandidate = true;
                        } else {
                            hasFirstTap = false;
                            secondTapCandidate = false;
                        }
                    } else {
                        secondTapCandidate = false;
                    }
                    return false;
                }
                case MotionEvent.ACTION_MOVE: {
                    if (!activeGestureValid || downTime != activeDownTime) return false;
                    if (exceedsTouchSlop(x, y)) {
                        reset();
                    }
                    return false;
                }
                case MotionEvent.ACTION_POINTER_DOWN:
                case MotionEvent.ACTION_CANCEL: {
                    reset();
                    return false;
                }
                case MotionEvent.ACTION_UP: {
                    if (!activeGestureValid || downTime != activeDownTime) {
                        activeGestureValid = false;
                        return false;
                    }
                    activeGestureValid = false;
                    long duration = eventTime - downTime;
                    if (duration < 0L || duration > maxTapDurationMs || exceedsTouchSlop(x, y)) {
                        reset();
                        return false;
                    }
                    if (mode == LiveCardTapMode.SINGLE_TAP) {
                        reset();
                        return allowSingleTap;
                    }
                    if (secondTapCandidate) {
                        reset();
                        return true;
                    }
                    hasFirstTap = true;
                    firstTapDownTime = downTime;
                    firstTapUpTime = eventTime;
                    firstTapDownX = activeDownX;
                    firstTapDownY = activeDownY;
                    return false;
                }
                default:
                    return false;
            }
        }

        private boolean exceedsTouchSlop(float x, float y) {
            float dx = x - activeDownX;
            float dy = y - activeDownY;
            return (dx * dx + dy * dy) > touchSlopSq;
        }
    }

    private static boolean rendersLyrics(Presentation p) {
        return p == Presentation.COVER_THEATER
                || p == Presentation.CANVAS_FULL
                || p == Presentation.BELOW_VIDEO;
    }

    private static boolean isCompactPresentation(Presentation p) {
        return p == Presentation.BELOW_VIDEO;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    static void resolveScrollEdgeLengths(int h, int topClear, int effBlurTop, int effBlurBottom,
                                         int baseFadeTop, int effFadeTop, int effFadeBottom,
                                         int[] out) {
        if (h <= 0) {
            out[0] = 0;
            out[1] = 0;
            out[2] = 0;
            out[3] = 0;
            return;
        }
        int clampedClear = Math.max(0, Math.min(h, topClear));
        if (clampedClear == 0) {
            int bt = Math.max(0, Math.min(h, effBlurTop));
            int bb = Math.max(0, Math.min(h - bt, effBlurBottom));
            int ft = Math.max(0, Math.min(h, effFadeTop));
            int fb = Math.max(0, Math.min(h - ft, effFadeBottom));
            out[0] = bt;
            out[1] = bb;
            out[2] = ft;
            out[3] = fb;
            return;
        }
        int remaining = Math.max(0, h - clampedClear);
        int ft = Math.min(Math.max(Math.max(0, effFadeTop), Math.max(0, baseFadeTop)),
                Math.round(remaining * 0.28f));
        int availBottom = Math.max(0, remaining - ft);
        int bb = Math.min(Math.max(0, effBlurBottom), availBottom);
        int fb = Math.min(Math.max(0, effFadeBottom), availBottom);
        out[0] = 0;
        out[1] = bb;
        out[2] = ft;
        out[3] = fb;
    }

    static int computeBaseEdgeFadeBottomPx(boolean compact, int height, float density) {
        if (height <= 0) return 0;
        int bottomTarget = Math.round((compact ? 24f : 36f) * density);
        return Math.min(bottomTarget, Math.round(height * 0.12f));
    }

    /**
     * Unbounded-height lyric viewport with crisp blur-free rendering and a lightweight 10-stop
     * eased {@code DST_OUT} alpha fade at the top and bottom viewport edges (plus status-bar
     * clearance during {@code PeekScrollView} scrolling).
     */
    private static final class TheaterLyricsViewport extends FrameLayout {
        private final Runnable onLayoutCompleted;
        private View columnHost;
        private View rowsHostRef;
        private boolean compactEdges;
        private int statusBarTopPx;
        private int baseEdgeFadeTop;
        private int baseEdgeFadeBottom;
        private int activeEdgeFadeTop;
        private int activeEdgeFadeBottom;
        private boolean hasActiveEdgeOverride;
        private Paint edgeClearPaint;
        private Paint edgeFadePaint;
        private LinearGradient edgeFadeShader;
        private final Matrix edgeFadeMatrix = new Matrix();
        private final int[] drawWindowLoc = new int[2];
        private final int[] scrollCheckLoc = new int[2];
        private final int[] edgeLengths = new int[4];
        private int lastDrawnTopClear;
        private int lastDrawnEdgeMask;
        private float lastNotifiedTranslationY = Float.NaN;
        private android.view.ViewTreeObserver scrollObserver;
        private final android.view.ViewTreeObserver.OnScrollChangedListener scrollListener = () -> {
            if (statusBarTopPx <= 0 || getVisibility() != VISIBLE || getHeight() <= 0) return;
            getLocationInWindow(scrollCheckLoc);
            int nextTopClear = Math.max(0, Math.min(getHeight(), statusBarTopPx - scrollCheckLoc[1]));
            if (nextTopClear != lastDrawnTopClear) invalidate();
        };

        TheaterLyricsViewport(Context context, Runnable onLayoutCompleted) {
            super(context);
            this.onLayoutCompleted = onLayoutCompleted;
            setWillNotDraw(false);
        }

        void setContentHosts(View column, View rows) {
            this.columnHost = column;
            this.rowsHostRef = rows;
        }

        void setStatusBarTopPx(int topPx) {
            int clamped = Math.max(0, topPx);
            if (statusBarTopPx == clamped) return;
            statusBarTopPx = clamped;
            invalidate();
        }

        void setCompactEdges(boolean compact) {
            if (compactEdges == compact) return;
            compactEdges = compact;
            recomputeEdgeBands(getHeight());
            invalidate();
        }

        int baseEdgeFadeTopPx() {
            return baseEdgeFadeTop;
        }

        int baseEdgeFadeBottomPx() {
            return baseEdgeFadeBottom;
        }

        void setActiveEdgeBands(int topPx, int bottomPx) {
            int t = Math.max(0, topPx);
            int b = Math.max(0, bottomPx);
            if (hasActiveEdgeOverride && activeEdgeFadeTop == t && activeEdgeFadeBottom == b) {
                return;
            }
            hasActiveEdgeOverride = true;
            activeEdgeFadeTop = t;
            activeEdgeFadeBottom = b;
            invalidate();
        }

        private void recomputeEdgeBands(int height) {
            if (height <= 0) {
                baseEdgeFadeTop = 0;
                baseEdgeFadeBottom = 0;
                hasActiveEdgeOverride = false;
                return;
            }
            float d = getResources().getDisplayMetrics().density;
            int topTarget = Math.round((compactEdges ? 16f : 20f) * d);
            baseEdgeFadeTop = Math.min(topTarget, Math.round(height * 0.08f));
            baseEdgeFadeBottom = computeBaseEdgeFadeBottomPx(compactEdges, height, d);
            hasActiveEdgeOverride = false;
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            recomputeEdgeBands(h);
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            scrollObserver = getViewTreeObserver();
            if (scrollObserver != null && scrollObserver.isAlive()) {
                scrollObserver.addOnScrollChangedListener(scrollListener);
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            if (scrollObserver != null && scrollObserver.isAlive()) {
                scrollObserver.removeOnScrollChangedListener(scrollListener);
            } else {
                android.view.ViewTreeObserver current = getViewTreeObserver();
                if (current != null && current.isAlive()) {
                    current.removeOnScrollChangedListener(scrollListener);
                }
            }
            scrollObserver = null;
            super.onDetachedFromWindow();
        }

        @Override
        protected void measureChild(View child, int parentWidthMeasureSpec,
                                    int parentHeightMeasureSpec) {
            ViewGroup.LayoutParams lp = child.getLayoutParams();
            int childWidthSpec = getChildMeasureSpec(parentWidthMeasureSpec,
                    getPaddingLeft() + getPaddingRight(), lp.width);
            int childHeightSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
            child.measure(childWidthSpec, childHeightSpec);
        }

        @Override
        protected void measureChildWithMargins(View child, int parentWidthMeasureSpec,
                                               int widthUsed, int parentHeightMeasureSpec,
                                               int heightUsed) {
            MarginLayoutParams lp = (MarginLayoutParams) child.getLayoutParams();
            int childWidthSpec = getChildMeasureSpec(parentWidthMeasureSpec,
                    getPaddingLeft() + getPaddingRight() + lp.leftMargin + lp.rightMargin + widthUsed,
                    lp.width);
            int childHeightSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
            child.measure(childWidthSpec, childHeightSpec);
        }

        void onScrollTranslationUpdated() {
            if (columnHost == null || getVisibility() != VISIBLE || getHeight() <= 0) return;
            float ty = columnHost.getTranslationY();
            boolean moved = Float.isNaN(lastNotifiedTranslationY)
                    || Math.abs(ty - lastNotifiedTranslationY) > 0.01f;
            lastNotifiedTranslationY = ty;
            int nextMask = currentEdgeMask(getHeight(), lastDrawnTopClear);
            if (nextMask != lastDrawnEdgeMask
                    || (moved && (nextMask != 0 || lastDrawnEdgeMask != 0 || lastDrawnTopClear > 0))) {
                invalidate();
            }
        }

        private int currentEdgeMask(int h, int topClear) {
            int effFadeTop = hasActiveEdgeOverride
                    ? Math.min(baseEdgeFadeTop, activeEdgeFadeTop) : baseEdgeFadeTop;
            int effFadeBottom = hasActiveEdgeOverride
                    ? Math.min(baseEdgeFadeBottom, activeEdgeFadeBottom) : baseEdgeFadeBottom;
            resolveScrollEdgeLengths(h, topClear, 0, 0,
                    baseEdgeFadeTop, effFadeTop, effFadeBottom, edgeLengths);
            int topReach = edgeLengths[2];
            int bottomReach = edgeLengths[3];
            if (columnHost == null || rowsHostRef == null || rowsHostRef.getHeight() <= 0) {
                return (topReach > 0 ? EDGE_HIT_TOP : 0)
                        | (bottomReach > 0 ? EDGE_HIT_BOTTOM : 0);
            }
            float contentTop = rowsHostRef.getTop() + columnHost.getTranslationY();
            float contentBottom = columnHost.getHeight() + columnHost.getTranslationY();
            return computeEdgeHits(contentTop, contentBottom, h, topClear, topReach, bottomReach);
        }

        @Override
        protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            super.onLayout(changed, left, top, right, bottom);
            if (onLayoutCompleted != null) onLayoutCompleted.run();
            onScrollTranslationUpdated();
        }

        @Override
        public void draw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) {
                super.draw(canvas);
                return;
            }
            int effFadeTop = hasActiveEdgeOverride
                    ? Math.min(baseEdgeFadeTop, activeEdgeFadeTop) : baseEdgeFadeTop;
            int effFadeBottom = hasActiveEdgeOverride
                    ? Math.min(baseEdgeFadeBottom, activeEdgeFadeBottom) : baseEdgeFadeBottom;

            getLocationInWindow(drawWindowLoc);
            int topClear = Math.max(0, Math.min(h, statusBarTopPx - drawWindowLoc[1]));
            lastDrawnTopClear = topClear;

            int edgeMask = currentEdgeMask(h, topClear);
            lastDrawnEdgeMask = edgeMask;
            boolean contentHitsTop = (edgeMask & EDGE_HIT_TOP) != 0;
            boolean contentHitsBottom = (edgeMask & EDGE_HIT_BOTTOM) != 0;

            resolveScrollEdgeLengths(h, topClear, 0, 0,
                    baseEdgeFadeTop, effFadeTop, effFadeBottom, edgeLengths);
            int fadeTop = contentHitsTop ? edgeLengths[2] : 0;
            int fadeBottom = contentHitsBottom ? edgeLengths[3] : 0;

            boolean needsLayer = topClear > 0 || fadeTop > 0 || fadeBottom > 0;
            if (!needsLayer) {
                super.draw(canvas);
                return;
            }
            if (edgeFadePaint == null) {
                PorterDuffXfermode dstOut = new PorterDuffXfermode(PorterDuff.Mode.DST_OUT);
                edgeClearPaint = new Paint();
                edgeClearPaint.setColor(0xFF000000);
                edgeClearPaint.setXfermode(dstOut);
                edgeFadePaint = new Paint();
                edgeFadePaint.setXfermode(dstOut);
                edgeFadeShader = new LinearGradient(0f, 0f, 0f, 1f,
                        new int[]{
                                0xFF000000, 0xF2000000, 0xD6000000, 0xAD000000, 0x7D000000,
                                0x4D000000, 0x26000000, 0x0F000000, 0x04000000, 0x00000000
                        },
                        new float[]{0f, 0.10f, 0.21f, 0.33f, 0.46f, 0.59f, 0.72f, 0.84f, 0.93f, 1f},
                        Shader.TileMode.CLAMP);
                edgeFadePaint.setShader(edgeFadeShader);
            }
            int save = canvas.saveLayer(0f, 0f, w, h, null);
            super.draw(canvas);
            if (topClear > 0) {
                canvas.drawRect(0f, 0f, w, topClear, edgeClearPaint);
            }
            if (fadeTop > 0 && topClear < h) {
                int clampedFadeTop = Math.min(fadeTop, h - topClear);
                edgeFadeMatrix.setScale(1f, clampedFadeTop);
                edgeFadeMatrix.postTranslate(0f, topClear);
                edgeFadeShader.setLocalMatrix(edgeFadeMatrix);
                canvas.drawRect(0f, topClear, w, topClear + clampedFadeTop, edgeFadePaint);
            }
            if (fadeBottom > 0) {
                edgeFadeMatrix.setScale(1f, -fadeBottom);
                edgeFadeMatrix.postTranslate(0f, h);
                edgeFadeShader.setLocalMatrix(edgeFadeMatrix);
                canvas.drawRect(0f, h - fadeBottom, w, h, edgeFadePaint);
            }
            canvas.restoreToCount(save);
        }
    }

    /** Zero-allocation full-bleed multi-stop vertical gradient scrim. */
    private static final class ScrimView extends View {
        private final Paint paint = new Paint(Paint.DITHER_FLAG);
        private int[] colors;
        private float[] stops;
        private int builtHeight = -1;

        ScrimView(Context context) {
            super(context);
        }

        void setGradient(int[] nextColors, float[] nextStops) {
            colors = nextColors;
            stops = nextStops;
            builtHeight = -1;
            rebuildShaderIfNeeded(getHeight());
            invalidate();
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            rebuildShaderIfNeeded(h);
        }

        private void rebuildShaderIfNeeded(int height) {
            if (colors == null || stops == null || height <= 0 || height == builtHeight) return;
            builtHeight = height;
            paint.setShader(new LinearGradient(
                    0f, 0f, 0f, height, colors, stops, Shader.TileMode.CLAMP));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (paint.getShader() == null) return;
            canvas.drawRect(0f, 0f, getWidth(), getHeight(), paint);
        }
    }
}
