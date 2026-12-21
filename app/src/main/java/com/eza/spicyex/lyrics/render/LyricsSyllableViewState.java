package com.eza.spicyex.lyrics.render;

import com.eza.spicyex.lyrics.SyllableSegment;

import android.graphics.Color;
import android.view.View;
import android.view.ViewGroup;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Registers renderer-owned mounted views for one syllable/word segment. */
public final class LyricsSyllableViewState {

    private LyricsSyllableViewState() {
    }

    /**
     * F6: scopes the motion constants to one segment. Each renderer syncs the segments it is
     * about to step, every frame; a change resets only that segment's springs, so a surface
     * rendering with Apple lift never disturbs a surface rendering without it. Cheap no-op
     * when unchanged; covers first mount, unlike config-change-only sync.
     */
    public static void syncSegmentMotion(SyllableSegment segment, boolean enabled) {
        if (segment == null) return;
        SyllableRenderState existing = existingState(segment);
        if (existing == null) {
            if (!enabled) return;
            SyllableRenderState created = state(segment);
            created.appleMotion = true;
            return;
        }
        if (existing.appleMotion == enabled) return;
        existing.appleMotion = enabled;
        existing.scaleSpring = null;
        existing.ySpring = null;
        existing.glowSpring = null;
        existing.localScaleSpring = null;
        existing.localYSpring = null;
        for (AnimatedLetterState letter : existing.letters) {
            if (letter == null) continue;
            letter.appleMotion = enabled;
            letter.scaleSpring = null;
            letter.ySpring = null;
            letter.glowSpring = null;
        }
    }

    public static SpicyAnimatedTextView wordTextView(SyllableSegment segment) {
        return segment == null ? null : state(segment).textView;
    }

    public static SpicyAnimatedTextView romanizedTextView(SyllableSegment segment) {
        return segment == null || state(segment).romanizedTextViews.isEmpty()
                ? null : state(segment).romanizedTextViews.get(0);
    }

    public static void setWordView(SyllableSegment segment, View view) {
        if (segment != null) state(segment).view = view;
    }

    public static void configureWordMotion(SyllableSegment segment, View motionView,
                                           View containerView, boolean motionOwner) {
        if (segment == null) return;
        SyllableRenderState state = state(segment);
        state.motionView = motionView;
        state.followerMotionViews = Collections.emptyList();
        state.containerView = containerView;
        state.motionOwner = motionOwner;
        state.scaleSpring = null;
        state.ySpring = null;
        state.localScaleSpring = null;
        state.localYSpring = null;
        if (motionOwner && motionView != null) {
            // Pin the rest pivot at layout time with the same formula updateTextPivot resolves at
            // rest, so the mount state and animated state stay pixel-identical near row edges.
            motionView.removeOnLayoutChangeListener(REST_MOTION_PIVOT_LISTENER);
            motionView.addOnLayoutChangeListener(REST_MOTION_PIVOT_LISTENER);
        }
    }

    public static void setFollowerMotionViews(SyllableSegment segment, List<View> views) {
        if (segment == null) return;
        state(segment).followerMotionViews = new ArrayList<>(views);
        for (View view : views) {
            view.removeOnLayoutChangeListener(REST_MOTION_PIVOT_LISTENER);
            view.addOnLayoutChangeListener(REST_MOTION_PIVOT_LISTENER);
        }
    }

    private static final View.OnLayoutChangeListener REST_MOTION_PIVOT_LISTENER =
            (v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) ->
                    applyRestMotionPivot((View) v);

    /** Rest pivot for a word motion view: leading-edge clamp near the row edges, else the group
     * center — exactly what {@link #updateTextPivot} computes at rest — with the baseline as the
     * vertical pivot. */
    private static void applyRestMotionPivot(View motion) {
        if (motion == null || motion.getWidth() <= 0 || motion.getHeight() <= 0) return;
        int parentWidth = motion.getParent() instanceof View
                ? ((View) motion.getParent()).getWidth() : 0;
        float pivotX = horizontalMotionPivot(motion.getLeft(), motion.getRight(),
                motion.getWidth(), parentWidth, motion.getWidth() / 2f);
        if (Math.abs(motion.getPivotX() - pivotX) > 0.5f) {
            motion.setPivotX(pivotX);
        }
        if (Math.abs(motion.getPivotY() - motion.getHeight()) > 0.5f) {
            motion.setPivotY(motion.getHeight());
        }
    }

    public static void clear(SyllableSegment segment) {
        if (segment != null) state(segment).clear();
    }

    public static void clearRomanizedTextView(SyllableSegment segment) {
        if (segment != null) state(segment).romanizedTextViews.clear();
    }

    public static void setRomanizedTextView(SyllableSegment segment, SpicyAnimatedTextView view) {
        clearRomanizedTextView(segment);
        addRomanizedTextView(segment, view);
    }

    public static void addRomanizedTextView(SyllableSegment segment, SpicyAnimatedTextView view) {
        if (segment != null && view != null) state(segment).romanizedTextViews.add(view);
    }

    public static void clearLetters(SyllableSegment segment) {
        if (segment != null) state(segment).letters.clear();
    }

    public static void addLetter(SyllableSegment segment, AnimatedLetterState letter) {
        if (segment == null) return;
        if (letter != null) letter.appleMotion = state(segment).appleMotion;
        state(segment).letters.add(letter);
    }

