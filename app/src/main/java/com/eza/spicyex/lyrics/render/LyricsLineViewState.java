package com.eza.spicyex.lyrics.render;

import com.eza.spicyex.lyrics.AppliedLine;
import com.eza.spicyex.lyrics.LyricUtils;
import com.eza.spicyex.lyrics.SyllableSegment;

import android.view.View;
import android.view.ViewGroup;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Clears renderer-owned view and spring references stored on applied lyric rows. */
public final class LyricsLineViewState {

    private LyricsLineViewState() {
    }

    public static void setContinuousSentenceFill(AppliedLine line, boolean enabled) {
        if (line != null) state(line).continuousSentenceFill = enabled;
    }

    public static boolean continuousSentenceFill(AppliedLine line) {
        return line != null && state(line).continuousSentenceFill;
    }

    public static void applySentenceGradient(AppliedLine line, float gradient, float glow,
                                             float brightness) {
        if (line == null) return;
        boolean softSweep = line.smoothSentenceGradient;
        if (state(line).mainView != null) {
            state(line).mainView.setSoftSweep(softSweep);
            state(line).mainView.setSequentialLineFill(true);
        }
        if (state(line).romanView != null) {
            state(line).romanView.setSoftSweep(softSweep);
            state(line).romanView.setSequentialLineFill(true);
        }
        applyLineLevelGradient(line, gradient, glow, brightness);
        if (line.words != null) for (SyllableSegment word : line.words) {
            LyricsSyllableViewState.applySentenceGradient(
                    word, gradient, glow, brightness, softSweep);
        }
    }

    public static void setBaseTextSp(AppliedLine line, int baseTextSp) {
        if (line != null) state(line).baseTextSp = baseTextSp;
    }

    public static int baseTextSp(AppliedLine line) {
        return line == null ? 0 : state(line).baseTextSp;
    }

    public static int effectiveBaseTextSp(AppliedLine line) {
        if (line == null) return 0;
        return state(line).baseTextSp > 0 ? state(line).baseTextSp : LyricVisuals.lyricTextSizeSp(line.text);
    }

    public static void clearMainView(AppliedLine line) {
        if (line != null) state(line).mainView = null;
    }

    public static void setRowView(AppliedLine line, View row) {
        if (line != null) {
            state(line).rowView = row;
            state(line).needsRender = true;
        }
    }

    public static View rowView(AppliedLine line) {
        return line == null ? null : state(line).rowView;
    }

    public static View attachedRowView(AppliedLine line, ViewGroup mountedRowsHost) {
        View row = rowView(line);
        return row != null && row.getParent() == mountedRowsHost ? row : null;
    }

    public static boolean isMounted(AppliedLine line, ViewGroup mountedRowsHost) {
        return attachedRowView(line, mountedRowsHost) != null;
    }

    public static void setMainView(AppliedLine line, SpicyAnimatedTextView view) {
        if (line == null) return;
        state(line).mainView = view;
        if (view == null) return;
        // Inactive line-level rows mount at 0.95 scale. TextView's default center pivot would
        // create a leading inset until the row becomes active and gets another render frame.
        view.setPivotX(line.oppositeAligned ? view.getWidth() : 0f);
        view.addOnLayoutChangeListener((v, left, top, right, bottom,
                                        oldLeft, oldTop, oldRight, oldBottom) ->
                updateMainScalePivot(line));
    }

    public static void setRomanView(AppliedLine line, SpicyAnimatedTextView view) {
        if (line != null) state(line).romanView = view;
    }

    public static void setTranslationView(AppliedLine line, SpicyAnimatedTextView view) {
        if (line != null) state(line).translationView = view;
    }

    public static void setTimedRomanRow(AppliedLine line, View view) {
        if (line != null) state(line).timedRomanRow = view;
    }

    public static View translationView(AppliedLine line) {
        return line == null ? null : state(line).translationView;
    }

    /** Reading and translation rows mounted under this line's main text, top to bottom. */
    public static List<View> secondaryViews(AppliedLine line) {
        List<View> views = new ArrayList<>(3);
        if (line == null) return views;
        AppliedLineRenderState st = state(line);
        if (st.timedRomanRow != null) views.add(st.timedRomanRow);
        if (st.romanView != null) views.add(st.romanView);
        if (st.translationView != null) views.add(st.translationView);
        return views;
    }

    public static void beginDotViews(AppliedLine line) {
        if (line != null) state(line).dotViews = new ArrayList<>();
    }

    public static void addDotView(AppliedLine line, SpicyAnimatedTextView view) {
        if (line != null && state(line).dotViews != null) state(line).dotViews.add(view);
    }

