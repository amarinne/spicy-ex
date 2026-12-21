package com.eza.spicyex.lyrics.providers;

import android.content.Context;

import com.eza.spicyex.SpotifyTrack;
import com.eza.spicyex.lyrics.Json;
import com.eza.spicyex.lyrics.LyricsDocument;
import com.eza.spicyex.lyrics.LyricsLine;
import com.eza.spicyex.lyrics.ProviderTimingPolicy;
import com.eza.spicyex.lyrics.catalog.ProviderFailure;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.eza.spicyex.lyrics.LyricUtils.cleanInvisibles;
import static com.eza.spicyex.lyrics.LyricUtils.cleanInvisiblesPreserveEdges;
import static com.eza.spicyex.lyrics.LyricUtils.isBlank;
import static com.eza.spicyex.lyrics.LyricUtils.safe;
import static com.eza.spicyex.lyrics.LyricUtils.trackIdFromUri;

/**
 * NetEase (LRC / YRC) and QQ Music (Base64 LRC / QRC) lyric payload parsers, credit/title-card
 * stripping, and timestamp-aligned provider translation attachment.
 *
 * <p>Word-level QRC/YRC documents report type {@code "Word"}, not {@code "Syllable"}: the timed
 * tuples are per-word units, and the renderer must fill them as words. QQ line payloads decode
 * with {@link Base64} (identical output to {@code android.util.Base64}) so the JVM suite covers
 * them directly.
 *
 * <p>Owns: NetEase/QQ payload parsing, credit/title-card stripping, instrumental placeholder
 * filtering, and provider translation matching. Does not own: QRC encryption/compression
 * ({@link QqQrcCodec}) or Apple/Spicy/LRCLIB parsing ({@link LyricsParser}).
 */
final class EastAsianLyricsParser {
    private static final Pattern YRC_LINE_HEADER = Pattern.compile("^\\[(\\d+),(\\d+)\\](.*)$");
    private static final Pattern YRC_WORD = Pattern.compile(
            "\\((\\d+),(\\d+)(?:,-?\\d+)?\\)(.*?)(?=\\(\\d+,\\d+(?:,-?\\d+)?\\)|$)");
    private static final Pattern QQ_QRC_LINE_HEADER = Pattern.compile("^\\[(\\d+),(\\d+)\\](.*)$");
    private static final Pattern QQ_QRC_WORD = Pattern.compile("(.*?)\\((\\d+),(\\d+)\\)");
    private static final Pattern QQ_CREDIT_LABEL = Pattern.compile(
            "^(?:作?词|作?曲|作?詞|编曲|編曲|监制|監製|監制|制作人|製作人|制作|製作|出品|发行|發行|OP|SP"
                    + "|混音|混缩|母带|母帶|和声|和聲|吉他|贝斯|貝斯|鼓|弦乐|弦樂|录音|錄音|演唱|原唱"
                    + "|键盘|鍵盤|钢琴|鋼琴|配唱|企划|企劃|统筹|統籌|策划|策劃|出品人|版权|版權"
                    + "|Vocals?|Guitar|Bass|Drums|Keyboards?|Piano|Mix(?:ing)?|Master(?:ing)?|Recording"
                    + "|Lyrics?(?:\\s+by)?|Music(?:\\s+by)?|Words(?:\\s+by)?"
                    + "|Composed\\s+by|Arranged\\s+by|Produced\\s+by|Written\\s+by|Mixed\\s+by"
                    + "|Lyricist|Composer|Arranger|Producer)\\s*[:：]\\s*(.*)$",
            Pattern.CASE_INSENSITIVE);
    private static final int QQ_CREDIT_SCAN_WINDOW = 12;

    private EastAsianLyricsParser() {
    }

