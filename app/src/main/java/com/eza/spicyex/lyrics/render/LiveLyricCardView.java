package com.eza.spicyex.lyrics.render;

import com.eza.spicyex.lyrics.AppliedLine;
import com.eza.spicyex.lyrics.LyricsDocument;
import com.eza.spicyex.lyrics.SyllableSegment;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Gravity;
import android.view.View.MeasureSpec;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.eza.spicyex.settings.SpotifyPlusConfig;
import com.eza.spicyex.settings.values.LiveCardOverflow;
import com.eza.spicyex.settings.values.LiveCardScrollScope;
import com.eza.spicyex.settings.values.LiveCardTransition;
import com.eza.spicyex.ui.Motion;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * In-player live-lyric renderer.
 *
 * This intentionally mounts one normal fullscreen lyric row and drives it through
 * {@link LyricsFrameRenderer}. The now-playing card has different sizing and host layout, but the
 * text/word animation path should stay the same as fullscreen instead of carrying a second renderer.
 */
public final class LiveLyricCardView extends LinearLayout {
    private static final Set<Integer> ACTIVE_ROW = Collections.singleton(0);

    private final OverflowViewport stage;
    private final SpicyOrgAttributionView attribution;
    private final ResponseCreditOutro.DocumentWindow creditWindow = new ResponseCreditOutro.DocumentWindow();
    private final FrameStyleBatcher styleBatcher;
    private final LyricsFrameRenderer frameRenderer;
    private final LyricsDocument oneRowDocument = new LyricsDocument();

    private LinearLayout rowHost;
    private final ExitingHostTracker<View> exitingHosts = new ExitingHostTracker<>(this::removeExitingHost);
    private AppliedLine mountedSourceLine;
    private AppliedLine mountedLine;
    private LyricsSurfaceRowPlanner.RowPlan mountedRowPlan;
    private LyricsRenderConfig mountedLiveConfig;
    private final List<LineOverflowViewport> mountedOverflowViewports = new ArrayList<>();
    private String mountedConfigKey = "";
    private LiveCardOverflow mountedOverflowMode = LiveCardOverflow.WRAP;
    private final FrozenInteractionGate interactionGate = new FrozenInteractionGate(
            new FrozenInteractionGate.Host() {
                @Override public void setClickable(boolean clickable) {
                    LiveLyricCardView.this.setClickable(clickable);
                }

                @Override public void setDescendantFocusability(int focusability) {
                    LiveLyricCardView.this.setDescendantFocusability(focusability);
                }

                @Override public void setImportantForAccessibility(int mode) {
                    LiveLyricCardView.this.setImportantForAccessibility(mode);
                }

                @Override public void cancelPendingInputEvents() {
                    LiveLyricCardView.this.cancelPendingInputEvents();
                }
            });

