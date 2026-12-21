package com.eza.spicyex.lyrics.language;

/**
 * Lightweight Korean grapheme-to-phoneme pass for the "follow sound" (pronunciation)
 * romanization mode. Operates on decomposed jamo across syllable boundaries, then romanizes
 * with Revised-Romanization letter values.
 *
 * <p>Covers the common, visible lyric rules: resyllabification/liaison before ㅇ, ㅎ aspiration
 * and ㅎ-elision, palatalization (ㄷ/ㅌ + 이), obstruent nasalization (ㄱ/ㄷ/ㅂ + ㄴ/ㅁ), ㄹ→ㄴ
 * nasalization, ㄴ/ㄹ lateralization, and post-obstruent tensification (제23항). It is NOT a
 * full G2P: morphology-sensitive tensification (compounds, -(으)ㄹ futures) is not derived —
 * compound cases stay hardcoded and ㄹ-future cases go through the display bigram layer.
 * The "follow spelling" mode ({@link SpicyRomanizer#romanizeKorean}) stays the default.
 */
public final class SpicyKoreanG2P {
    private SpicyKoreanG2P() {
    }

    // Onset (초성) romanization, index 0..18.
    /** Revised-Romanization onset table; the spelling path shares it. */
    static final String[] ONSET = {
            "g", "kk", "n", "d", "tt", "r", "m", "b", "pp", "s", "ss", "", "j", "jj", "ch", "k", "t", "p", "h"
    };
    // Nucleus (중성) romanization, index 0..20.
    /** Revised-Romanization nucleus table; the spelling path shares it. */
    static final String[] VOWEL = {
            "a", "ae", "ya", "yae", "eo", "e", "yeo", "ye", "o", "wa", "wae", "oe", "yo", "u", "wo", "we", "wi", "yu", "eu", "ui", "i"
    };
    // Final realization of the 7 representative codas, by coda index used internally.
    // Index uses the standard final table 0..27 but only representative finals are ever romanized.
    private static final String[] CODA_ROMAN = new String[28];
    static {
        CODA_ROMAN[0] = "";
        CODA_ROMAN[1] = "k";   // ㄱ
        CODA_ROMAN[4] = "n";   // ㄴ
        CODA_ROMAN[7] = "t";   // ㄷ
        CODA_ROMAN[8] = "l";   // ㄹ
        CODA_ROMAN[16] = "m";  // ㅁ
        CODA_ROMAN[17] = "p";  // ㅂ
        CODA_ROMAN[21] = "ng"; // ㅇ
    }

    private static final int NUC_EO = 4, NUC_YEO = 6, NUC_UI = 19, NUC_I = 20; // ㅓ, ㅕ, ㅢ, ㅣ
    private static final int CODA_NONE = 0, CODA_G = 1, CODA_N = 4, CODA_NH = 6, CODA_D = 7, CODA_L = 8, CODA_LH = 15, CODA_M = 16, CODA_B = 17, CODA_NG = 21, CODA_H = 27;
    private static final int ON_G = 0, ON_N = 2, ON_D = 3, ON_R = 5, ON_M = 6, ON_B = 7, ON_J = 12, ON_JJ = 13, ON_CH = 14, ON_K = 15, ON_T = 16, ON_P = 17, ON_H = 18, ON_NULL = 11, ON_S = 9, ON_SS = 10;