    public static void clearTextView(SyllableSegment segment) {
        if (segment != null) state(segment).textView = null;
    }

    public static void setTextView(SyllableSegment segment, SpicyAnimatedTextView view) {
        if (segment != null) state(segment).textView = view;
    }

    public static void invalidate(SyllableSegment segment, FrameStyleBatcher styleBatcher) {
        if (segment == null || styleBatcher == null) return;
        styleBatcher.invalidateRecursive(state(segment).view);
        if (state(segment).motionOwner) styleBatcher.invalidateRecursive(motionView(segment));
        styleBatcher.invalidateRecursive(state(segment).textView);
        for (SpicyAnimatedTextView view : state(segment).romanizedTextViews)
            styleBatcher.invalidateRecursive(view);
        for (AnimatedLetterState letter : state(segment).letters) {
            if (letter != null) styleBatcher.invalidateRecursive(letter.view);
        }
    }

    public static void style(SyllableSegment segment, FrameStyleBatcher styleBatcher, int baseTextSp, int color) {
        if (segment == null || state(segment).view == null || styleBatcher == null) return;
        styleBatcher.applyAlphaIfChanged(state(segment).view, 1.0f);
        if (state(segment).motionOwner) {
            View motion = motionView(segment);
            styleBatcher.applyScaleIfChanged(motion, 1f, 1f);
            styleBatcher.applyTranslationYIfChanged(motion, 0f);
        }
        if (hasGroupedMotion(segment)) {
            recordGroupedScaleX(segment, state(segment).view, 1f);
            styleBatcher.applyScaleIfChanged(state(segment).view, 1f, 1f);
            styleBatcher.applyTranslationYIfChanged(state(segment).view, 0f);
            if (Math.abs(state(segment).view.getTranslationX()) > 0.05f) {
                state(segment).view.setTranslationX(0f);
            }
        }
        if (state(segment).textView != null) {
            state(segment).textView.setTextColor(color);
            state(segment).textView.setTextSize(baseTextSp);
            state(segment).textView.setBrightnessMultiplier(1f);
            state(segment).textView.setShadowLayer(0, 0, 0, Color.TRANSPARENT);
        }
        for (AnimatedLetterState letter : state(segment).letters) {
            if (letter == null || letter.view == null) continue;
            letter.view.setTextColor(color);
            letter.view.setTextSize(baseTextSp);
            styleBatcher.applyScaleIfChanged(letter.view, 1.0f, 1.0f);
            styleBatcher.applyTranslationYIfChanged(letter.view, 0f);
            styleBatcher.applyAlphaIfChanged(letter.view, 1.0f);
            letter.view.setBrightnessMultiplier(1f);
            letter.view.setShadowLayer(0, 0, 0, Color.TRANSPARENT);
            letter.view.setGradientPosition(LyricAnimations.GRADIENT_UNSUNG, 0f);
        }
    }

    public static View wordView(SyllableSegment segment) {
        return segment == null ? null : state(segment).view;
    }

    public static boolean isWordAttached(SyllableSegment segment) {
        SyllableRenderState st = existingState(segment);
        return st != null && st.view != null && st.view.isAttachedToWindow();
    }

    public static boolean isMotionAttached(SyllableSegment segment) {
        SyllableRenderState st = existingState(segment);
        if (st == null || !st.motionOwner) return false;
        View motion = st.motionView != null ? st.motionView : st.view;
        return motion != null && motion.isAttachedToWindow();
    }

    static LyricEmphasis.Params cachedLetterEmphasis(SyllableSegment segment, boolean lastWord) {
        if (segment == null) return null;
        SyllableRenderState st = state(segment);
        if (st.emphasisCached
                && st.emphasisStartMs == segment.startMs
                && st.emphasisEndMs == segment.endMs
                && st.emphasisLastWord == lastWord
                && st.emphasisText == segment.text) {
            return st.cachedEmphasis;
        }
        LyricEmphasis.Params params = LyricEmphasis.forWord(
                segment.text, segment.startMs, segment.endMs, lastWord);
        st.emphasisCached = true;
        st.emphasisText = segment.text;
        st.emphasisStartMs = segment.startMs;
        st.emphasisEndMs = segment.endMs;
        st.emphasisLastWord = lastWord;
        st.cachedEmphasis = params;
        return params;
    }

    private static final LyricsLineViewState.SpringSpec SPEC_WORD_SCALE_APPLE =
            new LyricsLineViewState.SpringSpec(0.88f, 0.64f);
    private static final LyricsLineViewState.SpringSpec SPEC_WORD_DEFAULT =
            new LyricsLineViewState.SpringSpec(3.5f, 0.65f);
    private static final LyricsLineViewState.SpringSpec SPEC_WORD_Y_APPLE =
            new LyricsLineViewState.SpringSpec(1.3f, 0.7f);
    private static final LyricsLineViewState.SpringSpec SPEC_WORD_GLOW_APPLE =
            new LyricsLineViewState.SpringSpec(2.4f, 0.65f);
    private static final LyricsLineViewState.SpringSpec SPEC_WORD_GLOW_DEFAULT =
            new LyricsLineViewState.SpringSpec(1.18f, 0.56f);
    private static final LyricsLineViewState.SpringSpec SPEC_LOCAL_SCALE_APPLE =
            new LyricsLineViewState.SpringSpec(1.15f, 0.8f);
    private static final LyricsLineViewState.SpringSpec SPEC_LETTER_SCALE_APPLE =
            new LyricsLineViewState.SpringSpec(0.6f, 0.7f);
    private static final LyricsLineViewState.SpringSpec SPEC_LETTER_GLOW_DEFAULT =
            new LyricsLineViewState.SpringSpec(1.0f, 0.5f);

