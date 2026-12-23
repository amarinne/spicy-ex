package com.eza.spicyex.lyrics.render;

/**
 * Classifies candidate line/page break offsets by natural phrasing seam strength so both
 * Android Auto pagination and multi-line word wrapping prefer breaking at punctuation,
 * delimiters, and explicit CJK breath spaces when layout balance allows.
 */
public final class LyricBreakSeams {
    public static final int NONE = 0;
    public static final int CLAUSE = 1;
    public static final int STRONG = 2;

    private LyricBreakSeams() {
    }

    /**
     * Returns the seam tier at UTF-16 cut offset {@code pos} in {@code text}.
     * {@link #STRONG} covers sentence/major pause punctuation, spaced dashes, and grouping
     * delimiter boundaries; {@link #CLAUSE} covers commas and explicit spaces between CJK
     * characters.
     */
    public static int classify(String text, int pos) {
        if (text == null || pos <= 0 || pos >= text.length()) return NONE;
        int beforeIdx = pos - 1;
        while (beforeIdx >= 0 && isSpace(text.charAt(beforeIdx))) beforeIdx--;
        int afterIdx = pos;
        while (afterIdx < text.length() && isSpace(text.charAt(afterIdx))) afterIdx++;
        if (beforeIdx < 0 || afterIdx >= text.length()) return NONE;

        char before = text.charAt(beforeIdx);
        char after = text.charAt(afterIdx);
        boolean hasGap = afterIdx > beforeIdx + 1;

        // Break right before an opening paren/bracket/quote so parentheticals stay together.
        if (isOpeningDelimiter(after) && !isOpeningDelimiter(before)) {
            return STRONG;
        }
        // Break right after a closing paren/bracket/quote unless trailing punctuation follows.
        if (isClosingDelimiter(before) && !isTrailingPunctuation(after)) {
            return STRONG;
        }

        // Unwrap a closing quote sitting directly after punctuation (e.g. !" or ," ).
        int punctIdx = beforeIdx;
        if (isClosingQuote(before) && beforeIdx > 0) {
            char inner = text.charAt(beforeIdx - 1);
            if (isStrongPunctuation(inner) || inner == '.' || isClausePunctuation(inner)) {
                punctIdx = beforeIdx - 1;
            }
        }
        char punct = text.charAt(punctIdx);

        if (isStrongPunctuation(punct)) return STRONG;
        if (punct == '.' && isSentenceOrEllipsisPeriod(text, punctIdx, hasGap)) return STRONG;
        if (punct == '-' && hasGap && punctIdx > 0 && isSpace(text.charAt(punctIdx - 1))) return STRONG;

        if (isClausePunctuation(punct)) return CLAUSE;

        // Explicit space inside unspaced CJK/kana lyrics marks an authored phrase pause.
        if (hasGap && isUnspacedCjk(before) && isUnspacedCjk(after)) return CLAUSE;

        return NONE;
    }

    private static boolean isSentenceOrEllipsisPeriod(String text, int idx, boolean hasGap) {
        if (idx > 0 && text.charAt(idx - 1) == '.') return true; // ellipsis (".." / "...")
        if (!hasGap) return false; // avoid decimals (3.14) and inline abbreviations (U.S.A.)
        int wordStart = idx;
        while (wordStart > 0 && Character.isLetter(text.charAt(wordStart - 1))) wordStart--;
        int wordLen = idx - wordStart;
        if (wordLen <= 1) return false; // single-letter initial ("J. Cole", "A. B.")
        String word = text.substring(wordStart, idx);
        return !isCommonAbbreviation(word);
    }

    private static boolean isCommonAbbreviation(String word) {
        return word.equalsIgnoreCase("mr")
                || word.equalsIgnoreCase("mrs")
                || word.equalsIgnoreCase("ms")
                || word.equalsIgnoreCase("dr")
                || word.equalsIgnoreCase("st")
                || word.equalsIgnoreCase("jr")
                || word.equalsIgnoreCase("sr")
                || word.equalsIgnoreCase("vs")
                || word.equalsIgnoreCase("no");
    }

    private static boolean isStrongPunctuation(char c) {
        return c == '!' || c == '?' || c == ';' || c == ':'
                || c == '。' || c == '！' || c == '？' || c == '；' || c == '：'
                || c == '…' || c == '—' || c == '–' || c == '―'
                || c == '·' || c == '•' || c == '/' || c == '|' || c == '｜';
    }

    private static boolean isClausePunctuation(char c) {
        return c == ',' || c == '、' || c == '，' || c == '،';
    }

    private static boolean isOpeningDelimiter(char c) {
        return c == '(' || c == '[' || c == '{'
                || c == '（' || c == '［' || c == '【'
                || c == '「' || c == '『' || c == '《' || c == '〈';
    }

    private static boolean isClosingDelimiter(char c) {
        return c == ')' || c == ']' || c == '}'
                || c == '）' || c == '］' || c == '】'
                || c == '」' || c == '』' || c == '》' || c == '〉';
    }

    private static boolean isClosingQuote(char c) {
        return c == '"' || c == '”' || c == '’' || c == '\'';
    }

    private static boolean isTrailingPunctuation(char c) {
        return isStrongPunctuation(c) || isClausePunctuation(c) || c == '.' || isClosingDelimiter(c);
    }

    private static boolean isUnspacedCjk(char c) {
        return (c >= 0x3040 && c <= 0x30FF)
                || (c >= 0x3400 && c <= 0x4DBF)
                || (c >= 0x4E00 && c <= 0x9FFF)
                || (c >= 0xF900 && c <= 0xFAFF);
    }

    private static boolean isSpace(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c);
    }
}