    private static final int[] LIAISON_LEFT = {
            CODA_NONE, CODA_NONE, CODA_NONE, CODA_G, CODA_NONE, CODA_N, CODA_NONE, CODA_NONE,
            CODA_NONE, CODA_L, CODA_L, CODA_L, CODA_L, CODA_L, CODA_L, CODA_NONE,
            CODA_NONE, CODA_NONE, CODA_B, CODA_NONE, CODA_NONE, CODA_NG, CODA_NONE, CODA_NONE,
            CODA_NONE, CODA_NONE, CODA_NONE, CODA_NONE
    };
    private static final int[] LIAISON_MOVED = {
            ON_NULL, ON_G, 1, ON_S, ON_N, ON_J, ON_N, ON_D,
            ON_R, ON_G, ON_M, ON_B, ON_S, ON_T, ON_P, ON_R,
            ON_M, ON_B, ON_S, ON_S, ON_SS, ON_NULL, ON_J, ON_CH,
            ON_K, ON_T, ON_P, ON_NULL
    };
    private static final int[] CODA_REP = {
            CODA_NONE, CODA_G, CODA_G, CODA_NONE, CODA_N, CODA_N, CODA_N, CODA_D,
            CODA_L, CODA_G, CODA_M, CODA_L, CODA_L, CODA_L, CODA_B, CODA_L,
            CODA_M, CODA_B, CODA_B, CODA_D, CODA_D, CODA_NG, CODA_D, CODA_D,
            CODA_G, CODA_D, CODA_B, CODA_D
    };
    private static final String[] CODA_REP_ROMAN = new String[28];
    private static final String[] ASCII_STRINGS = new String[128];
    static {
        for (int i = 0; i < 28; i++) {
            String r = CODA_ROMAN[CODA_REP[i]];
            CODA_REP_ROMAN[i] = r == null ? "" : r;
        }
        for (int i = 0; i < 128; i++) {
            ASCII_STRINGS[i] = String.valueOf((char) i);
        }
    }

    public static String romanize(String text) {
        if (text == null) return null;
        java.util.List<String> pieces = romanizeReadablePieces(text);
        StringBuilder out = new StringBuilder(text.length() * 3);
        for (int i = 0, n = pieces.size(); i < n; i++) out.append(pieces.get(i));
        return out.toString();
    }

    static String codaRoman(int coda) {
        if (coda <= 0 || coda >= CODA_REP_ROMAN.length) return "";
        return CODA_REP_ROMAN[coda];
    }

    static String pronounceHangulForDisplay(String text) {
        if (text == null) return null;
        int len = text.length();
        StringBuilder out = new StringBuilder(len);
        int runStart = -1;
        for (int i = 0; i < len; ) {
            char c = text.charAt(i);
            if (c >= 0xAC00 && c <= 0xD7A3) {
                if (runStart < 0) runStart = i;
                i++;
            } else {
                if (runStart >= 0) {
                    appendPronouncedWordForDisplay(text, runStart, i, out);
                    runStart = -1;
                }
                if (Character.isHighSurrogate(c) && i + 1 < len) {
                    int cp = text.codePointAt(i);
                    out.appendCodePoint(cp);
                    i += Character.charCount(cp);
                } else {
                    out.append(c);
                    i++;
                }
            }
        }
        if (runStart >= 0) appendPronouncedWordForDisplay(text, runStart, len, out);
        return out.toString();
    }