    public static boolean updateMeasuredHeight(AppliedLine line, int heightPx) {
        if (line == null || state(line).measuredHeightPx == heightPx) return false;
        state(line).measuredHeightPx = heightPx;
        return true;
    }

    public static int measuredHeightPx(AppliedLine line) {
        return line == null ? 0 : state(line).measuredHeightPx;
    }

    public static void invalidate(AppliedLine line, FrameStyleBatcher styleBatcher) {
        if (line == null || styleBatcher == null) return;
        styleBatcher.invalidateRecursive(state(line).rowView);
        styleBatcher.invalidateRecursive(state(line).mainView);
        styleBatcher.invalidateRecursive(state(line).romanView);
        styleBatcher.invalidateRecursive(state(line).translationView);
        if (state(line).dotViews == null) return;
        for (SpicyAnimatedTextView dot : state(line).dotViews) {
            styleBatcher.invalidateRecursive(dot);
        }
    }

    public static void styleMain(AppliedLine line, FrameStyleBatcher styleBatcher, int baseTextSp, int color) {
        if (line == null || styleBatcher == null || state(line).mainView == null) return;
        state(line).mainView.setTextColor(color);
        state(line).mainView.setTextSize(baseTextSp);
        styleBatcher.applyAlphaIfChanged(state(line).mainView, 1.0f);
        state(line).mainView.setShadowLayer(0, 0, 0, android.graphics.Color.TRANSPARENT);
    }

    /** Load-reveal fade factor for this row. Owned by the shell's entrance stepper and folded into
     *  the row's alpha here, so the reveal composes with the renderer's own opacity instead of two
     *  animators writing the same View property. */
    public static void setEntranceProgress(AppliedLine line, float progress) {
        setEntranceProgress(line, progress, 0f);
    }

    /** @param blurPx extra blur the reveal adds while the row is still arriving. */
    public static void setEntranceProgress(AppliedLine line, float progress, float blurPx) {
        if (line == null) return;
        float clamped = progress < 0f ? 0f : (progress > 1f ? 1f : progress);
        AppliedLineRenderState st = state(line);
        st.entranceBlurPx = clamped >= 1f ? 0f : Math.max(0f, blurPx);
        // Landing exactly on 1 always publishes, however small the last step was: that write is
        // what takes the row back out of the reveal for good.
        if (clamped >= 1f ? st.entranceProgress >= 1f
                : Math.abs(st.entranceProgress - clamped) < 0.0005f) return;
        st.entranceProgress = clamped;
        // The renderer skips rows it believes are settled; the reveal is the one motion it has no
        // spring for, so it has to be told the row still needs a frame.
        st.needsRender = true;
    }

    public static float entranceProgress(AppliedLine line) {
        return line == null ? 1f : state(line).entranceProgress;
    }

    public static void applyStaticFrame(AppliedLine line, FrameStyleBatcher styleBatcher) {
        if (line == null || styleBatcher == null || state(line).rowView == null) return;
        styleBatcher.applyAlphaIfChanged(state(line).rowView, state(line).entranceProgress);
        styleBatcher.queueBlurIfChanged(state(line).rowView, state(line).entranceBlurPx, 0.25f);
        if (state(line).mainView != null) {
            styleBatcher.applyScaleIfChanged(state(line).mainView, 1f, 1f);
            state(line).mainView.setBrightnessMultiplier(1f);
            state(line).mainView.setGradientPosition(100f, 0f);
        }
        if (state(line).romanView != null) {
            state(line).romanView.setBrightnessMultiplier(1f);
            state(line).romanView.setGradientPosition(100f, 0f);
        }
        if (state(line).translationView != null) state(line).translationView.setGradientPosition(100f, 0f);
        if (line.words != null) {
            for (SyllableSegment word : line.words) {
                LyricsSyllableViewState.applyStaticFrame(word, styleBatcher);
            }
        }
    }

    /** Blur at which a row has faded by the full {@link #BLUR_FADE}. */
    private static final float BLUR_FADE_FULL_PX = 9f;
    /** Opacity a fully blurred row gives up. */
    private static final float BLUR_FADE = 0.42f;

    public static void applyRowFrame(AppliedLine line, FrameStyleBatcher styleBatcher, float opacity, float blurPx) {
        applyRowFrame(line, styleBatcher, opacity, blurPx, false);
    }

    /** Effective row alpha applied by {@link #applyRowFrame} (pure, unit-tested). */
    static float effectiveRowAlpha(float opacity, float blurPx, boolean appleStyle,
                                   float entranceProgress) {
        if (!appleStyle) return opacity;
        float fade = 1f - BLUR_FADE * Math.min(1f, Math.max(0f, blurPx) / BLUR_FADE_FULL_PX);
        return opacity * fade * entranceProgress;
    }

