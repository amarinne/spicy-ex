package com.eza.spicyex.lyrics.session;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** Stable content digests for canonical and derived-layer identity. */
public final class Digests {
    private static final char[] HEX = "0123456789abcdef".toCharArray();
    private static final byte[] MIN_LONG_BYTES = "-9223372036854775808".getBytes(StandardCharsets.US_ASCII);
    /** ASCII unit separator: cannot occur in lyric text, so digest payloads stay unambiguous. */
    static final char SEP = 0x1f;

    private Digests() {
    }

    private static final class Scratch {
        final MessageDigest singleMd;
        final MessageDigest streamMd;
        final byte[] singleUtf8 = new byte[1024];
        final byte[] streamUtf8 = new byte[4096];
        final byte[] digest = new byte[32];
        final byte[] numBuf = new byte[24];
        final char[] hex = new char[64];
        boolean streamInUse;

        Scratch() throws Exception {
            this.singleMd = MessageDigest.getInstance("SHA-256");
            this.streamMd = MessageDigest.getInstance("SHA-256");
        }
    }

    private static final ThreadLocal<Scratch> SCRATCH_LOCAL = new ThreadLocal<>();

    private static Scratch scratch() throws Exception {
        Scratch s = SCRATCH_LOCAL.get();
        if (s == null) {
            s = new Scratch();
            SCRATCH_LOCAL.set(s);
        }
        return s;
    }

    /**
     * Streaming SHA-256 hasher backed by thread-local scratch buffers to hash structured payloads
     * without allocating intermediate {@link StringBuilder}, {@link String}, or {@code byte[]} objects.
     */
    public static final class Hasher {
        private final Scratch owner;
        private final MessageDigest md;
        private final byte[] buf;
        private final byte[] numBuf;
        private int pos;
        private boolean closed;

        private Hasher(Scratch owner, MessageDigest md, byte[] buf, byte[] numBuf) {
            this.owner = owner;
            this.md = md;
            this.buf = buf;
            this.numBuf = numBuf;
        }

        private void flush() {
            if (pos > 0) {
                md.update(buf, 0, pos);
                pos = 0;
            }
        }

        public Hasher sep(char ascii) {
            if (pos >= buf.length) flush();
            buf[pos++] = (byte) ascii;
            return this;
        }

        public Hasher text(String value) {
            if (value == null || value.isEmpty()) return this;
            pos = encodeUtf8Into(md, buf, pos, value);
            return this;
        }

        public Hasher number(long value) {
            if (pos + 21 > buf.length) flush();
            if (value == 0L) {
                buf[pos++] = '0';
                return this;
            }
            if (value == Long.MIN_VALUE) {
                System.arraycopy(MIN_LONG_BYTES, 0, buf, pos, MIN_LONG_BYTES.length);
                pos += MIN_LONG_BYTES.length;
                return this;
            }
            long v = value;
            if (v < 0L) {
                buf[pos++] = '-';
                v = -v;
            }
            int n = 0;
            while (v > 0L) {
                long q = v / 10L;
                numBuf[n++] = (byte) ('0' + (v - q * 10L));
                v = q;
            }
            while (n > 0) {
                buf[pos++] = numBuf[--n];
            }
            return this;
        }

        public String finishHex() {
            if (closed) throw new IllegalStateException("Hasher already finished");
            closed = true;
            try {
                flush();
                if (owner != null) {
                    md.digest(owner.digest, 0, 32);
                    return formatHex(owner.digest, 32, owner.hex);
                }
                return hex(md.digest());
            } catch (Throwable ignored) {
                return "";
            } finally {
                if (owner != null) owner.streamInUse = false;
            }
        }
    }

