package com.eza.spicyex.lyrics.providers;

import com.eza.spicyex.lyrics.LyricResponseReader;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * Cryptographic and compression codec for QQ Music's encrypted QRC lyric fields.
 *
 * <p>Owns: XML field extraction ({@code <content>} and {@code <contentts>}), hex decode/encode,
 * Lyricify-compatible TripleDES-ECB encryption/decryption, byte-budget-bounded zlib
 * inflation/deflation, BOM stripping, and inner {@code <Lyric_1 LyricContent="...">} XML
 * unwrapping. Does not own: lyric line parsing, timestamps, credits, or track matching.
 */
final class QqQrcCodec {
    private static final byte[] QQ_QRC_KEY =
            "!@#)(*$%123ZXC!@!@#)(NHL".getBytes(StandardCharsets.US_ASCII);
    private static final Pattern QQ_QRC_CONTENT_TAG =
            Pattern.compile("<content\\b[^>]*>(?:<!\\[CDATA\\[)?([0-9a-fA-F]+)(?:]]>)?</content>");
    private static final Pattern QQ_QRC_TRANS_TAG =
            Pattern.compile("<contentts\\b[^>]*>(?:<!\\[CDATA\\[)?([0-9a-fA-F]+)(?:]]>)?</contentts>");
    private static final Pattern QQ_QRC_LYRIC_ATTR =
            Pattern.compile("<Lyric_1[^>]*\\bLyricContent=\"([^\"]*)\"");

    private QqQrcCodec() {
    }

    /** Extracts, decrypts, inflates, and unwraps the primary QRC {@code <content>} field, or "". */
    static String decryptContent(String body) {
        return decryptField(QQ_QRC_CONTENT_TAG, body);
    }

    /** Extracts, decrypts, inflates, and unwraps the QRC {@code <contentts>} translation field, or "". */
    static String decryptTranslation(String body) {
        return decryptField(QQ_QRC_TRANS_TAG, body);
    }

    /** Test seam: builds a decryptable QRC XML payload containing lyric and optional translation fields. */
    static String encodeResponseForTest(String lyricContent, String transContent) {
        try {
            String content = hexEncode(tripleDesEcbEncrypt(
                    zlibDeflate(wrapLyricXml(lyricContent).getBytes(StandardCharsets.UTF_8)),
                    QQ_QRC_KEY));
            StringBuilder out = new StringBuilder("<content>");
            out.append(content).append("</content>");
            if (transContent != null) {
                String trans = hexEncode(tripleDesEcbEncrypt(
                        zlibDeflate(transContent.getBytes(StandardCharsets.UTF_8)),
                        QQ_QRC_KEY));
                out.append("<contentts>").append(trans).append("</contentts>");
            }
            return out.toString();
        } catch (Throwable ignored) {
            return "";
        }
    }

