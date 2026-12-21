package com.eza.spicyex.lyrics;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Android port of Spicy fork text detection.
 *
 * Ported from the desktop spicy-lyrics TextDetection and ProcessLyrics helpers.
 */
public final class SpicyTextDetection {
    public enum Script {
        JAPANESE,
        CHINESE,
        KOREAN,
        CYRILLIC,
        GREEK
    }

    private SpicyTextDetection() {
    }

    public static boolean hasRomanizableScript(String text) {
        if (text == null || text.isEmpty()) return false;
        int len = text.length();
        for (int i = 0; i < len; ) {
            char c = text.charAt(i);
            if (c < 0x0370) {
                i++;
                continue;
            }
            int cp;
            if (Character.isHighSurrogate(c) && i + 1 < len) {
                char low = text.charAt(i + 1);
                if (Character.isLowSurrogate(low)) {
                    cp = Character.toCodePoint(c, low);
                    i += 2;
                } else {
                    cp = c;
                    i++;
                }
            } else {
                cp = c;
                i++;
            }
            if (isRomanizableCodePoint(cp)) return true;
        }
        return false;
    }

    /**
     * True when provider-supplied transliteration may be kept as a display fallback for
     * {@code sourceText}.
     *
     * <p>Scripts owned by Spicy's local reading engines (Japanese, Chinese, Korean, Cyrillic, and
     * Greek — the set matched by {@link #hasRomanizableScript}) never display provider
     * transliteration: either the local engine produces the reading under the user's mode, or an
     * Off/unresolved policy withholds it. Scripts without a local engine (Thai, Arabic, Indic,
     * etc.) retain valid non-script provider transliteration as a fallback.
     */
    public static boolean allowsProviderTransliteration(String sourceText, String candidate) {
        if (candidate == null || candidate.trim().isEmpty()) return false;
        if (sourceText != null && candidate.equals(sourceText)) return false;
        if (hasRomanizableScript(candidate)) return false;
        return !hasRomanizableScript(sourceText);
    }

    /** True when text contains a letter that still needs a Latin reading, including Thai. */
    public static boolean hasNonLatinLetter(String text) {
        if (text == null || text.isEmpty()) return false;
        int len = text.length();
        for (int i = 0; i < len; ) {
            char c = text.charAt(i);
            if (c < 0x0080) {
                i++;
                continue;
            }
            int cp = text.codePointAt(i);
            if (Character.isLetter(cp)
                    && Character.UnicodeScript.of(cp) != Character.UnicodeScript.LATIN) {
                return true;
            }
            i += Character.charCount(cp);
        }
        return false;
    }

    public static boolean hasResidualScript(String text) {
        return hasRomanizableScript(text);
    }

    // Callers pass the whole song's text, once per line or even per word (the romanizer asks for
    // every segment): scanning it again every time made opening the lyrics screen spend about a
    // second here. The last few answers are kept; the same text object is matched by identity
    // before falling back to equals().
    private static final int SCRIPT_CACHE_SIZE = 6;
    private static final String[] cachedText = new String[SCRIPT_CACHE_SIZE];
    private static final String[] cachedLanguage = new String[SCRIPT_CACHE_SIZE];
    private static final String[] cachedIso2 = new String[SCRIPT_CACHE_SIZE];
    @SuppressWarnings("unchecked")
    private static final List<Script>[] cachedScripts = new List[SCRIPT_CACHE_SIZE];
    private static int cacheNext;

    public static List<Script> detectPresentScripts(String scriptText, String language, String iso2Language) {
        String text = scriptText == null ? "" : scriptText;
        String lang = language == null ? "" : language;
        String iso2 = iso2Language == null ? "" : iso2Language;
        synchronized (cachedText) {
            for (int i = 0; i < SCRIPT_CACHE_SIZE; i++) {
                String t = cachedText[i];
                if (t != null && (t == text || (t.length() == text.length() && t.equals(text)))
                        && lang.equals(cachedLanguage[i]) && iso2.equals(cachedIso2[i])) {
                    return new ArrayList<>(cachedScripts[i]);
                }
            }
        }
        List<Script> result = detectPresentScriptsUncached(text, lang, iso2);
        synchronized (cachedText) {
            int slot = cacheNext;
            cacheNext = (cacheNext + 1) % SCRIPT_CACHE_SIZE;
            cachedText[slot] = text;
            cachedLanguage[slot] = lang;
            cachedIso2[slot] = iso2;
            cachedScripts[slot] = new ArrayList<>(result);
        }
        return result;
    }

