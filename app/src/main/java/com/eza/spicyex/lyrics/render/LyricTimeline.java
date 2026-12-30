package com.eza.spicyex.lyrics.render;

import com.eza.spicyex.lyrics.AppliedLine;
import com.eza.spicyex.lyrics.BackgroundLine;
import com.eza.spicyex.lyrics.ChineseCharacterForm;
import com.eza.spicyex.lyrics.LyricUtils;
import com.eza.spicyex.lyrics.LyricsDocument;
import com.eza.spicyex.lyrics.LyricsLine;
import com.eza.spicyex.lyrics.ProviderTimingPolicy;
import com.eza.spicyex.lyrics.SyllableSegment;

import java.util.List;

import com.eza.spicyex.lyrics.session.LyricsSourcePolicy;
import com.eza.spicyex.lyrics.language.ChineseCharacterConverter;
import com.eza.spicyex.lyrics.language.ReadingLanguagePolicy;
import com.eza.spicyex.lyrics.reading.ReadingModels.CanonicalSpanMapping;

/**
 * Pure timing normalization and renderer row planning, extracted from the native Spicy hook so
 * the logic is unit-testable. No Android types, no I/O.
 *
 * Pipeline: source adapters parse {@link LyricsLine}s -> {@link #rebalanceStaticTimings} +
 * {@link #fillMissingEndTimes} normalize timing -> {@link #applySyncedRows} plans
 * {@link AppliedLine} rows (vocals, background vocals, interlude dot rows) -> the renderer
 * mounts/animates rows and asks {@link #findPrimaryActiveRow}/{@link #isRowActiveAt} per frame.
 */
public final class LyricTimeline {

    /** Dot rows fade out this long before their window ends (pre-hide, Spicy parity). */
    public static final long PRE_HIDDEN_DOT_LINE_MS = 500;
    /** Gaps at least this long are instrumental interludes and get a dot row. */
    public static final long INTERLUDE_SHOW_THRESHOLD_MS = ProviderTimingPolicy.INTERLUDE_SHOW_THRESHOLD_MS;
    /** Fallback duration for a vocal line whose real end time is unknown. */
    public static final long DEFAULT_LINE_DURATION_MS = ProviderTimingPolicy.DEFAULT_LINE_DURATION_MS;

    private LyricTimeline() {
    }

    public static boolean isSpotifyNativeSource(LyricsDocument doc) {
        return ProviderTimingPolicy.isSpotifyNativeSource(doc);
    }

    public static void rebalanceStaticTimings(LyricsDocument doc) {
        ProviderTimingPolicy.rebalanceStaticTimings(doc);
    }

    public static void fillMissingEndTimes(List<LyricsLine> lines) {
        ProviderTimingPolicy.fillMissingEndTimes(lines);
    }

    public static void fillMissingEndTimes(LyricsDocument doc) {
        ProviderTimingPolicy.fillMissingEndTimes(doc);
    }

    static void fillMissingEndTimes(List<LyricsLine> lines, boolean holdGaps) {
        ProviderTimingPolicy.fillMissingEndTimes(lines, holdGaps);
    }

    /** Rebuild {@code doc.appliedLines} (the renderer row plan) from {@code doc.lines}. */
    public static void applySyncedRows(LyricsDocument doc) {
        if (doc == null) return;
        doc.appliedLines.clear();
        if (doc.lines == null || doc.lines.isEmpty()) return;
        if (doc.appliedLines instanceof java.util.ArrayList) {
            ((java.util.ArrayList<AppliedLine>) doc.appliedLines).ensureCapacity(doc.lines.size() + 4);
        }

        if (LyricsSourcePolicy.isSynced(doc.type)) {
            applyTimedRows(doc);
        } else {
            for (LyricsLine line : doc.lines) {
                if (line == null) continue;
                doc.appliedLines.add(createAppliedVocalRow(doc, line, line.startMs, line.endMs));
                for (BackgroundLine bg : line.backgroundLines) {
                    if (bg != null) doc.appliedLines.add(createAppliedBackgroundRow(doc, line, bg));
                }
            }
        }
        indexAppliedTimeline(doc.appliedLines);
    }

