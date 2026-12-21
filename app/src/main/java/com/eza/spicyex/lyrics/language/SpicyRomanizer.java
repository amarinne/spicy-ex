package com.eza.spicyex.lyrics.language;

import com.eza.spicyex.lyrics.SpicyTextDetection;


import com.eza.spicyex.settings.values.KoreanDisplayMode;
import com.eza.spicyex.lyrics.SyllableSegment;


import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Collections;

import com.eza.spicyex.lyrics.reading.DefaultCanonicalLineBuilder;
import com.eza.spicyex.lyrics.reading.ReadingModels.CanonicalLine;
import com.eza.spicyex.lyrics.reading.ReadingModels.CanonicalSpanMapping;
import com.eza.spicyex.lyrics.reading.ReadingModels.ParagraphProvenance;
import com.eza.spicyex.lyrics.reading.ReadingModels.ParsedLine;
import com.eza.spicyex.lyrics.reading.ReadingModels.SourceSpan;

/**
 * Android port of Spicy fork romanization behavior.
 *
 * Current exact port:
 * - Cyrillic BGN/PCGN transliteration + ASCII simplification from Fork/Romanization.ts
 * - Script priority/detection shape from ProcessLyrics.ts
 *
 * Pending platform ports:
 * - Japanese furigana renderer wiring
 * - Chinese jyutping package behavior
 *
 * Current Android-native ports/adapters:
 * - Korean aromanize-compatible table romanizer (RR letter values, no pronunciation rules)
 * - Greek romanization data path
 *
 * Cyrillic scope: Russian-oriented BGN/PCGN simplification. Shared Cyrillic glyphs
 * that differ in Ukrainian (e.g. г→h, и→y) keep Russian values. Hard/soft signs and
 * ё are simplified for lyric readability (see docs/ROMANIZATION_AUDIT_BACKLOG.md).
 */
public final class SpicyRomanizer {
    private static final Map<Integer, String> BGN_PCGN = new HashMap<>();
    private static final Map<Integer, String> GREEK = new HashMap<>();

    private static final String[] HANGUL_VOWEL_VN = {"a", "ê", "ya", "yê", "o", "ê", "yo", "yê", "ô", "wa", "wê", "wê", "yô", "u", "wo", "wê", "wi", "yu", "ư", "ưi", "i"};
    private static final String[] HANGUL_FINAL = {"", "k", "k", "ks", "n", "nj", "nh", "t", "l", "lk", "lm", "lb", "ls", "lt", "lp", "lh", "m", "p", "ps", "t", "t", "ng", "t", "t", "k", "t", "p", "t"};
    private static final String[] HANGUL_FINAL_LIAISON = {"", "g", "kk", "ks", "n", "nj", "nh", "d", "r", "lg", "lm", "lb", "ls", "lt", "lp", "lh", "m", "b", "bs", "s", "ss", "ng", "j", "ch", "k", "t", "p", "h"};
    private static final java.util.Set<String> KOREAN_DEPENDENT_NOUNS_AFTER_L = new java.util.HashSet<>(java.util.Arrays.asList(
            "수", "것", "곳", "때", "거", "거야", "게", "줄", "지", "데", "리", "만큼", "뻔", "적"));

    static {
        put("а", "a");
        put("б", "b");
        put("в", "v");
        put("г", "g");
        put("д", "d");
        put("е", "e");
        put("ё", "yo");
        put("ж", "zh");
        put("з", "z");
        put("и", "i");
        put("й", "y");
        put("к", "k");
        put("л", "l");
        put("м", "m");
        put("н", "n");
        put("о", "o");
        put("п", "p");
        put("р", "r");
        put("с", "s");
        put("т", "t");
        put("у", "u");
        put("ф", "f");
        put("х", "kh");
        put("ц", "ts");
        put("ч", "ch");
        put("ш", "sh");
        put("щ", "shch");
        put("ъ", "");
        put("ы", "y");
        put("ь", "");
        put("э", "e");
        put("ю", "yu");
        put("я", "ya");

        put("є", "ye");
        put("і", "i");
        put("ї", "yi");
        put("ґ", "g");
        put("ѝ", "i");
        put("ѓ", "g");
        put("ќ", "k");
        put("ѕ", "dz");
        put("ђ", "dj");
        put("ћ", "c");
        put("љ", "lj");
        put("њ", "nj");
        put("џ", "dz");

        put("А", "A");
        put("Б", "B");
        put("В", "V");
        put("Г", "G");
        put("Д", "D");
        put("Е", "E");
        put("Ё", "Yo");
        put("Ж", "Zh");
        put("З", "Z");
        put("И", "I");
        put("Й", "Y");
        put("К", "K");
        put("Л", "L");
        put("М", "M");
        put("Н", "N");
        put("О", "O");
        put("П", "P");
        put("Р", "R");
        put("С", "S");
        put("Т", "T");
        put("У", "U");
        put("Ф", "F");
        put("Х", "Kh");
        put("Ц", "Ts");
        put("Ч", "Ch");
        put("Ш", "Sh");
        put("Щ", "Shch");
        put("Ъ", "");
        put("Ы", "Y");
        put("Ь", "");
        put("Э", "E");
        put("Ю", "Yu");
        put("Я", "Ya");
        put("Є", "Ye");
        put("І", "I");
        put("Ї", "Yi");
        put("Ґ", "G");
        put("Ѓ", "G");
        put("Ќ", "K");
        put("Ѕ", "Dz");
        put("Ђ", "Dj");
        put("Ћ", "C");
        put("Љ", "Lj");
        put("Њ", "Nj");
        put("Џ", "Dz");

        putGreek("Α", "A"); putGreek("α", "a");
        putGreek("Β", "V"); putGreek("β", "v");
        putGreek("Γ", "G"); putGreek("γ", "g");
        putGreek("Δ", "D"); putGreek("δ", "d");
        putGreek("Ε", "E"); putGreek("ε", "e");
        putGreek("Ζ", "Z"); putGreek("ζ", "z");
        putGreek("Η", "I"); putGreek("η", "i");
        putGreek("Θ", "Th"); putGreek("θ", "th");
        putGreek("Ι", "I"); putGreek("ι", "i");
        putGreek("Κ", "K"); putGreek("κ", "k");
        putGreek("Λ", "L"); putGreek("λ", "l");
        putGreek("Μ", "M"); putGreek("μ", "m");
        putGreek("Ν", "N"); putGreek("ν", "n");
        putGreek("Ξ", "X"); putGreek("ξ", "x");
        putGreek("Ο", "O"); putGreek("ο", "o");
        putGreek("Π", "P"); putGreek("π", "p");
        putGreek("Ρ", "R"); putGreek("ρ", "r");
        putGreek("Σ", "S"); putGreek("σ", "s"); putGreek("ς", "s");
        putGreek("Τ", "T"); putGreek("τ", "t");
        putGreek("Υ", "Y"); putGreek("υ", "y");
        putGreek("Φ", "F"); putGreek("φ", "f");
        putGreek("Χ", "Ch"); putGreek("χ", "ch");
        putGreek("Ψ", "Ps"); putGreek("ψ", "ps");
        putGreek("Ω", "O"); putGreek("ω", "o");

    }

