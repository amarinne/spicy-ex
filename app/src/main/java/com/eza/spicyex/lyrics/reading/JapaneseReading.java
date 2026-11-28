package com.eza.spicyex.lyrics.reading;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Immutable Japanese reading analysis result (romaji, furigana ruby spans, and analysis groups). */
public final class JapaneseReading {
    public static final class FuriganaSegment {
        public final int start;
        public final int end;
        public final String reading;

        public FuriganaSegment(int start, int end, String reading) {
            this.start = start;
            this.end = end;
            this.reading = reading == null ? "" : reading;
        }
    }

    /** One finalized-analysis romaji unit spanning [start, end) of sourceText. */
    public static final class ReadingGroup {
        public final int start;
        public final int end;
        public final String romaji;

        public ReadingGroup(int start, int end, String romaji) {
            this.start = start;
            this.end = end;
            this.romaji = romaji == null ? "" : romaji;
        }
    }

    public final String sourceText;
    public final String romaji;
    public final List<FuriganaSegment> furigana;
    /** Finalized analysis groups; timing projection consumes these instead of retokenizing. */
    public final List<ReadingGroup> groups;
    public final JapaneseReadingPolicyModels.ReadingContext readingContext;
    public final List<JapaneseReadingPolicyModels.ReadingDecision> readingDecisions;
    public final List<String> diagnostics;

    public JapaneseReading(String sourceText, String romaji, List<FuriganaSegment> furigana) {
        this(sourceText, romaji, furigana, null);
    }

    public JapaneseReading(String sourceText, String romaji, List<FuriganaSegment> furigana,
                           List<ReadingGroup> groups) {
        this(sourceText, romaji, furigana, groups, null, null, null);
    }

    public JapaneseReading(String sourceText, String romaji, List<FuriganaSegment> furigana,
                           List<ReadingGroup> groups,
                           JapaneseReadingPolicyModels.ReadingContext readingContext,
                           List<JapaneseReadingPolicyModels.ReadingDecision> readingDecisions,
                           List<String> diagnostics) {
        this.sourceText = sourceText == null ? "" : sourceText;
        this.romaji = romaji == null ? "" : romaji;
        this.furigana = immutableCopy(furigana);
        this.groups = immutableCopy(groups);
        this.readingContext = readingContext == null
                ? JapaneseReadingPolicyModels.ReadingContext.empty(this.sourceText) : readingContext;
        this.readingDecisions = immutableCopy(readingDecisions);
        this.diagnostics = immutableCopy(diagnostics);
    }

    private static <T> List<T> immutableCopy(List<T> values) {
        if (values == null || values.isEmpty()) return Collections.emptyList();
        return Collections.unmodifiableList(new ArrayList<>(values));
    }
}
