package com.eza.spicyex.lyrics.language;

import com.eza.spicyex.lyrics.reading.CodePointRanges;
import com.eza.spicyex.lyrics.reading.ReadingModels;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import com.eza.spicyex.settings.values.KoreanDisplayMode;
import com.eza.spicyex.lyrics.language.SpicyRomanizer;
import com.eza.spicyex.lyrics.reading.ReadingModels.CanonicalLine;
import com.eza.spicyex.lyrics.reading.ReadingModels.CanonicalSpanMapping;
import com.eza.spicyex.lyrics.reading.ReadingModels.ReadingAnnotation;
import com.eza.spicyex.lyrics.reading.ReadingModels.ReadingProvenance;
import com.eza.spicyex.lyrics.reading.ReadingModels.ReadingUnit;
import com.eza.spicyex.lyrics.reading.ReadingModels.ReadingUnitKind;

public final class KoreanReadingProcessor {
    private KoreanReadingProcessor() {}

    static List<String> alignPieces(List<String> pieces, String display) {
        int count = pieces.size();
        List<String> aligned = new ArrayList<>(count);
        int cursor = 0;
        int displayLen = display.length();
        for (int i = 0; i < count; i++) {
            String piece = pieces.get(i);
            if (piece.isEmpty()) {
                aligned.add("");
                continue;
            }
            if (piece.length() == 1 && Character.isWhitespace(piece.charAt(0))) {
                char ws = piece.charAt(0);
                if (cursor < displayLen && display.charAt(cursor) == ws) {
                    aligned.add(piece);
                    cursor++;
                    continue;
                }
                if (cursor > 0 && cursor < displayLen && display.charAt(cursor) == '-'
                        && (i + 1 >= count || !"-".equals(pieces.get(i + 1)))) {
                    aligned.add("-");
                    cursor++;
                    continue;
                }
                if (SpicyRomanizer.isRegexSpace(ws)) {
                    if (cursor < displayLen && display.charAt(cursor) == ' ') {
                        aligned.add(" ");
                        cursor++;
                    } else {
                        aligned.add("");
                    }
                    continue;
                }
            }
            int found = display.indexOf(piece, cursor);
            if (found < 0) return new ArrayList<>(pieces);
            aligned.add(found == cursor ? piece : display.substring(cursor, found) + piece);
            cursor = found + piece.length();
        }
        if (cursor < displayLen && !aligned.isEmpty()) {
            int last = aligned.size() - 1;
            aligned.set(last, aligned.get(last) + display.substring(cursor));
        }
        return aligned;
    }

    private static ReadingUnitKind kindFor(String source) {
        boolean hasHangul = false;
        boolean punctuationOnly = !source.isEmpty();
        for (int i = 0; i < source.length();) {
            int cp = source.codePointAt(i);
            if (Character.UnicodeScript.of(cp) == Character.UnicodeScript.HANGUL) hasHangul = true;
            int type = Character.getType(cp);
            boolean punctuation = (type >= Character.CONNECTOR_PUNCTUATION && type <= Character.OTHER_PUNCTUATION)
                    || (type >= Character.MATH_SYMBOL && type <= Character.OTHER_SYMBOL);
            punctuationOnly &= punctuation;
            i += Character.charCount(cp);
        }
        if (hasHangul) return ReadingUnitKind.TRANSFORMED;
        return punctuationOnly ? ReadingUnitKind.PUNCTUATION : ReadingUnitKind.PASSTHROUGH;
    }

    private static String groupAt(String text, int startCp) {
        String before = CodePointRanges.slice(text, new ReadingModels.TextRange(0, startCp));
        int group = 0;
        boolean inWord = false;
        for (int i = 0; i < before.length();) {
            int cp = before.codePointAt(i);
            if (Character.isWhitespace(cp)) {
                if (inWord) group++;
                inWord = false;
            } else {
                inWord = true;
            }
            i += Character.charCount(cp);
        }
        return "group-" + group;
    }

    public static ReadingAnnotation annotate(CanonicalLine canonical, KoreanDisplayMode mode) {
        KoreanDisplayMode effective = mode == null ? KoreanDisplayMode.RR_STANDARD : mode;
        SpicyRomanizer.KoreanRomanizeResult result = SpicyRomanizer.romanizeKoreanForDisplay(canonical.text, effective);
        List<String> aligned = alignPieces(result.syllablePieces, result.display);
        int alignedSize = aligned.size();
        List<ReadingUnit> units = new ArrayList<>();
        for (int index = 0; index < canonical.spanMappings.size(); index++) {
            CanonicalSpanMapping mapping = canonical.spanMappings.get(index);
            int previousEnd = index > 0 ? canonical.spanMappings.get(index - 1).canonicalRange.endCp : 0;
            StringBuilder text = new StringBuilder();
            int limit = Math.min(mapping.canonicalRange.endCp, alignedSize);
            for (int cp = previousEnd; cp < limit; cp++) text.append(aligned.get(cp));
            String source = CodePointRanges.slice(canonical.text, mapping.canonicalRange);
            units.add(new ReadingUnit(mapping.canonicalRange, text.toString(), kindFor(source),
                    groupAt(canonical.text, mapping.canonicalRange.startCp),
                    Collections.singletonList(mapping.spanId)));
        }
        return new ReadingAnnotation("Korean", effective.value, ReadingProvenance.LOCAL, units);
    }

    public static String join(ReadingAnnotation annotation) {
        StringBuilder out = new StringBuilder();
        for (ReadingUnit unit : annotation.units) out.append(unit.text);
        return out.toString();
    }
}