    public LiveLyricCardView(Context context) {
        super(context);
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setMinimumHeight(dp(64));
        setClipToPadding(false);
        setClipChildren(false);

        styleBatcher = new FrameStyleBatcher(context);
        frameRenderer = new LyricsFrameRenderer(context, styleBatcher);

        stage = new OverflowViewport(context);
        stage.setClipToPadding(false);
        stage.setClipChildren(false);
        rowHost = newRowHost(context);
        stage.addView(rowHost, rowHostLayoutParams(mountedOverflowMode));
        addView(stage, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        attribution = new SpicyOrgAttributionView(context);
        addView(attribution, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
    }

    public void applyConfig(LyricsRenderConfig config) {
        String key = configKey(config);
        if (!key.equals(mountedConfigKey)) {
            mountedLine = null;
            mountedConfigKey = key;
        }
        requestLayout();
        invalidateForFrame();
    }

    public void invalidateMountedContent() {
        mountedLine = null;
        mountedRowPlan = null;
        mountedLiveConfig = null;
    }

    /**
     * Freezes or restores interaction across this card and all descendants (including linked
     * outro credits in {@link SpicyOrgAttributionView}) while keeping {@code View.VISIBLE} intact
     * so Spotify's {@code animateLayoutChanges} footer never runs a disappearing fade.
     */
    public void setFrozenForTheater(boolean frozen) {
        interactionGate.setFrozen(frozen);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        return interactionGate.dispatchTouch(() -> super.dispatchTouchEvent(ev));
    }

    public void renderLine(Activity activity, AppliedLine line, LyricsRenderConfig config,
                           long positionMs, float deltaSeconds,
                           LyricsDocument document,
                           LyricsRowViewFactory.RomanizedWordProvider romanizedWordProvider,
                           boolean animateMount) {
        attribution.bind(null);
        if (activity == null || line == null || config == null) {
            clear();
            return;
        }
        if (mountedSourceLine != line || mountedLine == null || mountedRowPlan == null || mountedLiveConfig == null) {
            LyricsRenderConfig liveConfig = config.forLiveCard();
            LyricsSurfaceRowPlanner.RowPlan rowPlan = LyricsSurfaceRowPlanner.plan(
                    line, document, LyricsSurfaceRowPlanner.SurfacePolicy.liveCard(liveConfig));
            String key = rowConfigKey(liveConfig, rowPlan);
            mountLine(activity, line, rowPlan, liveConfig, romanizedWordProvider, animateMount);
            mountedConfigKey = key;
        }
        AppliedLine renderLine = mountedLine == null ? mountedRowPlan.line : mountedLine;
        if (renderLine == null) {
            clear();
            return;
        }
        oneRowDocument.appliedLines.clear();
        oneRowDocument.appliedLines.add(renderLine);
        // LyricsFrameRenderer fails closed to a static frame unless the document carries a
        // trusted timing type. This adapter uses a reusable one-row projection, so preserve the
        // source document's timing trust instead of leaving the projection as "Unknown".
        LyricsRenderMode.copyTimingType(document, oneRowDocument);
        frameRenderer.applySynced(
                oneRowDocument,
                ACTIVE_ROW,
                rowHost,
                mountedLiveConfig,
                positionMs,
                0,
                deltaSeconds,
                false);
        updateOverflowScroll(renderLine, mountedLiveConfig, positionMs);
    }

    public void setInterlude(boolean note) {
        attribution.bind(null);
        LyricsRenderConfig config = LyricsRenderConfig.read(getContext(), null).forLiveCard();
        mountedOverflowMode = config.liveCardOverflowMode;
        LinearLayout nextHost = replaceRowHost(true, config.liveCardTransitionMode);
        TextView indicator = new TextView(getContext());
        indicator.setText(note ? "♪" : "• • •");
        indicator.setTextColor(Color.WHITE);
        indicator.setTextSize(note ? 28f : 22f);
        indicator.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        indicator.setAlpha(1f);
        nextHost.addView(indicator, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        animateIn(nextHost, config.liveCardTransitionMode);
        mountedSourceLine = null;
        mountedLine = null;
        mountedRowPlan = null;
        mountedLiveConfig = config;
        mountedOverflowViewports.clear();
        oneRowDocument.appliedLines.clear();
        invalidateForFrame();
    }

    /** Shows a subtle single-bar shimmer while a slow track fetch is in flight. */
    public void setLoadingShimmer() {
        attribution.bind(null);
        LyricsRenderConfig config = LyricsRenderConfig.read(getContext(), null).forLiveCard();
        mountedOverflowMode = config.liveCardOverflowMode;
        LinearLayout nextHost = replaceRowHost(true, config.liveCardTransitionMode);
        nextHost.addView(new LoadingShimmerBarView(getContext()),
                new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        animateIn(nextHost, config.liveCardTransitionMode);
        mountedSourceLine = null;
        mountedLine = null;
        mountedRowPlan = null;
        mountedLiveConfig = config;
        mountedOverflowViewports.clear();
        oneRowDocument.appliedLines.clear();
        invalidateForFrame();
    }

    public void clearAnimated() {
        if (attribution.getVisibility() == VISIBLE) {
            clear();
            return;
        }
        LyricsRenderConfig config = LyricsRenderConfig.read(getContext(), null).forLiveCard();
        LiveCardTransition mode = config.liveCardTransitionMode;
        if (mode == LiveCardTransition.NONE || !Motion.animationsEnabled()
                || rowHost == null || rowHost.getChildCount() == 0) {
            clear();
            return;
        }
        mountedOverflowMode = config.liveCardOverflowMode;
        replaceRowHost(true, mode);
        styleBatcher.clearPendingWrites();
        mountedSourceLine = null;
        mountedLine = null;
        mountedRowPlan = null;
        mountedLiveConfig = null;
        mountedOverflowViewports.clear();
        mountedConfigKey = "";
        oneRowDocument.appliedLines.clear();
        invalidateForFrame();
    }

    public void clear() {
        attribution.bind(null);
        exitingHosts.clearAll();
        rowHost.removeAllViews();
        stage.removeAllViews();
        styleBatcher.clearPendingWrites();
        rowHost = newRowHost(getContext());
        stage.addView(rowHost, rowHostLayoutParams(mountedOverflowMode));
        mountedSourceLine = null;
        mountedLine = null;
        mountedRowPlan = null;
        mountedLiveConfig = null;
        mountedOverflowViewports.clear();
        mountedConfigKey = "";
        oneRowDocument.appliedLines.clear();
        invalidateForFrame();
    }

    @Override
    protected void onDetachedFromWindow() {
        exitingHosts.clearAll();
        super.onDetachedFromWindow();
    }

    private void removeExitingHost(View host) {
        if (host == null) return;
        host.animate().setListener(null);
        host.animate().cancel();
        styleBatcher.invalidateRecursive(host);
        stage.removeView(host);
    }

    public boolean renderCreditOutro(LyricsDocument document, long positionMs) {
        boolean show = creditWindow.update(document, positionMs,
                attribution.getVisibility() == VISIBLE && isShown(), android.os.SystemClock.uptimeMillis());
        if (show) {
            if (attribution.getVisibility() != VISIBLE) clear();
            attribution.bindOutro(document);
        } else {
            attribution.bind(null);
        }
        return show;
    }

    private void mountLine(Activity activity, AppliedLine sourceLine, LyricsSurfaceRowPlanner.RowPlan rowPlan,
                           LyricsRenderConfig config,
                           LyricsRowViewFactory.RomanizedWordProvider romanizedWordProvider,
                           boolean animateMount) {
        if (rowPlan == null || rowPlan.line == null) return;
        mountedOverflowMode = config.liveCardOverflowMode;
        LinearLayout nextHost = replaceRowHost(animateMount, config.liveCardTransitionMode);
        clearLineState(rowPlan.line);
        LyricsTextFactory textFactory = new LyricsTextFactory(activity, SpotifyPlusConfig.from(activity));
        LyricsRowViewFactory factory = new LyricsRowViewFactory(activity, textFactory);
        View row = factory.build(rowPlan.line, rowPlan.options, romanizedWordProvider, null);
        installLineOverflowViewports(row, rowPlan.line, rowPlan.options.wrapLongLines);
        nextHost.addView(row, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        if (animateMount) animateIn(nextHost, config.liveCardTransitionMode);
        mountedSourceLine = sourceLine;
        mountedLine = rowPlan.line;
        mountedRowPlan = rowPlan;
        mountedLiveConfig = config;
        mountedOverflowViewports.clear();
        collectLineOverflowViewports(nextHost, mountedOverflowViewports);
    }

    private void mountSynthetic(AppliedLine line, boolean note) {
        Activity activity = getContext() instanceof Activity ? (Activity) getContext() : null;
        if (activity == null) {
            clear();
            return;
        }
        LyricsRenderConfig config = LyricsRenderConfig.read(getContext(), null);
        config = config == null ? LyricsRenderConfig.read(getContext(), null) : config;
        line.endMs = Math.max(line.startMs + 1, line.endMs);
        config = config.forLiveCard();
        mountedOverflowMode = config.liveCardOverflowMode;
        LinearLayout nextHost = replaceRowHost(false, config.liveCardTransitionMode);
        clearLineState(line);
        LyricsSurfaceRowPlanner.RowPlan rowPlan = LyricsSurfaceRowPlanner.plan(
                line, null, LyricsSurfaceRowPlanner.SurfacePolicy.liveCard(config));
        rowPlan.options.interludeNoteIcon = note;
        LyricsTextFactory textFactory = new LyricsTextFactory(activity, SpotifyPlusConfig.from(activity));
        LyricsRowViewFactory factory = new LyricsRowViewFactory(activity, textFactory);
        View row = factory.build(rowPlan.line, rowPlan.options, null);
        installLineOverflowViewports(row, rowPlan.line, rowPlan.options.wrapLongLines);
        nextHost.addView(row, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        mountedSourceLine = null;
        mountedLine = rowPlan.line;
        mountedRowPlan = rowPlan;
        mountedLiveConfig = config;
        mountedOverflowViewports.clear();
        collectLineOverflowViewports(nextHost, mountedOverflowViewports);
        oneRowDocument.appliedLines.clear();
        oneRowDocument.appliedLines.add(rowPlan.line);
        frameRenderer.applySynced(oneRowDocument, ACTIVE_ROW, rowHost, config, 0, 0, 1f / 60f, false);
        updateOverflowScroll(rowPlan.line, config, 0);
        animateIn(nextHost, config.liveCardTransitionMode);
    }

    private LinearLayout replaceRowHost(boolean animateExit, LiveCardTransition transitionMode) {
        LinearLayout oldHost = rowHost;
        LinearLayout nextHost = newRowHost(getContext());
        rowHost = nextHost;
        if (animateExit && transitionMode != LiveCardTransition.NONE && Motion.animationsEnabled()
                && isAttachedToWindow() && oldHost != null && oldHost.getChildCount() > 0
                && oldHost.getParent() == stage) {
            oldHost.animate().setListener(null);
            oldHost.animate().cancel();
            exitingHosts.track(oldHost);
            android.view.ViewPropertyAnimator animator = oldHost.animate()
                    .alpha(0f)
                    .setDuration(Motion.dur(130))
                    .setListener(new android.animation.AnimatorListenerAdapter() {
                        @Override public void onAnimationEnd(android.animation.Animator animation) {
                            exitingHosts.complete(oldHost);
                        }

                        @Override public void onAnimationCancel(android.animation.Animator animation) {
                            exitingHosts.complete(oldHost);
                        }
                    });
            if (transitionMode == LiveCardTransition.FADE_UP) animator.translationY(-dp(14));
            animator.start();
            stage.addView(nextHost, rowHostLayoutParams(mountedOverflowMode));
            return nextHost;
        }
        // A fast result can arrive while the prior line is still exiting behind an empty host.
        if (animateExit && transitionMode != LiveCardTransition.NONE && Motion.animationsEnabled()
                && isAttachedToWindow() && oldHost != null && oldHost.getChildCount() == 0) {
            stage.removeView(oldHost);
        } else {
            exitingHosts.clearAll();
            stage.removeAllViews();
        }
        if (oldHost != null) styleBatcher.invalidateRecursive(oldHost);
        stage.addView(nextHost, rowHostLayoutParams(mountedOverflowMode));
        return nextHost;
    }

    /** Tracks animated exiting hosts so cancel, end, and detach always remove each host once. */
    static final class ExitingHostTracker<T> {
        interface Cleanup<T> {
            void remove(T host);
        }

        private final List<T> active = new ArrayList<>();
        private final Cleanup<T> cleanup;

        ExitingHostTracker(Cleanup<T> cleanup) {
            this.cleanup = cleanup;
        }

        void track(T host) {
            if (host != null && !active.contains(host)) active.add(host);
        }

        void complete(T host) {
            if (host != null && active.remove(host)) cleanup.remove(host);
        }

        void clearAll() {
            if (active.isEmpty()) return;
            List<T> snapshot = new ArrayList<>(active);
            active.clear();
            for (T host : snapshot) cleanup.remove(host);
        }

        int size() {
            return active.size();
        }
    }

    private LinearLayout newRowHost(Context context) {
        LinearLayout host = new LinearLayout(context);
        host.setOrientation(VERTICAL);
        host.setGravity(Gravity.CENTER_VERTICAL);
        host.setClipToPadding(false);
        host.setClipChildren(false);
        return host;
    }

    private void animateIn(View host, LiveCardTransition transitionMode) {
        if (host == null) return;
        if (transitionMode == LiveCardTransition.NONE || !Motion.animationsEnabled()) {
            host.animate().cancel();
            host.setTranslationY(0f);
            host.setAlpha(1f);
            return;
        }
        host.animate().cancel();
        host.setTranslationY(transitionMode == LiveCardTransition.FADE_UP ? dp(14) : 0f);
        host.setAlpha(0f);
        host.animate().translationY(0f).alpha(1f).setDuration(Motion.dur(210)).start();
    }

    private void clearLineState(AppliedLine line) {
        if (line == null) return;
        LyricsLineViewState.clearMainView(line);
        LyricsLineViewState.setRowView(line, null);
        LyricsLineViewState.setRomanView(line, null);
        LyricsLineViewState.setTranslationView(line, null);
        if (line.words == null) return;
        for (SyllableSegment seg : line.words) {
            LyricsSyllableViewState.clear(seg);
        }
    }

    private FrameLayout.LayoutParams rowHostLayoutParams(LiveCardOverflow overflowMode) {
        return new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL);
    }

    private void updateOverflowScroll(AppliedLine line, LyricsRenderConfig config, long positionMs) {
        if (line == null || config == null || rowHost == null || stage == null) return;
        mountedOverflowMode = config.liveCardOverflowMode;
        boolean wrap = config.liveCardOverflowMode == LiveCardOverflow.WRAP;
        stage.setWrapMode(wrap);
        stage.setClipToPadding(!wrap);
        stage.setClipChildren(!wrap);
        ViewGroup.LayoutParams lp = rowHost.getLayoutParams();
        if (lp != null && lp.width != LayoutParams.MATCH_PARENT) {
            lp.width = LayoutParams.MATCH_PARENT;
            rowHost.setLayoutParams(lp);
        }
        rowHost.setTranslationX(0f);
        updateLineOverflowViewports(line, config, positionMs, rowHost.getAlpha() < 0.98f);
    }

    private float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    private void installLineOverflowViewports(View row, AppliedLine line, boolean wrapLongLines) {
        if (wrapLongLines || line == null || line.dotLine || !(row instanceof LinearLayout)) return;
        LinearLayout group = (LinearLayout) row;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child instanceof LineOverflowViewport) continue;
            ViewGroup.LayoutParams rawLp = child.getLayoutParams();
            LinearLayout.LayoutParams oldLp = rawLp instanceof LinearLayout.LayoutParams
                    ? (LinearLayout.LayoutParams) rawLp
                    : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            group.removeViewAt(i);
            boolean rtl = LyricsRowViewFactory.isRtlLine(line);
            LineOverflowViewport viewport = new LineOverflowViewport(getContext(), line.oppositeAligned, rtl);
            LinearLayout.LayoutParams viewportLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            viewportLp.topMargin = oldLp.topMargin;
            viewportLp.bottomMargin = oldLp.bottomMargin;
            viewportLp.leftMargin = oldLp.leftMargin;
            viewportLp.rightMargin = oldLp.rightMargin;
            FrameLayout.LayoutParams childLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    line.oppositeAligned ? Gravity.END : Gravity.START);
            viewport.addView(child, childLp);
            group.addView(viewport, i, viewportLp);
        }
    }

    private void updateLineOverflowViewports(AppliedLine line, LyricsRenderConfig config,
                                             long positionMs, boolean transitionActive) {
        if (mountedOverflowViewports.isEmpty()) return;
        boolean grouped = config != null && config.liveCardScrollScope == LiveCardScrollScope.GROUPED;
        float groupTarget = grouped ? groupedScrollTarget(mountedOverflowViewports, line, config, positionMs, transitionActive) : 0f;
        for (LineOverflowViewport viewport : mountedOverflowViewports) {
            viewport.update(line, config, positionMs, transitionActive, grouped, groupTarget);
        }
    }

    private void collectLineOverflowViewports(View view, List<LineOverflowViewport> out) {
        if (view == null || out == null) return;
        if (view instanceof LineOverflowViewport) out.add((LineOverflowViewport) view);
        if (!(view instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            collectLineOverflowViewports(group.getChildAt(i), out);
        }
    }

    private float groupedScrollTarget(List<LineOverflowViewport> viewports, AppliedLine line,
                                      LyricsRenderConfig config, long positionMs, boolean transitionActive) {
        if (!canScroll(line, config, transitionActive)) return 0f;
        float maxScroll = 0f;
        for (LineOverflowViewport viewport : viewports) {
            if (viewport != null) maxScroll = Math.max(maxScroll, viewport.maxScrollPx());
        }
        if (maxScroll <= 0f) return 0f;
        return LyricsOverflowGeometry.target(maxScroll,
                scrollProgressAfterTransition(line, config, positionMs),
                LyricsRowViewFactory.isRtlLine(line));
    }

    /** Package-visible for the F11 key-coverage test. */
    static String configKey(LyricsRenderConfig config) {
        if (config == null) return "";
        // F11: this key is the card's own definition of "what changed" and must cover
        // everything the mounted row plan bakes in. The custom size multiplier, bounce
        // scope, Apple motion, and blur controls were missing, so those changes never
        // rebuilt the mounted row until an unrelated change.
        return config.liveCardTextSizeMode.storedLabel()
                + "|" + config.liveCardTextSizeMultiplier
                + "|" + config.liveCardWeight.storedLabel()
                + "|" + config.lyricsFont.storedLabel()
                + "|" + config.liveCardSecondaryMode.storedLabel()
                + "|" + config.liveCardShowTransliteration
                + "|" + config.liveCardShowTranslation
                + "|" + config.liveCardMinimalAnimation
                + "|" + config.liveCardAnimationMode.storedLabel()
                + "|" + config.liveCardGlowMode.storedLabel()
                + "|" + config.liveCardLineSyncFillMode.storedLabel()
                + "|" + config.liveCardTransitionMode.storedLabel()
                + "|" + config.liveCardOverflowMode.storedLabel()
                + "|" + config.liveCardScrollScope.storedLabel()
                + "|" + config.adaptiveSectioningEnabled
                + "|" + config.spotlight
                + "|" + config.wordBounceEnabled
                + "|" + config.wordBounceScope.storedLabel()
                + "|" + config.wordBounceStyle.storedLabel()
                + "|" + config.appleStyle
                + "|" + config.appleLift
                + "|" + config.appleDimPassed
                + "|" + config.lineSyncFillMode.storedLabel()
                + "|" + config.glowBlurEnabled
                + "|" + config.lineBlurEnabled
                + "|" + config.lineBlurHeavy
                + "|" + config.blurQuality
                + "|" + config.interludeNoteIcon
                + "|" + config.translationBright;
    }

    private String rowConfigKey(LyricsRenderConfig config, LyricsSurfaceRowPlanner.RowPlan rowPlan) {
        return configKey(config)
                + "|" + rowPlan.options.showJapaneseFurigana
                + "|" + rowPlan.options.showJapaneseRomaji
                + "|" + rowPlan.options.attachTransliterationToWords
                + "|" + rowPlan.options.documentText
                + "|" + (rowPlan.line != null && rowPlan.line.oppositeAligned);
    }

    private void invalidateForFrame() {
        if (android.os.Build.VERSION.SDK_INT >= 16) postInvalidateOnAnimation();
        else invalidate();
    }

    private static final class OverflowViewport extends FrameLayout {
        private boolean wrapMode = true;

        OverflowViewport(Context context) {
            super(context);
        }

        void setWrapMode(boolean wrapMode) {
            if (this.wrapMode == wrapMode) return;
            this.wrapMode = wrapMode;
            requestLayout();
        }
    }

    private final class LineOverflowViewport extends FrameLayout {
        private final boolean oppositeAligned;
        private final boolean rtl;

        LineOverflowViewport(Context context, boolean oppositeAligned, boolean rtl) {
            super(context);
            this.oppositeAligned = oppositeAligned;
            this.rtl = rtl;
            setClipToPadding(true);
            setClipChildren(true);
        }

        void update(AppliedLine line, LyricsRenderConfig config, long positionMs, boolean transitionActive,
                    boolean grouped, float groupTarget) {
            View child = getChildCount() == 0 ? null : getChildAt(0);
            if (child == null) return;
            float maxScroll = maxScrollPx();
            if (!canScroll(line, config, transitionActive) || maxScroll <= 0f) {
                child.setTranslationX(0f);
                return;
            }
            float target = grouped
                    ? LyricsOverflowGeometry.clampTarget(groupTarget, maxScroll, rtl)
                    : LyricsOverflowGeometry.target(maxScroll,
                            scrollProgressAfterTransition(line, config, positionMs), rtl);
            child.setTranslationX(target);
        }

        float maxScrollPx() {
            View child = getChildCount() == 0 ? null : getChildAt(0);
            if (child == null) return 0f;
            int viewportWidth = getWidth() - getPaddingLeft() - getPaddingRight();
            int contentWidth = child.getMeasuredWidth();
            if (viewportWidth <= 0 || contentWidth <= 0 || contentWidth <= viewportWidth + dp(2)) return 0f;
            return Math.max(0f, contentWidth - viewportWidth + dp(8));
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            View child = getChildCount() == 0 ? null : getChildAt(0);
            if (child == null || child.getVisibility() == GONE) {
                super.onMeasure(widthMeasureSpec, heightMeasureSpec);
                return;
            }
            child.measure(
                    MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
                    getChildMeasureSpec(heightMeasureSpec, 0, child.getLayoutParams().height));
            int requestedWidth = MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED
                    ? child.getMeasuredWidth()
                    : MeasureSpec.getSize(widthMeasureSpec);
            setMeasuredDimension(resolveSize(requestedWidth, widthMeasureSpec),
                    resolveSize(child.getMeasuredHeight(), heightMeasureSpec));
        }

        @Override
        protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            View child = getChildCount() == 0 ? null : getChildAt(0);
            if (child == null || child.getVisibility() == GONE) return;
            int width = right - left;
            int childWidth = child.getMeasuredWidth();
            int childLeft = LyricsOverflowGeometry.childLeft(width, childWidth, oppositeAligned, rtl);
            child.layout(childLeft, 0, childLeft + childWidth, child.getMeasuredHeight());
        }
    }

    private long lineDurationMs(AppliedLine line) {
        return Math.max(1L, LyricTimeline.fillEndMs(line) - (line == null ? 0L : line.startMs));
    }

    private long transitionScrollReserveMs(LyricsRenderConfig config) {
        return config != null && config.liveCardTransitionMode == LiveCardTransition.NONE ? 0L : 210L;
    }

    private boolean canScroll(AppliedLine line, LyricsRenderConfig config, boolean transitionActive) {
        boolean scroll = config != null
                && config.liveCardOverflowMode == LiveCardOverflow.SCROLL_WITH_LYRIC;
        return scroll
                && line != null
                && !line.dotLine
                && !transitionActive
                && lineDurationMs(line) > transitionScrollReserveMs(config) + 220L;
    }

    private float scrollProgressAfterTransition(AppliedLine line, LyricsRenderConfig config, long positionMs) {
        long start = line == null ? 0L : line.startMs;
        long end = line == null ? start + 1L : Math.max(start + 1L, LyricTimeline.fillEndMs(line));
        long reserve = transitionScrollReserveMs(config);
        if (end - start <= reserve + 220L) return 0f;
        long scrollStart = start + reserve;
        return clamp((positionMs - scrollStart) / (float) Math.max(1L, end - scrollStart), 0f, 1f);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    /**
     * Owns frozen interaction state for {@link LiveLyricCardView} so freezing the card at
     * {@code View.VISIBLE / alpha=0} blocks touch, child-link ({@link SpicyOrgAttributionView}),
     * focus, and accessibility dispatch without consuming underlying native gestures or
     * triggering the host footer's LayoutTransition.
     */
    static final class FrozenInteractionGate {
        interface Host {
            void setClickable(boolean clickable);
            void setDescendantFocusability(int focusability);
            void setImportantForAccessibility(int mode);
            void cancelPendingInputEvents();
        }

        interface TouchDispatcher {
            boolean dispatch();
        }

        private final Host host;
        private boolean frozen;

        FrozenInteractionGate(Host host) {
            this.host = host;
        }

        boolean isFrozen() {
            return frozen;
        }

        void setFrozen(boolean nextFrozen) {
            if (frozen == nextFrozen) return;
            frozen = nextFrozen;
            host.setClickable(!nextFrozen);
            host.setDescendantFocusability(
                    nextFrozen ? FOCUS_BLOCK_DESCENDANTS : FOCUS_AFTER_DESCENDANTS);
            host.setImportantForAccessibility(nextFrozen
                    ? View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                    : View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
            if (nextFrozen) {
                host.cancelPendingInputEvents();
            }
        }

        boolean dispatchTouch(TouchDispatcher superDispatch) {
            if (frozen) return false;
            return superDispatch != null && superDispatch.dispatch();
        }
    }

    /** Single rounded shimmer bar matching LyricsSkeletonView for the compact live card. */
    static final class LoadingShimmerBarView extends View {
        private final android.graphics.Paint barPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint shimmerPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF rect = new android.graphics.RectF();
        private final android.graphics.Matrix matrix = new android.graphics.Matrix();
        private final float density;
        private android.graphics.LinearGradient shimmer;
        private android.animation.ValueAnimator animator;
        private float sweep;

        LoadingShimmerBarView(Context context) {
            super(context);
            density = context.getResources().getDisplayMetrics().density;
            barPaint.setColor(0x22FFFFFF);
        }

        @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int width = MeasureSpec.getSize(widthMeasureSpec);
            setMeasuredDimension(width, Math.round(28f * density));
        }

        @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            if (w <= 0) return;
            shimmer = new android.graphics.LinearGradient(0f, 0f, w, 0f,
                    new int[]{0x00FFFFFF, 0x33FFFFFF, 0x00FFFFFF},
                    new float[]{0f, 0.5f, 1f}, android.graphics.Shader.TileMode.CLAMP);
            shimmerPaint.setShader(shimmer);
        }

        @Override protected void onDraw(android.graphics.Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;
            float barH = 18f * density;
            float top = (h - barH) / 2f;
            float radius = barH / 2f;
            rect.set(0f, top, w * 0.62f, top + barH);
            canvas.drawRoundRect(rect, radius, radius, barPaint);
            if (shimmer != null && Motion.animationsEnabled()) {
                matrix.setTranslate((sweep * 2f - 1f) * w, 0f);
                shimmer.setLocalMatrix(matrix);
                canvas.drawRoundRect(rect, radius, radius, shimmerPaint);
            }
        }

        static boolean shouldAnimateShimmer(boolean attached, int windowVisibility,
                                            boolean shown, boolean animationsEnabled) {
            return attached && windowVisibility == VISIBLE && shown && animationsEnabled;
        }

        private void updateAnimationState() {
            boolean shouldRun = shouldAnimateShimmer(
                    isAttachedToWindow(), getWindowVisibility(), isShown(),
                    Motion.animationsEnabled());
            if (!shouldRun) {
                if (animator != null && animator.isStarted()) animator.cancel();
                return;
            }
            if (animator == null) {
                animator = android.animation.ValueAnimator.ofFloat(0f, 1f);
                animator.setDuration(1150L);
                animator.setInterpolator(new android.view.animation.LinearInterpolator());
                animator.setRepeatCount(android.animation.ValueAnimator.INFINITE);
                animator.addUpdateListener(a -> {
                    sweep = (float) a.getAnimatedValue();
                    invalidate();
                });
            }
            if (!animator.isStarted()) animator.start();
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            updateAnimationState();
        }

        @Override protected void onDetachedFromWindow() {
            if (animator != null) animator.cancel();
            super.onDetachedFromWindow();
        }

        @Override protected void onVisibilityChanged(View changedView, int visibility) {
            super.onVisibilityChanged(changedView, visibility);
            updateAnimationState();
        }

        @Override protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(visibility);
            updateAnimationState();
        }
    }
}