    private static void indexAppliedTimeline(List<AppliedLine> rows) {
        int n = rows.size();
        if (n == 0) return;
        AppliedLine first = rows.get(0);
        if (first == null) return;
        boolean sortedByStart = true;
        boolean nonOverlapping = true;
        long prevStart = first.startMs;
        long prevEnd = first.endMs;
        long maxDur = Math.max(0L, prevEnd - prevStart);
        if (prevEnd <= prevStart) nonOverlapping = false;
        for (int i = 1; i < n; i++) {
            AppliedLine r = rows.get(i);
            if (r == null) {
                sortedByStart = false;
                nonOverlapping = false;
                break;
            }
            if (r.startMs < prevStart) sortedByStart = false;
            if (r.startMs < prevEnd || r.endMs <= r.startMs) nonOverlapping = false;
            long dur = r.endMs - r.startMs;
            if (dur > maxDur) maxDur = dur;
            prevStart = r.startMs;
            prevEnd = r.endMs;
        }
        first.timelineOwner = rows;
        first.timelineSize = n;
        first.timelineNonOverlapping = nonOverlapping;
        first.timelineSortedByStart = sortedByStart;
        first.timelineMaxDurationMs = maxDur;
        first.timelineLastHit = 0;
    }

    private static void applyTimedRows(LyricsDocument doc) {
        // Spotify-native timing is approximate: never synthesize a dot row from a gap — the
        // highlight holds the current line until the next one starts. Authored interlude
        // markers still render as dot rows.
        boolean holdGaps = isSpotifyNativeSource(doc);
        int firstVocal = firstNonInterludeIndex(doc.lines);
        if (!holdGaps && firstVocal >= 0) {
            LyricsLine first = doc.lines.get(firstVocal);
            // Key the intro dot row off the FIRST VOCAL line's start, not doc.startTimeMs —
            // several sources never set startTimeMs. Matches Spicy desktop behavior.
            if (first.startMs >= INTERLUDE_SHOW_THRESHOLD_MS
                    && !hasExplicitInterludeBetween(doc.lines, 0, firstVocal - 1)) {
                doc.appliedLines.add(createAppliedDotRow(0, first.startMs, first.oppositeAligned));
            }
        }

        for (int i = 0; i < doc.lines.size(); i++) {
            LyricsLine line = doc.lines.get(i);
            if (line == null) continue;
            if (line.interlude) {
                doc.appliedLines.add(createAppliedDotRow(line.startMs, line.endMs, line.oppositeAligned));
                continue;
            }
            int nextIndex = nextNonInterludeIndex(doc.lines, i + 1);
            long nextStartMs = nextIndex >= 0 ? doc.lines.get(nextIndex).startMs : 0;
            // Extend the row's ACTIVE window across small gaps so the highlight/scroll-follow
            // carries to the next line instead of dropping to "no active row" between lines.
            // The karaoke fill still uses the source line's own end (fillEndMs()).
            long appliedEndMs = resolveAppliedEndMs(line.endMs, nextStartMs, holdGaps);
            doc.appliedLines.add(createAppliedVocalRow(doc, line, line.startMs, appliedEndMs));
            for (BackgroundLine bg : line.backgroundLines) {
                if (bg == null) continue;
                doc.appliedLines.add(createAppliedBackgroundRow(doc, line, bg));
            }
            if (!holdGaps && nextIndex >= 0
                    && !hasExplicitInterludeBetween(doc.lines, i + 1, nextIndex - 1)) {
                LyricsLine next = doc.lines.get(nextIndex);
                if (next.startMs - line.endMs >= INTERLUDE_SHOW_THRESHOLD_MS) {
                    doc.appliedLines.add(createAppliedDotRow(line.endMs, next.startMs, next.oppositeAligned));
                }
            }
        }
        // End-of-song interlude: a long instrumental tail between the last lyric line and the track
        // end gets its own dot row (no following line would otherwise trigger one).
        if (!holdGaps && doc.durationMs > 0 && !doc.lines.isEmpty()) {
            LyricsLine last = doc.lines.get(doc.lines.size() - 1);
            if (!last.interlude && doc.durationMs - last.endMs >= INTERLUDE_SHOW_THRESHOLD_MS) {
                doc.appliedLines.add(createAppliedDotRow(last.endMs, doc.durationMs, last.oppositeAligned));
            }
        }
    }

