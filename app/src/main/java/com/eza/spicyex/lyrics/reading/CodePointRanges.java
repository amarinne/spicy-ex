package com.eza.spicyex.lyrics.reading;

import com.eza.spicyex.lyrics.reading.ReadingModels.TextRange;

public final class CodePointRanges {
    private CodePointRanges() {}

    public static int length(String text) {
        String value = text == null ? "" : text;
        return value.codePointCount(0, value.length());
    }

    public static String slice(String text, TextRange range) {
        String value = text == null ? "" : text;
        int start = value.offsetByCodePoints(0, range.startCp);
        int end = value.offsetByCodePoints(start, range.endCp - range.startCp);
        return value.substring(start, end);
    }

    public static boolean isValid(String text, TextRange range) {
        int length = length(text);
        return range != null && range.startCp >= 0 && range.endCp >= range.startCp && range.endCp <= length;
    }

    public static int codePointOffsetToUtf16Index(String text, int offsetCp) {
        String value = text == null ? "" : text;
        return value.offsetByCodePoints(0, Math.max(0, Math.min(offsetCp, length(value))));
    }

    public static int utf16IndexToCodePointOffset(String text, int utf16Index) {
        String value = text == null ? "" : text;
        int safe = Math.max(0, Math.min(utf16Index, value.length()));
        return value.codePointCount(0, safe);
    }

    /** Remove invisible markers without destroying timing-span edge whitespace. */
    public static String cleanInvisiblesPreserveEdges(String value) {
        if (value == null || value.isEmpty()) return "";
        int len = value.length();
        boolean needsClean = false;
        boolean prevSpaceOrTab = false;
        for (int i = 0; i < len; i++) {
            char c = value.charAt(i);
            if (c == '\u200B' || c == '\uFEFF' || c == '\u00A0') {
                needsClean = true;
                break;
            }
            boolean spaceOrTab = (c == ' ' || c == '\t');
            if (spaceOrTab && prevSpaceOrTab) {
                needsClean = true;
                break;
            }
            prevSpaceOrTab = spaceOrTab;
        }
        if (!needsClean) return value;
        StringBuilder out = new StringBuilder(len);
        int runCount = 0;
        char firstRunChar = 0;
        for (int i = 0; i < len; i++) {
            char c = value.charAt(i);
            if (c == '\u200B' || c == '\uFEFF') continue;
            if (c == '\u00A0') c = ' ';
            if (c == ' ' || c == '\t') {
                if (runCount == 0) firstRunChar = c;
                runCount++;
            } else {
                if (runCount == 1) out.append(firstRunChar);
                else if (runCount > 1) out.append(' ');
                runCount = 0;
                out.append(c);
            }
        }
        if (runCount == 1) out.append(firstRunChar);
        else if (runCount > 1) out.append(' ');
        return out.toString();
    }
}