    /**
     * NetEase's legacy (unencrypted) {@code /api/song/lyric} response: a plain LRC block under
     * {@code lrc.lyric} plus an optional translated LRC block under {@code tlyric.lyric}.
     */
    static LyricsDocument parseNeteaseLyrics(LyricsParser host, Context context,
                                             SpotifyTrack track, String body) {
        JsonElement root = JsonParser.parseString(body);
        if (!root.isJsonObject()) throw new IllegalStateException("no NetEase result");
        JsonObject object = root.getAsJsonObject();
        JsonObject lrcObject = Json.optObject(object, "lrc");
        String synced = lrcObject == null ? "" : Json.optString(lrcObject, "lyric");
        if (isBlank(synced)) {
            boolean successful = (int) Json.optDouble(object, 200d, "code") == 200;
            JsonElement lyric = lrcObject == null ? null : lrcObject.get("lyric");
            if (successful && (Json.optBoolean(object, false, "nolyric")
                    || (lyric != null && lyric.isJsonPrimitive()
                    && lyric.getAsJsonPrimitive().isString()))) {
                throw ProviderFailure.notFound("NetEase lyric empty");
            }
            throw new IllegalStateException("Invalid NetEase lyric response");
        }

        LyricsDocument doc = new LyricsDocument();
        doc.trackId = trackIdFromUri(track == null ? "" : track.uri);
        doc.durationMs = track == null ? 0 : Math.max(0, track.duration);
        doc.fetchSource = "netease";
        doc.provider = "NetEase";
        doc.language = "";
        doc.type = "Line";
        String[] credits = new String[1];
        synced = stripCreditLines(synced, credits);
        doc.songWriters = credits[0] == null ? "" : credits[0];
        host.parseLrcLines(synced, doc);

        JsonObject tlyricObject = Json.optObject(object, "tlyric");
        String translated = tlyricObject == null ? "" : Json.optString(tlyricObject, "lyric");
        if (!isBlank(translated)) applyExactTimestampTranslation(doc, translated);

        if (markInstrumentalPlaceholder(doc)) return doc;
        if (!ProviderTimingPolicy.normalizeAndValidate(doc)) {
            throw new IllegalStateException("NetEase timing does not fit track");
        }
        host.finalizeParsedDocument(context, doc);
        return doc;
    }

    /**
     * NetEase word-level ("YRC") lyrics: {@code [lineStart,lineDuration]} plus one
     * {@code (wordStart,wordDuration,0)} tuple per word.
     *
     * @return null when the response carries no usable word-level content at all, so the caller
     * can fall back to the line-level endpoint; a non-null document may still legitimately have
     * zero lines (an instrumental), same as any other source.
     */
    static LyricsDocument parseNeteaseWordLyrics(LyricsParser host, Context context,
                                                 SpotifyTrack track, String body) {
        JsonElement root = JsonParser.parseString(body);
        if (!root.isJsonObject()) return null;
        JsonObject object = root.getAsJsonObject();
        JsonObject yrcObject = Json.optObject(object, "yrc");
        String yrc = yrcObject == null ? "" : Json.optString(yrcObject, "lyric");
        if (isBlank(yrc)) return null;

        LyricsDocument doc = new LyricsDocument();
        doc.trackId = trackIdFromUri(track == null ? "" : track.uri);
        doc.durationMs = track == null ? 0 : Math.max(0, track.duration);
        doc.fetchSource = "netease";
        doc.provider = "NetEase";
        doc.language = "";
        doc.type = "Word";

        LinkedHashSet<String> writers = new LinkedHashSet<>();
        for (String rawLine : yrc.split("\\r?\\n")) {
            String line = rawLine.trim();
            if (line.isEmpty()) continue;
            if (line.charAt(0) == '{') {
                collectYrcCredits(line, writers);
                continue;
            }
            Matcher header = YRC_LINE_HEADER.matcher(line);
            if (!header.matches()) continue;
            long lineStartMs = LyricsParser.parseLongSafe(header.group(1));
            long lineDurationMs = LyricsParser.parseLongSafe(header.group(2));
            long lineEndMs = lineStartMs + Math.max(0, lineDurationMs);

            JsonArray syllables = new JsonArray();
            StringBuilder providerLine = new StringBuilder();
            Matcher word = YRC_WORD.matcher(header.group(3));
            while (word.find()) {
                String rawText = cleanInvisiblesPreserveEdges(word.group(3));
                if (rawText.isEmpty()) continue;
                providerLine.append(rawText);
                String text = rawText.trim();
                if (text.isEmpty()) continue;
                long startMs = LyricsParser.parseLongSafe(word.group(1));
                long durationMs = LyricsParser.parseLongSafe(word.group(2));
                JsonObject syllable = new JsonObject();
                syllable.addProperty("Text", text);
                syllable.addProperty("StartTime", startMs / 1000d);
                syllable.addProperty("EndTime", (startMs + Math.max(1, durationMs)) / 1000d);
                syllables.add(syllable);
            }
            if (syllables.size() == 0) continue;

            appendWordLine(host, doc, syllables, providerLine.toString(),
                    lineStartMs, lineEndMs, "netease-yrc-" + lineStartMs);
        }
        if (!writers.isEmpty()) doc.songWriters = String.join(", ", writers);
        markInstrumentalPlaceholder(doc);
        if (doc.lines.isEmpty()) return null;

        JsonObject ytlrcObject = Json.optObject(object, "ytlrc", "tlyric");
        String translated = ytlrcObject == null ? "" : Json.optString(ytlrcObject, "lyric");
        if (!isBlank(translated)) applyExactTimestampTranslation(doc, translated);

        if (!ProviderTimingPolicy.normalizeAndValidate(doc)) return null;
        host.finalizeParsedDocument(context, doc);
        return doc;
    }

