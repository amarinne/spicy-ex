package com.eza.spicyex.auto;

import com.eza.spicyex.lyrics.DisplayLayoutGroup;

import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BiPredicate;
import java.util.function.IntPredicate;

/** Surface fitting only. Lyric timing and text painting remain in the shared renderer. */
final class AutoSurfaceFit {
    static final int MIN_SP = 24, MAX_SP = 80;
    static final int PLAYER_MIN_SP = 32;
    static final int PLAYER_SECONDARY_MIN_MAIN_SP = 36;
    static final int TALL_PLAYER_MAX_SP = 72;
    static final float TALL_MIN_HEIGHT_DP = 360f;
    static final float TALL_MIN_ASPECT = 1.15f;
    static final float TALL_SECONDARY_MIN_HEIGHT_DP = 380f;
    static final float TALL_SOFT_HEIGHT_FILL = 0.86f;
    static final String TARGET_PLAYER_META = "player-meta";
    private AutoSurfaceFit() { }

    /** Per-pass immutable geometry budget shared by planning, binary search, and mainFits. */
    static final class FitBudget {
        final int minimumSp;
        final int maximumSp;
        final int maxMainLines;
        final int fitHeightPx;
        final int hardHeightPx;
        final int duetGapPx;
        final boolean secondaryAllowed;
        final int secondaryLineCap;
        final int secondaryMinMainSp;

        FitBudget(int minimumSp, int maximumSp, int maxMainLines, int fitHeightPx, int hardHeightPx,
                  int duetGapPx, boolean secondaryAllowed, int secondaryLineCap, int secondaryMinMainSp) {
            this.minimumSp = minimumSp;
            this.maximumSp = maximumSp;
            this.maxMainLines = maxMainLines;
            this.fitHeightPx = fitHeightPx;
            this.hardHeightPx = hardHeightPx;
            this.duetGapPx = duetGapPx;
            this.secondaryAllowed = secondaryAllowed;
            this.secondaryLineCap = secondaryLineCap;
            this.secondaryMinMainSp = secondaryMinMainSp;
        }
    }

    static float toDp(int px, float density) {
        return px <= 0 ? 0f : px / Math.max(1f, density);
    }

    static float aspectRatio(int widthPx, int heightPx) {
        return widthPx <= 0 || heightPx <= 0 ? 0f : heightPx / (float) widthPx;
    }

    static boolean isTallSurface(int widthPx, int heightPx, float density) {
        return toDp(heightPx, density) >= TALL_MIN_HEIGHT_DP
                && aspectRatio(widthPx, heightPx) >= TALL_MIN_ASPECT;
    }

    static FitBudget budget(String target, boolean creditOutro, int widthPx, int heightPx,
                            float density, float scaledDensity, float cardWidthDp, boolean duet) {
        int minSp = minimumSp(target, creditOutro);
        int maxSp = maximumSp(target, creditOutro, widthPx, heightPx, density, scaledDensity, cardWidthDp);
        int maxLines = creditOutro ? 12 : maxMainLines(target, widthPx, heightPx, density, duet);
        int hardHeight = Math.max(0, heightPx);
        int softHeight = fitHeightPx(target, widthPx, hardHeight, density);
        int gapPx = Math.round(duetGapDp(target, widthPx, heightPx, density) * Math.max(1f, density));
        boolean secAllowed = secondaryAllowed(target, cardWidthDp, widthPx, heightPx, density);
        int secCap = secondaryLineCap(target, duet);
        int secMinMain = "player".equals(target) ? Math.max(minSp, PLAYER_SECONDARY_MIN_MAIN_SP) : minSp;
        return new FitBudget(minSp, maxSp, maxLines, softHeight, hardHeight, gapPx,
                secAllowed, secCap, secMinMain);
    }

    static boolean secondaryAllowed(String target) { return secondaryAllowed(target, 0f); }

    static boolean secondaryAllowed(String target, float cardWidthDp) {
        return secondaryAllowed(target, cardWidthDp, 0, 0, 1f);
    }