    public static float stepWordScale(SyllableSegment segment, float targetScale, float deltaSeconds) {
        return stepWordScale(segment, targetScale, deltaSeconds, false);
    }

    public static float stepWordScale(SyllableSegment segment, float targetScale, float deltaSeconds,
                                      boolean direct) {
        if (segment == null) return targetScale;
        if (direct) return targetScale;
        SyllableRenderState st = state(segment);
        Spring spring = st.scaleSpring;
        if (spring == null) {
            LyricsLineViewState.FastSpring created = new LyricsLineViewState.FastSpring(targetScale,
                    st.appleMotion ? SPEC_WORD_SCALE_APPLE : SPEC_WORD_DEFAULT);
            st.scaleSpring = created;
            return created.stepTo(targetScale, frameDelta(deltaSeconds));
        }
        if (spring instanceof LyricsLineViewState.FastSpring) {
            return ((LyricsLineViewState.FastSpring) spring).stepTo(targetScale, frameDelta(deltaSeconds));
        }
        spring.setGoal(targetScale);
        return spring.step(frameDelta(deltaSeconds));
    }

    public static float directWordScale(float targetScale) {
        return targetScale;
    }

    public static float directWordY(float targetY) {
        return targetY;
    }

    public static float stepWordY(SyllableSegment segment, float targetY, float deltaSeconds) {
        return stepWordY(segment, targetY, deltaSeconds, false);
    }

    public static float stepWordY(SyllableSegment segment, float targetY, float deltaSeconds,
                                  boolean direct) {
        if (segment == null) return targetY;
        if (direct) return targetY;
        SyllableRenderState st = state(segment);
        Spring spring = st.ySpring;
        if (spring == null) {
            LyricsLineViewState.FastSpring created = new LyricsLineViewState.FastSpring(targetY,
                    st.appleMotion ? SPEC_WORD_Y_APPLE : SPEC_WORD_DEFAULT);
            st.ySpring = created;
            return created.stepTo(targetY, frameDelta(deltaSeconds));
        }
        if (spring instanceof LyricsLineViewState.FastSpring) {
            return ((LyricsLineViewState.FastSpring) spring).stepTo(targetY, frameDelta(deltaSeconds));
        }
        spring.setGoal(targetY);
        return spring.step(frameDelta(deltaSeconds));
    }

    public static float stepWordGlow(SyllableSegment segment, float targetGlow, float deltaSeconds) {
        if (segment == null) return targetGlow;
        SyllableRenderState st = state(segment);
        Spring spring = st.glowSpring;
        if (spring == null) {
            LyricsLineViewState.FastSpring created = new LyricsLineViewState.FastSpring(0f,
                    st.appleMotion ? SPEC_WORD_GLOW_APPLE : SPEC_WORD_GLOW_DEFAULT);
            st.glowSpring = created;
            return created.stepTo(targetGlow, frameDelta(deltaSeconds));
        }
        if (spring instanceof LyricsLineViewState.FastSpring) {
            return ((LyricsLineViewState.FastSpring) spring).stepTo(targetGlow, frameDelta(deltaSeconds));
        }
        spring.setGoal(targetGlow);
        return spring.step(frameDelta(deltaSeconds));
    }

    public static float stepLocalWordScale(SyllableSegment segment, float targetScale,
                                           float deltaSeconds) {
        return stepLocalWordScale(segment, targetScale, deltaSeconds, false);
    }

    public static float stepLocalWordScale(SyllableSegment segment, float targetScale,
                                           float deltaSeconds, boolean direct) {
        if (segment == null) return targetScale;
        if (direct) return targetScale;
        SyllableRenderState st = state(segment);
        Spring spring = st.localScaleSpring;
        if (spring == null) {
            LyricsLineViewState.FastSpring created = new LyricsLineViewState.FastSpring(targetScale,
                    st.appleMotion ? SPEC_LOCAL_SCALE_APPLE : SPEC_WORD_DEFAULT);
            st.localScaleSpring = created;
            return created.stepTo(targetScale, frameDelta(deltaSeconds));
        }
        if (spring instanceof LyricsLineViewState.FastSpring) {
            return ((LyricsLineViewState.FastSpring) spring).stepTo(targetScale, frameDelta(deltaSeconds));
        }
        spring.setGoal(targetScale);
        return spring.step(frameDelta(deltaSeconds));
    }

    public static float stepLocalWordY(SyllableSegment segment, float targetY, float deltaSeconds) {
        return stepLocalWordY(segment, targetY, deltaSeconds, false);
    }

