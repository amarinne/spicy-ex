package com.eza.spicyex.lyrics;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Pure lyric timing normalization and provider-timing validation (no Android or view dependencies).
 * Rejects unusable QQ/NetEase timing instead of changing sung word timestamps.
 */
public final class ProviderTimingPolicy {
    /** Gaps at least this long are instrumental interludes and get a dot row. */
    public static final long INTERLUDE_SHOW_THRESHOLD_MS = 3000;
    /** Fallback duration for a vocal line whose real end time is unknown. */
    public static final long DEFAULT_LINE_DURATION_MS = 3500;

    private ProviderTimingPolicy() {}

    /**
     * True for Spotify-native documents, whose timing is approximate: a gap between lines is
     * not an instrumental break. Gap synthesis never applies to these — no dot row is built
     * from a gap and a vocal row holds until the next line starts. Authored interlude markers
     * still render.
     */
    public static boolean isSpotifyNativeSource(LyricsDocument doc) {
        if (doc == null) return false;
        String hay = (LyricUtils.safe(doc.fetchSource) + " " + LyricUtils.safe(doc.provider)
                + " " + LyricUtils.safe(doc.selectedSource)).toLowerCase(Locale.ROOT);
        return hay.contains("spotify") || hay.contains("native") || hay.contains("musixmatch");
    }

    /** Spread synthetic static-lyrics timings across the track instead of a fixed cadence. */
    public static void rebalanceStaticTimings(LyricsDocument doc) {
        if (doc == null || !"Static".equalsIgnoreCase(doc.type) || doc.lines.isEmpty()) return;
        long interval = DEFAULT_LINE_DURATION_MS;
        if (doc.durationMs > 30000) {
            interval = Math.max(1800, Math.min(6000, doc.durationMs / Math.max(1, doc.lines.size())));
        }
        for (int i = 0; i < doc.lines.size(); i++) {
            LyricsLine line = doc.lines.get(i);
            line.startMs = i * interval;
            line.endMs = (i + 1) * interval;
        }
    }

    /** Fill end times for sources that only carry start times (LRCLIB, Spotify native lines). */
    public static void fillMissingEndTimes(List<LyricsLine> lines) {
        fillMissingEndTimes(lines, false);
    }

    /** Document form: Spotify-native sources hold every gap (see {@link #isSpotifyNativeSource}). */
    public static void fillMissingEndTimes(LyricsDocument doc) {
        if (doc == null) return;
        fillMissingEndTimes(doc.lines, isSpotifyNativeSource(doc));
    }

    public static void fillMissingEndTimes(List<LyricsLine> lines, boolean holdGaps) {
        if (lines == null) return;
        for (int i = 0; i < lines.size(); i++) {
            LyricsLine line = lines.get(i);
            if (line == null || line.endMs > line.startMs) continue;
            long next = 0;
            for (int j = i + 1; j < lines.size(); j++) {
                LyricsLine candidate = lines.get(j);
                if (candidate != null && candidate.startMs > line.startMs) {
                    next = candidate.startMs;
                    break;
                }
            }
            if (next > line.startMs) {
                long gap = next - line.startMs;
                if (line.interlude || holdGaps || gap < INTERLUDE_SHOW_THRESHOLD_MS) {
                    line.endMs = next;
                } else {
                    line.endMs = line.startMs + DEFAULT_LINE_DURATION_MS;
                }
            } else {
                line.endMs = line.startMs + DEFAULT_LINE_DURATION_MS;
            }
        }
    }

    /** Extend a vocal row's active end to the next start when the gap is small. */
    public static long resolveAppliedEndMs(long endMs, long nextStartMs) {
        return resolveAppliedEndMs(endMs, nextStartMs, false);
    }

    /**
     * Holding variant for approximate sources: the row stays active until the next line starts,
     * however long the gap, instead of dropping to "no active row" past the threshold.
     */
    public static long resolveAppliedEndMs(long endMs, long nextStartMs, boolean holdGaps) {
        if (nextStartMs <= endMs) return endMs;
        if (holdGaps) return nextStartMs;
        long gap = nextStartMs - endMs;
        if (gap < INTERLUDE_SHOW_THRESHOLD_MS) return nextStartMs;
        return endMs;
    }

    public static int firstNonInterludeIndex(List<LyricsLine> lines) {
        return nextNonInterludeIndex(lines, 0);
    }

