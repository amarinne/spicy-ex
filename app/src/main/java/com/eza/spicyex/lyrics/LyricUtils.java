package com.eza.spicyex.lyrics;

import com.eza.spicyex.lyrics.reading.CodePointRanges;

import java.util.Locale;
import java.util.regex.Pattern;

/** Shared tiny helpers used across the lyrics + hook code (consolidated from per-file copies). */
public final class LyricUtils {
    // Endpoints can change brackets, padding, token spacing, and Unicode whitespace in markers.
    private static final String MARKER_SPACE = "[\\s\\p{Z}\\uFEFF]*";
    private static final String MARKER_TOKEN = "[SＳ]" + MARKER_SPACE + "[PＰ]"
            + MARKER_SPACE + "[XＸ]" + MARKER_SPACE + "[_＿\\-‐‑‒–—]?" + MARKER_SPACE;
    private static final String MARKER_PREFIX = "[\\[［【〖〔]" + MARKER_SPACE
            + "(?:[\\[［【〖〔]" + MARKER_SPACE + ")?" + MARKER_TOKEN;
    private static final String MARKER_END = MARKER_SPACE + "[\\]］】〗〕]?"
            + MARKER_SPACE + "[\\]］】〗〕]?";
    public static final Pattern BATCH_MARKER_PATTERN = Pattern.compile(
            MARKER_PREFIX + "([0-9０-９]{1,4})(?![0-9０-９])" + MARKER_END,
            Pattern.CASE_INSENSITIVE);
    // Unreadable numbers and lost opening brackets cannot be assigned safely to any row.
    private static final Pattern MARKER_RESIDUE_PATTERN = Pattern.compile(
            MARKER_PREFIX + "[0-9０-９零〇一二三四五六七八九十百千]*" + MARKER_END
                    + "|" + MARKER_TOKEN + "[0-9０-９]+" + MARKER_SPACE + "[\\]］】〗〕]",
            Pattern.CASE_INSENSITIVE);

    private LyricUtils() {
    }

    /** True for null / empty / whitespace-only strings. */
    public static boolean isBlank(String value) {
        if (value == null) return true;
        int len = value.length();
        for (int i = 0; i < len; i++) {
            if (value.charAt(i) > ' ') return false;
        }
        return true;
    }

    /** True for null / empty / ASCII-whitespace-only char slices without allocating a String. */
    public static boolean isBlank(char[] buf, int start, int end) {
        if (buf == null) return true;
        int from = Math.max(0, start);
        int to = Math.min(buf.length, end);
        for (int i = from; i < to; i++) {
            if (buf[i] > ' ') return false;
        }
        return true;
    }

    /** Null-safe string: returns "" instead of null. */
    public static String safe(String value) {
        return value == null ? "" : value;
    }

    /** Null-safe string truncated to at most {@code maxLength} UTF-16 chars. */
    public static String safe(String value, int maxLength) {
        if (value == null || maxLength <= 0) return "";
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }

    /** Match desktop fork invisible-character cleanup while preserving Indic ZWJ/ZWNJ. */
    public static String cleanInvisibles(String value) {
        if (value == null) return "";
        return cleanInvisiblesPreserveEdges(value).trim();
    }

    /** Remove invisible markers without destroying timing-span edge whitespace. */
    public static String cleanInvisiblesPreserveEdges(String value) {
        return CodePointRanges.cleanInvisiblesPreserveEdges(value);
    }

    /** Reject wire-marker residue rather than guessing which row a contaminated value belongs to. */
    public static boolean hasMarkerResidue(String text) {
        return text != null && MARKER_RESIDUE_PATTERN.matcher(text).find();
    }

    /** Reject wire text rather than guessing which row a contaminated value belongs to. */
    public static String sanitizeTranslation(String text) {
        return text == null || MARKER_RESIDUE_PATTERN.matcher(text).find() ? "" : text.trim();
    }