    private SpicyRomanizer() {
    }

    public static boolean canRomanizeLocally(String text, String wholeSongText, String language) {
        return canRomanizeLocally(text, SpicyTextDetection.detectPresentScripts(wholeSongText, language, ""), language);
    }

    public static boolean canRomanizeLocally(String text, List<SpicyTextDetection.Script> scripts, String language) {
        if (text == null || text.trim().isEmpty()) return false;
        return (scripts.contains(SpicyTextDetection.Script.JAPANESE) && SpicyJapaneseChineseProcessor.canRomanizeJapanese(text))
                || (scripts.contains(SpicyTextDetection.Script.CHINESE) && SpicyTextDetection.itemChineseTest(text))
                || (scripts.contains(SpicyTextDetection.Script.CYRILLIC) && SpicyTextDetection.itemCyrillicTest(text))
                || (scripts.contains(SpicyTextDetection.Script.KOREAN) && SpicyTextDetection.itemKoreanTest(text))
                || (scripts.contains(SpicyTextDetection.Script.GREEK) && SpicyTextDetection.itemGreekTest(text));
    }

    public static String romanizeLine(String text, String wholeSongText, String language, RomanizationOptions opts) {
        return romanizeLine(text, SpicyTextDetection.detectPresentScripts(wholeSongText, language, ""), language, opts);
    }

    public static String romanizeLine(String text, List<SpicyTextDetection.Script> scripts, String language, RomanizationOptions opts) {
        if (text == null || text.trim().isEmpty()) return text;
        if (opts == null) opts = RomanizationOptions.DEFAULTS;
        String result = Normalizer.normalize(text, Normalizer.Form.NFKC);
        boolean changed = false;

        for (SpicyTextDetection.Script script : scripts) {
            if (script == SpicyTextDetection.Script.JAPANESE && SpicyJapaneseChineseProcessor.canRomanizeJapanese(result)) {
                result = SpicyJapaneseChineseProcessor.romanizeJapaneseLine(result);
                changed = true;
            } else if (script == SpicyTextDetection.Script.CHINESE && SpicyTextDetection.itemChineseTest(result)) {
                if (opts.chineseMode == null || opts.chineseMode.isEmpty()) continue;
                result = SpicyJapaneseChineseProcessor.romanizeChineseLine(result, opts.chineseMode,
                        opts.chineseTones, opts.chineseOutputStyle);
                changed = true;
            } else if (script == SpicyTextDetection.Script.CYRILLIC && SpicyTextDetection.itemCyrillicTest(result)) {
                if ("Off".equals(opts.cyrillicMode)) continue;
                result = romanizeCyrillic(result, opts.cyrillicMode, opts.cyrillicKeepSigns);
                changed = true;
            } else if (script == SpicyTextDetection.Script.KOREAN && SpicyTextDetection.itemKoreanTest(result)) {
                if ("Off".equals(opts.koreanMode)) continue;
                result = romanizeKoreanForDisplay(result, KoreanDisplayMode.fromSetting(opts.koreanMode)).display;
                changed = true;
            } else if (script == SpicyTextDetection.Script.GREEK && SpicyTextDetection.itemGreekTest(result)) {
                result = romanizeGreek(result);
                changed = true;
            }
        }

        return changed ? result : null;
    }