    /** @param appleStyle animation style is "Apple Music": only then does a blurred row also dim. */
    public static void applyRowFrame(AppliedLine line, FrameStyleBatcher styleBatcher, float opacity,
                                     float blurPx, boolean appleStyle) {
        if (line == null || styleBatcher == null || state(line).rowView == null) return;
        float blur = Math.max(blurPx, state(line).entranceBlurPx);
        // Apple's out-of-focus lines don't just soften, they recede: dimming in step with the
        // blur lets the smeared glyphs dissolve into the background instead of sitting on top
        // of it as a bright haze. Other styles keep opacity untouched.
        styleBatcher.applyAlphaIfChanged(state(line).rowView,
                effectiveRowAlpha(opacity, blurPx, appleStyle, state(line).entranceProgress));
        styleBatcher.queueBlurIfChanged(state(line).rowView, blur, 0.25f);
    }

    public static void applyLineShadow(AppliedLine line, float intensity) {
        if (line == null) return;
        AppliedLineRenderState st = state(line);
        if (st.mainView != null) st.mainView.setLineShadow(intensity);
        if (st.romanView != null) st.romanView.setLineShadow(intensity);
        if (st.translationView != null) st.translationView.setLineShadow(intensity);
        if (st.timedRomanRow instanceof GlowFlexbox) {
            ((GlowFlexbox) st.timedRomanRow).setLineShadowIntensity(intensity);
        }
        if (st.dotViews != null) {
            for (SpicyAnimatedTextView dot : st.dotViews) {
                if (dot != null) dot.setLineShadow(intensity);
            }
        }
        View container = line.words != null && !line.words.isEmpty()
                ? LyricsSyllableViewState.parentView(line.words.get(0)) : null;
        if (container instanceof GlowFlexbox) ((GlowFlexbox) container).setLineShadowIntensity(intensity);
    }

    public static View mainViewOf(AppliedLine line) {
        return line == null ? null : state(line).mainView;
    }

    public static boolean hasMainView(AppliedLine line) {
        return line != null && state(line).mainView != null;
    }

    public static void applyMainScale(AppliedLine line, FrameStyleBatcher styleBatcher, float scale) {
        if (line == null || styleBatcher == null || state(line).mainView == null) return;
        styleBatcher.applyScaleIfChanged(state(line).mainView, scale, scale);
    }

    private static final int[] FIT_LOC = new int[2];
    private static final float[] FIT_EXTENT = new float[2];

    /**
     * Largest zoom at or below {@code scale} at which a line's text still keeps {@code marginPx}
     * from the screen edges. The zoom pivots on the line's start edge, so a long line grew past the
     * far edge (or sat pressed against it). Never below 1: the cap only trims the enlargement.
     */
    public static float fitScale(View view, boolean oppositeAligned, float scale, float marginPx) {
        if (view == null || scale <= 1f || view.getWidth() <= 0) return scale;
        View root = view.getRootView();
        int screenWidth = root == null ? 0 : root.getWidth();
        if (screenWidth <= 0) return scale;
        if (!fillTextExtent(view, FIT_EXTENT)) return scale;
        view.getLocationInWindow(FIT_LOC);
        // getLocationInWindow includes the current scale about the pivot; undo it to get the
        // unscaled left edge.
        float current = view.getScaleX();
        float pivot = view.getPivotX();
        float left = FIT_LOC[0] - pivot * (1f - current);
        return fitScaleForExtent(left, view.getWidth(), FIT_EXTENT[0], FIT_EXTENT[1],
                oppositeAligned, scale, screenWidth, marginPx);
    }

    static float fitScaleForExtent(float left, float viewWidth, float extentLeft, float extentRight,
                                   boolean oppositeAligned, float scale,
                                   float screenWidth, float marginPx) {
        if (scale <= 1f || viewWidth <= 0f || screenWidth <= 0f) return scale;
        float max;
        if (oppositeAligned) {
            float span = viewWidth - extentLeft;
            max = span <= 0f ? scale : (left + viewWidth - marginPx) / span;
        } else {
            max = extentRight <= 0f ? scale : (screenWidth - marginPx - left) / extentRight;
        }
        return Math.max(1f, Math.min(scale, max));
    }

