package com.eza.spicyex.lyrics.language;

import com.eza.spicyex.lyrics.ChineseCharacterForm;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Text guess of whether a Chinese song is sung in Cantonese or Mandarin ({@code tone-rhyme-v6}).
 * The decision combines line-end rhyme evidence (chance-adjusted z-score plus unbiased exclusive
 * pair difference), same-length and cross-length ({@code |Δlen| <= 2}) upper-half Jyutping
 * tone-melody parallelism, and Cantonese-only function characters through one fitted logistic.
 *
 * <p>Readings come from this app's own engines: Standard Pinyin (pinyin4j) for Mandarin finals
 * and the Jyutping lexicon, read through the revision 2 lookup form without the ng insertion.
 */
public final class ChineseSongGuess {
    public static final String REVISION = "tone-rhyme-v6";
    public static final String YUE = "yue";
    public static final String CMN = "cmn";

    /**
     * Cantonese-only function characters. Two different ones decide a song as Cantonese. Characters
     * that also occur in Mandarin (晒/曬, 郁, 咩, 畀/俾) are excluded.
     */
    private static final String CANTONESE_MARKERS = "嘅咗啲冇唔佢喺嘢嚟睇乜嗰哋搵啱攞諗瞓噉咁啩喎囉嗮冚揸嘥攰";
    private static final int CANTONESE_MARKER_THRESHOLD = 2;
    /** Chance that two unrelated line endings share a rhyme key under each reading. */
    static final double MANDARIN_CHANCE_COLLISION = 0.105;
    static final double JYUTPING_CHANCE_COLLISION = 0.0508;
    static final double WEIGHT_RHYME_Z = 0.4223;
    static final double WEIGHT_RHYME_EXCL = 1.2358;
    static final double WEIGHT_TONE_EXCESS = 18.0199;
    static final double WEIGHT_CROSS_TONE_EXCESS = 15.2764;
    static final double WEIGHT_MARKERS = 3.3197;
    static final double WEIGHT_BIAS = -8.5115;
    static final double DECISION_HIGH = 0.9;
    static final double DECISION_LOW = 0.1;
    /** Below this many usable lines the text evidence is unreliable. */
    static final int MIN_DECISION_LINES = 12;
    private static final int TONE_MIN_LINE_LENGTH = 5;
    private static final int CROSS_TONE_MAX_LEN_DIFF = 2;
    private static final Map<String, String> MANDARIN_RHYMES = new HashMap<>();
    private static final String[] PINYIN_INITIALS = {
            "zh", "ch", "sh", "b", "p", "m", "f", "d", "t", "n", "l", "g", "k", "h",
            "j", "q", "x", "r", "z", "c", "s"};
    private static final String[] JYUTPING_INITIALS = {
            "gw", "kw", "ng", "b", "p", "m", "f", "d", "t", "n", "l", "g", "k", "h",
            "z", "c", "s", "j", "w"};

    static {
        String[][] rows = {{"ie", "e"}, {"üe", "e"}, {"o", "e"}, {"uo", "o"}, {"ong", "eng"},
                {"iong", "eng"}, {"ing", "eng"}, {"in", "en"}, {"un", "en"}, {"ün", "en"},
                {"ui", "ei"}, {"iu", "ou"}, {"ü", "i"}};
        for (String[] row : rows) MANDARIN_RHYMES.put(row[0], row[1]);
    }

    private ChineseSongGuess() {}

    /** One document's evidence and decision. {@link #language} is null when undecided. */
    public static final class Result {
        public final String language;
        public final int lineCount;
        public final int cantoneseOnlyPairs;
        public final int mandarinOnlyPairs;
        public final int cantoneseMarkers;
        public final double jyutpingZ;
        public final double mandarinZ;
        public final double toneExcess;
        public final double crossToneExcess;
        public final double probability;