    static LyricsDocument parseQqMusicLyrics(LyricsParser host, Context context,
                                             SpotifyTrack track, String body) {
        JsonElement root = JsonParser.parseString(body);
        if (!root.isJsonObject()) throw new IllegalStateException("no QQ Music result");
        JsonObject obj = root.getAsJsonObject();
        String lyricB64 = Json.optString(obj, "lyric");
        String transB64 = Json.optString(obj, "trans");
        String synced = "";
        String translated = "";
        try {
            if (!isBlank(lyricB64)) {
                synced = new String(Base64.getMimeDecoder().decode(lyricB64),
                        StandardCharsets.UTF_8);
            }
            if (!isBlank(transB64)) {
                translated = new String(Base64.getMimeDecoder().decode(transB64),
                        StandardCharsets.UTF_8);
            }
        } catch (Throwable ignored) {
        }
        if (isBlank(synced)) {
            JsonElement lyric = obj.get("lyric");
            if (lyric != null && lyric.isJsonPrimitive() && lyric.getAsJsonPrimitive().isString()
                    && isBlank(lyricB64) && (int) Json.optDouble(obj, 0d, "code") == 0) {
                throw ProviderFailure.notFound("QQ Music lyric empty");
            }
            throw new IllegalStateException("Invalid QQ Music lyric response");
        }

        LyricsDocument doc = new LyricsDocument();
        doc.trackId = trackIdFromUri(track == null ? "" : track.uri);
        doc.durationMs = track == null ? 0 : Math.max(0, track.duration);
        doc.fetchSource = "qq_music";
        doc.provider = "QQ Music";
        doc.language = "";
        doc.type = "Line";
        String[] credits = new String[1];
        synced = stripCreditLines(synced, credits);
        doc.songWriters = credits[0] == null ? "" : credits[0];
        host.parseLrcLines(synced, doc);

        if (!isBlank(translated)) applyExactTimestampTranslation(doc, translated);

        if (markInstrumentalPlaceholder(doc)) return doc;
        if (!ProviderTimingPolicy.normalizeAndValidate(doc)) {
            throw new IllegalStateException("QQ Music timing does not fit track");
        }
        host.finalizeParsedDocument(context, doc);
        return doc;
    }

    /**
     * @return null if the response has no decryptable word-level content at all (caller falls
     * back to the line-level endpoint); a non-null document may still legitimately have zero
     * lines (e.g. an instrumental), same as any other source.
     */
    static LyricsDocument parseQqWordLyrics(LyricsParser host, Context context,
                                            SpotifyTrack track, String rawResponse) {
        String body = rawResponse == null ? "" : rawResponse.replace("<!--", "").replace("-->", "");
        String qrcText = QqQrcCodec.decryptContent(body);
        if (isBlank(qrcText)) return null;

        LyricsDocument doc = new LyricsDocument();
        doc.trackId = trackIdFromUri(track == null ? "" : track.uri);
        doc.durationMs = track == null ? 0 : Math.max(0, track.duration);
        doc.fetchSource = "qq_music";
        doc.provider = "QQ Music";
        doc.language = "";
        doc.type = "Word";

        CreditLineScanner credits = new CreditLineScanner();
        for (String rawLine : qrcText.split("\\r?\\n")) {
            String line = rawLine.trim();
            if (line.isEmpty()) continue;
            Matcher header = QQ_QRC_LINE_HEADER.matcher(line);
            if (!header.matches()) continue;
            long lineStartMs = LyricsParser.parseLongSafe(header.group(1));
            long lineDurationMs = LyricsParser.parseLongSafe(header.group(2));
            long lineEndMs = lineStartMs + Math.max(0, lineDurationMs);

            JsonArray syllables = new JsonArray();
            StringBuilder providerLine = new StringBuilder();
            Matcher word = QQ_QRC_WORD.matcher(header.group(3));
            while (word.find()) {
                String rawText = cleanInvisiblesPreserveEdges(word.group(1));
                if (rawText.isEmpty()) continue;
                providerLine.append(rawText);
                String text = rawText.trim();
                if (text.isEmpty()) continue;
                long startMs = LyricsParser.parseLongSafe(word.group(2));
                long durationMs = LyricsParser.parseLongSafe(word.group(3));
                JsonObject syllable = new JsonObject();
                syllable.addProperty("Text", text);
                syllable.addProperty("StartTime", startMs / 1000d);
                syllable.addProperty("EndTime", (startMs + Math.max(1, durationMs)) / 1000d);
                syllables.add(syllable);
            }
            if (syllables.size() == 0) continue;
            String candidateLine = providerLine.toString().trim();
            if (isQqTitleCard(candidateLine, track)) continue;
            if (credits.consume(candidateLine)) continue;

            appendWordLine(host, doc, syllables, providerLine.toString(),
                    lineStartMs, lineEndMs, "qq-qrc-" + lineStartMs);
        }
        doc.songWriters = credits.credits() == null ? "" : credits.credits();
        markInstrumentalPlaceholder(doc);
        if (doc.lines.isEmpty()) return null;

        String transText = QqQrcCodec.decryptTranslation(body);
        if (!isBlank(transText)) applyQqQrcTranslation(doc, transText);

        if (!ProviderTimingPolicy.normalizeAndValidate(doc)) return null;
        host.finalizeParsedDocument(context, doc);
        return doc;
    }

