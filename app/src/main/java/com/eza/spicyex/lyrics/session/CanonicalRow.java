package com.eza.spicyex.lyrics.session;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * One immutable canonical lyric row: original text, timing, and stable identity.
 *
 * <p>Row IDs combine the row's position with a digest of its source text, so an identical
 * re-parse of the same source reproduces the same ID while a text change produces a new one.
 * Derived layers address rows only by {@link #rowId}; positional application is never valid.
 */
public final class CanonicalRow {
    public final String rowId;
    public final int index;
    public final String text;
    public final long startMs;
    public final long endMs;
    public final boolean interlude;
    public final List<CanonicalSpan> spans;

    public CanonicalRow(int index, String text, long startMs, long endMs, boolean interlude,
                        List<CanonicalSpan> spans) {
        this(index, text, startMs, endMs, interlude,
                spans == null || spans.isEmpty()
                        ? Collections.<CanonicalSpan>emptyList()
                        : Collections.unmodifiableList(new ArrayList<>(spans)),
                true);
    }

    CanonicalRow(int index, String text, long startMs, long endMs, boolean interlude,
                 List<CanonicalSpan> ownedUnmodifiableSpans, boolean owned) {
        this.index = index;
        this.text = Digests.nz(text);
        this.startMs = startMs;
        this.endMs = endMs;
        this.interlude = interlude;
        this.spans = ownedUnmodifiableSpans;
        this.rowId = rowId(index, this.text);
    }

    /** Stable row identifier for {@code index} holding {@code text}. */
    public static String rowId(int index, String text) {
        return Digests.rowId(index, text);
    }

    /** Stable span identifier for span {@code spanIndex} of the row at {@code index}. */
    public static String spanId(int index, String rowText, int spanIndex, String spanText) {
        return rowId(index, rowText) + "/s" + spanIndex + "#" + Digests.shortHash(Digests.nz(spanText));
    }

    void appendDigestPayload(StringBuilder out) {
        out.append(rowId).append(Digests.SEP).append(text).append(Digests.SEP)
                .append(startMs).append(Digests.SEP).append(endMs).append(Digests.SEP)
                .append(interlude ? '1' : '0');
        for (int i = 0, n = spans.size(); i < n; i++) {
            out.append(Digests.SEP);
            spans.get(i).appendDigestPayload(out);
        }
    }

    void updateDigest(Digests.Hasher hasher) {
        hasher.text(rowId).sep(Digests.SEP).text(text).sep(Digests.SEP)
                .number(startMs).sep(Digests.SEP).number(endMs).sep(Digests.SEP)
                .sep(interlude ? '1' : '0');
        for (int i = 0, n = spans.size(); i < n; i++) {
            hasher.sep(Digests.SEP);
            spans.get(i).updateDigest(hasher);
        }
    }

    String digestPayload() {
        StringBuilder out = new StringBuilder(64);
        appendDigestPayload(out);
        return out.toString();
    }
}