        Result(String language, int lineCount, int cantoneseOnlyPairs, int mandarinOnlyPairs,
               int cantoneseMarkers, double jyutpingZ, double mandarinZ, double toneExcess,
               double crossToneExcess, double probability) {
            this.language = language;
            this.lineCount = lineCount;
            this.cantoneseOnlyPairs = cantoneseOnlyPairs;
            this.mandarinOnlyPairs = mandarinOnlyPairs;
            this.cantoneseMarkers = cantoneseMarkers;
            this.jyutpingZ = jyutpingZ;
            this.mandarinZ = mandarinZ;
            this.toneExcess = toneExcess;
            this.crossToneExcess = crossToneExcess;
            this.probability = probability;
        }
    }

    /** Rhyme keys of one line ending; either is null when the reading is unknown. */
    static final class RhymeKey {
        final String pinyin;
        final String jyutping;

        RhymeKey(String pinyin, String jyutping) {
            this.pinyin = pinyin;
            this.jyutping = jyutping;
        }
    }

    private static final java.util.regex.Pattern BRACKET_PATTERN =
            java.util.regex.Pattern.compile("\\[[^\\]]*\\]");

    public static Result guess(List<String> lines) {
        List<String> accepted = cleanLines(lines);
        Set<Character> markers = new LinkedHashSet<>();
        List<RhymeKey> keys = new ArrayList<>(accepted.size());
        List<String> hans = new ArrayList<>(accepted.size());
        List<String> lookups = new ArrayList<>(accepted.size());
        for (String line : accepted) {
            for (int i = 0; i < line.length(); i++) {
                if (CANTONESE_MARKERS.indexOf(line.charAt(i)) >= 0) markers.add(line.charAt(i));
            }
            String han = hanOf(line);
            String lookup = ChineseCharacterConverter.cantoneseLookupForm(han);
            hans.add(han);
            lookups.add(lookup);
            keys.add(rhymeKey(han, lookup));
        }
        int cantoneseOnly = 0, mandarinOnly = 0, rhymePairs = 0, sharedJyutping = 0, sharedMandarin = 0;
        for (int distance = 1; distance <= 2; distance++) {
            for (int i = 0; i + distance < keys.size(); i++) {
                RhymeKey a = keys.get(i), b = keys.get(i + distance);
                if (a.pinyin == null || b.pinyin == null || a.jyutping == null || b.jyutping == null) continue;
                rhymePairs++;
                boolean canto = a.jyutping.equals(b.jyutping);
                boolean mando = a.pinyin.equals(b.pinyin);
                if (canto) sharedJyutping++;
                if (mando) sharedMandarin++;
                if (canto && !mando) cantoneseOnly++;
                if (mando && !canto) mandarinOnly++;
            }
        }
        double jyutpingZ = zScore(sharedJyutping, rhymePairs, JYUTPING_CHANCE_COLLISION);
        double mandarinZ = zScore(sharedMandarin, rhymePairs, MANDARIN_CHANCE_COLLISION);
        int pairScale = Math.max(1, 2 * accepted.size() - 3);
        double rhymeExcl = (cantoneseOnly - mandarinOnly) / Math.sqrt(pairScale);
        int markerCount = markers.size();
        List<ToneLine> toneLines = buildToneLines(hans, lookups);
        double toneExcess = sameLengthToneExcess(toneLines);
        double crossToneExcess = crossLengthToneExcess(toneLines);
        double logit = WEIGHT_RHYME_Z * (jyutpingZ - mandarinZ)
                + WEIGHT_RHYME_EXCL * rhymeExcl
                + WEIGHT_TONE_EXCESS * toneExcess
                + WEIGHT_CROSS_TONE_EXCESS * crossToneExcess
                + WEIGHT_MARKERS * Math.min(markerCount, 3)
                + WEIGHT_BIAS;
        double probability = 1.0 / (1.0 + Math.exp(-logit));
        String language = markerCount >= CANTONESE_MARKER_THRESHOLD ? YUE
                : accepted.size() < MIN_DECISION_LINES ? null
                : probability > DECISION_HIGH ? YUE
                : probability < DECISION_LOW ? CMN : null;
        return new Result(language, accepted.size(), cantoneseOnly, mandarinOnly, markerCount,
                jyutpingZ, mandarinZ, toneExcess, crossToneExcess, probability);
    }