    static long resolveAppliedEndMs(long endMs, long nextStartMs) {
        return ProviderTimingPolicy.resolveAppliedEndMs(endMs, nextStartMs);
    }

    static long resolveAppliedEndMs(long endMs, long nextStartMs, boolean holdGaps) {
        return ProviderTimingPolicy.resolveAppliedEndMs(endMs, nextStartMs, holdGaps);
    }

    /**
     * End time the karaoke fill/gradient should run to. {@code endMs} may be extended into the
     * following gap for active-window purposes; the fill must finish at the line's real end.
     * A background row keeps its lead as {@code sourceLine} but runs over its own window.
     */
    public static long fillEndMs(AppliedLine row) {
        if (row == null) return 0;
        if (row.bgLine) return row.endMs;
        if (row.sourceLine != null && row.sourceLine.endMs > row.startMs) return row.sourceLine.endMs;
        return row.endMs;
    }

    /** A row is active while the playhead is inside its (possibly extended) window. */
    public static boolean isRowActiveAt(AppliedLine row, long positionMs) {
        return row != null && positionMs >= row.startMs && positionMs < row.endMs;
    }

    /**
     * The row the renderer should treat as THE active line (scroll anchor, highlight,
     * CurrentLyricState). Multiple rows can be time-active at once (lead + background vocal,
     * lines extended across a gap); prefer the most recently started lead vocal, then the most recently
     * started background vocal, and finally an active dot row.
     *
     * Animation must NOT key off this single index — animate every row for which
     * {@link #isRowActiveAt} holds, otherwise concurrent background vocals never fill.
     */
    public static int findPrimaryActiveRow(List<AppliedLine> rows, long positionMs) {
        if (rows == null || positionMs < 0) return -1;
        int n = rows.size();
        if (n == 0) return -1;
        AppliedLine first = rows.get(0);
        if (first != null && first.timelineOwner == rows && first.timelineSize == n) {
            if (first.timelineNonOverlapping) {
                int hint = first.timelineLastHit;
                if (hint >= 0 && hint < n) {
                    AppliedLine hRow = rows.get(hint);
                    if (positionMs >= hRow.startMs && positionMs < hRow.endMs) {
                        return hint;
                    }
                    int next = hint + 1;
                    if (next < n) {
                        AppliedLine nRow = rows.get(next);
                        if (positionMs >= nRow.startMs && positionMs < nRow.endMs) {
                            first.timelineLastHit = next;
                            return next;
                        }
                    }
                }
                int lo = 0;
                int hi = n - 1;
                while (lo <= hi) {
                    int mid = (lo + hi) >>> 1;
                    AppliedLine mRow = rows.get(mid);
                    if (positionMs < mRow.startMs) {
                        hi = mid - 1;
                    } else if (positionMs >= mRow.endMs) {
                        lo = mid + 1;
                    } else {
                        first.timelineLastHit = mid;
                        return mid;
                    }
                }
                return -1;
            }
            if (first.timelineSortedByStart) {
                // Binary search for the rightmost row with startMs <= positionMs.
                int lo = 0;
                int hi = n;
                while (lo < hi) {
                    int mid = (lo + hi) >>> 1;
                    if (rows.get(mid).startMs <= positionMs) lo = mid + 1;
                    else hi = mid;
                }
                int upper = lo - 1;
                if (upper < 0) return -1;
                long minStart = positionMs - first.timelineMaxDurationMs;
                int bestLead = -1;
                long bestLeadStart = Long.MIN_VALUE;
                int bestBackground = -1;
                long bestBackgroundStart = Long.MIN_VALUE;
                int bestDot = -1;
                long bestDotStart = Long.MIN_VALUE;
                for (int i = upper; i >= 0; i--) {
                    AppliedLine row = rows.get(i);
                    long start = row.startMs;
                    if (start < minStart) break;
                    if (positionMs >= row.endMs) continue;
                    if (!row.bgLine && !row.dotLine) {
                        if (bestLead < 0 || start > bestLeadStart) {
                            bestLead = i;
                            bestLeadStart = start;
                        }
                    } else if (!row.dotLine) {
                        if (bestBackground < 0 || start > bestBackgroundStart) {
                            bestBackground = i;
                            bestBackgroundStart = start;
                        }
                    } else if (bestDot < 0 || start > bestDotStart) {
                        bestDot = i;
                        bestDotStart = start;
                    }
                }
                return bestLead >= 0 ? bestLead : bestBackground >= 0 ? bestBackground : bestDot;
            }
        }
        int bestLead = -1;
        long bestLeadStart = Long.MIN_VALUE;
        int bestBackground = -1;
        long bestBackgroundStart = Long.MIN_VALUE;
        int bestDot = -1;
        long bestDotStart = Long.MIN_VALUE;
        for (int i = 0; i < n; i++) {
            AppliedLine row = rows.get(i);
            if (row == null || positionMs < row.startMs || positionMs >= row.endMs) continue;
            long start = row.startMs;
            if (!row.bgLine && !row.dotLine) {
                if (bestLead < 0 || start >= bestLeadStart) {
                    bestLead = i;
                    bestLeadStart = start;
                }
            } else if (!row.dotLine) {
                if (bestBackground < 0 || start >= bestBackgroundStart) {
                    bestBackground = i;
                    bestBackgroundStart = start;
                }
            } else if (bestDot < 0 || start >= bestDotStart) {
                bestDot = i;
                bestDotStart = start;
            }
        }
        return bestLead >= 0 ? bestLead : bestBackground >= 0 ? bestBackground : bestDot;
    }

