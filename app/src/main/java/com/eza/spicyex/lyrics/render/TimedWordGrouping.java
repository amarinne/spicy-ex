package com.eza.spicyex.lyrics.render;

import com.eza.spicyex.lyrics.AppliedLine;
import com.eza.spicyex.lyrics.DetectionResult;
import com.eza.spicyex.lyrics.SyllableSegment;
import com.eza.spicyex.lyrics.language.ReadingLanguagePolicy;
import com.eza.spicyex.lyrics.reading.JapaneseReading;
import com.eza.spicyex.lyrics.reading.ReadingModels.RenderPlan;

import java.util.List;

/** Groups provider timing fragments into one visual word without changing their timing ownership. */
final class TimedWordGrouping {
    private TimedWordGrouping() {}

    private static final class LineGroupingCache {
        final int size;
        final RenderPlan renderPlan;
        final String text;
        final boolean bgLine;
        final JapaneseReading japaneseReading;
        final DetectionResult detection;
        final int firstBoundaryIndex;
        final SyllableSegment[] segments;
        final String[] spanIds;
        final boolean[] boundaryAfter;
        final byte[] providerPart;
        final boolean allSingleWords;
        final int[] groupEnds;

        LineGroupingCache(int size, RenderPlan renderPlan, String text, boolean bgLine,
                          JapaneseReading japaneseReading, DetectionResult detection,
                          int firstBoundaryIndex, SyllableSegment[] segments, String[] spanIds,
                          boolean[] boundaryAfter, byte[] providerPart, boolean allSingleWords,
                          int[] groupEnds) {
            this.size = size;
            this.renderPlan = renderPlan;
            this.text = text;
            this.bgLine = bgLine;
            this.japaneseReading = japaneseReading;
            this.detection = detection;
            this.firstBoundaryIndex = firstBoundaryIndex;
            this.segments = segments;
            this.spanIds = spanIds;
            this.boundaryAfter = boundaryAfter;
            this.providerPart = providerPart;
            this.allSingleWords = allSingleWords;
            this.groupEnds = groupEnds;
        }

        boolean matchesHeader(AppliedLine line, int n) {
            return size == n
                    && renderPlan == line.readingRenderPlan
                    && text == line.text
                    && bgLine == line.bgLine
                    && japaneseReading == line.japaneseReading
                    && detection == line.effectiveDetection();
        }

        boolean matchesRange(List<SyllableSegment> words, int from, int toInclusive) {
            if (firstBoundaryIndex >= 0) {
                SyllableSegment bSeg = words.get(firstBoundaryIndex);
                if (bSeg != segments[firstBoundaryIndex] || bSeg == null || !bSeg.boundaryAfter) {
                    return false;
                }
            }
            for (int k = from; k <= toInclusive; k++) {
                SyllableSegment seg = words.get(k);
                if (seg != segments[k]) return false;
                if (seg != null && (seg.spanId != spanIds[k]
                        || seg.boundaryAfter != boundaryAfter[k]
                        || encodeProviderPart(seg.providerPartOfWord) != providerPart[k])) {
                    return false;
                }
            }
            return true;
        }
    }

    private static byte encodeProviderPart(Boolean value) {
        return value == null ? (byte) -1 : (value ? (byte) 1 : (byte) 0);
    }

    static int groupEnd(AppliedLine line, int start) {
        if (line == null || line.words == null) return start;
        int n = line.words.size();
        if (start < 0 || start >= n) return start;
        if (line.syntheticWords || start + 1 >= n) return start;
        LineGroupingCache cache = validCacheForStart(line, n, start);
        return cache.allSingleWords ? start : cache.groupEnds[start];
    }

    static boolean isGrouped(AppliedLine line, int index) {
        if (line == null || line.words == null) return false;
        int n = line.words.size();
        if (index < 0 || index >= n || line.syntheticWords || n <= 1) return false;
        LineGroupingCache cache = validCacheForNeighbors(line, n, index);
        if (cache.allSingleWords) return false;
        int[] ends = cache.groupEnds;
        return ends[index] > index || (index > 0 && ends[index - 1] >= index);
    }

