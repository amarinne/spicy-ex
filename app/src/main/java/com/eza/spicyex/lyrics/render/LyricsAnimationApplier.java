package com.eza.spicyex.lyrics.render;

import com.eza.spicyex.lyrics.AppliedLine;
import com.eza.spicyex.lyrics.SyllableSegment;

import android.view.View;

import java.util.List;

/** Applies per-frame lyric row animation to mounted renderer views. */
public final class LyricsAnimationApplier {
    private LyricsAnimationApplier() {
    }

    public static float stepLineOpacity(AppliedLine line, boolean active, boolean sung, float deltaSeconds) {
        return stepLineOpacity(line, active, sung, deltaSeconds, false);
    }

    public static float stepLineOpacity(AppliedLine line, boolean active, boolean sung, float deltaSeconds,
                                        boolean appleDimPassed) {
        if (line == null) return 1f;
        if (line.dotLine && !active) return LyricsLineViewState.stepOpacity(line, 0f, deltaSeconds);
        float target;
        if (active) {
            target = 1.0f;
        } else {
            // Desktop's ~0.5 sung opacity is too low against mobile album-art washes; keep past
            // lines readable while upcoming lines stay clearly recessed.
            target = sung
                    ? (appleDimPassed ? 0.72f : 0.82f)
                    : (appleDimPassed ? 0.38f : 0.42f);
        }
        if (line.bgLine && !active) target *= 0.90f;
        return LyricsLineViewState.stepOpacity(line, target, deltaSeconds);
    }

    public static float stepLineScale(AppliedLine line, float targetScale, float deltaSeconds) {
        return LyricsLineViewState.stepLineScale(line, targetScale, deltaSeconds);
    }

    public static float stepLineScale(AppliedLine line, float targetScale, float deltaSeconds,
                                      boolean appleStyle) {
        return LyricsLineViewState.stepLineScale(line, targetScale, deltaSeconds, appleStyle);
    }

    /** Eased line glow — rises gradually when the line activates, then holds after it passes. Always
     *  starts from 0 (never the current target) so a line that mounts mid-play still fades in. */
    public static float stepLineGlow(AppliedLine line, float targetGlow, float deltaSeconds) {
        return LyricsLineViewState.stepLineGlow(line, targetGlow, deltaSeconds);
    }

    public static void animateSyllables(
            AppliedLine line,
            long positionMs,
            float deltaSeconds,
            float basePx,
            StyleSink sink
    ) {
        animateSyllables(line, positionMs, deltaSeconds, basePx, sink, false);
    }

    public static void animateSyllables(
            AppliedLine line,
            long positionMs,
            float deltaSeconds,
            float basePx,
            StyleSink sink,
            boolean spotlight
    ) {
        animateSyllables(line, positionMs, deltaSeconds, basePx, sink,
                false, spotlight, true, true, false, false, false, false, false);
    }

    /**
     * Carries no animation-style flag, so it runs the shared (non-Apple) motion path - the
     * pre-gate behaviour for every style but Apple Music. Callers that know the style use the
     * overload below.
     */
    public static void animateSyllables(
            AppliedLine line,
            long positionMs,
            float deltaSeconds,
            float basePx,
            StyleSink sink,
            boolean spotlight,
            boolean glowEnabled,
            boolean wordBounceEnabled,
            boolean directMotion,
            boolean liftMotion,
            boolean individualWordMotion,
            boolean appleLift,
            boolean appleGlow
    ) {
        animateSyllables(line, positionMs, deltaSeconds, basePx, sink, false, spotlight, glowEnabled,
                wordBounceEnabled, directMotion, liftMotion, individualWordMotion, appleLift,
                appleGlow);
    }

