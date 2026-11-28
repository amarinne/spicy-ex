package com.eza.spicyex.lyrics;

import com.eza.spicyex.lyrics.reading.JapaneseReading;

import java.util.ArrayList;
import java.util.List;
import com.eza.spicyex.lyrics.reading.ReadingModels.RenderPlan;

/** One parsed lyric line (vocal or interlude marker), before row planning. */
public class LyricsLine {
    public String text = "";
    public String romanizedText = "";
    public String translatedText = "";
    public String providerTranslatedText = "";
    public String providerTranslationLanguage = "";
    public JapaneseReading japaneseReading;
    public RenderPlan readingRenderPlan;
    public List<SyllableSegment> syllables = new ArrayList<>();
    public List<BackgroundLine> backgroundLines = new ArrayList<>();
    public String chineseMode = "";
    public long startMs;
    public long endMs;
    public boolean interlude;
    public boolean oppositeAligned;
    /**
     * True while an AI translation is running and this row still shows a placeholder (the Google
     * preview or older output) that the run has not replaced yet. Display state only.
     */
    public boolean translationAiPending;
    /**
     * Session-owned detection for this canonical row, shared by both render surfaces.
     *
     * <p>Display/pipeline input only: it is not canonical text and never persisted on the
     * document. {@link LyricsDocument#copyOf} carries it so worker snapshots gate on the same
     * result without re-running a detector.
     */
    public DetectionResult detection;

    public static LyricsLine copyOf(LyricsLine source) {
        if (source == null) return null;
        LyricsLine copy = new LyricsLine();
        copy.text = LyricUtils.safe(source.text);
        copy.romanizedText = LyricUtils.safe(source.romanizedText);
        copy.translatedText = LyricUtils.safe(source.translatedText);
        copy.providerTranslatedText = LyricUtils.safe(source.providerTranslatedText);
        copy.providerTranslationLanguage = LyricUtils.safe(source.providerTranslationLanguage);
        copy.japaneseReading = source.japaneseReading;
        copy.readingRenderPlan = source.readingRenderPlan;
        copy.chineseMode = LyricUtils.safe(source.chineseMode);
        copy.detection = source.detection;
        copy.startMs = source.startMs;
        copy.endMs = source.endMs;
        copy.interlude = source.interlude;
        copy.oppositeAligned = source.oppositeAligned;
        copy.translationAiPending = source.translationAiPending;
        for (SyllableSegment seg : source.syllables) copy.syllables.add(SyllableSegment.copyOf(seg));
        for (BackgroundLine bg : source.backgroundLines) copy.backgroundLines.add(BackgroundLine.copyOf(bg));
        return copy;
    }
}