    public static float stepLocalWordY(SyllableSegment segment, float targetY, float deltaSeconds,
                                       boolean direct) {
        if (segment == null) return targetY;
        if (direct) return targetY;
        SyllableRenderState st = state(segment);
        Spring spring = st.localYSpring;
        if (spring == null) {
            LyricsLineViewState.FastSpring created = new LyricsLineViewState.FastSpring(targetY,
                    st.appleMotion ? SPEC_WORD_Y_APPLE : SPEC_WORD_DEFAULT);
            st.localYSpring = created;
            return created.stepTo(targetY, frameDelta(deltaSeconds));
        }
        if (spring instanceof LyricsLineViewState.FastSpring) {
            return ((LyricsLineViewState.FastSpring) spring).stepTo(targetY, frameDelta(deltaSeconds));
        }
        spring.setGoal(targetY);
        return spring.step(frameDelta(deltaSeconds));
    }

    public static void updateTextPivot(SyllableSegment segment, SyllableSegment focusSegment) {
        updateTextPivot(segment, focusSegment, 0.5f);
    }

    /**
     * Places the transform origin at the currently sung position inside the active word. This
     * keeps Apple's lift anchored to the karaoke edge instead of scaling the whole word around
     * its centre (which looks like a generic pop and makes the progress feel disconnected).
     */
    public static void updateTextPivot(SyllableSegment segment, SyllableSegment focusSegment,
                                       float focusProgress) {
        View motion = motionView(segment);
        if (segment == null || !state(segment).motionOwner || motion == null
                || motion.getHeight() <= 0) return;
        View focus = focusSegment == null ? null : state(focusSegment).view;
        float requestedPivot = motion.getWidth() / 2f;
        if (focus != null && focus != motion && focus.getWidth() > 0) {
            requestedPivot = offsetWithin(focus, motion)
                    + focus.getWidth() * Math.max(0f, Math.min(1f, focusProgress));
        } else if (focus == motion && motion.getWidth() > 0) {
            requestedPivot = motion.getWidth() * Math.max(0f, Math.min(1f, focusProgress));
        }
        float pivotX = horizontalMotionPivot(motion.getLeft(), motion.getRight(),
                motion.getWidth(), motion.getParent() instanceof View
                        ? ((View) motion.getParent()).getWidth() : 0, requestedPivot);
        float pivotY = motion.getHeight();
        if (Math.abs(motion.getPivotX() - pivotX) > 0.5f) {
            motion.setPivotX(pivotX);
        }
        if (Math.abs(motion.getPivotY() - pivotY) > 0.5f) {
            motion.setPivotY(pivotY);
        }
    }

    static float horizontalMotionPivot(int left, int right, int width, int parentWidth) {
        return horizontalMotionPivot(left, right, width, parentWidth, width / 2f);
    }

    static float horizontalMotionPivot(int left, int right, int width, int parentWidth,
                                       float requestedPivot) {
        if (width <= 0) return 0f;
        float expansion = width * ((1.025f - 1f) * 0.5f);
        if (left < expansion) return 0f;
        if (parentWidth > 0 && parentWidth - right < expansion) return width;
        return Math.max(0f, Math.min(width, requestedPivot));
    }

    public static void applyWordFrame(SyllableSegment segment, LyricsAnimationApplier.StyleSink sink,
                                      float scale, float y, float basePx) {
        View motion = motionView(segment);
        if (segment == null || !state(segment).motionOwner || motion == null || sink == null) return;
        sink.applyScale(motion, scale, scale);
        sink.applyTranslationY(motion, basePx * y);
        sink.applyAlpha(motion, 1.0f);
        for (View follower : state(segment).followerMotionViews) {
            sink.applyScale(follower, scale, scale);
            sink.applyTranslationY(follower, basePx * y);
        }
    }

    public static void applyLocalWordFrame(SyllableSegment segment,
                                           LyricsAnimationApplier.StyleSink sink,
                                           float scaleX, float scaleY, float y, float basePx) {
        if (segment == null || sink == null || !hasGroupedMotion(segment)) return;
        View word = state(segment).view;
        if (word == null) return;
        if (word.getHeight() > 0 && Math.abs(word.getPivotY() - word.getHeight()) > 0.5f) {
            word.setPivotY(word.getHeight());
        }
        recordGroupedScaleX(segment, word, scaleX);
        sink.applyScale(word, scaleX, scaleY);
        sink.applyTranslationY(word, basePx * y);
        sink.applyAlpha(word, 1f);
    }

    public static void snapLocalWordScale(SyllableSegment segment, float scale) {
        if (segment == null) return;
        SyllableRenderState state = state(segment);
        if (state.localScaleSpring != null) state.localScaleSpring.snap(scale);
    }

    public static void resetLocalWordMotion(SyllableSegment segment,
                                            LyricsAnimationApplier.StyleSink sink) {
        if (segment == null || sink == null || !hasGroupedMotion(segment)) return;
        snapLocalWordSprings(segment, 1f, 0f);
        View word = state(segment).view;
        if (word == null) return;
        recordGroupedScaleX(segment, word, 1f);
        sink.applyScale(word, 1f, 1f);
        sink.applyTranslationY(word, 0f);
        sink.applyAlpha(word, 1f);
    }

    /** Aligns translationX across siblings in a split-word container after recording child scales. */
    public static void alignGroupedSeams(SyllableSegment segment) {
        if (segment == null || !state(segment).motionOwner) return;
        View motion = motionView(segment);
        if (motion instanceof TimedWordMotionLayout) {
            ((TimedWordMotionLayout) motion).alignScaledSeams();
        }
    }