    /** Normalize an ISO-639-1/2/3 tag, locale tag, or English language name to lower-case ISO-2. */
    public static String toIso2(String sourceLang) {
        if (sourceLang == null || sourceLang.isEmpty()) return "";
        int len = sourceLang.length();
        if (len == 2) {
            char c0 = sourceLang.charAt(0);
            char c1 = sourceLang.charAt(1);
            if (c0 >= 'a' && c0 <= 'z' && c1 >= 'a' && c1 <= 'z') return sourceLang;
        }
        String source = sourceLang.trim().replace('_', '-').toLowerCase(Locale.ROOT);
        if (source.length() == 2) return source;
        if (source.length() > 2 && source.charAt(2) == '-') return source.substring(0, 2);
        switch (source) {
            case "english": return "en";
            case "spanish": return "es";
            case "french": return "fr";
            case "german": return "de";
            case "italian": return "it";
            case "portuguese": return "pt";
            case "japanese": return "ja";
            case "korean": return "ko";
            case "chinese": return "zh";
            case "eng": return "en";
            case "spa": return "es";
            case "fra":
            case "fre": return "fr";
            case "deu":
            case "ger": return "de";
            case "ita": return "it";
            case "por": return "pt";
            case "nld":
            case "dut": return "nl";
            case "pol": return "pl";
            case "swe": return "sv";
            case "dan": return "da";
            case "nor": return "no";
            case "fin": return "fi";
            case "tur": return "tr";
            case "ind": return "id";
            case "msa":
            case "may": return "ms";
            case "vie": return "vi";
            case "rus": return "ru";
            case "ukr": return "uk";
            case "bul": return "bg";
            case "srp": return "sr";
            case "mkd": return "mk";
            case "bel": return "be";
            case "ell":
            case "gre": return "el";
            case "hin": return "hi";
            case "pan":
            case "pun": return "pa";
            case "ben": return "bn";
            case "mar": return "mr";
            case "tam": return "ta";
            case "tel": return "te";
            case "urd": return "ur";
            case "guj": return "gu";
            case "kan": return "kn";
            case "mal": return "ml";
            case "jpn": return "ja";
            case "kor": return "ko";
            case "cmn":
            case "yue":
            case "zho":
            case "chi": return "zh";
            default: return source;
        }
    }

    /** Extract the bare track id from a Spotify "spotify:track:ID" URI; "" if not a track URI. */
    public static String trackIdFromUri(String uri) {
        if (uri == null) return "";
        int first = uri.indexOf(':');
        if (first < 0) return "";
        int second = uri.indexOf(':', first + 1);
        if (second < 0) return "";
        if (second - first - 1 != 5 || !uri.regionMatches(first + 1, "track", 0, 5)) return "";
        int third = uri.indexOf(':', second + 1);
        return third < 0 ? uri.substring(second + 1) : uri.substring(second + 1, third);
    }

    /**
     * Convert a "spotify:type:id" URI into the same open.spotify.com web link Spotify's own
     * share sheet ("Copy link" / "Share Using...") hands out for that content, e.g.
     * "spotify:track:ID" -> "https://open.spotify.com/track/ID". Returns "" if not a bare
     * "spotify:type:id" URI (local files, ads, etc.).
     */
    public static String spotifyUriToWebUrl(String uri) {
        if (uri == null) return "";
        int first = uri.indexOf(':');
        if (first < 0) return "";
        int second = uri.indexOf(':', first + 1);
        if (second < 0) return "";
        int third = uri.indexOf(':', second + 1);
        String type = uri.substring(first + 1, second);
        String id = third < 0 ? uri.substring(second + 1) : uri.substring(second + 1, third);
        if (isBlank(type) || isBlank(id)) return "";
        return "https://open.spotify.com/" + type + "/" + id;
    }

    /** Compact binary size: B, KB, MB, GB; one decimal only when it carries information. */
    public static String formatBytes(long bytes) {
        long safe = Math.max(0L, bytes);
        if (safe < 1024L) return safe + " B";
        double kb = safe / 1024.0;
        if (kb < 1024.0) return formatByteUnit(kb, "KB");
        double mb = kb / 1024.0;
        if (mb < 1024.0) return formatByteUnit(mb, "MB");
        return formatByteUnit(mb / 1024.0, "GB");
    }

    private static String formatByteUnit(double value, String suffix) {
        double rounded = Math.round(value * 10.0) / 10.0;
        if (rounded >= 1024.0 && !"GB".equals(suffix)) {
            return formatByteUnit(rounded / 1024.0, "KB".equals(suffix) ? "MB" : "GB");
        }
        if (rounded == Math.floor(rounded)) {
            return String.format(Locale.ROOT, "%.0f %s", rounded, suffix);
        }
        return String.format(Locale.ROOT, "%.1f %s", rounded, suffix);
    }
}