    /**
     * @param appleStyle animation style is "Apple Music". The held-note distortion
     *  ({@link LyricEmphasis}), the strong word pop and the word-level swell are Apple-owned
     *  motion: with it off the emphasis factors stay at 0 and the emphasis run is skipped, which
     *  leaves the pre-PR motion curve exactly as it was.
     */
    public static void animateSyllables(
            AppliedLine line,
            long positionMs,
            float deltaSeconds,
            float basePx,
            StyleSink sink,
            boolean appleStyle,
            boolean spotlight,
            boolean glowEnabled,
            boolean wordBounceEnabled,
            boolean directMotion,
            boolean liftMotion,
            boolean individualWordMotion,
            boolean appleLift,
            boolean appleGlow
    ) {
        if (line == null || line.words == null || line.words.isEmpty() || sink == null) return;
        int wordCount = line.words.size();
        int lastNonBlankWord = -1;
        long avgWordDurationMs = -1L;
        if (appleStyle) {
            ensureTimingMetrics(line);
            lastNonBlankWord = line.cachedLastNonBlankWordIndex;
            if (wordCount >= 3) avgWordDurationMs = line.cachedAvgWordDurationMs;
        }
        int[] groupEnds = line.syntheticWords ? null : TimedWordGrouping.groupEndsForFrame(line);
        for (int groupStart = 0; groupStart < wordCount;) {
            int groupEnd = groupEnds == null ? groupStart : groupEnds[groupStart];
            SyllableSegment motionOwner = line.words.get(groupStart);
            if (groupEnd == groupStart) {
                SyllableRenderState st = LyricsSyllableViewState.existingState(motionOwner);
                if (st == null || (st.view == null && st.motionView == null)) {
                    groupStart = groupEnd + 1;
                    continue;
                }
            }
            if (LyricsSyllableViewState.isMotionAttached(motionOwner)) {
                if (!wordBounceEnabled) {
                    for (int wordIndex = groupStart; wordIndex <= groupEnd; wordIndex++) {
                        LyricsSyllableViewState.applyNeutralWordMotion(
                                line.words.get(wordIndex), sink);
                    }
                } else {
                    long groupStartMs = TimedWordGrouping.startMs(line, groupStart);
                    long groupEndMs = TimedWordGrouping.endMs(line, groupStart, groupEnd);
                    boolean grouped = groupEnd > groupStart;
                    int focusIndex = TimedWordGrouping.focusIndex(
                            line, groupStart, groupEnd, positionMs);
                    SyllableSegment focus = line.words.get(focusIndex);
                    boolean focusActive = focus != null && positionMs >= focus.startMs
                            && positionMs < focus.endMs;
                    float focusProgress = focus == null ? 0f : progress01(
                            positionMs, focus.startMs, focus.endMs);
                    boolean motionActive = focusActive;
                    float motionProgress = focusProgress;
                    if (grouped) {
                        motionActive = positionMs >= groupStartMs && positionMs < groupEndMs;
                        motionProgress = progress01(positionMs, groupStartMs, groupEndMs);
                    }
                    int ownerLetters = LyricsSyllableViewState.letterCount(motionOwner);
                    boolean letterUnitMotion = usesLetterUnitMotion(
                            individualWordMotion, grouped, ownerLetters);
                    boolean appleLetterDriven = usesAppleLetterDrive(
                            appleLift, liftMotion, grouped, ownerLetters);
                    // A segment that qualifies for the strong per-letter pop but isn't getting
                    // letter treatment here - most commonly a furigana-annotated Japanese word,
                    // whose ruby span needs one contiguous text layout rather than a view per code
                    // point - would otherwise fall back to the much weaker default word scale and
                    // read as a noticeably smaller "grow" than equivalent English letters. Give it
                    // the letter-amplitude curve at word granularity instead. Scoped to ungrouped
                    // segments only: a multi-syllable phrase blob is a different visual unit than a
                    // single letter/word and shouldn't pop at letter amplitude.
                    boolean strongWordPop = appleStyle && !grouped && !letterUnitMotion
                            && LyricVisuals.shouldUseLetterAnimator(motionOwner, appleStyle);
                    float emphasis = (appleStyle && !grouped)
                            ? emphasisStrengthWithAverage(motionOwner, avgWordDurationMs) : 0f;
                    // Phrase modes animate the whole group wrapper. Word/Apple modes keep the
                    // wrapper neutral and animate each syllable below with damped springs; uniform
                    // zoom stays seam-locked via TimedWordMotionLayout.alignScaledSeams().
                    boolean splitWordLocalMotion = grouped && individualWordMotion;
                    float targetScale = wrapperTargetScale(
                            letterUnitMotion, splitWordLocalMotion,
                            liftMotion, motionActive, positionMs >= groupEndMs, motionProgress,
                            strongWordPop, emphasis);
                    float targetY = wrapperTargetY(
                            letterUnitMotion, appleLetterDriven, splitWordLocalMotion,
                            liftMotion, motionActive, positionMs >= groupEndMs, motionProgress,
                            appleLift, emphasis);
                    float scale = LyricsSyllableViewState.stepWordScale(
                            motionOwner, targetScale, deltaSeconds, directMotion);
                    float y = LyricsSyllableViewState.stepWordY(
                            motionOwner, targetY, deltaSeconds, directMotion);
                    // Karaoke-edge pivot tracking belongs to ungrouped Apple words; non-Apple and
                    // grouped words keep the rest center/edge-clamped pivot so scale never snaps
                    // horizontally on activation.
                    LyricsSyllableViewState.updateTextPivot(
                            motionOwner, (appleStyle && !grouped && focusActive) ? focus : null,
                            focusProgress);
                    LyricsSyllableViewState.applyWordFrame(motionOwner, sink, scale, y, basePx);
                    if (grouped) {
                        for (int wordIndex = groupStart; wordIndex <= groupEnd; wordIndex++) {
                            SyllableSegment segment = line.words.get(wordIndex);
                            if (!individualWordMotion) {
                                LyricsSyllableViewState.resetLocalWordMotion(segment, sink);
                                continue;
                            }
                            boolean localActive = segment != null
                                    && positionMs >= segment.startMs && positionMs < segment.endMs;
                            float localProgress = segment == null ? 0f : progress01(
                                    positionMs, segment.startMs, segment.endMs);
                            boolean localSung = segment != null && positionMs >= segment.endMs;
                            float localScaleTarget = groupedLocalScale(
                                    true, liftMotion, localActive, localSung, localProgress);
                            float localYTarget = groupedLocalY(
                                    true, liftMotion, appleLift, localActive, localSung, localProgress);
                            float localScale;
                            if (liftMotion) {
                                LyricsSyllableViewState.snapLocalWordScale(segment, 1f);
                                localScale = 1f;
                            } else {
                                localScale = LyricsSyllableViewState.stepLocalWordScale(
                                        segment, localScaleTarget, deltaSeconds, directMotion);
                            }
                            float localY = LyricsSyllableViewState.stepLocalWordY(
                                    segment, localYTarget, deltaSeconds, directMotion);
                            LyricsSyllableViewState.applyLocalWordFrame(segment, sink,
                                    localScale, localScale, localY, basePx);
                        }
                        LyricsSyllableViewState.alignGroupedSeams(motionOwner);
                    }
                }
            }
            for (int wordIndex = groupStart; wordIndex <= groupEnd; wordIndex++) {
                SyllableSegment seg = line.words.get(wordIndex);
                if (!LyricsSyllableViewState.isWordAttached(seg)) continue;
                animateSegmentVisuals(seg, positionMs, deltaSeconds,
                        basePx, sink, spotlight, glowEnabled,
                        wordBounceEnabled, directMotion, liftMotion,
                        individualWordMotion && groupEnd == groupStart,
                        appleLift, appleGlow,
                        appleStyle ? LyricsSyllableViewState.cachedLetterEmphasis(
                                seg, wordIndex == lastNonBlankWord) : null, line.bgLine);
            }
            groupStart = groupEnd + 1;
        }
    }