    private static void recordGroupedScaleX(SyllableSegment segment, View word, float scaleX) {
        View motion = motionView(segment);
        if (motion instanceof TimedWordMotionLayout) {
            ((TimedWordMotionLayout) motion).recordChildScaleX(word, scaleX);
        }
    }

    public static void applyNeutralWordMotion(SyllableSegment segment,
                                              LyricsAnimationApplier.StyleSink sink) {
        if (segment == null || sink == null) return;
        snapWordMotionSprings(segment, 1f, 0f);
        snapLocalWordSprings(segment, 1f, 0f);
        if (state(segment).motionOwner) {
            View motion = motionView(segment);
            if (motion != null) {
                sink.applyScale(motion, 1f, 1f);
                sink.applyTranslationY(motion, 0f);
                sink.applyAlpha(motion, 1f);
            }
            for (View follower : state(segment).followerMotionViews) {
                sink.applyScale(follower, 1f, 1f);
                sink.applyTranslationY(follower, 0f);
            }
        }
        if (hasGroupedMotion(segment) && state(segment).view != null) {
            recordGroupedScaleX(segment, state(segment).view, 1f);
            sink.applyScale(state(segment).view, 1f, 1f);
            sink.applyTranslationY(state(segment).view, 0f);
            sink.applyAlpha(state(segment).view, 1f);
            if (Math.abs(state(segment).view.getTranslationX()) > 0.05f) {
                state(segment).view.setTranslationX(0f);
            }
        }
    }

    public static void applyWordGradient(SyllableSegment segment, float gradient, float glow) {
        applyWordGradient(segment, gradient, glow, 1f);
    }

    public static void applyWordGradient(SyllableSegment segment, float gradient, float glow, float brightness) {
        if (segment == null) return;
        applyTextGradient(state(segment).textView, gradient, glow, brightness);
        List<SpicyAnimatedTextView> reading = state(segment).romanizedTextViews;
        if (reading.size() == 1) {
            applyTextGradient(reading.get(0), gradient, glow, brightness);
        } else {
            // Keep one continuous sweep across the original timed span, even after it wraps.
            int width = 0;
            for (SpicyAnimatedTextView view : reading) width += readingOuterWidth(view);
            int offset = 0;
            for (SpicyAnimatedTextView view : reading) {
                view.setBrightnessMultiplier(brightness);
                view.setContainerGradientPosition(gradient, glow, width, offset);
                offset += readingOuterWidth(view);
            }
        }
    }

    /** Lights a whole word at once, for a line-synced row: fully sung gradient at the given
     *  brightness on the word and on every letter. */
    public static void applyLitFrame(SyllableSegment segment, float brightness) {
        if (segment == null) return;
        applyWordGradient(segment, LyricAnimations.GRADIENT_SUNG, 0f, brightness);
        for (AnimatedLetterState letter : state(segment).letters) {
            if (letter == null || letter.view == null) continue;
            letter.view.setBrightnessMultiplier(brightness);
            letter.view.setGradientPosition(LyricAnimations.GRADIENT_SUNG, 0f);
        }
    }

    /** Reset every visual child of a word for an unsynced/static lyric row. */
    public static void applyStaticFrame(SyllableSegment segment, FrameStyleBatcher styleBatcher) {
        if (segment == null || styleBatcher == null) return;
        snapWordSprings(segment, 1f, 0f, 0f);
        snapLocalWordSprings(segment, 1f, 0f);
        View word = state(segment).view;
        if (word != null) {
            recordGroupedScaleX(segment, word, 1f);
            styleBatcher.applyAlphaIfChanged(word, 1f);
            styleBatcher.applyScaleIfChanged(word, 1f, 1f);
            styleBatcher.applyTranslationYIfChanged(word, 0f);
            if (Math.abs(word.getTranslationX()) > 0.05f) word.setTranslationX(0f);
        }
        if (state(segment).motionOwner) {
            View motion = motionView(segment);
            styleBatcher.applyScaleIfChanged(motion, 1f, 1f);
            styleBatcher.applyTranslationYIfChanged(motion, 0f);
        }
        applyWordGradient(segment, LyricAnimations.GRADIENT_SUNG, 0f, 1f);
        for (AnimatedLetterState letter : state(segment).letters) {
            if (letter == null || letter.view == null) continue;
            snapLetterSprings(letter, 1f, 0f, 0f);
            styleBatcher.applyAlphaIfChanged(letter.view, 1f);
            styleBatcher.applyScaleIfChanged(letter.view, 1f, 1f);
            styleBatcher.applyTranslationYIfChanged(letter.view, 0f);
            letter.view.setBrightnessMultiplier(1f);
            letter.view.setShadowLayer(0, 0, 0, Color.TRANSPARENT);
            letter.view.setGradientPosition(LyricAnimations.GRADIENT_SUNG, 0f);
        }
    }

    public static int letterCount(SyllableSegment segment) {
        SyllableRenderState st = existingState(segment);
        return st == null || st.letters == null ? 0 : st.letters.size();
    }

    public static AnimatedLetterState letterAt(SyllableSegment segment, int index) {
        SyllableRenderState st = existingState(segment);
        if (st == null || st.letters == null || index < 0 || index >= st.letters.size()) return null;
        return st.letters.get(index);
    }

