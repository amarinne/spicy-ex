package com.eza.spicyex.diagnostics.telemetry;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Shared intake bounds and Spicy EX category policy. */
public final class DiagnosticReportContract {
    public enum DescriptionIssue {
        VALID,
        TOO_SHORT,
        CONTAINS_SECRET,
        TOO_LONG
    }

    /**
     * The product report schema this build writes. v4 adds bounded recent Meaning and Sound request
     * payloads with explicit phases, allowing maintainers to compare a successful attempt with a
     * failed one. API keys and provider response bodies are never part of it.
     */
    public static final int PRODUCT_REPORT_VERSION = 4;
    public static final int DESCRIPTION_BYTES = 4_000;
    public static final int MIN_DESCRIPTION_CHARS = 10;
    public static final int MIN_CJK_DESCRIPTION_CHARS = 4;
    private static final Pattern[] SECRET_PATTERNS = new Pattern[] {
            Pattern.compile("\\bsk-(?:proj-|ant-|live-|test-)?[A-Za-z0-9_-]{16,}\\b"),
            Pattern.compile("\\bgh[pousr]_[A-Za-z0-9]{20,}\\b"),
            Pattern.compile("\\bgithub_pat_[A-Za-z0-9_]{20,}\\b"),
            Pattern.compile("\\bAIza[0-9A-Za-z_-]{30,}\\b"),
            Pattern.compile("\\bxox[baprs]-[A-Za-z0-9-]{16,}\\b"),
            Pattern.compile("(?i)\\bBearer\\s+[A-Za-z0-9._-]{20,}\\b"),
            Pattern.compile("(?i)\\b(?:api[_-]?key|access[_-]?token|secret[_-]?key|authorization)\\s*[:=]\\s*['\"]?[A-Za-z0-9._-]{16,}['\"]?"),
    };
    public static final int CLIENT_BODY_BYTES = 384 * 1024;
    public static final int MEDIA_METADATA_BYTES = 512;
    public static final int LYRIC_LINE_BYTES = 8 * 1024;
    public static final long DRAFT_TTL_MS = 30L * 60L * 1000L;
    public static final String DATA_POLICY_URL =
            "https://github.com/amarinne/spicy-ex/blob/main/DIAGNOSTIC_DATA_POLICY.md";
    private static final String ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
    private static final SecureRandom RANDOM = new SecureRandom();
    /** Wire ids in picker order; the dialog's label array stays aligned with this list. */
    public static final List<String> CATEGORIES = Collections.unmodifiableList(Arrays.asList(
            "missing_wrong_lyrics", "timing", "translation", "ai_features",
            "transliteration_romanization",
            "fullscreen_renderer", "now_playing_card", "hyperglow_bridge", "crash_restart", "other"
    ));
    private static final Set<String> CATEGORY_SET =
            Collections.unmodifiableSet(new HashSet<>(CATEGORIES));

    private DiagnosticReportContract() {
    }

    public static String newReportId() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        return reportIdFromBytes(bytes);
    }

    static String reportIdFromBytes(byte[] bytes) {
        if (bytes == null || bytes.length != 16) throw new IllegalArgumentException("128-bit input required");
        BigInteger value = new BigInteger(1, bytes);
        char[] encoded = new char[26];
        Arrays.fill(encoded, '0');
        BigInteger radix = BigInteger.valueOf(32L);
        for (int index = encoded.length - 1; index >= 0; index--) {
            BigInteger[] division = value.divideAndRemainder(radix);
            encoded[index] = ALPHABET.charAt(division[1].intValue());
            value = division[0];
        }
        return "R1-" + new String(encoded);
    }

    public static boolean validReportId(String value) {
        if (value == null || value.length() != 29 || !value.startsWith("R1-")) return false;
        for (int i = 3; i < value.length(); i++) {
            if (ALPHABET.indexOf(value.charAt(i)) < 0) return false;
        }
        return true;
    }

    public static boolean validCategory(String value) {
        return CATEGORY_SET.contains(value);
    }

    public static DescriptionIssue validateDescription(String value) {
        if (value == null) return DescriptionIssue.TOO_SHORT;
        if (utf8Bytes(value) > DESCRIPTION_BYTES) return DescriptionIssue.TOO_LONG;
        for (Pattern pattern : SECRET_PATTERNS) {
            if (pattern.matcher(value).find()) return DescriptionIssue.CONTAINS_SECRET;
        }
        StringBuilder compact = new StringBuilder();
        int cjkCount = 0;
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (!Character.isWhitespace(ch)) {
                compact.append(ch);
                if ((ch >= 0x3040 && ch <= 0x30FF)
                        || (ch >= 0x3400 && ch <= 0x4DBF)
                        || (ch >= 0x4E00 && ch <= 0x9FFF)
                        || (ch >= 0xAC00 && ch <= 0xD7AF)) {
                    cjkCount++;
                }
            }
        }
        if (compact.length() == 0) return DescriptionIssue.TOO_SHORT;
        if (cjkCount >= MIN_CJK_DESCRIPTION_CHARS) return DescriptionIssue.VALID;
        if (compact.length() < MIN_DESCRIPTION_CHARS) return DescriptionIssue.TOO_SHORT;
        Set<Character> distinct = new HashSet<>();
        String lower = compact.toString().toLowerCase(Locale.ROOT);
        for (int i = 0; i < lower.length(); i++) {
            distinct.add(lower.charAt(i));
            if (distinct.size() >= 3) return DescriptionIssue.VALID;
        }
        return DescriptionIssue.TOO_SHORT;
    }

    public static boolean validDescription(String value) {
        return validateDescription(value) == DescriptionIssue.VALID;
    }

    public static int utf8Bytes(String value) {
        return value == null ? 0 : value.getBytes(StandardCharsets.UTF_8).length;
    }

    public static String utf8Prefix(String value, int maxBytes) {
        if (value == null || maxBytes <= 0) return "";
        int index = 0;
        int bytes = 0;
        while (index < value.length()) {
            int codePoint = value.codePointAt(index);
            int nextBytes = codePoint <= 0x7f ? 1 : codePoint <= 0x7ff ? 2 : codePoint <= 0xffff ? 3 : 4;
            if (bytes + nextBytes > maxBytes) break;
            bytes += nextBytes;
            index += Character.charCount(codePoint);
        }
        return value.substring(0, index);
    }
}