    static boolean secondaryAllowed(String target, float cardWidthDp,
                                    int widthPx, int heightPx, float density) {
        if ("player-full".equals(target)) return true;
        if (TARGET_PLAYER_META.equals(target)) return AutoCompactPlacement.metadataAllowsSecondary(cardWidthDp);
        if ("player".equals(target)) {
            return toDp(heightPx, density) >= TALL_SECONDARY_MIN_HEIGHT_DP
                    && aspectRatio(widthPx, heightPx) >= TALL_MIN_ASPECT;
        }
        return false;
    }

    /** Duet scenes need room for two sung lines; the weather card stays single-section. */
    static boolean duetAllowed(String target) {
        return "player".equals(target) || "player-full".equals(target) || TARGET_PLAYER_META.equals(target);
    }

    /** Compact surfaces give the extra vertical slot to the duet partner instead of secondary rows. */
    static boolean duetKeepsSecondary(String target) {
        return "player-full".equals(target);
    }

    /** Compact metadata draws the duet partner at secondary size beneath the main singer. */
    static int companionSp(String target, int mainSp) {
        return TARGET_PLAYER_META.equals(target) ? Math.round(secondaryTextSp(target, mainSp)) : mainSp;
    }

    /** Compact metadata keeps the main singer on top; larger surfaces keep stable duet slots. */
    static boolean companionMayLead(String target) { return !TARGET_PLAYER_META.equals(target); }

    static int maxMainLines(String target) {
        return TARGET_PLAYER_META.equals(target) ? 1 : 3;
    }

    /**
     * Geometry-aware main line cap. Tall surfaces allow up to 5 balanced lines solo (3 per duet
     * slot) so lyrics grow to fill vertical space without breaking into 1-word towers; square cards
     * allow 4 lines solo so medium lyrics avoid premature paging. Weather and compact metadata keep
     * their fixed caps.
     */
    static int maxMainLines(String target, int widthPx, int heightPx, float density, boolean duet) {
        if (TARGET_PLAYER_META.equals(target)) return 1;
        if ("weather".equals(target)) return 3;
        if (widthPx <= 0 || heightPx <= 0) return 3;
        float heightDp = toDp(heightPx, density);
        float aspect = aspectRatio(widthPx, heightPx);
        boolean tall = isTallSurface(widthPx, heightPx, density);
        if ("player".equals(target)) {
            if (tall) return duet ? 3 : 5;
            if (heightDp >= 260f && aspect >= 0.75f) return duet ? 2 : 4;
            return duet ? 2 : 3;
        }
        if ("player-full".equals(target)) {
            if (tall) return duet ? 3 : 5;
            if (heightDp >= 340f) return duet ? 3 : 4;
            return duet ? 2 : 3;
        }
        return 3;
    }

    static int minimumSp(String target, boolean creditOutro) {
        if (creditOutro) return 20;
        if ("player".equals(target)) return PLAYER_MIN_SP;
        return MIN_SP;
    }

    static int maximumSp(String target, boolean creditOutro, int widthPx, float scaledDensity, float cardWidthDp) {
        return maximumSp(target, creditOutro, widthPx, 0, scaledDensity, scaledDensity, cardWidthDp);
    }

    static int maximumSp(String target, boolean creditOutro, int widthPx, int heightPx,
                         float density, float scaledDensity, float cardWidthDp) {
        if (creditOutro) return 24;
        if ("weather".equals(target)) return 28;
        if (TARGET_PLAYER_META.equals(target)) {
            return AutoCompactPlacement.metadataAllowsSecondary(cardWidthDp) ? 32 : 30;
        }
        int minSp = minimumSp(target, false);
        int base = smoothWidthMaximum(widthPx, scaledDensity);
        if (heightPx > 0) {
            float hSp = heightPx / Math.max(1f, scaledDensity);
            if (isTallSurface(widthPx, heightPx, density)) {
                if ("player".equals(target)) {
                    base = Math.max(base, Math.min(TALL_PLAYER_MAX_SP, Math.round(hSp / 7.5f)));
                } else if ("player-full".equals(target)) {
                    base = Math.max(base, Math.min(MAX_SP, Math.round(hSp / 7.0f)));
                }
            }
            int heightCeiling = Math.max(minSp, Math.round(hSp * 0.45f));
            base = Math.min(base, heightCeiling);
        }
        return Math.max(minSp, Math.min(MAX_SP, base));
    }