    public static void applyLetterFrame(AnimatedLetterState letter, LyricsAnimationApplier.StyleSink sink,
                                        float scale, float y, float basePx, float gradient, float glow) {
        applyLetterFrame(letter, sink, scale, y, basePx, gradient, glow, 1f);
    }

    public static void applyLetterFrame(AnimatedLetterState letter, LyricsAnimationApplier.StyleSink sink,
                                        float scale, float y, float basePx, float gradient, float glow,
                                        float brightness) {
        if (letter == null || letter.view == null || sink == null) return;
        sink.applyScale(letter.view, scale, scale);
        sink.applyTranslationY(letter.view, basePx * y);
        sink.applyAlpha(letter.view, 1.0f);
        letter.view.setBrightnessMultiplier(brightness);
        letter.view.setShadowLayer(0, 0, 0, Color.TRANSPARENT);
        letter.view.setGradientPosition(gradient, glow);
    }

    public static float stepLetterScale(AnimatedLetterState letter, float targetScale, float deltaSeconds) {
        return stepLetterScale(letter, targetScale, deltaSeconds, false);
    }

    public static float stepLetterScale(AnimatedLetterState letter, float targetScale, float deltaSeconds,
                                        boolean direct) {
        if (letter == null) return targetScale;
        if (direct) return targetScale;
        ensureLetterScaleSpring(letter, targetScale);
        letter.scaleSpring.setGoal(targetScale);
        return letter.scaleSpring.step(frameDelta(deltaSeconds));
    }

    public static float directLetterScale(float targetScale) {
        return targetScale;
    }

    public static float directLetterY(float targetY) {
        return targetY;
    }

    public static float stepLetterY(AnimatedLetterState letter, float targetY, float deltaSeconds) {
        return stepLetterY(letter, targetY, deltaSeconds, false);
    }

    public static float stepLetterY(AnimatedLetterState letter, float targetY, float deltaSeconds,
                                    boolean direct) {
        if (letter == null) return targetY;
        if (direct) return targetY;
        ensureLetterYSpring(letter, targetY);
        letter.ySpring.setGoal(targetY);
        return letter.ySpring.step(frameDelta(deltaSeconds));
    }

    public static float stepLetterGlow(AnimatedLetterState letter, float targetGlow, float deltaSeconds) {
        if (letter == null) return targetGlow;
        ensureLetterGlowSpring(letter);
        letter.glowSpring.setGoal(targetGlow);
        return letter.glowSpring.step(frameDelta(deltaSeconds));
    }

    public static void resetAnimatedWord(SyllableSegment segment,
                                         LyricsAnimationApplier.StyleSink sink,
                                         boolean motionEnabled,
                                         boolean liftMotion,
                                         boolean individualWordMotion) {
        if (segment == null || sink == null) return;
        SyllableRenderState st = existingState(segment);
        if (st == null) return;
        View motion = st.motionView == null ? st.view : st.motionView;
        boolean grouped = st.view != null && st.motionView != null && st.motionView != st.view;
        int lettersCount = st.letters.size();
        float inactiveScale = LyricsAnimationApplier.inactiveWordScale(motionEnabled, liftMotion);
        boolean letterUnits = LyricsAnimationApplier.usesLetterUnitMotion(
                individualWordMotion, grouped, lettersCount);
        boolean localGrouped = grouped && individualWordMotion;
        float wrapperScale = motionEnabled && !localGrouped && !letterUnits ? inactiveScale : 1f;
        float localScale = motionEnabled && localGrouped ? inactiveScale : 1f;
        float letterScale = motionEnabled && letterUnits ? inactiveScale : 1f;
        snapWordSprings(segment, wrapperScale, 0f, 0f);
        snapLocalWordSprings(segment, localScale, 0f);
        if (st.motionOwner && motion != null) {
            sink.applyScale(motion, wrapperScale, wrapperScale);
            sink.applyTranslationY(motion, 0f);
            sink.applyAlpha(motion, 1.0f);
        }
        if (grouped && st.view != null) {
            recordGroupedScaleX(segment, st.view, localScale);
            sink.applyScale(st.view, localScale, localScale);
            sink.applyTranslationY(st.view, 0f);
            sink.applyAlpha(st.view, 1f);
        }
        applyWordGradient(segment, LyricAnimations.GRADIENT_UNSUNG, 0f);
        for (AnimatedLetterState letter : st.letters) {
            if (letter == null || letter.view == null) continue;
            snapLetterSprings(letter, letterScale, 0f, 0f);
            sink.applyScale(letter.view, letterScale, letterScale);
            sink.applyTranslationY(letter.view, 0f);
            if (letter.view.getTranslationX() != 0f) letter.view.setTranslationX(0f);
            sink.applyAlpha(letter.view, 1.0f);
            letter.view.setBrightnessMultiplier(1f);
            letter.view.setShadowLayer(0, 0, 0, Color.TRANSPARENT);
            letter.view.setGradientPosition(LyricAnimations.GRADIENT_UNSUNG, 0f);
        }
    }