    /**
     * Returns group ends for a full-line frame pass, or {@code null} when every word is its own
     * group (zero allocation on plain ungrouped English lines and ungrouped cached lines).
     */
    static int[] groupEndsForFrame(AppliedLine line) {
        List<SyllableSegment> words = line.words;
        int n = words.size();
        if (n <= 1) return null;
        if (line.readingRenderPlan == null) {
            boolean allPlainSingle = true;
            for (int i = 0, lim = n - 1; i < lim; i++) {
                SyllableSegment s = words.get(i);
                if (s == null || !s.boundaryAfter || s.providerPartOfWord != null) {
                    allPlainSingle = false;
                    break;
                }
            }
            if (allPlainSingle) return null;
        }
        Object raw = line.groupingCache;
        if (raw instanceof LineGroupingCache) {
            LineGroupingCache cache = (LineGroupingCache) raw;
            if (cache.matchesHeader(line, n) && cache.matchesRange(words, 0, n - 1)) {
                return cache.allSingleWords ? null : cache.groupEnds;
            }
        }
        LineGroupingCache built = buildCache(line, n);
        return built.allSingleWords ? null : built.groupEnds;
    }

    private static LineGroupingCache validCacheForStart(AppliedLine line, int n, int start) {
        Object raw = line.groupingCache;
        if (raw instanceof LineGroupingCache) {
            LineGroupingCache cache = (LineGroupingCache) raw;
            if (cache.matchesHeader(line, n)) {
                int end = cache.allSingleWords ? start : cache.groupEnds[start];
                int checkTo = end + 1 < n ? end + 1 : n - 1;
                if (cache.matchesRange(line.words, start, checkTo)) {
                    return cache;
                }
            }
        }
        return buildCache(line, n);
    }

    private static LineGroupingCache validCacheForNeighbors(AppliedLine line, int n, int index) {
        Object raw = line.groupingCache;
        if (raw instanceof LineGroupingCache) {
            LineGroupingCache cache = (LineGroupingCache) raw;
            if (cache.matchesHeader(line, n)) {
                int from = index > 0 ? index - 1 : 0;
                int to = index + 1 < n ? index + 1 : n - 1;
                if (cache.matchesRange(line.words, from, to)) {
                    return cache;
                }
            }
        }
        return buildCache(line, n);
    }