    /** Writes [left, right] of the drawn text inside {@code view} into {@code out}. */
    private static boolean fillTextExtent(View view, float[] out) {
        if (view instanceof android.widget.TextView) {
            android.text.Layout layout = ((android.widget.TextView) view).getLayout();
            if (layout == null) return false;
            float l = Float.MAX_VALUE, r = 0f;
            for (int i = 0; i < layout.getLineCount(); i++) {
                l = Math.min(l, layout.getLineLeft(i));
                r = Math.max(r, layout.getLineRight(i));
            }
            float pad = ((android.widget.TextView) view).getTotalPaddingLeft();
            out[0] = l + pad;
            out[1] = r + pad;
            return true;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            float l = Float.MAX_VALUE, r = 0f;
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (child.getVisibility() != View.VISIBLE || child.getWidth() <= 0) continue;
                l = Math.min(l, child.getLeft());
                r = Math.max(r, child.getRight());
            }
            if (r <= 0f) return false;
            out[0] = l;
            out[1] = r;
            return true;
        }
        out[0] = 0f;
        out[1] = view.getWidth();
        return true;
    }

    /**
     * Pins the line's scale pivot to its start edge (vertical centre). A view scales about its
     * centre until a pivot is set, and a row settled on the fast frame path never got one: dimmed
     * lines (scale 0.95) then shrank toward the middle, sitting visibly indented from the edge,
     * and jumped back to it when they became active. Cheap when already right.
     */
    public static void ensureScalePivots(AppliedLine line) {
        if (line == null) return;
        updateMainScalePivot(line);
        if (state(line).mainView == null && line.words != null && !line.words.isEmpty()) {
            View container = LyricsSyllableViewState.parentView(line.words.get(0));
            if (container != null && container.getWidth() > 0 && container.getHeight() > 0) {
                float pivotX = line.oppositeAligned ? container.getWidth() : 0f;
                float pivotY = container.getHeight() * 0.5f;
                if (Math.abs(container.getPivotX() - pivotX) > 0.5f) container.setPivotX(pivotX);
                if (Math.abs(container.getPivotY() - pivotY) > 0.5f) container.setPivotY(pivotY);
            }
        }
    }

    public static void updateMainScalePivot(AppliedLine line) {
        if (line == null || state(line).mainView == null) return;
        int width = state(line).mainView.getWidth();
        int height = state(line).mainView.getHeight();
        if (width <= 0 || height <= 0) return;
        float pivotX = line.oppositeAligned ? width : 0f;
        float pivotY = height * 0.5f;
        if (Math.abs(state(line).mainView.getPivotX() - pivotX) > 0.5f) state(line).mainView.setPivotX(pivotX);
        if (Math.abs(state(line).mainView.getPivotY() - pivotY) > 0.5f) state(line).mainView.setPivotY(pivotY);
    }

    public static void applyLineLevelGradient(AppliedLine line, float gradient, float glow) {
        applyLineLevelGradient(line, gradient, glow, 1f);
    }

    public static void applyLineLevelGradient(AppliedLine line, float gradient, float glow, float brightness) {
        if (line == null) return;
        View row = state(line).rowView;
        boolean blockGradient = row != null && row.getHeight() > 0
                && state(line).mainView != null && state(line).mainView.usesVerticalGradient();
        if (state(line).mainView != null) {
            state(line).mainView.setBrightnessMultiplier(brightness);
            applyLineGradientView(state(line).mainView, row, blockGradient, gradient, glow);
        }
        if (state(line).romanView != null) {
            state(line).romanView.setBrightnessMultiplier(brightness);
            applyLineGradientView(state(line).romanView, row, blockGradient, gradient, glow);
        }
        if (state(line).translationView != null) {
            if (blockGradient) {
                applyLineGradientView(state(line).translationView, row, true, gradient, glow);
            } else {
                state(line).translationView.setGradientPosition(LyricAnimations.GRADIENT_SUNG, 0f);
            }
        }
    }

    private static void applyLineGradientView(SpicyAnimatedTextView view, View row,
                                              boolean blockGradient, float gradient, float glow) {
        if (view == null) return;
        if (blockGradient && row != null) {
            view.setContainerVerticalGradientPosition(gradient, glow, row.getHeight(), view.getTop());
        } else {
            view.setGradientPosition(gradient, glow);
        }
    }

    public static void applyLineSecondaryGradient(AppliedLine line, float gradient, float glow) {
        if (line == null) return;
        if (state(line).romanView != null && state(line).mainView == null) {
            state(line).romanView.setGradientPosition(gradient, glow);
        }
        if (state(line).translationView != null) {
            state(line).translationView.setGradientPosition(100f, 0f);
        }
    }

    static final SpringSpec SPEC_OPACITY = new SpringSpec(1.85f, 1.0f);
    static final SpringSpec SPEC_LINE_SCALE_APPLE = new SpringSpec(2.2f, 0.85f);
    static final SpringSpec SPEC_LINE_SCALE_DEFAULT = new SpringSpec(1.0f, 0.7f);
    static final SpringSpec SPEC_LINE_LIT = new SpringSpec(2.6f, 1.0f);
    static final SpringSpec SPEC_LINE_GLOW = new SpringSpec(1.2f, 1.0f);
    static final SpringSpec SPEC_LINE_SHADOW = new SpringSpec(0.5f, 1.0f);
    static final SpringSpec SPEC_LINE_BLUR = new SpringSpec(2.8f, 0.92f);
    static final SpringSpec SPEC_DOT_SCALE = new SpringSpec(0.72f, 0.74f);
    static final SpringSpec SPEC_DOT_OPACITY = new SpringSpec(0.9f, 0.82f);

    public static float stepOpacity(AppliedLine line, float target, float deltaSeconds) {
        if (line == null) return target;
        AppliedLineRenderState st = state(line);
        Spring spring = st.opacitySpring;
        if (spring == null) {
            FastSpring created = new FastSpring(target, SPEC_OPACITY);
            st.opacitySpring = created;
            return clamp(created.stepTo(target, frameDelta(deltaSeconds)), 0f, 1f);
        }
        if (spring instanceof FastSpring) {
            return clamp(((FastSpring) spring).stepTo(target, frameDelta(deltaSeconds)), 0f, 1f);
        }
        spring.setGoal(target);
        return clamp(spring.step(frameDelta(deltaSeconds)), 0f, 1f);
    }

    public static float stepLineScale(AppliedLine line, float targetScale, float deltaSeconds) {
        return stepLineScale(line, targetScale, deltaSeconds, false);
    }

    /**
     * @param appleStyle animation style is "Apple Music": the line's own scale spring is part of
     *  the Apple stack (2.2/0.85). Every other style keeps the pre-PR 1.0/0.7 spring, which is what
     *  the non-Apple Spotlight/bounce scale targets were tuned against.
     */
    public static float stepLineScale(AppliedLine line, float targetScale, float deltaSeconds,
                                      boolean appleStyle) {
        if (line == null) return targetScale;
        AppliedLineRenderState st = state(line);
        Spring spring = st.lineScaleSpring;
        if (spring == null) {
            FastSpring created = new FastSpring(targetScale,
                    appleStyle ? SPEC_LINE_SCALE_APPLE : SPEC_LINE_SCALE_DEFAULT);
            st.lineScaleSpring = created;
            return created.stepTo(targetScale, frameDelta(deltaSeconds));
        }
        if (spring instanceof FastSpring) {
            return ((FastSpring) spring).stepTo(targetScale, frameDelta(deltaSeconds));
        }
        spring.setGoal(targetScale);
        return spring.step(frameDelta(deltaSeconds));
    }

    /** Brightness a lit line reaches, as a multiplier of the unsung level. */
    private static final float UNSUNG_TO_SUNG_RATIO = 0.35f / 0.85f;

    /**
     * A line-synced row has no timing inside the line, so there is nothing to sweep: the whole
     * line lights when it starts. Stepped as a quick, critically damped fade rather than a switch,
     * and returned as the brightness multiplier to use with a fully sung gradient - at 0 that
     * reproduces the unsung colour exactly, at 1 the sung one.
     */
    public static float stepLineLit(AppliedLine line, boolean lit, float deltaSeconds) {
        if (line == null) return lit ? 1f : UNSUNG_TO_SUNG_RATIO;
        float target = lit ? 1f : 0f;
        AppliedLineRenderState st = state(line);
        Spring spring = st.lineLitSpring;
        if (spring == null) {
            FastSpring created = new FastSpring(target, SPEC_LINE_LIT);
            st.lineLitSpring = created;
            float value = clamp(created.stepTo(target, frameDelta(deltaSeconds)), 0f, 1f);
            return UNSUNG_TO_SUNG_RATIO + (1f - UNSUNG_TO_SUNG_RATIO) * value;
        }
        if (!lit) spring.snap(target);
        float stepped = spring instanceof FastSpring
                ? ((FastSpring) spring).stepTo(target, frameDelta(deltaSeconds))
                : stepGeneric(spring, target, frameDelta(deltaSeconds));
        float value = clamp(stepped, 0f, 1f);
        return UNSUNG_TO_SUNG_RATIO + (1f - UNSUNG_TO_SUNG_RATIO) * value;
    }

    public static float stepLineGlow(AppliedLine line, float targetGlow, float deltaSeconds) {
        if (line == null) return targetGlow;
        AppliedLineRenderState st = state(line);
        Spring spring = st.lineGlowSpring;
        if (spring == null) {
            FastSpring created = new FastSpring(targetGlow, SPEC_LINE_GLOW);
            st.lineGlowSpring = created;
            return clamp(created.stepTo(targetGlow, frameDelta(deltaSeconds)), 0f, 1f);
        }
        if (spring instanceof FastSpring) {
            return clamp(((FastSpring) spring).stepTo(targetGlow, frameDelta(deltaSeconds)), 0f, 1f);
        }
        spring.setGoal(targetGlow);
        return clamp(spring.step(frameDelta(deltaSeconds)), 0f, 1f);
    }

    public static float stepLineShadow(AppliedLine line, float targetIntensity, float deltaSeconds) {
        if (line == null) return targetIntensity;
        AppliedLineRenderState st = state(line);
        Spring spring = st.lineShadowSpring;
        if (spring == null) {
            FastSpring created = new FastSpring(0f, SPEC_LINE_SHADOW);
            st.lineShadowSpring = created;
            return clamp(created.stepTo(targetIntensity, frameDelta(deltaSeconds)), 0f, 1f);
        }
        if (spring instanceof FastSpring) {
            return clamp(((FastSpring) spring).stepTo(targetIntensity, frameDelta(deltaSeconds)), 0f, 1f);
        }
        spring.setGoal(targetIntensity);
        return clamp(spring.step(frameDelta(deltaSeconds)), 0f, 1f);
    }

    public static float stepLineBlur(AppliedLine line, float targetBlurPx, float deltaSeconds) {
        if (line == null) return targetBlurPx;
        AppliedLineRenderState st = state(line);
        Spring spring = st.lineBlurSpring;
        if (spring == null) {
            FastSpring created = new FastSpring(targetBlurPx, SPEC_LINE_BLUR);
            st.lineBlurSpring = created;
            return Math.max(0f, created.stepTo(targetBlurPx, frameDelta(deltaSeconds)));
        }
        if (spring instanceof FastSpring) {
            return Math.max(0f, ((FastSpring) spring).stepTo(targetBlurPx, frameDelta(deltaSeconds)));
        }
        spring.setGoal(targetBlurPx);
        return Math.max(0f, spring.step(frameDelta(deltaSeconds)));
    }

    private static float stepGeneric(Spring spring, float target, float dt) {
        spring.setGoal(target);
        return spring.step(dt);
    }

    public static boolean hasDotViews(AppliedLine line) {
        return line != null && state(line).dotViews != null && !state(line).dotViews.isEmpty();
    }

    public static List<SpicyAnimatedTextView> dotViews(AppliedLine line) {
        if (line == null || state(line).dotViews == null) return Collections.emptyList();
        return state(line).dotViews;
    }

    public static float stepDotMainScale(AppliedLine line, float targetScale, float deltaSeconds) {
        if (line == null) return targetScale;
        ensureDotSprings(line);
        state(line).dotMainScaleSpring.setGoal(targetScale);
        return state(line).dotMainScaleSpring.step(deltaSeconds);
    }

    public static float stepDotMainOpacity(AppliedLine line, float targetOpacity, float deltaSeconds) {
        if (line == null) return targetOpacity;
        ensureDotSprings(line);
        state(line).dotMainOpacitySpring.setGoal(targetOpacity);
        return state(line).dotMainOpacitySpring.step(deltaSeconds);
    }

    public static boolean needsFrame(AppliedLine line, int targetClass) {
        if (line == null) return false;
        AppliedLineRenderState state = state(line);
        if (state.needsRender || state.lastTargetClass != targetClass) return true;
        // Walking every syllable and letter spring of every mounted row each frame was a large
        // share of the frame loop. Once a row is fully settled only its opacity and blur springs
        // can move (the fast path steps just those), so check only them until the full path runs.
        if (state.settledExceptFade) {
            return !springAtRest(state.opacitySpring) || !springAtRest(state.lineBlurSpring);
        }
        boolean settled = isSettled(line);
        state.settledExceptFade = settled;
        return !settled;
    }

    /** Its views were reset to a base style: the next full frame path must redraw its state
     *  (sung fill, brightness, word motion), however settled its springs are. */
    public static void requestFrame(AppliedLine line) {
        if (line == null) return;
        AppliedLineRenderState state = state(line);
        state.needsRender = true;
        state.settledExceptFade = false;
    }

    /** The full frame path is about to move this row's springs again. */
    public static void invalidateSettled(AppliedLine line) {
        if (line != null) state(line).settledExceptFade = false;
    }

    public static void markFrameApplied(AppliedLine line, int targetClass) {
        if (line == null) return;
        state(line).needsRender = false;
        state(line).lastTargetClass = targetClass;
    }

    public static boolean isSettled(AppliedLine line) {
        if (line == null) return true;
        AppliedLineRenderState state = state(line);
        if (!springAtRest(state.opacitySpring) || !springAtRest(state.lineScaleSpring)
                || !springAtRest(state.lineGlowSpring) || !springAtRest(state.lineBlurSpring)
                || !springAtRest(state.dotMainScaleSpring)
                || !springAtRest(state.dotMainOpacitySpring)
                || !springAtRest(state.lineShadowSpring)) return false;
        if (line.words != null) {
            for (SyllableSegment segment : line.words) {
                if (!LyricsSyllableViewState.isSettled(segment)) return false;
            }
        }
        return true;
    }

    public static void clear(AppliedLine line, ViewGroup mountedRowsHost, Invalidation invalidation) {
        if (line == null) return;
        if (state(line).rowView != null && state(line).rowView.getParent() == mountedRowsHost) {
            mountedRowsHost.removeView(state(line).rowView);
        }
        if (invalidation != null) invalidation.invalidate(line);
        state(line).clearMounts();
        if (line.words == null) return;
        for (SyllableSegment seg : line.words) {
            if (seg == null) continue;
            LyricsSyllableViewState.clear(seg);
        }
    }

    public static boolean applySecondaryTextUpdate(
            AppliedLine line,
            ViewGroup mountedRowsHost,
            Invalidation invalidation,
            boolean romanChanged,
            String roman,
            boolean showRomanization,
            boolean translatedChanged,
            String translated,
            boolean showTranslation
    ) {
        if (line == null || state(line).rowView == null) return false;
        boolean wantsRoman = showRomanization && !LyricUtils.isBlank(roman);
        boolean hasRoman = state(line).romanView != null || state(line).timedRomanRow != null;
        boolean wantsTranslation = showTranslation && !LyricUtils.isBlank(translated);
        boolean hasTranslation = state(line).translationView != null;
        boolean needsRemount =
                (romanChanged && (wantsRoman != hasRoman))
                        || ((translatedChanged || romanChanged) && (wantsTranslation != hasTranslation));
        if (needsRemount) {
            clear(line, mountedRowsHost, invalidation);
            return true;
        }
        if (romanChanged && state(line).romanView != null) state(line).romanView.setText(roman);
        if ((translatedChanged || romanChanged) && state(line).translationView != null) {
            state(line).translationView.setText(translated);
        }
        return false;
    }

    private static AppliedLineRenderState state(AppliedLine line) {
        Object raw = line.renderState;
        if (raw instanceof AppliedLineRenderState) return (AppliedLineRenderState) raw;
        AppliedLineRenderState state = new AppliedLineRenderState();
        line.renderState = state;
        return state;
    }

    private static void ensureDotSprings(AppliedLine line) {
        AppliedLineRenderState st = state(line);
        if (st.dotMainScaleSpring != null && st.dotMainOpacitySpring != null) return;
        st.dotMainScaleSpring = new FastSpring(0f, SPEC_DOT_SCALE);
        st.dotMainOpacitySpring = new FastSpring(0f, SPEC_DOT_OPACITY);
    }

    /** Immutable closed-form step coefficients for one {@code (SpringSpec, dt)} pair. */
    static final class StepCoeffs {
        final float dt;
        final double c0;
        final double c1;
        final double c2;
        final double c3;
        final double q;

        StepCoeffs(float dt, double c0, double c1, double c2, double c3, double q) {
            this.dt = dt;
            this.c0 = c0;
            this.c1 = c1;
            this.c2 = c2;
            this.c3 = c3;
            this.q = q;
        }
    }

    /** Shared immutable spring physics parameters with lock-free last-dt coefficient caching. */
    static final class SpringSpec {
        private static final double EPS = 1e-5;
        final float frequency;
        final float dampingRatio;
        final double d;
        final double f;
        final double underC;
        final double twoFc;
        final double r1;
        final double r2;
        final int mode; // 0 = critical (d == 1), 1 = underdamped (d < 1), 2 = overdamped (d > 1)
        private volatile StepCoeffs lastCoeffs;

        SpringSpec(float frequency, float dampingRatio) {
            this.frequency = frequency;
            this.dampingRatio = dampingRatio;
            this.d = dampingRatio;
            this.f = frequency * (2d * Math.PI);
            if (d < 1d) {
                this.mode = 1;
                this.underC = Math.sqrt(1d - d * d);
                this.twoFc = 0d;
                this.r1 = 0d;
                this.r2 = 0d;
            } else if (d > 1d) {
                this.mode = 2;
                double c = Math.sqrt(d * d - 1d);
                this.underC = 0d;
                this.twoFc = 2d * f * c;
                this.r1 = -f * (d + c);
                this.r2 = -f * (d - c);
            } else {
                this.mode = 0;
                this.underC = 0d;
                this.twoFc = 0d;
                this.r1 = 0d;
                this.r2 = 0d;
            }
        }

        StepCoeffs coeffsFor(float dt) {
            StepCoeffs cached = lastCoeffs;
            if (cached != null && cached.dt == dt) return cached;
            StepCoeffs computed = compute(dt);
            lastCoeffs = computed;
            return computed;
        }

        private StepCoeffs compute(float dt) {
            if (mode == 0) {
                double qv = Math.exp(-f * dt);
                double w = dt * qv;
                return new StepCoeffs(dt, qv + w * f, w, qv - w * f, w * f * f, 1d);
            } else if (mode == 1) {
                double qv = Math.exp(-d * f * dt);
                double c = underC;
                double angle = dt * f * c;
                double i = Math.cos(angle);
                double j = Math.sin(angle);
                double z;
                if (c > EPS) {
                    z = j / c;
                } else {
                    double a = dt * f;
                    z = a + ((a * a) * (c * c) * (c * c) / 20d - c * c) * (a * a * a) / 6d;
                }
                double y;
                if (f * c > EPS) {
                    y = j / (f * c);
                } else {
                    double b = f * c;
                    y = dt + ((dt * dt) * (b * b) * (b * b) / 20d - b * b) * (dt * dt * dt) / 6d;
                }
                return new StepCoeffs(dt, i + z * d, y, i - z * d, z * f, qv);
            } else {
                return new StepCoeffs(dt, Math.exp(r1 * dt), Math.exp(r2 * dt), 0d, 0d, 0d);
            }
        }
    }

    /**
     * Exact closed-form spring matching {@link Spring} bit-for-bit while sharing precomputed
     * transcendental step coefficients across all springs with the same {@link SpringSpec}.
     */
    static final class FastSpring extends Spring {
        private final SpringSpec spec;
        private StepCoeffs coeffs;
        private float goal;
        private float pos;
        private float vel;

        FastSpring(float startPosition, float frequency, float dampingRatio) {
            this(startPosition, new SpringSpec(frequency, dampingRatio));
        }

        FastSpring(float startPosition, SpringSpec spec) {
            super(startPosition, spec.frequency, spec.dampingRatio);
            this.spec = spec;
            this.goal = startPosition;
            this.pos = startPosition;
            this.vel = 0f;
        }

        @Override public void setGoal(float goal) { this.goal = goal; }
        @Override public float position() { return pos; }
        @Override public float velocity() { return vel; }
        @Override public void setVelocity(float velocity) { this.vel = velocity; }
        @Override public void nudgePosition(float delta) { this.pos += delta; }
        @Override public void nudgeVelocity(float delta) { this.vel += delta; }
        @Override public void shift(float delta) { this.pos += delta; this.goal += delta; }
        @Override public void snap(float value) { this.goal = value; this.pos = value; this.vel = 0f; }

        @Override
        public boolean isAtRest(float positionEpsilon, float velocityEpsilon) {
            return Math.abs(pos - goal) <= Math.max(0f, positionEpsilon)
                    && Math.abs(vel) <= Math.max(0f, velocityEpsilon);
        }

        float stepTo(float target, float dt) {
            this.goal = target;
            return step(dt);
        }

        @Override
        public float step(float dt) {
            float g = goal;
            float p = pos;
            float v = vel;
            if (p == g && v == 0f) return p;
            StepCoeffs co = coeffs;
            if (co == null || co.dt != dt) {
                co = spec.coeffsFor(dt);
                coeffs = co;
            }
            double o = (double) p - (double) g;
            int mode = spec.mode;
            if (mode == 0) {
                pos = (float) (o * co.c0 + (double) v * co.c1 + (double) g);
                vel = (float) ((double) v * co.c2 - o * co.c3);
            } else if (mode == 1) {
                double q = co.q;
                pos = (float) ((o * co.c0 + (double) v * co.c1) * q + (double) g);
                vel = (float) (((double) v * co.c2 - o * co.c3) * q);
            } else {
                double co2 = ((double) v - o * spec.r1) / spec.twoFc;
                double co1 = co.c0 * (o - co2);
                pos = (float) (co1 + co2 * co.c1 + (double) g);
                vel = (float) (co1 * spec.r1 + co2 * co.c1 * spec.r2);
            }
            return pos;
        }
    }

    private static float frameDelta(float deltaSeconds) {
        return Math.max(0.001f, Math.min(0.08f, deltaSeconds));
    }

    private static boolean springAtRest(Spring spring) {
        return spring == null || spring.isAtRest(0.0025f, 0.0025f);
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    public interface Invalidation {
        void invalidate(AppliedLine line);
    }
}
