package com.eza.spicyex.auto;

import com.eza.spicyex.lyrics.DisplayLayoutGroup;
import com.eza.spicyex.lyrics.render.LyricBreakSeams;

import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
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
    static final String TARGET_PLAYER_CARD = "player-card";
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
        int maxLines = creditOutro ? Integer.MAX_VALUE : maxMainLines(target, widthPx, heightPx, density, duet);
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
        if ("player-full".equals(target) || TARGET_PLAYER_CARD.equals(target)) return true;
        if (TARGET_PLAYER_META.equals(target)) return AutoCompactPlacement.metadataAllowsSecondary(cardWidthDp);
        if ("player".equals(target)) {
            return toDp(heightPx, density) >= TALL_SECONDARY_MIN_HEIGHT_DP
                    && aspectRatio(widthPx, heightPx) >= TALL_MIN_ASPECT;
        }
        return false;
    }

    /** Duet scenes need room for two sung lines; the weather card stays single-section. */
    static boolean duetAllowed(String target) {
        return "player".equals(target) || "player-full".equals(target)
                || TARGET_PLAYER_META.equals(target) || TARGET_PLAYER_CARD.equals(target);
    }

    /** Compact surfaces give the extra vertical slot to the duet partner instead of secondary rows. */
    static boolean duetKeepsSecondary(String target) {
        return "player-full".equals(target) || TARGET_PLAYER_CARD.equals(target);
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
        if (TARGET_PLAYER_CARD.equals(target)) {
            if (tall) return duet ? 3 : 5;
            if (heightDp >= 260f) return duet ? 3 : 4;
            return duet ? 2 : 3;
        }
        return 3;
    }

    static int minimumSp(String target, boolean creditOutro) {
        if (creditOutro) return AutoResponseCredit.minimumSp(target);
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
                } else if ("player-full".equals(target) || TARGET_PLAYER_CARD.equals(target)) {
                    base = Math.max(base, Math.min(MAX_SP, Math.round(hSp / 7.0f)));
                }
            }
            int heightCeiling = Math.max(minSp, Math.round(hSp * 0.45f));
            base = Math.min(base, heightCeiling);
        }
        if (TARGET_PLAYER_CARD.equals(target) && widthPx > 0) {
            float wSp = widthPx / Math.max(1f, scaledDensity);
            int widthCeiling = Math.max(minSp, Math.round(wSp * 0.17f));
            base = Math.min(base, widthCeiling);
        }
        return Math.max(minSp, Math.min(MAX_SP, base));
    }

    /** Soft optical height budget: preserves top/bottom breathing room on tall cards. */
    static int fitHeightPx(String target, int widthPx, int heightPx, float density) {
        if (heightPx <= 0) return 0;
        if (("player".equals(target) || "player-full".equals(target) || TARGET_PLAYER_CARD.equals(target))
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
        if (TARGET_PLAYER_CARD.equals(target)) {
            return Math.max(18f, Math.min(32f, mainFontSp * 0.56f));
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

    /** Visual extent (e.g. font-measured pixel width) of {@code text[start..end]} for balancing. */
    @FunctionalInterface
    interface PageExtent {
        int measure(int start, int end);
    }

    private static final int MAX_BALANCED_PAGES = 24;
    private static final int MAX_BALANCE_RETRIES = 12;
    private static final double RUNT_SHARE_OF_IDEAL = 0.42;
    // Prefer natural phrasing seams when the resulting split stays reasonably balanced:
    // CLAUSE (-0.18) wins up to ~35/65; STRONG (-0.26) wins up to ~32/68; runts still lose (>+1.0).
    private static final double CLAUSE_SEAM_BONUS = -0.18;
    private static final double STRONG_SEAM_BONUS = -0.26;
    private static final double MID_RUN_BREAK_PENALTY = 0.04;

    /** Prefer language-aware, visually balanced page breaks. Oversized tokens use grapheme cuts. */
    static List<int[]> pages(String text, BiPredicate<Integer, Integer> fits) {
        return pages(text, null, fits, null);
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
        return pages(text, groups, fits, null);
    }

    static List<int[]> pages(String text, List<DisplayLayoutGroup> groups,
                             BiPredicate<Integer, Integer> fits, PageExtent extent) {
        if (text == null || text.isEmpty()) return new ArrayList<>();
        if (fits.test(0, text.length())) {
            List<int[]> single = new ArrayList<>(1);
            single.add(new int[]{0, text.length()});
            return single;
        }

        BreakIterator lines = BreakIterator.getLineInstance(Locale.ROOT);
        BreakIterator characters = BreakIterator.getCharacterInstance(Locale.ROOT);
        lines.setText(text);
        characters.setText(text);

        List<Integer> primary = collectPrimaryBoundaries(text, lines, groups);
        FitCache fitCache = new FitCache(fits);

        // Pass 1: greedy forward scan establishes minimal feasible page count and identifies
        // any oversized token requiring grapheme-level splitting.
        List<int[]> greedy = new ArrayList<>();
        TreeSet<Integer> allCuts = new TreeSet<>(primary);
        int start = 0;
        while (start < text.length()) {
            final int from = start;
            List<Integer> available = new ArrayList<>();
            for (int boundary : primary) if (boundary > from) available.add(boundary);
            int count = largestSize(0, available.size(), n -> n == 0 || fitCache.test(from, available.get(n - 1)));
            int end;
            if (count == 0) {
                List<Integer> graphemes = new ArrayList<>();
                for (int next = characters.following(from); next != BreakIterator.DONE; next = characters.next()) {
                    graphemes.add(next);
                }
                int fitted = largestSize(0, graphemes.size(),
                        n -> n == 0 || fitCache.test(from, graphemes.get(n - 1)));
                if (fitted == 0) return new ArrayList<>();
                end = graphemes.get(fitted - 1);
                int spanEnd = nextBoundaryAfter(primary, from, text.length());
                for (int g : graphemes) {
                    if (g > spanEnd) break;
                    allCuts.add(g);
                }
            } else {
                end = available.get(count - 1);
            }
            greedy.add(new int[]{start, end});
            allCuts.add(end);
            start = end;
        }

        int pageCount = greedy.size();
        if (pageCount <= 1 || pageCount > MAX_BALANCED_PAGES) return greedy;

        int[] cuts = new int[allCuts.size()];
        int m = 0;
        for (int offset : allCuts) cuts[m++] = offset;
        int lastIdx = cuts.length - 1;

        int[] greedyIdx = new int[pageCount + 1];
        greedyIdx[0] = 0;
        for (int p = 0; p < pageCount; p++) {
            greedyIdx[p + 1] = indexOf(cuts, greedy.get(p)[1]);
            if (greedyIdx[p + 1] <= greedyIdx[p]) return greedy;
        }

        // Feasibility window [backwardStart[p], forwardEnd[p]] for each break p = 1..pageCount-1.
        int[] forwardEnd = greedyIdx.clone();
        int[] backwardStart = new int[pageCount + 1];
        backwardStart[0] = 0;
        backwardStart[pageCount] = lastIdx;
        for (int p = pageCount - 1; p >= 1; p--) {
            int endIdx = backwardStart[p + 1];
            int lo = 0, hi = endIdx - 1;
            int minStart;
            if (hi < 0 || !fitCache.test(cuts[hi], cuts[endIdx])) {
                minStart = greedyIdx[p];
            } else {
                while (lo < hi) {
                    int mid = (lo + hi) >>> 1;
                    if (fitCache.test(cuts[mid], cuts[endIdx])) hi = mid; else lo = mid + 1;
                }
                minStart = lo;
            }
            backwardStart[p] = Math.min(minStart, greedyIdx[p]);
        }

        PageExtent activeExtent = extent != null ? extent : defaultVisualExtent(text);
        double totalW = Math.max(1.0, activeExtent.measure(0, text.length()));
        double ideal = Math.max(1.0, totalW / pageCount);
        boolean preferNaturalBreaks = hasSpaceOrGroups(text, groups);
        double[] breakBias = new double[cuts.length];
        for (int c = 1; c < lastIdx; c++) {
            int pos = cuts[c];
            int seam = LyricBreakSeams.classify(text, pos);
            if (seam == LyricBreakSeams.STRONG) {
                breakBias[c] = STRONG_SEAM_BONUS;
            } else if (seam == LyricBreakSeams.CLAUSE) {
                breakBias[c] = CLAUSE_SEAM_BONUS;
            } else if (preferNaturalBreaks && !isSpaceBoundary(text, pos) && !isGroupBoundary(pos, groups)) {
                breakBias[c] = MID_RUN_BREAK_PENALTY;
            }
        }

        int[] maxReach = new int[cuts.length];
        for (int i = 0; i < cuts.length; i++) maxReach[i] = lastIdx;
        maxReach[0] = greedyIdx[1];
        Set<Long> rejectedEdges = new HashSet<>();

        // Pass 2: among minimal-page partitions, balance page widths via squared deviation from
        // the mean + runt penalty, lazily verifying candidate pages against the real fits oracle.
        for (int retry = 0; retry < MAX_BALANCE_RETRIES; retry++) {
            double[][] dp = new double[pageCount + 1][cuts.length];
            int[][] prev = new int[pageCount + 1][cuts.length];
            for (int p = 0; p <= pageCount; p++) {
                for (int j = 0; j < cuts.length; j++) {
                    dp[p][j] = Double.POSITIVE_INFINITY;
                    prev[p][j] = -1;
                }
            }
            dp[0][0] = 0.0;

            for (int p = 1; p <= pageCount; p++) {
                int jMin = (p == pageCount) ? lastIdx : Math.max(p, backwardStart[p]);
                int jMax = (p == pageCount) ? lastIdx : Math.min(lastIdx - (pageCount - p), forwardEnd[p]);
                int iMin = (p == 1) ? 0 : Math.max(p - 1, backwardStart[p - 1]);
                int iMax = (p == 1) ? 0 : Math.min(lastIdx - (pageCount - p + 1), forwardEnd[p - 1]);
                for (int j = jMin; j <= jMax; j++) {
                    double bestCost = Double.POSITIVE_INFINITY;
                    int bestPrev = -1;
                    int upperI = Math.min(j - 1, iMax);
                    for (int i = upperI; i >= iMin; i--) {
                        double prior = dp[p - 1][i];
                        if (Double.isInfinite(prior)) continue;
                        if (j > maxReach[i]) continue;
                        if (rejectedEdges.contains(edgeKey(i, j))) continue;
                        int w = activeExtent.measure(cuts[i], cuts[j]);
                        if (w <= 0) continue;
                        double cost = prior + pageCost(w, ideal, p, pageCount, breakBias[j]);
                        if (cost < bestCost) {
                            bestCost = cost;
                            bestPrev = i;
                        }
                    }
                    dp[p][j] = bestCost;
                    prev[p][j] = bestPrev;
                }
            }

            if (Double.isInfinite(dp[pageCount][lastIdx])) break;

            int[] path = new int[pageCount + 1];
            path[pageCount] = lastIdx;
            for (int p = pageCount; p >= 1; p--) {
                path[p - 1] = prev[p][path[p]];
                if (path[p - 1] < 0) return greedy;
            }

            boolean allFit = true;
            for (int p = 1; p <= pageCount; p++) {
                int u = path[p - 1], v = path[p];
                if (!fitCache.test(cuts[u], cuts[v])) {
                    allFit = false;
                    rejectedEdges.add(edgeKey(u, v));
                    if (v - u > 1) {
                        final int fromIdx = u;
                        int reach = largestSize(u, v - 1, idx -> idx == fromIdx || fitCache.test(cuts[fromIdx], cuts[idx]));
                        if (reach > u && reach < maxReach[u]) maxReach[u] = reach;
                    }
                }
            }
            if (allFit) {
                List<int[]> balanced = new ArrayList<>(pageCount);
                for (int p = 1; p <= pageCount; p++) {
                    balanced.add(new int[]{cuts[path[p - 1]], cuts[path[p]]});
                }
                return balanced;
            }
        }
        return greedy;
    }

    private static double pageCost(int width, double ideal, int page, int totalPages, double breakBias) {
        double diff = (width - ideal) / ideal;
        double cost = diff * diff;
        double runtFloor = ideal * RUNT_SHARE_OF_IDEAL;
        if (width < runtFloor) {
            double deficit = (runtFloor - width) / ideal;
            cost += 1.0 + 4.0 * deficit * deficit;
        }
        // On ties (e.g. 3+2 vs 2+3), prefer slightly fuller earlier pages.
        if (page < totalPages && width < ideal) {
            cost += 0.002 * (totalPages - page) * ((ideal - width) / ideal);
        }
        return cost + breakBias;
    }

    private static List<Integer> collectPrimaryBoundaries(String text, BreakIterator lines,
                                                          List<DisplayLayoutGroup> groups) {
        List<Integer> primary = new ArrayList<>();
        primary.add(0);
        boolean seenNonSpace = false;
        int cursor = 0;
        for (int next = lines.next(); next != BreakIterator.DONE; next = lines.next()) {
            while (cursor < next) {
                if (!isSpace(text.charAt(cursor))) seenNonSpace = true;
                cursor++;
            }
            if (next <= 0 || next >= text.length()) continue;
            if (!seenNonSpace) continue;
            if (!safeBoundary(next, groups)) continue;
            if (isMidHangulWord(text, next)) continue;
            primary.add(next);
        }
        primary.add(text.length());
        return primary;
    }

    private static int nextBoundaryAfter(List<Integer> sorted, int value, int fallback) {
        for (int boundary : sorted) if (boundary > value) return boundary;
        return fallback;
    }

    private static int indexOf(int[] sorted, int value) {
        int lo = 0, hi = sorted.length - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (sorted[mid] == value) return mid;
            if (sorted[mid] < value) lo = mid + 1; else hi = mid - 1;
        }
        return -1;
    }

    private static long edgeKey(int u, int v) {
        return (((long) u) << 32) | (v & 0xffffffffL);
    }

    private static final class FitCache {
        private final BiPredicate<Integer, Integer> delegate;
        private final Map<Long, Boolean> memo = new HashMap<>();

        FitCache(BiPredicate<Integer, Integer> delegate) { this.delegate = delegate; }

        boolean test(int start, int end) {
            long key = edgeKey(start, end);
            Boolean cached = memo.get(key);
            if (cached != null) return cached;
            boolean value = delegate.test(start, end);
            memo.put(key, value);
            return value;
        }
    }

    private static PageExtent defaultVisualExtent(String text) {
        int[] prefix = new int[text.length() + 1];
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            int count = Character.charCount(cp);
            int weight = codePointVisualWeight(cp);
            prefix[i + 1] = prefix[i] + weight;
            if (count == 2) prefix[i + 2] = prefix[i + 1];
            i += count;
        }
        return (start, end) -> {
            int from = Math.max(0, start), to = Math.min(text.length(), end);
            while (from < to && isSpace(text.charAt(from))) from++;
            while (to > from && isSpace(text.charAt(to - 1))) to--;
            return to <= from ? 0 : prefix[to] - prefix[from];
        };
    }

    private static int codePointVisualWeight(int cp) {
        if (Character.isWhitespace(cp) || Character.isSpaceChar(cp)) return 6;
        int type = Character.getType(cp);
        if (type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK || type == Character.FORMAT) {
            return 0;
        }
        if (isWideCodePoint(cp)) return 20;
        return 10;
    }

    static boolean isWideCodePoint(int cp) {
        return cp >= 0x1100 && cp <= 0x115F
                || cp >= 0x2E80 && cp <= 0xA4CF
                || cp >= 0xAC00 && cp <= 0xD7A3
                || cp >= 0xF900 && cp <= 0xFAFF
                || cp >= 0xFE10 && cp <= 0xFE6F
                || cp >= 0xFF00 && cp <= 0xFF60
                || cp >= 0xFFE0 && cp <= 0xFFE6
                || cp >= 0x1F300 && cp <= 0x1FAFF
                || cp >= 0x20000 && cp <= 0x2FFFD;
    }

    /** Korean is space-separated, so keep Hangul words intact unless a single word overflows a page. */
    private static boolean isMidHangulWord(String text, int offset) {
        return offset > 0 && offset < text.length()
                && isHangulSyllable(text.charAt(offset - 1))
                && isHangulSyllable(text.charAt(offset));
    }

    private static boolean isHangulSyllable(char c) {
        return c >= 0xAC00 && c <= 0xD7A3;
    }

    static boolean isSpace(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c);
    }

    private static boolean isSpaceBoundary(String text, int pos) {
        return (pos > 0 && isSpace(text.charAt(pos - 1)))
                || (pos < text.length() && isSpace(text.charAt(pos)));
    }

    private static boolean isGroupBoundary(int pos, List<DisplayLayoutGroup> groups) {
        if (groups == null) return false;
        for (DisplayLayoutGroup group : groups) {
            if (group.start == pos || group.end == pos) return true;
        }
        return false;
    }

    private static boolean hasSpaceOrGroups(String text, List<DisplayLayoutGroup> groups) {
        if (groups != null && !groups.isEmpty()) return true;
        for (int i = 0; i < text.length(); i++) if (isSpace(text.charAt(i))) return true;
        return false;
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