    private static void appendPronouncedWordForDisplay(String src, int wStart, int wEnd, StringBuilder out) {
        int wLen = wEnd - wStart;
        if (wLen <= 0) return;
        // Fast check for the 6 hardcoded compounds (lengths 2, 3, or 4).
        if (wLen >= 2 && wLen <= 4) {
            char c0 = src.charAt(wStart);
            if (c0 == '눈') {
                if (wLen == 2 && src.charAt(wStart + 1) == '빛') { out.append("눈삗"); return; }
                if (wLen == 3 && src.charAt(wStart + 1) == '동' && src.charAt(wStart + 2) == '자') { out.append("눈똥자"); return; }
            } else if (c0 == '해' && wLen == 3 && src.charAt(wStart + 1) == '돋' && src.charAt(wStart + 2) == '이') {
                out.append("해도지"); return;
            } else if (c0 == '햇' && wLen == 2 && src.charAt(wStart + 1) == '살') {
                out.append("해쌀"); return;
            } else if (c0 == '색' && wLen == 3 && src.charAt(wStart + 1) == '연' && src.charAt(wStart + 2) == '필') {
                out.append("생년필"); return;
            } else if (c0 == '희' && wLen == 4 && src.charAt(wStart + 1) == '미'
                    && src.charAt(wStart + 2) == '해' && src.charAt(wStart + 3) == '져') {
                out.append("히미해저"); return;
            }
        }
        boolean rewriteFinalUiToE = false;
        boolean hasInnerUi = false;
        if (wLen > 1) {
            if (src.charAt(wEnd - 1) == '의'
                    && !(wLen == 2 && (src.charAt(wStart) == '주'
                        || src.charAt(wStart) == '회' || src.charAt(wStart) == '거'))) {
                rewriteFinalUiToE = true;
            } else {
                for (int i = wStart + 1; i < wEnd; i++) {
                    if (src.charAt(i) == '의') {
                        hasInnerUi = true;
                        break;
                    }
                }
            }
        }
        int[] syls = new int[wLen * 3];
        int count = 0;
        for (int i = wStart; i < wEnd; ) {
            char c = src.charAt(i);
            if (rewriteFinalUiToE && i == wEnd - 1) {
                c = '에';
            } else if (hasInnerUi && i > wStart && c == '의') {
                c = '이';
            }
            if (c >= 0xAC00 && c <= 0xD7A3) {
                int s = c - 0xAC00;
                int base = count * 3;
                syls[base] = s / 588;
                syls[base + 1] = (s % 588) / 28;
                syls[base + 2] = s % 28;
                count++;
                i++;
            } else {
                i += Character.isHighSurrogate(c) && i + 1 < wEnd && Character.isLowSurrogate(src.charAt(i + 1)) ? 2 : 1;
            }
        }
        applyRulesFlat(syls, count);
        for (int i = 0; i < count; i++) {
            int base = i * 3;
            out.append(compose(syls[base], syls[base + 1], syls[base + 2]));
        }
    }

    private static char compose(int onset, int vowel, int coda) {
        return (char) (0xAC00 + (onset * 588) + (vowel * 28) + coda);
    }

    static java.util.List<String> romanizeSyllablePieces(String text, boolean vn) {
        return romanizePronouncedSyllablePieces(pronounceHangulForDisplay(text), vn);
    }

    static java.util.List<String> romanizePronouncedSyllablePieces(String pronounced, boolean vn) {
        if (pronounced == null) return new java.util.ArrayList<>(0);
        int len = pronounced.length();
        java.util.ArrayList<String> pieces = new java.util.ArrayList<>(len);
        int prevCoda = 0;
        int runIndex = 0;
        for (int i = 0; i < len; ) {
            char c = pronounced.charAt(i);
            if (c >= 0xAC00 && c <= 0xD7A3) {
                int s = c - 0xAC00;
                int onsetIdx = s / 588;
                int vowelIdx = (s % 588) / 28;
                int codaIdx = s % 28;
                if (vowelIdx == NUC_UI && (onsetIdx != ON_NULL || runIndex > 0)) {
                    vowelIdx = NUC_I;
                }
                String onset = onsetIdx == ON_R && prevCoda == CODA_L ? "l" : ONSET[onsetIdx];
                String vowel = SpicyRomanizer.koreanDisplayVowel(vowelIdx, vn);
                String coda = codaRoman(codaIdx);
                if (onset.isEmpty() && coda.isEmpty()) {
                    pieces.add(vowel);
                } else {
                    pieces.add(onset + vowel + coda);
                }
                prevCoda = codaIdx;
                runIndex++;
                i++;
            } else if (c < 128) {
                pieces.add(ASCII_STRINGS[c]);
                if (Character.isWhitespace(c)) {
                    prevCoda = 0;
                    runIndex = 0;
                }
                i++;
            } else {
                int cp = pronounced.codePointAt(i);
                int cc = Character.charCount(cp);
                pieces.add(pronounced.substring(i, i + cc));
                if (Character.isWhitespace(cp)) {
                    prevCoda = 0;
                    runIndex = 0;
                }
                i += cc;
            }
        }
        return pieces;
    }

    static java.util.List<String> romanizeReadablePieces(String text) {
        return romanizeSyllablePieces(text);
    }