    private static double zScore(int observed, int pairs, double chance) {
        double expected = pairs * chance;
        return expected > 0 ? (observed - expected) / Math.sqrt(expected * (1 - chance)) : 0;
    }

    /** Timestamps, credit lines, repeated choruses and one-character lines carry no evidence. */
    static List<String> cleanLines(List<String> lines) {
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        if (lines == null) return new ArrayList<>();
        for (String raw : lines) {
            if (raw == null) continue;
            String stripped = raw.indexOf('[') >= 0 ? BRACKET_PATTERN.matcher(raw).replaceAll("") : raw;
            String line = jsTrim(stripped);
            if (line.isEmpty() || line.indexOf(':') >= 0 || line.indexOf('：') >= 0
                    || hanCount(line) < 2) continue;
            unique.add(line);
        }
        return new ArrayList<>(unique);
    }

    private static int hanCount(String line) {
        int count = 0;
        for (int i = 0; i < line.length(); i++) {
            if (isHan(line.charAt(i))) {
                count++;
                if (count >= 2) return count;
            }
        }
        return count;
    }

    static boolean isHan(char c) {
        return (c >= '㐀' && c <= '鿿') || (c >= '豈' && c <= '﫿');
    }

    private static String hanOf(String line) {
        StringBuilder out = new StringBuilder(line.length());
        for (int i = 0; i < line.length(); i++) if (isHan(line.charAt(i))) out.append(line.charAt(i));
        return out.toString();
    }

    private static String jsTrim(String value) {
        int start = 0, end = value.length();
        while (start < end && jsSpace(value.charAt(start))) start++;
        while (end > start && jsSpace(value.charAt(end - 1))) end--;
        return value.substring(start, end);
    }

