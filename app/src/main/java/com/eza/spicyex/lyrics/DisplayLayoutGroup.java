package com.eza.spicyex.lyrics;

/** Display-only lexical range. Timing ownership stays on {@link SyllableSegment}. */
public final class DisplayLayoutGroup {
    public final int start;
    public final int end;
    public final String kind;
    public final boolean keepTogether;
    public final double confidence;

    public DisplayLayoutGroup(int start, int end, String kind, boolean keepTogether, double confidence) {
        this.start = Math.max(0, start);
        this.end = Math.max(this.start, end);
        this.kind = kind == null ? "fallback" : kind;
        this.keepTogether = keepTogether;
        this.confidence = confidence;
    }
}