    static java.util.List<String> romanizeSyllablePieces(String text) {
        if (text == null) return new java.util.ArrayList<>(0);
        int n = text.length();
        java.util.ArrayList<String> pieces = new java.util.ArrayList<>(n);
        int[] run = new int[Math.min(n, 32) * 3];
        int runCount = 0;
        for (int i = 0; i < n; ) {
            char c = text.charAt(i);
            if (c >= 0xAC00 && c <= 0xD7A3) {
                int s = c - 0xAC00;
                int base = runCount * 3;
                if (base + 3 > run.length) {
                    run = java.util.Arrays.copyOf(run, run.length * 2);
                }
                run[base] = s / 588;
                run[base + 1] = (s % 588) / 28;
                run[base + 2] = s % 28;
                runCount++;
                i++;
            } else {
                if (runCount > 0) {
                    flushFlat(run, runCount, pieces);
                    runCount = 0;
                }
                if (c < 128) {
                    pieces.add(ASCII_STRINGS[c]);
                    i++;
                } else {
                    int cp = text.codePointAt(i);
                    int cc = Character.charCount(cp);
                    pieces.add(text.substring(i, i + cc));
                    i += cc;
                }
            }
        }
        if (runCount > 0) flushFlat(run, runCount, pieces);
        return pieces;
    }

    private static void flushFlat(int[] run, int count, java.util.List<String> out) {
        applyRulesFlat(run, count);
        int prevCoda = CODA_NONE;
        for (int i = 0; i < count; i++) {
            int base = i * 3;
            int onsetIdx = run[base];
            int vowelIdx = run[base + 1];
            int codaIdx = run[base + 2];
            String onset = (onsetIdx == ON_R && prevCoda == CODA_L) ? "l" : ONSET[onsetIdx];
            String vowel = VOWEL[vowelIdx];
            String coda = CODA_ROMAN[codaIdx];
            if (coda == null || coda.isEmpty()) {
                out.add(onset.isEmpty() ? vowel : onset + vowel);
            } else {
                out.add(onset + vowel + coda);
            }
            prevCoda = codaIdx;
        }
    }