    public static int nextNonInterludeIndex(List<LyricsLine> lines, int start) {
        if (lines == null) return -1;
        for (int i = Math.max(0, start); i < lines.size(); i++) {
            LyricsLine line = lines.get(i);
            if (line != null && !line.interlude) return i;
        }
        return -1;
    }

    public static boolean appliesTo(LyricsDocument doc) {
        if (doc == null) return false;
        String source = LyricUtils.safe(doc.fetchSource);
        return "netease".equals(source) || "qq_music".equals(source);
    }

    /** Also repairs the one-millisecond punctuation tokens in older normalized candidates. */
    public static boolean normalizeAndValidate(LyricsDocument doc) {
        if (doc == null) return false;
        List<LyricsLine> inferredEnds = new ArrayList<>();
        for (LyricsLine line : doc.lines) {
            if (line.startMs < 0 || line.endMs < 0
                    || (line.endMs > 0 && line.endMs <= line.startMs)) return false;
            if (!line.syllables.isEmpty() && line.endMs <= line.startMs) return false;
            for (SyllableSegment word : line.syllables) {
                if (word.startMs < 0 || word.endMs < word.startMs) return false;
            }
            if (line.syllables.isEmpty() && line.endMs == 0) inferredEnds.add(line);
        }
        fillMissingEndTimes(doc);
        // LRC has no authored end. Limit only its inferred display lifetime to the track.
        if (doc.durationMs > 0) {
            for (LyricsLine line : inferredEnds) line.endMs = Math.min(line.endMs, doc.durationMs);
        }
        for (LyricsLine line : doc.lines) attachUntimedPunctuation(line);
        for (int i = 0; i < doc.lines.size(); i++) {
            LyricsLine line = doc.lines.get(i);
            if (line.interlude) continue;
            if (doc.durationMs > 0 && (line.startMs >= doc.durationMs
                    || line.endMs > doc.durationMs)) return false;
            long nextStartMs = 0;
            for (int j = i + 1; j < doc.lines.size(); j++) {
                if (!doc.lines.get(j).interlude) {
                    nextStartMs = doc.lines.get(j).startMs;
                    break;
                }
            }
            long activeEndMs = resolveAppliedEndMs(line.endMs, nextStartMs);
            for (SyllableSegment word : line.syllables) {
                if (word.startMs < line.startMs || word.endMs <= word.startMs
                        || word.endMs > activeEndMs
                        || (doc.durationMs > 0 && word.endMs > doc.durationMs)) return false;
            }
        }
        return true;
    }

    private static void attachUntimedPunctuation(LyricsLine line) {
        List<SyllableSegment> words = line.syllables;
        boolean changed = false;
        for (int i = 0; i < words.size(); i++) {
            SyllableSegment mark = words.get(i);
            if (mark.endMs - mark.startMs > 1 || !punctuationOnly(mark.text)) continue;
            boolean opening = Character.getType(mark.text.codePointAt(0)) == Character.START_PUNCTUATION
                    || Character.getType(mark.text.codePointAt(0)) == Character.INITIAL_QUOTE_PUNCTUATION;
            int owner = opening || i == 0 ? i + 1 : i - 1;
            if (owner >= words.size()) owner = i - 1;
            if (owner < 0) continue;
            SyllableSegment timed = words.get(owner);
            String authoredMark = sourceText(mark);
            String authoredOwner = sourceText(timed);
            if (owner > i) {
                timed.text = mark.text + timed.text;
                timed.sourceText = authoredMark + authoredOwner;
            } else {
                timed.text += mark.text;
                timed.sourceText = authoredOwner + authoredMark;
            }
            words.remove(i--);
            changed = true;
        }
        if (changed && !words.isEmpty()) {
            line.text = SyllableCanonicalizer.displayText(SyllableCanonicalizer.canonicalize(
                    "provider-" + line.startMs, line.text, words), words);
        }
    }

    private static String sourceText(SyllableSegment word) {
        return word.sourceText == null || word.sourceText.isEmpty() ? word.text : word.sourceText;
    }

    private static boolean punctuationOnly(String text) {
        if (text == null || text.isEmpty()) return false;
        return text.codePoints().allMatch(cp -> {
            int type = Character.getType(cp);
            return type == Character.CONNECTOR_PUNCTUATION || type == Character.DASH_PUNCTUATION
                    || type == Character.START_PUNCTUATION || type == Character.END_PUNCTUATION
                    || type == Character.INITIAL_QUOTE_PUNCTUATION
                    || type == Character.FINAL_QUOTE_PUNCTUATION || type == Character.OTHER_PUNCTUATION;
        });
    }
}