    public static void animateSyllables(
            AppliedLine line,
            long positionMs,
            float deltaSeconds,
            float basePx,
            StyleSink sink,
            boolean spotlight,
            boolean glowEnabled,
            boolean wordBounceEnabled
    ) {
        animateSyllables(line, positionMs, deltaSeconds, basePx, sink,
                spotlight, glowEnabled, wordBounceEnabled, false, false, false, false, false);
    }

    private static void animateSegmentVisuals(
            SyllableSegment seg,
            long positionMs,
            float deltaSeconds,
            float basePx,
            StyleSink sink,
            boolean spotlight,
            boolean glowEnabled,
            boolean wordBounceEnabled,
            boolean directMotion,
            boolean liftMotion,
            boolean individualWordMotion,
            boolean appleLift,
            boolean appleGlow,
            LyricEmphasis.Params emphasis,
            boolean backgroundLine
    ) {
        if (!LyricsSyllableViewState.isWordAttached(seg)) return;
        float progress = progress01(positionMs, seg.startMs, seg.endMs);
        boolean active = positionMs >= seg.startMs && positionMs < seg.endMs;
        boolean sung = positionMs >= seg.endMs;
        // Spotlight: no per-word fill — the active word is lit solid and its glow builds with
        // the word's progress (gradual, not an instant pop), then holds after completion.
        float targetGlow = spotlight
                ? (active ? (appleGlow ? 0.15f + 0.65f * progress : 0.60f * progress)
                        : (sung && !appleGlow ? 0.60f : 0f))
                : (active ? (appleGlow ? 0.25f + 0.60f * LyricAnimations.glowSpline(progress)
                                : 0.55f * LyricAnimations.glowSpline(progress))
                        : (sung && !appleGlow ? 0.55f : 0f));
        if (!glowEnabled) targetGlow = 0f;
        float targetGradient = spotlight
                ? (active || sung ? LyricAnimations.GRADIENT_SUNG : LyricAnimations.GRADIENT_UNSUNG)
                : (active ? LyricAnimations.gradientPosition(progress)
                : (sung ? LyricAnimations.GRADIENT_SUNG : LyricAnimations.GRADIENT_UNSUNG));
        float targetBrightness = spotlight && active ? spotlightBrightness(progress) : 1f;
        float glow = LyricsSyllableViewState.stepWordGlow(seg, targetGlow, deltaSeconds);
        LyricsSyllableViewState.applyWordGradient(seg, targetGradient, glow, targetBrightness);

        int letterCount = LyricsSyllableViewState.letterCount(seg);
        if (letterCount <= 0) return;
        boolean letterUnitMotion = wordBounceEnabled && individualWordMotion && letterCount > 1;
        // The letter anchor uses a shaped wave so neighbouring glyphs can influence one
        // another, but the glyph's own animation and fill must use the authored playback clock.
        // Applying the wave to the fill clock made the gradient edge drift from the bounce,
        // especially on AMLL's Japanese rows where every timed span is rendered as glyphs.
        float timeAlpha = (float) Math.sin(progress * (Math.PI / 2d));
        float letterAnchor = LyricAnimations.activeLetterPosition(letterCount, timeAlpha);
        for (int letterIndex = 0; letterIndex < letterCount; letterIndex++) {
            AnimatedLetterState letter = LyricsSyllableViewState.letterAt(seg, letterIndex);
            if (letter == null || letter.view == null) continue;
            float letterTime = progress - letter.start;
            float letterTimeScale = clamp01(letterTime / Math.max(0.0001f, letter.duration));
            float glowTimeScale = clamp01(letterTime / Math.max(0.0001f, letter.glowDuration));
            float distance = Math.abs(letterIndex - letterAnchor);
            float glowFalloff = !appleGlow
                    ? LyricAnimations.letterGlowFalloff(distance)
                    : active ? LyricAnimations.appleActiveLetterGlowFalloff(distance)
                            : LyricAnimations.appleLetterGlowFalloff(distance);
            float motionTime = progress - letter.start;
            float motionProgress = clamp01(motionTime / Math.max(0.0001f, letter.duration));
            boolean motionActive = active && progress >= letter.start
                    && progress < letter.start + letter.duration;
            boolean motionSung = sung || (active
                    && progress >= letter.start + letter.duration);
            float targetLetterScale = letterUnitMotion
                    ? wordMotionScale(liftMotion, motionActive, motionSung, motionProgress)
                    : 1f;
            float ownLetterY = letterUnitMotion
                    ? wordMotionY(liftMotion, motionActive, motionSung, motionProgress, appleLift, 0f)
                    : 0f;
            float targetLetterY = ownLetterY;
            if (letterUnitMotion && liftMotion && appleLift) {
                targetLetterY = appleLetterLiftY(timeAlpha, letterIndex, letterCount);
            }
            float targetLetterGlow = spotlight
                    ? ((active || (sung && !appleGlow)) ? 0.6f : 0f)
                    : ((sung && !appleGlow) ? 0.55f
                            : (active ? LyricAnimations.glowSpline(glowTimeScale) * glowFalloff : 0f));
            if (!glowEnabled) targetLetterGlow = 0f;
            float letterGradient = spotlight
                    ? (active || sung ? LyricAnimations.GRADIENT_SUNG : LyricAnimations.GRADIENT_UNSUNG)
                    : LyricAnimations.letterGradientPosition(progress, letter.start, letter.duration);
            float targetLetterBrightness = spotlight && active ? spotlightBrightness(letterTimeScale) : 1f;
            float letterScale = letterUnitMotion || letter.scaleSpring != null
                    ? LyricsSyllableViewState.stepLetterScale(letter, targetLetterScale, deltaSeconds, directMotion)
                    : 1f;
            float letterY = letterUnitMotion || letter.ySpring != null
                    ? LyricsSyllableViewState.stepLetterY(letter, targetLetterY, deltaSeconds, directMotion)
                    : 0f;
            float letterGlow = LyricsSyllableViewState.stepLetterGlow(letter, targetLetterGlow, deltaSeconds);
            // Held-note emphasis is time-driven on top of the springs: it is a precise function of
            // the playback position, and it composes with whatever the letter is already doing.
            LyricEmphasis.Frame emphasisFrame = EMPHASIS_FRAME.get();
            LyricEmphasis.letterFrame(emphasis, letterIndex, letterCount,
                    positionMs - seg.startMs, backgroundLine, emphasisFrame);
            LyricsSyllableViewState.applyLetterFrame(letter, sink,
                    letterScale * emphasisFrame.scale,
                    letterY + emphasisFrame.yEm, basePx, letterGradient,
                    glowEnabled ? Math.max(letterGlow, emphasisFrame.glow) : letterGlow,
                    targetLetterBrightness);
            float pushPx = emphasisFrame.xEm * basePx;
            if (Math.abs(letter.view.getTranslationX() - pushPx) > 0.05f) {
                letter.view.setTranslationX(pushPx);
            }
        }
    }

