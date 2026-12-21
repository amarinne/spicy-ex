package com.eza.spicyex.lyrics.session;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.eza.spicyex.lyrics.LyricsDocument;
import com.eza.spicyex.lyrics.LyricsLine;
import com.eza.spicyex.lyrics.SyllableSegment;

/**
 * Immutable canonical lyric base for one source revision.
 *
 * <p>Holds original text, timing, stable row/span IDs, and source provenance only. Generated
 * reading or translation text never becomes canonical state — derived layers keep it in their
 * own artifacts and the compatibility composer folds it in at the publication boundary.
 */
public final class CanonicalBase {
    public final String trackUri;
    public final String trackId;
    public final String language;
    public final String provider;
    public final String fetchSource;
    public final String upstreamSource;
    public final String timingType;
    public final long durationMs;
    public final List<CanonicalRow> rows;
    /** Content digest over row identity, text, timing, and spans. Changes when the source changes. */
    public final String digest;

    private final Map<String, Integer> rowIndexById;

    public CanonicalBase(String trackUri, String trackId, String language, String provider,
                         String fetchSource, String timingType, long durationMs, List<CanonicalRow> rows) {
        this(trackUri, trackId, language, provider, fetchSource, timingType, durationMs,
                rows == null || rows.isEmpty()
                        ? Collections.<CanonicalRow>emptyList()
                        : Collections.unmodifiableList(new ArrayList<>(rows)),
                "unknown", true);
    }

    private CanonicalBase(String trackUri, String trackId, String language, String provider,
                          String fetchSource, String timingType, long durationMs,
                          List<CanonicalRow> ownedUnmodifiableRows,
                          String upstreamSource, boolean owned) {
        this.trackUri = Digests.nz(trackUri);
        this.trackId = Digests.nz(trackId);
        this.language = Digests.nz(language);
        this.provider = Digests.nz(provider);
        this.fetchSource = Digests.nz(fetchSource);
        this.upstreamSource = upstreamSource;
        this.timingType = Digests.nz(timingType);
        this.durationMs = durationMs;
        this.rows = ownedUnmodifiableRows;
        int rowCount = this.rows.size();
        Map<String, Integer> index = new LinkedHashMap<>(Math.max(16, (int) (rowCount / 0.75f) + 1));
        for (int i = 0; i < rowCount; i++) {
            CanonicalRow row = this.rows.get(i);
            if (row != null) index.put(row.rowId, i);
        }
        this.rowIndexById = Collections.unmodifiableMap(index);
        this.digest = computeDigest();
    }

    /**
     * Reads the canonical projection out of a parsed {@link LyricsDocument}. Only source text and
     * timing are read; derived fields on the document are ignored, and the document is not modified.
     */
    public static CanonicalBase fromDocument(String trackUri, LyricsDocument document) {
        if (document == null) {
            return new CanonicalBase(trackUri, "", "", "", "", "", 0L,
                    Collections.<CanonicalRow>emptyList(), "unknown", true);
        }
        int lineCount = document.lines.size();
        List<CanonicalRow> rows = lineCount == 0
                ? Collections.<CanonicalRow>emptyList()
                : new ArrayList<>(lineCount);
        for (int i = 0; i < lineCount; i++) {
            LyricsLine line = document.lines.get(i);
            if (line == null) continue;
            int sylCount = line.syllables.size();
            List<CanonicalSpan> spans;
            if (sylCount == 0) {
                spans = Collections.emptyList();
            } else {
                ArrayList<CanonicalSpan> spanList = new ArrayList<>(sylCount);
                for (int s = 0; s < sylCount; s++) {
                    SyllableSegment segment = line.syllables.get(s);
                    if (segment == null) continue;
                    // Prefer the provider's own stable span owner; fall back to a derived ID only
                    // when the source gave us none.
                    String spanId = (segment.spanId == null || segment.spanId.isEmpty())
                            ? CanonicalRow.spanId(i, line.text, s, segment.text)
                            : segment.spanId;
                    spanList.add(new CanonicalSpan(spanId, segment.text, segment.startMs, segment.endMs));
                }
                spans = spanList.isEmpty() ? Collections.emptyList() : Collections.unmodifiableList(spanList);
            }
            rows.add(new CanonicalRow(i, line.text, line.startMs, line.endMs, line.interlude, spans, true));
        }
        List<CanonicalRow> unmodifiableRows = rows.isEmpty()
                ? Collections.<CanonicalRow>emptyList()
                : Collections.unmodifiableList(rows);
        return new CanonicalBase(trackUri, document.trackId, document.language, document.provider,
                document.fetchSource, document.type, document.durationMs, unmodifiableRows,
                com.eza.spicyex.lyrics.SpicyOrgPolicy.upstreamSource(document), true);
    }

