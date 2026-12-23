package com.eza.spicyex.auto;

import com.eza.spicyex.lyrics.LyricsDocument;
import com.eza.spicyex.lyrics.SpicyOrgPolicy;
import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.function.BiPredicate;

/** Response credit uses the current document and its original retention clock. */
public final class AutoResponseCredit {
    static final int PREFERRED_MIN_SP = 20;
    static final int PREFERRED_MAX_SP = 24;
    static final int COMPACT_META_MIN_SP = 14;
    static final int STANDARD_MIN_SP = 16;

    private AutoResponseCredit() { }

    public static boolean documentAllowed(LyricsDocument document, long nowMs) {
        return document != null && !SpicyOrgPolicy.expires(document, nowMs);
    }

    public static boolean packetAllowed(boolean orgSource, long fetchedAtMs, long nowMs) {
        return !orgSource || !SpicyOrgPolicy.expiredAt(fetchedAtMs, nowMs);
    }

    public static boolean outro(boolean synced, long lastVocalEndMs, long positionMs, boolean hasCredit) {
        return com.eza.spicyex.lyrics.render.ResponseCreditOutro.outro(synced, lastVocalEndMs, positionMs, hasCredit);
    }

    /** The bounded credit episode, including its hold and visible window. */
    public static boolean outroWindow(boolean synced, long lastVocalEndMs, long positionMs, boolean hasCredit) {
        long start = lastVocalEndMs + com.eza.spicyex.lyrics.render.ResponseCreditOutro.HOLD_MS;
        return hasCredit && synced && lastVocalEndMs > 0 && positionMs >= start
                && positionMs < start + com.eza.spicyex.lyrics.render.ResponseCreditOutro.VISIBLE_MS;
    }

    public static boolean hasCredit(String writers, java.util.List<String> labels) {
        return writers != null && !writers.trim().isEmpty() || labels != null && !labels.isEmpty();
    }

    /** Auto uses plain text because its credit surface does not accept interactions. */
    public static String text(String writers, java.util.List<String> labels, String separator) {
        StringBuilder text = new StringBuilder();
        if (writers != null && !writers.trim().isEmpty()) text.append("Written by: ").append(writers.trim());
        if (labels != null) for (int i = 0; i < labels.size(); i++) {
            if (text.length() > 0) text.append(i <= 1 ? separator : ", ");
            text.append(labels.get(i));
        }
        return text.toString();
    }

    /** Target credit font size when the entire credit fits on one screen. */
    static float preferredSp(float secondaryTextSp) {
        return Math.max(PREFERRED_MIN_SP, Math.min(PREFERRED_MAX_SP, secondaryTextSp));
    }

    /** Minimum legible credit size before paginating across the outro episode. */
    static int minimumSp(String target) {
        return AutoSurfaceFit.TARGET_PLAYER_META.equals(target) ? COMPACT_META_MIN_SP : STANDARD_MIN_SP;
    }

    /** Active credit page index evenly paced across the bounded outro episode. */
    static int pageIndex(int pageCount, long elapsedMs, long totalDurationMs) {
        if (pageCount <= 1 || elapsedMs <= 0L || totalDurationMs <= 0L) return 0;
        if (elapsedMs >= totalDurationMs) return pageCount - 1;
        if (totalDurationMs <= Long.MAX_VALUE / pageCount) {
            return Math.min(pageCount - 1, (int) ((elapsedMs * pageCount) / totalDurationMs));
        }
        return Math.min(pageCount - 1, (int) (pageCount * (elapsedMs / (double) totalDurationMs)));
    }

    /**
     * Split long credits into trimmed pages that fit the target bounds. Prefers newline block
     * boundaries, then comma/separator boundaries within long writer lists, then word and grapheme
     * boundaries. Balances the final two pages whenever doing so does not add a page.
     */
    static List<int[]> pages(String text, BiPredicate<Integer, Integer> fits) {
        if (text == null || text.isEmpty() || fits == null) return Collections.emptyList();
        int textEnd = trimEnd(text, 0, text.length());
        int start = skipWhitespace(text, 0, textEnd);
        if (start >= textEnd) return Collections.emptyList();
        if (fits.test(start, textEnd)) {
            return Collections.singletonList(new int[]{start, textEnd});
        }

        BreakIterator lineBreaks = BreakIterator.getLineInstance(Locale.ROOT);
        BreakIterator charBreaks = BreakIterator.getCharacterInstance(Locale.ROOT);
        lineBreaks.setText(text);
        charBreaks.setText(text);
        List<Integer> lineBoundaries = new ArrayList<>();
        for (int next = lineBreaks.first(); next != BreakIterator.DONE; next = lineBreaks.next()) {
            lineBoundaries.add(next);
        }

        List<int[]> result = new ArrayList<>();
        while (start < textEnd) {
            if (fits.test(start, textEnd)) {
                result.add(new int[]{start, textEnd});
                break;
            }
            int end = pickPageEnd(text, start, textEnd, lineBoundaries, charBreaks, fits);
            if (end <= start) return Collections.emptyList();
            int trimmedEnd = trimEnd(text, start, end);
            if (trimmedEnd <= start) return Collections.emptyList();
            result.add(new int[]{start, trimmedEnd});
            start = skipWhitespace(text, end, textEnd);
        }
        return result;
    }