    /**
     * Extracts, hex-decodes, decrypts, and inflates the named field, unwrapping the optional inner
     * {@code <Lyric_1 LyricContent="...">} XML layer. Returns "" on any failure (missing field,
     * corrupt hex/stream, or size limit overflow) so callers treat the field as unavailable rather
     * than aborting fallback.
     */
    private static String decryptField(Pattern tagPattern, String body) {
        if (body == null || body.isEmpty()) return "";
        try {
            Matcher tag = tagPattern.matcher(body);
            if (!tag.find()) return "";
            byte[] encrypted = hexDecode(tag.group(1));
            byte[] decrypted = tripleDesEcbDecrypt(encrypted, QQ_QRC_KEY);
            byte[] inflated = zlibInflate(decrypted);
            String text = new String(inflated, StandardCharsets.UTF_8);
            if (!text.isEmpty() && text.charAt(0) == '\uFEFF') text = text.substring(1);
            if (text.contains("<?xml")) {
                Matcher attr = QQ_QRC_LYRIC_ATTR.matcher(text);
                if (!attr.find()) return "";
                text = unescapeXmlEntities(attr.group(1));
            }
            return text;
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static byte[] hexDecode(String hex) {
        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    private static String hexEncode(byte[] data) {
        StringBuilder out = new StringBuilder(data.length * 2);
        for (byte b : data) out.append(String.format(Locale.ROOT, "%02x", b & 0xFF));
        return out.toString();
    }

    private static byte[] tripleDesEcbDecrypt(byte[] data, byte[] key24) {
        byte[][][] schedule = new byte[3][16][6];
        QqDes.tripleDesKeySetup(key24, schedule, QqDes.DECRYPT);
        byte[] out = new byte[data.length];
        byte[] block = new byte[8];
        for (int i = 0; i + 8 <= data.length; i += 8) {
            System.arraycopy(data, i, block, 0, 8);
            byte[] temp = QqDes.tripleDesCrypt(block, schedule);
            System.arraycopy(temp, 0, out, i, 8);
        }
        return out;
    }

    private static byte[] tripleDesEcbEncrypt(byte[] data, byte[] key24) {
        byte[][][] schedule = new byte[3][16][6];
        QqDes.tripleDesKeySetup(key24, schedule, QqDes.ENCRYPT);
        int padded = (data.length + 7) / 8 * 8;
        byte[] out = new byte[padded];
        byte[] block = new byte[8];
        for (int i = 0; i < padded; i += 8) {
            int copy = Math.min(8, data.length - i);
            if (copy > 0) System.arraycopy(data, i, block, 0, copy);
            for (int j = copy; j < 8; j++) block[j] = 0;
            byte[] temp = QqDes.tripleDesCrypt(block, schedule);
            System.arraycopy(temp, 0, out, i, 8);
        }
        return out;
    }

    static byte[] zlibInflate(byte[] data) throws Exception {
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(data);
            ByteArrayOutputStream out = new ByteArrayOutputStream(4096);
            byte[] buffer = new byte[4096];
            while (!inflater.finished()) {
                int remaining = inflater.getRemaining();
                int count = inflater.inflate(buffer);
                if (out.size() + count > LyricResponseReader.LYRIC_BYTES) {
                    throw new IOException("Decoded QRC exceeds byte budget");
                }
                if (count == 0 && !inflater.finished() && (inflater.needsInput()
                        || inflater.needsDictionary() || inflater.getRemaining() == remaining)) {
                    throw new IOException("Incomplete QRC compressed stream");
                }
                out.write(buffer, 0, count);
            }
            return out.toByteArray();
        } finally {
            inflater.end();
        }
    }

    private static byte[] zlibDeflate(byte[] data) {
        Deflater deflater = new Deflater();
        try {
            deflater.setInput(data);
            deflater.finish();
            ByteArrayOutputStream out = new ByteArrayOutputStream(data.length);
            byte[] buffer = new byte[4096];
            while (!deflater.finished()) {
                int count = deflater.deflate(buffer);
                out.write(buffer, 0, count);
            }
            return out.toByteArray();
        } finally {
            deflater.end();
        }
    }

    private static String wrapLyricXml(String lyricContent) {
        return "<?xml version=\"1.0\"?><Lyric><Lyric_1 LyricContent=\""
                + lyricContent.replace("&", "&amp;").replace("\"", "&quot;") + "\"/></Lyric>";
    }

    private static String unescapeXmlEntities(String value) {
        return value.replace("&quot;", "\"").replace("&apos;", "'")
                .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&");
    }

    /**
     * Direct Java port of Lyricify-Lyrics-Helper's DESHelper.cs - QQ's QRC field is encrypted
     * with a hand-rolled TripleDES-ECB rather than anything the platform JCE necessarily agrees
     * bit-for-bit with, so this ports the verified reference implementation instead of trusting
     * javax.crypto's "DESede" to match it.
     */
    private static final class QqDes {
        static final int ENCRYPT = 1;
        static final int DECRYPT = 0;

        private static int bitnum(byte[] a, int b, int c) {
            return (((a[b / 32 * 4 + 3 - b % 32 / 8] & 0xFF) >>> (7 - (b % 8))) & 0x01) << c;
        }

        private static int bitnumIntR(int a, int b, int c) {
            return (((a >>> (31 - b)) & 0x00000001) << c);
        }

        private static int bitnumIntL(int a, int b, int c) {
            return ((a << b) & 0x80000000) >>> c;
        }

        private static int sboxbit(int a) {
            return (a & 0x20) | ((a & 0x1f) >>> 1) | ((a & 0x01) << 4);
        }

        private static final int[] SBOX1 = {
                14, 4, 13, 1, 2, 15, 11, 8, 3, 10, 6, 12, 5, 9, 0, 7,
                0, 15, 7, 4, 14, 2, 13, 1, 10, 6, 12, 11, 9, 5, 3, 8,
                4, 1, 14, 8, 13, 6, 2, 11, 15, 12, 9, 7, 3, 10, 5, 0,
                15, 12, 8, 2, 4, 9, 1, 7, 5, 11, 3, 14, 10, 0, 6, 13
        };
        private static final int[] SBOX2 = {
                15, 1, 8, 14, 6, 11, 3, 4, 9, 7, 2, 13, 12, 0, 5, 10,
                3, 13, 4, 7, 15, 2, 8, 15, 12, 0, 1, 10, 6, 9, 11, 5,
                0, 14, 7, 11, 10, 4, 13, 1, 5, 8, 12, 6, 9, 3, 2, 15,
                13, 8, 10, 1, 3, 15, 4, 2, 11, 6, 7, 12, 0, 5, 14, 9
        };
        private static final int[] SBOX3 = {
                10, 0, 9, 14, 6, 3, 15, 5, 1, 13, 12, 7, 11, 4, 2, 8,
                13, 7, 0, 9, 3, 4, 6, 10, 2, 8, 5, 14, 12, 11, 15, 1,
                13, 6, 4, 9, 8, 15, 3, 0, 11, 1, 2, 12, 5, 10, 14, 7,
                1, 10, 13, 0, 6, 9, 8, 7, 4, 15, 14, 3, 11, 5, 2, 12
        };
        private static final int[] SBOX4 = {
                7, 13, 14, 3, 0, 6, 9, 10, 1, 2, 8, 5, 11, 12, 4, 15,
                13, 8, 11, 5, 6, 15, 0, 3, 4, 7, 2, 12, 1, 10, 14, 9,
                10, 6, 9, 0, 12, 11, 7, 13, 15, 1, 3, 14, 5, 2, 8, 4,
                3, 15, 0, 6, 10, 10, 13, 8, 9, 4, 5, 11, 12, 7, 2, 14
        };
        private static final int[] SBOX5 = {
                2, 12, 4, 1, 7, 10, 11, 6, 8, 5, 3, 15, 13, 0, 14, 9,
                14, 11, 2, 12, 4, 7, 13, 1, 5, 0, 15, 10, 3, 9, 8, 6,
                4, 2, 1, 11, 10, 13, 7, 8, 15, 9, 12, 5, 6, 3, 0, 14,
                11, 8, 12, 7, 1, 14, 2, 13, 6, 15, 0, 9, 10, 4, 5, 3
        };
        private static final int[] SBOX6 = {
                12, 1, 10, 15, 9, 2, 6, 8, 0, 13, 3, 4, 14, 7, 5, 11,
                10, 15, 4, 2, 7, 12, 9, 5, 6, 1, 13, 14, 0, 11, 3, 8,
                9, 14, 15, 5, 2, 8, 12, 3, 7, 0, 4, 10, 1, 13, 11, 6,
                4, 3, 2, 12, 9, 5, 15, 10, 11, 14, 1, 7, 6, 0, 8, 13
        };
        private static final int[] SBOX7 = {
                4, 11, 2, 14, 15, 0, 8, 13, 3, 12, 9, 7, 5, 10, 6, 1,
                13, 0, 11, 7, 4, 9, 1, 10, 14, 3, 5, 12, 2, 15, 8, 6,
                1, 4, 11, 13, 12, 3, 7, 14, 10, 15, 6, 8, 0, 5, 9, 2,
                6, 11, 13, 8, 1, 4, 10, 7, 9, 5, 0, 15, 14, 2, 3, 12
        };
        private static final int[] SBOX8 = {
                13, 2, 8, 4, 6, 15, 11, 1, 10, 9, 3, 14, 5, 0, 12, 7,
                1, 15, 13, 8, 10, 3, 7, 4, 12, 5, 6, 11, 0, 14, 9, 2,
                7, 11, 4, 1, 9, 12, 14, 2, 0, 6, 10, 13, 15, 3, 5, 8,
                2, 1, 14, 7, 4, 10, 8, 13, 15, 12, 9, 0, 3, 5, 6, 11
        };

        private static void keySchedule(byte[] key, byte[][] schedule, int mode) {
            int[] keyRndShift = {1, 1, 2, 2, 2, 2, 2, 2, 1, 2, 2, 2, 2, 2, 2, 1};
            int[] keyPermC = {56, 48, 40, 32, 24, 16, 8, 0, 57, 49, 41, 33, 25, 17,
                    9, 1, 58, 50, 42, 34, 26, 18, 10, 2, 59, 51, 43, 35};
            int[] keyPermD = {62, 54, 46, 38, 30, 22, 14, 6, 61, 53, 45, 37, 29, 21,
                    13, 5, 60, 52, 44, 36, 28, 20, 12, 4, 27, 19, 11, 3};
            int[] keyCompression = {13, 16, 10, 23, 0, 4, 2, 27, 14, 5, 20, 9,
                    22, 18, 11, 3, 25, 7, 15, 6, 26, 19, 12, 1,
                    40, 51, 30, 36, 46, 54, 29, 39, 50, 44, 32, 47,
                    43, 48, 38, 55, 33, 52, 45, 41, 49, 35, 28, 31};

            int c = 0, d = 0;
            int j;
            for (int i = 0, jj = 31; i < 28; ++i, --jj) c |= bitnum(key, keyPermC[i], jj);
            for (int i = 0, jj = 31; i < 28; ++i, --jj) d |= bitnum(key, keyPermD[i], jj);

            for (int i = 0; i < 16; ++i) {
                c = ((c << keyRndShift[i]) | (c >>> (28 - keyRndShift[i]))) & 0xfffffff0;
                d = ((d << keyRndShift[i]) | (d >>> (28 - keyRndShift[i]))) & 0xfffffff0;

                int toGen = mode == DECRYPT ? 15 - i : i;

                for (j = 0; j < 6; ++j) schedule[toGen][j] = 0;

                for (j = 0; j < 24; ++j) {
                    schedule[toGen][j / 8] |= (byte) bitnumIntR(c, keyCompression[j], 7 - (j % 8));
                }
                for (; j < 48; ++j) {
                    schedule[toGen][j / 8] |= (byte) bitnumIntR(d, keyCompression[j] - 27, 7 - (j % 8));
                }
            }
        }

        private static void ip(int[] state, byte[] input) {
            state[0] = bitnum(input, 57, 31) | bitnum(input, 49, 30) | bitnum(input, 41, 29) | bitnum(input, 33, 28)
                    | bitnum(input, 25, 27) | bitnum(input, 17, 26) | bitnum(input, 9, 25) | bitnum(input, 1, 24)
                    | bitnum(input, 59, 23) | bitnum(input, 51, 22) | bitnum(input, 43, 21) | bitnum(input, 35, 20)
                    | bitnum(input, 27, 19) | bitnum(input, 19, 18) | bitnum(input, 11, 17) | bitnum(input, 3, 16)
                    | bitnum(input, 61, 15) | bitnum(input, 53, 14) | bitnum(input, 45, 13) | bitnum(input, 37, 12)
                    | bitnum(input, 29, 11) | bitnum(input, 21, 10) | bitnum(input, 13, 9) | bitnum(input, 5, 8)
                    | bitnum(input, 63, 7) | bitnum(input, 55, 6) | bitnum(input, 47, 5) | bitnum(input, 39, 4)
                    | bitnum(input, 31, 3) | bitnum(input, 23, 2) | bitnum(input, 15, 1) | bitnum(input, 7, 0);

            state[1] = bitnum(input, 56, 31) | bitnum(input, 48, 30) | bitnum(input, 40, 29) | bitnum(input, 32, 28)
                    | bitnum(input, 24, 27) | bitnum(input, 16, 26) | bitnum(input, 8, 25) | bitnum(input, 0, 24)
                    | bitnum(input, 58, 23) | bitnum(input, 50, 22) | bitnum(input, 42, 21) | bitnum(input, 34, 20)
                    | bitnum(input, 26, 19) | bitnum(input, 18, 18) | bitnum(input, 10, 17) | bitnum(input, 2, 16)
                    | bitnum(input, 60, 15) | bitnum(input, 52, 14) | bitnum(input, 44, 13) | bitnum(input, 36, 12)
                    | bitnum(input, 28, 11) | bitnum(input, 20, 10) | bitnum(input, 12, 9) | bitnum(input, 4, 8)
                    | bitnum(input, 62, 7) | bitnum(input, 54, 6) | bitnum(input, 46, 5) | bitnum(input, 38, 4)
                    | bitnum(input, 30, 3) | bitnum(input, 22, 2) | bitnum(input, 14, 1) | bitnum(input, 6, 0);
        }

        private static void invIp(int[] state, byte[] output) {
            output[3] = (byte) (bitnumIntR(state[1], 7, 7) | bitnumIntR(state[0], 7, 6) | bitnumIntR(state[1], 15, 5)
                    | bitnumIntR(state[0], 15, 4) | bitnumIntR(state[1], 23, 3) | bitnumIntR(state[0], 23, 2)
                    | bitnumIntR(state[1], 31, 1) | bitnumIntR(state[0], 31, 0));

            output[2] = (byte) (bitnumIntR(state[1], 6, 7) | bitnumIntR(state[0], 6, 6) | bitnumIntR(state[1], 14, 5)
                    | bitnumIntR(state[0], 14, 4) | bitnumIntR(state[1], 22, 3) | bitnumIntR(state[0], 22, 2)
                    | bitnumIntR(state[1], 30, 1) | bitnumIntR(state[0], 30, 0));

            output[1] = (byte) (bitnumIntR(state[1], 5, 7) | bitnumIntR(state[0], 5, 6) | bitnumIntR(state[1], 13, 5)
                    | bitnumIntR(state[0], 13, 4) | bitnumIntR(state[1], 21, 3) | bitnumIntR(state[0], 21, 2)
                    | bitnumIntR(state[1], 29, 1) | bitnumIntR(state[0], 29, 0));

            output[0] = (byte) (bitnumIntR(state[1], 4, 7) | bitnumIntR(state[0], 4, 6) | bitnumIntR(state[1], 12, 5)
                    | bitnumIntR(state[0], 12, 4) | bitnumIntR(state[1], 20, 3) | bitnumIntR(state[0], 20, 2)
                    | bitnumIntR(state[1], 28, 1) | bitnumIntR(state[0], 28, 0));

            output[7] = (byte) (bitnumIntR(state[1], 3, 7) | bitnumIntR(state[0], 3, 6) | bitnumIntR(state[1], 11, 5)
                    | bitnumIntR(state[0], 11, 4) | bitnumIntR(state[1], 19, 3) | bitnumIntR(state[0], 19, 2)
                    | bitnumIntR(state[1], 27, 1) | bitnumIntR(state[0], 27, 0));

            output[6] = (byte) (bitnumIntR(state[1], 2, 7) | bitnumIntR(state[0], 2, 6) | bitnumIntR(state[1], 10, 5)
                    | bitnumIntR(state[0], 10, 4) | bitnumIntR(state[1], 18, 3) | bitnumIntR(state[0], 18, 2)
                    | bitnumIntR(state[1], 26, 1) | bitnumIntR(state[0], 26, 0));

            output[5] = (byte) (bitnumIntR(state[1], 1, 7) | bitnumIntR(state[0], 1, 6) | bitnumIntR(state[1], 9, 5)
                    | bitnumIntR(state[0], 9, 4) | bitnumIntR(state[1], 17, 3) | bitnumIntR(state[0], 17, 2)
                    | bitnumIntR(state[1], 25, 1) | bitnumIntR(state[0], 25, 0));

            output[4] = (byte) (bitnumIntR(state[1], 0, 7) | bitnumIntR(state[0], 0, 6) | bitnumIntR(state[1], 8, 5)
                    | bitnumIntR(state[0], 8, 4) | bitnumIntR(state[1], 16, 3) | bitnumIntR(state[0], 16, 2)
                    | bitnumIntR(state[1], 24, 1) | bitnumIntR(state[0], 24, 0));
        }

        private static int f(int state, byte[] key) {
            byte[] lrg = new byte[6];

            int t1 = bitnumIntL(state, 31, 0) | ((state & 0xf0000000) >>> 1) | bitnumIntL(state, 4, 5)
                    | bitnumIntL(state, 3, 6) | ((state & 0x0f000000) >>> 3) | bitnumIntL(state, 8, 11)
                    | bitnumIntL(state, 7, 12) | ((state & 0x00f00000) >>> 5) | bitnumIntL(state, 12, 17)
                    | bitnumIntL(state, 11, 18) | ((state & 0x000f0000) >>> 7) | bitnumIntL(state, 16, 23);

            int t2 = bitnumIntL(state, 15, 0) | ((state & 0x0000f000) << 15) | bitnumIntL(state, 20, 5)
                    | bitnumIntL(state, 19, 6) | ((state & 0x00000f00) << 13) | bitnumIntL(state, 24, 11)
                    | bitnumIntL(state, 23, 12) | ((state & 0x000000f0) << 11) | bitnumIntL(state, 28, 17)
                    | bitnumIntL(state, 27, 18) | ((state & 0x0000000f) << 9) | bitnumIntL(state, 0, 23);

            lrg[0] = (byte) ((t1 >>> 24) & 0xff);
            lrg[1] = (byte) ((t1 >>> 16) & 0xff);
            lrg[2] = (byte) ((t1 >>> 8) & 0xff);
            lrg[3] = (byte) ((t2 >>> 24) & 0xff);
            lrg[4] = (byte) ((t2 >>> 16) & 0xff);
            lrg[5] = (byte) ((t2 >>> 8) & 0xff);

            lrg[0] ^= key[0];
            lrg[1] ^= key[1];
            lrg[2] ^= key[2];
            lrg[3] ^= key[3];
            lrg[4] ^= key[4];
            lrg[5] ^= key[5];

            state = (SBOX1[sboxbit((lrg[0] & 0xFF) >>> 2)] << 28)
                    | (SBOX2[sboxbit(((lrg[0] & 0xFF & 0x03) << 4) | ((lrg[1] & 0xFF) >>> 4))] << 24)
                    | (SBOX3[sboxbit(((lrg[1] & 0xFF & 0x0f) << 2) | ((lrg[2] & 0xFF) >>> 6))] << 20)
                    | (SBOX4[sboxbit(lrg[2] & 0xFF & 0x3f)] << 16)
                    | (SBOX5[sboxbit((lrg[3] & 0xFF) >>> 2)] << 12)
                    | (SBOX6[sboxbit(((lrg[3] & 0xFF & 0x03) << 4) | ((lrg[4] & 0xFF) >>> 4))] << 8)
                    | (SBOX7[sboxbit(((lrg[4] & 0xFF & 0x0f) << 2) | ((lrg[5] & 0xFF) >>> 6))] << 4)
                    | SBOX8[sboxbit(lrg[5] & 0xFF & 0x3f)];

            return bitnumIntL(state, 15, 0) | bitnumIntL(state, 6, 1) | bitnumIntL(state, 19, 2)
                    | bitnumIntL(state, 20, 3) | bitnumIntL(state, 28, 4) | bitnumIntL(state, 11, 5)
                    | bitnumIntL(state, 27, 6) | bitnumIntL(state, 16, 7) | bitnumIntL(state, 0, 8)
                    | bitnumIntL(state, 14, 9) | bitnumIntL(state, 22, 10) | bitnumIntL(state, 25, 11)
                    | bitnumIntL(state, 4, 12) | bitnumIntL(state, 17, 13) | bitnumIntL(state, 30, 14)
                    | bitnumIntL(state, 9, 15) | bitnumIntL(state, 1, 16) | bitnumIntL(state, 7, 17)
                    | bitnumIntL(state, 23, 18) | bitnumIntL(state, 13, 19) | bitnumIntL(state, 31, 20)
                    | bitnumIntL(state, 26, 21) | bitnumIntL(state, 2, 22) | bitnumIntL(state, 8, 23)
                    | bitnumIntL(state, 18, 24) | bitnumIntL(state, 12, 25) | bitnumIntL(state, 29, 26)
                    | bitnumIntL(state, 5, 27) | bitnumIntL(state, 21, 28) | bitnumIntL(state, 10, 29)
                    | bitnumIntL(state, 3, 30) | bitnumIntL(state, 24, 31);
        }

        private static byte[] crypt(byte[] input, byte[][] key) {
            byte[] output = new byte[8];
            int[] state = new int[2];
            ip(state, input);

            for (int idx = 0; idx < 15; ++idx) {
                int t = state[1];
                state[1] = f(state[1], key[idx]) ^ state[0];
                state[0] = t;
            }
            state[0] = f(state[1], key[15]) ^ state[0];

            invIp(state, output);
            return output;
        }

        static void tripleDesKeySetup(byte[] key, byte[][][] schedule, int mode) {
            if (mode == ENCRYPT) {
                keySchedule(Arrays.copyOfRange(key, 0, 8), schedule[0], mode);
                keySchedule(Arrays.copyOfRange(key, 8, 16), schedule[1], DECRYPT);
                keySchedule(Arrays.copyOfRange(key, 16, 24), schedule[2], mode);
            } else {
                keySchedule(Arrays.copyOfRange(key, 0, 8), schedule[2], mode);
                keySchedule(Arrays.copyOfRange(key, 8, 16), schedule[1], ENCRYPT);
                keySchedule(Arrays.copyOfRange(key, 16, 24), schedule[0], mode);
            }
        }

        static byte[] tripleDesCrypt(byte[] input, byte[][][] key) {
            byte[] out = crypt(input, key[0]);
            out = crypt(out, key[1]);
            out = crypt(out, key[2]);
            return out;
        }
    }
}