    public static int firstNonInterludeIndex(List<LyricsLine> lines) {
        return ProviderTimingPolicy.firstNonInterludeIndex(lines);
    }

    public static int nextNonInterludeIndex(List<LyricsLine> lines, int start) {
        return ProviderTimingPolicy.nextNonInterludeIndex(lines, start);
    }

    static boolean hasExplicitInterludeBetween(List<LyricsLine> lines, int start, int end) {
        if (lines == null) return false;
        for (int i = Math.max(0, start); i <= end && i < lines.size(); i++) {
            LyricsLine line = lines.get(i);
            if (line != null && line.interlude) return true;
        }
        return false;
    }

    /**
     * Re-syncs already-planned rows with their source line's derived text.
     *
     * <p>Lets a surface absorb a reading or translation update without rebuilding the row plan, so
     * timing, row identity, and any view state keyed to it survive. Background rows are skipped:
     * they render a {@link BackgroundLine}, which a row does not keep a reference to.
     *
     * @return true when any row's displayed derived text changed
     */
    public static boolean refreshAppliedDerivedText(LyricsDocument doc) {
        if (doc == null || doc.appliedLines.isEmpty()) return false;
        boolean changed = false;
        for (AppliedLine row : doc.appliedLines) {
            if (row == null || row.dotLine || row.bgLine || row.sourceLine == null) continue;
            String roman = LyricUtils.safe(row.sourceLine.romanizedText);
            String translated = LyricUtils.safe(row.sourceLine.translatedText);
            if (!roman.equals(row.romanizedText)) {
                row.romanizedText = roman;
                changed = true;
            }
            if (!translated.equals(row.translatedText)) {
                row.translatedText = translated;
                changed = true;
            }
            if (row.japaneseReading != row.sourceLine.japaneseReading) {
                row.japaneseReading = row.sourceLine.japaneseReading;
                changed = true;
            }
            if (row.readingRenderPlan != row.sourceLine.readingRenderPlan) {
                row.readingRenderPlan = row.sourceLine.readingRenderPlan;
                changed = true;
            }
            int spans = Math.min(row.words.size(), row.sourceLine.syllables.size());
            for (int i = 0; i < spans; i++) {
                SyllableSegment to = row.words.get(i);
                SyllableSegment from = row.sourceLine.syllables.get(i);
                if (to == null || from == null) continue;
                String value = LyricUtils.safe(from.romanizedText);
                if (value.isEmpty() || value.equals(to.romanizedText)) continue;
                to.romanizedText = value;
                changed = true;
            }
        }
        return changed;
    }