    private static int pickPageEnd(String text, int start, int textEnd, List<Integer> lineBoundaries,
                                   BreakIterator charBreaks, BiPredicate<Integer, Integer> fits) {
        List<Integer> newlines = new ArrayList<>();
        for (int i = start; i < textEnd; i++) {
            if (text.charAt(i) == '\n' && trimEnd(text, start, i) > start) {
                newlines.add(i);
            }
        }
        int chosen = chooseCandidate(text, start, textEnd, newlines, fits, true);
        if (chosen > start) return chosen;

        int paraEnd = text.indexOf('\n', start);
        if (paraEnd < 0 || paraEnd > textEnd) paraEnd = textEnd;
        List<Integer> separators = new ArrayList<>();
        for (int i = start; i < paraEnd; i++) {
            if (isCreditSeparator(text.charAt(i)) && i + 1 < textEnd
                    && trimEnd(text, start, i + 1) > start) {
                separators.add(i + 1);
            }
        }
        chosen = chooseCandidate(text, start, textEnd, separators, fits, true);
        if (chosen > start) return chosen;

        List<Integer> words = new ArrayList<>();
        for (int boundary : lineBoundaries) {
            if (boundary > start && boundary < textEnd && trimEnd(text, start, boundary) > start) {
                words.add(boundary);
            }
        }
        chosen = chooseCandidate(text, start, textEnd, words, fits, true);
        if (chosen > start) return chosen;

        List<Integer> graphemes = new ArrayList<>();
        for (int next = charBreaks.following(start); next != BreakIterator.DONE && next < textEnd;
             next = charBreaks.next()) {
            if (trimEnd(text, start, next) > start) graphemes.add(next);
        }
        return chooseCandidate(text, start, textEnd, graphemes, fits, false);
    }

    private static int chooseCandidate(String text, int start, int textEnd, List<Integer> candidates,
                                       BiPredicate<Integer, Integer> fits, boolean balanceFinalPair) {
        if (candidates.isEmpty()) return -1;
        int count = AutoSurfaceFit.largestSize(0, candidates.size(),
                n -> n == 0 || fits.test(start, trimEnd(text, start, candidates.get(n - 1))));
        if (count <= 0) return -1;
        int bestIndex = count - 1;
        if (balanceFinalPair && bestIndex > 0) {
            int raw = candidates.get(bestIndex);
            int nextStart = skipWhitespace(text, raw, textEnd);
            if (nextStart < textEnd && fits.test(nextStart, textEnd)) {
                int bestDiff = Math.abs((trimEnd(text, start, raw) - start) - (textEnd - nextStart));
                for (int i = bestIndex - 1; i >= 0; i--) {
                    int candidate = candidates.get(i);
                    int candidateNext = skipWhitespace(text, candidate, textEnd);
                    if (candidateNext >= textEnd || !fits.test(candidateNext, textEnd)) break;
                    int diff = Math.abs((trimEnd(text, start, candidate) - start) - (textEnd - candidateNext));
                    if (diff < bestDiff) {
                        bestDiff = diff;
                        bestIndex = i;
                    }
                }
            }
        }
        return candidates.get(bestIndex);
    }

    private static boolean isCreditSeparator(char c) {
        return c == ',' || c == '·' || c == ';' || c == '\u3001' || c == '\uff0c';
    }

    private static int skipWhitespace(String text, int from, int limit) {
        int i = from;
        while (i < limit && isWhitespace(text.charAt(i))) i++;
        return i;
    }

    private static int trimEnd(String text, int start, int end) {
        int i = end;
        while (i > start && isWhitespace(text.charAt(i - 1))) i--;
        return i;
    }

    private static boolean isWhitespace(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c);
    }

    /** One host-owned clock survives packet refreshes and view replacement for an outro episode. */
    public static final class Window extends com.eza.spicyex.lyrics.render.ResponseCreditOutro.Window { }
}
