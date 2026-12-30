package com.eza.spicyex.lyrics;

import static com.eza.spicyex.lyrics.LyricUtils.cleanInvisibles;
import static com.eza.spicyex.lyrics.LyricUtils.isBlank;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * LRC time tags. One line may carry several timestamps ("[00:20.50][01:02.25]Chorus"), one per
 * repeat, and enhanced files add inline word tags ("&lt;00:20.50&gt;"). Neither is lyric text.
 */
public final class LrcTimestamps {
    /** Groups: minutes, seconds, fraction, rest of the line. */
    public static final Pattern LINE = Pattern.compile(
            "^\\[(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?\\]\\s*(.*)$");
    private static final Pattern WORD_TAG = Pattern.compile("<\\d{1,3}:\\d{2}(?:[.:]\\d{1,3})?>");

    private LrcTimestamps() { }

    /** One timed row; {@code text} is cleaned and holds no time tags. */
    public static final class Row {
        public final long startMs;
        public final String text;

        Row(long startMs, String text) {
            this.startMs = startMs;
            this.text = text;
        }
    }

    /** Timed rows of an LRC block, with repeats expanded into song order. */
    public static List<Row> rows(String lrc) {
        List<Row> rows = new ArrayList<>();
        boolean repeated = false;
        for (String rawLine : lrc.split("\\r?\\n")) {
            List<Long> starts = new ArrayList<>(1);
            String text = strip(cleanInvisibles(rawLine), starts);
            for (long startMs : starts) rows.add(new Row(startMs, text));
            repeated |= starts.size() > 1;
        }
        // Without repeats the authored order stands.
        if (repeated) rows.sort(Comparator.comparingLong(row -> row.startMs));
        return rows;
    }

    /**
     * Repairs a line-timed document stored before repeats were expanded: its rows still show the
     * leftover tags and miss every repeat. Clean documents are untouched.
     */
    public static void repairStored(LyricsDocument doc) {
        if (doc == null || !("lrclib".equals(doc.fetchSource) || ProviderTimingPolicy.appliesTo(doc))) return;
        boolean tagged = false;
        for (LyricsLine line : doc.lines) tagged |= hasTags(line);
        if (!tagged) return;
        List<LyricsLine> rows = new ArrayList<>(doc.lines.size());
        for (LyricsLine line : doc.lines) {
            if (line == null) continue;
            if (!hasTags(line)) {
                rows.add(line);
                continue;
            }
            List<Long> starts = new ArrayList<>();
            starts.add(line.startMs);
            String text = strip(line.text, starts);
            String translated = strip(LyricUtils.safe(line.providerTranslatedText), new ArrayList<>());
            long duration = line.endMs - line.startMs;
            for (long startMs : starts) {
                // Timing validation drops a whole song for one row past the track's end.
                if (doc.durationMs > 0 && startMs >= doc.durationMs) continue;
                LyricsLine row = LyricsLine.copyOf(line);
                row.text = text;
                row.providerTranslatedText = translated;
                row.startMs = startMs;
                // Zero leaves an unknown end to the timing policy, as a fresh parse does.
                row.endMs = duration <= 0 ? 0 : startMs + duration;
                if (doc.durationMs > 0) row.endMs = Math.min(row.endMs, doc.durationMs);
                rows.add(row);
            }
        }
        rows.sort(Comparator.comparingLong(row -> row.startMs));
        doc.lines.clear();
        LyricsLine previous = null;
        for (LyricsLine row : rows) {
            if (previous != null && previous.endMs > row.startMs && row.startMs > previous.startMs) {
                previous.endMs = row.startMs;
            }
            // An empty timestamp only ends the line before it.
            if (isBlank(row.text)) continue;
            doc.lines.add(row);
            previous = row;
        }
    }

    private static boolean hasTags(LyricsLine line) {
        if (line == null || line.interlude || !line.syllables.isEmpty() || line.text == null) return false;
        return LINE.matcher(line.text).matches()
                || line.text.indexOf('<') >= 0 && WORD_TAG.matcher(line.text).find();
    }

    /** Collects leading timestamps into {@code starts} and returns the text without any tag. */
    private static String strip(String line, List<Long> starts) {
        String rest = line;
        for (Matcher tag = LINE.matcher(rest); tag.matches(); tag = LINE.matcher(rest)) {
            starts.add(startMs(tag));
            rest = tag.group(4);
        }
        return cleanInvisibles(rest.indexOf('<') < 0 ? rest : WORD_TAG.matcher(rest).replaceAll(""));
    }

    private static long startMs(Matcher tag) {
        String fraction = tag.group(3);
        long millis = fraction == null ? 0 : Long.parseLong((fraction + "000").substring(0, 3));
        return Long.parseLong(tag.group(1)) * 60000 + Long.parseLong(tag.group(2)) * 1000 + millis;
    }
}