    /** Reused per thread to avoid per-letter allocation while staying thread-safe. */
    private static final ThreadLocal<LyricEmphasis.Frame> EMPHASIS_FRAME =
            ThreadLocal.withInitial(LyricEmphasis.Frame::new);

    static void ensureTimingMetrics(AppliedLine line) {
        int n = line.words.size();
        long fillEnd = LyricTimeline.fillEndMs(line);
        SyllableSegment w0 = line.words.get(0);
        SyllableSegment wLast = line.words.get(n - 1);
        long s0 = w0 == null ? Long.MIN_VALUE : w0.startMs;
        long eLast = wLast == null ? Long.MIN_VALUE : wLast.endMs;
        String tLast = wLast == null ? null : wLast.text;
        if (line.cachedTimingWordCount == n
                && line.cachedTimingLineStartMs == line.startMs
                && line.cachedTimingFillEndMs == fillEnd
                && line.cachedTimingFirstWord == w0
                && line.cachedTimingLastWord == wLast
                && line.cachedTimingFirstStartMs == s0
                && line.cachedTimingLastEndMs == eLast
                && line.cachedTimingLastText == tLast) {
            return;
        }
        int lastNonBlank = n - 1;
        while (lastNonBlank > 0 && isWordBlank(line.words.get(lastNonBlank))) lastNonBlank--;
        long totalDuration = 0L;
        int validCount = 0;
        long firstStart = Long.MAX_VALUE;
        long lastEnd = Long.MIN_VALUE;
        int counted = 0;
        int collapsed = 0;
        for (int i = 0; i < n; i++) {
            SyllableSegment w = line.words.get(i);
            if (w == null) continue;
            counted++;
            if (w.endMs <= w.startMs) {
                collapsed++;
                continue;
            }
            totalDuration += w.endMs - w.startMs;
            validCount++;
            if (w.startMs < firstStart) firstStart = w.startMs;
            if (w.endMs > lastEnd) lastEnd = w.endMs;
        }
        long avgDuration = validCount < 2 ? -1L : totalDuration / validCount;
        boolean degenerate;
        if (counted == 0 || firstStart == Long.MAX_VALUE) {
            degenerate = false;
        } else if (collapsed * 2 >= counted) {
            degenerate = true;
        } else {
            long wordSpan = lastEnd - firstStart;
            long lineSpan = fillEnd - line.startMs;
            degenerate = wordSpan <= 0 || (lineSpan > 0 && wordSpan * 100L < lineSpan * 15L);
        }
        line.cachedTimingWordCount = -1;
        line.cachedTimingLineStartMs = line.startMs;
        line.cachedTimingFillEndMs = fillEnd;
        line.cachedTimingFirstWord = w0;
        line.cachedTimingLastWord = wLast;
        line.cachedTimingFirstStartMs = s0;
        line.cachedTimingLastEndMs = eLast;
        line.cachedTimingLastText = tLast;
        line.cachedLastNonBlankWordIndex = lastNonBlank;
        line.cachedAvgWordDurationMs = avgDuration;
        line.cachedDegenerateWordTiming = degenerate;
        line.cachedTimingWordCount = n;
    }