    /** Replan display glyphs when a same-source publication changes Chinese language evidence. */
    public static boolean refreshChineseCharacterProjection(LyricsDocument doc) {
        if (doc == null) return false;
        for (AppliedLine row : doc.appliedLines) {
            if (row == null || row.dotLine || row.bgLine || row.sourceLine == null) continue;
            AppliedLine desired = new AppliedLine();
            desired.sourceLine = row.sourceLine;
            desired.text = LyricUtils.safe(row.sourceLine.text);
            projectChineseCharacters(doc, desired, desired.text);
            if (!desired.text.equals(row.text)) {
                applySyncedRows(doc);
                return true;
            }
        }
        return false;
    }

    /** Reconcile a prepared surface snapshot with the latest saved form before mounting it. */
    public static boolean setChineseCharacterForm(LyricsDocument doc, ChineseCharacterForm form) {
        if (doc == null || doc.chineseCharacterForm == form) return false;
        doc.chineseCharacterForm = form;
        applySyncedRows(doc);
        return true;
    }

    static AppliedLine createAppliedVocalRow(LyricsDocument doc, LyricsLine source, long startMs, long endMs) {
        AppliedLine row = new AppliedLine();
        row.sourceLine = source;
        row.text = LyricUtils.safe(source.text);
        row.romanizedText = LyricUtils.safe(source.romanizedText);
        row.translatedText = LyricUtils.safe(source.translatedText);
        row.japaneseReading = source.japaneseReading;
        row.readingRenderPlan = source.readingRenderPlan;
        row.startMs = Math.max(0, startMs);
        row.endMs = Math.max(row.startMs + 1, endMs);
        row.totalMs = row.endMs - row.startMs;
        row.oppositeAligned = source.oppositeAligned;
        row.bgLine = false;
        if (source.syllables != null && !source.syllables.isEmpty()) {
            int n = source.syllables.size();
            if (row.words instanceof java.util.ArrayList) {
                ((java.util.ArrayList<SyllableSegment>) row.words).ensureCapacity(n);
            }
            for (int i = 0; i < n; i++) {
                row.words.add(copySegment(source.syllables.get(i), false));
            }
        }
        projectChineseCharacters(doc, row, source.text);
        return row;
    }

    /** Compatibility helper used by pure timeline tests and legacy callers. */
    static AppliedLine createAppliedVocalRow(LyricsLine source, long startMs, long endMs) {
        return createAppliedVocalRow(null, source, startMs, endMs);
    }

    /** Convert once with full phrase context, then retain each copied timed span's ownership. */
    private static void projectChineseCharacters(LyricsDocument doc, AppliedLine row, String sourceText) {
        if (doc == null || doc.chineseCharacterForm == ChineseCharacterForm.ORIGINAL) return;
        String hint = LyricUtils.safe(doc.language);
        if (doc.detectedChinese && ReadingLanguagePolicy.language(sourceText, null, hint).isEmpty()) hint = "zh";
        if (!"zh".equals(ReadingLanguagePolicy.language(sourceText,
                ReadingLanguagePolicy.detectionFor(row), hint))) return;
        String canonical = LyricUtils.safe(sourceText);
        ChineseCharacterConverter.Projection projection =
                ChineseCharacterConverter.project(canonical, doc.chineseCharacterForm);
        row.text = projection.text;
        int cursor = 0;
        int lengthCp = canonical.codePointCount(0, canonical.length());
        for (SyllableSegment word : row.words) {
            int startCp = word.canonicalStartCp;
            int endCp = word.canonicalEndCp;
            if (startCp < 0 || endCp <= startCp || endCp > lengthCp) {
                startCp = Integer.MAX_VALUE;
                endCp = -1;
                // A render plan may own ranges before the provider spans have been stamped.
                if (!row.bgLine && row.readingRenderPlan != null) {
                    for (String id : LyricUtils.safe(word.spanId).split("\\+")) {
                        for (CanonicalSpanMapping mapping : row.readingRenderPlan.sourceUnits) {
                            if (mapping == null || mapping.canonicalRange == null || !id.equals(mapping.spanId)) continue;
                            startCp = Math.min(startCp, mapping.canonicalRange.startCp);
                            endCp = Math.max(endCp, mapping.canonicalRange.endCp);
                        }
                    }
                }
                if (startCp < 0 || endCp <= startCp || endCp > lengthCp) {
                    String token = LyricUtils.safe(word.text);
                    int found = token.isEmpty() ? -1 : canonical.indexOf(token, cursor);
                    if (found < 0) {
                        token = token.trim();
                        found = token.isEmpty() ? -1 : canonical.indexOf(token, cursor);
                    }
                    if (found < 0) {
                        // Malformed provider spans have no canonical range to project.
                        word.text = ChineseCharacterConverter.convert(word.text, doc.chineseCharacterForm);
                        continue;
                    }
                    startCp = canonical.codePointCount(0, found);
                    endCp = startCp + token.codePointCount(0, token.length());
                }
            }
            word.text = projection.slice(startCp, endCp);
            cursor = canonical.offsetByCodePoints(0, endCp);
            // Applied spans address the display row. Original source spans remain canonical.
            word.canonicalStartCp = projection.mapBoundary(startCp);
            word.canonicalEndCp = projection.mapBoundary(endCp);
        }
    }

