package com.eza.spicyex.lyrics;

import com.eza.spicyex.lyrics.reading.JapaneseReading;

import java.util.ArrayList;
import java.util.List;
import com.eza.spicyex.lyrics.reading.ReadingModels.RenderPlan;

/**
 * One renderer row produced by {@link LyricTimeline#applySyncedRows(LyricsDocument)}: a lead
 * vocal, a background vocal, or a synthesized interlude dot row.
 *
 * {@code startMs}/{@code endMs} define the row's ACTIVE window (endMs may be extended into a
 * short gap so the highlight carries to the next line); the karaoke fill should use the source
 * line's own end time — see {@link LyricTimeline#fillEndMs(AppliedLine)}.
 */
public class AppliedLine {
    public String text = "";
    public String romanizedText = "";
    public String translatedText = "";
    public boolean translationAiPending;
    public JapaneseReading japaneseReading;
    public RenderPlan readingRenderPlan;
    /** Finalized display groups supplied by a cross-process render adapter, or null for local analysis. */
    public List<DisplayLayoutGroup> displayLayoutGroups;
    public final List<SyllableSegment> words = new ArrayList<>();
    // True when `words` were synthesised from the line text (sentence-synced line) purely to attach
    // per-word transliteration — not real word-level timing. Lets us drop them if the setting is off.
    public boolean syntheticWords;
    public LyricsLine sourceLine;
    /** Source timing and code-point range for a cropped display page. Timestamps stay authored. */
    public AppliedLine gradientSource;
    public int gradientStartCp;
    public int gradientEndCp;
    /** Smooths the sentence wave between authored word anchors without changing their timestamps. */
    public boolean smoothSentenceGradient;
    public long startMs;
    public long endMs;
    public long totalMs;
    public boolean dotLine;
    public boolean bgLine;
    public boolean oppositeAligned;

    /** Renderer-owned state slots stored directly to avoid WeakHashMap lookups every frame. */
    public transient Object renderState;
    public transient Object animationState;

    /** Memo for {@link #isShortText(int)}: the exact {@code text} instance it was measured from,
     *  so a line whose text is replaced during secondary processing re-measures itself. */
    private String shortTextKey;
    private int shortTextLimit = -1;
    private boolean shortText;

    /**
     * Whether this row's text is at most {@code limitCodePoints} code points long.
     *
     * <p>Memoised because the blur curve asks this of every mounted row on every frame, and
     * {@code codePointCount} walks the whole string each time - a few thousand needless character
     * scans a second on the exact path that has to stay inside the frame budget.
     */
    public boolean isShortText(int limitCodePoints) {
        String current = text == null ? "" : text;
        if (shortTextKey == current && shortTextLimit == limitCodePoints) return shortText;
        shortTextKey = current;
        shortTextLimit = limitCodePoints;
        shortText = current.codePointCount(0, current.length()) <= limitCodePoints;
        return shortText;
    }

    /** Background vocals share a lead sourceLine for timing, but not its language evidence. */
    public com.eza.spicyex.lyrics.DetectionResult effectiveDetection() {
        return bgLine || sourceLine == null ? null : sourceLine.detection;
    }
}