    /**
     * Port of Fork/Romanization.ts romanizeCyrillic():
     * transliterPkg.transliter(text, "bgn-pcgn") plus ASCII simplification.
     *
     * {@code е} uses the BGN/PCGN positional ye rule from the previous Cyrillic
     * source character. Hard/soft signs are dropped at the source so Latin
     * apostrophes in mixed-script lines are preserved.
     */
    /** Cyrillic source-language modes (selects per-language letter values + rules). */
    public static final String CYRILLIC_RUSSIAN = "Russian";
    public static final String CYRILLIC_UKRAINIAN = "Ukrainian";

    public static String romanizeCyrillic(String text) {
        return romanizeCyrillic(text, CYRILLIC_RUSSIAN, false);
    }

    public static String romanizeCyrillic(String text, String cyrillicMode, boolean keepSigns) {
        if (text == null) return null;
        boolean ukrainian = CYRILLIC_UKRAINIAN.equalsIgnoreCase(cyrillicMode);
        StringBuilder out = new StringBuilder();
        int prevCyrillicCp = -1;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            if (isCyrillicSource(cp)) {
                String mapped = mapCyrillic(cp, prevCyrillicCp, ukrainian, keepSigns);
                if (mapped != null && !mapped.isEmpty()) out.append(mapped);
                prevCyrillicCp = cp;
            } else {
                prevCyrillicCp = -1;
                out.appendCodePoint(cp);
            }
            i += Character.charCount(cp);
        }
        return out.toString();
    }

    private static String mapCyrillic(int cp, int prevCyrillicCp, boolean ukrainian, boolean keepSigns) {
        // Hard/soft signs: drop (default) or keep as BGN/PCGN prime marks.
        if (cp == 'ъ' || cp == 'Ъ') return keepSigns ? "ʺ" : "";
        if (cp == 'ь' || cp == 'Ь') return keepSigns ? "ʹ" : "";
        String centralAsian = centralAsianLetter(cp);
        if (centralAsian != null) return centralAsian;
        if (ukrainian) {
            String u = ukrainianLetter(cp);
            if (u != null) return u;
            if (cp == 'е') return "e";   // Ukrainian е is always "e" (ye comes from є)
            if (cp == 'Е') return "E";
        } else {
            if (cp == 'е') return usesYe(prevCyrillicCp) ? "ye" : "e";
            if (cp == 'Е') return usesYe(prevCyrillicCp) ? "Ye" : "E";
        }
        String mapped = BGN_PCGN.get(cp);
        return mapped == null ? new String(Character.toChars(cp)) : mapped;
    }

    /** Central-Asian Cyrillic values shared by all Cyrillic modes. */
    private static String centralAsianLetter(int cp) {
        switch (cp) {
            case 'ң': return "ng"; case 'Ң': return "Ng";
            case 'ө': return "o";  case 'Ө': return "O";
            case 'ү': return "u";  case 'Ү': return "U";
            case 'ә': return "a";  case 'Ә': return "A";
            case 'ғ': return "gh"; case 'Ғ': return "Gh";
            case 'қ': return "q";  case 'Қ': return "Q";
            case 'ұ': return "u";  case 'Ұ': return "U";
            case 'һ': return "h";  case 'Һ': return "H";
            default: return null;
        }
    }

    /** Ukrainian-specific BGN/PCGN values that differ from the shared (Russian) map. */
    private static String ukrainianLetter(int cp) {
        switch (cp) {
            case 'г': return "h";  case 'Г': return "H";   // Russian g
            case 'ґ': return "g";  case 'Ґ': return "G";   // Ukrainian-only letter
            case 'и': return "y";  case 'И': return "Y";   // Russian i
            case 'і': return "i";  case 'І': return "I";
            case 'ї': return "yi"; case 'Ї': return "Yi";
            case 'є': return "ye"; case 'Є': return "Ye";
            default: return null;
        }
    }

    private static boolean usesYe(int prevCyrillicCp) {
        return prevCyrillicCp < 0 || isRussianYeTrigger(prevCyrillicCp);
    }

    private static boolean isRussianYeTrigger(int cp) {
        switch (cp) {
            case 'а': case 'е': case 'ё': case 'и': case 'о': case 'у': case 'ы': case 'э': case 'ю': case 'я':
            case 'А': case 'Е': case 'Ё': case 'И': case 'О': case 'У': case 'Ы': case 'Э': case 'Ю': case 'Я':
            case 'й': case 'Й':
            case 'ъ': case 'Ъ': case 'ь': case 'Ь':
                return true;
            default:
                return false;
        }
    }

    private static boolean isCyrillicSource(int cp) {
        return (cp >= 0x0400 && cp <= 0x04FF) || (cp >= 0x0500 && cp <= 0x052F);
    }

    /** Legacy "Pronunciation" (sound-based) Korean mode value. */
    public static final String KOREAN_PRONUNCIATION = "Pronunciation";

    public static final class KoreanRomanizeResult {
        public final String source;
        public final String display;
        public final String pronouncedHangul;
        public final List<String> syllablePieces;

        KoreanRomanizeResult(String source, String display, String pronouncedHangul, List<String> syllablePieces) {
            this.source = source;
            this.display = display;
            this.pronouncedHangul = pronouncedHangul;
            this.syllablePieces = syllablePieces;
        }
    }

    private static final String[] ASCII_STRINGS = new String[128];
    static {
        for (int i = 0; i < 128; i++) ASCII_STRINGS[i] = String.valueOf((char) i);
    }

    public static KoreanRomanizeResult romanizeKoreanForDisplay(String text, KoreanDisplayMode mode) {
        String source = text == null ? "" : text;
        KoreanDisplayMode effective = mode == null ? KoreanDisplayMode.RR_STANDARD : mode;
        if (effective == KoreanDisplayMode.OFF) {
            return new KoreanRomanizeResult(source, "", null,
                    romanizeKoreanDisplayPieces(source, effective));
        }
        if (effective == KoreanDisplayMode.WORD_TRANSLIT) {
            return new KoreanRomanizeResult(source, romanizeKoreanSpellingDisplay(source, false), null,
                    romanizeKoreanDisplayPieces(source, effective));
        }
        if (effective == KoreanDisplayMode.RR_STANDARD) {
            return romanizeKoreanCommonRrResult(source);
        }
        boolean vn = effective == KoreanDisplayMode.VN_PRONUNCIATION;
        String pronounced = pronounceKoreanForDisplay(source);
        return new KoreanRomanizeResult(source, romanizeKoreanPronunciationDisplay(source, vn), pronounced,
                SpicyKoreanG2P.romanizePronouncedSyllablePieces(pronounced, vn));
    }

    public static List<String> romanizeKoreanDisplayPieces(String text, KoreanDisplayMode mode) {
        KoreanDisplayMode effective = mode == null ? KoreanDisplayMode.RR_STANDARD : mode;
        if (effective == KoreanDisplayMode.OFF) {
            if (text == null || text.isEmpty()) return Collections.emptyList();
            int count = text.codePointCount(0, text.length());
            return Collections.nCopies(count, "");
        }
        if (effective == KoreanDisplayMode.RR_PRONUNCIATION || effective == KoreanDisplayMode.VN_PRONUNCIATION) {
            boolean vn = effective == KoreanDisplayMode.VN_PRONUNCIATION;
            return SpicyKoreanG2P.romanizePronouncedSyllablePieces(pronounceKoreanForDisplay(text), vn);
        }
        if (effective == KoreanDisplayMode.WORD_TRANSLIT) return romanizeKoreanSpellingPieces(text, false);
        return romanizeKoreanCommonRrPieces(text);
    }

    public static KoreanRomanizeResult romanizeKoreanSyllableLineForDisplay(List<SyllableSegment> syllables, KoreanDisplayMode mode) {
        if (syllables == null || syllables.isEmpty()) return romanizeKoreanForDisplay("", mode);
        return romanizeKoreanForDisplay(buildKoreanSyllableSource(syllables).text, mode);
    }

    public static KoreanSyllableSource buildKoreanSyllableSource(List<SyllableSegment> syllables) {
        if (syllables == null || syllables.isEmpty()) {
            return new KoreanSyllableSource("", Collections.emptyList());
        }
        List<SourceSpan> spans = new ArrayList<>();
        for (int index = 0; index < syllables.size(); index++) {
            SyllableSegment segment = syllables.get(index);
            String text = segment == null ? "" : segment.text;
            String raw = segment == null || segment.sourceText == null || segment.sourceText.isEmpty()
                    ? text : segment.sourceText;
            Boolean providerFlag = segment == null ? null : segment.providerPartOfWord;
            if (providerFlag == null && segment != null) providerFlag = segment.partOfWord;
            spans.add(new SourceSpan(String.valueOf(index), raw, text,
                    segment == null ? 0L : segment.startMs,
                    segment == null ? 0L : segment.endMs,
                    providerFlag, null));
        }
        ParsedLine parsed = new ParsedLine("korean-syllable-source", "", spans, null,
                ParagraphProvenance.UNAVAILABLE, Collections.emptyMap());
        CanonicalLine canonical = new DefaultCanonicalLineBuilder().build(parsed);
        ArrayList<Integer> pieceStarts = new ArrayList<>();
        for (CanonicalSpanMapping mapping : canonical.spanMappings) {
            pieceStarts.add(mapping.canonicalRange.startCp);
        }
        return new KoreanSyllableSource(canonical.text, pieceStarts);
    }

    public static final class KoreanSyllableSource {
        public final String text;
        private final List<Integer> pieceStarts;

        KoreanSyllableSource(String text, List<Integer> pieceStarts) {
            this.text = text == null ? "" : text;
            this.pieceStarts = pieceStarts == null ? java.util.Collections.emptyList() : pieceStarts;
        }

        public int pieceStart(int index) {
            if (index < 0 || index >= pieceStarts.size()) return -1;
            Integer value = pieceStarts.get(index);
            return value == null ? -1 : value;
        }
    }

    private static KoreanRomanizeResult romanizeKoreanCommonRrResult(String source) {
        int len = source.length();
        java.util.ArrayList<String> pieces = new java.util.ArrayList<>(len);
        StringBuilder display = new StringBuilder(len * 3);
        for (int i = 0; i < len; ) {
            char c = source.charAt(i);
            if (c >= 0xAC00 && c <= 0xD7A3) {
                int s = c - 0xAC00;
                int onset = s / 588;
                int vowel = (s % 588) / 28;
                int coda = s % 28;
                if (coda != 0 && i + 1 < len) {
                    char nc = source.charAt(i + 1);
                    if (nc >= 0xAC00 && nc <= 0xD7A3) {
                        int ns = nc - 0xAC00;
                        if (ns / 588 == 11) {
                            int nVowel = (ns % 588) / 28;
                            int nCoda = ns % 28;
                            String p1 = SpicyKoreanG2P.ONSET[onset] + SpicyKoreanG2P.VOWEL[vowel];
                            String p2 = HANGUL_FINAL_LIAISON[coda] + SpicyKoreanG2P.VOWEL[nVowel] + HANGUL_FINAL[nCoda];
                            pieces.add(p1);
                            pieces.add(p2);
                            display.append(p1).append(p2);
                            i += 2;
                            continue;
                        }
                    }
                }
                String onStr = SpicyKoreanG2P.ONSET[onset];
                String vwStr = SpicyKoreanG2P.VOWEL[vowel];
                String cdStr = HANGUL_FINAL[coda];
                String p = (onStr.isEmpty() && cdStr.isEmpty()) ? vwStr : onStr + vwStr + cdStr;
                pieces.add(p);
                display.append(p);
                i++;
            } else if (c < 128) {
                pieces.add(ASCII_STRINGS[c]);
                display.append(c);
                i++;
            } else {
                int cp = source.codePointAt(i);
                int cc = Character.charCount(cp);
                String s = source.substring(i, i + cc);
                pieces.add(s);
                display.append(s);
                i += cc;
            }
        }
        return new KoreanRomanizeResult(source, display.toString(), null, pieces);
    }

    private static List<String> romanizeKoreanCommonRrPieces(String text) {
        if (text == null || text.isEmpty()) return new java.util.ArrayList<>(0);
        int len = text.length();
        java.util.ArrayList<String> out = new java.util.ArrayList<>(len);
        for (int i = 0; i < len; ) {
            char c = text.charAt(i);
            if (c >= 0xAC00 && c <= 0xD7A3) {
                int s = c - 0xAC00;
                int onset = s / 588;
                int vowel = (s % 588) / 28;
                int coda = s % 28;
                if (coda != 0 && i + 1 < len) {
                    char nc = text.charAt(i + 1);
                    if (nc >= 0xAC00 && nc <= 0xD7A3) {
                        int ns = nc - 0xAC00;
                        if (ns / 588 == 11) {
                            int nVowel = (ns % 588) / 28;
                            int nCoda = ns % 28;
                            out.add(SpicyKoreanG2P.ONSET[onset] + SpicyKoreanG2P.VOWEL[vowel]);
                            out.add(HANGUL_FINAL_LIAISON[coda] + SpicyKoreanG2P.VOWEL[nVowel] + HANGUL_FINAL[nCoda]);
                            i += 2;
                            continue;
                        }
                    }
                }
                String onStr = SpicyKoreanG2P.ONSET[onset];
                String vwStr = SpicyKoreanG2P.VOWEL[vowel];
                String cdStr = HANGUL_FINAL[coda];
                out.add((onStr.isEmpty() && cdStr.isEmpty()) ? vwStr : onStr + vwStr + cdStr);
                i++;
            } else if (c < 128) {
                out.add(ASCII_STRINGS[c]);
                i++;
            } else {
                int cp = text.codePointAt(i);
                int cc = Character.charCount(cp);
                out.add(text.substring(i, i + cc));
                i += cc;
            }
        }
        return out;
    }

    private static List<String> romanizeKoreanSpellingPieces(String text, boolean vn) {
        if (text == null || text.isEmpty()) return new java.util.ArrayList<>(0);
        int len = text.length();
        java.util.ArrayList<String> out = new java.util.ArrayList<>(len);
        for (int i = 0; i < len; ) {
            char c = text.charAt(i);
            if (c >= 0xAC00 && c <= 0xD7A3) {
                int s = c - 0xAC00;
                int onset = s / 588;
                int v = (s % 588) / 28;
                int coda = s % 28;
                boolean nextHangul = i + 1 < len && text.charAt(i + 1) >= 0xAC00 && text.charAt(i + 1) <= 0xD7A3;
                String suffix = nextHangul ? "-" : "";
                out.add(SpicyKoreanG2P.ONSET[onset] + vowel(v, vn) + HANGUL_FINAL[coda] + suffix);
                i++;
            } else if (c < 128) {
                out.add(ASCII_STRINGS[c]);
                i++;
            } else {
                int cp = text.codePointAt(i);
                int cc = Character.charCount(cp);
                out.add(text.substring(i, i + cc));
                i += cc;
            }
        }
        return out;
    }

    /**
     * Default Korean mode is an aromanize-compatible spelling table romanizer,
     * not official Revised Romanization. Pronunciation mode routes through the
     * jamo-aware G2P layer.
     */
    public static String romanizeKorean(String text) {
        return romanizeKorean(text, false);
    }

    public static String romanizeKorean(String text, boolean followSound) {
        if (text == null) return null;
        if (followSound) return romanizeKoreanForDisplay(text, KoreanDisplayMode.RR_PRONUNCIATION).display;
        return romanizeKoreanReadable(text);
    }

    private static String romanizeKoreanSpellingDisplay(String text, boolean vn) {
        int len = text.length();
        StringBuilder out = new StringBuilder(len * 3);
        boolean pendingDash = false;
        for (int i = 0; i < len; ) {
            char c = text.charAt(i);
            if (c >= 0xAC00 && c <= 0xD7A3) {
                int s = c - 0xAC00;
                if (pendingDash) out.append('-');
                out.append(SpicyKoreanG2P.ONSET[s / 588]).append(vowel((s % 588) / 28, vn)).append(HANGUL_FINAL[s % 28]);
                pendingDash = true;
                i++;
            } else {
                int cp = text.codePointAt(i);
                out.appendCodePoint(cp);
                pendingDash = false;
                i += Character.charCount(cp);
            }
        }
        return out.toString();
    }

    static boolean isRegexSpace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\f' || c == '\u000B';
    }

    private static String romanizeKoreanPronunciationDisplay(String text, boolean vn) {
        String exact = exactKoreanDisplay(text, vn);
        if (exact != null) return exact;
        int len = text.length();
        StringBuilder out = new StringBuilder(len * 3);
        String previousSource = "";
        int pos = 0;
        while (pos < len) {
            char c = text.charAt(pos);
            if (isRegexSpace(c)) {
                if (out.length() > 0 && out.charAt(out.length() - 1) != '-') out.append(c);
                pos++;
                continue;
            }
            int start = pos;
            while (pos < len && !isRegexSpace(text.charAt(pos))) pos++;
            String part = text.substring(start, pos);
            if (part.trim().isEmpty()) {
                if (out.length() > 0 && out.charAt(out.length() - 1) != '-') out.append(part);
                continue;
            }
            String rendered;
            if (shouldJoinKoreanG2pBigram(previousSource, part)) {
                rendered = romanizePronouncedHangul(pronounceKoreanLDependent(part), vn);
                if (part.codePointCount(0, part.length()) == 1) {
                    while (out.length() > 0 && Character.isWhitespace(out.charAt(out.length() - 1))) {
                        out.setLength(out.length() - 1);
                    }
                    out.append('-').append(rendered);
                    previousSource = part;
                    continue;
                }
            } else {
                rendered = romanizeKoreanPronunciationToken(part, vn);
            }
            out.append(rendered);
            previousSource = part;
        }
        return collapseRegexSpacesAndTrim(out);
    }

    private static String collapseRegexSpacesAndTrim(StringBuilder raw) {
        int len = raw.length();
        // Fast path: check if already single-spaced and trimmed.
        int start = 0;
        while (start < len && raw.charAt(start) <= ' ') start++;
        int end = len;
        while (end > start && raw.charAt(end - 1) <= ' ') end--;
        if (start >= end) return "";
        boolean clean = true;
        boolean prevSpace = false;
        for (int i = start; i < end; i++) {
            char c = raw.charAt(i);
            if (isRegexSpace(c)) {
                if (c != ' ' || prevSpace) {
                    clean = false;
                    break;
                }
                prevSpace = true;
            } else {
                prevSpace = false;
            }
        }
        if (clean) return raw.substring(start, end);
        StringBuilder collapsed = new StringBuilder(end - start);
        boolean inSpace = false;
        for (int i = 0; i < len; i++) {
            char c = raw.charAt(i);
            if (isRegexSpace(c)) {
                if (!inSpace) {
                    collapsed.append(' ');
                    inSpace = true;
                }
            } else {
                collapsed.append(c);
                inSpace = false;
            }
        }
        int cs = 0, ce = collapsed.length();
        while (cs < ce && collapsed.charAt(cs) <= ' ') cs++;
        while (ce > cs && collapsed.charAt(ce - 1) <= ' ') ce--;
        return cs >= ce ? "" : collapsed.substring(cs, ce);
    }

    private static String romanizeKoreanPronunciationToken(String token, boolean vn) {
        String exact = exactKoreanDisplay(token, vn);
        if (exact != null) return exact;
        int len = token.length();
        // Fast path: pure Hangul word (99% of Korean lyric tokens).
        boolean allHangul = true;
        for (int i = 0; i < len; i++) {
            char c = token.charAt(i);
            if (c < 0xAC00 || c > 0xD7A3) {
                allHangul = false;
                break;
            }
        }
        if (allHangul) return romanizeKoreanPronunciationWordWithSeparators(token, vn);
        StringBuilder out = new StringBuilder(len * 3);
        StringBuilder run = new StringBuilder(len);
        for (int i = 0; i < len; ) {
            char c = token.charAt(i);
            if (c >= 0xAC00 && c <= 0xD7A3) {
                run.append(c);
                i++;
            } else {
                appendKoreanPronunciationWord(out, run, vn);
                int cp = token.codePointAt(i);
                out.appendCodePoint(cp);
                i += Character.charCount(cp);
            }
        }
        appendKoreanPronunciationWord(out, run, vn);
        return out.toString();
    }

    private static void appendKoreanPronunciationWord(StringBuilder out, StringBuilder run, boolean vn) {
        if (run.length() == 0) return;
        out.append(romanizeKoreanPronunciationWordWithSeparators(run.toString(), vn));
        run.setLength(0);
    }

    /**
     * Syllable-junction hyphen policy (docs decision 2026-07-12, mirrors desktop):
     * hyphenate only where the bare joined romanization is genuinely misreadable —
     * sound-ambiguous n|g and ng|vowel-glide junctions (han-guk, gang-won), RR
     * vowel-digraph junctions (cheo-eum, hae-undae), and triple same-letter
     * collisions (jalmot-ttwaet-ttan). Doubles stay joined (silla); sound-identical
     * liaisons stay joined (miryeoni).
     */
    private static boolean koreanJunctionNeedsHyphen(String left, String right, boolean vn) {
        if (left == null || left.isEmpty() || right == null || right.isEmpty()) return false;
        int leftLen = left.length();
        int rightLen = right.length();
        char lastChar = left.charAt(leftLen - 1);
        char firstChar = right.charAt(0);

        if (lastChar == firstChar) {
            int trailing = 1;
            for (int i = leftLen - 2; i >= 0 && left.charAt(i) == lastChar; i--) trailing++;
            int leading = 1;
            for (int i = 1; i < rightLen && right.charAt(i) == lastChar; i++) leading++;
            if (trailing + leading >= 3) return true;
        }

        if (lastChar == 'n' && firstChar == 'g') return true;
        if (lastChar == 'g' && leftLen >= 2 && left.charAt(leftLen - 2) == 'n'
                && (isRomajiVowelChar(firstChar) || firstChar == 'w' || firstChar == 'y')) return true;

        if (!vn && ((lastChar == 'a' && firstChar == 'e')
                || (lastChar == 'e' && (firstChar == 'o' || firstChar == 'u'))
                || (lastChar == 'o' && firstChar == 'e')
                || (lastChar == 'u' && firstChar == 'i'))) return true;
        return false;
    }

    private static boolean isRomajiVowelChar(char c) {
        return c == 'a' || c == 'e' || c == 'i' || c == 'o' || c == 'u'
                || c == 'ê' || c == 'ô' || c == 'ư';
    }

    private static String romanizeKoreanPronunciationWordWithSeparators(String word, boolean vn) {
        String pronounced = SpicyKoreanG2P.pronounceHangulForDisplay(word);
        int wordHangulCount = countHangul(word);
        int pLen = pronounced.length();
        int soundedCount = countHangul(pronounced);
        if (wordHangulCount != soundedCount) return romanizePronouncedHangul(pronounced, vn);

        StringBuilder out = new StringBuilder(pLen * 3);
        String previous = null;
        int prevCoda = 0;
        int idx = 0;
        for (int i = 0; i < pLen; i++) {
            char c = pronounced.charAt(i);
            if (c < 0xAC00 || c > 0xD7A3) continue;
            int s = c - 0xAC00;
            int onsetIdx = s / 588;
            int vowelIdx = (s % 588) / 28;
            int codaIdx = s % 28;
            if (vowelIdx == 19 && (onsetIdx != 11 || idx > 0)) vowelIdx = 20;
            String onset = onsetIdx == 5 && prevCoda == 8 ? "l" : SpicyKoreanG2P.ONSET[onsetIdx];
            String vw = vowel(vowelIdx, vn);
            String cd = SpicyKoreanG2P.codaRoman(codaIdx);
            String syllable = (onset.isEmpty() && cd.isEmpty()) ? vw : onset + vw + cd;
            if (previous != null && koreanJunctionNeedsHyphen(previous, syllable, vn)) out.append('-');
            out.append(syllable);
            previous = syllable;
            prevCoda = codaIdx;
            idx++;
        }
        return out.toString();
    }

    private static int countHangul(String text) {
        if (text == null) return 0;
        int count = 0;
        for (int i = 0, n = text.length(); i < n; i++) {
            char c = text.charAt(i);
            if (c >= 0xAC00 && c <= 0xD7A3) count++;
        }
        return count;
    }

    private static boolean shouldJoinKoreanG2pBigram(String word, String nextWord) {
        return nextWord != null && KOREAN_DEPENDENT_NOUNS_AFTER_L.contains(nextWord) && endsWithHangulCoda(word, 8);
    }

    private static boolean endsWithHangulCoda(String text, int coda) {
        return text != null && endsWithHangulCoda(text, 0, text.length(), coda);
    }

    private static boolean endsWithHangulCoda(String text, int start, int end, int coda) {
        for (int i = end; i > start; ) {
            int cp = text.codePointBefore(i);
            if (cp >= 0xAC00 && cp <= 0xD7A3) return (cp - 0xAC00) % 28 == coda;
            if (!Character.isWhitespace(cp)) return false;
            i -= Character.charCount(cp);
        }
        return false;
    }

    private static String pronounceKoreanLDependent(String word) {
        String pronounced = SpicyKoreanG2P.pronounceHangulForDisplay(word);
        int len = pronounced.length();
        for (int i = 0; i < len; i++) {
            char c = pronounced.charAt(i);
            if (c >= 0xAC00 && c <= 0xD7A3) {
                int s = c - 0xAC00;
                int onset = tenseKoreanOnset(s / 588);
                char replaced = (char) composeHangul(onset, (s % 588) / 28, s % 28);
                if (replaced == c) return pronounced;
                char[] chars = pronounced.toCharArray();
                chars[i] = replaced;
                return new String(chars);
            }
        }
        return pronounced;
    }

    private static int tenseKoreanOnset(int onset) {
        if (onset == 0) return 1;
        if (onset == 3) return 4;
        if (onset == 7) return 8;
        if (onset == 9) return 10;
        if (onset == 12) return 13;
        return onset;
    }

    private static int composeHangul(int onset, int vowel, int coda) {
        return 0xAC00 + (onset * 588) + (vowel * 28) + coda;
    }

    private static String romanizePronouncedHangul(String text, boolean vn) {
        int len = text.length();
        StringBuilder out = new StringBuilder(len * 3);
        int prevCoda = 0;
        int runIndex = 0;
        for (int i = 0; i < len; ) {
            char c = text.charAt(i);
            if (c >= 0xAC00 && c <= 0xD7A3) {
                int s = c - 0xAC00;
                int onsetIdx = s / 588;
                int vowelIdx = (s % 588) / 28;
                int codaIdx = s % 28;
                if (vowelIdx == 19 && (onsetIdx != 11 || runIndex > 0)) vowelIdx = 20;
                String onset = onsetIdx == 5 && prevCoda == 8 ? "l" : SpicyKoreanG2P.ONSET[onsetIdx];
                out.append(onset).append(vowel(vowelIdx, vn)).append(SpicyKoreanG2P.codaRoman(codaIdx));
                prevCoda = codaIdx;
                runIndex++;
                i++;
            } else {
                int cp = text.codePointAt(i);
                out.appendCodePoint(cp);
                if (Character.isWhitespace(cp)) {
                    prevCoda = 0;
                    runIndex = 0;
                }
                i += Character.charCount(cp);
            }
        }
        return out.toString();
    }

    private static String pronounceKoreanForDisplay(String text) {
        String pronounced = SpicyKoreanG2P.pronounceHangulForDisplay(text);
        if (pronounced == null || pronounced.length() < 3 || pronounced.length() != text.length()) {
            return pronounced;
        }
        int len = text.length();
        boolean hasSpace = false;
        for (int i = 0; i < len; i++) {
            if (isRegexSpace(text.charAt(i))) {
                hasSpace = true;
                break;
            }
        }
        if (!hasSpace) return pronounced;
        char[] chars = null;
        int prevStart = -1;
        int prevEnd = -1;
        int pos = 0;
        while (pos < len) {
            if (isRegexSpace(text.charAt(pos))) {
                pos++;
                continue;
            }
            int start = pos;
            while (pos < len && !isRegexSpace(text.charAt(pos))) pos++;
            int end = pos;
            if (prevEnd > prevStart && end - start <= 2
                    && endsWithHangulCoda(text, prevStart, prevEnd, 8)
                    && KOREAN_DEPENDENT_NOUNS_AFTER_L.contains(text.substring(start, end))) {
                for (int k = start; k < end; k++) {
                    char c = pronounced.charAt(k);
                    if (c >= 0xAC00 && c <= 0xD7A3) {
                        int s = c - 0xAC00;
                        int onset = tenseKoreanOnset(s / 588);
                        char replaced = (char) composeHangul(onset, (s % 588) / 28, s % 28);
                        if (replaced != c) {
                            if (chars == null) chars = pronounced.toCharArray();
                            chars[k] = replaced;
                        }
                        break;
                    }
                }
            }
            prevStart = start;
            prevEnd = end;
        }
        return chars == null ? pronounced : new String(chars);
    }

    private static String exactKoreanDisplay(String text, boolean vn) {
        if (vn) {
            if ("나의".equals(text)) return "naê";
            if ("너의".equals(text)) return "noê";
            if ("우리의".equals(text)) return "uriê";
            if ("해돋이".equals(text)) return "hêdôji";
            if ("백마".equals(text)) return "bêngma";
            if ("색연필".equals(text)) return "sêngnyonpil";
        }
        return null;
    }

    private static String vowel(int nucleus, boolean vn) {
        return vn ? HANGUL_VOWEL_VN[nucleus] : SpicyKoreanG2P.VOWEL[nucleus];
    }

    static String koreanDisplayVowel(int nucleus, boolean vn) {
        return vowel(nucleus, vn);
    }

    static boolean isHangul(int cp) {
        return cp >= 0xAC00 && cp <= 0xD7A3;
    }

    static int[] decompose(int cp) {
        if (!isHangul(cp)) return null;
        int s = cp - 0xAC00;
        return new int[]{s / 588, (s % 588) / 28, s % 28};
    }

    private static String romanizeKoreanReadable(String text) {
        return romanizeKoreanRaw(text);
    }

    private static String romanizeKoreanRaw(String text) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            if (cp >= 0xAC00 && cp <= 0xD7A3) {
                int s = cp - 0xAC00;
                int initial = s / 588;
                int vowel = (s % 588) / 28;
                int fin = s % 28;
                out.append(SpicyKoreanG2P.ONSET[initial]).append(SpicyKoreanG2P.VOWEL[vowel]).append(HANGUL_FINAL[fin]);
            } else {
                out.appendCodePoint(cp);
            }
            i += Character.charCount(cp);
        }
        return out.toString();
    }

    public static String romanizeGreek(String text) {
        if (text == null) return null;
        String normalized = stripGreekDiacritics(text);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < normalized.length(); ) {
            int cp = normalized.codePointAt(i);
            String mapped = GREEK.get(cp);
            if (mapped == null) out.appendCodePoint(cp);
            else out.append(mapped);
            i += Character.charCount(cp);
        }
        return out.toString();
    }

    private static String stripGreekDiacritics(String text) {
        String decomposed = Normalizer.normalize(text, Normalizer.Form.NFD);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < decomposed.length(); ) {
            int cp = decomposed.codePointAt(i);
            int type = Character.getType(cp);
            if (type != Character.NON_SPACING_MARK && type != Character.COMBINING_SPACING_MARK) out.appendCodePoint(cp);
            i += Character.charCount(cp);
        }
        return Normalizer.normalize(out.toString(), Normalizer.Form.NFC);
    }

    private static void put(String source, String target) {
        BGN_PCGN.put(source.codePointAt(0), target);
    }

    private static void putGreek(String source, String target) {
        GREEK.put(source.codePointAt(0), target);
    }
}