    static AppliedLine createAppliedBackgroundRow(LyricsLine source, BackgroundLine bg) {
        return createAppliedBackgroundRow(null, source, bg);
    }

    private static AppliedLine createAppliedBackgroundRow(LyricsDocument doc, LyricsLine source, BackgroundLine bg) {
        AppliedLine row = new AppliedLine();
        row.sourceLine = source;
        row.text = LyricUtils.safe(bg.text);
        row.romanizedText = LyricUtils.safe(bg.romanizedText);
        row.translatedText = LyricUtils.safe(bg.translatedText);
        row.startMs = Math.max(0, bg.startMs);
        row.endMs = Math.max(row.startMs + 1, bg.endMs);
        row.totalMs = row.endMs - row.startMs;
        row.oppositeAligned = source.oppositeAligned;
        row.bgLine = true;
        for (SyllableSegment seg : bg.syllables) row.words.add(copySegment(seg, true));
        projectChineseCharacters(doc, row, bg.text);
        return row;
    }

    public static AppliedLine createAppliedDotRow(long startMs, long endMs, boolean oppositeAligned) {
        AppliedLine row = new AppliedLine();
        row.dotLine = true;
        row.text = "• • •";
        row.startMs = Math.max(0, startMs);
        row.endMs = Math.max(row.startMs + 1, endMs);
        row.totalMs = row.endMs - row.startMs;
        row.oppositeAligned = oppositeAligned;

        double baseDotTime = row.totalMs / 3d;
        double dotPadding = ((PRE_HIDDEN_DOT_LINE_MS + 50d) * -1d) / 3d;
        long dot1End = Math.max(row.startMs, Math.round(row.startMs + baseDotTime + dotPadding));
        long dot2End = Math.max(dot1End, Math.round(row.startMs + baseDotTime * 2d + dotPadding * 2d));
        long dot3End = Math.max(dot2End, Math.round(row.startMs + row.totalMs + ((PRE_HIDDEN_DOT_LINE_MS + 50d) * -1d)));

        row.words.add(createDotWord(row.startMs, dot1End));
        row.words.add(createDotWord(dot1End, dot2End));
        row.words.add(createDotWord(dot2End, dot3End));
        return row;
    }

    private static SyllableSegment createDotWord(long startMs, long endMs) {
        SyllableSegment seg = new SyllableSegment();
        seg.text = "•";
        seg.startMs = startMs;
        seg.endMs = Math.max(startMs, endMs);
        seg.totalMs = Math.max(0, seg.endMs - seg.startMs);
        seg.dot = true;
        return seg;
    }

    static SyllableSegment copySegment(SyllableSegment source, boolean bgWord) {
        SyllableSegment seg = SyllableSegment.copyOf(source);
        if (seg == null) return new SyllableSegment();
        seg.bgWord = bgWord;
        return seg;
    }
}