    private static void appendWordLine(LyricsParser host, LyricsDocument doc, JsonArray syllables,
                                       String providerLine, long lineStartMs, long lineEndMs,
                                       String lineId) {
        LyricsParser.ParsedSyllableLine parsed = LyricsParser.parseSyllableLine(
                syllables, providerLine, lineStartMs, lineEndMs, lineId);
        if (parsed == null || isBlank(parsed.text)) return;
        LyricsLine line = new LyricsLine();
        line.text = parsed.text;
        line.startMs = lineStartMs;
        line.endMs = lineEndMs;
        line.syllables = parsed.segments;
        host.applySecondaryText(line, new JsonObject());
        doc.lines.add(line);
    }

    /** Pulls writer names out of a YRC credit block: {@code {"t":0,"c":[{"tx":"作词: "},...]}}. */
    private static void collectYrcCredits(String jsonLine, Set<String> writers) {
        try {
            JsonElement parsed = JsonParser.parseString(jsonLine);
            if (!parsed.isJsonObject()) return;
            JsonArray parts = Json.optArray(parsed.getAsJsonObject(), "c");
            if (parts == null || parts.size() == 0) return;
            String first = parts.get(0).isJsonObject()
                    ? Json.optString(parts.get(0).getAsJsonObject(), "tx") : "";
            if (!first.startsWith("作词")) return;
            for (int i = 1; i < parts.size(); i++) {
                if (!parts.get(i).isJsonObject()) continue;
                String name = cleanInvisibles(
                        Json.optString(parts.get(i).getAsJsonObject(), "tx")).trim();
                if (isBlank(name) || "/".equals(name)) continue;
                writers.add(name);
            }
        } catch (Throwable ignored) {
            // A malformed credit block is not worth failing an otherwise good lyric over.
        }
    }

    /**
     * A provider's "instrumental, enjoy" placeholder is not lyrics: record the track and hand back
     * an empty document so another source still gets a chance. Scoped to the QQ/NetEase parsers.
     */
    private static boolean markInstrumentalPlaceholder(LyricsDocument doc) {
        if (doc != null && InstrumentalTracks.isPlaceholderOnly(doc.lines)) {
            InstrumentalTracks.mark(doc.trackId);
            doc.lines.clear();
            return true;
        }
        return false;
    }