    /** Soft optical height budget: preserves top/bottom breathing room on tall cards. */
    static int fitHeightPx(String target, int widthPx, int heightPx, float density) {
        if (heightPx <= 0) return 0;
        if (("player".equals(target) || "player-full".equals(target))
                && isTallSurface(widthPx, heightPx, density)) {
            return Math.max(1, Math.round(heightPx * TALL_SOFT_HEIGHT_FILL));
        }
        return heightPx;
    }

    /** Vertical separation between stacked duet sections in dp. */
    static int duetGapDp(String target, int widthPx, int heightPx, float density) {
        if (TARGET_PLAYER_META.equals(target)) return 4;
        if (isTallSurface(widthPx, heightPx, density)) return 16;
        return 12;
    }

    static float secondaryTextSp(String target, int mainFontSp) {
        if (TARGET_PLAYER_META.equals(target)) {
            return Math.max(15f, Math.min(18f, mainFontSp * 0.58f));
        }
        if ("player".equals(target)) {
            return Math.max(18f, Math.min(28f, mainFontSp * 0.56f));
        }
        return Math.max(20f, Math.min(32f, mainFontSp * 0.56f));
    }

    /**
     * A duet or bounded compact metadata card caps extra rows at one line so the main lyric
     * stays legible; solo tall player and full-player lines allow up to two secondary lines.
     */
    static int secondaryLineCap(boolean duet) { return duet ? 1 : 2; }

    static int secondaryLineCap(String target, boolean duet) {
        return (duet || TARGET_PLAYER_META.equals(target)) ? 1 : 2;
    }

    static float dotAlpha(com.eza.spicyex.lyrics.AppliedLine timing, long positionMs, int dot) {
        if (timing == null || dot < 0 || dot >= timing.words.size()) return .35f;
        com.eza.spicyex.lyrics.SyllableSegment step = timing.words.get(dot);
        float progress = positionMs < step.startMs ? 0f : positionMs >= step.endMs ? 1f
                : (positionMs - step.startMs) / (float) Math.max(1, step.endMs - step.startMs);
        float remaining = (timing.endMs - positionMs)
                / (float) com.eza.spicyex.lyrics.render.LyricTimeline.PRE_HIDDEN_DOT_LINE_MS;
        return com.eza.spicyex.lyrics.render.LyricAnimations.dotOpacitySpline(progress)
                * Math.max(0f, Math.min(1f, remaining));
    }

    /** Wide full-player text is twice the native 40sp header. Compact player text uses a 56sp cap. */
    static int comfortableMaximum(int widthPx, float scaledDensity) {
        return widthPx / Math.max(1f, scaledDensity) >= 600 ? MAX_SP : 56;
    }

    /** Smooth width cap avoiding the 24sp cliff between 599dp and 600dp. */
    static int smoothWidthMaximum(int widthPx, float scaledDensity) {
        float widthSp = widthPx / Math.max(1f, scaledDensity);
        if (widthSp <= 420f) return 56;
        if (widthSp >= 600f) return MAX_SP;
        return Math.round(56f + (widthSp - 420f) * (MAX_SP - 56f) / 180f);
    }

    static int largestSize(int minimum, int maximum, IntPredicate fits) {
        if (minimum > maximum || !fits.test(minimum)) return -1;
        int low = minimum, high = maximum;
        while (low < high) {
            int middle = (low + high + 1) / 2;
            if (fits.test(middle)) low = middle; else high = middle - 1;
        }
        int best = low;
        int probeLimit = Math.min(maximum, low + 2);
        for (int candidate = low + 1; candidate <= probeLimit; candidate++) {
            if (fits.test(candidate)) best = candidate;
        }
        return best;
    }

    /** Prefer language-aware line breaks. An oversized token uses character boundaries. */
    static List<int[]> pages(String text, BiPredicate<Integer, Integer> fits) {
        return pages(text, null, fits);
    }

