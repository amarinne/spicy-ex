package com.eza.spicyex.lyrics.language;

import com.eza.spicyex.lyrics.language.mandarin.MandarinSpelling;

import java.text.Normalizer;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Structured syllable adapters for the accepted eza式 Mandarin and Cantonese spellings. */
public final class EzaChineseRomanizer {
    private static final String[] CANTONESE_ONSETS = {
            "gw", "kw", "ng", "b", "p", "m", "f", "d", "t", "n", "l", "g", "k", "h", "z", "c", "s", "j", "w"
    };
    private static final Map<String, String> CANTONESE_FINALS = buildCantoneseFinals();
    private static final String[] CANTONESE_TONE_MARKS = {"", "\u0303", "\u0301", "", "\u0300", "\u0309", "\u0323"};
    private static final int CANTO_CACHE_LIMIT = 4096;
    private static final ConcurrentHashMap<String, String> CANTO_CACHE_TONED = new ConcurrentHashMap<>(1024);
    private static final ConcurrentHashMap<String, String> CANTO_CACHE_PLAIN = new ConcurrentHashMap<>(1024);

    private static Map<String, String> buildCantoneseFinals() {
        String[] from = {"aa", "aai", "aau", "aam", "aan", "aang", "aap", "aat", "aak", "a", "ai", "au", "am", "an", "ang", "ap", "at", "ak", "eoi", "eon", "eot", "oe", "oeng", "oet", "oek", "e", "ei", "eu", "em", "eng", "ep", "ek", "i", "iu", "im", "in", "ing", "ip", "it", "ik", "o", "oi", "ou", "on", "ong", "ot", "ok", "u", "ui", "un", "ung", "ut", "uk", "yu", "yun", "yut"};
        String[] to = {"a", "ai", "ao", "am", "an", "ang", "ap", "at", "ac", "ă", "ay", "au", "ăm", "ăn", "ăng", "ăp", "ăt", "ăc", "ơi", "ơn", "ơt", "ơo", "ơong", "ơot", "ơoc", "e", "ei", "eu", "em", "eng", "ep", "ec", "i", "iu", "im", "in", "ing", "ip", "it", "ic", "o", "oi", "ou", "on", "ong", "ot", "oc", "u", "ui", "un", "ung", "ut", "uc", "yu", "yun", "yut"};
        HashMap<String, String> map = new HashMap<>(128);
        for (int i = 0; i < from.length; i++) map.put(from[i], to[i]);
        // Cantonese revision 2, R3: syllabic nasals spell ưm/ưng (hm/hng → hưm/hưng); R4 marks the ư.
        map.put("m", "ưm");
        map.put("ng", "ưng");
        return map;
    }

    private EzaChineseRomanizer() {}

    /** Layer 4 of revision {@code eza-2026-11-15.3}; one shared implementation with the reader path. */
    public static String mandarin(String reading, boolean tones) {
        if (reading == null) return null;
        int len = reading.length();
        int start = 0;
        while (start < len && reading.charAt(start) <= ' ') start++;
        int end = len;
        while (end > start && reading.charAt(end - 1) <= ' ') end--;
        if (start >= end) return reading;
        int firstSpace = findRegexSpace(reading, start, end);
        if (firstSpace < 0) {
            String tok = (start == 0 && end == len) ? reading : reading.substring(start, end);
            String spelled = MandarinSpelling.spell(tok, tones);
            return Normalizer.isNormalized(spelled, Normalizer.Form.NFC)
                    ? spelled : Normalizer.normalize(spelled, Normalizer.Form.NFC);
        }
        StringBuilder out = new StringBuilder(end - start + 8);
        int pos = start;
        while (pos < end) {
            while (pos < end && isRegexSpace(reading.charAt(pos))) pos++;
            if (pos >= end) break;
            int tokEnd = pos;
            while (tokEnd < end && !isRegexSpace(reading.charAt(tokEnd))) tokEnd++;
            if (out.length() > 0) out.append(' ');
            out.append(MandarinSpelling.spell(reading.substring(pos, tokEnd), tones));
            pos = tokEnd;
        }
        String res = out.toString();
        return Normalizer.isNormalized(res, Normalizer.Form.NFC)
                ? res : Normalizer.normalize(res, Normalizer.Form.NFC);
    }

    public static String cantonese(String reading, boolean tones) {
        return convertReading(reading, tones);
    }

    /** Appends eza式 Cantonese spelling for {@code reading} (1 or more whitespace-separated Jyutping tokens). */
    static void appendCantonese(StringBuilder out, String reading, boolean tones) {
        if (reading == null) return;
        int len = reading.length();
        int start = 0;
        while (start < len && reading.charAt(start) <= ' ') start++;
        int end = len;
        while (end > start && reading.charAt(end - 1) <= ' ') end--;
        if (start >= end) return;
        int firstSpace = findRegexSpace(reading, start, end);
        if (firstSpace < 0) {
            String tok = (start == 0 && end == len) ? reading : reading.substring(start, end);
            out.append(cantoneseSyllableCached(tok, tones));
            return;
        }
        int pos = start;
        boolean first = true;
        while (pos < end) {
            while (pos < end && isRegexSpace(reading.charAt(pos))) pos++;
            if (pos >= end) break;
            int tokEnd = pos;
            while (tokEnd < end && !isRegexSpace(reading.charAt(tokEnd))) tokEnd++;
            if (!first) out.append(' ');
            first = false;
            out.append(cantoneseSyllableCached(reading.substring(pos, tokEnd), tones));
            pos = tokEnd;
        }
    }