    /**
     * Translations ride along as an ordinary sentence-level LRC block even when the main lyric is
     * word-timed, so this matches by nearest timestamp rather than exact equality.
     */
    private static void applyQqQrcTranslation(LyricsDocument doc, String translatedLrc) {
        List<long[]> starts = new ArrayList<>();
        List<String> texts = new ArrayList<>();
        for (String rawLine : translatedLrc.split("\\r?\\n")) {
            Matcher matcher = LyricsParser.LRC_TIMESTAMP.matcher(cleanInvisibles(rawLine));
            if (!matcher.matches()) continue;
            String text = cleanInvisibles(matcher.group(4));
            if (isBlank(text)) continue;
            starts.add(new long[]{lrcTimestampMs(matcher)});
            texts.add(text);
        }
        if (texts.isEmpty()) return;
        for (LyricsLine line : doc.lines) {
            int bestIndex = -1;
            long bestDiff = 1500;
            for (int i = 0; i < starts.size(); i++) {
                long diff = Math.abs(starts.get(i)[0] - line.startMs);
                if (diff < bestDiff) {
                    bestDiff = diff;
                    bestIndex = i;
                }
            }
            if (bestIndex >= 0) line.providerTranslatedText = texts.get(bestIndex);
        }
    }

    /** Shared "Composed by :" / "词：许嵩" style credit-block recognizer for LRC and QRC text. */
    private static final class CreditLineScanner {
        private final LinkedHashSet<String> names = new LinkedHashSet<>();
        private boolean expectNamesLine;
        private int seen;

        boolean consume(String text) {
            seen++;
            if (seen > QQ_CREDIT_SCAN_WINDOW) {
                expectNamesLine = false;
                return false;
            }
            Matcher label = QQ_CREDIT_LABEL.matcher(text);
            if (label.matches()) {
                addCreditNames(names, label.group(1));
                expectNamesLine = isBlank(label.group(1));
                return true;
            }
            if (expectNamesLine) {
                addCreditNames(names, text);
                expectNamesLine = false;
                return true;
            }
            expectNamesLine = false;
            return false;
        }

        String credits() {
            return names.isEmpty() ? null : String.join(", ", names);
        }
    }

    private static String stripCreditLines(String synced, String[] outCredits) {
        CreditLineScanner scanner = new CreditLineScanner();
        StringBuilder filtered = new StringBuilder();
        for (String rawLine : synced.split("\\r?\\n")) {
            Matcher timestamp = LyricsParser.LRC_TIMESTAMP.matcher(cleanInvisibles(rawLine));
            if (!timestamp.matches()) {
                filtered.append(rawLine).append('\n');
                continue;
            }
            String text = cleanInvisibles(timestamp.group(4));
            if (!scanner.consume(text)) filtered.append(rawLine).append('\n');
        }
        outCredits[0] = scanner.credits();
        return filtered.toString();
    }

    private static boolean isQqTitleCard(String candidateLine, SpotifyTrack track) {
        if (track == null || isBlank(candidateLine)) return false;
        String norm = normalizeForTitleCard(candidateLine);
        if (norm.isEmpty()) return false;
        String title = normalizeForTitleCard(safe(track.title));
        String artist = normalizeForTitleCard(safe(track.artist));
        if (title.isEmpty() || artist.isEmpty()) return false;
        return norm.startsWith(title + artist) || norm.startsWith(artist + title);
    }

    private static String normalizeForTitleCard(String value) {
        return value.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", "");
    }

    private static void addCreditNames(Set<String> names, String raw) {
        if (isBlank(raw)) return;
        for (String name : raw.split("[/、,，]")) {
            String trimmed = name.trim();
            if (!trimmed.isEmpty()) names.add(trimmed);
        }
    }

    private static void applyExactTimestampTranslation(LyricsDocument doc, String translatedLrc) {
        Map<Long, String> byTimestamp = new LinkedHashMap<>();
        for (String rawLine : translatedLrc.split("\\r?\\n")) {
            Matcher matcher = LyricsParser.LRC_TIMESTAMP.matcher(cleanInvisibles(rawLine));
            if (!matcher.matches()) continue;
            String text = cleanInvisibles(matcher.group(4));
            if (isBlank(text)) continue;
            byTimestamp.put(lrcTimestampMs(matcher), text);
        }
        if (byTimestamp.isEmpty()) return;
        for (LyricsLine line : doc.lines) {
            String translated = byTimestamp.get(line.startMs);
            if (translated != null && !translated.equals(line.text)) {
                line.providerTranslatedText = translated;
            }
        }
    }

    private static long lrcTimestampMs(Matcher matcher) {
        long minutes = LyricsParser.parseLongSafe(matcher.group(1));
        long seconds = LyricsParser.parseLongSafe(matcher.group(2));
        String fraction = matcher.group(3);
        long millis = 0;
        if (fraction != null && !fraction.isEmpty()) {
            millis = LyricsParser.parseLongSafe((fraction + "000").substring(0, 3));
        }
        return minutes * 60000 + seconds * 1000 + millis;
    }
}