    /** Begins a streaming SHA-256 session; callers must finish with {@link Hasher#finishHex()}. */
    public static Hasher startSha256() {
        try {
            Scratch s = scratch();
            if (!s.streamInUse) {
                s.streamInUse = true;
                s.streamMd.reset();
                return new Hasher(s, s.streamMd, s.streamUtf8, s.numBuf);
            }
            return new Hasher(null, MessageDigest.getInstance("SHA-256"), new byte[1024], new byte[24]);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int encodeUtf8Into(MessageDigest md, byte[] buf, int pos, String s) {
        int len = s.length();
        int cap = buf.length;
        int i = 0;
        // Fast inner loop for ASCII characters (the vast majority of IDs, numbers, Latin, JSON).
        while (i < len) {
            char c = s.charAt(i);
            if (c < 0x80) {
                if (pos == cap) {
                    md.update(buf, 0, pos);
                    pos = 0;
                }
                buf[pos++] = (byte) c;
                i++;
            } else {
                if (pos + 4 > cap) {
                    md.update(buf, 0, pos);
                    pos = 0;
                }
                if (c < 0x800) {
                    buf[pos++] = (byte) (0xC0 | (c >> 6));
                    buf[pos++] = (byte) (0x80 | (c & 0x3F));
                    i++;
                } else if (Character.isHighSurrogate(c)) {
                    if (i + 1 < len) {
                        char low = s.charAt(i + 1);
                        if (Character.isLowSurrogate(low)) {
                            int cp = Character.toCodePoint(c, low);
                            buf[pos++] = (byte) (0xF0 | (cp >> 18));
                            buf[pos++] = (byte) (0x80 | ((cp >> 12) & 0x3F));
                            buf[pos++] = (byte) (0x80 | ((cp >> 6) & 0x3F));
                            buf[pos++] = (byte) (0x80 | (cp & 0x3F));
                            i += 2;
                            continue;
                        }
                    }
                    // Match String.getBytes(StandardCharsets.UTF_8), which replaces unpaired surrogates with '?'.
                    buf[pos++] = (byte) '?';
                    i++;
                } else if (Character.isLowSurrogate(c)) {
                    buf[pos++] = (byte) '?';
                    i++;
                } else {
                    buf[pos++] = (byte) (0xE0 | (c >> 12));
                    buf[pos++] = (byte) (0x80 | ((c >> 6) & 0x3F));
                    buf[pos++] = (byte) (0x80 | (c & 0x3F));
                    i++;
                }
            }
        }
        return pos;
    }

    private static String formatHex(byte[] bytes, int byteCount, char[] out) {
        for (int i = 0; i < byteCount; i++) {
            int value = bytes[i] & 0xff;
            out[i * 2] = HEX[value >>> 4];
            out[i * 2 + 1] = HEX[value & 0x0f];
        }
        return new String(out, 0, byteCount * 2);
    }

    /** Full-length hex SHA-256, or a stable hashCode fallback if the algorithm is unavailable. */
    public static String sha256(String value) {
        String text = nz(value);
        try {
            Scratch s = scratch();
            MessageDigest md = s.singleMd;
            md.reset();
            int pos = encodeUtf8Into(md, s.singleUtf8, 0, text);
            if (pos > 0) md.update(s.singleUtf8, 0, pos);
            md.digest(s.digest, 0, 32);
            return formatHex(s.digest, 32, s.hex);
        } catch (Throwable ignored) {
            return "h" + Integer.toHexString(text.hashCode());
        }
    }

    /** Lowercase hexadecimal with two digits per byte, including leading zeroes. */
    public static String hex(byte[] bytes) {
        return hexPrefix(bytes, bytes.length);
    }

    private static String hexPrefix(byte[] bytes, int byteCount) {
        int n = Math.min(byteCount, bytes.length);
        char[] encoded = new char[n * 2];
        for (int i = 0; i < n; i++) {
            int value = bytes[i] & 0xff;
            encoded[i * 2] = HEX[value >>> 4];
            encoded[i * 2 + 1] = HEX[value & 0x0f];
        }
        return new String(encoded);
    }

    /** Short digest used inside stable row identifiers. */
    public static String shortHash(String value) {
        String text = nz(value);
        try {
            Scratch s = scratch();
            MessageDigest md = s.singleMd;
            md.reset();
            int pos = encodeUtf8Into(md, s.singleUtf8, 0, text);
            if (pos > 0) md.update(s.singleUtf8, 0, pos);
            md.digest(s.digest, 0, 32);
            return formatHex(s.digest, 4, s.hex);
        } catch (Throwable ignored) {
            String full = "h" + Integer.toHexString(text.hashCode());
            return full.length() <= 8 ? full : full.substring(0, 8);
        }
    }

    /** Builds {@code "r" + index + "#" + shortHash(text)} in one char-array allocation. */
    static String rowId(int index, String text) {
        String safe = nz(text);
        try {
            Scratch s = scratch();
            MessageDigest md = s.singleMd;
            md.reset();
            int pos = encodeUtf8Into(md, s.singleUtf8, 0, safe);
            if (pos > 0) md.update(s.singleUtf8, 0, pos);
            md.digest(s.digest, 0, 32);
            char[] buf = s.hex;
            int p = 0;
            buf[p++] = 'r';
            if (index == 0) {
                buf[p++] = '0';
            } else {
                int v = index;
                if (v < 0) {
                    return "r" + index + "#" + formatHex(s.digest, 4, s.hex);
                }
                int digitsStart = p;
                while (v > 0) {
                    int q = v / 10;
                    buf[p++] = (char) ('0' + (v - q * 10));
                    v = q;
                }
                for (int l = digitsStart, r = p - 1; l < r; l++, r--) {
                    char tmp = buf[l];
                    buf[l] = buf[r];
                    buf[r] = tmp;
                }
            }
            buf[p++] = '#';
            for (int i = 0; i < 4; i++) {
                int value = s.digest[i] & 0xff;
                buf[p++] = HEX[value >>> 4];
                buf[p++] = HEX[value & 0x0f];
            }
            return new String(buf, 0, p);
        } catch (Throwable ignored) {
            return "r" + index + "#" + shortHash(safe);
        }
    }

    public static String nz(String value) {
        return value == null ? "" : value;
    }

    // --- canonical serialization -------------------------------------------

    /**
     * Canonical JSON for identity digests: object keys sorted, array order preserved, text
     * normalized to NFC, and no insignificant whitespace.
     *
     * <p>Written to produce the same bytes as the desktop fork's {@code canonicalSerialize} for the
     * same input, so a digest computed on either side describes the same document. JavaScript's
     * {@code undefined} has no Java counterpart; the contract's "optional fields explicit as null"
     * rule is therefore carried by the callers, which put every optional key with an explicit null
     * value rather than leaving it out.
     *
     * @param value nested {@link Map} / {@link List} / {@link String} / integral {@link Number} /
     *              {@link Boolean} / null
     * @throws IllegalArgumentException on any other value type, which cannot be canonicalized
     */
    public static String canonicalJson(Object value) {
        StringBuilder out = new StringBuilder(128);
        appendCanonical(out, value, "$");
        return out.toString();
    }

    /** Full lowercase 64-hex SHA-256 over {@link #canonicalJson}. */
    public static String canonicalSha256(Object value) {
        return sha256(canonicalJson(value));
    }

    /** Unicode NFC, the normalization every digest input passes through. */
    public static String nfc(String value) {
        String text = nz(value);
        int len = text.length();
        boolean allAscii = true;
        for (int i = 0; i < len; i++) {
            if (text.charAt(i) >= 0x80) {
                allAscii = false;
                break;
            }
        }
        if (allAscii) return text;
        return Normalizer.isNormalized(text, Normalizer.Form.NFC)
                ? text : Normalizer.normalize(text, Normalizer.Form.NFC);
    }

    /**
     * Appends {@code value} as a JSON string literal, escaping exactly what JSON requires and
     * leaving every other character as itself. Shared so the identity digest and the wire request
     * cannot drift into two different escapings of the same text.
     */
    public static void appendJsonString(StringBuilder out, String value) {
        String text = nz(value);
        int len = text.length();
        out.append('"');
        int runStart = 0;
        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            if (c >= 0x20 && c != '"' && c != '\\') continue;
            if (i > runStart) out.append(text, runStart, i);
            switch (c) {
                case '"': out.append("\\\""); break;
                case '\\': out.append("\\\\"); break;
                case '\b': out.append("\\b"); break;
                case '\f': out.append("\\f"); break;
                case '\n': out.append("\\n"); break;
                case '\r': out.append("\\r"); break;
                case '\t': out.append("\\t"); break;
                default:
                    out.append("\\u00").append(HEX[(c >>> 4) & 0x0f]).append(HEX[c & 0x0f]);
            }
            runStart = i + 1;
        }
        if (runStart < len) out.append(text, runStart, len);
        out.append('"');
    }

    private static void appendCanonical(StringBuilder out, Object value, String path) {
        if (value == null) {
            out.append("null");
        } else if (value instanceof String) {
            appendJsonString(out, nfc((String) value));
        } else if (value instanceof Boolean) {
            out.append(((Boolean) value) ? "true" : "false");
        } else if (value instanceof Integer || value instanceof Long
                || value instanceof Short || value instanceof Byte) {
            out.append(((Number) value).longValue());
        } else if (value instanceof List) {
            out.append('[');
            List<?> items = (List<?>) value;
            for (int i = 0; i < items.size(); i++) {
                if (i > 0) out.append(',');
                appendCanonical(out, items.get(i), path + "[" + i + "]");
            }
            out.append(']');
        } else if (value instanceof Map) {
            Map<?, ?> source = (Map<?, ?>) value;
            List<String> keys = new ArrayList<>(source.size());
            for (Object key : source.keySet()) {
                if (!(key instanceof String)) {
                    throw new IllegalArgumentException("non-string key at " + path);
                }
                keys.add((String) key);
            }
            Collections.sort(keys);
            out.append('{');
            for (int i = 0; i < keys.size(); i++) {
                if (i > 0) out.append(',');
                String key = keys.get(i);
                appendJsonString(out, nfc(key));
                out.append(':');
                appendCanonical(out, source.get(key), path + "." + key);
            }
            out.append('}');
        } else {
            throw new IllegalArgumentException(
                    "unsupported canonical value at " + path + ": " + value.getClass().getName());
        }
    }
}