    private static List<Script> detectPresentScriptsUncached(String text, String language, String iso2Language) {
        boolean hasJp = false;
        boolean hasZh = false;
        boolean hasKo = false;
        boolean hasCyrl = false;
        boolean hasEl = false;
        int cyrillicRun = 0;

        if (text != null) {
            int len = text.length();
            for (int i = 0; i < len; ) {
                char c = text.charAt(i);
                if (c < 0x0370) {
                    cyrillicRun = 0;
                    i++;
                    continue;
                }
                int cp;
                if (Character.isHighSurrogate(c) && i + 1 < len) {
                    char low = text.charAt(i + 1);
                    if (Character.isLowSurrogate(low)) {
                        cp = Character.toCodePoint(c, low);
                        i += 2;
                    } else {
                        cp = c;
                        i++;
                    }
                } else {
                    cp = c;
                    i++;
                }
                if (isCyrillic(cp)) {
                    if (!hasCyrl && ++cyrillicRun >= 2) hasCyrl = true;
                } else {
                    cyrillicRun = 0;
                    if (!hasJp && isKana(cp)) {
                        hasJp = true;
                    } else if (!hasKo && isKorean(cp)) {
                        hasKo = true;
                    } else if (!hasEl && isGreek(cp)) {
                        hasEl = true;
                    } else if (!hasJp && !hasZh && (isCjkIdeograph(cp) || isBopomofo(cp))) {
                        hasZh = true;
                    }
                }
                if (hasJp && hasKo && hasCyrl && hasEl) break;
            }
        }

        // Match ProcessLyrics.ts: kana wins over Chinese for mixed kanji/kana Japanese songs.
        if (hasJp) hasZh = false;

        Script hint = romanizationBranchFromLanguage(language, iso2Language);
        if (hint != null) {
            if (hint == Script.JAPANESE) {
                if (!hasJp && !hasZh) hasJp = true;
            } else if (hint == Script.CHINESE) {
                if (!hasJp && !hasZh) hasZh = true;
            } else if (hint == Script.KOREAN) {
                hasKo = true;
            } else if (hint == Script.CYRILLIC) {
                hasCyrl = true;
            } else if (hint == Script.GREEK) {
                hasEl = true;
            }
        }

        ArrayList<Script> ordered = new ArrayList<>(5);
        if (hasJp) ordered.add(Script.JAPANESE);
        if (hasZh) ordered.add(Script.CHINESE);
        if (hasKo) ordered.add(Script.KOREAN);
        if (hasCyrl) ordered.add(Script.CYRILLIC);
        if (hasEl) ordered.add(Script.GREEK);
        return ordered;
    }

    public static boolean itemJapaneseTest(String text) {
        if (text == null || text.isEmpty()) return false;
        int len = text.length();
        for (int i = 0; i < len; ) {
            char c = text.charAt(i);
            if (c < 0x2E80) { i++; continue; }
            int cp = text.codePointAt(i);
            if (isKana(cp) || isCjkIdeograph(cp)) return true;
            i += Character.charCount(cp);
        }
        return false;
    }

    public static boolean isBopomofo(int cp) {
        return cp >= 0x3100 && cp <= 0x312F || cp >= 0x31A0 && cp <= 0x31BF;
    }

    public static boolean itemChineseTest(String text) {
        if (text == null || text.isEmpty()) return false;
        int len = text.length();
        for (int i = 0; i < len; ) {
            char c = text.charAt(i);
            if (c < 0x2E80) { i++; continue; }
            int cp = text.codePointAt(i);
            if (isCjkIdeograph(cp) || isBopomofo(cp)) return true;
            i += Character.charCount(cp);
        }
        return false;
    }