    /**
     * Streams the exact same canonical base digest as {@link #fromDocument} directly from
     * {@code document} without allocating {@link CanonicalRow}, {@link CanonicalSpan}, or index
     * map objects. If {@code rowIdsOut} is non-null (length == {@code document.lines.size()}),
     * stores each non-null line's {@link CanonicalRow#rowId} at its document index.
     */
    public static String digestOfDocument(LyricsDocument document, String[] rowIdsOut) {
        if (document == null) {
            return fromDocument("", null).digest;
        }
        Digests.Hasher hasher = Digests.startSha256();
        if (hasher == null) {
            CanonicalBase base = fromDocument(document.trackId, document);
            if (rowIdsOut != null) {
                for (CanonicalRow row : base.rows) {
                    if (row != null && row.index >= 0 && row.index < rowIdsOut.length) {
                        rowIdsOut[row.index] = row.rowId;
                    }
                }
            }
            return base.digest;
        }
        String fetchSource = Digests.nz(document.fetchSource);
        hasher.text(Digests.nz(document.trackId)).sep(Digests.SEP)
                .text(Digests.nz(document.language)).sep(Digests.SEP)
                .text(Digests.nz(document.type)).sep(Digests.SEP)
                .number(document.durationMs);
        if (fetchSource.startsWith("spicy_org")) {
            hasher.sep(Digests.SEP).text("spicy_org").sep(Digests.SEP)
                    .text(com.eza.spicyex.lyrics.SpicyOrgPolicy.upstreamSource(document));
        }
        List<LyricsLine> lines = document.lines;
        int lineCount = lines.size();
        for (int i = 0; i < lineCount; i++) {
            LyricsLine line = lines.get(i);
            if (line == null) continue;
            String text = Digests.nz(line.text);
            String rowId = CanonicalRow.rowId(i, text);
            if (rowIdsOut != null) rowIdsOut[i] = rowId;
            hasher.sep(Digests.SEP).text(rowId).sep(Digests.SEP).text(text).sep(Digests.SEP)
                    .number(line.startMs).sep(Digests.SEP).number(line.endMs).sep(Digests.SEP)
                    .sep(line.interlude ? '1' : '0');
            List<SyllableSegment> syllables = line.syllables;
            int sylCount = syllables.size();
            for (int s = 0; s < sylCount; s++) {
                SyllableSegment segment = syllables.get(s);
                if (segment == null) continue;
                String spanId = (segment.spanId == null || segment.spanId.isEmpty())
                        ? rowId + "/s" + s + "#" + Digests.shortHash(Digests.nz(segment.text))
                        : segment.spanId;
                hasher.sep(Digests.SEP).text(spanId).sep(Digests.SEP).text(Digests.nz(segment.text))
                        .sep(Digests.SEP).number(segment.startMs).sep(Digests.SEP).number(segment.endMs);
            }
        }
        return hasher.finishHex();
    }

    public boolean isEmpty() {
        return rows.isEmpty();
    }

    public boolean hasRow(String rowId) {
        return rowIndexById.containsKey(rowId);
    }

    /** Document line index for {@code rowId}, or {@code -1} when the row is not part of this base. */
    public int indexOfRow(String rowId) {
        Integer index = rowIndexById.get(rowId);
        return index == null ? -1 : index;
    }

    /**
     * Row occupying {@code documentIndex} in the document this base was read from, or null.
     *
     * <p>Rows skip null lines, so a row's position in {@link #rows} is not its document index.
     */
    public CanonicalRow rowAt(int documentIndex) {
        int size = rows.size();
        if (documentIndex < 0 || size == 0) return null;
        if (documentIndex < size) {
            CanonicalRow direct = rows.get(documentIndex);
            if (direct.index == documentIndex) return direct;
        }
        // Rows are strictly increasing in row.index; binary search handles sparse/null-skipped lists.
        int lo = 0;
        int hi = Math.min(documentIndex, size - 1);
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            CanonicalRow row = rows.get(mid);
            if (row.index == documentIndex) return row;
            if (row.index < documentIndex) lo = mid + 1;
            else hi = mid - 1;
        }
        return null;
    }

    public CanonicalRow row(String rowId) {
        int index = indexOfRow(rowId);
        return index < 0 ? null : rows.get(index);
    }

    /** Newline-joined source text, for language detection and whole-document processors. */
    public String joinedText() {
        int totalLen = 0;
        for (int i = 0, n = rows.size(); i < n; i++) {
            CanonicalRow row = rows.get(i);
            if (row != null && !row.text.isEmpty()) totalLen += row.text.length() + 1;
        }
        if (totalLen == 0) return "";
        StringBuilder out = new StringBuilder(totalLen);
        for (int i = 0, n = rows.size(); i < n; i++) {
            CanonicalRow row = rows.get(i);
            if (row == null || row.text.isEmpty()) continue;
            if (out.length() > 0) out.append('\n');
            out.append(row.text);
        }
        return out.toString();
    }

    private String computeDigest() {
        Digests.Hasher hasher = Digests.startSha256();
        if (hasher != null) {
            hasher.text(trackId).sep(Digests.SEP).text(language).sep(Digests.SEP)
                    .text(timingType).sep(Digests.SEP).number(durationMs);
            if (fetchSource.startsWith("spicy_org")) {
                hasher.sep(Digests.SEP).text("spicy_org").sep(Digests.SEP).text(upstreamSource);
            }
            for (int i = 0, n = rows.size(); i < n; i++) {
                hasher.sep(Digests.SEP);
                rows.get(i).updateDigest(hasher);
            }
            return hasher.finishHex();
        }
        StringBuilder payload = new StringBuilder(Math.max(256, rows.size() * 96));
        payload.append(trackId).append(Digests.SEP).append(language).append(Digests.SEP)
                .append(timingType).append(Digests.SEP).append(durationMs);
        // Spicy source text cannot borrow an indefinitely retained copy from another provider.
        if (fetchSource.startsWith("spicy_org")) {
            payload.append(Digests.SEP).append("spicy_org").append(Digests.SEP).append(upstreamSource);
        }
        for (CanonicalRow row : rows) {
            payload.append(Digests.SEP);
            row.appendDigestPayload(payload);
        }
        return Digests.sha256(payload.toString());
    }
}