    private static String convertReading(String reading, boolean tones) {
        if (reading == null) return null;
        int len = reading.length();
        int start = 0;
        while (start < len && reading.charAt(start) <= ' ') start++;
        int end = len;
        while (end > start && reading.charAt(end - 1) <= ' ') end--;
        if (start >= end) return reading;
        int firstSpace = findRegexSpace(reading, start, end);
        if (firstSpace < 0) {
            String tok = (start == 0 && end == len) ? reading : reading.substring(start, end);
            return cantoneseSyllableCached(tok, tones);
        }
        StringBuilder out = new StringBuilder(end - start + 8);
        int pos = start;
        while (pos < end) {
            while (pos < end && isRegexSpace(reading.charAt(pos))) pos++;
            if (pos >= end) break;
            int tokEnd = pos;
            while (tokEnd < end && !isRegexSpace(reading.charAt(tokEnd))) tokEnd++;
            if (out.length() > 0) out.append(' ');
            out.append(cantoneseSyllableCached(reading.substring(pos, tokEnd), tones));
            pos = tokEnd;
        }
        // Every cached syllable is already NFC, and ASCII space never combines across NFC boundaries.
        return out.toString();
    }

    private static boolean isRegexSpace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\f' || c == '\u000B';
    }

    private static int findRegexSpace(String s, int start, int end) {
        for (int i = start; i < end; i++) {
            if (isRegexSpace(s.charAt(i))) return i;
        }
        return -1;
    }

    private static String cantoneseSyllableCached(String raw, boolean tones) {
        ConcurrentHashMap<String, String> cache = tones ? CANTO_CACHE_TONED : CANTO_CACHE_PLAIN;
        String cached = cache.get(raw);
        if (cached != null) return cached;
        String computed = cantoneseSyllable(raw, tones);
        if (!Normalizer.isNormalized(computed, Normalizer.Form.NFC)) {
            computed = Normalizer.normalize(computed, Normalizer.Form.NFC);
        }
        if (cache.size() < CANTO_CACHE_LIMIT) {
            cache.putIfAbsent(raw, computed);
        }
        return computed;
    }

    private static String cantoneseSyllable(String raw, boolean tones) {
        String s = normalizeProvider(raw);
        int tone = trailingTone(s);
        if (tone >= 0) s = s.substring(0, s.length() - 1);
        if (tone == 7) tone = 1;
        else if (tone == 8) tone = 3;
        else if (tone == 9) tone = 6;
        String onset = "";
        String mappedFinal = null;
        for (int i = 0; i < CANTONESE_ONSETS.length; i++) {
            String candidate = CANTONESE_ONSETS[i];
            if (s.startsWith(candidate)) {
                String rest = s.substring(candidate.length());
                String candidateFinal = CANTONESE_FINALS.get(rest);
                if (candidateFinal != null) {
                    onset = candidate;
                    mappedFinal = candidateFinal;
                    break;
                }
            }
        }
        String fin = onset.isEmpty() ? s : s.substring(onset.length());
        if (mappedFinal == null) mappedFinal = CANTONESE_FINALS.get(fin);
        if (mappedFinal == null) return raw;
        String mappedOnset;
        switch (onset) {
            case "d": mappedOnset = "t"; break;
            case "t": mappedOnset = "th"; break;
            case "g": mappedOnset = "k"; break;
            case "k": mappedOnset = "kh"; break;
            case "c": mappedOnset = "ts"; break;
            case "j": mappedOnset = "y"; break;
            case "gw": mappedOnset = "qu"; break;
            case "kw": mappedOnset = (fin.startsWith("a") || fin.startsWith("ă")) ? "kho" : "khw"; break;
            default: mappedOnset = onset;
        }
        int toneNucleus = cantoneseToneNucleus(fin);
        if ("j".equals(onset) && ("yu".equals(fin) || "yun".equals(fin) || "yut".equals(fin))) {
            mappedOnset = "";
        }
        return mappedOnset + (tones ? applyCantoneseTone(mappedFinal, tone, toneNucleus) : mappedFinal);
    }

    /** Eza tone nuclei are defined by the source final, not by the last-i/u heuristic. */
    private static int cantoneseToneNucleus(String fin) {
        return ("yu".equals(fin) || "yun".equals(fin) || "yut".equals(fin)) ? 1 : 0;
    }

    private static int trailingTone(String value) {
        if (value == null || value.isEmpty()) return -1;
        char c = value.charAt(value.length() - 1);
        return c >= '0' && c <= '9' ? c - '0' : -1;
    }

    private static String normalizeProvider(String value) {
        if (value == null || value.isEmpty()) return "";
        int len = value.length();
        boolean clean = true;
        for (int i = 0; i < len; i++) {
            char c = value.charAt(i);
            if ((c >= 'A' && c <= 'Z') || c == 'v' || c == ':' || c >= 0x80) {
                clean = false;
                break;
            }
        }
        if (clean) return value;
        return value.toLowerCase(Locale.ROOT).replace("u:", "ü").replace('v', 'ü');
    }

    private static String applyCantoneseTone(String value, int tone, int index) {
        if (tone < 0 || tone >= CANTONESE_TONE_MARKS.length) return value;
        String mark = CANTONESE_TONE_MARKS[tone];
        if (mark.isEmpty() || index < 0 || index >= value.length()) return value;
        return value.substring(0, index + 1) + mark + value.substring(index + 1);
    }
}