    private static LineGroupingCache buildCache(AppliedLine line, int n) {
        List<SyllableSegment> words = line.words;
        SyllableSegment[] segments = new SyllableSegment[n];
        String[] spanIds = new String[n];
        boolean[] boundaryAfter = new boolean[n];
        byte[] providerPart = new byte[n];
        int firstBoundaryIndex = -1;
        for (int i = 0; i < n; i++) {
            SyllableSegment seg = words.get(i);
            segments[i] = seg;
            if (seg != null) {
                spanIds[i] = seg.spanId;
                boolean b = seg.boundaryAfter;
                boundaryAfter[i] = b;
                if (b && firstBoundaryIndex < 0) firstBoundaryIndex = i;
                providerPart[i] = encodeProviderPart(seg.providerPartOfWord);
            } else {
                providerPart[i] = -1;
            }
        }

        RenderPlan plan = line.readingRenderPlan;
        boolean hasPlan = plan != null && plan.timedReadingUnits != null;
        String[] groups = null;
        if (hasPlan) {
            groups = new String[n];
            for (int i = 0; i < n; i++) {
                String id = spanIds[i];
                if (id != null && !id.isEmpty()) {
                    groups[i] = plan.logicalGroupForSpans(id);
                }
            }
        }

        boolean hasAnyBoundary = firstBoundaryIndex >= 0;
        boolean koreanBoundaryless = false;
        boolean[] punctOrSpace = null;
        if (!hasAnyBoundary) {
            koreanBoundaryless = "ko".equals(ReadingLanguagePolicy.layoutLanguage(line));
            if (koreanBoundaryless) {
                punctOrSpace = new boolean[n];
                for (int i = 0; i < n; i++) {
                    SyllableSegment seg = segments[i];
                    punctOrSpace[i] = seg == null || isPunctuationOrSpace(seg.text);
                }
            }
        }

        int[] groupEnds = null;
        boolean allSingle = true;
        for (int i = n - 2; i >= 0; i--) {
            boolean attached;
            SyllableSegment seg = segments[i];
            if (seg == null) {
                attached = false;
            } else if (groups != null && groups[i] != null && groups[i + 1] != null) {
                attached = groups[i].equals(groups[i + 1]);
            } else if (providerPart[i] >= 0) {
                attached = providerPart[i] == 1;
            } else if (!hasAnyBoundary) {
                attached = koreanBoundaryless && !punctOrSpace[i] && !punctOrSpace[i + 1];
            } else {
                attached = !boundaryAfter[i];
            }
            if (attached) {
                if (groupEnds == null) {
                    groupEnds = new int[n];
                    for (int j = i + 1; j < n; j++) groupEnds[j] = j;
                    allSingle = false;
                }
                groupEnds[i] = groupEnds[i + 1];
            } else if (groupEnds != null) {
                groupEnds[i] = i;
            }
        }

        LineGroupingCache cache = new LineGroupingCache(
                n, plan, line.text, line.bgLine, line.japaneseReading, line.effectiveDetection(),
                firstBoundaryIndex, segments, spanIds, boundaryAfter, providerPart, allSingle, groupEnds);
        line.groupingCache = cache;
        return cache;
    }

    static long startMs(AppliedLine line, int groupStart) {
        if (line == null || line.words == null || groupStart < 0 || groupStart >= line.words.size()
                || line.words.get(groupStart) == null) return 0L;
        return line.words.get(groupStart).startMs;
    }

    static long endMs(AppliedLine line, int groupStart) {
        return endMs(line, groupStart, groupEnd(line, groupStart));
    }

    static long endMs(AppliedLine line, int groupStart, int end) {
        if (line == null || line.words == null || end < 0 || end >= line.words.size()
                || line.words.get(end) == null) return startMs(line, groupStart) + 1L;
        return Math.max(startMs(line, groupStart) + 1L, line.words.get(end).endMs);
    }

    /** Timed fragment whose local progress owns current motion focus. */
    static int focusIndex(AppliedLine line, int groupStart, int groupEnd, long positionMs) {
        if (line == null || line.words == null || groupStart < 0
                || groupStart >= line.words.size()) return groupStart;
        int safeEnd = Math.min(Math.max(groupStart, groupEnd), line.words.size() - 1);
        for (int index = groupStart; index <= safeEnd; index++) {
            SyllableSegment segment = line.words.get(index);
            if (segment != null && positionMs < segment.endMs) return index;
        }
        return safeEnd;
    }

    private static boolean isPunctuationOrSpace(String text) {
        if (text == null || text.isEmpty()) return true;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            if (Character.isWhitespace(cp) || isPunctuation(cp)) return true;
            i += Character.charCount(cp);
        }
        return false;
    }

    private static boolean isPunctuation(int cp) {
        if ("،।，．！？!?、。，．！？!?」』）】〉》〕］)…‥〜ー".indexOf(cp) >= 0) return true;
        int type = Character.getType(cp);
        return type == Character.OTHER_PUNCTUATION
                || type == Character.CONNECTOR_PUNCTUATION
                || type == Character.DASH_PUNCTUATION
                || type == Character.END_PUNCTUATION
                || type == Character.FINAL_QUOTE_PUNCTUATION
                || type == Character.INITIAL_QUOTE_PUNCTUATION
                || type == Character.START_PUNCTUATION;
    }
}