    private static int lastNonBlankWordIndex(AppliedLine line) {
        ensureTimingMetrics(line);
        return line.cachedLastNonBlankWordIndex;
    }

    private static boolean isWordBlank(SyllableSegment seg) {
        if (seg == null || seg.text == null) return true;
        String text = seg.text;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) > ' ') return false;
        }
        return true;
    }

    private static long averageWordDurationMs(AppliedLine line) {
        ensureTimingMetrics(line);
        return line.cachedAvgWordDurationMs;
    }

    private static float emphasisStrengthWithAverage(SyllableSegment word, long avgDurationMs) {
        if (avgDurationMs <= 0L || word == null || word.startMs < 0 || word.endMs <= word.startMs) {
            return 0f;
        }
        return LyricAnimations.emphasisStrength(word.endMs - word.startMs, avgDurationMs);
    }

    /** Apple's per-letter held-note distortion for this word, or null when it does not qualify. */
    static LyricEmphasis.Params letterEmphasis(AppliedLine line, int wordIndex) {
        if (line == null || line.words == null || wordIndex < 0
                || wordIndex >= line.words.size()) return null;
        SyllableSegment word = line.words.get(wordIndex);
        if (word == null) return null;
        return LyricEmphasis.forWord(word.text, word.startMs, word.endMs,
                wordIndex == lastNonBlankWordIndex(line));
    }

    /**
     * How strongly this word should swell while it is held, in [0,1]. Measured against its own
     * line's average word duration, so the effect adapts to the song: a sustained note in a ballad
     * swells, and a rap verse - where every word is short - stays flat instead of swelling
     * everything or nothing on an absolute threshold.
     *
     * <p>Needs at least three words to have an average worth comparing against; a two-word line
     * has no meaningful "rest of the line".
     */
    static float emphasisStrength(AppliedLine line, int wordIndex) {
        if (line == null || line.words == null || line.words.size() < 3) return 0f;
        if (wordIndex < 0 || wordIndex >= line.words.size()) return 0f;
        return emphasisStrengthWithAverage(line.words.get(wordIndex), averageWordDurationMs(line));
    }

    static float wordMotionScale(boolean liftMotion, boolean active, boolean sung, float progress) {
        return wordMotionScale(liftMotion, active, sung, progress, false, 0f);
    }

    /** @param strong use {@link LyricAnimations#wordScaleSplineStrong} instead of the default
     *  {@link LyricAnimations#scaleSpline} while active - see the strongWordPop call site.
     *  @param emphasis held-note swell strength in [0,1] from {@link LyricAnimations#emphasisStrength};
     *  0 leaves the ordinary curve untouched. The swell multiplies the base curve rather than
     *  replacing it, so a held word still pops on arrival the way every other word does and then
     *  grows into the sustain, instead of switching to a separate, visibly different animation. */
    static float wordMotionScale(boolean liftMotion, boolean active, boolean sung, float progress,
                                  boolean strong, float emphasis) {
        if (liftMotion) {
            // Apple lift owns vertical motion. Never scale the whole timed word here; enlargement
            // is reserved for the non-Apple letter-unit animator below.
            return 1f;
        }
        if (!active) return sung ? 1f : 0.95f;
        float base = strong ? LyricAnimations.wordScaleSplineStrong(progress)
                : LyricAnimations.scaleSpline(progress);
        if (emphasis <= 0f) return base;
        return base * LyricAnimations.emphasisScale(progress, emphasis);
    }

    static float wordMotionY(boolean liftMotion, boolean active, boolean sung, float progress) {
        return wordMotionY(liftMotion, active, sung, progress, false, 0f);
    }

    static float wordMotionY(boolean liftMotion, boolean active, boolean sung, float progress,
                              boolean appleLift) {
        return wordMotionY(liftMotion, active, sung, progress, appleLift, 0f);
    }

    static float wordMotionY(boolean liftMotion, boolean active, boolean sung, float progress,
                              boolean appleLift, float emphasis) {
        if (liftMotion) {
            if (appleLift) {
                if (active) {
                    return LyricAnimations.appleLiftYOffsetSpline(progress)
                            + LyricAnimations.emphasisLiftEm(progress, emphasis);
                }
                return sung ? LyricAnimations.appleLiftYOffsetSpline(1f) : 0f;
            }
            if (active) return LyricAnimations.liftYOffsetSpline(progress);
            return 0f;
        }
        if (!active) return sung ? 0f : 0.01f;
        return LyricAnimations.yOffsetSpline(progress)
                + LyricAnimations.emphasisLiftEm(progress, emphasis);
    }

    static boolean usesLetterUnitMotion(boolean individualWordMotion, boolean grouped, int letterCount) {
        return individualWordMotion && !grouped && letterCount > 1;
    }

    static boolean usesAppleLetterDrive(boolean appleLift, boolean liftMotion, boolean grouped, int letterCount) {
        return appleLift && liftMotion && !grouped && letterCount > 1;
    }

    static float wrapperTargetScale(boolean letterUnitMotion, boolean splitWordLocalMotion,
                                    boolean liftMotion, boolean active,
                                    boolean sung, float progress, boolean strongWordPop, float emphasis) {
        if (letterUnitMotion || splitWordLocalMotion) return 1f;
        return wordMotionScale(liftMotion, active, sung, progress, strongWordPop, emphasis);
    }

    static float wrapperTargetY(boolean letterUnitMotion, boolean appleLetterDriven,
                                boolean splitWordLocalMotion,
                                boolean liftMotion, boolean active, boolean sung, float progress,
                                boolean appleLift, float emphasis) {
        if (letterUnitMotion || appleLetterDriven || splitWordLocalMotion) return 0f;
        return wordMotionY(liftMotion, active, sung, progress, appleLift, emphasis);
    }

    /** Per-letter Apple lift wave in em, matching {@link LyricAnimations#APPLE_LIFT_EM}. */
    static float appleLetterLiftY(float timeAlpha, int letterIndex, int letterCount) {
        float wavePos = timeAlpha * letterCount - letterIndex;
        float localLift = clamp01(wavePos);
        return -LyricAnimations.APPLE_LIFT_EM * localLift * localLift * (3f - 2f * localLift);
    }

    /**
     * Uniform zoom target for a syllable inside a split-word group. Uses the exact same zoom curve
     * as whole words while {@link TimedWordMotionLayout#alignScaledSeams()} keeps adjacent
     * syllable edges flush.
     */
    static float groupedLocalScale(boolean individualWordMotion, boolean liftMotion,
                                   boolean active, boolean sung, float progress) {
        return individualWordMotion
                ? wordMotionScale(liftMotion, active, sung, progress) : 1f;
    }

    static float groupedLocalY(boolean individualWordMotion, boolean liftMotion,
                               boolean active, boolean sung, float progress) {
        return groupedLocalY(individualWordMotion, liftMotion, false, active, sung, progress);
    }

    /** Vertical offset target in em for a syllable inside a split-word group (same curve as words). */
    static float groupedLocalY(boolean individualWordMotion, boolean liftMotion, boolean appleLift,
                               boolean active, boolean sung, float progress) {
        return individualWordMotion
                ? wordMotionY(liftMotion, active, sung, progress, appleLift) : 0f;
    }

    static float inactiveWordScale(boolean motionEnabled, boolean liftMotion) {
        return motionEnabled && !liftMotion ? 0.95f : 1f;
    }

    static float letterMotionScale(boolean motionEnabled, float progress, float falloff) {
        return motionEnabled
                ? 1f + ((LyricAnimations.letterScaleSpline(progress) - 1f) * falloff) : 1f;
    }

    static float letterMotionY(boolean motionEnabled, float progress, float falloff) {
        return motionEnabled ? LyricAnimations.letterYOffsetSpline(progress) * falloff : 0f;
    }

    public static void resetSyllables(AppliedLine line, StyleSink sink, boolean motionEnabled,
                                      boolean liftMotion, boolean individualWordMotion) {
        if (line == null || line.words == null || line.words.isEmpty() || sink == null) return;
        for (SyllableSegment seg : line.words) {
            LyricsSyllableViewState.resetAnimatedWord(
                    seg, sink, motionEnabled, liftMotion, individualWordMotion);
        }
        for (SyllableSegment seg : line.words) {
            LyricsSyllableViewState.alignGroupedSeams(seg);
        }
    }

    public static void resetSyllables(AppliedLine line, StyleSink sink, boolean motionEnabled) {
        resetSyllables(line, sink, motionEnabled, false, false);
    }

    public static void animateInterludeDots(
            AppliedLine line,
            long positionMs,
            float deltaSeconds,
            float dotBasePx,
            StyleSink sink
    ) {
        if (line == null || !LyricsLineViewState.hasDotViews(line) || sink == null) return;
        boolean preHide = line.endMs > line.startMs && positionMs >= line.endMs - LyricTimeline.PRE_HIDDEN_DOT_LINE_MS;
        float groupScale = LyricsLineViewState.stepDotMainScale(line, preHide ? 0f : 1f, deltaSeconds);
        float groupOpacity = LyricsLineViewState.stepDotMainOpacity(line, preHide ? 0f : 1f, deltaSeconds);
        List<SpicyAnimatedTextView> dotViews = LyricsLineViewState.dotViews(line);
        for (int i = 0; i < dotViews.size(); i++) {
            SpicyAnimatedTextView dot = dotViews.get(i);
            if (dot == null) continue;
            SyllableSegment seg = line.words != null && i < line.words.size() ? line.words.get(i) : null;
            DotTargets targets = dotTargets(seg, positionMs);
            float dotScale = groupScale * targets.scale;
            float dotY = dotBasePx * targets.yOffset;
            float glow = targets.glow * groupOpacity;
            float opacity = targets.opacity * groupOpacity;
            sink.applyScale(dot, dotScale, dotScale);
            sink.applyTranslationY(dot, dotY);
            sink.applyAlpha(dot, opacity);
            dot.setGradientPosition(LyricAnimations.gradientPosition(targets.gradientProgress), glow);
        }
    }

    public static void resetInterludeDots(AppliedLine line, StyleSink sink) {
        if (line == null || sink == null) return;
        for (SpicyAnimatedTextView dot : LyricsLineViewState.dotViews(line)) {
            if (dot == null) continue;
            sink.applyScale(dot, 0.75f, 0.75f);
            sink.applyTranslationY(dot, 0f);
            sink.applyAlpha(dot, 0.45f);
            dot.setGradientPosition(LyricAnimations.GRADIENT_UNSUNG, 0f);
        }
    }

    /** Apple variant: sung dots rest hidden instead of dimmed (instant, like the shared path). */
    public static void resetInterludeDots(AppliedLine line, StyleSink sink, boolean sung,
                                          boolean appleStyle) {
        if (!appleStyle || line == null || sink == null) {
            resetInterludeDots(line, sink);
            return;
        }
        for (SpicyAnimatedTextView dot : LyricsLineViewState.dotViews(line)) {
            if (dot == null) continue;
            sink.applyScale(dot, sung ? 0f : 0.75f, sung ? 0f : 0.75f);
            sink.applyTranslationY(dot, 0f);
            sink.applyAlpha(dot, sung ? 0f : 0.45f);
            dot.setGradientPosition(LyricAnimations.GRADIENT_UNSUNG, 0f);
        }
    }

    // Reused per thread to avoid per-dot allocation while remaining thread-safe.
    private static final ThreadLocal<DotTargets> DOT_TARGETS =
            ThreadLocal.withInitial(DotTargets::new);

    static DotTargets dotTargets(SyllableSegment seg, long positionMs) {
        DotTargets targets = DOT_TARGETS.get();
        if (seg == null) return targets.set(0.75f, 0f, 0f, 0.35f, 0f);
        if (positionMs < seg.startMs) return targets.set(0.75f, 0f, 0f, 0.35f, 0f);
        if (positionMs >= seg.endMs) return targets.set(1f, 0f, 1f, 1f, 1f);
        float progress = progress01(positionMs, seg.startMs, seg.endMs);
        return targets.set(
                LyricAnimations.dotScaleSpline(progress),
                LyricAnimations.dotYOffsetSpline(progress),
                LyricAnimations.dotGlowSpline(progress),
                LyricAnimations.dotOpacitySpline(progress),
                progress
        );
    }

    static final class DotTargets {
        float scale;
        float yOffset;
        float glow;
        float opacity;
        float gradientProgress;

        DotTargets set(float scale, float yOffset, float glow, float opacity, float gradientProgress) {
            this.scale = scale;
            this.yOffset = yOffset;
            this.glow = glow;
            this.opacity = opacity;
            this.gradientProgress = gradientProgress;
            return this;
        }
    }

    private static float progress01(long positionMs, long startMs, long endMs) {
        if (endMs <= startMs) return positionMs >= endMs ? 1f : 0f;
        return Math.max(0f, Math.min(1f, (positionMs - startMs) / (float) (endMs - startMs)));
    }

    private static float clamp01(float value) {
        return Math.max(0f, Math.min(1f, value));
    }

    static float spotlightBrightness(float progress) {
        float eased = LyricAnimations.easeSinOut(clamp01(progress));
        return 0.42f + 0.58f * eased * eased;
    }

    public interface StyleSink {
        void applyAlpha(View view, float alpha);
        void applyScale(View view, float scaleX, float scaleY);
        void applyTranslationY(View view, float translationY);
    }
}