    private static void applyRulesFlat(int[] run, int count) {
        for (int i = 0; i < count; i++) {
            int base = i * 3;
            int onset = run[base];
            // 표준발음법 제5항 다만 3: 져/쪄/쳐 are pronounced 저/쩌/처.
            if (run[base + 1] == NUC_YEO && (onset == ON_J || onset == ON_JJ || onset == ON_CH)) {
                run[base + 1] = NUC_EO;
            }
        }
        for (int i = 0; i + 1 < count; i++) {
            int curBase = i * 3;
            int nxtBase = curBase + 3;
            int coda = run[curBase + 2];
            if (coda == CODA_NONE) continue;

            int onset = run[nxtBase];
            int nuc = run[nxtBase + 1];

            if (onset == ON_NULL) {
                // --- before a vowel: liaison / ㅎ-elision ---
                if (coda == CODA_H) {                 // ㅎ + vowel → ㅎ drops
                    run[curBase + 2] = CODA_NONE;
                    continue;
                }
                int left = LIAISON_LEFT[coda];
                int moved = LIAISON_MOVED[coda];
                run[curBase + 2] = left;
                // palatalization: ㄷ/ㅌ moved before 이 → ㅈ/ㅊ
                if (nuc == NUC_I && moved == ON_D) moved = ON_J;
                else if (nuc == NUC_I && moved == ON_T) moved = ON_CH;
                // 제23항: a plain onset moved off a double coda tensifies after the
                // obstruent that stays behind (값이 → 갑씨, 없어 → 업써).
                if (isObstruentCoda(left)) moved = tenseOnset(moved);
                run[nxtBase] = moved;
                continue;
            }

            // --- before a consonant ---
            if (coda == CODA_NH || coda == CODA_LH) {
                run[curBase + 2] = coda == CODA_NH ? CODA_N : CODA_L;
                if (onset == ON_G) { run[nxtBase] = ON_K; continue; }
                if (onset == ON_D) { run[nxtBase] = ON_T; continue; }
                if (onset == ON_B) { run[nxtBase] = ON_P; continue; }
                if (onset == ON_J) { run[nxtBase] = ON_CH; continue; }
                if (onset == ON_S) { run[nxtBase] = ON_SS; continue; }
                coda = run[curBase + 2];
            }
            int rep = CODA_REP[coda];

            // ㅎ aspiration, both orders
            if (coda == CODA_H) {
                if (onset == ON_G) { run[nxtBase] = ON_K; run[curBase + 2] = CODA_NONE; continue; }
                if (onset == ON_D) { run[nxtBase] = ON_T; run[curBase + 2] = CODA_NONE; continue; }
                if (onset == ON_B) { run[nxtBase] = ON_P; run[curBase + 2] = CODA_NONE; continue; }
                if (onset == ON_J) { run[nxtBase] = ON_CH; run[curBase + 2] = CODA_NONE; continue; }
                if (onset == ON_S) { run[nxtBase] = ON_SS; run[curBase + 2] = CODA_NONE; continue; }
                rep = CODA_D; // ㅎ otherwise neutralizes to ㄷ before consonants
            } else if (onset == ON_H) {
                if (rep == CODA_G) { run[nxtBase] = ON_K; run[curBase + 2] = CODA_NONE; continue; }
                if (rep == CODA_D) { run[nxtBase] = ON_T; run[curBase + 2] = CODA_NONE; continue; }
                if (rep == CODA_B) { run[nxtBase] = ON_P; run[curBase + 2] = CODA_NONE; continue; }
            }

            run[curBase + 2] = rep;

            // tensification (제23항): plain ㄱㄷㅂㅅㅈ tense after an obstruent coda
            // (없지 → 업찌, 있게 → 읻께, 됐단 → 뙈딴).
            if (isObstruentCoda(rep)) run[nxtBase] = tenseOnset(onset);

            // obstruent nasalization: ㄱ/ㄷ/ㅂ + ㄴ/ㅁ
            if (onset == ON_N || onset == ON_M) {
                run[curBase + 2] = nasalizeStop(rep);
            }

            // ㄹ interactions
            if (onset == ON_R) {
                if (run[curBase + 2] == CODA_N || run[curBase + 2] == CODA_L) {
                    run[curBase + 2] = CODA_L;                  // lateralization (ㄴ→ㄹ before ㄹ; ㄹ+ㄹ)
                } else {
                    run[nxtBase] = ON_N;                        // ㄹ → ㄴ after other consonants
                    run[curBase + 2] = nasalizeStop(run[curBase + 2]);    // and the preceding stop nasalizes before new ㄴ
                }
            } else if (run[curBase + 2] == CODA_L && onset == ON_N) {
                run[nxtBase] = ON_R;                        // ㄹ + ㄴ → ㄹ + ㄹ
            }
        }
        for (int i = 0; i < count; i++) {
            int c = run[i * 3 + 2];
            if (c != CODA_NONE) run[i * 3 + 2] = CODA_REP[c];
        }
    }

    private static boolean isObstruentCoda(int rep) {
        return rep == CODA_G || rep == CODA_D || rep == CODA_B;
    }

    /** Plain ㄱㄷㅂㅅㅈ → tense ㄲㄸㅃㅆㅉ; other onsets unchanged. */
    private static int tenseOnset(int onset) {
        if (onset == ON_G) return 1;
        if (onset == ON_D) return 4;
        if (onset == ON_B) return 8;
        if (onset == ON_S) return ON_SS;
        if (onset == ON_J) return 13;
        return onset;
    }

    private static int nasalizeStop(int rep) {
        if (rep == CODA_G) return CODA_NG; // ㄱ → ㅇ
        if (rep == CODA_D) return CODA_N;  // ㄷ → ㄴ
        if (rep == CODA_B) return CODA_M;  // ㅂ → ㅁ
        return rep;
    }
}