    static void validateGroups(String text, int[] ranges) {
        if (ranges == null) return;
        if (ranges.length > 1024 || ranges.length % 2 != 0) throw new IllegalArgumentException("Invalid layout groups");
        int previous = 0;
        for (int i = 0; i < ranges.length; i += 2) {
            int start = ranges[i], end = ranges[i + 1];
            if (start < previous || end <= start || end > text.length()
                    || start > 0 && Character.isLowSurrogate(text.charAt(start))
                    || end < text.length() && Character.isLowSurrogate(text.charAt(end)))
                throw new IllegalArgumentException("Invalid layout group range");
            previous = end;
        }
    }

    static List<int[]> pages(String text, List<DisplayLayoutGroup> groups,
                             BiPredicate<Integer, Integer> fits) {
        List<int[]> result = new ArrayList<>();
        BreakIterator lines = BreakIterator.getLineInstance(Locale.ROOT);
        BreakIterator characters = BreakIterator.getCharacterInstance(Locale.ROOT);
        lines.setText(text); characters.setText(text);
        List<Integer> boundaries = new ArrayList<>();
        for (int next = lines.first(); next != BreakIterator.DONE; next = lines.next()) boundaries.add(next);
        int start = 0;
        while (start < text.length()) {
            final int from = start;
            List<Integer> available = new ArrayList<>();
            for (int boundary : boundaries) if (boundary > start && safeBoundary(boundary, groups)) available.add(boundary);
            int count = largestSize(0, available.size(), n -> n == 0 || fits.test(from, available.get(n - 1)));
            int end;
            if (count == 0) {
                List<Integer> graphemes = new ArrayList<>();
                for (int next = characters.following(start); next != BreakIterator.DONE; next = characters.next()) graphemes.add(next);
                int fitted = largestSize(0, graphemes.size(), n -> n == 0 || fits.test(from, graphemes.get(n - 1)));
                if (fitted == 0) return new ArrayList<>();
                end = graphemes.get(fitted - 1);
            } else {
                int chosen = count - 1;
                // A page break that leaves one word alone on the next page reads as a
                // stray fragment. Step back to the largest break that keeps a real word
                // pair on the following page, as long as this page still holds two words.
                while (chosen > 0 && isolatedWord(text, available.get(chosen))
                        && wordCount(text, from, available.get(chosen - 1)) > 1) chosen--;
                end = available.get(chosen);
            }
            result.add(new int[]{start, end}); start = end;
        }
        return result;
    }

    /** True when the text after {@code end} is one unspaced word, so the next page is a stray fragment. */
    private static boolean isolatedWord(String text, int end) {
        int from = end;
        while (from < text.length() && space(text.charAt(from))) from++;
        if (from >= text.length()) return false;
        boolean word = false;
        for (int i = from; i < text.length(); i++) {
            char c = text.charAt(i);
            if (space(c) || unspacedScript(c)) return false;
            if (Character.isLetterOrDigit(c)) word = true;
        }
        return word;
    }

    /** Space-delimited words in one candidate page; unspaced scripts stay on the raw boundary. */
    private static int wordCount(String text, int start, int end) {
        int words = 0;
        boolean inside = false;
        for (int i = start; i < end; i++) {
            boolean boundary = space(text.charAt(i)) || unspacedScript(text.charAt(i));
            if (!boundary && !inside) words++;
            inside = !boundary;
        }
        return words;
    }

    private static boolean space(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c);
    }

    /** Scripts that do not separate words with spaces, where an orphan-word rule would misfire. */
    private static boolean unspacedScript(char c) {
        return c >= 0x0E00 && c <= 0x0EFF || c >= 0x1000 && c <= 0x109F
                || c >= 0x1780 && c <= 0x17FF || c >= 0x2E80 && c <= 0x9FFF
                || c >= 0xA960 && c <= 0xA97F || c >= 0xAC00 && c <= 0xD7FF
                || c >= 0xF900 && c <= 0xFAFF || c >= 0xFF65 && c <= 0xFF9F;
    }

    private static boolean safeBoundary(int offset, List<DisplayLayoutGroup> groups) {
        if (groups != null) for (DisplayLayoutGroup group : groups)
            if (group.keepTogether && offset > group.start && offset < group.end) return false;
        return true;
    }

    static int pageAt(List<int[]> pages, int sourceOffset) {
        for (int i = 0; i < pages.size(); i++) if (sourceOffset < pages.get(i)[1]) return i;
        return Math.max(0, pages.size() - 1);
    }
}