    /** Returns {wrapperScale, localChildScale, letterScale} for an inactive/reset word segment. */
    static float[] resetScales(boolean motionEnabled, boolean liftMotion,
                               boolean individualWordMotion, boolean grouped, int letterCount) {
        float inactiveScale = LyricsAnimationApplier.inactiveWordScale(motionEnabled, liftMotion);
        boolean letterUnits = LyricsAnimationApplier.usesLetterUnitMotion(
                individualWordMotion, grouped, letterCount);
        boolean localGrouped = grouped && individualWordMotion;
        float wrapperScale = motionEnabled && !localGrouped && !letterUnits ? inactiveScale : 1f;
        float localScale = motionEnabled && localGrouped ? inactiveScale : 1f;
        float letterScale = motionEnabled && letterUnits ? inactiveScale : 1f;
        return new float[]{wrapperScale, localScale, letterScale};
    }

    public static View parentView(SyllableSegment segment) {
        if (segment == null || state(segment).view == null) return null;
        if (state(segment).containerView != null) return state(segment).containerView;
        Object parent = state(segment).view.getParent();
        return parent instanceof View ? (View) parent : null;
    }

    public static void resetWordTransform(SyllableSegment segment) {
        if (segment == null) return;
        snapWordMotionSprings(segment, 1f, 0f);
        snapLocalWordSprings(segment, 1f, 0f);
        if (state(segment).motionOwner) resetTransform(motionView(segment));
        for (View follower : state(segment).followerMotionViews) resetTransform(follower);
        if (hasGroupedMotion(segment)) {
            recordGroupedScaleX(segment, state(segment).view, 1f);
            resetTransform(state(segment).view);
            if (state(segment).view != null && Math.abs(state(segment).view.getTranslationX()) > 0.05f) {
                state(segment).view.setTranslationX(0f);
            }
        }
    }

    public static boolean isSettled(SyllableSegment segment) {
        SyllableRenderState state = existingState(segment);
        if (state == null) return true;
        if (!springAtRest(state.scaleSpring) || !springAtRest(state.ySpring)
                || !springAtRest(state.glowSpring) || !springAtRest(state.localScaleSpring)
                || !springAtRest(state.localYSpring)) return false;
        for (AnimatedLetterState letter : state.letters) {
            if (letter == null) continue;
            if (!springAtRest(letter.scaleSpring) || !springAtRest(letter.ySpring)
                    || !springAtRest(letter.glowSpring)) return false;
        }
        return true;
    }

    public static void applySyntheticLineGradient(SyllableSegment segment, View container,
                                                  int containerWidth, float gradient, float glow) {
        applySyntheticLineGradient(segment, container, containerWidth, gradient, glow, 1f);
    }

    public static void applySyntheticLineGradient(SyllableSegment segment, View container,
                                                  int containerWidth, float gradient, float glow,
                                                  float brightness) {
        if (segment == null) return;
        applyContainerGradient(state(segment).textView, container, containerWidth, gradient, glow, brightness);
        for (SpicyAnimatedTextView view : state(segment).romanizedTextViews)
            applyContainerGradient(view, container, containerWidth, gradient, glow, brightness);
        for (AnimatedLetterState letter : state(segment).letters) {
            if (letter != null) {
                applyContainerGradient(letter.view, container, containerWidth, gradient, glow, brightness);
            }
        }
    }

    private static void snapWordSprings(SyllableSegment segment, float scale, float y, float glow) {
        SyllableRenderState state = existingState(segment);
        if (state == null) return;
        if (state.scaleSpring != null) state.scaleSpring.snap(scale);
        if (state.ySpring != null) state.ySpring.snap(y);
        if (state.glowSpring != null) state.glowSpring.snap(glow);
    }

    private static void snapWordMotionSprings(SyllableSegment segment, float scale, float y) {
        SyllableRenderState state = existingState(segment);
        if (state == null) return;
        if (state.scaleSpring != null) state.scaleSpring.snap(scale);
        if (state.ySpring != null) state.ySpring.snap(y);
    }

    private static void snapLocalWordSprings(SyllableSegment segment, float scale, float y) {
        SyllableRenderState state = existingState(segment);
        if (state == null) return;
        if (state.localScaleSpring != null) state.localScaleSpring.snap(scale);
        if (state.localYSpring != null) state.localYSpring.snap(y);
    }

    static SyllableRenderState existingState(SyllableSegment segment) {
        if (segment == null) return null;
        Object raw = segment.renderState;
        return raw instanceof SyllableRenderState ? (SyllableRenderState) raw : null;
    }

    private static SyllableRenderState state(SyllableSegment segment) {
        Object raw = segment.renderState;
        if (raw instanceof SyllableRenderState) return (SyllableRenderState) raw;
        SyllableRenderState state = new SyllableRenderState();
        segment.renderState = state;
        return state;
    }

    private static View motionView(SyllableSegment segment) {
        SyllableRenderState state = existingState(segment);
        if (state == null) return null;
        return state.motionView == null ? state.view : state.motionView;
    }

    private static boolean hasGroupedMotion(SyllableSegment segment) {
        SyllableRenderState state = existingState(segment);
        return state != null && state.view != null && state.motionView != null && state.motionView != state.view;
    }

