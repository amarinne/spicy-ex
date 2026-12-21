package com.eza.spicyex.lyrics.language.mandarin;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Portable Mandarin reader over one shared cjk-labs g2pM pack.
 *
 * <p>The pack is the pinned TypeScript export: {@code g2pM} manifest and model tensors plus the
 * pinyin-data character table, the phrase table, the digest trigger set, and the OpenCC 1:1
 * traditional-to-simplified shadow. Jieba's dictionary and HMM are appended to the same manifest
 * for feet, tags, and search subwords only.
 *
 * <p>{@link #read(String)} returns the canonical eza式 reading line: g2pM model-first readings,
 * one syllable per Han code point, evidence ranges that may cross segmentation tokens. Standard
 * Pinyin does not come from this reader; it stays on the plain pinyin4j package path.
 *
 * <p>Construction verifies every file against the manifest. The files arrive in the downloaded
 * language model pack; there is no fallback dictionary and no second reading provider.
 */
public final class MandarinReader {
    /** Layer 1 identity of eza式 revision 3; it never applies sandhi or chooses display marks. */
    public static final String REVISION = "mandarin-g2pm-reader-2026-11-15.3";
    public static final String ASSET_VERSION_PREFIX = "mandarin-g2pm@";

    /** Pack directory that holds the manifest and every member file. */
    public static final String PACK_DIRECTORY = "mandarin-g2pm/";
    private static final String MANIFEST = "manifest.json";
    private static final String[] FILES = {
            "model.f32", "model-vocab.json", "classes.txt", "characters.tsv", "digest.json",
            "phrases.tsv", "t2s.tsv", "jieba.tsv", "hmm.json"
    };
    private static final String[] REQUIRED_SOURCES = {
            "g2pM", "phrase-pinyin-data", "pinyin-data",
            "opencc-js", "jieba-rs-dict", "jieba-rs-hmm"
    };
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    /** Pack-relative paths of the manifest and every member the reader loads. */
    public static List<String> packPaths() {
        List<String> paths = new ArrayList<>(FILES.length + 1);
        paths.add(PACK_DIRECTORY + MANIFEST);
        for (String name : FILES) paths.add(PACK_DIRECTORY + name);
        return paths;
    }

    /** A verified pack: the g2pM manifest and raw member bytes. */
    public interface PackSource {
        byte[] manifest() throws IOException;

        byte[] file(String fileName) throws IOException;
    }

    private final MandarinG2pM engine;
    private final MandarinSegmenter segmenter;
    private final String assetVersion;

    private MandarinReader(MandarinG2pM engine, MandarinSegmenter segmenter, String assetVersion) {
        this.engine = engine;
        this.segmenter = segmenter;
        this.assetVersion = assetVersion;
    }

    public String assetVersion() {
        return assetVersion;
    }

    public MandarinG2pM engine() {
        return engine;
    }

    /** Canonical eza式 reading line with model-first g2pM readings. */
    public MandarinReadingLine read(String text) {
        return engine.readReadingLine(text == null ? "" : text, segmenter);
    }

    /**
     * Bit-exact fast path for rendering a single BMP Han character in eza式 without running
     * Jieba segmentation or multi-syllable sandhi (both are no-ops for a 1-character line).
     */
    public String renderSingleCharEza(String text, boolean tones) {
        if (text == null || text.length() != 1 || Character.isSurrogate(text.charAt(0))) {
            return MandarinEza.render(read(text), tones);
        }
        String raw = engine.readSingleHanRaw(text.charAt(0));
        if (raw == null) {
            return java.text.Normalizer.isNormalized(text, java.text.Normalizer.Form.NFC)
                    ? text : java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFC);
        }
        if ("?".equals(raw)) return "?";
        char ch = text.charAt(0);
        if (ch == '一') return MandarinSpelling.spell("yi", 1, tones);
        if (ch == '不') return MandarinSpelling.spell("bu", 4, tones);
        int len = raw.length();
        char last = raw.charAt(len - 1);
        if (last >= '1' && last <= '5') {
            int tone = last == '5' ? 0 : (last - '0');
            return MandarinSpelling.spell(raw.substring(0, len - 1), tone, tones);
        }
        return MandarinSpelling.spell(raw.substring(0, len - 1), 0, tones);
    }

    static String letters(String syllable) {
        return syllable.substring(0, syllable.length() - 1);
    }

    static int tone(String syllable) {
        char last = syllable.charAt(syllable.length() - 1);
        return last >= '1' && last <= '5' ? last - '0' : 5;
    }

    /** Unicode-kind classes used by the portable reader; punctuation and symbols stay separate. */
    static String kind(String value) {
        if (value == null || value.isEmpty()) return "other";
        return kindOfCp(value.codePointAt(0));
    }

    static String kindOfCp(int codePoint) {
        if (codePoint >= 0x4E00 && codePoint <= 0x9FCC) return "han";
        if (codePoint < 0x80) {
            if ((codePoint >= 'A' && codePoint <= 'Z') || (codePoint >= 'a' && codePoint <= 'z')) {
                return "latin";
            }
            if (codePoint >= '0' && codePoint <= '9') return "digit";
            if (codePoint == ' ' || (codePoint >= '\t' && codePoint <= '\r')
                    || (codePoint >= 0x1C && codePoint <= 0x1F)) {
                return "whitespace";
            }
        }
        Character.UnicodeScript script = Character.UnicodeScript.of(codePoint);
        if (script == Character.UnicodeScript.HAN) return "han";
        if (script == Character.UnicodeScript.LATIN) return "latin";
        int type = Character.getType(codePoint);
        if (type == Character.DECIMAL_DIGIT_NUMBER || type == Character.LETTER_NUMBER
                || type == Character.OTHER_NUMBER) return "digit";
        if (Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint)) return "whitespace";
        if ((type >= Character.DASH_PUNCTUATION && type <= Character.OTHER_PUNCTUATION)
                || type == Character.INITIAL_QUOTE_PUNCTUATION
                || type == Character.FINAL_QUOTE_PUNCTUATION) return "punctuation";
        if (type >= Character.MATH_SYMBOL && type <= Character.OTHER_SYMBOL) return "symbol";
        return "other";
    }

    static String[] points(String text) {
        return MandarinG2pM.points(text);
    }

    static String join(String[] points, int start, int end) {
        return MandarinG2pM.join(points, start, end);
    }

    /** Load and verify a pack. Throws on any missing, malformed, or modified file. */
    public static MandarinReader load(PackSource source) throws IOException {
        MessageDigest md = newSha256();
        byte[] manifestBytes = source.manifest();
        String version = ASSET_VERSION_PREFIX + sha256Hex(md, manifestBytes);
        JsonObject manifest = JsonParser.parseString(
                new String(manifestBytes, StandardCharsets.UTF_8)).getAsJsonObject();
        if (!MandarinG2pM.MANIFEST_SCHEMA.equals(string(manifest, "schema"))
                || !MandarinG2pM.MANIFEST_FORMAT.equals(string(manifest, "format"))) {
            throw new IOException("Unsupported Mandarin g2pM pack manifest.");
        }
        if (!MandarinG2pM.POLICY_ID.equals(string(manifest.getAsJsonObject("policy"), "id"))) {
            throw new IOException("Unsupported Mandarin g2pM reading policy.");
        }
        Set<String> sourceIds = new HashSet<>(16);
        JsonArray sources = manifest.getAsJsonArray("sources");
        if (sources == null || sources.size() == 0) {
            throw new IOException("Mandarin g2pM pack has no source records.");
        }
        for (JsonElement element : sources) {
            JsonObject item = element.getAsJsonObject();
            String id = string(item, "id");
            if (id != null) sourceIds.add(id);
            if (string(item, "license") == null) {
                throw new IOException("Mandarin g2pM source has no licence.");
            }
        }
        for (String required : REQUIRED_SOURCES) {
            if (!sourceIds.contains(required)) {
                throw new IOException("Mandarin g2pM pack is missing " + required + ".");
            }
        }
        JsonObject files = manifest.getAsJsonObject("files");
        if (files == null) throw new IOException("Mandarin g2pM pack has no file receipts.");
        byte[][] data = new byte[FILES.length][];
        for (int i = 0; i < FILES.length; i++) {
            String name = FILES[i];
            JsonObject entry = files.getAsJsonObject(name);
            if (entry == null) throw new IOException("Mandarin g2pM pack is missing " + name + ".");
            long expectedBytes = entry.get("bytes").getAsLong();
            String expectedSha = string(entry, "sha256");
            byte[] bytes = source.file(name);
            if (expectedSha == null || bytes.length != expectedBytes
                    || !sha256Matches(md, bytes, expectedSha)) {
                throw new IOException("Modified Mandarin g2pM pack member: " + name);
            }
            data[i] = bytes;
        }
        MandarinG2pM engine = MandarinG2pM.load(manifest, data[0],
                data[1], data[2], data[3], data[4], data[5], data[6]);
        MandarinSegmenter segmenter = MandarinSegmenter.load(data[7], data[8]);
        return new MandarinReader(engine, segmenter, version);
    }

    private static String string(JsonObject object, String name) {
        if (object == null) return null;
        JsonElement value = object.get(name);
        return value == null || value.isJsonNull() ? null : value.getAsString();
    }

    private static MessageDigest newSha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static String sha256Hex(MessageDigest md, byte[] value) {
        byte[] digest = md.digest(value);
        char[] out = new char[digest.length * 2];
        char[] hex = HEX;
        for (int i = 0; i < digest.length; i++) {
            int b = digest[i] & 0xFF;
            out[i << 1] = hex[b >>> 4];
            out[(i << 1) | 1] = hex[b & 0x0F];
        }
        return new String(out);
    }

    private static boolean sha256Matches(MessageDigest md, byte[] value, String expectedHex) {
        byte[] digest = md.digest(value);
        if (expectedHex.length() != digest.length * 2) return false;
        char[] hex = HEX;
        for (int i = 0; i < digest.length; i++) {
            int b = digest[i] & 0xFF;
            if (expectedHex.charAt(i << 1) != hex[b >>> 4]
                    || expectedHex.charAt((i << 1) | 1) != hex[b & 0x0F]) {
                return false;
            }
        }
        return true;
    }
}