    public static boolean itemKoreanTest(String text) {
        if (text == null || text.isEmpty()) return false;
        int len = text.length();
        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            if (c >= 0x1100 && isKorean(c)) return true;
        }
        return false;
    }

    public static boolean itemCyrillicTest(String text) {
        if (text == null || text.isEmpty()) return false;
        int len = text.length();
        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            if (c >= 0x0400 && isCyrillic(c)) return true;
        }
        return false;
    }

    public static boolean itemGreekTest(String text) {
        if (text == null || text.isEmpty()) return false;
        int len = text.length();
        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            if (c >= 0x0370 && isGreek(c)) return true;
        }
        return false;
    }

    public static boolean itemDevanagariTest(String text) {
        return containsCodePoint(text, SpicyTextDetection::isDevanagari);
    }

    public static boolean itemGurmukhiTest(String text) {
        return containsCodePoint(text, SpicyTextDetection::isGurmukhi);
    }

    public static boolean itemBengaliTest(String text) {
        return containsCodePoint(text, SpicyTextDetection::isBengali);
    }

    public static boolean hasIndicScript(String text) {
        return containsCodePoint(text, cp -> isDevanagari(cp) || isGurmukhi(cp) || isBengali(cp));
    }

    public static boolean hasCjkIdeograph(String text) {
        if (text == null || text.isEmpty()) return false;
        int len = text.length();
        for (int i = 0; i < len; ) {
            char c = text.charAt(i);
            if (c < 0x2E80) { i++; continue; }
            int cp = text.codePointAt(i);
            if (isCjkIdeograph(cp)) return true;
            i += Character.charCount(cp);
        }
        return false;
    }

    public static boolean hasKana(String text) {
        if (text == null || text.isEmpty()) return false;
        int len = text.length();
        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            if (c >= 0x3040 && c <= 0x30FF) return true;
        }
        return false;
    }

    /** Matches the desktop renderer's line contract: the first strong character owns direction. */
    public static boolean isRtl(String text) {
        if (text == null || text.isEmpty()) return false;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            byte directionality = Character.getDirectionality(cp);
            if (directionality == Character.DIRECTIONALITY_RIGHT_TO_LEFT
                    || directionality == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC) {
                return true;
            }
            if (directionality == Character.DIRECTIONALITY_LEFT_TO_RIGHT) return false;
            i += Character.charCount(cp);
        }
        return false;
    }

    public static boolean hasStrongDirection(String text) {
        if (text == null || text.isEmpty()) return false;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            byte directionality = Character.getDirectionality(cp);
            if (directionality == Character.DIRECTIONALITY_RIGHT_TO_LEFT
                    || directionality == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC
                    || directionality == Character.DIRECTIONALITY_LEFT_TO_RIGHT) {
                return true;
            }
            i += Character.charCount(cp);
        }
        return false;
    }

    public static boolean containsRtl(String text) {
        if (text == null || text.isEmpty()) return false;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            byte directionality = Character.getDirectionality(cp);
            if (directionality == Character.DIRECTIONALITY_RIGHT_TO_LEFT
                    || directionality == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC) {
                return true;
            }
            i += Character.charCount(cp);
        }
        return false;
    }

    public static Script scriptFromLanguage(String language, String iso2Language) {
        String lang = language == null ? "" : language.toLowerCase(Locale.ROOT);
        String iso2 = iso2Language == null ? "" : iso2Language.toLowerCase(Locale.ROOT);
        if (lang.equals("jpn") || lang.equals("ja")) return Script.JAPANESE;
        if (lang.equals("cmn") || lang.equals("yue") || lang.equals("zh") || iso2.equals("zh")) return Script.CHINESE;
        if (lang.equals("kor") || lang.equals("ko")) return Script.KOREAN;
        if (isCyrillicLanguage(lang, iso2)) return Script.CYRILLIC;
        if (lang.equals("ell") || lang.equals("el")) return Script.GREEK;
        return null;
    }

    private static Script romanizationBranchFromLanguage(String language, String iso2Language) {
        return scriptFromLanguage(language, iso2Language);
    }

    private static boolean isCyrillicLanguage(String iso3, String iso2) {
        return iso3.equals("bel")
                || iso3.equals("bul")
                || iso3.equals("kaz")
                || iso3.equals("mkd")
                || iso3.equals("rus")
                || iso3.equals("srp")
                || iso3.equals("tgk")
                || iso3.equals("ukr")
                || iso3.equals("ru")
                || iso3.equals("sr")
                || iso3.equals("uk")
                || iso3.equals("bg")
                || iso3.equals("mk")
                || iso3.equals("be")
                || iso2.equals("ky")
                || iso2.equals("mn");
    }

    private static boolean isRomanizableCodePoint(int cp) {
        return isKana(cp)
                || isBopomofo(cp)
                || isCjkIdeograph(cp)
                || isKorean(cp)
                || isCyrillic(cp)
                || isGreek(cp);
    }

    static boolean isKana(int cp) {
        return cp >= 0x3040 && cp <= 0x30FF;
    }

    static boolean isCjkIdeograph(int cp) {
        if (cp < 0x2E80) return false;
        if (cp >= 0x4E00 && cp <= 0x9FFF) return true;
        if (cp >= 0x3400 && cp <= 0x4DBF) return true;
        if (cp >= 0x3040 && cp <= 0x30FF) return false;
        if (cp >= 0xAC00 && cp <= 0xD7AF) return false;
        return Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN;
    }

    static boolean isKorean(int cp) {
        return (cp >= 0xAC00 && cp <= 0xD7AF)
                || (cp >= 0x1100 && cp <= 0x11FF)
                || (cp >= 0x3130 && cp <= 0x318F)
                || (cp >= 0xA960 && cp <= 0xA97F)
                || (cp >= 0xD7B0 && cp <= 0xD7FF);
    }

    static boolean isCyrillic(int cp) {
        return (cp >= 0x0400 && cp <= 0x04FF)
                || (cp >= 0x0500 && cp <= 0x052F)
                || (cp >= 0x2DE0 && cp <= 0x2DFF)
                || (cp >= 0xA640 && cp <= 0xA69F);
    }

    static boolean isGreek(int cp) {
        return (cp >= 0x0370 && cp <= 0x03FF)
                || (cp >= 0x1F00 && cp <= 0x1FFF);
    }

    static boolean isDevanagari(int cp) {
        return (cp >= 0x0900 && cp <= 0x097F)
                || (cp >= 0xA8E0 && cp <= 0xA8FF);
    }

    private static boolean isGurmukhi(int cp) {
        return cp >= 0x0A00 && cp <= 0x0A7F;
    }

    private static boolean isBengali(int cp) {
        return cp >= 0x0980 && cp <= 0x09FF;
    }

    private interface CodePointPredicate {
        boolean test(int codePoint);
    }

    private static boolean containsCodePoint(String text, CodePointPredicate predicate) {
        if (text == null || text.isEmpty()) return false;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            if (predicate.test(cp)) return true;
            i += Character.charCount(cp);
        }
        return false;
    }
}