    private static void resetTransform(View view) {
        if (view == null) return;
        if (Math.abs(view.getScaleX() - 1f) > 0.002f) view.setScaleX(1f);
        if (Math.abs(view.getScaleY() - 1f) > 0.002f) view.setScaleY(1f);
        if (Math.abs(view.getTranslationY()) > 0.5f) view.setTranslationY(0f);
    }

    private static void ensureLetterScaleSpring(AnimatedLetterState letter, float initialScale) {
        if (letter.scaleSpring != null) return;
        letter.scaleSpring = new LyricsLineViewState.FastSpring(initialScale,
                letter.appleMotion ? SPEC_LETTER_SCALE_APPLE : SPEC_WORD_DEFAULT);
    }

    private static void ensureLetterYSpring(AnimatedLetterState letter, float initialY) {
        if (letter.ySpring != null) return;
        letter.ySpring = new LyricsLineViewState.FastSpring(initialY,
                letter.appleMotion ? SPEC_WORD_Y_APPLE : SPEC_WORD_DEFAULT);
    }

    private static void ensureLetterGlowSpring(AnimatedLetterState letter) {
        if (letter.glowSpring != null) return;
        letter.glowSpring = new LyricsLineViewState.FastSpring(0f,
                letter.appleMotion ? SPEC_WORD_GLOW_APPLE : SPEC_LETTER_GLOW_DEFAULT);
    }

    private static void snapLetterSprings(AnimatedLetterState letter,
                                          float scale, float y, float glow) {
        if (letter.scaleSpring != null) letter.scaleSpring.snap(scale);
        if (letter.ySpring != null) letter.ySpring.snap(y);
        if (letter.glowSpring != null) letter.glowSpring.snap(glow);
    }

    public static void applySentenceGradient(SyllableSegment segment, float gradient, float glow,
                                             float brightness) {
        applySentenceGradient(segment, gradient, glow, brightness, false);
    }

    public static void applySentenceGradient(SyllableSegment segment, float gradient, float glow,
                                             float brightness, boolean softSweep) {
        if (segment == null) return;
        applySentenceGradientView(state(segment).textView, gradient, glow, brightness, softSweep);
        for (SpicyAnimatedTextView view : state(segment).romanizedTextViews)
            applySentenceGradientView(view, gradient, glow, brightness, softSweep);
        for (AnimatedLetterState letter : state(segment).letters) {
            if (letter != null) applySentenceGradientView(letter.view, gradient, glow, brightness,
                    softSweep);
        }
    }

    private static void applySentenceGradientView(SpicyAnimatedTextView view, float gradient,
                                                  float glow, float brightness, boolean softSweep) {
        if (view == null) return;
        view.setSoftSweep(softSweep);
        view.setBrightnessMultiplier(brightness);
        for (View parent = parentView(view); parent != null; parent = parentView(parent)) {
            if (parent instanceof GlowFlexbox) {
                ((GlowFlexbox) parent).applySentenceGradient(view, gradient, glow);
                return;
            }
        }
        View parent = parentView(view);
        view.setSentenceGradientPosition(gradient, glow,
                parent == null ? view.getWidth() : parent.getWidth(),
                parent == null ? 0f : offsetWithin(view, parent));
    }

    private static void applyTextGradient(SpicyAnimatedTextView view, float gradient, float glow, float brightness) {
        if (view == null) return;
        view.setBrightnessMultiplier(brightness);
        view.setShadowLayer(0, 0, 0, Color.TRANSPARENT);
        view.setGradientPosition(gradient, glow);
    }

    private static int readingOuterWidth(SpicyAnimatedTextView view) {
        ViewGroup.LayoutParams lp = view.getLayoutParams();
        return view.getWidth() + (lp instanceof ViewGroup.MarginLayoutParams
                ? ((ViewGroup.MarginLayoutParams) lp).getMarginEnd() : 0);
    }

    private static void applyContainerGradient(SpicyAnimatedTextView view, View container,
                                               int containerWidth, float gradient, float glow, float brightness) {
        if (view == null) return;
        view.setBrightnessMultiplier(brightness);
        View gradientContainer = isDescendantOf(view, container) ? container : parentView(view);
        int gradientWidth = gradientContainer == container
                ? containerWidth : gradientContainer == null ? 0 : gradientContainer.getWidth();
        if (gradientContainer != null && gradientWidth > 0 && view.isAttachedToWindow()) {
            view.setContainerGradientPosition(
                    gradient, glow, gradientWidth, offsetWithin(view, gradientContainer));
        } else {
            view.setGradientPosition(gradient, glow);
        }
    }

    private static boolean isDescendantOf(View child, View ancestor) {
        if (child == null || ancestor == null) return false;
        for (View current = child; current != null; current = parentView(current)) {
            if (current == ancestor) return true;
        }
        return false;
    }

    private static View parentView(View view) {
        if (view == null) return null;
        Object parent = view.getParent();
        return parent instanceof View ? (View) parent : null;
    }

    private static float offsetWithin(View child, View ancestor) {
        float x = 0f;
        View current = child;
        while (current != null && current != ancestor) {
            x += current.getLeft() + current.getTranslationX();
            Object parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        return x;
    }

    private static float frameDelta(float deltaSeconds) {
        return Math.max(0.001f, Math.min(0.08f, deltaSeconds));
    }

    private static boolean springAtRest(Spring spring) {
        return spring == null || spring.isAtRest(0.0025f, 0.0025f);
    }
}