    private static boolean jsSpace(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c) || c == '﻿';
    }

    /** Keys of the line-final Han character of {@code han}, a line's Han characters. */
    static RhymeKey rhymeKey(String han) {
        return rhymeKey(han, ChineseCharacterConverter.cantoneseLookupForm(han));
    }

    private static RhymeKey rhymeKey(String han, String lookup) {
        char ending = han.charAt(han.length() - 1);
        char lookupEnding = lookup.length() == han.length() ? lookup.charAt(lookup.length() - 1) : ending;
        return new RhymeKey(pinyinKey(endingPinyin(han)),
                jyutpingKey(JyutpingRomanizer.characterReading(lookupEnding)));
    }

    /**
     * The toneless Standard Pinyin of the line's last character, read in the context of the line
     * so phrase readings apply (什麼 ends in me, not the single-character ma). The phrase table is
     * simplified, so the line is read through its simplified form when that keeps every character.
     * Falls back to the character alone when the reading does not align one syllable per character.
     */
    private static String endingPinyin(String han) {
        String simplified = ChineseCharacterConverter.convert(han, ChineseCharacterForm.SIMPLIFIED);
        if (simplified.length() == han.length()) han = simplified;
        String line = SpicyJapaneseChineseProcessor.romanizeChinesePinyinLine(han, false);
        if (line != null) {
            String lastToken = lastWhitespaceTokenIfCountMatches(line, han.length());
            if (lastToken != null) {
                String last = normalizePinyin(lastToken);
                if (last != null) return last;
            }
        }
        return pinyinSyllable(han.charAt(han.length() - 1));
    }

    private static String lastWhitespaceTokenIfCountMatches(String line, int expectedCount) {
        int len = line.length();
        int count = 0;
        int lastStart = -1;
        int lastEnd = -1;
        int i = 0;
        while (i < len) {
            while (i < len && Character.isWhitespace(line.charAt(i))) i++;
            if (i >= len) break;
            int start = i;
            while (i < len && !Character.isWhitespace(line.charAt(i))) i++;
            count++;
            if (count > expectedCount) return null;
            lastStart = start;
            lastEnd = i;
        }
        return (count == expectedCount && lastStart >= 0) ? line.substring(lastStart, lastEnd) : null;
    }

    private static String normalizePinyin(String value) {
        int s = 0, e = value.length();
        while (s < e && value.charAt(s) <= ' ') s++;
        while (e > s && value.charAt(e - 1) <= ' ') e--;
        if (s >= e) return null;
        boolean cleanLower = true;
        for (int i = s; i < e; i++) {
            char c = value.charAt(i);
            if (!((c >= 'a' && c <= 'z' && c != 'v') || c == 'ü')) {
                cleanLower = false;
                break;
            }
        }
        if (cleanLower) return (s == 0 && e == value.length()) ? value : value.substring(s, e);
        String out = value.substring(s, e).toLowerCase(Locale.ROOT).replace("u:", "ü").replace('v', 'ü');
        return isPinyinLetters(out) ? out : null;
    }

    private static boolean isPinyinLetters(String s) {
        if (s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!((c >= 'a' && c <= 'z') || c == 'ü')) return false;
        }
        return true;
    }

    /** The toneless Standard Pinyin syllable of one character, or null. */
    private static String pinyinSyllable(char c) {
        String value = SpicyJapaneseChineseProcessor.romanizeChinesePinyinLine(String.valueOf(c), false);
        if (value == null) return null;
        int s = 0, e = value.length();
        while (s < e && value.charAt(s) <= ' ') s++;
        while (e > s && value.charAt(e - 1) <= ' ') e--;
        if (s >= e) return null;
        int space = value.indexOf(' ', s);
        if (space > s && space < e) e = space;
        return normalizePinyin(value.substring(s, e));
    }

    /**
     * Rhyme key of a toneless pinyin syllable. The final follows pinyin-pro: y/w are dropped,
     * the initial is stripped, and u after j/q/x is ü. The medial before a/e/o/ê is then
     * stripped and the finals merge into Mandarin rhyme groups.
     */
    static String pinyinKey(String syllable) {
        if (syllable == null || syllable.isEmpty()) return null;
        String s = syllable.replace('v', 'ü');
        String fin;
        if (s.startsWith("y") || s.startsWith("w")) {
            fin = s.substring(1);
        } else {
            String initial = "";
            for (String candidate : PINYIN_INITIALS) {
                if (s.startsWith(candidate)) {
                    initial = candidate;
                    break;
                }
            }
            fin = s.substring(initial.length());
            if (("j".equals(initial) || "q".equals(initial) || "x".equals(initial)) && fin.startsWith("u")) {
                fin = "ü" + fin.substring(1);
            }
        }
        if (fin.length() > 1 && "iuü".indexOf(fin.charAt(0)) >= 0 && "aeoê".indexOf(fin.charAt(1)) >= 0) {
            fin = fin.substring(1);
        }
        if (fin.isEmpty()) return null;
        String merged = MANDARIN_RHYMES.get(fin);
        return merged == null ? fin : merged;
    }

    /**
     * Rhyme key of a Jyutping reading: the first syllable without tone and initial, with the
     * v4 groups. -m/-n codas merge, -p/-t stops merge, and yun/yut join in/it; -ng and -k stay.
     */
    static String jyutpingKey(String reading) {
        if (reading == null) return null;
        int len = reading.length();
        int s = 0;
        while (s < len && reading.charAt(s) <= ' ') s++;
        int e = s;
        while (e < len && !Character.isWhitespace(reading.charAt(e))) e++;
        if (e > s) {
            char last = reading.charAt(e - 1);
            if (last >= '0' && last <= '9') e--;
        }
        if (s >= e) return null;
        String syllable = (s == 0 && e == len) ? reading : reading.substring(s, e);
        String fin = syllable;
        for (String candidate : JYUTPING_INITIALS) {
            if (syllable.startsWith(candidate)) {
                fin = syllable.substring(candidate.length());
                break;
            }
        }
        if (fin.isEmpty()) fin = syllable;
        int fLen = fin.length();
        char tail = fin.charAt(fLen - 1);
        if (tail == 'm' || tail == 'n') {
            if (fLen == 3 && fin.charAt(0) == 'y' && fin.charAt(1) == 'u') return "iN";
            return fin.substring(0, fLen - 1) + 'N';
        }
        if (tail == 'p' || tail == 't') {
            if (fLen == 3 && fin.charAt(0) == 'y' && fin.charAt(1) == 'u') return "iT";
            return fin.substring(0, fLen - 1) + 'T';
        }
        return fin;
    }

    /** 0243-style pitch classes: tone 4 lowest, 6 low-mid, 3/5 mid, 1/2 high; -1 when unknown. */
    static int toneClass(String syllable) {
        if (syllable == null || syllable.isEmpty()) return -1;
        return toneClassChar(syllable.charAt(syllable.length() - 1));
    }

    private static int toneClassChar(char last) {
        switch (last) {
            case '4': return 0;
            case '6': return 1;
            case '3': case '5': return 2;
            case '1': case '2': return 3;
            default: return -1;
        }
    }

    /** In-context Jyutping tone classes of a line's Han characters. */
    static int[] toneClasses(String han) {
        return toneClasses(han, ChineseCharacterConverter.cantoneseLookupForm(han));
    }

    private static int[] toneClasses(String han, String lookup) {
        int[] tones = new int[han.length()];
        java.util.Arrays.fill(tones, -1);
        int index = 0;
        for (JyutpingRomanizer.Segment segment : JyutpingRomanizer.walkWithLookupForm(han, lookup, false).segments) {
            String reading = segment.reading;
            if (reading != null && !reading.isEmpty()) {
                int segLen = segment.length;
                if (segLen == 1) {
                    int s = 0, e = reading.length();
                    while (s < e && reading.charAt(s) <= ' ') s++;
                    while (e > s && reading.charAt(e - 1) <= ' ') e--;
                    boolean single = s < e;
                    for (int p = s; p < e && single; p++) {
                        if (Character.isWhitespace(reading.charAt(p))) single = false;
                    }
                    if (single && index < tones.length) {
                        tones[index] = toneClassChar(reading.charAt(e - 1));
                    }
                } else {
                    // Count whitespace-delimited syllables without regex split.
                    int count = 0;
                    int p = 0, rLen = reading.length();
                    while (p < rLen) {
                        while (p < rLen && Character.isWhitespace(reading.charAt(p))) p++;
                        if (p >= rLen) break;
                        while (p < rLen && !Character.isWhitespace(reading.charAt(p))) p++;
                        count++;
                    }
                    if (count == segLen) {
                        int k = 0;
                        p = 0;
                        while (p < rLen && index + k < tones.length) {
                            while (p < rLen && Character.isWhitespace(reading.charAt(p))) p++;
                            if (p >= rLen) break;
                            while (p < rLen && !Character.isWhitespace(reading.charAt(p))) p++;
                            tones[index + k] = toneClassChar(reading.charAt(p - 1));
                            k++;
                        }
                    }
                }
            }
            index += segment.length;
        }
        return tones;
    }

    private static final class ToneLine {
        final String han;
        final int[] tones;

        ToneLine(String han, String lookup) {
            this.han = han;
            this.tones = toneClasses(han, lookup);
        }
    }

    private static List<ToneLine> buildToneLines(List<String> hans) {
        List<ToneLine> lines = new ArrayList<>(hans.size());
        for (String han : hans) {
            if (han.length() >= TONE_MIN_LINE_LENGTH) {
                lines.add(new ToneLine(han, ChineseCharacterConverter.cantoneseLookupForm(han)));
            }
        }
        return lines;
    }

    private static List<ToneLine> buildToneLines(List<String> hans, List<String> lookups) {
        List<ToneLine> lines = new ArrayList<>(hans.size());
        for (int i = 0; i < hans.size(); i++) {
            String han = hans.get(i);
            if (han.length() >= TONE_MIN_LINE_LENGTH) lines.add(new ToneLine(han, lookups.get(i)));
        }
        return lines;
    }

    /**
     * Upper-half mean of per-line tone excess among same-length lines. Each line takes its best
     * forward partner agreement minus its best reversed partner agreement across the length group;
     * averaging the top {@code ceil(n/2)} lines prevents unpartnered chorus/bridge buckets from
     * diluting strong verse parallelism.
     */
    static double toneExcess(List<String> hans) {
        return sameLengthToneExcess(buildToneLines(hans));
    }

    /**
     * Upper-half mean of per-line sliding tone excess across lines differing by at most two Han
     * characters ({@code |len(a) - len(b)| <= 2}), catching melodic parallelism despite extra
     * pickup syllables, backing-vocal echoes, or uneven provider line splits.
     */
    static double crossToneExcess(List<String> hans) {
        return crossLengthToneExcess(buildToneLines(hans));
    }

    private static double sameLengthToneExcess(List<ToneLine> toneLines) {
        Map<Integer, List<ToneLine>> groups = new LinkedHashMap<>();
        for (ToneLine line : toneLines) {
            groups.computeIfAbsent(line.han.length(), length -> new ArrayList<>()).add(line);
        }
        List<Double> diffs = new ArrayList<>();
        for (List<ToneLine> group : groups.values()) {
            if (group.size() < 2) continue;
            for (ToneLine line : group) {
                double best = 0, reversed = 0;
                int len = line.han.length();
                for (ToneLine partner : group) {
                    if (partner == line || sameCharacterRatio(line.han, 0, partner.han, 0, len) > 0.6) continue;
                    best = Math.max(best, toneAgreement(line.tones, 0, line.han, partner.tones, 0, partner.han, len, false));
                    reversed = Math.max(reversed, toneAgreement(line.tones, 0, line.han, partner.tones, 0, partner.han, len, true));
                }
                diffs.add(best - reversed);
            }
        }
        return topHalfMean(diffs);
    }

    private static double crossLengthToneExcess(List<ToneLine> toneLines) {
        List<Double> diffs = new ArrayList<>();
        for (int i = 0; i < toneLines.size(); i++) {
            ToneLine line = toneLines.get(i);
            int li = line.han.length();
            double best = 0, reversed = 0;
            boolean hadPartner = false;
            for (int j = 0; j < toneLines.size(); j++) {
                if (i == j) continue;
                ToneLine partner = toneLines.get(j);
                int lj = partner.han.length();
                int diff = Math.abs(li - lj);
                if (diff > CROSS_TONE_MAX_LEN_DIFF) continue;
                int width = Math.min(li, lj);
                for (int shift = 0; shift <= diff; shift++) {
                    int oi = li > lj ? shift : 0;
                    int oj = lj > li ? shift : 0;
                    if (sameCharacterRatio(line.han, oi, partner.han, oj, width) > 0.6) continue;
                    hadPartner = true;
                    best = Math.max(best, toneAgreement(line.tones, oi, line.han, partner.tones, oj, partner.han, width, false));
                    reversed = Math.max(reversed, toneAgreement(line.tones, oi, line.han, partner.tones, oj, partner.han, width, true));
                }
            }
            if (hadPartner) diffs.add(best - reversed);
        }
        return topHalfMean(diffs);
    }

    private static double topHalfMean(List<Double> diffs) {
        if (diffs.isEmpty()) return 0;
        java.util.Collections.sort(diffs, java.util.Collections.reverseOrder());
        int take = (diffs.size() + 1) / 2;
        double sum = 0;
        for (int i = 0; i < take; i++) sum += diffs.get(i);
        return sum / take;
    }

    private static double toneAgreement(int[] tones, int oa, String han,
                                        int[] partner, int ob, String partnerHan,
                                        int width, boolean reversed) {
        int matches = 0, compared = 0;
        for (int i = 0; i < width; i++) {
            int j = reversed ? (ob + width - 1 - i) : (ob + i);
            if (han.charAt(oa + i) == partnerHan.charAt(j) || tones[oa + i] < 0 || partner[j] < 0) continue;
            compared++;
            if (tones[oa + i] == partner[j]) matches++;
        }
        return compared >= 3 ? (double) matches / compared : 0;
    }

    private static double sameCharacterRatio(String han, int oa, String partnerHan, int ob, int width) {
        if (width <= 0) return 1;
        int same = 0;
        for (int i = 0; i < width; i++) if (han.charAt(oa + i) == partnerHan.charAt(ob + i)) same++;
        return (double) same / width;
    }
}
